package kr.tna.worktime;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CheckoutReturnTest {
    @Test
    void acceptsOnlyTheSelectedDayOrAnInclusiveRangeContainingIt() {
        String prefix = "/company/attendance?view=checkout&status=ALL&page=1&";
        String range = prefix + "from=2026-12-30&to=2027-01-01";
        LocalDate start = LocalDate.of(2026, 12, 30);
        for (int i = 0; i <= 2; i++) assertEquals(range, MonthCloseReviewReturn.day(range, start.plusDays(i)));
        assertNull(MonthCloseReviewReturn.day(range, start.minusDays(1)));
        assertNull(MonthCloseReviewReturn.day(range, start.plusDays(3)));
        assertNull(MonthCloseReviewReturn.day(range + "&date=" + start, start));
        assertNull(MonthCloseReviewReturn.day(range + "&to=" + start, start));
        assertNull(MonthCloseReviewReturn.day(prefix + "from=2026-11-31&to=2027-01-01", start));
        assertNull(MonthCloseReviewReturn.day(prefix + "from=" + start, start));
        String single = prefix + "date=" + start;
        assertEquals(single, MonthCloseReviewReturn.day(single, start));
        assertNull(MonthCloseReviewReturn.day(single, start.plusDays(1)));
    }
}
