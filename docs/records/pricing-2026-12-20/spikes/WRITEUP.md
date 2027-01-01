# The pricing spikes: what we built, what we tried, what we learned (2026-12-21)

This is the full account of the five pricing spikes, written for a reader who is not a pricing expert. For each
spike it covers what was priced and why it matters, how the method works, how it was written in lite, what was tried
along the way (the dead ends included), and the results. The [README](README.md) beside this page is the record the
spikes kept as they ran; [`BUGS.md`](BUGS.md) lists the lite bugs they found; `scripts/` and `data/` hold the code
and the reference numbers. Nothing here is for `main`: the spikes report and assert nothing.

## Contents

1. [The answer in one page](#the-answer-in-one-page)
2. [How every spike was built and checked](#how-every-spike-was-built-and-checked)
3. [Words used throughout](#words-used-throughout)
4. [Spike 1: trees](#spike-1-trees)
5. [Spike 2: Monte Carlo](#spike-2-monte-carlo)
6. [Spike 3: linear rates, at scale, and risk](#spike-3-linear-rates-at-scale-and-risk)
7. [Spike 4: options](#spike-4-options)
8. [Spike 5: building the curves (bootstrapping)](#spike-5-building-the-curves-bootstrapping)
9. [How fast DuckDB can go](#how-fast-duckdb-can-go)
10. [The engines side by side](#the-engines-side-by-side)
11. [What lite needs](#what-lite-needs)
12. [Decisions open for the user](#decisions-open-for-the-user)
13. [Where everything is](#where-everything-is)

## The answer in one page

**The question** (the user, 2026-12-21): can pricing and risk "be built for real" in lite? Each spike writes a pricing
method in lite's Pure, lets lite plan it into SQL, runs that SQL in a database, and checks every number. The check is
against QuantLib 1.44.1, the open-source pricing library, or against the same method written separately in numpy.
Java computes no value: the database does all the arithmetic, as lite's execution tenet requires.

**The answer: yes for accuracy, mostly for speed, and lite has fixes to make.**

- **Accuracy.** Every price matched its reference to 13 to 15 significant digits, the size of the rounding in a
  computer's arithmetic. Every risk number matched QuantLib's as closely as QuantLib's own bumps allow. No method had
  to be simplified to fit SQL.
- **Breadth.** The spikes cover:
  - trees, for options that can be exercised early (American and Bermudan);
  - Monte Carlo, for options that depend on a price's path (Asian);
  - linear rates: swaps, an FRA and a deposit, with real holiday calendars, payment schedules and day counts;
  - options priced by formula: FX options, caps and floors, swaptions;
  - building the curves themselves from market quotes;
  - exact risk for the linear rates and the curves.
- **Speed on one DuckDB.** It ranged from 5 times faster than QuantLib to 7 times slower:
  - 5 times faster on the Bermudan tree, because lite fits the tree once for all swaptions;
  - 7 times slower on the American tree.
  - For building curves for 100,000 sets of quotes, lite was 5 to 10 times faster than QuantLib per core, and about
    14 times slower than bare arithmetic in numpy.
  - Written by hand, the same curve SQL runs 7 to 8 times faster than lite's on one thread: about twice numpy's
    time.
- **Scale.** Splitting the trades across separate DuckDBs works, because no trade reads another. Four DuckDBs on one
  thread each, a quarter of the trades each, match or beat one DuckDB on four threads.
- **Warehouses.** Snowflake and Databricks priced the swaps and the options once the shared tables (calendars,
  curve grids) were stored first; Snowflake built the curves that way too. As lite writes the queries today,
  Snowflake chose a 28-billion-row join for the swaps, and neither warehouse finished compiling the curves in over
  11 minutes.
- **What it costs lite.** The spikes found 14 bugs and gaps, and one more to check. One bug is a silent wrong answer
  on Snowflake: a Float literal written as a DECIMAL. They point to four designs:
  - compute a value once per row;
  - store a shared intermediate result as a table, and when;
  - join a recursion's round as one row;
  - let lite derive exact risk itself.

| Spike | What was priced | Matched its reference to | Speed (DuckDB 2.0.1, 4 cores) |
|---|---|---|---|
| 1A. Tree | American puts, 100 strikes x 1,000 time steps | 1.2e-14 relative (QuantLib) | 4.3 s (QuantLib 0.58 s, one thread) |
| 1B. Tree | Bermudan swaptions, 100 strikes x 600 time steps, one shared Hull-White tree | 1.0e-13 relative | 7.6 s (QuantLib 38.9 s) |
| 2. Monte Carlo | European and Asian calls, up to 1 million paths x 12 dates | the same estimator in numpy, to 4e-14 | Asian, 1 million paths: 3.9 s (QuantLib 4.0 s, numpy 1.3 s) |
| 3. Linear rates | 7 swaps, an FRA and a deposit; four curve set-ups | 232 coupons: dates exact, amounts to 3.6e-14; prices within 2e-8 | 0.125 s; 100,002 swaps in 1.46 s |
| 3. Risk | the book under 89 scenarios; exact deltas to 36 curve knots | scenarios within 3.1e-8; deltas within 3e-11 of each trade's largest | 0.76 s and 0.28 s; at 100,002 swaps, 39 s and 3.4 s |
| 4. Options | 5 FX options, 4 caps and floors (81 caplets), 5 swaptions | within 2.9e-9 on notionals of 5e6 to 2e7 | 0.13 s; 100,002 options in 0.85 s |
| 5. Curves | EUR_D from 12 quotes, then EUR_3M from 11; exact quote deltas; up to 100,000 quote sets | knots within 3.8e-15 (6.8e-15 log-linear); 736 quote deltas within 1.6e-11 | both curves 0.3 s; 100,000 quote sets 12.5 s as lite writes it, 6.0 s with shared results stored, 1.6 to 1.7 s written by hand |

## How every spike was built and checked

**The path.** Each spike is a test class (`scripts/PricingSpike*Test.java`) holding Pure code:

1. lite compiles and plans the Pure into SQL;
2. lite's own runner sends that SQL to the database;
3. the typed rows that come back are compared with a reference file.

The test prints its findings and asserts nothing. To run one, it is copied into `core/` with a build target
([README, "Running them"](README.md#running-them)).

**The references.** Each reference is a Python script, `scripts/*_ref.py`, run with QuantLib 1.44.1. Each script also
writes the spike's input data, so both sides price the same trades. Monte Carlo's own answer is random, so lite cannot
match QuantLib's to the last digit there. Instead, the spike's exact method was written again in numpy and matched to
the last digits, and QuantLib's exact formulas check that the method is right.

**The databases.**

- DuckDB 2.0.1 ran every spike.
- Postgres, SQLite and H2 (in-process) were tried on the trees and Monte Carlo, until the user said "Not that
  interested in SQLite or h2".
- ClickHouse 26.3 (embedded) ran the curves.
- Deephaven 43.1 was planned only.
- Snowflake (a Small warehouse) and Databricks (serverless 2X-Small) ran the linear rates and the options, and
  Snowflake the curves too, at their present sizes.

**The machine.** One 4-core, 15 GB cloud container. Times are the best of 2 or 3 runs, and they move by 10 to 30%
from run to run. The container moved to a machine about 20% slower during the DuckDB speed work; that section's tables
were all timed on the slower one.

**How to read the accuracy numbers:**

- *"1e-14 relative"*: the two answers agree in their first 14 significant digits. A double holds about 16, so they
  differ only in the rounding of the last one or two. Two correct programs adding the same numbers in another order
  differ by as much.
- *"within 2e-8 on notionals of 1e6 to 2e7"*: an absolute difference of two hundred-millionths of a currency unit,
  on trades of millions.

**The rules the spikes kept:**

- the database computes every value, and Java computes none (the execution tenet);
- QuantLib's answers come from running it, never from memory;
- every number in this page comes from a run, a reference file or the README.

## Words used throughout

*Money and time*

- **Present value (NPV, the price):** what a trade's future payments are worth today, added up.
- **Discount factor:** what 1 paid on a future date is worth today. At about 3% a year, a payment in a year is worth
  about 0.97.
- **Notional:** the amount a trade's interest payments are computed on.
- **Basis point (bp):** a hundredth of a percent, 0.0001.
- **Day count:** the rule turning two dates into a fraction of a year. ACT/360 counts the days and divides by 360;
  30/360 counts every month as 30 days. The spikes use five of these rules.
- **Calendar and business-day rules:** a market's holidays. A payment due on a holiday moves to a business day:
  - *following:* the next business day;
  - *preceding:* the one before;
  - *modified following:* the next one, unless that is in the next month, in which case the one before.
- **Schedule:** a trade's payment dates. They are counted back from the end date every 3, 6 or 12 months, then moved
  to business days. A shorter first period is a *stub*.

*Curves*

- **Curve:** the discount factors for every future date, made from a few points and filled in between them.
- **Knot (or pillar):** one of a curve's points, such as 1 week, 1 year, 10 years.
- **Zero rate:** another way to write a discount factor: z with discount factor = exp(-z x t).
- **Interpolation:** how a curve fills in between knots:
  - *linear zero rates:* draw straight lines between the knots' zero rates;
  - *log-linear discount factors:* draw straight lines between the logarithms of their discount factors.
- **Extrapolation:** how a curve continues after its last knot (a flat forward rate or a flat zero rate).
- **Forward rate:** the rate implied today for a future period, from the discount factors at its two ends.
- **Bootstrapping:** working out a curve's knots from market quotes, one knot at a time, so that each quoted
  instrument is worth exactly zero.
- **EUR_D and EUR_3M:**
  - EUR_D is the euro overnight curve, which discounts.
  - EUR_3M is the curve for 3-month EURIBOR, which projects term-rate coupons.

*Products*

- **Swap:** two streams of payments exchanged, one fixed and one floating. The floating side pays either a term rate
  (such as 3-month EURIBOR, "E3M") or an overnight rate compounded day by day (such as ESTR or SOFR).
- **FRA:** one future period's rate, agreed today.
- **Deposit:** a loan for one period at a fixed rate.
- **Option:** a right, not an obligation. A call is the right to buy and a put the right to sell, at the strike.
- **Exercise styles:**
  - *European:* exercised only at the end;
  - *American:* exercised any day;
  - *Bermudan:* exercised on a few set dates.
- **Swaption:** an option to enter a swap.
- **Cap and floor:** a series of options on a floating rate, one per period. Each one is a caplet or a floorlet.
- **Asian option:** an option paid on the average of a price over several dates.
- **Volatility:** how much the underlying moves:
  - *Black:* as a percentage of its level;
  - *Bachelier:* in absolute terms (basis points).
- **N(x):** the normal distribution function, which every option formula needs. dunstanm's `erf` gives it in the
  database (#107).

*Risk*

- **Delta:** how much a trade's price moves when one input moves.
- **Exact delta:** the derivative computed by the chain rule, with no bump.
- **Bump and reprice:** move the input a little, price again, and take the difference. It is an approximation:
  - *one-sided:* move it up only;
  - *central:* move it up and down and average, which is much closer.
- **Knot delta and quote delta:**
  - a knot delta is a delta to a curve's knot;
  - a quote delta is a delta to the market quote the knot was built from, which is what a trader hedges with.
- **Scenario:** a whole set of moved inputs. Pricing the book under each one is a scenario run.

*Methods*

- **Tree:** a grid of possible futures, step by step. The price is worked out backwards from the end.
- **Monte Carlo:** simulate many possible futures, pay each one off, and take the average.
- **Newton's method:** solve f(x) = 0 by repeating x <- x - f(x) / f'(x). Each repeat roughly doubles the correct
  digits, so a few repeats reach full precision.

*Databases and lite*

- **Recursion (a recursive common table expression):** a query that repeats a step on its own last result. It is
  SQL's loop; each repeat is a *round*.
- **Window function:** a value from neighbouring rows, such as the next row's value or a running sum.
- **Unnest (lateral, flatten, `range()`):** one row made into many, such as one row per day of a period.
- **Let:** a named intermediate result in Pure. Lite writes it as a common table expression inside one statement.
- **Stored let (staged):** the intermediate result computed and kept as a table first. Then the database knows its
  size. Lite does not do this yet, except on ClickHouse; the spikes' harness did it by hand.
- **Shard:** a slice of the trades priced by its own database process.

## Spike 1: trees

Trees price options that can be exercised early. They have no formula, because at every moment the holder chooses
between exercising now and waiting. A tree lays out the possible futures step by step, then works backwards from the
end, making that choice at every point. A tree is a loop over time steps, which in SQL is a recursion.

### 1A. American put on a binomial tree (CRR)

**What it prices.** An American put: the right to sell a stock at the strike on any day until expiry. The set-up:

- the stock at 100; interest 5%; dividends 2%; volatility 30%; one year;
- strikes from 80 to 120;
- QuantLib's `BinomialVanillaEngine` with the Cox-Ross-Rubinstein ("crr") tree.

**The method.**

1. Split the year into n steps. In each step the price goes up or down by a fixed factor.
2. After n steps there are n + 1 possible prices. At each one, the put is worth what it pays: strike minus price, or
   nothing.
3. Step back one step at a time. A point's value is the larger of:
   - exercising now: strike minus price;
   - waiting: the two later values, weighted by their probabilities and discounted for one step.
4. The value at the first point is the price.

**In lite.** One query per run, all strikes at once:

- *The last step's points* are one row per strike and point. They come either from `range(0, n + 1)` unnested beside
  each strike, or from a small counting recursion (the "counted" form).
- *Each round of the backward recursion* takes one step. A window function reads each point's upper neighbour
  (`lead` over strike and point) and computes the larger of exercising and waiting.
- *The result* is the price at step 0, one per strike.

**What we tried, in order:**

1. **Run 1 did not start.**
   - H2 refused it at planning: lite writes no unnest on H2.
   - The test could not see its reference files, because Bazel's sandbox hides the folder they were in. They became
     test data.
   - The counted form of the leaves, which needs no unnest, was added then.
2. **Run 2: every price 780% off,** on DuckDB and SQLite alike.
   - Each round keeps only the points that have an upper neighbour. In the Pure, that filter came after the window.
   - Lite moved the filter under the window, as legend-engine and PCT define it (register S16). So the window read
     the wrong neighbours.
   - The fix: filter on the window's own column (`vup->isNotEmpty()`), which lite writes after the window.
3. **Run 3: right on DuckDB.**
   - Results: 4.4e-14 at 5 strikes x 100 steps, exact at 1 x 1,000, 1.2e-14 at 100 x 1,000, in 4.3 to 4.4 s.
   - SQLite now refused it ("circular reference: __WALK0"). On SQLite, lite writes the filter on a window as a
     subquery over the recursion's rows, and SQLite does not allow that in a recursive step. It had run the wrong
     form, which had the window in the step directly.
   - H2 refused both forms: the unnest at planning, and the counted form for a missing column list on its recursion
     (`BUGS.md` 7).
4. **Postgres, after two set-up fixes: right.**
   - Results: 4.4e-14 and 1.2e-14.
   - 100 x 1,000 took 54 s, 12 times DuckDB.

**Result.** 100 strikes x 1,000 steps:

- every price within 1.2e-14 of QuantLib, relative;
- 4.3 to 4.4 s on DuckDB, against 0.58 s for QuantLib on one thread;
- the same time as SQL written by hand for this tree the day before (4.2 to 4.5 s), so lite's SQL cost nothing extra.

The tree is 1,000 rounds of a recursion that starts with 100,100 rows: about 50 million points in all.

### 1B. Bermudan swaption on a Hull-White tree

**What it prices.** A Bermudan payer swaption: the right to enter a swap that pays a fixed rate, on any of five yearly
dates. Exercising in year 1 enters a 5-year swap; waiting to year 3 enters what is left of it, 3 years. The set-up:

- interest rates move by the Hull-White model: mean reversion 0.1, volatility 0.01, on a flat 3% curve;
- 30/360 day count, no holiday calendar, annual payments on both legs;
- strikes from 2% to 4%;
- QuantLib's `TreeSwaptionEngine`.

**The method.** Two passes over a trinomial tree, in which each point has three children (up, middle, down):

1. **Fit the tree forward.** Step by step from today, shift each layer of the tree so that it prices today's curve
   exactly. The shift for a layer depends on the "state prices" of the layer before (the value today of 1 paid at
   each point), so the fit is a loop.
2. **Roll each swaption back,** from the swap's last payment to today. Each point's value is its children's values,
   weighted by the branch probabilities and discounted at the point's own rate. On an exercise date, the option is
   worth the larger of exercising (entering the swap) and waiting.

**In lite.**

- **The forward fit** is a recursion whose step has a window sum and an aggregate:
  - the window sum gives the layer's total of state prices, from which comes the layer's shift;
  - the aggregate adds up what each point of the next layer receives from its parents.
- **The fitted tree is made once and shared.** Every point's three children, their probabilities and the point's
  discount are one table, and all 100 swaptions read it. QuantLib fits the tree again for every swaption.
- **The rollback** is a second recursion, one round per step, for all swaptions at once. The fast form:
  1. reads each point's neighbours by `lag` and `lead`;
  2. finds by arithmetic the parents whose middle child it is, among the five points around it;
  3. joins a small table of each layer's shift and bounds.

**What we tried, in order:**

1. **The method first, without lite.**
   - QuantLib's source was read for how it builds and fits the tree.
   - The same tree was written in plain Python (`hw_ref.py`). It matched QuantLib to 1.1e-14 at 5 strikes x 60 steps
     and 5.3e-14 at 100 x 600, so the method was understood before any Pure was written.
   - A probe confirmed DuckDB allows a GROUP BY in a recursive step.
2. **First form: right, but slow.**
   - The rollback joined the whole tree table on each point's children, then grouped.
   - Results: 7.0e-15 and 5.4e-14, but 37.8 s at 100 x 600.
   - Why: the tree was a let used once, so lite wrote it inside the rollback's recursive step, and the database
     rebuilt it every round (`BUGS.md` 13).
3. **Second form: the fast rollback above.**
   - Results: 1.6e-14 and 1.0e-13, in 7.6 s.
   - Its SQL is bigger, 23,000 characters against 17,000. Lite writes the let-bound numbers out at every use
     (`BUGS.md` 12).
4. **Postgres: refused.**
   - Lite writes no cast to make a recursion's column types agree ("column 2 has type integer in non-recursive term
     but type bigint overall", `BUGS.md` 8).
   - Postgres also forbids the forward fit's GROUP BY in a recursive step. A fit by windows alone would be needed; it
     was not tried.

**Result.** 100 strikes x 600 steps:

- every price within 1.0e-13 of QuantLib, relative;
- 7.6 s on DuckDB, against 38.9 s for QuantLib.

QuantLib is slower here because it fits the tree again for each swaption, while lite fits it once. `hw_ref.py` also
writes the same tree independently in plain Python, which matches QuantLib too. So both the tree and QuantLib's use
of it are checked.

## Spike 2: Monte Carlo

**What it prices.** Three calls on a stock at 100, strike 100, interest 5%, dividends 2%, volatility 30%, one year:

- **a European call,** paid on the final price;
- **two Asian calls,** paid on the average of 12 monthly prices:
  - *arithmetic:* the ordinary average;
  - *geometric:* the exponential of the average of the logarithms.

The European call and the geometric Asian have exact formulas, which check the simulation. The arithmetic Asian has
none: it is the case where Monte Carlo is the method.

**The method.** Simulate many possible paths of the stock price. Pay each path off, take the average, and discount
it. Three things make this hard in a database:

1. **The random numbers must be the same on every database, every run.** So they are quasi-random rather than
   random: an R-sequence, where path n's number is the fractional part of 0.5 + n x alpha, with alpha from a
   generalized golden ratio. This uses only multiplication and `floor`, which every database computes the same way.
   One alpha per month gives the 12 monthly numbers.
2. **Turning a uniform number into a normally distributed one needs the inverse normal function,** which databases
   do not have. It is written in Pure: Wichura's algorithm AS241, accurate to about 1e-16, as ratios of polynomials.
3. **A path is a running sum** of its monthly moves. That is a window sum over the months of each path.

**In lite.**

- paths and months are rows, made by `range()`;
- the uniform numbers and the inverse normal are columns, computed by `extend`;
- the path's log-price is a running sum, by a window over (path, month);
- the average is a `groupBy` per path, and the price an aggregate over all paths.

**The references.**

- `mc_ref.py` runs QuantLib's exact European and geometric Asian formulas.
- It also runs QuantLib's own Monte Carlo for the arithmetic Asian (with a control variate), at 2^20 paths.
- And it writes the spike's own method, the same R-sequence and AS241, in numpy. Lite's answer should match that to
  the last digits.

**What we tried, in order:**

1. **Choosing the random numbers.**
   - The plan asked for numbers made from arithmetic alone, so every database gives the same ones.
   - Lite's md5 and sha functions and Halton sequences were considered.
   - The R-sequence was chosen: it needs only multiplication and `floor`.
2. **AS241 as a Pure function.** It first failed to parse, so its polynomials were generated as nested multiply-adds
   (Horner form). Then a set-up bug in the test was fixed.
3. **The function form: right, but big.**
   - It made 52,000 to 54,000 characters of SQL, because lite writes the function's row-level lets out at every read
     (`BUGS.md` 12).
   - At 1 million paths: the European in 1.0 s, the Asians in 6.8 s.
4. **The columns form:** AS241's steps as `extend` columns.
   - 5,000 to 8,500 characters, 2 to 6 times faster.
   - At 1 million paths: the European in 0.45 s, the Asians in 3.9 s.
5. **SQLite: right to the last digit, but slow.** At 10,000 paths: 25 s for the European and 280 s for the Asians,
   in either form. SQLite's ranges are built through JSON lists, and those dominate.
6. **H2:** refused at planning (no unnest).

| DuckDB, best of 3 | Function form | Columns form |
|---|---|---|
| European, 10k / 100k / 1M paths | 286 / 316 / 999 ms | 49 / 66 / 448 ms |
| Asian, 10k / 100k / 1M paths | 353 / 921 / 6,837 ms | 75 / 329 / 3,860 ms |

**Result.**

- **Against the numpy twin:** to 4e-14, so lite computes the method exactly.
- **The method itself,** at 1 million paths, against QuantLib:
  - the European call 13.020285 against the formula's 13.020281;
  - the geometric Asian 7.43119 against the formula's 7.43181;
  - the arithmetic Asian 7.84622 against QuantLib's Monte Carlo 7.84657 +- 0.00074.

  These are the method's own errors at that many paths, not lite's.

- **Speed:** the Asian calls at 1 million paths x 12 months took 3.9 s on DuckDB.
  - numpy took 1.3 s for the same method.
  - QuantLib's own Monte Carlo took 4.0 to 4.1 s. It uses its own numbers (Sobol), so this compares time only.

## Spike 3: linear rates, at scale, and risk

Linear rates are most of a rates desk's book: swaps, FRAs and deposits. No option is involved; the price is each
payment times its discount factor, added up. The hard part is not the arithmetic but the dates. Which days are
holidays, when each payment falls, how long each period is in years, and which rate each period pays must all match
the market's conventions exactly. A payment one day off is a wrong price. This spike is version 1's whole path.

### What the spike covers

- **Calendars from holiday lists:** TARGET (the euro calendar), US SOFR's, and their join. Business days are numbered
  by a running count, so "the next business day" and "5 business days later" are each a lookup by number: an
  equality join, which every database does fast.
- **Schedules by QuantLib's backward rule:** dates counted back from the end, with stubs and the end-of-month rule,
  then moved to business days.
- **Payment lags** on another calendar.
- **Five day counts:** ACT/360, ACT/365F, 30/360 bond basis, 30E/360 and ACT/ACT ISDA.
- **Three kinds of coupon:**
  - *fixed;*
  - *term-rate,* fixed two business days before the period, with the forward on the index's own dates;
  - *overnight,* compounded daily, plain, with a 2-day lookback, or with a 2-day lockout.
    - Not tried: an observation shift. The book has a `shift` column, always 0, and the spike's Pure never reads it.
    - Nor a coupon whose day count is not its index's. Both need the ratio version 1's page gives; without it a coupon
      is up to 7e-4 of its notional off (`scripts/overnight_ref.py`: with it, within 2e-15 of QuantLib).
- **Products:** 7 swaps, an FRA and a deposit, in EUR and USD.
- **Four curve set-ups:** linear zero rates or log-linear discount factors, each with a flat forward or a flat zero
  rate after the last knot.
- **The curve as a daily grid:** every curve's discount factor for every day, made once. Each payment looks up its
  day.

### What we tried, in order

1. **The plan:** three curve interpolations, every number against QuantLib, 100,000 swaps, on DuckDB, H2 and SQLite.
   Two interpolations were built, because QuantLib's Python has no third curve class to check a third against.
2. **First plan: refused.** Two sides of a join both had a column `rd`, and lite needs distinct names there. The
   helper columns got prefixes.
3. **First run: DuckDB filled its temporary space** ("No space left on device", with 26 GB free). Run one let at a
   time, one ran out of memory.
   - DuckDB's plan showed the cause: it estimated the generated range of days at one row, so it joined the lookups to
     each other first, on the calendar's name alone. That is a near cross product, about 150 million rows.
   - The fix was one integer key per lookup: calendar number x 100000 + day number.
4. **Second run: right.**
   - All 232 coupons matched: dates exact, amounts to 3.6e-14.
   - Prices were within 8.4e-9 (linear zero) and 1.7e-8 (log-linear).
   - It took 125 to 132 ms.
5. **SQLite:** lite planned it (57,632 characters of SQL), but it had not answered when the user said "Not that
   interested in SQLite or h2", and was stopped. H2 and Postgres were not run for this spike.
6. **Ready for scale.** Fixed-size ranges became ranges sized per row:
   - each schedule's range has as many dates as it needs (months spanned divided by the period, plus 2);
   - each overnight coupon's days come from a range per coupon and an equality join.

   DuckDB then refused `range` of a window sum, which on DuckDB is a HUGEINT (`BUGS.md` 5). The spike passes the
   bounds through a Float.

### Result

- **Dates:** all 232 coupons exact against QuantLib.
- **Amounts:** within 3.6e-14 relative.
- **Prices:** within 2e-8 under all four curve set-ups, on notionals of 1e6 to 2e7.
- **Speed:** the whole book in 125 ms on DuckDB.

### At scale: 100,002 swaps, sharded DuckDBs and the warehouses

The user's question (2026-12-21): "can we run it massively in parallel on embarrassing parallel duckdbs sharded by
instrument or can we run in snowflake/Databricks in massive parallel".

**The book.** 14,286 copies of the 7 swaps, made in each database from the base book, so 100,002 swaps. That is
157,146 legs, about 3.3 million coupons and 7 million overnight days. Each copy moves the base trade a little:
notional, rate and dates, every change exact in binary arithmetic. QuantLib priced 100 of the copies as a check.

| Where | How | 100,002 swaps |
|---|---|---|
| DuckDB, one, 4 threads | as lite writes it | 1.46 s: about 140 ms fixed, then 13 us a swap |
| DuckDB, 2 at once, 2 threads each | split by copy | 1.37 s |
| DuckDB, 4 at once, 1 thread each | split by copy | 1.37 s |
| Snowflake, Small | as lite writes it | did not finish: a 28-billion-row join, cancelled at 10 minutes |
| Snowflake, Small | staged, and lite's flatten patched | 18 to 25 s: compiling 5 to 8 s, running 12.5 to 17 s |
| Databricks, 2X-Small | as lite writes it | 58 to 70 s: compiling about 31 s, tasks 7 to 9 s, the rest scheduling |
| Databricks, 2X-Small | staged | 10.2 to 10.6 s: compiling 4 s, running 6 s |
| DuckDB, one, 4 threads | staged | 6.6 s |

*Staged* means the business days, the adjustment table and the discount-factor grid were made first, each by its own
lite query, and stored as tables. A real system has that shape anyway: calendars and curves are built once a day and
shared by every book.

Every run priced the same 100,004 trades to 1.5e-14 of one DuckDB's answer. Against QuantLib, prices were within
6.5e-8 on notionals up to 3.5e7.

**What it showed:**

- **Sharding by trade works.** No trade reads another, a shard's fixed cost is about 140 ms, and four 1-thread
  DuckDBs on a quarter each match one 4-thread DuckDB on all. Across machines, throughput grows with the machines.
- **Snowflake's optimizer, given lite's query as it is, joined two lookup tables before the legs:** 2.9 billion rows,
  then 28 billion. Two things caused it:
  - a lookup keyed by an expression over two tables: the payment date, from one table's business-day number plus
    another's lag;
  - generated calendars, which Snowflake sizes as tiny.

  Staging the reference tables removed every such join.

- **Lite's Snowflake dialect flattens one list quadratically** (`BUGS.md` 10). An overnight coupon's 250 days cost
  250 x 250. Patched on the spike branch (`claude/pricing-spikes`) only, the staged book went from over 5 minutes to 18 to 25 s.
- **Databricks's cost was fixed overhead:** a 31-second compile and about 25 seconds of scheduling for 37,000
  characters of SQL, the same for 9 trades as for 100,002.
- **The best shape differs by engine.** Staged is the warehouses' fix, but DuckDB was 4.5 times slower staged.

**The order it was tried in:**

1. **One DuckDB at growing sizes:** 7, 12,495, 24,997, 50,001 and 100,002 swaps in 140, 413, 593, 806 and 1,458 ms.
   Then 2 and 4 DuckDBs at once: 1,368 and 1,367 ms.
2. **Snowflake, as lite writes it.** The base book was right (coupons to 2.9e-14) in 10 to 20 s. The 100,002 swaps
   were cancelled at 10 minutes. The plan joined the business days to the legs with no key: 2.9 billion rows, then
   28.3 billion.
3. **Databricks, as lite writes it.** The base book took 69 to 72 s; 100,002 swaps took 58 to 70 s, about 31 s of it
   compiling.
4. **Snowflake, with a stored table of day numbers instead of `range()`.** Worse: even the base book made a
   500-million-row join, 65 to 98 s. Reverted.
5. **Snowflake, staged.** The base book took 8.7 to 10.6 s. 100,002 swaps ran over 5 minutes, all in the quadratic
   flatten.
6. **Snowflake, staged with the flatten patched:** 18 to 25 s.
7. **Databricks, staged:** the base book in 8.2 to 9.0 s, 100,002 swaps in 10.2 to 10.6 s.
8. **DuckDB, staged:** 6.6 s, 4.5 times slower than as written. Why was not found.

### Risk: scenarios and exact deltas

The user asked earlier whether risk is "an approximation of the delta or the real math derivative". This part
computes both, on the same book, and checks both against QuantLib.

- **Scenarios.** A table of every knot's shift per scenario, 89 in all:
  - each of the 36 knots (3 curves x 12) moved 1bp up and 1bp down;
  - parallel shifts of 1, 10 and 100bp each way;
  - a steepener and a flattener;
  - each currency alone;
  - six irregular shocks.

  One query prices the book under all of them. The dates, schedules and year fractions are worked out once; each
  scenario repeats only the curve's grid and the lookups into it.

- **Exact deltas: the derivative of each trade's price by each knot's zero rate, by the chain rule.**
  - A discount factor on the grid moves with at most two knots: its segment's ends.
  - So a "sensitivity grid" holds each day's derivative by those two knots: at most two rows a day.
  - Each price lookup then becomes at most two sensitivity rows, times the price's own derivative by that lookup.
    Those derivatives were written out by hand for fixed, term-rate and overnight coupons, the FRA and the deposit.
  - A trade's delta to a knot is the sum. No bump and no scenario are involved: 64,000 characters of SQL.
- **QuantLib's deltas,** the reference, are central bumps of 2e-4 and 1e-4, combined (Richardson). At smaller bumps
  QuantLib's own rounding dominated.

| | Test book (9 trades) | 100,002 swaps, one DuckDB, 4 cores |
|---|---|---|
| One price | 0.14 s | 1.46 s |
| 89 scenarios, one query | 0.76 s; 801 prices within 3.1e-8 of QuantLib | 8.9 million repricings: 8 slices, 39 s one after another, 5.8 s on 8 machines |
| Exact deltas, all 36 knots | 0.28 to 0.31 s; within 2e-11 to 3e-11 of each trade's largest delta | 3.4 s, 1.13 million (trade, knot) rows |
| 1bp bumps from the scenarios | central: within 4e-8 of the exact deltas; one-sided: 2.5e-4 off | |

**What it showed:**

- **Exact deltas cost about two pricings, whatever the number of knots.** This is because each discount factor moves
  with at most two knots. Bump and reprice needs a repricing per bump: 72 for these 36 central deltas.
- **The approximation matters only for one-sided bumps:** central 1bp bumps were within 4e-8 of the exact derivative.
  Exact deltas are cheaper and need no bump size.
- **Scenarios share the dates.** At 100,002 swaps a scenario's repricing cost 4.4 us, against 14.6 us for a fresh
  pricing.
- **The chain rule was written by hand, product by product.** For every product, lite should derive it itself (a
  design question).
- **Memory, not CPU, set the slice size.** A quarter of the book under 89 scenarios came near DuckDB's 8 GB limit, and
  one slice spilled to disk and took 49 s. Slices of 12,500 swaps stayed at 4 to 6 s.

**The order it was tried in:**

1. **First run.** The scenarios were right at once: 89 scenarios x 9 trades in one query, 760 ms, all 801 prices
   within 3.1e-8. The exact deltas were within 2.2e-10 (linear zero) and 9.4e-10 (log-linear) of QuantLib's, which
   then used bumps of 1e-5 and 5e-6.
2. **The difference was QuantLib's.** A probe of one delta showed QuantLib's answer moving in its 8th digit with the
   bump size: ...812791 at a bump of 1e-3, ...929947 at 1e-6, ...206232 at 1e-7. Lite's exact delta, ...812742,
   agreed with the steadiest one. With bumps of 2e-4 and 1e-4, the deltas agreed to 2.0e-11 and 3.0e-11.
3. **At 994 and 9,996 swaps:** 89 scenarios in 1.4 and 4.1 s, exact deltas in 0.37 and 0.83 s.
4. **100,002 swaps.** The exact deltas took 3.5 s, 1.13 million (trade, knot) rows. The 89 scenarios took several
   tries:
   - in one query, the run was killed for memory (the JVM's 4 GB and DuckDB's 12 GB on a 15 GB machine);
   - four slices in one session took 154 s, spilling to disk;
   - four slices, each in a fresh DuckDB, took 77 s;
   - eight slices took 39 s, 4.4 us a repricing.

## Spike 4: options

European options have formulas, so no tree or simulation is needed. Each formula needs N(x), the normal distribution
function, which databases do not have. dunstanm's PR #107 adds `meta::legend::lite::erf`, the error function, written
in SQL the database computes. From it, N(x) = (1 + erf(x / sqrt 2)) / 2. The spike cherry-picked #107 onto the spike
branch under dunstanm's name.

### What it prices

On spike 3's calendars and curves (`opt_ref.py`, `data/opt_*`):

- **Five FX options,** EUR/USD calls and puts from a week to three years. They use Garman-Kohlhagen, the Black-Scholes
  formula for currencies:
  - the forward comes from the spot and the two currencies' discount factors to the expiry;
  - the price is discounted to the expiry.

  That is the textbook form QuantLib computes by default; the market's spot lag and premium date are a follow-up.

- **Four caps and floors on E3M,** two with Black volatility and two with Bachelier, 81 caplets in all. Each caplet:
  - is fixed two TARGET business days before its period;
  - has its forward on the index's own dates;
  - has volatility running to its fixing date;
  - is discounted from its payment date.
- **Five European swaptions on E3M swaps,** three Black and two Bachelier, from 3 months into 10 years to 5 years into
  5 years. The annuity comes from the fixed leg's own schedule, the forward swap rate from the floating leg's.

### The design that made it simple

Each product writes rows of (forward, strike, call or put, standard deviation, scale, model). One pricing step
prices every row:

- the product knows its dates and its forward;
- the model knows only the row.

So one formula step serves FX options, caplets and swaptions, under Black or Bachelier.

### What we tried, in order

1. **#107 brought over** under dunstanm's name, as they asked on #108.
2. **The reference script** needed one fix: QuantLib's Bachelier cap engine takes no day count.
3. **First form: `erf` of an expression, called three times.**
   - DuckDB: right at once.
     - Prices within 2.9e-9 on notionals up to 2e7 (4.1e-14 relative).
     - All 81 caplets' dates exact, and each swaption's annuity and forward exact.
     - 0.32 s and 48,375 characters of SQL.
   - Snowflake and Databricks refused it at planning: "erf() on a compound expression is not supported on this
     dialect without scalar binding". Lite had merged the `extend` computing `erf`'s argument into the call.
4. **`distinct()` before the calls made the argument a real column.**
   - 38,211 characters, 0.15 s on DuckDB, and it planned on both warehouses.
   - 100,002 options: DuckDB 1.0 s; Databricks 4.6 to 4.8 s; Snowflake 34 to 38 s, 27 to 31 s of it compiling
     ("mostly compiling erf").
   - A slip in the check, not the prices: the first scaled check said "relative 2.2e-2", because some options are
     worth almost nothing (2.35e-4). The check was changed to compare against the larger of 1 and the option's value.
5. **One call (`union`).** Each option row is stacked as one or two terms c x N(a) + z, so `erf` appears once:
   - 27,163 characters, 0.13 s on DuckDB;
   - at 100,002 options: DuckDB 0.85 s, Snowflake 8.5 to 13.5 s, Databricks 6.3 to 6.7 s (slower than `distinct`
     there).
6. **Deephaven's own Black-Scholes:** a comparison was planned but not run. Deephaven's server refuses that function
   by default ([the engines](#the-engines-side-by-side)).

### Results

| | 14 options, four curve set-ups | 100,002 options (7,143 copies of the 14) |
|---|---|---|
| Against QuantLib | within 2.9e-9 on notionals of 5e6 to 2e7 (4e-14 relative); every caplet's dates and forward exact; each swaption's annuity and forward to 2e-15 relative | 1,414 checked: within 4.8e-9 on every database |
| DuckDB, one, 4 threads | 0.13 s | 0.85 s (8.5 us an option) |
| Snowflake, Small | 7 to 19 s, nearly all compiling | 8.5 to 13.5 s: compiling 4 to 9 s, running 4.3 to 4.5 s |
| Databricks, 2X-Small | 5.5 to 6.1 s | 6.3 to 6.7 s |

### How `erf` is called mattered more than anything else

#107's `erf` is a long expression: it reads its argument 77 times. This leads to three problems:

1. **Snowflake and Databricks refuse `erf` of an expression.** Only DuckDB (which shares the repeated expression),
   SQLite and BigQuery (which bind it once) take one. So `erf`'s argument must be a column. That is not easy in lite:
   lite merges an `extend` into the step after it, so `extend(~u: ...)->extend(~n: erf($x.u))` still hands `erf` an
   expression. A step that makes the argument a real column is needed; #107's own test uses `distinct()`, and so did
   the spike.
2. **Each call costs about 5,500 characters of SQL.** Snowflake pays for that in compiling: three calls took 27 to 42
   s to compile against 1.5 to 6.6 s to run.
3. **Databricks computes a step read twice, twice.**

The spike tried three forms (`SPIKE_ERF_STEP`):

| `erf` in the query | DuckDB, 14 options | DuckDB, 100,002 | Snowflake, 100,002 | Databricks, 100,002 |
|---|---|---|---|---|
| three calls on an expression (`none`) | 0.32 s | not run | refused | refused |
| three calls on a column, with `distinct()` before them (`distinct`) | 0.14 to 0.16 s | 1.0 s | 33 to 38 s: compiling 27 to 31 s | 4.6 to 4.8 s |
| one call on a column: each option row stacked as one or two terms c x N(a) + z (`union`) | 0.13 s | 0.85 s | 8.5 to 13.5 s: compiling 4 to 9 s | 6.3 to 6.7 s |

One call was best on DuckDB and Snowflake. On Databricks it was slower: stacking the rows reads them twice, and
Databricks seems to compute them twice.

**What it showed:**

- **Options run in the database at QuantLib's precision.** One `erf` gives Black and Bachelier for every product.
- **`erf` needs "compute a value once per row"** to work on the warehouses without a workaround, and to keep its SQL
  small (`BUGS.md` 6 and 12).

## Spike 5: building the curves (bootstrapping)

Spikes 3 and 4 took the curves' knots as given. In practice nobody is given knots: the market quotes the rates of
standard instruments (overnight swaps, deposits, FRAs, term swaps), and the curve is built from them. **Bootstrapping**
finds each knot so that its instrument, priced on the curve, is worth exactly zero. It goes one knot at a time, from
the shortest to the longest, because each instrument depends only on knots up to its own maturity.

**Each knot is solved by Newton's method:**

1. guess the knot's zero rate;
2. price the instrument on the curve with that guess;
3. move the guess by the price divided by the price's slope;
4. repeat until the move is below 1e-10.

A few steps reach full precision. A *round* of the recursion is one such step; a *knot* is one point of the curve.

### What it builds

`scripts/curve_ref.py`, `data/curve_*`:

- **EUR_D,** the overnight curve, from 12 ESTR overnight swap quotes, 1 week to 20 years.
- **EUR_3M,** the 3-month EURIBOR curve, from a deposit, three FRAs and seven swaps (2 to 20 years). It is discounted
  on EUR_D, so it is built second and reads EUR_D's knots.
- **QuantLib's helpers and conventions:** TARGET calendar, spot two days ahead, modified following, overnight swaps
  ACT/360 annual, term swaps fixed annual 30/360 against quarterly E3M.
- **Linear zero rates or log-linear discount factors.**

### In lite

- **One recursion per curve. Each round is one Newton step for every quote set at once,** so 100,000 quote sets take
  no more rounds than one.
- **Every instrument's equation has one shape:** a constant, plus up to 20 terms of the form
  c x exp(-(a2 x z[k-2] + a x z[k-1] + b x z[k])). Here z[k] is the knot being solved and z[k-1], z[k-2] the two
  before it.
- **The coefficients are made from the schedules and the quotes before the recursion starts.** So the recursion's
  step has no aggregate and no window, which is what Snowflake's and Databricks's recursions allow.
- **EUR_3M's equations read EUR_D's knots** from the first recursion.
- **Exact quote deltas.** A trader hedges with the quoted instruments, so risk is wanted per quote, not per knot:
  1. each trade's exact knot deltas come from spike 3's chain rule;
  2. the curve's Jacobian is each instrument's exact delta to each knot;
  3. the quote deltas follow by solving with the Jacobian in SQL. It is triangular, because each instrument depends
     only on knots up to its own, so a short series inverts it exactly.

  QuantLib's reference bumps each quote 1 and 2 basis points each way, rebuilds both curves, and combines the central
  differences.

- **Many quote sets in one query:** a table of quote sets, each its own rows, up to 100,000 sets (2.3 million knots).
  This is the scenario run for curves.
- **The 30-round cap.** Lite's bootstrap allows a knot 30 rounds. A quote set that has not converged by then gets no
  next row, so its later knots are missing, with no error. In these runs every quote set converged; the harness counts
  the knots to be sure.

### What we tried, in order

1. **Choosing the shape.** A knot has no closed formula: its instrument's payment dates fall between knots, so its
   equation mixes the new knot with the ones before it through the interpolation, and must be solved step by step.
   Three shapes were considered and dropped:
   - *every knot at once, repeated until nothing moves:* it would need about 17 repeats;
   - *all of a knot's Newton steps in one round:* that needs an aggregate in the recursion's step;
   - *a running sum by windows instead of a recursion:* it works only if every coupon date is a knot.

   The chosen shape turns every number that depends on dates or quotes into a column before the recursion. The
   recursion's step is then only joins and arithmetic on its own row.

2. **Probing what each database's recursion allows,** in SQL written by hand:
   - **DuckDB** allowed windows and two references to the recursion. Two probes failed with "Casting value 27.00 to
     type DECIMAL(2,1)": the starting row's `1.0` had made the column a one-decimal number. DuckDB raised an error
     here; Snowflake would later do the same rounding in silence.
   - **Snowflake** refused aggregates, windows, two references and DISTINCT in the step, and a correlated subquery
     gave an internal error. Joins to other tables, 150 rounds and 1.2 million rows were fine.
   - **Databricks** refused aggregates, and stopped at 100 rounds and at a million rows until `MAX RECURSION LEVEL`
     and `LIMIT ALL` lifted those limits. Each round cost about 150 to 230 ms.
   - **Only one shape ran on all three:** joins and row arithmetic in the step, the one chosen.
3. **A Python prototype** of the method matched QuantLib to 5e-15, before any Pure was written.
4. **The reference script** (`curve_ref.py`) needed care:
   - QuantLib's Python lacks the function giving an indexed coupon's dates, so they came from the index directly;
   - an indexed coupon's forward runs 1 to 4 days past its own period, so lite's terms use the index's dates too;
   - the overnight legs had been written for SOFR only, so an ESTR index was added.
5. **Lite: refused at first.** "Column 'd1' Date cannot unite with 'd1' StrictDate": a date made by `adjust` is a
   `Date`, a table's is a `StrictDate`. Fixed in the Pure: a `rowNumber` window picks the latest date instead of
   `max` (`BUGS.md` 15), and the dates were written so both sides have one type.
6. **First run: right, but EUR_3M's recursion ran twice.** A let over both recursions, read twice, was written out
   at each read (`BUGS.md` 11). Reading each recursion by name cut the SQL from 67,053 to 58,522 characters.
7. **The base case: right** (results below).
8. **Many quote sets:** 1,000, 10,000 and 100,000 in 0.53, 2.0 and 12.5 s, every knot there.
9. **Profiling the 12-second run.**
   - It did 34 s of work on 4 threads, passed 727 million rows between steps, and used 5 GB of memory; 57% of the
     time was in hash joins.
   - 53% was one let, EUR_3M's coefficients. Two of its joins, on the quote set alone, made 184 million rows each.
   - With join reordering off, it took 7.2 s. With each let stored first, 6.5 s, or 6.0 s through lite's harness.
10. **Snowflake, as lite writes it: refused,** "'__WALK0' is an invalid Recursive CTE" (`BUGS.md` 3).
    - Lite writes a filter on the recursion's rows, the 30-round cap, as a derived table. The cap moved into the
      join's condition.
    - Then Snowflake compiled for 735 s and was cancelled.
11. **Databricks, as lite writes it,** with the spike's patch for its recursion limits: 11.5 minutes compiling
    against 32 s of work, then cancelled.
12. **Snowflake, each let stored first: wrong, with no error.**
    - The knots were 2.8e-2 off, the book's prices 1.2e7 off, and a quote delta 34% off.
    - The starting row's `0.0` was written as `CAST(0.0 AS NUMBER(1,1))`. Snowflake took the recursion's column
      type from it, so every round was rounded to one decimal place (`BUGS.md` 1).
    - Measured alone: 0, 0, 0, 0, against 0, 0.0277, 0.0554, 0.0831 from a DOUBLE.
    - The spike's fix: compute the starting values from a Float column (`$x.g - $x.g`).
13. **Snowflake, rerun: right** (on the warehouses below). Then the user paused the warehouses to focus on DuckDB, so
    10,000 log-linear quote sets on Snowflake and the stored run on Databricks were not done.
14. **ClickHouse:**
    - correct dates were refused (`BUGS.md` 2), found by running each statement alone, then narrowing it down in
      `clickhouse local`;
    - a first patch, guarding every raise, overflowed the stack while planning. A second made the date check read
      its own range test;
    - temporary tables needed one HTTP session;
    - `sum` refused a column mixing Decimal and Float (`BUGS.md` 1). Constants computed from the row fixed it;
    - the answers were then right but took 42 to 50 s. The patch had grown the statement that builds the coupons'
      dates from 48 KB to 232 KB (397 CASE expressions), which took 23.5 s to plan;
    - with no date check at all: the base in 3.4 s, 100,000 quote sets in 18 s.
15. **Deephaven:** planned only, and refused.
16. **Shards:** the table below.

### Results (DuckDB 2.0.1, 4 threads)

| | Linear zero rates | Log-linear discount factors |
|---|---|---|
| Both curves' 23 knots against QuantLib | within 3.8e-15; every label and date exact; 0.27 to 0.33 s | within 6.8e-15 |
| The linear-rates book on lite's curves, against QuantLib on its own | within 1.3e-7 on notionals of 1e6 to 2e7 | within 1.5e-8 |
| The 23 curve instruments repriced | \|price\| at most 5.2e-9 on 1e6 | at most 8.2e-10 |
| 736 quote deltas against QuantLib's bump and rebuild | within 8.6e-12 of each trade's largest delta; 0.34 to 0.55 s | within 1.6e-11 |
| 1,000, 10,000 and 100,000 quote sets in one query | 0.53, 2.0 and 12.5 s | 0.53, 1.8 and 12.0 s |
| 100,000 quote sets, each let stored first | 6.0 s | 5.8 s |

At 100,000 quote sets every one of the 2.3 million knots is there, and the sampled ones are within 1.2e-14 of
QuantLib. A curve instrument's delta to the other quotes is exactly 0 in lite; QuantLib's bumps show about 1.5e-6, its
own noise.

**Against QuantLib's speed,** one quote set being one rebuild of both curves:

| | One curve pair, one thread | 100,000 quote sets |
|---|---|---|
| QuantLib, both curves built afresh (from Python) | 4.3 to 5.0 ms | about 110 to 125 s on 4 cores |
| QuantLib, the quotes moved in place | 0.8 ms (linear zero), 1.6 ms (log-linear) | about 20 and 40 s on 4 cores |
| lite on one DuckDB, one query | | 11.3 to 12.5 s, 4 threads |
| lite on one DuckDB, each let stored first | | 5.8 to 6.0 s, 4 threads |
| lite on 4 DuckDBs at once, 25,000 quote sets each, lets stored | about 0.15 ms | 4.0 s on 4 cores |
| numpy, the same method in arrays | 10.5 to 11.1 us | 1.05 to 1.11 s on one core |

QuantLib is the accuracy reference, not the speed one. It builds one curve at a time, and its fastest use is 5 to 10
times slower than lite per core. Bare arithmetic in numpy is the floor, about 14 times faster than lite per core. The
next section is the work to close that gap.

**Where lite's time went,** by DuckDB's own profile of the 100,000 run:

- **53%: building EUR_3M's equations.** Most of it was two joins in the wrong order: DuckDB joined 8 million discount
  factors to 2.3 million quotes on the quote set's number alone (184 million rows, twice), because it cannot estimate
  a common table expression's size. Storing each let first fixed it.
- **39%: the two recursions.** This splits into the Newton arithmetic, joining each round to its coefficients, and
  keeping every round's rows (9.6 million rounds for 2.3 million knots).
- **8%: the rest.**

**Sharded DuckDBs.** The same SQL, 100,000 quote sets split by quote set, each shard its own DuckDB process. The
shards' knots add up to the single run's to 1e-12.

| On this 4-core machine | One query | Each let stored first |
|---|---|---|
| One DuckDB, 4 threads | 11.3 s | 5.9 s |
| Two DuckDBs, 2 threads each | | 5.3 s |
| Four DuckDBs, 1 thread each | 6.3 s | 4.0 s |

One DuckDB does not keep four threads busy here, because the recursion's rounds are short. So four single-threaded
shards beat it by half again.

**On the warehouses, ClickHouse and Deephaven:** see [the engines side by side](#the-engines-side-by-side).

## How fast DuckDB can go

**The question** (the user, 2026-12-21): how close can DuckDB get to numpy? "Sometimes when we want speed we try a few
versions of the sql handwritten to see what the best we can do is and then try to get lite to write the same or
similar." Then: "Keep going on the performance get it down to the best possible that makes sense. Then we can fix
lite to actually do it", and "try full blown best version you can try with lists and any other sane tricks that are
not crazy or bad tricks/hacks".

**The test case** was spike 5's bootstrap at 100,000 quote sets, the slowest thing the spikes ran. Lite's SQL took 16
to 20 s on one thread of this machine, and 7.7 s on four, with each let stored as a table. numpy, running the same
method on arrays, took 1.25 s on one core. The bootstrap was rewritten by hand, one change at a time. Each version was
timed and its 2.3 million knots checked against lite's: every version matched to 1.3e-15. The code is in
`scripts/curve_speed/`: `variants.py` holds the versions and `bench.py` runs one.

**How it was measured.** DuckDB 2.0.1's Python package, set up as lite's sessions are (`projection_pullup` off), with
each statement stored as a table, best of two or three runs. The container moved to another machine halfway through
the day; the new one is about 20% slower, so the whole table was timed again in one sitting on it. Times move by 10
to 30% from run to run.

### The ladder: each version keeps the changes before it

| Version | What changed, in plain words | 1 thread | 4 threads |
|---|---|---|---|
| `lite` | lite's SQL as it is (`data/curve_boot_duckdb.sql`) | 16.1 to 19.9 s | 7.7 s |
| `fat3s` | three Newton steps per round instead of one; each step computes its exponentials once and uses them in both the function and its slope; empty term slots skipped | 9.4 s | 3.7 s |
| `lean1` | EUR_3M's equations made directly, one wide row per quote set and knot; EUR_D's knots read from one list per quote set, at a computed place, instead of a join per term | 8.9 s | 2.9 s |
| `lean3` | both curves' equations made inside each round from the quotes and one small table per knot, so no big table of equations is ever stored | 4.9 s | 2.5 s |
| `lean4` | EUR_3M's small tables joined into one, once, outside the recursion | 5.0 s | 2.3 s |
| `lean5` | the previous knot's quote carried along in the recursion's row (no window pass to fetch it); EUR_D given its own 7 term slots instead of 20 | 3.0 s | 1.6 s |
| `lean6n` | "lockstep": every quote set on the same knot in each round, so the knot's row is joined as one row (below) | 2.3 to 2.6 s | 1.7 s |
| numpy | the same method on arrays (`scripts/curve_np_floor.py`) | 1.24 to 1.26 s | |

So the hand-written SQL is 7 to 8 times faster than lite's on one thread, 4.6 times on four, and about twice numpy's
time on one thread. On four threads one DuckDB gains little, because 100,000 quote sets make rounds too small to share
out across threads.

**Where the time went** (one thread; lite 16.1 s, `lean6n` 2.5 s in all):

| Part | lite | `lean6n` |
|---|---|---|
| EUR_D's equations | 1.4 s | made inside the rounds |
| EUR_D's recursion | 5.7 s | 0.61 s |
| EUR_3M's equations | 3.8 s | made inside the rounds |
| EUR_3M's recursion | 4.1 s | 1.35 s |
| the quotes, the knots' lists and the answer | 1.1 s | 0.5 s |

**Everything after the first row rests on one thing lite cannot do yet:** compute a value once per row. Newton's
method needs the equation's value and its slope, and both are sums over the same exponentials. Lite writes an
expression out again at every place it is read, so its SQL computes each exponential twice per step. This is the lite
bug "a row-level let is written out at every read" (`BUGS.md` 12).

### Lockstep

In lite's recursion each quote set moves to its next knot once its Newton steps have converged. So in one round,
quote sets could be on different knots, and each row joins its own knot's row: a join of 100,000 rows to the knots
table, every round. In this data every quote set takes the same number of steps at every knot, so in fact they are
always on the same knot.

- **Written that way** (`lean5b`, `lean5c`), each round reads the knot's row once, `(SELECT max(k) FROM` the
  recursion`)`, and joins it as a single row. DuckDB then keeps that row's 246 values as constants instead of copying
  them into every row: 0.06 s against 0.13 s for 1.1 million rows x 200 columns (`micro_bcast2.py`).
- **That is only right while the quote sets stay in step,** so `lean6` makes it a rule:
  - each knot takes a fixed number of Newton steps: 4 for EUR_D and 3 for EUR_3M, the most this data needs;
  - a quote set that has converged keeps its value;
  - one that has not converged after those steps raises an error.
- **Result:** 15 to 20% faster than `lean5` on one thread (2.3 to 2.6 s against 3.0 s). On four threads the
  difference is within the noise.
- **This changes what lite does,** so it is the user's call. Today lite allows 30 rounds, then drops a quote set's knot
  without an error. An error is better than a missing quote set, and the number of steps belongs in the curve's
  definition. With margin (6 and 5 steps, `lean6m`): 3.0 to 3.5 s on one thread, 25 to 35% more; on four threads,
  1.67 s, the same.
- Skipping a converged quote set's work made no measurable difference (`lean6`, `lean6c` and `lean6n` differ only in
  that).

### Four cores used fairly: four processes

One DuckDB on four threads uses them poorly here, so the fair comparison with numpy, which uses one core, is four
separate processes on one thread each (`par4.sh`):

| Four processes at once | 25,000 quote sets each | 100,000 each |
|---|---|---|
| numpy | 0.23 to 0.28 s | 1.20 to 1.49 s |
| DuckDB, `lean6n` | 0.74 to 0.79 s | 2.41 to 2.92 s |

At 100,000 quote sets each, numpy is about twice as fast; at 25,000 each, three times. DuckDB pays a fixed cost per
statement and per round, which shows at small sizes: alone at 25,000, 0.88 s for `lean6n` against 0.26 s for numpy.
The four processes barely slow each other.

### Without a recursion: the bootstrap unrolled

When the number of knots is known, each knot of both curves can be written out as nested projections over one row
per quote set, with no recursion at all (`unrolled.py`).

- **With each knot's fixed values (its instruments' dates and year fractions) written into the SQL as literals:**
  - 1.70 s on one thread at 100,000 quote sets, against 2.3 to 2.6 s for `lean6n`;
  - level with numpy at 400,000 on one thread: 6.66 s against 6.92 s (`lean6n`: 10.1 s);
  - 2.24 s at 400,000 on four threads (`lean6n`: 3.84 s).
- **Lite cannot write this one.** The literals are values computed from the program's data. Writing them into the
  SQL would be Java computing values at planning time, which the execution tenet forbids.
- **With those values read from the database instead** (`unrolled_g.py`, which lite could write if the program fixed
  the number of knots), there is no gain: 3.55 s. The statement is 631 KB and takes about 1.5 s to plan.

### Lists: the whole bootstrap folded inside each row

The user asked whether lists would help. `fold.py` and `fold2.py` build both curves with no recursion: one row per
quote set, and each curve is one `list_reduce` (a fold) over its knots. The state is a struct holding the knots made
so far as a list, and each knot's Newton steps are a fold inside the fold. A value read twice is bound once with a
one-element `list_transform`. Every knot matched lite's within 1.3e-15.

| Version | What it is | 1 thread | 4 threads |
|---|---|---|---|
| `fold1` | the knots' rows as the recursion reads them (246 values each for EUR_3M) | 26.4 s | 28.2 s |
| `fold2` | each knot's terms as lists, only its own terms | 7.5 to 8.2 s | 7.1 to 7.2 s |
| `lean6n` | the lockstep recursion, above | 2.3 to 2.6 s | 1.7 s |

**The fold is about 3 times slower, for reasons inside DuckDB,** each measured alone (`micro_fold.py`,
`micro_fold2.py`, `fold_parts.py`):

- **Every lambda inside a fold copies everything it can see,** whether it reads it or not. A fold over 11 rows of 246
  values, with one inner lambda reading only its own value, took 0.19 s; with 3 values, 0.03 s. The same 240 values
  held as 12 lists took 0.05 s.
- **Each knot costs more than the recursion's whole round.** EUR_D's fold with no Newton step at all takes 1.27 s,
  for its lets and lists alone; the lockstep recursion does all of EUR_D in 0.61 s. Each Newton step adds 0.2 to
  0.3 s.
- **A term computed by a lambda over a list costs about 17 ns,** several times an expression over columns.
- **Growing the list of knots** (`list_append`) costs 0.19 s of EUR_D's fold.
- **Four threads do not help:** the whole fold is one projection over 100,000 rows, which DuckDB treats as one
  group of rows, so one thread does it.

A fold does beat nested projections when its state is small: 100,000 rows x 69 steps x 7 exponentials took 0.54 s
against 0.77 to 0.90 s (`micro_reduce.py`). A curve's knot carries too much. Lite already writes Pure's `fold` as
DuckDB's `list_reduce` with a struct state; for curves on DuckDB 2.0.1 it is the wrong road.

**The list that did help is the simplest one:** EUR_D's knots as one list per quote set, read at a computed place
(`zs0[seg]`) by EUR_3M's equations, instead of a join per term. It is part of `lean1`'s gain, and `lean6n` keeps it.

### Other tricks tried

- **The quote sets split into four or eight recursions in one statement** (`lean6p`, `lean6p8`), hoping DuckDB would
  run them at once: 2.15 s and 3.39 s on four threads, against 1.66 s. DuckDB ran them one after another.
- **EUR_D's knot list carried in the recursion's row** instead of joined each round (`lean4c`): 5.95 s against
  5.00 s on one thread. A recursion costs more the wider its row: about 13 ns per stored value (`micro_rec2.py`).
- **Discount factors made by `list_transform`:** 0.41 s, against 0.13 s as rows with two joins (`micro_list.py`).
- **DuckDB's `USING KEY` recursion,** which keeps only each key's latest row: 2 to 5 times slower than `UNION ALL`
  keeping every round (`micro_rec.py`, `micro_rec2.py`).

### What lite needs to write the fast version

None of this is done yet.

1. **Compute a value once per row** (`BUGS.md` 12). Everything else builds on it.
2. **Changes to the program, not to lite.** These are the spike's Pure written differently:
   - make each round's equation from the quotes and one small table per knot;
   - carry the previous knot's quote;
   - give each curve its own number of term slots;
   - take several Newton steps per round.
3. **A fixed number of Newton steps per knot, with an error if they are not enough,** instead of today's silent drop
   after 30 rounds. A change of behaviour: the user's call.
4. **The round's knot joined as one row:** a step that reads the recursion's own `max(k)` and joins on it. How lite
   writes that is a design.
5. **A list per quote set, read at a computed place.** Lite has `at` (DuckDB's `list_extract`); whether a column of
   lists works through lite's whole path was not checked.

## The engines side by side

**DuckDB 2.0.1** ran every spike and was the fastest engine throughout.

- **Sharding.** Splitting by trade or quote set, with one DuckDB process per shard, scales:
  - the swaps: four 1-thread shards took 1.37 s against 1.46 s for one 4-thread DuckDB;
  - the curves: 4.0 s against 5.9 s.
- **What it gets wrong when lite leaves it to guess sizes:**
  - it estimates `UNNEST(range(...))` at one row, which once filled 26 GB of temporary space (spike 3);
  - it cannot size a common table expression, which once made a 184-million-row join, twice (spike 5).
- **Storing shared results first** halved spike 5, but made the linear-rates book 4.5 times slower. So it cannot
  simply always be on.

**Snowflake** ran on its Small warehouse, shared with other jobs at the time.

- **Linear rates.** As lite writes it, the book did not finish: the optimizer chose a 28-billion-row join. Staged,
  with lite's flatten patched, it took 18 to 25 s.
- **Options.** 100,002 options took 8.5 to 13.5 s.
- **Curves.** As lite writes it, Snowflake compiled for 735 s and was cancelled. With each let stored first:
  - 50 to 55 s for the base curves;
  - 49.9 s for 10,000 quote sets.
- **Compiling is its fixed cost:** 4 to 31 s for these queries, against milliseconds on DuckDB.
- **Bugs met:**
  - the spikes' one silent wrong answer, a Float literal written as a DECIMAL (`BUGS.md` 1);
  - a filter on a recursion's own rows refused (3);
  - `erf` of a computed value refused (6);
  - a quadratic flatten (10).

**Databricks** ran on serverless 2X-Small.

- **Linear rates.** 58 to 70 s as lite writes it, nearly all of it compiling and scheduling. Staged, 10.2 to 10.6 s.
- **Options.** 6.3 to 6.7 s.
- **Curves.** As lite writes it, Databricks compiled for 11.5 minutes and was cancelled. Stored lets were not tried:
  the user paused the warehouses to focus on DuckDB.
- **A step read twice is computed twice,** consistent with Spark inlining a common table expression at each read.
- **Bugs met:**
  - its default recursion limits, 100 rounds or a million rows, refuse the curves' recursions (`BUGS.md` 4);
  - `erf` of a computed value refused (6).

**ClickHouse 26.3,** lite's embedded server, ran the curves. Lite already stores each shared let as a table on
ClickHouse.

- **Correct dates refused.** As lite writes the curves, ClickHouse refused correct dates as out of range (`BUGS.md`
  2), and a Float literal beside a Float column made a column `sum` refuses (1).
- **Patched, but slow.** With the date check patched, every answer was right, but it took 45 to 50 s: the patch made
  the statement that builds the coupons' dates 5 times bigger.
- **Without the date check**, it took 3 s for the base curves and 18 s for 100,000 quote sets. That is about 3 s of
  fixed cost, and slower than DuckDB at every size on this machine.
- **Planning.** Lite plans all five spikes for ClickHouse.

**Deephaven 43.1** was planned only.

- **Lite refuses all five spikes** before running anything, on shapes it has not written yet for Deephaven:
  - a recursion;
  - an unnest;
  - a join with no equality;
  - the tree's column name `k`, which Deephaven's formulas reserve.
- **Built in:**
  - a generalized Black-Scholes;
  - interpolation of arrays;
  - rolling and exponential windows;
  - business calendars.
- **Not built in:** curves, swaps, day counts, Monte Carlo or trees.
- **No loops at all:** no table can depend on itself.
- **Formulas are allow-listed over gRPC**, the road lite takes. Its Black-Scholes and its `erf` are refused unless
  the server's operator allows them.

**Postgres, SQLite and H2** were tried on the first spikes only. The user then said "Not that interested in SQLite
or h2", and the later spikes ran on DuckDB, the warehouses and ClickHouse.

- **Postgres** priced the American tree right, 12 times slower than DuckDB (54 s).
  - It refused the Hull-White tree: lite writes no cast to make a recursion's column types agree (`BUGS.md` 8).
  - Postgres also forbids the fit's GROUP BY in a recursive step.
- **SQLite** priced Monte Carlo right to the last digit, but slowly (25 s and 280 s at 10,000 paths), because its
  ranges are made through JSON lists.
  - It ran the first, wrong form of the American tree.
  - It refused the corrected form: lite writes a filter on a window as a subquery over the recursion's rows, which
    SQLite does not allow in a recursive step.
  - It had not answered the linear-rates book when it was stopped.
- **H2** refused the trees and Monte Carlo: lite's dialect writes no unnest for H2, and no column list on a recursion,
  though H2 has both (`BUGS.md` 7).

## What lite needs

The full list, each item with what happens, why, where in lite, the fix and the evidence, is
[`BUGS.md`](BUGS.md). In short:

**One wrong answer (the most serious finding).** Lite writes a Float literal as the DECIMAL of its digits on
Snowflake, ClickHouse and BigQuery. Snowflake types a recursion's columns from its first row, so a starting value of
`0.0` became a number with one decimal place, and every round was rounded to it. The curve's knots came out 2.8e-2
off, with no error (`BUGS.md` 1).

**Correct programs refused (8):**

- ClickHouse's date check under an unnest (2);
- Snowflake's filter on a recursion's rows (3);
- Databricks's recursion limits (4);
- DuckDB's HUGEINT window sum handed to `range` (5);
- `erf` of a computed value on six databases (6);
- the H2, Postgres and Deephaven gaps (7 to 9).

**Slow (5):**

- Snowflake's quadratic flatten (10);
- a let over a recursion run twice (11);
- an expression written out at every read (12);
- a let inside a recursive step recomputed every round (13);
- sizes DuckDB has to guess (14).

**To check (1):** the latest of a StrictDate column came back as a Date (15).

**Four designs:**

1. **Compute a value once per row.** This covers `erf`'s argument, ClickHouse's date check, an inverse normal written
   as a function, and each Newton step's exponentials. It is the first thing the fast curve SQL needs. It would fix
   bugs 6 and 12, and it is the right fix for 2. Its design is draft PR #423, which the user signed off on
   2026-12-22.
2. **Stored lets:** whether lite stores a shared intermediate result as a table, and when, per engine. The warehouses
   cannot compile the curves without it, DuckDB halves the curves with it, and the linear-rates book is 4.5 times
   slower with it.
3. **The round's knot joined as one row** (lockstep), with a fixed number of Newton steps per knot.
4. **Exact deltas derived by lite.** The spikes wrote the chain rule by hand for every product; lite could derive it
   from the typed program (automatic differentiation).

## Decisions open for the user

1. **A fixed number of Newton steps per knot, with an error when they are not enough,** instead of today's silent
   drop after 30 rounds. The recommendation is yes: a missing knot without an error is worse than an error, and the
   number of steps belongs in the curve's definition.
2. **Float literals written as DOUBLE** on Snowflake, ClickHouse and BigQuery (register S20). This fixes the one
   silent wrong answer. It may change some tests' printed answers, which come to the user before landing.
3. **Which recursion limit lite writes on Databricks.** Pure has none. The recommendation is one no recursion reaches.
4. **Bigger runs that cost money:** a bigger book or bigger warehouses. Two runs were left undone when the warehouses
   were paused: spike 5 with stored lets on Databricks, and 10,000 log-linear quote sets on Snowflake.

## Where everything is

All under `docs/records/pricing-2026-12-20/`:

| File | What it holds |
|---|---|
| `spikes/WRITEUP.md` | this page |
| `spikes/README.md` | the record the spikes kept as they ran, and how to run each one |
| `spikes/BUGS.md` | the lite bugs and gaps found, with evidence and fixes |
| `spikes/scripts/PricingSpikeTreeTest.java` | spike 1A, the American put tree |
| `spikes/scripts/PricingSpikeHwTest.java` | spike 1B, the Hull-White tree |
| `spikes/scripts/PricingSpikeMcTest.java` | spike 2, Monte Carlo |
| `spikes/scripts/PricingSpikeLrTest.java` | spike 3: linear rates, scale-out and risk |
| `spikes/scripts/PricingSpikeOptTest.java` | spike 4, options |
| `spikes/scripts/PricingSpikeCurveTest.java` | spike 5, curves and quote deltas |
| `spikes/scripts/PricingSpikeTargetsTest.java` | planning every spike for Deephaven and ClickHouse |
| `spikes/scripts/*_ref.py` | the QuantLib and numpy references, each with its usage line |
| `spikes/scripts/curve_speed/` | the hand-written DuckDB versions of spike 5 and the measurements of single features |
| `spikes/scripts/*.diff` | the spike-only patches to lite (Snowflake's flatten, ClickHouse's date check, Databricks's recursion limits) |
| `spikes/data/` | the reference answers and the input data |
| branch `claude/pricing-spikes` | the spikes wired into lite and ready to run, and every run's logs and SQL (`spikes/runs/` there); a backup, never for `main` |
| `README.md` | the clean-sheet view of pricing in lite, written before the spikes |
| `docs/designs/2026-12-20-pricing-v1-linear-rates.md` | the version 1 design (linear rates) |
| `docs/designs/2026-12-21-pricing-and-risk-architecture.md` | the architecture for every product, in phases |
