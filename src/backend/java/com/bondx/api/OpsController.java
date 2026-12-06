package com.bondx.api;

import com.bondx.benchmark.BenchmarkService;
import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.schedule.Frequency;
import com.bondx.engine.schedule.StubType;
import com.bondx.service.EvaluationService;
import com.bondx.verification.InvariantChecker;
import com.bondx.verification.TreasuryParity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Benchmarks, verification, reference data and system information. */
@RestController
@RequestMapping("/api/v1")
public class OpsController {

    public record InvariantRequest(Long seed, Integer count) {
    }

    public record SystemInfo(String version, String javaVersion, int processors, long maxHeapMb, int pricingThreads,
                             EvaluationService.Report startupEvaluation) {
    }

    private final BenchmarkService benchmark;
    private final EvaluationService evaluation;
    private final int pricingThreads;
    private final ObjectMapper mapper;
    private final Path benchmarkDir;
    private static final Logger log = LoggerFactory.getLogger(OpsController.class);
    private final Supplier<TreasuryParity.Report> parity = memoize(TreasuryParity::run);

    public OpsController(BenchmarkService benchmark, EvaluationService evaluation,
                         com.bondx.batch.PricingExecutor executor, ObjectMapper mapper,
                         @Value("${bondx.benchmark-dir:benchmarks/results}") String benchmarkDir) {
        this.mapper = mapper;
        this.benchmarkDir = Path.of(benchmarkDir);
        this.benchmark = benchmark;
        this.evaluation = evaluation;
        this.pricingThreads = executor.threads();
    }

    @PostMapping("/benchmark/run")
    public BenchmarkService.Report runBenchmark(@RequestBody(required = false) BenchmarkService.Config config) {
        return benchmark.run(config);
    }

    /** The latest benchmark run by this server process (204 if none since startup). */
    @GetMapping("/benchmark/latest")
    public ResponseEntity<BenchmarkService.Report> latestBenchmark() {
        BenchmarkService.Report r = benchmark.latest();
        return r == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(r);
    }

    /**
     * The recorded command-line benchmark (benchmarks/results/latest.json) shipped with the build, 204 if absent.
     * Served separately from /benchmark/latest so the UI can label it as a recorded run on another machine.
     */
    @GetMapping("/benchmark/recorded")
    public ResponseEntity<BenchmarkService.Report> recordedBenchmark() {
        BenchmarkService.Report r = lastCommandLineRun();
        return r == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(r);
    }

    private BenchmarkService.Report lastCommandLineRun() {
        Path file = benchmarkDir.resolve("latest.json");
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return mapper.readValue(file.toFile(), BenchmarkService.Report.class);
        } catch (IOException e) {
            log.warn("ignoring unreadable benchmark file {}: {}", file, e.getMessage());
            return null;
        }
    }

    /** Parity with published Treasury auction results. Deterministic, so computed once and cached. */
    @GetMapping("/verification/treasury")
    public TreasuryParity.Report treasury() {
        return parity.get();
    }

    @PostMapping("/verification/invariants")
    public InvariantChecker.Report invariants(@RequestBody(required = false) InvariantRequest req) {
        long seed = req == null || req.seed() == null ? EvaluationService.INVARIANT_SEED : req.seed();
        int count = req == null || req.count() == null ? 500 : req.count();
        if (count < 1 || count > 5_000) {
            throw new InvalidInputException("count", "must be between 1 and 5000");
        }
        return InvariantChecker.run(seed, count);
    }

    @GetMapping("/system/info")
    public SystemInfo info() {
        Runtime rt = Runtime.getRuntime();
        return new SystemInfo("1.0.0", System.getProperty("java.version"), rt.availableProcessors(),
                rt.maxMemory() / (1024 * 1024), pricingThreads, evaluation.latest());
    }

    @GetMapping("/reference/conventions")
    public Map<String, List<String>> conventions() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("bondType", names(BondType.values()));
        m.put("frequency", names(Frequency.values()));
        m.put("dayCount", names(DayCountConvention.values()));
        m.put("businessDayConvention", names(BusinessDayConvention.values()));
        m.put("stubType", names(StubType.values()));
        m.put("yieldConvention", names(YieldConvention.values()));
        return m;
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    private static <T> Supplier<T> memoize(Supplier<T> s) {
        return new Supplier<>() {
            private volatile T value;

            @Override
            public T get() {
                T v = value;
                if (v == null) {
                    synchronized (this) {
                        v = value;
                        if (v == null) {
                            v = s.get();
                            value = v;
                        }
                    }
                }
                return v;
            }
        };
    }
}
