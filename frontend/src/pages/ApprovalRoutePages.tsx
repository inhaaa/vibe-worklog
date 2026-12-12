import { useEffect, useId, useMemo, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import type { PageProps } from '../types';
import { ErrorNotice, Form, FormRow, FormTable, fmtDate, fmtDateTime } from '../ui';
import type { Employee, Organization } from './AdminTypes';
import { WorklogSheet, sheetColumn, sheetEditorColumn } from '../components/WorklogSheet';
import { PageHeader } from '../components/PageHeader';
import { SheetSaveDialog, sheetChangeCounts } from '../components/SheetSaveDialog';
import { sheetStateColumn, sheetStateOf } from '../components/SheetState';
import type { SheetEditorField, WorklogSheetHandle } from '../components/WorklogSheet';
type Kind = 'DIRECT_EMPLOYEE' | 'ORGANIZATION_HEAD' | 'ORGANIZATION_CHAIN';
interface Route {
  id: string;
  code: string;
  name: string;
  active: boolean;
  version: number;
  routeVersionId: string;
  revision: number;
  approverKind: Kind;
  terminalUnit?: string | null;
  employeeId: string | null;
  employeeName: string | null;
}
interface Row {
  clientRowId: string;
  id?: string | null;
  expectedVersion?: number | null;
  operation: 'CREATE' | 'UPDATE' | 'DEACTIVATE';
  code: string;
  name: string;
  active: boolean;
  approverKind: Kind;
  terminalUnit?: string | null;
  employeeId: string | null;
}
interface RowError {
  clientRowId: string;
  field: string;
  message: string;
}
interface Version {
  id: string;
  routeId: string;
  code: string;
  name: string;
  active: boolean;
  revision: number;
  approverKind: Kind;
  terminalUnit?: string | null;
  employeeId: string | null;
  employeeName: string | null;
  reason: string;
  createdAt: string;
}
interface Routes {
  q: string;
  page: number;
  hasNext: boolean;
  routes: Route[];
  versions: Version[];
  candidates: Employee[];
  sheet: {
    commandId: string;
    reason: string;
    rows: Row[];
    latestRows: Route[];
    errors: RowError[];
  };
}
interface AssignmentForm {
  scopeKind: 'EMPLOYEE' | 'ORGANIZATION';
  employeeId: string | null;
  organizationId: string | null;
  routeVersionId: string | null;
  validFrom: string;
  expectedVersion: number | null;
  reason: string;
  commandId: string;
}
interface Assignment {
  id: string;
  routeVersionId: string;
  routeCode: string;
  routeName: string;
  revision: number;
  approverKind: Kind;
  approverEmployeeName: string | null;
  scopeKind: string;
  employeeId: string | null;
  organizationId: string | null;
  validFrom: string;
  validTo: string | null;
  supersededAt: string | null;
  reason: string;
  version: number;
  routeActive: boolean;
}
interface Assignments {
  today: string;
  scopeKind: AssignmentForm['scopeKind'];
  employeeId: string | null;
  organizationId: string | null;
  employees: Employee[];
  organizations: Organization[];
  versions: Version[];
  history: Assignment[];
  form: AssignmentForm;
}
const routeFields = ['code', 'name', 'active', 'approverKind', 'terminalUnit', 'employeeId'] as const;
const kindLabels: Record<Kind, string> = { DIRECT_EMPLOYEE: '지정 사원', ORGANIZATION_HEAD: '대상자의 현재 조직장', ORGANIZATION_CHAIN: '조직장 순차결재' };
const kindText = (kind: Kind) => kindLabels[kind];
const terminalLabel = (unit?: string | null) => unit === 'TEAM' ? '팀장까지' : unit === 'OFFICE' ? '실장까지' : '없음';
function queryHref(path: string, values: Record<string, string | number | null>) {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(values))
    if (value != null)
      query.set(key, String(value));
  return `${path}?${query}`;
}
function useUnloadGuard(dirty: boolean) {
  useEffect(() => {
    const guard = (event: BeforeUnloadEvent) => {
      if (dirty) {
        event.preventDefault();
        event.returnValue = '';
      }
    };
    window.addEventListener('beforeunload', guard);
    return () => window.removeEventListener('beforeunload', guard);
  }, [dirty]);
}
function routeFieldChanged(row: Row, previous: Route | undefined, field: typeof routeFields[number]) {
  return !previous || (row[field] ?? null) !== (previous[field] ?? null);
}
function routeChanged(row: Row, previous: Route | undefined) {
  if (!row.id || !previous)
    return true;
  if (row.operation === 'DEACTIVATE')
    return previous.active;
  return routeFields.some(field => routeFieldChanged(row, previous, field));
}
function RouteSheet({ model: m, error, busy = false }: {
  model: Routes;
  error?: string | null;
  busy?: boolean;
}) {
  const [rows, setRows] = useState(m.sheet.rows);
  const [reason, setReason] = useState(m.sheet.reason);
  const [commandId, setCommandId] = useState(m.sheet.commandId);
  const [selected, setSelected] = useState(new Set<string>());
  const [errors, setErrors] = useState(m.sheet.errors ?? []);
  const [confirming, setConfirming] = useState(() => (m.sheet.errors ?? []).some(item => item.field === 'reason'));
  const formId = useId();
  const sheet = useRef<WorklogSheetHandle>(null);
  const latest = useMemo(() => new Map(m.sheet.latestRows.map(route => [route.id, route])), [m.sheet.latestRows]);
  const dirty = rows.filter(row => routeChanged(row, row.id ? latest.get(row.id) : undefined));
  const conflicts = dirty.filter(row => row.id && latest.has(row.id) && row.expectedVersion !== latest.get(row.id)!.version);
  const unsaved = dirty.length > 0 || reason.length > 0;
  const reasonError = errors.find(item => item.field === 'reason')?.message;
  const renew = () => setCommandId(crypto.randomUUID());
  useUnloadGuard(unsaved);
  function update(id: string, field: string, value: string | boolean | null) {
    setRows(current => current.map(row => {
      if (row.clientRowId !== id) return row;
      if (field !== 'approverKind') return { ...row, [field]: value };
      return { ...row, approverKind: value as Kind, employeeId: value === 'DIRECT_EMPLOYEE' ? row.employeeId : null,
        terminalUnit: value === 'ORGANIZATION_CHAIN' ? row.terminalUnit ?? null : null };
    }));
    setErrors(current => current.filter(item => item.clientRowId !== id || item.field !== field));
    renew();
  }
  function add() {
    const clientRowId = crypto.randomUUID();
    setRows(current => [...current, { clientRowId, operation: 'CREATE', code: '', name: '', active: true, approverKind: 'ORGANIZATION_HEAD', employeeId: null }]);
    renew();
    setTimeout(() => sheet.current?.focusCell(clientRowId, 'code'), 0);
  }
  function remove() {
    setRows(current => current.filter(row => row.id || !selected.has(row.clientRowId)).map(row => selected.has(row.clientRowId) && row.id && latest.get(row.id)?.active ? { ...row, operation: 'DEACTIVATE' } : row));
    setSelected(new Set());
    renew();
  }
  function cancel() {
    setRows(m.sheet.latestRows.map(route => ({ ...route, operation: 'UPDATE', expectedVersion: route.version, clientRowId: m.sheet.rows.find(row => row.id === route.id)?.clientRowId ?? route.id })));
    setReason('');
    setErrors([]);
    setSelected(new Set());
    renew();
  }
  function confirmLatest() {
    setRows(current => current.map(row => row.id && latest.has(row.id) ? { ...row, expectedVersion: latest.get(row.id)!.version } : row));
    setErrors([]);
    renew();
  }
  function displayValue(route: Row | Route, field: typeof routeFields[number]) {
    if (field === 'terminalUnit') return terminalLabel(route.terminalUnit);
    if (field === 'active') return route.active ? '활성' : '비활성';
    if (field === 'approverKind') return kindText(route.approverKind);
    if (field === 'employeeId') return m.candidates.find(employee => employee.id === route.employeeId)?.displayName ?? ('employeeName' in route ? route.employeeName : null) ?? (route.employeeId ? '현재 선택값 · 재확인 필요' : '없음');
    return route[field];
  }
  function cell(row: Row, index: number, field: Exclude<typeof routeFields[number], 'active'>, label: string): SheetEditorField {
    const fieldError = errors.find(item => item.clientRowId === row.clientRowId && item.field === field);
    const previous = row.id ? latest.get(row.id) : undefined;
    const shared: SheetEditorField = {
      label: `${label} ${index + 1}`, value: String(row[field] ?? ''),
      disabled: row.operation === 'DEACTIVATE', changed: routeFieldChanged(row, previous, field), error: fieldError?.message,
      onChange: value => update(row.clientRowId, field, field === 'employeeId' ? value || null : value),
      onCancel: () => { setRows(current => current.map(item => item.clientRowId === row.clientRowId ? row : item)); renew(); },
    };
    if (field === 'approverKind') return { ...shared, options: [['ORGANIZATION_HEAD', '대상자의 현재 조직장'], ['DIRECT_EMPLOYEE', '지정 사원'], ['ORGANIZATION_CHAIN', '조직장 순차결재']] };
    if (field === 'terminalUnit') return { ...shared, disabled: shared.disabled || row.approverKind !== 'ORGANIZATION_CHAIN',
      required: row.approverKind === 'ORGANIZATION_CHAIN', options: [['', '없음'], ['TEAM', '팀장까지'], ['OFFICE', '실장까지']] };
    if (field === 'employeeId') {
      const missing = row.employeeId && !m.candidates.some(employee => employee.id === row.employeeId);
      return { ...shared, disabled: shared.disabled || row.approverKind !== 'DIRECT_EMPLOYEE', required: row.approverKind === 'DIRECT_EMPLOYEE',
        options: [['', row.approverKind !== 'DIRECT_EMPLOYEE' ? '제출 시 조직장 해석' : '결재 사원 선택'],
          ...(missing ? [[row.employeeId!, `${previous?.employeeName ?? '현재 선택값'} (재지정 필요)`] as const] : []),
          ...m.candidates.map(employee => [employee.id, `${employee.employeeNo} · ${employee.displayName}`] as const)],
      };
    }
    return { ...shared, readOnly: field === 'code' && Boolean(row.id), maxLength: field === 'code' ? 40 : 120, required: true };
  }
  function submit(event: FormEvent) {
    if (!sheet.current?.validate() || dirty.length < 1 || dirty.length > 50 || conflicts.length) { event.preventDefault(); return; }
    if (!confirming) { event.preventDefault(); setConfirming(true); }
  }
  function changeReason(value: string) {
    setReason(value);
    setErrors(current => current.filter(item => item.field !== 'reason'));
    renew();
  }
  const payload = dirty.map(row => ({ clientRowId: row.clientRowId, id: row.id || undefined, expectedVersion: row.id ? row.expectedVersion : undefined, operation: row.operation, code: row.code, name: row.name, active: row.active, approverKind: row.approverKind, employeeId: row.employeeId, terminalUnit: row.terminalUnit }));
  const columns = [
    sheetStateColumn<Row>(row => sheetStateOf(row, routeChanged(row, row.id ? latest.get(row.id) : undefined))),
    sheetEditorColumn<Row>({ field: 'code', headerName: '코드', minWidth: 150, pinned: 'left' }, (row, index) => cell(row, index, 'code', '결재선 코드')),
    sheetEditorColumn<Row>({ field: 'name', headerName: '이름', minWidth: 180, flex: 1 }, (row, index) => cell(row, index, 'name', '결재선 이름')),
    sheetEditorColumn<Row>({ field: 'approverKind', headerName: '결재 방식', minWidth: 210 }, (row, index) => cell(row, index, 'approverKind', '결재 방식')),
    sheetEditorColumn<Row>({ field: 'terminalUnit', headerName: '종료 단위', minWidth: 145 }, (row, index) => cell(row, index, 'terminalUnit', '종료 단위')),
    sheetEditorColumn<Row>({ field: 'employeeId', headerName: '지정 사원', minWidth: 210 }, (row, index) => cell(row, index, 'employeeId', '지정 결재 사원')),
    sheetColumn<Row>({ colId: 'revision', headerName: '현재 버전', minWidth: 130, valueGetter: ({ data }) => data?.id ? latest.get(data.id)?.revision ?? '' : '' }, row => {
      const previous = row.id ? latest.get(row.id) : undefined;
      return previous ? `v${previous.revision}` : '저장 후 생성';
    }),
    sheetColumn<Row>({ field: 'active', headerName: '활성', minWidth: 90, maxWidth: 110, cellClass: 'w-sheet-center' }, (row, index) => <input className="t-sheet-check" type="checkbox" aria-label={`활성 ${index + 1}`} checked={row.active}
      disabled={row.operation === 'DEACTIVATE'} aria-invalid={errors.some(error => error.clientRowId === row.clientRowId && error.field === 'active')}
      data-changed={String(!row.id || row.active !== latest.get(row.id)?.active)} onChange={event => update(row.clientRowId, 'active', event.target.checked)} />),
  ];
  return <section className="t-org-sheet t-approval-routes" data-unsaved-changes={String(unsaved)}>
    <PageHeader title="결재선 관리" help={<>
      <p>지정 사원, 소속 조직장 또는 조직장 순차결재를 선택하세요. 순차결재는 팀장까지 또는 실장까지로 설정해 신청서에 연결합니다.</p>
      <p>내용 변경은 새 버전으로 저장됩니다. 기존 배정은 유지되며 새 버전을 사용하려면 다시 배정하세요.</p>
      <p>한 번에 최대 50행을 저장합니다. 기존 행 삭제는 이력을 보존하고 비활성화합니다. 비활성 결재선은 신규 신청을 막지만 기존 신청의 결재자를 바꾸지 않습니다.</p>
    </>} actions={<a className="t-btn" href="/admin/approval-route-assignments">사원·조직별 배정</a>} />
    <section className="wl-section">
      <form action="/admin/approval-routes" method="get" className="wl-querybar" role="search" aria-label="결재선 검색">
        <label htmlFor="route-q">결재선 검색</label>
        <input
          id="route-q"
          className="t-input"
          type="search"
          name="q"
          defaultValue={m.q}
          maxLength={120}
          placeholder="코드 또는 이름" />
        <div className="wl-querybar-actions">
          <a className="t-btn wl-query-reset" href="/admin/approval-routes">초기화</a>
          <button className="t-btn wl-query-submit" type="submit">조회</button>
        </div>
      </form>
      <Form id={formId} action="/admin/approval-routes/bulk" onSubmit={submit} className="t-sheet-form">
        <input type="hidden" name="commandId" value={commandId} />
        <input type="hidden" name="rows" value={JSON.stringify(payload)} />
        <input type="hidden" name="q" value={m.q} />
        <input type="hidden" name="page" value={m.page} />
        {!reasonError && (error || errors.length > 0) && <div
          className="notice error"
          role="alert"
          tabIndex={-1}
          data-error-focus={errors.some(item => routeFields.includes(item.field as typeof routeFields[number])) ? undefined : 'true'}>
          <p>
            {error ?? '입력을 확인하세요. 편집 내용은 보존되어 있습니다.'}
          </p>
          {errors.filter(item => !routeFields.includes(item.field as typeof routeFields[number])).map((item, index) => <p key={index}>
            {item.message}
          </p>)}
        </div>}
        <WorklogSheet ref={sheet} label="결재선 편집 시트" title="결재선 목록" rows={rows} columns={columns} getRowId={row => row.clientRowId}
          selectedIds={selected} onSelectionChange={setSelected} selectionLabel={(_row, index) => `${index + 1}행 선택`}
          changedIds={new Set(dirty.map(row => row.clientRowId))} errors={errors}
          emptyMessage="등록된 결재선이 없습니다. 행 추가 버튼으로 추가하세요."
          actions={<div className="w-sheet-tools" role="group" aria-label="결재선 시트 편집">
            <button type="button" className="t-btn" onClick={add} disabled={dirty.length >= 50}>행 추가</button>
            <button type="button" className="t-btn" onClick={remove} disabled={!selected.size} title="미저장 신규 행은 제거하고 저장된 행은 비활성 예정으로 표시합니다.">비활성화</button>
            <span className="w-sheet-divider" aria-hidden="true" />
            <button type="button" className="t-btn" onClick={cancel} disabled={!unsaved}>변경 취소</button>
            <button type="submit" className="t-btn primary" disabled={!dirty.length || dirty.length > 50 || Boolean(conflicts.length)}>저장</button>
          </div>}
          pagination={<nav className="actions pagination" aria-label="결재선 페이지">
            <span>{m.page + 1}페이지</span>
            {m.page > 0 && <a href={queryHref('/admin/approval-routes', { q: m.q, page: m.page - 1 })}>이전</a>}
            {m.hasNext && <a href={queryHref('/admin/approval-routes', { q: m.q, page: m.page + 1 })}>다음</a>}
          </nav>} />
        {conflicts.length > 0 && <section className="t-sheet-conflict" aria-label="충돌 최신값 비교">
          <h2>최신값을 확인하세요</h2>
          {conflicts.map(row => {
            const current = latest.get(row.id!)!; return <div key={row.clientRowId}>
              <p>최신값: <strong>
                {current.name}
              </strong> · v{current.version}</p>
              <p>편집값: <strong>
                {row.name}
              </strong></p>
              <dl>
                {routeFields.map(field => <div key={field}>
                  <dt>
                    {{ code: '코드', name: '이름', active: '활성', approverKind: '결재 방식', terminalUnit: '종료 단위', employeeId: '지정 사원 ID' }[field]}
                  </dt>
                  <dd>{displayValue(current, field)} → {displayValue(row, field)}</dd>
                </div>)}
              </dl>
            </div>;
          })}
          <button type="button" className="t-btn" onClick={confirmLatest}>최신값 확인 후 편집 유지</button>
        </section>}
      </Form>
    </section>
    {confirming && <SheetSaveDialog formId={formId} label="일괄 변경 사유" reason={reason} error={reasonError}
      counts={sheetChangeCounts(dirty)} busy={busy} onReasonChange={changeReason} onClose={() => setConfirming(false)} />}
    <section className="wl-section t-route-versions">
      <VersionTable versions={m.versions.filter(version => m.sheet.latestRows.some(route => route.id === version.routeId))} />
      <p className="t-subtle">저장된 내용은 덮어쓰지 않습니다. 조회된 결재선의 버전입니다.</p>
    </section>
  </section>;
}
function VersionTable({ versions }: {
  versions: Version[];
}) {
  const columns = [
    sheetColumn<Version>({ field: 'code', headerName: '코드', minWidth: 112, pinned: 'left' }, v => v.code),
    sheetColumn<Version>({ field: 'name', headerName: '이름', minWidth: 154 }, v => v.name),
    sheetColumn<Version>({ colId: 'state', headerName: '상태', minWidth: 110, valueGetter: ({data}) => data?.active ? '활성' : '비활성' },
      v => v.active ? '활성' : '비활성'),
    sheetColumn<Version>({ field: 'revision', headerName: '버전', minWidth: 90 }, version => `v${version.revision}`),
    sheetColumn<Version>({ field: 'approverKind', headerName: '결재 방식', minWidth: 145, valueGetter: ({data}) => data && kindText(data.approverKind) }, v => kindText(v.approverKind)),
    sheetColumn<Version>({ field: 'terminalUnit', headerName: '종료 단위', minWidth: 120, valueGetter: ({data}) => data?.terminalUnit ? terminalLabel(data.terminalUnit) : '—' },
      v => v.terminalUnit ? terminalLabel(v.terminalUnit) : '—'),
    sheetColumn<Version>({ field: 'employeeName', headerName: '결재자', minWidth: 120 }, v => v.employeeName ?? '—'),
    sheetColumn<Version>({ field: 'createdAt', headerName: '등록 시각 (서울)', minWidth: 185 }, version => fmtDateTime(version.createdAt)),
    sheetColumn<Version>({ field: 'reason', headerName: '변경 사유', minWidth: 220, flex: 1 }, version => version.reason),
  ];
  return <WorklogSheet label="결재선 버전 이력" title="결재선 버전 이력" rows={versions} columns={columns} getRowId={version => version.id}
    emptyMessage="등록된 버전이 없습니다." />;
}
function RouteAssignments({ model: m, error }: {
  model: Assignments;
  error?: string | null;
}) {
  const [scopeKind, setScopeKind] = useState(m.scopeKind);
  const [form, setForm] = useState(m.form);
  const [commandId, setCommandId] = useState(m.form.commandId);
  const [expectedVersion, setExpectedVersion] = useState(m.form.expectedVersion);
  const currentAssignment = m.history.find(assignment => !assignment.supersededAt && assignment.validFrom <= m.today && (!assignment.validTo || assignment.validTo > m.today));
  const originalVersionId = currentAssignment?.routeVersionId ?? null;
  const dirty = Boolean(form.reason) || (form.routeVersionId || null) !== originalVersionId || form.validFrom !== m.today;
  const selected = m.scopeKind === 'EMPLOYEE' ? m.employees.find(employee => employee.id === m.employeeId) : m.organizations.find(organization => organization.id === m.organizationId);
  const conflict = selected != null && expectedVersion !== selected.version;
  useUnloadGuard(dirty);
  function update(field: 'routeVersionId' | 'validFrom' | 'reason', value: string) { setForm(current => ({ ...current, [field]: value })); setCommandId(crypto.randomUUID()); }
  function cancel() {
    setForm({ ...m.form, routeVersionId: originalVersionId, validFrom: m.today, reason: '' });
    setExpectedVersion(selected?.version ?? m.form.expectedVersion);
    setCommandId(crypto.randomUUID());
  }
  function start() { document.getElementById('route-version')?.focus(); }
  const selectedVersion = m.versions.find(version => version.id === form.routeVersionId);
  const missingVersion = form.routeVersionId && !selectedVersion;
  const assignmentStatus = (row: Assignment) => row.supersededAt ? '대체됨' :
    row.validTo && row.validTo <= m.today ? '종료' : row.validFrom > m.today ? '예정' : '현재 배정';
  const columns = [
    sheetColumn<Assignment>({ field: 'routeCode', headerName: '코드', minWidth: 112, pinned: 'left' }, row => row.routeCode),
    sheetColumn<Assignment>({ field: 'routeName', headerName: '결재선', minWidth: 148 }, row => row.routeName),
    sheetColumn<Assignment>({ field: 'revision', headerName: '버전', minWidth: 86 }, row => `v${row.revision}`),
    sheetColumn<Assignment>({ field: 'approverKind', headerName: '결재 방식', minWidth: 145, valueGetter: ({data}) => data && kindText(data.approverKind) }, row => kindText(row.approverKind)),
    sheetColumn<Assignment>({ field: 'approverEmployeeName', headerName: '결재자', minWidth: 116 }, row => row.approverEmployeeName ?? '—'),
    sheetColumn<Assignment>({ field: 'validFrom', headerName: '시작일', minWidth: 124 }, row => fmtDate(row.validFrom)),
    sheetColumn<Assignment>({ field: 'validTo', headerName: '종료일 (제외)', minWidth: 146 }, row => row.validTo ? fmtDate(row.validTo) : '종료 미정'),
    sheetColumn<Assignment>({ colId: 'state', headerName: '배정 상태', minWidth: 120, valueGetter: ({data}) => data && assignmentStatus(data) },
      row => <span className="t-tag gray">{assignmentStatus(row)}</span>),
    sheetColumn<Assignment>({ colId: 'routeState', headerName: '결재선 상태', minWidth: 170, valueGetter: ({data}) => data?.routeActive ? '활성' : '결재선 비활성' },
      row => row.routeActive ? '활성' : <span className="t-tag amber">결재선 비활성 · 신청 차단</span>),
    sheetColumn<Assignment>({ field: 'reason', headerName: '사유', minWidth: 220, flex: 1 }, assignment => assignment.reason),
  ];
  return <section className="t-approval-assignments" data-unsaved-changes={String(dirty)}>
    <PageHeader title="결재선 배정" help={<>
      <p>사원 또는 조직에 적용할 1단계 결재선 버전을 지정하세요.</p>
      <p>선택 우선순위: 사원별 결재선 → 기존 지정 승인자 → 현재 소속 조직의 결재선. 선택된 경로가 공석·부적격이면 신청을 차단합니다.</p>
    </>}
      actions={<a className="t-btn" href="/admin/approval-routes">결재선 관리</a>} />
    <ErrorNotice message={error} />
    <section className="wl-section">
      <form
        action="/admin/approval-route-assignments"
        method="get"
        className="wl-querybar"
        role="search"
        aria-label="결재선 배정 대상 조회">
        <label htmlFor="route-scope">배정 범위</label>
        <select
          id="route-scope"
          className="t-select"
          name="scopeKind"
          value={scopeKind}
          onChange={event => setScopeKind(event.target.value as AssignmentForm['scopeKind'])}>
          <option value="EMPLOYEE">사원별</option>
          <option value="ORGANIZATION">조직별</option>
        </select>
        {scopeKind === 'EMPLOYEE' ? <>
          <label htmlFor="route-employee">대상 사원</label>
          <select className="t-select" id="route-employee" name="employeeId" defaultValue={m.employeeId ?? ''} required>
            <option value="">사원 선택</option>
            {m.employees.map(employee => <option key={employee.id} value={employee.id}>{employee.employeeNo} · {employee.displayName}</option>)}
          </select>
        </> : <>
          <label htmlFor="route-organization">대상 조직</label>
          <select
            className="t-select"
            id="route-organization"
            name="organizationId"
            defaultValue={m.organizationId ?? ''}
            required>
            <option value="">조직 선택</option>
            {m.organizations.map(organization => <option key={organization.id} value={organization.id}>{organization.code} · {organization.name}</option>)}
          </select>
        </>}
        <div className="wl-querybar-actions"><button className="t-btn wl-query-submit" type="submit">조회</button></div>
      </form>
    </section>
    {selected ? <>
      <section className="wl-section">
        <h2>{'displayName' in selected ? selected.displayName : selected.name} · 결재선 지정·해제</h2>
        {conflict && <div className="t-sheet-conflict">
          <p>대상 정보가 변경되었습니다. 최신 대상과 배정 이력을 확인한 후 입력을 유지할 수 있습니다.</p>
          <p>조회 대상 버전 {selected.version} · 입력 기준 {expectedVersion}</p>
          <button
            type="button"
            className="t-btn"
            onClick={() => { setExpectedVersion(selected.version); setCommandId(crypto.randomUUID()); }}>최신 대상 확인 후 입력 유지</button>
        </div>}
        <Form
          action="/admin/approval-route-assignments"
          className="wl-form t-route-assignment-form"
          onSubmit={event => {
            if (conflict)
              event.preventDefault();
          }}>
          <input type="hidden" name="scopeKind" value={m.form.scopeKind} />
          <input type="hidden" name="employeeId" value={m.form.employeeId ?? ''} />
          <input type="hidden" name="organizationId" value={m.form.organizationId ?? ''} />
          <input type="hidden" name="expectedVersion" value={expectedVersion ?? ''} />
          <input type="hidden" name="commandId" value={commandId} />
          <FormTable>
          <FormRow label="적용할 결재선 버전" htmlFor="route-version" required>
          <select
            className="t-select"
            id="route-version"
            name="routeVersionId"
            value={form.routeVersionId ?? ''}
            onChange={event => update('routeVersionId', event.target.value)}>
            <option value="">저장할 버전을 선택하세요</option>
            {missingVersion && <option value={form.routeVersionId!}>현재 선택값 (재확인 필요)</option>}
            {m.versions.map(version => <option key={version.id} value={version.id} disabled={!version.active}>{version.code} · {version.name} · v{version.revision} · {kindText(version.approverKind)}{version.employeeName ? ` (${version.employeeName})` : ''}{!version.active ? ' (정의 비활성)' : ''}</option>)}
          </select>
          </FormRow>
          <FormRow label="적용일 (시작 포함·종료 제외)" htmlFor="route-valid-from" required>
          <input
            className="t-input"
            id="route-valid-from"
            type="date"
            name="validFrom"
            min={m.today}
            value={form.validFrom}
            required
            onChange={event => update('validFrom', event.target.value)} />
          </FormRow>
          <FormRow label="배정·해제 사유" htmlFor="route-assignment-reason" required>
          <textarea
            id="route-assignment-reason"
            name="reason"
            rows={3}
            maxLength={500}
            value={form.reason}
            required
            onChange={event => update('reason', event.target.value)} />
          </FormRow>
          </FormTable>
          <div className="wl-form-actions" role="group" aria-label="결재선 배정 편집">
            <button className="t-btn" type="button" onClick={start}>입력</button>
            <button
              className="t-btn primary"
              type="submit"
              disabled={conflict || !selected.active || !selectedVersion?.active}
              title={!selected.active ? '비활성 대상에는 새 배정을 할 수 없습니다.' : undefined}>저장</button>
            <button
              className="t-btn"
              type="submit"
              formAction="/admin/approval-route-assignments/end"
              disabled={conflict || m.history.every(assignment => assignment.supersededAt || assignment.validTo && assignment.validTo <= m.today)}>배정 종료</button>
            <button className="t-btn" type="button" disabled={!dirty} onClick={cancel}>취소</button>
          </div>
          <p className="hint">오늘 이후에 적용하며 기존 구간은 이력으로 보존합니다. 종료하면 해당일부터 이 배정을 해제합니다. 기존 대기 신청은 자동 이동하지 않고 관리자가 신청 상세에서 명시 재할당합니다.</p>
        </Form>
      </section>
      <section className="wl-section">
        <WorklogSheet label="결재선 배정 이력" title="적용 배정 이력" rows={m.history} columns={columns} getRowId={assignment => assignment.id} scope="all" emptyMessage="등록된 배정이 없습니다." />
      </section>
    </> : <section className="wl-section">
      <p className="notice">대상 사원 또는 조직을 선택해 조회하세요.</p>
    </section>}
  </section>;
}
export function ApprovalRoutePages({ page, data, busy }: PageProps): ReactNode {
  if (page === 'org/approval-routes')
    return <RouteSheet model={data.approvalRoutes as Routes} error={data.error as string | null | undefined} busy={busy} />;
  if (page === 'org/approval-route-assignments')
    return <RouteAssignments
      model={data.approvalRouteAssignments as Assignments}
      error={data.error as string | null | undefined} />;
  return null;
}
