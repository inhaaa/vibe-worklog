import { useId, useRef, useState } from 'react';
import { PageHeader } from '../components/PageHeader';
import { SectionHeader } from '../components/SectionHeader';
import { ErrorNotice, Field, Form, FormTable, TextAreaField } from '../ui';
import { LegalEntityHistory, type LegalEntityHistoryModel } from './LegalEntityHistory';

interface LegalEntity { name: string; businessNumber: string | null; representativeName: string | null; version: number }
export interface LegalEntityModel {
  name: string | null; businessNumber: string | null; representativeName: string | null; reason: string;
  commandId: string; expectedVersion: number | null; latest: LegalEntity | null; saved: boolean;
  history: LegalEntityHistoryModel;
}

export function LegalEntityPage({ data, busy = false }: { data: Record<string, unknown>; busy?: boolean }) {
  const m = data.legalEntity as LegalEntityModel;
  const error = data.error as string | undefined;
  const latest = m.latest;
  const headingId = useId();
  const formId = useId();
  const editButton = useRef<HTMLButtonElement>(null);
  const [open, setOpen] = useState(Boolean(error));
  const [failedDraft, setFailedDraft] = useState(Boolean(error));
  const [version, setVersion] = useState(m.expectedVersion);
  const [command, setCommand] = useState(m.commandId);
  const conflict = latest !== null && version !== latest.version;
  const draft = failedDraft ? m : latest;

  function closeEditor() {
    setOpen(false);
    setFailedDraft(false);
    editButton.current?.focus();
  }

  function toggleEditor() {
    if (open) {
      closeEditor();
      return;
    }
    setVersion(latest?.version ?? null);
    setCommand(error ? crypto.randomUUID() : m.commandId);
    setOpen(true);
  }

  return <section className="wl-legal-management">
    <PageHeader title="법인관리" help="현재 대표 법인과 변경 이력을 확인합니다." />
    {m.saved && <p className="notice" role="status">법인 정보를 저장했습니다.</p>}
    <section className="wl-section" aria-labelledby={headingId}>
      <SectionHeader title={<span id={headingId}>현재 등록된 법인</span>} actions={
        <button type="button" ref={editButton} className="t-btn" aria-expanded={open} aria-controls={formId}
          disabled={busy} onClick={toggleEditor}>{latest ? '수정' : '등록'}</button>
      } />
      {latest ? <div className="t-sheet-compact" role="group" aria-label="현재 법인 정보" tabIndex={0}>
        <table className="t-table">
          <thead><tr><th scope="col">법인명</th><th scope="col">사업자등록번호</th><th scope="col">대표자명</th></tr></thead>
          <tbody><tr><td>{latest.name}</td><td>{latest.businessNumber ?? '미등록'}</td><td>{latest.representativeName ?? '미등록'}</td></tr></tbody>
        </table>
      </div> : <p className="hint">등록된 법인이 없습니다.</p>}
      <div id={formId} className="wl-legal-editor" hidden={!open}>
        {open && <>
          <ErrorNotice message={failedDraft ? error : undefined} />
          {conflict && <section className="notice" aria-label="최신 법인 정보">
            <p>위 표에 최신 저장 정보를 표시했습니다. 입력은 유지했습니다. 비교한 뒤 다시 저장하세요.</p>
            <button type="button" className="t-btn" disabled={busy}
              onClick={() => { setVersion(latest.version); setCommand(crypto.randomUUID()); }}>최신 버전 확인 후 입력 유지</button>
          </section>}
          <Form action="/admin/legal-entity" className="wl-form">
            <input type="hidden" name="commandId" value={command} />
            {version != null && <input type="hidden" name="expectedVersion" value={version} />}
            <FormTable>
              <Field label="법인명" name="name" value={draft?.name} maxLength={120} required autoFocus={!failedDraft} />
              <Field label="사업자등록번호" name="businessNumber" value={draft?.businessNumber} placeholder="000-00-00000" />
              <Field label="대표자명" name="representativeName" value={draft?.representativeName} maxLength={60} />
              <TextAreaField label="변경 사유" name="reason" value={failedDraft ? m.reason : ''} rows={3} maxLength={500} required />
            </FormTable>
            <div className="wl-form-actions">
              <button type="button" className="t-btn" disabled={busy} onClick={closeEditor}>취소</button>
              <button type="submit" className="t-btn primary" disabled={conflict || busy}>저장</button>
            </div>
          </Form>
        </>}
      </div>
    </section>
    <LegalEntityHistory history={m.history} />
  </section>;
}
