package com.bondx.engine.daycount;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DayCountConventionTest {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    private static void assertFraction(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).round(new MathContext(30))
                .compareTo(actual.round(new MathContext(30))), () -> "expected " + expected + " got " + actual);
    }

    @Test
    void actualOver360And365Fixed() {
        // 2024 is a leap year: 2024-01-01 -> 2025-01-01 is 366 actual days
        assertFraction("1.016666666666666666666666666666667",
                DayCountConvention.ACT_360.yearFraction(d("2024-01-01"), d("2025-01-01")));
        assertFraction("1.002739726027397260273972602739726",
                DayCountConvention.ACT_365F.yearFraction(d("2024-01-01"), d("2025-01-01")));
    }

    @Test
    void actualActualIsdaSplitsAcrossLeapYearBoundary() {
        // ISDA 2006 example: 2003-11-01 -> 2004-05-01 = 61/365 + 121/366
        BigDecimal expected = new BigDecimal(61).divide(new BigDecimal(365), MathContext.DECIMAL128)
                .add(new BigDecimal(121).divide(new BigDecimal(366), MathContext.DECIMAL128));
        assertEquals(0, expected.compareTo(
                DayCountConvention.ACT_ACT_ISDA.yearFraction(d("2003-11-01"), d("2004-05-01"))));
        // a whole leap year is exactly 1
        assertEquals(0, BigDecimal.ONE.compareTo(
                DayCountConvention.ACT_ACT_ISDA.yearFraction(d("2024-01-01"), d("2025-01-01"))));
    }

    @ParameterizedTest(name = "30/360 US {0} -> {1} = {2} days")
    @CsvSource({
            "2024-01-15, 2024-07-15, 180",
            "2024-01-31, 2024-07-31, 180",   // D1=31 -> 30, then D2=31 with D1>=30 -> 30
            "2024-01-30, 2024-07-31, 180",
            "2024-01-15, 2024-07-31, 196",   // D2 stays 31 because D1 < 30
            "2023-02-28, 2023-08-31, 180",   // D1 last day of Feb -> 30, then D2 31 -> 30
            "2024-02-29, 2025-02-28, 360",   // both last day of Feb -> D1 = D2 = 30
            "2024-02-28, 2024-08-28, 180"    // Feb 28 2024 is not month end (leap year)
    })
    void thirty360UsRules(String start, String end, long days) {
        assertEquals(days, DayCountConvention.days30360Us(d(start), d(end)));
    }

    @ParameterizedTest(name = "30E/360 {0} -> {1} = {2} days")
    @CsvSource({
            "2024-01-31, 2024-07-31, 180",
            "2024-01-15, 2024-07-31, 195",   // D2 capped at 30 regardless of D1
            "2023-02-28, 2023-08-31, 182"    // no February rule in 30E/360
    })
    void thirtyE360Rules(String start, String end, long days) {
        assertEquals(days, DayCountConvention.days30E360(d(start), d(end)));
    }

    @Test
    void reversedDatesGiveNegativeFraction() {
        BigDecimal f = DayCountConvention.ACT_365F.yearFraction(d("2025-01-01"), d("2024-01-01"));
        assertEquals(-1, f.signum());
    }

    @Test
    void icmaRequiresReferencePeriod() {
        assertThrows(UnsupportedOperationException.class,
                () -> DayCountConvention.ACT_ACT_ICMA.yearFraction(d("2024-01-01"), d("2024-07-01")));
    }
}
