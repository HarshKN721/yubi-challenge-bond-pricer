package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.CsvMarketLoader;
import com.yubi.pricing.engine.CsvMarketLoader.MarketEntry;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import com.yubi.pricing.model.YieldCurve;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * End-to-end sample evaluation (from CSV market data + yield curve Z-spread)
 * and high-throughput parallel batch benchmark for the Yubi Bond Pricing Engine.
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        Path csvPath = Path.of("data", "sample_market.csv");
        for (int i = 0; i < args.length - 1; i++) {
            if ("--csv".equals(args[i])) {
                csvPath = Path.of(args[i + 1]);
            }
        }

        List<MarketEntry> entries;
        if (Files.exists(csvPath)) {
            entries = CsvMarketLoader.load(csvPath);
        } else {
            entries = List.of(
                    new MarketEntry(new BondTermSheet("UST-10Y-SEMI", new BigDecimal("1000"), new BigDecimal("0.045"), 2,
                            LocalDate.of(2024, 5, 15), LocalDate.of(2034, 5, 15), DayCountConvention.ACT_ACT_ICMA,
                            BusinessDayConvention.MODIFIED_FOLLOWING, new BigDecimal("10000"), new BigDecimal("-1.25")),
                            settlement, new BigDecimal("0.0475"))
            );
        }

        System.out.println("=== Yubi High-Precision Bond Pricing Engine: Market Evaluation (" + csvPath + ") ===");
        System.out.printf("%-16s | %-12s | %-12s | %-10s | %-8s | %-8s | %-10s%n",
                "Bond ID", "Clean Price", "Dirty Price", "Accrued", "ModDur", "DV01", "Elasticity");
        System.out.println("-".repeat(92));

        for (MarketEntry entry : entries) {
            PricingResult res = BondPricer.priceFromYield(entry.bond(), entry.settlementDate(), entry.marketYield());
            System.out.printf("%-16s | %12.4f | %12.4f | %10.4f | %8.4f | %8.4f | %10.4f%n",
                    res.bondId(),
                    res.cleanPrice(),
                    res.dirtyPrice(),
                    res.accruedInterest(),
                    res.modifiedDuration(),
                    res.dv01(),
                    res.priceElasticityOfDemand());
        }

        // Spot-Curve & Z-Spread demonstration on first instrument
        YieldCurve benchmarkCurve = new YieldCurve(
                new double[]{0.5, 1.0, 2.0, 5.0, 10.0, 30.0},
                new double[]{0.0410, 0.0425, 0.0440, 0.0460, 0.0485, 0.0510}
        );
        MarketEntry lead = entries.getFirst();
        PricingResult curveResult = BondPricer.priceFromCurve(lead.bond(), lead.settlementDate(), benchmarkCurve, 0.0050);
        BigDecimal impliedZ = BondPricer.solveZSpread(lead.bond(), lead.settlementDate(), benchmarkCurve, curveResult.cleanPrice());
        System.out.printf("%n=== Spot-Curve +50 bps Z-Spread Check (%s) ===%n", lead.bond().bondId());
        System.out.printf("Curve Clean Price: %.4f | Implied YTM: %.4f%% | Recovered Z-Spread: %.2f bps%n",
                curveResult.cleanPrice(),
                curveResult.yieldToMaturity().doubleValue() * 100.0,
                impliedZ.doubleValue() * 10_000.0);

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
