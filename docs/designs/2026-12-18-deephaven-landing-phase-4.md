# Deephaven's landing, phase 4: loading data into Deephaven, cut from the branch onto `main` in units (2026-12-18)

**Signed off:** the user, 2026-12-19: "1-4 yes", to signing this page with the licence said in the documentation and
warned of where lite makes tables on a user's server (question 1), and the risk demo's tests moving with phase 5
(question 2); before it, the same day: "Yes for license say so in documents, and put huge warnings in anywhere that
defines input tables? Does that makes sense/is that possible?", and of loading, "phase 4 I hope uses exclusively ingest
to do loading?", answered yes: every table the loader makes is an ingest's, from its topic or its delivered file, and a
table no ingest makes is refused. Each question under "Before the user" carries its answer. What it rests on: the
landing plan (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`, the user, 2026-12-17: "Agree on everything let's do it"),
whose phase 4 is "deployment to Deephaven, the loader, topics, check on connect, input tables, the market demo from
models", a port with one build (D8's setting), proven by "the market, feed and door lanes"; and the user, 2026-12-18, of
phases 3 and 4: "Land together yes".

## The problem

After phase 3 a grid on a Deephaven runtime runs there, but nothing of lite's puts the desk's tables on a server:
phase 3's proof starts its server with tables its test's own script makes. The Deephaven line
(`claude/deephaven-3-browser`) has the rest, each part green on a real 43.1 server (2026-12-17, all seven lanes):

- **a deployment planned for a server**: its tables, their columns and how each is kept, as data the server reads
  (`DeephavenLoad`, version 1), from the deployment element `main` has;
- **the Legend loader** (`core/src/main/deephaven/legend-loader.groovy`): lite's own Groovy, which the user's server
  runs to make each table from its Kafka topic or delivered file, check it against the plan, and publish it;
- **lite's Kafka door**: a small broker of lite's own in Node, which serves the market world's topics in tests and
  demos (no Kafka client library);
- **the check on connect**: a runtime refuses a server that does not hold what its deployment lands (lite's addition,
  the user, 2026-11-15: "Why not B? Seems like a great addition");
- **the market, feed, door and desk lanes**, the desk lane being DataCube on the desk with Run on pressed in a real page
  (phase 3's question 3, which waited for this phase).

The ledger gives phase 4 29 files. Seven more are its too, assigned to phases 2 and 3 and not landed by them
(`engine-client/src/deephaven-held.ts` and its test; the desk lane's `datacube/test/deephaven/desk.mjs`;
`market/desk-site.mjs`; `market/environments.mjs`; the tick and tree benches), with the pieces phases 1 to 3 cut
for it: `DeploymentPlanner`'s server half, the planner's `deephaven` door on its five surfaces (`Boundary` in the
WebAssembly planner, the native and Python planners, the planner protocol, DataCube's planner), and the desk model's
Kafka connection, drop location and deployment to the server.

## The rulings it rests on

- The landing plan: a port; nothing ruled out lands; no dead half lands; ruling 4 (nothing of Deephaven's is linked or
  shipped: the loader is lite's own code, which the user's server runs and which calls that server's API).
- The statement design as amended (the user, 2026-12-18: "Yes write the amendment and then implement it"): a held
  table is read by its own request (`PlanJson.requestJson`), so the check on connect is adapted to it, not copied (on
  the line it reads the old request lists).
- D8 (`docs/DEEPHAVEN_END_TO_END_PLAN_2026_12_10.md`): the landing plan's section 7 brings D8's setting to the user
  before it is built, and it lands before any write reaches a server: question 1.
- `AGENTS.md`: a guard's pin moves only with a dated note; no PR adds a known red; a test's answer that moves goes to
  the user first.

## The approach

**Port, in four units, stacked on phase 3's unit 2 (#354).** Each is its own pull request with its own CI run and
independent audit; all of them merge with phase 3's two, after phases 1 and 2.

1. **A deployment's plan for a server, no server needed.** The dialect's two hooks (tables made when a server starts;
   a column's Java type); `IngestTopics`' columns; `DeephavenLoad`; `DeploymentPlanner`'s server half, merged with what
   `main` rewrote beside it (`landsHostLoads`, `paired()`), not copied; the planner's `deephaven` door (plan, validate,
   topics, holds) on its five surfaces; the desk model's `market::Kafka`, `market::PositionsDrop` and
   `market::DeskOnDeephaven`. Proof: the core lane (`DeploymentPlannerTest`, `IngestTopicsTest`,
   `PlannerSurfaceTest`) and the surfaces' own tests.
2. **Lite's Kafka door, no server needed.** The door, the market world's feed and its delivered files, and
   `//datacube:market_feed`; the line's spike of the door (`experiments/kafka-door-spike/`) lands as its record.
   Proof: `//datacube:kafka_door_test`.
3. **The loader and the check on connect, on a real server.** `legend-loader.groovy` (`//core:deephaven_loader`),
   the install, the desk's server for tests; the check on connect, its held tables read by their requests; the door,
   market and feed lanes on phase 2's `:deephaven_fixture` (the line's two copies of it are not ported). Proof:
   `deephaven_door_test` (every table made from the plan, typed as declared, every appended row read once),
   `deephaven_market_test` (25 checks: a deployment of a table the install never landed is refused, naming it),
   `deephaven_feed_test` (3), `deephaven_held_test`. With them, the licence's warnings (question 1's answer): at the
   loader's top and in the server's log each time it makes tables, printed by the install, and at the top of a page
   for the people who bring a server, `docs/USING_DEEPHAVEN.md`.
4. **The desk on a real server.** The desk lane (`deephaven_desk_test`, 36 checks), its own job in the `deephaven`
   lane so the run's wall time does not grow (541 s in the line's one CI round); the hand tool
   `//datacube:deephaven_desk`, fixed (on the line it throws on every run: two names its edit of 2026-11-15 left
   undeclared); the tick and tree benches, by hand.

## What it will not do

- **A plan's own rows stay refused on Deephaven.** The loader lands a deployment's tables from their topics and files,
  never a query's own rows (`Deephaven.deliver` and `csvLoad` refuse them by name, on the line too). The phase 2
  design's record "refused by name until phase 4" says more than the line does: running a test's rows on Deephaven
  is the Java Deephaven runtime's step (`docs/DEPLOYMENT_DESIGN_2026_11_14.md` §15.7, item 2), after this plan.
- **Deephaven's own input tables**, those phase 2's DDL writes (DH15): writing rows into them is not built on the
  line, and phase 4 makes none. The licence's warnings (question 1) are about the tables the loader makes.
- **The old risk demo's tests** (cube, board, flat, walkthrough, record, and three benches) drive pages built on the
  shared base (`datacube/src/server-base.ts`, phase 5), and on the line its checks fail (cube 16 of 22, board 20 of 23,
  last run 2026-12-11: `docs/records/deephaven-handoff-2026-12-17.md` on the line) because the base is phase 5's build.
  They move with phase 5, whose proof they are ("Cube 22/22, board 23/23"), onto the market demo's tables, and the risk
  demo is deleted only once they all pass there: question 2.

## Before the user

1. **D8: Deephaven's licence, its section 4.** Deephaven's community licence lets a firm use the server internally
   without limit, but forbids letting a third party define the schemas of its tables. Lite's deployments define the
   tables they make on the user's own server. (a) A deployment to Deephaven declares its use, and one that would let
   another party's model define tables is refused by name unless it declares a commercial Deephaven licence; (b) the
   documentation says it, and nothing in the product checks it. Recommended: (b). Lite is not a party to that
   licence (each user brings their own server), lite cannot tell whose model a project holds, so (a) would only be a
   box the deploying firm ticks, and a setting upstream does not have. Either way, Deephaven is asked in writing
   whether a program that calls a server's API, copying none of its code, is a derivative work (counsel's question).
   **Answered** (b), the user, 2026-12-19: "Yes for license say so in documents, and put huge warnings in anywhere that
   defines input tables?"; then "1-4 yes" to where. The licence's input tables include "source tables, or other input
   objects": every table lite's loader makes on a user's server is one, filled from a topic or a delivered file, its
   schema the deployment's model's (not the input tables of phase 2's DDL, DH15, which nothing makes yet: this page
   first said they were, and unit 3's first audit corrected it, 2026-12-19). Lite defines tables on a user's server in
   one place, the loader, so the warnings stand where it does: at the loader's top and in the server's log each time it
   makes tables, printed by the install, and at the top of `docs/USING_DEEPHAVEN.md`, the page for the people who bring
   a server. Not as the model is typed: lite's compiler has errors and no warnings, and a channel for them would be a
   design of its own. Not in lite's own server's log either, as first proposed: lite's server plans no deployment to
   Deephaven (the planner's `deephaven` request does, in the page and in the libraries, and the install sends its plan),
   so the install's notice stands at that moment (the user, 2026-12-19, answered: "License warning that's fine").
2. **The old risk demo's tests move with phase 5**, not phase 4 (phase 3's question 2 recommended phase 4): they test
   the shared base, which phase 5 builds. Recommended: yes. **Answered**, the user, 2026-12-19: "1-4 yes", with phase
   5's design taking the two moves no test had (a change on the server through the market's feed, and a market of
   100,000 rows) and the risk demo deleted only once every one of its tests passes on the market's tables.
3. **The grid page's budget** (found in unit 1's CI, 2026-12-19). The page asks its planner about a Deephaven server
   (a deployment's load plan, its topics, what a server holds when a grid connects) by one new request of the
   planner's protocol, `deephaven`: 43 bytes of the page every user downloads first, which measured 452,101 against
   its budget of 452,100. Units 2 to 4 add nothing to it. Recommended: raise it to 452,200, against moving the request
   into the code fetched when a model names a server (a second way for the page to reach its planner, to save 43
   bytes). **Answered**, the user, 2026-12-19: "Bump the download limits if needed": 452,200, with a dated note
   (`datacube/test/bundle-budget.test.ts`); the other pages' budgets hold.

## Tier and landing

Tier 2 in part (`core/`'s planner and dialect, the WebAssembly planner's surface, a guard's lists, the `deephaven`
lane), the rest TypeScript, Groovy and their tests. Four pull requests, stacked on #354, merged with phase 3's two
after phases 1 and 2 land.
