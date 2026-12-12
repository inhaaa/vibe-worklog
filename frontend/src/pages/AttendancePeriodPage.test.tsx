// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { App } from '../App';
import type { AttendancePeriod } from './AttendancePeriodPage';
import { WorkflowPages } from './WorkflowPages';

afterEach(cleanup);

const csrf = { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };

it('기간 조회 주소의 화면·브라우저·업무 탭 제목은 출퇴근 기록이다', () => {
  history.replaceState(null, '', '/me/attendance?view=period&from=2026-11-01&to=2026-11-17');
  try {
    render(<App initial={{ page: 'clock/period', csrf, data: {
      workspacePrincipal: { roles: ['EMPLOYEE'] },
      attendancePeriod: { today: '2026-11-17', from: '2026-11-01', to: '2026-11-17', missingOnly: false, rows: [] },
    } }} />);
    expect(screen.getByRole('heading', { level: 1, name: '출퇴근 기록' })).toBeTruthy();
    expect(document.title).toBe('출퇴근 기록 · WorkLog');
    expect(within(screen.getByRole('navigation', { name: '열린 업무 탭' })).getByRole('link', { name: '출퇴근 기록 탭' })).toBeTruthy();
  } finally {
    history.replaceState(null, '', '/');
  }
});

it('예정 일정과 기록 상태에 각각 업무 의미를 유지하는 배지를 표시한다', () => {
  type Row = AttendancePeriod['rows'][number];
  const examples = [
    { day: '2026-11-14', schedule: 'WORKDAY', scheduleText: '근무일', kind: 'work', status: 'INVALID', statusText: '확인 필요', statusClass: 't-tag amber' },
    { day: '2026-11-15', schedule: 'NON_WORKDAY', scheduleText: '휴일', kind: 'off', status: 'NONE', statusText: '기록 없음', statusClass: 't-tag' },
    { day: '2026-11-16', schedule: 'APPROVED_LEAVE', scheduleText: '연차', kind: 'leave', status: 'NONE', statusText: '기록 없음', statusClass: 't-tag', leave: [{ leavePart:'FULL' }] },
    { day: '2026-11-17', schedule: 'CALENDAR_UNKNOWN', scheduleText: '캘린더 미확인', kind: 'unknown', status: 'NONE', statusText: '기록 없음', statusClass: 't-tag' },
    { day: '2026-11-18', schedule: 'WORKDAY', scheduleText: '근무일', kind: 'work', status: 'PRESENT', statusText: '출퇴근 기록 있음', statusClass: 't-tag green' },
    { day: '2026-11-19', schedule: 'WORKDAY', scheduleText: '근무일', kind: 'work', status: 'MISSING', statusText: '출퇴근 누락', statusClass: 't-tag amber' },
    { day: '2026-11-20', schedule: 'WORKDAY', scheduleText: '근무일', kind: 'work', status: 'IN_PROGRESS', statusText: '근무 중', statusClass: 't-tag blue' },
    { day: '2026-11-21', schedule: 'WORKDAY', scheduleText: '오후 반차', kind: 'leave', status: 'MISSING', statusText: '출퇴근 누락', statusClass: 't-tag amber', leave: [{ leavePart:'PM' }] },
    { day: '2026-11-22', schedule: 'WORKDAY', scheduleText: '반반차', kind: 'leave', status: 'PRESENT', statusText: '출퇴근 기록 있음', statusClass: 't-tag green', leave: [{ leavePart:'FULL', companyLeaveName:'반반차' }] },
    { day: '2026-11-23', schedule: 'HOLIDAY', scheduleText: '휴일', kind: 'off', status: 'NONE', statusText: '기록 없음', statusClass: 't-tag' },
  ] as const;
  const rows: Row[] = examples.map(example => ({
    workDate: example.day, scheduleKind: example.schedule, startTime: '09:00', endTime: '18:00',
    effectiveLeave: 'leave' in example ? [...example.leave] : [],
    inAt: null, outAt: null, recordStatus: example.status, corrected: example.day === '2026-11-18', pendingCorrection: example.status === 'INVALID',
    workStatus: 'ABSENT', actualWorkMillis: null, correctionSuggested: false,
  }));
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{ attendancePeriod: {
    today: '2026-11-23', from: '2026-11-14', to: '2026-11-23', missingOnly: false, rows,
  } }} />);
  for (const example of examples) {
    const row = within(screen.getByRole('rowheader', { name: example.day }).closest('tr')!);
    expect(row.getByText(example.scheduleText).getAttribute('data-schedule-kind')).toBe(example.kind);
    expect(row.getByText(example.statusText).className).toBe(example.statusClass);
    expect(row.queryByRole('link', { name:/정정 신청/ })).toBeNull();
  }
  expect(screen.getByText('정정 반영').className).toBe('t-tag blue');
  expect(screen.getByText('정정 대기').className).toBe('t-tag amber');
});

it('선택근무의 기간 목록에서 선택 가능 시간과 실제 기록을 구분한다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{ attendancePeriod: {
    today: '2026-11-17', from: '2026-11-01', to: '2026-11-17', missingOnly: false,
    rows: [{ workDate: '2026-11-16', scheduleKind: 'WORKDAY', workMode: 'SELECTIVE', startTime: '07:00', endTime: '22:00',
      inAt: null, outAt: null, recordStatus: 'NONE', workStatus: 'ABSENT', actualWorkMillis: null }],
  } }} />);
  const sheet = screen.getByRole('region', { name: '기간별 출퇴근 표' });
  expect(sheet.tabIndex).toBe(0);
  for (const title of ['예정 시작','예정 종료','정정 상태']) expect(within(sheet).getByRole('columnheader',{name:title})).toBeTruthy();
  for (const value of ['선택 가능','07:00','22:00']) expect(within(sheet).getByRole('cell',{name:value})).toBeTruthy();
});

it('보이는 기간과 누락 조건을 URL에 유지하고 날짜 상세와 정정을 연다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{
    attendancePeriod: {
      today: '2026-11-17', from: '2026-10-01', to: '2026-10-31', missingOnly: true,
      rows: [{ workDate: '2026-10-26', scheduleKind: 'WORKDAY', startTime: '09:00:00', endTime: '18:00:00',
        inAt: '2026-10-26T00:00:00.543Z', outAt: null, recordStatus: 'MISSING', corrected: false,
        pendingCorrection: false, workStatus: 'PENDING', actualWorkMillis: null, correctionSuggested: true },
      { workDate: '2026-10-27', scheduleKind: 'WORKDAY', inAt: null, outAt: null,
        recordStatus: 'INVALID', workStatus: 'ABSENT', actualWorkMillis: null, correctionSuggested: true }],
    },
  }} />);

  expect(screen.getByRole('link', { name: '오늘' }).getAttribute('href'))
    .toBe('/me/attendance?view=period&from=2026-10-01&to=2026-10-01&missingOnly=true');
  expect(screen.getByRole('link', { name: '일주일' }).getAttribute('href'))
    .toBe('/me/attendance?view=period&from=2026-10-01&to=2026-10-07&missingOnly=true');
  expect((screen.getByLabelText('시작일') as HTMLInputElement).value).toBe('2026-10-01');
  expect((screen.getByLabelText('종료일') as HTMLInputElement).value).toBe('2026-10-31');
  expect((screen.getByRole('checkbox', { name: '출퇴근 누락만' }) as HTMLInputElement).checked).toBe(true);
  expect(screen.getByRole('link', { name: '2026-10-26' }).getAttribute('href')).toBe('/me/attendance?date=2026-10-26');
  const correctionLink = screen.getByRole('link', { name: /2026-10-26 출퇴근 누락.*정정 신청/ });
  expect(correctionLink.getAttribute('href')).toBe('/me/requests/apply?kind=ATTENDANCE_CORRECTION&date=2026-10-26&year=2026');
  expect(correctionLink.textContent).toBe('출퇴근 누락');
  expect(screen.getByRole('link', { name: /2026-10-27 확인 필요.*정정 신청/ }).textContent).toBe('확인 필요');
  expect(screen.queryByText('정정 신청')).toBeNull();
  expect(screen.getByText('09:00:00')).toBeTruthy();
  expect(screen.getByText('확인 전')).toBeTruthy();
  expect(screen.queryByRole('button', { name: '출근 기록' })).toBeNull();
});

it('빈 누락 결과를 알리고 오늘 상세를 여는 링크를 제공한다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{
    attendancePeriod: { today: '2026-11-17', from: '2026-08-18', to: '2026-11-17', missingOnly: true, rows: [] },
  }} />);
  expect(screen.getByText('선택한 기간에 출퇴근 누락이 없습니다.')).toBeTruthy();
  expect(screen.getByRole('link', { name: '오늘 기록' }).getAttribute('href')).toBe('/me/attendance');
});

it('빠른 조회는 편집 중인 시작일과 누락 조건을 사용하고 미래 종료일을 유지한다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{
    attendancePeriod: { today: '2026-11-17', from: '2026-08-18', to: '2026-11-17', missingOnly: false, rows: [] },
  }} />);
  const filter = screen.getByRole('checkbox', { name: '출퇴근 누락만' });
  const start = screen.getByLabelText('시작일');
  const oneWeek = screen.getByRole('link', { name: '일주일' });
  const oneMonth = screen.getByRole('link', { name: '한달' });
  const today = screen.getByRole('link', { name: '오늘' });

  fireEvent.change(start, { target: { value: '2026-01-31' } });
  fireEvent.click(filter);
  expect(oneWeek.getAttribute('href')).toBe('/me/attendance?view=period&from=2026-01-31&to=2026-02-06&missingOnly=true');
  expect(oneMonth.getAttribute('href')).toBe('/me/attendance?view=period&from=2026-01-31&to=2026-02-28&missingOnly=true');
  expect(today.getAttribute('href')).toBe('/me/attendance?view=period&from=2026-01-31&to=2026-01-31&missingOnly=true');
  fireEvent.change(start, { target: { value: '2026-12-01' } });
  fireEvent.click(filter);
  expect(today.getAttribute('href')).toBe('/me/attendance?view=period&from=2026-12-01&to=2026-12-01');
  expect(oneWeek.getAttribute('href')).toBe('/me/attendance?view=period&from=2026-12-01&to=2026-12-07');
  expect(oneMonth.getAttribute('href')).toBe('/me/attendance?view=period&from=2026-12-01&to=2026-12-31');
  fireEvent.change(start, { target: { value: '' } });
  expect(today.hasAttribute('href')).toBe(false);
  expect(oneWeek.hasAttribute('href')).toBe(false);
  expect(oneMonth.hasAttribute('href')).toBe(false);
});

it('고른 시작일과 종료일이 모두 유효하면 기간을 한 번 자동 조회한다', async () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{
    attendancePeriod: { today: '2026-11-17', from: '2026-11-11', to: '2026-11-17', missingOnly: false, rows: [] },
  }} />);
  const start = screen.getByLabelText('시작일');
  const form = start.closest('form')!;
  const submitted: FormData[] = [];
  form.addEventListener('submit', event => {
    event.preventDefault();
    submitted.push(new FormData(form));
  });
  fireEvent.change(start, { target: { value: '2026-12-01' } });
  fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-12-31' } });
  await Promise.resolve();
  expect(form.getAttribute('action')).toBe('/me/attendance');
  expect(form.method).toBe('get');
  expect(form.checkValidity()).toBe(true);
  expect(submitted.map(data => Object.fromEntries(data))).toEqual([{ view: 'period', from: '2026-12-01', to: '2026-12-31' }]);
});

it('미래 근무일은 예정 시간만 표시하고 출퇴근 상태를 비워 둔다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{ attendancePeriod: {
    today: '2026-11-17', from: '2026-11-17', to: '2026-11-18', missingOnly: false,
    rows: [{ workDate: '2026-11-18', scheduleKind: 'WORKDAY', startTime: '09:00', endTime: '18:00',
      inAt: null, outAt: null, recordStatus: 'NONE', workStatus: 'ABSENT', actualWorkMillis: null }],
  } }} />);
  const row = screen.getByRole('rowheader', { name: '2026-11-18' }).closest('tr')!;
  expect(within(row).getByText('09:00')).toBeTruthy();
  expect(within(row).getByText('18:00')).toBeTruthy();
  expect(within(row).queryByText('기록 없음')).toBeNull();
  expect(within(row).getAllByRole('cell', { name: '-' })).toHaveLength(6);
});

it('근태 열에 서버가 정한 문구를 보이고 판정이 없으면 대시를 보인다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{ attendancePeriod: {
    today: '2026-11-17', from: '2026-11-16', to: '2026-11-17', missingOnly: false,
    rows: [
      { workDate: '2026-11-17', scheduleKind: 'WORKDAY', startTime: '09:00', endTime: '18:00', inAt: null, outAt: null,
        recordStatus: 'NONE', workStatus: 'ABSENT', actualWorkMillis: null, attendanceLabel: null },
      { workDate: '2026-11-16', scheduleKind: 'WORKDAY', startTime: '09:00', endTime: '18:00', inAt: null, outAt: null,
        recordStatus: 'PRESENT', workStatus: 'AVAILABLE', actualWorkMillis: 0, attendanceLabel: '지각 7분' },
    ],
  } }} />);
  expect(screen.getByRole('columnheader', { name: '근태' })).toBeTruthy();
  expect(screen.getByText('지각 7분').className).toContain('t-tag amber');
  expect(screen.getAllByRole('cell').filter(cell => cell.getAttribute('data-label') === '근태').map(cell => cell.textContent))
    .toEqual(['-', '지각 7분']);
});
