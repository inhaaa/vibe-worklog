import { useMemo, useState } from 'react';
import type { ColDef } from 'ag-grid-community';
import { ErrorNotice, Field, Form, SelectField, duration, fmtDateTime, fmtTime } from '../ui';
import { Modal } from '../components/Modal';
import { PageHeader } from '../components/PageHeader';
import { WorklogSheet, sheetColumn } from '../components/WorklogSheet';
import { CompanyAttendanceViews } from './CompanyAttendanceNavigation';
import type { WorkMode } from './selectiveSchedule';
import { outsideRecordLabel } from './leavePart';
import { requestStatus } from './requestStatus';
import './CheckoutOperationsPage.css';

const path = '/company/attendance';
const recordLabels = { MISSING: '퇴근 누락', PENDING: requestStatus({ status: 'PENDING' }).label, CORRECTED: '정정 반영' };
const resultLabels = {
  WORK_CONFIRMATION_REQUIRED: '근무 확인 필요',
  RECALCULATION_REQUIRED: '재집계 필요',
  REVIEW_REQUIRED: '집계 확인 필요',
  CURRENT: '집계 반영',
};

interface CheckoutRow {
  employeeId: string;
  employeeNo: string;
  employeeName: string;
  organizationName: string | null;
  workDate: string;
  scheduledEnd: string | null;
  workMode?: WorkMode | null;
  sourceIn: string | null;
  outsideKind?: string | null;
  sourceOut: string | null;
  effectiveIn: string | null;
  effectiveOut: string | null;
  requestId: string | null;
  requestState: 'PENDING' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN' | null;
  recordState: keyof typeof recordLabels;
  resultState: keyof typeof resultLabels;
  actualWorkMillis: number | null;
  calculatedAt: string | null;
  resultReason: string | null;
}

export interface CheckoutOperations {
  date: string;
  to: string;
  latestDate: string;
  organizationId: string | null;
  options: { id: string; code: string; name: string }[];
  q: string;
  status: 'ALL' | keyof typeof recordLabels;
  page: number;
  hasPrevious: boolean;
  hasNext: boolean;
  rows: CheckoutRow[];
  error: string | null;
}

function checkoutHref(model: CheckoutOperations, page = model.page) {
  const query = new URLSearchParams({
    view: 'checkout', from: model.date, to: model.to, q: model.q, status: model.status, page: String(page),
  });
  if (model.organizationId) query.set('organizationId', model.organizationId);
  return `${path}?${query}`;
}

function clock(value: string | null) {
  return value ? fmtTime(fmtDateTime(value).slice(11)) : '미기록';
}

function checkoutKey(row: CheckoutRow) {
  return `${row.employeeId}:${row.workDate}`;
}

function checkoutDetailLabel(row: CheckoutRow) {
  return `${row.employeeNo} · ${row.employeeName} ${row.workDate} 퇴근 누락 상세`;
}

function CheckoutDetails({ row, returnTo, onClose }: { row: CheckoutRow; returnTo: string; onClose: () => void }) {
  const detail = new URLSearchParams({ returnTo });
  const result = new URLSearchParams({
    employeeId: row.employeeId, month: row.workDate.slice(0, 7), workDate: row.workDate, returnTo,
  });
  return <Modal title={checkoutDetailLabel(row)} size="m" className="checkout-details" onClose={onClose}>
    <dl className="checkout-facts">
      <div><dt>근무일</dt><dd>{row.workDate}</dd></div>
      <div><dt>소속</dt><dd>{row.organizationName ?? '소속 미등록'}</dd></div>
      <div><dt>{row.workMode === 'SELECTIVE' ? '선택 가능 종료' : '예정 퇴근'}</dt><dd>{fmtTime(row.scheduledEnd)}</dd></div>
      <div><dt>원천 출근</dt><dd>{clock(row.sourceIn)}</dd></div>
      {row.outsideKind && <div><dt>사외 근무</dt><dd>{outsideRecordLabel(row.outsideKind)}</dd></div>}
      <div><dt>원천 퇴근</dt><dd>{clock(row.sourceOut)}</dd></div>
      <div><dt>유효 출근</dt><dd>{clock(row.effectiveIn)}</dd></div>
      <div><dt>유효 퇴근</dt><dd>{clock(row.effectiveOut)}</dd></div>
      <div><dt>최근 정정</dt><dd>{row.requestState ? requestStatus({ status: row.requestState }).label : '신청 없음'}</dd></div>
      <div><dt>실근로시간</dt><dd>{row.actualWorkMillis == null ? '미확정' : duration(row.actualWorkMillis)}</dd></div>
      <div><dt>집계 시각 (서울)</dt><dd>{row.calculatedAt ? fmtDateTime(row.calculatedAt) : '미확정'}</dd></div>
    </dl>
    {row.resultReason && <p className="t-subtle">{row.resultReason}</p>}
    <div className="actions">
      {row.requestId && <a className="t-btn" href={`/requests/${encodeURIComponent(row.requestId)}?${detail}`} onClick={event => {
        if (!event.defaultPrevented && event.button === 0 && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey) {
          onClose();
        }
      }}>정정 상세</a>}
      <a className="t-btn" href={`/admin/attendance?${result}`}>근태 집계·Excel</a>
    </div>
  </Modal>;
}

export function CheckoutOperationsPage({ model: m }: { model: CheckoutOperations }) {
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const selected = m.rows.find(row => checkoutKey(row) === selectedKey);
  const returnTo = checkoutHref(m);
  const period = m.date === m.to ? m.date : `${m.date} ~ ${m.to}`;
  const hasOutside = m.rows.some(row => outsideRecordLabel(row.outsideKind));
  const columns = useMemo<ColDef<CheckoutRow>[]>(() => [
    { field: 'workDate', headerName: '근무일', minWidth: 120, cellClass: 'w-sheet-center' },
    { colId: 'employeeNo', headerName: '사번', valueGetter: ({ data }) => data?.employeeNo, minWidth: 96 },
    { colId: 'employeeName', headerName: '이름', valueGetter: ({ data }) => data?.employeeName, minWidth: 104 },
    { colId: 'organization', headerName: '소속', valueGetter: ({ data }) => data?.organizationName ?? '소속 미등록', minWidth: 110 },
    { colId: 'sourceIn', headerName: '원천 출근', valueGetter: ({ data }) => clock(data?.sourceIn ?? null), minWidth: 100 },
    { field: 'outsideKind', headerName: '사외 근무', hide: !hasOutside, valueGetter: ({ data }) => outsideRecordLabel(data?.outsideKind) ?? '—', minWidth: 114 },
    { colId: 'sourceOut', headerName: '원천 퇴근', valueGetter: ({ data }) => clock(data?.sourceOut ?? null), cellClass: 'w-sheet-center', minWidth: 100 },
    { colId: 'effectiveOut', headerName: '유효 퇴근', valueGetter: ({ data }) => clock(data?.effectiveOut ?? null), cellClass: 'w-sheet-center', minWidth: 100 },
    { colId: 'recordState', headerName: '정정 상태', valueGetter: ({ data }) => data && recordLabels[data.recordState], minWidth: 105 },
    { colId: 'resultState', headerName: '집계 상태', valueGetter: ({ data }) => data && resultLabels[data.resultState], minWidth: 120 },
    sheetColumn<CheckoutRow>({ colId: 'detail', headerName: '상세', width: 72, minWidth: 72, maxWidth: 72,
      cellClass: 'w-sheet-center', sortable: false, filter: false, resizable: false }, row =>
      <button type="button" className="t-btn checkout-detail-trigger" aria-haspopup="dialog" aria-label={checkoutDetailLabel(row)}
        onClick={() => setSelectedKey(checkoutKey(row))}>보기</button>),
  ], [hasOutside]);
  return <>
    <PageHeader title="회사 근무현황" />
    <CompanyAttendanceViews active="checkout" />
    <Form action={path} method="get" className="wl-querybar checkout-filters">
      <input type="hidden" name="view" value="checkout" />
      <div><Field label="근무일 시작일" name="from" type="date" value={m.date} max={m.latestDate} required /></div>
      <div><Field label="근무일 종료일" name="to" type="date" value={m.to} max={m.latestDate} required /></div>
      <div><SelectField label="소속" name="organizationId" value={m.organizationId}>
        <option value="">전체 조직</option>
        {m.options.map(org => <option key={org.id} value={org.id}>{org.code} · {org.name}</option>)}
      </SelectField></div>
      <div><Field label="사번 또는 이름" name="q" value={m.q} maxLength={100} /></div>
      <div><SelectField label="정정 상태" name="status" value={m.status}>
        <option value="ALL">전체</option>
        {Object.entries(recordLabels).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </SelectField></div>
      <div className="wl-querybar-actions"><button type="submit" className="t-btn wl-query-submit">조회</button></div>
    </Form>
    <ErrorNotice message={m.error} />
    {!m.error && <section className="wl-section checkout-list">
      <WorklogSheet label="퇴근 누락 현황" title="퇴근 누락 현황" rows={m.rows} columns={columns}
        rowNumberOffset={m.page * 50}
        getRowId={checkoutKey} emptyMessage={`${period}에 선택한 조건으로 조회된 퇴근 누락이 없습니다.`}
        pagination={(m.hasPrevious || m.hasNext) && <nav className="actions pagination" aria-label="목록 페이지">
          {m.hasPrevious && <a href={checkoutHref(m, m.page - 1)}>이전</a>}
          <span>{m.page + 1}페이지</span>
          {m.hasNext && <a href={checkoutHref(m, m.page + 1)}>다음</a>}
        </nav>} />
      {selected && <CheckoutDetails row={selected} returnTo={returnTo} onClose={() => setSelectedKey(null)} />}
    </section>}
  </>;
}
