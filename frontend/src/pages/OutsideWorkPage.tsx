import { useId, useRef, useState } from 'react';
import { PageHeader } from '../components/PageHeader';
import type { CsrfToken, PageProps } from '../types';
import { FormRow, FormTable } from '../ui';
import { sheetColumn, WorklogSheet } from '../components/WorklogSheet';
import { outsideWorkNames, requestKindName } from './leavePart';
import { requestStatus } from './requestStatus';
import { RequestTypeChange } from './RequestApplicationLinks';
import './OvertimePage.css';

interface Row { id: string; kind: string; outsideWorkKind?: string | null; fromDate: string; toDate: string;
  status: string; effectStatus: string; currentStep?: number; totalSteps?: number }
interface Model { today: string; requests: Row[] }
interface Route { eligible: boolean; message?: string | null; routeToken?: string | null; steps: { role?: string; approverName: string }[] }
/** 종료일 상한: 시작일 포함 31일. */
const lastDay = (from: string) => from ? new Date(Date.parse(from + 'T00:00:00Z') + 30 * 86_400_000).toISOString().slice(0, 10) : undefined;
class HttpError extends Error {
  constructor(message: string, readonly status: number) { super(message); }
}
async function call<T>(path: string, csrf: CsrfToken, body?: unknown): Promise<T> {
  const res = await fetch(path, body === undefined ? { credentials: 'same-origin', headers: { Accept: 'application/json' } }
    : { method: 'POST', credentials: 'same-origin', body: JSON.stringify(body),
      headers: { 'Content-Type': 'application/json', Accept: 'application/json', [csrf.headerName]: csrf.token } });
  if (res.redirected || res.status === 401 || res.status === 403) throw new HttpError('로그인 상태와 신청 권한을 확인해 주세요.', 403);
  if (!res.ok) {
    const error = await res.json().catch(() => ({}));
    throw new HttpError(error.message || '요청을 처리할 수 없습니다.', res.status);
  }
  return res.json();
}

function Compose({ today, csrf }: { today: string; csrf: CsrfToken }) {
  const id = useId();
  const [kind, setKind] = useState('FIELD');
  const [from, setFrom] = useState(today);
  const [to, setTo] = useState(today);
  const [reason, setReason] = useState('');
  const [route, setRoute] = useState<Route>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [uncertain, setUncertain] = useState(false);
  const commandId = useRef('');
  const last = lastDay(from);
  const invalid = from && from < today ? '지난 날은 출퇴근 정정으로 신청해 주세요.' : last && to > last ? '사외 근무는 31일 이내로 신청해 주세요.' : '';
  function clear() { setRoute(undefined); setError(''); setUncertain(false); }
  async function preview() {
    setBusy(true); setError('');
    try {
      const result = await call<Route>('/requests/route-preview?kind=OUTSIDE_WORK', csrf);
      if (!result.eligible) { setError(result.message || '결재선을 확인할 수 없습니다.'); return; }
      setRoute(result); commandId.current = crypto.randomUUID();
    } catch (e) {
      setError(e instanceof HttpError ? e.message : '결재선을 불러올 수 없습니다. 다시 시도해 주세요.');
    } finally { setBusy(false); }
  }
  async function submit() {
    if (!route) return;
    setBusy(true); setError('');
    try {
      const result = await call<{ id: string }>('/me/outside-work/submit', csrf,
        { kind, from, to, reason, routeToken: route.routeToken, commandId: commandId.current });
      location.assign('/requests/' + encodeURIComponent(result.id));
    } catch (e) {
      if (!(e instanceof HttpError) || e.status >= 500) {
        setUncertain(true); setError('제출 결과를 확인할 수 없습니다. 같은 신청으로 다시 확인해 주세요.');
      } else { clear(); setError(e.message); }
    } finally { setBusy(false); }
  }
  return <section className="wl-section ot-compose" data-unsaved-changes={String(Boolean(reason))} data-modal-busy={String(busy)}><h2>신청서</h2>
    <RequestTypeChange current="OUTSIDE_WORK"/>
    <form onSubmit={e => { e.preventDefault(); void preview(); }}>
      <fieldset disabled={busy || uncertain} onChange={clear}>
        <FormTable>
          <FormRow label="근무 종류" htmlFor={id + '-kind'}>
            <select id={id + '-kind'} className="t-select" value={kind} onChange={e => setKind(e.target.value)}>
              {Object.entries(outsideWorkNames).map(([value, name]) => <option key={value} value={value}>{name}</option>)}
            </select>
          </FormRow>
          <FormRow label="시작일" htmlFor={id + '-from'} required>
            <input id={id + '-from'} required type="date" className="t-input" min={today} value={from}
              onChange={e => { setFrom(e.target.value); if (to < e.target.value) setTo(e.target.value); }} />
          </FormRow>
          <FormRow label="종료일" htmlFor={id + '-to'} required>
            <input id={id + '-to'} required type="date" className="t-input" min={from || today} max={last} value={to} onChange={e => setTo(e.target.value)} />
          </FormRow>
          <FormRow label="사유" htmlFor={id + '-reason'} required>
            <textarea id={id + '-reason'} className="t-input" required maxLength={500} rows={2} value={reason} onChange={e => setReason(e.target.value)} />
          </FormRow>
        </FormTable>
        <p>출장일은 출퇴근 기록이 없어도 소정근로를 인정합니다. 외근·재택은 출퇴근 기록으로 계산합니다. 최대 31일까지 신청합니다.</p>
        <button type="submit" className="t-btn" disabled={!reason.trim() || !!invalid}>결재선 확인</button>
      </fieldset>
      {route && <section aria-label="제출 전 확인" className="ot-review"><h3>제출 전 확인</h3>
        <p>{outsideWorkNames[kind]} · {from} ~ {to}</p>
        <ol>{route.steps.map((step, i) => <li key={i}>{step.role && step.role + ' · '}{step.approverName}</li>)}</ol>
        <button type="button" className="t-btn primary" disabled={busy} onClick={() => void submit()}>
          {uncertain ? '같은 신청 다시 제출' : '사외 근무 제출'}</button>
      </section>}
      {(invalid || error) && <p role="alert">{invalid || error}</p>}
    </form>
  </section>;
}

function Rows({ rows }: { rows: Row[] }) {
  return <section className="wl-section">
    <WorklogSheet<Row> label="내 사외 근무 신청" title="내 사외 근무 신청" rows={rows} getRowId={r=>r.id} emptyMessage="신청한 사외 근무가 없습니다."
      columns={[
        { field: 'kind', headerName: '종류', minWidth: 174, flex: 1, valueGetter: ({data}) => data && requestKindName(data.kind, null, null, data.outsideWorkKind) },
        { field: 'fromDate', headerName: '시작일', minWidth: 126 },
        { field: 'toDate', headerName: '종료일', minWidth: 126 },
        { field: 'status', headerName: '처리 상태', minWidth: 120, valueGetter: ({data}) => data && requestStatus(data).label },
        { colId: 'step', headerName: '결재 단계', minWidth: 110, valueGetter: ({data}) => data?.status === 'PENDING' && data.totalSteps ? `${data.currentStep}/${data.totalSteps}단계` : '—' },
        sheetColumn<Row>({ colId:'detail', headerName: '상세', minWidth: 96, sortable: false, filter: false },
          r => <a href={'/requests/' + encodeURIComponent(r.id)}>상세 보기</a>),
      ]}/>
    <p className="t-muted">승인된 사외 근무의 취소는 상세 화면에서 신청합니다.</p>
  </section>;
}

export function OutsideWorkPage({ page, data, csrf }: PageProps) {
  if (page !== 'outside-work/employee') return null;
  const m = data.outsideWork as Model;
  return <div className="ot-page"><PageHeader title="사외 근무 신청" />
    <Compose today={m.today} csrf={csrf} /><Rows rows={m.requests} /></div>;
}
