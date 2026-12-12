package kr.tna.org;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface PersonnelCategoryMapper {
    record Basic(UUID employeeId, long employeeVersion, long personnelVersion, long detailsVersion,
                 String displayName, LocalDate joinedOn, LocalDate leftOn, LocalDate birthDate,
                 String gradeName, String positionName, String jobName, String employmentStatus, LocalDate effectiveFrom,
                 String admissionType, Integer recognizedMonths, LocalDate groupJoinedOn, String englishName,
                 String maritalStatus, LocalDate marriedOn, String veteranStatus, String disabilityStatus,
                 String militaryStatus, String militaryBranch) { }
    record Entry(UUID employeeId, UUID id, String title, String detail, LocalDate from, LocalDate to,
                 String familyName, LocalDate familyBirthDate, String educationLevel, String major, String educationStatus) { }
    record Appointment(UUID employeeId, UUID id, String organizationName, boolean initial, LocalDate from, LocalDate to) { }
    record Contact(UUID employeeId, String postalCode, String address, String mobilePhone, String contactEmail) { }
    record Version(UUID employeeId, long version) { }
    record ScopedCode(String field, String code, String name) { }

    String EMPLOYEE_IDS = """
             AND e.employee_id IN
             <foreach collection="ids" item="employeeId" open="(" separator="," close=")">#{employeeId}</foreach>
            """;

    @Select("""
            <script>
            SELECT e.id AS employee_id,e.version AS employee_version,COALESCE(p.version,0) AS personnel_version,
                   COALESCE(d.version,0) AS details_version,e.display_name,e.joined_on,e.left_on,p.birth_date,
                   p.grade_name,p.position_name,p.job_name,COALESCE(s.employment_status,'UNKNOWN') AS employment_status,
                   s.effective_from,COALESCE(d.admission_type,'UNKNOWN') AS admission_type,d.recognized_months,
                   d.group_joined_on,d.english_name,COALESCE(d.marital_status,'UNKNOWN') AS marital_status,d.married_on,
                   COALESCE(d.veteran_status,'UNKNOWN') AS veteran_status,
                   COALESCE(d.disability_status,'UNKNOWN') AS disability_status,
                   COALESCE(d.military_status,'UNKNOWN') AS military_status,d.military_branch
            FROM tna.employee e
            LEFT JOIN tna.employee_personnel p ON p.tenant_id=e.tenant_id AND p.employee_id=e.id
            LEFT JOIN tna.employee_personal_details d ON d.tenant_id=e.tenant_id AND d.employee_id=e.id
            LEFT JOIN LATERAL (
                SELECT x.employment_status,x.effective_from
                FROM tna.employee_employment_status x
                WHERE x.tenant_id=e.tenant_id AND x.employee_id=e.id
                ORDER BY x.effective_from DESC,x.revision DESC LIMIT 1
            ) s ON true
            WHERE e.tenant_id=#{tenantId} AND e.id IN
            <foreach collection="ids" item="employeeId" open="(" separator="," close=")">#{employeeId}</foreach>
            ORDER BY e.employee_no,e.id
            </script>
            """)
    List<Basic> basics(@Param("tenantId") UUID tenantId, @Param("ids") List<UUID> ids);

    @Select("""
            SELECT field,code,name FROM (
                SELECT roles.field_name AS field,c.code,c.name,c.sort_order,c.id
                FROM (VALUES ('gradeName','GRADE','직급'),('positionName','POSITION','직책'))
                     AS roles(field_name,group_code,group_name)
                JOIN LATERAL (
                    SELECT g.id,g.active FROM tna.common_code_group g
                    WHERE g.tenant_id=#{tenantId} AND (g.code=roles.group_code OR g.name=roles.group_name)
                    ORDER BY (g.code=roles.group_code) DESC,g.sort_order,g.code,g.id LIMIT 1
                ) selected ON selected.active
                JOIN tna.common_code c ON c.tenant_id=#{tenantId} AND c.group_id=selected.id AND c.active
                UNION ALL
                SELECT 'jobName',j.code,j.name,j.sort_order,j.id FROM tna.job j
                WHERE j.tenant_id=#{tenantId} AND j.active
            ) options ORDER BY field,sort_order,code,id
            """)
    List<ScopedCode> personnelCodes(@Param("tenantId") UUID tenantId);

    @Select("""
            <script>
            SELECT e.employee_id,e.id,e.title,e.detail,e.effective_from,e.effective_to,
                   e.family_name,CASE WHEN #{includeFamilyBirthDate} THEN e.family_birth_date END AS family_birth_date,
                   e.education_level,e.major,e.education_status
            FROM tna.employee_personal_entry e
            WHERE e.tenant_id=#{tenantId} AND e.kind=#{kind} AND NOT e.deleted
              AND NOT EXISTS (SELECT 1 FROM tna.employee_personal_entry successor
                              WHERE successor.tenant_id=e.tenant_id AND successor.replaces_id=e.id)
            """ + EMPLOYEE_IDS + """
            ORDER BY e.employee_id,e.effective_from DESC NULLS LAST,e.revision DESC
            </script>
            """)
    List<Entry> entries(@Param("tenantId") UUID tenantId, @Param("ids") List<UUID> ids, @Param("kind") String kind,
            @Param("includeFamilyBirthDate") boolean includeFamilyBirthDate);

    @Select("""
            <script>
            SELECT e.employee_id,e.id,COALESCE(initial.organization_name,o.name),initial.id IS NOT NULL,
                   e.valid_from,e.valid_to
            FROM tna.employee_assignment e
            JOIN tna.organization o ON o.tenant_id=e.tenant_id AND o.id=e.organization_id
            LEFT JOIN tna.employee_onboarding initial ON initial.tenant_id=e.tenant_id AND initial.employee_id=e.employee_id
              AND initial.organization_assignment_id=e.id AND initial.state='CONFIRMED'
            WHERE e.tenant_id=#{tenantId} AND e.valid_to IS DISTINCT FROM e.valid_from
            """ + EMPLOYEE_IDS + """
            ORDER BY e.employee_id,e.valid_from DESC,e.id
            </script>
            """)
    List<Appointment> appointments(@Param("tenantId") UUID tenantId, @Param("ids") List<UUID> ids);

    @Select("""
            <script>
            SELECT e.employee_id,e.postal_code,e.address,e.mobile_phone,e.contact_email
            FROM tna.employee_personal_details e
            WHERE e.tenant_id=#{tenantId}
            """ + EMPLOYEE_IDS + """
            </script>
            """)
    List<Contact> contacts(@Param("tenantId") UUID tenantId, @Param("ids") List<UUID> ids);

    @Select("""
            <script>
            SELECT e.employee_id,e.version FROM tna.employee_personal_details e
            WHERE e.tenant_id=#{tenantId}
            """ + EMPLOYEE_IDS + """
            </script>
            """)
    List<Version> versions(@Param("tenantId") UUID tenantId, @Param("ids") List<UUID> ids);
}
