import { useId, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import type { ColDef } from 'ag-grid-community';
import { Form } from '../ui';
import { WorklogSheet, sheetColumn, sheetEditorColumn } from '../components/WorklogSheet';
import type { WorklogSheetHandle } from '../components/WorklogSheet';
import { SheetSaveDialog, sheetChangeCounts } from '../components/SheetSaveDialog';
import { sheetStateColumn, sheetStateOf } from '../components/SheetState';
import type { SheetEditorField } from '../components/SheetCellEditor';
import { lastDay } from './OrganizationHeadChart';
import type { HeadChartData } from './OrganizationHeadChart';

export interface HeadSheetRow { clientRowId: string; id?: string | null; operation: 'CREATE' | 'UPDATE' | 'DEACTIVATE'; employeeId: string; validFrom: string; lastDay: string }
export interface HeadSheetDraft { organizationId: string; commandId: string; reason: string; rows: HeadSheetRow[]; errors: { clientRowId: string; field: string; message: string }[] }
type Period = 'past' | 'current' | 'future';
type Key = 'validFrom' | 'lastDay' | 'employeeId';
const periodText: Record<Period, string> = { past: '지난', current: '현재', future: '예정' };

/** 변경·취소된 이력을 뺀 담당 기간. 종료일자는 마지막 담당일(validTo 전날)이다. */
export function headSheetRows(data: HeadChartData): HeadSheetRow[] {
  return data.history.filter(row => row.supersededAt == null).sort((a, b) => a.validFrom.localeCompare(b.validFrom))
    .map(row => ({ clientRowId: row.id, id: row.id, operation: 'UPDATE', employeeId: row.employeeId, validFrom: row.validFrom, lastDay: lastDay(row.validTo) ?? '' }));
}

function periodOf(row: { validFrom: string; lastDay: string }, today: string): Period {
  if (row.validFrom > today) return 'future';
  return row.lastDay && row.lastDay < today ? 'past' : 'current';
}

function restore(stored: HeadSheetRow[], draft?: HeadSheetDraft) {
  if (!draft) return stored;
  const changed = draft.rows.map(row => ({ ...row, id: row.id ?? null, employeeId: row.employeeId ?? '', validFrom: row.validFrom ?? '', lastDay: row.lastDay ?? '' }));
  return [...stored.map(row => changed.find(item => item.id === row.id) ?? row), ...changed.filter(row => !row.id)];
}

export function OrganizationHeadSheet({ organization, data, draft, error, saved, blockedReason, busy = false }: {
  organization: { id: string; name: string; code: string; active: boolean };
  data: HeadChartData; draft?: HeadSheetDraft; error?: string; saved?: boolean; blockedReason?: string; busy?: boolean;
}): ReactNode {
  const stored = headSheetRows(data);
  const original = new Map(stored.map(row => [row.id!, row]));
  const names = new Map(data.history.map(row => [row.employeeId, row.employeeName]));
  const [rows, setRows] = useState(() => restore(stored, draft));
  const [reason, setReason] = useState(draft?.reason ?? '');
  const [commandId, setCommandId] = useState(draft?.commandId ?? data.form.commandId);
  const [errors, setErrors] = useState(draft?.errors ?? []);
  const [selected, setSelected] = useState(new Set<string>());
  const [confirming, setConfirming] = useState(false);
  const formId = useId();
  const sheet = useRef<WorklogSheetHandle>(null);
  const blocked = Boolean(blockedReason);
  const renew = () => setCommandId(crypto.randomUUID());
  const periodOfRow = (row: HeadSheetRow) => periodOf(row.id ? original.get(row.id) ?? row : row, data.today);
  const changed = (row: HeadSheetRow) => {
    const before = row.id ? original.get(row.id) : undefined;
    return !before || row.operation !== 'UPDATE' || (['validFrom', 'lastDay', 'employeeId'] as const).some(key => row[key] !== before[key]);
  };
  const dirty = rows.filter(changed);
  const unsaved = dirty.length > 0 || reason.length > 0;

  function update(rowId: string, key: Key, value: string) {
    setRows(current => current.map(row => row.clientRowId === rowId ? { ...row, [key]: value } : row));
    setErrors(current => current.filter(item => item.clientRowId !== rowId || item.field !== key));
    renew();
  }
  function add() {
    const row: HeadSheetRow = { clientRowId: crypto.randomUUID(), id: null, operation: 'CREATE', employeeId: '', validFrom: data.today, lastDay: '' };
    setRows(current => [...current, row]); renew();
    setTimeout(() => sheet.current?.focusCell(row.clientRowId, 'employeeId'), 0);
  }
  function remove() {
    setRows(current => current.filter(row => row.id || !selected.has(row.clientRowId))
      .map(row => selected.has(row.clientRowId) && row.id && periodOfRow(row) === 'future' ? { ...row, operation: 'DEACTIVATE' } : row));
    setSelected(new Set()); renew();
  }
  function cancel() {
    setRows(stored); setReason(''); setErrors([]); setSelected(new Set()); setConfirming(false); renew();
  }
  function submit(event: FormEvent) {
    if (blocked || !dirty.length || (sheet.current && !sheet.current.validate())) { event.preventDefault(); return; }
    if (!confirming) { event.preventDefault(); setConfirming(true); }
  }
  function editorField(row: HeadSheetRow, index: number, key: Key, label: string): SheetEditorField {
    const period = periodOfRow(row);
    const editable = !blocked && row.operation !== 'DEACTIVATE' && (period === 'future' || !row.id || (period === 'current' && key === 'lastDay'));
    const before = row.id ? original.get(row.id) : undefined;
    const options = key === 'employeeId' ? [
      ...(row.employeeId && !data.candidates.some(person => person.id === row.employeeId) ? [[row.employeeId, `${names.get(row.employeeId) ?? row.employeeId} (현재값)`] as const] : []),
      ...data.candidates.map(person => [person.id, `${person.employeeNo} · ${person.employeeName}`] as const),
    ] : undefined;
    return {
      label: `${label} ${index + 1}`, value: row[key], options, readOnly: !editable,
      type: key === 'employeeId' ? 'text' : 'date', required: key !== 'lastDay',
      min: key === 'validFrom' ? data.today : key === 'lastDay' ? (row.validFrom > data.today ? row.validFrom : data.today) : undefined,
      changed: !before || row[key] !== before[key],
      onChange: value => update(row.clientRowId, key, value),
    };
  }
  const column = (key: Key, headerName: string, extra: ColDef<HeadSheetRow> = {}) =>
    sheetEditorColumn<HeadSheetRow>({ colId: key, headerName, minWidth: key === 'employeeId' ? 180 : 130, ...extra },
      (row, index) => editorField(row, index, key, headerName));
  const columns = [
    sheetStateColumn<HeadSheetRow>(row => sheetStateOf(row, changed(row))),
    column('validFrom', '시작일자'),
    column('lastDay', '종료일자', { headerTooltip: '마지막 담당일' }),
    column('employeeId', '조직장'),
    sheetColumn<HeadSheetRow>({ colId: 'period', headerName: '구분', width: 90, minWidth: 90, flex: 0, cellClass: 'w-sheet-center',
      valueGetter: ({ data: row }) => row ? periodText[periodOfRow(row)] : '' }, row => periodText[periodOfRow(row)]),
  ];
  const payload = dirty.map(({ clientRowId, id, operation, employeeId, validFrom, lastDay: last }) =>
    ({ clientRowId, id: id ?? null, operation, employeeId, validFrom, lastDay: last }));
  const otherErrors = errors.filter(item => !['validFrom', 'lastDay', 'employeeId'].includes(item.field));
  return <div className="t-org-sheet" data-unsaved-changes={String(unsaved)}>
    {saved && !unsaved && <p className="notice" role="status">조직장 변경을 저장했습니다.</p>}
    {blockedReason && <p className="notice" role="status">{blockedReason}</p>}
    {(error || otherErrors.length > 0) && <div className="notice error" role="alert" tabIndex={-1}>
      {error && <p>{error}</p>}
      {otherErrors.filter(item => item.message !== error).map((item, index) => <p key={index}>{item.message}</p>)}
    </div>}
    <Form id={formId} action="/admin/organization-heads/sheet" onSubmit={submit} className="t-sheet-form">
      <input type="hidden" name="commandId" value={commandId} />
      <input type="hidden" name="organizationId" value={organization.id} />
      <input type="hidden" name="expectedVersion" value={data.form.expectedVersion ?? ''} />
      <input type="hidden" name="rows" value={JSON.stringify(payload)} />
      <WorklogSheet ref={sheet} label={`${organization.name} 조직장 시트`} rows={rows} columns={columns} getRowId={row => row.clientRowId}
        selectedIds={selected} onSelectionChange={setSelected} selectionLabel={(_row, index) => `${index + 1}행 선택`}
        isRowSelectable={row => !blocked && (!row.id || periodOfRow(row) === 'future')}
        changedIds={new Set(dirty.map(row => row.clientRowId))} errors={errors} find={false}
        emptyMessage="등록된 조직장이 없습니다. 행 추가 버튼으로 추가하세요."
        actions={blocked ? undefined : <div className="w-sheet-tools" role="group" aria-label="조직장 시트 편집">
          <button type="button" className="t-btn" onClick={add} disabled={busy}>행 추가</button>
          <button type="button" className="t-btn" onClick={remove} disabled={busy || !selected.size} title="새 행은 지우고 예정 행은 삭제 예정으로 표시합니다.">삭제</button>
          <span className="w-sheet-divider" aria-hidden="true" />
          <button type="button" className="t-btn" onClick={cancel} disabled={busy || !unsaved}>변경 취소</button>
          <button type="submit" className="t-btn primary" disabled={busy || !dirty.length}>저장</button>
        </div>} />
      <p className="hint">종료일자는 마지막 담당일입니다. 비우면 다음 예약·재직 기간이 허용하는 날까지 담당합니다.</p>
    </Form>
    {confirming && <SheetSaveDialog formId={formId} label="조직장 변경 사유" reason={reason} counts={sheetChangeCounts(dirty)} busy={busy}
      onReasonChange={value => { setReason(value); renew(); }} onClose={() => setConfirming(false)} />}
  </div>;
}
