import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.stream.IntStream;

/** Run with the same JDK and application class path as the import, without a database. */
public final class DemoWeeklyHoursTest {
    public static void main(String[] args) {
        for (var monday : new String[]{"2026-11-02", "2026-11-30", "2026-12-07"}) {
            for (var example : Map.of("99999", 50, "26001", 52, "26002", 55, "26003", 40, "25001", 48,
                    "20260004", 50, "20260001", 52, "20260002", 55, "20260003", 40, "20250001", 48).entrySet()) {
                int minutes = IntStream.range(0, 5).map(i -> 480 + DemoWeeklyHours.extraMinutes(
                        example.getKey(), LocalDate.parse(monday).plusDays(i))).sum();
                check(minutes == example.getValue() * 60, monday + " " + example.getKey());
            }
        }
        var start = LocalTime.of(9, 0);
        var end = LocalTime.of(18, 0);
        check(DemoWeeklyHours.span(start, end, null, 120).end().equals(LocalTime.of(20, 0)), "추가 실근로");
        check(DemoWeeklyHours.span(start, end, "FULL", 120) == null, "종일 휴가");
        check(DemoWeeklyHours.span(start, end, "AM", 120).start().equals(LocalTime.of(13, 30)), "오전 반차");
        check(DemoWeeklyHours.span(start, end, "PM", 120).end().equals(LocalTime.of(13, 30)), "오후 반차");
        check(DemoWeeklyHours.span(start, LocalTime.of(22, 0), null, 180).end().equals(LocalTime.of(22, 0)), "자정 통과 차단");
        check(!DemoWeeklyHours.allowed("jdbc:postgresql://db:5432/worklog_demo", "local-demo"), "다른 프로필");
        check(!DemoWeeklyHours.allowed("jdbc:postgresql://db:5432/worklog_demo_other", "public-demo"), "다른 DB");
        check(!DemoWeeklyHours.allowed("jdbc:postgresql://prod:5432/worklog_demo", "public-demo"), "다른 호스트");
        check(!DemoWeeklyHours.allowed("jdbc:postgresql://db:5432/worklog_demo_seed26_rehearsal", "public-demo"), "이전 복원본 차단");
        check(DemoWeeklyHours.allowed("jdbc:postgresql://db:5432/worklog_demo_weekly_20261212", "public-demo"), "독립 복원");
        check(DemoWeeklyHours.allowed("jdbc:postgresql://db:5432/worklog_demo", "public-demo"), "공개 데모");
        check(DemoWeeklyHours.fullWeek(LocalDate.parse("2026-11-30"), 0), "월경계 주 포함");
        check(!DemoWeeklyHours.fullWeek(LocalDate.parse("2026-10-26"), 0), "첫 부분 주 제외");
        check(!DemoWeeklyHours.fullWeek(LocalDate.parse("2026-12-28"), 0), "마지막 부분 주 제외");
        check(!DemoWeeklyHours.fullWeek(LocalDate.parse("2026-12-07"), 1), "미확정일이 있는 주 제외");
        check(DemoWeeklyHours.hasMonthlyWork(105, 2240, 105), "전체 사원 실근로");
        check(!DemoWeeklyHours.hasMonthlyWork(104, 2240, 105), "누락 사원");
        check(!DemoWeeklyHours.hasMonthlyWork(105, 0, 105), "실적 없는 달");
        System.out.println("DEMO_WEEKLY_TEST_OK");
    }

    private static void check(boolean result, String name) {
        if (!result) throw new AssertionError(name);
    }
}
