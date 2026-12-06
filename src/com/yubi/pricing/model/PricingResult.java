package com.yubi.pricing.model;

import java.math.BigDecimal;

/**
 * Deterministic output of the bond pricing and elasticity engine.
 */
public record PricingResult(
        String bondId,
        BigDecimal dirtyPrice,
        BigDecimal cleanPrice,
        BigDecimal accruedInterest,
        BigDecimal yieldToMaturity,
        BigDecimal macaulayDuration,
        BigDecimal modifiedDuration,
        BigDecimal convexity,
        BigDecimal dv01,
        BigDecimal projectedDemand,
        BigDecimal priceElasticityOfDemand
) {}
