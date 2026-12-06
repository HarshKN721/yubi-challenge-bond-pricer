# Yubi High-Precision Bond Pricing Engine

Deterministic, ultra-low-latency fixed-income pricing, curve bootstrapping, risk analytics, and demand-elasticity engine built in **Java 21** with **Maven** and **Docker**.

## Purpose
Production fixed-income desks require deterministic pricing across heterogeneous term sheets, market curves, and day-count rules without floating-point drift or tail-latency spikes. This engine provides a dual-path architecture:
1. **20-Digit Exact `BigDecimal` Engine** (`ROUND_HALF_EVEN`) for regulatory/accounting accrual exactness, YTM/Z-Spread solving, callable Yield-to-Worst, and yield-shock ladders.
2. **Zero-Allocation Primitive Fast-Path** (`FastBatchPricer`) delivering **438,717 bonds/sec** (`p99: 75.86 us`) with proven `< 1e-6` numerical parity across 1,000+ randomized term sheets.
3. **100% Offline Virtual-Thread Web UI (`--serve`)** using JDK 21's built-in `HttpServer` (zero external dependencies/CDNs) for sub-millisecond interactive pricing, cash-flow tables, and HTML5 Canvas curves.

## Architecture & Repository Structure

```text
yubi-challenge-/
├── README.md
├── SUBMISSION.md
├── Dockerfile
├── Makefile
├── pom.xml
├── data/sample_market.csv
├── src/com/yubi/pricing/
│   ├── Main.java
│   ├── model/  (BondTermSheet, DayCountConvention, BusinessDayConvention, YieldCurve, PricingResult)
│   ├── engine/ (DayCountCalculator, CashFlowSchedule, CurveBootstrapper, BondPricer, FastBatchPricer, RiskAnalytics, ElasticityModel, CsvMarketLoader)
│   └── ui/     (WebUiServer - Offline Virtual-Thread Desk UI)
└── tests/com/yubi/pricing/
    ├── DayCountTest.java
    ├── BondInvariantTest.java
    ├── CurveAndBootstrapTest.java
    ├── FastPathParityTest.java
    ├── CallableAndRiskTest.java
    └── EdgeCaseAndStressTest.java
```

## One-Command Execution

### CLI Evaluation & Head-to-Head Benchmark (Docker)
Builds, runs all **25 JUnit 5 invariant/parity/stress tests**, prices `data/sample_market.csv`, verifies curve bootstrapping + Z-spread recovery, and runs the 10,000-bond Exact vs. Fast-Path benchmark:

```bash
docker build -t yubi-bond-pricer . && docker run --rm yubi-bond-pricer
```

### Launch Offline Low-Latency Web UI
Inside Docker (explicitly bind container interfaces for port forwarding) and open `http://localhost:8080`:

```bash
docker run --rm -p 8080:8080 yubi-bond-pricer --serve --bind-all
```

### Local Make / Maven Targets
```bash
make test
make run
make ui
```
