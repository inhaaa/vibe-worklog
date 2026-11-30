import { useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { PageHeader } from '../components/PageHeader';
import { fetchPage, PAGE_ACCEPT, PageDownload, PageRequestError, requestJson } from '../transport';
import type { CsrfToken, PageProps } from '../types';
import { ErrorNotice, Form, duration, fmtDate, fmtDateTime } from '../ui';
import './PayrollHandoffPages.css';

const adminUrl = '/admin/payroll/handoffs';
const inboxUrl = '/payroll/handoffs';
const xlsx = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const statusNames = { WAITING: '수신 대기', RECEIVED: '수신 확인', STALE: '재인계 필요', SUPERSEDED: '이전 인계' };
type Status = keyof typeof statusNames;
interface Receipt {
  receivedBy: string; receiverName: string; receivedAt: string; revision: number;
}
interface Handoff {
  id: string; month: string; revision: number; closureId: string; closureVersion: number; closedAt: string;
  publisherName: string; publishedAt: string; employeeCount: number; exitCount: number;
  status: Status; receipt: Receipt | null;
}
interface Preview {
  month: string; companyName: string; closureId: string | null; closureVersion: number | null; closedAt: string | null;
  exitExpected: number; exitReady: number; previewToken: string | null; history: Handoff[];
  blockers: { code: string; message: string; employeeNo?: string; employeeName?: string }[];
}
interface Inbox {
  month: string | null; status: Status | null; page: number; hasNext: boolean; rows: Handoff[];
}
interface EmployeeSnapshot { employeeId: string; employeeNo: string; employeeName: string }
interface Attendance extends EmployeeSnapshot {
  organizationName: string | null; organizationCode: string | null;
  employedDays: number; workedDays: number | null; actualMillis: number | null; leaveDays: number;
  paidLeaveMillis: number | null; approvedOvertimeMillis: number | null; unapprovedExtraMillis: number | null;
  nightWorkMillis: number | null; holidayWorkMillis: number | null;
  lateCount: number | null; lateMillis: number | null; earlyLeaveCount: number | null; earlyLeaveMillis: number | null;
  absenceDays: number | null;
}
interface ExitBucket {
  entitlementYear: number | null; usableFrom: string; usableTo: string | null;
  openingDays: number; grantDays: number; carryDays: number; usedDays: number; restoredDays: number;
  adjustmentDays: number; expireDays: number; balanceDays: number; settlementDays: number;
}
interface Exit extends EmployeeSnapshot {
  leftOn: string; settlementId: string; settledAt: string; settlementDays: number; buckets: ExitBucket[];
}
interface Detail {
  companyName: string; handoff: Handoff; canAcknowledge: boolean; attendance: Attendance[]; exits: Exit[];
}
type RequestKind = 'publish' | 'download' | 'ack';
const number = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 3 });
const count = (value: number | null, unit: string) => value == null ? '미확정' : number.format(value) + unit;
const days = (value: number | null) => count(value, '일');
const clock = (millis: number | null) => {
  if (millis == null) return '미확정';
  const [hours, minutes, seconds] = duration(millis).split(':').map(Number);
  return [hours && hours + '시간', minutes && minutes + '분', seconds && seconds + '초'].filter(Boolean).join(' ') || '0시간';
};
const minutes = (millis: number | null) => count(millis == null ? null : Math.trunc(millis / 60_000), '분');
const handoffUrl = (id: string) => inboxUrl + '/' + encodeURIComponent(id);
const current = (handoff: Handoff) => handoff.status === 'WAITING' || handoff.status === 'RECEIVED';

function useRequest() {
  const active = useRef<AbortController | null>(null);
  const [working, setWorking] = useState<RequestKind | null>(null);
  const [issue, setIssue] = useState<{ action: RequestKind; message: string; blocked?: 'stale' | 'denied' | 'missing' }>();
  useEffect(() => () => active.current?.abort(), []);

  async function run(action: RequestKind, attempt: (signal: AbortSignal) => Promise<void>) {
    if (active.current) return;
    const controller = new AbortController();
    active.current = controller;
    setWorking(action);
    setIssue(undefined);
    try {
      await attempt(controller.signal);
    } catch (cause) {
      if (controller.signal.aborted) return;
      if (cause instanceof PageRequestError) {
        if (cause.status === 401 || cause.status === 403 || cause.reauthenticate) {
          setIssue({ action, blocked: 'denied', message: '로그인 상태와 급여 인계 권한을 확인해 주세요.' });
          return;
        }
        if (cause.status === 409) {
          setIssue({ action, blocked: 'stale', message: '인계 상태가 바뀌었습니다. 최신 상태를 다시 조회해 주세요.' });
          return;
        }
        if (cause.status === 404) {
          setIssue({ action, blocked: 'missing', message: '인계 자료를 찾을 수 없습니다.' });
          return;
        }
      }
      const message = action === 'download' ? 'Excel 파일을 받지 못했습니다. 다시 시도해 주세요.'
        : '요청 결과를 확인할 수 없습니다. 같은 요청으로 다시 확인해 주세요.';
      setIssue({ action, message });
    } finally {
      active.current = null;
      if (!controller.signal.aborted) setWorking(null);
    }
  }
  return { working, issue, run };
}

function SeoulTime({ value }: { value: string }) {
  return <time dateTime={value}>{fmtDateTime(value)}</time>;
}
function Facts({ items }: { items: [string, ReactNode][] }) {
  return <dl className="payroll-facts">{items.map(([label, value]) =>
    <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>;
}
function StatusLabel({ status }: { status: Status }) {
  return <span className="payroll-status" data-status={status}>{statusNames[status]}</span>;
}
function History({ rows, inbox = false }: { rows: Handoff[]; inbox?: boolean }) {
  if (!rows.length) return <p>조회된 인계가 없습니다.</p>;
  return <table className="payroll-history" role="table" aria-label={inbox ? '급여 인계 목록' : '인계 이력'}>
    <thead role="rowgroup"><tr role="row">{['대상 월·버전', '상태', '발행 (서울)', '대상', '수신 (서울)', ...(inbox ? ['상세'] : [])]
      .map(label => <th key={label} scope="col" role="columnheader">{label}</th>)}</tr></thead>
    <tbody role="rowgroup">{rows.map(row => <tr key={row.id} role="row">
      <td role="cell" data-label="대상 월·버전"><strong>{row.month}</strong><small>인계 v{row.revision} · 마감 v{row.closureVersion}</small></td>
      <td role="cell" data-label="상태"><StatusLabel status={row.status} /></td>
      <td role="cell" data-label="발행 (서울)">{row.publisherName}<small><SeoulTime value={row.publishedAt} /></small></td>
      <td role="cell" data-label="대상">근태 {count(row.employeeCount, '명')}<small>퇴사 {count(row.exitCount, '명')}</small></td>
      <td role="cell" data-label="수신 (서울)">{row.receipt ? <>{row.receipt.receiverName}
        <small><SeoulTime value={row.receipt.receivedAt} /></small></> : '미수신'}</td>
      {inbox && <td role="cell" data-label="상세"><a className="t-btn" href={handoffUrl(row.id)}>인계 상세</a></td>}
    </tr>)}</tbody>
  </table>;
}

function MonthField({ month, required = false }: { month: string | null; required?: boolean }) {
  return <label>대상 월<input className="t-input" type="month" name="month" defaultValue={month ?? ''} required={required} /></label>;
}
function AdminHandoffs({ model, csrf, reload }: { model: Preview; csrf: CsrfToken; reload: () => void }) {
  const request = useRequest();
  const command = useRef<string | undefined>(undefined);
  const [published, setPublished] = useState<number | null>(null);
  const sameClosePublished = model.history.some(row => row.closureId === model.closureId);
  const canPublish = model.closureId && model.closureVersion != null && model.previewToken && !model.blockers.length
    && !sameClosePublished && !request.issue?.blocked && published == null;

  function publish() {
    if (!canPublish) return;
    void request.run('publish', async signal => {
      const result = await requestJson<{ id: string; revision: number }>(adminUrl, { csrf,
        body: { month: model.month, closureVersion: model.closureVersion, previewToken: model.previewToken,
          commandId: command.current ??= crypto.randomUUID() } }, signal);
      if (!result?.id || !Number.isInteger(result.revision)) throw new Error();
      if (signal.aborted) return;
      setPublished(result.revision);
      reload();
    });
  }
  return <div className="payroll-page">
    <PageHeader title="급여 인계 관리" />
    {request.issue?.blocked !== 'denied' && <>
      <Form className="wl-querybar payroll-query" method="get" action={adminUrl} role="search" aria-label="인계 대상 월 조회">
        <MonthField month={model.month} required />
        <button className="t-btn" type="submit">조회</button>
      </Form>
      <section className="wl-section" aria-label="인계 준비 상태">
        <header className="payroll-section-head"><h2>인계 준비 상태</h2><strong>{model.companyName} · {model.month}</strong></header>
        <Facts items={[
          ['회사 전체 마감', model.closureVersion == null ? '미마감' : <>마감 v{model.closureVersion}</>],
          ['마감 시각 (서울)', model.closedAt ? <SeoulTime value={model.closedAt} /> : '미마감'],
          ['확정 퇴사 정산', model.exitExpected ? model.exitReady + '명 / 대상 ' + model.exitExpected + '명' : '퇴사자 0명'],
        ]} />
        {model.blockers.length > 0 && <ul className="payroll-blockers">
          {model.blockers.map((row, index) => <li key={row.code + ':' + index}>
            {(row.employeeNo || row.employeeName) && <strong>{[row.employeeNo, row.employeeName].filter(Boolean).join(' · ')}</strong>}
            <span>{row.message}</span>
          </li>)}
        </ul>}
        {sameClosePublished && <p>이 마감 버전은 이미 인계했습니다.</p>}
        <ErrorNotice message={request.issue?.message ?? ''} />
        {request.issue?.blocked === 'stale' && <button type="button" className="t-btn" onClick={reload}>최신 상태 다시 조회</button>}
        {canPublish && <button className="t-btn primary" type="button" disabled={!!request.working} onClick={publish}>
          {request.working ? '발행 중' : request.issue ? '같은 발행 다시 확인' : '인계 발행'}
        </button>}
        {published != null && <p role="status">인계 v{published}을 발행했습니다.</p>}
      </section>
      <section className="wl-section"><h2>인계 이력</h2><History rows={model.history} /></section>
    </>}
    {request.issue?.blocked === 'denied' && <ErrorNotice message={request.issue.message} />}
  </div>;
}

function InboxPage({ model }: { model: Inbox }) {
  function pageUrl(page: number) {
    const query = new URLSearchParams();
    if (model.month) query.set('month', model.month);
    if (model.status) query.set('status', model.status);
    query.set('page', String(page));
    return inboxUrl + '?' + query;
  }
  return <div className="payroll-page">
    <PageHeader title="급여 인계함" />
    <Form className="wl-querybar payroll-query" method="get" action={inboxUrl} role="search" aria-label="급여 인계 검색">
      <MonthField month={model.month} />
      <label>인계 상태<select className="t-select" name="status" defaultValue={model.status ?? ''}>
        <option value="">전체</option>
        {Object.entries(statusNames).map(([status, label]) => <option key={status} value={status}>{label}</option>)}
      </select></label>
      <button className="t-btn" type="submit">조회</button>
    </Form>
    <section className="wl-section">
      <h2>급여 인계 목록</h2>
      <History rows={model.rows} inbox />
      {(model.page > 0 || model.hasNext) && <nav className="payroll-actions" aria-label="급여 인계 검색 페이지">
        {model.page > 0 && <a className="t-btn" href={pageUrl(model.page - 1)}>이전</a>}
        <span>{model.page + 1}페이지</span>
        {model.hasNext && <a className="t-btn" href={pageUrl(model.page + 1)}>다음</a>}
      </nav>}
    </section>
  </div>;
}

function WorkFacts({ row }: { row: Attendance }) {
  return <article className="payroll-record">
    <h4>{[row.organizationCode, row.organizationName].filter(Boolean).join(' · ') || '소속 미등록'}</h4>
    <p className="t-muted">{row.employeeNo} · {row.employeeName}</p>
    <Facts items={[
      ['재직일', days(row.employedDays)], ['실근로일', days(row.workedDays)], ['실근로시간', clock(row.actualMillis)],
      ['사용 휴가', days(row.leaveDays)], ['유급휴가 인정시간', clock(row.paidLeaveMillis)],
      ['인정 연장', clock(row.approvedOvertimeMillis)], ['야간 근로', clock(row.nightWorkMillis)], ['휴일 근로', clock(row.holidayWorkMillis)],
      ['지각', count(row.lateCount, '회') + ' · ' + minutes(row.lateMillis)],
      ['조퇴', count(row.earlyLeaveCount, '회') + ' · ' + minutes(row.earlyLeaveMillis)], ['결근', days(row.absenceDays)],
      ['승인 없는 초과 (검토)', clock(row.unapprovedExtraMillis)],
    ]} />
  </article>;
}
function ExitFacts({ row }: { row: Exit }) {
  return <>
    <p className="t-muted">{row.employeeNo} · {row.employeeName}</p>
    <Facts items={[
      ['마지막 재직일', fmtDate(row.leftOn)], ['정산 일수', <strong>{days(row.settlementDays)}</strong>],
      ['영수증 번호', row.settlementId], ['확정 시각 (서울)', <SeoulTime value={row.settledAt} />],
    ]} />
    {row.buckets.length > 0 && <details className="payroll-buckets">
      <summary>묶음별 정산 근거</summary>
      {row.buckets.map((bucket, index) => <article key={index} className="payroll-record">
        <h4>{bucket.entitlementYear == null ? '귀속 연도 미지정' : bucket.entitlementYear + '년 귀속'}</h4>
        <p>사용 가능 기간 {fmtDate(bucket.usableFrom)} ~ {bucket.usableTo ? fmtDate(bucket.usableTo) : '종료일 미지정'}</p>
        <Facts items={[
          ['기초', days(bucket.openingDays)], ['부여', days(bucket.grantDays)], ['이월', days(bucket.carryDays)],
          ['사용', days(bucket.usedDays)], ['복원', days(bucket.restoredDays)], ['조정', days(bucket.adjustmentDays)],
          ['만료', days(bucket.expireDays)], ['잔여', days(bucket.balanceDays)], ['정산', days(bucket.settlementDays)],
        ]} />
      </article>)}
    </details>}
  </>;
}

interface Comparison {
  identity: EmployeeSnapshot; attendance: Attendance[]; exit?: Exit; terms: string[];
}
function EmployeeComparison({ attendance, exits }: Pick<Detail, 'attendance' | 'exits'>) {
  const [query, setQuery] = useState('');
  const [selectedId, setSelectedId] = useState('');
  const employees = useMemo(() => {
    const map = new Map<string, Comparison>();
    function person(row: EmployeeSnapshot) {
      const employee = map.get(row.employeeId) ?? { identity: row, attendance: [], terms: [] };
      employee.terms.push(row.employeeNo.toLocaleLowerCase(), row.employeeName.toLocaleLowerCase());
      map.set(row.employeeId, employee);
      return employee;
    }
    for (const row of attendance) person(row).attendance.push(row);
    for (const row of exits) person(row).exit = row;
    return Array.from(map.values()).sort((a, b) => a.identity.employeeNo.localeCompare(b.identity.employeeNo, 'ko', { numeric: true }));
  }, [attendance, exits]);
  const terms = query.trim().toLocaleLowerCase().split(/\s+/).filter(Boolean);
  const matches = employees.filter(employee => terms.every(term => employee.terms.some(value => value.includes(term))));
  const selected = matches.find(employee => employee.identity.employeeId === selectedId) ?? matches[0];

  return <section className="wl-section" aria-label="사원별 대조">
    <h2>사원별 대조</h2>
    {employees.length ? <>
      <div className="payroll-query payroll-employee-query">
        <label>사번 또는 이름<input className="t-input" type="search" value={query} onChange={event => setQuery(event.target.value)} /></label>
        <label>대조 사원<select className="t-select" value={selected?.identity.employeeId ?? ''} disabled={!selected}
          onChange={event => setSelectedId(event.target.value)}>
          {!selected && <option value="">검색 결과 없음</option>}
          {matches.map(({ identity }) => <option key={identity.employeeId} value={identity.employeeId}>
            {identity.employeeNo} · {identity.employeeName}</option>)}
        </select></label>
      </div>
      <p className="t-muted" role="status">검색 결과 {count(matches.length, '명')}</p>
    </> : null}
    {selected ? <div className="payroll-comparison">
      <section aria-label="월 마감 근태"><h3>월 마감 근태</h3>
        {selected.attendance.length ? selected.attendance.map((row, index) =>
          <WorkFacts key={index} row={row} />) : <p>이 사원의 월 마감 근태가 없습니다.</p>}
      </section>
      <section aria-label="퇴사 정산"><h3>퇴사 정산</h3>
        {selected.exit ? <ExitFacts row={selected.exit} /> : <p>이번 달 퇴사 정산 대상이 아닙니다.</p>}
      </section>
    </div> : <p>{employees.length ? '조건에 맞는 사원이 없습니다.' : '대조할 사원이 없습니다.'}</p>}
  </section>;
}

async function workbook(url: string, signal: AbortSignal): Promise<PageDownload> {
  try {
    const { envelope, status } = await fetchPage(url, { signal, headers: {
      Accept: xlsx + ', application/json;q=0.9, ' + PAGE_ACCEPT + ';q=0.8',
    } });
    if (envelope.page === 'login' || envelope.data.reauthenticate === true) throw new PageRequestError(401, '', true);
    throw new PageRequestError(status, '');
  } catch (result) {
    if (result instanceof PageDownload && result.blob.type.split(';')[0] === xlsx && result.blob.size > 0) return result;
    throw result;
  }
}

function HandoffDetail({ model, csrf, reload }: { model: Detail; csrf: CsrfToken; reload: () => void }) {
  const request = useRequest();
  const command = useRef<string | undefined>(undefined);
  const [received, setReceived] = useState<Receipt | null>(null);
  const [downloaded, setDownloaded] = useState(false);
  const { handoff } = model;
  const receipt = received ?? handoff.receipt;
  const status = received ? 'RECEIVED' : handoff.status;
  const valid = current(handoff) && !request.issue?.blocked;
  const base = handoffUrl(handoff.id);
  const restricted = request.issue?.blocked === 'denied' || request.issue?.blocked === 'missing';
  const backUrl = restricted ? inboxUrl : inboxUrl + '?' + new URLSearchParams({ month: handoff.month });
  function acknowledge() {
    void request.run('ack', async signal => {
      const result = await requestJson<Receipt>(base + '/ack', { csrf,
        body: { expectedRevision: handoff.revision, commandId: command.current ??= crypto.randomUUID() } }, signal);
      if (result?.revision !== handoff.revision || !result.receivedAt || !result.receiverName) throw new Error();
      if (!signal.aborted) setReceived(result);
    });
  }
  function download() {
    setDownloaded(false);
    void request.run('download', async signal => {
      const file = await workbook(base + '/export', signal);
      if (signal.aborted) return;
      file.save();
      setDownloaded(true);
    });
  }
  return <div className="payroll-page">
    <PageHeader title="급여 인계 상세" actions={<a className="t-btn" href={backUrl}>인계함</a>} />
    <ErrorNotice message={request.issue?.message ?? ''} />
    {request.issue?.blocked === 'stale' && <button type="button" className="t-btn" onClick={reload}>최신 상태 다시 조회</button>}
    {!restricted && <section className="wl-section" aria-label="인계 상태">
      <header className="payroll-section-head"><h2>{model.companyName} · {handoff.month}</h2>
        <StatusLabel status={request.issue?.blocked === 'stale' ? 'STALE' : status} />
      </header>
      <Facts items={[
        ['인계 버전', 'v' + handoff.revision], ['마감 버전', 'v' + handoff.closureVersion],
        ['마감 시각 (서울)', <SeoulTime value={handoff.closedAt} />],
        ['발행자', handoff.publisherName], ['발행 시각 (서울)', <SeoulTime value={handoff.publishedAt} />],
        ['대상 인원', <>근태 {count(handoff.employeeCount, '명')} · 퇴사 {count(handoff.exitCount, '명')}</>],
        ['최초 수신자', receipt?.receiverName ?? '미수신'],
        ['수신 시각 (서울)', receipt ? <SeoulTime value={receipt.receivedAt} /> : '미수신'],
      ]} />
      {handoff.status === 'STALE' && <p>원본이 변경되어 새 인계가 필요합니다.</p>}
      {handoff.status === 'SUPERSEDED' && <p>더 최근 인계가 발행됐습니다.</p>}
      {valid && <div className="payroll-actions">
        <button className="t-btn" type="button" disabled={!!request.working} onClick={download}>
          {request.working === 'download' ? 'Excel 준비 중' : '합본 Excel 다운로드'}
        </button>
        {!receipt && model.canAcknowledge && <button className="t-btn primary" type="button" disabled={!!request.working} onClick={acknowledge}>
          {request.working === 'ack' ? '수신 기록 중' : request.issue?.action === 'ack' ? '같은 수신 다시 확인' : '수신 확인'}
        </button>}
      </div>}
      {valid && status === 'WAITING' && !model.canAcknowledge && <p>인계본을 발행한 계정은 수신 확인할 수 없습니다.</p>}
      {downloaded && valid && <p role="status">합본 Excel 다운로드를 시작했습니다.</p>}
      {received && valid && <p role="status">인계 v{received.revision} 수신을 확인했습니다.</p>}
    </section>}
    {valid && <EmployeeComparison attendance={model.attendance} exits={model.exits} />}
  </div>;
}

export function PayrollHandoffPages({ page, data, csrf, reload }: PageProps) {
  if (data.workspacePublicDemo === true) return null;
  if (page === 'payroll/admin-handoffs') {
    const model = data.payrollPreview as Preview;
    return <AdminHandoffs model={model} key={model.month + '/' + model.previewToken} csrf={csrf} reload={reload} />;
  }
  if (page === 'payroll/handoffs') {
    const model = data.payrollList as Inbox;
    return <InboxPage model={model} key={model.month + '/' + model.status} />;
  }
  if (page === 'payroll/handoff-detail') {
    const model = data.payrollDetail as Detail;
    return <HandoffDetail model={model} key={model.handoff.id + '/' + model.handoff.status} csrf={csrf} reload={reload} />;
  }
  return null;
}
