import { ErrorNotice, Field, Form, SelectField, fmtDateTime } from '../ui';
import { leavePartNames, type LeavePart } from './leavePart';
import { requestStatus } from './requestStatus';
import { PageHeader } from '../components/PageHeader';
import { sheetColumn, WorklogSheet } from '../components/WorklogSheet';
import './LeaveOperationsPage.css';

const path = '/admin/requests';
const statuses = ['PENDING', 'APPROVED', 'REJECTED', 'ALL'] as const;
type Status = typeof statuses[number];
type RequestKind = 'LEAVE_DAY' | 'CANCEL_LEAVE';

interface LeaveRow {
  id: string;
  employeeNo: string;
  employeeName: string;
  organizationName: string | null;
  leaveTypeName: string;
  leavePart?: LeavePart | null;
  requestKind: RequestKind;
  from: string;
  to: string;
  quantityDays: number;
  status: Exclude<Status, 'ALL'> | 'WITHDRAWN';
  effectStatus: string;
  approverName: string | null;
  currentStep?: number;
  totalSteps?: number;
  decidedByName: string | null;
  submittedAt: string;
  decidedAt: string | null;
  originalRequestId: string | null;
}

export interface LeaveOperations {
  status: Status;
  leaveTypeCode: string | null;
  requestKind: RequestKind | '' | null;
  from: string | null;
  to: string | null;
  organizationId: string | null;
  q: string;
  page: number;
  hasNext: boolean;
  asOf: string;
  leaveTypes: { code: string; name: string }[];
  organizations: { id: string; code: string; name: string }[];
  counts: Record<Status, number>;
  rows: LeaveRow[];
  error: string | null;
}

function listHref(model: LeaveOperations, status = model.status, page = model.page) {
  const query = new URLSearchParams({ scope: 'LEAVE', status, page: String(page), from: model.from ?? '', to: model.to ?? '' });
  for (const key of ['leaveTypeCode', 'requestKind', 'organizationId', 'q'] as const) {
    const value = model[key];
    if (value) query.set(key, value);
  }
  return `${path}?${query}`;
}

function requestHref(id: string, returnTo: string) {
  return `/requests/${encodeURIComponent(id)}?${new URLSearchParams({ returnTo })}`;
}

function LeaveRows({ rows, returnTo }: { rows: LeaveRow[]; returnTo: string }) {
  const processed = (row: LeaveRow) => row.status === 'APPROVED' || row.status === 'REJECTED';
  return <WorklogSheet<LeaveRow> label="휴가 신청 목록" title="신청 목록" rows={rows} getRowId={row => row.id}
    columns={[
      { field: 'employeeNo', headerName: '사번', minWidth: 108 },
      { field: 'employeeName', headerName: '이름', minWidth: 108 },
      { field: 'organizationName', headerName: '현재 소속', minWidth: 132, valueFormatter: ({value}) => value ?? '소속 미등록' },
      sheetColumn<LeaveRow>({ colId: 'detail', headerName: '상세', minWidth: 100, sortable: false, filter: false },
        row => <a href={requestHref(row.id, returnTo)}>신청 상세</a>),
      { field: 'leaveTypeName', headerName: '휴가 종류', minWidth: 156 },
      { field: 'leavePart', headerName: '단위', minWidth: 109, valueGetter: ({data}) => data?.leavePart && data.leavePart !== 'FULL' ? leavePartNames[data.leavePart] : '종일' },
      { field: 'requestKind', headerName: '구분', minWidth: 108, valueGetter: ({data}) => data?.requestKind === 'CANCEL_LEAVE' ? '취소 신청' : '휴가 신청' },
      { field: 'from', headerName: '시작일', minWidth: 124 },
      { field: 'to', headerName: '종료일', minWidth: 124 },
      { field: 'quantityDays', headerName: '일수', minWidth: 88, valueFormatter: ({value}) => `${value}일` },
      { field: 'status', headerName: '상태', minWidth: 120, valueGetter: ({data}) => data && requestStatus(data).label },
      { field: 'approverName', headerName: '결재자', minWidth: 117, valueFormatter: ({value}) => value || '미확인' },
      { colId: 'step', headerName: '결재 단계', minWidth: 110, valueGetter: ({data}) => data?.status === 'PENDING' && data.totalSteps ? `${data.currentStep}/${data.totalSteps}단계` : '—' },
      { field: 'decidedByName', headerName: '처리자', minWidth: 117, valueGetter: ({data}) => data && processed(data) ? data.decidedByName ?? '미확인' : '—' },
      { field: 'submittedAt', headerName: '접수 시각', minWidth: 184, valueFormatter: ({value}) => fmtDateTime(value) },
      { field: 'decidedAt', headerName: '처리 시각', minWidth: 184, valueGetter: ({data}) =>
        data && processed(data) ? data.decidedAt ? fmtDateTime(data.decidedAt) : '미확인' : '—' },
      sheetColumn<LeaveRow>({ colId: 'original', headerName: '원신청', minWidth: 132, sortable: false, filter: false, hide: !rows.some(r => r.originalRequestId) },
        row => row.originalRequestId && <a href={requestHref(row.originalRequestId, returnTo)}>원래 휴가 신청</a>),
    ]}/>;
}

export function LeaveOperationsPage({ model: m }: { model: LeaveOperations }) {
  const returnTo = listHref(m);
  return <>
    <PageHeader title="휴가 신청 현황" />
    <Form key={returnTo} action={path} method="get" className="wl-querybar">
      <input type="hidden" name="scope" value="LEAVE" />
      <input type="hidden" name="status" value={m.status} />
      <SelectField label="휴가 종류" name="leaveTypeCode" value={m.leaveTypeCode}>
        <option value="">전체 휴가 종류</option>
        {m.leaveTypes.map(option => <option key={option.code} value={option.code}>{option.code} · {option.name}</option>)}
      </SelectField>
      <SelectField label="신청 구분" name="requestKind" value={m.requestKind}>
        <option value="">전체 신청 구분</option><option value="LEAVE_DAY">휴가 신청</option><option value="CANCEL_LEAVE">취소 신청</option>
      </SelectField>
      <div className="leave-operations-dates" role="group" aria-label="휴가 대상 기간">
        <Field label="시작일" name="from" type="date" value={m.from} />
        <Field label="종료일" name="to" type="date" value={m.to} />
      </div>
      <SelectField label="현재 소속" name="organizationId" value={m.organizationId}>
        <option value="">전체 조직</option>
        {m.organizations.map(org => <option key={org.id} value={org.id}>{org.code} · {org.name}</option>)}
      </SelectField>
      <Field label="사번 또는 이름" name="q" value={m.q} maxLength={100} />
      <div className="wl-querybar-actions">
        <a className="t-btn wl-query-reset" href={`${path}?scope=LEAVE`}>초기화</a>
        <button type="submit" className="t-btn wl-query-submit">조회</button>
      </div>
    </Form>
    <p className="t-subtle">조회 기준일 {m.asOf} (서울)</p>
    <ErrorNotice message={m.error} />
    {!m.error && <section className="wl-section leave-operations-list">
      <nav className="leave-operations-tabs" aria-label="휴가 신청 상태">
        {statuses.map(status => <a key={status} href={listHref(m, status, 0)} aria-current={m.status === status ? 'page' : undefined}>
          {status === 'ALL' ? '전체' : requestStatus({ status }).label} <span>{m.counts[status]}</span>
        </a>)}
      </nav>
      {m.rows.length === 0
        ? <p>선택한 조건에 맞는 {m.status === 'ALL' ? '' : `${requestStatus({ status: m.status }).label} `}휴가 신청이 없습니다.</p>
        : <LeaveRows rows={m.rows} returnTo={returnTo} />}
      {(m.page > 0 || m.hasNext) && <nav className="actions pagination" aria-label="목록 페이지">
        {m.page > 0 && <a href={listHref(m, m.status, m.page - 1)}>이전</a>}
        <span>{m.page + 1}페이지</span>
        {m.hasNext && <a href={listHref(m, m.status, m.page + 1)}>다음</a>}
      </nav>}
    </section>}
  </>;
}
