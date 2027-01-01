# Deephaven's landing, phase 5: a grid's base made once on the server and read by every grid over it (2026-12-18)

**Signed off:** the user, 2026-12-19: "5 yes for reads", to this page as put, with its one new piece of plan data
(`reads`); and the same day "1-4 yes", whose second item adds the two moves of the risk demo that no market test makes
and deletes the risk demo only once its every test passes on the market's tables (the lanes' section, below). What it
rests on: the landing plan (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`, the user,
2026-12-17: "Agree on everything let's do it"), whose phase 5 is "a grid's base kept once on the server and read by
every grid over it; a grid runs the whole plan", a build as ruled 2026-11-16, proven by "Cube 22/22, board 23/23, the
gesture budgets". It replaces the design of the base's identity written in phase 0 (on the Deephaven line,
`docs/designs/2026-12-17-deephaven-base-identity.md`, left unsigned until this phase: the user, 2026-12-17, "3 okay"),
which predates the statement design's amendment.

## The problem

A grid's base is its source and its leaf-level calculated columns (`query.ts sourceWithDerived`), the part every query
of the grid starts from: the tree's levels, a pivot's two queries, a filter's values, the row count, a window, a chart.
On Deephaven a followed result recomputes its joins and calculated columns on every tick. So the base should be made
once on the server and read by every query, grid and chart over it, as SQL would make a temporary table once and
select from it many times.

Nothing on `main` or on the Deephaven line does that today. Since phase 3 every query reads its base as written (the
line's own `server-base.ts` makes none: "every query reads its base as written -- no base on the server"), and on the
line the cube and board lanes fail their base checks for that reason (cube 16 of 22, board 20 of 23, last run
2026-12-11: the line's handoff record, `docs/records/deephaven-handoff-2026-12-17.md` on `claude/deephaven-3-browser`).
The planner work that would keep the base (`claude/deephaven-kept-let-wip`, 2026-11-17) was written for the plan format
the statement design deleted, and never compiled. This phase is a build, not a port.

## The rulings it rests on

- The user, 2026-11-16 (`docs/DEEPHAVEN_RUN_SIDE_2026_11_16.md` §5, §6 and §13): a grid's base is written as a `let`,
  the planner's, kept as a step on Deephaven; "every kept table is a planned step"; a session table named by its
  definition's hash, made if the session does not hold it, dropped at the runtime's timing. Not a named table, and not
  the planner guessing what is shared (§5.4).
- The statement design as amended (the user, 2026-12-18: "Yes write the amendment and then implement it"): a statement
  carries its request (its bytes, its exports, how many answers, its identity); the session's own messages (read,
  release, publish) are the driver's, in no plan; "making tables on a Deephaven server (a deployment, the base) stays
  phase 4's and phase 5's, in plans of their own".
- `AGENTS.md`: no fallbacks (a read of a table the session does not hold is refused by name); determinism (G10); a
  test's answer that moves goes to the user first.

## The approach

1. **DataCube writes the base as a `let`**, as ruled: `{| let base = <the base>; <the query, reading $base> }`. It is
   ordinary Pure; legend-engine's routes take it unchanged.
2. **One fact of the database decides, never the query:** does a table it makes from a query keep itself current as its
   sources change? Deephaven's does: a new fact of the dialect, unit 1's `SqlDialect.keepsRelationLets`, true for
   Deephaven alone. On such a database the planner plans a relation `let` as **a statement of its own, planned alone**:
   from the `let`'s value and the `let`s before it, never from what reads it (the staged `let`'s machinery,
   `PlanMaker.stagedLet`, already does this for SQL's temporary tables). On every other database the `let` is spliced,
   as today: DuckDB's SQL does not change, but where a query reads its base twice, which it then writes once as a
   `WITH`.
3. **In the plan the base is a step before the answer**, a statement with its request like any Deephaven statement:
   nothing new in it. The answer's request gains **one new piece, `reads`**: each place in its bytes where the driver
   writes the number its session holds the base under, and the base's identity. In SQL the same thing is the name of a
   temporary table in a query's text (`CREATE TEMP TABLE IF NOT EXISTS base_<hash> AS ...`, then `SELECT ... FROM
   base_<hash>`): the database finds the table in its session by that name. A Deephaven session names its tables by
   numbers the client picks, so the plan says where the number goes and which table it is. The plan already has the same
   idea for a load: a value the host holds, named in the plan and filled in at run (`LoadStep.Bind.Held`). The plan's
   Deephaven data gains that one list and nothing else: each entry of `reads` holds two fields, the place and the base's
   identity.
4. **The identity** of a statement is SHA-256 over its bytes with every place zeroed (as today), followed by the
   identities of the tables it reads, so two answers over two different bases never share one.
5. **The driver keeps tables as it does today.** The tab's Deephaven session already makes a statement's table only if
   it does not hold that identity, waits for one being made, keeps the 128 most lately read, and releases the rest
   (`DeephavenSession.make`, `letGo`). This phase adds: a grid runs the whole plan, its steps in order on one session
   (today it sends only the plan's last statement); a base stays held while a plan that reads it runs; each read's
   place is filled with the held base's number; a read of a base the session does not hold is refused by name.
   Warming a grid not yet shown makes its first view's base the same way.

**Why the same base gets the same identity in every grid.** One function writes the base's text, from the grid's
source and calculated columns only, never from the gesture. The base is prepared and lowered before, and without, the
statement that reads it, so a column pruned or a filter pushed down by a reader cannot reach it. The planner and the
dialect are deterministic. The cost, accepted as ruled: a base holds every column of the grid's base, not only those a
given query reads.

**Why a new piece rather than none.** Three ways around it were weighed. A server-wide shared name for the base, read
by its identity, needs no place, but two sessions making one base collide on the name, and the name dies with the
session that published it (the run-side design's §5.4). Planner-chosen export numbers made from the identity can
collide in one session. Keeping every operation as its own table, the old reuse, is what the 2026-11-16 ruling
replaced: each kept table ticks on the server for as long as it is held.

## The gate, before anything is built on it

Phase 5's first commit is the guard test, and nothing else is built until it passes:

- Plan each of the cube lane's query shapes (the tree's levels, a pivot's two queries, a filter's values, the row
  count, a window, a chart, a page filter) on Deephaven with the base as a `let`: the base step's identity is the same
  in every one. Two grids over one base plan one identity; a base with one more calculated column plans another.
- Then, on the real server: the base made once and read by every query of two grids, none inlining it; a result read
  after its base was released still ticks (Deephaven keeps a table's sources alive for as long as the table lives); and
  the gestures timed against their budgets (a regroup and a filter within 250 ms, closing a group within 150 ms with
  nothing sent). In November, with the base as its own table, the filter measured about 70 ms slower than inline, still
  inside its budget. A worse number stops the build and comes back to the user.

## The lanes that move onto the market demo

The cube, board, flat, walkthrough and record tests, and the first-rows, network and session benches, run on the line
on the old risk demo's server script (`risk.groovy`, `risk.ts`). They move onto the market demo's tables, loaded by
phase 4's loader (the landing plan's §6a, item 2; phase 4's question 2). The cube's and board's base checks read the
session's counts (bases made, reads, tables made again), not `server-base.ts`, which is not ported. On the line, the
flat test runs on every pull request and the rest by hand. The cube and board tests join every pull request's
`deephaven` lane once they pass, in a job of their own if they would make the run longer (as the desk's did in phase
4). The benches stay by hand.

Two things the risk demo's tests do have no counterpart on the market demo yet, and are built with the move (the user,
2026-12-19: "I don't want to lose any demo functionality"; then "1-4 yes", item 2):

- **A change made on the server while a grid shows it.** The cube test moves the FX desk's EMEA book to APAC in the
  risk script's input table, and a pivot by region shows APAC appear (`docs/DEEPHAVEN_PLAN_2026_10_22.md` P1, DH27).
  On the market demo the change comes as a market's would, through its feed: a row published on the feed's topic,
  which phase 4's loader ingests into the server's table, moves a book to another region; the pivot shows the new
  value with no query sent again.
- **A world of 100,000 positions.** The board and flat tests and the session bench start the risk script with 100,000
  positions over 2,000 instruments, every one re-priced ten times a second (the line's `DEMO_POSITIONS`,
  `DEMO_INSTRUMENTS`, `DEMO_STORM`). The market simulator takes the same three settings, so those tests run the market's
  world at that size.

**The risk demo is deleted only once every one of its tests passes on the market's tables.** Until then both run, and
no test is deleted, skipped or loosened to get there; a test that cannot move comes back to the user first.

## What it will not do

- **No base shared across sessions or people.** One tab's session shares a base among its grids. A dataset shared by
  everyone and lasting is something the model's author declares and deploys: a materialized view, phase 6, with a
  design of its own after this phase (the user, 2026-12-19: "1-4 yes", item 3).
- **No kept table on a SQL database:** a copy there is frozen, not current.
- **No guessing:** the planner keeps only what a query names by a `let`.

## In three units

1. **The kept base in the plan, no server needed** (`core/`): the guard test first; then the fact, the `let` planned
   alone, the read of a held table, `reads`, the identity, and the plan JSON's version. Proof: the core lane and the
   planner's surfaces' tests.
2. **The tab runs the whole plan** (`engine-client`, `datacube`): the steps in order, the held base, the reads; DataCube
   writes the base as a `let`. Proof: the session's tests with no server, and `deephaven_test` on the real server
   (a base made once, read by two grids).
3. **The lanes on the market demo:** the five tests and three benches moved, with the two moves above (a change
   through the market's feed, a world of 100,000 positions); the risk demo deleted only once all of them pass. Proof:
   cube 22/22, board 23/23, the gesture budgets.

## Before the user

1. **This page**, and its one new piece of plan data (`reads`, approach point 3). Recommended: yes. **Answered**, the
   user, 2026-12-19: "5 yes for reads".
2. **The risk demo's two moves no market test makes, and when it is deleted** (the user's question, 2026-12-19: "is
   there anything we lose with soloing old risk demo?"). Recommended: build both with the move, and delete the risk
   demo only once all its tests pass on the market's tables. **Answered**, the user, 2026-12-19: "1-4 yes".

## Tier and landing

Tier 2 (`core/`'s planner and dialect, the WebAssembly planner's surface, the `deephaven` lane), the rest TypeScript
and tests. Stacked on phase 4's last unit (#359); merged after phases 3 and 4 land.
