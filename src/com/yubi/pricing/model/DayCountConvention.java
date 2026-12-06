package com.yubi.pricing.model;

/**
 * Supported fixed-income day-count conventions for accrued interest
 * and discount factor time-fraction calculations.
 */
public enum DayCountConvention {
    ACT_360,
    ACT_365F,
    THIRTY_360_US,
    ACT_ACT_ICMA
}
