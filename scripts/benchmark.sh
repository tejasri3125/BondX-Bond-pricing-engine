#!/usr/bin/env bash
# Runs the benchmark harness (latency percentiles, thread scaling with 95% CI, determinism hash, ablation) and
# writes benchmarks/results/benchmark-<timestamp>.json, latest.json and latest.md.
# Optional overrides, e.g.:  ./scripts/benchmark.sh --bondx.benchmark.portfolio-size=1000 --bondx.benchmark.trials=3
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f target/bondx.jar ] || ./mvnw -B -q -DskipTests package
exec java -jar target/bondx.jar --bondx.mode=benchmark "$@"
