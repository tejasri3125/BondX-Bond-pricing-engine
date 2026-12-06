package com.bondx.engine.schedule;

import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.math.Precision;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One accrual period of a coupon schedule.
 *
 * @param index       0-based position in the schedule
 * @param start       unadjusted accrual start
 * @param end         unadjusted accrual end (the scheduled coupon date)
 * @param paymentDate business-day adjusted payment date
 * @param regular     true if the period is exactly one regular coupon period long
 * @param notional    ascending notional (quasi-coupon) boundaries covering the period; for a regular period this is
 *                    just {@code [start, end]}. For stubs it holds the virtual regular dates around it, which
 *                    ACT/ACT ICMA needs to measure the stub (ICMA Rule 251).
 */
public record CouponPeriod(int index, LocalDate start, LocalDate end, LocalDate paymentDate, boolean regular,
                           List<LocalDate> notional) {

    public CouponPeriod {
        notional = List.copyOf(notional);
    }

    /**
     * Length of {@code [from, to]} (a sub-interval of this period) in units of regular coupon periods.
     *
     * <ul>
     *   <li>ACT/ACT ICMA: sum over notional periods of overlapping actual days / actual days in that notional
     *       period. Exactly 1 for a full regular period.</li>
     *   <li>Other conventions, regular period: proportion of the period's day-count fraction, so a full regular
     *       period is exactly 1 (bond market convention: equal periods regardless of calendar length).</li>
     *   <li>Other conventions, stub: day-count year fraction times frequency.</li>
     * </ul>
     */
    public BigDecimal units(LocalDate from, LocalDate to, DayCountConvention dc, Frequency freq) {
        if (!to.isAfter(from)) {
            return BigDecimal.ZERO;
        }
        if (dc.isIcma()) {
            BigDecimal sum = BigDecimal.ZERO;
            for (int i = 0; i + 1 < notional.size(); i++) {
                LocalDate a = notional.get(i);
                LocalDate b = notional.get(i + 1);
                LocalDate s = from.isAfter(a) ? from : a;
                LocalDate e = to.isBefore(b) ? to : b;
                if (e.isAfter(s)) {
                    BigDecimal overlap = BigDecimal.valueOf(DayCountConvention.actualDays(s, e));
                    BigDecimal len = BigDecimal.valueOf(DayCountConvention.actualDays(a, b));
                    sum = sum.add(overlap.divide(len, Precision.MC), Precision.MC);
                }
            }
            return sum;
        }
        BigDecimal part = dc.yearFraction(start, to).subtract(dc.yearFraction(start, from), Precision.MC);
        if (regular) {
            BigDecimal whole = dc.yearFraction(start, end);
            if (whole.signum() == 0) {
                return BigDecimal.ZERO;
            }
            return part.divide(whole, Precision.MC);
        }
        return part.multiply(freq.perYearDecimal(), Precision.MC);
    }

    /** Length of the whole period in regular-period units (exactly 1 when regular). */
    public BigDecimal length(DayCountConvention dc, Frequency freq) {
        return regular ? BigDecimal.ONE : units(start, end, dc, freq);
    }

    /** True if {@code date} lies in {@code [start, end)}. */
    public boolean contains(LocalDate date) {
        return !date.isBefore(start) && date.isBefore(end);
    }
}
