import { PageHeader } from '../components/PageHeader';
import { WorklogSheet, sheetColumn } from '../components/WorklogSheet';
import { ErrorNotice, Field, Form, SelectField, duration, fmtDateTime, fmtTime } from '../ui';
import { AttendanceTag } from './AttendancePeriodPage';
import './DailyWorkManagementPage.css';

const path = '/admin/attendance/daily';
type WorkStatus = 'NORMAL' | 'EXCEPTION' | 'IN_PROGRESS' | 'UNCONFIRMED' | 'NOT_JUDGED';

interface DailyWorkRow {
  employeeId: string;
  employeeNo: string;
  employeeName: string;
  organizationName: string | null;
  attendanceLabel: string;
  workStatus: WorkStatus;
  actualWorkMillis: number | null;
  effectiveIn: string | null;
  effectiveOut: string | null;
}

export interface DailyWorkManagementModel {
  date: string;
  latestDate: string;
  organizationId: string | null;
  options: { id: string; code: string; name: string }[];
  q: string;
  page: number;
  hasNext: boolean;
  rows: DailyWorkRow[];
  error: string | null;
}

function pageHref(model: DailyWorkManagementModel, page: number) {
  const { date, organizationId, q } = model;
  const query = new URLSearchParams({ date });
  if (organizationId) query.set('organizationId', organizationId);
  query.set('q', q);
  query.set('page', String(page));
  return path + '?' + query;
}

function editHref(employeeId: string, date: string) {
  return '/admin/requests/exceptions/new?' + new URLSearchParams({ employeeId, date });
}

function clockColumn(field: 'effectiveIn' | 'effectiveOut', headerName: string, date: string) {
  function shown(value?: string | null) {
    const [day, time] = fmtDateTime(value).split(' ');
    if (!time?.includes(':')) return '-';
    return day === date ? fmtTime(time) : day.slice(5) + ' ' + fmtTime(time);
  }
  return sheetColumn<DailyWorkRow>({
    field, headerName, minWidth: 108, cellClass: 'w-sheet-center',
    valueFormatter: ({ value }) => shown(value),
    filterValueGetter: ({ data }) => shown(data?.[field]),
    getQuickFilterText: ({ value }) => shown(value),
  }, row => <a className="daily-time-link" href={editHref(row.employeeId, date)} aria-haspopup="dialog"
    aria-label={row.employeeName + ' ' + headerName + ' ' + shown(row[field]) + ' 수정'}>{shown(row[field])}</a>);
}

function shownDuration(value?: number | null) {
  return duration(value).replace(/:\d{2}$/, '');
}

function completedAttendance(row?: DailyWorkRow) {
  if (!row || row.actualWorkMillis == null) return null;
  if (row.workStatus === 'NORMAL' || row.workStatus === 'EXCEPTION') return row.attendanceLabel;
  if (row.workStatus === 'NOT_JUDGED' && (row.attendanceLabel === '승인 휴가' || row.attendanceLabel === '휴일')) {
    return row.attendanceLabel;
  }
  return null;
}

export function DailyWorkManagementPage({ model: m }: { model: DailyWorkManagementModel }) {
  return <>
    <PageHeader title="일근무관리" />
    <Form action={path} method="get" className="wl-querybar daily-work-filters">
      <div><Field label="근무일" name="date" type="date" value={m.date} max={m.latestDate} required /></div>
      <div><SelectField label="근무일 당시 소속" name="organizationId" value={m.organizationId}>
        <option value="">전체 조직</option>
        {m.options.map(org => <option key={org.id} value={org.id}>{org.code} · {org.name}</option>)}
      </SelectField></div>
      <div><Field label="사번 또는 이름" name="q" value={m.q} maxLength={100} /></div>
      <div className="wl-querybar-actions"><button type="submit" className="t-btn wl-query-submit">조회</button></div>
    </Form>
    <ErrorNotice message={m.error} />
    {!m.error && <WorklogSheet label="일근무현황" title="일근무현황" rows={m.rows}
      rowNumberOffset={m.page * 50} getRowId={row => row.employeeId}
      emptyMessage="조회된 사원이 없습니다."
      pagination={(m.page > 0 || m.hasNext) && <nav className="actions pagination" aria-label="목록 페이지">
        {m.page > 0 && <a href={pageHref(m, m.page - 1)}>이전</a>}
        <span>{m.page + 1}페이지</span>
        {m.hasNext && <a href={pageHref(m, m.page + 1)}>다음</a>}
      </nav>}
      columns={[
        { field: 'employeeNo', headerName: '사번', width: 104, minWidth: 90, flex: 0, pinned: 'left' },
        { field: 'employeeName', headerName: '이름', minWidth: 104 },
        { field: 'organizationName', headerName: '소속', minWidth: 125, valueGetter: ({ data }) => data?.organizationName ?? '소속 미등록' },
        sheetColumn<DailyWorkRow>({ field: 'attendanceLabel', headerName: '근태', minWidth: 135,
          valueGetter: ({ data }) => completedAttendance(data) }, row => {
          const label = completedAttendance(row);
          return label && row.workStatus !== 'NOT_JUDGED' ? <AttendanceTag label={label} /> : label;
        }),
        { field: 'actualWorkMillis', headerName: '근무시간', minWidth: 96, cellClass: 'w-sheet-number',
          valueFormatter: ({ value }) => shownDuration(value), filterValueGetter: ({ data }) => shownDuration(data?.actualWorkMillis),
          getQuickFilterText: ({ value }) => shownDuration(value) },
        clockColumn('effectiveIn', '출근시간', m.date),
        clockColumn('effectiveOut', '퇴근시간', m.date),
        { colId: 'workStatus', headerName: '정상여부', minWidth: 100, cellClass: 'w-sheet-center',
          valueGetter: ({ data }) => {
            const exception = data?.workStatus === 'EXCEPTION' ? completedAttendance(data) : null;
            return exception?.replace(/(지각|조퇴) \d+분/g, '$1') ?? '정상';
          } },
        sheetColumn<DailyWorkRow>({ colId: 'edit', headerName: '수정', width: 78, minWidth: 72, flex: 0,
          cellClass: 'w-sheet-center', sortable: false, filter: false }, row =>
          <a className="t-btn daily-edit" href={editHref(row.employeeId, m.date)} aria-haspopup="dialog"
            title="출퇴근·휴게 수정" aria-label={row.employeeName + ' 일근무 수정'}>수정</a>),
      ]}
    />}
  </>;
}
