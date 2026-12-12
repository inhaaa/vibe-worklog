// @vitest-environment jsdom
import React from 'react';
import { act, cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from '../App';
import type { PageEnvelope } from '../types';

const organization = { id: 'o-1', code: 'DEV', name: '개발팀', parentId: null, active: true, version: 3 };
const employee = { id: 'e-1', employeeNo: 'E001', displayName: '김직원', joinedOn: '2026-10-01', leftOn: null, active: true, version: 7 };
const orgRow = { ...organization, version: undefined, clientRowId: 'row-org', expectedVersion: 3, operation: 'UPDATE' };
const employeeRow = { ...employee, version: undefined, clientRowId: 'row-employee', expectedVersion: 7, operation: 'UPDATE' };
const csrf = { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };
/** 조직 편집은 조직도관리(적용중 버전)에서 한다. 'organizations'는 그 편집 화면을, headsPage는 읽기 전용 조직관리 화면을 만든다. */
function page(kind: 'organizations' | 'employees' = 'organizations', overrides: Record<string, unknown> = {}): PageEnvelope {
  const base = basePage(kind, overrides);
  if (kind !== 'organizations') return base;
  const current = { id: 'v-1', name: '최초 조직도', validFrom: '2026-01-01', lastDay: null, status: 'CURRENT', applyError: null, version: 0, nodeCount: 1 };
  return { ...base, page: 'org/organization-chart', data: { ...base.data, organizationChart: {
    today: '2026-10-27', versions: [current], selected: current, editable: true, sheet: base.data.organizationSheet,
    createForm: { commandId: 'create-command', validFrom: null, name: '', reason: '' },
  } } };
}
function headsPage(overrides: Record<string, unknown> = {}): PageEnvelope {
  return basePage('organizations', overrides);
}
function basePage(kind: 'organizations' | 'employees', overrides: Record<string, unknown>): PageEnvelope {
  const isOrg = kind === 'organizations';
  return { page: `org/${kind}`, csrf, data: {
    workspacePrincipal: { roles: ['EMPLOYEE', 'ATTENDANCE_ADMIN'] },
    workspaceEmployee: { employeeName: '관리자', companyName: '합성회사' },
    organizations: [organization], employees: [employee], selectedEmployee: null, employeeOrganizations: { 'e-1': '개발팀' },
    options: [organization], orgNames: {}, pageEmployeeCount: 1, pageActiveCount: 1, pageInactiveCount: 0,
    q: '개발', page: 1, hasNext: true, organizationId: 'o-1', status: 'active',
    form: { commandId: 'old-command', reason: '', ...employee, ...organization },
    ...(!isOrg && (!overrides.personnelCategory || overrides.personnelCategory === 'basic') ? {
      personnelCategoryVersions: { 'e-1': 6 }, personnelBasicVersions: { 'e-1': { employeeVersion: 7, personnelVersion: 4 } },
    } : {}),
    [isOrg ? 'organizationSheet' : 'employeeSheet']: {
      commandId: 'batch-command', reason: '', rows: [isOrg ? orgRow : employeeRow],
      latestRows: [isOrg ? organization : employee], errors: [],
    }, ...overrides,
  } };
}
async function show(initial = page()) {
  const view = render(<App initial={initial} />);
  await Promise.all(Array.from(view.container.querySelectorAll('.w-sheet[role="region"]')).map(sheet =>
    view.findByRole('grid', { name: sheet.getAttribute('aria-label')! })));
  fireEvent.click(view.getByRole('button', { name: '내 업무' }));
  fireEvent.click(view.getByRole('button', { name: '인사정보' }));
  return view;
}
function bulkForm(view: ReturnType<typeof render>, kind = 'organizations') {
  return (view.container.querySelector(`form[action="/admin/${kind}/bulk"]`)
    ?? view.container.querySelector('form[action="/admin/organization-chart/v-1/bulk"]')) as HTMLFormElement;
}
it('결재 단위 화면에서 고른 값만 바꾸고 조직의 나머지 값은 최신값 그대로 보낸다', async () => {
  history.replaceState(null, '', '/admin/approval-units');
  const view = await show({ ...page(), page: 'org/approval-units' });
  expect(view.getByRole('heading', { name: '결재 단위' })).toBeTruthy();
  await changeCell(view, '결재 단위 1', 'OFFICE');
  expect(new FormData(bulkForm(view)).get('view')).toBe('approval-units');
  expect(postedRows(view)[0]).toMatchObject({ id: 'o-1', operation: 'UPDATE', expectedVersion: 3, name: '개발팀',
    parentId: null, active: true, sortOrder: 0, approvalUnit: 'OFFICE' });
});
it('조직관리 시트는 결재 단위 열이 없고 저장 요청에도 결재 단위를 넣지 않는다', async () => {
  const view = await show();
  expect(view.queryByRole('columnheader', { name: /결재 단위/ })).toBeNull();
  await changeCell(view, '조직 이름 1', '개발본부');
  expect(postedRows(view)[0]).not.toHaveProperty('approvalUnit');
});
function postedRows(view: ReturnType<typeof render>, kind = 'organizations') {
  return JSON.parse(String(new FormData(bulkForm(view, kind)).get('rows'))) as Record<string, unknown>[];
}
function response(body: PageEnvelope, status: number, path = '/admin/organizations/bulk') {
  const value = new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/vnd.worklog.page+json' } });
  Object.defineProperty(value, 'url', { value: new URL(path, location.href).href });
  return value;
}
async function openCell(view: ReturnType<typeof render>, label: string) {
  let control = await view.findByLabelText(label);
  if (!control.matches('input,select')) {
    fireEvent.click(control, { detail: 1 });
    control = await waitFor(() => {
      const editor = view.getByLabelText(label);
      expect(editor.matches('input,select')).toBe(true);
      return editor;
    });
  }
  return control as HTMLInputElement | HTMLSelectElement;
}
async function changeCell(view: ReturnType<typeof render>, label: string, value: string) {
  const control = await openCell(view, label);
  fireEvent.change(control, { target: { value } });
  fireEvent.keyDown(control, { key: 'Enter' });
  await waitFor(() => expect(control.isConnected).toBe(false));
  return control;
}
function cellValue(view: ReturnType<typeof render>, label: string) {
  const cell = view.getByLabelText(label);
  return cell instanceof HTMLInputElement || cell instanceof HTMLSelectElement ? cell.value : cell.textContent;
}
async function save(view: ReturnType<typeof render>, reason?: string) {
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  const dialog = await view.findByRole('dialog', { name: '변경 내용 저장' });
  if (reason !== undefined) fireEvent.change(within(dialog).getByLabelText('일괄 변경 사유'), { target: { value: reason } });
  fireEvent.click(within(dialog).getByRole('button', { name: /건 저장$/ }));
  return dialog;
}
beforeEach(() => {
  history.replaceState(null, '', '/admin/organizations?q=개발&page=1');
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable: true, value(this: HTMLDialogElement) { this.open = true; } });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable: true, value(this: HTMLDialogElement) { this.open = false; } });
});
afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

describe('조직·사원 시트 편집', () => {
  it('기본사항의 직급·직책·직무를 공통코드 목록에서 선택하고 명칭으로 저장한다', async () => {
    const path = '/admin/employees/bulk-edit';
    history.replaceState(null, '', path);
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(new Response('{}'))
      .mockImplementation(() => new Promise(() => {}));
    vi.stubGlobal('fetch', fetcher);
    const view = await show(page('employees', {
      personnelCategoryRows: [{ employeeId: 'e-1', cells: [], fields: {
        gradeName: '기존 전문직급', positionName: '팀원', jobName: '사무',
      } }],
      personnelCodeOptions: {
        gradeName: [{ code: 'G1', name: '선임' }], positionName: [{ code: 'P1', name: '팀장' }],
        jobName: [{ code: 'J1', name: '기획' }],
      },
    }));
    const grade = await openCell(view, '직급 1');
    expect(grade).toBeInstanceOf(HTMLSelectElement);
    expect(grade.value).toBe('기존 전문직급');
    expect(within(grade).getByRole('option', { name: '선택 없음' })).toBeTruthy();
    await changeCell(view, '직급 1', '선임');
    await changeCell(view, '직책 1', '팀장');
    await changeCell(view, '직무 1', '기획');
    fireEvent.click(view.getByRole('button', { name: '저장' }));
    expect(JSON.parse(String(fetcher.mock.calls[0]?.[1]?.body)).changes[0].fields)
      .toEqual({ gradeName: '선임', positionName: '팀장', jobName: '기획' });
  });

  it('기본사항 셀을 편집하고 확인 창 없이 필요한 버전과 변경 필드만 함께 저장한다', async () => {
    const path = '/admin/employees/bulk-edit';
    history.replaceState(null, '', path);
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(new Response('{}', { status: 200 }))
      .mockImplementation(() => new Promise(() => {}));
    vi.stubGlobal('fetch', fetcher);
    const view = await show(page('employees', {
      personnelCategoryVersions: { 'e-1': 5 },
      personnelBasicVersions: { 'e-1': { employeeVersion: 7, personnelVersion: 3 } },
      personnelCategoryRows: [{ employeeId: 'e-1', cells: [], fields: { displayName: '김직원', joinedOn: '2026-10-01', gradeName: '매니저' } }],
    }));
    expect(view.getByRole('grid', { name: '기본사항 시트' })).toBeTruthy();
    expect(await view.findByLabelText('이름 1')).toBeTruthy();
    expect(view.queryByLabelText('이름 2')).toBeNull();
    expect(view.queryByLabelText('활성 상태')).toBeNull();
    expect(view.queryByRole('button', { name: /비활성화|인사정보 열기|행 추가|선택 삭제/ })).toBeNull();
    await changeCell(view, '이름 1', '김변경');
    expect(await view.findByText('수정')).toBeTruthy();
    fireEvent.click(view.getByRole('button', { name: '저장' }));
    expect(view.queryByRole('dialog')).toBeNull();
    await waitFor(() => expect(fetcher.mock.calls[0]?.[0]).toBe('/admin/employees/bulk-edit/personnel'));
    expect(JSON.parse(String(fetcher.mock.calls[0]?.[1]?.body))).toMatchObject({
      category: 'basic', changes: [{ employeeId: 'e-1', employeeVersion: 7, personnelVersion: 3,
        detailsVersion: 5, operation: 'UPSERT', fields: { displayName: '김변경' } }],
    });
    expect(JSON.parse(String(fetcher.mock.calls[0]?.[1]?.body)).changes[0]).not.toHaveProperty('recordId');
  });

  it('인사정보 일괄관리에서 조건을 유지하고 기본사항 편집 구분을 제공한다', async () => {
    history.replaceState(null, '', '/admin/employees/bulk-edit');
    const view = render(<App initial={page('employees')} />);
    expect(view.getByRole('heading', { name: '인사정보 일괄관리' })).toBeTruthy();
    const search = view.getByRole('search', { name: '사원 검색' });
    expect(search.getAttribute('action')).toBe('/admin/employees/bulk-edit');
    expect(within(search).getByRole('link', { name: '초기화' }).getAttribute('href')).toBe('/admin/employees/bulk-edit');
    const next = within(view.getByRole('navigation', { name: '사원 페이지' })).getByRole('link', { name: '다음' });
    const nextUrl = new URL(next.getAttribute('href')!, location.origin);
    expect(nextUrl.pathname).toBe('/admin/employees/bulk-edit');
    expect(Object.fromEntries(nextUrl.searchParams)).toEqual({ q: '개발', organizationId: 'o-1', page: '2' });
    expect(view.container.querySelector('form[action="/admin/employees/bulk"]')).toBeNull();
    const grid = await view.findByRole('grid', { name: '기본사항 시트' });
    expect(grid.closest('.t-sheet-compact')).toBeTruthy();
    for (const column of ['state', 'employeeNo', 'displayName', 'joinedOn', 'leftOn']) {
      const header = grid.querySelector<HTMLElement>(`.ag-header-cell[col-id="${column}"]`);
      expect(Number.parseFloat(header?.style.width ?? '')).toBeLessThanOrEqual(132);
    }
    for (const header of ['퇴사일', '재직여부', '현재 소속']) {
      expect(within(grid).getByRole('columnheader', { name: new RegExp(header) })).toBeTruthy();
    }
    expect(within(grid).queryByRole('columnheader', { name: /조직장|근무 배정|계정·권한|인사정보|활성/ })).toBeNull();
    expect(within(grid).queryByRole('button', { name: '김직원 인사정보' })).toBeNull();
  });

  it('정보 구분을 선택하면 해당 구분 기록만 표시하고 선택 행을 전용 모달에서 연다', async () => {
    const path = '/admin/employees/bulk-edit';
    history.replaceState(null, '', path);
    const education = page('employees', { personnelCategory: 'education', personnelCategoryRows: [
      { employeeId: 'e-1', recordId: 'education-1', cells: ['합성학교', 'BACHELOR', '정보학', 'GRADUATED', '2014-03-01', '2018-02-01'] },
    ] });
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(response(education, 200, path + '?category=education'))
      .mockImplementation(() => new Promise(() => {}));
    vi.stubGlobal('fetch', fetcher);
    const view = await show(page('employees'));
    fireEvent.change(view.getByLabelText('정보 구분'), { target: { value: 'education' } });
    const grid = await view.findByRole('grid', { name: '학력사항 시트' });
    expect(within(grid).getByText('합성학교')).toBeTruthy();
    expect(within(grid).getByText('학사')).toBeTruthy();
    expect(new URL(String(fetcher.mock.calls[0]?.[0])).searchParams.get('category')).toBe('education');
    expect(within(grid).queryByRole('columnheader', { name: /현재 소속|퇴사일|가족 이름/ })).toBeNull();
    fireEvent.click(within(grid).getByRole('button', { name: '김직원 학력사항 변경' }));
    expect(view.getByRole('dialog', { name: '김직원 학력사항' }).getAttribute('data-size')).toBe('m');
    expect(fetcher.mock.calls[1]?.[0]).toBe('/admin/employees/e-1/personnel?tab=education');
  });

  it('퇴사일 바로 오른쪽에서 서울 조회일의 재직 여부를 확인한다', async () => {
    const lastDay = { ...employee, leftOn: '2026-12-02', active: false };
    const retired = { ...employee, id: 'e-2', leftOn: '2026-12-01' };
    const view = await show(page('employees', { personnelAsOf: '2026-12-02', employeeSheet: {
      commandId: 'batch-command', reason: '', latestRows: [lastDay, retired], errors: [],
      rows: [
        { ...employeeRow, ...lastDay },
        { ...employeeRow, ...retired, clientRowId: 'retired-row' },
      ],
    } }));
    const grid = view.getByRole('grid', { name: '기본사항 시트' });
    expect(grid.querySelector('.ag-header-cell[col-id="leftOn"]')?.nextElementSibling?.getAttribute('col-id'))
      .toBe('employmentFlag');
    expect(grid.querySelector('[row-id="e-1"] [col-id="employmentFlag"]')?.textContent).toBe('재직');
    expect(grid.querySelector('[row-id="e-2"] [col-id="employmentFlag"]')?.textContent).toBe('비재직');
  });

  it('연락처를 일괄 저장하면 현재 조회 URL의 시트를 갱신한다', async () => {
    const path = '/admin/employees/bulk-edit?q=김&page=1&category=contact';
    const initial = page('employees', { personnelCategory: 'contact', personnelCategoryVersions: { 'e-1': 6 } });
    history.replaceState(null, '', path);
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(new Response('{}'))
      .mockResolvedValueOnce(response(initial, 200, path));
    vi.stubGlobal('fetch', fetcher);
    const view = await show(initial);
    await changeCell(view, '기본주소 1', '합성 주소');
    fireEvent.change(view.getByLabelText('일괄 변경 사유'), { target: { value: '주소 변경' } });
    fireEvent.click(view.getByRole('button', { name: '저장' }));
    expect(JSON.parse(String(fetcher.mock.calls[0]?.[1]?.body))).toMatchObject({ category: 'contact', changeReason: '주소 변경',
      changes: [{ employeeId: 'e-1', operation: 'UPSERT', fields: { address: '합성 주소' } }] });
    await waitFor(() => expect(fetcher.mock.calls[1]?.[0]).toBe(new URL(path, location.origin).href));
    expect(location.href).toBe(new URL(path, location.origin).href);
  });

  it('현재 소속 셀에서 발령 내역을 조회하고 변경 동작은 제공하지 않는다', async () => {
    const path = '/admin/employees/bulk-edit';
    const detailsPath = '/admin/employees/e-1/personnel';
    const details: PageEnvelope = { page: 'org/personnel', csrf, data: {
      adminPersonnel: { tab: 'appointments', employee, editable: true, organizations: [organization] },
      employeeHeader: { employeeId: employee.id, employeeName: employee.displayName, employeeNo: employee.employeeNo, employmentStatus: 'WORKING' },
      personnel: { form: {}, version: 1 },
      personalDetails: { form: {}, entries: [], appointments: [{ id: 'a-1', organizationName: '개발팀', validFrom: '2026-12-03', editable: true }], version: 1 },
      today: '2026-12-02',
    } };
    history.replaceState(null, '', path);
    const get = vi.fn<typeof fetch>().mockResolvedValueOnce(response(details, 200, `${detailsPath}?tab=appointments`));
    vi.stubGlobal('fetch', get);
    const view = await show(page('employees'));
    const open = await view.findByRole('button', { name: '김직원 소속 내역 보기' });
    expect(open.textContent).toBe('개발팀');
    open.focus();
    fireEvent.click(open);
    const dialog = view.getByRole('dialog', { name: '김직원 발령내역' });
    expect(get.mock.calls[0]?.[0]).toBe(`${detailsPath}?tab=appointments`);
    const panel = within(await within(dialog).findByRole('tabpanel', { name: '발령내역' }));
    expect(panel.getByText('개발팀')).toBeTruthy();
    expect(panel.queryByRole('button', { name: /변경|입력|저장|삭제/ })).toBeNull();
    fireEvent.click(within(dialog).getAllByRole('button', { name: '닫기' })[0]!);
    expect(get).toHaveBeenCalledTimes(1);
    expect(document.activeElement).toBe(open);
    expect(location.pathname).toBe(path);
  });

  it('인사정보 일괄관리 메뉴는 모달 대신 전체 페이지를 연다', async () => {
    const path = '/admin/employees/bulk-edit';
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(page('employees'), 200, path)));
    const view = render(<App initial={page()} />);
    fireEvent.click(view.getByRole('button', { name: '인사관리' }));
    fireEvent.click(view.getByRole('button', { name: '사원' }));
    fireEvent.click(view.getByRole('link', { name: '인사정보 일괄관리' }));
    await waitFor(() => expect(location.pathname).toBe(path));
    expect(view.queryByRole('dialog')).toBeNull();
    expect(view.getByRole('heading', { name: '인사정보 일괄관리' })).toBeTruthy();
  });

  it('일괄관리에서 채용자 등록과 선택 사원 Excel을 열고 확정 입사일을 편집하지 않는다', async () => {
    const view = render(<App initial={page('employees', {
      personnelAsOf: '2026-11-17',
      personnelBasics: { 'e-1': { onboardingId: 'planned-one', gradeName: '선임',
        positionName: '팀원', jobName: '개발', employmentStatus: 'ACTIVE' } },
    })} />);
    expect(within(view.getByRole('main')).getByRole('link', { name: '채용자 등록' }).getAttribute('href')).toBe('/admin/employees/hiring');
    expect(await view.findByRole('link', { name: '최초 발령 보기' })).toHaveProperty('pathname', '/admin/employees/appointments/planned-one');
    const joinDate = await view.findByLabelText('입사일 1');
    fireEvent.keyDown(joinDate, { key: 'F2' });
    expect(view.getByLabelText('입사일 1')).not.toBeInstanceOf(HTMLInputElement);
    fireEvent.click(view.getByRole('button', { name: '인사기본 Excel' }));
    const dialog = view.getByRole('dialog', { name: '인사기본 Excel' });
    expect(within(dialog).getByRole('button', { name: '선택한 사원 다운로드' })).toHaveProperty('disabled', true);
    expect(dialog.querySelector('form[data-native-submit]')).toHaveProperty('action', expect.stringContaining('/admin/employees/exports'));
  });

  it('편집 전에는 텍스트 셀을 표시하고 저장된 조직 코드는 클릭·F2로 편집하지 않는다', async () => {
    const view = await show();
    const region = view.getByRole('region', { name: '조직 편집 시트' });
    await view.findByLabelText('조직 이름 1');
    expect(region.querySelector('.ag-cell input:not([type="checkbox"]),.ag-cell select')).toBeNull();
    const code = view.getByLabelText('조직 코드 1');
    expect(code.textContent).toBe('DEV');
    fireEvent.click(code);
    fireEvent.keyDown(code.closest('.ag-cell')!, { key: 'F2' });
    expect(region.querySelector('[col-id="code"] input')).toBeNull();
  });

  it('클릭한 셀만 편집하고 편집 중 마지막 입력값을 즉시 저장한다', async () => {
    const fetcher = vi.fn<typeof fetch>().mockImplementation(() => new Promise(() => {}));
    vi.stubGlobal('fetch', fetcher);
    const view = await show();
    fireEvent.click(await view.findByLabelText('조직 이름 1'), { detail: 1 });
    const editor = await view.findByRole('textbox', { name: '조직 이름 1' });
    fireEvent.change(editor, { target: { value: '마지막 입력' } });
    await save(view, '이름 변경');
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
    const payload = JSON.parse((fetcher.mock.calls[0][1]?.body as URLSearchParams).get('rows')!);
    expect(payload[0]).toMatchObject({ clientRowId: 'row-org', name: '마지막 입력' });
  });

  it.each(['organizations', 'employees'] as const)('%s 편집을 안정적인 행 ID의 공통 그리드로 표시한다', async (kind) => {
    const view = await show(page(kind));
    const sheet = view.getByRole('region', { name: kind === 'organizations' ? '조직 편집 시트' : '기본사항 시트' });
    expect(sheet.querySelector('.ag-root-wrapper')).toBeTruthy();
    expect(sheet.querySelector(`[row-id="${kind === 'organizations' ? 'row-org' : 'e-1'}"]`)).toBeTruthy();
  });

  it('도구 모음과 고정 코드·사번을 표시하고 미변경 행은 전송하지 않는다', async () => {
    const view = await show();
    for (const label of ['하위 조직 추가', '같은 레벨 추가', '비활성화', '저장', '변경 취소']) expect(view.getByRole('button', { name: label })).toBeTruthy();
    expect(view.getByRole('button', { name: '비활성화' }).title).toBe('저장 전 새 조직은 지우고 저장된 조직은 비활성 예정으로 표시합니다.');
    expect(view.getByLabelText('조직 코드 1').getAttribute('aria-readonly')).toBe('true');
    expect(postedRows(view)).toEqual([]);
    expect((view.getByRole('button', { name: '저장' }) as HTMLButtonElement).disabled).toBe(true);
    expect(new FormData(bulkForm(view)).get('_csrf')).toBe('csrf');
  });

  it('새 행은 저장 전 추가·제거하며 취소는 조회값으로 복원한다', async () => {
    const view = await show();
    fireEvent.click(view.getByRole('button', { name: '같은 레벨 추가' }));
    const code = await view.findByLabelText('조직 코드 2');
    expect(code.textContent).toBe('저장 시 자동 발급');
    expect(code.getAttribute('aria-readonly')).toBe('true');
    fireEvent.keyDown(code.closest('.ag-cell')!, { key: 'F2' });
    expect(view.getByLabelText('조직 코드 2')).not.toBeInstanceOf(HTMLInputElement);
    await changeCell(view, '조직 이름 2', '인사팀');
    expect(postedRows(view)[0]).toMatchObject({ operation: 'CREATE', code: '', name: '인사팀' });
    fireEvent.click(view.getByLabelText('2행 선택'));
    fireEvent.click(view.getByRole('button', { name: '비활성화' }));
    expect(view.queryByLabelText('조직 코드 2')).toBeNull();
    await changeCell(view, '조직 이름 1', '개발본부');
    fireEvent.click(view.getByRole('button', { name: '변경 취소' }));
    expect(cellValue(view, '조직 이름 1')).toBe('개발팀');
    expect(postedRows(view)).toEqual([]);
  });

  it('사원 등록은 채용 흐름에서 시작하고 기존 사번은 읽기 전용이다', async () => {
    const view = await show(page('employees'));
    expect(view.getByLabelText('사번 1').getAttribute('aria-readonly')).toBe('true');
    expect(view.queryByRole('button', { name: '행 추가' })).toBeNull();
    expect(within(view.getByRole('main')).getByRole('link', { name: '채용자 등록' })).toHaveProperty('pathname', '/admin/employees/hiring');
  });

  it('기존 행 삭제는 비활성 예정이고 취소하면 복구된다', async () => {
    const view = await show();
    fireEvent.click(view.getByLabelText('1행 선택'));
    fireEvent.click(view.getByRole('button', { name: '비활성화' }));
    expect(view.getByText('비활성 예정')).toBeTruthy();
    expect(postedRows(view)[0]).toMatchObject({ id: 'o-1', operation: 'DEACTIVATE', expectedVersion: 3 });
    expect(view.getByText(/이력을 보존하는 비활성 처리/)).toBeTruthy();
    fireEvent.click(view.getByRole('button', { name: '변경 취소' }));
    expect(view.queryByText('비활성 예정')).toBeNull();
  });

  it('변경 행만 보내고 수정 필드·변경 수를 표시한다', async () => {
    const view = await show(page('organizations', { organizationSheet: {
      commandId: 'batch-command', reason: '', rows: [orgRow, { ...orgRow, id: 'o-2', clientRowId: 'row-2', code: 'HR', name: '인사팀' }],
      latestRows: [organization, { ...organization, id: 'o-2', code: 'HR', name: '인사팀' }], errors: [],
    } }));
    await changeCell(view, '조직 이름 1', '개발본부');
    expect(postedRows(view)).toHaveLength(1);
    expect(postedRows(view)[0].name).toBe('개발본부');
    expect(view.getByText('저장 전 변경 1건')).toBeTruthy();
    expect(view.getByLabelText('조직 이름 1').getAttribute('data-changed')).toBe('true');
    expect(view.container.querySelector('[data-unsaved-changes="true"]')).toBeTruthy();
  });

  it('조직도는 하위 조직을 접고 펼치며 검색하면 일치한 조직과 상위 경로만 보인다', async () => {
    const child = { ...organization, id: 'o-2', code: 'BACK', name: '백엔드팀', parentId: 'o-1' };
    const other = { ...organization, id: 'o-3', code: 'SALES', name: '영업팀' };
    const view = await show(page('organizations', { organizationSheet: {
      commandId: 'batch-command', reason: '', rows: [orgRow, ...[child, other].map(row => ({ ...row, version: undefined, clientRowId: row.id, expectedVersion: 3, operation: 'UPDATE' }))],
      latestRows: [organization, child, other], errors: [],
    } }));
    const rowShown = (id: string) => Boolean(view.container.querySelector(`[row-id="${id}"]`));
    expect(view.container.querySelector('[row-id="o-2"] .wl-org-branch')?.getAttribute('data-last')).toBe('true');
    expect(view.container.querySelector('.wl-org-workspace')?.textContent).not.toContain('미배정');
    fireEvent.click(view.getByRole('button', { name: '개발팀 하위 조직 접기' }));
    await waitFor(() => expect(rowShown('o-2')).toBe(false));
    fireEvent.click(view.getByRole('button', { name: '개발팀 하위 조직 펼치기' }));
    await waitFor(() => expect(rowShown('o-2')).toBe(true));
    fireEvent.change(view.getByLabelText('조직 검색'), { target: { value: '백엔드' } });
    await waitFor(() => expect(rowShown('o-3')).toBe(false));
    expect(rowShown('row-org')).toBe(true);
    expect(rowShown('o-2')).toBe(true);
  });

  it('50행을 넘는 입력을 막고 이유를 알려준다', async () => {
    const view = await show(page('organizations', { organizationSheet: {
      commandId: 'batch-command', reason: '', rows: Array.from({ length: 49 }, (_, i) => ({ clientRowId: `new-${i}`, operation: 'CREATE', code: `N${i}`, name: '새 조직', parentId: null, active: true })), latestRows: [], errors: [],
    } }));
    fireEvent.click(view.getByRole('button', { name: '같은 레벨 추가' }));
    expect((view.getByRole('button', { name: '같은 레벨 추가' }) as HTMLButtonElement).disabled).toBe(true);
    expect((view.getByRole('button', { name: '하위 조직 추가' }) as HTMLButtonElement).disabled).toBe(true);
    expect(view.getByText(/한 번에 최대 50행/)).toBeTruthy();
    expect(postedRows(view)).toHaveLength(50);
  });

  it('사원 시트의 인라인 편집을 저장하거나 취소하기 전에는 소속 모달을 잠근다', async () => {
    const view = await show(page('employees'));
    expect(view.getByLabelText('사번 1').getAttribute('aria-readonly')).toBe('true');
    await changeCell(view, '이름 1', '김수정');
    expect(view.getByLabelText('이름 1').textContent).toBe('김수정');
    expect(view.getByRole('button', { name: '김직원 소속 내역 보기' })).toHaveProperty('disabled', true);
    expect(view.queryByRole('link', { name: /김직원 (근무 배정|계정·권한)/ })).toBeNull();
    expect(view.getByLabelText('현재 소속')).toHaveProperty('value', 'o-1');
    expect(view.queryByLabelText('활성 상태')).toBeNull();
  });

  it('미저장 링크·조회·뒤로가기 이동을 거절하면 현재 편집을 보존한다', async () => {
    const fetcher = vi.fn<typeof fetch>(); vi.stubGlobal('fetch', fetcher);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    const view = await show();
    await changeCell(view, '조직 이름 1', '편집 중');
    fireEvent.click(view.getByRole('link', { name: '내 정보' }));
    history.pushState(null, '', '/me/profile');
    fireEvent.popState(window);
    expect(confirm).toHaveBeenCalledTimes(2);
    expect(fetcher).not.toHaveBeenCalled();
    expect(location.pathname).toBe('/admin/organizations');
    expect(cellValue(view, '조직 이름 1')).toBe('편집 중');
  });

  it('불명확한503 재전송은 같은 명령을 유지하고 편집하면 새 명령을 발급한다', async () => {
    let finishSave!: (result: Response) => void;
    const failed = response({ page: 'org/problem', csrf, data: { message: '저장 결과 확인 필요' } }, 503);
    const fetcher = vi.fn<typeof fetch>()
      .mockImplementationOnce(() => new Promise(resolve => { finishSave = resolve; }))
      .mockResolvedValue(failed);
    vi.stubGlobal('fetch', fetcher);
    const view = await show();
    await changeCell(view, '조직 이름 1', '새 이름');
    await save(view, '업무 검토');
    const first = (fetcher.mock.calls[0][1]?.body as URLSearchParams).get('commandId');
    const reason = view.getByLabelText('일괄 변경 사유') as HTMLTextAreaElement;
    expect(reason.disabled).toBe(true);
    await act(async () => finishSave(failed.clone()));
    await waitFor(() => expect(view.getByText('저장 결과 확인 필요')).toBeTruthy());
    expect(reason.disabled).toBe(false);
    expect(reason.value).toBe('업무 검토');
    fireEvent.submit(bulkForm(view));
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(2));
    expect((fetcher.mock.calls[1][1]?.body as URLSearchParams).get('commandId')).toBe(first);
    await act(async () => {});
    await changeCell(view, '조직 이름 1', '다시 수정');
    expect(new FormData(bulkForm(view)).get('commandId')).not.toBe(first);
  });

  it('422는 전체 입력·삭제예정·행 식별자를 복원하고 오류 필드로 초점을 보낸다', async () => {
    const initial = page();
    const failed = page('organizations', { organizationSheet: {
      commandId: 'posted-command', reason: '업무 검토', rows: [{ ...orgRow, name: '중복팀', operation: 'DEACTIVATE' }, { clientRowId: 'new-row', operation: 'CREATE', code: '', name: '신규팀', parentId: null, active: true }],
      latestRows: [organization], errors: [{ clientRowId: 'new-row', field: 'name', message: '조직 이름을 확인해 주세요.' }],
    } });
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValue(response(failed, 422)));
    const view = await show(initial);
    await changeCell(view, '조직 이름 1', '중복팀');
    await save(view, '업무 검토');
    await waitFor(() => expect(view.getByRole('button', { name: /조직 이름을 확인해 주세요/ })).toBeTruthy());
    expect(await view.findByText('비활성 예정')).toBeTruthy();
    expect(cellValue(view, '조직 코드 2')).toBe('저장 시 자동 발급');
    expect(cellValue(view, '조직 이름 2')).toBe('신규팀');
    await waitFor(() => expect(document.activeElement).toBe(view.getByLabelText('조직 이름 2')));
    expect(new FormData(bulkForm(view)).get('commandId')).toBe('posted-command');
    expect(postedRows(view).map(row => row.clientRowId)).toEqual(['row-org', 'new-row']);
  });

  it('409는 최신값과 편집값을 함께 보여주고 재확인은 최신 버전·새 명령을 사용한다', async () => {
    const view = await show(page('organizations', { organizationSheet: {
      commandId: 'conflicted-command', reason: '업무 검토', rows: [{ ...orgRow, name: '내 편집값' }],
      latestRows: [{ ...organization, name: '다른 관리자 저장값', version: 4 }],
      errors: [{ clientRowId: 'row-org', field: 'expectedVersion', message: '최신 버전을 확인하세요.' }],
    } }));
    expect(view.getByText('다른 관리자 저장값')).toBeTruthy();
    expect(view.getAllByText('내 편집값').length).toBeGreaterThan(0);
    fireEvent.click(view.getByRole('button', { name: '최신값 확인 후 편집 유지' }));
    expect(postedRows(view)[0].expectedVersion).toBe(4);
    expect(new FormData(bulkForm(view)).get('commandId')).not.toBe('conflicted-command');
    expect(cellValue(view, '조직 이름 1')).toBe('내 편집값');
  });

  it('상위 조직·활성 필드 오류도 숨기지 않고 표시한다', async () => {
    const view = await show(page('organizations', { organizationSheet: {
      commandId: 'batch-command', reason: '검토', rows: [orgRow], latestRows: [organization],
      errors: [{ clientRowId: 'row-org', field: 'parentId', message: '상위 조직 순환입니다.' }, { clientRowId: 'row-org', field: 'active', message: '소속이 남아 있습니다.' }],
    } }));
    expect(view.getByText(/상위 조직 순환입니다/, { selector: 'p' })).toBeTruthy();
    expect(view.getByText(/소속이 남아 있습니다/, { selector: 'p' })).toBeTruthy();
  });

  it('조직 시트에 현재 조직장을 표시하고 사원 시트에서 근무 배정과 계정·권한을 제거한다', async () => {
    const org = await show(headsPage({ organizationHeadsById: { 'o-1': { employeeName: '박조직장', eligible: false, approverEligible: false } } }));
    expect(org.container.querySelector('[row-id="row-org"] [col-id="head"]')?.textContent).toBe('박조직장');
    expect(org.container.querySelector('.wl-org-workspace')?.textContent).not.toContain('재지정 필요');
    cleanup();
    const view = await show(page('employees', { employeeContext: { 'e-1': { organizationName: '개발팀', organizationHeadName: '박조직장', organizationHeadEligible: true, organizationHeadApproverEligible: true, scheduleName: '고정 근무' } } }));
    const row = view.container.querySelector('[row-id="e-1"]')!;
    expect(row.querySelector('[col-id="organizationHead"]')).toBeNull();
    expect(row.querySelector('[col-id="schedule"], [col-id="account"]')).toBeNull();
    expect(row.querySelector('input[name="organizationId"],input[name="scheduleName"]')).toBeNull();
    expect(view.getByRole('button', { name: '저장' })).toHaveProperty('disabled', true);
  });

  it('저장 중 이동은 손실 확인 없이 차단하고 진행 중 POST를 유지한다', async () => {
    const fetcher = vi.fn<typeof fetch>().mockImplementation(() => new Promise(() => {})); vi.stubGlobal('fetch', fetcher);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    const view = await show();
    await changeCell(view, '조직 이름 1', '저장 중');
    await save(view, '저장 확인');
    fireEvent.click(view.getByRole('link', { name: '내 정보' }));
    expect(confirm).not.toHaveBeenCalled(); expect(fetcher).toHaveBeenCalledTimes(1);
    expect(fetcher.mock.calls[0][1]?.signal?.aborted).toBe(false);
  });

  it.each(['503', '네트워크 오류'] as const)('POST 대기 중 시트·조회·입력삭제취소를 잠그고 %s 후 상태·재시도 명령을 복구한다', async (failure) => {
    let complete!: (value: Response) => void;
    let reject!: (reason: Error) => void;
    const fetcher = vi.fn<typeof fetch>().mockReturnValue(new Promise<Response>((resolve, fail) => { complete = resolve; reject = fail; }));
    vi.stubGlobal('fetch', fetcher);
    const view = await show(page('organizations', { organizationSheet: {
      commandId: 'pending-command', reason: '검토', rows: [orgRow, { ...orgRow, clientRowId: 'pending-deactivate', id: 'o-2', code: 'OLD', name: '비활성 예정 조직', operation: 'DEACTIVATE' }],
      latestRows: [organization, { ...organization, id: 'o-2', code: 'OLD', name: '비활성 예정 조직' }], errors: [],
    } }));
    await changeCell(view, '조직 이름 1', '저장할 편집');
    fireEvent.click(view.getByLabelText('1행 선택'));
    const controls = Array.from(view.container.querySelectorAll<HTMLButtonElement | HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>('form button,form input,form select,form textarea'));
    const before = controls.map(control => control.disabled);
    const originalPayload = new FormData(bulkForm(view));
    await save(view);
    const locked = controls.every(control => control.disabled);
    fireEvent.click(view.getByLabelText('조직 이름 1'), { detail: 1 });
    expect(view.queryByRole('textbox', { name: '조직 이름 1' })).toBeNull();
    act(() => {
      (view.getByRole('button', { name: '같은 레벨 추가' }) as HTMLButtonElement).click();
      (view.getByRole('button', { name: '비활성화' }) as HTMLButtonElement).click();
      (view.getByRole('button', { name: '변경 취소' }) as HTMLButtonElement).click();
    });
    await act(async () => failure === '503'
      ? complete(response({ page: 'org/problem', csrf, data: { message: '잠시 후 재시도하세요.' } }, 503))
      : reject(new TypeError('Failed to fetch')));
    expect(locked).toBe(true);
    expect(controls.map(control => control.disabled)).toEqual(before);
    expect(cellValue(view, '조직 이름 1')).toBe('저장할 편집');
    expect(view.getByLabelText('조직 이름 2').getAttribute('aria-disabled')).toBe('true');
    expect(view.queryByLabelText('조직 이름 3')).toBeNull();
    // 행을 고르면 선택 조직 상세(GET)도 불러오므로 저장 요청(POST)만 센다.
    const posts = () => fetcher.mock.calls.filter(call => call[1]?.method?.toUpperCase() === 'POST');
    const sent = posts()[0][1]?.body as URLSearchParams;
    expect(sent.get('rows')).toBe(originalPayload.get('rows'));
    expect(sent.get('commandId')).toBe(originalPayload.get('commandId'));
    expect(sent.get('_csrf')).toBe('csrf');
    await act(async () => fireEvent.submit(bulkForm(view)));
    expect(posts()).toHaveLength(2);
    const retried = posts()[1][1]?.body as URLSearchParams;
    expect(retried.get('commandId')).toBe(sent.get('commandId'));
    expect(retried.get('rows')).toBe(sent.get('rows'));
  });

  it('이동 취소 후 같은 뒤로가기·앞으로가기를 다시 시도할 수 있다', async () => {
    const restoredAt = (path: string) => new Promise<void>(resolve => {
      const listener = () => {
        if (location.pathname !== path) return;
        window.removeEventListener('popstate', listener);
        resolve();
      };
      window.addEventListener('popstate', listener);
    });
    history.replaceState(null, '', '/history-sentinel');
    history.pushState(null, '', '/admin/organizations?q=개발&page=1');
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(response(page('employees'), 200, '/admin/employees'))
      .mockResolvedValueOnce(response(page(), 200, '/admin/organizations?q=개발&page=1'))
      .mockResolvedValueOnce(response(page('employees'), 200, '/admin/employees'));
    vi.stubGlobal('fetch', fetcher);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    const view = await show();
    fireEvent.click(view.getByRole('button', { name: '인사관리' }));
    fireEvent.click(view.getByRole('button', { name: '사원' }));
    fireEvent.click(view.getByRole('link', { name: '인사기본' }));
    await view.findByLabelText('이름 1', {}, { timeout: 5000 });
    await changeCell(view, '이름 1', '직원 편집');
    const backRestored = restoredAt('/admin/employees');
    act(() => history.back());
    await waitFor(() => expect(confirm).toHaveBeenCalledTimes(1));
    await backRestored;
    await waitFor(() => expect(location.pathname).toBe('/admin/employees'));
    confirm.mockReturnValueOnce(true);
    act(() => history.back());
    await view.findByLabelText('조직 이름 1', {}, { timeout: 5000 });
    expect(location.pathname).toBe('/admin/organizations');
    expect(new URL(String(fetcher.mock.calls[1][0]), location.origin).pathname).toBe('/admin/organizations');
    expect(new URL(String(fetcher.mock.calls[1][0]), location.origin).searchParams.get('page')).toBe('1');
    await changeCell(view, '조직 이름 1', '조직 편집');
    const forwardRestored = restoredAt('/admin/organizations');
    act(() => history.forward());
    await waitFor(() => expect(confirm).toHaveBeenCalledTimes(3));
    await forwardRestored;
    await waitFor(() => expect(location.pathname).toBe('/admin/organizations'));
    confirm.mockReturnValueOnce(true);
    act(() => history.forward());
    await view.findByLabelText('이름 1', {}, { timeout: 5000 });
    expect(location.pathname).toBe('/admin/employees');
    expect(fetcher).toHaveBeenCalledTimes(3);
    expect(new URL(String(fetcher.mock.calls[2][0]), location.origin).pathname).toBe('/admin/employees');
  });

  it('저장은 확인 창에서 건수와 사유를 확인한 뒤 시트 폼으로 보내고 창을 닫으면 편집을 유지한다', async () => {
    const fetcher = vi.fn<typeof fetch>().mockImplementation(() => new Promise(() => {}));
    vi.stubGlobal('fetch', fetcher);
    const view = await show();
    expect(view.container.querySelector('[row-id="row-org"] [col-id="state"]')?.textContent).toBe('');
    await changeCell(view, '조직 이름 1', '개발본부');
    expect(view.container.querySelector('[row-id="row-org"] [col-id="state"]')?.textContent).toBe('수정');
    fireEvent.click(view.getByRole('button', { name: '저장' }));
    const dialog = await view.findByRole('dialog', { name: '변경 내용 저장' });
    expect(within(dialog).getByText('수정 1건')).toBeTruthy();
    fireEvent.click(within(dialog).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(view.queryByRole('dialog')).toBeNull());
    expect(cellValue(view, '조직 이름 1')).toBe('개발본부');
    await save(view, '조직 개편');
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
    const body = fetcher.mock.calls[0][1]?.body as URLSearchParams;
    expect(body.get('reason')).toBe('조직 개편');
    expect(JSON.parse(body.get('rows')!)[0]).toMatchObject({ clientRowId: 'row-org', name: '개발본부' });
    expect(body.get('_csrf')).toBe('csrf');
  });

  it('확인 창을 거치지 않은 제출은 보내지 않고 확인 창을 연다', async () => {
    const fetcher = vi.fn<typeof fetch>(); vi.stubGlobal('fetch', fetcher);
    const view = await show();
    await changeCell(view, '조직 이름 1', '개발본부');
    fireEvent.submit(bulkForm(view));
    expect(await view.findByRole('dialog', { name: '변경 내용 저장' })).toBeTruthy();
    expect(fetcher).not.toHaveBeenCalled();
  });

  it('사유 422는 확인 창을 다시 열고 사유 칸에 오류와 초점을 둔다', async () => {
    const failed = page('organizations', { error: '변경 사유를 입력하세요.', organizationSheet: {
      commandId: 'posted-command', reason: '', rows: [{ ...orgRow, name: '새 이름' }], latestRows: [organization],
      errors: [{ clientRowId: '', field: 'reason', message: '변경 사유를 입력하세요.' }],
    } });
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValue(response(failed, 422)));
    const view = await show();
    await changeCell(view, '조직 이름 1', '새 이름');
    await save(view, ' ');
    const dialog = await waitFor(() => {
      const element = view.getByRole('dialog', { name: '변경 내용 저장' });
      expect(within(element).getByText('변경 사유를 입력하세요.')).toBeTruthy();
      return element;
    });
    const reason = within(dialog).getByLabelText('일괄 변경 사유');
    await waitFor(() => expect(document.activeElement).toBe(reason));
    expect(reason.getAttribute('aria-invalid')).toBe('true');
    expect(view.container.querySelector('.wl-org-workspace .notice.error')).toBeNull();
    expect(view.queryByRole('navigation', { name: '조직 편집 시트 오류 위치' })).toBeNull();
  });
});

const headForm = { commandId: 'head-command', organizationId: 'o-1', employeeId: 'e-1', validFrom: '2026-10-27', expectedVersion: 3, reason: '조직장 검토' };
const organizationHeads = { asOf: '2026-10-26T15:00:00Z', today: '2026-10-27', organizationId: 'o-1', organizations: [organization], candidates: [{ id: 'e-1', employeeNo: 'E001', employeeName: '김직원', joinedOn: '2026-10-01', leftOn: null }], history: [{ id: 'head-1', organizationId: 'o-1', employeeId: 'e-2', employeeNo: 'E002', employeeName: '이전조직장', validFrom: '2026-10-01', validTo: '2026-10-27', supersededAt: null, reason: '첫 배정', version: 1, eligible: false, approverEligible: false }], form: headForm };
const companyOrganizations = { asOf: organizationHeads.asOf, today: '2026-10-27', organizationId: 'o-1', q: '김 & 개발', page: 1, hasNext: true,
  organizations: [{ ...organization, headEmployeeNo: 'E002', headEmployeeName: '박조직장', headEligible: true, headApproverEligible: false }, { ...organization, id: 'o-2', code: 'BACK', name: '백엔드팀', parentId: 'o-1', headEmployeeNo: null, headEmployeeName: null, headEligible: false, headApproverEligible: false }],
  selectedOrganization: { ...organization, headEmployeeNo: 'E002', headEmployeeName: '박조직장', headEligible: true, headApproverEligible: false },
  employees: [{ id: 'e-1', employeeNo: 'E001', employeeName: '김직원', organizationName: '개발팀' }],
};
function featurePage(name: string, data: Record<string, unknown>, roles = ['EMPLOYEE', 'ATTENDANCE_ADMIN']) {
  return { page: name, data: { workspacePrincipal: { roles }, workspaceEmployee: { employeeName: '직원', companyName: '합성회사' }, ...data }, csrf };
}
describe('조직장·조직도', () => {
  it('담당자는 조직도 안에서 조회 문맥을 유지하며 종료일을 포함해 조직장 배정을 미리 본다', async () => {
    const view = await show(featurePage('company/organizations', { companyOrganizations, organizationHeads }));
    expect(view.getByRole('heading', { name: '조직도' })).toBeTruthy();
    fireEvent.click(view.getByRole('button', { name: '조직장 배정' }));
    const form = view.container.querySelector('main form[action="/admin/organization-heads/commands"]') as HTMLFormElement;
    expect(form).toBeTruthy();
    expect(view.getByLabelText('종료일 (마지막 담당일)')).toBeTruthy();
    expect(view.getByRole('button', { name: '미리보기' })).toBeTruthy();
    expect(view.queryByRole('button', { name: '배정 저장' })).toBeNull();
    const body = new FormData(form);
    expect(body.get('q')).toBe('김 & 개발');
    expect(body.get('page')).toBe('1');
    expect(body.get('organizationId')).toBe('o-1');
  });

  it('제시된 마지막 담당일을 넣고 날짜를 다시 편집하면 새 미리보기를 요구한다', async () => {
    const view = await show(featurePage('company/organizations', {
      companyOrganizations, organizationHeads,
      headCommand: { ...headForm, operation: 'ASSIGN', lastDay: null },
      headPreview: {
        after: { employeeName: '김직원', validFrom: '2026-10-27', lastDay: '2026-10-29' },
        vacancy: { from: '2026-10-30', through: '2026-10-31' },
      },
    }));
    expect(view.getByRole('heading', { name: '변경 미리보기' })).toBeTruthy();
    expect(view.getByText('2026-10-30 ~ 2026-10-31')).toBeTruthy();
    const date = view.getByLabelText('종료일 (마지막 담당일)') as HTMLInputElement;
    expect(date.value).toBe('2026-10-29');
    expect(view.getByRole('button', { name: '배정 저장' })).toBeTruthy();
    fireEvent.change(date, { target: { value: '2026-10-28' } });
    expect(date.value).toBe('2026-10-28');
    expect(view.queryByRole('button', { name: '배정 저장' })).toBeNull();
    expect(view.getByRole('button', { name: '미리보기' })).toBeTruthy();
  });

  it('조직도 이력에서 종료일 변경의 이전 날짜와 새 날짜 및 변경 사유를 확인한다', async () => {
    const view = await show(featurePage('company/organizations', {
      companyOrganizations,
      organizationHeads: { ...organizationHeads, endChanges: [{
        id: 'end-1', reason: '근무 일정 <조정>', occurredAt: '2026-10-26T15:00:00Z',
        validFrom: '2026-10-01', beforeValidTo: '2026-11-03', afterValidTo: '2026-11-01',
      }] },
    }));
    const record = view.getByRole('region', { name: '종료일 변경 기록' });
    expect(record.textContent).toContain('변경 전 마지막 담당일 2026-11-02');
    expect(record.textContent).toContain('변경 후 마지막 담당일 2026-10-31');
    expect(record.textContent).toContain('변경 사유 근무 일정 <조정>');
  });

  it('조직장 이력과 선택 조직 직원을 공통 조회 그리드로 표시한다', async () => {
    const heads = await show(featurePage('org/organization-heads', { organizationHeads }));
    const history = heads.getByRole('region', { name: '조직장 배정 이력' });
    expect(history.querySelector('.ag-root-wrapper')).toBeTruthy();
    for (const name of ['사번', '조직장', '상태', '결재 자격']) expect(history.textContent).toContain(name);
    cleanup();
    const company = await show(featurePage('company/organizations', { companyOrganizations }));
    expect(company.getByRole('region', { name: '선택 조직 직원' }).querySelector('[row-id="e-1"]')).toBeTruthy();
    expect(company.getByRole('navigation', { name: '조직 계층' }).querySelector('details > summary')).toBeTruthy();
  });

  it('조직장 POST 대기 중 다른 배정·종료 폼 입력도 잠그고 실패하면 복구한다', async () => {
    let complete!: (value: Response) => void;
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockReturnValue(new Promise<Response>(resolve => { complete = resolve; })));
    const view = await show(featurePage('org/organization-heads', { organizationHeads }));
    const assignment = view.container.querySelector('form[action="/admin/organization-heads"][method="post"]')!;
    const otherReason = view.getByLabelText('종료 사유') as HTMLTextAreaElement;
    const endButton = view.getByRole('button', { name: '배정 종료' }) as HTMLButtonElement;
    expect(otherReason.disabled).toBe(false); expect(endButton.disabled).toBe(true);
    fireEvent.submit(assignment);
    const otherLocked = otherReason.disabled;
    await act(async () => complete(response({ page: 'org/problem', csrf, data: { message: '다시 시도하세요.' } }, 503)));
    expect(otherLocked).toBe(true);
    expect(otherReason.disabled).toBe(false); expect(endButton.disabled).toBe(true);
    expect(otherReason.value).toBe('조직장 검토');
  });
  it('관리자 조직장 배정과 종료는 별도 POST·버전·적용일·사유를 보낸다', async () => {
    const view = await show(featurePage('org/organization-heads', { organizationHeads }));
    const assign = view.container.querySelector('form[action="/admin/organization-heads"][method="post"]') as HTMLFormElement;
    const end = view.container.querySelector('form[action="/admin/organization-heads/end"]') as HTMLFormElement;
    expect(assign).toBeTruthy(); expect(end).toBeTruthy();
    const body = new FormData(assign);
    expect(body.get('employeeId')).toBe('e-1'); expect(body.get('expectedVersion')).toBe('3');
    expect(body.get('organizationId')).toBe('o-1'); expect(body.get('commandId')).toBe('head-command');
    expect(new FormData(end).has('employeeId')).toBe(false);
    expect(assign.querySelector('input[type="date"]')?.getAttribute('min')).toBe('2026-10-27');
    expect(view.getByText(/조직장 배정으로 관리·결재 권한/)).toBeTruthy();
    expect(view.getByRole('link', { name: '조직관리' }).getAttribute('aria-current')).toBe('page');
  });
  it('조직장 이력·부재와 결재 적격성을 구분하고 오류 입력을 보존한다', async () => {
    const view = await show(featurePage('org/organization-heads', { error: '재직 기간을 확인하세요.', organizationHeads: { ...organizationHeads, form: { ...headForm, employeeId: 'missing', reason: '기존 입력' } } }));
    expect(view.getByText('이전조직장')).toBeTruthy();
    expect(view.getByText('재지정 필요')).toBeTruthy();
    expect(view.getByText('결재 자격 없음')).toBeTruthy();
    expect(view.getByText('재직 기간을 확인하세요.')).toBeTruthy();
    const assign = view.container.querySelector('form[action="/admin/organization-heads"][method="post"]') as HTMLFormElement;
    expect(new FormData(assign).get('employeeId')).toBe('missing');
    expect(new FormData(assign).get('reason')).toBe('기존 입력');
    expect(view.getByText('현재 선택값 (재지정 필요)')).toBeTruthy();
  });
  it('대표 조직도는 계층을 접고 펼치며 현재 조직장과 선택 조직 직원만 읽는다', async () => {
    const view = await show(featurePage('company/organizations', { companyOrganizations }, ['EMPLOYEE', 'COMPANY_REPRESENTATIVE']));
    expect(view.getByRole('heading', { name: '조직도' })).toBeTruthy();
    const tree = view.getByRole('navigation', { name: '조직 계층' });
    expect(tree.querySelector('details > summary')).toBeTruthy();
    expect(tree.textContent).toContain('박조직장'); expect(tree.textContent).toContain('백엔드팀');
    expect(view.container.querySelector('main')?.textContent).toContain('E001');
    expect(view.container.querySelector('main')?.textContent).toContain('선택 조직의 오늘 유효 소속');
    expect(view.container.querySelector('main form[method="post"]')).toBeNull();
    expect(view.queryByRole('link', { name: '조직장 배정' })).toBeNull();
    expect(view.getByRole('link', { name: '조직도' }).getAttribute('href')).toBe('/company/organizations');
  });
  it('조직도 검색·페이지 조건을 보존하고 조직 선택은 페이지를 초기화한다', async () => {
    const view = await show(featurePage('company/organizations', { companyOrganizations }));
    const next = new URL(view.getByRole('link', { name: '다음' }).getAttribute('href')!, location.origin);
    expect(next.searchParams.get('q')).toBe('김 & 개발'); expect(next.searchParams.get('organizationId')).toBe('o-1'); expect(next.searchParams.get('page')).toBe('2');
    const link = new URL(view.getByRole('link', { name: 'BACK · 백엔드팀' }).getAttribute('href')!, location.origin);
    expect(link.searchParams.get('organizationId')).toBe('o-2'); expect(link.searchParams.get('page')).toBe('0');
    expect((view.getByLabelText('선택 조직 사번·이름 검색') as HTMLInputElement).value).toBe('김 & 개발');
    expect((view.getByLabelText('선택 조직 사번·이름 검색') as HTMLInputElement).maxLength).toBe(100);
  });
  it('공석·부적격 조직장·직원 없음은 실제 상태를 표시한다', async () => {
    const view = await show(featurePage('company/organizations', { companyOrganizations: { ...companyOrganizations, selectedOrganization: { ...companyOrganizations.selectedOrganization, headEligible: false }, employees: [], hasNext: false } }));
    const main = view.container.querySelector('main')!;
    expect(main.textContent).toContain('조직장 미배정'); expect(main.textContent).toContain('재지정 필요'); expect(main.textContent).toContain('조회된 직원이 없습니다.');
  });
});

describe('조직장 칸 표시', () => {
  it('조직장이 없으면 빈칸으로 두고 미배정 문구를 쓰지 않는다', async () => {
    const view = await show(headsPage());
    expect(view.container.querySelector('.ag-row [col-id="head"]')?.textContent).toBe('');
    expect(view.container.querySelector('.wl-org-workspace')?.textContent).not.toContain('미배정');
  });
});

describe('조직도 편집과 선택 조직 상세', () => {
  const panel = { organizationId: 'o-1', heads: organizationHeads, members: [{ id: 'e-1', employeeNo: 'E001', employeeName: '김직원' }], membersHasNext: false };
  const treeData = (overrides: Record<string, unknown> = {}) => ({ selectedOrganizationId: 'o-1', organizationPanel: panel,
    organizationSheet: { commandId: 'batch-command', reason: '', rows: [{ ...orgRow, clientRowId: 'o-1' }], latestRows: [organization], errors: [] }, ...overrides });
  const savedTree = (overrides: Record<string, unknown> = {}) => page('organizations', treeData(overrides));
  const child = { ...organization, id: 'o-2', code: 'BACK', name: '백엔드팀', parentId: 'o-1' };
  const twoLevels = { organizationSheet: { commandId: 'batch-command', reason: '',
    rows: [{ ...orgRow, clientRowId: 'o-1' }, { ...child, version: undefined, clientRowId: 'o-2', expectedVersion: 3, operation: 'UPDATE' }],
    latestRows: [organization, child], errors: [] } };
  it('하위 조직 추가는 선택 조직 아래에 새 행을 넣고 저장 전 새 상위는 parentClientRowId로 보낸다', async () => {
    const view = await show(savedTree());
    fireEvent.click(view.getByRole('button', { name: '하위 조직 추가' }));
    await changeCell(view, '조직 이름 2', '백엔드팀');
    fireEvent.click(view.getByRole('button', { name: '하위 조직 추가' }));
    await changeCell(view, '조직 이름 3', '플랫폼파트');
    const [team, part] = postedRows(view);
    expect(team).toMatchObject({ operation: 'CREATE', name: '백엔드팀', parentId: 'o-1', sortOrder: 1 });
    expect(team).not.toHaveProperty('parentClientRowId');
    expect(part).toMatchObject({ operation: 'CREATE', name: '플랫폼파트', parentId: null, parentClientRowId: team.clientRowId });
    expect(view.container.querySelector(`[row-id="${String(part.clientRowId)}"] .wl-org-tree-cell`)?.getAttribute('data-depth')).toBe('2');
    fireEvent.click(view.getByLabelText('2행 선택'));
    fireEvent.click(view.getByRole('button', { name: '비활성화' }));
    expect(postedRows(view)).toEqual([]);
  });
  it('조직도관리 상세의 상위 조직 후보에서 자기·하위를 빼고 경로와 하위 수를 보여 준다', async () => {
    const view = await show(savedTree(twoLevels));
    const detail = view.getByRole('region', { name: '선택 조직 상세' });
    const parent = within(detail).getByLabelText('상위 조직') as HTMLSelectElement;
    expect(Array.from(parent.options).map(option => option.value)).toEqual(['']);
    expect(view.getByText('개발팀', { selector: '.wl-org-path' })).toBeTruthy();
    expect(within(detail).queryByRole('tab', { name: '조직장' })).toBeNull();
  });
  it('조직관리는 오늘 조직도를 읽기 전용으로 보여 주고 상세에서 조직원·조직장을 관리한다', async () => {
    const view = await show(headsPage(treeData(twoLevels)));
    expect(view.getByRole('heading', { name: '조직관리' })).toBeTruthy();
    expect(view.queryByRole('button', { name: '하위 조직 추가' })).toBeNull();
    expect(within(view.getByRole('region', { name: '조직 편집 시트' })).queryByRole('button', { name: '저장' })).toBeNull();
    expect(view.getByRole('link', { name: '조직도관리에서 변경' }).getAttribute('href')).toBe('/admin/organization-chart');
    expect(view.getByLabelText('조직 이름 1').getAttribute('aria-readonly')).toBe('true');
    const detail = view.getByRole('region', { name: '선택 조직 상세' });
    expect(within(detail).queryByRole('combobox', { name: '상위 조직' })).toBeNull();
    expect(view.getByText('하위 조직').nextElementSibling?.textContent).toBe('1개');
    expect(view.getByText('소속 인원').nextElementSibling?.textContent).toBe('1명');
    fireEvent.click(view.getByRole('tab', { name: '조직원 1' }));
    expect(view.getByRole('cell', { name: 'E001' })).toBeTruthy();
    expect(view.getByRole('link', { name: '인사정보 일괄관리에서 보기' }).getAttribute('href')).toBe('/admin/employees/bulk-edit?organizationId=o-1');
    fireEvent.click(view.getByRole('tab', { name: '조직장' }));
    expect(view.container.querySelector('.wl-org-detail form[action="/admin/organization-heads/sheet"]')).toBeTruthy();
  });
  it('조직장 탭은 시작일·종료일 시트로 조직장 기간을 저장하고 실패한 입력을 되살린다', async () => {
    const draft = { organizationId: 'o-1', commandId: 'sheet-command', reason: '조직장 검토', errors: [],
      rows: [{ clientRowId: '2c7c5c64-2d8e-4c43-9c1b-7e0f6b4f6f11', id: null, operation: 'CREATE', employeeId: 'e-1', validFrom: '2026-11-01', lastDay: '' }] };
    const view = await show(headsPage(treeData({ headSheet: draft, error: '이미 다른 조직장 배정이 있습니다.' })));
    const form = view.container.querySelector('.wl-org-detail form[action="/admin/organization-heads/sheet"]') as HTMLFormElement;
    expect(new FormData(form).get('organizationId')).toBe('o-1');
    expect(new FormData(form).get('commandId')).toBe('sheet-command');
    expect(JSON.parse(String(new FormData(form).get('rows')))).toEqual([expect.objectContaining({ operation: 'CREATE', employeeId: 'e-1', validFrom: '2026-11-01' })]);
    expect(view.getAllByText('이미 다른 조직장 배정이 있습니다.').length).toBe(1);
  });
});

describe('조직도관리 이력', () => {
  const version = (id: string, validFrom: string, status: string, extra: Record<string, unknown> = {}) =>
    ({ id, name: `${validFrom} 조직도`, validFrom, lastDay: null, status, applyError: null, version: 2, nodeCount: 1, ...extra });
  function chartPage(selected: ReturnType<typeof version>, editable: boolean) {
    const base = page();
    const versions = [version('v-past', '2026-01-01', 'PAST', { lastDay: '2026-06-30' }), version('v-1', '2026-07-01', 'CURRENT'),
      version('v-next', '2027-01-01', 'FUTURE'), version('v-fail', '2026-10-01', 'PENDING', { applyError: '개발팀에 소속 사원이 있습니다.' })];
    return { ...base, data: { ...base.data, organizationChart: { ...(base.data.organizationChart as object), versions, selected, editable } } };
  }
  it('시작일별 조직도 이력과 상태를 보여 주고 지난 조직도는 조회만 된다', async () => {
    const view = await show(chartPage(version('v-past', '2026-01-01', 'PAST'), false));
    const history = view.getByRole('complementary', { name: '조직도 이력' });
    expect(within(history).getAllByRole('row').slice(1).map(row => row.textContent)).toEqual([
      '2026-10-01 조직도2026-10-01적용 대기개발팀에 소속 사원이 있습니다.',
      '2027-01-01 조직도2027-01-01예정', '2026-07-01 조직도2026-07-01적용중', '2026-01-01 조직도2026-01-012026-06-30지난']);
    expect(within(history).getByRole('link', { name: '2027-01-01 조직도' }).getAttribute('href')).toBe('/admin/organization-chart?versionId=v-next');
    expect(view.queryByRole('button', { name: '하위 조직 추가' })).toBeNull();
    expect(view.getByText('지난 조직도는 조회만 할 수 있습니다.')).toBeTruthy();
    expect(view.queryByText('예정 조직도 삭제')).toBeNull();
    const create = history.querySelector('form[action="/admin/organization-chart"]') as HTMLFormElement;
    expect(create.querySelector('input[name="validFrom"]')?.getAttribute('min')).toBe('2026-10-27');
    expect(new FormData(create).get('validFrom')).toBe('2026-10-27');
    expect(Object.keys(Object.fromEntries(new FormData(create)))).toEqual(expect.arrayContaining(['commandId', 'validFrom', 'name', 'reason']));
  });
  it('이력 머리에서 새 조직도 버튼으로 입력을 열고 닫는다', async () => {
    const view = await show(chartPage(version('v-past', '2026-01-01', 'PAST'), false));
    const history = within(view.getByRole('complementary', { name: '조직도 이력' }));
    const add = history.getByRole('button', { name: '새 조직도' });
    expect(add.getAttribute('aria-expanded')).toBe('false');
    expect(history.queryByRole('button', { name: '만들기' })).toBeNull();

    fireEvent.click(add);
    expect(add.getAttribute('aria-expanded')).toBe('true');
    expect(history.getByRole('button', { name: '만들기' })).toBeTruthy();
    expect(document.activeElement).toBe(history.getByLabelText('시작일'));

    fireEvent.click(add);
    expect(add.getAttribute('aria-expanded')).toBe('false');
    expect(history.queryByRole('button', { name: '만들기' })).toBeNull();
  });
  it('예정 조직도는 편집하고 삭제할 수 있으며 저장은 그 버전으로 보낸다', async () => {
    const view = await show(chartPage(version('v-next', '2027-01-01', 'FUTURE'), true));
    expect(view.getByRole('button', { name: '하위 조직 추가' })).toBeTruthy();
    const form = view.container.querySelector('form[action="/admin/organization-chart/v-next/bulk"]') as HTMLFormElement;
    expect(new FormData(form).get('expectedVersion')).toBe('2');
    const remove = view.container.querySelector('form[action="/admin/organization-chart/v-next/delete"]') as HTMLFormElement;
    expect(new FormData(remove).get('expectedVersion')).toBe('2');
    expect(view.getByRole('button', { name: '2027-01-01 조직도 삭제' })).toBeTruthy();
  });
});
