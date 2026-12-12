import { fireEvent, waitFor } from '@testing-library/react';
import type { RenderResult } from '@testing-library/react';

type Labels = Pick<RenderResult, 'getByLabelText'>;

function isEditor(element: HTMLElement): element is HTMLInputElement | HTMLSelectElement {
  return element instanceof HTMLInputElement || element instanceof HTMLSelectElement;
}

export async function openScheduleCell(view: Labels, label: string) {
  const shown = await waitFor(() => {
    const element = view.getByLabelText(label, { exact: true });
    if (element.getAttribute('aria-disabled') === 'true') throw new Error(label + ' 칸을 조회 중입니다.');
    return element;
  }, { timeout: 5_000 });
  if (!isEditor(shown)) fireEvent.click(shown, { detail: 1 });
  return waitFor(() => {
    const input = view.getByLabelText(label, { exact: true });
    if (!isEditor(input)) throw new Error(label + ' 입력칸이 열리지 않았습니다.');
    return input;
  }, { timeout: 5_000 });
}

export async function changeScheduleCell(view: Labels, label: string, value: string) {
  const input = await openScheduleCell(view, label);
  fireEvent.change(input, { target: { value } });
  fireEvent.keyDown(input, { key: 'Enter' });
  await waitFor(() => {
    if (input.isConnected) throw new Error(label + ' 입력칸이 닫히지 않았습니다.');
  });
}
