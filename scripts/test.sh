#!/usr/bin/env bash
# Full test suite: frontend unit tests (Vitest) + backend JUnit 5 (unit, reference, Treasury parity, invariants,
# concurrency determinism, adversarial, API integration).
set -euo pipefail
cd "$(dirname "$0")/.."
(cd src/frontend && npm ci --no-audit --no-fund && npm test)
./mvnw -B test
