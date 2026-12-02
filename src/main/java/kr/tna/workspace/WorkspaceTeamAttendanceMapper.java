package kr.tna.workspace;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkspaceTeamAttendanceMapper {
    record Member(UUID employeeId, String employeeName) { }
    record Leave(UUID employeeId, double quantityDays, String leavePart, String companyLeaveName) { }

    String MEMBERS = """
            WITH members AS (
              SELECT e.id AS employee_id, e.display_name AS employee_name
              FROM tna.employee_assignment own
              JOIN tna.organization org ON org.tenant_id=own.tenant_id AND org.id=own.organization_id AND org.active
              JOIN tna.employee_assignment team ON team.tenant_id=own.tenant_id AND team.organization_id=own.organization_id
                AND team.valid_from<=#{today} AND (team.valid_to IS NULL OR team.valid_to>#{today})
              JOIN tna.employee e ON e.tenant_id=team.tenant_id AND e.id=team.employee_id
                AND e.active AND e.joined_on<=#{today} AND (e.left_on IS NULL OR e.left_on>=#{today})
              WHERE own.tenant_id=#{tenantId} AND own.employee_id=#{employeeId}
                AND own.valid_from<=#{today} AND (own.valid_to IS NULL OR own.valid_to>#{today})
            )
            """;

    @Select(MEMBERS + "SELECT employee_id, employee_name FROM members ORDER BY employee_name, employee_id")
    List<Member> members(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, @Param("today") LocalDate today);

    @Select(MEMBERS + """
            SELECT m.employee_id, ld.quantity_days, COALESCE(ld.leave_part, 'FULL') AS leave_part,
                CASE WHEN v.recognition_rule='COMPANY_LEAVE' THEN v.name END AS company_leave_name
            FROM members m
            JOIN tna.request_effect f ON f.tenant_id=#{tenantId} AND f.employee_id=m.employee_id
                AND f.effect_kind='LEAVE' AND f.effect_status='EFFECTIVE'
            JOIN tna.approval_request r ON r.tenant_id=f.tenant_id AND r.id=f.request_id AND r.status='APPROVED'
            JOIN tna.leave_request_day ld ON ld.tenant_id=r.tenant_id AND ld.request_id=r.id
                AND ld.leave_date=#{today} AND ld.quantity_days>0
            LEFT JOIN tna.attendance_type_version v ON v.tenant_id=r.tenant_id AND v.id=r.attendance_type_version_id
            ORDER BY m.employee_id, ld.leave_part, r.id
            """)
    List<Leave> leaves(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, @Param("today") LocalDate today);
}
