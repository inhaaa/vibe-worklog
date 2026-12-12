package kr.tna.org;

import java.time.LocalDate;
import java.util.UUID;
import kr.tna.org.EmployeeOnboardingData.Action;
import kr.tna.org.EmployeeOnboardingData.State;
import kr.tna.org.EmployeeOnboardingData.Workspace;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EmployeeOnboardingControllerTest {
    private static final String HIRING = "/admin/employees/onboarding/hiring";
    private final EmployeeOnboardingService service = mock(EmployeeOnboardingService.class);
    private final OrgCommands dates = mock(OrgCommands.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new EmployeeOnboardingController(service, dates))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();

    @Test
    void initialListsIncludeTheEntireFollowingMonthEvenAcrossNewYear() throws Exception {
        when(dates.today()).thenReturn(LocalDate.of(2026, 12, 31));
        for (var workspace : Workspace.values()) {
            mvc.perform(get("/admin/employees/" + workspace.name().toLowerCase(java.util.Locale.ROOT)))
                    .andExpect(status().isOk());
            verify(service).view(null, "", null, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 31),
                    0, null, null, null, false, workspace);
        }
    }

    @Test
    void explicitEmptyRangeSurvivesPagingAndSave() throws Exception {
        mvc.perform(get("/admin/employees/hiring").queryParam("from", "").queryParam("to", "").queryParam("page", "1"))
                .andExpect(status().isOk());
        verify(service).view(null, "", null, null, null, 1, null, null, null, false, Workspace.HIRING);
        UUID id = UUID.randomUUID();
        when(service.save(isNull(), isNull(), any(), eq(true))).thenReturn(id);
        mvc.perform(post(HIRING).queryParam("from", "").queryParam("to", "")
                        .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 입력"))
                .andExpect(redirectedUrl("/admin/employees/hiring/" + id + "?from=&to="));
    }

    @Test
    void saveKeepsHiringFiltersInTheRedirect() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.save(isNull(), isNull(), any(), eq(true))).thenReturn(id);
        mvc.perform(post(HIRING).queryParam("q", "A+B 이름").queryParam("state", "PLANNED")
                        .queryParam("from", "2026-12-01").queryParam("to", "2026-12-31").queryParam("page", "2")
                        .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 입력"))
                .andExpect(status().isSeeOther())
                .andExpect(redirectedUrl("/admin/employees/hiring/" + id
                        + "?q=A%2BB+%EC%9D%B4%EB%A6%84&state=PLANNED&from=2026-12-01&to=2026-12-31&page=2"));
    }

    @Test
    void invalidSaveReloadsTheSameListContext() throws Exception {
        when(service.save(isNull(), isNull(), any(), eq(true))).thenThrow(OrgException.invalid("다시 입력해 주세요."));
        mvc.perform(post(HIRING).queryParam("q", "가상").queryParam("state", "PLANNED")
                        .queryParam("from", "2026-12-01").queryParam("page", "2")
                        .param("commandId", UUID.randomUUID().toString()).param("reason", "합성 입력"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(view().name("org/hiring"));
        verify(service).view(isNull(), eq("가상"), eq(State.PLANNED), eq(LocalDate.of(2026, 12, 1)),
                isNull(), eq(2), isNull(), any(), eq(Action.CREATE), eq(false), eq(Workspace.HIRING));
    }

    @Test
    void confirmedAppointmentCancellationAcceptsAnEmptyNoteAndKeepsTheListContext() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.cancel(isNull(), eq(id), any())).thenReturn(id);
        mvc.perform(post("/admin/employees/onboarding/appointments/{id}/cancel", id)
                        .queryParam("q", "가상").queryParam("state", "CONFIRMED")
                        .param("expectedVersion", "2").param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther())
                .andExpect(redirectedUrl("/admin/employees/appointments/" + id + "?q=%EA%B0%80%EC%83%81&state=CONFIRMED"));
    }

    @Test
    void hiringBatchReturnsToTheSameSearch() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(post(HIRING + "/batch").queryParam("q", "가상 채용").queryParam("state", "PLANNED")
                        .queryParam("from", "2026-12-02").queryParam("page", "1")
                        .param("rows", "[{\"id\":\"" + id + "\",\"expectedVersion\":0}]")
                        .param("action", "GENERATE_NUMBER").param("commandId", UUID.randomUUID().toString()))
                .andExpect(status().isSeeOther())
                .andExpect(redirectedUrl("/admin/employees/hiring?q=%EA%B0%80%EC%83%81+%EC%B1%84%EC%9A%A9&state=PLANNED&from=2026-12-02&page=1"));
    }
}
