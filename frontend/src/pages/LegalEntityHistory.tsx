import { SectionHeader } from '../components/SectionHeader';
import { fmtDateTime } from '../ui';

interface LegalEntityHistoryRow {
  id: string;
  occurredAt: string;
  type: 'REGISTERED' | 'UPDATED';
  name: string;
  businessNumber: string | null;
  representativeName: string | null;
  actorName: string | null;
  reason: string;
}

export interface LegalEntityHistoryModel {
  rows: LegalEntityHistoryRow[];
  page: number;
  hasNext: boolean;
}

const historyPath = '/admin/legal-entity?historyPage=';

export function LegalEntityHistory({ history }: { history: LegalEntityHistoryModel }) {
  const { rows, page, hasNext } = history;
  return <section className="wl-section wl-legal-history" aria-label="법인 히스토리">
    <SectionHeader title="법인 히스토리" />
    <div className="table-scroll t-sheet-compact" role="region" aria-label="법인 변경 이력 표" tabIndex={0}>
      <table>
        <thead><tr>
          <th scope="col">변경 일시</th><th scope="col">구분</th><th scope="col">법인명</th>
          <th scope="col">사업자등록번호</th><th scope="col">대표자명</th><th scope="col">변경자</th><th scope="col">변경 사유</th>
        </tr></thead>
        <tbody>
          {rows.map(row => <tr key={row.id}>
            <td><time dateTime={row.occurredAt}>{fmtDateTime(row.occurredAt)}</time></td>
            <td>{row.type === 'REGISTERED' ? '등록' : '수정'}</td>
            <td>{row.name}</td>
            <td>{row.businessNumber ?? '—'}</td>
            <td>{row.representativeName ?? '—'}</td>
            <td>{row.actorName ?? '—'}</td>
            <td className="wl-legal-history-reason">{row.reason}</td>
          </tr>)}
          {rows.length === 0 && <tr><td colSpan={7} className="hint">
            {page === 1 ? '아직 법인 변경 이력이 없습니다.' : '이 페이지에 표시할 이력이 없습니다.'}
          </td></tr>}
        </tbody>
      </table>
    </div>
    {(page > 1 || hasNext) && <div className="w-sheet-footer">
      <div className="w-sheet-pager">
        <nav aria-label="법인 히스토리 페이지">
          {page > 1 && <a href={historyPath + (page - 1)}>이전</a>}
          <span aria-current="page">{page}페이지</span>
          {hasNext && <a href={historyPath + (page + 1)}>다음</a>}
        </nav>
      </div>
    </div>}
  </section>;
}
