# Sample inputs

## sample_portfolio.csv (26 rows)

This is the input to the one-command evaluation (`--bondx.mode=evaluate`) and to "Price sample portfolio" on the
Batch page. Columns follow `GET /api/v1/batch/template`. It contains no expected outputs: the engine computes
every result.

| Prefix | Rows | What it is |
|---|---:|---|
| `UST-` | 9 | Real Treasury securities, from their actual term sheets. Seven are priced off the real 2026-12-03 par curve (CURVE mode, settlement 2026-12-04). 91282CRX1 is also priced at its auction yield and at its published auction price, to exercise YIELD and PRICE modes on a real security. |
| `SYN-` | 11 | **Synthetic term sheets**, constructed to exercise conventions the Treasury set does not cover: 30/360 and 30E/360, ACT/360 quarterly, ACT/365F monthly, long first and short last stubs, an ex-coupon window, a 20-year zero, a discount-basis bill, a negative yield under ACT/ACT ISDA, and a premium redemption priced off the curve. They are not real issuers and are labelled as such. |
| `BAD-` | 6 | **Deliberately invalid** rows: maturity before dated date, a 150% coupon, a missing yield, a non-numeric coupon, settlement after maturity, and an unattainable price. The evaluation passes only if each one is rejected with a specific message and the rest of the batch is still priced. |

## sample_bid_book.csv (11 bids)

This is a **synthetic, illustrative auction bid book** (price per 100 and quantity, from 101.00 down to 98.50),
written by hand to demonstrate the demand-elasticity analytics. It is **not real market data**: Treasury does
not publish bidder-level demand. The UI labels results from it as "Synthetic sample". To analyse real demand,
paste your own bid book on the Demand page.
