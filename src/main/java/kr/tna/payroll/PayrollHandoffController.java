package kr.tna.payroll;

import static kr.tna.payroll.PayrollHandoffData.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.ModelAndView;

@Controller
final class PayrollHandoffController {
    private static final String ADMIN = "/admin/payroll/handoffs";
    private static final String INBOX = "/payroll/handoffs";
    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final PayrollHandoffService handoffs;

    PayrollHandoffController(PayrollHandoffService handoffs) { this.handoffs = handoffs; }

    @GetMapping(ADMIN)
    ModelAndView preview(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required = false) String month) {
        return new ModelAndView("payroll/admin-handoffs", "payrollPreview", handoffs.preview(actor, month));
    }

    @PostMapping(path = ADMIN, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    ResponseEntity<Published> publish(@AuthenticationPrincipal TnaPrincipal actor, @RequestBody PublishForm form) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(handoffs.publish(actor, form));
    }

    @GetMapping(INBOX)
    ModelAndView inbox(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required = false) String month,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page) {
        return new ModelAndView("payroll/handoffs", "payrollList", handoffs.inbox(actor, month, status, page));
    }

    @GetMapping(INBOX + "/{id}")
    ModelAndView detail(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id) {
        return new ModelAndView("payroll/handoff-detail", "payrollDetail", handoffs.detail(actor, id));
    }

    @GetMapping(INBOX + "/{id}/export")
    ResponseEntity<byte[]> download(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id) {
        var file = handoffs.workbook(actor, id);
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name()).build().toString())
                .body(file.bytes());
    }

    @PostMapping(path = INBOX + "/{id}/ack", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    ResponseEntity<Receipt> acknowledge(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable UUID id,
            @RequestBody AckForm form) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(handoffs.acknowledge(actor, id, form));
    }

    @ExceptionHandler(OrgException.class)
    Object error(OrgException error, HttpServletRequest request) {
        var status = HttpStatusCode.valueOf(error.status());
        if ("GET".equals(request.getMethod()) && !request.getRequestURI().endsWith("/export")) {
            return new ModelAndView("org/problem", Map.of("status", error.status(), "message", error.getMessage()), status);
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
                .body(Map.of("message", error.getMessage()));
    }
}
