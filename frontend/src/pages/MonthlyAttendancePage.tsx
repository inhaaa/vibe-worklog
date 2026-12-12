import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { PageHeader } from '../components/PageHeader';
import { PageRequestError, requestJson } from '../transport';
import type { CsrfToken } from '../types';
import { ErrorNotice, Form, FormRow, FormTable } from '../ui';
import { MonthCloseHistory, type Transition } from './MonthClosePanel';
import './MonthlyAttendancePage.css';

const path = '/admin/attendance/monthly';
const closePath = '/admin/attendance/month-close';
const monthFormat = /^(?!0000)\d{4}-(?:0[1-9]|1[0-2])$/;

type Scope = 'ALL' | 'EMPLOYEE';
type Target = { month: string; scope: 'ALL' } | { month: string; scope: 'EMPLOYEE'; employeeNo: string };
interface Range { month: string; from: string; through: string; employeeCount: number }
interface Preview extends Range { previewToken: string }
interface Receipt extends Range { batchId: string; dayCount: number; checkedDayCount: number }
type Command = Target & { previewToken: string; commandId: string };
type CloseRead = { month: string; status: 'OPEN' | 'CLOSED'; history?: Transition[]; hasMoreHistory?: boolean } | { month: string; status: 'FAILED'; message: string };
type Stage = 'input' | 'checking' | 'review' | 'running' | 'uncertain' | 'done';

const stageLabels = { input: '실행 전', checking: '집계 대상 확인 중', review: '실행 준비', running: '집계 중',
  uncertain: '결과 확인 필요', done: '집계 완료' } satisfies Record<Stage, string>;

const count = (value: number) => Number.isSafeInteger(value) && value >= 0;
const dateInMonth = (value: string, month: string) => typeof value === 'string'
  && value.startsWith(month + '-') && value.length === 10 && Number.isFinite(Date.parse(value));

function validRange(range: Range, target: Target) {
  return range?.month === target.month && dateInMonth(range.from, target.month) && dateInMonth(range.through, target.month)
    && range.from <= range.through && count(range.employeeCount) && range.employeeCount >= 1
    && (target.scope !== 'EMPLOYEE' || range.employeeCount === 1);
}

export interface MonthlyAttendancePageProps {
  month: string;
  latestMonth: string;
  canExecute: boolean;
  csrf: CsrfToken;
}

export function MonthlyAttendancePage({ month: initialMonth, latestMonth, canExecute, csrf }: MonthlyAttendancePageProps) {
  const [month, setMonth] = useState(initialMonth);
  const [scope, setScope] = useState<Scope>('ALL');
  const [employeeNo, setEmployeeNo] = useState('');
  const [stage, setStage] = useState<Stage>('input');
  const [closure, setClosure] = useState<CloseRead>();
  const [readAttempt, setReadAttempt] = useState(0);
  const [review, setReview] = useState<{ target: Target; range: Preview }>();
  const [receipt, setReceipt] = useState<Receipt>();
  const [error, setError] = useState('');
  const running = useRef(false);
  const command = useRef<Command | null>(null);
  const panelHeading = useRef<HTMLHeadingElement>(null);
  const monthId = useId(), employeeNoId = useId(), reviewId = useId(), linksId = useId();
  const validMonth = monthFormat.test(month) && month <= latestMonth;
  const current = closure?.month === month ? closure : undefined;
  const locked = stage === 'checking' || stage === 'running' || stage === 'uncertain';
  const ready = canExecute && validMonth && current?.status === 'OPEN';
  const monthCloseLabel = !validMonth ? '기준 월 선택' : current?.status === 'CLOSED' ? '마감 완료'
    : current?.status === 'OPEN' ? '마감 전' : current?.status === 'FAILED' ? '조회 실패' : '마감 상태 조회 중';

  useEffect(() => {
    if (!validMonth) return;
    const controller = new AbortController();
    requestJson<CloseRead>(closePath + '?' + new URLSearchParams({ month }), undefined, controller.signal).then(result => {
      if (controller.signal.aborted) return;
      if (result?.month !== month || (result.status !== 'OPEN' && result.status !== 'CLOSED')) throw new Error();
      setClosure(result);
    }).catch(failure => {
      if (controller.signal.aborted) return;
      setClosure({ month, status: 'FAILED', message: failure instanceof PageRequestError ? failure.message : '월 마감 상태를 확인하지 못했습니다.' });
    });
    return () => controller.abort();
  }, [month, readAttempt, validMonth]);

  useEffect(() => {
    if (stage === 'review' || stage === 'done') panelHeading.current?.focus();
  }, [stage]);

  function resetTarget() {
    setStage('input'); setReview(undefined); setReceipt(undefined); setError('');
    command.current = null;
  }

  function readCloseAgain() {
    setClosure(undefined);
    setReadAttempt(current => current + 1);
  }

  async function confirmTarget(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (running.current || locked || stage === 'review' || !ready || scope === 'EMPLOYEE' && !employeeNo.trim()) return;
    const target: Target = scope === 'ALL' ? { month, scope } : { month, scope, employeeNo: employeeNo.trim() };
    running.current = true;
    resetTarget();
    setStage('checking');
    try {
      const range = await requestJson<Preview>(path + '/preview', { csrf, body: target });
      if (!validRange(range, target) || typeof range.previewToken !== 'string' || !range.previewToken) throw new Error();
      setReview({ target, range });
      setStage('review');
    } catch (failure) {
      setError(failure instanceof PageRequestError ? failure.message : '집계 대상을 확인하지 못했습니다. 다시 확인해 주세요.');
      setStage('input');
      if (failure instanceof PageRequestError && failure.status === 409) readCloseAgain();
    } finally { running.current = false; }
  }

  async function execute() {
    if (running.current || !canExecute || !review || !(stage === 'review' && ready || stage === 'uncertain')) return;
    running.current = true;
    command.current ??= { ...review.target, previewToken: review.range.previewToken, commandId: crypto.randomUUID() };
    setStage('running'); setError('');
    try {
      const result = await requestJson<Receipt>(path, { csrf, body: command.current });
      if (!validRange(result, review.target) || result.from !== review.range.from || result.through !== review.range.through
        || result.employeeCount !== review.range.employeeCount || typeof result.batchId !== 'string' || !result.batchId
        || !count(result.dayCount) || !count(result.checkedDayCount) || result.dayCount > result.checkedDayCount) throw new Error();
      setReceipt(result);
      setStage('done');
      command.current = null;
    } catch (failure) {
      if (failure instanceof PageRequestError && failure.status >= 400 && failure.status < 500) {
        resetTarget();
        setError(failure.message);
        if (failure.status === 409) readCloseAgain();
      } else {
        setError('집계 결과를 확인하지 못했습니다. 같은 요청을 다시 보내 처리 결과를 확인해 주세요.');
        setStage('uncertain');
      }
    } finally { running.current = false; }
  }

  const monthQuery = new URLSearchParams({ month });
  const detailQuery = new URLSearchParams({ view: 'detail', month });

  return <div className="wl-monthly-attendance" data-modal-busy={stage === 'running'} data-unsaved-changes={stage === 'uncertain'}>
    <PageHeader title="월 근태·근무 집계" help="전체 사원 또는 사번을 지정하여 해당 월의 근태를 집계합니다." />
    <div className="wl-monthly-layout">
      <div className="wl-monthly-workflow">
        <section className="wl-monthly-panel" aria-label="집계 조건">
          <Form action={path + '/preview'} onSubmit={confirmTarget}>
            <FormTable>
              <FormRow label="기준 월" htmlFor={monthId} required>
                <input className="t-input" id={monthId} name="month" type="month" value={month} max={latestMonth} required
                  disabled={locked} onChange={event => { setMonth(event.currentTarget.value); setClosure(undefined); resetTarget(); }} />
              </FormRow>
              <FormRow label="집계 대상">
                <label className="checkbox-label"><input type="radio" name="scope" value="ALL" checked={scope === 'ALL'} disabled={locked}
                  onChange={() => { setScope('ALL'); resetTarget(); }} />전체 사원</label>
                <label className="checkbox-label"><input type="radio" name="scope" value="EMPLOYEE" checked={scope === 'EMPLOYEE'} disabled={locked}
                  onChange={() => { setScope('EMPLOYEE'); resetTarget(); }} />사번 지정</label>
              </FormRow>
              {scope === 'EMPLOYEE' && <FormRow label="사번" htmlFor={employeeNoId} required>
                <input className="t-input" id={employeeNoId} name="employeeNo" value={employeeNo} maxLength={40} required
                  disabled={locked} onChange={event => { setEmployeeNo(event.currentTarget.value); resetTarget(); }} />
              </FormRow>}
              <FormRow label="마감 상태">
                <span className="wl-monthly-state" data-state={current?.status} role="status">{monthCloseLabel}</span>
                {current?.status === 'FAILED' && <>
                  <span className="t-muted">{current.message}</span>
                  <button className="wl-monthly-retry" type="button" onClick={readCloseAgain}>마감 상태 다시 조회</button>
                </>}
              </FormRow>
              {canExecute && current?.status !== 'CLOSED' &&
                <FormRow label="이번 집계"><span role="status">{stageLabels[stage]}</span></FormRow>}
            </FormTable>
            {!canExecute && current?.status !== 'CLOSED' && <p className="t-muted">공개 데모에서는 월 집계를 실행할 수 없습니다.</p>}
            {(!review || stage === 'done') && <div className="wl-form-actions">
              <button className="t-btn wl-monthly-preview" type="submit" disabled={locked || !ready || scope === 'EMPLOYEE' && !employeeNo.trim()}>
                집계 대상 확인
              </button>
            </div>}
          </Form>
          <ErrorNotice message={error} />
        </section>
        {current && current.status !== 'FAILED' && Array.isArray(current.history) &&
          <MonthCloseHistory history={current.history} hasMoreHistory={current.hasMoreHistory} />}
        {review && stage !== 'done' && <section className="wl-monthly-panel wl-monthly-review" aria-labelledby={reviewId}>
          <h2 id={reviewId} tabIndex={-1} ref={panelHeading}>집계 대상 확인</h2>
          <dl className="wl-summary">
            <div><dt>대상</dt><dd>{review.target.scope === 'ALL' ? '전체 사원' : review.target.employeeNo}</dd></div>
            <div><dt>집계 시작일</dt><dd>{review.range.from}</dd></div>
            <div><dt>집계 종료일</dt><dd>{review.range.through}</dd></div>
            <div><dt>대상 사원</dt><dd>{review.range.employeeCount}명</dd></div>
          </dl>
          <div className="wl-form-actions">
            <button className="t-btn wl-monthly-execute" type="button" onClick={execute} disabled={!canExecute || stage === 'running' || stage === 'review' && !ready}>
              {stage === 'uncertain' ? '같은 요청 다시 보내기' : stage === 'running' ? '집계 중…' : '집계 실행'}
            </button>
          </div>
        </section>}
        {receipt && <section className="wl-monthly-panel wl-monthly-result" aria-labelledby={reviewId}>
          <h2 id={reviewId} tabIndex={-1} ref={panelHeading}>집계 결과</h2>
          <p role="status">사원 {receipt.employeeCount}명 집계를 완료했습니다.</p>
          <dl className="wl-summary">
            <div><dt>집계 시작일</dt><dd>{receipt.from}</dd></div>
            <div><dt>집계 종료일</dt><dd>{receipt.through}</dd></div>
            <div><dt>검토한 근무일</dt><dd>{receipt.checkedDayCount}건</dd></div>
            <div><dt>갱신한 근무일</dt><dd>{receipt.dayCount}건</dd></div>
          </dl>
        </section>}
      </div>
      {validMonth && <nav className="wl-monthly-links" aria-labelledby={linksId}>
        <h2 id={linksId}>집계 관련 화면</h2>
        <ul role="list">
          <li><a href={'/company/attendance?' + monthQuery}>회사 근무현황</a></li>
          <li><a href={'/company/attendance?' + new URLSearchParams({ view: 'month-end', month })}>월 마감 확인</a></li>
          <li><a href={'/admin/attendance?' + detailQuery + '#attendance-export'}>검토용 Excel</a></li>
          <li><a href={'/admin/attendance?' + detailQuery + '#selective-settlements'}>사원별 선택근무 정산</a></li>
        </ul>
      </nav>}
    </div>
  </div>;
}
