# A query is a plan of steps, tuned by small passes, and its SQL is written once (2026-12-30)

**Signed off:** the user, 2026-12-30: "Yes I sign off"

## The problem

A query's SQL is shaped twice: by fold rules while it is written, and by three tidy-up passes afterwards. There is no
plan in between that a pass could read, reorder or explain, so neither speed nor readability has one place to be tuned.
Measured on `main` at `614a946833` in a 4-core cloud container; the method and every number are in
`docs/records/query-plan-of-steps-2026-12-30/`.

- **Today's SQL does the expensive work before it cuts rows.** DuckDB, a million rows a table, today's SQL against SQL
  written by hand: top ten trades with a column from the order 80 ms against 9; first 100 trades with joined columns 73
  against 8; first ten orders with their trades' total 105 against 8; one order's trades with their allocations' total
  31 against 8. The database cannot make the move itself: it does not know the join neither adds nor drops rows. The
  mapping's keys do.
- **Large generated queries outgrow their size.** A path 17 associations deep is 392,669 characters of SQL, which the
  database takes 2.4 s to plan; 64, 128 and 256 joins in a row plan in 11, 30 and 138 ms.
- **Class to table is 46% of an ordinary query's planning**, about two thirds of it avoidable (the mapping asked what
  no query changes, and some fifteen extra walks of the whole query); 256, 512 and 1,024 class filters plan in 33, 81
  and 230 ms.
- **A check is written, then removed by a later rule that proves it unneeded**, instead of never being written.
- **A two-hour trial of a new SQL-writing road** (scratch branch `claude/plan-trial`) took 76% of the 35,199 statements
  the product's tests plan, wrote the same SQL or smaller (30,488 baseline cases: 152 shorter, 1 longer by 8
  characters), needed one of the three tidy-up passes, and planned joins, extends and deep paths in time that doubles
  with the query. Its CI run still failed 35 test targets, one a wrong answer with no error: today's SQL shapes carry
  rules nobody wrote down.

## The rulings it rests on

- **One road (G1), no fallbacks (invariant 4), the one-edition goal.** Two roads exist while this is built. The user,
  2026-12-30: "Two roads does not bend as long as we actually delete the other one when done - that is the important
  part of that rule". Deleting the old road is this design's finish condition, not a follow-up.
- **No modes (tenet 6 of the six).** Nothing here differs by who asks. While both roads exist, a statement takes the
  new one when every step of it is covered, and the old one otherwise.
- **Invariants 2, 3 and 3a.** The plan holds no SQL names and infers no types; the dialects still write every word.
- **The upstream-fidelity tenet.** No answer changes. Where today's SQL shape carries legend-engine's answer (a filter
  after a window column), the plan states it as a rule with its own test.
- **What judges a change** is the tests' answers and the SQL size pins, which only go down. SQL text staying the same
  is not a goal; a test whose answer moves is brought to the user.
- **It would change the layer table**: the plan becomes a layer between the class-to-table stage and the SQL writer.
  That edit to `AGENTS.md` lands with the last PR of part one, on the user's word.

## The approach

Five stages. The first is today's; the other four replace today's lowering of table steps.

1. **Read and type**, as now.
2. **Name.** Every column gets a number where it is born. A value read more than once gets one name. Nothing is found
   again by its text.
3. **Plan.** The query becomes a list of steps of seven kinds: read, filter, compute, join, group, order-and-cut,
   combine. Each step says which columns it reads and makes. Long things are lists; only true nesting is deep.
4. **Tune**, in small passes over the plan. One walk up records what is known of each column and step (never empty, a
   key, a join that neither adds nor drops rows). One walk down marks the columns read above. Then named rewrites, each
   its own pass with its own tests and timing: cut rows first, drop a join nobody reads, compute a shared part once.
5. **Write.** Steps are packed into one statement until the next does not fit; a part used twice is written once and
   named. This is the one place SQL's shape is decided, for every database.

**What stays:** the mapping's rules, each function's SQL rule, the SQL tree, the dialects, the judges. As with the
normalizer, the rules stay and the structure changes.

**New mechanisms, and why today's cannot serve:** the plan (today's typed tree names columns by text and has some
forty kinds of node, so a reorder must rewrite every lambda above it); the tuning passes (today's rules match SQL
after it is written, and each new one meets every shape the others left); the writer (today the shape comes out of
many fold rules and cannot be changed in one place).

**Three parts, in this order, each started by a time-boxed trial with its pass mark fixed first:**

| Part | Slices |
|---|---|
| 1. Writing the SQL | the comparison of both roads; the trial's known faults; sort, limit, distinct, combine; the first tuning pass (cut rows first); table queries inside values; windows, pivot, as-of, literals, writes; **the old road deleted** |
| 2. Class to table | the mapping's answers worked out once at model load; one walk; steps handed over directly, only the columns read |
| 3. The insides of values | what is known of a column travels with it, so an unneeded check is never written; a value used twice is written once; the last tidy-up pass deleted |

## What it will not do

- Choose by cost: lite knows keys, not table sizes.
- Change an answer, add a SQL function, or add a switch between "readable" and "fast".
- Tune any one database: it gives that work a place.
- Rewrite a mapping rule or a function's SQL rule.
- Cache or memoize a plan in place of the single walk.

## The proof

**Every slice meets all of these before its merge is asked for:**

- Both roads run on every statement the tests plan, and the rows are the same; the old road is the judge until it is
  deleted, and the compared rows are saved as expected answers before it goes. The comparison sits at every planning
  entry, the test runner's among them (spike B). Rows are compared in order where the statement sorts at the top, and
  as a set where it does not; a test that pinned the order of unsorted rows is brought to the user.
- Queries generated by the thousand over seeded data, both roads, the same rows.
- Each rule found in the old road's shapes gets a test that states it.
- The SQL size pins only go down.
- Planning time doubles when the query doubles, on the JVM and in Chromium, and an ordinary query plans no slower.
- A tuning pass is timed on a database at two table sizes, with the same rows.

**Three spikes before sign-off, two hours each, run 2026-12-30 on scratch branch `claude/plan-trial`; the numbers
are in the record's "The three spikes":**

| Spike | The claim it tests | Pass mark | Result |
|---|---|---|---|
| A | The hard quarter fits, and tuning is a small pass | sort and limit on the new road; lite writes the "top ten before the join" SQL; same rows; about 80 ms to about 9 | **Passed.** Lite writes that SQL: 117 ms to 12 (10 by hand), the first 100 with joined columns 95 to 12, two hops 215 to 23, the same rows. Two rewrites, each one function over the steps. One query did not move (137 ms, 10 by hand): its join is made inside a value, which is part 3. 21 product tests fail with it on (8 did before the spike), none on rows |
| B | The safety net works | both roads on every statement the product's tests plan, rows compared; a count of faults, silent ones included | **Passed, with one correction.** 75,637 statement runs compared on DuckDB in two runs: no rows differ but one `random()` draw; 125 unsorted statements come back in another order. The trial's wrong answer with no error is caught with both SQL texts shown, but only once the comparison also sits at the test runner's planning entry |
| C | Class to table can hand over steps and keep its rules | one mapped class with one association planned with no typed tree in between; same SQL | **Passed for the shapes tried.** Fourteen class queries planned from the mapping's facts: eleven the same SQL, three faster (114 ms to 13), because a condition lands under the join where it is built. The stage's work for them falls from 1.0-1.5 ms a statement to 0.3-0.6. To-many, dates of record, unions and embedded classes were not tried |

**What the spikes changed here:** the comparison's place and its rule for unsorted rows (above); the record of facts
that class to table hands over lives below both that stage and the lowering, which may not depend on it; part 2 stands
as written and still opens with its own trial, over the shapes spike C left out.

## Tier and landing

Tier 2. One PR a slice, each through the gates and its review; the comparison lands first. SQL text pins move with a
slice and are named in its PR; answers do not. Part one ends with the PR that deletes the old road and its switch.
Parts two and three each open with their trial's results added to this page, on the user's word.
