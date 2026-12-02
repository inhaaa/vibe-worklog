// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { HomeBirthdayCalendar } from './HomeBirthdayCalendar';

afterEach(cleanup);

it('일요일부터 토요일 순서로 날짜를 올바른 주에 놓고 월 밖 칸은 비운다', () => {
  render(<HomeBirthdayCalendar date="2025-12-03" birthdays={[]} />);
  const table = within(screen.getByRole('table', { name: '12월 생일 달력' }));
  expect(table.getAllByRole('columnheader').map(cell => cell.textContent)).toEqual(['일', '월', '화', '수', '목', '금', '토']);
  const [, first, ...rest] = table.getAllByRole('row');
  expect(within(first).getAllByRole('cell').map(cell => cell.textContent)).toEqual(['', '1', '2', '3', '4', '5', '6']);
  expect(within(rest.at(-1)!).getAllByRole('cell').map(cell => cell.textContent)).toEqual(['28', '29', '30', '31', '', '', '']);
  const today = table.getByRole('button', { name: '12월 3일' });
  expect(today.getAttribute('aria-current')).toBe('date');
  expect(today.getAttribute('aria-pressed')).toBe('true');
  expect(table.getAllByRole('button')).toHaveLength(31);
  expect(screen.getByText('이번 달에 등록된 생일이 없습니다.')).toBeTruthy();
});

it('오늘을 기본으로 선택하고 선택한 날짜의 생일자만 보여 준다', () => {
  render(<HomeBirthdayCalendar date="2026-12-05" birthdays={[
    { date: '12-08', employeeName: '가상 직원 다' }, { date: '12-05', employeeName: '가상 직원 가' },
    { date: '12-05', employeeName: '가상 직원 나' },
  ]} />);
  const calendar = within(screen.getByRole('table', { name: '12월 생일 달력' }));
  const today = calendar.getByRole('button', { name: '12월 5일, 생일 2명' });
  const later = calendar.getByRole('button', { name: '12월 8일, 생일 1명' });
  expect(today.getAttribute('aria-pressed')).toBe('true');
  expect(calendar.queryByText(/가상 직원/)).toBeNull();
  const names = () => within(screen.getByRole('list', { name: '생일자 목록' })).getAllByRole('listitem').map(item => item.textContent);
  expect(names()).toEqual(['가상 직원 가', '가상 직원 나']);
  expect(screen.getByRole('heading', { name: '12월 5일' })).toBeTruthy();
  expect(screen.queryByText('오늘 생일')).toBeNull();

  fireEvent.click(later);
  expect(later.getAttribute('aria-pressed')).toBe('true');
  expect(today.getAttribute('aria-pressed')).toBe('false');
  expect(today.getAttribute('aria-current')).toBe('date');
  expect(screen.getByRole('heading', { name: '12월 8일' })).toBeTruthy();
  expect(names()).toEqual(['가상 직원 다']);
});

it('달력에서 한 날짜만 탭에 포함하고 화살표와 Home·End로 해당 날짜로 이동한다', () => {
  render(<HomeBirthdayCalendar date="2026-12-05" birthdays={[{ date: '12-05', employeeName: '가상 직원' }]} />);
  const calendar = within(screen.getByRole('table'));
  const selected = calendar.getByRole('button', { name: '12월 5일, 생일 1명' });
  const tabStops = () => calendar.getAllByRole('button').filter(button => button.tabIndex === 0);
  expect(tabStops()).toEqual([selected]);

  fireEvent.keyDown(selected, { key: 'ArrowRight' });
  const nextDay = calendar.getByRole('button', { name: '12월 6일' });
  expect(document.activeElement).toBe(nextDay);
  expect(tabStops()).toEqual([nextDay]);
  expect(screen.getByText('이 날짜에는 생일인 사람이 없습니다.')).toBeTruthy();
  expect(screen.queryByRole('list', { name: '생일자 목록' })).toBeNull();

  fireEvent.keyDown(nextDay, { key: 'End' });
  const saturday = calendar.getByRole('button', { name: '12월 12일' });
  expect(document.activeElement).toBe(saturday);
  fireEvent.keyDown(saturday, { key: 'Home' });
  expect(document.activeElement).toBe(nextDay);
});

it('같은 날 데이터가 갱신되면 선택을 유지하고 오늘이 바뀌면 새 날짜를 선택한다', () => {
  const birthdays = [{ date: '12-05', employeeName: '가상 직원' }];
  const view = render(<HomeBirthdayCalendar date="2026-12-02" birthdays={birthdays} />);
  fireEvent.click(screen.getByRole('button', { name: '12월 5일, 생일 1명' }));
  view.rerender(<HomeBirthdayCalendar date="2026-12-02" birthdays={[...birthdays]} />);
  expect(screen.getByText('가상 직원')).toBeTruthy();
  view.rerender(<HomeBirthdayCalendar date="2026-12-03" birthdays={birthdays} />);
  expect(screen.getByRole('button', { name: '12월 3일' }).getAttribute('aria-pressed')).toBe('true');
  expect(screen.queryByText('가상 직원')).toBeNull();
});

it('연도가 바뀌면 이전 달 명단을 표시하지 않는다', () => {
  const birthdays = [{ date: '12-31', employeeName: '작년 직원' }, { date: '01-01', employeeName: '새해 직원' }];
  const view = render(<HomeBirthdayCalendar date="2025-12-31" birthdays={birthdays} />);
  expect(screen.getByText('작년 직원')).toBeTruthy();
  view.rerender(<HomeBirthdayCalendar date="2026-01-01" birthdays={birthdays} />);
  expect(screen.getByRole('table', { name: '1월 생일 달력' })).toBeTruthy();
  expect(screen.queryByText('작년 직원')).toBeNull();
  expect(screen.getByText('새해 직원')).toBeTruthy();
});

it('윤년에는 2월 29일을 달력에서 선택하고 평년에는 별도로 그 날짜의 생일을 열 수 있다', () => {
  const birthdays = [{ date: '02-29', employeeName: '윤일 직원' }];
  const view = render(<HomeBirthdayCalendar date="2024-02-29" birthdays={birthdays} />);
  expect(within(screen.getByRole('table')).getByRole('button', { name: '2월 29일, 생일 1명' }).getAttribute('aria-current')).toBe('date');
  expect(screen.getByText('윤일 직원')).toBeTruthy();
  view.rerender(<HomeBirthdayCalendar date="2026-02-01" birthdays={birthdays} />);
  expect(within(screen.getByRole('table')).queryByText('29')).toBeNull();
  expect(screen.queryByText('윤일 직원')).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '2월 29일 생일' }));
  expect(screen.getByRole('heading', { name: '2월 29일' })).toBeTruthy();
  expect(screen.getByText('윤일 직원')).toBeTruthy();
});
