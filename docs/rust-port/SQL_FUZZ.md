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
2. **No bound on the carrier rewrite's work.** `sql-fuzz/case-366259.args.json` (60 KB: a LIST_GET of a literal
   array at a computed position, nested 64 times) at H2 `query.renderStatement`: with 2 to 5 copies the call
   refuses in 2 ms (`DialectCapability`); with 64 the process holds 50 GB after 25 s and has not answered.
   `CarrierStrategies::literal_pick` rewrites the position once for every element of the array, as Java's
   `literalPick` does (read), so the tree grows by the array's length at each level. Java would end with its heap
   (inferred). The pilots cannot see this class: their answers are refusals of the same text.
3. **A refusal whose message holds a NUL is `ERR INTERNAL` at the C boundary** (`an answer held a NUL character`,
   as SEAM.md section 5 says): the message quotes a string of the input. 109 at the lane size, 5,097 at the full
   size, 25 of them of an input the reader read (16 at MongoDb). At the seam the same refusals keep their class
   (`DialectCapability` 19, `IllegalArgumentException` 10,290, `IllegalStateException` 4), as Java's would
   (inferred), so under the swap these answers differ from main's. The gate's brief counts an `ERR INTERNAL` as a
   panic; the test counts these apart and does not fail on them, because the seam documents them. A change is in
   `rust/lite-ffi/src` (how a C string carries the NUL), which is not this helper's.
4. **Quadratic time and memory on deep chains** (above): bounded by the depth limit at 7 s and 10.5 GB resident a
   child (2,044 nested IN subqueries at SQLite, 1.4 MB of args). The memory is `CommonSubexpressions`' memo, which
   keeps each nested select by value where Java keeps a reference (read). Three slow calls of other kinds were not
   profiled: `DATETIME_CANON_TEXT` nested 12 times at BigQuery (13 s for a 2 MB answer); an array literal of 20,000
   elements at H2 (28 s for a 720 KB answer); a pump x1,853 through a join's left side at H2 (46 s, refused).
5. **`java.lang.StackOverflowError` is not a class SEAM.md section 5 names** (the ClickHouse guard of `04c51ff4e8`;
   section 6 has it for SQLite). A line there is the lead's.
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
