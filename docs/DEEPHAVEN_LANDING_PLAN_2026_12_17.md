# Deephaven on `main`: the landing plan (2026-12-17)

**Status: the plan of record for landing the Deephaven line.**
**Signed off:** the user, 2026-12-17: "Agree on everything let's do it".

It replaces §4 ("The PRs, in order") of `docs/DEEPHAVEN_END_TO_END_PLAN_2026_12_10.md` and the unsigned design of
PR #209. That plan's decisions D1 to D16 stand where this page does not restate them, and so does every ruling in
`docs/DEEPHAVEN_RUN_SIDE_2026_11_16.md` §13. Progress is not kept here: it is the ledger (§3) and the open pull
requests.

On `main` since phase 1's first ported unit (2026-12-18). A document this page names that `main` does not hold yet
(the ledger, the end-to-end and run-side plans, the reader's, the statement's and the base's designs, the corpus's
record) is on `claude/deephaven-3-browser` and lands with its phase.

## 1. The goal

Every feature built on `claude/deephaven-3-browser` becomes a real feature of the product on `main`, in phases that each
end with something working and a CI lane proving it. The user, 2026-12-17: "we want all the 'features' we built on the
branch to be real features on main in the product. It's okay to scope phases but we cant just ignore features like
shared datasets and loading data". A feature is removed only after it is discussed with the user (§6).

## 2. The method

- **The branch stays the working whole.** `main` is merged into it now and after each landing, so its difference from
  `main` only shrinks. A mechanism that is rebuilt is proven there, against the desk, before it is cut for `main`.
- **A ledger of the whole branch** (§3). Every file the branch changes is assigned to a package of a phase. The work is
  done when the branch's difference from `main` is empty.
- **Real-server lanes in CI from the start:** on the branch's pull request first, then on every pull request to `main`
  once the dialect lands, after a few trial nights. *Amended 2026-12-18*, the user, asked how many trial nights: "17
  we need to get it in to PR CI without increasing wall time": every pull request runs the first real-server test
  from its landing (phase 2's unit 5), in a job of its own beside the others, and no trial nights come first.
- **Port or build, said per package.** Ported code is cut from the branch. Built code gets a one-page design in
  `docs/designs/`, signed by the user before the work starts.
- **Nothing ruled out lands.** Deephaven's steps packed into one statement's text (the run-side document's "drift"), and
  the parked work of PR #214, stay off `main`.

## 3. The phases

| Phase | What becomes real on `main` | Port or build | Proof in CI |
|---|---|---|---|
| 0. Ground | The branch merged with `main`; the real-server lanes wired; the ledger; three spikes | n/a | The branch's pull request green, the real-server lanes included |
| 1. Everything that needs no Deephaven | Connections, data products, ingest and milestoning, deployment to the tab, live DuckDB and live grids, the market simulator, the trading desk in the tab, the data space and its Run on switch, charts, intraday grains, menus, depot, releases and vault, the trader corpus, `ema` | Port | The live desk test, the stress suites, DataCube's tests |
| 2. Deephaven as a database | The wire, the dialect, the browser driver, lite's own reader of rows, Deephaven 43 | Port; build the plan's own statement node and the reader | The stress corpus on a real server |
| 3. DataCube on Deephaven | The engine chosen by the connection, grids, windows, live; the data space's Deephaven context runs | Port | The desk's 23 screens equal DuckDB's; Run on pressed in a real page |
| 4. Loading data into Deephaven | Deployment to Deephaven, the loader, topics, check on connect, input tables, the market demo from models | Port; build D8's setting | The market, feed and door lanes |
| 5. Shared datasets | A grid's base kept once on the server and read by every grid over it; a grid runs the whole plan | Build, as ruled 2026-11-16 | Cube 22/22, board 23/23, the gesture budgets |
| 6. The Lakehouse end to end | `#I{}` and `#P{}` reads, history, access points as views, materialized views, the cloud databases, barriers, data quality rules | Build; its design is `docs/designs/2026-12-22-lakehouse-end-to-end.md` | What its design names |

Phases 1 and 2 run in parallel, then 3, then 4 and 5 in parallel. Between phases 3 and 5 a grid reads its base inline,
which the branch's lanes already pass. Phase 6 was added on 2026-12-19 (the user: "1-4 yes", its third item): what
phase 5 shares lives in one tab's session, and a dataset everyone reads is the model's to declare, so it is a phase,
with its own design, after phase 5. The user widened it on 2026-12-22 to every Lakehouse construct, on most databases
(`docs/designs/2026-12-22-lakehouse-end-to-end.md`); the materialized views are its step 4.

**Two units of their own after phase 1**, neither the Deephaven line's (the user, 2026-12-18), each from its own
design: querying a data product, its model access group and its access points, from a query, Query and DataCube
(`docs/designs/2026-12-18-querying-data-products.md`; "Data product yes", its design signed 2026-12-19: "2 - A yes",
its question answered again the same day, "Dataproducts yes", once its upstream fact was corrected; on `main` with
#355); and a snapshot that keeps history (§5a; "Snapshot follow up yes").

**The ledger** is `docs/records/deephaven-landing-ledger/` (phase 0): one row a file of the branch's difference from
`main`, its phase and package, checked by a script that fails on a file with no row.

**The three spikes of phase 0**, each ending in a design for the user's signature: reading Deephaven 43's rows with
lite's own reader; the plan's statement node for Deephaven's steps; and the base's identity (every grid over one base
must plan the identical step).

## 4. The rulings of 2026-12-17

1. **The shape above.** The user: "Yes on 1-2-3", then "Agree on everything let's do it".
2. **Real-server lanes run in CI** (the end-to-end plan's D11): the same words.
3. **The corpus keeps `main`'s generated files.** The trader services and the desk's sources are added as new files,
   so no existing answer moves. Whether that builds is the first thing phase 1 proves; if it does not, it comes back
   to the user before any answer moves.
   - **Amended 2026-12-17, the measurement in:** it does not build that way. The desk's three tables and nine joins
     change how the generator deals its rows, and 1,546 of `main`'s 5,522 expected answers differ
     (`docs/records/deephaven-corpus-2026-12-17/`). Offered three ways, the user: "5 okay", to the first: **the corpus
     lands as the branch has it, alone and last**, in one pull request that changes no product file and carries the
     proof that the branch's generator, run over `main`'s sources with the desk's own additions switched off, writes
     `main`'s files byte for byte (run 2026-12-17: 23 of 23 files, with three switches, the record's last section).
     Until then every package lands green against `main`'s corpus unchanged.
   - **Amended 2026-12-19, by the corpus unit's review (PR #343):** the pull request changes one shipped file,
     `datacube/src/stress-markets.ts`, and, through the trading model, the released site's markets project, both of
     which the corpus's own store requires. The user, asked whether both may change there: "7 yes accept". Its order
     ("alone, last but one") is §6b's "7 - yes".
4. **The reader.**
   - **Ordinary reads are lite's own**, over Deephaven's Apache 2.0 protocol only, in every runtime.
   - **Live reads use Deephaven's own JS library for now**, loaded at run time from the server the user brings, never
     bundled. The user: "For the live, I'm okay to start with 2 for now" (read as two readers in the browser: lite's
     own and Deephaven's).
   - **Lite's own code may call Deephaven's API on the server the user brought, with nothing of Deephaven shipped.**
     This covers the JS library and the loader script (`core/src/main/deephaven/legend-loader.groovy`, which calls
     Deephaven's Kafka and CSV classes inside the user's server). No Deephaven jar or script joins a product artifact.
   - One shared piece turns raw values into lite's values on both paths, with a test that both return the same rows.

## 5. The follow-up at the end (the user, 2026-12-17)

"let's put a follow-up at the end to revist if we can build our own live JS push mechanism clean-room from apache 2
protocol or we just keep deephaven one forever for JS/Python/Java and make users download from DeepHaven directly for
python and java - I wonder for python if it can also be dynamic from server". And: "DeepHaven was also thinking to
make their client libs also apache 2 in future releases so this might all be mute point".

After phase 5, one page for the user answering:
- Can a live client be written from the Apache 2.0 material alone (the protocol definitions and the Barrage format),
  without reading Deephaven's own client code, and what would it cost?
- Or do the three runtimes keep Deephaven's own clients, which a user downloads from Deephaven for Python and Java?
- Can Python load Deephaven's client from the server at run time, as the browser does?
- What licence do Deephaven's client libraries carry by then?

## 5a. A second follow-up: a snapshot that keeps history (the user, 2026-12-18)

"snapshot should update all the open rows to closed and then insert new to keep history similar to type 2 dimensions,
if thats not easy we can do as follow up". On `main` a snapshot replaces the table (an appended one emptied first), so
the rows of the snapshot before are gone. Keeping them is the history tier's landing
(`docs/DEPLOYMENT_DESIGN_2026_11_14.md` §5): every open row closed, the new set inserted as open, readers filtered to
the open rows, for a keyed table and an appended one. **No phase of this plan builds it,** and the ruled order
(§15.7 of that design, 2026-11-16; the end-to-end plan's D13) puts the lake and history last of the phases after this
plan: after the Java Deephaven runtime, materialized views, data products served and production readiness. **It is
built sooner,** as a unit of its own after phase 1 lands, from its own design (the user, 2026-12-18: "Snapshot follow
up yes"). Since 2026-12-22 it is step 2 of phase 6 (`docs/designs/2026-12-22-lakehouse-end-to-end.md`).

## 6. Four things questioned, and their defaults

The user agreed to these on 2026-12-17. Each is settled in its own package, and comes back to the user only if the
evidence there goes against the default.

- **`schedule=` on an ingest** is parsed and nothing runs it. Default: refused by name until a scheduler exists.
  - **As built in the stack, 2026-12-18:** the word stays as the declaration that makes an ingest a pull, and a
    deployment that would have to land one refuses it by name (phase 1's signed design, which says so). It reaches
    `main` with the lakehouse's unit.
- **Parameters on Deephaven** are half-built: the dialect has the code and the planner refuses every parameterised
  plan. Default: finished in phase 2 if the desk's screens need them; otherwise the unused half is removed. No dead
  half lands.
  - **Settled 2026-12-18: removed on the branch.** No screen of the desk and no service of the corpus on a real
    server needed one (each parameterised plan was refused and the lanes passed). The dialect now refuses a plan
    parameter by name where it meets it (`DeephavenDialectTest.aPlanParameterIsRefusedByName`); the parameters
    table, its join and the wire's refusal of that table are gone. The branch's real-server lanes are the proof.
- **The old risk demo's server script** calls Deephaven's internal classes. Default: dropped if the market demo
  replaced it.
  - **Answered 2026-12-19** (the user: "1-4 yes", its second item): it is deleted in phase 5, and only once every one of
    its tests passes on the market demo's tables (phase 5's design,
    `docs/designs/2026-12-18-deephaven-landing-phase-5.md`).
- **DuckDB's shared-subtrees pass** conflicts with the lean SQL design `main` signed since
  (`docs/designs/2026-12-15-ts-lean-sql-three-homes.md`). Default: re-measured; it lands only if the desk still needs
  it, in a form that design allows.

## 6a. What the ledger found (2026-12-17)

The ledger assigned all 481 files. Six things it found change how the phases are cut; none changes what lands. Each
is settled where it says, and the ones marked "to the user" are not decided here.

1. **Phases 1 and 2 to 4 share files.** 45 of phase 1's files carry a later phase's lines: `DeploymentPlanner` plans
   for the tab and for Deephaven; the desk's one `environments.pure` declares both contexts; the planner's doors
   `ingestPlans` and `deephaven` sit side by side in eleven files; the tab's live runtimes are routed through the
   files that choose an engine by its connection. So phase 1 cuts those files by their lines, the engine-by-connection
   files move to phase 1, and the desk's data space lands with the tab's context and gains Deephaven's in phase 3.
2. **The old risk demo is not replaced** (§6's third item). The cube, board, flat, walkthrough and record lanes and
   three benches start it, and phase 5's proof runs on it. Recommended: those lanes move onto the market demo's tables
   in phase 4, and the risk demo is dropped then. To the user if a lane cannot move. **Answered 2026-12-19** (the user:
   "1-4 yes", its second item): the lanes move in phase 5, with the two things no market test does yet (a change made
   through the market's feed while a grid shows it, and a world of 100,000 positions), and the risk demo is deleted
   only once their every test passes there.
3. **Three lanes prove a later phase than the table gives them.** The Deephaven desk lane starts its server through
   the Kafka door and the loader, so it is phase 4's proof. Phase 3's proof is the corpus lane's second half (the
   desk's screens equal DuckDB's). `//datacube:deephaven_test` reads with the live reader, so it runs from phase 3.
4. **The corpus is edited in place** (ruling 3). Seventeen hand-written stress sources change (`30-store.pure` moves
   the desk's tables into ingests; thirteen files gain `_Latest` filters) and ten generated files are regenerated.
   Phase 1's first package measures whether `main`'s corpus can stay as it is with the desk's sources beside it. To
   the user, with the evidence, before any answer moves.
5. **PR #214's parked work is wider than one file**: the whole difference of `StoreResolver.java` and its test. One
   independent fix rode in with it (`ClassSorts.java`, `sortBy` then `reverse`). To the user: whether that fix lands
   alone.
6. **The shared base is one file with no test of its own** (`datacube/src/server-base.ts`); only the risk demo's
   pages exercise it. Phase 5 is a build, as planned, and its proof moves with item 2.

The rows the ledger was least sure of are `docs/records/deephaven-landing-ledger/UNSURE.md`.

## 6b. Progress (2026-12-18, 2026-12-19)

- **Phase 0 is done.** The branch is merged with `main`, its real-server lanes run in CI, the ledger assigns every
  file, and the three designs are written. The user, 2026-12-17: the reader's and the statement's signed ("1 okay",
  "2 okay"); the base's stays unsigned until phase 5 ("3 okay").
- **The test server is Deephaven 43.1** on the branch (the reader's design), and CI's seven real-server lanes pass on
  it.
- **The statement's request is built on the branch** (phase 2's first package, `p2-plan-node`): plan JSON version 63,
  as `docs/designs/2026-12-17-deephaven-statement-request.md` says, its last section what was built and what two
  guards found. Before the user: whether a piece of the plan that the tab alone reads counts as used
  (`EdgeOnlyDataTest`), and whether the tab's text engines should refuse a plan with a request at 136 bytes of every
  page's download.
- **Phase 1 is built** (2026-12-18), on `claude/beautiful-dirac-kiz6it` (draft PR 335): a stack of eight packages cut
  from the branch onto `main`, nothing of Deephaven's in it. Oldest first: `ema` (with its measurements,
  `docs/records/ema-forms-2026-12-17/`); the designs its code cites; the lakehouse's connections; the lakehouse; the
  tab's machinery; the compiler's key widened through a join, with its own test; the stress corpus; the market demo.
  The stack was `gates green` at 021065ff55 (2026-12-18; what lands is judged by each unit's own pull request); its
  packages were not each judged alone, and the lakehouse's is half of the ingest plans' door (the door lands whole,
  with its browser client). Cut alone for landing, the connections' unit was red on its first run for want of its
  share of the parser-equivalence declarations, added since (PR #339). The trading desk runs in the tab on the stack
  (`//datacube:verify_live_desk_test`: ten tabs drawn and ticking, nothing asked of the network).
- **What phase 1 found.** The corpus lands before the market demo, whose model reads the corpus's trading model:
  ruling 3's "alone and last" becomes "alone, last but one" (ruled since: below). The compiler's fix was inside the
  tab's package on the branch and is its own package: without it 1,046 of the corpus's services are refused, and it
  changes no answer of `main`'s corpus (5,696 pass and 379 fail either way). The corpus answers on `main`'s product as
  on the branch, service for service (5,809 pass, 381 fail); its two new failures (`TF_TradeScalars`,
  `TF_PrintScalars`) join `main`'s own substring bucket (`docs/records/deephaven-corpus-2026-12-17/README.md`).
- **The user, 2026-12-18:** "Land the slow ema yes", "Accept the page growth yes" (the grid page 440,700 to 451,700,
  the engine page 426,250 to 435,250, a notebook's cube 454,600 to 464,300), "Branches and draft PRs yes". Phase 1
  lands as six units, a pull request each, in the order of `docs/designs/2026-12-17-deephaven-landing-phase-1.md`.
- **What the units' reviews found, 2026-12-18.** The WebAssembly compile of the planner runs at the edge of its 2 GB
  heap on `main` (1,988 MB of 2,048 live after a full collection), and ran out on the connections' pull request: its
  own fix, PR #342, 2 GB to 3 GB. A `Snapshot`'s landing never replaced the whole set, on the branch or in the cut
  (the deployment design's §5, ruled 2026-11-15): fixed in the lakehouse's unit, with a test that lands two snapshots.
  One of the corpus's trader services calls `ema`, so ema lands before the corpus; the corpus before the market demo
  is ruled since (below).
- **The user, 2026-12-18, of the Kafka connection's register row** (kafka-connection: the type never had one on the
  branch): "1 yes". The connections' unit lands on it.
- **The user, 2026-12-18, of the lakehouse's review** (PR #341): "2 yes", asked: "Five existing tests expect
  different text. The tab's machinery lets a grid and a chart say more (periods down to seconds, a colour key, an
  hour grain), so five tests' expected refusal texts and one fixture change. No query's answer changes. Recommended:
  yes." What moved, test by test, is in that pull request's description; two of the five move something the question
  did not name (a chart threshold's colour pieces, each bounded where the first was open below; the markets
  project's files read from the releases index, not the page's configuration), told to the user with this round. "3
  yes" (a seventh document of the branch lands, `docs/DEEPHAVEN_TRADER_DEMOS_2026_10_24.md`, which the chart and
  grid code cites). "4 yes" (the `ingest-column-types` row, which cited no ruling: confirmed, and recorded in the
  row).
- **The user, 2026-12-18, of a snapshot read into a table** (asked of an appended table, which the branch appended
  to and the cut empties first): "snapshot should update all the open rows to closed and then insert new to keep
  history similar to type 2 dimensions, if thats not easy we can do as follow up". It is the history tier's landing,
  which the deployment design's §5 has for a keyed dataset ("every open row closed, the whole snapshot inserted as a
  new batch"), and the user's words now give it to an appended table too. It is not built: a dataset that keeps
  versions is refused by name on a live target, an appended table has no version columns to close, and every reader
  of such a table needs the open-version filter. So it is a follow-up (§5a), built with the history tier
  (`docs/DEPLOYMENT_DESIGN_2026_11_14.md` §5's history column; §15.7: the lake and history last, a phase of their
  own). Until then a snapshot on a live target replaces the table (the ruling of 2026-11-15), an appended one
  emptied first, as this unit lands it; the row batch-milestoned-digest says so.
- **The user, 2026-12-18, of the order and of ema's name:** "7 - yes" (the corpus lands before the market demo, with
  its two failing services, `TF_TradeScalars` and `TF_PrintScalars`, which land failing and are fixed with `main`'s
  four of the same `substring` cause); "6 - fix" (a user's own function named as one of lite's invented names, `ema`
  among them and ten more on `main` already, can be taken by lite's: fixed first, in its own small pull request with
  its design, then ema lands).
- **The user, 2026-12-19, of the corpus unit's review** (PR #343, its record
  `docs/records/deephaven-corpus-2026-12-17/README.md`, "Before the user"): "6 okay" (asked whether `TF_TapeEma`, one
  of the 26 new trader services, may land failing on H2, where lite's `ema` has no spelling by design: a third new
  failing service, beside the two of "7 - yes"); "7 yes accept" (asked whether the pull request may change
  `datacube/src/stress-markets.ts` and the released site's markets project, which ruling 3 said it would not: §4,
  amended); "3,4,5 yes", one answer to a list of five, whose third item asked to record the seven services
  legend-engine fails, each as a bug of legend-engine under the stress plan's rule 3, F95 new with a reproduction (its
  fourth and fifth were PR #362's). The corpus landed the same day (`main` e62790bbcb), its second review passing.
- **The lakehouse's review rounds.** A third round (the merge flow sends one to the user) was put to the user with
  the snapshot's question ("The rules also send a third review round to you, and this pull request needs one short
  one to record your answers."). It ran on the commits that record the answers and failed on one record: the row
  batch-milestoned-digest still said the snapshot was before the user. Fixed, with its other notes; the round that
  reads the fix is a fourth, before the user.
- **The user, 2026-12-18, of landing the lakehouse:** "Land lakehouse if it's ready" (asked: "May I merge pull
  request 341 (the lakehouse)", with, listed beside it as what the merge needed, "Does "2 yes" cover the two tests it
  did not name (the chart threshold's colour bands, the markets test's files)? The lakehouse merge needs this one.").
  It is the word for the fourth review round, which passed, and the unit lands with those two tests
  (`datacube/test/chart-echarts.test.ts`, `datacube/test/stress-markets.test.ts`) as its pull request describes
  them. Where the follow-up of §5a waits is still the user's to say; until it is built a snapshot into an appended
  table deletes the rows of the snapshot before it.
- **The user, 2026-12-18, of the snapshot's follow-up:** "Snapshot follow up yes" (asked: "Snapshot history becomes a
  follow-up right after phase 1 lands"). It waits for phase 1's last unit, the market demo (#345).
- **The user, 2026-12-18, of the plan's new fields for Deephaven:** asked for each field set beside how a SQL
  database or MongoDB does the same thing, and for a clean-sheet design ("setup should not be in every plan, session
  stuff should not be on every plan"; then "Yes on clean sheet plan/fields"). Phase 2's statement unit (PR #347) and
  the units above it wait on that.
- **The user, 2026-12-18, of phase 2's design:** "8 - yes", with its six questions answered
  (`docs/designs/2026-12-18-deephaven-landing-phase-2.md`, its sign-off line). Its five units are draft pull requests:
  the connection type and the dialect (#344); the statement's request (#347) and lite's own reader (#346), each on #344
  alone; the browser's session (#348), on both; and the real-server lanes (#349), on #348.
- **ema landed, 2026-12-19** (PR #337, `main` 4c73bb6a75), in four review rounds. The first two found refusals that
  were internal errors and the name fix carried inside it, which landed first on its own (#352, then #361). Before
  the third, the root cause was fixed: the reducer loop read ema's arguments by their kind, not their place, so each
  is now checked by its place. The third found the rule written out by hand in five places, one leaving out the cast
  the code keeps: the design now writes it once. The fourth passed; its should-fix (an `if` as the alpha) and three
  nits are a follow-up pull request. Found on `main` by those reviews, each its own fix: a query's parameter in a
  reducer's or a window function's constant place was dropped without a word (`joinStrings($s)` joined with nothing;
  PR #362), and a reducer inside an addition was an internal error (`$y->sum() + 1`; PR #363).
- **Still before the user** (2026-12-19): the designs of phases 3 to 5 and of querying data products; whether a
  corpus service that calls a function of lite's own, which legend-engine does not have, may skip legend-engine's
  check, reported NOT RUN (the stress plan's rule 3 as amended 2026-12-19; today `TF_TapeEma` alone, on `main` since
  PR #343); whether lite sees a function with no package as Pure does, recording legend-engine's difference as a
  register row; a simpler rule for reviewing stacked pull requests (#365); how #362 lands (lists of several counts or
  sums refused by name on every database until a design computes them, refused only where a database computes a list
  in a sub-query, or held). Answered 2026-12-19: a reducer's flag given by a query's parameter is to be refused by name
  ("okay refuse"), in PR #362, still open. The two CodeQL alerts at `query/src/ui/dom.ts` are closed (PR #340, merged
  2026-12-18: the builder appends by `ParentNode.append`). Answered since, the same day: below.
- **The user, 2026-12-19, of the market demo** (asked whether it may land with the 2,467 bytes, gzipped, that it adds
  to what the grid page fetches at every start, under a budget of their own of 3,000 bytes, `DESK_OFFER_BUDGET` in
  `datacube/test/bundle-budget.test.ts`): "Yes accept market demo".
- **Landed 2026-12-19:** phase 2, its five units (#344, #347, #346, #348, #349) with their follow-ups (#366, #367,
  and #369: the corpus test makes its cases itself, since the build step that made them ran a second build of core,
  one the product job does not make); phase 1's corpus (#343, its records #368); and phase 1's market demo (#345), its
  last unit: phase 1 is on `main`. The snapshot's follow-up (§5a) is next.
- **The user, 2026-12-19, of the designs and the questions above:** "3 - land yes, proof okay" (phase 3's design); "5
  yes for reads" (phase 5's, with its one new piece of plan data, `reads`); "2 - A yes" (querying data products: a
  product lists the runtimes it may be queried on, "as legend-studio's products do"; they do not, so the question went
  back, below); "5 stacked yes", then "7 okay keep the parallel reviews small and tight and not crazy effort level"
  (#365, landed the same day, `main` 98c7c2bdbd: a stacked pull request is audited on its own commits, and on its whole
  diff before it lands).
- **The user, 2026-12-19: "1-4 yes"**, to four items:
  - (1) phase 4's design, as put to them: Deephaven's licence said in the documentation, with warnings in the docs,
    the loader, its install step and lite's server log. The design puts them where lite makes tables on a user's
    server: the loader's top and the Deephaven server's log, the install, and a page for the people who bring a server,
    `docs/USING_DEEPHAVEN.md`, all in phase 4's third unit, #358. It leaves out lite's own server log, since lite's
    server plans no deployment to Deephaven; that difference is still before the user (below);
  - (2) the two moves of the risk demo that no market test makes, added to phase 5's design (a change on the server
    through the market's feed, a world of 100,000 positions), and the risk demo deleted only once its every test passes
    on the market's tables;
  - (3) phase 6, materialized views (§3);
  - (4) in the engine edition, functions with no package follow legend-engine, refused, and a built-in function wins
    over an imported one; "6 okay" had answered the lite and pure editions (as Pure), with one register row.
- **The user, 2026-12-19, of the grid page's budget in phase 4:** "Bump the download limits if needed". Phase 4's first
  unit (#356) measured the page at 452,101 bytes against the 452,100 of phase 3's #354 (whose own raise from `main`'s
  451,700 the user gave on 2026-12-18): the page asks its planner about a Deephaven server by one new request, 43 bytes.
  On #356 the budget is 452,200; `main`'s stays 451,700 until phases 3 and 4 land. No other budget was over.
- **The user's answers, 2026-12-19, evening**, to the three questions still before them and to a new one:
  - `TF_TapeEma` skips legend-engine's check, reported NOT RUN with the register row it names (`ema-moving-average`):
    the user asked "meaning it only works in lite mode? That's fine", and was told that legend-engine has no `ema`, so
    only lite's suites check that service's answer (the stress plan's rule 3, as amended);
  - phase 4's licence warnings leave out lite's own server log, which never sees a deployment to Deephaven planned:
    "License warning that's fine";
  - querying data products follows legend-studio: "Dataproducts yes". The design's first answer, "2 - A yes", had
    rested on legend-studio's model groups carrying runtimes; read at `d0dd7ee` (2026-12-17) they carry none, as the
    deployment design had found on 2026-11-15, and the Query app offers the project's runtimes instead. So the
    product declares none, and opening a group or an access point offers the project's runtimes that can serve it, the
    first by default and the others in Run on (the design, amended);
  - how #362 lands is still before the user: they asked whether refusing lists of several counts or sums on every
    database stops any test that passes today, and were told no (on `main` every such list is an internal error on
    every database, and no test on `main` reads one; only #362's own new tests do).
- **Landed 2026-12-19, together:** phase 3 (#350, #354) and phase 4 (#356, #357, #358, #359), in that order, each
  merged with `main` and audited on its whole difference before it landed (the stacked rule, #365), its CI green;
  `main` stayed green after each (`main` 95c2b3e254 after the last). With phase 4 the grid page's budget is 452,200 on
  `main`. Phase 4's design corrected one premise of its first question after the user signed it, and the user was told
  the same day: the loader's tables are the source tables the licence counts among input tables (its section 4), not
  Deephaven's own input tables of phase 2's DDL; the warnings stay where the signed answer put them.
- **Landed the same day:** phase 5's design (#360, signed), after phases 3 and 4.
- **Not yet on `main`:** phase 5's three units (its first, the kept base in the plan, is being built), phase 6, and
  querying data products' two pull requests (its design is on `main`, #355; the first, the accessor, is next).

## 7. Where the work comes back to the user

The list of `AGENTS.md` ("Escalate to the user, unmerged") and, for this plan:

- each design of a built package, before it is built: the plan's statement node, the reader, D8's setting, the shared
  base;
- a test's answer that would move, or a new difference from legend-engine, with its register row;
- a feature this plan would drop or change;
- the follow-ups of §5 and §5a.

## Close-out (2026-12-20)

What landed on `main`, by phase (each a pull request, merged through the gates):

- **Phase 1** (the lakehouse and the market demo): #337 ema, #338 two sibling hops, #339 connections, #340 the element
  builder, #341 the lakehouse and the tab's machinery, #342 the compiler's heap, #343 the stress corpus, #345 the
  market demo, #352 and #361 lite's names yield.
- **Phase 2** (the real wire): #344 the dialect, #346 lite's own reader, #347 the statement request, #348 the
  browser's session, #349 the real-server lanes on every PR; follow-ups #366 to #369.
- **Phase 3**: #350 the engine and the live reader, #354 DataCube on Deephaven.
- **Phase 4** (loading data): #356 the plan, #357 the Kafka door, #358 the loader, #359 the trading desk; follow-ups
  #374, #375.
- **Phase 5**: #360 the design, #379 a grid's base a `let` and the tab, #381 the enriched market world, #383 the risk
  demo lanes and benches; #378 fixed what the inventory found missing.
- **Live reader**: #387 and #389, the right row count after a reopen.
- **Data products**: #355, the querying design and the answers of 2026-12-18.

The user's rulings of 2026-12-19 and 2026-12-20:

- Landing unit 3: "Yes, get it done".
- The market enrichment: "Yes on 381".
- Dropping DuckDB shared subtrees: "Yes".
- The grid timing budgets: "Yes keep 12ms/50ms".
- The board's limit on CI, 75 ms, where 50 ms stays its target and a reading past it says so in the test's log (#401,
  2026-12-20): "for board, does 75ms do the trick? If not 100ms is okay".
- Keeping Deephaven's deprecated setViewport once per table (Deephaven 43.3 has the same race): "Ok".

**2026-12-20, the close-out's last day:**

- **Landed:**
  - #390, the old branch's records and the start page;
  - #391, a class sort reversed;
  - #392's follow-ups, reverted and re-landed as #395;
  - #401, the Deephaven checks made reliable on slow CI machines;
  - #351, the nightly benchmark's memory test;
  - #402, the review items of #401 and #351, and the session test from 24 s to 4 s;
  - #406, this section and the live-client page.
- **§5's follow-up is answered** in `docs/records/deephaven-live-client-2026-12-20.md`. A page keeps loading
  Deephaven's JS from the user's own server. A live JS client of lite's own starts with a proof, if it is ever needed.
- **Parked, unmerged.** None of these is Deephaven's. The user, 2026-12-20: "they have absolutely nothing to do why
  closing DeepHaven or with CI", and "we've already put way too much energy into this".
  - #362, lists of totals in a reduce body. Its last review failed on two findings: a generated file out of date,
    fixed at a28d407f03 (CI green, not yet reviewed), and what it told the user. Its findings are on the PR.
  - #393, a positional cut before a to-many projection, with the older #214. Its last review failed. Its findings are
    on the PR.
  - The rule for functions with no package: approved 2026-12-19, not built.
- **Closed:** #204, the old Deephaven line's CI check, and #209, the six-slice design.

**2026-12-21: the demo shows only the right pattern.** The user's goal: "all data gets loaded as ingest spec and that
all consumption comes from a data product that has class models that are then contained in data space", and "I want
our demo to only do the right things we want users to do". Their "Okay" to the plan as described:

- Each of the desk's eight areas publishes a data product (`<area>::product::<Area>`, its model the area's desk
  classes: `<area>::mapping::<Area>`) and a thin data space over it (`<area>::space::<Area>`,
  `mappingProvider: <area>::product::<Area>.model`). New elements go in packages by kind; classes stay where they are.
- Each desk class is mapped once, in its area's `<area>::mapping::<Area>`, split out of the area's stress mapping.
  `stress::AllMapping` includes it beside that mapping, never through it: a graph fetch from a class into a class of a
  mapping its own mapping includes dies in legend-engine at initialisation (F55, `docs/UPSTREAM_FINDINGS.md`), which an
  include would have done to 22 generated tree services (found by the corpus's generator). The 25 links between an
  area's other classes and its desk classes move up into `stress::AllMapping`, beside the cross-area links; the join
  links' mappings over an area mapping include its desk mapping too.
- The products and the data spaces are the desk's own (`market.pure`): they are lite's lakehouse grammar, and the
  stress corpus is fed to legend-engine as it is written.
- The desk's mapping (`desk::mapping::Desk`) includes the eight areas' data spaces (`include dataspace`, #413) and owns
  the links between the areas, as model joins over the classes' keys. The desk's data product and data space read it.
  The joins need the keys on the classes: 15 key properties on 10 of the stress model's classes (an order's
  `instrumentId`, a book's `deskId`, ...), each mapped to a column its table already has.
- Both deployments deploy the eight products instead of the list of ingests (same 21 tables, same sources), and the
  world's status by name (since the cleanup below, as a product of its own).
- The corpus's generators follow the classes: with the key properties mapped, 9 generated services choose another
  property (4 over market quotes and 3 graph-fetch trees in `94-fanout-services.pure`, 2 market quote services in
  `99-unreached-services.pure`, which gain the `instrumentId` column) and the dense mapping maps a quote's
  `instrumentId`. Their answers are the oracle's, as every generated service's are.
- The board and the cube read the desk's data space, as the desk's screens do.
- The user's refinement, answered: the links stay with the desk, not in the areas' data spaces (a space holds no
  joins of its own; areas would depend on each other; an included mapping could arrive twice).

**2026-12-21, then: the cleanup** (the user: "3 yes fix all", once the demo had landed with #417):
- The world's status is a small data product: its class `market::WorldItem`, mapped onto its ingest's table with each
  item's open version (`market::mapping::World`, as the corpus's `_Latest` filters), published as
  `market::product::World` with a thin data space, `market::space::World`, which the desk's mapping includes. Both
  deployments deploy the product in place of the ingest by name (the same table, source and keep), and the market's
  and the feed's pages read the class.
- DataCube's markets pages over classes read through the markets project's data space (`markets::Markets`, over its
  product `markets::product::Markets`), not a mapping and a runtime.
- The two comments #417's review found wrong are fixed: the desk mapping's account of its links, and the desk model's
  list of what it holds.

**Still open:**
- Phase 6, the Lakehouse end to end (`docs/designs/2026-12-22-lakehouse-end-to-end.md`): it takes up querying data products
  (`docs/designs/2026-12-18-querying-data-products.md`, begun as #397), snapshot history (§5a) and materialized views.
- A live JS client of lite's own, starting with a proof, if it is ever needed
  (`docs/records/deephaven-live-client-2026-12-20.md`).
- The grids' tick budgets, 12 ms and 50 ms: the nightly's readings are read as they come in.
- A store per area (the user, 2026-12-21): each area's tables in a database of its own, where all eight areas map onto
  one `store::DB` today, so an area's tables are reached only through its data product.
