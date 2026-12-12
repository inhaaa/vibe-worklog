export const closedCorrectionMessage = '마감된 월입니다. 마감을 재개한 후 수정해 주세요.';

export function correctionConfirmationError(presenceAsWork: boolean, breaksConfirmed: boolean) {
  return breaksConfirmed && !presenceAsWork ? '실제 휴게를 확인하려면 실제 근로도 함께 확인해 주세요.' : '';
}
