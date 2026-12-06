package com.bondx.engine.pricing;

import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.TermSheetValidator;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.curve.CurvePricer;
import com.bondx.engine.curve.YieldCurve;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;
import com.bondx.engine.schedule.CouponSchedule;
import com.bondx.engine.schedule.ScheduleGenerator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Entry point of the pricing engine. Stateless and side-effect free: every method is a pure function of its
 * arguments, which is what makes batch pricing deterministic under any degree of concurrency.
 *
 * <p>Pipeline: validate term sheet -> generate schedule -> analyse cash flows at settlement -> price/solve.
 */
public final class BondPricer {

    /** Upper bound on an input clean price per 100 face (rejects garbage such as 1e30). */
    public static final BigDecimal MAX_CLEAN_PRICE = BigDecimal.valueOf(10_000);

    private BondPricer() {
    }

    public static BondCashFlows analyze(TermSheet ts, LocalDate settlement) {
        TermSheetValidator.validate(ts);
        CouponSchedule schedule = ScheduleGenerator.generate(ts);
        return CashFlowEngine.analyze(ts, schedule, settlement);
    }

    /** Yield -> clean/dirty price. */
    public static PricingResult priceFromYield(TermSheet ts, LocalDate settlement, BigDecimal yield) {
        YieldPricer.checkYieldDomain(yield, "yield");
        BondCashFlows cf = analyze(ts, settlement);
        YieldPricer.Evaluation ev = YieldPricer.evaluate(cf, yield);
        return assemble(cf, PricingResult.PricingMode.YIELD, yield, ev, null, null, yieldFlowValues(cf, yield));
    }

    /** Clean price -> yield. */
    public static PricingResult priceFromClean(TermSheet ts, LocalDate settlement, BigDecimal cleanPrice) {
        if (cleanPrice == null) {
            throw new InvalidInputException("cleanPrice", "is required");
        }
        if (cleanPrice.signum() <= 0 || cleanPrice.compareTo(MAX_CLEAN_PRICE) > 0) {
            throw new InvalidInputException("cleanPrice", "must be in (0, " + MAX_CLEAN_PRICE + "] per 100 face");
        }
        BondCashFlows cf = analyze(ts, settlement);
        BigDecimal dirty = cleanPrice.add(cf.accruedPer100(), Precision.MC);
        YieldSolver.Solution sol = YieldSolver.solve(cf, dirty);
        return assemble(cf, PricingResult.PricingMode.PRICE, sol.yield(), sol.evaluation(), sol, null,
                yieldFlowValues(cf, sol.yield()));
    }

    /** Discount curve + z-spread -> price; the equivalent yield is then solved for risk reporting. */
    public static PricingResult priceFromCurve(TermSheet ts, LocalDate settlement, YieldCurve curve,
                                               BigDecimal zSpread) {
        BigDecimal z = zSpread == null ? BigDecimal.ZERO : zSpread;
        if (z.compareTo(new BigDecimal("-0.5")) < 0 || z.compareTo(BigDecimal.valueOf(5)) > 0) {
            throw new InvalidInputException("zSpread", "must be between -0.5 and 5 (decimal)");
        }
        BondCashFlows cf = analyze(ts, settlement);
        BigDecimal dirty = CurvePricer.dirtyPrice(cf, curve, z);
        YieldSolver.Solution sol = YieldSolver.solve(cf, dirty);
        List<PricingResult.FlowValue> fv = new ArrayList<>();
        for (CashFlow flow : cf.flows()) {
            BigDecimal df = CurvePricer.discountFactor(curve, flow.years(), z);
            fv.add(new PricingResult.FlowValue(flow, df, flow.amountPer100().multiply(df, Precision.MC)));
        }
        // Report the curve price itself (not the re-evaluated yield price) to avoid any solver residue.
        YieldPricer.Evaluation ev = sol.evaluation();
        YieldPricer.Evaluation exact = new YieldPricer.Evaluation(ev.yield(), dirty, ev.dPdy(), ev.d2Pdy2(),
                ev.macaulayYears());
        return assemble(cf, PricingResult.PricingMode.CURVE, sol.yield(), exact, sol, z, fv);
    }

    private static PricingResult assemble(BondCashFlows cf, PricingResult.PricingMode mode, BigDecimal yield,
                                          YieldPricer.Evaluation ev, YieldSolver.Solution sol, BigDecimal z,
                                          List<PricingResult.FlowValue> flowValues) {
        BigDecimal dirty = ev.dirtyPrice();
        BigDecimal accrued = cf.accruedPer100();
        BigDecimal clean = dirty.subtract(accrued, Precision.MC);
        return new PricingResult(cf, mode, yield, dirty, clean, accrued, ev, sol, z, flowValues);
    }

    /** Per-flow discount factors implied by the yield (for the cash-flow table). */
    static List<PricingResult.FlowValue> yieldFlowValues(BondCashFlows cf, BigDecimal y) {
        List<PricingResult.FlowValue> out = new ArrayList<>(cf.flows().size());
        YieldConvention conv = cf.termSheet().yieldConvention();
        BigDecimal f = cf.termSheet().frequency().perYearDecimal();
        boolean simpleFinal = conv == YieldConvention.STREET && cf.singleRemainingDate();
        for (CashFlow flow : cf.flows()) {
            BigDecimal df;
            if (conv == YieldConvention.SIMPLE) {
                df = BigDecimal.ONE.divide(BigDecimal.ONE.add(y.multiply(cf.moneyMarketYears(), Precision.MC)),
                        Precision.MC);
            } else if (conv == YieldConvention.DISCOUNT) {
                df = BigDecimal.ONE.subtract(y.multiply(cf.moneyMarketYears(), Precision.MC), Precision.MC);
            } else if (simpleFinal) {
                BigDecimal tau = flow.periods().divide(f, Precision.MC);
                df = BigDecimal.ONE.divide(BigDecimal.ONE.add(y.multiply(tau, Precision.MC)), Precision.MC);
            } else if (conv == YieldConvention.TREASURY) {
                BigDecimal t1 = cf.flows().get(0).periods();
                BigDecimal base = BigDecimal.ONE.add(y.divide(f, Precision.MC), Precision.MC);
                BigDecimal first = BigDecimal.ONE.add(y.multiply(t1, Precision.MC).divide(f, Precision.MC),
                        Precision.MC);
                df = BigMath.pow(base, flow.periods().subtract(t1, Precision.MC).negate())
                        .divide(first, Precision.MC);
            } else {
                BigDecimal base = BigDecimal.ONE.add(y.divide(f, Precision.MC), Precision.MC);
                df = BigMath.pow(base, flow.periods().negate());
            }
            out.add(new PricingResult.FlowValue(flow, df, flow.amountPer100().multiply(df, Precision.MC)));
        }
        return out;
    }
}
