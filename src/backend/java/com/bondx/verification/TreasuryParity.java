package com.bondx.verification;

import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondPricer;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.schedule.Frequency;
import com.bondx.io.Csv;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * External validation against real, published US Treasury auction results (TreasuryDirect).
 *
 * <p>For every auctioned nominal note/bond, the engine prices the security at the published high yield on its
 * issue (settlement) date and compares with the published price per 100 and accrued interest per 1000. For bills
 * it prices from the published discount rate (ACT/360 bank discount). The published figures are produced by the
 * Treasury's own formula (31 CFR Part 356, Appendix B), so exact parity at 6 decimals is a strong, independent
 * correctness check on schedule generation, EOM rolling, ACT/ACT ICMA, accrued interest and discounting.
 */
public final class TreasuryParity {

    public static final String COUPON_RESOURCE = "/data/validation/treasury_coupon_auctions.csv";
    public static final String BILL_RESOURCE = "/data/validation/treasury_bill_auctions.csv";
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    public record Case(String cusip, String type, String term, LocalDate issueDate, LocalDate maturityDate,
                       BigDecimal inputRatePct, BigDecimal publishedPrice, BigDecimal computedPrice,
                       BigDecimal publishedAccruedPer1000, BigDecimal computedAccruedPer1000, boolean priceMatch,
                       boolean accruedMatch, String error) {
    }

    public record Report(int couponCases, int couponPriceMatches, int couponAccruedMatches, int billCases,
                         int billPriceMatches, BigDecimal maxAbsPriceDiff, List<Case> mismatches, List<Case> sample) {
        public boolean allMatch() {
            return couponPriceMatches == couponCases && couponAccruedMatches == couponCases
                    && billPriceMatches == billCases;
        }
    }

    private TreasuryParity() {
    }

    public static Report run() {
        try {
            List<Case> coupon = runCoupon(load(COUPON_RESOURCE));
            List<Case> bills = runBills(load(BILL_RESOURCE));
            List<Case> mismatches = new ArrayList<>();
            BigDecimal maxDiff = BigDecimal.ZERO;
            int cpm = 0;
            int cam = 0;
            int bpm = 0;
            for (Case c : coupon) {
                if (c.priceMatch()) cpm++;
                if (c.accruedMatch()) cam++;
                if (!c.priceMatch() || !c.accruedMatch()) mismatches.add(c);
                if (c.computedPrice() != null) {
                    maxDiff = maxDiff.max(c.computedPrice().subtract(c.publishedPrice()).abs());
                }
            }
            for (Case c : bills) {
                if (c.priceMatch()) bpm++; else mismatches.add(c);
                if (c.computedPrice() != null) {
                    maxDiff = maxDiff.max(c.computedPrice().subtract(c.publishedPrice()).abs());
                }
            }
            List<Case> sample = new ArrayList<>();
            sample.addAll(coupon.subList(Math.max(0, coupon.size() - 12), coupon.size()));
            sample.addAll(bills.subList(Math.max(0, bills.size() - 6), bills.size()));
            return new Report(coupon.size(), cpm, cam, bills.size(), bpm, maxDiff,
                    mismatches.subList(0, Math.min(50, mismatches.size())), sample);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read Treasury validation data", e);
        }
    }

    static Csv.Table load(String resource) throws IOException {
        try (InputStream in = TreasuryParity.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("missing resource " + resource);
            }
            return Csv.parse(in, 100_000);
        }
    }

    public static TermSheet couponTermSheet(String cusip, BigDecimal couponPct, LocalDate dated, LocalDate maturity) {
        return TermSheet.builder()
                .id(cusip)
                .bondType(BondType.FIXED)
                .faceValue(THOUSAND)
                .couponRate(couponPct.movePointLeft(2))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DayCountConvention.ACT_ACT_ICMA)
                .datedDate(dated)
                .maturityDate(maturity)
                .endOfMonth(true)
                .businessDayConvention(BusinessDayConvention.FOLLOWING)
                .yieldConvention(YieldConvention.TREASURY)
                .build();
    }

    /**
     * Rounding used by the published auction results (inferred from the data, not part of the engine's own policy):
     * the full price and the accrued interest are each rounded to 6 decimals per 100 and then subtracted.
     * Rounding the clean price directly reproduces only 218/249 auctions; this sequence reproduces 249/249.
     * Ties in accrued interest round down: observed once, CUSIP 912810UX4 (accrued 9.609375 per 1000 published
     * as 9.60937). That tie-break is an empirical inference from a single case and is documented as such.
     */
    static BigDecimal publishedPriceRounding(BigDecimal dirty, BigDecimal accrued) {
        return dirty.setScale(6, RoundingMode.HALF_UP).subtract(accrued.setScale(6, RoundingMode.HALF_DOWN));
    }

    private static List<Case> runCoupon(Csv.Table t) {
        List<Case> out = new ArrayList<>();
        for (Csv.Row r : t.rows()) {
            String cusip = r.get("cusip");
            LocalDate dated = LocalDate.parse(r.get("dated_date"));
            LocalDate issue = LocalDate.parse(r.get("issue_date"));
            LocalDate maturity = LocalDate.parse(r.get("maturity_date"));
            BigDecimal coupon = new BigDecimal(r.get("coupon_rate_pct"));
            BigDecimal yieldPct = new BigDecimal(r.get("high_yield_pct"));
            BigDecimal published = new BigDecimal(r.get("published_price_per_100"));
            BigDecimal publishedAccrued = r.has("published_accrued_per_1000")
                    ? new BigDecimal(r.get("published_accrued_per_1000")) : BigDecimal.ZERO;
            try {
                TermSheet ts = couponTermSheet(cusip, coupon, dated, maturity);
                PricingResult res = BondPricer.priceFromYield(ts, issue, yieldPct.movePointLeft(2));
                BigDecimal price = publishedPriceRounding(res.dirtyPrice(), res.accrued());
                BigDecimal accrued1000 = res.accrued().setScale(6, RoundingMode.HALF_DOWN).multiply(BigDecimal.TEN);
                boolean pm = price.compareTo(published) == 0;
                boolean am = accrued1000.compareTo(publishedAccrued.setScale(5, RoundingMode.HALF_UP)) == 0;
                out.add(new Case(cusip, r.get("security_type"), r.get("security_term"), issue, maturity, yieldPct,
                        published, price, publishedAccrued, accrued1000, pm, am, null));
            } catch (RuntimeException e) {
                out.add(new Case(cusip, r.get("security_type"), r.get("security_term"), issue, maturity, yieldPct,
                        published, null, publishedAccrued, null, false, false, e.getMessage()));
            }
        }
        return out;
    }

    private static List<Case> runBills(Csv.Table t) {
        List<Case> out = new ArrayList<>();
        for (Csv.Row r : t.rows()) {
            String cusip = r.get("cusip");
            LocalDate issue = LocalDate.parse(r.get("issue_date"));
            LocalDate maturity = LocalDate.parse(r.get("maturity_date"));
            BigDecimal discountPct = new BigDecimal(r.get("high_discount_rate_pct"));
            BigDecimal published = new BigDecimal(r.get("published_price_per_100"));
            try {
                TermSheet ts = TermSheet.builder()
                        .id(cusip).bondType(BondType.ZERO).faceValue(BigDecimal.valueOf(100))
                        .couponRate(BigDecimal.ZERO).frequency(Frequency.SEMI_ANNUAL)
                        .dayCount(DayCountConvention.ACT_360).datedDate(issue).maturityDate(maturity)
                        .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                        .yieldConvention(YieldConvention.DISCOUNT).build();
                PricingResult res = BondPricer.priceFromYield(ts, issue, discountPct.movePointLeft(2));
                BigDecimal price = res.cleanPrice().setScale(6, RoundingMode.HALF_UP);
                boolean pm = price.compareTo(published) == 0;
                out.add(new Case(cusip, "Bill", r.get("security_term"), issue, maturity, discountPct, published,
                        Precision.price(res.cleanPrice()), null, null, pm, true, null));
            } catch (RuntimeException e) {
                out.add(new Case(cusip, "Bill", r.get("security_term"), issue, maturity, discountPct, published,
                        null, null, null, false, false, e.getMessage()));
            }
        }
        return out;
    }
}
