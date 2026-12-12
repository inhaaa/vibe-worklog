import { Fragment, useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import type { PageProps } from '../types';
import { requestApplicationTitle } from '../navigation';
import { Form, FormRow, FormTable, fmtDate, fmtDateTime, secondsInput } from '../ui';
import { encodeForm, fetchPage, PageRequestError } from '../transport';
import type { Bucket, RequestView } from './WorkflowTypes';
import type { AnnualModel, AnnualView, ApprovalPreview, AttributionView, BucketYear, ComposeView, TypeSummary } from './AnnualRequestTypes';
import { RequestBreakEditor } from '../components/RequestBreakEditor';
import { closedCorrectionMessage, correctionConfirmationError } from './correctionValidation';
import { RequestDateTimeInput } from '../components/RequestDateTimeInput';
import { PageHeader } from '../components/PageHeader';
import { ViewDetailsLink } from '../components/ViewDetailsLink';
import { RequestPeriodSheet, requestPeriodIssue } from '../components/RequestPeriodSheet';
import './RequestWorkspace.css';
import { RequestApprovalPreview } from './RequestApprovalPreview';
import { RequestBreakTable } from './RequestBreakTable';
import { Notice } from '../components/Notice';
import { leavePartNames, requestKindName } from './leavePart';
import { requestStatus } from './requestStatus';
import { useLeaveTypes } from './useLeaveTypes';
import { ApplicationCards, ApplicationIcon, applicationDescriptions, applicationNames, isApplicationKind, requestFormHref } from './RequestApplicationLinks';
import type { ApplicationKind } from './RequestApplicationLinks';

const actionName = (action: string) => ({ KEEP: '유지', SET: '시각 수정', CLEAR: '누락으로 정정' }[action] ?? '확인 필요');
const hidden = (name: string, value: string | number | boolean | null | undefined) => <input type="hidden" name={name} value={value == null ? '' : String(value)} />;
function CloseIcon() {
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>;
}
function url(path: string, values: Record<string, string | number | null | undefined>) {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) if (value != null && value !== '') query.set(key, String(value));
  return `${path}?${query}`;
}
function RequestTable({ label, rows, year, canResubmit = [] }: { label: string; rows: RequestView[]; year?: number; canResubmit?: string[] }) {
  return <div className="table-scroll t-request-board t-sheet-compact" role="region" aria-label={label} tabIndex={0}>
    <table>
      <thead><tr><th scope="col">신청 유형</th><th scope="col">대상</th><th scope="col">시작일</th><th scope="col">종료일</th><th scope="col">일수</th><th scope="col">결재자</th><th scope="col">상태</th><th scope="col">결재 단계</th><th scope="col" className="t-request-action">상세</th><th scope="col" className="t-request-action">재신청</th></tr></thead>
      <tbody>{rows.length ? rows.map(row => {
        const kind = requestKindName(row.kind, row.leavePart, row.companyLeaveName, row.outsideWorkKind);
        const status = requestStatus(row);
        const step = status.code === 'PENDING' && row.currentStep && (row.totalSteps ?? 0) > 1 ? `${row.currentStep}/${row.totalSteps}단계` : '';
        const days = (row.kind === 'LEAVE_DAY' || row.kind === 'CANCEL_LEAVE') && row.quantityDays != null ? `${row.quantityDays}일` : '—';
        const detail = `${kind} 상세`;
        const resubmittable = year && canResubmit.includes(row.id) && ['REJECTED', 'WITHDRAWN'].includes(row.status) && ['LEAVE_DAY', 'ATTENDANCE_CORRECTION'].includes(row.kind);
        return <tr key={row.id}>
          <td>{kind}</td>
          <td>{row.targetEmployeeName}</td>
          <td>{fmtDate(row.fromDate)}</td>
          <td>{fmtDate(row.toDate)}</td>
          <td>{days}</td>
          <td>{row.approverName || '미지정'}</td>
          <td><span className={`t-request-status t-request-status-${status.code.toLowerCase()}`}>{status.label}</span></td>
          <td>{step}</td>
          <td className="t-request-action"><ViewDetailsLink href={`/requests/${row.id}`} label={detail}/></td>
          <td className="t-request-action">
            {resubmittable && <a className="wl-view-details" href={url('/me/requests/new', { year, kind: row.kind, date: row.fromDate, predecessorRequestId: row.id })} aria-label="재신청" title="재신청">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
                <path d="M20 11a8 8 0 1 0-2.3 6M20 5v6h-6"/>
              </svg>
            </a>}
          </td>
        </tr>;
      }) : <tr><td colSpan={10} className="t-request-empty">조회 조건에 맞는 신청이 없습니다.</td></tr>}</tbody>
    </table>
  </div>;
}
function Pages({ annual: a, applicationKind }: { annual: AnnualView; applicationKind?: ApplicationKind }) {
  const { page, hasNext: next } = a;
  if (page === 0 && !next) return null;
  const path = applicationKind ? '/me/requests/apply' : '/me/requests';
  const values = applicationKind ? { year: a.year, kind: applicationKind, page: a.page }
    : { [a.bySubmission ? 'submittedYear' : 'year']: a.year, typeId: a.typeId, formCode: a.formCode, status: a.status, page: a.page, authoredPage: a.authoredPage };
  return <nav className="actions pagination" aria-label="내 신청 페이지"><span>{page + 1}페이지</span>{page > 0 && <a href={url(path, { ...values, page: page - 1 })}>이전</a>}{next && <a href={url(path, { ...values, page: page + 1 })}>다음</a>}</nav>;
}
function useUnload(dirty: boolean) {
  useEffect(() => {
    const listener = (event: BeforeUnloadEvent) => { if (dirty) { event.preventDefault(); event.returnValue = ''; } };
    window.addEventListener('beforeunload', listener);
    return () => window.removeEventListener('beforeunload', listener);
  }, [dirty]);
}
function ApprovalLine({ approval, checked, applicant }: { approval: ApprovalPreview | undefined; checked: boolean; applicant: { name: string; organization: string | null } }) {
  return <section className="wl-compose-block" aria-labelledby="annual-approval-line">
    <h3 id="annual-approval-line">결재선</h3>
    {approval ? <RequestApprovalPreview approval={approval} applicant={applicant} checked={checked}/> : <p className="wl-approval-note" role="status">유형·일자 조회 후 확인</p>}
  </section>;
}
function ApplicantFacts({ model }: { model: AnnualModel }) {
  const employee = model.employeeHeader;
  return <section className="wl-compose-block" aria-labelledby="annual-applicant">
    <h3 id="annual-applicant">신청자</h3>
    <dl className="wl-form-table wl-compose-applicant">
      <div><dt>이름</dt><dd>{employee?.employeeName ?? model.workspaceEmployee?.employeeName ?? '확인 필요'}</dd></div>
      <div><dt>소속</dt><dd>{employee?.organizationName ?? (employee ? '소속 미배정' : model.workspaceEmployee?.companyName ?? '확인 필요')}</dd></div>
      {employee?.employeeNo && <div><dt>사번</dt><dd>{employee.employeeNo}</dd></div>}
      <div><dt>작성 기준일</dt><dd>{fmtDate(model.annual.today)}</dd></div>
    </dl>
  </section>;
}
function LeaveBucketSheet({ buckets, selected, onSelect }: { buckets: Bucket[]; selected: string | null; onSelect: (id: string) => void }) {
  return <fieldset className="t-request-bucket-picker">
    <legend>사용할 연차</legend>
    {buckets.length ? <div className="t-request-bucket-sheet">
      <div className="t-request-bucket-head" aria-hidden="true"><span>연차</span><span>시작일</span><span>종료일</span><span>사용 가능</span><span>결재 대기</span></div>
      {buckets.map((bucket, index) => {
        const name = `연차 ${index + 1}`;
        const period = `${fmtDate(bucket.usableFrom)} ~ ${bucket.usableTo ? fmtDate(bucket.usableTo) : '종료 없음'}`;
        return <label className="t-request-bucket-row" key={bucket.id}>
          <span className="t-request-bucket-choice">
            <input type="radio" name="bucketId" value={bucket.id} checked={selected === bucket.id} required
              aria-label={`${name}, 사용 기간 ${period}, 사용 가능 ${bucket.availableDays}일, 결재 대기 ${bucket.pendingDays}일`}
              onChange={() => onSelect(bucket.id)} />
            <span>{name}</span>
          </span>
          <span className="t-request-bucket-period">{fmtDate(bucket.usableFrom)}</span>
          <span className="t-request-bucket-period">{bucket.usableTo ? fmtDate(bucket.usableTo) : '종료 없음'}</span>
          <span><strong>{bucket.availableDays}일</strong></span>
          <span>{bucket.pendingDays}일</span>
        </label>;
      })}
    </div> : <p className="t-request-bucket-empty" role="status">사용할 수 있는 연차가 없습니다.</p>}
  </fieldset>;
}
function RequestField({ label, required = false, children }: { label: string; required?: boolean; children: ReactNode }) {
  return <div className="wl-form-row">
    <span className={`wl-form-label${required ? ' wl-required' : ''}`} aria-hidden="true">{label}</span>
    <div className="wl-form-value">{children}</div>
  </div>;
}
function RequestComposer({ initial, model, onClose, submitting, embedded = false }: { initial: ComposeView; model: AnnualModel; onClose: () => void; submitting: boolean; embedded?: boolean }) {
  type Step = 'TYPE' | 'CONTENT' | 'REVIEW';
  const modal = embedded || (initial.mode === 'MODAL' && typeof HTMLDialogElement !== 'undefined' && typeof HTMLDialogElement.prototype.showModal === 'function');
  const initialDate = (initial.kind === 'LEAVE_DAY' ? initial.leaveForm.from : initial.correctionForm.workDate) ?? model.annual.today;
  const typeFixed = model.calendarRequest === true;
  const opensApplication = embedded || typeFixed || location.pathname === '/me/requests/new';
  const preserveOpeningFocus = modal && opensApplication;
  const initiallyClosed = initial.kind === 'ATTENDANCE_CORRECTION' && initial.monthClosed;
  const [step, setStep] = useState<Step>(initiallyClosed ? 'CONTENT'
    : initial.kind === 'ATTENDANCE_CORRECTION' && initial.preview && !initial.conflict && !model.error ? 'REVIEW'
    : opensApplication || model.error || initial.conflict || initial.leaveForm.reason || initial.correctionForm.reason || !modal ? 'CONTENT' : 'TYPE');
  const previousStep = useRef(step);
  const [compose, setCompose] = useState(initial);
  const [leave, setLeave] = useState(() => {
    const form = initial.leaveForm;
    if (model.error || initial.conflict || initial.preview || form.reason || form.predecessorRequestId) return form;
    const from = form.from || model.annual.today;
    return { ...form, from, to: form.to || from };
  });
  const [correction, setCorrection] = useState(initial.correctionForm);
  const [kind, setKind] = useState(initial.kind), [date, setDate] = useState(initialDate);
  const correctionDate = initial.correctionForm.workDate ?? model.annual.today;
  const lookupDates = useRef({ LEAVE_DAY: initial.leaveForm.from ?? model.annual.today, ATTENDANCE_CORRECTION: initial.kind === 'LEAVE_DAY' && correctionDate > model.annual.today ? model.annual.today : correctionDate });
  const [ready, setReady] = useState(Boolean(initial.preview?.eligible) && !initial.conflict && !model.error);
  const [dirty, setDirty] = useState(!initiallyClosed && Boolean(model.error || initial.preview || initial.leaveForm.reason || initial.correctionForm.reason));
  const [busy, setBusy] = useState(false), [error, setError] = useState(model.error ?? '');
  const dialog = useRef<HTMLDialogElement>(null), form = useRef<HTMLFormElement>(null), notice = useRef<HTMLParagraphElement>(null);
  const typePicker = useRef<HTMLFieldSetElement>(null);
  const activeRequest = useRef(false), previewHeading = useRef<HTMLHeadingElement>(null), contentHeading = useRef<HTMLHeadingElement>(null);
  const locked = busy || submitting;
  const isLeave = compose.kind === 'LEAVE_DAY', current = isLeave ? leave : correction;
  const leavePart = leave.leavePart ?? 'FULL';
  const halfDay = isLeave && leavePart !== 'FULL';
  const typeLookup = useLeaveTypes(isLeave ? compose.leaveTypes : null, compose.leaveForm.from, leave.from);
  const hasPolicyChoices = isLeave && Array.isArray(compose.leaveTypes);
  const selectedType = leave.attendanceTypeId
    ? typeLookup.options?.find(option => option.id === leave.attendanceTypeId)
    : typeLookup.options?.find(option => option.systemKind === 'ANNUAL_LEAVE');
  const companyLeave = selectedType?.systemKind === null;
  const deductsAnnual = selectedType ? selectedType.deductionRule === 'LEAVE_DAY' : !hasPolicyChoices;
  const supportsHalf = !hasPolicyChoices || selectedType?.systemKind === 'ANNUAL_LEAVE' || selectedType?.unit === 'DAY_HALF';
  const blockedLeave = isLeave && (deductsAnnual && !model.buckets.length || hasPolicyChoices && (!selectedType || halfDay && !supportsHalf));
  const leaveName = companyLeave ? selectedType.name : null;
  const formKindName = hasPolicyChoices && !selectedType ? '휴가 신청' : requestKindName(compose.kind, leavePart, leaveName);
  const period = { from: leave.from, to: leave.to, today: model.annual.today };
  const invalidPeriod = isLeave && requestPeriodIssue(period);
  const loadedDate = (isLeave ? compose.leaveForm.from : compose.correctionForm.workDate) ?? model.annual.today;
  const needsContext = kind !== compose.kind || date !== loadedDate;
  const correctionClosed = !isLeave && compose.monthClosed;
  const confirmationError = isLeave ? '' : correctionConfirmationError(correction.presenceAsWork, correction.breaksConfirmed);
  const confirmationErrorId = useId();
  const correctionBlocked = !isLeave && (correctionClosed || needsContext || Boolean(confirmationError));
  const approval = needsContext ? undefined : step === 'REVIEW' ? compose.preview?.approval : compose.approval;
  const leaveSubmitBlocked = locked || compose.conflict || blockedLeave || typeLookup.loading || Boolean(typeLookup.error) || !approval?.eligible;
  const steps: Step[] = kind === 'LEAVE_DAY' ? ['TYPE', 'CONTENT'] : ['TYPE', 'CONTENT', 'REVIEW'];
  const visibleSteps = typeFixed ? steps.slice(1) : steps;
  const stepNames: Record<Step, string> = { TYPE: '신청 유형', CONTENT: '내용 작성', REVIEW: '제출 전 확인' };
  const applicant = { name: model.employeeHeader?.employeeName ?? model.workspaceEmployee?.employeeName ?? '확인 필요', organization: model.employeeHeader?.organizationName ?? null };
  useUnload(dirty);
  useEffect(() => {
    if (modal && dialog.current && !dialog.current.open) dialog.current.showModal();
    if (preserveOpeningFocus) {
      notice.current?.focus();
      return;
    }
    const target = dialog.current?.querySelector<HTMLElement>('[data-error-focus="true"]') ?? form.current?.querySelector<HTMLElement>('[data-error-focus="true"]');
    target?.focus();
  }, [modal,preserveOpeningFocus]);
  useLayoutEffect(() => { if (error) notice.current?.focus(); }, [error]);
  useEffect(() => { if (compose.preview && !error) previewHeading.current?.focus(); }, [compose.preview,error]);
  useEffect(() => {
    const stepChanged = previousStep.current !== step;
    previousStep.current = step;
    if (error) return;
    if (step === 'CONTENT' && (!preserveOpeningFocus || stepChanged)) contentHeading.current?.focus();
    if (step === 'TYPE') typePicker.current?.querySelector<HTMLInputElement>('input:checked')?.focus();
  }, [step,error,preserveOpeningFocus]);
  function change(field: string, value: string | boolean) {
    if (isLeave) setLeave(current => {
      const next = { ...current, [field]: value, commandId: crypto.randomUUID() };
      if (next.leavePart === 'AM' || next.leavePart === 'PM') next.to = next.from;
      return next;
    });
    else setCorrection(current => ({ ...current, [field]: value, commandId: crypto.randomUUID() }));
    setReady(false); setDirty(true); setError(''); setStep('CONTENT');
  }
  function selectType(id: string) {
    const option = typeLookup.options?.find(item => item.id === id);
    if (!option) return;
    setLeave(current => ({ ...current, attendanceTypeId: id, expectedAttendanceTypeVersionId: option.versionId,
      leavePart: option.systemKind === null && option.unit === 'DAY' ? 'FULL' : current.leavePart,
      bucketId: option.deductionRule === 'NONE' ? null : current.bucketId,
      commandId: crypto.randomUUID() }));
    setReady(false); setDirty(true); setError(''); setStep('CONTENT');
  }
  function close() {
    if (locked) return;
    if (embedded) { onClose(); return; }
    if (dirty && !window.confirm('입력한 신청 내용이 사라집니다. 닫을까요?')) return;
    dialog.current?.close(); setDirty(false); onClose();
  }
  function focusInvalidPeriod() {
    form.current?.querySelector<HTMLElement>('[data-period-invalid="true"]')?.focus();
  }
  async function preview() {
    if (isLeave || correctionBlocked || activeRequest.current || submitting || compose.conflict) return;
    if (invalidPeriod) { focusInvalidPeriod(); return; }
    if (!form.current?.reportValidity()) return;
    const body = encodeForm(new FormData(form.current));
    activeRequest.current = true; setBusy(true); setError('');
    try {
      const result = await fetchPage('/me/requests/preview', { method: 'POST', body });
      const next = result.envelope.data.compose as ComposeView | null;
      if (!next) throw new PageRequestError(503, '미리보기 결과를 확인하지 못했습니다. 같은 내용으로 다시 확인해 주세요.');
      setCompose(next); setLeave(next.leaveForm); setCorrection(next.correctionForm);
      const nextDate = (next.kind === 'LEAVE_DAY' ? next.leaveForm.from : next.correctionForm.workDate) ?? model.annual.today;
      setDate(nextDate);
      lookupDates.current[next.kind] = nextDate;
      setReady(result.status < 400 && Boolean(next.preview?.eligible) && !next.conflict);
      setError(String(result.envelope.data.error ?? '')); setDirty(true);
      setStep(result.status < 400 && next.preview && !next.conflict ? 'REVIEW' : 'CONTENT');
    } catch (failure) {
      setReady(false); setError(failure instanceof PageRequestError ? failure.message : '미리보기를 확인하지 못했습니다. 입력과 명령을 유지했습니다. 같은 내용으로 다시 확인해 주세요.');
    } finally { activeRequest.current = false; setBusy(false); }
  }
  function confirmLatest() {
    if (!isLeave && compose.day) setCorrection(current => ({ ...current, baseInputRevision: compose.day!.inputRevision, sourceFingerprint: compose.day!.sourceFingerprint, replacesRequestId: compose.currentCorrectionRequestId ?? null, commandId: crypto.randomUUID() }));
    else setLeave(current => ({ ...current, commandId: crypto.randomUUID() }));
    setCompose(current => ({ ...current, conflict: false })); setReady(false); setDirty(true); setError(''); setStep('CONTENT');
  }
  function submit(event: FormEvent<HTMLFormElement>) {
    if (step === 'TYPE' || kind !== compose.kind || correctionBlocked) { event.preventDefault(); event.stopPropagation(); return; }
    if (invalidPeriod) { event.preventDefault(); event.stopPropagation(); focusInvalidPeriod(); return; }
    if (isLeave) {
      if (leaveSubmitBlocked || !event.currentTarget.reportValidity()) { event.preventDefault(); event.stopPropagation(); }
      return;
    }
    if (!ready || locked || compose.conflict) { event.preventDefault(); event.stopPropagation(); if (!locked && !compose.conflict) void preview(); }
  }
  const summary = <aside className="wl-compose-summary" aria-label="신청 요약">
    <h3>신청 요약</h3>
    <dl className="wl-info-grid">
      <div><dt>신청 유형</dt><dd>{kind === compose.kind ? formKindName : requestKindName(kind)}</dd></div>
      {step==='TYPE'||needsContext ? <div><dt>기준 날짜</dt><dd>{fmtDate(date)}</dd></div>
        : !isLeave ? <div><dt>근무일</dt><dd>{fmtDate(correction.workDate)}</dd></div>
        : halfDay ? <div><dt>반차 사용일</dt><dd>{fmtDate(leave.from)}</dd></div>
        : <><div><dt>시작일</dt><dd>{fmtDate(leave.from)}</dd></div>
          <div><dt>종료일</dt><dd>{fmtDate(leave.to)}</dd></div></>}
      {deductsAnnual && <div><dt>오늘 사용 가능</dt><dd>{step==='REVIEW'&&compose.preview?compose.preview.availableDays:model.annual.currentAvailableDays}일</dd></div>}
      {!embedded&&<div><dt>예정 결재 담당</dt><dd>{needsContext?'유형·일자 조회 후 확인':approval?.approverName??'미지정'}</dd></div>}
    </dl>
    {deductsAnnual && <Notice>연차는 최종 승인되면 차감됩니다.</Notice>}
  </aside>;
  const content = <>
    {!embedded && <header className="wl-compose-head"><div><h2 id="annual-compose-title">근태 신청</h2><p className="wl-compose-year">{model.annual.year}년 신청</p></div><p id="annual-compose-description" className="t-sr-only">필요한 내용을 차례로 작성하고, 제출 전에 한 번 더 확인하세요.</p><button type="button" className="t-btn t-request-close" aria-label="신청 창 닫기" onClick={close} disabled={locked}><CloseIcon/></button></header>}
    <nav className="wl-steps" aria-label="신청 작성 단계"><ol>{visibleSteps.map((value,index)=><li key={value} data-complete={String(index < visibleSteps.indexOf(step))}><span className="wl-step-number" aria-hidden="true">{index+1}</span><span aria-current={step===value?'step':undefined}>{stepNames[value]}</span></li>)}</ol></nav>
    <div className="wl-compose-context"><ApprovalLine approval={approval} checked={step==='REVIEW'} applicant={applicant} /><ApplicantFacts model={model} /></div>
    <section className="wl-compose-main" aria-label={step==='CONTENT'?'신청 내용':undefined}>
    {error && <p ref={notice} className="notice error" role="alert" tabIndex={-1} data-error-focus="true">{error}</p>}
    {step==='CONTENT' && <header className="wl-compose-doc-head">
      <h3 id="annual-application-title" ref={contentHeading} tabIndex={-1} data-error-focus={!preserveOpeningFocus&&!error?'true':undefined}>신청서</h3>
      <div className="wl-compose-kind"><span>{formKindName}</span>{!typeFixed && <button type="button" className="t-btn" disabled={locked} onClick={()=>setStep('TYPE')}>유형 변경</button>}</div>
    </header>}
    <Form action="/me/requests/new" method="get" autoQueryDates={false} className="t-annual-context" hidden={step==='REVIEW'||(step==='CONTENT'&&kind==='LEAVE_DAY')}>
      {hidden('year', model.annual.year)}{hidden('mode', modal ? 'MODAL' : 'PAGE')}
      {kind === compose.kind && current.predecessorRequestId && hidden('predecessorRequestId', current.predecessorRequestId)}
      {typeFixed ? <>{hidden('kind', kind)}{hidden('source', 'calendar')}</> : <fieldset ref={typePicker} className="t-request-type-picker" hidden={step!=='TYPE'} disabled={locked}><legend>어떤 신청을 하시겠어요?</legend><div className="t-request-type-cards">
        {(['LEAVE_DAY','ATTENDANCE_CORRECTION'] as const).map(value=><label className="t-request-type-card" key={value} data-application-kind={value} data-selected={String(kind===value)}><input type="radio" name="kind" value={value} checked={kind===value} onChange={()=>{setKind(value);setDate(lookupDates.current[value]);}} data-error-focus={!preserveOpeningFocus&&step==='TYPE'&&kind===value&&!error?'true':undefined}/><span className="t-request-type-icon"><ApplicationIcon kind={value}/></span><strong>{value==='LEAVE_DAY'?'휴가 신청':requestKindName(value)}</strong><small>{applicationDescriptions[value]}</small></label>)}
        {(['OVERTIME','OUTSIDE_WORK'] as const).map(value=><a className="t-request-type-card" key={value} href={requestFormHref(value)} data-application-kind={value}><span className="t-request-type-icon"><ApplicationIcon kind={value}/></span><strong>{applicationNames[value]}</strong><small>{applicationDescriptions[value]}</small></a>)}
      </div></fieldset>}
      <div className="wl-compose-date"><FormTable>
        <FormRow label={kind === 'LEAVE_DAY' ? '신청 날짜' : '정정할 날짜'} htmlFor="annual-date" required>
          <input id="annual-date" className="t-input" type="date" disabled={locked} name="date" value={date} onChange={event => {setDate(event.target.value);lookupDates.current[kind]=event.target.value;}} max={kind === 'ATTENDANCE_CORRECTION' ? model.annual.today : undefined} required />
          <button type={step==='TYPE'&&!needsContext?'button':'submit'} className={`t-btn ${step==='TYPE'?'primary':''}`} disabled={locked} onClick={event=>{if(step==='TYPE'&&!needsContext){event.preventDefault();if(event.currentTarget.form?.reportValidity())setStep('CONTENT');}}}>{step==='TYPE'?'내용 작성으로':typeFixed?'일자 조회':'유형·일자 조회'}</button>
        </FormRow>
      </FormTable></div>
    </Form>
    {kind !== compose.kind && <p className="notice">유형·일자 조회를 눌러 현재 근거와 새 작성 폼을 확인하세요.</p>}
    {!isLeave && kind === compose.kind && needsContext && <p className="notice" role="status">변경한 날짜를 조회한 후 정정을 작성해 주세요.</p>}
    {correctionClosed && !needsContext && <p className="notice" role="status">{closedCorrectionMessage}</p>}
    {!correctionClosed && <Form action={isLeave ? '/me/requests/leave' : '/me/requests/correction'} className="t-annual-compose-form" onSubmit={submit} aria-labelledby={step==='CONTENT'?'annual-application-title':undefined}>
      {hidden('year', model.annual.year)}{hidden('mode', modal ? 'MODAL' : 'PAGE')}{hidden('kind', compose.kind)}{hidden('commandId', current.commandId)}
      {typeFixed && hidden('source', 'calendar')}
      {approval?.routeToken && hidden('routeToken', approval.routeToken)}
      {current.predecessorRequestId && hidden('predecessorRequestId', current.predecessorRequestId)}
      <fieldset ref={element => { form.current = element?.form ?? null; }} disabled={locked || kind !== compose.kind || (!isLeave && needsContext)}>
        <div className="wl-compose-fields" hidden={step!=='CONTENT'}><FormTable>
        {isLeave ? <>
          {hidden('from', leave.from)}{hidden('to', leave.to)}
          {hasPolicyChoices && <FormRow label="휴가 종류" htmlFor="request-leave-type" required>
            <select id="request-leave-type" className="t-select t-leave-select" value={selectedType?.id ?? ''} disabled={locked || typeLookup.loading} required onChange={event=>selectType(event.target.value)}>
              <option value="" disabled>휴가 종류 선택</option>
              {typeLookup.options?.map(option=><option key={option.id} value={option.id}>{option.name} · {option.code}</option>)}
            </select>
            {selectedType && <>{hidden('attendanceTypeId', selectedType.id)}{hidden('expectedAttendanceTypeVersionId', selectedType.versionId)}</>}
            {typeLookup.loading && <p role="status">휴가 종류를 조회하고 있습니다.</p>}
            {typeLookup.error && <p role="alert">{typeLookup.error} <button type="button" className="t-btn" onClick={typeLookup.retry}>다시 조회</button></p>}
            {typeLookup.options?.length === 0 && <p role="status">이 날짜에 신청할 수 있는 휴가 종류가 없습니다.</p>}
            {leave.attendanceTypeId && typeLookup.options && typeLookup.options.length > 0 && !selectedType &&
              <p role="status">이전에 선택한 휴가는 이 날짜에 사용할 수 없습니다. 휴가 종류를 다시 선택해 주세요.</p>}
            {selectedType && <small>{selectedType.payKind === 'UNPAID' ? '무급' : selectedType.payKind === 'PAID' ? '유급' : '연차'} · {deductsAnnual ? '최종 승인 시 연차 차감' : '연차 차감 없음'}</small>}
          </FormRow>}
          <FormRow label="휴가 단위" htmlFor="annual-leave-part" required>
            <select id="annual-leave-part" name="leavePart" className="t-select t-leave-select" value={halfDay && !supportsHalf ? '' : leavePart} required onChange={event => change('leavePart', event.target.value)}>
              {halfDay && !supportsHalf && <option value="" disabled>사용 단위 선택</option>}
              {Object.entries(leavePartNames).filter(([value])=>value === 'FULL' || supportsHalf).map(([value, name]) => <option key={value} value={value}>{value === 'FULL' && hasPolicyChoices && selectedType?.systemKind !== 'ANNUAL_LEAVE' ? '종일' : name}</option>)}
            </select>
          </FormRow>
          {step==='CONTENT' && (halfDay ? <FormRow label="반차 사용일" htmlFor="annual-half-date" required>
            <input id="annual-half-date" className="t-input" type="date" required min={model.annual.today} value={leave.from ?? ''}
              aria-invalid={Boolean(invalidPeriod)} data-period-invalid={Boolean(invalidPeriod)}
              onChange={event => change('from', event.target.value)}/>
            {invalidPeriod && <p className="t-request-period-error" role="status">{invalidPeriod.message}</p>}
          </FormRow> : <RequestField label="신청 기간" required><RequestPeriodSheet {...period} onSelect={change} /></RequestField>)}
          {deductsAnnual && <RequestField label="사용할 연차" required><LeaveBucketSheet buckets={model.buckets} selected={leave.bucketId} onSelect={id => change('bucketId', id)} /></RequestField>}
        </> : <>
          {hidden('workDate', correction.workDate)}{hidden('baseInputRevision', correction.baseInputRevision)}{hidden('sourceFingerprint', correction.sourceFingerprint)}{hidden('replacesRequestId', correction.replacesRequestId)}
          <RequestField label="기존 기록"><section className="t-request-correction-source" aria-label="현재 정정 근거">
            <div><strong>현재 유효한 출퇴근 근거</strong><span>대상 근무일 {fmtDate(correction.workDate)}</span></div>
            {(compose.day?.effectiveEvents ?? compose.day?.events ?? []).length ? <ul>{(compose.day?.effectiveEvents ?? compose.day?.events ?? []).map(event=><li key={event.id}>{event.kind==='IN'?'출근':'퇴근'} · {fmtDateTime(event.occurredAt)}</li>)}</ul> : <p>출퇴근 기록이 없습니다.</p>}
            {compose.day?.confirmation ? <p>실제 근로·휴게 확인 {fmtDateTime(compose.day.confirmation.confirmedAt)}</p> : <p>실제 근로·휴게 확인이 아직 없습니다.</p>}
          </section></RequestField>
          {(['in', 'out'] as const).map(direction => {
            const label = direction === 'in' ? '출근' : '퇴근';
            const actionField = `${direction}Action` as const;
            const timeField = direction === 'in' ? 'requestedInAt' : 'requestedOutAt';
            return <Fragment key={direction}>
                <FormRow label={`${label} 변경`} htmlFor={`annual-${direction}-action`}>
                  <select id={`annual-${direction}-action`} className="t-select" name={actionField} value={correction[actionField]} onChange={event => {
                    change(actionField, event.target.value);
                    if (event.target.value !== 'SET') change(timeField, '');
                  }}><option value="KEEP">유지</option><option value="SET">시각 수정</option><option value="CLEAR">누락으로 정정</option></select>
                </FormRow>
                <FormRow label={`${label} 시각`} htmlFor={`annual-${direction}-time`}>
                  <RequestDateTimeInput id={`annual-${direction}-time`} name={timeField} value={correction[timeField]} onChange={value => change(timeField, value)} readOnly={correction[actionField] !== 'SET'} />
                </FormRow>
              </Fragment>;
          })}
          <RequestField label="실제 근로">
            <label className="checkbox-label"><input type="checkbox" name="presenceAsWork" value="true" checked={correction.presenceAsWork}
              aria-invalid={Boolean(confirmationError)} aria-describedby={confirmationError ? confirmationErrorId : undefined}
              onChange={event => change('presenceAsWork', event.target.checked)} />제안 구간의 실제 근로를 확인했습니다</label>
          </RequestField>
          <RequestField label="실제 휴게">
            <label className="checkbox-label"><input type="checkbox" name="breaksConfirmed" value="true" checked={correction.breaksConfirmed} onChange={event => change('breaksConfirmed', event.target.checked)} />실제 휴게를 확인했습니다</label>
            {confirmationError && <p id={confirmationErrorId} className="notice error" role="alert">{confirmationError}</p>}
            <RequestBreakEditor value={correction.actualBreaks ?? ''} onChange={value=>change('actualBreaks',value)} disabled={locked}/>
          </RequestField>
        </>}
        <FormRow label="신청 사유" htmlFor="annual-reason" required>
            <textarea id="annual-reason" name="reason" maxLength={500} rows={3} value={current.reason ?? ''} onChange={event => change('reason', event.target.value)} required />
            <p className="wl-compose-count"><span>민감정보를 적지 마세요.</span><span aria-hidden="true">{(current.reason??'').length}/500</span></p>
        </FormRow>
        </FormTable>
        {compose.conflict && <div className="notice"><p>다른 변경이 반영됐습니다. {isLeave ? '최신 결재선과 신청 내용을 확인해 주세요.' : '제안값은 보존했습니다. 최신 근거를 확인한 뒤 다시 미리보기 하세요.'}</p><button type="button" className="t-btn" onClick={confirmLatest}>최신 근거 확인 후 편집 유지</button></div>}
        </div>
        {!isLeave && compose.preview && <section className="t-request-preview" aria-label="신청 미리보기" hidden={step!=='REVIEW'}>
          <h3 ref={previewHeading} tabIndex={-1} data-error-focus={!preserveOpeningFocus&&step==='REVIEW'&&!error?'true':undefined}>신청 미리보기</h3>
          <p className="t-request-review-kind">{formKindName}</p>
          <dl className="wl-info-grid">
            <div><dt>근무일</dt><dd>{fmtDate(correction.workDate)}</dd></div>
            {(['in','out'] as const).map(direction => {
              const label = direction === 'in' ? '출근' : '퇴근';
              const action = correction[`${direction}Action`];
              return <Fragment key={direction}>
                <div><dt>{label} 변경</dt><dd>{actionName(action)}</dd></div>
                {action === 'SET' && <div><dt>{label} 시각</dt><dd>
                  {secondsInput(direction === 'in' ? correction.requestedInAt : correction.requestedOutAt).replace('T',' ')}
                </dd></div>}
              </Fragment>;
            })}
            <div><dt>실제 근로</dt><dd>{correction.presenceAsWork ? '확인' : '미확인'}</dd></div>
            <div><dt>실제 휴게</dt><dd>{correction.breaksConfirmed ? '확인' : '미확인'}</dd></div>
            <div><dt>신청 사유</dt><dd>{current.reason}</dd></div>
          </dl>
          {correction.actualBreaks ? <RequestBreakTable label="정정 휴게 구간" rows={correction.actualBreaks.split(',').map(part => {
            const [start, end] = part.replaceAll('T', ' ').split('/');
            return { start, end };
          })} /> : <p>휴게 구간 없음</p>}
          <div className="t-request-review-totals">{compose.preview.quantityDays != null && (companyLeave
            ? <><p className="t-request-review-quantity">휴가 사용 {compose.preview.quantityDays}일</p><p>예상 연차 차감 {deductsAnnual ? compose.preview.quantityDays : 0}일</p>
                <p>{selectedType.payKind === 'PAID' ? '유급' : '무급'}</p></>
            : <p className="t-request-review-quantity">예상 차감 {compose.preview.quantityDays}일 <small>선택 연차 잔여 {compose.preview.selectedBucketAvailableDays}일</small></p>)}
          {deductsAnnual && <p>오늘 사용 가능 연차 {compose.preview.availableDays}일</p>}</div>
          {compose.preview.policy && <p>근태코드 {compose.preview.policy.code} · {compose.preview.policy.name}</p>}
          <p>{compose.preview.message}</p><p className="t-muted">{ready ? '제출·승인 시 다시 검증합니다.' : '입력 또는 근거가 바뀌었습니다. 미리보기를 다시 확인하세요.'}</p>
        </section>}
        {summary}
        {step!=='TYPE' && <div className="wl-compose-actions"><span className="wl-modal-note"><span className="wl-required" aria-hidden="true" />필수 입력</span>
          {step==='CONTENT' ? <>
            {!typeFixed && <button type="button" className="t-btn" disabled={locked} onClick={()=>setStep('TYPE')}>이전</button>}
            {isLeave ? <button type="submit" className="t-btn primary" disabled={leaveSubmitBlocked}>{submitting?'제출 중…':'신청 제출'}</button>
              : <button type="button" className="t-btn primary" onClick={() => void preview()} disabled={locked || compose.conflict || correctionBlocked}>{busy?'확인 중…':'미리보기'}</button>}
          </> : <>
            <button type="button" className="t-btn" disabled={locked} onClick={()=>{setReady(false);setStep('CONTENT');}}>내용 수정</button>
            <button className="t-btn primary" disabled={!ready || locked || compose.conflict || correctionBlocked}>{submitting?'제출 중…':'신청 제출'}</button>
          </>}
        </div>}
      </fieldset>
    </Form>}
    {!embedded && !correctionClosed && <a className="t-request-page-link" href={url('/me/requests/new', { year: model.annual.year, kind: compose.kind, date: isLeave ? leave.from : correction.workDate, mode: 'PAGE', predecessorRequestId: current.predecessorRequestId, source: typeFixed ? 'calendar' : null })}>일반 작성 페이지</a>}
    </section>
    {!embedded&&<footer className="wl-compose-dismiss"><span>제출 전까지 신청 내용은 저장되지 않습니다.</span><button type="button" className="t-btn" onClick={close} disabled={locked}>닫기</button></footer>}
  </>;
  return modal&&!embedded ? <dialog ref={dialog} className="t-request-dialog" aria-modal="true" aria-labelledby="annual-compose-title" aria-describedby="annual-compose-description" onCancel={event => { event.preventDefault(); close(); }} data-unsaved-changes={String(dirty)}>{content}</dialog> : <section className={`t-request-compose-page${embedded?' t-request-embedded':' t-card'}`} aria-labelledby={embedded?undefined:'annual-compose-title'} data-unsaved-changes={String(dirty)} data-modal-busy={String(locked)}>{content}</section>;
}
function leaveDays(value?: number | null, signed = false) {
  if (value == null) return <span role="img" aria-label="등록 자료 없음" title="등록 자료 없음">—</span>;
  return `${signed && value > 0 ? '+' : ''}${value}일`;
}

const annualLeaveFields: { label: string; value: (bucket: BucketYear) => ReactNode; optional?: boolean }[] = [
  { label: '기준년도', value: bucket => bucket.classificationStatus === 'CONFIRMED' && bucket.entitlementYear != null ? `${bucket.entitlementYear}년` : '미확인' },
  { label: '사용기준 시작일', value: bucket => <time dateTime={bucket.usableFrom}>{fmtDate(bucket.usableFrom)}</time> },
  { label: '사용기준 종료일', value: bucket => bucket.usableTo ? <time dateTime={bucket.usableTo}>{fmtDate(bucket.usableTo)}</time> : '종료 없음' },
  { label: '발생 일수', value: bucket => leaveDays(bucket.accruedDays) },
  { label: '이월 일수', value: bucket => leaveDays(bucket.carriedDays) },
  { label: '사용 일수', value: bucket => leaveDays(bucket.usedDays) },
  { label: '기타 변동', value: bucket => leaveDays(bucket.otherMovementDays, true), optional: true },
  { label: '현재 잔여 일수', value: bucket => leaveDays(bucket.balanceDays) },
];

function leaveBalanceFields(buckets: BucketYear[]) {
  return buckets.some(bucket => (bucket.otherMovementDays ?? 0) !== 0)
    ? annualLeaveFields : annualLeaveFields.filter(field => !field.optional);
}

function BalanceTable({ buckets, title }: { buckets: BucketYear[]; title: string }) {
  const fields = leaveBalanceFields(buckets);
  return <table className="t-annual-summary-table" aria-labelledby={title}>
    <thead><tr>{fields.map(field => <th key={field.label} scope="col">{field.label}</th>)}</tr></thead>
    <tbody>{buckets.length ? buckets.map(bucket => <tr key={bucket.bucketId}>
      {fields.map(field => <td key={field.label}>{field.value(bucket)}</td>)}
    </tr>) : <tr><td colSpan={fields.length} className="t-request-empty">표시할 연차 내역이 없습니다.</td></tr>}</tbody>
  </table>;
}

function AnnualLeaveBalance({ annual }: { annual: AnnualView }) {
  const title = useId();
  return <section className="wl-section" aria-labelledby={title}>
    <header className="wl-section-head">
      <h2 id={title}>연차 잔여 내역</h2>
      <a href="/me/leave-ledger" className="annual-ledger-link">내 연차 내역</a>
    </header>
    <div className="table-scroll t-annual-summary-scroll t-sheet-compact" role="region" aria-label="연차 잔여 내역 표" tabIndex={0}>
      <BalanceTable buckets={annual.attributionBuckets} title={title} />
    </div>
  </section>;
}
function Annual({ model: m, submitting }: { model: AnnualModel; submitting: boolean }) {
  const a=m.annual, [open,setOpen]=useState(Boolean(m.compose)), trigger=useRef<HTMLAnchorElement>(null);
  const years = [...new Set([a.year, Number(a.today.slice(0,4)), ...(a.submittedYears ?? [])])]
    .filter(year => year >= 1900 && year <= 9998).sort((a,b) => b-a);
  const annualTypeId = a.types.find(type => type.systemKind === 'ANNUAL_LEAVE')?.id;
  const summaryKindName = ({ typeId, kind }: TypeSummary) => {
    if (kind === 'LEAVE_DAY') return '휴가 신청';
    if (kind === 'CANCEL_LEAVE' && typeId !== annualTypeId) return '휴가 취소';
    return requestKindName(kind);
  };
  useEffect(()=>{if(!open&&m.compose)trigger.current?.focus();},[open,m.compose]);
  const metrics = [
    ['total', '전체 신청', 't-tag'],
    ['pending', '결재 대기', 't-tag amber'],
    ['approved', '결재 완료', 't-tag green'],
    ['rejected', '반려', 't-tag red'],
  ] as const;
  const yearBasis = a.bySubmission === false ? '신청 대상 기간' : '서울 시각의 신청일';
  return <section className="t-annual-page"><PageHeader title="내 신청 이력" help={`조회년도는 ${yearBasis}을 기준으로 합니다. 상태 조건은 신청 목록에 적용됩니다.`} actions={<a ref={trigger} role="button" className="t-btn primary t-request-start" href={url('/me/requests/apply',{year:a.year})} onKeyDown={event=>{if(event.key===' '){event.preventDefault();event.currentTarget.click();}}}><span aria-hidden="true">＋</span> 신청</a>} />
    <Form action="/me/requests" method="get" className="wl-querybar t-annual-filters" role="search" aria-label="연도별 근태 조회">
      <div className="t-request-filter-field"><label htmlFor="annual-year">조회년도</label>
        <select id="annual-year" name="submittedYear" className="t-select" defaultValue={a.year}>
          {years.map(year=><option key={year} value={year}>{year}년</option>)}
        </select>
      </div>
      <div className="t-request-filter-field"><label htmlFor="annual-form-filter">신청서 코드</label>
        <select id="annual-form-filter" name="formCode" className="t-select" defaultValue={a.formCode??''}>
          <option value="">전체 신청서</option>
          {a.formCodes?.map(form=><option key={form.code} value={form.code}>{form.code} · {form.name}</option>)}
          {a.formCode&&!a.formCodes?.some(form=>form.code===a.formCode)&&<option value={a.formCode}>{a.formCode}</option>}
        </select>
      </div>
      <div className="t-request-filter-field"><label htmlFor="annual-status">상태</label>
        <select id="annual-status" name="status" className="t-select" defaultValue={a.status}>
          <option value="">전체 상태</option>
          {['PENDING','APPROVED','REJECTED','WITHDRAWN'].map(status=><option key={status} value={status}>{requestStatus({status}).label}</option>)}
        </select>
      </div>
      <div className="wl-querybar-actions"><button className="t-btn wl-query-submit">조회</button></div>
    </Form>
    <div className="t-annual-metrics">{metrics.map(([metric, label, badge]) => <section className="t-card" key={metric}>
      <h2><span className={badge}>{label}</span></h2>
      <strong>{a.requestCounts ? `${a.requestCounts[metric]}건` : '—'}</strong>
    </section>)}</div>
    {a.createdId&&<section className="t-request-success" role="status" aria-label="신청 접수 결과"><span className="t-request-success-icon" aria-hidden="true">✓</span><div><h2>신청을 접수했습니다.</h2><p>승인 결과는 신청 상세에서 확인할 수 있어요.</p>{a.outsideYear&&<p>신청 기간이 조회년도 밖입니다. <a href={url('/me/requests',{year:a.outsideYear})}>{a.outsideYear}년 현황 보기</a></p>}</div><a className="t-btn" href={`/requests/${a.createdId}`}>생성한 신청 상세 </a></section>}
    <section className="wl-section" aria-labelledby="annual-request-history">
      <header className="t-request-list-head"><h2 id="annual-request-history">내 대상 신청 이력</h2></header>
      <RequestTable label="신청 이력 표" rows={a.requests} year={a.year} canResubmit={a.canResubmitRequestIds ?? []}/>
      <Pages annual={a}/>
    </section>
    <AnnualLeaveBalance annual={a}/>
    <section className="wl-section"><h2 id="annual-type-summary">유형별 연간 신청</h2>
      <div className="table-scroll t-annual-summary-scroll t-sheet-compact" role="region" aria-label="유형별 연간 신청 표" tabIndex={0}><table className="t-annual-summary-table" aria-labelledby="annual-type-summary">
        <thead><tr><th scope="col">근태유형</th><th scope="col">신청 구분</th><th scope="col">전체</th><th scope="col">대기</th><th scope="col">승인</th><th scope="col">반려</th><th scope="col">철회</th><th scope="col">사용 일수</th><th scope="col">예정 일수</th><th scope="col">대기 일수</th></tr></thead>
        <tbody>{a.summaries.length ? a.summaries.map(summary=><tr key={`${summary.typeId}-${summary.kind}`}>
          <td>{summary.name}</td><td>{summaryKindName(summary)}</td>
          <td>{summary.requestCount}건</td>
          <td>{summary.pendingCount}건</td>
          <td>{summary.approvedCount}건</td>
          <td>{summary.rejectedCount}건</td>
          <td>{summary.withdrawnCount}건</td>
          {[summary.usedDays, summary.plannedDays, summary.pendingDays].map((days,index) =>
            <td key={index}>{summary.kind==='LEAVE_DAY' ? leaveDays(days) : '—'}</td>)}
        </tr>) : <tr><td colSpan={10} className="t-request-empty">조회된 신청이 없습니다.</td></tr>}</tbody>
      </table></div>
    </section>
    {open&&m.compose&&<RequestComposer initial={m.compose} model={m} submitting={submitting} onClose={()=>setOpen(false)}/>}
  </section>;
}
function ApplicationLeaveSummary({ annual }: { annual: AnnualView }) {
  const title = useId();
  const buckets = annual.attributionBuckets;
  const years = annual.entitlementYears ?? [...new Set([annual.year, Number(annual.today.slice(0, 4))])].sort((a, b) => b - a);
  return <section className="t-application-leave" aria-labelledby={title}>
    <header className="t-application-leave-header">
      <h2 id={title}>연차 현황</h2>
      <Form action="/me/requests/apply" method="get">
        {hidden('kind', 'LEAVE_DAY')}
        <label>조회년도
          <select className="t-select" name="year" value={annual.year} onChange={event => event.currentTarget.form?.requestSubmit()}>
            {years.map(year => <option key={year} value={year}>{year}년</option>)}
          </select>
        </label>
      </Form>
    </header>
    <div className="table-scroll t-annual-summary-scroll t-sheet-compact" role="region" aria-label="연차 현황 표" tabIndex={0}>
      <BalanceTable buckets={buckets} title={title} />
    </div>
  </section>;
}

function RequestApplication({ annual, choice }: { annual: AnnualView; choice?: ApplicationKind }) {
  return <section className="t-annual-page">
    <PageHeader title={requestApplicationTitle} actions={<a className="t-btn" href={url('/me/requests',{submittedYear:annual.year})}>내 신청 이력</a>}/>
    <ApplicationCards current={choice} year={annual.year}/>
    {choice === 'LEAVE_DAY' && <ApplicationLeaveSummary annual={annual}/>}
    {choice&&<section className="wl-section" aria-labelledby="application-history">
      <header className="wl-section-head t-application-history-head">
        <h2 id="application-history">{applicationNames[choice]} 신청 이력</h2>
        <a className="t-btn primary t-application-write t-application-write-compact" href={requestFormHref(choice,annual.year)}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
            <path d="M13 3H6a1 1 0 0 0-1 1v16a1 1 0 0 0 1 1h3m4-18 5 5m-5-5v5h5m0 0v3m-7 7 6.4-6.4a1.4 1.4 0 0 1 2 2L13 20l-3 1 1-3Z"/>
          </svg>
          {applicationNames[choice]} 신청서 작성
        </a>
      </header>
      <RequestTable rows={annual.requests} label={`${applicationNames[choice]} 신청 이력 표`} year={annual.year} canResubmit={annual.canResubmitRequestIds ?? []}/>
      <Pages annual={annual} applicationKind={choice}/>
    </section>}
  </section>;
}

export function AnnualRequestPage({ page,data,busy,onClose }:PageProps) {
  if(page==='request/mine'&&data.annual&&data.compose&&onClose) return <RequestComposer initial={data.compose as ComposeView} model={data as unknown as AnnualModel} submitting={Boolean(busy)} onClose={onClose} embedded/>;
  if(page==='request/mine'&&data.annual&&data.applicationHub===true)return <RequestApplication annual={data.annual as AnnualView} choice={isApplicationKind(data.applicationKind)?data.applicationKind:undefined}/>;
  return page==='request/mine'&&data.annual?<Annual model={data as unknown as AnnualModel} submitting={Boolean(busy)}/>:null;
}

export function LeaveAttributionPage({page,data}:PageProps){
  if(page!=='request/attributions')return null;
  return <AttributionManagement model={data.leaveAttributions as AttributionView} error={data.error as string|undefined}/>;
}
function AttributionManagement({model:m,error}:{model:AttributionView;error?:string}) {
  const [status,setStatus]=useState(m.form.classificationStatus), [dirty,setDirty]=useState(Boolean(error));
  const [command,setCommand]=useState(m.form.commandId), [expected,setExpected]=useState(m.form.expectedRevision);
  const latest=m.history[0]?.revision ?? 0, conflict=latest!==expected;
  useUnload(dirty);
  const change=()=>{setDirty(true);setCommand(crypto.randomUUID());};
  return <section className="t-annual-page">
    <PageHeader title="기초 묶음 귀속연도" actions={<a className="t-btn" href={`/admin/leave-balances/buckets/${m.bucket.id}`}>원장 보기</a>} />
    <p className="t-muted">{m.bucket.employeeName} · {m.bucket.balanceDays}일 현재 잔액</p>
    <Notice>묶음 전체가 단일 귀속연도라는 근거가 있을 때만 확정하세요. 혼합된 묶음은 미분류로 유지합니다. 분류는 기초·사용·복원 원장을 바꾸지 않습니다.</Notice>
    <section className="wl-section"><h2>귀속 분류 등록</h2>
      {error&&<p className="notice error" role="alert" tabIndex={-1} data-error-focus="true">{error}</p>}
      {conflict&&<section className="notice"><p>다른 변경이 반영됐습니다. 이력의 근거와 현재 편집값을 비교한 뒤 확인하세요.</p><button type="button" className="t-btn" onClick={()=>{setExpected(latest);change();}}>최신 이력 확인 후 편집 유지</button></section>}
      <Form action={`/admin/leave-balances/buckets/${m.bucket.id}/attributions`} className="wl-form" onChange={change} onSubmit={event=>{if(conflict)event.preventDefault();}} data-unsaved-changes={String(dirty)}>
        {hidden('expectedRevision',expected)}{hidden('commandId',command)}
        <FormTable>
          <FormRow label="분류 상태" htmlFor="attribution-status" required><select id="attribution-status" name="classificationStatus" className="t-select" value={status} onChange={event=>setStatus(event.target.value)}><option value="UNCLASSIFIED">미분류 (확정 해제)</option><option value="CONFIRMED">귀속연도 확정</option></select></FormRow>
          {status==='CONFIRMED'?<>
            <FormRow label="귀속연도" htmlFor="entitlement-year" required><input id="entitlement-year" className="t-input" name="entitlementYear" type="number" min="1900" max="9998" defaultValue={m.form.entitlementYear??''} required/></FormRow>
            <FormRow label="근거 확인" required><label className="checkbox-label"><input type="checkbox" name="singleYearConfirmed" value="true" defaultChecked={m.form.singleYearConfirmed} required/>묶음 전체가 단일 귀속연도라는 근거를 확인했습니다</label></FormRow>
          </>:<p>귀속연도를 지정하지 않고 새 미분류 이력을 추가합니다.</p>}
          <FormRow label="분류 근거" htmlFor="attribution-basis" required><textarea id="attribution-basis" name="basis" rows={3} maxLength={500} defaultValue={m.form.basis} required/></FormRow>
          <FormRow label="변경 사유" htmlFor="attribution-reason" required><textarea id="attribution-reason" name="reason" rows={2} maxLength={500} defaultValue={m.form.reason} required/></FormRow>
        </FormTable>
        <div className="wl-form-actions"><button className="t-btn primary" disabled={conflict}>귀속 이력 저장</button></div>
      </Form>
    </section>
    <section className="wl-section"><h2>귀속 분류 이력</h2>
      <div className="table-scroll t-sheet-compact" role="region" aria-label="귀속 분류 이력 표" tabIndex={0}><table aria-label="귀속 분류 이력">
        <thead><tr>{['분류','귀속연도','근거','사유','등록자','등록 시각'].map(label=><th key={label} scope="col">{label}</th>)}</tr></thead>
        <tbody>{m.history.map(item=><tr key={item.id}>
          <td>{item.classificationStatus==='CONFIRMED'?'확정':'미분류'}</td>
          <td>{item.entitlementYear==null?'—':`${item.entitlementYear}년`}</td>
          <td>{item.basis}</td><td>{item.reason}</td><td>{item.createdByName??'등록 담당자'}</td><td>{fmtDateTime(item.createdAt)}</td>
        </tr>)}
      </tbody></table></div>
      {!m.history.length&&<p>귀속 미확인입니다. 기준일로 자동 분류하지 않습니다.</p>}
    </section>
  </section>;
}
