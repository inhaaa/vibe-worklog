package kr.tna.org;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;

public final class EmployeeOnboardingData {
    private EmployeeOnboardingData() { }

    public enum State { PLANNED, CONFIRMED, WITHDRAWN, CANCELLED }
    public enum Action { CREATE, EDIT, HANDOFF, RETURN, CONFIRM, WITHDRAW, CANCEL }
    public enum Workspace { ONBOARDING, HIRING, APPOINTMENTS }
    public enum HiringBatchAction {
        GENERATE_NUMBER("채용 사번 생성"), SEND_TO_APPOINTMENTS("최초 발령 요청"), DELETE("채용 목록에서 삭제");

        final String reason;
        HiringBatchAction(String reason) { this.reason = reason; }
    }

    public record HiringBatchRow(UUID id, Long expectedVersion) { }

    public record Form(String displayName, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate joinedOn,
                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate leftOn,
                       UUID organizationId, UUID scheduleVersionId, String employeeNo, Long expectedVersion,
                       Long expectedOrganizationVersion, Long expectedTemplateVersion, UUID commandId, String reason,
                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate birthDate,
                       String englishName, String hireType,
                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate groupJoinedOn, Integer recognizedCareerMonths,
                       String gradeName, String positionName, String jobName) { }

    public record Row(UUID id, State state, long version, String displayName, LocalDate joinedOn, LocalDate birthDate, LocalDate leftOn,
                      UUID organizationId, UUID scheduleVersionId, UUID employeeId, String employeeNo,
                      UUID organizationAssignmentId, UUID scheduleAssignmentId, UUID decidedBy, Instant decidedAt,
                      String organizationCode, String organizationName, String scheduleTemplateName,
                      Integer scheduleRevision, String decidedByName, String decisionReason, String reservedEmployeeNo,
                      String englishName, String hireType, LocalDate groupJoinedOn, Integer recognizedCareerMonths,
                      String note, boolean cancelAllowed, boolean appointmentPending) {
        Row allowCancellation() {
            return new Row(id, state, version, displayName, joinedOn, birthDate, leftOn, organizationId, scheduleVersionId,
                    employeeId, employeeNo, organizationAssignmentId, scheduleAssignmentId, decidedBy, decidedAt,
                    organizationCode, organizationName, scheduleTemplateName, scheduleRevision, decidedByName,
                    decisionReason, reservedEmployeeNo, englishName, hireType, groupJoinedOn, recognizedCareerMonths,
                    note, true, appointmentPending);
        }
    }

    public record OrganizationOption(UUID id, String code, String name, long version) { }

    public record ScheduleOption(UUID id, UUID templateId, String templateName, int revision, LocalDate validFrom,
                                 long templateVersion, boolean group, LocalDate validTo) { }
    public record ScheduleDayOption(UUID versionId, int weekday, boolean group, String templateCode,
                                    String workCode, boolean workday, LocalTime startTime, LocalTime endTime, String workMode) { }

    public record View(Instant asOf, LocalDate today, String q, State state, LocalDate from, LocalDate to, int page,
                       boolean hasNext, List<Row> rows, Row detail, List<OrganizationOption> organizations,
                       List<ScheduleOption> scheduleVersions, List<ScheduleDayOption> scheduleDays, Form form, boolean publicDemo, Action action,
                       boolean possibleDuplicate, String accountStatus, boolean retrySameCommand,
                       List<AppointmentTypes.Policy> appointmentTypes,
                       Map<String, List<PersonnelCodeOptions.Option>> personnelCodes) { }
}
