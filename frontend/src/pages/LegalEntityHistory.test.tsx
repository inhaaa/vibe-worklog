// @vitest-environment jsdom
import { cleanup, render, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { LegalEntityHistory } from './LegalEntityHistory';
import type { LegalEntityHistoryModel } from './LegalEntityHistory';

afterEach(cleanup);

it('저장된 이력을 최신 순서로 표시하고 변경 일시를 서울 시각으로 보여 준다', () => {
  const history: LegalEntityHistoryModel = { page: 1, hasNext: false, rows: [
    { id: 'change-2', occurredAt: '2026-12-03T18:15:00Z', type: 'UPDATED', name: '현재 법인',
      businessNumber: '123-45-67890', representativeName: '합성 대표', actorName: '합성 담당자', reason: '법인명 변경' },
    { id: 'change-1', occurredAt: '2026-12-01T07:10:01Z', type: 'REGISTERED', name: '최초 법인',
      businessNumber: null, representativeName: null, actorName: null, reason: '최초 등록' },
  ] };

  const view = render(<LegalEntityHistory history={history} />);
  expect(view.getByRole('heading', { name: '법인 히스토리' })).toBeTruthy();
  const table = view.getByRole('table');
  const [, current, original] = within(table).getAllByRole('row');
  expect(within(current).getAllByRole('cell').map(cell => cell.textContent)).toEqual([
    '2026-12-04 03:15:00', '수정', '현재 법인', '123-45-67890', '합성 대표', '합성 담당자', '법인명 변경',
  ]);
  expect(current.querySelector('time')?.dateTime).toBe('2026-12-03T18:15:00Z');
  expect(within(original).getAllByRole('cell').map(cell => cell.textContent)).toEqual([
    '2026-12-01 16:10:01', '등록', '최초 법인', '—', '—', '—', '최초 등록',
  ]);
});

it('이력이 없으면 빈 상태를, 다른 페이지가 있으면 이전과 다음 링크를 표시한다', () => {
  const view = render(<LegalEntityHistory history={{ rows: [], page: 1, hasNext: false }} />);
  expect(view.getByText('아직 법인 변경 이력이 없습니다.')).toBeTruthy();
  expect(view.queryByRole('navigation', { name: '법인 히스토리 페이지' })).toBeNull();

  view.rerender(<LegalEntityHistory history={{ rows: [], page: 2, hasNext: true }} />);
  const pager = within(view.getByRole('navigation', { name: '법인 히스토리 페이지' }));
  expect(pager.getByText('2페이지').getAttribute('aria-current')).toBe('page');
  expect(pager.getByRole('link', { name: '이전' }).getAttribute('href')).toBe('/admin/legal-entity?historyPage=1');
  expect(pager.getByRole('link', { name: '다음' }).getAttribute('href')).toBe('/admin/legal-entity?historyPage=3');
});
