package com.bondx.engine.demand;

import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.Precision;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DemandElasticityTest {

    private static DemandElasticityAnalyzer.Bid bid(String p, String q) {
        return new DemandElasticityAnalyzer.Bid(new BigDecimal(p), new BigDecimal(q));
    }

    @Test
    void recoversAKnownConstantElasticityExactly() {
        // Construct bids whose cumulative demand is Q(P) = 1e9 * P^-25 exactly, then check the OLS slope.
        double k = -25;
        double[] prices = {98.0, 98.5, 99.0, 99.5, 100.0, 100.5, 101.0};
        List<DemandElasticityAnalyzer.Bid> bids = new ArrayList<>();
        double prevCum = 0;
        for (int i = prices.length - 1; i >= 0; i--) { // highest price first
            double cum = 1e9 * Math.pow(prices[i] / 100.0, k);
            bids.add(new DemandElasticityAnalyzer.Bid(BigDecimal.valueOf(prices[i]),
                    new BigDecimal(cum - prevCum, MathContext.DECIMAL64)));
            prevCum = cum;
        }
        DemandElasticityAnalyzer.Result r = DemandElasticityAnalyzer.analyze(bids, null, null, null);
        assertEquals(k, r.regression().elasticity(), 1e-6);
        assertEquals(1.0, r.regression().rSquared(), 1e-9);
        assertEquals("ELASTIC", r.regression().classification());
    }

    @Test
    void arcElasticityMatchesTheMidpointFormula() {
        // Q 100 -> 80 when P 10 -> 12: (-20/90) / (2/11) = -1.2222...
        BigDecimal e = DemandElasticityAnalyzer.arcElasticity(BigDecimal.TEN, BigDecimal.valueOf(100),
                BigDecimal.valueOf(12), BigDecimal.valueOf(80));
        BigDecimal expected = new BigDecimal(-20).divide(new BigDecimal(90), Precision.MC)
                .divide(new BigDecimal(2).divide(new BigDecimal(11), Precision.MC), Precision.MC);
        assertTrue(e.subtract(expected).abs().compareTo(new BigDecimal("1e-30")) < 0);
    }

    @Test
    void cumulativeDemandIsDownwardSlopingAndClearingIsUniformPrice() {
        List<DemandElasticityAnalyzer.Bid> bids = List.of(bid("100.50", "300"), bid("100.25", "400"),
                bid("100.00", "500"), bid("99.75", "600"), bid("100.00", "100"));
        DemandElasticityAnalyzer.Result r = DemandElasticityAnalyzer.analyze(bids, new BigDecimal("1000"), null, null);
        // duplicate price levels are aggregated: 100.00 -> 600
        assertEquals(4, r.curve().size());
        for (int i = 1; i < r.curve().size(); i++) {
            assertTrue(r.curve().get(i).cumulativeQuantity().compareTo(r.curve().get(i - 1).cumulativeQuantity()) < 0);
        }
        DemandElasticityAnalyzer.Clearing c = r.clearing();
        // 300 + 400 = 700 above 100.00; 300 more needed out of 600 bid at 100.00
        assertEquals(0, new BigDecimal("100.00").compareTo(c.clearingPrice()));
        assertEquals(0, new BigDecimal("0.5").compareTo(c.marginalFillRatio()));
        assertEquals(0, new BigDecimal("1.9").compareTo(c.bidToCover()));
        assertTrue(c.fullySubscribed());
    }

    @Test
    void undersubscribedIssueAllotsEverything() {
        DemandElasticityAnalyzer.Result r = DemandElasticityAnalyzer.analyze(
                List.of(bid("101", "10"), bid("100", "20"), bid("99", "30")), new BigDecimal("1000"), null, null);
        assertFalse(r.clearing().fullySubscribed());
        assertEquals(0, new BigDecimal("99").compareTo(r.clearing().clearingPrice()));
    }

    @Test
    void linksDemandElasticityToBondDuration() {
        List<DemandElasticityAnalyzer.Bid> bids = List.of(bid("101", "100"), bid("100", "200"), bid("99", "300"));
        DemandElasticityAnalyzer.Result r = DemandElasticityAnalyzer.analyze(bids, null, new BigDecimal("7.5"),
                new BigDecimal("0.05"));
        assertNotNull(r.yieldLink());
        // %dQ per +1bp = b * (-D) * 0.0001 * 100; demand falls when yield rises only if b > 0 ... here b < 0
        double expected = r.regression().elasticity() * -7.5 * 0.0001 * 100;
        assertEquals(expected, r.yieldLink().demandChangePctPerBp().doubleValue(), 1e-12);
    }

    @Test
    void studentTQuantilesMatchTables() {
        assertEquals(12.7062047, StudentT.quantile(0.975, 1), 1e-6);
        assertEquals(2.2281389, StudentT.quantile(0.975, 10), 1e-6);
        assertEquals(1.9599640, StudentT.quantile(0.975, 1e7), 1e-5);
        assertEquals(0.5, StudentT.cdf(0, 5), 1e-15);
    }

    @Test
    void rejectsInvalidBooks() {
        assertThrows(InvalidInputException.class, () -> DemandElasticityAnalyzer.analyze(List.of(), null, null, null));
        assertThrows(InvalidInputException.class, () -> DemandElasticityAnalyzer.analyze(
                List.of(bid("100", "10"), bid("100", "20")), null, null, null)); // one price level
        assertThrows(InvalidInputException.class, () -> DemandElasticityAnalyzer.analyze(
                List.of(bid("100", "10"), bid("-1", "20")), null, null, null));
        assertThrows(InvalidInputException.class, () -> DemandElasticityAnalyzer.analyze(
                List.of(bid("100", "10"), bid("99", "0")), null, null, null));
    }
}
