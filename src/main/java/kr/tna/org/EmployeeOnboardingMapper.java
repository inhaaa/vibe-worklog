package kr.tna.org;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.org.EmployeeOnboardingData.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface EmployeeOnboardingMapper {
    String STATE = "CASE WHEN e.appointment_cancelled THEN 'CANCELLED' ELSE o.state END";
    String ROW = "SELECT o.id," + STATE + " AS state," + """
                o.version,o.display_name,o.joined_on,o.birth_date,o.left_on,o.organization_id,o.schedule_version_id,
                o.employee_id,e.employee_no,o.organization_assignment_id,o.schedule_assignment_id,o.decided_by,o.decided_at,
                COALESCE(o.organization_code,org.code) AS organization_code,
                COALESCE(o.organization_name,org.name) AS organization_name,
                COALESCE(o.schedule_template_name,template.name) AS schedule_template_name,
                COALESCE(o.schedule_revision,schedule.revision) AS schedule_revision,
                actor.display_name AS decided_by_name,audit.decision_reason,
                CASE WHEN o.state='PLANNED' THEN COALESCE(o.reserved_employee_no,reusable.employee_no) END AS reserved_employee_no,
                o.english_name,o.hire_type,o.group_joined_on,o.recognized_career_months,audit.note,
                false AS cancel_allowed,o.appointment_pending
            FROM tna.employee_onboarding o
            LEFT JOIN tna.employee e ON e.tenant_id=o.tenant_id AND e.id=o.employee_id
            LEFT JOIN tna.employee reusable ON reusable.tenant_id=o.tenant_id AND reusable.id=o.reusable_employee_id
            LEFT JOIN tna.organization org ON org.tenant_id=o.tenant_id AND org.id=o.organization_id
            LEFT JOIN tna.schedule_version schedule ON schedule.tenant_id=o.tenant_id AND schedule.id=o.schedule_version_id
            LEFT JOIN tna.schedule_template template ON template.tenant_id=schedule.tenant_id AND template.id=schedule.template_id
            LEFT JOIN tna.tenant_account account ON account.tenant_id=o.tenant_id AND account.id=o.decided_by
            LEFT JOIN tna.employee actor ON actor.tenant_id=account.tenant_id AND actor.id=account.employee_id
            LEFT JOIN LATERAL (
                SELECT (array_agg(note ORDER BY version DESC NULLS LAST,occurred_at DESC,id DESC)
                            FILTER (WHERE note IS NOT NULL))[1] AS note,
                       (array_agg(note ORDER BY version DESC NULLS LAST,occurred_at DESC,id DESC)
                            FILTER (WHERE action IN ('ONBOARDING_CONFIRM','ONBOARDING_WITHDRAW','ONBOARDING_CANCEL')))[1] AS decision_reason
                FROM (
                    SELECT CASE WHEN a.after_state->>'noteProvided'='false'
                                   OR (a.after_state->>'noteProvided' IS NULL AND a.action='ONBOARDING_HANDOFF'
                                       AND a.reason='채용 기본정보 등록 후 최초 발령 요청')
                                THEN NULL ELSE a.reason END AS note,
                           (a.after_state->>'version')::bigint AS version,a.occurred_at,a.id,a.action
                    FROM tna.org_audit_event a WHERE a.tenant_id=o.tenant_id AND a.target_id=o.id
                        AND a.target_kind='EMPLOYEE_ONBOARDING'
                        AND a.action IN ('ONBOARDING_CREATE','ONBOARDING_EDIT','ONBOARDING_HANDOFF',
                                         'ONBOARDING_RETURN','ONBOARDING_CONFIRM','ONBOARDING_WITHDRAW','ONBOARDING_CANCEL')
                ) events
            ) audit ON true
            """;

    @Select("SELECT pg_advisory_xact_lock_shared(hashtextextended(CAST(#{tenantId} AS text),0))::text")
    String lock(@Param("tenantId") UUID tenantId);

    @Select(ROW + """
            WHERE o.tenant_id=#{tenantId} AND o.id=#{id}
            """)
    Row find(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    @Select(ROW + "WHERE o.tenant_id=#{tenantId} AND (CAST(#{state} AS varchar) IS NULL OR " + STATE + "=#{state}) " + """
                AND (NOT #{appointments} OR o.appointment_pending OR o.state='CONFIRMED')
                AND (NOT #{hideWithdrawn} OR o.state<>'WITHDRAWN')
                AND (CAST(#{from} AS date) IS NULL OR o.joined_on>=#{from})
                AND (CAST(#{to} AS date) IS NULL OR o.joined_on<=#{to})
                AND (#{query}='' OR strpos(lower(o.display_name),lower(#{query}))>0)
            ORDER BY o.joined_on DESC,o.id
            OFFSET #{offset} LIMIT 51
            """)
    List<Row> list(@Param("tenantId") UUID tenantId, @Param("query") String query,
                   @Param("state") State state, @Param("from") LocalDate from,
                   @Param("to") LocalDate to, @Param("offset") int offset,
                   @Param("appointments") boolean appointments, @Param("hideWithdrawn") boolean hideWithdrawn);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM tna.employee_onboarding
                WHERE tenant_id=#{tenantId} AND state='PLANNED' AND id IS DISTINCT FROM CAST(#{id} AS uuid)
                    AND lower(display_name)=lower(#{name}) AND joined_on=#{joinedOn})
                OR EXISTS (SELECT 1 FROM tna.employee
                    WHERE tenant_id=#{tenantId} AND NOT appointment_cancelled
                      AND lower(display_name)=lower(#{name}) AND joined_on=#{joinedOn})
            """)
    boolean possibleDuplicate(@Param("tenantId") UUID tenantId, @Param("id") UUID id,
                              @Param("name") String name, @Param("joinedOn") LocalDate joinedOn);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM tna.employee_onboarding
                WHERE tenant_id=#{tenantId} AND employee_id=#{employeeId} AND state='CONFIRMED')
            """)
    boolean isConfirmedEmployee(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM tna.employee_onboarding
                WHERE tenant_id=#{tenantId} AND employee_id=#{employeeId}
                  AND organization_assignment_id=#{assignmentId} AND state='CONFIRMED')
            """)
    boolean isInitialAssignment(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId,
            @Param("assignmentId") UUID assignmentId);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM tna.employee_onboarding o
                JOIN tna.employee e ON e.tenant_id=o.tenant_id AND e.id=o.employee_id
                JOIN tna.tenant_account a ON a.tenant_id=e.tenant_id AND a.employee_id=e.id
                JOIN tna.employee_personnel p ON p.tenant_id=e.tenant_id AND p.employee_id=e.id
                JOIN tna.employee_assignment org ON org.tenant_id=o.tenant_id AND org.id=o.organization_assignment_id
                    AND org.employee_id=e.id AND org.valid_from=o.joined_on AND org.valid_to IS NULL AND org.version=0
                JOIN tna.schedule_assignment s ON s.tenant_id=o.tenant_id AND s.id=o.schedule_assignment_id
                    AND s.employee_id=e.id AND s.valid_from=o.joined_on AND s.version=0
                WHERE o.tenant_id=#{tenant} AND o.id=#{id} AND o.state='CONFIRMED' AND e.active
                  AND e.version=o.confirmed_employee_version AND p.version=e.version/2+1 AND p.birth_date IS NOT NULL
                  AND NOT a.active AND NOT a.credential_set AND a.auth_version=e.version+1 AND a.activation_failures=0
                  AND a.activation_expires_at IS NOT NULL
                  AND EXISTS (SELECT 1 FROM tna.role_grant g WHERE g.tenant_id=a.tenant_id AND g.account_id=a.id
                              AND g.active AND g.role='EMPLOYEE')
                  AND NOT EXISTS (SELECT 1 FROM tna.role_grant g WHERE g.tenant_id=a.tenant_id AND g.account_id=a.id AND g.role<>'EMPLOYEE')
                  AND NOT EXISTS (SELECT 1 FROM tna.account_token t WHERE t.tenant_id=a.tenant_id AND t.account_id=a.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.employee_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                                  AND x.id<>org.id AND x.valid_to IS DISTINCT FROM x.valid_from)
                  AND NOT EXISTS (SELECT 1 FROM tna.schedule_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                                  AND x.id<>s.id AND x.valid_to IS DISTINCT FROM x.valid_from)
                  AND NOT EXISTS (SELECT 1 FROM tna.employee_employment_status x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.employee_personal_details x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                                  AND (x.version<>p.version OR (e.version=0 AND num_nonnulls(o.english_name,o.hire_type,
                                      o.group_joined_on,o.recognized_career_months)=0)))
                  AND NOT EXISTS (SELECT 1 FROM tna.employee_personal_entry x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.organization_head_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.approval_route_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.approval_route_version x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.approver_assignment x WHERE x.tenant_id=e.tenant_id
                                  AND (x.employee_id=e.id OR x.approver_employee_id=e.id))
                  AND NOT EXISTS (SELECT 1 FROM tna.approval_request x WHERE x.tenant_id=e.tenant_id
                                  AND (x.target_employee_id=e.id OR x.current_approver_id=e.id OR x.author_account_id=a.id))
                  AND NOT EXISTS (SELECT 1 FROM tna.attendance_event x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.day_input_revision x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.calculation_run x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.employment_rule_assessment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.leave_bucket x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.leave_monthly_review x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
                  AND NOT EXISTS (SELECT 1 FROM tna.leave_exit_settlement x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id))
            """)
    boolean cancelEligible(UUID tenant, UUID id);

    @Update("""
            UPDATE tna.tenant_account SET activation_expires_at=NULL,auth_version=auth_version+1
            WHERE tenant_id=#{tenant} AND employee_id=#{employee} AND NOT active AND NOT credential_set
                AND activation_expires_at IS NOT NULL AND auth_version=#{expectedVersion} AND activation_failures=0
            """)
    int disablePendingAccount(UUID tenant, UUID employee, long expectedVersion);

    @Update("""
            UPDATE tna.schedule_assignment SET valid_to=valid_from,version=version+1,
                updated_at=CURRENT_TIMESTAMP,updated_by=#{actor}
            WHERE tenant_id=#{tenant} AND id=#{id} AND version=0
            """)
    int closeInitialSchedule(UUID tenant, UUID id, UUID actor);

    @Update("""
            UPDATE tna.employee SET active=false,appointment_cancelled=true,version=version+1,
                updated_at=CURRENT_TIMESTAMP,updated_by=#{actor}
            WHERE tenant_id=#{tenant} AND id=#{employee} AND version=#{expectedVersion} AND active AND NOT appointment_cancelled
            """)
    int disableCancelledEmployee(UUID tenant, UUID employee, long expectedVersion, UUID actor);

    @Update("""
            UPDATE tna.employee_onboarding SET state='PLANNED',appointment_pending=true,reusable_employee_id=employee_id,
                reusable_details_version=#{detailsVersion},birth_date=#{birthDate},employee_id=NULL,version=version+1,
                organization_assignment_id=NULL,schedule_assignment_id=NULL,
                organization_code=NULL,organization_name=NULL,schedule_template_name=NULL,schedule_revision=NULL,
                decided_by=NULL,decided_at=NULL,updated_at=CURRENT_TIMESTAMP,updated_by=#{actor}
            WHERE tenant_id=#{tenant} AND id=#{id} AND version=#{version} AND state='CONFIRMED'
            """)
    int recordCancellation(UUID tenant, UUID id, long version, LocalDate birthDate, long detailsVersion, UUID actor);

    record ReusableEmployee(UUID id, long employeeVersion, UUID accountId, long authVersion,
                            long personnelVersion, long detailsVersion) { }

    @Select("""
            SELECT e.id,e.version AS employee_version,a.id AS account_id,a.auth_version,p.version AS personnel_version,
                COALESCE(d.version,0) AS details_version
            FROM tna.employee_onboarding o
            JOIN tna.employee e ON e.tenant_id=o.tenant_id AND e.id=o.reusable_employee_id
            JOIN tna.tenant_account a ON a.tenant_id=e.tenant_id AND a.employee_id=e.id
            JOIN tna.employee_personnel p ON p.tenant_id=e.tenant_id AND p.employee_id=e.id
            LEFT JOIN tna.employee_personal_details d ON d.tenant_id=e.tenant_id AND d.employee_id=e.id
            WHERE o.tenant_id=#{tenant} AND o.id=#{id} AND o.state='PLANNED' AND o.appointment_pending
              AND NOT e.active AND e.appointment_cancelled AND e.version=o.confirmed_employee_version+1
              AND NOT a.active AND NOT a.credential_set AND a.activation_expires_at IS NULL AND a.activation_failures=0
              AND a.auth_version=e.version+1 AND p.version=(e.version+1)/2 AND COALESCE(d.version,0)=o.reusable_details_version
              AND EXISTS (SELECT 1 FROM tna.role_grant x WHERE x.tenant_id=a.tenant_id AND x.account_id=a.id AND x.role='EMPLOYEE' AND x.active)
              AND NOT EXISTS (SELECT 1 FROM tna.role_grant x WHERE x.tenant_id=a.tenant_id AND x.account_id=a.id AND x.role<>'EMPLOYEE')
              AND NOT EXISTS (SELECT 1 FROM tna.account_token x WHERE x.tenant_id=a.tenant_id AND x.account_id=a.id)
              AND NOT EXISTS (SELECT 1 FROM tna.employee_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                              AND x.valid_to IS DISTINCT FROM x.valid_from)
              AND NOT EXISTS (SELECT 1 FROM tna.schedule_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                              AND x.valid_to IS DISTINCT FROM x.valid_from)
              AND NOT EXISTS (SELECT 1 FROM tna.employee_personal_entry x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.employee_employment_status x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.organization_head_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.approval_route_assignment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.approval_route_version x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.approver_assignment x WHERE x.tenant_id=e.tenant_id
                              AND (x.employee_id=e.id OR x.approver_employee_id=e.id))
              AND NOT EXISTS (SELECT 1 FROM tna.attendance_event x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.day_input_revision x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.calculation_run x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.employment_rule_assessment x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.leave_bucket x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.leave_monthly_review x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.leave_exit_settlement x WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id)
              AND NOT EXISTS (SELECT 1 FROM tna.approval_request x WHERE x.tenant_id=e.tenant_id
                              AND (x.target_employee_id=e.id OR x.current_approver_id=e.id OR x.author_account_id=a.id))
            """)
    ReusableEmployee reusableEmployee(UUID tenant, UUID id);

    @Select("SELECT reusable_employee_id FROM tna.employee_onboarding WHERE tenant_id=#{tenant} AND id=#{id}")
    UUID reusableEmployeeId(UUID tenant, UUID id);

    @Update("""
            UPDATE tna.employee SET display_name=#{planned.displayName},joined_on=#{planned.joinedOn},left_on=#{planned.leftOn},
                active=true,appointment_cancelled=false,version=version+1,updated_at=CURRENT_TIMESTAMP,updated_by=#{actor}
            WHERE tenant_id=#{tenant} AND id=#{employee} AND version=#{expectedVersion} AND NOT active AND appointment_cancelled
            """)
    int restoreEmployee(UUID tenant, UUID employee, long expectedVersion, Row planned, UUID actor);

    @Update("""
            UPDATE tna.tenant_account SET activation_expires_at=#{expiresAt},auth_version=auth_version+1
            WHERE tenant_id=#{tenant} AND id=#{id} AND NOT active AND NOT credential_set AND activation_failures=0
                AND activation_expires_at IS NULL AND auth_version=#{expectedVersion}
            """)
    int restorePendingAccount(UUID tenant, UUID id, long expectedVersion, Instant expiresAt);

    @Select("""
            SELECT id,code,name,version FROM tna.organization WHERE tenant_id=#{tenantId} AND active ORDER BY code,id
            """)
    List<OrganizationOption> organizations(@Param("tenantId") UUID tenantId);

    @Select("""
            SELECT v.id,v.template_id,t.name AS template_name,v.revision,v.valid_from,t.version AS template_version,
                   (g.id IS NOT NULL) AS "group",p.valid_to
            FROM tna.schedule_version v JOIN tna.schedule_template t ON t.tenant_id=v.tenant_id AND t.id=v.template_id
            LEFT JOIN tna.work_group g ON g.tenant_id=t.tenant_id AND g.id=t.id
            LEFT JOIN tna.work_group_revision_period p ON p.tenant_id=g.tenant_id AND p.schedule_version_id=v.id
            WHERE v.tenant_id=#{tenantId} AND t.active AND (g.id IS NULL OR p.schedule_version_id IS NOT NULL) ORDER BY t.code,v.revision DESC,v.id
            """)
    List<ScheduleOption> scheduleVersions(@Param("tenantId") UUID tenantId);

    @Select("""
            <script>
            SELECT d.version_id,d.weekday,(g.id IS NOT NULL) AS "group",t.code AS template_code,
                   c.code AS work_code,d.workday,d.start_time,d.end_time,COALESCE(cv.work_mode,'FIXED') AS work_mode
            FROM tna.schedule_day d
            JOIN tna.schedule_version v ON v.tenant_id=d.tenant_id AND v.id=d.version_id
            JOIN tna.schedule_template t ON t.tenant_id=v.tenant_id AND t.id=v.template_id
            LEFT JOIN tna.work_group g ON g.tenant_id=t.tenant_id AND g.id=t.id
            LEFT JOIN tna.work_group_day gd ON gd.tenant_id=d.tenant_id AND gd.schedule_version_id=d.version_id AND gd.weekday=d.weekday
            LEFT JOIN tna.work_time_code_version cv ON cv.tenant_id=gd.tenant_id AND cv.id=gd.code_version_id
            LEFT JOIN tna.work_time_code c ON c.tenant_id=cv.tenant_id AND c.id=cv.code_id
            WHERE d.tenant_id=#{tenant}
            <choose>
                <when test="version != null">AND d.version_id=#{version}</when>
                <otherwise>AND t.active AND (g.id IS NULL OR EXISTS (
                    SELECT 1 FROM tna.work_group_revision_period p WHERE p.tenant_id=g.tenant_id AND p.schedule_version_id=v.id))
                </otherwise>
            </choose>
            ORDER BY d.version_id,d.weekday
            </script>
            """)
    List<ScheduleDayOption> scheduleDays(@Param("tenant") UUID tenant, @Param("version") UUID version);

    @Select("""
            SELECT schedule_version_id FROM tna.work_group_revision_period
            WHERE tenant_id=#{tenant} AND group_id=#{groupId} AND valid_from <= #{date}
              AND (valid_to IS NULL OR valid_to > #{date})
            """)
    UUID effectiveVersion(UUID tenant, UUID groupId, LocalDate date);

    @Insert("""
            INSERT INTO tna.schedule_assignment(tenant_id,id,employee_id,schedule_version_id,work_group_id,
                valid_from,valid_to,reason,created_by,updated_by)
            VALUES(#{tenant},#{id},#{employee},#{version},#{groupId},#{start},
                (CAST(#{last} AS date) + 1),#{reason},#{account},#{account})
            """)
    int joinGroup(UUID tenant, UUID id, UUID employee, UUID version, UUID groupId, LocalDate start,
                  LocalDate last, String reason, UUID account);

    @Insert("""
            INSERT INTO tna.employee_onboarding(tenant_id,id,display_name,joined_on,left_on,organization_id,
                schedule_version_id,birth_date,english_name,hire_type,group_joined_on,recognized_career_months,created_by,updated_by)
            VALUES(#{tenantId},#{id},#{form.displayName},#{form.joinedOn},#{form.leftOn},#{form.organizationId},
                #{form.scheduleVersionId},#{form.birthDate},#{form.englishName},#{form.hireType},#{form.groupJoinedOn},
                #{form.recognizedCareerMonths},#{actorId},#{actorId})
            """)
    int insert(@Param("tenantId") UUID tenantId, @Param("id") UUID id,
               @Param("form") Form form, @Param("actorId") UUID actorId);

    @Update("""
            UPDATE tna.employee_onboarding SET display_name=#{form.displayName},joined_on=#{form.joinedOn},
                left_on=#{form.leftOn},
                reserved_employee_no=CASE WHEN EXTRACT(YEAR FROM joined_on)<>EXTRACT(YEAR FROM CAST(#{form.joinedOn} AS date))
                    THEN NULL ELSE reserved_employee_no END,
                appointment_pending=CASE WHEN reusable_employee_id IS NULL
                    AND EXTRACT(YEAR FROM joined_on)<>EXTRACT(YEAR FROM CAST(#{form.joinedOn} AS date))
                    THEN false ELSE appointment_pending END,
                organization_id=CASE WHEN #{basicOnly} THEN organization_id ELSE #{form.organizationId} END,
                schedule_version_id=CASE WHEN #{basicOnly} THEN schedule_version_id ELSE #{form.scheduleVersionId} END,
                birth_date=#{form.birthDate},
                english_name=CASE WHEN #{basicOnly} THEN #{form.englishName} ELSE english_name END,
                hire_type=CASE WHEN #{basicOnly} THEN #{form.hireType} ELSE hire_type END,
                group_joined_on=CASE WHEN #{basicOnly} THEN #{form.groupJoinedOn} ELSE group_joined_on END,
                recognized_career_months=CASE WHEN #{basicOnly} THEN #{form.recognizedCareerMonths} ELSE recognized_career_months END,
                version=version+1,updated_by=#{actorId},updated_at=CURRENT_TIMESTAMP
            WHERE tenant_id=#{tenantId} AND id=#{id} AND version=#{form.expectedVersion} AND state='PLANNED'
            """)
    int edit(@Param("tenantId") UUID tenantId, @Param("id") UUID id,
             @Param("form") Form form, @Param("basicOnly") boolean basicOnly, @Param("actorId") UUID actorId);

    @Update("""
            UPDATE tna.employee_onboarding SET reserved_employee_no=COALESCE(#{number},reserved_employee_no),
                appointment_pending=#{pending},version=version+1,
                updated_by=#{actorId},updated_at=CURRENT_TIMESTAMP
            WHERE tenant_id=#{tenantId} AND id=#{id} AND version=#{version} AND state='PLANNED'
            """)
    int updateQueue(@Param("tenantId") UUID tenantId, @Param("id") UUID id, @Param("version") long version,
                    @Param("number") String number, @Param("pending") boolean pending, @Param("actorId") UUID actorId);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM tna.employee_onboarding
                WHERE tenant_id=#{tenantId} AND reserved_employee_no=#{number})
            """)
    boolean numberReserved(@Param("tenantId") UUID tenantId, @Param("number") String number);

    @Update("""
            UPDATE tna.employee_onboarding SET state='WITHDRAWN',birth_date=NULL,reserved_employee_no=NULL,
                appointment_pending=false,version=version+1,
                decided_by=#{actorId},decided_at=CURRENT_TIMESTAMP,updated_by=#{actorId},updated_at=CURRENT_TIMESTAMP
            WHERE tenant_id=#{tenantId} AND id=#{id} AND version=#{version} AND state='PLANNED'
            """)
    int withdraw(@Param("tenantId") UUID tenantId, @Param("id") UUID id,
                 @Param("version") long version, @Param("actorId") UUID actorId);

    @Update("""
            UPDATE tna.employee_onboarding SET state='CONFIRMED',birth_date=NULL,reserved_employee_no=NULL,
                appointment_pending=false,reusable_employee_id=NULL,reusable_details_version=0,
                confirmed_employee_version=#{employeeVersion},version=version+1,
                organization_id=#{organization.id},schedule_version_id=#{schedule.id},employee_id=#{employeeId},
                organization_assignment_id=#{organizationAssignmentId},schedule_assignment_id=#{scheduleAssignmentId},
                organization_code=#{organization.code},organization_name=#{organization.name},
                schedule_template_name=#{template.name},schedule_revision=#{schedule.revision},
                decided_by=#{actorId},decided_at=CURRENT_TIMESTAMP,updated_by=#{actorId},updated_at=CURRENT_TIMESTAMP
            WHERE tenant_id=#{tenantId} AND id=#{id} AND version=#{version} AND state='PLANNED'
            """)
    int confirm(@Param("tenantId") UUID tenantId, @Param("id") UUID id, @Param("version") long version,
                @Param("organization") OrgData.Organization organization,
                @Param("schedule") kr.tna.schedule.ScheduleData.TemplateVersion schedule,
                @Param("template") kr.tna.schedule.ScheduleData.Template template,
                @Param("employeeId") UUID employeeId, @Param("employeeVersion") long employeeVersion,
                @Param("organizationAssignmentId") UUID organizationAssignmentId,
                @Param("scheduleAssignmentId") UUID scheduleAssignmentId, @Param("actorId") UUID actorId);
}
