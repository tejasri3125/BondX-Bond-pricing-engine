package com.bondx.invariants;

import com.bondx.verification.InvariantChecker;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property-based invariant verification: thousands of randomly generated bonds (all conventions, stubs, EOM,
 * ex-coupon, zero-coupon money-market, negative and extreme yields) must satisfy every pricing invariant.
 * Seeds are fixed so any failure is reproducible.
 */
class PricingInvariantsTest {

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {1L, 42L, 20261206L, 7_777_777L, 123_456_789L})
    void allInvariantsHoldOnRandomBonds(long seed) {
        InvariantChecker.Report r = InvariantChecker.run(seed, 1_000);
        r.failures().forEach(f -> System.out.println("INVARIANT FAILURE " + f));
        r.counts().forEach((k, v) -> System.out.println("  " + k + " checked=" + v[0] + " failed=" + v[1]));
        assertTrue(r.passed(), "invariant failures for seed " + seed + ": " + r.failures().size());
        assertTrue(r.totalChecks() > 7_000, "expected a meaningful number of checks");
    }
}
