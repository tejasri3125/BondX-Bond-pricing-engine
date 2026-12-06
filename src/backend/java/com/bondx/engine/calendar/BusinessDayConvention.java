package com.bondx.engine.calendar;

import java.time.LocalDate;

/**
 * How a scheduled payment date that falls on a non-business day is moved.
 *
 * <p>Only payment dates are adjusted. Accrual periods use the unadjusted dates (standard "unadjusted accrual"
 * bond market practice, as for US Treasuries and most fixed-rate bonds), so the coupon amount does not change
 * when a payment date slips onto a Monday.
 */
public enum BusinessDayConvention {
    UNADJUSTED,
    FOLLOWING,
    MODIFIED_FOLLOWING,
    PRECEDING,
    MODIFIED_PRECEDING;

    public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
        return switch (this) {
            case UNADJUSTED -> date;
            case FOLLOWING -> calendar.nextBusinessDay(date);
            case PRECEDING -> calendar.previousBusinessDay(date);
            case MODIFIED_FOLLOWING -> {
                LocalDate next = calendar.nextBusinessDay(date);
                yield next.getMonth() == date.getMonth() ? next : calendar.previousBusinessDay(date);
            }
            case MODIFIED_PRECEDING -> {
                LocalDate prev = calendar.previousBusinessDay(date);
                yield prev.getMonth() == date.getMonth() ? prev : calendar.nextBusinessDay(date);
            }
        };
    }
}
