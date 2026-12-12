package kr.tna.org;

import java.util.List;
import java.util.UUID;
import kr.tna.org.JobData.Job;
import org.apache.ibatis.annotations.*;

@Mapper
public interface JobMapper {
    String SELECT="SELECT id,code,name,sort_order,active,version FROM tna.job WHERE tenant_id=#{tenantId}";
    @Select(SELECT+" AND (#{q}='' OR strpos(lower(code),lower(#{q}))>0 OR strpos(lower(name),lower(#{q}))>0) ORDER BY sort_order,code,id LIMIT 51 OFFSET #{offset}")
    List<Job> jobs(@Param("tenantId")UUID tenantId,@Param("q")String q,@Param("offset")int offset);
    @Select(SELECT+" AND id=#{id}") Job job(@Param("tenantId")UUID tenantId,@Param("id")UUID id);
    @Select(SELECT+" AND code=#{code}") Job jobCode(@Param("tenantId")UUID tenantId,@Param("code")String code);
    @Insert("INSERT INTO tna.job(tenant_id,id,code,name,sort_order,active,created_by,updated_by) VALUES(#{tenantId},#{r.id},#{r.code},#{r.name},#{r.sortOrder},#{r.active},#{actor},#{actor})")
    int insert(@Param("tenantId")UUID tenantId,@Param("r")Job job,@Param("actor")UUID actor);
    @Update("UPDATE tna.job SET name=#{r.name},sort_order=#{r.sortOrder},active=#{r.active},version=version+1,updated_at=CURRENT_TIMESTAMP,updated_by=#{actor} WHERE tenant_id=#{tenantId} AND id=#{r.id} AND version=#{expected}")
    int update(@Param("tenantId")UUID tenantId,@Param("r")Job job,@Param("expected")long expected,@Param("actor")UUID actor);
    @Select("SELECT name FROM tna.job WHERE tenant_id=#{tenantId} AND active ORDER BY sort_order,code")
    List<String> activeNames(@Param("tenantId")UUID tenantId);
}
