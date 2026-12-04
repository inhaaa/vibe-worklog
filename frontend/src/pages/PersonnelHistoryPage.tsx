import { useState } from 'react';
import type { SuppressKeyboardEventParams } from 'ag-grid-community';
import { Modal } from '../components/Modal';
import { PageHeader } from '../components/PageHeader';
import { WorklogSheet, sheetColumn } from '../components/WorklogSheet';
import { personnelHistoryPath, personnelHistoryTitle } from '../navigation';
import { Field, Form, fmtDateTime } from '../ui';
import type { PersonnelTabId } from './AdminPersonnelPage';
import { personnelCategories } from './PersonnelCategorySheet';
import './PersonnelHistoryPage.css';

interface PersonnelHistoryRow {
  id: string;
  changedAt: string;
  employeeId: string;
  employeeNumber: string;
  employeeName: string;
  tab: string;
  action: 'CREATE' | 'UPDATE' | 'DELETE';
  actorName: string;
  changeReason?: string | null;
  fields?: Array<{ field: string; before: string | null; after: string | null }>;
}

interface PersonnelHistoryData {
  rows?: PersonnelHistoryRow[];
  keyword?: string;
  page?: number;
  hasNext?: boolean;
}

const actions = { CREATE: '추가', UPDATE: '수정', DELETE: '삭제' };
const rowId = (row: PersonnelHistoryRow) => row.id;
const comparisonColumns = ['변경 항목', '변경 전', '변경 후'];
type DetailKind = 'changes' | 'reason';

function changeItemPreview(row: PersonnelHistoryRow) {
  if (!row.fields?.length) return '—';
  const [{ field }, ...others] = row.fields;
  return others.length ? `${field} 외 ${others.length}개` : field;
}

function tabId(value: string): PersonnelTabId | undefined {
  const id = value.toLowerCase();
  if (Object.hasOwn(personnelCategories, id)) return id as PersonnelTabId;
}

function tabLabel(value: string) {
  const id = tabId(value);
  return id ? personnelCategories[id] : value;
}

function employeeLink(row: PersonnelHistoryRow) {
  const tab = tabId(row.tab);
  return '/admin/employees/' + encodeURIComponent(row.employeeId) + '/personnel' + (tab ? '?tab=' + tab : '');
}

export function PersonnelHistoryPage({ data, busy = false }: { data: Record<string, unknown>; busy?: boolean }) {
  const { rows = [], keyword = '', page = 1, hasNext = false } = data as PersonnelHistoryData;
  const [detail, setDetail] = useState<{ row: PersonnelHistoryRow; kind: DetailKind }>();
  const openFromCell = (kind: DetailKind) => ({ data: row, event }: SuppressKeyboardEventParams<PersonnelHistoryRow>) => {
    if (event.target instanceof HTMLButtonElement) return event.key === 'Enter' || event.key === ' ';
    if (event.key !== 'Enter' || !row || !(kind === 'changes' ? row.fields?.length : row.changeReason)) return false;
    event.preventDefault();
    setDetail({ row, kind });
    return true;
  };
  const pageLink = (number: number) => {
    const query = new URLSearchParams();
    if (keyword) query.set('q', keyword);
    query.set('page', String(number));
    return `${personnelHistoryPath}?${query}`;
  };
  const columns = [
    sheetColumn<PersonnelHistoryRow>({
      field: 'changedAt', headerName: '변경 시각', minWidth: 180,
      valueGetter: ({ data }) => data ? fmtDateTime(data.changedAt) : '',
    }, row => <time dateTime={row.changedAt}>{fmtDateTime(row.changedAt)}</time>),
    sheetColumn<PersonnelHistoryRow>({ field: 'employeeNumber', headerName: '사번', width: 102, minWidth: 88, flex: 0 }, row => row.employeeNumber),
    sheetColumn<PersonnelHistoryRow>({ field: 'employeeName', headerName: '대상 사원', minWidth: 120 },
      row => <a href={employeeLink(row)}>{row.employeeName}</a>),
    sheetColumn<PersonnelHistoryRow>({ field: 'tab', headerName: '정보 구분', minWidth: 108,
      valueGetter: ({ data }) => data && tabLabel(data.tab),
    }, row => tabLabel(row.tab)),
    sheetColumn<PersonnelHistoryRow>({ field: 'action', headerName: '변경 유형', width: 106, minWidth: 92, flex: 0,
      valueGetter: ({ data }) => data && actions[data.action],
    }, row => actions[row.action]),
    sheetColumn<PersonnelHistoryRow>({
      colId: 'field', headerName: comparisonColumns[0], minWidth: 136,
      valueGetter: ({ data }) => data && changeItemPreview(data),
      suppressKeyboardEvent: openFromCell('changes'),
    }, row => row.fields?.length
      ? <button type="button" className="t-personnel-history-detail-button" aria-haspopup="dialog"
          onClick={() => setDetail({ row, kind: 'changes' })}>{changeItemPreview(row)}</button>
      : '—'),
    sheetColumn<PersonnelHistoryRow>({
      colId: 'before', headerName: comparisonColumns[1], minWidth: 110,
      valueGetter: ({ data }) => data?.fields?.[0]?.before ?? '—',
    }, row => row.fields?.[0]?.before ?? '—'),
    sheetColumn<PersonnelHistoryRow>({
      colId: 'after', headerName: comparisonColumns[2], minWidth: 110,
      valueGetter: ({ data }) => data?.fields?.[0]?.after ?? '—',
    }, row => row.fields?.[0]?.after ?? '—'),
    sheetColumn<PersonnelHistoryRow>({ field: 'actorName', headerName: '처리자', minWidth: 120 }, row => row.actorName),
    sheetColumn<PersonnelHistoryRow>({
      field: 'changeReason', headerName: '입력 사유', minWidth: 200, flex: 2,
      suppressKeyboardEvent: openFromCell('reason'),
    }, row => row.changeReason
      ? <button type="button" className="t-personnel-history-detail-button" aria-haspopup="dialog"
          onClick={() => setDetail({ row, kind: 'reason' })}>{row.changeReason}</button>
      : '—'),
  ];
  return <>
    <PageHeader title={personnelHistoryTitle} />
    <section className="wl-section">
      <Form action={personnelHistoryPath} method="get" className="wl-querybar" role="search" aria-label="인사정보 변경 이력 검색">
        <Field label="사번 또는 이름" name="q" type="search" maxLength={120} value={keyword} disabled={busy} />
        <button type="submit" className="t-btn primary" disabled={busy}>조회</button>
      </Form>
      <div className="t-sheet-compact">
        <WorklogSheet label={personnelHistoryTitle} rows={rows} columns={columns} getRowId={rowId}
          emptyMessage={keyword ? '조회 조건에 맞는 인사정보 변경 이력이 없습니다.' : '등록된 인사정보 변경 이력이 없습니다.'}
          pagination={<nav className="actions pagination" aria-label="인사정보 변경 이력 페이지">
            {page > 1 && <a href={pageLink(page - 1)}>이전</a>}
            <span>{page}페이지</span>
            {hasNext && <a href={pageLink(page + 1)}>다음</a>}
          </nav>} />
      </div>
    </section>
    {detail && <Modal title={detail.row.employeeName + (detail.kind === 'changes' ? ' 변경 내역' : ' 입력 사유')}
      size={detail.kind === 'changes' ? 'm' : 's'} onClose={() => setDetail(undefined)}>
      {detail.kind === 'changes'
        ? <div className="t-sheet-compact t-personnel-history-changes">
          <table>
            <thead><tr>{comparisonColumns.map(label => <th key={label} scope="col">{label}</th>)}</tr></thead>
            <tbody>{detail.row.fields?.map(({ field, before, after }, index) => <tr key={index}>
              <th scope="row">{field}</th><td>{before ?? '—'}</td><td>{after ?? '—'}</td>
            </tr>)}</tbody>
          </table>
        </div>
        : <p className="t-personnel-history-reason-text">{detail.row.changeReason}</p>}
    </Modal>}
  </>;
}
