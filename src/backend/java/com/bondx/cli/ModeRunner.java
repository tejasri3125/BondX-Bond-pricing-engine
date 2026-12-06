package com.bondx.cli;

import com.bondx.batch.BatchCsv;
import com.bondx.batch.BatchPricingService;
import com.bondx.benchmark.BenchmarkService;
import com.bondx.service.EvaluationService;
import com.bondx.verification.InvariantChecker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Executes the selected {@code bondx.mode} after the context starts:
 * {@code evaluate} and {@code benchmark} run, write their output files and exit; {@code serve} runs the evaluation
 * once in the background (logged and exposed at {@code /api/v1/system/info}) and keeps serving.
 */
@Component
public class ModeRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ModeRunner.class);

    private final EvaluationService evaluation;
    private final BenchmarkService benchmark;
    private final ConfigurableApplicationContext context;
    private final ObjectMapper mapper;
    private final String mode;
    private final Path outputDir;
    private final Path benchmarkDir;
    private final int benchmarkPortfolioSize;
    private final int benchmarkTrials;

    public ModeRunner(EvaluationService evaluation, BenchmarkService benchmark, ConfigurableApplicationContext context,
                      ObjectMapper mapper, @Value("${bondx.mode:serve}") String mode,
                      @Value("${bondx.output-dir:out}") String outputDir,
                      @Value("${bondx.benchmark-dir:benchmarks/results}") String benchmarkDir,
                      @Value("${bondx.benchmark.portfolio-size:0}") int benchmarkPortfolioSize,
                      @Value("${bondx.benchmark.trials:0}") int benchmarkTrials) {
        this.evaluation = evaluation;
        this.benchmark = benchmark;
        this.context = context;
        this.mapper = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        this.mode = mode.toLowerCase(Locale.ROOT);
        this.outputDir = Path.of(outputDir);
        this.benchmarkDir = Path.of(benchmarkDir);
        this.benchmarkPortfolioSize = benchmarkPortfolioSize;
        this.benchmarkTrials = benchmarkTrials;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        switch (mode) {
            case "evaluate" -> exit(evaluate() ? 0 : 1);
            case "benchmark" -> {
                runBenchmark();
                exit(0);
            }
            case "test-context" -> log.info("test context: no startup work");
            default -> Thread.ofPlatform().daemon().name("startup-evaluation").start(() -> {
                try {
                    evaluate();
                } catch (Exception e) {
                    log.error("startup evaluation failed", e);
                }
            });
        }
    }

    boolean evaluate() throws IOException {
        EvaluationService.Report r = evaluation.run();
        Files.createDirectories(outputDir);
        Files.writeString(outputDir.resolve("evaluation_results.csv"), BatchCsv.write(r.portfolio().rows()),
                StandardCharsets.UTF_8);
        mapper.writeValue(outputDir.resolve("evaluation_report.json").toFile(), r);
        System.out.println(format(r));
        System.out.println("Wrote " + outputDir.toAbsolutePath().resolve("evaluation_results.csv"));
        System.out.println("Wrote " + outputDir.toAbsolutePath().resolve("evaluation_report.json"));
        return r.passed();
    }

    void runBenchmark() throws IOException {
        BenchmarkService.Config d = BenchmarkService.defaults();
        // 0 = use the default; overrides go through the same validation as the API (BenchmarkService.sanitize)
        BenchmarkService.Config cfg = new BenchmarkService.Config(
                benchmarkPortfolioSize > 0 ? benchmarkPortfolioSize : d.portfolioSize(),
                benchmarkTrials > 0 ? benchmarkTrials : d.trials(), d.warmupPasses(), d.threadCounts());
        BenchmarkService.Report r = benchmark.run(cfg);
        Files.createDirectories(benchmarkDir);
        String stamp = r.environment().timestampUtc().replace(":", "").replace("-", "").substring(0, 15);
        mapper.writeValue(benchmarkDir.resolve("benchmark-" + stamp + ".json").toFile(), r);
        mapper.writeValue(benchmarkDir.resolve("latest.json").toFile(), r);
        System.out.println(BenchmarkFormatter.markdown(r));
        Files.writeString(benchmarkDir.resolve("latest.md"), BenchmarkFormatter.markdown(r), StandardCharsets.UTF_8);
        System.out.println("Wrote " + benchmarkDir.toAbsolutePath().resolve("latest.json"));
    }

    private void exit(int code) {
        int status = SpringApplication.exit(context, () -> code);
        System.exit(status);
    }

    static String format(EvaluationService.Report r) {
        StringBuilder sb = new StringBuilder();
        String line = "=".repeat(118);
        sb.append('\n').append(line).append('\n')
                .append(" BondX evaluation on bundled sample data\n").append(line).append('\n');
        sb.append(String.format(" Market data : %d Treasury curve dates loaded (%d rows read, %d rejected); latest %s%n",
                r.marketData().rowsLoaded(), r.marketData().rowsRead(), r.marketData().errors().size(),
                r.latestCurveDate()));
        BatchPricingService.Summary s = r.portfolio().summary();
        sb.append(String.format(" Portfolio   : %d rows, %d priced, %d rejected, %.1f ms on %d threads%n",
                s.rows(), s.succeeded(), s.failed(), s.elapsedMicros() / 1000.0, s.threads()));
        sb.append(String.format("%n %-36s %-6s %-6s %12s %12s %10s %13s %9s %10s%n", "id", "status", "mode", "clean",
                "dirty", "accrued", "yield %", "mod dur", "convexity"));
        for (BatchPricingService.Row row : r.portfolio().rows()) {
            if ("OK".equals(row.status())) {
                sb.append(String.format(" %-36s %-6s %-6s %12s %12s %10s %13s %9s %10s%n", trim(row.id(), 36),
                        row.status(), row.mode(), row.cleanPrice().toPlainString(), row.dirtyPrice().toPlainString(),
                        row.accruedInterest().toPlainString(),
                        row.yield().movePointRight(2).setScale(6, java.math.RoundingMode.HALF_EVEN).toPlainString(),
                        row.modifiedDuration().setScale(4, java.math.RoundingMode.HALF_EVEN).toPlainString(),
                        row.convexity().setScale(3, java.math.RoundingMode.HALF_EVEN).toPlainString()));
            } else {
                sb.append(String.format(" %-36s %-6s %s%n", trim(row.id(), 36), row.status(), trim(row.error(), 72)));
            }
        }
        sb.append(String.format("%n Treasury parity : coupon price %d/%d, accrued %d/%d, bills %d/%d (published by"
                        + " TreasuryDirect)%n", r.parity().couponPriceMatches(), r.parity().couponCases(),
                r.parity().couponAccruedMatches(), r.parity().couponCases(), r.parity().billPriceMatches(),
                r.parity().billCases()));
        InvariantChecker.Report inv = r.invariants();
        sb.append(String.format(" Invariants      : %d checks on %d random bonds (seed %d), %d failures%n",
                inv.totalChecks(), inv.bonds(), inv.seed(), inv.failures().size()));
        sb.append(String.format(" Rejected rows   : %s%n", r.expectedFailuresOnly()
                ? "only the intentionally invalid BAD-* rows" : "UNEXPECTED rejections or acceptances"));
        sb.append(String.format(" RESULT          : %s in %d ms%n", r.passed() ? "PASS" : "FAIL", r.elapsedMillis()));
        sb.append(line);
        return sb.toString();
    }

    private static String trim(String s, int n) {
        if (s == null) {
            return "";
        }
        return s.length() <= n ? s : s.substring(0, n - 1) + "~";
    }
}
