// @vitest-environment jsdom
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { CsrfContext } from '../ui';
import { PersonnelCategorySheet } from './PersonnelCategorySheet';

const csrf = { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };
const employee = { id: 'e-1', employeeNo: '26001', displayName: '김직원', joinedOn: '2026-01-01', leftOn: null, active: true, version: 1 };
const second = { ...employee, id: 'e-2', employeeNo: '26002', displayName: '강직원' };
const fixture = { category: 'education' as const, employees: [employee, second], pagination: null,
  versions: { 'e-1': 3, 'e-2': 6 }, today: '2026-12-02', busy: false, reload: vi.fn(), onOpen: vi.fn(),
  records: [
    { employeeId: 'e-1', recordId: 'edu-1', cells: ['합성 대학'], fields: { title: '합성 대학' } },
    { employeeId: 'e-2', recordId: 'edu-2', cells: ['다른 대학'], fields: { title: '다른 대학' } },
  ] };
beforeEach(() => {
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable: true,
    value: function (this: HTMLDialogElement) { this.open = true; } });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable: true,
    value: function (this: HTMLDialogElement) { this.open = false; } });
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.clearAllMocks(); });

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {
  status, headers: { 'Content-Type': 'application/json' },
});
const show = (props = fixture) => render(<CsrfContext value={csrf}><PersonnelCategorySheet {...props} /></CsrfContext>);

async function edit(view: ReturnType<typeof show>, label: string, value: string) {
  const display = await view.findByLabelText(label);
  fireEvent.click(display, { detail: 1 });
  const input = await waitFor(() => {
    const active = view.getByLabelText(label);
    expect(active.matches('input, select')).toBe(true);
    return active;
  });
  fireEvent.change(input, { target: { value } });
  fireEvent.keyDown(input, { key: 'Enter' });
  await waitFor(() => expect(input.isConnected).toBe(false));
}

async function save(view: ReturnType<typeof show>, count: number, reason = '') {
  if (reason) fireEvent.change(view.getByLabelText('일괄 변경 사유'), { target: { value: reason } });
  expect(view.getByText(`저장 전 변경 ${count}건`)).toBeTruthy();
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  expect(view.queryByRole('dialog', { name: '변경 내용 저장' })).toBeNull();
}

it('다른 사원을 함께 저장하고 검증 오류에서 줄별 값과 사유를 보존한다', async () => {
  const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(json({
    message: '입력을 확인해 주세요.', errors: [{ clientRowId: 'edu-2', message: '학교명을 다시 확인해 주세요.' }],
  }, 422)).mockResolvedValueOnce(json({}));
  vi.stubGlobal('fetch', fetcher);
  const view = show();
  await edit(view, '학교명 1', '첫 대학 수정');
  await edit(view, '학교명 2', '둘째 대학 수정');
  await save(view, 2, '합성 사유');
  expect(await view.findByRole('button', { name: /학교명을 다시 확인해 주세요/ })).toBeTruthy();
  expect(view.getByLabelText('학교명 1').textContent).toBe('첫 대학 수정');
  expect(view.getByLabelText('학교명 2').textContent).toBe('둘째 대학 수정');
  const [url, options] = fetcher.mock.calls[0];
  expect(url).toBe('/admin/employees/bulk-edit/personnel');
  expect(new Headers(options?.headers).get('X-CSRF-TOKEN')).toBe('csrf');
  const batch = JSON.parse(String(options?.body));
  expect(batch).toMatchObject({ category: 'education', changeReason: '합성 사유', changes: [
    { clientRowId: 'edu-1', employeeId: 'e-1', recordId: 'edu-1', detailsVersion: 3, operation: 'UPSERT', fields: { title: '첫 대학 수정' } },
    { clientRowId: 'edu-2', employeeId: 'e-2', recordId: 'edu-2', detailsVersion: 6, operation: 'UPSERT', fields: { title: '둘째 대학 수정' } },
  ] });
  await save(view, 2);
  await waitFor(() => expect(fixture.reload).toHaveBeenCalledTimes(1));
  expect(JSON.parse(String(fetcher.mock.calls[1][1]?.body))).toEqual(batch);
  fireEvent.click(view.getByRole('button', { name: '다시 조회' }));
  expect(fixture.reload).toHaveBeenCalledTimes(2);
  expect(fetcher).toHaveBeenCalledTimes(2);
});

it('선택한 저장 행을 삭제 예정으로 표시하고 조회 중인 사원에게 새 기록을 추가한다', async () => {
  const fetcher = vi.fn<typeof fetch>().mockResolvedValue(json({}));
  vi.stubGlobal('fetch', fetcher);
  const view = show();
  fireEvent.click(await view.findByRole('checkbox', { name: '1행 선택' }));
  fireEvent.click(view.getByRole('button', { name: '선택 삭제' }));
  expect(view.getByText('삭제 예정')).toBeTruthy();
  fireEvent.click(view.getByRole('button', { name: '행 추가' }));
  const add = within(view.getByRole('dialog', { name: '인사정보 행 추가' }));
  fireEvent.change(add.getByLabelText('대상 사원'), { target: { value: 'e-2' } });
  fireEvent.click(add.getByRole('button', { name: '추가' }));
  await edit(view, '학교명 3', '새 학교');
  await save(view, 2);
  expect(JSON.parse(String(fetcher.mock.calls[0][1]?.body)).changes).toMatchObject([
    { employeeId: 'e-1', recordId: 'edu-1', detailsVersion: 3, operation: 'DELETE' },
    { employeeId: 'e-2', detailsVersion: 6, operation: 'UPSERT', fields: { title: '새 학교' } },
  ]);
});

it('가족 생년월일을 날짜 셀에서 편집하고 미래 날짜는 저장하지 않는다', async () => {
  const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(json({}));
  vi.stubGlobal('fetch', fetcher);
  const view = render(<CsrfContext value={csrf}><PersonnelCategorySheet {...fixture} category="family" records={[
    { employeeId: 'e-1', recordId: 'family-1', cells: ['자녀', '합성 가족', '2'],
      fields: { relationship: 'CHILD', familyName: '합성 가족', familyBirthDate: '2002-02-02' } },
  ]} /></CsrfContext>);
  expect((await view.findByLabelText('가족 생년월일 1')).textContent).toBe('2002-02-02');
  expect(view.queryByRole('columnheader', { name: /기존 인원|관리/ })).toBeNull();
  await edit(view, '가족 생년월일 1', '2026-12-03');
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  expect(await view.findByRole('button', { name: /2026-12-02 이전 또는 같은 날짜/ })).toBeTruthy();
  expect(fetcher).not.toHaveBeenCalled();
  await edit(view, '가족 생년월일 1', '');
  await save(view, 1);
  expect(JSON.parse(String(fetcher.mock.calls[0][1]?.body)).changes).toEqual([
    { clientRowId: 'family-1', employeeId: 'e-1', recordId: 'family-1', detailsVersion: 3, operation: 'UPSERT',
      fields: { familyBirthDate: '' } },
  ]);
});

it('가족 삭제 취소는 상태 칸에서 접근할 수 있다', async () => {
  const view = render(<CsrfContext value={csrf}><PersonnelCategorySheet {...fixture} category="family" records={[
    { employeeId: 'e-1', recordId: 'family-1', cells: [], fields: { relationship: 'CHILD' } },
  ]} /></CsrfContext>);
  fireEvent.click(await view.findByRole('checkbox', { name: '1행 선택' }));
  fireEvent.click(view.getByRole('button', { name: '선택 삭제' }));
  expect(view.getByText('삭제 예정')).toBeTruthy();
  const undo = view.getByRole('button', { name: /삭제 취소/ });
  expect(undo.closest('[col-id="state"]')).toBeTruthy();
  fireEvent.click(undo);
  expect(view.queryByText('삭제 예정')).toBeNull();
});

it('공유 데모 가족 시트에서는 생년월일과 관리 기능을 표시하지 않는다', async () => {
  const view = render(<CsrfContext value={csrf}><PersonnelCategorySheet {...fixture} category="family" publicDemo records={[
    { employeeId: 'e-1', recordId: 'family-1', cells: ['자녀', '합성 가족', '2'], fields: { familyBirthDate: '2002-02-02' } },
  ]} /></CsrfContext>);
  expect(await view.findByText('합성 가족')).toBeTruthy();
  expect(view.queryByText('2002-02-02')).toBeNull();
  expect(view.queryByRole('columnheader', { name: /기존 인원|관리|생년월일/ })).toBeNull();
});

it('주소·연락처 상세주소는 행을 열어 조회하고 수정값을 일괄 저장한다', async () => {
  const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(json({
    page: 'org/personnel', csrf, data: { personalDetails: { employeeId: 'e-1', version: 3,
      form: { addressDetail: '합성 301호' } } },
  })).mockResolvedValueOnce(json({}));
  vi.stubGlobal('fetch', fetcher);
  const view = render(<CsrfContext value={csrf}><PersonnelCategorySheet {...fixture} category="contact" records={[]} /></CsrfContext>);
  expect(fetcher).not.toHaveBeenCalled();
  fireEvent.click(await view.findByRole('button', { name: '김직원 상세주소' }));
  const modal = within(view.getByRole('dialog', { name: '김직원 상세주소' }));
  const address = await modal.findByLabelText('상세주소');
  expect(address).toHaveProperty('value', '합성 301호');
  expect(fetcher.mock.calls[0][0]).toBe('/admin/employees/e-1/personnel?tab=contact');
  fireEvent.change(address, { target: { value: '합성 302호' } });
  fireEvent.click(modal.getByRole('button', { name: '반영' }));
  await save(view, 1);
  expect(JSON.parse(String(fetcher.mock.calls[1][1]?.body)).changes).toEqual([
    { clientRowId: 'e-1', employeeId: 'e-1', detailsVersion: 3, operation: 'UPSERT',
      fields: { addressDetail: '합성 302호' } },
  ]);
});
