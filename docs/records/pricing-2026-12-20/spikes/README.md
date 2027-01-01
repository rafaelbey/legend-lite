# Pricing spikes in lite: can it be built for real? (2026-12-21)

The brief (the user, 2026-12-21, signing off both pricing pages): "go straight to the spikes to actually see if this
can be built for real". Each spike writes a pricing method in lite's Pure, plans it through lite and runs the SQL lite
writes, then checks every number against QuantLib 1.44.1 or an independent re-implementation. This is spike code: it
reports and asserts nothing, and none of it is product code. It is a running record; results are added as each spike
ends. The branch `claude/pricing-spikes` is its backup, wired into lite and ready to run ("Running them").

**The full account, for a reader who is not a pricing expert, is [`WRITEUP.md`](WRITEUP.md):** what each spike priced
and how the method works, every attempt in order with why it changed, the results, and what lite needs.

## What the spikes found so far

| Spike | What lite priced | Exact? | Speed (DuckDB 2.0.1, 4 cores) |
|---|---|---|---|
| 1A. Tree: American put, CRR | 100 strikes x 1000 steps, one recursive query | 1.2e-14 relative to QuantLib | 4.3 s (QuantLib 0.58 s, one thread) |
| 1B. Tree: Bermudan swaption, Hull-White | 100 strikes x 600 steps; tree fitted once, shared | 1.0e-13 relative | 7.6 s (QuantLib 38.9 s: it refits per swaption) |
| 2. Monte Carlo: European and Asian calls | up to 1M paths x 12 dates; quasi-random numbers and the inverse normal (AS241) in Pure | the same estimator in numpy to 4e-14 | Asian 1M paths 3.9 s (QuantLib 4.0 s; numpy 1.3 s) |
| 3. Linear rates | 7 swaps (fixed, term-rate and overnight legs), an FRA, a deposit; four curve set-ups | all 232 coupons: dates exact, amounts 3.6e-14; NPVs within 2e-8 on notionals of 1e6 to 2e7 | the book in 125 ms |
| 3, at scale | 100,002 swaps (below) | QuantLib on 709 of them: within 6.5e-8 on notionals up to 3.5e7; every database the same trades as DuckDB to 1.5e-14 | 1.46 s on one DuckDB; 18-25 s on Snowflake, 10 s on Databricks, both staged |
| 3, risk | the book under 89 curve scenarios in one query; exact deltas to all 36 curve knots (below) | every scenario's NPVs within 3.1e-8 of QuantLib; the deltas within 3e-11 of the trade's largest delta, the reference's own noise | test book: 89 scenarios 0.76 s, all deltas 0.28 s (one NPV 0.14 s); 100,002 swaps: deltas 3.4 s, 89 scenarios (8.9M repricings) 39 s, 5.8 s on 8 machines |
| 4. Options with `erf` (#107) | 5 FX options (Garman-Kohlhagen), 4 caps and floors (81 caplets), 5 European swaptions; Black and Bachelier; four curve set-ups; 100,002 at scale (below) | within 2.9e-9 of QuantLib on notionals of 5e6 to 2e7 (4e-14 relative); every caplet's dates and forward exact; 100,002 options: within 4.8e-9 on every database | 14 options 0.13 s; 100,002 in 0.85 s on one DuckDB, 8.5 to 13.5 s on Snowflake, 6.3 to 6.7 s on Databricks |
| 5. Curve building with quote deltas | EUR_D from 12 ESTR OIS quotes, then EUR_3M from a deposit, 3 FRAs and 7 swaps discounted on it, by QuantLib's iterative bootstrap; exact quote deltas; up to 100,000 quote sets in one query (below) | knots within 3.8e-15 (linear zero) and 6.8e-15 (log-linear) of QuantLib; 736 quote deltas within 1.6e-11 of each trade's largest delta, against bump and rebuild | both curves 0.27 to 0.33 s; 100,000 quote sets 12.5 s, 6.0 s with lets stored, 4.0 s on 4 single-thread DuckDBs (QuantLib's fastest: about 20 s on 4 cores); written by hand, 7 to 8 times faster than lite's SQL on one thread, twice numpy's time (below) |

**Rewritten later, the same programs run 2.6 to 75 times faster in the same lite,** within 2.5 times of the best SQL we
could write by hand ("How fast DuckDB can go: the other spikes", below). The table's speeds are the first programs'.

Spike 3 covers: business-day calendars from holiday lists (TARGET, US SOFR and their join), QuantLib's backward
schedule rule with stubs and end of month, payment lags on another calendar, five day counts (ACT/360, ACT/365F,
30/360 bond basis, 30E/360, ACT/ACT ISDA), term-rate coupons with the index's own value and maturity dates, overnight
coupons compounded daily (plain, with a 2-day lookback, with a 2-day lockout), an FRA, a deposit, and four curve
set-ups: linear zero rates or log-linear discount factors, with a flat forward or a flat zero rate after the last knot.

## Scale-out: sharded DuckDBs, Snowflake and Databricks

The user's question (2026-12-21): "can we run it massively in parallel on embarrassing parallel duckdbs sharded by
instrument or can we run in snowflake/Databricks in massive parallel". The book: 14,286 copies of the 7 swaps, made in
each database from the base book (copy g: trade + 100 g, notional times 1 + (g mod 7)/8, rate plus (g mod 11) 2^-14,
dates (g mod 97) days later, every step exact in binary), so 100,002 swaps, 157,146 legs, about 3.3 million coupons and
7 million overnight days. QuantLib priced 100 of the copies (`lr_ref.py`'s `shifted`, `data/lr_scaled_expected.txt`).
The warehouses ran at their present sizes: Snowflake's Small (shared with other jobs at the time), Databricks's
serverless 2X-Small.

| Where | How | 100,002 swaps |
|---|---|---|
| DuckDB, one, 4 threads | the query as lite writes it | 1.46 s: about 140 ms fixed (calendars, grid), then 13 us a swap (12.5k, 25k, 50k swaps: 0.41, 0.59, 0.81 s) |
| DuckDB, 2 at once, 2 threads each | split by copy | 1.37 s wall |
| DuckDB, 4 at once, 1 thread each | split by copy | 1.37 s wall, each shard 1.25 to 1.34 s |
| Snowflake, Small | as lite writes it | did not finish: a 28-billion-row cross join, cancelled at 10 minutes |
| Snowflake, Small | staged, and lite's flatten patched | 18 to 25 s: compiling 5 to 8 s, running 12.5 to 17 s |
| Databricks, 2X-Small | as lite writes it | 58 to 70 s: compiling about 31 s, tasks 7 to 9 s, the rest scheduling |
| Databricks, 2X-Small | staged | 10.2 to 10.6 s: compiling 4 s, running 6 s |
| DuckDB, one, 4 threads | staged | 6.6 s (4 at once: 3.6 s wall) |

Every run priced all 100,004 trades (the swaps, the FRA and the deposit), the same trades as one DuckDB, to 1.5e-14
relative (the order of a sum's terms differs); against QuantLib, within 6.5e-8 on notionals up to 3.5e7. The base
book matched QuantLib on both warehouses too: all 232 coupons (2.9e-14 on Snowflake, 3.6e-14 on Databricks), the NPVs
within 1.5e-8 under all four curve set-ups.

**Staged** (`SPIKE_REF=staged`): the business days, the adjustment table and the discount-factor grid are reference
tables made before the pricing query, each by its own lite query; the harness stores each with `CREATE TABLE ... AS`
the query's statement, standing in for a materialised let, which lite does not have. It is the shape a real system has
anyway: calendars and curve grids are built once a day and shared by every book.

What it showed:

- **Sharding by instrument works.** No trade reads another, a shard's fixed cost is about 140 ms, and four 1-thread
  DuckDBs each pricing a quarter matched one 4-thread DuckDB pricing it all: across machines, throughput grows with
  the machines.
- **Snowflake's optimizer, given lite's query as it is, joined two lookup tables before the legs** (business days by
  legs, 2.9 billion rows, then 28 billion). Two things together: a lookup keyed by an expression over two tables (the
  payment date: the adjusted end's business-day number from one table plus the payment lag from another) and generated
  calendars it sizes as tiny. A stored table of day numbers made it worse (the base book took 65 to 98 s); staging the
  reference tables removed every such join.
- **Lite's Snowflake dialect expands one list quadratically.** A lateral flatten of a list flattens the list's
  positions and reads each element as `GET(list, INDEX)`, which builds a per-row list again for each element: an
  overnight coupon's 250 days cost 250 x 250. Flattening the list itself and reading `VALUE` (`scripts/
  snowflake-flatten-spike.diff`, on the branch `claude/pricing-spikes` only) took the staged book from over 5 minutes to 18 to 25 s. It is
  a product fix to make properly, with its tests.
- **Databricks's cost was fixed overhead:** a 31-second compile and about 25 seconds of scheduling for the 37,000
  characters of SQL, the same for 9 trades as for 100,002. Staged: 4 s and 6 s.
- **Compiling is the warehouses' fixed cost:** 5 to 18 s on Snowflake, 4 to 31 s on Databricks, against
  milliseconds on DuckDB. A small book on a warehouse pays it every time; a big one spreads it.
- **The best shape differs by engine:** staged is the warehouses' fix, but DuckDB was 4.5 times slower staged (6.6 s
  against 1.46 s).
- **Later, by hand** (`../snowflake-by-hand.md`): one statement, nothing staged, prices the same 100,002 swaps on
  Snowflake in about 16 s, 5 of them compiling.

## Risk: scenarios and exact deltas

The user asked earlier whether risk is "an approximation of the delta or the real math derivative" and whether it
matters. This part computes both in lite, on the linear-rates book, and checks both against QuantLib
(`lr_risk_ref.py`, `data/risk_*`).

- **Scenarios** (`SPIKE_ONLY=Risk`): a table of every knot's shift by scenario, 89 of them: each of the 36 knots
  (3 curves x 12 pillars) 1bp up and 1bp down, parallel shifts of 1, 10 and 100bp each way, a steepener, a flattener,
  each currency alone, and six irregular shocks. One query prices the book under all of them: the dates, schedules and
  year fractions are worked out once; each scenario repeats only the curve's grid (scenario x curve x day) and the
  coupons' lookups into it.
- **Exact deltas**: the derivative of each trade's NPV by each knot's zero rate, by the chain rule. A discount factor on
  the grid moves with at most two knots (its segment's ends; after the last knot with a flat forward, the last two), so
  a sensitivity grid holds each day's derivative of -log(discount factor) by those knots, at most two rows a day. Each
  price lookup then becomes at most two sensitivity rows, multiplied by the price's own derivative by that lookup
  (written out by hand for fixed, term-rate and overnight coupons, the lookback and lockout days included, the FRA and
  the deposit), and a trade's delta to a knot is their sum. 64,000 characters of SQL; no scenario, no bump.
- **QuantLib's deltas** are central differences at 2e-4 and 1e-4, combined (Richardson): at smaller bumps QuantLib's
  own rounding dominated (at 1e-5 the reference was 9e-10 off, the noisier side of the comparison).

| | Test book (9 trades) | 100,002 swaps, one DuckDB, 4 cores |
|---|---|---|
| One NPV | 0.14 s | 1.46 s |
| 89 scenarios, one query | 0.76 s; 801 NPVs within 3.1e-8 of QuantLib | 8.9 million repricings: 8 slices of 12,500 swaps, each in a fresh DuckDB, 4.1 to 5.8 s each: 39 s one after another (4.4 us a repricing), 5.8 s on 8 machines |
| Exact deltas, all 36 knots, all four curve set-ups | 0.28 to 0.31 s; within 2e-11 (linear zero) and 3e-11 (log-linear discount factors) of each trade's largest delta, against QuantLib | 3.4 s, 1.13 million (trade, knot) rows; the test book's within 2e-11 |
| 1bp bumps from the scenarios | central: within 4e-8 of the exact deltas (and of QuantLib's own 1bp bumps to 5.5e-12); one-sided: 2.5e-4 off | |

What it showed:

- **Exact deltas cost about two pricings, whatever the number of knots**, because each discount factor moves with at
  most two knots. Bump-and-reprice needs a repricing per bump: 72 for these 36 central deltas.
- **The approximation matters only for one-sided bumps:** central 1bp bumps were within 4e-8 of the exact derivative,
  one-sided ones 2.5e-4 off. Exact deltas are cheaper and need no bump size.
- **Scenarios share the dates.** At 100,002 swaps a scenario's repricing cost 4.4 us against 14.6 us for a fresh
  pricing, because the schedules are computed once.
- **The chain rule was written by hand, product by product.** For every product, lite should derive it: an automatic
  differentiation step in the compiler over the typed tree (a design question, not decided here).
- **Memory, not CPU, set the slice size.** A quarter of the book (25,000 swaps x 89 scenarios) in one DuckDB came near
  its 8 GB limit on this 15 GB machine: three quarters took about 9 s and one, which spilled to disk, 49 s (an earlier
  run in one session spilled in three). Slices of 12,500 swaps stayed at 4 to 6 s.

## Options with `erf` (spike 4)

dunstanm's `erf` (#107, `meta::legend::lite::erf`), cherry-picked onto the spike branch under their name, gives the
normal distribution function N(x) = (1 + erf(x / sqrt 2)) / 2 in the database; Java computes nothing. The book
(`opt_ref.py`, `data/opt_*`), on the linear-rates spike's calendars and curves:

- **FX options:** five EUR/USD calls and puts, a week to three years, Garman-Kohlhagen (QuantLib's analytic European
  engine): the forward from the spot and the two currencies' discount factors to the expiry, discounted to the expiry.
  That is the textbook form QuantLib computes by default; the market's spot lag and premium date are a follow-up.
- **Caps and floors on E3M:** four, two Black and two Bachelier, 81 caplets. Each caplet's fixing date is two TARGET
  business days before its period starts; its forward is on the index's own dates (indexed coupons); its volatility
  runs to the fixing date (ACT/365F); it is discounted from its payment date.
- **European swaptions on E3M swaps:** five, three Black and two Bachelier, from 3 months into 10 years to 5 years into
  5 years, physically settled: the annuity from the fixed leg's own schedule, the forward swap rate from the floating
  leg's.

Each product writes rows of (forward, strike, call or put, standard deviation, scale, model), and one step prices
every row: the product knows its dates and its forward, the model knows only the row. The scaled book is 7,143
copies of the 14 (copy g: trade + 1000 g, dates (g mod 97) days later, strikes, notionals and volatilities moved by
exact binary steps), 100,002 options; QuantLib priced 100 copies (`opt_scaled_expected.txt`). The warehouses ran at
their present sizes, staged as in the scale-out above.

| | 14 options, four curve set-ups | 100,002 options |
|---|---|---|
| Against QuantLib | within 2.9e-9 on notionals of 5e6 to 2e7 (4e-14 relative); every caplet's fixing, end and payment dates and its forward exact; each swaption's annuity and forward to 2e-15 relative | 1,414 of them: within 4.8e-9 on notionals up to 3e7, on every database |
| DuckDB, one, 4 threads | 0.13 s | 0.85 s (8.5 us an option); 2, 4 and 8 at once: the same answers to 8e-15, 0.85 to 1.3 s wall on this 4-core machine |
| Snowflake, Small | 7 to 19 s: compiling 7 to 18 s, running 0.5 to 0.8 s | 8.5 to 13.5 s: compiling 4 to 9 s, running 4.3 to 4.5 s; the same answers as DuckDB to 3e-13 |
| Databricks, 2X-Small | 5.5 to 6.1 s | 6.3 to 6.7 s; the same answers as DuckDB to 8e-15 |

Those times write `erf` once in the query. How the query calls `erf` mattered more than anything else in it
(`SPIKE_ERF_STEP`):

| `erf` in the query | DuckDB, 14 options | DuckDB, 100,002 | Snowflake, 100,002 | Databricks, 100,002 |
|---|---|---|---|---|
| Three calls on an expression (`none`) | 0.32 s | not run | refused | refused |
| Three calls on a column, with `distinct()` before them (`distinct`) | 0.14 to 0.16 s | 1.0 s | 33 to 38 s: compiling 27 to 31 s, running 5.8 to 6.6 s | 4.6 to 4.8 s |
| One call on a column: each option row stacked as one or two terms c N(a) + z (`union`) | 0.13 s | 0.85 s | 8.5 to 13.5 s: compiling 4 to 9 s | 6.3 to 6.7 s |

What it showed:

- **Options run in the database at QuantLib's precision.** One `erf` gives Black and Bachelier for every product.
- **Snowflake and Databricks refuse `erf` of an expression.** That is #107's design: its expansion reads its argument
  77 times, and only DuckDB (which shares the repeated expression), SQLite and BigQuery (which bind it once) take an
  expression. Lite merges an `extend` into the step after it, so `extend(~u: ...)->extend(~n: erf($x.u))` still hands
  `erf` an expression; a step that makes the argument a column is needed (#107's own test uses `distinct()`, as did
  this spike).
- **Each `erf` call costs about 5,500 characters of SQL, and on Snowflake seconds of compiling.** Three calls took 27
  to 42 s to compile against 1.5 to 6.6 s to run; one call, 4 to 18 s. On DuckDB, an expression argument expanded
  inline cost 0.18 s more on the test book.
- **Databricks computed a step read twice, twice.** Writing `erf` once reads the option rows twice (a Black row is two
  terms), and Databricks took 6.5 s against 4.7 s for the three-call form, consistent with Spark inlining a common
  table expression at each read; Snowflake and DuckDB were faster with one call.

## Curve building with quote deltas (spike 5)

Two EUR curves bootstrapped from market quotes in lite's Pure, in dependency order, with exact quote deltas, then
many quote sets at once (`scripts/curve_ref.py`, `data/curve_*`):

- **The curves:** EUR_D, the overnight curve, from 12 ESTR OIS quotes (1W to 20Y); then EUR_3M, the E3M curve, from
  a deposit, three FRAs and seven swaps (2Y to 20Y) against E3M, discounted on EUR_D. QuantLib's helpers and market
  conventions: TARGET, spot T+2, modified following, OIS ACT/360 annual, swaps fixed annual 30/360 against quarterly
  E3M with indexed coupons. Linear zero rates or log-linear discount factors.
- **The method is QuantLib's iterative bootstrap:** each knot is solved by Newton's method so that its instrument
  prices to zero, knot after knot. In lite, one recursion per curve, each round one Newton step for every quote set
  at once, so 100,000 quote sets take no more rounds than one. Each instrument's equation has one shape: up to 20
  terms c exp(-(a2 z[k-2] + a z[k-1] + b z[k])) and two constants, the coefficients made from the schedules and the
  quotes before the recursion starts, so the recursion holds no aggregate and no window (what Snowflake's and
  Databricks's recursions allow). EUR_3M's equations read EUR_D's knots from the first recursion.
- **Quote deltas are exact:** each trade's NPV derivative to each of the 23 quotes, from its exact knot deltas (spike
  3's) and the curves' Jacobian (each instrument's exact delta to each knot), solved in SQL: the Jacobian is
  triangular, so a short series inverts it exactly. QuantLib's reference bumps each quote by 1 and 2 basis points
  each way and rebuilds both curves (central differences, Richardson-combined).

What it showed, on DuckDB 2.0.1 with 4 threads:

| | Linear zero rates | Log-linear discount factors |
|---|---|---|
| Both curves' 23 knots against QuantLib | within 3.8e-15; every label and date exact; 0.27 to 0.33 s | within 6.8e-15 |
| The linear-rates book on lite's curves, against QuantLib on its own | within 1.3e-7 on notionals of 1e6 to 2e7 | within 1.5e-8 |
| The 23 curve instruments repriced | \|NPV\| at most 5.2e-9 on 1e6 | at most 8.2e-10 |
| 736 quote deltas against QuantLib's bump and rebuild | within 8.6e-12 of each trade's largest delta; 0.34 to 0.55 s | within 1.6e-11 |
| 1,000, 10,000 and 100,000 quote sets in one query | 0.53, 2.0 and 12.5 s | 0.53, 1.8 and 12.0 s |
| 100,000 quote sets, each let stored as a table first (the harness, `SPIKE_STAGE=lets`) | 6.0 s | 5.8 s |

At 100,000 quote sets, every one of the 2.3 million knots is there, and the sampled ones are within 1.2e-14 of
QuantLib. A curve instrument's delta to the other quotes is exactly 0 in lite; QuantLib's bumps show about 1.5e-6.

**Against QuantLib's speed**, one quote set being one rebuild of both curves (`scripts/curve_ql_timing.py`,
`scripts/curve_np_floor.py`):

| | One curve pair, one thread | 100,000 quote sets |
|---|---|---|
| QuantLib, both curves built afresh (from Python) | 4.3 to 5.0 ms | about 110 to 125 s on 4 cores |
| QuantLib, the quotes moved in place (`setValue`) | 0.8 ms (linear zero), 1.6 ms (log-linear) | about 20 and 40 s on 4 cores |
| lite on one DuckDB, one query | | 11.3 to 12.5 s, 4 threads |
| lite on one DuckDB, each let stored as a table first | | 5.8 to 6.0 s, 4 threads |
| lite on 4 DuckDBs at once, 25,000 quote sets each, lets stored | about 0.15 ms (3.6 to 4.0 s for 25,000) | 4.0 s on 4 cores |
| numpy, the same method in arrays | 10.5 to 11.1 us | 1.05 to 1.11 s on one core |

QuantLib is the accuracy reference, not the speed one: it builds one curve at a time, and its fastest use (moving
the quotes and letting it rebuild) is 5 to 10 times slower than lite per core. Bare arithmetic in arrays is the floor,
about 14 times faster than lite per core.

**Where lite's time goes** (DuckDB's own profile of the 100,000 run: 34 s of work on 4 threads):

- **53%: building EUR_3M's equations,** which need EUR_D's discount factor at every swap payment date, for every
  quote set. Most of it is two joins in the wrong order: DuckDB joined 8 million discount factors to 2.3 million
  quotes on the quote set's number alone (184 million rows, twice) before the join that brings them to 7.6 million.
  It cannot estimate the sizes of the common table expressions it reads. With its join reordering switched off (a
  measurement, not a proposal), the run took 7.2 s; with each let stored as a table first, so that DuckDB knows their
  sizes, 5.8 to 6.5 s, the same knots to 8.7e-16.
- **39%: the two recursions:** the Newton arithmetic (about 6 s of work), joining each round to its coefficients
  (about 4 s), and keeping every round's rows (about 3.5 s: 9.6 million rounds are kept for 2.3 million knots).
- **8%: the rest.**

**Sharded DuckDBs** (`scripts/curve_shard.py`, `scripts/curve_run_shards.py`: the SQL lite writes, in DuckDB 2.0.1's
Python package, 100,000 quote sets split by quote set, each shard its own DuckDB process, started together; the
shards' knots add up to the single run's to 1e-12):

| On this 4-core machine | One query | Each let stored first |
|---|---|---|
| One DuckDB, 4 threads | 11.3 s | 5.9 s |
| Two DuckDBs, 2 threads each | | 5.3 s |
| Four DuckDBs, 1 thread each | 6.3 s | 4.0 s (each shard 3.6 to 4.0 s) |

One DuckDB does not keep four threads busy here (the recursion's rounds are short), so four single-threaded shards
beat it by half again. The shards share nothing, so more cores or machines take more shards.

**On the warehouses** (Snowflake Small, Databricks 2X-Small, at their present sizes):

- **As lite writes it, neither compiles the one statement in time:** Snowflake spent 735 s compiling, none running,
  when it was cancelled; Databricks 11.5 minutes compiling against 32 s of tasks (with the spike's recursion-limit
  patch, below), cancelled; consistent with Spark inlining a common table expression at each read (spike 4).
- **Snowflake, each let stored as a table first** (the harness): the base bootstrap 50 to 55 s (19 statements of 1
  to 10 s each), knots within 3.8e-15 and 6.8e-15; NPVs 19 to 23 s, within 1.5e-8 to 4.6e-8; quote deltas 49 to 59 s,
  within 8.6e-12 and 1.6e-11; 1,000 quote sets 32.8 s (linear zero) and 43.5 s (log-linear); 10,000 quote sets 49.9 s
  (linear zero), every knot within 1.2e-14. The rest (10,000 log-linear, and Databricks stored) was not run: the
  user paused the warehouses for DuckDB.
- **Later, by hand** (`../snowflake-by-hand.md`): the bootstrap and the quote deltas each run on Snowflake as one
  statement, with nothing stored, in 13 to 25 s.
- **Snowflake answered wrong in silence first:** the knots were off by 2.8e-2. A recursion's seed wrote its Float
  literals (0.0, 1.0) as lite writes every Float literal on Snowflake, the DECIMAL of its digits (`NUMBER(1,1)`), and
  Snowflake takes a recursion's column types from its seed: every round's value was rounded to one decimal place.
  Measured alone: a seed of `CAST(0.0 AS NUMBER(1,1))` adding 0.0277 a round gives 0, 0, 0, 0; seeded from a DOUBLE,
  0, 0.0277, 0.0554, 0.0831. The spike seeds from a column (`$x.g - $x.g`), which is a Float. A lite bug.

**On ClickHouse** (lite's embedded 26.3.60.2 on this machine, through lite's own runner; lite already stores each
shared let as a temporary table on ClickHouse, `PlanMaker.stagedShared`):

- **As lite writes it, it is refused:** "a date outside the years 1900 to 2299" on every row, though every date is
  inside. ClickHouse clamps a date outside 1900 to 2299 in silence, so lite writes each date step as `CASE WHEN <out
  of range> THEN <raise> ELSE <step> END`. Under an `ARRAY JOIN` (lite's `range()->flatten()`), ClickHouse computes
  any part of an expression that reads no array-joined column before the join, for every row, whatever the CASE's
  condition (its `EXPLAIN` shows it), and the date raise reads no column. Lite already makes a raise read its own
  values for this reason (PR #130), but the date raise has none. A lite bug.
- **A Float literal's column is refused by `sum`:** lite writes a Float literal as the DECIMAL of its digits on
  ClickHouse too; concatenated with a Float column, ClickHouse 26 makes the column a `Variant(Decimal(2, 1),
  Float64)`, which `sum` refuses. The spike computes those constants from the row (`dateDiff($x.d, $x.d,
  DurationUnit.DAYS)->toFloat() + 1.0`). The same root as Snowflake's.
- **With the raise patched to read its own range check** (`scripts/clickhouse-date-raise-spike.diff`): every answer
  right (knots within 3.8e-15 and 6.8e-15, quote deltas within 8.6e-12 and 1.6e-11, 2.3 million knots within 1.2e-14),
  but 45 to 50 s at every size: the check repeats the date's whole expression, and dates nest, so the schedule's
  statement grew from 48 KB to 232 KB and took 23.5 s to plan (1.7 s before). A real fix reads one value a row.
- **The engine's own speed, without the date check** (`SPIKE_CH_NOGUARD`, the same diff): the base 3.1 to 3.4 s
  (NPVs 0.5 s, quote deltas 1.0 to 1.4 s); 1,000 quote sets 3.4 to 3.6 s; 10,000 5.5 to 6.1 s; 100,000 18.1 to 18.4 s,
  every knot within 1.2e-14. About 3 s fixed, then slower than DuckDB at every size on this machine.

**On Deephaven** (the pinned Community 43.1; planning only, `scripts/PricingSpikeTargetsTest.java`): lite refuses all
five spikes before running anything: the tree on its column `k` (a name Deephaven's formulas reserve), the Hull-White
tree on "a recursive WITH reached Deephaven: no shape yet", every other on "function UNNEST reached Deephaven: no shape
yet"; with the calendars' days from a table (`SPIKE_CAL=table`), spikes 3 to 5 next on "a join with no equality
between its sides reached Deephaven: no shape yet (DH20)". ClickHouse plans all of them. What Deephaven has of its
own (its jars at 43.1 and its documentation):

- **Built in:** a generalized Black-Scholes (price, Greeks, implied volatility; its normal distribution a polynomial
  approximation), interpolation of arrays (nearest, linear, PCHIP, spline), 23 `update_by` operations (exponential and
  rolling windows, cumulative), business calendars (business-day arithmetic, no day counts; the shipped calendars are
  "examples"), random numbers (not seedable).
- **Not built in:** curves, bonds, swaps, day counts, Monte Carlo, trees; every pricing example in its documentation
  and blog is user code. No loop: "no table can depend on itself, and the graph has no loops".
- **Not reachable from lite by default:** over gRPC, the road lite takes, the server checks every formula against
  an allow-list (`ColumnExpressionValidator`, `dh-defaults.prop`): primitives, strings, numbers, `java.time` and the
  annotated function library (`Numeric`: exp, log, sqrt, statistics; `Random`; the calendars' static functions, on
  the server's default calendar). Black-Scholes, the interpolator, a named calendar's methods and the bundled
  commons-math3 (with `erf`) are refused unless the server's operator allows them; Python functions never. So the
  options spike's normal distribution has no form there by default.
- **Its SQL** (experimental, Flight SQL): no recursion, no unnest, no window functions, no outer joins.

## How fast DuckDB can go: spike 5's bootstrap written by hand

The user's asks (2026-12-21): "Keep going on the performance get it down to the best possible that makes sense. Then
we can fix lite to actually do it", then "try full blown best version you can try with lists and any other sane
tricks that are not crazy or bad tricks/hacks". Lite's SQL builds 100,000 quote sets' curves in 16 to 20 s on one
thread of this machine, 7.7 s on four (each let stored as a table first). numpy, running the same method on arrays,
takes 1.25 s on one core. To find the fastest SQL DuckDB can run, and so what lite should write, the bootstrap was
rewritten by hand, one change at a time. The code is in `scripts/curve_speed/`: `variants.py` holds each version; `bench.py`
times a version and checks its knots against lite's.

**How it was measured:**

- DuckDB 2.0.1's Python package, set up as lite's sessions run (`projection_pullup` off).
- 100,000 quote sets, each statement stored as a table (as the harness's `SPIKE_STAGE=lets`), best of two or three.
- One 4-core cloud machine, in one sitting, where a time moves by 10 to 30% from run to run. The machine this ran on
  earlier the same day was about 20% faster (lite 14.3 s and 6.5 s, `lean6n` 2.14 to 2.39 s and 1.13 to 1.17 s, numpy
  0.98 to 1.05 s); the ratios were about the same.
- Every version gives all 2.3 million knots within 1.3e-15 of lite's: the size of a sum's rounding. Lite on one
  thread and lite on four threads differ by 1.2e-15.

**The changes, each version keeping the ones before it:**

| Version | What changed | 1 thread | 4 threads |
|---|---|---|---|
| `lite` | lite's SQL (`data/curve_boot_duckdb.sql`), each let stored as a table | 16.1 to 19.9 s | 7.7 s |
| `fat3s` | 3 Newton steps a round, not 1. Each step's exponentials are computed once: the function and its derivative both read them. No exponential is computed for an empty term slot | 9.4 s | 3.7 s |
| `lean1` | EUR_3M's equations made directly as one wide row per quote set and knot, with EUR_D's knots read from a list per quote set. Lite makes a row per term, then reshapes | 8.9 s | 2.9 s |
| `lean3` | both curves' equations made inside each round, from the quotes and a small table per knot: no table of equations per quote set at all | 4.9 s | 2.5 s |
| `lean4` | EUR_3M's small tables per knot joined into one, once, outside the recursion | 5.0 s | 2.3 s |
| `lean5` | the previous knot's quote carried in the recursion's row, so there is no window pass for it; EUR_D gets its own 7 term slots, not 20 | 3.0 s | 1.6 s |
| `lean6n` | every quote set on the same knot in every round (lockstep, below), so the knot's row is joined as one row | 2.3 to 2.6 s | 1.7 s |
| numpy | the same method on arrays (`scripts/curve_np_floor.py`), one core | 1.24 to 1.26 s | |

Hand-written SQL is 7 to 8 times faster than lite's on one thread, and 4.6 times on four:

- **On one thread** it takes about twice numpy's time.
- **On four threads** one DuckDB gains little (1.7 s): 100,000 quote sets make rounds too small to share out. Four
  DuckDBs side by side use the cores better (below).

Where the time goes on one thread (statements of 0.05 s or more; lite 16.1 s and `lean6n` 2.5 s in all, in two runs):

| Part | lite | `lean6n` |
|---|---|---|
| EUR_D's equations (`__let13`) | 1.4 s | made inside the rounds |
| EUR_D's recursion (`__let15`) | 5.7 s | 0.61 s |
| EUR_3M's equations (`__let16`, `__let17`) | 3.8 s | made inside the rounds |
| EUR_3M's recursion (`__let18`) | 4.1 s | 1.35 s |
| The quotes, the knots' lists and the answer | 1.1 s | 0.5 s |

**Lockstep: every quote set on the same knot.** Lite's recursion moves each quote set to its next knot once its Newton
steps have converged. So in one round, quote sets can be on different knots, and each row joins its own knot's row.
In this data, every quote set takes the same number of steps at every knot, so they are always on the same knot.

- **Written that way** (`lean5b`, `lean5c`), the round's knot is `(SELECT max(k) FROM __WALK0)`, joined as one row.
  DuckDB keeps that row's 246 columns as constants instead of copying them into every row (`micro_bcast2.py`: 0.06 s
  against 0.13 s for 1.1 million rows x 200 columns, one thread).
- **That is only right while the quote sets stay in step,** so `lean6` makes it a rule:
  - each knot takes a fixed number of Newton steps: 4 for EUR_D and 3 for EUR_3M, the most this data needs;
  - a quote set that has converged keeps its value;
  - one that has not converged after those steps raises an error.
- **Together these make `lean6n` 15 to 20% faster than `lean5` on one thread** (2.3 to 2.6 s against 3.0 s). On
  four threads the difference is within this machine's noise.
- **That changes what lite does.** Today lite allows 30 rounds, then drops the quote set's knot without an error.
  - An error is better than a missing quote set, and the number of steps belongs in the curve's definition.
  - With margin (6 and 5 steps, `lean6m`): 3.0 to 3.5 s on one thread, 25 to 35% more here (13% on the earlier
    machine), and 1.67 s on four, the same as without margin.
  - Skipping a converged quote set's work made no measurable difference (`lean6`, `lean6c` and `lean6n` differ only
    in that).

**Four cores used fairly,** as four separate processes on one thread each (`par4.sh`):

| Four processes at once | 25,000 quote sets each | 100,000 each |
|---|---|---|
| numpy | 0.23 to 0.28 s | 1.20 to 1.49 s |
| DuckDB, `lean6n` | 0.74 to 0.79 s | 2.41 to 2.92 s |

- **With 100,000 quote sets each, numpy is about twice as fast;** with 25,000 each, three times. Four processes
  barely slow each other: one `lean6n` alone takes 2.3 to 2.6 s at 100,000.
- **DuckDB pays a fixed cost per statement and per round,** which matters at 25,000: alone, 0.88 s for `lean6n`
  against 0.26 s for numpy.

**Without a recursion.** When the number of knots is known, each knot of both curves can be written out as nested
projections over one row per quote set (`unrolled.py`).

- **With the knots' structural values written into the SQL as literals:**
  - 1.70 s on one thread at 100,000 quote sets (`lean6n`: 2.3 to 2.6 s);
  - at 400,000 on one thread, level with numpy: 6.66 s against 6.92 s (`lean6n`: 10.1 s);
  - at 400,000 on four threads, 2.24 s (`lean6n`: 3.84 s).
- **Lite cannot write this one.** The literals are values computed from the program's data: the instruments' dates
  and year fractions. Writing them would be Java computing values at planning time, against the execution tenet.
- **With the knots' rows read from the database instead** (`unrolled_g.py`, which lite could write if the program
  fixed the number of knots), there is no gain: 3.55 s. The statement is 631 KB and takes about 1.5 s to plan.

**The whole bootstrap folded inside each row, with lists** (`fold.py`, `fold2.py`). No recursion: one row per quote
set, and each curve is one `list_reduce` over its knots' rows. The state is a struct holding the knots made so far
as a list, and each knot's Newton steps are an inner `list_reduce`. A value read twice is bound once by a one-element
`list_transform`. All 2.3 million knots match lite's within 1.3e-15.

| Version | What it is | 1 thread | 4 threads |
|---|---|---|---|
| `fold1` | the knots' rows as the recursion reads them (246 columns for EUR_3M) | 26.4 s | 28.2 s |
| `fold2` | each knot's terms as lists, only its own terms | 7.5 to 8.2 s | 7.1 to 7.2 s |
| `lean6n` | the lockstep recursion, above | 2.3 to 2.6 s | 1.7 s |

The fold is slower, for reasons inside DuckDB (one thread; `micro_fold.py`, `micro_fold2.py`, `fold_parts.py`):

- **Every lambda inside the fold copies what it can see,** whether it reads it or not. A fold over 11 rows of 246
  columns, with one inner lambda that reads only its own value, took 0.19 s; with 3 columns, 0.03 s. The same 240
  values held as 12 lists took 0.05 s.
- **Each knot costs more than the recursion's whole round.** EUR_D's fold with no Newton step at all takes 1.27 s,
  for its lets and lists alone; the lockstep recursion does all of EUR_D in 0.61 s. Each Newton step adds 0.2 to 0.3 s.
- **A term computed by a lambda over a list costs about 17 ns,** several times an expression over columns.
- **Growing the list of the curve's knots** (`list_append`) costs 0.19 s of EUR_D's fold.
- **Four threads do not help:** the whole fold is one projection over 100,000 rows, which is one row group.

A fold in a row does beat nested projections when its state is small (`micro_reduce.py`: 100,000 rows x 69 steps x 7
exponentials, 0.54 to 0.56 s against 0.77 to 0.90 s), but a curve's knot carries too much. Lite already writes Pure's
`fold` as `list_reduce` with a struct state; for a curve on DuckDB 2.0.1, it is the wrong road.

**Other tricks tried:**

- **The quote sets split into four or eight recursions in one statement** (`lean6p`, `lean6p8`), so that one DuckDB
  might run them at once: 2.15 s and 3.39 s on four threads, against 1.66 s. DuckDB ran them one after another.
- **EUR_D's knot list carried in the recursion's row** instead of joined each round (`lean4c`): 5.95 s against
  5.00 s on one thread. A recursion costs more the wider its row: about 13 ns a stored value (`micro_rec2.py`).
- **Discount factors made by `list_transform`** took 0.41 s, against 0.13 s as rows with two joins (`micro_list.py`,
  100,000 quote sets x 76 discount factors).
- **DuckDB's `USING KEY` recursion,** which keeps only each key's latest row, took 0.15 to 0.59 s against 0.03 to
  0.31 s for `UNION ALL` keeping every round's rows (`micro_rec.py`, `micro_rec2.py`: 100,000 rows x 12 rounds of 2
  to 20 doubles, one thread).

The list that did help is the simplest: EUR_D's knots as one list per quote set, read at a computed place
(`zs0[seg]`) by EUR_3M's equations, in place of a join per term (part of `lean1`'s gain; `lean6n` keeps it).

**What lite needs to write the fast version** (fixes and designs; none is done yet):

1. **Compute a value once per row** (`BUGS.md` 12). The function and its derivative both read each Newton step's
   exponentials, and lite writes the expression out at every read. Everything else builds on this.
2. **Changes to the program, not to lite.** These are the spike's Pure, written differently:
   - make each round's equation from the quotes and one small table per knot;
   - carry the previous knot's quote;
   - give each curve its own number of term slots;
   - take several Newton steps a round.
3. **A fixed number of Newton steps per knot, with an error if they are not enough,** in place of today's drop without
   an error: the user's call (above).
4. **The round's knot joined as one row:** a step that reads the recursion's own `max(k)` and joins on it. How lite
   writes that is a design.
5. **A list per quote set, read at a computed place.** Lite has `at` (DuckDB's `list_extract`). Whether a column of
   lists works through lite's whole path was not checked.

For four cores or more, four DuckDBs on a quarter of the quote sets each beat one DuckDB on four threads.

## How fast DuckDB can go: the other spikes, by hand and in better programs (2026-12-22)

The user, 2026-12-22: "And start duckdb optimization session too"; then, on the result: "see if we missed anything or
any smarter ways to relook with fresh eyes". The options, Monte Carlo, the trees and the swaps, three ways, on the same
tables and with the same answers:

- **the spike's program**, with the SQL lite wrote for it that day (with #423, and for the options #107's `erf`):
  `data/*_duckdb.sql`;
- **by hand**: the fastest SQL we could write, in `scripts/duckdb_speed/`;
- **a better program**: what that taught, written in Pure and planned by the same lite, unchanged. They are in
  `scripts/duckdb_speed/pure/`, each beside the SQL lite writes for it.

Seconds on one thread / on four:

| What | The spike's program | A better program | By hand | To compare (one thread) |
|---|---|---|---|---|
| European call, 1 million paths | 0.27 / 0.26 | **0.10 / 0.04** | 0.04 / 0.02 | numpy 0.05 to 0.07 |
| Asian call, 1 million paths x 12 dates | 4.4 / 3.1 | **1.5 / 0.52** | 0.76 / 0.25 | numpy 1.2, QuantLib 4.2 |
| American puts, 100 strikes x 1,000 steps | 7.5 / 5.3 | **0.34 / 0.35** | 0.27 / 0.30 | numpy 0.18, QuantLib 0.40 |
| Bermudan swaptions, 100 strikes x 600 steps | 22 / 8.2 | **0.29 / 0.32** | 0.44 / 0.52 | numpy 1.3, QuantLib 37 |
| 100,002 options | 2.5 / 0.90 | **0.98 / 0.45** | 0.45 / 0.28 | QuantLib about 12 |
| 100,002 swaps | 4.3 / 1.5 | **0.74 / 0.35** | 0.55 / 0.28 | QuantLib about 33 |
| Their exact deltas, 1.13 million | 8.3 / 2.8 | **2.1 / 0.87** | 1.7 / 0.73 | none |
| Them under 89 scenarios, 8.9 million prices | about 146 / 33 | **7.2 / 2.2** | 6.3 / 2.1 | none |

- **The programs were the gap, not lite.** With lite unchanged, the better programs run 2.6 to 75 times faster on one
  thread, and take at most 2.5 times as long as the SQL written by hand.
- **What is left is mostly two things lite writes.** On Monte Carlo it is the checks: each division, logarithm and root
  first asks whether it can be computed, a third of the European call's time. DuckDB answers `1/0` with infinity, so
  the checks are what makes it an error, and they stay; the ways of writing one that we tried are within 4 ns a row of
  each other. On the options it is `erf`: lite writes its argument out 154 times. With `erf`'s inner values made
  columns, the same program runs in 0.63 / 0.33 s. With the `erf` that has landed since, it runs in 0.61 / 0.31
  (`../erf/`).
- **The answers are the same:** every row and no other, within 8e-14 of the column's largest value (8e-13 for the
  random book's deltas, below). Against QuantLib's own files (`against_quantlib.py`) the hand-written SQL is as close
  as the spikes': options within 3.5e-9, swaps 6.1e-8, scenarios 3.1e-8, deltas 2.0e-11 of each trade's largest, trees
  4e-13.
- **A book that repeats less gains as much.** The test book is 7 swaps copied 14,286 times. A random one (100,002 swaps
  starting on any day of 3.5 years, 13 tenors, a stub on one in five, about 190 kinds of terms) takes 9.0 / 2.7 s with
  the spike's program, 1.1 / 0.45 with the better one and 1.2 / 0.45 by hand. On four threads its deltas go from 4.9 to
  0.82 s, and 12,000 of its swaps under the scenarios from 13 to 0.99 s.
- **How it was timed.** DuckDB 2.0.1's Python package, set up as lite's sessions run, on a 4-core cloud machine: the
  statement and the fetch of its answer, the best of up to 9 runs (one for the slowest), the versions of a table taking
  turns (`runall.sh`). The machine's speed moves by up to 40% from one minute to the next. Each session stays open, so
  a time holds DuckDB's own planning but not lite's (below). The spike's scenarios ran in 8 slices, since the whole
  book needs too much memory: the four-thread time is their sum, the one-thread time 8 times one of them. QuantLib's
  times are from Python, each trade built and priced once: 1,400 options and 700 swaps, scaled up.

### What the better programs do

1. **What depends on the day is made once a day, not once a coupon:** a start day's forward, a payment day's discount
   factor.
2. **A schedule's periods are counted from its two dates,** so it needs no window.
3. **Overnight days are added up once,** as running totals; a coupon is the difference of two.
4. **A row holds several values as columns:** a tree's nodes, a path's dates, a set of scenarios. A step, a sum or a
   lookup is then done for all of them at once.
5. **What cannot change the answer is left out.** A put far enough above its strike is worth nothing, and one far
   enough below is exercised at once: 110,738 of the 500,500 nodes are left, at a strike of 100. The swaptions' tree
   reaches 46 standard deviations of the rate, and 10 are enough. In numpy both give the same prices to the last bit
   (`trees_numpy.py`).
6. **Rows are filtered before they are looked up:** the caps and the swaptions each look up only their own coupons.

The programs with several values to a row were written by a throwaway script, one expression a column (24,000
characters for the swaptions). We know of no form in Pure for one expression over many columns.

### What each step is worth

"Who" says whether lite could do it for any query, or the program has to. Each table's rows keep the changes above them
unless they say otherwise.

**Options**

| Version | What changed | 1 thread / 4 threads | Who |
|---|---|---|---|
| `lite` | | 2.5 / 0.90 s | |
| `grouped` | a window that gives each leg's largest value is a group, joined back | 1.8 / 0.79 s | lite |
| `row_test` | instead of that: each date asks in its own row whether it is the first | 2.0 / 0.78 s | the program |
| `no_window` | the number of periods comes from the leg's two dates, so the schedule needs no window at all | 0.88 / 0.40 s | the program |
| `per_day` | each index's forward and each payment's discount factor are made once per day, not once per coupon | 0.45 / 0.28 s | the program |

Lite's SQL with its shared steps computed at each read, not stored, was slower (`not_stored`, 3.7 / 1.5 s). Pricing the
caps and the swaptions apart, so that no step has to be stored, was no faster (`split`).

**Monte Carlo**

| Version | What changed | European | Asian | Who |
|---|---|---|---|---|
| `lite` | | 0.27 / 0.26 s | 4.4 / 3.1 s | |
| `as_table` | the paths' numbers come from `FROM range(..)`. Lite writes `UNNEST(range(0, 1000000))`, which DuckDB builds as a list of a million values while planning | 0.10 / 0.11 s | 4.0 / 2.5 s | lite |
| `shared` | those rows are made in blocks after a `GROUP BY`, so threads share them; one generated source is read by one thread | 0.11 / 0.04 s | 4.2 / 1.3 s | either |
| `hand` | one row a path and a column a date: the running sum is an addition, with no window and no group | 0.04 / 0.04 s | 0.76 / 0.76 s | the program |
| `blocks` | `hand`, shared out as `shared` | 0.04 / 0.02 s | 0.76 / 0.25 s | the program |

**Trees**

| Version | What changed | 1 thread / 4 threads | Who |
|---|---|---|---|
| American puts: `lite` | one row a node, its neighbour by a window: 50 million rows through it | 7.5 / 5.3 s | |
| `put_levels` | the rows stand for fixed prices and take two steps a round, so a row keeps its place; only the nodes that matter | 1.3 / 1.2 s | the program |
| `put_10x10` | instead of that: a row holds 10 neighbouring nodes and takes 10 steps a round, as arithmetic between columns | 1.9 / 1.0 s | the program |
| `put_10x10_join` | the next row by a join on a whole-number key, not a window | 0.88 / 0.86 s | the program |
| `put_10x5_once` | 5 steps a round; each round's exercise values are columns made once | 0.69 / 0.69 s | the program |
| `put_band_10x8` | and `put_levels`' fixed prices and left-out nodes | 0.27 / 0.30 s | the program |
| Bermudan swaptions: `lite` | | 22 / 8.2 s | |
| `layers_once` | a table each round reads (a row a layer) is made once, before the recursion. DuckDB made it again from 351,000 rows in each of 600 rounds | 17 / 7.5 s | lite |
| `swaption_2x1` | the branches are the same at every step but for the discount, which comes out of the recursion; the swap's bonds are computed once, not per strike | 5.2 / 4.4 s | the program |
| `swaption_10x5` | a row holds 10 nodes and takes 5 steps a round | 0.72 / 0.76 s | the program |
| `swaption_cut_11x5` | only the nodes within 10 standard deviations | 0.44 / 0.52 s | the program |

- With a node a row, the better programs take 1.5 / 1.4 s for the puts and 2.5 / 2.1 s for the swaptions
  (`puts_rows.pure`, `swaptions_rows.pure`): 27 and 39 lines, written by hand.
- The join in place of the window helps only once a row holds several nodes. Bigger blocks were no faster.
- The swaptions' trick needs a tree with constant volatility and equal steps, as this one has.
- An early version dropped a branch at the tree's outermost nodes, and every price still agreed. The final one was
  checked at each of the 1,003 nodes against numpy: within 1e-14 (`trees_numpy.py`).

**Swaps**

| Version | What changed | 1 thread / 4 threads | Who |
|---|---|---|---|
| `lite` | | 4.3 / 1.5 s | |
| `by_day` | the options' changes: no window, forwards and payments made once a day | 0.98 / 0.39 s | the program |
| `hand` | an overnight coupon is the difference of two running totals per day, not its 250 days one by one | 0.55 / 0.28 s | the program |
| Deltas: `lite` | | 8.3 / 2.8 s | |
| `deltas_hand` | the same, with each day's sensitivities made once and summed by curve segment before they are split between its two knots | 1.7 / 0.73 s | the program |
| Scenarios, an eighth of the book: `lite` | | 18 / 5.3 s | |
| `scenarios_1` | the swaps' changes, a row a scenario | 7.1 / 2.0 s | the program |
| `scenarios_15` | a row holds 15 scenarios as columns, so a coupon looks its dates up 6 times, not 89 | 2.3 / 0.72 s | the program |

### Pricing again when the market moves

A book's dates and amounts do not change when the curves move. Kept in tables, they leave only the curves' part to run
again (`stored.py`, by hand). 100,004 trades, the same answers:

| Book | All in one statement, 1 thread / 4 threads | Again, from the tables | The tables, made once |
|---|---|---|---|
| the test book | 0.57 / 0.29 s | **0.21 / 0.11 s** | 1.1 / 0.67 s |
| the random one | 1.2 / 0.43 s | **0.43 / 0.17 s** | 1.8 / 0.79 s |

Keeping only the per-day tables helps a small book most: 9 trades go from 0.19 to 0.05 s, the test book from 0.60 to
0.45 s.

**It can also hurt.** The spike's own program with its per-day tables stored takes 10 / 5.7 s, against 4.8 / 1.4 in one
statement: the first spikes' "4.5 times slower staged". DuckDB then knows the stored tables' true sizes, still takes
the 7.2 million overnight days for one or two rows, and so builds its hash tables on those. The better programs have no
such rows.

### How long lite takes to plan

| Program | Lite planned it in | Lite plans it in now | DuckDB plans it in | DuckDB runs it in, 4 threads | Nodes in the typed program | Nodes one walk visited |
|---|---|---|---|---|---|---|
| options | 0.15 s | 0.08 s | 0.25 s | 0.45 s | 3,340 | 77,859 |
| swaps | 0.3 s | 0.14 s | 0.19 s | 0.35 s | 4,034 | 169,735 |
| deltas | **2.9 s** | 0.18 s | 0.32 s | 0.87 s | 5,669 | 2,102,263 |
| scenarios | **4.8 s** | 0.38 s | 0.40 s | 2.2 s | 12,620 | 3,309,315 |

In a warm process, the fourth time each is planned. A `let` that several places read is one shared object, but some
twenty of the planner's walks went through it again at each read, and lets that read lets multiply. Each of them visits
a node once now, and lite writes the same SQL to the byte (`docs/designs/2026-12-22-planning-visits-once.md`).

### What DuckDB 2.0.1 likes and does not

- **Windows are its slowest step here.** On 1.8 million rows with wide rows, a group's largest value took 0.26 s by a
  window, 0.07 s by a group joined back, and nothing that shows when taken from the list before it is unnested
  (`micro_window.py`). A running total costs about 100 ns a value (`micro_running.py`).
- **A lookup is nearly free when its keys are whole numbers within a million:** 3 ns a row by an inner join. Keys
  spread further apart, or a left join, take 17 to 19; one long list indexed by the day takes 8, and a list per curve,
  joined, 33,000 (`micro_lookup.py`).
- **A lookup's key must come from one table.** The same lookup took 8.2 s with a key computed from two tables in the
  join's condition, and 0.007 s with that key made a column in a subquery first (`micro_keys.py`). It is the likely
  cause of Snowflake's 28-billion-row join above. Two weak keys and an `OR` did the same to the deltas: 8.4 s, and 2.2
  s with one whole-number key a lookup.
- **It takes a range written as a list for one row.** Two lookups into a calendar made that way ran out of 4 GB after 6
  s; with the range written as a table they took 0.01 s (`micro_range.py`). Our own SQL had the same trap: with its
  periods unnested from a list in the `SELECT`, DuckDB took 3 million of them for 10,000, and storing the per-day tables
  made it 2 to 5 times slower, not faster. Its periods now come from a range written as a table.
- **A table of up to 122,880 rows is worked by one thread** until a group or a window shares its rows out. A book of
  100,000 trades is one such block, which is why four threads often add little above.
- **Lists as a row's values are slow:** 3.1 s for the Asian call against 0.76 s as columns, 2.3 s for the puts against
  0.69 s.
- **Arithmetic is cheap:** 0.3 to 0.5 ns an operation and row, `greatest` 2.3 ns, `exp` 3.5 ns (`micro_arith.py`).

### What did not help

- **Pricing each distinct roll of dates once** (`swaps_roll.py`): swaps with the same terms that roll on the same day
  of the month share their coupons, so a swap is the difference of two totals along the roll. 0.40 / 0.22 s against
  0.64 / 0.27 s on the test book, which repeats itself; 1.2 / 0.56 against 1.2 / 0.41 s on the random one.
- **Ranges written as tables, for speed** (`lite_tables`, `better_tables`). The European call aside, it cuts both ways:
  the better swaps program ran a fifth faster on one thread, the better options one a fifth slower on four, the deltas
  the same. It is worth it for the case above, where DuckDB runs out of memory.
- **Denser keys for the swaps' lookups, storing the legs, switching back on the DuckDB optimizer lite switches off, and
  a divisor computed once for its check and its division:** nothing beyond the noise.
- **Recomputing only what a scenario moves** was measured no further than a bound. 72 of the 89 scenarios move one
  point of one curve. The other 17 take 0.9 of the 2.6 s on four threads, and one-point moves cost about what the
  deltas do, so it could save a third at most. With hundreds of curve points it would save most of the time.

### What lite could change, ranked

General changes only. The first two are done. Each of the others needs its own one-page design first.

| | Change | Worth | Risk |
|---|---|---|---|
| 1 | **Visit a shared part of a program once while planning it** (`BUGS.md` 25). *Done* | The two biggest programs planned in 2.9 and 4.8 s, longer than they run on four threads. Now 0.18 and 0.38 s | The same SQL, byte for byte |
| 2 | **Compute `erf`'s inner values once a row**: step 2 of `docs/designs/2026-12-21-compute-once-per-row.md`. *Done, by a shorter formula* (`docs/designs/2026-12-21-erf.md`) | The options from 0.95 to 0.61 s, and no database refuses `erf` of a computed value | |
| 3 | **Make a `let` that a recursion's step reads once, before the recursion** (`BUGS.md` 13) | The spike's swaptions 9 to 23% less; nothing for a program that reads it twice, which lite already stores | Low. A `let` that raises would raise even if no round ran, so the laziness rule applies |
| 4 | **Write a range with constant bounds as a table** (`BUGS.md` 14) | Queries that run out of memory do not. For speed it cuts both ways, by up to a fifth | Low to medium: DuckDB's plans change, some for the worse |
| 5 | **Join each recursion round to one row** ("lockstep", in the bootstrap above) | 15 to 20% of the bootstrap on one thread | A design question: how a program says its rows move together, and the error when they do not |
| 6 | **A window over a whole group becomes a group, joined back** | The spike's options 28% less on one thread, 12% on four; the better programs have no such window | Medium: the rows are read twice, so it loses where they are dear to make; null keys need care |
| 7 | **A way to write one expression over many columns** | Programs with several values to a row could be written by hand, not by a script | A question of language, not of speed |

Two of the first look's proposals are dropped. A program can share a big range among the threads itself (`shared`), and
lite already makes a join's key a column when the program makes it in an `extend`.

## What it taught about lite

- **A filter after a window is folded under it** unless it filters a window column (register S16, legend-engine's
  and PCT's semantics). The first tree was 780% off until the step filtered on the window's own column.
- **Row-level lets are written out at every read.** The inverse normal as a Pure function made 52k characters of SQL
  and ran 2 to 6 times slower than the same steps as columns (5k to 8k characters).
- **A once-used let inside a recursive step is recomputed every iteration** (the Hull-White tree's first form, 38 s).
- **DuckDB misjudges generated ranges.** It estimates `UNNEST(range(...))` at one row, so lookups that shared a
  calendar-name key were joined to each other first: a near cross product that filled 26 GB of temporary space. One
  integer key per lookup (calendar number * 100000 + day number) removed it: 125 ms.
- **`erf` of a computed value is refused on Snowflake, Databricks and four other dialects** (#107's own open item,
  "a column shared within a step"), and every option formula computes its argument. Its expansion is written out at
  every call, about 5,500 characters each, which Snowflake pays for in compiling. Both want lite to write a computed
  value once per row however often a step reads it.
- **Gaps in lite's dialects:** H2 has no placement for an unnest and no column list on a recursive CTE; Postgres gets
  no cast aligning a recursion's column types; on DuckDB an Integer window sum is a HUGEINT, which `range` refuses (the
  spike passes the bounds through a Float); Snowflake's flatten of one list is quadratic (above). **Database limits:**
  SQLite allows no subquery over the recursion's rows in a recursive step, which is how lite writes a filter on a
  window there (SQLite has no QUALIFY), so it refused the corrected tree ("circular reference"; it had run the first
  form, a window with no filter on it); Postgres allows no aggregate in a recursive step; SQLite's ranges (through JSON
  lists) are slow.
- **A Float literal written as a DECIMAL answered wrong in silence** (spike 5). Lite writes a Float literal as the
  DECIMAL of its digits on Snowflake, ClickHouse and BigQuery (register S20: the DOUBLE literal waits on those lanes'
  measurement). Snowflake takes a recursion's column types from its seed, so a seed of `0.0` made the column
  `NUMBER(1,1)` and every round was rounded to one decimal place: knots 2.8e-2 off, and no error. On ClickHouse 26 the
  same literal beside a Float column makes a `Variant` column that `sum` refuses. The spikes' most serious finding: the
  one wrong answer with no error.
- **ClickHouse refused correct dates under an unnest** (spike 5): lite's range check on a date step is computed before
  the join, for every row, because it reads no column. A real fix computes the date once a row and checks that value;
  the spike's check repeats the date's expression, which made the schedule's statement 5 times bigger and 14 times
  slower to plan.
- **Stored lets decide whether a warehouse can run a big query at all.** Without them neither Snowflake nor Databricks
  compiled spike 5's one statement in over 11 minutes; with them Snowflake ran it in 50 to 55 s. On DuckDB they halved
  spike 5 (12.5 to 6.0 s) but made the linear-rates book 4.5 times slower ("Pricing again when the market moves",
  above, says why); lite already stores shared lets on ClickHouse. When to store a let differs by engine and by query:
  a design.
- **Recursions:** Databricks refuses a recursion past 100 rounds or a million rows unless the query raises both (`MAX
  RECURSION LEVEL`, `LIMIT ALL`), which lite does not write (`scripts/databricks-recursion-spike.diff`); lite writes a
  filter on the recursive reference as a derived table, which Snowflake refuses ("'__WALK0' is an invalid Recursive
  CTE"), so the spike puts its round cap in the join's condition; a let over a recursion's result, read twice, was
  written out at each read, the recursion with it, so the spike reads each recursion by name.

## Next

The five spikes are done. Open for the user:

- **Lite bugs to fix as product changes, each with its tests:** fourteen, and one to check, each with what happens, why, where in lite,
  the fix and the evidence, in [`BUGS.md`](BUGS.md). The most serious: a Float literal written as a DECIMAL rounds
  a Snowflake recursion in silence.
- **Designs:** whether lite should store lets as tables, and when, per engine (the strongest evidence: the warehouses
  cannot compile spike 5 without it); whether lite should derive deltas itself; how lite should write a computed
  value once per row (`erf`'s argument, ClickHouse's date check, each Newton step's exponentials); how lite should
  join a recursion's round to one row (lockstep, in "How fast DuckDB can go").
- **DuckDB speed:** written by hand, spike 5's SQL runs 7 to 8 times faster than lite's on one thread, about twice
  numpy's time ("How fast DuckDB can go"). To get there, lite needs to compute a value once per row, then the lockstep
  join. Whether a knot gets a fixed number of Newton steps and an error, instead of being dropped without one after 30
  rounds, is a change of behaviour for the user to decide. Folding the bootstrap inside each row with lists was 3
  times slower on DuckDB.
- **DuckDB speed, the other spikes:** better programs, planned by lite as it is, run within 2.5 times of the best SQL we
  could write by hand ("the other spikes, by hand and in better programs"). For the pricing library: its patterns are
  listed there. For lite: a ranked list. Its first, the time lite took to plan a big program, is done.
- **Money:** a bigger book or bigger warehouses; spike 5's staged runs on Databricks and its 10,000 log-linear run on
  Snowflake (paused with the warehouses).

## Running them

`scripts/` holds the spike tests and the QuantLib reference scripts; `data/` holds the references they wrote and the
linear-rates spike's input. The branch `claude/pricing-spikes` has them wired in and ready to run (the tests, their
data, their targets in `core/BUILD.bazel`, the `scripts/*.diff` patches and #107's commit), with every run's logs and
SQL under `docs/records/pricing-2026-12-20/spikes/runs/` there. It is a backup: nothing on it goes to `main`. To run
one elsewhere, copy its test into `core/src/test/java/com/legend/integration/`, the data
into `core/src/test/resources/pricing-spike/`, and add a target to `core/BUILD.bazel`:

```
junit_test(
    name = "pricing_spike_lr_test",
    memory_mb = 4096,
    size = "enormous",
    env_inherit = ["LEGENDLITE_PCT_CLOUD_PROPERTIES"],
    jvm_flags = [
        "-Dspike.dir=core/src/test/resources/pricing-spike",
        "--add-opens=java.base/java.nio=ALL-UNNAMED",
    ],
    data = glob(["src/test/resources/pricing-spike/*.txt", "src/test/resources/pricing-spike/*.sql"]),
    select = ["--select-class=com.legend.integration.PricingSpikeLrTest"],
    runtime_deps = [":drivers", "@databricks_jdbc//jar", "@snowflake_jdbc//jar"],
    srcs = ["src/test/java/com/legend/integration/PricingSpikeLrTest.java"],
    deps = _TS_EWMA_FORMS_DEPS,
)
```

then `bazel test //core:pricing_spike_lr_test --test_output=streamed` (the base book on DuckDB), with
`--test_env=SPIKE_ONLY=Scale` (the scaled book on one and on 2 and 4 DuckDBs), `Snowflake` or `Databricks` (with
`LEGENDLITE_PCT_CLOUD_PROPERTIES` naming the account file `tools/cloud-lane-credentials.sh` writes), and
`--test_env=SPIKE_REF=staged` for staged reference tables; `--test_env=SPIKE_ONLY=Risk` (the scenarios and the exact
deltas on the test book) and `RiskScale` (both at growing sizes; `--test_env=SPIKE_SLICES=8` prices the largest book's
scenarios in 8 slices, each in a fresh DuckDB). The options spike's target is the same with both tests in `srcs`
(`PricingSpikeLrTest.java` and `PricingSpikeOptTest.java`), `pricing_spike_opt_test` and
`--select-class=com.legend.integration.PricingSpikeOptTest`; it needs #107's commit, and takes `SPIKE_ONLY=Scale`,
`Snowflake` or `Databricks`, `SPIKE_REF=staged`, and `SPIKE_ERF_STEP=distinct` (the default), `none` or `union`. The
references need QuantLib 1.44.1 and numpy (`scripts/*_ref.py`, each with its usage line).

The curve spike's target, with ClickHouse's embedded server among its data:

```
junit_test(
    name = "pricing_spike_curve_test",
    memory_mb = 4096,
    size = "enormous",
    env_inherit = ["LEGENDLITE_PCT_CLOUD_PROPERTIES"],
    jvm_flags = [
        "-Dspike.dir=core/src/test/resources/pricing-spike",
        "-Dembedded.postgres.root=$(rlocationpath @embedded_postgres//:pg/PG_ROOT)",
        "-Dembedded.clickhouse.root=$(rlocationpath @embedded_clickhouse//:clickhouse/CLICKHOUSE_ROOT)",
        "--add-opens=java.base/java.nio=ALL-UNNAMED",
    ],
    data = glob(["src/test/resources/pricing-spike/*.txt", "src/test/resources/pricing-spike/*.sql"]) + [
        "@embedded_postgres//:pg/PG_ROOT",
        "@embedded_postgres//:postgres",
        "@embedded_clickhouse//:clickhouse",
        "@embedded_clickhouse//:clickhouse/CLICKHOUSE_ROOT",
    ],
    select = ["--select-class=com.legend.integration.PricingSpikeCurveTest"],
    runtime_deps = [":drivers", "@clickhouse_jdbc//jar", "@databricks_jdbc//jar", "@snowflake_jdbc//jar"],
    srcs = [
        "src/test/java/com/legend/integration/PricingSpikeLrTest.java",
        "src/test/java/com/legend/integration/PricingSpikeCurveTest.java",
    ],
    deps = _TS_EWMA_FORMS_DEPS,
)
```

With no switch it runs on DuckDB: both curves, the book, the quote deltas, then 1,000, 10,000 and 100,000 quote sets
(`--test_env=SPIKE_SIZES=1000,10000` to choose, `SPIKE_SCEN=0` for none); `--test_env=SPIKE_ONLY=ClickHouse`,
`Snowflake` or `Databricks` runs it there (the warehouses take `SPIKE_BASE=0` to skip the base runs);
`SPIKE_STAGE=lets` stores each let as a table first; `SPIKE_SQL=1` prints the bootstrap's SQL (`all`: every statement
of a staged plan); `SPIKE_STEPS=1` times each statement alone; `SPIKE_CAL=table` takes the calendars' days from a
table. ClickHouse needs `scripts/clickhouse-date-raise-spike.diff` (with it, `SPIKE_CH_NOGUARD=1` writes no date
check at all), Databricks `scripts/databricks-recursion-spike.diff`.

`PricingSpikeTargetsTest` plans every spike for Deephaven and ClickHouse (`SPIKE_TARGETS` to choose): a target with
the same data and flags, all seven test files in `srcs` (the six spikes' and its own),
`--select-class=com.legend.integration.PricingSpikeTargetsTest`, 6144 MB and `runtime_deps = [":drivers",
"@clickhouse_jdbc//jar"]`. The sharded DuckDB runs need DuckDB 2.0.1's Python package; from this folder,
`python3 scripts/curve_run_shards.py data/curve_boot_duckdb.sql data 100000 4 1 staged` (the bootstrap's SQL as lite
wrote it on 2026-12-21; `SPIKE_SQL=1` prints it again).

The hand-written versions (`scripts/curve_speed/`) need the same package. `python3 scripts/curve_speed/bench.py lite
100000 4` runs lite's SQL and keeps its knots as the reference. Then `bench.py <version> 100000 <threads> 3` times a
version and checks its knots against that reference. They write to `$CURVE_SPEED_OUT`, or to the temp folder.
`dump_struct.py` writes the knot rows that `unrolled.py` writes as literals. `prof1.py` profiles one statement, and
`runall.sh` and `par4.sh` run the comparisons with numpy. `fold_parts.py` and the `micro_*.py` scripts each
measure one DuckDB feature, with its usage in its first lines.

The other spikes' hand-written versions and better programs (`scripts/duckdb_speed/`) need the same package and numpy,
and make their tables from `data/`. `python3 scripts/duckdb_speed/bench.py <options|monte_carlo|trees|swaps|swaps_roll>
<version,version> 1,4 3` times versions on one and four threads and checks each against the first; the versions are
each module's `VERSIONS`. `runall.sh <python>` runs every one in the tables above, `slices.py` the spike's scenarios,
`stored.py` the stored tables; `prof.py` shows where one statement's time goes, `against_quantlib.py` checks the
answers against QuantLib's files, and `references.py` times QuantLib and numpy. `trees_numpy.py` checks the swaptions'
tree at every node, and that the nodes left out change nothing. Each `micro_*.py` measures one thing DuckDB does.

`PricingSpikePlanTest` plans the better programs again: a target like the first one above, with the four test files it
takes tables from (`Lr`, `Opt`, `Mc`, `Hw`) and its own in `srcs`, `env_inherit = ["SPIKE_PURE"]` and #107's commit.
With `SPIKE_PURE` naming the folder of `.pure` files, and `--spawn_strategy=local --strategy=TestRunner=local` so that
the test may write there, it puts lite's SQL beside each.
