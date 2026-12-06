#!/usr/bin/env bash
# One-command local run (no Docker): builds the UI and the jar, then starts BondX.
#   ./scripts/run.sh            -> serve: UI + API on http://localhost:8080, evaluation report printed at startup
#   ./scripts/run.sh evaluate   -> one-shot evaluation on bundled sample data, writes out/, exits 0 (PASS) / 1 (FAIL)
#   ./scripts/run.sh benchmark  -> full benchmark, writes benchmarks/results/
# Requires JDK 21 and Node 20+ on PATH. Maven is fetched by the pinned wrapper (./mvnw).
set -euo pipefail
cd "$(dirname "$0")/.."
MODE="${1:-serve}"

if [ ! -f src/frontend/dist/index.html ] || [ -n "${REBUILD_UI:-}" ]; then
  echo "==> Building frontend"
  (cd src/frontend && npm ci --no-audit --no-fund && npm run build)
fi

echo "==> Building backend (tests skipped; run ./scripts/test.sh for the suite)"
./mvnw -B -q -DskipTests package

echo "==> Starting BondX in '$MODE' mode"
exec java -jar target/bondx.jar "--bondx.mode=$MODE"
