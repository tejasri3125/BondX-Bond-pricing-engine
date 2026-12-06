package com.bondx.engine.curve;

import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondCashFlows;
import com.bondx.engine.pricing.BondPricer;
import com.bondx.engine.pricing.CashFlow;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.risk.KeyRateAnalyzer;
import com.bondx.engine.risk.RiskCalculator;
import com.bondx.marketdata.TreasuryCurveRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CurveAndRiskTest {

    private static final TreasuryCurveRepository REPO = TreasuryCurveRepository.loadDefault();

    private static void assertClose(BigDecimal expected, BigDecimal actual, String tol) {
        BigDecimal diff = expected.subtract(actual).abs();
        assertTrue(diff.compareTo(new BigDecimal(tol)) <= 0, () -> "expected " + expected + " got " + actual);
    }

    @Test
    void everyBootstrappedParBondRepricesToExactlyPar() {
        // Real curve of 2026-12-03; invariant: sum c/2 * DF_i + DF_n == 1 on every grid point
        CurveBootstrapper.Result r = REPO.curve(LocalDate.of(2026, 12, 3));
        List<BigDecimal> dfs = new ArrayList<>();
        for (int n = 1; n <= 60; n++) {
            dfs.add(r.curve().discountFactor(BigDecimal.valueOf(n).multiply(new BigDecimal("0.5"))));
        }
        for (int n = 1; n <= 60; n++) {
            BigDecimal t = BigDecimal.valueOf(n).multiply(new BigDecimal("0.5"));
            BigDecimal c = CurveBootstrapper.interpolatePar(r.quotes(), t);
            BigDecimal pv = BigDecimal.ZERO;
            for (int i = 0; i < n; i++) {
                pv = pv.add(c.divide(BigDecimal.TWO, Precision.MC).multiply(dfs.get(i), Precision.MC), Precision.MC);
            }
            pv = pv.add(dfs.get(n - 1), Precision.MC);
            assertClose(BigDecimal.ONE, pv, "1e-28");
        }
    }

    @Test
    void flatParCurveGivesFlatSemiAnnualZeroCurve() {
        // A flat par curve at y implies semi-annual zero rates equal to y at every half-year node.
        List<CurveBootstrapper.Quote> q = List.of(new CurveBootstrapper.Quote(new BigDecimal("0.5"), new BigDecimal("0.05")),
                new CurveBootstrapper.Quote(BigDecimal.TEN, new BigDecimal("0.05")),
                new CurveBootstrapper.Quote(BigDecimal.valueOf(30), new BigDecimal("0.05")));
        CurveBootstrapper.Result r = CurveBootstrapper.bootstrap(q, CurveBootstrapper.QuoteType.PAR);
        for (CurveBootstrapper.CurveRow row : r.rows()) {
            assertClose(new BigDecimal("0.05"), row.zeroRateSemiAnnual(), "1e-28");
        }
    }

    @Test
    void logLinearInterpolationGivesConstantForwardsBetweenNodes() {
        YieldCurve c = new YieldCurve(List.of(new YieldCurve.Node(BigDecimal.ONE, new BigDecimal("0.96")),
                new YieldCurve.Node(BigDecimal.valueOf(3), new BigDecimal("0.88"))));
        BigDecimal f1 = c.forwardRate(new BigDecimal("1.1"), new BigDecimal("1.5"));
        BigDecimal f2 = c.forwardRate(new BigDecimal("2.2"), new BigDecimal("2.9"));
        assertClose(f1, f2, "1e-30");
        // node values are reproduced exactly
        assertClose(new BigDecimal("0.88"), c.discountFactor(BigDecimal.valueOf(3)), "1e-32");
    }

    @Test
    void curvePricingEqualsDirectDiscountingAndZSpreadRoundTrips() {
        CurveBootstrapper.Result r = REPO.curve(LocalDate.of(2026, 12, 3));
        TermSheet ts = TermSheet.builder().couponRate(new BigDecimal("0.05")).datedDate(LocalDate.of(2026, 11, 15))
                .maturityDate(LocalDate.of(2036, 11, 15)).build();
        LocalDate settle = LocalDate.of(2026, 12, 4);
        BigDecimal z = new BigDecimal("0.0123");
        PricingResult p = BondPricer.priceFromCurve(ts, settle, r.curve(), z);
        BigDecimal direct = BigDecimal.ZERO;
        for (CashFlow f : p.cashFlows().flows()) {
            BigDecimal df = BigMath.exp(r.curve().lnDiscountFactor(f.years()).subtract(z.multiply(f.years())));
            direct = direct.add(f.amountPer100().multiply(df, Precision.MC), Precision.MC);
        }
        assertClose(direct, p.dirtyPrice(), "1e-28");
        CurvePricer.ZSpreadSolution s = CurvePricer.solveZSpread(p.cashFlows(), r.curve(), p.dirtyPrice());
        assertClose(z, s.zSpread(), "1e-22");
        // yield solved from the curve price reprices to the same dirty price
        assertClose(p.dirtyPrice(), com.bondx.engine.pricing.YieldPricer.evaluate(p.cashFlows(), p.yield()).dirtyPrice(),
                "1e-22");
    }

    @Test
    void keyRateDurationsSumToTheParallelDuration() {
        CurveBootstrapper.Result r = REPO.curve(LocalDate.of(2026, 12, 3));
        TermSheet ts = TermSheet.builder().couponRate(new BigDecimal("0.05375")).datedDate(LocalDate.of(2026, 11, 15))
                .maturityDate(LocalDate.of(2056, 11, 15)).build();
        BondCashFlows cf = BondPricer.analyze(ts, LocalDate.of(2026, 12, 4));
        KeyRateAnalyzer.Result kr = KeyRateAnalyzer.analyze(cf, r.quotes(), r.quoteType(), BigDecimal.ZERO);
        assertEquals(r.quotes().size(), kr.keyRates().size());
        BigDecimal rel = kr.sumOfKeyRates().subtract(kr.parallelDuration()).abs()
                .divide(kr.parallelDuration(), Precision.MC);
        assertTrue(rel.compareTo(new BigDecimal("1e-6")) <= 0, () -> "sum " + kr.sumOfKeyRates() + " vs "
                + kr.parallelDuration());
        // a 30-year bond has most of its key-rate risk at the 20Y and 30Y nodes
        BigDecimal longEnd = kr.keyRates().stream().filter(k -> k.tenorYears().compareTo(BigDecimal.valueOf(20)) >= 0)
                .map(KeyRateAnalyzer.KeyRate::duration).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertTrue(longEnd.compareTo(kr.parallelDuration().multiply(new BigDecimal("0.5"))) > 0);
    }

    @Test
    void durationAndConvexityRelationships() {
        TermSheet zero = TermSheet.builder().bondType(BondType.ZERO).couponRate(BigDecimal.ZERO)
                .datedDate(LocalDate.of(2026, 3, 1)).maturityDate(LocalDate.of(2041, 3, 1)).endOfMonth(false)
                .yieldConvention(YieldConvention.COMPOUNDED).build();
        PricingResult r = BondPricer.priceFromYield(zero, LocalDate.of(2026, 3, 1), new BigDecimal("0.06"));
        RiskCalculator.RiskMetrics m = RiskCalculator.metrics(r);
        assertClose(BigDecimal.valueOf(15), m.macaulayDuration(), "1e-27");
        // modified = Macaulay / (1 + y/f)
        assertClose(BigDecimal.valueOf(15).divide(new BigDecimal("1.03"), Precision.MC), m.modifiedDuration(), "1e-27");
        // yield elasticity = -D * y
        assertClose(m.modifiedDuration().multiply(new BigDecimal("-0.06")), m.yieldElasticity(), "1e-28");
        // second-order approximation beats first-order for large moves (convexity)
        for (RiskCalculator.Scenario s : RiskCalculator.scenarios(r, List.of(-200, 200))) {
            BigDecimal errLin = s.durationApprox().subtract(s.fullRepriceDirty()).abs();
            BigDecimal errQuad = s.durationConvexityApprox().subtract(s.fullRepriceDirty()).abs();
            assertTrue(errQuad.compareTo(errLin) < 0);
            assertTrue(s.durationApprox().compareTo(s.fullRepriceDirty()) < 0, "convexity: linear underestimates");
        }
    }

    @Test
    void bootstrapRejectsBadQuotes() {
        assertThrows(InvalidInputException.class, () -> CurveBootstrapper.bootstrap(List.of(),
                CurveBootstrapper.QuoteType.PAR));
        assertThrows(InvalidInputException.class, () -> CurveBootstrapper.bootstrap(List.of(
                new CurveBootstrapper.Quote(BigDecimal.ONE, new BigDecimal("0.04")),
                new CurveBootstrapper.Quote(new BigDecimal("1.0"), new BigDecimal("0.05"))), CurveBootstrapper.QuoteType.PAR));
        assertThrows(InvalidInputException.class, () -> CurveBootstrapper.bootstrap(List.of(
                new CurveBootstrapper.Quote(new BigDecimal("-1"), new BigDecimal("0.04"))), CurveBootstrapper.QuoteType.PAR));
        assertThrows(InvalidInputException.class, () -> CurveBootstrapper.bootstrap(List.of(
                new CurveBootstrapper.Quote(BigDecimal.ONE, new BigDecimal("4.5"))), CurveBootstrapper.QuoteType.PAR));
    }

    @Test
    void realMarketDataLoadsEveryRow() {
        assertEquals(REPO.loadReport().rowsRead(), REPO.loadReport().rowsLoaded());
        assertTrue(REPO.dates().size() > 200);
        assertEquals(LocalDate.of(2026, 12, 3), REPO.latestDate());
        // weekend date resolves to the previous publication day (no look-ahead)
        assertEquals(LocalDate.of(2026, 12, 3), REPO.snapshotOnOrBefore(LocalDate.of(2026, 12, 6)).date());
        assertEquals(new BigDecimal("1").divide(BigDecimal.valueOf(12), 12, java.math.RoundingMode.HALF_EVEN),
                TreasuryCurveRepository.parseTenor("1 Mo"));
        assertEquals(new BigDecimal("30"), TreasuryCurveRepository.parseTenor("30 Yr"));
    }
}
