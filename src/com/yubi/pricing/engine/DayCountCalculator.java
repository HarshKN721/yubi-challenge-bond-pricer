package com.yubi.pricing.engine;

import com.yubi.pricing.model.DayCountConvention;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Deterministic day-count fraction calculator using 20-digit HALF_EVEN precision.
 */
public final class DayCountCalculator {

    public static final MathContext MC = new MathContext(20, RoundingMode.HALF_EVEN);
    private static final BigDecimal DAYS_360 = BigDecimal.valueOf(360);
    private static final BigDecimal DAYS_365 = BigDecimal.valueOf(365);

    private DayCountCalculator() {}

    /**
     * Computes the year fraction between {@code start} (inclusive) and {@code end} (exclusive)
     * within a coupon period {@code [periodStart, periodEnd]}.
     */
    public static BigDecimal yearFraction(
            LocalDate start,
            LocalDate end,
            LocalDate periodStart,
            LocalDate periodEnd,
            int frequency,
            DayCountConvention convention
    ) {
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("end date must not precede start date");
        }
        if (start.equals(end)) {
            return BigDecimal.ZERO;
        }

        return switch (convention) {
            case ACT_360 -> {
                long days = ChronoUnit.DAYS.between(start, end);
                yield BigDecimal.valueOf(days).divide(DAYS_360, MC);
            }
            case ACT_365F -> {
                long days = ChronoUnit.DAYS.between(start, end);
                yield BigDecimal.valueOf(days).divide(DAYS_365, MC);
            }
            case THIRTY_360_US -> {
                int d1 = start.getDayOfMonth();
                int m1 = start.getMonthValue();
                int y1 = start.getYear();

                int d2 = end.getDayOfMonth();
                int m2 = end.getMonthValue();
                int y2 = end.getYear();

                if (d1 == 31) {
                    d1 = 30;
                }
                if (d2 == 31 && d1 == 30) {
                    d2 = 30;
                }

                long numerator = 360L * (y2 - y1) + 30L * (m2 - m1) + (d2 - d1);
                yield BigDecimal.valueOf(numerator).divide(DAYS_360, MC);
            }
            case ACT_ACT_ICMA -> {
                long actualDays = ChronoUnit.DAYS.between(start, end);
                if (periodStart != null && periodEnd != null && periodEnd.isAfter(periodStart) && frequency > 0) {
                    long periodDays = ChronoUnit.DAYS.between(periodStart, periodEnd);
                    BigDecimal denom = BigDecimal.valueOf(periodDays).multiply(BigDecimal.valueOf(frequency), MC);
                    yield BigDecimal.valueOf(actualDays).divide(denom, MC);
                }
                yield BigDecimal.valueOf(actualDays).divide(DAYS_365, MC);
            }
        };
    }
}
