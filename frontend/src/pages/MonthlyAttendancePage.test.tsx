// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { MonthlyAttendancePage } from './MonthlyAttendancePage';

const month = '2026-12';
const csrf = { token: 'test-token', headerName: 'X-CSRF-TOKEN', parameterName: '_csrf' };
const previewPath = '/admin/attendance/monthly/preview';
const executePath = '/admin/attendance/monthly';
const closePath = '/admin/attendance/month-close';
const preview = { month, from: '2026-12-01', through: '2026-12-02', employeeCount: 2, previewToken: 'preview-1' };
const receipt = { ...preview, batchId: 'batch-1', checkedDayCount: 4, dayCount: 4 };
const open = { month, status: 'OPEN', version: 0, pastMonth: false };
const button = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name });

function show(canExecute = true) {
  return render(<MonthlyAttendancePage month={month} latestMonth={month} csrf={csrf} canExecute={canExecute} />);
}

function send(handler: (path: string, options?: RequestInit) => Response | Promise<Response>) {
  const fetcher = vi.fn<typeof fetch>((path, options) => Promise.resolve(handler(String(path), options)));
  vi.stubGlobal('fetch', fetcher);
  return fetcher;
}
const payload = (options?: RequestInit) => JSON.parse(String(options?.body));

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('전체 사원의 집계 범위를 확인하고 두 번 눌러도 한 번 실행한 뒤 같은 월의 결과로 연결한다', async () => {
  let finish!: (result: Response) => void;
  const fetcher = send(path => {
    if (path.startsWith(closePath)) return Response.json(open);
    if (path === previewPath) return Response.json(preview);
    return new Promise(resolve => { finish = resolve; });
  });
  show();
  expect(screen.getByRole('heading', { name: '월 근태·근무 집계', level: 1 })).toBeTruthy();
  const navigation = within(screen.getByRole('navigation', { name: '집계 관련 화면' }));
  expect(navigation.getAllByRole('listitem')).toHaveLength(4);
  expect(navigation.queryByRole('button')).toBeNull();
  await screen.findByText('마감 전');
  expect(screen.getByRole<HTMLInputElement>('radio', { name: '전체 사원' }).checked).toBe(true);
  expect(screen.queryByRole('textbox', { name: '사번' })).toBeNull();
  fireEvent.click(button('집계 대상 확인'));
  const review = within(await screen.findByRole('region', { name: '집계 대상 확인' }));
  expect(screen.queryByRole('button', { name: '집계 대상 확인' })).toBeNull();
  expect(review.getByText('집계 시작일').nextElementSibling?.textContent).toBe('2026-12-01');
  expect(review.getByText('집계 종료일').nextElementSibling?.textContent).toBe('2026-12-02');
  expect(review.getByText('2명')).toBeTruthy();
  const execute = review.getByRole('button', { name: '집계 실행' });
  fireEvent.click(execute);
  fireEvent.click(execute);
  expect(await screen.findByText('집계 중')).toBeTruthy();
  expect(fetcher.mock.calls.map(([url]) => url)).toEqual([closePath + '?month=' + month, previewPath, executePath]);
  expect(payload(fetcher.mock.calls[1][1])).toEqual({ month, scope: 'ALL' });
  expect(payload(fetcher.mock.calls[2][1])).toEqual({ month, scope: 'ALL', previewToken: 'preview-1', commandId: expect.any(String) });
  expect(new Headers(fetcher.mock.calls[2][1]?.headers).get(csrf.headerName)).toBe(csrf.token);
  await act(async () => finish(Response.json(receipt)));
  const result = within(await screen.findByRole('region', { name: '집계 결과' }));
  expect(result.getByText('사원 2명 집계를 완료했습니다.')).toBeTruthy();
  expect(result.getByText('갱신한 근무일').nextElementSibling?.textContent).toBe('4건');
  expect(screen.getByRole('link', { name: '회사 근무현황' }).getAttribute('href')).toBe('/company/attendance?month=2026-12');
  expect(screen.getByRole('link', { name: '검토용 Excel' }).getAttribute('href')).toBe('/admin/attendance?view=detail&month=2026-12#attendance-export');
  expect(screen.getByRole('link', { name: '사원별 선택근무 정산' }).getAttribute('href')).toBe('/admin/attendance?view=detail&month=2026-12#selective-settlements');
});

it('사번을 정확히 전달하고 불확실한 실행 뒤 같은 명령과 범위로 결과를 확인한다', async () => {
  let executions = 0;
  const fetcher = send(path => {
    if (path.startsWith(closePath)) return Response.json(open);
    if (path === previewPath) return Response.json({ ...preview, employeeCount: 1 });
    if (++executions === 1) return Promise.reject(new TypeError('offline'));
    return Response.json({ ...receipt, employeeCount: 1, checkedDayCount: 2, dayCount: 0 });
  });
  show();
  await screen.findByText('마감 전');
  fireEvent.click(screen.getByRole('radio', { name: '사번 지정' }));
  const employeeNo = screen.getByRole<HTMLInputElement>('textbox', { name: '사번' });
  expect(button('집계 대상 확인').disabled).toBe(true);
  fireEvent.change(employeeNo, { target: { value: '  E001  ' } });
  fireEvent.click(button('집계 대상 확인'));
  fireEvent.click(await screen.findByRole('button', { name: '집계 실행' }));
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(employeeNo.disabled).toBe(true);
  fireEvent.click(button('같은 요청 다시 보내기'));
  const result = within(await screen.findByRole('region', { name: '집계 결과' }));
  expect(result.getByText('사원 1명 집계를 완료했습니다.')).toBeTruthy();
  expect(result.getByText('갱신한 근무일').nextElementSibling?.textContent).toBe('0건');
  expect(payload(fetcher.mock.calls[1][1])).toEqual({ month, scope: 'EMPLOYEE', employeeNo: 'E001' });
  expect(payload(fetcher.mock.calls[2][1]).employeeNo).toBe('E001');
  expect(fetcher.mock.calls[3][1]?.body).toBe(fetcher.mock.calls[2][1]?.body);
});

it('월을 바꾸면 다른 월의 늦은 마감 응답을 버리고 마감 완료한 월의 집계를 막는다', async () => {
  let finish!: (result: Response) => void;
  const previous = '2026-11';
  const fetcher = send(path => path.endsWith(month) ? new Promise(resolve => { finish = resolve; })
    : Response.json({ ...open, month: previous, status: 'CLOSED', version: 1, pastMonth: true }));
  show();
  fireEvent.change(screen.getByLabelText('기준 월'), { target: { value: previous } });
  await screen.findByText('마감 완료');
  await act(async () => finish(Response.json(open)));
  expect(fetcher.mock.calls[0][1]?.signal?.aborted).toBe(true);
  expect(screen.queryByText('마감 전')).toBeNull();
  expect(button('집계 대상 확인').disabled).toBe(true);
  expect(screen.getByRole('link', { name: '회사 근무현황' }).getAttribute('href')).toBe('/company/attendance?month=2026-11');
});

it('실행 전에 월이 마감되었다는 응답을 받으면 미리보기를 닫고 마감 상태를 다시 조회한다', async () => {
  let reads = 0;
  send(path => {
    if (path.startsWith(closePath)) return Response.json(++reads === 1 ? open : { ...open, status: 'CLOSED', version: 1 });
    if (path === previewPath) return Response.json(preview);
    return Response.json({ message: '이미 마감된 월입니다.' }, { status: 409 });
  });
  show();
  await screen.findByText('마감 전');
  fireEvent.click(button('집계 대상 확인'));
  fireEvent.click(await screen.findByRole('button', { name: '집계 실행' }));
  expect((await screen.findByRole('alert')).textContent).toBe('이미 마감된 월입니다.');
  await screen.findByText('마감 완료');
  expect(button('집계 대상 확인').disabled).toBe(true);
  expect(screen.queryByRole('button', { name: '집계 실행' })).toBeNull();
});

it('공개 데모에서는 월을 조회할 수 있고 집계 요청은 보낼 수 없다', async () => {
  const fetcher = send(() => Response.json(open));
  show(false);
  await screen.findByText('마감 전');
  expect(screen.getByLabelText<HTMLInputElement>('기준 월').disabled).toBe(false);
  expect(button('집계 대상 확인').disabled).toBe(true);
  await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
});

it('공개 데모에서 마감한 월은 상태와 처리 이력을 첫 조회에서 바로 보여준다', async () => {
  const fetcher = send(() => Response.json({ ...open, status: 'CLOSED', version: 1,
    history: [{ version: 1, status: 'CLOSED', changedAt: '2026-12-12T13:56:46Z', actorName: '가상 담당자', reason: '월 집계 확인' }] }));
  show(false);
  await screen.findByText('마감 완료');
  const history = within(screen.getByRole('table', {name: '마감 처리 이력'}));
  expect(history.getByText('2026-12-12 22:56:46')).toBeTruthy();
  expect(history.getByText('월 집계 확인')).toBeTruthy();
  expect(screen.queryByText('공개 데모에서는 월 집계를 실행할 수 없습니다.')).toBeNull();
  expect(fetcher).toHaveBeenCalledTimes(1);
});
