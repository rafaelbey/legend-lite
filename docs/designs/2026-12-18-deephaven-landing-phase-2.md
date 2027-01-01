# Deephaven's landing, phase 2: Deephaven as a database, cut from the branch onto `main` in units (2026-12-18)

**Signed off:** the user, 2026-12-18: "8 - yes" (asked: "**Phase 2 in five pull requests.** In order: connection type
and dialect; the request carried in the plan; the reader; the browser driver; the real-server CI lanes. Recommended:
sign off."). What else the user has said that this page rests on: of the landing plan
(`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`, whose phase 2 this page is), 2026-12-17: "Agree on everything let's do
it"; the same day, of the two designs it builds: "1 okay" (lite's own reader) and "2 okay" (a statement's request
beside its text), the second amended 2026-12-18 ("Yes write the amendment and then implement it": the session's own
messages are the driver's, not the plan's); of the pages' download growth in unit 4, 2026-12-18: "If the right thing
to do is raise by 150 bytes I'm okay" (as built, no budget moved: unit 4 below). The user's answers to the page's other
questions are under "The user's answers".

## The problem

`main` cannot name a Deephaven server. The Deephaven line (`claude/deephaven-3-browser`, draft PR #204) plans a query
as the server's table operations, sends it from a browser tab and reads its rows with lite's own code, proven there
against a real Deephaven 43.1 server by seven CI lanes. Phase 1 lands what needs no Deephaven; this phase lands
Deephaven as a database a query runs on. Cut as one change it is about 120 files across the planner, the plan's format,
the browser's engine and CI, too large to review at once, and two of its mechanisms (the plan's statement request, the
reader of an answer) are built to designs of their own.

## The rulings it rests on

- The landing plan (the user, 2026-12-17): phase 2 is the wire, the dialect, the browser driver, lite's own reader and
  Deephaven 43; ported code is cut from the branch, built code has its own design; nothing ruled out lands (the steps
  packed into one statement's text; PR #214's parked work); no dead half lands (its section 6).
- The plan's ruling 4: ordinary reads are lite's own, over Deephaven's Apache 2.0 protocol only; users bring their own
  server; no Deephaven jar or script joins a product artifact.
- The two signed designs, on the branch until their units: `docs/designs/2026-12-17-deephaven-statement-request.md`
  and `docs/designs/2026-12-17-deephaven-answer-loader.md`.
- The register's rows the user ruled on the branch (2026-12-11): each lands with the code it records, saying what
  `main` holds after that unit.
- `AGENTS.md`: invariants 3 and 4 (the dialect owns its rendering; what has no shape is refused by name), the
  execution tenet (the database does the work), a guard's pin moves only with a dated note, no PR adds a known red.

## The approach

**Port, in five units, each its own pull request off `main` with its own CI run and independent audit.** In order:

1. **The connection type, the wire library and the dialect.** `type: Deephaven` with its `Deephaven { host; port;
   useTls; }` specification and `PreSharedKey { keyVaultReference; }` sign-in, lite's own words with lite's own JSON,
   refused by name on legend-engine's surface (S48); the registry's arm (a host runs its plans, the platform never);
   the dialect (`sql/dialect/Deephaven`, `DeephavenBatch`), which writes a query as a batch of the server's table
   operations; the wire library (`com.legend.deephaven`: lite's own protobuf encoder and Deephaven's messages, checked
   against the 43.1 protocol jar, a test input). After it a query on a Deephaven runtime plans, and nothing sends it:
   the connector refuses by name, and no reader of the wire library is on `main` (unit 2 is its first). Proof: the
   dialect's and the wire's own tests, no server.
2. **The plan's statement request** (the statement design, as amended 2026-12-18; plan JSON version 63): a
   Deephaven statement keeps the dialect's text and gains its request, the bytes the server reads with the places a
   session fills. A target is as on `main`: what a session sends around its statements (letting a table go, reading
   its rows) is the driver's own, in no plan. Java and Python refuse, by name, to send a statement that has a
   request; the tab carries a plan's request unread until unit 4's session reads it. Proof: the plan's round trip and
   the planner's tests. It also settles the wire library's functions no code of the branch has called since this was
   built there (`DeephavenWire.batch`, `keys`, `send`, `stored`, `created`, `made`, and `ArrowSchema`, and since the
   amendment the three that wrote the session's messages): each lands with a reader or is removed. As built
   (2026-12-18): the unit gave none of them a reader, and removes them in commits of their own (answer 3 below).
3. **Lite's own reader** (the reader's design): an ordinary answer read from Arrow Flight by lite's code, Deephaven
   43's run-end and dictionary encoded columns included, its rows named and typed by the plan by position. Proof: its
   tests over answers a 42.7 and a 43.1 server sent, no server here. It is stacked on unit 1 alone and reads nothing of
   unit 2. Nothing calls it but its tests until unit 4's session does. The latest instant read back as 9999-12-31 is
   not this unit's: on the branch only a live read does it (a followed table's values, phase 3), and an ordinary
   answer shows the instant as Deephaven holds it, as the user ruled (answer 6 below).
4. **The browser driver:** the tab's session, which signs in, fills a request's places, sends it, checks each made
   table against its store's declaration and reads the rows with unit 3's reader, writing its protocol's own messages
   itself (sign in, keep alive, read a table, let it go, close; the statement design's amendment); and the refusal,
   by name, of a plan that carries a request by the browser's engines that send text. As built (2026-12-18):
   - **What it adds is the session, and no page opens one yet.** A tab asked for a grid on a Deephaven runtime still
     refuses its plan by name, as it does any plan of a database other than its own ("a plan of a Deephaven database
     is not run on this DuckDB one", `plan-runner.ts`): the engine a connection chooses is phase 3. This corrects the
     signed text, "Until this unit a tab asked for a grid on a Deephaven runtime refuses its plan by name": a grid runs
     on Deephaven only with DataCube on Deephaven, which is phase 3 (this page's "What it will not do", and the landing
     plan's phase 3, "The engine chosen by the connection"), not this unit. Until then the session's callers are its
     witness (`engine-client/test/deephaven-session.test.ts`: what it sends is the plan's bytes, byte for byte, and
     its own messages the bytes Deephaven's definitions give) and unit 5's real-server pages.
   - **Cut from the branch's session, each for the phase that calls it:** publishing a result under a shared name (a
     message of the live reader's driver), a read begun while its table is made, the engine's counts, and signing in
     again when the server forgets a session (all phase 3: the engine and the live reader). Two pieces nothing on the
     branch read are not brought (a kept result's columns, the session's `ping`).
   - **The refusal costs 58 bytes on the grid page, 2 on the engine page and nothing on the notebook's module**
     (measured gzipped on the amended unit, with and without it: grid 450,562 to 450,620 of 450,700; engine 435,077
     to 435,079 of 435,250; the notebook's module 464,140 to 464,137 of 464,300). No budget moved; the 150 bytes the
     user accepted were not needed.
   - **The one-sentence rule for a runtime whose statements are not SQL text** (the user's ruling of 2026-11-16, as
     amended 2026-12-18) lands with the runtime it rules: a paragraph of `docs/TENET_CHARTER.md` A3 and an amendment
     of `docs/decisions/the-invariants.md` (answer 7 below).
5. **The real-server lanes:** the pinned 43.1 server as a test fixture, the `deephaven` lane, and the stress corpus on
   a real server. On every pull request from the unit's landing (answer 9 below; the plan's section 2 said after a few
   trial nights). As built (2026-12-18):
   - **One test, the stress corpus's services on the pinned server** (`//datacube:deephaven_corpus_test`). The
     corpus's own generator plans every service test on a Deephaven runtime over the corpus's store
     (`StressOnDeephaven`, compatibility's test code); a page in the pinned Chromium sends each plan's request with
     unit 4's session and reads its rows with unit 3's reader; the stress suites' own judge compares each answer with
     the test's expectation. Measured on the 43.1 server: 4,936 of 6,202 pass, which is the test's floor; 17 of the
     4,953 that plan differ; 1,249 have no plan on Deephaven, each counted with its reason; the server refused none.
     These are the branch's numbers, and the same 17 by name. Of the 17, the branch's record of 2026-12-11 says 16
     fail the same way on DuckDB and `TF_TapeEma` is the `ema` register row's last digits; that was not run again
     here.
   - **How the tables reach the server: the fixture's start script, test input.** The generator writes the corpus's
     test data (402 tables: each its declared columns and its rows' text) to a file; the server's start script
     (`datacube/test/deephaven/corpus/corpus.groovy`) reads it and makes each table with Deephaven's public
     `TableTools`. No product path loads data into a server (phase 4).
   - **Cut from the branch's test:** its second half, the trading desk's 23 screens on Deephaven against DuckDB's
     answers (phase 3: it needs the desk's data space on a Deephaven context). The branch's six other real-server
     tests come with the phases that land what they prove.
   - **CI: a lane of every pull request, in a job of its own** (answer 9 below). `//gates:deephaven` holds the test
     and is a lane of `//gates:lanes` kept whole (`tools/ci/shards.py`'s `WHOLE_LANES`): one job beside the others,
     after the product job, on Linux x86-64 alone (`//gates:lanes_every_platform` leaves it out, as it leaves
     `browser`); the night runs it the same way. Its test reads no piece of the build stage, so the job's wait is
     chosen (`tools/ci/shards.py`'s `WHOLE_LANE_WAITS`): the product job, which builds core with the C toolchain, as
     the job is analysed, so the job's test reads core from the cache; a late job naming no job waits for the whole
     stage, about 84 s longer. The test makes the corpus's cases itself, with the tool that judges them (phase 2's
     follow-up, 2026-12-19): as a build step, the tool was a second build of core, built for the machine that runs the
     build (Bazel's exec configuration), which the product job does not make, so the job would have compiled core
     again on every change to it. (First built without the C toolchain, the job compiled the WebAssembly planner
     again, two of its five minutes, in the trial run under `run-heavy`, 2026-12-18; the planner was in the test's
     data, though its page never loads it, until the unit's audit took it out.) It analyses its test while it waits
     for the product job, as every late job does.
   - **The server's archive is fetched from CI's download cache** (answer 10 below). Every job's downloads go through
     BuildBuddy's remote downloader, which keeps each pinned file by its sha256: Deephaven's GitHub release is asked
     once, and every job after reads the cache. Two other jobs fetch the archive too, though they start no server: the
     shard that checks the shard maps (`//tools/ci:shards_test`, whose queries load every lane test's inputs), while it
     waits for the product job anyway, and the product's checks, which analyse every target. In the trial run the
     real-server job's whole analysis, the archive included, took 18 s. Stopping the two would take a build flag, and
     a flag set for some jobs and not others gives their builds different outputs (the C toolchain's flag above did
     exactly that), so no flag is added.

**Refused by name throughout the phase:** a plan parameter and a data payload (a plan's values are not sent to a
server); a file's load; the time now; a window with no shape yet (a moving median); a named schema and a temporary
table; an `ema` over any frame but the running one; a server-side session (`Connectors`).

## What it will not do

- DataCube on Deephaven (phase 3), loading data into a server (phase 4: the loader, topics, tables made at start,
  input tables as a deployment's), shared datasets (phase 5).
- DuckDB's shared-subtrees pass (the plan's section 6: re-measured first), and plan parameters on Deephaven.
- No answer of `main`'s corpus moves; no test is skipped; nothing joins a known-red suite.

## The proof

- Each unit's pull request: `gates green`, and the checks its commit message names.
- Unit 1: `DeephavenDialectTest`, `DeephavenConnectionTest`, `DeephavenWireTest`, `DeephavenMessagesTest`, and
  DataCube's `window-columns` test (every window DataCube writes plans on a Deephaven runtime, the median refused).
- Unit 4: `engine-client/test/deephaven-session.test.ts` over a capturing stand-in for the server, no server here:
  the bytes sent are the plan's but for the places it lists; a table held is not made again, and one let go past the
  keep is, by the release the driver writes; a table held otherwise than its store declares is refused by name; a
  recorded answer's rows are read by the ticket the driver writes; the session's own messages are the bytes
  Deephaven's definitions give; the engines that send text refuse a plan that carries a request, and send nothing.
- Unit 5: the stress corpus's services on a real 43.1 server, as the branch's lanes pass them:
  `bazel test //datacube:deephaven_corpus_test`, which holds the count of passes to its floor (4,936) and writes the
  failing and the unplanned tests by name; in CI, the lane's own job on every pull request, and
  `//tools/ci:shards_test` and `//tools/ci:heavy_groups_test` over the new lane.

## The user's answers (2026-12-18)

Asked as the ten questions this page put "before the user", in the round of 2026-12-18 (that round's questions 8 to
12 and 14 to 18):

1. **This page, five units in this order:** "8 - yes" (the sign-off above).
2. **The 21 pieces of a request (unit 2):** "9 - why 21 fields? What do they all do? Do we need all?". Answered by the
   statement design's amendment ("Yes write the amendment and then implement it"): the session's ten pieces leave the
   plan for the driver; the statement's 11 stay, and `EdgeOnlyDataTest` lists them as plan data the tab's session
   reads, until a Java Deephaven session reads them.
3. **The wire library's unread half (unit 1):** "10 okay" (asked: "the six stay removed, and those two move to the
   tests' side"). They are removed in unit 2, in a commit of their own; the decoder the tests check bytes with and the
   server's answer message move to the tests' side.
4. **The register's rows that land with unit 1:** "11 yes". They stand as written.
5. **Data handed to a Deephaven query (unit 1):** "12 okay". Refused by name until phase 4 loads data into a server.
6. **An open record's end, read back (unit 3 found it):** "14 I think I prefer to show the real value not fake it".
   An ordinary read shows the instant Deephaven holds (2262-04-11T23:47:15.999999); nothing turns it back. A live
   read's turn-back (phase 3) was the same question: "Show real date yes" (the user, 2026-12-18), so no read does.
7. **The rule's two paragraphs (unit 4):** "15 okay" (asked: "the two paragraphs stand, and that document lands with
   phase 3"). The same day the statement design's amendment ("Yes write the amendment and then implement it") reworded
   the rule they record: a runtime sends only the plan's statements; its driver sends its protocol's own messages
   (sign in, keep alive, read, release, close), which decide no answer. Unit 4 lands the two paragraphs in that
   wording, the 2026-11-16 sentence kept as what it amends; the run-side document lands with phase 3.
8. **The publish request, unread until phase 3 (units 2 and 4):** "16 okay" (asked: "leave it declared, so the
   plan's format changes once"). Overtaken the same day by the amendment: no session request is in the plan, the
   publish request included; the live reader's driver writes it (phase 3), and the plan's format does not move for it.
9. **The real-server test, the night first (unit 5):** "17 we need to get it in to PR CI without increasing wall time"
   (asked: "How many green nights before it runs on every pull request?"). Built so: a lane of every pull request in a
   job of its own, beside the other jobs. In the trial run the job ended 415 s into the run (300 s of its own, after a
   product job the cache answered); on a change to core the product job is ready after about 272 s
   (`tools/ci/builds.json`), and the job's test takes about 150 s, so it should end within the run's longest jobs. On
   the unit's run of f710e70397 (2026-12-19) it ended 62 s before the run's last job.
10. **The server's archive during the trial (unit 5):** "18 can we make sure it's cached once upfront or not a good
    idea?" (asked: accept the download in the jobs that only analyse the test, or a build flag). Cached once: CI's
    downloads all go through BuildBuddy's cache, so GitHub is asked for the archive once and every job reads it from
    there. Stopping the two jobs that only analyse it from fetching it is not worth a build flag (unit 5's bullet
    above says why).

## Tier and landing

Tier 2 (`core/`, the build, the guards, CI in unit 5). Five pull requests off `main`, one a unit, each audited at
xhigh at most and merged by the merge flow. Unit 1 follows phase 1's `ema` and lakehouse units (its dialect writes
`ema`, and its connection joins theirs); units 2 to 5 follow in order. Unit 5's test runs on every pull request, as a
job of its own (answer 9).
