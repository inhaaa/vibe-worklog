// @vitest-environment jsdom
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { App } from '../App';
import type { PageEnvelope } from '../types';
import { AppointmentsPage, HiringPage } from './OnboardingPage';

const draft = { id: 'draft', displayName: '신규 사원', joinedOn: '2026-12-10', birthDate: '1996-10-09', version: 1, state: 'PLANNED', appointmentPending: false };
const numbered = { ...draft, version: 2, reservedEmployeeNo: '26017' };
const waiting = { ...numbered, appointmentPending: true };
const data = {
  today: '2026-12-02', rows: [draft], page: 0, detail: draft, form: { commandId: 'command' },
  organizations: [{ id: 'org', code: 'DEV', name: '개발', version: 3 }],
  scheduleVersions: [{ id: 'schedule', templateName: '주간', revision: 1, validFrom: '2026-11-01', templateVersion: 4 }],
};

afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); window.history.replaceState(null, '', '/'); });

it('채용 상세 상단에서 신규 입력과 기본정보 저장을 제공한다', () => {
  const view = render(<HiringPage data={{ onboarding: { ...data, detail: numbered, rows: [numbered] } }} />);
  expect(view.getByRole('heading', { name: '채용자 등록', level: 1 })).toBeTruthy();
  expect(view.getByLabelText('생년월일')).toBeTruthy();
  expect(view.getByLabelText('생년월일').closest('.wl-form-table')?.getAttribute('data-columns')).toBe('2');
  expect(view.queryByLabelText('최초 소속')).toBeNull();
  expect(view.queryByLabelText('최초 근무')).toBeNull();
  expect(view.queryByRole('button', { name: '입사 확정' })).toBeNull();
  const save = view.getByRole('button', { name: '저장' }) as HTMLButtonElement;
  expect(save.parentElement?.contains(view.getByRole('link', { name: '신규 입력' }))).toBe(true);
  expect(save.form?.getAttribute('action')).toBe('/admin/employees/onboarding/hiring/draft/changes');
  expect(new FormData(save.form!).get('expectedVersion')).toBe('2');
  expect(view.queryByRole('button', { name: '발령처리로 보내기' })).toBeNull();
  expect(view.queryByRole('button', { name: '채용 철회' })).toBeNull();
  expect(view.getByRole('region', { name: '채용 요약' })).toBeTruthy();
});

it('채용 행 선택은 상세 열기와 분리되며 사번 생성·가발령은 각 상태의 배치 명령이다', () => {
  const other = { ...draft, id: 'other', displayName: '다른 사원', version: 3 };
  const reserved = { ...numbered, id: 'numbered', displayName: '사번 발급자' };
  const filters = { q: '합성', state: 'PLANNED', from: '2026-12-01', to: '2026-12-31', page: 1 };
  const view = render(<HiringPage data={{ onboarding: { ...data, ...filters, rows: [draft, other, reserved] } }} />);
  const roster = within(view.getByRole('region', { name: '채용 목록' }));
  const first = roster.getByRole('checkbox', { name: '신규 사원 선택' });
  const second = roster.getByRole('checkbox', { name: '다른 사원 선택' });
  const numberedRow = roster.getByRole('checkbox', { name: '사번 발급자 선택' });
  const activate = vi.fn((event: MouseEvent) => event.preventDefault());
  roster.getByRole('link', { name: '신규 사원' }).addEventListener('click', activate);
  expect(roster.getByRole('columnheader', { name: 'No' })).toBeTruthy();
  const generate = roster.getByRole('button', { name: '사번생성' }) as HTMLButtonElement;
  const send = roster.getByRole('button', { name: '가발령처리' }) as HTMLButtonElement;
  expect(generate.disabled).toBe(true);
  fireEvent.click(first.closest('label')!);
  fireEvent.click(second);
  expect(activate).not.toHaveBeenCalled();
  expect(generate.disabled).toBe(false);
  expect(send.disabled).toBe(true);
  const generated = new FormData(generate.form!, generate);
  expect(generated.get('action')).toBe('GENERATE_NUMBER');
  expect(generated.get('commandId')).toBeTruthy();
  expect(JSON.parse(String(generated.get('rows')))).toEqual([{ id: 'draft', expectedVersion: 1 }, { id: 'other', expectedVersion: 3 }]);
  expect(generate.form!.getAttribute('action')).toContain('/admin/employees/onboarding/hiring/batch?');
  expect(Object.fromEntries(new URL(generate.form!.action).searchParams)).toEqual({ ...filters, page: '1' });
  fireEvent.click(first);
  fireEvent.click(second);
  fireEvent.click(numberedRow);
  expect(first).toHaveProperty('checked', false);
  expect(generate.disabled).toBe(true);
  expect(send.disabled).toBe(false);
  expect(new FormData(send.form!, send).get('action')).toBe('SEND_TO_APPOINTMENTS');
  expect(roster.queryByRole('cell', { name: '발령 대기' })).toBeNull();
});

it('채용 삭제는 확인을 취소하면 선택을 유지하고 승인 시 한 번만 발송한다', async () => {
  history.replaceState(null, '', '/admin/employees/hiring');
  const initial: PageEnvelope = {
    page: 'org/hiring', csrf: { token: 'test', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' },
    data: { workspacePrincipal: { roles: ['ATTENDANCE_ADMIN'] },
      workspaceEmployee: { employeeName: '합성 관리자', companyName: '합성 회사' }, onboarding: data },
  };
  const fetcher = vi.fn<typeof fetch>().mockImplementation(() => new Promise(() => {}));
  vi.stubGlobal('fetch', fetcher);
  const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
  const view = render(<App initial={initial} />);
  const roster = within(view.getByRole('region', { name: '채용 목록' }));
  const selection = roster.getByRole('checkbox', { name: '신규 사원 선택' });
  const deletion = roster.getByRole<HTMLButtonElement>('button', { name: '삭제' });
  // Chromium resolves form.action to the named submitter controls on this form.
  const form = deletion.form!;
  Object.defineProperty(form, 'action', { value: form.elements.namedItem('action') });
  fireEvent.click(selection);
  fireEvent.click(deletion);
  expect(confirm).toHaveBeenCalledTimes(1);
  expect(selection).toHaveProperty('checked', true);
  expect(fetcher).not.toHaveBeenCalled();
  fireEvent.click(deletion);
  await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
  expect(new URL(String(fetcher.mock.calls[0][0])).pathname).toBe('/admin/employees/onboarding/hiring/batch');
  const submitted = fetcher.mock.calls[0][1]?.body as URLSearchParams;
  expect(submitted.get('action')).toBe('DELETE');
  expect(submitted.get('_csrf')).toBe('test');
  expect(JSON.parse(String(submitted.get('rows')))).toEqual([{ id: 'draft', expectedVersion: 1 }]);
});

it('가발령 대기 중인 채용 건도 기본정보를 저장하거나 선택해 삭제할 수 있다', () => {
  const view = render(<HiringPage data={{ onboarding: { ...data, rows: [waiting], detail: waiting } }} />);
  const roster = within(view.getByRole('region', { name: '채용 목록' }));
  const editor = within(view.getByRole('region', { name: '채용 상세' }));
  const save = editor.getByRole('button', { name: '저장' }) as HTMLButtonElement;
  expect(editor.getByLabelText('이름')).toHaveProperty('value', waiting.displayName);
  expect(new FormData(save.form!).get('expectedVersion')).toBe('2');
  const checkbox = roster.getByRole('checkbox', { name: '신규 사원 선택' });
  expect(checkbox).toHaveProperty('disabled', false);
  fireEvent.click(checkbox);
  expect(roster.getByRole('button', { name: '삭제' })).toHaveProperty('disabled', false);
  expect(roster.getByRole('button', { name: '사번생성' })).toHaveProperty('disabled', true);
  expect(roster.getByRole('button', { name: '가발령처리' })).toHaveProperty('disabled', true);
});

it('발령 단계는 예약 사번을 보여 주고 조직과 근무 검토 버전을 전송한다', () => {
  const view = render(<AppointmentsPage data={{ onboarding: { ...data, detail: waiting } }} />);
  expect(view.getByRole('heading', { name: '발령처리', level: 1 })).toBeTruthy();
  const button = view.getByRole('button', { name: '발령 확정' }) as HTMLButtonElement;
  expect(button.form?.getAttribute('action')).toBe('/admin/employees/onboarding/appointments/draft/confirm');
  const form = within(button.form!);
  expect(form.getByText('26017')).toBeTruthy();
  expect(form.queryByRole('checkbox')).toBeNull();
  expect(view.queryByRole('button', { name: '채용으로 되돌리기' })).toBeNull();
  expect(form.getByLabelText('소속').closest('.wl-form-table')?.getAttribute('data-columns')).toBe('2');
  fireEvent.change(form.getByLabelText('소속'), { target: { value: 'org' } });
  fireEvent.change(form.getByLabelText('근무 기준'), { target: { value: 'schedule' } });
  const saved = new FormData(button.form!);
  expect(saved.get('expectedOrganizationVersion')).toBe('3');
  expect(saved.get('expectedTemplateVersion')).toBe('4');
  expect(saved.get('expectedVersion')).toBe('2');
  expect(saved.has('employeeNo')).toBe(false);
});

it.each([
  ['채용 목록', HiringPage], ['발령 목록', AppointmentsPage],
] as const)('%s에서 일반 셀 클릭은 이름 링크를 활성화하고 수정키 클릭은 건너뛴다', (title, Page) => {
  const view = render(<Page data={{ onboarding: { ...data, detail: null, rows: [waiting] } }} />);
  const roster = within(view.getByRole('region', { name: title }));
  const link = roster.getByRole('link', { name: '신규 사원' });
  const activate = vi.fn((event: MouseEvent) => event.preventDefault());
  link.addEventListener('click', activate);
  const date = roster.getByRole('cell', { name: waiting.joinedOn });
  for (const options of [{ button: 1 }, { ctrlKey: true }, { metaKey: true }, { shiftKey: true }, { altKey: true }]) {
    fireEvent.click(date, options);
  }
  expect(activate).not.toHaveBeenCalled();
  fireEvent.click(date);
  fireEvent.click(roster.getByRole('cell', { name: '26017' }));
  expect(activate).toHaveBeenCalledTimes(2);
  fireEvent.click(link, { ctrlKey: true });
  expect(activate).toHaveBeenCalledTimes(3);
});

it('채용 행의 셀에서 이동할 때도 미저장 확인과 상세 주소를 유지한다', async () => {
  const firstPath = '/admin/employees/hiring/draft?q=%ED%95%A9%EC%84%B1';
  window.history.replaceState(null, '', firstPath);
  const other = { ...draft, id: 'other', displayName: '다른 사원', joinedOn: '2026-12-11' };
  const initial: PageEnvelope = {
    page: 'org/hiring', csrf: { token: 'test', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' },
    data: { workspacePrincipal: { roles: ['ATTENDANCE_ADMIN'] },
      workspaceEmployee: { employeeName: '합성 관리자', companyName: '합성 회사' },
      onboarding: { ...data, rows: [draft, other], q: '합성' } },
  };
  const result = new Response(JSON.stringify({ ...initial,
    data: { ...initial.data, onboarding: { ...data, rows: [draft, other], detail: other, q: '합성' } },
  }), { headers: { 'Content-Type': 'application/vnd.worklog.page+json' } });
  Object.defineProperty(result, 'url', { value: location.origin + '/admin/employees/hiring/other?q=%ED%95%A9%EC%84%B1' });
  const fetcher = vi.fn<typeof fetch>().mockResolvedValue(result);
  vi.stubGlobal('fetch', fetcher);
  const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
  const view = render(<App initial={initial} />);
  const name = view.getByLabelText('이름');
  fireEvent.change(name, { target: { value: '미저장 이름' } });
  const date = within(view.getByRole('region', { name: '채용 목록' })).getByRole('cell', { name: other.joinedOn });
  fireEvent.click(date);
  expect(confirm).toHaveBeenCalledTimes(1);
  expect(fetcher).not.toHaveBeenCalled();
  expect(name).toHaveProperty('value', '미저장 이름');
  fireEvent.click(date);
  const heading = await view.findByRole('heading', { name: other.displayName });
  expect(view.getByRole('region', { name: '채용 상세' }).contains(heading)).toBe(true);
  expect(confirm).toHaveBeenCalledTimes(2);
  expect(fetcher).toHaveBeenCalledTimes(1);
  expect(location.pathname + location.search + location.hash).toBe('/admin/employees/hiring/other?q=%ED%95%A9%EC%84%B1#onboarding-editor');
});

it('채용 저장과 발령 확정의 비고는 선택이고 기존 입력 키를 사용한다', () => {
  const view = render(<HiringPage data={{ onboarding: data }} />);
  const expectNotes = (actions: string[]) => {
    for (const action of actions) {
      const form = (view.getByRole('button', { name: action }) as HTMLButtonElement).form!;
      const note = within(form).getByLabelText('비고');
      expect(note).toHaveProperty('required', false);
      expect(new FormData(form).get('reason')).toBe('');
      fireEvent.change(note, { target: { value: '합성 비고' } });
      expect(new FormData(form).get('reason')).toBe('합성 비고');
    }
  };
  expectNotes(['저장']);
  view.rerender(<AppointmentsPage data={{ onboarding: { ...data, detail: waiting } }} />);
  expectNotes(['발령 확정']);
  view.rerender(<AppointmentsPage data={{ onboarding: { ...data, detail: { ...waiting,
    state: 'CONFIRMED', employeeId: 'employee', note: '합성 확정 비고', decisionReason: '레거시 사유',
  } } }} />);
  expect(view.getByText('비고')).toBeTruthy();
  expect(view.getByText('합성 확정 비고')).toBeTruthy();
  expect(view.queryByText('처리 사유')).toBeNull();
  expect(view.queryByText('레거시 사유')).toBeNull();
});

it('최초 발령 취소 이후 같은 후보와 사번을 수정해 다시 확정할 수 있다', () => {
  const confirmed = { ...waiting, state: 'CONFIRMED', employeeId: 'employee', employeeNo: '26017', version: 4, cancelAllowed: true };
  const view = render(<AppointmentsPage data={{ onboarding: { ...data, detail: confirmed, rows: [confirmed] } }} />);
  expect(view.getByRole('button', { name: '확정 취소' })).toBeTruthy();
  const reopened = { ...waiting, version: 5, employeeId: 'employee', reservedEmployeeNo: '26017' };
  view.rerender(<AppointmentsPage data={{ onboarding: { ...data, detail: reopened, rows: [reopened] } }} />);
  const submit = view.getByRole('button', { name: '발령 확정' }) as HTMLButtonElement;
  expect(submit.form?.getAttribute('action')).toBe('/admin/employees/onboarding/appointments/draft/confirm');
  expect(new FormData(submit.form!).get('expectedVersion')).toBe('5');
  expect(within(submit.form!).getByText('26017')).toBeTruthy();
  expect(view.getByRole('link', { name: '채용 기본정보 열기' }).getAttribute('href')).toBe('/admin/employees/hiring/draft');
  expect(view.queryByRole('button', { name: '확정 취소' })).toBeNull();
  expect(view.getByRole('region', { name: '발령 요약' })).toBeTruthy();
});

it('취소 가능한 최초 발령에 버전과 선택 비고가 있는 확정 취소를 표시한다', () => {
  const detail = { ...waiting, state: 'CONFIRMED', employeeId: 'employee', version: 3, cancelAllowed: true };
  const onboarding = { ...data, detail, q: '신규', from: '2026-12-02' };
  const view = render(<AppointmentsPage data={{ onboarding }} />);
  const button = view.getByRole('button', { name: '확정 취소' }) as HTMLButtonElement;
  expect(button.form?.getAttribute('action')).toBe('/admin/employees/onboarding/appointments/draft/cancel?q=%EC%8B%A0%EA%B7%9C&from=2026-12-02');
  const values = new FormData(button.form!);
  expect(values.get('expectedVersion')).toBe('3');
  expect(values.get('commandId')).toBeTruthy();
  const note = within(button.form!).getByLabelText('비고');
  expect(note).toHaveProperty('required', false);
  expect(values.get('reason')).toBe('');
  fireEvent.change(note, { target: { value: '합성 취소 비고' } });
  expect(new FormData(button.form!).get('reason')).toBe('합성 취소 비고');
  view.rerender(<AppointmentsPage data={{ onboarding: { ...onboarding, action: 'CANCEL', retrySameCommand: true,
    form: { commandId: 'retry-cancel', reason: '합성 취소 비고' },
  }, error: '합성 취소 오류' }} />);
  const retry = view.getByRole('button', { name: '확정 취소' }) as HTMLButtonElement;
  expect(new FormData(retry.form!).get('reason')).toBe('합성 취소 비고');
  expect(new FormData(retry.form!).get('commandId')).toBe('retry-cancel');

  view.rerender(<AppointmentsPage data={{ onboarding: { ...onboarding, detail: { ...detail, cancelAllowed: false } } }} />);
  expect(view.queryByRole('button', { name: '확정 취소' })).toBeNull();
  view.rerender(<AppointmentsPage data={{ onboarding: { ...onboarding, publicDemo: true } }} />);
  expect(view.queryByRole('button', { name: '확정 취소' })).toBeNull();
  view.rerender(<AppointmentsPage data={{ onboarding: { ...onboarding, detail: waiting } }} />);
  expect(view.queryByRole('button', { name: '확정 취소' })).toBeNull();
});

it('확정 취소 이력은 목록과 상세에 남고 다시 확정할 수 없다', () => {
  const cancelled = { ...waiting, state: 'CANCELLED', employeeId: 'employee', cancelAllowed: false };
  const view = render(<AppointmentsPage data={{ onboarding: { ...data, detail: cancelled, rows: [cancelled], state: 'CANCELLED' } }} />);
  expect(view.getByLabelText('상태')).toHaveProperty('value', 'CANCELLED');
  expect(within(view.getByRole('region', { name: '발령 목록' })).getByRole('cell', { name: '확정 취소' })).toBeTruthy();
  expect(within(view.getByRole('region', { name: '발령 상세' })).getByText('확정 취소')).toBeTruthy();
  expect(view.queryByRole('button', { name: '발령 확정' })).toBeNull();
  expect(view.queryByRole('button', { name: '확정 취소' })).toBeNull();
});

it('공개 데모와 아직 전달하지 않은 채용 건에는 발령 명령이 없다', () => {
  const view = render(<AppointmentsPage data={{ onboarding: data }} />);
  expect(view.queryByRole('button', { name: '발령 확정' })).toBeNull();
  view.rerender(<AppointmentsPage data={{ onboarding: { ...data, detail: waiting, publicDemo: true } }} />);
  expect(view.queryByRole('button', { name: '발령 확정' })).toBeNull();
});

it('채용 상세를 여는 동안 날짜와 목록을 유지하며 선택·저장·신규 입력 링크에 조회 조건을 전달한다', () => {
  const filters = { q: '신규', state: 'PLANNED', from: '2026-12-01', to: '2026-12-31', page: 2, hasNext: true };
  const view = render(<HiringPage data={{ onboarding: { ...data, ...filters,
    rows: [draft, { ...draft, id: 'other', displayName: '다른 사원' }] } }} />);
  const roster = within(view.getByRole('region', { name: '채용 목록' }));
  const filtersBar = view.getByRole('search', { name: '채용 검색' });
  expect(filtersBar.closest('.t-onboarding-workspace')).toBeNull();
  expect(roster.getByRole('table').closest('.t-sheet-compact')).toBeTruthy();
  expect((within(filtersBar).getByLabelText('입사 예정일 시작') as HTMLInputElement).value).toBe(filters.from);
  expect((within(filtersBar).getByLabelText('입사 예정일 종료') as HTMLInputElement).value).toBe(filters.to);
  expect(roster.getByRole('link', { name: '신규 사원' }).getAttribute('aria-current')).toBe('page');
  const row = new URL((roster.getByRole('link', { name: '다른 사원' }) as HTMLAnchorElement).href);
  expect(row.pathname).toBe('/admin/employees/hiring/other');
  expect(row.hash).toBe('#onboarding-editor');
  expect([...row.searchParams.entries()]).toEqual(Object.entries(filters).slice(0, 5).map(([key, value]) => [key, String(value)]));
  const next = new URL((roster.getByRole('link', { name: '다음' }) as HTMLAnchorElement).href);
  expect(next.searchParams.get('page')).toBe('3');
  const editor = within(view.getByRole('region', { name: '채용 상세' }));
  const create = new URL((editor.getByRole('link', { name: '신규 입력' }) as HTMLAnchorElement).href);
  expect(create.pathname).toBe('/admin/employees/hiring');
  expect(create.search).toBe(row.search);
  expect(create.hash).toBe(row.hash);
  const save = editor.getByRole('button', { name: '저장' }) as HTMLButtonElement;
  expect(new URL(save.form!.action).search).toBe(row.search);
});

it('발령 목록에서 대기자를 선택해야 확정 폼이 열리고 선택 후에도 목록이 남는다', () => {
  const initial = { ...data, rows: [waiting], detail: null, from: '2026-12-02' };
  const view = render(<AppointmentsPage data={{ onboarding: initial }} />);
  const list = within(view.getByRole('region', { name: '발령 목록' }));
  expect(view.getByRole('search', { name: '발령 검색' }).closest('.t-onboarding-workspace')).toBeNull();
  expect(within(view.getByRole('region', { name: '발령 상세' })).getByRole('link', { name: '재직자 발령' })
    .getAttribute('href')).toBe('/admin/employees/appointments/new');
  const href = new URL((list.getByRole('link', { name: '신규 사원' }) as HTMLAnchorElement).href);
  expect(href.hash).toBe('#onboarding-editor');
  expect(href.searchParams.get('from')).toBe('2026-12-02');
  expect(list.getByRole('cell', { name: '발령 대기' })).toBeTruthy();
  expect(view.queryByRole('button', { name: '발령 확정' })).toBeNull();
  expect(within(view.getByRole('region', { name: '발령 상세' })).getByText('발령 대기자 또는 확정 이력을 선택해 주세요.')).toBeTruthy();
  view.rerender(<AppointmentsPage data={{ onboarding: { ...initial, detail: waiting } }} />);
  expect(within(view.getByRole('region', { name: '발령 목록' }))
    .getByRole('link', { name: '신규 사원' }).getAttribute('aria-current')).toBe('page');
  expect(within(view.getByRole('region', { name: '발령 상세' })).getByRole('button', { name: '발령 확정' })).toBeTruthy();
});

it('예전 입사 항목 설정이 있어도 채용의 필수·선택 기본정보와 기존 값을 유지한다', () => {
  const appointmentTypes = [{ code: 'HIRE', label: '입사', version: 1, fields: {
    displayName: 'OPTIONAL', englishName: 'REQUIRED', gradeName: 'REQUIRED',
  } }];
  const detail = { ...draft, leftOn: '2027-06-01', englishName: 'Synthetic Employee', hireType: 'EXPERIENCED',
    groupJoinedOn: '2025-07-01', recognizedCareerMonths: 0 };
  const editor = render(<HiringPage data={{ onboarding: { ...data, detail, appointmentTypes } }} />);
  for (const label of ['이름', '입사 예정일', '생년월일']) {
    expect(editor.getByLabelText(label)).toHaveProperty('required', true);
  }
  const optional = [
    ['퇴사일', '2027-06-01'], ['영문성명', 'Synthetic Employee'], ['입사구분', 'EXPERIENCED'],
    ['그룹입사일', '2025-07-01'], ['인정경력 (개월)', '0'],
  ];
  for (const [label, value] of optional) {
    const field = editor.getByLabelText(label);
    expect(field).toHaveProperty('required', false);
    expect(field).toHaveProperty('value', value);
  }
  expect(editor.queryByLabelText('직급')).toBeNull();
});

it('최초 발령 단계에 입사 발령 항목의 필수·선택·숨김 설정을 적용한다', () => {
  const appointmentTypes = [{ code: 'HIRE', label: '입사', version: 1, fields: {
    organizationId: 'REQUIRED', scheduleVersionId: 'REQUIRED', gradeName: 'REQUIRED', jobName: 'OPTIONAL',
  } }];
  const personnelCodes = { gradeName: [{ code: 'G1', name: '선임' }], jobName: [{ code: 'J1', name: '개발' }] };
  const editor = render(<AppointmentsPage data={{ onboarding: { ...data, detail: waiting, appointmentTypes, personnelCodes } }} />);
  const grade = editor.getByLabelText('직급') as HTMLSelectElement;
  expect(grade.required).toBe(true);
  expect([...grade.options].map(option => option.value)).toEqual(['', '선임']);
  expect(editor.getByLabelText('직무')).toHaveProperty('required', false);
  expect(editor.queryByLabelText('직책')).toBeNull();
  fireEvent.change(grade, { target: { value: '선임' } });
  expect(new FormData(grade.form!).get('gradeName')).toBe('선임');
});
