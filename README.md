# BondX: High-Precision Bond Pricing & Analytics Engine

A deterministic fixed-income pricing engine (Java 21, Spring Boot, `BigDecimal` decimal128) with a React +
TypeScript analytics front end. It prices fixed-rate and zero-coupon bonds from yield, from price, or off the
real U.S. Treasury curve, and computes duration, convexity, DV01, key-rate durations and demand elasticity. It
also prices portfolios concurrently, with bit-identical results at any thread count.

**Live demo:** https://bondx-bond-pricing-engine.onrender.com (Render free tier, built from this repository's
Dockerfile; the first request after idle takes 30–60 s while the service wakes up).

**Correctness evidence, all reproducible with one command:**
- **Treasury auctions:** all 249 note and bond auctions (2024–2026) reproduce the price Treasury published, to
  6 dp, and the accrued interest per 1,000. All 971 bill auctions reproduce their published price. Matches are
  exact, with no tolerance.
- **Invariants:** 9 property-based invariants over thousands of random bonds, run from any seed.
- **Reference values:** Excel `PRICE`, `YIELD`, `DURATION`, `MDURATION` and `ACCRINT`.

---

## 1. Run it

### Docker (one command)

```bash
docker build -t bondx . && docker run --rm -p 8080:8080 bondx
```

Then open http://localhost:8080. On startup the server runs the evaluation on the bundled sample data and
prints the report to the log (sample portfolio, Treasury parity, invariants); the Overview page shows the same
results.

To run the one-shot evaluation only (exits 0 on PASS, 1 on FAIL):

```bash
docker run --rm bondx --bondx.mode=evaluate
```

### Without Docker

You need JDK 21 and Node 20 or later. Maven is fetched by the pinned wrapper.

```bash
./scripts/run.sh             # build UI + jar, serve on :8080   (Windows: .\scripts\run.ps1)
./scripts/run.sh evaluate    # one-shot evaluation -> out/evaluation_results.csv, out/evaluation_report.json
./scripts/test.sh            # Vitest + full JUnit suite        (Windows: .\scripts\test.ps1)
./scripts/benchmark.sh       # benchmarks -> benchmarks/results/ (Windows: .\scripts\benchmark.ps1)
```

Measured on the development machine (Ryzen 5 7520U, 4 cores / 8 threads): `evaluate` takes under 30 s from
the built jar (23 s wall time in the final run), and a clean Maven build with the full JUnit suite takes about 1.5 min.

## 2. Repository layout

```
Dockerfile                 multi-stage: node (UI) -> maven (jar) -> JRE; images pinned by digest
pom.xml, mvnw, .mvn/       Maven build; wrapper pinned to 3.9.16 with SHA-256
src/backend/java/com/bondx/
  engine/                  pure pricing library (no Spring, no I/O)
    math/                  Precision (rounding policy), BigMath (ln/exp/pow in BigDecimal)
    daycount/ calendar/    6 day counts; business-day conventions, holiday calendars
    schedule/              coupon schedule generation (stubs, EOM, anchored roll)
    bond/                  TermSheet + validator (collects every violation)
    pricing/               cash flows, accrued, YieldPricer (price + analytic derivatives), YieldSolver
    curve/                 par bootstrap, log-linear DF curve, z-spread
    risk/                  duration, convexity, DV01, scenarios, key-rate durations
    demand/                demand curve, elasticity regression, auction clearing
  verification/            TreasuryParity, InvariantChecker, RandomBondGenerator
  marketdata/              Treasury par-curve repository
  batch/                   CSV batch parsing + concurrent pricing
  benchmark/               benchmark harness
  service/ api/ cli/       Spring services, REST controllers, run modes
src/frontend/              React 19 + TypeScript + Tailwind 4 + Recharts (Vite)
tests/java/                JUnit 5: unit, reference, parity, invariants, concurrency, adversarial, API
data/                      official Treasury data + labelled sample inputs (see data/README.md)
benchmarks/results/        benchmark output (JSON + Markdown)
scripts/                   run / test / benchmark (bash + PowerShell)
```

The engine package depends on nothing but the JDK. Spring only wires it to HTTP and the CLI, so every formula
can be unit-tested without a container.

## 3. Execution flow

```
term sheet + settlement ─► TermSheetValidator ─► ScheduleGenerator ─► CashFlowEngine
                                                        (periods)        (flows, accrued, t_k)
                                                                              │
          ┌───────────────────────────────┬───────────────────────────────────┤
     YIELD mode                      PRICE mode                         CURVE mode
  YieldPricer.evaluate(y)       YieldSolver (Newton,          CurveBootstrapper(par quotes) ─► YieldCurve
  price, dP/dy, d²P/dy²         bisection fallback)           CurvePricer: Σ CF·DF(t)·e^(−z·t)
          └───────────────────────────────┴───────────────────────────────────┤
                                                                              ▼
                     RiskCalculator (analytic + effective ±1bp, scenarios) · KeyRateAnalyzer
                                                                              ▼
                     rounding at the API boundary only (Precision) ─► JSON / CSV / UI
```

## 4. Numerical design

### Precision and rounding policy

| Stage | Rule |
|---|---|
| Internal arithmetic | `MathContext.DECIMAL128`: 34 significant digits, `HALF_EVEN`. `ln`/`exp`/`pow` run with 10 guard digits and round once. |
| Output | Prices 6 dp, cash amounts 2 dp, yields 10 dp, risk measures 6 dp, all `HALF_EVEN`. Values are serialized as JSON strings, so no binary floating point is used anywhere on the path. |
| Clean price | Displayed clean = round(dirty) − round(accrued), so **clean + accrued = dirty holds exactly in the output**, not just approximately. |
| Treasury parity | Treasury rounds price and accrued separately (inferred from the data, see §7). |

Rounding happens once, at the boundary. Intermediate values are never rounded to display precision.

### BigMath (exp, ln, fractional powers)

`BigDecimal` has no `exp` or `ln`, and a bond settling between coupon dates needs `(1+y/f)^(−t)` with
fractional `t`. Using `double` would cap precision at about 16 digits, so BigMath implements both functions:
- **`exp(x)`:** reduce `x = k·ln2 + j/64 + i/4096 + r`, where the last two subtractions are exact decimals and
  `|r| ≤ 1/8192`. Then `exp(x) = 2^k · E64[j] · E4096[i] · taylor(r)`, which needs about 11 terms.
- **`ln(x)`:** reduce `x = 2^k·m`, then `ln m = ln(c) + 2·atanh((m−c)/(m+c))` with `c = j/64` from a table,
  which needs about 10 terms.

The series multiply by precomputed `1/n!` and `1/n` instead of dividing. The reduction indices come from
`double` estimates; Java `double` arithmetic is deterministic, and any index gives the same mathematical
result, so outputs stay reproducible.

### Day counts and schedules

- **Day counts:** ACT/360, ACT/365F, ACT/ACT ISDA, ACT/ACT ICMA, 30/360 US (with the February end-of-month
  rules) and 30E/360. ICMA accrual is measured against the coupon period, using notional quasi-coupon dates
  for stub periods.
- **Schedules:** coupon dates are rolled from an anchor (`anchor ± k·m` months), never by repeated stepping,
  so month-end drift cannot accumulate. The anchor is maturity for backward generation and the dated date for
  forward generation.
- **Supported options:** EOM rule, short or long first or last stubs, explicit first and penultimate coupon
  dates, ex-coupon days, and business-day conventions (Following, Modified Following, Preceding, Modified
  Preceding, Unadjusted) against weekends plus user-supplied holidays. Accrual dates stay unadjusted; payment
  dates are adjusted.

### Price from yield

With `v = 1/(1+y/f)`, cash flows `CF_k` and `t_k` periods from settlement, five conventions are supported:

| Convention | Dirty price | Where it's used |
|---|---|---|
| `STREET` | `Σ CF_k·v^{t_k}`; simple interest if only the final flow remains | Excel `PRICE`/`YIELD` parity |
| `COMPOUNDED` | `Σ CF_k·v^{t_k}` throughout | ISMA/ICMA |
| `TREASURY` | `[Σ CF_k·v^{t_k−t_1}] / (1 + t_1·y/f)`: simple interest over the fractional first period | 31 CFR 356 App. B (Moosmüller) |
| `SIMPLE` | `R / (1 + y·τ)` | Money-market zero |
| `DISCOUNT` | `R·(1 − d·τ)` | T-bills |

- **Clean price:** clean = dirty − accrued.
- **Discount factors:** computed incrementally, with one fractional power for the first flow and one
  multiplication by `v` per regular period after that. The benchmark ablation measures this against one
  power per flow.
- **Derivatives:** `dP/dy` and `d²P/dy²` are analytic, including the Moosmüller quotient rule.

### Yield from price

Newton's method runs on the analytic derivative, starting from the standard approximate-yield formula. If an
iterate leaves the domain or fails to converge, it falls back to bisection on a bracket. The bracket is checked
first: a price outside the attainable range over yields [−50%, 1000%] is rejected with that range in the
message. The tolerances are 1e-24 on price and 1e-26 on yield. `SIMPLE` and `DISCOUNT` are solved in closed
form.

### Curves, z-spread and key rates

- **Bootstrap:** the Treasury par curve is bootstrapped on a semi-annual grid, using
  `DF_n = (1 − c/2·Σ_{i<n} DF_i) / (1 + c/2)` with par yields interpolated linearly between quotes. Sub-1y
  quotes use `DF = (1+y/2)^(−2t)`.
- **Interpolation:** linear in `ln DF`, which gives piecewise-flat forwards; extrapolation keeps the zero rate
  flat.
- **Pricing and z-spread:** CURVE mode prices `Σ CF·DF(t)·e^(−z·t)`, with `t` in ACT/365F years. The z-spread
  for a given price is solved with Newton's method.
- **Key-rate durations:** bump each par quote ±1 bp, re-bootstrap, and reprice at constant z-spread. Their sum
  is reported next to the parallel-shift duration as a consistency check.

### Risk measures

| Measure | Formula |
|---|---|
| Macaulay duration | `Σ (t_k/f)·PV_k / P` |
| Modified duration | `−(dP/dy)/P` |
| Convexity | `(d²P/dy²)/P` |
| Effective duration | `(P₋ − P₊)/(2·P·Δy)` |
| Effective convexity | `(P₋ + P₊ − 2P)/(P·Δy²)` |
| DV01 | `−dP/dy × 0.0001` (per 100 and per position) |
| Yield elasticity of price | `−D_mod·y` |

Effective measures use full repricing at ±1 bp. The scenario grid compares full repricing with the duration
and duration-plus-convexity approximations.

### Price elasticity of demand

From an auction bid book (price, quantity):
- **Demand curve:** cumulative quantity at or above each price.
- **Arc elasticity:** midpoint formula between adjacent levels.
- **Regression:** a log-log OLS fit `ln Q = α + ε·ln P`, with standard error, t-statistic, a 95% confidence
  interval and a p-value from a hand-implemented Student-t distribution.
- **Clearing:** uniform-price clearing for an issue size, giving clearing price, bid-to-cover and marginal fill.
- **Link to rates:** a +1 bp yield move changes price by about `−D_mod·1bp`, so demand changes by about
  `ε·(−D_mod)·0.01%`.

The bundled bid book is synthetic and labelled as such in the data, the UI and the docs.

## 5. Concurrency and determinism

- **Thread pool:** batch pricing uses a fixed pool of platform threads sized to the CPU count (configurable
  with `bondx.pricing.threads`). Virtual threads would add nothing here, because the work is CPU-bound.
- **Work split:** the input is split into index ranges (`n / (threads × 8)` per task), and each task writes
  results into its own slots of a pre-sized array. There is no shared mutable state and no locking, and output
  order is input order.
- **Errors:** each row's exception is caught and reported on that row, so one bad bond never fails the batch.
- **Determinism:** the engine is pure (immutable records, no `double` in pricing values), and the only shared
  cache is a `ConcurrentHashMap` of deterministic curve bootstraps, so results do not depend on thread
  interleaving. `ConcurrencyDeterminismTest` and the benchmark both hash the
  full result set at every thread count and require identical SHA-256 digests.

## 6. Verification and tests

There are 89 JUnit tests (`./mvnw test`) and 6 Vitest tests:

| Suite | What it proves |
|---|---|
| `TreasuryAuctionParityTest` | 249/249 coupon prices, 249/249 accrued and 971/971 bill prices match TreasuryDirect exactly |
| `ReferencePricingTest` | Excel `PRICE`, `YIELD`, `DURATION`, `MDURATION` and `ACCRINT` reference values; final-period simple interest; zero closed form; par bond at par; ex-coupon |
| `PricingInvariantsTest` | 9 invariants × 5 seeds × 1,000 random bonds (see table below) |
| `ConcurrencyDeterminismTest` | A batch priced sequentially and on 2, 8 and 32 threads (oversubscribed) gives identical rows, repeatedly |
| `AdversarialInputTest` | Malformed, extreme and hostile inputs are rejected with specific messages (no 500s, no hangs) |
| `ApiIntegrationTest` | REST endpoints end to end (MockMvc), including the error contract |
| Unit suites | BigMath accuracy, all day counts (including Feb/EOM edge cases), schedule generation (stubs, EOM), curve bootstrap, demand statistics |

The invariants checked on every random bond:
1. The schedule tiles the life of the bond with no gaps.
2. Principal is conserved.
3. Displayed clean + accrued = dirty, exactly.
4. Accrued interest stays within bounds.
5. Price → yield → price round-trips to within 1e-12.
6. Price strictly decreases as yield rises.
7. Convexity is positive.
8. Analytic derivatives agree with finite differences.
9. Repricing gives bit-identical output.

The random generator covers every convention, day count, frequency, stub and yield convention. The
Verification page reruns the invariants on any new seed (out-of-sample).

## 7. Benchmarks

The custom harness (not JMH) runs with `./scripts/benchmark.sh`, or from the Performance page. It measures:
- single-call latency percentiles for each workload;
- mixed-workload throughput at 1, 2, 4 and 8 threads, with a 95% confidence interval across trials;
- a determinism hash at each thread count;
- an ablation of incremental vs. per-flow discount factors.

Full results are in [`benchmarks/results/latest.md`](benchmarks/results/latest.md). The pre-optimization
baseline is kept in `benchmarks/results/baseline-before-bigmath-optimisation-*.json`. `SUBMISSION.md`
summarizes the numbers.

## 8. REST API (all under `/api/v1`)

| Method | Path | Purpose |
|---|---|---|
| POST | `/pricing/price` | Price one bond: YIELD / PRICE / CURVE, with risk, scenarios, cash flows and key rates |
| GET | `/market/curves`, `/market/curves/{date}`, `/market/history?tenors=` | Treasury curve data and bootstrapped curves |
| POST | `/market/bootstrap`, `/market/bootstrap-csv` | Bootstrap a custom curve (JSON or CSV upload) |
| POST | `/demand/elasticity` · GET `/demand/sample-bids` | Demand analytics (the sample is synthetic) |
| POST | `/batch/price`, `/batch/price-csv`, `/batch/price-csv/export` · GET `/batch/template`, `/batch/sample` | Batch pricing |
| POST | `/benchmark/run` · GET `/benchmark/latest`, `/benchmark/recorded` | Run a benchmark; this server's latest run; the recorded submission run |
| GET | `/verification/treasury` · POST `/verification/invariants` | Parity report; invariants on a chosen seed |
| GET | `/system/info`, `/reference/conventions` | Startup evaluation status; supported conventions |

- **Validation errors (400)** return every violation at once: `{status, error, message, violations:[{field, message}]}`.
- **422** means the inputs are valid but have no solution, for example an unattainable price.
- **Strict JSON:** unknown JSON fields are rejected rather than silently ignored.

Example request:

```bash
curl -s localhost:8080/api/v1/pricing/price -H 'Content-Type: application/json' -d '{
  "termSheet": {"bondType":"FIXED","faceValue":"1000000","couponRate":"0.0425","frequency":"SEMI_ANNUAL",
    "dayCount":"ACT_ACT_ICMA","datedDate":"2026-11-15","maturityDate":"2036-11-15","yieldConvention":"STREET"},
  "settlementDate":"2026-12-04", "mode":"YIELD", "yield":"0.0450"}'
```

## 9. Limitations (stated plainly)

- **Instrument scope:** fixed-rate and zero-coupon bullet bonds only. There are no callable or putable bonds,
  sinking funds, FRNs or inflation-linked bonds.
- **Calendars:** weekends plus user-supplied holiday dates. No exchange holiday tables are bundled; this is
  deliberate, since the mandate forbids lookup tables.
- **Treasury accrued rounding:** published accrued per 1,000 is matched by rounding accrued per 100 half-down
  at 6 dp. That tie-break is **inferred from a single exact-tie case** (912810UX4) in the data and is not stated
  in the regulation.
- **Demand data:** the demand analytics are demonstrated on a synthetic bid book, because bidder-level auction
  data is not public.
- **Speed cost of precision:** decimal128 arithmetic is roughly two orders of magnitude slower than `double`.
  This was chosen deliberately for exactness and reproducibility; see `SUBMISSION.md` §7.
- **Docker:** Docker was not available on the development machine. The image build was verified by Render,
  which built and ran this Dockerfile for the live demo; there, the startup self-check passed (parity 249/249
  and 971/971, 16,850 invariant checks with 0 failures) in about 2 minutes on one shared CPU.
- **Benchmarks on the live demo:** the Performance page shows the recorded laptop run, labelled as such.
  Pressing "Run benchmark" there measures Render's single shared CPU, so the numbers will be much lower.
