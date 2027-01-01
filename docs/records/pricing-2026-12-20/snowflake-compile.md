# Why the pricing SQL compiles slowly on Snowflake, and what stops it (2026-12-22)

The user, 2026-12-22: "We had a very similar experience with snowflake on timeseries where it was taking 5 min to
compile and then 1s to run query. Can we look at some of the tips and tricks we used there for this as well?"

**In short:**

- **The cause is the same.** As it compiles, Snowflake writes a subquery's columns back into whatever reads them,
  through every level. The option book is 11,404 characters of SQL and 530,362 nodes once written out.
- **One small change stops it.** A level that carries an `UNPIVOT` of a constant beside its real columns is not written
  back:

  `FROM (SELECT ..., 1 AS d FROM ...) UNPIVOT (o FOR c IN (d))`

  One row in, one row out. The real columns pass beside it and are not touched. No setting, no stored table, no change
  of type. If Snowflake one day sees through it, the answers stay and only the speed goes.
- **It is built in #429**, with the rule at the end of this page. The numbers here are from before that: lite's own SQL,
  rewritten by a script.
- **The joins and the curves needed more than this:** `snowflake-by-hand.md`.

## What it is worth

Compile time on Snowflake, best of two or three. The answers are the same and every check lite writes is kept.

| Pricing statement, as lite writes it with #423 | Today | With the `UNPIVOT` |
|---|---|---|
| Option book: price and four Greeks, 100,000 options | 29.2 s | **0.35 s** |
| Monte Carlo, European option, 100,000 paths | 9.1 s | **0.25 s** |
| Monte Carlo, Asian option, 100,000 paths | 340 s | **0.6 s** |
| FX options over built curves (answers not compared) | 21.2 s | 4.7 s |
| Exact deltas (answers not compared) | 12.7 s | 10.0 s |
| Swap coupons, swap prices, scenarios (answers not compared) | 5.6 to 6.6 s | 5.2 to 5.7 s |
| Caplets, swaptions (caplets' answers the same) | 3.5 s | 3.3 to 4.0 s |
| Curve bootstrap | over 90 s | over 90 s |

The Asian option's long form never finished on Snowflake, so its answer is compared with DuckDB's: the same to 14
digits. The rates statements do not finish running there in either form, for a join that has nothing to do with
compiling (`snowflake-by-hand.md`).

| Time series: the gallery's 215 statements, as main writes them today | Today | With the `UNPIVOT` |
|---|---|---|
| The 102 statements it changes | 57.1 s | 31.9 s |
| Those over half a second (36) | 44.5 s | 21.0 s |
| reversion B, the slowest | 4.0 s | 0.7 s |
| lead-lag A and B | 1.9 and 2.2 s | 1.0 and 1.0 s |

All 215 answers are the same. Two small statements get slower, by 0.16 and 0.24 s.

## macd C, the statement that took 501 s

Best of five, one statement at a time:

| | Compile |
|---|---|
| Its SQL of 2026-12-11 (recorded then) | 501 s |
| That SQL with only the `UNPIVOT` | 3.1 s |
| Today's SQL, after the time series work | 1.9 s |
| Today's SQL with the `UNPIVOT` | 1.6 s |
| By hand | 0.2 s |
| By hand, as a recursion | 0.1 s |

The time series work took out the repeats themselves (2.5 million nodes written out then, 65,000 now), so the `UNPIVOT`
finds little left. What remains is five smoothed averages, each read twice.

## What stops Snowflake, and what does not

The Asian option written by hand without checks, one change at a time, 100,000 paths. One run each, two rows best of
three.

| Between the formula and the window that reads it | Compile | Run |
|---|---|---|
| nothing | 8.6 to 15.2 s | 1.5 s |
| a CTE read once, `UNION ALL` with nothing, `SAMPLE (100)`, `RANDOM()`, a left join, a lateral subquery | 8.3 to 10.6 s | 1.4 to 1.5 s |
| `GROUP BY` the key, `DISTINCT`, `ROW_NUMBER() = 1` | 8.1 to 17.1 s | 1.8 to 2.3 s |
| a CTE read twice | 2.4 s | 1.5 s |
| the value in a one-row array, opened by `FLATTEN` | 0.5 s | 2.5 to 2.7 s |
| `TRANSFORM`'s parameter as a let | 0.9 s | 4.4 s |
| Horner's rule as a `REDUCE` over the coefficients | 1.6 s | 16.2 s |
| `UNPIVOT` at this level (best of three) | 2.0 to 2.6 s | 1.5 s |
| `UNPIVOT` at this level and the one below (best of three) | 0.25 to 0.3 s | 1.5 s |

The time series program had found a recursion, a CTE read twice, `FLATTEN` and a stored table. It parked the stored
table (#240) and turned `FLATTEN` down, because every value goes through a `VARIANT`.

## What it changes besides time

- **It costs a little to run.** A million paths (12 million rows) took 13.2 s against 12.2 s.
- **A column nobody reads is computed.** Without the `UNPIVOT` Snowflake drops it. So a kept level must hold only the
  columns that are read, or a check in an unread one raises.
- **A value read only under a test is computed on every row**, so its check can raise on a row the test leaves out.
  DuckDB does that already. #423 writes its own columns with their tests inside, so they are safe. A column a program
  writes itself (`extend`) would raise on Snowflake where it answered before. As Pure and DuckDB do.
- **A plain filter still reaches the table, a join's does not.** A filter on a column goes below the `UNPIVOT`, and so
  do a limit and a sort's, with the same partitions read. But Snowflake also filters a large table by the few keys a
  join will match, and that filter stops at the `UNPIVOT`: with 60 million rows, 109 left the scan without it and all
  60 million with it.

## The time series lessons, applied here

| What worked there | Here |
|---|---|
| Make a check once, or leave it out (#250, #264, #289) | Lite's checks are most of the size. With every check out the European option compiles in 1.65 s, the option book in 2.4 s and the Asian in 38.5 s. The `UNPIVOT` does better and keeps them |
| Write a shared value as a CTE read twice (#250) | Works, but reads the rows twice |
| Store a level as a table (#240, parked) | Not needed, for the formulas or for the curves (`snowflake-by-hand.md`) |
| Write a loop as a recursion | The reverse for the curves: a recursion writes out again what it reads, and a fold does not (`snowflake-by-hand.md`) |
| The answer's filter on plain columns (#285), declared keys (#291) | Do not arise in the formulas |

## The rule, as #429 builds it

On Snowflake alone, in its dialect. In a statement whose levels add 300 nodes or more by being written into their
readers, each level that adds 100 or more is written with the `UNPIVOT`, holding only the columns that are read. Over the
gallery that is 61 statements of 215, and their compiling goes from 48.2 to 23.3 s. The first limit tried here, a column
of 60 nodes read more than once, changed 102 statements for about the same gain.

## How it was measured

`scripts/snowflake-compile/`: `unpivot_levels.py` rewrites lite's SQL, `bench.py` compiles or runs each form over its
own tables in a scratch schema and compares the answers. Sizes are by the time series program's `expanded.py` (#306).
Times vary by half between runs, so each comparison is from one run with both forms in it.
