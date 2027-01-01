# On Snowflake, two kinds of level are kept apart (2026-12-22)

**Signed off:** the user, 2026-12-22: "And do all the expert snowflake work here" (to "... and build the Snowflake
change here as its page describes?"). It replaces a first form of the same day, which made some joins read a whole
table.

## The problem

Snowflake does two things with lite's SQL that make it slow, and DuckDB does neither:

1. **It writes a level back into its readers.** A level is a subquery that computes a column once. Snowflake copies the
   column's formula into every place that reads it, level after level, and compiles that. An option book's 11,404
   characters became 530,365 nodes: 39 to 51 s of compiling for 2.4 s of running.
2. **It multiplies two tables when a join's key is worked out from both.** A swap's payment day is a calendar's day
   number plus the trade's lag, looked up in the calendar again. Snowflake joins the two calendars first, every row with
   every row (500 million), and swap prices never finish.

## The rulings it rests on

- What one database alone needs is that database's dialect's (`docs/designs/2026-12-15-ts-lean-sql-three-homes.md`).
- The dialect owns its SQL, written from a closed tree (invariants 3 and 3a).
- No database is customized: this sets nothing on Snowflake.

## The approach

**One tool, a wall.** Snowflake writes nothing back through an `UNPIVOT`. So a level carries a constant beside its
columns and unpivots the constant alone: each row once, every other column as it is.

```sql
FROM (
  SELECT 1 AS "__d", <the columns that are read> FROM ...
) UNPIVOT INCLUDE NULLS ("__o" FOR "__c" IN ("__d")) AS "t1"
```

`INCLUDE NULLS` is for an outer join that finds no row of the level: without it Snowflake drops rows it should keep, or
fails.

**A wall also stops a filter.** Where a join matches few rows, Snowflake reads only those rows of a large table. Through
a wall it reads them all: 60 million in place of 109, and 28 s in place of 0.5 s on 6 billion. A filter the program
writes, a limit and a sort still pass.

**So walls go in two places only:**

1. **Under an inner join whose key is worked out from two or more tables,** where no other key of the join comes from
   one table on each side. What is joined before it becomes one level, with the key as a plain column.
2. **At a level read so often that writing it out adds 100 nodes or more,** in a statement where that comes to 300 or
   more. **Not where a join's filter passes through it on its way to a table** (an `IN`'s or an `EXISTS`'s too): that
   level stays as it is today, so no filter is lost.

Place 1 can lose a filter too, in a statement that has such a key. That costs one full read of a table, against two
tables multiplied. None of the time series statements has one.

**What changes for a program:** its answers do not. A level kept apart computes each column it holds on every row, so a
check in it can raise where Snowflake skipped it because a later join drops the row. Pure raises there. DuckDB does too,
unless its own join drops the row first.

## What it gives

Compiling and running together, on the Small warehouse, with lite writing the SQL. The first eight are over a book of 63
legs unless they say otherwise. Snowflake's compile times vary by half from one run to the next; most of these are the
best of two or three.

| Statement | Snowflake today | With this | DuckDB |
|---|---|---|---|
| Swap prices | not finished at 100 s | 6.7 s | 0.12 s |
| Swap prices, 100,002 swaps | cancelled at 10 minutes | 182 s | 1.5 s |
| Swap coupons | not finished at 100 s | 5.0 s | 0.12 s |
| Swaptions | not finished at 100 s | 3.3 s | 0.12 s |
| FX options | not finished at 200 s | 5.2 s | 0.18 s |
| Caplets | 8.0 s | 2.9 s | 0.08 s |
| 89 scenarios | not finished at 100 s | 7.1 s | 1.3 s |
| Exact deltas | not finished at 100 s | 12.4 s | 0.26 s |
| Option book, 1,000,000 options | 46 s | 2.8 s | |
| Monte Carlo, European, 1,000,000 paths | 23 s | 1.7 s | 0.45 s |
| Monte Carlo, Asian, 1,000,000 paths | cancelled at 7 minutes | 21 s | 3.3 s |
| 61 time series statements, compiling only, together | 55 s | 25 s | |

Most of the 182 s is another fault of lite's on Snowflake: it builds a list again for each of its elements. Its fix is a
change of its own, after this one. With both, that statement takes 17 s.

## What it will not do

- Change any other database's SQL.
- Make the curve bootstrap and its quote deltas run on Snowflake. They need another program there, and curves are
  phase 2 of pricing.
- Use `INNER DIRECTED JOIN`, Snowflake's own keyword for a join's order. It is one word in place of a level and stops no
  filter, and swap prices finish with it: 8.3 s, and 26 s for 100,002 swaps. But it also fixes which side is read first,
  so it is slower wherever lite's order is not the best one.

## The proof

- Each pricing statement's answer is DuckDB's, on both books, and the million-row ones' and the 61 time series
  statements' are what they were.
- With every limit at 1, so that every level that can be kept is: the 169 time series statements that change then (541
  levels), Snowflake's five PCT suites, and 500 random programs, of which 275 change. No answer differs. Two programs
  raise where they did not, each for a row that a later join drops, as Pure does.
- Snowflake's PCT suites and time series tests by `run-cloud`.
- A focused test for each rule, and for each level that cannot be kept (ordered rows, a level inside a correlated
  subquery, one a lateral subquery reads).
- One of Snowflake's size pins rises, in a commit that says so. No other database's text changes.

## Tier and landing

Tier 2 (`core/`), one PR (#429), after #423, with its one review and `run-cloud`.
