package kr.tna.org;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import kr.tna.common.auth.TnaPrincipal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminPersonnelHistoryControllerTest {
    private final UUID tenant = UUID.randomUUID();
    private final TnaPrincipal admin = new TnaPrincipal(tenant, UUID.randomUUID(), UUID.randomUUID(), 0,
            Set.of("ATTENDANCE_ADMIN"), Instant.EPOCH);
    private final OrgCommands commands = mock(OrgCommands.class);
    private final AdminPersonnelHistoryMapper history = mock(AdminPersonnelHistoryMapper.class);
    private final PublicDemoIdentityGuard demo = mock(PublicDemoIdentityGuard.class);
    private final AdminPersonnelHistoryController controller = new AdminPersonnelHistoryController(commands, history, demo);

    @Test
    void readsCurrentTenantUnderSharedAuthorizationAndKeepsTheSearchPage() {
        var row = new AdminPersonnelHistoryMapper.Row(UUID.randomUUID(), Instant.EPOCH, UUID.randomUUID(),
                "26001", "가상 사원", "family", "UPDATE", "가상 관리자", "이름 오기 정정",
                "[{\"field\":\"가족 이름\",\"before\":\"등록\",\"after\":\"변경\"}]");
        when(commands.readShared(eq(admin), any())).thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(history.list(tenant, "26001", 50)).thenReturn(Collections.nCopies(51, row));

        var view = controller.index(admin, " 26001 ", 2);

        assertEquals("admin-personnel-history", view.getViewName());
        var visible = (List<?>) view.getModel().get("rows");
        var saved = assertInstanceOf(AdminPersonnelHistoryController.Row.class, visible.getFirst());
        assertEquals(row.id(), saved.id());
        assertEquals(List.of(new PersonnelFieldChanges.Field("가족 이름", "등록", "변경")), saved.fields());
        assertEquals(1, visible.stream().distinct().count());
        assertEquals(50, visible.size());
        assertEquals("26001", view.getModel().get("keyword"));
        assertEquals(2, view.getModel().get("page"));
        assertEquals(true, view.getModel().get("hasNext"));
        verify(commands).readShared(eq(admin), any());
        verify(history).list(tenant, "26001", 50);
    }

    @Test
    void oldMetadataWithoutRecordedFieldsIsNotReconstructed() {
        var row = new AdminPersonnelHistoryMapper.Row(UUID.randomUUID(), Instant.EPOCH, UUID.randomUUID(),
                "26001", "현재 사원명", "basic", "UPDATE", "가상 관리자", "기존 수정", null);
        when(commands.readShared(eq(admin), any())).thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(history.list(tenant, "", 0)).thenReturn(List.of(row));

        var rows = (List<?>) controller.index(admin, "", 1).getModel().get("rows");
        assertTrue(assertInstanceOf(AdminPersonnelHistoryController.Row.class, rows.getFirst()).fields().isEmpty());
    }

    @Test
    void familyDeltaRetainsRelationshipButMasksPersonalValuesAndLegacyDetails() {
        var before = new EmployeePersonalDetailsData.Entry(UUID.randomUUID(), "FAMILY", "배우자", "기존 자유 상세",
                null, null, 1, "기존 합성 가족", LocalDate.of(1988, 2, 3), null, null, null);
        var after = new EmployeePersonalDetailsData.Entry(UUID.randomUUID(), "FAMILY", "부모", null,
                null, null, 2, "변경 합성 가족", LocalDate.of(1968, 9, 8), null, null, null);
        var changes = new PersonnelFieldChanges();
        changes.entry(before, after);

        assertEquals(List.of(
                new PersonnelFieldChanges.Field("가족 관계", "배우자", "부모"),
                new PersonnelFieldChanges.Field("기존 가족 상세", "등록", null),
                new PersonnelFieldChanges.Field("가족 이름", "등록", "변경"),
                new PersonnelFieldChanges.Field("가족 생년월일", "등록", "변경")),
                changes.state(Map.of("section", "FAMILY")).get("fields"));
    }

    @Test
    void privateEntryDeltasMaskFreeTextAndRetainTypedEducationChanges() {
        var changes = new PersonnelFieldChanges();
        changes.entry(null, new EmployeePersonalDetailsData.Entry(UUID.randomUUID(), "EDUCATION", "합성 학교",
                AdminPersonnelTabService.ENTRY_PREFIX + "합성 기존 상세", null, null, 1,
                null, null, "BACHELOR", "합성 전공", "GRADUATED"));
        changes.entry(null, new EmployeePersonalDetailsData.Entry(UUID.randomUUID(), "QUALIFICATION", "합성 자격",
                AdminPersonnelTabService.ENTRY_PREFIX + "합성 기관", null, null, 2, null, null, null, null, null));
        changes.entry(null, new EmployeePersonalDetailsData.Entry(UUID.randomUUID(), "LANGUAGE", "합성 시험",
                AdminPersonnelTabService.ENTRY_PREFIX + "합성 점수", null, null, 3, null, null, null, null, null));

        assertEquals(List.of(
                new PersonnelFieldChanges.Field("학교명", null, "등록"),
                new PersonnelFieldChanges.Field("학력구분", null, "학사"),
                new PersonnelFieldChanges.Field("전공", null, "등록"),
                new PersonnelFieldChanges.Field("학적상태", null, "졸업"),
                new PersonnelFieldChanges.Field("기존 상세", null, "등록"),
                new PersonnelFieldChanges.Field("자격명", null, "등록"),
                new PersonnelFieldChanges.Field("발급기관", null, "등록"),
                new PersonnelFieldChanges.Field("언어·시험명", null, "등록"),
                new PersonnelFieldChanges.Field("등급 또는 점수", null, "등록")), changes.state(Map.of()).get("fields"));
    }

    @Test
    void preventsSharedDemoFromReadingReasons() {
        when(demo.publicDemo()).thenReturn(true);

        assertEquals(403, assertThrows(OrgException.class, () -> controller.index(admin, "", 1)).status());
        verifyNoInteractions(commands, history);
    }

    @Test
    void rejectsAnInvalidPageBeforeQuerying() {
        assertEquals(422, assertThrows(OrgException.class, () -> controller.index(admin, "", 0)).status());
        verifyNoInteractions(history);
    }
}
