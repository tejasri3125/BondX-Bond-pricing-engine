package com.bondx.engine.curve;

import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Discount curve defined by discount factors at node times (years, ACT/365F).
 *
 * <h2>Interpolation: log-linear on discount factors</h2>
 * {@code ln DF(t)} is linear between nodes, which means the instantaneous forward rate is constant between nodes
 * (piecewise-flat forwards). This is the standard robust choice: it is local (a node only affects its two
 * neighbouring intervals, which makes key-rate durations meaningful) and it cannot create the oscillations a
 * cubic spline can.
 * <p>Extrapolation: flat continuously-compounded zero rate before the first node and after the last node.
 * <p>Immutable; safe to share across pricing threads.
 */
public final class YieldCurve {

    public record Node(BigDecimal time, BigDecimal discountFactor) {
    }

    private final BigDecimal[] times;
    private final BigDecimal[] lnDf;
    private final List<Node> nodes;

    public YieldCurve(List<Node> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            throw new IllegalArgumentException("curve needs at least one node");
        }
        List<Node> sorted = new ArrayList<>(nodes);
        sorted.sort((a, b) -> a.time().compareTo(b.time()));
        times = new BigDecimal[sorted.size()];
        lnDf = new BigDecimal[sorted.size()];
        for (int i = 0; i < sorted.size(); i++) {
            Node n = sorted.get(i);
            if (n.time().signum() <= 0) {
                throw new IllegalArgumentException("node times must be > 0");
            }
            if (i > 0 && n.time().compareTo(times[i - 1]) == 0) {
                throw new IllegalArgumentException("duplicate node time " + n.time());
            }
            if (n.discountFactor().signum() <= 0) {
                throw new IllegalArgumentException("discount factors must be > 0");
            }
            times[i] = n.time();
            lnDf[i] = BigMath.ln(n.discountFactor());
        }
        this.nodes = Collections.unmodifiableList(sorted);
    }

    public List<Node> nodes() {
        return nodes;
    }

    /** {@code ln DF(t)}, interpolated. */
    public BigDecimal lnDiscountFactor(BigDecimal t) {
        if (t.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        int n = times.length;
        if (t.compareTo(times[0]) <= 0) {
            return lnDf[0].multiply(t, Precision.MC).divide(times[0], Precision.MC);
        }
        if (t.compareTo(times[n - 1]) >= 0) {
            return lnDf[n - 1].multiply(t, Precision.MC).divide(times[n - 1], Precision.MC);
        }
        // binary search for the interval [times[lo], times[lo+1]] containing t
        int lo = 0;
        int hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (times[mid].compareTo(t) <= 0) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        BigDecimal w = t.subtract(times[lo], Precision.MC)
                .divide(times[hi].subtract(times[lo], Precision.MC), Precision.MC);
        return lnDf[lo].add(w.multiply(lnDf[hi].subtract(lnDf[lo], Precision.MC), Precision.MC), Precision.MC);
    }

    public BigDecimal discountFactor(BigDecimal t) {
        return BigMath.exp(lnDiscountFactor(t));
    }

    /** Continuously-compounded zero rate {@code -ln DF(t) / t}. */
    public BigDecimal zeroRate(BigDecimal t) {
        if (t.signum() <= 0) {
            return lnDf[0].negate().divide(times[0], Precision.MC);
        }
        return lnDiscountFactor(t).negate().divide(t, Precision.MC);
    }

    /** Continuously-compounded forward rate between t1 and t2. */
    public BigDecimal forwardRate(BigDecimal t1, BigDecimal t2) {
        BigDecimal dt = t2.subtract(t1, Precision.MC);
        if (dt.signum() <= 0) {
            throw new IllegalArgumentException("t2 must be after t1");
        }
        return lnDiscountFactor(t1).subtract(lnDiscountFactor(t2), Precision.MC).divide(dt, Precision.MC);
    }
}
