package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.CashFlowSchedule;
import com.yubi.pricing.engine.CsvMarketLoader;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EdgeCaseAndStressTest {

    @Test
    void leapYearEndOfMonthSchedulePreserved() {
        BondTermSheet leapBond = new BondTermSheet(
                "LEAP-EOM", new BigDecimal("1000"), new BigDecimal("0.04"), 2,
                LocalDate.of(2024, 2, 29), LocalDate.of(2028, 2, 29), DayCountConvention.ACT_ACT_ICMA,
                new BigDecimal("1000"), new BigDecimal("-1.1")
        );

        List<CashFlowSchedule.CashFlow> flows = CashFlowSchedule.generate(leapBond, LocalDate.of(2024, 2, 29));
        assertEquals(8, flows.size());
        assertEquals(LocalDate.of(2028, 2, 29), flows.getLast().paymentDate());
    }

    @Test
    void negativeYieldSupportedWithoutDivergence() {
        BondTermSheet bond = new BondTermSheet(
                "NEG-YIELD", new BigDecimal("1000"), new BigDecimal("0.01"), 1,
                LocalDate.of(2025, 1, 15), LocalDate.of(2029, 1, 15), DayCountConvention.ACT_ACT_ICMA,
                new BigDecimal("2000"), new BigDecimal("-0.8")
        );
        LocalDate settlement = LocalDate.of(2026, 3, 1);
        BigDecimal negYield = new BigDecimal("-0.015");

        PricingResult res = BondPricer.priceFromYield(bond, settlement, negYield);
        assertTrue(res.cleanPrice().doubleValue() > 1000.0);

        BigDecimal solved = BondPricer.solveYieldToMaturity(bond, settlement, res.cleanPrice());
        assertEquals(negYield.doubleValue(), solved.doubleValue(), 1e-6);
    }

    @Test
    void irregularShortFrontStubHandledCorrectly() {
        // Issue date 2025-11-01, maturity 2028-05-15 -> 14-day short first coupon on 2025-11-15, 6 total flows
        BondTermSheet stubBond = new BondTermSheet(
                "STUB-FRONT", new BigDecimal("1000"), new BigDecimal("0.06"), 2,
                LocalDate.of(2025, 11, 1), LocalDate.of(2028, 5, 15), DayCountConvention.THIRTY_360_US,
                new BigDecimal("1000"), new BigDecimal("-1.4")
        );
        List<CashFlowSchedule.CashFlow> flows = CashFlowSchedule.generate(stubBond, LocalDate.of(2025, 11, 1));
        assertEquals(6, flows.size());
        assertEquals(LocalDate.of(2025, 11, 15), flows.getFirst().paymentDate());
        assertTrue(flows.get(0).couponAmount().compareTo(flows.get(1).couponAmount()) < 0);
    }

    @Test
    void parallelStressWorkload5000Bonds() {
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        DayCountConvention[] conventions = DayCountConvention.values();

        long validCount = IntStream.range(0, 5_000).parallel().filter(i -> {
            BondTermSheet bond = new BondTermSheet(
                    "STRESS-" + i,
                    new BigDecimal("1000"),
                    BigDecimal.valueOf(0.02 + (i % 60) * 0.001),
                    (i % 4 == 0) ? 0 : 2,
                    LocalDate.of(2024, 1, 15),
                    LocalDate.of(2028 + (i % 12), 1, 15),
                    conventions[i % conventions.length],
                    new BigDecimal("1000"),
                    new BigDecimal("-1.5")
            );
            PricingResult res = BondPricer.priceFromYield(bond, settlement, BigDecimal.valueOf(0.045));
            return res.cleanPrice().compareTo(BigDecimal.ZERO) > 0 && res.dirtyPrice().compareTo(BigDecimal.ZERO) > 0;
        }).count();

        assertEquals(5_000, validCount);
    }

    @Test
    void businessDayModifiedFollowingRollsWeekendDates() {
        // 2026-08-15 is a Saturday -> FOLLOWING / MODIFIED_FOLLOWING rolls to Monday 2026-08-17
        // 2026-10-31 is a Saturday -> MODIFIED_FOLLOWING rolls back to Friday 2026-10-30 to stay in October
        assertEquals(LocalDate.of(2026, 8, 17), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(LocalDate.of(2026, 8, 15)));
        assertEquals(LocalDate.of(2026, 10, 30), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(LocalDate.of(2026, 10, 31)));

        BondTermSheet bond = new BondTermSheet(
                "BIZ-DAY", new BigDecimal("1000"), new BigDecimal("0.05"), 2,
                LocalDate.of(2024, 8, 15), LocalDate.of(2028, 8, 15),
                DayCountConvention.ACT_365F, BusinessDayConvention.MODIFIED_FOLLOWING,
                new BigDecimal("1000"), new BigDecimal("-1.2")
        );
        List<CashFlowSchedule.CashFlow> flows = CashFlowSchedule.generate(bond, LocalDate.of(2026, 6, 15));
        for (CashFlowSchedule.CashFlow cf : flows) {
            assertEquals(false, BusinessDayConvention.isWeekend(cf.paymentDate()));
        }
    }

    @Test
    void csvMarketDataLoadsAndPricesCleanly() throws IOException {
        List<CsvMarketLoader.MarketEntry> entries = CsvMarketLoader.load(Path.of("data", "sample_market.csv"));
        assertTrue(entries.size() >= 6);
        for (CsvMarketLoader.MarketEntry entry : entries) {
            PricingResult res = BondPricer.priceFromYield(entry.bond(), entry.settlementDate(), entry.marketYield());
            assertTrue(res.cleanPrice().compareTo(BigDecimal.ZERO) > 0);
            assertEquals(res.dirtyPrice().doubleValue(), res.cleanPrice().add(res.accruedInterest()).doubleValue(), 1e-7);
        }
    }
}
