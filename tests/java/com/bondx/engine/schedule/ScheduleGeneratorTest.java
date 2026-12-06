package com.bondx.engine.schedule;

import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.calendar.HolidayCalendar;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.error.InvalidInputException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduleGeneratorTest {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    private static TermSheet.Builder base() {
        return TermSheet.builder().couponRate(new BigDecimal("0.05")).frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DayCountConvention.ACT_ACT_ICMA).businessDayConvention(BusinessDayConvention.UNADJUSTED);
    }

    @Test
    void endOfMonthRuleRollsTreasuryNoteToMonthEnds() {
        // Real 7-year note 91282CSA0: dated 2026-11-30, matures 2033-11-30 -> pays May 31 / Nov 30
        CouponSchedule s = ScheduleGenerator.generate(base().datedDate(d("2026-11-30")).maturityDate(d("2033-11-30"))
                .endOfMonth(true).build());
        assertEquals(14, s.size());
        assertEquals(d("2027-05-31"), s.first().end());
        assertTrue(s.periods().stream().allMatch(CouponPeriod::regular));
        assertTrue(s.periods().stream().allMatch(p -> p.end().getDayOfMonth() == p.end().lengthOfMonth()));
    }

    @Test
    void withoutEndOfMonthRuleDatesKeepTheAnchorDay() {
        CouponSchedule s = ScheduleGenerator.generate(base().datedDate(d("2026-11-30")).maturityDate(d("2033-11-30"))
                .endOfMonth(false).build());
        assertEquals(d("2027-05-30"), s.first().end());
    }

    @Test
    void anchoredRollingDoesNotDriftThroughFebruary() {
        // Stepping 31 Aug -> 28 Feb -> 28 Aug would drift; anchoring on maturity must not.
        CouponSchedule s = ScheduleGenerator.generate(base().datedDate(d("2024-08-31")).maturityDate(d("2027-08-31"))
                .endOfMonth(false).build());
        List<LocalDate> ends = s.periods().stream().map(CouponPeriod::end).toList();
        assertEquals(List.of(d("2025-02-28"), d("2025-08-31"), d("2026-02-28"), d("2026-08-31"), d("2027-02-28"),
                d("2027-08-31")), ends);
    }

    @Test
    void shortFirstStubIsMeasuredAgainstItsNotionalPeriod() {
        CouponSchedule s = ScheduleGenerator.generate(base().datedDate(d("2026-03-01")).maturityDate(d("2031-06-15"))
                .endOfMonth(false).stubType(StubType.SHORT_FIRST).build());
        CouponPeriod first = s.first();
        assertFalse(first.regular());
        assertEquals(d("2026-06-15"), first.end());
        assertEquals(List.of(d("2025-12-15"), d("2026-06-15")), first.notional());
        // ICMA length = 106 days / 182 days in the notional period 2025-12-15 .. 2026-06-15
        BigDecimal expected = new BigDecimal(106).divide(new BigDecimal(182), MathContext.DECIMAL128);
        assertEquals(0, expected.compareTo(first.length(DayCountConvention.ACT_ACT_ICMA, Frequency.SEMI_ANNUAL)));
        assertTrue(s.periods().subList(1, s.size()).stream().allMatch(CouponPeriod::regular));
    }

    @Test
    void longFirstStubSpansTwoNotionalPeriods() {
        CouponSchedule s = ScheduleGenerator.generate(base().datedDate(d("2026-03-01")).maturityDate(d("2031-06-15"))
                .endOfMonth(false).stubType(StubType.LONG_FIRST).build());
        CouponPeriod first = s.first();
        assertEquals(d("2026-12-15"), first.end());
        assertEquals(List.of(d("2025-12-15"), d("2026-06-15"), d("2026-12-15")), first.notional());
        // 106/182 of the first notional period + one full period
        BigDecimal expected = new BigDecimal(106).divide(new BigDecimal(182), MathContext.DECIMAL128).add(BigDecimal.ONE);
        BigDecimal actual = first.length(DayCountConvention.ACT_ACT_ICMA, Frequency.SEMI_ANNUAL);
        assertTrue(expected.subtract(actual).abs().compareTo(new BigDecimal("1e-32")) <= 0, () -> "got " + actual);
    }

    @Test
    void shortAndLongLastStubsUseForwardGeneration() {
        TermSheet.Builder b = base().datedDate(d("2026-01-10")).maturityDate(d("2028-04-20")).endOfMonth(false);
        CouponSchedule shortLast = ScheduleGenerator.generate(b.stubType(StubType.SHORT_LAST).build());
        assertEquals(d("2026-07-10"), shortLast.first().end());
        assertEquals(d("2028-01-10"), shortLast.last().start());
        assertFalse(shortLast.last().regular());
        CouponSchedule longLast = ScheduleGenerator.generate(b.stubType(StubType.LONG_LAST).build());
        assertEquals(d("2027-07-10"), longLast.last().start());
        assertEquals(shortLast.size() - 1, longLast.size());
    }

    @Test
    void explicitFirstCouponDateMustBeOnTheRoll() {
        TermSheet ok = base().datedDate(d("2026-09-01")).maturityDate(d("2036-08-15"))
                .firstCouponDate(d("2027-08-15")).endOfMonth(false).build();
        CouponSchedule s = ScheduleGenerator.generate(ok);
        assertEquals(d("2027-08-15"), s.first().end());
        assertFalse(s.first().regular()); // long first coupon of ~1.46 periods
        TermSheet bad = ok.toBuilder().firstCouponDate(d("2027-08-20")).build();
        InvalidInputException e = assertThrows(InvalidInputException.class, () -> ScheduleGenerator.generate(bad));
        assertEquals("firstCouponDate", e.violations().get(0).field());
    }

    @Test
    void paymentDatesAreAdjustedButAccrualDatesAreNot() {
        // 2027-05-15 is a Saturday; 2027-05-17 Monday; add a holiday on Monday -> Tuesday 18th
        TermSheet ts = base().datedDate(d("2026-11-15")).maturityDate(d("2028-11-15"))
                .businessDayConvention(BusinessDayConvention.FOLLOWING)
                .holidays(List.of(d("2027-05-17"))).build();
        CouponPeriod p = ScheduleGenerator.generate(ts).first();
        assertEquals(d("2027-05-15"), p.end());
        assertEquals(d("2027-05-18"), p.paymentDate());
    }

    @Test
    void modifiedFollowingStaysInTheMonth() {
        HolidayCalendar cal = HolidayCalendar.WEEKENDS_ONLY;
        // 2026-10-31 is a Saturday: FOLLOWING -> Nov 2, MODIFIED_FOLLOWING -> Oct 30
        assertEquals(d("2026-11-02"), BusinessDayConvention.FOLLOWING.adjust(d("2026-10-31"), cal));
        assertEquals(d("2026-10-30"), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(d("2026-10-31"), cal));
        assertEquals(d("2026-10-30"), BusinessDayConvention.PRECEDING.adjust(d("2026-10-31"), cal));
        // 2026-11-01 is a Sunday: MODIFIED_PRECEDING would leave the month, so it goes forward
        assertEquals(d("2026-11-02"), BusinessDayConvention.MODIFIED_PRECEDING.adjust(d("2026-11-01"), cal));
    }

    @Test
    void leapDayMaturityWithEndOfMonth() {
        CouponSchedule s = ScheduleGenerator.generate(base().datedDate(d("2026-02-28")).maturityDate(d("2028-02-29"))
                .endOfMonth(true).build());
        assertEquals(d("2026-08-31"), s.first().end());
        assertEquals(d("2027-02-28"), s.periods().get(1).end());
        assertTrue(s.periods().stream().allMatch(CouponPeriod::regular));
    }

    @Test
    void scheduleIsContiguousForEveryFrequency() {
        for (Frequency f : Frequency.values()) {
            CouponSchedule s = ScheduleGenerator.generate(base().frequency(f).datedDate(d("2025-03-17"))
                    .maturityDate(d("2045-11-03")).build());
            assertEquals(d("2025-03-17"), s.first().start());
            assertEquals(d("2045-11-03"), s.last().end());
            for (int i = 1; i < s.size(); i++) {
                assertEquals(s.periods().get(i - 1).end(), s.periods().get(i).start());
            }
        }
    }

    @Test
    void hundredYearMonthlyScheduleIsAtTheCap() {
        CouponSchedule s = ScheduleGenerator.generate(base().frequency(Frequency.MONTHLY).datedDate(d("2026-01-15"))
                .maturityDate(d("2126-01-15")).build());
        assertEquals(ScheduleGenerator.MAX_PERIODS, s.size());
    }
}
