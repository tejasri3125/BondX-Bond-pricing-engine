package com.bondx.engine.curve;

import com.bondx.engine.error.PricingException;
import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondCashFlows;
import com.bondx.engine.pricing.CashFlow;

import java.math.BigDecimal;

/**
 * Prices a bond off a discount curve plus a constant z-spread:
 * {@code P_dirty = sum CF_k * DF(tau_k) * exp(-z * tau_k)}, with {@code tau_k} the ACT/365F time from settlement
 * to the (adjusted) payment date. The z-spread is the constant continuously-compounded spread over the curve that
 * reproduces a market price; it is solved by Newton's method with the analytic derivative
 * {@code dP/dz = -sum tau_k * PV_k}.
 */
public final class CurvePricer {

    private static final BigDecimal Z_MIN = new BigDecimal("-0.5");
    private static final BigDecimal Z_MAX = BigDecimal.valueOf(5);
    private static final BigDecimal TOL = new BigDecimal("1e-24");

    private CurvePricer() {
    }

    /** Discount factor of one flow including the spread. */
    public static BigDecimal discountFactor(YieldCurve curve, BigDecimal years, BigDecimal z) {
        BigDecimal ln = curve.lnDiscountFactor(years).subtract(z.multiply(years, Precision.MC), Precision.MC);
        return BigMath.exp(ln);
    }

    public static BigDecimal dirtyPrice(BondCashFlows cf, YieldCurve curve, BigDecimal z) {
        BigDecimal p = BigDecimal.ZERO;
        for (CashFlow flow : cf.flows()) {
            p = p.add(flow.amountPer100().multiply(discountFactor(curve, flow.years(), z), Precision.MC), Precision.MC);
        }
        return p;
    }

    public record ZSpreadSolution(BigDecimal zSpread, int iterations) {
    }

    public static ZSpreadSolution solveZSpread(BondCashFlows cf, YieldCurve curve, BigDecimal targetDirty) {
        BigDecimal z = BigDecimal.ZERO;
        for (int i = 1; i <= 60; i++) {
            BigDecimal p = BigDecimal.ZERO;
            BigDecimal dp = BigDecimal.ZERO;
            for (CashFlow flow : cf.flows()) {
                BigDecimal pv = flow.amountPer100().multiply(discountFactor(curve, flow.years(), z), Precision.MC);
                p = p.add(pv, Precision.MC);
                dp = dp.subtract(flow.years().multiply(pv, Precision.MC), Precision.MC);
            }
            BigDecimal diff = p.subtract(targetDirty, Precision.MC);
            if (diff.abs().compareTo(TOL) <= 0) {
                return new ZSpreadSolution(z, i);
            }
            if (dp.signum() == 0) {
                break;
            }
            z = z.subtract(diff.divide(dp, Precision.MC), Precision.MC);
            if (z.compareTo(Z_MIN) < 0 || z.compareTo(Z_MAX) > 0) {
                break;
            }
        }
        throw new PricingException("z-spread did not converge within [-50%, 500%] for the given price");
    }
}
