package kr.tna.request;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.request.RequestData.*;
import kr.tna.worktime.ClosedAttendanceMonths;
import org.apache.ibatis.annotations.*;

@Mapper
public interface LeaveWorkflowMapper extends FormStepMapper, ClosedAttendanceMonths {
    @Select("SELECT EXISTS (SELECT 1 FROM tna.leave_exit_settlement WHERE tenant_id=#{tenantId} AND employee_id=#{employeeId})")
    boolean exitSettled(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId);

    default void requireUnsettled(UUID tenantId, UUID employeeId) {
        if (exitSettled(tenantId,employeeId))
            throw kr.tna.org.OrgException.conflict("퇴사 연차 정산이 확정된 사원입니다. 확정 명세를 확인해 주세요.");
    }

    @Update("""
            UPDATE tna.checkout_follow_up SET last_request_id=#{requestId}
            WHERE tenant_id=#{tenantId} AND employee_id=#{employeeId} AND work_date=#{workDate} AND resolved_at IS NULL
            """)
    int attachCheckoutResponse(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId,
            @Param("workDate") LocalDate workDate, @Param("requestId") UUID requestId);

    String REQUEST_FORM_CODE="""
        COALESCE(fm.code,CASE r.kind WHEN 'LEAVE_DAY' THEN 'L01' WHEN 'CANCEL_LEAVE' THEN 'L02'
          WHEN 'ATTENDANCE_CORRECTION' THEN 'A01' WHEN 'OVERTIME' THEN 'O01' WHEN 'CANCEL_OVERTIME' THEN 'O02'
          WHEN 'OUTSIDE_WORK' THEN 'E01' WHEN 'CANCEL_OUTSIDE_WORK' THEN 'E02' END)
        """;
    String REQUEST_FORM_NAME="""
        COALESCE(fv.name,CASE r.kind WHEN 'LEAVE_DAY' THEN '휴가 신청서' WHEN 'CANCEL_LEAVE' THEN '휴가 취소 신청서'
          WHEN 'ATTENDANCE_CORRECTION' THEN '출퇴근 정정 신청서' WHEN 'OVERTIME' THEN '연장근무 신청서' WHEN 'CANCEL_OVERTIME' THEN '연장근무 취소 신청서'
          WHEN 'OUTSIDE_WORK' THEN '사외 근무 신청서' WHEN 'CANCEL_OUTSIDE_WORK' THEN '사외 근무 취소 신청서' END)
        """;
    String REQUEST_FORM_JOINS="""
        LEFT JOIN tna.request_form_version fv ON fv.tenant_id=r.tenant_id AND fv.id=r.form_version_id
        LEFT JOIN tna.request_form fm ON fm.tenant_id=fv.tenant_id AND fm.id=fv.form_id
        """;
    String REQUEST_SELECT="""
        SELECT r.id,r.target_employee_id,e.display_name AS target_employee_name,r.author_account_id,
          r.kind,r.status,r.current_approver_id,p.display_name AS approver_name,r.approver_assignment_id,
          r.approver_assignment_version,r.submitted_at,r.reason,r.predecessor_request_id,r.original_request_id,
          r.leave_bucket_id,r.from_date,r.to_date,r.exceptional,r.version,
          COALESCE(f.effect_status,'NONE') AS effect_status,
          COALESCE(leave_info.quantity_days,0) AS quantity_days,
          r.route_snapshot_id,r.attendance_type_version_id,
          """ + REQUEST_FORM_CODE + " AS form_code,\n" + """
          """ + REQUEST_FORM_NAME + " AS form_name,\n" + """
          r.current_step,r.total_steps,(r.form_version_id IS NULL) AS legacy_form,
          CASE WHEN r.kind IN ('LEAVE_DAY','CANCEL_LEAVE') THEN COALESCE(leave_info.leave_part,'FULL') END AS leave_part,
          company_leave.name AS company_leave_name,
          COALESCE(r.outside_work_kind,outside_original.outside_work_kind) AS outside_work_kind
        FROM tna.approval_request r
        LEFT JOIN tna.attendance_type_version company_leave ON company_leave.tenant_id=r.tenant_id
          AND company_leave.id=r.attendance_type_version_id AND company_leave.recognition_rule='COMPANY_LEAVE'
          AND r.kind IN ('LEAVE_DAY','CANCEL_LEAVE')
        LEFT JOIN tna.approval_request outside_original ON outside_original.tenant_id=r.tenant_id
          AND outside_original.id=r.original_request_id AND r.kind='CANCEL_OUTSIDE_WORK'
        """ + REQUEST_FORM_JOINS + """
        JOIN tna.employee e ON e.tenant_id=r.tenant_id AND e.id=r.target_employee_id
        JOIN tna.employee p ON p.tenant_id=r.tenant_id AND p.id=r.current_approver_id
        LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
        LEFT JOIN LATERAL (
          SELECT sum(d.quantity_days) AS quantity_days,min(d.leave_part) AS leave_part
          FROM tna.leave_request_day d WHERE d.tenant_id=r.tenant_id AND d.request_id=COALESCE(r.original_request_id,r.id)
        ) leave_info ON r.kind IN ('LEAVE_DAY','CANCEL_LEAVE')
        """;
    String BUCKET_SELECT="""
        SELECT b.id,b.employee_id,e.display_name AS employee_name,b.base_date,b.usable_from,b.usable_to,
          b.source_reference,b.version,
          COALESCE((SELECT sum(l.signed_quantity_days) FROM tna.leave_ledger l WHERE l.tenant_id=b.tenant_id AND l.bucket_id=b.id),0) AS balance_days,
          CASE WHEN b.base_date<=#{today} AND b.usable_from<=#{today} AND(b.usable_to IS NULL OR b.usable_to>=#{today}) THEN
            COALESCE((SELECT sum(l.signed_quantity_days) FROM tna.leave_ledger l WHERE l.tenant_id=b.tenant_id AND l.bucket_id=b.id),0) ELSE 0 END AS available_days,
          COALESCE((SELECT sum(d.quantity_days) FROM tna.approval_request r JOIN tna.leave_request_day d ON d.tenant_id=r.tenant_id AND d.request_id=r.id
            WHERE r.tenant_id=b.tenant_id AND r.leave_bucket_id=b.id AND r.kind='LEAVE_DAY' AND r.status='PENDING'),0) AS pending_days,
          COALESCE((SELECT sum(-l.signed_quantity_days) FROM tna.leave_ledger l JOIN tna.request_effect f ON f.tenant_id=l.tenant_id AND f.id=l.request_effect_id
            WHERE l.tenant_id=b.tenant_id AND l.bucket_id=b.id AND l.entry_kind='USE' AND l.leave_date>#{today} AND f.effect_status='EFFECTIVE'),0) AS future_approved_days
        FROM tna.leave_bucket b JOIN tna.employee e ON e.tenant_id=b.tenant_id AND e.id=b.employee_id
        """;
    @Select(BUCKET_SELECT+" WHERE b.tenant_id=#{tenantId} AND b.employee_id=#{employeeId} ORDER BY b.usable_to NULLS LAST,b.usable_from,b.id")
    List<Bucket> listBuckets(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("today") LocalDate today);
    @Select(BUCKET_SELECT+" WHERE b.tenant_id=#{tenantId} AND b.id=#{id}")
    Bucket findBucket(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("today") LocalDate today);
    @Insert("""
        INSERT INTO tna.leave_bucket(tenant_id,id,employee_id,base_date,usable_from,usable_to,source_reference,created_by)
        VALUES (#{tenantId},#{id},#{f.employeeId},#{f.baseDate},#{f.usableFrom},#{f.usableTo},#{f.sourceReference},#{actorId})
        """)
    int insertBucket(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("f") BucketForm form,@Param("actorId") UUID actorId);
    @Update("UPDATE tna.leave_bucket SET version=version+1 WHERE tenant_id=#{tenantId} AND id=#{id} AND version=#{version}")
    int advanceBucket(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("version") long version);
    @Select("""
        SELECT l.id,l.bucket_id,l.employee_id,l.entry_kind,l.signed_quantity_days,l.effective_on,l.request_effect_id,l.leave_date,
            l.reverses_entry_id,CASE WHEN m.included_bucket_id IS NULL THEN l.source_reference
                ELSE l.source_reference || ' · 기초 원장 ' || m.included_source_reference END AS source_reference,l.reason,l.created_at
        FROM tna.leave_ledger l LEFT JOIN tna.leave_monthly_review m
            ON m.tenant_id=l.tenant_id AND m.employee_id=l.employee_id AND m.id=l.monthly_review_id
        WHERE l.tenant_id=#{tenantId} AND l.bucket_id=#{bucketId} ORDER BY l.created_at,l.id
        """)
    List<LedgerEntry> ledger(@Param("tenantId") UUID tenantId,@Param("bucketId") UUID bucketId);
    @Select("SELECT id,bucket_id,employee_id,entry_kind,signed_quantity_days,effective_on,request_effect_id,leave_date,reverses_entry_id,source_reference,reason,created_at FROM tna.leave_ledger WHERE tenant_id=#{tenantId} AND request_effect_id=#{effectId} AND entry_kind='USE' ORDER BY leave_date,id")
    List<LedgerEntry> uses(@Param("tenantId") UUID tenantId,@Param("effectId") UUID effectId);
    @Insert("""
        INSERT INTO tna.leave_ledger(tenant_id,id,bucket_id,employee_id,entry_kind,signed_quantity_days,effective_on,
            request_effect_id,leave_date,reverses_entry_id,source_reference,reason,created_by)
        VALUES(#{tenantId},#{id},#{bucketId},#{employeeId},#{kind},#{quantity},#{effectiveOn},#{effectId},#{leaveDate},#{reverses},#{source},#{reason},#{actorId})
        """)
    int insertLedger(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("bucketId") UUID bucketId,
        @Param("employeeId") UUID employeeId,@Param("kind") String kind,@Param("quantity") java.math.BigDecimal quantity,
        @Param("effectiveOn") LocalDate effectiveOn,@Param("effectId") UUID effectId,@Param("leaveDate") LocalDate leaveDate,
        @Param("reverses") UUID reverses,@Param("source") String source,@Param("reason") String reason,@Param("actorId") UUID actorId);
    @Select(REQUEST_SELECT+" WHERE r.tenant_id=#{tenantId} AND r.id=#{id}")
    RequestView findRequest(@Param("tenantId") UUID tenantId,@Param("id") UUID id);
    @Select(REQUEST_SELECT+" WHERE r.tenant_id=#{tenantId} AND (#{mode}='ALL' OR (#{mode}='MINE' AND(r.author_account_id=#{accountId} OR r.target_employee_id=#{employeeId})) OR (#{mode}='INBOX' AND r.current_approver_id=#{employeeId})) ORDER BY r.submitted_at DESC,r.id")
    List<RequestView> requests(@Param("tenantId") UUID tenantId,@Param("accountId") UUID accountId,@Param("employeeId") UUID employeeId,@Param("mode") String mode);
    String SCOPE_FILTER = """
        AND (#{scope}='' OR (#{scope}='LEAVE' AND r.kind IN ('LEAVE_DAY','CANCEL_LEAVE'))
                         OR (#{scope}='CORRECTION' AND r.kind='ATTENDANCE_CORRECTION')
                         OR (#{scope}='OUTSIDE_WORK' AND r.kind IN ('OUTSIDE_WORK','CANCEL_OUTSIDE_WORK')))
        """;
    @Select(REQUEST_SELECT + " WHERE r.tenant_id=#{tenantId} " + SCOPE_FILTER + " ORDER BY r.submitted_at DESC,r.id")
    List<RequestView> adminRequests(@Param("tenantId") UUID tenantId, @Param("scope") String scope);
    @Select(REQUEST_SELECT+"""
        WHERE r.tenant_id=#{tenantId} AND (
          (NOT #{completed} AND r.current_approver_id=#{employeeId} AND r.status='PENDING') OR
          (#{completed} AND EXISTS(SELECT 1 FROM tna.approval_event ae
            WHERE ae.tenant_id=#{tenantId} AND ae.request_id=r.id AND ae.actor_account_id=#{accountId}
              AND ae.event_kind IN ('APPROVED','REJECTED','STEP_APPROVED'))))
        ORDER BY r.submitted_at DESC,r.id LIMIT 51 OFFSET #{offset}
        """)
    List<RequestView> approvalPage(@Param("tenantId") UUID tenantId,@Param("accountId") UUID accountId,
            @Param("employeeId") UUID employeeId,@Param("completed") boolean completed,@Param("offset") int offset);
    @Select("SELECT pg_advisory_xact_lock_shared(hashtextextended(CAST(#{tenantId} AS text),0))")
    Object readLock(@Param("tenantId") UUID tenantId);
    @Insert("""
        INSERT INTO tna.approval_request(tenant_id,id,target_employee_id,author_account_id,kind,status,current_approver_id,
          approver_assignment_id,approver_assignment_version,submitted_at,reason,predecessor_request_id,original_request_id,
          leave_bucket_id,from_date,to_date,exceptional,client_command_id,route_snapshot_id,attendance_type_version_id,form_version_id,total_steps,outside_work_kind)
        VALUES(#{tenantId},#{r.id},#{r.targetEmployeeId},#{r.authorAccountId},#{r.kind},'PENDING',#{r.currentApproverId},
          #{r.approverAssignmentId},#{r.approverAssignmentVersion},#{r.submittedAt},#{r.reason},#{r.predecessorRequestId},
          #{r.originalRequestId},#{r.leaveBucketId},#{r.fromDate},#{r.toDate},#{r.exceptional},#{commandId},#{r.routeSnapshotId},#{r.attendanceTypeVersionId},#{formVersionId},#{totalSteps},#{r.outsideWorkKind})
        """)
    int insertRequest(@Param("tenantId") UUID tenantId,@Param("r") RequestView request,@Param("commandId") UUID commandId,@Param("formVersionId") UUID formVersionId,@Param("totalSteps") int totalSteps);
    @Update("UPDATE tna.approval_request SET status=#{status},version=version+1 WHERE tenant_id=#{tenantId} AND id=#{id} AND status='PENDING' AND version=#{version}")
    int transition(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("version") long version,@Param("status") String status);
    @Update("UPDATE tna.approval_request SET current_approver_id=#{approverId},version=version+1 WHERE tenant_id=#{tenantId} AND id=#{id} AND status='PENDING' AND version=#{version}")
    int reassign(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("version") long version,@Param("approverId") UUID approverId);
    @Select("SELECT leave_date,quantity_days,schedule_version_id,calendar_version_id,zero_reason,leave_part FROM tna.leave_request_day WHERE tenant_id=#{tenantId} AND request_id=#{requestId} ORDER BY leave_date")
    List<RequestDay> requestDays(@Param("tenantId") UUID tenantId,@Param("requestId") UUID requestId);
    @Select("""
        WITH changed AS (
            SELECT d.leave_date,d.schedule_version_id AS original_id,a.schedule_version_id AS current_id
            FROM tna.leave_request_day d
            LEFT JOIN tna.effective_schedule_assignment a ON a.tenant_id=d.tenant_id AND a.employee_id=#{employeeId}
              AND a.valid_from<=d.leave_date AND (a.valid_to IS NULL OR a.valid_to>d.leave_date)
            WHERE d.tenant_id=#{tenantId} AND d.request_id=#{requestId} AND d.leave_date>=#{today}
              AND d.schedule_version_id IS DISTINCT FROM a.schedule_version_id
        ), plans AS (
            SELECT c.leave_date,chosen.side,
              CASE WHEN d.version_id IS NULL THEN '근무 미배정' WHEN NOT d.workday THEN '비근로일'
                   ELSE concat(CASE WHEN cv.work_mode='SELECTIVE' THEN '선택 가능 ' END,d.start_time,'~',d.end_time,
                         CASE WHEN b.times IS NOT NULL THEN ' · 예정 휴게 '||b.times END,
                         CASE WHEN cv.work_mode='SELECTIVE' THEN concat(' · 표준 ',cv.standard_minutes,'분',
                             CASE WHEN cv.core_start IS NOT NULL THEN concat(' · 코어 ',cv.core_start,'~',cv.core_end) END,
                             CASE cv.settlement_period WHEN 'ISO_WEEK' THEN ' · 주 정산' ELSE ' · 월 정산' END) END)
              END AS description
            FROM changed c CROSS JOIN LATERAL (VALUES ('original',c.original_id),('current',c.current_id)) chosen(side,id)
            LEFT JOIN tna.schedule_day d ON d.tenant_id=#{tenantId} AND d.version_id=chosen.id
              AND d.weekday=extract(isodow FROM c.leave_date)
            LEFT JOIN tna.work_group_day gd ON gd.tenant_id=d.tenant_id AND gd.schedule_version_id=d.version_id AND gd.weekday=d.weekday
            LEFT JOIN tna.work_time_code_version cv ON cv.tenant_id=gd.tenant_id AND cv.id=gd.code_version_id
            LEFT JOIN LATERAL (
                SELECT string_agg(concat(start_time,'~',end_time),', ' ORDER BY start_time) AS times
                FROM tna.schedule_break WHERE tenant_id=d.tenant_id AND version_id=d.version_id AND weekday=d.weekday
            ) b ON true
        )
        SELECT o.leave_date,o.description AS original,n.description AS current
        FROM plans o JOIN plans n ON n.leave_date=o.leave_date
        WHERE o.side='original' AND n.side='current' AND o.description<>n.description ORDER BY o.leave_date
        """)
    List<ScheduleChange> scheduleChanges(UUID tenantId, UUID requestId, UUID employeeId, LocalDate today);

    @Insert("INSERT INTO tna.leave_request_day(tenant_id,id,request_id,leave_date,quantity_days,schedule_version_id,calendar_version_id,zero_reason,leave_part) VALUES(#{tenantId},#{id},#{requestId},#{d.leaveDate},#{d.quantityDays},#{d.scheduleVersionId},#{d.calendarVersionId},#{d.zeroReason},#{d.leavePart})")
    int insertDay(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("requestId") UUID requestId,@Param("d") RequestDay day);
    @Select("""
        SELECT EXISTS(SELECT 1 FROM tna.approval_request r JOIN tna.leave_request_day d ON d.tenant_id=r.tenant_id AND d.request_id=r.id
          LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
          WHERE r.tenant_id=#{tenantId} AND r.target_employee_id=#{employeeId} AND r.kind='LEAVE_DAY' AND d.leave_date=#{date}
            AND d.quantity_days>0 AND (#{part}='FULL' OR d.leave_part IN ('FULL',#{part}))
            AND (#{exceptId}::uuid IS NULL OR r.id<>#{exceptId})
            AND(r.status='PENDING' OR (r.status='APPROVED' AND f.effect_status='EFFECTIVE')))
        """)
    boolean overlappingLeave(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("date") LocalDate date,@Param("part") String part,@Param("exceptId") UUID exceptId);
    @Select("SELECT EXISTS(SELECT 1 FROM tna.approval_request WHERE tenant_id=#{tenantId} AND original_request_id=#{id} AND kind IN ('CANCEL_LEAVE','CANCEL_OVERTIME','CANCEL_OUTSIDE_WORK') AND status='PENDING')")
    boolean pendingCancellation(@Param("tenantId") UUID tenantId,@Param("id") UUID id);
    @Select("SELECT EXISTS(SELECT 1 FROM tna.approval_request WHERE tenant_id=#{tenantId} AND target_employee_id=#{employeeId} AND kind='ATTENDANCE_CORRECTION' AND from_date=#{date} AND status='PENDING')")
    boolean pendingCorrection(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("date") LocalDate date);
    @Select("""
        SELECT id FROM tna.approval_request
        WHERE tenant_id=#{tenantId} AND target_employee_id=#{employeeId}
          AND kind='ATTENDANCE_CORRECTION' AND from_date=#{date} AND status='PENDING'
        ORDER BY submitted_at DESC,id LIMIT 1
        """)
    UUID pendingCorrectionId(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("date") LocalDate date);
    @Select("SELECT work_date,base_input_revision,source_fingerprint,in_action,out_action,requested_in_at,requested_out_at,presence_as_work,breaks_confirmed,actual_breaks::text AS actual_breaks,replaces_request_id,before_snapshot::text AS before_snapshot FROM tna.correction_detail WHERE tenant_id=#{tenantId} AND request_id=#{id}")
    CorrectionDetail correction(@Param("tenantId") UUID tenantId,@Param("id") UUID id);
    @Insert("""
        INSERT INTO tna.correction_detail(tenant_id,id,request_id,work_date,base_input_revision,source_fingerprint,in_action,out_action,
            requested_in_at,requested_out_at,presence_as_work,breaks_confirmed,actual_breaks,replaces_request_id,before_snapshot)
        VALUES(#{tenantId},#{id},#{requestId},#{d.workDate},#{d.baseInputRevision},#{d.sourceFingerprint},#{d.inAction},#{d.outAction},
            #{d.requestedInAt},#{d.requestedOutAt},#{d.presenceAsWork},#{d.breaksConfirmed},CAST(#{d.actualBreaks} AS jsonb),#{d.replacesRequestId},CAST(#{d.beforeSnapshot} AS jsonb))
        """)
    int insertCorrection(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("requestId") UUID requestId,@Param("d") CorrectionDetail detail);
    @Select("SELECT id,request_id,employee_id,work_date,effect_kind,effect_status,validated_input_refs::text AS validated_input_refs FROM tna.request_effect WHERE tenant_id=#{tenantId} AND request_id=#{requestId}")
    Effect requestEffect(@Param("tenantId") UUID tenantId,@Param("requestId") UUID requestId);
    @Select("SELECT id,request_id,employee_id,work_date,effect_kind,effect_status,validated_input_refs::text AS validated_input_refs FROM tna.request_effect WHERE tenant_id=#{tenantId} AND employee_id=#{employeeId} AND work_date=#{date} AND effect_kind='CORRECTION' AND effect_status='EFFECTIVE'")
    Effect currentCorrection(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("date") LocalDate date);
    @Insert("""
        INSERT INTO tna.request_effect(tenant_id,id,request_id,employee_id,work_date,effect_kind,effect_status,
          validated_input_refs,reverses_effect_id,supersedes_effect_id,created_by)
        VALUES(#{tenantId},#{id},#{requestId},#{employeeId},#{date},#{kind},'EFFECTIVE',CAST(#{refs} AS jsonb),#{reverses},#{supersedes},#{actorId})
        """)
    int insertEffect(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("requestId") UUID requestId,
        @Param("employeeId") UUID employeeId,@Param("date") LocalDate date,@Param("kind") String kind,@Param("refs") String refs,
        @Param("reverses") UUID reverses,@Param("supersedes") UUID supersedes,@Param("actorId") UUID actorId);
    @Update("UPDATE tna.request_effect SET effect_status=#{status} WHERE tenant_id=#{tenantId} AND id=#{id} AND effect_status='EFFECTIVE'")
    int endEffect(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("status") String status);
    @Select("SELECT event_kind,actor_account_id,from_status,to_status,reason,previous_approver_id,new_approver_id,created_at,step_number FROM tna.approval_event WHERE tenant_id=#{tenantId} AND request_id=#{requestId} ORDER BY created_at,id")
    List<ApprovalHistory> history(@Param("tenantId") UUID tenantId,@Param("requestId") UUID requestId);
    @Insert("INSERT INTO tna.approval_event(tenant_id,id,request_id,event_kind,actor_account_id,from_status,to_status,reason,previous_approver_id,new_approver_id,step_number) VALUES(#{tenantId},#{id},#{requestId},#{kind},#{actorId},#{from},#{to},#{reason},#{previous},#{next},#{step})")
    int insertHistory(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("requestId") UUID requestId,
        @Param("kind") String kind,@Param("actorId") UUID actorId,@Param("from") String from,@Param("to") String to,
        @Param("reason") String reason,@Param("previous") UUID previous,@Param("next") UUID next,@Param("step") Integer step);
    @Insert("INSERT INTO tna.notification(tenant_id,id,recipient_employee_id,event_id,request_id,kind) VALUES(#{tenantId},#{id},#{recipient},#{eventId},#{requestId},#{kind})")
    int insertNotification(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("recipient") UUID recipient,
        @Param("eventId") UUID eventId,@Param("requestId") UUID requestId,@Param("kind") String kind);
    @Update("UPDATE tna.notification SET read_at=CURRENT_TIMESTAMP WHERE tenant_id=#{tenantId} AND recipient_employee_id=#{employeeId} AND request_id=#{requestId} AND read_at IS NULL")
    int readRequestNotifications(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("requestId") UUID requestId);
    @Update("UPDATE tna.notification SET mail_state='SKIPPED',mail_next_at=NULL WHERE tenant_id=#{tenantId} AND recipient_employee_id=#{employeeId} AND request_id=#{requestId} AND mail_state='PENDING'")
    int skipRequestMail(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("requestId") UUID requestId);
    @Select("SELECT id AS assignment_id,version AS assignment_version,approver_employee_id FROM tna.approver_assignment WHERE tenant_id=#{tenantId} AND employee_id=#{employeeId} AND superseded_at IS NULL AND valid_from<=#{today} AND(valid_to IS NULL OR valid_to>#{today})")
    ApproverBinding binding(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("today") LocalDate today);
    @Select("""
        SELECT a.id AS assignment_id,a.version AS assignment_version,a.organization_id,o.active AS organization_active
        FROM tna.employee_assignment a JOIN tna.organization o ON o.tenant_id=a.tenant_id AND o.id=a.organization_id
        WHERE a.tenant_id=#{tenantId} AND a.employee_id=#{employeeId}
          AND a.valid_from<=#{today} AND(a.valid_to IS NULL OR a.valid_to>#{today})
        """)
    RouteOrganization routeOrganization(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("today") LocalDate today);
    @Select("""
        SELECT a.id AS assignment_id,a.version AS assignment_version,a.scope_kind,v.id AS route_version_id,
          r.code AS route_code,v.name AS route_name,v.revision,v.approver_kind,v.employee_id,r.active AS route_active
        FROM tna.approval_route_assignment a
        JOIN tna.approval_route_version v ON v.tenant_id=a.tenant_id AND v.id=a.route_version_id
        JOIN tna.approval_route r ON r.tenant_id=v.tenant_id AND r.id=v.route_id
        WHERE a.tenant_id=#{tenantId} AND a.scope_kind=#{scopeKind}
          AND((#{scopeKind}='EMPLOYEE' AND a.employee_id=#{employeeId})
            OR(#{scopeKind}='ORGANIZATION' AND a.organization_id=#{organizationId}))
          AND a.superseded_at IS NULL AND a.valid_from<=#{today} AND(a.valid_to IS NULL OR a.valid_to>#{today})
        """)
    RouteBinding routeBinding(@Param("tenantId") UUID tenantId,@Param("scopeKind") String scopeKind,
            @Param("employeeId") UUID employeeId,@Param("organizationId") UUID organizationId,@Param("today") LocalDate today);
    @Select("""
        SELECT id,version,employee_id FROM tna.organization_head_assignment
        WHERE tenant_id=#{tenantId} AND organization_id=#{organizationId} AND superseded_at IS NULL
          AND valid_from<=#{today} AND(valid_to IS NULL OR valid_to>#{today})
        """)
    RouteHead routeHead(@Param("tenantId") UUID tenantId,@Param("organizationId") UUID organizationId,@Param("today") LocalDate today);
    @Insert("""
        INSERT INTO tna.approval_route_snapshot(tenant_id,id,request_id,route_version_id,assignment_id,assignment_version,
          organization_id,organization_assignment_id,organization_assignment_version,organization_head_assignment_id,
          organization_head_assignment_version,resolved_approver_employee_id,resolved_at)
        VALUES(#{tenantId},#{id},#{requestId},#{routeVersionId},#{assignmentId},#{assignmentVersion},
          #{organizationId},#{organizationAssignmentId},#{organizationAssignmentVersion},#{headAssignmentId},
          #{headAssignmentVersion},#{approverId},#{at})
        """)
    int insertRouteSnapshot(@Param("tenantId") UUID tenantId,@Param("id") UUID id,@Param("requestId") UUID requestId,
            @Param("routeVersionId") UUID routeVersionId,@Param("assignmentId") UUID assignmentId,
            @Param("assignmentVersion") long assignmentVersion,@Param("organizationId") UUID organizationId,
            @Param("organizationAssignmentId") UUID organizationAssignmentId,@Param("organizationAssignmentVersion") Long organizationAssignmentVersion,
            @Param("headAssignmentId") UUID headAssignmentId,@Param("headAssignmentVersion") Long headAssignmentVersion,
            @Param("approverId") UUID approverId,@Param("at") Instant at);
    @Select("""
        SELECT r.code AS route_code,v.name AS route_name,v.revision,COALESCE(a.scope_kind,'FORM') AS scope_kind,v.approver_kind,
          o.name AS organization_name,e.display_name AS resolved_approver_name,s.resolved_at
        FROM tna.approval_route_snapshot s
        JOIN tna.approval_route_version v ON v.tenant_id=s.tenant_id AND v.id=s.route_version_id
        JOIN tna.approval_route r ON r.tenant_id=v.tenant_id AND r.id=v.route_id
        LEFT JOIN tna.approval_route_assignment a ON a.tenant_id=s.tenant_id AND a.id=s.assignment_id
        JOIN tna.employee e ON e.tenant_id=s.tenant_id AND e.id=s.resolved_approver_employee_id
        LEFT JOIN tna.organization o ON o.tenant_id=s.tenant_id AND o.id=s.organization_id
        WHERE s.tenant_id=#{tenantId} AND s.request_id=#{requestId}
        """)
    RouteSnapshot routeSnapshot(@Param("tenantId") UUID tenantId,@Param("requestId") UUID requestId);
    String ATTENDANCE_POLICY_SELECT="""
        SELECT v.id,v.type_id,t.code,t.system_kind,v.revision,v.effective_from,v.enabled,v.name,
          v.unit,v.pay_kind,v.deduction_rule,v.recognition_rule,v.basis
        FROM tna.attendance_type_version v
        JOIN tna.attendance_type t ON t.tenant_id=v.tenant_id AND t.id=v.type_id
        """;
    @Select(ATTENDANCE_POLICY_SELECT+" WHERE v.tenant_id=#{tenantId} AND v.id=#{id}")
    AttendancePolicy attendancePolicy(@Param("tenantId") UUID tenantId,@Param("id") UUID id);
    @Select(ATTENDANCE_POLICY_SELECT+"""
        WHERE v.tenant_id=#{tenantId} AND t.system_kind=#{systemKind} AND v.effective_from<=#{date}
        ORDER BY v.effective_from DESC,v.revision DESC LIMIT 1
        """)
    AttendancePolicy effectiveAttendancePolicy(@Param("tenantId") UUID tenantId,@Param("systemKind") String systemKind,@Param("date") LocalDate date);
    @Select(ATTENDANCE_POLICY_SELECT+"""
        WHERE v.tenant_id=#{tenantId} AND t.id=#{typeId} AND v.effective_from<=#{date}
        ORDER BY v.effective_from DESC,v.revision DESC LIMIT 1
        """)
    AttendancePolicy effectivePolicyByType(@Param("tenantId") UUID tenantId,@Param("typeId") UUID typeId,@Param("date") LocalDate date);
    @Select("""
        SELECT options.* FROM (
          SELECT DISTINCT ON (t.id) v.id,v.type_id,t.code,t.system_kind,v.revision,v.effective_from,v.enabled,
                 v.name,v.unit,v.pay_kind,v.deduction_rule,v.recognition_rule,v.basis
          FROM tna.attendance_type t
          JOIN tna.attendance_type_version v ON v.tenant_id=t.tenant_id AND v.type_id=t.id
          WHERE t.tenant_id=#{tenantId} AND (t.system_kind='ANNUAL_LEAVE' OR t.system_kind IS NULL)
            AND v.effective_from<=#{date}
          ORDER BY t.id,v.effective_from DESC,v.revision DESC
        ) options WHERE options.enabled ORDER BY (options.system_kind IS NULL),options.code,options.type_id
        """)
    List<AttendancePolicy> effectiveLeavePolicies(@Param("tenantId") UUID tenantId,@Param("date") LocalDate date);
    @Select("""
        SELECT EXISTS(SELECT 1 FROM tna.attendance_type_version
          WHERE tenant_id=#{tenantId} AND type_id=#{typeId} AND effective_from>#{from} AND effective_from<=#{to})
        """)
    boolean attendancePolicyBoundary(@Param("tenantId") UUID tenantId,@Param("typeId") UUID typeId,
            @Param("from") LocalDate from,@Param("to") LocalDate to);
    @Insert("""
        INSERT INTO tna.day_input_revision(tenant_id,employee_id,work_date,input_revision,review_revision,recalculation_required)
        VALUES(#{tenantId},#{employeeId},#{date},#{factDelta},1,true)
        ON CONFLICT(tenant_id,employee_id,work_date) DO UPDATE SET
          input_revision=day_input_revision.input_revision+#{factDelta},review_revision=day_input_revision.review_revision+1,recalculation_required=true
        WHERE day_input_revision.tenant_id=#{tenantId}
        """)
    int reviseDay(@Param("tenantId") UUID tenantId,@Param("employeeId") UUID employeeId,@Param("date") LocalDate date,@Param("factDelta") int factDelta);
    @Select("SELECT employee_id::text FROM tna.tenant_account WHERE tenant_id=#{tenantId} AND id=#{accountId}")
    String authorEmployee(@Param("tenantId") UUID tenantId,@Param("accountId") UUID accountId);
    record ApproverBinding(UUID assignmentId,long assignmentVersion,UUID approverEmployeeId) { }
    record RouteOrganization(UUID assignmentId,long assignmentVersion,UUID organizationId,boolean organizationActive) { }
    record RouteBinding(UUID assignmentId,long assignmentVersion,String scopeKind,UUID routeVersionId,String routeCode,
            String routeName,long revision,String approverKind,UUID employeeId,boolean routeActive) { }
    record RouteHead(UUID id,long version,UUID employeeId) { }
    @Select("""
        SELECT work_date,start_time,end_time,requested_minutes,schedule_version_id,code_version_id,calendar_version_id,basis_token
        FROM tna.overtime_request_detail WHERE tenant_id=#{tenant} AND request_id=#{id}
        """)
    OvertimeDetail overtime(UUID tenant,UUID id);

    @Insert("""
        INSERT INTO tna.overtime_request_detail(tenant_id,request_id,work_date,start_time,end_time,requested_minutes,
            schedule_version_id,code_version_id,calendar_version_id,basis_token)
        VALUES(#{tenant},#{id},#{d.workDate},#{d.startTime},#{d.endTime},#{d.requestedMinutes},#{d.scheduleVersionId},
            #{d.codeVersionId},#{d.calendarVersionId},#{d.basisToken})
        """)
    int insertOvertime(UUID tenant,UUID id,OvertimeDetail d);

    @Select("""
        SELECT COALESCE(sum(d.requested_minutes),0)::int FROM tna.approval_request r
        JOIN tna.overtime_request_detail d ON d.tenant_id=r.tenant_id AND d.request_id=r.id
        LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id AND f.effect_kind='OVERTIME'
        WHERE r.tenant_id=#{tenantId} AND r.target_employee_id=#{employeeId} AND r.kind='OVERTIME'
          AND d.work_date BETWEEN #{weekStart} AND #{weekEnd}
          AND (r.status='PENDING' OR (r.status='APPROVED' AND f.effect_status='EFFECTIVE'))""")
    int weeklyOvertimeMinutes(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId,
            @Param("weekStart") LocalDate weekStart, @Param("weekEnd") LocalDate weekEnd);
    @Select("""
        SELECT EXISTS(SELECT 1 FROM tna.approval_request r
            JOIN tna.overtime_request_detail d ON d.tenant_id=r.tenant_id AND d.request_id=r.id
            LEFT JOIN tna.request_effect e ON e.tenant_id=r.tenant_id AND e.request_id=r.id
            WHERE r.tenant_id=#{tenant} AND r.target_employee_id=#{employee} AND r.kind='OVERTIME'
              AND r.from_date=#{date} AND d.start_time<#{end} AND #{start}<d.end_time
              AND (r.status='PENDING' OR e.effect_status='EFFECTIVE'))
        """)
    boolean overlappingOvertime(UUID tenant,UUID employee,LocalDate date,java.time.LocalTime start,java.time.LocalTime end);

    @Select("""
        SELECT EXISTS(SELECT 1 FROM tna.approval_request r
          LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
          WHERE r.tenant_id=#{tenant} AND r.target_employee_id=#{employee} AND r.kind='OUTSIDE_WORK'
            AND r.from_date<=#{to} AND r.to_date>=#{from} AND (CAST(#{exceptId} AS uuid) IS NULL OR r.id<>#{exceptId})
            AND (r.status='PENDING' OR (r.status='APPROVED' AND f.effect_status='EFFECTIVE')))
        """)
    boolean overlappingOutsideWork(UUID tenant,UUID employee,LocalDate from,LocalDate to,UUID exceptId);

    @Select("""
        SELECT EXISTS(SELECT 1 FROM tna.approval_request r
          JOIN tna.leave_request_day d ON d.tenant_id=r.tenant_id AND d.request_id=r.id
          LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
          WHERE r.tenant_id=#{tenant} AND r.target_employee_id=#{employee} AND r.kind='LEAVE_DAY'
            AND d.leave_date BETWEEN #{from} AND #{to} AND d.quantity_days>0 AND coalesce(d.leave_part,'FULL')='FULL'
            AND (r.status='PENDING' OR (r.status='APPROVED' AND f.effect_status='EFFECTIVE')))
        """)
    boolean overlappingFullDayLeave(UUID tenant,UUID employee,LocalDate from,LocalDate to);

    @Select("""
        SELECT coalesce(l.leave_date,l.effective_on) AS date, sum(l.signed_quantity_days) AS days
        FROM tna.leave_ledger l
        WHERE l.tenant_id=#{tenant} AND l.bucket_id=#{bucket}
            AND EXISTS (SELECT 1 FROM tna.leave_monthly_review m WHERE m.tenant_id=l.tenant_id AND m.bucket_id=l.bucket_id)
        GROUP BY coalesce(l.leave_date,l.effective_on) ORDER BY date
        """)
    List<EmploymentAccrualData.BalanceMovement> monthlyBalanceMovements(@Param("tenant") UUID tenant, @Param("bucket") UUID bucket);

    record IncludedCredit(BigDecimal originalDays, BigDecimal adjustedDays, BigDecimal linkedDays) { }
    @Select("""
        SELECT coalesce(sum(l.signed_quantity_days) FILTER (WHERE l.entry_kind IN ('OPENING','GRANT')
                   AND l.signed_quantity_days>0),0) AS original_days,
               coalesce(sum(l.signed_quantity_days) FILTER (WHERE l.entry_kind='ADJUSTMENT'),0) AS adjusted_days,
               links.days AS linked_days
        FROM (SELECT count(*) AS days FROM tna.leave_monthly_review
              WHERE tenant_id=#{tenant} AND employee_id=#{employee} AND included_bucket_id=#{bucket}
              HAVING count(*)>0) links
        LEFT JOIN tna.leave_ledger l ON l.tenant_id=#{tenant} AND l.employee_id=#{employee} AND l.bucket_id=#{bucket}
        GROUP BY links.days
        """)
    IncludedCredit includedCredit(UUID tenant, UUID employee, UUID bucket);

    record Effect(UUID id,UUID requestId,UUID employeeId,LocalDate workDate,String effectKind,String effectStatus,String validatedInputRefs) { }
}
