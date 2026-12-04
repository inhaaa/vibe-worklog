package kr.tna.org;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.org.OrgData.Employee;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
interface AppointmentMapper {
    record StoredPolicy(String code, String fields, long version) { }

    record CodeType(String code, String label) { }
    record Confirmation(UUID employeeId, LocalDate effectiveOn, String beforeState, String afterState) { }

    String REVISION = "(e.after_state #>> '{rollback,sequence}')::bigint";
    String CONFIRMATIONS = "tenant_id=#{tenant} AND action='EMPLOYEE_APPOINTMENT_CONFIRM' AND target_kind='EMPLOYEE' ";
    String ACTIVE_CONFIRMATION = """
            AND NOT EXISTS (SELECT 1 FROM tna.org_audit_event cancelled
                WHERE cancelled.tenant_id=e.tenant_id AND cancelled.target_id=e.id
                    AND cancelled.action='EMPLOYEE_APPOINTMENT_CANCEL' AND cancelled.target_kind='EMPLOYEE_APPOINTMENT')
            """;

    @Select("SELECT id FROM tna.common_code_group WHERE tenant_id=#{tenant} AND code='APPOINTMENT_TYPE' AND active")
    UUID codeGroup(UUID tenant);

    @Select("""
            SELECT c.code,c.name AS label FROM tna.common_code_group g
            JOIN tna.common_code c ON c.tenant_id=g.tenant_id AND c.group_id=g.id
            WHERE g.tenant_id=#{tenant} AND g.code='APPOINTMENT_TYPE' AND g.active AND c.active
            ORDER BY c.sort_order,c.code
            """)
    List<CodeType> activeTypes(UUID tenant);

    @Select("SELECT code,fields::text,version FROM tna.appointment_type_policy WHERE tenant_id=#{tenant}")
    List<StoredPolicy> policies(UUID tenant);

    @Select("SELECT code,fields::text,version FROM tna.appointment_type_policy WHERE tenant_id=#{tenant} AND code=#{code}")
    StoredPolicy policy(UUID tenant, String code);

    @Insert("""
            INSERT INTO tna.appointment_type_policy(tenant_id,code,fields,version,updated_by)
            VALUES(#{tenant},#{code},CAST(#{fields} AS jsonb),#{previous}+1,#{actor})
            ON CONFLICT(tenant_id,code) DO UPDATE SET fields=excluded.fields,version=excluded.version,updated_by=excluded.updated_by
            WHERE tna.appointment_type_policy.version=#{previous}
            """)
    int savePolicy(UUID tenant, String code, String fields, long previous, UUID actor);

    @Select("""
            SELECT e.id,e.employee_no,e.display_name,e.joined_on,e.left_on,e.active,e.version
            FROM tna.employee e WHERE e.tenant_id=#{tenant} AND e.active
              AND e.joined_on<=#{today} AND (e.left_on IS NULL OR e.left_on>=#{today})
              AND (#{query}='' OR strpos(lower(e.display_name),lower(#{query}))>0
                   OR strpos(lower(e.employee_no),lower(#{query}))>0)
            ORDER BY e.employee_no,e.id LIMIT 50
            """)
    List<Employee> employees(UUID tenant, LocalDate today, String query);

    @Select("""
            WITH recent AS (
                SELECT e.* FROM tna.org_audit_event e WHERE
            """ + CONFIRMATIONS + """
                ORDER BY e.occurred_at DESC,e.id DESC LIMIT 50
            )
            SELECT a.id, a.after_state->>'employeeName' AS employee_name, a.after_state->>'type' AS type,
                   CAST(a.after_state->>'effectiveOn' AS date) AS effective_on,
                   CASE WHEN a.after_state->>'noteProvided'='false' THEN NULL ELSE a.reason END AS reason,
                   a.after_state->>'organizationName' AS organization_name, a.after_state->>'gradeName' AS grade_name,
                   a.after_state->>'positionName' AS position_name, a.after_state->>'jobName' AS job_name,
                   c.id IS NOT NULL AS cancelled,
                   CASE WHEN c.after_state->>'noteProvided'='true' THEN c.reason END AS cancellation_reason,
                   c.id IS NULL AND (a.after_state #>> '{rollback,sequence}') IS NOT NULL
                       AND CAST(a.after_state->>'effectiveOn' AS date)>=#{today}
                       AND NOT EXISTS (SELECT 1 FROM tna.org_audit_event e WHERE
            """ + CONFIRMATIONS + ACTIVE_CONFIRMATION + " AND e.target_id=a.target_id AND " + REVISION + """
                           >(a.after_state #>> '{rollback,sequence}')::bigint) AS cancel_allowed
            FROM recent a LEFT JOIN tna.org_audit_event c ON c.tenant_id=a.tenant_id AND c.target_id=a.id
              AND c.action='EMPLOYEE_APPOINTMENT_CANCEL' AND c.target_kind='EMPLOYEE_APPOINTMENT'
            ORDER BY a.occurred_at DESC,a.id DESC
            """)
    List<EmployeeAppointmentService.Confirmed> confirmed(UUID tenant, LocalDate today);

    @Select("SELECT count(*)+1 FROM tna.org_audit_event WHERE " + CONFIRMATIONS + " AND target_id=#{employee}")
    long nextConfirmationSequence(UUID tenant, UUID employee);

    @Select("""
            SELECT target_id AS employee_id,CAST(after_state->>'effectiveOn' AS date) AS effective_on,
                before_state::text AS before_state,after_state::text AS after_state FROM tna.org_audit_event WHERE
            """ + CONFIRMATIONS + " AND id=#{appointment}")
    Confirmation confirmation(UUID tenant, UUID appointment);

    @Select("SELECT e.id FROM tna.org_audit_event e WHERE " + CONFIRMATIONS + ACTIVE_CONFIRMATION + " AND e.target_id=#{employee} ORDER BY "
            + REVISION + " DESC NULLS LAST,e.occurred_at DESC,e.id DESC LIMIT 1")
    UUID latestConfirmation(UUID tenant, UUID employee);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM tna.org_audit_event WHERE tenant_id=#{tenant} AND target_id=#{appointment}
              AND action='EMPLOYEE_APPOINTMENT_CANCEL' AND target_kind='EMPLOYEE_APPOINTMENT')
            """)
    boolean cancelled(UUID tenant, UUID appointment);

    @Select("SELECT id FROM tna.employee WHERE tenant_id=#{tenant} AND id=#{employee} FOR UPDATE")
    UUID lockEmployee(UUID tenant, UUID employee);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM tna.attendance_event AS x WHERE x.tenant_id=#{tenant} AND x.employee_id=#{employee}
                        AND coalesce(x.assigned_work_date,(x.occurred_at AT TIME ZONE 'Asia/Seoul')::date)>=#{effectiveOn})
                OR EXISTS(SELECT 1 FROM tna.day_input_revision AS x WHERE x.tenant_id=#{tenant} AND x.employee_id=#{employee}
                        AND x.work_date>=#{effectiveOn})
                OR EXISTS(SELECT 1 FROM tna.calculation_run AS x WHERE x.tenant_id=#{tenant} AND x.employee_id=#{employee}
                        AND x.expanded_to>=#{effectiveOn} AND x.status<>'FAILED')
                OR EXISTS(SELECT 1 FROM tna.approval_request AS x WHERE x.tenant_id=#{tenant} AND x.target_employee_id=#{employee}
                        AND x.to_date>=#{effectiveOn} AND x.status IN ('PENDING','APPROVED'))
                OR EXISTS(SELECT 1 FROM tna.approval_route_snapshot AS x WHERE x.tenant_id=#{tenant}
                        AND x.organization_assignment_id=#{assignmentId})
                OR EXISTS(SELECT 1 FROM tna.organization_head_assignment AS x JOIN tna.employee_assignment AS a
                        ON a.tenant_id=x.tenant_id AND a.organization_id=x.organization_id AND a.id=#{assignmentId}
                        WHERE x.tenant_id=#{tenant} AND x.employee_id=#{employee} AND x.superseded_at IS NULL
                          AND (x.valid_to IS NULL OR x.valid_to>#{effectiveOn}))
                OR EXISTS(SELECT 1 FROM tna.attendance_month_export_row AS x JOIN tna.attendance_month_closure AS c
                        ON c.tenant_id=x.tenant_id AND c.id=x.closure_id WHERE x.tenant_id=#{tenant}
                        AND x.employee_id=#{employee} AND c.month_start+INTERVAL '1 month'>#{effectiveOn})
            """)
    boolean hasDownstreamWork(UUID tenant, UUID employee, LocalDate effectiveOn, UUID assignmentId);
}
