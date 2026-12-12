package kr.tna.org;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface LegalEntityMapper {
    record Entity(String name, String businessNumber, String representativeName, long version) { }

    @Select("""
            SELECT name, business_number, representative_name, version
            FROM tna.legal_entity WHERE tenant_id = #{tenantId}
            """)
    Entity find(@Param("tenantId") UUID tenantId);

    public record HistoryEntry(UUID id, Instant occurredAt, String type, String name, String businessNumber,
                               String representativeName, String actorName, String reason) { }

    @Select("""
            SELECT a.id, a.occurred_at,
                CASE WHEN a.before_state = 'null'::jsonb THEN 'REGISTERED' ELSE 'UPDATED' END AS type,
                a.after_state ->> 'name' AS name,
                a.after_state ->> 'businessNumber' AS business_number,
                a.after_state ->> 'representativeName' AS representative_name,
                e.display_name AS actor_name, a.reason
            FROM tna.org_audit_event a
            LEFT JOIN tna.tenant_account account ON account.tenant_id = a.tenant_id AND account.id = a.actor_account_id
            LEFT JOIN tna.employee e ON e.tenant_id = account.tenant_id AND e.id = account.employee_id
            WHERE a.tenant_id = #{tenantId} AND a.action = 'LEGAL_ENTITY_SAVE'
                AND a.target_kind = 'LEGAL_ENTITY' AND a.target_id = #{tenantId}
            ORDER BY a.occurred_at DESC, (a.after_state -> 'version') DESC NULLS LAST, a.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<HistoryEntry> history(@Param("tenantId") UUID tenantId, @Param("limit") int limit,
                               @Param("offset") long offset);

    @Insert("""
            INSERT INTO tna.legal_entity (tenant_id, name, business_number, representative_name, created_by, updated_by)
            VALUES (#{tenantId}, #{entity.name}, #{entity.businessNumber}, #{entity.representativeName}, #{actorId}, #{actorId})
            """)
    int insert(@Param("tenantId") UUID tenantId, @Param("entity") Entity entity, @Param("actorId") UUID actorId);

    @Update("""
            UPDATE tna.legal_entity
            SET name = #{entity.name}, business_number = #{entity.businessNumber},
                representative_name = #{entity.representativeName},
                version = version + 1, updated_at = CURRENT_TIMESTAMP, updated_by = #{actorId}
            WHERE tenant_id = #{tenantId} AND version = #{entity.version}
            """)
    int update(@Param("tenantId") UUID tenantId, @Param("entity") Entity entity, @Param("actorId") UUID actorId);
}
