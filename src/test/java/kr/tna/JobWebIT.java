package kr.tna;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.TenantTransactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
class JobWebIT {
    private static final String PAGE="application/vnd.worklog.page+json";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @Autowired MockMvc mvc;
    @Autowired TenantTransactions transactions;
    @Autowired @Qualifier("dataSource") DataSource source;
    private JdbcTemplate db;
    private UUID tenant;
    private TnaPrincipal admin;
    private LocalDate today;
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        var fixture=DatabaseFixture.start();
        properties.add("spring.datasource.url",fixture::jdbcUrl);
        properties.add("spring.datasource.username",()->DatabaseFixture.APP_USER);
        properties.add("spring.datasource.password",()->DatabaseFixture.APP_PASSWORD);
        properties.add("spring.datasource.hikari.maximum-pool-size",()->5);
        properties.add("tna.auth.url",fixture::jdbcUrl);
        properties.add("tna.auth.username",()->DatabaseFixture.AUTH_USER);
        properties.add("tna.auth.password",()->DatabaseFixture.AUTH_PASSWORD);
    }
    @BeforeEach void company() {
        db=new JdbcTemplate(DatabaseFixture.start().adminDataSource());today=LocalDate.now(ZoneId.of("Asia/Seoul"));
        tenant=company("JOB");admin=member(tenant,"ADMIN",Set.of("EMPLOYEE","ATTENDANCE_ADMIN"));
    }
    @Test void createUpdateAndDeactivateKeepTheRowAndAuditEachBatch() throws Exception {
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(job(null,"DEV","개발",1,null),job(null,"OPS","운영",2,null))))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/admin/jobs?q=&page=0&saved="));
        UUID dev=id("DEV");
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(job(dev,"DEV","제품 개발",3,0L)))).andExpect(status().isSeeOther());
        var retire=job(dev,"DEV","제품 개발",3,1L);retire.put("operation","DEACTIVATE");
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(retire))).andExpect(status().isSeeOther());
        assertEquals("제품 개발/3/false/2",db.queryForObject("SELECT name||'/'||sort_order||'/'||active||'/'||version FROM tna.job WHERE tenant_id=? AND id=?",String.class,tenant,dev));
        assertEquals(2,count());
        assertEquals(3,db.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND action='JOB_BULK' AND target_kind='BATCH'",Integer.class,tenant));
        assertEquals(4,db.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=? AND action='JOB_BULK_ROW' AND target_kind='JOB'",Integer.class,tenant));
        mvc.perform(as(get("/admin/jobs"),admin).accept(PAGE)).andExpect(status().isOk()).andExpect(view().name("org/jobs"))
                .andExpect(ReactPageAssertions.data("/jobs/jobs/0/code","OPS")).andExpect(ReactPageAssertions.data("/jobs/jobs/1/active",false))
                .andExpect(ReactPageAssertions.data("/jobs/sheet/rows/1/operation","UPDATE")).andExpect(ReactPageAssertions.data("/jobs/hasNext",false))
                .andExpect(ReactPageAssertions.dataPresent("/jobs/sheet/commandId"));
        mvc.perform(as(get("/admin/jobs"),admin).accept(PAGE).param("q","제품")).andExpect(jsonPath("$.data.jobs.jobs.length()").value(1))
                .andExpect(ReactPageAssertions.data("/jobs/jobs/0/code","DEV")).andExpect(ReactPageAssertions.data("/jobs/q","제품"));
    }
    @Test void codesAreTrimmedUniqueWithinTheCompanyAndImmutable() throws Exception {
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(job(null," DEV ","개발",0,null)))).andExpect(status().isSeeOther());
        UUID dev=id("DEV");
        rejected(List.of(job(null,"DEV","다른 개발",0,null)),"code");
        rejected(List.of(job(null,"NEW","신규",0,null),job(null,"NEW","신규 중복",0,null)),"code");
        rejected(List.of(job(dev,"DEV2","개발",0,0L)),"code");
        assertEquals(1,count());assertEquals("DEV",db.queryForObject("SELECT code FROM tna.job WHERE tenant_id=? AND id=?",String.class,tenant,dev));
    }
    @Test void rowValuesBatchSizeAndFieldsAreValidated() throws Exception {
        rejected(List.of(job(null,"","이름",0,null)),"code");
        rejected(List.of(job(null,"X".repeat(41),"이름",0,null)),"code");
        rejected(List.of(job(null,"A"," ",0,null)),"name");
        rejected(List.of(job(null,"B","가".repeat(121),0,null)),"name");
        rejected(List.of(job(null,"C","이름",1_000_000,null)),"sortOrder");
        rejected(List.of(job(null,"D","이름",-1,null)),"sortOrder");
        var row=job(null,"E","이름",0,null);
        mvc.perform(as(post("/admin/jobs/bulk"),admin).with(csrf()).accept(PAGE).param("commandId",UUID.randomUUID().toString()).param("reason","검증")
                .param("rows",JSON.writeValueAsString(List.of(row)).replace("\"active\":true","\"active\":true,\"tenantId\":\"bad\""))).andExpect(status().isBadRequest());
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(row)).param("tenantId",tenant.toString())).andExpect(status().isBadRequest());
        var rows=new ArrayList<Map<String,Object>>();for(int i=0;i<51;i++)rows.add(job(null,"J"+i,"직무 "+i,i,null));
        mvc.perform(bulk(admin,UUID.randomUUID(),rows)).andExpect(status().isUnprocessableEntity());
        assertEquals(0,count());rows.removeLast();
        mvc.perform(bulk(admin,UUID.randomUUID(),rows)).andExpect(status().isSeeOther());
        assertEquals(50,count());
        mvc.perform(as(get("/admin/jobs"),admin).accept(PAGE)).andExpect(jsonPath("$.data.jobs.jobs.length()").value(50)).andExpect(ReactPageAssertions.data("/jobs/hasNext",false));
    }
    @Test void staleVersionRerendersTheDraftWithTheLatestRow() throws Exception {
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(job(null,"DEV","개발",0,null)))).andExpect(status().isSeeOther());
        UUID dev=id("DEV"),command=UUID.randomUUID();
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(job(dev,"DEV","첫 수정",0,0L)))).andExpect(status().isSeeOther());
        var result=mvc.perform(bulk(admin,command,List.of(job(dev,"DEV","보존할 수정",0,0L))).param("q","목록 밖")).andExpect(status().isConflict())
                .andExpect(ReactPageAssertions.dataPresent("/error")).andReturn();
        var sheet=ReactPageAssertions.envelope(result).at("/data/jobs/sheet");
        assertEquals(command.toString(),sheet.at("/commandId").asString());assertEquals("보존할 수정",sheet.at("/rows/0/name").asString());
        assertEquals(1,sheet.at("/latestRows/0/version").asLong());assertEquals("expectedVersion",sheet.at("/errors/0/field").asString());
    }
    @Test void anotherCompanyCannotSeeOrChangeJobsAndOnlyAdministratorsManageThem() throws Exception {
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(job(null,"DEV","개발",0,null)))).andExpect(status().isSeeOther());
        UUID dev=id("DEV"),other=company("JOB-B");var otherAdmin=member(other,"ADMIN-B",Set.of("EMPLOYEE","ATTENDANCE_ADMIN"));
        mvc.perform(as(get("/admin/jobs"),otherAdmin).accept(PAGE)).andExpect(status().isOk()).andExpect(jsonPath("$.data.jobs.jobs.length()").value(0));
        mvc.perform(bulk(otherAdmin,UUID.randomUUID(),List.of(job(dev,"DEV","침범",0,0L)))).andExpect(status().isNotFound());
        mvc.perform(bulk(otherAdmin,UUID.randomUUID(),List.of(job(null,"DEV","B사 개발",0,null)))).andExpect(status().isSeeOther());
        assertEquals("개발",db.queryForObject("SELECT name FROM tna.job WHERE tenant_id=? AND id=?",String.class,tenant,dev));
        assertTrue(db.queryForObject("SELECT relforcerowsecurity FROM pg_class WHERE oid=CAST('tna.job' AS regclass)",Boolean.class));
        assertEquals(0,transactions.execute(UUID.randomUUID(),()->new JdbcTemplate(source).queryForObject("SELECT count(*) FROM tna.job",Integer.class)));
        assertEquals(1,transactions.execute(tenant,()->new JdbcTemplate(source).queryForObject("SELECT count(*) FROM tna.job",Integer.class)));
        for(var actor:List.of(member(tenant,"USER",Set.of("EMPLOYEE")),member(tenant,"REP",Set.of("EMPLOYEE","COMPANY_REPRESENTATIVE")))) {
            mvc.perform(as(get("/admin/jobs"),actor)).andExpect(status().isForbidden());
            mvc.perform(as(post("/admin/jobs/bulk"),actor).with(csrf())).andExpect(status().isForbidden());
        }
        mvc.perform(as(post("/admin/jobs/bulk"),admin)).andExpect(status().isForbidden());
    }
    @Test void sameCommandReplayIsIdempotentAndDifferentInputConflicts() throws Exception {
        UUID command=UUID.randomUUID();var rows=List.of(job(null,"DEV","개발",0,null));
        mvc.perform(bulk(admin,command,rows)).andExpect(status().isSeeOther());
        int audits=audits();
        mvc.perform(bulk(admin,command,rows)).andExpect(status().isSeeOther());
        assertEquals(1,count());assertEquals(audits,audits());
        rows.getFirst().put("name","다른 입력");
        mvc.perform(bulk(admin,command,rows)).andExpect(status().isConflict());
        assertEquals("개발",db.queryForObject("SELECT name FROM tna.job WHERE tenant_id=?",String.class,tenant));assertEquals(audits,audits());
    }
    @Test void personnelEditorsReceiveOnlyActiveJobNamesInOrder() throws Exception {
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(job(null,"J3","기획",2,null),job(null,"J2","개발",1,null),job(null,"J1","운영",1,null),
                job(null,"J0","폐지",0,null),job(null,"J4","개발",5,null)))).andExpect(status().isSeeOther());
        var retired=job(id("J0"),"J0","폐지",0,0L);retired.put("operation","DEACTIVATE");
        mvc.perform(bulk(admin,UUID.randomUUID(),List.of(retired))).andExpect(status().isSeeOther());
        var expected=List.of("운영","개발","기획");String path="/admin/employees/"+admin.employeeId()+"/personnel";
        mvc.perform(as(get(path),admin).accept(PAGE)).andExpect(status().isOk()).andExpect(ReactPageAssertions.data("/jobOptions",expected));
        mvc.perform(as(post(path),admin).with(csrf()).accept(PAGE).param("employmentStatus","WORKING").param("effectiveFrom",today.toString())
                        .param("expectedVersion","0").param("photoAction","KEEP").param("reason","").param("commandId",UUID.randomUUID().toString()))
                .andExpect(status().isUnprocessableEntity()).andExpect(ReactPageAssertions.data("/jobOptions",expected));
    }
    private void rejected(List<Map<String,Object>> rows,String field) throws Exception {
        mvc.perform(bulk(admin,UUID.randomUUID(),rows)).andExpect(status().isUnprocessableEntity()).andExpect(ReactPageAssertions.data("/jobs/sheet/errors/0/field",field));
    }
    private UUID id(String code){return db.queryForObject("SELECT id FROM tna.job WHERE tenant_id=? AND code=?",UUID.class,tenant,code);}
    private int count(){return db.queryForObject("SELECT count(*) FROM tna.job WHERE tenant_id=?",Integer.class,tenant);}
    private int audits(){return db.queryForObject("SELECT count(*) FROM tna.org_audit_event WHERE tenant_id=?",Integer.class,tenant);}
    private MockHttpServletRequestBuilder bulk(TnaPrincipal actor,UUID command,List<Map<String,Object>> rows){return as(post("/admin/jobs/bulk"),actor).with(csrf()).accept(PAGE).param("commandId",command.toString()).param("reason","합성 직무 변경").param("rows",JSON.writeValueAsString(rows));}
    private Map<String,Object> job(UUID id,String code,String name,int order,Long version){var r=new LinkedHashMap<String,Object>();r.put("clientRowId",UUID.randomUUID().toString());r.put("id",id);r.put("expectedVersion",version);r.put("operation",id==null?"CREATE":"UPDATE");r.put("code",code);r.put("name",name);r.put("sortOrder",order);r.put("active",true);return r;}
    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request,TnaPrincipal actor){return request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,actor.roles().stream().map(role->new SimpleGrantedAuthority("ROLE_"+role)).toList())));}
    private UUID company(String prefix){UUID id=UUID.randomUUID();db.update("INSERT INTO platform.tenant_registry(id,company_code,display_name) VALUES (?,?,'합성 직무 회사')",id,prefix+"-"+id);return id;}
    private TnaPrincipal member(UUID company,String number,Set<String> roles){UUID employee=UUID.randomUUID(),account=UUID.randomUUID();db.update("INSERT INTO tna.employee(tenant_id,id,employee_no,display_name,joined_on) VALUES (?,?,?,?,?)",company,employee,number,"합성 "+number,today.minusYears(1));db.update("INSERT INTO tna.tenant_account(tenant_id,id,employee_id,email,password_hash) VALUES (?,?,?,?,?)",company,account,employee,account+"@example.test","synthetic-job-password-hash");for(String role:roles)db.update("INSERT INTO tna.role_grant(tenant_id,account_id,role) VALUES (?,?,?)",company,account,role);return new TnaPrincipal(company,account,employee,1,roles,Instant.now());}
}
