package kr.tna.org;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static kr.tna.org.AppointmentTypes.*;
import static kr.tna.org.AppointmentTypes.Type.*;
import static kr.tna.org.AppointmentTypes.Mode.OPTIONAL;
import static kr.tna.org.AppointmentTypes.Mode.REQUIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AppointmentTypesTest {
    private static final String PATH = "/admin/employees/appointment-types";
    private final UUID tenant = UUID.randomUUID();
    private final UUID commandId = UUID.randomUUID();
    private final TnaPrincipal admin = new TnaPrincipal(tenant, UUID.randomUUID(), UUID.randomUUID(), 0,
            Set.of("ATTENDANCE_ADMIN"), Instant.EPOCH);
    private final OrgCommands commands = mock(OrgCommands.class);
    private final AppointmentMapper mapper = mock(AppointmentMapper.class);
    private final MockEnvironment environment = new MockEnvironment();
    private final AppointmentTypes types = new AppointmentTypes(commands, mapper, environment);
    private final AtomicReference<OrgCommands.Change> audit = new AtomicReference<>();

    @BeforeEach void prepare() {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(admin, null, List.of()));
        lenient().when(mapper.activeTypes(tenant)).thenReturn(List.of(new AppointmentMapper.CodeType(HIRE, "입사"),
                new AppointmentMapper.CodeType(TRANSFER, "전보"), new AppointmentMapper.CodeType(JOB_CHANGE, "직무변경")));
        when(commands.readShared(eq(admin), any()))
                .thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(commands.execute(eq(admin), eq(commandId), anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    var change = invocation.<Supplier<OrgCommands.Change>>getArgument(6).get();
                    audit.set(change);
                    return change.targetId();
                });
    }

    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    @Test void differentTypesStartWithDifferentFields() {
        assertThat(defaults(TRANSFER)).containsExactlyEntriesOf(Map.of("organizationId", REQUIRED));
        assertThat(defaults(JOB_CHANGE)).containsExactlyEntriesOf(Map.of("jobName", REQUIRED));
        assertThat(defaults(HIRE)).containsExactlyInAnyOrderEntriesOf(Map.of("organizationId", REQUIRED,
                "scheduleVersionId", REQUIRED, "gradeName", OPTIONAL, "positionName", OPTIONAL, "jobName", OPTIONAL));
    }

    @Test void settingsReadIgnoresOnlyPreviouslyConfiguredHiringFields() {
        var oldHire = new AppointmentMapper.StoredPolicy(HIRE, """
                {"displayName":"REQUIRED","joinedOn":"REQUIRED","birthDate":"REQUIRED","englishName":"REQUIRED",
                 "organizationId":"REQUIRED","scheduleVersionId":"REQUIRED","jobName":"OPTIONAL"}
                """, 3);
        when(mapper.policies(tenant)).thenReturn(List.of(oldHire));
        when(mapper.policy(tenant, HIRE)).thenReturn(oldHire);

        var settings = types.view(admin);

        assertThat(settings.catalog()).extracting(Field::key)
                .containsExactly("organizationId", "scheduleVersionId", "gradeName", "positionName", "jobName");
        assertThat(settings.types().getFirst()).isEqualTo(types.policy(tenant, HIRE));
        assertThat(settings.types().getFirst().version()).isEqualTo(3);
        assertThat(settings.types().getFirst().fields()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "organizationId", REQUIRED, "scheduleVersionId", REQUIRED, "jobName", OPTIONAL));
    }

    @Test void batchSavesOnlyChangedTypesThroughOneAuditedCommand() throws Exception {
        when(mapper.savePolicy(eq(tenant), eq(TRANSFER), anyString(), eq(0L), eq(admin.accountId()))).thenReturn(1);
        when(mapper.policies(tenant)).thenReturn(List.of(new AppointmentMapper.StoredPolicy(TRANSFER,
                "{\"organizationId\":\"REQUIRED\",\"jobName\":\"OPTIONAL\"}", 1)));

        mvc(types).perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("""
                        {"code":"TRANSFER","expectedVersion":0,"fields":{"jobName":"OPTIONAL","organizationId":"REQUIRED"}},
                        {"code":"JOB_CHANGE","expectedVersion":0,"fields":{"jobName":"REQUIRED"}}
                        """)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.catalog.length()").value(5))
                .andExpect(jsonPath("$.types[1].version").value(1))
                .andExpect(jsonPath("$.types[2].version").value(0));

        verify(commands).execute(eq(admin), eq(commandId), anyString(), anyString(), anyString(), anyString(), any());
        verify(mapper).savePolicy(tenant, TRANSFER, "{\"organizationId\":\"REQUIRED\",\"jobName\":\"OPTIONAL\"}", 0, admin.accountId());
        verify(mapper, never()).savePolicy(eq(tenant), eq(JOB_CHANGE), anyString(), anyLong(), any());
        assertThat(audit.get().before()).isEqualTo(List.of(new Policy(TRANSFER, "전보", 0,
                Map.of("organizationId", REQUIRED))));
        assertThat(audit.get().after()).isEqualTo(List.of(new Policy(TRANSFER, "전보", 1,
                Map.of("organizationId", REQUIRED, "jobName", OPTIONAL))));
    }

    @Test void anyStaleTypeStopsTheWholeBatchBeforeAWrite() throws Exception {
        when(mapper.policy(tenant, JOB_CHANGE)).thenReturn(new AppointmentMapper.StoredPolicy(JOB_CHANGE,
                "{\"jobName\":\"REQUIRED\"}", 3));

        mvc(types).perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("""
                        {"code":"TRANSFER","expectedVersion":0,"fields":{"organizationId":"REQUIRED","jobName":"OPTIONAL"}},
                        {"code":"JOB_CHANGE","expectedVersion":2,"fields":{"jobName":"REQUIRED","gradeName":"OPTIONAL"}}
                        """)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").exists());

        verify(mapper, never()).savePolicy(any(), any(), anyString(), anyLong(), any());
        assertThat(audit.get()).isNull();
    }

    @Test void batchRejectsHiringFieldsAndRepeatedTypes() throws Exception {
        mvc(types).perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("""
                        {"code":"HIRE","expectedVersion":0,"fields":{"organizationId":"REQUIRED","scheduleVersionId":"REQUIRED","englishName":"OPTIONAL"}}
                        """))).andExpect(status().isUnprocessableContent());
        mvc(types).perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("""
                        {"code":"JOB_CHANGE","expectedVersion":0,"fields":{"jobName":"REQUIRED"}},
                        {"code":"JOB_CHANGE","expectedVersion":0,"fields":{"jobName":"REQUIRED"}}
                        """))).andExpect(status().isUnprocessableContent());

        verifyNoInteractions(mapper);
    }

    @Test void legacySingleTypeRequestMaySendFormerHiringKeysButNeverStoresThem() throws Exception {
        when(mapper.savePolicy(eq(tenant), eq(HIRE), anyString(), eq(0L), eq(admin.accountId()))).thenReturn(1);

        mvc(types).perform(post(PATH + "/HIRE").contentType(MediaType.APPLICATION_JSON).content("""
                {"commandId":"%s","expectedVersion":0,"fields":{"birthDate":"REQUIRED","displayName":"REQUIRED",
                   "joinedOn":"REQUIRED","englishName":"OPTIONAL","organizationId":"REQUIRED","scheduleVersionId":"REQUIRED"}}
                """.formatted(commandId))).andExpect(status().isOk()).andExpect(jsonPath("$.catalog.length()").value(5));

        verify(mapper).savePolicy(tenant, HIRE, "{\"organizationId\":\"REQUIRED\",\"scheduleVersionId\":\"REQUIRED\"}", 0,
                admin.accountId());
        verify(commands).execute(eq(admin), eq(commandId), eq("APPOINTMENT_TYPE_UPDATE"), eq("APPOINTMENT_TYPE"),
                eq(OrgCommands.fingerprint(HIRE, 0L, """
                        {"displayName":"REQUIRED","joinedOn":"REQUIRED","birthDate":"REQUIRED","englishName":"OPTIONAL","organizationId":"REQUIRED","scheduleVersionId":"REQUIRED"}
                        """.strip())), anyString(), any());
    }

    @Test void publicDemoCannotSaveTheBatch() throws Exception {
        environment.setActiveProfiles("public-demo");
        var publicTypes = new AppointmentTypes(commands, mapper, environment);
        mvc(publicTypes).perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("""
                        {"code":"JOB_CHANGE","expectedVersion":0,"fields":{"jobName":"REQUIRED"}}
                        """))).andExpect(status().isForbidden());

        verifyNoInteractions(mapper);
    }

    @Test void settingsRetainCoreFieldsAndRejectUnrelatedInputs() {
        assertThatThrownBy(() -> checkPolicy(TRANSFER, Map.of("organizationId", OPTIONAL)))
                .isInstanceOf(OrgException.class);
        assertThatThrownBy(() -> checkPolicy(JOB_CHANGE, Map.of("jobName", REQUIRED, "birthDate", OPTIONAL)))
                .isInstanceOf(OrgException.class);
        assertThat(checkPolicy(TRANSFER, Map.of("organizationId", REQUIRED, "jobName", OPTIONAL)))
                .containsEntry("jobName", OPTIONAL);
    }

    @Test void validationEnforcesRequiredAndHiddenAppointmentFields() {
        var fields = checkPolicy(TRANSFER, Map.of("organizationId", REQUIRED, "jobName", OPTIONAL));
        assertThatThrownBy(() -> validateFields(fields, Map.of("jobName", "개발")))
                .isInstanceOf(OrgException.class);
        assertThatThrownBy(() -> validateFields(fields,
                Map.of("organizationId", "org", "positionName", "팀장")))
                .isInstanceOf(OrgException.class);
        validateFields(fields, Map.of("organizationId", "org"));
    }

    @Test void newCommonCodeAppearsAndItsPolicyCanBeSaved() throws Exception {
        var group = UUID.randomUUID();
        when(mapper.codeGroup(tenant)).thenReturn(group);
        when(mapper.activeTypes(tenant)).thenReturn(List.of(new AppointmentMapper.CodeType("PROMOTION", "승진")));
        when(mapper.savePolicy(tenant, "PROMOTION", "{\"gradeName\":\"REQUIRED\"}", 0, admin.accountId())).thenReturn(1);

        var settings = types.view(admin);
        assertThat(settings.codeGroupId()).isEqualTo(group);
        assertThat(settings.types()).containsExactly(new Policy("PROMOTION", "승진", 0, Map.of()));
        assertThat(settings.catalog().stream().filter(field -> field.key().equals("gradeName")).findFirst().orElseThrow().types())
                .contains("PROMOTION");

        mvc(types).perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("""
                {"code":"PROMOTION","expectedVersion":0,"fields":{"gradeName":"REQUIRED"}}
                """))).andExpect(status().isOk());
        verify(mapper).savePolicy(tenant, "PROMOTION", "{\"gradeName\":\"REQUIRED\"}", 0, admin.accountId());
    }

    @Test void policyForAnInactiveOrUnknownCommonCodeIsRejected() {
        assertThatThrownBy(() -> types.policy(tenant, "DISABLED")).isInstanceOf(OrgException.class);
    }

    private MockMvc mvc(AppointmentTypes service) {
        return MockMvcBuilders.standaloneSetup(new AppointmentController(service, mock(EmployeeAppointmentService.class)))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    private String body(String rows) { return "{\"commandId\":\"" + commandId + "\",\"types\":[" + rows + "]}"; }
}
