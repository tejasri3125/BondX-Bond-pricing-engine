package com.bondx.engine.bond;

/**
 * Price/yield relationship. With {@code f} the frequency, {@code t_k} the time to cash flow {@code k} measured in
 * coupon periods, {@code tau} a day-count year fraction and {@code R} the redemption amount:
 *
 * <ul>
 *   <li>{@link #STREET}: {@code P = sum CF_k / (1 + y/f)^t_k}, except when only the final period remains, where
 *       simple interest is used: {@code P = CF / (1 + t * y/f)}. This is the US street convention and matches
 *       Excel {@code PRICE}/{@code YIELD}.</li>
 *   <li>{@link #COMPOUNDED}: always {@code sum CF_k / (1 + y/f)^t_k} (ICMA / ISMA true compounding).</li>
 *   <li>{@link #TREASURY}: simple interest over the fractional first period, compounding afterwards
 *       (Moosmüller method): {@code P = [sum CF_k / (1 + y/f)^(t_k - t_1)] / (1 + t_1 * y/f)}. This is the US
 *       Treasury auction formula (31 CFR Part 356, Appendix B); verified to the 6th decimal against every
 *       2024-2026 auction in {@code data/validation}.</li>
 *   <li>{@link #SIMPLE}: zero-coupon only. {@code P = R / (1 + y * tau)} (money-market yield).</li>
 *   <li>{@link #DISCOUNT}: zero-coupon only. {@code P = R * (1 - d * tau)} (bank discount rate, T-bills on ACT/360).</li>
 * </ul>
 */
public enum YieldConvention {
    STREET,
    COMPOUNDED,
    TREASURY,
    SIMPLE,
    DISCOUNT;

    public boolean isMoneyMarket() {
        return this == SIMPLE || this == DISCOUNT;
    }
}
