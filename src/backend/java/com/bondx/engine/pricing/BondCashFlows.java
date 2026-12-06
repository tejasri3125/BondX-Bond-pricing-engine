package com.bondx.engine.pricing;

import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.schedule.CouponSchedule;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Yield-independent analysis of a bond at a settlement date: remaining cash flows and accrued interest.
 * Computed once and reused by every yield/price/risk evaluation (the solver evaluates the price many times).
 *
 * @param termSheet          the bond
 * @param schedule           its full coupon schedule
 * @param settlement         settlement (valuation) date
 * @param currentPeriodIndex index of the coupon period containing the settlement date
 * @param exCoupon           true if the bond settles in its ex-coupon window (next coupon goes to the seller)
 * @param accruedPer100      accrued interest per 100 face (negative when ex-coupon)
 * @param accruedDays        day count numerator of the accrued interest under the bond's convention
 * @param flows              remaining cash flows, in payment order
 * @param moneyMarketYears   day-count year fraction settlement -> maturity (used by SIMPLE/DISCOUNT conventions)
 */
public record BondCashFlows(TermSheet termSheet, CouponSchedule schedule, LocalDate settlement,
                            int currentPeriodIndex, boolean exCoupon, BigDecimal accruedPer100, long accruedDays,
                            List<CashFlow> flows, BigDecimal moneyMarketYears) {

    public BondCashFlows {
        flows = List.copyOf(flows);
    }

    /** Redemption amount per 100 face. */
    public BigDecimal redemptionPer100() {
        return termSheet.redemptionPct();
    }

    /** True if every remaining cash flow is paid on a single date (settlement inside the final period). */
    public boolean singleRemainingDate() {
        LocalDate first = flows.get(0).accrualEnd();
        for (CashFlow cf : flows) {
            if (!cf.accrualEnd().equals(first)) {
                return false;
            }
        }
        return true;
    }
}
