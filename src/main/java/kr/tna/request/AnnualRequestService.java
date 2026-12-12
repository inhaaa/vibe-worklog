package kr.tna.request;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.clock.ClockService;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.OrgException;
import kr.tna.request.AnnualRequestData.*;
import kr.tna.request.RequestData.*;
import org.springframework.stereotype.Service;

@Service
public final class AnnualRequestService {
    public record Draft(String mode,String kind,LocalDate date,UUID predecessorRequestId,LeaveForm leaveForm,
            CorrectionForm correctionForm,boolean preview,boolean conflict) {
        Draft withoutPreview(boolean conflicted){return new Draft(mode,kind,date,predecessorRequestId,leaveForm,correctionForm,false,conflicted);}
    }
    private final AnnualRequestMapper mapper;
    private final LeaveWorkflowMapper workflowMapper;
    private final LeaveWorkflowService flow;
    private final ClockService clocks;
    private final BusinessCommands commands;
    private final Clock clock;
    public AnnualRequestService(AnnualRequestMapper mapper,LeaveWorkflowMapper workflowMapper,LeaveWorkflowService flow,
            ClockService clocks,BusinessCommands commands,Clock clock){
        this.mapper=mapper;this.workflowMapper=workflowMapper;this.flow=flow;this.clocks=clocks;this.commands=commands;this.clock=clock;
    }
    public View view(TnaPrincipal actor,Filter filter,Draft draft,UUID createdId){
        return read(actor,()->{
            var at=clock.instant();LocalDate today=at.atZone(ZoneId.of("Asia/Seoul")).toLocalDate();
            int year=filter.year()==null?today.getYear():filter.year();
            if(year<1900||year>9998)throw OrgException.invalid("조회 연도는1900~9998 범위로 입력해 주세요.");
            if(filter.page()<0||filter.page()>100000||filter.authoredPage()<0||filter.authoredPage()>100000)throw OrgException.invalid("조회 페이지를 확인해 주세요.");
            String status=filter.status()==null?"":filter.status();
            if(!Set.of("","PENDING","APPROVED","REJECTED","WITHDRAWN").contains(status))throw OrgException.invalid("조회 상태를 확인해 주세요.");
            String formCode=filter.formCode();
            if(!formCode.isEmpty()&&!formCode.matches("[A-Z0-9]{2,8}"))throw OrgException.invalid("신청서 코드를 확인해 주세요.");
            String applicationKind=filter.applicationKind();
            if(!Set.of("","LEAVE_DAY","ATTENDANCE_CORRECTION","OVERTIME","OUTSIDE_WORK").contains(applicationKind))throw OrgException.invalid("신청 유형을 확인해 주세요.");
            if(filter.typeId()!=null&&mapper.type(actor.tenantId(),filter.typeId())==null)throw OrgException.notFound();
            LocalDate from=LocalDate.of(year,1,1),to=from.plusYears(1);
            var found=mapper.requests(actor.tenantId(),actor.employeeId(),from,to,filter.typeId(),status,formCode,applicationKind,filter.bySubmission(),filter.page()*50);
            var requestCounts=mapper.requestCounts(actor.tenantId(),actor.employeeId(),from,to,filter.typeId(),formCode,applicationKind,filter.bySubmission());
            var authored=mapper.authored(actor.tenantId(),actor.accountId(),actor.employeeId(),from,to,formCode,filter.bySubmission(),filter.authoredPage()*50);
            var summaries=mapper.summaries(actor.tenantId(),actor.employeeId(),from,to,today);
            var buckets=mapper.buckets(actor.tenantId(),actor.employeeId(),today);
            var confirmed=buckets.stream().filter(b->"CONFIRMED".equals(b.classificationStatus())&&Integer.valueOf(year).equals(b.entitlementYear())).toList();
            int unknown=(int)buckets.stream().filter(b->!"CONFIRMED".equals(b.classificationStatus())).count();
            var visible=buckets.stream().filter(b->!"CONFIRMED".equals(b.classificationStatus())||Integer.valueOf(year).equals(b.entitlementYear())).toList();
            var entitlementYears = new TreeSet<Integer>(Comparator.reverseOrder());
            entitlementYears.add(today.getYear());
            if (today.getYear() > 1900) entitlementYears.add(today.getYear() - 1);
            entitlementYears.add(year);
            buckets.stream().filter(b -> "CONFIRMED".equals(b.classificationStatus()))
                    .map(BucketYear::entitlementYear).forEach(entitlementYears::add);
            Integer outside=null;
            if(createdId!=null){var created=workflowMapper.findRequest(actor.tenantId(),createdId);if(created==null||!created.targetEmployeeId().equals(actor.employeeId()))throw OrgException.notFound();
                if(created.fromDate().getYear()!=year)outside=created.fromDate().getYear();else if(created.toDate().getYear()!=year)outside=created.toDate().getYear();}
            var annual=new Annual(year,today,at,filter.typeId(),status,filter.page(),found.size()>50,filter.authoredPage(),authored.size()>50,
                    summaries.isEmpty()&&confirmed.isEmpty()?"NO_REGISTERED_DATA":"REGISTERED_DATA_ONLY",
                    summaries.stream().mapToDouble(TypeSummary::usedDays).sum(),summaries.stream().mapToDouble(TypeSummary::plannedDays).sum(),summaries.stream().mapToDouble(TypeSummary::pendingDays).sum(),
                    buckets.stream().mapToDouble(BucketYear::availableDays).sum(),
                    confirmed.stream().map(BucketYear::openingAdjustmentDays).reduce(java.math.BigDecimal::add).orElse(null),
                    confirmed.isEmpty()?null:confirmed.stream().mapToDouble(BucketYear::balanceDays).sum(),unknown,unknown>0,
                    mapper.types(actor.tenantId()),summaries,page(found),page(authored),visible,createdId,outside,
                    resubmittableRequests(actor, page(found)),
                    formCode,draft==null&&applicationKind.isEmpty()?mapper.forms(actor.tenantId(),actor.employeeId(),actor.accountId(),from,to,filter.bySubmission()):List.of(),
                    filter.bySubmission(),draft==null&&applicationKind.isEmpty()?mapper.submittedYears(actor.tenantId(),actor.employeeId(),actor.accountId()):List.of(),
                    List.copyOf(entitlementYears),requestCounts);
            Compose compose=draft==null?null:compose(actor,year,today,draft);
            var legacyForm=compose==null?new LeaveForm(null,today.plusDays(1),today.plusDays(1),null,"",UUID.randomUUID()):compose.leaveForm();
            return new View(annual,compose,flow.buckets(actor,actor.employeeId()),legacyForm);
        });
    }
    private List<UUID> resubmittableRequests(TnaPrincipal actor, List<RequestView> rows) {
        var candidates = rows.stream()
                .filter(r -> r.targetEmployeeId().equals(actor.employeeId()) && r.authorAccountId().equals(actor.accountId()))
                .filter(r -> Set.of("REJECTED", "WITHDRAWN").contains(r.status()))
                .filter(r -> Set.of("LEAVE_DAY", "ATTENDANCE_CORRECTION").contains(r.kind())).toList();
        // 제출 연도 기준 목록에는 다른 연도의 근무일도 포함된다.
        var dates = candidates.stream().filter(r -> "ATTENDANCE_CORRECTION".equals(r.kind()))
                .map(RequestView::fromDate).sorted().toList();
        var closed = dates.isEmpty() ? Set.<LocalDate>of()
                : Set.copyOf(workflowMapper.closedMonths(actor.tenantId(), dates.getFirst(), dates.getLast()));
        return candidates.stream()
                .filter(r -> !"ATTENDANCE_CORRECTION".equals(r.kind()) || !closed.contains(r.fromDate().withDayOfMonth(1)))
                .map(RequestView::id).toList();
    }
    public void validateNewContext(Draft draft){
        kind(draft.kind());mode(draft.mode());
        if(draft.date()!=null&&(draft.date().getYear()<1900||draft.date().getYear()>9998))throw OrgException.invalid("작성 대상일을 확인해 주세요.");
        if("ATTENDANCE_CORRECTION".equals(draft.kind())&&draft.date()!=null&&draft.date().isAfter(LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")))))throw OrgException.invalid("오늘 이후의 근무일은 정정할 수 없습니다.");
    }
    public void requireResubmission(TnaPrincipal actor,UUID id,String kind){
        if(id==null)return;
        var previous=flow.get(actor,id).request();
        if(!previous.targetEmployeeId().equals(actor.employeeId())||!previous.authorAccountId().equals(actor.accountId())
                ||!previous.kind().equals(kind)||!Set.of("REJECTED","WITHDRAWN").contains(previous.status()))
            throw OrgException.invalid("본인이 작성한 반려·철회 신청만 다시 신청할 수 있습니다.");
    }
    private Compose compose(TnaPrincipal actor,int year,LocalDate today,Draft draft){
        String kind=kind(draft.kind()),mode=mode(draft.mode());
        var previous=draft.predecessorRequestId()==null?null:flow.get(actor,draft.predecessorRequestId());
        if(previous!=null)requireResubmission(actor,previous.request().id(),kind);
        LocalDate selected=draft.date()!=null?draft.date():previous!=null?previous.request().fromDate():"ATTENDANCE_CORRECTION".equals(kind)?(year<today.getYear()?LocalDate.of(year,12,31):today):today.plusDays(1);
        var leave=draft.leaveForm()!=null?draft.leaveForm():previous!=null?new LeaveForm(previous.request().leaveBucketId(),previous.request().fromDate(),previous.request().toDate(),previous.request().id(),previous.request().reason(),UUID.randomUUID(),previous.request().leavePart(),
                previous.attendancePolicy()==null?null:previous.attendancePolicy().typeId(),null):new LeaveForm(null,selected,selected,null,"",UUID.randomUUID());
        LocalDate factDate=draft.correctionForm()!=null&&draft.correctionForm().workDate()!=null?draft.correctionForm().workDate():selected;
        var day="ATTENDANCE_CORRECTION".equals(kind)?clocks.snapshot(actor.tenantId(),actor.employeeId(),factDate):null;
        var effective=day==null?null:workflowMapper.currentCorrection(actor.tenantId(),actor.employeeId(),day.workDate());
        UUID current=effective==null?null:effective.requestId();
        var correction=draft.correctionForm();
        if(correction==null){
            var old=previous==null?null:previous.correction();
            correction=new CorrectionForm(null,day==null?selected:day.workDate(),day==null?0:day.inputRevision(),day==null?"":day.sourceFingerprint(),
                    old==null?"KEEP":old.inAction(),old==null||old.requestedInAt()==null?"":old.requestedInAt().atZone(ZoneId.of("Asia/Seoul")).toLocalDateTime().toString(),
                    old==null?"KEEP":old.outAction(),old==null||old.requestedOutAt()==null?"":old.requestedOutAt().atZone(ZoneId.of("Asia/Seoul")).toLocalDateTime().toString(),
                    old!=null&&old.presenceAsWork(),old!=null&&old.breaksConfirmed(),old==null?"":breakInput(old.actualBreaks()),current,previous==null?null:previous.request().id(),false,previous==null?"":previous.request().reason(),UUID.randomUUID());
        }
        var approval=flow.formPreview(actor,actor.employeeId(),kind);
        var preview=draft.preview()?(kind.equals("LEAVE_DAY")?flow.previewLeave(actor,leave):flow.previewCorrection(actor,correction)):null;
        LocalDate typeDate=leave.from()==null?selected:leave.from();
        var options="LEAVE_DAY".equals(kind)&&typeDate.getYear()>=1900&&typeDate.getYear()<=9998?flow.leaveTypes(actor,typeDate):List.<LeaveTypeOption>of();
        boolean monthClosed = day != null && !workflowMapper.closedMonths(actor.tenantId(), factDate, factDate).isEmpty();
        return new Compose(mode,kind,leave,correction,day,current,preview,approval,draft.conflict(),options,monthClosed);
    }
    private static String breakInput(String raw){
        if(raw==null||raw.isBlank())return "";
        var result=new java.util.ArrayList<String>();
        for(var pause:tools.jackson.databind.json.JsonMapper.builder().build().readTree(raw)){
            var from=java.time.Instant.parse(pause.get("startAt").asString()).atZone(ZoneId.of("Asia/Seoul")).toLocalDateTime();
            var to=java.time.Instant.parse(pause.get("endAt").asString()).atZone(ZoneId.of("Asia/Seoul")).toLocalDateTime();result.add(from+"/"+to);
        }return String.join(",",result);
    }
    private <T>T read(TnaPrincipal actor,Supplier<T> work){return commands.read(actor,()->{mapper.lock(actor.tenantId());return commands.read(actor,work);});}
    private static String kind(String value){String kind=value==null||value.isBlank()?"LEAVE_DAY":value;if(!Set.of("LEAVE_DAY","ATTENDANCE_CORRECTION").contains(kind))throw OrgException.invalid("지원하는 연차 또는 정정 유형을 선택해 주세요.");return kind;}
    private static String mode(String value){String mode=value==null||value.isBlank()?"MODAL":value;if(!Set.of("MODAL","PAGE").contains(mode))throw OrgException.invalid("작성 화면 형식을 확인해 주세요.");return mode;}
    private static <T>List<T> page(List<T> values){return List.copyOf(values.subList(0,Math.min(50,values.size())));}
}
