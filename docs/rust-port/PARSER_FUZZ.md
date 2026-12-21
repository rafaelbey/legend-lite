# The parser's seeded mutation test (stage G, G5: the parser gate's item 4)

Item 4 of the owner's seven-item bar for a layer (ruling 63, docs/rust-port/PHASE3_SHIM_DESIGN.md section 10): "0
panics, a committed seeded mutation/fuzz test with its run's numbers". Phase 2's mutation runs (PHASE2.md: 1,530,080
and 153,008 door answers) were never committed. This is the committed test, its record, and what it found.

Every number below is MEASURED unless it says inferred; a run's numbers are copied from its log.

## The test

| | |
|---|---|
| engine | `rust/lite-front/tests/support/fuzz.rs` (the cases, the child processes, the verdict) |
| at the doors | `rust/lite-front/tests/front_fuzz.rs`, `//rust/lite-front:front_fuzz_test` |
| at the C boundary | `rust/lite-ffi/tests/ffi_fuzz.rs`, `//rust/lite-ffi:ffi_fuzz_test` |
| seed | `0x4c49544547350004` (`fuzz::SEED`; the boundary's bends: the same seed xor `0xFF1`) |
| inputs | the front oracle's 52,261 texts (`rust/oracles/front/questions.jsonl.zst`), each mutated `R` times, and a fixed list of texts; no text longer than 4,000,000 UTF-16 units |
| sizes | `lane`: R = 1, fixed nestings to 50,000 deep. `full` (`LITE_FUZZ_SIZE=full`): R = 16, fixed nestings to 1,000,000 deep |

What is asked is a function of the seed, the size and the oracle: a case's generator is seeded by the case's index,
never by a clock or a thread, and the cases' split among the child processes changes nothing a case asks. Each run
prints a digest of every text asked and every answer given: the lane size printed the same digest under Bazel on 8
child processes and under cargo (release) on 3 (below). The digest is a build's: which deep texts reach the stack's
floor depends on the build's frame sizes (inferred; the two builds measured agree at the lane size).

**Mutations** (kind = `(text index + 5 * round) mod 17`, so every kind meets every text at the full size): 1 to 8 UTF-16
units deleted (a surrogate pair may be split); a unit inserted (brackets, operators, quotes, controls, NUL, a BOM, the
BMP's edges, lone surrogates of both halves); a word inserted (section headers, island openers and closers, comment
marks, escapes, literals at their edges); two units swapped; a range duplicated; truncation; a unit replaced; a token
deleted, duplicated, or swapped with another; a token run replaced by another text's; this text's head joined to
another text's tail; a PUMP (between an outer and an inner bracket pair of the text, the text around the inner pair
repeated 2 to 20,000 times: whatever the grammar nests there, nested that deep); a FLOOD (one of 28 openers repeated
16 to 200,000 times at a token's start); a huge literal (40 to 200,000 characters) in place of a token; an astral
character inserted or half a surrogate pair removed; and two to four of the first ten in a row.

**Fixed texts** (324 at the lane size, 454 at the full): empty, blank and whitespace-only texts
(to 2,000,000 units), texts of one odd unit (NUL, BOM, lone surrogates), 23 huge literals at 40 to 2,000,000
characters, and 76 nesting shapes -- every bracket, operator chain, lambda, island, type argument and list of the
expression grammar and of the Pure, Mapping, Relational, Connection, Runtime, Data, Service and Diagram sections,
Cypher, SQL and TDS islands -- each at 200, 5,000 and 50,000 levels, and at 300,000 and 1,000,000 at the full size
(a shape the parser reads in more than linear time is asked no deeper than the time bound allows: below).

**Doors.** At lite-front: the lexer (`canonical_tokens`); `spec`, `lambda`, `block` and `pmcd` (with its further
errors and the toy overlay registered, as the shim asks it) at each dialect the oracle asks the text at (a fixed
text: all three), their records written by the codec; `document` and `lambdaJson`, with and without source
information, where the oracle asks the engine's dialect; for a model text the probes (`sectionHeaders`,
`elementSites`, `databaseSites`, `declarationExtents`). Each on a thread of the doors' own stack; a nesting up to
50,000 deep is asked AGAIN on a 12 MB stack, where a recursion the stack's floor does not hold overflows at a small
depth (that is how the 35 unguarded recursions were found, and what holds a new one; a deeper flood is asked on
the doors' own stack alone, because the small stack cannot hold the DROP of its tree: "Open", 1). At the C boundary:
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
unfreed. `LITE_FUZZ_ONLY=<case>` asks one case again in the test's own process, each door printed;
`LITE_FUZZ_DUMP=<dir>` writes a failing case's text.

## Re-run

    bazel test //rust/lite-front:front_fuzz_test //rust/lite-ffi:ffi_fuzz_test                        # the lane size
    bazel test //rust/lite-front:front_fuzz_test //rust/lite-ffi:ffi_fuzz_test \
        --test_env=LITE_FUZZ_SIZE=full --test_timeout=43200 --local_test_jobs=1 --test_output=all     # the record

Under cargo (the edit loop): `LITE_FRONT_QUESTIONS=<questions.jsonl> cargo test --release -p lite-front --test
front_fuzz -- --ignored --nocapture` (and `-p lite-ffi --test ffi_fuzz`).

## The record

Bazel (`bz.sh test`, the lane's own configuration -- fastbuild, in which MODULE.bazel optimizes the Rust crates --
`--local_test_jobs=1 --cache_test_results=no`), through
`heavy.sh`, 2026-12-21, on AC, 8 child processes, a second heavy run of another helper on the machine throughout.
Copied from the runs' logs (`port-scratch/stageG/g5/fuzz/runs/`).

| size | test | commit | inputs | UTF-16 units | door answers | answers | refusals of the text (the stack's) | boundary refusals | panics | aborts | hangs | other | digest | duration |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| lane | doors | `43d9d9a5e3` | 52,585 | 901,828,615 | 437,929 | 230,587 | 207,342 (1,767) | - | 0 | 0 | 0 | 0 | `afa3fc057cb67a9c` | 193.2 s |
| lane | C boundary | `43d9d9a5e3` | 52,585 | 901,828,615 | 370,011 | 165,006 | 161,718 (94) | 43,287 | 0 | 0 | 0 | 0 | `1d37e29e05517e65` | 117.8 s |
| full | doors | `43d9d9a5e3` | 836,630 | 14,481,247,248 | 6,830,089 | 3,602,081 | 3,228,008 (25,651) | - | 0 | 0 | 0 | 0 | `433949c37b797bbf` | 2,678.0 s |
| full | C boundary | `8e1fddc6b5` | 836,630 | 14,481,247,248 | 5,820,846 | 2,604,031 | 2,541,956 (2,133) | 674,859 | 0 | 0 | 0 | 0 | `3ad036a733e22d4c` | 1,733.7 s |

Inputs = 52,261 oracle texts x R + the fixed texts (R = 1: 52,585; R = 16: 836,630). The full size: 12,650,935 door
answers, 8.3 times phase 2's 1,530,080.

Runs before these, and what they found (each is in "What it found"):

- lane, doors, at `2416a8f28c`: 6 aborts, all on the small stack -- the drop of a 200,000-deep tree. The test was
  changed (`43d9d9a5e3`: a nesting deeper than 50,000 is not asked on the small stack); the port was not. Open, 1.
- full, C boundary, at `43d9d9a5e3`: 6 `INTERNAL` refusals on 3 inputs -- a panic in lite-front. Fixed in
  `8e1fddc6b5`; the run was repeated at that commit (the row above).
- The full doors run is of `43d9d9a5e3`, one commit before the tip. The commit between changes one path of
  `model_parser::registered` that only an overlay registered under an empty name reaches, and the doors test
  registers only `Toy`; that its numbers stand at the tip is inferred, not measured.
- The lane size again after the last source change (Bazel, at `4f8006b3e3`, which is `8e1fddc6b5` and this file):
  both tests pass with the SAME door answers and digests as the rows above (`afa3fc057cb67a9c`, 179.9 s;
  `1d37e29e05517e65`, 99.8 s), so the second fix moved no lane answer.
- The lane doors test under cargo (release, 3 child processes, `43d9d9a5e3`): the same 437,929 door answers and the
  same digest `afa3fc057cb67a9c`, 296.0 s.
- The slowest input of the full size: 187 s for all of an input's asks at the boundary (a flood of `^A(a=` x 200,000
  in a 1,002,006-unit text), 164 s at the doors, under the load above; the bound is 300 s for ONE door answer.

## What it found, and the fixes

Three things: a stack overflow in the parse (fixed: a refusal), a panic (fixed: Java's refusal), and a stack overflow
in the DROP of a parsed tree (NOT fixed: "Open", 1).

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
- What the JVM sees of the new refusal (the shim turning the `E` answer into a `ParseException`) was not run:
  inferred from the answer's form, which is the one every refusal has. The crates that depend on lite-front were not
  rebuilt or tested here beyond lite-ffi and lite-guards.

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

## Open

1. **ITEM 4 IS NOT MET FOR THIS: the drop of a very deep tree overflows the stack and aborts the process.** A chain
   the parser reads without recursion (`1<1<1<...`, `$x.b.b.b...`, and the other left-leaning operators) builds a tree
   as deep as the chain is long, and dropping it recurses in generated drop glue, where no check can sit (the
   records are generated: `rust/lite-front/src/records.rs`).
   - Measured through the export, as the shim calls it (`lite_front("spec", "LEGEND_LITE", "1<" x N + "1")`, cargo
     release, the 576 MB worker): N = 4,000,000 (an 8 MB text) answers (1.7 GB of JSON) and frees; N = 5,000,000
     (10 MB) ABORTS (`thread 'lite-worker' has overflowed its stack`). The threshold is that build's; under Bazel
     it was not measured. At the door on its own thread
     (`spec_parser::parse` then drop): 4,000,000 holds, 7,000,000 aborts in the drop, and parses if the tree is
     leaked instead of dropped.
   - Main's Java (main's jars, `SpecParser.parse`, lite's dialect): ANSWERS that chain at 7,000,000 on a DEFAULT
     thread stack (its parse of a chain is a loop, and nothing is dropped). `SpecParser.lambdaJson` of the same
     chain: `StackOverflowError` from 10,000 on a default thread; on a 512 MB thread it answers 1,000,000 and
     overflows at 4,000,000 (`$x.b.b...`: answers 4,000,000, overflows at 7,000,000).
   - So at the `spec` door this is valid input that main answers and the port kills the JVM on: not a
     crash-to-refusal, and a refusal there would be a change of answer. It was therefore NOT fixed here (the
     brief's rule: stop and report). What a fix could be, for a ruling: an iterative drop of the records (a
     generator change; no answer moves), or dropping on a thread sized to the tree, or a counted limit on a chain's
     length (a refusal where main answers).
   - The test stays under it: no text is longer than 4,000,000 units (a chain of 2,000,000), and a nesting deeper
     than 50,000 is not asked on the 12 MB stack (which holds the drop of some 100,000 levels; 200,000 aborted
     there, the lane's first run). Every "0 aborts" above is within those two bounds. Reproduce: the first bullet.
2. **The codec's refusal at the C boundary is `INTERNAL`.** lite-ffi writes a door's records after the door has
   returned; if the WRITER reaches the floor there, the unwind is caught by the export and answered
   `ERR INTERNAL` in the refusal's words -- a refusal, never an abort, but not the door's `E` answer. No input of
   either size reaches it (the writer needs less stack than the parse that built its tree: 0 `INTERNAL` in every
   run). Making it an `E` answer is three lines in `rust/lite-ffi/src/lib.rs` (`front_answer` and `model_answer`
   inside `lite_front::stack::guarded`), left to the lead: lite-ffi was not this helper's to edit.
3. **More than linear time** (not a failure; the reason some shapes are asked shallower). All 21 doors x dialects of
   one fixed text, cargo release, one process: `if(true, |1, |...)` 2.3 s at 5,000 levels, 157 s at 50,000; `f(...)`
   0.8 s and 23 s; `^A(a=...)` 1.0 s and 19 s; `$x[0][0]...` 19 s at 50,000; `$x.b().b()...` 26 s; `1;1;...` 11 s;
   a Relational filter's `and` chain 0.6 s and 8.1 s; `1->f()->f()...` at the `spec` door alone 0.10 s at 10,000,
   12.1 s at 100,000, 99.3 s at 300,000. Whether main's Java is quadratic there too was not measured.
4. **The lane registries** (`gates/BUILD.bazel`, `tools/ci/shards*.json`) do not name the two targets: left to the
   lead (stageO/REMAINDER.md group (b)); a drafted patch is `port-scratch/stageG/g5/fuzz/registry.patch`
   (`//tools/ci:shards_test` passes at this tip without the patch and with it applied, both run; CI's lane guard,
   which wants every test target outside `heavy` in a lane, was not run and would name the two: inferred).
