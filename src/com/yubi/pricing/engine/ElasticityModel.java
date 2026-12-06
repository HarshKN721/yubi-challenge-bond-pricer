package com.yubi.pricing.engine;

import com.yubi.pricing.model.BondTermSheet;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Models institutional price elasticity of demand for fixed-income instruments:
 * Q(P) = Q_0 * (P / Par)^k, where k < 0 is the price elasticity coefficient.
 */
public final class ElasticityModel {

    private static final BigDecimal DELTA_PCT = new BigDecimal("0.0001"); // 1 bp price perturbation

    private ElasticityModel() {}

    /**
     * Computes projected demand Q(P) at the given clean price.
     */
    public static BigDecimal projectedDemand(BondTermSheet bond, BigDecimal cleanPrice) {
        if (cleanPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("cleanPrice must be positive for demand projection");
        }
        double ratio = cleanPrice.divide(bond.faceValue(), DayCountCalculator.MC).doubleValue();
        double demand = bond.baseDemand().doubleValue() * Math.pow(ratio, bond.elasticityK().doubleValue());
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
}
