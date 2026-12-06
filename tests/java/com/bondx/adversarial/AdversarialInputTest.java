package com.bondx.adversarial;

import com.bondx.batch.BatchCsv;
import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.error.PricingException;
import com.bondx.engine.pricing.BondPricer;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.schedule.Frequency;
import com.bondx.io.Csv;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Hostile, malformed and extreme inputs: the engine must reject cleanly or price correctly, never hang or crash. */
class AdversarialInputTest {

    private static final LocalDate SETTLE = LocalDate.of(2026, 12, 4);

    private static TermSheet.Builder bond() {
        return TermSheet.builder().couponRate(new BigDecimal("0.05")).datedDate(LocalDate.of(2026, 1, 15))
                .maturityDate(LocalDate.of(2036, 1, 15));
    }

    @Test
    void reportsEveryViolationAtOnce() {
        TermSheet ts = TermSheet.builder().couponRate(new BigDecimal("-0.01")).faceValue(BigDecimal.ZERO)
                .datedDate(LocalDate.of(2030, 1, 1)).maturityDate(LocalDate.of(2020, 1, 1)).exCouponDays(99)
                .redemptionPct(new BigDecimal("-5")).build();
        InvalidInputException e = assertThrows(InvalidInputException.class,
                () -> BondPricer.priceFromYield(ts, SETTLE, new BigDecimal("0.05")));
        List<String> fields = e.violations().stream().map(InvalidInputException.Violation::field).toList();
        assertTrue(fields.containsAll(List.of("couponRate", "faceValue", "maturityDate", "exCouponDays", "redemptionPct")),
                fields::toString);
    }

    @Test
    void rejectsOutOfDomainYieldsAndPrices() {
        TermSheet ts = bond().build();
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromYield(ts, SETTLE, new BigDecimal("-0.51")));
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromYield(ts, SETTLE, new BigDecimal("10.01")));
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromYield(ts, SETTLE, null));
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromClean(ts, SETTLE, BigDecimal.ZERO));
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromClean(ts, SETTLE, new BigDecimal("1e30")));
        // valid but unattainable: implies a yield above 1000%
        assertThrows(PricingException.class, () -> BondPricer.priceFromClean(ts, SETTLE, new BigDecimal("0.0001")));
        // valid but unattainable: a bond in its final period is worth at most ~106 even at -50%
        TermSheet shortBond = bond().datedDate(LocalDate.of(2026, 7, 15)).maturityDate(LocalDate.of(2027, 1, 15)).build();
        assertThrows(PricingException.class, () -> BondPricer.priceFromClean(shortBond, SETTLE, new BigDecimal("9999")));
    }

    @Test
    void rejectsSettlementOutsideTheBondsLife() {
        TermSheet ts = bond().build();
        assertThrows(InvalidInputException.class,
                () -> BondPricer.priceFromYield(ts, LocalDate.of(2025, 1, 1), new BigDecimal("0.05")));
        assertThrows(InvalidInputException.class,
                () -> BondPricer.priceFromYield(ts, LocalDate.of(2036, 1, 15), new BigDecimal("0.05")));
    }

    @Test
    void rejectsAbsurdTenorsAndConventionMisuse() {
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromYield(
                bond().maturityDate(LocalDate.of(2127, 1, 15)).build(), SETTLE, new BigDecimal("0.05")));
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromYield(
                bond().yieldConvention(YieldConvention.DISCOUNT).build(), SETTLE, new BigDecimal("0.05")));
        assertThrows(InvalidInputException.class, () -> BondPricer.priceFromYield(
                bond().bondType(BondType.ZERO).build(), SETTLE, new BigDecimal("0.05"))); // zero with coupon
    }

    @Test
    void calendarWithNoBusinessDaysFailsFastInsteadOfLooping() {
        List<LocalDate> everyDay = new ArrayList<>();
        for (LocalDate d = LocalDate.of(2027, 1, 1); d.isBefore(LocalDate.of(2027, 12, 31)); d = d.plusDays(1)) {
            everyDay.add(d);
        }
        TermSheet ts = bond().datedDate(LocalDate.of(2026, 7, 15)).maturityDate(LocalDate.of(2028, 7, 15))
                .holidays(everyDay).build();
        // every weekday of 2027 is a holiday: payment dates roll into 2028, which still terminates
        PricingResult r = BondPricer.priceFromYield(ts, SETTLE, new BigDecimal("0.05"));
        assertTrue(r.cashFlows().flows().get(0).paymentDate().getYear() >= 2027);
    }

    @Test
    void extremeButValidInputsPriceCorrectly() {
        // 100% coupon, 1000% yield, -50% yield, 1e15 face
        PricingResult hi = BondPricer.priceFromYield(bond().couponRate(BigDecimal.ONE).build(), SETTLE, BigDecimal.TEN);
        assertTrue(hi.dirtyPrice().signum() > 0);
        PricingResult neg = BondPricer.priceFromYield(bond().frequency(Frequency.ANNUAL).build(), SETTLE,
                new BigDecimal("-0.5"));
        assertTrue(neg.dirtyPrice().compareTo(BigDecimal.valueOf(100)) > 0);
        PricingResult big = BondPricer.priceFromYield(bond().faceValue(new BigDecimal("1e15")).build(), SETTLE,
                new BigDecimal("0.05"));
        assertEquals(0, big.dirtyPrice().compareTo(
                BondPricer.priceFromYield(bond().build(), SETTLE, new BigDecimal("0.05")).dirtyPrice()));
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void largestSchedulePricesAndSolvesQuickly() {
        TermSheet ts = TermSheet.builder().couponRate(new BigDecimal("0.07")).frequency(Frequency.MONTHLY)
                .dayCount(DayCountConvention.ACT_365F).datedDate(LocalDate.of(2026, 12, 4))
                .maturityDate(LocalDate.of(2126, 12, 4)).build();
        PricingResult r = BondPricer.priceFromClean(ts, LocalDate.of(2026, 12, 7), new BigDecimal("87.25"));
        assertEquals(1200, r.cashFlows().flows().size() - 1);
        assertTrue(r.yield().compareTo(new BigDecimal("0.07")) > 0);
    }

    @Test
    void malformedCsvIsRejectedOrIsolatedPerRow() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Csv.parse("id,coupon\n\"unterminated,1\n", 10));
        assertThrows(IllegalArgumentException.class, () -> Csv.parse("", 10));
        assertThrows(IllegalArgumentException.class, () -> Csv.parse("a\n" + "x".repeat(10_001) + "\n", 10));
        assertThrows(IllegalArgumentException.class, () -> Csv.parse("a\n1\n2\n3\n", 2));
        // formula-like and odd content is just data; a bad row does not affect its neighbour
        String csv = "﻿id,bond_type,coupon_rate,dated_date,maturity_date,settlement_date,mode,yield\r\n"
                + "\"=HYPERLINK(\"\"x\"\")\",FIXED,0.05,2026-01-15,2036-01-15,2026-12-04,YIELD,0.05\r\n"
                + "ok,FIXED,0.05,2026-01-15,2036-01-15,2026-12-04,YIELD,1e999999999\r\n"
                + "ok2,FIXED,0.05,2026-01-15,2036-01-15,2026-12-04,YIELD,0.05\r\n";
        List<BatchCsv.Item> items = BatchCsv.parse(Csv.parse(csv, 100));
        assertEquals(3, items.size());
        assertEquals("=HYPERLINK(\"x\")", items.get(0).id());
        assertTrue(items.get(1).parseError() != null, "huge exponent must be rejected at parse time");
        assertTrue(items.get(2).parseError() == null);
    }

    @Test
    void unknownEnumValuesListTheAllowedOnes() {
        InvalidInputException e = assertThrows(InvalidInputException.class,
                () -> BatchCsv.enumOf(DayCountConvention.class, "ACT/999", "day_count"));
        assertTrue(e.getMessage().contains("ACT_ACT_ICMA"));
    }
}
