// @vitest-environment jsdom
import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { InlineRequestApproval, RequestApprovalPreview } from './RequestApprovalPreview';
import type { ApprovalPreview } from './AnnualRequestTypes';

const approval: ApprovalPreview = {
  source: 'FORM', routeName: '팀·실 결재', approverName: '김팀장', eligible: true, message: null,
  formName: '휴가 신청서', formCode: 'L01', basisDate: '2026-12-01', routeToken: '합성-확인값',
  steps: [
    { stepNumber: 1, role: '팀장', approverName: '김팀장', organizationName: '제품팀' },
    { stepNumber: 2, role: '실장', approverName: '이실장', organizationName: '제품실' },
  ],
};
const applicant = { name: '합성 직원', organization: '제품팀' };

afterEach(cleanup);

it('결재선이 없으면 배정 안내 한 문장만 보여 준다', () => {
  const message = '유효한 결재선 또는 지정 승인자가 필요합니다. 담당자에게 배정을 요청해 주세요.';
  render(<RequestApprovalPreview applicant={applicant} approval={{ ...approval, approverName: null, eligible: false, message, steps: [] }} />);
  expect(screen.getByRole('status').textContent).toBe(message);
  expect(screen.queryByRole('list', { name: '결재란' })).toBeNull();
  expect(screen.queryByText(/미지정|확인 필요|휴가 신청서/)).toBeNull();
});

it('기안자와 실제 결재 단계 순서를 표시하고 미리보기 확인은 한 곳에 표시한다', () => {
  render(<RequestApprovalPreview approval={approval} applicant={applicant} checked />);
  const stages = screen.getByRole('list', { name: '결재란' });
  const metadata = screen.getByText(/휴가 신청서.*결재 기준일 2026-12-01/);
  expect(metadata.textContent).not.toContain('L01');
  expect(metadata.compareDocumentPosition(stages) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(within(stages).getAllByRole('listitem').map(step => step.querySelector('strong')?.textContent)).toEqual(['합성 직원', '김팀장', '이실장']);
  expect(within(stages).getAllByRole('listitem').map(step => step.querySelector('.wl-stamp-role')?.textContent)).toEqual(['기안', '팀장', '실장']);
  expect(screen.getByRole('status').textContent).toBe('미리보기 확인');
  expect(screen.getAllByText('미리보기 확인')).toHaveLength(1);
});

it('단일 지정 결재자와 제출에 쓰는 확인값을 보존한다', () => {
  const { container } = render(<form><InlineRequestApproval approval={{ ...approval, source: 'LEGACY', formName: null, steps: [] }} /></form>);
  expect(within(screen.getByRole('list', { name: '결재란' })).getByText('김팀장')).toBeTruthy();
  expect(new FormData(container.querySelector('form')!).get('routeToken')).toBe('합성-확인값');
});
