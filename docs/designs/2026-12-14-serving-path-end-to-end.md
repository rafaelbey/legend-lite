# The serving path, end to end: one pipe of batches, three contracts, one place that waits (2026-12-14)

**Signed off:** the user, 2026-12-15: "Sign off yes"

Written on the user's word of 2026-12-14 ("Yes draft revised design and plan"). It revises the draft of the same name
in PR #276 (at `afa48d66`), whose goal, layers' names and rules it keeps; what it changes is the last entry of the
plan's log. It keeps every ruling of the first design (`docs/designs/2026-12-11-serving-path.md`, signed off
2026-12-12), of the pool's page (`docs/designs/2026-12-13-server-database-pool.md`, signed off 2026-12-13) and of the
first plan's section 9 (D1 to D39), but those it changes, named under "The rulings it rests on", each ruled on
2026-12-15. What the user ruled after the sign-off, as the work was built, is the last section, "Amended
(2026-12-15)". The plan of work and its status board: `docs/records/serving-path-2026-12-14/PLAN.md`. "In #276" marks
what is on that PR's branch and not yet on `main`: the first plan's D27 to D39 (on `main` its section 9 ends at D26),
the pool's page, `HOMEWORK.md` 15 to 27, `STEP8A_INVENTORY.md` and `results/`. They reach `main` with the stack's
PRs, which carry #276's records (#298 to #311).

## The problem
Between a database and a client the server computes nothing: it carries the answer. The first design's steps 1 to 7,
the pool and step 8 are built in #276, and none of it has landed. Four causes, each with its evidence.

- **The audits do not pass, and they fail in one place.** #276 is one PR of 317 files and 27,742 added lines. It
  carries 13 audit records: 4 passed (three at medium, one at high) and 9 failed, every one of the five at xhigh
  among them. The last pass was at `8bd64d007f`, at medium; the five after it failed. What they found was mostly one
  kind of defect, a wait that no deadline stops, one at a time (the first plan's section 3, 2026-12-13), in the code
  that keeps and lends: `exec/Keeper.java` (1,018 lines, three mechanisms in one static class) and seven kinds of
  session in `exec/Sessions.java`.
- **Step 8 was built before what it rests on.** The go or no-go had not been given (D16), the timestamp's unit
  not ruled (D20), the batch seam (8b) not built, and no test could reach DuckDB but by JDBC: so the tests got an
  emulator of JDBC over the binding (`DuckDbJdbc`, `DuckDbJdbcBases`: 4,416 lines), and CI is red at `42690b86fc`.
- **The read it built is not the read the measures need.** DuckDB hands over a chunk of columns;
  `DuckDbStatements` makes it a list of objects a row, `result/Batcher` makes the rows columns again, and a writer
  reads them back a cell at a time. Allocation fell from 1,398 to 1,007 bytes a row against a target near 55, and no
  speed row is recorded. The baseline says why (`HOMEWORK.md` 13, the container's runs): of a request of 861 to 931
  ms, the driver's getters are 445 to 485 ms and lite's own work a row at a time is 300 to 367 ms, which alone is
  four times the floor of 76 to 79 ms. No change of driver reaches "within 2 times the floor" (D24) while a batch is
  filled and read a cell at a time. And the binding was copied more than moved: `//duckdb` shares the table of C
  calls with the warehouse, which still has its own `Conn`, `Database` and `Result` beside core's `DuckConnection`,
  `DuckDatabase` and `DuckResult`.
- **Database access has no contract.** `DatabaseConnector.openPrivate` returns a `java.sql.Connection`,
  `Sessions.Session.connection()` is one, a database that is not JDBC comes in by a side door (`ownSessions`), and a
  kept file and the pool hold JDBC connections. Nothing says what may change beneath, and 328 of the 456 places
  where a test reaches the platform's database hand the product a JDBC connection (`STEP8A_INVENTORY.md`, in #276).

**One statement of the first design is corrected here: lite runs on cloud databases, with credentials, today.** Twice
a day the nightly's cloud lanes run PCT on Snowflake, Databricks and BigQuery, and Snowflake's #TS tests, on real
accounts: the host opens the session with the credential (`testbackend/CloudBackend`) and hands it to exec, which
runs the plan on it (`SessionSource.Given`, `Fresh`). What is refused is narrower: the product itself opening a
*declared* connection that carries a credential (`Sessions.openingFor`; the cloud connectors' `opening` answers
`notOpened`). So these databases are on exec's path now, and nothing built in #276 was run on them: not a run's
cancel, and not the read (each of the three connectors' `fetchRows` says "0: not run").

## The rulings it rests on
- **The first design's, unchanged:** R9 (no jar reaches the compiler, the WebAssembly planner or the native image);
  the serving wall and Jetty's four jars; no Arrow library, no pool library, no reflection; one streaming mode; one
  way into DuckDB and no fallback; a kept in-memory database serves one request at a time. The six measures and
  their targets are the user's (D24, 2026-12-12: "Agree with table").
- **G1 and the one-edition goal:** one batch, one way a database gives its sessions, one place that waits; a step is
  done when the mechanism it replaces is gone. **G9:** a guard for each (the wait's, the tests' count, the JDBC
  register). **G4:** the plan carries a credential by reference alone; who is asking is the host's data.
- **The user, 2026-12-13,** freezing #276: "we need to reflect on why audit finding huge problems every time".
  **2026-12-14:** "We do connect to cloud databases already through credentials". **2026-12-15,** ruling on
  the plan's questions: "Stacked landing layer by layer" (V3), "Duckdb C go" (V8, D16), "Proof on cloud yes" (V10),
  "Prod creds next okay" (V11), "Batch okay" (V9's batch), "Okay" (V9's timestamp, D20), "Int width widen" (V9's
  widening), "Sign off yes" (V1), and of step 8 "Revert whatever we need but we will then do duck c API at the end
  right?" (V2).
- **What it changes, each on the user's word:**
  - *ruled:* "one single stacked PR" (2026-12-13) becomes a stack of PRs landing on `main`, a layer each;
  - *ruled:* the first design's "no cloud database is on this path today" and its "later": the cloud databases' own
    Arrow stays later, but each measure exec owns is shown on them in this work;
  - *ruled:* the result boundary's batch (2026-10-26, its section 2), "one typed Java array per column" behind "one
    accessor", chosen over Arrow's layout because core then had "no Arrow-native source to pass through". With
    D16's go it has one: one layout, Arrow's, decided by phase 5's spike, and a read of a whole column beside the
    read of a cell. The ruling's own way back, if the spike fails: an Arrow-backed batch beside today's;
  - *ruled:* a timestamp's unit in an Arrow answer, `timestamp[ns, UTC]` for every column until now, is the
    column's own, as the database answers it (D20, on the user's proposal): an answer moves, in Arrow alone, and a
    milestoned table's 9999-12-31 is no longer refused. S125 is ruled with it;
  - *ruled (V9):* a column narrower than the answer's type (a 32-bit integer) is widened by the writer, never
    answered at its own width: no answer moves;
  - *at phase 3:* the pool's page, whose key is the URL and the setup, gains the identity when the pool lands, not
    "when credentials come" (the plan's 3.2).

## The approach
**The pipe.** One road for an answer, the same for every database and every format:

```
client ── HTTP ──> transport ──> admission ──> the run ──> (planner: unchanged) ──> database access
                                                                                        │ a session, from keeping
                                                                                        ▼
client <── HTTP ── transport <────── output: a writer a format, the answer's end <── batches
```

**Three contracts.** A layer names nothing beneath the contract it stands on.

- **The routes' contract (L1, L2), on `main` since step 0.** A request in; a status, headers and a streamed body out,
  or a cut. Jetty 12's core behind `SERVER_JARS` adapts it; admission decides which request runs now, the control
  routes never held by the data routes, "busy" a 503 with `Retry-After`. As built in #276.
- **The database contract (L4), new.** A connector gives sessions; a session's statements send the plan's text and
  hand its answer on. It is written as one page and signed before it is built (phase 2). That page must hold:
  - *No JDBC type in it.* JDBC is one implementation (every SQL database today), MongoDB's a second, DuckDB's
    library a third; the side door goes, and `JdbcSurfaceCensusTest.REGISTER` shrinks to the JDBC implementation.
  - *Who opens.* The product, a declared connection, through its connector; or the host, which hands over a session
    it opened (a cloud database's today, on the host's credential). Above the contract the two are the same.
  - *Who is asking.* A database is known by its declaration, its setup and the identity its sessions open as;
    nothing kept or pooled is lent from one identity to another.
  - *A read hands on batches,* in order, as the database produces them, and its end reports a failure the database
    raised late. A streamed read is switched on only where that was run: PostgreSQL, MariaDB and H2 are; DuckDB's
    pinned JDBC driver loses a late failure, so DuckDB reads whole until phase 6; Snowflake, Databricks and BigQuery
    are run in phase 1.
  - *A stop reaches it* from another thread (the run's control, L3: its deadline, its client gone, the server's
    stop). A session is set up once, as it opens.
- **The result's contract (L6), on `main`:** `ResultSink`: the columns, the batches, the end, on one thread. A writer
  a format, each streaming as the run produces and deciding nothing about a value; every answer ends saying whether
  it is whole (D15), and a failed one is cut.

**One batch (`result.Batch`), for every database and every writer.** Its scalar columns are primitives and bytes in
Arrow's layout, each with its validity: an integer, a float, a boolean, a decimal, a date and a timestamp as values of a
fixed width, text as offsets and UTF-8 bytes; no Java object a cell. A column says the width and the unit it holds: a
timestamp's unit is the column's own (D20), and a column narrower than the answer's type is widened by the writer (V9).
JDBC fills it as it reads each row, with no list a row and no box; DuckDB's library fills it from the chunk's own Arrow
export, as the warehouse reads DuckDB today (the floor is DuckDB's Arrow export, copied out; amended below: from the
chunk's vectors, read directly); `ArrowWriter` frames such columns as they are. A structure, a tagged cell and a cell
that carries its own scale or precision (a bare Decimal, a written temporal) stay as today, a named list that only
shrinks. The read of a cell stays, for the judges and the tests. There is one batch, not typed arrays now and an
Arrow-backed one beside it later. *Why today's batch cannot do it:* it holds a text, a decimal, a date and a timestamp
as an object a cell, and is filled and read a cell at a time. *Its cost, the 2026-10-26 ruling's objection:* a JDBC
answer written as text goes from the driver's object to a column to text. Phase 5's spike measures that and shows no
other answer moves before anything is built on it; if either fails, the ruling's own way.

**One place that waits.** One class in exec waits for a shared thing: a turn on a kept database, a file's holder, a
pooled connection, another request's build of the same database, the system catalog. Each wait takes the run's
control and the busy wait, and ends one of four ways: got, busy, the run stopped, the server stopping. A statement
in flight is bounded by the run's cancel, an open by its connector's timeout. A guard holds it: no class of exec,
the server or the transport calls a blocking primitive but that class, by an exact list. *Why the existing ones
cannot:* `exec/Turn` is this for one case; the keeper's files, its lender, its pool and the catalog each wait in a
loop of their own.

**Keeping (L5): one keeper, three small policies.** One class owns what every kept thing shares: the idle close
(D12), the cap, the sweep, and the wait above. What differs is a policy a kind, each the way a database gives its
sessions: an in-memory database, lent to one request at a time; a DuckDB file, each session beside one holder (D27);
a server database's pool, by the pool's page, its key gaining the identity. D35's one keeper stands.

**The tests' contract (T).** A test holds a product session, never a `java.sql.Connection`: its backend gives one (a
cloud backend opens it on the host's credential and hands it over). Fixtures enter by the product's own load or by a
typed fixture call on that session; what the product sent is read from exec's record of the run; a rollback between
cases is two statements. Only the JDBC implementation's own tests hold JDBC, a named list. The tests move a helper
at a time behind a count that only falls (328 to 0). No emulator of a library, in any phase.

**Sight (L7)** comes first of what is not yet built: a line a request (D5, built) and counters of refusals, cancels
and "busy". Every number still to be ruled (the cap, the busy wait, the idle close) waits on what they show.

**DuckDB through its C library,** last and beneath the contract: one binding and one set of classes over it, for
core and the warehouse; a streamed read whose last fetch asks for the error; cancel by interrupt; a chunk into the
batch as Arrow (amended below: its vectors read directly); the library shipped beside the server's jar (D18). By T, no
test changes.

**The order.** A phase starts when what it rests on has landed and its decisions are ruled.

| Phase | What | Rests on |
|---|---|---|
| 0 | Reset and decisions: step 8 out of #276; the board checked; #276 cut into the stack; D16, D20 and the plan's other questions ruled | nothing |
| 1 | What is built and small, a PR each: the transport and admission; the run's control; the cursors; Arrow's ending. Then sight's counters, and the run's stop and each driver's read shown on the cloud databases | 0 |
| 2 | The database contract and T, one page, signed; the one wait and its guard | 0 (beside 1) |
| 3 | Keeping on the contract: one keeper and three policies, then the pool with the identity in its key | 1, 2 |
| 4 | T: the tests onto sessions, a helper at a time | 2 |
| 5 | The one batch: every database filling it, every writer reading columns | 2, D20 |
| 6 | DuckDB through its C library | 4, 5, D16 |
| beside | JSON, TDS JSON and CSV streamed, and their endings, after PR #259 (ruled) | 1 |

- **The decisions first.** D16 is ruled (go, 2026-12-15) and D20 is asked in phase 0, not once the tests' move and the
  batch have landed: the tests' move is for D16's sake, and D20 decides the batch's shape. D24 already leans on D16: the
  raw JDBC read alone is 432 to 593 ms against the floor's 64 to 87 ms (the range over every run of `HOMEWORK.md`
  13; the 76 to 79 ms above is the container's runs alone).
- **Phase 1 first,** a layer a PR, because it was green on JDBC and most of it passed an audit (steps 1 to 4, at
  `8bd64d007f`): landing it takes most of the size out of #276.
- **Keeping after the contract and the one wait,** because it is where five audits failed: it is reworked before it
  is audited again, not audited a sixth time as it is. What that costs, stated: the failure D27 fixes (a DuckDB
  file's "Unique file handle conflict" where requests overlap) stays on `main` until phase 3.
- **Phases 3, 4 and 5 side by side:** none rests on another. Phase 6 rests on 4 (a change beneath the contract must
  change no test) and on 5 (a chunk goes into the batch as columns, so DuckDB's read is built once).

**Rules across the phases,** the draft's and two more: the tenets and G4 as they stand; no wait without a bound; no
reflection, pool library or Arrow library, and a jar only on the user's word; no emulator; a failing guard is fixed
at its cause, and a wrong one goes to the user; a gate that is the user's is never passed on a working
recommendation. Added: a decision is asked before the work it justifies; a PR is one layer or a slice of one.

## What it will not do
The first design's list stands: no TLS, authentication or compression yet; no HTTP/2 or servlet API; no second
connection to a kept in-memory database; no spooling; no change to the plan, its SQL or any answer but where the
user rules one. The draft's additions stand: no emulator, no DuckDB 2 inside this work (probe #272), no phase before
what it rests on. And:

- **It does not make the product open a declared connection that carries a credential.** That cannot be parted from who
  the client is (TLS, authentication), which this page leaves out: it is a design of its own, the next (the user,
  2026-12-15). This page only makes room for it: the identity in a database's key, and a host's session and a product's
  the same above L4.
- **No cloud driver's own Arrow** (Snowflake's, Databricks', BigQuery's): each later, by its own measurement, into
  the same batch. Until then their read is JDBC's, filling columns.
- **No second batch** kept "for now", and no reader a row at a time left beside the batches (phase 5 deletes it).

## The proof
- **Phase 0:** `git diff` against `7a53fb6c04` shows only what `main` changed; the stack's last branch is that tree
  exactly; every cell of the status board read against its source.
- **Phase 1:** the first design's proofs for steps 1 to 4 and 7, each shown with its evidence in the board or listed
  as missing; each PR green and audited alone. On the cloud lanes: a run stopped by its control is stopped at
  Snowflake, Databricks and BigQuery, by the database's own record of the query, the time it took reported; each
  driver's read measured, whole or a cursor, with the process's memory, and `fetchRows` set from the run.
- **Phase 2:** the page signed; the guard on, its list exact; #276's tests of a stopped wait pass on the one wait.
- **Phase 3:** the first design's proofs for kept databases and the pool page's ten cases; a connection opened as one
  identity is never lent to another (a test); no blocking call outside the one wait (the guard).
- **Phase 4:** every test's answer unchanged (CI green; the PCT and corpus rosters unmoved); the count at 0 and its
  guard on; the helpers run on H2 and DuckDB alike.
- **Phase 5:** every answer unchanged but a timestamp's unit in Arrow (D20), its tests brought to the user; the
  scorecard's allocation rows fall and their pins move down; speed reported against the floor, on DuckDB and on one
  server database; nothing reads a row at a time (the old door deleted).
- **Phase 6:** PCT, the corpus and core's tests unchanged on DuckDB; a late failure ends as an error; one request
  within 2 times its floor; memory flat for an unsorted read; no product class opens DuckDB by JDBC (a guard).

## Tier and landing
Tier 2 throughout (core, the build and the guards). Each PR is one layer or a slice of one, with its own audit at the
effort its size needs, xhigh at most; a phase's PRs land before the next phase that rests on it starts. `run-cloud`,
once, on a PR whose change a cloud database could answer differently (phase 1's cloud proofs, the pool, the batch); the
nightly after. The stack lands on `main` a layer at a time (the user, 2026-12-15). On this page's sign-off, by the same
word, the first design's header and the row of `docs/decisions/standing-documents.md` point here. A phase that must
depart from this page stops and asks the user.

## Amended (2026-12-15): what the user ruled as the work was built

- **DuckDB's chunk is read from its vectors, not from its Arrow export.** The user, 2026-12-15, after the two were
  measured side by side: "Yes, let's pick raw vectors as long as we can get lists, maps, structs, json, variant similar
  to the arrow version". One copy and no second layout; the batch, its layout and the floor it is measured against
  stand. It replaces "from the chunk's own Arrow export" and "a chunk into the batch as Arrow" above. The condition in
  their words is phase 7, after phase 6, on a page of its own: `docs/designs/2026-12-15-nested-columns-whole.md`
  (in #317, not yet on `main`).
- **The stack was built through phase 7 before its first layer landed, and is audited now.** The user, 2026-12-15:
  "enough writing, we have to do the actual real work" and "We can do audits of the work at end of large milestones".
  It replaces "a phase's PRs land before the next phase that rests on it starts" and "A phase starts when what it
  rests on has landed". The stack still lands on `main` a layer at a time, each PR with its own audit. What phase 1
  still owes after it lands is on the plan's board: sight's counters and the proofs on the cloud databases.
- **What the audits of the stack left for the user.** Put to them as a numbered list, each with a recommendation; the
  user, 2026-12-15: "Everything else is fine", to all but one (what DuckDB's C read refuses, still open). The whole
  list is the plan's section 4b. Those that change a sentence of this page:
  - *"Busy" is lite's own door's answer alone,* and the wait before it a setting of the server's (`--busy-wait`, a
    second by default). The wait is named by a run's caller on its control: lite's own HTTP door names one;
    legend-engine's door, the library and the test runner name none and wait their turn, as legend-engine answers
    both of two requests (the audit of #311 read it from the pinned sources: a pool of up to 100 connections,
    `LocalH2DataSourceSpecification.java:40-41`, and a 30 s wait for one, `AuthenticationStrategy.java:40`). The
    session's reading of the one-seam goal, the user's to overrule: the wait is a number a run's caller hands with
    its run, as its transport hands the run's deadline on the same control; exec reads that number and never asks
    which door it serves, so no hook and no flag is added. It replaces "Each wait takes the run's control and the
    busy wait": a wait takes the run's control, and is bounded as busy only where the control names a wait; a kept
    file's sessions and the wait for another request's build of a database are never refused as busy.
  - *The database contract's page is not written.* It replaces "It is written as one page and signed before it is
    built (phase 2)", the order's "one page, signed" (phase 2) and the proof's "the page signed": the contract is
    the code and its guards. (The order's "D20 is asked in phase 0" is also past: D20 is ruled, above.)
  - *The warehouse keeps its own DuckDB classes and version* until a PR of its own (the plan's F10). It amends "one
    binding and one set of classes over it, for core and the warehouse".
  - *The gates as measured.* Of D24's table: the first byte is pinned at 25 % of the request (measured 22 to 23 %,
    the request having become about four times faster), and "within 2 times the floor" holds in process (1.3 times)
    and not over HTTP (2.2 to 2.4 times).
  - *Phase 1 is two PRs,* #298 and #300, and DuckDB's threads (V5) and the cap of 64 kept in-memory databases (V7)
    are ruled as built without phase 3's spike. They replace "a PR each" of phase 1 and "waits on what they show".
