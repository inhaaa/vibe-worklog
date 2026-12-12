// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { PageDownload } from '../transport';
import { PayrollHandoffPages } from './PayrollHandoffPages';

const csrf = { parameterName: '_csrf', headerName: 'X-CSRF-TOKEN', token: 'synthetic' };
const handoff = { id: 'handoff-1', month: '2026-11', revision: 2, closureId: 'closed-3', closureVersion: 3,
  closedAt: '2026-11-30T15:00:00Z', publishedBy: 'admin-1', publisherName: '가상 발행자',
  publishedAt: '2026-11-30T16:00:00Z', employeeCount: 2, exitCount: 1, status: 'WAITING', receipt: null };
const receipt = { receivedBy: 'reviewer-1', receiverName: '가상 수신자', receivedAt: '2026-12-01T02:30:00Z', revision: 2 };
const attendance = { employeeId: 'employee-1', employeeNo: 'PAY-101', employeeName: '가상 퇴사자',
  organizationCode: 'DEV', organizationName: '개발팀', employedDays: 2, workedDays: 1,
  actualMillis: 28_800_000, leaveDays: 0, paidLeaveMillis: 0, approvedOvertimeMillis: 0,
  unapprovedExtraMillis: null, nightWorkMillis: 0, holidayWorkMillis: 0, lateCount: 1, lateMillis: 90_000,
  earlyLeaveCount: 0, earlyLeaveMillis: 0, absenceDays: 0 };
const exit = { employeeId: attendance.employeeId, employeeNo: 'PAY-101', employeeName: '정산 당시 이름',
  leftOn: '2026-11-30', settlementId: 'receipt-1', settledAt: '2026-11-30T02:30:00Z', settlementDays: 1.5,
  buckets: [{ entitlementYear: 2026, usableFrom: '2026-01-01', usableTo: '2026-12-31', openingDays: 0,
    grantDays: 2, carryDays: 0, usedDays: 0.5, restoredDays: 0, adjustmentDays: 0, expireDays: 0,
    balanceDays: 1.5, settlementDays: 1.5 }] };
const detail = { companyName: '합성 회사', handoff, canAcknowledge: true,
  attendance: [attendance, { ...attendance, organizationName: '운영팀', organizationCode: 'OPS' },
    { ...attendance, employeeId: 'employee-2', employeeName: '별도 사원', organizationName: '다른 곳' }],
  exits: [exit] };
const preview = { companyName: detail.companyName, month: '2026-11', closureId: 'closed-3', closureVersion: 3,
  closedAt: handoff.closedAt, exitExpected: 1, exitReady: 1, blockers: [], previewToken: 'preview-token', history: [] };
const json = (value: unknown, status = 200) => new Response(JSON.stringify(value), { status,
  headers: { 'Content-Type': 'application/json' } });
function show(page: string, data: Record<string, unknown>, reload = vi.fn()) {
  return render(<PayrollHandoffPages page={page} data={data} csrf={csrf} reload={reload} />);
}
function sendRequest() {
  const send = vi.fn<typeof fetch>();
  vi.stubGlobal('fetch', send);
  return send;
}
function click(name: string) {
  fireEvent.click(screen.getByRole('button', { name }));
}
afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

it('관리자가 월의 준비 상태와 차단 사원을 확인하며 차단 중에는 발행할 수 없다', () => {
  show('payroll/admin-handoffs', { payrollPreview: { ...preview, exitReady: 0,
    blockers: [{ code: 'EXIT_NOT_READY', message: '확정된 정산 영수증이 필요합니다.', employeeNo: 'PAY-101', employeeName: '가상 퇴사자' }] } });
  expect(screen.getByRole('heading', { name: '급여 인계 관리' })).toBeTruthy();
  expect(screen.getByLabelText('대상 월')).toHaveProperty('value', preview.month);
  const blockers = within(screen.getByRole('table', { name: '인계 전 확인 사항' }));
  expect(blockers.getAllByRole('columnheader').map(cell => cell.textContent)).toEqual(['사번', '이름', '확인 사항']);
  expect(blockers.getByRole('cell', { name: 'PAY-101' })).toBeTruthy();
  expect(blockers.getByRole('cell', { name: '가상 퇴사자' })).toBeTruthy();
  expect(screen.queryByText(/마감 v\d+/)).toBeNull();
  expect(screen.getByText('정산 대상').nextElementSibling?.textContent).toBe('1명');
  expect(screen.getByText('정산 확정').nextElementSibling?.textContent).toBe('0명');
  expect(screen.getByText('확정된 정산 영수증이 필요합니다.')).toBeTruthy();
  expect(screen.queryByRole('button', { name: '인계 발행' })).toBeNull();
});

it('발행은 미리보기와 CSRF를 제출하고 응답이 불명확하면 같은 명령으로 재시도한다', async () => {
  const send = sendRequest().mockRejectedValueOnce(new Error('network')).mockResolvedValueOnce(json(handoff));
  const reload = vi.fn();
  show('payroll/admin-handoffs', { payrollPreview: preview }, reload);
  click('인계 발행');
  expect(await screen.findByRole('alert')).toBeTruthy();
  click('같은 발행 다시 확인');
  await waitFor(() => expect(reload).toHaveBeenCalledOnce());
  const [url, request] = send.mock.calls[0];
  expect(url).toBe('/admin/payroll/handoffs');
  expect(request?.headers).toMatchObject({ [csrf.headerName]: csrf.token, 'Content-Type': 'application/json' });
  const body = JSON.parse(String(request?.body));
  expect(body).toEqual({ month: preview.month, closureVersion: 3, previewToken: preview.previewToken, commandId: expect.any(String) });
  expect(JSON.parse(String(send.mock.calls[1][1]?.body))).toEqual(body);
});

it('월·상태 필터와 다음 페이지를 유지하고 인계 차수와 발행 시각을 각각 표시한다', () => {
  show('payroll/handoffs', { payrollList: { month: '2026-11', status: 'WAITING', page: 1, hasNext: true, rows: [handoff] } });
  const form = screen.getByRole('search', { name: '급여 인계 검색' }) as HTMLFormElement;
  expect(Object.fromEntries(new FormData(form))).toEqual({ month: '2026-11', status: 'WAITING' });
  const next = new URL(screen.getByRole('link', { name: '다음' }).getAttribute('href')!, location.origin);
  expect(Object.fromEntries(next.searchParams)).toEqual({ month: '2026-11', status: 'WAITING', page: '2' });
  const table = screen.getByRole('table', { name: '급여 인계 목록' });
  expect(within(table).getAllByRole('columnheader').map(cell => cell.textContent)).toEqual([
    '대상 월', '인계 차수', '상태', '발행자', '발행 시각', '근태 인원', '퇴사 인원', '수신자', '수신 시각', '상세',
  ]);
  expect(within(table).getByText('2차')).toBeTruthy();
  expect(screen.getByText('2026-12-01 01:00:00')).toBeTruthy();
  expect(screen.getByRole('link', { name: '인계 상세' }).getAttribute('href')).toBe('/payroll/handoffs/handoff-1');
});

it('사번·이름 검색에서 같은 employeeId로 소속 이력 두 건과 정산 한 건을 대조한다', () => {
  show('payroll/handoff-detail', { payrollDetail: detail });
  fireEvent.change(screen.getByLabelText('사번 또는 이름'), { target: { value: '정산 당시 이름' } });
  const comparison = screen.getByRole('region', { name: '사원별 대조' });
  const work = within(comparison).getByRole('region', { name: '월 마감 근태' });
  expect(work.textContent).toContain('개발팀');
  expect(work.textContent).toContain('운영팀');
  expect(work.textContent).not.toContain('다른 곳');
  expect(work.textContent).toContain('8시간');
  for (const label of ['지각 횟수', '지각 시간', '조퇴 횟수', '조퇴 시간']) {
    expect(within(work).getAllByText(label)).toHaveLength(2);
  }
  expect(within(work).getAllByText('1회')).toHaveLength(2);
  expect(within(work).getAllByText('1분')).toHaveLength(2);
  expect(work.textContent).toContain('미확정');
  const settlement = within(comparison).getByRole('region', { name: '퇴사 정산' });
  expect(settlement.textContent).toContain('1.5일');
  expect(settlement.textContent).toContain('receipt-1');
  expect(within(settlement).getAllByText('2026-11-30')).toHaveLength(1);
});

it.each(['STALE', 'SUPERSEDED'])('%s는 수신 이력만 표시하고 원본 및 액션은 숨긴다', status => {
  show('payroll/handoff-detail', { payrollDetail: { ...detail, handoff: { ...handoff, status, receipt } } });
  expect(screen.getByText(receipt.receiverName)).toBeTruthy();
  expect(screen.getByText('2026-12-01 11:30:00')).toBeTruthy();
  expect(screen.queryByRole('region', { name: '사원별 대조' })).toBeNull();
  expect(screen.queryByText('가상 퇴사자')).toBeNull();
  expect(screen.queryByRole('button', { name: '수신 확인' })).toBeNull();
  expect(screen.queryByRole('button', { name: '합본 Excel 다운로드' })).toBeNull();
});

it('수신은 서버가 반환한 최초 수신자와 서울 시각으로 갱신된다', async () => {
  const send = sendRequest().mockResolvedValue(json(receipt));
  show('payroll/handoff-detail', { payrollDetail: detail });
  click('수신 확인');
  expect(await screen.findByText(receipt.receiverName)).toBeTruthy();
  expect(screen.getByText('2026-12-01 11:30:00')).toBeTruthy();
  expect(screen.queryByRole('button', { name: '수신 확인' })).toBeNull();
  const [url, request] = send.mock.calls[0];
  expect(url).toBe('/payroll/handoffs/handoff-1/ack');
  expect(request?.headers).toMatchObject({ [csrf.headerName]: csrf.token });
  expect(JSON.parse(String(request?.body))).toEqual({ expectedRevision: 2, commandId: expect.any(String) });
});

it.each([403, 409])('수신 HTTP %s 응답의 자유 문구를 숨기고 기존 상세를 제거한다', async status => {
  sendRequest().mockResolvedValue(json({ message: '민감한 서버 문구' }, status));
  show('payroll/handoff-detail', { payrollDetail: detail });
  click('수신 확인');
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.queryByText('민감한 서버 문구')).toBeNull();
  expect(screen.queryByText('가상 퇴사자')).toBeNull();
  expect(screen.queryByRole('button', { name: '합본 Excel 다운로드' })).toBeNull();
});

it('정상 XLSX만 저장하고 내려받기만 한 상태를 수신 대기로 유지한다', async () => {
  const save = vi.spyOn(PageDownload.prototype, 'save').mockImplementation(() => {});
  const send = sendRequest().mockResolvedValue(new Response('xlsx', { headers: {
    'Content-Disposition': 'attachment; filename="worklog-payroll-2026-11-v2.xlsx"',
    'Content-Type': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  } }));
  show('payroll/handoff-detail', { payrollDetail: detail });
  click('합본 Excel 다운로드');
  await waitFor(() => expect(save).toHaveBeenCalledOnce());
  expect(send.mock.calls[0][0]).toBe('/payroll/handoffs/handoff-1/export');
  expect(screen.getByText('수신 대기')).toBeTruthy();
  expect(screen.getByRole('button', { name: '수신 확인' })).toBeTruthy();
});

it('인계함에서 대상 월을 비운 다음 페이지도 전체 기간을 조회한다', () => {
  show('payroll/handoffs', { payrollList: { month: null, status: 'WAITING', page: 0, hasNext: true, rows: [handoff] } });
  const next = new URL(screen.getByRole('link', {name: '다음'}).getAttribute('href')!, location.origin);
  expect(next.searchParams.get('month')).toBe('');
});
