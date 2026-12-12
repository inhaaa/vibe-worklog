package kr.tna.overtime;

import java.time.LocalDate;
import kr.tna.org.OrgCommands;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OvertimeControllerTest {
    @Test
    void initialListQueriesLeapMonthOnceAndRespectsClearedOrOneSidedDates() throws Exception {
        var directory = mock(OvertimeDirectory.class);
        var dates = mock(OrgCommands.class);
        when(dates.today()).thenReturn(LocalDate.of(2028, 2, 12));
        var mvc = MockMvcBuilders.standaloneSetup(new OvertimeController(directory, null, dates))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();

        mvc.perform(get("/admin/overtime")).andExpect(status().isOk());
        verify(directory).company(null, LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29), "", "", 0);
        mvc.perform(get("/admin/overtime").param("from", "").param("to", "").param("page", "2"))
                .andExpect(status().isOk());
        verify(directory).company(null, null, null, "", "", 2);
        mvc.perform(get("/admin/overtime").param("to", "2027-01-01")).andExpect(status().isOk());
        verify(directory).company(null, null, LocalDate.of(2027, 1, 1), "", "", 0);
        verifyNoMoreInteractions(directory);
    }
}
