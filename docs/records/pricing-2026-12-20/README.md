# Pricing and risk in lite: the clean-sheet view and its measurements (2026-12-20)

The brief (the user, 2026-12-20): look at dunstanm's open pricing and risk PRs (#96, #107, #108; #109 is closed) and
"think through how you would implement these clean sheet without any constraints or baggage", using what the #TS and
Deephaven work learned about SQL that is fast and exact. dunstanm cares more about bringing the functionality than about
the PRs' implementation. This record holds that view, its measurements and the scripts that took them. It is the
public copy of a page first written for the user. The design for version 1 that follows from it is
`docs/designs/2026-12-20-pricing-v1-linear-rates.md` (signed off 2026-12-21).

## The answer

- **Pricing and risk fit lite as a Pure library** (`projects/pricing`), with QuantLib outside it as the pinned oracle.
  They need no interpreter inside SQL, no second evaluator and no differentiation in the compiler.
- **Four SQL shapes carry the whole library** (below). Lite already plans all four.
- **Prototyped by hand on DuckDB**, every price matched QuantLib to 1e-13 relative, and every delta matched
  bump-and-reprice to within the bump's own error.
- **Written in Pure**, the swap book's PV, its curve risk, the curve bootstrap and schedules built from trade terms all
  planned through lite with no compiler change. The first three ran within 13% of the hand-written SQL's time; the
  schedules ran faster than it.
- **Version 1 is linear rates**, and the core adds nothing for it. `erf` (#107) is for options, later.
- **DuckDB 2 is its own change.** Pricing does not wait for it.

## Four SQL shapes carry the library

| Shape | What it computes | In lite |
|---|---|---|
| Join and group | Cashflows are joined to discount factors and summed per trade. This gives the PV of every linear product, under every scenario. | `join`, `groupBy`, `asOfJoin` |
| A chain of sparse matrices | Sensitivities, then interpolation weights, then the calibration Jacobian. This gives every first-order Greek, per book or per trade. | `join` and `groupBy` |
| Shallow, wide recursion | 15 to 30 pillars deep, with every curve solved in each round. This calibrates curves. Where the recurrence is linear, it becomes a scan of window sums. | `recurse`, or window sums as in `ewmaClosed` |
| Deep, wide recursion | Hundreds of time steps deep, with every trade in each step. This builds trees for Bermudan and American exercise. | `recurse`, with a window function in its step |

## Keep the PRs' functionality; replace their mechanism

Keep:
- #107's `erf` as ruled (S308), with Φ written in Pure.
- #108's data model:
  - scenario rows carry the valuation date and the market;
  - curve choice, discount bindings (by CSA) and index bindings are data;
  - bad input is refused by name.
- Trades as rows, so one statement prices a whole book.
- Analytic risk summed in adjoint order, checked against bumps.
- The split between cold and warm work, and #96's idea of pricing each distinct date once (its basis).
- All three PRs' products and conventions as QuantLib-checked cases: swaps, FRAs on IMM dates, cross-currency swaps,
  and swaptions under Black, Bachelier and SABR.

Replace:

| In the PRs | Clean sheet |
|---|---|
| #96's op-code tables: an expression interpreter running inside SQL | Pure functions, planned to plain SQL by lite's own planner |
| A second evaluator in Python, with Python engines for schedules, calibration and risk. #108's appendix plans about 10,400 lines of library and 4,700 of tests. | Pure throughout, with QuantLib only outside, as the pinned oracle |
| Symbolic differentiation on an expression tree, silently promoting to Float | Closed-form sensitivities per cashflow kind, chained by joins |
| A fixed number of solver iterations | Newton to a relative tolerance; the query raises if any pillar is unsolved |
| A finiteness check and a `fail()` carried inside computed values (#108's `discountFactorFacts` and `cashflowPvs`) | One check of the inputs, in one place |

## Compute what depends on dates once; only rates change

The schedule, each date's segment of the curve and its interpolation weight depend only on dates. Built once, they are
read by every market and every scenario through equality joins.

For a book or a portfolio, first sum the coefficients for each date tuple, then price the tuples rather than the
cashflows. Full revaluation for stress, VaR and gamma ladders then costs about what the adjoint does.

Deephaven's phase 5 (`docs/designs/2026-12-18-deephaven-landing-phase-5.md`) makes a query's relation `let` a table on
the server, made once and read by every query over it. The static half can be such a table; a market tick then re-runs
the warm half alone.

| Measured | Before | After |
|---|---|---|
| 61 bumped scenarios of 1,000 swaps. Before, each scenario searched its own segments with a range join; after, the search ran once, as the static half. | 190 s | 117 ms |
| The cashflows of 100,000 swaps (before), and their distinct (leg, start, end) date tuples over 8,400 payment dates (after) | 6.5 million | 10,500 |
| 61 full revaluations of that book on DuckDB 2.0.1, cashflow by cashflow (before) and tuple by tuple (after). The two agree to 3e-9 of the largest delta. | 4.4 s | 168 ms |

## Cashflows come from trade terms, relationally

- **Periods:** a range over each leg's periods, flattened. Stubs and end-of-month rolls are arithmetic on it.
- **Business days:** an equality join to a static calendar table, built once from the holidays. It maps each date to its
  adjusted date under each convention.
- **Day counts:** date arithmetic for each convention.
- **Overnight compounding:**
  - A future period's coupon telescopes to P(s)/P(e) − 1.
  - A period already under way multiplies its past fixings as exp(Σ ln(1 + r·δ)), a group-by over a fixings table.
- **Curve lookup:** each date's segment by an as-of join, in the static half.

The schedule probe below wrote the periods, the adjustment and two day counts in Pure. Lite planned it with no
compiler change.

## Risk is three sparse matrices joined in adjoint order

∂PV/∂q = ∂PV/∂P · ∂P/∂y · ∂y/∂q

- **∂PV/∂P:** each cashflow's closed-form sensitivity to each discount factor it reads. That is one for a fixed coupon,
  and three for a floating one: the discount factor at payment, and the projection curve's at the start and the end.
  It is written in Pure beside the cashflow's price.
- **∂P/∂y:** each date's weights on the curve's knots. Log-linear discount factors give two nonzeros; local schemes such
  as monotone convex give at most four. These are static.
- **∂y/∂q:** the calibration Jacobian, which is lower triangular for a bootstrap.

Sum ∂PV/∂P over the book by (curve, date) first, then join the weights once:

- Per-trade deltas for 100,000 swaps (2.1 million rows) took 1.6 s on DuckDB 2.0.1.
- They sum to the book's to about 2e-14.
- Every delta matched a central bump to about 8e-10 of the largest delta, which is the bump's own error.

Par-rate risk needs no matrix inverse. The curve's own instruments are swaps, so ∂R/∂y comes from the same chain. One
back-substitution over the pillars then turns knot deltas into quote deltas: a 15-step recursion, run once per book.
Swaption vega follows the same pattern, with bilinear weights on the volatility surface's (expiry, tenor) nodes. Both
are designed, not yet measured.

The book's curve deltas, as run on DuckDB (`scripts/linear.py`):

```sql
-- priced: each cashflow with the discount factors it reads
-- pd = P_ois(pay), ps = P_term(start), pe = P_term(end)
-- dfx: each date's discount factor p, its segment k and weight w
WITH dsens AS (  -- dPV/dP, closed form per cashflow kind
  SELECT trade_id, 'OIS' AS curve, e AS d,
         CASE WHEN kind = 'FIX' THEN coef * alpha
              ELSE coef * (ps / pe - 1) END AS g
  FROM priced
  UNION ALL SELECT trade_id, 'TERM', s, coef * pd / pe
  FROM priced WHERE kind = 'FLT'
  UNION ALL SELECT trade_id, 'TERM', e, -coef * pd * ps / (pe * pe)
  FROM priced WHERE kind = 'FLT'
), wts AS (  -- dP/dy: two knots a date, log-linear
  SELECT curve, d, k AS knot, -p * w AS dp FROM dfx
  UNION ALL
  SELECT curve, d, k - 1, -p * (1 - w) FROM dfx WHERE k > 1
), book AS (  -- adjoint order: the book first
  SELECT curve, d, sum(g) AS g FROM dsens GROUP BY curve, d
)
SELECT b.curve, w.knot, sum(b.g * w.dp) AS delta
FROM book b JOIN wts w ON w.curve = b.curve AND w.d = b.d
GROUP BY b.curve, w.knot
```

## Curves calibrate in the database, by a recursion over pillars or a scan

**The recursion.** Each round solves one pillar for every curve at once, by Newton's method on the ratio of consecutive
discount factors. Coupons between pillars interpolate, so the step is nonlinear. Three Newton steps at most reached
machine precision on all 15 pillars, checked against QuantLib's `PiecewiseLogLinearDiscount` bootstrapped to 1e-15.

**The stopping rule is the trap.**
- A tolerance of 4e-16 relative sat below rounding noise at the long pillars, and some curves silently stopped at the
  iteration cap.
- A relative tolerance of 1e-13 still lands on machine precision, because Newton converges quadratically.
- The query now checks that every pillar of every curve is solved and that none hit the cap.
- A fixed iteration count fails the same way as the tight tolerance, without saying so.

**The scan.** When every coupon date is a pillar (annual par swaps), the bootstrap is linear:

A<sub>n</sub> = (A<sub>n−1</sub> + α<sub>n</sub>) / (1 + S<sub>n</sub>α<sub>n</sub>), and
P<sub>n</sub> = 1 − S<sub>n</sub>A<sub>n</sub>.

It then runs as window sums with no recursion, as `ewmaClosed` does, and matched the recursion to 2e-16. That is the
form for a database whose recursion is slow or refused.

**Several curves** bootstrap in dependency order (overnight, then projection, then cross-currency), and each one is
triangular. A global fit, such as #109's Gauss–Newton, is needed only for non-local curve shapes, and is not in
version 1.

## Options need `erf`; trees need a recursion with a window in its step

Black-76 and Bachelier swaptions are closed forms over the annuity and the forward swap rate, with Φ a Pure function
over `erf`. SABR is Hagan's closed form for a Black volatility. Their sensitivities join the same chain as the swaps'.

Bermudan and American exercise is backward induction. The recursion steps back through time with every trade's layer at
once. Each node takes the discounted expectation of its two children (a lead over the layer), or exercise if that is
worth more. On DuckDB, both a window function in the recursive step and `USING KEY` work on 1.5.5 and 2.0.1. This is the
shape DuckDB 2 helps most, because its cost is per step.

Monte Carlo is not in this plan. It needs a deterministic, counter-based random generator, which is a design of its own.

## Write it lean from the first commit

The #TS lessons apply as they stand:
- Check inputs once, in one place.
- Add no NULL guard where SQL already gives NULL.
- Make intermediates, such as d₁, the annuity and each discount factor, named columns, so the fold budget bounds the
  text.
- Pin SQL size, and let the pins only go down.

On Snowflake the text's size is compile time: #TS's macd went from 501 s to 1.3 s. #108's SQL is pinned at 27.5 KB on
DuckDB, with its checks inside the values it computes.

## Lite already plans the swap book, its risk, the bootstrap and the schedules

The probe wrote four of the prototypes' queries in Pure, and a fifth that builds schedules from trade terms. Lite
planned them on `main` of 20 December, with no change to the compiler. They ran beside the hand-written SQL on the same
DuckDB 1.5.6 tables. Every answer matched the hand-written one to rounding. The last digits of the sums move between
runs even for the same SQL, because DuckDB adds in parallel.

| Query | Characters, lite / hand-written | Milliseconds, lite / hand-written | Largest difference |
|---|---|---|---|
| PV of 10,000 swaps (652,455 cashflows), weights read from their table | 1,284 / 736 | 24.6 / 22.3 | 1.5e-8 on values up to 1.7e7 |
| The same, with the weights computed from dates inside the query | 2,281 / 736, plus the static step | 37.3 / 22.3, weights read | 6.1e-8 |
| Adjoint curve risk of that book, 30 knots | 2,445 / 1,329 | 41.9 / 39.3 | 2.7e-5 on values up to 2.4e10 |
| Bootstrap of 1,000 curves of 15 pillars, Newton inside `recurse` | 3,775 / 2,065 | 123.6 / 109.3 | 3.3e-16 |
| Schedules of 10,000 legs (619,600 periods) from their terms: modified following on a calendar table, ACT/360 and 30/360 | 1,007 / 617 | 67.0 / 95.8 | 2.5e-14 |

Times are the best of 5 through the same reader, in process, on 4 cores. Each computed relation read more than once
became one CTE, as in the hand-written SQL. Lite's SQL took 1.07 to 1.13 times as long to run for the PV, the risk and
the bootstrap, and 0.7 times for the schedules. As text it is 1.6 to 1.8 times as long.

The extra text has four sources:
- **A column read by a later column of the same step is pasted into it.** The bootstrap writes Newton's step, a guarded
  division, three times; the PV's pivot writes the discount factor twice. This is the shared row-level lets item below.
- **An equality join on columns that may be empty is written `IS NOT DISTINCT FROM`**, which is Pure's meaning of `==`
  on optional values. DuckDB hashes it, but on Postgres it rules out a hash join (known, not measured here).
  - A key declared `NOT NULL` or `PRIMARY KEY` is `[1]`, and so is a key read with `->toOne()`; either writes a plain
    `=`.
  - Measured on DuckDB, best of 7 in two rounds, against the hand-written SQL's 19.6 and 21.8 ms (PV) and 32.0 and
    34.0 ms (risk):

    | Query | As planned | Keys read with `->toOne()` | Also without the casts |
    |---|---|---|---|
    | PV | 23.7 and 23.6 ms | 21.5 and 21.0 ms | 20.9 and 22.0 ms |
    | Risk | 36.0 and 35.4 ms | 33.2 and 33.8 ms | 33.4 and 37.2 ms |

  - The bootstrap's times were within noise across all three forms.
- **Every Float division carries Pure's division-by-zero check.** That is the semantics, and it costs little.
- **Values that are already doubles are cast to doubles:** both sides of a Float division, and `pow(…)->toFloat()`.
  Dropping the casts shortens the text by 3 to 8% and changes no time measurably. These are small lean-SQL items.

The schedule probe met one typing rule: the period number `flatten` makes is `[0..1]`. Arithmetic on it needs
`->toOne()`; without it the plan is refused ("Collection element must have a multiplicity [1]").

## The core adds `erf`; the rest shortens the SQL, and nothing is product-specific

- **`erf`:** #107, ruled S308, with its register row written. Options need it; the probe's linear shapes did not.
- **Shared row-level lets:** today only a closed scalar at the root is bound once (P1a). A `let` inside a row's lambda
  (d₁, an annuity) is pasted at every read; the probe's Newton step is written three times. Writing it once, as a named
  column, would shorten the SQL and help #TS too; nothing waits for it.
- **A relation read twice through a mapped class**, shared as a table's already is: point 10 of the #108 review, which
  #108's appendix asks for. A library that reads its tables through their accessors does not wait for it.
- **`recurse` in more forms:** the probe's bootstrap needed none.
  - Trees need a window function in the step (not probed).
  - Still to write down: a convergence check that raises, and each database's limits. BigQuery refuses a recursion
    inside a derived table; ClickHouse needs its depth set.
- **Kept tables for the static half:** already Deephaven's phase 5.

There are no pricing natives, no symbolic differentiation and no interpreter. Under the world-map tenet a product is a
program in Pure.

## DuckDB 2 is its own change, and pricing does not wait for it

The hand-written SQL on DuckDB 1.5.5 and 2.0.1, best of 3, 4 cores (`scripts/*.py`):

| Query | 1.5.5 | 2.0.1 | Faster by |
|---|---|---|---|
| Bootstrap, 1 curve (recursion) | 75.5 ms | 10.7 ms | 7.1× |
| Bootstrap, 1,000 curves | 116.1 ms | 21.6 ms | 5.4× |
| Bootstrap, 100,000 curves | 1,290.6 ms | 929.1 ms | 1.4× |
| Tree, 1,000 steps, 1 trade | 823.0 ms | 117.7 ms | 7.0× |
| Tree, 1,000 steps, 100 trades | 5,495.6 ms | 4,464.4 ms | 1.2× |
| The static half of 100,000 swaps | 112.4 ms | 62.4 ms | 1.8× |
| PV of 100,000 swaps (6.5 million cashflows) | 108.3 ms | 86.8 ms | 1.2× |
| The book's curve deltas, 100,000 swaps | 223.8 ms | 135.9 ms | 1.6× |
| 61 revaluations, tuple by tuple | 191.5 ms | 168.1 ms | 1.1× |
| 61 revaluations, cashflow by cashflow | 5,518.9 ms | 4,438.7 ms | 1.2× |

DuckDB 2 makes recursion about 7 times cheaper per step. Wide work gains 1.1 to 1.8 times.

No PR made lite's recursion fast. The #TS design's figures for fast recursion were DuckDB 2's (corrected on 18
December). On the 1.5.6 that lite ships, one 100,000-row line took 324.7 s, against 0.72 s on 2.0.1. So ema (#337)
landed as the exact `list_reduce` fold, and its fast exact form was left for later.

#272, the draft probe of 2.0.1, failed 34 test targets, with answers that move:
- `ROUND(−31.415, 2)` on a double gives −31.41.
- `substr` no longer clamps.
- Error text gains a line number, and the two judges disagree on it.
- Cypher patterns lose rows, for a reason not yet known.
- A failed prepare aborts the transaction.

D28 (13 December) chose to wait, and to explore the upgrade as a follow-up. The upgrade is in two steps:
1. **The lambda keyword (#400, merged on 20 December).** The DuckDB dialect writes `lambda x: …` in place of
   `x -> …`. It works on 1.5.4 to 1.5.6, and it is what 2.0.1 accepts by default (2.0.1 takes the arrow only after
   `SET lambda_syntax = 'ENABLE_SINGLE_ARROW'`). No answer changed; DuckDB's SQL size pins rose by about 0.3%.
2. **The pins.** Core's JDBC pin (1.5.6.0) and the warehouse's (1.5.5.1, with its extensions) move to 2.0. Each moved
   answer goes to the user as an escalation. The browser's build (1.5.4) is a separate question.

The upgrade buys an ema that is exact and fast, single curves and single trees at interactive latency, and the gains on
wide pricing above.

## Order of work

1. Land `erf` (#107) and the lambda keyword (#400, merged on 20 December). Both are small and independent, and the
   keyword changes no answer.
2. Probe lite: done on 20 December, above, for pricing, risk, calibration and schedules.
3. A design page for pricing version 1, linear rates, signed off before work starts:
   `docs/designs/2026-12-20-pricing-v1-linear-rates.md`.
4. Version 1 in `projects/pricing`: terms, calendars, schedules, cashflows, PV and adjoint curve risk, with factored
   bumps as the check. QuantLib's cases are frozen. DuckDB comes first, then Postgres and Snowflake.
5. Shared row-level lets in the compiler.
6. Calibration in the database, and par-rate risk.
7. Swaptions (Black, Bachelier, SABR) and vega.
8. DuckDB 2, then trees for Bermudan and American exercise.
9. Live pricing: kept static tables and ticking quotes.

## What these measurements do not show

- **Coverage.** The DuckDB 2 table's SQL was written by hand. Lite's planned SQL was measured for five queries only, at
  one size, on DuckDB 1.5.6.
- **Databases.** DuckDB only, on 4 cores and 15 GB; Postgres, Snowflake and ClickHouse were not run. Python's DuckDB
  1.5.5 stood in for lite's 1.5.6 JDBC driver.
- **Conventions were simplified:**
  - no holiday calendar in the prototypes; the schedule probe's calendar has weekends, 25 December and 1 January;
  - ACT/365F throughout the prototypes;
  - annual fixed and quarterly floating legs;
  - no stubs, payment lags or past fixings;
  - one currency.

  The stubs and fixings above are designed, not prototyped.
- **Not measured.** Par-rate risk, swaption pricing and vega are designed only.
- **The oracle** was QuantLib 1.44.1:
  - `OISRateHelper` with `PiecewiseLogLinearDiscount`;
  - `VanillaSwap` with `DiscountingSwapEngine`;
  - `BinomialVanillaEngine` (CRR).

## The scripts

- **`scripts/linear.py`, `bootstrap.py` and `lattice.py`** are the hand-written SQL. They run on DuckDB from Python,
  against QuantLib.
  - Set up one environment per DuckDB version: `pip install duckdb==1.5.5 QuantLib==1.44.1`, and a second with
    `duckdb==2.0.1`.
  - Each script's first lines say how to run it, for example `python -I linear.py 100000 naive`.
- **`scripts/PricingProbeTest.java`, `PricingProbeSql.java` and `ScheduleProbeTest.java`** are the lite probes. No
  target builds them. To run one:
  1. Copy it into `core/src/test/java/com/legend/integration/`.
  2. Add a target to `core/BUILD.bazel` (below).
  3. Run `bazel test //core:pricing_probe_test --test_output=all`.

```
junit_test(
    name = "pricing_probe_test",
    memory_mb = 2048,
    size = "large",
    select = ["--select-class=com.legend.integration.PricingProbeTest"],
    runtime_deps = [":drivers"],
    srcs = [
        "src/test/java/com/legend/integration/PricingProbeSql.java",
        "src/test/java/com/legend/integration/PricingProbeTest.java",
    ],
    deps = _TS_EWMA_FORMS_DEPS,
)
```

The schedule probe takes the same target with its one source and
`--select-class=com.legend.integration.ScheduleProbeTest`.
