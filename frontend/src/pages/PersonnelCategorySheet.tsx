import { useContext, useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { ColDef } from 'ag-grid-community';
import { Modal } from '../components/Modal';
import { WorklogSheet, sheetColumn, sheetEditorColumn, type SheetEditorField, type SheetFieldError, type WorklogSheetHandle } from '../components/WorklogSheet';
import { fetchPage } from '../transport';
import { CsrfContext, ErrorNotice, Field, SelectField } from '../ui';
import type { Employee } from './AdminTypes';
import type { PersonnelTabId } from './AdminPersonnelPage';
import { appointmentEndDate, educationLevelNames, educationStatusNames, type PersonalDetailsModel } from './PersonalDetails';
import { choices as personnelFieldChoices, educationLevels, educationStatuses } from './PersonnelTabEditor';
import './PersonnelCategorySheet.css';

export const personnelCategories: Record<PersonnelTabId, string> = {
  basic: '기본사항', appointments: '발령내역', family: '가족사항', education: '학력사항',
  qualification: '자격사항', language: '어학사항', contact: '주소·연락처',
};

const headings = {
  appointments: ['소속 조직', '발령 종류', '시작일', '종료일'],
  family: ['관계', '가족 이름', '가족 생년월일'],
  education: ['학교명', '학력 구분', '전공', '학적 상태', '입학일', '졸업일'],
  qualification: ['자격명', '발급 기관', '취득일', '만료일'],
  language: ['언어·시험명', '등급·점수', '취득일', '만료일'],
  contact: ['기본주소', '휴대전화', '이메일'],
};

export interface CategoryRecord {
  employeeId: string;
  recordId?: string | null;
  cells: string[];
  fields?: Record<string, string | null>;
}
type Category = PersonnelTabId;
type EditedCategory = Exclude<Category, 'appointments'>;
type ReviewRow = { employee: Employee; record?: CategoryRecord };

export interface BasicVersions { employeeVersion: number; personnelVersion: number }
type PersonnelCodeField = 'gradeName' | 'positionName' | 'jobName';
export type PersonnelCodeOptions = Record<PersonnelCodeField, { code: string; name: string }[]>;
interface BasicContext {
  versions?: Record<string, BasicVersions>;
  codeOptions?: PersonnelCodeOptions;
  organizationNames: Record<string, string>;
  onboardingIds: Record<string, string>;
  exportSelection?: (ids: Set<string>) => void;
  onDirtyChange?: (dirty: boolean) => void;
}

interface CategoryProps {
  category: Category; employees: Employee[]; records: CategoryRecord[]; pagination: ReactNode;
  busy: boolean; publicDemo?: boolean; onOpen: (employee: Employee, recordId?: string | null) => void;
  versions?: Record<string, number>; today?: string; reload?: () => void;
  basicContext?: BasicContext;
}

type Cell = { key: string; label: string; codeField?: PersonnelCodeField } &
  Pick<SheetEditorField, 'type' | 'options' | 'maxLength' | 'required' | 'min'>;
const pick = (key: string, label: string, options: NonNullable<SheetEditorField['options']>, required = false): Cell =>
  ({ key, label, options: [['', '선택'], ...options], required });
const text = (key: string, label: string, maxLength: number, required = false): Cell => ({ key, label, maxLength, required });
const date = (key: string, label: string): Cell => ({ key, label, type: 'date' });
const codePick = (key: PersonnelCodeField, label: string): Cell => ({ key, label, codeField: key });
const historyDates = [date('effectiveFrom', '취득일'), date('effectiveTo', '만료일')];
const editorColumns: Record<EditedCategory, Cell[]> = {
  basic: [
    text('displayName', '이름', 120, true), { ...date('joinedOn', '입사일'), required: true }, date('leftOn', '퇴사일'),
    { key: 'employmentFlag', label: '재직여부' }, { key: 'organization', label: '현재 소속' },
    codePick('gradeName', '직급'), codePick('positionName', '직책'), codePick('jobName', '직무'),
    { key: 'employmentStatus', label: '재직 상태', options: personnelFieldChoices.employment },
    date('effectiveFrom', '재직 상태 적용일'),
    text('englishName', '영문성명', 120), date('birthDate', '생년월일'),
    { key: 'admissionType', label: '입사구분', options: personnelFieldChoices.admission },
    { key: 'recognizedMonths', label: '인정경력 (개월)', type: 'number', min: 0 },
    date('groupJoinedOn', '그룹입사일'), { key: 'maritalStatus', label: '결혼여부', options: personnelFieldChoices.marital },
    date('marriedOn', '결혼일자'), { key: 'veteranStatus', label: '보훈여부', options: personnelFieldChoices.yesNo },
    { key: 'disabilityStatus', label: '장애여부', options: personnelFieldChoices.yesNo },
    { key: 'militaryStatus', label: '병역여부', options: personnelFieldChoices.military }, text('militaryBranch', '군별', 60),
  ],
  family: [pick('relationship', '관계', personnelFieldChoices.relationship, true),
    text('familyName', '가족 이름', 120), date('familyBirthDate', '가족 생년월일'),
    date('effectiveFrom', '적용 시작일'), date('effectiveTo', '종료일')],
  education: [text('title', '학교명', 120, true), pick('educationLevel', '학력 구분', educationLevels),
    text('major', '전공', 120), pick('educationStatus', '학적 상태', educationStatuses),
    date('effectiveFrom', '입학일'), date('effectiveTo', '졸업일')],
  qualification: [text('title', '자격명', 120, true), text('detail', '발급 기관', 177), ...historyDates],
  language: [text('title', '언어·시험명', 120, true), text('detail', '등급·점수', 177), ...historyDates],
  contact: [text('postalCode', '우편번호', 20), text('address', '기본주소', 200), text('mobilePhone', '휴대전화', 40),
    text('contactEmail', '이메일', 254)],
};

function reviewRows(employees: Employee[], records: CategoryRecord[], singleton = false): ReviewRow[] {
  const byEmployee = new Map<string, CategoryRecord[]>();
  for (const record of records) {
    const entries = byEmployee.get(record.employeeId);
    if (entries) entries.push(record);
    else byEmployee.set(record.employeeId, [record]);
  }
  return employees.flatMap<ReviewRow>(employee => {
    const found = byEmployee.get(employee.id);
    return found ? (singleton ? found.slice(0, 1) : found).map(record => ({ employee, record })) : [{ employee }];
  });
}

function ReviewCategorySheet({ category, employees, records, pagination, busy, publicDemo, onOpen }: CategoryProps & { category: Exclude<Category, 'basic'> }) {
  const rows = reviewRows(employees, records, category === 'contact');
  const label = personnelCategories[category];
  const readOnly = category === 'appointments' || publicDemo;
  const headers = category === 'education' && records.some(record => record.cells[6])
    ? [...headings.education, '기존 상세']
    : category === 'family' && publicDemo ? headings.family.slice(0, 2) : headings[category];
  function value(row: ReviewRow, index: number) {
    if (category === 'family' && index === 2) return row.record?.fields?.familyBirthDate ?? '';
    const text = row.record?.cells[index] ?? '';
    if (category === 'appointments' && index === 3 && text) return appointmentEndDate(text);
    if (category === 'education' && index === 1) return educationLevelNames[text] ?? text;
    if (category === 'education' && index === 3) return educationStatusNames[text] ?? text;
    return text;
  }
  return <div className="t-sheet-compact">
    <WorklogSheet label={`${label} 시트`} title={`${label} 목록`} rows={rows} pagination={pagination}
      getRowId={row => row.record?.recordId ?? row.employee.id}
      emptyMessage="조회 조건에 맞는 사원이 없습니다."
      columns={[
        { colId: 'employeeNo', headerName: '사번', minWidth: 90, width: 100, flex: 0, valueGetter: ({ data }) => data?.employee.employeeNo },
        { colId: 'displayName', headerName: '이름', minWidth: 110, width: 132, flex: 0, valueGetter: ({ data }) => data?.employee.displayName },
        ...headers.map((headerName, index) => sheetColumn<ReviewRow>({
          colId: `value-${index}`, headerName, minWidth: 102,
          valueGetter: ({ data }) => data ? value(data, index) : '',
        }, row => value(row, index) || '—')),
        ...(category === 'family' ? [] : [sheetColumn<ReviewRow>({ colId: 'edit', headerName: readOnly ? '상세' : '관리', width: 90, minWidth: 80, flex: 0, sortable: false, filter: false,
          suppressKeyboardEvent: ({ data, event }) => {
            if (event.target instanceof HTMLButtonElement) return event.key === 'Enter' || event.key === ' ';
            if (!data || event.key !== 'Enter') return false;
            event.preventDefault();
            if (!busy) onOpen(data.employee, data.record?.recordId);
            return true;
          },
        }, row => <button type="button" aria-haspopup="dialog" disabled={busy}
          aria-label={`${row.employee.displayName} ${label} ${readOnly ? '보기' : row.record ? '변경' : '등록'}`}
          onClick={() => onOpen(row.employee, row.record?.recordId)}>
          {readOnly ? '보기' : row.record ? '변경' : '등록'}
        </button>)]),
      ]} />
  </div>;
}

interface EditedRow extends ReviewRow {
  id: string;
  original: Record<string, string>;
  values: Record<string, string>;
  operation: 'UPSERT' | 'DELETE';
  newRow?: true;
}

const maxChanges = 50;
const fieldChanges = (row: EditedRow) => Object.fromEntries(
  Object.entries(row.values).filter(([key, value]) => (row.original[key] ?? '') !== value),
);
const changed = (row: EditedRow) => row.newRow || row.operation === 'DELETE' || Object.keys(fieldChanges(row)).length > 0;
const emptyRow = ({ record, newRow }: EditedRow) => !record?.recordId && !newRow;
function AddressDetail({ row, version, close, apply }: {
  row: EditedRow; version: number; close: () => void; apply: (value: string, original: string) => void;
}) {
  const [original, setOriginal] = useState<string | undefined>(row.original.addressDetail);
  const [value, setValue] = useState(row.values.addressDetail ?? '');
  const [error, setError] = useState('');
  useEffect(() => {
    if (original !== undefined) return;
    const controller = new AbortController();
    const url = '/admin/employees/' + encodeURIComponent(row.employee.id) + '/personnel?tab=contact';
    void fetchPage(url, { signal: controller.signal }).then(({ envelope, status }) => {
      if (controller.signal.aborted) return;
      const details = envelope.data.personalDetails as PersonalDetailsModel | undefined;
      if (status !== 200 || envelope.page !== 'org/personnel' || details?.employeeId !== row.employee.id) {
        throw new Error('해당 사원의 상세정보를 조회할 수 없습니다.');
      }
      if (details.version !== version) throw new Error('상세정보가 변경되었습니다. 최신 목록을 조회해 주세요.');
      const current = (details.currentForm ?? details.form).addressDetail ?? '';
      setOriginal(current); setValue(current);
    }).catch(failure => {
      if (!controller.signal.aborted) setError(failure instanceof Error ? failure.message : '상세정보를 조회하지 못했습니다.');
    });
    return () => controller.abort();
  }, [original, row.employee.id, version]);
  const changedValue = original !== undefined && value !== (row.values.addressDetail ?? original);
  const dismiss = () => { if (!changedValue || window.confirm('입력한 상세정보를 버리고 닫을까요?')) close(); };
  return <Modal title={`${row.employee.displayName} 상세주소`} size="s" onClose={dismiss} footer={<>
    <button type="button" className="t-btn" onClick={dismiss}>취소</button>
    <button type="button" className="t-btn primary" disabled={original === undefined}
      onClick={() => { if (changedValue && original !== undefined) apply(value, original); else close(); }}>반영</button>
  </>}>
    <ErrorNotice message={error} />
    {original === undefined && !error && <p role="status">상세정보 조회 중</p>}
    {original !== undefined && <div className="t-personnel-category-field" data-unsaved-changes={String(changedValue)}>
      <Field label="상세주소" value={value} maxLength={200} onChange={event => setValue(event.target.value)} />
    </div>}
  </Modal>;
}

function EditCategorySheet({
  category, employees, records, pagination, busy, versions, today, reload, onOpen, basicContext,
}: Omit<CategoryProps, 'category' | 'versions'> & { category: EditedCategory; versions: Record<string, number> }) {
  const csrf = useContext(CsrfContext);
  const table = useRef<WorklogSheetHandle>(null);
  const savingRequest = useRef(false);
  const refreshRequested = useRef(false);
  const basic = category === 'basic';
  const family = category === 'family';
  const contact = category === 'contact';
  const singleton = basic || contact;
  const labels = editorColumns[category];
  const label = personnelCategories[category];
  const initialRows = () => reviewRows(employees, records, singleton).map<EditedRow>(row => {
    const basicFallback: Record<string, string | null> = basic ? {
      displayName: row.employee.displayName, joinedOn: row.employee.joinedOn, leftOn: row.employee.leftOn,
    } : {};
    const visible = Object.fromEntries(labels.map(({ key, options }) => {
      const value = row.record?.fields?.[key] ?? basicFallback[key] ?? '';
      return [key, options && value === 'UNKNOWN' ? '' : value];
    }));
    return { ...row, id: singleton ? row.employee.id : row.record?.recordId ?? row.employee.id, original: visible, values: visible, operation: 'UPSERT' };
  });
  const [rows, setRows] = useState(initialRows);
  const [selected, setSelected] = useState(new Set<string>());
  const [commandId, setCommandId] = useState(() => crypto.randomUUID());
  const [reason, setReason] = useState('');
  const [errors, setErrors] = useState<SheetFieldError[]>([]);
  const [message, setMessage] = useState('');
  const [adding, setAdding] = useState<string>();
  const [privateRow, setPrivateRow] = useState<EditedRow>();
  const [saving, setSaving] = useState(false);
  const [committed, setCommitted] = useState(false);
  const pending = committed ? [] : rows.filter(changed);
  const unsaved = pending.length > 0;
  const blocked = busy || saving || committed;
  const canEdit = (row: EditedRow) => !blocked && Number.isInteger(versions[row.employee.id]) && (!basic || !!basicContext?.versions?.[row.employee.id]) &&
    (changed(row) || pending.length < maxChanges);
  const editableEmployees = employees.filter(employee => Number.isInteger(versions[employee.id]));

  useEffect(() => {
    const guard = (event: BeforeUnloadEvent) => {
      if (unsaved || saving || document.querySelector('.t-personnel-category-field[data-unsaved-changes="true"]')) event.preventDefault();
    };
    window.addEventListener('beforeunload', guard);
    return () => window.removeEventListener('beforeunload', guard);
  }, [unsaved, saving]);
  useEffect(() => {
    if (!committed || saving || refreshRequested.current) return;
    refreshRequested.current = true;
    reload?.();
  }, [committed, saving, reload]);
  useEffect(() => { basicContext?.onDirtyChange?.(unsaved); }, [basicContext?.onDirtyChange, unsaved]);

  function update(row: EditedRow, key: string, value: string, initial?: string) {
    setRows(current => current.map(item => item.id === row.id ? { ...item,
      original: initial === undefined ? item.original : { ...item.original, [key]: initial },
      values: { ...item.values, [key]: value },
    } : item));
    setErrors(current => current.filter(error => error.clientRowId !== row.id));
    setCommandId(crypto.randomUUID());
  }

  function add(employee: Employee) {
    if (blocked || pending.length >= maxChanges || !Number.isInteger(versions[employee.id])) return;
    const id = crypto.randomUUID();
    setRows(current => [...current.filter(row => row.employee.id !== employee.id || !emptyRow(row)),
      { id, employee, original: {}, values: {}, operation: 'UPSERT', newRow: true }]);
    setAdding(undefined);
    setCommandId(crypto.randomUUID());
    setTimeout(() => table.current?.focusCell(id, labels[0].key), 0);
  }

  function remove() {
    const next: EditedRow[] = rows.filter(row => !selected.has(row.id) || !row.newRow)
      .map(row => selected.has(row.id) && !emptyRow(row) && Number.isInteger(versions[row.employee.id]) ? { ...row, operation: 'DELETE' } : row);
    if (next.filter(changed).length > maxChanges) { setMessage('한 번에 최대 50행을 저장할 수 있습니다.'); return; }
    const present = new Set(next.map(row => row.employee.id));
    setRows([...next, ...initialRows().filter(row => emptyRow(row) && !present.has(row.employee.id))]);
    setSelected(new Set());
    setCommandId(crypto.randomUUID());
  }

  function cancel() {
    setRows(initialRows()); setReason(''); setSelected(new Set()); setErrors([]); setMessage('');
    if (basic) basicContext?.exportSelection?.(new Set());
    setCommandId(crypto.randomUUID());
  }

  function saveFields(row: EditedRow) {
    const fields = fieldChanges(row);
    if (basic && fields.effectiveFrom && !('employmentStatus' in fields) && row.values.employmentStatus) {
      fields.employmentStatus = row.values.employmentStatus;
    }
    return fields;
  }

  async function save() {
    if (blocked || savingRequest.current || !unsaved || pending.length > maxChanges) return;
    savingRequest.current = true;
    setSaving(true);
    setMessage('');
    setErrors([]);
    try {
      const response = await fetch('/admin/employees/bulk-edit/personnel', {
        method: 'POST', credentials: 'same-origin', cache: 'no-store',
        headers: { Accept: 'application/json', 'Content-Type': 'application/json', [csrf.headerName]: csrf.token },
        body: JSON.stringify({ commandId, category, changeReason: reason || undefined, changes: pending.map(row => ({
          clientRowId: row.id, employeeId: row.employee.id, recordId: singleton ? undefined : row.record?.recordId || undefined,
          detailsVersion: versions[row.employee.id], operation: row.operation,
          ...(basic ? basicContext?.versions?.[row.employee.id] : undefined),
          fields: row.operation === 'UPSERT' ? saveFields(row) : undefined,
        })) }),
      });
      const data = await response.json().catch(() => null);
      if (response.ok && !response.redirected && data && typeof data === 'object' && !Array.isArray(data) && !data.page) setCommitted(true);
      else {
        setMessage(typeof data?.message === 'string' ? data.message : '일괄 저장 결과를 확인할 수 없습니다. 다시 확인해 주세요.');
        if (Array.isArray(data?.errors)) setErrors(data.errors.map((row: { clientRowId: string; message: string }) =>
          ({ ...row, field: 'state' })));
      }
    } catch {
      setMessage('일괄 저장 결과를 확인할 수 없습니다. 같은 내용으로 다시 확인해 주세요.');
    } finally {
      setSaving(false);
      savingRequest.current = false;
    }
  }

  const status = (row: EditedRow) => {
    if (committed) return '';
    if (row.operation === 'DELETE') return '삭제 예정';
    if (row.newRow) return '신규';
    return changed(row) ? '수정' : '';
  };
  const maySelect = (row: EditedRow) => basic || (!emptyRow(row) && row.operation !== 'DELETE' && Number.isInteger(versions[row.employee.id]));
  const hasEditableValues = (row: EditedRow) => singleton || !emptyRow(row);
  function actionFor(row: EditedRow) {
    if (committed) return;
    if (row.operation === 'DELETE') return 'undo';
    if (!hasEditableValues(row)) return 'add';
    if (contact) return 'address';
  }
  function rowAction(row: EditedRow) {
    if (blocked) return;
    const action = actionFor(row);
    if (action === 'undo') {
      setRows(current => current.map(item => item.id === row.id ? { ...item, operation: 'UPSERT' } : item));
      setErrors(current => current.filter(error => error.clientRowId !== row.id));
      setCommandId(crypto.randomUUID());
    } else if (canEdit(row)) {
      if (action === 'add') add(row.employee);
      else if (action === 'address') setPrivateRow(row);
    }
  }
  const handleRowActionKey: NonNullable<ColDef<EditedRow>['suppressKeyboardEvent']> = ({ data, event }) => {
    if (event.target instanceof HTMLButtonElement) return event.key === 'Enter' || event.key === ' ';
    if (!data || event.key !== 'Enter' || !actionFor(data)) return false;
    event.preventDefault(); rowAction(data); return true;
  };
  function renderRowAction(row: EditedRow) {
    const action = actionFor(row);
    if (action === 'undo') return <button type="button" disabled={blocked} onClick={() => rowAction(row)}>삭제 취소</button>;
    if (action === 'add') return <button type="button" disabled={!canEdit(row)} onClick={() => rowAction(row)}>추가</button>;
    if (action === 'address') return <button type="button" aria-haspopup="dialog" disabled={!canEdit(row)}
      aria-label={`${row.employee.displayName} 상세주소`} onClick={() => rowAction(row)}>상세주소</button>;
  }
  const employment = ({ employee }: EditedRow) => today
    ? employee.joinedOn <= today && (!employee.leftOn || employee.leftOn >= today) ? '재직' : '비재직'
    : '—';
  const organizationName = ({ employee }: EditedRow) => basicContext?.organizationNames[employee.id] ?? '미배정';
  const hasSelection = !singleton || (basic && !!basicContext?.exportSelection);
  const canSave = Object.keys(versions).length > 0 && (!basic || !!basicContext?.versions);
  return <div className="t-sheet-compact" data-unsaved-changes={String(unsaved)} data-modal-busy={saving || undefined}>
    <ErrorNotice message={message} />
    {committed && <div className="w-sheet-tools">
      <p role="status">{busy ? '저장했습니다. 최신 목록을 조회하는 중입니다.' : '저장했습니다.'}</p>
      {reload && <button type="button" className="t-btn" disabled={busy} onClick={reload}>다시 조회</button>}
    </div>}
    <WorklogSheet ref={table} label={`${label} 시트`} title={`${label} 목록`} rows={rows} pagination={pagination}
      getRowId={row => row.id} emptyMessage="조회 조건에 맞는 사원이 없습니다."
      selectedIds={hasSelection ? selected : undefined} onSelectionChange={hasSelection ? ids => {
        setSelected(ids);
        if (basic) basicContext?.exportSelection?.(ids);
      } : undefined}
      selectionLabel={(_row, index) => `${index + 1}행 선택`} isRowSelectable={maySelect}
      changedIds={new Set(pending.map(row => row.id))} errors={errors}
      columns={[
        sheetColumn<EditedRow>({ colId: 'state', headerName: '상태', width: family ? 144 : 96, minWidth: family ? 144 : 96, flex: 0,
          suppressKeyboardEvent: family ? handleRowActionKey : undefined,
          valueGetter: ({ data }) => data ? status(data) : '' },
        row => family ? <span className="t-personnel-category-status">{status(row) && <span>{status(row)}</span>}{renderRowAction(row)}</span> : status(row)),
        sheetEditorColumn<EditedRow>({ colId: 'employeeNo', headerName: '사번', minWidth: 90, width: 100, flex: 0 },
          (row, index) => ({ label: `사번 ${index + 1}`, value: row.employee.employeeNo, readOnly: true, onChange: () => {} })),
        ...(!basic ? [{ colId: 'displayName', headerName: '이름', minWidth: 110, width: 132, flex: 0, valueGetter: ({ data }: { data?: EditedRow }) => data?.employee.displayName }] : []),
        ...labels.map(({ key, label: caption, codeField, ...options }) => {
          const column = { colId: key, headerName: caption, minWidth: 105 };
          if (key === 'employmentFlag') return sheetColumn<EditedRow>({ ...column, width: 105, flex: 0,
            valueGetter: ({ data }) => data ? employment(data) : '' }, employment);
          if (key === 'organization') return sheetColumn<EditedRow>({ ...column, minWidth: 145,
            valueGetter: ({ data }) => data ? organizationName(data) : '',
            suppressKeyboardEvent: ({ data, event }) => {
              if (event.target instanceof HTMLButtonElement) return event.key === 'Enter' || event.key === ' ';
              if (!data || event.key !== 'Enter') return false;
              event.preventDefault();
              if (!blocked && !unsaved) onOpen(data.employee);
              return true;
            },
          }, row => <button type="button" className="t-sheet-organization" aria-haspopup="dialog"
            aria-label={`${row.employee.displayName} 소속 내역 보기`} title={unsaved ? '시트 변경을 저장하거나 취소해 주세요.' : undefined}
            disabled={blocked || unsaved} onClick={() => onOpen(row.employee)}>{organizationName(row)}</button>);
          const compact = ['displayName', 'joinedOn', 'leftOn'].includes(key) ? { width: 124, flex: 0 } : {};
          const choices = codeField ? [['', '선택 없음'] as const,
            ...(basicContext?.codeOptions?.[codeField] ?? []).map(({ name }) => [name, name] as const)] : options.options;
          return sheetEditorColumn<EditedRow>({ ...column, ...compact },
          (row, index) => ({ ...options, options: choices, max: key === 'familyBirthDate' ? today : undefined,
            label: `${caption} ${index + 1}`, value: row.values[key] ?? '',
            required: options.required && (row.newRow || key in fieldChanges(row)),
            readOnly: !hasEditableValues(row) || (key === 'joinedOn' && !!basicContext?.onboardingIds[row.employee.id]),
            disabled: !canEdit(row) || row.operation === 'DELETE',
            changed: (row.original[key] ?? '') !== (row.values[key] ?? ''),
            onChange: value => update(row, key, value),
            onCancel: () => update(row, key, row.values[key] ?? ''),
          }));
        }),
        ...(category === 'education' && records.some(record => record.cells[6]) ? [
          sheetColumn<EditedRow>({ colId: 'legacyEducation', headerName: '기존 상세', minWidth: 120 }, row => row.record?.cells[6] || '—'),
        ] : []),
        ...(basic ? [sheetColumn<EditedRow>({ colId: 'firstAppointment', headerName: '최초 발령', width: 112, minWidth: 112, flex: 0,
          sortable: false, filter: false }, ({ employee }) => {
            const id = basicContext?.onboardingIds[employee.id];
            return id ? <a href={`/admin/employees/appointments/${id}`}>최초 발령 보기</a> : '—';
          })] : family ? [] : [sheetColumn<EditedRow>({ colId: 'supplement', headerName: '관리', width: 126, minWidth: 112, flex: 0,
          sortable: false, filter: false, suppressKeyboardEvent: handleRowActionKey }, renderRowAction)]),
      ]}
      actions={canSave && <div className="w-sheet-tools" role="group" aria-label={`${label} 시트 편집`}>
        {!singleton && <>
          <button type="button" className="t-btn" disabled={blocked || pending.length >= maxChanges || editableEmployees.length === 0}
            onClick={() => setAdding('')}>행 추가</button>
          <button type="button" className="t-btn" disabled={blocked || selected.size === 0} onClick={remove}>선택 삭제</button>
        </>}
        <input className="t-input" aria-label="일괄 변경 사유" placeholder="변경 사유 (선택)" maxLength={500}
          value={reason} disabled={blocked} onChange={event => {
            setReason(event.target.value); setCommandId(crypto.randomUUID());
          }} />
        <button type="button" className="t-btn" disabled={blocked || (!unsaved && !reason)} onClick={cancel}>변경 취소</button>
        <button type="button" className="t-btn primary" disabled={blocked || !unsaved || pending.length > maxChanges}
          onClick={() => { if (table.current?.validate()) void save(); }}>{saving ? '저장 중' : '저장'}</button>
      </div>} />
    {adding !== undefined && <Modal title="인사정보 행 추가" size="s" onClose={() => setAdding(undefined)} footer={<>
      <button type="button" className="t-btn" onClick={() => setAdding(undefined)}>취소</button>
      <button type="button" className="t-btn primary" disabled={!adding}
        onClick={() => { const employee = editableEmployees.find(item => item.id === adding); if (employee) add(employee); }}>추가</button>
    </>}>
      <div className="t-personnel-category-field">
        <SelectField label="대상 사원" value={adding} onChange={event => setAdding(event.target.value)}>
          <option value="">선택</option>
          {editableEmployees.map(employee => <option value={employee.id} key={employee.id}>{employee.employeeNo} · {employee.displayName}</option>)}
        </SelectField>
      </div>
    </Modal>}
    {privateRow && <AddressDetail row={privateRow} version={versions[privateRow.employee.id]}
      close={() => setPrivateRow(undefined)} apply={(value, original) => {
        update(privateRow, 'addressDetail', value, original);
        setPrivateRow(undefined);
      }} />}
  </div>;
}

export function PersonnelCategorySheet(props: CategoryProps) {
  if (props.category === 'basic') return <EditCategorySheet {...props} category="basic" versions={props.publicDemo ? {} : props.versions ?? {}} />;
  if (props.category === 'appointments' || props.publicDemo || !props.versions) return <ReviewCategorySheet {...props} category={props.category} />;
  return <EditCategorySheet {...props} category={props.category} versions={props.versions} />;
}
