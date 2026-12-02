package kr.tna.workspace;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.workspace.WorkspaceAnniversaries.Entry;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkspaceAnniversaryMapper {
    String BIRTHDAYS = """
            SELECT e.display_name AS employee_name, to_char(p.birth_date, 'MM-DD') AS date
            FROM tna.employee e
            JOIN tna.employee_personnel p ON p.tenant_id=e.tenant_id AND p.employee_id=e.id
                AND p.birth_date<=#{today}
                AND EXTRACT(MONTH FROM p.birth_date)=EXTRACT(MONTH FROM CAST(#{today} AS date))
            WHERE e.tenant_id=#{tenantId} AND e.active AND e.joined_on<=#{today}
                AND (e.left_on IS NULL OR e.left_on>=#{today})
            """;

    @Select(BIRTHDAYS + "AND e.id=#{employeeId}")
    Entry self(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, @Param("today") LocalDate today);

    @Select(WorkspaceTeamAttendanceMapper.MEMBERS + BIRTHDAYS
            + "AND (e.id=#{employeeId} OR e.id IN (SELECT employee_id FROM members))")
    List<Entry> organization(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, @Param("today") LocalDate today);
}
