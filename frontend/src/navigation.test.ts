import { describe, expect, it } from 'vitest';
import { getNavigation, getNavigationContext, getWorkspaceRoles } from './navigation';

const allRoles = ['EMPLOYEE', 'APPROVER', 'ATTENDANCE_ADMIN', 'COMPANY_REPRESENTATIVE', 'PAYROLL_REVIEWER'];
const links = (roles: string[]) => getNavigation(roles).flatMap(group => group.children.flatMap(section => section.children));

describe('업무 메뉴 계약', () => {
  it('역할 선택은 실제 보유한 역할만 인정하며 다른 권한을 추가하지 않는다', () => {
    expect(getNavigation(allRoles, 'APPROVER').map(group => group.label)).toEqual(['내 업무', '결재']);
    expect(getNavigation(['EMPLOYEE'], 'ATTENDANCE_ADMIN').map(group => group.label)).toEqual(['내 업무']);
    expect(getNavigation([], 'ATTENDANCE_ADMIN')).toEqual([]);
  });
  it('업무별 메뉴와 승인된 실제 경로를 3단계로 제공한다', () => {
    expect(getNavigation(allRoles).map(group => group.label)).toEqual(['내 업무', '결재', '인사관리', '조직관리', '근태 운영', '휴가관리', '급여', '시스템 설정']);
    expect(links(allRoles).map(item => item.href)).toEqual([
      '/me/profile', '/me/attendance', '/me/schedule', '/me/worktime', '/me/attendance/follow-ups', '/me/requests/apply', '/me/requests', '/me/notifications',
      '/approvals', '/approvals/completed',
      '/admin/employees', '/admin/employees/bulk-edit', '/admin/employees/personnel-history', '/admin/employees/appointment-types', '/admin/employees/hiring', '/admin/employees/appointments',
      '/admin/legal-entity', '/admin/organization-chart', '/admin/organizations', '/admin/jobs', '/company/organizations',
      '/company/attendance', '/admin/attendance/daily', '/admin/requests?scope=CORRECTION', '/company/requests?scope=CORRECTION', '/admin/overtime', '/admin/requests?scope=OUTSIDE_WORK', '/admin/attendance',
      '/admin/schedules', '/admin/holidays', '/admin/attendance-types', '/admin/work-policies',
      '/admin/requests?scope=LEAVE', '/company/requests?scope=LEAVE', '/admin/leave-balances',
      '/admin/payroll/handoffs', '/payroll/handoffs',
      '/admin/access', '/admin/accounts', '/admin/common-codes', '/admin/request-forms', '/admin/approval-routes', '/admin/approval-route-assignments', '/admin/approval-units', '/admin/networks', '/admin/audit',
    ]);
    expect(new Set(links(allRoles).map(item => item.id)).size).toBe(links(allRoles).length);
    expect(getNavigationContext('org/request-forms', '/admin/request-forms')?.breadcrumbs.at(-1)?.label).toBe('신청서코드 관리');
    expect(getNavigationContext('org/personnel-home', '/admin/employees')?.href).toBe('/admin/employees');
    expect(getNavigationContext('org/employees', '/admin/employees/bulk-edit')?.href).toBe('/admin/employees/bulk-edit');
    expect(getNavigationContext('admin-personnel-history', '/admin/employees/personnel-history?q=26001')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['인사관리', '사원', '인사정보 변경 이력']);
    expect(getNavigationContext('org/hiring', '/admin/employees/hiring')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['인사관리', '채용/발령', '채용자 등록']);
    expect(getNavigationContext('org/appointments', '/admin/employees/appointments')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['인사관리', '채용/발령', '발령처리']);
    expect(getNavigationContext('org/employee-appointment', '/admin/employees/appointments/new')?.itemId)
      .toBe('employee-appointments');
    expect(getNavigationContext('org/appointment-types', '/admin/employees/appointment-types')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['인사관리', '채용/발령', '발령구분 항목관리']);
    expect(getNavigationContext('org/onboarding', '/admin/employees/onboarding/planned-one')?.href)
      .toBe('/admin/employees/appointments');
    expect(links(allRoles).some(item => item.href === '/me/today')).toBe(false);
  });

  it('담당자에게 월 집계와 일근무관리의 별도 메뉴를 제공한다', () => {
    const adminLinks = links(['ATTENDANCE_ADMIN']);
    expect(adminLinks.find(item => item.href === '/admin/attendance')?.label).toBe('월 근태·근무 집계');
    expect(adminLinks.find(item => item.href === '/admin/attendance/daily')?.label).toBe('일근무관리');
    expect(getNavigationContext('worktime/monthly-aggregation', '/admin/attendance')?.href).toBe('/admin/attendance');
    expect(getNavigationContext('worktime/daily-management', '/admin/attendance/daily')?.href).toBe('/admin/attendance/daily');
    expect(links(['COMPANY_REPRESENTATIVE']).some(item => item.href.startsWith('/admin/attendance'))).toBe(false);
  });

  it('조직관리는 담당자에게 법인·조직·직무를, 대표에게 조직도만 보여 주고 조직장 화면은 조직관리에 속한다', () => {
    const organizationMenu = (roles: string[]) => getNavigation(roles).find(group => group.id === 'organizations')
      ?.children.flatMap(section => section.children.map(item => item.label));
    expect(organizationMenu(['ATTENDANCE_ADMIN'])).toEqual(['법인관리', '조직도관리', '조직관리', '직무관리']);
    expect(organizationMenu(['COMPANY_REPRESENTATIVE'])).toEqual(['조직도']);
    expect(getNavigationContext('org/organization-heads', '/admin/organization-heads')?.href).toBe('/admin/organizations');
    expect(getNavigationContext('company/organizations', '/admin/organization-heads?chart=true')?.href).toBe('/admin/organizations');
    expect(getNavigationContext('company/organizations', '/company/organizations')?.href).toBe('/company/organizations');
    expect(getNavigationContext('org/approval-units', '/admin/approval-units')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['시스템 설정', '결재 설정', '결재 단위']);
    expect(getNavigationContext('org/jobs', '/admin/jobs')?.href).toBe('/admin/jobs');
    expect(getNavigationContext('org/legal-entity', '/admin/legal-entity')?.href).toBe('/admin/legal-entity');
  });

  it('일반 사원은 본인 업무만 보고 허용 자식이 없는 부모는 제거한다', () => {
    expect(getNavigation(['EMPLOYEE']).map(group => group.label)).toEqual(['내 업무']);
    expect(links(['EMPLOYEE'])).toHaveLength(8);
    expect(getNavigation([])).toEqual([]);
  });

  it('인사정보 변경 이력 메뉴는 관리자에게만 표시하며 공개 공유 데모에서는 숨긴다', () => {
    const href = '/admin/employees/personnel-history';
    expect(links(['ATTENDANCE_ADMIN']).some(item => item.href === href)).toBe(true);
    expect(links(['EMPLOYEE', 'APPROVER', 'COMPANY_REPRESENTATIVE']).some(item => item.href === href)).toBe(false);
    expect(getNavigation(allRoles, undefined, true).flatMap(group => group.children.flatMap(section => section.children))
      .some(item => item.href === href)).toBe(false);
    expect(getNavigationContext('admin-personnel-history', href, { workspacePublicDemo: true })).toBeUndefined();
  });

  it('대표와 결재 담당의 독립 역할을 기존 서버 권한대로 유지한다', () => {
    expect(links(['COMPANY_REPRESENTATIVE']).map(item => item.href)).toEqual(['/company/organizations', '/company/attendance', '/company/requests?scope=CORRECTION', '/company/requests?scope=LEAVE']);
    expect(links(['APPROVER']).map(item => item.href)).toEqual(['/approvals', '/approvals/completed']);
  });

  it('근태 담당과 급여 담당이 각각의 인계 경로를 보고 공개 데모에서는 둘 다 숨긴다', () => {
    expect(links(['PAYROLL_REVIEWER']).map(item => item.href)).toEqual(['/payroll/handoffs']);
    expect(links(['ATTENDANCE_ADMIN']).map(item => item.href).filter(href => href.includes('/payroll/'))).toEqual(['/admin/payroll/handoffs']);
    expect(getWorkspaceRoles(['PAYROLL_REVIEWER'])).toEqual([{ value: 'PAYROLL_REVIEWER', label: '급여 담당' }]);
    expect(getNavigation(allRoles, undefined, true).some(group => group.id === 'payroll')).toBe(false);
    expect(getNavigationContext('payroll/admin-handoffs', '/admin/payroll/handoffs', { workspacePublicDemo: true })).toBeUndefined();
    expect(getNavigationContext('payroll/admin-handoffs', '/admin/payroll/handoffs')?.href).toBe('/admin/payroll/handoffs');
    expect(getNavigationContext('payroll/handoff-detail', '/payroll/handoffs/h-1')?.breadcrumbs.at(-2))
      .toEqual({ label: '급여 인계함', href: '/payroll/handoffs' });
  });

  it.each([
    ['org/personnel', '/admin/employees/e-1/personnel', {}, '/admin/employees', '사원 인사정보'],
    ['org/access', '/admin/employees/e-1/access', {}, '/admin/access', '계정·권한'],
    ['org/organization', '/admin/organizations/o-1', {}, '/admin/organizations', '조직 상세'],
    ['schedule/detail', '/admin/schedules/s-1', {}, '/admin/schedules', '근무 템플릿'],
    ['schedule/assignment', '/admin/employees/e-1/schedule', {}, '/admin/schedules', '근무 배정'],
    ['request/ledger', '/admin/leave-balances/buckets/b-1', {}, '/admin/leave-balances', '연차 원장'],
    ['request/annual-cycle', '/admin/leave-balances/annual-cycle', {}, '/admin/leave-balances', '연차 부여·이월·소멸'],
    ['request/employment-leave', '/admin/leave-balances/employment', {}, '/admin/leave-balances', '입사·퇴사 연차 정산'],
    ['request/personal-ledger', '/me/leave-ledger', {}, '/me/requests', '내 연차 내역'],
    ['request/attributions', '/admin/leave-balances/attributions', {}, '/admin/leave-balances', '기초 묶음 귀속연도'],
    ['worktime/audit-detail', '/admin/audit/a-1', {}, '/admin/audit', '감사 상세'],
    ['worktime/result', '/worktime/results/r-1', { admin: true }, '/admin/attendance', '계산 근거'],
  ])('상세 %s의 조상과 상세 제목을 찾는다', (page, pathname, data, href, detailTitle) => {
    const context = getNavigationContext(page, pathname, data);
    expect(context?.href).toBe(href);
    expect(context?.breadcrumbs).toHaveLength(4);
    expect(context?.breadcrumbs.at(-1)?.label).toBe(detailTitle);
  });

  it('공유 신청 상세는 허용된 진입 문맥을 유지하고 새로고침 때 열람 관계로 결정한다', () => {
    expect(getNavigationContext('request/detail', '/requests/r-1', { navigationFrom: '/approvals/completed', canWithdraw: true })?.href).toBe('/approvals/completed');
    expect(getNavigationContext('request/detail', '/requests/r-1', { canWithdraw: true })?.href).toBe('/me/requests');
    expect(getNavigationContext('request/detail', '/requests/r-1', { ownRequest: true, request: { status: 'REJECTED' } })?.href).toBe('/me/requests');
    expect(getNavigationContext('request/detail', '/requests/r-1', { employeeHeader: { employeeId: 'e-1' }, request: { targetEmployeeId: 'e-1' }, admin: true })?.href).toBe('/me/requests');
    expect(getNavigationContext('request/detail', '/requests/r-1', { canDecide: true })?.href).toBe('/approvals');
    expect(getNavigationContext('request/detail', '/requests/r-1', { admin: true })?.href).toBe('/admin/requests?scope=LEAVE');
    expect(getNavigationContext('request/detail', '/requests/r-1', { navigationFrom: 'https://evil.test/', admin: true })?.href).toBe('/admin/requests?scope=LEAVE');
  });

  it('더 이상 허용되지 않는 진입 메뉴는 사용하지 않는다', () => {
    expect(getNavigationContext('request/detail', '/requests/r-1', {
      navigationFrom: '/admin/requests', ownRequest: true, workspacePrincipal: { roles: ['EMPLOYEE'] },
    })?.href).toBe('/me/requests');
  });

  it('같은 page ID도 본인/관리자와 대기/완료 목록을 구분한다', () => {
    expect(getNavigationContext('worktime/month', '/me/worktime', { admin: false })?.href).toBe('/me/worktime');
    expect(getNavigationContext('worktime/month', '/admin/attendance', { admin: true })?.href).toBe('/admin/attendance');
    expect(getNavigationContext('request/list', '/approvals/completed', { completed: true })?.href).toBe('/approvals/completed');
    expect(getNavigationContext('request/list', '/admin/requests')?.href).toBe('/admin/requests');
    expect(getNavigationContext('error', '/unknown')).toBeUndefined();
  });
});

const hrefs = (roles: string[]) => getNavigation(roles)
  .flatMap(group => group.children.flatMap(section => section.children.map(item => item.href)));

describe('업무별 메뉴', () => {
  it('기본 업무 권한은 공통으로 표시하고 EMPLOYEE 선택값을 유지한다', () => {
    expect(getWorkspaceRoles(['EMPLOYEE'])).toEqual([{ value: 'EMPLOYEE', label: '공통' }]);
  });

  it('직원은 모든 신청을 한 메뉴에서 찾고 기존 작성 주소도 같은 메뉴로 연결한다', () => {
    expect(hrefs(['EMPLOYEE'])).toEqual(expect.arrayContaining([
      '/me/attendance', '/me/requests/apply', '/me/requests', '/me/notifications',
    ]));
    expect(getNavigationContext('clock/period', '/me/attendance?view=period')?.itemId).toBe('attendance');
    expect(getNavigationContext('request/mine', '/me/requests/new?kind=LEAVE_DAY')?.itemId).toBe('apply');
    expect(getNavigationContext('request/correction', '/me/requests/correction')?.itemId).toBe('apply');
    expect(getNavigationContext('overtime/employee', '/me/overtime')?.itemId).toBe('apply');
    expect(getNavigationContext('request/mine', '/me/requests/apply?year=2026&kind=OVERTIME')?.itemId).toBe('apply');
  });

  it('직원과 담당자를 겸하는 경우에도 내 업무의 근태 보완 요청으로 직접 들어갈 수 있다', () => {
    const path = '/me/attendance/follow-ups';
    for (const selectedRole of ['EMPLOYEE', 'ATTENDANCE_ADMIN']) {
      const section = getNavigation(allRoles, selectedRole).find(group => group.id === 'mine')?.children
        .find(child => child.id === 'my-attendance');
      expect(section!.children.find(leaf => leaf.href === path)).toMatchObject({href:path, label:'내 근태 보완 요청'});
    }
    expect(getNavigationContext('attendance/follow-ups', path + '?page=1')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['내 업무','근태관리','내 근태 보완 요청']);
    expect(getNavigationContext('request/detail', '/requests/pending', {navigationFrom:path,ownRequest:true,
      workspacePrincipal:{roles:['EMPLOYEE']},request:{kind:'ATTENDANCE_CORRECTION'}})?.href).toBe(path);
  });

  it('담당자의 휴가·정정 처리와 대표의 읽기 현황을 분리한다', () => {
    const admin = hrefs(['ATTENDANCE_ADMIN']);
    expect(admin).toEqual(expect.arrayContaining([
      '/admin/employees/bulk-edit', '/admin/requests?scope=LEAVE', '/admin/requests?scope=CORRECTION', '/admin/access',
    ]));
    const representative = hrefs(['COMPANY_REPRESENTATIVE']);
    expect(representative).toEqual(expect.arrayContaining([
      '/company/attendance', '/company/requests?scope=LEAVE', '/company/requests?scope=CORRECTION',
    ]));
    expect(representative.some(link => link.startsWith('/admin/'))).toBe(false);
    expect(hrefs(['APPROVER'])).toEqual(['/approvals', '/approvals/completed']);
  });

  it('관리 목록과 상세의 업무 범위를 유지한다', () => {
    const leave = '/admin/requests?scope=LEAVE';
    const correction = '/admin/requests?scope=CORRECTION';
    expect(getNavigationContext('request/list', leave)?.href).toBe(leave);
    expect(getNavigationContext('request/list', correction)?.href).toBe(correction);
    expect(getNavigationContext('request/detail', '/requests/example', {
      navigationFrom: leave, workspacePrincipal: { roles: ['ATTENDANCE_ADMIN'] }, admin: true,
      request: { kind: 'CANCEL_LEAVE' },
    })?.href).toBe(leave);
    expect(getNavigationContext('request/detail', '/requests/example', {
      navigationFrom: leave, workspacePrincipal: { roles: ['EMPLOYEE', 'APPROVER'] }, canDecide: true,
    })?.href).toBe('/approvals');
  });
  it('사외 근무 신청과 상세는 신청 화면과 신청현황 범위로 돌아간다', () => {
    expect(getNavigationContext('outside-work/employee', '/me/outside-work')?.breadcrumbs.map(crumb => crumb.label))
      .toEqual(['내 업무', '신청·이력', '근태/근무 신청']);
    expect(getNavigationContext('request/detail', '/requests/a', { request: { kind: 'OUTSIDE_WORK' }, ownRequest: true })?.href)
      .toBe('/me/requests');
    expect(getNavigationContext('request/detail', '/requests/a', { request: { kind: 'CANCEL_OUTSIDE_WORK' }, admin: true })?.href)
      .toBe('/admin/requests?scope=OUTSIDE_WORK');
    expect(getNavigationContext('request/list', '/admin/requests?scope=OUTSIDE_WORK', { requestScope: 'OUTSIDE_WORK' })?.breadcrumbs.at(-1)?.label)
      .toBe('사외 근무 현황');
  });
});
