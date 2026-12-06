package com.bondx.engine.math;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BigMathTest {

    // Reference constants to 34+ significant digits (OEIS A002162, A001113).
    private static final BigDecimal LN2 = new BigDecimal("0.6931471805599453094172321214581765680755");
    private static final BigDecimal E = new BigDecimal("2.718281828459045235360287471352662497757");

    private static void assertClose(BigDecimal expected, BigDecimal actual, String tol) {
        BigDecimal diff = expected.subtract(actual).abs();
        assertTrue(diff.compareTo(new BigDecimal(tol)) <= 0,
                () -> "expected " + expected + " got " + actual + " diff " + diff);
    }

    @Test
    void lnOfTwoMatchesReferenceTo33Digits() {
        assertClose(LN2, BigMath.ln(BigDecimal.TWO), "1e-33");
    }

    @Test
    void expOfOneMatchesEulerTo32Digits() {
        assertClose(E, BigMath.exp(BigDecimal.ONE), "1e-32");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.000001", "0.5", "1.0275", "3", "123.456", "1e-12", "98765.4321"})
    void expInvertsLn(String x) {
        BigDecimal v = new BigDecimal(x);
        BigDecimal back = BigMath.exp(BigMath.ln(v));
        BigDecimal rel = back.subtract(v).abs().divide(v, Precision.MC);
        assertTrue(rel.compareTo(new BigDecimal("1e-31")) <= 0, () -> x + " -> " + back);
    }

    @Test
    void fractionalPowerMatchesIntegerPowerAndRoots() {
        BigDecimal b = new BigDecimal("1.025");
        assertClose(BigMath.powInt(b, 7), BigMath.pow(b, new BigDecimal("7.0")), "1e-30");
        // (b^0.5)^2 == b
        BigDecimal root = BigMath.pow(b, new BigDecimal("0.5"));
        assertClose(b, root.multiply(root, Precision.MC), "1e-32");
        // negative fractional exponent: b^-1.5 * b^1.5 == 1
        BigDecimal p = BigMath.pow(b, new BigDecimal("1.5"));
        BigDecimal n = BigMath.pow(b, new BigDecimal("-1.5"));
        assertClose(BigDecimal.ONE, p.multiply(n, Precision.MC), "1e-32");
    }

    @Test
    void integerPowerIsExactForSmallCases() {
        assertEquals(0, new BigDecimal("1.1").pow(10).compareTo(BigMath.powInt(new BigDecimal("1.1"), 10)));
        assertEquals(0, BigDecimal.ONE.compareTo(BigMath.powInt(new BigDecimal("1.07"), 0)));
    }

    @Test
    void rejectsInvalidArguments() {
        assertThrows(ArithmeticException.class, () -> BigMath.ln(BigDecimal.ZERO));
        assertThrows(ArithmeticException.class, () -> BigMath.ln(new BigDecimal("-1")));
        assertThrows(ArithmeticException.class, () -> BigMath.exp(new BigDecimal("1001")));
        assertThrows(ArithmeticException.class, () -> BigMath.pow(new BigDecimal("-2"), new BigDecimal("0.5")));
    }

    @Test
    void isDeterministic() {
        BigDecimal a = BigMath.pow(new BigDecimal("1.0237"), new BigDecimal("-17.3381"));
        for (int i = 0; i < 100; i++) {
            assertEquals(a, BigMath.pow(new BigDecimal("1.0237"), new BigDecimal("-17.3381")));
        }
    }
}
