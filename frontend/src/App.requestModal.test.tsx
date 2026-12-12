// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import type { PageEnvelope } from './types';
import type { AnnualModel, ComposeView } from './pages/AnnualRequestTypes';

const csrf = { token:'request-csrf', parameterName:'_csrf', headerName:'X-CSRF-TOKEN' };
const shared = { workspacePrincipal:{roles:['EMPLOYEE']}, workspaceEmployee:{employeeName:'합성 직원',companyName:'합성 회사'} };
const approval = { source:'ORGANIZATION', routeName:'조직장 결재선', approverName:'합성 조직장', eligible:true, message:'결재 가능' };
const leave = { bucketId:'bucket-1', from:'2026-11-05', to:'2026-11-06', reason:'', commandId:'leave-command', predecessorRequestId:null };
const correction = { targetEmployeeId:null, workDate:'2026-11-04', baseInputRevision:3, sourceFingerprint:'a'.repeat(64), inAction:'KEEP', requestedInAt:'', outAction:'KEEP', requestedOutAt:'', presenceAsWork:false, breaksConfirmed:false, actualBreaks:'', replacesRequestId:null, predecessorRequestId:null, reason:'', commandId:'correction-command' };
const compose: ComposeView = { mode:'MODAL', kind:'LEAVE_DAY', leaveForm:leave, correctionForm:correction, day:{employeeId:'employee-1',workDate:correction.workDate,inputRevision:3,reviewRevision:0,sourceFingerprint:correction.sourceFingerprint,effectiveEvents:[],events:[],schedule:null,scheduleVersionId:null,calendarVersionId:null,dayKind:'UNKNOWN',confirmation:null}, preview:null, approval, conflict:false };
const annual: AnnualModel['annual'] = { year:2026, today:'2026-11-04', asOf:'2026-11-04T01:00:00Z', typeId:null, status:'', page:0, hasNext:false, authoredPage:0, authoredHasNext:false, coverage:'REGISTERED_DATA_ONLY', usedDays:3, plannedDays:2, pendingDays:2, currentAvailableDays:9, registeredDays:null, attributedBalanceDays:null, unknownBucketCount:0, attributionPartial:false, types:[], summaries:[], requests:[], canResubmitRequestIds:[], authoredRequests:[], attributionBuckets:[], createdId:null, outsideYear:null };
function envelope(current: ComposeView | null = null, changes: Partial<AnnualModel['annual']> = {}, error?: string): PageEnvelope {
  return { page:'request/mine', csrf, data:{ ...shared, annual:{...annual,...changes}, compose:current, error, buckets:[{id:'bucket-1',usableFrom:'2026-01-01',usableTo:'2027-12-31',balanceDays:9,availableDays:9,pendingDays:2}] } };
}
function correctionPreview(approvalResult = approval) {
  return envelope({ ...compose, kind:'ATTENDANCE_CORRECTION', correctionForm:{...correction,reason:'합성 정정'}, preview:{quantityDays:null,availableDays:9,selectedBucketAvailableDays:null,policy:null,approval:approvalResult,eligible:true,message:'미리보기 완료'} });
}
const correctionApplicationUrl = `/me/requests/apply?kind=ATTENDANCE_CORRECTION&date=${correction.workDate}&year=2026`;
const selectedCorrectionUrl = '/me/requests/apply?kind=ATTENDANCE_CORRECTION&year=2026';
const attendanceUrl = '/me/attendance?view=period&from=2026-11-04&to=2026-11-05';
function correctionApplication(): PageEnvelope {
  const result = envelope({ ...compose, kind:'ATTENDANCE_CORRECTION' });
  return { ...result, data: { ...result.data, applicationHub:true, applicationKind:'ATTENDANCE_CORRECTION' } };
}
function attendance(): PageEnvelope {
  return { page:'clock/period', csrf, data:{ ...shared, attendancePeriod:{
    today:'2026-11-05', from:'2026-11-04', to:'2026-11-05', missingOnly:false,
    rows:[{ workDate:correction.workDate, scheduleKind:'WORKDAY', recordStatus:'MISSING', workStatus:'ABSENT', correctionSuggested:true }],
  } } };
}
function response(data: PageEnvelope, path: string, status = 200) {
  const result = new Response(JSON.stringify(data), { status, headers:{'Content-Type':'application/vnd.worklog.page+json'} });
  Object.defineProperty(result, 'url', { value:new URL(path, location.href).href });
  return result;
}
function home(workDate: string): PageEnvelope {
  return {
    page: 'workspace/home', csrf, data: {
      ...shared, clockInCommand: workDate,
      workspaceHome: {
        employee: shared.workspaceEmployee, week: [], availableLeaveDays: 0, pendingRequests: 0, recentRequests: [],
        today: {
          snapshot: { workDate }, scheduleText: '근무 일정 미배정', calendarText: '캘린더 미확인',
          confirmationText: '근로·휴게 자동 확인 전', timeline: [], requests: [],
        },
      },
    },
  };
}
beforeEach(() => {
  history.replaceState(null, '', '/me/requests?year=2026');
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable:true, value:function(this:HTMLDialogElement) { this.open = true; } });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable:true, value:function(this:HTMLDialogElement) { this.open = false; } });
});
afterEach(() => { cleanup(); vi.useRealTimers(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

it('월말 시트의 근태 집계와 계산 근거 아이콘은 같은 사원·근무일을 모달로 열고 초점을 복원한다', async () => {
  const workDate = '2026-11-04';
  const month = '2026-11';
  const returnTo = '/company/attendance?view=month-end&month=2026-11&q=&reason=ALL&page=0';
  const row = { employeeId:'employee-1', employeeNo:'101', employeeName:'합성 직원', workDate,
    organizationName:'합성 조직', reasons:['UNCONFIRMED'], resultId:'result-1', pendingRequestId:null };
  const day = { ...row, id:'result-1', current:true, result:{ actualWorkMillis:28_800_000, reasons:[], status:'CONFIRMED' } };
  const initial: PageEnvelope = { page:'company/attendance', csrf, data:{ ...shared, canViewCheckout:true,
    monthEndReview:{ month, latestMonth:month, organizationId:null, options:[], q:'', reason:'ALL', page:0,
      hasPrevious:false, hasNext:false, rows:[row], error:null } } };
  history.replaceState(null, '', returnTo);
  render(<App initial={initial} />);
  const scope = within(screen.getByRole('row', { name:/2026-11-04.*101/ }));
  const aggregate = scope.getByRole<HTMLAnchorElement>('link', { name:'근태 집계' });
  const basis = scope.getByRole<HTMLAnchorElement>('link', { name:'계산 근거' });
  const fetcher = vi.fn<typeof fetch>(async resource => {
    const path = new URL(String(resource), location.origin).pathname;
    if (path === '/admin/attendance') return response({ page:'worktime/month', csrf, data:{ ...shared, admin:true,
      employeeId:row.employeeId, employees:[], overview:{ month, days:[day], weeks:[],
        summary:{ result:{ confirmedWorkMillis:28_800_000 }, pendingDays:0 } },
      checkoutReturnTo:returnTo, checkoutWorkDate:workDate } }, aggregate.href);
    if (path === '/admin/attendance/month-close/selective-settlements') return Response.json({ month, employeeId:row.employeeId, periods:[] });
    if (path === '/worktime/results/result-1') return response({ page:'worktime/result', csrf, data:{ ...shared, month, admin:true, times:{},
      detail:{ day, leaveEffects:[], pendingCorrections:[], latestVersion:true } } }, basis.href);
    throw new Error('예상하지 못한 조회 ' + path);
  });
  vi.stubGlobal('fetch', fetcher);

  aggregate.focus(); fireEvent.click(aggregate);
  const report = await screen.findByRole('dialog', { name:'근태 집계' });
  expect(within(report).getByRole('heading', { name:workDate + ' 근무일' })).toBeTruthy();
  expect(new URL(String(fetcher.mock.calls[0][0])).searchParams.get('employeeId')).toBe(row.employeeId);
  fireEvent(report, new Event('cancel', { cancelable:true }));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(document.activeElement).toBe(aggregate);
  await waitFor(() => expect(location.pathname + location.search).toBe(returnTo));

  basis.focus(); fireEvent.click(basis);
  const calculation = await screen.findByRole('dialog', { name:'계산 근거' });
  const detail = within(calculation).getByRole('region', { name: '계산 근거 상세' });
  for (const value of [row.employeeNo, row.employeeName, workDate, '유효한 계산 결과']) expect(detail.textContent).toContain(value);
  expect(detail.textContent).not.toContain(row.resultId);
  fireEvent.click(calculation.querySelector<HTMLButtonElement>('.t-modal-close')!);
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(document.activeElement).toBe(basis);
});

async function open(fetcher: ReturnType<typeof vi.fn<typeof fetch>>) {
  vi.stubGlobal('fetch', fetcher);
  render(<App initial={envelope()} />);
  const status = screen.getByRole('combobox',{name:'상태'}) as HTMLSelectElement;
  fireEvent.change(status,{target:{value:'PENDING'}});
  const trigger = screen.getByRole('button',{name:'신청'});
  trigger.focus(); fireEvent.click(trigger);
  return { dialog:await screen.findByRole('dialog',{name:'근태 신청'}), status, trigger };
}
describe('신청 공통 모달 통합', () => {
  it.each(['LEAVE_DAY', 'ATTENDANCE_CORRECTION'] as const)('달력에서 시작한 %s 신청은 유형을 고정한다', kind => {
    history.replaceState(null, '', `/me/requests/new?kind=${kind}&date=${correction.workDate}&source=calendar`);
    const page = envelope({ ...compose, kind });
    page.data.calendarRequest = true;
    render(<App initial={page} />);
    const dialog = within(screen.getByRole('dialog', { name: '근태 신청' }));
    expect(dialog.queryByRole('button', { name: '유형 변경' })).toBeNull();
    expect(dialog.queryByRole('button', { name: '이전' })).toBeNull();
    const steps = within(dialog.getByRole('navigation', { name: '신청 작성 단계' }));
    expect(steps.queryByText('신청 유형')).toBeNull();
    const form = dialog.getByRole<HTMLFormElement>('form', { name: '신청서' });
    expect(new FormData(form).get('source')).toBe('calendar');
    if (kind === 'ATTENDANCE_CORRECTION') {
      const lookup = dialog.getByRole('button', { name: '일자 조회' }).closest('form')!;
      expect(new FormData(lookup).get('source')).toBe('calendar');
      expect(new FormData(lookup).get('kind')).toBe(kind);
    }
  });

  it('누락 배지로 이동하면 정정 유형이 선택되고 그 날짜를 열며 뒤로 가면 출퇴근 기간을 복원한다', async () => {
    history.replaceState(null, '', attendanceUrl);
    vi.stubGlobal('fetch', vi.fn<typeof fetch>()
      .mockResolvedValueOnce(response(correctionApplication(), correctionApplicationUrl))
      .mockResolvedValueOnce(response(attendance(), attendanceUrl)));
    render(<App initial={attendance()} />);
    fireEvent.click(screen.getByText('출퇴근 누락'));
    const dialog = await screen.findByRole('dialog', { name:'근태 신청' });
    const form = within(dialog).getByRole<HTMLFormElement>('form', { name:'신청서' });
    expect(new FormData(form).get('workDate')).toBe(correction.workDate);
    expect(screen.getByRole('link', { name:'출퇴근 정정' }).getAttribute('aria-current')).toBe('page');
    expect(location.pathname + location.search).toBe(correctionApplicationUrl);
    act(() => history.back());
    await screen.findByRole('heading', { name:'출퇴근 기록', level:1 });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(location.pathname + location.search).toBe(attendanceUrl);
  });

  it('날짜가 있는 신청 URL을 바로 열고 닫으면 선택된 신청 화면에 머문다', () => {
    history.replaceState({ worklogPosition:3 }, '', correctionApplicationUrl);
    render(<App initial={correctionApplication()} />);
    const dialog = screen.getByRole('dialog', { name:'근태 신청' });
    const form = within(dialog).getByRole<HTMLFormElement>('form', { name:'신청서' });
    expect(new FormData(form).get('workDate')).toBe(correction.workDate);
    fireEvent.click(within(dialog).getByRole('button', { name:'닫기' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByRole('link', { name:'출퇴근 정정' }).getAttribute('aria-current')).toBe('page');
    expect(location.pathname + location.search).toBe(selectedCorrectionUrl);
    expect(history.state.worklogPosition).toBe(3);
  });

  it('홈에서 연 신청 모달을 자정 이후 닫으면 이력을 복원한 뒤 홈을 갱신한다', async () => {
    history.replaceState(null, '', '/me/home?clockError=409');
    vi.setSystemTime(new Date('2026-11-04T14:59:59Z'));
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible');
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(response(envelope(compose), '/me/requests/new'))
      .mockResolvedValueOnce(response(home('2026-11-05'), '/me/home'));
    vi.stubGlobal('fetch', fetcher);
    render(<App initial={home('2026-11-04')} />);
    fireEvent.click(screen.getByRole('link', { name:'근태 신청' }));
    const dialog = await screen.findByRole('dialog', { name:'근태 신청' });

    vi.setSystemTime(new Date('2026-11-04T15:00:00Z'));
    fireEvent.focus(window);
    expect(fetcher).toHaveBeenCalledTimes(1);
    fireEvent.click(dialog.querySelector<HTMLButtonElement>('.t-modal-close')!);
    expect(location.pathname).toBe('/me/requests/new');
    expect(fetcher).toHaveBeenCalledTimes(1);

    await waitFor(() => expect(screen.getByText('11월 5일', { selector: '.t-work-home-panel-date' }).getAttribute('datetime')).toBe('2026-11-05'));
    expect(location.pathname + location.search).toBe('/me/home');
    expect(fetcher).toHaveBeenCalledTimes(2);
  });

  it('홈이 자정에 갱신되어도 위젯 설정의 선택과 초점을 유지한다', async () => {
    history.replaceState(null, '', '/me/home');
    vi.setSystemTime(new Date('2026-11-04T14:59:59Z'));
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible');
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValueOnce(response(home('2026-11-05'), '/me/home')));
    render(<App initial={home('2026-11-04')} />);
    fireEvent.click(screen.getByRole('button', { name: '위젯 설정' }));
    const dialog = screen.getByRole('dialog', { name: '위젯 설정' });
    const leave = within(dialog).getByRole<HTMLInputElement>('checkbox', { name: /사용 가능 연차/ });
    leave.focus();
    fireEvent.click(leave);

    vi.setSystemTime(new Date('2026-11-04T15:00:00Z'));
    fireEvent.focus(window);
    await waitFor(() => expect(screen.getByText('11월 5일', { selector: '.t-work-home-panel-date' }).getAttribute('datetime')).toBe('2026-11-05'));
    expect(screen.getByRole('dialog', { name: '위젯 설정' })).toBe(dialog);
    expect(document.activeElement).toBe(leave);
    expect(leave.checked).toBe(false);
    fireEvent.click(within(dialog).getByRole('button', { name: '구성 저장' }));
    expect(screen.queryByText('0일')).toBeNull();
  });

  it('작성창을 하나만 열고 X로 닫으면 배경의 검색·URL·초점을 보존한다', async () => {
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(response(envelope(compose),'/me/requests/new?year=2026'));
    const { dialog, status, trigger } = await open(fetcher);
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
    expect(within(dialog).queryByRole('heading',{name:'내 신청 이력'})).toBeNull();
    expect(within(dialog).getByRole('region',{name:'결재선'})).toBeTruthy();
    expect(within(dialog).getByRole('form',{name:'신청서'})).toBeTruthy();
    expect(dialog.querySelector('.t-modal-footer')).toBeNull();
    expect(within(dialog).getAllByRole('button',{name:'닫기'})).toHaveLength(1);
    expect(within(dialog).getByRole('button',{name:'신청 제출'}).closest('.wl-compose-actions')?.closest('form')).toBeTruthy();
    expect(document.activeElement).toBe(within(dialog).getByRole('heading',{name:'근태 신청'}));
    expect(document.contains(status)).toBe(true);
    expect(status.value).toBe('PENDING');
    fireEvent.click(dialog.querySelector<HTMLButtonElement>('.t-modal-close')!);
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    await waitFor(() => expect(location.pathname+location.search).toBe('/me/requests?year=2026'));
    expect(screen.getByRole('combobox',{name:'상태'})).toBe(status);
    expect(status.value).toBe('PENDING');
    expect(document.activeElement).toBe(trigger);
    expect(fetcher).toHaveBeenCalledTimes(1);
  });

  it('여는 화면의 지연 effect가 실행되기 전에 X로 닫아도 초점을 신청 버튼으로 돌려준다', async () => {
    // 여는 커밋 도중 X를 눌러, 여는 커밋의 passive effect가 닫기 처리 뒤에 실행되는 순서를 매번 만든다.
    let opened = 0;
    Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable:true, value:function(this:HTMLDialogElement) {
      this.open = true; opened += 1; this.querySelector<HTMLButtonElement>('.t-modal-close')!.click();
    } });
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValueOnce(response(envelope(compose),'/me/requests/new?year=2026')));
    render(<App initial={envelope()} />);
    const trigger = screen.getByRole('button',{name:'신청'});
    trigger.focus(); fireEvent.click(trigger);
    await waitFor(() => expect(opened).toBe(1));
    await waitFor(() => expect(location.pathname+location.search).toBe('/me/requests?year=2026'));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(trigger);
  });

  it('정정 미리보기 요청 중 공통 X·닫기·Esc를 잠그고 응답 뒤 해제한다', async () => {
    let resolve!: (value:Response) => void;
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(response(envelope({...compose,kind:'ATTENDANCE_CORRECTION'}),'/me/requests/new?year=2026&kind=ATTENDANCE_CORRECTION'))
      .mockImplementationOnce(() => new Promise(done => { resolve = done; }));
    const confirm = vi.spyOn(window,'confirm').mockReturnValue(true);
    const { dialog } = await open(fetcher);
    fireEvent.change(within(dialog).getByLabelText('신청 사유'),{target:{value:'합성 정정'}});
    fireEvent.click(within(dialog).getByRole('button',{name:'미리보기'}));
    const close = within(dialog).getAllByRole('button',{name:'닫기'}) as HTMLButtonElement[];
    await waitFor(() => expect(close.every(button => button.disabled)).toBe(true));
    fireEvent.click(close[0]); fireEvent(dialog,new Event('cancel',{cancelable:true}));
    expect(screen.getByRole('dialog')).toBe(dialog);
    expect(confirm).not.toHaveBeenCalled();
    await act(async () => resolve(response(correctionPreview({...approval,approverName:'미리보기 결재자'}),'/me/requests/preview')));
    await waitFor(() => expect(close.every(button => !button.disabled)).toBe(true));
    expect(within(dialog).getByRole('button',{name:'신청 제출'})).toBeTruthy();
    expect(within(within(dialog).getByRole('region',{name:'결재선'})).getByText('미리보기 결재자')).toBeTruthy();
    fireEvent.click(close[0]);
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(confirm).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(location.pathname).toBe('/me/requests'));
  });

  it('최종 제출 뒤 배경을 다시 읽고 접수 안내와 생성 상세 링크를 유지한다', async () => {
    const submitted = { id:'created-request', targetEmployeeName:'합성 직원', kind:'LEAVE_DAY', fromDate:leave.from, toDate:leave.to, quantityDays:2, status:'PENDING', effectStatus:'NONE', version:0, reason:'합성 휴가', approverName:'합성 조직장', originalRequestId:null };
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(response(envelope({...compose,approval:{...approval,routeToken:'reviewed-approval'}}),'/me/requests/new?year=2026'))
      .mockResolvedValueOnce(response(envelope(null,{createdId:submitted.id}),'/me/requests?year=2026&created='+submitted.id))
      .mockResolvedValueOnce(response(envelope(null,{requests:[submitted],requestCounts:{total:5,pending:4,approved:1,rejected:0}}),'/me/requests?year=2026'));
    const { dialog } = await open(fetcher);
    fireEvent.change(within(dialog).getByLabelText('신청 사유'),{target:{value:'합성 휴가'}});
    expect(within(dialog).queryByRole('button',{name:'미리보기'})).toBeNull();
    const form = within(dialog).getByRole('form',{name:'신청서'}) as HTMLFormElement;
    const command = new FormData(form).get('commandId');
    const submit = await within(dialog).findByRole('button',{name:'신청 제출'});
    await waitFor(() => expect((submit as HTMLButtonElement).disabled).toBe(false));
    fireEvent.submit(submit.closest('form')!);
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    const receipt = within(await screen.findByRole('status',{name:'신청 접수 결과'}));
    expect(receipt.getByText('신청을 접수했습니다.')).toBeTruthy();
    expect(receipt.getByRole('link',{name:'생성한 신청 상세'}).getAttribute('href')).toBe('/requests/created-request');
    const history = within(screen.getByRole('region',{name:'내 대상 신청 이력'}));
    expect(history.getByRole('link',{name:'종일 연차 상세'}).getAttribute('href')).toBe('/requests/created-request');
    expect(history.queryByText('합성 휴가')).toBeNull();
    expect(screen.getByText('4건')).toBeTruthy();
    expect(fetcher).toHaveBeenCalledTimes(3);
    expect(String(fetcher.mock.calls[1][0])).toContain('/me/requests/leave');
    const posted=new URLSearchParams(fetcher.mock.calls[1][1]?.body as URLSearchParams);
    expect(posted.get('_csrf')).toBe(csrf.token);
    expect(posted.get('commandId')).toBe(command);
    expect(posted.get('routeToken')).toBe('reviewed-approval');
    expect(String(fetcher.mock.calls[2][0])).toContain('/me/requests?year=2026');
    await waitFor(() => expect(location.pathname+location.search).toBe('/me/requests?year=2026'));
  });

  it('유형·날짜 조회의 검증 오류는 배경을 바꾸지 않고 같은 모달 안에 표시한다', async () => {
    const next = { ...compose, kind:'ATTENDANCE_CORRECTION' as const };
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(response(envelope(compose),'/me/requests/new?year=2026'))
      .mockResolvedValueOnce(response(envelope(next,{},'근무일 자료를 확인해 주세요.'),'/me/requests/new?year=2026&mode=MODAL&kind=ATTENDANCE_CORRECTION&date=2026-11-04',422));
    const { dialog, status } = await open(fetcher);
    fireEvent.click(within(dialog).getByRole('button',{name:'유형 변경'}));
    fireEvent.click(within(dialog).getByRole('radio',{name:/출퇴근·휴게 정정/}));
    fireEvent.click(within(dialog).getByRole('button',{name:'내용 작성으로'}));
    const error = await within(dialog).findByRole('alert');
    expect(error.textContent).toBe('근무일 자료를 확인해 주세요.');
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
    expect(within(screen.getByRole('main')).queryByRole('alert')).toBeNull();
    expect(document.contains(status)).toBe(true);
    expect(status.value).toBe('PENDING');
    expect(document.activeElement).toBe(error);
    expect(new URL(String(fetcher.mock.calls[1][0])).searchParams.get('mode')).toBe('MODAL');
  });

  it('결재 처리 상세를 목록 위 모달로 열고 문서형 결재 폼을 보여 준 뒤 초점을 되돌린다', async () => {
    const row = { id:'request-9', targetEmployeeName:'합성 직원', kind:'LEAVE_DAY', fromDate:'2026-11-05', toDate:'2026-11-06', quantityDays:2, status:'PENDING', effectStatus:'NONE', version:4, reason:'합성 휴가', approverName:'합성 조직장', originalRequestId:null };
    const detail: PageEnvelope = { page:'request/detail', csrf, data:{ ...shared, request:row, detail:{ days:[], history:[], correction:null }, canDecide:true, pageCommand:'decision-command' } };
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(response(detail,'/requests/request-9'));
    vi.stubGlobal('fetch', fetcher);
    render(<App initial={envelope(null,{requests:[row]})} />);
    const trigger = screen.getByRole('link',{name:'종일 연차 상세'});
    trigger.focus(); fireEvent.click(trigger);
    const dialog = await screen.findByRole('dialog',{name:'신청 상세'});
    expect(document.activeElement).toBe(within(dialog).getByRole('heading',{name:'신청 상세',level:2}));
    const steps = within(within(dialog).getByRole('list',{name:'결재란'})).getAllByRole('listitem');
    expect(steps.map(step => step.querySelector('strong')?.textContent)).toEqual(['합성 직원','합성 조직장']);
    for (const name of ['승인 검토','반려 검토']) {
      const form = within(dialog).getByRole('form',{name});
      expect(form.querySelector('textarea[name="reason"]')?.closest('.wl-form-row')).toBeTruthy();
    }
    expect(within(dialog).getAllByRole('button',{name:'닫기'})).toHaveLength(2);
    fireEvent(dialog,new Event('cancel',{cancelable:true}));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(document.activeElement).toBe(trigger);
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
});
