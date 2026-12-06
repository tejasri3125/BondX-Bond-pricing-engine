package com.bondx.verification;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exact numerical parity with real, published US Treasury auction prices (TreasuryDirect, 2024-2026).
 * These numbers were not produced by this code base, so this is an out-of-sample check.
 */
class TreasuryAuctionParityTest {

    @Test
    void everyAuctionedNoteBondAndBillReproducesThePublishedPriceAndAccrued() {
        TreasuryParity.Report r = TreasuryParity.run();
        r.mismatches().forEach(c -> System.out.println("MISMATCH " + c));
        System.out.printf("coupon %d/%d price, %d/%d accrued; bills %d/%d; max |diff| %s%n",
                r.couponPriceMatches(), r.couponCases(), r.couponAccruedMatches(), r.couponCases(),
                r.billPriceMatches(), r.billCases(), r.maxAbsPriceDiff().toPlainString());
        assertTrue(r.couponCases() > 200, "expected the full coupon dataset");
        assertTrue(r.billCases() > 900, "expected the full bill dataset");
        assertEquals(r.couponCases(), r.couponPriceMatches(), "coupon price parity");
        assertEquals(r.couponCases(), r.couponAccruedMatches(), "accrued interest parity");
        assertEquals(r.billCases(), r.billPriceMatches(), "bill price parity");
    }
}
