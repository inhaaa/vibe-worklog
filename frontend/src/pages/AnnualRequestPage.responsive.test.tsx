// @vitest-environment jsdom
import React from 'react';
import { cleanup, render, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { AnnualRequestPage } from './AnnualRequestPage';

afterEach(cleanup);

it('연간 요약 표의 각 값은 모바일에서도 열 이름과 표 의미를 유지한다', () => {
  const view = render(<AnnualRequestPage page="request/mine" reload={() => {}} csrf={{ token: 'synthetic', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' }} data={{
    buckets: [], compose: null,
    annual: {
      year: 2026, today: '2026-11-05', asOf: '2026-11-05T00:00:00Z',
      typeId: null, status: '', page: 0, authoredPage: 0, hasNext: false, authoredHasNext: false,
      coverage: 'REGISTERED_DATA_ONLY', usedDays: 3, plannedDays: 2, pendingDays: 1,
      currentAvailableDays: 9, registeredDays: 15, attributedBalanceDays: 9,
      unknownBucketCount: 0, attributionPartial: false, types: [], requests: [], authoredRequests: [],
      attributionBuckets: [{ bucketId: 'bucket-1', classificationStatus: 'CONFIRMED', entitlementYear: 2026,
        usableFrom: '2026-01-01', usableTo: '2026-12-31', balanceDays: 9, availableDays: 9,
        accruedDays: 12.5, carriedDays: 1, usedDays: 4, otherMovementDays: -0.5,
        availability: 'CURRENT', basis: '합성 등록 근거' }],
      summaries: [{ typeId: 'type-1', kind: 'LEAVE_DAY', name: '연차', requestCount: 6,
        pendingCount: 1, approvedCount: 3, rejectedCount: 1, withdrawnCount: 1,
        usedDays: 3, plannedDays: 2, pendingDays: 1 }],
    },
  }} />);

  for (const name of ['연차 잔여 내역', '유형별 연간 신청']) {
    const table = view.getByRole('table', { name });
    const scroll = view.getByRole('region', { name: `${name} 표` });
    expect(scroll.classList.contains('t-sheet-compact')).toBe(true);
    expect(scroll.tabIndex).toBe(0);
    expect(scroll.firstElementChild).toBe(table);
    const headers = within(table).getAllByRole('columnheader');
    const cells = within(table).getAllByRole('cell');
    expect(cells).toHaveLength(headers.length);
    expect(headers.every(header => header.getAttribute('scope') === 'col')).toBe(true);
  }
  const balance = within(view.getByRole('table', { name: '연차 잔여 내역' }));
  expect(balance.getAllByRole('columnheader').map(header => header.textContent)).toEqual([
    '기준년도', '사용기준 시작일', '사용기준 종료일', '발생 일수', '이월 일수', '사용 일수', '기타 변동', '현재 잔여 일수',
  ]);
  expect(balance.getAllByRole('cell').map(cell => cell.textContent)).toEqual([
    '2026년', '2026-01-01', '2026-12-31', '12.5일', '1일', '4일', '-0.5일', '9일',
  ]);
  expect(view.queryByText('합성 등록 근거')).toBeNull();
  expect(view.queryByText('등록·부여·이월·조정')).toBeNull();
  expect(view.queryByText('연도별 연차 잔여')).toBeNull();
  const summary = within(view.getByRole('table', { name: '유형별 연간 신청' }));
  expect(summary.getAllByRole('cell').slice(-3).map(cell=>cell.textContent)).toEqual(['3일','2일','1일']);
});
