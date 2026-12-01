// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { WorkflowPages } from './WorkflowPages';

afterEach(cleanup);

const csrf = { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };

it('선택근무의 기간 목록에서 선택 가능 시간과 실제 기록을 구분한다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{ attendancePeriod: {
    today: '2026-11-17', from: '2026-11-01', to: '2026-11-17', missingOnly: false,
    rows: [{ workDate: '2026-11-16', scheduleKind: 'WORKDAY', workMode: 'SELECTIVE', startTime: '07:00', endTime: '22:00',
      inAt: null, outAt: null, recordStatus: 'NONE', workStatus: 'ABSENT', actualWorkMillis: null }],
  } }} />);
  const sheet = screen.getByRole('region', { name: '기간별 출퇴근 표' });
  expect(sheet.tabIndex).toBe(0);
  expect(within(sheet).getByRole('cell', { name: '선택 가능 07:00 ~ 22:00' })).toBeTruthy();
});

it('보이는 기간과 누락 조건을 URL에 유지하고 날짜 상세와 정정을 연다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{
    attendancePeriod: {
      today: '2026-11-17', from: '2026-10-01', to: '2026-10-31', missingOnly: true,
      rows: [{ workDate: '2026-10-26', scheduleKind: 'WORKDAY', startTime: '09:00:00', endTime: '18:00:00',
        inAt: '2026-10-26T00:00:00.543Z', outAt: null, recordStatus: 'MISSING', corrected: false,
        pendingCorrection: false, workStatus: 'PENDING', actualWorkMillis: null, correctionSuggested: true }],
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
  expect(screen.getByRole('link', { name: /정정 신청/ }).getAttribute('href')).toBe('/me/requests/correction?date=2026-10-26');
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

it('고른 시작일과 종료일을 수동 GET 조회에 제출한다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{
    attendancePeriod: { today: '2026-11-17', from: '2026-11-11', to: '2026-11-17', missingOnly: false, rows: [] },
  }} />);
  const start = screen.getByLabelText('시작일');
  fireEvent.change(start, { target: { value: '2026-12-01' } });
  fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-12-31' } });
  const form = start.closest('form')!;
  expect(form.getAttribute('action')).toBe('/me/attendance');
  expect(form.method).toBe('get');
  expect(form.checkValidity()).toBe(true);
  expect(Object.fromEntries(new FormData(form))).toEqual({ view: 'period', from: '2026-12-01', to: '2026-12-31' });
});

it('미래 근무일은 예정 시간만 표시하고 출퇴근 상태를 비워 둔다', () => {
  render(<WorkflowPages page="clock/period" csrf={csrf} reload={() => {}} data={{ attendancePeriod: {
    today: '2026-11-17', from: '2026-11-17', to: '2026-11-18', missingOnly: false,
    rows: [{ workDate: '2026-11-18', scheduleKind: 'WORKDAY', startTime: '09:00', endTime: '18:00',
      inAt: null, outAt: null, recordStatus: 'NONE', workStatus: 'ABSENT', actualWorkMillis: null }],
  } }} />);
  const row = screen.getByRole('rowheader', { name: '2026-11-18' }).closest('tr')!;
  expect(within(row).getByText('09:00 ~ 18:00')).toBeTruthy();
  expect(within(row).queryByText('기록 없음')).toBeNull();
  expect(within(row).getAllByRole('cell', { name: '-' })).toHaveLength(5);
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
