package com.bondx.batch;

import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.error.PricingException;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.pricing.PricingResult.PricingMode;
import com.bondx.service.PricingService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * High-throughput batch pricing.
 *
 * <h2>Concurrency model</h2>
 * <ul>
 *   <li>Pricing is CPU-bound, so work runs on a <b>fixed pool of platform threads sized to the CPU count</b>.
 *       Virtual threads would add scheduling overhead without benefit: there is no blocking I/O to hide.</li>
 *   <li>The input is split into contiguous index ranges (~8 chunks per thread for load balancing, since bond
 *       pricing cost varies with tenor). Each task writes only its own slots of a pre-sized result array, so there
 *       is no shared mutable state, no locking and no contention. {@code Future.get()} provides the
 *       happens-before edge that publishes the results to the caller.</li>
 *   <li>Output order equals input order regardless of scheduling. Because the engine is a pure function over
 *       immutable inputs, the result is bit-identical for any thread count (verified by a test that compares
 *       1-thread and N-thread runs with {@code BigDecimal.equals}).</li>
 *   <li>Failure isolation: a row that throws becomes an ERROR row; the rest of the batch completes.</li>
 * </ul>
 */
@Service
public class BatchPricingService {

    public record Row(int row, String id, String status, PricingMode mode, LocalDate settlementDate,
                      BigDecimal cleanPrice, BigDecimal dirtyPrice, BigDecimal accruedInterest, BigDecimal yield,
                      BigDecimal zSpread, BigDecimal macaulayDuration, BigDecimal modifiedDuration,
                      BigDecimal convexity, BigDecimal dv01Per100, BigDecimal settlementAmount, String error) {

        static Row error(BatchCsv.Item item, String message) {
            return new Row(item.row(), item.id(), "ERROR", item.request() == null ? null : item.request().mode(),
                    null, null, null, null, null, null, null, null, null, null, null, message);
        }
    }

    public record Summary(int rows, int succeeded, int failed, long elapsedMicros, double throughputPerSecond,
                          int threads) {
    }

    public record Result(Summary summary, List<Row> rows) {
    }

    private final PricingService pricing;
    private final ExecutorService executor;
    private final int threads;

    public BatchPricingService(PricingService pricing, PricingExecutor executor) {
        this.pricing = pricing;
        this.executor = executor.service();
        this.threads = executor.threads();
    }

    public Result price(List<BatchCsv.Item> items) {
        return price(items, executor, threads);
    }

    public Result price(List<BatchCsv.Item> items, ExecutorService pool, int parallelism) {
        if (items.size() > BatchCsv.MAX_ROWS) {
            throw new InvalidInputException("rows", "at most " + BatchCsv.MAX_ROWS + " rows per batch");
        }
        long t0 = System.nanoTime();
        Row[] out = new Row[items.size()];
        if (parallelism <= 1 || items.size() < 2) {
            for (int i = 0; i < items.size(); i++) {
                out[i] = priceOne(items.get(i));
            }
        } else {
            int chunk = Math.max(1, items.size() / (parallelism * 8));
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int start = 0; start < items.size(); start += chunk) {
                final int s = start;
                final int e = Math.min(items.size(), start + chunk);
                tasks.add(() -> {
                    for (int i = s; i < e; i++) {
                        out[i] = priceOne(items.get(i));
                    }
                    return null;
                });
            }
            try {
                for (Future<Void> f : pool.invokeAll(tasks)) {
                    f.get();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("batch interrupted", e);
            } catch (ExecutionException e) {
                throw new IllegalStateException("batch task failed", e.getCause());
            }
        }
        long micros = Math.max(1, (System.nanoTime() - t0) / 1_000);
        List<Row> rows = List.of(out);
        int ok = (int) rows.stream().filter(r -> "OK".equals(r.status())).count();
        double tput = items.size() * 1_000_000.0 / micros;
        return new Result(new Summary(items.size(), ok, items.size() - ok, micros, tput, Math.max(1, parallelism)),
                rows);
    }

    Row priceOne(BatchCsv.Item item) {
        if (item.parseError() != null) {
            return Row.error(item, item.parseError());
        }
        try {
            PricingResult r = pricing.priceRaw(item.request()).result();
            BigDecimal p = r.dirtyPrice();
            BigDecimal modDur = r.evaluation().dPdy().negate().divide(p, Precision.MC);
            BigDecimal conv = r.evaluation().d2Pdy2().divide(p, Precision.MC);
            BigDecimal dv01 = modDur.multiply(p, Precision.MC).multiply(Precision.BASIS_POINT, Precision.MC);
            BigDecimal face = r.cashFlows().termSheet().faceValue();
            BigDecimal settle = r.dirtyPrice().multiply(face, Precision.MC).divide(Precision.HUNDRED, Precision.MC);
            return new Row(item.row(), item.id(), "OK", r.mode(), r.cashFlows().settlement(),
                    Precision.displayedClean(r.dirtyPrice(), r.accrued()), Precision.price(r.dirtyPrice()),
                    Precision.price(r.accrued()), Precision.yield(r.yield()),
                    r.zSpread() == null ? null : Precision.yield(r.zSpread()),
                    Precision.risk(r.evaluation().macaulayYears()), Precision.risk(modDur), Precision.risk(conv),
                    Precision.risk(dv01), Precision.amount(settle), null);
        } catch (InvalidInputException | PricingException e) {
            return Row.error(item, e.getMessage());
        } catch (RuntimeException e) {
            return Row.error(item, "internal error: " + e.getClass().getSimpleName());
        }
    }

    public int threads() {
        return threads;
    }
}
