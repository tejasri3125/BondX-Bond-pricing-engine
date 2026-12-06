package com.bondx.engine.risk;

import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondCashFlows;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.pricing.YieldPricer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Interest-rate sensitivity of a priced bond.
 *
 * <ul>
 *   <li>Macaulay duration: PV-weighted average time to cash flows, in years.</li>
 *   <li>Modified duration {@code D = -(1/P) dP/dy}, analytic.</li>
 *   <li>Convexity {@code C = (1/P) d2P/dy2}, analytic.</li>
 *   <li>Effective duration / convexity: central finite differences with a 1bp bump. Reported alongside the analytic
 *       values as an independent cross-check (an invariant test asserts they agree).</li>
 *   <li>DV01 = {@code D * P * 0.0001}: price change for a 1bp yield move, per 100 face and for the position.</li>
 *   <li>Yield elasticity of price {@code (dP/P)/(dy/y) = -D * y}: % price change for a 1% relative change in yield.</li>
 * </ul>
 */
public final class RiskCalculator {

    public static final BigDecimal BUMP = Precision.BASIS_POINT;

    public record RiskMetrics(BigDecimal macaulayDuration, BigDecimal modifiedDuration, BigDecimal convexity,
                              BigDecimal effectiveDuration, BigDecimal effectiveConvexity, BigDecimal dv01Per100,
                              BigDecimal dv01Position, BigDecimal yieldElasticity) {
    }

    public record Scenario(int shiftBp, BigDecimal yield, BigDecimal fullRepriceDirty, BigDecimal durationApprox,
                           BigDecimal durationConvexityApprox, BigDecimal pctChange) {
    }

    private RiskCalculator() {
    }

    public static RiskMetrics metrics(PricingResult r) {
        BondCashFlows cf = r.cashFlows();
        YieldPricer.Evaluation ev = r.evaluation();
        BigDecimal p = r.dirtyPrice();
        BigDecimal y = r.yield();
        BigDecimal modDur = ev.dPdy().negate().divide(p, Precision.MC);
        BigDecimal conv = ev.d2Pdy2().divide(p, Precision.MC);

        BigDecimal effDur = null;
        BigDecimal effConv = null;
        BigDecimal up = y.add(BUMP);
        BigDecimal down = y.subtract(BUMP);
        if (up.compareTo(YieldPricer.MAX_YIELD) <= 0 && down.compareTo(YieldPricer.MIN_YIELD) >= 0) {
            // Bump around the yield-implied price so the cross-check is exact for curve-priced bonds as well.
            BigDecimal p0 = YieldPricer.evaluate(cf, y).dirtyPrice();
            BigDecimal pUp = YieldPricer.evaluate(cf, up).dirtyPrice();
            BigDecimal pDown = YieldPricer.evaluate(cf, down).dirtyPrice();
            effDur = pDown.subtract(pUp, Precision.MC)
                    .divide(BigDecimal.TWO.multiply(p0, Precision.MC).multiply(BUMP, Precision.MC), Precision.MC);
            effConv = pDown.add(pUp, Precision.MC).subtract(p0.multiply(BigDecimal.TWO), Precision.MC)
                    .divide(p0.multiply(BUMP, Precision.MC).multiply(BUMP, Precision.MC), Precision.MC);
        }
        BigDecimal dv01 = modDur.multiply(p, Precision.MC).multiply(BUMP, Precision.MC);
        BigDecimal dv01Pos = dv01.multiply(cf.termSheet().faceValue(), Precision.MC)
                .divide(Precision.HUNDRED, Precision.MC);
        BigDecimal elasticity = modDur.negate().multiply(y, Precision.MC);
        return new RiskMetrics(ev.macaulayYears(), modDur, conv, effDur, effConv, dv01, dv01Pos, elasticity);
    }

    /**
     * Parallel yield shifts: full revaluation versus the first-order (duration) and second-order
     * (duration + convexity) Taylor approximations {@code P(1 - D*dy + C/2*dy^2)}. Shows where the linear
     * approximation breaks down.
     */
    public static List<Scenario> scenarios(PricingResult r, List<Integer> shiftsBp) {
        BondCashFlows cf = r.cashFlows();
        BigDecimal y = r.yield();
        BigDecimal p0 = YieldPricer.evaluate(cf, y).dirtyPrice();
        BigDecimal d = r.evaluation().dPdy().negate().divide(r.dirtyPrice(), Precision.MC);
        BigDecimal c = r.evaluation().d2Pdy2().divide(r.dirtyPrice(), Precision.MC);
        List<Scenario> out = new ArrayList<>();
        for (int bp : shiftsBp) {
            BigDecimal dy = BigDecimal.valueOf(bp).multiply(BUMP);
            BigDecimal ys = y.add(dy);
            if (ys.compareTo(YieldPricer.MIN_YIELD) < 0 || ys.compareTo(YieldPricer.MAX_YIELD) > 0) {
                continue;
            }
            BigDecimal full = YieldPricer.evaluate(cf, ys).dirtyPrice();
            BigDecimal lin = p0.multiply(BigDecimal.ONE.subtract(d.multiply(dy, Precision.MC)), Precision.MC);
            BigDecimal quad = p0.multiply(BigDecimal.ONE.subtract(d.multiply(dy, Precision.MC))
                    .add(c.multiply(dy, Precision.MC).multiply(dy, Precision.MC)
                            .divide(BigDecimal.TWO, Precision.MC)), Precision.MC);
            BigDecimal pct = full.subtract(p0).divide(p0, Precision.MC).multiply(Precision.HUNDRED);
            out.add(new Scenario(bp, ys, full, lin, quad, pct));
        }
        return out;
    }
}
