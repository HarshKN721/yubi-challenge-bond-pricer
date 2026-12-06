package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.CsvMarketLoader;
import com.yubi.pricing.engine.CsvMarketLoader.MarketEntry;
import com.yubi.pricing.engine.CurveBootstrapper;
import com.yubi.pricing.engine.CurveBootstrapper.ParQuote;
import com.yubi.pricing.engine.FastBatchPricer;
import com.yubi.pricing.engine.RiskAnalytics;
import com.yubi.pricing.engine.RiskAnalytics.CallableMetrics;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import com.yubi.pricing.model.YieldCurve;
import com.yubi.pricing.ui.WebUiServer;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * End-to-end CLI evaluation, offline Virtual-Thread Web UI (--serve),
 * and Exact BigDecimal vs. Primitive Fast-Path benchmark runner.
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        Path csvPath = Path.of("data", "sample_market.csv");
        boolean serveUi = false;
        boolean bindAll = false;
        int port = 8080;

        for (int i = 0; i < args.length; i++) {
            if ("--csv".equals(args[i]) && i + 1 < args.length) {
                csvPath = Path.of(args[++i]);
            } else if ("--serve".equals(args[i])) {
                serveUi = true;
            } else if ("--bind-all".equals(args[i])) {
                bindAll = true;
            } else if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            }
        }

        if (serveUi) {
            WebUiServer.start(port, csvPath, bindAll);
            Thread.currentThread().join();
            return;
        }

        List<MarketEntry> entries = Files.exists(csvPath)
                ? CsvMarketLoader.load(csvPath)
                : List.of(new MarketEntry(
                        new BondTermSheet("UST-10Y-SEMI", new BigDecimal("1000"), new BigDecimal("0.045"), 2,
                                LocalDate.of(2024, 5, 15), LocalDate.of(2034, 5, 15), DayCountConvention.ACT_ACT_ICMA,
                                BusinessDayConvention.MODIFIED_FOLLOWING, new BigDecimal("10000"), new BigDecimal("-1.25")),
                        settlement, new BigDecimal("0.0475")));

        System.out.println("=== Yubi High-Precision Bond Pricing Engine: Market Evaluation (" + csvPath + ") ===");
        System.out.printf("%-16s | %-12s | %-12s | %-10s | %-8s | %-8s | %-10s%n",
                "Bond ID", "Clean Price", "Dirty Price", "Accrued", "ModDur", "DV01", "Elasticity");
        System.out.println("-".repeat(92));

        for (MarketEntry entry : entries) {
            PricingResult res = BondPricer.priceFromYield(entry.bond(), entry.settlementDate(), entry.marketYield());
            System.out.printf("%-16s | %12.4f | %12.4f | %10.4f | %8.4f | %8.4f | %10.4f%n",
                    res.bondId(), res.cleanPrice(), res.dirtyPrice(), res.accruedInterest(),
                    res.modifiedDuration(), res.dv01(), res.priceElasticityOfDemand());
        }

        // Bootstrapped Spot Curve & Z-Spread verification
        YieldCurve bootstrapped = CurveBootstrapper.bootstrapFromPar(new ParQuote[]{
                new ParQuote(0.5, 0.0410, 2),
                new ParQuote(1.0, 0.0425, 2),
                new ParQuote(2.0, 0.0440, 2),
                new ParQuote(5.0, 0.0462, 2),
                new ParQuote(10.0, 0.0488, 2),
                new ParQuote(30.0, 0.0512, 2)
        });
        MarketEntry lead = entries.getFirst();
        PricingResult curveResult = BondPricer.priceFromCurve(lead.bond(), lead.settlementDate(), bootstrapped, 0.0050);
        BigDecimal impliedZ = BondPricer.solveZSpread(lead.bond(), lead.settlementDate(), bootstrapped, curveResult.cleanPrice());
        CallableMetrics callStats = RiskAnalytics.callableMetrics(
                lead.bond(), lead.settlementDate(), curveResult.cleanPrice(),
                LocalDate.of(2030, 5, 15), new BigDecimal("1000")
        );

        System.out.printf("%n=== Bootstrapped Curve (+50 bps Z-Spread) & Callable Risk (%s) ===%n", lead.bond().bondId());
        System.out.printf("Curve Clean Price: %.4f | Recovered Z-Spread: %.2f bps | YTM: %.4f%% | YTC: %.4f%% | YTW: %.4f%%%n",
                curveResult.cleanPrice(), impliedZ.doubleValue() * 10_000.0,
                callStats.yieldToMaturity() * 100.0, callStats.yieldToCall() * 100.0, callStats.yieldToWorst() * 100.0);

        // Head-to-head 10,000-bond parallel benchmark: Exact BigDecimal vs Zero-Allocation Fast-Path
        int batchSize = 10_000;
        List<BondTermSheet> batch = new ArrayList<>(batchSize);
        List<BigDecimal> yields = new ArrayList<>(batchSize);
        double[] yieldDoubles = new double[batchSize];
        DayCountConvention[] conventions = DayCountConvention.values();

        for (int i = 0; i < batchSize; i++) {
            batch.add(new BondTermSheet(
                    "BOND-" + i, new BigDecimal("1000"), BigDecimal.valueOf(0.03 + (i % 50) * 0.001),
                    (i % 5 == 0) ? 0 : 2, LocalDate.of(2024, 1, 15), LocalDate.of(2029 + (i % 10), 1, 15),
                    conventions[i % conventions.length], BusinessDayConvention.MODIFIED_FOLLOWING,
                    new BigDecimal("1000"), new BigDecimal("-1.5")
            ));
            double y = 0.035 + (i % 40) * 0.001;
            yields.add(BigDecimal.valueOf(y));
            yieldDoubles[i] = y;
        }

        for (int i = 0; i < 500; i++) {
            BondPricer.priceFromYield(batch.get(i), settlement, yields.get(i));
            FastBatchPricer.price(batch.get(i), settlement, yieldDoubles[i]);
        }

        long[] exactLat = new long[batchSize];
        long t0 = System.nanoTime();
        IntStream.range(0, batchSize).parallel().forEach(i -> {
            long s = System.nanoTime();
            BondPricer.priceFromYield(batch.get(i), settlement, yields.get(i));
            exactLat[i] = System.nanoTime() - s;
        });
        long exactNs = System.nanoTime() - t0;

        long[] fastLat = new long[batchSize];
        long t1 = System.nanoTime();
        IntStream.range(0, batchSize).parallel().forEach(i -> {
            long s = System.nanoTime();
            FastBatchPricer.price(batch.get(i), settlement, yieldDoubles[i]);
            fastLat[i] = System.nanoTime() - s;
        });
        long fastNs = System.nanoTime() - t1;

        Arrays.sort(exactLat);
        Arrays.sort(fastLat);

        long exactBytesPerBond = measureBytesPerBond(batch.getFirst(), settlement, yields.getFirst(), yieldDoubles[0], true);
        long fastBytesPerBond = measureBytesPerBond(batch.getFirst(), settlement, yields.getFirst(), yieldDoubles[0], false);

        System.out.printf("%n=== Parallel Batch Benchmark (%d Randomized Bonds | %d vCPUs | Java %s) ===%n",
                batchSize, Runtime.getRuntime().availableProcessors(), Runtime.version());
        System.out.printf("Exact BigDecimal Path : %.2f ms | %.0f bonds/sec | p50: %.2f us | p95: %.2f us | p99: %.2f us | max: %.2f us | ~%d B/bond%n",
                exactNs / 1e6, batchSize / (exactNs / 1e9), exactLat[5000] / 1e3, exactLat[9500] / 1e3, exactLat[9900] / 1e3, exactLat[batchSize - 1] / 1e3, exactBytesPerBond);
        System.out.printf("Fast Primitive Path   : %.2f ms | %.0f bonds/sec | p50: %.2f us | p95: %.2f us | p99: %.2f us | max: %.2f us | ~%d B/bond (%.2fx speedup)%n",
                fastNs / 1e6, batchSize / (fastNs / 1e9), fastLat[5000] / 1e3, fastLat[9500] / 1e3, fastLat[9900] / 1e3, fastLat[batchSize - 1] / 1e3, fastBytesPerBond,
                (double) exactNs / Math.max(1, fastNs));
    }

    private static long measureBytesPerBond(
            BondTermSheet bond, LocalDate settlement, BigDecimal yBd, double yDbl, boolean exact
    ) {
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (bean instanceof com.sun.management.ThreadMXBean sunBean && sunBean.isThreadAllocatedMemorySupported()) {
            long tid = Thread.currentThread().threadId();
            int n = 1000;
            long b0 = sunBean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < n; i++) {
                if (exact) BondPricer.priceFromYield(bond, settlement, yBd);
                else FastBatchPricer.price(bond, settlement, yDbl);
            }
            long b1 = sunBean.getThreadAllocatedBytes(tid);
            return Math.max(0L, (b1 - b0) / n);
        }
        return -1L;
    }
}
