# Price linear rates books and their curve risk in the database: pricing version 1 (2026-12-20)

**Signed off:** the user, 2026-12-21: "Yes but we don't need a crazy audit of the design, if we want we can do a quick
pass here if the design and plan - then I would go straight to the spikes to actually see if this can be built for
real", to "Do you sign off both pricing pages, so I can post a note to Dunstan on #108 that we've started and then build
in the order above?" It signs off this page and the architecture page together.

**Amended 2026-12-22** with those of dunstanm's review points on #404 that reach version 1: a day count reads its
period, and a trade's CSA comes from its two legal entities unless the trade has its own. Signed off by the user,
2026-12-22: "Yes to all", to "Shall I add points 1 to 5 to the design on #404, review it, merge it into main, and
post this reply to dunstanm there?"

**Amended 2026-12-22** by `2026-12-22-pricing-data-model.md` (the data-model page below), which now holds the tables,
and which found places where a formula here was not exact. Swaps from their own terms now come before booked
cashflows. Signed off by the user, 2026-12-22: "Yes sign off with swaps first and ask Dunstan", to "Do you sign
off #442 with swaps priced first, and shall I post its five questions to dunstanm there?"

**Amended 2026-12-22** with what building the first part showed: H2 cannot run the library ("Where it runs"), a
valuation whose market is not on file is `MISSING_MARKET`, `MISSING_VERSION` says what #446 built, a fixing no days
before a closed day is on the last open one, and `DUPLICATE_KEY` covers any row that is there twice. Signed off by the
user, 2026-12-23: "Yes", to "Do you accept these five corrections to the pricing page, so I can record your yes there
and merge #449 into main once its checks pass?"

**Amended 2026-12-23**: risk on swaps comes before the rest of version 1's products ("Tier and landing"). Signed off by the
user, 2026-12-23: "Yes risk on swaps next, let's get swaps working end to end then we move on to harder products", to
"Shall I build risk on swaps next, before the other products?"

**Amended 2026-12-23** with what building it showed: values and deltas come from one run (`results`), a book's deltas are
its trades' summed, QuantLib's own bumps are the check, and SQLite is not asked for deltas. Signed off by the user,
2026-12-23: "Yes accept", to "Do you accept these four changes to the pricing page, so I can record your yes there and
merge risk on swaps (PR #460) into main?"

**Amended 2026-12-23** with what building the scenario sets showed: one form serves every kind of row ("Scenario sets"), a
scenario not on file is refused (`MISSING_SCENARIO`), and SQLite is not asked for scenarios. On the user's go-ahead for
the bad-day view they feed, 2026-12-23: "Yes bad day and dv01 by tenor? [...] Then harder products", to "Shall I finish
swaps with a bad-day view first, or go straight to the harder products?"

**Amended 2026-12-23** with what building FRAs showed: under a scenario, an FRA still to fix is the one row that is not that
form ("Scenario sets"). On the user's go-ahead for the harder products, 2026-12-23: "Then harder products", to the same
question.

**Amended 2026-12-24** by `2026-12-23-a-class-step-is-written-once.md`: a step that reads a mapped class is written once
too ("The speed rules", 5). Signed off by the user, 2026-12-24, with that page: "Yes do it".

**Amended 2026-12-24**: version 1 prices an overnight rate read early with its observation shift. A lookback with no
shift and a lock-out wait for floating-rate bonds, the contracts that use them, and are refused by name until then
("Three steps", "What it will not do", "The proof", "Tier and landing"). Signed off by the user, 2026-12-24: "Yes do
it", to "Do you approve all four?", of which the second was "Leave two rare overnight variants for later: a lookback
without the matching day shift, and a lock-out."

**Amended 2026-12-24**: `INVALID_PAYOUT` is also for two things an overnight leg's terms can say ("Refusals"). Signed
off by the user, 2026-12-24: "Only the sentence", to "Do you approve these three changes to that page: (1) add one
sentence for two new refusals (a shifted period with no days to read, and overnight terms on a rate that is not
overnight); (2) leave the one Snowflake run for later; (3) leave the `cashflows` export for later?" The Snowflake run
and the `cashflows` export stay as this page has them.

This page is version 1 of pricing in lite, and phase 1 of the architecture page,
`2026-12-21-pricing-and-risk-architecture.md`. It was first written on 2026-12-20 and revised on 2026-12-21 to fit that
page. The work starts with the architecture page's spikes. dunstanm's review continues alongside them, and can still
change this page. It starts from dunstanm's #96, #107 and #108, and from the clean-sheet view and measurements in
`docs/records/pricing-2026-12-20/`.

It keeps #108's ideas: curve models by `MODEL_ID`, the discount curve chosen by currency and `CSA`, a valuation that
names its market and its time (#108's scenario), curve choice as data, and refusals by name. It moves #108's tables to
the projects the architecture page gives them, and changes how the numbers are computed. It adds what #108 leaves to
later slices or to Python: cashflows from trade terms, adjoint curve risk, and scenario sets valued in one query.

## The problem

Lite has no pricing. dunstanm's PRs want rates products, multi-curve discounting, scenarios, calibration, swaptions
and risk in lite:
- **#96** interprets op-code tables inside SQL. That is a second evaluator, against G1.
- **#108** (slice 2a, a draft) is an ordinary Pure project, `projects/pricing`. It prices dated cashflow rows under
  curve knots and gets risk from bumped scenarios. Its ideas are right, but its SQL is not lean:
  - It is 27.5 KB on DuckDB.
  - Its checks live inside the values it computes: a `fail` in each refused value's column, and `isFinite` on each
    interpolation's inputs.
  - Each bump is a market of its own, priced cashflow by cashflow.
  - Schedules, calibration and risk engines go to a Python library in later slices: about 10,400 lines, by its
    appendix.
- **#107** is `erf`, ruled (S308). Options need it; version 1 does not.

The record's probe (`main` of 2026-12-20) shows that lite can do this as it stands. Four of the prototypes' queries,
and a fifth that builds schedules, were written in Pure. Lite planned all five with no compiler change, and every answer
matched the QuantLib-checked hand-written SQL to rounding. On DuckDB 1.5.6, lite's time against the hand-written SQL's:

| Query | Lite | Hand-written |
|---|---|---|
| PV of 10,000 swaps (652,455 cashflows) | 24.6 ms | 22.3 ms |
| The book's curve deltas | 41.9 ms | 39.3 ms |
| A bootstrap of 1,000 curves | 123.6 ms | 109.3 ms |
| The schedules of 10,000 legs (619,600 periods), adjusted on a calendar table | 67.0 ms | 95.8 ms |

## The rulings it rests on

- **The architecture page** (`2026-12-21-pricing-and-risk-architecture.md`): trades as payouts, conventions as data
  from closed lists, a `market-data` project, risk-core's scenarios, and exact risk by the chain rule. The two pages are
  signed off together.
- **The world-map tenet:** a product is a program in Pure. There are no pricing natives, no interpreter and no Java.
- **Tenet 1 of the six:** the database computes every price and every risk number.
- **G1:** one road. QuantLib stays outside lite, as the reference checkouts do: its answers are test input, frozen in
  the repository, and nothing in lite or its tests runs it.
- **Invariant 4:** no fallbacks. Bad input is refused by name, never priced as zero, dropped or defaulted.
- **G10, determinism:** everything a valuation reads keeps its history, so a past one reruns to the same answer. A
  holiday announced later is the one exception (the data-model page).
- **#TS's lean SQL:** `2026-12-12-ts-lean-sql.md`, and a check once a line, in the line's own filter
  (`2026-12-13-ts-line-check-once.md`). SQL size pins only go down.
- **The project contract** (`projects/CONTRACT.md`): the library is compiled there, and an integration test that loads
  its data runs it, as #108's does.
- It changes no ruling, and it adds no difference from legend-engine.

## The approach

### The products

- Swaps of a fixed rate against a term rate, and of a fixed rate against an overnight rate.
- Basis swaps: two floating payouts.
- FRAs: one term-rate period, settled at its start.
- Deposits: one fixed-rate period, with the principal out and back.
- Booked cashflows (#108's `PR_CASHFLOW`), for a book whose cashflows another system made.

### The data

**The tables are the data-model page's,** and each is described in its project's store. In short:
- **market-data** (new, prefix `MD_`; it reads core-calendar, and core-fx from phase 2): rate indices with their
  conventions, fixings, markets and their days, and #108's curves, knots and bindings. A curve says once what its knots
  hold, its interpolation and its rule after the last knot, so mixed methods cannot be written. `LAYER_ID` is reserved,
  and only `BASE` is allowed: phase 2's calibration keys its unknowns by it from the start.
- **risk-core** (extended): valuations, scenario sets, and shocks by pillar. Version 1 applies a shock to a rates
  factor's pillars, on their zero rates: an absolute shift in basis points (`ABSOLUTE`, `BP`) or a relative one in
  percent (`RELATIVE`, `PCT`). A rates factor's `CURVE_NAME` is the curve's `CURVE_ID`, and a pillar is its tenor code.
- **trade-capture and core-book** (extended): each trade's history, its own payments, and the CSA that picks its curves,
  by the architecture page's rule.
- **pricing** (#108's project, reshaped, prefix `PR_`; it reads core-calendar, market-data, risk-core and
  trade-capture): contracts' terms as rate and amount payouts, #108's booked cashflows beside them, and the calendar
  tables.
  - A booked cashflow has no `CSA` of its own: a trade has one, by the rule above.
  - **`PR_CALENDAR_DAY`** has one row for each calendar and date: the date's adjustment under each business-day
    convention, and its business-day number. It is built once, from core-calendar's weekends (`CC_CALENDAR`) and
    holidays (`CC_HOLIDAY`). A joint calendar is listed with the calendars it joins, and gets rows like any calendar: a
    business day in each.

### Conventions

- **Every convention is a column, from a closed list:** a Pure enumeration with an enumeration mapping. Nothing
  defaults: a payout states every convention it uses, and a missing or unknown value is refused by name.
- **Version 1's lists are the architecture page's phase 1 lists.** Three details are version 1's:
  - **A term-rate coupon's forward spans the index's own period:** from its fixing's value date, for one index tenor,
    by the index's conventions, as the contract fixes it. QuantLib's default approximates it over the coupon's own
    period (its par coupon); the frozen cases set QuantLib to the index's period (its indexed coupon).
  - **A stub's rate is the index's own.** A rate interpolated between two tenors can be stored, and is refused.
  - **An overnight spread is added after compounding** (ISDA's spread exclusive). A compounded spread can be stored, and
    is refused.
- **Two rules are #108's, the same for every trade:** a cashflow paid on or before the valuation date is excluded
  (QuantLib's default too), and before a curve's first knot its zero rate is flat.

### What is known

- **A fixing is known when it reached us at or before the valuation time.** The latest by then is used, so a correction
  counts from its own time, and a past valuation reruns to the same answer.
- **A fixing dated before the valuation date must be known,** or its coupon is refused (`MISSING_FIXING`).
- **The valuation date's own fixing is used if known, and forecast if not.** This is QuantLib's rule.
- **An overnight index published the next business day** (SOFR, €STR, SONIA) therefore needs a valuation time after
  that day's publication.

### Three steps, split by what depends on dates alone

1. **Resolve: payouts to primitive rows.** This depends on dates only.
   - A payout's periods come from a range over its periods, flattened (`lateral` and `flatten`), and rolled by months.
   - Each date is adjusted by an equality join to `PR_CALENDAR_DAY`. A date n business days later is an equality join
     on its business-day number, among business days alone. One n business days earlier is counted from the date itself
     where it is a business day, else from the next one; and none earlier than a closed day is the last open one, as
     QuantLib has it. A lookback is counted from the day whose fixing it replaces.
   - Accruals are date arithmetic, one formula per day count, over the period: its dates, and whether it ends on the
     contract's termination date, which is the last end of any of its payouts.
   - A stub is the period before the first regular date, or the one after the last.
   - Each period becomes a primitive row: a fixed coupon, a term-rate coupon, an overnight compounded coupon or an
     FRA's settlement. Each amount payout becomes a known amount. Booked cashflows enter here, as primitive rows.
   - An overnight coupon with a lookback and no shift, or with a lockout, or that starts or ends on a day its index does
     not fix, becomes one row a day, since its compounding no longer telescopes. Version 1 refuses the first two.

   The probe planned the periods, the adjustment and two day counts this way.
2. **The static half** depends on dates only. It is computed once for each valuation date and market:
   - the distinct dates the book asks of each curve;
   - each date's segment and weight, from one window pass over the knots and one as-of join (#108's lookup uses a
     range join);
   - each date's year fraction from the valuation date;
   - for a scenario set, the book's primitive rows summed by their date tuples.
3. **The warm half** depends on rates:
   - each market's knot values, moved by each scenario's shocks;
   - each asked date's discount factor, by an equality join to its segment's two knots;
   - each primitive row's or tuple's value, summed to the result's grain.

### Values

Values are written once, in #108's integrated-rate space, where I(t) = −ln P(t) and t is ACT/365F time from the
valuation date. A knot holding a zero rate z enters as z·t, and one holding a discount factor P as −ln P. N is the
notional and A an amount, each signed by direction; P<sub>d</sub> is the discount curve and P<sub>p</sub> the
projection curve.
- **A known amount** A is A·P<sub>d</sub>(pay).
- **A fixed coupon** is N·K·τ·P<sub>d</sub>(pay).
- **A term-rate coupon** is N·τ·(F + s)·P<sub>d</sub>(pay). Here
  F = (P<sub>p</sub>(s′)/P<sub>p</sub>(e′) − 1)/τ<sub>obs</sub> over the index's period (s′, e′), with
  τ<sub>obs</sub> its year fraction by the index's day count; or the fixing, once known.
- **An overnight compounded coupon** is N·((C − 1)·τ/τ<sub>C</sub> + s·τ)·P<sub>d</sub>(pay). C is the growth over the
  days that weight it: the shifted period's under an observation shift, else the accrual period's. τ<sub>C</sub> is
  that period's year fraction by the index's day count, so (C − 1)/τ<sub>C</sub> is the compounded rate, and τ accrues
  it. The ratio is 1 where the two periods have the same number of days and the coupon's day count is its index's.
  - For a future period, C = P<sub>p</sub>(s′)/P<sub>p</sub>(e′) over that period, where its index fixes on both days.
  - For a period under way, C = exp(Σ ln(1 + r<sub>i</sub>δ<sub>i</sub>)) over its known fixings, times
    P<sub>p</sub>(v)/P<sub>p</sub>(e′), where v is the first date not yet fixed, and its index fixes on e′.
  - Otherwise, and with a lookback and no shift or with a lockout, C = Π (1 + r<sub>i</sub>δ<sub>i</sub>) over every
    day, each r<sub>i</sub> a known fixing or a daily forward. A first day with no fixing takes the one before it. A
    lockout of n days uses its frozen rate n times, as ISDA counts it.
- **An FRA** pays N·τ·(F − K)/(1 + τ·F) at its start, so its value is that times P<sub>d</sub>(start). F is a
  term-rate coupon's forward. This is QuantLib's `ForwardRateAgreement`, given its start alone. Given both dates, that
  approximates the rate over the FRA's own period.

### Risk: curve deltas by adjoint, checked by bumps

A value's delta to a knot is the chain
∂V/∂z<sub>k</sub> = Σ<sub>d</sub> ∂V/∂P(d) · ∂P(d)/∂z<sub>k</sub>. It is taken against the knot's
zero rate, per basis point, whatever the knot holds:
- **∂V/∂P(d)** is each primitive's closed-form sensitivity to each discount factor it reads.
  - A known amount and a fixed coupon read one.
  - A term-rate coupon or an FRA still to fix reads three, as does an overnight coupon that telescopes.
  - An overnight coupon compounded by days reads one a day.

  Each is written in Pure beside the primitive's value.
- **∂P(d)/∂z<sub>k</sub>** is a date's weight on its segment's two knots, times its discount factor. For log-linear
  discount factors it is −P(d)·w·t<sub>k</sub>. Each method's weight is written once, beside its interpolation.
  - Before the first knot, the first knot carries it.
  - After the last knot, the last knot carries it under a flat zero rate, and the last two under a flat forward rate.
- **The order is adjoint:** a period's sensitivities to the days it reads are worked out once, however many legs share the
  period, and joined once to those days' weights. Then they are summed by trade and knot.

The output is a delta per (valuation, model, trade, curve, pillar, currency), per basis point. Gamma and quote (par)
deltas are not in version 1.
- **A book's deltas are its trades' summed,** a `groupBy` over them. Summing the book before the last step, as this page
  first had it, was no faster on 10,000 swaps: 0.73 s both.
- **Values and deltas come from one run,** `results`. They share every step but the last, and the deltas need the same
  checks, since a trade that cannot be valued must stop them too.

### Scenario sets: the book by date tuples

The book's value under a scenario is a sum, over its primitive rows, of a coefficient times a function of discount
factors at the row's dates. Sum the coefficients by date tuple first (the primitive's kind, its curves and its dates):
- The prototype's 6.5 million cashflows of 100,000 swaps became 10,500 tuples.
- 61 revaluations then took 168 ms on DuckDB 2.0.1 instead of 4.4 s, and 192 ms instead of 5.5 s on 1.5.5.

One form serves every kind but one. A row is a sum of parts, each a number times P(paid) × P(from) / P(to): a known amount's
three days are the one it is paid on, and an overnight coupon that starts or ends on a day its index does not fix is up to
four parts. So a tuple is three days, each on its curve. An FRA still to fix is worth N·P(paid)·(1 - (1 + τ·K)/(1 + τ·F)):
one part of that form, and one that moves as P(paid)/(1 + τ·F), where F comes from the tuple's other two days. Its tuple
holds τ too, as a share of its index's own period.

Built, 10,000 swaps whose days are spread over 30 years are 44,000 tuples, and 60 scenarios take 0.8 s on DuckDB with 4
cores, where valuing the book once takes 0.5 s.

The tuples depend on the book and the valuation date alone, and the weights on the market's knot dates, so every
scenario of a set shares both. A scenario's P&L is its value less its set's base scenario's.

Per-trade values under many scenarios are not factored. They are the deltas' job, or cashflows times scenarios when
asked.

### The speed rules, written in from the first commit

1. **A join key is never optional.** Declare every key `NOT NULL` or `PRIMARY KEY` in the store: such a column is
   `[1]` (`StoreCompiler`). Read a computed or optional key with `->toOne()`.
   - `==` then writes a plain `=`. On `[0..1]` keys it writes `IS NOT DISTINCT FROM`, which is Pure's meaning of `==`
     there.
   - The probe measured the difference on DuckDB: PV 23.7 → 21.5 ms, deltas 36.0 → 33.2 ms.
   - On Postgres, `IS NOT DISTINCT FROM` rules out a hash join (known, not measured).
2. **Dates once.** The warm half reads no date. The static half gives it keys and weights, read by equality joins.
3. **Risk by adjoint, and scenario sets by date tuples.** Bump-and-reprice is the tests' check, never the product's
   path.
4. **Intermediates are extend columns.** Each discount factor, forward rate and coupon is a named column of an extend,
   never a `let` inside a row's lambda.
   - Lite writes a row-level `let` out at every read today.
   - A column's repeated reads are bounded by the fold budget: 100 nodes a pass (`Fold.Budget`).
5. **Each relation once.** An input read more than once is a relation `let`, which lite writes as one CTE.
   - Inputs are read through their stores' table accessors (`#>{pricing::Store.PR_RATE_PAYOUT}#`).
   - A step that reads a mapped class is shared too (`2026-12-23-a-class-step-is-written-once.md`), as #108's appendix
     asked (point 10 of its review).
6. **Inputs are checked once, where they are first read.** Each check is a filter that is true or raises the named
   refusal, as #TS's `lines::once` is, and duplicates are counted by key.
   - No computed value carries a check.
   - Nothing checks finiteness after the inputs.
7. **Size and time are measured.** SQL size is pinned for each database and only goes down. Each PR records the time of
   a fixed book of 10,000 swaps on DuckDB.

### What the library exports

Names are to settle with dunstanm. Each function takes relations and returns a relation, so a caller can narrow the
book or the scenarios before asking:
- `cashflows`: payouts to primitive rows, booked cashflows among them;
- `values`: each trade's value, by payout: `(valuation, model, scenario, trade, payout, ccy)`;
- `refusals`: the trades of a book that would be refused, each with its reason;
- `deltas`: each trade's curve deltas, which a caller sums to a book's;
- `results`: values and deltas from one run, told apart by a measure;
- `scenarioValues`: the book's value under each scenario of a set, with its base value and its P&L.

Nothing is stored. No existing table can hold a trade's value by model and scenario, as the architecture page says.

### Refusals

#108's refusals stay: `MISSING_CURVE_KNOTS`, `CURVE_KNOT_INVALID`, `MISSING_DISCOUNT_BINDING`,
`MISSING_INDEX_BINDING`, `MISSING_FIXING`, `INVALID_CASHFLOW` and `DUPLICATE_KEY`. Its `MISSING_SCENARIO` is
`MISSING_MARKET`, a valuation whose market is not on file, since a valuation is no longer a scenario.

Seven are added, and each names the row that asked:
- **`INVALID_PAYOUT`:** a payout whose terms are missing or held twice; that leaves out a convention or names one not on
  its list; or whose dates make no schedule. Also one that gives overnight terms to a rate that is not overnight, or
  whose shift leaves a period no days to read its rate over.
- **`MISSING_CSA`:** a trade with no CSA of its own, whose two entities have none either.
- **`INVALID_CURVE`:** a curve with no definition, or one that leaves out a value or names one not on its list.
- **`MISSING_RATE_INDEX`:** a payout or a binding that names an index with no conventions.
- **`MISSING_CALENDAR_DAY`:** a date outside the calendar's table.
- **`INVALID_SHOCK`:** a shock version 1 cannot apply, one that names a pillar the market's curve lacks, or a second one
  on a pillar already moved.
- **`MISSING_SCENARIO`:** a scenario that a set names and that is not on file, which would otherwise show no loss.

`DUPLICATE_KEY` was #108's for a market, a curve or a binding that is there twice, as a database that declares keys and
enforces none can hold it. It covers an index, a fixing, a calendar's day, a book, a counterparty, a payment, a payout and
a scenario set too, and two rows of a trade or a contract in force at once. The data-model page adds five:
- **`MISSING_VERSION`:** a trade in `TC_TRADE` with no version in force that should have one. Its rows on record by then
  were all closed, or leave the day out. Or it was done by the market's day and captured by the valuation's time, and it
  has no row on record, or its first days are missing.
- **`MISSING_TERMS`:** a contract with no terms in force, or with more or fewer rows than its terms count.
- **`MISSING_PAYMENT`:** a trade with more or fewer payments than its version counts, or with a price and no payment.
- **`UNPRICED_TERMS`:** a contract with a term version 1 does not price, whether flagged or on a list.
- **`INVALID_TRADE`:** a trade whose side or status trade-capture's mapping does not know, whose book or counterparty is
  not on file.

## What it will not do

- **Calibration, and quote (par) deltas.** Knots are given. Both come in phase 2, by the recursion the probe ran.
- **Other products:**
  - FX, cross-currency swaps, futures and their convexity, bonds and amortising notionals (phase 2);
  - options (phase 3);
  - early exercise (phase 5);
  - simulation (phase 6).
- **Interpolated stub rates, averaged overnight rates, compounded spreads, Australian FRAs, and curve layers beyond
  `BASE`.** Each is refused by name.
- **An overnight lookback with no observation shift, and a lock-out.** They come with floating-rate bonds, and are
  refused by name until then.
- **Gamma.**
- **A Python library or a second evaluator.**
- **A change to the compiler.** Shared row-level lets and the redundant casts are separate items, not prerequisites.
- **Keeping the static half between queries** (live pricing). That comes later, on Deephaven's tables made once (its
  phase 5).

## The proof

- **QuantLib's answers, frozen.** QuantLib (a pinned version) prices a book, by a script kept beside the frozen answers.
  The book covers:
  - each primitive (known amounts, fixed, term-rate and overnight coupons, FRAs), and deposits;
  - each day count, each business-day convention, each roll, and a joint calendar;
  - stubs: short and long, at the front and at the back;
  - an overnight rate read early with its shift, and a payment lag. One shifted coupon's two periods differ in days,
    one coupon's day count is not its index's, and one starts on a day its index does not fix;
  - seasoned coupons with fixings, a corrected fixing, and the valuation date's fixing both published and not;
  - each interpolation, both rules after the last knot, and knots holding zero rates and discount factors;
  - two CSAs and two curve models; a trade priced on its own CSA, and one on its entities'.

  Lite's PVs must agree within 1e-10 of the notional. The prototype agreed within 6e-14 relative.

  QuantLib's curves begin at the valuation date. Where a case's first knot is later, QuantLib gets a node there that
  gives #108's flat zero rate before the first knot. For linear discount factors no node does, so those cases' first
  knot is at the valuation date.
- **Deltas against QuantLib's central bumps,** frozen as its values are: each knot's zero rate moved 1 and 2 basis points
  either way, and the two slopes put together so that only rounding is left. Every knot's delta must agree within 1e-8
  of the largest; they agree within 2e-12. The book reads every interpolation, both rules after the last knot, zero rates
  and discount factors, and overnight periods that start or end on a closed day. Each formula broken on its own fails it.
- **The factored book against the unfactored**, under a scenario set, to rounding.
- **Closed forms:**
  - a par swap reprices to zero, as do an FRA struck at its forward and a deposit at the curve's own rate;
  - a knot's discount factor is exp(−z·t);
  - a coupon paid on or before the valuation date is excluded.
- **Each refusal** has a case of its own.
- **Where it runs:**
  - on every PR: the whole book on DuckDB, and on Postgres in its own lane; and the values of two small swaps on SQLite,
    which copies a shared step into each of its readers. One small swap's deltas took SQLite over two minutes and 4 GB to
    prepare, so neither they nor scenarios are asked for there;
  - not on H2. A schedule is a range flattened for each leg, which H2 cannot do. Nor can it keep a shared step's rows: with
    a join in the range's place, one small swap took half a minute and 470 MB there. The trades' history runs on it;
  - Snowflake, once by `run-cloud` before the last PR lands.

  Speed is measured on DuckDB first.

## Tier and landing

Tier 2: the library is under `projects/`, and its test under `core/src/test`. This page lands with the architecture
page, in #404, on the user's word. The architecture page's spikes come first, then the data model's two PRs (#436 and
the data-model page's). Version 1 then lands in three PRs, each naming this design and with its own independent audit:
1. **Swaps from their own terms to a value,** on the new tables and given curves, with the speed rules: fixed, term-rate
   and overnight legs, their schedules, calendars, day counts and fixings, each trade's own payments, and the refusals.
   It starts from the swap program lite already plans, in
   `docs/records/pricing-2026-12-20/spikes/scripts/duckdb_speed/pure/swaps.pure`.
2. **Risk on swaps:** each trade's deltas, from the run that values it; then, each in a PR of its own, the Swaps desk
   showing them (`2026-12-23-swaps-desk.md`), and scenario sets: risk-core's shocks, and the book by date tuples.
3. **The rest of version 1's products and terms,** their deltas with them: an overnight rate read early with its
   observation shift, FRAs, deposits, and booked cashflows.

What any of them takes from dunstanm's #108 keeps their authorship.

## The six questions

This page first asked dunstanm six questions. The architecture page now proposes an answer to each, and version 1 is
written to them; it changes with them if dunstanm's review does.
1. **Products:** the list above, with FRAs and deposits.
2. **Conventions:** the architecture page's phase 1 lists, as data, with the overnight variants from the start.
3. **Interpolation:** #108's three methods; after the last knot, a flat zero rate or a flat forward rate, per curve.
4. **The curve's input:** zero rates or discount factors, per curve; each knot a pillar and a date.
5. **Fixings:** with the time they reached us; the valuation time decides what is known.
6. **Scenarios:** both forms, as risk-core's valuations, scenarios and shocks.

Still open, with the architecture page: the `market-data` project, and the names.
