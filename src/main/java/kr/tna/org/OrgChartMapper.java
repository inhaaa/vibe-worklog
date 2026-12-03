package kr.tna.org;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface OrgChartMapper {
    record Version(UUID id, String name, LocalDate validFrom, Instant appliedAt, String applyError, long version,
                   UUID createdBy, UUID updatedBy) { }
    record Node(UUID organizationId, String code, UUID parentId, String name, int sortOrder) { }

    String VERSION = "SELECT id,name,valid_from,applied_at,apply_error,version,created_by,updated_by FROM tna.org_chart_version WHERE tenant_id=#{tenantId}";

    @Select(VERSION + " ORDER BY valid_from")
    List<Version> versions(@Param("tenantId") UUID tenantId);

    @Select(VERSION + " AND id=#{id}")
    Version version(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    @Select("""
            SELECT n.organization_id,o.code,n.parent_id,n.name,n.sort_order
            FROM tna.org_chart_node n JOIN tna.organization o ON o.tenant_id=n.tenant_id AND o.id=n.organization_id
            WHERE n.tenant_id=#{tenantId} AND n.version_id=#{versionId} ORDER BY o.code
            """)
    List<Node> nodes(@Param("tenantId") UUID tenantId, @Param("versionId") UUID versionId);

    @Insert("""
            INSERT INTO tna.org_chart_version(tenant_id,id,name,valid_from,applied_at,created_by,updated_by)
            VALUES (#{tenantId},#{id},#{name},#{validFrom},#{appliedAt},#{actor},#{actor})
            """)
    int insertVersion(@Param("tenantId") UUID tenantId, @Param("id") UUID id, @Param("name") String name,
                      @Param("validFrom") LocalDate validFrom, @Param("appliedAt") Instant appliedAt, @Param("actor") UUID actor);

    @Insert("""
            INSERT INTO tna.org_chart_node(tenant_id,version_id,organization_id,parent_id,name,sort_order)
            SELECT tenant_id,#{to},organization_id,parent_id,name,sort_order FROM tna.org_chart_node
            WHERE tenant_id=#{tenantId} AND version_id=#{from}
            """)
    int copyNodes(@Param("tenantId") UUID tenantId, @Param("from") UUID from, @Param("to") UUID to);

    @Insert("""
            INSERT INTO tna.org_chart_node(tenant_id,version_id,organization_id,parent_id,name,sort_order)
            SELECT tenant_id,#{versionId},id,parent_id,name,sort_order FROM tna.organization WHERE tenant_id=#{tenantId} AND active
            """)
    int mirrorOrganizations(@Param("tenantId") UUID tenantId, @Param("versionId") UUID versionId);

    @Insert("""
            INSERT INTO tna.org_chart_node(tenant_id,version_id,organization_id,parent_id,name,sort_order)
            VALUES (#{tenantId},#{versionId},#{organizationId},#{parentId},#{name},#{sortOrder})
            """)
    int insertNode(@Param("tenantId") UUID tenantId, @Param("versionId") UUID versionId, @Param("organizationId") UUID organizationId,
                   @Param("parentId") UUID parentId, @Param("name") String name, @Param("sortOrder") int sortOrder);

    @Update("""
            UPDATE tna.org_chart_node SET parent_id=#{parentId},name=#{name},sort_order=#{sortOrder}
            WHERE tenant_id=#{tenantId} AND version_id=#{versionId} AND organization_id=#{organizationId}
            """)
    int updateNode(@Param("tenantId") UUID tenantId, @Param("versionId") UUID versionId, @Param("organizationId") UUID organizationId,
                   @Param("parentId") UUID parentId, @Param("name") String name, @Param("sortOrder") int sortOrder);

    @Delete("DELETE FROM tna.org_chart_node WHERE tenant_id=#{tenantId} AND version_id=#{versionId} AND organization_id=#{organizationId}")
    int deleteNode(@Param("tenantId") UUID tenantId, @Param("versionId") UUID versionId, @Param("organizationId") UUID organizationId);

    @Delete("DELETE FROM tna.org_chart_node WHERE tenant_id=#{tenantId} AND version_id=#{versionId}")
    int deleteNodes(@Param("tenantId") UUID tenantId, @Param("versionId") UUID versionId);

    @Update("""
            UPDATE tna.org_chart_version SET version=version+1,updated_at=CURRENT_TIMESTAMP,updated_by=#{actor}
            WHERE tenant_id=#{tenantId} AND id=#{id} AND version=#{expected}
            """)
    int touch(@Param("tenantId") UUID tenantId, @Param("id") UUID id, @Param("expected") long expected, @Param("actor") UUID actor);

    @Update("UPDATE tna.org_chart_version SET applied_at=CURRENT_TIMESTAMP,apply_error=NULL WHERE tenant_id=#{tenantId} AND id=#{id}")
    int markApplied(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    @Update("UPDATE tna.org_chart_version SET apply_error=#{error} WHERE tenant_id=#{tenantId} AND id=#{id}")
    int markFailed(@Param("tenantId") UUID tenantId, @Param("id") UUID id, @Param("error") String error);

    @Delete("DELETE FROM tna.org_chart_version WHERE tenant_id=#{tenantId} AND id=#{id}")
    int deleteVersion(@Param("tenantId") UUID tenantId, @Param("id") UUID id);
}
