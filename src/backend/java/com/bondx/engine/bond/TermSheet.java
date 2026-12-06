package com.bondx.engine.bond;

import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.calendar.HolidayCalendar;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.schedule.Frequency;
import com.bondx.engine.schedule.StubType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Immutable bond term sheet: everything needed to generate cash flows. Contains no market data.
 *
 * @param id                    optional identifier (CUSIP/ISIN or free text)
 * @param bondType              FIXED (coupon-bearing) or ZERO
 * @param faceValue             notional of the position (amounts are reported for this face; prices are per 100)
 * @param couponRate            annual coupon as a decimal (0.0575 = 5.75%); must be 0 for ZERO
 * @param frequency             coupon frequency (FIXED) or compounding frequency (ZERO)
 * @param dayCount              accrual day-count convention
 * @param datedDate             interest accrual start date (the issue / dated date)
 * @param maturityDate          final redemption date
 * @param firstCouponDate       optional explicit first coupon date (creates a front stub if off-roll)
 * @param penultimateCouponDate optional explicit last regular coupon date (creates a back stub)
 * @param stubType              stub placement when no explicit dates are given
 * @param endOfMonth            end-of-month roll rule: if the roll anchor is a month end, every date is a month end
 * @param businessDayConvention adjustment of payment dates
 * @param holidays              holiday list for the payment calendar (weekends are always non-business days)
 * @param exCouponDays          calendar days before a coupon date on which the bond trades ex-coupon (0 = none)
 * @param redemptionPct         redemption amount per 100 face (100 = par)
 * @param yieldConvention       how a yield is turned into a price
 */
public record TermSheet(
        String id,
        BondType bondType,
        BigDecimal faceValue,
        BigDecimal couponRate,
        Frequency frequency,
        DayCountConvention dayCount,
        LocalDate datedDate,
        LocalDate maturityDate,
        LocalDate firstCouponDate,
        LocalDate penultimateCouponDate,
        StubType stubType,
        boolean endOfMonth,
        BusinessDayConvention businessDayConvention,
        List<LocalDate> holidays,
        int exCouponDays,
        BigDecimal redemptionPct,
        YieldConvention yieldConvention) {

    public TermSheet {
        holidays = holidays == null ? List.of() : List.copyOf(holidays);
    }

    public HolidayCalendar calendar() {
        return holidays.isEmpty() ? HolidayCalendar.WEEKENDS_ONLY : new HolidayCalendar(holidays);
    }

    public boolean isZero() {
        return bondType == BondType.ZERO;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder()
                .id(id).bondType(bondType).faceValue(faceValue).couponRate(couponRate).frequency(frequency)
                .dayCount(dayCount).datedDate(datedDate).maturityDate(maturityDate)
                .firstCouponDate(firstCouponDate).penultimateCouponDate(penultimateCouponDate)
                .stubType(stubType).endOfMonth(endOfMonth).businessDayConvention(businessDayConvention)
                .holidays(holidays).exCouponDays(exCouponDays).redemptionPct(redemptionPct)
                .yieldConvention(yieldConvention);
    }

    /** Builder with market-standard defaults (semi-annual, ACT/ACT ICMA, par redemption, street convention). */
    public static final class Builder {
        private String id;
        private BondType bondType = BondType.FIXED;
        private BigDecimal faceValue = BigDecimal.valueOf(100);
        private BigDecimal couponRate = BigDecimal.ZERO;
        private Frequency frequency = Frequency.SEMI_ANNUAL;
        private DayCountConvention dayCount = DayCountConvention.ACT_ACT_ICMA;
        private LocalDate datedDate;
        private LocalDate maturityDate;
        private LocalDate firstCouponDate;
        private LocalDate penultimateCouponDate;
        private StubType stubType = StubType.SHORT_FIRST;
        private boolean endOfMonth = true;
        private BusinessDayConvention businessDayConvention = BusinessDayConvention.FOLLOWING;
        private List<LocalDate> holidays = List.of();
        private int exCouponDays = 0;
        private BigDecimal redemptionPct = BigDecimal.valueOf(100);
        private YieldConvention yieldConvention = YieldConvention.STREET;

        public Builder id(String v) { this.id = v; return this; }
        public Builder bondType(BondType v) { this.bondType = v; return this; }
        public Builder faceValue(BigDecimal v) { this.faceValue = v; return this; }
        public Builder couponRate(BigDecimal v) { this.couponRate = v; return this; }
        public Builder frequency(Frequency v) { this.frequency = v; return this; }
        public Builder dayCount(DayCountConvention v) { this.dayCount = v; return this; }
        public Builder datedDate(LocalDate v) { this.datedDate = v; return this; }
        public Builder maturityDate(LocalDate v) { this.maturityDate = v; return this; }
        public Builder firstCouponDate(LocalDate v) { this.firstCouponDate = v; return this; }
        public Builder penultimateCouponDate(LocalDate v) { this.penultimateCouponDate = v; return this; }
        public Builder stubType(StubType v) { this.stubType = v; return this; }
        public Builder endOfMonth(boolean v) { this.endOfMonth = v; return this; }
        public Builder businessDayConvention(BusinessDayConvention v) { this.businessDayConvention = v; return this; }
        public Builder holidays(List<LocalDate> v) { this.holidays = v; return this; }
        public Builder exCouponDays(int v) { this.exCouponDays = v; return this; }
        public Builder redemptionPct(BigDecimal v) { this.redemptionPct = v; return this; }
        public Builder yieldConvention(YieldConvention v) { this.yieldConvention = v; return this; }

        public TermSheet build() {
            return new TermSheet(id, bondType, faceValue, couponRate, frequency, dayCount, datedDate, maturityDate,
                    firstCouponDate, penultimateCouponDate, Objects.requireNonNullElse(stubType, StubType.SHORT_FIRST),
                    endOfMonth, businessDayConvention, holidays, exCouponDays, redemptionPct, yieldConvention);
        }
    }
}
