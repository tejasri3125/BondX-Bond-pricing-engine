package com.bondx.engine.pricing;

import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;
import com.bondx.engine.schedule.Frequency;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pricing against external references: the worked examples in Microsoft's Excel documentation for PRICE, YIELD,
 * DURATION, MDURATION and ACCRINT, plus closed-form formulas implemented independently inside the tests.
 */
class ReferencePricingTest {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    private static TermSheet.Builder excel(String settle, String maturity, String rate, DayCountConvention dc) {
        // Excel prices with no dated date; any date on the roll before settlement gives the same period structure.
        return TermSheet.builder().bondType(BondType.FIXED).couponRate(new BigDecimal(rate))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(dc)
                .datedDate(d(maturity).minusYears(40)).maturityDate(d(maturity)).endOfMonth(false)
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).yieldConvention(YieldConvention.STREET);
    }

    private static void assertClose(String expected, BigDecimal actual, String tol) {
        BigDecimal diff = new BigDecimal(expected).subtract(actual).abs();
        assertTrue(diff.compareTo(new BigDecimal(tol)) <= 0, () -> "expected " + expected + " got "
                + actual.round(new MathContext(15)) + " (diff " + diff.round(new MathContext(3)) + ")");
    }

    @Test
    void excelPriceExample() {
        // =PRICE("2008-02-15","2017-11-15",5.75%,6.5%,100,2,0) -> 94.63436162
        PricingResult r = BondPricer.priceFromYield(excel("2008-02-15", "2017-11-15", "0.0575",
                DayCountConvention.THIRTY_360_US).build(), d("2008-02-15"), new BigDecimal("0.065"));
        assertClose("94.63436162", r.cleanPrice(), "5e-9");
    }

    @Test
    void excelYieldExample() {
        // =YIELD("2008-02-15","2016-11-15",5.75%,95.04287,100,2,0) -> 0.065 (6.5%)
        PricingResult r = BondPricer.priceFromClean(excel("2008-02-15", "2016-11-15", "0.0575",
                DayCountConvention.THIRTY_360_US).build(), d("2008-02-15"), new BigDecimal("95.04287"));
        assertClose("0.065", r.yield(), "5e-7");
    }

    @Test
    void excelDurationAndModifiedDurationExamples() {
        // =DURATION("2018-07-01","2048-01-01",8%,9%,2,1) -> 10.9191453
        PricingResult a = BondPricer.priceFromYield(excel("2018-07-01", "2048-01-01", "0.08",
                DayCountConvention.ACT_ACT_ICMA).build(), d("2018-07-01"), new BigDecimal("0.09"));
        assertClose("10.9191453", a.evaluation().macaulayYears(), "5e-7");
        // =MDURATION("2008-01-01","2016-01-01",8%,9%,2,1) -> 5.73567
        PricingResult b = BondPricer.priceFromYield(excel("2008-01-01", "2016-01-01", "0.08",
                DayCountConvention.ACT_ACT_ICMA).build(), d("2008-01-01"), new BigDecimal("0.09"));
        assertClose("5.73567", b.evaluation().modifiedDuration(), "5e-6");
    }

    @Test
    void excelAccruedInterestExample() {
        // =ACCRINT("2008-03-01","2008-08-31","2008-05-01",10%,1000,2,0) -> 16.666667 (30/360, per 1000)
        TermSheet ts = TermSheet.builder().couponRate(new BigDecimal("0.10")).faceValue(BigDecimal.valueOf(1000))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DayCountConvention.THIRTY_360_US)
                .datedDate(d("2008-03-01")).maturityDate(d("2010-08-31")).firstCouponDate(d("2008-08-31"))
                .endOfMonth(true).businessDayConvention(BusinessDayConvention.UNADJUSTED).build();
        BondCashFlows cf = BondPricer.analyze(ts, d("2008-05-01"));
        BigDecimal per1000 = cf.accruedPer100().multiply(BigDecimal.TEN);
        assertClose("16.666667", per1000, "5e-7");
        assertEquals(60, cf.accruedDays());
    }

    @Test
    void streetConventionUsesSimpleInterestInTheFinalPeriod() {
        // Excel's N=1 PRICE formula, written out independently:
        // P = (100 + 100*r/f) / (1 + DSR/E * y/f) - A/E * 100*r/f, with DSR=90, A=90, E=180 (30/360)
        BigDecimal r = new BigDecimal("0.0575");
        BigDecimal y = new BigDecimal("0.065");
        BigDecimal coupon = new BigDecimal("2.875");
        MathContext mc = MathContext.DECIMAL128;
        BigDecimal expected = new BigDecimal("100").add(coupon)
                .divide(BigDecimal.ONE.add(new BigDecimal("0.5").multiply(y.divide(BigDecimal.TWO, mc))), mc)
                .subtract(new BigDecimal("0.5").multiply(coupon));
        PricingResult res = BondPricer.priceFromYield(excel("2008-02-15", "2008-05-15", r.toPlainString(),
                DayCountConvention.THIRTY_360_US).build(), d("2008-02-15"), y);
        assertClose(expected.toPlainString(), res.cleanPrice(), "1e-28");
    }

    @Test
    void zeroCouponBondMatchesClosedForm() {
        // 10y zero, semi-annual compounding, settled on a roll date: P = 100 / (1 + y/2)^20
        TermSheet ts = TermSheet.builder().bondType(BondType.ZERO).couponRate(BigDecimal.ZERO)
                .datedDate(d("2026-01-15")).maturityDate(d("2036-01-15")).endOfMonth(false)
                .yieldConvention(YieldConvention.COMPOUNDED).build();
        PricingResult r = BondPricer.priceFromYield(ts, d("2026-01-15"), new BigDecimal("0.048"));
        BigDecimal expected = Precision.HUNDRED.divide(BigMath.powInt(new BigDecimal("1.024"), 20), Precision.MC);
        assertClose(expected.toPlainString(), r.dirtyPrice(), "1e-29");
        assertEquals(0, r.accrued().signum());
        // Macaulay duration of a zero is its maturity
        assertClose("10", r.evaluation().macaulayYears(), "1e-28");
    }

    @Test
    void parBondPricesAtParOnACouponDate() {
        for (YieldConvention yc : new YieldConvention[]{YieldConvention.STREET, YieldConvention.COMPOUNDED,
                YieldConvention.TREASURY}) {
            TermSheet ts = TermSheet.builder().couponRate(new BigDecimal("0.0625")).datedDate(d("2026-02-15"))
                    .maturityDate(d("2046-02-15")).yieldConvention(yc).build();
            PricingResult r = BondPricer.priceFromYield(ts, d("2031-08-15"), new BigDecimal("0.0625"));
            assertClose("100", r.dirtyPrice(), "1e-28");
        }
    }

    @Test
    void treasuryConventionEqualsCompoundedOnACouponDateAndDiffersBetween() {
        TermSheet.Builder b = TermSheet.builder().couponRate(new BigDecimal("0.045")).datedDate(d("2026-05-15"))
                .maturityDate(d("2036-05-15"));
        BigDecimal y = new BigDecimal("0.051");
        BigDecimal c1 = BondPricer.priceFromYield(b.yieldConvention(YieldConvention.COMPOUNDED).build(),
                d("2027-05-15"), y).dirtyPrice();
        BigDecimal t1 = BondPricer.priceFromYield(b.yieldConvention(YieldConvention.TREASURY).build(),
                d("2027-05-15"), y).dirtyPrice();
        assertClose(c1.toPlainString(), t1, "1e-28");
        BigDecimal c2 = BondPricer.priceFromYield(b.yieldConvention(YieldConvention.COMPOUNDED).build(),
                d("2027-07-01"), y).dirtyPrice();
        BigDecimal t2 = BondPricer.priceFromYield(b.yieldConvention(YieldConvention.TREASURY).build(),
                d("2027-07-01"), y).dirtyPrice();
        // simple interest over a fraction < 1 discounts slightly more than compounding
        assertTrue(t2.compareTo(c2) < 0);
    }

    @Test
    void bankDiscountBillMatchesClosedForm() {
        // 26-week bill 912797XF9 (auction 2026-11-30): 4.370% discount, 182 days -> 97.790722
        TermSheet ts = TermSheet.builder().bondType(BondType.ZERO).couponRate(BigDecimal.ZERO)
                .dayCount(DayCountConvention.ACT_360).datedDate(d("2026-12-03")).maturityDate(d("2027-06-03"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).yieldConvention(YieldConvention.DISCOUNT).build();
        PricingResult r = BondPricer.priceFromYield(ts, d("2026-12-03"), new BigDecimal("0.0437"));
        assertEquals(new BigDecimal("97.790722"), r.cleanPrice().setScale(6, RoundingMode.HALF_UP));
        // and back: the closed form recovers the discount rate exactly
        PricingResult back = BondPricer.priceFromClean(ts, d("2026-12-03"), r.cleanPrice());
        assertClose("0.0437", back.yield(), "1e-30");
    }

    @Test
    void exCouponBondHasNegativeAccruedAndExcludesTheCoupon() {
        TermSheet ts = TermSheet.builder().couponRate(new BigDecimal("0.0425")).datedDate(d("2025-12-10"))
                .maturityDate(d("2031-12-10")).exCouponDays(7).endOfMonth(false).build();
        BondCashFlows cum = BondPricer.analyze(ts, d("2026-12-02"));
        BondCashFlows ex = BondPricer.analyze(ts, d("2026-12-04"));
        assertFalse(cum.exCoupon());
        assertTrue(ex.exCoupon());
        assertTrue(ex.accruedPer100().signum() < 0);
        assertEquals(cum.flows().size() - 1, ex.flows().size());
        // -(6 days / 183 days in the period) * 2.125
        BigDecimal expected = new BigDecimal("2.125").multiply(new BigDecimal(6))
                .divide(new BigDecimal(183), MathContext.DECIMAL128).negate();
        assertClose(expected.toPlainString(), ex.accruedPer100(), "1e-30");
    }
}
