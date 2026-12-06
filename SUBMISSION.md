**Submission Header:** Problem 1 – High-Precision Bond Pricing Engine  
**Candidate Name:** HARSH KUMAR NIMESH
**Institution & Roll Identifier:** VIT Bhopal | 23BSA10039  
**GitHub Repository Link:** https://github.com/HarshKN721/yubi-challenge-bond-pricer  
**Target Commit Hash:** e67842739e1d11fa1727535987e9e70a7425b2fe

---

### 1. Problem Definition

Institutional fixed-income platforms require a deterministic, low-latency pricing engine capable of valuing heterogeneous bond term sheets without floating-point drift. The system must support standard day-count conventions (`ACT/360`, `ACT/365F`, `30/360 US`, `ACT/ACT ICMA`), business-day roll rules, irregular coupon schedules, spot-curve bootstrapping, Z-spread & YTM inversion, callable risk metrics, and price elasticity of demand under high-throughput workloads.

### 2. Solution Approach with Use Case

From a trading desk or API consumer perspective:

1. **Ingest Market Data:** Load external CSV quotes (`CsvMarketLoader`) or construct immutable `BondTermSheet` records and bootstrap spot curves (`CurveBootstrapper`).
2. **Generate Cash Flows:** Derive backward schedules preserving End-of-Month (EOM) anchors, weekend rolling (`MODIFIED_FOLLOWING`), and irregular stubs.
3. **Price, Invert & Stress:** Compute Clean/Dirty Price, Accrued Interest, YTM, Z-Spread, Callable Yield-to-Worst (`RiskAnalytics`), Duration/Convexity/DV01, yield-shock ladders, and institutional demand elasticity.
4. **Select Execution Path:** Use `BondPricer` (20-digit `BigDecimal`) for accounting accuracy or `FastBatchPricer` (zero-allocation primitives) for high-throughput batches.

### 3. User Interface Design

An ultra-low-latency, **100% offline Web UI** (`WebUiServer`) runs on JDK 21's `HttpServer` with Virtual Threads (`--serve`, bound to `127.0.0.1:8080` by default, 16 KB body limit, zero external CDNs). Server-side compute telemetry reports `< 1 ms` per pricing call.

### 4. System Architecture & Technical Approach

- **Domain & Curve Models:** Immutable Java 21 `record` types (`BondTermSheet`, `PricingResult`) plus piecewise-linear `YieldCurve` bootstrapped via per-knot bisection.
- **Dual Pricing Paths & Precision Honesty:** `BondPricer` uses `MathContext(20, HALF_EVEN)` for exact calendar accruals and coupons, while fractional discounting `(1+y/m)^(-m*T)` uses IEEE-754 `StrictMath.pow` for cross-JVM determinism (`BigDecimal` lacks fractional `pow`). `FastBatchPricer` eliminates `ArrayList`/`BigDecimal` heap churn using epoch-day `long[]` arrays.
- **Calibrated Elasticity & Callable YTW:** `ElasticityModel` calibrates $k$ via log-log OLS (`calibrateFromOrders`) with 95% CIs and revenue-optimal placement (`optimalPlacementPrice`). `RiskAnalytics` evaluates multi-date call schedules (`YTW = min(YTM, YTC_1..n)`; deterministic YTW, not OAS), plus NSE holidays & `T+1` rolling.

### 5. Invariants, Concurrency & Edge Conditions

- **Mathematical Invariants:** Par-bond identity, `Dirty = Clean + Accrued`, yield-price monotonicity, positive convexity, `YTW <= min(YTM, YTC)`, finite-difference DV01 parity, and exact bootstrap par recovery.
- **Parity & Fuzzing:** 1,000 randomized bonds prove `< 1e-8` parity (`1e-9` per 100 par) between `FastBatchPricer` and `BondPricer`; parallel `ForkJoinPool` matches sequential bit-for-bit; malformed-input fuzzing rejects invalid notionals, yields, and dates.

### 6. Empirical Benchmarks & Performance Metrics

- **Environment:** Docker (`eclipse-temurin:21-jre-alpine`, non-root `appuser`), 16 vCPUs, Java `21.0.13.1+2-LTS`, G1GC (`-Xms256m -Xmx1g`), 10,000 randomized bonds (500-bond JIT warmup).
- **Exact `BigDecimal` Path:** `87,340 bonds/sec` (`114.50 ms`) | `p50: 84.90 us | p95: 210.59 us | p99: 2509.27 us | max: 12590.42 us` | `~14,600 B/bond` (`ThreadMXBean`).
- **Fast Primitive Path:** `264,560 bonds/sec` (`37.80 ms`) | `p50: 31.71 us | p95: 72.55 us | p99: 209.83 us | max: 8089.05 us` | `~152 B/bond` (**3.03× speedup**, **96× lower allocation**).
- **Test Suite:** `30/30 tests passed (0 failures)` across 7 suites (`FastPathParityTest`, `ElasticityAndHolidayTest`, `CurveAndBootstrapTest`, `CallableAndRiskTest`, `BondInvariantTest`, `EdgeCaseAndStressTest`, `DayCountTest`).

### 7. Trade-Off Analysis & Scalability Limits

- **Trade-Off:** Retaining `BigDecimal` for calendar accruals while offering a primitive `double[]` fast-path isolates GC allocation overhead to only audit/reporting workflows without sacrificing `< 1e-6` parity.
- **10× Scale Bottleneck:** At 1M+ bonds/sec, per-bond `LocalDate` schedule reconstruction in `FastBatchPricer` dominates CPU time. **Remediation:** Pre-cache template coupon-day schedules by `(frequency, maturityBucket)` and vectorize discounting across fixed-length arrays using Java's SIMD Vector API.

### 8. AI Assistance Audit Log (Mandatory)

- **AI Tools Used:** Antigravity (Gemini 4 Hydrogen).
- **Diagnosed Bug & Fix:** In `CurveBootstrapper`, naive sequential stripping evaluated prior coupon periods using flat extrapolation before solving the next knot, causing a `0.048` par-recovery error (`999.952` vs `1000.0`) when `YieldCurve` subsequently interpolated linearly across tenor gaps (`1Y -> 2Y`). Caught by `bootstrappedSpotCurveRepricesParInstrumentsToExactPar` and fixed by solving each knot via bounded bisection against the full candidate piecewise-linear curve.
