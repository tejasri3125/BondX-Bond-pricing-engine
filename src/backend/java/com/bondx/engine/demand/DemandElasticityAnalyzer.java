package com.bondx.engine.demand;

import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.Precision;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Price elasticity of demand for a bond issue, estimated from a bid book (book-building / auction bids).
 *
 * <h2>Model</h2>
 * Each bid is (limit price per 100, quantity). An investor bidding at price p also takes the bond at any lower
 * price, so the quantity demanded at price P is the <b>cumulative</b> quantity of bids with limit {@code >= P}:
 * {@code Q(P) = sum_{p_i >= P} q_i}. This is a downward-sloping demand curve by construction.
 *
 * <h2>Outputs</h2>
 * <ul>
 *   <li><b>Arc (midpoint) elasticity</b> between consecutive price levels:
 *       {@code E = [(Q2-Q1)/((Q1+Q2)/2)] / [(P2-P1)/((P1+P2)/2)]}. Symmetric in direction, exact in BigDecimal.</li>
 *   <li><b>Constant elasticity</b> from OLS on {@code ln Q = a + b ln P}: {@code b} is the elasticity, reported
 *       with standard error, t-statistic, p-value, 95% CI (Student t, n-2 df) and R^2.</li>
 *   <li><b>Uniform-price clearing</b> for an issue size S: walk bids from the highest price down until cumulative
 *       quantity reaches S. The marginal bid's price clears the issue; bids at that price are filled pro rata.
 *       Bid-to-cover = total demand / S.</li>
 *   <li><b>Link to bond risk</b>: price and yield are tied by modified duration D, so a 1bp yield rise changes
 *       price by about {@code -D * 0.0001} (relative) and demand by {@code b * (-D * 0.0001)}. This turns the
 *       demand elasticity into "investor quantity per basis point", which is what an issuer pricing a deal needs.</li>
 * </ul>
 */
public final class DemandElasticityAnalyzer {

    public static final int MAX_BIDS = 10_000;

    public record Bid(BigDecimal price, BigDecimal quantity) {
    }

    public record DemandPoint(BigDecimal price, BigDecimal bidQuantity, BigDecimal cumulativeQuantity,
                              BigDecimal revenue, BigDecimal arcElasticityToNext) {
    }

    public record Regression(double elasticity, double intercept, double standardError, double tStatistic,
                             double pValue, double ci95Low, double ci95High, double rSquared, int observations,
                             String classification) {
    }

    public record Clearing(BigDecimal issueSize, BigDecimal totalDemand, BigDecimal bidToCover,
                           BigDecimal clearingPrice, BigDecimal marginalFillRatio, boolean fullySubscribed,
                           BigDecimal proceeds) {
    }

    public record YieldLink(BigDecimal modifiedDuration, BigDecimal yield, BigDecimal demandChangePctPerBp,
                            BigDecimal yieldElasticityOfDemand) {
    }

    public record Result(List<DemandPoint> curve, Regression regression, Clearing clearing, YieldLink yieldLink,
                         DemandPoint revenueMaximizingPoint) {
    }

    private DemandElasticityAnalyzer() {
    }

    public static Result analyze(List<Bid> bids, BigDecimal issueSize, BigDecimal modifiedDuration,
                                 BigDecimal yield) {
        validate(bids, issueSize);
        // aggregate by price level, descending price
        TreeMap<BigDecimal, BigDecimal> byPrice = new TreeMap<>((a, b) -> b.compareTo(a));
        for (Bid b : bids) {
            byPrice.merge(b.price().stripTrailingZeros(), b.quantity(), (x, y) -> x.add(y, Precision.MC));
        }
        if (byPrice.size() < 2) {
            throw new InvalidInputException("bids", "at least 2 distinct price levels are required");
        }
        // cumulative demand, built from the highest price down
        List<BigDecimal[]> levels = new ArrayList<>(); // [price, bidQty, cumQty]
        BigDecimal cum = BigDecimal.ZERO;
        for (Map.Entry<BigDecimal, BigDecimal> e : byPrice.entrySet()) {
            cum = cum.add(e.getValue(), Precision.MC);
            levels.add(new BigDecimal[]{e.getKey(), e.getValue(), cum});
        }
        // present ascending by price
        List<BigDecimal[]> asc = new ArrayList<>(levels);
        java.util.Collections.reverse(asc);
        List<DemandPoint> curve = new ArrayList<>();
        DemandPoint best = null;
        for (int i = 0; i < asc.size(); i++) {
            BigDecimal p = asc.get(i)[0];
            BigDecimal q = asc.get(i)[2];
            BigDecimal arc = null;
            if (i + 1 < asc.size()) {
                arc = arcElasticity(p, q, asc.get(i + 1)[0], asc.get(i + 1)[2]);
            }
            BigDecimal revenue = p.multiply(q, Precision.MC).divide(Precision.HUNDRED, Precision.MC);
            DemandPoint dp = new DemandPoint(p, asc.get(i)[1], q, revenue, arc);
            curve.add(dp);
            if (best == null || revenue.compareTo(best.revenue()) > 0) {
                best = dp;
            }
        }
        Regression reg = curve.size() >= 3 ? regress(curve) : null;
        Clearing clearing = issueSize == null ? null : clear(levels, issueSize, cum);
        YieldLink link = null;
        if (reg != null && modifiedDuration != null) {
            BigDecimal b = BigDecimal.valueOf(reg.elasticity());
            BigDecimal perBp = b.multiply(modifiedDuration.negate(), Precision.MC)
                    .multiply(Precision.BASIS_POINT, Precision.MC).multiply(Precision.HUNDRED, Precision.MC);
            BigDecimal yieldElast = yield == null ? null
                    : b.multiply(modifiedDuration.negate(), Precision.MC).multiply(yield, Precision.MC);
            link = new YieldLink(modifiedDuration, yield, perBp, yieldElast);
        }
        return new Result(curve, reg, clearing, link, best);
    }

    static BigDecimal arcElasticity(BigDecimal p1, BigDecimal q1, BigDecimal p2, BigDecimal q2) {
        BigDecimal dq = q2.subtract(q1, Precision.MC)
                .divide(q1.add(q2, Precision.MC).divide(BigDecimal.TWO, Precision.MC), Precision.MC);
        BigDecimal dp = p2.subtract(p1, Precision.MC)
                .divide(p1.add(p2, Precision.MC).divide(BigDecimal.TWO, Precision.MC), Precision.MC);
        return dq.divide(dp, Precision.MC);
    }

    static Regression regress(List<DemandPoint> curve) {
        int n = curve.size();
        double[] x = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = Math.log(curve.get(i).price().doubleValue());
            y[i] = Math.log(curve.get(i).cumulativeQuantity().doubleValue());
        }
        double mx = 0;
        double my = 0;
        for (int i = 0; i < n; i++) {
            mx += x[i];
            my += y[i];
        }
        mx /= n;
        my /= n;
        double sxx = 0;
        double sxy = 0;
        double syy = 0;
        for (int i = 0; i < n; i++) {
            sxx += (x[i] - mx) * (x[i] - mx);
            sxy += (x[i] - mx) * (y[i] - my);
            syy += (y[i] - my) * (y[i] - my);
        }
        if (sxx == 0) {
            throw new InvalidInputException("bids", "prices have no variation; elasticity is undefined");
        }
        double b = sxy / sxx;
        double a = my - b * mx;
        double sse = 0;
        for (int i = 0; i < n; i++) {
            double r = y[i] - (a + b * x[i]);
            sse += r * r;
        }
        int df = n - 2;
        double r2 = syy == 0 ? 1.0 : 1.0 - sse / syy;
        double se = df > 0 ? Math.sqrt(sse / df / sxx) : Double.NaN;
        double t = se > 0 ? b / se : Double.POSITIVE_INFINITY;
        double p = df > 0 && Double.isFinite(t) ? StudentT.twoSidedP(t, df) : 0.0;
        double tc = df > 0 ? StudentT.quantile(0.975, df) : Double.NaN;
        double lo = b - tc * se;
        double hi = b + tc * se;
        double ab = Math.abs(b);
        String cls = Math.abs(ab - 1) < 0.05 ? "UNIT_ELASTIC" : ab > 1 ? "ELASTIC" : "INELASTIC";
        return new Regression(b, a, se, t, p, lo, hi, r2, n, cls);
    }

    static Clearing clear(List<BigDecimal[]> levelsDescending, BigDecimal issueSize, BigDecimal total) {
        BigDecimal before = BigDecimal.ZERO;
        BigDecimal cover = total.divide(issueSize, Precision.MC);
        for (BigDecimal[] level : levelsDescending) {
            BigDecimal after = level[2];
            if (after.compareTo(issueSize) >= 0) {
                BigDecimal need = issueSize.subtract(before, Precision.MC);
                BigDecimal ratio = need.divide(level[1], Precision.MC);
                BigDecimal proceeds = level[0].multiply(issueSize, Precision.MC).divide(Precision.HUNDRED,
                        Precision.MC);
                return new Clearing(issueSize, total, cover, level[0], ratio, true, proceeds);
            }
            before = after;
        }
        // undersubscribed: everything is allotted at the lowest bid price
        BigDecimal[] lowest = levelsDescending.get(levelsDescending.size() - 1);
        BigDecimal proceeds = lowest[0].multiply(total, Precision.MC).divide(Precision.HUNDRED, Precision.MC);
        return new Clearing(issueSize, total, cover, lowest[0], BigDecimal.ONE, false, proceeds);
    }

    private static void validate(List<Bid> bids, BigDecimal issueSize) {
        if (bids == null || bids.isEmpty()) {
            throw new InvalidInputException("bids", "at least 2 bids are required");
        }
        if (bids.size() > MAX_BIDS) {
            throw new InvalidInputException("bids", "at most " + MAX_BIDS + " bids allowed");
        }
        List<InvalidInputException.Violation> v = new ArrayList<>();
        for (int i = 0; i < bids.size(); i++) {
            Bid b = bids.get(i);
            if (b == null || b.price() == null || b.quantity() == null) {
                v.add(new InvalidInputException.Violation("bids[" + i + "]", "price and quantity are required"));
                continue;
            }
            if (b.price().signum() <= 0 || b.price().compareTo(BigDecimal.valueOf(10_000)) > 0) {
                v.add(new InvalidInputException.Violation("bids[" + i + "].price", "must be in (0, 10000]"));
            }
            if (b.quantity().signum() <= 0 || b.quantity().compareTo(new BigDecimal("1e15")) > 0) {
                v.add(new InvalidInputException.Violation("bids[" + i + "].quantity", "must be in (0, 1e15]"));
            }
        }
        if (issueSize != null && (issueSize.signum() <= 0 || issueSize.compareTo(new BigDecimal("1e15")) > 0)) {
            v.add(new InvalidInputException.Violation("issueSize", "must be in (0, 1e15]"));
        }
        if (!v.isEmpty()) {
            throw new InvalidInputException(v);
        }
    }
}
