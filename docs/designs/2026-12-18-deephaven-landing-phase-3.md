# Deephaven's landing, phase 3: DataCube on Deephaven, cut from the branch onto `main` in units (2026-12-18)

**Signed off:** the user, 2026-12-19: "3 - land yes, proof okay" (asked whether this phase lands as the two pull
requests below, and whether its proof may be the tests this page names, with Run on pressed in a real page arriving with
phase 4, which lands with it: the user, 2026-12-18, "Land together yes"). What the user has said that this page rests
on: of the landing plan (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`, whose phase 3 this page is), 2026-12-17: "Agree on
everything let's do it"; of live reads, the same day: "For the live, I'm okay to start with 2 for now" (Deephaven's own
JS library, with the follow-up of the plan's section 5 at the end). Each question under "Before the user" carries its
answer.

## The problem

After phase 2, `main` can plan a query for a Deephaven server and a browser session can send it and read its rows,
proven on every pull request against a real 43.1 server. No page uses it: a grid on a Deephaven runtime still refuses
its plan by name, nothing follows a result live, and the trading desk's data space has no Deephaven context. The
Deephaven line (`claude/deephaven-3-browser`, draft PR #204) has all three. Phase 1 already landed the places they plug
into: where a grid's rows run is chosen by its runtime's connections (`datacube/src/runtime-engines.ts`: "a runtime on a
server of its own is routed here when that server lands"), and live grids and charts run on the tab's DuckDB.

## The rulings it rests on

- The landing plan (the user, 2026-12-17): phase 3 is the engine chosen by the connection, grids, windows and live,
  and the data space's Deephaven context; it is a port; nothing ruled out lands; no dead half lands (its section 6).
- The plan's ruling 4 and the user's word on live reads (above): an ordinary read is lite's own code over Deephaven's
  Apache 2.0 protocol; a live read follows a table with Deephaven's own JS library, which the page loads at run time
  from the user's own server (`<server>/jsapi/dh-core.js`) and which no artifact of lite's carries. Whether lite builds
  its own live reader is the plan's follow-up at the end (its section 5), not this phase.
- The user's ruling of 2026-11-16, on `main` since phase 2's unit 4 (`docs/decisions/the-invariants.md`), as
  amended 2026-12-18 ("Yes write the amendment and then implement it"): a runtime sends only the plan's statements;
  its driver sends its protocol's own messages (sign in, keep alive, read, release, close), which decide no answer.
  The driver chooses only when (a table's release; its rows fetched once or followed live). Publishing a result for
  the live reader is such a message: the session's driver writes it (`deephaven.ts` `publishOf`), in no plan.
- The plan's section 3: between phases 3 and 5 a grid reads its base inline. The shared base (`server-base.ts`) is
  phase 5, a build.
- `AGENTS.md`: the execution tenet (the database does the work), invariant 4 (what has no shape is refused by name), a
  guard's pin moves only with a dated note, a page's download budget moves on the user's word, no PR adds a known red.

## The approach

**Port, in two units, each its own pull request off `main` with its own CI run and independent audit.** In order:

1. **The engine and the live reader** (`engine-client`): `deephaven-engine.ts` (the engine a page is handed: one
   session a server, a reader a grid, a result fetched once or followed), `deephaven-live.ts` and its door
   (`doors/deephaven.ts`, `doors/deephaven-api.ts`: the one place Deephaven's JS library is loaded, from the server),
   the pieces of the session that phase 2 left on the branch because only these call them (publishing a table under a
   shared name for the live reader to open, telling a reader a result's export while the server makes it, the counts,
   and saying that the server forgot the session, on which the engine signs in again), and the reader's live half
   (`deephaven-rows.ts`: a followed table's rows; an open record's end shown as Deephaven holds it, 2262, as an
   ordinary read shows it, where the Deephaven line read it back as 9999-12-31: the user, 2026-12-18, "Show real date
   yes").
   Not in it: the check of what a server holds when a runtime connects (`deephaven-held.ts`, phase 4) and the shared
   base (phase 5). Proof, with no server: the session's test, the rows' test, and a test of the engine written for
   this unit over stand-ins for the server and for the library (the Deephaven line has no test of the engine alone:
   there it is proven only by pages on a real server, the risk demo's and the desk's). And on a real 43.1 server, in
   every pull request's `deephaven` lane beside the corpus, `//datacube:deephaven_test`: the tab's planner, session,
   live reader and followed rows' reader, driven one by one as on the line (76 checks, the engine in none of them), and
   three checks written for this unit that drive the engine through its door. The test seeds its rows through the
   server's console with the server's own library, loaded by the same door: no second load, no copy.
2. **DataCube on it** (`datacube`): a runtime whose connection is a Deephaven server runs its grids there
   (`runtime-connections.ts`, `runtime-engines.ts`, `deephaven-grids.ts`, fetched as a chunk of its own when a model
   names a server), its grids' windows and live results; and the trading desk's data space gains its Deephaven
   context beside the tab's, so Run on offers it: the server's two connections, a runtime and the context, and
   nothing that loads (the desk's Kafka connection, its drop of positions and its deployment to the server are
   phase 4's). Each grid's queries read their base as written. That is a trim, not a redesign (found while porting,
   2026-12-18): on the line the base kept on the server is itself interim (`server-base.ts` makes none there: "every
   query reads its base as written -- no base on the server"), so a grid without it answers as the line's does, for
   one grid, for several over one base (each its own reader of the one session) and for a followed result; what is
   left for phase 5 with it is the bases' bookkeeping (the counts a test reads, the warming of a base ahead of a
   grid). Proof: DataCube's own tests of the routing, no server; and on the
   real server, the corpus test's second half: the desk's 23 screens each answering what DuckDB answers to the same
   call, their tables put on the server by the test's own start script (loading data by the product is phase 4). That
   half sends each screen's plan with the session, as the corpus does: it does not go through `deephaven-grids.ts` or
   the engine; one check of `//datacube:deephaven_test`, written for this unit, does (question 4 below). It is
   stacked on the market demo's unit (phase 1), whose model the desk's screens read.

**Refused by name until its phase:** a deployment to a Deephaven server and everything that loads one (phase 4); a
grid's base kept once on the server (phase 5: a grid reads its base inline).

## What it will not do

- Load data into a Deephaven server, make its tables at start, or check them on connect (phase 4); share a base
  (phase 5).
- Bundle, vendor or re-host Deephaven's JS library, or fall back to another reader where the server does not serve
  it: a live read on such a server is refused by name.
- Move a query's answer on DuckDB, skip a test, or add a known red.

## The proof

- Each unit's pull request: `gates green`, and the checks its commit message names.
- The `deephaven` lane of every pull request, on Linux x86-64: the corpus (phase 2), `//datacube:deephaven_test`
  (unit 1, with its three checks of the engine; unit 2, with its one check of a grid routed by its connection), the
  desk's 23 screens against DuckDB (unit 2).
- The pages' download budgets, measured in unit 2 (2026-12-18, Linux x86-64; again the same day once the statement
  design's amendment was carried up under it): the Deephaven grids' code and the engine under it are a chunk of their
  own, 12,465 bytes gzipped, fetched only when a model names a server (`datacube/test/bundle-budget.test.ts` holds
  that); the routing's chunk, fetched with a page's first model, goes from 1,569 to 2,125. The grid page's first
  download still grows, 451,609 to 452,039 bytes gzipped (+430), which is 339 over its budget of 451,700; the engine
  page's (435,078) does not move, nor did the notebook's module (464,154, measured before the carry-up, which changed
  none of its code). The grid page's budget rises to 452,100 on the user's word (question 5). Measured again over the
  merge of `main`'s market demo, whose screens are a chunk of their own, and over the audit's fixes: 452,058
  (2026-12-19).

## Before the user

1. **This page.** Is cutting phase 3 into these two units, in this order, the way to land it? **Answered**, the user,
   2026-12-19: "3 - land yes".
2. **The real-server tests that start the old risk demo wait for phase 4.** The cube, board, flat, walkthrough and
   record tests and three benches start the old risk demo's server script (the plan's section 6a, item 2). Recommended
   there: they move onto the market demo's tables in phase 4, and the risk demo is dropped then. So they are not in
   this phase; its real-server proof is the two tests above. **Answered:** they move in phase 5 instead, which builds
   what they test: phase 4's design, signed by the user on 2026-12-19 ("1-4 yes"), with phase 5's two moves no test
   had yet (a change on the server through the market feed, and a market of 100,000 rows); the risk demo is deleted
   only once every one of its tests passes on the market's tables (the same answer).
3. **"Run on pressed in a real page" moves to phase 4.** The plan's table gives it as phase 3's proof, but the page
   that presses it on a Deephaven server (the desk test) starts its server through the Kafka door and the loader,
   which are phase 4's (the plan's section 6a, item 3). In this phase Run on's Deephaven choice is proven by
   DataCube's own tests and by the desk's screens answering on the server. Recommended: yes. **Answered**, the user,
   2026-12-19: "proof okay".
4. **A grid's rows through the Deephaven grids' code, on a real server, are proven by no test of this phase as the line
   has them.** Found while porting unit 1 (2026-12-18): on the line, every real-server test that runs a grid through
   `deephaven-grids.ts` starts the risk demo or the desk's loader (questions 2 and 3: phase 4); the corpus test's two
   halves send plans with the session. Unit 1 closes the engine's part of the gap with three checks of its own.
   Recommended: unit 2 adds one real-server check of a grid on a Deephaven runtime to the same test (a grid's host
   routed by its connection, its view followed), written new, so the routing is not on `main` unproven until phase 4.
   **Answered**, the user, 2026-12-19: "proof okay". Unit 2 has it (2026-12-18): a grid whose runtime names the server,
   routed by `RuntimeEngines`, read once, then followed, a window of it read, and told its table's changes.
5. **The grid page's download budget would have to rise by 339 bytes** (451,700, 91 bytes above what the page measures
   without unit 2; with it the page measures 452,039). The Deephaven code itself is not in the first page. Of the 430
   bytes: about 280 are the bundler's (one small module the first page already loads, the warehouse session's end, is
   now written as a file of its own, because the new chunk shares its neighbours and not it: no new code); about 80 are
   the page's own new lines (the key vault read from the page's configuration, the planner's module handed to the
   routing, the fetch of the grids' chunk); about 70 are helpers of two shared modules that only the Deephaven chunk
   calls, kept in the files the first page already loads. Nothing honest takes 339 off: the line's own saving at its
   tip, removing the by-name refusal of a statement sent as text that phase 2 keeps, is about 60 (58 measured on phase
   2's page). Recommended: raise the grid page's budget to 452,100 with a dated note (the line's own figure for the same
   page).
   **Answered** (the user, 2026-12-18): "Budget is fine to raise". Raised in unit 2, with its note.
6. **Until phase 4 the desk's Deephaven context reads only a server that already holds the desk's tables.** Run on
   offers "Deephaven (localhost:10000)" beside the tab's context from unit 2 on, and nothing of lite's loads that
   server before phase 4 (the test's own start script does, for the proof). A page whose configuration names no key
   for it is refused by name; a server without the tables answers with the server's own refusal. Recommended: land it
   so, as the plan's phase 3 has it; the alternative is to hold the context back until phase 4 and prove the routing
   with the test's own model alone. **Answered**, the user, 2026-12-19: "3 - land yes, proof okay" (asked with this as
   the phase's downside, phase 4 landing with it).
7. **The desk's screens bring one tolerance to `main`.** The second half of the corpus test holds each of the 23
   screens to DuckDB's answer as the corpus's judge compares it, but one column of one (`stock(0.1)`'s `ema`, a
   float's moving average), held to its last digits (within 1e-13 of the value) and counted as known (1 on the real
   server, 2026-12-18): the user's ruling of 2026-12-11 on the line ("Register row is good if small deviation"; the
   register's row for ema). Recommended: it stands on `main` as ruled.
   **Answered** (the user, 2026-12-18): "movingAvg yes".

## Tier and landing

Tier 2 in part (a guard's lists, the `deephaven` lane), the rest TypeScript and its tests. Two pull requests off `main`,
one a unit, each audited and merged by the merge flow, after phase 2's five units; unit 2 also after phase 1's market
demo.
