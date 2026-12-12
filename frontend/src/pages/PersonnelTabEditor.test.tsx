// @vitest-environment jsdom
import type { ComponentProps, FormEvent } from 'react';
import { cleanup, fireEvent, render, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { PersonnelTabEditor } from './PersonnelTabEditor';

const today = '2026-12-02';
const fixture: ComponentProps<typeof PersonnelTabEditor> = {
  tab: 'family', today, busy: false, cancel: vi.fn(),
  selection: { tab: 'family', editable: true, exportAllowed: true,
    employee: { id: 'sample', displayName: '합성 사원', joinedOn: today, leftOn: null, active: true, version: 3 } },
  personnel: { employeeId: 'sample', today, version: 1, statusHistory: [],
    form: { birthDate: null, gradeName: null, positionName: null, jobName: null, employmentStatus: 'UNKNOWN',
      effectiveFrom: today, expectedVersion: 1, reason: '', commandId: 'fixture', photoAction: 'KEEP', photoData: '' } },
  details: { employeeId: 'sample', version: 2, form: {}, entries: [], appointments: [] },
};
afterEach(cleanup);

function show(props: Partial<ComponentProps<typeof PersonnelTabEditor>> = {}) {
  const submit = vi.fn((event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    return new FormData(event.currentTarget);
  });
  return { ...render(<PersonnelTabEditor {...fixture} {...props} onSubmit={submit} />), submit };
}

it('가족 양식은 관계를 요구하고 선택 입력은 비워 둘 수 있다', () => {
  const view = show();
  const relative = within(view.getByRole('group', { name: '가족 정보' }));
  const name = relative.getByLabelText<HTMLInputElement>('가족 이름');
  const relationship = relative.getByLabelText<HTMLSelectElement>('관계');
  const birth = relative.getByLabelText<HTMLInputElement>('가족 생년월일');
  expect(name.closest('.wl-input-sheet')).toBeTruthy();
  expect(name.required).toBe(false);
  expect(relationship.required).toBe(true);
  expect(relationship.value).toBe('');
  expect(birth.required).toBe(false);
  expect(birth.max).toBe(today);
  expect(view.queryByLabelText('인원')).toBeNull();
  expect(view.getByText('적용 기간').closest('details')?.open).toBe(false);
  fireEvent.blur(relationship);
  expect(relationship.getAttribute('aria-invalid')).toBe('true');
  expect(document.getElementById(relationship.getAttribute('aria-describedby')!)?.textContent).toBe('필수 항목을 입력해 주세요.');

  fireEvent.change(name, { target: { value: '합성 가족' } });
  fireEvent.change(relationship, { target: { value: 'CHILD' } });
  fireEvent.change(birth, { target: { value: '2026-12-03' } });
  fireEvent.submit(name.form!);
  expect(view.submit).not.toHaveBeenCalled();
  expect(document.activeElement).toBe(birth);
  expect(birth.getAttribute('aria-invalid')).toBe('true');

  fireEvent.change(birth, { target: { value: '2005-04-05' } });
  fireEvent.submit(name.form!);
  const saved = view.submit.mock.results[0].value;
  expect(saved.get('relationship')).toBe('CHILD');
  expect(saved.get('familyName')).toBe('합성 가족');
  expect(saved.get('familyBirthDate')).toBe('2005-04-05');
  expect(saved.get('effectiveFrom')).toBe('');
  expect(saved.has('count')).toBe(false);
  expect(saved.has('reason')).toBe(false);
});

it('학력 양식은 구조화된 선택값을 복원하고 졸업일과 빈값을 검증한다', () => {
  const view = show({ tab: 'education', draft: {
    recordId: 'education-1', operation: 'UPDATE', title: '합성 대학', educationLevel: 'BACHELOR',
    major: '정보학', educationStatus: 'GRADUATED', effectiveFrom: '2018-03-01', effectiveTo: '2022-02-01',
    detailsVersion: '2', commandId: 'old-command', reason: '합성 학력 변경',
  } });
  const study = within(view.getByRole('group', { name: '학력 정보' }));
  const school = study.getByLabelText<HTMLInputElement>('학교명');
  expect(study.getByLabelText<HTMLSelectElement>('학력 구분').value).toBe('BACHELOR');
  expect(study.getByLabelText<HTMLInputElement>('전공').value).toBe('정보학');
  expect(study.getByLabelText<HTMLSelectElement>('학적 상태').value).toBe('GRADUATED');
  expect(study.getByLabelText<HTMLInputElement>('입학일').value).toBe('2018-03-01');
  const graduation = study.getByLabelText<HTMLInputElement>('졸업일');
  fireEvent.change(graduation, { target: { value: '2018-02-01' } });
  fireEvent.blur(graduation);
  expect(study.getByText('졸업일은 입학일보다 빠를 수 없습니다.')).toBeTruthy();
  fireEvent.submit(school.form!);
  expect(view.submit).not.toHaveBeenCalled();
  fireEvent.change(graduation, { target: { value: '' } });
  fireEvent.change(study.getByLabelText('학력 구분'), { target: { value: '' } });
  fireEvent.submit(school.form!);
  const saved = view.submit.mock.results[0].value;
  expect(saved.get('educationLevel')).toBe('');
  expect(saved.get('educationStatus')).toBe('GRADUATED');
  expect(saved.get('effectiveTo')).toBe('');
});

it('기본사항은 기존 재직·입사·보훈 선택값을 복원하고 미등록 값을 비워 둔다', () => {
  const view = show({ tab: 'basic',
    personnel: { ...fixture.personnel, form: { ...fixture.personnel.form, employmentStatus: 'ON_LEAVE', gradeName: '부장' } },
    details: { ...fixture.details, form: { admissionType: 'TRANSFER', veteranStatus: 'NO', maritalStatus: 'UNKNOWN' } },
  });
  expect((view.getByLabelText('재직 상태') as HTMLSelectElement).value).toBe('ON_LEAVE');
  expect((view.getByLabelText('입사구분') as HTMLSelectElement).value).toBe('TRANSFER');
  expect((view.getByLabelText('보훈여부') as HTMLSelectElement).value).toBe('NO');
  expect((view.getByLabelText('결혼여부') as HTMLSelectElement).value).toBe('');
  const grade = view.getByLabelText('직급') as HTMLInputElement;
  expect(grade.value).toBe('부장');
  fireEvent.change(view.getByLabelText('보훈여부'), { target: { value: '' } });
  fireEvent.submit(grade.form!);
  expect(view.submit.mock.results[0].value.get('veteranStatus')).toBe('');
});

it.each([
  ['qualification', '자격 정보', '자격명', '발급기관'],
  ['language', '어학 정보', '어학 항목', '등급 또는 점수'],
] as const)('%s 양식이 날짜와 자료의 역할을 구분한다', (tab, group, title, detail) => {
  const view = show({ tab });
  const fields = within(view.getByRole('group', { name: group }));
  expect(fields.getByLabelText(title).getAttribute('name')).toBe('title');
  expect(fields.getByLabelText(detail).getAttribute('name')).toBe('detail');
  expect(fields.getByLabelText('취득일').getAttribute('name')).toBe('effectiveFrom');
  expect(fields.getByLabelText('만료일').getAttribute('name')).toBe('effectiveTo');
});

it('주소와 연락처를 두 그룹으로 나누고 읽기에서 가져온 값은 변경 전까지 초안으로 표시하지 않는다', () => {
  const dirty = vi.fn();
  const view = show({ tab: 'contact', draft: { address: '합성 주소' }, initialDirty: false, onDirtyChange: dirty });
  const address = within(view.getByRole('group', { name: '주소' }));
  expect(address.getByLabelText<HTMLInputElement>('기본주소').value).toBe('합성 주소');
  expect(address.getByLabelText('우편번호')).toBeTruthy();
  const contact = within(view.getByRole('group', { name: '연락처' }));
  expect(contact.getByLabelText('휴대전화')).toBeTruthy();
  expect(contact.getByLabelText('연락 이메일')).toBeTruthy();
  expect(dirty).toHaveBeenLastCalledWith(false);
  fireEvent.change(contact.getByLabelText('휴대전화'), { target: { value: '010-0000-0000' } });
  expect(dirty).toHaveBeenLastCalledWith(true);
});
