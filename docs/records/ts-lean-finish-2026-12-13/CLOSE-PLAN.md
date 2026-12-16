# The plan to close the lean #TS SQL program (2026-12-15)

**Status:** signed off with its design (`docs/designs/2026-12-15-ts-lean-sql-three-homes.md`) by the user, 2026-12-15:
"Let's go". Started the same day. It replaces the rest of the burndown's steps (`BURNDOWN.md`: C4, what is left of
C5, and C6's place in the order).

The user, 2026-12-15: "Write it up, with spikes if we need more homework instead of guessing".

## Where the program stands

- **Merged:** C1 (#285), C2 (#289), C3 (#291). **Open:** #292 (C5's ramp check; its audit failed), #290 (the window
  filter; parked on its function-call corner). **Never done:** C4 (masks below the windows, macd C computed twice).
- **C5's four document fixes, none merged.** The calendar windows in one frame were measured as a probe and are a
  finding: spec-15 2.87 s to 2.33 s, spec-01 0.82 s to 1.03 s in two runs, and 26 library functions copied, past the
  tile's budget. The ramp's check is #292. spec-16's windows on its one answered date and spec-15's lines lined up by
  one union are follow-ups on the user's word, 2026-12-14: "Follow-up after TS (Recommended)", answering "spec-16
  [...] and spec-15 [...] each need the #TS translator, about 2,000 lines, to compile a shape differently. [...] Do
  them inside this program, or close TS first and run them as a follow-up?". spec-02's check across its copies is
  C2's finding. So the burndown's C5 row is not done as written, and this plan does not do it.
- **The cut of 2026-12-15** (`cut-2026-12-15.tsv`; Snowflake's compile, best of 5, aa95a5e1fd beside 1e63cd95f2):
  the gallery 71.0 s to 53.5 s (−25%; its 34 statements over 0.5 s, 53.2 s to 37.2 s), the documents 26.2 s to
  25.8 s, the island 4.66 s to 4.22 s. Today 56 statements are over 0.3 s and hold 68.4 s of the 83.6 s.
- **The burndown's 16 rows**, today against the hand versions of 2026-12-13 (target: twice the hand version):

  | statement | at the start | today | hand | floor | today / hand |
  |---|---|---|---|---|---|
  | reversion B | 4.83 | 2.95 | 2.40 | 1.28 | 1.2, met |
  | reversion C | 1.57 | 1.54 | 1.25 | 0.56 | 1.2, met |
  | sharpe A, B, C | about 1.2 | about 1.1 | 3.1 to 3.4 | 2.2 | lite is faster |
  | spec-13 | 7.97 | 7.66 | 6.53 | 6.30 | 1.2, met |
  | guide-13 | 4.54 | 4.66 | 2.73 | 2.83 | 1.7, met |
  | basket B | 2.19 | 2.18 | 0.40 | 0.26 | 5.4 |
  | lead_lag B | 3.65 | 1.92 | 0.37 | 0.33 | 5.2 |
  | basket A | 0.80 | 0.71 | 0.14 | 0.09 | 5.1 |
  | lead_lag A | 3.63 | 1.83 | 0.43 | 0.35 | 4.3 |
  | macd C | 1.75 | 2.04 | 0.59 | 0.38 | 3.5, slower |
  | regression B | 3.38 | 1.09 | 0.36 | 0.32 | 3.0 |
  | correlation A | 1.90 | 1.04 | 0.37 | 0.30 | 2.8 |
  | regression A | 1.13 | 0.77 | 0.29 | 0.23 | 2.6 |
  | macd B | 1.16 | 1.17 | 0.53 | 0.39 | 2.2 |
  | spec-15 | 3.13 | 3.27 | 0.38 | 0.30 | 8.6 (a follow-up: the user's word above) |
  | spec-16 | 3.02 | 2.84 | 1.05 | 0.73 | 2.7 (a follow-up: the user's word above) |

- **Slower than at the start**, re-timed at best of 10 (so not the cut file's figures, which are its first pass at
  best of 5): macd C 1.64 s to 1.82 s; spec-02 0.14 s to 0.25 s (accepted with C2).
  Four more of the first pass were noise.
- **Taken apart by hand, 2026-12-15** (today's SQL edited one change at a time, best of 7; the files were scratch):

  | lead_lag B | compile |   | basket B | compile |
  |---|---|---|---|---|
  | today | 2.06 s (1.93 s in the first run) |   | today | 2.33 s |
  | the top's line check out (first run) | 1.52 s |   | what its windows read, named below them | 2.56 s |
  | the answer's filter on existing columns (first run) | 1.41 s |   | the answer's filter on existing columns | 2.31 s |
  | what the windows read, named below them | 1.14 s |   | both | 2.30 s |
  | check, ramp and filter rewritten; windows as today | 1.05 s |   | no answer's filter at all (timing only) | 0.95 s |
  | all of it, each window written once | 0.58 s |   | by hand (it argues the value is never NULL) | 0.40 s |
  | by hand | 0.37 s |   | | |

## The spikes: what is not known, and how each is found out

A spike answers one question. It runs in the scratchpad or on a scratch branch that is never merged, changes no test,
and ends with its finding written under "Findings" below. Nothing is built on a question a spike has not answered.

| # | the question | the method | box | what it decides |
|---|---|---|---|---|
| A | What is each of the three rules worth on the 56 statements over 0.3 s, and which statements does none of them reach? | An ablation script on today's SQL, timing only (scratch, as the burndown's was; it is put beside `sf_bench.py` with this spike's finding): every check out; the answer's filter out; both. With spike B's capture for rule 1. One table: per statement, today, hand, and the seconds each rule takes off | half a day | A rule worth under 2 s over the set is not built. The statements no rule reaches are listed with what they need |
| B | Which code copies an expression into every window that reads it, and does the rule written there reach the hand edit's shape? | Print lead_lag B's SQL after the lowering and after each rewrite of the dialect (debug lines, never committed): the first stage where `pa` and `pb` stop being columns is the place. A capture of 2026-12-11 with `SelectLayers` off already had the copies, so it is likely before it. Then the rule as a prototype there: all 245 statements captured, answers compared on DuckDB, timed on Snowflake; `ts_island_test` on H2 for its planner's heap | a day | Rule 1 is built if the changed statements are faster in total, none slower, and no SQL-size pin has to rise. If two places copy, that comes to the user |
| C | Which of the library's 59 calls of `lines::once` is a line's first check and which checks a line already checked below, and does leaving out the second keep every refusal? | Classify the 59 calls. On a scratch branch, leave the second checks out; run every refusal test (`ts_island_test`, `ts_adversarial_test`, `ts_gsquant_parity_test`) and a duplicate date through each checked word, on every in-process database and Snowflake; time it. The known hazard: #292's first build lost a refusal on DuckDB | a day | Rule 2 is built only if every refusal holds with no new mechanism and spike A's seconds are there. Otherwise it is a finding, and #292 is closed |
| D | On the statements where the answer's filter costs most (basket B: 1.35 s of 2.30 s), which part of it costs, and do existing columns or the types remove it? | Today's SQL edited one conjunct at a time, timed. Then a probe print of the type-checker's multiplicity for those values: does it already know the value is never empty? | half a day | The half that reads existing columns is built in `NotNullColumns` if spike A's set is faster. The half that reads the types gets a short design of its own if the types do prove it; otherwise a finding |
| E | What does each of the six passes work out for itself, and how much does one shared set of facts replace? | Read the six passes (about 3,200 lines). One table: per pass, the facts it derives (a column's definition, never NULL, sign, unique, is a check) and its lines | half a day | If the shared facts fit one PR that changes no SQL, it is step 1.3. Otherwise the list and the helpers land alone and the facts are a named follow-up |
| F | Which merge made macd C slower? | Time macd C from the captures kept at C1, C2 and C3, side by side | an hour | Its fix is placed (rule 2, or its check left where it was), or it is recorded as accepted by the user |

## The steps

**On sign-off**, two things start together: the spikes (they need Snowflake) and the steps of phase 1 that wait on no
spike (they need none).

### Phase 1: simpler code, the same SQL

Each step is one PR that only moves code. Its proof: the #TS statements captured before and after are the same byte
for byte (the gallery's 432 files, the documents' and island's 60), and CI's SQL-size pins and goldens do not move.

| # | step | waits on |
|---|---|---|
| 1.1 | **One copy of each shared helper.** The helpers that split a condition into its ANDs and those that take off a grouping, each to one home, used by the lowering and the dialects (every copy, the ones outside this program's code too: a shared helper is one only if every reader uses it); `SelectLayers`' pasted blocks to one | nothing |
| 1.2 | **The simplify rules as one ordered list.** The nested call at the end of `Lowerer` becomes a list, each rule with the reason for its place; the three sites that chain the CASE folds call one function; the root check's second judgment (`NullGuards.leanAll`, keyed on a square root) joins `NonNegative`'s rule | nothing |
| 1.3 | **One set of facts.** One way to follow a column to its definition (`Definitions`; three today, capped at 32 and 64 levels), one set of sign and zero tests (three today), read by every rule | spike E |
| 1.4 | **The library, each thing once.** The 55 copies of the line check to one helper; the 21 steps C2 left that do nothing, out; Sharpe's condition tree once (it is written twice, not quite the same); periods a year and the annualized return once (3 and 4 copies); the block size of `ewmaClosed` named once, with its reason restored. A change here that moves any SQL is taken out and measured as a rule, or left | nothing |
| 1.5 | **Small corrections.** Notes about how the work went, out of the code's comments; `safeDivisor`'s comment made true; `Overloads.declaresATable` decided by the function's type, not its name, if the type-checker has it (else a named follow-up) | nothing |

### Checkpoint: the spikes' table, to the user

One message: spike A's table, each spike's finding, and which of the rules below are built. The design is amended
there if a spike contradicts it. No rule is built before this.

### Phase 2: the rules, each only as its spike allows

Each is one PR. Its proof: the same answers (the gallery row by row on DuckDB, the #TS suites, `run-cloud`); every
statement whose SQL changed timed against main on Snowflake, best of 5, faster in total and none slower beyond the
noise; the SQL-size pins only go down.

| # | step | its spike |
|---|---|---|
| 2.1 | **A window reads columns** (C2's second change, finished; C4's masks) | B |
| 2.2 | **The answer's filter, one policy**: it reads existing columns; `KnownConditions`' and `NotNullColumns`' opposite policies become one; the pass's flags and its GREATEST case are kept only where measured | D |
| 2.3 | **A line checked once**; then `SelectLayers`' case for a top's check is deleted if no statement takes it | C, F |

### Phase 3: closing

| # | step |
|---|---|
| 3.1 | #292 closed (replaced by 2.3, or a finding). #290 finished, on the user's decision about its function-call corner |
| 3.2 | **C6, the size guard**: the gallery's and documents' statements added to `//core:lean_sql_baseline_test`, shrink-only |
| 3.3 | **The final measurement**: all 245 statements, best of 5, against `baseline-main-aa95a5e1fd.tsv` and `cut-2026-12-15.tsv`; the burndown's rows, each at its target or with its reason; the closing record |

## What each finding of the quality reviews becomes

The three reviews of 2026-12-14 (the dialect and core, the lowering, the library) found no rule broken and this debt:

| finding | where it goes |
|---|---|
| `SelectLayers.checkedWhereItsReadsAre` passes a QUALIFY through the WHERE with a flag | 2.3 deletes it; if rule 2 is not built, 1.1 passes the conditions as an argument |
| the helpers copied, `laidOut`'s pasted blocks | 1.1 |
| the nested call of passes; the CASE folds chained by hand at three sites | 1.2 |
| `NullGuards.leanAll` keyed on a square root | 1.2 |
| three sets of sign and zero tests; three ways to follow a column | 1.3 |
| the two opposite `IS NOT NULL` policies; `NotNullColumns`' flags; its GREATEST case | 2.2 |
| names told apart by a text prefix (`"cte "`); `SubselectPrune`'s mutable bag of references | 1.3 if the facts carry them; else follow-ups |
| the library's nine: the no-op steps, Sharpe's tree, the 55 copies, the copied bodies, `ewmaClosed`'s block size, the repeated Bollinger guard, the comments cut for the tile's budget | 1.4 |
| `rows::rooted` raises by taking a square root; `ewmaRecursive` is shipped and only tests call it | looked at in 1.4; either changes the product's text or SQL, so each comes to the user with its measurement |
| notes about the process in comments; `safeDivisor`'s comment; `Overloads.declaresATable` by name | 1.5 |
| ClickHouse's recursion depth written as 100000000; Cypher's division and logarithm checks that read their operand twice (#268) | follow-ups |

## Follow-ups: recorded, not done in this program

- The library's shapes, each with its hand version: the basket read by four scans and a join to itself (basket A
  and B), macd C's line computed twice and joined, spec-15's lines lined up by a union and a join each, spec-16's
  windows computed on every date for one answered date.
- spec-02's check in the three copies of each line (C2's finding).
- Reading DuckDB's catalog keys in its five readers (C3's finding).
- The shared facts, if spike E finds them too large for one PR; the answer's filter decided by the types, if spike D
  finds the types do not already say it.
- The refusal made the same on every database (a check statement of its own in the plan; C2's design names it).

## Findings

(Each spike's result is written here when it ends.)
