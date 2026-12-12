import { ErrorNotice, Field, Form, SelectField } from '../ui';
import { PageHeader } from '../components/PageHeader';
import { WorklogSheet, sheetColumn } from '../components/WorklogSheet';
import { CompanyAttendanceViews } from './CompanyAttendanceNavigation';

const statuses = { ALL: '전체', NEAR: '임박', OVER: '52시간 초과' } as const;

interface WeeklyRow {
  employeeId: string; employeeNo: string; employeeName: string; weekStart: string; weekEnd: string;
  actualMillis: number; approvedOvertimeMillis: number; unknownDays: number; status: 'OVER' | 'NEAR';
}

export interface WeeklyHours { month: string; status: keyof typeof statuses; rows: WeeklyRow[]; truncated: boolean; error: string | null }

const hours = (millis: number) => {
  const minutes = Math.round(millis / 60000), h = Math.floor(minutes / 60), m = minutes % 60;
  return h && m ? `${h}시간 ${m}분` : h ? `${h}시간` : `${m}분`;
};

export function WeeklyHoursPage({ model: m }: { model: WeeklyHours }) {
  return <>
    <PageHeader title="회사 근무현황" />
    <CompanyAttendanceViews active="weekly-hours" />
    <Form action="/company/attendance" method="get" className="wl-querybar">
      <input type="hidden" name="view" value="weekly-hours" />
      <Field label="조회 월" name="month" type="month" value={m.month} required />
      <SelectField label="상태" name="status" value={m.status}>
        {Object.entries(statuses).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </SelectField>
      <div className="wl-querybar-actions"><button type="submit" className="t-btn wl-query-submit">조회</button></div>
    </Form>
    <ErrorNotice message={m.error} />
    {!m.error && <section className="wl-section">
      <p className="t-subtle">실근로 합계가 48시간 이상인 주를 보여 줍니다. 확인 전 일수가 있으면 확인된 날만의 합계입니다.{m.truncated && ' · 1000건까지 표시'}</p>
      <WorklogSheet
        label="주 52시간 점검 목록"
        title={`${m.month} 주 52시간`}
        rows={m.rows}
        rowNumberOffset={0}
        getRowId={(row) => row.employeeId + row.weekStart}
        scope="all"
        emptyMessage={m.status === 'ALL' ? '48시간 이상 근무한 주가 없습니다.' : `${statuses[m.status]}에 해당하는 주가 없습니다.`}
        columns={[
          { colId: 'employeeNo', headerName: '사번', valueGetter: ({ data }) => data?.employeeNo, minWidth: 110, pinned: 'left' },
          { colId: 'employeeName', headerName: '이름', valueGetter: ({ data }) => data?.employeeName, minWidth: 120 },
          sheetColumn<WeeklyRow>({ colId: 'weekStart', headerName: '시작일', valueGetter: ({ data }) => data?.weekStart, minWidth: 122 },
            (row) => <a href={'/company/attendance?' + new URLSearchParams({ employeeId: row.employeeId, month: m.month })}>
              {row.weekStart}</a>),
          { field: 'weekEnd', headerName: '종료일', minWidth: 122 },
          { colId: 'actual', headerName: '실근로 합계', valueGetter: ({ data }) => data && hours(data.actualMillis), minWidth: 130 },
          { colId: 'overtime', headerName: '인정 연장', valueGetter: ({ data }) => data && hours(data.approvedOvertimeMillis), minWidth: 120 },
          sheetColumn<WeeklyRow>({ colId: 'status', headerName: '상태', valueGetter: ({ data }) => data && statuses[data.status], minWidth: 120 },
            (row) => <span className={`t-tag ${row.status === 'OVER' ? 'red' : 'amber'}`}>{statuses[row.status]}</span>),
          { colId: 'unknown', headerName: '확인 전', valueGetter: ({ data }) => data?.unknownDays ? `${data.unknownDays}일` : '-', minWidth: 100 },
        ]}
      />
    </section>}
  </>;
}
