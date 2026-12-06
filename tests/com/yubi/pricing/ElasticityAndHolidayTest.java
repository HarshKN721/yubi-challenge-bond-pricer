package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.ElasticityModel;
import com.yubi.pricing.engine.ElasticityModel.CalibrationResult;
import com.yubi.pricing.engine.RiskAnalytics;
import com.yubi.pricing.engine.RiskAnalytics.CallScheduleEntry;
import com.yubi.pricing.engine.RiskAnalytics.CallableMetrics;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElasticityAndHolidayTest {

    @Test
    void olsCalibrationRecoversTrueElasticityWithConfidenceInterval() {
        double trueK = -1.65;
        double trueQ0 = 8000.0;
        double[] prices = {960, 980, 1000, 1020, 1040, 1060};
        double[] quantities = new double[prices.length];
        for (int i = 0; i < prices.length; i++) {
            quantities[i] = trueQ0 * StrictMath.pow(prices[i] / 1000.0, trueK);
        }

        CalibrationResult cal = ElasticityModel.calibrateFromOrders(prices, quantities, 1000.0);
        assertEquals(trueK, cal.estimatedK(), 1e-6);
        assertEquals(trueQ0, cal.baseDemandQ0(), 1e-3);
        assertEquals(1.0, cal.rSquared(), 1e-9);
        assertTrue(cal.ci95Lower() <= trueK && cal.ci95Upper() >= trueK);
    }

    @Test
    void optimalPlacementPriceMaximizesProceeds() {
        BondTermSheet bond = new BondTermSheet(
                "ELAST-OPT", new BigDecimal("1000"), new BigDecimal("0.06"), 2,
                LocalDate.of(2024, 1, 15), LocalDate.of(2030, 1, 15),
                DayCountConvention.THIRTY_360_US, BusinessDayConvention.UNADJUSTED,
                new BigDecimal("10000"), new BigDecimal("-1.5")
        );
        // Since k = -1.5 (< -1), demand falls faster than price rises -> max revenue P*Q(P) is at lower bound
        BigDecimal opt = ElasticityModel.optimalPlacementPrice(bond, 950.0, 1050.0);
        assertEquals(950.0, opt.doubleValue(), 1e-3);
    }

    @Test
    void indiaHolidayCalendarAndT1SettlementSkipped() {
        // 2026-08-15 is Independence Day & Saturday -> rolls forward to Monday 2026-08-17
        assertEquals(LocalDate.of(2026, 8, 17), BusinessDayConvention.FOLLOWING.adjust(LocalDate.of(2026, 8, 15)));
        // 2026-10-02 is Gandhi Jayanti (Friday) -> FOLLOWING rolls past weekend to Monday 2026-10-05
        assertEquals(LocalDate.of(2026, 10, 5), BusinessDayConvention.FOLLOWING.adjust(LocalDate.of(2026, 10, 2)));
        // T+1 trade on Thursday 2026-10-01 skips Oct 2 (Gandhi Jayanti) and weekend -> Oct 5
        assertEquals(LocalDate.of(2026, 10, 5), BusinessDayConvention.addBusinessDays(LocalDate.of(2026, 10, 1), 1));
    }

    @Test
    void multiDateCallableScheduleFindsTrueMinimumYieldToWorst() {
        BondTermSheet bond = new BondTermSheet(
                "MULTI-CALL", new BigDecimal("1000"), new BigDecimal("0.08"), 2,
                LocalDate.of(2024, 5, 15), LocalDate.of(2034, 5, 15),
                DayCountConvention.THIRTY_360_US, BusinessDayConvention.UNADJUSTED,
                new BigDecimal("5000"), new BigDecimal("-1.2")
        );
        LocalDate settlement = LocalDate.of(2026, 5, 15);
        List<CallScheduleEntry> schedule = List.of(
                new CallScheduleEntry(LocalDate.of(2028, 5, 15), new BigDecimal("1030")),
                new CallScheduleEntry(LocalDate.of(2030, 5, 15), new BigDecimal("1010")),
                new CallScheduleEntry(LocalDate.of(2032, 5, 15), new BigDecimal("1000"))
        );

        CallableMetrics res = RiskAnalytics.callableScheduleMetrics(bond, settlement, new BigDecimal("1085"), schedule);
        assertTrue(res.callActive());
        assertTrue(res.yieldToWorst() < res.yieldToMaturity());
    }

    @Test
    void fuzzRejectsMalformedTermSheetsAndExtremeYields() {
        LocalDate d1 = LocalDate.of(2024, 1, 1);
        LocalDate d2 = LocalDate.of(2030, 1, 1);
        assertThrows(IllegalArgumentException.class, () ->
                new BondTermSheet("BAD-1", BigDecimal.ZERO, new BigDecimal("0.05"), 2,
                        d1, d2, DayCountConvention.ACT_365F, new BigDecimal("100"), new BigDecimal("-1")));
        assertThrows(IllegalArgumentException.class, () ->
                new BondTermSheet("BAD-2", new BigDecimal("1000"), new BigDecimal("0.05"), 3,
                        d1, d2, DayCountConvention.ACT_365F, new BigDecimal("100"), new BigDecimal("-1")));

        BondTermSheet valid = new BondTermSheet(
                "VALID", new BigDecimal("1000"), new BigDecimal("0.05"), 2,
                d1, d2, DayCountConvention.ACT_365F, new BigDecimal("1000"), new BigDecimal("-1"));
        assertThrows(IllegalArgumentException.class, () ->
                BondPricer.priceFromYield(valid, d1, new BigDecimal("-2.5")));
        assertThrows(IllegalArgumentException.class, () ->
                BondPricer.priceFromYield(valid, d2, new BigDecimal("0.05")));
    }
}
