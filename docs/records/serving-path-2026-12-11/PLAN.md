# The serving path: the plan of work, start here (2026-12-12)

**Since 2026-12-15 the work starts at `docs/records/serving-path-2026-12-14/PLAN.md`** and its design,
`docs/designs/2026-12-14-serving-path-end-to-end.md` (the user, 2026-12-15: "Sign off yes"). This file stays the
record of what the user said, the research and its numbers, and the decisions ruled; its steps and its progress table
are replaced.

**For a session from any account.** Everything needed to do this work is here or linked from here: the goal, the
user's words, how an answer travels today (with file and line), the research and its numbers, the clean-sheet review
and what it changed, each step's brief with its spikes, what the user must rule, how to land, and the traps already
found. The design is `docs/designs/2026-12-11-serving-path.md` (one page; read it second). The measurements and the
programs that made them are `HOMEWORK.md` and `probes/` beside this file.

**History since 2026-12-15.** This plan is PR #276's, kept as the record of the work up to that PR's freeze. The work
was cut again by the end-to-end design (`docs/designs/2026-12-14-serving-path-end-to-end.md`) and its plan
(`docs/records/serving-path-2026-12-14/PLAN.md`; both arrive with PR #294), whose board says what is built and where.
A sentence below that says something is "not built", "not begun" or "not fixed", and a class it names that is since
replaced (`exec.KeptFiles`, `cache.HandleStore`, `exec/Turn`: one keeper, `exec.Keeper`, and one wait, `exec.Wait`),
describes #276 at its freeze, not this tree.

**Status, 2026-12-12.** The design is **signed off** (the user, 2026-12-12: section 3's checkpoint entry). Step A,
PR #252, is merged (`c4513ae8df`); step B, this folder's own PR, #255, is merged (`c102f31eda`). **The baseline is
measured** (the user asked for it before any step started: section 3; `HOMEWORK.md` 13), and **its targets are
the user's** (2026-12-12: "Agree with table", section 3's entry "the baseline's table"; section 6's last table; D24,
and D19 with it).
The baseline's PR, #261, is merged (`100ee17cca`), and so is #267, which takes the gate off the concurrency row
(`5bfcc71919`; D19); **step 0 is merged** (#266, `98570429ad`), its one question ruled (D25: the user, 2026-12-12,
"1 - option a", section 3's entry "the one-seam question (D25), ruled"). **The server choice was
revalidated at the user's asking before steps 1 and 2** (section 3's entry "the server choice, before steps 1 and
2"; `HOMEWORK.md` 14; #269, merged as
`4a6f8c6039`): Jetty stands by that record and by the user's word ("Jetty yes"). **Steps 1 and 2 are built, in a draft
PR, #270,** stacked on step 0. Of what they waited on, the one-seam question (D25), the wire changes
(`STEP2_WIRE_CHANGES.md`) and the logging provider's route (D5: "For logs your pick", the service file) are ruled.
The limits (D4) are measured (`HOMEWORK.md` 15) and built as the user's question of 2026-12-12 put it, each a flag
whose default is read from the machine. **#270's first audit failed** (2026-12-12, xhigh; section 3's entry "the
first audit of steps 1 and 2"): `/health` had no thread with both limits full on a machine of six processors or more,
which is fixed and tested; the default for the queries is back at what `main` runs (twice the processors, eight at
least), so the PR brings no new number but the other routes' limit (until D27: since 2026-12-13 the processors, 4 at
least, as the user ruled). **Its second audit passed** (high, no must-fix;
section 3's entry "the second audit of steps 1 and 2") and its CI is green. The user ruled the limits as built on
2026-12-13 (D4), the queries' default to move to the processors with D27's kept DuckDB file (their answer when the
session put it back), and D27 the same day (a DuckDB file kept open, in step 6). **Step 4's first try found the
pinned DuckDB driver unsafe to stream** (`HOMEWORK.md` 17: a query that fails late ends as a short answer with no
error): nothing of it is committed, and how DuckDB gets its cursor is a new question, D28 (the driver's 2.0.1.0
raises the failure, and is no drop-in: DuckDB 2 refuses the arrow lite writes for a lambda). **Since then (2026-12-13)
steps 1 to 3 and step 4's first part (MariaDB's cursor) are built, in one draft PR, #276, which replaced the stacked
drafts #270, #273, #274 and #275 so that one person can own it;** step 3's audit failed and its fixes are in #276, whose
own audit passed in its second round (medium, at `9cf15f505e`), failed its third on the rulings' record (stale text, at
`e715ad22b7`) and passed its fourth (medium, at `62650fc44e`; section 11). The user ruled #276's decisions on 2026-12-13
(section 9), the last of them (D4's default for the queries: with D27's kept file) after the rest. Then PostgreSQL's
cursor (step 4's second part, D10), H2's (its third part) and D29's follow-up (MongoDB's statements and legend-engine's
door under the run control, step 6's "Before this step") were built in #276, and the three questions they raised put to
the user (D32 to D34), ruled 2026-12-13 ("1-3 yes"). Then D27 (a DuckDB file kept open, the queries' default moved
with it to the processors, 4 at least) and a connection's `queryTimeOutInSeconds` bounding its run (the follow-up the
user ruled "1 - B yes") were built in #276 (2026-12-13); D27's audit failed (round 9, section 11) and its fixes are in
#276, the keeper's question put to the user (D35, ruled: one keeper); the timeout's audit failed (round 10, section
11), its fixes are in #276, and what "1 - B yes" did not cover was put to the user (D36, D37, ruled). Round 11 failed
and its fixes are in #276; then the user froze #276 (section 3, "Yes"): no new feature, every number and ruling in
its text checked against its source before a fourth audit, and one design for kept and pooled databases (D12, D13's
"busy", D35, D39) before more of their code. Nothing else of this plan is built. Step B's branch was cut from main at `9db5e751` (PR #165, the
Arrow data path's P0, merged 2026-12-11 as `93005e7c81`), and section 5's files and lines are that commit's; main has
moved since (its rules of 2026-12-12 among it).
Progress goes in section 11, one line a PR.

**Status, 2026-12-15.** #276 does not merge. What it built for steps 1 to 4 lands as PR #298 (the transport and its
limits, the run's control, the cursors), and its keep-alive, query timeout and end-of-answer status as PR #300, both
cut from #276's audited tree by the serving path's second plan (`docs/records/serving-path-2026-12-14/PLAN.md`, on
PR #294), which is the program's start page from the day it lands. Where the text above and below says a step is "in
#276" or that nothing reaches `main` until #276 merges, read #298 and #300. Not shown yet for step 4, and owed: a
capped heap's read through lite on each server database, and the scorecard's memory rows (step 4's "As built", its
"Left in step 4"). D10's home is ruled (its row in section 9, with the user's words); the day's later entries of
section 3, that one among them, land with #300.

**This is the second draft.** The first (2026-12-12, on the branch `claude/sweet-mendel-0cnjcc`, the first commit of
step B's PR) had five steps. The user asked for a clean-sheet look at it (section 3); section 7 is that review, and the
steps below are its outcome. The steps' numbers changed after 2; section 7 maps old to new.

## 1. The goal

Between a database and a client, lite's server computes nothing: it carries the answer. So the serving path should cost
what the database and the network cost, and stay healthy whatever clients, queries and models do. The user, 2026-12-12:
"Want the end product to be an expert system", read here as: built as a specialist in serving systems would build it,
every limit named and proven, nothing left unbounded. Six measures:

- **Speed:** lite adds little over the database's own best export. DuckDB, 10,000,000 rows by 5 columns: today the JDBC
  read alone is 3.7 s; DuckDB's own Arrow export is 0.28 to 0.35 s (`HOMEWORK.md`, section 1).
- **Memory:** bounded by one batch per request, in every format, in the whole process: the JVM's heap and the memory a
  database's engine or driver holds for the answer. Today the same DuckDB answer peaks at 718 MB resident under a 256
  MB heap (`HOMEWORK.md`, section 6).
- **Isolation:** a slow or stalled client costs only itself; an overloaded server says "busy" at once; health and
  control routes always answer; one model's database cannot take the machine's threads or memory.
- **Control:** every run has a deadline, and can be stopped: at its deadline, at the server's stop, or when its client
  is gone. Stopped means the database stops working for it. Today nothing stops a run.
- **Ending:** every answer ends saying whether it is whole, and if not, why.
- **Sight:** every request leaves a line (the route, the status, the bytes, the time, how it ended), and every refusal
  and cancel is counted. What cannot be seen cannot be run.

And with the fewest outside jars, each behind a wall that cannot leak into the planner.

## 2. Read first, in this order

1. `AGENTS.md` (the rules; it overrides any default), then the rulings its sections link for the areas you touch.
2. This file, then the design (`docs/designs/2026-12-11-serving-path.md`), then `HOMEWORK.md`.
3. How to land: `docs/decisions/merge-flow-2026-12-10.md`, `tools/ci/AUDIT_BRIEF.md`, `docs/GATES.md`; Bazel in a cloud
   session: `docs/CLOUD_SESSIONS.md`.
4. P0 as built: `docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`, section 3 (the scorecard), section 4 ("P0 as built"),
   section 5 (decisions 1 to 10). Its P1 to P6 are replaced by this plan (step B records that).
5. On GitHub (`gh api`): PR #165 (the review `6230368155` of 2026-12-07; the rulings comment `7550226716` of
   2026-12-09; the audit record `7631557549` of 2026-12-11), issue #171 (the first clean-sheet design: its five
   guarantees and its proposals for "busy" and an end-of-answer status are reused below), PR #217 (a contributor's
   draft design for connection pools: `git fetch origin pull/217/head`).
6. For step 8: `warehouse/src/main/java/com/legend/warehouse/server/duck/` and
   `docs/WAREHOUSE_FFM_HOMEWORK_2026_09_26.md`.
7. The rulings this rests on: `docs/RESULT_BOUNDARY_PROGRAM_2026_10_26.md`, R8 and R9 (section 1) and section 2; for
   step 3, the ruling that a run takes data from its caller (`docs/PLAN_AS_DATA_2026_11_07.md`, `ProductRun`'s class
   comment, the guard `SystemArchitectureTest.aRunTakesDataSealedSourcesAndNamedReceiversAlone`); for steps 3 and 4,
   `docs/TENET_CHARTER.md` A3 (what exec does beyond sending a plan's text).

## 3. The user's words (what governs, verbatim)

- **2026-10-26, R9** (no third-party dependency in the compiler, the WebAssembly planner or the native image): "I don't
  want to compromise on that". The same program's section 2: "If a measured gap ever shows on a route that could hand
  over Arrow buffers as they are (DuckDB through the foreign-function API in core, a cloud driver's Arrow results), an
  Arrow-backed batch implements the same accessor and no writer changes."; its section 8, of that route: "never in the
  compiler or the native image, never the default".
- **2026-12-09, on PR #165** (from the plan document, section 5, and the rulings comment): the plan "lands as a draft";
  "Decision 2 (the JDK server now; Jetty only if spike S4 measures a gap): accepted."; of the thread pool, "accepted. A
  bounded queue that answers 'busy, retry later', per-database limits and a separate pool for control routes are
  wanted, together, in the follow-up (#171), not in this PR."; the direction "One streaming mode": every answer, on
  every door and in every format, is written by its writer to the response as the run produces it (the plan's top
  note has the full text).
- **2026-12-11, of the 30 s wait PR #165 dropped:** "we shouldn't optimize probably for multiple connections to same in
  process database - we can spin up multiple but probably always only one reader each - that was kind of a simplifying
  assumption in my mind not to make this a huge refactor and huge machinery for a case that is not going to happen".
- **2026-12-11, merging PR #165:** "I'd like to get this merged if you don't have crazy bad reaction to it and then we
  can work on it here to make it better".
- **2026-12-11, the step back:** "I'm also very happy to rewrite the code we just merged if gets to a better outcome for
  the product. How do you think we should attack the problem clean sheet with no constraints? Don't let prior rulings
  or my ideas cloud your judgement".
- **2026-12-11, dependencies:** "We can let very select and slimmed down dependencies into the serving part - that
  should be a super walled off space that can never leak"; "I think we are going to have to allow for jetty if we want
  a enterprise grade server but it should be the most most slimmed down possible version of the jar"; "we should LOOK
  at the arrow jars and see how helpful they actually are"; then "I don't think it is a MUST to do our own private
  jetty jar but I would love to have as slim dependencies as possible".
- **2026-12-11, on the first draft of the design:** "Why is there an arrow fallback to jdbc?"; "Why are things like
  connection pooling and streamed json out of scope?"; "Why do we need reflection? That is a deal breaker"; "Didnt we
  already implement duckdb arrow through c lib in warehouse?". The design was rewritten for all four: one way into
  DuckDB, no reflection anywhere, pools and every format in scope, the warehouse's binding reused.
- **2026-12-12:** "Can you write up a full holistic plan here of what we want to get done and how?" (the first draft
  of this file).
- **2026-12-12, handing the work to the session that wrote this draft:** "Bring me each step's open decisions (the
  plan's section 8) together, each with your recommendation, at that step's checkpoint. Don't post on issues or on
  other people's PRs, and don't push to main, without my word. Keep the plan's progress table up to date as PRs land.";
  "Also check issue (might be 171) that has some of its own ideas, don't over index on that but just another input if
  helpful"; "Can also have java http server stay as test server if helpful, if not we go full on jetty"; "Take a clean
  sheet look at the design and plan, tell me if it's the right plan and if you like it or what you would change";
  "Then come up with final design and plan we can look at together and execute on"; "Feel free to do spikes or write
  spikes into the plan as needed"; "Want the end product to be an expert system". (The decisions are section 9 now.)
- **2026-12-12, questions on the second draft**, each answered from a run where one could be made (`HOMEWORK.md` 4,
  11 and 12): "What are jetty 4 jars?  What does each do/have?"; "Do we want to repackage our own single slim jetty
  with only what we need?  Or bad idea" (answered: a bad idea, and the design keeps the four jars as published); "Am
  I reading correctly that we still need to roll our own slow client code?  What do expert systems do?  Http servers
  don't have this built in?" (answered: Jetty cuts a reader that stops and limits the data routes by settings; the
  run's deadline bounds a reader that is slow but never stops; the one piece of our own is step 3's watch of the
  connection); "Does http2 help?  Does everything support that" (answered: with a client that leaves, yes, and not
  every client speaks it; kept under "later").
- **2026-12-12, the checkpoint: the sign-off.** Asked "What are the questions so we can implement", the user was put
  eight, numbered, each with a recommendation: (1) merge PR #252; (2) "Sign off the design in PR #255?"; (3) allow a
  third audit round on PR #255; (4) step 0 as its own PR (D2); (5) one row for this plan in
  `docs/decisions/standing-documents.md` (D3); (6) the scorecard's concurrency row (D19); (7) this design in place of
  a separate P0 design page (D22); (8) one thread pool with a limit on data routes, and "busy" at step 6 (D23). Their
  answer, whole: "1 okay", "2 okay", "3 okay", "4 yes", "5 okay", "6 what is the concurrency row do", "7 okay",
  "8 okay". So D19 was still open then (it was explained to them, with the choice, the same day; ruled later that
  day, the entry "the baseline's table" below).
- **2026-12-12, the baseline, before any step.** After the checkpoint: "What does the number in the concurrency row
  mean" (answered from the card's code: four requests at once, their time over four singles', times 100); then
  "Should we actually measure that as part of this work at understand the number and what we want it to be in our new
  version?  Same with speed and the others too?  Before we start". So every measure of this path was taken beside its
  floor before step 0 (`HOMEWORK.md` 13), and what each should be in the new version is put to them as section 6's
  last table (D24, with D19).
- **2026-12-12, the baseline's table.** The baseline was reported to them with a table, "Proposed targets" (section
  6's last table here, row for row; its row for the scorecard's concurrency ratio read "none; stop gating it", step
  "now"), and one question: "Do you approve taking the gate off the concurrency row, adopting the targets in the
  table, and merging PR #261 once its audit passes and its CI is green?" Their answer, whole: "Agree with table".
  How it is read here, the reading the agent's and the words theirs: the table's targets are adopted, every row's
  (D24); the concurrency row is one of its rows, so its gate comes off and it is reported (D19, the way (b)); and
  PR #261, which records the table, lands on that word (AGENTS.md, "Landing a change": the user's go-ahead on a
  change, as described to them, is the word for the plan text that records it).
- **2026-12-12, the server choice, before steps 1 and 2.** With step 0 in its PR and the Jetty work begun: "Hi!  Can
  we revalidate our server choice?  Should we compare some of most minimal but battle tested product java servers?  I
  wonder if there are better choices?", and, told that Helidon looked the weakest on paper and was being run: "Why
  not helidon". Jetty was the only server this work had run; steps 1 and 2 were stopped, and four servers were put
  through the same checks (`HOMEWORK.md` 14). The record's answer is that Jetty stands. Told so, with the table:
  **"Jetty yes"**. Steps 1 and 2 go on. In the same message, on D25 (step 0's audit: whether the transport's call into
  the server counts on the one-seam scoreboard), a question and not yet a ruling: "Why doesn't that transport class
  thing count when we're using built in". Answered: before step 0 the JDK's own server made that call, and the
  scoreboard reads our classes alone, so it was never seen and never judged (its limits say a lambda's later calls
  "are not seen ... (its caller is the JDK's)"); since step 0 a class of ours makes it. **D25 stays open.**
- **2026-12-12, the one-seam question (D25), ruled.** With steps 1 and 2 built in their draft PR, the question had
  become two calls of one kind: the transport handing the server each request (step 0's), and the transport's
  module starting the server (step 2's, which the scoreboard sees and refused). Put to them as three options: "(a)
  Recommended: treat both as the door's entry. I write both so the guard sees them and list them in the guard by
  name as the two entries; every other call still counts. Totals stay 164 (ruled seams) and 318 (raw). Neither call
  decides anything by who is asking, and if counted they could never reach the goal's zero. (b) Count them: the pins
  rise by 4, to 168 and 322. (c) Move `main` back into the core, which then finds the transport with
  `ServiceLoader`. That adds a lookup the signed-off design said it would not have, and the per-request call still
  needs (a) or (b)." Asked the same day to say the decisions "clearly in detail in plain English with any
  downsides", the session put (a) again as: "Name the two calls as the server's front door and exempt them (my
  pick). The count stays at 164. Downside: this is the first exception in a guard built to have none, and exceptions
  are how such guards erode. The list would be fixed at exactly two entries, so a third fails the build. It needs a
  small change to the guard." Their answer: **"1 - option a"**. Step 0 carries its half: the server hands its
  transport a class, the guard reads the transport's call, and `OneSeamScoreboardTest.DOOR_ENTRIES` names it, a
  pinned, exact list that grows only on their word; steps 1 and 2 add the module's `main`, a row for each hook type
  its call reaches (three). The ruling is recorded where the rule lives with steps 1 and 2
  (`docs/decisions/one-seam-goal.md`, "Amended (2026-12-12)"; step 0's audit, round 2, asked for it).
- **2026-12-12, the same message, on steps 1 and 2's other three decisions.** They had been put with the one-seam
  question: 2, the limits' numbers as built (D4); 3, the logging provider's route (D5), the service file recommended;
  4, what a client sees change and the deleted `WriteStallTest` (`STEP2_WIRE_CHANGES.md`). Their answers: **"4 -
  okay"**: the wire changes stand. **"2 - what is the expert way to do this"**: a question, not a ruling. Answered:
  the expert's way is to measure where what the server finishes a second stops rising and to set the limit there,
  each limit a setting; the measurement is `HOMEWORK.md` 15, and D4's row carries what it recommends. **"3- which
  guard trips and why"**: a question, not a ruling. Answered: `ServiceLoaderSitesTest`, whose `PROVIDERS` pins every
  `META-INF/services` file of every product jar, so a new file fails until a row with a dated reason is added.
  **D4 and D5 stay open**; the measurement found a defect of today's server, which is D27.
- **2026-12-12, on the limits and the logging.** Put to them with the measurement (`HOMEWORK.md` 15): the limits as
  recommended (D4: the processors by default, the limit and the body's bound each a flag, every route but `/health`
  under a limit), the service file for the logging (D5), and the kept-open file database brought forward (D27).
  Their answer, whole: **"For 2 should it all be configurable based on server size and connection pool config"** and
  **"For logs your pick"**. The second rules D5 by leaving the choice to the session, whose pick is the one it
  recommended: the service file, with its row of `ServiceLoaderSitesTest.PROVIDERS`. The first is a question, not a
  ruling. Answered yes, and built so in #270: every limit is a flag of the server's (`--max-queries`,
  `--max-control`, `--max-body`, `--stop-wait`, beside `--write-stall`), every default is read from the machine (its
  processors as the JVM counts them, a container's share where one is set) or stated once, and the server says what
  is in force when it starts. "Connection pool config" has nothing to read until step 6 makes the pools: there a
  database's own bound is its pool's size and an engine's threads and memory are shares of the server's budget (step
  6's brief says so now, as the session's proposal). **D4 waits for their yes to that reading; D27 was not
  answered.**

- **2026-12-12, on the pace.** Their words, whole: **"Dude have we seriously still not done anything?  This is
  crazy - how we do actually start the real work - we've literally done zero"**. It rules nothing. What the session
  took from it: a question is asked once, with everything open beside it; work that needs no word of theirs goes on
  meanwhile; and a step is built with this plan's recommendation where the rules leave the choice to the session.
  What stays theirs is what the rules reserve (`AGENTS.md`, "Asking the user"): a number the design says is theirs
  (D4), a test's answer moving, a new difference from legend-engine, a pin rising, a change to a ruling (D21),
  anything irreversible.
- **2026-12-12, the first audit of steps 1 and 2** (#270, on `8cac3c7033`, xhigh: fail; its report is on the PR).
  Two must-fix. (1) `/health` and every new connection had no thread with both limits full wherever Jetty parked two
  or more of the pool's threads for itself, which it does from six processors or from a limit of eight: shown on the
  shipped binary, missed by every run of the session's (4 processors, limits of 2 and 2). Fixed (`setReservedThreads(0)`),
  with a test at 16 and 16 that fails without the fix, and run again on the binary at 6, 8 and 16 processors
  (`HOMEWORK.md` 16). (2) The limits' numbers are the user's (the design says so), and the build differed from the
  design: the queries' default was the processors where the design recommended P0's `max(8, 2 x cores)`, and the
  other routes' limit is new. The audit also showed what the smaller default cost today: with 4 inside, the failure
  of D27 met any load of 4 clients or more (6 and 41 of about 790 requests at 16 clients), where `main`'s 8 inside
  meets it only at about 4 clients. **The default is `max(8, 2 x cores)` again**, `main`'s own number, and the
  processors wait for step 6, whose kept database ends that failure. What is left to rule in D4: the other routes'
  limit (`--max-control`, the processors and four at least), the flags themselves, and the two numbers nobody has
  ruled, the body's 64 MiB with its 413 and the stop's 10 s. Its three should-fix (a stop
  whose wait elapsed threw; a transport stopped before its start kept its port; `THIRD_PARTY_NOTICES.md`) and five
  nits are fixed with it.
- **2026-12-12, step 4's first try** (no PR; `HOMEWORK.md` 17). The plan's step 4 turns on the DuckDB driver's
  streamed results. The step's own test, a query that fails at its row 5,000,000, showed that on the pinned driver
  (1.5.6.0) such a read ends at row 4,935,680 with no error, and nothing in JDBC says so afterwards: a short answer
  that reads as whole. The driver's newest release (2.0.1.0) raises the failure on the read. Nothing was committed.
  The question it leaves is D28.
- **2026-12-12, the second audit of steps 1 and 2** (#270, on `b368a86b8d`, high: pass, no must-fix; its report is
  on the PR). Round 1's findings are fixed, the first shown on the shipped binary in six configurations (the
  defaults at 1, 2, 6 and 8 processors; `--max-queries 16`, and 64 with `--max-control 32`, on 4). It holds that D4
  is still an open escalation: its pass does not clear the PR to merge until the user's answer is recorded. Two
  should-fix: the stop's one line of the log is never seen from the shipped server, whose only stop is the JVM's
  shutdown, where the JDK's logging is closed before the line is written; and two of the committed probes do not
  compile (a rename of the files rewrote two identifiers inside them). Five nits. Those that are Markdown are fixed
  in #270, which the audit carries across; those that are code (the line written to standard error, the two
  probes, what `--stop-wait 0` does and says, a second failure of a stop taken for the elapsed wait, a test's
  comment) are a follow-up PR with an audit of its own, so that #270 needs no third round.
- **2026-12-12, DuckDB 2.0.1.0 under lite's tests** (no PR; `HOMEWORK.md` 17's last part). D28's way (a) was
  tried here before asking: with the pin moved, core builds and 35 of exec's tests fail on one cause, DuckDB 2
  refusing the arrow the DuckDB dialect writes for a lambda. The move is a dialect change before it is a version
  change, so D28's recommendation is now (b). The pin's edit was not committed.
- **2026-12-12, the follow-up to #270** (#273, a draft stacked on #270, the branch
  `claude/serving-path-steps-1-2-followup-2f1ffk`; it merges after #270, with its own audit). The second audit's
  findings that are code: the
  stop's line is written to standard error, where the JVM's shutdown can still write (shown on the built jar under
  SIGTERM: `HOMEWORK.md` 16); a second failure of a stop is thrown, not taken for the wait's; the pool is given
  one second to stop whether the wait ran out or none was asked, so `--stop-wait 0` interrupts after half a second
  where Jetty's default left 2.5 s; the usage text and the transport's words say what happens; the two probes
  compile again; a test's comment is true. With it, steps 3 and 4's homework for the drivers that can be run in
  a session (`HOMEWORK.md` 18 and 19).
- **2026-12-13, DuckDB 2.0.1.0 under a PR's CI** (#272, a draft probe, never to merge; the branch
  `claude/serving-path-duckdb2-probe-2f1ffk`). 34 targets fail, 40 test cases, none red on main; answers move and
  the judges disagree on an error's text (`HOMEWORK.md` 17's last part). D28's recommendation stays (b).
- **2026-12-13, one PR for what is built** (the user, in the session's chat): "I don't want to push anything to main,
  can we do one single stacked PR? I want at the end to give it to another person working on the project to own".
  Steps 1 and 2, the follow-up, step 3 and step 4's first part are one draft PR, #276, against `main`, with one audit
  of the whole in place of the four drafts' (#270, #273, #274 and #275, each closed in its favour with a comment). It
  sets aside, for these steps and on their word, the design's landing rule ("each step its own PR or PRs ... (steps
  1 and 2 one PR)", the design's "Tier and landing"). Nothing of it reaches `main` until #276 merges, which waits on
  the decisions of section 9; it is built to be handed to another person to own.
- **2026-12-13, the first answers on #276's decisions** (the user, in the session's chat, answering the twelve put
  together with their recommendations): D6 "deadline okay - can it also be specified per query / request? Or bad
  idea?"; D9 "okay - again why asking is there some hidden nuance here?"; D29 "okay, def need follow up though"; D28
  "we can wait but we should also explore upgrade as followup"; D31 "yes"; D10 "I think so yes but again what if any
  downside" (held until the downside is answered). D4, D7, D8, D21, D27 and D30 came back as questions, answered in
  the chat; their rows stay open.
- **2026-12-13, the rest** (the user, after the answers and the session's view of all twelve, "Are these the right
  decisions? Do you like all 12"): "yes record them and add the follow-up before step 6". D4 (the limits as built,
  and the queries' default to the processors now), D7, D8, D10, D21, D27 and D30 as recommended; a request's own
  deadline a follow-up (D6); the follow-up that puts legend-engine's door and MongoDB under the run control lands
  before step 6 (D29; their words, "add the follow-up before step 6"). The session then held D4's default for the queries and put it back to them: its
  row says why.
- **2026-12-13, D4's default for the queries** (the user, after "Teach me why the query limit change is a big deal?  I
  thought it's a config parameter. Now" was answered in the chat): "lower it with the DuckDB file change, and run round 4".
  The default moves to the processors, at least 4, in the change that keeps a DuckDB file open (D27, step 6), not
  before.
- **2026-12-13, D32 to D34 and D10's home** (the user, answering the four put together with their recommendations,
  D10's home being whether its transaction is C1.1's or a fourth case of A3): "1-3 yes", then on D10's home "what do
  we send and how? Why not on the connection?", answered with a probe (`HOMEWORK.md` 22) and its row open until they
  rule. D32: the edge golden's moved answer accepted and regenerated; D33: MongoDB's check-only stop accepted, the
  bound of a command a follow-up; D34: legend-engine's door's control and its 500 accepted, with a register row.
- **2026-12-13, the open decisions with real alternatives** (the user, answering the session's list of them, each with
  its downside): on a connection's `queryTimeOutInSeconds`, "1 - B yes" (B as put: folded into the run's deadline, the
  run stopped at whichever comes first, the server's deadline or the connection's timeout, for the whole run, with a
  register row for the difference from legend-engine's per statement); on D12's and D13's numbers, "2/3 - are we just
  guessing or have we tested core/pct/rcorpus/stress corpus and real world to know how to calibrate properly with
  data?" (they are not measured: their measurement is owed before the numbers are ruled, step 6); on D15, "4 what
  about arrow?" (answered by a probe, `HOMEWORK.md` 24); on D16, "5 I think at least some spikes are a go for sure, I
  thought we already have this working in warehouse though, duckdb 2.0 def worth a look either way"; on step 5 and PR
  #259, "6 let's look at theirs send see, if we like it we wait"; on D10's home, "D10 home no idea what this means"
  (explained in the chat; its row open); and "Do we have a real plan on server connection pooling?" (answered in the
  chat: not yet, a design owed at step 6).
- **2026-12-13, D10's home, ruled** (the user, in the chat, after asking "Why aren't the options in the driver/connection
  itself like setting timezone or h2 legacy mode?  And why aren't begin/end also first class in the plan itself",
  answered with where a setting can live today and why PostgreSQL's cannot be a session statement; then "I see, so
  maybe it does belong in the exec layer" and "What's your unbiased view now that we have all the facts", answered:
  exec, as built, since the transaction changes nothing in the answer, only how it travels, and is pgjdbc's mechanism
  for a streamed read rather than PostgreSQL's requirement; asked "Do you want D10 recorded under C1.1?"): "Sounds
  good". D10's transaction is C1.1's, as built; A3's list stays at three.
- **2026-12-13, D38, round 11 and a log of real use** (the user, in the chat, answering the remaining questions as put
  to them one by one, D12, D13, D35, D36, D37, D38, pooling, a third audit and a log being 1 to 9): "6 - okay" (D38: an
  inline connection's dropped row mappers fixed in a PR of its own, after #276); "8 - yes" (a third audit of #276, at
  xhigh); "9 - don't have anything yet so can skip" (no log of real use, so nothing calibrates D12's and D13's
  numbers; they are not ruled). Items 1 to 5 and 7 were questions back, answered in the chat; not rulings.
- **2026-12-13, D12, D35, D36, D37 and D39** (the user, in the chat, answering the same items, 1 to 7, as revised after
  their questions; their numbers follow that message's sections, 1 to 7, the seventh HikariCP, and its closing list
  restated the asks, unnumbered, the D rows quoting it): "1 - okay idle" (D12: an idle close after 10 minutes, not an explicit one; the cap and the `ATTACH` spike not
  asked); "3 -
  okay" (D35: one keeper); "4 - okay" (D36: no default of 3600; the client's timeout honoured where a door receives
  one; the difference from Pure a register row); "5 - okay, I think this is a server/harness concern - what do you
  think?" (D37: no timer outside a server; the limit recorded; agreed in the chat); "6 - okay" (D38, again); "7 -
  okay" (D39: the spike, HikariCP against a pool of lite's own on the failure cases; which pool not asked). Item 2, D13's reads sharing a kept database, was a question back ("2 - do you like
  this or only bc I asked"), answered in the chat; not a ruling.
- **2026-12-13, #276 frozen; D13's reads sharing dropped; one design for kept and pooled databases first** (the user,
  in the chat, after asking "D13 how complex/expensive/hard is to change in our codebase? Will datacube actually
  benefit or only java executor?" and "Another audit maybe but before you need to take a step back and instead of just
  fixing what audits saying and ask if we are designing/implementing right thing ? Like we need to reflect on why audit
  finding huge problems every time?"; told that DataCube only plans on lite (`query/plan`, `query/type`; its rows read
  by the browser's DuckDB or the Python host's), so reads sharing helps only requests run on lite's server against a
  kept in-memory database, a project's test or demo data; that the audits' findings were waits found one at a time,
  text claimed without checking its source, building ahead of a decision and guards not run; and that the last rounds
  hardened kept in-memory databases while pooling, "busy" and DuckDB's C library waited; then asked "Do you agree to all
  three: freeze PR #276 and do those checks before a fourth audit, drop D13's read-sharing, and write the
  kept-and-pooled-databases design (pooling first) before more code?"): "Yes". So: #276 takes no new feature; every
  number and "ruled" claim in its text is checked against its source and every guard run before a fourth audit; a kept
  in-memory database stays one request at a time (in the order asked, each wait stopped with its run); and D12, D13's
  "busy", D35 and D39 are decided together in one design page, pooling first, before more of their code.

The checkpoint's entry is the design's sign-off; none of the others is. Never write a ruling or words the user did not
give. The entries of
2026-12-11 and the first of 2026-12-12 were recorded by the session that wrote the first draft, from its own
conversation; they are not on GitHub, and the session that wrote this draft could not check them (the owner's reason
for the 30 s wait is on #165 in other words, comment `7631557549`).

## 4. Where things stand (2026-12-12)

- **PR #165** (contributor `rafaelbey`): merged 2026-12-11 as `93005e7c81` (head `35c4b83a8b`). The owner's side
  promised on it (the audit record, `7631557549`) a follow-up "straight after the merge" with two must-fixes: (1) the
  scorecard's speed row reported without a gate until the nightly has about two weeks of history; (2) a signed-off
  design page and two corrected sentences in the records. Step A does (1); step B does (2), with one difference the
  user accepted (D22, 2026-12-12): the record named a page of P0's own,
  `docs/designs/2026-12-07-arrow-data-path-p0.md` ("P0 as built, the rulings of 2026-12-09, and decision 9's wait
  dropped, with the owner's reason"), and this design stands in its place (say so on #165 only on their word).
- **Step A is PR #252** (branch `claude/serving-path-step-a-2f1ffk`), merged 2026-12-12 as `c4513ae8df` on the
  user's word: tested, CI green, both rounds of its audit passed with no must-fix and their findings fixed. The audit
  found that on GitHub's runner the row nearest its limit is concurrency (50 to 56 against 57), which was put to
  the user and ruled (section 9, D19).
- **Issue #171** (open): its order of work is replaced by this plan. **PR #217** (draft, docs only, head `d8f9c7c5`
  on 2026-12-12 at 13:47Z, not reviewed by the owner's side): `docs/designs/2026-12-11-connection-pools.md` with
  probes in `docs/records/connection-pools-2026-12-11/`; it asks nine rulings (step 6).
- **Step B is PR #255**, merged 2026-12-12 as `c102f31eda` on the user's sign-off. **The baseline** (the user's
  question of 2026-12-12, section 3) is this folder's next PR: `HOMEWORK.md` 13, the probe and its runs, section 6's
  last table, and the three findings of #255's third audit round that no audit carried across.
- **PR #259** (the contributor's, draft, opened 2026-12-12, head `1639871682` that day; not reviewed by the owner's
  side): "#171's step 1: every JSON answer streamed on both doors, as Arrow is since P0". It is this plan's step 5 in
  substance, built on #171's order of work and on today's server (two lines of `LegendHttpServer.java`), not on step
  0's contract. It names two changes of behaviour for the owner (a JSON answer that fails after its first 64 KiB is
  cut, as Arrow's is; a JSON answer from a kept database holds that database while its client reads) and asks which
  design its audit may name. The baseline has its "before": a JSON request's first byte at 98 to 99% of the request
  (section 6). Read its head again before step 0 or step 5 touches the same files; it is the contributor's PR, and
  what becomes of it is the user's call.
- Nothing else is in flight for this path.

## 5. How an answer travels today (main at `9db5e751`)

**The server.** `core/src/main/java/com/legend/server/LegendHttpServer.java` (954 lines) is the only class anywhere in
core, the test runner or compatibility that names `com.sun.net.httpserver` (the warehouse's and the SDLC server's own
servers name it too, and stay). It is in `:server_lib`, one of `//core:core`'s targets, which reach no jar: so a
library's transport cannot live there. `HttpServer.create` at :152; handlers on `Executors.newFixedThreadPool(max(8, 2
x cores))` of platform threads at :65 ("never virtual: a native driver's blocking call would pin a virtual thread's
carrier"), its queue unbounded; `/health` at :232; a request's body read whole with no limit (`readAllBytes`, :390 and
:605); the streamed body holds the first 64 KiB (`HELD`, :462) so an early failure is still a proper HTTP error and a
small answer goes whole, then sends chunked; HTTP/1.0 clients get the whole answer. Each handler (`LspHandler`,
`LiteHandler`, `ModuleHandler`, `DiagramHandler`, health) speaks `HttpExchange` itself. `WriteStall.java` (230 lines)
times each socket write and cuts a client that accepts no bytes for `--write-stall` seconds (default 20, must be > 0
and < 30); its run then lets its database go, about 22 s after the client stops. `stop()` waits 10 s for handlers. The
edge's routes mount through `MountProvider` (`LegendHttpServer.Mount`), found by `ServiceLoader`
(`ServiceLoaderSitesTest` pins every site and provider). `new LegendHttpServer(` is written at 15 places outside docs:
13 in tests and two in the product, `LegendHttpServer.serve` (:927; the class's `main`, `//core:server`'s
`main_class`, calls it, and so does the edge's `EdgeServer.main`, which no shipped binary names: two test-only plants
do, `//core:planted_edge_rooted_artifact` and `//core:planted_opt_in_carrier`, the fixtures of
`ShippedArtifactRootsTest.theRootCheckBites`) and `EdgeServer.loopback`
(`edge/EdgeServer.java:88`: the development server, started by three tests). There is no packaging beyond
`server_deploy.jar`.

**The routes that return data.** Lite's `POST /api/lite/v1/query/run`, body `{model, query, runtime, format, params?}`,
`format` required, `json` or `arrow` (`LiteV1Planning.java`): `json` answers `{shape, columns, rows}` built whole;
`arrow` answers `application/vnd.apache.arrow.stream`, streamed since P0. `query/plan` answers the plan without running
it. legend-engine's `/api/pure/v1/execution/execute` (`edge/PureV1Routes.java`): TDS JSON built whole, or with
`?serializationFormat=ARROW_IPC` a zstd frame (no content size) around an Arrow IPC stream, streamed, sent as
`Content-Type: application/json` with `x-legend-response-format: FormatNotSet` (upstream's headers, matched on purpose).
No route offers CSV, though `result.CsvWriter` exists. `LiteV1Api.Response`, `Buffered` and `Answer` are in `:lite_v1`,
on the plan side (the WebAssembly and native hosts use them too).

**The run and the read.** `com.legend.Execution.run(...)` drives `exec.PlanRunner`; `ProductRun` holds the run's
session open until the answer is written to the socket. JDBC is the read: `exec/JdbcStatements.java:452` loops
`rs.next()` with `JdbcDecode.Reader.row`, a new `ArrayList` a row and `getObject`/`getString` and a decode a cell.
`result/Batcher` fills `result/Batch` (columns of `long[]`, `double[]`, `boolean[]` or boxed `Object[]`, each with a
null mask; 1,024 rows) a row at a time; writers read it back a cell at a time through `Batch.get(row, column)`.
`result/ResultSink` (`columns`, `batch`, `end`, one thread, in order) is the one streaming protocol (R8). The writers:
`ArrowWriter`, framed by `//arrow_ipc` (lite's own FlatBuffers framer on `java.base`, shared with the warehouse);
`JsonRowsWriter`; `CsvWriter`; legend-engine's in `com.legend.edge` (`EngineAnswers.Planned`, `PureV1Writer`,
`PureRelationTextWriter`). Per-cell Java work happens three times: the read, the batch fill, the writer. **Exec sets no
fetch size and no timeout and never calls `Statement.cancel()`** (none in `core/src/main/java`).

**Connections** (`exec/Sessions.java`, `exec/PlanSessions.java`, `cache/HandleStore.java`). `Sessions.Opening` (:563) is
`Url` (a new `DriverManager` connection for every use: every file or server database, so no reuse at all), `Named` (an
in-memory database the connector keeps by name: H2) or `Held` (an in-memory database living as long as its one
connection: DuckDB, SQLite). Kept databases (the platform's, `Held`, auto-named `Named`, projects' in
`PlanSessions.PROJECTS`) sit in a `HandleStore` keyed by content hash with "No eviction" (`HandleStore:26`) and are
lent one request at a time through `Sessions.locked` (:317), a plain lock (the 30 s wait was dropped). A project's key
is its database's declaration, the model's stores and Data rows and its ONCE loads, so every edit of one makes a new
database and the old one stays. The system catalog (`exec/SystemDatabase`) is one per process per engine, behind its
own turn lock. A connector may bring its own sessions instead of JDBC (`DatabaseConnector.ownSessions()`, `open(def)`;
MongoDB's does, in `core/src/main/mongodb/`), giving its own `exec/Statements` (`query`, `rows`, `update`, `columns`,
`describe`, `inTransaction`, ...; rows handed on one at a time). **The product opens no connection that carries a
credential** (`Sessions.openingFor` refuses one by name) and the Snowflake, Databricks, BigQuery and ClickHouse
connectors answer `notOpened`: no cloud database is on this path today.

**The walls.** `tools/deps/CoreClosureTest`: `//core:core` reaches no jar; `DRIVER_JARS` lists every driver jar exactly;
code that must compile against a driver sits in a side module found by `ServiceLoader` (`:duckdb_cells`,
`:postgres_cells`, `:mongodb_connector`). `tools/deps/ArrowClosureTest`: no `arrow` repository in the five planner
closures (`plan_side_closure`, `wasm_closure`, `wasm_engine_closure`, `native_closure`, `native_image_closure`).
`ArchitectureTest.REFLECTION_BANNED` (:2110) bans `java.lang.reflect..` and `java.lang.invoke..` and reflective `Class`
methods in every judged jar outside `com.legend.edge..` and `com.legend.compat..` ("no pardons"); the judged jars are
the list `legend.product.jars` (pinned complete by `theImportIsEveryProductLibrary`). Product jars are pinned leaf jars
in `tools/deps/jars_table.bzl` (coordinate, sha256, users), named in `MODULE.bazel`'s `use_repo(product_jars, ...)`.
The server is a plain JVM binary, `//core:server`, not a native image. JDK: bytecode 21, run on JDK 25.

**Who uses this path.** The Query app (browser, `query/run`, Arrow by default), Studio against a server, remote
DataCube and every legend-engine client (the edge's execute). Not on it: DataCube and Studio in the tab (the
WebAssembly planner, then DuckDB-WASM), the Python library (the native library plans, duckdb-python runs, pyarrow
tables), the warehouse's own SQL API, and, today, every cloud database.

**The warehouse already reads DuckDB the fast way.** `warehouse/.../server/duck/` (2,223 lines; `Duck.java` 410,
`ArrowStreams.java` 200, `Conn`, `Database`, `Result`, `DuckValues`, `TypeTree`, `DuckLibrary`, ...) calls DuckDB's C
API (`duckdb.h` v1.5.5) through `java.lang.foreign`: "no JDBC, no reflection, no library beyond DuckDB's own"
(`Duck.java`'s words; one class of the folder does more than call C: `AuthenticatedUser` finds three of its own
private methods by name, to give DuckDB the callbacks behind the warehouse's `authenticated_user()`, and `Database`
and `Conn` call it: `HOMEWORK.md` 10, D17). It opens,
prepares, binds (varchar, int64, double, boolean, null), runs (`duckdb_execute_prepared`, which builds the whole
result), fetches each 2,048-row chunk as Arrow buffers in one call (`duckdb_data_chunk_to_arrow`), interrupts, and
frames with `//arrow_ipc` (its type decisions: UHUGEINT as decimal text, ENUM as text, TIMESTAMP WITH TIME ZONE tagged
UTC). The native library is given by `--duckdb-library` (`DuckLibrary`), never unpacked from a jar;
`//warehouse:duckdb_library` takes `libduckdb_java.so_<platform>` out of DuckDB's JDBC jar (Linux x86-64 and arm64,
macOS universal, Windows x86-64). It pins DuckDB JDBC 1.5.5.1; core pins 1.5.6.0. A call costs about 8 ns on the JVM,
2.3 us in a native image. `WarehouseClosureTest`: the warehouse reaches nothing of core.

## 6. The research and its numbers

**The homework** (`HOMEWORK.md`, every run; programs in `probes/`):

| Finding | Number |
|---|---|
| JDBC read, a getter per cell, 10M x 5 from DuckDB | 3.7 s |
| DuckDB's Arrow export into Arrow's Java library, written as IPC | 0.34 to 0.37 s, 10 jars |
| DuckDB's Arrow stream read with the JDK alone (`Hand.java`, 117 lines of code as run then; reshaped since for the baseline, `HOMEWORK.md` 3) | 0.28 s, no jar |
| Arrow Java 20.0.0's minimum for that | 10 jars, 4.5 MB, 3 of them Jackson (its schema class builds an `ObjectMapper`), needs `--add-opens=java.base/java.nio=ALL-UNNAMED`, JNI for 4 platforms (none for macOS x86-64), JDK 25 warns its `sun.misc.Unsafe` call "will be removed" |
| Jetty 12.1.16's core | 4 jars + `slf4j-api` (5 jars, 2.3 MB), nothing else; no single-jar artifact exists |
| Jetty, a reader that stops reading, idle timeout 5 s | server's write failed at 5,009 ms; `/health` 3 ms at worst meanwhile |
| Jetty, a 524 MB download | 408 ms, first byte 97 ms (cold JVM) |
| In Jetty's 4 jars | TLS, `QoSHandler` (a limit on running requests for chosen paths, a bounded wait, a refusal status), connection limits, graceful stop, request log, `SizeLimitHandler`, `setIdleTimeout`, `setMinResponseDataRate`, `setOutputBufferSize`, `VirtualThreadPool` |
| Tomcat's `tomcat-embed-core` 11.0.30 (not run) | one jar, 3.6 MB, servlet API inside |

**The review's spikes, 2026-12-12** (`HOMEWORK.md`, sections 6 to 12):

| Finding | Number |
|---|---|
| The same 10M x 5 through JDBC under a 256 MB heap: the process's peak resident memory | 718 MB (the answer built whole in DuckDB's memory before the first row, at 130 ms) |
| The same with the driver's streamed results (`jdbc_stream_results=true`) | 294 MB; first row at 12 ms; the read's time unchanged |
| The same, sorted | 1,204 MB by default, 800 MB streamed: a sort is the engine's memory either way |
| Lite's own tests with streamed results on | the scorecard's two PR targets, `core_tests_server` and `core_tests_exec` pass; the timing card passes |
| A client that closes while its query runs, on Jetty | Jetty's failure listener never fires; the query runs on (still running 20 s later) |
| The same with a watch of the connection's channel calling `Statement.cancel()` | the watch fired the millisecond the client closed; DuckDB stopped 2 ms later |
| Jetty's idle timeout (3 s) against a handler that computes 8 s | fires at 3 s as a failure to a listener; the answer still went whole at 8 s |
| The tests' hold on DuckDB through JDBC | 332 call sites of `TestBackends.platform`/`platformFile` (the platform's engine, DuckDB), 112 of `TestSessions.over(Connection)` |
| DuckDB's C API in the driver's own native library | 541 symbols, the streaming calls among them; the warehouse's binding binds the non-streaming ones |
| Jetty's `QoSHandler` on the data paths alone, limit 2: 20 requests of 1 s in a pool of 8 threads | never more than 2 ran; 18 waited, holding no thread; `/health` 80 ms at worst; none refused |
| Jetty's minimum response rate, 256 KiB/s, both forms | the setting (deprecated for removal in 12.1) cut nothing, a 40 KiB/s reader included; `MinimumDataRateHandler` cut that reader after 36 s, and also a fast reader whose handler paused 1 s between batches |
| The threads Jetty leases from the handlers' pool | 2 at a pool of 8 (2 and 4 cores), 3 at 32 (16 cores), 9 at 128 (64 cores) |
| A logging provider of our own, named by `slf4j.provider` | Jetty's lines arrive and slf4j's three warnings go; no service file |
| The client that leaves, over HTTP/2 (three more Jetty jars, 309 KB) | Jetty's failure listener is called within 50 ms of a close, a reset or the JDK client's cancel; over HTTP/1.1, never. A reader that stops is cut by the idle timeout on both |

**The server choice revalidated, 2026-12-12** (the user's question, section 3; `HOMEWORK.md` 14; `probes/Bake.java`
and one adapter a server; every printed line in `servers/runs.txt`, every jar in `servers/closures.txt`). One
container, 4 processors, JDK 25, loopback; the same routes on each server; 8 handler threads, 2 data requests at
once, a 3 s limit on a reader that stops, a 1 MiB body, a 10 s stop, each set with classes the server ships (what an
adapter wrote itself: Jetty's one-line idle listener, a subclass of Tomcat's valve to choose the paths, a limit held
around Helidon's data routes):

| Check | Jetty 12.1.16 | Undertow 2.4.4 | Tomcat 11.0.30 | Helidon 4.5.7 |
|---|---|---|---|---|
| Jars, bytes, Java | 5, 2.4 MB, 17 | 11 (seven project names), 3.7 MB, 17 | 2, 3.7 MB (servlet API inside), 17 | 34, 2.9 MB, 21 (the current line, 27.0.2: 33 jars, Java 27) |
| A reader that stops, 3 s limit | cut at 3,011 ms | cut at 3,076 ms by the socket's write timeout; never by its idle timeout alone | cut at 3,010 ms | never cut (8 s watched); it has no such setting |
| A route computing 8 s under the same limit | whole | whole | whole | whole |
| 20 asked of a data route that admits 2, 8 threads: `/health` meanwhile | 6 ms; the waiters hold no thread | 7 ms; the same | no answer in 3 s: each waiter holds a thread (2 ms with 200 threads) | 2 ms (a virtual thread a request) |
| A body of 2 MiB, limit 1 MiB: its length stated, then chunked | 413, 413 | 413, then the connection closed with no answer | read whole, 200, both: its limit covers form posts alone | 413, 413 |
| Stopped with a request in flight | finished whole, new ones refused | the same | the same | the same |
| 8 requests each 5 s inside native code, 16 threads: `/health` | 3 ms | 6 ms | 3 ms | no answer in 3 s, and the 8 took 10.0 s, four at a time: a native call holds the virtual thread's carrier (with the carriers raised to 32 by a JVM flag: 3 ms, 5.0 s) |
| The client leaves while its route computes: is the route told | no | no | no (no API) | no (no API) |
| 524 MB streamed, three times | 274, 248, 142 ms | 302, 260, 272 ms | 525, 516, 456 ms | 571, 424, 411 ms |

**Jetty's core is the only one of the four that passes every check but the client that leaves, which none passes; its
limits are classes it ships, with one line of ours (the idle listener), on 5 jars.** Undertow is the nearest (the
limit that holds no thread is there too) on twice the jars, under seven project names, with a chunked body over the
limit dropped unanswered and a JDK-internal call the JDK warns will go. Tomcat is the fewest jars, and the two limits
this plan leans on (a wait that holds no thread, a bound on a body) would be ours to write. Helidon does not fit this
server: every query is a native call, which is what holds its threads. Looked at and not run, with the reason each:
Netty and Apache HttpCore (toolkits: every limit above would be ours to write), Grizzly (3 jars, Java 21; left out by
judgement as the least used of the whole servers, which nothing here measures), Vert.x (23 jars, 10 MB), and the JDK's
own, which is what P0 runs on. What the record does not say: it is one container on loopback with made-up routes, not
a load test, and it measures no project's health. **No server tells a route its client has left over HTTP/1.1:** step
3's watch of the connection is needed on any of them.

Releases on Maven Central on 2026-12-11: Jetty 12.1.16, Arrow Java 20.0.0, ADBC 0.25.0, HikariCP 7.1.0, Tomcat
11.0.30. Maven Central answers bursts with 429: fetch with a retry and a pause.

**The pinned cloud drivers** (read from the jars, not run): Snowflake 4.4.0 carries a shaded Arrow; Databricks 3.4.3
reads Arrow chunks inside; BigQuery 1.6.0 has `BigQueryArrowResultSet`; ClickHouse 0.10.0 offers
`ClickHouseFormat.ArrowStream` and the raw response stream. Each receives Arrow and unpacks it a cell at a time for
JDBC; none hands batches over through a public interface. Later work, by measurement, not this plan.

**PR #165's live probe** (`probes/ReviewProbeTest.java`, a kept in-memory DuckDB, real sockets), the baseline step 2
must hold: first byte 0.4 s after P0 (4.7 s before); `/health` during a slow download 2 ms (27 s before); a stalled
reader cut and its database let go about 22 s after it stopped; and still open: `/health` took 24 s once slow readers
filled the 8 handler threads (step 2 fixes that).

**PR #217's measurements** (the contributor's, 16 cores, 64 GB): each kept in-memory DuckDB is an engine of its own,
15 more threads and a `memory_limit` of 80% of the machine's memory; 200 kept databases of 10,000 rows are 3,037
threads and 750 MB resident; 200 kept H2 databases are 517 MB of heap.

**The Arrow scorecard on main** (`core/src/test/java/com/legend/server/ArrowScorecardTest.java`; `PINS` at :81):
`alloc_bytes_per_row` 1,398, `alloc_x100_per_answer_byte` 2,573 (both gated on every PR, +10%); `first_byte_x100` 10,
`run_ahead_x100` 25, `speed_x100` 191 (unpinned by step A), `concurrent_x100` 50 (the `TIMED` rows, gated on Linux
x86-64 by the nightly's `//core:arrow_scorecard_timing_test`, manual and exclusive); `same_answer` 1; `limit = pin +
max(pin x tol%, SLACK=2)`. On GitHub's runner (step A's log entry): speed 165 to 193 in nine runs, this repository's
five and the fork's four; concurrency 50 to 56 in this repository's five, against its limit of 57, and 44 to 50 in
the fork's four. `tools/guards/shrink_only.py` watches `PINS`, `TOLERANCE_PERCENT`, `SLACK`, `TIMED`.

**The baseline, 2026-12-12** (`HOMEWORK.md` 13; `probes/ServingBaselineProbeTest.java`; three runs in a 4-core
container, two on GitHub's runner, which has 4 processors on 2 cores). The scorecard's bench: 1,000,000 rows by 5
columns, sorted, about 55 MB as Arrow. "Today" is the container's runs, then GitHub's. **The targets are the user's,
2026-12-12: "Agree with table" (D24; section 3's entry "the baseline's table").** Each step's PR runs the probe on its own branch and shows its rows before and after.

| Measure | Today | Its floor | Proposed for the new version | Step | How it is held |
|---|---|---|---|---|---|
| One Arrow request | 0.86 to 0.93 s; 0.76 and 1.01 s | DuckDB's Arrow export of the same rows, copied out: 76 to 79 ms; 64 and 87 ms. The request is 11 to 12 times its floor | within 2 times its floor in the same run (about 0.16 s here): 5 times faster or more | 8 | reported by the timing card as a ratio to the floor measured beside it; it takes the place of `arrow.speed_x100`, whose reference, the JDBC read, the product stops using |
| Rows a second with four requests at once | 3.3 to 3.4 million; 1.9 and 2.5 million | the export's with four at once: 20.5 to 21.6 million; 16.5 and 20.5 million. The product moves a sixth to an eighth of it | half its floor's or more, in the same run | 8 | reported the same way; it takes the place of `arrow.concurrent_x100` |
| The card's concurrency ratio, `arrow.concurrent_x100` | 32 to 33; 50 and 53 (50 to 56 in the card's own five runs there, its limit 57) | the JDBC read alone, no server: 29 to 32; 52 and 58. The export: 58 to 63; 69 and 75 | none: today it reads the machine's cores, and it should rise toward the export's own as the read gets cheaper | now (D19) | reported, not gated; what it guarded, a server gone back to one request at a time, is asked without a clock by a test on every PR (a second request finishes while the first is held: step 2's proof) |
| The server's own share: HTTP over the route called in process, times 100 | 98 to 110; 103 and 109 | 100 | not moved by the transport: 110 or less | 2 | reported; step 2's PR shows it before and after |
| The first byte's share of an Arrow request | 6 to 7%; 7 and 8% | | 10% or less, as pinned | | gated in the nightly, as today |
| The first byte's share of a JSON request | 99%; 98% | Arrow's 7% | 10% or less | 5 | a JSON row beside Arrow's |
| The run-ahead | 9 to 10%; 7% | | 25% or less, as pinned | | gated in the nightly, as today |
| Heap allocated: a row; for every 100 bytes of the answer | 1,397 bytes; 2,570 | no Java object a cell | one copy of the answer or less: 100 for every 100 bytes, about 55 bytes a row | 8 (5 adds JSON's rows) | gated on every PR, as today; a pin only goes down |
| Memory outside the heap, an answer in flight | about twice the answer: 115 MB for 55 MB, 0.7 GB for eight at once, on both machines (718 MB for 10,000,000 rows unsorted: `HOMEWORK.md` 6) | streamed results: the scan's buffers, not the answer (294 MB for those 10,000,000 rows) | does not grow with the answer for a read that does not sort; a sort stays within its engine's budget (step 6) | 4, then 6 | a new row on the PR's card, gated once step 4 pins it (it repeated within 2 MB) |
| `/health` while data requests fill the server | 2.5 to 4.1 s at worst; 7.1 and 8.5 s | alone: 1 to 2 ms at worst | 100 ms or less at worst (the Jetty spike read 80 ms: `HOMEWORK.md` 11) | 2 | a test without a clock on every PR (the data routes held full, `/health` still answers); the time reported |
| A request the server has no room for | waits with no bound and no answer: of 16 sent to the pool of 8, the second eight waited for the first | | answered "busy" within the wait the user sets (D13) | 6 | a test without a clock |
| A client that leaves while its query runs | the query runs to its end (`HOMEWORK.md` 8: still running 20 s later) | DuckDB stops 2 ms after a cancel | its database free within a second | 3 | a test, bounded at a second |
| A run that does not end | nothing ends it | | ended at its deadline (D6) | 3 | a test |
| An answer cut short | the connection is cut with no last chunk; nothing says why, or how many rows went | | every answer ends by saying whether it is whole (D15) | 7 | a test for each format |
| A JSON request's time | 1.66 s; 1.51 and 1.90 s (187 to 197 against the Arrow request's 100) | | none proposed | 5, 8 | reported |

What the baseline changes in this plan: nothing in the steps or their order. It says where each number comes from
(nine tenths of a request is Java work a cell at a time, the driver's getters and lite's batch and writer, which is
step 8's; the server and its socket cost nothing measurable, so step 2 is for safety and moves no time), and it
finds that the card's two timing rows about speed measure the wrong thing for what comes next: speed is a ratio to a
read the product is leaving, and concurrency reads the runner's cores (D19).

## 7. The clean-sheet review (2026-12-12)

**The verdict.** The direction is right and stays: Jetty's core behind a wall, one streaming mode, no Arrow library,
DuckDB through its C library with one way in, no reflection. The first draft was a plan to make answers fast and the
server's HTTP layer strong. It missed that nothing stops a run, that memory was bounded only where the test looked,
and that its biggest step was sized from the product's one class that opens DuckDB by JDBC and not from the tests'
several hundred call sites. It also put its largest and least certain step in the same line as its small and certain
ones.

**What changed, and why:**

| | First draft | This draft | Why |
|---|---|---|---|
| 1 | Routes rewritten onto Jetty in the Jetty PR | **Step 0**: the routes move to a contract of core's own first, no jar, no behaviour change | Four handler classes and health speak `HttpExchange` directly. Moving them and changing the transport at once is two changes nobody can review apart; with the contract, the Jetty PR is an adapter and deletions |
| 2 | "P0's tests decide" whether the 64 KiB hold is core's or a Jetty setting | Core's, decided now | The hold decides whether an early failure is an HTTP error: that is what an answer means, not a transport's setting. `ArrowWriter` flushes each batch and a flush commits a Jetty response |
| 3 | The JDK server kept or not, open | Not kept, even for tests | The user: "if helpful, if not we go full on jetty". Step 0 gives a route's tests a way in with no socket; a test server that is not the product's proves the wrong thing (chunking, timeouts, HTTP/1.0 differ) |
| 4 | The idle timeout "replaces" `WriteStall` | It replaces it for writes; the adapter must say a computing run is not idle; a deadline bounds the computing | Spike (`HOMEWORK.md` 9): the idle timeout fires while a handler computes. `WriteStall` never timed the query |
| 5 | Nothing | **Step 3**: every run has a deadline and a cancel | Nothing stops a run today. A kept in-memory database serves one request at a time, so one abandoned heavy query blocks its model until it ends. Spike: Jetty does not report the client gone; a watch does; DuckDB stops in 2 ms |
| 6 | Memory "bounded by one batch", proven by a capped heap | **Step 4**: every answer read as a cursor, proven by the process's memory | Spike: 718 MB of native memory for an answer the heap test passes. PostgreSQL's and MariaDB's drivers hold whole answers in the heap with no fetch size |
| 7 | One step: every format streamed, "busy", the end status | Three steps (5, 6, 7) | They share nothing: streaming is pure core and needs no ruling; "busy" needs the keeper; the end status needs an API ruling. Bundled, the first waits on the last |
| 8 | A pool per database, remote and in-memory alike, before the limits | **Step 6**: the keeper of in-memory databases first (idle close, a cap, a budget per engine, "busy"); remote reuse last, by a measured connect cost | The measured harm is kept databases piling up (#217). Remote reuse has no number yet, and the product opens no credentialed connection today (a pool's key must carry the identity when it does) |
| 9 | The end status in place of the cut | The status and the cut | A client that reads no status must still not take a failed answer for whole: a cut HTTP/1.1 body is the one signal every client has |
| 10 | DuckDB by C, five sub-steps in line | **Step 8**, last, behind homework, a spike branch and the user's go or no-go; the batch seam first, for every database | 444 test call sites take the platform's DuckDB, or wrap a JDBC `Connection`, from the test backends (`HOMEWORK.md` 10); two copies of the engine in one process; the binding lacks the streaming calls and most bind types. The gain is real (3.7 s to about 0.3 s) but only large answers feel it; every earlier step serves every request |
| 11 | "Every cloud database uses this path" | No cloud database is opened by the product today | `Sessions.openingFor`, the connectors' `notOpened` |
| 12 | Limits named in prose | One table of limits, each a setting with a number and a test (step 2) | "Expert system": a limit that is not written down is not a limit |
| 13 | Nothing | Sight: a line a request, counters for refusals and cancels (steps 2 and 6) | An operator must be able to see why an answer was slow, cut or refused |

**Old steps to new:** 1 and 2 are 1 and 2 (one PR, as the user said). Old 3 (pools) is 6. Old 4 is 5 (formats), part
of 6 ("busy") and 7 (the ending). Old 5 (DuckDB) is 8. New: 0, 3, 4.

**What the review did not change:** the wall and its exact list; Jetty's four jars as published; platform threads; no
Arrow library, no ADBC; one way into DuckDB and no fallback; a kept in-memory database has one connection (the user's
assumption); no spooling (issue #171 proposed freeing the database before the client reads; the owner's word of
2026-12-11 on #165 is that a connection per read "isn't planned for now", so a slow reader holds its database until
the transport cuts it: bounded, not zero).

**From issue #171, kept:** its five guarantees (memory, isolation and the ending are measures here; "the answer is
unchanged" is every step's proof), "busy" as 503 with `Retry-After`, control routes outside the data routes' limit,
the closing JSON field and the Arrow trailer after the end marker, "gate on what repeats". Not kept: a connection per
read; its order of work.

**What the PR's audit corrected (2026-12-12, round 1, on #255):** the warehouse's binding does look methods up by
name in one class (D17); a TIMESTAMP's unit in step 8 is an open decision, not a settled one (D20); the cancel comes
from a second thread, against a ratified rule (D21); this design stands in for a P0 page #165's record named (D22);
one pool with a limit is not the "separate pool" the user's words asked for (D23); step 6's bounded wait changes
"take turns, as on main" (D13); a database made again can move two answers (PR #217's ask 7: D12); the idle timeout
also fires between two writes (step 2); the product itself constructs the server in two places (step 2).

## 8. The steps

Each step from 0 on: its own draft PR (or PRs), tier 2 (an audit at an effort proportional to the change, xhigh at
most), `Design: docs/designs/2026-12-11-serving-path.md` in its description and `design=` the same in its audit record
line (the gate accepts a design only once its sign-off line is in). No change needs `run-heavy` (`AGENTS.md`, since
2026-12-12); a step that moves a timing row runs the timing card by hand and says so. A step that must depart from the
design stops and asks the user (the design's last section). A spike named below is run before its
step's code is written, its program and numbers added to `HOMEWORK.md`. **Each step shows its rows of the baseline
(section 6's last table) before and after,** from the probe run on its own branch (the probe's header says how); a
row that moves the wrong way is brought to the user, never explained away.

### Step A. The speed row reported, not gated (owed on PR #165) — PR #252

- **Change:** `"arrow.speed_x100"` leaves `PINS` and `TOLERANCE_PERCENT` with a dated note; the row stays in `TIMED`
  and prints as "reported". The records say so (the old plan's scorecard table, a gates log entry).
- **State:** merged 2026-12-12 as `c4513ae8df`, on the user's word (tested here: the card prints the unpinned row
  and gates nothing; CI green; the audit passed).
- **Then:** after about two weeks of nightly history, a later change pins speed from it. Not this plan's.

### Step B. The design and this plan land (the user's word)

- **Files:** the design, this folder; `docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`'s top note (P1 to P6 and decision 2
  replaced by the serving path design; decision 9's drop agreed by the owner on PR #165 on 2026-12-11, comment
  `7631557549`, replacing "as the contributor reports, not yet in the pull request's thread"; "#171's connection per
  read" replaced by "not planned for now: the owner, 2026-12-11"), the same two sentences wherever that file says them
  (section 4's item 2 and its SHOULD-FIX 5 bullet, section 5's opening and row 9; row 2 marked replaced) and in
  `docs/gates/log/2026-12-07-the-arrow-data-path-s-p0-the-scorecard-on-every-ci-run.md`. On the user's word of
  2026-12-12, `docs/decisions/standing-documents.md` has a row for this plan (an "Amended" section, D3) and this
  design stands for the P0 page #165's record named (D22).
- **With PR #252:** both PRs edited the old plan's section 5, rows 9 and 10, on adjacent lines. #252 landed first;
  `main` was then merged into this branch, row 9 kept from this branch and row 10 from #252, and the last audit reads
  that merge.
- **Sign-off:** in, 2026-12-12, in the user's own words (the design's `**Signed off:**` line; section 3's last
  entry), before the last audit. Comments on #165, #171 and #217 pointing here: only on the user's word, with the
  footer the environment requires.

### Step 0. The server's routes on a contract of core's own (no jar, no behaviour change)

- **Why first:** section 7, rows 1 to 3.
- **The contract** (in core, JDK only): what a route reads (the method, the path and query, headers, the protocol's
  version, the body as a stream, and later "the client is gone"; no limit on the body, which is step 2's, a
  setting of the transport) and what it writes (a status and
  headers, then a body that holds its first 64 KiB and streams the rest, an end, or a cut). `LiteV1Api.Response`,
  `Streamed` and `Buffered` are its body; no new streaming protocol. The HTTP/1.0 whole answer is the contract's rule.
- **The routes** (`LspHandler`, `LiteHandler`, `ModuleHandler`, `DiagramHandler`, health, the edge's mounts through
  `MountProvider`) speak the contract. `com.sun.net.httpserver` is named by one adapter class and nothing else.
- **Tests:** a route can be called with no socket (a request record in, the response's bytes out). Tests that are
  about a route's answer move to that; tests about the transport (chunking, the cut, a stalled reader) stay on a
  socket. Count each kind first: it sizes step 2's test changes.
- **Proof:** every server test and the edge's pass unchanged in what they assert; the scorecard's rows hold (the
  allocation rows are the sensitive ones: the contract must add no copy); for each data route, the same bytes with
  and without a socket.
- **Landing:** its own PR, before steps 1 and 2 (D2). A refactor of about 1,000 lines with no new behaviour is
  reviewable alone; inside the Jetty PR it is not.

### Steps 1 and 2. The serving wall, and Jetty as the one transport (one PR)

- **The wall** (`tools/deps/`): a list `SERVER_JARS` beside `DRIVER_JARS`, exact: `jetty_server`, `jetty_http`,
  `jetty_io`, `jetty_util`, `slf4j_api`; a genquery of the server's closure; a test that the server's external jars are
  exactly `DRIVER_JARS` and `SERVER_JARS`, and that the five planner closures hold none of `SERVER_JARS`. A jar joins
  only on the user's word, with its homework recorded.
- **The jars:** five entries in `jars_table.bzl` (coordinate, sha256 checked against Maven Central's), the names in
  `MODULE.bazel`'s `use_repo`. The four Jetty jars as published: no servlet, HTTP/2, JMX or WebSocket module, nothing
  merged or trimmed (the user: a private jar is not a must).
- **The module:** a side module (say `core/src/main/jetty/`, `:jetty_transport`, a package of its own) is the only code
  importing Jetty; it joins `legend.product.jars` (so every ArchUnit rule judges it) and `:server`'s runtime deps. It
  adapts step 0's contract to Jetty's `Handler.Abstract` and holds the server's `main`, handing core its transport:
  core names no transport and looks none up at run time (no new `ServiceLoader` site). What follows it:
  `//core:server`'s `main_class`; `LegendHttpServer.serve` (the product's construction at :927), which moves to the
  module with `main` (`--engine` still read through `LegendHttpServer.configured`, today's site); the edge's two
  entries, which may name no transport either: `EdgeServer.main` goes (no shipped binary names it: the shipped root
  mounts the edge by `--engine legend-engine`) and `EdgeServer.loopback` hands back its routes and settings for the
  module to start, its three tests with it (to check against `CoreContractLedgerTest`'s edge roots when the step is
  written); the tests' 13 constructions. Two test-only plants name `com.legend.edge.EdgeServer` as their main class
  (`//core:planted_edge_rooted_artifact`, `//core:planted_opt_in_carrier`: the root check's proof that it bites,
  read by attribute alone): they keep proving it with `main` gone, and their comments are corrected in the same PR.
- **The limits, one table, each a setting with a test** (numbers are D4's, ruled 2026-12-13 but the queries' default;
  the recommendation was P0's where P0 had one):

  | Limit | Today | Step 2 |
  |---|---|---|
  | Threads | a fixed pool, `max(8, 2 x cores)` platform threads, an unbounded queue | Jetty's `QueuedThreadPool` of platform threads: P0's number for handlers plus Jetty's own acceptor and selectors, which it leases from the same pool (2 to 9 threads measured, `HOMEWORK.md` 11; Jetty refuses a pool too small for them) |
  | Data routes at once | the pool's size; `/health` waits behind them (24 s measured) | `QoSHandler` on the data routes alone at P0's handler count; control routes (health, LSP, compile, plan) outside it, so they always have a thread: one pool with a limit, not the "separate pool for control routes" of 2026-12-09 (D23). Until step 6 a request over the limit waits, as today; nothing is refused yet. Run: a waiting request holds no thread, and `/health` answered in 80 ms at worst with every slot taken (`HOMEWORK.md` 11) |
  | A client that takes no bytes | `WriteStall`, 20 s (`--write-stall`, > 0 and < 30) | the connector's idle timeout, the same flag, bounds and meaning; the adapter answers "not idle" whenever no write is pending: while the run computes before its first write and between two batches (`HOMEWORK.md` 9) |
  | A reader that is slow but never stops | unbounded | No Jetty setting: `setMinResponseDataRate` (deprecated for removal) cut nothing in the spike, and its replacement, `MinimumDataRateHandler`, also cut a query that paused between batches (`HOMEWORK.md` 11). Open in step 2, written down; bounded from step 3 by the run's deadline, which runs to the answer's last byte |
  | A request's body | unbounded (`readAllBytes`) | `SizeLimitHandler` on every route, control routes too: 64 MiB recommended (a model travels in the body), a new refusal, 413 |
  | A request's headers | the JDK's default | Jetty's default, 8 KiB, every route |
  | Stop | 10 s for handlers | Jetty's graceful stop, 10 s; step 3 adds the cancel of what is still running |

- **The limits as built since the measurement** (D4: `HOMEWORK.md` 15, and the user's question of 2026-12-12,
  section 3; the table above is the plan as first written). Each is a flag of the server's command line, read where
  `--write-stall` is and carried to the transport in core's contract (`Transport.Limits`, in `Transport.Listen`);
  each default is read from the machine or stated once; a value out of its range refuses the start by name; and the
  server prints what is in force when it starts.

  | Flag | What it bounds | Default | Range |
  |---|---|---|---|
  | `--max-queries N` | the requests that run a query, inside at once; one over it waits, holding no thread | the processors as the JVM counts them, 4 at least (since D27, 2026-12-13, as the user ruled: "lower it with the DuckDB file change"; before it, twice the processors, 8 at least, what `main` runs at once, P0's rule). The processors (4 on the measured machine) are the knee; with 4 inside, D27's failure met every load of 4 clients or more (the first audit, section 3), and with the file kept open none failed (`HOMEWORK.md` 23) | 1 to 10000 |
  | `--max-control N` | the requests of every other route but `/health`, inside at once (a second `QoSHandler`, outside the first; new) | the processors, 4 at least | 1 to 10000 |
  | `--max-body MIB` | a request's body; one over it is refused, a 413 | 64 MiB | 1 to 2047 |
  | `--stop-wait SECONDS` | how long a stop waits for the requests inside | 10 s | 0 to 3600 |
  | `--write-stall SECONDS` | a client that takes no bytes (as before) | 20 s | above 0, under 30 |

  `/health`, a preflight and the transport's own refusals are under no limit, and the pool keeps two threads no limit
  can take, with none parked by Jetty for itself (`setReservedThreads(0)`: the first audit's must-fix, section 3;
  Jetty's default parks more the larger the pool, and a parked thread serves no job of the pool's queue): `/health`
  answers with both limits full, at 2 and 2 with ten requests waiting and at 16 and 16 with sixteen waiting
  (`TransportLimitsTest`), and on the shipped binary at 4, 6, 8 and 16 processors (`HOMEWORK.md` 16). A request's
  headers stay Jetty's 8 KiB, not a flag: nothing has asked for another. On a database that computes in this process
  more than the processors finish no sooner (`HOMEWORK.md` 15), so `--max-queries` is the flag to lower there until
  step 6; a server in front of a warehouse raises it until step 6 gives each database a bound of its own (its pool's
  size). A stop whose wait runs out with a request still inside returns and says so in one line on standard error
  (not the log: the server's only stop is the JVM's shutdown, where the JDK's logging is closed first; the second
  audit's should-fix 1, section 3, fixed in the follow-up to #270). A stop told to wait for nothing
  (`--stop-wait 0`) closes the connections at once and says nothing; in both, a thread still inside half a second
  after the connections close is interrupted. A
  connection with no request on it is closed after the write stall's time, as is one whose request's body stops
  coming.
- **Sight:** one line a request through Jetty's `CustomRequestLog` (the route, the status, the bytes, the time), on the
  same logger as Jetty's own; `QoSHandler`'s counts are read where step 6 needs them.
- **Logging (D5):** Jetty logs through slf4j; with no backend it prints three warnings and logs nothing. Recommend a
  provider of our own in the module (a few classes, routing to `System.Logger`, zero jars) over `slf4j-jdk14` (one
  more jar). slf4j 2 finds a provider by a `META-INF/services` file, which would be a new row of
  `ServiceLoaderSitesTest.PROVIDERS`, or by the system property `slf4j.provider` (`LoggerFactory.PROVIDER_PROPERTY_KEY`
  in `slf4j-api` 2.0.20), which the module's `main` sets before the first logger is asked for: no service file and no
  row. Either way our class is loaded by its name by code that is not ours (the JDK's `ServiceLoader`, or slf4j's
  `loadClass`); our own code looks nothing up. Spike (d) ran the property (`HOMEWORK.md` 11): Jetty's lines arrive
  and slf4j's three warnings go, for one line of slf4j's own on stderr. Recommend the service file all the same: it
  is the declared route, it shows in the guard's list, it needs no ordering in `main`, and a merged deploy jar keeps
  it; the row is the user's word (D5), and the property is the other answer if they would rather not add one.
  **Ruled 2026-12-12 ("For logs your pick", section 3): the service file.** Built: the file in the module, its row
  in `ServiceLoaderSitesTest.PROVIDERS` with a dated note, the property and its two installs gone; run on the shipped
  binary, slf4j prints nothing of its own (`HOMEWORK.md` 16; `TransportLogTest`).
- **Deleted in the same PR:** `WriteStall.java` and its test (its assertions move to a test of the idle timeout), the
  fixed pool, the JDK adapter of step 0, every `com.sun.net.httpserver` import in core; a guard (ArchUnit) that no
  judged class depends on `com.sun.net.httpserver..`. `JavaEvalLedgerTest` names `WriteStall.java` in a list of server
  files (:1383): remove the entry with a dated note; if the new module's files need entries there, each is added with a
  dated note naming this design.
- **Spikes, run 2026-12-12** (`HOMEWORK.md` 11, `probes/LimitsSpike.java`): (a) `QoSHandler` on some paths with no
  bound on the wait: a waiting request holds no thread, and `/health` answers with every data slot taken; (b) a
  minimum response rate against a trickle, a steady reader and a query that pauses between batches: neither of
  Jetty's two forms is usable; (c) the threads Jetty leases at 2, 4, 16 and 64 cores: 2 to 9; (d) a provider of our
  own named by `slf4j.provider`: Jetty's lines arrive and no warning is printed. Still to run with the step's code:
  the request line through the provider, and the provider by a service file if D5 chooses it.
- **Proof:** the wall's tests; `//core:core_tests_server` and the edge's server tests pass, changed only where one names
  a deleted class; the scorecard's gated rows hold; `ReviewProbeTest` re-run (first byte, slow reader, stalled reader
  cut and database let go, `/health` during a slow download and with every data thread taken) against section 6's
  numbers; a query that computes longer than the idle timeout, before its first batch and again between two batches,
  answers whole and is not taken for a client gone; a body over the limit is refused by name.

### Step 3. Every run has a deadline and can be cancelled

- **Today:** nothing. A query runs to its end whoever waits; `stop()` waits 10 s and leaves the rest running.
- **The seam:** `exec.Statements` gains a cancel, callable from another thread: JDBC's `Statement.cancel()`; a
  connector's own sessions bring their own (MongoDB's; step 8's DuckDB: `duckdb_interrupt`). **Homework first:** each
  pinned driver's `cancel` run once. **Run for five** (`HOMEWORK.md` 8 and 18): DuckDB stops 2 ms after a cancel
  from a second thread, H2 6 ms, SQLite 5 ms, PostgreSQL 7 to 9 ms, MariaDB 9 ms, each connection usable
  afterwards; Trino and MongoDB not run. A driver that cannot cancel is brought to the user, never papered over.
  **Two things it found that shape the step:** a cancel alone does not end a read by cursor (PostgreSQL's went on
  to its last row, three runs of three: the server is between two fetches and has nothing to stop), so the run's
  own thread also reads a mark between batches and stops reading; and a driver's own timeout is no deadline
  (SQLite's does not stop a statement that computes; H2's and PostgreSQL's end with the failure a cancel gives,
  so why a run stopped comes from its control, never from the failure).
- **A second thread (D21):** the cancel is called by a thread that is not the run's (the transport's watch, the
  deadline's timer, the server's stop). Two things on record speak to that, and the user answers them, nobody works
  around them: Q4 of the plan-and-result model (`docs/PLAN_AND_RESULT_MODEL_2026_10_18.md`, ratified: "One thread of
  control. The runner pulls from the session and pushes to the sink; no queue, no second thread, no buffer of rows"),
  and the run wall's rule 3 (`base/src/main/java/com/legend/base/RunScope.java`: "Every statement is a run's", a
  scope each thread has for itself, so a statement's door reached from the cancelling thread is refused). The
  proposal: the cancelling thread carries no row and sends no statement; it calls one named method that is not a
  statement's door and only signals the driver; the run's own thread still does every read and write. The deadline
  alone could stay on the run's thread (`Statement.setQueryTimeout`, where a driver honours it: homework); a client
  gone and the server's stop cannot.
- **The run's control:** a run is given its deadline and can be told to stop, with the reason (its deadline, the
  server's stop, its client gone). This is one more thing a run's entry takes, beside the ruling that a run takes data
  from its caller, and the guard on it moves only on the user's word (D7). The control is data the caller sets and
  exec reads; it decides no value.
- **The deadline runs to the answer's last byte,** so it also bounds a reader that is slow but never stops, which
  no Jetty setting does (step 2's table). A run stopped while its thread waits in a write is the transport's to end:
  it fails the response, which fails the write (to show in this step's proof with a trickle reader). **It also ends
  a download that is still being read at the deadline,** and P0 took no response timeout for that reason (the old
  plan's decision 9, accepted by the owner: "no response timeout (the JDK's caps the whole response, which would cut
  a long download)"). So what the deadline covers is asked with its number (D6), never assumed.
- **Who cancels:** the deadline (a flag, `--run-deadline`, D6); the server's stop, after its graceful wait; the
  transport, when the client is gone: before the answer's first byte by a watch of the connection (the spike's way; in
  the transport module, plain HTTP/1.1; D8 for the half-closed client), after it by the write that fails (an idle
  timeout reported while no write is pending is not a client gone: `HOMEWORK.md` 9). The module tells a run "the
  client is gone" by one call whatever saw it, so HTTP/2 later is a second source of the same call (Jetty's failure
  listener: `HOMEWORK.md` 12) and changes nothing in core.
- **What a stopped run answers (D9):** before its first byte, an error by name; after it, the ending of step 7 (until
  then, the cut). legend-engine's door: as upstream does, read from the pinned sources, never guessed.
- **Proof:** a run past its deadline ends, its database free within a second; a client that leaves frees its
  database within a second (today: when the query ends); `stop()` leaves no run behind; a run that ends in time is
  untouched (the scorecard holds).
- **As built** (#274, now in #276; D6 to D9, D21, D29 and D30 ruled 2026-12-13):
  - **The control** is `base.RunControl`: a reason (deadline, stopping, gone); `mark`, which sets the reason and sends
    nothing, and `cancelOpen`, which calls the driver's cancel of each statement open (`stop` is the two together);
    `watch` for each open statement; `check` between rows and just before a statement is sent; `undoing`, inside
    which what undoes the run's own work is neither refused nor watched; and `stoppedBy`, which names the stop as the
    cause of whatever failure the run met once stopped. No flag: a run outside a server is given a control nobody
    holds (`RunScope` makes one the first time a statement asks).
  - **How it reaches the statement:** the run's entry takes it (`ProductRun.run` and `onProjectDatabases`,
    `PlanRunner.stream`, `Execution.runOnProjectDatabases`: D7), and `RunScope.enter` holds it for the run's thread.
    `JdbcStatements`, core's one sender, watches every statement it opens with the statement's `cancel` and reads
    the mark on every row. So the seam is the run's control, not a cancel added to `exec.Statements`: one place
    sends and one place cancels. The JDBC census gains the act `CANCELS`, on that one row. `PlanRunner.stream` keeps
    two entries, a run nobody stops and the run under a control; the test runner calls the second with a control nobody holds, so
    the core's contract with it does not grow.
  - **Who stops it** is the transport (`jetty/Runs.java`). It marks the run at once on its own thread and sends the
    cancels from a virtual thread of their own, again after waits of 50, 100, 200 and 400 ms while a statement stays
    open (a cancel that reaches a statement before its driver runs it is lost: DuckDB's and MariaDB's, by the audit's
    probes), so no transport thread waits on a driver's cancel (MariaDB's opens a connection to send `KILL QUERY`). The
    cancels run under the control's lock, so a statement never closes while it is cancelled and no cancel reaches the
    session after:
    - the deadline, by Jetty's scheduler, from the moment the route asks for the control to the answer's last byte
      (`--run-deadline`, 10 minutes by default, 1 s to a day; an answer already begun has its connection closed);
    - the client gone, by one selector of the transport's own, which watches each running request's channel for
      reading (D8); a kept-alive connection's next request drops its last watch before it registers again, and the
      watch's thread outlives whatever one change throws (the audit's must-fix 2: it died, and no client gone was
      seen again);
    - the server's stop, when Jetty stops its connector after the stop's wait (`--stop-wait`).
  - **What a stopped run answers** before its first byte (D9, proposed in `docs/records/lite-api-v1-2026-11-17.md`
    §3): 504 `deadline`, 503 `stopping`, 499 `gone`; the TypeScript client knows the three kinds.
  - **What undoes a stopped run's work is still sent** (the audit's should-fix c), inside `RunControl.undoing`: a file
    load's reset, a script's abort, a savepoint's rollback, and a raise's read-back and reset.
  - **Against `docs/TENET_CHARTER.md` A3** ("exec does exactly three things beyond sending a plan's text"): a cancel is
    no fourth. It sends no text and no statement; it is the driver's signal to end the statement the plan sent, on
    the session that statement holds, and nothing is computed or decided with it.
  - **Runs not under control at step 3:** legend-engine's door (the edge's routes are a mounted module handed no exchange, so
    its runs are given a control nobody holds) and MongoDB's statements (no cancel here; it could still check the mark
    between rows). The design says every run (D29). The `--run-deadline` usage text said lite's door. (Both since put
    under the control, step 6's "Before this step": MongoDB's statements, and legend-engine's door.)
  - **Deferred** (written here so they outlive the PR): a kept in-memory database stopped in the middle of a load (the
    audit's should-fix d, its second half); step 3's rows of the scorecard before and after (should-fix e, which this
    step's proof, "the scorecard holds", waits on: the baseline's probe copied into core and run on two commits);
    `Sessions.locked`'s lock, which a stop did not interrupt (stopped with its run since 2026-12-13, `exec/Turn`, in the order asked,
    found again by D12's and D13's measure, `HOMEWORK.md` 27); an answer whose database has finished is still written
    to its end after its deadline; and an expiry that fires as its request ends, which `cancel` cannot stop, may close
    the kept-alive connection after the next request on it began (#276's audit, a nit; the window is that moment).
  - **Proof:** `RunStopTest` runs a real server on a DuckDB file of ten million rows.
    - Each name compared with every other before the first row, hours of work: stopped by a deadline of 1 s (a 504),
      by its client closing the connection, and by the server's stop with a wait of 0. Each time the run ends, its
      statement cancelled, within the design's second with two of slack (measured: 0.05 s after the deadline, 0.54 s
      after the client left, about 2 s for the stop with Jetty's own second), and the next query on the same database
      is answered within that bound.
    - Fifty requests back to back on one kept-alive connection, then a client gone: still seen.
    - Ten million ids in Arrow, whose client stops reading: cut by a deadline of 2 s.
    - `RunControlTest` holds the control's contract.

### Step 4. Every answer is read as a cursor

- **Today:** DuckDB's driver builds the answer whole in native memory (718 MB for 10M x 5); exec sets no fetch size, so
  PostgreSQL's and MariaDB's drivers build it whole in the heap.
- **DuckDB:** the driver's streamed results on every connection core opens (`probes/stream-results.diff`: the server's
  and exec's tests and the scorecard pass). To show: no statement is sent on a connection while its streamed result is
  open (PCT, the corpus and the test runner in the PR's CI). **Not on the pinned driver** (found 2026-12-12 by the
  step's own test, `HOMEWORK.md` 17): on 1.5.6.0 a streamed read whose query fails late ends as a short answer with
  no error, and nothing in JDBC tells it from a whole one; 2.0.1.0 raises the failure on the read. So DuckDB's cursor
  comes one of two ways, D28: with a move to DuckDB 2.0.1 (then this bullet as written, its test parked as
  `probes/step4-streamed.diff`), or with step 8's read through the C library on the pinned version, which reports a
  failed fetch (`duckdb_result_error` after a null chunk). The move is no drop-in (`HOMEWORK.md` 17's last part:
  DuckDB 2 refuses the arrow lite's dialect writes for a lambda, 35 of exec's tests), so the second is recommended.
- **The others, by homework:** PostgreSQL's driver reads by cursor only with a fetch size and autocommit off, so a
  read runs in a transaction (D10, against `docs/TENET_CHARTER.md` A3); MariaDB's with a fetch size; Trino, H2 and
  SQLite to be read and run. One row of a table a driver: how it is made a cursor, run, with the heap or resident
  memory it then needs. **Run for four** (`HOMEWORK.md` 19; 5,000,000 rows under a heap of 96 MiB): SQLite is a
  cursor as it is; MariaDB with a fetch size alone (first row at 4 ms, 1,330 ms whole); PostgreSQL only with a
  fetch size and autocommit off (the fetch size in autocommit was run and is not used: D10 stands as asked); H2
  not by a fetch size but by `LAZY_QUERY_EXECUTION=1` in its URL (first row at 12 ms, 2,773 ms whole), whose
  limits are to be read before it is used. As today, H2, PostgreSQL and MariaDB each fail that read under 96 MiB
  and take 473 to 845 MiB of heap for it under 1 GiB. Trino not run.
- **The scorecard:** a row for the process's peak resident memory over the answer's bytes on DuckDB (gated where it
  repeats: measure its spread first), beside the capped heap; a capped-heap run of a large PostgreSQL answer through
  `tools/postgres/as_unprivileged.sh`, in the heavy lane.
- **Proof:** those rows; every answer unchanged (`arrow.same_answer`, PCT, the corpus).
- **As built, its first part** (#275, a draft stacked on #274): MariaDB's cursor. Each database's connector declares
  how many rows a read of typed rows asks its driver for at a time (`DatabaseConnector.fetchRows`, no default: each
  connector answers, with its reason), and the one sender asks it (`JdbcStatements`, both typed reads). MariaDB's is
  1,000, the homework's number; every other connector's is 0, so nothing else changes: SQLite is a cursor already,
  H2's cursor is a setting of its URL not used until its limits are read, PostgreSQL's waits on D10, DuckDB's on D28
  (step 8), MySQL's driver is MariaDB's but not run on MySQL's server, and Trino, ClickHouse and the clouds are not
  run. Shown: the embedded servers' test (`//core:data_source_servers_test`) reads a MariaDB answer a fetch at a time
  through `PlanRunner`, its first rows reaching the sink before a division by zero at row 5,000 arrives typed, its kind
  read back from `@legend_raise` (the audit of #275 asked for it: nothing else reads past a first fetch there);
  `ConnectorsTest` pins each connector's number; exec's tests and core's guards pass; MariaDB's PCT suites run on every
  PR (`//gates:servers`). The audit's probes on the embedded MariaDB 11.4.13 also showed a cancel ending a streamed
  read in 23 ms, the connection usable after, and a second statement succeeding while a streamed answer is open.
  **What a client sees changes for a MariaDB answer that fails late:** before, MariaDB's failure always came when the
  statement ran, before a byte was sent, so the client got an error status; now one past the first 1,000 rows can
  come after the answer's status is sent, and the server then cuts the connection
  (`JettyTransport`), as it does already for SQLite. Step 7's end-of-answer status is what tells such a client why.
  Not yet shown through lite itself: a capped heap's read of a large MariaDB answer (the homework showed it on the
  driver alone).
- **As built, its second part** (2026-12-13, in #276): PostgreSQL's cursor, D10 as ruled. Its connector asks 1,000 rows
  a fetch and declares that its driver uses them only inside a transaction (`DatabaseConnector.fetchesInTransaction`, no
  default: each connector answers, PostgreSQL's alone yes). The one sender runs such a read in a transaction of its own,
  the keyed snapshot's (`JdbcStatements.cursorRead`, through `inSnapshot` at the database's own isolation): autocommit
  off, committed after the read, rolled back if it fails or is stopped, autocommit set back; a transaction the caller
  holds is joined, as a snapshot joins one. Its cost, told to the user before the ruling: the read's snapshot stays open
  while the answer is written, which holds back PostgreSQL's cleanup of old rows and makes a change to the table's
  schema wait, both until the read ends or its deadline stops it (on the server; a run through the library has no
  deadline but its caller's). Found since: a database set with `idle_in_transaction_session_timeout` ends a read whose
  writer waits longer than that between two fetches (a slow client), the session closed and the read failed; and the
  isolation is read only where a snapshot sets one (pgjdbc asks the server each time it is read). A stop between two
  fetches is the run's own check of its control on every row (step 3), since PostgreSQL's cancel finds no statement then
  (`HOMEWORK.md` 18). Where it sits in the tenet charter: a transaction and a fetch size are C1.1 ("manage transactions
  and savepoints ... bound the driver (fetch size, timeouts)"), and exec writes no text for them, so A3's list of three
  is unchanged. D10's row had said "as a named case of A3"; its home was put to the user and ruled C1.1 (2026-12-13,
  "Sounds good", section 3). Shown: the
  embedded servers' test reads a PostgreSQL answer a fetch at a time through `PlanRunner`, its first rows reaching the
  sink before a division by zero at row 5,000 arrives typed, the session handed back in autocommit and a whole read
  after it on the same session; `ConnectorsTest` pins each connector's two answers; PostgreSQL's PCT suites run every
  read this way on every PR (`//gates:pct_postgres`). **What a client sees changes for a PostgreSQL answer that fails
  late,** as for MariaDB's: one past the first 1,000 rows can come after the answer's status is sent. Not yet shown
  through lite: a capped heap's read of a large PostgreSQL answer.
- **As built, its third part** (2026-12-13, in #276): H2's cursor. Its limits read and run first (`HOMEWORK.md` 21,
  `probes/H2Lazy.java`, on the pinned 2.5.252): a late failure raises on the read; a query, a table made and a row
  written on the connection while an answer is open all run, and the answer reads on whole and in order (the concern
  of the gates log of 2026-11-01, which had held the setting back, does not hold on this version); a plain read
  streams, and a `DISTINCT` or a `GROUP BY` is built whole first, as before. So every in-memory H2 database the
  platform opens, private, named or kept, is opened with `LAZY_QUERY_EXECUTION=1` on its URL (`H2Connector.CURSOR`), a
  setting of the session and not of the database; a file or a server a connection declares is opened as declared, read
  whole as before. Shown: `DatabaseSettingsH2Test` reads an H2 answer through `PlanRunner` on a session the platform
  made, its first rows reaching the sink before a division by zero at row 5,000 arrives typed, and the session runs
  its next statement; H2's PCT suites run every read this way on every PR (their sessions the platform's private
  ones). The corpus on H2 does not: it opens its own workspace database (`H2Backend.openWorkspace`), read whole as
  before. What a client sees changes for an H2 answer that fails late, as for MariaDB's and PostgreSQL's. **One answer
  moved** (#276's CI on `59f99680b4`, the edge golden net `//core:update_edge_pure_v1_0_test`): legend-engine's door's
  error for a division by zero on H2 (`raise.divideByZero`) no longer quotes the SQL statement after H2's message,
  since the failure now arrives on the read and H2 quotes a statement only at its send; the code (22012), the kind
  and the 500 are unchanged. Put to the user (D32), the golden not regenerated before their word; ruled 2026-12-13
  ("1-3 yes"), the golden regenerated.
  Left in step 4: DuckDB's (D28: step 8), Trino's (not run), a capped heap's read through lite on each server
  database, and the scorecard's rows.

### Step 5. Every format through its writer, as the run produces it

- **Today:** lite's JSON and legend-engine's TDS JSON are built whole (`LiteV1Planning`'s `Answered` tree), as many at
  once as there are handler threads.
- **Change:** each written to the response as batches arrive, by the writers that exist (`JsonRowsWriter`, the edge's
  writers), through step 0's body (the 64 KiB hold, then the stream). CSV on a route only if the user wants the route
  (D11). An in-process host that needs a whole answer is the same writer into a buffer ("One streaming mode").
- **The scorecard** gains JSON rows: allocation per row, the capped heap.
- **Proof:** for each format and door, the streamed answer is the whole answer byte for byte (a test compares the two);
  a failure before 64 KiB is still a proper HTTP error; the capped-heap test passes for JSON.
- **Needs** step 0 only; it can land before steps 3 and 4.

### Step 6. Kept databases bounded, and "busy"

- **Today:** a kept in-memory database lives for the process; every edit of a store or Data row adds one; each DuckDB
  among them is an engine with 15 threads (16 cores) and an 80% `memory_limit`; a request that finds its database
  lent waits with no bound; a file or server database is opened anew for every request.
- **One keeper, in exec, no library:** it holds any `Sessions.Session`, JDBC or a connector's own, so a JDBC-only
  library cannot be the mechanism, and a second keeper beside today's would be a mode. For a kept in-memory database:
  lent to one request at a time (today's lock); closed when idle and built again from its load on the next request
  (D12: against "No eviction"; never one that was written to, if any write reaches a kept database: find out first,
  `docs/WRITES_DESIGN_2026_10_18.md`, `WritePlansH2Test`); their number capped, the idle one longest unused closed
  first and a lent one never; H2's keeper made with `openKept`, as `NAMED`'s is, not `openNamed`, so that closing it
  frees the database with no statement and the same name is made again empty (#217's ask 5, measured there).
- **What a database made again can change (D12, PR #217's ask 7):** what a declared setup leaves from one request to
  the next. PR #217 found two answers that move: a setup that is not repeatable (an `INSERT` with no `DROP` first)
  adds its rows again on every query today, and starts that count afresh after a rebuild; a setup that fails when run
  again (a `CREATE` with no `DROP`) fails from the second request today, and succeeds once after a rebuild. Each is a
  test whose answer moves and may be a difference from legend-engine: run legend-engine's on the engine runner, never
  guess it, and bring both to the user, with a register row if one differs, before the step lands.
- **A budget per engine:** a kept DuckDB opened with `threads` and `memory_limit` from the server's budget, not the
  machine's whole (and a `temp_directory`, so a sort past its memory spills and does not fail). **Spike first:** a
  heavy query's time at `threads` 2, 4 and all; what a query over its `memory_limit` answers.
- **The limits read from the pools** (the session's proposal from the user's question of 2026-12-12, section 3:
  "should it all be configurable based on server size and connection pool config"; theirs to rule at this step's
  checkpoint). A database's bound on queries at once is the size of its pool, a setting of that database's with a
  default by where it computes: in this process (DuckDB, H2), the processors, since `HOMEWORK.md` 15 measured that
  more finish no sooner; on another machine (PostgreSQL, a warehouse), a number of its own, since a query's wait
  there uses no processor here. The budget per engine above is the other half of "server size": a kept DuckDB's
  `threads` and `memory_limit` are shares of the machine's, so memory is bounded where it is used and not by a
  count (the measurement's 16 exports ended the process because each request's engine took the machine's whole).
  Step 2's `--max-queries` stays as the server's whole, over every database; how its default follows the pools'
  sizes is decided here. D4 (2026-12-13): the user said yes to the queries' default at the processors, at least 4, now,
  and a limit per database here; the session held the move and put it back (the measured failure at 4 inside waits on a
  DuckDB file kept open), and the user ruled it ("lower it with the DuckDB file change, and run round 4"): the default
  moves in the change that keeps a DuckDB file open (D27, also this step's).
- **Before this step (D29, the user, 2026-12-13: "add the follow-up before step 6"):** legend-engine's door and
  MongoDB's statements under the run control, as lite's door is (step 3). Once databases are kept and shared, a run
  that cannot be stopped holds a database every other request on it waits for.
  - **MongoDB's half, built** (2026-12-13, in #276): its one send reads the run's control just before a command is
    sent, and its two row reads before each row, before the cursor is asked for it (`MongoDbStatements`, as
    `JdbcStatements` since step 3; at a batch's end the cursor's ask is a `getMore`), so a stopped run sends nothing
    further and reads no further document; what undoes a run's work goes through inside
    `RunControl.undoing`. A command the server is working on is not cancelled (the driver's cursor is not one to close
    from another thread): a stop takes effect when the server answers its next batch. Shown: `MongoDbPlanTest` on the
    embedded MongoDB, a run stopped before its send reading no row, one stopped after its first batch of 100
    reading at most a second, and one stopped as the server's first batch (101 documents) runs out sending no
    `getMore` (round 7's should-fix 2: the check had come after the cursor's ask, which sent one). Put to the user
    (D33): a stop is checked, never sent to the server; ruled 2026-12-13 ("1-3 yes").
  - **legend-engine's half, built** (2026-12-13, in #276): the response the server hands a route carries the request's
    run control (`LiteV1Api.Response#control`, asked when a run starts: the exchange's for a streamed answer,
    `LegendHttpServer.Streamed`, and for an HTTP/1.0 client's held one, `LegendHttpServer.HeldWhole`; for a host with
    no transport, a `LiteV1Api.Buffered`, one nobody holds), and both doors' runners take it from there (lite's
    `ConnectionResolver.liteRunner(sources, response::control)`, the edge's `EdgeServer.runner(sources,
    response::control)`, made per request). No hook type and no call site is added: `Routes.answer` is unchanged, the
    one-seam ledger's pins stand and the one-seam scoreboard's function doors are unchanged (the edge hands the
    product no function: an earlier draft that had it hand `Buffered` one was refused by `OneSeamScoreboardTest`'s M5,
    a row the user's word). A run stopped on legend-engine's door is answered in that door's error body, 500 in the
    stop's words (`EngineEnvelope`), the way that door answers a run's failure; one whose answer has begun (Arrow) is
    cut, as any failure there is. Shown: `EdgeRunStopTest`, a server mounting legend-engine's routes with a deadline
    of 1 s and a query of hours on a DuckDB file through `pure/v1/execution/execute`: answered 500 within the
    design's bound, nothing left inside, and the next query answered at once. Put to the user (D34; D29's row: "the
    hook's change put to the user when it is built"): the control's route to the module, and the 500; ruled 2026-12-13
    ("1-3 yes"), its register row `docs/register/run-deadline-at-legend-engines-door.md`.
- **A DuckDB file kept open (D27, ruled 2026-12-13): built 2026-12-13, in #276.** One connection a file, its holder,
  held open across requests by `exec.KeptFiles` from the file's first session until no session has used it for 10
  minutes (a constant: D12's idle close, ruled at 10 minutes; `HOMEWORK.md` 27 found the suites cannot calibrate it),
  or the process ends. (The
  server's stop does not let the files go: no door of the core's composes anything but a plan and a run, the
  compatibility guards' `theDoorsOnlyCompose` and `theRootDoorsAreClosed`; a test lets them go through exec,
  `Sessions.releaseKeptFiles`.) Each session opens a connection of its
  own beside the holder, which the driver joins to the holder's database, and closes it with the session: a file's
  sessions run at once, as `HOMEWORK.md` 15 (c) ran them with one connection held. (This bullet first said "lent as an
  in-memory one is", one request at a time: that would run a file's requests one after another, which nothing asked
  for.) Read-only where lite only reads: the server's reads (`PlanSessions.projectDatabase`) open the file read-only;
  a plan that writes (`openToChange`), or a target whose loads run on each acquisition, read-write. The driver takes
  one mode a file in a process (`HOMEWORK.md` 23), so a session that writes waits until no read-only session is open
  and the holder is opened again read-write, a read waiting behind a waiting write; while the holder is read-write a
  read joins it while a session is open on it, and the first read to find none opens the file read-only again (the
  round 9 audit's should-fix 1: until then a file once written stayed read-write until idle, and no other program
  could read it). A run waiting for the file is stopped as any run is (its deadline, its client gone, the server's
  stop), before its run enters as inside it: the answer's session is opened before the plan's run, so the request's
  control is set on the thread first (`RunScope.serving`, read by `RunScope.waitControl`; the round 9 audit's
  must-fix 1, which showed a read waiting behind a waiting write answered only once the read ahead closed). One wait
  is not stopped (found by the self-check before #276's fourth audit, not fixed: #276 is frozen): a wait for the file
  takes the file's lock again with no check, and so does a session's close, so while another request holds that lock
  to open or close the holder (a close checkpoints the file) they wait as long; it goes to the design for kept and
  pooled databases. Nothing retries (invariant 4). **A departure from the ruled proposal, put to the user (D35; ruled 2026-12-13, one keeper, to be built from the
  design for kept and pooled databases):** D27's row says "under the
  one keeper and its idle close", and this step's "One keeper, in exec" says a second keeper beside today's would be
  a mode; `KeptFiles` is a keeper of files of its own, with its own idle close, beside `HandleStore`'s kept in-memory
  databases, which have none yet. That no other program can write a kept file (one may read it, except while the server writes it or a read it began during a write is open; a file
  replaced on disk is read as it was until it is let go) is in the
  server's usage (`LegendHttpServer.USAGE`). What a client sees change: a read of a DuckDB file that is not there is
  refused ("database does not exist"), where it made an empty file; a write still makes one. With it, D4's default for
  the queries moved: the processors, 4 at least (`Transport.Limits`). Shown: `KeptDuckDbFilesTest` (a read's file held
  read-only after its session closes and let go when released; a write waiting for the reads, then taking the file
  read-write, a read joining it, the next read opening it read-only again; a waiting write stopped with its run; a
  read waiting before its run enters stopped with its request; a missing file refused, none made; 200 short
  reads over 4 threads, overlapping, every one answered); `RunStopTest` (a query waiting for its file behind a waiting
  write, through the server: a 504 at its 1 s deadline, the read ahead still open); the server's tests that seed a DuckDB file seed it
  through the server's path for a write (`ServerSessions.changing`), and `ConnectionLeaseTest`'s witness of a leaked
  connection lets the kept file go before it looks for DuckDB's log (`Sessions.releaseKeptFiles`; a leaked session
  still keeps the file, and the log with it). The failure D27 was found by, run again on the kept file (`HOMEWORK.md` 23, its last part): at 4 clients at once, 52.6 to 60.2 requests a second and none failed (before, the file opened a request: 28.5 to 36.4, and 7 to 29 failed a 20 s level, `knee/runs.txt` runs 2, 4 and 5); at 16 clients with at most 4 inside, 60.4 and 61.9 a second, none failed (before: 39.8 and 39.2 a second, 6 and 41 failed, runs 2 and 3).
- **"Busy" (D13):** a request that does not get its database within a short wait, or finds every data slot taken and
  the waiting line full, is answered at once: recommend 503 with `Retry-After` on lite's door. The wait for a
  database bounds the turn #165's record left as it was ("requests to one in-memory database take turns, as on main",
  comment `7631557549`), so it is the user's to rule; it is not P0's 30 s wait come back (that refused as `internal`
  and was dropped; this is a named answer a client can retry, after a wait the user sets). legend-engine's door
  answers as upstream does when busy: read upstream's behaviour from the pinned sources, never guess. Step 2's
  `QoSHandler` takes its bounded wait and its refusal here. Each refusal is counted, by reason.
- **A server database's connections, last:** reused across requests only if a measured connect cost says so (**spike:**
  PostgreSQL's and Trino's connect against a small query, through the product's path). The key is the connection's
  declaration and, once the product opens credentialed connections, the identity; a liveness check is a fourth thing
  exec does beyond a plan's text (A3), the user's to rule then.
- **PR #217** (D14) designs part of this and asks nine rulings: (1) its direction (core keeps today's code and its
  lock; the server injects a pool; a kept in-memory database is a pool of one, the borrow in the lock's place);
  (2) closing an idle kept project database, against "No eviction"; (3) Apache Commons Pool 2 as a jar of the
  server's binary; (4) the pool found by a new `ServiceLoader` site, read against "a run takes data from its caller",
  invariant 4, tenet 6 of the six and the one-seam goal; (5) H2's keeper made with `openKept`; (6) the settings (idle
  10 minutes, no cap, no limit on the wait for a busy database); (7) the two answers a database made again can move,
  and whether either needs a register row; (8) a smaller `threads` or `memory_limit` for a kept DuckDB; (9) its
  step 2, a server database's connections kept and reused (a file's database left as today), keyed by what a
  connection reaches, at most 8 a key; and, at its head of 2026-12-12 (`d8f9c7c5`), a declared setup's leftovers
  cleaned in the plan before a connection goes back, which brings back the plan's release the owner deleted on
  2026-11-11, and exec's liveness check as an amendment of A3, invariant 3 and G4. Its measurements are section 6's
  and are used here. Where this plan differs: one keeper for every host, not core's and the server's (1, 4); no jar
  (3); a cap and a bounded wait (6); a budget per engine as part of the step (8); and nothing of 9's changes to the
  plan or to what exec does, which this plan neither needs nor takes (a server database's reuse comes last, by a
  measured connect cost). Where it agrees: 2, 5, 7 (D12) and 9's place, last. The PR is still changing: read its
  head again at step 6. Bring the user one recommendation per ask; it is the contributor's PR (who builds the step is
  the user's call).
- **Proof:** an idle in-memory database closed and built again with the same answers (the two setup cases above
  aside, each as the user ruled it); the process's threads and
  resident memory flat as 200 models come and go (#217's table as a test); "busy" within the wait with `/health`
  unaffected; the scorecard holds; no new known red.

### Step 7. Every answer ends by saying whether it is whole (lite's door)

- **The status (D15):** whole or failed, the row count, the run's id and, failed, the error record (typed output that
  compatibility may word: `AGENTS.md`, "Folds and error records"). Issue #171's proposal stands for where it goes:
  JSON, a closing field; Arrow, a short trailer after Arrow's own end-of-stream marker (ordinary readers stop at the
  marker); HTTP trailers are out (a browser's `fetch` cannot read them).
- **A failed answer is still cut** after its status (no terminal chunk): a client that reads no status still cannot
  take it for whole. legend-engine's door keeps the cut alone (P0's decision 4), as upstream.
- **Spike first:** what Arrow's readers in use (the Query app's, pyarrow, DuckDB-WASM's) do with bytes after the end
  marker, and with a stream that ends without one.
- **Proof:** a run that fails after its first batch ends with its status and the cut, in each format; a whole answer
  ends with its count; a client of each kind reads both.

### Step 8. The read: a batch seam, then DuckDB through its C library, one way

The largest step and the least certain. It starts only after the user's go on 8a's findings.

- **8a, homework and a spike branch (read-only for the product; may start any time):**
  - what core's DuckDB use needs against what the warehouse's binding gives: binding every slot type
    (`exec/PlanParameters`; the binding has varchar, int64, double, boolean, null), every type lite answers (PCT and the
    corpus run on DuckDB), the session's setup statements and extensions, loads (`ExecutionPlan.LoadStep`),
    `columns`/`describe`, transactions, cancel, `duckdb_cells`' JSON cells, and the streaming calls the binding lacks
    (`duckdb_execute_prepared_streaming`: without them step 4's memory bound is lost again); that core's sessions
    need no callback from DuckDB, so the folder's one lookup by name (`AuthenticatedUser`, D17) can stay behind; what
    DuckDB's export gives for a `TIMESTAMP` and a `TIMESTAMP_NS` column on the pinned library, and what each way
    of answering them costs (D20);
  - the tests: 332 call sites of `TestBackends.platform`/`platformFile` (the platform's engine, DuckDB, held through
    JDBC) and 112 of `TestSessions.over(Connection)` (a session over a JDBC connection, DuckDB's or another's). Sort
    them: those that only run SQL to set up or inspect (which a session's own
    statements can do), those that hand the connection to the product (which must share the product's engine), those
    that need JDBC itself;
  - **the trap:** the JDBC driver loads its native library from a copy it unpacks to a temporary file; the C binding
    loads a path it is given. Two paths are two copies of DuckDB in one process: an in-memory database exists in one
    only, and one file opened by both is two engines on one file. So a test's fixtures and the product's read must be
    on the same side;
  - **the spike branch:** the binding's sessions under `//core:core_tests_server`, `//core:core_tests_exec` and the
    scorecard, never merged: every class that fails, listed, and the scorecard's rows.
  - Bring the user the inventory, the spike's list and numbers, and a size for 8b to 8f: **go or no-go (D16).**
  - **The reading half is done** (2026-12-12; `STEP8A_INVENTORY.md`, summarised in `HOMEWORK.md` 20). The binding
    has no streamed read, takes a null chunk for the end without asking for the error (the pinned driver's own
    fault, `HOMEWORK.md` 17), reads no DuckDB vector (a decoder from Arrow to core's cells has to be written)
    and lacks three binds; set-up, loads, transactions and cancel need nothing. The tests: 456 sites, 328 of
    them handing the product a connection that is the product's own (one root), 21 that need JDBC itself. Sizes:
    the decode, the sessions and the tests are each large.
  - **The first spike is run** (2026-12-13, `HOMEWORK.md` 25, `probes/CProbe.java`): on the pinned library (1.5.6.0)
    the streaming calls and the three missing binds are exported; a streamed read whose query fails late ends with
    the failure in `duckdb_result_error` (so D28's (b) holds, if the read asks for it after the last chunk);
    `duckdb_interrupt` stops a read within a millisecond and leaves the connection usable; the export gives
    `TIMESTAMP` in microseconds and `TIMESTAMP_NS` in nanoseconds (D20); HUGEINT, UHUGEINT and TIMETZ must be read
    by DuckDB's type, not the Arrow format. 10,000,000 rows of four columns read in about 1.0 s with every cell
    decoded, against about 4.9 s through the JDBC driver (materialized or streamed). Not done: the spike branch.
- **8b, the batch seam, for every database:** `Statements` hands on a whole batch; JDBC fills primitive columns a
  column at a time (no `ArrayList` a row). Measured on the scorecard's allocation rows, whose pins move down.
- **8c, the binding moves out:** `warehouse/.../server/duck/` becomes a module of its own (as `//arrow_ipc` moved out
  on 2026-10-29), reaching neither core nor the warehouse; the warehouse depends on it; one DuckDB version for both
  (core is on 1.5.6.0, the warehouse on 1.5.5.1); the streaming calls and the missing binds added. `AuthenticatedUser`
  stays in the warehouse (D17): `Database` (its constructor, `connect` and `close`) and `Conn` call it today, so the
  module gives the warehouse a place to register its function, bind and forget its principals and add its session
  macros, and names none of them.
- **8d, the Arrow-backed batch:** `Batch` gains an implementation backed by the chunk's Arrow buffers behind today's
  accessor; `ArrowWriter` frames such buffers as they are (the one writer that changes, which the design records
  against the 2026-10-26 ruling); the other writers read through the accessor. A column DuckDB exports narrower than
  the answer's type (a 32-bit integer for Pure's Integer) is widened in bulk, as a writing step, never a change of
  value. DuckDB's Arrow options pinned per session (`arrow_output_version`, `arrow_lossless_conversion`,
  `produce_arrow_string_view=false`). **A timestamp is an open decision (D20):** lite's DuckDB dialect writes two
  types. A `TIMESTAMP` column's chunk holds microseconds (`tsu:`, `HOMEWORK.md` 3); a `TIMESTAMP_NS` column's
  (`sql/dialect/DuckDb.java`: a literal with a digit past the microsecond, the finest precision) holds nanoseconds
  and needs no conversion (read from the dialect; its export to be run on the pinned library in 8a). The answer today
  is `timestamp[ns, UTC]` for both (`result/ArrowWriter.java`, `TimestampNanos`; register S125, "pending the user's
  ruling"). Framed as they are, the buffers give a unit per column, which changes a `TIMESTAMP` answer's schema;
  converted in bulk, a `TIMESTAMP` is a multiplication in Java (which the writer does a cell at a time today,
  refusing an instant outside the 64-bit nanosecond range); a cast changes the SQL. The old plan's decision 5 (the
  slot's unit) was never ruled, and its section 2 (row 6) read every such conversion, the widening above included,
  against tenet 2 of the six and `WriterCarriageGuardTest`: the user rules that reading with D20.
- **8e, the connector:** `DuckDbConnector.ownSessions()` gives sessions on the binding (the seam MongoDB's connector
  uses); kept in-memory databases go through step 6's keeper. No class of the product opens `jdbc:duckdb` (a guard);
  `duckdb_jdbc` leaves the product's driver list (it stays in tests only where 8a shows no shared database).
- **8f, the native library ships with the server (D18):** the server's one jar no longer runs alone. Recommend: the
  library beside the jar by default, `--duckdb-library` to override, never unpacked from a jar; `Enable-Native-Access`
  in the manifest; the launchers that start the server today (`query-store/test/lite-server.ts`,
  `query/demo/verify.mjs`, `fixtures/saved-queries/make.mjs`) follow.
- **D17:** the binding calls C through `java.lang.foreign` downcalls, whose handles are `java.lang.invoke`'s, a
  package `REFLECTION_BANNED` bans whole in every judged jar. One class of the folder also looks methods up by name:
  `AuthenticatedUser` finds three of its own `private static` methods with `MethodHandles.lookup().findStatic`, to
  hand DuckDB as callbacks (`HOMEWORK.md` 10; its own comment calls that "no reflection"). Whether that is reflection
  in the user's sense is theirs to say. Recommend: (i) the moved module outside the judged jars, as the warehouse is,
  with a narrow ArchUnit rule of its own (only `java.lang.foreign` and `MethodHandle.invokeExact`; no
  `MethodHandles.Lookup`, no `Class.forName`, no `getDeclared*`, no `setAccessible`), never a pardon in
  `REFLECTION_BANNED`; (ii) `AuthenticatedUser` and its registration stay in the warehouse, outside that module, so
  nothing core uses looks a Java member up by name (a downcall still finds its C symbol by name, `Duck.fn`); if 8a
  finds core needs a callback after all, that comes back to the
  user. Reflection itself stays a deal breaker (the user, 2026-12-11).
- **Proof:** PCT, the corpus and core's tests on DuckDB unchanged; `arrow.same_answer` 1; `alloc_bytes_per_row` falls
  and its pin moves down (a dated note); the capped-heap test and step 4's memory row hold; 10M x 5 through the server
  near DuckDB's export (the old plan's target was 1.5 s or less).

### Later, not in this plan

Each cloud database's Arrow (Snowflake, Databricks, BigQuery, ClickHouse), each by its own measurement, once the
product opens credentialed connections; ADBC for any of them reuses step 8's batch; TLS, authentication and
compression at the server (Jetty's jars hold TLS); a Python client executing a plan remotely; HTTP/2, with TLS, as a
second protocol beside HTTP/1.1 (three more Jetty jars, two more for TLS; as run, Jetty then reports a client's close
or cancel itself, `HOMEWORK.md` 12; HTTP/1.1 and step 3's watch stay for the clients that speak nothing else, browsers
without TLS and Python's `requests` among them); Arrow Flight SQL as a door.

### Follow-ups the user asked for (2026-12-13)

- **legend-engine's door and MongoDB under the run control** (D29), before step 6 (the user, "add the follow-up before step 6"): built in #276 (step 6's
  "Before this step"), its questions D33 and D34.
- **A request's own deadline** (D6): shorter than the server's `--run-deadline`, never longer; a field of lite's API.
- **A connection's `queryTimeOutInSeconds` applied** (found 2026-12-13 reading legend-engine's sources for D34; not
  ruled): lite reads it and applies it nowhere, where legend-engine hands it to the driver as each statement's query
  timeout. Applying it is C1.1's "bound the driver (timeouts)"; until then it is a difference no row records.
  **Ruled 2026-12-13: "1 - B yes"** (section 3): folded into the run's deadline, the run stopped at whichever comes
  first, the server's deadline or the connection's timeout, for the whole run; a register row for the difference
  from legend-engine's per statement. **Built 2026-12-13** in #276: the model's connection and the plan's carry the
  timeout as declared (the plan's JSON writes it only where it is declared); exec bounds a run by the least positive
  timeout of the connections its plan reaches, from the run's start (`PlanRunner.bound`, before the run's sessions
  are opened); the run's control holds the bound (`RunControl.bound`) and hands it to its maker's timer, which in the
  server is the transport's deadline made earlier (`Runs.Expiry`), never later; a control with no timer (a test, the
  library's door) reads the clock between rows and before each statement, so outside a server a statement in flight
  is not cancelled at the bound. A timeout of 0 bounds nothing, as a driver's does; a negative one is refused by the
  connection's name when a run reaches it. The register row is `docs/register/connection-query-timeout-bounds-the-run.md`;
  shown by `RunStopTest` (a connection's 1 s under a server's 10 minutes: a 504 `deadline` within the design's bound).
  **The round 10 audit** (2026-12-13, failed) found the row recording as ruled two differences the user's word did
  not cover, and a test body's program not bounded where its typed rows were. Fixed in #276: a program runs under a
  control bounded the same way (`ProgramRunner.run`), and a timeout past an Integer is refused where it is written,
  as legend-engine's grammar refuses it. Put to the user: Pure's default of 3600 and the execution context's timeout
  (D36), and a statement in flight outside a server (D37); their row is
  `docs/register/query-timeout-default-and-outside-a-server.md`, ruled 2026-12-13 ("4 - okay", "5 - okay, ...").
- **A MongoDB command bounded by the run's time left** (D33, ruled 2026-12-13): MongoDB's `maxTimeMS` on each command,
  so a stop reaches a command the server is working on; with the scorecard's MongoDB row.
- **DuckDB 2 explored** (D28: "we should also explore upgrade as followup"): the dialect's lambdas written as DuckDB 2
  takes them, then the answers #272 found moving, read one by one.

## 9. What the user must rule, each with the recommendation

| | When | The question | Recommendation |
|---|---|---|---|
| D1 | now | Sign off the design | Yes: nothing from step 0 on starts without it. **Signed off 2026-12-12:** "2 okay" |
| D2 | now | Step 0 as its own PR before steps 1 and 2 (the user said steps 1 and 2 are one PR; step 0 is new) | Yes: no jar and no behaviour change, so it is reviewable and green alone; steps 1 and 2 stay one PR. **Ruled 2026-12-12:** "4 yes" |
| D3 | now | `docs/decisions/standing-documents.md`: a row for this plan | Yes, one row (a rules file, so their word). **Ruled 2026-12-12:** "5 okay"; the row is that file's "Amended 2026-12-12" section |
| D4 | step 2 | The limits' numbers (section 8's table), the 64 MiB body limit and its 413 among them | P0's numbers where P0 had one, with Jetty's own threads added to the pool; 64 MiB; no minimum data rate (its spike was not clean: `HOMEWORK.md` 11), the run's deadline bounding a slow reader from step 3. **As first built in #270:** `max(8, 2 x cores)` requests that run a query inside at once (P0's handler count); `max(4, cores)` more threads for every other route (new: with the pool at P0's number alone and the limit equal to it, the control routes would have had no thread); Jetty's acceptor and selectors on top; 64 MiB a body (413); Jetty's 8 KiB of headers; 10 s to stop; the write stall as before (20 s; above 0, under 30). The transport's own refusals (413, 400, 431) are Jetty's plain text with no CORS headers: a page over the limit sees a failed request, not a 413 (to rule with the numbers: leave it, or have the routes' CORS answer them). **Measured 2026-12-12 (`HOMEWORK.md` 15), at their question "what is the expert way to do this":** on 4 processors nothing is finished faster with more than 4 queries inside (the export 140 to 170 MB a second with 4 inside, 134 with 8; the group-by 39 to 40 a second with 4 inside and 16 clients waiting, 38 with 16 inside); 8 inside takes twice the memory and twice the time for the same bytes; 16 exports at once ended the process (run 1: the kernel's anon-rss 12,670,540 kB, about 12.1 GiB). **Recommended now, for their ruling:** (a) the default the processors, not `max(8, 2 x cores)`; (b) with it, the limit and the body's bound each a flag, because the processors are the right number only for a database that computes in this process: in front of a warehouse a query's wait uses none of them, and the default would run fewer at once than today (2 processors: 2, where P0 ran 8) until step 6 gives each database its own bound; (c) every route but `/health` under a limit, so `/health` always finds a thread; (d) the rest kept: 64 MiB (the stress suite's largest model is 10.8 MB), 8 KiB, 10 s, 20 s; the transport's refusals' CORS headers with step 6's "busy". **Their question, 2026-12-12: "For 2 should it all be configurable based on server size and connection pool config"** (section 3): yes. **As built in #270 since, for their yes:** (a) to (d) with every limit a flag and every default read from the machine or stated once (`--max-queries`: the processors; `--max-control`: the processors, 4 at least; `--max-body`: 64 MiB; `--stop-wait`: 10 s; `--write-stall` as before), the limits in force printed at the start, `/health` under no limit with two threads no limit can take (section 8's second table). The first build's `max(8, 2 x cores)` is gone. What reads the pools' config is step 6's (its brief). **After the first audit (2026-12-12, section 3):** `--max-queries`' default is `max(8, 2 x cores)` again, `main`'s number, because with the processors inside D27's failure met every load of 4 clients or more; the processors come with step 6. No thread of the pool is parked by Jetty, so `/health` answers at every size of limit. Left to rule: the other routes' limit (`--max-control`: the processors, 4 at least; new, and what keeps `/health` answering when those routes are flooded), the flags themselves, and the two numbers kept from before with nobody's ruling, the body's 64 MiB with its 413 and the stop's 10 s. Not ruled until they say. **The second audit (2026-12-12, high) passed with this open,** and says its pass does not clear the merge until their answer is recorded **Ruled 2026-12-13** ("yes record them and add the follow-up before step 6", on the recommendations as put that day): the limits as built (each a flag with a default read from the machine; the other routes' own limit; 64 MiB a body; 10 s to stop), and the queries' default to the processors, at least 4, now, a limit per database at step 6. **That default is not moved yet:** moving it, the code's note led back to this plan's own measurement (`HOMEWORK.md` 15 (c), D27): the file-handle failure is seen at exactly 4 inside, never at 8 or 16, so the processors' default on a machine of 4 would meet it under any overlapping load until a DuckDB file is kept open. Put back to the user the same day, recommending it move with D27's kept file. **Ruled 2026-12-13:** "lower it with the DuckDB file change, and run round 4". The transport's own refusals without CORS headers stay as built (not put to them separately). **Moved 2026-12-13 with D27, in #276:** the processors, 4 at least; `TransportLimitsTest`'s default with it |
| D5 | step 2 | Jetty's logging, and a line a request. A provider of our own (zero jars) is found one of two ways, and either way code that is not ours loads our class by its name: a `META-INF/services` file (the JDK's `ServiceLoader`; one new row of `ServiceLoaderSitesTest.PROVIDERS`), or the system property `slf4j.provider` (slf4j's own `loadClass`; no row, set first thing in `main`) | The provider, by the service file: the declared route, on their word for the row; the request line on. **As built in #270, for their ruling:** the provider is found by the property (set by the module's `Main`, and by the transport's class before Jetty's first), so no row was needed to build; the request's line is on (the method, the path with no query, the status, the bytes in and out, the milliseconds). The recommendation stands: the service file, if they give the row; the property stays if they would rather not. **Their question, 2026-12-12: "3- which guard trips and why"**: `ServiceLoaderSitesTest.PROVIDERS` (section 3). **Ruled 2026-12-12: "For logs your pick"** (section 3): the session's pick is the one recommended, the service file. Built in #270: `core/src/main/jetty/META-INF/services/org.slf4j.spi.SLF4JServiceProvider`, the row in `PROVIDERS` with its dated note, the property and its installs gone, `TransportLogTest` |
| D6 | step 3 | The run's deadline, and what it covers. As proposed it runs to the answer's last byte, so a large answer still being read at the deadline is cut: against the reason P0 took no response timeout (the old plan's decision 9, accepted: "no response timeout (the JDK's caps the whole response, which would cut a long download)"). The other readings: the deadline ends at the answer's first byte (the query's computing alone), which leaves a reader that is slow but never stops holding its database for as long as it likes, as today; or two bounds, a short one to the first byte and a long one to the last | A flag, `--run-deadline`, default 10 minutes, refused at 0, covering the whole answer: a kept database serves one request at a time, so a bound a slow reader cannot outlast is what keeps the others' wait bounded, and a client that needs a longer download is given a longer deadline, not none. Their word on what it covers and on the number, together **Ruled 2026-12-13:** "deadline okay" (with a question: "can it also be specified per query / request? Or bad idea?", answered in the chat: a follow-up, after section 8); a request's own deadline, shorter than the server's and never longer, is a follow-up (2026-12-13, "yes record them and add the follow-up before step 6") |
| D7 | step 3 | A run's entry takes its control (a deadline and a stop), beside "a run takes data from its caller" | Yes: it is data the caller sets, exec reads it, it decides no value; the guard's note names this design **Ruled 2026-12-13:** yes, as built ("yes record them and add the follow-up before step 6") |
| D8 | step 3 | A client that half-closes its connection while waiting counts as gone | Yes on plain HTTP/1.1 (no client of ours half-closes); revisit with TLS and HTTP/2 **Ruled 2026-12-13:** yes, as built, on plain HTTP/1.1; looked at again with TLS or HTTP/2 ("yes record them and add the follow-up before step 6") |
| D9 | step 3 | What a stopped run answers on lite's door before its first byte | A named error kind for each reason; the statuses proposed at the step, with upstream's read for the other door **Ruled 2026-12-13:** "okay" |
| D10 | step 4 | A read on PostgreSQL inside a transaction, which its driver's cursor needs | Yes, as a named case of A3, if the homework finds no other way **Ruled 2026-12-13:** yes ("I think so yes but again what if any downside", then "yes record them and add the follow-up before step 6" once told the downside: the read's snapshot held open, which holds back PostgreSQL's cleanup and makes a schema change on the table wait, both bounded by the deadline). **Put to the user since** (#276's fifth audit): as built, the transaction and the fetch size are the tenet charter's C1.1 ("manage transactions and savepoints ... bound the driver (fetch size, timeouts)") and exec writes no text for them, so A3's list of three is unchanged; the row's "as a named case of A3" is the user's to confirm or correct. Also found: `idle_in_transaction_session_timeout` ends a slow client's read (step 4's "As built, its second part"). **Their question, 2026-12-13:** "what do we send and how? Why not on the connection?" Answered with a probe (`HOMEWORK.md` 22): lite sends no text of its own; five JDBC calls around the plan's statement (one, autocommit's read, sending nothing), which the driver turns into `BEGIN`, the statement read 1,000 rows a fetch, `COMMIT`; autocommit left on, the driver reads the whole answer at once; autocommit off for a connection's life streams too, but leaves a kept connection `idle in transaction` between requests, a schema change on its tables waiting on it. **Its home ruled 2026-12-13: C1.1** ("Sounds good", section 3; asked first "Why aren't the options in the driver/connection itself like setting timezone or h2 legacy mode? And why aren't begin/end also first class in the plan itself"). The transaction changes nothing in the answer, only how it travels (a single statement sees one snapshot either way), and it is pgjdbc's mechanism for a streamed read, not PostgreSQL's requirement (its C library streams in autocommit, a row at a time, with no cursor), so it stays with the driver's other settings in exec, as H2's streaming switch does in H2's connector; a setting that changes the answer, as the time zone, is the plan's. A3's list stays at three; nothing in the code changes |
| D11 | step 5 | A CSV route | Not now: no client asks for it; the writer stays |
| D12 | step 6 | Closing an idle kept in-memory database (against "No eviction"); one written to; the cap; the two answers a database made again can move (PR #217's ask 7: a setup that is not repeatable, a setup that fails when run again) | Close and rebuild from its load; never one written to; idle 10 minutes, a cap of 64 (numbers theirs); the two setup cases run on legend-engine first, then brought as tests whose answers move, with a register row where one differs. **Measured against the suites, 2026-12-13** (`HOMEWORK.md` 27; the user's question, "are we just guessing"): the suites cannot calibrate the idle close (the longest gap between two uses of a kept database 2.6 s, 11.5 s in the heap reruns; from a last use to its JVM's end at most 34 s; no JVM that kept one lived past 36 s, 76 s in the heap reruns), and a close costs the next request a rebuild, once its engine is loaded, of 0.6 ms (SQLite's p50) to 28 ms, 229 ms for the one kept database with 100,000 rows (under a second for the repository's largest declared data; corrected by round 11's audit, which found "1 to 28 ms" said of all), so 10 minutes stays, a setting, until real use says otherwise. A count bounds engines, not memory (a kept database measured up to 1.6 MiB on DuckDB (`duckdb_memory()`) and 9.9 MiB of heap on H2 (the 100,000 rows) in the suites; the stress corpus's data took 385 MiB in its harness's own database), and every in-memory DuckDB is an engine with its own threads (the machine's cores less one) and a memory limit of 80% of the machine: so the cap stays a count of 64, a setting (the suites reach 19), and one DuckDB engine holding every kept in-memory DuckDB database (`ATTACH`), one pool of threads and one limit, is spiked first in step 6 and built if it holds **Asked 2026-12-13, "1 - why not test harness actually close instead explicitly just like it opens explicit? Or bad idea?":** a request carries its whole model, so the server never hears that a client is done with a database (a harness that owns its database closes it, as the corpus's and the stress suites' do); an idle close is a stateless server's way. **Ruled 2026-12-13, the idle close:** "1 - okay idle" (section 3), to "close those idle for 10 minutes, since the server can't know when a client is done". Not ruled: the cap of 64 and the `ATTACH` spike, which go to the design for kept and pooled databases (section 3, "Yes") |
| D13 | step 6 | The "busy" answer on lite's door, and a bound on the wait for a kept database that is lent (#165's record: such requests "take turns, as on main") | 503 with `Retry-After`, after a short wait whose number is theirs; a named answer a client can retry, not P0's 30 s refusal as `internal`. **Measured against the suites, 2026-12-13** (`HOMEWORK.md` 27): a request held a kept database at most 24 ms (p99 at most 23.2 ms) and waited for its lock at most 18 ms and for another request's build of it at most 236 ms, but the suites' queries are small and no client reads slowly, and a request holds its database to the last byte of its answer, so they cannot give a server's number. The wait a setting, 1 s by default, answered with `Retry-After: 1`: a client told to come back in a second waits that second anyway, so a wait of up to one second answers it no later than its retry would. The wait for another request's build of the same database is a wait for what this request will use, so not "busy": it is stopped by the request's own run, as the measure found it was not, nor the wait for the lock (both fixed in #276, 2026-12-13: `cache/HandleStore`, `exec/Turn`, which also keeps the requests strictly in the order they asked, as the `lock()`, a non-fair one, did only for those already queued; the system catalog's turn too) **Revised 2026-12-13, at the user's "Can we have multiple readers not wait?":** reads share a kept database, each request on its own connection beside a holder, as a kept DuckDB file's do (DuckDB's and H2's in-memory databases take several connections at once); a request that loads its own data or writes takes it alone, and the 1 s wait before "busy" is that request's. SQLite stays one at a time. **Reads sharing dropped 2026-12-13** ("Yes", section 3): DataCube only plans on lite, so it helps only requests run on lite's server against a kept in-memory database, a project's test or demo data, whose holds the suites measured at 24 ms at most; a kept in-memory database stays one request at a time. The "busy" answer and its wait go into the design for kept and pooled databases. Open |
| D14 | step 6 | PR #217: adopt the contributor's design, or build this plan's keeper | This plan's keeper (one for every host, no jar), with #217's measurements and idle close; one recommendation per ask at the step |
| D15 | step 7 | The end-of-answer status on lite's door | #171's: a JSON closing field, an Arrow trailer after the end marker; a failed answer also cut. **As built 2026-12-25 (#623):** the JSON field on a failed answer alone; a whole one says so with its own last brace |
| D16 | step 8 | Go or no-go on DuckDB through its C library, on 8a's findings | To be recommended from the findings. **The reading half (2026-12-12, `HOMEWORK.md` 20)** sizes it: the decode from Arrow to core's cells, the sessions for the platform's engine and the tests (328 sites on one root) are each large; the binding itself needs little (a streamed read with its error check, three binds). **The first spike (2026-12-13, `HOMEWORK.md` 25)** removes the two risks reading could not: the pinned library has the streaming calls and reports a late failure, and the read is about five times faster than JDBC's with every cell decoded (about 1.0 s against 4.9 s for 10,000,000 rows of four columns). The spike branch's list of failing classes and the scorecard's rows are still owed before the recommendation |
| D17 | step 8 | Where the C binding lives under `REFLECTION_BANNED`, and its one class that finds its own methods by name (`AuthenticatedUser`, the warehouse's callbacks): is that reflection in their sense | Outside the judged jars, with its own narrow rule (downcalls alone, no Java member looked up by name); that class stays in the warehouse |
| D18 | step 8 | Shipping DuckDB's native library with the server | Beside the jar by default, a flag to override |
| D19 | now, from step A's audit and the baseline | The scorecard's concurrency row (`arrow.concurrent_x100`: four requests at once, their time over the same four one after another, times 100; 100 is a server that answers one at a time) reads 50 to 56 on GitHub's runner against its limit of 57 (pinned at 50, with 15% of room). **The baseline (`HOMEWORK.md` 13) says why:** that runner has 4 processors on 2 cores, a request is one thread's work, and the raw JDBC read with no server reads 52 and 58 there, the second above the product's own limit, so the gate sits on the machine's floor; and the ratio should rise as the read gets cheaper (DuckDB's Arrow export reads 58 to 63 in the container and 69 and 75 on the runner while moving six to eight times the rows), so step 8 would be likely to fail it by succeeding | **Ruled 2026-12-12: (b), reported and not gated.** The user, shown section 6's last table, whose row for this ratio says "none; stop gating it": "Agree with table" (section 3, the entry "the baseline's table"). Asked first the same day: "6 what is the concurrency row do", then "What does the number in the concurrency row mean" and the question that became the baseline. The three ways put to them: (a) keep it gated, pinned at the old plan's target, 60 (its limit 69); (b) report it without a gate, as speed is; (c) leave it, and accept a nightly that can go red on noise. **Recommended since the baseline: (b)**, with what the row guarded asked without a clock by step 2's test (a second request finishes while the first is held), and rows a second at four at once reported beside its floor (D24). Until the baseline the recommendation was (a): against a floor of 52 to 58 a limit of 69 has room today, and none once step 8 lands. The gate comes off in a PR of its own, as step A's did for speed |
| D20 | step 8 | A timestamp column when DuckDB's buffers are framed as they are: a `TIMESTAMP` column gives microseconds and a `TIMESTAMP_NS` column nanoseconds, and the answer today is `timestamp[ns, UTC]` for both (the old plan's decision 5, never ruled; register S125 pending); and the old plan's reading that any such conversion, a widening included, is against tenet 2 of the six and `WriterCarriageGuardTest` | Step 8 moves no answer: the writer converts in bulk what it converts a cell at a time today, with today's refusal outside the nanosecond range; the unit itself stays its own question, ruled with S125, with 8a's cost of the conversion beside it. **Run 2026-12-13 (`HOMEWORK.md` 25):** on the pinned library the export gives `TIMESTAMP` as `tsu:` (microseconds), `TIMESTAMP_NS` as `tsn:`, `TIMESTAMPTZ` as `tsu:Etc/UTC`; the conversion's cost is not yet measured |
| D21 | step 3 | The cancel is called from a second thread: against Q4 ("no queue, no second thread", ratified 2026-10-18) and outside the run wall's rule 3 (a thread's scope) | Yes, named in both: the second thread carries no row, sends no statement and only signals the driver; the run's thread still does every read and write **Ruled 2026-12-13:** yes ("yes record them and add the follow-up before step 6"), named in Q4 (`docs/PLAN_AND_RESULT_MODEL_2026_10_18.md`, a dated note), in `RunScope`'s rule 3 and in `base.RunControl` |
| D22 | now | This design stands as the signed-off page #165's record asked for, in place of a page of P0's own (`docs/designs/2026-12-07-arrow-data-path-p0.md`) | Yes: P0 as built stays recorded in the old plan's sections 3 to 5, and this page carries the reason for decision 9's drop and what replaces P1 to P6. If they want the P0 page too, it is a small follow-up. **Ruled 2026-12-12:** "7 okay" |
| D23 | now, with the sign-off | Against the words of 2026-12-09 ("A bounded queue that answers 'busy, retry later', per-database limits and a separate pool for control routes are wanted, together"): control routes are kept answering by a limit on data routes in one pool, not a second pool (step 2); "busy" comes at step 6, not together with it; the per-database limit is one request at a time for a kept in-memory database, and none of its own for a file or server database until its connections are kept | Yes: one pool with a limit reaches the same end by a setting, with no second pool to size; "busy" waits for the keeper that makes it true. **Ruled 2026-12-12:** "8 okay" |

| D24 | now, from the baseline | What each measure should be in the new version: section 6's last table, proposed from the floors measured beside each. Its three choices: a request within 2 times DuckDB's own Arrow export in the same run, and half its rows a second at four at once (both reported as ratios to a floor measured beside them, in place of the speed and concurrency rows, at step 8); a new gated row for memory outside the heap once step 4 pins it; `/health` within 100 ms while the data routes are full, held by a test without a clock | **Ruled 2026-12-12: as the table has them.** The user: "Agree with table" (section 3, the entry "the baseline's table"). A number here is a target a step reports against, not a pin: a pin is set from that step's own runs and moves only down |
| D25 | step 0, from its audit | Does the transport's call into the server count on the one-seam scoreboard? Step 0 hands the server's routing to its transport as a method reference (`transport.bind(this::handle)`), which `OneSeamScoreboardTest` does not follow, so no pin moved. Written as a class, the same call is counted as one more call into the `Routes` hook from outside its place: `Routes` 3 to 4, the door's input 5 ways in to 6, the totals 164 to 165 (ruled seams), 318 to 319 (raw) and 315 to 316 (method level). The audit holds the PR on this: the pins move up only on the user's word, and a call the guard cannot see is not theirs to wave through | Not counted, and said so in the scoreboard's own comment: the call is the request arriving at the door, the one the JDK's server made into `LegendHttpServer` before step 0 (uncounted then, being the JDK's); nothing about who is asking is decided by it. The other answer: count it, the handler written as a class and the four pins raised by one on their word; step 2's adapter then inherits either answer. **Widened by step 2 (#270):** the module's `Main#main` calls the core's entry, `LegendHttpServer.launch`, the call the JVM made into `LegendHttpServer.main` until now (uncounted, being the JVM's). This one the scoreboard sees, and refuses: it counts once for each hook `launch` reaches (`Mount` 1 to 2, `Routes` 3 to 4, `MountProvider` 3 to 4; the totals 164 to 167 and 318 to 321; a new chain end, `LegendHttpServer#launch`; `MountProvider`'s ways in 0 to 1). No pin was moved; two of the scoreboard's tests are red on #270 until the user rules. The two calls are one question: the server started, and handed each request, by the module that carries it. The answers: **(a)** the door's entry, not counted: both calls written so the guard sees them (the handler as a class), and listed in the guard by name as the door's two entries, every other call still counted (recommended: neither chooses anything by who is asking, both were the JDK's and the JVM's before, and counted they could never reach the goal's zero); **(b)** counted: the pins up by 4 in all (164 to 168, 318 to 322) on their word; **(c)** `main` back in the core, which then finds the module's transport by `ServiceLoader`: one new site and one provider row, against the design's "looks none up", and the request's call still needs (a) or (b). **Ruled 2026-12-12** (section 3's last entries): "1 - option a". Both calls are written so the guard reads them (the server's handler a class, `LegendHttpServer$Entry`) and named in `OneSeamScoreboardTest.DOOR_ENTRIES`, a pinned, exact list (a hook type, the call as written, the method of the door it enters): a call on a row is in none of the counts, a row no call matches fails, a call on no row is counted. No pin of the calls moved (164, 318, 315). The ways into the door's input: 5 at step 0; 4 at step 2, where the edge's own `main` is deleted and the module's `main`, which starts a server now, is a named entry and no counted way in (a drop the entry's label decides, pinned with their word beside it; `Mount`'s and `Routes`' own ways in 2 to 1 by the same) |
| D26 | now, before steps 1 and 2 | The server choice, revalidated at their asking (section 3; section 6's table; `HOMEWORK.md` 14): does Jetty's core stand | Yes. What would change it: one jar wanted above everything else (Tomcat, with the wait and the body's bound written by us and the servlet API aboard), or HTTP/2 wanted without three more jars (Undertow, on eleven). **Ruled 2026-12-12:** "Jetty yes" |
| D27 | now (found by D4's measurement) | A short query on a DuckDB file can fail when requests overlap (`HOMEWORK.md` 15 (c)): about 1 to 5 in 100 at 4 at once, each a 500 ("Unique file handle conflict"), on the JDK's server as on Jetty; none with one connection to the file held open, and the same queries then finish 13 to 36% more a second (`knee/runs.txt` run 5, level by level). Step 6 as planned keeps in-memory databases and leaves a file's database opened anew for every request. When is it fixed, and how | Keep a file's database open across requests, in step 6, under the one keeper and its idle close; never a retry (invariant 4). The part that is theirs: a kept file is one no other process can open to write until it is let go (DuckDB's lock), where today it is free between requests; and whether to bring that part of step 6 forward, as its own step after steps 1 and 2, since the failure is on main today **Ruled 2026-12-13:** yes, in step 6 ("yes record them and add the follow-up before step 6"): a file kept open across requests, closed when idle, opened read-only where lite only reads; that no other program can write a kept file is said where the server is documented. **Built 2026-12-13, in #276** (step 6's bullet): a file's sessions at once beside one held connection, not one at a time; a keeper of files of its own beside the in-memory databases' (D35) |
| D28 | now (found by step 4's first try) | How DuckDB gets its cursor. On the pinned driver (1.5.6.0) a streamed read whose query fails late ends as a short answer with no error (`HOMEWORK.md` 17), so step 4's switch cannot be turned on there. Two ways: (a) move core's DuckDB to 2.0.1.0, whose driver raises the failure on the read, then turn the switch on; a version move is theirs (1.5.6.0 was "on the user's ask"), and what it moves in PCT and the corpus is not known until a probe PR runs them; (b) leave the version and take the cursor from step 8's read through the C library, which reports a failed fetch; nothing moves, and DuckDB keeps its whole answer in memory until step 8 lands | **(b), and the probe PR says why (2026-12-13, #272, never to merge; `HOMEWORK.md` 17's last part):** with the pin at 2.0.1.0 and the lambdas rewritten, 34 targets of a PR's CI fail, none red on main: answers move (`ROUND(DOUBLE, 2)`, `substr` over a column, Cypher patterns of more than one hop losing rows) and the two judges disagree on an error's text, which DuckDB 2 makes quote the statement. **Before the probe, (b) since (a) was tried locally the same day** (nothing committed): with the pin at 2.0.1.0 core builds, and 35 of `//core:core_tests_exec`'s tests fail on one cause, "Binder Error: Deprecated lambda arrow (->) detected": DuckDB 2 refuses the arrow the DuckDB dialect writes for every lambda. So (a) is a dialect change first (each lambda written `lambda x: ...`, five characters longer, against SQL size pins that only go down; what else moves in PCT and the corpus cannot be read until that is done), and only then a version move. (b) moves nothing and brings the cursor with the read that also reports a failed fetch. Until the first recommendation was tested it read: (a) as a probe first, a draft PR that only moves the version; if it moves answers, (b) **Ruled 2026-12-13:** "we can wait but we should also explore upgrade as followup": (b), and a follow-up that explores the move to DuckDB 2 (the dialect's lambdas first, then the answers #272 found moving) |
| D29 | step 3 (its audit's must-fix 3a) | The design says every run has a deadline and can be stopped. As built, lite's door is; legend-engine's door is not (its routes are a mounted module handed no exchange; a control would reach them through that module's hook, which the one-seam ruling makes the user's word) and MongoDB's statements are not (no cancel here) | Lite's door now; legend-engine's door and MongoDB as a follow-up step, written into the plan, with the hook's change put to the user when it is built **Ruled 2026-12-13:** "okay, def need follow up though": lite's door now; legend-engine's door and MongoDB a follow-up step. **Built 2026-12-13** in #276 (step 6's "Before this step"); its questions are D33 (MongoDB) and D34 (legend-engine's door) |
| D30 | step 3 (its audit's must-fix 3b) | The design says "`Statements` gains a cancel". As built, the run's entry takes a `RunControl`, `RunScope` holds it, and core's one sender watches each statement with it: one place sends and one cancels, and `Statements` is unchanged | Accept the control as built (D7's question, now said as a departure from the design's sentence), and amend the design's sentence on the user's word **Ruled 2026-12-13:** accepted as built ("yes record them and add the follow-up before step 6"); the design's sentence amended (its approach, step 3, a dated note) |
| D31 | now (asked in the session's chat, 2026-12-12) | How the rest of the plan is built: ask before each step's choices, or build on the plan's recommendations and bring each step's decisions together once it is built. Since 2026-12-13 nothing reaches `main` before #276 merges (section 3), so a step built on a recommendation is undone, not reverted, if the answer differs | Build on the recommendations and bring the decisions at each step's checkpoint, stopping first only for what the rules reserve (a test's answer moving, a new difference from legend-engine, a guard's pin rising, a change to a ruling, anything costly or irreversible) **Ruled 2026-12-13:** "yes" |
| D32 | step 4 (#276's CI on `59f99680b4`) | H2's lazy reads move one answer: legend-engine's door's error for a division by zero on H2 (the edge golden's `raise.divideByZero`) no longer quotes the SQL statement after H2's message, since the failure arrives on the read and H2 quotes a statement only at its send; code, kind and status unchanged. The setting had been held back by the gates log of 2026-11-01 for a concern the homework found gone on the pinned 2.5.252 (`HOMEWORK.md` 21) | Accept: the golden regenerated citing the ruling (`bazel run //core:update_edge_pure_v1`). The other way: keep H2 reading whole, dropping step 4's third part (no first rows before the last on H2, an answer's memory the database's) **Ruled 2026-12-13:** "1-3 yes": accepted; the golden regenerated in #276 |
| D33 | step 6's "Before this step" (MongoDB's half, #276) | A stopped run on MongoDB sends no further command and reads no further document, but a command the server is working on is not cancelled: the stop takes effect when the server answers its next batch | Accept now; a follow-up bounds each command by the run's time left (MongoDB's `maxTimeMS`, a driver bound, C1.1), with the scorecard's MongoDB row **Ruled 2026-12-13:** "1-3 yes": accepted; the follow-up written after section 8 |
| D34 | step 6's "Before this step" (legend-engine's half, #276) | legend-engine's door is now under the run control: the control reaches the mounted module through the response it is handed (`LiteV1Api.Response#control`), no hook type or call site added; a stopped run is answered 500 in that door's error body, the stop's words, since that door answers a run's failure so | Accept both; a register row for the deadline on legend-engine's door, its wording read from the pinned sources first **Ruled 2026-12-13:** "1-3 yes": accepted; the row is `docs/register/run-deadline-at-legend-engines-door.md`, read in the pinned sources (upstream's execute bounds no run of its own; a connection's `queryTimeOutInSeconds` bounds each statement). Found while reading them, and not this row's: lite reads a connection's `queryTimeOutInSeconds` and applies it nowhere, a difference no row records (put to the user; since ruled, "1 - B yes", and built: follow-up B bounds the run by it, `PlanRunner.bound`, row `connection-query-timeout-bounds-the-run`) |
| D35 | step 6 (D27 as built; the round 9 audit of #276, must-fix 3) | D27's row, as ruled, keeps a file open "under the one keeper and its idle close", and step 6 says one keeper in exec, a second beside today's being a mode. As built, `exec.KeptFiles` keeps files with an idle close of its own (10 minutes, swept each minute), beside `HandleStore`'s kept in-memory databases, which have no idle close yet. The two hold different things: a file's holder, beside which each session opens its own connection and runs at once, and an in-memory database lent to one request at a time | Make it the one keeper in step 6, not a second: the in-memory databases join `KeptFiles`' idle close and sweep (one class, one sweep, one cap over both, each kind holding what it holds), so no second mechanism stays once step 6 is done (the one-edition goal: a step is done when the old mechanism is gone). Until then, record it as the keeper's first half. The downside: until step 6's in-memory half lands there are two idle closes in the code, one of them none **Asked 2026-12-13 what is right setting the rule aside:** one keeper still, on the merits: both keep an expensive thing open, share it, close it when idle, cap it and stop their waits with the run, and one DuckDB engine could attach the files and the in-memory databases alike (D12's spike, not ruled). The answer also said that with D13's reads sharing both would hold a holder and a connection a request; that sharing was dropped since (D13), so the two still hold different things. **Ruled 2026-12-13:** "3 - okay" (section 3), to "one keeper for files and in-memory databases"; how, with D12's close and cap, goes to the design for kept and pooled databases. Until it is built, `KeptFiles` closes an idle file after a fixed 10 minutes (a constant, not a setting) and caps nothing |
| D36 | follow-up B (as built; the round 10 audit of #276, must-fix 2a) | Where no connection declares a timeout, and the execution context's own: Pure bounds each statement by the context's timeout, else the connection's, else 3600 (`relationalMappingExecution.pure:484-489`; the property's doc, "Defaults to 3600"); legend-engine's Java plan executor applies none where the connection declares none; lite applies none and reads no context's (register row `query-timeout-default-and-outside-a-server`, ruled since) | **Pure's way**, as the upstream-fidelity tenet asks where legend-engine departs from Pure: the context's timeout where a door receives one (legend-engine's door does, `BaseExecutionContext.queryTimeOutInSeconds`), in place of the connections', as Pure takes it; else the connection's; else 3600. In the server it changes nothing unless `--run-deadline` is set above 3600 (600 by default); outside a server every run gains an hour's bound, read as B's are. The other way: none, as legend-engine's Java executor (what its server runs today), recorded as a difference from Pure **Revised 2026-12-13, at the user's "what's the right thing to do clean sheet":** a run's bound comes from who knows it: the server's deadline, a client's shorter one (the context's timeout where a door receives one, legend-engine's door), a connection's declared one; no default made up below them, so no 3600, a difference from Pure recorded as a register row the user rules. In the server it changes nothing. **Ruled 2026-12-13:** "4 - okay" (section 3), to "honour the client's limit, with no 1-hour default" (the client's limit "can only shorten the time allowed"); the register row ruled; reading the context's timeout at legend-engine's door is owed, a follow-up |
| D37 | follow-up B (as built; the round 10 audit of #276, must-fix 2b) | Outside a server (a test, the library's door) a statement in flight is not stopped at the bound: the run's control has no timer, so it reads the clock between rows and before each statement, where legend-engine's driver timeout cancels the statement on every host | **A timer for every bounded control:** one daemon scheduler, made the first time a run outside a server is bounded, stops the run at its bound as the server's timer does, its statement cancelled; so "the run stopped at ... the connection's timeout" holds on every door. Its cost: one thread for the process (a registered static), none until a run is bounded. The other way: accept it, recorded in the pending row **Revised 2026-12-13, at the user's "Do we care about outside the server?":** outside a server is the test runner and a library caller; the test runner's time is bounded by its own harness, and no one embeds lite yet. So no timer: the limit outside a server (a declared timeout read between rows, a statement in flight not cut) is recorded, and revisited when lite is embedded. **Ruled 2026-12-13:** "5 - okay, I think this is a server/harness concern - what do you think?" (section 3), to "no timer; write the limitation down instead"; the register row ruled. Round 11's nit 3 (a test body's session opened before its run is bounded), found after that answer, is written in the same row as a further limit and was told to the user the same day; it is not part of what was ruled |
| D38 | none (found 2026-12-13 building B; not the serving path's) | An inline connection in a runtime that names no store is rebuilt without its row mappers (`core/src/main/java/com/legend/model/FromProtocol.java`, the inline-store rebuild): a defect that was there before #276, which #276 leaves as it was (the timeout is carried) | A PR of its own, with a test, after #276; not in this one. **Ruled 2026-12-13:** "6 - okay" (section 3) |
| D39 | before pooling's design (the user's "Do we have a real plan on server connection pooling?", 2026-12-13) | Connections to a database server (PostgreSQL and the rest) are opened and closed a request (`HOMEWORK.md` 26: about 4 round trips to open, 6 with TLS, against 1 on one open). Pool them with HikariCP or with a small pool of lite's own following #217's rules; the user asked "should we test hikari vs hand rolled? Should we just standardize on hikari for EVERYTHING and delete all of our stuff? Is hikari self contained or brings it bunch more baggage and reflection and stuff" | **A spike first, on what goes wrong, not on speed** (a pool's own cost is microseconds against a round trip's milliseconds): the database restarted, a connection killed by the server, the network dropped, a full pool while a request's deadline passes, a connection given back with a setting changed or a transaction open, and 13 databases' threads and connections; the same probe on both. HikariCP 7.1.0 read 2026-12-13: one jar of 173 KB, Java 11, one required dependency (`slf4j-api`, today walled in the Jetty module); its proxies made when it is built; reflection at setup (properties set by name, the driver loaded by name, its config copied, a JDK proxy for a closed connection), JMX and JNDI optional; a housekeeping thread a pool, which pools may share. Not for everything: it pools interchangeable connections to a server, and retires each after 30 minutes by default, while a kept in-memory database lives in its connection and a kept DuckDB file switches between read-only and read-write; those stay lite's. The answer's lean, not ruled: if it passes, HikariCP for server databases behind the dependency wall, lite's wait over it stopped with the run. A design page before it is built. **Ruled 2026-12-13, the spike:** "7 - okay" (section 3), to "a spike testing HikariCP against a hand-rolled pool on the failure cases above"; which pool, after the spike and in a design of its own |

Ask once, at the step's natural checkpoint, every open decision of that step together, each with its reason
(`AGENTS.md`, "Asking the user"). Escalate unmerged: any test whose answer moves, any new difference from upstream, a
pin of `OneEqualityLedgerTest` or `OneSeamLedgerTest` rising, a known red.

## 10. How to work

- **Your branch:** start from `origin/main`. Steps A and B are separate PRs: A is code (tier 2, `core/`), B is the
  design (tier 2, `docs/designs/`), which landed on the user's word (their sign-off, 2026-12-12).
- **The loop** (`AGENTS.md`, "The dev loop"): focused targets here, everything else in a draft PR's CI (about 10
  minutes); never push while its CI runs; labels one run at a time; an independent audit per PR from
  `tools/ci/AUDIT_BRIEF.md`, at an effort proportional to the change and at most the tier's (xhigh), started when the
  code is final, its record line
  (`independent-audit sha=<40 hex> tier=2 effort=<effort> verdict=<pass|fail> design=docs/designs/2026-12-11-serving-path.md`)
  the first line of a PR comment; merge only when the merge flow's conditions hold, or leave it to the user if your
  account cannot.
- **Focused targets:** `//core:core_tests_server`; `//core:arrow_scorecard_test`, `//core:arrow_scorecard_heap_test`,
  `//core:arrow_scorecard_timing_test` (manual, run alone); `//tools/deps/...`; `//core:guardrails`, `//core:census`,
  `//gates:perf`, `//tools/guards/...`, `//tools/ci/...`; one corpus test `bazel run //spec:corpus_one -- duckdb <fqn>`.
  The review's reference run, 24 of 24 green on PR #165's head: `bazel test --keep_going --jobs=3 --local_test_jobs=2
  //tools/ci/... //tools/guards/... //core:guardrails //core:census //gates:perf //core:core_tests_server
  //core:core_tests_exec`.
- **Tools:** `javap` is `$(bazel info output_base)/external/rules_java++toolchains+remotejdk25_linux/bin/javap`; the
  pinned driver jars are under `$(bazel info output_base)/external/+product_jars+<name>/jar/`. One Bazel at a time;
  long runs in the background; a heavy test `Killed`: rerun alone with `--jobs=3 --local_test_jobs=2`. Fetching a new
  jar needs Maven Central (`repo1.maven.org`) allowed by your environment's network. A scratch program run with plain
  `java`: unset `JAVA_TOOL_OPTIONS` first, and pass `--enable-native-access=ALL-UNNAMED` with DuckDB's driver.
- **A spike** is a scratch program or a local diff, run, recorded in `HOMEWORK.md` with its program in `probes/`, and
  never committed to the product. Run it before its step's code, not after.

## 11. Progress

| Step | PR | State | Date |
|---|---|---|---|
| Design and plan, first draft | (branch `claude/sweet-mendel-0cnjcc`) | superseded by the second draft | 2026-12-12 |
| A. The speed row reported, not gated | #252 | **merged** as `c4513ae8df`, on the user's word (CI green; the audit passed, two rounds, no must-fix) | 2026-12-12 |
| B. Design and plan, second draft | #255 | **merged** as `c102f31eda`, on the user's sign-off (2026-12-12); its audit's first round failed on the text (two must-fix, fixed), its second passed (four should-fix, fixed), and its third, which the user allowed, passed on the signed-off head (three should-fix: one fixed there, two left for the baseline's PR, each in a file whose change no audit carries across) | 2026-12-12 |
| The baseline: every measure beside its floor, and the targets proposed (the user's question, section 3) | #261 | **merged** as `100ee17cca`, on the user's word ("Agree with table", 2026-12-12: D24, D19; CI green; its audit passed, medium, three should-fix and five nits, fixed): `HOMEWORK.md` 13, the probe and its five runs, section 6's last table; with it #255's third round's leftovers (the ruling's amendment in the sign-off line's form, the design's sentence on the open decisions, the HTTP/2 probe renamed `Http2Spike`) | 2026-12-12 |
| The concurrency row reported, not gated (D19) | #267 | **merged** as `5bfcc71919` (a PR of its own, as step A's; CI green; its audit passed, two rounds, no must-fix): the pin and its tolerance out with a dated note, the row still measured and printed; `ServerOverlapTest` asks that requests overlap without a clock, on every PR (the server's dispatch; a query path run one at a time shows only in the reported number until step 8's rows). | 2026-12-12 |
| 0. The routes on core's contract | #266 | **merged** as `98570429ad` (D2: its own PR; CI green; its audit's second round passed, xhigh, no must-fix, its one should-fix and its nits taken into #270). Its audit's first round (xhigh) found the refactor sound in every run and failed it on one question that is the user's: whether the transport's call into the server counts on the one-seam scoreboard (the pins are unmoved because the server hands itself over as a method reference, which the scoreboard does not follow; written as a class the call counts as one more into the `Routes` hook from outside its place). Put to them and ruled ("1 - option a", section 3; D25): the server hands its transport a class, the scoreboard reads the transport's call and names it as the door's entry (`DOOR_ENTRIES`), and no pin moved. The audit's other findings are fixed. It moves no row of the baseline: the card's timing rows before and after are in the PR | 2026-12-12 |
| The server choice revalidated (the user's question, section 3) | #269 | four servers under the same checks, each limit set with classes the server ships (`HOMEWORK.md` 14, `probes/Bake.java`, `servers/`): Jetty passes every check but the client that leaves, which none of the four passes, on 5 jars; Undertow is the nearest, on 11; Tomcat (2 jars) has no wait that holds no thread and no bound on a body; Helidon never cuts a stalled reader and its virtual threads are held by native calls. Reported to the user, who answered "Jetty yes" (D26). **Merged** as `4a6f8c6039` (CI green; its audit passed, two rounds, no must-fix) | 2026-12-12 |
| 1 and 2. The wall, and Jetty | #270, now in #276 (2026-12-13) | built (stopped for the revalidation, gone on at the user's "Jetty yes"). The module `//core:jetty_transport` is the only code naming Jetty or slf4j; the core names no transport (`JdkHttpTransport`, `WriteStall` and every `com.sun.net.httpserver` import gone); the limits each a setting with a test (`TransportLimitsTest`); the jars wall in `tools/deps`. The server's and the edge's tests, the scorecard and every guard run pass. The one-seam question is ruled (D25: "1 - option a"): the module's `main` and the transport's call of the routes are the door's named entries (`DOOR_ENTRIES`); no pin of the calls moved, and the ways into the door's input fall 5 to 4 (the edge's own `main` is deleted; what starts a server now is a named entry). PR #165's probe on Jetty: `/health` 2 to 5 ms in every scenario (24 s before, with the handlers full); first byte 323 ms; a stalled reader cut and its database let go 20.1 s after it stopped. What a client sees change is accepted ("4 - okay"; `STEP2_WIRE_CHANGES.md`: no status and no body; framing alone). The limits' numbers measured (`HOMEWORK.md` 15: on 4 processors nothing is finished faster with more than 4 inside, and 16 exports at once ended the process) and rebuilt on the user's question ("should it all be configurable based on server size and connection pool config"): each a flag, each default read from the machine, `/health` under no limit. The logging provider is found by its service file (D5: "For logs your pick"). **Its first audit failed** (xhigh, on `8cac3c7033`: `/health` with no thread from six processors up, and D4 unruled; three should-fix, five nits): all fixed in one pass, the queries' default back at `main`'s number. **Its second audit passed** (high, on `b368a86b8d`: no must-fix, two should-fix, five nits; the Markdown among them fixed here, the code in a follow-up PR) and CI is green on that commit. D4 ruled 2026-12-13 (the other routes' limit, the flags, the body's 64 MiB, the stop's 10 s), all but the queries' default, to move with D27's kept DuckDB file (the user, the same day; D4's row); D27, a defect of today's server the measurement found, ruled the same day (a DuckDB file kept open, in step 6) | 2026-12-12 |
| The second audit's code findings; steps 3 and 4's driver homework; step 8a's reading half | #273, now in #276 (2026-12-13) | built and run: the stop's line on standard error (seen under SIGTERM on the built jar), `--stop-wait 0` at half a second, the probes compiling; `HOMEWORK.md` 18 and 19; the inventory, `STEP8A_INVENTORY.md` and `HOMEWORK.md` 20. Its audit (medium) passed, two should-fix and four nits, fixed in one pass: the stderr guard scans every tree of `core/src/main` (32 measured, the ceiling unchanged), the stop's line says "an interrupt sent to their threads" | 2026-12-12 |
| 3. A deadline and a cancel | #274, now in #276 (2026-12-13) | homework run for five drivers (`HOMEWORK.md` 8, 18): each stops within 10 ms of a cancel from a second thread; a cancel alone does not end PostgreSQL's read by cursor; SQLite's own timeout does not stop a statement. Trino and MongoDB not run. **Built** as recommended (step 3's "As built"): a run's control, cancelled by its deadline, by its client leaving and by the server's stop, each shown on a real server and a DuckDB query that would run for minutes. **Its audit failed** (xhigh, on `d9940570ca`: the client-gone thread could die on a kept-alive connection, a ratchet's row, and two departures from the design, now D29 and D30); its fixes are in #276 (the cancels off the transport's threads and sent again, what undoes a run's work sent once it is stopped, the design's one-second bound tested), and #276's audit passed in its second round (medium, at `9cf15f505e`); its third, on the rulings' record, failed on stale text (at `e715ad22b7`), and its fourth passed (medium, at `62650fc44e`). D6 to D9, D21, D29 and D30 ruled 2026-12-13; legend-engine's door and MongoDB are the follow-up before step 6 (D29), both built in #276 (step 6's "Before this step"; D33, D34) | 2026-12-13 |
| 4. Cursors | #275 (MariaDB's), now in #276 (2026-12-13) | MariaDB's built: its connector asks 1,000 rows at a time, every other connector declares 0 with its reason (step 4's "As built"). PostgreSQL's built in #276 (2026-12-13, D10): 1,000 rows a fetch inside a transaction of the read's own (step 4's "As built, its second part"). H2's built in #276 (2026-12-13): lazy execution on every in-memory H2 the platform opens, its limits run first (`HOMEWORK.md` 21; "its third part"); it moves one edge golden answer, put to the user (D32) and ruled 2026-12-13 ("1-3 yes"), the golden regenerated. DuckDB's first try stopped by the pinned driver (`HOMEWORK.md` 17; D28): nothing committed; the driver that raises the failure (2.0.1.0) is no drop-in (35 of exec's tests, one cause: the lambda's arrow). The other databases' homework run (`HOMEWORK.md` 19: SQLite a cursor as it is, MariaDB by a fetch size, PostgreSQL by a fetch size and autocommit off, H2 by a setting of its URL), but Trino's | 2026-12-13 |
| 1 to 4, landed. The transport and its limits, the run's control, the cursors | #298 | cut from #276's audited tree (the server, the transport, exec, the edge and their tests are the same files as #276's at `8bd64d007f`); CI green on Linux. Its own audit (xhigh, at `53e6c0ca3a`) failed on three must-fix: a stop test that asserted the run gone the instant the stop returned (it failed once on Windows in #276's platform run; the test now gives the run the design's bound), the design not yet on `main` (#294 lands first), and the cut into two PRs where the design names four (the user's to rule). Fixed with it: a run that begins after the server's stop is stopped as it begins. Owed: step 4's capped-heap read and the scorecard's memory rows; one `run-platforms` run on the commit that merges | 2026-12-15 |
| 5. Every format streamed | #259, then #262 (the contributor's) | needs step 0 only. PR #259 (draft, 2026-12-12) builds JSON's streaming on both doors from #171's order of work: section 4. Read 2026-12-13 at the user's "let's look at theirs send see, if we like it we wait" (read only, nothing posted): liked, so the step waits on it. Rebuilt as #262 on step 0's contract (#266), 2026-12-14, and moved onto layers 1 to 4 and phases 5 to 7 (#298 to #317), 2026-12-16; #259 closed as superseded. Accepted as built 2026-12-24 (on #262), landed by #623: JSON written as the run produces it on both doors, with the scorecard's JSON rows and both doors' capped heap (`docs/gates/log/2026-12-14-the-serving-path-s-step-5-every-json-answer-written-as-the-run-produces-it.md`); D11 and its departures are put to the user in the PR. Its status since is the 2026-12-14 plan's row 9 | 2026-12-16 |
| 6. Kept databases, "busy" | #276 (its "Before this step", and D27) | MongoDB's statements and legend-engine's door under the run control (D29's follow-up), built 2026-12-13; D33 and D34 put to the user and ruled 2026-12-13 ("1-3 yes"). A DuckDB file kept open (D27) built 2026-12-13, with D4's default for the queries at the processors. A connection's `queryTimeOutInSeconds` bounding the run (the follow-up ruled "1 - B yes") built 2026-12-13. The round 9 audit (high) failed and the round 10 (xhigh) failed: the ratchet line (fixed), the timeout row recording as ruled what the user had not (D36, D37 put to the user), a test body's program not bounded (fixed); their should-fix and nits fixed in #276. D12's and D13's numbers measured against every suite but PCT's others and the server and cloud lanes (`HOMEWORK.md` 27, 2026-12-13): the suites cannot calibrate the idle close or the wait before "busy", a count of kept databases does not bound their memory, and two waits no deadline stopped, for another request's build of a kept database and for its turn on one (both fixed, a test each); the two rows' recommendations revised and put to the user; no log of real use to set them by (the user, "9 - don't have anything yet so can skip"). CI on `b32f22a04f` green. A third audit (round 11, xhigh) on the user's "8 - yes": failed (the system catalog's turn a third wait no deadline stopped; the turn's first fix lost the requests' order; five of the measure's figures misstated), all fixed in #276 (`exec/Turn`, a test each; the figures corrected). Ruled 2026-12-13 (section 3): D12's idle close (10 minutes), D35's one keeper, D36, D37, and D39's spike; not ruled: D12's cap and its `ATTACH` spike, which pool. D13's reads sharing dropped, its "busy" open. #276 frozen on the user's "Yes" (2026-12-13): no new feature in it; a self-check, then a fourth audit; D12, D13's "busy", D35 and D39 decided together in one design page, pooling first, before more of their code. Since asked of the user: the close and cap first, pooling after a design for connections that carry a credential, which lite's product refuses today (`Sessions.openingFor`). **The self-check (2026-12-13):** every number and "ruled" claim in #276's text read against its source, and the guards run; its corrections in the plan, `HOMEWORK.md`, the register and the description, the raw outputs it found in `results/`. One wait no deadline stops found, not fixed (#276 is frozen): a kept file's lease waits on the file's lock while another request opens or closes the file's holder (`KeptFiles`), deferred to the design. **Round 12 (xhigh, the fourth, approved by the "Yes") failed** on `387e727a77`: a stop during the system catalog's first make left it refused to every later run until the process ended (must-fix 1: the make now runs where a stop cannot land, the stop read once it is made, as a kept database is made with no control; a test, shown failing without the fix); the catalog's turn test passed only after another class had made the catalog (must-fix 2: it enters a run; the new test makes a catalog of its own, as its first version passed alone and failed in the package's run, where another class had made the process's catalog first, found by the local run before the push); one figure misstated by the self-check (should-fix) and five nits, fixed. Looked for alongside it: every place a request's run loads into what other requests share (the catalog's make, a kept database's make, a kept database's PER_ACQUISITION loads); the last is step 3's recorded deferral (a kept database stopped in the middle of a load). A fifth round is the user's. The rest of the step not begun | 2026-12-13 |
| 7. The end of an answer | | | |
| 8. The batch seam, DuckDB by C | | 8a's reading half done (`STEP8A_INVENTORY.md`, `HOMEWORK.md` 20; in the follow-up to #270): three large pieces (the decode, the sessions, the tests). Its first spike run, in #276 (`HOMEWORK.md` 25): the pinned library streams, reports a late failure and stops on an interrupt; the read about five times JDBC's speed. Its spike branch not started; the rest waits on D16 | 2026-12-13 |

## 12. Traps already found

- A DuckDB file is opened and closed once a request, and where short queries on it overlap about 1 to 5 in 100 are
  refused with a 500 ("Unique file handle conflict: Cannot attach ... is already attached"): seen at 4 at once, never
  at 1, 2, 8 or 16, on the JDK's server and on Jetty; none with a connection to the file held open (`HOMEWORK.md` 15
  (c); D27). A load test of short queries on today's server will meet it.
- Arrow's Java library loads Jackson with its first schema; without `--add-opens` its import fails; DuckDB JDBC's
  `arrowExportStream` accepts only Arrow's own allocator (it looks the Arrow classes up by name). None of this is used.
- The Arrow C stream read by hand needs every buffer length worked out from the format and checked; the warehouse's
  binding does the layout from DuckDB's own chunk conversion, so step 8 reuses it rather than `Hand.java`.
- The edge's `ARROW_IPC` answer is `Content-Type: application/json` with `x-legend-response-format: FormatNotSet` on
  purpose (upstream's headers). Do not "fix" it.
- The scorecard's timing rows gate on Linux x86-64 only; they follow the machine's cores (step A's log entry); first
  byte has the least room on a small machine, concurrency on GitHub's runner.
- `fetch` cannot read HTTP trailers; an HTTP/1.0 client gets a whole answer; the 64 KiB hold keeps early failures proper
  HTTP errors, and `ArrowWriter`'s flush after each batch would commit a Jetty response without it.
- Jetty's idle timeout counts a computing handler as idle, before its first write and between two, and reports it to
  a failure listener (`HOMEWORK.md` 9): never read that as a client gone. Jetty does not report a client that left
  until something is written (`HOMEWORK.md` 8); Jetty's own threads come out of the same pool as the handlers'.
- Jetty's minimum response rate cannot tell a slow reader from a query that is slow to produce (`HOMEWORK.md` 11): do
  not turn it on, in either form.
- A capped heap does not see a driver's native memory (`HOMEWORK.md` 6). Measure the process.
- A DuckDB streamed result lives on its connection: a statement sent on that connection meanwhile ends it.
- An in-memory DuckDB, SQLite or H2 database has one connection today; the user does not want several readers on one
  (section 3). Do not bring back the 30 s wait or a connection per read, and do not spool an answer (step 6's
  bounded wait answers "busy" by the user's ruling, D13: a different thing).
- The warehouse's binding is not downcalls alone: `AuthenticatedUser` finds its callbacks by name (`HOMEWORK.md` 10).
  It does not move with the binding (D17).
- A statement's door refuses a thread that is not inside a run (`RunScope`, rule 3): the cancel is not a statement and
  must not go through one (D21).
- DuckDB's JNI copy and the C binding's copy are two engines in one process (step 8a).
- `JavaEvalLedgerTest` names server files one by one; the closure tests name jars one by one; `ServiceLoaderSitesTest`
  pins every site: every add or remove there is a dated note, and a list that grows is the user's word.
- The product opens no credentialed connection: nothing here may assume a cloud database on the path, and a pool's key
  must carry the identity the day one is.

## 13. Starting a session on this plan

What to tell a fresh session, from any account (the user pastes it), once the design is signed off:

```text
You're picking up "the serving path" in neems2/legend-lite: making lite's server carry query answers fast and safely.
In short: the server's routes on a contract of core's own, Jetty's core as the one HTTP transport behind a dependency
wall, every run with a deadline and a cancel, every answer read as a cursor and streamed in every format, kept
databases bounded with a "busy" answer, an end-of-answer status, and DuckDB read through its C library (the
warehouse's binding) with no JDBC and no reflection.

Read AGENTS.md first, as always, then:
1. docs/records/serving-path-2026-12-11/PLAN.md: start here, and read it whole before doing anything.
2. docs/designs/2026-12-11-serving-path.md: the design, one page.
3. docs/records/serving-path-2026-12-11/HOMEWORK.md and probes/: the measurements behind it.

Then take the next step in the plan's progress table (section 11), as its brief in section 8 says: its spikes first,
a draft PR, CI and the independent audit as AGENTS.md says. Bring me that step's open decisions (section 9) together,
each with your recommendation, at its checkpoint. Don't post on issues or on other people's PRs, and don't push to
main, without my word. Keep the progress table up to date as PRs land.
```
