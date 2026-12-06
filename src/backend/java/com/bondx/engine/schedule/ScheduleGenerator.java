package com.bondx.engine.schedule;

import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.calendar.HolidayCalendar;
import com.bondx.engine.error.InvalidInputException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Generates the coupon schedule of a term sheet.
 *
 * <h2>Algorithm</h2>
 * <ol>
 *   <li>Pick the roll anchor: the penultimate coupon date if given, otherwise maturity (backward generation), or the
 *       dated date for forward generation ({@link StubType#SHORT_LAST}/{@link StubType#LONG_LAST}).</li>
 *   <li>Every roll date is computed <b>directly from the anchor</b>: {@code d_k = anchor -/+ k*m months}, never by
 *       stepping from the previous date. Stepping drifts (31 Aug -> 28 Feb -> 28 Aug ...); anchoring does not.</li>
 *   <li>End-of-month rule: if enabled and the anchor is a month end, every roll date is moved to its month end
 *       (a note maturing 30 Nov pays 31 May and 30 Nov).</li>
 *   <li>An off-roll dated date produces a front stub (short, or merged into a long first period); an off-roll
 *       maturity under forward generation produces a back stub.</li>
 *   <li>Stubs record their notional quasi-coupon boundaries so ACT/ACT ICMA can measure them.</li>
 *   <li>Payment dates are adjusted with the business-day convention; accrual dates are not.</li>
 * </ol>
 * Complexity: O(n) in the number of periods. Pure function of the term sheet, so trivially thread-safe.
 */
public final class ScheduleGenerator {

    /** Hard cap protecting against adversarial inputs (100 years of monthly coupons). */
    public static final int MAX_PERIODS = 1200;

    private ScheduleGenerator() {
    }

    public static CouponSchedule generate(TermSheet ts) {
        int m = ts.frequency().months();
        boolean eom = ts.endOfMonth();
        LocalDate dated = ts.datedDate();
        LocalDate maturity = ts.maturityDate();
        boolean explicit = ts.firstCouponDate() != null || ts.penultimateCouponDate() != null;

        List<Raw> raw;
        if (!explicit && (ts.stubType() == StubType.SHORT_LAST || ts.stubType() == StubType.LONG_LAST)) {
            raw = forward(dated, maturity, m, eom, ts.stubType() == StubType.LONG_LAST);
        } else {
            raw = backward(ts, dated, maturity, m, eom, !explicit && ts.stubType() == StubType.LONG_FIRST);
        }
        if (raw.size() > MAX_PERIODS) {
            throw new InvalidInputException("maturityDate", "schedule exceeds " + MAX_PERIODS + " coupon periods");
        }

        HolidayCalendar cal = ts.calendar();
        BusinessDayConvention bdc = ts.businessDayConvention();
        List<CouponPeriod> periods = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Raw r = raw.get(i);
            periods.add(new CouponPeriod(i, r.start, r.end, bdc.adjust(r.end, cal), r.regular, r.notional));
        }
        return new CouponSchedule(periods);
    }

    /** {@code anchor + months}, honouring the end-of-month rule. */
    public static LocalDate roll(LocalDate anchor, long months, boolean eom) {
        LocalDate d = anchor.plusMonths(months);
        if (eom && anchor.getDayOfMonth() == anchor.lengthOfMonth()) {
            d = d.withDayOfMonth(d.lengthOfMonth());
        }
        return d;
    }

    private record Raw(LocalDate start, LocalDate end, boolean regular, List<LocalDate> notional) {
        static Raw regular(LocalDate s, LocalDate e) {
            return new Raw(s, e, true, List.of(s, e));
        }
    }

    private static List<Raw> backward(TermSheet ts, LocalDate dated, LocalDate maturity, int m, boolean eom,
                                      boolean longFirst) {
        LocalDate first = ts.firstCouponDate();
        LocalDate penultimate = ts.penultimateCouponDate();
        LocalDate anchor = penultimate != null ? penultimate : maturity;
        LocalDate lower = first != null ? first : dated;

        // Roll backward from the anchor: dates strictly after `lower`, collected in descending order.
        List<LocalDate> rolls = new ArrayList<>();
        int k = 0;
        LocalDate d = anchor;
        while (d.isAfter(lower)) {
            rolls.add(d);
            k++;
            if (k > MAX_PERIODS) {
                throw new InvalidInputException("maturityDate", "schedule exceeds " + MAX_PERIODS + " coupon periods");
            }
            d = roll(anchor, -(long) k * m, eom);
        }
        boolean hitLower = d.equals(lower);
        if (first != null) {
            if (!hitLower) {
                throw new InvalidInputException("firstCouponDate",
                        "is not on the regular " + m + "-month roll from " + anchor);
            }
            rolls.add(first);
        }
        Collections.reverse(rolls); // ascending; rolls.get(i) == roll(anchor, -(size-1-i)*m)
        int n = rolls.size();

        List<Raw> out = new ArrayList<>();
        LocalDate firstCoupon = rolls.get(0);
        int kFirst = n - 1;
        boolean frontRegular = first != null
                ? roll(anchor, -(long) (kFirst + 1) * m, eom).equals(dated)
                : hitLower;
        int regularFrom; // index in rolls where regular periods start
        if (frontRegular) {
            out.add(Raw.regular(dated, firstCoupon));
            regularFrom = 0;
        } else if (longFirst && n >= 2) {
            // Merge the short front stub into the next period: one long first coupon.
            out.add(new Raw(dated, rolls.get(1), false, notionalBackward(anchor, kFirst - 1, dated, m, eom)));
            regularFrom = 1;
        } else {
            out.add(new Raw(dated, firstCoupon, false, notionalBackward(anchor, kFirst, dated, m, eom)));
            regularFrom = 0;
        }
        for (int i = regularFrom; i + 1 < n; i++) {
            out.add(Raw.regular(rolls.get(i), rolls.get(i + 1)));
        }
        if (penultimate != null) {
            boolean backRegular = roll(penultimate, m, eom).equals(maturity);
            out.add(backRegular
                    ? Raw.regular(penultimate, maturity)
                    : new Raw(penultimate, maturity, false, notionalForward(penultimate, 0, maturity, m, eom)));
        }
        return out;
    }

    private static List<Raw> forward(LocalDate dated, LocalDate maturity, int m, boolean eom, boolean longLast) {
        List<LocalDate> rolls = new ArrayList<>();
        rolls.add(dated);
        int k = 1;
        LocalDate d = roll(dated, m, eom);
        while (d.isBefore(maturity)) {
            rolls.add(d);
            k++;
            if (k > MAX_PERIODS) {
                throw new InvalidInputException("maturityDate", "schedule exceeds " + MAX_PERIODS + " coupon periods");
            }
            d = roll(dated, (long) k * m, eom);
        }
        boolean hitMaturity = d.equals(maturity);
        List<Raw> out = new ArrayList<>();
        int n = rolls.size(); // rolls.get(i) == roll(dated, i*m)
        if (hitMaturity) {
            for (int i = 0; i + 1 < n; i++) {
                out.add(Raw.regular(rolls.get(i), rolls.get(i + 1)));
            }
            out.add(Raw.regular(rolls.get(n - 1), maturity));
            return out;
        }
        int lastRegularEnd = (longLast && n >= 2) ? n - 2 : n - 1;
        for (int i = 0; i < lastRegularEnd; i++) {
            out.add(Raw.regular(rolls.get(i), rolls.get(i + 1)));
        }
        LocalDate stubStart = rolls.get(lastRegularEnd);
        out.add(new Raw(stubStart, maturity, false, notionalForward(dated, lastRegularEnd, maturity, m, eom)));
        return out;
    }

    /** Quasi-coupon dates {@code roll(anchor, -j*m)} for j = kEnd, kEnd+1, ... until one is <= start; ascending. */
    private static List<LocalDate> notionalBackward(LocalDate anchor, int kEnd, LocalDate start, int m, boolean eom) {
        List<LocalDate> out = new ArrayList<>();
        int j = kEnd;
        LocalDate d = roll(anchor, -(long) j * m, eom);
        out.add(d);
        while (d.isAfter(start)) {
            j++;
            d = roll(anchor, -(long) j * m, eom);
            out.add(d);
        }
        Collections.reverse(out);
        return out;
    }

    /** Quasi-coupon dates {@code roll(anchor, j*m)} for j = kStart, kStart+1, ... until one is >= end; ascending. */
    private static List<LocalDate> notionalForward(LocalDate anchor, int kStart, LocalDate end, int m, boolean eom) {
        List<LocalDate> out = new ArrayList<>();
        int j = kStart;
        LocalDate d = roll(anchor, (long) j * m, eom);
        out.add(d);
        while (d.isBefore(end)) {
            j++;
            d = roll(anchor, (long) j * m, eom);
            out.add(d);
        }
        return out;
    }
}
