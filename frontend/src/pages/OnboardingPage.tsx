import { useId, useState } from 'react';
import type { FormHTMLAttributes, MouseEvent } from 'react';
import { PageHeader } from '../components/PageHeader';
import type { WorkMode } from './selectiveSchedule';
import { ErrorNotice, Field, Form, FormRow, FormTable, SelectField, TextAreaField, fmtDateTime } from '../ui';
import { PersonnelAppointmentFields } from './AppointmentFields';
import type { AppointmentType, PersonnelCodes } from './AppointmentFields';
import './OnboardingPage.css';

type State = 'PLANNED' | 'CONFIRMED' | 'WITHDRAWN' | 'CANCELLED';
type Action = 'CREATE' | 'EDIT' | 'HANDOFF' | 'RETURN' | 'CONFIRM' | 'WITHDRAW' | 'CANCEL';
type Workspace = 'onboarding' | 'hiring' | 'appointments';
interface HiringFields {
  englishName?: string | null;
  hireType?: string | null;
  groupJoinedOn?: string | null;
  recognizedCareerMonths?: string | number | null;
}
interface Row extends HiringFields {
  id: string; state: State; version: number; displayName: string; joinedOn: string;
  leftOn?: string | null; organizationId?: string | null; scheduleVersionId?: string | null;
  birthDate?: string | null; organizationCode?: string | null; organizationName?: string | null; scheduleTemplateName?: string | null;
  scheduleRevision?: number | null; employeeId?: string | null; employeeNo?: string | null; reservedEmployeeNo?: string | null;
  appointmentPending?: boolean;
  decidedByName?: string | null; decidedAt?: string | null; decisionReason?: string | null; note?: string | null;
  cancelAllowed?: boolean;
}
interface Command extends HiringFields {
  displayName?: string; joinedOn?: string; leftOn?: string | null; organizationId?: string | null;
  scheduleVersionId?: string | null; employeeNo?: string | null; expectedVersion?: number | null;
  expectedOrganizationVersion?: number | null; expectedTemplateVersion?: number | null;
  commandId?: string; reason?: string | null; birthDate?: string | null; restoredDraft?: boolean;
  gradeName?: string | null; positionName?: string | null; jobName?: string | null;
}
interface Model {
  today: string; q?: string; state?: State | null; from?: string | null; to?: string | null;
  page: number; hasNext?: boolean; rows: Row[]; detail?: Row | null; form: Command;
  organizations: { id: string; code: string; name: string; version: number }[];
  scheduleVersions: { id: string; templateId?: string; templateName: string; revision: number; validFrom: string; templateVersion: number; group?: boolean; validTo?: string | null }[];
  scheduleDays?: {versionId:string;weekday:number;group:boolean;templateCode:string;workCode:string|null;workday:boolean;
    startTime:string|null;endTime:string|null;workMode?:WorkMode|null}[];
  action?: Action | null; publicDemo?: boolean; possibleDuplicate?: boolean;
  accountStatus?: string | null; retrySameCommand?: boolean;
  appointmentTypes?: AppointmentType[]; personnelCodes?: PersonnelCodes;
}

const path = '/admin/employees/onboarding';
const hiringPath = '/admin/employees/hiring';
const appointmentsPath = '/admin/employees/appointments';
const hiringCommands = `${path}/hiring`;
const appointmentCommands = `${path}/appointments`;
const states = { PLANNED: '입사 예정', CONFIRMED: '확정', WITHDRAWN: '철회' };
const cancelledLabel = '확정 취소';
const editorId = 'onboarding-editor';
const pageSize = 50;
const pendingAppointment = (row: Row) => row.appointmentPending ?? Boolean(row.reservedEmployeeNo);
const plannedHire = (row: Row) => row.state === 'PLANNED';

export function followRosterRow(event: MouseEvent<HTMLTableRowElement>) {
  if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey ||
      !(event.target instanceof Element) || event.target.closest('a, button, input, label, select, textarea')) return;
  event.currentTarget.querySelector<HTMLAnchorElement>('a[href]')?.click();
}

function inListContext(path: string, m: Model, page = m.page) {
  const params = new URLSearchParams();
  if (m.q) params.set('q', m.q);
  if (m.state) params.set('state', m.state);
  if (m.from !== undefined) params.set('from', m.from ?? '');
  if (m.to !== undefined) params.set('to', m.to ?? '');
  if (page > 0) params.set('page', String(page));
  return params.size ? `${path}?${params}` : path;
}

function statusLabel(row: Row, today: string) {
  if (row.state === 'CANCELLED') return cancelledLabel;
  if (row.state === 'PLANNED' && row.joinedOn < today) return '예정일 경과';
  return row.state === 'PLANNED' && pendingAppointment(row) ? '발령 대기' : states[row.state];
}

// 생년월일 상한: 입사 예정일 전날과 오늘 중 빠른 날
function birthMax(joined: string, today: string) {
  const d = new Date(`${joined}T00:00:00Z`);
  if (Number.isNaN(d.getTime())) return today;
  d.setUTCDate(d.getUTCDate() - 1);
  const before = d.toISOString().slice(0, 10);
  return before < today ? before : today;
}

function commandFor(m: Model, action: Action): Command {
  const row = m.detail;
  const initial = row ? {
    displayName: row.displayName, joinedOn: row.joinedOn, birthDate: row.birthDate, leftOn: row.leftOn,
    organizationId: row.organizationId, scheduleVersionId: row.scheduleVersionId, expectedVersion: row.version,
    englishName: row.englishName, hireType: row.hireType, groupJoinedOn: row.groupJoinedOn,
    recognizedCareerMonths: row.recognizedCareerMonths,
  } : { joinedOn: m.today };
  return m.action === action ? { ...initial, ...m.form, restoredDraft: true,
    commandId: m.retrySameCommand ? m.form.commandId : undefined } : initial;
}

function CommandForm({ command, children, ...props }: FormHTMLAttributes<HTMLFormElement> & { command: Command }) {
  const [commandId, setCommandId] = useState(() => command.commandId ?? crypto.randomUUID());
  const [dirty, setDirty] = useState(Boolean(command.restoredDraft));
  return <Form {...props} data-unsaved-changes={dirty ? 'true' : undefined} onChange={event => {
    if (event.target instanceof HTMLElement && event.target.getAttribute('name')) {
      setCommandId(crypto.randomUUID());
      setDirty(true);
    }
    props.onChange?.(event);
  }}>
    <input type="hidden" name="commandId" value={commandId} />
    {children}
  </Form>;
}

function NoteField({ legacyLabel, value }: { legacyLabel?: string; value?: string | null }) {
  return legacyLabel
    ? <TextAreaField label={legacyLabel} name="reason" value={value} required maxLength={500} />
    : <Field label="비고" name="reason" value={value} maxLength={500} />;
}

function OrganizationOptions({ model }: { model: Model }) {
  return model.organizations.map(org => <option key={org.id} value={org.id}>{org.code} · {org.name}</option>);
}

function optionsOn(model:Model,date:string) {
  return model.scheduleVersions.filter(s => s.validFrom <= date && (!s.validTo || date < s.validTo));
}
function ScheduleSummary({model,id,date,name}:{model:Model;id?:string|null;date:string;name?:string|null}) {
  if(!id || !date)return null;
  const weekday=new Date(date+'T00:00:00Z').getUTCDay()||7;
  const day=model.scheduleDays?.find(d=>d.versionId===id && d.weekday===weekday);
  const time=(value:string)=>value.replace(/:00(?:\.0+)?$/,(match,offset)=>offset>=5?'':match);
  let summary='입사일 시간표 미등록';
  if(day) {
    const hours=day.workday ? (day.startTime && day.endTime
      ? (day.workMode==='SELECTIVE'?'선택 가능 ':'')+time(day.startTime)+'~'+time(day.endTime) : '근무 시각 미확인') : '휴일';
    summary=[(day.group?'근무조 ':'기존 고정배정 ')+[day.templateCode,name].filter(Boolean).join(' '),day.workCode,hours].filter(Boolean).join(' · ');
  }
  return <p aria-label="입사일 근무 기준" aria-live="polite">입사일 근무 기준 {summary}</p>;
}
function SchedulePicker({model,date,value,change,label,required}:{model:Model;date:string;value:string;change:(id:string)=>void;label:string;required?:boolean}) {
  const fieldId=useId();
  const options=optionsOn(model,date);
  const selected=options.find(o=>o.id===value);
  return <FormRow label={label} htmlFor={fieldId} required={required}>
    <select id={fieldId} className="t-select" name="scheduleVersionId" value={selected?.id??''} required={required} onChange={e=>change(e.target.value)}>
      <option value="">{required?'선택':'확정할 때 지정'}</option>
      {options.map(s=><option key={s.id} value={s.id}>{s.group?'근무조':'기존 고정배정'} · {s.templateName} · 버전 {s.revision} · {s.validFrom}부터</option>)}
    </select>
    <ScheduleSummary model={model} date={date} id={selected?.id} name={selected?.templateName}/>
  </FormRow>;
}

function PlannedForm({ model: m, hiring = false, formId, onDirty }: {
  model: Model; hiring?: boolean; formId?: string; onDirty?: () => void;
}) {
  const row = m.detail;
  const f = commandFor(m, row ? 'EDIT' : 'CREATE');
  const [joined, setJoined] = useState(f.joinedOn ?? m.today);
  const [schedule,setSchedule]=useState(f.scheduleVersionId??'');
  function changeDate(next:string) {
    const selected=m.scheduleVersions.find(s=>s.id===schedule);
    const available=optionsOn(m,next);
    if(!available.some(s=>s.id===schedule)) {
      const revision=selected?.group && selected.templateId ? available.find(s=>s.templateId===selected.templateId) : undefined;
      setSchedule(revision?.id??'');
    }
    setJoined(next);
  }
  const commandPath = hiring ? hiringCommands : path;
  const savePath = row ? `${commandPath}/${row.id}/changes` : commandPath;
  return <section className="wl-section">
    <h2>{hiring ? '채용 기본정보' : row ? '예정 정보 수정' : '입사 예정 등록'}</h2>
    <CommandForm id={formId} action={hiring ? inListContext(savePath, m) : savePath} command={f} onChange={onDirty}
      className={hiring ? 't-onboarding-compact-form' : undefined}>
      {row && <input type="hidden" name="expectedVersion" value={row.version} />}
      <FormTable columns={2}>
        <Field label="이름" name="displayName" value={f.displayName ?? ''} maxLength={120} required />
        <Field label="입사 예정일" name="joinedOn" type="date" value={joined} onChange={e => changeDate(e.target.value)} min={m.today} required />
        <Field label="생년월일" name="birthDate" type="date" value={f.birthDate ?? ''} min="1900-01-01" max={birthMax(joined, m.today)} required />
        <Field label={hiring ? '퇴사일' : '마지막 재직일'} name="leftOn" type="date" value={f.leftOn ?? ''} />
        {hiring ? <>
          <Field label="영문성명" name="englishName" value={f.englishName ?? ''} maxLength={120} />
          <SelectField label="입사구분" name="hireType" value={f.hireType ?? ''}>
            <option value="">선택</option><option value="NEW">신입</option><option value="EXPERIENCED">경력</option><option value="TRANSFER">전입</option>
          </SelectField>
          <Field label="그룹입사일" name="groupJoinedOn" type="date" value={f.groupJoinedOn ?? ''} />
          <Field label="인정경력 (개월)" name="recognizedCareerMonths" type="number"
            value={String(f.recognizedCareerMonths ?? '')} min={0} max={1200} />
        </> : <>
          <SelectField label="최초 소속" name="organizationId" value={f.organizationId ?? ''}>
            <option value="">확정할 때 지정</option><OrganizationOptions model={m} />
          </SelectField>
          <SchedulePicker model={m} date={joined} value={schedule} change={setSchedule} label="최초 근무"/>
        </>}
        <NoteField legacyLabel={hiring ? undefined : '변경 사유'} value={f.reason} />
      </FormTable>
      {row && f.expectedVersion != null && f.expectedVersion !== row.version && <label>
        <input type="checkbox" name="" required />현재 등록값을 비교했고 편집값을 저장하겠습니다.
      </label>}
      {!hiring && <button className="t-btn primary" type="submit">{row ? '예정 정보 저장' : '입사 예정 등록'}</button>}
    </CommandForm>
  </section>;
}

function ConfirmForm({ model: m, row, appointment = false }: { model: Model; row: Row; appointment?: boolean }) {
  const f = commandFor(m, 'CONFIRM');
  const [organization, setOrganization] = useState(f.organizationId ?? '');
  const [schedule, setSchedule] = useState(f.scheduleVersionId ?? '');
  const org = m.organizations.find(choice => choice.id === organization);
  const schedules = optionsOn(m, row.joinedOn);
  const work = schedules.find(choice => choice.id === schedule);
  const expired = row.joinedOn < m.today;
  const confirmPath = `${appointment ? appointmentCommands : path}/${row.id}/confirm`;
  const fields = appointment ? m.appointmentTypes?.find(type => type.code === 'HIRE')?.fields : undefined;
  return <section className="wl-section">
    <h2>{appointment ? '최초 발령' : '입사 확정 검토'}</h2>
    <p>회사 입사일 {row.joinedOn}. 소속과 근무는 같은 날부터 적용됩니다.</p>
    {expired && <p role="status">예정일이 지났습니다. 입사 예정일을 수정한 뒤 확정하세요.</p>}
    {!expired && m.organizations.length === 0 && <p>선택할 소속이 없습니다. <a href="/admin/organizations">소속 조직 등록</a></p>}
    {!expired && schedules.length === 0 && <p>입사일에 적용할 근무 기준이 없습니다. <a href={`/admin/schedules?tab=codes&date=${row.joinedOn}`}>입사일 근무 설정</a></p>}
    <CommandForm action={appointment ? inListContext(confirmPath, m) : confirmPath} command={f}
      className={appointment ? 't-onboarding-compact-form' : undefined}>
      <input type="hidden" name="expectedVersion" value={row.version} />
      <input type="hidden" name="expectedOrganizationVersion" value={org?.version ?? ''} />
      <input type="hidden" name="expectedTemplateVersion" value={work?.templateVersion ?? ''} />
      <FormTable columns={2}>
        <SelectField label={appointment ? '소속' : '확정할 소속'} name="organizationId" value={organization} required onChange={event => setOrganization(event.target.value)}>
          <option value="">선택</option><OrganizationOptions model={m} />
        </SelectField>
        <SchedulePicker model={m} date={row.joinedOn} value={schedule} change={setSchedule} label={appointment ? '근무 기준' : '확정할 근무 버전'} required/>
        {appointment ? <FormRow label="예약 사번"><span>{row.reservedEmployeeNo}</span></FormRow>
          : <Field label="사번 (비우면 자동 발급)" name="employeeNo" value={f.employeeNo ?? ''} maxLength={40} />}
        {fields && <PersonnelAppointmentFields fields={fields} values={f} codes={m.personnelCodes} />}
        <NoteField legacyLabel={appointment ? undefined : '확정 사유'} value={f.reason} />
      </FormTable>
      {m.possibleDuplicate && <p role="status">같은 이름과 입사일의 사원 또는 예정자가 있습니다.</p>}
      {!appointment && <><label><input type="checkbox" required />입사일과 최초 소속·근무 버전을 확인했습니다.</label>{' '}</>}
      <button className="t-btn primary" type="submit" disabled={expired || !org || !work}>{appointment ? '발령 확정' : '입사 확정'}</button>
    </CommandForm>
  </section>;
}

function Detail({ model: m, row, workspace, formId, onDirty }: {
  model: Model; row: Row; workspace: Workspace; formId?: string; onDirty?: () => void;
}) {
  const planned = plannedHire(row);
  const pending = pendingAppointment(row);
  const hiring = workspace === 'hiring';
  const appointment = workspace === 'appointments';
  const legacy = workspace === 'onboarding';
  const note = legacy ? row.decisionReason : row.note;
  const facts = [
    ['상태', statusLabel(row, m.today)],
    ['입사일', row.joinedOn],
    [legacy ? '마지막 재직일' : '퇴사일', row.leftOn ?? '미지정'],
    ...(hiring && (row.employeeNo || row.reservedEmployeeNo) ? [['사번', row.employeeNo ?? row.reservedEmployeeNo]] : []),
    ...(!hiring ? [['소속', row.organizationName ?? '미지정'],
      ['근무', row.scheduleTemplateName ? `${row.scheduleTemplateName} · 버전 ${row.scheduleRevision}` : '미지정']] : []),
    ...(row.decidedAt ? [['처리 시각', fmtDateTime(row.decidedAt)]] : []),
    ...(row.decidedByName ? [['처리자', row.decidedByName]] : []),
    ...(note ? [[legacy ? '처리 사유' : '비고', note]] : []),
  ];
  return <>
    <section className={legacy ? 'wl-section' : 'wl-section t-onboarding-summary'}
      aria-label={legacy ? undefined : hiring ? '채용 요약' : '발령 요약'}
      data-state={legacy ? undefined : row.state}>
      <h2>{row.displayName}</h2>
      <dl className="t-onboarding-facts">{facts.map(([label, value]) =>
        <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>
    </section>
    {row.state === 'CONFIRMED' && row.employeeId && !hiring && <section className="wl-section">
      <h2>최초 발령</h2>
      <p>입사 · {row.joinedOn} · 사번 {row.employeeNo}</p>
      <ScheduleSummary model={m} date={row.joinedOn} id={row.scheduleVersionId} name={row.scheduleTemplateName}/>
      <a className="t-btn" href={`/admin/employees/${row.employeeId}/personnel`}>확정 사원 인사기본</a>{' '}
      {m.accountStatus && <p>계정 · {m.accountStatus}{m.accountStatus === '최초 접속 대기' && ' (사번으로 로그인해 생년월일 확인)'}</p>}
    </section>}
    {row.state === 'CONFIRMED' && hiring &&
      <a className="t-btn" href={`${appointmentsPath}/${row.id}`}>최초 발령 보기</a>}
    {appointment && row.state === 'CONFIRMED' && row.cancelAllowed && !m.publicDemo &&
      <TransitionForm model={m} row={row} action="CANCEL" path={appointmentCommands} heading="발령 확정 취소" label={cancelledLabel} />}
    {planned && !m.publicDemo && legacy && !pending && <>
      <PlannedForm model={m} />
      <ConfirmForm model={m} row={row} />
      <TransitionForm model={m} row={row} action="WITHDRAW" path={path} heading="입사 예정 철회" label="입사 예정 철회" />
    </>}
    {hiring && !m.publicDemo && planned && <PlannedForm model={m} hiring formId={formId} onDirty={onDirty} />}
    {planned && pending && !appointment &&
      <a className="t-btn" href={`${appointmentsPath}/${row.id}`}>발령처리 열기</a>}
    {planned && pending && !m.publicDemo && appointment && <ConfirmForm model={m} row={row} appointment />}
    {planned && appointment && (!pending || !m.publicDemo) &&
      <a className="t-btn" href={`${hiringPath}/${row.id}`}>채용 기본정보 열기</a>}
  </>;
}

function TransitionForm({ model, row, action, path, heading, label }: {
  model: Model; row: Row; action: 'CANCEL' | 'WITHDRAW'; path: string; heading: string; label: string;
}) {
  const command = commandFor(model, action);
  const actionPath = `${path}/${row.id}/${action.toLowerCase()}`;
  const legacy = path !== hiringCommands && path !== appointmentCommands;
  return <section className="wl-section">
    <h2>{heading}</h2>
    <CommandForm action={legacy ? actionPath : inListContext(actionPath, model)} command={command}
      className={legacy ? undefined : 't-onboarding-compact-form'}>
      <input type="hidden" name="expectedVersion" value={row.version} />
      {legacy ? <NoteField legacyLabel="철회 사유" value={command.reason} />
        : <FormTable columns={1}><NoteField value={command.reason} /></FormTable>}
      <button className="t-btn" type="submit">{label}</button>
    </CommandForm>
  </section>;
}

function OnboardingFilters({ model: m, path, workspace }: { model: Model; path: string; workspace: Workspace }) {
  const hiring = workspace === 'hiring';
  const appointment = workspace === 'appointments';
  const stateLabels = appointment ? { PLANNED: '발령 대기', CONFIRMED: '발령 확정', CANCELLED: cancelledLabel }
    : hiring ? { ...states, CANCELLED: cancelledLabel } : states;
  return <Form action={path} method="get" className="wl-querybar t-onboarding-filters" role="search"
    aria-label={appointment ? '발령 검색' : hiring ? '채용 검색' : '입사 예정 검색'}>
    <div><Field label="입사 예정일 시작" name="from" type="date" value={m.from ?? ''} /></div>
    <div><Field label="입사 예정일 종료" name="to" type="date" value={m.to ?? ''} /></div>
    <div><Field label="이름 검색" name="q" type="search" value={m.q ?? ''} maxLength={120} /></div>
    <div><SelectField label="상태" name="state" value={m.state ?? ''}>
      <option value="">전체</option>
      {Object.entries(stateLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </SelectField></div>
    <div className="wl-querybar-actions">
      <a className="t-btn wl-query-reset" href={path}>초기화</a>
      <button className="t-btn wl-query-submit" type="submit">조회</button>
    </div>
  </Form>;
}

function Roster({ model: m, path, title, workspace, editorDirty }: {
  model: Model; path: string; title: string; workspace: Workspace; editorDirty: boolean;
}) {
  const hiring = workspace === 'hiring';
  const appointment = workspace === 'appointments';
  const legacy = workspace === 'onboarding';
  const labelId = useId();
  const [selection, setSelection] = useState(new Set<string>());
  const [commandId, setCommandId] = useState(() => crypto.randomUUID());
  const selectable = hiring && !m.publicDemo;
  const eligible = selectable ? m.rows.filter(plannedHire) : [];
  const checked = eligible.filter(row => selection.has(row.id));
  const allChecked = eligible.length > 0 && eligible.length === checked.length;
  const batchDisabled = editorDirty || checked.length === 0;
  const readyForHandoff = checked.every(row => !pendingAppointment(row) && row.joinedOn >= m.today);
  const rowsPayload = checked.map(row => ({ id: row.id, expectedVersion: row.version }));
  function select(ids: Iterable<string>) {
    setSelection(new Set(ids));
    setCommandId(crypto.randomUUID());
  }
  function toggle(id: string, checked: boolean) {
    const next = new Set(selection);
    if (checked) next.add(id);
    else next.delete(id);
    select(next);
  }
  const pageHref = (page: number) => inListContext(m.detail ? `${path}/${m.detail.id}` : path, m, page);
  const rowHref = (id: string) => legacy ? inListContext(`${path}/${id}`, m) : `${inListContext(`${path}/${id}`, m)}#${editorId}`;
  return <section className="t-onboarding-roster" aria-labelledby={labelId}>
    <div className="t-onboarding-roster-heading">
      <h2 id={labelId}>{title}</h2>
      {selectable && <Form action={inListContext(`${hiringCommands}/batch`, m)} className="t-hiring-batch"
        aria-label="채용 목록 일괄 처리" onSubmit={event => {
          const submitter = (event.nativeEvent as SubmitEvent).submitter;
          if (submitter instanceof HTMLButtonElement &&
              (batchDisabled || submitter.disabled || (submitter.value === 'DELETE' &&
                !window.confirm(`선택한 채용 ${checked.length}건을 삭제할까요?`)))) event.preventDefault();
        }}>
        <input type="hidden" name="commandId" value={commandId} />
        <input type="hidden" name="rows" value={JSON.stringify(rowsPayload)} />
        <button className="t-btn" type="submit" name="action" value="GENERATE_NUMBER"
          title="입사 예정일이 지나지 않은 미발급·미전달 채용 건을 선택하세요."
          disabled={batchDisabled || !readyForHandoff || checked.some(row => row.reservedEmployeeNo)}>사번생성</button>
        <button className="t-btn" type="submit" name="action" value="SEND_TO_APPOINTMENTS"
          title="입사 예정일이 지나지 않고 사번이 있는 미전달 채용 건을 선택하세요."
          disabled={batchDisabled || !readyForHandoff || checked.some(row => !row.reservedEmployeeNo)}>가발령처리</button>
        <button className="t-btn" type="submit" name="action" value="DELETE" disabled={batchDisabled}>삭제</button>
        <span role="status">{editorDirty && checked.length ? '변경한 기본정보를 먼저 저장해 주세요.' : `선택 ${checked.length}건`}</span>
      </Form>}
    </div>
    {m.rows.length === 0
      ? <p className="t-onboarding-empty">{appointment ? '조회된 발령이 없습니다.' : hiring ? '조회된 채용이 없습니다.' : '조회된 입사 예정이 없습니다.'}</p>
      : <div className={`t-sheet-compact t-onboarding-sheet${hiring ? ' t-hiring-roster-sheet' : ''}`}
        role="region" aria-label={`${title} 표`} tabIndex={0}>
        <table aria-labelledby={labelId}>
          <thead><tr>
            {hiring && <th className="t-hiring-row-number" scope="col">No</th>}
            {selectable && <th className="t-hiring-select" scope="col">
              <label><input type="checkbox" aria-label="현재 페이지 채용 전체 선택" checked={allChecked} disabled={!eligible.length}
                ref={input => { if (input) input.indeterminate = checked.length > 0 && !allChecked; }}
                onChange={event => select(event.target.checked ? eligible.map(row => row.id) : [])} /></label>
            </th>}
            <th scope="col">이름</th><th scope="col" className="t-onboarding-key-cell">입사 예정일</th>
            <th scope="col" className="t-onboarding-key-cell">상태</th>
            <th scope="col" className={legacy ? undefined : 't-onboarding-key-cell'}>{legacy ? '최초 소속' : '사번'}</th>
          </tr></thead>
          <tbody>{m.rows.map((row, index) => <tr key={row.id} data-selected={row.id === m.detail?.id || undefined}
            data-checked={(selectable && plannedHire(row) && selection.has(row.id)) || undefined}
            className={legacy ? undefined : 't-onboarding-action-row'} onClick={legacy ? undefined : followRosterRow}>
            {hiring && <td className="t-hiring-row-number">{m.page * pageSize + index + 1}</td>}
            {selectable && <td className="t-hiring-select">
              <label><input type="checkbox" aria-label={`${row.displayName} 선택`} checked={plannedHire(row) && selection.has(row.id)}
                disabled={!plannedHire(row)} onChange={event => toggle(row.id, event.target.checked)} /></label>
            </td>}
            <td><a href={rowHref(row.id)} aria-current={row.id === m.detail?.id ? 'page' : undefined}>{row.displayName}</a></td>
            <td className="t-onboarding-key-cell">{row.joinedOn}</td>
            <td className="t-onboarding-key-cell">{statusLabel(row, m.today)}</td>
            <td className={legacy ? undefined : 't-onboarding-key-cell'}>
              {legacy ? row.organizationName ?? '미지정' : row.employeeNo ?? row.reservedEmployeeNo ?? '미발급'}
            </td>
          </tr>)}</tbody>
        </table>
      </div>}
    {(m.page > 0 || m.hasNext) && <nav className="actions pagination" aria-label={`${title} 페이지`}>
      {m.page > 0 && <a href={pageHref(m.page - 1)}>이전</a>}
      <span>{m.page + 1}페이지</span>
      {m.hasNext && <a href={pageHref(m.page + 1)}>다음</a>}
    </nav>}
  </section>;
}

function OnboardingWorkspace({ data, workspace }: { data: Record<string, unknown>; workspace: Workspace }) {
  const m = data.onboarding as Model;
  const legacy = workspace === 'onboarding';
  const hiring = workspace === 'hiring';
  const hiringFormId = useId();
  const editorContext = `${m.detail?.id ?? 'create'}:${m.form.commandId}`;
  const [dirtyContext, setDirtyContext] = useState('');
  const markEditorDirty = () => setDirtyContext(editorContext);
  const editorDirty = hiring && (dirtyContext === editorContext || m.action === 'EDIT' || m.action === 'CREATE');
  const showHiringSave = hiring && !m.publicDemo && (!m.detail || plannedHire(m.detail));
  const page = workspace === 'hiring' ? { title: '채용자 등록', path: hiringPath, list: '채용 목록' }
    : workspace === 'appointments' ? { title: '발령처리', path: appointmentsPath, list: '발령 목록' }
    : { title: '입사 예정 관리', path, list: '입사 예정 목록' };
  const error = <ErrorNotice message={data.error as string | null | undefined} />;
  const roster = <Roster key={`roster:${workspace}:${m.form.commandId}`} model={m} path={page.path} title={page.list}
    workspace={workspace} editorDirty={editorDirty} />;
  const filters = <OnboardingFilters key={`filters:${workspace}:${m.form.commandId}`} model={m} path={page.path} workspace={workspace} />;
  const detail = m.detail
    ? <Detail key={`${workspace}:${editorContext}`} model={m} row={m.detail} workspace={workspace}
      formId={hiring ? hiringFormId : undefined} onDirty={hiring ? markEditorDirty : undefined} />
    : !m.publicDemo && (legacy || hiring) ? <PlannedForm key={editorContext} model={m} hiring={hiring}
      formId={hiring ? hiringFormId : undefined} onDirty={hiring ? markEditorDirty : undefined} /> : null;
  return <>
    <PageHeader title={page.title} actions={<>
      <a className="t-btn" href="/admin/employees">인사기본</a>
      {legacy && m.detail && <a className="t-btn" href={inListContext(page.path, m)}>{page.list}</a>}
      {workspace === 'hiring' && <a className="t-btn" href={appointmentsPath}>발령처리</a>}
      {workspace === 'appointments' && <a className="t-btn" href={hiringPath}>채용자 등록</a>}
    </>} />
    {legacy ? <>{error}{!m.detail && <>{filters}{roster}</>}{detail}</> : <>
      {filters}
      <div className={hiring ? 't-onboarding-workspace t-hiring-workspace' : 't-onboarding-workspace'}>
        {roster}
        <section id={editorId} className="t-onboarding-editor" aria-label={hiring ? '채용 상세' : '발령 상세'} tabIndex={-1}>
          {!m.publicDemo && <div className="t-onboarding-editor-actions">
            {hiring ? <>
              <a className="t-btn" href={`${inListContext(page.path, m)}#${editorId}`}>신규 입력</a>
              {showHiringSave && <button className="t-btn primary" type="submit" form={hiringFormId}>저장</button>}
            </>
              : <a className="t-btn" href={`${appointmentsPath}/new`}>재직자 발령</a>}
          </div>}
          {error}
          {detail ?? <p className="t-onboarding-empty">{hiring
            ? '채용 목록에서 사원을 선택해 주세요.' : '발령 대기자 또는 확정 이력을 선택해 주세요.'}</p>}
        </section>
      </div>
    </>}
  </>;
}

export function OnboardingPage({ data }: { data: Record<string, unknown> }) {
  return <OnboardingWorkspace data={data} workspace="onboarding" />;
}

export function HiringPage({ data }: { data: Record<string, unknown> }) {
  return <OnboardingWorkspace data={data} workspace="hiring" />;
}

export function AppointmentsPage({ data }: { data: Record<string, unknown> }) {
  return <OnboardingWorkspace data={data} workspace="appointments" />;
}
