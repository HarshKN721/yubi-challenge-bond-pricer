package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.RiskAnalytics;
import com.yubi.pricing.engine.RiskAnalytics.CallableMetrics;
import com.yubi.pricing.engine.RiskAnalytics.ShockPoint;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CallableAndRiskTest {

    @Test
    void finiteDifferenceDv01MatchesAnalyticalDv01() {
        BondTermSheet bond = new BondTermSheet(
                "DV01-AUDIT", new BigDecimal("1000"), new BigDecimal("0.055"), 2,
                LocalDate.of(2024, 5, 15), LocalDate.of(2034, 5, 15),
                DayCountConvention.ACT_ACT_ICMA, BusinessDayConvention.MODIFIED_FOLLOWING,
                new BigDecimal("10000"), new BigDecimal("-1.25")
        );
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        BigDecimal ytm = new BigDecimal("0.048");

        PricingResult priced = BondPricer.priceFromYield(bond, settlement, ytm);
        BigDecimal fdDv01 = RiskAnalytics.finiteDiffDv01(bond, settlement, ytm);

        assertEquals(priced.dv01().doubleValue(), fdDv01.doubleValue(), 1e-4);
    }

    @Test
    void shockLadderTaylorErrorBoundedAndDemandMonotonic() {
        BondTermSheet bond = new BondTermSheet(
                "LADDER-10Y", new BigDecimal("1000"), new BigDecimal("0.05"), 2,
                LocalDate.of(2024, 5, 15), LocalDate.of(2034, 5, 15),
                DayCountConvention.THIRTY_360_US, BusinessDayConvention.UNADJUSTED,
                new BigDecimal("10000"), new BigDecimal("-1.50")
        );
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        int[] shocks = {-200, -100, -50, 0, 50, 100, 200};

        List<ShockPoint> ladder = RiskAnalytics.shockLadder(bond, settlement, new BigDecimal("0.05"), shocks);
        assertEquals(shocks.length, ladder.size());

        // For +/- 50 bps, 2nd-order Taylor error must be tiny (< 0.10 on 1000 par)
        for (ShockPoint sp : ladder) {
            if (Math.abs(sp.shockBps()) <= 50) {
                assertTrue(Math.abs(sp.approxError()) < 0.10);
            }
        }
        // As yield increases -> clean price drops -> with negative elasticity k=-1.5, demand increases
        assertTrue(ladder.getLast().projectedDemand() > ladder.getFirst().projectedDemand());
    }

    @Test
    void callableBondYieldToWorstNeverExceedsYtmOrYtc() {
        BondTermSheet bond = new BondTermSheet(
                "CALL-8Y", new BigDecimal("1000"), new BigDecimal("0.075"), 2,
                LocalDate.of(2024, 5, 15), LocalDate.of(2032, 5, 15),
                DayCountConvention.THIRTY_360_US, BusinessDayConvention.UNADJUSTED,
                new BigDecimal("5000"), new BigDecimal("-1.2")
        );
        LocalDate settlement = LocalDate.of(2026, 5, 15);
        LocalDate callDate = LocalDate.of(2028, 5, 15);

        // Trading at premium (1080) -> likely to be called -> YTC < YTM and YTW == YTC
        CallableMetrics premium = RiskAnalytics.callableMetrics(
                bond, settlement, new BigDecimal("1080"), callDate, new BigDecimal("1000"));
        assertTrue(premium.callActive());
        assertTrue(premium.yieldToWorst() <= premium.yieldToMaturity());
        assertEquals(premium.yieldToCall(), premium.yieldToWorst(), 1e-8);
    }
}
