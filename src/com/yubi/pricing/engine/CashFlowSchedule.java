package com.yubi.pricing.engine;

import com.yubi.pricing.model.BondTermSheet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Generates deterministic cash-flow schedules backward from maturity,
 * preserving end-of-month (EOM) conventions and handling stub periods.
 */
public final class CashFlowSchedule {

    public record CashFlow(
            LocalDate periodStart,
            LocalDate paymentDate,
            BigDecimal couponAmount,
            BigDecimal principalAmount
    ) {
        public BigDecimal totalAmount() {
            return couponAmount.add(principalAmount, DayCountCalculator.MC);
        }
    }

    private CashFlowSchedule() {}

    /**
     * Generates all scheduled cash flows strictly after {@code settlementDate},
     * along with the start date of the current accrual period.
     */
    public static List<CashFlow> generate(BondTermSheet bond, LocalDate settlementDate) {
        if (settlementDate.isBefore(bond.issueDate())) {
            throw new IllegalArgumentException("settlementDate cannot be before issueDate");
        }
        if (!settlementDate.isBefore(bond.maturityDate())) {
            return List.of();
        }

        if (bond.isZeroCoupon()) {
            LocalDate adjustedMaturity = bond.businessDay().adjust(bond.maturityDate());
            return List.of(new CashFlow(
                    bond.issueDate(),
                    adjustedMaturity,
                    BigDecimal.ZERO,
                    bond.faceValue()
            ));
        }

        int monthsPerPeriod = 12 / bond.frequency();
        boolean maturityIsEom = isEndOfMonth(bond.maturityDate());

        // Build coupon dates backward from maturity to preserve regular schedule & front stubs
        List<LocalDate> couponDates = new ArrayList<>();
        LocalDate cursor = bond.maturityDate();
        int step = 0;
        while (cursor.isAfter(bond.issueDate())) {
            couponDates.add(bond.businessDay().adjust(cursor));
            step++;
            LocalDate next = bond.maturityDate().minusMonths((long) step * monthsPerPeriod);
            if (maturityIsEom) {
                next = YearMonth.from(next).atEndOfMonth();
            }
            cursor = next;
        }
        Collections.reverse(couponDates);

        List<CashFlow> flows = new ArrayList<>();
        LocalDate prevDate = bond.issueDate();

        for (int i = 0; i < couponDates.size(); i++) {
            LocalDate payDate = couponDates.get(i);
            if (payDate.isAfter(settlementDate)) {
                BigDecimal periodFraction = DayCountCalculator.yearFraction(
                        prevDate, payDate, prevDate, payDate, bond.frequency(), bond.dayCount()
                );
                BigDecimal coupon = bond.faceValue()
                        .multiply(bond.couponRate(), DayCountCalculator.MC)
                        .multiply(periodFraction, DayCountCalculator.MC);
                BigDecimal principal = (i == couponDates.size() - 1) ? bond.faceValue() : BigDecimal.ZERO;
                flows.add(new CashFlow(prevDate, payDate, coupon, principal));
            }
            prevDate = payDate;
        }

        return flows;
    }

    /**
     * Computes accrued interest from the start of the active coupon period to {@code settlementDate}.
     */
    public static BigDecimal accruedInterest(BondTermSheet bond, LocalDate settlementDate, List<CashFlow> futureFlows) {
        if (bond.isZeroCoupon() || futureFlows.isEmpty()) {
            return BigDecimal.ZERO;
        }
        CashFlow currentPeriod = futureFlows.getFirst();
        if (!settlementDate.isAfter(currentPeriod.periodStart())) {
            return BigDecimal.ZERO;
        }
        BigDecimal accruedFraction = DayCountCalculator.yearFraction(
                currentPeriod.periodStart(),
                settlementDate,
                currentPeriod.periodStart(),
                currentPeriod.paymentDate(),
                bond.frequency(),
                bond.dayCount()
        );
        return bond.faceValue()
                .multiply(bond.couponRate(), DayCountCalculator.MC)
                .multiply(accruedFraction, DayCountCalculator.MC);
    }

    private static boolean isEndOfMonth(LocalDate date) {
        return date.getDayOfMonth() == date.lengthOfMonth();
    }
}
