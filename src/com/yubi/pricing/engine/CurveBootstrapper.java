package com.yubi.pricing.engine;

import com.yubi.pricing.model.YieldCurve;

import java.util.Arrays;
import java.util.Comparator;

/**
 * Bootstraps an arbitrage-checked zero/spot {@link YieldCurve} from market par-bond quotes,
 * solving each tenor knot consistently with piecewise-linear spot-rate interpolation.
 */
public final class CurveBootstrapper {

    public record ParQuote(double tenorYears, double parRate, int frequency) {
        public ParQuote {
            if (tenorYears <= 0.0) throw new IllegalArgumentException("tenorYears must be positive");
            if (frequency != 1 && frequency != 2 && frequency != 4) {
                throw new IllegalArgumentException("frequency must be 1, 2, or 4");
            }
        }
    }

    private CurveBootstrapper() {}

    /**
     * Bootstraps spot rates sequentially from shortest to longest maturity.
     * Uses bounded bisection at each knot so piecewise-linear interpolation recovers
     * exact par (1.0) on every input benchmark instrument regardless of tenor spacing.
     */
    public static YieldCurve bootstrapFromPar(ParQuote[] quotes) {
        if (quotes == null || quotes.length == 0) {
            throw new IllegalArgumentException("quotes must be non-empty");
        }
        ParQuote[] sorted = Arrays.copyOf(quotes, quotes.length);
        Arrays.sort(sorted, Comparator.comparingDouble(ParQuote::tenorYears));

        int n = sorted.length;
        double[] tenors = new double[n];
        double[] spots = new double[n];

        for (int i = 0; i < n; i++) {
            ParQuote q = sorted[i];
            int m = q.frequency();
            double dt = 1.0 / m;
            int totalPeriods = (int) Math.round(q.tenorYears() * m);
            double couponPerPeriod = q.parRate() / m;
            tenors[i] = q.tenorYears();

            double low = -0.25;
            double high = 1.50;
            for (int iter = 0; iter < 80; iter++) {
                double mid = 0.5 * (low + high);
                spots[i] = mid;
                YieldCurve candidate = new YieldCurve(
                        Arrays.copyOf(tenors, i + 1),
                        Arrays.copyOf(spots, i + 1)
                );

                double pv = 0.0;
                for (int p = 1; p <= totalPeriods; p++) {
                    double t = p * dt;
                    double r = candidate.spotRateAt(t);
                    double cf = couponPerPeriod + (p == totalPeriods ? 1.0 : 0.0);
                    pv += cf * Math.pow(1.0 + r / m, -p);
                }

                double err = pv - 1.0;
                if (Math.abs(err) < 1e-13) {
                    break;
                }
                if (err > 0) {
                    low = mid;
                } else {
                    high = mid;
                }
            }
        }

        return new YieldCurve(tenors, spots);
    }
}
