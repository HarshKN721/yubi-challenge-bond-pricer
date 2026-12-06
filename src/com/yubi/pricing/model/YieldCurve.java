package com.yubi.pricing.model;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable zero/spot yield curve supporting deterministic piecewise-linear
 * interpolation across tenors (in years) with flat extrapolation outside bounds.
 */
public final class YieldCurve {

    private final double[] tenorsYears;
    private final double[] spotRates;

    public YieldCurve(double[] tenorsYears, double[] spotRates) {
        Objects.requireNonNull(tenorsYears, "tenorsYears must not be null");
        Objects.requireNonNull(spotRates, "spotRates must not be null");
        if (tenorsYears.length == 0 || tenorsYears.length != spotRates.length) {
            throw new IllegalArgumentException("tenorsYears and spotRates must be non-empty and equal length");
        }
        for (int i = 0; i < tenorsYears.length; i++) {
            if (tenorsYears[i] <= 0.0) {
                throw new IllegalArgumentException("Tenors must be strictly positive");
            }
            if (i > 0 && tenorsYears[i] <= tenorsYears[i - 1]) {
                throw new IllegalArgumentException("Tenors must be strictly increasing");
            }
        }
        this.tenorsYears = Arrays.copyOf(tenorsYears, tenorsYears.length);
        this.spotRates = Arrays.copyOf(spotRates, spotRates.length);
    }

    /**
     * Returns the interpolated annualized spot rate at time {@code tYears}.
     */
    public double spotRateAt(double tYears) {
        if (tYears <= tenorsYears[0]) {
            return spotRates[0];
        }
        int last = tenorsYears.length - 1;
        if (tYears >= tenorsYears[last]) {
            return spotRates[last];
        }
        int idx = Arrays.binarySearch(tenorsYears, tYears);
        if (idx >= 0) {
            return spotRates[idx];
        }
        int right = -idx - 1;
        int left = right - 1;
        double weight = (tYears - tenorsYears[left]) / (tenorsYears[right] - tenorsYears[left]);
        return spotRates[left] + weight * (spotRates[right] - spotRates[left]);
    }
}
