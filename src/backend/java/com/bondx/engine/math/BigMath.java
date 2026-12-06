package com.bondx.engine.math;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Deterministic arbitrary-precision elementary functions for {@link BigDecimal}.
 *
 * <p>{@code BigDecimal} has no {@code exp}, {@code ln} or fractional {@code pow}; a bond priced at a fractional
 * number of periods needs {@code (1 + y/f)^(-t)} with non-integer {@code t}. Converting to {@code double}
 * would cap precision at ~16 digits and make results platform-dependent, so we implement them here.
 *
 * <p>Algorithms (all evaluated at {@code MC.precision + GUARD_DIGITS} digits, then rounded):
 * <ul>
 *   <li>{@code ln(x)}: reduce {@code x = m * 2^k} with {@code m in [0.75, 1.5)}, pick the table point
 *       {@code c = j/64} nearest {@code m}, then {@code ln(m) = ln(c) + 2 atanh((m-c)/(m+c))}; {@code |z| < 0.0053}
 *       so the odd power series converges in ~10 terms. {@code ln 2} and the 49 table values {@code ln(j/64)} are
 *       computed once at class load with the unreduced series.</li>
 *   <li>{@code exp(x)}: reduce {@code x = k ln2 + j/64 + i/4096 + r} (the subtractions of {@code j/64} and
 *       {@code i/4096} are exact decimals), so {@code |r| <= 1/8192}; then
 *       {@code exp(x) = 2^k * E64[j] * E4096[i] * taylor(r)} with ~11 Taylor terms and no squaring. The two
 *       small tables are computed once at class load.</li>
 *   <li>{@code pow(b, e) = exp(e * ln b)}; integer exponents use exact binary exponentiation instead.</li>
 * </ul>
 * Series terms multiply by precomputed reciprocals ({@code 1/n!}, {@code 1/n}) instead of dividing: BigDecimal
 * division is several times slower than multiplication and dominated the profile (JFR) before this change.
 * All functions are pure and thread-safe; identical inputs always give bit-identical outputs.
 */
public final class BigMath {

    private static final MathContext WORK = new MathContext(Precision.MC.getPrecision() + Precision.GUARD_DIGITS,
            RoundingMode.HALF_EVEN);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal LOWER = new BigDecimal("0.75");
    private static final BigDecimal UPPER = new BigDecimal("1.5");
    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal STEP_64 = new BigDecimal("0.015625");          // 1/64, exact
    private static final BigDecimal STEP_4096 = new BigDecimal("0.000244140625");  // 1/4096, exact
    private static final int E64_MAX = 23;    // |r| <= ln2/2 < 23.5/64
    private static final int E4096_MAX = 32;  // |r - j/64| <= 1/128 = 32/4096
    private static final BigDecimal[] E64 = new BigDecimal[2 * E64_MAX + 1];
    private static final BigDecimal[] E4096 = new BigDecimal[2 * E4096_MAX + 1];
    private static final int LN_TABLE_LO = 48;  // 0.75 * 64
    private static final int LN_TABLE_HI = 96;  // 1.5 * 64
    private static final BigDecimal[] LN64 = new BigDecimal[LN_TABLE_HI + 1];
    private static final int SERIES_TERMS = 60;
    private static final BigDecimal[] INV_FACTORIAL = new BigDecimal[SERIES_TERMS];
    private static final BigDecimal[] INV_ODD = new BigDecimal[2 * SERIES_TERMS + 1];
    private static final double LN2_DOUBLE = Math.log(2.0);
    /** Safety bound: e^1000 is ~1e434, far outside any meaningful discounting argument. */
    private static final BigDecimal EXP_ARG_LIMIT = BigDecimal.valueOf(1000);
    private static final BigDecimal LN2;

    static {
        BigDecimal f = BigDecimal.ONE;
        INV_FACTORIAL[0] = BigDecimal.ONE;
        for (int n = 1; n < SERIES_TERMS; n++) {
            f = f.multiply(BigDecimal.valueOf(n));          // exact n!
            INV_FACTORIAL[n] = BigDecimal.ONE.divide(f, WORK);
        }
        for (int n = 1; n < INV_ODD.length; n += 2) {
            INV_ODD[n] = BigDecimal.ONE.divide(BigDecimal.valueOf(n), WORK);
        }
        LN2 = atanhSeriesTimesTwo(BigDecimal.ONE.divide(BigDecimal.valueOf(3), WORK));
        for (int j = -E64_MAX; j <= E64_MAX; j++) {
            E64[j + E64_MAX] = taylorExp(STEP_64.multiply(BigDecimal.valueOf(j)));
        }
        for (int i = -E4096_MAX; i <= E4096_MAX; i++) {
            E4096[i + E4096_MAX] = taylorExp(STEP_4096.multiply(BigDecimal.valueOf(i)));
        }
        for (int j = LN_TABLE_LO; j <= LN_TABLE_HI; j++) {
            BigDecimal c = STEP_64.multiply(BigDecimal.valueOf(j));
            LN64[j] = atanhSeriesTimesTwo(c.subtract(BigDecimal.ONE).divide(c.add(BigDecimal.ONE), WORK));
        }
    }

    private BigMath() {
    }

    /** Natural logarithm, {@code x > 0}. */
    public static BigDecimal ln(BigDecimal x) {
        if (x.signum() <= 0) {
            throw new ArithmeticException("ln undefined for non-positive argument: " + x.toPlainString());
        }
        if (x.compareTo(BigDecimal.ONE) == 0) {
            return BigDecimal.ZERO;
        }
        return lnWork(x).round(Precision.MC);
    }

    /** Exponential function. */
    public static BigDecimal exp(BigDecimal x) {
        if (x.signum() == 0) {
            return BigDecimal.ONE;
        }
        return expWork(x).round(Precision.MC);
    }

    /** {@code base ^ exponent} for real exponent; {@code base > 0}. */
    public static BigDecimal pow(BigDecimal base, BigDecimal exponent) {
        if (exponent.signum() == 0) {
            return BigDecimal.ONE;
        }
        if (isInteger(exponent) && exponent.abs().compareTo(BigDecimal.valueOf(10_000)) <= 0) {
            return powInt(base, exponent.intValueExact());
        }
        if (base.signum() <= 0) {
            throw new ArithmeticException("fractional power of non-positive base: " + base.toPlainString());
        }
        BigDecimal lnB = lnWork(base);
        return expWork(exponent.multiply(lnB, WORK)).round(Precision.MC);
    }

    /** Exact-as-possible integer power by binary exponentiation (negative exponents divide once at the end). */
    public static BigDecimal powInt(BigDecimal base, int n) {
        if (n == 0) {
            return BigDecimal.ONE;
        }
        boolean negative = n < 0;
        long e = Math.abs((long) n);
        BigDecimal result = BigDecimal.ONE;
        BigDecimal b = base;
        while (e > 0) {
            if ((e & 1) == 1) {
                result = result.multiply(b, WORK);
            }
            e >>= 1;
            if (e > 0) {
                b = b.multiply(b, WORK);
            }
        }
        if (negative) {
            if (result.signum() == 0) {
                throw new ArithmeticException("division by zero in negative integer power");
            }
            result = BigDecimal.ONE.divide(result, WORK);
        }
        return result.round(Precision.MC);
    }

    public static BigDecimal sqrt(BigDecimal x) {
        if (x.signum() < 0) {
            throw new ArithmeticException("sqrt of negative: " + x.toPlainString());
        }
        return x.sqrt(Precision.MC);
    }

    private static boolean isInteger(BigDecimal v) {
        return v.signum() == 0 || v.scale() <= 0 || v.stripTrailingZeros().scale() <= 0;
    }

    // Unrounded variants used when chaining, to avoid double rounding.
    private static BigDecimal lnWork(BigDecimal x) {
        BigDecimal m = x;
        int k = 0;
        while (m.compareTo(UPPER) >= 0) {
            m = m.multiply(HALF, WORK);
            k++;
        }
        while (m.compareTo(LOWER) < 0) {
            m = m.multiply(TWO, WORK);
            k--;
        }
        int j = (int) Math.round(m.doubleValue() * 64);  // deterministic; any j in range is mathematically valid
        j = Math.max(LN_TABLE_LO, Math.min(LN_TABLE_HI, j));
        BigDecimal c = STEP_64.multiply(BigDecimal.valueOf(j));
        BigDecimal z = m.subtract(c).divide(m.add(c), WORK);
        BigDecimal r = atanhSeriesTimesTwo(z).add(LN64[j], WORK);
        return k == 0 ? r : r.add(LN2.multiply(BigDecimal.valueOf(k), WORK), WORK);
    }

    private static BigDecimal expWork(BigDecimal x) {
        if (x.abs().compareTo(EXP_ARG_LIMIT) > 0) {
            throw new ArithmeticException("exp argument out of supported range: " + x.toPlainString());
        }
        // Reduction indices come from double estimates. Any index gives the same mathematical result (the choice
        // only bounds the remainder) and Java double arithmetic is deterministic, so outputs are reproducible.
        int k = (int) Math.round(x.doubleValue() / LN2_DOUBLE);
        BigDecimal r = k == 0 ? x : x.subtract(LN2.multiply(BigDecimal.valueOf(k), WORK), WORK);
        int j = clamp((int) Math.round(r.doubleValue() * 64), E64_MAX);
        r = r.subtract(STEP_64.multiply(BigDecimal.valueOf(j)), WORK);
        int i = clamp((int) Math.round(r.doubleValue() * 4096), E4096_MAX);
        r = r.subtract(STEP_4096.multiply(BigDecimal.valueOf(i)), WORK);
        BigDecimal sum = taylorExp(r);
        if (j != 0) {
            sum = sum.multiply(E64[j + E64_MAX], WORK);
        }
        if (i != 0) {
            sum = sum.multiply(E4096[i + E4096_MAX], WORK);
        }
        if (k > 0) {
            sum = sum.multiply(TWO.pow(k), WORK);
        } else if (k < 0) {
            sum = sum.multiply(HALF.pow(-k), WORK);
        }
        return sum;
    }

    private static int clamp(int v, int max) {
        return Math.max(-max, Math.min(max, v));
    }

    /** Taylor series of exp for small |r| (used directly only after reduction, and to build the tables). */
    private static BigDecimal taylorExp(BigDecimal r) {
        BigDecimal sum = BigDecimal.ONE.add(r, WORK);
        BigDecimal power = r;
        BigDecimal eps = BigDecimal.ONE.movePointLeft(WORK.getPrecision() + 2);
        for (int n = 2; n < SERIES_TERMS; n++) {
            power = power.multiply(r, WORK);
            BigDecimal term = power.multiply(INV_FACTORIAL[n], WORK);
            sum = sum.add(term, WORK);
            if (term.abs().compareTo(eps) < 0) {
                break;
            }
        }
        return sum;
    }

    /** 2 * atanh(z) = 2 * (z + z^3/3 + z^5/5 + ...), valid for |z| < 1. */
    private static BigDecimal atanhSeriesTimesTwo(BigDecimal z) {
        BigDecimal z2 = z.multiply(z, WORK);
        BigDecimal power = z;
        BigDecimal sum = z;
        BigDecimal eps = BigDecimal.ONE.movePointLeft(WORK.getPrecision() + 2);
        for (int n = 3; n < 2000; n += 2) {
            power = power.multiply(z2, WORK);
            BigDecimal term = n < INV_ODD.length ? power.multiply(INV_ODD[n], WORK)
                    : power.divide(BigDecimal.valueOf(n), WORK);
            sum = sum.add(term, WORK);
            if (term.abs().compareTo(eps) < 0) {
                break;
            }
        }
        return sum.multiply(TWO, WORK);
    }
}
