// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { App } from '../App';
import type { PageEnvelope } from '../types';

const path = '/admin/employees/personnel-history';
const title = '인사정보 변경 이력';
const rows = [
  { id: 'row-2', changedAt: '2026-12-02T15:30:00Z', employeeId: 'e-1', employeeNumber: '26001',
    employeeName: '합성 사원', tab: 'family', action: 'UPDATE', actorName: '합성 담당', changeReason: '자료 확인 후 변경',
    fields: [{ field: '관계', before: '부모', after: '기타' }, { field: '가족 이름', before: null, after: '합성 가족' }] },
  { id: 'row-1', changedAt: '2026-12-02T08:00:00Z', employeeId: 'e-2', employeeNumber: '26002',
    employeeName: '합성 신규', tab: 'education', action: 'CREATE', actorName: '합성 담당', changeReason: '검증 등록' },
];
const data = {
  workspacePrincipal: { roles: ['ATTENDANCE_ADMIN'] },
  workspaceEmployee: { employeeName: '합성 관리자', companyName: '합성 회사' },
};
const envelope = (props: Record<string, unknown> = {}): PageEnvelope => ({
  page: 'admin-personnel-history', csrf: { token: 'test', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' },
  data: { ...data, rows, ...props },
});

beforeEach(() => {
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable: true,
    value: function (this: HTMLDialogElement) { this.open = true; } });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable: true,
    value: function (this: HTMLDialogElement) { this.open = false; } });
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); window.history.replaceState(null, '', '/'); });

it('서버의 최근 변경 이력을 서울 시각과 한글 유형으로 표시한다', async () => {
  window.history.replaceState(null, '', path);
  render(<App initial={envelope()} />);
  const main = within(screen.getByRole('main'));
  expect(main.getByRole('heading', { name: title, level: 1 })).toBeTruthy();
  const grid = within(await main.findByRole('grid', { name: title }));
  const cells = await grid.findAllByRole('gridcell');
  expect(cells.map(cell => cell.textContent)).toContain('2026-12-03 00:30:00');
  expect(grid.getByText('26001')).toBeTruthy();
  expect(grid.getByRole('link', { name: '합성 사원' }).getAttribute('href')).toBe('/admin/employees/e-1/personnel?tab=family');
  expect(grid.getByText('가족사항')).toBeTruthy();
  expect(grid.getByText('수정')).toBeTruthy();
  expect(grid.getByText('추가')).toBeTruthy();
  expect(grid.getAllByText('합성 담당')).toHaveLength(2);
  const reason = grid.getByRole('button', { name: '자료 확인 후 변경' });
  expect(grid.getAllByRole('row').filter(row => row.getAttribute('row-id')).map(row => row.getAttribute('row-id')))
    .toEqual(['row-2', 'row-1']);
  fireEvent.click(reason);
  const dialog = within(screen.getByRole('dialog', { name: '합성 사원 입력 사유' }));
  expect(dialog.getByText('자료 확인 후 변경')).toBeTruthy();
  fireEvent.click(dialog.getAllByRole('button', { name: '닫기' })[0]);
  expect(screen.queryByRole('dialog')).toBeNull();
});

it('검색을 새 페이지에서 시작하고 이전·다음은 사번·이름 검색어를 유지한다', async () => {
  window.history.replaceState(null, '', path + '?q=%EC%9D%B4%EC%A0%84&page=2');
  const result = envelope({ rows: [], keyword: '없는+사원', page: 1 });
  const response = new Response(JSON.stringify(result), { headers: { 'Content-Type': 'application/vnd.worklog.page+json' } });
  Object.defineProperty(response, 'url', { value: location.origin + path + '?q=%EC%97%86%EB%8A%94%2B%EC%82%AC%EC%9B%90' });
  const fetcher = vi.fn<typeof fetch>().mockResolvedValue(response);
  vi.stubGlobal('fetch', fetcher);
  render(<App initial={envelope({ keyword: '이전', page: 2, hasNext: true })} />);
  const main = within(screen.getByRole('main'));
  const pager = within(await main.findByRole('navigation', { name: '인사정보 변경 이력 페이지' }));
  expect(pager.getByRole('link', { name: '이전' }).getAttribute('href')).toBe(path + '?q=%EC%9D%B4%EC%A0%84&page=1');
  expect(pager.getByRole('link', { name: '다음' }).getAttribute('href')).toBe(path + '?q=%EC%9D%B4%EC%A0%84&page=3');
  const search = within(main.getByRole('search'));
  const input = search.getByRole<HTMLInputElement>('searchbox', { name: '사번 또는 이름' });
  expect(input.value).toBe('이전');
  fireEvent.change(input, { target: { value: '없는+사원' } });
  fireEvent.click(search.getByRole('button', { name: '조회' }));
  expect(await main.findByText('조회 조건에 맞는 인사정보 변경 이력이 없습니다.')).toBeTruthy();
  const next = new URL(String(fetcher.mock.calls[0][0]));
  expect(next.pathname).toBe(path);
  expect(next.searchParams.get('q')).toBe('없는+사원');
  expect(next.searchParams.has('page')).toBe(false);
});

it('시트에서 변경 전후를 보고 상세에서 나머지 항목을 비교한다', async () => {
  window.history.replaceState(null, '', path);
  render(<App initial={envelope()} />);
  const grid = within(await screen.findByRole('grid', { name: title }));
  for (const name of ['변경 항목', '변경 전', '변경 후']) expect(grid.getByRole('columnheader', { name })).toBeTruthy();
  const updated = within(grid.getAllByRole('row').find(row => row.getAttribute('row-id') === 'row-2')!);
  expect(updated.getByRole('gridcell', { name: '부모' })).toBeTruthy();
  expect(updated.getByRole('gridcell', { name: '기타' })).toBeTruthy();
  const preview = updated.getByRole('button', { name: '관계 외 1개' });
  fireEvent.click(preview);
  const dialog = within(screen.getByRole('dialog', { name: '합성 사원 변경 내역' }));
  const changeTable = within(dialog.getByRole('table'));
  expect(changeTable.getAllByRole('columnheader').map(cell => cell.textContent)).toEqual(['변경 항목', '변경 전', '변경 후']);
  const second = within(changeTable.getByRole('rowheader', { name: '가족 이름' }).closest('tr')!);
  expect(second.getAllByRole('cell').map(cell => cell.textContent)).toEqual(['—', '합성 가족']);
  fireEvent.click(dialog.getAllByRole('button', { name: '닫기' })[0]);
  expect(screen.queryByRole('dialog')).toBeNull();
  const legacy = within(grid.getAllByRole('row').find(row => row.getAttribute('row-id') === 'row-1')!);
  expect(legacy.getAllByRole('gridcell', { name: '—' })).toHaveLength(3);
});

it('메뉴로 진입할 때 목록을 독립 페이지로 열며 모달을 만들지 않는다', async () => {
  window.history.replaceState(null, '', '/admin/employees');
  const response = new Response(JSON.stringify(envelope({ rows: [] })), { headers: { 'Content-Type': 'application/vnd.worklog.page+json' } });
  Object.defineProperty(response, 'url', { value: location.origin + path });
  vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValue(response));
  render(<App initial={{ ...envelope(), page: 'org/personnel-home', data }} />);
  const sidebar = document.querySelector<HTMLElement>('.t-sidebar')!;
  fireEvent.click(within(sidebar).getByRole('link', { name: title }));
  const main = within(screen.getByRole('main'));
  await main.findByRole('heading', { name: title, level: 1 });
  expect(await main.findByText('등록된 인사정보 변경 이력이 없습니다.')).toBeTruthy();
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(location.pathname).toBe(path);
});
