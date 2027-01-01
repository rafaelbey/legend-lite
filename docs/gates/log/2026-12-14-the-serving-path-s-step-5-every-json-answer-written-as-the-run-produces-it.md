# 2026-12-14 — The serving path's step 5: every JSON answer of a query written as the run produces it

**The one-seam goal (the old measure, as `OneSeamLedgerTest` pins it): hooks 21 -> target 4; call sites 90 -> target 4;
both unchanged by this change (main's since its serving-path layers; 22 and 93 where this change was first cut, at
db3e5b69c7). The equality ledger (`OneEqualityLedgerTest`): 13,836 lines, main's at da3dedab13, unchanged by this change
(13,857 until main's shrinks of 2026-12-22 and 2026-12-23).** `OneSeamScoreboardTest` is unchanged by it too, at main's
numbers: the ruled seams 158, raw 309, method level 306; the calls into `LegendHttpServer$Routes` 3 and into
`ResultSink` 38.

**Two behaviour changes, both for JSON, each by a ruling it applies (under "Known" below):** a JSON answer that fails
after its first 64 KiB is cut short with no terminal chunk, where it was answered as its refusal (decision 4); and a
JSON answer from a kept (in-memory) database holds that database while its client reads, as an Arrow answer has since
P0. No test's expected answer moved.

The serving path's design of record, `docs/designs/2026-12-14-serving-path-end-to-end.md` (signed off by the owner
2026-12-15), which keeps every ruling of the first design, `docs/designs/2026-12-11-serving-path.md` (signed off
2026-12-12), and puts "JSON, TDS JSON and CSV streamed, and their endings" beside its phases; its plan and status board
`docs/records/serving-path-2026-12-14/PLAN.md`, row 9 (the first plan, `docs/records/serving-path-2026-12-11/PLAN.md`,
holds step 5's brief and the rulings). Step 5, built by the contributor on step 0 as the owner landed it (#266), from
main db3e5b69c7, and moved onto main 719158d702 (2026-12-16: the owner's layers 1 to 4 and phases 5 to 7, #298 to #317;
"The merge of main" below). Step 7's JSON half, JSON's ending, is not built here: the plan's "Beside the phases" names
the endings with the streaming, after PR #259 (now this one), and this pull request leaves the ending to one after it
(PROPOSED). **PROPOSED, awaiting the owner's ruling.** It reworks #259 (#171's step 1, built on #171's order of work and
today's server, closed as superseded), with the findings of an independent audit and a review that read the work as the
owner would, and of the audit's second and third rounds (2026-12-15, 2026-12-16). A first cut of this pull request
carried its own step 0 too (an offer of both steps in one); the owner's step 0 landed first, so that commit is gone and
step 5 stands on the owner's contract (`Exchange`, `Transport`) alone.

## What changed

- **lite's `query/run` in JSON** is written by `result.TypedRowsWriter` as the run makes it: the frame when the columns
  are announced, each batch's rows as the batch arrives, the closing brackets at the end, through the server's streamed
  response (the 64 KiB held, then the stream, step 0's `Exchange#stream`). The Decimal spelling moved from the route
  into the writer. The route's tree of every cell, `LiteV1Planning.Answered`, is gone; its receiver is
  `LiteV1Planning.TypedRows`, beside `ShapedArrow`. A run that returns without telling its end is refused by name, as
  the tree refused it ("the run ended without telling its answer's rows").
- **legend-engine's `execute` in JSON** is written to the response by its writer (`edge.PureV1Writer` through
  `EngineAnswers`), no longer into a string answered once the run ended.
- **A whole answer** (HTTP/1.0, the in-process hosts, the browser's edge, the tests) is the same writer into
  `LiteV1Api.Buffered`, which keeps a text body as its text (`Response.openText`). The server's streamed response
  flushes the text writer it hands out before the body ends.
- **What still holds a value whole, by its nature or out of scope:** on legend-engine's door, a print at the end of a
  query (one text, by the print rule) and a folded constant; the test-data routes' one text (`TestDataRoutes`) and a
  host's answer from rows it hands in (`HostAnswers`). No door serves CSV today, and `CsvWriter` already streams:
  whether a door gains a CSV route is D11, put to the owner below (the plan recommends not now; not ruled).
- **Lite's API spec** (`docs/records/lite-api-v1-2026-11-17.md`, section 4) gains one sentence: over HTTP/1.1 a run
  that fails after its answer's first 64 KiB is cut short, in either format; an HTTP/1.0 client's answer is whole.
- **The timing card** (`ArrowScorecardTimingTest`, the nightly's) gains `json.first_byte_x100`, the row the plan's
  table of targets gives this step ("a JSON row beside Arrow's", D24), measured last so the Arrow rows run as before.

## The proof

- **The streamed answer is the whole answer:** `StreamedResponseTest` (the real `query/run` function, its run scripted:
  small with its length, large chunked, a failure while held is the refusal and after is a cut, HTTP/1.0 held whole, an
  unended run refused in process, over HTTP/1.1 and 1.0, and cut past 64 KiB; a text body the route never flushed
  arrives whole); `StreamedJsonTest` (both doors over a DuckDB relation, over HTTP/1.1 and 1.0: lite's byte for byte,
  legend-engine's whole body byte for byte with each run's id masked); `TypedRowsWriterTest` (the writer's text is the
  old tree's for every cell kind, shape and batch size). Step 0's `ServerWireTest` pins lite's JSON answers under
  64 KiB as before: held, they still go with their length. Since the audit's second round (its should-fix 2),
  `StreamedJsonTest` also asks legend-engine's `execute` whose run fails, through the route's own function with its
  run scripted on the query's plan: failing while its answer is held (two batches written, of 256 rows and 44), it is
  answered over HTTP/1.1 as the route's refusal in process, whole with its length; failing past the held bytes, it is
  cut short.
- **The scorecard's JSON rows** (`//core:arrow_scorecard_test`, every PR; PROPOSED, awaiting the owner's word): lite's
  `query/run` in JSON over the card's 1,000,000 rows, measured as the Arrow rows are, an allocation count's 10%
  tolerance, pinned at the values GitHub's Linux x86_64 runner read. First pinned on main db3e5b69c7 (the first cut's
  CI, run 48988056574); moved down with the merge of main (2026-12-16; the head's CI, run 49922419227, shard-08),
  since phase 6's read through DuckDB's C library allocates less under JSON as under Arrow:

  | Row | Before the merge: Linux (CI), macOS (three runs) | Merged: Linux (CI), macOS | Pin | Gate |
  |---|---|---|---|---|
  | `json.alloc_bytes_per_row` | 1,549; 1,525 each time | 1,078; 1,054 | 1,078 | <= 1,185 |
  | `json.alloc_x100_per_answer_byte` | 2,213; 2,179 each time | 1,541; 1,506 | 1,541 | <= 1,695 |

  Before the merge the Arrow rows read the same on both platforms (1,397 and 2,570), so the JSON rows' 1.6% was the
  platform's; merged, Arrow reads 76 and 139 on both, and JSON 2.3% more on Linux. The pin follows the runner that
  judges. The answer built whole before the change measured about 21% more a byte (the spike's R3). **What the row
  catches:** a planted eight more copies of the answer read 2,981 on macOS and 3,015 on Linux before the merge, and
  2,308 and 2,342 merged, each past its limit (`theJsonRowBitesAPlantedCopy`). A copy costs about 100 a hundred answer
  bytes, so one or two transient copies pass this row, as they pass Arrow's; a copy held whole is the capped heap's to
  catch.
- **JSON's first byte, a timing row** (`//core:arrow_scorecard_timing_test`, the nightly's, gated on Linux x86_64
  alone; must-fix 1 of the audit's second round; PROPOSED): `json.first_byte_x100`, the first byte's share of the same
  query's request in JSON, pinned at the plan's target for step 5, 10 (platform-bound, 15%: gated at 12). macOS
  arm64 read 2, 2 and 1 in three runs before the merge (Arrow's row 2 each time), and 3 on the merged tree (Arrow's 11
  and 12). **Linux x86_64 is unproven:** the card runs in the nightly and on the `run-heavy` label, which a contributor
  cannot put on the owner's repository, so the nightly's first run after a merge reads it. Arrow's row is no longer
  pinned at 10: since the serving path's phase 6 it is at 25, by the owner's ruling of 2026-12-15 (Linux read 25, 25
  and 25), so JSON's 10 is the plan's target for step 5, not Arrow's pin. Scaled by Arrow's 25 on Linux, JSON's row
  should read about 6 to 9 there (an estimate, unproven). Read over 12 by the nightly, the row is red there, and its pin
  goes to the owner: a pin rises only on the owner's word.
- **The baseline's rows, before and after** (the plan, section 6's last table; the probe
  `docs/records/serving-path-2026-12-11/probes/ServingBaselineProbeTest.java`, its section E with the Arrow request it
  divides by, section A's first row, run alone; three runs on each commit on the same macOS arm64 machine, one after
  another; the machine was busy, an Arrow request reading 0.65 to 1.63 s here against 0.86 to 0.93 s in the baseline's
  container, so the times are a spread, not a measurement):

  | Row (target, D24) | Before (main db3e5b69c7) | After (this pull request) |
  |---|---|---|
  | A JSON request's time (none proposed; reported) | 2.52, 0.85 and 2.40 s | 1.70, 1.60 and 0.83 s |
  | ... over the Arrow request's in the same run, times 100 | 154, 130 and 187 | 106, 115 and 71 |
  | The first byte's share of a JSON request (10% or less) | 98% each run | 2% each run |
  | ... its first byte | 2,486, 834 and 2,360 ms | 35, 37 and 18 ms |
  | The answer | 70,001,216 bytes | the same |

  No row moved the wrong way. The probe's other rows are other steps' (the plan, section 6).
- **The capped heap** (`//core:arrow_scorecard_heap_test`, every PR, a 256 MB Java heap; PROPOSED, no pin of its own):
  the same 10,000,000 rows through the server over a socket, both doors in JSON beside the Arrow row: lite's JSON,
  730,010,216 bytes, whole; legend-engine's JSON, 870,010,701 bytes, whole; Arrow, 553,656,128 bytes, whole, on Linux
  in CI (71.3 s, three cases) and on macOS (29.1 s). With legend-engine's `execute` planted back to building its answer
  whole, its case fails (the server out of heap, the read timing out after two minutes; run twice on macOS). It
  proves the Java heap alone: a driver's native memory is step 4's (the plan, section 7).
- **legend-engine's heap case is the edge's test** (`EngineJsonHeapTest`, `core/edge_tests.bzl`): it mounts the
  edge's module. So the one heap target now runs the edge's tests library and is tagged `edge_test`, which takes it,
  with lite's two product cases, out of the closure that proves a product test target reaches no edge
  (`//tools/deps:edge_separation_closure_test`); lite's cases still compile in the product's tests library without the
  edge. One target keeps the PR's shard maps as they are; a second target, tagged `edge_test`, keeps the wall whole and
  needs the four shard maps repacked. Put to the owner below.

## The merge of main (2026-12-16)

Main 719158d702 merged into this branch (the contributor's choice, 2026-12-16: one audit, its third round, over the
fixes and the merge together). What it took, beyond the conflicts' text:

- **The response's new contract** (`LiteV1Api.Response#control` and `#sent`, the run's control and step 7's "has any of
  the body gone"): `Buffered` keeps step 5's text body and takes main's control; the server's `Streamed` keeps step 5's
  text writer and takes main's `sent`.
- **legend-engine's request read by `EngineRequest`** (main's), inside step 5's streamed `execute`.
- **The one batch** (phase 5): `ResultSink#columns` takes the batch's units, so `TypedRowsWriter` and `TypedRows` take
  them (and ignore them: JSON spells a cell by its column's Pure type); the tests that told rows one at a time hand
  batches (`Batch.of`), as main's do.
- **Step 7's Arrow ending** kept whole in `query/run` beside the JSON receiver: the route answers `written` for either
  format once the run ends, and an Arrow run that failed after its stream began says so at its end, as on main.
- **A server built by `Served`** in the tests (main's: the core names no transport).
- **HTTP/1.0's held answer** (`LegendHttpServer.HeldWhole`, main's since layer 1) now hands out the held text's own
  writer. Without it, a text body the route never flushed reached an HTTP/1.0 client empty: shown by
  `StreamedResponseTest.aTextBodyIsFlushedBeforeItEnds`, widened to HTTP/1.0, failing before the fix (0 of 10
  characters) and passing after it. lite's and legend-engine's JSON routes flush their writer, so neither answer was
  wrong; the gap was the contract's.
- **The JSON allocation pins moved down** (phase 6, DuckDB through its C library, cut the read's allocation under JSON
  as under Arrow): macOS arm64 read 1,054 and 1,506, from 1,525 and 2,179. Left at the old pins, a planted eight copies
  of the answer (2,308) no longer passed the limit, so the card failed. Linux x86_64 then read 1,078 and 1,541 on the
  merged head's CI (run 49922419227, shard-08), and the pins moved to them, as the first pins were set (after the
  audit's third round, its should-fix 2).
- **The guard rows:** main renamed P0's `LiteV1Planning.writer` (Arrow's) to `LiteV1Planning.opened` (step 7), so
  `TypedRows.writer`, which rode that key, has a row of its own again.

**Merged again (2026-12-20), main bea07f212e:** a clean merge, no conflict, main's 486 commits since 719158d702. Nothing
of the streaming changed on main in between (its server and result packages are as they were), and the three ledgers'
files are byte for byte what they were, so the numbers at the top stand. The merge brings TeaVM's heap at 3 GB (#342),
which the red CI below ran out of at 2 GB.

**Merged a third time (2026-12-23), main da3dedab13:** main's 481 commits since bea07f212e, one conflict, in
`docs/GATES.md` (main rewrote the `stress` row beside the `perf` row this change extends; both kept). What it changes
here: DuckDB 2.0.1 (#405), under the JSON rows' readings; Commons Pool in `exec` (#412), which raises lite's wait before
a 503 `busy` to 30 s by default and runs a product's write again when another's clashed with it. The response is opened
once, before a run's first statement, and a write's answer is held until its commit (`ProgramRunner`), so a run again
tells the response nothing twice.

**A client whose connection fails is its run's stop, not a defect** (2026-12-23, from an extra review of the code at the
contributor's ask and a probe of its finding). A client that stopped reading, cut by `--write-stall`, ended its run as
an internal error with a stack trace on the server's stderr, on both doors: only the transport's watch told a run's
control that its client was gone, and it does not see a stall. On main (de5cdb9d33) the same probe finds it for an Arrow
answer and for no JSON answer, on either door: main sends a JSON body once the route has answered, so this change had
brought it there. `LegendHttpServer.Body` now stops the run where a write of the body fails, for either format: its
reason is the client gone, and its open statements are cancelled (`RunControl.stop`). The first form of the fix
(ae2c1dec63) only marked the run, and the transport's own stop, which sends the cancels, does nothing after a mark.
`StreamedJsonTest.aFailedWriteOfTheAnswerIsTheClientGone` failed before each part (500, `internal`; no cancel) and
passes with both (499, `gone`; one cancel). On sockets, a stalled client left a stack trace in each of three cases
before (JSON on each door, Arrow on lite's) and in none after.

**The second look at the third merge and that fix** (Opus, medium, on b2a26a902c, 2026-12-23): pass, no must-fix, one
should-fix, fixed in d53c94068d. A route writes some of an answer once its run has returned (legend-engine's print of a
relation, the end of its Arrow frame, the status of lite's Arrow), and a write that failed there was still an internal
error: only `PlanRunner.stream` asked the run's control why. The print's case was this change's; the two Arrow ends were
main's. The routes' three catches now ask it too, through the response they write to (`LiteV1Api.Response.unwritten`).
The body throwing the stop itself was tried first and dropped: a route that cleans up on a failed write, as
`TransportLimitsTest`'s does, no longer saw one. The test asks every streamed answer of both doors, cut at its first
byte, inside it and at its last: 5 of its 15 cases failed before, none after.

## The guard files (PROPOSED, awaiting the owner's word, each with its dated note)

- `JavaEvalLedgerTest`: `result/TypedRowsWriter.java` listed.
- `CodeShapeGuardrailTest`'s mutable fields: `TypedRowsWriter.columns`; `LiteV1Api.opened` in for P0's
  `LiteV1Api.contentType` and `LiteV1Api.headers`; `LiteV1Planning.writer` (`TypedRows.writer`: it rode P0's entry
  for `ShapedArrow.writer` until main renamed that one `LiteV1Planning.opened`), `LiteV1Planning.ended` and
  `LegendHttpServer.text`.
- `ArrowScorecardTest.PINS`: the two JSON rows, with their tolerances; and, since the audit's second round,
  `json.first_byte_x100` in `PINS`, `TOLERANCE_PERCENT`, `PLATFORM_BOUND` and `TIMED`, pinned at the plan's target
  before any Linux reading, as Arrow's was.
- `core/BUILD.bazel`: the heap target's tag and library (above).
- `OneSeamScoreboardTest`: unchanged. It stays at main's 38 calls into `ResultSink` (42 at db3e5b69c7) because
  `TypedRows` holds its writer as the concrete `TypedRowsWriter`, as `ShapedArrow` holds `ArrowWriter` on main (a first
  cut of #259 with one receiver for both formats read 3 more). The scoreboard counts `ResultSink` as a layer, so the
  pattern changes no ruled seam.

## Departures from the design and plan, for the owner

Checked against the design of record (2026-12-14), which keeps the first design's step 5, so the list is the same.

1. **`TypedRowsWriter`, not "the writers that exist" (`JsonRowsWriter`, the plan's step 5 brief).** `JsonRowsWriter`
   writes an array of row objects; lite's API answers `{shape, columns, rows}`, a Decimal as its text and a graph
   fetch's object as a text cell. Writing `query/run` with it would change its answer's bytes, which the design's "byte
   for byte the whole answer" forbids. Once ruled, the plan's brief is amended to match.
2. **No CSV route** (D11, the design's step 5 names CSV among the formats that stream): `CsvWriter` streams already, and
   no door serves CSV; a door's new format is the owner's call.
3. **legend-engine's door has no allocation row of its own**, only its capped-heap case: the design asks the capped
   heap for JSON, each door, and the card's allocation rows are lite's query.
4. **The heap target's tag** (above).

## Known, by the rulings it applies

- **A JSON answer that fails after its first 64 KiB is cut short** with no terminal chunk, as an Arrow answer has been
  since P0 (decision 4, accepted by the owner 2026-12-09: "An explicit end-of-answer status on lite's own API comes
  later (#171). legend-engine's door keeps the cut, to match its format."). Before, the JSON was built whole, so such a
  failure was answered as its refusal. The end-of-answer status is the design's step 7.
- **A kept (in-memory) database is held while a JSON answer's client reads,** as for Arrow since P0. The owner's word of
  2026-12-11 on #165: the 30 s wait stays dropped, and a connection per read for in-memory databases "isn't planned for
  now". The server asks a request's run control whatever its format (`LegendHttpServer.LiteHandler`), so a JSON answer
  is bounded as an Arrow answer is: a client that stops reading is cut by the transport's stall (20 s by default, V6),
  and a reader that is slow but never stops by the run's deadline, which runs to the answer's last byte (D6, 600 s by
  default). Not measured for JSON here. **What another client sees meanwhile:** at lite's door a request for the same
  database waits `--busy-wait` (30 s by default since #412; 1 s until then) and is then refused, a 503 of kind `busy`
  (D13, main's); so is one for a server database whose pool is wholly lent. At legend-engine's door it waits its turn
  instead. Before this change a JSON answer held its database only for the run, its text built whole before any of it
  was sent.

## Known, not from this change

- **A test JVM that does not exit, on this macOS machine.** One run in three of the timing card and of the probe
  printed its results, passed, and reached the runner's last line before `System.exit`, then did not exit before
  Bazel's timeout. Main (db3e5b69c7) did the same, one run in three of each, and the audit's second round saw it with
  `//core:guardrails`, which starts no server. Not seen on CI. Not investigated here.
- **The heap target builds two 10,000,000-row databases in one run** (one a class). Its time on the nightly's macOS,
  Windows and Linux arm64 runs of `//gates:perf` is unmeasured; Linux x86_64 in CI took 71.3 s, macOS here 29.1 s.

## Questions for the owner (each PROPOSED until ruled)

1. Accept step 5 as built: `TypedRowsWriter` (departure 1), no CSV route now (D11), no allocation row for
   legend-engine's door?
2. The heap target: one target tagged `edge_test` (as built), or a second target and the shard maps repacked?
3. The API spec's sentence on the cut: keep it, or leave the spec to step 7?
4. The guard rows and pins above, as listed, `json.first_byte_x100` among them (pinned at the plan's target with no
   Linux reading yet).

## What ran

- **The first cut's head** (6b56500491, steps 0 and 5 on main df616950b0): CI green (run 48988056574, 53 passed, 7
  skipped: the audit's status on a fork's PR, the platform and heavy jobs); an independent audit at xhigh (fail: two
  must-fix, on carrying step 0 in the same PR and on D11, both answered by this cut) and the owner's-eye review, whose
  findings this cut fixes.
- **This cut** (step 5 alone on main db3e5b69c7), macOS arm64: `//tools/ci/...`, `//tools/guards/...`,
  `//tools/deps/...`, `//core:guardrails`, `//compatibility/test-runner:guardrails`, `//test-runner:guardrails`,
  `//core:census`, `//gates:perf`, `//core:core_tests_server`, `//core:core_tests_exec`, `//core:core_tests_root`,
  `//core:core_edge_tests`, `//compatibility/test-runner:tests`, `//wasm:engine_routes_test`,
  `//engine-client:lite_api_server_test`, `//wasm:planner`, `//wasm:engine_planner`: 49 passed, 2 skipped as
  incompatible with macOS (`//tools/guards:classpath_test`, `//tools/guards:markdown_inputs_test`); the scorecard's
  JSON rows 1,525 and 2,179, its Arrow rows 1,397 and 2,570; `tools/guards/shrink_only.py --worktree` passed (51 pins
  in 24 files).
- **CI on this cut:** green on ae026d2afe (run 49439020844: 53 passed, 7 skipped, the perf shards among the passed,
  so the JSON pins hold on Linux at 1,549 and 2,213) and on 21cb438b79, three lines of text after it (run 49444131787:
  53 passed, 7 skipped).
- **The audit's second round** (xhigh, on 21cb438b79): fail, one must-fix (the JSON first-byte row and the baseline's
  rows before and after) and two should-fix, posted on the pull request. Its fixes (0eedcc9971), macOS arm64:
  `StreamedJsonTest` 3 of 3, the new case among them; `//core:arrow_scorecard_test` (JSON 1,525 and 2,179, Arrow 1,397
  and 2,570); the timing card three times on the branch (JSON's first byte 2, 2 and 1) and three on main (Arrow's 2, 2
  and 3); the probe as above; `tools/guards/shrink_only.py --worktree` passed (51 pins in 24 files).
- **The merge of main** (2026-12-16, on main 719158d702), macOS arm64: `//core:core_tests` (every package),
  `//core:core_edge_tests`, `//compatibility/test-runner:tests` (the ledgers among them), `//core:guardrails`,
  `//compatibility/test-runner:guardrails`, `//core:census` and `//tools/deps`'s closures, 49 passed; then
  `//tools/ci/...`, `//tools/guards/...`, `//test-runner:guardrails`, `//wasm:engine_routes_test`,
  `//engine-client:lite_api_server_test`, `//wasm:planner` and `//wasm:engine_planner`: 20 passed, 2 skipped as
  incompatible with macOS (`//tools/guards:classpath_test`, `//tools/guards:markdown_inputs_test`);
  `StreamedResponseTest` with HTTP/1.0's text case (failing before `HeldWhole`'s fix, passing after); the PR card (JSON
  1,054 and 1,506, Arrow 76 and 139 against main's Linux pins 81 and 150); the capped heap (Arrow 553,656,159 bytes,
  lite's JSON 730,010,216, legend-engine's JSON 870,010,701, each whole in 256 MB); the timing card (JSON's first byte
  3, Arrow's 12); `tools/guards/shrink_only.py --worktree` passed (57 pins in 26 files).
- **CI on the merged head** (9ab80a2fa1, run 49922419227): red. `generators_corpus_h2` ran out of memory in TeaVM
  (`-Xmx2g`) building `//wasm:engine_planner`, so shards 25 to 27 and 32 never ran; every other job passed, the perf
  shards among them (the JSON rows 1,078 and 1,541 on Linux, the planted copies 2,342, the capped heap 3 of 3). The
  audit's third round measured the program TeaVM compiles at main's size (10,582 classes against main's 10,581; a
  sibling pull request's larger one passed that day) and main's compile at the edge of its heap (1,866 MB live of
  2,048 after a full GC on macOS): not from this change, as far as shown. A rerun of the failed jobs needs admin rights
  on the owner's repository; the next push runs CI afresh.
- **The audit's third round** (xhigh, on 9ab80a2fa1, the whole diff against main): pass, no must-fix; five should-fix
  and five nits, posted on the pull request. Its fixes: the JSON pins at Linux's reading; the first-byte row's premise
  (Arrow's pin is 25 since phase 6); the proof table; what another client sees while a kept database is held; the
  design of record named; the "two batches" wording; the plan's row 9; the spike's README. Should-fix 5, the PROPOSED
  markers, waits on the owner's rulings.
- **The audit's fourth round** (low, on 36c121942b, the third round's fixes alone): pass, no must-fix, posted on the
  pull request. Its one open question, the pins' Linux readings, is answered there from the CI log (1,078, 1,541 and
  2,342).
- **CI on 36c121942b** (run 49939811810): red, by the same failure as on 9ab80a2fa1. `generators_corpus_h2` ran out of
  TeaVM's 2 GB heap; shards 25 to 27 and 32 stopped at "wait for the build stage" and ran no test, on this run as on the
  one before. So the DataCube, UI, browser and `edge_net` tests had not run in CI on this branch with main's layers
  until the run on the second merge.
- **The second merge of main** (2026-12-20, on main bea07f212e), macOS arm64: `//core:core_tests` (every package),
  `//core:core_edge_tests`, `//core:guardrails`, `//core:census`, `//compatibility/test-runner:tests` (the ledgers among
  them) and its guardrails, `//test-runner:guardrails`, `//tools/deps/...`, `//tools/ci/...` (the shard maps among
  them), `//tools/guards/...`, `//wasm:engine_routes_test` and `//engine-client:lite_api_server_test`: 70 passed, 2
  skipped as incompatible with macOS (`//tools/guards:classpath_test`, `//tools/guards:markdown_inputs_test`);
  `//wasm:engine_planner` compiled by TeaVM in its 3 GB; the PR card (JSON 1,053 and 1,504, Arrow 74 and 137; a planted
  eight copies of the JSON answer 2,306, past the limit), so no pin moves; the capped heap 3 of 3; the timing card
  (JSON's first byte 3, Arrow's 13); `tools/guards/shrink_only.py --worktree` passed (61 pins in 27 files).
- **CI on 42d10def44** (run 50653376715, the second merge): green, 56 jobs passed and 6 skipped (the other platforms,
  the cloud databases, the heavy jobs), no flaky retry; shards 25 to 27 and 32 ran for the first time with this change
  on main's layers, and passed.
- **The third merge of main, and the fix after it** (2026-12-23, on main da3dedab13), macOS arm64: `//core:core_tests`
  (every package), `//core:core_edge_tests`, `//core:guardrails`, `//core:census`, `//compatibility/test-runner:tests`
  (the ledgers among them) and its guardrails, `//test-runner:guardrails`, `//tools/deps/...`, `//tools/ci/...`,
  `//tools/guards/...`, `//wasm:engine_routes_test`, `//engine-client:lite_api_server_test`, the PR card and the capped
  heap: 72 passed, 2 skipped as incompatible with macOS, on the merge and again with the fix; the PR card on DuckDB
  2.0.1 (JSON 1,053 and 1,504, Arrow 74 and 137; a planted eight copies of the JSON answer 2,306, past the limit), so no
  pin moves; the capped heap 3 of 3; the timing card, on the merge (JSON's first byte 4, Arrow's 12);
  `tools/guards/shrink_only.py --worktree` passed (61 pins in 27 files).
- **CI on 5a8de926fa** (run 51481143133, the third merge and the first form of the fix): green, 56 jobs passed, no flaky
  retry; the scorecard's PR card and the capped heap passed on Linux x86_64 with DuckDB 2.0.1; skipped: the other
  platforms, the cloud databases, the heavy jobs.
- **The cancels** (the fix's second part), macOS arm64: `//core:core_tests` (every package), `//core:core_edge_tests`,
  `//core:guardrails`, `//core:census`, `//compatibility/test-runner:guardrails`, `//tools/guards/...`, the PR card and
  the capped heap: 44 targets, 42 passed, 2 skipped as incompatible with macOS; the socket probe silent in all six cases
  (a stalled client and 30 connections reset, for each of JSON on both doors and Arrow on lite's);
  `tools/guards/shrink_only.py --worktree` passed.
- **CI on b2a26a902c** (run 51485090314): green, 56 jobs passed, no flaky retry; the PR card and the capped heap passed
  on Linux x86_64; skipped: the other platforms, the cloud databases, the heavy jobs.
- **The second look's fix**, macOS arm64: `//core:core_tests` (every package), `//core:core_edge_tests`,
  `//core:guardrails`, `//core:census`, `//compatibility/test-runner:tests` (the ledgers among them) and its guardrails,
  `//tools/guards/...`, the PR card and the capped heap: 45 targets, 43 passed, 2 skipped as incompatible with macOS;
  the socket probe, a client stalled and 30 connections reset for each of the five streamed answers, left nothing on
  stderr; `tools/guards/shrink_only.py --worktree` passed.
- **Not measured here:** the database lanes, the other platforms (the nightly's); the timing card on Linux x86_64; the
  cancel sent from the run's own thread on any database but DuckDB.
