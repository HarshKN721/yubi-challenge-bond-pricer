**Submission Header:** Problem 1 – High-Precision Bond Pricing Engine  
**Candidate Name:** [Your Full Name]  
**Institution & Roll Identifier:** [VIT | Your Roll Number]  
**GitHub Repository Link:** https://github.com/HarshKN721/yubi-challenge-bond-pricer  
**Target Commit Hash:** [Exact 7-to-40 character Git SHA]  

---

### 1. Problem Definition
Institutional fixed-income platforms require a deterministic, low-latency pricing engine capable of valuing heterogeneous bond term sheets without floating-point drift. The system must support standard day-count conventions (`ACT/360`, `ACT/365F`, `30/360 US`, `ACT/ACT ICMA`), irregular coupon schedules, accrued interest, Yield-to-Maturity (YTM) inversion, risk sensitivities (Duration, Convexity, DV01), and price elasticity of demand under high-throughput batch workloads.

### 2. Solution Approach with Use Case
From a desk analyst or institutional API perspective, the workflow is:
1. **Ingest Term Sheet:** Construct an immutable `BondTermSheet` (notional, coupon, frequency, issue/maturity, day-count, demand elasticity).
2. **Generate Schedule:** Derive deterministic future cash flows backward from maturity to preserve regular coupon dates and front stubs.
3. **Price & Invert:** Compute dirty/clean price, accrued interest, duration, convexity, and DV01 from yield—or invert clean price to YTM.
4. **Assess Demand Impact:** Evaluate projected institutional demand and point elasticity at the clearing price.

**Key Decision Trade-Off:** We chose **Java 21** over C++20 to leverage `BigDecimal` (`HALF_EVEN`) for exact accrual math, `java.time.LocalDate` for calendar correctness, and `ForkJoinPool` for lock-free batch parallelism, while keeping the codebase cleanly maintainable.

### 3. User Interface Design
The engine exposes a deterministic CLI and batch-benchmark interface (`Main.java`) outputting aligned tabular pricing/risk metrics for sample instruments alongside p50/p95/p99 latency and throughput statistics.

### 4. System Architecture & Technical Approach
- **Domain Models (`model/`):** Immutable Java `record` types (`BondTermSheet`, `PricingResult`) and enums (`DayCountConvention`, `BusinessDayConvention`) plus piecewise-linear `YieldCurve` interpolation.
- **Exact Accrual Math (`DayCountCalculator`, `CashFlowSchedule`):** Uses `MathContext(20, RoundingMode.HALF_EVEN)` for all day-count year fractions, weekend rolling, and coupon amounts.
- **Pricing & Root-Finding (`BondPricer`, `CsvMarketLoader`):** Loads external CSV market data and discounts cash flows via flat YTM or spot `YieldCurve` + Z-spread. YTM inversion uses analytical Newton-Raphson ($\frac{dP}{dy} = -\text{ModDur} \cdot P_{\text{dirty}}$) with a bounded bisection fallback over $[-0.50, 2.00]$; Z-spread inversion bisects over $[-0.25, 1.00]$.
- **Demand Elasticity (`ElasticityModel`):** Models institutional demand as $Q(P) = Q_0 (P / \text{Par})^k$ and verifies local point elasticity $\varepsilon_d = \frac{\%\Delta Q}{\%\Delta P}$.

### 5. Invariants, Concurrency & Edge Conditions
- **Par-Bond Identity:** On coupon dates where $\text{coupon} = \text{YTM}$, $\text{Clean Price} \equiv \text{Par}$.
- **Accounting Identity:** $\text{Dirty Price} \equiv \text{Clean Price} + \text{Accrued Interest}$ across all conventions.
- **Monotonicity & Convexity:** Price strictly decreases with yield ($\partial P / \partial y < 0$) and convexity remains strictly positive.
- **Determinism & Thread Safety:** Zero mutable shared state enables lock-free parallel evaluation across `ForkJoinPool` with bit-identical results.
- **Edge Cases Tested:** Leap-year `Feb 29` EOM schedules, negative yields (`-1.5%`), irregular short front stubs, and 5,000-bond parallel stress tests.

### 6. Empirical Benchmarks & Performance Metrics
- **Environment:** Docker (`eclipse-temurin:21-jre-alpine`), G1GC (`-Xms256m -Xmx1g`), 10,000-bond parallel batch (500-bond JIT warmup).
- **Throughput:** `56,199 bonds/sec` (`177.94 ms` total for 10,000 heterogeneous bonds).
- **Latency:** `p50: 121.01 us | p95: 374.31 us | p99: 4483.00 us`
- **Invariant Suite:** `17/17 tests passed (0 failures, 0 errors)` across `BondInvariantTest` (7), `EdgeCaseAndStressTest` (6), and `DayCountTest` (4), plus exact `50.00 bps` Z-spread recovery.

### 7. Trade-Off Analysis & Scalability Limits
- **Trade-Off:** Using `BigDecimal` for accruals + `double` (`Math.pow`) for fractional discounting balances exact calendar accounting with sub-millisecond inner-loop speed. Pure `BigDecimal` exponentiation would be 20–50× slower.
- **10× Scale Bottleneck:** At 100,000+ bonds/sec, per-bond `ArrayList<CashFlow>` allocations create GC pressure and `ForkJoinPool` work-stealing overhead. **Remediation:** Pre-allocate thread-local cash-flow buffers (object pooling) or flatten cash flows into primitive `double[]` arrays (Structure-of-Arrays) for SIMD/Vector API acceleration.

### 8. AI Assistance Audit Log (Mandatory)
- **AI Tools Used:** Antigravity (Gemini 4 Hydrogen).
- **Diagnosed Bug & Fix:** During backward coupon schedule generation in `CashFlowSchedule`, `LocalDate.minusMonths()` on an end-of-month bond (e.g., `2028-02-29` leap year) drifts to `2027-08-28` and permanently loses the 31st-day EOM anchor for subsequent `August 31` coupons. We diagnosed this calendar truncation behavior and fixed it by tracking `maturityIsEom` and applying `YearMonth.from(next).atEndOfMonth()` at each backward step, verified by `leapYearEndOfMonthSchedulePreserved`.
