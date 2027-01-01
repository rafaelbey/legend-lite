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
(error-only, but a hang where Rust exhausts memory). The full size still fails on those two inputs alone. **Round 3
(2026-12-24, at the end): both targets PASS at the full size** with two bounds set from main's measured limits (the
writer's cap, the literal pick's arms): digests `c4b6707a8a5636b6` (seam) and `8b8c85db84d8f30f` (C boundary), the
lane digests unchanged; main's own depth is measured per shape and dialect. The table and the text below are the
first round's.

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

**Between two cases a child may still hold 3,072 MiB** (`LITE_FUZZ_RESIDUE_MIB`; round 8). `ps` reads the process,
and the allocator gives a freed tree's pages back late or never, so a case was charged what its child's earlier
cases had held. A child the parent saw past the residue is read again when its case is told; where it still
holds as much it is ended there, and the next case begins in a new child. Each case is asked once; a case past the
memory bound fails wherever it stands (the re-ask rule of round 6 is gone). The summary line counts the children
ended so.

## Re-run

```
bazel test //rust/lite-dialect:dialect_fuzz_test //rust/lite-ffi:ffi_dialect_fuzz_test
bazel test //rust/lite-dialect:dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_timeout=43200
# under cargo: LITE_ORACLES = the decompressed oracles of rust/oracles/mir and rust/oracles/crashes, in sorted order
# and LITE_OPS_ORACLES = the decompressed rust/oracles/mir/ops-*.jsonl (round 10: the later ops' inputs)
cd rust && LITE_ORACLES="..." LITE_OPS_ORACLES="..." cargo test --release -p lite-dialect --test dialect_fuzz -- --include-ignored --nocapture
```

Knobs, none of which changes what a case asks: `LITE_FUZZ_SIZE` (`lane`, `full`); `LITE_FUZZ_JOBS` (default: the
machine's parallelism, at most 8); `LITE_FUZZ_BOUND_SECS`; `LITE_FUZZ_MEMORY_MIB`; `LITE_FUZZ_RESIDUE_MIB`; `LITE_FUZZ_DUMP=<dir>` (a
failing case's calls); `LITE_FUZZ_ONLY=<case>` (one case, each call printed); `LITE_FUZZ_UPTO`; `LITE_FUZZ_LIST`;
`LITE_FUZZ_SHAPE=<shape>@<levels>,...` with `LITE_FUZZ_DIALECT` and `LITE_FUZZ_OP` (a growth table);
`LITE_FUZZ_SHAPE_TEXT=<dir>` beside `LITE_FUZZ_SHAPE` (the shapes' texts written as files, nothing asked: what
`rust/oracles/mir/depth_main.py` gives main's Java).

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
  thirteen; the new five are `NUMBER_FORMAT`, `STACK_OVERFLOW`, `STRING_INDEX_OUT_OF_BOUNDS`, `ARITHMETIC`,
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

## Round 3 (2026-12-24; stage S step S3, helper `limits`, branch `stageS-limits`): main's own depth, and two bounds from main's measured limits

Everything here was measured on one Mac (aarch64, 16 cores, 64 GB) with main's jars by cquery (the flag unset, the
code source printed at each run's head) on JDK 25.0.4: the numbers are this machine's and this JDK's. "Measured" is
a run recorded under `sql-fuzz/s3.*` or `sql-fuzz/depth-main.tsv`; "inferred" is said where it applies.

### Main's own depth (the coordinator's call 2: measure; `MAX_DEPTH` is not changed)

`sql-fuzz/depth-main.tsv` (1,369 rows): for each of the engine's deep shapes and each of the twelve dialects, the
deepest nesting main's Java ends properly on and the shallowest that ends in `StackOverflowError`, over repeated
rounds in a warmed JVM and in the interpreter alone; the same for the overlay's own recursions of the hand-off
(`SeamMirJson`'s writer, `Json.toCompact`, `Json.parse`, the reader). `rust/oracles/mir/DepthMain.java` is the probe
server (one JVM, many probes), `rust/oracles/mir/depth_main.py` the driver.

**The stack and the thread** (measured): a `junit_test` passes `-Duser.timezone` and `-Xmx<memory_mb>m` and no `-Xss`
(`tools/junit/defs.bzl`, read; `-XX:+PrintFlagsFinal` in a test JVM of `//core:section_grammar_registry_test`:
`ThreadStackSize = 2048 {default}`), and JUnitMain runs the tests on the JVM's main thread. The product renders on
Jetty's `QueuedThreadPool` (platform threads of the default stack), and the warehouse server on a virtual-thread
executor and its `warehouse-statement` platform threads (read). So the depth that counts is the default 2 MB
platform thread's; the main thread and a virtual thread were measured on eight shapes (the deepest answer by shape, main thread / virtual thread / platform thread: groups 24,647 / 24,647 / 24,647; IN
subqueries 18,987 / 20,551 / 17,631; lambdas 30,793 / 30,778 / 30,823; case chain in otherwise 12,331 / 12,331 /
13,707: the same within the JIT's own movement).

**Main answers far past 4,096 levels on every shape, and how far depends on the shape, the dialect and the JIT.**
Levels of JSON (a level of a shape is 1 to 4 of them), a default platform thread:

| shape | main ANSWERS, JIT: least .. most over the dialects that answer (levels of JSON) | shallowest StackOverflowError, JIT | interpreter alone: least answered / shallowest overflow | the shim's writer overflows at (JIT / interpreter) | Rust: bytes of stack a level, levels on 256 MB |
|---|---|---|---|---|---|
| groups | 12,327 (ClickHouse) .. 24,647 (Trino) | 12,359 (ClickHouse) | 1,343 (Postgres) / 1,347 | 15,431 / 3,743 | 3,523, 76,197 |
| calls of one argument | 15,399 (MySql) .. 24,647 (MongoDb) | 15,431 (MySql) | 2,303 (SQLite) / 2,311 | 30,855 / 5,879 | 1,907, 140,742 |
| case chain in otherwise | 5,613 (ClickHouse) .. 13,707 (Trino) | 4,619 (ClickHouse) | 1,035 (H2) / 1,055 | 11,243 / 2,947 | 3,523, 76,197 |
| selects in FROM | 8,199 (MariaDb) .. 18,977 (MongoDb) | 6,855 (MariaDb) | 1,261 (BigQuery) / 1,265 | 17,671 / 8,807 | 4,290, 62,565 |
| IN subqueries | 6,845 (ClickHouse) .. 17,631 (Postgres) | 4,103 (MariaDb) | 1,405 (BigQuery) / 1,409 | 13,735 / 5,367 | 4,546, 59,043 |
| CTEs in the body | 11,209 (H2) .. 20,553 (Trino); refuses at any depth: MongoDb | 11,241 (H2) | 5,353 (BigQuery) / 5,369 | 12,361 / 9,513 | 4,930, 54,446 |
| unions to the left | 20,551 (Postgres) .. 30,855 (MySql) | 16,391 (Databricks) | 2,743 (BigQuery) / 2,751 | 24,711 / 20,551 | 2,467, 108,803 |
| lambdas | 8,599 (MySql) .. 30,823 (MongoDb); refuses at any depth: H2, Postgres | 6,919 (ClickHouse) | 1,990 (SQLite) / 1,996 | 16,855 / 4,939 | 3,396, 79,050 |
| a delete's filter | 24,647 (DuckDb) .. 24,647 (Postgres); refuses at any depth: BigQuery, ClickHouse, Databricks, MariaDb, MongoDb, MySql, SQLite, Snowflake, Trino | 24,711 (DuckDb) | - | 15,431 / 3,743 | 3,523, 76,197 |
| an insert's query | 17,608 (DuckDb) .. 18,952 (Postgres); refuses at any depth: BigQuery, ClickHouse, Databricks, MariaDb, MongoDb, MySql, SQLite, Snowflake, Trino | 17,672 (DuckDb) | - | 17,672 / 8,808 | 3,940, 68,135 |
| NOT calls in a filter | 15,399 (ClickHouse) .. 22,407 (Trino) | 15,431 (ClickHouse) | - | 30,855 / 5,879 | 1,907, 140,742 |
| PLUS chain to the left | 12,967 (SQLite) .. 24,647 (MongoDb) | 12,999 (SQLite) | - | 30,855 / 5,879 | 1,907, 140,742 |
| PLUS chain to the right | 12,967 (SQLite) .. 24,647 (MongoDb) | 10,727 (ClickHouse) | - | 30,855 / 5,879 | 1,907, 140,742 |
| AND chain in a filter | 9,863 (SQLite) .. 16,455 (Trino) | 8,519 (SQLite) | - | 30,855 / 5,879 | 1,907, 140,742 |
| CONCAT chain | 27,399 (BigQuery) .. 37,895 (Trino) | 27,463 (BigQuery) | - | 30,855 / 5,879 | 1,907, 140,742 |
| case chain in then | 16,089 (SQLite) .. 26,445 (H2) | 15,369 (ClickHouse) | - | 19,497 / 8,817 | 1,684, 159,388 |
| case chain in condition | 16,089 (SQLite) .. 36,969 (H2) | 16,137 (SQLite) | - | 24,777 / 8,817 | 1,684, 159,388 |
| casts | 7,703 (SQLite) .. 12,327 (Trino) | 6,503 (ClickHouse) | - | 15,463 / 3,743 | 3,523, 76,197 |
| scalar subqueries | 16,391 (MariaDb) .. 35,247 (DuckDb) | 8,455 (SQLite) | - | 21,511 / 9,159 | 2,404, 111,646 |
| EXISTS in a filter | 8,199 (SQLite) .. 18,951 (Trino) | 8,231 (SQLite) | - | 16,519 / 5,367 | 4,546, 59,043 |
| CTEs in a definition | 26,407 (BigQuery) .. 41,095 (Trino); refuses at any depth: MongoDb | 24,775 (BigQuery) | - | 37,063 / 28,519 | 1,652, 162,515 |
| unions to the right | 18,951 (Databricks) .. 30,855 (MongoDb) | 16,519 (SQLite) | - | 24,711 / 20,551 | 2,467, 108,803 |
| joins to the left | 8,807 (MongoDb) .. 17,607 (Databricks) | 4,103 (H2) | - | 17,671 / 8,231 | 4,674, 57,427 |
| joins to the right | 10,279 (MariaDb) .. 17,625 (H2); refuses at any depth: ClickHouse, MongoDb | 10,311 (MariaDb) | - | 20,615 / 8,231 | 4,674, 57,427 |
| array types | 61,575 (BigQuery) .. 131,079 (Trino) | 61,703 (BigQuery) | - | 20,615 / 8,807 | 336, 799,705 |
| struct types | 393,223 (BigQuery) .. 393,223 (Trino) | none seen | - | none seen / none seen | 332, 809,149 |
| array literals | 8,183 (SQLite) .. 41,095 (Trino); refuses at any depth: BigQuery | 21,191 (Postgres) | - | 40,839 / 5,879 | 1,907, 140,742 |
| struct literals | 7,663 (BigQuery) .. 52,807 (MongoDb) | 24,583 (ClickHouse) | - | 61,831 / 23,191 | 1,444, 185,929 |
| struct reads | 8,199 (MySql) .. 24,647 (H2) | 8,231 (MySql) | - | 15,431 / 3,743 | 3,523, 76,197 |

- The least any dialect answers in a warmed JVM is 5,613 levels (case chain in otherwise, ClickHouse); the deepest
  ANSWER of a shape that recurses is 52,807 (struct literals, MongoDb), then 41,095 (array literals and CTEs in a
  definition, Trino) and 37,895 (CONCAT chain). The two type nests do not recurse in the renderer the same way:
  array types are answered to 131,079 levels and struct types to the search's cap (131,072 nested, 393,223 levels
  of JSON) with no overflow seen.
- **The JIT moves it**: the same cell overflows at different depths between rounds of one JVM (IN subqueries at
  DuckDb: 5,119 nested in the first round, 8,814 in the second and third; SQLite answered 4,096 nested once and
  then overflowed at 3,737). The table gives the deepest answered and the shallowest overflow over all rounds, so
  for one cell the two can cross.
- Six cells were left unfinished when the first run was stopped in its slow tail (array literals at BigQuery and
  SQLite; struct literals at BigQuery, ClickHouse, SQLite and Trino): their probes ended at the 120 s cap of a
  probe, not at the stack (main's time there is more than linear), so their "least" is a floor set by the clock.
- Main ANSWERS on 323 of the 348 cells; on 25 it gives its own refusal at any depth (a `DialectCapability` or an
  `IllegalStateException`: MongoDb's CTEs, the DML shapes at nine dialects, the right joins at ClickHouse and
  MongoDb, lambdas at H2 and Postgres, array literals at BigQuery). The table's columns are of answers; the TSV
  gives "ends properly" (an answer or such a refusal) for every cell.
- **In the interpreter alone (`-Xint`: the frames of a JVM that has compiled nothing) main overflows far earlier**
  (eight shapes): groups at 1,347 levels of JSON (Postgres), case chain in otherwise at 1,055 (ClickHouse), selects
  in FROM 1,265, IN subqueries 1,409, lambdas 1,996, calls of one argument 2,311, unions 2,751, CTEs in the body
  5,369 (the other 21 shapes were not run in the interpreter). So main's own depth spans 1,051 to 393,223 levels by
  shape, dialect and how warm the JVM is; a cold main
  already ends in `StackOverflowError` under today's 4,096 on seven of those eight shapes.

**The number the seam's counted limit must be at or above** is therefore not one number: the largest depth main was
seen to answer is 393,223 levels of JSON (struct types, every dialect, the search's cap: no limit found), 131,079
for array types, and 52,807 for a shape whose rendering recurses (all three ANSWERS). Today's 4,096 is under what main answers on every
one of the 29 shapes at every dialect, warmed; in the interpreter alone main's own least over the eight shapes run there is 1,051 levels (case chain in otherwise,
ClickHouse), under it.

**Five of the engine's 29 deep shapes never reach a renderer** (measured: `DepthMain`'s `load`): the three case
chains and the casts spell the reason `USER` (MirJson's word is `user`: main's reader AND Rust's refuse the text),
and the joins nested to the right are LEFT joins with `on: null`, which main's reader refuses (`LEFT requires an ON
condition`) and Rust's reader ANSWERS (`LEFT OUTER JOIN T AS t0` with no ON, measured natively): a difference of
the two readers on an input no planner writes, not listed before this round and not listed by it (the shape is the
fuzz engine's, `tests/support/fuzz.rs`; the engine's text is not changed here, so the lane digests stand). They are
measured above with the reason spelled `user` and the ON `t0.ID = 1`.

**The hand-off's own recursion** (measured). Under the swap
the tree crosses as JSON written by the overlay's `SeamMirJson` on the calling JVM thread. Warmed, its writer
overflows between 12,361 and 61,831 levels of JSON by shape (struct types: none seen), `Json.toCompact` from 13,735,
and `Json.parse` not at all up to the cap. In the interpreter alone the writer overflows at **2,947 levels** (case
chain in otherwise, a virtual thread), 3,743 (groups, casts, struct reads, a delete's filter) and 4,939 to 28,519 on
the others: under the seam's own 4,096 on four shapes. So a first call in a cold JVM with a tree of 3,000 to 4,096
levels can end in `StackOverflowError` inside the shim's writer where the seam would have answered: the class
main's own overflow has, and deeper than main's own interpreter gets on the same shapes (groups: main 1,347, the
shim's writer 3,743; case chain in otherwise: 1,055 against 2,947). Warmed, the shim's writer overflows under
main's renderer's most on 18 of the 27 query shapes (groups: 15,431 against main's 24,647), so between those depths the swapped
product ends in `StackOverflowError` (or, past 4,096, in the seam's depth refusal) where main answers: the depth
row of `listed-differences.tsv`, not ruled. No saved or suite input is near (the deepest frozen MIR is far inside
the limit: S2).

**What Rust needs** (measured natively, release, `sql-fuzz/s3.rust-stack.tsv`: each shape at the most levels
MirJson reads today, each dialect, the smallest thread stack on which the call ends properly, bisected to 1/64, a
child process a try): 332 bytes of stack a level of JSON (the type nests) to 4,930 (CTEs in the body, Snowflake);
the expression shapes 1,444 to 4,674.
- On an 8 MB main thread today's 4,096 levels already do not fit on 16 of the 29 shapes (they need up to 19.7 MB:
  natively the limit holds only on the big-stack thread the seam and the tests use; an 8 MB thread holds 1,701
  levels of the worst shape).
- On the library's 256 MB worker the stack holds 54,446 levels of the worst shape (CTEs in the body) and 57,427 to
  185,929 of the other recursing shapes: more than main's deepest answer on each recursing shape (the narrowest margins: CTEs in the
  body, main 20,553 against 54,446, and lambdas, 30,823 against 79,050, 2.6 times each; struct literals 52,807
  against 185,929), 799,705 of array
  types (main 131,079), and 809,149 of struct types (main at least 393,223). So ONE counted limit at main's largest
  (393,223) would not be held by the 256 MB stack on the recursing shapes (the worst needs 1.9 GB at that depth,
  inferred from the bytes a level): a limit above about 54,000 levels needs either a limit per shape, a larger or
  growing stack, or an iterative decode and rewrite.
- **Memory, not stack, is what a higher limit costs first.** `CommonSubexpressions`' memo is quadratic in nested
  subqueries: measured today at SQLite `query.renderStatement`, 511, 1,022 and 2,045 nested IN subqueries hold 419
  MiB, 1,633 MiB and 6,246 MiB resident and take 0.4 s, 2.0 s and 9.7 s (`sql-fuzz/s3.rust-memo.txt`; S2 measured
  10.5 GB at 2,044 before helper `tune`'s changes). At the depth main answers that shape (8,812 nested at
  Postgres, 17,631 levels) the same law gives 116 GB and 181 s (inferred), where main's Java shares the nested
  selects. The quadratic shapes (IN and scalar subqueries, EXISTS, selects in FROM, CTEs in the body) need the memo
  to hold references before the limit can rise to main's depth on them.

### The writer's cap (call 5, bound 1)

Main's writer is one `StringBuilder`. `rust/oracles/mir/SizeMain.java` walks a statement's length across the JDK's
limits one char at a time (a select of string literals whose statement is exactly N chars; `-Xmx24g`): DuckDb
`query.render` and `query.renderStatement` by one append and by sixteen, Postgres and H2 `query.renderStatement`
(210 runs, `sql-fuzz/s3.main-text-limit.txt`; at the limits with the text's hash, `s3.main-text-limit.at.txt`).

| tier | main answers up to (chars) | main ends at | main's error |
|---|---|---|---|
| Latin-1 alone (every char up to U+00FF; 'a' and U+00FF measured) | 2,147,483,645 | 2,147,483,646 | `OutOfMemoryError`: `Requested array size exceeds VM limit` / `Required length exceeds implementation limit` |
| a char above U+00FF (U+4E2D measured) | 1,073,741,822 | 1,073,741,823 | `OutOfMemoryError`: `Requested array size exceeds VM limit` / `Required array length <n> + <m> is too large` |

The same at every dialect, op and number of appends measured. (S2's 1,073,741,819 was the builder's capacity
plateau, three chars under the limit: main answers the three texts between.) The Rust writer now holds the same
limit (`writer::JAVA_TEXT_MAX_LATIN1`, `JAVA_TEXT_MAX_UTF16`): it counts what Java's builder would hold -- UTF-16
units, by whether a char above U+00FF was written, a wide char after more Latin-1 than a UTF-16 builder holds
ending the text (main's inflation there is read in the JDK's sources, not run: every text measured on main was of
one tier from its first char) -- and refuses a text of one char more, and no shorter one, with the new
kind `OUT_OF_MEMORY` (SEAM.md section 5), which the JVM's shim throws again as `OutOfMemoryError`. A write costs
one comparison until the text is past 1,073,741,822 bytes.

- Held at lowered limits by six unit tests (`writer::cap_tests`: U+00E9, U+00FF, U+0100, a char outside the BMP,
  inflation, one long write).
- Held at the real limits by `tests/dialect_text_cap.rs` (`//rust/lite-dialect:dialect_text_cap_test`, manual: 34.6
  GB resident, 88 s): at the limit Rust's text is main's BYTE FOR BYTE (FNV-1a 64 of the UTF-8, both sides:
  `88e97482bdd6aeaa` Latin-1 'a', `0e2b9720c00b29bb` U+00FF, `cc0d92c3a18635d7` U+4E2D), and one char more is
  refused. 4 of 4 pass (measured).
- The largest saved or suite answer is far under: the longest answer text of the 709,078 oracle lines is 6,242,954
  chars (H2 and Databricks; per dialect and tier in `sql-fuzz/s3.answer-max.tsv`), 172 times under the lower limit.
- The S2 input (oracle line 52 less one struct field, Postgres): at six levels Rust still answers main's 404,943,000
  bytes (`abdbf51a0ca92221`, 3.9 s); at seven and whole it is refused in 7.4 s and 9.2 s at 1.09 GB resident
  (measured, one call each on a busy machine), where it wrote 2.19 GB and on.
- Not measured: the bench's allocation counters after the change (`bench.py` records are the lead's); the cap adds
  no allocation (read).

### The pick's bound (call 5, bound 2), and what it does not close

`CarrierStrategies`' literal pick writes a literal array read at a computed position as a CASE of one WHEN an
element, the position once an element: a pick whose position is a pick multiplies (2 elements nested d times:
2^(d+1) - 2 arms). Main's Java builds each pick once and hands the same position object to every arm, so its tree
costs no memory; the passes after it and the writer walk every arm. Rust's tree holds its children by value: 1.7 KB
an arm (S2), the host's memory on fuzz case 366259 (65 levels).

Main, measured (`sql-fuzz/s3.main-pick.txt`; H2 `query.renderStatement`, a nest of LIST_AT of two integers; the
times are of a machine busy with other runs and vary 2.5 times between two takes):

| heap | levels | arms | main |
|---|---|---|---|
| `-Xmx512m` (core's own tests) | 22 | 8,388,606 | answers 205,520,884 chars in 27 s to 67 s |
| `-Xmx512m` | 5 x 20 in one statement | 10,485,750 | `OutOfMemoryError: Java heap space` after 34 s |
| `-Xmx512m` | 23, 24 | 16,777,214, 33,554,430 | `OutOfMemoryError: Java heap space` after 71 s, 127 s |
| `-Xmx4096m` (30 of the suite's targets) | 23, 24, 25 | to 67,108,862 | answers 411,041,780 to 1,644,167,156 chars in 54 s, 124 s, 226 s |
| `-Xmx8192m` | 26 | 134,217,726 | `OutOfMemoryError: Required array length 2147483644 + 7 is too large` after 492 s (the writer's limit above) |
| `-Xmx512m`, the nest folded away (`LIST_LENGTH` of a literal holding it) | 3, 10, 30, 65 | never written | answers `SELECT 1 ...` in 42 ms to 50 ms |

About 24.5 chars an arm at H2; the pick is also what Postgres, SQLite, MariaDb and MySql write for LIST_GET
(BigQuery not probed). ONE pick just over the bound (5 elements over 20 levels of 2: 10,485,755 arms) and the
22-level nest, at the 512 MB heap by dialect (`s3.main-pick.txt`, the last block):

| dialect | 22 levels (8,388,606 arms) | one pick of 10,485,755 arms |
|---|---|---|
| H2 (LIST_AT) | answers 205,520,884 chars | `OutOfMemoryError: Java heap space` after 28 s |
| Postgres (LIST_GET) | answers 205,520,884 chars in 23 s | `OutOfMemoryError: Java heap space` after 28 s |
| MariaDb (LIST_GET) | answers 213,909,494 chars in 5 s | `OutOfMemoryError: Java heap space` after 6 s |
| **SQLite (LIST_GET)** | **answers 2,363 chars in 25 s** | **answers 2,331 chars in 28 s** |

SQLite's answer is short at every depth: its pass over common subexpressions writes the shared position once
(Rust gives the same text, byte for byte by length, at 3, 10 and 16 levels: measured). So at SQLite main's Java
answers a pick of any size in time that doubles a level and in no memory.

**The bound**: `carrier::PICK_ARMS_MAX = 10,485,749`: one arm under the 10,485,750 of the smallest statement main
was seen to fail on at the 512 MB heap (five picks; one pick of 10,485,755 arms fails there too at H2, Postgres and
MariaDb; main answered 8,388,606 there). The count is a pick's own, not a statement's. A pick of more arms is refused as `java.lang.OutOfMemoryError`
BEFORE its position is copied again. Measured with it (`s3.main-pick.txt`, the Rust lines): case 366259 is refused
in 10.8 s at 14.3 GB resident (it held 50 GB after 25 s); 23 levels are refused in 9.3 s at 12.8 GB; 21 levels are
answered (102,760,436 bytes, main's length) in 50 s at 6.8 GB. The largest pick any oracle line asks for is 42
arms (`//rust/lite-dialect:dialect_differential_test` prints it and holds it under a hundredth of the bound; the
crash oracles: 0).

**It is derived from main's growth at the 512 MB heap of core's own tests (`_CORE_TEST_MEMORY_MB`; the suite's
heaps run from 256 MB to 8,192 MB, 30 targets at 4,096), and it is not main's limit.** Four things stay open, each
listed (`rust/oracles/mir/listed-differences.tsv`):
1. *Main at a larger heap answers what Rust refuses* (23 to 25 levels with 4 GB: the table). NOT RULED. Rust
   cannot follow with any bound: by value those trees are 29 to 114 GB (inferred from 14 GB at 22 levels).
2. *A pick main never writes in full*: one that a later fold drops (main answers at any depth in 50 ms), and
   every pick at SQLite (the table above: main answers 10,485,755 arms in 28 s at 512 MB, and deeper in time that
   doubles). Rust copies the position at every level and refuses past the bound (the folded nest from 23 levels,
   answering to 19 at 1.2 GB; SQLite's 10,485,755 arms after 1.3 s at 3.2 GB; measured). NOT RULED.
3. *Between 8,388,606 and 10,485,749 arms* main at 512 MB was not measured; Rust answers there if the host has 15
   to 18 GB (inferred).
4. The count is of the arms under CASE, call, cast and group nodes of the position (`whens_under`): a pick reached
   only through another node kind is not counted, so such a nest is not refused and still takes memory (none was
   built; case 366259, which goes through `tagged` nodes, is refused).
What closes 1 and 2 is the rewrite sharing an unchanged subtree, as main's does (lite-sql's tree; a later round or
the owner's ruling), not a bound. The earlier design of this round -- a bound at the writer's limit, counted before
the tree is made -- was built and dropped: it cannot fire before Rust has made 76 million arms (130 GB), and counting
arms at rewrite time refuses the folded-away class main answers.

### Full size, fourth run (Bazel, 2026-12-24, with both bounds; `sql-fuzz/full-4.seam.txt`, `sql-fuzz/full-4.c-boundary.txt`)

Both targets PASS at the full size for the first time (they failed in the three earlier runs on cases 366259 and
705427), `--test_env=LITE_FUZZ_SIZE=full`, one after the other, alone under `heavy.sh` on AC:

| | the seam | the C boundary |
|---|---|---|
| verdict | PASSED in 1,636 s | PASSED in 1,420 s |
| panics, aborts, hangs, calls past the memory bound, other failures | 0, 0, 0, 0, 0 | 0, 0, 0, 0, 0 |
| inputs answered whole | 732,474 (third run: 732,472) | 732,474 (732,472) |
| the children's most resident memory | 22,488 MiB (case 671299, DuckDb) | 14,232 MiB (case 366259, H2: the pick's refusal) |
| digest | `c4b6707a8a5636b6` (third run, red: `0e25f3762c1da162`) | `8b8c85db84d8f30f` (third run, red: `966ed7bb73c25829`) |

**The cases that moved** are three, by the new class's count (six refusals of `java.lang.OutOfMemoryError` at each
target, by dialect: Databricks 1, DuckDb 1, H2 2, Postgres 1, Snowflake 1; no other class is new):
- case 632276 (the decimal literal `1.01E+2147483647` written out in full) at Databricks, DuckDb, H2 and Snowflake:
  was a 6.4 GB answer at the seam and lite-ffi's `INVALID_ARGUMENT` at the C boundary; now the writer's cap at both;
- case 705427 at Postgres: was no answer in 120 s (the seam) and past the memory bound (the C boundary); now the
  writer's cap;
- case 366259 at H2: was past the memory bound at both; now the pick's bound.
The third run's and this run's printed counts differ by exactly that, at both targets (a diff of the two outputs'
count lines): 13 more calls (the two cases that used to be stopped are now asked to their end), 15 more refusals
(the six of `OutOfMemoryError` and 9 of `DialectCapability`), 2 fewer answers at the seam (case 632276's four
answers gone, 2 answers among the calls newly asked) and 2 more at the C boundary (where 632276 was lite-ffi's
`INVALID_ARGUMENT`, four rows gone); every other class's count is the same. Which of the two cases the 9 and the 2
belong to was not looked at, and no case was asked alone at the tip (the S2 scratch oracles the single-case tool
reads were deleted), so "exactly these three" rests on the counts and on the lane digests, which did not move
(`409472c7e0dad82a`, `308115430c5b4a92`: after the cap alone, after both bounds, and at the final tree, each run
recorded). There was no pinned full digest before (the earlier runs were red).
The recorded outputs mark the class "NOT A NAMED REFUSAL": both full runs were made before the engine's list of
SEAM.md's classes got the fourteenth (`tests/support/fuzz.rs` `NAMED`, edited while the C boundary's run was under
way, its binary already built). That the label does not move a digest is read (the digest hashes calls and
answers), not run: the lane holds no `OutOfMemoryError` refusal.

After each of the two source changes (Bazel, `//rust/lite-dialect:all //rust/lite-ffi:all //rust/lite-sql:all
//core_rust:seam_tests`, 10 of 10 pass each time): the differential 699,041 = 699,035 identical + 6 listed, 0
unlisted; the ops counts and the crash test exact; both lane digests unchanged.

## Round 4 (2026-12-24; stage S step S3 round 2, helper `depth`, branch `stageS-depth`): the depth limit above main's deepest answer

Same machine and JDK as round 3. "Measured" is a run recorded under `sql-fuzz/s3.*`, in
`rust/oracles/mir/depth-answers.tsv.zst` or in a named test; "inferred" is said where it applies. The earlier
sections' numbers are those rounds' and are not changed; where this round supersedes one it says so here.

### The limit

Until this round the seam read 4,096 levels of JSON and refused more as an `IllegalArgumentException`; main answers
far deeper (round 3: its deepest answer of a shape whose rendering recurses is 52,807 levels, struct literals at
MongoDb; then 41,095 and 37,895; array types 131,079 and struct types to that measurement's cap, 393,223, with no
overflow). Now (`rust/lite-sql/src/lib.rs`, `rust/lite-dialect/src/stack.rs`, `src/seam.rs`; SEAM.md §1, §2):

| | the seam reads | main's deepest measured answer (`depth-main.tsv`) | margin |
|---|---|---|---|
| levels of JSON outside a type's nesting (`MAX_DEPTH`) | 65,536 | 52,807 (struct literals, MongoDb, the engine's text) | 1.24 |
| levels of JSON in all (`MAX_JSON_DEPTH`; array, map and struct types) | 1,048,576 | 393,223 (struct types: the cap of main's measurement, no limit found); 131,079 (array types) | 2.67; 8.0 |

- **Refusal past it**: `java.lang.StackOverflowError` (kind `STACK_OVERFLOW`), main's own class for a tree too deep,
  with the message `a MIR nests more than 65536 levels of JSON outside its types` (or `1048576 levels of JSON in
  all`); the shim throws the class with those words.
- **The stack is the seam's own, not the caller's.** Every walk of the tree recurses (the tree holds its children by
  value); a level takes 332 to 4,930 bytes of stack in a release build (measured over the 29 shapes at 12 dialects,
  round 2's probe). `dispatch` counts the args' nesting: at most 4,096 levels on the C export's worker (256 MB), at
  most 128 on any other thread (taken for 1 MB), are answered in place; a deeper MIR is answered on a thread made for
  the call whose stack holds both limits at 3 times the measured most (2.1 GB reserved, committed as used). Type
  nests are counted by an iterative walk (`nests_past`) and read and written by the same recursion on that stack: 336
  bytes a level measured, 1,008 held. So **natively** (`lite_dialect::dispatch`, the public API) the answer is the
  same on a thread of 512 KB, on an 8 MB main thread and on the worker (MEASURED: `src/seam/tests.rs`
  `a_mir_nests_as_deep_as_mirjson_reads_it`: 65,536 levels answered and 65,537 refused on a 512 KB thread and on a
  256 MB one; `a_types_nesting_is_read_to_the_limit_in_all`). The dialect API under `dispatch` (a `SqlDialect` method
  called with a tree already built) recurses on its caller's stack, as before: a caller with a deep tree goes
  through `dispatch` or `stack::on_deep_stack`.
- **The JVM's side** (`core_rust/.../ffi/RustDialect.java`, `RustDialectProvider.java`): the hand-off's own
  recursions (`SeamMirJson`'s writer, `Json.toCompact`, the answer's reader) overflowed a 2 MB thread from 2,300 to
  20,544 nested (round 3). Each tree-taking method now runs its hand-off on the calling thread and, on a
  `StackOverflowError` that is not the library's refusal, once more on a thread of 2 GiB (`RustDialect.handed`); the
  generator and main's files are not changed. MEASURED under `--//core_rust:swap=//core_rust:sql`'s test group
  (`//core_rust:seam_tests`, `SeamDepthTest`, the shadow called on a thread of 256 KB, main's own dialect from
  main's jar on 2 GiB): 24,640 groups at Trino, 9,472 selects in FROM at Postgres and an 18,944-call CONCAT chain at
  Trino give main's text; 65,600 groups are refused `StackOverflowError` with the seam's words.

### Main's deepest answers, frozen and held

`rust/oracles/mir/depth-answers.tsv.zst` (MANIFEST's last section; taker `rust/oracles/mir/depth_answers.py` over
`DepthMain.java`'s new `handoff` and `answer`): for each of the 348 cells (29 shapes x 12 dialects) at the deepest
nesting main ended properly on, the args the SHIM hands the library for main's tree and main's own end on it (an
answer's byte count and hash, or its refusal's class and message); 162 texts, 700 MB plain, 90 KB compressed. The
engine's shape text is NOT what the shim sends (main's records make their own types: an integer literal is not
nullable whatever the text says, a struct literal's type is its fields'), and two differences showed only on the
shim's text. Held by `the_seam_answers_mains_deepest_answers` and `the_c_boundary_answers_mains_deepest_answers`
(in both mutation-test targets, lane and full), counts asserted:

| | cells |
|---|---|
| Rust's end is main's, byte for byte (an answer's bytes and hash; a refusal's class and message) | 322 |
| not asked: more than 8,000 MiB at main's depth (below) | 8 |
| refused for depth where main refuses the statement at any depth (a DML statement, 131,072 levels, 9 dialects x 2 shapes) | 18 |
| different | 0 |

**Found by it and fixed** (commit `a02cd01855`): a CONCAT of more than 100 parts at SQLite. Main writes it as a
concat of concats of 100 (`SQLite.concatParts`); Rust wrote one call (101 parts: main 553 bytes, Rust 537). No
saved or suite input has one.

### What is NOT closed (each a STOP item for the gate's lead; `rust/oracles/mir/listed-differences.tsv`)

1. **Struct and array literals at main's depth cannot cross the hand-off.** Each literal carries its derived type
   in the hand-off's JSON, so the text is as long as the square of the nesting: MEASURED 25,182,408 chars at 1,000
   nested struct literals and 100,364,408 at 2,000. Main answers 17,600 nested (MongoDb): 7.8e9 chars (inferred
   from the square), more than a Java String holds; the limit is near 9,250 nested (inferred). The frozen file holds
   both shapes at 1,000 nested (the same). Round 3's `shim` rows for these two shapes say otherwise and are suspect
   (not re-measured).
2. **Eight cells need more than 8,000 MiB at main's depth**, where main answers on a 2 MB thread
   (`sql-fuzz/s3.main-cells.tsv`): BigQuery selects in FROM (4,736 nested), scalar subqueries (4,240), EXISTS in a
   filter (5,132), IN subqueries (4,251), lambdas (5,136); MongoDb scalar subqueries (6,490), EXISTS (5,600), IN
   (5,594). Memory as the square of the nesting, about 775 bytes a pair of levels (IN at BigQuery: 1,746 MiB at
   1,496 nested, 6,940 MiB at 2,996). Cause, sampled then read: BigQuery's `select` holds a copy of each nested
   select while the ones under it are written (`modes_counted` returns `s.clone()`); MongoDb's
   `Subqueries::marker` keeps a copy of each subquery. Both files are the tuning helper's in this round: not
   changed here. With the memory the answer IS main's, byte for byte, at all eight (each alone on the frozen
   hand-off args, `sql-fuzz/s3.over-cells.txt`: 8,473 to 27,199 MiB resident, 4.9 to 22.6 s): the difference is
   memory alone.
3. **The limit bounds the stack, not the work.** At the limit itself (`sql-fuzz/s3.limit-cells.tsv`, 348 cells) all
   but the cells of `HEAVY_AT_THE_LIMIT` (`tests/support/fuzz.rs`, 37 cells of 10 shapes; `sql-fuzz/deep-shapes.tsv`'s
   last column) answer or refuse properly inside 20 s and 2,000 MiB. The heavy ones: passes whose work is the
   square of the nesting (CommonSubexpressions' identity of a select hashes everything under it: SQLite IN
   subqueries 266 s at 32,764 nested, 2.1 s at main's 4,096; ClickHouse and Snowflake more than 300 s on four
   shapes), the two copies of item 2, and answers of 0.9 GB and more (CTEs in a definition: every dialect's answer
   is the square of the nesting; main's too, inferred from its text at main's depth). These cells are not asked at
   the limit by the mutation test. All but one are above main's deepest answer, where main's JVM ends in
   `StackOverflowError`; the one is struct types at Trino (349,523 nested: 38 s, 1,022 MiB), a depth main was not
   measured at (its measurement's cap is 131,073 nested).
4. **The literal pick** (round 3's bound; this round's brief item 4: STOPPED with measurements, the bound and its
   listed rows unchanged). Which passes change a node under the pick's position after `CarrierStrategies` built it
   (`LIST_GET` of 2 elements nested 6 deep, a trace of every pass comparing the first pick's position before and
   after; scratch `runs/pick-passes.txt`): at H2 (9 later passes), Postgres (11) and MariaDb (9) NONE changes the
   tree at all; at SQLite `CommonSubexpressions` binds the repeated position (the pick is gone from the projection:
   672 bytes of SQL against 3,124 at H2). So sharing the position is not undone by a later pass on these inputs;
   what it needs is a tree that can hold one node under many parents (`Box` by value cannot: an `Rc` position, or
   a binding node, through `SqlExpr`, every walk and the writer), and main still WRITES every arm, so sharing
   closes the memory of a pick that is folded away or bound, not the time or the text of one that is written.
   Memory with the copies (H2, release, the pick folded away by a `LIST_LENGTH`: main answers in 50 ms at any
   depth): 41 MiB at 14 levels, 154 at 16, 304 at 17, 604 at 18, 1,203 at 19: doubling a level, about 1.2 KB an
   arm; written in full: 45, 167, 327, 655, 1,305 MiB for answers of 0.8, 3.2, 6.4, 12.8, 25.7 MB. With sharing a
   folded pick would be linear in the levels (inferred: main's shape).

### Depth: the mutation test's section

`sql-fuzz/deep-shapes.tsv` is regenerated (the columns changed; the old limit stays as a column). A shape has nine
cases at the lane size and ten at the full size, as before (a case's number seeds its mutation and its digest: the
count is kept so that every later case stays the case it was). Each of the 29 shapes is asked at 1, 16, 256 levels,
at half the old limit, at the old limit -1, +0 and +1 (the last was refused until this round and is answered now),
at the new limit (answered or properly refused; the heavy cells left out) and one past it (refused
`STACK_OVERFLOW` with the seam's words at every dialect); the full size adds the limit +10,000. The two cases at
and past the new limit are asked with every op at the full size and with ONE op a dialect at the lane size, turning
with the dialect and the shape (measured with every op: the lane took 741 s at the seam and more than 900 s at the
C boundary, against 182 s and 92 s before).

**The record of this round's mutation test: none.** The round's own full-size run was killed before it ended and
is VOID: no count, time or digest of it is kept. The first full-size run at the new limit that ended is round
5's trial, RED; the record at the new limit is round 6's ("The record", there), taken at `8973bd360f`.

## Round 5 (2026-12-28/29; stage S step S3 round 3, helper `pick`, branch `stageS-pick`): the literal pick shares its arms, as main's Java does

Round 3 bounded the pick (`carrier::PICK_ARMS_MAX`), round 4 measured why the bound could not go while lite-sql's
tree holds its children by value. This round changes the tree: **`PICK_ARMS_MAX` is gone**, Rust answers every cell
main's Java was measured to answer, with main's bytes, and what is still refused is refused where main cannot
answer at any heap. Earlier sections' numbers are as they were written; this section's are its own.

### The design, and why no saved answer can move

- **A list of arms that several CASEs hold.** `SqlExpr::Case.whens` is `lite_sql::Whens`: `Own(Vec<When>)` or
  `Shared(Arc<Vec<When>>)`. It dereferences to `[When]`; `==`, `Hash` and `Debug` are the slice's; a clone of a
  shared list is a count; a write through it copies it (`Arc::make_mut`). There is no new `SqlExpr` variant: every
  pass, the typing, `identity`, the codec and every dialect's writer read the same VALUE through the same type, so
  a shared CASE is, to all of them, the CASE it would be by value (the compiler checks the readers; brief's option
  (a)).
- **Only `literal_pick` makes one, and only past 4,096 arms** (`carrier::PICK_SHARED_FROM`; brief's option (c)). The
  largest pick of any saved or suite statement is 42 arms (counted by `dialect_differential_test`, asserted under a
  tenth of the threshold), so every saved and suite input takes the by-value path as before, allocation for
  allocation: `sql_bench_alloc mem` on all 84 input files of the tuning set (468 rows, bytes and allocations a call)
  is byte-identical to the base `0b252ac87b` (taken four times as the work went, the tip included).
- **The walk** (`rewriter::shared_whens`) hands a pass the arms of a shared list in a transient copy of the list
  (the arms' own nodes; the lists under them a count each): a walk that changes none drops the copy, one that
  changes an arm puts the copy in that CASE alone. A list is walked once a HOLDER, as main's rewriter walks its one
  position object under every arm: the same nodes in the same order, so a stateful pass (CommonSubexpressions'
  names, numbered raises, labels) sees what it would see by value.
- **Two readers take a shared list once**: the pre-scan (`Kinds::of`: a union) and CommonSubexpressions' pooled tree
  (`Dag::intern`, `subtree::find`: a node is its subtree's alone). Both are value-preserving by their definition;
  the second is why SQLite and BigQuery are faster than main here (below).
- **Held by**: (1) a seeded property test in the crate (`carrier/pick_tests.rs`: 600 statements of nested picks x 12
  dialects x `query.render` and `query.renderStatement`, every pick shared against none shared: 14,400 calls,
  14,002 answers and 398 refusals, each the same on both paths); (2) the whole differential, the crash test and both
  lane runs of the mutation test with `LITE_PICK_SHARED_FROM=0`, i.e. EVERY pick of every saved and suite input on
  the shared path: 699,041 = 699,035 identical + 6 listed, 0 unlisted, the lane digests the same two values
  (`130d11290dccf83b`, `96c566906da48780`); (3) main's frozen answers, next.

### Main's answers at the pick's nests, frozen (`rust/oracles/mir/pick-answers.tsv`)

36 cells, each main's Java (`rust/oracles/mir/DepthMain.java` `hash`: the render, then FNV-1a 64 of the text's
UTF-8 with no copy of it; main's jars by cquery, the flag `//core_rust:swap` unset, JDK 25.0.4) in a fresh JVM at
the cell's `-Xmx`, alone under `heavy.sh` on AC (2026-12-28 23:52 to 2026-12-29 01:10, load under 6). Rust beside it:
natively, release, one call a process, `/usr/bin/time -l` (the seam's entry on a 256 MB thread), at `d7fa0cb196`
(2026-12-29 02:40, load 3.4; the three 27-level rows 03:10 to 04:10, `1ccf308a31`). The test
(`fuzz::pick_answers`, at the seam and at the C boundary) asks the 12 rows of at most 200,000 arms in the lane and
every row with `LITE_PICK_ANSWERS_ARMS=all`: **36 rows: 31 the same, 3 answered where main's heap ended it
(with the chars main answers at a larger heap), 2 ended where main's writer ends, 0 different, at both** (778 s and
583 s, release, at `1ccf308a31`) (`sql-fuzz/s3r3.pick-record.txt`). The cells, main's lines and Rust's:
`sql-fuzz/s3r3.pick-cells.txt`.

| main's heap | dialect | nest | arms | main's Java: end | s | RSS MiB | Rust: end | s | peak RSS MiB |
|---|---|---|---|---|---|---|---|---|---|
| 512 MB | H2 | 2 elements x 16 levels | 131,070 | 3,211,252 chars `b2803230b26245bb` | 0.5 | 400 | the same bytes | 0.1 | 19 |
| 512 MB | H2 | folded away, 2 x 19 levels | 0 | 31 chars `3cf9086efe5da603` | 0.1 | 67 | the same bytes | 0.002 | 10 |
| 512 MB | H2 | folded away, 2 x 65 levels | 0 | 31 chars `3cf9086efe5da603` | 0.1 | 69 | the same bytes | 0.005 | 11 |
| 512 MB | H2 | folded away, 2 x 1,000 levels | 0 | 31 chars `3cf9086efe5da603` | 0.1 | 102 | the same bytes | 0.047 | 21 |
| 512 MB | Postgres | folded away, 2 x 65 levels | 0 | 31 chars `98a9ba64ed9d1d63` | 0.1 | 68 | the same bytes | 0.005 | 11 |
| 512 MB | SQLite | folded away, 2 x 65 levels | 0 | 27 chars `62b3086f9d3ccaf1` | 0.1 | 69 | the same bytes | 0.006 | 11 |
| 512 MB | MariaDb | folded away, 2 x 65 levels | 0 | 33 chars `00d001d8eaefe843` | 0.1 | 68 | the same bytes | 0.006 | 11 |
| 512 MB | H2 | 2 elements x 22 levels | 8,388,606 | 205,520,884 chars `a5046c8406190cfb` | 22.5 | 606 | the same bytes | 8.2 | 609 |
| 512 MB | H2 | 2 elements x 23 levels | 16,777,214 | `OutOfMemoryError: Java heap space` | 46.6 | 605 | ANSWERED: 411,041,780 chars | 17.2 | 1205 |
| 512 MB | H2 | 3 elements x 14 levels | 7,174,452 | 174,578,369 chars `5f6c741b666783d9` | 13.8 | 636 | the same bytes | 6.9 | 523 |
| 512 MB | H2 | 5 nests of 2 x 20 levels in one statement | 10,485,750 | `OutOfMemoryError: Java heap space` | 26.7 | 606 | ANSWERED: 256,900,980 chars | 10.5 | 772 |
| 512 MB | Postgres | 2 elements x 22 levels | 8,388,606 | 205,520,884 chars `fbfccbe3efbc241b` | 23.6 | 614 | the same bytes | 3.3 | 609 |
| 512 MB | Postgres | 2 elements x 23 levels | 16,777,214 | `OutOfMemoryError: Java heap space` | 47.2 | 617 | ANSWERED: 411,041,780 chars | 6.7 | 1205 |
| 512 MB | MariaDb | 2 elements x 22 levels | 8,388,606 | 213,909,494 chars `48e88ffbcfc653bb` | 4.9 | 601 | the same bytes | 1.7 | 641 |
| 512 MB | MySql | 2 elements x 22 levels | 8,388,606 | 213,909,494 chars `48e88ffbcfc653bb` | 5.7 | 599 | the same bytes | 1.7 | 641 |
| 512 MB | SQLite | 2 elements x 22 levels | 8,388,606 | 2,363 chars `6a1736ddfe2ea615` | 24.0 | 402 | the same bytes | 5.4 | 14 |
| 512 MB | SQLite | 5 nests of 2 x 20 levels in one statement | 10,485,750 | 10,793 chars `2a717f4b99593417` | 27.6 | 403 | the same bytes | 7.0 | 29 |
| 512 MB | BigQuery | 2 elements x 22 levels | 8,388,606 | 2,667 chars `4b7549d63cdb3c5d` | 4.2 | 370 | the same bytes | 4.6 | 14 |
| 4096 MB | H2 | 2 elements x 23 levels | 16,777,214 | 411,041,780 chars `74b03eac4ee7cd7b` | 48.6 | 1404 | the same bytes | 17.2 | 1205 |
| 4096 MB | H2 | 2 elements x 24 levels | 33,554,430 | 822,083,572 chars `19c540668f04ba7b` | 100.0 | 3032 | the same bytes | 33.1 | 2127 |
| 4096 MB | H2 | 2 elements x 25 levels | 67,108,862 | 1,644,167,156 chars `2d3ee0e46857fffb` | 209.7 | 4257 | the same bytes | 69.3 | 4783 |
| 4096 MB | Postgres | 2 elements x 25 levels | 67,108,862 | 1,644,167,156 chars `b3fead4d29658f1b` | 204.1 | 4263 | the same bytes | 27.9 | 4781 |
| 4096 MB | MariaDb | 2 elements x 25 levels | 67,108,862 | 1,711,276,022 chars `c4833d13604fd57b` | 41.2 | 4251 | the same bytes | 15.0 | 5037 |
| 4096 MB | SQLite | 2 elements x 25 levels | 67,108,862 | 2,684 chars `cf0c9f2e35a28caa` | 212.7 | 711 | the same bytes | 43.7 | 15 |
| 8192 MB | H2 | 2 elements x 25 levels | 67,108,862 | 1,644,167,156 chars `2d3ee0e46857fffb` | 207.9 | 5574 | the same bytes | 69.3 | 4783 |
| 8192 MB | H2 | 2 elements x 26 levels | 134,217,726 | `OutOfMemoryError: Required array length 2147483644 + 7 is too large` | 411.9 | 5572 | refused, `OutOfMemoryError`: the writer's cap | 122.4 | 2061 |
| 512 MB | H2 | 2 elements x 65 levels | 2^66 - 2 | no answer in 120 s | - | - | refused, `OutOfMemoryError`: the bound | 0.005 | 11 |
| 512 MB | SQLite | 2 elements x 65 levels | 2^66 - 2 | no answer in 120 s | - | - | no answer in 120 s | - | 11 |
| 4096 MB | Postgres | 2 elements x 23 levels | 16,777,214 | 411,041,780 chars `4d7c147eb5ca1ddb` | 47.9 | 1624 | the same bytes | 6.7 | 1205 |
| 4096 MB | H2 | 5 nests of 2 x 20 levels in one statement | 10,485,750 | 256,900,980 chars `4bd227c47582b18b` | 27.0 | 1113 | the same bytes | 10.5 | 772 |
| 512 MB | BigQuery | 2 elements x 16 levels | 131,070 | 1,941 chars `c11f5073c4cdd738` | 0.2 | 93 | the same bytes | 0.1 | 13 |
| 512 MB | MariaDb | 2 elements x 16 levels | 131,070 | 3,342,326 chars `4685129faa2d203b` | 0.2 | 147 | the same bytes | 0.030 | 19 |
| 512 MB | H2 | 2 elements x 27 levels | 268,435,454 | `OutOfMemoryError: Java heap space` | 836.9 | 605 | refused, `OutOfMemoryError`: the bound | 0.003 | 10 |
| 512 MB | BigQuery | 2 elements x 27 levels | 268,435,454 | 3,272 chars `434663dcee426687` | 146.3 | 371 | the same bytes | 142.5 | 16 |
| 512 MB | SQLite | 2 elements x 27 levels | 268,435,454 | 2,898 chars `54faf4bc780520b9` | 936.3 | 400 | the same bytes | 171.9 | 16 |
| 8192 MB | H2 | 2 elements x 27 levels | 268,435,454 | `OutOfMemoryError: Required array length 2147483644 + 4 is too large` | 848.6 | 6030 | refused, `OutOfMemoryError`: the bound | 0.003 | 10 |

Read across the settings (H2, 2 elements, `query.renderStatement`; the other dialects in the table):

| JVM setting | main's Java answers to | main's end one level on | Rust, natively |
|---|---|---|---|
| `-Xmx512m` (core's own tests) | 22 levels: 205,520,884 chars, 22.5 s | 23 levels: `Java heap space`, 46.6 s | the same bytes to 22 (8.2 s, 609 MiB); 23 to 25 answered too |
| `-Xmx4096m` (30 of the suite's targets) | 25 levels: 1,644,167,156 chars, 209.7 s, 4,257 MiB | (26: the next row) | the same bytes at 23, 24, 25 (17.2 s, 33.1 s, 69.3 s; 1,205, 2,127, 4,783 MiB) |
| `-Xmx8192m` (the suite's largest) | 25 levels, 207.9 s, 5,574 MiB | 26 levels: its StringBuilder, `Required array length 2147483644 + 7 is too large`, 411.9 s | 25: the same bytes; 26: the writer's cap, `OutOfMemoryError`, 122 s, 2,061 MiB |
| any | 27 levels: its StringBuilder at 8 GB (`Required array length 2147483644 + 4 is too large`, 848.6 s); `Java heap space` after 836.9 s at 512 MB. 65 levels (fuzz case 366259): no answer in 120 s here, in 1,800 s in round 2 | | refused before the nest is walked (the bound, below), main's class: 3 ms and 5 ms, 11 MiB |

**Memory.** Rust's peak is the tree (linear in the nesting: 10 to 21 MiB for a nest that is folded away or bound, at
any depth measured) plus the text it writes and the answer's JSON that holds it: 2.7 to 3.1 times the text's bytes
at the cells written in full (609 MiB for 206 MB of text, 4,781 to 5,037 MiB for 1.64 to 1.71 GB), against main's
resident set of 606 MiB and 4,251 to 4,263 MiB at the same cells with `-Xmx512m` and `-Xmx4096m`. So: main's order,
and 12% to 18% over main's resident set at the 25-level cells, where the answer is held twice (the SQL, and the answer's JSON with the
SQL escaped in it: 1,711,276,070 bytes) while the writer's own buffer is let go. Not reduced here: the second copy
is the seam's answer format, not the pick's.

**Time.** Rust is 2.0 to 7.3 times faster than main at the cells written in full and 3.9 to 4.9 times at SQLite
(22 levels: 5.4 s against 24.0 s; 25 levels: 43.7 s against 212.7 s); at BigQuery it is main's (4.6 s against 4.2 s). Before the
pooled tree read a shared list once, SQLite and BigQuery took 32.5 s and 32.4 s at 22 levels (`sample(1)`:
`Dag::intern`'s and `subtree::find`'s `shallow` texts, made an arm a holder).

### Re-run

```
# the lane (the 12 frozen rows of at most 200,000 arms are asked in both fuzz targets)
bazel test //rust/lite-dialect:all //rust/lite-ffi:all //rust/lite-sql:all //core_rust:seam_tests
# every pick of every saved and suite input on the shared path, the written text held to the bound's 14 chars an arm
bazel test //rust/lite-dialect:all //rust/lite-ffi:all --test_env=LITE_PICK_SHARED_FROM=0 --test_env=LITE_PICK_BOUND_AUDIT=1
# the record: every frozen row (release; 8 GB, 8 minutes, alone)
cd rust && LITE_PICK_ANSWERS=$PWD/oracles/mir/pick-answers.tsv LITE_PICK_ANSWERS_ARMS=all \
  cargo test --release -p lite-dialect --test dialect_fuzz the_seam_answers_the_literal -- --ignored --nocapture
# main's side of a row: rust/oracles/mir/pick_inputs.py (the input), DepthMain.java `hash` on main's jars at the row's -Xmx
```

### What is still refused, and where main stands there

1. **The writer's cap** (round 3; unchanged): a text past a Java StringBuilder's chars. 26 levels of 2 elements at
   H2 end there in 122 s here and in 412 s on main, the same class.
2. **THE BOUND, now at a count main provably cannot answer**: every dialect's `case_expr` writes an arm in 14 chars
   at the least (` WHEN ` c ` THEN ` b), so a nest of more than 2,147,483,645 / 14 = **153,391,688 arms** has no
   text a Java StringBuilder holds: main ends it with `OutOfMemoryError` at any heap, or does not end (measured at
   26 levels, 134,217,726 arms: still UNDER the count, ended by the cap; at 27 levels, the first nest over the count:
   its StringBuilder again, after 848.6 s at 8 GB; 65 levels: no answer). Rust
   refuses it with that class (crash-to-error) BEFORE walking it:
   - at the first walk of a pass that meets a shared list (`rewriter::shared_whens`), counting the arms over the
     DISTINCT lists (`arms_written`: a memo by list address; only the children every dialect writes in full are
     entered: an arm's condition and branch, an ELSE, an equality's sides, a cast's value, a group's inner: a
     lower bound of what is written);
   - on the tree the passes leave (`ansi::passed`, where a pass made a shared list on that thread: two
     thread-local reads a statement otherwise), so that no renderer scan is handed such a nest;
   - where a shared CASE is written (`ansi::expr`); with `LITE_PICK_BOUND_AUDIT` set (and in unit tests) the text
     it then wrote is asserted to be 14 chars an arm or more: green over the differential and the lane with every
     pick shared.
   Why a bound at all: without it the 65-level case gave no answer in 13 minutes at 4.7 GB resident and growing
   (`e8a63b89f1`, case 366259 asked alone); a shared list is walked once a holder, 2^66 arm visits. And why at the
   first meeting whoever holds the list: at `be210f53eb` 27 levels were refused only after 216 s (a pick's own
   list has one holder; the walk took it for unshared and walked the 26-level position under it).
3. **Not bounded: SQLite and BigQuery up to their CommonSubexpressions.** That pass binds the repeated position to a
   name, so the text is linear in the nesting (2,684 chars at 25 levels) and main ANSWERS at any heap, in the time
   of its walks (doubling a level). MEASURED ABOVE THE COUNT, at 27 levels (268,435,454 arms; the table's
   rows): main's BigQuery answers 3,272 chars in 146.3 s and Rust the same bytes in 142.5 s; main's SQLite
   2,898 chars in 936.3 s and Rust the same bytes in 172.1 s (16 MiB); both cross the hand-off at `-Xmx512m`. The passes of such a dialect up to and including that pass walk unbound
   (`rewriter::walks_bound`), as main's do; the tree it leaves is held to the bound as any other. At 65 levels main
   gives no answer in 120 s and neither does Rust (11 MiB, flat): the same end, a walk of 2^66 arms. (`be210f53eb`
   refused these nests past the count with a message about a long text: wrong, undone in `d7fa0cb196`.)
4. ClickHouse, Snowflake, Databricks and Trino write their own list read with the position twice: 65 levels end at
   the writer's cap after 2 GB of text, seconds each, as before this round (not the pick; not changed).

INFERRED, not measured: that no pass after the carrier's drops, unwalked, a nest of more than 153,391,688 arms
that main would then answer. (The fold that drops a nest, the `LIST_LENGTH` of a one-element literal, runs inside
the carrier's pass, before any walk meets the nest: measured at 65 and 1,000 levels, four dialects.)

### Through the JVM's hand-off: one level under main at 512 MB and at 4,096 MB (NOT RULED: a decision)

The same cells through the swapped product (`//core_rust:sql`'s overlay ahead of main's jars, by cquery, at
`d7fa0cb196`; the release library by `-Dlegend.lite.library`; `DepthMain` `hash`, a fresh JVM a cell;
`sql-fuzz/s3r3.pick-shim.txt`):

| JVM setting | main's Java answers to | the swapped product answers to | its end one level on |
|---|---|---|---|
| `-Xmx512m` | 22 levels (205,520,884 chars) | **21 levels** (102,760,436 chars, 3.4 s, 817 MiB resident) | 22 levels: `OutOfMemoryError: Java heap space` after 6.1 s (answered at `-Xmx1024m`) |
| `-Xmx4096m` | 25 levels (1,644,167,156 chars) | **24 levels** (822,083,572 chars, 26.0 s, 6,673 MiB) | 25 levels: `Java heap space` after 50.8 s (answered at `-Xmx6144m` and `-Xmx8192m`, 53.4 s, 8.2 and 9.3 GB) |
| `-Xmx8192m` | 25 levels; 26: its StringBuilder | 25 levels, the same bytes; 26: the writer's cap, `OutOfMemoryError` (84.3 s) | 27: the bound (6 ms) |

Every answer through the hand-off is main's, byte for byte (the hashes), and SQLite's and BigQuery's nests (22 and
27 levels at `-Xmx512m`, 25 at `-Xmx4096m`) and the folded-away nests are answered (84 to 141 MiB resident). The level lost is the hand-off's alone: the library
holds the text natively, and the JVM then holds the answer's bytes, the answer's JSON as a String and the SQL read
out of it at once -- about three texts in the heap where main's StringBuilder and its `toString` are two
(`com.legend.ffi.Lite` `take`/`answer`; read, not profiled). It is the class of the owner's ruling 66 (an answer the
hand-off cannot carry), but that ruling names the hand-off's byte limits, not the heap: listed as
`behaviour-through-the-hand-off`, NOT RULED (`rust/oracles/mir/listed-differences.tsv`). What would close it is a
hand-off that decodes the SQL out of the native answer without a second whole copy in the heap; that is
`core_rust`'s Java, not this round's.

### The mutation test

Lane size (Bazel, the four target groups, 10 of 10 pass at `d7fa0cb196` and at `1ccf308a31`, as committed and again
with `LITE_PICK_SHARED_FROM=0 LITE_PICK_BOUND_AUDIT=1`, the last time with `LITE_CSE_VERIFY=1` too): the differential 699,041 = 699,035 identical + 6 listed, 0
unlisted; the crash test and the ops counts exact; the lane digests UNCHANGED, seam `130d11290dccf83b`, C boundary
`96c566906da48780`. No lane case moved.

The cases that the removed `PICK_ARMS_MAX` refused, each asked alone at the full size (`LITE_FUZZ_ONLY`, at
`be210f53eb`; `sql-fuzz/s3r3.pick-full.txt`):

| case | input | before (round 3) | now |
|---|---|---|---|
| 366259 | a pick nested 65 times, H2 `query.renderStatement` | the pick's bound, 10.8 s, 14.3 GB | THE BOUND, 5.6 ms (the pilots of 2 to 5 as before) |
| 705427 | LIST_TRANSFORM nested 14 deep, Postgres | the writer's cap | a refusal in 6.1 s (not looked at further: no pick) |
| 632276 | the decimal `1.01E+2147483647` | the writer's cap | the writer's cap, 1.2 s (no pick) |

Full size, a helper's TRIAL at `d7fa0cb196` (the seam only; not a record; `sql-fuzz/s3r3.pick-full.txt`): **RED, 6 failures,
none of them a pick**: four calls with no answer in 120 s and one past the memory bound at MongoDb (cases 114159,
443199, 449159, 464799; 118959: `PARSE_INT` and other calls pumped 4,096 and 5,000 deep), one at DuckDb (case 546259,
24,585 MiB against the 24,576 a child may hold; a CASE pumped 4,096 deep through a condition). Asked natively in
release at the base `0b252ac87b` and at the tip, each of the three MongoDb calls probed ends the same way on both (case 114159:
133.5 s and 133.0 s, 3,128 and 3,127 MiB, the same answer; 118959: stopped at 40 GB after 7 s on both; 443199: no
answer in 200 s on both); the DuckDb call answers in 1.3 s at 50 MiB on both and passes alone under Bazel, so its
memory was the child's from an earlier case (not reproduced). They are depths the round-4 limit (65,536) lets
through and round 3's (4,096) did not: round 4's "What is NOT closed", item 3. The C boundary's full run was not
taken. Digest of the red run: `4b2142d0345a4916` (no green full run exists at this base to compare it with).

### Not closed / not done

1. The hand-off's heap (above): a decision.
1a. **A deep nest at SQLite or BigQuery is an unbounded walk** (a decision, too): round 3 refused every pick of more
   than 10,485,749 arms there in about a second; now such a nest is walked as main walks it, the time doubling a
   level (27 levels: 172 s at SQLite, 143 s at BigQuery; main 936 s and 146 s), with no end at 65 levels on either
   side. It is main's behaviour, at 16 MiB; a mutation-test case of that shape would be a call past the 120 s
   bound (none is drawn at the lane size; the full-size trial above met none). The alternative, a refusal past
   some count of arms, refuses nests main answers.
2. The full-size mutation test is red at the base for reasons that are not the pick's (above): the lead's.
3. Rust's memory at a nest written in full is about three times the text (the writer's buffer, grown by doubling,
   and the answer's JSON): main's order, 12% to 18% over main's resident set at 25 levels; not reduced.
4. 26 levels at H2 take 122 s to reach the writer's cap (main: 412 s): past the mutation test's 120 s on this
   machine if such a case is ever drawn (none is, at either size).
5. `arms_written`'s 14 chars an arm is a floor (H2 writes 24.5); a nest between 87,000,000 arms (the cap at 24.5
   chars) and 153,391,688 is refused by the cap after it was walked and written, not before.

## Round 6 (2026-12-29; stage S step S3 round 4, helper `close`, branch `stageS-close`): the full size green at the new limit, and the record

Round 5's trial left the full-size mutation test RED on six cases that are not picks. This round measures why,
closes them without moving an answer, and takes the record. Earlier sections' numbers are as they were written;
this section's are its own. Everything measured is in `sql-fuzz/s3r4.close-cases.txt` unless another file is named;
"inferred" is said where it is.

### The six cases, and what main's Java does on them

| case | input (the pump is through a call's first argument unless said) | failed in round 5's trial as | main's Java, default 2 MB stack (`-Xmx512m` and `-Xmx4096m`) |
|---|---|---|---|
| 114159 | `PARSE_INT` nested 4,097 deep, MongoDb | no answer in 120 s (`query.render`) | `StackOverflowError` in 10 ms |
| 443199 | `PARSE_INT` nested 5,001 deep, MongoDb | no answer in 120 s (`query.render`) | `StackOverflowError` in 9 ms |
| 449159 | `PARSE_INT` nested 4,091 deep, MongoDb | no answer in 120 s (`query.render`) | `StackOverflowError` in 9 to 11 ms |
| 464799 | `PARSE_INT` nested 4,097 deep, MongoDb | no answer in 120 s (`query.render`) | `StackOverflowError` in 9 to 10 ms |
| 118959 | `DATETIME_CANON_TEXT` nested 5,001 deep, MongoDb | past the memory bound (`query.renderStatement`, 29,200 MiB) | `StackOverflowError` in 10 ms |
| 546259 | a CASE nested 4,098 deep through a condition, DuckDb | past the memory bound (24,585 MiB) | `StackOverflowError` in 10 to 11 ms |

Main fails all six at its default stack, so none is an answer of main's that Rust owes; what Rust owed was an end
in the test's time and memory. Five of them Rust now ANSWERS where main's stack ends: that is the listed row "the
seam's depth limit" (`rust/oracles/mir/listed-differences.tsv`: between main's own overflow and the limit Rust
answers), no new row; the sixth, 118959, is the new bound's row. On a 1 GiB thread main answers 114159 after 291.5 s with Rust's text (1,199,668
bytes, fnv `22d5346d79219ebf`) and 546259 after 8.1 s (752 MiB), and gives no answer in 300 s on 443199 and 118959.
Within its stack main is itself slow on the first shape: `PARSE_INT` nested 1,000 deep is 4.2 s at main (the same
text as Rust's, fnv `6aa1e893a7475f2d`), 2,000 is `StackOverflowError`.

**Which commit.** None of `b4a0d473df`, `7977b3002e` (stageS-depth), `f52f64489d` (stageS-tune2) or the merged tip
`4cb68e4132` differs on shorter nests of the two shapes (release, natively, the same times and memory within
noise: `which.txt` in the cases file). The cases are pumps of x4,090, x4,096 and x5,000: round 3's depth limit
(4,096) refused them at once, round 4's (65,536) lets them through to passes whose work was never bounded. That
is round 4's "What is NOT closed", item 3, met by a drawn case.

### Cause 1: a raise site was found by a scan of deep equals (cases 114159, 443199, 449159, 464799)

A profile of the 2,000 nest (macOS `sample`, scratch `runs/sample.pi2000.tip.txt`): `ansi::site()` is Java's
`raiseSites` scan. Each new raise is compared with every site so far by `operands ==`, a deep comparison of a nest
against a nest: the cube of the nesting. Each site kept a copy of its operands whether or not the render hands
sites out (`query.render` does not): the square in memory. MongoDb's `guarded_parse` made its raise call, one more
copy of the operand, at every level before the level under it was written: the square again. It is main's
algorithm (main's 4.2 s at 1,000 levels).

The fix (`aa1badfa75`): `ansi::Sites` finds a site by its kind and the 128-bit identity of its operands' content
(`common_subexpressions::content_identity`, the pass's own hash). A statement's sites keep their operands and a hit
is confirmed by `==`; a text's render keeps none. Under `cfg(test)` and `LITE_CSE_VERIFY` both are checked against
the scan over the first 64 sites. The numbers are the scan's (the first site of an equal raise, else the next
number), the sites are handed to the statement instead of copied, and MongoDb's raise is made when it is written.

MongoDb, release, natively, one call a process, alone (ms of the call, peak resident MiB; the texts equal before
and after by fnv at every row):

| `PARSE_INT` nested | `query.render` before | after | `query.renderStatement` before | after | the statement's answer |
|---|---|---|---|---|---|
| 250 | 32 ms, 17 MiB | 9.6 ms, 5 MiB | 52 ms, 65 MiB | 29 ms, 59 MiB | 4.2 MB |
| 500 | 194 ms, 53 MiB | 16 ms, 7 MiB | 270 ms, 241 MiB | 100 ms, 212 MiB | 16.5 MB |
| 1,000 | 1,603 ms, 194 MiB | 49 ms, 10 MiB | 1,924 ms, 940 MiB | 409 ms, 825 MiB | 65.5 MB |
| 2,000 | 15,121 ms, 755 MiB | 193 ms, 17 MiB | 15,922 ms, 3,733 MiB | 1,598 ms, 3,270 MiB | 261 MB |
| 4,097 (case 114159) | 133 s, 3,128 MiB | 798 ms, 30 MiB | 157 s, 15.6 GB | 6.6 s, 13.7 GB | 1,093 MB |
| 5,001 (case 443199) | no answer in 200 s | 1,187 ms, 35 MiB | not taken | 19.7 GB, see below | 1.6 GB (inferred) |

- `query.render`: time was the cube (x9.4 from 1,000 to 2,000), is the SQUARE (x3.95 from 1,000 to 2,000, x4.1 from
  2,000 to 4,097); memory was the square, is LINEAR (about 6.5 KB a level). **Not linear in time**: one hash of
  the operand a level remains; at this rate the 120 s bound is reached near 50,000 levels (inferred).
- `query.renderStatement`: the answer holds every site's operands, so its bytes are the square of the nest: main's
  record (`RenderedStatement.sites`), not this side's choice. Time and memory are that answer's. At 5,001 levels
  the probe's own thread overflowed its stack reading the 1.6 GB answer back (the probe, not the seam), so that
  cell has a memory and no time. The mutation test does not ask this call at the full nest (its pilots' growth
  leaves it out); nothing bounds it. OPEN.

### Cause 2: `DATETIME_CANON_TEXT` writes its operand three times (case 118959)

`texts::composed()` (Java's `DateTimeCanonText.of`) writes the operand three times. Main holds one object under
three parents, so its memory is the nest's and its time 3^d; `SqlExpr` holds children by value, so Rust makes 3^d
nodes before any pass or the writer's cap can end it. Measured at MongoDb over a literal no dialect of BSON holds
(both sides refuse `DialectCapability` at the end), the same at all four commits:

| nested | Rust (tip) | main (`-Xmx4096m`) |
|---|---|---|
| 10 | 80 ms, 180 MiB | 0.1 s |
| 12 | 0.73 s, 1,594 MiB | 0.54 s |
| 14 | 6.5 s, 14,319 MiB | 4.1 s |
| 16 | stopped at 20.6 GB | 47.9 s |
| 20 | (the host's memory) | no answer in 300 s (MongoDb, H2, SQLite, DuckDb) |

Where both answer the text is the same: DuckDb at 14 levels, 564,390,293 bytes, fnv `e72458dd886a42e3`: main 47.4 s
at 1,940 MiB resident, Rust 9.6 s at 16,476 MiB.

**The bound** (`8973bd360f`, `texts::CanonNest`): a nest of 23 such calls, each in the first argument of the one
above it, is refused `OutOfMemoryError` before the expansion runs (0.1 to 7 ms). Why 23: the text grows by a
constant factor a level at every dialect (all twelve, 6 to 12 levels, over a literal and over a column): three
times at nine dialects, four times at Databricks, TWICE at SQLite and BigQuery, where CommonSubexpressions binds
the repeated parts. The least is BigQuery over a column: 2,064,790 chars at 12 levels, 504 a copy. That is 2,115
million chars at 22 levels, under a Java StringBuilder's 2,147,483,645 -- a nest main could answer, given days --
and 4,230 million at 23 (inferred from the measured factor). So 23 is the first nest no dialect of main's can
answer. Main's end there was NOT measured (about a day by its factor of three a level, inferred). The nest is
counted through argument 0 alone, the one the expansion reads: a first form counted any argument and refused the
lane's ladder cases 3486 and 3488 (`DATETIME_CANON_TEXT` of 2 and 3 arguments, nested through a later one, which
main answers at any depth); the lane digest showed it (`dd41fea31cd53b3f`), the two cases were named by
`LITE_FUZZ_CASES` before and after, and the form was corrected before the commit.

**What the bound does not close (NOT RULED, listed: a STOP item for the gate's lead).** Two windows under 23
levels, by the depth at which the dialect's text passes a StringBuilder (inferred from the measured factors: 12
levels at Databricks, where Rust's writer's cap does refuse; 15 or 16 at the nine dialects of factor three; 20 at
SQLite; 23 at BigQuery):
1. **Under that depth main answers and Rust needs the copies' memory**: 14 GB at 14 levels, the host's from about
   16. The answer is main's where Rust has the memory (DuckDb, 14 levels, above).
2. **From that depth to 22 levels main ends in `OutOfMemoryError`** after its walk (inferred; no answer in 300 s at
   20, measured) **and Rust does not refuse**: at 20 and 21 levels the probe was stopped at 30 GB after 6 s, at
   MongoDb, H2, SQLite and BigQuery. A crash where a proper error is owed. A bound per dialect (its factor and
   its chars a copy) would close this window; the one bound at 23 is the least that refuses nothing main could
   answer at any dialect. Which of the two is wanted is a decision.

Both are pre-existing and reached by no saved or suite input; the mutation test's ladders of this call are closed
by their answers' size at 9 levels (SQLite) and 12 (BigQuery), the only steps its outputs print, and neither
size's run met a pump of such a depth. Closing window 1 needs shared subtrees in `SqlExpr` (as the literal pick's
arms have since round 5) through the rewriter, CommonSubexpressions and the writer.

### Cause 3: the memory bound read a child, not a call (case 546259)

546259 alone is 10 calls and 0 failures at both targets; its DuckDb call is 1.2 s and 50 MiB in a process of its
own. The supervisor reads the CHILD's resident memory with `ps`, and that child had asked every eighth case since
case 0. That it held what earlier cases left -- freed, not given back to the host -- is INFERRED from those two
measurements, not observed (no child's memory was followed case by case); a child of 22,488 MiB was already seen
in round 3's fourth run, before this round's or round 5's changes, and the one thread-local set a walk keeps
(`kinds::SEEN`) is emptied before and after every walk (read). Now (`d8c58915df`, the engine only) a
child past the bound at a case that is not its first is ended as before and the case is asked again as the first
of a new child; that asking is its verdict. Each is printed (`asked again alone`). The record's seam run has
three: cases 358679, 502659, 671199 (25,289 to 25,344 MiB in their children). Alone (`LITE_FUZZ_ONLY`, the whole
test process with its oracles read): 12,152, 13,494 and 16,466 MiB at the seam, 8,792 to 11,762 at the C boundary,
0 failures. So these are large cases in their own right on top of 9 to 13 GB of a child's earlier cases; the C
boundary's run had none. The run's "most resident memory" is therefore a process's, cumulative over its cases, not
a call's. **This is a change of the test's rule, made by this helper: under the rule as it was, the seam's record
below has three calls past the memory bound.** Whether the re-asking stands is the lead's to rule.

### The six cases after, whole

Each asked whole at the full size (`LITE_FUZZ_ONLY`), at the seam and at the C boundary, before the commits were
split (the tree of `8973bd360f`): 0 failures, 10 to 19 calls, 27 to 45 s at the seam and 64 to 69 s at the C
boundary (the oracles' read included), 6.0 to 8.9 GB and 4.3 to 4.6 GB of process (`o1.log` in the cases file).

### No answer moved

After each of the two commits that touch `rust/lite-dialect/src` (`aa1badfa75`, `8973bd360f`; Bazel,
`//rust/lite-dialect:all //rust/lite-ffi:all //rust/lite-sql:all //core_rust:seam_tests` and the guard targets
`//rust/lite-guards:all //tools/guards:all //tools/ci:all //core_rust:all //rust/lite-base:all`: 43 of 43 pass each
time): the differential 699,041 = 699,035 identical + 6 listed, 0 unlisted; the ops counts exact (the printed table
byte-equal to the base's); the crash test passes; the lane digests UNCHANGED, seam `130d11290dccf83b`, C boundary
`96c566906da48780`. No lane case moved. Listed (`rust/oracles/mir/listed-differences.tsv`): the bound (error-only)
and the memory from 13 to 22 levels (behaviour, not ruled).

### The record (at `8973bd360f`, Bazel, alone under `heavy.sh` on AC, 2026-12-29 06:04 to 07:01)

Full size, `--test_env=LITE_FUZZ_SIZE=full --cache_test_results=no`, the seam then the C boundary
(`sql-fuzz/s3r4.close-full.seam.txt`, `sql-fuzz/s3r4.close-full.c-boundary.txt`); lane size five times, both
targets one after the other, `--cache_test_results=no` (`sql-fuzz/s3r4.close-lane.txt`):

| | full, the seam | full, the C boundary | lane, the seam (x5) | lane, the C boundary (x5) |
|---|---|---|---|---|
| verdict | PASSED in 1,369.8 s | PASSED in 1,109.0 s | PASSED x5, 101.3 to 103.5 s | PASSED x5, 89.8 to 90.9 s |
| panics, aborts, hangs, calls past the memory bound, other failures | 0, 0, 0, 0 (3 under the rule before `d8c58915df`: cause 3), 0 | 0, 0, 0, 0, 0 | 0 each run | 0 each run |
| `INTERNAL` answers | none: the target fails on one (not a printed count) | the same | the same | the same |
| inputs answered whole | 732,474 | 732,474 | 18,856 | 18,856 |
| calls | 3,201,328 | 3,522,295 | 274,048 | 282,365 |
| answers / refusals | 1,716,066 / 1,485,262 | 1,720,347 / 1,552,274 + 249,674 at the boundary | 236,771 / 37,277 | 236,874 / 39,105 + 6,386 at the boundary |
| refusal classes (with the NUL-marked ones) | 10 (29) | 10 (29) | 8 (20) | 8 (20) |
| digest | `9afabffe8d7db0ec` | `8269f20fe778dd6e` | `130d11290dccf83b`, five times | `96c566906da48780`, five times |
| engine time, 8 jobs | 1,367.4 s | 1,107.1 s | 99.0 to 101.2 s | 87.9 to 88.9 s |
| a child's most resident memory | 25,344 MiB (case 671199, asked again alone: see cause 3) | 10,903 MiB (case 632276) | 7,184 to 7,259 MiB (case 3484) | 3,297 to 3,298 MiB (case 3484) |
| cases asked again alone | 3 | 0 | 0 | 0 |

Both lane targets are under 5 minutes (104 s and 92 s of wall for the whole Bazel call at most). The full digests
are the first of a green run at the 65,536 limit: there is none to compare them with (round 3's fourth run,
`c4b6707a8a5636b6` and `8b8c85db84d8f30f`, was at the 4,096 limit; round 5's red trial was `4b2142d0345a4916`).
Against that red trial the seam's counts differ by the six cases alone: 6 more inputs answered whole, 84 more
calls, 74 more answers, 10 more refusals (`DialectCapability` +4, `IllegalArgumentException` +5,
`OutOfMemoryError` +1, the bound at case 118959's full nest); every other class's count is the same. The full size
was run once at each target, not repeated.

### Re-run

```
bazel test //rust/lite-dialect:dialect_fuzz_test //rust/lite-ffi:ffi_dialect_fuzz_test --cache_test_results=no
bazel test //rust/lite-dialect:dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_timeout=10800 --cache_test_results=no
bazel test //rust/lite-ffi:ffi_dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_timeout=10800 --cache_test_results=no
bazel test //rust/lite-dialect:dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_env=LITE_FUZZ_ONLY=114159 --cache_test_results=no
```

### Not closed / not done

1. `DATETIME_CANON_TEXT` nested 13 to 22 deep: Rust's memory where main answers, and no proper refusal where main
   ends in `OutOfMemoryError` (the two windows above): listed, NOT RULED; one bound or a bound per dialect is a
   decision.
1a. The re-asking of a case whose child was past the memory bound after other cases (cause 3) is this helper's
   change of the test's rule: the lead's to rule.
2. A nest of raises is still the square of its depth in time (`query.render`), and a statement's answer the square
   in bytes (13.7 GB of process at 4,097 levels; main's record). Neither is bounded by anything but the depth
   limit.
3. Main's end at 23 levels of `DATETIME_CANON_TEXT` is inferred, not measured (no answer in 300 s at 20).
4. A raise site's identity in a text's render is the 128-bit hash alone (no operands are kept to compare); the
   statement's is confirmed by `==`. The same trust as CommonSubexpressions' identity, with the same verification
   knob.
5. Three seam cases of the full size are 12 to 16.5 GB of process alone (358679, 502659, 671199: CASE and call
   pumps of x4,096 and more): under the bound alone, not profiled.
6. The cause of the residue (which earlier cases leave 9 to 13 GB resident in a child) was not looked for.

## Round 7 (2026-12-29; stage S step S3 round 5, helper `share`, branch `stageS-share`): Rust answers wherever main answers -- the shared operand, the eight cells, the three cases

Round 6 left three things where main's Java answers (or ends properly) and Rust needed the host's memory: eight
cells at main's own depth, `DATETIME_CANON_TEXT` nested 13 to 22 deep, and three cases the full size asked again
alone. This round measures main to its end on each, removes the copies, and moves no answer. Earlier sections'
numbers are as they were written; this section's are its own. Evidence: `sql-fuzz/s3r5.share-cases.txt`,
`sql-fuzz/s3r5.share-canon.txt`; "inferred" is said where it is. Main is `DepthMain` on main's jars, a fresh JVM a
call, the default 2 MB platform thread; Rust is release, natively, one call a process.

### A. The eight cells at main's depth: 8 to 27 GB were copies of what was only read

Round 4 listed eight cells of main's deepest answers that Rust was not asked (`OVER_MEMORY_AT_MAINS_DEPTH`).
Re-measured at the base (`c4820345ec`), each alone: four BigQuery cells were already linear (74 to 280 MiB:
`CommonSubexpressions`' memo no longer keeps a select); four were not.

| cell (nested, dialect) | main's answer | Rust at the base | after `7a847b27a3` |
|---|---|---|---|
| `EXISTS` in a filter x5,600, MongoDb | 1,249,085 chars `11b7323ca8d7d88e` | 4.2 s, 15,180 MiB | 0.03 s, 60 MiB |
| `IN` subqueries x5,594, MongoDb | 2,165,160 chars `bc3b1c2de45992db` | 7.2 s, 24,085 MiB | 0.05 s, 94 MiB |
| scalar subqueries x6,490, MongoDb | 1,395,469 chars `332af189b04e8128` | 9.1 s, 27,199 MiB | 0.04 s, 90 MiB |
| lambdas x5,136, BigQuery | 1,006,696 chars `6d3806f1d30f6d6d` | 18.2 s, 8,460 MiB | 15.8 s, 93 MiB (10.2 s at `ff1be37529`) |

The same bytes as main's at every one of the eight, before and after. Two causes, both a copy a level of a nest
that was only read: MongoDb's pipeline collected the subqueries of a select by cloning the expression each was
found in (`mongodb/pipeline.rs`: now gathered by reference, in the order they were marked, the count held to the
marks'); BigQuery's lambda body was cloned to substitute a parameter that mostly is not there
(`bigquery.rs::lambda_body`: a `Cow`, copied only where a parameter is substituted). The list
`OVER_MEMORY_AT_MAINS_DEPTH` is empty and its listed row is gone: the frozen deep answers are 330 the same, **0 not
asked**, 18 refused for their depth, 0 different, at the seam and at the C boundary.

### B. `DATETIME_CANON_TEXT`: main measured to its end, and the operand held once

**Main, per level, at three heaps** (`-Xmx512m`, `-Xmx4096m`, `-Xmx8192m`: the suite passes `-Xmx<memory_mb>m` and
no `-Xss`; `tools/junit/defs.bzl`, read). The three heaps ran beside each other and beside Bazel checks, so chars,
fnv and the error are exact and seconds are a direction. Rust beside it at `2819abe0e0`, taken while main's three
column-leaf JVMs ran (bytes, fnv and resident memory exact; its seconds and the ratios below a direction).
`query.renderStatement`;
the leaf is a timestamp literal where the dialect takes one, a column where it refuses 9 fraction digits.

| dialect (growth a level) | main at 512 MB | main at 4,096 MB | main at 8,192 MB | Rust |
|---|---|---|---|---|
| DuckDb (x3) | answers 13 (188,130,065 chars); 14: `Java heap space` after 52 s | answers 15: 1,693,170,977 chars `cf4a99c7d4b5d706`, 153 s, 4,259 MiB; 16: `OutOfMemoryError: Required array length 2147483639 + 10 is too large` after 491 s | 15: 166 s, 5,538 MiB; 16: the same error after 496 s | the same bytes to 15 (27 s, 4,853 MiB); 16: the writer's cap's `OutOfMemoryError` after 52 s |
| Databricks (x4) | answers 10; 11: `Java heap space` | answers 12: 1,795,162,045 chars `5e198d34e5d37754`, 26.5 s, 4,291 MiB; 13: `Java heap space` | 12: 26.7 s, 5,190 MiB; 13: `Required array length 2147483642 + 6 is too large` | the same bytes to 12 (19 s, 5,217 MiB); 13: the cap after 18 s |
| SQLite (x2) | answers 15 (112,446,949 chars, 165 s); 16: `Java heap space` after 541 s | answers 16: 224,959,294 chars `d423cfd942cd51bd`, 556 s, 1,127 MiB; 17: no answer in 1,800 s | 16: 557 s, 1,798 MiB; 17: no answer in 1,800 s | the same bytes to 16 (103 s, 759 MiB); 17: 450,009,614 chars in 309 s, 1,506 MiB |
| BigQuery (x2) | answers 18: 132,545,635 chars `e6d450734361ddef`, 980 s, 629 MiB; 19: no answer in 1,800 s | 18: 990 s; 19: no answer in 1,800 s | 18: 970 s; 19: no answer in 1,800 s | the same bytes to 18 (986 s, 808 MiB); 19 not taken |

So main's end under 23 levels is its text's size, or its heap where that is smaller: its StringBuilder at DuckDb 16
and Databricks 13 (`Required array length ...`), `Java heap space` one to two levels sooner at 512 MB, and time
alone at SQLite and BigQuery, where "no answer in 1,800 s" is the measurement's end, not main's (SQLite 17 was
taken beside other work: about 1,700 s alone, inferred from three times 556 s). The text is exactly
`A*k^levels + B` a dialect and a leaf (Rust's text at 5 to 8 levels, all twelve dialects; main's bytes wherever
both were taken), so the first level past a StringBuilder's 2,147,483,645 chars is 13 at Databricks, 15 or 16 at
the nine dialects of factor three **by the operand** (Snowflake and Trino pass it at 15 over the literal and at
16 over a column; 16 at all nine whatever the operand), 20 at SQLite, 23 at BigQuery. No depth a growth class is main's end for every
operand: the bound stays where it is, at 23, the one depth that refuses nothing main could answer, and under it
the end is what it is on main, the writer's cap.

**The copies.** Rust held the composition by value: three trees a level, 16,476 MiB at DuckDb 14 levels and the
host's memory from 16. Now (`9aa140d86a`, `b3e768eb57`): a call's arguments are `lite_sql::Args`, an owned list or
a list several calls share (`Args::Shared`, an `Arc`; the same 24 bytes, equal, hashed and printed as the owned
list; a write through a shared list copies it), as `Whens` is for the literal pick's arms. Where a tree holds a
nest of four levels or more (`texts::CANON_SHARED_FROM`; the deepest nest of any saved or suite input is 2, which
the differential prints and holds), every composition's root holds its arguments as a shared list, so the three
copies of an operand that is itself a composition are three headers over one list: main's one object under three
parents. The rewriter walks a shared list in a copy that lives for the walk (the pass sees the nodes it would see
in place, once a holder, as main's rewriter does) and, where a pass changes it, gives equal results back to the
holders as one list again (found by the list they were, held to `==`). `CommonSubexpressions` interns a shared
list once (`2819abe0e0`: SQLite 12 levels 12.1 s -> 1.6 s, main 5.1 s).

- Memory is the nest's and the text's: DuckDb 14 levels 16,476 MiB -> 1,623 MiB (the answer is 564 MB), SQLite 16
  levels 759 MiB against main's 1,127 to 1,798 MiB.
- No answer moved: the by-value path beside the shared one at twelve dialects, 3, 6, 9 and 10 levels, two leaves:
  96 cells the same bytes (unit test `a_shared_canon_nest_is_the_by_value_nest` holds the trees equal to 9
  levels); the whole check set green with every composition shared (`LITE_CANON_SHARED_FROM=0`) as at the
  committed threshold, the same lane digests; `sql_bench_alloc mem` byte-identical on all 72 doors at the
  committed threshold (below it the composition is by value, allocation for allocation).
- Time is three times a level on both sides (every holder is walked, as on main). Rust is 5 to 6 times faster
  than main at DuckDb, 1.4 times at Databricks, 5 times at SQLite, and **the same as main at BigQuery** (16 levels
  87 s against 69 to 82 s; 18 levels 986 s against 970 to 990 s): what is left there is the passes' walks of every
  holder through the copy.

Listed (`rust/oracles/mir/listed-differences.tsv`): the bound's row carries these measurements; the row "memory:
13 to 22 deep, Rust exhausts the host" is closed. What stands in its place is a heap row, NOT RULED: at a level
main's own heap ends (`-Xmx512m`: DuckDb 14, Databricks 11, SQLite 16) Rust answers natively. Through the JVM's
hand-off a 1.7 GB answer crosses into the caller's heap: that is the existing hand-off heap row (any answer of
that size) and was **not measured** for this shape.

### C. The three cases the full size asked again alone (358679, 502659, 671199)

| case | input | main's Java, every full call it has (`-Xmx512m`, `-Xmx4096m`, `-Xmx8192m`) | Rust before (`7a847b27a3`) | Rust after (`c0419c65ac`) |
|---|---|---|---|---|
| 358679 | `ERROR` nested 4,097 deep; Postgres, DuckDb `query.renderStatement` | `StackOverflowError` in 12 to 17 ms | 820,663 / 692,300 bytes, 1.6 s, 5,742 / 5,740 MiB | the same bytes, 0.36 s, 44 / 42 MiB |
| 502659 | `PURE_SPLIT_PART` nested 4,091 deep; H2, DuckDb `query.render` | `StackOverflowError` in 11 to 16 ms | H2 refuses (`DialectCapability`, 38 MiB); DuckDb 265,941 bytes, 1.9 s, 6,571 MiB | the same; DuckDb 0.02 s, 63 MiB |
| 671199 | `ERROR` nested 5,002 deep; DuckDb, SQLite `query.renderStatement` | `StackOverflowError` in 11 to 15 ms | 1,016,833 / 1,212,274 bytes, 2.4 s, 8,953 / 8,965 MiB | the same bytes, 0.5 s, 50 / 54 MiB |

Main answers none of them (its stack ends; `query.renderInline` and `passed` are not ops of the kept runner: not
measured), so these are the listed row "the seam's depth limit": Rust answers between main's overflow and its own
limit. The memory was again a copy a level: a sample of the Postgres call is 888 of 1,130 samples under
`Postgres::raise_on_row` <- `ansi::raised`, which writes a raise's message into a copy of the call's arguments --
the rest of the nest, at every level. Removed for every such copy at once: args nested past what an ordinary
thread's stack holds (`seam::deep`) have each call's list made `Args::Shared` where it stands when the query is
read (`rewriter::CallListsShared`: the list moved, nothing copied), so a copy of a nested call is a count.
**Bounded, not removed everywhere**: a tree an ordinary thread holds (4,096 levels of JSON on the FFI worker) is
read as it was, so `ansi::raised` still copies there -- about 2,000 nested raises at most, 1.4 GB (inferred from
the square).

### D. The three bench rows the record of 2026-12-29 loses

| row | record: Rust / Java | cause (measured) | after |
|---|---|---|---|
| large BigQuery/`query.renderStatement` bytes a call | 175,134 / 117,057 | by allocation site on the class's 20 statements, `CommonSubexpressions` holds 78,883 of the 85,905 bytes made under the render: `typing::children`'s list a node in `size` (21,040) and in the DAG's intern (12,530), a node's own text made anew for every node MET and grown by doubling (about 33,000), the key's list copied again (9,225) | **81,438.4** (0.70 of Java's; 760.6 allocations, was 1,334.6): `ff1be37529` -- children handed one by one, one text and one stack kept, a node found by hash and `==`, made once a DISTINCT node |
| small Snowflake/`query.render` p99 | 4,958 / 3,042 ns | the class's p99 is its costliest statement: statement 20, `JARO_WINKLER`, 4,563 bytes of SQL made by some sixty `format!`s around seven fresh names: 5,292 ns against the class's median 750 | statement 20 **2,000 ns**, the class's p99 2,500 (`2b42f89640`: the text made once as its pieces and names, written in one allocation) |
| small MongoDb/`query.render` p99 | 1,625 / 1,583 ns | statements 64 (`ASCII_CODE`), 63 (`CHR`), 58 (`JARO_WINKLER`): 1,667 ns each against the median 583 -- the 128-character table escaped and the texts joined from their pieces every call | the three under **800 ns**, the class's p99 1,084 (`2b42f89640`: the four texts that hold no argument are statics) |

The bytes are exact counters. The two p99 rows are per-statement medians of 2,001 renders taken beside other work
(`sql-fuzz/s3r5.share-cases.txt`): the ratios are the finding, the nanoseconds are not a record's. The exact survey
(`sql_bench_alloc mem`, the record's inputs, 72 doors x 2 counters) from the base to `2819abe0e0`: 30 rows moved,
**0 worse**; every BigQuery and SQLite door is smaller (large SQLite/`query.render` 103,923 -> 51,866 bytes).

### No answer moved (the checks, a commit at a time)

COMMON_S3's Bazel set in a pinned check worktree, through `heavy.sh` on AC, at each source commit `7a847b27a3`,
`9aa140d86a`, `b3e768eb57`, `c0419c65ac`, `ff1be37529`, `2b42f89640` (the guards with five of them, all but `ff1be37529`):
rc 0 every time; the differential 699,035 identical + 6 listed, 0 unlisted, at all twelve dialects; the crash test
green; the lane digests `130d11290dccf83b` (the seam) and `96c566906da48780` (the C boundary), unchanged; main's
deepest answers 330 the same, 0 not asked, 18 refused for their depth, 0 different; the literal pick's 12 asked
rows the same. `b3e768eb57` and `c0419c65ac` also with `--test_env=LITE_CANON_SHARED_FROM=0` (every composition
shared): the same counts and digests.

### The record: NOT TAKEN

The Mac went to battery at 11:15 on 2026-12-29, before the last three runs; `heavy.sh` starts nothing on battery.
**Not run**: the check set at `2819abe0e0` and at the tip (their library tests pass: 461 of 461; the exact survey
is byte-identical; the 96 by-value-against-shared cells are the same at `2819abe0e0`); the full size at both
targets; the lane five times; the narrow re-take of the touched doors and the record's thin wins, Java beside
Rust on a quiet machine (so the two p99 rows above are per-statement ratios, not re-taken rows, and the suspected
+3% of `b3e768eb57` on H2 and MongoDb `query.render`, seen twice in A/B runs under load, is neither confirmed nor
excluded: small H2/`query.renderStatement` calls_per_s_1t wins by 1.035 in the record). The number of cases the
full size asks again alone is therefore **not counted** (expected 0, inferred: the three it re-asked need 42 to 63
MiB now), and the re-ask rule (`d8c58915df`) is not reverted. Scratch `port-scratch/stageS/s3/share/RESUME.md`
lists the runs owed, in order, with their commands.

### Not closed / not done

1. Everything under "The record: NOT TAKEN".
2. BigQuery's canon nests take main's time, not less (the passes' walk of every holder through a copy of the
   shared list). A pass that leaves a shared list as it was could be told so once a list, not once a holder; that
   needs each pass's word that its walk of a subtree depends on the subtree alone. Not done.
3. `ansi::raised` still copies a raise's arguments in a tree an ordinary thread holds (C, above): about 2,000
   nested raises, 1.4 GB, inferred. The copy itself (a list made to replace one element) is not removed.
4. Through the JVM's hand-off the canon nest's large answers were not measured (the hand-off heap row).
5. Main's `query.renderInline` and `passed` on the three cases were not measured (the kept runner has neither op).

## Round 8 (2026-12-29; stage S step S4, helper `rule`, branch `stageS-rule`): the re-ask rule is gone -- two squares removed, a child ended between cases, and the canon nest's count

**Everything in this round was measured ON BATTERY, in low power mode, beside other work (load 20 to 46): direction
only, no number here is evidence. The AC re-run is owed** (`port-scratch/stageS/s4/rule/RESUME.md` holds the
commands). Rust is release, natively; memory is `phys_footprint` (peak) or `ps` rss as said.

**The rule.** Round 6's supervisor asked a case again alone when its child passed the memory bound after other
cases (`d8c58915df`); three cases of the full size needed it (358679, 502659, 671199). The rule is reverted
(`cb75febb40`): a case past the bound fails, wherever it stands in its child.

**The nine cases alone** (the three and round 6's six deep ones: 114159, 118959, 443199, 449159, 464799, 546259), a
process each at the base `3aab2e59de`: 79 to 122 MiB rss at the seam, 105 to 132 MiB at the C boundary, 0 failures.
None is heavy alone.

**Square 1: the C boundary's worker read deep args by value** (`eb09ad3fb2`). A thread that declares its stack
(the boundary's 256 MB worker) holds 4,096 JSON levels on the fast path, where call lists are by value and
`ansi::raised` (and the split-part writer) copy the rest of a nest at each level. A nest of raises, a declared
thread, peak footprint: 26, 92, 351, 1,381 MiB at 250, 500, 1,000, 2,000 levels; after, 5, 7, 11, 21 MiB
(SPLIT_PART: 29, 105, 404, 1,585 to 5, 8, 15, 30); 18 of 18 probed answers the same. `seam::dispatch` now reads
args nested past what an undeclared thread holds with shared lists, on the thread it is on.

**Square 2: DuckDb's `strftime` copied its operand** (`104cff8ee9`). Found by running one child of the full size's
job 1 from case 0: case 118919 (`pump x5000 through call args` over DATETIME_TO_TEXT, DuckDb `query.render`)
answered in 13 s with 10,748 MiB of footprint. The same nest natively: 29, 111, 434, 1,722, 6,861 MiB at 250 to
4,000 levels; after, 3, 5, 8, 15, 29 MiB, the same answers. `DuckDb::strftime` wrote each half of a format split
after `%n` through a list holding a COPY of the operand.

**The harness charged a case its neighbours' memory.** In that child (base binary), `ps` rss and footprint when a
case began against the case alone:

| case | the child, rss | the child, footprint | the case alone, rss |
|---|---|---|---|
| 114159 | 2,785 MiB | 293 MiB | 79 MiB |
| 118959 | 13,161 MiB | 4,572 MiB | 80 MiB |

(13,161 MiB is square 2's case 118919, 40 cases earlier.) Neither passed the bound in this run; the three cases
that did, in round 6's full-size run, were not re-run in their batch (battery). The supervisor now ends a child
BETWEEN two cases where it still holds more than 3,072 MiB ("The memory bound") -- isolation, not a second
asking -- and prints the children ended so. That is NOT the count of cases the old rule failed for their
neighbours' memory: that count is the difference in `MEMORY` failures between two full-size runs, one with
`LITE_FUZZ_RESIDUE_MIB=999999` (no child ended: the rule before this round, less the re-ask) and one at the
default -- owed on AC. A child ended between cases also hides what filled it: the neighbours that filled the
children before 358679, 502659 and 671199 are NOT identified (one such, case 118919, was a real square), and are
to be read off a sampled replay of jobs 1 and 5.

The rule, shown at the lane's first 2,500 cases (4 jobs, the tip's Bazel binary; battery):

| run | children ended between cases | the most a child was seen with | past the bound | digest |
|---|---|---|---|---|
| default (residue 3,072 MiB) | 0 | 2,586 MiB (case 2410) | 0 | `0b68db6bcf41de6f` |
| residue 300 MiB, bound 2,100 MiB | 39 | 1,814 MiB (case 2302) | 0 | `0b68db6bcf41de6f` |
| residue 300 MiB, bound 1,000 MiB, to case 2,304 | 5 | 1,149 MiB | 2 (cases 2302, 2303: `MEMORY`) | -- |

The same 2,500 cases answer the same (0 of 2,500 per-case hashes differ, `LITE_FUZZ_CASES`); a child that is not
ended between cases was seen at 2,586 MiB where the other run's children were seen at 1,814 at most (one-second
samples of two runs: with the bound at 2,100 the first run's child was past it at case 2410 and the second's was
never seen past it); and a case whose own memory is past the
bound fails, asked once. At the lane's own size and the default residue no child is ended (0, both targets), and
the lane digests are `130d11290dccf83b` and `96c566906da48780`. NOT YET MEASURED at the full size: the count
there, and the three cases in their batch.

The nine cases and case 118919 alone at the tip (`94fd987d88`), the seam: 66 to 105 MiB rss, 0 failures.

**The canon nest's count** (`fed9d962b2`, `16b6c8884c`; the coordinator's call 5). A column of the statement's own
select that is 16 `DATETIME_CANON_TEXT` calls or more, each directly the first argument of the one above, is
refused before the walk with the writer's cap's own refusal, at the ten dialects that bind no repeated part: a
level is three copies of its operand and 98 chars or more (148 the least read off the real text, DuckDb), so n
levels are 50 * 3^n - 49 chars at the least -- 717,445,301 at 15 (never refused), 2,152,336,001 at 16. The first
form counted a nest anywhere and was wrong: a subselect's column the outer select never reads is dropped by
SelectMerge at five dialects, where main answers a short statement; the count is held to the root select's
columns, and elsewhere the walk and the bound of 23 are as they were. Listed
(`rust/oracles/mir/listed-differences.tsv`, the row `bound`), with what the count does not know: an operand the
dialect refuses is refused as the text past the cap from 16 levels, not with main's DialectCapability.

## Round 9 (2026-12-29; stage S step S4, helper `types`, branch `stageS-types`): a type crosses the hand-off once

**Every number of this section was taken ON BATTERY with the machine in use: direction only, none is evidence.**
The runs owed on AC are listed at the end. Evidence: `sql-fuzz/s4.types-ladder.txt`, `sql-fuzz/s4.types-cells.txt`.

### The cause

Round 4's item 1 (the listed row `depth: a nest of typed struct or array literals`): main's `SqlTyping.structLitType`
and `arrayLitType` make a literal's type from its children's type OBJECTS, so a nest of n literals holds n type
objects in main's heap; MirJson writes a type in place at each use, n(n+1)/2 type objects of text; and lite-sql's
`SqlType` owned its children (`Box`, `Vec`), the same square in Rust's tree.

Measured at the base (`3aab2e59de`), the swapped class path, no `-Xmx` (16 GiB ergonomic heap), struct literals at
MongoDb, peak resident of the JVM: 1,103 MiB at 1,000 nested; 4,049 at 2,000; 8,917 at 3,000; 18,024 at 4,000;
26,845 at 5,000; 32,924 at 6,000 -- **all six answered**. Array literals at Trino: 1,872 MiB at 2,000; 6,623 at
4,000; 14,073 at 6,000. **The failing depth at the suite's heap was NOT reached** (it is above 6,000; the runs past
it need 40 to 60 GB resident and were not made on battery). **The failure's kind** was measured with the heap cut to
`-Xmx4g`, 5,000 struct literals: `java.lang.OutOfMemoryError: Java heap space` in `SeamMirJson.type` (the writer's
maps), before any text exists. Round 4's "about 9,250, the String's limit" was an inference from the text's length;
the heap ends first (inferred: the writer's maps are several times the text).

### What changed (three commits)

1. `lite_sql::SqlType` shares its children (`Arc<SqlType>`, `Arc<[StructField]>`, `Arc<[TaggedSlot]>`).
2. The seam's **type table** (`rust/lite-dialect/SEAM.md` section 2): `"types": [...]` beside the MIR, a use is
   `{"_type":"ref","n":k}`, only a type that holds a type that holds types is tabled, by identity on both sides. A
   request without `types` is read and answered byte for byte as before (the oracles, the fuzz corpus).
3. The shim (`SeamMirJson` generated with two more anchors; `RustDialect.handed`, `asked`).

### After (the swapped product, no `-Xmx`)

| | main | swapped | swapped JVM's peak resident |
|---|---|---|---|
| 17,600 struct literals, MongoDb | 123,327 chars | the same bytes | 387 MiB (6,000 nested: 228 MiB, was 32,924) |
| 20,544 array literals, Trino | 143,849 chars | the same bytes | 331 MiB |

The hand-off's text is linear (`SeamDepthTest.theHandOffsTextOfANestOfTypedLiteralsIsAsLongAsTheNest`: under 400
chars a literal; natively 17,600 struct literals at MongoDb are 132 ms and 127 MiB).

**Each dialect at main's own deepest answer of both shapes** (`s4.types-ladder.txt`; one JVM a cell): 18 cells the
same bytes as main -- struct literals at DuckDb, H2, MariaDb, MySql 13,696, Postgres 12,320, Databricks and Snowflake
8,192, MongoDb 17,600; array literals at DuckDb, H2, Trino, Databricks, MongoDb 20,544, Postgres and MySql 13,696,
MariaDb 13,184, ClickHouse 12,320, Snowflake 11,200. **6 cells NOT ASKED** (main's own Java takes minutes there and
did not end in 600 s cold at the first): struct literals at Trino 8,576, SQLite 2,997, ClickHouse 6,163, BigQuery
2,552; array literals at SQLite 4,088, BigQuery 4,088.

**The other shapes through the hand-off at main's deepest** (`s4.types-cells.txt`): all 348 cells of
`rust/oracles/mir/depth-answers.tsv.zst`, the frozen text read into main's tree and asked of the swapped dialect
on a platform thread: **330 the same bytes as main's frozen answer, 18 refused by both** (the listed row: a DML
statement past the limit at a dialect that spells none), **0 that do not answer**. Four took more than 120 s on
battery and were asked again alone: EXISTS at ClickHouse 5,131 (212 s), IN subqueries at ClickHouse 3,419 (57 s),
lambdas at BigQuery 5,136 (38 s), joins to the left at MongoDb 8,800 (9.5 s; 583,726,116 bytes of answer): time, on
battery, not attributed (round 4 lists these cells' work as the square of the nesting natively).

The committed differential: `//core_rust:seam_tests` `SeamDepthTest` -- ten rungs of struct literals to 17,600 at
MongoDb and ten of array literals to 20,544 at Trino, main's own class against the shadow, byte-equal; five more
cells at other dialects' deepest; `passed` at both deepest (the tree back through the answer's table equals main's);
`lite-dialect/src/seam/tests.rs` natively.

### What is left (listed)

(Round 10 removes this bound and takes the AC runs owed below.)

**A placed bound, NOT RULED**: a table entry is counted as the type it stands for written in place, and one standing
for more than 2^26 type objects is refused (`IllegalArgumentException`). Only a type held twice or more a level
reaches it (2^n type objects from n records); main holds such a type and answers (40 levels at MongoDb answered; the
swapped product refuses at entry 24: `SeamDepthTest.aTypeThatHoldsOneTypeTwiceALevelCrossesToTheTablesBound`).
Before the table such an input could not cross at all. The bound is there because lite-sql's passes and writers walk a
type by value where they hash or spell it; whether they could be made to walk a shared type once was not looked at.

### Checks, and what is owed on AC

On battery, loaded (Bazel through `bzone.sh`): `lite_sql_test`, `lite_dialect_test`, `lite_ffi_test`,
`ffi_fuzz_test`, `guards_test`, `generators_test`, `seam_tests` pass; `dialect_fuzz_test`'s digest is
`130d11290dccf83b` (unchanged). **Timed out, not observed**: `dialect_differential_test`, `dialect_crash_test`
(its 31 other tests passed, all crash classes held; the one left running was
`a_query_nested_past_the_hand_offs_depth_limit_is_refused_by_the_seam`, which passes alone in 167 s on the loaded
machine, its time in the test's own building of its text: sampled), `mir_round_trip_test`, `ffi_dialect_fuzz_test`
(so the C lane's digest `96c566906da48780` was not seen). Owed on AC, in order: COMMON_S3's set at each of the
commits; the failing depth at the base (struct literals 7,000, 8,000, 9,000 at MongoDb; array literals 8,000, 12,000,
16,000 at Trino, the base's class path and library); the ladder with its six cells; the 348 cells again. Commands:
`port-scratch/stageS/s4/types/RESUME.md`.

## Round 10 (2026-12-29; stage S step S4, helper `ops`, branch `stageS-ops`): the 13 ops the test did not ask, and the tests Bazel did not run

Every number here is MEASURED on AC under `heavy.sh` through Bazel unless it says cargo, read or inferred; the machine was
shared with two other helpers' heavy runs (load 7 to 24), so the times are loaded times. Evidence:
`sql-fuzz/s4.ops-lane.txt`, `sql-fuzz/s4.ops-cases.txt`.

### The hole

`tests/dialect_fuzz.rs`'s `the_engine_names_the_seams_dialects_and_ops` asserts `fuzz::OPS == seam::OPS`. It is not
ignored; both fuzz targets passed `--ignored`, so no Bazel lane ran it, and under cargo it was red: the engine named
31 ops, the seam exports 44. The 13 were asked by no case of their own (a bent call's "another op" drew from the
31), so item 4 of the bar did not cover them.

| op | what it takes (`args`) | missing since |
|---|---|---|
| `inlineRows` | `{"payload": <a deliver payload>}` | `7dc5e1c4fa` (2026-12-23) |
| `quotedIdentifier` | `{"name", "quote"}` | the same |
| `operandsInAQuery` | `{}` | the same |
| `ddlSpelling.engineText` | `{"type": <a column type: plain, sized or scaled>}` | the same |
| `ddlSpelling.unspelled` | `{"kind"}` | the same |
| `h2.settings` | `{"settings": [[name, value], ...]}` | the same |
| `h2.freedByTheEngine` | `{}` | the same |
| `duckdb.joinCondition` | `{"kind", "on": <a MIR expression>}` | the same |
| `catalogModel.database` | `{"path", "schema", "table", "columns"}` | `79ce25ee49` (2026-12-29) |
| `catalogModel.several` | `{"path", "tables"}` | the same |
| `catalogModel.copyConversions` | `{"columns"}` | the same |
| `catalogModel.ident` | `{"name"}` | the same |
| `catalogModel.sqlIdent` | `{"name"}` | the same |

The first eight entered `seam.rs` in `aa62863371` and the test was born in `c13260fd35`, both on 2026-12-23 on
parallel branches: the lists differ from the merge that first held both, `7dc5e1c4fa`. The five `catalogModel` ops
are round S4's (`79ce25ee49`, helper `catalog`, which found the red test).

### The later ops' cases

`fuzz::OPS` is the seam's 44; `OPS_UNTIL_S4` = 31. Every case of before is made from the first 31 alone and keeps its
number; the later ops' cases are numbered AFTER them (`Plan::before`), read files of their own (`LITE_OPS_ORACLES`:
`ops-arms`, `ops-suite-side`, `ops-suite-hostops`, `ops-derived`, `ops-catalog`, main's own answers with the args
main was asked) and teach the pool nothing. A case's share of the digest is a function of its number and its
answers, and the digest is the sum of the shares, so no earlier case can move.

- **fixed**: 13 ops x 12 dialects x 6 variants (40 at the full size). Variant 0, at a dialect main answered the op
  at: main's own lines there (the first 4 of each of the oracles' names for the op), configuration and args as main
  was asked, **each of which must be answered** (a `SEED` failure otherwise); elsewhere a seed as the oracle holds
  it. Variant 1: `{}`. The others: a seed mutated at the tree or at the text, as a template's is.
- **the ops oracles' lines** (18,849 of the later ops in the five files; the lane takes every 48th and the first
  of each dialect, op and kind: 460): mutated once, asked at its dialect and at another, the unmutated ones at a
  third; one in eight bent into a call the shim does not make, the other op drawn from all 44.
- per later op the run prints its calls, its answers and how many were main's own lines, and a run of the size
  fails where an op answered none of them (the op's body not entered).

`LITE_FUZZ_FROM=later` asks the later cases alone (a look; 3 to 5 s under cargo).

### Measured (the lane size, both targets, at `960adb491b` and again at `285c8e7f37`)

| | the seam | the C boundary |
|---|---|---|
| base `5759cc9842`: inputs, digest | 18,856, `130d11290dccf83b` | 18,856, `96c566906da48780` |
| tip: inputs | 18,856 + 1,396 = 20,252 | the same |
| tip: digest, **seven runs equal at `960adb491b`, six (the seam) and seven (the C boundary) at `285c8e7f37`** | `5c8b5632c302e3d8` | `966d1354b8f650dd` |
| panics, aborts, hangs, past the memory bound, other failures, INTERNAL | 0, 0, 0, 0, 0, 0 | 0, 0, 0, 0, 0, 0 |
| the 18,856 earlier cases' per-case lines (`LITE_FUZZ_CASES`), base against tip | **0 moved** (byte-identical) | **0 moved** (byte-identical) |
| tests of the file run by the target | 5 (3 before) | 4 (3 before) |
| the engine's time on 8 jobs: base (one run) / tip (seven runs), loaded | 139 s / 134 to 152 s | 135 s / 126 to 145 s |

The later ops, the seam (the C boundary's answers are within 2 of these; its calls are more by its boundary asks):

| op | calls | answers | of them main's own lines |
|---|---|---|---|
| `inlineRows` | 159 | 88 | 48 |
| `quotedIdentifier` | 93 | 36 | 4 |
| `operandsInAQuery` | 77 | 6 | 3 |
| `ddlSpelling.engineText` | 96 | 29 | 13 |
| `ddlSpelling.unspelled` | 79 | 16 | 4 |
| `h2.settings` | 78 | 9 | 4 |
| `h2.freedByTheEngine` | 74 | 3 | 1 |
| `duckdb.joinCondition` | 158 | 28 | 7 |
| `catalogModel.database` | 517 | 20 | 8 |
| `catalogModel.several` | 170 | 13 | 9 |
| `catalogModel.copyConversions` | 243 | 63 | 21 |
| `catalogModel.ident` | 218 | 100 | 49 |
| `catalogModel.sqlIdent` | 81 | 29 | 4 |

**The later ops showed nothing AT THE LANE SIZE** (460 of their 18,849 lines, 6 of the 40 fixed variants): no
panic, abort, hang or INTERNAL, and no refusal class SEAM.md does not name (`NOT A NAMED REFUSAL`: 0 lines, base
and tip). Against the base's the tip's classes gain three, each of one call: `DialectCapability[NUL-in-message]`
at BigQuery, H2 and Postgres -- a refusal whose message carries a NUL of the input, the class SEAM.md section 5
escapes at the C boundary, until now seen with `IllegalArgumentException` alone. The
ops that take no args or a small closed object (`operandsInAQuery`, `h2.freedByTheEngine`, `h2.settings`) answer
few of their mutated calls: most mutations of `{}` are refused at the reader, before the op (read from the classes,
`IllegalArgumentException`); their bodies are entered by main's own lines and by the mutations that keep the shape.

An intermediate pair, `876ee8514cdda1d1` / `8a1ec2bff638ff60` (six runs equal at `0db98716ea`), is of the commit
before the variant-0 hold: there the "as main was asked" hold met 9 asks and none of 7 ops (cargo). It is not a pin.

No file under `src/` changed. At `960adb491b`: `//rust/lite-dialect:all //rust/lite-ffi:all //rust/lite-guards:all`
8 of 8 pass (`dialect_differential_test`: the ops table TOTAL 215,858 lines, 215,839 seam identical, 0 unlisted;
`dialect_crash_test`).

**NOT measured: the full size.** Inferred from the plan: 13 x 12 x 40 = 6,240 fixed cases + 18,849 lines = 25,089
later cases after the earlier ones; the full digests move and are the lead's to take.

### Bazel runs the tests that are not ignored

`--ignored` became `--include-ignored` in the two fuzz targets and in the ten other `rust_test` targets under
`rust/` that passed `--ignored`: `ffi_fuzz_test`, `element_differential_test`, `front_lexer_differential_test`,
`front_parser_differential_test`, `front_engine_differential_test`, `front_fuzz_test`,
`normalizer_differential_test`, `mir_round_trip_test`, `model_differential_test`, `names_differential_test`. Three
of those files held tests no Bazel target ran from that file: `element_differential.rs` 6 (the boot layer's two
milestones, the slice's cases, three of the report's own), `normalizer_differential.rs` 3, `ffi_fuzz.rs` 20 (the
crate's unit tests, which `lite_ffi_test` also runs). All were green under cargo and are green in Bazel (10 of 10
targets pass at `960adb491b`; element 7 tests, normalizer 4). The other seven files hold none today. Left as it
was: `dialect_text_cap_test` (manual, exclusive; its file's 4 tests are all ignored: `--list`). Main's build files
gained no line (`gates/` and the shard maps untouched: the targets are the same targets).

**The two lite-ffi fuzz targets skip the crate's unit tests** (`--skip lite_ffi::tests::`, `285c8e7f37`). READ, not seen
fail: `src/lib.rs` is a module of each of those tests, and some of its unit tests lower the process's answer limits
(`ANSWER_LIMIT`, `WIDE_ANSWER_LIMIT`: process-wide atomics; `Limits::lowered(1000, 500)`) under a lock of their own,
which the file's tests that ask through the exports in the same process do not take (main's deepest answers, the
pick's nests): with `--include-ignored` alone both ran in one process, and an answer of more than 1,000 bytes
written in that window would have been refused. Seven runs at `960adb491b` did not meet it. The mutation test's
cases were never exposed (a child runs `--ignored --exact`, one test). The element and normalizer files' tests share
a panic hook installed once and a thread-local flag, and boot state behind `OnceLock` (read): nothing one test
writes that another reads.

### Re-run

```
bazel test //rust/lite-dialect:dialect_fuzz_test //rust/lite-ffi:ffi_dialect_fuzz_test --cache_test_results=no
# NOT RUN by this round. First the later ops' cases alone at the full size (25,089 cases, inferred; minutes): a look
# that finds what the 13 ops show before the whole run does
bazel test //rust/lite-dialect:dialect_fuzz_test //rust/lite-ffi:ffi_dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_env=LITE_FUZZ_FROM=later --cache_test_results=no
bazel test //rust/lite-dialect:dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_timeout=10800 --cache_test_results=no
bazel test //rust/lite-ffi:ffi_dialect_fuzz_test --test_env=LITE_FUZZ_SIZE=full --test_timeout=10800 --cache_test_results=no
# the earlier cases alone, per case (compare with a base's): --test_env=LITE_FUZZ_CASES=<dir> --sandbox_writable_path=<dir>
# under cargo, the later cases alone: LITE_ORACLES as above, LITE_OPS_ORACLES = the decompressed rust/oracles/mir/ops-*.jsonl
cd rust && LITE_FUZZ_FROM=later cargo test --release -p lite-dialect --test dialect_fuzz -- --ignored --exact the_seam_answers_or_refuses_every_mutated_input --nocapture
```

### Not closed / not done

1. The full size at the later cases (above): not run by this round.
2. Nothing holds a future `rust_test` to `--include-ignored`: a new target that passes `--ignored` over a file with
   tests that are not ignored reopens the hole. A guard in `//rust/lite-guards` reading the `rust/` BUILD files
   would close it (not written: a decision).
3. The lane's later lines are a stride of the ops oracles (460 of 18,849); the full size asks each.

## Round 11 (2026-12-29; stage S step S4, helper `types2`, branch `stageS-types2`): the type table has no bound of its own, and round 9's evidence on AC

**Every number here was taken ON AC POWER**, and every run of main's Java, of the swapped product and of the
check set **through `heavy.sh`** (no sleep, no battery during any run); the machine's load average is beside each
run in the evidence files (2 to 24: other helpers' jobs ran in the second slot). Outside `heavy.sh`, direct and
direction-grade: the native probes of a few milliseconds (H2, Snowflake's chain), the samples, and section 1's
cause (8 GB in 11 s; 74 microseconds). Suite JVM settings everywhere: JDK 25.0.4, no `-Xmx` (16 GiB ergonomic heap), no `-Xss`; main's
dialect classes loaded from `core_libsql_dialect.jar` by a loader of their own beside the swapped class path, on a
thread of 2 GiB; one fresh JVM a cell. Evidence: `sql-fuzz/s4.types2-base.txt`, `-ladder.txt`, `-doubling.txt`,
`-holders.txt`, `-cells.txt`, `-checks.txt`.

### 1. The bound is gone (`0922a8bbf9`, `69615f428f`)

Round 9 left the table refusing an entry that stands for more than 2^26 type objects written in place. Only a type
held twice or more a level reaches that (n records, 2^n objects in place), and main answers it: a behaviour row.

**Cause of the bound, measured, not assumed**: natively, with the bound lifted and nothing else changed, a struct
literal over such a type at 40 levels did not end at SQLite (8 GB in 11 s), sampled in
`CommonSubexpressions`' pooled tree: `Dag::intern` > `shallow_into` > `SqlType`'s `Debug` -- the key of a node is
its text, and a type's text was written through. Nothing else walked the type by value: `Arc`'s `Eq` is identity
first (MEASURED: a 28-level doubled type equals itself in 74 microseconds under the derived `PartialEq`, `Arc<[T]>`
included), and the table's reader and depth count take each entry once.

**What changed**: `lite_sql::TypeMemo` (`rust/lite-sql/src/memo.rs`), open for one `CommonSubexpressions` and for
`content_identity`: while it is open a type's hash is two words made once a shared part, and its text in a key is a
number (hash-consed by its own text over its parts' numbers). A type of at most 64 type-holding parts is hashed and
printed as before, the memo untouched -- the exact counters (`sql_bench_alloc mem`, 84 files, 468 rows) are
byte-identical to `5759cc9842` at that commit. The count of what an entry stands for, `TYPE_OBJECTS_MAX` and its
refusal are deleted; the table's only refusals are a bad reference and the depth.

### 2. One bound placed, at main's own end (`ab8789bfec`)

Found by the doubling ladder below, after the table's bound was gone: **a dialect that SPELLS a type builds the
type's name by value, before the writer's cap sees it.** 32 levels at ClickHouse, swapped: 32.7 GB resident after
200 s and no end (40 levels: 35.8 GB; sampled in `ClickHouse::struct_type_name` > `ansi::struct_fields` >
`cast_type_name`), where main ends in `java.lang.OutOfMemoryError` (`Required array length 2147483639 + ... is too
large`). Three places build such a text, and each now ends where no Java `String` holds it (2,147,483,645 chars, the
writer's larger limit, never below main's): `ansi::cast_type_name` with `struct_fields`; BigQuery's `bq_type`; and
`java::sql_type_text`, a type's `toString` inside a refusal's message, which is cut there and the call ended by the
seam (`seam::answered`). The refusal is the writer's cap's, word for word. Listed, error-only
(`listed-differences.tsv`: `a type's name or text past a Java String`).

After, natively (a 256 MB thread, release), at that commit: ClickHouse 32 and 40 levels refused in 58 to 60 s at
11.0 GB peak resident; BigQuery 32 and 40 in 31 s at 6.9 to 7.7 GB; Trino 40 in 37 s at 6.9 GB (the writer's cap,
as before). The time was the name built to the limit once a level of the nest above it; the next commit removes
that for every dialect but BigQuery. **Not bounded**: a message that holds MANY type texts each under the limit
(inferred from the code, not measured).

### 2b. A struct's name is spelled once a shared type (`c60323dd81`)

Found by the holders below: of 96 cells one did not end on the swapped side -- **a `StructGet` chain at Snowflake**,
no end in 90 s at 177 MiB (main's Java: no end in 60 s either). Sampled natively: `Snowflake::typed` >
`ansi::cast_type_name` > `struct_type_name` > `ansi::struct_fields`, recursing through the type by value. Snowflake's
struct name is the constant `OBJECT`, but each field's own name is still spelled (for its refusals, as main's
`structFields` is called): two to the levels of them at flat memory. **This was a by-value walk of the shared
type**, and main's Java walks the same way: its time doubles a level (40 ms at 16 levels, 161 ms at 20, 456 ms at
22, 1.7 s at 24; inferred: 40 levels more than a day).

`ansi::struct_name`: under one outermost `cast_type_name`, past its 64th struct name, a struct type's name is taken
from what the call already spelled for the same fields (by identity; the map holds the fields) and the same
dialect. A type of at most 64 struct types is spelled exactly as before, nothing held or allocated
(`sql_bench_alloc mem` byte-identical to the commit before). After: Snowflake's chain answers 16, 20, 22 and 24
levels in main's bytes in 26 to 27 ms through the JVM and 40 levels in 0.7 ms natively (1,079 bytes); and the
refusals at the name's limit are quick -- natively ClickHouse 24, 32, 40 levels in 2.3 to 2.8 s (7.8 to 12.0 GB
peak resident), Trino 32 and 40 in 2.1 s (9.1 GB); Trino's 24 levels (1.5 GB of SQL) in 3.6 s, was 21.5 s. BigQuery
spells its names in `bq_type`, outside this: still 30 s to its refusal (7.6 GB).

### 3. The doubling ladder: main / swapped / native Rust

A struct literal of two fields, one type object in both, nested n levels (`SeamDepthTest.doubled`; H2 with the
column's origin stamped, which its renderer needs). `=` the same bytes as main; times are one cold call.

| dialect | 16 | 24 | 32 | 40 | main's end |
|---|---|---|---|---|---|
| DuckDb, H2, Postgres, Databricks, Snowflake, MariaDb, MySql, MongoDb | = | = | = | = (main 15 to 46 ms, swapped 4 to 83 ms, native 0.4 to 0.7 ms) | none found: MongoDb = at 17,600 (369,734 chars), H2 = at 13,696 |
| Trino | = 5,898,420 chars | = 1,509,949,700 chars (main 12 s, swapped 11 s; native 3.6 s) | both `OutOfMemoryError` | both `OutOfMemoryError` | answers 24, ends 25 (`Required array length ...`); swapped and native end 25 in the writer's cap |
| ClickHouse | = 15,990,288 chars | both `OutOfMemoryError` | both `OutOfMemoryError` | both `OutOfMemoryError` | answers 22 (= 1,023,409,440 chars) and 23 (2,046,819,576 chars: swapped refuses `answer too large`, the ruled `answer-size` row); ends 24 |
| BigQuery | = 4,587,405 chars | = 1,174,404,957 chars (main 9.6 s, swapped 12.8 s) | main: no end in 300 s; the cap's refusal from swapped in 16 to 17 s (5.1 GB), natively in 30 s | the same | answers 24, ends 25 (`Required array length ...`); past it main's time, below |
| SQLite | = (main 61 ms, swapped 12 ms) | = (main 4.6 s, swapped 11 ms) | main: no end in 200 s; swapped and native answer in ms | the same | main's TIME doubles a level: 4.6 s at 24, 11.5 s at 26, 46.8 s at 28 (= at each); `CommonSubexpressions`' `HashMap<SqlSelect>` hashes the record through (READ: `CommonSubexpressions.java:44`) |

So: wherever main was measured to answer, the swapped product gives the same bytes, with the one ruled exception of
an answer past the hand-off's 2 GB (ClickHouse 23). Wherever main ends in `OutOfMemoryError`, swapped ends in the same class.
Where main's time is 2^n (SQLite; BigQuery from 25), the Rust side does not share it: it answers, or refuses at the
text's limit.

**Other holders of the doubled type at 40 levels** (`s4.types2-holders.txt`; 8 holders x 12 dialects, main asked
with a 60 s cap, swapped alone with 90 s): a column, a `StructGet` chain, a repeated subexpression, a filter, a
typed NULL, IS NULL, CASE, CAST. 96 cells at the tip: **70 the same bytes; 11 the same class of error** (the
name's or the text's limit against main's `OutOfMemoryError`, or the same `DialectCapability` words); **15 where
main did not end in 60 s and swapped ends** (SQLite and BigQuery: main's hashing; Snowflake's `StructGet`: main's
walk of the type, 2b; swapped answers, or refuses at the cap); **0 where swapped does not end.** Before 2b the
Snowflake cell was the one where neither side ended.

### 4. Round 9's evidence owed on AC

**(0) `//core_rust:seam_tests`**: 33 tests, 3.7 to 3.8 s over three runs on the quiet machine (load 2.5; JUnit's own
time 3.3 to 3.5 s), 6.5 s inside the full check set at load 18. It fits its size; no BUILD line is needed.

**(1) The check set at the tip** (`c60323dd81`, one Bazel command, about 6 min; and the same at `375e0ad297`,
4 min 56 s): 12 of 12 pass. Differential
699,041 = 699,035 identical + 6 listed, 0 unlisted; ops 215,858 lines, 215,695 direct identical, 215,839 through
the seam; crash test 7,097 of Java's JDK crashes answered, 0 panics, its classes held; `mir_round_trip_test` 98 s;
lane digests `130d11290dccf83b` (seam) and `96c566906da48780` (C boundary), unchanged; guards and generators pass.
The two fuzz tests (size `large`) took 128 to 211 s and 280 to 326 s with the re-frozen rows in them.

**(2) Where the base failed** (`3aab2e59de`, its own class path and library): struct literals at MongoDb answered
at 6,750 nested (31 s, 33.8 GB resident) and ended at 6,937 in `java.lang.OutOfMemoryError: Java heap space`, in
`StringBuilder.toString` of the hand-off's JSON (7,125 and 7,500: in the builder's growth; 9,000: in
`SeamMirJson.type`'s maps). Array literals at Trino answered at 10,090 (29 s, 35.5 GB) and ended at 10,545 the same
way. Round 9's battery figure ("above 6,000") stands; its guess of the kind at the suite's heap (the writer's maps
first) was wrong: the text's own copy ends first.

**(3) The ladder** (`s4.types2-ladder.txt`): each dialect at main's own deepest answer of both shapes, all 12, main
given 1,800 s a cell, and ten rungs up to main's deepest at MongoDb (struct) and Trino (array). **34 cells: 33 the
same bytes as main, 1 the same refusal** (array literals at BigQuery: main's `DialectCapability`, class and words).
The six cells round 9 could not ask: struct literals at Trino 8,576 (331,260,935 chars; main 88 s, swapped 43 to
64 s), SQLite 2,997 (main 102 to 105 s, swapped 30 ms), ClickHouse 6,163 (759,947,524 chars; main 87 to 89 s,
swapped 76 to 91 s, 11.4 GB),
BigQuery 2,552 (39,109,432 chars; main 75 s, swapped 1.5 s); array literals at SQLite 4,088 (main 127 s, swapped
29 ms) and BigQuery 4,088 (the refusal). **The 348 frozen cells** through the JVM's hand-off
(`s4.types2-cells.txt`, at `c60323dd81`, 3 min 55 s in all): **330 the same bytes as main's frozen answer, 18 refused
by both** (the listed DML row), 0 stopped, 0 failed; the slowest text 11.3 s (CTEs in the body, 20,544), the largest
JVM 7.3 GB resident (CTEs in a definition, 12,320). Round 9's four slow cells on battery (212 s, 57 s, 38 s,
9.5 s a cell) are each under 9 s here for the whole text, every dialect of it (inferred: that time
was the battery's and the load's).

**(4) Re-frozen** (`375e0ad297`): main's answers at those rungs are in the committed oracle,
`rust/oracles/mir/depth-answers.tsv.zst` -- 17 more texts, 36 more cells, their args under the type table
(`rust/oracles/mir/DepthLiterals.java`): struct and array literals at each dialect's own deepest answer, and a type
held twice a level (40 levels at seven dialects, 17,600 at MongoDb, 16 at the four that write the type). Both fuzz
lanes hold them: 179 texts, 384 cells, 366 the same byte for byte, 18 refused for their depth where main refuses
otherwise, 0 different. The 36 alone, natively: 94 s, 3.8 GB peak resident.

### Not closed / not done

1. **A decision**: where main's own time doubles a level (SQLite, BigQuery, Snowflake's `StructGet`), Rust answers
   in milliseconds or refuses at the text's limit while main would take hours; no cell where main ENDED differs,
   but for the ruled `answer-size` row (ClickHouse, 23 levels: an answer past 2 GB).
2. The raise sites' lookup (`ansi.rs` `Sites::number`) hashes through `content_identity` under the memo: READ, no
   input of this round reaches it with a doubled type (not measured).
3. A refusal at the name's limit still builds up to the limit: 2 to 3 s and 8 to 12 GB natively, 30 s at BigQuery
   (`bq_type` holds no names). Main's own time to its `OutOfMemoryError` there was not separated from the cell's.
4. `sql_type_text`'s cut is ended by the seam (MEASURED through it: a cast to the doubled type at MongoDb, whose
   refusal names the type -- main `OutOfMemoryError`, swapped the cap's refusal). A caller of a dialect that does
   not go through `seam::answered` (unit tests) gets the cut text, and its thread stays marked -- further type
   texts on it are empty -- until a seam call on that thread takes the mark. No thread is entered under
   `seam::answer` (READ: the one hop, `stack::on_deep_stack`, runs `answered` itself on the new thread).
5. **What "every walk" rests on**: the measured cells (nine holders of the doubled type, 12 dialects,
   `query.renderStatement`, and `passed`) and a READ, by signature, of lite-dialect's functions over `&SqlType`
   (`null_as`, `wide`, `held_as_itself`, `branch_promote` looked at: none recurses). Not read through: Postgres's
   `decode` and `held`, which build a piece a level of the type. READ, not measured, and NOT made linear:
   `cast_type_name`'s Map arm spells key and value each time, so a map whose key and value are one object, nested,
   is two to the levels of spelling where the map's name is a constant (Snowflake's `OBJECT`, Postgres's
   `JSONB[]`) -- the pattern 2b removed for structs; whether main's constructors make such a map was not looked
   at. Not measured: two EQUAL types that are different
   objects all the way down (`==` then walks both, as Java's `equals` does), a `{:?}` of a type outside
   `TypeMemo::keyed`, the other ops.

## Round 12 (2026-12-29; stage S step S4, helper `heap`, branch `stageS-heap`): the heap rows measured at the suite's JVM settings -- the suite's JVMs carry `-Xmx`, and at 512 MB and 4,096 MB the hand-off answers one level under main

Docs and the list only: no source changed, nothing was tuned. Every cell below was taken on AC through `heavy.sh`
(2026-12-29 16:56 to 20:51; no run void), at the tip `5759cc9842`: main's Java on main's jars (by cquery; byte-identical to the jars
of rounds 5 and 7), the SWAPPED JVM on `//core_rust:sql`'s class path (by cquery; every dialect measured resolves to
`core_rust_libsql_doors.jar`) with the release `liblite_ffi` of the tip, and Rust natively (the release probe, one
call a process); `DepthMain.java` `hash`, a fresh JVM a cell, a platform thread (no `-Xss`: 2 MB). Other helpers'
runs were beside these (the load is on every line of the evidence): chars, hashes and errors are exact, seconds are
a direction. Evidence: `sql-fuzz/s4.heap-suite-jvm.txt`, `s4.heap-pick.txt`, `s4.heap-canon.txt`,
`s4.heap-bound.txt`, `s4.heap-cause.txt`.

### The suite's JVMs carry `-Xmx` (measured: the premise "no `-Xmx`, 16 GiB" is the bare JDK's, not the targets')

`tools/junit/defs.bzl` appends `-Xmx<memory_mb>m` to every `junit_test` (and fails a `-Xmx` in `jvm_flags`), and
`junit_test` is the one way a test is declared (one allowlisted `java_test`, `//core:planner_on_java_base_test`, has
no `-Xmx`; `.bazelrc` has no `--jvmopt`). The gate's command (`core_rust/swap/gate.sh`: `bazel test //...` with the swap flag) adds
no JVM option, and at run time each JUnit run prints its heap: the 373 `test.log`s of the lead's `bazel-testlogs`
that hold the line say 256 MB x8, 512 MB x122, 768 MB x80, 1,024 MB x90, 1,280 MB x3, 1,536 MB x5, 2,048 MB x25,
2,816 MB x2, 3,072 MB x5, 4,096 MB x33 -- none 16,384. Read off the built launchers of the lead's output base (376 JUnit
launchers): EVERY one carries `-Xmx` -- 256m x8, 512m x111, 768m x63, 1024m x92, 1280m x3, 1536m x5, 2048m x35,
2816m x2, 3072m x5, 4096m x52 (one target of 8192 in the BUILD files was not built there) -- and none carries
`-Xss`. `//core_rust:seam_tests` runs at `-Xmx512m`. The 16 GiB of `port-scratch/stageS/SQL_GATE.md` ("no -Xmx: the
JDK's ergonomic MaxHeapSize = 17,179,869,184") is `-XX:+PrintFlagsFinal` on the suite's JDK with no flag
(re-measured: `MaxHeapSize 17179869184 {ergonomic}`, `ThreadStackSize 2048`; `maxMemory 16384 MiB` in every cell of
the "no -Xmx" column below), which no suite target runs with. So the suite's own settings are 256 MB to 4,096 MB
(8,192 MB once), most often 512 MB; the "no -Xmx" column is kept because it was asked for.

### A. The literal pick (2 elements a level; H2 over `LIST_AT`, MariaDb over `LIST_GET`), levels 20 to 27

Levels ANSWERED, then the first level not answered and its error. The pattern is the same at both dialects; every
answer at every level is main's `(chars, fnv1a64)` on all three sides.

| heap | main's Java | the swapped JVM | Rust natively |
|---|---|---|---|
| `-Xmx512m` | 22 (205,520,884 chars); 23: `Java heap space` | **21**; 22: `Java heap space` | 25 |
| `-Xmx4096m` | 25 (1,644,167,156 chars); 26: `Java heap space` (H2), `Requested array size exceeds VM limit` (MariaDb) | **24**; 25: `Java heap space` | 25 |
| `-Xmx8192m` | 25; 26: its StringBuilder (`Required array length 2147483644 + 7 is too large`) | 25; 26: the writer's cap | 25; 26: the writer's cap |
| no `-Xmx` (16 GiB) | 25; 26: its StringBuilder | 25 (13,574 MiB resident at H2, 14,160 MiB at MariaDb); 26: the writer's cap | 25 |

**At no `-Xmx` and at 8,192 MB the swapped product equals main at every level. At 512 MB and at 4,096 MB -- both
suite settings (111 and 52 launchers) -- it answers one level less.** The row stays a behaviour row
(`behaviour-through-the-hand-off heap`, NOT RULED); it was not moved under a resource-limit class (the brief's
condition, "equal at the suite's settings", does not hold).

### B. `DATETIME_CANON_TEXT` nested (DuckDb and SQLite over the literal leaf, Databricks and BigQuery over the column leaf)

Levels answered; `(chars, fnv1a64)` identical on every side at every level answered. Main's DuckDb and SQLite cells
at 512m/4096m/8192m are round 7's (AC; `sql-fuzz/s3r5.share-canon.txt`); the Databricks and BigQuery tables the
battery voided are re-taken here.

| dialect (growth a level) | heap | main's Java | the swapped JVM | Rust natively |
|---|---|---|---|---|
| DuckDb (x3) | 512m | 13; 14: heap | **12**; 13: heap | 15; 16: the cap |
| | 4096m | 15; 16: StringBuilder | **14**; 15: heap | |
| | 8192m | 15; 16: StringBuilder | 15; 16: the cap | |
| | no `-Xmx` | 15 (1,693,170,977 chars); 16: StringBuilder after 506 s | 15 (10,906 MiB resident); 16: the cap, refused before the walk | |
| Databricks (x4) | 512m | 10; 11: heap | 10; 11: heap | 12; 13: the cap |
| | 4096m | 12; 13: heap | **11**; 12: heap | |
| | 8192m | 12; 13: StringBuilder | 12; 13: the cap | |
| | no `-Xmx` | 12 (1,795,162,045 chars); 13: StringBuilder | 12 (14,776 MiB resident); 13: the cap | |
| SQLite (x2) | 512m | 15; 16: heap | 15; 16: heap | 17 (18 not asked) |
| | 4096m, 8192m | 17 (1,615 and 1,644 s; round 7's cut-off at 1,800 s was the load) | 17 (206 s) | |
| | no `-Xmx` | 17 (450,009,614 chars, 1,663 s); 18 not asked | 17 (203 s); 18 not asked | |
| BigQuery (x2) | 512m, 4096m, 8192m | 18 (132,545,635 chars, 706 to 711 s); 19 not asked | 18 (549 to 554 s) | 18 (762 s) |
| | no `-Xmx` | 18 (732 s); 19 not asked | 18 (545 s) | |

At no `-Xmx` and at 8,192 MB the swapped product equals main at every level asked. At 512 MB (DuckDb) and at
4,096 MB (DuckDb, Databricks) it answers one level less, the same hand-off cause as the pick (the same frame at DuckDb 13 levels, below). Nowhere measured does
the swapped JVM answer a level main's heap ends at (the list's `behaviour-not-ruled heap` row is the NATIVE library's:
Rust alone answers DuckDb 14 and 15 and Databricks 11 and 12 whatever a JVM's heap is). SQLite and BigQuery do not
reach main's end: the text passes a StringBuilder at 20 and 23 levels, and main's walk is about three times a level's
(SQLite 17 took main 1,663 s).

### The cause of the lost level (measured)

`-Xmx512m`, H2, 22 levels, the swapped JVM, `-XX:+CrashOnOutOfMemoryError` and `-Xlog:gc`: the allocation that fails
is `java.util.Arrays.copyOf` <- `AbstractStringBuilder.ensureCapacityNewCoder` <-
`com.legend.json.Json$Parser.finishString` <- `parseString` <- `Json.parse` <- `com.legend.ffi.RustDialect.asked`
<- `call` <- `renderStatement`. The shim parses the answer's JSON, and the parser un-escapes the `sql` member into a
StringBuilder grown by doubling while the whole answer `String` is still live: 207 MB live once the answer String
exists (213,909,542 bytes, Latin-1), 330 MB at the two full collections before the error (the answer and the
builder's buffer), and the builder's next buffer does not fit 512 MB. Main at the same cell ends with 290 MB live
and answers. So the hand-off's peak is the answer's String plus the builder's old and new buffers, where main's is its
StringBuilder's buffers and the `toString` (13,574 MiB resident against main's 4,653 MiB for the 1.64 GB text at
no `-Xmx`). The same frame ends two more cells (measured): DuckDb's canon nest of 13 levels at `-Xmx512m`
(`finishString`'s `StringBuilder.toString`, 362 MB live) and MariaDb's pick of 25 levels at `-Xmx4096m` (the
builder's growth, 2,866 MB live). This replaces round 5's "read, not profiled". Not tuned (the brief: no tuning of levels below
the suite's settings; the fix is `core_rust`'s Java -- read `sql` out of the answer without a second whole copy).

### The canon pre-walk bound refuses nothing main answers (measured at DuckDb, the least text a level; no `-Xmx`)

`texts::canon_text_refused` refuses a column of the statement's own select that is 16 DIRECT levels, before the
walk. Over the column leaf:

| shape | 15 levels | 16 levels |
|---|---|---|
| the statement's column (`dkN`) | main, swapped, Rust: 1,133,563,604 chars, the same hash | main: `OutOfMemoryError: Requested array size exceeds VM limit` after 489 s; swapped and Rust: the cap's refusal BEFORE the walk (3 ms, 0.1 ms) |
| the column under `UPPER` (no count held) | all three the same answer | main: the same error after 509 s; swapped: the cap after 34 s; Rust: after 52 s (walked, as main) |
| the filter (`<nest> IS NULL`) | all three the same answer | Rust: the cap after 54 s (main not asked) |
| a subselect's column the outer select reads | all three the same answer | Rust: the cap after 226 s (main not asked) |
| a subselect's column the outer select never reads | all three `SELECT`s of 29 chars | all three the same 29 chars (main 1,006 s, swapped 183 s, Rust 196 s): NOT refused; Rust answers 17 too (617 s; main not asked) |

Every one of the 15 refusals taken (9 dialects at 16 levels natively, the cells above) is word for word the
writer's: `java.lang.OutOfMemoryError: the SQL text is longer than the 2147483645 chars a Java StringBuilder holds
(a text of Latin-1 alone: a byte a char)`. Natively at the other nine dialects with no CommonSubexpressions ahead:
15 levels are answered (H2, Postgres, MariaDb, MySql, Snowflake, Trino: 1.45 to 2.00 thousand million chars) or end
in the writer's cap after the walk (MongoDb, ClickHouse; Databricks from 13), and 16 are refused before the walk.
The least 15-level text is DuckDb's over a column, 1,133,563,604 chars, so a 16-level text is at least three times
that at every one of them (inferred from the measured growth; held by the unit test's lemma): no heap lets main
answer what the count refuses. At a smaller heap main answers fewer levels, never more.

That is the COUNT (16 direct levels, the statement's own column). The other rule, 23 levels anywhere, is not this
round's and is not shown to refuse nothing main answers: at the never-read subselect column it refuses (Rust,
measured: `DATETIME_CANON_TEXT nested 23 deep ...`, `OutOfMemoryError`) a statement main would ANSWER with the same
29 chars after its walk -- 321 s at 15 levels and 1,006 s at 16 (measured), three times a level's, so about a
month at 23 (inferred; not measurable). The list's row for the 23 bound says main has "no end" there; at this
position its end is an answer, given that time.

### Not done / open

1. **The reclassification (the brief's item C) is STOPPED**: the swapped product is one level under main at suite
   settings (`-Xmx512m`, `-Xmx4096m`), for the pick and for the canon nest alike. The rows carry the tables now and
   keep their classes. The decision is the owner's: (a) fix the hand-off (`RustDialect.asked` parsing the answer:
   one decode, no doubling builder beside the live answer), then re-measure; (b) rule it as it stands
   (`behaviour-through-the-hand-off`, as ruling 66's answer-size row); (c) judge the bar at no `-Xmx` after all and
   file both rows under `resource-limit, heap-dependent`.
2. Not reached by any saved or suite input (the largest saved answer is 6,242,954 chars; the first lost level is a
   text of 188 million chars at 512 MB).
3. Of the suite's settings only 512 MB and 4,096 MB were measured (and 8,192 MB); 256 MB to 3,072 MB were not: the
   level lost there is inferred (the same peak against a smaller heap).
4. `port-scratch/stageS/SQL_GATE.md` states the suite's JVMs run with no `-Xmx` (its section on the suite's JVMs
   and the two decisions that lean on it): the lead's to correct.
5. SQLite 18 and BigQuery 19 were not asked on any side (main's walk: about 1.5 h and 0.7 h a cell, inferred from
   the growth); main's end there is its time, not its heap, up to the levels asked.

## Round 13 (2026-12-29/30; stage S step S4, helper `handoff`, branch `stageS-handoff`): the hand-off's answer is read in the library's memory -- the swapped product answers every level main answers at the suite's heaps, in every cell measured

Round 12 measured the swapped product one nesting level short of main's Java at `-Xmx512m` and `-Xmx4096m`, and its
cause: the shim made the answer a `String` and `Json.parse` un-escaped its `sql` into a doubling `StringBuilder`
beside it. This round removes that cause in the port's own Java (`core_rust`), measures main against the swapped
product at every heap the suite's JVMs run with, retires the listed row, and files what is left under one class.
Everything here is **measured** unless marked *inferred*. Power: AC throughout (`pmset` at the head of every evidence
file). Load: the level tables, the bisects and the typed ladder ran beside each other through `heavy.sh` and, until
about 23:30, beside the lead's full-size fuzz (load 8 to 25, later 3.5 to 8): **seconds are a direction only**;
levels, bytes and heaps do not depend on the load.

### What changed (two commits, `core_rust/src/main/java/com/legend/ffi` only)

| commit | measured cause removed | mechanism |
|---|---|---|
| `ac563197e1` | at dccbc23624 the swapped JVM at `-Xmx512m` ends H2's pick of 22 levels (205,520,884 chars) in `Java heap space`; main answers it (`s4.handoff-checks.txt`) | the answer is not made a `String`. `Lite` finds the answer's NUL itself (a word-aligned scan; the C answer carries no length and no new downcall is made) and `RustDialectAnswer` reads the bytes in the library's memory: pass 1 walks the SQL text's JSON string strictly (escapes, UTF-8 of every width) and counts its chars; the bytes around it go through `Json.parse` with the text emptied; pass 2 decodes into `new StringBuilder(chars)` and its `toString()`. Peak: the text twice (one byte a char while Latin-1), main's own least |
| `62f78777ac` | at ac563197e1 MongoDb's joins to the left 8,800 deep (583,726,116 chars) needs `-Xmx1185m` swapped against main's 1,169 (`s4.handoff-minheap.txt`, its last lines): the request's maps and JSON text were still reachable from the frames of `RustDialect.call`/`asked` and `Lite.dialect` while the answer was decoded | the six ops that answer SQL text hand `RustDialect.asked` a supplier of their args; the maps are made, written and dropped in one frame, the request's text is `Lite.dialectAnswer`'s frame's alone, the call's arena (the request's native copy) is closed before the read. `Lite.dialectAnswer` returns the answer still the library's (`Lite.Answer`, `close` = `lite_free`, once). After it: 1,145 against 1,169 |

Not changed: any Rust source, the C answer's form, the lane digests (seam `5c8b5632c302e3d8`, C boundary
`966d1354b8f650dd`), any line of main's Java or build files. An answer under 65,536 bytes
(`RustDialectAnswer.IN_PLACE_FROM`), an answer of another form, and a text that is not strictly a JSON string of
well-formed UTF-8 are read as before (bytes, `String`, `Json.parse`). Build lines: 3 in `core_rust/BUILD.bazel`
(`RustDialectAnswerTest` added to `seam_tests`' list, with its comment); `RustDialectAnswer.java` is matched by the
existing `ffi/RustDialect*.java` glob.

### A. Levels answered at the suite's heaps, main / swapped (`sql-fuzz/s4.handoff-levels.txt`, `s4.handoff-native.txt`)

A fresh JVM a cell, `DepthMain hash`, `query.renderStatement`, the default 2 MB thread, main's jars against the
swapped classpath (both by cquery) at 62f78777ac. Every level both sides answer is the same text (chars and FNV-1a
64). The level after the last, where it was asked, ends the side in `Java heap space`; at 4,096 MB every side ends
the next level in an `OutOfMemoryError` (main: its heap at H2 26 and Databricks 13, its `StringBuilder`'s array
limit at MariaDb 26 and DuckDb 16; the swapped product: Rust's writer's cap). Not asked: SQLite 18 and BigQuery 19
on any side, the swapped SQLite 18 at 1,024 MB and 2,048 MB.

| `-Xmx` | pick H2 | pick MariaDb | canon DuckDb | canon Databricks | canon SQLite | canon BigQuery |
|---|---|---|---|---|---|---|
| 256m | 21 / 21 | 21 / 21 | 12 / 12 | 10 / 10 | 14 / **15** | 17 / 17 |
| 512m | 22 / 22 | 22 / 22 | 13 / 13 | 10 / 10 | 15 / **16** | 18 / 18 |
| 768m | 22 / 22 | 22 / 22 | 13 / 13 | 10 / 10 | not asked | not asked |
| 1024m | 23 / 23 | 23 / 23 | 13 / 13 | 11 / 11 | 16 / **17** | not asked |
| 1280m | 23 / 23 | 23 / 23 | 14 / 14 | 11 / 11 | not asked | not asked |
| 1536m | 23 / 23 | 23 / 23 | 14 / 14 | 11 / 11 | not asked | not asked |
| 2048m | 24 / 24 | 24 / 24 | 14 / 14 | 11 / 11 | 17 / 17 | not asked |
| 2816m | 24 / 24 | 24 / 24 | 14 / 14 | 11 / 11 | not asked | not asked |
| 3072m | 24 / 24 | 24 / 24 | 14 / 14 | 11 / 11 | not asked | not asked |
| 4096m | 25 / 25 | 25 / 25 | 15 / 15 | 12 / 12 | 17 (round 12) / 17 | 18 (round 12) / 18 |
| 8192m, no `-Xmx` (above the suite) | 25 (round 12) / 25 | 25 (round 12) / 25 | 15 (round 12) / 15 | 12 (round 12) / 12 | | |
| **Rust natively** (no JVM) | 25 | 25 | 15 | 12 | 17 (18 not asked) | 18 (19 not asked) |

Round 12's table had 22 / 21 and 25 / 24 (pick), 13 / 12 and 15 / 14 (DuckDb), 12 / 11 (Databricks) at 512 MB and
4,096 MB. **No cell has the swapped product under main; at SQLite's 256 MB, 512 MB and 1,024 MB it answers one level
more.** SQLite and BigQuery were asked at fewer heaps because main's walk there is its time (main 1,677 s at
SQLite 17, 708 s at BigQuery 18; the swapped product 205 s and 540 s): at the heaps not asked the result is
*inferred* from the smallest heaps below, not measured.

### B. The smallest `-Xmx` that answers, main / swapped (`sql-fuzz/s4.handoff-minheap.txt`)

Bisected to 8 MiB (the JVM rounds its heap in such steps here), a fresh JVM a try.

| cell | text, chars | main, MiB (times the text) | swapped, MiB (times the text) |
|---|---|---|---|
| pick H2 20 / 21 levels | 51,380,212 / 102,760,436 | 121 (2.47) / 241 (2.46) | 97 (1.98) / 201 (2.05) |
| pick MariaDb 20 / 21 | 53,477,366 / 106,954,742 | 121 (2.37) / 249 (2.44) | 105 (2.06) / 209 (2.05) |
| canon DuckDb 11 / 12 / 13 | 20,903,297 / 62,709,989 / 188,130,065 | 57 (2.86) / 129 (2.16) / 465 (2.59) | 41 (2.06) / 121 (2.02) / 361 (2.01) |
| canon Databricks 9 / 10 | 28,049,341 / 112,197,565 | 65 (2.43) / 249 (2.33) | 57 (2.13) / 217 (2.03) |
| canon SQLite 12 / 13 | 14,038,389 / 28,096,581 | 33 (2.47) / 65 (2.43) | 25 (1.87) / 57 (2.13) |
| canon BigQuery 13 / 14 | 4,133,270 / 8,270,230 | 9 (2.28) / 17 (2.16) | 9 (2.28) / 17 (2.16) |
| CTEs in a definition, H2 11,200 deep | 251,440,037 | 569 (2.37) | 513 (2.14) |
| the same, ClickHouse 11,193 | 251,171,265 | 569 (2.38) | 513 (2.14) |
| the same, Trino and MariaDb 13,696 | 375,900,457 | 977 (2.73) | 761 (2.12) |
| the same, SQLite and Databricks 12,320 | 304,106,911 / 304,230,121 | 905 (3.12) | 625 (2.15) |
| joins to the left, MongoDb 8,800 | 583,726,116 | 1,169 (2.10) | 1,145 (2.06) |
| pick H2 20 with one char above U+00FF at the text's end / from its start | 51,380,214 / 52,428,789 | 241 (4.92 / 4.82) | 193 (3.94 / 3.86) |
| the same, 21 levels, at the end | 102,760,438 | 481 (4.91) | 393 (4.01) |

The swapped product's smallest heap is at or under main's in all 23 cells. Main's 2.1 to 3.1 is its builder: it
doubles as it grows, so the last growth (old and new array) or `toString` (builder and copy) is the peak, and how
full the builder ends decides which (*inferred* from `AbstractStringBuilder`'s growth; the factors are measured).
The margin is thinnest where main's builder ends nearly full: MongoDb's joins (24 MiB of 1,169) -- the cell that
showed the request still live at ac563197e1.

### C. The typed-literal ladders and the deepest other shapes (`s4.handoff-typed.txt`, `s4.handoff-cells.txt`)

* Struct literals at MongoDb to 17,600 deep, array literals at Trino to 20,544, and every dialect at main's deepest
  answer of the two shapes: 34 cells at each of `-Xmx256m`, `512m`, `4096m`, main's dialect and the shadow each in a
  JVM of its own. The same outcome on both sides in every cell: the same answer in 31 at 256 MB and 512 MB and in 33
  at 4,096 MB; `Java heap space` on both sides at struct Trino 8,576 and struct ClickHouse 6,163 (256 MB, 512 MB);
  BigQuery's array of arrays the same `DialectCapability` refusal at every heap. **The request direction is not
  short** on these ladders (the one cell where it was, a text of 584 million chars, is the second commit's).
* Where the answer's size ends main (struct literals; step 32), the deepest answered, main / swapped: Trino
  7,072 / 7,584 at 512 MB and 4,896 / 5,312 at 256 MB; ClickHouse 3,360 / 3,616 and 2,304 / 2,528; BigQuery 2,552 /
  2,552 at both (the ladder's top).
* The frozen depth answers (every shape at main's deepest answer; 348 cells of lines 5 to 166) through the hand-off:
  at `-Xmx512m` 323 the frozen answer, 18 refused on both sides, 7 `Java heap space` on answers of 304 to 584 million
  chars; at `-Xmx256m` 305, 18, and 13 on answers of 141 to 584 million chars (one line's input is not loadable by
  the driver itself at 256 MB). Twice such a text is past the heap, so main cannot hold it either (*inferred* from
  the text's size for all; **measured** for main at 256 MB on the two smallest -- Trino's selects in FROM 6,848 deep,
  BigQuery's CTEs 8,800 deep -- and by section B's bisects for seven of the 256 MB cells).

### The ops (what was and was not asked at a heap)

Every cell of A to C is `query.renderStatement` (the answer `{"sql":"...",...}`, in a hand-off's tabled form where
the query carries types). `query.render` -- the answer a bare JSON string, the reader's other form -- was asked at
six heap edges, main / swapped, with the same levels on both sides (`s4.handoff-checks.txt`): H2's pick 22 answered
and 23 `Java heap space` at 512 MB; MariaDb's 21 and 22 at 256 MB; DuckDb's canon 13 and 14 at 512 MB (and SQLite's
16 answered by both at 1,024 MB). The other
four text ops (`query.renderInline`, `ddl.render`, `dml.render`, `dml.renderStatement`) go through the same reader:
*inferred*, not measured at a heap. The ops that answer a **tree** (`passed`, `sharedRelationsInPlace`, `deliver`,
`inlineRows`, `csvLoad`) are read as before (bytes, `String`, `Json.parse`) and were **not** measured against main
at a heap; main makes no JSON there at all, so a tree answer of hundreds of MB would cost the swapped side more
(*inferred*). The retired row's measured cause was the SQL text's.

### The reader reads what `Json.parse` reads (measured)

* `RustDialectAnswerTest` (6 tests, in `//core_rust:seam_tests`): each of the four forms with every escape and UTF-8
  width read in place equals `Json.parse`; non-strict JSON, other forms and malformed UTF-8 are left to `Json.parse`
  with its own outcome; a 200,000-char text, Latin-1 and wide; the library's own answers of 6 dialects by 9 literals
  by 4 ops with the threshold at 0 and at `Long.MAX_VALUE`; an answer is the library's until closed, closed twice is
  freed once, a refusal is freed and thrown as before (`lite_unfreed` 0); the strlen at every alignment.
* Every answer of the four render oracles (`mir-dump`, `h2-dump`, `dialects-dump`, `dialect-arms`), plain and in a
  hand-off's tabled form: 48,463 answers twice, all read in place, all equal to `Json.parse` of the same bytes,
  0 different, 0 unfreed (scratch driver; `s4.handoff-checks.txt`).

### Checks at 62f78777ac (`s4.handoff-checks.txt`)

`//rust/lite-dialect:all`, `//rust/lite-ffi:all`, `//rust/lite-sql:all`, `//core_rust:seam_tests`,
`//core_rust:generators_test`, `//rust/lite-guards:all`: 12 of 12 pass (the Rust targets' results are those of
ac563197e1: no input of theirs changed); the differential 699,035 identical and 6 listed, 0 unlisted; the crash test
0 panics; the lane digests unchanged. `//core_rust:all` under `--//core_rust:swap=//core_rust:sql`: 16 of 16.
`//core_rust:all` with the flag unset: 16 of 16. `//core:sql_parity_test` and `//core:lean_sql_baseline_test` under
the swap: pass. No full suite, no full-size fuzz and no benchmark was run here (the lead's). The first evidence run
(at ac563197e1) was stopped by this helper when the MongoDb cell showed the request still live; its files are not
evidence here -- every table of this round is of 62f78777ac.

### The list (`rust/oracles/mir/listed-differences.tsv`)

* `behaviour-through-the-hand-off  heap` is **gone** (a comment with the table stands in its place).
* What is left -- main ends in `Java heap space` at the heap it runs with and Rust answers, natively at any heap and
  under the swap where the text fits the heap twice -- is one row of the new class
  **`resource-limit, heap-dependent`**, with the table main / swapped / native. It replaces `behaviour-not-ruled
  heap`. The class's condition (the swapped product equals main at the suite's settings) is measured met; whether
  the class stands is the owner's ruling.

### Not done / open

1. The owner's ruling on the class `resource-limit, heap-dependent` (the row says NOT RULED).
   *Ruled by the owner on 2027-01-01 (ruling 70): "List it, no change". The row stays listed under its class.*
2. `IN_PLACE_FROM` (65,536 bytes): below it the old path runs, so two paths exist. Both read every oracle answer
   alike; one path (threshold 0) is a one-line change, not made because the small answers' cost was not measured.
3. The margin over main is thin where main's builder ends nearly full (24 MiB of 1,169 at MongoDb's joins). What is
   still live beside the text on the swapped side is the caller's own query tree and the parsed remainder of the
   answer; a later change that keeps more of the request reachable during the read would show first in that cell
   (`s4.handoff-minheap.txt`).
4. The swapped process's resident memory is the heap and the library's answer beside it: 7.6 to 8.0 GiB resident at
   the pick of 25 levels against main's 4.3 (`-Xmx4096m`). A host limit, not a heap one; not listed.
5. SQLite at 768, 1,280, 1,536, 2,816 and 3,072 MB and BigQuery at 768 MB to 3,072 MB were not asked (main's time);
   SQLite 18 and BigQuery 19 on no side.
6. Ruling 66's answer-size row (the C boundary's 2^31-9 bytes) is untouched.
7. The tree-answering ops at a heap (the section on the ops): not measured, not changed.

## Round 14 (2026-12-30; stage S step S4, the stage lead): the record at the frozen tree

Tree f70655507e (every round above merged). AC, lid open, through heavy.sh; the gate's suite ran beside the first
target (load 5 to 7), nothing else of the port's. Evidence: `sql-fuzz/s4.final-full.txt`, `sql-fuzz/s4.final-lane.txt`,
`sql-fuzz/s4.final-rule.txt`.

| | the seam (`dialect_fuzz_test`) | the C boundary (`ffi_dialect_fuzz_test`) |
|---|---|---|
| full size: inputs answered whole | 757,566 | 757,566 |
| panics / aborts / hangs / calls past the memory bound / other failures | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 |
| full size: digest | `d33fe3eba220f85b` | `c19ff8ea27fbc4da` |
| full size: time (8 jobs) | 1,338 s | 1,085 s |
| full size: a child's most resident memory (the bound: 24,576 MiB) | 7,596 MiB (case 632276, DuckDb query.renderStatement) | 7,776 MiB (the same case and call) |
| lane size: inputs | 20,253 | 20,253 |
| lane size: digest, five runs equal | `906b0e4cf5e024b0` | `22f70fe72ffb27c1` |
| lane size: the target's time, five runs | 175 to 179 s | 284 to 286 s |

**The rule in force is the first one**: every case is asked once, in the child it falls in; a case past the memory
bound fails. The re-ask rule of round 6 was taken out in round 8 (cb75febb40). Round 8's between-cases rule (a child
holding more than 3,072 MiB between two cases is ended) is OFF by default (eeea4fb8ed): measured at the full size at
dccbc23624 with it and without it, the run is the same -- 757,563 inputs, 0 calls past the bound, the same digests
(`8d6d472b1f6fb213`, `b4da974f5a6026c7`), 12 and 8 children ended with it, a child's most resident memory 7,733 and
7,776 MiB without it. So no case was being charged for its neighbours past the bound: affected cases 0. The three
cases round 6 asked again (358679, 502659, 671199) and round 6's six pass in their own batches because the copies
they made are gone (rounds 7 and 8), not because of a harness rule.

**What this record supersedes.** Round 7's "The record: NOT TAKEN", round 8's "the AC re-run is owed", round 10's
full size "NOT RUN": this is that run. Round 10's lane digests (`5c8b5632c302e3d8`, `966d1354b8f650dd`) were the
tree's until the catalog oracle gained three lines (148038de0f: `ts_gsquant_parity_test` and
`ts_replay_postgres_test`'s calls of `catalogModel.several`): the later ops' lane lines are picked by a global index
over the oracle files, so the three lines moved which lines of the later ops the lane asks -- the earlier 18,856
cases are untouched (round 10's per-case comparison) -- and the lane's digests are the table's.

**Not done.** A child reaches 7.6 GB on single mutated calls: case 632276 is Open item 1's decimal literal
(`1.01E+2147483647`, an answer of gigabytes the boundary then refuses); case 690536 (H2 `dml.render`, round 13's
run) was not looked at. Both are under the bound. The 13 later ops are asked at the lane's rate of their oracle lines; no
ladder of deep or wide shapes is built for them.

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
   *Round 3: closed. The writer's cap at main's measured limits (2,147,483,645 and 1,073,741,822 chars), refused
   as `OutOfMemoryError`; both targets pass at the full size.*
2. **No bound on the carrier rewrite's work.** `sql-fuzz/case-366259.args.json` (60 KB: a LIST_GET of a literal
   array at a computed position, nested 64 times) at H2 `query.renderStatement`: with 2 to 5 copies the call
   refuses in 2 ms (`DialectCapability`); with 64 the process holds 50 GB after 25 s and has not answered.
   `CarrierStrategies::literal_pick` rewrites the position once for every element of the array, as Java's
   `literalPick` does (read), so the tree grows by the array's length at each level. Java would end with its heap
   (inferred). The pilots cannot see this class: their answers are refusals of the same text.
   *Round 2, measured: Java does NOT end with its heap. It gives no answer in 1,800 s with 729 MiB resident, flat
   (its rewrite shares the unchanged subtrees), and at every cut-down level refuses as Rust does. Still open: the
   two sides fail differently (time against memory). The round's section.*
   *Round 3: bounded, not closed. A pick of more than 10,485,749 arms is refused as `OutOfMemoryError` (main's own
   end at the 512 MB heap of core's tests); main at a larger heap, and main on a pick that is folded away, answer
   where Rust refuses: listed, not ruled (the round's section).*
   *Round 4: the bound stays (the brief's item 4 stopped with measurements: no pass after the carrier rewrite
   changes the pick's tree at H2, Postgres or MariaDb; sharing the position needs a tree that holds one node
   under many parents and does not shorten a pick that is written; round 4's section).*
   *Round 5: closed natively. The pick's arms are shared lists past 4,096 arms, the tree is linear in the nesting as
   main's, and Rust answers every cell main was measured to answer, with main's bytes (36 frozen cells); the bound
   is gone, and a nest of more than 153,391,688 arms -- no Java StringBuilder holds its text -- is refused before
   it is walked (crash-to-error). Open: through the JVM's hand-off the swapped product answers one level less than
   main at 512 MB and at 4,096 MB (its heap; not ruled). Round 5's section.*
   *Round 12: re-measured at the tip, and the suite's JVMs DO carry `-Xmx` (256 MB to 4,096 MB, 512 MB most often):
   the level lost at 512 MB and at 4,096 MB is lost at suite settings; equal at 8,192 MB and with no `-Xmx`. The
   cause is measured (the shim's JSON parse of the answer beside the live answer). Not ruled, not reclassified.*
   *Round 13: closed through the hand-off too. The answer is read from the native bytes into a builder of its
   exact size; at every suite heap measured (256 MB to 4,096 MB) the swapped product answers every level main
   answers, with main's bytes. What is left is the class `resource-limit, heap-dependent` (Rust answering where
   main's own heap ends): the owner's ruling at sign-off.*
   *2027-01-01, ruling 70: the owner ruled "List it, no change" and signed off the SQL generation gate.*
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
   *Round 4: the depth limit is 65,536 levels now (above main's deepest answer), so it no longer bounds this work:
   CommonSubexpressions' memo keeps no copy of a select (IN subqueries nested 2,045 at SQLite: 10.7 s and 3,073 MiB
   before, 0.46 s after; at main's deepest SQLite answer, 4,096 nested, 2.1 s and 76 MiB), but eight cells at
   BigQuery and MongoDb need more than 8,000 MiB at main's own depth, and 37 cells are over 20 s or 2,000 MiB at
   the limit: listed, STOP items (round 4's section).*
   *Round 6: two more such works, met by the full-size run at the new limit, are closed or bounded (a raise
   site found by a scan of deep equals: the cube of a nest of raises, now its square; `DATETIME_CANON_TEXT`'s three
   copies a level: refused from 23 levels); the copies' memory from 13 to 22 levels is listed, NOT RULED. Both
   targets pass at the full size, the seam with three cases asked again alone (round 6's section).*
   *Round 7: the copies are gone where main answers: the eight cells at main's depth need 60 to 280 MiB (0 not
   asked), `DATETIME_CANON_TEXT`'s operand is held once (the memory row is closed; Rust answers every level main
   was measured to answer and ends where main's StringBuilder ends), and the three re-asked cases need 42 to 63
   MiB. The full size and the lane were NOT re-run at that tip (battery): round 7's section.*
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

## Round 15 (stage S step S4, 2026-12-30): main measured where the 23-level rule refuses; the two heaviest cases on main

No source change. Tables: `sql-fuzz/s4.canon23-partA.txt`, `sql-fuzz/s4.canon23-partBC.txt` (AC, one JVM at a time,
main's jars, a fresh JVM a cell). Rows: `rust/oracles/mir/listed-differences.tsv`.

- **The 23-level `DATETIME_CANON_TEXT` rule.** MEASURED: at 23 levels main neither answers nor fails in the time
  given (8 cells: 7 at 300 s, 1 at 120 s). Where the text is written (66 of 72 position-by-dialect cells) it is past
  a Java StringBuilder at 23 (INFERRED from the exact growth measured at 9 and 11 levels). Where SelectMerge drops
  the column (a subselect column the outer select never reads: DuckDb, SQLite, H2, Postgres, ClickHouse, Snowflake)
  main's statement is a short text and its time is three times a level's, as Rust's: H2 at -Xmx512m 17 levels
  318.2 s, 18 levels 963.4 s; Rust natively 316.6 s and 919.6 s, the same bytes. INFERRED: main answers 23 levels
  after about 2.8 days at H2 and 33 to 96 days at the other five. Those six cells are NOT both-fail. The owner ruled
  on 2026-12-30 (to be numbered 68): **list now, memoise after the resync** — the row of class
  `behaviour-owner-ruled`. The cause is the passes' walk of the one shared operand as a tree (3^levels, no memo),
  main's and, copied, this side's.
- **Cases 690536 and 632276** (a decimal literal `1E+2147483647`, `1.01E+2147483647`). MEASURED: main refuses in
  `SqlExpr.DecimalLit`'s constructor (ArithmeticException, 8 ms, about 60 MiB), and so does the swapped product (the
  same Java, before the hand-off). The library asked by MIR JSON alone refuses at the writer's cap after 1.3 s at
  6,147 MiB. Now listed: `error-only`, `bound`, NATIVE-ONLY. Open: at exponents 6e8 and 7e8 Rust natively answers
  while main's constructor gave no result in 180 s (not an end).
- **Heap table cells measured now** (were inferred): main BigQuery 18 levels at -Xmx1024m (750.0 s) and 2048m
  (756.7 s); main SQLite 16 at 768m (504.2 s); Rust natively SQLite 18 (900,110,558 chars). Still inferred: the
  swapped product at those three cells; main and the swapped product at SQLite 18 and BigQuery 19 and more (over
  1,200 s a cell).
