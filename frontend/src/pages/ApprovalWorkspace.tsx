import type { ReactNode } from 'react';
import { sheetColumn, WorklogSheet } from '../components/WorklogSheet';
import type { ListModel, RequestView } from './WorkflowTypes';
import { requestKindName } from './leavePart';
import { requestStatus } from './requestStatus';
import { fmtDate } from '../ui';
import './ApprovalWorkspace.css';

export function RequestRows({ requests, completed, pagination }: {
  requests: RequestView[];
  completed?: boolean;
  pagination?: ReactNode;
}) {
  const approvals = completed !== undefined;
  const kind = (r: RequestView) => requestKindName(r.kind, r.leavePart, r.companyLeaveName, r.outsideWorkKind);
  return <WorklogSheet<RequestView> label={approvals ? '결재 신청 목록' : '근태 신청 목록'}
    rows={requests} getRowId={r => r.id} pagination={pagination} emptyMessage="신청이 없습니다."
    columns={[
      { field: 'targetEmployeeName', headerName: '대상', minWidth: 116 },
      sheetColumn<RequestView>({ field: 'kind', headerName: '종류', minWidth: 170, valueGetter: ({data}) => data && kind(data) },
        r => approvals ? kind(r) : <a href={`/requests/${r.id}`}>{kind(r)}</a>),
      ...(approvals ? [sheetColumn<RequestView>({ colId: 'detail', headerName: '상세', minWidth: 100, sortable: false, filter: false },
        r => <a href={`/requests/${r.id}`}>{completed ? '상세 보기' : '신청 검토'}</a>)] : []),
      { field: 'fromDate', headerName: '시작일', minWidth: 126, valueFormatter: ({value}) => fmtDate(value) },
      { field: 'toDate', headerName: '종료일', minWidth: 126, valueFormatter: ({value}) => fmtDate(value) },
      ...(approvals ? [sheetColumn<RequestView>({ field: 'quantityDays', headerName: '일수', minWidth: 84 },
        r => (r.kind === 'LEAVE_DAY' || r.kind === 'CANCEL_LEAVE') && r.quantityDays != null ? `${r.quantityDays}일` : '—')] : []),
      sheetColumn<RequestView>({ colId: 'state', headerName: '상태', minWidth: 164, valueGetter: ({data}) => data && requestStatus(data).label },
        r => { const status = requestStatus(r); return <span className="t-approval-status" data-status={status.code}>{status.label}</span>; }),
      { colId: 'step', headerName: '결재 단계', minWidth: 110, valueGetter: ({data}) =>
        data?.status === 'PENDING' && data.totalSteps ? `${data.currentStep}/${data.totalSteps}단계` : '—' },
      { field: 'approverName', headerName: '승인자', minWidth: 116, valueFormatter: ({value}) => value || '미지정' },
      { field: 'formName', headerName: '신청서', minWidth: 144, hide: !requests.some(r => r.formName) },
      { field: 'reason', headerName: '사유', minWidth: 210, flex: 1, hide: !approvals, tooltipField: 'reason' },
    ]}/>;
}

function ApprovalIcon() {
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" aria-hidden="true"><path d="M8 5H6a2 2 0 0 0-2 2v13h16V7a2 2 0 0 0-2-2h-2M8 3h8v4H8zM8 13l3 3 5-5" strokeLinecap="round" strokeLinejoin="round" /></svg>;
}

export function ApprovalWorkspace({ model: m }: { model: ListModel }) {
  const base = m.completed ? '/approvals/completed' : '/approvals';
  return (
    <div className="t-approval-workspace">
      <header className="t-approval-pagehead">
        <div className="t-approval-heading">
          <span className="t-approval-icon"><ApprovalIcon /></span>
          <div><h1>{m.title}</h1></div>
        </div>
        <a className="t-approval-btn" href="/me/requests">내 신청 보기</a>
      </header>
      <nav className="t-approval-nav" aria-label="결재 목록">
        <a href="/approvals" aria-current={!m.completed ? 'page' : undefined}>결재 대기함</a>
        <a href="/approvals/completed" aria-current={m.completed ? 'page' : undefined}>내가 처리한 결재</a>
      </nav>
      <section className="t-approval-intro" aria-label="조회 범위">
        <div><h2>{m.completed ? '내가 남긴 결정' : '검토할 신청'}</h2><p>{m.completed
          ? '본인이 승인하거나 반려한 신청입니다. 철회는 처리한 결재에 포함하지 않습니다.'
          : '현재 본인에게 지정된 대기 신청입니다. 내용을 확인한 뒤 승인 또는 반려해 주세요.'}</p></div>
        <span className="t-approval-count">이 페이지 {m.requests.length}건</span>
      </section>
      {m.requests.length === 0 ? <section className="t-approval-empty" aria-label="빈 결재 목록">
        <span className="t-approval-icon"><ApprovalIcon /></span>
        <h2>{m.completed ? '아직 처리한 결재가 없습니다.' : '현재 결재할 신청이 없습니다.'}</h2>
        <p>{m.completed ? '승인·반려한 신청은 이곳에서 다시 확인할 수 있어요.' : '새로 지정된 신청이 들어오면 이곳에서 확인할 수 있어요.'}</p>
      </section> : <RequestRows requests={m.requests} completed={m.completed} />}
      {m.page !== undefined && <nav className="t-approval-pagination" aria-label="결재 페이지">
        <span>{m.page + 1}페이지</span><div>{m.page > 0 && <a className="t-approval-btn" href={`${base}?page=${m.page - 1}`}>이전</a>}{m.hasNext && <a className="t-approval-btn" href={`${base}?page=${m.page + 1}`}>다음</a>}</div>
      </nav>}
    </div>
  );
}
