// @vitest-environment jsdom
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { OrganizationHeadSheet } from './OrganizationHeadSheet';
import type { HeadSheetDraft } from './OrganizationHeadSheet';
import type { HeadChartData } from './OrganizationHeadChart';

const organization = { id: 'org-1', name: '개발팀', code: 'DEV', active: true };
const assignment = (id: string, employeeId: string, employeeNo: string, employeeName: string, validFrom: string, validTo: string | null, supersededAt: string | null = null) =>
  ({ id, employeeId, employeeNo, employeeName, validFrom, validTo, supersededAt, reason: '', eligible: true, approverEligible: false });
const data: HeadChartData = {
  today: '2026-12-03',
  candidates: [
    { id: 'emp-b', employeeNo: 'E02', employeeName: '나현재', joinedOn: '2020-01-01', leftOn: null },
    { id: 'emp-c', employeeNo: 'E03', employeeName: '다예정', joinedOn: '2020-01-01', leftOn: null },
  ],
  history: [
    assignment('future', 'emp-c', 'E03', '다예정', '2027-01-01', null),
    assignment('past', 'emp-a', 'E01', '가지난', '2026-01-01', '2026-06-01'),
    assignment('replaced', 'emp-c', 'E03', '다예정', '2026-12-25', null, '2026-11-01T00:00:00Z'),
    assignment('current', 'emp-b', 'E02', '나현재', '2026-06-01', '2026-12-20'),
  ],
  form: { commandId: 'command-1', expectedVersion: 7 },
};

async function show(props: Partial<Parameters<typeof OrganizationHeadSheet>[0]> = {}) {
  const view = render(<OrganizationHeadSheet organization={organization} data={data} {...props} />);
  await view.findByRole('grid', { name: '개발팀 조직장 시트' }, { timeout: 5000 });
  return view;
}
async function editCell(view: ReturnType<typeof render>, label: string, value: string) {
  const display = await view.findByLabelText(label);
  const cell = display.matches('input,select') ? null : display.closest('.ag-cell');
  if (cell) fireEvent.click(cell, { detail: 1 });
  const input = await waitFor(() => {
    const editor = view.getByLabelText(label);
    expect(editor.matches('input,select')).toBe(true);
    return editor;
  });
  fireEvent.change(input, { target: { value } });
  fireEvent.keyDown(input, { key: 'Enter', code: 'Enter' });
  await waitFor(() => expect(input.isConnected).toBe(false));
}
const form = (view: ReturnType<typeof render>) => view.container.querySelector('form[action="/admin/organization-heads/sheet"]') as HTMLFormElement;
const posted = (view: ReturnType<typeof render>) => new FormData(form(view));
const payload = (view: ReturnType<typeof render>) => JSON.parse(String(posted(view).get('rows'))) as Record<string, unknown>[];
const readOnly = (view: ReturnType<typeof render>, label: string) => view.getByLabelText(label).getAttribute('aria-readonly');

beforeEach(() => {
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable: true, value(this: HTMLDialogElement) { this.open = true; } });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable: true, value(this: HTMLDialogElement) { this.open = false; } });
});
afterEach(cleanup);

describe('조직장 시트', () => {
  it('변경·취소 이력을 빼고 시작일 순으로 지난·현재·예정 행을 만들고 기간별로 편집 범위를 나눈다', async () => {
    const view = await show();
    expect(view.getByLabelText('시작일자 1').textContent).toBe('2026-01-01');
    expect(view.getByLabelText('종료일자 1').textContent).toBe('2026-05-31');
    expect(view.getByLabelText('조직장 1').textContent).toBe('가지난 (현재값)');
    expect(view.getByLabelText('조직장 2').textContent).toBe('E02 · 나현재');
    expect(view.getByLabelText('종료일자 3').textContent).toBe('—');
    expect(view.queryByLabelText('시작일자 4')).toBeNull();
    const grid = view.getByRole('grid', { name: '개발팀 조직장 시트' });
    expect(['지난', '현재', '예정'].every(text => within(grid).getAllByText(text).length === 1)).toBe(true);
    expect(['시작일자 1', '종료일자 1', '조직장 1'].map(label => readOnly(view, label))).toEqual(['true', 'true', 'true']);
    expect(['시작일자 2', '종료일자 2', '조직장 2'].map(label => readOnly(view, label))).toEqual(['true', 'false', 'true']);
    expect(['시작일자 3', '종료일자 3', '조직장 3'].map(label => readOnly(view, label))).toEqual(['false', 'false', 'false']);
    expect((view.getByLabelText('1행 선택') as HTMLInputElement).disabled).toBe(true);
    expect((view.getByLabelText('3행 선택') as HTMLInputElement).disabled).toBe(false);
  });

  it('바뀐 행만 종료일 수정·예정 삭제·신규 행으로 보내고 새 행 시작일은 오늘이다', async () => {
    const view = await show();
    expect(payload(view)).toEqual([]);
    expect(posted(view).get('organizationId')).toBe('org-1');
    expect(posted(view).get('expectedVersion')).toBe('7');
    await editCell(view, '종료일자 2', '2026-12-10');
    fireEvent.click(view.getByLabelText('3행 선택'));
    fireEvent.click(view.getByRole('button', { name: '삭제' }));
    fireEvent.click(view.getByRole('button', { name: '행 추가' }));
    await waitFor(() => expect(view.getByLabelText('시작일자 4')).toBeTruthy());
    expect(view.getByLabelText('시작일자 4').textContent ?? (view.getByLabelText('시작일자 4') as HTMLInputElement).value).toBe('2026-12-03');
    const rows = payload(view);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toEqual({ clientRowId: 'current', id: 'current', operation: 'UPDATE', employeeId: 'emp-b', validFrom: '2026-06-01', lastDay: '2026-12-10' });
    expect(rows[1]).toMatchObject({ id: 'future', operation: 'DEACTIVATE' });
    expect(rows[2]).toMatchObject({ id: null, operation: 'CREATE', employeeId: '', validFrom: '2026-12-03', lastDay: '' });
    expect(['시작일자 4', '조직장 4'].map(label => readOnly(view, label))).toEqual(['false', 'false']);
  });

  it('저장은 조직장 변경 사유를 묻고, 변경 취소는 저장된 행으로 되돌린다', async () => {
    const view = await show();
    await editCell(view, '종료일자 2', '2026-12-10');
    fireEvent.click(view.getByRole('button', { name: '저장' }));
    const dialog = await view.findByRole('dialog', { name: '변경 내용 저장' });
    expect(within(dialog).getByLabelText('조직장 변경 사유').getAttribute('form')).toBe(form(view).id);
    fireEvent.click(within(dialog).getByRole('button', { name: '취소' }));
    fireEvent.click(view.getByRole('button', { name: '변경 취소' }));
    expect(payload(view)).toEqual([]);
  });

  it('조직도 시트에 저장 전 변경이 있으면 편집 도구를 숨기고 이유를 보여 준다', async () => {
    const view = await show({ blockedReason: '조직도 시트의 변경을 먼저 저장하거나 취소하세요.' });
    expect(view.getByText('조직도 시트의 변경을 먼저 저장하거나 취소하세요.')).toBeTruthy();
    expect(view.queryByRole('button', { name: '행 추가' })).toBeNull();
    expect(view.queryByRole('button', { name: '저장' })).toBeNull();
    expect(readOnly(view, '종료일자 2')).toBe('true');
  });

  it('실패한 저장의 행·명령·사유·오류를 되살린다', async () => {
    const draft: HeadSheetDraft = {
      organizationId: 'org-1', commandId: 'command-draft', reason: '조직 개편',
      rows: [
        { clientRowId: 'current', id: 'current', operation: 'UPDATE', employeeId: 'emp-b', validFrom: '2026-06-01', lastDay: '2026-12-15' },
        { clientRowId: 'new-row', id: null, operation: 'CREATE', employeeId: 'emp-c', validFrom: '2026-12-10', lastDay: null as unknown as string },
      ],
      errors: [{ clientRowId: 'new-row', field: 'validFrom', message: '2026-12-10에 이미 다른 조직장 배정이 있습니다.' }],
    };
    const view = await show({ draft, error: '2026-12-10에 이미 다른 조직장 배정이 있습니다.' });
    expect(within(view.getByRole('alert')).getByText('2026-12-10에 이미 다른 조직장 배정이 있습니다.')).toBeTruthy();
    expect(posted(view).get('commandId')).toBe('command-draft');
    expect(payload(view)).toEqual([draft.rows[0], { ...draft.rows[1], lastDay: '' }]);
    expect(view.getByLabelText('시작일자 4').getAttribute('aria-invalid')).toBe('true');
    fireEvent.click(view.getByRole('button', { name: '저장' }));
    const dialog = await view.findByRole('dialog', { name: '변경 내용 저장' });
    expect((within(dialog).getByLabelText('조직장 변경 사유') as HTMLTextAreaElement).value).toBe('조직 개편');
  });

  it('저장 완료를 알린다', async () => {
    const view = await show({ saved: true });
    expect(view.getByText('조직장 변경을 저장했습니다.').getAttribute('role')).toBe('status');
  });
});
