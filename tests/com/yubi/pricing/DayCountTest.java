package com.yubi.pricing;

import com.yubi.pricing.engine.DayCountCalculator;
import com.yubi.pricing.model.DayCountConvention;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DayCountTest {

    @Test
    void act360AndAct365FExactFractions() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 4, 1); // 90 days in non-leap year

        BigDecimal act360 = DayCountCalculator.yearFraction(start, end, start, end, 4, DayCountConvention.ACT_360);
        assertEquals(0, new BigDecimal("0.25").compareTo(act360));

        BigDecimal act365 = DayCountCalculator.yearFraction(start, end, start, end, 4, DayCountConvention.ACT_365F);
        assertEquals(90.0 / 365.0, act365.doubleValue(), 1e-12);
    }

    @Test
    void thirty360UsHandles31stDayAndLeapYear() {
        LocalDate d1 = LocalDate.of(2024, 1, 31);
        LocalDate d2 = LocalDate.of(2024, 3, 31);
        BigDecimal frac = DayCountCalculator.yearFraction(d1, d2, d1, d2, 2, DayCountConvention.THIRTY_360_US);
        // 30/360 US: Jan 31 -> 30, Mar 31 -> 30 => 60/360 = 1/6
        assertEquals(1.0 / 6.0, frac.doubleValue(), 1e-12);
    }

    @Test
    void actActIcmaHalfPeriodEqualsHalfYear() {
        LocalDate pStart = LocalDate.of(2024, 1, 15);
        LocalDate pEnd = LocalDate.of(2024, 7, 15); // 182 days (includes Feb 29, 2024)
        LocalDate mid = LocalDate.of(2024, 4, 15);   // 91 days

        BigDecimal frac = DayCountCalculator.yearFraction(pStart, mid, pStart, pEnd, 2, DayCountConvention.ACT_ACT_ICMA);
        assertEquals(0.25, frac.doubleValue(), 1e-12);
    }

    @Test
    void rejectsInvertedDates() {
        LocalDate d1 = LocalDate.of(2026, 5, 1);
        LocalDate d2 = LocalDate.of(2026, 4, 1);
        assertThrows(IllegalArgumentException.class, () ->
                DayCountCalculator.yearFraction(d1, d2, d1, d2, 2, DayCountConvention.ACT_365F));
    }
}
