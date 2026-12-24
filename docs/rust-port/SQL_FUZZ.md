# The SQL layer's seeded mutation test (stage S, S2: the SQL generation gate's item 4)

Item 4 of the gate's bar is "0 panics": a committed, seeded mutation test over the layer's input with numbers. The
layer's input is MirJson (the SQL MIR as JSON) at the seam `lite_dialect::dispatch(spec, op, args)` (SEAM.md) and at
the C export `lite_dialect` that the Java shim calls.

**Verdict (2026-12-23): the lane size is green; the full size is NOT.** 0 Rust panics (unwinds caught around a
call) and 0 aborts at both sizes, at the seam and at the C boundary. "0 panics" in the brief's sense -- which counts
every `ERR INTERNAL` answer of the C boundary as one -- does not hold: the C boundary answers `INTERNAL` with a Java
class or a NUL in the message 114 times at the lane size and 5,496 times at the full size (the table below; "Open",
3 and 5), 40 of them of a class SEAM.md section 5 does not name. At the full size two inputs get no answer: one drives the carrier rewrite to
50 GB of memory in 25 s from 60 KB of args, the other is an oracle line of the golden suite, unmutated, asked at
Postgres, whose SQL text grows sixfold with each nested list transform. Both are main's own algorithms (read, not
run), neither is bounded by anything the seam has, and neither can be answered without a refusal main does not make:
they are the open item of this gate ("Open", 1 and 2) and the owner's decision. Everything below is measured unless
it says inferred or read.

**Round 2 (2026-12-23, evening; its section below, before "Open"): the `ERR INTERNAL` answers of the C boundary are
0 at both sizes** -- every class has a kind, a NUL in a refusal's message crosses escaped, and the C twin fails on
any `INTERNAL` -- and what main's Java does on the two inputs is measured: an `OutOfMemoryError` at
`StringBuilder`'s limit after 3.5 s on the first (error-only), no answer in 1,800 s with flat memory on the second
(error-only, but a hang where Rust exhausts memory). The full size still fails on those two inputs alone. The table
and the text below are the first round's.

| | lane (the gate's) | full (the record) |
|---|---|---|
| inputs | 18,856 | 732,474 |
| calls at the seam | 276,725 | 3,201,500 |
| Rust panics / aborts | 0 / 0 | 0 / 0 |
| `ERR INTERNAL` at the C boundary: a NUL in the message / `NumberFormatException` / `StackOverflowError` | 109 / 5 / 0 | 5,097 / 359 / 40 |
| hangs / past the memory bound | 0 / 0 | **1 / 1 at the seam; 0 / 2 at the C boundary: the same two inputs** |
| digest, seam | `409472c7e0dad82a` | `0e25f3762c1da162` |
| digest, C boundary | `269bfb8750a89914` | `c22a58f7ef5bc443` |
| time on 8 jobs | 138 s / 120 s | 1,530 s / 1,279 s |

## The test

Two targets, one engine (`rust/lite-dialect/tests/support/fuzz.rs`), one seed (`0x4C49544553320004`):

- `//rust/lite-dialect:dialect_fuzz_test` (`rust/lite-dialect/tests/dialect_fuzz.rs`): each call is
  `lite_dialect::dispatch` on a thread of exactly the stack the seam promises (256 MB).
- `//rust/lite-ffi:ffi_dialect_fuzz_test` (`rust/lite-ffi/tests/ffi_dialect_fuzz.rs`): the same cases through the C
  export on the library's own worker; each answer is read, freed, and `lite_unfreed` must be back where it was. About
  one call in six is asked again as no call the shim makes: a null spec, op or args, all three null, each of them as
  bytes that are not UTF-8, a byte of the args changed, the args cut. The boundary must refuse these as
  `INVALID_ARGUMENT`.

**Inputs.** The MirJson texts of the differential's golden oracles and of Java's recorded crashes
(`LITE_ORACLES`: 71 files, 716,068 lines, 7 GB; every dialect, every op they hold). A case is one line mutated once
under a generator seeded by the case's index: what is asked is a function of the seed, the size and the oracles
alone, never of a clock, a thread or the order of the run.

- Tree level, 17 kinds: two elements swapped; an element dropped or duplicated; a field dropped or null; a tag
  changed (to one that stands in the same slot, to any, to none the reader knows); an enum constant changed; a number
  at an edge; a type changed; a string with quotes, NUL, non-BMP characters, a pattern, a number or a date at its
  edge; a subtree replaced by another input's that may stand there, or by anything; a node nested in itself (the
  pump, up to 5,000 copies); a list made wide (up to 20,000); a list or object emptied; a value as another kind of
  JSON; a key renamed, doubled or unknown. One kind applies 2 to 4 of the others in a row.
- Text level: a character changed, inserted, dropped; truncation; a number no long and no double holds; the text
  wrapped to and past the reader's depth; a BOM; and others.
- Each mutated input is asked at the line's own dialect and op, at a sibling op that takes the same input, and at
  another dialect; the oracle's own input (kind 0) at two more dialects. One case in eight asks a bent call as well:
  an unknown dialect, a dialect in lower case, one that went, a null or missing dialect, a server version, a style,
  an empty settings list, legend-engine's settings, H2 with nameless, unknown or NUL settings, an unknown op.

**Fixed cases** (3,519 at the lane size, 16,406 at the full size; `LITE_FUZZ_LIST=1` prints them):

- every op at every dialect, with templates of the input the op takes;
- 29 deep shapes (`sql-fuzz/deep-shapes.tsv`), each at 1, 16, 256, half, one under and exactly the most levels
  MirJson's reader takes (4,096 levels of JSON: 1,022 to 4,093 levels of the shape) and at one, two and 10,000 past it
  (100,000 at the full size), at every dialect and query op. The test fails (`LIMIT`) if a shape at or under the
  limit is refused for its depth or one past it is not;
- 12 wide shapes at 250, 1,000 and 4,000 elements (16,000 at the full size), timed: the exponent of time by width
  is printed, never judged;
- every function of `SqlFn::ALL` nested in its own argument 1 to 128 times (the ladder), at every dialect. A ladder
  stops at the first answer over 1 MiB.

**What fails the test.** A panic (caught around each call; at the C boundary an `ERR INTERNAL` answer that is not a
Java class the seam maps to INTERNAL); an abort (a stack overflow kills the child process: cases run in child
processes of the test binary for this reason); a hang (no answer within 120 s, see "The bounds"); a child past the
memory bound; an unfreed answer; an empty answer; a depth the limit does not hold. Nothing is compared with Java:
the differential does that. A refusal is counted by its class, and a class SEAM.md section 5 does not name is marked
and counted by dialect.

### The test's own bounds, and what they leave out

The seam writes texts that grow faster than their input by main's design: LEFT and RIGHT write their operand three
times, so a nest of n doubles or triples at each level; MariaDB's GREATEST of n operands is n COALESCEs of n. No
bound of the seam stops such a text while it is written: the C boundary refuses an answer over 2^31-9 bytes only
after the whole text exists. A mutation that multiplies a node a thousand times therefore asks for texts no call
can write, and the test does not ask them whole:

- **Ladders** stop at the first answer over 1 MiB (723 of them at the lane size, 839 at the full size; the largest answer 15 MB, the
  slowest call 15 s for 2 MB: `DATETIME_CANON_TEXT` at BigQuery nested 12 times).
- **Pilots.** A pump or a widening of more than 5 copies is asked with 2, 3, 4 and 5 copies first, at the same
  dialect and op. From those four answers' bytes the whole input's answer is extrapolated (`grown_to`: a line, a
  square by the second difference, a power where the differences grow), and the whole input is asked only where
  that is at most 64 MiB. The rule reads answers' bytes only, never a time, so it is the same on every run.
  The fourth and the fifth pilot are asked only where the two answers before them, growing as they did, stay
  within the same size. Left out: 23 calls at the lane size, 1,122 at the full size, printed by what multiplied and the dialect with
  the four pilots' bytes (`sql-fuzz/lane.seam.txt`, `sql-fuzz/full-2.seam.txt`). Nearly all are a pump through a
  call's arguments.

These two rules are the test's exemptions, not the seam's bounds: every left-out call is one the seam would run
without limit. Whether the writer should be bounded is open item 1.

**The time bound: 120 s a call.** The slowest call at the lane size takes 13 s (a ladder: `DATETIME_CANON_TEXT`
nested 12 times at BigQuery, a 2 MB answer), the slowest deep shape 7 s (2,045 nested IN subqueries at SQLite);
the slowest at the full size that ends is 46 s (a pump x1,853 through a join's left side at H2, refused),
then 28 s (an array literal widened to 20,000 elements at H2, a 720 KB answer). All on a machine at load 6 to 30
with 8 jobs. The bound is 2.6 times the slowest call that ends.

**The memory bound: 24,576 MiB a child** (`LITE_FUZZ_MEMORY_MIB`). The parent reads each child's resident memory
once a second with `ps` and stops the child past it; the call is a failure of class `MEMORY`. The most a child held
in a green lane is 10,504 MiB (2,044 nested IN subqueries at SQLite; "Open", 4). Where there is no `ps` (Windows)
only the time bound holds.

## Re-run

```
bazel test //rust/lite-dialect:dialect_fuzz_test //rust/lite-ffi:ffi_dialect_fuzz_test
bazel test //rust/lite-dialect:dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_timeout=43200
# under cargo: LITE_ORACLES = the decompressed oracles of rust/oracles/mir and rust/oracles/crashes, in sorted order
cd rust && LITE_ORACLES="..." cargo test --release -p lite-dialect --test dialect_fuzz -- --ignored --nocapture
```

Knobs, none of which changes what a case asks: `LITE_FUZZ_SIZE` (`lane`, `full`); `LITE_FUZZ_JOBS` (default: the
machine's parallelism, at most 8); `LITE_FUZZ_BOUND_SECS`; `LITE_FUZZ_MEMORY_MIB`; `LITE_FUZZ_DUMP=<dir>` (a
failing case's calls); `LITE_FUZZ_ONLY=<case>` (one case, each call printed); `LITE_FUZZ_UPTO`; `LITE_FUZZ_LIST`;
`LITE_FUZZ_SHAPE=<shape>@<levels>,...` with `LITE_FUZZ_DIALECT` and `LITE_FUZZ_OP` (a growth table).

The lane size takes every 48th oracle line and the first line of each (dialect, op, kind): 15,337 lines. The full
size takes every line once. The digest is the sum of a hash of every call asked and every answer or refusal given.

## The record

### Lane size (Bazel, 2026-12-23, branch `stageS-fuzz`; `sql-fuzz/lane.seam.txt`, `sql-fuzz/lane.c-boundary.txt`)

| | seam | C boundary |
|---|---|---|
| inputs | 18,856 | 18,856 |
| calls | 276,725 | 285,042 |
| answers | 232,948 | 233,047 |
| refusals | 43,777 | 45,609 |
| of them: nested past MirJson's limit | 6,455 | 6,485 |
| of them: at the boundary (bent pointers and bytes) | - | 6,386 |
| calls whose input MirJson's reader read (the renderer entered) | 241,992 | 242,000 |
| of them: answers / refusals | 232,583 / 9,409 | 232,591 / 9,409 |
| ladder calls left out past a 1 MiB answer | 53,751 | 53,751 |
| calls left out by their pilots | 23 | 23 |
| panics, aborts, hangs, memory, other | 0, 0, 0, 0, 0 | 0, 0, 0, 0, 0 |
| digest | `409472c7e0dad82a` | `269bfb8750a89914` |
| time, 8 jobs | 140.2 s, 138.5 s | 120.3 s, 121.0 s |
| the most resident memory of a child | 10,504 MiB | 6,372 MiB |

Each digest is the same on five runs under Bazel (every second one with `--cache_test_results=no`) and one under
cargo over the same oracle files; the engine's last two changes did not change what the lane asks. The data files
are the fifth run's, at the branch's tip, the two targets side by side (167.5 s and 156.0 s). Bazel's `large`
timeout is 900 s.

Refusals by class at the seam (in brackets: of an input the reader read):

| class | lane | SEAM.md section 5 |
|---|---|---|
| `com.legend.sql.DialectCapability` | 6,401 (6,239) | named |
| `java.lang.ClassCastException` | 118 (118) | named |
| `java.lang.IllegalArgumentException` | 28,235 (739) | named |
| `java.lang.IllegalStateException` | 1,300 (1,300) | named |
| `java.lang.IndexOutOfBoundsException` | 1,004 (1,004) | named |
| `java.lang.NullPointerException` | 3 (3) | named |
| `java.lang.UnsupportedOperationException` | 27 (1) | named |
| `java.lang.NumberFormatException` | 5 (5) | named: INTERNAL with the class in the message |
| a refusal whose message holds a NUL (`IllegalArgumentException`) | 229 (0) | named: lite-ffi's INTERNAL ("Open", 3) |

### Full size, first run (Bazel, 2026-12-23 17:10; `sql-fuzz/full-1.seam.txt`)

The seam only, on the engine as first committed (`c13260fd35`): 732,474 inputs, 3,174,034 calls (1,689,396 answers,
1,484,638 refusals, 68,668 of them for depth), 0 panics, 0 aborts, **4 hangs**, digest `33e6b622bf98c56c`, 1,583 s on
8 jobs. The four cases, each asked alone again, sampled and probed (`sql-fuzz/hangs.first-probes.txt`,
`sql-fuzz/hangs.case-705427.txt`):

| case | input | call that did not answer | cause |
|---|---|---|---|
| 123939 | a pump x16 through a call's arguments, 3.9 KB | bent: H2 with a nameless setting | the test's: the bent call had no pilots of its own. H2's pilots: 9,007, 27,070, 81,259, 243,826 bytes (x3 a copy). Fixed in the engine. |
| 659779 | a pump x1,024, 261 KB | bent: H2 with `MODE=REGULAR` | the same. H2's pilots: 2,497, 5,137, 10,417, 20,977 bytes (x2 a copy). |
| 366259 | a pump x64, 60 KB (`sql-fuzz/case-366259.args.json`) | H2 `query.renderStatement` | the seam's: "Open", 2 |
| 705427 | oracle line with one struct field dropped, 584 KB | Postgres `query.renderStatement` | the seam's: "Open", 1 |

### Full size, second run (Bazel, 2026-12-23 19:20 and 19:45; `sql-fuzz/full-2.seam.txt`, `sql-fuzz/full-2.c-boundary.txt`)

On the engine as committed now (the bent call's pilots, the memory bound, the pilots held to their own growth).
A run between the two (the seam at `805a111cf3`, digest `8281f067526616f4`; the C boundary, digest
`fa264fa5d0e1c76d`) found two more multiplied inputs whose fifth pilot alone answers 3 GB (18-fold a copy at
MariaDb and MySql; cases 526479 and 491444): 17 s at the seam, past the memory bound at the C boundary. The pilots
are now held to their own growth.

| | seam | C boundary |
|---|---|---|
| inputs | 732,474 | 732,474 |
| calls | 3,201,500 | 3,522,467 |
| answers | 1,691,659 | 1,695,898 |
| refusals | 1,509,841 | 1,576,895 |
| of them: nested past MirJson's limit | 70,383 | 71,221 |
| of them: at the boundary | - | 249,674 |
| calls whose input MirJson's reader read | 1,976,622 | 1,976,942 |
| of them: answers / refusals | 1,689,267 / 287,355 | 1,689,550 / 287,392 |
| ladder calls left out past a 1 MiB answer | 62,987 | 62,987 |
| calls left out by their pilots | 1,122 | 1,124 |
| panics, aborts | 0, 0 | 0, 0 |
| **hangs, past the memory bound** | **1, 1** | **0, 2** |
| digest | `0e25f3762c1da162` | `c22a58f7ef5bc443` |
| time, 8 jobs | 1,530 s | 1,279 s |

The failures are the same two inputs at both: case 366259 (stopped at 25 GB and 27 GB resident) and case 705427
(no answer in 120 s at the seam; stopped at 33 GB at the C boundary). "Open", 1 and 2. The digests of a failing
run leave out the two cases' unanswered calls.

Refusals by class (in brackets: of an input the reader read):

| class | seam | C boundary | SEAM.md section 5 |
|---|---|---|---|
| `com.legend.sql.DialectCapability` | 190,285 (189,361) | 190,807 (189,398) | named |
| `java.lang.ClassCastException` | 2,453 (2,453) | 2,460 (2,453) | named |
| `java.lang.IllegalArgumentException` | 1,173,939 (33,182) | 1,244,641 (33,174) | named |
| `java.lang.IllegalStateException` | 41,760 (41,760) | 41,886 (41,764) | named |
| `java.lang.IndexOutOfBoundsException` | 20,049 (20,049) | 20,118 (20,051) | named |
| `java.lang.NullPointerException` | 6 (6) | 6 (6) | named |
| `java.lang.UnsupportedOperationException` | 254 (118) | 256 (118) | named |
| `java.lang.NumberFormatException` | 359 (359) | 359 (359) | named: INTERNAL, the class in the message |
| a refusal whose message holds a NUL | 10,313 (27) | 5,097 (25) | named: lite-ffi's INTERNAL `an answer held a NUL character` ("Open", 3) |
| `java.lang.StackOverflowError`, all at ClickHouse | 40 (40) | 40 (40) | **not named** ("Open", 5) |
| an answer over 2^31-9 bytes, refused by lite-ffi as `INVALID_ARGUMENT` | answered | 4 (4) | **not named** ("Open", 1) |

The four answers over 2^31-9 bytes are one input at four dialects (Databricks, DuckDb, H2, Snowflake): case 632276,
a decimal literal whose value is the 16 characters `1.01E+2147483647`, written out in full: 6,442,453,486 bytes of
answer in 17.9 s at the seam.

### Depth: the limit holds at 256 MB

All 29 deep shapes, at every dialect and query op, at one level under and exactly at the most MirJson's reader
takes, answered or refused for another reason, and at one and two levels past it were refused for their depth: no
`LIMIT` failure and no abort at either size, natively on a 256 MB thread and on the library's worker. The shapes and
their levels: `sql-fuzz/deep-shapes.tsv`.

### More than linear time on chains

Measured after the fixes below (`sql-fuzz/deep-growth.tsv`; one call each, `LITE_FUZZ_SHAPE`), the exponent of time
between doublings:

| shape | dialect | at the largest level asked | exponent |
|---|---|---|---|
| IN subqueries | SQLite, BigQuery | 2,000: 4.2 s, 4.9 s | 2.0 |
| IN subqueries | DuckDb | 2,000: 20 ms | 1.1 |
| EXISTS in a filter | SQLite | 2,000: 2.3 s | 2.0 |
| selects in FROM | BigQuery | 2,000: 2.1 s | 2.0 |
| CTEs in the body | Snowflake | 4,000: 2.3 s | 2.0 |
| joins to the left | MongoDb | 4,000: 2.2 s | 2.0 |
| lambdas | MySql, BigQuery, SQLite | 1,280: 0.3 s, 1.1 s, 1.2 s | 2.0 |
| CTEs side by side (wide) | Snowflake | 16,000: 3.0 s | 1.9 |
| joins side by side (wide) | H2, MongoDb | 2,000: 0.4 s, 0.6 s | 1.9 up to 2,000; flat past it (not looked into) |

DuckDb is linear on the five shapes it was probed on (the first five rows); the others are quadratic and bounded by MirJson's depth limit: the slowest
call at the limit is 7.0 s. A profile (`sql-fuzz/deep-profile.txt`) names several causes, none fixed here:
`CommonSubexpressions` keeps each nested select by value and hashes a crowded bucket's selects by their whole
content; `CteReads` rewrites each level's body again; MongoDb's pipeline clones each level's select. That Java is
quadratic on the same shapes is inferred from the port's fidelity, not measured. "Open", 4.

## What it found, and the fixes

Five causes in `rust/lite-dialect/src`, one commit each with its test. The differential
(`//rust/lite-dialect:dialect_differential_test`), the crash test and the crate's tests were run under Bazel after
the five together (not after each one) and pass, so no answer the oracles hold moved.

| commit | cause | measured |
|---|---|---|
| `ee95409417` | `carrier::map_children` copied every child of every node it walked, changed or not | a 60,000-deep chain: 87 s before, 8 ms after |
| `b070b6cb8f` | `CommonSubexpressions` compared every select of a nest with every other of the same cheap fingerprint | with the next: a MySql render 512 levels deep, 28.7 s before, 60 ms after |
| `e93c23c135` | `CommonSubexpressions` bound a nest of lambdas in cubic time (a set of names and a copy of the expression per node) | BigQuery, the pass over 256 nested lambdas: 12.9 s before, 47 ms after |
| `b73c937197` | `CommonSubexpressions` built its pooled tree for expressions too small to repeat anything | - |
| `04c51ff4e8` | ClickHouse: a raise in the condition of a lambda's raising branch re-entered the guard writer without end: a stack overflow, the process aborted | now refused as `java.lang.StackOverflowError` |

The last one is the only abort the test found. The refusal's class is what Java's own unbounded recursion would
throw there (read, not run); SEAM.md section 6 has the same class for SQLite's regex, section 5 does not name it, and
at the C boundary it is `INTERNAL`. All 40 `StackOverflowError` refusals of the full size are this guard's
(ClickHouse); none at the lane size.

## Round 2 (2026-12-23, evening; helper `seam`, branch `stageS-seam`): `INTERNAL` is a panic alone, and what main's Java does on the two inputs

Everything here is measured on AC power through `heavy.sh` unless it says inferred or read. The numbers above this
section are the first round's and stand as they were written.

### The C boundary's `INTERNAL` answers are closed ("Open", 3 and 5)

- **Kinds.** Every Java class the dialects' code names as a refusal's has a kind of its own (SEAM.md section 5:
  fourteen; the new five are `NUMBER_FORMAT`, `STACK_OVERFLOW`, `STRING_INDEX_OUT_OF_BOUNDS`, `ARITHMETIC`,
  `NO_SUCH_ELEMENT`), and the JVM's shim rethrows main's class for each (`RustDialect.rethrown`; a
  `StackOverflowError` with no message, as the JVM's own). The first round saw two of the five (`NumberFormatException`,
  `StackOverflowError`); the other three were `INTERNAL` the same way and were never reached by a run.
- **A NUL in a refusal's message** crosses escaped under the phase `NUL_ESCAPED` (`\` as `\\`, NUL as `\0`), undone by
  `Lite.dialect`: the kind and the message arrive whole. A message of no NUL, every `OK` answer and every parser
  export are byte for byte what they were.
- **The test.** `rust/lite-ffi/tests/ffi_dialect_fuzz.rs` now FAILS on any `ERR INTERNAL` answer, whatever its
  message, and on a `NUL_ESCAPED` refusal that is not the escape's own text, holds no NUL once undone or carries no
  named kind. `core_rust/src/test/java/com/legend/sql/dialect/SeamRefusalClassesTest.java` (in
  `//core_rust:seam_tests`) runs MAIN'S ClickHouse, defined from main's jar by a loader of its own, beside the shadow
  on the same query: a `NumberFormatException`, a `StackOverflowError`, and a `DialectCapability`, a
  `NumberFormatException` and an `IllegalStateException` whose messages hold a NUL (with backslashes and the two
  characters `\0` beside it) are thrown by both with the same class and the same message.

**Lane size, before and after** (Bazel; the base is the lead branch at `991b219f45`, the tip `54b1bc0050`; the same
machine and oracles; `sql-fuzz/round2.lane-base.c-boundary.txt`, `sql-fuzz/round2.lane.c-boundary.txt`, `sql-fuzz/round2.lane.seam.txt`):

| | base `991b219f45` | tip |
|---|---|---|
| `ERR INTERNAL` at the C boundary: a NUL in the message / `NumberFormatException` | 109 / 5 | **0 / 0** |
| the same 109 refusals, now by their class (`IllegalArgumentException`, a NUL in the message) | - | 109 |
| `NumberFormatException` as its own kind | - | 5 |
| inputs, calls at the C boundary | 18,856, 285,042 | 18,856, 285,042 |
| panics, aborts, hangs, memory, other | 0, 0, 0, 0, 0 | 0, 0, 0, 0, 0 |
| digest, seam | `409472c7e0dad82a` | `409472c7e0dad82a` (equal: no answer or refusal of the seam moved) |
| digest, C boundary | `269bfb8750a89914` | **`308115430c5b4a92`** (the 114 answers) |

The tip's two digests are the same on six runs under Bazel: five in a row, each with `--cache_test_results=no`
(120.9 s to 145.5 s at the C boundary, 142.7 s to 197.8 s at the seam, on 8 jobs), and the run of the targets
below. Not run under cargo this round. With them, at the tip, 17 targets pass: `//rust/lite-dialect:all` (the
differential: no answer on valid input moved), `//rust/lite-ffi:all` (the parser's `ffi_fuzz_test` with it),
`//rust/lite-sql:all`, and `//core_rust`'s `seam_tests`, `ffi_test`, `ffi_record_test`, `ffi_missing_test`,
`front_reader_test`, `parser_error_tests`, `shadow_wins_test`, `overlay_wins_test`. Not run: main's suite under the
swap, `core_rust/swap/gate.sh` (the lead's).

### Full size, third run (Bazel, 2026-12-23 22:59 and 23:25, at the tip; `sql-fuzz/full-3.seam.txt`, `sql-fuzz/full-3.c-boundary.txt`)

| | seam | C boundary |
|---|---|---|
| inputs | 732,474 | 732,474 |
| calls | 3,201,500 | 3,522,467 |
| answers | 1,691,659 | 1,695,898 |
| refusals | 1,509,841 | 1,576,895 |
| of them: nested past MirJson's limit | 70,383 | 71,221 |
| of them: at the boundary | - | 249,674 |
| calls whose input MirJson's reader read | 1,976,622 | 1,976,942 |
| of them: answers / refusals | 1,689,267 / 287,355 | 1,689,550 / 287,392 |
| panics, aborts | 0, 0 | 0, 0 |
| **`ERR INTERNAL`** | - | **0** (the second run: 5,496) |
| hangs, past the memory bound | 1, 1 | 0, 2 |
| digest | `0e25f3762c1da162` (the second run's) | `966ed7bb73c25829` (the second run: `c22a58f7ef5bc443`) |
| time, 8 jobs | 1,542 s | 1,282 s |

Both targets FAIL, as in the second run, on the same two inputs and nothing else (case 366259: past the memory
bound at both; case 705427: no answer in 120 s at the seam, past the memory bound at the C boundary): they are as
they were, by the brief. The seam's digest and every count of the seam are the second run's. At the C boundary the
5,496 answers that were `INTERNAL` are now refusals of their own class:

| | second run | third run |
|---|---|---|
| a refusal whose message holds a NUL | 5,097 `INTERNAL` | 5,097 by class: `IllegalArgumentException` 5,074, `DialectCapability` 19, `IllegalStateException` 4 (25 of an input the reader read) |
| `java.lang.NumberFormatException` | 359 `INTERNAL` | 359 `NUMBER_FORMAT` |
| `java.lang.StackOverflowError` (ClickHouse) | 40 `INTERNAL` | 40 `STACK_OVERFLOW` |
| an answer over 2^31-9 bytes | 4 `INVALID_ARGUMENT` | 4 `INVALID_ARGUMENT` (lite-ffi's own, not a dialect's refusal) |


### What main's Java does on the two inputs with no answer ("Open", 1 and 2: was inferred, now measured)

Main's Java, the flag unset: main's jars by cquery of `//core:sql_dialect //core:execution_plan //core:database` at
`54b1bc0050` (0 Java files of main's differ from `5947f98e7b`; no `com.legend.ffi` class, no provider; the code source
of the dialect printed by every call), JDK 25.0.4, each call a fresh dialect in a JVM of its own with `-Xmx8g`, on a
thread of 256 MB of stack, under a time bound, its resident memory read each 0.5 s. Beside it the Rust seam on the
same bytes of args. The record: `sql-fuzz/round2.main-java.txt`; the scan: `sql-fuzz/round2.list-transform-depth.tsv`.

**Input 1** (`rust/oracles/mir/suite-f9d7c7c530-harness.jsonl.zst` line 52 at Postgres `query.renderStatement`; the
runner's check: at its own dialect, DuckDb, main's Java and Rust both write the oracle's 46,322 bytes). **Main's Java
throws `java.lang.OutOfMemoryError: Required array length 2147483638 + 10 is too large` after 3.4 s**: its
`StringBuilder` reached the JVM's largest array (`ArraysSupport.hugeLength`), not the heap (2.7 GB of the 8 GB
used). The builder was a UTF-16 one: the text holds U+2400 from two levels on (the input's own `␀`), 2,147,483,638
bytes are 1,073,741,819 chars at two bytes each, `(2^31-9) >> 1` (`AbstractStringBuilder.newCapacity`, read in the
JDK's sources, 25.0.4; a Latin-1 builder stops at 2^31-9 bytes). ERROR-ONLY, not a behaviour difference: main gives
no answer.

| LIST_TRANSFORM levels kept | main's Java: bytes of SQL (FNV-1a 64), time | Rust seam: bytes of SQL (FNV-1a 64), time |
|---|---|---|
| 1 | 57,342 (`44836fe53749a83c`), 38 ms | 57,342 (`44836fe53749a83c`), 4 ms |
| 2 | 360,960 (`a7f1f7dae915d501`), 64 ms | 360,960 (`a7f1f7dae915d501`), 7 ms |
| 3 | 2,129,496 (`e158b1b06757e881`), 117 ms | 2,129,496 (`e158b1b06757e881`), 29 ms |
| 4 | 12,476,184 (`fa0314ab65e65a91`), 453 ms | 12,476,184 (`fa0314ab65e65a91`), 153 ms |
| 5 | 68,143,704 (`09df59c0caf19681`), 780 ms | 68,143,704 (`09df59c0caf19681`), 1,103 ms |
| 6 | 404,943,000 (`abdbf51a0ca92221`), 2,319 ms, 2.8 GB resident | 404,943,000 (`abdbf51a0ca92221`), 5,730 ms, 1.6 GB resident |
| 7 | **`OutOfMemoryError: Required array length 2147483638 + 64 is too large`**, 3.5 s | **answers 2,187,995,352 bytes** in 32 s, 8.4 GB resident (at the seam; the C boundary refuses an answer over 2^31-9 bytes as `INVALID_ARGUMENT`) |
| 14 (the line) | **`OutOfMemoryError: Required array length 2147483638 + 10 is too large`**, 3.4 s | no answer (the first round: 120 s; about 7e14 bytes, inferred) |

So the text is the same byte for byte wherever both answer (the first round's "Java behaves the same" is measured
for the sizes), and they part where main's builder ends: main dies with an `Error` in 3.5 s once the text passes
1,073,741,819 UTF-16 units (about 1.07 GB here: between the sixth level's 405 MB and the seventh's 2.19 GB); Rust
writes on. THE BOUND THAT WOULD BE CRASH-TO-ERROR, by this measurement, has two tiers, as `lite-ffi`'s `passes`
already has for the hand-off: the writer refusing as `java.lang.OutOfMemoryError` once its text holds more than
`(2^31-9) >> 1` = 1,073,741,819 UTF-16 units and a character above U+00FF (measured: this input), or more than
2^31-9 units of Latin-1 alone (read in the JDK's sources, not run). It must count as Java does, in UTF-16 units and
by whether a character above U+00FF was written: the Rust writer counts UTF-8 bytes, which are never fewer, so a
cap on bytes at the same numbers would refuse a text main still answers. No answer main gives is lost by the
two-tier bound (main's writer may hold more than one builder, each with the same limit: read, not measured beyond
this input). Not added here: the lead's decision. On this input Rust is at 405 MB after 5.7 s and at 2.19 GB after
32 s with 8.4 GB resident, so it reaches the bound after about 15 s and 4 GB where Java needs 3.5 s (inferred from
the two rungs; one call each, no benchmark): a lower cap would be faster and would refuse answers main gives. The scan
(`round2.list-transform-depth.tsv`, 916,193 oracle lines of 76 files): **the deepest LIST_TRANSFORM nesting among the
81,815 Postgres lines is 3** (80 lines; 669 hold one at all); DuckDb's and H2's deepest is 19. Main's own suite
plans this shape for Postgres three deep at most; the wall is between six and seven.

**Input 2** (`sql-fuzz/case-366259.args.json` at H2 `query.renderStatement`). The input holds five of the seam's
`tagged` nodes, which main's own `MirJson.readQuery` refuses by design (`unknown expression tag 'tagged'`, measured),
so it was read by the overlay's generated `SeamMirJson` (main's `MirJson` with the two tagged forms), compiled apart
and on the class path of these runs only: ONE OVERLAY CLASS, a reader, on a main-side class path -- a deviation from
"flag unset" that the helper's brief did not name; the dialect and everything it calls are main's. **Main's Java
gives no answer within 1,800 s** (`-Xmx8g`; a second call with `-Xmx2g` was ended by hand after 40 s as redundant: the heap is not what bounds it): one core busy, resident memory FLAT at 729 MiB, the thread 554 frames
deep in `SqlRewriter.rewriteExpr`/`mapList` under `AnsiSqlRenderer.passed` (three stack samples,
`sql-fuzz/round2.case-366259.jstack.txt`). ERROR-ONLY (no answer either side), but NOT THE SAME FAILURE: Java spends
time and no memory (its rewrite keeps the unchanged subtrees by reference: `SqlRewriter.mapList`, read), Rust holds 50 GB after 25 s (the first
round; its rewrite copies). Under the swap the JVM's process would grow by about 2 GB a second (inferred from the 50 GB in 25 s) where main's only
spins: a hang becomes the host's memory.

The input's nest of LIST_AT (65 deep) cut to fewer levels, main's Java beside the Rust seam on the same bytes
(`sql-fuzz/round2.main-java.txt`, the second ladder). At every level both REFUSE with the same class and message,
`com.legend.sql.DialectCapability: LIST_FILTER reached a dialect without a list encoding`:

| LIST_AT levels | main's Java: time, resident | Rust seam: time, resident |
|---|---|---|
| 2 to 9 | 12 to 19 ms | 0.5 to 2.8 ms (the process's first call 13.8 ms) |
| 10 | 20 ms | 12.5 ms |
| 14 | 40 ms | 81 ms |
| 16 | 101 ms | 280 ms |
| 18 | 346 ms, 194 MiB | 1.13 s, 901 MiB |
| 20 | 1.33 s, 574 MiB | 4.42 s, 3,590 MiB |
| 22 | 5.21 s, 724 MiB | 19.0 s, 14,350 MiB |
| 24 | 20.8 s, 723 MiB | stopped at the runner's 16 GiB after 4 s |
| 26 | 82.7 s, 728 MiB | stopped at 16 GiB after 4 s |
| 28, 30, 32 | no answer in 240 s, 736 MiB | stopped at 16 GiB |
| 65 (the input) | no answer in 1,800 s, 729 MiB | 50 GB in 25 s (the first round) |

Main's time quadruples with every two levels from 16 on (3.4, 3.8, 3.9, 4.0, 4.0), its memory stays flat; Rust's
time and memory both quadruple, and its time is 3.3 to 3.6 times main's from 18 on (one call each, no benchmark). At
that rate main's Java would refuse the whole input, with the same `DialectCapability`, after about 2^41 times 20.8
s, some 1.4 million years (inferred from the ladder; the 1,800 s are measured). So input 2 is not a crash of main's:
it is a refusal main never reaches. WHAT BOUND WOULD BE CRASH-TO-ERROR, by this measurement: NONE ON MEMORY ALONE
is one in the strict sense, because main does not die of this input, it works on it without end and without memory;
every memory or work bound in Rust refuses, at some level, an input main refuses too but with main's own class
(18 levels: 0.35 s in Java; 22 levels: 5 s), which is an error-only difference of class, to be listed. Two things
would make the two sides fail alike, neither done here (the lead's decision): (a) the Rust rewrite keeping
unchanged subtrees by reference as Java's `SqlRewriter.mapList` does (then Rust spends time and no memory, as
main), or (b) a bound on the rewrite's work that is past anything main answers in a time a caller waits (main at
26 levels: 83 s; Rust reaches 14 GB at 22 levels, which main refuses in 5 s).

## Open

1. **No bound on the text (the owner's decision).** The oracle line
   `rust/oracles/mir/suite-f9d7c7c530-harness.jsonl.zst` line 52 (DuckDb `query.renderStatement`, 584 KB of args,
   LIST_TRANSFORM nested 14 deep over tagged structs), **unmutated**, asked at Postgres `query.renderStatement`,
   does not answer: with the transforms cut to 1, 2, ... 6 levels the answer is 57 KB, 362 KB, 2.1 MB, 12.5 MB,
   68 MB, 407 MB (3.1 s); 14 levels is about 7e14 bytes (inferred from the factor of 6). The same line answers with
   71 MB at BigQuery, 92 MB at MariaDb and 127 MB at MySql in under a second, and with 47 KB to 2 MB elsewhere.
   Postgres' `elements_from`/`over_elements` write the list operand several times, as Java's `elementsFrom` and
   `overElements` do (read). Java would end at StringBuilder's limit with an OutOfMemoryError (inferred); the Rust
   writer has no limit and grows until the host does. A cap in the writer at the C boundary's own limit (2^31-9
   bytes) would refuse what the boundary refuses anyway, after about 16 s and 6 GB (inferred from 407 MB in 3.1 s);
   a lower cap refuses answers main gives today. Each line meets one or two other dialects in a run, so one hit in
   716,068 lines is a sample, not the population. The line is a MIR planned for DuckDb: whether main ever plans
   this shape for Postgres is not established (the Postgres lines of the oracles were not scanned for their
   deepest nesting). The same absence of a bound lets one decimal literal of 16
   characters (`1.01E+2147483647`, case 632276) make a 6.4 GB answer in 18 s, which the C boundary then refuses,
   and is what the ladders' and the pilots' left-out calls (723 and 23 at the lane size; 839 and 1,122 at the full
   size) would run into.
   *Round 2, measured: Java ends with `OutOfMemoryError: Required array length 2147483638 + 10 is too large` after
   3.4 s (a UTF-16 StringBuilder's limit, 1,073,741,819 chars, not the heap); the text is Rust's byte for byte at 1
   to 6 levels; the deepest nesting among the oracles' Postgres lines is 3. Still open: the cap (crash-to-error at
   Java's two limits, counted in UTF-16 units: the round's section).*
2. **No bound on the carrier rewrite's work.** `sql-fuzz/case-366259.args.json` (60 KB: a LIST_GET of a literal
   array at a computed position, nested 64 times) at H2 `query.renderStatement`: with 2 to 5 copies the call
   refuses in 2 ms (`DialectCapability`); with 64 the process holds 50 GB after 25 s and has not answered.
   `CarrierStrategies::literal_pick` rewrites the position once for every element of the array, as Java's
   `literalPick` does (read), so the tree grows by the array's length at each level. Java would end with its heap
   (inferred). The pilots cannot see this class: their answers are refusals of the same text.
   *Round 2, measured: Java does NOT end with its heap. It gives no answer in 1,800 s with 729 MiB resident, flat
   (its rewrite shares the unchanged subtrees), and at every cut-down level refuses as Rust does. Still open: the
   two sides fail differently (time against memory). The round's section.*
3. **A refusal whose message holds a NUL is `ERR INTERNAL` at the C boundary** (`an answer held a NUL character`,
   as SEAM.md section 5 says): the message quotes a string of the input. 109 at the lane size, 5,097 at the full
   size, 25 of them of an input the reader read (16 at MongoDb). At the seam the same refusals keep their class
   (`DialectCapability` 19, `IllegalArgumentException` 10,290, `IllegalStateException` 4), as Java's would
   (inferred), so under the swap these answers differ from main's. The gate's brief counts an `ERR INTERNAL` as a
   panic; the test counts these apart and does not fail on them, because the seam documents them. A change is in
   `rust/lite-ffi/src` (how a C string carries the NUL), which is not this helper's.
   *Round 2: closed. The message crosses escaped under the phase `NUL_ESCAPED`; 0 `INTERNAL` at both sizes.*
4. **Quadratic time and memory on deep chains** (above): bounded by the depth limit at 7 s and 10.5 GB resident a
   child (2,044 nested IN subqueries at SQLite, 1.4 MB of args). The memory is `CommonSubexpressions`' memo, which
   keeps each nested select by value where Java keeps a reference (read). Three slow calls of other kinds were not
   profiled: `DATETIME_CANON_TEXT` nested 12 times at BigQuery (13 s for a 2 MB answer); an array literal of 20,000
   elements at H2 (28 s for a 720 KB answer); a pump x1,853 through a join's left side at H2 (46 s, refused).
5. **`java.lang.StackOverflowError` is not a class SEAM.md section 5 names** (the ClickHouse guard of `04c51ff4e8`;
   section 6 has it for SQLite). A line there is the lead's.
   *Round 2: closed. The kind `STACK_OVERFLOW`; the JVM rethrows a `StackOverflowError`.*
6. **The lane's memory on other machines.** The lane has run on one Mac only. One child held 10.5 GB at the lane
   size (cases 2362 and 2363; 2353 and 2354 are of the same kind and run beside them on other jobs): the sum over
   the 8 children was not measured, and the four shard maps put both targets on CI runners whose memory this was
   not checked against. On Windows there is no `ps`, so no memory bound. `LITE_FUZZ_JOBS` lowers the sum.
7. The recorded outputs of the full size (`sql-fuzz/full-1.seam.txt`, `full-2.*.txt`) carry the engine's earlier
   mark on the NUL classes ("NOT A NAMED REFUSAL"); SEAM.md section 5 does name them, and the engine's note says
   so since.
8. Not run: `core_rust/swap/parser_gate.sh`. The two rows this stage added to
   `core_rust/swap/parser/SWAP_REFERENCE.tsv` (both targets `PASSED`) are written by hand from the unswapped runs,
   so "passes under the swap" is inferred.
9. Method: probes of single cases while developing the engine (one case alone, timing of old against new sources,
   profiles) ran outside `heavy.sh` before the first lane run; every run in this record went through it.
