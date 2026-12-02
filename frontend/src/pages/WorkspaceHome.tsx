import { useEffect, useRef, useState } from 'react';
import { Modal } from '../components/Modal';
import { ErrorNotice, Form, fmtDateTime } from '../ui';
import type { PageProps } from '../types';
import type { DaySnapshot } from './WorkflowTypes';
import { HomeCheckoutFollowUps, type CheckoutFollowUpList } from './CheckoutFollowUps';
import { calendarLeaveSummary, combinedLeavePart, leavePartNames, requestKindName, type LeavePart } from './leavePart';
import { AttendanceTag } from './AttendancePeriodPage';
import { HomeBirthdayCalendar } from './HomeBirthdayCalendar';
import { requestStatus } from './requestStatus';
import './WorkspaceHome.css';

interface HomeRequest {
  request: { id: string; fromDate: string; toDate: string; status: string; effectStatus?: string | null };
  kindLabel: string;
}

interface HomeDay {
  snapshot: Pick<DaySnapshot, 'workDate'>;
  scheduleText: string;
  calendarText: string;
  requests: { effectiveLeave: boolean; leavePart?: LeavePart | null; companyLeaveName?: string | null }[];
  attendanceLabel?: string | null;
}

interface HomeToday extends HomeDay {
  inRecordedAt: string | null;
  outRecordedAt: string | null;
}

interface HomeTeam {
  entries: {
    employeeName: string;
    scheduleText: string;
    attendanceLabel?: string | null;
    requests: HomeDay['requests'];
  }[];
}

interface HomeBirthday {
  employeeName: string;
  date: string;
}

function dayNote(day: HomeDay) {
  const effective = day.requests.filter(request => request.effectiveLeave);
  if (effective.some(request => request.companyLeaveName)) {
    return '승인된 ' + effective.map(request => requestKindName('LEAVE_DAY', request.leavePart, request.companyLeaveName)).join(' / ');
  }
  const part = combinedLeavePart(effective.map(request => request.leavePart));
  return part ? `승인된 ${leavePartNames[part]}` : day.calendarText;
}

interface HomeView {
  employee: { employeeName: string };
  today: HomeToday;
  week: (HomeDay & { today: boolean })[];
  weeklyScheduledMinutes?: number | null;
  weeklyConfirmedWorkMillis?: number | null;
  weeklyUnconfirmedDays?: number;
  availableLeaveDays: number | null;
  pendingRequests: number;
  recentRequests: HomeRequest[];
}

const dateLabel = new Intl.DateTimeFormat('ko-KR', {
  month: 'long', day: 'numeric', weekday: 'long', timeZone: 'Asia/Seoul',
});
const weekdayLabel = new Intl.DateTimeFormat('ko-KR', { weekday: 'short', timeZone: 'Asia/Seoul' });
const monthDayLabel = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', timeZone: 'Asia/Seoul' });
const workDateFormat = new Intl.DateTimeFormat('sv-SE', {
  year: 'numeric', month: '2-digit', day: '2-digit', timeZone: 'Asia/Seoul',
});
const seoulDay = (date: string) => new Date(`${date}T00:00:00+09:00`);
function scheduledTime(total?: number | null) {
  if (total == null) return '확인 전';
  const hours = Math.floor(total / 60);
  const minutes = total % 60;
  if (!minutes) return `${hours}시간`;
  return hours ? `${hours}시간 ${minutes}분` : `${minutes}분`;
}

const weeklyLimit = 52 * 3_600_000;
const weeklyNearLimit = 48 * 3_600_000;

function workDuration(millis: number) {
  if (millis > 0 && millis < 1_000) return '1초 미만';
  const seconds = Math.floor(millis / 1_000);
  const units = [
    [Math.floor(seconds / 3_600), '시간'],
    [Math.floor(seconds / 60) % 60, '분'],
    [seconds % 60, '초'],
  ] as const;
  return units.filter(([value]) => value > 0).map(([value, unit]) => `${value}${unit}`).join(' ') || '0시간';
}

function WeeklyWorkMeter({ actual, unconfirmedDays = 0 }: { actual?: number | null; unconfirmedDays?: number }) {
  const ratio = actual == null ? 0 : Math.min(100, actual / weeklyLimit * 100);
  const tone = actual == null ? 'unknown' : actual > weeklyLimit ? 'over' : actual >= weeklyNearLimit ? 'near' : 'normal';
  let status: string | undefined;
  if (actual != null) {
    if (actual > weeklyLimit) status = '기준 초과';
    else if (actual === weeklyLimit) status = '기준 도달';
    else if (!unconfirmedDays) status = `기준까지 ${workDuration(weeklyLimit - actual)}`;
  }
  return <section className="t-work-home-week-meter" data-tone={tone} aria-labelledby="home-week-meter-heading">
    <div className="t-work-home-week-meter-ring">
      <svg viewBox="0 0 100 100" fill="none" aria-hidden="true" focusable="false">
        <circle className="t-work-home-week-meter-track" cx="50" cy="50" r="43" strokeWidth="8" />
        {ratio > 0 && <circle className="t-work-home-week-meter-arc" cx="50" cy="50" r="43" strokeWidth="8"
          pathLength="100" strokeDasharray={`${ratio} 100`} transform="rotate(-90 50 50)" strokeLinecap="round" />}
      </svg>
      {actual == null ? <span>확인 전</span> : <strong>{Math.floor(ratio)}%</strong>}
    </div>
    <div className="t-work-home-week-meter-info">
      <h3 id="home-week-meter-heading">주 52시간 체크</h3>
      <p className="t-work-home-week-meter-period">월~일 누적 확인 실근로</p>
      {actual == null ? <strong className="t-work-home-week-meter-value">확인된 실근로 없음</strong>
        : <p><strong className="t-work-home-week-meter-value">{workDuration(actual)}</strong><span className="t-work-home-week-meter-limit"> / 52시간</span></p>}
      {(status || unconfirmedDays > 0) && <div className="t-work-home-week-meter-notes">
        {status && <span>{status}</span>}
        {unconfirmedDays > 0 && <span>확인 전 {unconfirmedDays}일</span>}
      </div>}
    </div>
  </section>;
}

const clockErrorText = (status: number, message?: string) => status === 403 ? message || '출퇴근을 기록할 수 없습니다. 근무 장소를 확인해 주세요.'
  : status === 409 ? '오늘 이미 기록했습니다.' : '기록하지 못했습니다. 잠시 후 다시 시도해 주세요.';

const refreshRetryMs = 30_000;
const teamRefreshMs = 30 * 60_000;

export function useWorkspaceHomeRefresh(data: PageProps['data'] | undefined, refresh: () => boolean) {
  const workDate = (data?.workspaceHome as HomeView | undefined)?.today.snapshot.workDate;
  const team = data?.homeTeamAttendance;
  const lastRefresh = useRef(-Infinity);
  const teamRefresh = useRef({ snapshot: undefined as unknown, dueAt: Infinity });

  useEffect(() => {
    if (!workDate) return;
    if (team !== teamRefresh.current.snapshot) {
      teamRefresh.current = { snapshot: team, dueAt: team == null ? Infinity : Date.now() + teamRefreshMs };
    }
    let timer: number;
    const checkDate = () => {
      window.clearTimeout(timer);
      if (document.visibilityState === 'hidden') return;

      const now = Date.now();
      const currentDate = workDateFormat.format(now);
      if (currentDate > workDate) {
        // 응답이 여전히 지난 날짜이거나 조회가 실패한 경우에도 연속 요청을 피한다.
        const checkedAt = performance.now();
        const retryIn = lastRefresh.current + refreshRetryMs - checkedAt;
        if (retryIn > 0) {
          timer = window.setTimeout(checkDate, retryIn);
          return;
        }
        timer = window.setTimeout(checkDate, refreshRetryMs);
        if (refresh()) lastRefresh.current = checkedAt;
        return;
      }

      lastRefresh.current = -Infinity;
      if (now >= teamRefresh.current.dueAt) {
        teamRefresh.current.dueAt = now + (refresh() ? teamRefreshMs : refreshRetryMs);
      }
      const nextMidnight = seoulDay(currentDate);
      nextMidnight.setUTCDate(nextMidnight.getUTCDate() + 1);
      timer = window.setTimeout(checkDate, Math.min(nextMidnight.getTime(), teamRefresh.current.dueAt) - now);
    };

    checkDate();
    document.addEventListener('visibilitychange', checkDate);
    window.addEventListener('focus', checkDate);
    window.addEventListener('popstate', checkDate);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener('visibilitychange', checkDate);
      window.removeEventListener('focus', checkDate);
      window.removeEventListener('popstate', checkDate);
    };
  }, [workDate, refresh, team]);
}

interface ClockCommands { IN?: string; OUT?: string; error?: number; errorMessage?: string }

const iconPaths = {
  calendar: 'M4 6h16v14H4z M8 4v4m8-4v4M4 11h16',
  leave: 'M3 16h18M5 16a7 7 0 1 1 14 0M8 20h8',
  request: 'M6 3h9l3 3v15H6zM14 3v4h4M9 11h6m-6 4h6',
  arrow: 'M4 12h15m-6-6 6 6-6 6',
  plus: 'M12 5v14M5 12h14',
  settings: 'M10 3h4l.6 2.7 1.5.9 2.6-.8 2 3.4-2 1.9v1.8l2 1.9-2 3.4-2.6-.8-1.5.9L14 21h-4l-.6-2.7-1.5-.9-2.6.8-2-3.4 2-1.9v-1.8l-2-1.9 2-3.4 2.6.8 1.5-.9L10 3Z M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z',
  clock: 'M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM12 7v5l3 2',
  team: 'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2m20 0v-2a4 4 0 0 0-3-4m-3-12a4 4 0 0 1 0 8M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0z',
  cake: 'M3 21h18M5 21v-7a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v7M5 16c1.75 0 1.75 1 3.5 1s1.75-1 3.5-1 1.75 1 3.5 1 1.75-1 3.5-1M12 12V9m0-2c-1.7 0-1.7-1.6 0-3.5 1.7 1.9 1.7 3.5 0 3.5Z',
};

function Icon({ name }: { name: keyof typeof iconPaths }) {
  return <svg aria-hidden="true" focusable="false" viewBox="0 0 24 24" fill="none" stroke="currentColor"
    strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round"><path d={iconPaths[name]} /></svg>;
}

const teamStatuses = {
  working: '근무 중',
  completed: '퇴근 완료',
  leave: '휴가',
  other: '기타',
} as const;

function TeamAttendance({ entries }: HomeTeam) {
  if (!entries.length) return <p className="t-work-home-empty">오늘 표시할 조직 근태가 없습니다.</p>;
  const counts = { working: 0, completed: 0, leave: 0, other: 0 };
  const rows = entries.map(entry => {
    const leave = calendarLeaveSummary(entry.requests.filter(request => request.effectiveLeave));
    if (entry.attendanceLabel === teamStatuses.working) counts.working++;
    else if (entry.attendanceLabel === teamStatuses.completed) counts.completed++;
    else if (leave) counts.leave++;
    else counts.other++;
    return { ...entry, leave };
  });
  const summary = (Object.keys(teamStatuses) as (keyof typeof teamStatuses)[]).filter(status => counts[status] > 0);

  return <>
    <div className="t-work-home-team-summary">
      <div className="t-work-home-team-bar" aria-hidden="true">
        {summary.map(status => <span key={status} data-status={status} style={{ flexGrow: counts[status] }} />)}
      </div>
      <ul className="t-work-home-team-legend" role="list" aria-label="당일 근태 현황 요약">
        {summary.map(status => <li key={status} data-status={status}>
          <span aria-hidden="true" />{teamStatuses[status]} {counts[status]}명
        </li>)}
      </ul>
    </div>
    <ul className="t-work-home-team" role="list" tabIndex={rows.length > 5 ? 0 : undefined} aria-label="오늘의 조직 근태">
      {rows.map(({ employeeName, scheduleText, attendanceLabel, leave }, index) => <li key={`${employeeName}-${index}`}>
        <span><strong>{employeeName}</strong><small>{scheduleText}</small></span>
        <span className="t-work-home-team-badges">
          {leave && <span className="t-work-home-badge" data-tone="green">{leave}</span>}
          {attendanceLabel === teamStatuses.working || attendanceLabel === teamStatuses.completed
            ? <span className="t-work-home-badge" data-tone={attendanceLabel === teamStatuses.working ? 'recorded' : 'green'}>{attendanceLabel}</span>
            : attendanceLabel && <AttendanceTag label={attendanceLabel} />}
        </span>
      </li>)}
    </ul>
  </>;
}

const widgetIds = ['schedule', 'leave', 'pending', 'attendance', 'team', 'requests', 'week', 'anniversaries'] as const;
type WidgetId = typeof widgetIds[number];

const widgets: Record<WidgetId, { title: string; icon: keyof typeof iconPaths; detail: string }> = {
  schedule: { title: '오늘 예정 근무', icon: 'calendar', detail: '오늘 일정과 근무일 여부' },
  leave: { title: '사용 가능 연차', icon: 'leave', detail: '현재 원장의 연차 잔여일' },
  pending: { title: '검토 중인 내 신청', icon: 'request', detail: '처리를 기다리는 신청 건수' },
  attendance: { title: '내 근무 현황', icon: 'clock', detail: '오늘 출퇴근과 이번 주 소정근로시간' },
  team: { title: '내 조직 근태현황', icon: 'team', detail: '오늘 조직의 근무 일정과 승인된 휴가' },
  anniversaries: { title: '이번 달 생일', icon: 'cake', detail: '이번 달 생일인 직원의 이름과 날짜' },
  requests: { title: '최근 내 신청', icon: 'request', detail: '최근 신청 내역과 결재 상태' },
  week: { title: '이번 주 일정', icon: 'calendar', detail: '요일별 근무와 휴가 일정' },
};

function readWidgets(storageKey: string | undefined): readonly WidgetId[] {
  if (!storageKey) return widgetIds;
  try {
    const saved = localStorage.getItem(storageKey);
    if (saved === null) return widgetIds;
    const ids: unknown = JSON.parse(saved);
    if (Array.isArray(ids)) {
      const known = widgetIds.filter(id => ids.includes(id));
      if (known.length || ids.length === 0) return known;
    }
  } catch {
    // 저장소 접근이 제한되거나 값이 깨진 경우에는 기본 구성을 보여 준다.
  }
  return widgetIds;
}

export function WorkspaceHome({ data, busy }: Pick<PageProps, 'data' | 'busy'>) {
  const home = data.workspaceHome as HomeView | undefined;
  if (!home) return <section className="t-work-home"><h1>홈</h1><p>업무 현황을 확인하려면 화면을 새로 고쳐 주세요.</p></section>;
  const scope = typeof data.homeWidgetScope === 'string' ? data.homeWidgetScope : '';
  const storageKey = scope ? `worklog-home-widgets:${scope}` : undefined;
  const clock: ClockCommands = {
    IN: typeof data.clockInCommand === 'string' ? data.clockInCommand : undefined,
    OUT: typeof data.clockOutCommand === 'string' ? data.clockOutCommand : undefined,
    error: typeof data.clockError === 'number' ? data.clockError : undefined,
    errorMessage: typeof data.clockErrorMessage === 'string' ? data.clockErrorMessage : undefined,
  };
  return <HomeDashboard key={storageKey} home={home} clock={clock} storageKey={storageKey} busy={busy}
    team={data.homeTeamAttendance as HomeTeam | undefined}
    birthdays={data.homeAnniversaries as HomeBirthday[] | undefined}
    followUps={data.checkoutFollowUps as CheckoutFollowUpList | undefined} />;
}

function HomeDashboard({ home, clock, storageKey, busy, followUps, team, birthdays = [] }: {
  home: HomeView; clock: ClockCommands; storageKey?: string; busy?: boolean; followUps?: CheckoutFollowUpList;
  team?: HomeTeam; birthdays?: HomeBirthday[];
}) {
  const [visible, setVisible] = useState(() => readWidgets(storageKey));
  const [draft, setDraft] = useState<readonly WidgetId[] | null>(null);
  const [localOnly, setLocalOnly] = useState(false);

  function closeEditor() {
    setDraft(null);
  }

  function saveWidgets() {
    if (!draft) return;
    let persisted = false;
    if (storageKey) {
      try {
        localStorage.setItem(storageKey, JSON.stringify(draft));
        persisted = true;
      } catch {
        // 저장할 수 없는 환경에서도 화면의 선택은 반영한다.
      }
    }
    setLocalOnly(!persisted);
    setVisible(draft);
    closeEditor();
  }

  const { today, week, availableLeaveDays, pendingRequests, recentRequests } = home;
  const date = today.snapshot.workDate;
  const metrics = [
    { id: 'schedule', value: today.scheduleText, note: dayNote(today) },
    { id: 'leave', value: availableLeaveDays == null ? '미등록' : `${availableLeaveDays}일`, note: '결재 대기 중인 연차는 차감 전' },
    { id: 'pending', value: `${pendingRequests}건`, note: '본인이 대상인 신청 기준' },
  ] as const;
  const displayedMetrics = metrics.filter(({ id }) => visible.includes(id));
  const availableWidgets = widgetIds.filter(id => id !== 'team' || team != null);
  const activeWidgets = availableWidgets.filter(id => visible.includes(id));
  const showAttendance = visible.includes('attendance');
  const showTeam = team != null && visible.includes('team');
  const showRequests = visible.includes('requests');
  const showBirthdays = visible.includes('anniversaries');
  const shortcuts = <div className="t-work-home-actions">
    <a href="/me/attendance"><Icon name="clock" />출퇴근 기록</a>
    <a href="/me/requests/apply"><Icon name="plus" />근태 신청</a>
  </div>;

  return <div className="t-work-home">
    <div className="t-work-home-desk">
      <header className="t-work-home-welcome">
        <div className="t-work-home-intro">
          <p className="t-work-home-date"><Icon name="calendar" /><time dateTime={date}>{dateLabel.format(seoulDay(date))}</time></p>
          <h1>{home.employee.employeeName}님, 안녕하세요</h1>
        </div>
        <div className="t-work-home-controls">
          {!showAttendance && shortcuts}
          <button type="button" className="t-btn t-work-home-settings-trigger" aria-label="위젯 설정" aria-haspopup="dialog" title="위젯 설정" disabled={busy}
            onClick={event => { event.currentTarget.focus({ preventScroll: true }); setDraft(activeWidgets); }}>
            <Icon name="settings" />
          </button>
        </div>
      </header>
      <HomeCheckoutFollowUps model={followUps} />
      {localOnly && <p className="t-work-home-local-note" role="status">이 화면에만 구성이 적용됩니다.</p>}
      {draft && <Modal title="위젯 설정" size="m" className="t-work-home-settings" onClose={closeEditor} footer={<>
        <button type="button" className="t-btn" onClick={closeEditor}>취소</button>
        <button type="button" className="t-btn primary" onClick={saveWidgets}>구성 저장</button>
      </>}>
        <fieldset className="t-work-home-widget-picker">
          <legend>표시할 위젯</legend>
          <div className="t-work-home-widget-options">
            {availableWidgets.map(id => <label key={id}>
              <span className="t-work-home-widget-icon" data-widget={id}><Icon name={widgets[id].icon} /></span>
              <span><strong>{widgets[id].title}</strong><small>{widgets[id].detail}</small></span>
              <input type="checkbox" checked={draft.includes(id)} onChange={event => {
                const checked = event.target.checked;
                setDraft(availableWidgets.filter(item => item === id ? checked : draft.includes(item)));
              }} />
            </label>)}
          </div>
        </fieldset>
      </Modal>}
      {activeWidgets.length === 0 && <section className="t-work-home-panel t-work-home-no-widgets" aria-label="빈 위젯 영역">
        <p><strong>표시 중인 위젯이 없습니다.</strong></p>
        <p>톱니바퀴를 눌러 홈에 표시할 항목을 골라보세요.</p>
      </section>}

      {displayedMetrics.length > 0 && <dl className="t-work-home-metrics" aria-label="내 근태 요약">
        {displayedMetrics.map(({ id, value, note }) => <div key={id} className="t-work-home-metric" data-widget={id}>
          <dt><span className="t-work-home-widget-icon"><Icon name={widgets[id].icon} /></span>{widgets[id].title}</dt>
          <dd><strong>{value}</strong><small>{note}</small></dd>
        </div>)}
      </dl>}

      {(showAttendance || showTeam) && <div className="t-work-home-columns">
        {showAttendance && <section className="t-work-home-panel" data-widget="attendance" aria-labelledby="home-work-heading">
          <div className="t-work-home-panel-heading"><h2 id="home-work-heading"><span className="t-work-home-panel-icon"><Icon name="clock" /></span>내 근무 현황</h2>
            <time className="t-work-home-panel-date" dateTime={date}>{monthDayLabel.format(seoulDay(date))}</time></div>
          <dl className="t-work-home-work-summary">
            <div><dt>오늘 근무 일정</dt><dd>{today.scheduleText}</dd></div>
            <div><dt>이번 주 소정근로시간</dt><dd>{scheduledTime(home.weeklyScheduledMinutes)}</dd></div>
          </dl>
          {clock.error != null && <ErrorNotice message={clockErrorText(clock.error, clock.errorMessage)} />}
          <div className="t-work-home-clock">
            {(['IN', 'OUT'] as const).map(kind => {
              const name = kind === 'IN' ? '출근' : '퇴근', recordedAt = kind === 'IN' ? today.inRecordedAt : today.outRecordedAt;
              return <Form key={kind} action="/me/attendance/events">
                <input type="hidden" name="eventKind" value={kind} />
                <input type="hidden" name="commandId" value={clock[kind] ?? ''} />
                <input type="hidden" name="returnTo" value="home" />
                <button type="submit" className={`t-btn${kind === 'IN' ? ' primary' : ''}`} disabled={!!recordedAt || !clock[kind]}>
                  {recordedAt ? `${name} ${fmtDateTime(recordedAt).slice(11)}` : name}</button>
              </Form>;
            })}
          </div>
          {shortcuts}
          <WeeklyWorkMeter actual={home.weeklyConfirmedWorkMillis} unconfirmedDays={home.weeklyUnconfirmedDays} />
        </section>}

        {showTeam && <section className="t-work-home-panel" data-widget="team" aria-labelledby="home-team-heading">
          <div className="t-work-home-panel-heading"><h2 id="home-team-heading"><span className="t-work-home-panel-icon"><Icon name="team" /></span>내 조직 근태현황</h2>
            <time className="t-work-home-panel-date" dateTime={date}>{monthDayLabel.format(seoulDay(date))}</time></div>
          <TeamAttendance entries={team.entries} />
        </section>}
      </div>}

      {(showRequests || showBirthdays) && <div className="t-work-home-columns">
        {showRequests && <section className="t-work-home-panel" data-widget="requests" aria-labelledby="home-requests-heading">
          <div className="t-work-home-panel-heading"><h2 id="home-requests-heading"><span className="t-work-home-panel-icon"><Icon name="request" /></span>최근 내 신청</h2><a href="/me/requests">전체 보기 <Icon name="arrow" /></a></div>
          {recentRequests.length > 0 ? <ul className="t-work-home-recent" role="list">
            {recentRequests.map(({ request, kindLabel }) => {
              const { label, tone } = requestStatus(request);
              return <li key={request.id}>
                <a href={`/requests/${request.id}`}>
                  <span className="t-work-home-request-icon"><Icon name="request" /></span>
                  <span><strong>{kindLabel}</strong><small>{request.fromDate === request.toDate ? request.fromDate : `${request.fromDate} ~ ${request.toDate}`}</small></span>
                  <span className="t-work-home-badge" data-tone={tone}>{label}</span>
                </a>
              </li>;
            })}
          </ul> : <p className="t-work-home-empty">아직 본인 대상 신청이 없습니다.</p>}
        </section>}
        {showBirthdays && <section className="t-work-home-panel" data-widget="anniversaries" aria-labelledby="home-birthdays-heading">
          <div className="t-work-home-panel-heading">
            <h2 id="home-birthdays-heading"><span className="t-work-home-panel-icon"><Icon name="cake" /></span>{Number(date.slice(5, 7))}월 생일</h2>
            {birthdays.length > 0 && <span className="t-work-home-panel-date">{birthdays.length}명</span>}
          </div>
          <HomeBirthdayCalendar date={date} birthdays={birthdays} icon={<Icon name="cake" />} />
        </section>}
      </div>}

      {visible.includes('week') && <section className="t-work-home-panel" aria-labelledby="home-week-heading">
        <div className="t-work-home-panel-heading"><h2 id="home-week-heading"><span className="t-work-home-panel-icon"><Icon name="calendar" /></span>이번 주 일정</h2><a href="/me/schedule">전체 일정 <Icon name="arrow" /></a></div>
        <div className="t-work-home-week">
          {week.map(day => {
            const workDate = day.snapshot.workDate;
            return <a key={workDate} href={`/me/schedule?month=${workDate.slice(0, 7)}&date=${workDate}`} aria-current={day.today ? 'date' : undefined}>
              <span className="t-work-home-week-date">{weekdayLabel.format(seoulDay(workDate))}<time dateTime={workDate}>{workDate.slice(5).replace('-', '.')}</time>{day.today && <span>오늘</span>}</span>
              <span className="t-work-home-week-shift"><strong>{day.scheduleText}</strong>
                <small>{dayNote(day)}</small>{day.attendanceLabel && <AttendanceTag label={day.attendanceLabel} />}</span>
            </a>;
          })}
        </div>
      </section>}
    </div>
  </div>;
}
