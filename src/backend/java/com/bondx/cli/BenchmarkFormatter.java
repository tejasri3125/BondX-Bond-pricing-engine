package com.bondx.cli;

import com.bondx.benchmark.BenchmarkService;

import java.util.Locale;

/** Renders a benchmark report as Markdown (written to benchmarks/results/latest.md). */
public final class BenchmarkFormatter {

    private BenchmarkFormatter() {
    }

    public static String markdown(BenchmarkService.Report r) {
        StringBuilder sb = new StringBuilder();
        BenchmarkService.Environment e = r.environment();
        sb.append("# BondX benchmark results\n\n");
        sb.append(String.format(Locale.ROOT, "- Run: %s, Java %s (%s), %s %s, %d logical CPUs, max heap %d MB%n",
                e.timestampUtc(), e.javaVersion(), e.jvm(), e.os(), e.arch(), e.availableProcessors(), e.maxHeapMb()));
        sb.append(String.format(Locale.ROOT, "- Portfolio: %d synthetic bonds (seed %d), %d timed trials per thread"
                        + " count, %d warm-up pass(es); total wall time %d ms%n",
                r.config().portfolioSize(), e.seed(), r.config().trials(), r.config().warmupPasses(), r.totalMillis()));
        sb.append("- ").append(r.methodology()).append("\n\n");
        sb.append("## Single-call latency (1 thread, microseconds)\n\n");
        sb.append("| workload | samples | p50 | p90 | p99 | p99.9 | max | mean |\n|---|---:|---:|---:|---:|---:|---:|---:|\n");
        for (BenchmarkService.Latency l : r.latency()) {
            sb.append(String.format(Locale.ROOT, "| %s | %d | %.1f | %.1f | %.1f | %.1f | %.1f | %.1f |%n", l.workload(),
                    l.samples(), l.p50Micros(), l.p90Micros(), l.p99Micros(), l.p999Micros(), l.maxMicros(),
                    l.meanMicros()));
        }
        sb.append("\n## Batch throughput scaling (mixed workload)\n\n");
        sb.append("| threads | mean bonds/s | std dev | 95% CI | speed-up | efficiency | result hash |\n"
                + "|---:|---:|---:|---|---:|---:|---|\n");
        for (BenchmarkService.Scaling s : r.scaling()) {
            sb.append(String.format(Locale.ROOT, "| %d | %.0f | %.0f | [%.0f, %.0f] | %.2fx | %.0f%% | `%s` |%n",
                    s.threads(), s.meanOpsPerSec(), s.stdDevOpsPerSec(), s.ci95Low(), s.ci95High(), s.speedup(),
                    s.efficiency() * 100, s.resultHash()));
        }
        sb.append(String.format(Locale.ROOT, "%nDeterministic across thread counts (identical SHA-256): **%s**; "
                + "batch rows in error: %d%n", r.deterministicAcrossThreadCounts(), r.batchErrors()));
        BenchmarkService.Ablation a = r.ablation();
        sb.append("\n## Optimisation ablation: incremental discount factors vs one power per cash flow\n\n");
        sb.append(String.format(Locale.ROOT, "| bonds | cash flows | naive us/bond | optimised us/bond | speed-up |"
                        + " results agree (max abs diff) |%n|---:|---:|---:|---:|---:|---|%n"
                        + "| %d | %d | %.1f | %.1f | %.1fx | %s (%s) |%n",
                a.bonds(), a.flowsTotal(), a.naiveMicrosPerBond(), a.optimizedMicrosPerBond(), a.speedup(),
                a.resultsAgree(), a.maxAbsDifference()));
        return sb.toString();
    }
}
