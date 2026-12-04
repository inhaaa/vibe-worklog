export interface NavigationItem {
  id: string;
  label: string;
  href: string;
  roles: readonly string[];
  pages: readonly string[];
  hiddenInPublicDemo?: boolean;
}
export interface NavigationSection { id: string; label: string; children: NavigationItem[] }
export interface NavigationGroup { id: string; label: string; children: NavigationSection[] }
export interface NavigationContext {
  groupId: string;
  sectionId: string;
  itemId: string;
  href: string;
  breadcrumbs: { label: string; href?: string }[];
  detailTitle?: string;
}
const employee = ['EMPLOYEE'];
const admin = ['ATTENDANCE_ADMIN'];
const company = ['ATTENDANCE_ADMIN', 'COMPANY_REPRESENTATIVE'];
export const requestApplicationTitle = '근태/근무 신청';
export const attendanceCalendarTitle = '근태캘린더';
export const personnelHistoryTitle = '인사정보 변경 이력';
export const personnelHistoryPath = '/admin/employees/personnel-history';
const item = (id: string, label: string, href: string, roles: string[], ...pages: string[]): NavigationItem => ({ id, label, href, roles, pages });
const navigation: NavigationGroup[] = [
  { id: 'mine', label: '내 업무', children: [
    { id: 'my-personnel', label: '인사정보', children: [item('profile', '내 정보', '/me/profile', employee, 'workspace/profile')] },
    { id: 'my-attendance', label: '근태관리', children: [
      item('attendance', '출퇴근 기록', '/me/attendance', employee, 'clock/history', 'clock/day', 'clock/period', 'today'),
      item('schedule', attendanceCalendarTitle, '/me/schedule', employee, 'workspace/schedule'),
      item('worktime', '근로시간', '/me/worktime', employee, 'worktime/month'),
      item('attendance-follow-ups', '내 근태 보완 요청', '/me/attendance/follow-ups', employee, 'attendance/follow-ups'),
    ] },
    { id: 'my-requests', label: '신청·이력', children: [
      item('apply', requestApplicationTitle, '/me/requests/apply', employee, 'request/correction', 'overtime/employee', 'outside-work/employee'),
      item('requests', '내 신청 이력', '/me/requests', employee, 'request/mine', 'request/personal-ledger'),
      item('notifications', '알림', '/me/notifications', employee, 'notification/list'),
    ] },
  ] },
  { id: 'approvals', label: '결재', children: [
    { id: 'approval-inbox', label: '결재함', children: [
      item('pending-approvals', '결재 대기', '/approvals', ['APPROVER'], 'request/list'),
      item('completed-approvals', '내가 처리한 결재', '/approvals/completed', ['APPROVER'], 'request/list'),
    ] },
  ] },
  { id: 'people', label: '인사관리', children: [
    { id: 'personnel', label: '사원', children: [
      item('employees', '인사기본', '/admin/employees', admin, 'org/personnel-home', 'org/employee', 'org/personnel'),
      item('employee-bulk-edit', '인사정보 일괄관리', '/admin/employees/bulk-edit', admin, 'org/employees'),
      { ...item('employee-personnel-history', personnelHistoryTitle, personnelHistoryPath, admin, 'admin-personnel-history'), hiddenInPublicDemo: true },
    ] },
    { id: 'hiring-and-appointments', label: '채용/발령', children: [
      item('employee-appointment-types', '발령구분 항목관리', '/admin/employees/appointment-types', admin, 'org/appointment-types'),
      item('employee-hiring', '채용자 등록', '/admin/employees/hiring', admin, 'org/hiring'),
      item('employee-appointments', '발령처리', '/admin/employees/appointments', admin, 'org/appointments', 'org/employee-appointment', 'org/onboarding'),
    ] },
  ] },
  { id: 'organizations', label: '조직관리', children: [
    { id: 'organization', label: '조직', children: [
      item('legal-entity', '법인관리', '/admin/legal-entity', admin, 'org/legal-entity'),
      item('organization-structure', '조직도관리', '/admin/organization-chart', admin, 'org/organization-chart'),
      item('organizations', '조직관리', '/admin/organizations', admin, 'org/organizations', 'org/organization', 'org/organization-heads'),
      item('jobs', '직무관리', '/admin/jobs', admin, 'org/jobs'),
      item('organization-chart', '조직도', '/company/organizations', ['COMPANY_REPRESENTATIVE'], 'company/organizations'),
    ] },
  ] },
  { id: 'operations', label: '근태 운영', children: [
    { id: 'company-status', label: '회사 현황', children: [
      item('company-attendance', '회사 근무현황', '/company/attendance', company, 'company/attendance'),
      item('daily-work-management', '일근무관리', '/admin/attendance/daily', admin, 'worktime/daily-management'),
      item('admin-correction', '출퇴근 정정 현황', '/admin/requests?scope=CORRECTION', admin),
      item('company-correction', '회사 정정 현황', '/company/requests?scope=CORRECTION', ['COMPANY_REPRESENTATIVE']),
      item('overtime-status', '연장근무 신청현황', '/admin/overtime', admin, 'overtime/admin'),
      item('admin-outside-work', '사외 근무 현황', '/admin/requests?scope=OUTSIDE_WORK', admin),
      item('attendance-report', '월 근태·근무 집계', '/admin/attendance', admin, 'worktime/monthly-aggregation', 'worktime/month'),
    ] },
    { id: 'work-operations', label: '근무 기준', children: [
      item('schedules', '근무 설정', '/admin/schedules', admin, 'schedule/list', 'schedule/form', 'schedule/detail', 'schedule/assignment'),
      item('holidays', '휴일 관리', '/admin/holidays', admin, 'clock/holidays'),
      item('attendance-types', '근태코드 관리', '/admin/attendance-types', admin, 'org/attendance-types'),
      item('work-policies', '계산 정책', '/admin/work-policies', admin, 'worktime/policies'),
    ] },
  ] },
  { id: 'leave', label: '휴가관리', children: [
    { id: 'leave-operations', label: '신청·연차', children: [
      item('admin-leave', '휴가 신청 현황', '/admin/requests?scope=LEAVE', admin),
      item('company-leave', '회사 휴가 신청 현황', '/company/requests?scope=LEAVE', ['COMPANY_REPRESENTATIVE']),
      item('leave-balances', '연차 관리', '/admin/leave-balances', admin, 'request/balances', 'request/ledger', 'request/attributions', 'request/annual-cycle', 'request/employment-leave'),
    ] },
  ] },
  { id: 'payroll', label: '급여', children: [
    { id: 'payroll-handoff', label: '급여 인계', children: [
      item('admin-payroll-handoffs', '급여 인계 관리', '/admin/payroll/handoffs', admin, 'payroll/admin-handoffs'),
      item('payroll-handoffs', '급여 인계함', '/payroll/handoffs', ['PAYROLL_REVIEWER'], 'payroll/handoffs', 'payroll/handoff-detail'),
    ] },
  ] },
  { id: 'settings', label: '시스템 설정', children: [
    { id: 'access', label: '계정·공통코드', children: [
      item('account-access', '권한 관리', '/admin/access', admin, 'org/access-list', 'org/access'),
      item('accounts', '사용자 관리', '/admin/accounts', admin, 'org/accounts'),
      item('common-codes', '공통코드 관리', '/admin/common-codes', admin, 'org/common-codes'),
    ] },
    { id: 'approval-settings', label: '결재 설정', children: [
      item('request-forms', '신청서코드 관리', '/admin/request-forms', admin, 'org/request-forms'),
      item('approval-routes', '결재선 관리', '/admin/approval-routes', admin, 'org/approval-routes'),
      item('approval-assignments', '결재선 배정', '/admin/approval-route-assignments', admin, 'org/approval-route-assignments'),
      item('approval-units', '결재 단위', '/admin/approval-units', admin, 'org/approval-units'),
    ] },
    { id: 'security', label: '보안·이력', children: [
      item('networks', '허용 네트워크', '/admin/networks', admin, 'clock/networks'),
      item('audit', '변경 이력', '/admin/audit', admin, 'worktime/audit', 'worktime/audit-detail'),
    ] },
  ] },
];

const workspaceRoles = [
  { value: 'EMPLOYEE', label: '직원' }, { value: 'ATTENDANCE_ADMIN', label: '담당자' },
  { value: 'APPROVER', label: '승인자' }, { value: 'COMPANY_REPRESENTATIVE', label: '대표' },
  { value: 'PAYROLL_REVIEWER', label: '급여 담당' },
];
export const getWorkspaceRoles = (roles: readonly string[]) => workspaceRoles.filter(role => roles.includes(role.value));
export const selectWorkspaceRole = (roles: readonly string[], selected?: string) =>
  getWorkspaceRoles(roles).find(role => role.value === selected)?.value ?? getWorkspaceRoles(roles)[0]?.value;
export const getWorkspaceMenuRoles = (roles: readonly string[], selected?: string) =>
  roles.filter(role => role === 'EMPLOYEE' || role === selectWorkspaceRole(roles, selected));

const navigationGroups = (publicDemo: boolean) => publicDemo ? navigation.filter(group => group.id !== 'payroll') : navigation;

export function getNavigation(roles: readonly string[], selectedRole?: string, publicDemo = false): NavigationGroup[] {
  const visibleRoles = selectedRole === undefined ? roles : getWorkspaceMenuRoles(roles, selectedRole);
  return navigationGroups(publicDemo).map(group => ({ ...group, children: group.children
    .map(section => ({ ...section, children: section.children.filter(child =>
      (!publicDemo || !child.hiddenInPublicDemo) && child.roles.some(role => visibleRoles.includes(role))) }))
    .filter(section => section.children.length > 0) }))
    .filter(group => group.children.length > 0);
}

const detailTitles: Record<string, string> = {
  'org/onboarding': '입사·발령 이력',
  'org/employee': '사원 상세', 'org/personnel': '사원 인사정보', 'org/organization': '조직 상세',
  'org/access': '계정·권한', 'schedule/form': '근무 템플릿 등록', 'schedule/detail': '근무 템플릿',
  'schedule/assignment': '근무 배정', 'request/detail': '신청 상세', 'request/correction': '기록 정정 신청',
  'request/ledger': '연차 원장', 'request/attributions': '기초 묶음 귀속연도',
  'request/annual-cycle': '연차 부여·이월·소멸', 'request/personal-ledger': '내 연차 내역',
  'request/employment-leave': '입사·퇴사 연차 정산',
  'worktime/result': '계산 근거', 'worktime/audit-detail': '감사 상세',
  'payroll/handoff-detail': '급여 인계 상세',
};
const legacyRequests = {
  '/admin/requests': { label: '고객사 신청 현황', roles: admin },
  '/company/requests': { label: '회사 신청 현황', roles: company },
};
function requestHref(path: string, scope: unknown): string {
  return scope === 'LEAVE' || scope === 'CORRECTION' || scope === 'OUTSIDE_WORK' ? `${path}?scope=${scope}` : path;
}

export function getNavigationContext(page: string, location: string, data: Record<string, unknown> = {}): NavigationContext | undefined {
  const { pathname, searchParams } = new URL(location, 'https://worklog.invalid');
  let href: string | undefined;
  const publicDemo = data.workspacePublicDemo === true;
  const roles = (data.workspacePrincipal as { roles?: string[] } | undefined)?.roles;
  const requestedSource = typeof data.navigationFrom === 'string' ? data.navigationFrom : '';
  const legacySource = legacyRequests[requestedSource as keyof typeof legacyRequests];
  const source = !roles || (legacySource && legacySource.roles.some(role => roles.includes(role))) ||
    getNavigation(roles, undefined, publicDemo).some(group => group.children.some(section => section.children.some(leaf => leaf.href === requestedSource)))
    ? requestedSource : '';
  if (page === 'request/detail') {
    const request = data.request as { targetEmployeeId?: string; status?: string; kind?: string } | undefined;
    const self = data.employeeHeader as { employeeId?: string } | undefined;
    const mine = data.ownRequest === true || data.canWithdraw === true || data.canCancel === true || (self?.employeeId != null && self.employeeId === request?.targetEmployeeId);
    const sourcePath = source.split('?')[0];
    const overtime = request?.kind === 'OVERTIME' || request?.kind === 'CANCEL_OVERTIME';
    const outside = request?.kind === 'OUTSIDE_WORK' || request?.kind === 'CANCEL_OUTSIDE_WORK';
    href = ['/me/requests/apply', '/admin/overtime', '/me/requests', '/me/attendance/follow-ups', '/approvals', '/approvals/completed', '/admin/requests', '/company/requests'].includes(sourcePath)
      ? source : mine ? '/me/requests' : data.canDecide === true ? '/approvals' : data.admin === true
        ? overtime ? '/admin/overtime' : requestHref('/admin/requests', outside ? 'OUTSIDE_WORK' : request?.kind === 'ATTENDANCE_CORRECTION' ? 'CORRECTION' : 'LEAVE')
        : request?.status && request.status !== 'PENDING' ? '/approvals/completed' : '/approvals';
  } else if (page === 'request/list') {
    href = pathname === '/admin/requests' ? requestHref(pathname, data.requestScope ?? searchParams.get('scope'))
      : pathname === '/approvals/completed' || data.completed === true ? '/approvals/completed' : '/approvals';
  } else if (page === 'company/requests') {
    const model = data.companyRequests as { scope?: string } | undefined;
    href = requestHref('/company/requests', model?.scope ?? searchParams.get('scope'));
  } else if (page === 'request/correction' && (pathname.startsWith('/admin/') || data.exceptional === true)) {
    href = '/admin/requests?scope=CORRECTION';
  } else if (page === 'request/mine' && (pathname === '/me/requests/new' || pathname === '/me/requests/apply')) {
    href = '/me/requests/apply';
  } else if (page === 'worktime/result') {
    href = ['/me/worktime', '/admin/attendance', '/company/attendance'].includes(source)
      ? source : data.admin === true ? '/admin/attendance' : '/me/worktime';
  } else if (page === 'worktime/month') {
    href = pathname.startsWith('/admin/attendance') || data.admin === true ? '/admin/attendance' : '/me/worktime';
  } else if (page === 'company/organizations' && pathname === '/admin/organization-heads') {
    href = '/admin/organizations';
  }
  const detailTitle = detailTitles[page];
  const legacy = legacyRequests[href as keyof typeof legacyRequests];
  if (href && legacy) return {
    groupId: 'operations', sectionId: 'company-status', itemId: 'legacy-requests', href, detailTitle,
    breadcrumbs: [{ label: '근태 운영' }, { label: '회사 현황' }, { label: legacy.label, href: detailTitle ? href : undefined },
      ...(detailTitle ? [{ label: detailTitle }] : [])],
  };
  for (const group of navigationGroups(publicDemo)) for (const section of group.children) for (const leaf of section.children) {
    if (publicDemo && leaf.hiddenInPublicDemo) continue;
    if (href ? leaf.href !== href : !leaf.pages.includes(page)) continue;
    return { groupId: group.id, sectionId: section.id, itemId: leaf.id, href: leaf.href, detailTitle,
      breadcrumbs: [{ label: group.label }, { label: section.label }, { label: leaf.label, href: detailTitle ? leaf.href : undefined }, ...(detailTitle ? [{ label: detailTitle }] : [])] };
  }
  return undefined;
}
