// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { Field, Form } from './ui';

afterEach(cleanup);

it('조회 월을 선택하면 같은 폼의 다른 조건을 포함해 한 번 조회한다', async () => {
  const submitted = vi.fn();
  render(<Form method="get" action="/me/worktime" onSubmit={event => {
    event.preventDefault();
    submitted(Object.fromEntries(new FormData(event.currentTarget)));
  }}>
    <Field label="기준 월" type="month" name="month" value="2026-12" required />
    <input type="hidden" name="employeeId" value="selected" />
  </Form>);
  fireEvent.change(screen.getByLabelText('기준 월'), { target: { value: '2026-11' } });
  await waitFor(() => expect(submitted).toHaveBeenCalledExactlyOnceWith({ month: '2026-11', employeeId: 'selected' }));
});

it('시작일이 종료일보다 늦으면 다른 날짜를 고를 때까지 조회를 기다린다', async () => {
  const submitted = vi.fn();
  render(<Form method="get" action="/me/attendance" onSubmit={event => {
    event.preventDefault();
    submitted(Object.fromEntries(new FormData(event.currentTarget)));
  }}>
    <Field label="시작일" type="date" name="from" value="2026-12-01" required />
    <Field label="종료일" type="date" name="to" value="2026-12-07" required />
  </Form>);
  fireEvent.change(screen.getByLabelText('시작일'), { target: { value: '2026-12-08' } });
  await Promise.resolve();
  expect(submitted).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-12-10' } });
  await waitFor(() => expect(submitted).toHaveBeenCalledExactlyOnceWith({ from: '2026-12-08', to: '2026-12-10' }));
});

it('같은 입력 작업에서 날짜 두 개가 바뀌어도 마지막 범위로 한 번만 조회한다', async () => {
  const submitted = vi.fn();
  render(<Form method="get" action="/me/attendance" onSubmit={event => {
    event.preventDefault();
    submitted(Object.fromEntries(new FormData(event.currentTarget)));
  }}>
    <Field label="시작일" type="date" name="from" value="2026-12-01" required />
    <Field label="종료일" type="date" name="to" value="2026-12-07" required />
  </Form>);
  fireEvent.change(screen.getByLabelText('시작일'), { target: { value: '2026-12-05' } });
  fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-12-10' } });
  await waitFor(() => expect(submitted).toHaveBeenCalledExactlyOnceWith({ from: '2026-12-05', to: '2026-12-10' }));
});

it('저장 폼과 별도로 날짜 확인이 필요한 작성 폼은 자동 제출하지 않는다', async () => {
  const submit = vi.fn(event => event.preventDefault());
  render(<>
    <Form method="post" action="/requests/save" onSubmit={submit}>
      <Field label="저장 날짜" type="date" name="date" value="2026-12-01" required />
    </Form>
    <Form method="get" action="/requests/prepare" autoQueryDates={false} onSubmit={submit}>
      <Field label="작성 날짜" type="date" name="date" value="2026-12-01" required />
    </Form>
  </>);
  fireEvent.change(screen.getByLabelText('저장 날짜'), { target: { value: '2026-12-02' } });
  fireEvent.change(screen.getByLabelText('작성 날짜'), { target: { value: '2026-12-02' } });
  await Promise.resolve();
  expect(submit).not.toHaveBeenCalled();
});
