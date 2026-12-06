package com.bondx.engine.risk;

import com.bondx.engine.curve.CurveBootstrapper;
import com.bondx.engine.curve.CurvePricer;
import com.bondx.engine.curve.YieldCurve;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondCashFlows;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Key-rate durations: bump one market quote by +/-1bp, re-bootstrap the curve, reprice at constant z-spread.
 * {@code KRD_i = (P(-1bp_i) - P(+1bp_i)) / (2 * P * 0.0001)}.
 *
 * <p>Because par yields are linearly interpolated and the bootstrap is linear-ish in the quotes, the KRDs sum to
 * the parallel-shift (curve) duration up to second-order terms; an invariant test checks this.
 */
public final class KeyRateAnalyzer {

    public record KeyRate(BigDecimal tenorYears, BigDecimal duration, BigDecimal dv01Per100) {
    }

    public record Result(List<KeyRate> keyRates, BigDecimal parallelDuration, BigDecimal sumOfKeyRates) {
    }

    private KeyRateAnalyzer() {
    }

    public static Result analyze(BondCashFlows cf, List<CurveBootstrapper.Quote> quotes,
                                 CurveBootstrapper.QuoteType type, BigDecimal zSpread) {
        BigDecimal z = zSpread == null ? BigDecimal.ZERO : zSpread;
        BigDecimal h = Precision.BASIS_POINT;
        YieldCurve base = CurveBootstrapper.bootstrap(quotes, type).curve();
        BigDecimal p0 = CurvePricer.dirtyPrice(cf, base, z);
        BigDecimal denom = BigDecimal.TWO.multiply(p0, Precision.MC).multiply(h, Precision.MC);

        List<KeyRate> out = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < quotes.size(); i++) {
            BigDecimal pUp = CurvePricer.dirtyPrice(cf, bumped(quotes, type, i, h), z);
            BigDecimal pDown = CurvePricer.dirtyPrice(cf, bumped(quotes, type, i, h.negate()), z);
            BigDecimal krd = pDown.subtract(pUp, Precision.MC).divide(denom, Precision.MC);
            BigDecimal dv01 = pDown.subtract(pUp, Precision.MC).divide(BigDecimal.TWO, Precision.MC);
            out.add(new KeyRate(quotes.get(i).tenorYears(), krd, dv01));
            sum = sum.add(krd, Precision.MC);
        }
        BigDecimal pUp = CurvePricer.dirtyPrice(cf, bumpedAll(quotes, type, h), z);
        BigDecimal pDown = CurvePricer.dirtyPrice(cf, bumpedAll(quotes, type, h.negate()), z);
        BigDecimal parallel = pDown.subtract(pUp, Precision.MC).divide(denom, Precision.MC);
        return new Result(out, parallel, sum);
    }

    private static YieldCurve bumped(List<CurveBootstrapper.Quote> quotes, CurveBootstrapper.QuoteType type,
                                     int index, BigDecimal h) {
        List<CurveBootstrapper.Quote> q = new ArrayList<>(quotes);
        CurveBootstrapper.Quote old = q.get(index);
        q.set(index, new CurveBootstrapper.Quote(old.tenorYears(), old.rate().add(h)));
        return CurveBootstrapper.bootstrap(q, type).curve();
    }

    private static YieldCurve bumpedAll(List<CurveBootstrapper.Quote> quotes, CurveBootstrapper.QuoteType type,
                                        BigDecimal h) {
        List<CurveBootstrapper.Quote> q = new ArrayList<>();
        for (CurveBootstrapper.Quote old : quotes) {
            q.add(new CurveBootstrapper.Quote(old.tenorYears(), old.rate().add(h)));
        }
        return CurveBootstrapper.bootstrap(q, type).curve();
    }
}
