# The parser's seeded mutation test (stage G, G5: the parser gate's item 4)

Item 4 of the owner's seven-item bar for a layer (ruling 63, docs/rust-port/PHASE3_SHIM_DESIGN.md section 10): "0
panics, a committed seeded mutation/fuzz test with its run's numbers". Phase 2's mutation runs (PHASE2.md: 1,530,080
and 153,008 door answers) were never committed. This is the committed test, its record, what it found, and the
parser's nesting capacity measured against main's Java.

State (2026-12-22, G5 round 4): 0 panics, 0 aborts, 0 hangs at both sizes with NO bound left out of the test; a text
nested past 65,536 levels is refused at the token that passes the limit; a chain read in a loop answers at any
length natively. Round 4, under the owner's ruling of 2026-12-22: through the JVM hand-off a text whose answer no
Java `String` holds (more than 2,147,483,639 bytes; a 10 MB chain of 5,000,000 links) is REFUSED, placed -- a LISTED
DIFFERENCE FROM MAIN, which answers it ("What it found", 6) -- and NO REFUSAL OF THE PORT'S OWN IS UNPLACED any more:
the stack's is placed at the text's start (7, with the audit of every refusal). Round 5 took every run again at
the tip `dcd5e018e4` (the capped writer of `bcff3977ac`; mimalloc the library's allocator): the record's first rows.
Its audit measured ONE refusal in the port's own words that a text reaches with no place, outside the parser's
doors: the probe `declarationExtents`' `IllegalStateException` on a native declaration with no `;` (7; Open, 9).

Every number below is MEASURED unless it says inferred; a run's numbers are copied from its log.

## The test

| | |
|---|---|
| engine | `rust/lite-front/tests/support/fuzz.rs` (the cases, the child processes, the verdict) |
| at the doors | `rust/lite-front/tests/front_fuzz.rs`, `//rust/lite-front:front_fuzz_test` |
| at the C boundary | `rust/lite-ffi/tests/ffi_fuzz.rs`, `//rust/lite-ffi:ffi_fuzz_test` |
| seed | `0x4c49544547350004` (`fuzz::SEED`; the boundary's bends: the same seed xor `0xFF1`) |
| inputs | the front oracle's 52,261 texts (`rust/oracles/front/questions.jsonl.zst`), each mutated `R` times (a mutation makes no text longer than 4,000,000 UTF-16 units), and a fixed list of texts (the longest: 2,000,002 units at the lane size, 10,000,002 at the full) |
| sizes | `lane`: R = 1, fixed nestings to 100,000 deep (past the parser's limit), loop-read chains to 1,000,000 links. `full` (`LITE_FUZZ_SIZE=full`): R = 16, fixed nestings to 1,000,000 deep, chains to 5,000,000 links (round 4; 4,000,000 until then) |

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
Java answers at any length, `1<1<1...` and `$x.b.b...`, at 1,000,000 links at the lane size and 5,000,000 at the
full (10,000,001 units: the `<` chain's records are then more than 2^31 bytes, which the doors answer and the C
boundary refuses as too large for its caller, 6 below). No shape is held shallower for time: none is read in more than
linear time any more.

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
unfreed; and, since round 4, on a refusal in the port's own words -- the stack's, the limit's, the size's -- that has
no line above 0, and at the doors on any refusal of an answer as too large (natively every answer is written). The
refusals for depth are counted apart and printed: those at the parser's limit (placed at the token that passes it),
and the stack's (placed at the text's start), on the doors' own stack and on the small one; and, at the boundary,
the refusals of an answer too large for the host.

**The size's refusal at the boundary** (round 4). Three fixed texts -- the `<` and `.` chains of 5,000 links and the
`<` chain of 1,000,000 -- are asked AGAIN, as the shim asks them, at seven exports (`spec`, `lambda`, `block`,
`sections`, the model door and `document` with the chain in a function, `lambdaJson`) with the host's limit lowered
to 200,000 bytes (`lite_answer_limit`): each must be the door's `E` answer in the size's words, a `ParseException`
at line 1, column 1 (the engine doors over the 1,000,000-link chain may answer the stack's refusal first); then
with the limit back, where each must answer. At the full size the 5,000,000-link `<` chain is asked once more at
`spec` with the JVM's own limits and must be refused the same way. `LITE_FUZZ_ONLY=<case>` asks one case again in the
test's own process, each door printed;
`LITE_FUZZ_DUMP=<dir>` writes a failing case's text.

## Re-run

    bazel test //rust/lite-front:front_fuzz_test //rust/lite-ffi:ffi_fuzz_test                        # the lane size
    bazel test //rust/lite-front:front_fuzz_test //rust/lite-ffi:ffi_fuzz_test \
        --test_env=LITE_FUZZ_SIZE=full --test_timeout=43200 --local_test_jobs=1 --test_output=all     # the record
    bazel test //core_rust:parser_error_tests --//core_rust:swap=//core_rust:parser                   # the JVM's refusals, the limit lowered
    bazel test //core_rust:parser_error_tests --//core_rust:swap=//core_rust:parser \
        --jvmopt=-Dlegend.lite.answerTooLarge=full                                                    # and the real 10 MB text (7 GB)

Under cargo (the edit loop): `LITE_FRONT_QUESTIONS=<questions.jsonl> cargo test --release -p lite-front --test
front_fuzz -- --ignored --nocapture` (and `-p lite-ffi --test ffi_fuzz`).

## The record

Bazel (`bz.sh test`, the lane's own configuration -- fastbuild, in which MODULE.bazel optimizes the Rust crates --
`--local_test_jobs=1 --cache_test_results=no`), through `heavy.sh`, on AC, 8 child processes. Copied from the runs'
logs (`port-scratch/stageG/g5/large2/runs/`, round 5; `port-scratch/stageG/g5/large/runs/`, round 4;
`port-scratch/stageG/g5/deep2/runs/`, round 3; `port-scratch/stageG/g5/fuzz/runs/`, round 1).

**Round 5, 2026-12-22, the tip `dcd5e018e4` (every run taken again: since round 4's rows the capped writer looks
at its cap every 64 MB of stack, `bcff3977ac`, and the library's allocator is mimalloc):**

| size | test | inputs | UTF-16 units | door answers | answers | refusals of the text | at the limit (placed) | the stack's, placed at 1:1 (of them on the 12 MB stack) | too large for the host (placed at 1:1) | boundary refusals | panics | aborts | hangs | other | digest | duration |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| lane | doors | 52,726 | 977,700,451 | 449,828 | 235,567 | 214,261 | 591 | 2,353 (2,351) | 0 | - | 0 | 0 | 0 | 0 | `345dba7ee1627c57` | 439.4 s |
| lane | C boundary | 52,726 | 977,700,451 | 373,014 | 166,110 | 163,414 | 542 | 6 (0) | 19 | 43,490 | 0 | 0 | 0 | 0 | `1adf430c69d67f54` | 248.6 s |
| full | doors | 836,799 | 14,625,619,990 | 6,930,893 | 3,645,234 | 3,285,659 | 5,237 | 28,589 (28,583) | 0 | - | 0 | 0 | 0 | 0 | `9fcd5e7fb62a613c` | 1,892.9 s |
| full | C boundary | 836,799 | 14,625,619,990 | 5,824,438 | 2,604,689 | 2,546,130 | 4,556 | 8 (0) | 29 | 673,619 | 0 | 0 | 0 | 0 | `e78141133374fae6` | 863.9 s |

**Taken again on the library that ships, 2026-12-23, the tip `35fca13a60` (mimalloc built from its v2 sources; the
rows above ran on v3's, which killed the JVM in one suite test -- docs/rust-port/PARSER_BENCH.md, "The allocator")**:
the full size under Bazel, 8 jobs: doors 6,930,893 door answers in 1,870.8 s, C boundary 5,824,438 in 1,234.0 s
(29 too large, 8 the stack's, all placed); panics 0, aborts 0, hangs 0, other failures 0; every count and both
digests (`9fcd5e7fb62a613c`, `e78141133374fae6`) are the rows' above. The JVM's full case
(`//core_rust:parser_error_tests` with `-Dlegend.lite.answerTooLarge=full` under the parser's swap) passes.

**Every count and all four digests are round 4's**: no answer and no refusal moved between `f1e9c47ad4` and the tip,
at the doors or through the exports. Under Bazel through `heavy.sh`, on AC, 8 child processes, seed and R as round
3's. The lane rows are from the run of `//rust/... //core_rust:all //tools/guards:all` under
`--//core_rust:swap=//core_rust:parser` (the two tests ran, not cached, beside that run's other tests and another
helper's Bazel run: the durations are a loaded machine's; `port-scratch/stageG/g5/large2/runs/e.parser.bz.log`, the
tests' logs in `runs/testlogs/`); the full rows are the two tests alone, `--local_test_jobs=1
--cache_test_results=no` (`runs/full2.bz.log`), the machine swapping while the doors ran (the slowest input, the
5,000,000-link `<` chain, took 203.5 s for all its asks; the bound is 300 s for ONE door answer). That Bazel run
under the parser's swap: 67 test targets, 64 pass, 2 skipped (`//tools/guards:classpath_test` and
`markdown_inputs_test`, which run on Linux alone), 1 fails -- `//tools/guards:compile_only_test`
(`theFixturesAreFlaggedExactly`), the listed `structure` row of `core_rust/swap/parser/SWAP_DIFFERENCES.tsv`; with
the flag unset: 65 pass, 2 skipped, 0 fail (`runs/e.unset.bz.log`). The three differentials at the tip, saved and
suite stores, under cargo (`runs/c3.ck.txt`): lexer 52,261 of 52,261 and 85,253 of 85,253; parser and engine doors
0 differ, the listed counts round 4's.


**Round 4, 2026-12-22, commit `f1e9c47ad4` (the size's refusal and the placed stack refusal in the test; the full
size's chains 5,000,000 links):**

| size | test | inputs | UTF-16 units | door answers | answers | refusals of the text | at the limit (placed) | the stack's, placed at 1:1 (of them on the 12 MB stack) | too large for the host (placed at 1:1) | boundary refusals | panics | aborts | hangs | other | digest | duration |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| lane | doors | 52,726 | 977,700,451 | 449,828 | 235,567 | 214,261 | 591 | 2,353 (2,351) | 0 | - | 0 | 0 | 0 | 0 | `345dba7ee1627c57` | 260.6 s |
| lane | C boundary | 52,726 | 977,700,451 | 373,014 | 166,110 | 163,414 | 542 | 6 (0) | 19 | 43,490 | 0 | 0 | 0 | 0 | `1adf430c69d67f54` | 170.8 s |
| full | doors | 836,799 | 14,625,619,990 | 6,930,893 | 3,645,234 | 3,285,659 | 5,237 | 28,589 (28,583) | 0 | - | 0 | 0 | 0 | 0 | `9fcd5e7fb62a613c` | 1,660.5 s |
| full | C boundary | 836,799 | 14,625,619,990 | 5,824,438 | 2,604,689 | 2,546,130 | 4,556 | 8 (0) | 29 | 673,619 | 0 | 0 | 0 | 0 | `e78141133374fae6` | 858.8 s |

Under Bazel through `heavy.sh`, the machine loaded by other runs (the durations are not round 3's to compare);
`port-scratch/stageG/g5/large/runs/b.parser.bz.log` (lane), `full.bz.log` (full). Seed and R as round 3's.
**The lane at the doors has round 3's digest**: no native answer moved, and the stack's 2,353 refusals are the same
answers but for their place, which the digest does not carry. At the C boundary the lane has 42 door answers more
than round 3's (3 chains x 7 exports x 2 asks, under the lowered limit and with it back): 19 refusals of the size, 19
answers, and 4 more of the stack's (the engine-JSON doors over the 1,000,000-link chain, asked twice more), so its
digest is not round 3's; every other count is round 3's. At the full size the two loop-read
chains are 5,000,000 links where round 3's were 4,000,000 (4,000,000 units more), so neither digest is round 3's; at
the doors every COUNT is round 3's (the 5,000,000-link `<` chain answers natively, 2.18 GB of records a door). At
the C boundary there are 43 door answers more than round 3's (the 42 of the lane's kind and the 5,000,000-link chain
asked once more at `spec` with the JVM's own limits), and the 29 refusals of the size are, inferred from the counts
and not traced ask by ask: 19 under the lowered limit, that one, and 9 ordinary asks of the 5,000,000-link `<`
chain that round 3's 4,000,000-link chain answered (answers: 19 more, 9 fewer; the stack's: 4 more, as in the lane).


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

Six things: a stack overflow in the parse (fixed: a refusal, since round 3 counted and placed: 4), a panic (fixed:
Java's refusal), a stack overflow in the DROP of a parsed tree (fixed in round 2: 3), shapes read in more than
linear time (fixed: 5), an answer too large for the JVM hand-off (round 4, the owner's ruling: refused, placed, and
listed as a difference from main: 6), and a refusal with no place (round 4: placed; the audit: 7).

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
`com.legend.parser.ParseException`, "the text nests deeper than the parser's stack holds" -- with no place until
round 4, since then at the text's start, `[1:1]` (7 below). The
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
The test now asks the chains at 1,000,000 (lane) and 4,000,000 (full; 5,000,000 since round 4) links, and every
nesting on the 12 MB stack.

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
  counted, and meets the floor (its refusal placed at the text's start since round 4: 7) if it is ever deep enough.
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

### 6. An answer too large for the JVM hand-off (round 4: refused, placed; a LISTED DIFFERENCE FROM MAIN)

**Class `behaviour-through-the-hand-off`, owner-ruled 2026-12-22: NOT an error-only difference -- main answers these
texts.** (Also under its own heading in `rust/lite-front/PARITY.md`.)

The Rust parser's answer crosses to Java as one string, and a Java `String` ends: `MemorySegment.getString` refuses a
C string of more than `Integer.MAX_VALUE - 8` = 2,147,483,639 bytes (`IllegalArgumentException` "String too large"),
and a `String` holding a character above U+00FF is UTF-16, which `new String(bytes, UTF_8)` sizes by the bytes it
decodes and refuses from `Integer.MAX_VALUE >> 1` = 1,073,741,823 of them (`OutOfMemoryError` "UTF16 String size is
..") -- both read in the sources of the JDK the build runs (25.0.4: `jdk.internal.foreign.StringSupport`,
`java.lang.String`'s UTF-8 constructor, `StringUTF16.newBytesLength`). A loop-built chain of 5,000,000 links
(`1<1<...`, a 10 MB text) has records of more than 2^31 bytes: main's Java answers it (to 20,000,000 links at every
door and dialect, 40,000,000 at `spec`: round 2), native Rust answers it (7,000,000 = 3.06 GB of JSON, 20,000,000 =
8.8 GB), and the hand-off threw the raw `IllegalArgumentException` (round 2, measured).

**The ruling** (the owner, 2026-12-22): through the hand-off such a text is REFUSED with a placed error; native Rust
keeps answering; no streamed reader. **What was built** (`rust/lite-ffi/src/lib.rs`, `rust/lite-front/src/codec.rs`,
commit `167590e3ad`):

- The door answers `E`: a `com.legend.parser.ParseException`, `[1:1] answer too large: the text's answer is more
  than the 2147483639 bytes its caller takes` (or `1073741822`, the wide limit). `ParseException` because it is the
  class every caller of a parser door takes as "this text is refused, here"; line 1, column 1, the start of the
  whole text, because no token is at fault -- the place `JavaError::placed` gives a refusal no token holds.
- The size is decided in `lite-ffi`, on the bytes of the whole folded answer (`OK\n`, the door's prefix, the
  records), exact to the byte, on the text as Rust holds it and before any copy across (the door's prefix, the fold,
  the C string, Java's array). A DEEP answer is cut short a step after it passes the limit: a CAPPED writer
  (`codec::capped`: `lite-ffi`'s exports alone) holds itself to a floor at most 64 MB of stack below where it
  stands, on its first stack and on each it goes on on (`Writer::floor_under`, `CAPPED_STEP`; commit `bcff3977ac`),
  and looks at its length each time it meets that floor. Until that commit it looked only where it changed stack at
  the thread's floor, 512 MB down, and under a cap of 200,000 bytes a 1,200,000-link chain (522 MB of records) was
  WRITTEN WHOLE (measured before the change: the commit's message). MEASURED at the tip `dcd5e018e4`
  (`port-scratch/stageG/g5/large2/runs/cut.txt`; a scratch probe on the doors' own stack, the writer capped at
  200,000 bytes, where no caller judges a length): the `<` chains of 1,200,000, 3,000,000, 5,000,000 and 8,000,000
  links are each CUT by the writer's own unwind, the parse and the cut together 1.1, 1.6, 2.0 and 2.8 s. NOT
  measured: how many bytes are written between the limit and the cut (inferred from the code: what 64 MB of the
  writer's stack holds, some hundreds of thousands of links). The 20,000,000-link chain (8.8 GB of records natively)
  is refused through the JVM in 9.5 s on a 512 MB heap (measured, below); that its writer stopped a step past
  2,147,483,639 bytes and did not write the 8.8 GB is inferred from the code and from that probe, not read off that
  run. An uncapped writer -- every native answer -- has the thread's floor alone: its hot path is untouched (cost
  below). An answer that is large and NOT deep is written whole once (its size is known only then) and refused on
  its length.
- The limits are the library's own (`ANSWER_MAX`, `WIDE_ANSWER_MAX`), and can only be LOWERED, by a test, through
  the export `lite_answer_limit` (`Lite.answerLimit`; it uses a downcall descriptor the shim already has). Any other
  export's answer past the limit (a dialect's, the echo's) is the boundary's `INVALID_ARGUMENT`: it has no parsed
  text to place a refusal in.
- Native Rust is unchanged: the doors set no cap (`front_fuzz` fails on a too-large refusal at the doors, and its
  lane digest is round 3's, `345dba7ee1627c57`).

**The measured threshold** (measured 2026-12-22 at `167590e3ad`, `port-scratch/stageG/g5/large/runs/t1.thr.txt`,
and again at the tip `dcd5e018e4`, `port-scratch/stageG/g5/large2/runs/t2.thr.txt`: the same six rows to the link
and the byte; through `lite-ffi`'s exports with the JVM's own limits; the last text answered / the first refused):

  | door | text | last answered: links / text bytes / answer bytes | first refused: links / text bytes | limit, bytes |
  |---|---|---|---|---|
  | `spec` | `1<1<1...` | 4,919,234 / 9,838,469 / 2,147,483,212 | 4,919,235 / 9,838,471 | 2,147,483,639 |
  | `lambda` | `1<1<1...` | 4,919,234 / 9,838,469 / 2,147,483,323 | 4,919,235 / 9,838,471 | 2,147,483,639 |
  | `block` | `1<1<1...` | 4,919,234 / 9,838,469 / 2,147,483,214 | 4,919,235 / 9,838,471 | 2,147,483,639 |
  | `pmcd` (the model door) | the chain as a function's body | 4,919,232 / 9,838,493 / 2,147,483,223 | 4,919,233 / 9,838,495 | 2,147,483,639 |
  | `sections` | the chain as a function's body | 4,919,232 / 9,838,493 / 2,147,483,242 | 4,919,233 / 9,838,495 | 2,147,483,639 |
  | `spec`, a wide answer | `'€'<1<1...` | 2,462,159 / 4,924,323 / 1,073,741,455 | 2,462,160 / 4,924,325 | 1,073,741,822 |

A link of `<1` is 2 bytes of text and 437 bytes of records, at every door. So the hand-off refuses a `<` chain from
  4,919,235 links (a 9.84 MB text; 4,919,233 inside a function), and from 2,462,160 links (4.92 MB) when the text
  holds one character above U+00FF. Other shapes have other bytes a link and so other thresholds, NOT measured: the
  `.` chain of round 2 (`$x.b.b...`) answered 5,000,000 links through the hand-off there, so its threshold is above
  that. The engine-JSON doors (`lambdaJson`, `document`) are not in the table: over a chain they answer the stack's
  placed refusal from about 984,375 links, far below 2 GiB of JSON (and main's Java overflows there from 12,500); the
  size's refusal at those doors is held by the tests under a lowered limit only.

**Through the JVM** (measured 2026-12-22, JDK 25.0.4, main's jars of `e4a93cf2cd` under the parser's overlay classes,
`com.legend.parser.SpecParser.parse`; `port-scratch/stageG/g5/large/runs/tip.jvm.txt`, `base.jvm.txt`,
`b.small.jvm.txt`): the two edges are the ones measured in Rust, to the
link. At `167590e3ad` on a 24 GB heap: 4,919,234 links ANSWER (7.7 s) and 4,919,235, 5,000,000 and 7,000,000 are
`ParseException` line 1 column 1, `[1:1] answer too large: the text's answer is more than the 2147483639 bytes its
caller takes` (2.2 to 3.0 s); with `'€'` first, 2,462,159 links ANSWER (14.1 s) and 2,462,160 and 2,600,000 are
the same refusal with `1073741822`; 0 answers unfreed after each. At the base `531d61613f` the same two first
refusals were `java.lang.IllegalArgumentException: String too large: MemorySegment{..}` and
`java.lang.OutOfMemoryError: UTF16 String size is 1073741892, should be less than 1073741823`. On a 512 MB heap the
5,000,000-link text and the wide 2,600,000-link text are refused the same way in 2.1 s and 1.0 s, the process
holding 7.0 GB at its largest (at `167590e3ad`, before the writer's 64 MB step; inferred: the parsed tree, the
answer written until the cut and the writer's stacks, in Rust).
`//core_rust:parser_error_tests` with `--jvmopt=-Dlegend.lite.answerTooLarge=full`: 18 tests, none skipped, pass.

**Through the JVM at the tip `dcd5e018e4`** (round 5, measured 2026-12-22, the same class path with the tip's
overlay classes and library; `port-scratch/stageG/g5/large2/runs/edge2.jvm.txt`, `c20.jvm.txt`, `s20.jvm.txt`, `s5.jvm.txt`, `sw.jvm.txt`): on a
24 GB heap the four edges are the same -- 4,919,234 links ANSWER (26.7 s) and 4,919,235 are the `ParseException` at
line 1, column 1 (2.2 s); with `'€'` first 2,462,159 ANSWER (16.6 s) and 2,462,160 are refused (1.0 s); 0 answers
unfreed after each. On a 512 MB heap, in one JVM: **20,000,000 links** (a 40 MB text; main's measured ceiling at
every door) are the same `ParseException` at line 1, column 1 in 9.5 s, then 5,000,000 in 2.1 s and the wide
2,600,000 in 1.1 s, 0 unfreed, the process 22.9 GB at its largest (peak footprint 19.5 GB) -- so nothing of the
answer is copied into Java (its heap is 512 MB), and Rust's side is the 20,000,000-link tree and what was written
until the cut (the split is inferred, not measured). One ask a JVM, the same heap: 20,000,000 links 8.8 s, 22.9 GB
at the largest (peak footprint 19.5 GB); 5,000,000 links 2.2 s, 7.2 GB (6.3 GB); the wide 2,600,000 links 1.1 s,
3.8 GB (3.7 GB). `//core_rust:parser_error_tests` with
`--jvmopt=-Dlegend.lite.answerTooLarge=full` at the tip: 18 tests found, 0 skipped, 18 pass
(`e.jvmfull.bz.log`).

**In the tests.** `lite-ffi`'s unit tests: at every parser export the limit lowered to the answer's own length
answers it, and one byte lower refuses it in those words at line 1, column 1; the wide limit refuses an answer with
U+20AC and not one with U+00E9 or an escaped surrogate; an error and a probe past the limit are refused too. The
mutation test at the C boundary: the `<` and `.` chains of 5,000 links and the `<` chain of 1,000,000 are asked
again at seven exports (`spec`, `lambda`, `block`, `sections`, the model door, `document`, `lambdaJson`) under a
limit lowered to 200,000 bytes, where each must refuse that way (the 1,000,000-link chain is cut short by the
writer), and again with the limit back, where each must answer; at the FULL size the 5,000,000-link chain is asked
as the shim asks it, the limits the JVM's own, and must be refused. `//core_rust:parser_error_tests`
(`AnswerTooLargeRefusalTest`): every door of the parser's shadows under a lowered limit, in the lane (the target's
heap is 512 MB; the real case's process holds 7.2 GB at its largest, measured at the tip); the real 10 MB text with
`-Dlegend.lite.answerTooLarge=full`.

**Cost** (measured at `167590e3ad`'s tree against the base `531d61613f`, instructions retired, the runs interleaved,
on a machine loaded by other runs; `port-scratch/stageG/g5/large/runs/cost1.txt`): the writer's hot path is not
touched (`Writer::new` reads one more thread-local; the length is compared where the writer changes stack, and once
an answer in `lite-ffi`). The `pmcd` differential (it writes every record): 459.89 / 459.95 / 460.23e9 before,
459.63 / 459.91 / 461.72e9 after (the last a 253 s run under load). The benchmark's own inputs through
`parser_bench_native` (which calls no codec): small x200 2.7237 to 2.7296e9 before, 2.7216 to 2.7301e9 after; medium
x20 6.8923 to 6.8929e9 before, 6.8967 to 6.9111e9 after; large x2 21.38 to 21.54e9 before, 21.31 to 21.43e9 after.
Inside the runs' spread; no benchmark row was re-recorded (the record is the lead's).

### 7. Every refusal has a place, or is main's own -- but one probe's (round 4: the audit; round 5: measured)

The owner's ruling: no unplaced refusal of the port's own may remain. Until round 4 the stack's refusal (1) had no
place. It is now placed at the text's start, `[1:1] the text nests deeper than the parser's stack holds` (commit
`167590e3ad`; `stack::WHOLE_TEXT`): where the stack ran out is the build's frames', not the text's, so no token is the
one at fault, and line 1, column 1 is the place a refusal of the whole text has. The emitters were NOT rewritten to
walk a chain without recursion: where they meet the floor (the `lambdaJson` and `document` doors over a chain of
984,375 links and more) main's Java does not answer either -- it overflows from 12,500 links on a default thread
(`capacity.tsv`: 12,187 answered, 12,500 `StackOverflowError`; 46,250 on an 8 MB thread) -- so the port's placed
refusal there is a crash made a refusal, the allowed kind. (At `spec`, `lambda`, `block` and `pmcd`, where main
answers a chain of 20,000,000, the port answers: the codec's writer goes on on another stack.)

Every refusal `lite-front` and `lite-ffi` can produce, read from the sources at the tip `dcd5e018e4` (the three
`resume_unwind` payloads of `stack.rs`; `JavaError`'s constructors `parse`, `parse_at`, `parse_unplaced`, `of`,
`java` and the struct literals outside them (`refused_at_section`, `a_column_before`, `placed`, `emitter::npe`,
`model_parser`); `lite-ffi`'s `Refusal`s) -- and, round 5, MEASURED: a census of
every refusal with no line above 0 that the doors gave the mutation test's lane inputs (a scratch line in
`front_fuzz.rs`'s `refusal`, not committed, in a scratch worktree at the tip; the run's digest is the lane's,
`345dba7ee1627c57`; `port-scratch/stageG/g5/large2/runs/census.tsv`, `census.log`). Of the lane's 214,261 refusals
of a text, **1,140 have no line above 0, in 8 wordings; 7 are main's own words and 1 is the port's (the probe's row
below)**. The census sees the first refusal of `spec`, `lambda`, `block`, `pmcd`, `document`, `lambdaJson` and of the
probes `elementSites`, `databaseSites` and `declarationExtents`; not `pmcd`'s further errors.

| refusal | raised by | class or kind | place | state | in the census (lane) |
|---|---|---|---|---|---|
| a nesting past 65,536 levels | `stack::descend` (the counted readers) | `ParseException` | the token that opens level 65,537 | placed since round 3 | 0 unplaced (591 placed) |
| the stack's floor | `stack::check` (the recursive heads, the codec's writer); answered by `stack::guarded` | `ParseException` | the text's start, 1:1 | **PLACED in round 4** (was unplaced) | 0 unplaced (2,353 placed) |
| an answer too large for the host | `lite-ffi` (`held`, the doors' prefixing), `codec::capped` (the writer's `past_cap`) | `ParseException` | the text's start, 1:1 | **new in round 4** (was Java's raw `IllegalArgumentException` / `OutOfMemoryError`) | not at the doors (natively none); at the boundary 19 placed |
| a refusal in flight (`Refused`, `RefusedAtSection`: PARITY's rulings) | the parsers; `JavaError::placed`, `at_section` | `ParseException` | its token, its section's start, or the text's start (`placed`: 1:1 when a section's refusal knows no token) | placed (PARITY). Three sites give a refusal in flight the place 0:0 when a record has no span (`emitter.rs` a graph-fetch argument, `tail_emitter.rs` a data-quality context, twice): no parsed text makes such a record (inferred: the parsers fill those spans). `mongodb_parser`'s in-flight kind (`lite.front.JsonSchemaKind`) is caught in its own parser and placed there (read) | 0 unplaced |
| main's own unplaced `ParseException`s, mirrored | `cursor::throw_at` on an EMPTY token stream (`expected expression, got end of input`, `expected identifier, got EOF`); `spec_parser` `->subType() is supported only at root level`, `a ->subType() body must not be empty`; `Embedded runtime must not be empty` | `ParseException`, line 0 | none, AS MAIN'S -- READ in main's sources: `TokenStreamCursor.throwAt` throws the one-argument `ParseException` (line 0) on an empty token stream, which is where `SpecParser`'s `error("expected expression, got end of input")`, the cursor's `expected identifier, got ..` and `RuntimeSectionGrammar`'s `ic.error("Embedded runtime must not be empty")` (an island of no token; its cursor does not override `error`) land; the two `->subType()` sites call the one-argument constructor. Main was not run on the census's inputs | kept: main's answer; placing it would move the differentials | 801: 467, 5, 18, 10, 301 |
| main's raw JDK classes, mirrored | `JavaError::of` (4 sites: `mongodb_parser`, `mapping_emitter` twice, `doors::stripped`) and `JavaError::java` (8 sites: the emitters' `unsupported` / `illegal_argument` / `illegal_state`, `tail_emitter` twice, `normalizer_methods_e2` twice, `ustr`), `emitter::npe` (21 calls) (PARITY, "What the rulings left") | `java.lang.IllegalArgumentException`, `IllegalStateException`, `UnsupportedOperationException`, `NullPointerException`, `IndexOutOfBoundsException`, `ClassCastException`, `StringIndexOutOfBoundsException` | none, as main's | kept: main's answer. READ in round 5: the words of the sites that carry their own are in main's Java (`ProtocolEmitter`'s three null-check messages, `ConstraintDefinition`'s `is a function-ref binding`, `Json.java`'s two) or are the JVM's own for the class (the index and cast messages); the callers of the three emitter helpers and of `npe(None)` were not re-read in round 5 (PARITY's census of 2026-11-09 stands for them) | 157, all `IllegalArgumentException` of `SourceInformation.stripAll`'s `Json.parse` (139 `Nesting depth exceeds limit of 4096`, 18 `Invalid number: expected digit`: main's `Json.java`'s words) |
| a section of no name under a grammar registered for "" (2 above) | `model_parser.rs` | `java.lang.IllegalStateException` | none | main's class and words where the grammar is not lexable; where it is lexable, THE PORT'S OWN WORDS in main's class, unplaced, where main parses -- no registry of today reaches it (inferred: 2 above) | 0 |
| **a native declaration with no `;`, at the probe `declarationExtents`** | `probes.rs` `declaration_extents` | `java.lang.IllegalStateException`, `a native declaration without ';' at token N` | **NONE: the port's own words, unplaced** | kept by PARITY ("What the rulings left": the prelude generator's own loud failure, rulings 6 and 7 of phase 2). Not a parser door: main's Java has no `declarationExtents` (read: no hit under `core/`), and in the tree the probe is called by `RustParserProvider.declarationExtents` -- which no Java calls -- and by the two mutation tests (read: every `.java`, `.rs`, `.bzl`, `.bazel`, `.py` and `.sh`), so no user's text reaches it on the swapped path today. **Left for the lead: the one refusal of the port's own a text reaches without a place** | **182** |
| a door that is none, natively | `doors::answer_form`, `engine_forms` (the differential tests' entries) | the class string `door not ported` | none: there is no text | not reached by `lite-ffi` (it refuses an unknown door itself, below: read) | 0 |
| a call that is no call | `lite-ffi`: a null or non-UTF-8 argument, no such door or dialect, a text that is no JSON string, malformed overlays, a malformed packed token stream, malformed limits or probe spec | `ERR INVALID_ARGUMENT` | none: there is no text | not a refusal of a text; the shim makes no such call (the mutation test: only its bent calls get one) | at the boundary: 43,490, the bent calls |
| another export's answer too large | `lite-ffi` `into_c` (a dialect's, the echo's, a probe's answer) | `ERR INVALID_ARGUMENT` | none: no parsed text | new net in round 4; not the parser's doors (they decide their own first) | - |
| a caught panic; a worker that did not start or ended; a NUL in an answer | `lite-ffi` `respond`, `on_big_stack`, `into_c` | `ERR INTERNAL` | none | a defect or the OS's failure, never a refusal of a text; the mutation test FAILS on any (0 in every run) | 0 |

Not audited: `lite_dialect`'s refusals and `lite-ffi`'s error probes (`lite_probe_refusal`, the compile-error
probe: the dialects' and the errors' seams, not the parser layer). Held by the committed tests: the mutation test
fails, at the doors and at the boundary, on a refusal in the port's own words -- the stack's, the limit's, the
size's -- with no line above 0. It does NOT hold the other rows: the census above is a scratch measurement of the
lane size at the tip, not a committed check.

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
  refusal at 65,536 levels (`if(.., |.., |..)` and `(x|..)` open two levels a level: 32,768) -- and 10 by the stack
  (placed at the text's start since round 4): the `lambdaJson` and `document` doors' emitters over the arrow, `.`,
  `<`, `&&` and `||` chains, from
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

After round 5: the answer too large is refused, placed and listed (6), no refusal of the port's own AT A PARSER
DOOR is unplaced (7; one probe's is: 9 below), and every run was taken again at the tip. Round 3's item on the
lane registries is closed: `gates/BUILD.bazel` and `tools/ci/shards*.json` name the two targets (read at the tip).
What is left, exactly:

1. **Between the hand-off's threshold and main's ceiling main answers and the swapped path refuses** (a `<` chain
   of 4,919,235 to 20,000,000 links, 40,000,000 at `spec`): the owner's ruling, listed as a difference from
   main (class `behaviour-through-the-hand-off`), not a defect to fix. It ends when the hand-off does (the layer
   above the parser in Rust: no answer crosses then). Measured through the JVM at 4,919,235, 5,000,000, 7,000,000
   and 20,000,000 links at `spec`; 40,000,000 was not asked through the hand-off.
2. **An answer that is large and not deep is written whole before it is refused** (its size is known only then):
   one buffer of the answer's size in Rust, no copy across. Not measured at 2 GiB (it needs a text of some hundreds
   of megabytes; the chains are the measured shape).
3. **The ARGUMENT's size was not examined**: a text whose JSON literal is itself more than a Java array holds
   (2^31 bytes of UTF-8: more than 2 GiB of text, or 358 MB of control characters or surrogates) cannot be handed
   to the library by the shim; main holds such a text only on a large heap. No test asks one.
4. **The limit against an 8 MB host thread.** 65,536 is above every depth main answers on its own settings, and
   below what its Java would answer on an 8 MB thread on 55 rows (above). If a native image of main's parser on such
   a thread is ever the yardstick, the limit and the doors' stack rise together (the stack holds 2.9 times the limit
   on the hungriest shape).
5. **The engine-JSON doors over a chain of about 1,000,000 links and more** answer the stack's refusal (placed);
   main's Java overflows there from 12,500 links, so nothing of main's is lost. Were main ever to answer there, the
   emitters would have to go on on another stack as the codec's writer does.
6. **`-XX:-CompactStrings` was not examined.** The two limits take the JVM's default, compact strings: an answer of
   ASCII and U+0080..U+00FF alone has the larger limit. With compact strings off every `String` is UTF-16, and
   (inferred from the JDK's sources, not run) an answer of 1,073,741,823 to 2,147,483,639 bytes would then be the
   raw `OutOfMemoryError` "UTF16 String size is .." the wide limit exists to prevent. Neither main nor the port
   sets that flag anywhere (read: no `CompactStrings` in the tree).
7. **The heap an answer just under the limit needs was not measured below 24 GB.** The edges were read on a 24 GB
   heap (the last answers, 2.1 GB and 1.07 GB of records, in 26.7 s and 16.6 s at the tip). On a smaller heap an
   answer under the limit is Java's own `OutOfMemoryError` as the shim reads it, raw and unplaced (measured only at
   the lane's size: at 1,000,000 links the lane's test JVM is out of heap, 4 above); which heap first reads a
   2.1 GB answer was not asked. Main on its default heap of 16 GB answers these chains to 20,000,000 links.
8. **The Latin-1 side of the wide limit is read from the JDK's sources, not run at size.** That an answer holding
   U+0080..U+00FF and nothing above stays one byte a character, and so has the 2,147,483,639 limit, is read in
   `java.lang.String`'s UTF-8 constructor (JDK 25.0.4) and held by `lite-ffi`'s unit test under a lowered limit
   (U+00E9 passes where U+20AC is refused); no answer of more than 1,073,741,822 bytes with such a character was
   read through a JVM. The wide edge itself (U+20AC) is measured, to the link.
9. **The probe `declarationExtents` refuses a native declaration with no `;` in the port's own words with no
   place** (`java.lang.IllegalStateException`, `a native declaration without ';' at token N`; 182 of the lane's
   inputs reach it: 7's census). PARITY keeps it as the prelude generator's own loud failure (rulings 6 and 7 of
   phase 2); it is not a door of main's parser layer. Whether the owner's ruling of 2026-12-22 (no unplaced refusal
   of the port's own) takes it in -- then it becomes a `ParseException` at the `native` token -- is the lead's
   call; no code was changed for it in round 5.
