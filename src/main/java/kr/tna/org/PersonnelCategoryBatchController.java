package kr.tna.org;

import java.util.List;
import java.util.Map;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class PersonnelCategoryBatchController {
    private final AdminPersonnelTabService tabs;

    PersonnelCategoryBatchController(AdminPersonnelTabService tabs) {
        this.tabs = tabs;
    }

    @PostMapping(path = OrgAdminController.EMPLOYEE_BULK_EDIT_PATH + "/personnel",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> save(@AuthenticationPrincipal TnaPrincipal actor,
            @RequestBody PersonnelCategoryBatch batch) {
        try {
            tabs.saveCategoryBatch(actor, batch);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of());
        } catch (OrgException failure) {
            List<RowIssue> errors = failure instanceof PersonnelCategoryBatch.RowFailure row
                    ? List.of(new RowIssue(row.clientRowId(), row.getMessage())) : List.of();
            return ResponseEntity.status(failure.status()).cacheControl(CacheControl.noStore())
                    .body(Map.of("message", failure.getMessage(), "errors", errors));
        }
    }

    record RowIssue(String clientRowId, String message) { }
}
