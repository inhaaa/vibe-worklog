package kr.tna.clock;

import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.web.SeoulTimeDisplay;
import kr.tna.clock.AttendanceSettingsData.*;
import kr.tna.clock.ClockData.*;
import kr.tna.org.*;
import kr.tna.worktime.WorktimeData.DayView;
import kr.tna.worktime.WorktimeService;
import kr.tna.worktime.SelectiveSettlementReturn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.support.RequestContextUtils;
import org.springframework.web.servlet.view.RedirectView;

@Controller
public class AttendanceController {
    private static final Logger LOG = LoggerFactory.getLogger(AttendanceController.class);
    private static final SeoulTimeDisplay TIME_DISPLAY = new SeoulTimeDisplay();
    private final AttendanceSettingsService settings;private final ClockService clocks;private final OrgCommands commands;private final WorktimeService worktime;
    private final SelectiveSettlementReturn settlements;
    public AttendanceController(AttendanceSettingsService settings, ClockService clocks, OrgCommands commands,
            WorktimeService worktime, SelectiveSettlementReturn settlements) {
        this.settings = settings;
        this.clocks = clocks;
        this.commands = commands;
        this.worktime = worktime;
        this.settlements = settlements;
    }
    @GetMapping("/admin/networks") ModelAndView networks(@AuthenticationPrincipal TnaPrincipal actor){return networkPage(actor,null);}
    @PostMapping("/admin/networks/changes") ModelAndView addNetwork(@AuthenticationPrincipal TnaPrincipal actor,@ModelAttribute("form") NetworkForm form,BindingResult b){check(b);return submit(()->settings.addNetwork(actor,form),"/admin/networks",()->networkPage(actor,form));}
    @PostMapping("/admin/networks/{id}/close") ModelAndView closeNetwork(@AuthenticationPrincipal TnaPrincipal actor,@PathVariable UUID id,@RequestParam Long expectedVersion,@RequestParam String reason,@RequestParam UUID commandId){return submit(()->settings.closeNetwork(actor,id,expectedVersion,reason,commandId),"/admin/networks",()->networkPage(actor,null));}
    @GetMapping("/me/attendance")
    ModelAndView attendance(@AuthenticationPrincipal TnaPrincipal actor,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required=false) String view,
            @RequestParam(required=false) @DateTimeFormat(pattern="uuuu-MM-dd") LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(pattern="uuuu-MM-dd") LocalDate to,
            @RequestParam(required=false) String missingOnly, @RequestParam(required=false) String settlementReturn) {
        if (view == null && from == null && to == null && missingOnly == null)
            return SelectiveSettlementReturn.attach(history(actor, date), settlements.employee(actor, settlementReturn, date));
        if (!"period".equals(view) || date != null || (from == null) != (to == null)
                || (missingOnly != null && !"true".equals(missingOnly))) {
            throw new OrgException(400, "조회 방식과 시작일·종료일을 확인해 주세요.");
        }
        var today = commands.today();
        boolean missing = "true".equals(missingOnly);
        var page = new ModelAndView("clock/period");
        AttendanceHistory.Range range;
        try {
            range = AttendanceHistory.Range.of(today, from, to);
        } catch (OrgException invalid) {
            page.setStatus(HttpStatusCode.valueOf(422));
            return page.addObject("attendancePeriod", new AttendanceHistory.Period(today, from, to, missing, List.of()))
                    .addObject("error", invalid.getMessage());
        }
        return page.addObject("attendancePeriod", period(actor, range, missing));
    }
    private AttendanceHistory.Period period(TnaPrincipal actor, AttendanceHistory.Range range, boolean missing) {
        var rows = worktime.attendanceHistory(actor, range);
        if (missing) rows = rows.stream().filter(row -> row.recordStatus() == AttendanceHistory.RecordStatus.MISSING).toList();
        return new AttendanceHistory.Period(range.today(), range.from(), range.to(), missing, rows);
    }
    ModelAndView history(TnaPrincipal actor, LocalDate date) {
        LocalDate today = commands.today();
        if (date != null) return dayPage(actor, date, today);
        return dayPage(actor, today, today)
                .addObject("attendancePeriod", period(actor, AttendanceHistory.Range.of(today, null, null), false));
    }
    /** 허용망 밖 거절(403)은 화면을 지우지 않도록 같은 화면으로 돌려보내고 서버 문구를 한 번만 넘긴다. */
    @PostMapping("/me/attendance/events") ModelAndView event(@AuthenticationPrincipal TnaPrincipal actor,@RequestParam String eventKind,@RequestParam UUID commandId,@RequestParam(required=false) String returnTo,HttpServletRequest request){
        boolean home="home".equals(returnTo);
        UUID event;
        try{event=clocks.record(actor,eventKind,commandId,request.getRemoteAddr());}
        catch(OrgException e){
            if(!home&&e.status()!=403)throw e;
            if(e.status()==403)RequestContextUtils.getOutputFlashMap(request).put(home?"clockErrorMessage":"error",e.getMessage());
            return redirect(home?"/me/home?clockError="+e.status():"/me/attendance");
        }
        afterRecord(actor,eventKind,commandId,event);return redirect(home?"/me/home":"/me/attendance");
    }
    /** 퇴근 기록과 자동 확인은 이미 저장됐다. 계산 실패는 그날을 재집계 대상으로 남긴다. */
    private void afterRecord(TnaPrincipal actor,String eventKind,UUID commandId,UUID eventId){
        if(!"OUT".equals(eventKind))return;
        try{worktime.calculateConfirmedDay(actor,clocks.eventWorkDate(actor,eventId),commandId);}
        catch(RuntimeException failed){LOG.warn("event=worktime_auto_calculate outcome=failed status={} cause={}",failed instanceof OrgException e?e.status():500,failed.getClass().getSimpleName());}
    }
    @PostMapping("/me/work-confirmations")
    ModelAndView confirm(@AuthenticationPrincipal TnaPrincipal actor, @ModelAttribute("confirmationForm") ConfirmationForm form,
            BindingResult binding, @RequestParam(required=false) String settlementReturn) {
        check(binding);
        String origin = settlements.employee(actor, settlementReturn, form.workDate());
        return submit(() -> { UUID id = clocks.confirm(actor,form); calculate(actor,form); return id; },
                origin != null ? origin : "/me/attendance?date=" + form.workDate(),
                () -> SelectiveSettlementReturn.attach(history(actor,form.workDate()), origin));
    }
    private ModelAndView networkPage(TnaPrincipal actor,NetworkForm form){return new ModelAndView("clock/networks").addObject("pageCommand",UUID.randomUUID()).addObject("networks",settings.networks(actor)).addObject("form",form!=null?form:new NetworkForm("","",false,"",UUID.randomUUID()));}
    private ModelAndView dayPage(TnaPrincipal actor,LocalDate date,LocalDate today){
        var d=clocks.day(actor,date);boolean isToday=today.equals(d.workDate());
        boolean canConfirm=clocks.canConfirm(d);
        var page=new ModelAndView("clock/history").addObject("day",d).addObject("eventTimes",times(d))
                .addObject("today",today).addObject("isToday",isToday);
        page.addObject("actualWorkMillis",d.confirmation()==null?null:worktime.days(actor,actor.employeeId(),d.workDate(),d.workDate()).stream()
                .filter(DayView::current).findFirst().map(view->view.result().actualWorkMillis()).orElse(null));
        var effective=d.effectiveEvents()!=null?d.effectiveEvents():d.events();
        boolean past=d.workDate().isBefore(today)||isToday&&effective.stream().anyMatch(e->"OUT".equals(e.kind()));
        page.addObject("correctionSuggested",d.confirmation()==null&&!canConfirm&&past&&worktime.correctionSuggested(actor,d.workDate()));
        if(isToday)for(String kind:List.of("IN","OUT"))if(d.events().stream().noneMatch(e->kind.equals(e.kind())))
            page.addObject(kind.equals("IN")?"inCommand":"outCommand",UUID.randomUUID());
        page.addObject("outsideEvents",worktime.outsideEvents(actor,actor.employeeId(),d.workDate()));
        if(isToday){var outside=clocks.outsideWorkToday(actor);if(outside!=null)page.addObject("outsideWork",outside);}
        return page;
    }
    /** 확인은 이미 저장됐다. 계산 실패는 그날을 확인 전으로 남기고 담당자 재집계로 복구한다. */
    private void calculate(TnaPrincipal actor,ConfirmationForm form){
        try{worktime.calculateConfirmedDay(actor,form.workDate(),form.commandId());}
        catch(RuntimeException failed){LOG.warn("event=worktime_auto_calculate outcome=failed status={} cause={}",failed instanceof OrgException e?e.status():500,failed.getClass().getSimpleName());}
    }
    public static Map<UUID,String> times(DaySnapshot d){Map<UUID,String> values=new HashMap<>();for(var e:d.events())values.put(e.id(),TIME_DISPLAY.instant(e.occurredAt()));for(var e:d.effectiveEvents())values.put(e.id(),TIME_DISPLAY.instant(e.occurredAt()));return values;}
    private ModelAndView submit(Supplier<UUID> fn,String target,Supplier<ModelAndView> page){try{fn.get();return redirect(target);}catch(OrgException e){if(e.status()!=409&&e.status()!=422)throw e;var v=page.get().addObject("error",e.getMessage());v.setStatus(HttpStatusCode.valueOf(e.status()));return v;}}
    private ModelAndView redirect(String path){var r=new RedirectView(path,true);r.setStatusCode(HttpStatus.SEE_OTHER);return new ModelAndView(r);}
    private void check(BindingResult b){if(b.hasErrors())throw new OrgException(400,"날짜·식별자·버전 형식을 확인해 주세요.");}
}
