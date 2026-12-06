package com.bondx.invariants;

import com.bondx.api.dto.PriceRequest;
import com.bondx.batch.BatchCsv;
import com.bondx.batch.BatchPricingService;
import com.bondx.batch.PricingExecutor;
import com.bondx.benchmark.BenchmarkService;
import com.bondx.engine.pricing.PricingResult.PricingMode;
import com.bondx.marketdata.TreasuryCurveRepository;
import com.bondx.service.PricingService;
import com.bondx.verification.RandomBondGenerator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Determinism under concurrency: the same batch priced sequentially and on 2, 8 and 32 threads (oversubscribed),
 * repeatedly, must give bit-identical rows (record equality uses BigDecimal.equals, which also compares scale).
 */
class ConcurrencyDeterminismTest {

    private static ExecutorService pool;
    private static BatchPricingService batch;

    @BeforeAll
    static void setUp() {
        pool = Executors.newFixedThreadPool(32);
        batch = new BatchPricingService(new PricingService(TreasuryCurveRepository.loadDefault()), new PricingExecutor(4));
    }

    @AfterAll
    static void tearDown() {
        pool.shutdownNow();
    }

    static List<BatchCsv.Item> portfolio(int n) {
        RandomBondGenerator gen = new RandomBondGenerator(99L);
        LocalDate curveDate = LocalDate.of(2026, 12, 3);
        List<BatchCsv.Item> items = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            RandomBondGenerator.Case c = gen.next();
            PricingMode mode = PricingMode.values()[i % 3];
            boolean curveOk = !c.termSheet().datedDate().isAfter(curveDate) && c.termSheet().maturityDate().isAfter(curveDate);
            if (mode == PricingMode.CURVE && !curveOk) {
                mode = PricingMode.YIELD;
            }
            PriceRequest req = switch (mode) {
                case YIELD -> new PriceRequest(BenchmarkService.toDto(c.termSheet()), c.settlement(), null, null, mode,
                        c.yield(), null, null, null, null, false);
                case PRICE -> new PriceRequest(BenchmarkService.toDto(c.termSheet()), c.settlement(), null, null, mode,
                        null, new BigDecimal("97.5"), null, null, null, false);
                case CURVE -> new PriceRequest(BenchmarkService.toDto(c.termSheet()), curveDate, null, null, mode, null,
                        null, new PriceRequest.CurveSpec("TREASURY", curveDate, null, null), new BigDecimal("0.004"),
                        null, false);
            };
            items.add(new BatchCsv.Item(i + 1, c.termSheet().id(), req, null));
        }
        return items;
    }

    @Test
    void identicalResultsForAnyThreadCount() {
        List<BatchCsv.Item> items = portfolio(1_500);
        List<BatchPricingService.Row> reference = batch.price(items, null, 1).rows();
        for (int threads : new int[]{2, 8, 32}) {
            for (int repeat = 0; repeat < 3; repeat++) {
                List<BatchPricingService.Row> rows = batch.price(items, pool, threads).rows();
                assertEquals(reference.size(), rows.size());
                for (int i = 0; i < rows.size(); i++) {
                    assertEquals(reference.get(i), rows.get(i), "row " + i + " differs on " + threads + " threads");
                }
            }
        }
    }

    @Test
    void outputOrderMatchesInputOrder() {
        List<BatchCsv.Item> items = portfolio(300);
        List<BatchPricingService.Row> rows = batch.price(items, pool, 16).rows();
        for (int i = 0; i < items.size(); i++) {
            assertEquals(items.get(i).id(), rows.get(i).id());
            assertEquals(items.get(i).row(), rows.get(i).row());
        }
    }
}
