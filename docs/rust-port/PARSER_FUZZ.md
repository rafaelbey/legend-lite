# The parser's seeded mutation test (stage G, G5: the parser gate's item 4)

Item 4 of the owner's seven-item bar for a layer (ruling 63, docs/rust-port/PHASE3_SHIM_DESIGN.md section 10): "0
panics, a committed seeded mutation/fuzz test with its run's numbers". Phase 2's mutation runs (PHASE2.md: 1,530,080
and 153,008 door answers) were never committed. This is the committed test, its record, what it found, and the
parser's nesting capacity measured against main's Java.

State (2026-12-22, G5 round 3): 0 panics, 0 aborts, 0 hangs at both sizes with NO bound left out of the test; a text
nested past 65,536 levels is refused at the token that passes the limit; a chain read in a loop answers at any
length natively. ONE THING IS OPEN AND AWAITS A RULING ("Open", 1): through the JVM hand-off an answer of more
than 2^31 bytes (a 10 MB chain of 5,000,000 links) is an `IllegalArgumentException` where main answers.

Every number below is MEASURED unless it says inferred; a run's numbers are copied from its log.

## The test

| | |
|---|---|
| engine | `rust/lite-front/tests/support/fuzz.rs` (the cases, the child processes, the verdict) |
| at the doors | `rust/lite-front/tests/front_fuzz.rs`, `//rust/lite-front:front_fuzz_test` |
| at the C boundary | `rust/lite-ffi/tests/ffi_fuzz.rs`, `//rust/lite-ffi:ffi_fuzz_test` |
| seed | `0x4c49544547350004` (`fuzz::SEED`; the boundary's bends: the same seed xor `0xFF1`) |
| inputs | the front oracle's 52,261 texts (`rust/oracles/front/questions.jsonl.zst`), each mutated `R` times (a mutation makes no text longer than 4,000,000 UTF-16 units), and a fixed list of texts (the longest: 2,000,002 units at the lane size, 8,000,001 at the full) |
| sizes | `lane`: R = 1, fixed nestings to 100,000 deep (past the parser's limit), loop-read chains to 1,000,000 links. `full` (`LITE_FUZZ_SIZE=full`): R = 16, fixed nestings to 1,000,000 deep, chains to 4,000,000 links |

What is asked is a function of the seed, the size and the oracle: a case's generator is seeded by the case's index,
never by a clock or a thread, and the cases' split among the child processes changes nothing a case asks. Each run
prints a digest of every text asked and every answer given: the lane size printed the same digest under Bazel and
under cargo (release), both on 8 child processes (below). The digest is a build's where a text meets the STACK's
floor (on the 12 MB stack, and the emitters over a chain of 1,000,000 links): that depth is the build's frames'. The
counted limit's refusals are the text's alone.

**Mutations** (kind = `(text index + 5 * round) mod 17`, so every kind meets every text at the full size): 1 to 8 UTF-16
units deleted (a surrogate pair may be split); a unit inserted (brackets, operators, quotes, controls, NUL, a BOM, the
BMP's edges, lone surrogates of both halves); a word inserted (section headers, island openers and closers, comment
marks, escapes, literals at their edges); two units swapped; a range duplicated; truncation; a unit replaced; a token
deleted, duplicated, or swapped with another; a token run replaced by another text's; this text's head joined to
another text's tail; a PUMP (between an outer and an inner bracket pair of the text, the text around the inner pair
repeated 2 to 20,000 times: whatever the grammar nests there, nested that deep); a FLOOD (one of 28 openers repeated
16 to 200,000 times at a token's start); a huge literal (40 to 200,000 characters) in place of a token; an astral
character inserted or half a surrogate pair removed; and two to four of the first ten in a row.

**Fixed texts** (465 at the lane size, 623 at the full): empty, blank and whitespace-only texts
(to 2,000,000 units), texts of one odd unit (NUL, BOM, lone surrogates), 23 huge literals at 40 to 2,000,000
characters, and 91 nesting shapes -- every bracket, operator chain, lambda, island, type argument and list of the
expression grammar and of the Pure, Mapping, Relational, Connection, Runtime, Data, Service and Diagram sections,
Cypher, SQL and TDS islands, and the readers that call themselves in the Relational comparison, the service-store,
Elasticsearch, data-quality, Persistence, MongoDB, connection and GraphQL grammars -- EVERY shape at 200, 5,000, 50,000 and 100,000 levels (100,000 is past the parser's
limit on every shape that nests), and at 300,000 and 1,000,000 at the full size (a shape of more than two units a
level stops where its text would pass 4,000,000 units); and the two chains the parser reads in a loop and main's
Java answers at any length, `1<1<1...` and `$x.b.b...`, at 1,000,000 links at the lane size and 4,000,000 at the
full (8,000,001 units). No shape is held shallower for time: none is read in more than linear time any more.

**Doors.** At lite-front: the lexer (`canonical_tokens`); `spec`, `lambda`, `block` and `pmcd` (with its further
errors and the toy overlay registered, as the shim asks it) at each dialect the oracle asks the text at (a fixed
text: all three), their records written by the codec; `document` and `lambdaJson`, with and without source
information, where the oracle asks the engine's dialect; for a model text the probes (`sectionHeaders`,
`elementSites`, `databaseSites`, `declarationExtents`). Each on a thread of the doors' own stack; every nesting, pump and
flood is asked AGAIN on a 12 MB stack, where a recursion the stack's floor does not hold overflows at a small
depth (that is how the 35 unguarded recursions were found, and what holds a new one). At the C boundary:
the same
asks through `lite_front`, `lite_front_model` and `lite_front_engine` (and the probes and `knownSections`), every
answer read and freed, `lite_unfreed` back to where it was after each case; about one case in five is bent into no
call the shim makes (the text raw, not a JSON literal; a literal cut short; bytes that are not UTF-8; a broken
escape; a null pointer; JSON that is no string; a door, dialect, overlay list or `spans` that is none; a 100,000-deep
JSON array) and must be refused as `INVALID_ARGUMENT`; lone surrogates cross as `\uXXXX` escapes in well-formed calls.

**The verdict.** The cases run in child processes (the test binary run again), eight at a time, because a stack
overflow aborts its process and a hang never returns. The test FAILS on: a panic (caught around each door); an abort
(the child dies: the parent names the case and the door, and another child takes the cases after it); a hang (no
answer within the time bound, 300 s per door answer by default); at the boundary also an `INTERNAL` refusal (a panic
an export caught), a well-formed call refused, an answer that is not UTF-8 or of no documented form, an answer left
unfreed. The refusals for depth are counted apart and printed: those at the parser's limit (placed), and the
stack's (unplaced), on the doors' own stack and on the small one. `LITE_FUZZ_ONLY=<case>` asks one case again in the test's own process, each door printed;
`LITE_FUZZ_DUMP=<dir>` writes a failing case's text.

## Re-run

    bazel test //rust/lite-front:front_fuzz_test //rust/lite-ffi:ffi_fuzz_test                        # the lane size
    bazel test //rust/lite-front:front_fuzz_test //rust/lite-ffi:ffi_fuzz_test \
        --test_env=LITE_FUZZ_SIZE=full --test_timeout=43200 --local_test_jobs=1 --test_output=all     # the record

Under cargo (the edit loop): `LITE_FRONT_QUESTIONS=<questions.jsonl> cargo test --release -p lite-front --test
front_fuzz -- --ignored --nocapture` (and `-p lite-ffi --test ffi_fuzz`).

## The record

Bazel (`bz.sh test`, the lane's own configuration -- fastbuild, in which MODULE.bazel optimizes the Rust crates --
`--local_test_jobs=1 --cache_test_results=no`), through `heavy.sh`, on AC, 8 child processes. Copied from the runs'
logs (`port-scratch/stageG/g5/deep2/runs/`, round 3; `port-scratch/stageG/g5/fuzz/runs/`, round 1).

**Round 3, 2026-12-22, commit `a49c2e9d9b` (the test with the deep inputs and no bound left out):**

| size | test | inputs | UTF-16 units | door answers | answers | refusals of the text | at the limit (placed) | the stack's (of them on the 12 MB stack) | boundary refusals | panics | aborts | hangs | other | digest | duration |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| lane | doors | 52,726 | 977,700,451 | 449,828 | 235,567 | 214,261 | 591 | 2,353 (2,351) | - | 0 | 0 | 0 | 0 | `345dba7ee1627c57` | 136.8 s |
| lane | C boundary | 52,726 | 977,700,451 | 372,972 | 166,091 | 163,391 | 542 | 2 (0) | 43,490 | 0 | 0 | 0 | 0 | `6f6469433fc932cb` | 83.9 s |
| full | doors | 836,799 | 14,621,619,990 | 6,930,893 | 3,645,234 | 3,285,659 | 5,237 | 28,589 (28,583) | - | 0 | 0 | 0 | 0 | `ce6d6bac0947b248` | 1,477.5 s |
| full | C boundary | 836,799 | 14,621,619,990 | 5,824,395 | 2,604,679 | 2,546,097 | 4,556 | 4 (0) | 673,619 | 0 | 0 | 0 | 0 | `df4ab0c7d5263ba5` | 850.3 s |

Inputs = 52,261 oracle texts x R + the fixed texts. The stack's refusals on the doors' own stack (2 and 6 at the
doors, 2 and 4 at the boundary) are, inferred from the capacity table and not traced input by input, the JSON
doors' emitters over the loop-read chains of 1,000,000 and 4,000,000 links (main's Java overflows there from 12,500
links on a default thread); every other refusal for depth on the doors' own stack is the limit's, placed.
Seed `0x4c49544547350004` at both sizes; R = 1 (lane), 16 (full).

- The lane size under cargo (release, 8 child processes, the same sources): doors 449,828 door answers, digest
  `345dba7ee1627c57`, 140.5 s; C boundary 372,972, digest `6f6469433fc932cb`, 83.6 s: the Bazel rows' digests.
- The slowest input of the lane size: 33.5 s for all of an input's asks at the doors (the fixed text `^A(a=` x
  100,000, 600,001 units: each door refuses it at the limit, and a refusal there unwinds 65,536 levels, 0.2 to
  0.9 s by the shape); at the full size 121.6 s (a flood of `^A(a=` x 200,000). The bound is 300 s for ONE door
  answer.

**Round 1, 2026-12-21 (the test as it then was: no text over 4,000,000 units, no nesting over 50,000 on the small
stack, the slow shapes held shallow), kept for the history:**

| size | test | commit | inputs | UTF-16 units | door answers | answers | refusals of the text (the stack's) | boundary refusals | panics | aborts | hangs | other | digest | duration |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| lane | doors | `43d9d9a5e3` | 52,585 | 901,828,615 | 437,929 | 230,587 | 207,342 (1,767) | - | 0 | 0 | 0 | 0 | `afa3fc057cb67a9c` | 193.2 s |
| lane | C boundary | `43d9d9a5e3` | 52,585 | 901,828,615 | 370,011 | 165,006 | 161,718 (94) | 43,287 | 0 | 0 | 0 | 0 | `1d37e29e05517e65` | 117.8 s |
| full | doors | `43d9d9a5e3` | 836,630 | 14,481,247,248 | 6,830,089 | 3,602,081 | 3,228,008 (25,651) | - | 0 | 0 | 0 | 0 | `433949c37b797bbf` | 2,678.0 s |
| full | C boundary | `8e1fddc6b5` | 836,630 | 14,481,247,248 | 5,820,846 | 2,604,031 | 2,541,956 (2,133) | 674,859 | 0 | 0 | 0 | 0 | `3ad036a733e22d4c` | 1,733.7 s |

Round 1's runs before those rows, and what they found (each is in "What it found"): the lane doors run at
`2416a8f28c` had 6 aborts, all on the small stack -- the drop of a 200,000-deep tree (then worked around in the
test, since fixed in the port: 3 below); the full C-boundary run at `43d9d9a5e3` had 6 `INTERNAL` refusals on 3
inputs -- a panic in lite-front, fixed in `8e1fddc6b5` (2 below).

## What it found, and the fixes

Five things: a stack overflow in the parse (fixed: a refusal, since round 3 counted and placed: 4), a panic (fixed:
Java's refusal), a stack overflow in the DROP of a parsed tree (fixed in round 2: 3), shapes read in more than
linear time (fixed: 5), and an answer too large for the JVM hand-off (open: "Open", 1).

### 1. The parse overflowed the stack

**A text nested deep enough overflowed the parse stack and aborted the process** -- through lite-ffi, the host JVM.
Minimized: `(` x 300,000 then `1` then `)` x 300,000, a 600 KB text, at the `spec` door (100,000 parses; cargo
release, 512 MB stack). The first run of the fixed texts met 35 such shapes (parentheses open or closed, collections,
lambdas, `!` and `-`, calls, `if`, `^A(a=`, the `.`/`==`/`<`/`&&`/`||` chains through the emitter, graph fetch trees,
type arguments, function types, and the Mapping and Relational operations); found on the 12 MB stack at 5,000 to
50,000 levels, each the same overflow the 512 MB stack has further out.

Main's Java on the same texts (main's jars `stageG/jars-e4a93cf2cd`, `SpecParser.parse` / `PmcdParser.parse`): on a
default thread, `StackOverflowError` from 3,000 levels (parentheses, brackets, lambdas, calls; a class body and `!`
from 10,000); on a 512 MB thread, an answer at 1,000,000. So main's answer there is its thread's stack's, never the
text's alone, and a crash on the stack every caller has by default.

**The fix** (`rust/lite-front/src/stack.rs`, commit `19b69a59fa`), a refusal where the abort was: the first door a
thread enters sets a floor 512 MB below where it stands; the heads of the recursive readers and writers -- 545
functions on a cycle of the crate's call graph, and the codec's `Writer` -- check the stack against it and, below it,
unwind (`resume_unwind`: no panic hook, nothing printed) to the door, which answers
`com.legend.parser.ParseException` with no place, "the text nests deeper than the parser's stack holds". The
allowed kind of difference: main crashes (`StackOverflowError`), the port refuses properly. It is not in the
oracle's reach (no oracle question nests that deep), so `deliberate-differences.tsv` gains no row.

- NO ANSWER MOVES: `PARSE_STACK` grew from 512 MB to 576 MB (lite-ffi's worker follows it), so a parse's budget is
  the whole stack it had and the 64 MB under the floor are the unwind's; a text that parsed before parses now. The
  three differentials after the fix: lexer 52,261 of 52,261; parser and engine doors 0 differ, the listed counts
  unchanged (Bazel, at `8e1fddc6b5`: `front_lexer_differential_test`, `front_parser_differential_test`,
  `front_engine_differential_test`, `lite_front_test`, `lite_ffi_test`, `guards_test` pass; clippy `-D warnings` and
  `fmt --check` clean).
- The refusal is the stack's, as Java's is: its depth depends on the build's frames, not on the text alone. Its
  words and class do not.
- Cost: instructions retired by the pmcd differential (87,564 questions, cargo release): 504.08e9 before, 508.31e9
  after, +0.84% (0.56 of it the Writer's check).
- The stack's position is read as the address of a local (`std::ptr::from_ref(&mark) as usize`): a place on the
  stack, not an identity. `lite-guards`' address rule lists identity conversions (`as_ptr`, `ptr::eq`, ...) and
  does not list this one; it is said here so the reader of that rule knows it exists.
- Where the checks go was computed (a name-based call graph, functions on a cycle with a body over five lines:
  `port-scratch/stageG/g5/fuzz/tools/cycles.py`), then HELD by the test: the small-stack asks abort on a recursion
  no check holds.
- What the JVM sees of the refusal was run in round 3: `//core_rust:parser_error_tests`
  (`NestingLimitRefusalTest`), 4 below.

### 2. A panic: a section of no name under a grammar registered for ""

Found by the full size at the C boundary, 3 inputs of 836,630 (cases 165043, 540120, 700799; the smallest, 85 units:
`###Pure\nClass s::Host { id: Integer[1]; name: String[0..1]; addr: String[0..1]; }\n###`, with the overlay list
`[["",false]]`, at `pmcd` in lite's and the platform's dialect). The lexer raw-skips every section that has no
built-in grammar EXCEPT the one of no name (`###` and the line's end); `model_parser::registered` took the skip for
granted (`expect`), panicked, and the export answered `ERR INTERNAL` (caught: no abort). Java's
`PmcdParser.registered` throws `IllegalStateException("section '' was lexed but its grammar is not lexable")` there
(read from main's source, not run: the registry takes grammars only from its own list and `ServiceLoader`); the port
now refuses in that class and those words (commit `8e1fddc6b5`). Where
the grammar registered under "" is LEXABLE, Java parses the section through the grammar's own Java, which lite-front
has not; the port refuses in the same class with words of its own -- a difference from main that no registry of
today reaches (inferred: the built-in and toy grammars all have names), left to the lead's eye. No oracle answer
moves (the three differentials above ran after this commit).

### 3. The drop of a very deep tree overflowed the stack (round 2: fixed)

A chain the parser reads without recursion (`1<1<1<...`, `$x.b.b.b...`, and the other left-leaning operators) builds
a tree as deep as the chain is long, and dropping it recursed in generated drop glue: through the export, 4,000,000
links answered and 5,000,000 ABORTED the process, where main's Java answers 7,000,000 on a default thread. Fixed in
the generator (`cdbe621efc`, `c444507161`): the 48 record types on a cycle drop their parts through a per-thread
worklist once the drops above have used 64 KB of stack, and the codec's writer goes on on a fresh stack near the
floor; the shim's reader reads a deep answer on a thread sized to it (`bb25cb5110`). Measured after (cargo release,
at the doors): `1<` x 7,000,000 answers (3.06 GB of JSON) and x 20,000,000 answers (8.8 GB), parse, write and drop.
The test now asks the chains at 1,000,000 (lane) and 4,000,000 (full) links, and every nesting on the 12 MB stack.

### 4. The counted limit and its placed refusal (round 3)

The stack's refusal (1) has no place, and its depth is the build's. Round 3 put a COUNTED limit above it
(`rust/lite-front/src/stack.rs`, commits `3263a846bc`, `a49c2e9d9b`): the readers that every recursion of a
grammar passes through open a level (closed by a guard on return, on an error's `?` and on an unwind); 65,536 may
be open; the reader that would open one more unwinds to the door, which answers `com.legend.parser.ParseException`
`[line:col] the text nests deeper than the parser's limit of 65536 levels` at the token that reader stood on. The
stack's floor stays beneath as the backstop.

- WHICH READERS COUNT was measured: a scratch recorder (a guard at each of the 548 `stack::check` sites) over the
  parser and engine differentials and this test's lane size found 1,325 distinct recursions (as sets of heads), 1,272
  with a reader in them, and every one passes through one of: `spec_parser` `parse_expression` (1,234 of them) and
  `parse_graph_definition`; `cursor` `parse_type`; `database_parser` `parse_atom` and `parse_comparison`'s call of
  itself; `mapping_parser` `parse_embedded_value`; `mapping_grammar` `parse_property_line`; `persistence_parser`
  `parse_entries`; `mongodb_parser` `parse_json_value`; `gql` `selection_set`, `value`; `elasticsearch_parser`
  `parse_property`; `data_quality_parser` `parse_tree_node`; `service_store_parser` `parse_group`;
  `connection_parser` `parse_aws_credentials`, `parse_vault_secret`. The walks over a parsed tree (the emitters, the
  folds, the validations) keep the stack check alone: a recursion no question and no lane input enters is not
  counted, and meets the floor (unplaced) if it is ever deep enough.
- TWO READERS THAT CALL THEMSELVES ARE NOT COUNTED, because main's Java runs them in 32-byte frames, too near the
  limit for it to stand between (found when each counted reader was given a shape of its own and measured against
  main, after `3263a846bc` had counted them; `a49c2e9d9b` took the count back): GraphQL's list type (`[[[T]]]`: main
  answers 49,171 levels on a virtual thread, 49,062 on a default one; Rust answers 2,000,000) and the declaration heads' walk over
  documentation literals in a row (`pure_head`, `platform_head`: main walks 81,250 on its main thread and refuses
  the second literal; counted, Rust had refused 65,537 of them with the limit's words where main does not
  overflow). Both keep the stack check.
- EVERY REFUSAL'S PLACE WAS CHECKED against the text asked: on all 170 rows of the capacity table that the limit
  refuses, the `[line:col]` is the token that opens level 65,537 (32,769 nestings on the two shapes that open two
  levels a level) -- inside an island and behind a wrapped door too.
- THROUGH THE JVM: `NestingLimitRefusalTest` in `//core_rust:parser_error_tests` (run under Bazel, the parser layer
  carried by the target): 70,000 parentheses are a `ParseException` at line 1, column 65,537 at every dialect; the
  lambda, block and model doors refuse the same way; 65,535 `!` answer, the records read back through the shim;
  chains of 100,000 `<1`, `.b`, `+1`, `&&true` answer. The lane's size is the target's heap's (`memory_mb`: at
  1,000,000 links the test JVM is out of heap reading the answer). Longer, outside the lane: the four chains at
  1,000,000, 2,000,000 and 4,000,000 links at `spec`, `lambda`, `block` and `pmcd`, at the three dialects, on the
  swapped class path with the library of `8b451082b5` and the JVM's default heap (16 GB): all 144 answer
  (`port-scratch/stageG/g5/deep2/runs/heap-swapped.txt`; the shim's classes there are round 2's build).
- The allowed kind of difference: main crashes (`StackOverflowError`), the port refuses properly, and answers where
  main's stack would have overflowed below the limit. No oracle question nests that deep, so
  `deliberate-differences.tsv` gains no row; the three differentials, saved and suite stores, after the commit: 0
  differ, the listed counts unchanged.
- Cost (measured against the commit before): the pmcd differential, instructions retired, three runs: 457.93 /
  457.97 / 458.12e9 before, 457.89 / 458.02 / 458.18e9 after. The benchmark's own inputs, every door, a fixed
  number of passes, instructions: small +0.2%, medium +0.18%, large +0.12%; the same binaries interleaved, user
  time, minimum of 7 rounds: 0.57 -> 0.57 s, 1.69 -> 1.69 s, 5.32 -> 5.41 s (the large class's rounds spread 5.3 to
  5.9 s). Throughput on 12 threads, the tip against `faf9c7dea3`, the two binaries interleaved, the median of 10
  rounds of 4 s (twice): the small set's `spec` door 0.990 and 0.995 of the base's, its `lambda` door 0.994 and
  0.987; the medium set's `pmcd` door (the record's thinnest row, won by 8%) 0.993 over 5 rounds; the `lex` door,
  which the change does not touch, read 0.997 to 1.011 in the same runs -- so a cost of about half a percent to one
  percent on the expression doors, at the edge of what the runs resolve. A variant with one thread-local access a
  level in place of two was built and measured no different (instructions and throughput), and was not kept.
  A refusal at the limit costs the unwind of 65,536 levels: 0.2 to 0.9 s by the shape.

### 5. More than linear time (fixed)

Round 1 measured shapes read in more than linear time (all 21 doors x dialects of one fixed text, cargo release:
`if(true, |1, |...)` 157 s at 50,000 levels; `f(...)` 23 s; `^A(a=...)` 19 s; the index, call-dot, statement and
arrow chains; a Relational filter's `and` chain) and held them shallow in the test. Main's Java is linear on them
(measured, main's jars: `if` x 100,000 62 ms, call 16 ms, new 84 ms, arrow chain 15 ms). At the tip before round 3
(`faf9c7dea3`) all but one were already linear -- the cause was in the lexer's and token stream's position
arithmetic, removed by the tuning commits of round 2 (inferred from their subjects: a column read off the line index,
a slice of a token stream a window and not a copy; not bisected). The one left was the Relational `and` chain:
`DbCursor::parse_operation` put each left operand at the head of the run's list on the way back from its recursion,
n*n/2 moves. It is now read by a loop and folded from the right (`489999906c`; a unit test holds the fold to the
recursion on 635 chains). Every shape at 10,000 / 50,000 / 100,000 levels, one door answer, cargo release
(`port-scratch/stageG/g5/deep2/runs/quad-table.tsv`, 240 rows = 76 shapes x 4 or 2 doors, before = `faf9c7dea3`):

| | before | after |
|---|---|---|
| the slowest answer at 10,000 levels, any shape | 32 ms (the Relational `and` chain) | 20 ms (an arrow chain of lambdas) |
| the Relational `and` chain at 10,000 / 50,000 / 100,000 | 32 / 338 / 1,195 ms | 12 / 68 / 133 ms |
| the same at 300,000 | 11.4 s | not asked again |
| the slowest ANSWER at 100,000 levels, any shape | 1,195 ms (that chain); every other under 213 ms | 188 ms (an arrow chain of lambdas) |
| `if` at 50,000 levels | 92 ms, an answer (round 1: 157 s for 21 answers) | 686 ms, the limit's refusal (two levels a level: 32,768) |
| a nesting past the limit at 100,000 | an answer in 15 to 92 ms, or the stack's refusal (`if`: 1.6 s) | the limit's refusal, 0.2 to 0.9 s |

The 15 shapes written in round 3, the same way (`port-scratch/stageG/g5/deep2/extra/quad-before.tsv`,
`quad-after.tsv`, 38 rows): linear before and after -- at most 8 ms at 10,000 levels and 84 ms at 100,000 before
(a Relational comparison chain); after, 8 ms at 10,000, and at 100,000 the limit's refusal (0.17 to 0.40 s) on the
shapes that nest and at most 28 ms on the others.

## Nesting capacity, against main's Java

`docs/rust-port/parser-fuzz/capacity.tsv`: 465 rows, the 91 shapes at each door that takes them (`spec` at two
dialects, `lambda`, `block`, `lambdaJson`, `pmcd` and `document` with the shape in a function body: 7; a model
shape at `pmcd` at two dialects and `document`: 3) -- the 76 shapes the test had (404 rows), and 15 written in
round 3 so that every counted reader has one (61 rows). All measured. One counted reader has no deep text: an AWS
`STSAssumeRole` nested in another is refused by main and by the port alike at the first nesting (the `aws sts role`
rows), so `parse_aws_credentials` and `parse_vault_secret` are counted but not measured deep.

- MAIN (main's jars of `e4a93cf2cd`, the flag unset, JDK 25.0.4, macOS aarch64, a warm JVM). Main sets no stack
  size anywhere (no `-Xss`, no `Thread(.., stackSize)`: read from its sources and build files), so its own settings
  are a default thread (2 MB), the main thread and a virtual thread; `-Xss1m` was asked beside them. 198 rows
  overflow (`StackOverflowError`) on one of the four; where it overflows, main's deepest answer is 718 to 81,250
  levels by the shape, the door and the thread (to 30,728 on the rows the limit refuses). The other rows are read by a loop and answer (or refuse properly) to
  the depth asked, a text of 8,000,000 units.
- RUST (cargo release, the doors' own stack). 180 rows are refused for depth: 170 at the limit, placed -- the first
  refusal at 65,536 levels (`if(.., |.., |..)` and `(x|..)` open two levels a level: 32,768) -- and 10 by the stack,
  unplaced: the `lambdaJson` and `document` doors' emitters over the arrow, `.`, `<`, `&&` and `||` chains, from
  984,375 links (main overflows there from 12,500). 285 rows have no refusal for depth to the depth asked. On NO row
  does Rust refuse for depth where main never overflows.
- THE MARGIN. Every row: Rust's deepest answer is at least 2.13 times main's deepest answer on any of main's own
  settings (the least: `!`, main 30,728, Rust 65,535; then unary `-` and the `==` chain, 24,687: 2.65 times; a GraphQL
  selection, 22,388: 2.93 times; `if`, 3,629 against 32,767: 9 times). The margin is over what was MEASURED: main's
  depth is its JIT's frames' (the documentation walk went 60,937 deep on a default thread and 81,250 on the main
  thread), so a margin is not a proof.
- AT MAIN'S OWN DEPTHS. Rust asked at exactly main's deepest answered level of each row on each of main's four
  settings (1,860 comparisons): the same outcome class as main (an answer where main answers, a `ParseException`
  where main refuses) on every one.
- THE STACK UNDER THE LIMIT. Before the limit the stack refused from 96,875 levels (`if`) to 843,750 (a graph fetch
  tree) by the shape; at the limit the hungriest shape has used 0.34 of the doors' stack.
- NOT MAIN'S SETTING: on an 8 MB thread (`-Xss8m`, asked as a proxy for a native image on an 8 MB host thread; main
  does not set it) main answers deeper than the limit on 55 rows of 14 shapes (`!` to 146,875 levels; the `==` chain, a graph
  fetch tree, a derived property, nested type arguments, a function type, a Relational comparison chain, a
  service group, a data-quality tree, a MongoDB schema's JSON, a GraphQL selection and value).

## Open

1. **AWAITS A RULING: an answer of more than 2^31 bytes through the JVM hand-off.** A loop-built chain of 5,000,000
   links and more (`1<1<...`, a 10 MB text) answers natively (measured at the doors: 7,000,000 = 3.06 GB of JSON,
   20,000,000 = 8.8 GB), but through the hand-off its JSON answer is over 2^31 bytes and the shim's
   `MemorySegment.getString` throws `IllegalArgumentException` "String too large" (measured, swapped class path,
   `-Xmx24g`: 4,800,000 answers, 5,000,000 throws; the answer is freed). Main's Java answers that chain to
   20,000,000 links at every door and dialect on its default heap (40,000,000 at `spec`; `OutOfMemoryError` at
   80,000,000). A valid input main answers that the swapped path does not: not fixed, and not this test's to hide --
   the full size's chain is 4,000,000 links, under it. For the ruling: where the line is (a text's size, the
   answer's), or a reader over the native answer that needs no `String`.
2. **The stack's refusal is still what a walk AFTER the parse answers** (unplaced): the JSON doors' emitters over a
   loop-read chain of about 1,000,000 links and more (main: `StackOverflowError` from 12,500), and any recursion no
   counted reader stands on (none is known: every recursion the differentials and the lane size enter is counted).
   A refusal, never an abort; the small stack's asks hold it.
3. **The limit against an 8 MB host thread.** 65,536 is above every depth main answers on its own settings, and
   below what its Java would answer on an 8 MB thread on 55 rows (above). If a native image of main's parser on such
   a thread is ever the yardstick, the limit and the doors' stack rise together (the stack holds 2.9 times the limit
   on the hungriest shape).
4. **The lane registries** (`gates/BUILD.bazel`, `tools/ci/shards*.json`) do not name the two targets: left to the
   lead (stageO/REMAINDER.md group (b)); a drafted patch is `port-scratch/stageG/g5/fuzz/registry.patch`.
