type Tone = 'amber' | 'green' | 'red' | 'gray';

const statuses: Record<string, { label: string; tone: Tone }> = {
  PENDING: { label: '결재처리중', tone: 'amber' },
  APPROVED: { label: '완료', tone: 'green' },
  REJECTED: { label: '반려', tone: 'red' },
  WITHDRAWN: { label: '철회', tone: 'gray' },
  CANCELED: { label: '취소 완료', tone: 'gray' },
  SUPERSEDED: { label: '후속 정정으로 대체', tone: 'gray' },
};

export function requestStatus({ status, effectStatus }: { status: string; effectStatus?: string | null }) {
  const code = status === 'APPROVED' && (effectStatus === 'CANCELED' || effectStatus === 'SUPERSEDED')
    ? effectStatus : status;
  const display = Object.hasOwn(statuses, code) ? statuses[code] : { label: code, tone: 'gray' as const };
  return { code, ...display };
}
