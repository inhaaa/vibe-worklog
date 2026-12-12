import { useContext, useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Modal } from '../components/Modal';
import { PageHeader } from '../components/PageHeader';
import { requestJson } from '../transport';
import { CsrfContext, ErrorNotice, Field, Form, FormTable, SelectField } from '../ui';
import { PersonnelAppointmentFields, personnelCodeFields } from './AppointmentFields';
import type { AppointmentCode, AppointmentType, PersonnelCodes } from './AppointmentFields';
import { followRosterRow } from './OnboardingPage';
import './OnboardingPage.css';

interface Employee { id: string; employeeNo: string; displayName: string; version: number }
interface Confirmed {
  id: string;
  employeeName: string;
  type: AppointmentCode;
  effectiveOn: string;
  reason?: string | null;
  organizationName?: string | null;
  gradeName?: string | null;
  positionName?: string | null;
  jobName?: string | null;
  cancelled?: boolean;
  cancellationReason?: string | null;
  cancelAllowed?: boolean;
}
interface Model {
  type: AppointmentCode;
  q?: string;
  appointmentTypes: AppointmentType[];
  employees: Employee[];
  employee: Employee | null;
  personnelVersion: number;
  organizations: { id: string; code: string; name: string; version: number }[];
  personnelCodes: PersonnelCodes;
  today: string;
  publicDemo: boolean;
  confirmed: Confirmed[];
}

const path = '/admin/employees/appointments/new';
const editorId = 'employee-appointment-editor';
const changesPersonnel = (data: FormData) => personnelCodeFields.some(([key]) => !!data.get(key));

function AppointmentForm({ model, employee, type, reload }: { model: Model; employee: Employee; type: AppointmentType; reload?: () => void }) {
  const csrf = useContext(CsrfContext);
  const [commandId, setCommandId] = useState(() => crypto.randomUUID());
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);
  const [todayOnly, setTodayOnly] = useState(false);
  const [error, setError] = useState('');
  const pending = useRef(false);
  const refreshRequested = useRef(false);

  useEffect(() => {
    if (saved && !refreshRequested.current) {
      refreshRequested.current = true;
      reload?.();
    }
  }, [reload, saved]);

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending.current || saved || model.publicDemo) return;
    const data = new FormData(event.currentTarget);
    const effectiveOn = String(data.get('effectiveOn') ?? '');
    const reason = String(data.get('reason') ?? '');
    if (changesPersonnel(data) && effectiveOn !== model.today) {
      setError('직급·직책·직무를 변경하면 적용일은 오늘이어야 합니다.');
      return;
    }
    const changes = Object.fromEntries(['organizationId', ...personnelCodeFields.map(([key]) => key)]
      .flatMap(key => data.get(key) ? [[key, data.get(key)]] : []));
    if (!Object.keys(changes).length) {
      setError('변경할 발령 항목을 입력해 주세요.');
      return;
    }
    pending.current = true;
    setSaving(true);
    setError('');
    try {
      const result = await requestJson<{ id: string }>(path, {
        csrf, body: { type: type.code, employeeId: employee.id, expectedVersion: employee.version,
          expectedPersonnelVersion: model.personnelVersion, commandId, effectiveOn, reason, ...changes },
      });
      if (!result?.id) throw new Error('발령 확정 결과를 확인할 수 없습니다. 같은 내용으로 다시 확인해 주세요.');
      setDirty(false);
      setSaved(true);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '발령을 확정하지 못했습니다.');
    } finally {
      pending.current = false;
      setSaving(false);
    }
  }

  return <>
    <ErrorNotice message={error} />
    {saved && <div className="actions">
      <p role="status">발령을 확정했습니다.</p>
      {reload && <button type="button" className="t-btn" onClick={reload}>다시 조회</button>}
    </div>}
    <Form action={path} className="t-onboarding-compact-form" onSubmit={event => { void save(event); }}
      data-unsaved-changes={String(dirty)} data-modal-busy={saving || undefined}
      onChange={event => {
        setDirty(true);
        setTodayOnly(changesPersonnel(new FormData(event.currentTarget)));
        setCommandId(crypto.randomUUID());
        setError('');
      }}>
      <fieldset disabled={saving || saved} className="t-appointment-form-fields">
        <FormTable columns={2}>
          <Field label="적용일" name="effectiveOn" type="date" value={model.today} min={model.today} max={todayOnly ? model.today : undefined} required />
          {type.fields.organizationId && <SelectField label="소속" name="organizationId" required={type.fields.organizationId === 'REQUIRED'}>
            <option value="">선택</option>
            {model.organizations.map(org => <option value={org.id} key={org.id}>{org.code} · {org.name}</option>)}
          </SelectField>}
          <PersonnelAppointmentFields fields={type.fields} codes={model.personnelCodes} />
          <Field label="비고" name="reason" maxLength={500} />
        </FormTable>
        {todayOnly && <p role="status">직급·직책·직무 변경은 오늘 적용됩니다.</p>}
        <button type="submit" className="t-btn primary">{saving ? '처리 중' : '발령 확정'}</button>
      </fieldset>
    </Form>
  </>;
}

function CancellationDialog({ appointment, onClose, onSaved }: {
  appointment: Confirmed; onClose: () => void; onSaved: (reason: string) => void;
}) {
  const csrf = useContext(CsrfContext);
  const commandId = useRef(crypto.randomUUID());
  const pending = useRef(false);
  const [busy, setBusy] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [error, setError] = useState('');
  const [saved, setSaved] = useState<string>();

  useEffect(() => {
    if (saved !== undefined && !busy) onSaved(saved);
  }, [busy, onSaved, saved]);

  async function cancel(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending.current || saved !== undefined) return;
    const reason = String(new FormData(event.currentTarget).get('reason') ?? '').trim();
    pending.current = true;
    setError('');
    setBusy(true);
    try {
      const result = await requestJson<{ id: string }>(`${path}/cancel`, {
        csrf, body: { appointmentId: appointment.id, commandId: commandId.current, reason },
      });
      if (result?.id !== appointment.id) throw new Error('취소 결과를 확인할 수 없습니다. 같은 내용으로 다시 확인해 주세요.');
      setDirty(false);
      setSaved(reason);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '발령 확정을 취소하지 못했습니다.');
    } finally {
      pending.current = false;
      setBusy(false);
    }
  }

  return <Modal title="재직자 발령 확정 취소" size="s" busy={busy} footer={false}
    onClose={() => { if (!dirty || window.confirm('입력한 비고를 버리고 닫을까요?')) onClose(); }}>
    <p>{appointment.employeeName} · {appointment.effectiveOn}</p>
    <p>이 발령으로 변경된 소속과 인사 항목을 이전 값으로 되돌립니다.</p>
    <ErrorNotice message={error} />
    <Form action={`${path}/cancel`} onSubmit={event => { void cancel(event); }} data-modal-busy={busy || undefined}
      onChange={() => {
        commandId.current = crypto.randomUUID();
        setDirty(true);
        setError('');
      }}>
      <FormTable><Field label="비고" name="reason" maxLength={500} disabled={busy} /></FormTable>
      <div className="wl-form-actions"><button type="submit" className="t-btn primary" disabled={busy || saved !== undefined}>
        {busy ? '처리 중' : '확정 취소'}</button></div>
    </Form>
  </Modal>;
}

export function EmployeeAppointmentPage({ data, reload }: { data: Record<string, unknown>; reload?: () => void }) {
  const model = data.employeeAppointment as Model;
  const types = model.appointmentTypes.filter(type => type.code !== 'HIRE');
  const type = types.find(option => option.code === model.type);
  const selected = model.employee;
  const [cancelling, setCancelling] = useState<Confirmed>();
  const [localCancellations, setLocalCancellations] = useState<Record<string, string>>({});
  const typeLabels = new Map(types.map(option => [option.code, option.label]));
  const rowHref = (employee: Employee) => {
    const query = new URLSearchParams({ type: model.type, employeeId: employee.id });
    if (model.q) query.set('q', model.q);
    return `${path}?${query}#${editorId}`;
  };
  return <>
    <PageHeader title="재직자 발령" actions={<a className="t-btn" href="/admin/employees/appointments">발령처리</a>} />
    <ErrorNotice message={data.error as string | undefined} />
    {Object.keys(localCancellations).length > 0 && <p role="status">재직자 발령 확정을 취소했습니다.</p>}
    <Form action={path} method="get" className="wl-querybar t-onboarding-filters t-employee-appointment-filters"
      role="search" aria-label="발령 대상 사원 검색">
      <div><Field label="사번 또는 이름" name="q" type="search" value={model.q ?? ''} maxLength={120} /></div>
      <div><SelectField label="발령구분" name="type" value={model.type} onChange={event => {
        const select = event.currentTarget;
        select.form?.requestSubmit();
        select.value = model.type;
      }}>
        {types.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
      </SelectField></div>
      <div className="wl-querybar-actions"><button className="t-btn wl-query-submit" type="submit">조회</button></div>
    </Form>
    <div className="t-onboarding-workspace">
      <div className="t-onboarding-list-column">
        <section className="t-onboarding-roster" aria-label="조회 사원 목록">
          <div className="t-onboarding-roster-heading"><h2>조회 사원 목록</h2></div>
          {model.employees.length ? <div className="t-sheet-compact t-onboarding-sheet" role="region" aria-label="조회 사원 표" tabIndex={0}>
            <table aria-label="조회 사원">
              <thead><tr><th scope="col">사번</th><th scope="col">이름</th></tr></thead>
              <tbody>{model.employees.map(employee => <tr key={employee.id} data-selected={selected?.id === employee.id || undefined}
                className="t-onboarding-action-row" onClick={followRosterRow}>
                <td>{employee.employeeNo}</td>
                <td><a href={rowHref(employee)} aria-current={selected?.id === employee.id ? 'page' : undefined}>{employee.displayName}</a></td>
              </tr>)}</tbody>
            </table>
          </div> : <p className="t-onboarding-empty">조회된 사원이 없습니다.</p>}
        </section>
        <section className="t-onboarding-roster" aria-label="최근 재직자 발령">
          <div className="t-onboarding-roster-heading"><h2>최근 재직자 발령</h2></div>
          {model.confirmed.length ? <div className="t-sheet-compact t-onboarding-sheet" role="region" aria-label="최근 재직자 발령 표" tabIndex={0}>
            <table aria-label="최근 재직자 발령 목록">
              <thead><tr><th scope="col">사원</th><th scope="col">발령구분</th><th scope="col">적용일</th><th scope="col">조직</th>
                <th scope="col">직급</th><th scope="col">직책</th><th scope="col">직무</th>
                <th scope="col">비고</th><th scope="col">취소 비고</th><th scope="col">상태</th><th scope="col">관리</th></tr></thead>
              <tbody>{model.confirmed.map(row => {
                const cancelled = row.cancelled || Object.hasOwn(localCancellations, row.id);
                const cancellationReason = row.cancellationReason ?? localCancellations[row.id];
                return <tr key={row.id}>
                  <td>{row.employeeName}</td><td>{typeLabels.get(row.type) ?? row.type}</td><td>{row.effectiveOn}</td>
                  <td>{row.organizationName || '—'}</td><td>{row.gradeName || '—'}</td>
                  <td>{row.positionName || '—'}</td><td>{row.jobName || '—'}</td>
                  <td>{row.reason || '—'}</td><td>{cancellationReason || '—'}</td>
                  <td>{cancelled ? '확정 취소' : '확정'}</td>
                  <td>{!cancelled && row.cancelAllowed && !model.publicDemo
                    ? <button type="button" className="t-btn" aria-haspopup="dialog"
                        aria-label={`${row.employeeName} ${row.effectiveOn} 발령 확정 취소`} onClick={() => setCancelling(row)}>확정 취소</button>
                    : '—'}</td>
                </tr>;
              })}</tbody>
            </table>
          </div> : <p className="t-onboarding-empty">확정된 재직자 발령이 없습니다.</p>}
        </section>
      </div>
      <section id={editorId} className="t-onboarding-editor" aria-label="재직자 발령 입력" tabIndex={-1}>
        <h2>{selected ? `${selected.displayName} · ${selected.employeeNo}` : '재직자 발령 입력'}</h2>
        {selected && type && !model.publicDemo
          ? <AppointmentForm key={`${selected.id}:${type.code}`} model={model} employee={selected} type={type} reload={reload} />
          : !model.publicDemo && <p className="t-onboarding-empty">발령구분과 대상 사원을 선택해 주세요.</p>}
      </section>
    </div>
    {cancelling && <CancellationDialog key={cancelling.id} appointment={cancelling} onClose={() => setCancelling(undefined)}
      onSaved={reason => {
        setLocalCancellations(rows => ({ ...rows, [cancelling.id]: reason }));
        setCancelling(undefined);
        reload?.();
      }} />}
  </>;
}
