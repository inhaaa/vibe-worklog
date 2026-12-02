import { describe, expect, it } from 'vitest';
import { requestStatus } from './requestStatus';

describe('공통 신청 상태', () => {
  it.each([
    ['PENDING', null, 'PENDING', '결재처리중', 'amber'],
    ['APPROVED', 'EFFECTIVE', 'APPROVED', '완료', 'green'],
    ['APPROVED', undefined, 'APPROVED', '완료', 'green'],
    ['REJECTED', 'NONE', 'REJECTED', '반려', 'red'],
    ['WITHDRAWN', 'NONE', 'WITHDRAWN', '철회', 'gray'],
    ['APPROVED', 'CANCELED', 'CANCELED', '취소 완료', 'gray'],
    ['APPROVED', 'SUPERSEDED', 'SUPERSEDED', '후속 정정으로 대체', 'gray'],
    ['PENDING', 'CANCELED', 'PENDING', '결재처리중', 'amber'],
    ['toString', 'FUTURE_EFFECT', 'toString', 'toString', 'gray'],
  ] as const)('저장 상태 %s 및 효력 %s를 처리한다', (status, effectStatus, code, label, tone) => {
    expect(requestStatus({ status, effectStatus })).toEqual({ code, label, tone });
  });
});
