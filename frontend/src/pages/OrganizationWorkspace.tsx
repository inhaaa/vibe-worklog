import { useEffect, useId, useMemo, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { ErrorNotice, Field, Form, FormRow, FormTable, TextAreaField } from '../ui';
import { fetchPage } from '../transport';
import { PageHeader } from '../components/PageHeader';
import { SectionHeader } from '../components/SectionHeader';
import { WorklogSheet, sheetColumn, sheetEditorColumn } from '../components/WorklogSheet';
import type { SheetEditorField, WorklogSheetHandle } from '../components/WorklogSheet';
import { SheetSaveDialog, sheetChangeCounts } from '../components/SheetSaveDialog';
import { sheetStateColumn, sheetStateOf } from '../components/SheetState';
import { approvalUnits } from './AdminTypes';
import type { HeadChartData } from './OrganizationHeadChart';
import { OrganizationHeadSheet } from './OrganizationHeadSheet';
import type { HeadSheetDraft } from './OrganizationHeadSheet';
import { buildTree, descendantKeys, nextSortOrder, parentCandidates, visibleLines } from './organizationTree';
import type { TreeInput, TreeLine } from './organizationTree';
import './OrganizationWorkspace.css';

type Operation = 'CREATE' | 'UPDATE' | 'DEACTIVATE';
interface Organization { id: string; code: string; name: string; parentId: string | null; active: boolean; version: number; approvalUnit?: string | null; sortOrder: number }
interface SheetRow {
  clientRowId: string; id?: string | null; expectedVersion?: number | null; operation: Operation; code: string; name: string;
  parentId: string | null; active: boolean; approvalUnit?: string | null; sortOrder?: number | null; parentClientRowId?: string | null;
}
interface RowError { clientRowId: string; field: string; message: string }
interface OrganizationSheet { commandId: string; reason: string; rows: SheetRow[]; latestRows: Organization[]; errors: RowError[] }
interface Member { id: string; employeeNo: string; employeeName: string }
interface Panel { organizationId: string; heads: HeadChartData; members: Member[]; membersHasNext: boolean }
export interface OrganizationWorkspaceModel {
  organizationSheet: OrganizationSheet;
  organizationHeadsById?: Record<string, { employeeName: string }>;
  selectedOrganizationId?: string | null;
  organizationPanel?: Panel;
  headSaved?: boolean; headSheet?: HeadSheetDraft;
  error?: string | null;
}
/** 시트 한 행. key는 clientRowId이며 저장된 조직은 id와 같다. parentKey는 상위 행의 key다. */
interface Draft extends TreeInput {
  id: string | null; expectedVersion: number | null; operation: Operation; approvalUnit: string | null;
}

const PAGE_LIMIT = 50;
const toDrafts = (sheet: OrganizationSheet, latest: Map<string, Organization>): Draft[] => {
  const keyById = new Map(sheet.rows.flatMap(row => row.id ? [[row.id, row.clientRowId] as const] : []));
  return sheet.rows.map(row => ({
    key: row.clientRowId, id: row.id ?? null, expectedVersion: row.expectedVersion ?? null, operation: row.operation,
    code: row.code ?? '', name: row.name ?? '',
    parentKey: row.parentClientRowId ?? (row.parentId ? keyById.get(row.parentId) ?? row.parentId : null),
    sortOrder: row.sortOrder ?? (row.id ? latest.get(row.id)?.sortOrder : undefined) ?? 0,
    active: row.active, approvalUnit: row.approvalUnit ?? null,
  }));
};
const fromLatest = (latest: Organization[]): Draft[] => latest.map(row => ({
  key: row.id, id: row.id, expectedVersion: row.version, operation: 'UPDATE', code: row.code, name: row.name,
  parentKey: row.parentId, sortOrder: row.sortOrder ?? 0, active: row.active, approvalUnit: row.approvalUnit ?? null,
}));
/** 계층 계산용 활성 여부: 비활성 예정 행도 비활성으로 본다. */
const treeItems = (rows: Draft[]) => rows.map(row => ({ ...row, active: row.active && row.operation !== 'DEACTIVATE' }));

function useUnsavedGuard(unsaved: boolean) {
  useEffect(() => {
    const guard = (event: BeforeUnloadEvent) => { if (unsaved) { event.preventDefault(); event.returnValue = ''; } };
    window.addEventListener('beforeunload', guard);
    return () => window.removeEventListener('beforeunload', guard);
  }, [unsaved]);
}

/** 들여쓰기·연결선·펼침 버튼과 조직명을 한 칸에 그린다. */
function TreeName({ line, label, collapsed, onToggle, children }: {
  line: TreeLine<TreeInput> | undefined; label: string; collapsed: boolean; onToggle?: () => void; children: ReactNode;
}) {
  return <span className="wl-org-tree-cell" data-depth={line?.depth ?? 0}>
    {line?.guides.map((open, index) => <span key={index} className="wl-org-guide" data-open={open} aria-hidden="true" />)}
    {(line?.depth ?? 0) > 0 && <span className="wl-org-branch" data-last={line?.last} aria-hidden="true" />}
    {line?.hasChildren && onToggle
      ? <button type="button" className="wl-org-toggle" aria-expanded={!collapsed}
        aria-label={`${label} 하위 조직 ${collapsed ? '펼치기' : '접기'}`} onClick={onToggle}>
        <svg viewBox="0 0 16 16" aria-hidden="true"><path d={collapsed ? 'M4 2v12h8z' : 'M2 4h12l-6 8z'} /></svg>
      </button>
      : <span className="wl-org-toggle-space" aria-hidden="true" />}
    {children}
  </span>;
}

/** 조직도관리에서 쓰는 버전 문맥. 없으면 오늘 적용 조직도를 읽기 전용으로 보여 주는 조직관리(조직장·조직원) 화면이다. */
export interface ChartContext { versionId: string; expectedVersion: number; editable: boolean; aside: ReactNode }

export function OrganizationWorkspacePage({ model, busy = false, chart }: { model: OrganizationWorkspaceModel; busy?: boolean; chart?: ChartContext }) {
  const editable = Boolean(chart?.editable);
  const sheetModel = model.organizationSheet;
  const latest = useMemo(() => new Map(sheetModel.latestRows.map(row => [row.id, row])), [sheetModel.latestRows]);
  const [rows, setRows] = useState(() => toDrafts(sheetModel, latest));
  const [reason, setReason] = useState(sheetModel.reason);
  const [commandId, setCommandId] = useState(sheetModel.commandId);
  const [errors, setErrors] = useState(sheetModel.errors ?? []);
  const [selected, setSelected] = useState(new Set<string>());
  const [confirming, setConfirming] = useState(() => (sheetModel.errors ?? []).some(error => error.field === 'reason'));
  const [query, setQuery] = useState('');
  const [includeInactive, setIncludeInactive] = useState(false);
  const [collapsed, setCollapsed] = useState(new Set<string>());
  // 조직도관리는 처음에 첫 최상위 조직을 고른다(조직관리는 서버가 고른 조직).
  const [activeKey, setActiveKey] = useState<string | null>(() => model.selectedOrganizationId
    ?? (chart ? buildTree(treeItems(rows)).find(line => line.item.active)?.item.key ?? null : null));
  const formId = useId();
  const searchId = useId();
  const sheet = useRef<WorklogSheetHandle>(null);
  const renew = () => setCommandId(crypto.randomUUID());

  const byKey = useMemo(() => new Map(rows.map(row => [row.key, row])), [rows]);
  const items = useMemo(() => treeItems(rows), [rows]);
  const lines = useMemo(() => buildTree(items), [items]);
  const lineByKey = useMemo(() => new Map(lines.map(line => [line.item.key, line])), [lines]);
  function changed(row: Draft) {
    if (!row.id || row.operation === 'CREATE') return true;
    const stored = latest.get(row.id);
    if (!stored) return true;
    if (row.operation === 'DEACTIVATE') return stored.active;
    const parent = row.parentKey ? byKey.get(row.parentKey) : undefined;
    const moved = parent ? !parent.id || parent.id !== stored.parentId : (stored.parentId ?? null) !== null;
    return row.name !== stored.name || moved || row.active !== stored.active || row.sortOrder !== (stored.sortOrder ?? 0);
  }
  const dirty = rows.filter(changed);
  const dirtyKeys = new Set(dirty.map(row => row.key));
  const conflicts = dirty.filter(row => row.id && latest.has(row.id) && row.expectedVersion !== latest.get(row.id)!.version);
  const unsaved = dirty.length > 0 || reason.length > 0;
  const reasonError = errors.find(error => error.field === 'reason')?.message;
  const shown = visibleLines(lines, { collapsed, query, includeInactive, pinned: dirtyKeys }).map(line => byKey.get(line.item.key)!);
  const active = activeKey ? byKey.get(activeKey) : undefined;
  useUnsavedGuard(unsaved);

  function update(key: string, values: Partial<Draft>) {
    setRows(current => current.map(row => row.key === key ? { ...row, ...values } : row));
    setErrors(current => current.filter(error => error.clientRowId !== key || !Object.keys(values).includes(error.field)));
    renew();
  }
  function add(parentKey: string | null) {
    const key = crypto.randomUUID();
    setRows(current => [...current, {
      key, id: null, expectedVersion: null, operation: 'CREATE', code: '', name: '', parentKey,
      sortOrder: nextSortOrder(treeItems(current), parentKey), active: true, approvalUnit: null,
    }]);
    if (parentKey) setCollapsed(current => { const next = new Set(current); next.delete(parentKey); return next; });
    setActiveKey(key);
    renew();
    setTimeout(() => sheet.current?.focusCell(key, 'name'), 0);
  }
  function deactivate() {
    const removed = new Set<string>();
    for (const key of selected) {
      const row = byKey.get(key);
      if (row && !row.id) {
        removed.add(key);
        for (const child of descendantKeys(items, key)) if (!byKey.get(child)?.id) removed.add(child);
      }
    }
    setRows(current => current.filter(row => !removed.has(row.key)).map(row => {
      // 지운 새 조직 아래로 옮겼던 저장 조직은 원래 상위로 되돌린다.
      const storedParent = row.id ? latest.get(row.id)?.parentId : null;
      const parentKey = row.parentKey && removed.has(row.parentKey)
        ? current.find(item => item.id && item.id === storedParent)?.key ?? null : row.parentKey;
      const deactivating = selected.has(row.key) && row.id && latest.get(row.id)?.active;
      return deactivating ? { ...row, parentKey, operation: 'DEACTIVATE' as const } : parentKey === row.parentKey ? row : { ...row, parentKey };
    }));
    if (activeKey && removed.has(activeKey)) setActiveKey(null);
    setSelected(new Set());
    renew();
  }
  function cancel() {
    setRows(fromLatest(sheetModel.latestRows));
    setReason(''); setSelected(new Set()); setErrors([]); renew();
  }
  function confirmLatest() {
    setRows(current => current.map(row => row.id && latest.has(row.id) ? { ...row, expectedVersion: latest.get(row.id)!.version } : row));
    setErrors([]); renew();
  }
  function moveTo(key: string, parentKey: string | null) {
    const others = treeItems(rows.filter(row => row.key !== key));
    update(key, { parentKey, sortOrder: nextSortOrder(others, parentKey) });
    if (parentKey) setCollapsed(current => { const next = new Set(current); next.delete(parentKey); return next; });
  }
  function expandTo(depth: number | null) {
    setCollapsed(new Set(depth === null ? [] : lines.filter(line => line.hasChildren && line.depth >= depth).map(line => line.item.key)));
  }
  function toggle(key: string) {
    setCollapsed(current => { const next = new Set(current); if (next.has(key)) next.delete(key); else next.add(key); return next; });
  }
  function submit(event: FormEvent) {
    if (!sheet.current?.validate() || dirty.length < 1 || dirty.length > PAGE_LIMIT || conflicts.length) { event.preventDefault(); return; }
    // 확인 창 밖의 제출(저장 버튼·Enter)은 사유 확인 창을 먼저 연다. 창의 저장 버튼이 form 속성으로 다시 제출한다.
    if (!confirming) { event.preventDefault(); setConfirming(true); }
  }
  function serialize(row: Draft) {
    const parent = row.parentKey ? byKey.get(row.parentKey) : undefined;
    return {
      clientRowId: row.key, id: row.id ?? undefined, expectedVersion: row.id ? row.expectedVersion : undefined,
      operation: row.operation, code: row.operation === 'CREATE' ? '' : row.code, name: row.name,
      active: row.operation !== 'DEACTIVATE' && row.active, sortOrder: row.sortOrder,
      parentId: parent?.id ?? null, ...(parent && !parent.id ? { parentClientRowId: parent.key } : {}),
    };
  }
  function field(row: Draft, index: number, key: 'name' | 'sortOrder', caption: string, options: Partial<SheetEditorField> = {}): SheetEditorField {
    const stored = row.id ? latest.get(row.id) : undefined;
    const value = key === 'name' ? row.name : String(row.sortOrder);
    return {
      label: `${caption} ${index + 1}`, value, disabled: row.operation === 'DEACTIVATE', readOnly: !editable,
      error: errors.find(item => item.clientRowId === row.key && item.field === key)?.message,
      changed: !stored || (key === 'name' ? row.name !== stored.name : row.sortOrder !== (stored.sortOrder ?? 0)),
      onChange: next => update(row.key, key === 'name' ? { name: next } : { sortOrder: next === '' ? 0 : Math.trunc(Number(next)) }),
      onCancel: () => update(row.key, key === 'name' ? { name: row.name } : { sortOrder: row.sortOrder }),
      ...options,
    };
  }
  const nameRenderer = sheetColumn<Draft>({ colId: 'name' }, (row, index) => {
    const nameField = field(row, index, 'name', '조직 이름');
    return <TreeName line={lineByKey.get(row.key)} label={row.name || '새 조직'} collapsed={collapsed.has(row.key) && !query.trim()}
      onToggle={query.trim() ? undefined : () => toggle(row.key)}>
      <span className={`w-sheet-value wl-org-name${nameField.disabled || !editable ? ' w-sheet-readonly' : ' w-sheet-editable'}`}
        data-active-row={row.key === activeKey || undefined} aria-label={nameField.label} aria-readonly={!editable}
        aria-disabled={Boolean(nameField.disabled)} aria-invalid={Boolean(nameField.error)}
        data-changed={String(Boolean(nameField.changed))} title={nameField.error ?? row.name}>{row.name || '조직명 입력'}</span>
    </TreeName>;
  });
  const fixed = { sortable: false, filter: false } as const;
  const columns = [
    sheetStateColumn<Draft>(row => sheetStateOf(row, changed(row))),
    { ...sheetEditorColumn<Draft>({ ...fixed, colId: 'name', headerName: '조직명', minWidth: 200, flex: 2, cellClass: 'wl-org-tree-col' },
      (row, index) => field(row, index, 'name', '조직 이름', { maxLength: 120, required: true })),
    cellRenderer: nameRenderer.cellRenderer, cellRendererParams: nameRenderer.cellRendererParams },
    sheetEditorColumn<Draft>({ ...fixed, colId: 'code', headerName: '조직코드', minWidth: 100, flex: 0, width: 108 },
      (row, index) => ({ label: `조직 코드 ${index + 1}`, value: row.id ? row.code : '저장 시 자동 발급', readOnly: true, onChange: () => {} })),
    ...(chart ? [] : [sheetColumn<Draft>({ ...fixed, colId: 'head', headerName: '조직장', minWidth: 84, flex: 1 },
      row => row.id ? model.organizationHeadsById?.[row.id]?.employeeName ?? '' : '')]),
    sheetEditorColumn<Draft>({ ...fixed, colId: 'sortOrder', headerName: '순서', minWidth: 64, flex: 0, width: 68 },
      (row, index) => field(row, index, 'sortOrder', '순서', { type: 'number', min: 0, step: 1, required: true })),
    sheetColumn<Draft>({ ...fixed, colId: 'active', headerName: '사용', minWidth: 60, flex: 0, width: 62, cellClass: 'w-sheet-center' },
      (row, index) => <input className="t-sheet-check" type="checkbox" aria-label={`사용 ${index + 1}`} checked={row.active}
        disabled={!editable || row.operation === 'DEACTIVATE'} onChange={event => update(row.key, { active: event.target.checked })} />),
  ];
  const canAddChild = !active || (active.active && active.operation !== 'DEACTIVATE');
  const toolbar = editable ? <div className="w-sheet-tools" role="group" aria-label="조직도 편집">
    <button className="t-btn" type="button" onClick={() => add(active?.key ?? null)}
      disabled={dirty.length >= PAGE_LIMIT || !canAddChild} title={canAddChild ? '선택한 조직 아래에 새 조직을 추가합니다.' : '비활성 조직 아래에는 추가할 수 없습니다.'}>하위 조직 추가</button>
    <button className="t-btn" type="button" onClick={() => add(active?.parentKey ?? null)}
      disabled={dirty.length >= PAGE_LIMIT}>같은 레벨 추가</button>
    <button className="t-btn" type="button" onClick={deactivate} disabled={selected.size === 0}
      title="저장 전 새 조직은 지우고 저장된 조직은 비활성 예정으로 표시합니다.">비활성화</button>
    <span className="w-sheet-divider" aria-hidden="true" />
    <button className="t-btn" type="button" onClick={cancel} disabled={!unsaved}>변경 취소</button>
    <button className="t-btn primary" type="submit" disabled={busy || dirty.length < 1 || dirty.length > PAGE_LIMIT || conflicts.length > 0}>저장</button>
  </div> : chart ? <span className="hint">지난 조직도는 조회만 할 수 있습니다.</span>
    : <a className="t-btn" href="/admin/organization-chart">조직도관리에서 변경</a>;
  const layout = <div className={`wl-org-layout${chart ? ' wl-org-stack' : ''}`}>
      <Form id={formId} action={chart ? `/admin/organization-chart/${chart.versionId}/bulk` : '/admin/organizations/bulk'} onSubmit={submit} className="t-sheet-form wl-org-sheet">
        <input type="hidden" name="commandId" value={commandId} />
        <input type="hidden" name="rows" value={JSON.stringify(dirty.map(serialize))} />
        {chart ? <input type="hidden" name="expectedVersion" value={chart.expectedVersion} />
          : <input type="hidden" name="organizationId" value={active?.id ?? ''} />}
        {!reasonError && ((model.error && !model.headSheet) || errors.length > 0) && <div className="notice error" role="alert" tabIndex={-1}
          data-error-focus={errors.some(error => ['name', 'sortOrder'].includes(error.field)) ? undefined : 'true'}>
          <p>{model.error ?? '입력을 확인해 주세요. 편집 내용은 보존되어 있습니다.'}</p>
          {errors.filter(error => !['name', 'sortOrder'].includes(error.field)).map((error, index) => <p key={index}>
            {byKey.get(error.clientRowId)?.name || '새 조직'}: {error.message}</p>)}
        </div>}
        {conflicts.length > 0 && <section className="notice" aria-label="충돌 최신값 비교">
          <p>다른 변경이 먼저 저장된 조직이 {conflicts.length}개 있습니다. 최신값을 확인한 뒤 편집을 유지할지 정하세요.</p>
          <ul>{conflicts.map(row => <li key={row.key}>최신 <strong>{latest.get(row.id!)!.name}</strong> · 편집 <span>{row.name}</span></li>)}</ul>
          <button type="button" className="t-btn" onClick={confirmLatest}>최신값 확인 후 편집 유지</button>
        </section>}
        <WorklogSheet compact ref={sheet} label="조직 편집 시트" title="조직도" count={rows.length} rows={shown} columns={columns}
          getRowId={row => row.key} find={false} onFocusRow={row => setActiveKey(row.key)}
          selectedIds={editable ? selected : undefined} onSelectionChange={editable ? setSelected : undefined}
          selectionLabel={(_row, index) => `${index + 1}행 선택`}
          changedIds={dirtyKeys} errors={errors} scope="all"
          emptyMessage={editable ? '등록된 조직이 없습니다. 하위 조직 추가로 최상위 조직을 만드세요.' : '등록된 조직이 없습니다. 조직도관리에서 조직도를 만드세요.'}
          actions={toolbar} />
      </Form>
      <OrganizationDetail key={active?.key ?? 'none'} row={active} rows={rows} items={items} lineByKey={lineByKey} latest={latest}
        model={model} unsaved={unsaved} onMove={moveTo} chart={Boolean(chart)} editable={editable} />
    </div>;
  return <section className="wl-org-workspace" data-unsaved-changes={String(unsaved)}>
    <PageHeader title={chart ? '조직도관리' : '조직관리'} help={chart ? <>
      <p>조직도를 바꿀 때마다 시작일을 정해 새 조직도를 만들고, 그 조직도의 상하위 구조를 편집하세요.</p>
      <p>적용중 조직도를 저장하면 바로 반영되고, 예정 조직도는 시작일 0시에 반영됩니다. 지난 조직도는 조회만 됩니다.</p>
      <p>한 번에 최대 50행을 저장합니다. 저장된 조직의 삭제는 이력을 보존하는 비활성 처리입니다.</p>
    </> : <>
      <p>오늘 적용 중인 조직도입니다. 조직을 고르면 조직장과 조직원을 오른쪽에서 관리합니다.</p>
      <p>조직 추가·이동·이름 변경은 조직도관리에서 시작일을 정해 바꿉니다.</p>
    </>} />
    <div className="wl-querybar" role="search" aria-label="조직 찾기">
      <div>
        <label htmlFor={searchId}>조직 검색</label>
        <input id={searchId} className="t-input" type="search" value={query} maxLength={120} placeholder="조직명 또는 코드"
          onChange={event => setQuery(event.target.value)} />
        {!chart && <label className="wl-org-inactive"><input type="checkbox" checked={includeInactive}
          onChange={event => setIncludeInactive(event.target.checked)} /> 비활성 포함</label>}
      </div>
      <div className="wl-querybar-actions" role="group" aria-label="조직도 펼침">
        <button type="button" className="t-btn" onClick={() => expandTo(1)}>1단계</button>
        <button type="button" className="t-btn" onClick={() => expandTo(null)}>전체 펼치기</button>
        <button type="button" className="t-btn" onClick={() => expandTo(0)}>전체 접기</button>
      </div>
    </div>
    {chart ? <div className="wl-org-chart-layout">{chart.aside}{layout}</div> : layout}
    {confirming && <SheetSaveDialog formId={formId} label="일괄 변경 사유" reason={reason} error={reasonError}
      counts={sheetChangeCounts(dirty)} busy={busy} onReasonChange={value => {
        setReason(value); setErrors(current => current.filter(error => error.field !== 'reason')); renew();
      }} onClose={() => setConfirming(false)} />}
  </section>;
}

function OrganizationDetail({ row, rows, items, lineByKey, latest, model, unsaved, onMove, chart, editable }: {
  row: Draft | undefined; rows: Draft[]; items: TreeInput[]; lineByKey: Map<string, TreeLine<TreeInput>>;
  latest: Map<string, Organization>; model: OrganizationWorkspaceModel; unsaved: boolean;
  onMove: (key: string, parentKey: string | null) => void; chart: boolean; editable: boolean;
}) {
  const parentId = useId();
  const [tab, setTab] = useState<'heads' | 'members'>('heads');
  const initial = model.organizationPanel && model.organizationPanel.organizationId === row?.id ? model.organizationPanel : undefined;
  const [panel, setPanel] = useState<Panel | undefined>(initial);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    if (chart || !row?.id || panel?.organizationId === row.id) return;
    const controller = new AbortController();
    fetchPage(`/admin/organizations/${row.id}/panel`, { signal: controller.signal })
      .then(({ envelope, status }) => {
        if (status >= 400) throw new Error(String(status));
        setPanel(envelope.data.organizationPanel as Panel);
      })
      .catch(() => { if (!controller.signal.aborted) setFailed(true); });
    return () => controller.abort();
  }, [row?.id]);
  if (!row) return <section className="wl-section wl-org-detail" aria-label="선택 조직 상세">
    <SectionHeader title="선택 조직" />
    <p className="hint">조직도에서 조직을 선택하세요.</p>
  </section>;
  const names = new Map(rows.map(item => [item.key, item.name || '새 조직']));
  const path = (lineByKey.get(row.key)?.path ?? [row.key]).map(key => names.get(key)).join(' › ');
  const candidates = parentCandidates(items, row.key);
  const children = rows.filter(item => item.parentKey === row.key).length;
  const stored = row.id ? latest.get(row.id) : undefined;
  const draft = model.headSheet?.organizationId === row.id ? model.headSheet : undefined;
  const memberCount = panel ? `${panel.members.length}${panel.membersHasNext ? '명 이상' : '명'}` : '-';
  return <section className="wl-section wl-org-detail" aria-label="선택 조직 상세">
    <SectionHeader title={row.name || '새 조직'} />
    <FormTable>
      <FormRow label="조직코드">{row.id ? row.code : '저장 시 발급'}</FormRow>
      {editable ? <FormRow label="상위 조직" htmlFor={parentId}>
        <select id={parentId} className="t-select" value={row.parentKey ?? ''} disabled={row.operation === 'DEACTIVATE'}
          onChange={event => onMove(row.key, event.target.value || null)}>
          <option value="">최상위 조직</option>
          {row.parentKey && !candidates.some(item => item.key === row.parentKey) && <option value={row.parentKey}>{names.get(row.parentKey)} (현재값)</option>}
          {candidates.map(item => <option key={item.key} value={item.key}>
            {'  '.repeat(lineByKey.get(item.key)?.depth ?? 0)}{item.name || '새 조직'}{item.code ? ` · ${item.code}` : ''}</option>)}
        </select>
      </FormRow> : <FormRow label="상위 조직">{row.parentKey ? names.get(row.parentKey) : '최상위 조직'}</FormRow>}
      <FormRow label="경로"><span className="wl-org-path">{path}</span></FormRow>
      <FormRow label={chart ? '하위 조직' : '하위·인원'}>{chart ? `${children}개` : `하위 조직 ${children}개 · 소속 ${memberCount}`}</FormRow>
    </FormTable>
    {!chart && <>
    <div className="wl-org-tabs" role="tablist" aria-label="선택 조직 관리">
      <button type="button" role="tab" id={`${parentId}-heads`} aria-selected={tab === 'heads'} aria-controls={`${parentId}-heads-panel`} onClick={() => setTab('heads')}>조직장</button>
      <button type="button" role="tab" id={`${parentId}-members`} aria-selected={tab === 'members'} aria-controls={`${parentId}-members-panel`} onClick={() => setTab('members')}>조직원{panel ? ` ${panel.members.length}${panel.membersHasNext ? '+' : ''}` : ''}</button>
    </div>
    <div role="tabpanel" id={`${parentId}-${tab}-panel`} aria-labelledby={`${parentId}-${tab}`} className="wl-org-tabpanel">
      {!row.id ? <p className="hint">저장 후 조직장·조직원을 관리할 수 있습니다.</p>
        : failed ? <p className="notice error" role="alert">조직 상세를 불러오지 못했습니다. 화면을 새로 고쳐 주세요.</p>
          : !panel ? <p className="hint" role="status">불러오는 중…</p>
            : tab === 'heads'
              ? <OrganizationHeadSheet organization={{ id: row.id, name: stored?.name ?? row.name, code: row.code, active: stored?.active ?? row.active }}
                data={panel.heads} draft={draft} error={draft ? model.error ?? undefined : undefined}
                saved={!draft && model.headSaved === true && row.id === model.selectedOrganizationId}
                blockedReason={unsaved ? '조직도 시트의 변경을 먼저 저장하거나 취소하세요.' : undefined} />
              : <>
                {panel.members.length ? <table className="t-table wl-org-members">
                  <thead><tr><th scope="col">사번</th><th scope="col">이름</th></tr></thead>
                  <tbody>{panel.members.map(member => <tr key={member.id}><td>{member.employeeNo}</td><td>{member.employeeName}</td></tr>)}</tbody>
                </table> : <p className="hint">오늘 기준 소속 사원이 없습니다.</p>}
                <p><a href={`/admin/employees/bulk-edit?organizationId=${row.id}`}>인사정보 일괄관리에서 보기</a></p>
              </>}
    </div>
    </>}
  </section>;
}

/** 결재 단위 화면: 조직 계층은 읽기 전용, 결재 단위만 고른다. */
export function ApprovalUnitsPage({ model, busy = false }: { model: { organizationSheet: OrganizationSheet; error?: string | null }; busy?: boolean }) {
  const sheetModel = model.organizationSheet;
  const latest = useMemo(() => new Map(sheetModel.latestRows.map(row => [row.id, row])), [sheetModel.latestRows]);
  const [rows, setRows] = useState(() => toDrafts(sheetModel, latest));
  const [reason, setReason] = useState(sheetModel.reason);
  const [commandId, setCommandId] = useState(sheetModel.commandId);
  const [errors, setErrors] = useState(sheetModel.errors ?? []);
  const [confirming, setConfirming] = useState(() => (sheetModel.errors ?? []).some(error => error.field === 'reason'));
  const formId = useId();
  const sheet = useRef<WorklogSheetHandle>(null);
  const lines = useMemo(() => buildTree(treeItems(rows)), [rows]);
  const lineByKey = new Map(lines.map(line => [line.item.key, line]));
  const byKey = new Map(rows.map(row => [row.key, row]));
  const shown = visibleLines(lines, { collapsed: new Set(), query: '', includeInactive: false, pinned: new Set() }).map(line => byKey.get(line.item.key)!);
  const dirty = rows.filter(row => row.id && (row.approvalUnit ?? null) !== (latest.get(row.id)?.approvalUnit ?? null));
  const reasonError = errors.find(error => error.field === 'reason')?.message;
  const unsaved = dirty.length > 0 || reason.length > 0;
  useUnsavedGuard(unsaved);
  const serialize = (row: Draft) => {
    const stored = latest.get(row.id!)!;
    return { clientRowId: row.key, id: row.id, expectedVersion: row.expectedVersion, operation: 'UPDATE', code: stored.code,
      name: stored.name, parentId: stored.parentId, active: stored.active, sortOrder: stored.sortOrder ?? 0, approvalUnit: row.approvalUnit ?? '' };
  };
  const columns = [
    sheetStateColumn<Draft>(row => sheetStateOf(row, dirty.includes(row))),
    sheetColumn<Draft>({ colId: 'name', headerName: '조직명', minWidth: 260, flex: 2, sortable: false, filter: false, cellClass: 'wl-org-tree-col' },
      row => <TreeName line={lineByKey.get(row.key)} label={row.name} collapsed={false}><span>{row.name}</span></TreeName>),
    sheetColumn<Draft>({ colId: 'code', headerName: '조직코드', minWidth: 110, flex: 0, width: 120, sortable: false, filter: false }, row => row.code),
    sheetEditorColumn<Draft>({ colId: 'approvalUnit', headerName: '결재 단위', minWidth: 140, flex: 1, sortable: false, filter: false }, (row, index) => ({
      label: `결재 단위 ${index + 1}`, value: row.approvalUnit ?? '', options: [['', '미지정'], ...approvalUnits],
      changed: (row.approvalUnit ?? null) !== (latest.get(row.id!)?.approvalUnit ?? null),
      error: errors.find(item => item.clientRowId === row.key && item.field === 'approvalUnit')?.message,
      onChange: value => { setRows(current => current.map(item => item.key === row.key ? { ...item, approvalUnit: value || null } : item)); setCommandId(crypto.randomUUID()); },
    })),
  ];
  return <section className="wl-org-workspace" data-unsaved-changes={String(unsaved)}>
    <PageHeader title="결재 단위" help={<>
      <p>신청서코드의 '팀장까지/실장까지' 결재선이 끝나는 조직을 찾을 때 쓰는 단위입니다.</p>
      <p>조직 구조와 이름은 조직관리에서 바꿉니다. 사용 중인 조직만 표시합니다.</p>
    </>} actions={<a className="t-btn" href="/admin/organizations">조직관리</a>} />
    <Form id={formId} action="/admin/organizations/bulk" className="t-sheet-form" onSubmit={event => {
      if (!sheet.current?.validate() || dirty.length < 1 || dirty.length > PAGE_LIMIT) { event.preventDefault(); return; }
      if (!confirming) { event.preventDefault(); setConfirming(true); }
    }}>
      <input type="hidden" name="commandId" value={commandId} />
      <input type="hidden" name="view" value="approval-units" />
      <input type="hidden" name="rows" value={JSON.stringify(dirty.map(serialize))} />
      {!reasonError && (model.error || errors.length > 0) && <div className="notice error" role="alert" tabIndex={-1} data-error-focus="true">
        <p>{model.error ?? '입력을 확인해 주세요. 편집 내용은 보존되어 있습니다.'}</p>
      </div>}
      <WorklogSheet ref={sheet} label="결재 단위 시트" title="조직별 결재 단위" rows={shown} columns={columns} getRowId={row => row.key}
        find={false} changedIds={new Set(dirty.map(row => row.key))} errors={errors} scope="all"
        emptyMessage="사용 중인 조직이 없습니다."
        actions={<div className="w-sheet-tools" role="group" aria-label="결재 단위 편집">
          <button className="t-btn" type="button" disabled={!unsaved} onClick={() => {
            setRows(fromLatest(sheetModel.latestRows)); setReason(''); setErrors([]); setCommandId(crypto.randomUUID());
          }}>변경 취소</button>
          <button className="t-btn primary" type="submit" disabled={busy || dirty.length < 1 || dirty.length > PAGE_LIMIT}>저장</button>
        </div>} />
    </Form>
    {confirming && <SheetSaveDialog formId={formId} label="결재 단위 변경 사유" reason={reason} error={reasonError}
      counts={sheetChangeCounts(dirty)} busy={busy} onReasonChange={value => {
        setReason(value); setErrors(current => current.filter(error => error.field !== 'reason')); setCommandId(crypto.randomUUID());
      }} onClose={() => setConfirming(false)} />}
  </section>;
}

interface ChartVersion {
  id: string; name: string; validFrom: string; lastDay: string | null; status: 'PAST' | 'CURRENT' | 'FUTURE' | 'PENDING';
  applyError: string | null; version: number; nodeCount: number;
}
interface ChartModel {
  today: string; versions: ChartVersion[]; selected: ChartVersion | null; editable: boolean; sheet: OrganizationSheet | null;
  createForm: { commandId: string; validFrom: string | null; name: string; reason: string };
}
const versionStatus: Record<ChartVersion['status'], [string, string]> = {
  PAST: ['지난', 'gray'], CURRENT: ['적용중', 'green'], FUTURE: ['예정', 'blue'], PENDING: ['적용 대기', 'amber'],
};

/** 조직도관리: 왼쪽 시작일별 조직도 이력, 오른쪽 고른 조직도의 계층 시트 */
export function OrganizationChartPage({ data, busy = false }: { data: Record<string, unknown>; busy?: boolean }) {
  const m = data.organizationChart as ChartModel;
  const error = data.error as string | undefined;
  const [deleteCommand] = useState(() => crypto.randomUUID());
  const [createDisclosure, setCreateDisclosure] = useState<{ commandId: string; open: boolean }>();
  const createFormId = useId();
  const createStartId = useId();
  const createCommandId = m.createForm.commandId;
  const createFailed = Boolean(error) && Boolean(m.createForm.validFrom || m.createForm.reason);
  const createOpen = createDisclosure?.commandId === createCommandId
    ? createDisclosure.open
    : createFailed || !m.versions.length;

  useEffect(() => {
    if (createDisclosure?.open && createDisclosure.commandId === createCommandId) {
      document.getElementById(createStartId)?.focus();
    }
  }, [createDisclosure, createCommandId, createStartId]);

  const selected = m.selected;
  const aside = <aside className="wl-section wl-org-versions" aria-label="조직도 이력">
    <SectionHeader title="조직도 이력" count={m.versions.length} actions={
      <button type="button" className="t-btn wl-org-version-create" aria-expanded={createOpen} aria-controls={createFormId}
        disabled={busy} onClick={() => setCreateDisclosure({ commandId: createCommandId, open: !createOpen })}>
        <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true" focusable="false">
          <path d="M8 3v10M3 8h10" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
        </svg>
        새 조직도
      </button>
    } />
    <div id={createFormId} className="wl-org-version-form" hidden={!createOpen}>
      {createFailed && <ErrorNotice message={error} />}
      <Form key={createCommandId} action="/admin/organization-chart" className="wl-form">
        <input type="hidden" name="commandId" value={createCommandId} />
        <FormTable>
          <Field id={createStartId} label="시작일" name="validFrom" type="date" min={m.today} value={m.createForm.validFrom ?? ''} required />
          <Field label="조직도명" name="name" value={m.createForm.name} maxLength={120} placeholder="비우면 '시작일 조직도'" />
          <TextAreaField label="변경 사유" name="reason" value={m.createForm.reason} rows={2} maxLength={500} required />
        </FormTable>
        <p className="hint">시작일 직전 조직도를 복사해 만듭니다. 시작일이 오늘이면 바로 적용됩니다.</p>
        <div className="wl-form-actions"><button className="t-btn" type="submit" disabled={busy}>만들기</button></div>
      </Form>
    </div>
    <div className="wl-org-version-list" role="region" aria-label="조직도 이력 표" tabIndex={0}>
      <table className="t-table wl-org-version-table">
        <thead><tr><th scope="col">조직도명</th><th scope="col">시작일</th><th scope="col">종료일</th><th scope="col">상태</th></tr></thead>
        <tbody>{[...m.versions].reverse().map(version => {
          const [label, color] = versionStatus[version.status];
          return <tr key={version.id} aria-current={version.id === selected?.id ? 'true' : undefined}>
            <td><a href={`/admin/organization-chart?versionId=${version.id}`}>{version.name}</a></td>
            <td>{version.validFrom}</td><td>{version.lastDay ?? ''}</td>
            <td><span className={`t-tag ${color}`}>{label}</span>{version.applyError && <small className="wl-org-apply-error">{version.applyError}</small>}</td>
          </tr>;
        })}</tbody>
      </table>
    </div>
    {!m.versions.length && <p className="hint">아직 조직도가 없습니다. 새 조직도를 만드세요.</p>}
    {selected?.status === 'FUTURE' && <details className="wl-org-version-form">
      <summary>예정 조직도 삭제</summary>
      <Form action={`/admin/organization-chart/${selected.id}/delete`} className="wl-form">
        <input type="hidden" name="commandId" value={deleteCommand} />
        <input type="hidden" name="expectedVersion" value={selected.version} />
        <FormTable><TextAreaField label="삭제 사유" name="reason" rows={2} maxLength={500} required /></FormTable>
        <div className="wl-form-actions"><button className="t-btn" type="submit" disabled={busy}>{selected.name} 삭제</button></div>
      </Form>
    </details>}
  </aside>;
  if (!selected || !m.sheet) return <section className="wl-org-workspace">
    <PageHeader title="조직도관리" />
    <div className="wl-org-chart-layout">{aside}<p className="notice">조직도를 만들면 오른쪽에서 편집할 수 있습니다.</p></div>
  </section>;
  return <OrganizationWorkspacePage key={`${selected.id}-${selected.version}`} busy={busy}
    model={{ organizationSheet: m.sheet, error: createFailed ? undefined : error }}
    chart={{ versionId: selected.id, expectedVersion: selected.version, editable: m.editable, aside }} />;
}
