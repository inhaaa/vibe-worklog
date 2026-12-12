import { useEffect, useRef, useState } from 'react';
import { WorklogSheet, sheetColumn, sheetEditorColumn } from '../components/WorklogSheet';
import type { SheetEditorField, WorklogSheetHandle } from '../components/WorklogSheet';
import type { CsrfToken } from '../types';
import { hoursAndMinutes as hm, periodNames, type WorkMode, type WorkPolicy, type SettlementPeriod } from './selectiveSchedule';
import './WorkTimeCodesTab.css';

const endpoint = '/admin/schedules/workgroups/codes';
type BreakKind = 'REGULAR' | 'BEFORE' | 'AFTER';
type Pause = {kind:BreakKind; start:string; end:string};
type PauseRow = Pause & { id: string };
type GroupUse = {groupId:string; code:string; name:string};
export type WorkTimeCodeVersion = WorkPolicy & {
  id:string; revision:number; effectiveFrom:string; enabled:boolean; name:string;
  startTime:string; endTime:string; beforeStart:string|null; beforeEnd:string|null;
  afterStart:string|null; afterEnd:string|null; breaks:Pause[]; scheduledMinutes:number;
  overtimeMinutes:number; reason:string; groups:GroupUse[];
};
export type WorkTimeCode = {id:string; code:string; version:number; versions:WorkTimeCodeVersion[]};
export type WorkTimeCatalog = {date:string; codes:WorkTimeCode[]};
type Csrf = Pick<CsrfToken,'headerName'|'token'>;
type Props = {date:string; today?:string; csrf:Csrf; onSaved?:()=>void; onBusy?:(busy:boolean)=>void};
type Times = {startTime:string; endTime:string; beforeStart:string; beforeEnd:string; afterStart:string; afterEnd:string};
const labels:Record<BreakKind,string> = {REGULAR:'정규 휴게',BEFORE:'출근 전 연장 휴게',AFTER:'퇴근 후 연장 휴게'};
const time = (value:string|null|undefined) => value?.slice(0,5) ?? '';
function span(start:string,end:string) {
  function minutes(value:string) { const [h,m]=value.split(':').map(Number); return h*60+m; }
  return Math.max(0,minutes(end)-minutes(start)) || 0;
}
function Editor({date,today,code,version,csrf,finish,cancel,onBusy}:{date:string;today:string;code?:WorkTimeCode;version?:WorkTimeCodeVersion;
  csrf:Csrf;finish:(id:string)=>void;cancel:()=>void;onBusy:(busy:boolean)=>void}) {
  const [key,setKey]=useState(code?.code??'');
  const [name,setName]=useState(version?.name??'');
  const [effective,setEffective]=useState(date);
  const [enabled,setEnabled]=useState(version?.enabled??true);
  const [workMode,setWorkMode]=useState<WorkMode>(version?.workMode ?? 'FIXED');
  const [useCore,setUseCore]=useState(Boolean(version?.coreStart));
  const [coreStart,setCoreStart]=useState(time(version?.coreStart));
  const [coreEnd,setCoreEnd]=useState(time(version?.coreEnd));
  const [standardMinutes,setStandardMinutes]=useState(String(version?.standardMinutes ?? 480));
  const [period,setPeriod]=useState<SettlementPeriod>(version?.settlementPeriod ?? 'CALENDAR_MONTH');
  const selective=workMode==='SELECTIVE';
  const [reason,setReason]=useState('');
  const [confirmed,setConfirmed]=useState('');
  const attempt=useRef('');
  const sending=useRef(false);
  const [uncertain,setUncertain]=useState(false);
  const [times,setTimes]=useState<Times>({startTime:time(version?.startTime)||'09:00',endTime:time(version?.endTime)||'18:00',
    beforeStart:time(version?.beforeStart),beforeEnd:time(version?.beforeEnd),afterStart:time(version?.afterStart),afterEnd:time(version?.afterEnd)});
  const [windows,setWindows]=useState({BEFORE:!!version?.beforeStart,AFTER:!!version?.afterStart});
  const [breaks, setBreaks] = useState<PauseRow[]>(() => (version?.breaks
    ?? [{ kind: 'REGULAR', start: '12:00', end: '13:00' } as const]).map(pause => ({
    ...pause, id: crypto.randomUUID(), start: time(pause.start), end: time(pause.end),
  })));
  const settings = useRef<WorklogSheetHandle>(null);
  const intervals = useRef<WorklogSheetHandle>(null);
  const [error,setError]=useState('');
  const [pending,setPending]=useState(false);
  const reserved=code?.versions.find(v=>v.effectiveFrom===effective);
  const regular=span(times.startTime,times.endTime);
  const paused=(kind:BreakKind)=>breaks.filter(b=>b.kind===kind).reduce((sum,b)=>sum+span(b.start,b.end),0);
  const overtime=(windows.BEFORE ? span(times.beforeStart,times.beforeEnd)-paused('BEFORE'):0)
    +(windows.AFTER ? span(times.afterStart,times.afterEnd)-paused('AFTER'):0);

  const locked = pending || uncertain;
  const toggle = [['no', '사용 안 함'], ['yes', '사용']] as const;
  const fields: SheetEditorField[] = [
    { label: '코드', value: key, onChange: value => setKey(value.toUpperCase()), readOnly: Boolean(code), required: true, maxLength: 8,
      error: !code && key && !/^[A-Z0-9]{2,8}$/.test(key) ? '영문 대문자와 숫자 2~8자로 입력하세요.' : undefined },
    { label: '코드명', value: name, onChange: setName, required: true, maxLength: 120 },
    { label: '사용 시작일', value: effective, onChange: value => { setEffective(value); setConfirmed(''); }, type: 'date', min: today, required: true },
    { label: '사용 상태', value: enabled ? 'yes' : 'no', onChange: value => setEnabled(value === 'yes'), options: [['yes', '사용'], ['no', '사용 중지']] },
    { label: '근무 방식', value: workMode, onChange: value => setWorkMode(value as WorkMode), options: [['FIXED', '고정근무'], ['SELECTIVE', '선택근무']] },
    ...(selective ? [
      { label: '코어시간 사용', value: useCore ? 'yes' : 'no', onChange: (value: string) => setUseCore(value === 'yes'), options: toggle },
      { label: '표준 1일 근로시간(분)', value: standardMinutes, onChange: setStandardMinutes, type: 'number' as const,
        min: 1, max: String(Math.max(0, regular - paused('REGULAR'))), required: true },
      { label: '정산 기간', value: period, onChange: (value: string) => setPeriod(value as SettlementPeriod),
        options: [['CALENDAR_MONTH', periodNames.CALENDAR_MONTH], ['ISO_WEEK', periodNames.ISO_WEEK]] as const },
    ] : [
      { label: '출근 전 연장 허용', value: windows.BEFORE ? 'yes' : 'no',
        onChange: (value: string) => setWindows(current => ({...current, BEFORE: value === 'yes'})), options: toggle },
      { label: '퇴근 후 연장 허용', value: windows.AFTER ? 'yes' : 'no',
        onChange: (value: string) => setWindows(current => ({...current, AFTER: value === 'yes'})), options: toggle },
    ]),
    { label: '변경 사유', value: reason, onChange: setReason, required: true, maxLength: 500 },
  ];
  type Interval = { id: string; label: string; start: SheetEditorField; end: SheetEditorField; remove?: () => void };
  const timeField = (label: string, value: string, onChange: (value: string) => void, min?: string, max?: string): SheetEditorField =>
    ({ label, value, onChange, type: 'time', step: 60, required: true, min, max, disabled: locked });
  function interval(id: string, label: string, start: keyof Times, end: keyof Times, startLabel: string, endLabel: string): Interval {
    const update = (key: keyof Times) => (value: string) => setTimes(previous => ({ ...previous, [key]: value }));
    return { id, label, start: timeField(startLabel, times[start], update(start)), end: timeField(endLabel, times[end], update(end)) };
  }
  const activeBreaks = breaks.filter(pause => pause.kind === 'REGULAR' || (!selective && windows[pause.kind]));
  const timeRows: Interval[] = [
    interval('regular', selective ? '선택 가능 시간' : '정규 근무', 'startTime', 'endTime',
      selective ? '선택 가능 시작' : '정규 출근', selective ? '선택 가능 종료' : '정규 퇴근'),
    ...(selective && useCore ? [{
      id: 'core', label: '코어시간',
      start: timeField('코어 시작', coreStart, setCoreStart, times.startTime, times.endTime),
      end: timeField('코어 종료', coreEnd, setCoreEnd, times.startTime, times.endTime),
    }] : []),
    ...(!selective && windows.BEFORE ? [interval('before', '출근 전 연장', 'beforeStart', 'beforeEnd', '출근 전 허용 시작', '출근 전 허용 종료')] : []),
    ...(!selective && windows.AFTER ? [interval('after', '퇴근 후 연장', 'afterStart', 'afterEnd', '퇴근 후 허용 시작', '퇴근 후 허용 종료')] : []),
    ...activeBreaks.map((pause, index) => {
      const ordinal = activeBreaks.slice(0, index + 1).filter(item => item.kind === pause.kind).length;
      const label = labels[pause.kind] + ' ' + ordinal;
      const update = (key: 'start' | 'end') => (value: string) =>
        setBreaks(rows => rows.map(row => row.id === pause.id ? { ...row, [key]: value } : row));
      return { id: pause.id, label, start: timeField(label + ' 시작', pause.start, update('start')),
        end: timeField(label + ' 종료', pause.end, update('end')),
        remove: () => setBreaks(rows => rows.filter(row => row.id !== pause.id)) };
    }),
  ];
  function addPause(kind: BreakKind) {
    setBreaks(rows => [...rows, { id: crypto.randomUUID(), kind, start: '', end: '' }]);
  }
  async function submit() {
    if(sending.current || (reserved && confirmed!==reserved.id))return;
    if (!uncertain && (!settings.current?.validate() || !intervals.current?.validate())) return;
    if (!uncertain && !code && !/^[A-Z0-9]{2,8}$/.test(key)) {
      setError('코드는 영문 대문자와 숫자 2~8자로 입력하세요.');
      settings.current?.focusCell('코드', 'value');
      return;
    }
    sending.current=true;
    setError('');setPending(true);onBusy(true);
    if(!uncertain) attempt.current=JSON.stringify({id:code?.id??null,expectedVersion:code?.version??null,code:key,name,effectiveFrom:effective,
      enabled,workMode,startTime:times.startTime,endTime:times.endTime,coreStart:selective&&useCore?coreStart:null,
      coreEnd:selective&&useCore?coreEnd:null,standardMinutes:selective?Number(standardMinutes):null,settlementPeriod:selective?period:null,
      beforeStart:!selective&&windows.BEFORE?times.beforeStart:null,beforeEnd:!selective&&windows.BEFORE?times.beforeEnd:null,
      afterStart:!selective&&windows.AFTER?times.afterStart:null,afterEnd:!selective&&windows.AFTER?times.afterEnd:null,
      breaks:activeBreaks.map(({ kind, start, end }) => ({ kind, start, end })),reason,commandId:crypto.randomUUID(),replaceVersionId:reserved?.id??null});
    try {
      const response=await fetch(endpoint,{method:'POST',credentials:'same-origin',cache:'no-store',
        headers:{'Content-Type':'application/json','Accept':'application/json',[csrf.headerName]:csrf.token},
        body:attempt.current});
      const result=await response.json().catch(()=>({}));
      if(response.redirected || response.status===401 || response.status===403) {
        setUncertain(false);setError('로그인 상태와 근무 설정 권한을 확인해 주세요.');onBusy(false);return;
      }
      if(response.status>=400 && response.status<500) {
        setUncertain(false);setError(result.message||'입력 내용을 확인해 주세요.');onBusy(false);return;
      }
      if(!response.ok || !result.id)throw new Error();
      onBusy(false);
      finish(result.id);
    } catch {
      setUncertain(true);setError('저장 결과를 확인할 수 없습니다. 같은 명령으로 다시 확인해 주세요.');
    } finally {sending.current=false;setPending(false);}
  }
  return <section className="wg-edit-sheets" aria-label={code ? '근무시간코드 개정' : '근무시간코드 등록'}>
    <WorklogSheet compact ref={settings} label="근무시간코드 편집 시트" title={code ? '코드 개정' : '새 코드'}
      rows={fields} getRowId={field => field.label} find={false}
      columns={[
        sheetColumn<SheetEditorField>({ colId: 'label', headerName: '항목', minWidth: 144, flex: 1 }, row => row.label),
        sheetEditorColumn<SheetEditorField>({ colId: 'value', headerName: '입력값', minWidth: 144, flex: 2 }, row => ({ ...row, disabled: locked })),
      ]} />
    <WorklogSheet compact ref={intervals} label="근무시간·휴게 시트" title="근무시간·휴게" rows={timeRows}
      getRowId={row => row.id} find={false} actions={<div className="w-sheet-tools">
        <button className="t-btn" type="button" disabled={locked} onClick={() => addPause('REGULAR')}>정규 휴게 추가</button>
        {!selective && windows.BEFORE && <button className="t-btn" type="button" disabled={locked} onClick={() => addPause('BEFORE')}>출근 전 연장 휴게 추가</button>}
        {!selective && windows.AFTER && <button className="t-btn" type="button" disabled={locked} onClick={() => addPause('AFTER')}>퇴근 후 연장 휴게 추가</button>}
      </div>} columns={[
        sheetColumn<Interval>({ colId: 'kind', headerName: '구분', minWidth: 124 }, row => row.label),
        sheetEditorColumn<Interval>({ colId: 'start', headerName: '시작', minWidth: 112 }, row => row.start),
        sheetEditorColumn<Interval>({ colId: 'end', headerName: '종료', minWidth: 112 }, row => row.end),
        sheetColumn<Interval>({ colId: 'delete', headerName: '행 삭제', minWidth: 70, flex: 0 }, row => row.remove &&
          <button type="button" className="wg-sheet-link" aria-label={row.label + ' 삭제'} disabled={locked} onClick={row.remove}>삭제</button>),
      ]} />
    {!selective && <p className="wt-totals"><span>정규 구간 {hm(regular)}</span><span>예정 휴게 {hm(paused('REGULAR'))}</span>
      <strong>소정시간 {hm(Math.max(0, regular - paused('REGULAR')))}</strong>
      <strong>최대 신청 가능 시간 {hm(Math.max(0, overtime))}</strong></p>}
    {reserved && <label className="wg-check"><input type="checkbox" checked={confirmed === reserved.id} disabled={locked}
      onChange={event => setConfirmed(event.target.checked ? reserved.id : '')} />{effective} 적용 예약 v{reserved.revision} 정정</label>}
    <div className="w-sheet-tools" role="group" aria-label="근무시간코드 저장">
      <button type="button" className="t-btn primary" disabled={pending || (!!reserved && confirmed !== reserved.id)} onClick={submit}>
        {uncertain ? '저장 결과 다시 확인' : '저장'}</button>
      <button type="button" className="t-btn" disabled={pending} onClick={() => { onBusy(false); cancel(); }}>
        {uncertain ? '조회로 돌아가기' : '변경 취소'}</button>
    </div>
    {error && <p role="alert">{error}</p>}
  </section>;
}

export function WorkTimeCodesTab({date,today=date,csrf,onSaved,onBusy}:Props) {
  const [rows,setRows]=useState<WorkTimeCode[]>([]);
  const [refresh,setRefresh]=useState(0);
  const [selected,setSelected]=useState('');
  const [editing,setEditing]=useState(false);
  const [source,setSource]=useState<WorkTimeCodeVersion>();
  const [busy,setBusy]=useState(false);
  const [search,setSearch]=useState('');
  const [message,setMessage]=useState('');
  const [error,setError]=useState('');
  const [loading,setLoading]=useState(true);
  useEffect(()=>{
    const abort=new AbortController();
    setLoading(true);setError('');setEditing(false);
    async function load() {
      try {
        const response=await fetch(endpoint+'?'+new URLSearchParams({date}),{signal:abort.signal,cache:'no-store',credentials:'same-origin',
          headers:{Accept:'application/json'}});
        if(response.redirected || response.status===401 || response.status===403)throw new Error('로그인 상태와 근무 설정 권한을 확인해 주세요.');
        const result=await response.json().catch(()=>({}));
        if(!response.ok || !Array.isArray(result.codes))throw new Error(result.message??'근무시간코드를 조회하지 못했습니다.');
        if(!abort.signal.aborted)setRows(result.codes);
      } catch(cause) {if(!abort.signal.aborted){setRows([]);setError(cause instanceof Error && !(cause instanceof TypeError)?cause.message:'조회 연결을 확인하고 다시 시도해 주세요.');}}
      finally {if(!abort.signal.aborted)setLoading(false);}
    }
    void load();
    return ()=>abort.abort();
  },[date,refresh]);
  const code=rows.find(r=>r.id===selected);
  const effective=(row:WorkTimeCode)=>row.versions.find(v=>v.effectiveFrom<=date);
  const displayVersion=(row:WorkTimeCode)=>effective(row)??row.versions.find(v=>v.effectiveFrom===row.versions.at(-1)?.effectiveFrom);
  const version=code && displayVersion(code);
  const term=search.trim().toLowerCase();
  const visible=rows.filter(r=>r.code.toLowerCase().includes(term)||r.versions.some(v=>v.name.toLowerCase().includes(term)));
  function started(value:boolean){setBusy(value);onBusy?.(value);}
  function finish(id:string) {
    setSelected(id);setEditing(false);setMessage('근무시간코드를 저장했습니다.');setRefresh(x=>x+1);onSaved?.();
  }
  const selectCode = (row: WorkTimeCode) => {
    setSelected(row.id); setEditing(false); setMessage('');
  };
  return <section className="wt-panel" aria-label="근무시간코드 설정">
    {loading && <p role="status">조회 중…</p>}
    {message && <p role="status">{message}</p>}
    {error && <p role="alert">{error} <button className="t-btn" type="button" onClick={() => setRefresh(x => x + 1)}>다시 조회</button></p>}
    {!loading && !error && <>
      <WorklogSheet compact label="근무시간코드 시트" title="근무시간코드" rows={visible} getRowId={row => row.id}
        count={rows.length} find={false}
        emptyMessage={rows.length ? '검색 결과가 없습니다.' : '등록된 근무시간코드가 없습니다.'}
        actions={<div className="w-sheet-tools">
          <input aria-label="코드 검색" type="search" className="t-input" value={search} placeholder="코드 또는 이름"
            disabled={busy} onChange={event => setSearch(event.target.value)} />
          <button type="button" className="t-btn" disabled={busy} onClick={() => {
            setSelected(''); setSource(undefined); setMessage(''); setEditing(true);
          }}>코드 등록</button>
        </div>} columns={[
          sheetColumn<WorkTimeCode>({ colId: 'code', headerName: '코드', minWidth: 90 }, row =>
            <button type="button" className="wg-sheet-link" aria-pressed={row.id === selected} aria-label={row.code + ' ' + (displayVersion(row)?.name ?? '')}
              disabled={busy} onClick={() => selectCode(row)}>{row.code}</button>),
          sheetColumn<WorkTimeCode>({ colId: 'name', headerName: '코드명', minWidth: 145 }, row => displayVersion(row)?.name ?? '—'),
          sheetColumn<WorkTimeCode>({ colId: 'mode', headerName: '근무 방식', minWidth: 106 }, row =>
            displayVersion(row)?.workMode === 'SELECTIVE' ? '선택근무' : '고정근무'),
          sheetColumn<WorkTimeCode>({ colId: 'date', headerName: '사용 시작일', minWidth: 116 }, row => displayVersion(row)?.effectiveFrom ?? '—'),
          sheetColumn<WorkTimeCode>({ colId: 'start', headerName: '시작', minWidth: 88 }, row => time(displayVersion(row)?.startTime) || '—'),
          sheetColumn<WorkTimeCode>({ colId: 'end', headerName: '종료', minWidth: 88 }, row => time(displayVersion(row)?.endTime) || '—'),
          sheetColumn<WorkTimeCode>({ colId: 'status', headerName: '사용 상태', minWidth: 104 }, row => {
            const current = effective(row); return !current ? '사용 예정' : current.enabled ? '사용' : '사용 중지';
          }),
        ]} />
      {editing ? <Editor key={code?.id ?? 'new'} today={today} date={source?.effectiveFrom ?? (date < today ? today : date)}
        code={code} version={source ?? version} csrf={csrf} onBusy={started} finish={finish}
        cancel={() => { setEditing(false); setRefresh(value => value + 1); }} />
        : code && version && <section className="wg-edit-sheets" aria-label="코드 상세">
          <WorklogSheet compact label="근무시간코드 이력 시트" title={code.code + ' · ' + version.name}
            rows={code.versions} getRowId={row => row.id} find={false}
            actions={<button type="button" className="t-btn" onClick={() => { setSource(undefined); setEditing(true); setMessage(''); }}>코드 개정</button>}
            columns={[
              sheetColumn<WorkTimeCodeVersion>({ colId: 'revision', headerName: '버전', minWidth: 70 }, row => 'v' + row.revision),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'date', headerName: '사용 시작일', minWidth: 112 }, row => row.effectiveFrom),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'enabled', headerName: '상태', minWidth: 92 }, row => row.enabled ? '사용' : '사용 중지'),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'mode', headerName: '근무 방식', minWidth: 110 }, row =>
                row.workMode === 'SELECTIVE' ? '선택근무' : '고정근무'),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'start', headerName: '시작 시각', minWidth: 104 }, row => time(row.startTime)),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'end', headerName: '종료 시각', minWidth: 104 }, row => time(row.endTime)),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'hours', headerName: '기준 시간', minWidth: 115 }, row => hm(row.standardMinutes ?? row.scheduledMinutes)),
              ...(code.versions.some(row => row.workMode === 'SELECTIVE') ? [
                sheetColumn<WorkTimeCodeVersion>({ colId: 'coreStart', headerName: '코어 시작', minWidth: 105 }, row => time(row.coreStart) || '없음'),
                sheetColumn<WorkTimeCodeVersion>({ colId: 'coreEnd', headerName: '코어 종료', minWidth: 105 }, row => time(row.coreEnd) || '없음'),
                sheetColumn<WorkTimeCodeVersion>({ colId: 'period', headerName: '정산 기간', minWidth: 190 }, row =>
                  row.settlementPeriod ? periodNames[row.settlementPeriod] : '—'),
              ] : []),
              ...Array.from({ length: Math.max(0, ...code.versions.map(row => row.breaks.length)) }, (_, i) => [
                sheetColumn<WorkTimeCodeVersion>({ colId: 'breakKind' + i, headerName: `휴게 ${i + 1} 구분`, minWidth: 155 },
                  row => row.breaks[i] ? labels[row.breaks[i].kind] : '—'),
                sheetColumn<WorkTimeCodeVersion>({ colId: 'breakStart' + i, headerName: `휴게 ${i + 1} 시작`, minWidth: 120 },
                  row => time(row.breaks[i]?.start) || '—'),
                sheetColumn<WorkTimeCodeVersion>({ colId: 'breakEnd' + i, headerName: `휴게 ${i + 1} 종료`, minWidth: 120 },
                  row => time(row.breaks[i]?.end) || '—'),
              ]).flat(),
              ...(code.versions.some(row => row.beforeStart || row.afterStart) ? [
                ...(['beforeStart','beforeEnd','afterStart','afterEnd'] as const).map((key, i) =>
                  sheetColumn<WorkTimeCodeVersion>({ colId: key,
                    headerName: ['출근 전 연장 시작', '출근 전 연장 종료', '퇴근 후 연장 시작', '퇴근 후 연장 종료'][i], minWidth: 151 },
                    row => time(row[key]) || '—')),
                sheetColumn<WorkTimeCodeVersion>({ colId: 'overtime', headerName: '최대 연장 시간', minWidth: 140 }, row =>
                  row.workMode === 'SELECTIVE' ? '—' : hm(row.overtimeMinutes)),
              ] : []),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'groups', headerName: '조회일 사용 근무조', minWidth: 146 }, row =>
                row.groups?.map(group => group.code + ' ' + group.name).join(', ') || '없음'),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'reason', headerName: '변경 사유', minWidth: 130 }, row => row.reason || '—'),
              sheetColumn<WorkTimeCodeVersion>({ colId: 'replace', headerName: '예약 정정', minWidth: 125 }, row =>
                code.versions.find(candidate => candidate.effectiveFrom === row.effectiveFrom)?.id === row.id && row.effectiveFrom >= today &&
                <button type="button" className="wg-sheet-link" onClick={() => { setSource(row); setEditing(true); setMessage(''); }}>
                  v{row.revision} 적용 예약 정정</button>),
            ]} />
        </section>}
    </>}
  </section>;
}
