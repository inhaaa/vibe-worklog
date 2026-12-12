// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { OutsideWorkPage } from './OutsideWorkPage';

const csrf = { parameterName: '_csrf', headerName: 'X-CSRF-TOKEN', token: 'token' };
const row = { id: 'r1', kind: 'OUTSIDE_WORK', outsideWorkKind: 'BUSINESS_TRIP', fromDate: '2026-12-01', toDate: '2026-12-03',
  status: 'APPROVED', effectStatus: 'EFFECTIVE', currentStep: 1, totalSteps: 1 };
const draw = (requests: unknown[] = []) => render(<OutsideWorkPage page="outside-work/employee"
  data={{ outsideWork: { today: '2026-11-27', requests } }} csrf={csrf} reload={() => {}} />);
const route = { eligible: true, routeToken: 'route', steps: [{ role: '결재자', approverName: '김팀장' }] };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('결재선을 확인한 뒤 종류·기간·사유를 같은 명령으로 다시 제출할 수 있다', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify(route)))
    .mockRejectedValueOnce(new Error('offline')).mockRejectedValueOnce(new Error('offline'));
  vi.stubGlobal('fetch', fetcher);
  draw();
  fireEvent.change(screen.getByLabelText('근무 종류'), { target: { value: 'BUSINESS_TRIP' } });
  fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-11-29' } });
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: '부산 고객사 점검' } });
  fireEvent.click(screen.getByRole('button', { name: '결재선 확인' }));
  const review = await screen.findByRole('region', { name: '제출 전 확인' });
  expect(review.textContent).toContain('출장 · 2026-11-27 ~ 2026-11-29');
  expect(review.textContent).toContain('김팀장');
  expect(fetcher.mock.calls[0][0]).toBe('/requests/route-preview?kind=OUTSIDE_WORK');
  fireEvent.click(screen.getByRole('button', { name: '사외 근무 제출' }));
  fireEvent.click(await screen.findByRole('button', { name: '같은 신청 다시 제출' }));
  await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(3));
  expect(fetcher.mock.calls[1][0]).toBe('/me/outside-work/submit');
  expect(fetcher.mock.calls[1][1].headers[csrf.headerName]).toBe('token');
  expect(fetcher.mock.calls[1][1].body).toBe(fetcher.mock.calls[2][1].body);
  expect(JSON.parse(fetcher.mock.calls[1][1].body)).toMatchObject({ kind: 'BUSINESS_TRIP', from: '2026-11-27', to: '2026-11-29',
    reason: '부산 고객사 점검', routeToken: 'route' });
});

it('서버가 거절한 이유를 보여 주고 제출 단계를 닫는다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify(route)))
    .mockResolvedValueOnce(new Response(JSON.stringify({ message: '같은 기간에 대기 또는 승인된 사외 근무가 있습니다.' }), { status: 409 })));
  draw();
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: '외근' } });
  fireEvent.click(screen.getByRole('button', { name: '결재선 확인' }));
  fireEvent.click(await screen.findByRole('button', { name: '사외 근무 제출' }));
  expect((await screen.findByRole('alert')).textContent).toBe('같은 기간에 대기 또는 승인된 사외 근무가 있습니다.');
  expect(screen.queryByRole('button', { name: '사외 근무 제출' })).toBeNull();
});

it('결재선을 쓸 수 없으면 서버 안내를 보이고 제출 단계를 열지 않는다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ eligible: false, message: '사용 중인 신청서가 없습니다.', steps: [] }))));
  draw();
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: '재택' } });
  fireEvent.click(screen.getByRole('button', { name: '결재선 확인' }));
  expect((await screen.findByRole('alert')).textContent).toBe('사용 중인 신청서가 없습니다.');
  expect(screen.queryByRole('region', { name: '제출 전 확인' })).toBeNull();
});

it('시작일은 오늘부터 고르고 최근 신청을 종류·기간·상태와 상세 링크로 보여 준다', async () => {
  draw([row, { ...row, id: 'r2', kind: 'CANCEL_OUTSIDE_WORK', status: 'PENDING', effectStatus: 'NONE' }]);
  expect(screen.getByLabelText('시작일').getAttribute('min')).toBe('2026-11-27');
  expect(await screen.findByRole('grid', {name:'내 사외 근무 신청'})).toBeTruthy();
  expect((screen.getByLabelText('시작일') as HTMLInputElement).value).toBe('2026-11-27');
  expect((screen.getByLabelText('종료일') as HTMLInputElement).value).toBe('2026-11-27');
  fireEvent.change(screen.getByLabelText('시작일'), {target: {value:''}});
  expect(screen.getByLabelText('종료일').hasAttribute('max')).toBe(false);
  expect(screen.getByText('출장(사외 근무)')).toBeTruthy();
  expect(screen.getByText('출장(사외 근무) 취소')).toBeTruthy();
  for (const text of ['완료','결재처리중','1/1단계']) expect(screen.getByText(text)).toBeTruthy();
  for (const date of ['2026-12-01','2026-12-03']) expect(screen.getAllByText(date)).toHaveLength(2);
  expect(screen.getAllByRole('link', { name: '상세 보기' })[0].getAttribute('href')).toBe('/requests/r1');
});

it('지난 시작일과 31일을 넘는 기간은 결재선을 묻기 전에 막는다', () => {
  const fetcher = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  draw();
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: '외근' } });
  fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-12-28' } });
  expect(screen.getByLabelText('종료일').getAttribute('max')).toBe('2026-12-27');
  expect(screen.getByRole('alert').textContent).toBe('사외 근무는 31일 이내로 신청해 주세요.');
  expect((screen.getByRole('button', { name: '결재선 확인' }) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('시작일'), { target: { value: '2026-11-26' } });
  expect(screen.getByRole('alert').textContent).toBe('지난 날은 출퇴근 정정으로 신청해 주세요.');
  expect((screen.getByRole('button', { name: '결재선 확인' }) as HTMLButtonElement).disabled).toBe(true);
  expect(fetcher).not.toHaveBeenCalled();
});
