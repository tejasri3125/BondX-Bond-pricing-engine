**Submission Header:** Problem 1 – High-Precision Bond Pricing Engine
**Candidate Name:** [Full Name]
**Institution & Roll Identifier:** [College Name | Roll Number]
**GitHub Repository Link:** https://github.com/tejasri3125/BondX-Bond-pricing-engine
**Target Commit Hash:** [SHA]

## 1. Problem Definition

Price fixed-rate and zero-coupon bonds deterministically (same inputs, same outputs, on any machine or thread
count), with real conventions, market curves, risk, demand elasticity and high-throughput portfolio pricing.

## 2. Solution Approach with usecase

1. Load a real Treasury or enter a term sheet; choose yield→price, price→yield, or curve→price.
2. Get cash flows, prices, accrued, yield, duration, convexity, DV01, scenarios and key-rate durations.
3. Upload a portfolio CSV; invalid rows return field-level errors.
4. Paste a bid book for elasticity (with a 95% CI), clearing price and demand change per basis point.

**Trade-offs:** decimal128 over `double` (exactness, reproducibility) at a speed cost. Rounding happens
once, at output. No lookup or holiday tables.

## 3. User Interface Design

A responsive React/TypeScript dashboard (light and dark) with eight pages. Chart colours are validated for
colour-vision deficiency, every chart has a table view, and all figures come live from the API. Live demo:
https://bondx-bond-pricing-engine.onrender.com

## 4. System Architecture & Technical Approach

- **Layering:** a pure engine library (JDK only) sits under thin Spring REST and CLI layers.
- **Precision:** 34-digit `BigDecimal`; custom `ln`/`exp` with guard digits.
- **Pricing:** `P = Σ CF·v^t`, incremental discount factors, analytic derivatives; Moosmüller for Treasuries.
- **Solver:** Newton with bisection fallback.
- **Curves:** par bootstrap, log-linear discount factors, bump-and-rebootstrap key rates.
- **Concurrency:** CPU-sized thread pool; tasks write disjoint array slots (no locks, order preserved).

## 5. Invariants, Concurrency & Edge Conditions

**Invariants**, all tested: clean + accrued = dirty exactly; the schedule tiles the bond's life; principal is
conserved; accrued stays bounded; price→yield→price round-trips within 1e-12; price is monotone in yield;
convexity is positive; analytic derivatives match finite differences; output is identical at every thread
count.

**Evidence:**
- **Out-of-sample parity:** all 249 TreasuryDirect coupon auctions match on price (6 dp) and accrued, and all
  971 bill auctions match on price.
- **Property tests:** invariants run on 5,000 random bonds in tests, and on any seed from the UI.
- **Concurrency:** identical results sequentially and on 2, 8 and 32 threads.

**Adversarial cases:** malformed inputs, unattainable prices, ex-coupon windows, negative yields, February
end-of-month, 40-year monthly bonds, oversized uploads, unknown JSON fields.

## 6. Empirical Benchmarks & Performance Metrics

**Environment:** Ryzen 5 7520U (4 cores / 8 threads; gains above 4 are SMT), 15.2 GB RAM, Windows 11,
Temurin 21.0.12.1. Workload: 2,000 synthetic bonds (seed 20261206, up to 40 years), 5 trials, real 2026-12-03
curve. Custom harness, not JMH.

| Threads | Bonds/s (95% CI) | Speed-up |
|---:|---:|---:|
| 1 | 337 [332, 343] | 1.00× |
| 2 | 637 [608, 666] | 1.89× |
| 4 | 958 [766, 1,149] | 2.84× |
| 8 | 1,471 [1,310, 1,631] | 4.36× |

**Median latency** (p99 in brackets): yield→price 0.69 ms [14.1], price→yield 1.43 ms [21.1], curve→price
2.67 ms [30.0]. The tails are 40-year monthly bonds.

**Optimizations:**
- Incremental discount factors are 5.8× faster than one power per flow, with a maximum difference of 8e-30.
- JFR-guided math kernels: single-thread throughput rose from 219 to 337 bonds/s, with an unchanged result hash.

## 7. Trade-Off Analysis & Scalability Limits

**Trade-offs:** exactness over speed; analytic derivatives cross-checked by bumped measures.

**Bottlenecks at 10× load:**
- **CPU:** every rounded `BigDecimal` operation divides by a power of ten.
- **Curve work:** one `exp` per flow, and key-rate durations need 28 re-bootstraps per bond.
- **Memory:** batches are held in memory.

**Remediation:**
- Scaled-integer (`Int128`) arithmetic in hot loops, with `BigDecimal` kept for verification.
- Cache discount factors and key-rate Jacobians per curve.
- Stream CSVs and shard batches across stateless instances (pricing is pure).

## 8. AI Assistance Audit Log (Mandatory)

**Tools:** Claude Code (Anthropic Claude Opus 5.5) generated most of the code, tests and documentation under
my direction and review. [Add any other tools used.]

**Flaws found and fixed:**

1. **Wrong Treasury convention:** compounded discounting matched only 109 of 249 auctions. 31 CFR 356 App. B
   uses simple interest over the fractional first period, so I added a `TREASURY` (Moosmüller) convention.
2. **Wrong rounding:** rounding clean directly left ±1e-6 mismatches. Treasury rounds dirty and accrued
   separately; with accrued rounded half-down, 249/249 match. The tie-break is inferred from one case.
3. **Flawed test:** the derivative check used ±1 bp differences at tight tolerance and failed on long bonds
   (O(h²) truncation). Fixed with h = 1e-9.

**Docker:** unavailable locally; the digest-pinned Dockerfile was verified by Render, which builds and runs the
live demo (startup self-check passed there).
