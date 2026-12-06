# BondX benchmark results

- Run: 2026-12-06T05:58:25.883948200Z, Java 21.0.12.1 (OpenJDK 64-Bit Server VM), Windows 11 10.0 amd64, 8 logical CPUs, max heap 3904 MB
- Portfolio: 2000 synthetic bonds (seed 20261206), 5 timed trials per thread count, 1 warm-up pass(es); total wall time 112546 ms
- Custom harness (not JMH). Synthetic portfolio from RandomBondGenerator(seed 20261206): all conventions, tenors up to 40y. Curve workload uses the real Treasury par curve of 2026-12-03. Warm-up passes precede every timed run; every result is consumed.

## Single-call latency (1 thread, microseconds)

| workload | samples | p50 | p90 | p99 | p99.9 | max | mean |
|---|---:|---:|---:|---:|---:|---:|---:|
| YIELD_TO_PRICE | 2000 | 685.6 | 4295.4 | 14135.8 | 18825.1 | 60064.5 | 1661.7 |
| PRICE_TO_YIELD | 2000 | 1429.4 | 6970.8 | 21126.8 | 30450.8 | 41298.5 | 2824.7 |
| CURVE_TO_PRICE | 1200 | 2665.5 | 12661.5 | 29998.3 | 77329.2 | 99254.1 | 5090.1 |

## Batch throughput scaling (mixed workload)

| threads | mean bonds/s | std dev | 95% CI | speed-up | efficiency | result hash |
|---:|---:|---:|---|---:|---:|---|
| 1 | 337 | 5 | [332, 343] | 1.00x | 100% | `9bdd4c3ef8db1d0b` |
| 2 | 637 | 24 | [608, 666] | 1.89x | 94% | `9bdd4c3ef8db1d0b` |
| 4 | 958 | 154 | [766, 1149] | 2.84x | 71% | `9bdd4c3ef8db1d0b` |
| 8 | 1471 | 129 | [1310, 1631] | 4.36x | 55% | `9bdd4c3ef8db1d0b` |

Deterministic across thread counts (identical SHA-256): **true**; batch rows in error: 0

## Optimisation ablation: incremental discount factors vs one power per cash flow

| bonds | cash flows | naive us/bond | optimised us/bond | speed-up | results agree (max abs diff) |
|---:|---:|---:|---:|---:|---|
| 582 | 28146 | 1691.2 | 291.8 | 5.8x | true (8.2E-30) |
