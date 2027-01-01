# pricing

Layer 3. Depends on **core-book**, **core-calendar**, **core-instrument**, **market-data**, **risk-core** and
**trade-capture**. Package root `pricing::`, prefixes `PR_` / `Pr_` / `pr`. Contracts as payouts, booked cashflows, the
calendars their dates roll on, and what the trades in them are worth. The designs are `docs/designs/2026-12-22-pricing-data-model.md` for the tables, and
`docs/designs/2026-12-21-pricing-and-risk-architecture.md` and `docs/designs/2026-12-20-pricing-v1-linear-rates.md`; the
booked cashflows are dunstanm's, from #108.

| element | kind | note |
| --- | --- | --- |
| pricing::values | function | `(valuations, trades, model)`: what each trade is worth at each valuation under a curve model, by payout and by payment of its own: VALUATION_ID, MODEL_ID, TRADE_ID, PART (PAYOUT, PAYMENT), PART_ID, CCY, VALUE. A trade it cannot value stops the query, by name |
| pricing::deltas | function | the same three: what each trade gains as the zero rate at one point of one curve rises by a basis point: VALUATION_ID, MODEL_ID, TRADE_ID, CURVE_ID, PILLAR, CCY, DELTA |
| pricing::results | function | the same three: values and deltas from one run, told apart by MEASURE (VALUE, DELTA). A delta's PART is its curve, and its PART_ID the pillar |
| pricing::scenarioValues | function | `(valuations, trades, sets, model)`: what each book is worth at each valuation under each scenario of the sets asked, by currency, beside what it is worth under the set's base scenario, and the gain from the one to the other: VALUATION_ID, MODEL_ID, SCENARIO_SET_ID, SCENARIO_ID, BOOK_ID, CCY, VALUE, BASE_VALUE, PNL |
| pricing::refusals | function | `(valuations, trades, model)`: the trades they would refuse, each with a REASON from a fixed list and its DETAIL |
| pricing::cashflows | function | `(valuations, contracts)`: what each contract still pays after each valuation's day, a row a cashflow, in PR_CASHFLOW's columns after VALUATION_ID. No curve or fixing is read. Terms it cannot use stop the query, by name |
| pricing::calendarDays | function | `(first, last)`: the rows of PR_CALENDAR_DAY for every calendar and joint calendar |
| pricing::PrTerms | class | one version of an instrument's terms, with Legend's business and processing dates, how many rows state it, and whether it has a term the tables do not hold; `instrument`, `payouts`, `cashflows` |
| pricing::PrPayout | class | one payment obligation of an instrument: its kind and its direction (+1 received, -1 paid); `ratePayout`, `amountPayout` |
| pricing::PrRatePayout | class | a leg of coupons: schedule, payment, day count and rate; `index` |
| pricing::PrAmountPayout | class | a known amount on a date |
| pricing::PrCashflow | class | a cashflow another system resolved; `index` |
| pricing::PrJointCalendar | class | a joint calendar and one calendar it joins; `joinedCalendar` |
| pricing::PrCalendarDay | class | one day of one calendar: its number among the business days, and its date under each convention |
| pricing::PrPayoutKind | enum | RATE, AMOUNT |
| pricing::PrFrequencyUnit | enum | WEEK, MONTH, TERM (one period from start to end) |
| pricing::PrRollRule | enum | DAY, MONTH_END, IMM, NONE |
| pricing::PrPaymentTiming | enum | PERIOD_END, PERIOD_START_DISCOUNTED (an FRA's), PERIOD_START_DISCOUNTED_AFMA* (an Australian one's) |
| pricing::PrStubRate | enum | what sets an odd period's rate: INDEX, INTERPOLATED* |
| pricing::PrOvernightMethod | enum | COMPOUNDED, COMPOUNDED_WITH_SPREAD*, AVERAGED* |
| pricing::PrCouponType | enum | a booked cashflow's: FIXED, TERM_INDEX |
| pricing::Store | store | PR_TERMS, PR_PAYOUT, PR_RATE_PAYOUT, PR_AMOUNT_PAYOUT, PR_CASHFLOW, PR_JOINT_CALENDAR, PR_CALENDAR_DAY; includes its five dependencies' stores |
| pricing::Mapping | mapping | sets `prTerms`, `prPayout`, `prRatePayout`, `prAmountPayout`, `prCashflow`, `prJointCalendar`, `prCalendarDay`; includes its five dependencies' mappings |

A value marked * can be stored, and version 1 of pricing refuses it by name.

Joins: `Pr_TermsInstrument`, `Pr_TermsPayout`, `Pr_TermsCashflow`, `Pr_PayoutRate`, `Pr_PayoutAmount`, `Pr_RateIndex`,
`Pr_CashflowIndex`, `Pr_JoinedCalendar`.

## Valuing trades

```
// once, before anything is valued: the days that dates roll on
|pricing::calendarDays(%2020-01-01, %2075-12-31)->write(#>{pricing::Store.PR_CALENDAR_DAY}#)

|pricing::values(#>{risk_core::Store.RSK_VALUATION}#->filter(v|$v.VALUATION_ID == 'CLOSE'),
                 #>{trade_capture::Store.TC_TRADE}#->filter(t|$t.TRADE_DATE > %2026-01-01), 'MAIN')
```

- **Pass the two tables,** filtered as you like.
- **A trade not done by then, or cancelled, has no row.** One of quantity 0 has only its payments.
- **Values are in each payout's own currency,** and are not summed across currencies.
- **Priced so far:** swaps, FRAs and deposits: fixed, term-rate and overnight legs, known amounts, cashflows that another
  system booked, and a trade's own payments.
- **An overnight rate may be read some days early** (`LOOKBACK_DAYS`), with the days that weigh it moved too
  (`IS_OBSERVATION_SHIFT`; ISDA's observation period shift). A lookback without that shift, and a lock-out, are refused
  (`UNPRICED_TERMS`), and so is a shifted period that lies on closed days alone, which has no days to read
  (`INVALID_PAYOUT`).
- **The reasons a trade is refused for** are listed in the version 1 design, under Refusals.

### What a basis point is worth

```
|pricing::deltas(#>{risk_core::Store.RSK_VALUATION}#->filter(v|$v.VALUATION_ID == 'CLOSE'), #>{trade_capture::Store.TC_TRADE}#, 'MAIN')
  ->groupBy(~[CURVE_ID, PILLAR, CCY], ~DELTA: d|$d.DELTA : y|$y->sum())
```

- **A delta is exact:** the derivative of the trade's value by that point's zero rate, times 0.0001, whether the curve
  holds zero rates or discount factors. No curve is moved and priced again.
- **Traders know it as DV01 by tenor** (bucketed DV01). The sign is what the trade gains when the rate rises, as in ISDA's
  margin model, which calls it PV01. Some quote DV01 for a fall, with the opposite sign.
- **A book's deltas are its trades', added up,** as above. Added over every point, a trade's are what it gains if every
  point's zero rate rises by a basis point, to first order.
- **Ask `results` where you want both.** Values and deltas share all but the last step: on 10,000 swaps in a DuckDB file
  (4 cores), values took 0.6 s, and values with 96,000 deltas 0.9 s.

### What a bad day would cost

```
|pricing::scenarioValues(#>{risk_core::Store.RSK_VALUATION}#->filter(v|$v.VALUATION_ID == 'CLOSE'), #>{trade_capture::Store.TC_TRADE}#,
                         #>{risk_core::Store.RSK_SCENARIO_SET}#->filter(s|$s.SCENARIO_SET_ID == 'PAST DAYS'), 'MAIN')
```

- **A scenario is risk-core's:** shocks, each to a rates factor at one point of its curve (its `PILLAR`), or at `ALL` of
  them. The zero rate there rises by a number of basis points (`ABSOLUTE`, `BP`), or by a part of itself (`RELATIVE`,
  `PCT`). What no shock names stays. A past day's moves are a scenario, and so is every rate up 1%.
- **Every trade is repriced,** and none estimated from its deltas: a book is worth what its trades come to, each priced on
  the moved curves, to rounding. On 10,000 swaps in a DuckDB file (4 cores), 60 scenarios took 0.8 s and 520 took 1.3 s.
- **A book has a row in each currency where something is still to be paid.** Where all of it was paid, `values` says 0
  and the book has no row.
- **PNL is the value less the base scenario's.** A set names its base, which is valued whether or not it is a member too.
  One with no shocks is the market as it is.
- **What it cannot apply stops the query, by name:** a shock (`INVALID_SHOCK`), a scenario that is not on file
  (`MISSING_SCENARIO`), or a trade that `values` would refuse.
- **Which points cost it** is for the deltas to say: each point's, times its move. What they leave over is curvature.

### What a contract still pays

```
|pricing::cashflows(#>{risk_core::Store.RSK_VALUATION}#->filter(v|$v.VALUATION_ID == 'CLOSE'),
                    #>{pricing::Store.PR_TERMS}#->filter(t|$t.INSTRUMENT_ID == 'SWAP-1')->select(~[INSTRUMENT_ID]))
```

- **Pass the valuations and the instruments.** A valuation gives the day, and the time the terms are read as known at.
- **A row is a cashflow paid after that day,** as `PR_CASHFLOW` holds one: when it accrues and is paid, the part of a
  year it lasts, its notional, and what its rate is read over. No curve and no fixing is read, so it says no amount for
  a floating rate.
- **`COUPON_TYPE` says what its rate is.** `FIXED` and `TERM_INDEX` are as a booked cashflow's. `OVERNIGHT_INDEX` is
  compounded from `OBS_START_DATE` to `OBS_END_DATE`: the period's own days, or the days its shift moves them to. `FRA`
  is paid at its period's start, discounted at its own rate, against `FIXED_RATE`.
- **A known amount** is `FIXED` for a year at a rate of 1, over the day before the day it is paid, open or closed.
- **Cashflows that another system booked** are given as they stand, each held to what `values` holds it to.
- **A `FIXED` or `TERM_INDEX` row can be booked back,** as a row of `PR_CASHFLOW`, and is worth what its payout was.
- **Terms that cannot be used stop the query,** with the reason `values` gives. What only a market lacks, a curve or a
  fixing, stops nothing here.

### On a DuckDB file

The file holds `pricing::Store`'s tables, with their keys. A book of swaps fills these:

| tables | what they say |
| --- | --- |
| TC_TRADE, TC_TRADE_VERSION, TC_TRADE_PAYMENT | the trades, what each was from which day, and its own payments |
| CB_BOOK, TC_COUNTERPARTY, TC_ENTITY_CSA | who faces whom, and under which collateral terms |
| PR_TERMS, PR_PAYOUT, PR_RATE_PAYOUT | each swap's terms, and its two legs |
| MD_RATE_INDEX, MD_FIXING | each index's conventions, and its fixings so far |
| MD_MARKET, MD_CURVE, MD_CURVE_KNOT, MD_DISCOUNT_BINDING, MD_INDEX_BINDING | each market's day, its curves, and which of them discounts a currency or gives an index |
| CC_CALENDAR, CC_HOLIDAY, PR_JOINT_CALENDAR | weekends, holidays, and calendars joined |
| RSK_VALUATION | what to value at: a market, and a time |
| RSK_RISK_FACTOR, RSK_STRESS_SCENARIO, RSK_SCENARIO_SET, RSK_SCENARIO_SET_MEMBER, RSK_SCENARIO_SHOCK | for scenarios: each curve's factor, what moves it, and the scenarios valued together |

From Python, in this repository's folder, with lite's package (`python/README.md`) and DuckDB's:

```python
import pathlib
import duckdb
import legend_lite as ll

DESK = """
###Connection
RelationalDatabaseConnection desk::File
{
   store: pricing::Store;
   type: DuckDB;
   specification: DuckDB { path: 'swaps.duckdb'; };
   auth: Test;
}
###Runtime
Runtime desk::Runtime
{
   mappings: [ pricing::Mapping ];
   connections: [ pricing::Store: [ environment: desk::File ] ];
}
"""
PROJECTS = ["core-book", "core-calendar", "core-instrument", "core-party", "core-price", "market-data", "risk-core", "trade-capture", "pricing"]
model = ll.HeldModel("\n".join(f.read_text() for p in PROJECTS for f in sorted(pathlib.Path("projects", p).glob("*.pure"))) + DESK)
db = duckdb.connect("swaps.duckdb")
for setting in ll.session_setup("DuckDB"):
    db.execute(setting)

def sql(query):
    return model.plan(ll.parse(query), "desk::Runtime").sql

# once: the days that dates roll on
db.execute("INSERT INTO PR_CALENDAR_DAY BY NAME " + sql("|pricing::calendarDays(%2020-01-01, %2075-12-31)"))

values = db.execute(sql("""|pricing::values(#>{risk_core::Store.RSK_VALUATION}#->filter(v|$v.VALUATION_ID == 'CLOSE'),
                                            #>{trade_capture::Store.TC_TRADE}#, 'MAIN')""")).df()
```

Lite's server answers the same queries over the same model text, and runs the write above as it stands (`README.md`, Run the Server).

## How a product is booked

| Product | Payouts |
| --- | --- |
| swap | 2 rate, one of each direction |
| FRA struck at K | 1 rate: frequency `TERM`, timing `PERIOD_START_DISCOUNTED`, fixed rate K and an index; direction 1, so that its buyer gains where the index fixes above K |
| deposit | 1 rate (frequency `TERM`) and 2 amount: the principal out, and back |
| bond | 1 rate and 1 amount: the principal back |
| anything another system has turned into cashflows | none: a row of `PR_CASHFLOW` for each cashflow |

### Cashflows that another system booked

`PR_CASHFLOW` holds a contract's cashflows as another system worked them out, in place of payouts or beside them. It takes
any contract of fixed and term-rate coupons, one that payouts do not hold among them, as an amortising swap.

- **One pays `NOTIONAL` × `DCF` × its rate** on `PAY_DATE`, in `CCY`. The buyer receives it where `PAY_RECEIVE` is 1, and
  pays it where that is -1.
- **`COUPON_TYPE` says what its rate is.** `FIXED` is `FIXED_RATE`. `TERM_INDEX` is `RATE_INDEX`'s rate from
  `OBS_START_DATE` to `OBS_END_DATE`, `OBS_DCF` of a year, plus `SPREAD`. The index's rate is the one fixed on
  `FIXING_DATE`, or on `OBS_START_DATE` where that is empty.
- **Its dates and parts of a year are taken as they stand.** No calendar is read.
- **A repaid principal** is a `FIXED` one with a `DCF` and a rate of 1.
- **A leg's cashflows are one part** of the trade's value: `PART` is `PAYOUT`, and `PART_ID` is their `LEG_ID`. A leg
  with the id and the currency of one of the contract's payouts is one part with it: give it an id of its own to see
  it apart.
- **One paid on or before the market's day** is worth nothing. It is not checked, and no curve or rate is read for it.
  Any other that is wrong is refused by its number (`INVALID_CASHFLOW`).

## Conventions

- **Terms belong to the instrument,** and a trade names it (`TC_TRADE_VERSION.INSTRUMENT_ID`), with its side and its
  quantity. A swap trade is a quantity of 1 in its own instrument.
- **A new version of the terms** corrects them, or states a change that binds everyone in the contract. What one trade's
  parties agree is that trade's next version, which names a new instrument.
- **Nothing defaults:** a payout states every convention it uses. A column is null only where another says it has no
  meaning: a frequency's length at `TERM`, a roll day where the rule is not `DAY`, a spread on a fixed coupon, a
  lookback on a rate that is not overnight.
- **A term these tables do not hold** sets `HAS_OTHER_TERMS`, so the contract is refused and not mispriced.
- **A payout's amounts are unsigned:** its direction is `PR_PAYOUT`'s, as the instrument's buyer sees it.
- **A trade's CSA** is its own (`TC_TRADE_VERSION.SIDE_LETTER_CSA`), else its two entities' (`TC_ENTITY_CSA`), so no
  table here holds one.
- **`PR_CALENDAR_DAY`** is built once, from core-calendar's weekends and holidays. A date is unadjusted by not being
  looked up. The calendars must reach every day a leg still turns, fixes or pays on, and about a year and a half back
  from the market's day for a yearly leg under way. To reach further, empty the table and build it again: its open days
  are numbered from its first, and a calendar with a day or a number twice is refused, as is one with a day lost.
