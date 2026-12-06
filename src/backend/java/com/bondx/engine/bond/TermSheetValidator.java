package com.bondx.engine.bond;

import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.error.InvalidInputException.Violation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Cross-field validation of a term sheet. Collects all violations before failing.
 *
 * <p>Bounds are chosen to reject nonsense and adversarial payloads (huge schedules, absurd notionals) while
 * accepting every real instrument: negative yields are allowed elsewhere, coupons up to 100%, tenors up to 100y.
 */
public final class TermSheetValidator {

    public static final BigDecimal MAX_FACE = new BigDecimal("1e15");
    public static final BigDecimal MAX_COUPON = BigDecimal.ONE;          // 100% p.a.
    public static final BigDecimal MAX_REDEMPTION = BigDecimal.valueOf(1000); // per 100 face
    public static final int MAX_TENOR_YEARS = 100;
    public static final int MAX_EX_COUPON_DAYS = 31;
    public static final int MAX_HOLIDAYS = 5000;
    public static final LocalDate MIN_DATE = LocalDate.of(1900, 1, 1);
    public static final LocalDate MAX_DATE = LocalDate.of(2200, 12, 31);

    private TermSheetValidator() {
    }

    public static void validate(TermSheet ts) {
        List<Violation> v = new ArrayList<>();
        if (ts.bondType() == null) {
            v.add(new Violation("bondType", "is required"));
        }
        if (ts.frequency() == null) {
            v.add(new Violation("frequency", "is required"));
        }
        if (ts.dayCount() == null) {
            v.add(new Violation("dayCount", "is required"));
        }
        if (ts.businessDayConvention() == null) {
            v.add(new Violation("businessDayConvention", "is required"));
        }
        if (ts.yieldConvention() == null) {
            v.add(new Violation("yieldConvention", "is required"));
        }
        positiveBounded(v, "faceValue", ts.faceValue(), MAX_FACE);
        positiveBounded(v, "redemptionPct", ts.redemptionPct(), MAX_REDEMPTION);

        BigDecimal c = ts.couponRate();
        if (c == null) {
            v.add(new Violation("couponRate", "is required"));
        } else if (c.signum() < 0) {
            v.add(new Violation("couponRate", "must be >= 0"));
        } else if (c.compareTo(MAX_COUPON) > 0) {
            v.add(new Violation("couponRate", "must be <= 1 (100%); rates are decimals, e.g. 0.05 for 5%"));
        } else if (ts.bondType() == BondType.ZERO && c.signum() != 0) {
            v.add(new Violation("couponRate", "must be 0 for a zero-coupon bond"));
        }

        LocalDate dated = ts.datedDate();
        LocalDate mat = ts.maturityDate();
        dateInRange(v, "datedDate", dated, true);
        dateInRange(v, "maturityDate", mat, true);
        dateInRange(v, "firstCouponDate", ts.firstCouponDate(), false);
        dateInRange(v, "penultimateCouponDate", ts.penultimateCouponDate(), false);
        if (dated != null && mat != null) {
            if (!mat.isAfter(dated)) {
                v.add(new Violation("maturityDate", "must be after datedDate"));
            } else if (mat.isAfter(dated.plusYears(MAX_TENOR_YEARS))) {
                v.add(new Violation("maturityDate", "tenor must not exceed " + MAX_TENOR_YEARS + " years"));
            }
            LocalDate f = ts.firstCouponDate();
            LocalDate p = ts.penultimateCouponDate();
            if (f != null && (!f.isAfter(dated) || !f.isBefore(mat))) {
                v.add(new Violation("firstCouponDate", "must be strictly between datedDate and maturityDate"));
            }
            if (p != null && (!p.isAfter(dated) || !p.isBefore(mat))) {
                v.add(new Violation("penultimateCouponDate", "must be strictly between datedDate and maturityDate"));
            }
            if (f != null && p != null && p.isBefore(f)) {
                v.add(new Violation("penultimateCouponDate", "must not be before firstCouponDate"));
            }
        }
        if (ts.bondType() == BondType.ZERO && (ts.firstCouponDate() != null || ts.penultimateCouponDate() != null)) {
            v.add(new Violation("firstCouponDate", "not applicable to zero-coupon bonds"));
        }
        if (ts.exCouponDays() < 0 || ts.exCouponDays() > MAX_EX_COUPON_DAYS) {
            v.add(new Violation("exCouponDays", "must be between 0 and " + MAX_EX_COUPON_DAYS));
        }
        if (ts.holidays().size() > MAX_HOLIDAYS) {
            v.add(new Violation("holidays", "at most " + MAX_HOLIDAYS + " holidays allowed"));
        }
        YieldConvention yc = ts.yieldConvention();
        if (yc != null && yc.isMoneyMarket()) {
            if (ts.bondType() != BondType.ZERO) {
                v.add(new Violation("yieldConvention", yc + " applies to zero-coupon instruments only"));
            }
            if (ts.dayCount() != null && ts.dayCount().isIcma()) {
                v.add(new Violation("dayCount", "ACT/ACT ICMA needs coupon periods; use ACT/360 or ACT/365F with "
                        + yc));
            }
        }
        if (!v.isEmpty()) {
            throw new InvalidInputException(v);
        }
    }

    private static void positiveBounded(List<Violation> v, String field, BigDecimal value, BigDecimal max) {
        if (value == null) {
            v.add(new Violation(field, "is required"));
        } else if (value.signum() <= 0) {
            v.add(new Violation(field, "must be > 0"));
        } else if (value.compareTo(max) > 0) {
            v.add(new Violation(field, "must be <= " + max.toPlainString()));
        }
    }

    private static void dateInRange(List<Violation> v, String field, LocalDate d, boolean required) {
        if (d == null) {
            if (required) {
                v.add(new Violation(field, "is required"));
            }
            return;
        }
        if (d.isBefore(MIN_DATE) || d.isAfter(MAX_DATE)) {
            v.add(new Violation(field, "must be between " + MIN_DATE + " and " + MAX_DATE));
        }
    }
}
