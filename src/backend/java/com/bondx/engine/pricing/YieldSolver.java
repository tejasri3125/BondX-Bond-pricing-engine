package com.bondx.engine.pricing;

import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.error.PricingException;
import com.bondx.engine.math.Precision;

import java.math.BigDecimal;

/**
 * Solves price -> yield.
 *
 * <ol>
 *   <li>SIMPLE and DISCOUNT conventions are inverted in closed form.</li>
 *   <li>Otherwise Newton-Raphson with the analytic derivative, started from the textbook approximate yield
 *       {@code (C + (R - P)/n) / ((R + P)/2)}. Price is strictly decreasing and convex in yield for positive
 *       cash flows, so Newton converges quadratically from this start in practice (typically 3-6 iterations to
 *       1e-25).</li>
 *   <li>If a Newton step leaves the supported domain or fails to converge within {@link #MAX_NEWTON}
 *       iterations, the solver falls back to bisection on {@code [MIN_YIELD, MAX_YIELD]}, which always converges
 *       because the price function is monotonic. Bisection is preceded by a bracket check, so an unattainable
 *       price fails fast with a clear message instead of looping.</li>
 * </ol>
 * Iteration counts and tolerances are fixed, so the result is a deterministic function of the inputs.
 */
public final class YieldSolver {

    public static final int MAX_NEWTON = 50;
    public static final int MAX_BISECTION = 250;
    /** Convergence on price, per 100 face. */
    static final BigDecimal PRICE_TOLERANCE = new BigDecimal("1e-24");
    /** Convergence on yield step. */
    static final BigDecimal YIELD_TOLERANCE = new BigDecimal("1e-26");

    public enum Method { CLOSED_FORM, NEWTON, BISECTION }

    public record Solution(BigDecimal yield, int iterations, Method method, YieldPricer.Evaluation evaluation) {
    }

    private YieldSolver() {
    }

    public static Solution solve(BondCashFlows cf, BigDecimal targetDirty) {
        if (targetDirty.signum() <= 0) {
            throw new PricingException("dirty price must be positive, got " + targetDirty.toPlainString());
        }
        YieldConvention conv = cf.termSheet().yieldConvention();
        if (conv == YieldConvention.SIMPLE || conv == YieldConvention.DISCOUNT) {
            return closedForm(cf, targetDirty, conv);
        }
        BigDecimal y = initialGuess(cf, targetDirty);
        int iterations = 0;
        for (; iterations < MAX_NEWTON; iterations++) {
            YieldPricer.Evaluation ev = YieldPricer.evaluate(cf, y);
            BigDecimal diff = ev.dirtyPrice().subtract(targetDirty, Precision.MC);
            if (diff.abs().compareTo(PRICE_TOLERANCE) <= 0) {
                return new Solution(y, iterations + 1, Method.NEWTON, ev);
            }
            if (ev.dPdy().signum() == 0) {
                break;
            }
            BigDecimal step = diff.divide(ev.dPdy(), Precision.MC);
            BigDecimal next = y.subtract(step, Precision.MC);
            if (next.compareTo(YieldPricer.MIN_YIELD) < 0 || next.compareTo(YieldPricer.MAX_YIELD) > 0) {
                break;
            }
            y = next;
            if (step.abs().compareTo(YIELD_TOLERANCE) <= 0) {
                return new Solution(y, iterations + 1, Method.NEWTON, YieldPricer.evaluate(cf, y));
            }
        }
        return bisection(cf, targetDirty, iterations);
    }

    private static Solution closedForm(BondCashFlows cf, BigDecimal p, YieldConvention conv) {
        BigDecimal r = cf.redemptionPer100();
        BigDecimal tau = cf.moneyMarketYears();
        BigDecimal y = conv == YieldConvention.SIMPLE
                ? r.divide(p, Precision.MC).subtract(BigDecimal.ONE).divide(tau, Precision.MC)
                : BigDecimal.ONE.subtract(p.divide(r, Precision.MC)).divide(tau, Precision.MC);
        if (y.compareTo(YieldPricer.MIN_YIELD) < 0 || y.compareTo(YieldPricer.MAX_YIELD) > 0) {
            throw new PricingException("price " + p.stripTrailingZeros().toPlainString()
                    + " implies a yield outside the supported domain [-50%, 1000%]");
        }
        return new Solution(y, 0, Method.CLOSED_FORM, YieldPricer.evaluate(cf, y));
    }

    static BigDecimal initialGuess(BondCashFlows cf, BigDecimal p) {
        BigDecimal f = cf.termSheet().frequency().perYearDecimal();
        BigDecimal r = cf.redemptionPer100();
        BigDecimal annualCoupon = cf.termSheet().couponRate().multiply(Precision.HUNDRED, Precision.MC);
        BigDecimal lastT = cf.flows().get(cf.flows().size() - 1).periods();
        BigDecimal years = lastT.divide(f, Precision.MC).max(new BigDecimal("0.01"));
        BigDecimal num = annualCoupon.add(r.subtract(p, Precision.MC).divide(years, Precision.MC), Precision.MC);
        BigDecimal den = r.add(p, Precision.MC).divide(BigDecimal.TWO, Precision.MC);
        BigDecimal guess = num.divide(den, Precision.MC);
        // Clamp into a safe interior region of the domain.
        BigDecimal lo = new BigDecimal("-0.4");
        BigDecimal hi = new BigDecimal("5");
        return guess.max(lo).min(hi);
    }

    private static Solution bisection(BondCashFlows cf, BigDecimal target, int priorIterations) {
        BigDecimal lo = YieldPricer.MIN_YIELD;
        BigDecimal hi = YieldPricer.MAX_YIELD;
        YieldPricer.Evaluation atLo = YieldPricer.evaluate(cf, lo);
        YieldPricer.Evaluation atHi = YieldPricer.evaluate(cf, hi);
        // Price is decreasing in yield: P(lo) is the maximum attainable price, P(hi) the minimum.
        if (target.compareTo(atLo.dirtyPrice()) > 0 || target.compareTo(atHi.dirtyPrice()) < 0) {
            throw new PricingException("price implies a yield outside the supported domain [-50%, 1000%] "
                    + "(attainable dirty price range " + Precision.price(atHi.dirtyPrice()).toPlainString()
                    + " .. " + Precision.price(atLo.dirtyPrice()).toPlainString() + ")");
        }
        BigDecimal two = BigDecimal.TWO;
        int i = 0;
        for (; i < MAX_BISECTION; i++) {
            BigDecimal mid = lo.add(hi, Precision.MC).divide(two, Precision.MC);
            BigDecimal pm = YieldPricer.evaluate(cf, mid).dirtyPrice();
            int cmp = pm.compareTo(target);
            if (cmp == 0) {
                lo = mid;
                hi = mid;
                break;
            }
            if (cmp > 0) {
                lo = mid; // price too high -> yield must rise
            } else {
                hi = mid;
            }
            if (hi.subtract(lo, Precision.MC).compareTo(YIELD_TOLERANCE) <= 0) {
                break;
            }
        }
        BigDecimal y = lo.add(hi, Precision.MC).divide(two, Precision.MC);
        return new Solution(y, priorIterations + i + 1, Method.BISECTION, YieldPricer.evaluate(cf, y));
    }
}
