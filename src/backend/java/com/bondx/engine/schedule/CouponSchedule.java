package com.bondx.engine.schedule;

import java.time.LocalDate;
import java.util.List;

/** Ordered, contiguous list of coupon periods from the dated date to maturity. Immutable. */
public record CouponSchedule(List<CouponPeriod> periods) {

    public CouponSchedule {
        periods = List.copyOf(periods);
        if (periods.isEmpty()) {
            throw new IllegalArgumentException("schedule must contain at least one period");
        }
    }

    /** Index of the period with {@code start <= date < end}, or -1 if the date is outside the schedule. */
    public int indexOfPeriodContaining(LocalDate date) {
        // Binary search: schedules can hold up to 1200 periods and this runs once per pricing call.
        int lo = 0;
        int hi = periods.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            CouponPeriod p = periods.get(mid);
            if (date.isBefore(p.start())) {
                hi = mid - 1;
            } else if (!date.isBefore(p.end())) {
                lo = mid + 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    public CouponPeriod first() {
        return periods.get(0);
    }

    public CouponPeriod last() {
        return periods.get(periods.size() - 1);
    }

    public int size() {
        return periods.size();
    }
}
