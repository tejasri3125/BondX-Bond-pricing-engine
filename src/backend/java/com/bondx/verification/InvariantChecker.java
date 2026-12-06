package com.bondx.verification;

import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondCashFlows;
import com.bondx.engine.pricing.BondPricer;
import com.bondx.engine.pricing.CashFlow;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.pricing.YieldPricer;
import com.bondx.engine.risk.RiskCalculator;
import com.bondx.engine.schedule.CouponPeriod;
import com.bondx.engine.schedule.CouponSchedule;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks the mathematical invariants every correct bond pricer must satisfy, on randomly generated bonds.
 *
 * <ol>
 *   <li>{@code SCHEDULE_CONTIGUOUS}: periods tile [dated, maturity] with strictly increasing dates; regular
 *       periods have length exactly 1.</li>
 *   <li>{@code PRINCIPAL_CONSERVED}: exactly one principal flow, equal to the redemption amount, at maturity.</li>
 *   <li>{@code DIRTY_EQUALS_CLEAN_PLUS_ACCRUED}: exact at display scale (6 dp, see
 *       {@link Precision#displayedClean}) and within 1e-28 internally (34-digit working precision).</li>
 *   <li>{@code ACCRUED_BOUNDED}: 0 <= accrued <= current coupon (cum-coupon), accrued <= 0 (ex-coupon), for
 *       conventions where the coupon is the period's accrual (ICMA, 30/360).</li>
 *   <li>{@code PRICE_YIELD_ROUND_TRIP}: yield -> price -> yield recovers the yield to 1e-12.</li>
 *   <li>{@code PRICE_DECREASING_IN_YIELD}: P(y + 1bp) < P(y) < P(y - 1bp).</li>
 *   <li>{@code CONVEXITY_POSITIVE}: d2P/dy2 > 0 for option-free bonds with positive cash flows (bank discount is
 *       linear, so it is checked for >= 0).</li>
 *   <li>{@code DERIVATIVES_CONSISTENT}: analytic dP/dy and d2P/dy2 agree with central finite differences
 *       (h = 1e-9 and 1e-6; feasible only because 34-digit arithmetic avoids catastrophic cancellation) to 1e-9 and
 *       1e-6 relative; and 0 < Macaulay duration <= time to the final payment.</li>
 *   <li>{@code DETERMINISTIC}: repricing the same inputs gives a bit-identical result (BigDecimal.equals, which also
 *       compares scale).</li>
 * </ol>
 */
public final class InvariantChecker {

    public enum Invariant {
        SCHEDULE_CONTIGUOUS, PRINCIPAL_CONSERVED, DIRTY_EQUALS_CLEAN_PLUS_ACCRUED, ACCRUED_BOUNDED,
        PRICE_YIELD_ROUND_TRIP, PRICE_DECREASING_IN_YIELD, CONVEXITY_POSITIVE, DERIVATIVES_CONSISTENT, DETERMINISTIC
    }

    public record Failure(Invariant invariant, String bondId, String detail) {
    }

    public record Report(long seed, int bonds, Map<Invariant, int[]> counts, List<Failure> failures,
                         long elapsedMillis) {
        /** counts value = {checked, failed}. */
        @JsonProperty
        public boolean passed() {
            return failures.isEmpty();
        }

        @JsonProperty
        public int totalChecks() {
            return counts.values().stream().mapToInt(c -> c[0]).sum();
        }
    }

    private static final BigDecimal ROUND_TRIP_TOL = new BigDecimal("1e-12");
    private static final BigDecimal INTERNAL_TOL = new BigDecimal("1e-28");
    private static final BigDecimal H1 = new BigDecimal("1e-9");
    private static final BigDecimal H2 = new BigDecimal("1e-6");
    private static final BigDecimal D1_REL_TOL = new BigDecimal("1e-9");
    private static final BigDecimal D2_REL_TOL = new BigDecimal("1e-6");

    private InvariantChecker() {
    }

    public static Report run(long seed, int count) {
        long start = System.nanoTime();
        RandomBondGenerator gen = new RandomBondGenerator(seed);
        Map<Invariant, int[]> counts = new LinkedHashMap<>();
        for (Invariant inv : Invariant.values()) {
            counts.put(inv, new int[2]);
        }
        List<Failure> failures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            RandomBondGenerator.Case c = gen.next();
            try {
                check(c, counts, failures);
            } catch (RuntimeException e) {
                failures.add(new Failure(Invariant.DETERMINISTIC, c.termSheet().id(),
                        "unexpected exception: " + e.getClass().getSimpleName() + ": " + e.getMessage()));
            }
        }
        return new Report(seed, count, counts, failures.subList(0, Math.min(100, failures.size())),
                (System.nanoTime() - start) / 1_000_000);
    }

    static void check(RandomBondGenerator.Case c, Map<Invariant, int[]> counts, List<Failure> failures) {
        String id = c.termSheet().id();
        PricingResult r = BondPricer.priceFromYield(c.termSheet(), c.settlement(), c.yield());
        BondCashFlows cf = r.cashFlows();
        YieldConvention yc = c.termSheet().yieldConvention();

        // 1. schedule
        CouponSchedule s = cf.schedule();
        boolean ok = s.first().start().equals(c.termSheet().datedDate())
                && s.last().end().equals(c.termSheet().maturityDate());
        for (int i = 0; i < s.size() && ok; i++) {
            CouponPeriod p = s.periods().get(i);
            ok = p.end().isAfter(p.start())
                    && (i == 0 || p.start().equals(s.periods().get(i - 1).end()))
                    && (!p.regular() || p.length(c.termSheet().dayCount(), c.termSheet().frequency())
                        .compareTo(BigDecimal.ONE) == 0);
        }
        record(counts, failures, Invariant.SCHEDULE_CONTIGUOUS, ok, id, "schedule not contiguous/regular");

        // 2. principal
        long principalFlows = cf.flows().stream().filter(f -> f.type() == CashFlow.Type.PRINCIPAL).count();
        CashFlow last = cf.flows().get(cf.flows().size() - 1);
        ok = principalFlows == 1 && last.type() == CashFlow.Type.PRINCIPAL
                && last.amountPer100().compareTo(c.termSheet().redemptionPct()) == 0
                && last.accrualEnd().equals(c.termSheet().maturityDate());
        record(counts, failures, Invariant.PRINCIPAL_CONSERVED, ok, id, "principal flow wrong");

        // 3. dirty = clean + accrued
        BigDecimal displayedClean = Precision.displayedClean(r.dirtyPrice(), r.accrued());
        ok = displayedClean.add(Precision.price(r.accrued())).compareTo(Precision.price(r.dirtyPrice())) == 0
                && r.cleanPrice().add(r.accrued()).subtract(r.dirtyPrice()).abs().compareTo(INTERNAL_TOL) <= 0;
        record(counts, failures, Invariant.DIRTY_EQUALS_CLEAN_PLUS_ACCRUED, ok, id,
                "clean " + r.cleanPrice() + " + accrued " + r.accrued() + " != dirty " + r.dirtyPrice());

        // 4. accrued bounds
        DayCountConvention dc = c.termSheet().dayCount();
        if (!c.termSheet().isZero() && (dc.isIcma() || dc == DayCountConvention.THIRTY_360_US
                || dc == DayCountConvention.THIRTY_E_360)) {
            CouponPeriod cur = s.periods().get(cf.currentPeriodIndex());
            BigDecimal couponNow = couponOf(cur, c, cf);
            if (cf.exCoupon()) {
                ok = r.accrued().signum() <= 0;
            } else {
                ok = r.accrued().signum() >= 0 && r.accrued().compareTo(couponNow) <= 0;
            }
            record(counts, failures, Invariant.ACCRUED_BOUNDED, ok, id,
                    "accrued " + r.accrued() + " outside [0, " + couponNow + "]");
        }

        // 5. round trip
        PricingResult back = BondPricer.priceFromClean(c.termSheet(), c.settlement(), r.cleanPrice());
        ok = back.yield().subtract(c.yield()).abs().compareTo(ROUND_TRIP_TOL) <= 0;
        record(counts, failures, Invariant.PRICE_YIELD_ROUND_TRIP, ok, id,
                "yield " + c.yield() + " -> " + back.yield());

        // 6. monotonicity
        BigDecimal up = c.yield().add(Precision.BASIS_POINT);
        BigDecimal down = c.yield().subtract(Precision.BASIS_POINT);
        if (up.compareTo(YieldPricer.MAX_YIELD) <= 0 && down.compareTo(YieldPricer.MIN_YIELD) >= 0) {
            BigDecimal pUp = YieldPricer.evaluate(cf, up).dirtyPrice();
            BigDecimal pDown = YieldPricer.evaluate(cf, down).dirtyPrice();
            ok = pUp.compareTo(r.dirtyPrice()) < 0 && r.dirtyPrice().compareTo(pDown) < 0;
            record(counts, failures, Invariant.PRICE_DECREASING_IN_YIELD, ok, id, "price not decreasing in yield");
        }

        // 7. convexity
        ok = yc == YieldConvention.DISCOUNT ? r.evaluation().d2Pdy2().signum() >= 0
                : r.evaluation().d2Pdy2().signum() > 0;
        record(counts, failures, Invariant.CONVEXITY_POSITIVE, ok, id, "convexity " + r.evaluation().d2Pdy2());

        // 8. analytic derivatives vs finite differences
        RiskCalculator.RiskMetrics m = RiskCalculator.metrics(r);
        BigDecimal y = c.yield();
        if (y.add(H2).compareTo(YieldPricer.MAX_YIELD) <= 0 && y.subtract(H2).compareTo(YieldPricer.MIN_YIELD) >= 0) {
            BigDecimal p0 = r.dirtyPrice();
            BigDecimal fd1 = YieldPricer.evaluate(cf, y.add(H1)).dirtyPrice()
                    .subtract(YieldPricer.evaluate(cf, y.subtract(H1)).dirtyPrice())
                    .divide(H1.multiply(BigDecimal.TWO), Precision.MC);
            BigDecimal fd2 = YieldPricer.evaluate(cf, y.add(H2)).dirtyPrice()
                    .add(YieldPricer.evaluate(cf, y.subtract(H2)).dirtyPrice())
                    .subtract(p0.multiply(BigDecimal.TWO))
                    .divide(H2.multiply(H2), Precision.MC);
            BigDecimal d1 = r.evaluation().dPdy();
            BigDecimal d2 = r.evaluation().d2Pdy2();
            BigDecimal rel1 = fd1.subtract(d1).abs().divide(d1.abs().max(new BigDecimal("1e-12")), Precision.MC);
            BigDecimal rel2 = fd2.subtract(d2).abs().divide(d2.abs().max(new BigDecimal("1e-6")), Precision.MC);
            BigDecimal maxT = cf.flows().get(cf.flows().size() - 1).periods()
                    .divide(c.termSheet().frequency().perYearDecimal(), Precision.MC);
            BigDecimal maxTime = yc.isMoneyMarket() ? cf.moneyMarketYears() : maxT;
            ok = rel1.compareTo(D1_REL_TOL) <= 0 && rel2.compareTo(D2_REL_TOL) <= 0
                    && m.macaulayDuration().signum() > 0
                    && m.macaulayDuration().compareTo(maxTime.add(new BigDecimal("1e-20"))) <= 0;
            record(counts, failures, Invariant.DERIVATIVES_CONSISTENT, ok, id,
                    "dP/dy rel err " + rel1 + ", d2P/dy2 rel err " + rel2 + ", mac " + m.macaulayDuration()
                            + " maxT " + maxTime);
        }

        // 9. determinism
        PricingResult again = BondPricer.priceFromYield(c.termSheet(), c.settlement(), c.yield());
        ok = again.dirtyPrice().equals(r.dirtyPrice()) && again.accrued().equals(r.accrued());
        record(counts, failures, Invariant.DETERMINISTIC, ok, id, "repricing differs");
    }

    private static BigDecimal couponOf(CouponPeriod cur, RandomBondGenerator.Case c, BondCashFlows cf) {
        BigDecimal perRegular = Precision.HUNDRED.multiply(c.termSheet().couponRate())
                .divide(c.termSheet().frequency().perYearDecimal(), Precision.MC);
        if (cur.regular()) {
            return perRegular;
        }
        DayCountConvention dc = c.termSheet().dayCount();
        if (dc.isIcma()) {
            return perRegular.multiply(cur.length(dc, c.termSheet().frequency()), Precision.MC);
        }
        return Precision.HUNDRED.multiply(c.termSheet().couponRate())
                .multiply(dc.yearFraction(cur.start(), cur.end()), Precision.MC);
    }

    private static void record(Map<Invariant, int[]> counts, List<Failure> failures, Invariant inv, boolean ok,
                               String id, String detail) {
        int[] c = counts.get(inv);
        c[0]++;
        if (!ok) {
            c[1]++;
            failures.add(new Failure(inv, id, detail));
        }
    }
}
