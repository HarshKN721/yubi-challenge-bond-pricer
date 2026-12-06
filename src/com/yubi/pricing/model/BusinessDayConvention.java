package com.yubi.pricing.model;

import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * Business-day roll conventions for adjusting coupon payment dates
 * that fall on weekends (Saturday or Sunday).
 */
public enum BusinessDayConvention {
    UNADJUSTED,
    FOLLOWING,
    MODIFIED_FOLLOWING,
    PRECEDING;

    public LocalDate adjust(LocalDate date) {
        if (this == UNADJUSTED || !isWeekend(date)) {
            return date;
        }
        return switch (this) {
            case UNADJUSTED -> date;
            case FOLLOWING -> nextBusinessDay(date);
            case PRECEDING -> prevBusinessDay(date);
            case MODIFIED_FOLLOWING -> {
                LocalDate forward = nextBusinessDay(date);
                yield (forward.getMonthValue() != date.getMonthValue())
                        ? prevBusinessDay(date)
                        : forward;
            }
        };
    }

    public static boolean isWeekend(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY;
    }

    private static LocalDate nextBusinessDay(LocalDate date) {
        LocalDate d = date;
        while (isWeekend(d)) {
            d = d.plusDays(1);
        }
        return d;
    }

    private static LocalDate prevBusinessDay(LocalDate date) {
        LocalDate d = date;
        while (isWeekend(d)) {
            d = d.minusDays(1);
        }
        return d;
    }
}
