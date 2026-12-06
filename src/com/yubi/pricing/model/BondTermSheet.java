package com.yubi.pricing.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Immutable representation of a fixed-income bond term sheet.
 *
 * @param bondId       Unique instrument identifier
 * @param faceValue    Par / notional principal amount (must be > 0)
 * @param couponRate   Annualized coupon rate as decimal (e.g., 0.075 for 7.5%)
 * @param frequency    Coupon payments per year (0 for zero-coupon, 1, 2, 4, or 12)
 * @param issueDate    Dated / issue date of the bond
 * @param maturityDate Final redemption date (must be after issueDate)
 * @param dayCount     Day-count convention for accrued interest and discounting
 * @param businessDay  Business-day roll convention for weekend coupon dates
 * @param baseDemand   Baseline institutional demand (in units) at par for elasticity modeling
 * @param elasticityK  Price elasticity coefficient (typically negative, e.g., -1.5)
 */
public record BondTermSheet(
        String bondId,
        BigDecimal faceValue,
        BigDecimal couponRate,
        int frequency,
        LocalDate issueDate,
        LocalDate maturityDate,
        DayCountConvention dayCount,
        BusinessDayConvention businessDay,
        BigDecimal baseDemand,
        BigDecimal elasticityK
) {
    public BondTermSheet {
        Objects.requireNonNull(bondId, "bondId must not be null");
        Objects.requireNonNull(faceValue, "faceValue must not be null");
        Objects.requireNonNull(couponRate, "couponRate must not be null");
        Objects.requireNonNull(issueDate, "issueDate must not be null");
        Objects.requireNonNull(maturityDate, "maturityDate must not be null");
        Objects.requireNonNull(dayCount, "dayCount must not be null");
        Objects.requireNonNull(businessDay, "businessDay must not be null");
        Objects.requireNonNull(baseDemand, "baseDemand must not be null");
        Objects.requireNonNull(elasticityK, "elasticityK must not be null");

        if (faceValue.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("faceValue must be positive");
        }
        if (couponRate.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("couponRate must be non-negative");
        }
        if (frequency != 0 && frequency != 1 && frequency != 2 && frequency != 4 && frequency != 12) {
            throw new IllegalArgumentException("frequency must be 0, 1, 2, 4, or 12");
        }
        if (!maturityDate.isAfter(issueDate)) {
            throw new IllegalArgumentException("maturityDate must be strictly after issueDate");
        }
    }

    /**
     * Convenience constructor defaulting to {@link BusinessDayConvention#UNADJUSTED}.
     */
    public BondTermSheet(
            String bondId,
            BigDecimal faceValue,
            BigDecimal couponRate,
            int frequency,
            LocalDate issueDate,
            LocalDate maturityDate,
            DayCountConvention dayCount,
            BigDecimal baseDemand,
            BigDecimal elasticityK
    ) {
        this(bondId, faceValue, couponRate, frequency, issueDate, maturityDate,
                dayCount, BusinessDayConvention.UNADJUSTED, baseDemand, elasticityK);
    }

    public boolean isZeroCoupon() {
        return frequency == 0 || couponRate.compareTo(BigDecimal.ZERO) == 0;
    }
}
