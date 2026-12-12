package kr.tna.worktime;

import java.util.Map;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.OrgException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/admin/attendance/monthly", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
public final class MonthlyAttendanceCalculationController {
    private final MonthlyAttendanceCalculationService calculation;

    public MonthlyAttendanceCalculationController(MonthlyAttendanceCalculationService calculation) {
        this.calculation = calculation;
    }

    @PostMapping("/preview")
    MonthlyAttendanceCalculationService.Preview preview(@AuthenticationPrincipal TnaPrincipal actor,
            @RequestBody MonthlyAttendanceCalculationService.Selection form) {
        return calculation.preview(actor, form);
    }

    @PostMapping
    MonthlyAttendanceCalculationService.Receipt execute(@AuthenticationPrincipal TnaPrincipal actor,
            @RequestBody MonthlyAttendanceCalculationService.Command form) {
        return calculation.execute(actor, form);
    }

    @ExceptionHandler(OrgException.class)
    ResponseEntity<?> error(OrgException error) {
        return ResponseEntity.status(error.status()).body(Map.of("message", error.getMessage()));
    }
}
