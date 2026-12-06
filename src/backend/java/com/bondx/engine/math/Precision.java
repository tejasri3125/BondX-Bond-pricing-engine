package com.bondx.engine.math;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Central numeric policy for the whole engine. Every financial computation goes through these constants,
 * so the rounding policy is documented and enforced in exactly one place.
 *
 * <h2>Rounding policy</h2>
 * <ol>
 *   <li><b>Internal arithmetic</b> uses {@link #MC}: 34 significant digits, HALF_EVEN (IEEE 754-2008 decimal128).
 *       No intermediate value is rounded to a "display" scale.</li>
 *   <li><b>Transcendental functions</b> ({@code exp}, {@code ln}, fractional powers) are evaluated with
 *       {@link #GUARD_DIGITS} extra digits and then rounded to {@link #MC}.</li>
 *   <li><b>Output rounding</b> happens once, at the API boundary, with HALF_EVEN (banker's rounding), so that
 *       rounding errors do not drift in one direction across a large batch:
 *       prices per 100 face to {@link #PRICE_SCALE} dp, cash amounts to {@link #AMOUNT_SCALE} dp,
 *       yields (decimal, e.g. 0.0525) to {@link #YIELD_SCALE} dp, risk measures to {@link #RISK_SCALE} dp.</li>
 * </ol>
 * There is no {@code double} anywhere in the pricing path. (The demand-elasticity regression statistics use
 * {@code double}: they are statistical estimates, not money, and are documented as such.)
 */
public final class Precision {

    /** Working precision for all monetary/pricing arithmetic: decimal128. */
    public static final MathContext MC = MathContext.DECIMAL128;

    /** Extra digits used inside series expansions before rounding back to {@link #MC}. */
    public static final int GUARD_DIGITS = 10;

    public static final RoundingMode OUTPUT_ROUNDING = RoundingMode.HALF_EVEN;

    public static final int PRICE_SCALE = 6;
    public static final int AMOUNT_SCALE = 2;
    public static final int YIELD_SCALE = 10;
    public static final int RISK_SCALE = 6;
    public static final int FACTOR_SCALE = 12;

    public static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    public static final BigDecimal BASIS_POINT = new BigDecimal("0.0001");

    private Precision() {
    }

    public static BigDecimal price(BigDecimal v) {
        return v.setScale(PRICE_SCALE, OUTPUT_ROUNDING);
    }

    /**
     * Displayed clean price. Dirty price and accrued interest are rounded first and the clean price is their
     * difference, so the three published numbers always satisfy {@code dirty = clean + accrued} exactly.
     * (Rounding the clean price independently can break that identity by one unit in the last place; this is
     * also the sequence the US Treasury uses for its published auction prices.)
     */
    public static BigDecimal displayedClean(BigDecimal dirty, BigDecimal accrued) {
        return price(dirty).subtract(price(accrued));
    }

    public static BigDecimal amount(BigDecimal v) {
        return v.setScale(AMOUNT_SCALE, OUTPUT_ROUNDING);
    }

    public static BigDecimal yield(BigDecimal v) {
        return v.setScale(YIELD_SCALE, OUTPUT_ROUNDING);
    }

    public static BigDecimal risk(BigDecimal v) {
        return v.setScale(RISK_SCALE, OUTPUT_ROUNDING);
    }

    public static BigDecimal factor(BigDecimal v) {
        return v.setScale(FACTOR_SCALE, OUTPUT_ROUNDING);
    }
}
