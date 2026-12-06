package com.yubi.pricing.engine;

import com.yubi.pricing.model.BondTermSheet;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Models and calibrates institutional price elasticity of demand:
 * Q(P) = Q_0 * (P / Par)^k, supporting log-log OLS calibration with 95% CIs
 * and revenue-maximizing clearing-price analysis.
 */
public final class ElasticityModel {

    private static final BigDecimal DELTA_PCT = new BigDecimal("0.0001"); // 1 bp price perturbation

    public record CalibrationResult(
            double estimatedK,
            double baseDemandQ0,
            double rSquared,
            double stdErrorK,
            double ci95Lower,
            double ci95Upper
    ) {}

    private ElasticityModel() {}

    /**
     * Calibrates elasticity k and baseline demand Q0 via Ordinary Least Squares
     * on log(Q_i) = ln(Q0) + k * ln(P_i / parPrice), computing R^2 and 95% CI.
     */
    public static CalibrationResult calibrateFromOrders(double[] prices, double[] quantities, double parPrice) {
        if (prices == null || quantities == null || prices.length != quantities.length || prices.length < 3) {
            throw new IllegalArgumentException("At least 3 valid (price, quantity) observations required");
        }
        if (parPrice <= 0.0 || !Double.isFinite(parPrice)) {
            throw new IllegalArgumentException("parPrice must be positive and finite");
        }

        int n = prices.length;
        double[] x = new double[n];
        double[] y = new double[n];
        double sumX = 0.0, sumY = 0.0;

        for (int i = 0; i < n; i++) {
            if (prices[i] <= 0.0 || quantities[i] <= 0.0 || !Double.isFinite(prices[i]) || !Double.isFinite(quantities[i])) {
                throw new IllegalArgumentException("Prices and quantities must be strictly positive finite numbers");
            }
            x[i] = Math.log(prices[i] / parPrice);
            y[i] = Math.log(quantities[i]);
            sumX += x[i];
            sumY += y[i];
        }

        double meanX = sumX / n;
        double meanY = sumY / n;
        double sxx = 0.0, sxy = 0.0, syy = 0.0;
        for (int i = 0; i < n; i++) {
            double dx = x[i] - meanX;
            double dy = y[i] - meanY;
            sxx += dx * dx;
            sxy += dx * dy;
            syy += dy * dy;
        }
        if (sxx == 0.0) {
            throw new IllegalArgumentException("Zero variance in observed prices; cannot identify elasticity");
        }

        double k = sxy / sxx;
        double intercept = meanY - k * meanX;
        double q0 = Math.exp(intercept);

        double sse = 0.0;
        for (int i = 0; i < n; i++) {
            double pred = intercept + k * x[i];
            double err = y[i] - pred;
            sse += err * err;
        }
        double r2 = (syy > 0.0) ? Math.max(0.0, 1.0 - sse / syy) : 1.0;
        double seK = Math.sqrt((sse / (n - 2)) / sxx);
        double margin = 1.96 * seK;

        return new CalibrationResult(k, q0, r2, seK, k - margin, k + margin);
    }

    /**
     * Computes projected demand Q(P) at the given clean price.
     */
    public static BigDecimal projectedDemand(BondTermSheet bond, BigDecimal cleanPrice) {
        if (cleanPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("cleanPrice must be positive for demand projection");
        }
        double ratio = cleanPrice.divide(bond.faceValue(), DayCountCalculator.MC).doubleValue();
        double demand = bond.baseDemand().doubleValue() * StrictMath.pow(ratio, bond.elasticityK().doubleValue());
        return BigDecimal.valueOf(demand).setScale(8, RoundingMode.HALF_EVEN);
    }

    /**
     * Numerically verifies local point price elasticity of demand:
     * epsilon_d = (% change in Q) / (% change in P).
     */
    public static BigDecimal pointElasticity(BondTermSheet bond, BigDecimal cleanPrice) {
        BigDecimal pUp = cleanPrice.multiply(BigDecimal.ONE.add(DELTA_PCT), DayCountCalculator.MC);
        BigDecimal q0 = projectedDemand(bond, cleanPrice);
        BigDecimal q1 = projectedDemand(bond, pUp);

        BigDecimal pctChangeQ = q1.subtract(q0).divide(q0, DayCountCalculator.MC);
        return pctChangeQ.divide(DELTA_PCT, DayCountCalculator.MC).setScale(8, RoundingMode.HALF_EVEN);
    }

    /**
     * Finds the revenue/proceeds-maximizing clean price within [minPrice, maxPrice]
     * for issuer primary placement: max P * Q(P).
     */
    public static BigDecimal optimalPlacementPrice(BondTermSheet bond, double minPrice, double maxPrice) {
        double bestPrice = minPrice;
        double bestRevenue = -1.0;
        int steps = 200;
        double step = (maxPrice - minPrice) / steps;
        for (int i = 0; i <= steps; i++) {
            double p = minPrice + i * step;
            double q = projectedDemand(bond, BigDecimal.valueOf(p)).doubleValue();
            double rev = p * q;
            if (rev > bestRevenue) {
                bestRevenue = rev;
                bestPrice = p;
            }
        }
        return BigDecimal.valueOf(bestPrice).setScale(4, RoundingMode.HALF_EVEN);
    }
}
