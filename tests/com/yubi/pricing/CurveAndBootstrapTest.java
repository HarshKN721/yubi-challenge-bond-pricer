package com.yubi.pricing;

import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.CurveBootstrapper;
import com.yubi.pricing.engine.CurveBootstrapper.ParQuote;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import com.yubi.pricing.model.YieldCurve;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CurveAndBootstrapTest {

    @Test
    void bootstrappedSpotCurveRepricesParInstrumentsToExactPar() {
        ParQuote[] quotes = {
                new ParQuote(0.5, 0.040, 2),
                new ParQuote(1.0, 0.042, 2),
                new ParQuote(2.0, 0.045, 2),
                new ParQuote(5.0, 0.049, 2),
                new ParQuote(10.0, 0.052, 2)
        };
        YieldCurve spotCurve = CurveBootstrapper.bootstrapFromPar(quotes);

        LocalDate issue = LocalDate.of(2026, 1, 15);
        for (ParQuote q : quotes) {
            int months = (int) Math.round(q.tenorYears() * 12);
            BondTermSheet parBond = new BondTermSheet(
                    "PAR-" + q.tenorYears(), new BigDecimal("1000"), BigDecimal.valueOf(q.parRate()),
                    q.frequency(), issue, issue.plusMonths(months),
                    DayCountConvention.THIRTY_360_US, new BigDecimal("1000"), new BigDecimal("-1.0")
            );
            PricingResult res = BondPricer.priceFromCurve(parBond, issue, spotCurve, 0.0);
            assertEquals(1000.0, res.cleanPrice().doubleValue(), 1e-4,
                    "Bootstrapped curve failed par recovery at tenor " + q.tenorYears());
        }
    }

    @Test
    void upwardSlopingParCurveYieldsSpotRatesAboveParAtLongEnd() {
        YieldCurve curve = CurveBootstrapper.bootstrapFromPar(new ParQuote[]{
                new ParQuote(1.0, 0.040, 2),
                new ParQuote(5.0, 0.050, 2),
                new ParQuote(10.0, 0.060, 2)
        });
        assertTrue(curve.spotRateAt(10.0) > 0.060);
    }

    @Test
    void rejectsInvertedOrNonIncreasingTenors() {
        assertThrows(IllegalArgumentException.class, () ->
                new YieldCurve(new double[]{2.0, 1.0}, new double[]{0.04, 0.05}));
        assertThrows(IllegalArgumentException.class, () ->
                new YieldCurve(new double[]{0.0, 1.0}, new double[]{0.04, 0.05}));
    }
}
