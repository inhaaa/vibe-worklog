import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { PageProps } from '../types';
import { ErrorNotice, Field, Form, SelectField, TextAreaField, fmtDate, fmtDateTime, FormTable } from '../ui';
import type { Employee, Organization } from './AdminTypes';
import { ApprovalUnitsPage, OrganizationChartPage, OrganizationWorkspacePage } from './OrganizationWorkspace';
import type { OrganizationWorkspaceModel } from './OrganizationWorkspace';
import { WorklogSheet, sheetColumn } from '../components/WorklogSheet';
import { PageHeader } from '../components/PageHeader';
import { Modal } from '../components/Modal';
import { OrganizationHeadChart, OrganizationHeadOverview, chartPath } from './OrganizationHeadChart';
import type { HeadChartData, HeadCommand, HeadOverview, HeadPreview } from './OrganizationHeadChart';
import { AdminPersonnelEditor } from './AdminPersonnelPage';
import type { PersonnelTabId } from './AdminPersonnelPage';
import { PersonnelCategorySheet, personnelCategories } from './PersonnelCategorySheet';
import type { BasicVersions, CategoryRecord, PersonnelCodeOptions } from './PersonnelCategorySheet';

interface SheetPageModel {
  q: string; page: number; hasNext: boolean; options: Organization[];
  employeeSheet?: { latestRows: Employee[] };
  organizationId?: string | null; status?: string; error?: string | null;
  employeeOrganizations?: Record<string, string>;
  employeeContext?: Record<string, { organizationName: string | null }>;
  personnelBasics?: Record<string, { onboardingId?: string | null }>;
  personnelAsOf?: string;
  personnelCategory?: PersonnelTabId;
  personnelCategoryRows?: CategoryRecord[];
  personnelCategoryVersions?: Record<string, number>;
  personnelBasicVersions?: Record<string, BasicVersions>;
  personnelCodeOptions?: PersonnelCodeOptions;
  publicDemo?: boolean;
}

function queryHref(path: string, values: Record<string, string | number | null | undefined>) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) if (value != null) params.set(key, String(value));
  return `${path}?${params}`;
}

function EmployeeSheetPage({ model: m, employees, busy = false, reload }: {
  model: SheetPageModel; employees: Employee[]; busy?: boolean; reload: () => void;
}) {
  const [exporting, setExporting] = useState(false);
  const [employeeExportSelection, setEmployeeExportSelection] = useState(new Set<string>());
  const [employeesDirty, setEmployeesDirty] = useState(false);
  const [personnelTarget, setPersonnelTarget] = useState<{ id: string; name: string; tab: PersonnelTabId; recordId?: string | null }>();
  const [personnelDirty, setPersonnelDirty] = useState(false);
  const [personnelBusy, setPersonnelBusy] = useState(false);
  const personnelSaved = useRef(false);
  const path = '/admin/employees/bulk-edit';
  const category = m.personnelCategory ?? 'basic';
  const exportIds = Array.from(employeeExportSelection);

  useEffect(() => {
    if (personnelTarget || !personnelSaved.current) return;
    personnelSaved.current = false;
    reload();
  }, [personnelTarget, reload]);

  function openPersonnel(row: Employee, recordId?: string | null) {
    if (busy || employeesDirty) return;
    setPersonnelDirty(false);
    setPersonnelBusy(false);
    setPersonnelTarget({ id: row.id, name: row.displayName, tab: category === 'basic' ? 'appointments' : category, recordId });
  }
  function closePersonnel() {
    if (personnelBusy || (personnelDirty && !window.confirm('저장하지 않은 변경이 있습니다. 입력을 버리고 닫을까요?'))) return;
    setPersonnelTarget(undefined);
  }
  const values = { q: m.q, organizationId: m.organizationId, category: category === 'basic' ? null : category };
  const pagination = <nav className="actions pagination" aria-label="사원 페이지">
    <span>{m.page + 1}페이지 · 조회 {employees.length}행</span>
    {m.page > 0 && <a href={queryHref(path, { ...values, page: m.page - 1 })}>이전</a>}
    {m.hasNext && <a href={queryHref(path, { ...values, page: m.page + 1 })}>다음</a>}
  </nav>;
  const organizationNames = Object.fromEntries(employees.map(({ id }) => [
    id, m.employeeContext?.[id]?.organizationName ?? m.employeeOrganizations?.[id] ?? '미배정',
  ]));
  const onboardingIds = Object.fromEntries(Object.entries(m.personnelBasics ?? {}).flatMap(([id, row]) =>
    row.onboardingId ? [[id, row.onboardingId] as const] : []));
  return <section className="t-org-sheet">
    <PageHeader title="인사정보 일괄관리" help={<>
      <p>여러 행을 편집하고 한 번에 저장하세요.</p>
      <p>한 번에 최대 50행을 저장합니다. 저장 전까지 서버 자료는 바뀌지 않습니다.</p>
      {category === 'basic' && <p>퇴사일 당일까지 재직 기간에 포함합니다.</p>}
    </>} actions={<>
      <a className="t-btn" href="/admin/employees/hiring">채용자 등록</a>
      {!m.publicDemo && <button className="t-btn" type="button" onClick={() => setExporting(true)}>인사기본 Excel</button>}
    </>} />
    <section className="wl-section">
      {m.personnelAsOf && <p className="t-muted">조회 기준일 {m.personnelAsOf}</p>}
      <ErrorNotice message={m.error} />
      <form action={path} method="get" className="wl-querybar" role="search" aria-label="사원 검색">
        <label htmlFor="sheet-q">사원 검색</label><input id="sheet-q" className="t-input" name="q" type="search" defaultValue={m.q} maxLength={120} placeholder="사번 또는 이름" />
        <label className="t-sr-only" htmlFor="sheet-org">현재 소속</label><select id="sheet-org" className="t-select" name="organizationId" defaultValue={m.organizationId ?? ''}><option value="">전체 소속</option>{m.options.map(option => <option key={option.id} value={option.id}>{option.name}</option>)}</select>
        <label htmlFor="sheet-category">정보 구분</label>
        <select id="sheet-category" className="t-select" name="category" value={category}
          onChange={event => event.currentTarget.form?.requestSubmit()}>
          {Object.entries(personnelCategories).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
        <div className="wl-querybar-actions"><a className="t-btn wl-query-reset" href={path}>초기화</a><button className="t-btn wl-query-submit" type="submit">조회</button></div>
      </form>
      <PersonnelCategorySheet category={category}
        employees={employees}
        records={m.personnelCategoryRows ?? []} pagination={pagination} publicDemo={m.publicDemo} busy={busy}
        versions={m.personnelCategoryVersions} today={m.personnelAsOf} reload={reload}
        basicContext={{ versions: m.personnelBasicVersions, codeOptions: m.personnelCodeOptions, organizationNames, onboardingIds,
          exportSelection: m.publicDemo ? undefined : setEmployeeExportSelection, onDirtyChange: setEmployeesDirty }}
        onOpen={openPersonnel} />
    </section>
    {personnelTarget && <Modal title={personnelTarget.name + ' ' + personnelCategories[personnelTarget.tab]}
      onClose={closePersonnel} busy={personnelBusy} size="m" footer={false}>
      <AdminPersonnelEditor employeeId={personnelTarget.id} initialTab={personnelTarget.tab}
        fixedTab={personnelTarget.tab !== 'basic'} initialRecordId={personnelTarget.recordId ?? undefined}
        onDirtyChange={setPersonnelDirty} onBusyChange={setPersonnelBusy}
        onSaved={() => { personnelSaved.current = true; }} />
    </Modal>}
    {exporting && <Modal title="인사기본 Excel" size="s" onClose={() => setExporting(false)}>
      {employeesDirty ? <p>먼저 시트의 변경 사항을 저장하거나 취소하세요.</p> : <>
        <p>저장된 사원 정보만 다운로드합니다.</p>
        <Form action="/admin/employees/exports" data-native-submit="true">
          <input type="hidden" name="scope" value="SELECTED" />
          {exportIds.map(id => <input key={id} type="hidden" name="employeeIds" value={id} />)}
          <button className="t-btn" type="submit" disabled={!exportIds.length}>선택한 사원 다운로드</button>
        </Form>
        <Form action="/admin/employees/exports" data-native-submit="true">
          <input type="hidden" name="scope" value="FILTERED" />
          <input type="hidden" name="q" value={m.q} />
          <input type="hidden" name="organizationId" value={m.organizationId ?? ''} />
          <input type="hidden" name="status" value={m.status ?? 'all'} />
          <p>현재 조회 조건에 맞는 모든 페이지의 사원, 최대 1,000행을 포함합니다.</p>
          <label><input type="checkbox" required /> 전체 다운로드 범위를 확인했습니다.</label>
          <button className="t-btn" type="submit">현재 조회 조건 전체 다운로드</button>
        </Form>
      </>}
    </Modal>}
  </section>;
}

interface HeadForm { organizationId: string | null; employeeId: string | null; validFrom: string; expectedVersion: number | null; reason: string; commandId: string }
interface OrganizationHeads {
  asOf: string; today: string; organizationId: string | null; organizations: Organization[];
  candidates: { id: string; employeeNo: string; employeeName: string; joinedOn: string; leftOn: string | null }[];
  history: { id: string; organizationId: string; employeeId: string; employeeNo: string; employeeName: string; validFrom: string; validTo: string | null; supersededAt: string | null; reason: string; version: number; eligible: boolean; approverEligible: boolean }[];
  form: HeadForm;
}
interface OrganizationNode extends Organization {
  headEmployeeNo: string | null; headEmployeeName: string | null; headEligible: boolean; headApproverEligible: boolean;
}
interface CompanyOrganizations {
  asOf: string; today: string; organizationId: string | null; q: string; page: number; hasNext: boolean;
  organizations: OrganizationNode[]; selectedOrganization: OrganizationNode | null;
  employees: { id: string; employeeNo: string; employeeName: string; organizationName: string | null }[];
}
function HeadStatus({ name, eligible, approverEligible }: { name: string | null; eligible: boolean; approverEligible: boolean }) {
  if (!name) return <span className="t-subtle">조직장 미배정</span>;
  return <span className="t-head-status"><span>{name}{eligible ? '' : ' · 재지정 필요'}</span>{!approverEligible && <small className="t-subtle">결재 자격 없음</small>}</span>;
}
function HeadCommandFields({ form }: { form: HeadForm }) {
  return <><input type="hidden" name="commandId" value={form.commandId} /><input type="hidden" name="organizationId" value={form.organizationId ?? ''} /><input type="hidden" name="expectedVersion" value={form.expectedVersion ?? ''} /></>;
}
function OrganizationHeadsPage({ model: m, error }: { model: OrganizationHeads; error?: string | null }) {
  const selected = m.organizations.find(organization => organization.id === m.organizationId);
  const missing = m.form.employeeId && !m.candidates.some(employee => employee.id === m.form.employeeId);
  type Head = OrganizationHeads['history'][number];
  const assignmentStatus = (head: Head) => head.supersededAt ? '교체 이력'
    : head.validTo && head.validTo <= m.today ? '종료' : head.validFrom > m.today ? '예정' : '현재 배정';
  const columns = [
    sheetColumn<Head>({ field: 'employeeName', headerName: '조직장', minWidth: 140, pinned: 'left' }, head => head.employeeName),
    sheetColumn<Head>({ field: 'employeeNo', headerName: '사번', minWidth: 115 }, head => head.employeeNo),
    sheetColumn<Head>({ field: 'validFrom', headerName: '시작일 (포함)', minWidth: 145 }, head => fmtDate(head.validFrom)),
    sheetColumn<Head>({ field: 'validTo', headerName: '종료일 (제외)', minWidth: 145 }, head => head.validTo ? fmtDate(head.validTo) : '종료일 없음'),
    sheetColumn<Head>({ colId: 'state', headerName: '상태', minWidth: 120, valueGetter: ({ data }) => data && assignmentStatus(data) },
      head => <span className="t-tag gray">{assignmentStatus(head)}</span>),
    sheetColumn<Head>({ colId: 'eligible', headerName: '배정 자격', minWidth: 130 }, head =>
      head.eligible ? '적합' : <span className="t-tag amber">재지정 필요</span>),
    sheetColumn<Head>({ colId: 'approverEligible', headerName: '결재 자격', minWidth: 135 }, head => head.approverEligible ? '있음' : '결재 자격 없음'),
    sheetColumn<Head>({ field: 'reason', headerName: '사유', minWidth: 220, flex: 1 }, head => head.reason),
  ];
  return <div className="t-organization-heads">
    <PageHeader title="조직장 배정" help="조직별 한 명을 지정하고 적용일별 이력을 보존합니다." actions={<a className="t-btn" href="/company/organizations">조직도</a>} />
    <form action="/admin/organization-heads" method="get" className="wl-querybar"><div><SelectField label="배정할 조직" name="organizationId" value={m.organizationId}><option value="">조직을 선택하세요</option>{m.organizations.map(organization => <option key={organization.id} value={organization.id}>{organization.code} · {organization.name}{organization.active ? '' : ' (비활성)'}</option>)}</SelectField></div><div className="wl-querybar-actions"><button className="t-btn wl-query-submit" type="submit">조회</button></div></form>
    <p className="t-subtle">조회 기준 (서울): {fmtDateTime(m.asOf)}</p>
    <ErrorNotice message={error} />
    {selected ? <>
      <section className="wl-section t-head-history"><h2>{selected.name} 조직장 이력</h2><p className="hint">시작일은 포함하고 종료일은 제외합니다. 당일 교체와 종료 이력도 보존합니다.</p>
        {m.history.length === 0 ? <p className="notice">등록된 조직장이 없습니다.</p> : <WorklogSheet label="조직장 배정 이력" rows={m.history} columns={columns} getRowId={head => head.id} scope="all" />}
      </section>
      <div className="t-head-forms"><section className="wl-section"><h2>조직장 지정·교체</h2><p className="hint">조직장 배정으로 관리·결재 권한이 자동 부여되지 않습니다. 소속과 다른 조직의 사원도 겸직할 수 있습니다.</p><Form action="/admin/organization-heads" className="wl-form"><HeadCommandFields form={m.form} /><FormTable><SelectField label="새 조직장" name="employeeId" value={m.form.employeeId} required><option value="">사원을 선택하세요</option>{missing && <option value={m.form.employeeId!}>현재 선택값 (재지정 필요)</option>}{m.candidates.map(employee => <option key={employee.id} value={employee.id}>{employee.employeeNo} · {employee.employeeName}</option>)}</SelectField><Field label="적용 시작일 (포함)" name="validFrom" type="date" value={m.form.validFrom ?? m.today} min={m.today} required /><TextAreaField label="지정·교체 사유" name="reason" value={m.form.reason} rows={3} maxLength={500} required /><p className="hint">오늘 이후 날짜만 선택하세요. 기존 대기 신청의 결재자는 자동 변경되지 않습니다.</p></FormTable><div className="wl-form-actions"><button className="t-btn primary" disabled={!selected.active || m.candidates.length === 0} title={!selected.active ? '비활성 조직에는 배정할 수 없습니다.' : m.candidates.length === 0 ? '배정 가능한 재직 사원이 없습니다.' : undefined}>조직장 저장</button></div></Form></section>
      <section className="wl-section"><h2>조직장 배정 종료</h2><p className="hint">해당 적용일부터 조직장을 비워 둡니다. 이전 배정과 신청 이력은 보존합니다.</p><Form action="/admin/organization-heads/end" className="wl-form"><HeadCommandFields form={m.form} /><FormTable><Field label="종료 적용일 (제외)" name="validFrom" type="date" value={m.form.validFrom ?? m.today} min={m.today} required /><TextAreaField label="종료 사유" name="reason" value={m.form.reason} rows={3} maxLength={500} required /></FormTable><div className="wl-form-actions"><button className="t-btn" disabled={m.history.every(head => head.supersededAt || (head.validTo && head.validTo <= m.today))} title="열려 있는 배정이 있을 때 종료할 수 있습니다.">배정 종료</button></div></Form></section></div>
    </> : <p className="notice">조직을 선택해 조직장 배정과 이력을 확인하세요.</p>}
  </div>;
}

function CompanyOrganizationsPage({ model: m, pageData }: { model: CompanyOrganizations; pageData: Record<string, unknown> }) {
  const ids = new Set(m.organizations.map(organization => organization.id));
  const management = pageData.organizationHeads as HeadChartData | undefined;
  const overview = pageData.headOverview as HeadOverview | undefined;
  const queryPath = management ? chartPath : '/company/organizations';
  const query = (organizationId: string | null, page: number) => queryHref(queryPath, {
    ...(management ? { chart: 'true' } : {}), organizationId, q: m.q, page,
  });
  type CompanyEmployee = CompanyOrganizations['employees'][number];
  const columns = [
    sheetColumn<CompanyEmployee>({ field: 'employeeNo', headerName: '사번', minWidth: 140, pinned: 'left' }, employee => employee.employeeNo),
    sheetColumn<CompanyEmployee>({ field: 'employeeName', headerName: '이름', minWidth: 150 }, employee => employee.employeeName),
    sheetColumn<CompanyEmployee>({ field: 'organizationName', headerName: '현재 소속', minWidth: 180, flex: 1 }, employee => employee.organizationName ?? '미배정'),
  ];
  const children = (parentId: string | null) => m.organizations.filter(organization => parentId === null ? !organization.parentId || !ids.has(organization.parentId) : organization.parentId === parentId);
  function node(organization: OrganizationNode): ReactNode {
    const nested = children(organization.id);
    const summary = <><a href={query(organization.id, 0)} aria-current={organization.id === m.organizationId ? 'true' : undefined}>{organization.code} · {organization.name}</a>{!organization.active && <span className="t-tag gray">비활성</span>}<HeadStatus name={organization.headEmployeeName} eligible={organization.headEligible} approverEligible={organization.headApproverEligible} /></>;
    return <li key={organization.id}>{nested.length ? <details open><summary>{summary}</summary><ul>{nested.map(node)}</ul></details> : <div className="t-org-leaf">{summary}</div>}</li>;
  }
  return <div className="t-company-organizations">
    <PageHeader title="조직도" help={<>
      <p>현재 조직과 조직장을 확인하고 조직별 직원을 조회하세요.</p>
      <p>선택 조직의 오늘 유효 소속 · 검색 결과의 현재 페이지 최대 50명입니다. 하위 조직은 포함하지 않습니다.</p>
    </>} />
    <p className="t-subtle">조회 기준 (서울): {fmtDateTime(m.asOf)} · 유효 소속일 {fmtDate(m.today)}</p>
    <div className="t-org-layout">
      <section className="wl-section t-org-tree-panel"><h2>조직 계층</h2><p className="hint">전체 조직 구조입니다. 화살표로 하위 조직을 접고 펼칠 수 있습니다.</p><nav aria-label="조직 계층" className="t-org-tree">{m.organizations.length ? <ul>{children(null).map(node)}</ul> : <p className="notice">등록된 조직이 없습니다.</p>}</nav></section>
      <section className="wl-section">{m.selectedOrganization ? <>
        <div className="t-org-selected-head"><span className="t-subtle">현재 조직장</span><HeadStatus name={m.selectedOrganization.headEmployeeName} eligible={m.selectedOrganization.headEligible} approverEligible={m.selectedOrganization.headApproverEligible} /></div>
        {overview && <OrganizationHeadOverview overview={overview} />}
        {management ? <OrganizationHeadChart chart={m} organization={m.selectedOrganization} data={management}
          command={pageData.headCommand as HeadCommand | undefined} preview={pageData.headPreview as HeadPreview | undefined}
          error={pageData.headError as string | undefined} conflict={pageData.headConflict === true} saved={pageData.headSaved === true} />
          : pageData.headManagementAllowed === true && <a className="t-btn" href={queryHref(chartPath, {
            chart: 'true', organizationId: m.organizationId, q: m.q, page: m.page,
          })}>조직장 관리</a>}
        <form action={queryPath} method="get" className="wl-querybar">
          {management && <input type="hidden" name="chart" value="true" />}
          <input type="hidden" name="organizationId" value={m.organizationId ?? ''} />
          <Field label="선택 조직 사번·이름 검색" name="q" type="search" value={m.q} maxLength={100} />
          <div className="wl-querybar-actions"><button className="t-btn wl-query-submit" type="submit">조회</button></div>
        </form>
        <WorklogSheet label="선택 조직 직원" title={`${m.selectedOrganization.name} 직원`} rows={m.employees} columns={columns} getRowId={employee => employee.id}
          emptyMessage="조회된 직원이 없습니다."
          pagination={<nav className="actions pagination" aria-label="조직 직원 페이지"><span>{m.page + 1}페이지 · {m.employees.length}명</span>{m.page > 0 && <a href={query(m.organizationId, m.page - 1)}>이전</a>}{m.hasNext && <a href={query(m.organizationId, m.page + 1)}>다음</a>}</nav>} />
      </> : <><h2>조직별 직원</h2><p className="notice">조직을 선택하면 현재 조직장과 직원 목록을 볼 수 있습니다.</p></>}</section>
    </div>
  </div>;
}

export function OrgSheetPages({ page, data, busy, reload }: PageProps): ReactNode {
  const m = data as unknown as SheetPageModel;
  if (page === 'org/organizations') return <OrganizationWorkspacePage model={data as unknown as OrganizationWorkspaceModel} busy={busy} />;
  if (page === 'org/organization-chart') return <OrganizationChartPage data={data} busy={busy} />;
  if (page === 'org/approval-units') return <ApprovalUnitsPage model={data as unknown as OrganizationWorkspaceModel} busy={busy} />;
  if (page === 'org/employees' && m.employeeSheet) return <EmployeeSheetPage model={m} employees={m.employeeSheet.latestRows} busy={busy} reload={reload} />;
  if (page === 'org/organization-heads') return <OrganizationHeadsPage model={data.organizationHeads as OrganizationHeads} error={data.error as string | null | undefined} />;
  if (page === 'company/organizations') return <CompanyOrganizationsPage model={data.companyOrganizations as CompanyOrganizations} pageData={data} />;
  return null;
}
