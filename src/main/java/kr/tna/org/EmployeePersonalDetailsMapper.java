package kr.tna.org;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.tna.org.EmployeePersonalDetailsData.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface EmployeePersonalDetailsMapper {
    String VISIBLE_ENTRIES = """
            SELECT e.id,e.kind,e.title,e.detail,e.effective_from,e.effective_to,e.revision,
                e.family_name,e.family_birth_date,e.education_level,e.major,e.education_status
            FROM tna.employee_personal_entry e
            WHERE e.tenant_id=#{tenantId} AND e.employee_id=#{employeeId} AND NOT e.deleted
              AND NOT EXISTS (
                  SELECT 1 FROM tna.employee_personal_entry successor
                  WHERE successor.tenant_id=e.tenant_id AND successor.replaces_id=e.id)
            """;

    @Select("""
            SELECT admission_type,recognized_months,group_joined_on,english_name,marital_status,married_on,
                veteran_status,disability_status,military_status,military_branch,mobile_phone,postal_code,
                address,address_detail,contact_email,version AS expected_version,'' AS reason,NULL::uuid AS command_id
            FROM tna.employee_personal_details WHERE tenant_id=#{tenantId} AND employee_id=#{employeeId}
            """)
    Form stored(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId);

    @Insert("""
            INSERT INTO tna.employee_personal_details(tenant_id,employee_id,admission_type,recognized_months,
                group_joined_on,english_name,marital_status,married_on,veteran_status,disability_status,
                military_status,military_branch,mobile_phone,postal_code,address,address_detail,contact_email,
                version,updated_by)
            VALUES(#{tenantId},#{employeeId},#{data.admissionType},#{data.recognizedMonths},#{data.groupJoinedOn},
                #{data.englishName},#{data.maritalStatus},#{data.marriedOn},#{data.veteranStatus},#{data.disabilityStatus},
                #{data.militaryStatus},#{data.militaryBranch},#{data.mobilePhone},#{data.postalCode},#{data.address},
                #{data.addressDetail},#{data.contactEmail},#{version},#{actorId})
            ON CONFLICT(tenant_id,employee_id) DO UPDATE SET admission_type=excluded.admission_type,
                recognized_months=excluded.recognized_months,group_joined_on=excluded.group_joined_on,
                english_name=excluded.english_name,marital_status=excluded.marital_status,married_on=excluded.married_on,
                veteran_status=excluded.veteran_status,disability_status=excluded.disability_status,
                military_status=excluded.military_status,military_branch=excluded.military_branch,
                mobile_phone=excluded.mobile_phone,postal_code=excluded.postal_code,address=excluded.address,
                address_detail=excluded.address_detail,contact_email=excluded.contact_email,
                version=excluded.version,updated_at=CURRENT_TIMESTAMP,updated_by=excluded.updated_by
            WHERE tna.employee_personal_details.version=#{expectedVersion}
            """)
    int save(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId,
            @Param("data") Form data, @Param("version") long version,
            @Param("expectedVersion") long expectedVersion, @Param("actorId") UUID actorId);

    @Select(VISIBLE_ENTRIES + " ORDER BY e.effective_from DESC NULLS LAST,e.revision DESC")
    List<Entry> entries(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId);

    @Select(VISIBLE_ENTRIES + " AND e.id=#{id} AND e.kind=#{kind}")
    Entry currentEntry(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId,
            @Param("id") UUID id, @Param("kind") String kind);

    @Insert("""
            INSERT INTO tna.employee_personal_entry(tenant_id,id,employee_id,kind,title,detail,effective_from,
                effective_to,revision,created_by,replaces_id,deleted,family_name,family_birth_date,
                education_level,major,education_status)
            VALUES(#{tenantId},#{id},#{employeeId},#{data.kind},#{data.title},#{data.detail},#{data.effectiveFrom},
                #{data.effectiveTo},#{revision},#{actorId},#{replacesId},#{deleted},#{fields.familyName},
                #{fields.familyBirthDate},#{fields.educationLevel},#{fields.major},#{fields.educationStatus})
            """)
    int writeEntry(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, @Param("id") UUID id,
            @Param("data") EntryForm data, @Param("revision") long revision, @Param("actorId") UUID actorId,
            @Param("replacesId") UUID replacesId, @Param("deleted") boolean deleted, @Param("fields") EntryFields fields);

    @Select("""
            SELECT a.id,COALESCE(initial.organization_name,o.name) AS organization_name,a.valid_from,a.valid_to,
                initial.id IS NOT NULL AS initial,
                CASE WHEN #{administrator} THEN a.organization_id END AS organization_id,
                false AS editable
            FROM tna.employee_assignment a
            JOIN tna.organization o ON o.tenant_id=a.tenant_id AND o.id=a.organization_id
            LEFT JOIN tna.employee_onboarding initial ON initial.tenant_id=a.tenant_id
                AND initial.employee_id=a.employee_id AND initial.organization_assignment_id=a.id AND initial.state='CONFIRMED'
            WHERE a.tenant_id=#{tenantId} AND a.employee_id=#{employeeId}
              AND a.valid_to IS DISTINCT FROM a.valid_from
            ORDER BY a.valid_from DESC,a.id
            """)
    List<Appointment> appointments(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId,
            @Param("today") LocalDate today, @Param("administrator") boolean administrator);
}
