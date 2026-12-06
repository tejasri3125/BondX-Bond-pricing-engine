package com.bondx.engine.schedule;

import java.math.BigDecimal;

/** Coupon (or, for zero-coupon bonds, compounding) frequency. */
public enum Frequency {
    ANNUAL(1),
    SEMI_ANNUAL(2),
    QUARTERLY(4),
    MONTHLY(12);

    private final int perYear;

    Frequency(int perYear) {
        this.perYear = perYear;
    }

    public int perYear() {
        return perYear;
    }

    public int months() {
        return 12 / perYear;
    }

    public BigDecimal perYearDecimal() {
        return BigDecimal.valueOf(perYear);
    }

    public static Frequency ofPerYear(int n) {
        for (Frequency f : values()) {
            if (f.perYear == n) {
                return f;
            }
        }
        throw new IllegalArgumentException("Unsupported frequency: " + n + " (allowed: 1, 2, 4, 12)");
    }
}
