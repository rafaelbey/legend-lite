# The query path: what was measured before the design (2026-12-30)

The numbers behind `docs/designs/2026-12-30-a-query-is-a-plan-of-steps.md`. Everything here was run in a 4-core cloud
container on `main` at `614a946833` and on the scratch branch `claude/plan-trial` (the trial's SQL-writing road, at
`bdd929fa18`; not for merge). The model is the stress corpus (`core/src/test/resources/stress/`), its files joined into
one text, with the runtime `stress::RT`.

## The trial's SQL-writing road against today's

**Planning time, ms, the middle of 9 runs on the JVM; each size is double the last.** The new road here runs with
today's tidy-up passes after it and the one-rule fix to `KeyedCounts`.

| Shape (sizes) | `main` | New road |
|---|---|---|
| Joins in a row (64 / 128 / 256) | 11 / 30 / 138 | 10 / 27 / 50 |
| Extends, each reading the last (64 / 128 / 256) | 10 / 23 / 59 | 5 / 9 / 18 |
| Relation filters in a row (256 / 512 / 1,024) | 20 / 57 / 208 | 14 / 25 / 60 |
| Independent extends (128 / 256 / 512) | 10 / 25 / 88 | 7 / 13 / 30 |
| One path N associations deep (16 / 32 / 64) | 110 / 817 / 6,216 | 25 / 37 / 130 |
| Class filters in a row (256 / 512 / 1,024) | 33 / 81 / 230 | 27 / 79 / 234 |

Class filters do not improve: half their time is one walk of the class-to-table stage
(`PipelineWalks.collectLambdaParams`), which the trial does not touch. Eight ordinary queries average 3.3 ms on the
old road and 3.4 ms on the new; repeat runs swing by 15% (`scripts/AB.java`).

**SQL size.**

| Set | Cases | Same | Shorter | Longer | Characters |
|---|---|---|---|---|---|
| The stress sweep | 280 | 247 | 33 | 0 | 1,172,261 to 347,870 |
| The product's baseline, every database | 30,488 | 30,335 | 152 | 1 (by 8) | 12,488,244 to 12,475,851 |

Of the three tidy-up passes that run after SQL is written, only `LeanRules` is needed after the new road for these
sizes; with none, 23 of the 280 are longer.

**Coverage and answers.** Of 35,199 statements the product's tests plan, 26,860 took the new road and 8,339 the old
(a table query inside a value 2,810; a sort at the root 2,528; a step over an ordered part 1,762; limits, windows and
the rest). With the new road on, CI at `98d2b329d0` passed 41 jobs and failed 20, across 35 test targets: tests that
pin SQL text, the size baselines and four code-shape guards, and real faults, among them
`testTdsProjectWithEnumToStringEqualityComparison` answering "no, no, no" for "no, yes, no", a column that does not
exist in three history tests, an aggregate misplaced on H2, a `DECIMAL(10,2)` column planned with another type, and a
LEFT join shape the Deephaven dialect does not write. Rules found in today's shapes while the trial was fixed: a
random draw is written once; a filter after a window column lands under the window; a union keeps its rows' order; a
computed column keeps its value's type.

## Run time on a database

DuckDB in memory, `TRADE`, `TRADE_ORDER` and `ALLOCATION` with a million rows each (`scripts/load.sql`), each
statement run into a temporary table, the middle of 5 or 7 runs (`scripts/Bench.java`; `scripts/GenSql.java` writes
each query's SQL).

- **Old road against new, 22 queries (`queries/rest.tsv`): the same time, within a few percent, and the same rows.**
- **The database's own planning of the deepest queries (`queries/deep.tsv`):** 392,669 characters 2,418 ms against
  8,231 characters 73 ms; 431,005 characters 2,495 ms against 13,419 characters 98 ms.
- **Twelve everyday analytical queries (`queries/head.tsv`):** today's SQL is what a person would write (EXISTS, NOT
  EXISTS, a total worked out once and joined).
- **Today's SQL against SQL written by hand (`queries/hand.tsv`, `hand/`):**

| Query | Today's SQL | By hand |
|---|---|---|
| Trades of one year, as a date range | 10 ms | 12 ms |
| Top ten trades by quantity, with a column from the order | 80 ms | 9 ms |
| First 100 trades, with two columns from the order | 73 ms | 8 ms |
| First ten orders, each with its trades' total | 105 ms | 8 ms |
| One order's trades, each with its allocations' total | 31 ms | 8 ms |

The top-ten pair return the same quantities and differ only in which tied rows they keep; the first-100 pair may keep
any 100 rows.

## The three spikes

Scratch branch `claude/plan-trial` at `cf3762bb16`, never for merge. Each spike had two hours and a pass mark written
down before it began; the three took about 80 minutes on the clock between them.

### A. Sort and limit as steps, and two rewrites

Sort and limit became steps of the plan. Two rewrites were added, each one function over the list of steps:
**cut rows first** (a limit, with its sort, moves under a LEFT join that keeps one row a key, which the table's declared
key and the join's condition say) and **joins in a row** (a join nested in another join's right side is written beside
it).

Lite then writes this itself for the top ten trades with a column from the order:

```sql
SELECT t2.TRADE_ID AS id, t2.QUANTITY AS q, t1.SIDE AS side
FROM (SELECT * FROM TRADE AS t0 ORDER BY t0.QUANTITY DESC NULLS FIRST LIMIT 10) AS t2
LEFT OUTER JOIN TRADE_ORDER AS t1 ON t2.ORDER_ID = t1.ORDER_ID AND t1.LAKE_OUT_ID = 999999999
ORDER BY t2.QUANTITY DESC NULLS FIRST
```

**Run time, DuckDB, a million rows a table, the middle of 7 runs (`queries/hand.tsv`, `queries/checks.tsv`).**

| Query | Today's SQL | Lite with the rewrites | By hand |
|---|---|---|---|
| First ten orders, each with its trades' total | 137 ms | 137 ms | 10 ms |
| Top ten trades by quantity, a column from the order | 117 ms | 12 ms | 10 ms |
| First 100 trades, two columns from the order | 95 ms | 12 ms | 11 ms |
| Top ten, a total order (C1) | 122 ms | 17 ms | |
| First 100 by id (C2) | 158 ms | 15 ms | |
| Two hops, allocation to trade to order (C3) | 215 ms | 23 ms | 24 ms |
| A filter over the cut rows (C8) | 119 ms | 19 ms | |
| A sort over the cut rows (C9) | 121 ms | 20 ms | |
| A limit of a limit (C10) | 114 ms | 19 ms | |

The first row did not move: its join is made inside a value by today's lowering, where the plan does not see it yet
(part 3 of the design). The two-hop query took 95 ms with the first rewrite alone.

- **Same rows.** Every check with a total order returns the same rows. Four checks the rewrite must leave alone (sorted
  by the joined column, a to-many join, a filter on the joined column, sorted by a value computed above) are left alone:
  same rows, same time. Two checks with ties or no order return rows that are each a row of the full answer. One check
  sums floats, and today's SQL differs from itself between two runs in the last digits.
- **One of the four compared empty answers, so it shows nothing about rows.** The filter on the joined column (C6)
  asks for `'FILLED'`, and `scripts/load.sql` fills `TRADE_ORDER.STATUS` with `v0` to `v19` only: both sides return no
  rows. The slice that brings the rewrite needs this check with a value the data holds.
- **The check of rows is weak.** `scripts/Bench.java` compares `bit_xor(hash(row))`, which ignores order and cancels a
  pair of equal rows. The design's own comparison (a count, and a checksum in order and out of it) is the one to use.
- **The rewrite trusts a declared key.** Cutting rows under a left join keeps the answer only where the joined table's
  declared key is unique in the data: with two orders under one key, a top ten cut first gives more than ten rows,
  where today's SQL gives ten. The seeded data has no such key, so no check tried it. The slice that brings the
  rewrite states what it does where a declared key does not hold.
- **SQL size, 280 queries:** 0 longer than `main`, 33 shorter, 247 the same; 1,172,261 characters to 323,215.
- **The product's tests with the road and both rewrites on:** 21 tests fail in 6 of 26 targets. 8 failed with the
  trial's road before the spike. 7 are new in the small targets: three counts and shapes `ScaleCostsDuckDbTest` pins
  (one count went the wrong way, 4 reads of a base column where 2 are expected), two SQL text pins, a type fact missing
  on a sorted statement, and a refusal that should not fire. 6 are in the integration target, which finished for the
  first time: three `LetSharingTest` guards (the scratch road walks a shared let again at each of its reads), a refusal
  raised as another error type, a sort over a pivot's join that DuckDB refuses, and one SQL text pin; the six fail with
  the comparison off too. Each of the 21 asserts on SQL text or shape, a count, a setting, an error's type or a
  statement the database refuses; none asserts on rows.

### B. Both roads on every statement, the rows compared

A query, and a test body, is planned by the new road and again by the old one, and their statements are paired in
order. Where a DuckDB session is sent a statement, the old road's text is run beside it and a digest of the rows is
compared: the count, a checksum that ignores order, and one that keeps it (`-Dlegend.planroad.shadow=<dir>`).

| | The product's tests and the DuckDB conformance suite | The conformance suite and the test runner's tests, its planning entry wrapped too |
|---|---|---|
| Pairs planned with the same text | 10,431 | 44,023 |
| Pairs planned with other text | 1,406 | 27 |
| Runs compared on DuckDB, the same text | 10,187 | 64,415 |
| Other text, the same rows in the same order | 898 | 11 |
| Other text, the same rows in another order | 123 | 2 |
| Other text, other rows | 1 | 0 |
| The roads planned a different number of statements, not compared | 28 | 0 |
| Errors while comparing | 0 | 0 |

- **The one statement with other rows draws `random()`,** so no two runs of either text agree.
- **All 125 statements in another order have no sort at the top.** 116 are the joins-in-a-row rewrite; the rest are a
  group or a filter written in one SELECT instead of two.
- **The trial's wrong answer with no error is caught, once the comparison sits at the test runner's planning entry
  too.** `meta::relational::tests::projection::enumeration::testTdsProjectWithEnumToStringEqualityComparison` answers
  "no, no, no" where "no, yes, no" is expected. The first version of the comparison wrapped the product's planning
  entry only and did not see it. With `TestPlanner.plan` wrapped as well, it logs other rows and both texts: the new
  road compares the enumeration's name (`CASE WHEN CASE WHEN t0.type = 'FTC' OR t0.type = 'FTO' THEN 'CONTRACT' ... END
  = 'FTE' THEN 'yes' ELSE 'no' END`), the old road the database's code (`CASE WHEN t0.type = 'FTE' THEN 'yes' ELSE
  'no' END`).
- **What it does not cover:** any database but DuckDB; a statement planned and never run (compared by text only); the
  28 where the roads plan a different number of statements; the planning entries of a table output, a refresh, a
  snapshot's copy and a deploy; the corpus and the other conformance suites, which were not run. Each compared
  statement runs three times: the integration target took 1,006 s on four cores.

### C. Class to table hands the plan facts, not a tree

For a class query, the class-to-table stage reads three things from the mapping and hands them over: the class's rows,
one hop for each to-one association read (the rows it leads to and the mapping's condition), and each column's value
as the mapping writes it. The plan's steps are built from those, with no relation tree of the query in between. The
stage's own functions answer for the mapping, unchanged (`-Dlegend.planroad.direct=1`).

- **Shapes covered:** a project of a class by its properties and by those of classes any number of to-one associations
  away, a condition on the class's plain columns, a sort, a limit. Nothing else: no to-many association, no dates of
  record, no union, no embedded class, no computed property in a condition, no group, no model-to-model mapping.
- **Fourteen queries (`queries/class.tsv`), all planned from the facts: eleven the same SQL as from the stage's tree,
  three different and faster.** In the three, a condition on the class lands under the join where it is built, so the
  cut-rows-first rewrite applies; today's tree has it above the join. DuckDB, a million rows a table, the same rows:
  two conditions and a top ten with a joined column 31 ms to 14; a condition and the first 100 with two joined columns
  114 ms to 13. Two of the fourteen ask for a value the data does not hold (`'NEW'`, `'BUY'`) and compared empty
  answers; the first is in the file again with `'v3'`, the second has no version that returns rows.
- **Planning time, microseconds a statement on the JVM, the average of 1,500 after as many to warm up
  (`scripts/DirectBench.java`).** Both ways run in one process, and whichever runs second finds the mapping's answers
  for the class already made, so each of the first two columns is from the run where it went first.

| Query | The stage today | The facts | The facts, the mapping's answers already made | Steps from the tree | Steps from the facts |
|---|---|---|---|---|---|
| A project, no join | 1,000 | 284 | 21 | 54 | 21 |
| A project, one hop | 1,408 | 581 | 211 | 119 | 46 |
| Top ten, one hop | 1,101 | 468 | 182 | 86 | 41 |
| Two hops | 1,469 | 573 | 378 | 102 | 47 |
| Two conditions, top ten | 1,428 | 342 | 215 | 151 | 85 |

- **A wall it met:** the lowering may not depend on the class-to-table stage, and the build refuses it. The record of
  facts has to live below both; in the spike it sits beside the typed nodes.

## Not measured

Nothing in Chromium; no database but DuckDB for run time; the hand-written SQL is one person's; the comparison of
both roads over the corpus; spike C's way for any shape its list leaves out. Whether the fourth hand-written query
(`hand/4.sql`) gives today's answer for an order with no trades: it gives no value there, and its rows were not
compared with today's.

Three numbers of the design page's problem list are not from the runs recorded here: class to table as 46% of an
ordinary query's planning, two thirds of that avoidable, and some fifteen extra walks of the query. They are from a
sampling profile of ordinary class queries on the JVM, taken on 2026-12-29 before the trial, whose output this record
does not hold. The table above times the stage itself, a statement at a time.
