// @vitest-environment jsdom
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { CsrfContext } from '../ui';
import { AppointmentTypePage } from './AppointmentTypePage';

const csrf = { token: 'csrf', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' };
const appointmentTypes = { publicDemo: false, types: [
  { code: 'HIRE', label: '입사', version: 7, fields: { displayName: 'REQUIRED', organizationId: 'REQUIRED', scheduleVersionId: 'REQUIRED' } },
  { code: 'TRANSFER', label: '전보', version: 3, fields: { organizationId: 'REQUIRED', gradeName: 'REQUIRED', positionName: 'OPTIONAL' } },
  { code: 'JOB_CHANGE', label: '직무변경', version: 2, fields: { jobName: 'REQUIRED' } },
], catalog: [
  { key: 'displayName', label: '이름', phase: 'HIRING', types: ['HIRE'], fixedFor: ['HIRE'] },
  { key: 'organizationId', label: '조직', phase: 'APPOINTMENT', types: ['HIRE', 'TRANSFER', 'JOB_CHANGE'], fixedFor: ['HIRE', 'TRANSFER'] },
  { key: 'scheduleVersionId', label: '근무 기준', phase: 'APPOINTMENT', types: ['HIRE'], fixedFor: ['HIRE'] },
  { key: 'gradeName', label: '직급', phase: 'APPOINTMENT', types: ['HIRE', 'TRANSFER', 'JOB_CHANGE'], fixedFor: [] },
  { key: 'positionName', label: '직책', phase: 'APPOINTMENT', types: ['HIRE', 'TRANSFER', 'JOB_CHANGE'], fixedFor: [] },
  { key: 'jobName', label: '직무', phase: 'APPOINTMENT', types: ['HIRE', 'TRANSFER', 'JOB_CHANGE'], fixedFor: ['JOB_CHANGE'] },
] };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const show = (settings: Record<string, unknown> = appointmentTypes) =>
  render(<CsrfContext value={csrf}><AppointmentTypePage data={{ appointmentTypes: settings }} /></CsrfContext>);

it('발령구분을 행에, 항목을 열에 두고 고정 및 미적용 항목은 편집하지 않는다', () => {
  const view = show();
  const region = view.getByRole('region', { name: '발령구분 항목 설정 표' });
  expect(region.tabIndex).toBe(0);
  const table = within(within(region).getByRole('table', { name: '발령구분별 입력 항목' }));
  expect(table.getAllByRole('rowheader').map(header => header.textContent)).toEqual(['입사', '전보', '직무변경']);
  expect(table.getAllByRole('columnheader').map(header => header.textContent)).toEqual([
    '발령구분', ...['조직', '근무 기준', '직급', '직책', '직무'].flatMap(label => [label + ' 사용', label + ' 필수']),
  ]);
  expect(table.queryByRole('columnheader', { name: '이름' })).toBeNull();
  const hireRow = within(table.getByRole('rowheader', { name: '입사' }).closest('tr')!);
  expect(hireRow.getByRole('checkbox', { name: '입사 직급 사용' })).toHaveProperty('disabled', false);
  expect(hireRow.queryByRole('checkbox', { name: '전보 직급 사용' })).toBeNull();
  expect(view.getAllByText('해당 없음')).toHaveLength(2);
  expect(view.queryByRole('checkbox', { name: '전보 근무 기준 사용' })).toBeNull();
  for (const name of ['입사 조직 사용', '입사 조직 필수']) {
    const fixed = view.getByRole('checkbox', { name });
    expect(fixed).toHaveProperty('checked', true);
    expect(fixed).toHaveProperty('disabled', true);
  }
  expect(view.queryByText(/고정/)).toBeNull();
  expect(view.container.querySelector('[title*="고정"]')).toBeNull();
});

it('발령구분 관리에서 선택된 공통코드 그룹으로 바로 이동한다', () => {
  const codeGroupId = 'c08fcb9b-aaaa-4000-8000-361e24111111';
  const view = show({ ...appointmentTypes, codeGroupId });
  expect(view.getByRole('link', { name: '발령구분 관리' }).getAttribute('href'))
    .toBe(`/admin/common-codes?groupId=${codeGroupId}`);
  expect(view.queryByRole('link', { name: '발령처리' })).toBeNull();
});

it('그룹 ID가 없으면 발령구분 공통코드를 검색한다', () => {
  const view = show();
  expect(view.getByRole('link', { name: '발령구분 관리' }).getAttribute('href'))
    .toBe('/admin/common-codes?q=APPOINTMENT_TYPE');
});

it('추가 발령구분의 표시명과 필드가 행렬과 저장에 그대로 반영된다', async () => {
  const policy = { code: 'TEMP_ASSIGN', label: '겸임', version: 4, fields: { gradeName: 'OPTIONAL' } };
  const settings = { ...appointmentTypes, types: [...appointmentTypes.types, policy], catalog: appointmentTypes.catalog.map(field =>
    field.key === 'gradeName' || field.key === 'positionName' ? { ...field, types: [...field.types, policy.code] } : field) };
  const updated = { ...settings, types: [...appointmentTypes.types, { ...policy, version: 5, fields: { gradeName: 'OPTIONAL', positionName: 'REQUIRED' } }] };
  const fetcher = vi.fn<typeof fetch>().mockResolvedValue(new Response(JSON.stringify(updated)));
  vi.stubGlobal('fetch', fetcher);
  const view = show(settings);
  expect(view.getByRole('rowheader', { name: '겸임' })).toBeTruthy();
  expect(view.getByRole('checkbox', { name: '겸임 직급 사용' })).toHaveProperty('checked', true);
  expect(view.queryByRole('checkbox', { name: '겸임 근무 기준 사용' })).toBeNull();
  fireEvent.click(view.getByRole('checkbox', { name: '겸임 직책 필수' }));
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('저장했습니다.');
  const body = JSON.parse(String(fetcher.mock.calls[0][1]?.body));
  expect(body.types).toEqual([{ code: 'TEMP_ASSIGN', expectedVersion: 4, fields: { gradeName: 'OPTIONAL', positionName: 'REQUIRED' } }]);
});

it('필수 체크가 사용을 켜고 사용 해제가 필수를 끄며 두 구분을 한 요청으로 저장한다', async () => {
  const updated = { ...appointmentTypes, types: [
    { ...appointmentTypes.types[0], version: 8, fields: { organizationId: 'REQUIRED', scheduleVersionId: 'REQUIRED', gradeName: 'REQUIRED' } },
    { ...appointmentTypes.types[1], version: 4, fields: { organizationId: 'REQUIRED', positionName: 'REQUIRED' } },
    appointmentTypes.types[2],
  ] };
  const fetcher = vi.fn<typeof fetch>().mockResolvedValue(new Response(JSON.stringify(updated)));
  vi.stubGlobal('fetch', fetcher);
  const view = show();
  const hireUsed = view.getByRole('checkbox', { name: '입사 직급 사용' });
  const hireRequired = view.getByRole('checkbox', { name: '입사 직급 필수' });
  const transferUsed = view.getByRole('checkbox', { name: '전보 직급 사용' });
  const transferRequired = view.getByRole('checkbox', { name: '전보 직급 필수' });
  expect(hireUsed).toHaveProperty('checked', false);
  fireEvent.click(hireRequired);
  expect(hireUsed).toHaveProperty('checked', true);
  fireEvent.click(transferUsed);
  expect(transferRequired).toHaveProperty('checked', false);
  fireEvent.click(view.getByRole('checkbox', { name: '전보 직책 필수' }));
  expect(transferUsed).toHaveProperty('checked', false);
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByText('저장했습니다.');
  await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
  const [url, request] = fetcher.mock.calls[0];
  expect(url).toBe('/admin/employees/appointment-types');
  expect(new Headers(request?.headers).get('X-CSRF-TOKEN')).toBe('csrf');
  expect(JSON.parse(String(request?.body))).toEqual({ commandId: expect.any(String), types: [
    { code: 'HIRE', expectedVersion: 7, fields: { organizationId: 'REQUIRED', scheduleVersionId: 'REQUIRED', gradeName: 'REQUIRED' } },
    { code: 'TRANSFER', expectedVersion: 3, fields: { organizationId: 'REQUIRED', positionName: 'REQUIRED' } },
  ] });
  expect(view.getByRole('button', { name: '저장' })).toHaveProperty('disabled', true);
});

it('저장 오류 시 여러 구분의 초안과 재시도 식별자를 유지하고 취소하면 일괄 복구한다', async () => {
  const failed = () => new Response('{"message":"최신 설정을 확인해 주세요."}', { status: 409 });
  const fetcher = vi.fn<typeof fetch>().mockImplementation(async () => failed());
  vi.stubGlobal('fetch', fetcher);
  const view = show();
  const hireUsed = view.getByRole('checkbox', { name: '입사 직급 사용' });
  const transferRequired = view.getByRole('checkbox', { name: '전보 직급 필수' });
  expect(transferRequired).toHaveProperty('checked', true);
  fireEvent.click(hireUsed);
  fireEvent.click(transferRequired);
  expect(view.getByRole('checkbox', { name: '전보 직급 사용' })).toHaveProperty('checked', true);
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByRole('alert');
  expect(hireUsed).toHaveProperty('checked', true);
  expect(transferRequired).toHaveProperty('checked', false);
  fireEvent.click(view.getByRole('button', { name: '저장' }));
  await view.findByRole('alert');
  expect(fetcher.mock.calls[1][1]?.body).toEqual(fetcher.mock.calls[0][1]?.body);
  fireEvent.click(view.getByRole('button', { name: '변경 취소' }));
  expect(hireUsed).toHaveProperty('checked', false);
  expect(transferRequired).toHaveProperty('checked', true);
  expect(view.getByRole('button', { name: '저장' })).toHaveProperty('disabled', true);
});

it('공유 데모는 설정을 읽을 수 있고 편집과 저장 동작을 제공하지 않는다', () => {
  const view = show({ ...appointmentTypes, publicDemo: true });
  expect(view.getByRole('checkbox', { name: '입사 직급 사용' })).toHaveProperty('disabled', true);
  expect(view.queryByRole('button', { name: '저장' })).toBeNull();
});
