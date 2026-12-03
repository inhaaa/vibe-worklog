// @vitest-environment jsdom
import { cleanup, fireEvent, render, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { App } from '../App';
import { CsrfContext } from '../ui';
import { LegalEntityPage, type LegalEntityModel } from './LegalEntityPage';

const empty: LegalEntityModel = {
  name: null, businessNumber: null, representativeName: null, reason: '',
  commandId: 'command-1', expectedVersion: null, latest: null, saved: false,
  history: { rows: [], page: 1, hasNext: false },
};
const show = (legalEntity: LegalEntityModel, error?: string) => render(
  <CsrfContext value={{ token: 'csrf-1', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' }}>
    <LegalEntityPage data={{ legalEntity, error }} />
  </CsrfContext>);
const posted = (form: HTMLFormElement) => Object.fromEntries(new FormData(form));

afterEach(cleanup);

it('앱은 법인관리 화면 키로 현재 법인과 이력을 그린다', () => {
  const view = render(<App initial={{ page: 'org/legal-entity', csrf: { token: 'csrf-1', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' },
    data: { legalEntity: empty, workspacePrincipal: { roles: ['EMPLOYEE', 'ATTENDANCE_ADMIN'] } } }} />);
  expect(view.getByRole('heading', { name: '현재 등록된 법인' })).toBeTruthy();
  expect(view.getByRole('heading', { name: '법인 히스토리' })).toBeTruthy();
  expect(document.title).toBe('법인관리 · WorkLog');
});

it('미등록이면 등록 버튼으로 빈 폼을 열고 최초 등록 항목을 보낸다', () => {
  const view = show(empty);
  expect(view.getByRole('heading', { level: 1, name: '법인관리' })).toBeTruthy();
  expect(view.queryByLabelText('법인명')).toBeNull();
  fireEvent.click(view.getByRole('button', { name: '등록' }));
  const name = view.getByLabelText('법인명') as HTMLInputElement;
  const number = view.getByLabelText('사업자등록번호') as HTMLInputElement;
  const representative = view.getByLabelText('대표자명') as HTMLInputElement;
  const reason = view.getByLabelText('변경 사유') as HTMLTextAreaElement;
  expect([name.required, name.maxLength, name.value]).toEqual([true, 120, '']);
  expect(number.placeholder).toBe('000-00-00000');
  expect(representative.maxLength).toBe(60);
  expect([reason.required, reason.maxLength]).toEqual([true, 500]);
  const save = view.getByRole('button', { name: '저장' }) as HTMLButtonElement;
  expect(save.form?.getAttribute('action')).toBe('/admin/legal-entity');
  fireEvent.change(name, { target: { value: '합성 주식회사' } });
  fireEvent.change(number, { target: { value: '1234567890' } });
  fireEvent.change(reason, { target: { value: '법인 최초 등록' } });
  expect(posted(save.form!)).toEqual({ _csrf: 'csrf-1', commandId: 'command-1', name: '합성 주식회사',
    businessNumber: '1234567890', representativeName: '', reason: '법인 최초 등록' });
});

it('등록된 법인은 현재값과 기대 버전을 보내고 저장 완료를 알린다', () => {
  const latest = { name: '합성 주식회사', businessNumber: '123-45-67890', representativeName: null, version: 2 };
  const view = show({ ...empty, name: latest.name, businessNumber: latest.businessNumber, expectedVersion: 2, latest, saved: true });
  expect(view.getByRole('status').textContent).toContain('저장했습니다');
  const current = view.getByRole('region', { name: '현재 등록된 법인' });
  expect(within(current).getByText(latest.name)).toBeTruthy();
  expect(within(current).getByText(latest.businessNumber!)).toBeTruthy();
  expect(view.queryByLabelText('법인명')).toBeNull();
  const edit = view.getByRole('button', { name: '수정' });
  fireEvent.click(edit);
  expect(edit.getAttribute('aria-expanded')).toBe('true');
  expect(document.activeElement).toBe(view.getByLabelText('법인명'));
  const save = view.getByRole('button', { name: '저장' }) as HTMLButtonElement;
  expect(save.disabled).toBe(false);
  expect(posted(save.form!)).toMatchObject({ expectedVersion: '2', name: '합성 주식회사',
    businessNumber: '123-45-67890', representativeName: '' });
  fireEvent.change(view.getByLabelText('법인명'), { target: { value: '저장하지 않을 이름' } });
  fireEvent.click(view.getByRole('button', { name: '취소' }));
  expect(edit.getAttribute('aria-expanded')).toBe('false');
  expect(document.activeElement).toBe(edit);
  fireEvent.click(edit);
  expect((view.getByLabelText('법인명') as HTMLInputElement).value).toBe(latest.name);
});

it('409는 입력을 보존한 채 최신값을 보여 주고 확인한 뒤 최신 버전·새 명령으로 저장한다', () => {
  const latest = { name: '최신 법인', businessNumber: null, representativeName: '최신 대표', version: 4 };
  const view = show({ ...empty, name: '내 입력', businessNumber: '111-22-33333', reason: '늦은 변경', expectedVersion: 3, latest },
    '다른 변경이 반영되었습니다.');
  expect(view.getByRole('alert').textContent).toContain('다른 변경이 반영되었습니다.');
  expect(view.getByRole('region', { name: '최신 법인 정보' })).toBeTruthy();
  const panel = view.getByRole('region', { name: '현재 등록된 법인' });
  for (const text of ['최신 법인', '미등록', '최신 대표']) expect(panel.textContent).toContain(text);
  expect((view.getByLabelText('법인명') as HTMLInputElement).value).toBe('내 입력');
  const save = view.getByRole('button', { name: '저장' }) as HTMLButtonElement;
  expect(save.disabled).toBe(true);
  expect(posted(save.form!)).toMatchObject({ expectedVersion: '3', commandId: 'command-1', reason: '늦은 변경' });
  fireEvent.click(view.getByRole('button', { name: '최신 버전 확인 후 입력 유지' }));
  const retried = posted(save.form!);
  expect(retried.expectedVersion).toBe('4');
  expect(retried.commandId).not.toBe('command-1');
  expect(retried.name).toBe('내 입력');
  expect(save.disabled).toBe(false);
  expect(view.queryByRole('region', { name: '최신 법인 정보' })).toBeNull();
});
