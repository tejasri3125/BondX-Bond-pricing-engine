package com.bondx.engine.curve;

import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a discount curve from market quotes.
 *
 * <h2>Par-yield bootstrap (US Treasury par curve, semi-annual bond-equivalent yields)</h2>
 * <ol>
 *   <li>Tenors up to 6 months are single-payment instruments: {@code DF(t) = (1 + y/2)^(-2t)}.</li>
 *   <li>Par yields are linearly interpolated onto a half-year grid {@code t_n = n/2} (flat beyond the ends).</li>
 *   <li>A par bond with coupon {@code c = y(t_n)} prices at exactly 1:
 *       {@code 1 = c/2 * sum_{i<n} DF_i + (1 + c/2) * DF_n}, hence the closed form
 *       {@code DF_n = (1 - c/2 * sum_{i<n} DF_i) / (1 + c/2)}.</li>
 * </ol>
 * Each step is one division on top of a running sum, so the bootstrap is O(n) with no root finding, and every input
 * par bond reprices to exactly par (checked by an invariant test).
 *
 * <p>Simplifications (documented trade-offs): the grid is in exact half-years rather than actual coupon dates, and
 * par yields are interpolated linearly (Treasury itself uses a monotone convex spline on its own inputs).
 */
public final class CurveBootstrapper {

    public enum QuoteType {
        /** Semi-annual par yields (bond-equivalent), e.g. the US Treasury par yield curve. */
        PAR,
        /** Semi-annually compounded zero-coupon yields. */
        ZERO
    }

    public record Quote(BigDecimal tenorYears, BigDecimal rate) {
    }

    /** One row of the bootstrapped curve, for display and auditing. */
    public record CurveRow(BigDecimal tenorYears, BigDecimal parYield, BigDecimal discountFactor,
                           BigDecimal zeroRateContinuous, BigDecimal zeroRateSemiAnnual, boolean inputNode) {
    }

    public record Result(YieldCurve curve, List<CurveRow> rows, List<Quote> quotes, QuoteType quoteType) {
    }

    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal MAX_TENOR = BigDecimal.valueOf(100);
    private static final BigDecimal MIN_RATE = new BigDecimal("-0.2");
    private static final BigDecimal MAX_RATE = BigDecimal.ONE;

    private CurveBootstrapper() {
    }

    public static Result bootstrap(List<Quote> rawQuotes, QuoteType type) {
        List<Quote> quotes = validate(rawQuotes);
        List<YieldCurve.Node> nodes = new ArrayList<>();
        List<CurveRow> rows = new ArrayList<>();

        if (type == QuoteType.ZERO) {
            for (Quote q : quotes) {
                BigDecimal df = semiAnnualDf(q.rate(), q.tenorYears());
                nodes.add(new YieldCurve.Node(q.tenorYears(), df));
            }
            YieldCurve curve = new YieldCurve(nodes);
            for (Quote q : quotes) {
                rows.add(row(curve, q.tenorYears(), null, true));
            }
            return new Result(curve, rows, quotes, type);
        }

        // 1. short end: single-payment instruments up to 6 months
        for (Quote q : quotes) {
            if (q.tenorYears().compareTo(HALF) < 0) {
                nodes.add(new YieldCurve.Node(q.tenorYears(), semiAnnualDf(q.rate(), q.tenorYears())));
            }
        }
        // 2. half-year grid up to the longest tenor
        BigDecimal maxTenor = quotes.get(quotes.size() - 1).tenorYears();
        int gridCount = maxTenor.multiply(BigDecimal.TWO).intValue(); // floor(maxTenor / 0.5)
        List<BigDecimal> gridDf = new ArrayList<>();
        BigDecimal sumDf = BigDecimal.ZERO;
        for (int n = 1; n <= gridCount; n++) {
            BigDecimal t = BigDecimal.valueOf(n).multiply(HALF);
            BigDecimal c = interpolatePar(quotes, t);
            BigDecimal halfC = c.divide(BigDecimal.TWO, Precision.MC);
            BigDecimal df = BigDecimal.ONE.subtract(halfC.multiply(sumDf, Precision.MC), Precision.MC)
                    .divide(BigDecimal.ONE.add(halfC, Precision.MC), Precision.MC);
            if (df.signum() <= 0) {
                throw new InvalidInputException("quotes", "par curve implies a non-positive discount factor at "
                        + t.toPlainString() + "y; the quotes are not arbitrage-free");
            }
            gridDf.add(df);
            sumDf = sumDf.add(df, Precision.MC);
            nodes.add(new YieldCurve.Node(t, df));
        }
        YieldCurve curve = new YieldCurve(nodes);
        for (YieldCurve.Node node : curve.nodes()) {
            BigDecimal t = node.time();
            boolean input = quotes.stream().anyMatch(q -> q.tenorYears().compareTo(t) == 0);
            rows.add(row(curve, t, interpolatePar(quotes, t), input));
        }
        return new Result(curve, rows, quotes, type);
    }

    /** Linear interpolation of quoted rates in tenor, flat outside the quoted range. */
    public static BigDecimal interpolatePar(List<Quote> quotes, BigDecimal t) {
        Quote first = quotes.get(0);
        Quote last = quotes.get(quotes.size() - 1);
        if (t.compareTo(first.tenorYears()) <= 0) {
            return first.rate();
        }
        if (t.compareTo(last.tenorYears()) >= 0) {
            return last.rate();
        }
        for (int i = 0; i + 1 < quotes.size(); i++) {
            Quote a = quotes.get(i);
            Quote b = quotes.get(i + 1);
            if (t.compareTo(b.tenorYears()) <= 0) {
                BigDecimal w = t.subtract(a.tenorYears(), Precision.MC)
                        .divide(b.tenorYears().subtract(a.tenorYears(), Precision.MC), Precision.MC);
                return a.rate().add(w.multiply(b.rate().subtract(a.rate(), Precision.MC), Precision.MC),
                        Precision.MC);
            }
        }
        return last.rate();
    }

    static BigDecimal semiAnnualDf(BigDecimal rate, BigDecimal t) {
        BigDecimal base = BigDecimal.ONE.add(rate.divide(BigDecimal.TWO, Precision.MC), Precision.MC);
        return BigMath.pow(base, t.multiply(BigDecimal.TWO, Precision.MC).negate());
    }

    private static CurveRow row(YieldCurve curve, BigDecimal t, BigDecimal par, boolean input) {
        BigDecimal df = curve.discountFactor(t);
        BigDecimal zc = curve.zeroRate(t);
        // semi-annual equivalent: 2 * (DF^(-1/(2t)) - 1)
        BigDecimal exponent = BigDecimal.ONE.divide(t.multiply(BigDecimal.TWO, Precision.MC), Precision.MC).negate();
        BigDecimal zs = BigMath.pow(df, exponent).subtract(BigDecimal.ONE, Precision.MC)
                .multiply(BigDecimal.TWO, Precision.MC);
        return new CurveRow(t, par, df, zc, zs, input);
    }

    private static List<Quote> validate(List<Quote> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new InvalidInputException("quotes", "at least one quote is required");
        }
        if (raw.size() > 200) {
            throw new InvalidInputException("quotes", "at most 200 quotes allowed");
        }
        List<Quote> q = new ArrayList<>(raw);
        for (Quote x : q) {
            if (x == null || x.tenorYears() == null || x.rate() == null) {
                throw new InvalidInputException("quotes", "tenor and rate are required for every quote");
            }
            if (x.tenorYears().signum() <= 0 || x.tenorYears().compareTo(MAX_TENOR) > 0) {
                throw new InvalidInputException("quotes", "tenor must be in (0, 100] years");
            }
            if (x.rate().compareTo(MIN_RATE) < 0 || x.rate().compareTo(MAX_RATE) > 0) {
                throw new InvalidInputException("quotes", "rate must be a decimal in [-0.2, 1]");
            }
        }
        q.sort((a, b) -> a.tenorYears().compareTo(b.tenorYears()));
        for (int i = 1; i < q.size(); i++) {
            if (q.get(i).tenorYears().compareTo(q.get(i - 1).tenorYears()) == 0) {
                throw new InvalidInputException("quotes", "duplicate tenor " + q.get(i).tenorYears().toPlainString());
            }
        }
        return q;
    }
}
