// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { App } from '../App';
import { DailyWorkManagementPage } from './DailyWorkManagementPage';
import type { DailyWorkManagementModel } from './DailyWorkManagementPage';

const model: DailyWorkManagementModel = {
  date: '2026-12-02', latestDate: '2026-12-03', organizationId: 'org-1',
  options: [{ id: 'org-1', code: 'DEV', name: '개발팀' }], q: '김 & 박', page: 1, hasNext: true, error: null,
  rows: [
    { employeeId: 'e-1', employeeNo: 'E01', employeeName: '김직원', organizationName: '개발팀', attendanceLabel: '정상',
      workStatus: 'NORMAL', actualWorkMillis: 28_800_000, effectiveIn: '2026-12-02T00:00:00Z', effectiveOut: '2026-12-02T09:00:00Z' },
    { employeeId: 'e-2', employeeNo: 'E02', employeeName: '박직원', organizationName: null, attendanceLabel: '근무 중',
      workStatus: 'IN_PROGRESS', actualWorkMillis: null, effectiveIn: '2026-12-02T16:05:00Z', effectiveOut: null },
  ],
};

afterEach(cleanup);

it('일근무 시트의 열과 유효 서울 시각, 확정 근무시간, 서버 페이지 번호를 표시한다', async () => {
  render(<DailyWorkManagementPage model={model} />);
  const grid = await screen.findByRole('grid', { name: '일근무현황' });
  await waitFor(() => expect(within(grid).getByRole('gridcell', { name: '51' })).toBeTruthy());
  expect(within(grid).getAllByRole('columnheader').map(cell => cell.textContent?.trim())).toEqual([
    'No', '사번', '이름', '소속', '근태', '근무시간', '출근시간', '퇴근시간', '정상여부', '수정',
  ]);
  const cell = (id: string, column: string) => grid.querySelector(`[row-id="${id}"] [col-id="${column}"]`)?.textContent;
  expect(cell('e-1', 'actualWorkMillis')).toBe('8:00');
  expect(cell('e-1', 'effectiveIn')).toBe('09:00');
  expect(cell('e-1', 'effectiveOut')).toBe('18:00');
  expect(cell('e-2', 'actualWorkMillis')).toBe('-');
  expect(cell('e-2', 'effectiveIn')).toBe('12-03 01:05');
  expect(cell('e-2', 'effectiveOut')).toBe('-');
  expect(cell('e-2', 'attendanceLabel')).toBe('');
  expect(cell('e-2', 'workStatus')).toBe('정상');
  for (const employee of model.rows) {
    const edit = within(grid).getByRole('link', { name: employee.employeeName + ' 일근무 수정' });
    expect(edit.getAttribute('href')).toBe('/admin/requests/exceptions/new?employeeId=' + employee.employeeId + '&date=' + model.date);
    expect(edit.getAttribute('aria-haspopup')).toBe('dialog');
  }
  expect(screen.getByLabelText('근무일').getAttribute('max')).toBe(model.latestDate);
  expect((screen.getByLabelText('근무일 당시 소속') as HTMLSelectElement).value).toBe('org-1');
  const next = new URL(screen.getByRole('link', { name: '다음' }).getAttribute('href')!, 'http://localhost');
  expect(next.pathname).toBe('/admin/attendance/daily');
  expect(Object.fromEntries(next.searchParams)).toEqual({ date: model.date, organizationId: 'org-1', q: model.q, page: '2' });
});

it('완료된 근태와 확정 예외 사유를 표시하고 예외가 없으면 정상으로 표시한다', async () => {
  const cases = [
    ['e-1', '정상', 'NORMAL', 28_800_000, '정상', '정상'],
    ['e-2', '확인 전', 'UNCONFIRMED', null, '', '정상'],
    ['e-3', '지각 8분', 'EXCEPTION', 28_320_000, '지각 8분', '지각'],
    ['e-4', '지각 8분', 'EXCEPTION', null, '', '정상'],
    ['e-5', '결근', 'EXCEPTION', 0, '결근', '결근'],
    ['e-6', '승인 휴가', 'NOT_JUDGED', 0, '승인 휴가', '정상'],
    ['e-7', '휴일', 'NOT_JUDGED', 0, '휴일', '정상'],
    ['e-8', '판정 제외', 'NOT_JUDGED', 12_000_000, '', '정상'],
    ['e-9', '조퇴 17분', 'EXCEPTION', 27_780_000, '조퇴 17분', '조퇴'],
    ['e-10', '지각 8분 · 조퇴 17분', 'EXCEPTION', 27_300_000, '지각 8분 · 조퇴 17분', '지각 · 조퇴'],
    ['e-11', '결근(반일)', 'EXCEPTION', 14_400_000, '결근(반일)', '결근(반일)'],
  ] as const;
  const rows = cases.map(([employeeId, attendanceLabel, workStatus, actualWorkMillis]) => ({
    ...model.rows[0], employeeId, employeeNo: employeeId, attendanceLabel, workStatus, actualWorkMillis,
  }));
  render(<DailyWorkManagementPage model={{ ...model, rows }} />);
  const grid = await screen.findByRole('grid', { name: '일근무현황' });
  await waitFor(() => {
    const cell = (id: string, column: string) => grid.querySelector(`[row-id="${id}"] [col-id="${column}"]`)?.textContent;
    for (const [id, , , , attendance, status] of cases) {
      expect(cell(id, 'attendanceLabel'), id).toBe(attendance);
      expect(cell(id, 'workStatus'), id).toBe(status);
    }
  });
});

it('조회 오류와 빈 조회 결과를 구분한다', async () => {
  const rendered = render(<DailyWorkManagementPage model={{ ...model, rows: [], error: '근무일을 확인해 주세요.' }} />);
  expect(screen.getByText('근무일을 확인해 주세요.')).toBeTruthy();
  expect(screen.queryByRole('grid')).toBeNull();
  rendered.rerender(<DailyWorkManagementPage model={{ ...model, rows: [] }} />);
  await screen.findByText('조회된 사원이 없습니다.');
});

it('목록에서 열면 담당자 수정 창을 띄우고 같은 주소로 직접 열면 독립 화면을 표시한다', async () => {
  const csrf = { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };
  const workspace = {
    workspacePrincipal: { roles: ['EMPLOYEE', 'ATTENDANCE_ADMIN'] },
    workspaceEmployee: { employeeName: '김담당', companyName: '합성회사' },
  };
  const edit = { page: 'request/correction', csrf, data: {
    ...workspace, exceptional: true, editEmployee: 'E01 김직원', monthClosed: true, day: { events: [] },
    form: { targetEmployeeId: 'e-1', workDate: model.date, requestedInAt: '', requestedOutAt: '', reason: '' },
  } };
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable: true, value: function(this: HTMLDialogElement) { this.open = true; } });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable: true, value: function(this: HTMLDialogElement) { this.open = false; } });
  const original = location.href;
  const fetch = vi.fn(async () => Response.json(edit));
  vi.stubGlobal('fetch', fetch);
  history.replaceState(null, '', '/admin/attendance/daily?date=' + model.date);
  try {
    const view = render(<App initial={{ page: 'worktime/daily-management', csrf, data: {
      ...workspace, dailyWorkManagement: model,
    } }} />);
    fireEvent.click(await screen.findByRole('link', { name: '김직원 일근무 수정' }));
    const dialog = await screen.findByRole('dialog');
    expect(fetch).toHaveBeenCalledTimes(1);
    expect(location.pathname).toBe('/admin/requests/exceptions/new');
    expect(Object.fromEntries(new URL(location.href).searchParams)).toEqual({ employeeId: 'e-1', date: model.date });
    expect(within(dialog).getByText(/E01 김직원/)).toBeTruthy();
    expect(within(dialog).getByText(/마감된 월입니다/)).toBeTruthy();
    expect(dialog.querySelector('form')).toBeNull();
    view.unmount();
    render(<App initial={edit} />);
    expect(await screen.findByText(/E01 김직원/)).toBeTruthy();
    expect(screen.queryByRole('dialog')).toBeNull();
  } finally {
    vi.unstubAllGlobals();
    history.replaceState(null, '', original);
  }
});
