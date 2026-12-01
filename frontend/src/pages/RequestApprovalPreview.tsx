import { ApprovalStamps, type ApprovalStep } from '../components/ApprovalStamps';
import type { ApprovalPreview } from './AnnualRequestTypes';

export function RequestApprovalPreview({ approval, applicant, checked }: {
  approval: ApprovalPreview;
  applicant?: {name: string; organization: string | null};
  checked?: boolean;
}) {
  const stages: ApprovalStep[] = approval.steps?.length ? approval.steps.map(step => ({
    role: step.role, name: step.approverName, detail: step.organizationName,
  })) : approval.approverName ? [{ role: '결재', name: approval.approverName }] : [];
  if (!approval.eligible || !stages.length) return <p className="wl-approval-note wl-approval-warning" role="status">
    {approval.message || '결재선이 지정되지 않았습니다. 담당자에게 문의해 주세요.'}
  </p>;

  const caption = [approval.formName || approval.routeName, approval.basisDate && `결재 기준일 ${approval.basisDate}`].filter(Boolean).join(' · ');
  return <div className="wl-approval wl-approval-preview">
    {(caption || checked) && <div className="wl-approval-heading">
      {caption && <p className="wl-approval-note">{caption}</p>}
      {checked && <p className="wl-approval-checked" role="status">미리보기 확인</p>}
    </div>}
    <ApprovalStamps steps={applicant ? [{ role: '기안', name: applicant.name, detail: applicant.organization, state: '작성 중' }, ...stages] : stages}/>
  </div>;
}

export function InlineRequestApproval({approval}: {approval?: ApprovalPreview}) {
  return approval && <section aria-label="신청서 결재선">
    <h3>결재선</h3>
    <RequestApprovalPreview approval={approval}/>
    {approval.routeToken && <input type="hidden" name="routeToken" value={approval.routeToken}/>}
  </section>;
}
