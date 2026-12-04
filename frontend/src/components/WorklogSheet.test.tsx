// @vitest-environment jsdom
import React, { createRef, useState } from 'react';
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { WorklogSheet, sheetColumn, sheetEditorColumn } from './WorklogSheet';
import type { WorklogSheetHandle } from './WorklogSheet';

interface Row { id: string; name: string; locked?: boolean }
const rows: Row[] = [{ id: 'b', name: '나무' }, { id: 'a', name: '가람', locked: true }];
const columns = [sheetColumn<Row>({ field: 'name', headerName: '이름' }, row => <span>{row.name}</span>)];
const initialViewportWidth = window.innerWidth;
function resizeViewport(width: number) {
  Object.defineProperty(window, 'innerWidth', { configurable: true, value: width });
  fireEvent(window, new Event('resize'));
}
afterEach(() => { cleanup(); resizeViewport(initialViewportWidth); });

describe('WorklogSheet 공통 업무 그리드', () => {
  it('순번을 켜면 페이지 시작 번호를 유지하고 정렬·필터를 화면 순서에 반영한다', async () => {
    const view = render(<WorklogSheet label="순번 시트" rows={rows} columns={columns} getRowId={row => row.id} rowNumberOffset={50} />);
    const grid = await view.findByRole('grid', { name: '순번 시트' });
    const number = (id: string) => grid.querySelector(`[row-id="${id}"] [col-id="__rowNumber"]`)?.textContent;
    expect(within(grid).getByRole('columnheader', { name: 'No' })).toBeTruthy();
    await waitFor(() => expect(number('b')).toBe('51'));
    expect(number('a')).toBe('52');
    fireEvent.click(within(grid).getByRole('columnheader', { name: '이름' }).querySelector('.ag-header-cell-label')!);
    await waitFor(() => expect(number('a')).toBe('51'));
    expect(number('b')).toBe('52');
    fireEvent.change(view.getByLabelText('순번 시트 현재 페이지 필터'), { target: { value: '나무' } });
    await waitFor(() => expect(number('b')).toBe('51'));
    expect(number('a')).toBeUndefined();
  });

  it('글자는 왼쪽, 숫자는 오른쪽, 날짜·시각·체크는 가운데로 두고 머리도 같은 정렬을 쓴다', async () => {
    const data = [{ id: 'a', count: 0, code: '001', name: '인사 운영 팀', note: '확인이 필요합니다.', date: '2026-10-01', time: '09:00', period: '2026-11-01 ~ 2026-11-03', active: true }];
    const view = render(<WorklogSheet label="정렬 기준" rows={data} getRowId={row => row.id} columns={[
      { field: 'count', headerName: '수량' },
      { field: 'code', headerName: '식별 코드' },
      { field: 'name', headerName: '이름' },
      { field: 'note', headerName: '메모' },
      { field: 'date', headerName: '날짜' },
      { field: 'time', headerName: '시각' },
      { field: 'period', headerName: '기간' },
      { field: 'active', headerName: '활성', cellClass: 'w-sheet-center' },
      sheetEditorColumn<typeof data[number]>({ colId: 'quantity', headerName: '입력 수량' }, () => ({ label: '수량 입력', value: '12.5', type: 'number', onChange: () => {} })),
      sheetEditorColumn<typeof data[number]>({ colId: 'joined', headerName: '입사일' }, () => ({ label: '입사일 입력', value: '', type: 'date', onChange: () => {} })),
    ]} />);
    await view.findByRole('grid', { name: '정렬 기준' });
    const expected = { 'w-sheet-number': ['count', 'quantity'], 'w-sheet-center': ['date', 'time', 'period', 'active', 'joined'], 'w-sheet-left': ['code', 'name', 'note'] };
    await waitFor(() => {
      for (const [alignment, ids] of Object.entries(expected)) for (const id of ids) {
        expect(view.container.querySelector(`[row-id="a"] [col-id="${id}"]`)?.classList.contains(alignment)).toBe(true);
        expect(view.container.querySelector(`.ag-header-cell[col-id="${id}"]`)?.classList.contains(alignment)).toBe(true);
      }
    });
  });

  it('간격을 줄인 시트는 데스크톱 행과 헤더를 줄이고 좁은 화면에서는 행 높이를 유지한다', async () => {
    resizeViewport(1280);
    const view = render(<WorklogSheet compact label="촘촘한 시트" rows={rows} columns={columns} getRowId={row => row.id} />);
    await view.findByRole('grid', { name: '촘촘한 시트' });
    const row = view.container.querySelector<HTMLElement>('[row-id="a"]');
    const header = view.container.querySelector<HTMLElement>('.ag-header-row');
    expect(row?.style.height).toBe('30px');
    expect(header?.style.height).toBe('30px');

    resizeViewport(390);
    await waitFor(() => expect(row?.style.height).toBe('44px'));
  });

  it('값이 바뀌면 이전 정렬을 지우고 새 값으로 다시 정렬한다', async () => {
    const props = { label: '정렬 갱신', getRowId: (row: Row) => row.id, columns: [{ field: 'name' as const, headerName: '이름' }] };
    const view = render(<WorklogSheet {...props} rows={[{ id: 'a', name: '09:00' }]} />);
    const cell = () => view.container.querySelector('[row-id="a"] [col-id="name"]');
    await waitFor(() => expect(cell()?.classList.contains('w-sheet-center')).toBe(true));
    view.rerender(<WorklogSheet {...props} rows={[{ id: 'a', name: '완료' }]} />);
    await waitFor(() => {
      expect(cell()?.classList.contains('w-sheet-left')).toBe(true);
      expect(cell()?.classList.contains('w-sheet-center')).toBe(false);
    });
  });

  it('복합 셀은 실제 표시 문구로 정렬하고 말줄임 확인용 원문과 상세 링크를 보존한다', async () => {
    const view = render(<WorklogSheet label="복합 셀" rows={rows} getRowId={row => row.id} columns={[
      sheetColumn<Row>({ colId: 'note', headerName: '사유', valueGetter: () => '대기' }, () => <div className="reason-cell"><p>휴가 일정 변경 사유</p><a href="/requests/fixture">상세 보기</a></div>),
    ]} />);
    const link = (await view.findAllByRole('link', { name: '상세 보기' }))[0];
    expect(link.getAttribute('href')).toBe('/requests/fixture');
    expect(link.closest('.w-sheet-content')?.getAttribute('title')).toBe('휴가 일정 변경 사유 상세 보기');
    expect(link.closest('.ag-cell')?.classList.contains('w-sheet-left')).toBe(true);
  });

  it('호출부의 줄바꿈·자동 높이 요청보다 공통 한 줄 표시를 우선하고 원문은 보존한다', async () => {
    const note = '첫 번째 내용\n다음 줄 원문';
    const view = render(<WorklogSheet label="한 줄" rows={[{ id: 'a', name: note }]} getRowId={row => row.id}
      columns={[{ field: 'name', headerName: '내용', wrapText: true, autoHeight: true }]} />);
    await view.findByRole('grid', { name: '한 줄' });
    const cell = view.container.querySelector('[row-id="a"] [col-id="name"]');
    expect(cell?.classList.contains('ag-cell-wrap-text')).toBe(false);
    expect(cell?.textContent).toBe(note);
    expect((cell?.closest('.ag-row') as HTMLElement).style.height).toBe('38px');
  });

  it('별도 컴포넌트가 출력한 경고 문구도 정렬과 전체 내용 확인에 포함한다', async () => {
    function Warning({ reason }: { reason: string }) { return <p>{reason}</p>; }
    const view = render(<WorklogSheet label="컴포넌트 셀" rows={rows} getRowId={row => row.id} columns={[
      sheetColumn<Row>({ colId: 'warning', headerName: '주의', valueGetter: () => '대기' }, () => <><Warning reason="후속 승인 담당자 지정 필요" /><a href="/requests/fixture">상세</a></>),
    ]} />);
    const content = (await view.findAllByRole('link', { name: '상세' }))[0].closest('.w-sheet-content');
    expect(content?.getAttribute('title')).toBe('후속 승인 담당자 지정 필요 상세');
    expect(content?.closest('.ag-cell')?.classList.contains('w-sheet-left')).toBe(true);
  });

  it('작은 화면은 선택 열만 고정하고 데스크톱으로 돌아오면 식별 열 고정을 복원한다', async () => {
    resizeViewport(390);
    const view = render(<WorklogSheet label="모바일 시트" rows={rows} getRowId={row => row.id}
      selectedIds={new Set(['b'])} onSelectionChange={() => {}}
      columns={[
        sheetColumn<Row>({ field: 'id', headerName: '식별 코드', pinned: 'left', minWidth: 190 }, row => row.id),
        ...columns,
      ]} />);
    await view.findByRole('grid', { name: '모바일 시트' });
    const pinned = (name: string) => view.getByRole('columnheader', { name: new RegExp(name) }).closest('.ag-grid-pinned-left-cells');
    expect(pinned('식별 코드')).toBeNull();
    expect(pinned('선택')).toBeTruthy();
    resizeViewport(1280);
    await waitFor(() => expect(pinned('식별 코드')).toBeTruthy());
    resizeViewport(599);
    await waitFor(() => expect(pinned('식별 코드')).toBeNull());
    resizeViewport(600);
    await waitFor(() => expect(pinned('식별 코드')).toBeTruthy());
    expect(pinned('선택')).toBeTruthy();
    expect((view.getByLabelText('모바일 시트 1행 선택') as HTMLInputElement).checked).toBe(true);
  });

  it('접근성 이름과 현재 페이지 범위, 실제 그리드의 행과 열을 표시한다', async () => {
    const view = render(<WorklogSheet label="사원 목록" rows={rows} columns={columns} getRowId={row => row.id} />);
    expect(await view.findByRole('grid', { name: '사원 목록' })).toBeTruthy();
    expect(view.getByRole('columnheader', { name: /이름/ })).toBeTruthy();
    expect(view.getByText('나무')).toBeTruthy();
    expect(view.getByText(/정렬·필터는 현재 페이지/)).toBeTruthy();
    expect(view.container.querySelector('table')).toBeNull();
  });

  it('정렬과 필터로 표시 순서가 바뀌어도 행 ID와 원래 순번을 유지한다', async () => {
    const view = render(<WorklogSheet label="사원 목록" rows={rows} columns={columns} getRowId={row => row.id} />);
    await view.findByRole('grid', { name: '사원 목록' });
    fireEvent.click(within(view.getByRole('columnheader', { name: /이름/ })).getByText('이름'));
    await waitFor(() => expect(view.container.querySelector('[row-index="0"][row-id]')?.getAttribute('row-id')).toBe('a'));
    fireEvent.change(view.getByLabelText('사원 목록 현재 페이지 필터'), { target: { value: '나무' } });
    await waitFor(() => expect(view.queryByText('가람')).toBeNull());
    expect(view.container.querySelector('[row-id="b"]')).toBeTruthy();
  });

  it('필터로 숨은 선택·변경 행을 유지하고 건수를 알린다', async () => {
    function Example() {
      const [selected, setSelected] = useState(new Set<string>());
      return <WorklogSheet label="사원 목록" rows={rows} columns={columns} getRowId={row => row.id}
        selectedIds={selected} onSelectionChange={setSelected} changedIds={new Set(['b'])} />;
    }
    const view = render(<Example />);
    fireEvent.click(await view.findByLabelText('사원 목록 1행 선택'));
    fireEvent.change(view.getByLabelText('사원 목록 현재 페이지 필터'), { target: { value: '가람' } });
    await waitFor(() => expect(view.getByText('숨은 선택 1행 · 숨은 변경 1행')).toBeTruthy());
    fireEvent.change(view.getByLabelText('사원 목록 현재 페이지 필터'), { target: { value: '' } });
    await waitFor(() => expect((view.getByLabelText('사원 목록 1행 선택') as HTMLInputElement).checked).toBe(true));
  });

  it('보호 행의 선택을 막는다', async () => {
    const view = render(<WorklogSheet label="사원 목록" rows={rows} columns={columns} getRowId={row => row.id}
      selectedIds={new Set()} onSelectionChange={() => {}} isRowSelectable={row => !row.locked} />);
    expect((await view.findByLabelText('사원 목록 2행 선택') as HTMLInputElement).disabled).toBe(true);
  });

  it('선택 상태와 오류 셀을 공통 시각 상태로 표시한다', async () => {
    const view = render(<WorklogSheet label="사원 목록" rows={rows} columns={columns} getRowId={row => row.id}
      selectedIds={new Set(['b'])} onSelectionChange={() => {}}
      errors={[{ clientRowId: 'b', field: 'name', message: '이름 확인' }]} />);
    await view.findByRole('grid', { name: '사원 목록' });
    await waitFor(() => expect(view.container.querySelector('[row-id="b"].ag-row-selected')).toBeTruthy());
    expect(view.container.querySelector('[row-id="b"] [col-id="name"].w-sheet-cell-error')).toBeTruthy();
  });

  it('제어형 셀 입력은 변경 즉시 반영되고 다시 그려도 입력 초점을 유지한다', async () => {
    function Example() {
      const [data, setData] = useState(rows);
      return <WorklogSheet label="사원 편집" rows={data} getRowId={row => row.id}
        columns={[sheetColumn<Row>({ field: 'name', headerName: '이름' }, (row, index) => <input
          aria-label={`이름 ${index + 1}`} value={row.name} onChange={event => setData(current => current.map(item => item.id === row.id ? { ...item, name: event.target.value } : item))} />)]} />;
    }
    const view = render(<Example />);
    const input = await view.findByLabelText('이름 1') as HTMLInputElement;
    input.focus();
    fireEvent.change(input, { target: { value: '새 이름' } });
    expect((view.getByLabelText('이름 1') as HTMLInputElement).value).toBe('새 이름');
    expect(document.activeElement).toBe(input);
  });

  it('오류 이동은 숨은 행의 필터를 해제하고 해당 셀 입력에 초점을 둔다', async () => {
    const view = render(<WorklogSheet label="사원 편집" rows={rows} getRowId={row => row.id}
      errors={[{ clientRowId: 'b', field: 'name', message: '이름 확인' }]}
      columns={[sheetColumn<Row>({ field: 'name', headerName: '이름' }, row => <input aria-label={`${row.id} 이름`} defaultValue={row.name} />)]} />);
    await view.findByRole('grid', { name: '사원 편집' });
    fireEvent.change(view.getByLabelText('사원 편집 현재 페이지 필터'), { target: { value: '가람' } });
    fireEvent.click(view.getByRole('button', { name: /1행 · 이름: 이름 확인/ }));
    await waitFor(() => expect(document.activeElement).toBe(view.getByLabelText('b 이름')));
    expect((view.getByLabelText('사원 편집 현재 페이지 필터') as HTMLInputElement).value).toBe('');
  });

  it('새 행 포커스를 안정적인 행 ID로 지정한다', async () => {
    const ref = createRef<WorklogSheetHandle>();
    const view = render(<WorklogSheet label="사원 편집" rows={rows} getRowId={row => row.id} ref={ref}
      columns={[sheetColumn<Row>({ field: 'name', headerName: '이름' }, row => <input aria-label={`${row.id} 이름`} defaultValue={row.name} />)]} />);
    await view.findByRole('grid', { name: '사원 편집' });
    ref.current!.focusCell('a', 'name');
    await waitFor(() => expect(document.activeElement).toBe(view.getByLabelText('a 이름')));
  });

  it('빈 결과를 공통 안내로 표시한다', async () => {
    const view = render(<WorklogSheet label="사원 목록" rows={[]} columns={columns} getRowId={row => row.id} emptyMessage="등록된 사원이 없습니다." />);
    expect(within(view.getByRole('region', { name: '사원 목록' })).getByText('등록된 사원이 없습니다.')).toBeTruthy();
  });

  it('Tab으로 다음 셀에 이동하면 그 셀의 입력기에 초점을 둔다', async () => {
    const view = render(<WorklogSheet label="키보드 편집" rows={rows} getRowId={row => row.id} columns={[
      sheetColumn<Row>({ colId: 'name', field: 'name', headerName: '이름' }, row => <input aria-label={`${row.id} 이름`} defaultValue={row.name} />),
      sheetColumn<Row>({ colId: 'note', headerName: '설명' }, row => <input aria-label={`${row.id} 설명`} />),
    ]} />);
    const input = await view.findByLabelText('b 이름');
    input.focus();
    fireEvent.keyDown(input, { key: 'Tab', code: 'Tab', keyCode: 9 });
    await waitFor(() => expect(document.activeElement).toBe(view.getByLabelText('b 설명')));
  });

  it.each(['ArrowDown', 'Enter'])('%s 이동은 키를 누른 입력의 현재 행과 열을 기준으로 한다', async (key) => {
    const view = render(<WorklogSheet label="키보드 편집" rows={rows} getRowId={row => row.id} columns={[
      sheetColumn<Row>({ field: 'name', headerName: '이름' }, row => <input aria-label={`${row.id} 이름`} defaultValue={row.name} />),
    ]} />);
    const input = await view.findByLabelText('b 이름');
    fireEvent.keyDown(input, { key, code: key });
    await waitFor(() => expect(document.activeElement).toBe(view.getByLabelText('a 이름')));
  });

  it('경계 셀과 선택 체크박스에서 Enter가 저장 폼을 제출하지 않게 한다', async () => {
    const view = render(<form><WorklogSheet label="키보드 편집" rows={rows} getRowId={row => row.id}
      selectedIds={new Set()} onSelectionChange={() => {}}
      columns={[sheetColumn<Row>({ field: 'name', headerName: '이름' }, row => <input aria-label={`${row.id} 이름`} defaultValue={row.name} />)]} />
      <button type="submit">저장</button></form>);
    const last = await view.findByLabelText('a 이름');
    for (const [target, shiftKey] of [[last, false], [view.getByLabelText('b 이름'), true], [view.getByLabelText('키보드 편집 1행 선택'), false]] as const) {
      const enter = new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', shiftKey, bubbles: true, cancelable: true });
      fireEvent(target, enter);
      expect(enter.defaultPrevented).toBe(true);
    }
  });

  it('현재 페이지 필터의 Enter가 저장 폼을 제출하지 않게 한다', async () => {
    const view = render(<form><WorklogSheet label="사원 편집" rows={rows} columns={columns} getRowId={row => row.id} />
      <button type="submit">저장</button></form>);
    const filter = view.getByLabelText('사원 편집 현재 페이지 필터');
    const enter = new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', bubbles: true, cancelable: true });
    fireEvent(filter, enter);
    expect(enter.defaultPrevented).toBe(true);
  });

  it('선택 입력·textarea·링크와 명시 저장 버튼의 기본 Enter 동작은 유지한다', async () => {
    const view = render(<form><WorklogSheet label="키보드 편집" rows={rows} getRowId={row => row.id} columns={[
      sheetColumn<Row>({ colId: 'choice', headerName: '유형' }, row => <select aria-label={`${row.id} 유형`}><option>유형</option></select>),
      sheetColumn<Row>({ colId: 'note', headerName: '메모' }, row => <textarea aria-label={`${row.id} 메모`} />),
      sheetColumn<Row>({ colId: 'link', headerName: '상세' }, row => <a href={`/employees/${row.id}`}>{row.id} 상세</a>),
    ]} /><button type="submit">저장</button></form>);
    await view.findByLabelText('b 유형');
    for (const target of [view.getByLabelText('b 유형'), view.getByLabelText('b 메모'), view.getByRole('link', { name: 'b 상세' }), view.getByRole('button', { name: '저장' })]) {
      const enter = new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', bubbles: true, cancelable: true });
      fireEvent(target, enter);
      expect(enter.defaultPrevented).toBe(false);
    }
  });

  it('한글 조합 중 Enter·방향키는 셀과 로컬 필터에서 기본 동작과 입력 초점을 유지한다', async () => {
    const view = render(<WorklogSheet label="한글 편집" rows={rows} getRowId={row => row.id}
      columns={[sheetColumn<Row>({ field: 'name', headerName: '이름' }, row => <input aria-label={`${row.id} 이름`} defaultValue={row.name} />)]} />);
    const input = await view.findByLabelText('b 이름');
    for (const target of [input, view.getByLabelText('한글 편집 현재 페이지 필터')]) {
      for (const key of ['Enter', 'ArrowDown']) {
        for (const composition of [{ isComposing: true }, { keyCode: 229 }]) {
          target.focus();
          const event = new KeyboardEvent('keydown', { key, code: key, ...composition, bubbles: true, cancelable: true });
          fireEvent(target, event);
          expect(event.defaultPrevented).toBe(false);
          expect(document.activeElement).toBe(target);
        }
      }
    }
  });

  it('제목·총 건수·찾기·편집 동작을 머리에, 페이지 이동을 하단에 둔다', async () => {
    const view = render(<WorklogSheet label="사원 목록" title="사원" rows={rows} columns={columns} getRowId={row => row.id}
      actions={<button type="button">행 추가</button>} pagination={<nav aria-label="사원 페이지"><a href="?page=1">다음</a></nav>} />);
    await view.findByRole('grid', { name: '사원 목록' });
    const region = view.getByRole('region', { name: '사원 목록' });
    const head = region.querySelector<HTMLElement>('.wl-section-head')!;
    expect(within(head).getByRole('heading', { level: 2, name: '사원' })).toBeTruthy();
    expect(head.textContent).toContain('총 2건');
    expect(within(head).getByLabelText('사원 목록 현재 페이지 필터')).toBeTruthy();
    expect(within(head).getByRole('button', { name: '행 추가' })).toBeTruthy();
    const footer = region.querySelector<HTMLElement>('.w-sheet-footer')!;
    expect(within(footer).getByRole('link', { name: '다음' })).toBeTruthy();
    expect(head.compareDocumentPosition(footer) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('제목이 없으면 바깥 제목과 겹치지 않게 건수만 표시한다', async () => {
    const view = render(<WorklogSheet label="소속 이력" rows={rows} columns={columns} getRowId={row => row.id} count={7} />);
    await view.findByRole('grid', { name: '소속 이력' });
    const head = view.container.querySelector('.wl-section-head')!;
    expect(head.querySelector('h2')).toBeNull();
    expect(head.textContent).toContain('총 7건');
  });

  it('저장 전 변경 건수를 머리에 알린다', async () => {
    const view = render(<WorklogSheet label="사원 편집" rows={rows} columns={columns} getRowId={row => row.id} changedIds={new Set(['b'])} />);
    await view.findByRole('grid', { name: '사원 편집' });
    expect(view.container.querySelector('.wl-section-head')?.textContent).toContain('저장 전 변경 1건');
  });

  it('오류는 시트 아래에 행·열·메시지와 이동 동작으로 두고 행이 없는 오류는 화면에 맡긴다', async () => {
    const view = render(<WorklogSheet label="사원 편집" rows={rows} columns={columns} getRowId={row => row.id}
      errors={[{ clientRowId: 'b', field: 'name', message: '이름 확인' }, { clientRowId: '', field: 'reason', message: '사유 필요' }]} />);
    const grid = await view.findByRole('grid', { name: '사원 편집' });
    const errors = view.getByRole('navigation', { name: '사원 편집 오류 위치' });
    expect(within(errors).getByRole('button', { name: '1행 · 이름: 이름 확인 해당 칸으로 이동' })).toBeTruthy();
    expect(within(errors).queryByText(/사유 필요/)).toBeNull();
    expect(grid.compareDocumentPosition(errors) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('신규·비활성 예정 행과 수정한 칸을 표시한다', async () => {
    interface Edit { id: string; name: string; operation: 'CREATE' | 'UPDATE' | 'DEACTIVATE' }
    const data: Edit[] = [{ id: 'n', name: '새 행', operation: 'CREATE' }, { id: 'u', name: '바뀐 값', operation: 'UPDATE' }, { id: 'd', name: '끝난 행', operation: 'DEACTIVATE' }];
    const view = render(<WorklogSheet label="행 상태" rows={data} getRowId={row => row.id} columns={[
      sheetEditorColumn<Edit>({ colId: 'name', headerName: '이름' }, row => ({ label: `이름 ${row.id}`, value: row.name, changed: true, onChange: () => {} })),
    ]} />);
    await view.findByRole('grid', { name: '행 상태' });
    const row = (id: string) => view.container.querySelector(`.ag-row[row-id="${id}"]`)!;
    const cell = (id: string) => view.container.querySelector(`[row-id="${id}"] [col-id="name"]`)!;
    await waitFor(() => {
      expect(row('n').classList.contains('w-sheet-row-new')).toBe(true);
      expect(row('d').classList.contains('w-sheet-row-inactive')).toBe(true);
      expect(cell('u').classList.contains('w-sheet-cell-changed')).toBe(true);
    });
    expect(cell('n').classList.contains('w-sheet-cell-changed')).toBe(false);
    expect(cell('d').classList.contains('w-sheet-cell-changed')).toBe(false);
  });

  it('짧은 시트는 내용 높이에 맞추고 긴 시트는 480px 안에서 스크롤한다', async () => {
    const short = render(<WorklogSheet label="짧은 시트" rows={rows} columns={columns} getRowId={row => row.id} />);
    await short.findByRole('grid', { name: '짧은 시트' });
    expect(short.container.querySelector<HTMLElement>('.w-sheet-grid')!.style.height).toBe('');
    expect(short.container.querySelector('.ag-root.ag-layout-auto-height')).toBeTruthy();
    cleanup();
    const many = Array.from({ length: 20 }, (_, index) => ({ id: `r-${index}`, name: `행 ${index}` }));
    const long = render(<WorklogSheet label="긴 시트" rows={many} columns={columns} getRowId={row => row.id} />);
    await long.findByRole('grid', { name: '긴 시트' });
    expect(long.container.querySelector<HTMLElement>('.w-sheet-grid')!.style.height).toBe('480px');
    expect(long.container.querySelector('.ag-root.ag-layout-normal')).toBeTruthy();
  });

  it('600px 미만 화면은 터치용 44px 행을 쓴다', async () => {
    resizeViewport(390);
    const view = render(<WorklogSheet label="모바일 행" rows={rows} columns={columns} getRowId={row => row.id} />);
    await view.findByRole('grid', { name: '모바일 행' });
    expect((view.container.querySelector('.ag-row') as HTMLElement).style.height).toBe('44px');
  });
});
