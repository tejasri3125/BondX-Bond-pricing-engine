package com.bondx.engine.schedule;

/**
 * Where an irregular (stub) coupon period goes when the dated date does not sit on the regular roll.
 * Used only when no explicit first / penultimate coupon date is supplied.
 */
public enum StubType {
    /** Generate backward from maturity; the first period is short. Market default. */
    SHORT_FIRST,
    /** Generate backward from maturity; a short first period is merged into the next one (long first coupon). */
    LONG_FIRST,
    /** Generate forward from the dated date; the last period is short. */
    SHORT_LAST,
    /** Generate forward from the dated date; a short last period is merged into the previous one. */
    LONG_LAST
}
