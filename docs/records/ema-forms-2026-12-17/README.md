# lite's `ema` beside the time-series library's two exponential averages (2026-12-17)

The exact `ema` of `docs/designs/2026-12-11-ema.md` is slow over one long running history. The user, 2026-12-17: "did
the #TS emaRecusive and emaClosed not help?" (`timeseries::ewmaRecursive` and `timeseries::ewmaClosed`,
`docs/designs/2026-12-11-ts-exponential-averages-recursive.md`, on `main` since 2026-12-12). Measured here.

**In short:** not on the DuckDB lite ships. The closed form is fast and forgets an early bad value, as the first `ema`
did. The recursion is exact and, on DuckDB 1.5.6, slower than `ema`'s own fold at every length. On DuckDB 2.0.1 the
same recursion is exact and fast.

## What was run

One line of N rows (a first value, then `100 + 5 * sin(i / 9)`), an average of alpha 0.1 (a decay of 0.9), three ways:

| | the query | its SQL as lite plans it |
|---|---|---|
| `ema` | `...->extend(over(~sym, ~d->ascending(), rows(unbounded(), 0)), ~[c:{p,w,r\|$r.x}:y\|$y->ema(0.1)])` | `ema.duckdb.sql` |
| closed | `...->timeseries::ewmaClosed(~sym, ~d, ~x, 0.9, 0, ~x, ~c)` | `closed.duckdb.sql` |
| recursive | `...->timeseries::ewmaRecursive(~sym, ~d, ~x, 0.9, 0, ~x, ~c)` | `recursive.duckdb.sql` |

- Through lite's own exec on DuckDB 1.5.6, the pin (a temporary test beside `TsEwmaFormsTest`, not kept): each query
  planned once, its answer written as CSV, the best of two runs.
- The three SQL texts, printed from the planner, sent to DuckDB directly by `forms.py` (its head says how to run it):
  on 1.5.6 the same times as lite's exec within a tenth; and on 2.0.1, the newest.

Four cores, 15 GB.

## The times, one line

Seconds. DuckDB 1.5.6, lite's pin, through lite's exec:

| rows | `ema` | closed | recursive |
|---|---|---|---|
| 1,000 | 0.03 | 0.01 | 0.50 |
| 4,000 | 0.15 | 0.02 | 2.4 |
| 10,000 | 0.58 | 0.02 | 8.5 |
| 20,000 | 2.3 | 0.04 | 23.5 |
| 40,000 | refused by DuckDB (the design: out of memory under 3 GB) | 0.06 | 67.7 |
| 100,000 | not run | 0.09 | 324.7 |

DuckDB 2.0.1, the same SQL (`forms.py`):

| rows | `ema` | closed | recursive |
|---|---|---|---|
| 1,000 | 0.01 | 0.01 | 0.01 |
| 4,000 | 0.10 | 0.01 | 0.03 |
| 10,000 | 0.33 | 0.01 | 0.07 |
| 20,000 | 1.56 | 0.02 | 0.15 |
| 40,000 | not run | 0.03 | 0.29 |
| 100,000 | not run | 0.05 | 0.72 |

## The answers

- **Ordinary values:** the three agree on every row within 1.1e-15 of the value (4,000 rows; the same at every length
  run).
- **A first value of NaN** (4,000 rows): `ema` and the recursion answer NaN on all 4,000 rows, alike on every row.
  The closed form answers NaN on the first 790 rows and an ordinary number from row 791: its blocks are 395 values at
  this decay, and it carries one block back.
- **A first value of 1e30:** `ema` and the recursion agree within 8.8e-16. The closed form differs by up to 7.3e-9 of
  the value: what is left of the 1e30 after its block is dropped.

## What it means for `ema`

- **The closed form is the form `ema`'s first text had**, the one PR #244's audit turned down and the user replaced
  with the exact fold ("Go", 2026-12-11): fast, and it forgets what lies more than a block back. A query that wants
  that speed and that meaning can call it by name, or give `ema` a bounded frame.
- **The recursion is exact and no faster on lite's DuckDB.** A step costs DuckDB 1.5.6 about half a millisecond and
  re-reads the numbered line (one thread, hand-written: 0.15 ms a step at 1,000 rows, 1.0 ms at 20,000), so it is
  slower than `ema`'s fold at every length run. On the Deephaven branch (`claude/deephaven-3-browser`, PR #204, not on
  `main`) the Deephaven dialect refuses a recursion by name (`DeephavenBatch`: "a recursive WITH reached Deephaven");
  there `ema` is the server's own operator, which is why `ema` is a function of its own.
- **On DuckDB 2 the recursion is the fast exact form:** 100,000 rows in 0.72 s, alike with `ema` on every row of the
  NaN case. Writing a running `ema` as that recursion is a lowering change (a window's value cannot hold a
  recursion), a design of its own, worth its build once lite's DuckDB is 2.
- **DuckDB 2 refuses `ema`'s SQL as written today:** "Deprecated lambda arrow (->) detected". The DuckDB dialect's
  lambdas (`(acc, v) -> ...`) need DuckDB 2's spelling (`lambda acc, v: ...`) before that upgrade; `forms.py` asks
  DuckDB 2 to take the old one.

## A figure of 2026-12-11 that was DuckDB 2's

`docs/records/ts-snowflake-lean-sql-2026-12-11/README.md` and the design signed on it give a hand-written recursion on
DuckDB 1.0 s for one line of 100,000 rows, and 1.75 s for 100 lines of 98,280. That record's own script,
`scale_lines.py`, here:

| lines × rows | DuckDB 1.5.6 (and 1.5.5, the Python side's pin) | DuckDB 2.0.1 |
|---|---|---|
| 1 × 20,000 | 27.7 s | 0.13 s |
| 1 × 100,000 | not run | 0.65 s |
| 100 × 2,000 | 12.3 s | 0.04 s |

So the record's DuckDB figures for the recursion were taken on a DuckDB newer than lite's (a bare `pip install duckdb`
gives the newest). The design's sentence that the recursion's run is "for DuckDB and Snowflake" holds for DuckDB 2,
not for the 1.5.6 lite ships. No answer and no #TS word changes: no word calls the recursion.
