# Yubi High-Precision Bond Pricing Engine

Deterministic, high-throughput fixed-income pricing and elasticity engine built in **Java 21** with **Maven** and **Docker**.

## Architecture & Execution Flow

1. **Term-Sheet & Market Ingestion (`BondTermSheet.java`, `CsvMarketLoader.java`)**: Immutable Java 21 `record` enforcing positive notional, valid coupon frequencies (`0, 1, 2, 4, 12`), business-day roll conventions (`UNADJUSTED`, `FOLLOWING`, `MODIFIED_FOLLOWING`, `PRECEDING`), and dynamic CSV loading (`data/sample_market.csv` or `--csv <path>`).
2. **Day-Count Engine (`DayCountCalculator.java`)**: 20-digit `BigDecimal` (`ROUND_HALF_EVEN`) year-fraction calculations for `ACT/360`, `ACT/365F`, `30/360 US`, and `ACT/ACT ICMA`.
3. **Cash-Flow Schedule (`CashFlowSchedule.java`)**: Backward schedule generation from maturity preserving End-of-Month (EOM) conventions, leap-year Feb 29 boundaries, weekend business-day rolling, and irregular front stubs.
4. **Pricing, Spot Curve & Analytics (`BondPricer.java`, `YieldCurve.java`, `ElasticityModel.java`)**:
   - Clean/Dirty Price, Accrued Interest, Macaulay Duration, Modified Duration, Convexity, and DV01.
   - Yield-to-Maturity (YTM) solver using Newton-Raphson with a guaranteed bisection fallback (`[-50%, +200%]`).
   - Piecewise-linear zero/spot `YieldCurve` discounting and Z-spread root-finding (`solveZSpread`).
   - Institutional Price Elasticity of Demand ($Q(P) = Q_0 (P / \text{Par})^k$).
5. **Parallel Batch Runner (`Main.java`)**: Evaluates dynamic CSV instruments, verifies spot-curve Z-spread recovery, and benchmarks 10,000 bonds across `ForkJoinPool.commonPool()`, reporting throughput and p50/p95/p99 latency.

## Repository Structure

```text
yubi-challenge-/
├── README.md
├── SUBMISSION.md
├── Dockerfile
├── Makefile
├── pom.xml
├── src/com/yubi/pricing/
│   ├── Main.java
│   ├── model/
│   └── engine/
└── tests/com/yubi/pricing/
    ├── DayCountTest.java
    ├── BondInvariantTest.java
    └── EdgeCaseAndStressTest.java
```

## One-Command Execution

Using Docker (builds, runs the full JUnit 5 invariant test suite, and executes the sample evaluation + 10,000-bond benchmark):

```bash
docker build -t yubi-bond-pricer . && docker run --rm yubi-bond-pricer
```

Or using `make` / Maven locally (requires Java 21 + Maven 3.9+):

```bash
make test
make run
```
