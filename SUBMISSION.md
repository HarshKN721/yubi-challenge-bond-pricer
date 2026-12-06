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

An ultra-low-latency, **100% offline Web UI** (`WebUiServer`) runs on JDK 21's built-in `HttpServer` with Virtual Threads (`--serve`, port `8080`) and zero external CDN assets. It renders live term-sheet pricing, cash-flow schedules, shock-ladder Taylor errors, HTML5 Canvas Price–Yield and Demand curves, and sub-millisecond compute telemetry (`< 1 ms`).

### 4. System Architecture & Technical Approach

- **Domain & Curve Models:** Immutable Java 21 `record` types (`BondTermSheet`, `PricingResult`) plus piecewise-linear `YieldCurve` bootstrapped via consistent per-knot bisection.
- **Dual Pricing Paths:** `BondPricer` applies `MathContext(20, HALF_EVEN)` for exact accruals and analytical Newton-Raphson + bisection YTM solving (`[-50%, +200%]`). `FastBatchPricer` eliminates `ArrayList` and `BigDecimal` heap allocations inside inner loops using epoch-day `long[]` arrays and `double` arithmetic.
- **Demand Elasticity:** Models institutional demand $Q(P) = Q_0 (P/\text{Par})^k$ and verifies local point elasticity $\varepsilon_d = \frac{\%\Delta Q}{\%\Delta P}$.

### 5. Invariants, Concurrency & Edge Conditions

- **Mathematical Invariants:** Par-bond identity, `Dirty = Clean + Accrued`, yield-price monotonicity, positive convexity, `YTW <= min(YTM, YTC)`, finite-difference DV01 parity, and exact bootstrap par recovery.
- **Numerical Parity & Determinism:** 1,000 randomized bonds prove `< 1e-6` parity between `FastBatchPricer` and `BondPricer`; parallel `ForkJoinPool` execution matches sequential bit-for-bit.
- **Edge Cases:** Leap-year `Feb 29` EOM schedules, negative yields (`-1.5%`), irregular short front stubs, and 5,000-bond parallel stress workloads.

### 6. Empirical Benchmarks & Performance Metrics

- **Environment:** Docker (`eclipse-temurin:21-jre-alpine`), G1GC (`-Xms256m -Xmx1g`), 10,000-bond parallel batch (500-bond JIT warmup).
- **Exact `BigDecimal` Path:** `94,467 bonds/sec` (`105.86 ms`) | `p50: 70.94 us | p95: 177.00 us | p99: 2778.12 us`.
- **Fast Primitive Path:** `438,717 bonds/sec` (`22.79 ms`) | `p50: 19.57 us | p95: 41.56 us | p99: 75.86 us` (**4.64× speedup**, **36.6× lower p99 latency**).
- **Test Suite:** `25/25 tests passed (0 failures)` across 6 test suites (`FastPathParityTest`, `CurveAndBootstrapTest`, `CallableAndRiskTest`, `BondInvariantTest`, `EdgeCaseAndStressTest`, `DayCountTest`).

### 7. Trade-Off Analysis & Scalability Limits

- **Trade-Off:** Retaining `BigDecimal` for calendar accruals while offering a primitive `double[]` fast-path isolates GC allocation overhead to only audit/reporting workflows without sacrificing `< 1e-6` parity.
- **10× Scale Bottleneck:** At 1M+ bonds/sec, per-bond `LocalDate` schedule reconstruction in `FastBatchPricer` dominates CPU time. **Remediation:** Pre-cache template coupon-day schedules by `(frequency, maturityBucket)` and vectorize discounting across fixed-length arrays using Java's SIMD Vector API.

### 8. AI Assistance Audit Log (Mandatory)

- **AI Tools Used:** Antigravity (Gemini 4 Hydrogen).
- **Diagnosed Bug & Fix:** In `CurveBootstrapper`, naive sequential stripping evaluated prior coupon periods using flat extrapolation before solving the next knot, causing a `0.048` par-recovery error (`999.952` vs `1000.0`) when `YieldCurve` subsequently interpolated linearly across tenor gaps (`1Y -> 2Y`). Caught by `bootstrappedSpotCurveRepricesParInstrumentsToExactPar` and fixed by solving each knot via bounded bisection against the full candidate piecewise-linear curve.
