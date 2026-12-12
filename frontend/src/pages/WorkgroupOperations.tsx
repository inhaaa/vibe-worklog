import { useRef, useState } from 'react';
import { WorklogSheet, sheetColumn, sheetEditorColumn } from '../components/WorklogSheet';
import type { WorklogSheetHandle } from '../components/WorklogSheet';
import type { CsrfToken } from '../types';
import type { WorkTimeCatalog } from './WorkTimeCodesTab';
import { useReviewedCommand, useScheduleQuery } from './workgroupApi';
import type { AssignmentReview, Employee, Group, GroupReview } from './workgroupApi';
import { hoursAndMinutes as hours, periodNames } from './selectiveSchedule';

type Props = { date: string; today: string; csrf: CsrfToken; group?: Group; onBusy: (busy: boolean) => void; onSaved: (id: string) => void };
const labels = ['월', '화', '수', '목', '금', '토', '일'];
const initialDays = (group?: Group) =>
  labels.map((_, index) => group?.days.find(day => day.weekday === index + 1)?.codeVersionId ?? '');
function weekDate(date: string, index: number) {
  const result = new Date(date + 'T00:00:00Z');
  result.setUTCDate(result.getUTCDate() + index - (result.getUTCDay() + 6) % 7);
  return result.toISOString().slice(0, 10);
}
function People({ title, rows }: { title: string; rows: Employee[] }) {
  if (!rows.length) return <p>{title} · 0명</p>;
  return <WorklogSheet compact label={title + ' 사원 시트'} title={title} rows={rows} getRowId={person => person.id} find={false}
    columns={[
      sheetColumn<Employee>({ colId: 'number', headerName: '사번', minWidth: 92 }, person => person.number),
      sheetColumn<Employee>({ colId: 'name', headerName: '이름', minWidth: 102 }, person => person.name),
      sheetColumn<Employee>({ colId: 'organization', headerName: '소속', minWidth: 112 }, person => person.organization ?? '—'),
    ]} />;
}
function GroupComparison({ date, preview }: { date: string; preview: GroupReview }) {
  const rows = labels.flatMap((label, index) => [
    { label, date: weekDate(date, index), stage: '변경 전', day: preview.beforeDays.find(day => day.weekday === index + 1) },
    { label, date: weekDate(date, index), stage: '변경 후', day: preview.days.find(day => day.weekday === index + 1) },
  ]);
  const pauseCount = Math.max(...rows.map(row => row.day?.breaks.length ?? 0));
  type Comparison = typeof rows[number];
  return <>
    <p>적용 시작 {date} · {preview.days.some(day => day.workMode === 'SELECTIVE') ? '주간 표준시간 합계' : '주간 소정'} {hours(preview.weeklyMinutes)}</p>
    <WorklogSheet compact label="개정 전후 시간표" rows={rows} getRowId={row => row.label + row.stage} find={false}
      columns={[
        sheetColumn<Comparison>({ colId: 'date', headerName: '날짜', minWidth: 115 }, row => row.date),
        sheetColumn<Comparison>({ colId: 'weekday', headerName: '요일', minWidth: 80 }, row => row.label),
        sheetColumn<Comparison>({ colId: 'stage', headerName: '구분', minWidth: 100 }, row => row.stage),
        sheetColumn<Comparison>({ colId: 'applied', headerName: '적용 여부', minWidth: 105 }, row => row.date < date ? '적용 전' : '적용 대상'),
        sheetColumn<Comparison>({ colId: 'code', headerName: '근무시간코드', minWidth: 130 }, ({ day }) =>
          !day ? '편성 없음' : day.codeVersionId ? day.code : '휴일'),
        sheetColumn<Comparison>({ colId: 'mode', headerName: '근무 방식', minWidth: 103 }, ({ day }) =>
          !day?.codeVersionId ? '—' : day.workMode === 'SELECTIVE' ? '선택근무' : '고정근무'),
        sheetColumn<Comparison>({ colId: 'start', headerName: '시작 시각', minWidth: 104 }, row => row.day?.startTime?.slice(0, 5) || '—'),
        sheetColumn<Comparison>({ colId: 'end', headerName: '종료 시각', minWidth: 104 }, row => row.day?.endTime?.slice(0, 5) || '—'),
        sheetColumn<Comparison>({ colId: 'hours', headerName: '기준 시간', minWidth: 115 }, ({ day }) =>
          day?.codeVersionId ? hours(day.standardMinutes ?? day.minutes) : '—'),
        ...(rows.some(row => row.day?.workMode === 'SELECTIVE') ? [
          sheetColumn<Comparison>({ colId: 'coreStart', headerName: '코어 시작', minWidth: 103 }, row => row.day?.coreStart?.slice(0, 5) || '—'),
          sheetColumn<Comparison>({ colId: 'coreEnd', headerName: '코어 종료', minWidth: 103 }, row => row.day?.coreEnd?.slice(0, 5) || '—'),
          sheetColumn<Comparison>({ colId: 'period', headerName: '정산 기간', minWidth: 190 }, ({ day }) =>
            day?.settlementPeriod ? periodNames[day.settlementPeriod] : '—'),
        ] : []),
        ...Array.from({ length: pauseCount }, (_, i) => (['startTime', 'endTime'] as const).map(key =>
          sheetColumn<Comparison>({ colId: `break-${i}-${key}`, headerName: `휴게 ${i + 1} ${key === 'startTime' ? '시작' : '종료'}`, minWidth: 125 },
            row => row.day?.breaks[i]?.[key]?.slice(0, 5) || '—'))).flat(),
      ]} />
    <div className="wg-impact"><People title="자동 반영" rows={preview.affected} /><People title="당일 다른 조 이동" rows={preview.departing} /><People title="이후 전입 예약" rows={preview.incoming} /></div>
  </>;
}
function Feedback({ errors }: { errors: string[] }) {
  return errors.length ? <ul role="alert" className="wg-errors">{errors.map((err, i) => <li key={i}>{err}</li>)}</ul> : null;
}
export function GroupEditor({ date, today, csrf, group, onSaved, onBusy, onRefresh }: Props & { onRefresh?: () => void }) {
  const catalog = useScheduleQuery<WorkTimeCatalog>('/codes?date=' + date);
  const [name, setName] = useState(group?.name || '');
  const [code, setCode] = useState(group?.code || '');
  const [days, setDays] = useState(() => initialDays(group));
  const [reason, setReason] = useState('');
  const [replace, setReplace] = useState(false);
  const action = useReviewedCommand<GroupReview>('/groups', csrf, onSaved, onBusy);
  const versions = (catalog.data?.codes || []).flatMap(c => c.versions.map(v => ({ ...v, code: c.code, latest: c.versions.find(x => x.effectiveFrom <= date)?.id === v.id })));
  const applicable = versions.filter(v => v.latest && v.enabled);
  const reserved = group?.revisions.find(r => r.validFrom === date);
  const settings = useRef<WorklogSheetHandle>(null);
  const disabled = action.busy || action.uncertain || date < today;
  const config = [{ code, name, reason }];
  type Config = typeof config[number];
  const week = labels.map((label, index) => ({ label, date: weekDate(date, index), codeVersionId: days[index],
    selected: versions.find(item => item.id === days[index]) }));
  type Day = typeof week[number];
  const labelOf = (v: typeof versions[number]) =>
    v.code + ' · ' + v.name + ' (' + v.revision + '차' + (v.workMode === 'SELECTIVE' ? ' · 선택근무' : '') + ')';
  function chooseDay(label: string, id: string) {
    action.clear();
    const index = labels.indexOf(label);
    setDays(current => current.map((old, i) => i === index ? id : old));
  }
  function prepare() {
    if (disabled || !settings.current?.validate()) return;
    void action.preview({ id: group?.id ?? null, code, name, validFrom: date, reason,
      days: days.map((id, index) => ({ weekday: index + 1, codeVersionId: id || null })),
      expectedVersion: group?.version ?? null, replaceRevisionId: replace ? reserved?.id : null });
  }
  function discard() {
    action.clear(); setCode(group?.code ?? ''); setName(group?.name ?? ''); setDays(initialDays(group));
    setReason(''); setReplace(false);
  }
  return <section className="wl-section wg-panel" aria-label="근무조 편성">
    <h2>{group ? group.code + ' · ' + group.name : '새 근무조'}</h2>
    {group && group.revisions.length > 0 && <details><summary>개정 이력 ({group.revisions.length})</summary>
      <WorklogSheet compact label="근무조 개정 이력 시트" rows={group.revisions} getRowId={row => row.id} find={false}
        columns={[
          sheetColumn<Group['revisions'][number]>({ colId: 'date', headerName: '적용 시작일', minWidth: 117 }, row => row.validFrom),
          sheetColumn<Group['revisions'][number]>({ colId: 'revision', headerName: '개정', minWidth: 90 }, row => row.revision + '차'),
          sheetColumn<Group['revisions'][number]>({ colId: 'reason', headerName: '변경 사유', minWidth: 140 }, row => row.reason),
        ]} />
    </details>}
    {group && <p>{group.revision == null ? '이 날짜에 적용할 개정이 없습니다.' : date + ' 기준 ' + group.revision + '차 · ' + group.validFrom + '부터 적용'}</p>}
    {catalog.error && <div role="alert">{catalog.error} <button type="button" className="t-btn" onClick={catalog.refresh}>코드 다시 조회</button></div>}
    <div className="wg-edit-sheets">
      <WorklogSheet compact ref={settings} label="근무조 편집 시트" rows={config} getRowId={() => 'group'} find={false}
        columns={[
          sheetEditorColumn<Config>({ colId: 'code', headerName: '근무조 코드', minWidth: 120 }, row => ({
            label: '근무조 코드', value: row.code, required: true, maxLength: 8, disabled, readOnly: !!group,
            error: !group && row.code && !/^[A-Z0-9]{2,8}$/.test(row.code) ? '영문 대문자와 숫자 2~8자로 입력하세요.' : undefined,
            onChange: value => { action.clear(); setCode(value.toUpperCase()); },
          })),
          sheetEditorColumn<Config>({ colId: 'name', headerName: '근무조명', minWidth: 120 }, row => ({
            label: '근무조명', value: row.name, required: true, maxLength: 120, disabled,
            onChange: value => { action.clear(); setName(value); },
          })),
          sheetEditorColumn<Config>({ colId: 'reason', headerName: '변경 사유', minWidth: 140, flex: 2 }, row => ({
            label: '변경 사유', value: row.reason, required: true, maxLength: 500, disabled,
            onChange: value => { action.clear(); setReason(value); },
          })),
        ]} />
      <WorklogSheet compact label="요일별 근무조 편성 시트" title="요일별 편성" rows={week} getRowId={row => row.label} find={false}
        columns={[
          sheetColumn<Day>({ colId: 'weekday', headerName: '요일', minWidth: 78, width: 78, flex: 0, sortable: false }, row => row.label + '요일'),
          sheetColumn<Day>({ colId: 'date', headerName: '날짜', minWidth: 108, width: 113, flex: 0, sortable: false }, row => row.date),
          sheetEditorColumn<Day>({ colId: 'codeVersionId', headerName: '근무시간코드', minWidth: 165, sortable: false }, row => {
            const selected = row.selected;
            const available = selected && !applicable.some(v => v.id === selected.id) ? [selected, ...applicable] : applicable;
            return {
              label: row.label + '요일 근무시간코드', value: row.codeVersionId, disabled: disabled || !catalog.data,
              options: [['', '휴일'], ...available.map(v => [v.id, labelOf(v)] as const)],
              onChange: value => chooseDay(row.label, value),
            };
          }),
          sheetColumn<Day>({ colId: 'start', headerName: '시작 시각', minWidth: 104, sortable: false }, row => row.selected?.startTime?.slice(0, 5) || '—'),
          sheetColumn<Day>({ colId: 'end', headerName: '종료 시각', minWidth: 104, sortable: false }, row => row.selected?.endTime?.slice(0, 5) || '—'),
          sheetColumn<Day>({ colId: 'hours', headerName: '기준 시간', minWidth: 118, sortable: false }, ({ selected }) =>
            selected ? hours(selected.standardMinutes ?? selected.scheduledMinutes) : '—'),
          ...(week.some(day => day.selected?.workMode === 'SELECTIVE') ? [
            sheetColumn<Day>({ colId: 'coreStart', headerName: '코어 시작', minWidth: 102, sortable: false }, row => row.selected?.coreStart?.slice(0, 5) || '—'),
            sheetColumn<Day>({ colId: 'coreEnd', headerName: '코어 종료', minWidth: 102, sortable: false }, row => row.selected?.coreEnd?.slice(0, 5) || '—'),
            sheetColumn<Day>({ colId: 'period', headerName: '정산 기간', minWidth: 190, sortable: false }, ({ selected }) =>
              selected?.settlementPeriod ? periodNames[selected.settlementPeriod] : '—'),
          ] : []),
        ]} />
    </div>
    {reserved && <label className="wg-check"><input type="checkbox" checked={replace} disabled={disabled}
      onChange={event => { action.clear(); setReplace(event.target.checked); }} />{date}의 {reserved.revision}차 개정 교체</label>}
    <div className="w-sheet-tools">
      <button type="button" className="t-btn" onClick={discard} disabled={disabled}>변경 취소</button>
      <button type="button" className="t-btn" onClick={prepare}
        disabled={disabled || !catalog.data || !/^[A-Z0-9]{2,8}$/.test(code) || !name.trim() || !reason.trim() || !days.some(Boolean)}>개정 미리보기</button>
    </div>
    {date < today && <p>과거 근무조는 조회할 수 있습니다. 개정하려면 오늘 이후 날짜를 선택하세요.</p>}
    {action.error && <p role="alert">{action.error}</p>}
    {group && onRefresh && !action.uncertain && (action.error || Boolean(action.review?.conflicts.length)) &&
      <button type="button" className="t-btn" onClick={onRefresh}>입력을 초기화하고 최신 근무조 조회</button>}
    {action.review && <section aria-label="근무조 개정 미리보기" className="wg-review"><h3>근무조 개정 미리보기</h3>
      <GroupComparison date={date} preview={action.review} />
      <Feedback errors={action.review.conflicts} />
      {action.review.token && !action.review.conflicts.length && <button type="button" className="t-btn primary" disabled={action.busy} onClick={action.save}>{action.uncertain ? '같은 명령으로 저장 확인' : '개정 저장'}</button>}
    </section>}
  </section>;
}

export function MemberAssignment({ date, today, csrf, group, initialQuery, onSaved, onBusy }: Props & { initialQuery: string }) {
  const [q, setQ] = useState(initialQuery);
  const [filter, setFilter] = useState(initialQuery);
  const [page, setPage] = useState(0);
  const [chosen, setChosen] = useState<Employee[]>([]);
  const [replace, setReplace] = useState<string[]>([]);
  const [reason, setReason] = useState('');
  const result = useScheduleQuery<Employee[]>('/employees?' + new URLSearchParams({ date, q: filter, page: String(page) }));
  const action = useReviewedCommand<AssignmentReview>('/assignments', csrf, id => {
    setChosen([]); setReason(''); setReplace([]); result.refresh(); onSaved(id);
  }, onBusy);
  function select(person: Employee) {
    action.clear(); setReplace([]);
    setChosen(prev => prev.some(p => p.id === person.id) ? prev.filter(p => p.id !== person.id) : [...prev, person]);
  }
  function prepare() {
    if (!group || date < today || !reason.trim() || !chosen.length || action.busy || action.uncertain) return;
    void action.preview({ groupId: group.id, validFrom: date, employeeIds: chosen.map(p => p.id),
      replaceAssignmentIds: replace, reason });
  }
  return <section className="wl-section wg-panel" aria-label="근무조 사원 배정">
    <h2>사원 배정</h2>
    <fieldset disabled={action.busy || action.uncertain}>
      <form className="wg-filter" onSubmit={e => { e.preventDefault(); setPage(0); setFilter(q.trim()); result.refresh(); }}>
        <label>사원 검색<input value={q} onChange={e => setQ(e.target.value)} placeholder="사번, 이름 또는 소속" /></label>
        <button className="t-btn" type="submit">조회</button></form>
      {result.error ? <div role="alert">{result.error} <button className="t-btn" type="button" onClick={result.refresh}>다시 조회</button></div>
        : result.data ? <WorklogSheet compact label="사원 배정 시트" rows={result.data} getRowId={person => person.id}
          rowNumberOffset={page * 50} find={false} emptyMessage="조회된 사원이 없습니다."
          selectedIds={new Set(chosen.map(person => person.id))}
          isRowSelectable={person => date >= today && (chosen.length < 50 || chosen.some(row => row.id === person.id))}
          selectionLabel={person => person.number + ' ' + person.name + ' 선택'}
          onSelectionChange={ids => {
            if (action.busy || action.uncertain) return;
            const pagePeople = result.data ?? [];
            const pageIds = new Set(pagePeople.map(person => person.id));
            const next = new Set([...chosen.filter(person => !pageIds.has(person.id)).map(person => person.id), ...ids]);
            if (next.size > 50) return;
            if (next.size === chosen.length && chosen.every(person => next.has(person.id))) return;
            action.clear(); setReplace([]);
            const byId = new Map([...chosen, ...pagePeople].map(person => [person.id, person]));
            setChosen([...next].flatMap(id => byId.get(id) ?? []));
          }} pagination={(page > 0 || result.data.length === 50) && <div className="w-sheet-tools">
            <button type="button" className="t-btn" disabled={!page} onClick={() => setPage(page - 1)}>이전</button>
            <span>{page + 1}페이지</span><button type="button" className="t-btn" disabled={result.data.length !== 50} onClick={() => setPage(page + 1)}>다음</button>
          </div>}
          columns={[
            sheetColumn<Employee>({ colId: 'number', headerName: '사번', minWidth: 95 }, row => row.number),
            sheetColumn<Employee>({ colId: 'name', headerName: '이름', minWidth: 100 }, row => row.name),
            sheetColumn<Employee>({ colId: 'org', headerName: '소속', minWidth: 122 }, row => row.organization || '소속 미등록'),
            sheetColumn<Employee>({ colId: 'current', headerName: '현재 근무조', minWidth: 132 }, row => row.currentGroup || '근무 미배정'),
            sheetColumn<Employee>({ colId: 'history', headerName: '배정 이력', minWidth: 95 }, row =>
              <a href={'/admin/employees/' + row.id + '/schedule'}>조회</a>),
          ]} /> : <p role="status">사원 조회 중</p>}
      <p>선택 {chosen.length}/50명{group && ' · 배정할 근무조 ' + group.code + ' ' + group.name} · 적용 시작 {date}</p>
      {chosen.length > 0 && <ul className="wg-chosen">{chosen.map(p => <li key={p.id}>{p.number} {p.name}
        <button type="button" aria-label={p.name + ' 선택 해제'} onClick={() => select(p)}>×</button></li>)}</ul>}
      {replace.length > 0 && <p>교체할 예약 {replace.length}건</p>}
      {chosen.length > 0 && <WorklogSheet compact label="사원 배정 입력 시트" rows={[{ reason }]} getRowId={() => 'assignment'} find={false}
        columns={[
          sheetColumn<{ reason: string }>({ colId: 'date', headerName: '적용 시작일', minWidth: 115 }, () => date),
          sheetColumn<{ reason: string }>({ colId: 'code', headerName: '근무조 코드', minWidth: 125 }, () => group?.code ?? '—'),
          sheetColumn<{ reason: string }>({ colId: 'group', headerName: '배정할 근무조', minWidth: 135 }, () => group?.name ?? '—'),
          sheetEditorColumn<{ reason: string }>({ colId: 'reason', headerName: '배정 사유', minWidth: 145, flex: 2 }, row => ({
            label: '배정 사유', value: row.reason, maxLength: 500, required: true, disabled: action.busy || action.uncertain,
            onChange: value => { action.clear(); setReason(value); },
          })),
        ]} />}
      <div className="w-sheet-tools">
        <button type="button" className="t-btn" disabled={!chosen.length || action.busy || action.uncertain}
          onClick={() => { action.clear(); setChosen([]); setReplace([]); setReason(''); }}>변경 취소</button>
        <button type="button" className="t-btn" onClick={prepare} disabled={date < today || !group || !chosen.length || !reason.trim()}>배정 미리보기</button>
      </div>
    </fieldset>
    {!group && <p>사원에게 배정할 근무조를 선택하세요.</p>}
    {date < today && <p>과거 배정은 조회할 수 있습니다. 변경하려면 오늘 이후 날짜를 선택하세요.</p>}
    {action.error && <p role="alert">{action.error}</p>}
    {action.review && <section className="wg-review" aria-label="사원 배정 미리보기"><h3>사원 배정 미리보기</h3>
      <WorklogSheet compact label="사원 배정 미리보기 시트" rows={action.review.rows} getRowId={row => row.employeeId} find={false}
        columns={[
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'number', headerName: '사번', minWidth: 88 }, row => row.number),
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'name', headerName: '이름', minWidth: 93 }, row => row.name),
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'previous', headerName: '기존 배정', minWidth: 116 }, row => row.currentGroup ?? '근무 미배정'),
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'lastDay', headerName: '기존 종료일', minWidth: 104 }, row => row.lastDay ?? '—'),
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'next', headerName: '새 근무조', minWidth: 113 }, row => row.newGroup),
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'firstDay', headerName: '적용 시작일', minWidth: 104 }, row => row.firstDay),
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'nextStart', headerName: '다음 예약', minWidth: 104 }, row => row.nextStart ?? '없음'),
          sheetColumn<AssignmentReview['rows'][number]>({ colId: 'conflict', headerName: '충돌', minWidth: 105 }, row => row.conflict ?? '—'),
          ...(action.review.rows.some(row => row.assignmentId && row.conflict) ? [
            sheetColumn<AssignmentReview['rows'][number]>({ colId: 'replace', headerName: '예약 교체', minWidth: 94, cellClass: 'w-sheet-center' }, row => {
              if (!row.assignmentId || !row.conflict) return null;
              const id = row.assignmentId;
              return <input type="checkbox" className="t-sheet-check" aria-label={row.name + ' 예약 교체'}
                disabled={action.busy || action.uncertain} checked={replace.includes(id)}
                onChange={event => setReplace(prev => event.target.checked ? [...prev, id] : prev.filter(item => item !== id))} />;
            }),
          ] : []),
        ]} />
      <Feedback errors={action.review.conflicts} />
      {action.review.token && !action.review.conflicts.length && <button className="t-btn primary" disabled={action.busy} onClick={action.save}>{action.uncertain ? '같은 명령으로 저장 확인' : '배정 저장'}</button>}
    </section>}
  </section>;
}
