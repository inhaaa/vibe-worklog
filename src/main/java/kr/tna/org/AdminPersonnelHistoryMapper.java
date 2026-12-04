package kr.tna.org;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface AdminPersonnelHistoryMapper {
    record Row(UUID id, Instant changedAt, UUID employeeId, String employeeNumber, String employeeName,
               String tab, String action, String actorName, String changeReason, String fieldsJson) { }

    @Select("""
            SELECT a.id,a.occurred_at AS changed_at,e.id AS employee_id,e.employee_no AS employee_number,
                   e.display_name AS employee_name,
                   CASE a.action
                       WHEN 'EMPLOYEE_PERSONNEL_CONTACT_UPDATE' THEN 'contact'
                       ELSE COALESCE(lower(a.after_state->>'section'), 'basic')
                   END AS tab,
                   CASE a.action
                       WHEN 'EMPLOYEE_PERSONAL_ENTRY_APPEND' THEN 'CREATE'
                       WHEN 'EMPLOYEE_PERSONAL_ENTRY_DELETE' THEN 'DELETE'
                       ELSE 'UPDATE'
                   END AS action,
                   actor.display_name AS actor_name,a.reason AS change_reason,
                   CASE WHEN jsonb_typeof(a.after_state->'fields')='array'
                        THEN (a.after_state->'fields')::text END AS fields_json
            FROM tna.org_audit_event a
            JOIN tna.employee e ON e.tenant_id=a.tenant_id AND e.id=a.target_id
            JOIN tna.tenant_account account ON account.tenant_id=a.tenant_id AND account.id=a.actor_account_id
            JOIN tna.employee actor ON actor.tenant_id=account.tenant_id AND actor.id=account.employee_id
            WHERE a.tenant_id=#{tenantId} AND a.target_kind='EMPLOYEE'
              AND a.action IN ('EMPLOYEE_PERSONNEL_BASIC_UPDATE','EMPLOYEE_PERSONNEL_CONTACT_UPDATE',
                               'EMPLOYEE_PERSONNEL_UPDATE','EMPLOYEE_PERSONAL_DETAILS_UPDATE',
                               'EMPLOYEE_PERSONAL_ENTRY_APPEND','EMPLOYEE_PERSONAL_ENTRY_UPDATE','EMPLOYEE_PERSONAL_ENTRY_DELETE')
              AND (#{keyword}='' OR strpos(lower(e.employee_no),lower(#{keyword}))>0
                              OR strpos(lower(e.display_name),lower(#{keyword}))>0)
            ORDER BY a.occurred_at DESC,a.id DESC
            LIMIT 51 OFFSET #{offset}
            """)
    List<Row> list(@Param("tenantId") UUID tenantId, @Param("keyword") String keyword, @Param("offset") int offset);
}
