# The pricing data model, rethought: each fact in one place, and its history kept (2026-12-22)

**Signed off:** the user, 2026-12-22: "Yes sign off with swaps first and ask Dunstan", to "Do you sign off #442 with
swaps priced first, and shall I post its five questions to dunstanm there?"

This page changes the tables of the two signed pricing pages, `2026-12-21-pricing-and-risk-architecture.md` and
`2026-12-20-pricing-v1-linear-rates.md`. Their products, phases, risk and speed rules stay. #436 put the signed tables
on `main`. Nothing reads them yet, so changing them now costs one PR.

The user, 2026-12-22: "Deep review or step back and rethink holistically so we get to good expert outcome that is
designed correctly and expertly".

## The problem

#436 built what the two pages ask for. Its tables were then tested against real trades, and compared with how CDM, FpML,
OpenGamma's Strata, ORE and QuantLib describe the same things. Two agents reviewed this page three times, one as a
rates trader and one as a data architect. These are the faults. Every amount is on a notional of 10 million,
and the evidence is in `docs/records/pricing-2026-12-20/data-model/`.

1. **Some ordinary trades get a wrong price, and nothing says so.** Of 32 kinds of trade, booked a payout a leg and
   priced from the table alone, QuantLib agrees on 22. The other 10 are off by 6 to 25,155. Four of those come right if
   a person splits a leg into a payout for each period. The other six cannot be told at all.
2. **A market has no date.** A curve's rates are measured from the day it was built, and no table says which day that
   was. Friday's curve read on Monday is off by 1,851 on a 5-year swap.
3. **A swap's terms have three homes:** `core_instrument::InterestRateSwap`, `trade_capture::TradeLeg` and pricing's
   payouts. Nothing says which is right.
4. **A stress belongs to one day, one market and that day's curve points.** It must be entered again every day. Once the
   curve gains a 4-year point, "rates up 1%" moves a 4-year swap by 21,710 and not 373,175.
5. **A past valuation cannot be run again once something has changed.** A trade's payouts are overwritten, and
   collateral terms have no dates.
6. **A lost row is not noticed.** A swap whose floating payout is missing is worth −3,070,375 and not −180,128.
7. **A rate index has one curve, whichever clearing house a swap is cleared at.** The same ten-year swap traded 3.3
   basis points apart at two of them in dollars, and 1.35 in euros, in 2018. A swap done at the right rate for its own
   clearing house, 2 basis points above the curve, looks 17,507 out.
8. **Results have no home.** The pages name `RSK_SENSITIVITY`, `RSK_STRESS_RESULT` and `PPR_PRODUCT_PRICE`. None of them
   can hold one trade's value under one curve model and one scenario.

## The rulings it rests on

- **Invariant 4:** no fallbacks. What version 1 cannot price is refused by name, so a table must be able to say it.
- **G10, determinism:** a past valuation reruns to the same answer.
- **The signed pages:** products as combinations of payouts, conventions as data from closed lists, and "what is stored
  is what is priced".
- **History as Legend keeps it:** two pairs of dates on a row, which lite already reads.
- It changes no ruling, and adds no difference from legend-engine. It changes two signed designs, so it needs the user's
  word.

## The approach

### Five rules

1. **Each fact has one home.** An *instrument* is a contract as it was written: a swap, a deposit or a bond. Its terms
   belong to it. Who is in it, on which side, how much and since when belongs to the trade. What a trade's parties agree
   later changes that trade alone, so its next version names a new contract.
2. **Terms are stored as the contract states them.** Dates are the ones before any is moved, with the roll and each
   date's own convention. A booking tool works the rest out before storing, such as an end date from a tenor.
3. **A table can say what version 1 cannot price.** A choice every such contract makes has a column, whose closed list
   includes the values version 1 refuses. Anything else sets one flag: this contract has a term these tables do not
   hold. CDM has the same flag. Both are refused by name, never mispriced.
4. **Nothing that prices is overwritten.**
   - Trades, their payments, contracts' terms and collateral terms do change. Each of their rows carries Legend's two
     pairs of dates: the days it applies, and the times it was on record.
   - Rows are counted where a lost one would not show. A trade's version says how many payments the trade has had, and a
     contract's terms how many payouts state them.
   - Everything else never changes under its id. A changed market, curve model, curve, index, risk factor, scenario or
     valuation is a new id. So is a book or a counterparty that moves to another legal entity.
5. **A valuation is not a scenario.** A valuation is a market and a time. A scenario is shocks alone, and serves every
   valuation.

### The tables

Four are new, in bold. One goes. No project is added.

| Project | What changes from #436 |
|---|---|
| `market-data` | **`MD_MARKET`** holds each market's day, which its curves are measured from. A projection curve is bound by the CSA as well as the index, as a discount curve is by the CSA and the currency. Strata's curve groups and ORE's market configurations choose the two together in the same way. A fixing's time is when it reached us |
| `pricing` | **`PR_TERMS`** says which version of a contract's terms applies when, how many rows state it, and the flag. The payouts and booked cashflows are keyed by `INSTRUMENT_ID` and `TERMS_VERSION` in place of `TRADE_ID` |
| `trade-capture` | `TC_TRADE_VERSION` names the trade's instrument, side, quantity, book, counterparty and own CSA, with its dates and how many payments the trade has had. **`TC_TRADE_PAYMENT`** holds money that is the trade's own, such as an upfront price or a fee, positive where we receive it. Each is stated once, with its dates. `TC_ENTITY_CSA` gets its dates. `TC_TRADE_LEG` goes: a swap's legs are its payouts, and a package is several trades |
| `risk-core` | **`RSK_VALUATION`** is a market and a time, which scenarios lose. A shock names a curve's point, or `ALL` for every point it has that day; a factor with one level, such as an FX spot, has only `ALL`. Its `IS_RELATIVE` goes, since `SHOCK_TYPE` says the same. A scenario's severity, horizon and owner become optional, since a bump has none |

**Why the terms go with the contract.** CDM and Strata keep them there, and this repository half does already: a trade
must name its instrument, and a swap is one.
- A bond's terms are entered once, not once for every trade in it, and corrected once.
- A swap that is cleared, transferred or shared between funds is one contract in several trades, and each of them can
  change without the others.
- A swap trade is a quantity of 1 in its own instrument, so it needs no made-up values. This settles the architecture
  page's open decision on the trade's columns.

### A leg of coupons: `PR_RATE_PAYOUT`

New columns are in bold. Values marked * can be stored, and version 1 refuses them by name.

| It says | Columns |
|---|---|
| What | currency, notional |
| Its dates | start, **first regular date**, **last regular date**, end: always all four. They replace the stub's kind and the tenor |
| Its periods | frequency; **roll rule** (a day of the month, the month's end, or IMM's third Wednesday), which replaces the end-of-month flag; roll day |
| How it accrues | calendar, convention, **start date's convention**, **end date's convention**, day count (with **30E/360 (ISDA)**) |
| When it pays | timing (**an Australian FRA's***), lag, calendar, **convention** |
| Its rate | a fixed rate; or an index, a spread, **a fixing offset**, and **what sets an odd period's rate** (the index, or two tenors*); an FRA has a fixed rate and an index |
| An overnight rate | **method** (compounded, compounded with its spread*, averaged*), lookback, observation shift, lock-out |

A falling notional, a floor, a rate set at a period's end and a right to end the swap early all set the flag, until
their phases give them columns.

### How history works

A swap's rate is changed on 10 December at 15:00. That is a new contract, and the trade's version 2 names it:

| Trade | Its contract | Applies from | until | On record from | until |
|---|---|---|---|---|---|
| version 1 | at 3% | 1 December | open | 1 December, 09:00 | 10 December, 15:00 |
| version 1 | at 3% | 1 December | 10 December | 10 December, 15:00 | open |
| version 2 | at 3.5% | 10 December | open | 10 December, 15:00 | open |

- **A valuation reads the row for its market's day, as on record at its time:** four plain comparisons. One of 4
  December reads version 1 whenever it is run. One of 10 December reads version 1 at noon, and version 2 at the close.
  A class query can ask the same, with Legend's own `all(time, day)`.
- **To record a change,** close every row on record whose days it touches, put back the days it leaves alone, and add
  the new row.
- **A change applies from the day it was agreed,** even where it takes effect later: from then on the trade is worth its
  new terms. A new trade's first day is its trade date, and a pair's collateral terms apply from the day they start.
- **Both pairs are needed.** With the recording time alone, 4 December run again on the 14th reads seven trades wrongly,
  two of them not yet done on the 4th.
- **The trade feed writes these rows,** and stamps each time in UTC, as the platform's DateTime already is. Lite's own
  loads keep only the recording pair so far (`2026-12-22-lakehouse-end-to-end.md`).

What is written, and where:

| What happens | What is written |
|---|---|
| The parties change the terms, or agree to end it later | the trade's next version, naming a new contract that states everything still to come |
| It ends today, or is assigned to another bank | the next version, with a quantity of 0. The fee, and a coupon earned and not yet paid, are payments |
| Part of it ends today | the next version, with the quantity that is left. The fee, and the ended part's share of a coupon earned and not yet paid, are payments |
| Part of it will end later | a new contract whose notional falls: the flag, so it is refused until phase 2 |
| We step into another bank's trade | a new trade. A coupon earned before and not yet paid stays with that bank, so it is a payment out |
| A block is shared out to funds | a trade for each fund, and the block's next version with a quantity of 0 |
| It moves to another book | the next version. Its payments are not written again |
| It was booked wrongly | the next version, from the first day it was wrong; and again for each later row with the same mistake |
| It should never have been booked | the next version, cancelled, from its first day |
| A contract was entered wrongly, or a change binds everyone in it | a new version of the contract's terms |

### How a valuation reads them

```
 a valuation: a market and its day, a time --+
 a scenario: shocks -------------------------+--> each curve, shocked --> discount factors, forward rates --+
 a curve model: curves, bindings ------------+                                                              |
                                                                                                            v
 the trades --> their contracts' terms --> coupons (dates only) ----------------------------------------> values
      |                                                                                                     ^
      +--> their own payments, still to come ---------------------------------------------------------------+
      |
      +--> the CSA: the trade's own, else its two entities' --> which curves discount and project
```

- **A trade's value** is its side, times its quantity, times its contract's value, plus its own payments still to come.
  A contract's payouts are stated as its buyer sees them, for a quantity of 1. A cancelled trade has no value, its
  payments included.
- **Results are keyed by** valuation, curve model, scenario, trade, payout and currency. A trade's value is the sum of
  its payouts' and payments', and currencies are not summed until phase 2 brings FX rates. The library returns these
  rows and stores nothing. The pages' three result tables are not their home; one that fits comes when someone stores
  them.
- **Every trade gets a value or is refused by name.** The check starts from `TC_TRADE`'s list, so that a trade whose
  rows never arrived is found too. One query lists a book's refusals, so that a bad trade does not stop the rest.
  Refused are:
  - a trade done and captured by then with no version, one with a day its rows leave out, or one with two rows in force;
  - a trade whose payments, or a contract whose rows, are not as many as it counts, and a price with no payment;
  - a contract with no terms, with the flag, or with a value on a list that version 1 does not price;
  - a book, a counterparty, a side or a status that is not known.
- **A shock is refused** where one curve's point is moved twice, or where the market's curve lacks the point it names.
- **What a trade is comes from `TC_TRADE_VERSION` alone.** The rest of `TC_TRADE` is the trade as it is now, for people.

### What version 1's formulas gain

- **An overnight coupon's growth is P(start)/P(end) only when its index fixes on both days,** and for a coupon under
  way, only when it fixes on the last. Otherwise it is compounded by days. The shortcut is off by up to 0.34 where
  dates move to New York bank days, and 65 where they do not move, against the 0.001 version 1 promises.
- **A first day with no fixing takes the one before it,** as ISDA has it, and a lookback counts from there.
- **A lock-out of n days uses the frozen rate n times,** as ISDA's memorandum and Strata have it. QuantLib uses it n + 1
  times, so a contract's n is QuantLib's n − 1.
- **30E/360 (ISDA) reads the contract's last date,** not a payout's own.
- **Anything else counted back from a closed day,** such as a fixing or a shifted period, starts at the next open one.
  Two business days before Saturday 15 May 2027 is Thursday the 13th. The number of open days so far, less two, gives
  Wednesday.
- **Side and status are read through trade-capture's mapping,** which knows their spellings (`B`, `BOT`), and an unknown
  one is refused. A short sale is a sale: trade-capture's `signedQuantity` has it as a purchase, and is fixed.

### Later phases add tables and columns, and change no key

| Phase | What it adds |
|---|---|
| 2 | a table of dated steps, for a notional, a rate or a spread that changes; bonds, in the same payout tables; FX settlements; quotes, by market, curve and point; a day later than the market's, with the rule that carries a market to it |
| 3 | an option payout and its exercise times; volatility points, keyed as knots are |
| 4 | a credit payout; credit and inflation curves |
| 5 | several exercise times for one option |
| 6 | a scripted payout; a trade's netting set, from legal-netting |

## What it will not do

- **Price more than version 1's products.** Averaging, interpolated odd periods and falling notionals can be stored or
  flagged, and are refused.
- **Notice a term nobody recorded.** The flag is only as good as the booking.
- **Value today's trades on yesterday's curves.** A valuation's day is its market's day. Carrying a market to a later
  day needs a rule, and different rules give different values, so it comes with phase 2's P&L explain.
- **Keep a calendar's history.** A holiday announced later moves a past valuation: by up to 64 on a 10-year swap, and
  976 on its fixed leg alone. That falls short of G10, so it is the user's call. The dates of rule 4 can be added later.
- **Reshape a stress.** `ALL` covers a curve's new points. A steepener names its points, so one added later does not
  move until the stress is restated, nor does a curve that no shock names.
- **Say whether a shock moves a zero rate or a quote.** Version 1's rates factors are zero rates. Phase 2 adds quotes,
  and a column to tell them apart.
- **Change `core-instrument`.** The compiler's stress model is linked to it. Its swap columns stay as a headline, and
  pricing never reads them.

## Considered, and not chosen

- **A changed contract as a new version of its own terms.** It would change every other trade in the contract. A swap
  sold to a client and cleared would end at the clearing house too, on the day the client ended it.
- **Payouts by trade and version.** It works for swaps, but every trade in a bond would copy the bond's terms, and a
  corrected bond would be corrected in each.
- **One time on each row,** when it was recorded. Simpler, but it reads the past wrongly (above).
- **Rows that are only ever added, the last one winning.** Simpler to write. But every reader must first find the last,
  and one that picks a book before that counts a moved trade in both. It also takes 64 ms and not 6 to find a book's
  trades among a million.
- **A project of its own for terms,** as the first draft had. Only pricing reads them. The calendar tables stay in
  pricing for the same reason.
- **A column for each of the 35 or so terms the other systems hold.** Version 1 would only refuse most of them. The flag
  does that now, and each gets its column in the phase that prices it.
- **Refusing a trade that has legs,** and keeping `TC_TRADE_LEG`. A swap's terms would still have a second home.

## The proof

- **Before building,** in the record:
  - 73 kinds of trade, and 19 things that happen to one, such as being ended, cleared or half loaded: 80 priced exactly
    from these columns, 12 refused by name, none wrong;
  - the dates two filed contracts print (61 of 61, and 60 of 61, where the bank's own calendar differs), and all 12 of
    dunstanm's frozen schedules (#441);
  - these tables, built in a scratch copy of `projects/`: all 60 projects compile together. Fourteen trades that change,
    read by six valuations, come out right through lite, and so do the refusals, a stress on a curve with a new point,
    and one index at two clearing houses: the same rows on DuckDB, H2 and SQLite.
- **In the tables' PR:**
  - every project compiles alone, and all of them together;
  - `PricingTablesTest` books those trades, reads every column back with a value of its own, and runs the history cases;
  - its own expected answers change, since its tables do. No other test's does.
- **In version 1's PRs:** those 80 against QuantLib, the 12 refusals, and dunstanm's frozen cases.

## Tier and landing

- **Tier 2:** a design. It lands on the user's word, with the two signed pages amended to match.
- **Then one PR changes the tables,** with no valuation. dunstanm stays the author of what they wrote.
- **Then version 1's three PRs,** swaps from their own terms first, so that lite prices from these tables at once.

## Questions for dunstanm

1. Terms by contract and not by trade: does anything on a desk need them by trade?
2. Projection curves by CSA: is that how a desk tells clearing houses apart?
3. Lock-out: is ISDA's count of days the one to store? #441's `LOCKOUT_3B` would then be a contract's 4 days.
4. All three filed contracts we found have a falling notional or an averaged rate. Should either come before phase 2?
   Should an Australian FRA, or an odd period's rate between two tenors?
5. The names, here and in #436.
