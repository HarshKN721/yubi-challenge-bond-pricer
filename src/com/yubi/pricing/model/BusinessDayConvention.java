package com.yubi.pricing.model;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Set;

/**
 * Business-day roll conventions with built-in Indian fixed-income (NSE/RBI)
 * fixed holiday awareness and T+1 settlement date helpers.
 */
public enum BusinessDayConvention {
    UNADJUSTED,
    FOLLOWING,
    MODIFIED_FOLLOWING,
    PRECEDING;

    private static final Set<MonthDay> INDIA_FIXED_HOLIDAYS = Set.of(
            MonthDay.of(1, 26),  // Republic Day
            MonthDay.of(5, 1),   // Maharashtra Day
            MonthDay.of(8, 15),  // Independence Day
            MonthDay.of(10, 2),  // Gandhi Jayanti
            MonthDay.of(12, 25)  // Christmas
    );

    public LocalDate adjust(LocalDate date) {
        if (this == UNADJUSTED || isBusinessDay(date)) {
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

    /**
     * Computes T+n settlement date skipping weekends and Indian fixed market holidays.
     */
    public static LocalDate addBusinessDays(LocalDate tradeDate, int days) {
        LocalDate d = tradeDate;
        int added = 0;
        while (added < days) {
            d = d.plusDays(1);
            if (isBusinessDay(d)) {
                added++;
            }
        }
        return d;
    }

    public static boolean isWeekend(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY;
    }

    public static boolean isBusinessDay(LocalDate date) {
        return !isWeekend(date) && !INDIA_FIXED_HOLIDAYS.contains(MonthDay.from(date));
    }

    private static LocalDate nextBusinessDay(LocalDate date) {
        LocalDate d = date;
        while (!isBusinessDay(d)) {
            d = d.plusDays(1);
        }
        return d;
    }

    private static LocalDate prevBusinessDay(LocalDate date) {
        LocalDate d = date;
        while (!isBusinessDay(d)) {
            d = d.minusDays(1);
        }
        return d;
    }
}
