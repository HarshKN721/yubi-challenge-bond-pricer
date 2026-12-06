package com.yubi.pricing.engine;

import com.yubi.pricing.engine.CashFlowSchedule.CashFlow;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.PricingResult;
import com.yubi.pricing.model.YieldCurve;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * Deterministic, high-throughput bond pricing engine computing clean/dirty price,
 * accrued interest, YTM (Newton-Raphson + bisection fallback), duration, convexity,
 * DV01, and price elasticity of demand.
 */
public final class BondPricer {

    private static final int OUTPUT_SCALE = 8;
    private static final double YTM_MIN = -0.50;
    private static final double YTM_MAX = 2.00;
    private static final double YTM_TOLERANCE = 1e-12;
    private static final int MAX_ITERATIONS = 100;

    private BondPricer() {}

    /**
     * Prices a bond given an annualized yield-to-maturity {@code ytm}.
     */
    public static PricingResult priceFromYield(BondTermSheet bond, LocalDate settlementDate, BigDecimal ytm) {
        List<CashFlow> flows = CashFlowSchedule.generate(bond, settlementDate);
        if (flows.isEmpty()) {
            throw new IllegalArgumentException("No future cash flows after settlementDate " + settlementDate);
        }

        double y = ytm.doubleValue();
        int m = bond.isZeroCoupon() ? 1 : bond.frequency();
        if (1.0 + y / m <= 0.0) {
            throw new IllegalArgumentException("Yield implies non-positive compounding factor: " + ytm);
        }

        BigDecimal accrued = CashFlowSchedule.accruedInterest(bond, settlementDate, flows);

        double dirty = 0.0;
        double weightedTime = 0.0;
        double convexitySum = 0.0;
        double cumulativeYears = 0.0;

        for (int i = 0; i < flows.size(); i++) {
            CashFlow cf = flows.get(i);
            LocalDate accrualStart = (i == 0) ? settlementDate : cf.periodStart();
            BigDecimal dt = DayCountCalculator.yearFraction(
                    accrualStart, cf.paymentDate(), cf.periodStart(), cf.paymentDate(), m, bond.dayCount()
            );
            cumulativeYears += dt.doubleValue();

            double periods = m * cumulativeYears;
            double df = StrictMath.pow(1.0 + y / m, -periods);
            double pv = cf.totalAmount().doubleValue() * df;

            dirty += pv;
            weightedTime += cumulativeYears * pv;
            convexitySum += pv * cumulativeYears * (cumulativeYears + 1.0 / m);
        }

        BigDecimal dirtyBd = BigDecimal.valueOf(dirty).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
        BigDecimal cleanBd = dirtyBd.subtract(accrued).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
        BigDecimal accruedBd = accrued.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);

        double macDur = (dirty > 0.0) ? (weightedTime / dirty) : 0.0;
        double modDur = macDur / (1.0 + y / m);
        double conv = (dirty > 0.0) ? (convexitySum / (dirty * StrictMath.pow(1.0 + y / m, 2))) : 0.0;
        double dv01 = modDur * dirty * 0.0001;

        BigDecimal projectedDemand = ElasticityModel.projectedDemand(bond, cleanBd);
        BigDecimal localElasticity = ElasticityModel.pointElasticity(bond, cleanBd);

        return new PricingResult(
                bond.bondId(),
                dirtyBd,
                cleanBd,
                accruedBd,
                ytm.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(macDur).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(modDur).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(conv).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(dv01).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                projectedDemand.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                localElasticity.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN)
        );
    }

    /**
     * Solves for annualized Yield-to-Maturity given a target clean price using
     * Newton-Raphson with a guaranteed bisection fallback.
     */
    public static BigDecimal solveYieldToMaturity(BondTermSheet bond, LocalDate settlementDate, BigDecimal targetCleanPrice) {
        List<CashFlow> flows = CashFlowSchedule.generate(bond, settlementDate);
        if (flows.isEmpty()) {
            throw new IllegalArgumentException("No future cash flows after settlementDate " + settlementDate);
        }
        BigDecimal accrued = CashFlowSchedule.accruedInterest(bond, settlementDate, flows);
        double targetDirty = targetCleanPrice.add(accrued).doubleValue();

        // Initial guess: current yield approximation
        double y = bond.couponRate().doubleValue();
        double low = YTM_MIN;
        double high = YTM_MAX;

        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            PricingResult res = priceFromYield(bond, settlementDate, BigDecimal.valueOf(y));
            double diff = res.dirtyPrice().doubleValue() - targetDirty;
            if (Math.abs(diff) < YTM_TOLERANCE) {
                return BigDecimal.valueOf(y).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
            }

            // Update bracket
            if (diff > 0) {
                low = Math.max(low, y);
            } else {
                high = Math.min(high, y);
            }

            // Analytical derivative dP/dy = -ModifiedDuration * DirtyPrice
            double dPdy = -res.modifiedDuration().doubleValue() * res.dirtyPrice().doubleValue();
            double nextY = (Math.abs(dPdy) > 1e-12) ? (y - diff / dPdy) : (0.5 * (low + high));

            // If Newton step jumps outside bracket, bisect safely
            if (nextY <= low || nextY >= high || Double.isNaN(nextY)) {
                nextY = 0.5 * (low + high);
            }
            y = nextY;
        }

        return BigDecimal.valueOf(0.5 * (low + high)).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
    }

    /**
     * Prices a bond against a {@link YieldCurve} plus a constant Z-spread (as decimal, e.g., 0.005 for 50 bps).
     */
    public static PricingResult priceFromCurve(
            BondTermSheet bond,
            LocalDate settlementDate,
            YieldCurve curve,
            double zSpreadDecimal
    ) {
        List<CashFlow> flows = CashFlowSchedule.generate(bond, settlementDate);
        if (flows.isEmpty()) {
            throw new IllegalArgumentException("No future cash flows after settlementDate " + settlementDate);
        }

        int m = bond.isZeroCoupon() ? 1 : bond.frequency();
        BigDecimal accrued = CashFlowSchedule.accruedInterest(bond, settlementDate, flows);

        double dirty = 0.0;
        double weightedTime = 0.0;
        double convexitySum = 0.0;
        double cumulativeYears = 0.0;

        for (int i = 0; i < flows.size(); i++) {
            CashFlow cf = flows.get(i);
            LocalDate accrualStart = (i == 0) ? settlementDate : cf.periodStart();
            BigDecimal dt = DayCountCalculator.yearFraction(
                    accrualStart, cf.paymentDate(), cf.periodStart(), cf.paymentDate(), m, bond.dayCount()
            );
            cumulativeYears += dt.doubleValue();

            double spot = curve.spotRateAt(cumulativeYears) + zSpreadDecimal;
            if (1.0 + spot / m <= 0.0) {
                throw new IllegalArgumentException("Spot + Z-spread implies non-positive compounding factor");
            }
            double periods = m * cumulativeYears;
            double df = StrictMath.pow(1.0 + spot / m, -periods);
            double pv = cf.totalAmount().doubleValue() * df;

            dirty += pv;
            weightedTime += cumulativeYears * pv;
            convexitySum += pv * cumulativeYears * (cumulativeYears + 1.0 / m);
        }

        BigDecimal dirtyBd = BigDecimal.valueOf(dirty).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
        BigDecimal cleanBd = dirtyBd.subtract(accrued).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
        BigDecimal accruedBd = accrued.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
        BigDecimal impliedYtm = solveYieldToMaturity(bond, settlementDate, cleanBd);

        double y = impliedYtm.doubleValue();
        double macDur = (dirty > 0.0) ? (weightedTime / dirty) : 0.0;
        double modDur = macDur / (1.0 + y / m);
        double conv = (dirty > 0.0) ? (convexitySum / (dirty * StrictMath.pow(1.0 + y / m, 2))) : 0.0;
        double dv01 = modDur * dirty * 0.0001;

        BigDecimal projectedDemand = ElasticityModel.projectedDemand(bond, cleanBd);
        BigDecimal localElasticity = ElasticityModel.pointElasticity(bond, cleanBd);

        return new PricingResult(
                bond.bondId(),
                dirtyBd,
                cleanBd,
                accruedBd,
                impliedYtm,
                BigDecimal.valueOf(macDur).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(modDur).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(conv).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(dv01).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                projectedDemand.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN),
                localElasticity.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN)
        );
    }

    /**
     * Solves for the zero-volatility spread (Z-spread, as decimal) over {@code curve}
     * matching {@code targetCleanPrice} using bisection over [-0.25, +1.00].
     */
    public static BigDecimal solveZSpread(
            BondTermSheet bond,
            LocalDate settlementDate,
            YieldCurve curve,
            BigDecimal targetCleanPrice
    ) {
        double low = -0.25;
        double high = 1.00;
        double target = targetCleanPrice.doubleValue();

        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            double mid = 0.5 * (low + high);
            double cleanMid = priceFromCurve(bond, settlementDate, curve, mid).cleanPrice().doubleValue();
            double diff = cleanMid - target;
            if (Math.abs(diff) < YTM_TOLERANCE) {
                return BigDecimal.valueOf(mid).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
            }
            if (diff > 0) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return BigDecimal.valueOf(0.5 * (low + high)).setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
    }
}
