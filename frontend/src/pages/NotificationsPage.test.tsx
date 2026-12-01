// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { NotificationsPage } from './NotificationsPage';

const rows = [
  { id: 'n1', requestId: 'r1', kind: 'APPROVAL_REQUESTED' as const, requesterName: '홍길동', formName: '연차 신청서',
    submittedDate: '2026-11-24', summary: '연차 12-01~12-02', createdAt: '2026-11-26 14:05', read: false },
  { id: 'n2', requestId: 'r2', kind: 'REJECTED' as const, requesterName: '홍길동', summary: '출퇴근 정정 11-20', createdAt: '2026-11-25 09:00', read: true },
];
afterEach(cleanup);

it('알림 목록, 신청 상세 링크, 모두 읽음 폼을 보인다', async () => {
  render(<NotificationsPage rows={rows} />);
  expect(screen.getByRole('heading', { name: '알림' })).toBeTruthy();
  expect((await screen.findByText('결재 요청'))).toBeTruthy();
  await waitFor(() => expect(screen.getByText('반려')).toBeTruthy());
  expect(screen.getByRole('link', { name: '연차 12-01~12-02' }).getAttribute('href')).toBe('/requests/r1');
  expect(screen.getByRole('button', { name: '모두 읽음' }).closest('form')?.getAttribute('action')).toBe('/me/notifications/read-all');
  expect(screen.getByText('안 읽음')).toBeTruthy();
});

it('알림 열을 신청일자부터 배치하고 신청 내용은 상세에서만 확인할 수 있다', async () => {
  const view = render(<NotificationsPage rows={rows} />);
  await screen.findByText('안 읽음');
  const headers = screen.getAllByRole('columnheader').map(header => header.textContent?.trim());
  expect(headers).toEqual(['신청일자', '신청서', '신청자', '상세', '구분', '알림 시각', '읽음']);
  const cell = (rowId: string, colId: string) => view.container.querySelector(`[row-id="${rowId}"] [col-id="${colId}"]`);
  expect(cell('n1', 'formName')?.textContent).toBe('연차 신청서');
  expect(cell('n1', 'submittedDate')?.textContent).toBe('2026-11-24');
  expect(cell('n1', 'createdAt')?.textContent).toBe('2026-11-26 14:05');
  expect(cell('n1', 'details')?.querySelector('a')?.getAttribute('href')).toBe('/requests/r1');
  expect(screen.queryByText('연차 12-01~12-02')).toBeNull();
  expect(cell('n2', 'formName')?.textContent).toBe('-');
  expect(cell('n2', 'submittedDate')?.textContent).toBe('-');
});

it('신청일자 제목과 날짜 값을 왼쪽에 정렬한다', async () => {
  render(<NotificationsPage rows={rows} />);
  const date = await screen.findByText('2026-11-24');
  expect(screen.getByRole('columnheader', { name: '신청일자' }).classList.contains('w-sheet-left')).toBe(true);
  const cell = date.closest('[role="gridcell"]');
  expect(cell?.classList.contains('w-sheet-left')).toBe(true);
  expect(cell?.classList.contains('w-sheet-center')).toBe(false);
});

it('구분 열은 결재 요청 배지와 필터를 작은 기본 폭에 표시한다', async () => {
  render(<NotificationsPage rows={rows} />);
  const badge = await screen.findByText('결재 요청');
  const header = screen.getByRole('columnheader', { name: '구분' });
  expect(header.style.width).toBe('96px');
  expect(header.querySelector('.ag-header-cell-filter-button')).toBeTruthy();
  expect(header.querySelector('.ag-header-cell-resize')?.classList.contains('ag-hidden')).toBe(false);
  expect(badge.closest<HTMLElement>('[role="gridcell"]')?.style.width).toBe('96px');
});

it('상세를 열 수 없는 알림도 목록에서 계속 보여 준다', async () => {
  render(<NotificationsPage rows={[{ ...rows[0], requestId: null }]} />);
  expect(await screen.findByText('연차 신청서')).toBeTruthy();
  expect(screen.queryByRole('link', { name: '연차 12-01~12-02' })).toBeNull();
});

it('알림이 없으면 안내만 보이고 모두 읽음은 숨긴다', async () => {
  render(<NotificationsPage rows={[]} />);
  expect(await screen.findByText('받은 알림이 없습니다.')).toBeTruthy();
  expect(screen.queryByRole('button', { name: '모두 읽음' })).toBeNull();
});

it('목록에는 모두 읽은 알림만 있어도 안 읽은 알림 수가 있으면 모두 읽음을 보인다', () => {
  render(<NotificationsPage rows={[rows[1]]} unreadCount={150} />);
  expect(screen.getByRole('button', { name: '모두 읽음' })).toBeTruthy();
});
