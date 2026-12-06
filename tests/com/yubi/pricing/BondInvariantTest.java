package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import com.yubi.pricing.model.YieldCurve;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BondInvariantTest {

    @Test
    void parBondIdentityOnCouponDate() {
        LocalDate issue = LocalDate.of(2024, 5, 15);
        LocalDate maturity = LocalDate.of(2034, 5, 15);
        LocalDate settlementOnCoupon = LocalDate.of(2026, 5, 15);

        BondTermSheet bond = new BondTermSheet(
                "PAR-BOND", new BigDecimal("1000"), new BigDecimal("0.06"), 2,
                issue, maturity, DayCountConvention.THIRTY_360_US,
                new BigDecimal("5000"), new BigDecimal("-1.5")
        );

        PricingResult res = BondPricer.priceFromYield(bond, settlementOnCoupon, new BigDecimal("0.06"));
        assertEquals(1000.0, res.cleanPrice().doubleValue(), 1e-6);
        assertEquals(0.0, res.accruedInterest().doubleValue(), 1e-8);
    }

    @Test
    void zeroCouponParityMatchesClosedForm() {
        LocalDate issue = LocalDate.of(2025, 1, 1);
        LocalDate settlement = LocalDate.of(2026, 1, 1);
        LocalDate maturity = LocalDate.of(2028, 1, 1); // 730 days on ACT/365F = 2.0 years

        BondTermSheet zero = new BondTermSheet(
                "ZERO-2Y", new BigDecimal("1000"), BigDecimal.ZERO, 0,
                issue, maturity, DayCountConvention.ACT_365F,
                new BigDecimal("1000"), new BigDecimal("-1.0")
        );

        BigDecimal ytm = new BigDecimal("0.05");
        PricingResult res = BondPricer.priceFromYield(zero, settlement, ytm);
        double expected = 1000.0 / Math.pow(1.05, 2.0);
        assertEquals(expected, res.cleanPrice().doubleValue(), 1e-6);
    }

    @Test
    void cleanPlusAccruedEqualsDirtyAcrossConventions() {
        LocalDate settlement = LocalDate.of(2026, 7, 20);
        for (DayCountConvention dc : DayCountConvention.values()) {
            BondTermSheet bond = new BondTermSheet(
                    "ACCT-" + dc.name(), new BigDecimal("1000"), new BigDecimal("0.055"), 2,
                    LocalDate.of(2024, 5, 15), LocalDate.of(2030, 5, 15), dc,
                    new BigDecimal("1000"), new BigDecimal("-1.2")
            );
            PricingResult res = BondPricer.priceFromYield(bond, settlement, new BigDecimal("0.062"));
            assertEquals(
                    res.dirtyPrice().doubleValue(),
                    res.cleanPrice().add(res.accruedInterest()).doubleValue(),
                    1e-7,
                    "Accounting identity failed for " + dc
            );
        }
    }

    @Test
    void priceIsStrictlyDecreasingInYieldAndConvexityPositive() {
        BondTermSheet bond = new BondTermSheet(
                "MONO-10Y", new BigDecimal("1000"), new BigDecimal("0.05"), 2,
                LocalDate.of(2024, 1, 15), LocalDate.of(2034, 1, 15), DayCountConvention.ACT_ACT_ICMA,
                new BigDecimal("1000"), new BigDecimal("-1.5")
        );
        LocalDate settlement = LocalDate.of(2026, 4, 10);

        PricingResult lowY = BondPricer.priceFromYield(bond, settlement, new BigDecimal("0.03"));
        PricingResult midY = BondPricer.priceFromYield(bond, settlement, new BigDecimal("0.05"));
        PricingResult highY = BondPricer.priceFromYield(bond, settlement, new BigDecimal("0.08"));

        assertTrue(lowY.cleanPrice().compareTo(midY.cleanPrice()) > 0);
        assertTrue(midY.cleanPrice().compareTo(highY.cleanPrice()) > 0);
        assertTrue(midY.convexity().compareTo(BigDecimal.ZERO) > 0);
    }

    @Test
    void ytmSolverRoundTripsCleanPriceAndElasticityMatchesK() {
        BondTermSheet bond = new BondTermSheet(
                "YTM-RT", new BigDecimal("1000"), new BigDecimal("0.0725"), 2,
                LocalDate.of(2023, 6, 15), LocalDate.of(2031, 6, 15), DayCountConvention.THIRTY_360_US,
                new BigDecimal("4000"), new BigDecimal("-1.75")
        );
        LocalDate settlement = LocalDate.of(2026, 8, 20);
        BigDecimal trueYield = new BigDecimal("0.0642");

        PricingResult priced = BondPricer.priceFromYield(bond, settlement, trueYield);
        BigDecimal solvedYield = BondPricer.solveYieldToMaturity(bond, settlement, priced.cleanPrice());

        assertEquals(trueYield.doubleValue(), solvedYield.doubleValue(), 1e-6);
        assertEquals(-1.75, priced.priceElasticityOfDemand().doubleValue(), 1e-3);
    }

    @Test
    void determinismAcrossRepeatedEvaluations() {
        BondTermSheet bond = new BondTermSheet(
                "DET-1", new BigDecimal("1000"), new BigDecimal("0.05"), 2,
                LocalDate.of(2024, 3, 1), LocalDate.of(2030, 3, 1), DayCountConvention.ACT_365F,
                new BigDecimal("1000"), new BigDecimal("-1.3")
        );
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        BigDecimal ytm = new BigDecimal("0.0535");

        PricingResult first = BondPricer.priceFromYield(bond, settlement, ytm);
        for (int i = 0; i < 20; i++) {
            assertEquals(first, BondPricer.priceFromYield(bond, settlement, ytm));
        }
    }

    @Test
    void flatSpotCurveMatchesYieldPricerAndZSpreadRoundTrips() {
        BondTermSheet bond = new BondTermSheet(
                "CURVE-PARITY", new BigDecimal("1000"), new BigDecimal("0.055"), 2,
                LocalDate.of(2024, 5, 15), LocalDate.of(2032, 5, 15), DayCountConvention.ACT_ACT_ICMA,
                new BigDecimal("1000"), new BigDecimal("-1.5")
        );
        LocalDate settlement = LocalDate.of(2026, 6, 15);

        YieldCurve flatCurve = new YieldCurve(new double[]{1.0, 5.0, 10.0}, new double[]{0.05, 0.05, 0.05});
        PricingResult fromYield = BondPricer.priceFromYield(bond, settlement, new BigDecimal("0.05"));
        PricingResult fromCurve = BondPricer.priceFromCurve(bond, settlement, flatCurve, 0.0);

        assertEquals(fromYield.cleanPrice().doubleValue(), fromCurve.cleanPrice().doubleValue(), 1e-6);

        double trueSpread = 0.0075; // 75 bps
        PricingResult spreadPrice = BondPricer.priceFromCurve(bond, settlement, flatCurve, trueSpread);
        BigDecimal recoveredSpread = BondPricer.solveZSpread(bond, settlement, flatCurve, spreadPrice.cleanPrice());
        assertEquals(trueSpread, recoveredSpread.doubleValue(), 1e-6);
    }
}
