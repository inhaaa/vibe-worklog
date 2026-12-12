// @vitest-environment jsdom
import React from 'react';
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { App } from '../App';
import { AttendanceListBackLink, attendanceListReturn } from './CompanyAttendanceNavigation';

const profile = {
  employeeNo: 'E001', employeeName: '김직원', companyName: '합성회사', email: 'employee@example.test',
  joinedOn: '2026-10-01', leftOn: null, organizationName: '개발팀', scheduleName: '고정 근무',
  approverName: '박승인', approverEligible: true,
  roles: ['EMPLOYEE', 'ATTENDANCE_ADMIN', 'COMPANY_REPRESENTATIVE', 'APPROVER'],
  asOf: '2026-10-26T15:00:00Z',
};
const organization = { id: 'o-1', code: 'DEV', name: '개발팀' };
const employee = { id: 'e-1', employeeNo: 'E001', employeeName: '김직원', organizationName: '개발팀' };
const roleMember = { employeeId: 'e-1', employeeNo: 'E001', employeeName: '김직원', organizationName: '개발팀',
  version: 1, available: true, editable: true, restriction: null };
const unavailableMember = { ...roleMember, employeeId: 'e-2', employeeNo: 'E002', employeeName: '박직원',
  available: false, editable: false, restriction: '계정 비활성' };
const roleDirectory = { roles: [{ code: 'APPROVER', label: '결재 담당', editable: true, memberCount: 54 }],
  role: 'APPROVER', members: [roleMember, unavailableMember], actorEmployeeId: 'admin',
  q: '', page: 0, hasNext: false, total: 2 };
const attendance = {
  month: '2026-10', asOf: profile.asOf, organizationId: 'o-1', employeeId: 'e-1', q: '김 & 개발', page: 1, hasNext: true,
  organizations: [organization], employees: [{ ...employee, employmentStatus: 'WORKING',
    scheduledMillis: 576000000, confirmedWorkMillis: 432000000, remainingMillis: 144000000 }], selectedEmployee: employee,
  days: [{ workDate: '2026-10-26', scheduledMillis: 28800000, actualWorkMillis: 28800000, leaveDays: 0, status: 'CONFIRMED',
    current: true, effectiveIn: '2026-10-26T00:00:00Z', effectiveOut: '2026-10-26T09:00:00Z' }],
};
const requests = {
  year: 2026, asOf: profile.asOf, organizationId: 'o-1', status: 'APPROVED', page: 1, hasNext: true,
  organizations: [organization],
  requests: [{ id: 'r-1', employeeNo: 'E001', employeeName: '김직원', organizationName: '개발팀', kind: 'LEAVE_DAY', status: 'APPROVED', fromDate: '2026-10-26', toDate: '2026-10-26', quantityDays: 1, effectStatus: 'EFFECTIVE', submittedAt: '2026-10-25T15:00:00Z' }],
};

async function show(page: string, data: Record<string, unknown>) {
  const view = render(<App initial={{ page, data: {
    workspacePrincipal: { roles: ['EMPLOYEE', 'COMPANY_REPRESENTATIVE'] },
    workspaceEmployee: { employeeName: '김직원', companyName: '합성회사' }, ...data,
  }, csrf: { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' } }} />);
  await waitFor(() => {
    for (const sheet of view.container.querySelectorAll('.w-sheet'))
      expect(sheet.querySelector('[row-id], .ag-overlay-no-rows-center')).not.toBeNull();
  });
  return view;
}
afterEach(cleanup);

it('인사정보 7개 탭을 읽기 전용으로 표시하고 키보드로 이동한다', async () => {
  const view = await show('workspace/profile', { profile, personalDetails: { employeeId: 'e-1', version: 0, form: {}, entries: [], appointments: [] } });
  const tabs = view.getAllByRole('tab');
  expect(tabs.map(tab => tab.textContent)).toEqual(['기본사항', '발령내역', '가족사항', '학력사항', '자격사항', '어학사항', '주소·연락처']);
  expect(view.getByRole('tabpanel').textContent).not.toContain('주민등록번호');
  expect(view.container.textContent).not.toContain('개인 정보와 입사 정보를 한눈에 확인하세요.');
  expect(view.getByRole('tabpanel').textContent).toContain('인정경력');
  expect(view.getByRole('tabpanel').textContent).toContain('2026-10-01');
  const groups = within(view.getByRole('tabpanel')).getAllByRole('region');
  expect(groups.map(group => group.getAttribute('data-info-group'))).toEqual(['identity', 'employment', 'additional']);
  expect(groups.every(group => group.closest('.t-my-profile'))).toBe(true);
  fireEvent.keyDown(tabs[0], { key: 'ArrowRight' });
  expect(tabs[1].getAttribute('aria-selected')).toBe('true');
  expect(view.getByRole('tabpanel').textContent).toContain('등록된 발령내역이 없습니다.');
  fireEvent.click(tabs[2]);
  expect(view.getByRole('tabpanel').textContent).toContain('등록된 가족사항이 없습니다.');
  expect(view.container.querySelector('main form')).toBeNull();
});

describe('내 정보·권한 목록·회사 현황', () => {
  it('내 정보는 인사 탭만 보이고 계정·배정·역할 정보는 보이지 않는다', async () => {
    const view = await show('workspace/profile', { profile: { ...profile, organizationHeadName: '김조직장',
      approvalPreview: { source: 'ORGANIZATION_ROUTE', routeName: '팀 결재', approverName: null, eligible: false, message: '조직장 공석' } },
      personalDetails: { employeeId: 'e-1', version: 0, form: {}, entries: [], appointments: [] } });
    const main = view.container.querySelector('main')!;
    expect(view.getByRole('heading', { name: '내 정보' })).toBeTruthy();
    for (const text of ['기존 배정 기준', '계정과 업무 배정', 'employee@example.test', '김조직장', '박승인', '조회 기준', '공통 · 관리자', '고정 근무', '팀 결재', '조직장 공석'])
      expect(main.textContent).not.toContain(text);
    expect(view.getAllByRole('tab')).toHaveLength(7);
  });

  it('선택 권한의 검색·페이지 조건과 기존 단건 권한 관리 연결을 제공한다', async () => {
    const view = await show('org/access-list', { roleDirectory: { ...roleDirectory, q: '김 & 개발', page: 1, hasNext: true } });
    expect((view.getByLabelText('사번·이름 검색') as HTMLInputElement).value).toBe('김 & 개발');
    expect(view.getByRole('link', { name: '김직원 권한 관리' }).getAttribute('href')).toBe('/admin/employees/e-1/access');
    const next = new URL(view.getByRole('link', { name: '다음' }).getAttribute('href')!, location.origin);
    expect(next.searchParams.get('q')).toBe('김 & 개발');
    expect(next.searchParams.get('page')).toBe('2');
    expect(next.searchParams.get('role')).toBe('APPROVER');
    expect(view.container.querySelector('main')?.textContent).toContain('계정 비활성');
    expect(view.container.querySelector('main form[method="post"]')).toBeNull();
    expect(view.getByRole('grid', { name: '권한 사원 시트' })).toBeTruthy();
    expect(view.container.querySelector('[row-id="e-2"]')?.textContent).toContain('박직원');
  });

  it('권한 검색 결과가 없으면 빈 상태를 표시한다', async () => {
    const view = await show('org/access-list', { roleDirectory: { ...roleDirectory, members: [], total: 0 } });
    expect(view.getByText('선택한 권한의 사원이 없습니다.')).toBeTruthy();
    expect(view.queryByRole('link', { name: '다음' })).toBeNull();
    expect(view.queryByRole('link', { name: '이전' })).toBeNull();
  });

  it('권한 시트 정렬·표시 필터 후에도 해당 사원의 관리 링크를 보존한다', async () => {
    const view = await show('org/access-list', {
      roleDirectory: { ...roleDirectory, members: [unavailableMember, roleMember] },
    });
    const grid = view.getByRole('grid', { name: '권한 사원 시트' });
    fireEvent.click(within(grid).getByRole('columnheader', { name: /이름/ }).querySelector('.ag-header-cell-label')!);
    await waitFor(() => expect(grid.querySelector('[row-id]')?.getAttribute('row-id')).toBe('e-1'));
    fireEvent.change(view.getByLabelText('권한 사원 시트 현재 페이지 필터'), { target: { value: '비활성' } });
    await waitFor(() => expect(view.queryByRole('link', { name: '김직원 권한 관리' })).toBeNull());
    expect(view.getByRole('link', { name: '박직원 권한 관리' }).getAttribute('href')).toBe('/admin/employees/e-2/access');
    expect(grid.querySelector('[row-id="e-2"]')).not.toBeNull();
  });

  it('회사 근무현황에서 월·현재 조직·사원 조건과 페이지를 유지한다', async () => {
    const view = await show('company/attendance', { companyAttendance: attendance });
    expect((view.getByLabelText('기준 월 (서울)') as HTMLInputElement).value).toBe('2026-10');
    expect((view.getByLabelText('현재 조직 (서울 오늘)') as HTMLSelectElement).value).toBe('o-1');
    const employees = view.getByRole('grid', { name: '회사 현황 대상 사원' });
    expect(within(employees).getAllByRole('columnheader').map(header => header.textContent?.trim())).toEqual([
      'No', '사번', '이름', '소속', '재직여부', '소정근로시간', '월근로시간', '잔여 필수 근무 시간',
    ]);
    const row = employees.querySelector<HTMLElement>('[row-id="e-1"]')!;
    expect(within(row).getByRole('gridcell', { name: 'E001' })).toBeTruthy();
    for (const value of ['51', '재직', '160:00', '120:00', '40:00'])
      expect(within(row).getByRole('gridcell', { name: value })).toBeTruthy();
    const selected = new URL(within(row).getByRole('link', { name: '김직원' }).getAttribute('href')!, location.origin);
    expect(selected.searchParams.get('employeeId')).toBe('e-1');
    expect(selected.searchParams.get('month')).toBe('2026-10');
    expect(selected.searchParams.get('q')).toBe('김 & 개발');
    expect(selected.searchParams.get('organizationId')).toBe('o-1');
    const next = new URL(view.getByRole('link', { name: '다음' }).getAttribute('href')!, location.origin);
    expect(next.searchParams.get('page')).toBe('2');
    expect(next.searchParams.get('month')).toBe('2026-10');
    expect(view.container.querySelector('main [col-id="actualWorkMillis"].ag-cell')?.textContent).toBe('8:00');
    expect(view.container.querySelector('main')?.textContent).not.toContain('밀리초');
    expect(view.container.querySelector('main form[method="post"]')).toBeNull();
    expect(view.container.querySelector('main a[href^="/admin/"]')).toBeNull();
    expect(view.getByRole('grid', { name: '회사 현황 대상 사원' })).toBeTruthy();
    const days = within(view.getByRole('grid', { name: '사원 일별 근무현황' }));
    expect(days.queryByRole('columnheader', { name: '출근시각' })).toBeNull();
    expect(days.queryByRole('columnheader', { name: '퇴근시각' })).toBeNull();
  });

  it.each(['사번 클릭', '시간 Enter', '순번 Space', '이름 링크'])('대상 사원의 %s으로 같은 조건에서 해당 사원의 일별 현황을 연다', async action => {
    const second = { ...employee, id: 'e-2', employeeNo: 'E002', employeeName: '김동료' };
    const model = { ...attendance, employees: [employee, second] };
    const view = await show('company/attendance', { companyAttendance: model });
    const grid = view.getByRole('grid', { name: '회사 현황 대상 사원' });
    const cell = (col: string) => grid.querySelector<HTMLElement>(`[row-id="e-2"] [col-id="${col}"]`)!;
    const original = location.href;
    const fetch = vi.fn(async () => Response.json({ page: 'company/attendance', csrf: {}, data: {
      workspacePrincipal: { roles: ['COMPANY_REPRESENTATIVE'] }, workspaceEmployee: profile,
      companyAttendance: { ...model, employeeId: second.id, selectedEmployee: second,
        days: [{ ...attendance.days[0], workDate: '2026-10-27', actualWorkMillis: 21600000 }] },
    } }));
    vi.stubGlobal('fetch', fetch);
    try {
      fireEvent.click(cell('employeeNo'), { ctrlKey: true });
      expect(fetch).not.toHaveBeenCalled();
      if (action === '사번 클릭') fireEvent.click(cell('employeeNo'));
      if (action === '시간 Enter') fireEvent.keyDown(cell('confirmedWorkMillis'), { key: 'Enter' });
      if (action === '순번 Space') fireEvent.keyDown(cell('__rowNumber'), { key: ' ' });
      if (action === '이름 링크') fireEvent.click(within(grid).getByRole('link', { name: '김동료' }));
      await view.findByRole('heading', { name: '김동료 · 2026-10 일별 현황' });
      expect(fetch).toHaveBeenCalledTimes(1);
      expect(Object.fromEntries(new URL(location.href).searchParams)).toEqual({
        month: '2026-10', organizationId: 'o-1', employeeId: 'e-2', q: '김 & 개발', page: '1',
      });
      const days = await view.findByRole('grid', { name: '사원 일별 근무현황' });
      expect(document.activeElement).toBe(view.getByRole('region', { name: '일별 현황' }));
      expect(await within(days).findByText('6:00')).toBeTruthy();
      expect(within(days).queryByText('2026-10-26')).toBeNull();
      const selected = view.getByRole('link', { name: '김동료' });
      expect(selected.getAttribute('aria-current')).toBe('true');
      expect(selected.closest('[row-id]')?.getAttribute('aria-selected')).toBe('true');
    } finally {
      vi.unstubAllGlobals();
      history.replaceState(null, '', original);
    }
  });

  it('확정 집계가 없어도 권한이 있는 담당자에게 유효 출퇴근 시각을 따로 표시한다', async () => {
    const view = await show('company/attendance', { canViewCheckout: true, companyAttendance: {
      ...attendance,
      days: [{ ...attendance.days[0], current: false, effectiveOut: '2026-10-26T16:05:00Z' },
        { ...attendance.days[0], workDate: '2026-10-27', effectiveIn: null, effectiveOut: null }],
    } });
    const grid = view.getByRole('grid', { name: '사원 일별 근무현황' });
    for (const label of ['출근시각', '퇴근시각', '일근무시간'])
      expect(within(grid).getByRole('columnheader', { name: label })).toBeTruthy();
    const cell = (date: string, field: string) => grid.querySelector(`[row-id="${date}"] [col-id="${field}"]`)?.textContent;
    expect(cell('2026-10-26', '__rowNumber')).toBe('1');
    expect(cell('2026-10-26', 'effectiveIn')).toBe('09:00');
    expect(cell('2026-10-26', 'effectiveOut')).toBe('10-27 01:05');
    expect(cell('2026-10-26', 'actualWorkMillis')).toBe('-');
    expect(cell('2026-10-27', 'effectiveOut')).toBe('-');
  });

  it('담당자에게만 회사 근무현황의 퇴근 누락 조회 진입점을 제공한다', async () => {
    const representative = await show('company/attendance', { companyAttendance: attendance });
    expect(representative.queryByRole('link', { name: '퇴근 누락' })).toBeNull();
    expect(representative.queryByRole('link', { name: '월말 확인 대상' })).toBeNull();
    representative.unmount();
    const admin = await show('company/attendance', { companyAttendance: attendance, canViewCheckout: true });
    expect(admin.getByRole('link', { name: '퇴근 누락' }).getAttribute('href')).toBe('/company/attendance?view=checkout');
    expect(admin.getByRole('link', { name: '월말 확인 대상' }).getAttribute('href')).toBe('/company/attendance?view=month-end');
  });

  function prepareCheckoutDialog() {
    Object.defineProperty(HTMLDialogElement.prototype, 'showModal', { configurable: true, value(this: HTMLDialogElement) { this.open = true; } });
    Object.defineProperty(HTMLDialogElement.prototype, 'close', { configurable: true, value(this: HTMLDialogElement) { this.open = false; } });
  }

  it('정정이 반영된 날의 원천·유효 기록과 복귀 조건을 유지한다', async () => {
    const date = '2026-10-26';
    const view = await show('company/attendance', { canViewCheckout: true, checkoutOperations: {
      date, to: '2026-10-27', latestDate: '2026-10-27', organizationId: 'o-1', options: [organization], q: '김 & 개발',
      status: 'CORRECTED', page: 1, hasPrevious: true, hasNext: true, error: null,
      rows: [{ employeeId: 'e-1', employeeNo: 'E001', employeeName: '김직원', organizationName: '개발팀', workDate: date,
        scheduledEnd: '22:00', workMode: 'SELECTIVE', sourceIn: '2026-10-26T00:00:00Z', sourceOut: null, effectiveIn: '2026-10-26T00:00:00Z',
        effectiveOut: '2026-10-26T09:00:00Z', requestId: 'r-1', requestState: 'APPROVED', recordState: 'CORRECTED',
        resultState: 'RECALCULATION_REQUIRED', actualWorkMillis: null, calculatedAt: null, resultReason: null }],
    } });
    expect(view.getByLabelText('근무일 시작일').getAttribute('max')).toBe('2026-10-27');
    expect(view.getByLabelText('근무일 종료일').getAttribute('max')).toBe('2026-10-27');
    const form = view.getByLabelText('소속').closest('form')!;
    expect(Object.fromEntries(new FormData(form))).toMatchObject({ from: date, to: '2026-10-27', organizationId: 'o-1' });
    expect(new FormData(form).has('page')).toBe(false);
    expect((view.getByLabelText('정정 상태') as HTMLSelectElement).value).toBe('CORRECTED');
    const grid = await view.findByRole('grid', { name: '퇴근 누락 현황' });
    expect(within(grid).getAllByRole('columnheader').map(column => column.textContent?.trim())).toEqual([
      'No', '근무일', '사번', '이름', '소속', '원천 출근', '원천 퇴근', '유효 퇴근', '정정 상태', '집계 상태', '상세',
    ]);
    for (const name of ['51', 'E001', '김직원']) expect(within(grid).getByRole('gridcell', { name })).toBeTruthy();
    expect(within(grid).getByText('재집계 필요')).toBeTruthy();
    expect(within(grid).getByText('미기록')).toBeTruthy();
    expect(within(grid).getByText('18:00')).toBeTruthy();
    const trigger = within(grid).getByRole('button', { name: 'E001 · 김직원 2026-10-26 퇴근 누락 상세' });
    prepareCheckoutDialog();
    trigger.focus();
    fireEvent.click(trigger);
    const dialog = await view.findByRole('dialog', { name: 'E001 · 김직원 2026-10-26 퇴근 누락 상세' });
    expect(dialog.textContent).toContain('최근 정정완료');
    expect(dialog.textContent).toContain('선택 가능 종료22:00');
    expect(dialog.textContent).not.toContain('예정 퇴근');
    expect(dialog.textContent).toContain('미확정');
    const requestLink = new URL(within(dialog).getByRole('link', { name: '정정 상세' }).getAttribute('href')!, location.origin);
    expect(requestLink.pathname).toBe('/requests/r-1');
    const calculationLink = new URL(within(dialog).getByRole('link', { name: '근태 집계·Excel' }).getAttribute('href')!, location.origin);
    expect(calculationLink.pathname).toBe('/admin/attendance');
    expect(calculationLink.searchParams.get('workDate')).toBe(date);
    const back = new URL(calculationLink.searchParams.get('returnTo')!, location.origin);
    expect(back.pathname).toBe('/company/attendance');
    expect(Object.fromEntries(back.searchParams)).toEqual({
      view: 'checkout', from: date, to: '2026-10-27', organizationId: 'o-1', q: '김 & 개발', status: 'CORRECTED', page: '1',
    });
    expect(requestLink.searchParams.get('returnTo')).toBe(calculationLink.searchParams.get('returnTo'));
    fireEvent.click(within(dialog).getAllByRole('button', { name: '닫기' })[0]);
    expect(view.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(trigger);
    const next = new URL(view.getByRole('link', { name: '다음' }).getAttribute('href')!, location.origin);
    expect(next.searchParams.get('page')).toBe('2');
    expect(next.searchParams.get('status')).toBe('CORRECTED');
    expect(next.searchParams.get('from')).toBe(date);
    expect(next.searchParams.get('to')).toBe('2026-10-27');

    const originalUrl = location.href;
    const fetchDetail = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(JSON.stringify({
      page: 'request/detail',
      csrf: { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' },
      data: {
        workspacePrincipal: { roles: ['ATTENDANCE_ADMIN'] },
        request: { id: 'r-1', kind: 'ATTENDANCE_CORRECTION', targetEmployeeName: '김직원', fromDate: date, toDate: date,
          status: 'APPROVED', effectStatus: 'EFFECTIVE', reason: '퇴근 기록 정정' },
        detail: { days: [], history: [], correction: null },
      },
    }), { headers: { 'Content-Type': 'application/vnd.worklog.page+json' } }));
    try {
      fireEvent.click(trigger);
      const checkout = view.getByRole('dialog', { name: 'E001 · 김직원 2026-10-26 퇴근 누락 상세' });
      const correction = within(checkout).getByRole('link', { name: '정정 상세' });
      correction.focus();
      fireEvent.click(correction);
      const requestDialog = await view.findByRole('dialog', { name: '신청 상세' });
      expect(view.getAllByRole('dialog')).toEqual([requestDialog]);
      fireEvent.click(within(requestDialog).getAllByRole('button', { name: '닫기' })[0]);
      expect(document.activeElement).toBe(trigger);
      await waitFor(() => expect(location.href).toBe(originalUrl));
    } finally {
      fetchDetail.mockRestore();
    }
  });

  it('같은 사원의 날짜별 누락은 사외 출근과 상세를 각 날짜에 맞게 표시한다', async () => {
    const base = { employeeId: 'e-1', employeeNo: 'E001', employeeName: '김직원', organizationName: '개발팀', workDate: '2026-10-26',
      scheduledEnd: '18:00', sourceIn: '2026-10-26T00:00:00Z', sourceOut: null, effectiveIn: '2026-10-26T00:00:00Z', effectiveOut: null,
      requestId: null, requestState: null, recordState: 'MISSING', resultState: 'WORK_CONFIRMATION_REQUIRED', actualWorkMillis: null,
      calculatedAt: null, resultReason: null };
    const view = await show('company/attendance', { canViewCheckout: true, checkoutOperations: {
      date: '2026-10-26', to: '2026-10-27', latestDate: '2026-10-27', organizationId: null, options: [], q: '', status: 'ALL', page: 0,
      hasPrevious: false, hasNext: false, error: null,
      rows: [{ ...base, outsideKind: 'FIELD' }, { ...base, workDate: '2026-10-27', outsideKind: null, organizationName: '기획팀' }],
    } });
    const grid = await view.findByRole('grid', { name: '퇴근 누락 현황' });
    const cell = (date: string, column: string) => grid.querySelector(`[row-id="e-1:${date}"] [col-id="${column}"]`)?.textContent;
    expect(within(grid).getByRole('columnheader', { name: '사외 근무' })).toBeTruthy();
    expect(cell('2026-10-26', 'outsideKind')).toBe('사외(외근)');
    expect(cell('2026-10-27', 'outsideKind')).toBe('—');
    expect(cell('2026-10-26', 'sourceIn')).toBe('09:00');
    expect(cell('2026-10-27', 'sourceIn')).toBe('09:00');
    prepareCheckoutDialog();
    fireEvent.click(within(grid).getByRole('button', { name: /2026-10-27 퇴근 누락 상세/ }));
    const dialog = await view.findByRole('dialog');
    expect(within(dialog).getByText('기획팀')).toBeTruthy();
    const link = within(dialog).getByRole('link', { name: '근태 집계·Excel' }) as HTMLAnchorElement;
    expect(new URL(link.href).searchParams.get('workDate')).toBe('2026-10-27');
  });

  it('퇴근 누락 복귀는 기존 단일일과 유효한 조회 기간만 허용한다', () => {
    const path = '/company/attendance?view=checkout&';
    for (const query of ['date=2026-11-30', 'from=2026-11-30&to=2026-12-01', 'from=2026-11-30&to=2026-11-30']) {
      expect(attendanceListReturn(path + query)).toBe(path + query);
    }
    for (const query of ['from=2026-11-30', 'to=2026-12-01', 'from=2026-12-01&to=2026-11-30',
      'date=2026-11-30&from=2026-11-30&to=2026-12-01', 'from=2026-11-31&to=2026-12-01']) {
      expect(attendanceListReturn(path + query)).toBeNull();
    }
  });

  it('선택한 사원의 월만 변경하면 해당 사원으로 조회한다', async () => {
    const second = { ...employee, id: 'e-2', employeeNo: 'E002', employeeName: '박직원' };
    const view = await show('company/attendance', { companyAttendance: {
      ...attendance, q: '', employeeId: second.id, selectedEmployee: second, employees: [employee, second],
    } });
    const form = view.container.querySelector('form[action="/company/attendance"]') as HTMLFormElement;
    const submitted: FormData[] = [];
    form.addEventListener('submit', event => {
      event.preventDefault();
      submitted.push(new FormData(form));
    });
    fireEvent.change(view.getByLabelText('기준 월 (서울)'), { target: { value: '2026-11' } });
    await Promise.resolve();
    expect(submitted.map(data => ['month', 'employeeId', 'organizationId', 'q'].map(key => data.get(key))))
      .toEqual([['2026-11', 'e-2', 'o-1', '']]);
  });

  it('조직을 변경하면 선택 사원을 비워 새 조직의 첫 사원으로 조회한다', async () => {
    const view = await show('company/attendance', { companyAttendance: {
      ...attendance, organizations: [organization, { id: 'o-2', code: 'HR', name: '인사팀' }],
    } });
    const form = view.container.querySelector('form[action="/company/attendance"]') as HTMLFormElement;
    expect(new FormData(form).get('employeeId')).toBe('e-1');
    fireEvent.change(view.getByLabelText('현재 조직 (서울 오늘)'), { target: { value: 'o-2' } });
    const submitted = new FormData(form);
    expect(submitted.get('employeeId')).toBe('');
    expect(submitted.get('organizationId')).toBe('o-2');
  });

  it('검색어를 변경하면 선택 사원을 비워 새 검색 결과의 첫 사원으로 조회한다', async () => {
    const view = await show('company/attendance', { companyAttendance: attendance });
    const form = view.container.querySelector('form[action="/company/attendance"]') as HTMLFormElement;
    expect(new FormData(form).get('employeeId')).toBe('e-1');
    fireEvent.change(view.getByLabelText('사번·이름 검색'), { target: { value: '박직원' } });
    const submitted = new FormData(form);
    expect(submitted.get('employeeId')).toBe('');
    expect(submitted.get('q')).toBe('박직원');
    expect((view.getByLabelText('사번·이름 검색') as HTMLInputElement).maxLength).toBe(100);
  });

  it('회사 일별 현황에서 재집계 전에도 승인 휴가와 취소 효력을 바로 표시한다', async () => {
    const stale = { ...attendance.days[0], actualWorkMillis: 0, status: 'REVIEW_REQUIRED', current: false };
    const view = await show('company/attendance', { companyAttendance: { ...attendance, days: [
      { ...stale, workDate: '2026-10-26', leaveDays: 0.5, paidLeaveMillis: 14400000 },
      { ...stale, workDate: '2026-10-27', leaveDays: 0, paidLeaveMillis: 0 },
      { ...stale, workDate: '2026-10-28', leaveDays: null, paidLeaveMillis: null },
    ] } });
    const grid = view.getByRole('grid', { name: '사원 일별 근무현황' });
    for (const label of ['No', '근무일', '근태', '근무스케줄', '일근무시간', '승인 휴가 (일)', '유급휴가 인정시간', '근태 처리 상태', '최신성']) {
      expect(within(grid).getByRole('columnheader', { name: label })).toBeTruthy();
    }
    const row = view.container.querySelector('main [row-id="2026-10-26"]')!;
    expect(row.querySelector('[col-id="status"]')?.textContent).toBe('검토 필요');
    expect(row.querySelector('[col-id="current"]')?.textContent).toBe('미산정·재집계 필요');
    expect(row.querySelector('[col-id="leaveDays"]')?.textContent).toBe('0.5');
    expect(view.container.querySelector('[row-id="2026-10-27"] [col-id="leaveDays"]')?.textContent).toBe('0');
    expect(view.container.querySelector('[row-id="2026-10-28"] [col-id="leaveDays"]')?.textContent).toBe('미확정');
    expect(row.querySelector('[col-id="paidLeaveMillis"]')?.textContent).toBe('4:00');
    expect(view.container.querySelector('[row-id="2026-10-27"] [col-id="paidLeaveMillis"]')?.textContent).toBe('0:00');
    expect(view.container.querySelector('[row-id="2026-10-28"] [col-id="paidLeaveMillis"]')?.textContent).toBe('미확정');
    expect(row.querySelector('[col-id="scheduledMillis"]')?.textContent).toBe('-');
    expect(row.querySelector('[col-id="actualWorkMillis"]')?.textContent).toBe('-');
  });

  it('회사 근무현황은 표시 문자열이 아닌 실제 근로시간 값으로 정렬한다', async () => {
    const view = await show('company/attendance', { companyAttendance: {
      ...attendance,
      days: [
        { ...attendance.days[0], workDate: '2026-10-27', actualWorkMillis: 36000000 },
        { ...attendance.days[0], workDate: '2026-10-26', actualWorkMillis: 28800000 },
      ],
    } });
    const grid = view.getByRole('grid', { name: '사원 일별 근무현황' });
    fireEvent.click(within(grid).getByRole('columnheader', { name: '일근무시간' }).querySelector('.ag-header-cell-label')!);
    await waitFor(() => expect(grid.querySelector('[row-id]')?.getAttribute('row-id')).toBe('2026-10-26'));
    const first = grid.querySelector('[row-id="2026-10-26"]');
    const second = grid.querySelector('[row-id="2026-10-27"]');
    expect(first?.querySelector('[col-id="scheduledMillis"]')?.textContent).toBe('8:00');
    expect(first?.querySelector('[col-id="actualWorkMillis"]')?.textContent).toBe('8:00');
    expect(second?.querySelector('[col-id="actualWorkMillis"]')?.textContent).toBe('10:00');
  });

  it('선택할 사원과 일별 결과가 없을 때 조회 범위를 분명히 표시한다', async () => {
    const view = await show('company/attendance', { companyAttendance: { ...attendance, employees: [], selectedEmployee: null, employeeId: null, days: [], hasNext: false, page: 0 } });
    expect(view.getByText('조회할 사원이 없습니다.')).toBeTruthy();
    expect(view.getByText('사원을 선택하면 해당 월의 일별 현황을 볼 수 있습니다.')).toBeTruthy();
  });

  it('회사 신청은 연도·현재 조직·상태를 유지하고 조회연도 수량만 안전하게 표시한다', async () => {
    const view = await show('company/requests', { companyRequests: { ...requests, requests: requests.requests.map((request) => ({ ...request, reason: '민감 사유', email: 'private@example.test', clientIp: '192.0.2.1' })) } });
    expect((view.getByLabelText('조회연도 (서울)') as HTMLInputElement).value).toBe('2026');
    expect((view.getByLabelText('신청 상태') as HTMLSelectElement).value).toBe('APPROVED');
    const next = new URL(view.getByRole('link', { name: '다음' }).getAttribute('href')!, location.origin);
    for (const [name, value] of Object.entries({ year: '2026', organizationId: 'o-1', status: 'APPROVED', page: '2' }))
      expect(next.searchParams.get(name)).toBe(value);
    const main = view.container.querySelector('main')!;
    for (const text of ['E001', '김직원', '개발팀', '종일 연차', '완료', '신청일수', '2026-10-26 00:00:00']) expect(main.textContent).toContain(text);
    for (const text of ['사번', '이름', '시작일', '종료일', '상태']) expect(view.getByText(text, { selector: '.ag-header-cell-text' })).toBeTruthy();
    for (const text of ['효력', '유효', '사번·이름']) expect(main.textContent).not.toContain(text);
    for (const text of ['민감 사유', 'private@example.test', '192.0.2.1']) expect(main.textContent).not.toContain(text);
    expect(main.querySelector('a[href^="/requests/"],form[method="post"]')).toBeNull();
    expect(view.getByRole('grid', { name: '회사 신청 목록' })).toBeTruthy();
    expect(main.querySelector('[row-id="r-1"]')?.textContent).toContain('종일 연차');
  });

  it('회사 신청에서 취소와 대체를 상태 한 칸으로 구별한다', async () => {
    const rows = ['CANCELED', 'SUPERSEDED'].map(effectStatus => ({ ...requests.requests[0], id: effectStatus, effectStatus }));
    const view = await show('company/requests', { companyRequests: { ...requests, requests: rows } });
    const sheet = view.getByRole('grid', { name: '회사 신청 목록' });
    expect(sheet.querySelector('[row-id="CANCELED"] [col-id="status"]')?.textContent).toBe('취소 완료');
    expect(sheet.querySelector('[row-id="SUPERSEDED"] [col-id="status"]')?.textContent).toBe('후속 정정으로 대체');
    expect(sheet.textContent).not.toContain('효력');
  });

  it('회사 신청 목록의 빈 상태를 표시한다', async () => {
    const view = await show('company/requests', { companyRequests: { ...requests, requests: [], page: 0, hasNext: false } });
    expect(view.getByText('조회된 신청이 없습니다.')).toBeTruthy();
  });
});

it('월말 확인 대상은 하루의 여러 사유를 한 행에 모으고 상세 복귀와 다음 페이지에 조건을 보존한다', async () => {
  const model = { month: '2026-10', latestMonth: '2026-11', organizationId: organization.id,
    options: [organization], q: '김 & 개발', reason: 'UNCONFIRMED', page: 1, hasNext: true, hasPrevious: true,
    rows: [{ ...employee, employeeId: employee.id, workDate: '2026-10-26', resultId: 'result-id',
      pendingRequestId: 'correction-id', reasons: ['UNCONFIRMED','PENDING_CORRECTION'] }], error: null };
  const view = await show('company/attendance', { monthEndReview: model, canViewCheckout: true });
  const main = within(view.container.querySelector('main')!);
  expect(main.getByRole('link', {name:'월말 확인 대상'}).getAttribute('aria-current')).toBe('page');
  expect((main.getByLabelText('조회 월') as HTMLInputElement).value).toBe('2026-10');
  const sheet = within(main.getByRole('table', { name: '월말 확인 사원과 근무일' }));
  expect(sheet.getAllByRole('columnheader').map(header => header.textContent)).toEqual([
    'No', '근무일', '사번', '이름', '당시 소속', '확인 사유', '보완 상태', '보완 사유', '근태 집계', '계산 근거', '정정 상세',
  ]);
  const row = sheet.getByRole('row', {name: /2026-10-26.*E001/});
  for (const name of ['51', 'E001', '김직원']) expect(within(row).getByRole('cell', { name })).toBeTruthy();
  expect(within(row).getByRole('cell', {name:'개발팀'})).toBeTruthy();
  expect(within(row).getByText('근무 확인 필요')).toBeTruthy();
  expect(within(row).getByText('정정 결재 대기')).toBeTruthy();
  for (const [label, path] of [['정정 상세','/requests/correction-id'], ['계산 근거','/worktime/results/result-id'], ['근태 집계','/admin/attendance']]) {
    const href = new URL(within(row).getByRole('link', {name:label}).getAttribute('href')!, 'https://example.test');
    expect(href.pathname).toBe(path);
    const back = new URL(href.searchParams.get('returnTo')!, href.origin);
    expect(Object.fromEntries(back.searchParams)).toEqual({view:'month-end', month:model.month, organizationId:organization.id,
      q:model.q, reason:model.reason, page:'1'});
  }
  expect(within(row).getByRole('link', {name:'근태 집계'}).textContent).toBe('📊');
  expect(within(row).getByRole('link', {name:'계산 근거'}).textContent).toBe('📄');
  expect(main.getByRole('link', {name:'다음'}).getAttribute('href')).toContain('page=2');
  view.unmount();
  const empty = await show('company/attendance', { monthEndReview: {...model, rows:[], page:0, hasNext:false, hasPrevious:false} });
  expect(empty.getByText('선택한 조건에 해당하는 월말 확인 대상이 없습니다.')).toBeTruthy();
});

it('상세 복귀 링크는 허용된 월말 조회 조건만 사용한다', () => {
  const back = '/company/attendance?view=month-end&month=2026-10&q=%EA%B9%80+%26+%EC%9D%B4&reason=STALE&page=1';
  const view = render(<AttendanceListBackLink href={back} />);
  expect(view.getByRole('link', { name: '월말 확인 목록으로' }).getAttribute('href')).toBe(back);
  for (const invalid of ['//example.test', back + '&page=2', back + '&extra=true', back + '#outside',
    back.replace('2026-10','2026-13'), back.replace('STALE','UNKNOWN')]) {
    expect(attendanceListReturn(invalid)).toBeNull();
  }
});
