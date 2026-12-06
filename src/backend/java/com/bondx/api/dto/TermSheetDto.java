package com.bondx.api.dto;

import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.schedule.Frequency;
import com.bondx.engine.schedule.StubType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Term sheet as received over the API. Every optional field falls back to the market-standard default of
 * {@link TermSheet.Builder}; all validation happens in the engine's {@code TermSheetValidator}.
 * Rates are decimals (0.0575 = 5.75%).
 */
public record TermSheetDto(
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
        Boolean endOfMonth,
        BusinessDayConvention businessDayConvention,
        List<LocalDate> holidays,
        Integer exCouponDays,
        BigDecimal redemptionPct,
        YieldConvention yieldConvention) {

    public TermSheet toTermSheet() {
        TermSheet.Builder b = TermSheet.builder().id(id)
                .datedDate(datedDate).maturityDate(maturityDate)
                .firstCouponDate(firstCouponDate).penultimateCouponDate(penultimateCouponDate);
        if (bondType != null) b.bondType(bondType);
        if (faceValue != null) b.faceValue(faceValue);
        if (couponRate != null) b.couponRate(couponRate);
        else if (bondType == BondType.FIXED) b.couponRate(null); // force "is required" for coupon bonds
        if (frequency != null) b.frequency(frequency);
        if (dayCount != null) b.dayCount(dayCount);
        if (stubType != null) b.stubType(stubType);
        if (endOfMonth != null) b.endOfMonth(endOfMonth);
        if (businessDayConvention != null) b.businessDayConvention(businessDayConvention);
        if (holidays != null) b.holidays(holidays);
        if (exCouponDays != null) b.exCouponDays(exCouponDays);
        if (redemptionPct != null) b.redemptionPct(redemptionPct);
        if (yieldConvention != null) b.yieldConvention(yieldConvention);
        return b.build();
    }
}
