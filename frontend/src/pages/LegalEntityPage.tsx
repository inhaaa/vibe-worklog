import { useState } from 'react';
import { PageHeader } from '../components/PageHeader';
import { SectionHeader } from '../components/SectionHeader';
import { ErrorNotice, Field, Form, FormTable, TextAreaField } from '../ui';

interface LegalEntity { name: string; businessNumber: string | null; representativeName: string | null; version: number }
export interface LegalEntityModel {
  name: string | null; businessNumber: string | null; representativeName: string | null; reason: string;
  commandId: string; expectedVersion: number | null; latest: LegalEntity | null; saved: boolean;
}

export function LegalEntityPage({ data }: { data: Record<string, unknown> }) {
  const m = data.legalEntity as LegalEntityModel;
  const latest = m.latest;
  const [version, setVersion] = useState(m.expectedVersion);
  const [command, setCommand] = useState(m.commandId);
  // 다른 담당자가 먼저 저장했으면 최신값을 확인한 뒤에만 같은 입력으로 다시 저장한다.
  const conflict = latest !== null && version !== latest.version;
  return <section className="wl-legal-management">
    <PageHeader title="법인관리" help="회사의 대표 법인 정보를 등록합니다." />
    <ErrorNotice message={data.error as string | undefined} />
    {m.saved && <p className="notice" role="status">법인 정보를 저장했습니다.</p>}
    {conflict && <section className="notice" aria-label="최신 법인 정보">
      <p>다른 변경이 반영되었습니다. 입력은 유지했습니다. 최신 저장 정보와 비교한 뒤 다시 저장하세요.</p>
      <dl>
        <dt>법인명</dt><dd>{latest.name}</dd>
        <dt>사업자등록번호</dt><dd>{latest.businessNumber ?? '미등록'}</dd>
        <dt>대표자명</dt><dd>{latest.representativeName ?? '미등록'}</dd>
      </dl>
      <button type="button" className="t-btn"
        onClick={() => { setVersion(latest.version); setCommand(crypto.randomUUID()); }}>최신 버전 확인 후 입력 유지</button>
    </section>}
    <section className="wl-section">
      <Form action="/admin/legal-entity">
        <SectionHeader title="대표 법인" actions={<button type="submit" className="t-btn primary" disabled={conflict}>저장</button>} />
        <input type="hidden" name="commandId" value={command} />
        {version != null && <input type="hidden" name="expectedVersion" value={version} />}
        <FormTable>
          <Field label="법인명" name="name" value={m.name} maxLength={120} required />
          <Field label="사업자등록번호" name="businessNumber" value={m.businessNumber} placeholder="000-00-00000" />
          <Field label="대표자명" name="representativeName" value={m.representativeName} maxLength={60} />
          <TextAreaField label="변경 사유" name="reason" value={m.reason} rows={3} maxLength={500} required />
        </FormTable>
      </Form>
    </section>
  </section>;
}
