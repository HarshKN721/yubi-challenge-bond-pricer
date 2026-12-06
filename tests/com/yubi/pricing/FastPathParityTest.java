package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.FastBatchPricer;
import com.yubi.pricing.engine.FastBatchPricer.FastResult;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FastPathParityTest {

    @Test
    void randomized1000BondsMaintainExactVsFastNumericalParity() {
        Random rng = new Random(42L);
        DayCountConvention[] dcs = DayCountConvention.values();
        BusinessDayConvention[] bdcs = BusinessDayConvention.values();
        int[] freqs = {0, 1, 2, 4, 12};

        for (int i = 0; i < 1_000; i++) {
            int freq = freqs[rng.nextInt(freqs.length)];
            double coupon = (freq == 0) ? 0.0 : (0.01 + rng.nextDouble() * 0.09);
            int years = 1 + rng.nextInt(15);
            LocalDate issue = LocalDate.of(2022 + rng.nextInt(3), 1 + rng.nextInt(12), 1 + rng.nextInt(28));
            LocalDate maturity = issue.plusYears(years);
            LocalDate settlement = issue.plusDays(30L + rng.nextInt(300));
            if (!settlement.isBefore(maturity)) {
                settlement = issue.plusDays(10);
            }
            double ytm = -0.01 + rng.nextDouble() * 0.12;

            BondTermSheet bond = new BondTermSheet(
                    "RND-" + i,
                    BigDecimal.valueOf(1000),
                    BigDecimal.valueOf(coupon),
                    freq,
                    issue,
                    maturity,
                    dcs[rng.nextInt(dcs.length)],
                    bdcs[rng.nextInt(bdcs.length)],
                    BigDecimal.valueOf(1000),
                    BigDecimal.valueOf(-1.5)
            );

            PricingResult exact = BondPricer.priceFromYield(bond, settlement, BigDecimal.valueOf(ytm));
            FastResult fast = FastBatchPricer.price(bond, settlement, ytm);

            assertEquals(exact.cleanPrice().doubleValue(), fast.cleanPrice(), 1e-6,
                    "Clean price parity mismatch on " + bond.bondId() + " (" + bond.dayCount() + ")");
            assertEquals(exact.dirtyPrice().doubleValue(), fast.dirtyPrice(), 1e-6);
            assertEquals(exact.accruedInterest().doubleValue(), fast.accruedInterest(), 1e-6);
            assertEquals(exact.modifiedDuration().doubleValue(), fast.modifiedDuration(), 1e-6);
            assertEquals(exact.dv01().doubleValue(), fast.dv01(), 1e-6);
        }
    }

    @Test
    void parallelExecutionMatchesSequentialBitForBit() {
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        List<BondTermSheet> bonds = IntStream.range(0, 1_000)
                .mapToObj(i -> new BondTermSheet(
                        "DET-" + i, BigDecimal.valueOf(1000), BigDecimal.valueOf(0.03 + (i % 40) * 0.001),
                        (i % 4 == 0) ? 0 : 2, LocalDate.of(2024, 1, 15), LocalDate.of(2030 + (i % 5), 1, 15),
                        DayCountConvention.values()[i % 4], BusinessDayConvention.MODIFIED_FOLLOWING,
                        BigDecimal.valueOf(1000), BigDecimal.valueOf(-1.2)))
                .toList();

        List<PricingResult> seq = bonds.stream()
                .map(b -> BondPricer.priceFromYield(b, settlement, new BigDecimal("0.052")))
                .toList();

        List<PricingResult> par = bonds.parallelStream()
                .map(b -> BondPricer.priceFromYield(b, settlement, new BigDecimal("0.052")))
                .toList();

        assertEquals(seq, par);
        assertTrue(seq.size() == 1_000);
    }
}
