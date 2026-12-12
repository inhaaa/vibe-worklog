// @vitest-environment jsdom
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { CsrfContext } from '../ui';
import { EmployeeAppointmentPage } from './EmployeeAppointmentPage';

const csrf = { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };
const employee = { id: 'employee', employeeNo: '26001', displayName: '합성 사원', version: 3 };
const employeeAppointment = {
  type: 'JOB_CHANGE', q: '합성', today: '2026-12-02', employee, employees: [employee], personnelVersion: 7, publicDemo: false,
  appointmentTypes: [{ code: 'JOB_CHANGE', label: '직무변경', version: 1, fields: { jobName: 'REQUIRED', gradeName: 'OPTIONAL' } }],
  organizations: [{ id: 'org', code: 'DEV', name: '개발팀', version: 2 }],
  personnelCodes: { gradeName: [{ code: 'G', name: '선임' }], jobName: [{ code: 'J', name: '개발' }] },
  confirmed: [{ id: 'old', employeeName: '합성 사원', type: 'JOB_CHANGE', effectiveOn: '2026-11-01', reason: '기존 발령' }],
};
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('취소 가능한 최신 발령을 선택해 같은 명령으로 재시도하고 이력을 남긴다', async () => {
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable: true,
    value: function (this: HTMLDialogElement) { this.open = true; } });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable: true,
    value: function (this: HTMLDialogElement) { this.open = false; } });
  const fetcher = vi.fn<typeof fetch>()
    .mockResolvedValueOnce(new Response('{"message":"다시 확인해 주세요."}', { status: 503 }))
    .mockResolvedValueOnce(new Response('{"id":"latest"}'));
  vi.stubGlobal('fetch', fetcher);
  const reload = vi.fn();
  const old = employeeAppointment.confirmed[0];
  const data = { employeeAppointment: { ...employeeAppointment, confirmed: [
    { ...old, id: 'latest', effectiveOn: '2026-12-02', cancelAllowed: true }, old,
  ] } };
  const view = render(<CsrfContext value={csrf}><EmployeeAppointmentPage data={data} reload={reload} /></CsrfContext>);
  const recent = within(view.getByRole('region', { name: '최근 재직자 발령' }));
  for (const name of ['조직', '직급', '직책', '직무', '비고', '취소 비고', '상태', '관리']) {
    expect(recent.getByRole('columnheader', { name })).toBeTruthy();
  }
  expect(recent.getAllByRole('button', { name: /확정 취소/ })).toHaveLength(1);
  fireEvent.click(recent.getByRole('button', { name: /합성 사원.*2026-12-02.*확정 취소/ }));
  const modal = within(view.getByRole('dialog'));
  const note = modal.getByLabelText('비고');
  expect(note).toHaveProperty('required', false);
  const submit = modal.getByRole('button', { name: '확정 취소' });
  fireEvent.click(submit);
  await modal.findByText('다시 확인해 주세요.');
  fireEvent.click(submit);
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
  expect(fetcher.mock.calls[0][0]).toBe('/admin/employees/appointments/new/cancel');
  const payload = JSON.parse(String(fetcher.mock.calls[0][1]?.body));
  expect(payload).toMatchObject({ appointmentId: 'latest', reason: '' });
  expect(payload.commandId).toBeTruthy();
  expect(JSON.parse(String(fetcher.mock.calls[1][1]?.body))).toEqual(payload);
  expect(recent.getByRole('cell', { name: '확정 취소' })).toBeTruthy();
  expect(recent.queryByRole('button', { name: /확정 취소/ })).toBeNull();
});

it('조회조건을 유지한 사원 행으로 오른쪽 발령 입력을 연다', () => {
  const view = render(<EmployeeAppointmentPage data={{ employeeAppointment: {
    ...employeeAppointment, employees: [employee, { ...employee, id: 'other', employeeNo: '26002', displayName: '다른 합성 사원' }],
  } }} />);
  const filters = view.getByRole('search', { name: '발령 대상 사원 검색' });
  expect(filters.closest('.t-onboarding-workspace')).toBeNull();
  expect(within(filters).queryByLabelText('대상 사원')).toBeNull();
  const roster = view.getByRole('region', { name: '조회 사원 목록' });
  expect(within(roster).getByRole('link', { name: '합성 사원' }).getAttribute('aria-current')).toBe('page');
  const link = within(roster).getByRole('link', { name: '다른 합성 사원' }) as HTMLAnchorElement;
  const url = new URL(link.href);
  expect(url.pathname).toBe('/admin/employees/appointments/new');
  expect(Object.fromEntries(url.searchParams)).toEqual({ type: 'JOB_CHANGE', employeeId: 'other', q: '합성' });
  expect(url.hash).toBe('#employee-appointment-editor');
  const activate = vi.fn((event: MouseEvent) => event.preventDefault());
  link.addEventListener('click', activate);
  fireEvent.click(within(roster).getByRole('cell', { name: '26002' }));
  expect(activate).toHaveBeenCalledOnce();
  expect(view.getByRole('region', { name: '최근 재직자 발령' }).parentElement).toBe(roster.parentElement);
  expect(view.getByRole('region', { name: '재직자 발령 입력' }).id).toBe('employee-appointment-editor');
});

it.each(['', '합성 비고'])('재직자 발령의 비고를 선택 입력하고 직무 변경은 오늘 적용한다 (%s)', async reason => {
  const fetcher = vi.fn<typeof fetch>().mockResolvedValue(new Response('{"id":"new"}'));
  const reload = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  const view = render(<CsrfContext value={csrf}><EmployeeAppointmentPage data={{ employeeAppointment }} reload={reload} /></CsrfContext>);
  expect(view.getByText('기존 발령')).toBeTruthy();
  expect(view.getByRole('columnheader', { name: '비고' })).toBeTruthy();
  expect(view.queryByLabelText('소속')).toBeNull();
  expect(view.getByLabelText('직무')).toHaveProperty('required', true);
  expect(view.getByLabelText('직무').closest('.wl-form-table')?.getAttribute('data-columns')).toBe('2');
  expect(view.getByLabelText('직급')).toHaveProperty('required', false);
  fireEvent.change(view.getByLabelText('직무'), { target: { value: '개발' } });
  expect(view.getByLabelText('적용일')).toHaveProperty('max', '2026-12-02');
  const note = view.getByLabelText('비고');
  expect(note).toHaveProperty('required', false);
  fireEvent.change(note, { target: { value: reason } });
  fireEvent.click(view.getByRole('button', { name: '발령 확정' }));
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
  expect(fetcher.mock.calls[0][0]).toBe('/admin/employees/appointments/new');
  expect(JSON.parse(String(fetcher.mock.calls[0][1]?.body))).toMatchObject({
    employeeId: 'employee', type: 'JOB_CHANGE', expectedVersion: 3, expectedPersonnelVersion: 7,
    effectiveOn: '2026-12-02', jobName: '개발', reason,
  });
  expect(JSON.parse(String(fetcher.mock.calls[0][1]?.body))).not.toHaveProperty('organizationId');
});
it('비활성 발령구분은 원래 코드로 표시한다', () => {
  const record = { ...employeeAppointment.confirmed[0], type: 'constructor' };
  const view = render(<EmployeeAppointmentPage data={{ employeeAppointment: { ...employeeAppointment, confirmed: [record] } }} />);
  expect(view.getByRole('cell', { name: record.type })).toBeTruthy();
});
