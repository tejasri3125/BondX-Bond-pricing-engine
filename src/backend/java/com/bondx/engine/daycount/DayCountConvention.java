package com.bondx.engine.daycount;

import com.bondx.engine.math.Precision;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.ChronoUnit;

/**
 * Day-count fraction conventions (how much of a year lies between two dates).
 *
 * <p>All results are exact rationals evaluated in {@link Precision#MC}; nothing passes through {@code double}.
 *
 * <p>{@link #ACT_ACT_ICMA} is special: its fraction depends on the coupon period that contains the dates
 * (days / (frequency * days-in-reference-period)), so it is evaluated by
 * {@link com.bondx.engine.schedule.CouponPeriod} rather than by {@link #yearFraction(LocalDate, LocalDate)}.
 */
public enum DayCountConvention {

    /** Actual/360 (money market, T-bills): actual days / 360. */
    ACT_360("Actual/360"),
    /** Actual/365 Fixed: actual days / 365, regardless of leap years. */
    ACT_365F("Actual/365 Fixed"),
    /** Actual/Actual ISDA: days falling in leap years / 366 + days in non-leap years / 365. */
    ACT_ACT_ISDA("Actual/Actual ISDA"),
    /** Actual/Actual ICMA (Rule 251): days / (frequency * days in the reference coupon period). US Treasuries. */
    ACT_ACT_ICMA("Actual/Actual ICMA"),
    /** 30/360 US (NASD / SIA "bond basis") including the February end-of-month rules. US corporates, Excel basis 0. */
    THIRTY_360_US("30/360 US"),
    /** 30E/360 (Eurobond basis): both day-of-month values capped at 30. */
    THIRTY_E_360("30E/360");

    private static final BigDecimal D360 = BigDecimal.valueOf(360);
    private static final BigDecimal D365 = BigDecimal.valueOf(365);
    private static final BigDecimal D366 = BigDecimal.valueOf(366);

    private final String displayName;

    DayCountConvention(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public boolean isIcma() {
        return this == ACT_ACT_ICMA;
    }

    /**
     * Year fraction between {@code start} (inclusive) and {@code end} (exclusive). Negative if end precedes start.
     *
     * @throws UnsupportedOperationException for ACT/ACT ICMA, which needs a reference coupon period.
     */
    public BigDecimal yearFraction(LocalDate start, LocalDate end) {
        if (end.isBefore(start)) {
            return yearFraction(end, start).negate();
        }
        return switch (this) {
            case ACT_360 -> BigDecimal.valueOf(actualDays(start, end)).divide(D360, Precision.MC);
            case ACT_365F -> BigDecimal.valueOf(actualDays(start, end)).divide(D365, Precision.MC);
            case ACT_ACT_ISDA -> actActIsda(start, end);
            case THIRTY_360_US -> BigDecimal.valueOf(days30360Us(start, end)).divide(D360, Precision.MC);
            case THIRTY_E_360 -> BigDecimal.valueOf(days30E360(start, end)).divide(D360, Precision.MC);
            case ACT_ACT_ICMA -> throw new UnsupportedOperationException(
                    "ACT/ACT ICMA requires a reference coupon period; use CouponPeriod.units()");
        };
    }

    /** Day count numerator used when reporting "accrued days" for this convention. */
    public long dayCount(LocalDate start, LocalDate end) {
        return switch (this) {
            case THIRTY_360_US -> days30360Us(start, end);
            case THIRTY_E_360 -> days30E360(start, end);
            default -> actualDays(start, end);
        };
    }

    public static long actualDays(LocalDate start, LocalDate end) {
        return ChronoUnit.DAYS.between(start, end);
    }

    private static BigDecimal actActIsda(LocalDate start, LocalDate end) {
        if (start.getYear() == end.getYear()) {
            BigDecimal denominator = start.isLeapYear() ? D366 : D365;
            return BigDecimal.valueOf(actualDays(start, end)).divide(denominator, Precision.MC);
        }
        // first partial year + whole years in between + last partial year
        LocalDate firstYearEnd = LocalDate.of(start.getYear() + 1, 1, 1);
        BigDecimal first = BigDecimal.valueOf(actualDays(start, firstYearEnd))
                .divide(start.isLeapYear() ? D366 : D365, Precision.MC);
        LocalDate lastYearStart = LocalDate.of(end.getYear(), 1, 1);
        BigDecimal last = BigDecimal.valueOf(actualDays(lastYearStart, end))
                .divide(end.isLeapYear() ? D366 : D365, Precision.MC);
        BigDecimal whole = BigDecimal.valueOf(end.getYear() - start.getYear() - 1L);
        return first.add(whole, Precision.MC).add(last, Precision.MC);
    }

    /**
     * 30/360 US (NASD):
     * <ol>
     *   <li>If D1 is the last day of February and D2 is the last day of February, D2 = 30.</li>
     *   <li>If D1 is the last day of February, D1 = 30.</li>
     *   <li>If D2 = 31 and D1 is 30 or 31, D2 = 30.</li>
     *   <li>If D1 = 31, D1 = 30.</li>
     * </ol>
     */
    static long days30360Us(LocalDate start, LocalDate end) {
        int d1 = start.getDayOfMonth();
        int d2 = end.getDayOfMonth();
        boolean startLastFeb = isLastDayOfFebruary(start);
        if (startLastFeb && isLastDayOfFebruary(end)) {
            d2 = 30;
        }
        if (startLastFeb) {
            d1 = 30;
        }
        if (d2 == 31 && d1 >= 30) {
            d2 = 30;
        }
        if (d1 == 31) {
            d1 = 30;
        }
        return thirty360(start, end, d1, d2);
    }

    static long days30E360(LocalDate start, LocalDate end) {
        int d1 = Math.min(start.getDayOfMonth(), 30);
        int d2 = Math.min(end.getDayOfMonth(), 30);
        return thirty360(start, end, d1, d2);
    }

    private static long thirty360(LocalDate start, LocalDate end, int d1, int d2) {
        return 360L * (end.getYear() - start.getYear())
                + 30L * (end.getMonthValue() - start.getMonthValue())
                + (d2 - d1);
    }

    private static boolean isLastDayOfFebruary(LocalDate d) {
        return d.getMonth() == Month.FEBRUARY && d.getDayOfMonth() == d.lengthOfMonth();
    }
}
