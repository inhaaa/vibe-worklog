import { describe, expect, it } from 'vitest';
import { dayClass, formatMinutes, pendingRequests, plannedMinutes, tally, weekOf, type SummaryDay } from './scheduleSummary';

const work = { workday: true, startTime: '09:00', endTime: '18:00', breaks: [{ startTime: '12:00', endTime: '13:00' }] };
const rest = { workday: false, startTime: null, endTime: null, breaks: [] };
function day(date: string, changes: Partial<SummaryDay['snapshot']> = {}, requests: SummaryDay['requests'] = []): SummaryDay {
  const weekday = new Date(`${date}T00:00:00Z`).getUTCDay();
  const workday = weekday !== 0 && weekday !== 6;
  return { snapshot: { workDate: date, dayKind: workday ? 'WORKDAY' : 'NON_WORKDAY', schedule: workday ? work : rest, ...changes }, requests };
}
const request = (id: string, tone: string, effectiveLeave = false) => ({ request: { id }, tone, effectiveLeave });
const november = Array.from({ length: 30 }, (_, index) => day(`2026-11-${String(index + 1).padStart(2, '0')}`));

describe('내 근무 일정 요약 계산', () => {
  it('상태가 유효한 반차만 합산하고 한 반차의 예정 시간은 근무조 기준으로 남긴다', () => {
    const am = { request: { id: 'a', leavePart: 'AM' as const }, effectiveLeave: true, tone: 'green' };
    const pm = { request: { id: 'p', leavePart: 'PM' as const }, effectiveLeave: true, tone: 'green' };
    const date = '2026-11-10';
    const single = day(date, {}, [am, { ...pm, effectiveLeave: false }]);
    expect(dayClass(single)).toBe('work');
    expect(tally([single])).toMatchObject({ workDays: 1, leaveDays: 0.5, workMinutes: 480 });
    expect(tally([day(date, {}, [am, pm])])).toMatchObject({ workDays: 0, leaveDays: 1, workMinutes: 0 });
  });
  it('하루를 승인 연차·미배정/미확인·비근로일/휴일·예정 근무 순으로 하나만 분류하고 예정 휴게를 뺀다', () => {
    expect(dayClass(day('2026-11-10'))).toBe('work');
    expect(plannedMinutes(day('2026-11-10'))).toBe(480);
    expect(dayClass(day('2026-11-10', {}, [request('r-1', 'green', true)]))).toBe('leave');
    expect(dayClass(day('2026-11-10', { dayKind: 'HOLIDAY' }))).toBe('off');
    expect(dayClass(day('2026-11-14'))).toBe('off');
    expect(dayClass(day('2026-11-19', { schedule: null, dayKind: 'UNCONFIRMED' }))).toBe('unknown');
    expect(dayClass(day('2026-11-18', { dayKind: 'UNCONFIRMED' }))).toBe('unknown');
    expect(plannedMinutes(day('2026-11-19', { schedule: null }))).toBe(0);
    expect(plannedMinutes(day('2026-11-10', { schedule: { ...work, startTime: '09:00:00.000', endTime: '18:30:00' } }))).toBe(510);
  });

  it('미배정: 일정이 없거나 미확인인 날은 0시간 근무로 세지 않고 따로 센다', () => {
    const days = [day('2026-11-16'), day('2026-11-17', { schedule: null }), day('2026-11-18', { dayKind: 'UNCONFIRMED' })];
    expect(tally(days)).toEqual({ workDays: 1, workMinutes: 480, leaveDays: 0, offDays: 0, unknownDays: 2 });
  });

  it('예정 근무와 휴게의 초·밀리초를 차감한 뒤 시·분으로 표시한다', () => {
    const scheduled = day('2026-11-16', { schedule: {
      ...work, startTime: '09:00:59.9', endTime: '18:00:00.100',
      breaks: [{ startTime: '12:00:00.20', endTime: '13:00:00.900' }],
    } });
    expect(plannedMinutes(scheduled)).toBe(28_739_500 / 60_000);
    expect(formatMinutes(plannedMinutes(scheduled))).toBe('7:58');
  });

  it('서로 다른 날의 초미만 시간도 합산한 뒤 월·주 요약을 표시한다', () => {
    const days = [
      day('2026-11-16', { schedule: { ...work, startTime: '09:00:00', endTime: '09:00:59.800', breaks: [] } }),
      day('2026-11-17', { schedule: { ...work, startTime: '09:00:00', endTime: '09:00:00.300', breaks: [] } }),
    ];
    for (const period of [days, weekOf(days, '2026-11-16').days]) {
      const summary = tally(period);
      expect(summary.workMinutes).toBe(60_100 / 60_000);
      expect(formatMinutes(summary.workMinutes)).toBe('0:01');
    }
  });

  it('시·분 표시는 합산값의 분 미만만 내리고 올림하지 않는다', () => {
    expect(formatMinutes(59_999 / 60_000)).toBe('0:00');
    expect(formatMinutes(60_001 / 60_000)).toBe('0:01');
    expect(formatMinutes(3_599_999 / 60_000)).toBe('0:59');
    expect(formatMinutes(3_600_000 / 60_000)).toBe('1:00');
  });

  it('주 경계: 선택한 날짜가 속한 일요일~토요일을 고른다', () => {
    const week = weekOf(november, '2026-11-12');
    expect([week.from, week.to, week.days.length, week.partial]).toEqual(['2026-11-08', '2026-11-14', 7, false]);
    expect(tally(week.days)).toEqual({ workDays: 5, workMinutes: 2400, leaveDays: 0, offDays: 2, unknownDays: 0 });
    expect(weekOf(november, '2026-11-14').from).toBe('2026-11-08');
    expect(weekOf(november, '2026-11-15').from).toBe('2026-11-15');
  });

  it('월 경계: 앞뒤 달에 걸친 주는 이번 달 날짜만 집계하고 걸쳤다고 알린다', () => {
    const first = weekOf([day('2026-12-01')], '2026-12-01');
    expect([first.from, first.to, first.days.map(entry => entry.snapshot.workDate), first.partial])
      .toEqual(['2026-11-29', '2026-12-05', ['2026-12-01'], true]);
    const last = weekOf(november, '2026-11-30');
    expect([last.from, last.to, last.days.map(entry => entry.snapshot.workDate), last.partial])
      .toEqual(['2026-11-29', '2026-12-05', ['2026-11-29', '2026-11-30'], true]);
    expect(tally(last.days).workDays).toBe(1);
  });

  it('검토 중 신청은 여러 날에 걸쳐도 한 번만 세고 처음 나온 날짜 순으로 둔다', () => {
    const days = [day('2026-11-17', {}, [request('r-2', 'amber')]), day('2026-11-18', {}, [request('r-2', 'amber')]),
      day('2026-11-05', {}, [request('r-1', 'amber'), request('r-3', 'green', true)])];
    expect(pendingRequests(days).map(entry => [entry.item.request.id, entry.date])).toEqual([['r-1', '2026-11-05'], ['r-2', '2026-11-17']]);
    expect(formatMinutes(9120)).toBe('152:00');
    expect(formatMinutes(510)).toBe('8:30');
  });
});
