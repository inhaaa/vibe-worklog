import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import type { FormEvent, KeyboardEvent } from 'react';
import { EmployeeHeader, type EmployeeHeaderData } from '../components/EmployeeHeader';
import { PageHeader } from '../components/PageHeader';
import { fetchPage, PageRequestError } from '../transport';
import type { PageEnvelope, PageProps } from '../types';
import { CsrfContext, ErrorNotice, Form } from '../ui';
import { personalDetailsTabLabels, personalSummaryText, PersonalDetailsSummary, PersonalDetailsTabs, type PersonalDetailsModel } from './PersonalDetails';
import type { PersonnelModel } from './PersonnelPage';
import { PersonnelLookup } from './PersonnelLookup';
import { PersonnelTabEditor, storedPersonnelValues, type TabDraft } from './PersonnelTabEditor';
import './AdminPersonnelPage.css';

export const personnelTabIds = ['basic', 'appointments', 'family', 'education', 'qualification', 'language', 'contact'] as const;
export type PersonnelTabId = typeof personnelTabIds[number];
type EditableTab = Exclude<PersonnelTabId, 'appointments'>;
type PersonnelChange = { tab: EditableTab; operation: 'UPSERT' | 'DELETE'; recordId?: string; fields?: TabDraft };
interface PersonnelBatch {
  changes: PersonnelChange[];
  changeReason?: string;
  employeeVersion: number;
  personnelVersion: number;
  detailsVersion: number;
}
const maxBatchChanges = 50;

export interface AdminPersonnelView {
  tab: PersonnelTabId;
  employee: { id: string; displayName: string; joinedOn: string; leftOn: string | null; active: boolean; version: number };
  editable: boolean;
  exportAllowed: boolean;
  joinedOnLocked?: boolean;
  organizations?: { id: string; code: string; name: string }[];
}

const entryKinds: Partial<Record<PersonnelTabId, string>> = {
  family: 'FAMILY', education: 'EDUCATION', qualification: 'QUALIFICATION', language: 'LANGUAGE',
};
const familyRelationships: Record<string, string> = { '배우자': 'SPOUSE', '자녀': 'CHILD', '부모': 'PARENT', '기타': 'OTHER' };

function personnelPath(employeeId: string, tab: PersonnelTabId) {
  return '/admin/employees/' + encodeURIComponent(employeeId) + '/personnel?tab=' + tab;
}

export function AdminPersonnelPage({ data, csrf, busy = false }: PageProps) {
  const selection = data.adminPersonnel as AdminPersonnelView | undefined;
  const header = data.employeeHeader as EmployeeHeaderData | undefined;
  return <>
    <PageHeader title="인사기본" actions={<a className="t-btn" href="/admin/employees/bulk-edit">인사정보 일괄관리</a>} />
    {selection && header
      ? <SelectedPersonnel key={header.employeeId + ':' + selection.tab} initialData={data} csrf={csrf} busy={busy} />
      : <section className="t-card t-personnel-search-empty" aria-label="사원 선택">
        <PersonnelLookup />
        <p>인사정보를 볼 사원을 선택하세요.</p>
      </section>}
  </>;
}

function SelectedPersonnel({ initialData, csrf, busy }: {
  initialData: Record<string, unknown>; csrf: PageEnvelope['csrf']; busy: boolean;
}) {
  const [latest, setLatest] = useState<Record<string, unknown>>();
  const data = latest ?? initialData;
  const selection = data.adminPersonnel as AdminPersonnelView;
  const header = data.employeeHeader as EmployeeHeaderData;
  const details = data.personalDetails as PersonalDetailsModel;
  const [activeTab, setActiveTab] = useState(Math.max(0, personnelTabIds.indexOf(selection.tab)));
  const [editing, setEditing] = useState(false);
  const [saved, setSaved] = useState(false);
  const [working, setWorking] = useState(false);
  const [dirty, setDirty] = useState(false);
  const editorId = useId();
  const content = useRef<HTMLDivElement>(null);
  const changeButton = useRef<HTMLButtonElement>(null);
  const returnFocus = useRef<'change' | 'tab' | undefined>(undefined);
  const tab = personnelTabIds[activeTab];
  const inline = tab === 'basic' || tab === 'contact';
  const employee = selection.employee.active === false && header.employmentStatus !== 'LEFT'
    ? { ...header, employmentStatus: 'INACTIVE' } : header;

  useLayoutEffect(() => {
    if (editing || !returnFocus.current) return;
    const currentTab = content.current?.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]');
    (returnFocus.current === 'change' ? changeButton.current ?? currentTab : currentTab)?.focus();
    returnFocus.current = undefined;
  }, [editing, activeTab]);

  function clearEdit(focus: 'change' | 'tab') {
    returnFocus.current = focus;
    setDirty(false);
    setEditing(false);
  }

  function close(next?: number) {
    if (working || busy) return false;
    if (dirty && !window.confirm(next === undefined
      ? '저장하지 않은 변경이 있습니다. 입력을 버리고 닫을까요?'
      : '저장하지 않은 변경이 있습니다. 입력을 버리고 다른 탭으로 이동할까요?')) return false;
    clearEdit(next === undefined ? 'change' : 'tab');
    if (next !== undefined) { setActiveTab(next); setSaved(false); }
    return true;
  }

  return <>
    <EmployeeHeader employee={employee} hideCompany
      nameControl={<PersonnelLookup key={employee.employeeId} employeeName={employee.employeeName} busy={busy || working} />} />
    <div ref={content}>
      {editing
        ? <AdminPersonnelEditor employeeId={employee.employeeId} initialTab={tab}
          workspace={{
            mode: inline ? 'inline' : 'split', editorId,
            initialPage: { page: 'org/personnel', csrf, data: { ...data, adminPersonnel: { ...selection, tab } } },
            onClose: () => { close(); }, onSelectTab: close,
          }}
          onDirtyChange={setDirty} onBusyChange={setWorking} onSaved={envelope => {
            setLatest(envelope.data);
            setSaved(true);
            if (inline) clearEdit('change');
          }} />
        : <>
          {saved && <p className="notice success" role="status">인사정보를 저장했습니다.</p>}
          <PersonalDetailsTabs model={details} identity={employee} today={data.today as string} selectedTab={activeTab}
            onSelectTab={index => { setActiveTab(index); if (index !== activeTab) setSaved(false); }}
            actions={selection.editable && tab !== 'appointments' && <button className="t-btn primary" type="button"
              ref={changeButton} aria-expanded={false} aria-controls={editorId} disabled={busy}
              onClick={() => { setEditing(true); setSaved(false); }}>변경</button>} />
        </>}
    </div>
  </>;
}

interface WorkspaceEditor {
  mode: 'inline' | 'split';
  editorId: string;
  initialPage: PageEnvelope;
  onClose: () => void;
  onSelectTab: (index: number) => boolean;
}

interface EmbeddedEditorProps {
  employeeId: string;
  initialTab?: PersonnelTabId;
  fixedTab?: boolean;
  initialRecordId?: string;
  workspace?: WorkspaceEditor;
  onSaved?: (envelope: PageEnvelope) => void;
  onBusyChange?: (busy: boolean) => void;
  onDirtyChange?: (dirty: boolean) => void;
}
export function AdminPersonnelEditor({
  employeeId, initialTab = 'basic', fixedTab = false, initialRecordId, workspace, onSaved, onBusyChange, onDirtyChange,
}: EmbeddedEditorProps) {
  const [envelope, setEnvelope] = useState(workspace?.initialPage);
  const [busy, setBusy] = useState(!workspace);
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);
  const [error, setError] = useState('');
  const [conflict, setConflict] = useState<PageEnvelope>();
  const [revision, setRevision] = useState(workspace ? 1 : 0);
  const request = useRef<AbortController | null>(null);
  const command = useRef<{ pending: string; id: string } | null>(null);
  const current = (envelope?.data.adminPersonnel as AdminPersonnelView | undefined)?.employee.id === employeeId ? envelope : undefined;
  const seeded = Boolean(workspace);

  function activeEnvelope(result: Awaited<ReturnType<typeof fetchPage>>, tab?: PersonnelTabId) {
    const selection = result.envelope.data.adminPersonnel as AdminPersonnelView | undefined;
    if (result.envelope.page !== 'org/personnel' || selection?.employee.id !== employeeId) {
      setEnvelope(undefined);
      throw new Error('인사정보 조회 권한이나 로그인 상태를 확인해 주세요.');
    }
    return tab ? { ...result.envelope, data: { ...result.envelope.data, adminPersonnel: { ...selection, tab } } } : result.envelope;
  }

  useEffect(() => {
    if (seeded) return () => { request.current?.abort(); request.current = null; };
    const controller = new AbortController();
    request.current = controller;
    setEnvelope(undefined);
    setRevision(0);
    setBusy(true);
    setSaved(false);
    setError('');
    setConflict(undefined);
    command.current = null;
    void fetchPage(personnelPath(employeeId, initialTab), { signal: controller.signal })
      .then(result => {
        if (!controller.signal.aborted) {
          setEnvelope(activeEnvelope(result));
          setRevision(value => value + 1);
        }
      })
      .catch(failure => { if (!controller.signal.aborted) setError(failure instanceof Error ? failure.message : '인사정보를 조회하지 못했습니다.'); })
      .finally(() => { if (request.current === controller) { request.current = null; setBusy(false); } });
    return () => { request.current?.abort(); request.current = null; };
  }, [employeeId, initialTab, initialRecordId, seeded]);

  async function send(batch?: PersonnelBatch, tab = initialTab) {
    if (request.current) return;
    const controller = new AbortController();
    request.current = controller;
    setBusy(true);
    setSaving(Boolean(batch));
    onBusyChange?.(Boolean(batch));
    setSaved(false);
    setError('');
    try {
      const path = batch ? '/admin/employees/' + encodeURIComponent(employeeId) + '/personnel/tabs/batch' : personnelPath(employeeId, tab);
      let body: string | undefined;
      if (batch) {
        const pending = JSON.stringify(batch);
        if (command.current?.pending !== pending) command.current = { pending, id: crypto.randomUUID() };
        body = JSON.stringify({ ...batch, commandId: command.current.id });
      }
      const headers = new Headers();
      if (body && current) {
        headers.set('Content-Type', 'application/json');
        headers.set(current.csrf.headerName, current.csrf.token);
      }
      const result = await fetchPage(path, { method: body ? 'POST' : 'GET', body, signal: controller.signal, headers });
      if (controller.signal.aborted) return;
      if (result.status >= 400) {
        if (result.status === 409 && result.envelope.page === 'org/personnel') setConflict(activeEnvelope(result, tab));
        const message = result.envelope.data.error ?? result.envelope.data.message;
        setError(typeof message === 'string' ? message : '인사정보를 저장하지 못했습니다.');
        return;
      }
      const latest = activeEnvelope(result, tab);
      setEnvelope(latest);
      setRevision(value => value + 1);
      setConflict(undefined);
      if (batch) {
        command.current = null;
        onDirtyChange?.(false);
        setSaved(true);
        onSaved?.(latest);
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        if (failure instanceof PageRequestError && ([401, 403].includes(failure.status) || failure.reauthenticate)) setEnvelope(undefined);
        setError(failure instanceof Error ? failure.message : '인사정보 요청을 처리하지 못했습니다.');
      }
    } finally {
      if (request.current === controller) {
        request.current = null;
        setBusy(false);
        setSaving(false);
        onBusyChange?.(false);
      }
    }
  }

  function reviewConflict() {
    if (!conflict) return;
    setEnvelope(conflict);
    setConflict(undefined);
    setError('');
  }

  return <div className="t-personnel-embedded" data-modal-busy={saving || undefined}>
    <ErrorNotice message={error} />
    {busy && !current && <p role="status">인사정보 조회 중</p>}
    {!busy && !current && error && <button className="t-btn" type="button"
      onClick={() => void send()}>다시 조회</button>}
    {!busy && !current && workspace && <button className="t-btn" type="button" onClick={workspace.onClose}>닫기</button>}
    {current && <CsrfContext value={current.csrf}>
      <PersonnelPanel key={revision} data={current.data} busy={busy} saved={saved}
        onSave={(batch, tab) => void send(batch, tab)} onReviewConflict={conflict ? reviewConflict : undefined}
        fixedTab={fixedTab} initialRecordId={revision === 1 ? initialRecordId : undefined} workspace={workspace}
        onDirtyChange={onDirtyChange} />
    </CsrfContext>}
  </div>;
}

function personnelRecord(tab: PersonnelTabId, model: PersonalDetailsModel, id: string) {
  const row = model.entries.find(entry => entry.id === id && entry.kind === entryKinds[tab]);
  if (!row) return undefined;
  const dates = { effectiveFrom: row.effectiveFrom ?? '', effectiveTo: row.effectiveTo ?? '' };
  const detail = row.detail?.replace(/^\[worklog:personnel-v1\] /, '') ?? '';
  let values: TabDraft = { ...dates, title: row.title, detail };
  if (tab === 'family') {
    values = { ...dates, relationship: familyRelationships[row.title] ?? '',
      familyName: row.familyName ?? '', familyBirthDate: row.familyBirthDate ?? '' };
  } else if (tab === 'education') {
    values = { ...dates, title: row.title, educationLevel: row.educationLevel ?? '',
      major: row.major ?? '', detail,
      educationStatus: row.educationStatus ?? '' };
  }
  return { values, label: row.familyName || row.title };
}

interface QueuedChange { key: string; label: string; change: PersonnelChange }
interface EditorState { version: number; draft?: TabDraft; recordId?: string; key?: string; initialDirty?: boolean }

function PersonnelPanel({ data, busy, saved, fixedTab, initialRecordId, workspace, onSave, onReviewConflict, onDirtyChange }: {
  data: Record<string, unknown>; busy: boolean; saved: boolean; fixedTab: boolean;
  initialRecordId?: string; onSave: (batch: PersonnelBatch, tab: PersonnelTabId) => void;
  workspace?: WorkspaceEditor;
  onReviewConflict?: () => void; onDirtyChange?: (dirty: boolean) => void;
}) {
  const selection = data.adminPersonnel as AdminPersonnelView;
  const header = data.employeeHeader as EmployeeHeaderData;
  const details = data.personalDetails as PersonalDetailsModel;
  const personnel = data.personnel as PersonnelModel;
  const today = data.today as string;
  const [index, setIndex] = useState(Math.max(0, personnelTabIds.indexOf(selection.tab)));
  const tab = personnelTabIds[index];
  const editable = selection.editable && tab !== 'appointments';
  const singleton = tab === 'basic' || tab === 'contact';
  const inline = workspace?.mode === 'inline';
  const split = workspace?.mode === 'split';
  const autoForm = (fixedTab || inline) && singleton && editable;
  const [edit, setEdit] = useState<EditorState | undefined>(() => {
    const record = initialRecordId && personnelRecord(tab, details, initialRecordId);
    return record && editable ? { draft: record.values, recordId: initialRecordId, version: 0 } : undefined;
  });
  const [queue, setQueue] = useState<QueuedChange[]>([]);
  const [reason, setReason] = useState('');
  const [formDirty, setFormDirty] = useState(false);
  const [message, setMessage] = useState('');
  const [validation, setValidation] = useState('');
  const section = useRef<HTMLDivElement>(null);
  const editTrigger = useRef<HTMLElement | null>(null);
  const saveNotice = useRef<HTMLParagraphElement>(null);
  const sideTitle = useRef<HTMLHeadingElement>(null);
  const nextVersion = useRef(0);
  const saveIntent = useRef(false);
  const activeRecord = edit?.recordId ? personnelRecord(tab, details, edit.recordId) : undefined;
  const dirty = formDirty || queue.length > 0 || reason.length > 0;

  useLayoutEffect(() => {
    if (split && !saved) sideTitle.current?.focus();
  }, [split, saved]);
  useEffect(() => {
    if (saved) saveNotice.current?.focus({ preventScroll: true });
  }, [saved]);
  useEffect(() => {
    onDirtyChange?.(dirty);
    return () => onDirtyChange?.(false);
  }, [dirty, onDirtyChange]);
  useEffect(() => {
    if (!dirty) return;
    const unload = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = ''; };
    window.addEventListener('beforeunload', unload);
    return () => window.removeEventListener('beforeunload', unload);
  }, [dirty]);

  function canReplace(action: string) {
    return !busy && (!formDirty || window.confirm('저장하지 않은 입력이 있습니다. 현재 입력을 버리고 ' + action + '?'));
  }

  function showForm(next: Omit<EditorState, 'version'> = {}) {
    setMessage('');
    setValidation('');
    setFormDirty(Boolean(next.initialDirty));
    setEdit({ ...next, version: ++nextVersion.current });
  }

  function selectTab(target: number) {
    if (target === index) return true;
    if (workspace) return workspace.onSelectTab(target);
    if (!canReplace('다른 탭으로 이동할까요')) return false;
    setEdit(undefined);
    setFormDirty(false);
    setMessage('');
    setValidation('');
    setIndex(target);
    return true;
  }

  function openRecord(id: string) {
    if (id === edit?.recordId || !canReplace('기록을 열까요')) return;
    const row = personnelRecord(tab, details, id);
    if (!row) return;
    editTrigger.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const pending = queue.find(item => item.change.tab === tab && item.change.recordId === id && item.change.operation === 'UPSERT');
    showForm({ recordId: id, draft: pending?.change.fields ?? row.values, key: pending?.key });
  }

  function add() {
    if (!canReplace('새 기록을 추가할까요')) return;
    editTrigger.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const pending = singleton ? queue.find(item => item.change.tab === tab) : undefined;
    showForm({ draft: pending?.change.fields, key: pending?.key });
  }

  function cancel() {
    if (autoForm) {
      const pending = queue.find(item => item.change.tab === tab);
      showForm({ draft: pending?.change.fields, key: pending?.key });
    } else {
      setEdit(undefined);
      setFormDirty(false);
      requestAnimationFrame(() => editTrigger.current?.focus());
    }
  }

  function put(item: QueuedChange) {
    const index = queue.findIndex(pending => pending.key === item.key);
    if (index < 0 && queue.length >= maxBatchChanges) {
      setValidation('한 번에 ' + maxBatchChanges + '건까지 저장할 수 있습니다. 변경 목록을 먼저 저장해 주세요.');
      return undefined;
    }
    return index < 0 ? [...queue, item] : queue.map((pending, position) => position === index ? item : pending);
  }

  function remove() {
    if (tab === 'appointments' || !edit?.recordId || !activeRecord || !canReplace('삭제를 계속할까요')) return;
    const items = put({ key: tab + ':' + edit.recordId, label: activeRecord.label,
      change: { tab, operation: 'DELETE', recordId: edit.recordId } });
    if (!items) return;
    setQueue(items);
    setEdit(undefined);
    setFormDirty(false);
  }

  async function copy() {
    if (!singleton && activeRecord) {
      if (canReplace('복사할까요')) {
        const pending = queue.find(item => item.change.tab === tab && item.change.recordId === edit?.recordId);
        showForm({ draft: pending?.change.fields ?? activeRecord.values, initialDirty: true });
      }
      return;
    }
    try {
      await navigator.clipboard.writeText(personalSummaryText(index, details.form, header));
      setMessage('현재 탭의 정보를 클립보드에 복사했습니다.');
    } catch { setMessage('클립보드에 복사하지 못했습니다.'); }
  }

  function commit(items: QueuedChange[]) {
    if (!items.length || busy || onReviewConflict) return;
    if (items.some(item => item.change.recordId && !personnelRecord(item.change.tab, details, item.change.recordId))) {
      setValidation('이미 변경된 기록이 있습니다. 변경 목록에서 해당 항목을 제외하고 최신 기록을 다시 선택해 주세요.');
      return;
    }
    setValidation('');
    onSave({
      changes: items.map(item => item.change),
      ...(reason.trim() ? { changeReason: reason.trim() } : {}),
      employeeVersion: selection.employee.version, personnelVersion: personnel.version, detailsVersion: details.version,
    }, tab);
  }

  function stage(event: FormEvent<HTMLFormElement>) {
    if (tab === 'appointments' || busy) return;
    const snapshot = Object.fromEntries(new FormData(event.currentTarget)) as TabDraft;
    let fields = snapshot;
    if (singleton) {
      const baseline = storedPersonnelValues(selection, personnel, details, today);
      fields = Object.fromEntries(Object.entries(snapshot).filter(([name, value]) =>
        name !== 'photoAction' && name !== 'photoData' && value !== (baseline[name] ?? '')));
      if (tab === 'basic' && snapshot.photoAction !== 'KEEP') {
        fields.photoAction = snapshot.photoAction;
        if (snapshot.photoAction === 'REPLACE') fields.photoData = snapshot.photoData;
      }
      if (tab === 'basic' && ('employmentStatus' in fields || 'effectiveFrom' in fields)) {
        fields.employmentStatus = snapshot.employmentStatus;
        fields.effectiveFrom = snapshot.effectiveFrom;
      }
    }
    if (tab === 'family' && !fields.familyName.trim()) fields.familyBirthDate = '';
    const key = singleton ? tab : edit?.recordId ? tab + ':' + edit.recordId : edit?.key ?? tab + ':new:' + (edit?.version ?? 0);
    const label = snapshot.familyName || snapshot.title || activeRecord?.label || personalDetailsTabLabels[index];
    const change: PersonnelChange = { tab, operation: 'UPSERT', fields, ...(edit?.recordId ? { recordId: edit.recordId } : {}) };
    const items = Object.keys(fields).length ? put({ key, label, change }) : queue.filter(item => item.key !== key);
    if (!items) return;
    setQueue(items);
    if (autoForm) showForm({ draft: fields, key });
    else { setEdit(undefined); setFormDirty(false); }
    if (saveIntent.current) commit(items);
  }

  function saveAll() {
    const form = section.current?.querySelector<HTMLFormElement>('.t-personnel-tab-editor');
    if (formDirty && form) {
      saveIntent.current = true;
      try { form.requestSubmit(); }
      finally { saveIntent.current = false; }
    } else commit(queue);
  }

  function openQueued(item: QueuedChange) {
    if (!canReplace('변경을 편집할까요')) return;
    setIndex(personnelTabIds.indexOf(item.change.tab));
    showForm({ draft: item.change.fields, key: item.key, recordId: item.change.recordId });
  }

  function excludeQueued(item: QueuedChange) {
    if (edit?.key === item.key) {
      if (!canReplace('목록에서 제외할까요')) return;
      if (autoForm) showForm();
      else { setEdit(undefined); setFormDirty(false); }
    }
    setQueue(queue.filter(pending => pending.key !== item.key));
    setValidation('');
  }

  function escape(event: KeyboardEvent) {
    if (!workspace || event.key !== 'Escape' || event.defaultPrevented || event.nativeEvent.isComposing || event.keyCode === 229) return;
    event.preventDefault();
    event.stopPropagation();
    workspace.onClose();
  }

  const notices = <>
    {saved && <p ref={saveNotice} tabIndex={-1} className="notice success" role="status">인사정보를 저장했습니다.</p>}
    {message && <p className="notice" role="status">{message}</p>}
  </>;
  const saveButton = editable && <button className="t-btn primary" type="button"
    disabled={busy || Boolean(onReviewConflict) || (!formDirty && !queue.length)} onClick={saveAll}>저장</button>;
  const actions = (editable || selection.exportAllowed || inline) && <>
        {editable && (!singleton || !autoForm) && <button className="t-btn" type="button" disabled={busy}
          onClick={add}>{singleton ? '입력' : '추가'}</button>}
        {!workspace && editable && (singleton || activeRecord) && <button className="t-btn" type="button" disabled={busy}
          onClick={() => void copy()}>복사</button>}
        {editable && activeRecord && <button className="t-btn" type="button" disabled={busy} onClick={remove}>삭제</button>}
        {selection.exportAllowed && <Form action={'/admin/employees/' + encodeURIComponent(selection.employee.id) + '/personnel/tabs/' + tab + '/export'}
          data-native-submit="true">
          <button className="t-btn" type="submit" disabled={busy}>다운로드</button>
        </Form>}
        {inline && <>
          <button className="t-btn" type="button" disabled={busy} onClick={workspace.onClose}>취소</button>
          {saveButton}
        </>}
  </>;
  const form = (edit || autoForm) && editable && <PersonnelTabEditor
        key={tab + ':' + (edit?.version ?? 0) + ':' + selection.employee.version + ':' + personnel.version + ':' + details.version}
        tab={tab} selection={selection} personnel={personnel} details={details} today={today} busy={busy} draft={edit?.draft}
        jobOptions={data.jobOptions as string[] | undefined}
        initialDirty={Boolean(edit?.initialDirty)} legacyDetail={tab === 'education' ? activeRecord?.values.detail : undefined}
        onSubmit={stage} onDirtyChange={setFormDirty} cancel={cancel} scrollToFields={split} actionsAtTop={split}
        renderSummary={inline ? renderField =>
          <PersonalDetailsSummary tab={index} model={details} identity={header} renderField={renderField} /> : undefined} />;
  const batchControls = editable && <section className="t-personnel-batch" aria-label="변경 목록">
      {queue.length > 0 && <>
        <h3>변경 목록 <span aria-live="polite">{queue.length}건</span></h3>
        <ul>{queue.map(item => <li key={item.key}>
          <span>{item.change.operation === 'DELETE' ? '삭제' : item.change.recordId || item.key === item.change.tab ? '수정' : '추가'}</span>
          {item.change.operation === 'UPSERT'
            ? <button className="t-personnel-record-title" type="button" onClick={() => openQueued(item)} disabled={busy}>{item.label}</button>
            : <strong>{item.label}</strong>}
          <button className="t-btn" type="button" onClick={() => excludeQueued(item)} disabled={busy}
            aria-label={item.label + ' 변경 제외'}>제외</button>
        </li>)}</ul>
      </>}
      <ErrorNotice message={validation} />
      {onReviewConflict && <button className="t-btn" type="button" disabled={busy}
        onClick={() => {
          if (!canReplace('최신값을 불러올까요')) return;
          setFormDirty(false);
          const pending = queue.find(item => item.key === edit?.key);
          if (pending) showForm({ draft: pending.change.fields, key: pending.key, recordId: pending.change.recordId });
          else setEdit(undefined);
          onReviewConflict();
        }}>최신값 확인 후 목록 유지</button>}
      <div className="t-personnel-batch-footer">
        <label>변경 사유<textarea className="t-input" rows={2} maxLength={500} value={reason}
          disabled={busy} onChange={event => setReason(event.target.value)} /></label>
        {!workspace && saveButton}
      </div>
    </section>;
  const source = <PersonalDetailsTabs model={details} identity={header} selectedTab={index} onSelectTab={selectTab} today={today}
      fixedTab={fixedTab} hideSummary={autoForm}
      selection={editable && !singleton ? { id: edit?.recordId ?? '', disabled: busy, onSelect: openRecord } : undefined}
      actions={split ? undefined : actions} editor={split ? undefined : inline ? <>{form}{batchControls}</> : form} />;

  return <div ref={section} data-unsaved-changes={dirty || undefined} id={inline ? workspace?.editorId : undefined}
    className={split ? 't-personnel-split-region' : inline ? 't-personnel-inline' : undefined} onKeyDown={inline ? escape : undefined}>
    {split ? <div className="t-personnel-split">
      <div className="t-personnel-split-source">{source}</div>
      <section className="t-personnel-side-panel" id={workspace.editorId} aria-labelledby={workspace.editorId + '-title'} onKeyDown={escape}>
        <header className="t-personnel-side-header">
          <h2 ref={sideTitle} id={workspace.editorId + '-title'} tabIndex={-1}>{personalDetailsTabLabels[index]} 변경</h2>
          <div className="t-personnel-tab-actions">
            <button className="t-btn" type="button" disabled={busy} onClick={workspace.onClose}>닫기</button>
            {saveButton}
          </div>
        </header>
        <div className="t-personnel-tab-actions">{actions}</div>
        {notices}
        {form || <p className="t-personnel-side-hint">편집할 기록을 선택하거나 새 기록을 추가하세요.</p>}
        {batchControls}
      </section>
    </div> : <>
      {notices}
      {source}
      {!inline && batchControls}
    </>}
  </div>;
}
