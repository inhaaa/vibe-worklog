package kr.tna.org;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kr.tna.org.AdminPersonnelBatch.Operation;

record PersonnelCategoryBatch(UUID commandId, String category, String changeReason, List<Requested> changes) {
    record Requested(String clientRowId, UUID employeeId, UUID recordId, Long detailsVersion,
                     Long employeeVersion, Long personnelVersion, Operation operation, Map<String, String> fields) { }
    record Row(String clientRowId, UUID employeeId, long detailsVersion, Long employeeVersion,
               Long personnelVersion, AdminPersonnelBatch.Edit edit) { }

    List<Row> edits() {
        PersonnelTab tab = PersonnelTab.parse(category);
        if (!editable(tab)) throw OrgException.forbidden();
        if (changes == null || changes.isEmpty() || changes.size() > 50) {
            throw OrgException.invalid("변경할 항목을 1~50행 선택해 주세요.");
        }
        var clients = new HashSet<String>();
        var records = new HashSet<UUID>();
        var versions = new HashMap<UUID, Long>();
        var result = new ArrayList<Row>();
        for (Requested change : changes) {
            if (change == null) throw OrgException.invalid("변경 행을 확인해 주세요.");
            String clientId = OrgCommands.requiredText(change.clientRowId(), 64, "행 식별자");
            try {
                if (!clients.add(clientId) || change.employeeId() == null || change.operation() == null
                        || change.detailsVersion() == null || change.detailsVersion() < 0) {
                    throw OrgException.invalid("행 식별자, 사원, 변경 유형과 조회 버전을 확인해 주세요.");
                }
                Long first = versions.putIfAbsent(change.employeeId(), change.detailsVersion());
                if (first != null && !first.equals(change.detailsVersion())) {
                    throw OrgException.conflict("같은 사원의 조회 버전이 다릅니다. 최신 정보를 확인해 주세요.");
                }
                if (tab == PersonnelTab.CONTACT || tab == PersonnelTab.BASIC) {
                    if (first != null || change.recordId() != null || change.operation() == Operation.DELETE) {
                        throw OrgException.invalid("기본사항과 주소·연락처는 사원별로 한 번만 수정해 주세요.");
                    }
                } else if (change.recordId() != null && !records.add(change.recordId())
                        || change.recordId() == null && change.operation() == Operation.DELETE) {
                    throw OrgException.invalid("변경할 기록과 중복된 행을 확인해 주세요.");
                }
                var fields = AdminPersonnelBatch.normalizeFields(tab, change.fields());
                if (tab == PersonnelTab.BASIC) {
                    if (change.employeeVersion() == null || change.employeeVersion() < 0
                            || change.personnelVersion() == null || change.personnelVersion() < 0) {
                        throw OrgException.invalid("사원 기본사항의 조회 버전을 확인해 주세요.");
                    }
                    if (fields.containsKey("photoAction") || fields.containsKey("photoData")) {
                        throw OrgException.invalid("사원 사진은 개인 인사정보 화면에서 수정해 주세요.");
                    }
                }
                result.add(new Row(clientId, change.employeeId(), change.detailsVersion(),
                        change.employeeVersion(), change.personnelVersion(),
                        new AdminPersonnelBatch.Edit(tab, change.recordId(), change.operation(), fields)));
            } catch (OrgException failure) {
                throw new RowFailure(clientId, failure);
            }
        }
        return result;
    }

    static boolean editable(PersonnelTab tab) {
        return tab == PersonnelTab.BASIC || tab == PersonnelTab.FAMILY || tab == PersonnelTab.EDUCATION || tab == PersonnelTab.QUALIFICATION
                || tab == PersonnelTab.LANGUAGE || tab == PersonnelTab.CONTACT;
    }

    String fingerprint(String reason, List<Row> edits) {
        var parts = new ArrayList<Object>();
        parts.add(reason);
        for (Row row : edits) {
            parts.add(row.clientRowId());
            parts.add(row.employeeId());
            parts.add(row.detailsVersion());
            if (row.edit().tab() == PersonnelTab.BASIC) {
                parts.add(row.employeeVersion());
                parts.add(row.personnelVersion());
            }
            AdminPersonnelBatch.appendFingerprint(parts, row.edit());
        }
        return OrgCommands.fingerprint(parts.toArray());
    }

    static final class RowFailure extends OrgException {
        private final String clientRowId;

        RowFailure(String clientRowId, OrgException cause) {
            super(cause.status(), cause.getMessage());
            this.clientRowId = clientRowId;
        }

        String clientRowId() { return clientRowId; }
    }
}
