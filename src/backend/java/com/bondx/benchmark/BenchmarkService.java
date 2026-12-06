package com.bondx.benchmark;

import com.bondx.api.dto.PriceRequest;
import com.bondx.api.dto.TermSheetDto;
import com.bondx.batch.BatchCsv;
import com.bondx.batch.BatchPricingService;
import com.bondx.batch.PricingExecutor;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.demand.StudentT;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.BigMath;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondCashFlows;
import com.bondx.engine.pricing.BondPricer;
import com.bondx.engine.pricing.CashFlow;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.pricing.PricingResult.PricingMode;
import com.bondx.engine.pricing.YieldPricer;
import com.bondx.marketdata.TreasuryCurveRepository;
import com.bondx.verification.RandomBondGenerator;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Measured (never estimated) performance benchmark of the pricing engine.
 *
 * <ol>
 *   <li><b>Latency</b>: single-threaded, per-call {@code System.nanoTime()} for three workloads (yield -> price,
 *       price -> yield with Newton solve, curve -> price with z-spread), after a JIT warm-up pass. Reports
 *       p50/p90/p99/p99.9/max/mean.</li>
 *   <li><b>Throughput scaling</b>: the same mixed batch priced with 1, 2, 4, ... threads; {@code trials} timed runs
 *       per thread count after a warm-up run. Reports mean, sample standard deviation and a 95% confidence
 *       interval (Student t, n-1 df), speed-up versus 1 thread and parallel efficiency.</li>
 *   <li><b>Determinism under concurrency</b>: SHA-256 of all outputs per thread count; all hashes must be equal.</li>
 *   <li><b>Optimisation ablation</b>: the engine's incremental discount-factor recurrence versus a naive pricer
 *       that evaluates one fractional power per cash flow, on identical bonds, with result equality checked.</li>
 * </ol>
 * Limitations (stated in the report): this is a custom harness, not JMH; dead-code elimination is prevented by
 * consuming every result, and JIT warm-up is handled by explicit warm-up passes.
 */
@Service
public class BenchmarkService {

    public static final long SEED = 20261206L;

    public record Config(int portfolioSize, int trials, int warmupPasses, List<Integer> threadCounts) {
    }

    public record Latency(String workload, int samples, double p50Micros, double p90Micros, double p99Micros,
                          double p999Micros, double maxMicros, double meanMicros) {
    }

    public record Scaling(int threads, int trials, double meanOpsPerSec, double stdDevOpsPerSec, double ci95Low,
                          double ci95High, double speedup, double efficiency, double[] trialOpsPerSec,
                          String resultHash) {
    }

    public record Ablation(int bonds, int flowsTotal, double naiveMicrosPerBond, double optimizedMicrosPerBond,
                           double speedup, boolean resultsAgree, String maxAbsDifference) {
    }

    public record Environment(String javaVersion, String jvm, String os, String arch, int availableProcessors,
                              long maxHeapMb, String timestampUtc, long seed) {
    }

    public record Report(Config config, Environment environment, List<Latency> latency, List<Scaling> scaling,
                         boolean deterministicAcrossThreadCounts, Ablation ablation, int batchErrors,
                         long totalMillis, String methodology) {
    }

    private final BatchPricingService batch;
    private final TreasuryCurveRepository curves;
    private final AtomicReference<Report> latest = new AtomicReference<>();

    public BenchmarkService(BatchPricingService batch, TreasuryCurveRepository curves) {
        this.batch = batch;
        this.curves = curves;
    }

    public Report latest() {
        return latest.get();
    }

    public static Config defaults() {
        return new Config(2_000, 5, 1, defaultThreadCounts());
    }

    public static List<Integer> defaultThreadCounts() {
        int cores = Runtime.getRuntime().availableProcessors();
        TreeSet<Integer> t = new TreeSet<>();
        for (int i = 1; i <= cores; i *= 2) {
            t.add(i);
        }
        t.add(cores);
        return List.copyOf(t);
    }

    public synchronized Report run(Config requested) {
        Config cfg = sanitize(requested);
        long start = System.nanoTime();
        LocalDate curveDate = curves.latestDate();
        List<RandomBondGenerator.Case> cases = new ArrayList<>();
        RandomBondGenerator gen = new RandomBondGenerator(SEED);
        for (int i = 0; i < cfg.portfolioSize(); i++) {
            cases.add(gen.next());
        }

        // Build the three workloads (setup cost is excluded from all timings).
        List<BatchCsv.Item> yieldItems = new ArrayList<>();
        List<BatchCsv.Item> priceItems = new ArrayList<>();
        List<BatchCsv.Item> curveItems = new ArrayList<>();
        for (RandomBondGenerator.Case c : cases) {
            TermSheetDto dto = toDto(c.termSheet());
            yieldItems.add(item(c, new PriceRequest(dto, c.settlement(), null, null, PricingMode.YIELD, c.yield(),
                    null, null, null, null, false)));
            PricingResult base = BondPricer.priceFromYield(c.termSheet(), c.settlement(), c.yield());
            priceItems.add(item(c, new PriceRequest(dto, c.settlement(), null, null, PricingMode.PRICE, null,
                    base.cleanPrice(), null, null, null, false)));
            if (!c.termSheet().datedDate().isAfter(curveDate) && c.termSheet().maturityDate().isAfter(curveDate)) {
                curveItems.add(item(c, new PriceRequest(dto, curveDate, null, null, PricingMode.CURVE, null, null,
                        new PriceRequest.CurveSpec("TREASURY", curveDate, null, null), BigDecimal.ZERO, null, false)));
            }
        }
        curves.curve(curveDate); // bootstrap once, outside timing

        List<Latency> latency = List.of(
                latency("YIELD_TO_PRICE", yieldItems, cfg.warmupPasses()),
                latency("PRICE_TO_YIELD", priceItems, cfg.warmupPasses()),
                latency("CURVE_TO_PRICE", curveItems, cfg.warmupPasses()));

        // Mixed workload for throughput: interleave the three request types.
        List<BatchCsv.Item> mixed = new ArrayList<>();
        for (int i = 0; i < yieldItems.size(); i++) {
            mixed.add(switch (i % 3) {
                case 0 -> yieldItems.get(i);
                case 1 -> priceItems.get(i);
                default -> curveItems.isEmpty() ? yieldItems.get(i) : curveItems.get(i % curveItems.size());
            });
        }
        List<Scaling> scaling = new ArrayList<>();
        double base = 0;
        int errors = 0;
        String firstHash = null;
        boolean deterministic = true;
        for (int threads : cfg.threadCounts()) {
            ExecutorService pool = Executors.newFixedThreadPool(threads, PricingExecutor.namedDaemonThreads("bench"));
            try {
                for (int w = 0; w < cfg.warmupPasses(); w++) {
                    batch.price(mixed, pool, threads);
                }
                double[] tput = new double[cfg.trials()];
                String hash = null;
                for (int t = 0; t < cfg.trials(); t++) {
                    long t0 = System.nanoTime();
                    BatchPricingService.Result r = batch.price(mixed, pool, threads);
                    long ns = System.nanoTime() - t0;
                    tput[t] = mixed.size() * 1e9 / ns;
                    String h = hash(r.rows());
                    if (hash == null) {
                        hash = h;
                        errors = Math.max(errors, r.summary().failed());
                    } else if (!hash.equals(h)) {
                        deterministic = false;
                    }
                }
                if (firstHash == null) {
                    firstHash = hash;
                } else if (!firstHash.equals(hash)) {
                    deterministic = false;
                }
                double mean = Arrays.stream(tput).average().orElse(0);
                double sd = stdDev(tput, mean);
                double half = tput.length > 1
                        ? StudentT.quantile(0.975, tput.length - 1) * sd / Math.sqrt(tput.length) : 0;
                if (threads == cfg.threadCounts().get(0)) {
                    base = mean / threads; // per-thread baseline (threads is 1 by default)
                }
                double speedup = base > 0 ? mean / base : 0;
                scaling.add(new Scaling(threads, tput.length, mean, sd, mean - half, mean + half, speedup,
                        speedup / threads, tput, hash));
            } finally {
                pool.shutdownNow();
            }
        }
        Ablation ablation = ablation(cases);
        Report report = new Report(cfg, environment(), latency, scaling, deterministic, ablation, errors,
                (System.nanoTime() - start) / 1_000_000,
                "Custom harness (not JMH). Synthetic portfolio from RandomBondGenerator(seed " + SEED
                        + "): all conventions, tenors up to 40y. Curve workload uses the real Treasury par curve of "
                        + curveDate + ". Warm-up passes precede every timed run; every result is consumed.");
        latest.set(report);
        return report;
    }

    private Latency latency(String name, List<BatchCsv.Item> items, int warmup) {
        if (items.isEmpty()) {
            return new Latency(name, 0, 0, 0, 0, 0, 0, 0);
        }
        BatchPricingService one = batch;
        for (int w = 0; w < warmup; w++) {
            one.price(items, null, 1);
        }
        long[] ns = new long[items.size()];
        long sink = 0;
        for (int i = 0; i < items.size(); i++) {
            List<BatchCsv.Item> single = List.of(items.get(i));
            long t0 = System.nanoTime();
            BatchPricingService.Result r = one.price(single, null, 1);
            ns[i] = System.nanoTime() - t0;
            sink += r.rows().get(0).status().length();
        }
        if (sink == 42) {
            System.out.print(""); // consume results so the JIT cannot discard the work
        }
        Arrays.sort(ns);
        double mean = Arrays.stream(ns).average().orElse(0) / 1_000.0;
        return new Latency(name, ns.length, pct(ns, 0.50), pct(ns, 0.90), pct(ns, 0.99), pct(ns, 0.999),
                ns[ns.length - 1] / 1_000.0, mean);
    }

    /** Naive pricer: one fractional power per cash flow (what the incremental recurrence avoids). */
    static BigDecimal naiveDirty(BondCashFlows cf, BigDecimal y) {
        BigDecimal f = cf.termSheet().frequency().perYearDecimal();
        BigDecimal base = BigDecimal.ONE.add(y.divide(f, Precision.MC), Precision.MC);
        BigDecimal p = BigDecimal.ZERO;
        for (CashFlow flow : cf.flows()) {
            p = p.add(flow.amountPer100().multiply(BigMath.pow(base, flow.periods().negate()), Precision.MC),
                    Precision.MC);
        }
        return p;
    }

    private Ablation ablation(List<RandomBondGenerator.Case> cases) {
        List<BondCashFlows> flows = new ArrayList<>();
        List<BigDecimal> yields = new ArrayList<>();
        for (RandomBondGenerator.Case c : cases) {
            if (c.termSheet().yieldConvention() != YieldConvention.COMPOUNDED) {
                continue; // identical formula only for the always-compounded convention
            }
            flows.add(BondPricer.analyze(c.termSheet(), c.settlement()));
            yields.add(c.yield());
        }
        if (flows.isEmpty()) {
            return new Ablation(0, 0, 0, 0, 0, true, "0");
        }
        int totalFlows = flows.stream().mapToInt(f -> f.flows().size()).sum();
        BigDecimal maxDiff = BigDecimal.ZERO;
        for (int i = 0; i < flows.size(); i++) { // warm-up + correctness
            BigDecimal a = naiveDirty(flows.get(i), yields.get(i));
            BigDecimal b = YieldPricer.evaluate(flows.get(i), yields.get(i)).dirtyPrice();
            maxDiff = maxDiff.max(a.subtract(b).abs());
        }
        long t0 = System.nanoTime();
        BigDecimal sink = BigDecimal.ZERO;
        for (int i = 0; i < flows.size(); i++) {
            sink = sink.add(naiveDirty(flows.get(i), yields.get(i)));
        }
        long naive = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int i = 0; i < flows.size(); i++) {
            sink = sink.add(YieldPricer.evaluate(flows.get(i), yields.get(i)).dirtyPrice());
        }
        long optimized = System.nanoTime() - t0;
        if (sink.signum() < 0) {
            System.out.print("");
        }
        double n = flows.size();
        return new Ablation(flows.size(), totalFlows, naive / 1_000.0 / n, optimized / 1_000.0 / n,
                (double) naive / optimized, maxDiff.compareTo(new BigDecimal("1e-24")) <= 0,
                maxDiff.round(new java.math.MathContext(3)).toString());
    }

    private static double pct(long[] sortedNs, double q) {
        int idx = (int) Math.ceil(q * sortedNs.length) - 1;
        return sortedNs[Math.max(0, Math.min(sortedNs.length - 1, idx))] / 1_000.0;
    }

    private static double stdDev(double[] v, double mean) {
        if (v.length < 2) {
            return 0;
        }
        double s = 0;
        for (double x : v) {
            s += (x - mean) * (x - mean);
        }
        return Math.sqrt(s / (v.length - 1));
    }

    static String hash(List<BatchPricingService.Row> rows) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (BatchPricingService.Row r : rows) {
                md.update((r.id() + '|' + r.status() + '|' + r.dirtyPrice() + '|' + r.yield() + '|'
                        + r.modifiedDuration() + '\n').getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(md.digest()).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BatchCsv.Item item(RandomBondGenerator.Case c, PriceRequest req) {
        return new BatchCsv.Item(c.index() + 1, c.termSheet().id(), req, null);
    }

    public static TermSheetDto toDto(TermSheet t) {
        return new TermSheetDto(t.id(), t.bondType(), t.faceValue(), t.couponRate(), t.frequency(), t.dayCount(),
                t.datedDate(), t.maturityDate(), t.firstCouponDate(), t.penultimateCouponDate(), t.stubType(),
                t.endOfMonth(), t.businessDayConvention(), t.holidays(), t.exCouponDays(), t.redemptionPct(),
                t.yieldConvention());
    }

    static Environment environment() {
        Runtime rt = Runtime.getRuntime();
        return new Environment(System.getProperty("java.version"), System.getProperty("java.vm.name"),
                System.getProperty("os.name") + " " + System.getProperty("os.version"), System.getProperty("os.arch"),
                rt.availableProcessors(), rt.maxMemory() / (1024 * 1024), Instant.now().toString(), SEED);
    }

    static Config sanitize(Config c) {
        Config d = defaults();
        if (c == null) {
            return d;
        }
        int size = c.portfolioSize() <= 0 ? d.portfolioSize() : c.portfolioSize();
        int trials = c.trials() <= 0 ? d.trials() : c.trials();
        int warm = c.warmupPasses() < 0 ? d.warmupPasses() : c.warmupPasses();
        List<Integer> threads = c.threadCounts() == null || c.threadCounts().isEmpty()
                ? d.threadCounts() : c.threadCounts();
        if (size > 20_000 || trials > 20 || warm > 5) {
            throw new InvalidInputException("config", "portfolioSize <= 20000, trials <= 20, warmupPasses <= 5");
        }
        if (threads.stream().anyMatch(t -> t == null || t < 1 || t > 256)) {
            throw new InvalidInputException("threadCounts", "each thread count must be in [1, 256]");
        }
        return new Config(size, trials, warm, threads.stream().distinct().sorted().toList());
    }
}
