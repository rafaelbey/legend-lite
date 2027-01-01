# The serving path, end to end: the plan of work and its status board (2026-12-14)

**Start here.** The design is `docs/designs/2026-12-14-serving-path-end-to-end.md` (signed off by the user,
2026-12-15; read it first). This file and that page revise the drafts of the same names in PR #276 (at `afa48d66`),
on the user's word of 2026-12-14 ("Yes draft revised design and plan"); section 4 says which questions are ruled
and which are open, and section 2a where the work stands. The first plan,
`docs/records/serving-path-2026-12-11/PLAN.md`, stays the record of what the user said (its section 3), the research
and its numbers (its section 6, with `HOMEWORK.md` and `results/` beside it) and the decisions ruled (its section 9,
D1 to D39); its steps and progress table are replaced by this file. This file holds four things only: how the work
is done, the status board, the phases, and the questions open for the user. History goes to the log at the end, one
line a PR. "In #276" marks what is on that PR's branch and not yet on `main`: D27 to D39 among them (on `main` the
first plan's section 9 ends at D26), which reach `main` with the stack's PRs (#298 to #311).

## 1. How the work is done

1. **A phase starts only when what it rests on has landed** and the decisions it needs are ruled (the design's
   order).
2. **A decision is asked before the work it justifies,** and a working recommendation never passes a gate that is
   the user's.
3. **"Done" is proven, not built.** A piece is done when each proof the design names for it is shown by a named test
   or measurement passing in CI, an audit has passed on it, and its row below says so with the evidence, changed in
   the same PR.
4. **Each step: its proof list first,** then the code, then the proof run. A test that would not fail without the
   change does not count.
5. **A PR is one layer, or a slice of one:** small enough that one audit reads all of it. The audit's effort follows
   the PR's size, xhigh at most.
6. **A wait is written once:** through exec's one wait, which takes the run's control. A new blocking call anywhere
   else fails the guard (phase 2).
7. **What exec owns is shown on every database it runs on,** Snowflake, Databricks and BigQuery among them: on the
   cloud lanes, `run-cloud` once on the PR and the nightly after.
8. **Read each CI round whole,** group its failures by cause, fix the causes together, push once.
9. **No emulator, no guard appeasement:** a test that needs a seam gets the seam designed; a failing guard is fixed
   at its cause or brought to the user.
10. **This file stays short.** A row of the board is a line; a finding goes in the log, never in a row's prose.

## 2. The status board

As of `42690b86fc` (#276's code head, CI red), read for what each piece would be once phase 0 takes step 8 out (the
content of `7a53fb6c04`, CI green, plus `main`). Rows 1 to 10 are carried from the draft in #276 with this
revision's corrections (the audits' effort; what was never run on a cloud database); 0.2 checks every cell. "Audit"
names the last audit that judged the piece, its verdict and its effort.

| # | Piece | Layer | Built | Proof shown | Audit | Open | Debts and departures |
|---|---|---|---|---|---|---|---|
| 1 | Step 0: the routes on core's contract | L1 | `main` (#266) | yes: CI | passed (xhigh) | | |
| 2 | Steps 1 and 2: Jetty behind the wall, the limits | L1, L2 | #276 | CI green | passed at `8bd64d007f` (medium) | | |
| 3 | Step 3: deadline and cancel, both doors, MongoDB | L3 | #276 | CI green; on no cloud database | passed at `8bd64d007f` (medium) | ruled: V10 | a MongoDB command in flight is not cancelled (D33, ruled) |
| 4 | Step 4: cursors | L4 | #276: MariaDB, PostgreSQL, H2 | CI green; Snowflake, Databricks and BigQuery not run | passed at `8bd64d007f` (medium) | ruled: V10 | DuckDB reads a whole answer until phase 6 (D28) |
| 5 | Step 6: a kept DuckDB file, the query timeout, idle close, cap, "busy", memory share and spill | L5, L2 | #276 | CI green at `7a53fb6c04` | none passed: the five after `8bd64d007f` failed | V5, V7 | reworked in phase 3 before its next audit; the threads' budget not built (V5) |
| 6 | The pool for server databases | L5 | #276 (`42c85cce33`) | CI green at `7a53fb6c04` | none passed | | its key has no identity (phase 3) |
| 7 | The keep-alive | L1 | #276 (`b14381a6b1`) | CI green at `7a53fb6c04` | none passed | V6 | |
| 8 | Step 7: Arrow's answer says whether it is whole | L6 | #276 (`2b05fbe9e5`) | CI green at `7a53fb6c04` | none passed | | |
| 9 | Step 5 and step 7's JSON half | L6 | step 5: PR #262 (the contributor's; #259 closed as superseded), landed by #623, which carries its commits; step 7's JSON half: built 2026-12-25 on #623 (a failed answer's status; a whole answer ends with its own brace and carries none) | CI green on #262 at `d9ab8a7c61`, before the merge; on `9ab80a2fa1` and `36c121942b` red in one job, TeaVM out of its 2 GB heap building `//wasm:engine_planner` (not from the change, as far as round 3 showed), so four shards did not run; `main`'s 3 GB (#342) merged in 2026-12-20, green on `42d10def44` and, on the third merge, on `5a8de926fa` and `b2a26a902c`; on the commits after it, pending | rounds 3 (xhigh, `9ab80a2fa1`) and 4 (low, its fixes, `36c121942b`) passed, and a second look (medium, the third merge's one conflict and a fix after it, `b2a26a902c`) passed; rounds 1 and 2 failed (2026-12-14, 2026-12-15), their findings answered; #623's one review passed (medium, `a1b019f38d`, no finding) | nothing: step 5 accepted as built, its guard rows and pins as listed (2026-12-24, on #262) | its departures and questions: the PR and its gates log entry |
| 10 | Sight: a line a request, counters | L7 | the line (D5); counters not checked | to show in phase 1 | | | |
| 11 | The database contract | L4 | not written | | | its page (phase 2) | `DatabaseConnector` and `Sessions.Session` are JDBC at the root today |
| 12 | The one wait and its guard | L5 | `exec/Turn`, for one case | | | | the keeper's files, lender and pool and the catalog each wait in a loop of their own |
| 13 | T: the tests' contract | T | not built | | | its page (phase 2) | 328 of 456 places hand the product a JDBC connection |
| 14 | The one batch | L4, L6 | not built | | | V9 | today's holds an object a cell for text, decimals, dates and timestamps |
| 15 | DuckDB through its C library | L4 | #276's step 8, to leave it (phase 0) | CI red at `42690b86fc` | failed at `34e784bb9d` (xhigh) | ruled: V8 (go) | to keep: the binding's C calls, the sessions, the shipping. To redo: the decode (a list of objects a row), the two sets of classes over one binding. To drop: the tests' JDBC emulator |
| 16 | The measures on the cloud databases | L3, L4, L7 | exec runs on them each night, on the host's sessions | a run's stop and the read: not run | | ruled: V10 | |

## 2a. Where the work stands (2026-12-15, before the first layer lands)

Built as a stack of draft PRs through phase 7, on the user's word of 2026-12-15 ("enough writing, we have to do the
actual real work"; "We can do audits of the work at end of large milestones"): rule 1 of section 1 gave way to it.
Each PR is green in CI; the audits run now, and the stack lands a layer at a time (V3). A PR's landing is one line of
the log.

| Phase | PR | What it holds | Open |
|---|---|---|---|
| 0 | #296, not for merging | the reset tree: #276 without step 8, on `main` | closed once the stack has landed |
| 1, layers 1 and 2 | #298, #300 | steps 1 to 4 (rows 2 to 4), the query timeout, Arrow's ending (row 8), the keep-alive (row 7) | |
| 1.2, 1.3 | none yet | sight's counters (row 10); the proofs on the cloud databases (row 16) | owed after the stack lands |
| 2.2 | #305 | the one wait and its guard (row 12) | |
| 2.1 | none | the page of the database contract and T (rows 11, 13): not written, by the user's ruling (4b) | |
| 3 | #311 | one keeper and three policies; the pool, its key with the identity (rows 5, 6); "busy" at lite's own door alone | |
| 4 | #314 | the tests hold a product session; JDBC only in the guard's named lists (row 13) | exec's record of a run (F6) |
| 5 | #315 | the one batch, the only typed read (row 14); JSON, TDS JSON and CSV still read cells | their typed reads, after #262 |
| 6 | #316 | DuckDB through its C library, its vectors read directly (row 15) | what the C read refuses (4b's last paragraph); the warehouse (F10) |
| 7 | #317 | lists, structs, maps and Variants read whole (`docs/designs/2026-12-15-nested-columns-whole.md`, in #317) | |

## 3. The phases

Written before the work and kept as written. Where a phase's text and sections 2a and 4b differ, 2a and 4b hold:
phase 1 is two PRs, not 1.1's four; the page of 2.1 is not written, so "the page signed" is no condition of phase 2
and rows 11 and 13 of the board wait on no page; V5 and V7 are ruled without 3.0's spike (0.5, 3.0); and DuckDB's
chunk is read from its vectors, not from its Arrow export (5.1, 6.2: the design's amended section).

### Phase 0. Reset, ground truth and the decisions (no new product code)

- **0.1 Step 8 leaves #276** by revert commits, history kept, newest first: `42690b86fc`, `d03cb1c812`,
  `da43f8cb6e`, `159b9351e0`, `9a9e722b92`, `54dcf49111`, `f669d83103`, `2a9d0d19fd`, `138ced1184`, `1f0288f05f`; the
  merges of `main` stay, and so does step 8a's record (`c66116f0a9`). `42690b86fc` names step 8 as built, phase 6's
  starting point. The uncommitted fixes of #276's last CI round (they fix the tests' emulator) are dropped. Proof:
  `git diff 7a53fb6c04` shows only what `main` changed; CI green.
- **0.2 The board checked:** every cell above read against its source (the test, the CI run, the audit's record) and
  corrected here.
- **0.3 Each built piece reviewed against its proof,** rows 2 to 8 and 10 in order: for each, the design's proof
  bullets, the test that shows each, run; what is missing becomes phase 1's or phase 3's list, one log line a piece.
- **0.4 The stack cut.** Six branches from the reset tree, by layer, each built on the one before: (a) the
  transport, admission and the keep-alive (rows 2 and 7); (b) the run's control on both doors, MongoDB's and the
  query timeout (row 3); (c) the cursors (row 4); (d) Arrow's ending (row 8); (e) keeping: the kept file, the idle
  close, the cap, "busy" (row 5); (f) the pool (row 6). Nothing is rewritten in the cut. Proof: each branch builds
  and passes its layer's tests; the sixth's tree is the reset tree exactly (`git diff` empty).
- **0.5 The user's answers** to section 4: V3, V8, V10, V11 and V9 given (2026-12-15); V1, V2 and V9's
  widening before phase 0 ends; V4 and V6 with phase 1; V5 and V7 at phase 3.

### Phase 1. What is built and small, a PR each

- **1.1 (a) to (d), in order,** each: what 0.3 found missing, with its test; an audit at the effort its size needs;
  landed (V3). Until (e) lands with the kept file, `--max-queries`' default stays `main`'s (D4 moves it with D27).
- **1.2 Sight:** the counters of refusals, cancels and "busy", each shown by a test; the line a request as built.
- **1.3 The cloud databases,** on the cloud lanes, the runs and their numbers in `HOMEWORK.md`: a run stopped by its
  control is stopped at Snowflake, Databricks and BigQuery (read from the database's own record of the query; the
  time it took reported, its bound set from the runs); each driver's read, whole or a cursor, with the process's
  memory, and each connector's `fetchRows` set from its run.
- **1.4** The decision it needs: V6.
- **1.5** The first plan's text corrected where it says something false ("the product opens no connection that
  carries a credential ... no cloud database is on this path today": a host's sessions are, each night), and its
  header pointing here.
- **Done:** rows 2 to 4, 7, 8, 10 and 16 done with their evidence; each PR green, its audit passed. Stated, not
  hidden: DuckDB answers are read whole and speed does not move until phases 5 and 6; D27's failure stays on `main`
  until phase 3.

### Phase 2. The contracts written, and the one wait (beside phase 1)

- **2.1 One page for the user's sign-off:** the database contract and T together (the design's paragraph on each): the
  session with no JDBC type; a host's session and a product's; the identity in a database's key; a read that hands
  on batches and reports a late failure; the stop; the fixture call; exec's record of a run handed in by a test; the
  JDBC implementation's named list; the two guards.
- **2.2 The one wait:** the class, with its four endings; every wait of (e) and (f) moved onto it on their branches;
  the guard that no other class of exec, the server or the transport calls a blocking primitive, its list exact.
- **Done:** the page signed; the guard on; #276's tests of a stopped wait pass on the one wait; an audit passed.

### Phase 3. Keeping, on the contract

- **3.0 A spike, a day at most, before V5 and V7 are ruled:** one DuckDB engine holding every kept in-memory
  database (`ATTACH`; D12 named it and it was never run). If it holds, each engine's threads and the cap of 64 are
  no longer questions. Its known risk: a setting that is the engine's and not the session's (a repeatable run's
  `SET threads TO 1`). Its program and result in `HOMEWORK.md`; built only on the user's word.
- **3.1 (e) reworked and landed:** `Keeper.java` as one class for what is shared (the idle close, the cap, the
  sweep) and a policy a kind (an in-memory database lent, a file's sessions beside its holder). With it
  `--max-queries`' default moves to the processors (D4).
- **3.2 (f) reworked and landed:** the pool as the third policy, its key the URL, the setup and the identity; the
  pool's page amended to say so, on the user's word.
- **3.3** The decisions it needs: V5, V7.
- **Done:** rows 5, 6 and 12 done: the first design's proofs for kept databases, the pool page's ten cases, a
  connection of one identity never lent to another; no blocking call outside the one wait; each PR's audit passed.

### Phase 4. T, the tests' contract (on JDBC; beside phases 3 and 5)

- **4.1** The root: a test backend gives a product session (`TestBackend.openSession()` exists today as a default
  over JDBC); `TestSessions`, `SessionSource.Fresh` and `Sessions.Opener` take sessions, not connections. A cloud
  backend opens its session on the host's credential and hands it over, as now, as a session.
- **4.2** The count: the places that hand the product a JDBC connection, pinned at what it is (328 at
  `98570429ad`), a guard that only lets it fall.
- **4.3** The helpers moved, a PR each or a few (`Lean`, `Program`, `PlanCases`, `EdgeProgram`, `PctBackend`,
  `MinimalCorpus`, `LaneFloor`, `ChannelB`), then the sites that remain; the 33 or more that seed fixture SQL on the
  product's connection move to the fixture call.
- **4.4** The 21 sites that test JDBC sorted: transactions as statements (`STEP8A_INVENTORY.md`'s items 5 to 7 and
  9 to 11), recorders on exec's record of the run (2 to 4 and 8), the decoder's and the catalog's own tests kept as
  the JDBC implementation's (1 and 12).
- **Done:** every test's answer unchanged (CI green; the PCT and corpus rosters unmoved); the count at 0 and its
  guard on; an audit passed.

### Phase 5. The one batch (beside phases 3 and 4)

- **5.1** A spike: the batch's columns (the scalar kinds in Arrow's layout, validity, the object column that stays
  for a structure and a tagged cell), filled from JDBC and from a DuckDB chunk's Arrow export, its cost on the
  scorecard; its program and numbers in `HOMEWORK.md`.
- **5.2** `Statements` hands on batches: JDBC fills columns as it reads each row, MongoDB's the same; exec's other
  readers (a keyed plan's keys, a program's rows) read batches.
- **5.3** The writers read columns: `ArrowWriter` frames them, converting where a column's width or unit is not the
  answer's (V9); JSON, TDS JSON and CSV by typed reads (JSON once #259 has landed).
- **5.4** The reader a row at a time deleted (`Statements.Cells`, `Batcher`'s row): no second road kept.
- **Done:** every answer unchanged but a timestamp's unit in Arrow (V9); the allocation rows fall and their pins move
  down; speed reported against the floor on DuckDB and on one server database; an audit passed.

### Phase 6. DuckDB through its C library, beneath the contract

- **6.1** `//duckdb`, one binding and one set of classes over it: the warehouse on core's, or core on the
  warehouse's, not both; one DuckDB version for both (today the warehouse's 1.5.5.1 and core's 1.5.6.0);
  `AuthenticatedUser` stays in the warehouse (D17).
- **6.2** DuckDB's sessions on the binding: a streamed read whose last fetch asks for the error, cancel by
  interrupt, transactions, loads, kept files; a chunk into phase 5's batch as Arrow (`duckdb_data_chunk_to_arrow`),
  a type Arrow's format does not carry read by DuckDB's own (HUGEINT, UHUGEINT, TIMETZ: `HOMEWORK.md` 25, in #276).
  The test backend for DuckDB opens its sessions on the binding: by T, no test changes.
- **6.3** The library shipped beside the server's jar (D18), given only to the targets that reach DuckDB.
- **6.4** DuckDB's JDBC driver leaves the product, with a guard.
- **Start from** `42690b86fc`: the binding's C calls, the sessions and the shipping; not its decode to cells, and
  not the tests' emulator.
- **Done:** the design's phase 6 proofs; an audit passed.

### Beside the phases: the formats and their endings

JSON, legend-engine's TDS JSON and CSV (D11) streamed, and their answers' endings, after PR #259 lands (ruled: wait
for it), on phase 1's L6; their typed reads of a column come with phase 5.

## 4. Questions for the user, each with a recommendation

V1 to V7 keep the numbers of the draft in #276; V8 to V11 are this revision's.

- **V1. This design as the serving path's design of record. Ruled, the user, 2026-12-15: "Sign off yes".** The first
  design's goals and rulings are kept. By the same word, the first design's header and the row of
  `docs/decisions/standing-documents.md` point to it.
- **V2. Step 8 out of #276, kept at `42690b86fc` as phase 6's start. Ruled, the user, 2026-12-15: "Revert whatever
  we need but we will then do duck c API at the end right?".** Done on the reset tree (#296); #276 itself is another
  session's PR and was not touched.
- **V3. How the work lands. Ruled, the user, 2026-12-15: "Stacked landing layer by layer".** A stack of PRs, a layer
  each (0.4), each landing on `main` when it is green and its audit has passed. It replaces their word of 2026-12-13
  ("one single stacked PR"). Why: no xhigh audit of #276 has passed in five, and a layer is what one audit can read.
  Not chosen: the same stack landing on #276's branch, reaching `main` once, whole; #276 whole as phase 1 (the
  draft's recommendation).
- **V4. Phase 1 lands with DuckDB answers read whole** (memory grows with a DuckDB answer) and speed unmoved, until
  phases 5 and 6. *Recommend yes:* it is `main`'s behaviour today. **Ruled as recommended** (section 4b).
- **V5. Each DuckDB engine keeps the database's own threads** (`results/28-engine-budget`, in #276: a heavy query
  1.4 to 3.4 times faster on 4 threads than on 1; 64 idle engines' extra threads cost 33 MB), amending the first
  design's "a budget of threads". *Recommend yes as measured, asked at phase 3, after 3.0's spike.* **Ruled as
  recommended, without the spike** (section 4b).
- **V6. The keep-alive at 75 s and the write stall at 20 s** (built as proposed). *Recommend as built.* **Ruled as
  recommended** (section 4b).
- **V7. At most 64 kept in-memory databases at once** (D12's cap, built, its number not ruled). *Recommend as built,
  asked at phase 3 after 3.0's spike, and reported by row 10's counters so a real log can move it.* **Ruled as
  recommended, without the spike** (section 4b).
- **V8. D16: DuckDB through its C library. Ruled, the user, 2026-12-15: "Duckdb C go".** Asked now and not at phase
  6, since phase 4's move of the tests is for its sake. Why: the target the user ruled (D24: one request within 2
  times DuckDB's own export) cannot be met through JDBC: the raw JDBC read alone is 432 to 593 ms against the floor's
  64 to 87 ms (`HOMEWORK.md` 13). The spike says it works (`HOMEWORK.md` 25, in #276: a read about five times faster
  than JDBC's with every cell decoded, a late failure reported, a stop within a millisecond). Still to be shown, in
  phase 6: PCT, the corpus and core's tests unchanged through the binding (#276's CI failed before they answered).
- **V9. The timestamp (D20) and the batch (the ruling of 2026-10-26),** asked now, since they decide the batch's
  shape (phase 5). **All three ruled, the user, 2026-12-15,** and the widening beside (i).
  - **(i) The timestamp. Ruled: the answer's unit is the column's own, as the database answers it.** An Arrow answer
    writes every DateTime column as `timestamp[ns, UTC]` today, a cell at a time (`ArrowWriter.TimestampNanos`), and
    refuses an instant outside 1678 to 2261. DuckDB's own export gives a `TIMESTAMP` column in microseconds and a
    `TIMESTAMP_NS` column in nanoseconds (`HOMEWORK.md` 25, in #276). The user, 2026-12-15, proposing it: "why can't we
    return the defined column - like micro if defined or nano if nano?"; and once it was put to them with its cost, and
    with no new type in a store: "Okay". So: `timestamp[us, UTC]` for a microsecond column and `timestamp[ns, UTC]` for
    a nanosecond one. Why:
    - it ends a refusal: a milestoned table's 9999-12-31 is outside what nanoseconds hold, so an Arrow answer of it
      is refused today. The SQL met the same wall and left `TIMESTAMP_NS` for `TIMESTAMP` on 2026-11-09
      (`sql/dialect/DuckDb.java`, `parameterType`);
    - nothing is converted: no arithmetic in Java, no statement grows, no digit cut (S181);
    - the warehouse's server answers so already (`duck/ArrowStreams`), legend-engine's Arrow gives a `TIMESTAMP` as
      `timestamp[us, UTC]` (S125), and the Arrow plan of 2026-12-06 recommended it (its decision 5, never ruled).

    What it costs: an answer moves, once, and only in Arrow (a microsecond column's field, from ns to us; JSON, TDS JSON
    and CSV keep their text); S125's row is ruled with it, and the tests that read the unit move, brought to the user
    with the PR. The unit then follows the column, so the same query can answer microseconds on one database and
    nanoseconds on another, and a client that joins two answers casts. Where a JDBC database's unit is read from (the
    driver's metadata, or a fact its dialect states) is settled in 5.1. Not chosen: the writer multiplying by 1,000 (no
    answer moves, and the refusal stays); a cast in the SQL (every such statement grows, and DuckDB's cast to
    `TIMESTAMP_NS` refuses 9999-12-31 itself). No new type is needed in a store (the user's question, 2026-12-15): a
    store declares `TIMESTAMP` or `TIMESTAMP_NS` already (lite's own extension of the grammar, 2026-10-17; a database
    that keeps microseconds refuses it by name), and the plan's column carries the declared type to exec
    (`ExecutionPlan.Column.store`). The unit is still taken from what the database answers, never from the declaration:
    a computed column has none (the plan's SQL type has one `TIMESTAMP` kind, and which unit an expression answers is
    the database's own), and a table lite did not create is declared `TIMESTAMP` whichever of DuckDB's four it is
    (`sql/dialect/DuckDb.java`, the catalog's types). **The widening. Ruled, the user, 2026-12-15: "Int width widen",
    (a) below.** A column narrower than the answer's type (a 32-bit integer for Pure's Integer, which the answer gives
    as `int64`). (a) The writer widens it, a whole column at a time: no answer moves. (b) It is answered at its own
    width, as a timestamp is at its own unit: nothing is converted, and the field of every integer column narrower than
    64 bits moves. *Recommend (a):* a unit ended a refusal and kept a digit; a width gives a client nothing but a
    smaller answer, and (b) moves far more answers. (a) is read as how a value is written, never what it is (tenet 2 of
    the six); the first plan's old reading held it against that tenet and `WriterCarriageGuardTest`, so it is the user's
    to rule.
  - **(ii) The batch's layout. Ruled: one layout, Arrow's, which JDBC fills too, decided by 5.1's spike.** The
    ruling of 2026-10-26 (`docs/RESULT_BOUNDARY_PROGRAM_2026_10_26.md`, section 2) chose "one typed Java array per
    column" over Arrow's layout in core, "for one decisive reason: in core there is no Arrow-native source to pass
    through", and said what follows if one comes: "an Arrow-backed batch implements the same accessor and no writer
    changes". V8's go brings that source. One layout is one read to build and one path in `ArrowWriter`. Its cost
    is the ruling's own objection: a JDBC answer written as text goes from the driver's object to a column to text
    (a decimal, a timestamp). 5.1 measures that cost and shows no answer moves but (i)'s; if either fails, the
    ruling's own way: today's batch for JDBC and an Arrow-backed one beside it for DuckDB. What makes one layout
    worth the spike: a declared column's cells already share their scale and their nine subsecond digits
    (`exec/JdbcDecode`), and a cell that carries its own (a bare Decimal, a written temporal) stays as it is today,
    as `ArrowWriter` already writes it as text.
  - **(iii) The read of a whole column. Ruled: yes.** The ruling's accessor is "column count, row count, is-null, a
    typed read per cell", so that "no writer knows the representation"; today's is `Batch.get(row, column)`, an
    object a cell. A writer that frames a column as it is must be handed the column: the accessor gains a read of a
    whole column, read-only, beside the read of a cell (which stays, for the judges and the tests). Without it
    every text, decimal and timestamp cell of a DuckDB column is a Java object again, the cost the baseline says
    D24 cannot carry (lite's own work a row at a time is four times the floor). `WriterCarriageGuardTest` still
    holds every writer to deciding nothing.
- **V10. The measures shown on the cloud databases, in this work** (1.3). **Ruled, the user, 2026-12-15: "Proof on
  cloud yes".** A run's stop and each driver's read on Snowflake, Databricks and BigQuery, `run-cloud` once on each
  PR that needs it; the cost is warehouse time for a handful of tests.
- **V11. The product opening a declared connection that carries a credential. Ruled, the user, 2026-12-15: "Prod
  creds next okay".** Read here as: a design of its own, the next after this one, not a phase of it. Today only a
  host opens one, and a runtime on Snowflake sent to `query/run` is refused by name. A server that opens a warehouse
  on its own credential for any client that reaches it needs TLS and authentication first, which the serving path
  leaves out. This plan makes room for it (the identity in a database's key, phase 3).

## 4a. After this plan: the follow-ups, named

The user, 2026-12-15: "Let's make sure we have real follow ups for Auth / Connection pooling for servers that
support / Graph/m2m as typed". None is a phase of this plan. Each is named here so it is not lost, with where it
starts from; each gets a design or a PR of its own.

- **F1. Auth (V11's design).** Who is calling (TLS, and a caller each door authenticates), which identity a
  database's connection opens as (the server's own or the caller's), and where a credential comes from (never the
  model's text). It starts from: the product refuses a declared connection that carries a credential
  (`Sessions.openingFor`), and a kept or pooled database's key already holds the identity (phase 3). A design, signed
  off before the work. With it: a total cap of connections per database across identities, since a pool by key bounds
  each identity and never their sum.
- **F2. Pooling for every server database that keeps a connection.** As built in #311 only PostgreSQL pools
  (`PostgresConnector.pooled()`). MariaDB, MySQL, Snowflake, Databricks and BigQuery open a connection a request;
  ClickHouse and Trino are HTTP and have none to pool. For each connector: its connect cost measured, what resets a
  connection between two requests, a bound on its open (only PostgreSQL's has one, so another database that never
  answers its open holds the request), and a run on the real database. After F1 where the identity differs by caller.
- **F3. Graph fetch and model-to-model answers as typed values.** Today a graph fetch, and a class query through a
  mapping, is JSON text the database builds, cast to text at the statement's end (`Lowerer.serializeGraph`,
  `conformJsonEgress`; model-to-model not probed, expected the same). The follow-up answers them as typed nested
  values, structs and lists read whole as phase 7 reads DuckDB's nested columns, the writers spelling the JSON at the
  boundary. It changes what the product's SQL answers, so a design first, with what a database without structs does.
  **They must stream** (the user, 2026-12-15: "Have to make sure we fix that in follow-up when we fix those"): one
  row per root object on every door and in every format, proven by a flat-memory run on a large fetch. As traced the
  same day, the planner already asks for the streamed root on a query's plan, a program's last statement and a
  snapshot's copy (`ProductStatements.lower(..., true, ...)` from `PlanMaker` and `ProgramState.lowered`): there a
  root is one `json_object` a row (`StreamingGraphRoot`). A statement that is not last, a staged let, a side of a
  whole comparison and a store write take the other form, one `json_group_array` cell. A root's nested children are
  aggregated inside its row in both. Not proven yet: that each writer passes those rows on with flat memory, and
  model-to-model at all.

Proposed beside them by the session and kept (the user, 2026-12-15: "Everything else is fine"; section 4b):

- **F4. The proofs owed:** a capped heap's read through lite on each server database and the scorecard's memory rows
  (the first plan's step 4); a run's stop and each driver's read on the cloud databases (V10); flat memory for a
  large unsorted read and four requests at once through DuckDB's C library (phase 6).
- **F5. The other formats streamed:** JSON, TDS JSON and CSV written from the one batch (after PR #262).
- **F6. Sight:** counters for the waits, "busy", the pool and the kept databases, so real use can move the numbers of
  V5 to V7 and of `--busy-wait`; a run's id, so a failed answer is matched to the server's line for it.
- **F7. The language server on the one wait:** its one message at a time is the last known wait no bound ends.
- **F8. A bound on what kept DuckDB databases hold together:** the cap counts databases, never bytes, and a kept
  DuckDB file keeps DuckDB's own memory limit.
- **F9. The catalog's first build under the run's control:** a deadline, a client gone or the server's stop does not
  end a request waiting on it today.
- **F10. The warehouse on core's DuckDB classes and version:** it keeps its own set (and DuckDB 1.5.5.1 against
  core's 1.5.6.0) until a PR of its own; the design's "one set of classes" is whole only then.
- **F11. DuckDB's native `VARIANT` column type** (the user, 2026-12-15: "Need to add that to follow ups with DuckDb
  2.0 upgrade if it can replace json"): as the store for Legend's Variant, weighed with the DuckDB 2 upgrade, if it
  can replace JSON. Today lite's catalog refuses a table that holds the type, and the C read refuses its cells.

## 4b. What the audits left for the user, ruled

The eight audits of 2026-12-15 (one a PR, #298 to #317) left questions only the user rules. They were put to the
user as a numbered list, each with a recommendation. Their answer, 2026-12-15: "Everything else is fine", to all of
them but one (the last row). Each row is ruled as recommended.

| Asked | Ruled as recommended |
|---|---|
| Phase 1's cut | two PRs (#298, #300), not the four of step 0.4 |
| V4 | DuckDB answers read whole until phase 6 lands |
| V6 | the keep-alive 75 s, a stalled client cut after 20 s, both settings |
| V5, V7 | each DuckDB engine keeps the database's own threads; at most 64 kept in-memory databases; neither waited for 3.0's spike |
| D15 as built | Arrow's end-of-answer status after its end marker; no run id yet (F6) |
| The pool's page | its key gains the identity, it waits on the one wait, and a dead or expired connection is replaced in its place |
| T: the referees | they keep JDBC, a second named list of the guard |
| T: exec's record of a run | deferred (F6); a test case's transaction stays JDBC's autocommit flag |
| The database contract's page (2.1) | not written: the contract is the code and its guards |
| The batch's guard | `Batcher#row` renamed `Batcher#batch` |
| A Float column over an integer column | it answers the integer (JSON the integer, Arrow int64), read a cell at a time for now |
| Two stops that reach nothing | the catalog's first build (F9) and the language server (F7), named gaps |
| "Busy" (D13) | only lite's own HTTP door answers it; legend-engine's door, the library and the test runner wait their turn |
| The wait before busy | a setting, `--busy-wait SECONDS`, a second by default |
| Two keeper waits with no busy bound | a file's sessions and the wait for another request's build stay as built |
| What a setup left | gone when its kept database is closed for being idle; lite's answer is pinned by a test |
| A kept DuckDB file's memory | DuckDB's own limit, said at the server's start; a bound is F8 |
| The warehouse (phase 6) | lands without it; F10 |
| The first-byte gate (D24's table) | the pin at 25 % of the request, measured 22 to 23 %; an absolute time later. **Since 2026-12-25** the time against a one-row answer's in the same run, 100 % + 15 % (the user, told of the change: "Yes do it") |
| "Within 2 times the floor" (D24) | accepted as measured: 1.3 times in process, 2.2 to 2.4 times over HTTP |
| DuckDB's library | handed to every test and program launcher, not only those that reach DuckDB |
| Phase 7's exclusions | an object carried as JSON text, a fixed-length array and a column of mixed number kinds stay cell by cell |
| A deleted test | `HandleStoreTest` went with its class; the keeper's tests replace it |

**Still open, the one the user did not rule:** what DuckDB's C read refuses that the JDBC read answered: DuckDB's
own `VARIANT` and `UNION` column types read as text or a number, `GEOMETRY` as text, and a list, struct or map
under a text slot. Their question, the same day: "Aren't variant and union like fundemental parts of legend that need
to work?". Legend's Variant and its unions do work, on every database: a stored Variant is a JSON, struct, list, map
or union column, answered as JSON. What is refused is a hand-written SQL column of DuckDB's own types of those
names, read without a cast. The session's recommendation, awaiting their word: keep the refusals, add a test that
a stored `UNION` column answers as JSON through the C read, and name a follow-up for DuckDB's native `VARIANT` as
a store for Legend's Variant (lite's catalog refuses that type on `main` today, as not yet decided).

**What they answered, 2026-12-15:** "Oh we don't have support for variant column type at all?  Need to add that to
follow ups with DuckDb 2.0 upgrade if it can replace json". The follow-up is F11, and the test is in #316
(`JdbcDecodeDuckDbTest`: a stored `UNION` column answers the same through the C read and the driver). They did not
say "keep the refusals" in words. The session read their answer that way, told them so three times before #316
merged, and they did not object: that is the session's reading, recorded as such, and theirs to overrule.

## 5. Log

- 2026-12-12 to 2026-12-14, #276: steps 1 to 4, 6, 7's Arrow half, the pool, the keep-alive and step 8 built; the
  last audit to pass was at `8bd64d007f` (medium); five failed after it; CI red at `42690b86fc` from step 8's tests.
- 2026-12-14: the draft plan and design written in #276 (`afa48d66`); phase 0 waits on V1 and V2.
- 2026-12-14: this revision, on the user's word, after a review of the draft and of #276's code: the stack by layer,
  the decisions first, one batch, the database contract before T and the keeper, the one wait and its guard, the
  cloud databases inside. The user's correction the same day: "We do connect to cloud databases already through
  credentials" (the nightly's cloud lanes, on the host's sessions).
- 2026-12-15, the user rules four questions: V3 ("Stacked landing layer by layer"), V8 ("Duckdb C go"), V10 ("Proof
  on cloud yes") and V11 ("Prod creds next okay"). V9 restated in three parts after their question ("What's the
  timestamp and batch accessors"): the first text named the accessor alone and left out that the 2026-10-26 ruling
  chose typed arrays over Arrow's layout in core, with its reason and its own way back.
- 2026-12-15, the user: "Batch okay" (V9's layout and its read of a whole column), and on the timestamp: "why
  can't we return the defined column - like micro if defined or nano if nano?". The recommendation for D20 moves
  to theirs, the column's own unit: it ends the Arrow answer's refusal of 9999-12-31, which the first text missed.
- 2026-12-15, the user: "Okay" to the timestamp as put to them: the answer's unit is the column's own, read from
  what the database answers, with no new type in a store (their question: "Do we need a new timestamp type in lite
  in the store?"). D20 is ruled; S125's row is rewritten when phase 5 builds it. Open beside it: the widening.
- 2026-12-15, the user: "Int width widen" (the widening: the writer widens, no answer moves), "Sign off yes" (V1)
  and, of step 8, "Revert whatever we need but we will then do duck c API at the end right?" (V2).
- 2026-12-15, the user: "enough writing, we have to do the actual real work ... We can do audits of the work at end
  of large milestones". The stack is built through phase 6 as draft PRs #298, #300, #305, #311, #314, #315 and #316
  before any lands; section 2a holds where each stands.
- 2026-12-15, the user, of phase 6's read, after DuckDB's Arrow export and the direct read of its vectors were measured
  side by side: "Yes, let's pick raw vectors as long as we can get lists, maps, structs, json, variant similar to the
  arrow version". Phase 7 (#317) is that condition, on its own page.
- 2026-12-15, the user: "Yes and yes", to folding the streamed-failure fix into #316 and to starting the audits so
  the stack lands from #298 upward.
- 2026-12-15: every PR of the stack failed its first audit; the fixes are pushed, a PR each. The audits' questions
  for the user are ruled ("Everything else is fine": section 4b) but one, what DuckDB's C read refuses. By that
  ruling "busy" is lite's own door's answer alone and its wait a setting (#311).
- 2026-12-15, the user, of the second round of audits: "Do we need new audits for each change?  If so let's do it
  no?", and, when #300's second audit failed on the wording of records alone (its code found sound): "We should only
  fix must fix code issues nothing else - we can't nitpick on documentation or else we are in audit hell again".
  From there a finding about a document, a comment or a nit was not pursued, and #300 landed on its audit's finding
  on the code. Later the same day: "Tell the remaining audits to come back with whatever they have - we are running
  out of tokens"; the audits of #316 and #317 reported early, each with no must-fix and a list of what it did not
  reach.
- 2026-12-16: the stack is on `main`, a merge commit a PR, in order: #298 (`459e7207f4`), #300 (`9b4f44f433`), #305
  (`9691fe4c9a`), #311 (`fb1d2125d7`), #315 (`80281cfb06`), #316 with #314 inside it (`7ea3796310`), #317
  (`abf8ae59dd`). No audit of the second round found a must-fix in code. Before landing: #298 and #316 each ran
  green on Windows, macOS and Linux arm64, and #311 on BigQuery, Databricks and Snowflake. #317 met one conflict
  with `main` (`Json.java`, both sides kept whole) after its audit; asked whether to merge it without a further
  audit of that merge, the user: "Yes". The board of section 2 and the text of 2a describe the stack before it
  landed; the audits' open should-fixes and nits are in each PR's last audit report.
