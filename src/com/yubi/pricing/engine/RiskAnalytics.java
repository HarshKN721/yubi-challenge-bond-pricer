package com.yubi.pricing.engine;

import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.PricingResult;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Advanced fixed-income risk analytics: parallel yield shock ladders,
 * Duration+Convexity Taylor approximation audit, and Callable Yield-to-Call / Yield-to-Worst.
 */
public final class RiskAnalytics {

    public record ShockPoint(
            int shockBps,
            double shockedYield,
            double exactCleanPrice,
            double taylorApproxPrice,
            double approxError,
            double projectedDemand
    ) {}

    public record CallScheduleEntry(LocalDate callDate, BigDecimal callPrice) {}

    public record CallableMetrics(
            double yieldToMaturity,
            double yieldToCall,
            double yieldToWorst,
            boolean callActive
    ) {}

    private RiskAnalytics() {}

    /**
     * Generates a yield-shock ladder (e.g. -200 to +200 bps) comparing exact repricing
     * against the 2nd-order Duration+Convexity Taylor expansion.
     */
    public static List<ShockPoint> shockLadder(
            BondTermSheet bond,
            LocalDate settlementDate,
            BigDecimal baseYield,
            int[] shocksBps
    ) {
        PricingResult base = BondPricer.priceFromYield(bond, settlementDate, baseYield);
        double p0 = base.dirtyPrice().doubleValue();
        double clean0 = base.cleanPrice().doubleValue();
        double modDur = base.modifiedDuration().doubleValue();
        double conv = base.convexity().doubleValue();

        List<ShockPoint> ladder = new ArrayList<>(shocksBps.length);
        for (int bps : shocksBps) {
            double dy = bps / 10_000.0;
            BigDecimal shockedY = baseYield.add(BigDecimal.valueOf(dy));
            PricingResult shocked = BondPricer.priceFromYield(bond, settlementDate, shockedY);

            double dP = p0 * (-modDur * dy + 0.5 * conv * dy * dy);
            double approxClean = clean0 + dP;
            double exactClean = shocked.cleanPrice().doubleValue();

            ladder.add(new ShockPoint(
                    bps,
                    shockedY.doubleValue(),
                    exactClean,
                    approxClean,
                    exactClean - approxClean,
                    shocked.projectedDemand().doubleValue()
            ));
        }
        return ladder;
    }

    /**
     * Computes Yield-to-Maturity, Yield-to-Call (given callDate and callPrice),
     * and Yield-to-Worst = min(YTM, YTC).
     */
    public static CallableMetrics callableMetrics(
            BondTermSheet bond,
            LocalDate settlementDate,
            BigDecimal marketCleanPrice,
            LocalDate callDate,
            BigDecimal callPrice
    ) {
        double ytm = BondPricer.solveYieldToMaturity(bond, settlementDate, marketCleanPrice).doubleValue();
        if (callDate == null || !callDate.isAfter(settlementDate) || !callDate.isBefore(bond.maturityDate())) {
            return new CallableMetrics(ytm, ytm, ytm, false);
        }

        // Construct an equivalent truncated bond maturing at callDate with redemption scaled to callPrice
        BondTermSheet callBond = new BondTermSheet(
                bond.bondId() + "-CALL",
                callPrice,
                bond.couponRate().multiply(bond.faceValue(), DayCountCalculator.MC)
                        .divide(callPrice, DayCountCalculator.MC),
                bond.frequency(),
                bond.issueDate(),
                callDate,
                bond.dayCount(),
                bond.businessDay(),
                bond.baseDemand(),
                bond.elasticityK()
        );
        double ytc = BondPricer.solveYieldToMaturity(callBond, settlementDate, marketCleanPrice).doubleValue();
        double ytw = Math.min(ytm, ytc);
        return new CallableMetrics(ytm, ytc, ytw, ytc < ytm);
    }

    /**
     * Evaluates true Yield-to-Worst across a multi-date call schedule and maturity:
     * YTW = min(YTM, YTC_1, ..., YTC_n). (Deterministic YTW; not option-adjusted OAS.)
     */
    public static CallableMetrics callableScheduleMetrics(
            BondTermSheet bond,
            LocalDate settlementDate,
            BigDecimal marketCleanPrice,
            List<CallScheduleEntry> schedule
    ) {
        double ytm = BondPricer.solveYieldToMaturity(bond, settlementDate, marketCleanPrice).doubleValue();
        double minYtc = ytm;
        boolean callActive = false;

        if (schedule != null) {
            for (CallScheduleEntry entry : schedule) {
                if (entry.callDate() != null && entry.callDate().isAfter(settlementDate)
                        && entry.callDate().isBefore(bond.maturityDate())) {
                    CallableMetrics single = callableMetrics(
                            bond, settlementDate, marketCleanPrice, entry.callDate(), entry.callPrice());
                    if (single.yieldToCall() < minYtc) {
                        minYtc = single.yieldToCall();
                        callActive = true;
                    }
                }
            }
        }
        return new CallableMetrics(ytm, minYtc, Math.min(ytm, minYtc), callActive);
    }

    /**
     * Computes central finite-difference DV01 (price change for +/- 1 bp yield move)
     * to empirically audit analytical Modified Duration DV01.
     */
    public static BigDecimal finiteDiffDv01(BondTermSheet bond, LocalDate settlementDate, BigDecimal baseYield) {
        BigDecimal bp = new BigDecimal("0.0001");
        double pUp = BondPricer.priceFromYield(bond, settlementDate, baseYield.add(bp)).dirtyPrice().doubleValue();
        double pDown = BondPricer.priceFromYield(bond, settlementDate, baseYield.subtract(bp)).dirtyPrice().doubleValue();
        return BigDecimal.valueOf((pDown - pUp) * 0.5).setScale(8, RoundingMode.HALF_EVEN);
    }
}
