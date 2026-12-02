import { useEffect, useId, useMemo, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { Form, FormRow, FormTable } from '../ui';
import { fetchPage } from '../transport';
import { PageHeader } from '../components/PageHeader';
import { SectionHeader } from '../components/SectionHeader';
import { WorklogSheet, sheetColumn, sheetEditorColumn } from '../components/WorklogSheet';
import type { SheetEditorField, WorklogSheetHandle } from '../components/WorklogSheet';
import { SheetSaveDialog, sheetChangeCounts } from '../components/SheetSaveDialog';
import { sheetStateColumn, sheetStateOf } from '../components/SheetState';
import { approvalUnits } from './AdminTypes';
import { OrganizationHeadChart } from './OrganizationHeadChart';
import type { HeadChartData, HeadCommand, HeadPreview } from './OrganizationHeadChart';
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
  createdOrganizations?: { clientRowId: string; id: string; code: string }[];
  headSaved?: boolean; headCommand?: HeadCommand; headPreview?: HeadPreview; headError?: string; headConflict?: boolean;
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

export function OrganizationWorkspacePage({ model, busy = false }: { model: OrganizationWorkspaceModel; busy?: boolean }) {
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
  const [activeKey, setActiveKey] = useState<string | null>(model.selectedOrganizationId ?? null);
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
      label: `${caption} ${index + 1}`, value, disabled: row.operation === 'DEACTIVATE',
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
      <span className={`w-sheet-value wl-org-name${nameField.disabled ? ' w-sheet-readonly' : ' w-sheet-editable'}`}
        data-active-row={row.key === activeKey || undefined} aria-label={nameField.label} aria-readonly={false}
        aria-disabled={Boolean(nameField.disabled)} aria-invalid={Boolean(nameField.error)}
        data-changed={String(Boolean(nameField.changed))} title={nameField.error ?? row.name}>{row.name || '조직명 입력'}</span>
    </TreeName>;
  });
  const fixed = { sortable: false, filter: false } as const;
  const columns = [
    sheetStateColumn<Draft>(row => sheetStateOf(row, changed(row))),
    { ...sheetEditorColumn<Draft>({ ...fixed, colId: 'name', headerName: '조직명', minWidth: 260, flex: 2, cellClass: 'wl-org-tree-col' },
      (row, index) => field(row, index, 'name', '조직 이름', { maxLength: 120, required: true })),
    cellRenderer: nameRenderer.cellRenderer, cellRendererParams: nameRenderer.cellRendererParams },
    sheetEditorColumn<Draft>({ ...fixed, colId: 'code', headerName: '조직코드', minWidth: 110, flex: 0, width: 130 },
      (row, index) => ({ label: `조직 코드 ${index + 1}`, value: row.id ? row.code : '저장 시 자동 발급', readOnly: true, onChange: () => {} })),
    sheetColumn<Draft>({ ...fixed, colId: 'head', headerName: '조직장', minWidth: 100, flex: 1 },
      row => row.id ? model.organizationHeadsById?.[row.id]?.employeeName ?? '' : ''),
    sheetEditorColumn<Draft>({ ...fixed, colId: 'sortOrder', headerName: '순서', minWidth: 80, flex: 0, width: 84 },
      (row, index) => field(row, index, 'sortOrder', '순서', { type: 'number', min: 0, step: 1, required: true })),
    sheetColumn<Draft>({ ...fixed, colId: 'active', headerName: '사용', minWidth: 70, flex: 0, width: 72, cellClass: 'w-sheet-center' },
      (row, index) => <input className="t-sheet-check" type="checkbox" aria-label={`사용 ${index + 1}`} checked={row.active}
        disabled={row.operation === 'DEACTIVATE'} onChange={event => update(row.key, { active: event.target.checked })} />),
  ];
  const canAddChild = !active || (active.active && active.operation !== 'DEACTIVATE');
  const created = model.createdOrganizations ?? [];
  return <section className="wl-org-workspace" data-unsaved-changes={String(unsaved)}>
    <PageHeader title="조직관리" help={<>
      <p>왼쪽 조직도에서 상하위 구조를 편집하고, 선택한 조직의 조직장과 조직원을 오른쪽에서 관리하세요.</p>
      <p>한 번에 최대 50행을 저장합니다. 저장된 조직의 삭제는 이력을 보존하는 비활성 처리입니다.</p>
    </>} />
    {created.length > 0 && <p className="notice" role="status">새 조직 코드를 발급했습니다: {created.map((item, index) => <span key={item.clientRowId}>
      {index > 0 && ', '}<a href={`/admin/organizations?organizationId=${item.id}`}>{item.code}</a></span>)}</p>}
    <div className="wl-querybar" role="search" aria-label="조직 찾기">
      <div>
        <label htmlFor={searchId}>조직 검색</label>
        <input id={searchId} className="t-input" type="search" value={query} maxLength={120} placeholder="조직명 또는 코드"
          onChange={event => setQuery(event.target.value)} />
        <label className="wl-org-inactive"><input type="checkbox" checked={includeInactive}
          onChange={event => setIncludeInactive(event.target.checked)} /> 비활성 포함</label>
      </div>
      <div className="wl-querybar-actions" role="group" aria-label="조직도 펼침">
        <button type="button" className="t-btn" onClick={() => expandTo(1)}>1단계</button>
        <button type="button" className="t-btn" onClick={() => expandTo(null)}>전체 펼치기</button>
        <button type="button" className="t-btn" onClick={() => expandTo(0)}>전체 접기</button>
      </div>
    </div>
    <div className="wl-org-layout">
      <Form id={formId} action="/admin/organizations/bulk" onSubmit={submit} className="t-sheet-form wl-org-sheet">
        <input type="hidden" name="commandId" value={commandId} />
        <input type="hidden" name="rows" value={JSON.stringify(dirty.map(serialize))} />
        <input type="hidden" name="organizationId" value={active?.id ?? ''} />
        {!reasonError && (model.error || errors.length > 0) && <div className="notice error" role="alert" tabIndex={-1}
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
        <WorklogSheet ref={sheet} label="조직 편집 시트" title="조직도" count={rows.length} rows={shown} columns={columns}
          getRowId={row => row.key} find={false} onFocusRow={row => setActiveKey(row.key)}
          selectedIds={selected} onSelectionChange={setSelected} selectionLabel={(_row, index) => `${index + 1}행 선택`}
          changedIds={dirtyKeys} errors={errors} scope="all"
          emptyMessage="등록된 조직이 없습니다. 하위 조직 추가로 최상위 조직을 만드세요."
          actions={<div className="w-sheet-tools" role="group" aria-label="조직도 편집">
            <button className="t-btn" type="button" onClick={() => add(active?.key ?? null)}
              disabled={dirty.length >= PAGE_LIMIT || !canAddChild} title={canAddChild ? '선택한 조직 아래에 새 조직을 추가합니다.' : '비활성 조직 아래에는 추가할 수 없습니다.'}>하위 조직 추가</button>
            <button className="t-btn" type="button" onClick={() => add(active?.parentKey ?? null)}
              disabled={dirty.length >= PAGE_LIMIT}>같은 레벨 추가</button>
            <button className="t-btn" type="button" onClick={deactivate} disabled={selected.size === 0}
              title="저장 전 새 조직은 지우고 저장된 조직은 비활성 예정으로 표시합니다.">비활성화</button>
            <span className="w-sheet-divider" aria-hidden="true" />
            <button className="t-btn" type="button" onClick={cancel} disabled={!unsaved}>변경 취소</button>
            <button className="t-btn primary" type="submit" disabled={busy || dirty.length < 1 || dirty.length > PAGE_LIMIT || conflicts.length > 0}>저장</button>
          </div>} />
      </Form>
      <OrganizationDetail key={active?.key ?? 'none'} row={active} rows={rows} items={items} lineByKey={lineByKey} latest={latest}
        model={model} unsaved={unsaved} onMove={moveTo} />
    </div>
    {confirming && <SheetSaveDialog formId={formId} label="일괄 변경 사유" reason={reason} error={reasonError}
      counts={sheetChangeCounts(dirty)} busy={busy} onReasonChange={value => {
        setReason(value); setErrors(current => current.filter(error => error.field !== 'reason')); renew();
      }} onClose={() => setConfirming(false)} />}
  </section>;
}

function OrganizationDetail({ row, rows, items, lineByKey, latest, model, unsaved, onMove }: {
  row: Draft | undefined; rows: Draft[]; items: TreeInput[]; lineByKey: Map<string, TreeLine<TreeInput>>;
  latest: Map<string, Organization>; model: OrganizationWorkspaceModel; unsaved: boolean;
  onMove: (key: string, parentKey: string | null) => void;
}) {
  const parentId = useId();
  const [tab, setTab] = useState<'heads' | 'members'>('heads');
  const initial = model.organizationPanel && model.organizationPanel.organizationId === row?.id ? model.organizationPanel : undefined;
  const [panel, setPanel] = useState<Panel | undefined>(initial);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    if (!row?.id || panel?.organizationId === row.id) return;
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
    <p className="hint">왼쪽 조직도에서 조직을 선택하세요.</p>
  </section>;
  const names = new Map(rows.map(item => [item.key, item.name || '새 조직']));
  const path = (lineByKey.get(row.key)?.path ?? [row.key]).map(key => names.get(key)).join(' › ');
  const candidates = parentCandidates(items, row.key);
  const children = rows.filter(item => item.parentKey === row.key).length;
  const stored = row.id ? latest.get(row.id) : undefined;
  const headState = panel && panel.organizationId === model.selectedOrganizationId ? {
    command: model.headCommand, preview: model.headPreview, error: model.headError, conflict: model.headConflict, saved: model.headSaved,
  } : {};
  const memberCount = panel ? `${panel.members.length}${panel.membersHasNext ? '명 이상' : '명'}` : '-';
  return <section className="wl-section wl-org-detail" aria-label="선택 조직 상세">
    <SectionHeader title={row.name || '새 조직'} />
    <FormTable>
      <FormRow label="조직코드">{row.id ? row.code : '저장 시 발급'}</FormRow>
      <FormRow label="상위 조직" htmlFor={parentId}>
        <select id={parentId} className="t-select" value={row.parentKey ?? ''} disabled={row.operation === 'DEACTIVATE'}
          onChange={event => onMove(row.key, event.target.value || null)}>
          <option value="">최상위 조직</option>
          {row.parentKey && !candidates.some(item => item.key === row.parentKey) && <option value={row.parentKey}>{names.get(row.parentKey)} (현재값)</option>}
          {candidates.map(item => <option key={item.key} value={item.key}>
            {'  '.repeat(lineByKey.get(item.key)?.depth ?? 0)}{item.name || '새 조직'}{item.code ? ` · ${item.code}` : ''}</option>)}
        </select>
      </FormRow>
      <FormRow label="경로"><span className="wl-org-path">{path}</span></FormRow>
      <FormRow label="하위·인원">하위 조직 {children}개 · 소속 {memberCount}</FormRow>
    </FormTable>
    <div className="wl-org-tabs" role="tablist" aria-label="선택 조직 관리">
      <button type="button" role="tab" id={`${parentId}-heads`} aria-selected={tab === 'heads'} aria-controls={`${parentId}-heads-panel`} onClick={() => setTab('heads')}>조직장</button>
      <button type="button" role="tab" id={`${parentId}-members`} aria-selected={tab === 'members'} aria-controls={`${parentId}-members-panel`} onClick={() => setTab('members')}>조직원{panel ? ` ${panel.members.length}${panel.membersHasNext ? '+' : ''}` : ''}</button>
    </div>
    <div role="tabpanel" id={`${parentId}-${tab}-panel`} aria-labelledby={`${parentId}-${tab}`} className="wl-org-tabpanel">
      {!row.id ? <p className="hint">저장 후 조직장·조직원을 관리할 수 있습니다.</p>
        : failed ? <p className="notice error" role="alert">조직 상세를 불러오지 못했습니다. 화면을 새로 고쳐 주세요.</p>
          : !panel ? <p className="hint" role="status">불러오는 중…</p>
            : tab === 'heads'
              ? <OrganizationHeadChart chart={{ today: panel.heads.today, organizationId: row.id, q: '', page: 0 }}
                organization={{ id: row.id, name: stored?.name ?? row.name, code: row.code, active: stored?.active ?? row.active }}
                data={panel.heads} returnView="organizations" {...headState}
                blockedReason={unsaved ? '조직도 시트의 변경을 먼저 저장하거나 취소하세요.' : undefined} />
              : <>
                {panel.members.length ? <table className="t-table wl-org-members">
                  <thead><tr><th scope="col">사번</th><th scope="col">이름</th></tr></thead>
                  <tbody>{panel.members.map(member => <tr key={member.id}><td>{member.employeeNo}</td><td>{member.employeeName}</td></tr>)}</tbody>
                </table> : <p className="hint">오늘 기준 소속 사원이 없습니다.</p>}
                <p><a href={`/admin/employees/bulk-edit?organizationId=${row.id}`}>인사정보 일괄관리에서 보기</a></p>
              </>}
    </div>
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
