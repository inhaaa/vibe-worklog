import { useState } from 'react';
import { PageHeader } from '../components/PageHeader';
import { Form, duration, fmtDateTime, fmtTime } from '../ui';
import type { WorkMode } from './selectiveSchedule';
import { calendarLeaveSummary, type EffectiveLeave } from './leavePart';
import './AttendancePeriodPage.css';

const attendance = '/me/attendance';
const scheduleBadges = {
  WORKDAY: { label: '근무일', kind: 'work' },
  HOLIDAY: { label: '휴일', kind: 'off' },
  NON_WORKDAY: { label: '휴일', kind: 'off' },
  NO_SCHEDULE: { label: '근무 일정 미배정', kind: 'unknown' },
  CALENDAR_UNKNOWN: { label: '캘린더 미확인', kind: 'unknown' },
  APPROVED_LEAVE: { label: '승인 휴가', kind: 'leave' },
  OUTSIDE_EMPLOYMENT: { label: '재직 기간 외', kind: 'unknown' },
};
const recordBadges = {
  NONE: { label: '기록 없음', className: 't-tag' },
  PRESENT: { label: '출퇴근 기록 있음', className: 't-tag green' },
  IN_PROGRESS: { label: '근무 중', className: 't-tag blue' },
  MISSING: { label: '출퇴근 누락', className: 't-tag amber' },
  INVALID: { label: '확인 필요', className: 't-tag amber' },
};

interface Row {
  workDate: string;
  scheduleKind: keyof typeof scheduleBadges;
  workMode?: WorkMode | null;
  startTime: string | null;
  endTime: string | null;
  inAt: string | null;
  outAt: string | null;
  recordStatus: keyof typeof recordBadges;
  corrected: boolean;
  pendingCorrection: boolean;
  workStatus: 'AVAILABLE' | 'PENDING' | 'STALE' | 'ABSENT';
  actualWorkMillis: number | null;
  correctionSuggested: boolean;
  attendanceLabel?: string | null;
  effectiveLeave?: EffectiveLeave[];
}

export interface AttendancePeriod {
  today: string;
  from: string;
  to: string;
  missingOnly: boolean;
  rows: Row[];
}

function periodLink(from: string, to: string, missingOnly: boolean) {
  const params = new URLSearchParams({ view: 'period', from, to });
  if (missingOnly) params.set('missingOnly', 'true');
  return `${attendance}?${params}`;
}

function shortcutEnd(start: string, period: 'day' | 'week' | 'month') {
  if (period === 'day') return start;
  const end = new Date(`${start}T00:00:00Z`);
  const day = end.getUTCDate();
  if (period === 'week') {
    end.setUTCDate(day + 6);
  } else {
    const nextMonthEnd = new Date(end);
    nextMonthEnd.setUTCMonth(end.getUTCMonth() + 2, 0);
    end.setUTCMonth(end.getUTCMonth() + 1, Math.min(day - 1, nextMonthEnd.getUTCDate()));
  }
  return end.toISOString().slice(0, 10);
}

/** 서버가 정한 근태 문구(정상·지각·조퇴·결근·미출근)를 기존 상태 태그 색으로 보인다. */
export function AttendanceTag({ label }: { label: string }) {
  return <span className={`t-tag ${label === '정상' ? 'green' : label.startsWith('결근') ? 'red' : 'amber'}`}>{label}</span>;
}

const clock = (value: string | null) => value ? fmtDateTime(value).slice(11) : '-';

function PlannedSchedule({ row }: { row: Row }) {
  const leaveName = calendarLeaveSummary(row.effectiveLeave ?? []);
  const badge = scheduleBadges[row.scheduleKind];
  const label = row.scheduleKind === 'WORKDAY' && row.workMode === 'SELECTIVE' ? '선택 가능' : badge.label;
  return <span className="t-tag" data-schedule-kind={leaveName ? 'leave' : badge.kind}>{leaveName || label}</span>;
}

function RecordStatus({ row, today }: { row: AttendancePeriod['rows'][number]; today: string }) {
  if (row.workDate > today) return '-';
  const { className, label } = recordBadges[row.recordStatus];
  if (!row.correctionSuggested) return <span className={className}>{label}</span>;
  return <a className={className} href={`/me/requests/apply?kind=ATTENDANCE_CORRECTION&date=${row.workDate}&year=${row.workDate.slice(0, 4)}`}
    aria-label={`${row.workDate} ${label} · 정정 신청`} title="출퇴근 정정 신청">{label}</a>;
}

export function AttendancePeriodFilter({ model, error }: {
  model: Pick<AttendancePeriod, 'today' | 'from' | 'to' | 'missingOnly'>; error?: string;
}) {
  const { from, to } = model;
  const [start, setStart] = useState(from);
  const [missingOnly, setMissingOnly] = useState(model.missingOnly);
  const validStart = start.length === 10;

  return <Form action={attendance} method="get" className="wl-querybar attendance-period-filter">
      <input type="hidden" name="view" value="period" />
      <div className="attendance-period-range">
        <label>시작일<input className="t-input" name="from" type="date" value={start} required
          onChange={event => setStart(event.currentTarget.value)}
          data-error-focus={error ? 'true' : undefined} aria-invalid={Boolean(error)} aria-describedby={error ? 'attendance-period-error' : undefined} /></label>
        <span aria-hidden="true">~</span>
        <label>종료일<input className="t-input" name="to" type="date" defaultValue={to} required
          aria-invalid={Boolean(error)} aria-describedby={error ? 'attendance-period-error' : undefined} /></label>
      </div>
      <div className="attendance-period-shortcuts">
        {([['day', '오늘'], ['week', '일주일'], ['month', '한달']] as const).map(([period, label]) =>
          <a key={period} className="t-btn" aria-disabled={!validStart || undefined}
            title={period === 'day' ? '입력한 시작일 하루 조회' : undefined}
            href={validStart ? periodLink(start, shortcutEnd(start, period), missingOnly) : undefined}>{label}</a>
        )}
      </div>
      <label className="attendance-period-toggle"><input type="checkbox" name="missingOnly" value="true" checked={missingOnly}
        onChange={event => setMissingOnly(event.currentTarget.checked)} />출퇴근 누락만</label>
      <div className="wl-querybar-actions">
        <button className="t-btn wl-query-submit">조회</button>
      </div>
    </Form>;
}

export function AttendancePeriodPage({ model, error, showHeader = true }: {
  model: AttendancePeriod; error?: string; showHeader?: boolean;
}) {
  const { today, from, to, missingOnly, rows } = model;
  return <section className="attendance-period">
    {showHeader && <PageHeader title="출퇴근 기록" actions={<a className="t-btn" href={attendance}>오늘 기록</a>} />}
    <AttendancePeriodFilter key={`${from}/${to}/${missingOnly}`} model={model} error={error} />
    {error ? <p id="attendance-period-error" className="notice" role="alert">{error}</p>
      : rows.length === 0 ? <p role="status">{missingOnly ? '선택한 기간에 출퇴근 누락이 없습니다.' : '선택한 기간에 출퇴근 기록이 없습니다.'}</p>
        : <div className="t-sheet-compact" role="region" aria-label="기간별 출퇴근 표" tabIndex={0}>
        <table aria-label="기간별 출퇴근 기록">
          <thead role="rowgroup"><tr role="row"><th scope="col" role="columnheader">날짜</th><th scope="col" role="columnheader">예정</th>
            <th scope="col" role="columnheader">예정 시작</th><th scope="col" role="columnheader">예정 종료</th>
            <th scope="col" role="columnheader">출근</th><th scope="col" role="columnheader">퇴근</th>
            <th scope="col" role="columnheader">상태</th><th scope="col" role="columnheader">정정 상태</th>
            <th scope="col" role="columnheader">실근로</th><th scope="col" role="columnheader">근태</th></tr></thead>
          <tbody role="rowgroup">{rows.map(row => <tr key={row.workDate} role="row">
            <th scope="row" role="rowheader"><a href={`${attendance}?date=${row.workDate}`}>{row.workDate}</a></th>
            <td role="cell" data-label="예정"><PlannedSchedule row={row} /></td>
            <td role="cell" data-label="예정 시작">{row.scheduleKind === 'WORKDAY' && row.startTime ? fmtTime(row.startTime) : '-'}</td>
            <td role="cell" data-label="예정 종료">{row.scheduleKind === 'WORKDAY' && row.endTime ? fmtTime(row.endTime) : '-'}</td>
            <td role="cell" data-label="출근">{clock(row.inAt)}</td>
            <td role="cell" data-label="퇴근">{clock(row.outAt)}</td>
            <td role="cell" data-label="상태" className="attendance-period-status">
              <RecordStatus row={row} today={today} />
            </td>
            <td role="cell" data-label="정정 상태" className="attendance-period-status">
              {!row.corrected && !row.pendingCorrection && '-'}
              {row.corrected && <span className="t-tag blue">정정 반영</span>}{row.pendingCorrection && <span className="t-tag amber">정정 대기</span>}
            </td>
            <td role="cell" data-label="실근로">{row.workStatus === 'PENDING' ? '확인 전'
              : row.workStatus === 'STALE' ? '- (재집계 필요)' : duration(row.actualWorkMillis)}</td>
            <td role="cell" data-label="근태">{row.attendanceLabel ? <AttendanceTag label={row.attendanceLabel} /> : '-'}</td>
          </tr>)}</tbody>
        </table>
        </div>}
  </section>;
}
