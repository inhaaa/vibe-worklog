import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { employmentStatusName } from '../components/EmployeeHeader';
import { requestJson } from '../transport';

interface Match {
  employeeId: string; employeeNo: string; employeeName: string; organizationName: string | null; status: string;
}
interface SearchResult { rows: Match[]; page: number; hasNext: boolean }

export function PersonnelLookup({ employeeName, busy = false }: { employeeName?: string; busy?: boolean }) {
  const listId = useId();
  const [editing, setEditing] = useState(!employeeName);
  const [input, setInput] = useState('');
  const [result, setResult] = useState<SearchResult | null>(null);
  const [active, setActive] = useState(-1);
  const [searching, setSearching] = useState(false);
  const [error, setError] = useState('');
  const inputRef = useRef<HTMLInputElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const restoreFocus = useRef(false);
  const options = useRef<(HTMLAnchorElement | null)[]>([]);
  const request = useRef<AbortController | null>(null);
  const composing = useRef(false);
  const rows = result?.rows ?? [];

  useEffect(() => () => request.current?.abort(), []);
  useLayoutEffect(() => {
    if (editing && employeeName) inputRef.current?.focus();
    if (!editing && restoreFocus.current) trigger.current?.focus();
    restoreFocus.current = false;
  }, [editing, employeeName]);

  async function search(value: string, page: number) {
    request.current?.abort();
    request.current = null;
    setActive(-1);
    setError('');
    const q = value.trim();
    if (!q) { setSearching(false); setResult(null); return; }
    if (page === 0) setResult(null);
    const controller = new AbortController();
    request.current = controller;
    setSearching(true);
    try {
      const params = new URLSearchParams({ q, page: String(page) });
      const data = await requestJson<SearchResult>('/admin/employees/personnel/search?' + params.toString(), undefined, controller.signal);
      if (request.current !== controller || controller.signal.aborted) return;
      setResult(data);
    } catch {
      if (!controller.signal.aborted) { setResult(null); setError('사원을 검색하지 못했습니다. 다시 입력해 주세요.'); }
    } finally {
      if (request.current === controller) setSearching(false);
    }
  }

  function dismiss(refocus: boolean) {
    request.current?.abort();
    request.current = null;
    setSearching(false);
    setActive(-1);
    setInput('');
    setResult(null);
    setError('');
    composing.current = false;
    if (employeeName) {
      restoreFocus.current = refocus;
      setEditing(false);
    }
  }

  function keyboard(event: KeyboardEvent<HTMLInputElement>) {
    if (composing.current || event.nativeEvent.isComposing || event.keyCode === 229) return;
    if (event.key === 'Escape') {
      if (!employeeName && !input) return;
      event.preventDefault(); event.stopPropagation();
      dismiss(true);
    } else if (event.key === 'Enter' && rows.length && !searching && !busy) {
      event.preventDefault();
      options.current[Math.max(0, active)]?.click();
    } else if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && rows.length && !searching) {
      event.preventDefault();
      const next = event.key === 'ArrowDown' ? (active + 1) % rows.length
        : active <= 0 ? rows.length - 1 : active - 1;
      setActive(next);
      options.current[next]?.scrollIntoView?.({ block: 'nearest' });
    }
  }

  const searchInput = <input ref={inputRef} id={`${listId}-input`} type={employeeName ? 'text' : 'search'}
      role="combobox" aria-label={employeeName ? '사원 검색' : undefined}
      aria-autocomplete="list" aria-expanded={rows.length > 0} aria-controls={rows.length ? listId : undefined}
      aria-activedescendant={active >= 0 ? `${listId}-${active}` : undefined}
      autoComplete="off" value={input} disabled={busy} maxLength={120} placeholder={employeeName ? undefined : '사번 또는 이름'}
      onChange={event => { setInput(event.target.value); void search(event.target.value, 0); }} onKeyDown={keyboard}
      onCompositionStart={() => { composing.current = true; }} onCompositionEnd={() => { composing.current = false; }} />;

  return <div className="t-personnel-lookup" onBlur={event => {
    if (editing && !event.currentTarget.contains(event.relatedTarget)) dismiss(false);
  }}>
    {employeeName ? <span className="t-personnel-name-slot">
      {editing ? <><span className="t-personnel-name-measure" aria-hidden="true">{employeeName}</span>{searchInput}</>
        : <button className="t-personnel-name-button" type="button" ref={trigger} disabled={busy}
          aria-label={`${employeeName} 사원 변경`} onClick={() => setEditing(true)}>{employeeName}</button>}
    </span> : <>
      <label className="t-personnel-search-label" htmlFor={`${listId}-input`}>사원 검색</label>
      {searchInput}
    </>}
    {editing && (searching || result || error) && <div className="t-personnel-search-results" aria-busy={searching}>
      {searching && <p role="status">사원 검색 중</p>}
      {error && <p role="alert">{error}</p>}
      <ul id={listId} role="listbox" aria-label="사원 검색 결과" hidden={!rows.length}>
        {rows.map((row, index) => <li key={row.employeeId} role="presentation">
          <a ref={node => { options.current[index] = node; }} role="option" id={`${listId}-${index}`}
            aria-selected={index === active} tabIndex={-1} href={`/admin/employees/${encodeURIComponent(row.employeeId)}/personnel`}
            onMouseDown={event => event.preventDefault()} onClick={event => { if (busy || searching) event.preventDefault(); }}>
            <strong>{row.employeeName}</strong><span>{row.employeeNo}</span>
            <span>{row.organizationName ?? '소속 미배정'}</span><span>{employmentStatusName(row.status)}</span>
          </a>
        </li>)}
      </ul>
      {result && !rows.length && <p role="status">검색 결과가 없습니다.</p>}
      {result && (result.hasNext || result.page > 0) && <div className="t-personnel-search-pagination">
        <button className="t-btn" type="button" disabled={busy || searching || result.page === 0}
          onClick={() => { inputRef.current?.focus(); void search(input, result.page - 1); }}>이전</button>
        <span>{result.page + 1}페이지</span>
        <button className="t-btn" type="button" disabled={busy || searching || !result.hasNext}
          onClick={() => { inputRef.current?.focus(); void search(input, result.page + 1); }}>다음</button>
      </div>}
    </div>}
  </div>;
}
