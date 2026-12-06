# Data

Every file here is either **published official data**, downloaded unchanged except for column selection, or a
**clearly labelled synthetic input**. No pricing result is stored anywhere in the repository: the engine computes
every price, yield and risk number at run time.

| File | Kind | Rows | Used for |
|---|---|---:|---|
| `market/ust_par_yield_curve_2026.csv` | Official | 231 days | Market data page, curve bootstrap, CURVE-mode pricing, key-rate durations |
| `validation/treasury_coupon_auctions.csv` | Official | 249 auctions | Out-of-sample parity test (price and accrued) |
| `validation/treasury_bill_auctions.csv` | Official | 971 auctions | Out-of-sample parity test (bill price) |
| `samples/sample_portfolio.csv` | Mixed (see below) | 26 bonds | One-command evaluation, batch demo |
| `samples/sample_bid_book.csv` | **Synthetic** | 11 bids | Demand-elasticity demo only |

## Market data

`market/ust_par_yield_curve_2026.csv` contains the U.S. Department of the Treasury Daily Treasury Par Yield Curve
Rates for 2026-01-02 to 2026-12-03, downloaded on 2026-12-06 from
`https://home.treasury.gov/resource-center/data-chart-center/interest-rates/daily-treasury-rates.csv/2026/all?type=daily_treasury_yield_curve&field_tdr_date_value=2026&page&_format=csv`.
The file is the raw download: rates are in percent, with tenors from 1M to 30Y (including the 1.5-month column
Treasury added). `TreasuryCurveRepository` validates every row and reports any it rejects; it rejects none of the
bundled rows.

## Validation data (out-of-sample)

These files come from the TreasuryDirect auction query service
`https://www.treasurydirect.gov/TA_WS/securities/search?type={Note|Bond|Bill}&format=json&dateFieldName=issueDate&startDate=2024-01-01&endDate=2026-12-05`,
reduced to the columns the parity test needs. The engine was **not** tuned on these values. The test
reconstructs each security from its term sheet (coupon, dated date, issue date and maturity) and the auction high
yield or discount rate, then requires an exact match with the price Treasury published:

- **Coupon securities:** fixed-rate nominal Notes (178) and Bonds (71) issued 2024-01-02 to 2026-11-30,
  including 72 reopenings, which carry accrued interest from the dated date. TIPS and FRNs are not included,
  since inflation-indexed and floating-rate pricing is out of scope. All 249 records have a normal
  first-interest period. Checked fields: price per 100 (6 dp) and accrued interest per 1,000.
- **Bills:** all 971 bill auctions issued 2024-01-02 to 2026-12-03, including cash-management bills with
  irregular terms. Checked field: price per 100 from the bank-discount rate.

## Samples

See [samples/README.md](samples/README.md).
