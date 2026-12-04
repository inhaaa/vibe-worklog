// @vitest-environment jsdom

import { act, cleanup, fireEvent, render, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { PersonnelPage } from './PersonnelPage';

const csrf = { token: 'token', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it('searches for company employees and distinguishes matching names', async () => {
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(new Response(JSON.stringify({
    page: 0, hasNext: false, rows: [
      { employeeId: 'one', employeeNo: '71001', employeeName: '합성 동명이인', organizationName: '운영팀', status: 'WORKING' },
      { employeeId: 'two', employeeNo: '72001', employeeName: '합성 동명이인', organizationName: '개발팀', status: 'LEFT' },
    ],
  }), { headers: { 'Content-Type': 'application/json' } }));
  try {
    const view = render(<PersonnelPage page="org/personnel-home" data={{}} csrf={csrf} reload={() => {}} />);
    fireEvent.change(view.getByRole('combobox', { name: '사원 검색' }), { target: { value: '동' } });
    const results = await view.findByRole('listbox', { name: '사원 검색 결과' });
    expect(within(results).getByRole('option', { name: /71001.*운영팀/ }).getAttribute('href')).toBe('/admin/employees/one/personnel');
    expect(within(results).getByRole('option', { name: /72001.*개발팀.*퇴사/ }).getAttribute('href')).toBe('/admin/employees/two/personnel');
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0][0]).toContain('q=' + encodeURIComponent('동'));
  } finally {
    request.mockRestore();
  }
});

it('keeps the newest suggestions and uses arrow keys and Enter to select a result', async () => {
  let finishPrevious!: (value: Response) => void;
  const response = (name: string, id: string) => new Response(JSON.stringify({ page: 0, hasNext: false,
    rows: [{ employeeId: id, employeeNo: '71001', employeeName: name, organizationName: null, status: 'WORKING' }] }));
  vi.spyOn(globalThis, 'fetch')
    .mockReturnValueOnce(new Promise(resolve => { finishPrevious = resolve; }))
    .mockResolvedValueOnce(response('담당자', 'current'));
  const view = render(<PersonnelPage page="org/personnel-home" data={{}} csrf={csrf} reload={() => {}} />);
  const input = view.getByRole('combobox', { name: '사원 검색' });
  fireEvent.change(input, { target: { value: '담' } });
  fireEvent.change(input, { target: { value: '담당' } });
  const candidate = await view.findByRole('option', { name: /담당자/ });
  await act(async () => finishPrevious(response('담이전', 'previous')));
  expect(view.queryByRole('option', { name: /담이전/ })).toBeNull();
  const click = vi.fn(event => event.preventDefault());
  candidate.addEventListener('click', click);
  fireEvent.keyDown(input, { key: 'ArrowDown' });
  expect(input.getAttribute('aria-activedescendant')).toBe(candidate.id);
  fireEvent.keyDown(input, { key: 'Enter', isComposing: true });
  expect(click).not.toHaveBeenCalled();
  fireEvent.keyDown(input, { key: 'Enter' });
  expect(click).toHaveBeenCalledTimes(1);
});

it('keeps the server order for Latin-name searches and supports reverse keyboard traversal', async () => {
  const request = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(new Response(JSON.stringify({ page: 0, hasNext: false, rows: [
    { employeeId: 'prefix', employeeNo: '71001', employeeName: 'Damian', organizationName: null, status: 'WORKING' },
    { employeeId: 'substring', employeeNo: '71002', employeeName: 'Adam', organizationName: null, status: 'WORKING' },
  ] })));
  const view = render(<PersonnelPage page="org/personnel-home" data={{}} csrf={csrf} reload={() => {}} />);
  const input = view.getByRole('combobox', { name: '사원 검색' });
  fireEvent.change(input, { target: { value: 'd' } });
  const [prefix, substring] = await view.findAllByRole('option');
  expect(request.mock.calls[0][0]).toContain('q=d');
  expect(prefix.textContent).toContain('Damian');
  expect(substring.textContent).toContain('Adam');
  fireEvent.keyDown(input, { key: 'ArrowUp' });
  expect(input.getAttribute('aria-activedescendant')).toBe(substring.id);
});
