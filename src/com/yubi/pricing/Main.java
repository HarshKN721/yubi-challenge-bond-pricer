package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * End-to-end sample evaluation and high-throughput parallel batch benchmark
 * for the Yubi High-Precision Bond Pricing Engine.
 */
public final class Main {

    public static void main(String[] args) {
        LocalDate settlement = LocalDate.of(2026, 6, 15);

        List<BondTermSheet> sampleBonds = List.of(
                new BondTermSheet("UST-10Y-SEMI", new BigDecimal("1000"), new BigDecimal("0.045"), 2,
                        LocalDate.of(2024, 5, 15), LocalDate.of(2034, 5, 15), DayCountConvention.ACT_ACT_ICMA,
                        new BigDecimal("10000"), new BigDecimal("-1.25")),
                new BondTermSheet("CORP-5Y-30360", new BigDecimal("1000"), new BigDecimal("0.068"), 2,
                        LocalDate.of(2023, 1, 31), LocalDate.of(2028, 1, 31), DayCountConvention.THIRTY_360_US,
                        new BigDecimal("5000"), new BigDecimal("-1.80")),
                new BondTermSheet("ZERO-3Y-ACT365", new BigDecimal("1000"), BigDecimal.ZERO, 0,
                        LocalDate.of(2025, 1, 1), LocalDate.of(2028, 1, 1), DayCountConvention.ACT_365F,
                        new BigDecimal("8000"), new BigDecimal("-0.95")),
                new BondTermSheet("MMKT-1Y-ACT360", new BigDecimal("100000"), new BigDecimal("0.052"), 4,
                        LocalDate.of(2026, 1, 15), LocalDate.of(2027, 1, 15), DayCountConvention.ACT_360,
                        new BigDecimal("2000"), new BigDecimal("-2.10"))
        );

        List<BigDecimal> sampleYields = List.of(
                new BigDecimal("0.0475"),
                new BigDecimal("0.0680"),
                new BigDecimal("0.0510"),
                new BigDecimal("0.0500")
        );

        System.out.println("=== Yubi High-Precision Bond Pricing Engine: Sample Evaluation ===");
        System.out.printf("%-16s | %-12s | %-12s | %-10s | %-8s | %-8s | %-10s%n",
                "Bond ID", "Clean Price", "Dirty Price", "Accrued", "ModDur", "DV01", "Elasticity");
        System.out.println("-".repeat(92));

        for (int i = 0; i < sampleBonds.size(); i++) {
            PricingResult res = BondPricer.priceFromYield(sampleBonds.get(i), settlement, sampleYields.get(i));
            System.out.printf("%-16s | %12.4f | %12.4f | %10.4f | %8.4f | %8.4f | %10.4f%n",
                    res.bondId(),
                    res.cleanPrice(),
                    res.dirtyPrice(),
                    res.accruedInterest(),
                    res.modifiedDuration(),
                    res.dv01(),
                    res.priceElasticityOfDemand());
        }

        // High-throughput batch benchmark (10,000 bonds)
        int batchSize = 10_000;
        List<BondTermSheet> batch = new ArrayList<>(batchSize);
        List<BigDecimal> yields = new ArrayList<>(batchSize);
        DayCountConvention[] conventions = DayCountConvention.values();

        for (int i = 0; i < batchSize; i++) {
            DayCountConvention dc = conventions[i % conventions.length];
            double coupon = 0.03 + (i % 50) * 0.001;
            int freq = (i % 5 == 0) ? 0 : 2;
            batch.add(new BondTermSheet(
                    "BOND-" + i,
                    new BigDecimal("1000"),
                    BigDecimal.valueOf(coupon),
                    freq,
                    LocalDate.of(2024, 1, 15),
                    LocalDate.of(2029 + (i % 10), 1, 15),
                    dc,
                    new BigDecimal("1000"),
                    new BigDecimal("-1.5")
            ));
            yields.add(BigDecimal.valueOf(0.035 + (i % 40) * 0.001));
        }

        // Warmup JIT
        for (int i = 0; i < 500; i++) {
            BondPricer.priceFromYield(batch.get(i), settlement, yields.get(i));
        }

        long[] latenciesNs = new long[batchSize];
        long startTotal = System.nanoTime();
        IntStream.range(0, batchSize).parallel().forEach(i -> {
            long t0 = System.nanoTime();
            BondPricer.priceFromYield(batch.get(i), settlement, yields.get(i));
            latenciesNs[i] = System.nanoTime() - t0;
        });
        long totalNs = System.nanoTime() - startTotal;

        Arrays.sort(latenciesNs);
        double totalMs = totalNs / 1_000_000.0;
        double throughput = batchSize / (totalNs / 1_000_000_000.0);
        double p50Us = latenciesNs[(int) (batchSize * 0.50)] / 1_000.0;
        double p95Us = latenciesNs[(int) (batchSize * 0.95)] / 1_000.0;
        double p99Us = latenciesNs[(int) (batchSize * 0.99)] / 1_000.0;

        System.out.println("\n=== Batch Benchmark (" + batchSize + " Bonds, Parallel ForkJoinPool) ===");
        System.out.printf("Total Time : %.2f ms%n", totalMs);
        System.out.printf("Throughput : %.0f bonds/sec%n", throughput);
        System.out.printf("Latency p50: %.2f us | p95: %.2f us | p99: %.2f us%n", p50Us, p95Us, p99Us);
    }
}
