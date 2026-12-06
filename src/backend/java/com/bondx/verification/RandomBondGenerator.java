package com.bondx.verification;

import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.schedule.Frequency;
import com.bondx.engine.schedule.StubType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.SplittableRandom;

/**
 * Deterministic generator of random-but-valid bonds covering every supported convention combination: odd dated
 * dates (stubs), month-end anchors, leap days, all day counts, frequencies, stub types, business-day rules,
 * ex-coupon windows, zero-coupon money-market instruments and yields from -1% to +25%.
 *
 * <p>Seeded with {@link SplittableRandom}: the same seed always yields the same portfolio, so failures are
 * reproducible from the seed printed in the report. Used by invariant tests, the evaluation run and benchmarks.
 */
public final class RandomBondGenerator {

    /** A generated pricing case: bond, settlement date and a yield to price it at. */
    public record Case(long seed, int index, TermSheet termSheet, LocalDate settlement, BigDecimal yield) {
    }

    private final SplittableRandom rnd;
    private final long seed;
    private int counter;

    public RandomBondGenerator(long seed) {
        this.seed = seed;
        this.rnd = new SplittableRandom(seed);
    }

    public Case next() {
        int idx = counter++;
        boolean zero = rnd.nextInt(100) < 15;
        boolean moneyMarket = zero && rnd.nextInt(100) < 40;

        LocalDate dated = LocalDate.of(2000, 1, 1).plusDays(rnd.nextInt(365 * 30));
        if (rnd.nextInt(100) < 15) {
            dated = dated.withDayOfMonth(dated.lengthOfMonth()); // month-end anchors exercise the EOM rule
        }
        LocalDate maturity;
        if (moneyMarket) {
            maturity = dated.plusDays(7 + rnd.nextInt(358));
        } else {
            int years = 1 + rnd.nextInt(40);
            maturity = dated.plusYears(years).plusMonths(rnd.nextInt(12)).plusDays(rnd.nextInt(28));
            if (rnd.nextInt(100) < 20) {
                maturity = maturity.withDayOfMonth(maturity.lengthOfMonth());
            }
        }
        long span = maturity.toEpochDay() - dated.toEpochDay();
        LocalDate settlement = dated.plusDays(rnd.nextLong(Math.max(1, span - 1)));

        Frequency freq = Frequency.values()[rnd.nextInt(Frequency.values().length)];
        DayCountConvention dc;
        YieldConvention yc;
        if (moneyMarket) {
            dc = rnd.nextBoolean() ? DayCountConvention.ACT_360 : DayCountConvention.ACT_365F;
            yc = rnd.nextBoolean() ? YieldConvention.SIMPLE : YieldConvention.DISCOUNT;
        } else {
            dc = DayCountConvention.values()[rnd.nextInt(DayCountConvention.values().length)];
            YieldConvention[] bondConv = {YieldConvention.STREET, YieldConvention.COMPOUNDED,
                    YieldConvention.TREASURY};
            yc = bondConv[rnd.nextInt(bondConv.length)];
        }
        BigDecimal coupon = zero ? BigDecimal.ZERO
                : BigDecimal.valueOf(rnd.nextInt(15_001)).movePointLeft(5).setScale(5, RoundingMode.UNNECESSARY);
        BigDecimal yield = BigDecimal.valueOf(rnd.nextInt(26_001) - 1_000).movePointLeft(5); // -1% .. 25%
        if (moneyMarket && yc == YieldConvention.DISCOUNT) {
            yield = BigDecimal.valueOf(rnd.nextInt(15_001)).movePointLeft(5); // 0% .. 15% discount rate
        }
        StubType stub = StubType.values()[rnd.nextInt(StubType.values().length)];
        BusinessDayConvention bdc = BusinessDayConvention.values()[rnd.nextInt(BusinessDayConvention.values().length)];
        int exCoupon = (!zero && rnd.nextInt(100) < 20) ? 1 + rnd.nextInt(10) : 0;
        BigDecimal face = BigDecimal.valueOf(1000L * (1 + rnd.nextInt(10_000)));
        BigDecimal redemption = rnd.nextInt(100) < 85 ? BigDecimal.valueOf(100)
                : BigDecimal.valueOf(9_500 + rnd.nextInt(1_001)).movePointLeft(2); // 95.00 .. 105.00

        TermSheet ts = TermSheet.builder()
                .id("RND-" + seed + "-" + idx)
                .bondType(zero ? BondType.ZERO : BondType.FIXED)
                .faceValue(face)
                .couponRate(coupon)
                .frequency(freq)
                .dayCount(dc)
                .datedDate(dated)
                .maturityDate(maturity)
                .stubType(stub)
                .endOfMonth(rnd.nextBoolean())
                .businessDayConvention(bdc)
                .exCouponDays(exCoupon)
                .redemptionPct(redemption)
                .yieldConvention(yc)
                .build();
        return new Case(seed, idx, ts, settlement, yield);
    }
}
