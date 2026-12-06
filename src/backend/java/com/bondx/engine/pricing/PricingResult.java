package com.bondx.engine.pricing;

import java.math.BigDecimal;
import java.util.List;

/**
 * Full-precision result of pricing one bond. Rounding to display scales happens only in the API layer.
 *
 * @param cashFlows      yield-independent analysis (flows, accrued, schedule)
 * @param mode           how the price was determined
 * @param yield          yield to maturity under the bond's yield convention
 * @param dirtyPrice     full price per 100 face
 * @param cleanPrice     quoted price per 100 face = dirty - accrued
 * @param accrued        accrued interest per 100 face
 * @param evaluation     price function and analytic derivatives at {@code yield}
 * @param solver         solver diagnostics when the yield was solved (PRICE and CURVE modes)
 * @param zSpread        z-spread over the curve (CURVE mode only)
 * @param flowValues     per-flow discount factor and present value under the pricing method used
 */
public record PricingResult(BondCashFlows cashFlows, PricingMode mode, BigDecimal yield, BigDecimal dirtyPrice,
                            BigDecimal cleanPrice, BigDecimal accrued, YieldPricer.Evaluation evaluation,
                            YieldSolver.Solution solver, BigDecimal zSpread, List<FlowValue> flowValues) {

    public enum PricingMode { YIELD, PRICE, CURVE }

    public record FlowValue(CashFlow flow, BigDecimal discountFactor, BigDecimal presentValue) {
    }
}
