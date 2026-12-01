export const leavePartNames = {
  FULL: '종일 연차',
  AM: '오전 반차',
  PM: '오후 반차',
} as const;

export type LeavePart = keyof typeof leavePartNames;

export interface EffectiveLeave {
  leavePart?: LeavePart | null;
  companyLeaveName?: string | null;
}

export function calendarLeaveSummary(leaves: readonly EffectiveLeave[]) {
  const names = leaves.map(({ leavePart, companyLeaveName }) => {
    if (companyLeaveName) {
      const part = leavePart === 'AM' ? ' · 오전' : leavePart === 'PM' ? ' · 오후' : '';
      return companyLeaveName + part;
    }
    return leavePart === 'AM' || leavePart === 'PM' ? leavePartNames[leavePart] : '연차';
  });
  return [...new Set(names)].join(' · ');
}

export const outsideWorkNames: Record<string, string> = { FIELD: '외근', BUSINESS_TRIP: '출장', REMOTE: '재택' };

const otherRequests: Record<string, string> = {
  ATTENDANCE_CORRECTION: '출퇴근·휴게 정정',
  OVERTIME: '연장근무',
  CANCEL_OVERTIME: '연장근무 취소',
  OUTSIDE_WORK: '사외 근무',
  CANCEL_OUTSIDE_WORK: '사외 근무 취소',
};

/** 사외 출퇴근 기록 표시. 사외 근무 종류가 아니면 null. */
export const outsideRecordLabel = (kind?: string | null) =>
  kind && Object.hasOwn(outsideWorkNames, kind) ? `사외(${outsideWorkNames[kind]})` : null;

export function requestKindName(kind: string, part?: LeavePart | null, companyLeaveName?: string | null, outsideWorkKind?: string | null) {
  if ((kind === 'OUTSIDE_WORK' || kind === 'CANCEL_OUTSIDE_WORK') && outsideWorkKind && Object.hasOwn(outsideWorkNames, outsideWorkKind))
    return `${outsideWorkNames[outsideWorkKind]}(사외 근무)${kind === 'CANCEL_OUTSIDE_WORK' ? ' 취소' : ''}`;
  if (companyLeaveName && (kind === 'LEAVE_DAY' || kind === 'CANCEL_LEAVE')) {
    const unit = part === 'AM' || part === 'PM' ? ` · ${leavePartNames[part]}` : '';
    return `${companyLeaveName}${unit}${kind === 'CANCEL_LEAVE' ? ' 취소' : ''}`;
  }
  if (kind === 'LEAVE_DAY') return leavePartNames[part ?? 'FULL'];
  if (kind === 'CANCEL_LEAVE') return part === 'AM' || part === 'PM' ? `${leavePartNames[part]} 취소` : '연차 취소';
  return Object.hasOwn(otherRequests, kind) ? otherRequests[kind] : kind;
}

/** 같은 날 승인된 오전·오후가 모두 있으면 하루를 차지한다. 예전 신청에는 단위가 없다. */
export function combinedLeavePart(parts: (LeavePart | null | undefined)[]): LeavePart | null {
  if (parts.length === 0) return null;
  const first = parts[0] ?? 'FULL';
  return parts.every(part => (part ?? 'FULL') === first) ? first : 'FULL';
}
