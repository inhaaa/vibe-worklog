import { useId } from 'react';
import './RequestApplication.css';

export const applicationNames = {
  LEAVE_DAY: '휴가',
  ATTENDANCE_CORRECTION: '출퇴근 정정',
  OVERTIME: '연장근무',
  OUTSIDE_WORK: '사외 근무',
} as const;
export type ApplicationKind = keyof typeof applicationNames;
export const applicationDescriptions: Record<ApplicationKind, string> = {
  LEAVE_DAY: '연차·회사 휴가 신청',
  ATTENDANCE_CORRECTION: '출퇴근 누락·시각 정정',
  OVERTIME: '출근 전·퇴근 후 연장 신청',
  OUTSIDE_WORK: '외근·출장·재택 신청',
};

export function isApplicationKind(value: unknown): value is ApplicationKind {
  return typeof value === 'string' && Object.hasOwn(applicationNames, value);
}

export function requestFormHref(kind: ApplicationKind, year?: number) {
  if (kind === 'OVERTIME') return '/me/overtime';
  if (kind === 'OUTSIDE_WORK') return '/me/outside-work';
  const params = new URLSearchParams({ kind });
  if (year != null) params.set('year', String(year));
  return '/me/requests/new?' + params;
}

const iconPaths: Record<ApplicationKind, string> = {
  LEAVE_DAY: 'M5 5h14v16H5zM8 3v4m8-4v4M5 10h14m-10 5 2 2 4-4',
  ATTENDANCE_CORRECTION: 'M4 12a8 8 0 1 1 2.3 5.7M4 7v5h5m3-4v4l3 2',
  OVERTIME: 'M12 4a8 8 0 1 0 8 8m-8-4v4l3 2m2-8h6m-3-3v6',
  OUTSIDE_WORK: 'M19 10c0 5-7 10-7 10s-7-5-7-10a7 7 0 1 1 14 0Zm-7-2a2 2 0 1 0 0 4 2 2 0 1 0 0-4Z',
};

export function ApplicationIcon({ kind }: { kind: ApplicationKind }) {
  return <svg aria-hidden="true" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round"><path d={iconPaths[kind]}/></svg>;
}

export function ApplicationCards({ current, year, direct = false }: { current?: ApplicationKind; year?: number; direct?: boolean }) {
  const id = useId();
  return <nav className="t-application-cards" aria-label="신청 유형">{(Object.keys(applicationNames) as ApplicationKind[]).map(kind => {
    if (direct && kind === current) return null;
    const href = direct ? requestFormHref(kind,year) : `/me/requests/apply?${new URLSearchParams({ kind, year: String(year) })}`;
    const description = `${id}-${kind}`;
    return <a key={kind} href={href} data-application-kind={kind} aria-current={kind === current ? 'page' : undefined}
      aria-label={applicationNames[kind]} aria-describedby={description}>
      <span className="t-application-icon"><ApplicationIcon kind={kind}/></span>
      <span className="t-application-copy"><strong>{applicationNames[kind]}</strong><small id={description}>{applicationDescriptions[kind]}</small></span>
    </a>;
  })}</nav>;
}

export function RequestTypeChange({ current }: { current: ApplicationKind }) {
  return <details className="t-application-switch"><summary>유형 변경</summary><ApplicationCards current={current} direct/></details>;
}
