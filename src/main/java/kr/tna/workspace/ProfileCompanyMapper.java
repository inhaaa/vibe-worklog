package kr.tna.workspace;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.worktime.MonthEndReviewMapper;
import kr.tna.workspace.ProfileCompanyData.*;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ProfileCompanyMapper {
    @Select("SELECT pg_advisory_xact_lock_shared(hashtextextended(CAST(#{tenantId} AS text),0))")
    Object lock(@Param("tenantId") UUID tenantId);

    @Select("""
            SELECT e.employee_no,e.display_name AS employee_name,r.display_name AS company_name,a.email,
              e.joined_on,e.left_on,o.name AS organization_name,t.name AS schedule_name,p.display_name AS approver_name,
              COALESCE(p.active AND p.joined_on<=#{today} AND (p.left_on IS NULL OR p.left_on>=#{today})
                AND EXISTS(SELECT 1 FROM tna.tenant_account pa JOIN tna.role_grant g
                  ON g.tenant_id=pa.tenant_id AND g.account_id=pa.id
                  WHERE pa.tenant_id=e.tenant_id AND pa.employee_id=p.id AND pa.active AND pa.credential_set
                    AND g.role='APPROVER' AND g.active),false) AS approver_eligible,
              he.display_name AS organization_head_name,
              COALESCE(o.active AND he.active AND he.joined_on<=#{today}
                AND (he.left_on IS NULL OR he.left_on>=#{today}),false) AS organization_head_eligible,
              COALESCE(o.active AND he.active AND he.joined_on<=#{today} AND (he.left_on IS NULL OR he.left_on>=#{today})
                AND EXISTS(SELECT 1 FROM tna.tenant_account ha JOIN tna.role_grant hg
                  ON hg.tenant_id=ha.tenant_id AND hg.account_id=ha.id
                  WHERE ha.tenant_id=e.tenant_id AND ha.employee_id=he.id AND ha.active AND ha.credential_set
                    AND hg.role='APPROVER' AND hg.active),false) AS organization_head_approver_eligible
            FROM tna.employee e
            JOIN tna.tenant_account a ON a.tenant_id=e.tenant_id AND a.employee_id=e.id
            JOIN platform.tenant_registry r ON r.id=e.tenant_id
            LEFT JOIN tna.employee_assignment ea ON ea.tenant_id=e.tenant_id AND ea.employee_id=e.id
              AND ea.valid_from<=#{today} AND (ea.valid_to IS NULL OR ea.valid_to>#{today})
            LEFT JOIN tna.organization o ON o.tenant_id=ea.tenant_id AND o.id=ea.organization_id
            LEFT JOIN tna.organization_head_assignment oh ON oh.tenant_id=o.tenant_id AND oh.organization_id=o.id
              AND oh.superseded_at IS NULL AND oh.valid_from<=#{today} AND (oh.valid_to IS NULL OR oh.valid_to>#{today})
            LEFT JOIN tna.employee he ON he.tenant_id=oh.tenant_id AND he.id=oh.employee_id
            LEFT JOIN tna.effective_schedule_assignment sa ON sa.tenant_id=e.tenant_id AND sa.employee_id=e.id
              AND sa.valid_from<=#{today} AND (sa.valid_to IS NULL OR sa.valid_to>#{today})
            LEFT JOIN tna.schedule_version sv ON sv.tenant_id=sa.tenant_id AND sv.id=sa.schedule_version_id
            LEFT JOIN tna.schedule_template t ON t.tenant_id=sv.tenant_id AND t.id=sv.template_id
            LEFT JOIN tna.approver_assignment ap ON ap.tenant_id=e.tenant_id AND ap.employee_id=e.id
              AND ap.superseded_at IS NULL AND ap.valid_from<=#{today} AND (ap.valid_to IS NULL OR ap.valid_to>#{today})
            LEFT JOIN tna.employee p ON p.tenant_id=ap.tenant_id AND p.id=ap.approver_employee_id
            WHERE e.tenant_id=#{tenantId} AND e.id=#{employeeId} AND a.id=#{accountId}
            """)
    ProfileRow profile(@Param("tenantId") UUID tenantId, @Param("accountId") UUID accountId,
            @Param("employeeId") UUID employeeId, @Param("today") LocalDate today);

    @Select("SELECT role FROM tna.role_grant WHERE tenant_id=#{tenantId} AND account_id=#{accountId} AND active ORDER BY role")
    List<String> roles(@Param("tenantId") UUID tenantId, @Param("accountId") UUID accountId);

    @Select("SELECT id,code,name FROM tna.organization WHERE tenant_id=#{tenantId} ORDER BY code,id")
    List<OrganizationItem> organizations(@Param("tenantId") UUID tenantId);

    @Select("SELECT EXISTS(SELECT 1 FROM tna.organization WHERE tenant_id=#{tenantId} AND id=#{id})")
    boolean organizationExists(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    String EMPLOYEE_SELECT = """
            SELECT e.id,e.employee_no,e.display_name AS employee_name,o.name AS organization_name,
                CASE WHEN e.left_on<#{today} THEN 'LEFT' WHEN NOT e.active THEN 'INACTIVE'
                     WHEN e.joined_on>#{today} THEN 'PRE_JOINING'
                     ELSE coalesce(s.employment_status,'UNKNOWN') END AS employment_status
            FROM tna.employee e
            LEFT JOIN tna.employee_assignment ea ON ea.tenant_id=e.tenant_id AND ea.employee_id=e.id
              AND ea.valid_from<=#{today} AND (ea.valid_to IS NULL OR ea.valid_to>#{today})
            LEFT JOIN tna.organization o ON o.tenant_id=ea.tenant_id AND o.id=ea.organization_id
            LEFT JOIN LATERAL (
                SELECT h.employment_status FROM tna.employee_employment_status h
                WHERE h.tenant_id=e.tenant_id AND h.employee_id=e.id AND h.effective_from<=#{today}
                ORDER BY h.effective_from DESC,h.revision DESC LIMIT 1
            ) s ON true
            WHERE e.tenant_id=#{tenantId} AND NOT e.appointment_cancelled
              AND (#{organizationId}::uuid IS NULL OR ea.organization_id=#{organizationId})
            """;

    @Select(EMPLOYEE_SELECT + """
              AND (#{query}='' OR strpos(lower(e.employee_no),lower(#{query}))>0
                   OR strpos(lower(e.display_name),lower(#{query}))>0)
            ORDER BY e.employee_no,e.id LIMIT 51 OFFSET #{offset}
            """)
    List<EmployeeRow> employees(@Param("tenantId") UUID tenantId, @Param("today") LocalDate today,
            @Param("organizationId") UUID organizationId, @Param("query") String query, @Param("offset") int offset);

    @Select(EMPLOYEE_SELECT + """
              AND e.joined_on<=#{today} AND (e.left_on IS NULL OR e.left_on>=#{today})
              AND (#{query}='' OR strpos(lower(e.employee_no),lower(#{query}))>0
                   OR strpos(lower(e.display_name),lower(#{query}))>0)
            ORDER BY e.employee_no,e.id LIMIT 51 OFFSET #{offset}
            """)
    List<EmployeeRow> dailyEmployees(@Param("tenantId") UUID tenantId, @Param("today") LocalDate date,
            @Param("organizationId") UUID organizationId, @Param("query") String query, @Param("offset") int offset);

    @Select(EMPLOYEE_SELECT + " AND e.id=#{employeeId}")
    EmployeeRow employee(@Param("tenantId") UUID tenantId, @Param("today") LocalDate today,
            @Param("organizationId") UUID organizationId, @Param("employeeId") UUID employeeId);

    @Select("""
            SELECT e.id AS employee_id,e.employee_no,e.display_name AS employee_name,o.name AS organization_name,
              recent.id AS recent_request_id,recent.status AS recent_request_state,eff.request_id AS effective_request_id,
              source.work_date
            FROM (
              SELECT employee_id,assigned_work_date AS work_date
              FROM tna.attendance_event
              WHERE tenant_id=#{tenantId} AND assigned_work_date BETWEEN #{from} AND #{to}
              GROUP BY employee_id,assigned_work_date HAVING COUNT(*)=1 AND bool_and(event_kind='IN')
            ) source
            JOIN tna.employee e ON e.tenant_id=#{tenantId} AND e.id=source.employee_id AND NOT e.appointment_cancelled
              AND e.joined_on<=source.work_date AND (e.left_on IS NULL OR e.left_on>=source.work_date)
            LEFT JOIN tna.employee_assignment ea ON ea.tenant_id=e.tenant_id AND ea.employee_id=e.id
              AND ea.valid_from<=source.work_date AND (ea.valid_to IS NULL OR ea.valid_to>source.work_date)
            LEFT JOIN tna.organization o ON o.tenant_id=ea.tenant_id AND o.id=ea.organization_id
            LEFT JOIN tna.request_effect eff ON eff.tenant_id=e.tenant_id AND eff.employee_id=e.id
              AND eff.work_date=source.work_date AND eff.effect_kind='CORRECTION' AND eff.effect_status='EFFECTIVE'
            LEFT JOIN LATERAL (
              SELECT r.id,r.status FROM tna.approval_request r
              WHERE r.tenant_id=e.tenant_id AND r.target_employee_id=e.id
                AND r.kind='ATTENDANCE_CORRECTION' AND r.from_date=source.work_date
              ORDER BY (r.status='PENDING') DESC,r.submitted_at DESC,r.id LIMIT 1
            ) recent ON true
            WHERE (#{organizationId}::uuid IS NULL OR ea.organization_id=#{organizationId})
              AND (#{query}='' OR strpos(lower(e.employee_no),lower(#{query}))>0
                   OR strpos(lower(e.display_name),lower(#{query}))>0)
            ORDER BY source.work_date DESC,e.employee_no,e.id
            """)
    List<CheckoutCandidate> checkoutCandidates(@Param("tenantId") UUID tenantId,
            @Param("from") LocalDate from, @Param("to") LocalDate to,
            @Param("organizationId") UUID organizationId, @Param("query") String query);

    @Select("""
            SELECT r.id,e.employee_no,e.display_name AS employee_name,o.name AS organization_name,r.kind,r.status,
              r.from_date,r.to_date,
              COALESCE(days.quantity_days,0) AS quantity_days,
              COALESCE(f.effect_status,'NONE') AS effect_status,r.submitted_at,
              CASE WHEN r.kind IN ('LEAVE_DAY','CANCEL_LEAVE') THEN COALESCE(days.leave_part,'FULL') END AS leave_part,
              CASE WHEN lv.recognition_rule='COMPANY_LEAVE' THEN lv.name END AS company_leave_name
            FROM tna.approval_request r
            LEFT JOIN tna.attendance_type_version lv ON lv.tenant_id=r.tenant_id AND lv.id=r.attendance_type_version_id
            LEFT JOIN LATERAL (
              SELECT sum(d.quantity_days) AS quantity_days, min(d.leave_part) AS leave_part FROM tna.leave_request_day d
              WHERE d.tenant_id=r.tenant_id AND d.request_id=COALESCE(r.original_request_id,r.id)
                AND d.leave_date>=#{from} AND d.leave_date<=#{to}
            ) days ON true
            JOIN tna.employee e ON e.tenant_id=r.tenant_id AND e.id=r.target_employee_id
            LEFT JOIN tna.employee_assignment ea ON ea.tenant_id=e.tenant_id AND ea.employee_id=e.id
              AND ea.valid_from<=#{today} AND (ea.valid_to IS NULL OR ea.valid_to>#{today})
            LEFT JOIN tna.organization o ON o.tenant_id=ea.tenant_id AND o.id=ea.organization_id
            LEFT JOIN tna.request_effect f ON f.tenant_id=r.tenant_id AND f.request_id=r.id
            WHERE r.tenant_id=#{tenantId} AND r.from_date<=#{to} AND r.to_date>=#{from}
              AND (#{organizationId}::uuid IS NULL OR ea.organization_id=#{organizationId})
              AND (#{status}='' OR r.status=#{status})
              AND (#{scope}='' OR (#{scope}='LEAVE' AND r.kind IN ('LEAVE_DAY','CANCEL_LEAVE'))
                               OR (#{scope}='CORRECTION' AND r.kind='ATTENDANCE_CORRECTION'))
            ORDER BY r.submitted_at DESC,r.id LIMIT 51 OFFSET #{offset}
            """)
    List<CompanyRequest> requests(@Param("tenantId") UUID tenantId, @Param("today") LocalDate today,
            @Param("organizationId") UUID organizationId, @Param("status") String status,
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("offset") int offset, @Param("scope") String scope);

    /** 직원·날짜별 최신 결과 중 입력·검토 개정이 현재인 지각·조퇴·결근. 오래된 결과는 세지 않는다. */
    String CURRENT_EXCEPTIONS = """
            WITH latest AS (
              SELECT r.employee_id, r.work_date, r.late_millis, r.early_leave_millis, r.absence
              FROM (SELECT DISTINCT ON (employee_id, work_date) employee_id, work_date, input_revision, review_revision,
                      late_millis, early_leave_millis, absence
                    FROM tna.day_result WHERE tenant_id=#{tenantId} AND work_date>=#{from} AND work_date<#{to}
                    ORDER BY employee_id, work_date, result_revision DESC) r
              JOIN tna.employee e ON e.tenant_id=#{tenantId} AND e.id=r.employee_id AND NOT e.appointment_cancelled
              LEFT JOIN tna.day_input_revision rev ON rev.tenant_id=#{tenantId} AND rev.employee_id=r.employee_id
                AND rev.work_date=r.work_date
              WHERE r.input_revision=COALESCE(rev.input_revision,0) AND r.review_revision=COALESCE(rev.review_revision,0)
                AND (r.late_millis>0 OR r.early_leave_millis>0 OR r.absence IS NOT NULL))
            """;

    /** 실근로 48시간 이상인 주를 먼저 고르고, 그 주의 미계산 근무일도 확인 전 일수에 더한다. */
    @Select("""
            WITH latest AS (
              SELECT r.employee_id, r.work_date, r.actual_work_millis, r.approved_overtime_millis,
                (r.input_revision=COALESCE(rev.input_revision,0) AND r.review_revision=COALESCE(rev.review_revision,0)) AS is_current
              FROM (SELECT DISTINCT ON (employee_id, work_date) employee_id, work_date, input_revision, review_revision,
                      actual_work_millis, approved_overtime_millis
                    FROM tna.day_result WHERE tenant_id=#{tenantId} AND work_date>=#{from} AND work_date<#{to}
                    ORDER BY employee_id, work_date, result_revision DESC) r
              LEFT JOIN tna.day_input_revision rev ON rev.tenant_id=#{tenantId} AND rev.employee_id=r.employee_id
                AND rev.work_date=r.work_date
            ), weeks AS (
              SELECT l.employee_id, e.employee_no, e.display_name AS employee_name, e.joined_on, e.left_on,
                date_trunc('week', l.work_date)::date AS week_start,
                COALESCE(sum(l.actual_work_millis) FILTER (WHERE l.is_current),0)::bigint AS actual_millis,
                COALESCE(sum(l.approved_overtime_millis) FILTER (WHERE l.is_current),0)::bigint AS approved_overtime_millis,
                (count(*) FILTER (WHERE NOT l.is_current OR l.actual_work_millis IS NULL))::int AS unknown_days
              FROM latest l JOIN tna.employee e ON e.tenant_id=#{tenantId} AND e.id=l.employee_id AND NOT e.appointment_cancelled
              GROUP BY l.employee_id, e.employee_no, e.display_name, e.joined_on, e.left_on, week_start
              HAVING COALESCE(sum(l.actual_work_millis) FILTER (WHERE l.is_current),0) BETWEEN #{minMillis} AND #{maxMillis}
              ORDER BY actual_millis DESC, e.employee_no, week_start
              LIMIT 1001
            )
            SELECT w.employee_id, w.employee_no, w.employee_name, w.week_start, w.actual_millis, w.approved_overtime_millis,
              w.unknown_days + (
                SELECT count(*)::int
                FROM generate_series(0,6) AS offset_days(n)
                CROSS JOIN LATERAL (SELECT w.employee_id, w.week_start+offset_days.n AS work_date) d
                LEFT JOIN tna.calendar_effective_day cal ON cal.tenant_id=#{tenantId} AND cal.work_date=d.work_date
                LEFT JOIN LATERAL (
                  SELECT EXISTS (
                    SELECT 1 FROM (VALUES (c.in_action,'IN'), (c.out_action,'OUT')) event_change(action,kind)
                    WHERE event_change.action='SET' OR (event_change.action='KEEP' AND
                      COALESCE(NULLIF(c.before_snapshot->'effectiveEvents','null'::jsonb),c.before_snapshot->'events')
                        @> jsonb_build_array(jsonb_build_object('kind',event_change.kind)))
                  ) AS has_events
            """ + MonthEndReviewMapper.SAME_DAY_EFFECTIVE_CORRECTION + """
                  LIMIT 1
                ) correction ON true
                WHERE d.work_date<#{today} AND d.work_date>=w.joined_on
                  AND (w.left_on IS NULL OR d.work_date<=w.left_on)
                  AND NOT EXISTS (
                    SELECT 1 FROM tna.day_result r
                    WHERE r.tenant_id=#{tenantId} AND r.employee_id=d.employee_id AND r.work_date=d.work_date
                  )
                  AND (
                    COALESCE(correction.has_events, EXISTS (
                      SELECT 1 FROM tna.attendance_event event
                      WHERE event.tenant_id=#{tenantId} AND event.employee_id=d.employee_id AND event.assigned_work_date=d.work_date
                    ))
                    OR EXISTS (
                      SELECT 1 FROM tna.approval_request p
                      WHERE p.tenant_id=#{tenantId} AND p.target_employee_id=d.employee_id
                        AND p.kind='ATTENDANCE_CORRECTION' AND p.from_date=d.work_date AND p.status='PENDING'
                    )
                    OR (COALESCE(cal.kind,'WORKDAY')='WORKDAY' AND EXISTS (
                      SELECT 1 FROM tna.effective_schedule_assignment a
                      JOIN tna.schedule_version v ON v.tenant_id=a.tenant_id AND v.id=a.schedule_version_id
                      JOIN tna.schedule_day s ON s.tenant_id=v.tenant_id AND s.version_id=v.id
                        AND s.weekday=extract(isodow FROM d.work_date) AND s.workday
                      WHERE a.tenant_id=#{tenantId} AND a.employee_id=d.employee_id AND v.valid_from<=d.work_date
                        AND a.valid_from<=d.work_date AND (a.valid_to IS NULL OR a.valid_to>d.work_date)
                    ) AND COALESCE((SELECT sum(ld.quantity_days)
            """ + MonthEndReviewMapper.SAME_DAY_APPROVED_LEAVE + """
                    ),0)<1)
                  )
              ) AS unknown_days
            FROM weeks w
            ORDER BY w.actual_millis DESC, w.employee_no, w.week_start
            """)
    List<WeeklyHoursQueries.Found> weeklyHours(@Param("tenantId") UUID tenantId, @Param("from") LocalDate from,
            @Param("to") LocalDate to, @Param("today") LocalDate today,
            @Param("minMillis") long minMillis, @Param("maxMillis") long maxMillis);

    @Select(CURRENT_EXCEPTIONS + """
            SELECT count(*) FILTER (WHERE late_millis>0)::int AS late,
              count(*) FILTER (WHERE early_leave_millis>0)::int AS early_leave,
              count(*) FILTER (WHERE absence IS NOT NULL)::int AS absent
            FROM latest
            """)
    AttendanceExceptionQueries.Counts attendanceExceptionCounts(@Param("tenantId") UUID tenantId,
            @Param("from") LocalDate from, @Param("to") LocalDate to);

    // ponytail: 한 달 최대 1000행(1001행째로 잘림 여부만 판단), 페이지 없음. 넘으면 페이지를 추가한다.
    @Select(CURRENT_EXCEPTIONS + """
            SELECT l.employee_id, e.employee_no, e.display_name AS employee_name, l.work_date,
              l.late_millis, l.early_leave_millis, l.absence
            FROM latest l JOIN tna.employee e ON e.tenant_id=#{tenantId} AND e.id=l.employee_id
            WHERE #{kind}='ALL' OR (#{kind}='LATE' AND l.late_millis>0)
              OR (#{kind}='EARLY_LEAVE' AND l.early_leave_millis>0) OR (#{kind}='ABSENT' AND l.absence IS NOT NULL)
            ORDER BY l.work_date DESC, e.employee_no
            LIMIT 1001
            """)
    List<AttendanceExceptionQueries.Result> attendanceExceptions(@Param("tenantId") UUID tenantId,
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("kind") String kind);
}
