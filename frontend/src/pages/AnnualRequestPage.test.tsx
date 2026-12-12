// @vitest-environment jsdom
import React from 'react';
import { cleanup, fireEvent, render, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from '../App';
import type { PageEnvelope } from '../types';
import type { ComposeView } from './AnnualRequestTypes';
import { AnnualRequestPage } from './AnnualRequestPage';

const csrf={token:'csrf',parameterName:'_csrf',headerName:'X-CSRF-TOKEN'};
const principal={workspacePrincipal:{roles:['EMPLOYEE']},workspaceEmployee:{employeeName:'합성 직원',companyName:'합성 회사'}};
const bucket={id:'bucket-1',usableFrom:'2026-01-01',usableTo:'2027-12-31',balanceDays:9,availableDays:9,pendingDays:2};
const leave={bucketId:'bucket-1',from:'2026-11-01',to:'2026-11-02',reason:'',commandId:'leave-command',predecessorRequestId:null};
const correction={targetEmployeeId:null,workDate:'2026-10-28',baseInputRevision:3,sourceFingerprint:'a'.repeat(64),inAction:'KEEP',requestedInAt:'',outAction:'KEEP',requestedOutAt:'',presenceAsWork:false,breaksConfirmed:false,actualBreaks:'',replacesRequestId:'current-correction',predecessorRequestId:null,reason:'',commandId:'correction-command'};
const approval={source:'ORGANIZATION',routeName:'조직장 결재선',approverName:'합성 조직장',eligible:true,message:'결재 가능'};
const type={id:'type-1',code:'ANNUAL_LEAVE',name:'연차',systemKind:'ANNUAL_LEAVE',supported:true};
const request={id:'request-1',targetEmployeeName:'합성 직원',kind:'LEAVE_DAY',fromDate:'2026-11-01',toDate:'2026-11-02',quantityDays:2,status:'PENDING',effectStatus:'NONE',version:0,reason:'',approverName:'합성 조직장',originalRequestId:null};
const annual={year:2026,today:'2026-10-28',asOf:'2026-10-28T01:00:00Z',typeId:null,status:'',page:0,hasNext:false,authoredPage:0,authoredHasNext:false,coverage:'REGISTERED_DATA_ONLY',usedDays:3,plannedDays:2,pendingDays:2,currentAvailableDays:9,registeredDays:null,attributedBalanceDays:null,unknownBucketCount:1,attributionPartial:true,types:[type,{id:'draft',code:'SICK',name:'병가 초안',systemKind:null,supported:false}],summaries:[{typeId:type.id,code:type.code,name:type.name,kind:'LEAVE_DAY',requestCount:4,pendingCount:1,approvedCount:2,rejectedCount:1,withdrawnCount:0,usedDays:3,plannedDays:2,pendingDays:2}],requests:[request],canResubmitRequestIds:['request-1'],authoredRequests:[],attributionBuckets:[],createdId:null,outsideYear:null};
const compose={mode:'MODAL',kind:'LEAVE_DAY',leaveForm:leave,correctionForm:correction,day:{workDate:correction.workDate,inputRevision:3,sourceFingerprint:correction.sourceFingerprint,effectiveEvents:[],events:[],schedule:null,confirmation:null},preview:null,approval,conflict:false};
function envelope(a:Record<string,unknown>={},c:Record<string,unknown>|null=null,error?:string):PageEnvelope{return{page:'request/mine',csrf,data:{...principal,buckets:[bucket],requests:[request],form:leave,annual:{...annual,...a},compose:c?{...compose,...c}:null,error}};}
function response(data:PageEnvelope,status=200){return new Response(JSON.stringify(data),{status,headers:{'Content-Type':'application/vnd.worklog.page+json'}});}
function preview(c:Record<string,unknown>={}){return envelope({}, {...compose,preview:{quantityDays:2,availableDays:9,selectedBucketAvailableDays:9,policy:{code:'ANNUAL_LEAVE',name:'연차',revision:1},approval,eligible:true,message:'미리보기 완료'},...c});}
beforeEach(()=>{history.replaceState(null,'','/me/requests?year=2026');Object.defineProperty(HTMLDialogElement.prototype,'showModal',{configurable:true,value:function(this:HTMLDialogElement){this.open=true;}});Object.defineProperty(HTMLDialogElement.prototype,'close',{configurable:true,value:function(this:HTMLDialogElement){this.open=false;}});});
afterEach(()=>{cleanup();vi.restoreAllMocks();vi.unstubAllGlobals();});

describe('연도별 본인 현황과 모달 신청',()=>{

 it('정정 재신청에서 실제 휴게만 확인하면 미리보기와 직접 제출을 막고 입력을 유지한다',()=>{
  const fetcher=vi.fn();vi.stubGlobal('fetch',fetcher);
  const correctionForm={...correction,predecessorRequestId:'previous',reason:'퇴근 보완',actualBreaks:'2026-10-28T12:00/2026-10-28T13:00'};
  const view=render(<App initial={envelope({}, {kind:'ATTENDANCE_CORRECTION',correctionForm})}/>);
  const action=view.getByRole('button',{name:'미리보기'}) as HTMLButtonElement;
  expect(action.disabled).toBe(false);
  fireEvent.click(view.getByLabelText('실제 휴게를 확인했습니다'));
  expect(view.getByRole('alert').textContent).toContain('실제 휴게를 확인하려면 실제 근로도 함께 확인해 주세요.');
  expect(action.disabled).toBe(true);
  fireEvent.submit(action.form!);
  expect(fetcher).not.toHaveBeenCalled();
  fireEvent.click(view.getByLabelText('제안 구간의 실제 근로를 확인했습니다'));
  expect(action.disabled).toBe(false);
  expect(new FormData(action.form!).get('actualBreaks')).toBe(correctionForm.actualBreaks);
 });
 it.each([null,'previous'])('마감된 월에는 정정 작성과 재신청을 열지 않고 기준일 조회를 유지한다 (%s)',predecessorRequestId=>{
  history.replaceState(null,'','/me/requests/new?kind=ATTENDANCE_CORRECTION&date=2026-10-28');
  const correctionForm={...correction,predecessorRequestId,reason:predecessorRequestId?'퇴근 보완':''};
  const view=render(<App initial={envelope({}, {kind:'ATTENDANCE_CORRECTION',monthClosed:true,correctionForm})}/>);
  expect(view.getByText(/마감된 월입니다/)).toBeTruthy();
  expect(view.getByLabelText(/정정할 날짜/)).toBeTruthy();
  expect(view.queryByLabelText('퇴근 시각')).toBeNull();
  expect(view.container.querySelector('form[action="/me/requests/correction"]')).toBeNull();
  expect(view.queryByRole('link',{name:'일반 작성 페이지'})).toBeNull();
 });
 it('근태 신청은 네 카드로 시작하고 선택 전에는 이력과 작성 버튼을 숨긴다',()=>{
  const initial=envelope();
  const view=render(<AnnualRequestPage {...initial} data={{...initial.data,applicationHub:true}} reload={()=>{}}/>);
  const cards=within(view.getByRole('navigation',{name:'신청 유형'}));
  for(const [name,kind] of [['휴가','LEAVE_DAY'],['출퇴근 정정','ATTENDANCE_CORRECTION'],['연장근무','OVERTIME'],['사외 근무','OUTSIDE_WORK']]){
   const card=cards.getByRole('link',{name});
   expect(card.getAttribute('href')).toContain(`kind=${kind}`);
   expect(card.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
  }
  expect(cards.getByRole('link',{name:'출퇴근 정정'}).textContent).toContain('출퇴근 누락·시각 정정');
  expect(cards.getAllByRole('link').every(card=>card.hasAttribute('data-application-kind'))).toBe(true);
  expect(view.queryByRole('region',{name:'연차 현황'})).toBeNull();
  expect(view.queryByRole('table',{name:/신청 이력/})).toBeNull();
  expect(view.queryByRole('link',{name:/신청서 작성/})).toBeNull();
 });
 it('선택한 사외 근무의 실제 목록과 기존 작성 화면을 연결한다',()=>{
  const initial=envelope({requests:[{...request,kind:'OUTSIDE_WORK',outsideWorkKind:'FIELD'}]});
  const view=render(<AnnualRequestPage {...initial} data={{...initial.data,applicationHub:true,applicationKind:'OUTSIDE_WORK'}} reload={()=>{}}/>);
  expect(view.getByRole('link',{name:'사외 근무'}).getAttribute('aria-current')).toBe('page');
  expect(view.queryByRole('region',{name:'연차 현황'})).toBeNull();
  const write=view.getByRole('link',{name:'사외 근무 신청서 작성'});
  expect(write.getAttribute('href')).toContain('/me/outside-work');
  expect(write.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
  expect(view.getByRole('link',{name:'외근(사외 근무) 상세'}).getAttribute('href')).toBe('/requests/request-1');
 });
 it.each([
  ['LEAVE_DAY','휴가','/me/requests/new'],
  ['ATTENDANCE_CORRECTION','출퇴근 정정','/me/requests/new'],
  ['OVERTIME','연장근무','/me/overtime'],
  ['OUTSIDE_WORK','사외 근무','/me/outside-work'],
 ])('%s 신청서 작성 링크는 공통 크기와 기존 경로를 제공한다',(kind,name,path)=>{
  const initial=envelope();
  const view=render(<AnnualRequestPage {...initial} data={{...initial.data,applicationHub:true,applicationKind:kind}} reload={()=>{}}/>);
  const write=view.getByRole('link',{name:`${name} 신청서 작성`});
  expect(write.classList.contains('t-application-write-compact')).toBe(true);
  expect(new URL(write.getAttribute('href')!,location.href).pathname).toBe(path);
  expect(write.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
 });
 it('전체 신청 이력은 저장된 신청서 코드로 서버 조회하고 네 유형을 표시한다',()=>{
  const initial=envelope({bySubmission:true,submittedYears:[2024],hasNext:true,formCode:'E01',formCodes:[{code:'E01',name:'사외 근무 신청서'}],requests:[
   request,{...request,id:'correction',kind:'ATTENDANCE_CORRECTION'},
   {...request,id:'overtime',kind:'OVERTIME'}, {...request,id:'outside',kind:'OUTSIDE_WORK',outsideWorkKind:'REMOTE'},
  ]});
  const view=render(<AnnualRequestPage {...initial} reload={()=>{}}/>);
  const filter=view.getByRole('search',{name:'연도별 근태 조회'}) as HTMLFormElement;
  expect(new FormData(filter).get('submittedYear')).toBe('2026');
  expect(new FormData(filter).get('formCode')).toBe('E01');
  const year=within(filter).getByRole('combobox',{name:'조회년도'});
  expect(within(year).getAllByRole('option').map(option=>option.textContent)).toEqual(['2026년','2024년']);
  expect(view.getByRole('link',{name:'다음'}).getAttribute('href')).toContain('submittedYear=2026');
  expect(within(filter).getByRole('option',{name:'E01 · 사외 근무 신청서'})).toBeTruthy();
  expect(view.getByRole('link',{name:'종일 연차 상세'})).toBeTruthy();
  expect(view.getByRole('link',{name:'출퇴근·휴게 정정 상세'})).toBeTruthy();
  expect(view.getByRole('link',{name:'연장근무 상세'})).toBeTruthy();
  expect(view.getByRole('link',{name:'재택(사외 근무) 상세'})).toBeTruthy();
 });
 it('고객사 휴가는 연차 선택 없이 편집 화면에서 선택한 정책 버전으로 제출한다',async()=>{
  const company={id:'company-type',versionId:'company-v2',code:'L11',name:'경조휴가',systemKind:null,unit:'DAY',payKind:'PAID',deductionRule:'NONE'};
  const annualType={...company,id:'annual',versionId:'annual-v1',code:'A01',name:'연차',systemKind:'ANNUAL_LEAVE',deductionRule:'LEAVE_DAY'};
  const selected={...leave,from:leave.from,to:leave.from,reason:'가족 행사',bucketId:null,attendanceTypeId:company.id,expectedAttendanceTypeVersionId:company.versionId,leavePart:'FULL'};
  const fetcher=vi.fn<typeof fetch>().mockResolvedValue(response(envelope({createdId:'company-application'})));
  vi.stubGlobal('fetch',fetcher);
  const initial=envelope({},{...compose,leaveTypes:[annualType,company],leaveForm:{...leave,bucketId:null,to:leave.from}});
  initial.data.buckets=[];
  const view=render(<App initial={initial}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByRole('combobox',{name:'휴가 종류'}),{target:{value:company.id}});
  expect(within(view.getByLabelText('휴가 단위')).queryByRole('option',{name:'오전 반차'})).toBeNull();
  expect(view.queryByRole('group',{name:'사용할 연차'})).toBeNull();
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:selected.reason}});
  expect(view.queryByRole('button',{name:'미리보기'})).toBeNull();
  fireEvent.click(view.getByRole('button',{name:'신청 제출'}));
  await view.findByRole('status',{name:'신청 접수 결과'});
  expect(fetcher).toHaveBeenCalledTimes(1);
  expect(new URL(String(fetcher.mock.calls[0][0]),location.href).pathname).toBe('/me/requests/leave');
  const data=new URLSearchParams(fetcher.mock.calls[0][1]?.body as URLSearchParams);
  expect(data.get('attendanceTypeId')).toBe(company.id);
  expect(data.get('expectedAttendanceTypeVersionId')).toBe(company.versionId);
  expect(data.get('bucketId')).toBeNull();
 });
 it('회사 휴가명으로 원신청과 취소를 구분해 조회한다',()=>{
  const vacation={...request,companyLeaveName:'경조휴가',leavePart:'PM',quantityDays:0.5};
  const cancel={...vacation,id:'cancel',kind:'CANCEL_LEAVE',originalRequestId:vacation.id};
  const view=render(<App initial={envelope({requests:[vacation,cancel]})}/>);
  expect(view.getByRole('link',{name:'경조휴가 · 오후 반차 상세'})).toBeTruthy();
  expect(view.getByRole('link',{name:'경조휴가 · 오후 반차 취소 상세'})).toBeTruthy();
 });
 it('유형별 연간 신청에서 회사 휴가 취소와 기존 연차 취소를 구분한다',()=>{
  const company={id:'company-type',code:'L11',name:'경조휴가 개정',systemKind:null,supported:true};
  const original={...annual.summaries[0],kind:'CANCEL_LEAVE'};
  const custom={...original,typeId:company.id,code:company.code,name:'경조휴가'};
  const view=render(<App initial={envelope({types:[type,company],summaries:[custom,original]})}/>);
  const summary=within(view.getByRole('table',{name:'유형별 연간 신청'}));
  expect(within(summary.getByRole('row',{name:/경조휴가/})).getByText('휴가 취소')).toBeTruthy();
  expect(within(summary.getByRole('row',{name:/연차 취소/})).getByText('연차')).toBeTruthy();
 });
 it('휴가 시작일을 바꾸면 실패한 조회를 재시도하고 새 날짜에 사라진 유형은 제출할 수 없다',async()=>{
  const company={id:'paid',versionId:'v1',code:'L31',name:'특별휴가',systemKind:null,unit:'DAY_HALF',payKind:'PAID',deductionRule:'NONE'};
  const fetcher=vi.fn<typeof fetch>()
    .mockRejectedValueOnce(new TypeError('network'))
    .mockResolvedValueOnce(new Response(JSON.stringify({types:[]}),{headers:{'Content-Type':'application/json'}}));
  vi.stubGlobal('fetch',fetcher);
  const first={...leave,from:'2026-11-01',to:'2026-11-01',leavePart:'AM',attendanceTypeId:company.id,bucketId:null};
  const view=render(<AnnualRequestPage {...envelope({},{...compose,leaveTypes:[company],leaveForm:first})} reload={()=>{}} onClose={()=>{}}/>);
  fireEvent.change(view.getByLabelText('반차 사용일'),{target:{value:'2026-11-06'}});
  const retry=await view.findByRole('button',{name:'다시 조회'});
  expect(String(fetcher.mock.calls[0][0])).toBe('/me/requests/leave-types?date=2026-11-06');
  expect((view.getByRole('button',{name:'신청 제출'}) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(retry);
  await view.findByText('이 날짜에 신청할 수 있는 휴가 종류가 없습니다.');
  expect(view.container.querySelector('.wl-compose-kind span')?.textContent).toBe('휴가 신청');
  expect(new FormData(view.container.querySelector('form[action="/me/requests/leave"]')!).get('attendanceTypeId')).toBeNull();
  expect((view.getByRole('button',{name:'신청 제출'}) as HTMLButtonElement).disabled).toBe(true);
 });
 it.each([['AM','오전 반차'],['PM','오후 반차']])('%s 반차는 편집 화면에서 하루와 선택한 단위를 직접 제출한다',async(part,label)=>{
  const selected={...leave,leavePart:part,from:'2026-11-03',to:'2026-11-03',reason:'개인 일정'};
  const fetcher=vi.fn<typeof fetch>().mockResolvedValue(response(envelope({createdId:'half-day-application'})));
  vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByLabelText('휴가 단위'),{target:{value:part}});
  expect(view.queryByRole('button',{name:/종료일/})).toBeNull();
  fireEvent.change(view.getByLabelText('반차 사용일'),{target:{value:selected.from}});
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:selected.reason}});
  expect(within(view.getByRole('complementary',{name:'신청 요약'})).getByText(label)).toBeTruthy();
  expect((view.getByLabelText('반차 사용일') as HTMLInputElement).value).toBe(selected.from);
  fireEvent.change(view.getByLabelText('휴가 단위'),{target:{value:'FULL'}});
  expect(view.getByRole('button',{name:/종료일/})).toBeTruthy();
  fireEvent.change(view.getByLabelText('휴가 단위'),{target:{value:part}});
  fireEvent.click(view.getByRole('button',{name:'신청 제출'}));
  await view.findByRole('status',{name:'신청 접수 결과'});
  expect(fetcher).toHaveBeenCalledTimes(1);
  const posted=new URLSearchParams(String(fetcher.mock.calls[0][1]?.body));
  expect([posted.get('kind'),posted.get('leavePart'),posted.get('from'),posted.get('to')]).toEqual(['LEAVE_DAY',part,selected.from,selected.from]);
 });
 it('오전 반차와 취소의 상세 링크 및 연차 잔여 소수 일수를 표시한다',()=>{
  const am={...request,leavePart:'AM',quantityDays:0.5,fromDate:leave.from,toDate:leave.from};
  const canceled={...am,id:'cancel',kind:'CANCEL_LEAVE',originalRequestId:am.id};
  const balance={...bucket,bucketId:bucket.id,classificationStatus:'CONFIRMED',entitlementYear:2026,balanceDays:3.5};
  const view=render(<App initial={envelope({requests:[am,canceled],attributionBuckets:[balance]})}/>);
  expect(view.getByRole('link',{name:'오전 반차 상세'})).toBeTruthy();
  expect(view.getByRole('link',{name:'오전 반차 취소 상세'})).toBeTruthy();
  expect(within(view.getByRole('table',{name:'연차 잔여 내역'})).getByText('3.5일')).toBeTruthy();
 });
 it('신청서 버전의 결재 순서와 실제 제출용 확인값을 표시한다',()=>{
  const approval={...compose.approval,formName:'휴가 신청서',formCode:'L01',basisDate:'2026-11-18',routeToken:'preview-v3',
   steps:[{stepNumber:1,role:'팀장',approverName:'김팀장',organizationName:'제품팀'},{stepNumber:2,role:'실장',approverName:'이실장',organizationName:'제품실'}]};
  const view=render(<AnnualRequestPage {...envelope({},{...compose,approval})} reload={()=>{}} onClose={()=>{}}/>);
  const route=within(view.getByRole('region',{name:'결재선'}));
  expect(route.getByText(/휴가 신청서/)).toBeTruthy();
  expect(route.queryByText(/L01/)).toBeNull();
  expect(route.getAllByRole('listitem').map(row=>row.querySelector('strong')?.textContent).slice(1)).toEqual(['김팀장','이실장']);
  expect(new FormData(view.container.querySelector('form[action="/me/requests/leave"]')!).get('routeToken')).toBe('preview-v3');
 });
 it('신청 창의 X로 닫고 입력이 있으면 기존 손실 확인을 지킨다',()=>{
  const confirm=vi.spyOn(window,'confirm').mockReturnValue(false);
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'보존할 입력'}});
  fireEvent.click(view.getByRole('button',{name:'신청 창 닫기'}));
  expect(confirm).toHaveBeenCalledTimes(1);
  expect(view.getByRole('dialog')).toBeTruthy();
  confirm.mockReturnValue(true);
  fireEvent.click(view.getByRole('button',{name:'신청 창 닫기'}));
  expect(view.queryByRole('dialog')).toBeNull();
 });
 it('공통 모달을 열면 결재선·작성자·신청서가 보이고 입력 보호를 공통 모달에 위임한다',()=>{
  const onClose=vi.fn();
  const initial=envelope({},compose);
  initial.data.employeeHeader={employeeName:'합성 직원',employeeNo:'24001',organizationName:'제품팀'};
  const view=render(<AnnualRequestPage {...initial} reload={()=>{}} onClose={onClose}/>);
  expect(view.queryByRole('dialog')).toBeNull();
  expect(view.queryByRole('heading',{name:'내 신청 이력'})).toBeNull();
  expect(view.queryByRole('heading',{name:'근태 신청'})).toBeNull();
  const route=within(view.getByRole('region',{name:'결재선'}));
  expect(route.getByText('조직장 결재선')).toBeTruthy();
  expect(route.getByText('합성 조직장')).toBeTruthy();
  const applicant=within(view.getByRole('region',{name:'신청자'}));
  expect(applicant.getByText('합성 직원')).toBeTruthy();
  expect(applicant.getByText('24001')).toBeTruthy();
  expect(applicant.getByText('제품팀')).toBeTruthy();
  expect(view.getByRole('heading',{name:'신청서'})).toBeTruthy();
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'작성 중'}});
  expect(view.container.querySelector('[data-unsaved-changes="true"]')).toBeTruthy();
  expect(new FormData(view.container.querySelector('form[action="/me/requests/leave"]')!).get('mode')).toBe('MODAL');
  expect(view.queryByRole('button',{name:'닫기'})).toBeNull();
  expect(view.container.querySelector('[data-modal-busy="false"]')).toBeTruthy();
 });
 it.each([
  {kind:'LEAVE_DAY',date:'2026-11-09',action:'leave'},
  {kind:'ATTENDANCE_CORRECTION',date:'2026-10-26',action:'correction'},
 ])('날짜로 연 $kind ($date) 신청은 공통 신청 내용에 날짜를 채운다',({kind,date,action})=>{
  history.replaceState(null,'',`/me/requests/new?year=2026&kind=${kind}&date=${date}`);
  const initial=envelope({}, {kind,leaveForm:{...leave,from:date,to:date},correctionForm:{...correction,workDate:date},day:{...compose.day,workDate:date}});
  const view=render(<AnnualRequestPage {...initial} reload={()=>{}} onClose={()=>{}}/>);
  const routing=view.getByRole('region',{name:'결재선'});
  const applicant=view.getByRole('region',{name:'신청자'});
  const content=view.getByRole('region',{name:'신청 내용'});
  const stamps=within(routing).getByRole('list',{name:'결재란'});
  const steps=within(stamps).getAllByRole('listitem');
  expect(steps.map(step=>step.querySelector('.wl-stamp-role')?.textContent)).toEqual(['기안','결재']);
  expect(within(steps[1]).getByText('합성 조직장')).toBeTruthy();
  expect(routing.compareDocumentPosition(applicant) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(applicant.compareDocumentPosition(content) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  const withinContent=within(content);
  const form=withinContent.getByRole('form',{name:'신청서'}) as HTMLFormElement;
  expect(form.getAttribute('action')).toBe(`/me/requests/${action}`);
  const values=new FormData(form);
  expect(values.get('kind')).toBe(kind);
  if(kind==='LEAVE_DAY') {
   expect(withinContent.getByRole('button',{name:`시작일 ${date}`})).toBeTruthy();
   expect(withinContent.getByRole('button',{name:`종료일 (포함) ${date}`})).toBeTruthy();
   expect([values.get('from'),values.get('to')]).toEqual([date,date]);
  } else {
   expect((withinContent.getByLabelText('정정할 날짜') as HTMLInputElement).value).toBe(date);
   expect(values.get('workDate')).toBe(date);
  }
  const summary=within(form).getByRole('complementary',{name:'신청 요약'});
  const primary=withinContent.getByRole('button',{name:kind==='LEAVE_DAY'?'신청 제출':'미리보기'});
  expect(summary.compareDocumentPosition(primary) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
 });
 it('신청 유형을 변경하면 새 근거 조회 전까지 상단에 이전 결재선을 표시하지 않는다',()=>{
  const view=render(<AnnualRequestPage {...envelope({},compose)} reload={()=>{}} onClose={()=>{}}/>);
  fireEvent.click(view.getByRole('button',{name:'유형 변경'}));
  fireEvent.click(view.getByRole('radio',{name:/출퇴근·휴게 정정/}));
  const route=within(view.getByRole('region',{name:'결재선'}));
  expect(route.getByText('유형·일자 조회 후 확인')).toBeTruthy();
  expect(route.queryByText('합성 조직장')).toBeNull();
 });
 it('연차 선택 시트에서 기간과 잔여를 비교하고 고른 연차를 제출한다',async()=>{
  const second={...bucket,id:'bucket-2',usableFrom:'2026-10-01',usableTo:null,availableDays:4,pendingDays:1};
  const selected={...leave,bucketId:second.id,reason:'합성 연차 신청'};
  const fetcher=vi.fn<typeof fetch>().mockResolvedValue(response(envelope({createdId:'bucket-application'})));
  vi.stubGlobal('fetch',fetcher);
  const initial=envelope({},compose);
  initial.data.buckets=[bucket,second];
  const view=render(<App initial={initial}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  const sheet=within(view.getByRole('group',{name:'사용할 연차'}));
  expect(sheet.getByText('시작일')).toBeTruthy();
  expect(sheet.getByText('종료일')).toBeTruthy();
  const first=sheet.getByRole('radio',{name:/연차 1.*사용 가능 9일/}) as HTMLInputElement;
  const next=sheet.getByRole('radio',{name:/연차 2.*2026-10-01.*종료 없음.*사용 가능 4일.*결재 대기 1일/}) as HTMLInputElement;
  expect(first.checked).toBe(true);
  fireEvent.click(next);
  expect(next.checked).toBe(true);
  expect(first.checked).toBe(false);
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:selected.reason}});
  fireEvent.click(view.getByRole('button',{name:'신청 제출'}));
  await view.findByRole('status',{name:'신청 접수 결과'});
  expect(new URLSearchParams(fetcher.mock.calls[0][1]?.body as URLSearchParams).getAll('bucketId')).toEqual([second.id]);
 });
 it('신청서 안의 날짜 시트에서 시작일과 종료일을 선택해 제출한다',async()=>{
  const edited={...leave,from:'2026-11-03',to:'2026-11-06',reason:'기간 확인'};
  const fetcher=vi.fn<typeof fetch>().mockResolvedValue(response(envelope({createdId:'period-application'})));
  vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  const sheet=within(view.getByRole('group',{name:'신청 기간'}));
  const from=sheet.getByRole('button',{name:/^시작일/});
  const to=sheet.getByRole('button',{name:/^종료일/});
  expect(sheet.queryByRole('textbox')).toBeNull();
  fireEvent.click(from);
  const fromCalendar=within(sheet.getByRole('region',{name:'시작일 선택'}));
  fireEvent.click(fromCalendar.getByRole('button',{name:edited.from}));
  expect(document.activeElement).toBe(from);
  expect(from.getAttribute('aria-expanded')).toBe('false');
  expect(to.getAttribute('aria-invalid')).toBe('true');
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:edited.reason}});
  fireEvent.click(view.getByRole('button',{name:'신청 제출'}));
  expect(fetcher).not.toHaveBeenCalled();
  expect(document.activeElement).toBe(to);
  fireEvent.click(to);
  const toCalendar=within(sheet.getByRole('region',{name:'종료일 선택'}));
  expect(toCalendar.getByRole('button',{name:leave.to}).hasAttribute('disabled')).toBe(true);
  fireEvent.click(toCalendar.getByRole('button',{name:edited.to}));
  expect(to.getAttribute('aria-invalid')).not.toBe('true');
  fireEvent.click(view.getByRole('button',{name:'신청 제출'}));
  await view.findByRole('status',{name:'신청 접수 결과'});
  const sent=new URLSearchParams(fetcher.mock.calls[0][1]?.body as URLSearchParams);
  expect(sent.getAll('from')).toEqual([edited.from]);
  expect(sent.getAll('to')).toEqual([edited.to]);
 });
 it('달력에서 키보드로 월을 넘기고 Escape로 신청서는 유지한 채 날짜 선택만 닫는다',()=>{
  const view=render(<App initial={envelope({}, {...compose,leaveForm:{...leave,from:'2026-12-31',to:'2027-01-04'}})}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  const trigger=view.getByRole('button',{name:/^시작일/});
  fireEvent.click(trigger);
  const calendar=within(view.getByRole('region',{name:'시작일 선택'}));
  const lastDay=calendar.getByRole('button',{name:'2026-12-31'});
  expect(document.activeElement).toBe(lastDay);
  fireEvent.keyDown(lastDay,{key:'ArrowRight'});
  const firstDay=calendar.getByRole('button',{name:'2027-01-01'});
  expect(document.activeElement).toBe(firstDay);
  fireEvent.keyDown(firstDay,{key:'Escape'});
  expect(view.queryByRole('region',{name:'시작일 선택'})).toBeNull();
  expect(document.activeElement).toBe(trigger);
  expect(view.getByRole('dialog')).toBeTruthy();
  expect(trigger.textContent).toContain('2026-12-31');
 });
 it('고를 수 있는 연차가 없으면 신청 제출을 막는다',()=>{
  const fetcher=vi.fn<typeof fetch>();
  vi.stubGlobal('fetch',fetcher);
  const initial=envelope({}, {...compose,leaveForm:{...leave,bucketId:null}});
  initial.data.buckets=[];
  const view=render(<App initial={initial}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  const sheet=within(view.getByRole('group',{name:'사용할 연차'}));
  expect(sheet.getByText('사용할 수 있는 연차가 없습니다.')).toBeTruthy();
  expect((view.getByRole('button',{name:'신청 제출'}) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.submit(view.getByRole('form',{name:'신청서'}));
  expect(fetcher).not.toHaveBeenCalled();
 });
 it('페이지 제목 옆에서 신청을 시작하고 조회 필터와 분리한다',()=>{
  const view=render(<App initial={envelope()}/>);
  const head=view.getByRole('heading',{name:'내 신청 이력'}).closest('header')!;
  expect(within(head).getByRole('button',{name:'신청'}).getAttribute('href')).toContain('/me/requests/apply?year=2026');
  expect(within(view.getByRole('search',{name:'연도별 근태 조회'})).queryByRole('button',{name:'신청'})).toBeNull();
 });
 it('연차 내용 단계는 중복 날짜 조회를 숨기고 정정은 근거 날짜 조회를 유지한다',()=>{
  const leaveView=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(leaveView.getByRole('button',{name:'내용 작성으로'}));
  expect(leaveView.queryByRole('button',{name:'유형·일자 조회'})).toBeNull();
  expect(leaveView.getByRole('button',{name:/^시작일/})).toBeTruthy();
  leaveView.unmount();
  const correctionView=render(<App initial={envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION'})}/>);
  fireEvent.click(correctionView.getByRole('button',{name:'내용 작성으로'}));
  expect(correctionView.getByRole('button',{name:'유형·일자 조회'})).toBeTruthy();
 });
 it('작성 요약은 입력 기간과 현재 잔여를 보여주며 서버 확인 전 차감량을 만들지 않는다',()=>{
  const view=render(<App initial={envelope({},compose)}/>);
  const summary=within(view.getByRole('complementary',{name:'신청 요약'}));
  expect(summary.getByText('종일 연차')).toBeTruthy();
  expect(summary.getByText(/9일/)).toBeTruthy();
  expect(summary.queryByText(/예상 차감/)).toBeNull();
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.click(view.getByRole('button',{name:/^종료일/}));
  fireEvent.click(within(view.getByRole('region',{name:'종료일 선택'})).getByRole('button',{name:'2026-11-04'}));
  for (const text of ['시작일', '2026-11-01', '종료일', '2026-11-04']) expect(summary.getByText(text)).toBeTruthy();
  expect(summary.getByText('합성 조직장')).toBeTruthy();
 });
 it('새 유형의 근거를 조회하기 전에는 이전 결재 담당을 요약에 확정 표시하지 않는다',()=>{
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('radio',{name:/출퇴근·휴게 정정/}));
  const summary=within(view.getByRole('complementary',{name:'신청 요약'}));
  expect(summary.getByText('출퇴근·휴게 정정')).toBeTruthy();
  expect(summary.getByText('유형·일자 조회 후 확인')).toBeTruthy();
  expect(summary.queryByText('합성 조직장')).toBeNull();
 });
 it('휴가 제출이 거절되면 편집창에서 서버가 다시 확인한 잔여를 보여 준다',async()=>{
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(response(envelope({currentAvailableDays:7},
   {...compose,leaveForm:{...leave,reason:'새 잔여 확인'}},'연차 잔여를 확인해 주세요.'),422)));
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'새 잔여 확인'}});
  fireEvent.click(view.getByRole('button',{name:'신청 제출'}));
  await view.findByText('연차 잔여를 확인해 주세요.');
  const reopened=within(await view.findByRole('dialog',{name:'근태 신청'}));
  expect(reopened.getByRole('alert').textContent).toContain('연차 잔여를 확인해 주세요.');
  expect(within(reopened.getByRole('navigation',{name:'신청 작성 단계'})).getByText('내용 작성').getAttribute('aria-current')).toBe('step');
  const summary=within(reopened.getByRole('complementary',{name:'신청 요약'}));
  expect(summary.getByText('7일')).toBeTruthy();
  expect(summary.queryByText('9일')).toBeNull();
 });
 it('실제 생성 ID가 있을 때 접수 안내와 상세 링크를 상태 영역으로 제공한다',()=>{
  const view=render(<App initial={envelope({createdId:'created-request'})}/>);
  const status=within(view.getByRole('status',{name:'신청 접수 결과'}));
  expect(status.getByText('신청을 접수했습니다.')).toBeTruthy();
  expect(status.getByRole('link',{name:'생성한 신청 상세'}).getAttribute('href')).toBe('/requests/created-request');
  expect(status.getByText(/승인 결과는 신청 상세/)).toBeTruthy();
 });
 it('미래 연차에서 정정으로 바꾸면 오늘 날짜를 제안하고 한 번의 다음 동작으로 내용에 진입한다',async()=>{
  const future='2026-11-03';
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(response(envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION',correctionForm:correction}))));
  const view=render(<App initial={envelope({}, {...compose,leaveForm:{...leave,from:future},correctionForm:{...correction,workDate:future}})}/>);
  fireEvent.click(view.getByRole('radio',{name:/출퇴근·휴게 정정/}));
  expect((view.getByLabelText('정정할 날짜') as HTMLInputElement).value).toBe(annual.today);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  await waitFor(()=>expect(within(view.getByRole('navigation',{name:'신청 작성 단계'})).getByText('내용 작성').getAttribute('aria-current')).toBe('step'));
  expect(view.getByLabelText('신청 사유')).toBeTruthy();
 });
 it('휴가 작성에는 두 단계가 표시되고 정정을 고르면 제출 전 확인 단계가 추가된다',()=>{
  const view=render(<App initial={envelope({},compose)}/>);
  const steps=view.getByRole('navigation',{name:'신청 작성 단계'});
  expect(within(steps).getByText('신청 유형').getAttribute('aria-current')).toBe('step');
  expect(view.getByRole('radio',{name:/휴가 신청/})).toBeTruthy();
  expect(view.getByRole('radio',{name:/출퇴근·휴게 정정/})).toBeTruthy();
  expect(view.queryByRole('radio',{name:/병가/})).toBeNull();
  expect(within(steps).queryByText('제출 전 확인')).toBeNull();
  fireEvent.click(view.getByRole('radio',{name:/출퇴근·휴게 정정/}));
  expect(within(steps).getByText('제출 전 확인')).toBeTruthy();
  fireEvent.click(view.getByRole('radio',{name:/휴가 신청/}));
  expect(view.queryByRole('textbox',{name:'신청 사유'})).toBeNull();
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  expect(within(steps).getByText('내용 작성').getAttribute('aria-current')).toBe('step');
  expect(view.getByRole('textbox',{name:'신청 사유'})).toBeTruthy();
 });
 it('정정 미리보기 후 내용을 수정하면 같은 입력을 유지하고 다시 확인한다',async()=>{
  const draft={...compose,kind:'ATTENDANCE_CORRECTION',correctionForm:{...correction,reason:'확인할 내용'}};
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(response(preview({kind:draft.kind,correctionForm:draft.correctionForm}))));
  const view=render(<App initial={envelope({}, {...draft,correctionForm:correction})}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'확인할 내용'}});
  fireEvent.click(view.getByRole('button',{name:'미리보기'}));
  await waitFor(()=>expect(within(view.getByRole('navigation',{name:'신청 작성 단계'})).getByText('제출 전 확인').getAttribute('aria-current')).toBe('step'));
  expect(view.getByRole('button',{name:'신청 제출'}).hasAttribute('disabled')).toBe(false);
  fireEvent.click(view.getByRole('button',{name:'내용 수정'}));
  expect((view.getByRole('textbox',{name:'신청 사유'}) as HTMLTextAreaElement).value).toBe('확인할 내용');
  expect(view.queryByRole('button',{name:'신청 제출'})).toBeNull();
  expect(new FormData(view.container.querySelector('form[action="/me/requests/correction"]')!).get('commandId')).toBe('correction-command');
 });
 it('내 신청 이력에서 현재 페이지 검색을 제거하고 서버 필터와 이력을 유지한다',()=>{
  const view=render(<App initial={envelope({requests:[request,{...request,id:'correction-1',kind:'ATTENDANCE_CORRECTION',reason:'퇴근 누락'}],hasNext:true})}/>);
  expect(view.queryByRole('searchbox',{name:'현재 페이지 신청 검색'})).toBeNull();
  const board=view.getByRole('region',{name:'내 대상 신청 이력'});
  expect(within(board).getByRole('link',{name:'종일 연차 상세'})).toBeTruthy();
  expect(within(board).getByRole('link',{name:'출퇴근·휴게 정정 상세'})).toBeTruthy();
  expect(within(board).queryByText('퇴근 누락')).toBeNull();
  const summary=within(view.getByRole('table',{name:'유형별 연간 신청'}));
  for (const title of ['사용 일수','예정 일수','대기 일수']) expect(summary.getByText(title)).toBeTruthy();
  expect(within(view.getByRole('search',{name:'연도별 근태 조회'})).getByLabelText('상태')).toBeTruthy();
  expect(view.getByRole('navigation',{name:'내 신청 페이지'}).querySelector('a')?.getAttribute('href')).toContain('year=2026');
 });
 it('이력 표는 신청 정보와 현재 상태를 한 줄에 표시한다',()=>{
  const columns=['신청 유형','대상','시작일','종료일','일수','결재자','상태','결재 단계','상세','재신청'];
  const view=render(<App initial={envelope({
   requests:[{...request,toDate:request.fromDate,quantityDays:1,status:'APPROVED',effectStatus:'EFFECTIVE',reason:'상세에서 확인할 사유'},
    {...request,id:'canceled',status:'APPROVED',effectStatus:'CANCELED'},
    {...request,id:'correction',kind:'ATTENDANCE_CORRECTION',toDate:request.fromDate,status:'APPROVED',effectStatus:'SUPERSEDED'},
    {...request,id:'pending',leavePart:'AM',toDate:request.fromDate,quantityDays:0.5,currentStep:2,totalSteps:3}],
  })}/>);
  const own=within(view.getByRole('region',{name:'내 대상 신청 이력'}));
  expect(own.getAllByRole('columnheader').map(cell=>cell.textContent)).toEqual(columns);
  expect(own.getAllByRole('cell').map(cell=>cell.textContent?.trim())).toEqual([
   '종일 연차','합성 직원','2026-11-01','2026-11-01','1일','합성 조직장','완료','','','',
   '종일 연차','합성 직원','2026-11-01','2026-11-02','2일','합성 조직장','취소 완료','','','',
   '출퇴근·휴게 정정','합성 직원','2026-11-01','2026-11-01','—','합성 조직장','후속 정정으로 대체','','','',
   '오전 반차','합성 직원','2026-11-01','2026-11-01','0.5일','합성 조직장','결재처리중','2/3단계','','',
  ]);
  expect(own.getByRole('table').closest('.t-sheet-compact')).toBeTruthy();
  expect(own.queryByRole('navigation',{name:'내 신청 페이지'})).toBeNull();
  const detail=own.getAllByRole('link',{name:'종일 연차 상세'})[0];
  expect(detail.getAttribute('href')).toBe('/requests/request-1');
  expect(detail.getAttribute('title')).toBe('종일 연차 상세');
  expect(detail.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
 });
 it('정정 동작은 한글 문구로 표시하며 KEEP·SET·CLEAR 전송값을 보존한다',()=>{
  const view=render(<App initial={envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION'})}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  const action=view.getByLabelText('출근 변경');
  expect(within(action).getByRole('option',{name:'유지'}).getAttribute('value')).toBe('KEEP');
  expect(within(action).getByRole('option',{name:'시각 수정'}).getAttribute('value')).toBe('SET');
  expect(within(action).getByRole('option',{name:'누락으로 정정'}).getAttribute('value')).toBe('CLEAR');
  expect(view.queryByText(/KEEP은/)).toBeNull();
 });
 it('내용 작성에서 유형 단계로 돌아오면 선택 카드로 초점을 옮기고 입력을 유지한다',()=>{
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'유지할 사유'}});
  fireEvent.click(view.getByRole('button',{name:'이전'}));
  expect(document.activeElement).toBe(view.getByRole('radio',{name:/휴가 신청/}));
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  expect((view.getByRole('textbox',{name:'신청 사유'}) as HTMLTextAreaElement).value).toBe('유지할 사유');
 });
 it('정정 제출 전 확인에는 제안 출퇴근·실제 근로·휴게 내용을 함께 보여준다',()=>{
  const view=render(<App initial={preview({kind:'ATTENDANCE_CORRECTION',correctionForm:{...correction,inAction:'SET',requestedInAt:'2026-10-28T09:00',outAction:'CLEAR',presenceAsWork:true,breaksConfirmed:true,actualBreaks:'2026-10-28T12:00/2026-10-28T13:00',reason:'정정 내용'}})}/>);
  const review=within(view.getByRole('region',{name:'신청 미리보기'}));
  for (const text of ['출근 변경', '시각 수정', '출근 시각', '2026-10-28 09:00', '퇴근 변경', '누락으로 정정', '실제 근로', '실제 휴게']) {
   expect(review.getByText(text)).toBeTruthy();
  }
  expect(review.getAllByText('확인')).toHaveLength(2);
  const breaks=within(review.getByRole('table',{name:'정정 휴게 구간'}));
  expect(breaks.getByRole('cell',{name:'2026-10-28 12:00'})).toBeTruthy();
  expect(breaks.getByRole('cell',{name:'2026-10-28 13:00'})).toBeTruthy();
 });
 it('유형만 바꿨다가 돌아오면 원래 조회일과 작성 내용을 유지한다',()=>{
  const fetcher=vi.fn();vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'유형 전환 보존'}});
  fireEvent.click(view.getByRole('button',{name:'유형 변경'}));
  fireEvent.click(view.getByRole('radio',{name:/출퇴근·휴게 정정/}));
  fireEvent.click(view.getByRole('radio',{name:/휴가 신청/}));
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  expect(fetcher).not.toHaveBeenCalled();
  expect((view.getByRole('textbox',{name:'신청 사유'}) as HTMLTextAreaElement).value).toBe('유형 전환 보존');
 });
 it('적격하지 않은 미리보기의 사유를 확인 단계에 보여주고 제출을 차단한다',()=>{
  const data=preview();
  const c=data.data.compose as ComposeView;
  const result=preview({kind:'ATTENDANCE_CORRECTION',preview:{...c.preview,eligible:false,message:'결재 담당자의 현재 자격을 확인하세요'}});
  const view=render(<App initial={result}/>);
  expect(within(view.getByRole('region',{name:'신청 미리보기'})).getByText('결재 담당자의 현재 자격을 확인하세요')).toBeTruthy();
  expect(view.getByRole('button',{name:'신청 제출'}).hasAttribute('disabled')).toBe(true);
 });
 it('휴가 제출 중 중복 요청을 막고 422 응답은 내용 단계·입력·동일 명령을 유지한다',async()=>{
  let resolve!:(value:Response)=>void;
  const fetcher=vi.fn().mockReturnValue(new Promise<Response>(done=>{resolve=done;}));vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'검증 응답 보존'}});
  const getForm=()=>view.container.querySelector('form[action="/me/requests/leave"]') as HTMLFormElement;
  const commandId=String(new FormData(getForm()).get('commandId'));
  const button=view.getByRole('button',{name:'신청 제출'});
  fireEvent.click(button);fireEvent.click(button);
  expect(fetcher).toHaveBeenCalledTimes(1);
  expect(view.getByRole('button',{name:'닫기'}).hasAttribute('disabled')).toBe(true);
  resolve(response(envelope({}, {...compose,leaveForm:{...leave,reason:'검증 응답 보존',commandId}},'기간을 다시 확인하세요'),422));
  await waitFor(()=>expect(view.getByRole('alert').textContent).toContain('기간을 다시 확인하세요'));
  expect((view.getByRole('textbox',{name:'신청 사유'}) as HTMLTextAreaElement).value).toBe('검증 응답 보존');
  expect(new FormData(getForm()).get('commandId')).toBe(commandId);
  expect(within(view.getByRole('navigation',{name:'신청 작성 단계'})).getByText('내용 작성').getAttribute('aria-current')).toBe('step');
  expect(document.activeElement).toBe(view.getByRole('alert'));
 });
 it('제목 아래 조회와 서버의 전체 신청·상태별 건수를 표시한다',()=>{
  const view=render(<App initial={envelope({requestCounts:{total:58,pending:9,approved:31,rejected:12},hasNext:true,status:'PENDING',formCode:'L01'})}/>);
  const header=view.getByRole('heading',{name:'내 신청 이력'}).closest('header');
  expect(header?.nextElementSibling).toBe(view.getByRole('search',{name:'연도별 근태 조회'}));
  const balance=within(view.getByRole('region',{name:'연차 잔여 내역'}));
  expect(balance.getByRole('link',{name:'내 연차 내역'}).getAttribute('href')).toBe('/me/leave-ledger');
  expect(view.queryByText('등록·부여·이월·조정')).toBeNull();
  expect(view.queryByText('연도별 연차 잔여')).toBeNull();
  expect([...view.container.querySelectorAll('.t-annual-metrics > section')].map(card=>[card.querySelector('h2')?.textContent,card.querySelector('h2 .t-tag')?.className,card.querySelector('strong')?.textContent])).toEqual([
   ['전체 신청','t-tag','58건'],['결재 대기','t-tag amber','9건'],['결재 완료','t-tag green','31건'],['반려','t-tag red','12건'],
  ]);
  expect(view.getByRole('button',{name:'신청'}).getAttribute('href')).toContain('/me/requests/apply?year=2026');
  expect(view.container.querySelector('form[action="/me/requests/leave"]')).toBeNull();
  expect(view.getByLabelText('조회년도')).toBeTruthy();
  expect(view.queryByText(/적용 연도를 확인할 연차 내역/)).toBeNull();
  const text=view.container.textContent??'';
  for(const hidden of['기준 시각','목록 필터와 무관한','선택 연도 · 오늘까지 유효한 승인','조회 시점 오늘','대기는 예약·차감하지 않음',
    '본인 대상의 원신청 기간·일수입니다','귀속연도 잔액은 현재 원장 잔액입니다','신청 건수와 휴가 DAY는','오늘 이후 · 승인 시 이미 차감','자동 발생량·연초 잔여가 아님','확인 묶음의 현재 잔액','귀속 확인 자료의 부분합',' DAY'])
    expect(text).not.toContain(hidden);
 });
 it('조회 결과가 비어 있으면 네 신청 지표를 0건으로 표시한다',()=>{
  const view=render(<App initial={envelope({coverage:'NO_REGISTERED_DATA',requests:[],summaries:[],requestCounts:{total:0,pending:0,approved:0,rejected:0}})}/>);
  expect([...view.container.querySelectorAll('.t-annual-metrics strong')].map(node=>node.textContent)).toEqual(['0건','0건','0건','0건']);
  expect(within(view.getByRole('table',{name:'연차 잔여 내역'})).getByText('표시할 연차 내역이 없습니다.')).toBeTruthy();
  expect(within(view.getByRole('table',{name:'유형별 연간 신청'})).getByText('조회된 신청이 없습니다.')).toBeTruthy();
  expect(view.queryByText(/선택 연도의 등록 자료가 없습니다/)).toBeNull();
 });
 it('목록 필터와 별개로 본인 대상만 표시하고 대리 작성 데이터는 숨긴다',()=>{
  const view=render(<App initial={envelope({status:'PENDING',hasNext:true,authoredHasNext:true,authoredRequests:[{...request,id:'proxy',targetEmployeeName:'대리 대상'}]})}/>);
  expect(view.getByRole('heading',{name:'내 대상 신청 이력'})).toBeTruthy();
  expect(view.queryByRole('heading',{name:'내가 대리 작성한 이력'})).toBeNull();
  expect(view.queryByText('대리 대상')).toBeNull();
  expect(view.getByRole('navigation',{name:'내 신청 페이지'}).querySelector('a')?.getAttribute('href')).toContain('status=PENDING');
 });
 it('휴가 신청 상단은 기준 연도와 기간별 원장 수치를 표시하고 미확인 일수를 구분한다',()=>{
  const initial=envelope({year:2025,registeredDays:7.5,attributedBalanceDays:3.5,unknownBucketCount:1,attributionPartial:true,attributionBuckets:[
   {bucketId:'known',classificationStatus:'CONFIRMED',entitlementYear:2025,usableFrom:'2026-01-01',usableTo:'2026-12-31',balanceDays:3.5,availableDays:3.5,availability:'CURRENT',basis:'합성 근거',accruedDays:8.5,carriedDays:0,usedDays:2},
   {bucketId:'unknown',classificationStatus:'UNCLASSIFIED',entitlementYear:null,usableFrom:'2026-02-01',usableTo:null,balanceDays:2,availableDays:0,availability:'NOT_STARTED',basis:null,accruedDays:null,carriedDays:null,usedDays:null},
  ]});
  const apply=render(<AnnualRequestPage {...initial} data={{...initial.data,applicationHub:true,applicationKind:'LEAVE_DAY'}} reload={()=>{}}/>);
  const balance=apply.getByRole('region',{name:'연차 현황'});
  const types=apply.getByRole('navigation',{name:'신청 유형'});
  expect(types.compareDocumentPosition(balance) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  const history=apply.getByRole('region',{name:'휴가 신청 이력'});
  expect(balance.compareDocumentPosition(history) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  const write=within(history).getByRole('link',{name:'휴가 신청서 작성'});
  expect(write.classList.contains('t-application-write-compact')).toBe(true);
  const table=within(within(balance).getByRole('table',{name:'연차 현황'}));
  const headers=table.getAllByRole('columnheader').map(h=>h.textContent);
  const lists=table.getAllByRole('row').slice(1);
  const fields=(list:HTMLElement)=>within(list).getAllByRole('cell').map((cell,index)=>[headers[index],cell.textContent]);
  expect(fields(lists[0])).toEqual([
   ['기준년도','2025년'],['사용기준 시작일','2026-01-01'],['사용기준 종료일','2026-12-31'],
   ['발생 일수','8.5일'],['이월 일수','0일'],['사용 일수','2일'],['현재 잔여 일수','3.5일'],
  ]);
  expect(fields(lists[1])).toEqual([
   ['기준년도','미확인'],['사용기준 시작일','2026-02-01'],['사용기준 종료일','종료 없음'],
   ['발생 일수','—'],['이월 일수','—'],['사용 일수','—'],['현재 잔여 일수','2일'],
  ]);
  expect(within(balance).getAllByTitle('등록 자료 없음')).toHaveLength(3);
  expect(within(balance).queryByText(/확인할 수 없는 일수/)).toBeNull();
 });
 it('연차 조회 연도는 귀속 연도 옵션으로 즉시 조회하고 휴가 유형을 유지한다',async()=>{
  history.replaceState(null,'','/me/requests/apply?kind=LEAVE_DAY&year=2024&page=2');
  const initial=envelope({year:2024,hasNext:true,page:2,submittedYears:[2023],entitlementYears:[2026,2025,2024,2021]});
  const next=envelope({year:2021,entitlementYears:[2026,2025,2021]});
  const application={applicationHub:true,applicationKind:'LEAVE_DAY'};
  const fetcher=vi.fn<typeof fetch>().mockResolvedValue(response({...next,data:{...next.data,...application}}));
  vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={{...initial,data:{...initial.data,...application}}}/>);
  const year=within(view.getByRole('region',{name:'연차 현황'})).getByRole('combobox',{name:'조회년도'}) as HTMLSelectElement;
  expect(within(year).getAllByRole('option').map(option=>option.textContent)).toEqual(['2026년','2025년','2024년','2021년']);
  expect(year.value).toBe('2024');
  fireEvent.change(year,{target:{value:'2021'}});
  await waitFor(()=>{
   const target=new URL(String(fetcher.mock.calls[0][0]),location.href);
   expect(target.pathname).toBe('/me/requests/apply');
   expect(target.searchParams.get('year')).toBe('2021');
   expect(target.searchParams.get('kind')).toBe('LEAVE_DAY');
   expect(target.searchParams.has('page')).toBe(false);
  });
  await waitFor(()=>expect(location.search).toContain('year=2021'));
  expect(view.getByRole('link',{name:'휴가'}).getAttribute('aria-current')).toBe('page');
 });
 it('대리 작성 이력은 직원과 담당자 모두에게 표시하지 않는다',()=>{
  const employeeOnly=render(<App initial={envelope({authoredRequests:[]})}/>);
  expect(employeeOnly.queryByRole('heading',{name:'내가 대리 작성한 이력'})).toBeNull();
  cleanup();
  const base=envelope({authoredRequests:[]});
  const admin=render(<App initial={{...base,data:{...base.data,workspacePrincipal:{roles:['EMPLOYEE','ATTENDANCE_ADMIN']}}}}/>);
  expect(admin.queryByRole('heading',{name:'내가 대리 작성한 이력'})).toBeNull();
 });
 it('작성 GET의 모달에 레이블·최초 초점·서버 참조와 일반 페이지 링크를 제공한다',()=>{
  const view=render(<App initial={envelope({},compose)}/>);
  const dialog=view.getByRole('dialog',{name:'근태 신청'});
  expect(dialog.getAttribute('aria-modal')).toBe('true');
  expect(view.getByLabelText('신청 사유')).toBeTruthy();
  expect(view.getByRole('link',{name:'일반 작성 페이지'}).getAttribute('href')).toContain('mode=PAGE');
  expect(view.queryByRole('button',{name:'신청 제출'})).toBeNull();
  expect(dialog.contains(document.activeElement)).toBe(true);
 });
 it('정정 미리보기는 기존 transport로 POST하고 URL·입력·명령을 유지한다',async()=>{
  const draft={...compose,kind:'ATTENDANCE_CORRECTION'};
  const fetcher=vi.fn().mockResolvedValue(response(preview({kind:draft.kind,correctionForm:{...correction,reason:'합성 정정'}})));vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={envelope({},draft)}/>);
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'합성 정정'}});
  const id=new FormData(view.container.querySelector('form[action="/me/requests/correction"]')!).get('commandId');
  fireEvent.click(view.getByRole('button',{name:'미리보기'}));
  await view.findByRole('region',{name:'신청 미리보기'});
  expect(view.getByRole('dialog').textContent).not.toContain('정책 v');
  expect(String(fetcher.mock.calls[0][0])).toContain('/me/requests/preview');
  expect(new URLSearchParams(fetcher.mock.calls[0][1].body).get('commandId')).toBe(id);
  expect(location.pathname).toBe('/me/requests');
  expect(view.getByRole('button',{name:'신청 제출'}).hasAttribute('disabled')).toBe(false);
  expect(view.getAllByText(/합성 조직장/)[0]).toBeTruthy();
  await waitFor(()=>expect(document.activeElement).toBe(view.getByRole('heading',{name:'신청 미리보기'})));
 });
 it('정정 미리보기 이후 편집하면 다시 미리보기를 요구한다',()=>{
  const view=render(<App initial={preview({kind:'ATTENDANCE_CORRECTION'})}/>);
  expect(view.getByRole('button',{name:'신청 제출'}).hasAttribute('disabled')).toBe(false);
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'변경된 사유'}});
  expect(view.queryByRole('button',{name:'신청 제출'})).toBeNull();
  expect(view.getByRole('button',{name:'미리보기'})).toBeTruthy();
 });
 it('입력 중 Escape·닫기는 손실 확인 후 신청 버튼에 초점을 돌린다',()=>{
  const confirm=vi.spyOn(window,'confirm').mockReturnValue(false);
  const view=render(<App initial={envelope({},compose)}/>);
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'입력 중'}});
  fireEvent(view.getByRole('dialog'),new Event('cancel',{cancelable:true}));
  expect(confirm).toHaveBeenCalled();expect(view.getByRole('dialog')).toBeTruthy();
  confirm.mockReturnValue(true);fireEvent.click(view.getByRole('button',{name:'닫기'}));
  expect(view.queryByRole('dialog')).toBeNull();expect(document.activeElement).toBe(view.getByRole('button',{name:'신청'}));
 });
 it('정정은 날짜로 근거를 조회하고 현재 개정·fingerprint·대체 참조를 hidden으로 보낸다',()=>{
  const view=render(<App initial={envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION'})}/>);
  const form=view.container.querySelector('form[action="/me/requests/correction"]')!;
  const data=new FormData(form as HTMLFormElement);
  expect(data.get('baseInputRevision')).toBe('3');expect(data.get('sourceFingerprint')).toBe('a'.repeat(64));expect(data.get('replacesRequestId')).toBe('current-correction');
  expect(view.queryByLabelText(/정정 ID/)).toBeNull();expect(view.getByLabelText('정정할 날짜')).toBeTruthy();
 });
 it('PAGE 모드는 같은 입력·CSRF를 가진 일반 React 폼이다',()=>{
  const view=render(<App initial={envelope({}, {...compose,mode:'PAGE'})}/>);
  expect(view.queryByRole('dialog')).toBeNull();expect(view.getByRole('heading',{name:'근태 신청'})).toBeTruthy();
  expect(view.getByRole('list',{name:'결재란'})).toBeTruthy();
  expect(new FormData(view.container.querySelector('form[action="/me/requests/leave"]')!).get('_csrf')).toBe('csrf');
 });
 it('422는 입력·선택 연도·명령과 열린 모달을 보존하고 오류에 초점을 둔다',()=>{
  const view=render(<App initial={envelope({}, {...compose,leaveForm:{...leave,reason:'보존할 사유'}},'휴일 자료 확인 필요')}/>);
  expect(view.getByRole('dialog')).toBeTruthy();expect((view.getByLabelText('신청 사유') as HTMLTextAreaElement).value).toBe('보존할 사유');
  const form=view.container.querySelector('form[action="/me/requests/leave"]')!;
  expect(new FormData(form as HTMLFormElement).get('commandId')).toBe('leave-command');expect(new FormData(form as HTMLFormElement).get('year')).toBe('2026');
  expect(document.activeElement?.textContent).toContain('휴일 자료 확인 필요');
 });
 it('생성 건 상세와 조회 연도 밖 대상연도 안내를 제공한다',()=>{
  const view=render(<App initial={envelope({createdId:'created-1',outsideYear:2027})}/>);
  expect(view.getByRole('link',{name:'생성한 신청 상세'}).getAttribute('href')).toBe('/requests/created-1');
  expect(view.getByRole('link',{name:'2027년 현황 보기'}).getAttribute('href')).toContain('year=2027');
 });
 it('503 정정 미리보기 실패는 입력과 같은 명령을 유지해 재확인할 수 있다',async()=>{
  const fetcher=vi.fn().mockRejectedValue(new Error('network'));vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION'})}/>);
  fireEvent.change(view.getByLabelText('신청 사유'),{target:{value:'보존할 입력'}});
  const form=view.container.querySelector('form[action="/me/requests/correction"]') as HTMLFormElement;
  const id=new FormData(form).get('commandId');
  fireEvent.click(view.getByRole('button',{name:'미리보기'}));
  await waitFor(()=>expect(view.getByRole('alert').textContent).toContain('같은 내용'));
  expect((view.getByLabelText('신청 사유') as HTMLTextAreaElement).value).toBe('보존할 입력');
  expect(new FormData(form).get('commandId')).toBe(id);
 });
 it('409 최신 사실 확인은 제안을 유지하며 근거와 명령을 명시적으로 갱신한다',()=>{
  const view=render(<App initial={envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION',conflict:true,currentCorrectionRequestId:'latest-correction',day:{...compose.day,inputRevision:8,sourceFingerprint:'b'.repeat(64)},correctionForm:{...correction,reason:'보존 제안',inAction:'CLEAR'}},'현재 사실 충돌')}/>);
  const form=()=>view.container.querySelector('form[action="/me/requests/correction"]') as HTMLFormElement;
  expect(new FormData(form()).get('baseInputRevision')).toBe('3');
  fireEvent.click(view.getByRole('button',{name:'최신 근거 확인 후 편집 유지'}));
  expect(new FormData(form()).get('baseInputRevision')).toBe('8');expect(new FormData(form()).get('sourceFingerprint')).toBe('b'.repeat(64));expect(new FormData(form()).get('replacesRequestId')).toBe('latest-correction');
  expect(new FormData(form()).get('commandId')).not.toBe('correction-command');expect(new FormData(form()).get('reason')).toBe('보존 제안');
 });
 it('귀속 관리에서 미분류는 연도를 보내지 않고 원장은 별도로 유지한다',()=>{
  const data={...principal,leaveAttributions:{bucket:{...bucket,employeeName:'합성 직원'},history:[],form:{expectedRevision:0,classificationStatus:'UNCLASSIFIED',entitlementYear:null,singleYearConfirmed:false,basis:'',reason:'',commandId:'attribution-command'}}};
  const view=render(<App initial={{page:'request/attributions',csrf,data}}/>);
  expect(view.getByRole('heading',{name:'기초 묶음 귀속연도'})).toBeTruthy();
  expect(view.getByRole('link',{name:'원장 보기'}).getAttribute('href')).toBe('/admin/leave-balances/buckets/bucket-1');
  const form=view.container.querySelector('form[action$="/attributions"]') as HTMLFormElement;
  expect(new FormData(form).get('entitlementYear')).toBeNull();
  fireEvent.change(view.getByLabelText('분류 상태'),{target:{value:'CONFIRMED'}});
  expect(view.getByLabelText('귀속연도')).toBeTruthy();expect(view.getByLabelText(/묶음 전체가 단일 귀속연도/)).toBeTruthy();
 });
 it('귀속 충돌은 최신 이력 확인 전 저장을 막고 기존 입력을 유지한다',()=>{
  const data={...principal,error:'귀속 정보 변경 충돌',leaveAttributions:{bucket:{...bucket,employeeName:'합성 직원'},history:[{id:'a',revision:3,classificationStatus:'CONFIRMED',entitlementYear:2027,basis:'최신 근거',reason:'분류',createdByName:'담당자',createdAt:'2026-10-28T01:00:00Z'}],form:{expectedRevision:2,classificationStatus:'CONFIRMED',entitlementYear:2026,singleYearConfirmed:true,basis:'기존 근거',reason:'수정 이유',commandId:'old-command'}}};
  const view=render(<App initial={{page:'request/attributions',csrf,data}}/>);
  expect(view.getByRole('button',{name:'귀속 이력 저장'}).hasAttribute('disabled')).toBe(true);
  expect(view.getAllByRole('columnheader').map(cell=>cell.textContent)).toEqual(['분류','귀속연도','근거','사유','등록자','등록 시각']);
  fireEvent.click(view.getByRole('button',{name:'최신 이력 확인 후 편집 유지'}));
  const form=view.container.querySelector('form[action$="/attributions"]') as HTMLFormElement;
  expect(new FormData(form).get('expectedRevision')).toBe('3');expect(new FormData(form).get('commandId')).not.toBe('old-command');
  expect(new FormData(form).get('basis')).toBe('기존 근거');expect(new FormData(form).get('entitlementYear')).toBe('2026');
 });
 it('반려·철회한 본인 대상만 연도 문맥과 predecessor를 가진 재신청 링크를 제공한다',()=>{
  const view=render(<App initial={envelope({requests:[{...request,status:'REJECTED'}],authoredRequests:[{...request,id:'proxy',status:'WITHDRAWN'}]})}/>);
  const links=view.getAllByRole('link',{name:'재신청'});expect(links).toHaveLength(1);
  expect(links[0].getAttribute('title')).toBe('재신청');
  expect(links[0].textContent).toBe('');
  expect(links[0].querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
  expect(links[0].getAttribute('href')).toContain('year=2026');expect(links[0].getAttribute('href')).toContain('predecessorRequestId=request-1');
  const row=links[0].closest('tr')!;
  const cells=within(row).getAllByRole('cell');
  expect(links[0].closest('td')).toBe(cells.at(-1));
  expect(within(cells.at(-2)!).getByRole('link',{name:'종일 연차 상세'})).toBeTruthy();
 });
 it('native dialog 미지원 환경에는 같은 일반 작성 폼을 표시한다',()=>{
  Object.defineProperty(HTMLDialogElement.prototype,'showModal',{configurable:true,value:undefined});
  const view=render(<App initial={envelope({},compose)}/>);
  expect(view.queryByRole('dialog')).toBeNull();expect(view.getByLabelText('신청 사유')).toBeTruthy();
 });
 it('정정 모달에서 현재 유효 출퇴근 근거를 서울 시각으로 확인한다',()=>{
  const view=render(<App initial={envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION',day:{...compose.day,effectiveEvents:[{id:'event-1',kind:'IN',occurredAt:'2026-10-28T00:00:00Z'}]}})}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  expect(within(view.getByRole('region',{name:'현재 정정 근거'})).getByText(/2026-10-28 09:00:00/)).toBeTruthy();
  expect(view.queryByText('현재 사실 개정 3')).toBeNull();
 });
 it('정정 모달의 시각 입력은 초 단위이고 원천·서울 표기 없이 빈 기록을 안내한다',()=>{
  const view=render(<App initial={envelope({}, {...compose,kind:'ATTENDANCE_CORRECTION',correctionForm:{...correction,inAction:'SET',requestedInAt:'2026-11-04T09:00:30.125'}})}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  const input=view.getByLabelText('출근 시각');
  expect(input.getAttribute('step')).toBe('1');
  expect(input.getAttribute('value')).toBe('2026-11-04T09:00:30');
  expect(new FormData(view.getByRole('form',{name:'신청서'}) as HTMLFormElement).getAll('requestedInAt')).toEqual(['2026-11-04T09:00:30.125']);
  const text=view.getByRole('dialog').textContent ?? '';
  for(const hidden of ['원천','(서울)']) expect(text).not.toContain(hidden);
  expect(within(view.getByRole('region',{name:'현재 정정 근거'})).getByText('출퇴근 기록이 없습니다.')).toBeTruthy();
 });
 it('정정 재신청의 미리보기와 제출에 복원된 시각과 편집한 시각을 함께 보낸다',async()=>{
  const kind='ATTENDANCE_CORRECTION';
  const correctionForm={...correction,predecessorRequestId:'previous-request',reason:'이전 신청 내용 확인',
   inAction:'SET',requestedInAt:'2026-10-28T09:00:30.125',outAction:'SET',requestedOutAt:'2026-10-28T18:00:30.250'};
  const fetcher=vi.fn()
   .mockImplementationOnce((_path, options)=>{
    const body=new URLSearchParams(options.body);
    return Promise.resolve(response(preview({kind,correctionForm:{...correctionForm,
     commandId:body.get('commandId'),requestedInAt:body.get('requestedInAt'),requestedOutAt:body.get('requestedOutAt')}})));
   })
   .mockResolvedValueOnce(new Response('unavailable',{status:503}));
  vi.stubGlobal('fetch',fetcher);
  const view=render(<App initial={envelope({}, {kind,correctionForm})}/>);
  const outInput=view.getByLabelText('퇴근 시각') as HTMLInputElement;
  fireEvent.change(outInput,{target:{value:'2026-10-28T18:00:45'}});
  const editedTime=outInput.value;
  expect(editedTime).toMatch(/^2026-10-28T18:00:45(?:\.000)?$/);
  const form=view.getByRole('form',{name:'신청서'}) as HTMLFormElement;
  expect(form.checkValidity()).toBe(true);
  fireEvent.click(view.getByRole('button',{name:'미리보기'}));
  const submitButton=await view.findByRole('button',{name:'신청 제출'});
  const review=within(view.getByRole('region',{name:'신청 미리보기'}));
  expect(review.getByText('2026-10-28 09:00:30')).toBeTruthy();
  fireEvent.click(submitButton);
  await view.findByRole('alert');
  expect(fetcher.mock.calls.map(([path])=>new URL(path,location.href).pathname)).toEqual(['/me/requests/preview','/me/requests/correction']);
  for(const [, options] of fetcher.mock.calls){
   const body=new URLSearchParams(options.body);
   expect(body.getAll('requestedInAt')).toEqual(['2026-10-28T09:00:30.125']);
   expect(body.getAll('requestedOutAt')).toEqual([editedTime]);
   expect(body.get('predecessorRequestId')).toBe('previous-request');
  }
 });
 it('새 휴가의 기간이 비어 있으면 서울 기준 오늘의 하루로 제안한다',()=>{
  const view=render(<App initial={envelope({}, {...compose,leaveForm:{...leave,from:null,to:null}})}/>);
  fireEvent.click(view.getByRole('button',{name:'내용 작성으로'}));
  const form=new FormData(view.getByRole('form',{name:'신청서'}) as HTMLFormElement);
  expect(form.get('from')).toBe(annual.today);
  expect(form.get('to')).toBe(annual.today);
  expect(view.getByLabelText('신청 사유').closest('.wl-input-sheet')).toBeTruthy();
 });
 it('빈 날짜의 422 응답은 연도와 빈 입력을 경고 없이 유지한다',()=>{
  const error=vi.spyOn(console,'error').mockImplementation(()=>{});
  const view=render(<App initial={envelope({}, {...compose,leaveForm:{...leave,from:null,to:null}},'시작일과 종료일을 확인하세요')}/>);
  const sheet=within(view.getByRole('group',{name:'신청 기간'}));
  expect(sheet.getByRole('button',{name:/^시작일/}).textContent).toContain('날짜 선택');
  expect(sheet.getByRole('button',{name:/^종료일/}).textContent).toContain('날짜 선택');
  const form=new FormData(view.getByRole('form',{name:'신청서'}) as HTMLFormElement);
  expect(form.get('from')).toBe('');expect(form.get('to')).toBe('');
  expect(error).not.toHaveBeenCalled();
 });
 it('최종 제출 중 닫기와 Escape를 막고 503 후 같은 입력·명령으로 재시도한다',async()=>{
  let resolve!: (value: Response)=>void;
  const pending=new Promise<Response>(done=>{resolve=done;});
  const fetcher=vi.fn().mockReturnValue(pending);vi.stubGlobal('fetch',fetcher);
  const confirm=vi.spyOn(window,'confirm').mockReturnValue(true);
  const view=render(<App initial={envelope({}, {...compose,leaveForm:{...leave,reason:'그대로 재시도'}})}/>);
  const getForm=()=>view.container.querySelector('form[action="/me/requests/leave"]') as HTMLFormElement;
  fireEvent.submit(getForm());
  fireEvent.submit(getForm());
  expect(fetcher).toHaveBeenCalledTimes(1);
  expect(view.getByRole('button',{name:'닫기'}).hasAttribute('disabled')).toBe(true);
  fireEvent(view.getByRole('dialog'),new Event('cancel',{cancelable:true}));
  expect(view.getByRole('dialog')).toBeTruthy();expect(confirm).not.toHaveBeenCalled();
  resolve(new Response('unavailable',{status:503}));
  await waitFor(()=>expect(view.getByRole('button',{name:'닫기'}).hasAttribute('disabled')).toBe(false));
  expect(new FormData(getForm()).get('commandId')).toBe('leave-command');expect(new FormData(getForm()).get('reason')).toBe('그대로 재시도');
  fireEvent.submit(getForm());await waitFor(()=>expect(fetcher).toHaveBeenCalledTimes(2));
  expect(new URLSearchParams(fetcher.mock.calls[1][1].body).get('commandId')).toBe('leave-command');
 });
 it('서버가 재신청을 허용하지 않은 담당자 대리 작성 건에는 재신청 링크를 숨긴다',()=>{
  const view=render(<App initial={envelope({requests:[{...request,kind:'ATTENDANCE_CORRECTION',status:'REJECTED'}],canResubmitRequestIds:[]})}/>);
  expect(view.queryByRole('link',{name:'재신청'})).toBeNull();
 });
 it('재신청의 날짜 근거를 다시 조회할 때도 같은 종류의 이전 신청 참조를 유지한다',()=>{
  const view=render(<App initial={envelope({}, {...compose,leaveForm:{...leave,predecessorRequestId:'previous-request'}})}/>);
  const getForm=()=>view.container.querySelector('form[action="/me/requests/new"]') as HTMLFormElement;
  expect(new FormData(getForm()).get('predecessorRequestId')).toBe('previous-request');
  fireEvent.click(view.getByRole('radio',{name:/출퇴근·휴게 정정/}));
  expect(new FormData(getForm()).get('predecessorRequestId')).toBeNull();
 });
});
