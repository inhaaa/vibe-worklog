import { cloneElement, useEffect, useId, useRef, useState } from 'react';
import type { AriaAttributes, ChangeEvent, FocusEvent, FormEvent, InputHTMLAttributes, ReactElement, ReactNode } from 'react';
import { ErrorNotice, FormRow } from '../ui';
import type { AdminPersonnelView, PersonnelTabId } from './AdminPersonnelPage';
import type { PersonalDetailsModel } from './PersonalDetails';
import type { PersonnelModel } from './PersonnelPage';
import './PersonnelTabEditor.css';

export type TabDraft = Record<string, string>;

export const choices = {
  employment: [['', '미등록'], ['WORKING', '재직'], ['ON_LEAVE', '휴직'], ['SUSPENDED', '정직']],
  admission: [['', '선택'], ['NEW', '신입'], ['EXPERIENCED', '경력'], ['TRANSFER', '전입']],
  marital: [['', '선택'], ['YES', '기혼'], ['NO', '미혼']],
  yesNo: [['', '선택'], ['YES', '해당'], ['NO', '해당 없음']],
  military: [['', '선택'], ['COMPLETED', '복무 완료'], ['EXEMPT', '면제'], ['PENDING', '미필'], ['NOT_APPLICABLE', '해당 없음']],
  relationship: [['SPOUSE', '배우자'], ['CHILD', '자녀'], ['PARENT', '부모'], ['OTHER', '기타']],
} as const;

export function storedPersonnelValues(selection: AdminPersonnelView, personnel: PersonnelModel, details: PersonalDetailsModel, today: string): TabDraft {
  const values = { ...details.form, ...personnel.form, ...selection.employee };
  const result = Object.fromEntries(Object.entries(values).map(([key, value]) => [key, String(value ?? '')]));
  for (const field of ['employmentStatus', 'admissionType', 'maritalStatus', 'veteranStatus', 'disabilityStatus', 'militaryStatus']) {
    if (result[field] === 'UNKNOWN') result[field] = '';
  }
  const statusDate = personnel.statusHistory?.[0]?.effectiveFrom;
  result.effectiveFrom = statusDate && statusDate >= today ? statusDate : '';
  return result;
}

const entryLabels = {
  qualification: ['자격 정보', '자격명', '발급기관'],
  language: ['어학 정보', '언어·시험명', '등급 또는 점수'],
} as const;

/** Active job names; a stored name outside them (old free text, retired job) stays selectable as 현재값. */
export function jobChoices(options: string[], current?: string | null) {
  return <>
    <option value="">미등록</option>
    {current && !options.includes(current) && <option value={current}>{current} (현재값)</option>}
    {options.map(name => <option key={name} value={name}>{name}</option>)}
  </>;
}

export const educationLevels = [
  ['HIGH_SCHOOL', '고등학교'], ['ASSOCIATE', '전문학사'], ['BACHELOR', '학사'],
  ['MASTER', '석사'], ['DOCTORATE', '박사'], ['OTHER', '기타'],
] as const;
export const educationStatuses = [
  ['ENROLLED', '재학'], ['GRADUATED', '졸업'], ['EXPECTED', '졸업 예정'],
  ['ON_LEAVE', '휴학'], ['WITHDRAWN', '중퇴'], ['COMPLETED', '수료'],
] as const;

type FieldControl = HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement;
interface EditField { name: string; label: string; control: ReactElement<AriaAttributes>; required?: boolean }
type SummaryRenderer = (renderField: (field: string, label: string) => ReactNode) => ReactNode;
const additionalBasics = new Set(['leftOn', 'gradeName', 'positionName', 'jobName', 'employmentStatus', 'effectiveFrom']);
const fieldControl = (target: unknown): target is FieldControl =>
  target instanceof HTMLInputElement || target instanceof HTMLSelectElement || target instanceof HTMLTextAreaElement;

function validationError(control: FieldControl, tab: PersonnelTabId) {
  if (!control.name || !control.willValidate) return '';
  if (control.validity.badInput) return '입력 형식을 확인해 주세요.';
  if (control.required && !control.value.trim()) return '필수 항목을 입력해 주세요.';
  if (control.validity.rangeOverflow && control.name === 'familyBirthDate') return '가족 생년월일은 오늘 이후로 입력할 수 없습니다.';
  if (!control.validity.valid) return '입력 범위와 형식을 확인해 주세요.';
  if (control.name !== 'effectiveTo' && control.name !== 'leftOn') return '';
  const start = control.form?.elements.namedItem(control.name === 'leftOn' ? 'joinedOn' : 'effectiveFrom');
  if (!(start instanceof HTMLInputElement) || !start.value || !control.value || !(control instanceof HTMLInputElement)
    || control.valueAsNumber >= start.valueAsNumber) return '';
  if (control.name === 'leftOn') return '퇴사일은 회사 입사일보다 빠를 수 없습니다.';
  if (tab === 'education') return '졸업일은 입학일보다 빠를 수 없습니다.';
  if (tab === 'family') return '종료일은 적용 시작일보다 빠를 수 없습니다.';
  return '만료일은 취득일보다 빠를 수 없습니다.';
}

function FormGroup({ label, title = false, children }: { label: string; title?: boolean; children: ReactNode }) {
  return <div className="t-personnel-form-group" role="group" aria-label={label}>
    {title && <h3>{label}</h3>}
    {children}
  </div>;
}

export function PersonnelTabEditor({ tab, selection, personnel, details, today, busy, draft, initialDirty, legacyDetail, jobOptions = [],
  onSubmit, onDirtyChange, cancel, renderSummary, scrollToFields = false, actionsAtTop = false }: {
  tab: PersonnelTabId; selection: AdminPersonnelView; personnel: PersonnelModel; details: PersonalDetailsModel;
  today: string; busy: boolean; draft?: TabDraft; legacyDetail?: string; cancel: () => void; jobOptions?: string[];
  initialDirty?: boolean; onSubmit?: (event: FormEvent<HTMLFormElement>) => void; onDirtyChange?: (dirty: boolean) => void;
  renderSummary?: SummaryRenderer;
  scrollToFields?: boolean;
  actionsAtTop?: boolean;
}) {
  const formId = useId();
  const [dirty, setDirty] = useState(initialDirty ?? Boolean(draft));
  const [photoAction, setPhotoAction] = useState(draft?.photoAction || 'KEEP');
  const [photoData, setPhotoData] = useState(draft?.photoData || '');
  const [photoError, setPhotoError] = useState('');
  const [reading, setReading] = useState(false);
  const [inlineErrors, setInlineErrors] = useState<TabDraft>({});
  const reader = useRef<FileReader | null>(null);
  const fields = useRef<HTMLFieldSetElement>(null);
  const saved = storedPersonnelValues(selection, personnel, details, today);
  useEffect(() => {
    onDirtyChange?.(dirty);
    return () => onDirtyChange?.(false);
  }, [dirty, onDirtyChange]);
  useEffect(() => () => reader.current?.abort(), []);
  useEffect(() => {
    fields.current?.querySelector<HTMLElement>('input:not([type="hidden"]), select, textarea')?.focus({ preventScroll: !scrollToFields });
  }, [scrollToFields]);

  function changed() { setDirty(true); }

  function validateOnBlur(event: FocusEvent<HTMLFormElement>) {
    const control = event.target;
    if (!fieldControl(control) || !control.name) return;
    const name = control.name;
    const related = name === 'effectiveFrom' ? 'effectiveTo' : name === 'joinedOn' ? 'leftOn' : null;
    const pairedEnd = related ? control.form?.elements.namedItem(related) : null;
    setInlineErrors(previous => ({
      ...previous, [name]: validationError(control, tab),
      ...(fieldControl(pairedEnd) && pairedEnd.value ? { [pairedEnd.name]: validationError(pairedEnd, tab) } : {}),
    }));
  }

  const blocked = busy || reading || Boolean(photoError);
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    event.stopPropagation();
    if (blocked) { event.preventDefault(); return; }
    const errors: TabDraft = {};
    let first: FieldControl | undefined;
    for (const control of Array.from(event.currentTarget.elements)) {
      if (!fieldControl(control)) continue;
      const message = validationError(control, tab);
      if (message) {
        errors[control.name] = message;
        first ??= control;
      }
    }
    setInlineErrors(errors);
    if (!first) { onSubmit?.(event); return; }
    event.preventDefault();
    const disclosure = first.closest('details');
    if (disclosure) disclosure.open = true;
    first.focus();
  }

  function photo(event: ChangeEvent<HTMLInputElement>) {
    reader.current?.abort();
    const selected = event.target.files?.[0];
    setPhotoError('');
    setReading(false);
    if (!selected) return;
    if (!['image/png', 'image/jpeg'].includes(selected.type) || !selected.size || selected.size > 131072) {
      setPhotoError('PNG 또는 JPG 사진을 128KB 이하로 선택해 주세요.');
      return;
    }
    const next = new FileReader();
    reader.current = next;
    setReading(true);
    next.onload = () => {
      setPhotoData(String(next.result).split(',')[1] ?? '');
      setPhotoAction('REPLACE');
      setReading(false);
    };
    next.onerror = () => { setPhotoError('사진을 읽지 못했습니다. 다시 선택해 주세요.'); setReading(false); };
    next.readAsDataURL(selected);
  }

  const value = (name: string) => draft?.[name] ?? saved[name] ?? '';
  const fieldId = (name: string) => `${formId}-${name}`;
  const controlProps = (name: string) => ({
    id: fieldId(name), name,
    'aria-invalid': inlineErrors[name] ? true : undefined,
    'aria-describedby': inlineErrors[name] ? `${fieldId(name)}-error` : undefined,
  });
  const errorNote = (name: string) => inlineErrors[name] &&
    <p className="t-personnel-inline-error" role="alert" id={`${fieldId(name)}-error`}>{inlineErrors[name]}</p>;
  const row = ({ name, label, control, required }: EditField) =>
    <div className="t-personnel-field-row" key={name}><FormRow label={label} htmlFor={fieldId(name)} required={required}>
      {control}
      {errorNote(name)}
    </FormRow></div>;
  const inputField = (name: string, label: string, options: InputHTMLAttributes<HTMLInputElement> = {}): EditField => ({
    name, label, required: options.required, control: <input className="t-input" defaultValue={value(name)} {...controlProps(name)} {...options} />,
  });
  const selectField = (name: string, label: string, options: readonly (readonly string[])[], required = false): EditField => ({
    name, label, required, control: <select className="t-select" required={required}
      defaultValue={value(name)} {...controlProps(name)}>
      {options.map(([option, text]) => <option key={option} value={option}>{text}</option>)}
    </select>,
  });
  const dateField = (name: string, label: string, options: InputHTMLAttributes<HTMLInputElement> = {}) =>
    inputField(name, label, { type: 'date', min: '0001-01-01', max: '9999-12-31', ...options });
  const input = (...args: Parameters<typeof inputField>) => row(inputField(...args));
  const select = (...args: Parameters<typeof selectField>) => row(selectField(...args));
  const date = (...args: Parameters<typeof dateField>) => row(dateField(...args));
  const historyStart = (label: string) =>
    date('effectiveFrom', label, { defaultValue: draft?.effectiveFrom ?? '' });

  const basic = tab === 'basic' ? [
    inputField('displayName', '한글성명', { required: true, maxLength: 120 }),
    inputField('englishName', '영문성명', { maxLength: 120 }),
    inputField('joinedOn', '회사 입사일', { type: 'date', required: true, readOnly: selection.joinedOnLocked }),
    dateField('leftOn', '퇴사일'),
    dateField('birthDate', '생년월일', { max: today }),
    inputField('gradeName', '직급', { maxLength: 120 }),
    inputField('positionName', '직책', { maxLength: 120 }),
    { name: 'jobName', label: '직무', control: <select className="t-select" defaultValue={value('jobName')} {...controlProps('jobName')}>
      {jobChoices(jobOptions, value('jobName'))}
    </select> },
    selectField('employmentStatus', '재직 상태', choices.employment),
    dateField('effectiveFrom', '재직 상태 적용일', { min: today }),
    selectField('admissionType', '입사구분', choices.admission),
    inputField('recognizedMonths', '인정경력 (개월)', { type: 'number', min: 0, max: 1200 }),
    dateField('groupJoinedOn', '그룹입사일'),
    selectField('maritalStatus', '결혼여부', choices.marital),
    dateField('marriedOn', '결혼일자'),
    selectField('veteranStatus', '보훈여부', choices.yesNo),
    selectField('disabilityStatus', '장애여부', choices.yesNo),
    selectField('militaryStatus', '병역여부', choices.military),
    inputField('militaryBranch', '군별', { maxLength: 60 }),
  ] : [];
  const addresses = tab === 'contact' ? [
    inputField('postalCode', '우편번호', { maxLength: 20 }),
    inputField('address', '기본주소', { maxLength: 200 }),
    inputField('addressDetail', '상세주소', { maxLength: 200 }),
  ] : [];
  const contacts = tab === 'contact' ? [
    inputField('mobilePhone', '휴대전화', { type: 'tel', maxLength: 40 }),
    inputField('contactEmail', '연락 이메일', { inputMode: 'email', maxLength: 254 }),
  ] : [];
  const summaryFields = tab === 'basic' ? basic : [...addresses, ...contacts];
  const photoInput = tab === 'basic' && <>
    {row({ name: 'photo', label: '사원사진 선택',
      control: <input id={fieldId('photo')} type="file" accept="image/png,image/jpeg" onChange={photo} /> })}
    <input type="hidden" name="photoAction" value={photoAction} />
    <input type="hidden" name="photoData" value={photoData} />
    <button className="t-btn" type="button" onClick={() => {
      reader.current?.abort(); setReading(false); setPhotoError(''); setPhotoAction('CLEAR'); setPhotoData(''); changed();
    }}>등록된 사진 지우기</button>
  </>;
  const formActions = !renderSummary && <div className="wl-form-actions" data-position={actionsAtTop ? 'top' : undefined}>
    <button type="button" className="t-btn" disabled={busy} onClick={cancel}>취소</button>
    <button type="submit" className="t-btn" disabled={blocked || !dirty}>변경 목록에 추가</button>
  </div>;

  return <form className={renderSummary ? 't-personnel-tab-editor t-personnel-inline-form' : 't-personnel-tab-editor'} noValidate
    onChange={changed} onBlur={validateOnBlur} onSubmit={submit}>
    <ErrorNotice message={photoError} />
    {actionsAtTop && formActions}
    <fieldset ref={fields} className="t-personnel-edit-fields" disabled={busy}>
      <legend className="sr-only">현재 탭 입력 항목</legend>
      {renderSummary && <>
        {renderSummary((name, label) => {
          const field = summaryFields.find(option => option.name === name);
          return field && <div className="t-personnel-inline-control">
            {cloneElement(field.control, { 'aria-label': label })}{errorNote(name)}
          </div>;
        })}
        {tab === 'basic' && <details className="t-personnel-form-period">
          <summary>추가 관리 항목</summary>
          {basic.filter(field => additionalBasics.has(field.name)).map(row)}
          {photoInput}
        </details>}
      </>}
      {!renderSummary && tab === 'basic' && <>
        {basic.map(row)}{photoInput}
      </>}
      {tab === 'family' && <>
        <FormGroup label="가족 정보">
          {select('relationship', '관계', [['', '선택'], ...choices.relationship], true)}
          {input('familyName', '가족 이름', { maxLength: 120 })}
          {date('familyBirthDate', '가족 생년월일', { max: today })}
        </FormGroup>
        <details className="t-personnel-form-period">
          <summary>적용 기간</summary>
          <FormGroup label="가족 이력 적용 기간">
            {historyStart('적용 시작일')}
            {date('effectiveTo', '종료일')}
          </FormGroup>
        </details>
      </>}
      {tab === 'education' && <FormGroup label="학력 정보">
        {input('title', '학교명', { required: true, maxLength: 120 })}
        {select('educationLevel', '학력 구분', [['', '선택'], ...educationLevels])}
        {input('major', '전공', { maxLength: 120 })}
        {select('educationStatus', '학적 상태', [['', '선택'], ...educationStatuses])}
        {historyStart('입학일')}
        {date('effectiveTo', '졸업일')}
        {legacyDetail && <div className="t-personnel-field-row"><FormRow label="기존 상세"><span>{legacyDetail}</span></FormRow></div>}
      </FormGroup>}
      {(tab === 'qualification' || tab === 'language') && (() => {
        const [group, title, detail] = entryLabels[tab];
        return <FormGroup label={group}>
          {input('title', title, { required: true, maxLength: 120 })}
          {input('detail', detail, { maxLength: 177 })}
          {historyStart('취득일')}
          {date('effectiveTo', '만료일')}
        </FormGroup>;
      })()}
      {!renderSummary && tab === 'contact' && <>
        <FormGroup label="주소" title>
          {addresses.map(row)}
        </FormGroup>
        <FormGroup label="연락처" title>
          {contacts.map(row)}
        </FormGroup>
      </>}
    </fieldset>
    {!actionsAtTop && formActions}
  </form>;
}
