import type React from 'react';
import { useState } from 'react';
import type { ColDef } from 'ag-grid-community';
import type { PageProps } from '../types';
import { duration, ErrorNotice, Field, Form, fmtDate, fmtDateTime, fmtTime, SelectField } from '../ui';
import { WorklogSheet, sheetColumn } from '../components/WorklogSheet';
import { employmentStatusName } from '../components/EmployeeHeader';
import { PageHeader } from '../components/PageHeader';
import { SectionHeader } from '../components/SectionHeader';
import { PersonalDetailsTabs, type PersonalDetailsModel } from './PersonalDetails';
import { AccountsPage, type AccountDirectory } from './AccountsPage';
import { RoleManagementPage, type RoleDirectory } from './RoleManagementPage';
import { RoleMembersSheet } from './RoleMembersSheet';
import { requestKindName, type LeavePart } from './leavePart';
import { requestStatus } from './requestStatus';
import { CheckoutOperationsPage, type CheckoutOperations } from './CheckoutOperationsPage';
import { CompanyAttendanceViews } from './CompanyAttendanceNavigation';
import { canManageMonthEnd, MonthEndReviewPage, type MonthEndReview } from './MonthEndReviewPage';
import { MonthCloseBlockersPage, type MonthCloseBlockers } from './MonthCloseBlockers';
import { AttendanceExceptionsPage, type AttendanceExceptions } from './AttendanceExceptionsPage';
import { WeeklyHoursPage, type WeeklyHours } from './WeeklyHoursPage';
import { AttendanceTag } from './AttendancePeriodPage';
import { MyCheckoutFollowUps, type CheckoutFollowUpList } from './CheckoutFollowUps';

interface Profile {
  employeeName: string;
  joinedOn: string;
}
interface Organization {
  id: string;
  code: string;
  name: string;
}
interface Employee {
  id: string;
  employeeNo: string;
  employeeName: string;
  organizationName: string | null;
  employmentStatus?: string;
  scheduledMillis?: number | null;
  confirmedWorkMillis?: number | null;
  remainingMillis?: number | null;
}
interface CompanyAttendanceDay {
  workDate: string;
  scheduledMillis: number | null;
  actualWorkMillis: number | null;
  leaveDays: number | null;
  paidLeaveMillis?: number | null;
  status: string;
  current: boolean;
  attendanceLabel?: string | null;
  effectiveIn?: string | null;
  effectiveOut?: string | null;
}
interface CompanyAttendance {
  month: string;
  asOf: string;
  organizationId: string | null;
  employeeId: string | null;
  q: string;
  page: number;
  hasNext: boolean;
  organizations: Organization[];
  employees: Employee[];
  selectedEmployee: Employee | null;
  days: CompanyAttendanceDay[];
}
interface CompanyRequests {
  scope?: "LEAVE" | "CORRECTION" | null;
  year: number;
  asOf: string;
  organizationId: string | null;
  status: string;
  page: number;
  hasNext: boolean;
  organizations: Organization[];
  requests: {
    id: string;
    employeeNo: string;
    employeeName: string;
    organizationName: string | null;
    kind: string;
    leavePart?: LeavePart | null;
    companyLeaveName?: string | null;
    status: string;
    fromDate: string;
    toDate: string;
    quantityDays: number;
    effectStatus: string;
    submittedAt: string;
  }[];
}

const roleNames: Record<string, string> = {
  EMPLOYEE: '공통',
  ATTENDANCE_ADMIN: '관리자',
  COMPANY_REPRESENTATIVE: '대표',
  APPROVER: '결재 담당 가능',
  PAYROLL_REVIEWER: '급여 담당',
};
export const formatRoles = (roles: string[]) =>
  Object.entries(roleNames)
    .filter(([role]) => roles.includes(role))
    .map(([, label]) => label)
    .join(' · ') || '역할 없음';
const statuses: Record<string, string> = {
  CALCULATED: '산정됨',
  REVIEW_REQUIRED: '검토 필요',
  NO_SCHEDULED_WORK: '예정 근무 없음',
};
const effects: Record<string, string> = {
  EFFECTIVE: '유효',
  NONE: '효력 없음',
  CANCELED: '취소됨',
  SUPERSEDED: '대체됨',
};
type Query = Record<string, string | number | null>;
function queryHref(path: string, values: Query) {
  const query = new URLSearchParams();
  for (const [name, value] of Object.entries(values))
    if (value != null) query.set(name, String(value));
  return `${path}?${query}`;
}
function Pagination({ path, values, page, hasNext }: {
  path: string;
  values: Query;
  page: number;
  hasNext: boolean;
}) {
  return (
    <nav className="actions pagination" aria-label="목록 페이지">
      {page > 0 && <a href={queryHref(path, { ...values, page: page - 1 })}>이전</a>}
      <span>{page + 1}페이지</span>
      {hasNext && <a href={queryHref(path, { ...values, page: page + 1 })}>다음</a>}
    </nav>
  );
}
function OrganizationFilter({ organizations, organizationId }: {
  organizations: Organization[];
  organizationId: string | null;
}) {
  return (
    <SelectField label="현재 조직 (서울 오늘)" name="organizationId" value={organizationId}>
      <option value="">전체 조직</option>
      {organizations.map((organization) => (
        <option key={organization.id} value={organization.id}>
          {organization.code} · {organization.name}
        </option>
      ))}
    </SelectField>
  );
}
function ProfilePage({ details, identity }: {
  details?: PersonalDetailsModel;
  identity: { employeeName: string; joinedOn: string; birthDate?: string | null };
}) {
  return (
    <div className="t-my-profile">
      <PageHeader title="내 정보" />
      {details && <PersonalDetailsTabs model={details} identity={identity} />}
    </div>
  );
}
function companyWorkDuration(value?: number | null, empty = '-') {
  return value == null ? empty : duration(value).replace(/:\d{2}$/, '');
}

function durationColumn<T>(column: ColDef<T, number | null>, getMillis: (row: T) => number | null | undefined, empty = '-'): ColDef<T> {
  return {
    ...column,
    valueGetter: ({ data }) => data ? getMillis(data) ?? null : null,
    valueFormatter: ({ value }) => companyWorkDuration(value, empty),
    filterValueGetter: ({ data }) => companyWorkDuration(data ? getMillis(data) : null, empty),
    getQuickFilterText: ({ value }) => companyWorkDuration(value, empty),
    cellClass: 'w-sheet-number',
  };
}

function attendanceClockColumn(field: 'effectiveIn' | 'effectiveOut', headerName: string): ColDef<CompanyAttendanceDay> {
  const shown = (day: CompanyAttendanceDay | undefined) => {
    const instant = day?.[field];
    if (!instant) return '-';
    const [date, time] = fmtDateTime(instant).split(' ');
    if (!time?.includes(':')) return '-';
    return date === day.workDate ? fmtTime(time) : `${date.slice(5)} ${fmtTime(time)}`;
  };
  return {
    field, headerName, cellClass: 'w-sheet-center', minWidth: 122,
    comparator: (left, right) => {
      const start = Date.parse(left ?? '');
      const end = Date.parse(right ?? '');
      return (Number.isFinite(start) ? start : Number.MIN_SAFE_INTEGER)
        - (Number.isFinite(end) ? end : Number.MIN_SAFE_INTEGER);
    },
    valueFormatter: ({ data }) => shown(data),
    filterValueGetter: ({ data }) => shown(data),
    getQuickFilterText: ({ data }) => shown(data),
  };
}

function CompanyAttendancePage({ model: m, canViewCheckout }: { model: CompanyAttendance; canViewCheckout: boolean }) {
  const [employeeId, setEmployeeId] = useState(m.employeeId ?? '');
  const values = { month: m.month, organizationId: m.organizationId, employeeId: m.employeeId, q: m.q };
  return (
    <>
      <PageHeader title="회사 근무현황" help={<>
        <p>사원을 선택해 해당 월의 일별 근무 결과를 확인하세요.</p>
        <p>조직은 서울 기준 오늘의 소속으로 조회합니다.</p>
        <p>월근로시간은 확정 실근로의 합계입니다. 잔여 필수 근무 시간에는 확정 실근로만 차감합니다.</p>
      </>} />
      {canViewCheckout && <CompanyAttendanceViews />}
      <Form
        action="/company/attendance"
        method="get"
        className="wl-querybar"
        onChange={(event) => {
          const name = event.target.getAttribute('name');
          if (name === 'organizationId' || name === 'q') setEmployeeId('');
        }}
      >
        <input type="hidden" name="employeeId" value={employeeId} />
        <Field label="기준 월 (서울)" name="month" type="month" value={m.month} required />
        <OrganizationFilter organizations={m.organizations} organizationId={m.organizationId} />
        <Field label="사번·이름 검색" name="q" value={m.q} maxLength={100} />
        <div className="wl-querybar-actions"><button type="submit" className="t-btn wl-query-submit">조회</button></div>
      </Form>
      <p className="t-subtle">조회 기준 (서울): {fmtDateTime(m.asOf)}</p>
      <section className="wl-section">
        <WorklogSheet
          label="회사 현황 대상 사원"
          title="대상 사원"
          rows={m.employees}
          getRowId={(employee) => employee.id}
          rowLinkColumn="employeeName"
          selectedIds={new Set(m.selectedEmployee ? [m.selectedEmployee.id] : [])}
          rowNumberOffset={m.page * 50}
          scope="page"
          emptyMessage="조회할 사원이 없습니다."
          pagination={<Pagination path="/company/attendance" values={values} page={m.page} hasNext={m.hasNext} />}
          columns={[
            { field: 'employeeNo', headerName: '사번', minWidth: 90, pinned: 'left' },
            sheetColumn<Employee>(
              { field: 'employeeName', headerName: '이름', minWidth: 132 },
              (employee) => <a
                href={queryHref('/company/attendance', { ...values, employeeId: employee.id, page: m.page }) + '#attendance-days'}
                aria-current={m.selectedEmployee?.id === employee.id ? 'true' : undefined}
              >{employee.employeeName}</a>,
            ),
            { colId: 'organizationName', headerName: '소속', headerTooltip: '서울 기준 현재 소속', valueGetter: ({ data }) => data?.organizationName ?? '미배정', minWidth: 134 },
            { colId: 'employmentStatus', headerName: '재직여부', valueGetter: ({ data }) => employmentStatusName(data?.employmentStatus ?? 'UNKNOWN'), minWidth: 104 },
            durationColumn<Employee>({ colId: 'scheduledMillis', headerName: '소정근로시간', headerTooltip: '당월 필수 근무시간', minWidth: 130 }, row => row.scheduledMillis),
            durationColumn<Employee>({ colId: 'confirmedWorkMillis', headerName: '월근로시간', headerTooltip: '당월 확정 실근로 합계', minWidth: 118 }, row => row.confirmedWorkMillis),
            durationColumn<Employee>({ colId: 'remainingMillis', headerName: '잔여 필수 근무 시간', headerTooltip: '소정근로시간에서 확정 실근로를 차감한 시간', minWidth: 164 }, row => row.remainingMillis),
          ]}
        />
      </section>
      <section className="wl-section" id="attendance-days" tabIndex={-1} aria-label="일별 현황">
        {!m.selectedEmployee ? <>
          <SectionHeader title="일별 현황" />
          <p>사원을 선택하면 해당 월의 일별 현황을 볼 수 있습니다.</p>
        </> : (
          <WorklogSheet
            label="사원 일별 근무현황"
            title={`${m.selectedEmployee.employeeName} · ${m.month} 일별 현황`}
            rows={m.days}
            getRowId={(day) => day.workDate}
            rowNumberOffset={0}
            scope="all"
            emptyMessage="조회된 일별 현황이 없습니다."
            columns={[
              { colId: 'workDate', headerName: '근무일', valueGetter: ({ data }) => data && fmtDate(data.workDate), minWidth: 124, pinned: 'left' },
              sheetColumn<CompanyAttendanceDay>(
                { colId: 'attendanceLabel', headerName: '근태', valueGetter: ({ data }) => data?.attendanceLabel ?? '', minWidth: 132 },
                (day) => day.attendanceLabel ? <AttendanceTag label={day.attendanceLabel} /> : null,
              ),
              ...(canViewCheckout ? [attendanceClockColumn('effectiveIn', '출근시각'), attendanceClockColumn('effectiveOut', '퇴근시각')] : []),
              durationColumn<CompanyAttendanceDay>({
                colId: 'scheduledMillis', headerName: '근무스케줄', headerTooltip: '예정 근무시간',
                minWidth: 120,
              }, day => day.current ? day.scheduledMillis : null),
              durationColumn<CompanyAttendanceDay>({
                colId: 'actualWorkMillis', headerName: '일근무시간', headerTooltip: '해당 일의 확정 실근로시간', minWidth: 118,
              }, day => day.current ? day.actualWorkMillis : null),
              { colId: 'leaveDays', headerName: '승인 휴가 (일)', valueGetter: ({ data }) => data?.leaveDays ?? '미확정', minWidth: 125, cellClass: 'w-sheet-number' },
              durationColumn<CompanyAttendanceDay>({ colId: 'paidLeaveMillis', headerName: '유급휴가 인정시간', minWidth: 154 },
                day => day.paidLeaveMillis, '미확정'),
              { colId: 'status', headerName: '근태 처리 상태', valueGetter: ({ data }) => data && (statuses[data.status] ?? data.status), minWidth: 126 },
              { colId: 'current', headerName: '최신성', valueGetter: ({ data }) => data && (data.current ? '최신' : '미산정·재집계 필요'), minWidth: 157 },
            ]}
          />
        )}
      </section>
    </>
  );
}
function CompanyRequestsPage({ model: m }: { model: CompanyRequests }) {
  return (
    <>
      <PageHeader title={m.scope === "LEAVE" ? "회사 휴가 신청 현황" : m.scope === "CORRECTION" ? "회사 정정 현황" : "회사 신청 현황"} help={<>
        <p>조회연도의 회사 신청 유형과 처리 상태를 확인하세요.</p>
        <p>조직은 서울 기준 오늘의 소속입니다. 신청일량은 조회연도에 포함된 일량이며 취소 신청은 원신청을 기준으로 합니다.</p>
      </>} />
      <Form action="/company/requests" method="get" className="wl-querybar">
        {m.scope && <input type="hidden" name="scope" value={m.scope} />}
        <Field label="조회연도 (서울)" name="year" type="number" value={m.year} min={1} max={9999} required />
        <OrganizationFilter organizations={m.organizations} organizationId={m.organizationId} />
        <SelectField label="신청 상태" name="status" value={m.status}>
          <option value="">전체 상태</option>
          {['PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN'].map((status) => (
            <option key={status} value={status}>{requestStatus({ status }).label}</option>
          ))}
        </SelectField>
        <div className="wl-querybar-actions"><button type="submit" className="t-btn wl-query-submit">조회</button></div>
      </Form>
      <p className="t-subtle">조회 기준 (서울): {fmtDateTime(m.asOf)}</p>
      <section className="wl-section">
        <WorklogSheet
          label="회사 신청 목록"
          title="신청 목록"
          rows={m.requests}
          getRowId={(request) => request.id}
          scope="page"
          emptyMessage="조회된 신청이 없습니다."
          pagination={<Pagination
            path="/company/requests"
            values={{ year: m.year, organizationId: m.organizationId, status: m.status, scope: m.scope ?? null }}
            page={m.page}
            hasNext={m.hasNext}
          />}
          columns={[
            { colId: 'employee', headerName: '사번·이름', valueGetter: ({ data }) => data && `${data.employeeNo} · ${data.employeeName}`, minWidth: 200, pinned: 'left' },
            { colId: 'organizationName', headerName: '현재 소속', valueGetter: ({ data }) => data?.organizationName ?? '미배정', minWidth: 150 },
            { colId: 'kind', headerName: '종류', valueGetter: ({ data }) => data && (data.kind==='ATTENDANCE_CORRECTION'?'기록 정정':requestKindName(data.kind,data.leavePart,data.companyLeaveName)), minWidth: 140 },
            { colId: 'period', headerName: '기간', valueGetter: ({ data }) => data && `${fmtDate(data.fromDate)} ~ ${fmtDate(data.toDate)}`, minWidth: 250 },
            { field: 'quantityDays', headerName: '조회연도 신청일량 (일)', minWidth: 220, cellClass: 'w-sheet-number' },
            { colId: 'status', headerName: '상태·효력', valueGetter: ({ data }) => data && `${requestStatus({ status: data.status }).label} · ${effects[data.effectStatus] ?? data.effectStatus}`, minWidth: 190 },
            { colId: 'submittedAt', headerName: '제출 시각 (서울)', valueGetter: ({ data }) => data && fmtDateTime(data.submittedAt), minWidth: 240 },
          ]}
        />
      </section>
    </>
  );
}
export function IdentityPages({ page, data, csrf, reload }: PageProps): React.ReactNode | null {
  switch (page) {
    case 'workspace/profile': {
      const p = data.profile as Profile;
      return <ProfilePage details={data.personalDetails as PersonalDetailsModel | undefined} identity={{ employeeName: p.employeeName,
        joinedOn: p.joinedOn, birthDate: (data.employeeHeader as { birthDate?: string | null } | undefined)?.birthDate }} />;
    }
    case 'org/accounts':
      return <AccountsPage model={data.accountDirectory as AccountDirectory} csrf={csrf} reload={reload} />;
    case 'org/access-list': {
      const model = data.roleDirectory as RoleDirectory;
      return <RoleManagementPage model={model}>
        <RoleMembersSheet model={model} csrf={csrf} reload={reload} actorEmployeeId={model.actorEmployeeId} />
      </RoleManagementPage>;
    }
    case 'attendance/follow-ups':
      return <MyCheckoutFollowUps model={data.checkoutFollowUps as CheckoutFollowUpList | undefined} />;
    case 'company/attendance': {
      const blockers = data.monthCloseBlockers as MonthCloseBlockers | undefined;
      if (blockers) return canManageMonthEnd(data) ? <MonthCloseBlockersPage model={blockers} />
        : <ErrorNotice message="월 마감 점검 권한을 확인해 주세요." />;
      const exceptions = data.attendanceExceptions as AttendanceExceptions | undefined;
      if (exceptions) return <AttendanceExceptionsPage key={JSON.stringify([exceptions.month, exceptions.kind])} model={exceptions} />;
      const weekly = data.weeklyHours as WeeklyHours | undefined;
      if (weekly) return <WeeklyHoursPage key={JSON.stringify([weekly.month, weekly.status])} model={weekly} />;
      const monthEnd = data.monthEndReview as MonthEndReview | undefined;
      if (monthEnd) {
        const canRequest = canManageMonthEnd(data);
        return <MonthEndReviewPage key={JSON.stringify([monthEnd.month, monthEnd.organizationId, monthEnd.q, monthEnd.reason, monthEnd.page, canRequest])}
          model={monthEnd} csrf={csrf} reload={reload} canRequest={canRequest} />;
      }
      const checkout = data.checkoutOperations as CheckoutOperations | undefined;
      return checkout
        ? <CheckoutOperationsPage key={JSON.stringify([checkout.date, checkout.to, checkout.organizationId, checkout.q, checkout.status, checkout.page, checkout.error])} model={checkout} />
        : <CompanyAttendancePage model={data.companyAttendance as CompanyAttendance} canViewCheckout={data.canViewCheckout === true} />;
    }
    case 'company/requests':
      return <CompanyRequestsPage model={data.companyRequests as CompanyRequests} />;
    default:
      return null;
  }
}
