package kr.tna.org;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;

@Controller
final class AppointmentController {
    private static final String TYPES_PATH = "/admin/employees/appointment-types";
    private static final String EXISTING_PATH = "/admin/employees/appointments/new";

    private final AppointmentTypes types;
    private final EmployeeAppointmentService appointments;

    AppointmentController(AppointmentTypes types, EmployeeAppointmentService appointments) {
        this.types = types;
        this.appointments = appointments;
    }

    @GetMapping(TYPES_PATH)
    ModelAndView types(@AuthenticationPrincipal TnaPrincipal actor) {
        return new ModelAndView("org/appointment-types").addObject("appointmentTypes", types.view(actor));
    }

    @PostMapping(path = TYPES_PATH, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    ResponseEntity<?> updateBatch(@AuthenticationPrincipal TnaPrincipal actor, @RequestBody AppointmentTypes.BatchUpdate input) {
        return response(() -> types.updateBatch(actor, input));
    }

    @PostMapping(path = TYPES_PATH + "/{type}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    ResponseEntity<?> update(@AuthenticationPrincipal TnaPrincipal actor, @PathVariable String type,
                             @RequestBody AppointmentTypes.Update input) {
        return response(() -> types.update(actor, type, input));
    }

    @GetMapping(EXISTING_PATH)
    ModelAndView view(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(required = false) String type,
                      @RequestParam(required = false) UUID employeeId, @RequestParam(defaultValue = "") String q) {
        return new ModelAndView("org/employee-appointment")
                .addObject("employeeAppointment", appointments.view(actor, type, employeeId, q));
    }

    @PostMapping(path = EXISTING_PATH, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    ResponseEntity<?> confirm(@AuthenticationPrincipal TnaPrincipal actor, @RequestBody EmployeeAppointmentService.Input input) {
        return response(() -> Map.of("id", appointments.confirm(actor, input)));
    }

    @PostMapping(path = EXISTING_PATH + "/cancel", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    ResponseEntity<?> cancel(@AuthenticationPrincipal TnaPrincipal actor, @RequestBody EmployeeAppointmentService.Cancel input) {
        return response(() -> Map.of("id", appointments.cancel(actor, input)));
    }

    private ResponseEntity<?> response(Supplier<?> action) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(action.get());
        } catch (OrgException error) {
            return ResponseEntity.status(error.status()).cacheControl(CacheControl.noStore())
                    .body(Map.of("message", error.getMessage()));
        }
    }
}
