// @vitest-environment jsdom

import { cleanup, fireEvent, render, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { PersonnelPage } from './PersonnelPage';
import { AdminPersonnelEditor } from './AdminPersonnelPage';

const csrf = { token: 'token', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };
const sample = {
  adminPersonnel: { tab: 'family', editable: true, employee: { id: 'sample', version: 0 } },
  employeeHeader: { employeeId: 'sample', employeeNo: '71001', employeeName: '합성 사원', companyName: '합성 회사', employmentStatus: 'WORKING' },
  personnel: { version: 1, form: {} },
  personalDetails: { version: 2, form: {}, entries: [], appointments: [] },
  today: '2026-11-17',
};
const family = { id: 'family-id', kind: 'FAMILY', title: '자녀', detail: null, effectiveFrom: '2026-11-17',
  effectiveTo: null, revision: 3, familyName: '합성 자녀', familyBirthDate: '2010-10-01' };

it('stages edits and additions locally and saves them in one batch without a required reason', async () => {
  const data = { ...sample, personalDetails: { ...sample.personalDetails, entries: [family] } };
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(data)).mockResolvedValueOnce(response(data));
  const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="family" initialRecordId="family-id" fixedTab />);
  fireEvent.change(await view.findByLabelText('가족 이름'), { target: { value: '수정 가족' } });
  fireEvent.click(view.getByRole('button', { name: '변경 목록에 추가' }));
  fireEvent.click(view.getByRole('button', { name: '추가' }));
  fireEvent.change(view.getByLabelText('관계'), { target: { value: 'PARENT' } });
  fireEvent.click(view.getByRole('button', { name: '변경 목록에 추가' }));
  expect(request).toHaveBeenCalledTimes(1);
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('인사정보를 저장했습니다.');
  expect(request.mock.calls[1][0]).toBe('/admin/employees/sample/personnel/tabs/batch');
  const body = JSON.parse(request.mock.calls[1][1]?.body as string);
  expect(body.changes).toEqual([
    expect.objectContaining({ tab: 'family', recordId: 'family-id', operation: 'UPSERT', fields: expect.objectContaining({ familyName: '수정 가족' }) }),
    expect.objectContaining({ tab: 'family', operation: 'UPSERT', fields: expect.objectContaining({ relationship: 'PARENT', familyName: '', effectiveFrom: '' }) }),
  ]);
  expect(body.changeReason).toBeUndefined();
});

it('reuses the command after a transport failure without dropping the pending changes or shared reason', async () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'contact' } };
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(data))
    .mockRejectedValueOnce(new Error('연결이 끊겼습니다.')).mockResolvedValueOnce(response(data));
  const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="contact" fixedTab />);
  fireEvent.change(await view.findByLabelText('기본주소'), { target: { value: '합성 주소' } });
  fireEvent.change(view.getByLabelText('변경 사유'), { target: { value: '주소 정리' } });
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('연결이 끊겼습니다.');
  expect((view.getByLabelText('변경 사유') as HTMLTextAreaElement).value).toBe('주소 정리');
  expect((view.getByLabelText('기본주소') as HTMLInputElement).value).toBe('합성 주소');
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('인사정보를 저장했습니다.');
  expect(request.mock.calls[2][1]?.body).toBe(request.mock.calls[1][1]?.body);
});

function response(data: object = sample, status = 200) {
  return new Response(JSON.stringify({ page: 'org/personnel', csrf, data }),
    { status, headers: { 'Content-Type': 'application/json' } });
}

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it('인라인 인사기본에서 활성 직무를 선택하고 기존 직무도 현재값으로 유지한다', () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'basic' },
    personnel: { version: 1, form: { jobName: '기존 직무' } }, jobOptions: ['개발', '기획'] };
  const view = render(<PersonnelPage page="org/personnel" data={data} csrf={csrf} reload={() => {}} />);
  fireEvent.click(view.getByRole('button', { name: '변경' }));
  fireEvent.click(view.getByText('추가 관리 항목'));
  const job = view.getByRole('combobox', { name: '직무' }) as HTMLSelectElement;
  expect(Array.from(job.options, option => option.text)).toEqual(['미등록', '기존 직무 (현재값)', '개발', '기획']);
  expect(job.value).toBe('기존 직무');
  fireEvent.change(job, { target: { value: '기획' } });
  expect(new FormData(job.form!).get('jobName')).toBe('기획');
});

it('opens the active tab in a non-modal split, keeps the original available and protects a dirty edit', async () => {
  const view = render(<PersonnelPage page="org/personnel" data={sample} csrf={csrf} reload={() => {}} />);
  const readPanel = within(view.getByRole('tabpanel', { name: '가족사항' }));
  expect(readPanel.getAllByRole('button').map(button => button.textContent)).toEqual(['변경']);
  const trigger = readPanel.getByRole('button', { name: '변경' });
  trigger.focus();
  fireEvent.click(trigger);
  expect(view.queryByRole('dialog')).toBeNull();
  expect(view.getByRole('tabpanel', { name: '가족사항' })).toBeTruthy();
  const panel = within(view.getByRole('region', { name: '가족사항 변경' }));
  expect(document.activeElement).toBe(panel.getByRole('heading', { name: '가족사항 변경' }));
  fireEvent.click(panel.getByRole('button', { name: '추가' }));
  fireEvent.change(panel.getByLabelText('가족 이름'), { target: { value: '유지할 이름' } });
  const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(false).mockReturnValueOnce(true);
  fireEvent.click(view.getByRole('tab', { name: '학력사항' }));
  expect(view.getByRole('tab', { name: '가족사항' }).getAttribute('aria-selected')).toBe('true');
  expect((panel.getByLabelText('가족 이름') as HTMLInputElement).value).toBe('유지할 이름');
  fireEvent.click(panel.getByRole('button', { name: '닫기' }));
  expect(confirm).toHaveBeenCalledTimes(2);
  expect((panel.getByLabelText('가족 이름') as HTMLInputElement).value).toBe('유지할 이름');
  fireEvent.keyDown(panel.getByLabelText('가족 이름'), { key: 'Escape' });
  expect(view.queryByRole('region', { name: '가족사항 변경' })).toBeNull();
  expect(document.activeElement).toBe(view.getByRole('button', { name: '변경' }));
});

it('updates the original list when a record is edited in the split pane without navigating', async () => {
  const data = { ...sample, personalDetails: { ...sample.personalDetails, entries: [family] } };
  const updated = { ...data, personalDetails: { ...data.personalDetails, entries: [{ ...family, familyName: '저장된 이름' }] } };
  vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(updated));
  const view = render(<PersonnelPage page="org/personnel" data={data} csrf={csrf} reload={() => {}} />);
  fireEvent.click(view.getByRole('button', { name: '변경' }));
  const edit = within(view.getByRole('region', { name: '가족사항 변경' }));
  fireEvent.click(within(view.getByRole('tabpanel', { name: '가족사항' })).getByRole('button', { name: /합성 자녀.*기록 열기/ }));
  const name = edit.getByLabelText('가족 이름');
  expect(edit.queryByRole('button', { name: '복사' })).toBeNull();
  for (const action of ['취소', '저장', '변경 목록에 추가']) {
    expect(edit.getByRole('button', { name: action }).compareDocumentPosition(name) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  }
  fireEvent.change(name, { target: { value: '저장된 이름' } });
  fireEvent.change(edit.getByLabelText('변경 사유'), { target: { value: '저장 검증' } });
  fireEvent.click(edit.getByRole('button', { name: '저장' }));
  await view.findByText('인사정보를 저장했습니다.');
  fireEvent.click(edit.getByRole('button', { name: '닫기' }));
  const panel = within(view.getByRole('tabpanel', { name: '가족사항' }));
  expect(panel.getByText('저장된 이름')).toBeTruthy();
  expect(panel.queryByText('합성 자녀')).toBeNull();
});

it('edits existing contact values inside the original summary groups and returns to read mode after saving', async () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'contact' },
    personalDetails: { ...sample.personalDetails, form: { address: '기존 주소', mobilePhone: '010-0000-0000' } } };
  const updated = { ...data, personalDetails: { ...data.personalDetails, form: { mobilePhone: '010-0000-0000' } } };
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(updated));
  const view = render(<PersonnelPage page="org/personnel" data={data} csrf={csrf} reload={() => {}} />);
  expect(within(view.getByRole('region', { name: '주소 정보' })).getByText('기존 주소')).toBeTruthy();
  fireEvent.click(view.getByRole('button', { name: '변경' }));
  expect(view.queryByRole('dialog')).toBeNull();
  const address = within(view.getByRole('region', { name: '주소 정보' })).getByLabelText('주소') as HTMLInputElement;
  expect(address.value).toBe('기존 주소');
  expect((within(view.getByRole('region', { name: '연락 정보' })).getByLabelText('휴대전화') as HTMLInputElement).value)
    .toBe('010-0000-0000');
  expect(view.queryByRole('button', { name: '복사' })).toBeNull();
  for (const action of ['취소', '저장']) {
    expect(view.getByRole('button', { name: action }).compareDocumentPosition(address) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  }
  expect(view.queryByRole('button', { name: '변경 목록에 추가' })).toBeNull();
  fireEvent.change(address, { target: { value: '' } });
  fireEvent.change(view.getByLabelText('변경 사유'), { target: { value: '주소 정리' } });
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('인사정보를 저장했습니다.');
  expect(view.queryByRole('textbox', { name: '주소' })).toBeNull();
  expect(document.activeElement).toBe(view.getByRole('button', { name: '변경' }));
  const body = JSON.parse(request.mock.calls[0][1]?.body as string);
  expect(body.changes).toEqual([{ tab: 'contact', operation: 'UPSERT', fields: { address: '' } }]);
  expect(body.changeReason).toBe('주소 정리');
});

it('keeps the basic summary headings and restores the saved values when inline editing is cancelled', () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'basic',
    employee: { ...sample.adminPersonnel.employee, displayName: '합성 사원', joinedOn: '2026-01-03' } },
    personalDetails: { ...sample.personalDetails, form: { admissionType: 'EXPERIENCED', maritalStatus: 'UNKNOWN', englishName: 'Sample' } } };
  const request = vi.spyOn(globalThis, 'fetch');
  const view = render(<PersonnelPage page="org/personnel" data={data} csrf={csrf} reload={() => {}} />);
  fireEvent.click(view.getByRole('button', { name: '변경' }));
  const identity = within(view.getByRole('region', { name: '정보' }));
  expect((identity.getByLabelText('영문성명') as HTMLInputElement).value).toBe('Sample');
  expect(view.queryByRole('button', { name: '복사' })).toBeNull();
  const admission = within(view.getByRole('region', { name: '입사 정보' })).getByLabelText('입사구분') as HTMLSelectElement;
  expect(admission.value).toBe('EXPERIENCED');
  expect((within(view.getByRole('region', { name: '추가 정보' })).getByLabelText('결혼여부') as HTMLSelectElement).value).toBe('');
  fireEvent.change(admission, { target: { value: '' } });
  vi.spyOn(window, 'confirm').mockReturnValue(true);
  fireEvent.click(view.getByRole('button', { name: '취소' }));
  expect(within(view.getByRole('region', { name: '입사 정보' })).getByText('경력')).toBeTruthy();
  expect(view.queryByRole('combobox', { name: '입사구분' })).toBeNull();
  expect(request).not.toHaveBeenCalled();
});

it('keeps appointments read-only on the page and in the fixed panel', async () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'appointments', exportAllowed: true,
    organizations: [{ id: 'organization', code: 'DEMO-OPS', name: '합성 운영팀' }] },
    personalDetails: { ...sample.personalDetails, appointments: [{ id: 'old', organizationId: 'organization', organizationName: '합성 운영팀',
      validFrom: '2026-11-01', validTo: null, initial: true, editable: false }] } };
  vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(data));
  const page = render(<PersonnelPage page="org/personnel" data={data} csrf={csrf} reload={() => {}} />);
  expect(page.queryByRole('button', { name: '변경' })).toBeNull();
  page.unmount();
  const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="appointments" initialRecordId="old" fixedTab />);
  const panel = within(await view.findByRole('tabpanel', { name: '발령내역' }));
  expect(panel.queryByRole('button', { name: '삭제' })).toBeNull();
  expect(panel.queryByRole('button', { name: '저장' })).toBeNull();
  expect(panel.queryByRole('button', { name: /추가|소속 변경|기록 열기/ })).toBeNull();
  expect(panel.getByRole('button', { name: '다운로드' }).closest('form')?.getAttribute('action'))
    .toBe('/admin/employees/sample/personnel/tabs/appointments/export');
  expect(panel.getByText('합성 운영팀')).toBeTruthy();
  expect(view.queryByRole('tablist')).toBeNull();
});

it('starts inline name search and keeps the public demo record read-only', () => {
  const view = render(<PersonnelPage page="org/personnel"
    data={{ ...sample, adminPersonnel: { ...sample.adminPersonnel, editable: false },
      employeeHeader: { ...sample.employeeHeader, companyName: '로컬 합성 데모' } }}
    csrf={csrf} reload={() => {}} />);
  expect(view.queryByText('공유 데모 사원의 인사정보는 조회할 수 있습니다.')).toBeNull();
  expect(view.queryByText('로컬 합성 데모')).toBeNull();
  const panel = within(view.getByRole('tabpanel', { name: '가족사항' }));
  expect(panel.queryByRole('button', { name: /변경|추가|삭제|저장|다운로드/ })).toBeNull();
  expect(view.queryByRole('combobox', { name: '사원 검색' })).toBeNull();
  const name = view.getByRole('button', { name: '합성 사원 사원 변경' });
  const nameSlot = name.parentElement!;
  expect(name.querySelector('svg')).toBeNull();
  fireEvent.click(name);
  const search = view.getByRole('combobox', { name: '사원 검색' }) as HTMLInputElement;
  expect(search.parentElement).toBe(nameSlot);
  expect(search.value).toBe('');
  expect(search.getAttribute('placeholder')).toBeNull();
  expect(document.activeElement).toBe(search);
  fireEvent.keyDown(search, { key: 'Escape' });
  expect(document.activeElement).toBe(view.getByRole('button', { name: '합성 사원 사원 변경' }));
});

it('opens the selected contact form immediately and saves inside the fixed panel', async () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'contact' } };
  const saved = vi.fn();
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(data)).mockResolvedValueOnce(response(data));
  const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="contact" fixedTab onSaved={saved} />);
  const panel = within(await view.findByRole('tabpanel', { name: '주소·연락처' }));
  expect(view.queryByRole('tablist')).toBeNull();
  expect(panel.queryByRole('button', { name: '입력' })).toBeNull();
  fireEvent.change(panel.getByLabelText('기본주소'), { target: { value: '합성 주소' } });
  fireEvent.change(view.getByLabelText('변경 사유'), { target: { value: '합성 검증' } });
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  const notice = await view.findByText('인사정보를 저장했습니다.');
  expect(document.activeElement).toBe(notice);
  expect(saved.mock.calls[0][0].data.adminPersonnel.tab).toBe('contact');
  expect(request.mock.calls[0][0]).toBe('/admin/employees/sample/personnel?tab=contact');
  expect(request.mock.calls[1][0]).toBe('/admin/employees/sample/personnel/tabs/batch');
  const payload = JSON.parse(request.mock.calls[1][1]?.body as string);
  expect(payload.changes).toEqual([{ tab: 'contact', operation: 'UPSERT', fields: { address: '합성 주소' } }]);
  expect(payload.changeReason).toBe('합성 검증');
  expect(new Headers(request.mock.calls[1][1]?.headers).get('X-CSRF-TOKEN')).toBe('token');
});

it('copies the stored contact model even though the edit panel shows no read summary', async () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'contact' },
    personalDetails: { ...sample.personalDetails, form: { address: '저장 주소', postalCode: '12345' } } };
  vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(data));
  const writeText = vi.fn().mockResolvedValue(undefined);
  const previous = Object.getOwnPropertyDescriptor(navigator, 'clipboard');
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
  try {
    const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="contact" fixedTab />);
    const edit = await view.findByLabelText('기본주소');
    fireEvent.change(edit, { target: { value: '미저장 주소' } });
    expect(view.queryByText('저장 주소')).toBeNull();
    fireEvent.click(view.getByRole('button', { name: '복사' }));
    await view.findByText('현재 탭의 정보를 클립보드에 복사했습니다.');
    expect(writeText).toHaveBeenCalledWith(expect.stringContaining('주소  저장 주소'));
    expect(writeText.mock.calls[0][0]).not.toContain('미저장 주소');
  } finally {
    if (previous) Object.defineProperty(navigator, 'clipboard', previous);
    else Reflect.deleteProperty(navigator, 'clipboard');
  }
});

it('retains the unsaved fixed-panel fields and conflict version after a rejected save', async () => {
  const data = { ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'contact' } };
  const dirty = vi.fn();
  const saved = vi.fn();
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(data)).mockResolvedValueOnce(response({
    ...data, error: '연락처가 변경되었습니다.', tabConflict: true,
    personalDetails: { ...data.personalDetails, version: 3, form: { address: '최신 주소' } },
    tabDraft: { address: '보존할 주소', reason: '충돌 확인', detailsVersion: '2', commandId: 'command-id' },
  }, 409)).mockResolvedValueOnce(response(data));
  const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="contact" fixedTab onDirtyChange={dirty} onSaved={saved} />);
  fireEvent.change(await view.findByLabelText('기본주소'), { target: { value: '보존할 주소' } });
  fireEvent.change(view.getByLabelText('변경 사유'), { target: { value: '충돌 확인' } });
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('연락처가 변경되었습니다.');
  expect((view.getByLabelText('기본주소') as HTMLInputElement).value).toBe('보존할 주소');
  expect((view.getByRole('button', { name: '저장' }) as HTMLButtonElement).disabled).toBe(true);
  expect(dirty).toHaveBeenLastCalledWith(true);
  expect(saved).not.toHaveBeenCalled();
  fireEvent.click(view.getByRole('button', { name: '최신값 확인 후 목록 유지' }));
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('인사정보를 저장했습니다.');
  const retried = JSON.parse(request.mock.calls[2][1]?.body as string);
  expect(retried.detailsVersion).toBe(3);
  expect(retried.changes[0].fields).toEqual({ address: '보존할 주소' });
});

it('opens a specific family record cleanly and saves an update or deletion against its identifier', async () => {
  const data = { ...sample, personalDetails: { ...sample.personalDetails, entries: [family] } };
  const updated = { ...data, personalDetails: { ...data.personalDetails, entries: [{ ...family, familyName: '수정 자녀' }] } };
  const dirty = vi.fn();
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response(data))
    .mockResolvedValueOnce(response(updated)).mockResolvedValueOnce(response(sample));
  const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="family" initialRecordId="family-id" fixedTab onDirtyChange={dirty} />);
  const name = await view.findByLabelText('가족 이름') as HTMLInputElement;
  expect(name.value).toBe('합성 자녀');
  expect((view.getByLabelText('가족 생년월일') as HTMLInputElement).value).toBe('2010-10-01');
  expect(dirty).toHaveBeenLastCalledWith(false);
  fireEvent.change(name, { target: { value: '수정 자녀' } });
  fireEvent.change(view.getByLabelText('변경 사유'), { target: { value: '수정 검증' } });
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('인사정보를 저장했습니다.');
  const edited = JSON.parse(request.mock.calls[1][1]?.body as string);
  expect(edited.changes[0]).toMatchObject({ recordId: 'family-id', operation: 'UPSERT', fields: { familyName: '수정 자녀' } });
  expect(edited.changes[0].fields.count).toBeUndefined();
  fireEvent.click(view.getByText('수정 자녀'));
  fireEvent.click(view.getByRole('button', { name: '복사' }));
  expect((view.getByLabelText('가족 이름') as HTMLInputElement).value).toBe('수정 자녀');
  fireEvent.click(view.getByRole('button', { name: '변경 목록에 추가' }));
  fireEvent.click(view.getByRole('button', { name: /기록 열기/ }));
  fireEvent.click(view.getByRole('button', { name: '삭제' }));
  expect(view.queryByLabelText('가족 이름')).toBeNull();
  fireEvent.change(view.getByLabelText('변경 사유'), { target: { value: '삭제 검증' } });
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('인사정보를 저장했습니다.');
  const deleted = JSON.parse(request.mock.calls[2][1]?.body as string);
  expect(deleted.changes).toEqual([
    expect.objectContaining({ operation: 'UPSERT', fields: expect.objectContaining({ familyName: '수정 자녀' }) }),
    { tab: 'family', operation: 'DELETE', recordId: 'family-id' },
  ]);
  expect(deleted.changes[0].recordId).toBeUndefined();
  expect(deleted.detailsVersion).toBe(2);
});

it('shows structured school details and retains a saved legacy description', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(response({
    ...sample, adminPersonnel: { ...sample.adminPersonnel, tab: 'education' },
    personalDetails: { ...sample.personalDetails, entries: [
      { id: 'univ', kind: 'EDUCATION', title: '합성 대학', detail: '기존 상세', effectiveFrom: '2013-03-01',
        educationLevel: 'BACHELOR', major: '통계학', educationStatus: 'GRADUATED', revision: 2 },
      { id: 'old-univ', kind: 'EDUCATION', title: '기존 학교', detail: '전공 및 수료 정보', effectiveFrom: '2010-03-01', revision: 1 },
    ] },
  }));
  const view = render(<AdminPersonnelEditor employeeId="sample" initialTab="education" fixedTab />);
  const table = within(await view.findByRole('table', { name: '학력사항' }));
  for (const value of ['학사', '통계학', '졸업', '기존 상세']) expect(table.getByText(value)).toBeTruthy();
  fireEvent.click(table.getByRole('button', { name: /기존 학교.*기록 열기/ }));
  const major = view.getByLabelText('전공') as HTMLInputElement;
  expect(major.value).toBe('');
  expect(within(major.form!).getByText('전공 및 수료 정보')).toBeTruthy();
});
