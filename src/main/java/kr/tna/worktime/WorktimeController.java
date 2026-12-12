package kr.tna.worktime;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgCommands;
import kr.tna.org.OrgException;
import kr.tna.worktime.WorktimeData.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.util.UriComponentsBuilder;

@Controller
public class WorktimeController {
    private final WorktimeService worktime;private final OrgCommands commands;
    private final SelectiveSettlementReturn settlements;
    private final LocalDemoLogin demo;
    public WorktimeController(WorktimeService worktime, OrgCommands commands, SelectiveSettlementReturn settlements, LocalDemoLogin demo) {
        this.worktime = worktime;
        this.commands = commands;
        this.settlements = settlements;
        this.demo = demo;
    }
    @GetMapping("/admin/attendance")
    ModelAndView overview(@AuthenticationPrincipal TnaPrincipal a, @RequestParam(required=false) UUID employeeId,
            @RequestParam(required=false) @DateTimeFormat(pattern="uuuu-MM") YearMonth month,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate workDate,
            @RequestParam(required=false) String returnTo, @RequestParam(required=false) String settlementReturn,
            @RequestParam(required=false) String view) {
        YearMonth latestMonth = YearMonth.from(commands.today());
        if (employeeId == null && workDate == null && returnTo == null && settlementReturn == null && !"detail".equals(view)) {
            YearMonth shownMonth = month == null ? latestMonth.minusMonths(1) : month;
            if (shownMonth.getYear() < 1 || shownMonth.getYear() > 9999) throw OrgException.invalid("조회 월을 확인해 주세요.");
            return new ModelAndView("worktime/monthly-aggregation").addObject("monthlyAttendance",
                    Map.of("month", shownMonth, "latestMonth", latestMonth, "canExecute", !demo.publicDemo()));
        }
        YearMonth shownMonth = month == null ? latestMonth : month;
        UUID target = employeeId == null ? a.employeeId() : employeeId;
        return reviewContext(monthPage(a, target, shownMonth, true), workDate, shownMonth, returnTo,
                settlements.admin(a, settlementReturn, target, workDate));
    }
    @GetMapping("/me/worktime") ModelAndView mine(@AuthenticationPrincipal TnaPrincipal a,@RequestParam(required=false) @DateTimeFormat(pattern="uuuu-MM") YearMonth month){return monthPage(a,a.employeeId(),month==null?YearMonth.from(commands.today()):month,false);}
    @GetMapping("/worktime/results/{id}") ModelAndView result(@AuthenticationPrincipal TnaPrincipal actor,@PathVariable UUID id,
            @RequestParam(required=false) String settlementReturn){
        var detail=worktime.detail(actor,id);var r=detail.day().result();var times=new LinkedHashMap<String,String>();
        times.put("소정근로",duration(r.scheduledMillis()));times.put("체류",duration(r.presenceMillis()));times.put("확인 실근로",duration(r.actualWorkMillis()));
        times.put("확인 휴게",duration(r.confirmedBreakMillis()));times.put("일정 밖",duration(r.outsideScheduleMillis()));times.put("일8시간 초과 참고",duration(r.over8hMillis()));
        times.put("야간",duration(r.nightWorkMillis()));times.put("휴일",duration(r.holidayWorkMillis()));times.put("법정 최종 연장",duration(r.legalOvertimeMillis()));
        boolean admin = actor.roles().contains("ATTENDANCE_ADMIN");
        var page = new ModelAndView("worktime/result").addObject("detail",detail).addObject("times",times)
                .addObject("month",YearMonth.from(detail.day().workDate())).addObject("admin",admin)
                .addObject("outsideEvents",worktime.outsideEvents(actor,detail.day().employeeId(),detail.day().workDate()));
        return SelectiveSettlementReturn.attach(page, admin
                ? settlements.admin(actor, settlementReturn, detail.day().employeeId(), detail.day().workDate()) : null);
    }
    @PostMapping("/admin/calculations")
    ModelAndView calculate(@AuthenticationPrincipal TnaPrincipal a, @RequestParam UUID employeeId,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam UUID commandId, @RequestParam String reason, @RequestParam(required=false) String returnTo,
            @RequestParam(required=false) String settlementReturn) {
        var month = YearMonth.from(from);
        String checkout = from.equals(to) ? MonthCloseReviewReturn.day(returnTo, from) : null;
        String settlement = from.equals(to) ? settlements.admin(a, settlementReturn, employeeId, from) : null;
        String monthUrl = "/admin/attendance?employeeId=" + employeeId + "&month=" + month;
        String destination = checkout == null ? monthUrl : UriComponentsBuilder.fromUriString(monthUrl)
                .queryParam("workDate", from).queryParam("returnTo", "{returnTo}")
                .encode().buildAndExpand(checkout).toUriString();
        return submit(() -> worktime.recalculate(a, employeeId, from, to, commandId, reason),
                () -> reviewContext(monthPage(a, employeeId, month, true), from, month, checkout, settlement),
                settlement != null ? settlement : destination, false);
    }
    @GetMapping("/admin/work-policies") ModelAndView policies(@AuthenticationPrincipal TnaPrincipal a,@RequestParam(required=false) UUID employeeId){return policyPage(a,employeeId==null?a.employeeId():employeeId,null,null);}
    @PostMapping("/admin/work-policies") ModelAndView policy(@AuthenticationPrincipal TnaPrincipal a,@ModelAttribute("policyForm") PolicyForm f,BindingResult b){check(b);return submit(()->worktime.reviewPolicy(a,f),()->policyPage(a,a.employeeId(),f,null),"/admin/work-policies",false);}
    @PostMapping("/admin/work-assessments") ModelAndView assessment(@AuthenticationPrincipal TnaPrincipal a,@ModelAttribute("assessmentForm") AssessmentForm f,BindingResult b){check(b);return submit(()->worktime.assess(a,f),()->policyPage(a,f.employeeId(),null,f),"/admin/work-policies?employeeId="+f.employeeId(),false);}
    @PostMapping("/admin/reports/exports") ModelAndView export(@AuthenticationPrincipal TnaPrincipal a,@RequestParam UUID employeeId,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,@RequestParam UUID commandId,@RequestParam String reason){return submit(()->worktime.prepareExport(a,employeeId,from,to,commandId,reason),()->monthPage(a,employeeId,YearMonth.from(from),true),"/admin/reports/exports/",true);}
    @GetMapping("/admin/reports/exports/{id}/download") ResponseEntity<byte[]> download(@AuthenticationPrincipal TnaPrincipal a,@PathVariable UUID id){return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=attendance-review.xlsx").cacheControl(CacheControl.noStore()).body(worktime.download(a,id));}
    @GetMapping("/admin/audit") ModelAndView audit(@AuthenticationPrincipal TnaPrincipal a,@RequestParam(required=false) UUID before,@RequestParam(required=false) UUID after){
        var page=worktime.audits(a,before,after);return new ModelAndView("worktime/audit").addObject("page",page).addObject("audits",page.rows());
    }
    @GetMapping("/admin/audit/{id}") ModelAndView auditDetail(@AuthenticationPrincipal TnaPrincipal a,@PathVariable UUID id){
        return new ModelAndView("worktime/audit-detail").addObject("audit",worktime.auditDetail(a,id));
    }
    private ModelAndView monthPage(TnaPrincipal a,UUID employeeId,YearMonth month,boolean admin){var view=worktime.month(a,employeeId,month);return new ModelAndView("worktime/month").addObject("overview",view).addObject("employeeId",employeeId).addObject("admin",admin).addObject("employees",admin?worktime.employees(a):List.of()).addObject("from",month.atDay(1)).addObject("to",month.atEndOfMonth()).addObject("calculateCommand",UUID.randomUUID()).addObject("exportCommand",UUID.randomUUID());}
    private static ModelAndView reviewContext(ModelAndView page, LocalDate date, YearMonth month, String returnTo, String settlement) {
        if (date == null || !YearMonth.from(date).equals(month)) return page;
        if (settlement != null) {
            return SelectiveSettlementReturn.attach(page.addObject("settlementWorkDate", date), settlement);
        }
        String checkout = MonthCloseReviewReturn.day(returnTo, date);
        if (checkout != null) {
            page.addObject("checkoutWorkDate", date).addObject("checkoutReturnTo", checkout);
        }
        return page;
    }
    private ModelAndView policyPage(TnaPrincipal a,UUID employeeId,PolicyForm p,AssessmentForm f){var today=commands.today();return new ModelAndView("worktime/policies").addObject("employees",worktime.employees(a)).addObject("policies",worktime.policies(a)).addObject("assessments",worktime.assessments(a,employeeId)).addObject("employeeId",employeeId).addObject("policyForm",p!=null?p:new PolicyForm(today,today.plusYears(1),false,"","",UUID.randomUUID())).addObject("assessmentForm",f!=null?f:new AssessmentForm(employeeId,today,today.plusYears(1),false,"","",UUID.randomUUID()));}
    private ModelAndView submit(Supplier<UUID> action,Supplier<ModelAndView> page,String target,boolean appendId){try{UUID id=action.get();var r=new RedirectView(appendId?target+id+"/download":target,true);r.setStatusCode(HttpStatus.SEE_OTHER);return new ModelAndView(r);}catch(OrgException e){if(e.status()!=409&&e.status()!=422)throw e;var view=page.get().addObject("error",e.getMessage());view.setStatus(HttpStatusCode.valueOf(e.status()));return view;}}
    private void check(BindingResult b){if(b.hasErrors())throw new OrgException(400,"기간·사원·검토 입력 형식을 확인해 주세요.");}
    public static String duration(Long ms){if(ms==null)return "-";long seconds=ms/1000;return String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60);}
}
