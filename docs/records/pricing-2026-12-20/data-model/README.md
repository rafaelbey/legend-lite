# The pricing data model rethought: the evidence (2026-12-22)

The user, 2026-12-22, on the tables #436 had just put on `main`: "Hold on what exactly did we do here? Did we do a deep
audit and review?", and then: "Deep review or step back and rethink holistically so we get to good expert outcome that
is designed correctly and expertly". This record holds the tests and the reading behind
`docs/designs/2026-12-22-pricing-data-model.md`. The scripts are in `scripts/`. They need QuantLib 1.44.1 and DuckDB
2.0.1, and nothing in the build runs them. Every amount is in currency, on a notional of 10 million.

## 1. Can a table hold a real trade well enough to price it?

`trades.py` writes each trade as its contract states it and has QuantLib price it. It then books the trade in a table's
columns, as well as a careful person could, and a separate pricer that reads only those columns prices it again. The
two share the curves, the calendars, and QuantLib's date moves and day counts. Each does the schedules, the rates, the
compounding and the discounting for itself.

"Refused" means the row says it holds a term version 1 does not price. The trades were chosen to cover the kinds a desk
has, so the counts say which kinds fail, not how often. "By hand" is #436's table again, with a leg split into as many
payouts as it takes, up to 40.

| Trade | #436's table | By hand | The proposed table | What #436's table cannot say |
|---|---|---|---|---|
| SOFR swap, 10 years | exact | | exact | |
| €STR swap, 5 years | exact | | exact | |
| SONIA swap, 5 years | exact | | exact | |
| 6M EURIBOR swap, 10 years | exact | | exact | |
| 3M against 6M EURIBOR | exact | | exact | |
| Term SOFR swap, 5 years | exact | | exact | |
| 5-year swap starting in 5 years | exact | | exact | |
| Short first period | exact | | exact | |
| Long first period | exact | | exact | |
| Short last period | exact | | exact | |
| Month-end swap | exact | | exact | |
| Paid 2 days late, on two cities' calendar | exact | | exact | |
| Four-weekly swap | exact | | exact | |
| SOFR, 5-day lookback with shift | exact | | exact | |
| SOFR, 2-day lock-out | exact | | exact | |
| FRA, 3 months in 3 months | exact | | exact | |
| 6-month deposit | exact | | exact | |
| Overnight deposit | exact | | exact | |
| Starts on a weekend, rolls on the 21st | exact | | exact | |
| Accrues modified following, pays following | exact | | exact | the payment's own convention (no date differed) |
| Short periods at both ends | exact | | exact | (booked as two payouts) |
| First period's rate already agreed | exact | | exact | (booked as a known amount and the rest) |
| Rolls on third Wednesdays (IMM) | 6.30 | exact | exact | the roll |
| Matched to a bond: whole coupons, paid on the next good day | 57.19 | exact | exact | the payment's own convention |
| Start date not moved, the others are | 1,416.71 | exact | exact | the start date's own convention |
| Last date not moved, the others are | 1,605.13 | exact | exact | the end date's own convention |
| Fixes 5 days before, not 2 | 849.32 | 849.32 | exact | the trade's own fixing offset |
| First period's rate between two tenors | 844.36 | 844.36 | refused | the stub's rate |
| 3-month rate compounded, paid yearly | 1,833.24 | 1,833.24 | refused | several resets to a payment |
| Averaged overnight rate | 6,814.51 | 6,814.51 | refused | averaging |
| Spread compounded with the rate | 18,492.02 | 18,492.02 | refused | the spread's place |
| Rate set at each period's end | 25,155.34 | 25,155.34 | refused | when the rate is set |
| **Total of 32** | **22 exact, 10 wrong** | **26 exact, 6 wrong** | **27 exact, 5 refused, none wrong** | |

The last row's truth has no convexity adjustment. The spread's truth is the definition, because QuantLib's coupon drops
that spread (section 8).

**41 more kinds,** from the trader's review: `review_trades.py`. They are odd rolls (the 29th to the 31st, month end,
IMM after a spot start), accrual calendars unlike the index's, trades under way with fixings known and not yet known,
coupons paid around the valuation day, deposits over a year end, FRAs, and rates below zero. **39 are exact and 2 are
refused:** an Australian FRA, and a month-end swap booked from a start date already moved, whose dates do not fit its
roll. By the first draft's rules, 6 of the 41 came out wrong.

**19 things that happen to a trade,** in the same script. The trade's value is its side, times its quantity, times its
contract's value, plus its own payments still to come. **14 are exact and 5 are refused.**

| What happens | Right | From the tables |
|---|---|---|
| A 10-year payer bought today at its value, and the same sold | 0 | exact |
| One contract in two of the group's books | 0 | exact |
| A swap sold to a client and cleared, which the client ends today: ours at the clearing house | 232,348 | exact |
| The client's side of it, for an all-in fee in its first period | −232,348 | exact |
| Ended today, with last week's coupon still to be paid | 225,807 | exact |
| 40% of it ended today | 225,807 | exact |
| Agreed today to end on 23 March 2027 | 40,129 | exact |
| Agreed today: 3.5% from 23 March 2027 | 25,189 | exact |
| A steepener, as its two trades | 277,798 | exact |
| A block given today to two funds | 366,652 | exact |
| We step into a swap at a fair fee; last week's coupon stays with the bank that leaves | 0 | exact |
| Bought on Friday and ended today, both still to be paid | 69 | exact |
| Ended on Friday and moved to another book today, its fee still to be paid | 232,372 | exact |
| The same, its fee forgotten in the move | 232,372 | refused: a payment too many |
| Agreed today to end 40% on 23 March 2027 | 155,460 | refused: the notional falls |
| Ended today, its fee's row lost | 232,348 | refused: a payment is missing |
| A fixed leg loaded twice | 366,652 | refused: a row too many |
| A floating leg lost | 366,652 | refused: a row is missing |

## 2. The dates two filed contracts print

`filed_contracts.py`. Two Term SOFR swaps filed with the SEC print the start of every period:
- [The 2022 one](https://www.sec.gov/Archives/edgar/data/1308208/000156459022016869/ulh-ex102_78.htm) starts on 29 April
  2022, rolls on the last day of each month, and ends on "April 30, 2027, with No Adjustment". **The proposed columns
  give 61 of its 61 dates.**
- [The 2025 one](https://www.sec.gov/Archives/edgar/data/1069533/000143774925028650/ex_859369.htm) starts on 5 September
  2025, rolls on the 1st, and prints its end as 3 September 2030, already adjusted. Booked from the unadjusted 1
  September, the columns give **60 of its 61 dates**. The other is 4 January 2028, where New York banks are open on the
  3rd by QuantLib's calendar: the bank's own calendar differs. Booked with a roll read from the printed end date, they
  give 11.

Both contracts' notionals fall over time. [A
third](https://www.sec.gov/Archives/edgar/data/729580/000143774923006172/ex_484277.htm) averages SOFR with a 5-day
lookback and has a floor. So version 1 refuses all three by name, and #436's table would have taken all three. The
rows were read from the filings by a page-extraction tool.

## 3. dunstanm's frozen schedules

`oracle_schedules.py <tools/quantlib-oracle>`, on #441. The proposed columns give the period, payment and fixing dates
of **all 12 schedule scenarios** as QuantLib's frozen answers have them. The cases use explicit stub dates and roll
their payments by a convention of their own, which #436's table has no column for. They also cover 30E/360 (ISDA), which
#436's day counts leave out.

## 4. A curve whose day no table states

`curve_date.py`. A 5-year SOFR swap, worth nothing on the curve's own day. The same dated knots are then read on a later
day, as a table with no curve date reads them.

| | Knots hold discount factors | Knots hold zero rates |
|---|---|---|
| Monday's curve, read on Tuesday | −685 | +253 |
| Friday's curve, read on Monday | −1,851 | +760 |

Nothing raises an error. The zero rates' error comes from the curve's slope, and is nil on a flat one.

## 5. What the other faults cost

`sizes.py`.

| Fault | Right | Given | Apart |
|---|---|---|---|
| A 10-year swap whose floating payout is lost | −180,128 | −3,070,375 | −2,890,248 |
| A 10-year 3% payer bought today at its value, to be paid in two days, the price left out | 0 | 366,652 | 366,652 |
| Rates up 1%, stored a row a point, once the curve has a 4-year point: a 4-year payer's gain | 373,175 | 21,710 | −351,465 |
| A 10-year swap done at one clearing house's rate, on the curve of another 2bp lower | 0 | −17,507 | −17,507 |
| A 3% payer to 2030, 40% of it ended from June 2027, booked as a quantity of 0.6 | 138,431 | 123,450 | −14,981 |
| A 10-year 3% payer whose collateral terms are read as another's, 25bp higher | 366,652 | 362,740 | −3,911 |
| A 3-month Australian FRA 100bp under the forward, settled by ISDA's formula | 24,472 | 24,670 | 198 |

One December holiday added to a 10-year swap's calendar moves the swap by up to 64, and its fixed leg alone by 976.

**That clearing houses differ** is [Clarus, 16 May
2018](https://www.clarusft.com/ccp-basis-and-volume-in-major-currencies/): at ten years, LCH and CME 3.30bp apart in
dollars, LCH and Eurex 1.35bp in euros. The article is old, and does not say how dealers price for it.

## 6. Which rows does a valuation read, once some have changed?

`history.py`, on DuckDB. Fourteen trades are amended (one on the day it was done), ended, cancelled, moved, booked
late, or booked wrongly and put right after a later change, some with payments still to come. A bond's terms are
corrected, and a pair's collateral terms are entered late. One rule writes every change: close each row on record
whose days it touches, put back the days it leaves alone, add the new row. The answers were written by hand first.

| Valuation | Trades | Read wrongly with one time a row | With Legend's two pairs of dates |
|---|---|---|---|
| 2 December, run again on the 14th | 8 | 9 | 0 |
| 4 December, as first run | 10 | 0 | 0 |
| 4 December, run again on the 14th | 10 | 7 | 0 |
| 10 December, at noon | 12 | 0 | 0 |
| 10 December, at the close | 11 | 0 | 0 |
| 21 December, New York's close | 12 | 1: a trade done in Tokyo on the 22nd | 0 |

"Read wrongly" counts trades that should not be there at all. A second query starts from the list of trades and finds
those that would be lost, or priced wrongly, without a word: one whose rows never arrived, one closed with nothing put
back, one with a day left out, one in force twice, one in an unknown book, and one whose fee was lost or forgotten. It
refuses those and no other.

The same rows, in the proposed tables, gave the same answers through lite on DuckDB, H2 and SQLite: all 63 readings, the
refusals, and by class with Legend's own `all(time, day)`.

## 7. How five other systems describe it

Read from their own definitions: CDM 7.14.0 (and the FpML 5.13 types it ships), OpenGamma Strata 2.12.78, ORE 1.8.18 and
QuantLib 1.44.1.

**A leg:**

| Term | Kept separate by |
|---|---|
| Payment convention, apart from the accrual's | all five |
| End date's convention | all five |
| Start date's convention | CDM, FpML, Strata |
| Roll: a day, month end or IMM | all five; one value in CDM, FpML and Strata |
| First and last regular dates | all five |
| Fixing offset of the trade, apart from the index's | all five |
| Averaged or compounded overnight rate | all five |
| Spread inside the daily compounding | ORE, QuantLib |
| A stub's rate: the index's, or between two tenors | all five |
| How an FRA settles: ISDA's way or Australia's | CDM, FpML, Strata |
| Terms not held at all | CDM's `EconomicTerms.nonStandardisedTerms`: "additional economic terms exist that have not been included in the product representation", once a contract |

- **The contract and the trade are separate things.** CDM's `Trade` holds a product, whose `economicTerms` are its
  payouts, and a `TradeLot` of quantity and price. Strata's `SwapTrade` holds a `Swap`, and its `FixedCouponBondTrade`
  holds a bond, a quantity and a price. In this repository `core_instrument::InterestRateSwap` is an instrument
  already, and its note says of a swap's legs that "they are the instrument".
- **A trade's own money stays on the trade:** Strata's `SwaptionTrade` has its premium, and a bond trade its settlement.
- **Terms are never changed in place.** CDM raises `AssignedIdentifier.version` "each time the transaction terms"
  change; FpML's `VersionedTradeId` has a version and a date. Strata's objects cannot be changed.
- **Discount and projection curves are chosen together.** Strata's `RatesCurveGroup` holds discount curves by currency
  and forward curves by index. An ORE market configuration names a set of each.
- **An empty field is a trap,** because each system fills it differently. For a lookback FpML takes ISDA's default,
  "typically 5"; for an observation shift ORE says yes and QuantLib no.
- **A market has a date.** Strata's `MarketData` holds the valuation date, and its `CurveMetadata` none. ORE's market is
  loaded for an as-of date, and when a simulation moves the date it must say how (`ConstantDiscounts` or
  `ForwardForward`). A QuantLib curve has a reference date.
- **A scenario has neither.** Strata's `ScenarioDefinition` is filters and perturbations with names, applied to "a set
  of base market data". ORE's `StressTest` is an identifier and shifts.
- **Collateral terms apply from a date.** LCH moved its dollar swaps to SOFR discounting on one, and discounts Mexican
  peso swaps at the dollar rate. So the discount curve is keyed by the trade's currency as well, as #108's binding is.

## 8. Traps for the frozen answers

`overnight.py`, `sizes.py` and `review_trades.py`.
- **A lock-out of n days is QuantLib's n − 1.** ISDA's memorandum on compounding: "the final fixing is used a number of
  times equal to the specified number". Strata's `rateCutOffDays` agrees. QuantLib's `lockoutDays` of n uses it n + 1
  times. #441's `LOCKOUT_3B` is therefore a contract's 4-day lock-out.
- **Version 1's shortcut for an overnight coupon is not always exact.** Growth over a period is P(start)/P(end) only
  when the index fixes on both days, and version 1 promises 0.001. SOFR does not fix on Good Friday, when New York banks
  are open. Over 2,920 periods starting on every day of four years, it is off in 23 where dates move to New York bank
  days, by 0.34 at most, and in 1,339 where they do not move, by 65.
- **A first day with no fixing takes the fixing before it.** ISDA's memorandum counts that first day as a day of its
  own, and sets its rate on the fixing day before. QuantLib does the same.
- **QuantLib's shifted coupon starts a day early** where its period starts on a day the index does not fix: from Good
  Friday 26 March 2027 with a shift of 5, from 18 March and not the 19th.
- **QuantLib's FRA approximates the rate** when it is given both dates: it reads the curve over the FRA's own period and
  not the index's. That is 13 on an FRA between two IMM dates, and 428 on a 4-month FRA of the 3-month rate.
- **QuantLib's `compoundSpreadDaily` drops the spread** for days still to fix, unless a lookback is set.
- **ORE and QuantLib put a stub at opposite ends** when the contract does not say.

## 9. The standard swaps, as the market trades them

The accrual and payment conventions are modified following in every row. The sources are at the end.

| Swap | Fixed / floating frequency | Day counts | Calendar | Payment lag | Fixing |
|---|---|---|---|---|---|
| USD SOFR | annual / annual | ACT/360 | New York | 2 | US government bond days |
| EUR €STR | annual / annual | ACT/360 | TARGET | 1 | TARGET |
| EUR 3M EURIBOR, 1 year | annual / quarterly | 30/360, ACT/360 | TARGET | 0 | 2 TARGET days before |
| EUR 6M EURIBOR, over 1 year | annual / semi-annual | 30/360, ACT/360 | TARGET | 0 | 2 TARGET days before |
| GBP SONIA | annual / annual | ACT/365F | London | 0 | London |
| JPY TONA | annual (semi-annual also quoted) | ACT/365F | Tokyo | 2 | Tokyo |
| CHF SARON | annual / annual | ACT/360 | Zurich | 2 | Zurich |
| AUD BBSW, 3M to 3 years | quarterly / quarterly | ACT/365F | Sydney | 0 | Sydney, same day |
| AUD BBSW, 6M from 4 years | semi-annual / semi-annual | ACT/365F | Sydney | 0 | Sydney, same day |
| CAD CORRA | semi-annual / semi-annual | ACT/365F | Toronto | 1 | Toronto |
| USD Term SOFR | no published standard found | ACT/360 | New York | 0 | 2 US government bond days before |

An overnight swap of a year or less usually pays once, at its end. Strata's own €STR convention has a payment lag of 2,
where four market sources have 1.

**Sources:** a trade-execution table in [a 2024 CFTC
filing](https://www.cftc.gov/filings/orgrules/rules0522241168.pdf); [the South African Reserve Bank's 2023
survey](https://www.resbank.co.za/content/dam/sarb/publications/media-releases/2023/zaronia-based-derivatives/Market%20conventions%20for%20ZARONIA-based%20derivatives.pdf);
TP ICAP's 2021 templates for
[€STR](https://tpicap.com/coexpartners/sites/g/files/escbpb136/files/2021-10/IRP%20MET%20TEMPLATE%20EUR%20OIS%20ESTR%202021.pdf),
[CHF](https://tpicap.com/coexpartners/sites/g/files/escbpb136/files/2021-10/IRP%20MET%20TEMPLATE%20CHF%20OIS%202021.pdf),
[EUR](https://tpicap.com/coexpartners/sites/g/files/escbpb146/files/2021-04/IRP%20MET%20TEMPLATE%20EUR%20IRS.pdf),
[AUD](https://tpicap.com/coexpartners/sites/g/files/escbpb146/files/2021-04/IRP%20MET%20TEMPLATE%20AUD%20IRS.pdf) and
[CAD](https://tpicap.com/coexpartners/sites/g/files/escbpb146/files/2021-04/IRP%20MET%20TEMPLATE%20CAD%20OIS_0.pdf);
[AFMA's June 2024
conventions](https://afma.com.au/getattachment/Standards/Market-Conventions/Sections/Content/Interest-Rate-Derivative-Conventions-2024-06.pdf?lang=en-AU);
[Tokyo Tanshi](https://www.tokyotanshi.co.jp/en/market_report/market_data/tona/swap.html); and Strata's shipped
conventions.

## 10. Speed

`speed.py`, on DuckDB 2.0.1 with 4 threads.
- **Text keys cost little.** 100,000 swaps, 6.6 million coupons, grouped by trade: by a whole number, 49 ms; by a text
  key of 10 characters, 92 ms; by one of 29, 84 ms; by the long one, numbered first, 41 ms. The library can number its
  contracts itself, so the tables keep readable keys.
- **Legend's four dates are the fast way to find a day's trades.** For a book of 10,000 among a million trades with
  three versions each: by the four dates, 6 ms; by each trade's latest version, 64 ms with a group and 313 ms with a
  window.

## 11. The reviews, and what became of each finding

Two agents on Opus reviewed the page, one as a rates trader and one as a data architect. On the first draft both said
the direction was right and the page not ready to build.

| Finding on the first draft | What the page now does |
|---|---|
| **Trader.** An unpaid price or fee is left out | `TC_TRADE_PAYMENT` |
| Part of a swap that ends later, booked as a smaller quantity, is wrong | it is a falling notional, refused until phase 2 |
| A trade in several instruments is valued as its first (both reviews) | `TC_TRADE_LEG` goes |
| Australian FRAs settle by another formula | its own value on the timing list, refused |
| Counting back from a closed day is a day out (both) | a rule for version 1 |
| A stored stress misses a curve's new points (both) | `ALL` |
| One index has one curve at every clearing house | bound by the CSA too |
| Terms need a version (both) | `PR_TERMS` |
| A first day with no fixing took the next one | the one before, as ISDA has it |
| 30E/360 (ISDA) needs the contract's last date | a rule for version 1 |
| #436's table was not scored as well as it can be booked | the "by hand" column |
| Sizes that could not be rerun | `sizes.py`, or gone |
| A short sale counts as a purchase in trade-capture | fixed in the tables' PR |
| **Architect.** One time a row does two jobs | Legend's two pairs of dates |
| A lost payout is priced, and takes its flag with it | the row count and the flag, once a contract |
| Rows edited in place: a book's entity, an index, a scenario | named in rule 4: a change is a new id |
| Side and status have several spellings | read through trade-capture's mapping |
| Two versions in force, or none | refused by name |
| Which copy of a trade is right | `TC_TRADE_VERSION` alone |
| Empty fields that mean a default | all four dates always stated; a shock's type, size and unit required |
| Quotes cannot be keyed by instrument | by market, curve and point, in phase 2 |
| "No test's answer changes" was wrong | `PricingTablesTest`'s own do |
| A project for the terms, and moving the calendar tables, fix no fault | both dropped |
| Dropping `IS_RELATIVE` fixes no fault | kept, as one line: two columns for one fact can disagree |

On the second draft the architect said to build it, with one column added and some rules corrected. The trader said not
yet, for much the same reasons. The main one was a mistake of that draft: it ended a swap by changing its contract,
which every trade in the contract reads.

| Finding on the second draft | What the page now does |
|---|---|
| Ending or changing one trade changes every trade in its contract (both) | what a trade's parties agree is that trade's next version |
| An end date of today counts the running coupon twice (trader) | a quantity of 0, and the fee is a payment |
| A lost payment is priced, and a trade whose rows never arrived is not seen (both) | a payment count, and the check starts from `TC_TRADE` |
| A row too many is priced (both) | refused, as one too few is |
| A lookback from a closed day is a day out (trader) | it counts from the fixing day before |
| A coupon under way that ends on a closed day is off by up to 0.04 (both) | the same condition as for one to come |
| A trade in an unknown book or with an unknown counterparty drops out (architect) | refused |
| A correction made behind a later change was half applied (architect) | each later row with the mistake is corrected too |
| A trade amended on the day it was done breaks the three-row recipe (architect) | one rule for writing any change |
| Lite's own loads cannot write both pairs of dates (architect) | said so |

On the third, both said to build it, with no change to a key. What they found was in the rules for writing rows:

| Finding on the third draft | What the page now does |
|---|---|
| Each version of a trade listed its payments again, and one left out was not noticed (both) | a payment is stated once, with its own dates, and the version only counts them |
| Stepping into a swap, part-ending one and sharing out a block were not described, or not exactly (trader) | a line each in the table of what is written |
| A trade done later whose rows have not arrived was refused on days before it (architect) | refused from its trade date on |

## What was not checked

- **No pricing expert has read this page yet.** The reviewers are agents.
- Postgres and the cloud databases, and lite's own speed on these reads.
- ORE was not run on these trades, and its user guide was not read. What is said of it comes from its schemas and a few
  small runs.
- The TP ICAP templates are from 2021, and the Clarus article from 2018.
- The two filed contracts' dates were extracted by a model reading the page.
