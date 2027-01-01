# A Deephaven statement in the plan: its request beside its text (2026-12-17)

**Signed off:** the user, 2026-12-17: "2 okay" (having asked "do we even need the description one at all? Shouldn't
what is really run be similar to SQL?", and been offered the text alone, the bytes alone, or both as designed here:
both).

**Amended 2026-12-18** (the section at the end, signed off by the user that day): a target does not carry the
session's requests. Release, fetch and publish are the session's own protocol messages, written by the driver; the
statement keeps its request as designed here.

Spike 2 of the Deephaven landing plan's phase 0 (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`).

## The problem

On the branch, a Deephaven query's plan has one statement whose **text is a second plan**: a JSON document with a
format name of its own (`legend-deephaven-steps`), a list of steps, and the session's three requests. A loop in the
Deephaven session runs it. The run-side design named this as drift on 2026-11-17, and the landing plan rules that it
does not land.

Read from the code, the document holds four different things:

| In the document | What it is | Where it belongs in the plan |
|---|---|---|
| `steps` (always exactly one today) | the statement | one statement a node, as every plan has |
| `request`, `exports`, `identity`, `operations` | the statement as the server reads it: the bytes, and where the session writes its numbers | the statement |
| `readable` | the same operations as text, for a person | the statement's text |
| `requests` (release, fetch, publish) | what a session sends around any statement; the same bytes in every plan | the target, beside its session statements |

Packing them into the text also loses something: the planner rebuilds the statement from the document alone, so the
**raise sites the dialect wrote are dropped** (`PlanMaker.sql`). A Deephaven plan declares no raise today, though its
operations can raise (a division by zero does, as on every database).

## The rulings it rests on

- The user, 2026-11-16 (`docs/DEEPHAVEN_RUN_SIDE_2026_11_16.md` §13): "the planner writes the exact bytes and no
  runtime encodes"; "the readable form beside the bytes"; the session's requests declared once a plan.
- The same document's §2: a Deephaven plan is the one execution plan, "never steps packed inside one statement's
  text"; and the landing plan's "nothing ruled out lands".
- Goal G4: the plan is SQL and data only, never stuffed to dodge the rule. Goal G11: the plan is portable data.
- It changes no ruling. It adds a contract (two records of the plan, and the plan's version), which is why it is a
  design.

## The approach

**A statement keeps its text and gains its request.** Two additions to the plan's records, no new kind of node:

1. `ExecutionPlan.Sql` gains `request`, empty for every database but one that reads a binary protocol:
   - `bytes`: the statement as the server reads it (one `BatchTableRequest`), written by the planner;
   - `exports`: each place a session writes the number it holds a table under, the operation it exports, and, for a
     store's table, that table as its store declares it (the check a runtime makes on the answer);
   - `answers`: how many answers the server gives for it;
   - `identity`: SHA-256 of the bytes with every place zeroed, the name a session holds the made table by.
2. `ExecutionPlan.Target` gains `requests`, empty for every database but that one: the bytes and places of letting a
   table go, reading a table's rows, and publishing a table under a shared name. It sits beside `session`,
   `raiseReadBack` and `settings`, which are the same kind of thing: what a session of this database sends around a
   plan's statements. *(Amended 2026-12-18: this second addition does not land. See the end.)*

The statement's **text stays what the dialect rendered**: the operations as JSON, with their raise sites. That is what
`main` already does for its other database that speaks no SQL: a MongoDB statement is its dialect's JSON command. The
difference is who sends what. MongoDB's session parses the text and sends it; Deephaven's session sends `request` as it
is and never reads the text. The text is the readable form the user ruled beside the bytes, the query pane's text, and
the key a cache holds a plan by. A test holds the two equal.

**What goes away:** the steps document, its format name, `kept` (always true), the session's loop over steps, and the
TypeScript reader of the document. `DeephavenSteps` becomes the writer of a `request` and of the target's `requests`.

**What each side does:**

- **The planner** (`PlanMaker.sql`) keeps the rendered statement and attaches its request. Nothing else in planning
  changes; a relation's result on Deephaven is still a `TdsResult`, read by every writer and edge as it is today.
- **The plan's JSON** moves to version 63 (`sql.request`, `target.requests`); the tab's and Python's readers move with
  it, as the version guard requires.
- **The tab** reads a plan's statement and request into the plan it hands a database adapter. The Deephaven adapter
  sends that one request and reads its answers; it has no loop and no document to parse.
- **Java and Python** have no Deephaven session (the user, 2026-11-16: Java right after, Python later). Until then a
  statement with a request is refused by name there, never sent as text.

**The base, later (phase 5)** needs no new kind of node either: a kept table is an effect step of the plan's own
sequence, and the statement that reads it gains one more list of places. That is the third design
(`2026-12-17-deephaven-base-identity.md`).

## What it will not do

It adds no kind of node, no second plan format and no second runner. The alternatives considered, and why not:

- **A new node beside `TdsResult`.** A Deephaven relation result is a `TdsResult` in everything but its statement:
  shape, columns, writers. About thirty files read those; a second node would copy them.
- **A sealed statement type (SQL or request).** Exact, but five kinds of node hold a statement and each reader would
  have to choose, for a database with no Java session. Worth doing if a second binary-protocol database arrives.
- **The bytes as the text** (base64, the places as slots). The readable form is lost, and a slot binds a typed
  parameter, which a session's number is not.

## The proof

- `PlanTypesAreDataTest` lists each new text component as a fact, with a dated note; `PlanJsonTest` and the three
  version guards move to 63.
- A statement of a database that writes table operations has a request, and no other statement has one: checked where
  the planner makes it and where the tab reads it.
- The existing witness stays: what a session sends is the plan's bytes (`deephaven_session_test`).
- The seven real-server lanes, unchanged, are the proof that nothing a query answers moved.

## Tier and landing

Tier 2 (`core/`, the plan's records, a guard's lists). It is phase 2's first package, before the dialect and the wire:
the plan's records and JSON, then the planner, then the tab, in one pull request so that no commit of `main` holds a
plan one side cannot read.

## As built on the branch (2026-12-18)

Built as designed, on `claude/deephaven-3-browser`. What the design did not say, and three things it did not foresee:

**Names.** No steps remain, so `DeephavenSteps` is `DeephavenRequests` and `deephaven-steps.ts` is
`deephaven-requests.ts`. The plan's records are `ExecutionPlan.Request` and `ExecutionPlan.SessionRequests`; the
planner copies the wire's records into them in `planner.BinaryRequests` (the wire's layer reaches no plan type). In the
tab the record is `plan-request.ts`.

**The publish request carries the length and the prefix of the name published.** The tab repeated two of Java's
constants for them; now it reads the plan.

**Found by `SystemArchitectureTest`:** the session's three requests were one static value, which held byte arrays.
They are written afresh for each target.

**Found by `RaiseReadBackTest`:** a target has one constructor, so that nothing of it is defaulted (invariant 4). The
session requests are its seventh thing said; every place that makes a target says them, none for a database sent
text. The test's pinned list of what a target says moved with a dated note.

**Registered in `JavaEvalLedgerTest`:** `planner.BinaryRequests`, the one planner class that reaches the wire, with its
dated note: rendered text in, bytes out, no row and no value.

**Found by `EdgeOnlyDataTest`, and before the user.** That guard asks, of every piece of the plan's data, a Java
reader in the product. The request's 21 pieces are read by the tab's session, which is TypeScript: Java has no
Deephaven session. While the same data rode inside the statement's text the guard saw one string. The 21 are listed in
the guard as pending the user's word, with a dated note. The choices: rule a piece the tab alone reads as used
(recommended, until the Java session reads them); or teach the guard to measure the tab's readers.

**Found by the page's download budgets, and before the user.** The grid page's budget had 53 bytes of room. So:

- A plan carries its request **unread** (`CarriedRequest`). The session that sends it reads it, pairing and shape,
  where it sends it (`deephaven-requests.ts planRequest`), in the code a page fetches with its first Deephaven session.
  A page that opens none pays 29 bytes, gzipped, for carrying it. No budget moved.
- **The tab's engines that send text do not refuse a plan that carries a request.** That refusal was written and
  measured at 136 bytes of every page's download, and taken out. What stands in its place: the tab runs a plan on the
  engine of the connection it was planned for; the text of such a statement is JSON, which a SQL database refuses; the
  Deephaven session refuses, by name, a plan with no request; the plan runner refuses, by name, a plan of another
  database's type; Java and Python refuse by name, as designed. This is short of the proof's second line ("no other
  statement has one ... where the tab reads it"), which holds where the planner makes a statement and where Java reads
  one (`ExecutionPlan.Sql`'s own check). The choice: leave it so (recommended), or raise the three budgets by about
  150 bytes and put the refusal back.

**Run, 2026-12-18:** `DeephavenRequestsTest`, `DeephavenWireTest`, `DeephavenDialectTest` (a statement's text and its
request held equal; its raise sites declared; a database sent text has no request), `PlanJsonTest` (20),
`PlanVersionsAgreeTest`, the three guard suites (`//core:guardrails`, `//test-runner:guardrails`,
`//compatibility/test-runner:guardrails`), the tab's session, held, runner and typecheck tests, the layering tests,
the bundle budgets, Python's plan tests; the core's exec, planner, model, server and architecture suites,
`//core:census`, `//core:guardrails_edge`, `//test-runner:all` and `//wasm:all` (35 suites, all passing); and the seven
real-server lanes on Deephaven 43.1 (`//gates:deephaven`: the corpus, the desk, the door, the feed, the flat page, the
market and the session), 7 of 7.

## As it lands on `main` (2026-12-18)

It lands as phase 2's unit 2 (`docs/designs/2026-12-18-deephaven-landing-phase-2.md`): after the unit that brings the
connection type, the dialect and the wire library, before the tab's session. The section above is the branch's
record; this one says what `main` holds after the unit, and what waits.

**In this unit:**

- The plan's record `ExecutionPlan.Request`, a statement's `request`, and plan JSON version 63, with every reader of a
  plan's version moved (the tab's plan runner, Python's, the WebAssembly planner, which writes a plan with the core's
  own writer). Since the amendment (2026-12-18), no `ExecutionPlan.SessionRequests` and no target's `requests`: a
  statement carries a request exactly when its database is sent requests (`DatabaseType.sentRequests`), which the
  plan's record checks.
- The planner's half: `planner.BinaryRequests`, the wire's `DeephavenRequests` (a statement's request alone), and the
  dialect's one question (`SqlDialect.writesTableOperations`).
- The refusals by name: Java's (`ExecutionPlan.Sql.planned()`), Python's (`statement_params`), and a text plan's
  (`QueryPlan.beyondItsText`); and the planner's, since PR #347's audit (should-fix 1): a statement written only as text
  on a database sent requests (`PlanMaker.text`), an execution's stamp on one (`ExecutionPlan.Sql.stamped`), and a
  script of statements on Deephaven (`Deephaven.script`).
- The tab carries a plan's request unread (`Plan.request` in `engine-client/src/relation-type.ts`: the plan's own
  value, with no typed shape and no reader; until the amendment a carried record of two, `plan-request.ts`).

**`main` never held the steps document.** "What goes away" above is the branch's: `DeephavenSteps`, its format name
and the tab's reader of it were never on `main`, and do not land.

**What unit 4 brings, the tab's session** (built 2026-12-18, a pull request of its own):

- The typed shape of a statement's request in TypeScript and its one reader (`deephaven-requests.ts`), and the
  session that fills, sends and checks a request (`deephaven.ts`), with the witness that what a session sends is the
  plan's bytes (`engine-client/test/deephaven-session.test.ts`). It reads every one of the request's 11 pieces;
  `EdgeOnlyDataTest` lists them as ruled by the user, plan data the tab's session reads (the amendment; until then 21
  pieces, pending the user's word): that guard measures Java's readers.
- The session's own messages, written by the tab's driver (the amendment): its release request and the ticket a read
  of rows names, held by the witness to the bytes Deephaven's definitions give (the release's fields held to them by
  `DeephavenMessagesTest`, through the tests' `ProtoRead.SESSION`).
- The refusal by name, in the tab's engines that send text, of a plan that carries a request
  (`query-engine.ts` `sentAsText`, read by the tab's DuckDB and the warehouse engine where each sends a plan's
  statement). The design's proof line "no other statement has one ... where the tab reads it" now holds in the tab.
  Measured gzipped, with and without it, on the amended unit (2026-12-18): 58 bytes of the grid page, 2 of the
  engine page, nothing of the notebook's module. No budget moved; the 150 bytes the user accepted (2026-12-18: "If
  the right thing to do is raise by 150 bytes I'm okay") were not needed.
- The one-sentence rule for a runtime whose statements are not SQL text (the branch's paragraph of
  `docs/TENET_CHARTER.md` A3 and its amendment of the invariants, the user's ruling of 2026-11-16, worded as the
  amendment below has it), with the runtime it rules.
- No page opens a session yet. The tab has no engine of a Deephaven connection until phase 3, and its plan runner
  refuses, by name, a plan of another database's type than its session's.

**What waits for later phases:** the engine a connection chooses, the live reader (its driver writes the publish
request), the session's counts and its signing in again (phase 3: cut from the session unit 4 lands, each with its
caller); the
held tables' export of the WebAssembly planner (a held table's read handed as its request: the deployment's Deephaven
half, phase 4), so `PlanJson`'s two writers of a request are private until then; the base (phase 5).

**The wire library's unread half** (the phase 2 design's question 3: `DeephavenWire.batch`, `keys`, `send`,
`stored`, `created`, `made`, and `ArrowSchema`): this unit gave none of them a reader. They are removed in commits of
their own, on the user's answer 3 (the phase 2 design: "10 okay").

**The proof on `main`:** `DeephavenRequestsTest`; `DeephavenDialectTest` (a statement's text and its request held
equal; its raise sites declared; a database sent text has no request, and the plan's records refuse the other
pairing); `PlanJsonTest`'s round trip of a request and its refusals; `PlanVersionsAgreeTest`; Python's refusal. The
seven real-server lanes are unit 5's.

## Amended (2026-12-18): the session's requests leave the plan for the driver

**Signed off:** the user, 2026-12-18: "Yes write the amendment and then implement it" (having asked how a database's
session, its tables, its setup and the other pieces that are not a query should be organized, especially Deephaven's,
and been shown four homes by lifetime: the query's plan, the session's profile, the database's own tables, and the
driver; and that one piece of this design sits in the wrong home).

**What changes.** A target does not carry the session's requests (the approach's second addition). Releasing an
export, the ticket that reads one, and publishing one under a shared name are Deephaven's protocol messages, the same
bytes for every query with one number written in. They are the driver's, as a JDBC driver's fetch and close and
MongoDB's `getMore` and `killCursors` are: written and sent by the driver, in no plan. A setting that changes what a
query means stays in the plan (MySQL's `ANSI_QUOTES`, for one); a message that decides no answer does not.

**What stays.** A statement's request, as designed: its bytes, its exports (each place, the operation exported, a
store's table as declared), how many answers it has, and its identity. These are per statement, as a SQL statement's
text is. The plan's new data is 11 pieces, where it was 21.

**What follows:**

- `ExecutionPlan.Target` is as on `main`; `ExecutionPlan.SessionRequests` is not added. A statement carries a request
  exactly when its target's database is one sent requests (`DatabaseType.sentRequests`, Deephaven alone), which the
  plan's record checks.
- The tab's driver writes the release request and the fetch ticket itself, as it already writes the session's sign-in,
  keep-alive and close. A test holds them to the bytes the real-server lanes proved, which a later Java or Python
  driver writes the same.
- Publishing is written by phase 3's live reader, in its driver; no unit before it sends one. Making tables on a
  Deephaven server (a deployment, the base) stays phase 4's and phase 5's, in plans of their own.
- The one-sentence rule (`docs/TENET_CHARTER.md` A3, and the invariants' ruling) reads: **a runtime sends only the
  plan's statements; its driver sends its protocol's own messages (sign in, keep alive, read, release, close), which
  decide no answer.**

**What it amends.** The user's rulings of 2026-11-16 (`docs/DEEPHAVEN_RUN_SIDE_2026_11_16.md` §2, §4.2 and §13 on the
branch): "no runtime encodes" now holds for every statement and no longer for the driver's own messages, and "the
session's requests declared once a plan" is withdrawn. Goal G4 holds: plan only plans, exec only execs; a release no
more makes the driver a planner than a `getMore` does.
