# Deephaven's landing, phase 1: what needs no Deephaven, cut from the branch onto `main` in units (2026-12-17)

**Signed off:** the user, 2026-12-17: "Agree on everything let's do it" (the landing plan,
`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`, whose phase 1 this page is). Of the built stack as described to them,
2026-12-18: "Land the slow ema yes", "Accept the page growth yes", "Branches and draft PRs yes".

## The problem

The Deephaven line lives on one branch (`claude/deephaven-3-browser`, draft PR #204): 481 files off `main` when the
ledger assigned them (2026-12-17), never landed. A large part of it needs no Deephaven server: the lakehouse's connections, ingests, deployments and data
products; live tables in a browser tab's DuckDB; a data space's "Run on"; a project's released versions; the trading
desk's corpus and the desk itself, simulated in the tab. Built as one stack on `main` (draft PR #335, 2026-12-18) it is
346 files, too large to review as one change, and the branch's files carry later phases' lines beside phase 1's.

## The rulings it rests on

- The landing plan (the user, 2026-12-17): every feature of the branch becomes a real feature of `main`, in phases;
  phase 1 is everything that needs no Deephaven; ported code is cut from the branch, built code gets its own design.
- The plan's ruling 3 as amended (the user, 2026-12-17, "5 okay"): the stress corpus lands as the branch has it,
  alone and last, in one pull request that changes no product file, with the proof that the branch's generator writes
  `main`'s files byte for byte.
  - **Amended 2026-12-19, by the corpus unit's review (PR #343):** the pull request changes one shipped file,
    `datacube/src/stress-markets.ts`, and, through the trading model, the released site's markets project. The
    corpus's own store requires both, and the markets test holds the DataCube file to that store. The user, asked
    whether both may change there: "7 yes accept".
- The register's rows the user ruled on the branch (2026-11-15 and after): each lands with the code it records.
- `AGENTS.md`: a guard's pin moves only with a dated note; no PR adds a known red; a test's answer that moves goes to
  the user first; invariant 4 (a connection no query runs on is refused by name, not defaulted).

## The approach

**Port, not build.** No mechanism is designed here: each is as it was built and ruled on the branch, in the documents
its code cites (`docs/DEPLOYMENT_DESIGN_2026_11_14.md`, `docs/DUCKDB_LIVE_2026_10_25.md`,
`docs/ONE_CONNECTION_DESK_2026_10_28.md`, `docs/DESK_DATA_ROADMAP_2026_10_29.md`,
`docs/DEEPHAVEN_TABLES_AND_SOURCES_2026_10_29.md`, `docs/DEEPHAVEN_PLAN_2026_10_22.md`, which land with the first
unit that cites them). Each unit is cut from the branch with every Deephaven part taken out (its connection type and
sign-in, dialect, wire, loader, door, engine and vault), and is its own pull request off `main` with its own CI run and
independent audit. The units, in landing order:

1. **`ema`**: its own design, `docs/designs/2026-12-11-ema.md` (it lands with that unit).
2. **The compiler's key through a join:** a fix with its own test (`StackBuilder.demandForKeys`): two sibling hops
   off a navigation pinned to a set. Independent of the others; the corpus needs it.
3. **The lakehouse's connections:** Kafka, Files and Simulated, three connection types no query runs on, lite's own,
   each refused by name on legend-engine's surface and wherever a plan or a dialect is asked of one. A runtime may
   bind one beside a database; a query that reads a store bound to one is refused by name.
4. **The lakehouse and the tab's machinery, one unit** (the ingest plans' door lands whole: Java, WebAssembly, the
   native library, Python and the browser's client): `###Lakehouse` ingests and deployments, `###DataProduct`; an
   ingest's plans; a deployment's checks for a tab; live tables in the tab's DuckDB with the grids, charts and feeds
   that follow them; "Run on"; released versions; windowed reads as an optional capability no engine has yet.
5. **The stress corpus,** alone: the desk's tables, joins, day and 26 trader services. As it landed (2026-12-19), it
   changes one shipped file, `datacube/src/stress-markets.ts`, and the released site's markets project, where the
   signed text said "changing no product file": the user's "7 yes accept", the amendment under "The rulings it rests
   on".
6. **The market demo:** the trading desk as an example of DataCube's, its market simulated in the tab and landed in
   the tab's DuckDB by the model's own ingests and deployment.

**The order of units 5 and 6** (ruled by the user, 2026-12-18: "7 - yes", asked: "Corpus before the demo, with two
failing services", its order and its failures as this paragraph has them, "Recommended: yes to both."). The plan's
ruling 3 said the corpus lands alone and last. The market demo's model reads the corpus's trading model, so the corpus
is fifth and the demo sixth, and the corpus's two new failing services (`TF_TradeScalars`, `TF_PrintScalars`) land as
they are, to be fixed with `main`'s four of the same `substring` cause. A third, `TF_TapeEma`, fails on H2 alone, where
lite's `ema` has no spelling by design, and lands so: the user, 2026-12-19, asked whether it may: "6 okay".

A pull's `schedule=` stays as the declaration that makes an ingest a pull; nothing runs a schedule, and a deployment
that would have to land one refuses it by name (the plan's section 6, first item).

## What it will not do

- Nothing of Deephaven's: no connection type, dialect, wire, driver, loader or lane (phases 2 to 4).
- No answer of `main`'s corpus moves before the corpus's own unit; `StressServiceSuitesTest.MIN_PASS` is not moved.
- PR #214's parked work stays off `main`.
- No refusal by name, in the tab's text engines, of a plan that carries a Deephaven request (phase 2's question).

## The proof

- Each unit's pull request: `gates green`, and the checks its commit message names.
- The compiler's fix: its test fails without it and passes with it; `main`'s corpus answers the same with it (5,696
  pass, 379 fail, the same services).
- The corpus: `docs/records/deephaven-corpus-2026-12-17/` (the generator's neutrality, 23 of 23 files; every service
  answering as on the branch, 5,809 pass and 381 fail on DuckDB, the two new failures in `main`'s substring bucket).
  As it landed (PR #343, 2026-12-19): 5,810 pass and 380 fail on DuckDB, and 5,722 and 468 on H2, since `main`'s
  product fixed one service, `UO_LiteralListIn`; the third new failure, `TF_TapeEma`, on H2 alone ("6 okay").
- The desk: `//datacube:verify_live_desk_test`, ten tabs drawn and ticking with nothing asked of the network.
- The pages' download budgets, measured and accepted by the user (2026-12-18): the grid page 440,700 to 451,700,
  the engine page 426,250 to 435,250, a notebook's cube 454,600 to 464,300.

## Tier and landing

Tier 2 (`core/`, the build, the guards). Six pull requests off `main`, one a unit, each audited at xhigh at most and
merged by the merge flow. Units 1 to 3 are independent; 4 follows 3; 5 and 6 follow 1, 2 and 4, in the order the
user rules. No label is a condition; the other platforms are the nightly's.
