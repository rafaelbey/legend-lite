# The lean #TS SQL: three jobs, one home each, and the three rules the hand versions follow (2026-12-15)

**Signed off:** the user, 2026-12-15: "Let's go", answering "Do you sign off the design in PR #297 as written, so the
spikes and the four no-SQL-change cleanup steps can start?". With it: "Let's make sure are execute expertly, and have
really nice and fast and simple implementation".

Asked for by the user, 2026-12-15: "Come up with a sane design and plan for this that is expert and simple and
performant please", and "Write it up, with spikes if we need more homework instead of guessing". The plan, its spikes
and its steps are `docs/records/ts-lean-finish-2026-12-13/CLOSE-PLAN.md`; this page is the design they build.

## The problem

Measured 2026-12-15, Snowflake's compile, best of 5, main at the program's start (aa95a5e1fd) beside main today
(1e63cd95f2), one session (`docs/records/ts-lean-finish-2026-12-13/cut-2026-12-15.tsv`, 245 rows):

| set | at the start | today |
|---|---|---|
| the gallery's 215 statements | 71.0 s | 53.5 s (−25%) |
| the documents' 29 | 26.2 s | 25.8 s (−1%) |
| the island's Sharpe | 4.66 s | 4.22 s (−9%) |

Three things are wrong.

1. **Most targets are not met.** Of the burndown's 16 rows (target: twice the hand version), 5 are met and 11 are not:
   basket B 5.4 times its hand version, lead_lag B 5.2, basket A 5.1, lead_lag A 4.3, macd C 3.5, regression B 3.0,
   correlation A 2.8, regression A 2.6, macd B 2.2, spec-15 8.6, spec-16 2.7. Two statements are slower than at the
   start, re-timed at best of 10 (the cut file holds the first pass): macd C 1.64 s to 1.82 s, spec-02 0.14 s to
   0.25 s (the second accepted with C2).
2. **The steps were each fitted to one statement's timing, and it shows in the code.** The lowering ends in six passes
   over the whole statement, their order hidden in one nested call (`Lowerer.java`, `SubselectPrune.prune(
   NotNullColumns.lean(KnownConditions.lean(NullGuards.leanAll(NonNegative.uncheckedRoots(KeyedCounts.fold(...))))))`),
   about 3,200 lines. Each works out for itself what a column is defined as, whether it can be NULL and what its
   sign is. Two of them hold opposite policies for a filter `x IS NOT NULL` (`KnownConditions` keeps it,
   `NotNullColumns` drops it). The helper that splits a condition into its ANDs is written 12 times under
   `lowering/` and `sql/`, the one that takes off a grouping 4 times. The library writes its line check 55 times.
3. **What still separates lite's SQL from a hand's was never taken apart on today's SQL.** Done now for one statement,
   one change at a time towards the hand version (lead_lag B, best of 7; the hand version 0.37 s):

   | lead_lag B | compile |
   |---|---|
   | today | 2.06 s |
   | each window reads named columns, not an expression copied into it (alone) | 1.14 s |
   | the line's check not made a second time at the top (alone) | 1.52 s |
   | the answer's not-null filter reads columns already there (alone) | 1.41 s |
   | the three together, each window written once | 0.58 s |

   (Two runs: the second and third rows are from the run where today's SQL took 1.93 s.)

   The first is C2's second change, signed off and left unfinished (`docs/designs/2026-12-13-ts-line-check-once.md`,
   "The correlation family's pairs read once": 1.22 s to 0.72 s on correlation A then). The library does take its
   windows over the masked pairs; the SQL still copies each mask into every window that reads it, 16 windows here.
   It is not the same everywhere: on basket B, naming what its three windows read saved nothing (2.33 s to 2.56 s),
   and its answer's filter alone costs 1.35 s of 2.30 s however it is written. So each rule below is built only where
   its spike shows it pays.

## The rulings it rests on

- **The mandate** (the user, 2026-12-13): "get as close to hand written/floor that makes sense without hard coding or
  bad tricks", and "Push product learnings back into the product where it makes sense".
- **The lean SQL design** (`docs/designs/2026-12-12-ts-lean-sql.md`): every answer stays; no branching by database;
  nothing is written that a measurement did not ask for.
- **C2's design** (`docs/designs/2026-12-13-ts-line-check-once.md`): where a refusal stands, and the engines' corner,
  are as written there. Nothing here moves a refusal; rule 2 below is built only if its spike shows that.
- **Invariants 2, 3 and 3a** (`AGENTS.md`): the lowering holds no SQL syntax, the dialect owns the rendering, the SQL
  tree is closed data. The three homes below are the layers those invariants already name.
- **Common mistake 5**: a normalization added instead of fixing the root cause. Problem 2 above is that mistake made
  several times; this design removes the copies and adds no new pass.

## The approach

**Three jobs, one home each.** Nothing new is built; each job already has a layer, and today the jobs leak between them.

| job | home | it decides |
|---|---|---|
| say what to compute, and check each line once | the library (`projects/timeseries/model.pure`) | nothing about SQL |
| simplify: leave out a check, a guard or a NULL test that cannot matter | the end of the lowering | which expressions are needed |
| lay out: which value is a column, at which level | the layout (`SelectMerge`, `SelectLayers`, and the lowering's fold of row steps, as spike B finds) | where each expression is written |

**The simplify stage: one set of facts, one ordered list.**
- *One list.* The six passes become one list of rules, run by one loop, each a function of the statement and the
  facts, with the reason for its place written beside it. The three sites that chain the CASE folds by hand call one
  function.
- *One set of facts.* What a column is defined as (`Definitions`, which exists), whether it can be NULL, its sign,
  whether a select's rows are unique on some columns, whether a condition is a check (TRUE or a raise): each worked
  out in one place and read by every rule. Its size is spike E's question; the list and the shared helpers land
  without it if it is large.
- *Not one pass.* A rule that needs facts from the rows below runs bottom up; pruning needs what is read from above.
  One pass doing both would be one large class, harder to test and to audit than small rules over shared facts.

**The three rules**, each in its home, each built only on its spike's evidence:
1. **A window reads columns.** What a window reads (its argument, its partition, its order key) that is not a
   column is computed once in the level below and read by name. Home: the layout, at the place spike B finds the
   copies are made.
2. **A line is checked once, where its rows are first read in order.** A library word handed lines already checked
   does not check again. Home: the library. It is the lever #292 failed on (DuckDB skipped the one check left when a
   later filter was merged in front of it), so it is built only if spike C shows every refusal holds, with no new
   mechanism.
3. **The answer's filter reads columns that are already there**, and is not written where the types already say the
   value is never empty. Home: one rule of the simplify stage (`NotNullColumns`), with one policy where there are two.

**What is deleted.** The 12 and 4 copied helpers, to one each. The private copies of the facts. One of the two
not-null policies. In the library: the 55 copies of the line check, to one helper; the steps C2 left that do nothing;
bodies written twice. And, if rule 2 is built: `SelectLayers`' case for a top's check (`checkedWhereItsReadsAre`, the
`topChecked` flag) where no statement still takes it, and #292, closed.

## What it will not do

- Change an answer or a refusal. A step that would is brought to the user first.
- Build a rule its spike did not justify, or keep one that makes any statement slower beyond the noise.
- Put everything in one pass, or add a pass.
- Branch by database, or write SQL that imitates a hand's text where the time is the same.
- Touch duplication outside this program's code (the six passes, the layout, the library), with one exception: the
  shared helpers of step 1.1, whose every copy goes to the one home, in the rest of the lowering and the dialects
  too.
- Rewrite the library's shapes (the basket's four scans, macd C computed twice, spec-15's joins, spec-16's every
  date). They are recorded as follow-ups with their hand versions.

## The proof

- **A refactor changes no SQL.** For every step that only moves code: the #TS statements captured before and after,
  the gallery's 432 files and the documents' and island's 60, byte for byte; every corpus's SQL-size pin and golden
  unchanged in CI.
- **A rule changes no answer.** The gallery's statements compared row by row on DuckDB; the #TS suites
  (`ts_documents_test`, `ts_island_test`, `ts_adversarial_test`, `ts_gsquant_parity_test`,
  `timeseries_library_test`); `run-cloud` on the final commit.
- **A rule pays.** Every statement whose SQL changed, side by side against main on Snowflake, best of 5, best of 9
  where a figure moves past the noise: faster in total, none slower. The SQL-size pins only go down.
- **A refusal stands** (rule 2 only): each checked word over a line with a duplicate date, refused with S149's words
  on every in-process database and on Snowflake, before and after.

## Tier and landing

Tier 2 for the lowering, the layout and the library; each step its own PR, frozen when its audit starts, audited at
its tier (`core/`: xhigh at most, less for a mechanical step). The spikes are scratch branches, never merged. The
order, the spikes and what each decides are in `docs/records/ts-lean-finish-2026-12-13/CLOSE-PLAN.md`. This page lands
on the user's word, with that plan.
