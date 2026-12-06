package com.bondx.engine.pricing;

import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.error.PricingException;
import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;

import java.math.BigDecimal;
import java.util.List;

/**
 * Dirty price of a bond (per 100 face) as a function of its yield, together with the analytic first and second
 * derivatives. The derivatives drive the Newton solver and give modified duration and convexity exactly
 * (no finite-difference noise).
 *
 * <h2>Compounded pricing</h2>
 * With {@code v = 1/(1 + y/f)}:
 * <pre>
 *   P      = sum CF_k * v^t_k
 *   dP/dy  = -sum (t_k/f) * CF_k * v^(t_k + 1)
 *   d2P/dy2 = sum t_k (t_k + 1) / f^2 * CF_k * v^(t_k + 2)
 * </pre>
 * <h2>Performance</h2>
 * Only {@code v^t_1} needs a transcendental evaluation (none at all under TREASURY with regular periods). Each later flow multiplies by {@code v^(t_k - t_(k-1))},
 * which is exactly {@code v} for a regular period, so a 30-year semi-annual bond costs 1 exp/ln pair plus ~60
 * multiplications per evaluation instead of 60 exp/ln pairs.
 */
public final class YieldPricer {

    /** Supported yield domain: -50% to 1000%. Keeps every exponent finite and every discount base positive. */
    public static final BigDecimal MIN_YIELD = new BigDecimal("-0.5");
    public static final BigDecimal MAX_YIELD = BigDecimal.TEN;

    /** Value of the price function and its derivatives at one yield. */
    public record Evaluation(BigDecimal yield, BigDecimal dirtyPrice, BigDecimal dPdy, BigDecimal d2Pdy2,
                             BigDecimal macaulayYears) {
        /** Modified duration {@code -(1/P) dP/dy}. */
        public BigDecimal modifiedDuration() {
            return dPdy.negate().divide(dirtyPrice, Precision.MC);
        }

        /** Convexity {@code (1/P) d2P/dy2}. */
        public BigDecimal convexity() {
            return d2Pdy2.divide(dirtyPrice, Precision.MC);
        }
    }

    private YieldPricer() {
    }

    public static void checkYieldDomain(BigDecimal y, String field) {
        if (y == null) {
            throw new InvalidInputException(field, "is required");
        }
        if (y.compareTo(MIN_YIELD) < 0 || y.compareTo(MAX_YIELD) > 0) {
            throw new InvalidInputException(field, "must be between -0.5 and 10 (decimal: -50% to 1000%)");
        }
    }

    public static Evaluation evaluate(BondCashFlows cf, BigDecimal y) {
        YieldConvention conv = cf.termSheet().yieldConvention();
        return switch (conv) {
            case SIMPLE -> simpleMoneyMarket(cf, y);
            case DISCOUNT -> bankDiscount(cf, y);
            case STREET -> cf.singleRemainingDate() ? streetFinalPeriod(cf, y) : compounded(cf, y);
            case COMPOUNDED -> compounded(cf, y);
            case TREASURY -> cf.singleRemainingDate() ? streetFinalPeriod(cf, y) : simpleFirstPeriod(cf, y);
        };
    }

    /** Sums over the flows with exponents e_k = t_k - offset. */
    private record Sums(BigDecimal s0, BigDecimal s1, BigDecimal s2, BigDecimal timeWeighted) {
    }

    /**
     * s0 = sum CF v^e, s1 = d(s0)/dy = -sum (e/f) CF v^(e+1), s2 = d2(s0)/dy2 = sum e(e+1)/f^2 CF v^(e+2),
     * timeWeighted = sum (t/f) CF v^e (for Macaulay duration, using the true time t).
     */
    private static Sums sums(BondCashFlows cf, BigDecimal y, BigDecimal offset) {
        BigDecimal f = cf.termSheet().frequency().perYearDecimal();
        BigDecimal base = BigDecimal.ONE.add(y.divide(f, Precision.MC), Precision.MC);
        if (base.signum() <= 0) {
            throw new PricingException("discount base 1 + y/f must be positive");
        }
        BigDecimal v = BigDecimal.ONE.divide(base, Precision.MC);
        // Accumulate in period units and apply the constant factors (1/f, v, v^2/f^2) once after the loop:
        // mathematically identical to the per-flow form, with no division inside the loop.
        BigDecimal s0 = BigDecimal.ZERO;
        BigDecimal sumE = BigDecimal.ZERO;       // sum e CF v^e
        BigDecimal sumEE1 = BigDecimal.ZERO;     // sum e(e+1) CF v^e
        BigDecimal sumT = BigDecimal.ZERO;       // sum t CF v^e
        BigDecimal lastE = null;
        BigDecimal ve = null;
        for (CashFlow flow : cf.flows()) {
            BigDecimal e = flow.periods().subtract(offset, Precision.MC);
            if (lastE == null) {
                ve = BigMath.pow(v, e);
            } else if (e.compareTo(lastE) != 0) {
                BigDecimal delta = e.subtract(lastE, Precision.MC);
                ve = ve.multiply(delta.compareTo(BigDecimal.ONE) == 0 ? v : BigMath.pow(v, delta), Precision.MC);
            }
            lastE = e;
            BigDecimal pv = flow.amountPer100().multiply(ve, Precision.MC);
            BigDecimal ePv = e.multiply(pv, Precision.MC);
            s0 = s0.add(pv, Precision.MC);
            sumE = sumE.add(ePv, Precision.MC);
            sumEE1 = sumEE1.add(ePv.multiply(e.add(BigDecimal.ONE), Precision.MC), Precision.MC);
            sumT = sumT.add(flow.periods().multiply(pv, Precision.MC), Precision.MC);
        }
        BigDecimal s1 = sumE.multiply(v, Precision.MC).divide(f, Precision.MC).negate();
        BigDecimal s2 = sumEE1.multiply(v.multiply(v, Precision.MC), Precision.MC)
                .divide(f.multiply(f, Precision.MC), Precision.MC);
        BigDecimal tw = sumT.divide(f, Precision.MC);
        return new Sums(s0, s1, s2, tw);
    }

    private static Evaluation compounded(BondCashFlows cf, BigDecimal y) {
        Sums s = sums(cf, y, BigDecimal.ZERO);
        return new Evaluation(y, s.s0(), s.s1(), s.s2(), s.timeWeighted().divide(s.s0(), Precision.MC));
    }

    /**
     * Moosmüller / US Treasury: P = S(y) / D(y) with S = sum CF v^(t_k - t_1) and D = 1 + a*y where a = t_1/f.
     * P' = S'/D - a*S/D^2 ;  P'' = S''/D - 2a*S'/D^2 + 2a^2*S/D^3.
     */
    private static Evaluation simpleFirstPeriod(BondCashFlows cf, BigDecimal y) {
        BigDecimal f = cf.termSheet().frequency().perYearDecimal();
        BigDecimal t1 = cf.flows().get(0).periods();
        BigDecimal a = t1.divide(f, Precision.MC);
        BigDecimal d = BigDecimal.ONE.add(a.multiply(y, Precision.MC), Precision.MC);
        if (d.signum() <= 0) {
            throw new PricingException("first-period denominator 1 + t*y/f must be positive");
        }
        Sums s = sums(cf, y, t1);
        BigDecimal d2 = d.multiply(d, Precision.MC);
        BigDecimal d3 = d2.multiply(d, Precision.MC);
        BigDecimal price = s.s0().divide(d, Precision.MC);
        BigDecimal p1 = s.s1().divide(d, Precision.MC)
                .subtract(a.multiply(s.s0(), Precision.MC).divide(d2, Precision.MC), Precision.MC);
        BigDecimal p2 = s.s2().divide(d, Precision.MC)
                .subtract(BigDecimal.TWO.multiply(a, Precision.MC).multiply(s.s1(), Precision.MC)
                        .divide(d2, Precision.MC), Precision.MC)
                .add(BigDecimal.TWO.multiply(a, Precision.MC).multiply(a, Precision.MC)
                        .multiply(s.s0(), Precision.MC).divide(d3, Precision.MC), Precision.MC);
        BigDecimal macaulay = s.timeWeighted().divide(s.s0(), Precision.MC);
        return new Evaluation(y, price, p1, p2, macaulay);
    }

    /** Street convention, one payment date left: simple interest over the remaining fraction of a period. */
    private static Evaluation streetFinalPeriod(BondCashFlows cf, BigDecimal y) {
        BigDecimal f = cf.termSheet().frequency().perYearDecimal();
        BigDecimal total = BigDecimal.ZERO;
        for (CashFlow flow : cf.flows()) {
            total = total.add(flow.amountPer100(), Precision.MC);
        }
        BigDecimal tau = cf.flows().get(0).periods().divide(f, Precision.MC); // years
        return simple(y, total, tau);
    }

    private static Evaluation simpleMoneyMarket(BondCashFlows cf, BigDecimal y) {
        return simple(y, cf.redemptionPer100(), cf.moneyMarketYears());
    }

    private static Evaluation simple(BigDecimal y, BigDecimal amount, BigDecimal tau) {
        BigDecimal denom = BigDecimal.ONE.add(y.multiply(tau, Precision.MC), Precision.MC);
        if (denom.signum() <= 0) {
            throw new PricingException("simple-interest denominator 1 + y*t must be positive");
        }
        BigDecimal price = amount.divide(denom, Precision.MC);
        BigDecimal d1 = price.multiply(tau, Precision.MC).divide(denom, Precision.MC).negate();
        BigDecimal d2 = price.multiply(tau, Precision.MC).multiply(tau, Precision.MC)
                .multiply(BigDecimal.TWO, Precision.MC)
                .divide(denom.multiply(denom, Precision.MC), Precision.MC);
        return new Evaluation(y, price, d1, d2, tau);
    }

    private static Evaluation bankDiscount(BondCashFlows cf, BigDecimal d) {
        BigDecimal tau = cf.moneyMarketYears();
        BigDecimal r = cf.redemptionPer100();
        BigDecimal price = r.multiply(BigDecimal.ONE.subtract(d.multiply(tau, Precision.MC), Precision.MC),
                Precision.MC);
        if (price.signum() <= 0) {
            throw new PricingException("discount rate too high: price would be non-positive");
        }
        return new Evaluation(d, price, r.multiply(tau, Precision.MC).negate(), BigDecimal.ZERO, tau);
    }
}
