import { Fragment, useContext, useId, useRef, useState } from 'react';
import { PageHeader } from '../components/PageHeader';
import { requestJson } from '../transport';
import { CsrfContext, ErrorNotice } from '../ui';
import type { AppointmentCode, AppointmentFieldSettings, AppointmentType, FieldSetting } from './AppointmentFields';
import './AppointmentTypePage.css';

interface CatalogField {
  key: string;
  label: string;
  phase: 'HIRING' | 'APPOINTMENT';
  types: AppointmentCode[];
  fixedFor: AppointmentCode[];
}

interface Model {
  types: AppointmentType[];
  catalog: CatalogField[];
  publicDemo: boolean;
  codeGroupId?: string | null;
}

const path = '/admin/employees/appointment-types';

export function AppointmentTypePage({ data }: { data: Record<string, unknown> }) {
  const csrf = useContext(CsrfContext);
  const [model, setModel] = useState(data.appointmentTypes as Model);
  const [drafts, setDrafts] = useState(() => new Map<AppointmentCode, AppointmentFieldSettings>());
  const [commandId, setCommandId] = useState(() => crypto.randomUUID());
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [saved, setSaved] = useState(false);
  const pending = useRef(false);
  const requiredDescription = useId();
  const codeQuery = new URLSearchParams(model.codeGroupId ? { groupId: model.codeGroupId } : { q: 'APPOINTMENT_TYPE' });
  const catalog = model.catalog.filter(field => field.phase === 'APPOINTMENT' &&
    model.types.some(type => field.types.includes(type.code)));
  const policies = model.types.map(type => {
    const fields: AppointmentFieldSettings = {};
    for (const field of catalog) {
      if (!field.types.includes(type.code)) continue;
      if (field.fixedFor.includes(type.code)) fields[field.key] = 'REQUIRED';
      else if (type.fields[field.key]) fields[field.key] = type.fields[field.key];
    }
    return { ...type, fields };
  });
  const changes = policies.flatMap(({ code, version, fields }) => {
    const next = drafts.get(code);
    return next && catalog.some(field => next[field.key] !== fields[field.key])
      ? [{ code, expectedVersion: version, fields: next }] : [];
  });
  const dirty = changes.length > 0;

  function reset() {
    setDrafts(new Map());
    setCommandId(crypto.randomUUID());
    setError('');
    setSaved(false);
  }

  function setField(type: AppointmentType, key: string, mode?: FieldSetting) {
    setDrafts(previous => {
      const fields = { ...(previous.get(type.code) ?? type.fields) };
      if (mode) fields[key] = mode;
      else delete fields[key];
      return new Map(previous).set(type.code, fields);
    });
    setCommandId(crypto.randomUUID());
    setSaved(false);
    setError('');
  }

  async function save() {
    if (!dirty || pending.current || model.publicDemo) return;
    pending.current = true;
    setSaving(true);
    setError('');
    try {
      const next = await requestJson<Model>(path, {
        csrf, body: { commandId, types: changes },
      });
      if (!Array.isArray(next?.types) || !Array.isArray(next.catalog)) {
        throw new Error('저장 결과를 확인할 수 없습니다. 같은 내용으로 다시 확인해 주세요.');
      }
      setModel(next);
      reset();
      setSaved(true);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '발령구분 설정을 저장하지 못했습니다.');
    } finally {
      pending.current = false;
      setSaving(false);
    }
  }

  return <div data-unsaved-changes={String(dirty)} data-modal-busy={saving || undefined}>
    <PageHeader title="발령구분 항목관리" actions={<>
      <a className="t-btn" href={`/admin/common-codes?${codeQuery}`}>발령구분 관리</a>
      {!model.publicDemo && <>
        <button className="t-btn" type="button" disabled={saving || !dirty} onClick={reset}>변경 취소</button>
        <button className="t-btn primary" type="button" disabled={saving || !dirty} onClick={() => void save()}>
          {saving ? '저장 중' : '저장'}
        </button>
      </>}
    </>} />
    <ErrorNotice message={error || (data.error as string | undefined)} />
    {saved && <p role="status">저장했습니다.</p>}
    {policies.length > 0 ? <div className="t-sheet-compact t-appointment-matrix" role="region"
      aria-label="발령구분 항목 설정 표" tabIndex={0}>
      <span id={requiredDescription} className="t-sr-only">필수 항목입니다.</span>
      <table aria-label="발령구분별 입력 항목" style={{ minWidth: 96 + catalog.length * 2 * 44 }}>
        <colgroup><col className="t-appointment-matrix-type" /></colgroup>
        {catalog.map(field => <colgroup key={field.key} span={2} />)}
        <thead>
          <tr>
            <th rowSpan={2} scope="col" className="t-appointment-matrix-type">발령구분</th>
            {catalog.map(field => <th key={field.key} scope="colgroup" colSpan={2} className="t-appointment-matrix-group">{field.label}</th>)}
          </tr>
          <tr>{catalog.map(field => <Fragment key={field.key}>
            <th scope="col" className="t-appointment-matrix-group">사용</th><th scope="col" className="t-appointment-matrix-column">필수</th>
          </Fragment>)}</tr>
        </thead>
        <tbody>{policies.map(type => <tr key={type.code}>
          <th scope="row" className="t-appointment-matrix-type">{type.label}</th>
          {catalog.map(field => {
            if (!field.types.includes(type.code)) {
              return <td key={field.key} colSpan={2} className="t-appointment-matrix-group t-appointment-matrix-na">해당 없음</td>;
            }
            const fixed = field.fixedFor.includes(type.code);
            const value = (drafts.get(type.code) ?? type.fields)[field.key];
            const changed = value !== type.fields[field.key];
            const disabled = fixed || saving || model.publicDemo;
            const fieldLabel = `${type.label} ${field.label}`;
            return <Fragment key={field.key}>
              <td className="t-appointment-matrix-group t-appointment-matrix-toggle" data-changed={changed || undefined}>
                <label>
                  <input type="checkbox" aria-label={`${fieldLabel} 사용`} aria-describedby={fixed ? requiredDescription : undefined}
                    checked={Boolean(value)} disabled={disabled}
                    onChange={event => setField(type, field.key, event.target.checked ? 'OPTIONAL' : undefined)} />
                </label>
              </td>
              <td className="t-appointment-matrix-toggle" data-changed={changed || undefined}>
                <label>
                  <input type="checkbox" aria-label={`${fieldLabel} 필수`} aria-describedby={fixed ? requiredDescription : undefined}
                    checked={value === 'REQUIRED'} disabled={disabled}
                    onChange={event => setField(type, field.key, event.target.checked ? 'REQUIRED' : 'OPTIONAL')} />
                </label>
              </td>
            </Fragment>;
          })}
        </tr>)}</tbody>
      </table>
    </div> : <p className="hint">등록된 발령구분이 없습니다.</p>}
  </div>;
}
