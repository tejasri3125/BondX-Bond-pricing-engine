package com.bondx.service;

import com.bondx.batch.BatchCsv;
import com.bondx.batch.BatchPricingService;
import com.bondx.io.Csv;
import com.bondx.marketdata.TreasuryCurveRepository;
import com.bondx.verification.InvariantChecker;
import com.bondx.verification.TreasuryParity;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * End-to-end evaluation on the bundled sample data: what the one-command run executes.
 * <ol>
 *   <li>Market data: load the real Treasury par curves and report parse results.</li>
 *   <li>Batch pricing of {@code data/samples/sample_portfolio.csv} (real Treasuries off the real curve, convention
 *       showcase bonds, and deliberately invalid rows that must fail in isolation).</li>
 *   <li>External parity with every 2024-2026 Treasury auction.</li>
 *   <li>Randomised invariant verification.</li>
 * </ol>
 */
@Service
public class EvaluationService {

    public static final String SAMPLE_PORTFOLIO = "/data/samples/sample_portfolio.csv";
    public static final long INVARIANT_SEED = 20261206L;
    public static final int INVARIANT_BONDS = 2_000;

    public record Report(TreasuryCurveRepository.LoadReport marketData, String latestCurveDate,
                         BatchPricingService.Result portfolio, TreasuryParity.Report parity,
                         InvariantChecker.Report invariants, boolean expectedFailuresOnly, boolean passed,
                         long elapsedMillis) {
    }

    private final BatchPricingService batch;
    private final TreasuryCurveRepository curves;
    private final AtomicReference<Report> latest = new AtomicReference<>();

    public EvaluationService(BatchPricingService batch, TreasuryCurveRepository curves) {
        this.batch = batch;
        this.curves = curves;
    }

    public Report latest() {
        return latest.get();
    }

    public Report run() {
        long t0 = System.nanoTime();
        BatchPricingService.Result portfolio = batch.price(loadSamplePortfolio());
        // Rows whose id starts with BAD- are designed to be rejected; every other row must price.
        boolean expectedOnly = portfolio.rows().stream()
                .allMatch(r -> r.id().startsWith("BAD-") == "ERROR".equals(r.status()));
        TreasuryParity.Report parity = TreasuryParity.run();
        InvariantChecker.Report inv = InvariantChecker.run(INVARIANT_SEED, INVARIANT_BONDS);
        boolean passed = expectedOnly && parity.allMatch() && inv.passed();
        Report r = new Report(curves.loadReport(), curves.latestDate().toString(), portfolio, parity, inv,
                expectedOnly, passed, (System.nanoTime() - t0) / 1_000_000);
        latest.set(r);
        return r;
    }

    public static List<BatchCsv.Item> loadSamplePortfolio() {
        try (InputStream in = EvaluationService.class.getResourceAsStream(SAMPLE_PORTFOLIO)) {
            if (in == null) {
                throw new IllegalStateException("missing " + SAMPLE_PORTFOLIO);
            }
            return BatchCsv.parse(Csv.parse(in, BatchCsv.MAX_ROWS));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read sample portfolio", e);
        }
    }
}
