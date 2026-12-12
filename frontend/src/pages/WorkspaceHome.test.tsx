// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { WorkspaceHome } from './WorkspaceHome';

const day = {
  snapshot: { workDate: '2026-11-06' },
  today: true,
  scheduleText: '09:30 ~ 15:30',
  calendarText: '확인된 근로일',
  confirmationText: '근로·휴게 자동 확인 전',
  inRecordedAt: '2026-11-06T00:28:14Z',
  outRecordedAt: null,
  timeline: [
    { time: '08:56:00', title: '현재 반영 출근', kind: 'recorded' },
    { time: '09:00:00', title: '예정 근무 시작', kind: 'planned' },
  ],
  requests: [],
};
const home = {
  employee: { employeeName: '김하늘', companyName: '가상 회사' },
  today: day,
  week: [day],
  weeklyScheduledMinutes: 2310,
  availableLeaveDays: 0,
  pendingRequests: 1,
  recentRequests: [{
    request: { id: 'request-1', fromDate: '2026-11-09', toDate: '2026-11-09', status: 'PENDING', effectStatus: 'NONE' },
    kindLabel: '종일 연차',
  }],
};

beforeEach(() => {
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', {
    configurable: true, value(this: HTMLDialogElement) { this.open = true; },
  });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', {
    configurable: true, value(this: HTMLDialogElement) { this.open = false; },
  });
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  localStorage.clear();
});

const homePage = (homeWidgetScope?: string) => <WorkspaceHome data={{ workspaceHome: home, homeWidgetScope }} />;
const widgetSettings = () => screen.getByRole('button', { name: '위젯 설정' });
function editWidgets() {
  fireEvent.click(widgetSettings());
  return within(screen.getByRole('dialog', { name: '위젯 설정' }));
}

describe('업무 홈', () => {
  it('이번 주 일정에 날짜별 근태를 표시한다', () => {
    const late = { ...day, snapshot: { workDate: '2026-11-05' }, today: false, attendanceLabel: '지각 7분' };
    const absent = { ...day, snapshot: { workDate: '2026-11-04' }, today: false, attendanceLabel: '결근' };
    render(<WorkspaceHome data={{ workspaceHome: { ...home, week: [absent, late, { ...day, attendanceLabel: null }] } }} />);
    const week = within(screen.getByRole('region', { name: '이번 주 일정' }));
    expect(week.getByText('지각 7분').className).toContain('amber');
    expect(week.getByText('결근').className).toContain('red');
  });
  it('오늘과 이번 주의 승인된 오후 반차를 구분하고 출근 기록을 허용한다', () => {
    const partial = { ...day, inRecordedAt: null, requests: [{ effectiveLeave: true, leavePart: 'PM' }] };
    render(<WorkspaceHome data={{ workspaceHome: { ...home, today: partial, week: [partial] }, clockInCommand: 'in-cmd' }} />);
    expect(screen.getAllByText(/오후 반차/)).toHaveLength(2);
    expect((screen.getByRole('button', { name: '출근' }) as HTMLButtonElement).disabled).toBe(false);
  });
  it('서버가 제공한 오늘 일정, 출퇴근 및 내 신청 상태를 연결한다', () => {
    render(<WorkspaceHome data={{ workspaceHome: home }} />);

    expect(screen.getByRole('heading', { level: 1, name: '김하늘님, 안녕하세요' })).toBeTruthy();
    expect(screen.getByText('결재 대기 중인 연차는 차감 전')).toBeTruthy();
    expect(screen.getByRole('link', { name: '근태 신청' }).getAttribute('href')).toBe('/me/requests/apply');
    expect(screen.getByRole('link', { name: '출퇴근 기록' }).getAttribute('href')).toBe('/me/attendance');
    expect(screen.getByText('0일')).toBeTruthy();
    expect(screen.getByText('1건')).toBeTruthy();
    expect(screen.queryByText('근로·휴게 자동 확인 전')).toBeNull();
    expect(screen.queryByRole('heading', { name: '내 위젯' })).toBeNull();
    const today = screen.getByRole('region', { name: '내 근무 현황' });
    expect(within(today).getByRole('link', { name: '출퇴근 기록' })).toBeTruthy();
    expect(within(today).getByRole('link', { name: '근태 신청' })).toBeTruthy();
    expect(within(today).getByText('이번 주 소정근로시간')).toBeTruthy();
    expect(within(today).getByText('38시간 30분')).toBeTruthy();
    expect(within(today).queryByRole('list')).toBeNull();
    expect(within(today).queryByText('예정 근무 시작')).toBeNull();
    expect(screen.getByRole('link', { name: /종일 연차.*결재처리중/ }).getAttribute('href')).toBe('/requests/request-1');
    const week = screen.getByRole('region', { name: '이번 주 일정' });
    expect(within(week).getByRole('link', { current: 'date' }).getAttribute('href'))
      .toBe('/me/schedule?month=2026-11&date=2026-11-06');
  });

  it('당일 조직 근태 요약은 직원마다 하나의 상태를 세고 승인 휴가를 함께 표시한다', () => {
    render(<WorkspaceHome data={{
      workspaceHome: home,
      homeTeamAttendance: { entries: [
        { employeeName: '가상 동료', scheduleText: '10:00 ~ 19:00', attendanceLabel: '근무 중', requests: [{ effectiveLeave: true, leavePart: 'AM' }] },
        { employeeName: '가상 팀원', scheduleText: '09:00 ~ 18:00', requests: [{ effectiveLeave: true, leavePart: 'FULL' }] },
        { employeeName: '퇴근한 팀원', scheduleText: '09:00 ~ 18:00', attendanceLabel: '퇴근 완료', requests: [] },
        { employeeName: '기타 팀원', scheduleText: '휴일', requests: [{ effectiveLeave: false, leavePart: 'FULL' }] },
        { employeeName: '미기록 팀원', scheduleText: '09:00 ~ 18:00', requests: [] },
      ] },
    }} />);
    const team = within(screen.getByRole('region', { name: '내 조직 근태현황' }));
    const roster = within(team.getByRole('list', { name: '오늘의 조직 근태' }));
    expect(roster.getByText('가상 동료')).toBeTruthy();
    expect(roster.getByText('10:00 ~ 19:00')).toBeTruthy();
    expect(roster.getByText('오전 반차')).toBeTruthy();
    expect(roster.getByText('연차')).toBeTruthy();
    expect(roster.getByText('근무 중')).toBeTruthy();
    const summary = within(team.getByRole('list', { name: '당일 근태 현황 요약' }));
    expect(summary.getAllByRole('listitem').map(item => item.textContent))
      .toEqual(['근무 중 1명', '퇴근 완료 1명', '휴가 1명', '기타 2명']);
  });

  it('홈 신청 카드에도 신청·결재 공통 상태를 표시한다', () => {
    const statuses = ['PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN'];
    const recentRequests = statuses.map((status, index) => ({
      ...home.recentRequests[0],
      request: { ...home.recentRequests[0].request, id: `request-${index}`, status },
    }));
    render(<WorkspaceHome data={{ workspaceHome: { ...home, recentRequests } }} />);
    const recent = within(screen.getByRole('region', { name: '최근 내 신청' }));
    for (const label of ['결재처리중', '완료', '반려', '철회']) expect(recent.getByText(label)).toBeTruthy();
  });

  it('생일 위젯에 달력과 오늘 선택일의 생일자 이름을 표시한다', () => {
    render(<WorkspaceHome data={{
      workspaceHome: home,
      homeAnniversaries: [
        { employeeName: '김하늘', date: '11-06' },
        { employeeName: '가상 동료', date: '11-15' },
      ],
    }} />);
    const dates = within(screen.getByRole('region', { name: '11월 생일' }));
    expect(dates.getByRole('table')).toBeTruthy();
    expect(dates.getByText('김하늘')).toBeTruthy();
    expect(dates.queryByText('가상 동료')).toBeNull();
    fireEvent.click(dates.getByRole('button', { name: '11월 15일, 생일 1명' }));
    expect(dates.getByText('가상 동료')).toBeTruthy();
    expect(dates.queryByText('김하늘')).toBeNull();
  });

  it('이번 달 생일과 당일 조직 근태가 비어 있으면 안내를 표시한다', () => {
    render(<WorkspaceHome data={{ workspaceHome: home, homeTeamAttendance: { entries: [] } }} />);
    expect(screen.getByText('이번 달에 등록된 생일이 없습니다.')).toBeTruthy();
    expect(screen.getByText('오늘 표시할 조직 근태가 없습니다.')).toBeTruthy();
    expect(screen.queryByRole('list', { name: '당일 근태 현황 요약' })).toBeNull();
  });

  it('주 52시간 체크는 소정근로 대신 주간 확인 실근로와 확인 전 일수를 보여 준다', () => {
    render(<WorkspaceHome data={{ workspaceHome: {
      ...home, weeklyConfirmedWorkMillis: (20 * 60 + 45) * 60_000, weeklyUnconfirmedDays: 1,
    } }} />);
    const meter = within(screen.getByRole('region', { name: '주 52시간 체크' }));
    expect(meter.getByText('20시간 45분')).toBeTruthy();
    expect(meter.getByText('39%')).toBeTruthy();
    expect(meter.getByText('확인 전 1일')).toBeTruthy();
    expect(meter.queryByText(/기준까지/)).toBeNull();
  });

  it('주 52시간 체크는 정확한 기준 도달과 초과, 실근로 미확인을 구분한다', () => {
    const limit = 52 * 3_600_000;
    const withWork = (weeklyConfirmedWorkMillis: number | null) => <WorkspaceHome data={{ workspaceHome: {
      ...home, weeklyConfirmedWorkMillis, weeklyUnconfirmedDays: 0,
    } }} />;
    const view = render(withWork(null));
    const meter = () => within(screen.getByRole('region', { name: '주 52시간 체크' }));
    expect(meter().getByText('확인된 실근로 없음')).toBeTruthy();
    expect(meter().queryByText('0시간')).toBeNull();
    view.rerender(withWork(0));
    expect(meter().getByText('0시간')).toBeTruthy();
    view.rerender(withWork(limit));
    expect(meter().getByText('기준 도달')).toBeTruthy();
    view.rerender(withWork(limit + 1_000));
    expect(meter().getByText('기준 초과')).toBeTruthy();
    expect(meter().getByText('52시간 1초')).toBeTruthy();
  });

  it('기존에 저장한 구성을 유지하고 위젯 설정에서 조직 근태를 추가할 수 있다', () => {
    localStorage.setItem('worklog-home-widgets:scope-1', JSON.stringify(['attendance']));
    render(<WorkspaceHome data={{ workspaceHome: home, homeWidgetScope: 'scope-1', homeTeamAttendance: { entries: [] } }} />);
    expect(screen.queryByRole('region', { name: '내 조직 근태현황' })).toBeNull();
    const settings = editWidgets();
    fireEvent.click(settings.getByRole('checkbox', { name: /내 조직 근태현황/ }));
    fireEvent.click(settings.getByRole('button', { name: '구성 저장' }));
    expect(screen.getByRole('region', { name: '내 조직 근태현황' })).toBeTruthy();
    expect(screen.queryByRole('region', { name: '이번 주 일정' })).toBeNull();
  });

  it('조직 응답이 없을 때 위젯을 제외하고 소정시간 0과 확인 전을 구분한다', () => {
    const view = render(<WorkspaceHome data={{ workspaceHome: { ...home, weeklyScheduledMinutes: null } }} />);
    expect(screen.queryByRole('region', { name: '내 조직 근태현황' })).toBeNull();
    expect(within(screen.getByRole('region', { name: '내 근무 현황' })).getByText('확인 전', { selector: 'dd' })).toBeTruthy();
    view.rerender(<WorkspaceHome data={{ workspaceHome: { ...home, weeklyScheduledMinutes: 0 } }} />);
    expect(within(screen.getByRole('region', { name: '내 근무 현황' })).getByText('0시간')).toBeTruthy();
  });

  it('미등록 연차와 미기록 상태를 실제 값 0과 구분한다', () => {
    render(<WorkspaceHome data={{ workspaceHome: {
      ...home, today: { ...day, inRecordedAt: null }, availableLeaveDays: null, recentRequests: [],
    } }} />);

    expect(screen.getByText('미등록')).toBeTruthy();
    expect(screen.queryByText('0일')).toBeNull();
    expect(screen.queryByText('표시할 일정이나 출퇴근 기록이 없습니다.')).toBeNull();
    expect(screen.getByText('아직 본인 대상 신청이 없습니다.')).toBeTruthy();
  });

  it('오늘 근무 위젯에서 일정과 출근·퇴근 버튼을 보이고 홈으로 돌아오게 보낸다', () => {
    render(<WorkspaceHome data={{
      workspaceHome: { ...home, today: { ...day, inRecordedAt: null } }, clockInCommand: 'in-cmd', clockOutCommand: 'out-cmd',
    }} />);
    const today = within(screen.getByRole('region', { name: '내 근무 현황' }));
    expect(today.getByText('09:30 ~ 15:30')).toBeTruthy();
    expect(today.queryByText('현재 반영 출근', { selector: 'dt' })).toBeNull();
    const forms = Array.from(document.querySelectorAll<HTMLFormElement>('form[action="/me/attendance/events"]'));
    expect(forms.map(form => [...new FormData(form).entries()])).toEqual([
      [['eventKind', 'IN'], ['commandId', 'in-cmd'], ['returnTo', 'home']],
      [['eventKind', 'OUT'], ['commandId', 'out-cmd'], ['returnTo', 'home']],
    ]);
    expect(forms.every(form => form.method === 'post')).toBe(true);
    expect((today.getByRole('button', { name: '출근' }) as HTMLButtonElement).disabled).toBe(false);
    expect((today.getByRole('button', { name: '퇴근' }) as HTMLButtonElement).disabled).toBe(false);
  });

  it('이미 기록한 구분은 버튼을 막고 원래 기록 시각을 초까지 보인다', () => {
    render(<WorkspaceHome data={{ workspaceHome: home, clockOutCommand: 'out-cmd' }} />);
    const today = within(screen.getByRole('region', { name: '내 근무 현황' }));
    expect((today.getByRole('button', { name: '출근 09:28:14' }) as HTMLButtonElement).disabled).toBe(true);
    expect((today.getByRole('button', { name: '퇴근' }) as HTMLButtonElement).disabled).toBe(false);
  });

  it.each([
    [403, '출퇴근을 기록할 수 없습니다. 근무 장소를 확인해 주세요.'],
    [409, '오늘 이미 기록했습니다.'],
    [500, '기록하지 못했습니다. 잠시 후 다시 시도해 주세요.'],
  ])('기록 실패 %s는 위젯 안에 정해진 문구로 알린다', (clockError, message) => {
    render(<WorkspaceHome data={{ workspaceHome: home, clockOutCommand: 'out-cmd', clockError }} />);
    expect(within(screen.getByRole('region', { name: '내 근무 현황' })).getByRole('alert').textContent).toBe(message);
  });

  it('기록 거절 403은 서버가 보낸 이유를 그대로 보인다', () => {
    render(<WorkspaceHome data={{ workspaceHome: home, clockOutCommand: 'out-cmd', clockError: 403,
      clockErrorMessage: '사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.' }} />);
    expect(within(screen.getByRole('region', { name: '내 근무 현황' })).getByRole('alert').textContent)
      .toBe('사무실 밖에서는 승인된 사외 근무일에만 출퇴근할 수 있습니다.');
  });

  it('기록 실패가 없으면 안내 문구를 보이지 않는다', () => {
    render(<WorkspaceHome data={{ workspaceHome: home, clockOutCommand: 'out-cmd' }} />);
    expect(screen.queryByText(/기록할 수 있습니다|이미 기록했습니다|기록하지 못했습니다/)).toBeNull();
  });

  it('저장한 위젯만 표시하고 다시 열었을 때도 계정별로 구성을 복원한다', () => {
    const view = render(homePage('scope-1'));
    expect(widgetSettings().textContent).toBe('위젯 설정');
    expect(widgetSettings().getAttribute('aria-haspopup')).toBe('dialog');
    expect(screen.queryByRole('checkbox')).toBeNull();
    const settings = editWidgets();
    expect(document.activeElement).toBe(settings.getByRole('heading', { name: '위젯 설정' }));
    const picker = settings.getByRole('group', { name: '표시할 위젯' });
    expect(within(picker).getAllByRole('checkbox')).toHaveLength(7);
    fireEvent.click(within(picker).getByRole('checkbox', { name: /사용 가능 연차/ }));
    expect(screen.getByText('0일')).toBeTruthy();
    fireEvent.click(settings.getByRole('button', { name: '구성 저장' }));

    expect(screen.queryByText('0일')).toBeNull();
    expect(screen.getByRole('link', { name: '근태 신청' })).toBeTruthy();
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(widgetSettings());
    expect(JSON.parse(localStorage.getItem('worklog-home-widgets:scope-1')!)).toEqual([
      'schedule', 'pending', 'attendance', 'requests', 'week', 'anniversaries',
    ]);
    view.rerender(homePage('scope-2'));
    expect(screen.getByText('0일')).toBeTruthy();
    view.rerender(homePage('scope-1'));
    expect(screen.queryByText('0일')).toBeNull();

    editWidgets();
    fireEvent.click(screen.getByRole('checkbox', { name: /사용 가능 연차/ }));
    fireEvent.click(screen.getByRole('button', { name: '취소' }));
    expect(screen.queryByText('0일')).toBeNull();
    editWidgets();
    fireEvent.click(screen.getByRole('checkbox', { name: /사용 가능 연차/ }));
    fireEvent.click(screen.getByRole('button', { name: '구성 저장' }));
    expect(screen.getByText('0일')).toBeTruthy();
  });

  it.each(['취소', '닫기', 'Escape'])('%s로 설정을 닫으면 수정 전 선택과 열기 버튼 초점으로 돌아간다', action => {
    render(homePage('scope-1'));
    const settings = editWidgets();
    const leave = () => settings.getByRole<HTMLInputElement>('checkbox', { name: /사용 가능 연차/ });
    fireEvent.click(leave());
    expect(leave().checked).toBe(false);

    if (action === 'Escape') fireEvent(screen.getByRole('dialog'), new Event('cancel', { cancelable: true }));
    else fireEvent.click(settings.getByRole('button', { name: action }));

    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(widgetSettings());
    expect(localStorage.getItem('worklog-home-widgets:scope-1')).toBeNull();
    const reopened = editWidgets().getByRole<HTMLInputElement>('checkbox', { name: /사용 가능 연차/ });
    expect(reopened.checked).toBe(true);
  });

  it('다른 업무 화면이 열리는 중에는 위젯 설정을 열지 않는다', () => {
    const data = { workspaceHome: home, homeWidgetScope: 'scope-1' };
    const view = render(<WorkspaceHome data={data} busy />);
    expect((widgetSettings() as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(widgetSettings());
    expect(screen.queryByRole('dialog')).toBeNull();

    view.rerender(<WorkspaceHome data={data} />);
    expect(editWidgets().getAllByRole('checkbox')).toHaveLength(7);
  });

  it('모든 위젯을 뺀 상태를 저장하고 다시 선택할 수 있다', () => {
    const view = render(homePage('scope-1'));
    editWidgets();
    for (const checkbox of screen.getAllByRole('checkbox')) fireEvent.click(checkbox);
    fireEvent.click(screen.getByRole('button', { name: '구성 저장' }));
    view.unmount();
    render(homePage('scope-1'));

    expect(screen.getByText('표시 중인 위젯이 없습니다.')).toBeTruthy();
    expect(screen.getByRole('link', { name: '출퇴근 기록' })).toBeTruthy();
    editWidgets();
    fireEvent.click(screen.getByRole('checkbox', { name: /이번 주 일정/ }));
    fireEvent.click(screen.getByRole('button', { name: '구성 저장' }));
    expect(screen.getByRole('region', { name: '이번 주 일정' })).toBeTruthy();
    expect(screen.queryByRole('region', { name: '내 근무 현황' })).toBeNull();
  });

  it('저장 형식이 깨졌거나 브라우저 저장소가 제한되어도 홈을 구성할 수 있다', () => {
    localStorage.setItem('worklog-home-widgets:scope-1', '{');
    render(homePage('scope-1'));
    expect(screen.getByText('0일')).toBeTruthy();
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new DOMException(); });
    editWidgets();
    fireEvent.click(screen.getByRole('checkbox', { name: /사용 가능 연차/ }));
    fireEvent.click(screen.getByRole('button', { name: '구성 저장' }));
    expect(screen.queryByText('0일')).toBeNull();
    expect(screen.getByText('이 화면에만 구성이 적용됩니다.')).toBeTruthy();
  });
});

it('홈에서 본인의 근태 보완 요청을 바로 열고 처리할 요청이 없으면 해당 영역을 숨긴다', () => {
  const task={id:'task-1',workDate:'2026-11-04',reason:'퇴근 시각 확인',status:'REQUESTED',approvalRequestId:null,resultId:null};
  const view=render(<WorkspaceHome data={{workspaceHome:home,checkoutFollowUps:{rows:[task],page:0,hasNext:true}}} />);
  const panel=within(screen.getByRole('region',{name:'내 근태 보완 요청'}));
  expect(panel.getByText(task.reason)).toBeTruthy();
  expect(panel.getByRole('link',{name:'정정 신청'}).getAttribute('href')).toBe('/me/requests/correction?date=2026-11-04');
  expect(panel.getByRole('link',{name:'전체 보기'}).getAttribute('href')).toBe('/me/attendance/follow-ups');
  view.rerender(<WorkspaceHome data={{workspaceHome:home,checkoutFollowUps:{rows:[],page:0,hasNext:false}}} />);
  expect(screen.queryByRole('region',{name:'내 근태 보완 요청'})).toBeNull();
  expect(screen.getByRole('button',{name:'위젯 설정'})).toBeTruthy();
});
