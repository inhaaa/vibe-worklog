package kr.tna.org;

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
