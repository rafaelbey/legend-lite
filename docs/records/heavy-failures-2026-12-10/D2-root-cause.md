# D2, `//core:seam_benchmark_small_heap`: the root cause (worker D, 2026-12-10)

## 1. Root cause

The benchmark runs every path for one database on **one connection** to one in-memory H2 database. Path 5 ("csv whole
text in one value") is meant to run out of memory under the 256 MB heap: its design record says so
(`docs/gates/log/2026-10-18-the-plan-and-the-result-the-8-measurement-the-seam-s-cost.md`, table 2: "H2 lazy ... 5 the
whole CSV text ... H2 itself out of memory"; "the whole text and the plain-H2 paths are recorded, never asserted"), and
`SeamBenchmark.run` measures it with `mustDrain = false` ("whether it drains is the measurement, never the test"). But
on an out-of-memory error **H2 shuts its own database down**: `org.h2.command.Command` (2.5.252, the build's H2) catches
`ErrorCode.OUT_OF_MEMORY` and calls `database.shutdownImmediately()`. (`Command` also catches an `OutOfMemoryError`
itself and makes it that error code, lines 211-218 and 314-317, where it also shuts the database down itself.)
`Database.shutdownImmediately` sets `closing`, removes the database's name from the engine (a new connection to that
name opens a fresh database), closes the store (`closeFiles()`) and puts `powerOffCount` back to 0, so the connection
already open still answers a statement that touches no stored table (the paths' `bench` is a view over `SYSTEM_RANGE`:
path 1' drained after path 5's error), and one that touches the store is refused, "The database has been closed"
(`mvstore/db/Store.java` 161-163; path 6 on; what in path 6 touches the store was not traced). Corrected 2026-12-10
after the orchestrator's landing audit of #185; this paragraph first said only that H2 shuts down. On 2026-10-18 nothing
ran after path 5, so the run was green. Commit `feb7c13bb` (2026-11-01, "The product path's payoff measured ...") added
`SeamBenchmark.product`, the product's paths (1', 6, 7, 8, 9, 10), run after `run` on the **same connection** and
asserted (`mustDrain = true` for H2 lazy) in the small-heap run too. On H2 lazy they now meet the database path 5
closed: `6 product runner ... (again, beside 1') ==> expected: <drained> but was: <DataError: The database has been
closed [90098-252]>`. The 2026-11-01 record measured only the 2 GB run, so the small-heap target has been red since that
commit (found by reading and by the experiment, not verified by building `feb7c13bb^` and `feb7c13bb`). The product is
not at fault: with path 5 out of the way, every H2 lazy product path drains at 78 MB.

## 2. Evidence

- **The failing run** (job 148830621353, both attempts) and **locally on main `caa99b35`**
  (`bazel test //core:seam_benchmark_small_heap --jobs=3 --local_test_jobs=2`, FAILED, exit 3), the same lines:
  H2 lazy path 4 drained (77 MB), path 5 `Out of memory` (peak 362 MB), path 1' drained, path 6 `The database has
  been closed`, the assertion above. DuckDB's path 5 fails as designed (`Java heap space` inside the driver) without
  closing anything, and all of DuckDB's product paths drain.
- **H2's own code**: `org/h2/command/Command.java` in `h2-2.5.252-sources.jar`, lines 227-231 and 326-330:
  `if (s.getErrorCode() == ErrorCode.OUT_OF_MEMORY) { callStop = false; database.shutdownImmediately(); throw e; }`.
- **The experiment** (a temporary switch, not committed: path 5 skipped on H2 under the small heap): the target
  PASSED (exit 0, 357.8 s). H2 lazy paths 4, 1', 6, 6, 7, 8, 10 and 9 all drained, peak 77 to 78 MB.
- **When**: `git log -S'SeamBenchmark.product'` names `feb7c13bb` (2026-11-01) as the commit that put the product's
  paths after path 5 on the same connection. Before it, the 2026-10-18 record has the small-heap target PASSED in
  222 s. Found by reading and by the experiment, not by building `feb7c13bb^`; that can be run if wanted.
- **Already known for another path**: `SeamBenchmark.product` keeps path 2' off the small-heap run for the same
  reason ("on H2 as our sessions open it the retired wire's shape runs out of memory and closes the database
  (measured 2026-11-01), so it runs only where a session streams"). Path 5 was not given the same care.
- **The plain-H2 case** (`h2`, not lazy) buffers each result whole: paths 4, 5 and 1' each fail with their own
  `Out of memory`, and path 4's has already shut the database down, so the product's paths 6 to 10 all print "The
  database has been closed". It is never asserted (`mustDrain = false`, "what fails here is the finding"), so it
  does not make the target red. (Corrected 2026-12-10: this line first said it "fails out of memory on every path".)

## 3. The proposed fix (for the user's choice)

The design record already rules what the run is meant to show: the streaming paths drain within 256 MB, and the
whole text is measured, expected to run out. So path 5's out-of-memory error is expected. What is wrong is that it
takes the database away from the paths after it. Options:

- **(a) Run path 5 apart (recommended)**: path 5 on H2 gets its own in-memory database (a second `jdbc:h2:mem:`
  with the same `bench` view), so its shutdown closes only that one. Every path's measurement and order stay, and no
  later path can depend on path 5 again.
- **(b) Run path 5 last**: move it after the product's paths on the same connection, as 2' already sits after them.
  Smaller, but it depends on order.
- **(c) Leave path 5 out of the small-heap run on H2**: its result is already recorded (2026-10-18) and
  will not change.

## 4. What moves

No product answer, no baseline, no ledger, no register row. The benchmark's printed lines for H2 lazy gain the
product paths' numbers under 256 MB (drained, about 78 MB), which it has not printed since 2026-11-01. When the fix
lands, the known-red entry for `//core:seam_benchmark_small_heap` can come off (the CI session or the user takes it
off).

## 5. For the user's ruling

- Confirm what the small-heap run is meant to show. The 2026-10-18 record says: the streaming paths (and since
  2026-11-01 the product's paths) must drain within 256 MB; the whole text is measured, expected not to drain.
- Choose (a), (b) or (c).

## 6. The ruling and the fix (2026-12-10)

The user, 2026-12-10, through the orchestrator: "D2 yes/okay". The small-heap run's purpose is confirmed (the
streaming and product paths drain within 256 MB; the whole text is measured, expected not to), and option (a) is
taken: path 5 runs on an in-memory H2 database of its own, opened for that path alone and closed after it
(`SeamBenchmark.TextDatabase.apart`; DuckDB's path 5 stays on its connection, `TextDatabase.same`).

On plain (not lazy) H2 no path's outcome moves (its wall times and peaks do, run to run). **Corrected 2026-12-10** (the
orchestrator's landing audit of #185, checked against the night's job 148830621353): this section first said path 5
there had printed "The database has been closed" before the fix. It had not: it printed its own `Out of memory` before
and after. What stays, before and after the fix, is that plain H2's product paths (6 to 10) meet a database path 4's
out-of-memory error has already shut down. They are unasserted, so the 2026-11-01 finding ("the product on H2 buffers
whole") never prints as its own error on plain H2 under the small heap.

Follow-up (2026-12-10, `claude/heavy-d2-followup`): path 5's own database is now opened and set up before the
path's clock starts (only the query is timed; the peak heap leaves out the garbage of opening it, but still counts
both databases' live objects), and it is closed if its setting up throws (`SeamBenchmark.TextDatabase.apart(connect,
setUp)`). A setting up or closing that fails now fails the test, as the harness's error, where before it was
printed as path 5's outcome; neither happens on H2 2.5.252 (the closing does fail: section 7).

## 7. Path 5's bare OutOfMemoryError (2026-12-18), and path 5 in a JVM of its own (2026-12-20)

Section 6 ends "neither happens on H2 2.5.252". The closing does fail, where path 5's error comes through as a bare
`OutOfMemoryError` and not as H2's own "Out of memory". Seen on `//core:seam_benchmark_small_heap`
(`SeamBenchmarkH2Test.h2Lazy`), two ways:

- **In CI**, the heavy run of pull request 349 (run 50299766563, job `extra-02: nightly_reports 3`, first attempt):
  the first try ended with the launcher's exit 4; its retry printed path 5's `OutOfMemoryError | peakHeap=369MB` and
  then failed in `SeamBenchmark$TextDatabase$Opened.close` with "The database has been closed [90098-252]". The
  job's one re-run passed with nothing changed.
- **On a cloud session's machine**, 2 runs of 2, on that pull request's tree and on plain `main` (`8b137f6e6a`): after
  `h2 lazy | 4 ... drained`, a bare `java.lang.OutOfMemoryError: Java heap space` with no line for path 5, and exit 4
  (an error escaped the JUnit launcher).
- **The nights** of 2026-12-19 00:47 and 12:43 and 2026-12-20 00:48 (runs 50420689063, 50488861825 and 50561336869,
  job `extra-02`) failed on this target alone, both attempts each, every attempt on path 5 of H2 lazy: either it
  printed `OutOfMemoryError` and the closing of its database then met "The database has been closed [90098-252]"
  (exit 1, each first attempt on the 19th), or a second error escaped after `h2 lazy | 4 ... drained` (exit 4, once
  inside JUnit's own class loading). The night of 2026-12-18 00:48 (run 50195715681) had passed it only on its retry.

**The reading** (not proven line by line: the second error prints no stack): after a bare error the path's own
database still holds the heap until it is closed, so the harness's next allocation can run out as well, outside every
catch; and H2 may have begun shutting the database down, so the closing that follows can meet a closed database.

**Tried first, in the test's JVM** (pull request 351, 2026-12-18, not landed): where path 5 ended in a bare error, its
own database was closed at once, a closing that ran out tried again after a collection, and H2's "database is closed"
taken as path 5's outcome. It passed on the session's machine, and failed in its heavy run (run 50313815321, job
155198791318, both attempts): the closing itself ran out of memory inside H2 (`JdbcConnection.close`, "Out of memory.
[90108-252]"). The launcher read 255 MB of the 256 MB heap in use after a full collection, but that is the whole
run's live peak (a passing run prints the same, from plain H2's paths 4 and 1'), so it does not show what held the
heap when the closing ran out. A reserve of memory freed on the error, tried in a session, failed 1 run of 12. A JVM
the path has run out of memory in cannot be relied on to go on.

**The fix** (`SeamBenchmark.Apart`, test code only): H2's path 5 runs in a JVM of its own, which no error of it
outlives. The test's JVM starts it from its own Java, class path and maximum heap (its `-Xmx`, read, never written down:
256 MB in the small-heap run, 2 GB in the other) and its clock, locale, encoding, temporary folder and two of the
benchmark's switches: `seam.jfr`, which the measuring reads, and `seam.heap`, which only the test's JVM uses (passed,
it changes nothing; `seam.crc` and `seam.sample` are not passed, and touch no path 5). While it runs, the target holds
two heaps of that size where Bazel's scheduler counts one (its `memory_mb`, `tools/junit/defs.bzl`): 512 MB in the
small-heap run, 4 GB in the other; each target says so beside its `memory_mb`. The child opens its database from the URL
the H2 test hands in, sets it up with that test's statements (lazy execution where the test's connection has it, the
same `bench` of the same rows), measures the path as the harness does in a test's JVM (`SeamBenchmark.measure`), prints
its line and ends at once, closing nothing. The test's JVM prints that line as path 5's. Where an `OutOfMemoryError`
ends the child's measuring before its line is out (one anywhere in `measure` but the path's own, which `measure`
catches and prints), the child ends with its own exit code (99), and the test's JVM records path 5's outcome as
`OutOfMemoryError`, its time and peak `-` (the child could not print them). Anything else fails the
test by name: a child that does not start, outlasts ten minutes, ends any other way, or prints anything but its one
line. The test's JVM keeps no database of path 5's, so nothing of that path is left in it to fail after it, and what
pull request 351 first added there (the closing at once, its retries, H2's error code handed in) is gone. DuckDB's path
5 stays on the measured connection: its error comes back cleanly. The harness names no database
(`DialectLeakRatchetTest`): the URL and the statements are the H2 test's.

**The proof** (2026-12-20, on a cloud session's machine; this branch merged with `main` at `2be367d286`):

- `//core:seam_benchmark_small_heap`, 3 runs of 3 (`--runs_per_test=3`, no cached results): passed, each run's five
  tests passing. In each, H2's path 5 ran in its own JVM and ended in H2's own `Out of memory`
  (`JdbcSQLNonTransientConnectionException`), the outcome sections 1 and 2 record: on H2 lazy at 10136, 11256 and 10981
  ms, peak 361 to 363 MB; on plain H2 at 2994, 2666 and 2465 ms, peak 306 to 307 MB. Every later path of H2 lazy
  drained, at 78 MB. DuckDB's path 5 printed its own `SQLException: Invalid Error: Java heap space`, as before.
- `//core:seam_benchmark` (2 GB), once: passed, its five tests passing. H2's path 5, in its own JVM at 2 GB, drained on
  both: H2 lazy in 5078 ms (peak 1179 MB), plain H2 in 5492 ms (peak 1976 MB), 146,202,008 characters each.
- The child's ending 99 did not come in these runs: H2 turned the error into its own every time. How the test's JVM
  reads each way a child can end was checked by a throwaway program, not committed: exit 0 with its one line is printed
  as it is; 99 with nothing, or with a line cut short, is recorded as `OutOfMemoryError`; 99 after a whole line, 0 with
  nothing, 1, 3, two lines, a line without its end, a time that is no number, or another run's name each fail the test
  by name; a child whose database does not open, or whose setting up fails, ends with 1 and fails the test, its error on
  the test's log.
- `//core:guardrails`, `//core:census` (which holds `DialectLeakRatchetTest`: the harness names no database) and
  `//compatibility/test-runner:guardrails`: passed.
- **In CI**, the heavy run of pull request 351 (run 50613146872, job 156173934106, `extra-02`, 2026-12-20):
  `//core:seam_benchmark` passed in 396.3 s and `//core:seam_benchmark_small_heap` in 331.4 s, each on its first
  attempt, the two overlapping (the job took 7.5 minutes in all).

No product answer, baseline, ledger or register row moves, and no path is dropped: path 5 still runs on H2 at both
heaps and its line still says what happened.
