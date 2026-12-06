package com.bondx.engine.pricing;

import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.Precision;
import com.bondx.engine.schedule.CouponPeriod;
import com.bondx.engine.schedule.CouponSchedule;
import com.bondx.engine.schedule.Frequency;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the remaining cash flows and accrued interest of a bond at a settlement date.
 *
 * <h2>Formulas (per 100 face, coupon rate r, frequency f, period length L in regular-period units)</h2>
 * <ul>
 *   <li>Coupon of a regular period: {@code 100 * r / f} (fixed, whatever the calendar length).</li>
 *   <li>Coupon of a stub: ICMA {@code 100 * r / f * L}; other conventions {@code 100 * r * DCF(start, end)}.</li>
 *   <li>Accrued interest: ICMA {@code 100 * r / f * units(start, settle)};
 *       other conventions {@code 100 * r * DCF(start, settle)}.</li>
 *   <li>Ex-coupon (settlement on/after {@code couponDate - exCouponDays}): the next coupon is excluded from the
 *       flows and accrued is negative: {@code -(100 * r / f) * units(settle, end)} (ICMA) or
 *       {@code -100 * r * DCF(settle, end)}. The buyer is compensated for the coupon they will not receive.</li>
 *   <li>Discount exponent of flow k: {@code t_k = units(settle, end_p) + sum of L_j} for the following periods,
 *       so {@code t} is fractional only in the first (current) period; every later regular period adds exactly 1.</li>
 * </ul>
 */
public final class CashFlowEngine {

    private CashFlowEngine() {
    }

    public static BondCashFlows analyze(TermSheet ts, CouponSchedule schedule, LocalDate settlement) {
        if (settlement == null) {
            throw new InvalidInputException("settlementDate", "is required");
        }
        if (settlement.isBefore(ts.datedDate())) {
            throw new InvalidInputException("settlementDate", "must not be before datedDate " + ts.datedDate());
        }
        if (!settlement.isBefore(ts.maturityDate())) {
            throw new InvalidInputException("settlementDate", "must be before maturityDate " + ts.maturityDate());
        }
        int p = schedule.indexOfPeriodContaining(settlement);
        if (p < 0) {
            throw new IllegalStateException("settlement " + settlement + " not inside schedule");
        }
        DayCountConvention dc = ts.dayCount();
        Frequency f = ts.frequency();
        BigDecimal rate = ts.couponRate();
        BigDecimal couponPerRegular = Precision.HUNDRED.multiply(rate, Precision.MC)
                .divide(f.perYearDecimal(), Precision.MC);
        boolean zero = ts.isZero();
        CouponPeriod current = schedule.periods().get(p);

        boolean exCoupon = !zero && ts.exCouponDays() > 0
                && !settlement.isBefore(current.end().minusDays(ts.exCouponDays()));

        BigDecimal accrued;
        long accruedDays;
        if (zero || rate.signum() == 0) {
            accrued = BigDecimal.ZERO;
            accruedDays = 0;
        } else if (exCoupon) {
            accrued = (dc.isIcma()
                    ? couponPerRegular.multiply(current.units(settlement, current.end(), dc, f), Precision.MC)
                    : Precision.HUNDRED.multiply(rate, Precision.MC)
                        .multiply(dc.yearFraction(settlement, current.end()), Precision.MC)).negate();
            accruedDays = -dc.dayCount(settlement, current.end());
        } else {
            accrued = dc.isIcma()
                    ? couponPerRegular.multiply(current.units(current.start(), settlement, dc, f), Precision.MC)
                    : Precision.HUNDRED.multiply(rate, Precision.MC)
                        .multiply(dc.yearFraction(current.start(), settlement), Precision.MC);
            accruedDays = dc.dayCount(current.start(), settlement);
        }

        List<CashFlow> flows = new ArrayList<>();
        List<CouponPeriod> periods = schedule.periods();
        BigDecimal t = current.units(settlement, current.end(), dc, f);
        for (int j = p; j < periods.size(); j++) {
            CouponPeriod period = periods.get(j);
            if (j > p) {
                t = t.add(period.length(dc, f), Precision.MC);
            }
            BigDecimal years = DayCountConvention.ACT_365F.yearFraction(settlement, period.paymentDate());
            boolean skipCoupon = zero || rate.signum() == 0 || (j == p && exCoupon);
            if (!skipCoupon) {
                BigDecimal amount = couponAmount(period, ts, couponPerRegular);
                flows.add(new CashFlow(CashFlow.Type.COUPON, period.start(), period.end(), period.paymentDate(),
                        amount, t, years));
            }
            if (j == periods.size() - 1) {
                flows.add(new CashFlow(CashFlow.Type.PRINCIPAL, period.start(), period.end(), period.paymentDate(),
                        ts.redemptionPct(), t, years));
            }
        }
        BigDecimal mmYears = ts.yieldConvention().isMoneyMarket()
                ? dc.yearFraction(settlement, ts.maturityDate())
                : null;
        return new BondCashFlows(ts, schedule, settlement, p, exCoupon, accrued, accruedDays, flows, mmYears);
    }

    static BigDecimal couponAmount(CouponPeriod period, TermSheet ts, BigDecimal couponPerRegular) {
        if (period.regular()) {
            return couponPerRegular;
        }
        DayCountConvention dc = ts.dayCount();
        if (dc.isIcma()) {
            return couponPerRegular.multiply(period.length(dc, ts.frequency()), Precision.MC);
        }
        return Precision.HUNDRED.multiply(ts.couponRate(), Precision.MC)
                .multiply(dc.yearFraction(period.start(), period.end()), Precision.MC);
    }
}
