# The parser benchmark: native Rust against warm Java

The parser gate's seventh item (docs/rust-port/PHASE3_SHIM_DESIGN.md section 10, ruling 63's last bullet): the Rust
parser (`rust/lite-front`), called natively, must beat main's Java parser (`com.legend.lexer`, `com.legend.parser` in
`//core`) on a warm JVM on latency, throughput and memory; a test holds later runs within 10% of the committed record.

The records are in `docs/rust-port/parser-bench/`: `record.tsv` (machine-readable) and `record.md` (the table) are
the first one, of 2026-12-21, before the parser was tuned (Rust lost 27 of the 57 gated rows); every later record is
written beside it as `record-<yyyymmdd-hhmm>.tsv` and `.md` and none is ever overwritten. The regression test holds a
run to the newest.

## One command

```
python3 rust/tools/parser-bench/bench.py record
```

on a quiet machine (AC power, nothing else running: it refuses when the 1-minute load average is above 3). It builds
the Rust harness with cargo (release), builds `//core:parser` with the flag `//core_rust:swap` unset and takes its
runtime jars by cquery, compiles the Java harness against them with the build's own JDK, runs both sides in turn, and
writes the run's directory (`rust/target/parser-bench/record-<time>`: `head.txt`, `raw.tsv`, `results.tsv`,
`table.md`) and the record's two dated files, which are then committed. `BENCH_BAZEL` and `BENCH_BAZEL_ARGS` name
the bazel command and its cache flags; `BENCH_JARS` names a jar snapshot instead of a build (a directory with `cp.txt` and a
`head.txt` whose `JDK` line names the java binary; the hand-off view is then skipped). The driver stops if the Java
side's parser classes come from the overlay's jars, or the hand-off side's `PmcdParser` does not.

`bench.py trial` runs the same steps at a fraction of the length; its tables are headed TRIAL and are never a record.

## What is measured

Both sides, the same inputs, the same doors, the same definitions.

**Doors.** `lex`: `Lexer.tokenize(text)` / `lexer::tokenize`. `spec`: `SpecParser.parse(text, level)` / `doors::spec`.
`lambda`: `SpecParser.parseLambda(text, level)` / `doors::lambda_at`. `pmcd`: `PmcdParser.parse(text, level)` /
`doors::pmcd` (no overlay grammar registered on either side). Each at the grammar levels the front oracle asks the
text at.

**Inputs.** Three sets from the front oracle (`rust/oracles/front/questions.jsonl.zst`), chosen by
`rust/tools/parser-bench/inputs.py select` -- texts ordered by sha, taken evenly spaced -- and written down in
`rust/lite-front/benches/parser-bench-inputs.tsv`:

| class | texts | UTF-8 bytes | smallest, largest | doors | calls a pass |
|---|---:|---:|---|---|---:|
| small: one-line expressions, at most 256 bytes | 400 | 38,580 | 7, 255 | spec, lambda (lex) | 383 + 816 (400) |
| medium: model texts of 2,000 to 8,000 bytes | 200 | 722,739 | 2,005, 7,845 | pmcd (lex) | 600 (200) |
| large: the 40 largest model texts | 40 | 36,234,637 | 90,898, 13,495,105 | pmcd (lex) | 120 (40) |
| refusal: every ask refused by Java | 200 | 165,741 | 2, 6,622 | all | reported, never gating |

Every text of the three gating sets is answered by Java at every door and level the oracle asks (frozen kind `A`),
holds no section of the test-only toy grammar, and is no listed deliberate difference; each harness stops if a call
of a gating set is refused.

**The timed region of a call**: the door, with the text already UTF-16 (a Java `String`; a `&[u16]`), and on the Rust
side the drop of the answer (Java's collector frees inside its passes). Both sides call on a thread with a 512 MiB
stack (`doors::PARSE_STACK`, the hand-off worker's). Clocks: `System.nanoTime`, `std::time::Instant`; on Apple
silicon both tick every 41.67 ns, which matters for the small set's sub-microsecond calls.

**Warm-up** (both sides, every mode but cold and peak RSS): batches of whole passes over a door's items, each batch
at least 250 ms, until three batches in a row differ by at most 2% and at least five ran, or 60 s; `warmup_stable`
says which.

| metric | definition |
|---|---|
| `p50_ns`, `p95_ns`, `p99_ns` | warm: every call of the measured passes timed alone (10 s and at least 5 passes; more, up to 20,000 calls, while that stays within 30 s); nearest-rank percentiles over all calls of the door |
| `cold_first_call_p50/p95/p99_ns` | cold: the first call of a fresh process (a fresh JVM), over 100 processes a class, each given one item of the class; the two sides in turn (a trial's 10 processes make its p95 and p99 the slowest one) |
| `cold_process_p50_ns` | the same processes from exec to exit, as the driver sees them (JVM start and class loading included) |
| `calls_per_s_1t`, `calls_per_s_Nt` | throughput: 1 and N threads (N = the machine's performance cores) each walking the door's items from its own start for 10 s after a 2 s lead; calls completed a second |
| `alloc_bytes_per_call` | bytes allocated over one pass, divided by its calls: Rust under a counting global allocator (`parser_bench_alloc`: every allocation's and reallocation's size), Java by `com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes` after the warm-up |
| `peak_rss_bytes` | `/usr/bin/time -l` of one process that makes a fixed number of passes of every door of the class (small 200, medium 20, large 2) |

Reported beside them, never gating: `pass_ns` (the median time of a whole pass), megabytes a second, the peak memory
footprint, allocations a call (Rust), the refusal set, and the through-the-hand-off view.

**Java.** The JDK the Bazel build uses (`head.txt` names it and prints the code source of `PmcdParser`, `SpecParser`
and `Lexer`: main's own jars, no overlay, no Rust library). Flags: `-Xss512m -Xmx8g -XX:+UseG1GC`, the same in every
mode, peak RSS included. No JMH: the repository's pinned Maven sets hold none, and adding one would change
`MODULE.bazel`; the harness is `rust/tools/parser-bench/ParserBench.java`, fixed-iteration, with the warm-up above.

**Rust.** `rust/lite-front/benches/parser_bench.rs`, built by cargo's release profile (opt-level 3, as Bazel's
shipped library is). A fixed harness with no dependency: criterion would be the workspace's first crates.io crate and
bring Bazel's crate universe into `MODULE.bazel`. The benches are cargo-only (no Bazel target). Three binaries of
the one harness: `parser_bench_native`, under the library's allocator (below), is the one timed;
`parser_bench_alloc`, under the counting allocator, measures bytes a call; `parser_bench`, under the system
allocator, runs the regression test's calibration (a yardstick must not move when the library's allocator does).
`only=DOOR` narrows a warm or throughput run to one door and the `items` mode prints each door's slowest items:
tuning aids, in no record.

**Through the hand-off** (reported, not gating): the same Java harness with the parser overlay's jars
(`//core_rust:parser` under `--//core_rust:swap=//core_rust:parser`) ahead of main's and
`-Dlegend.lite.library` naming cargo's release `liblite_ffi`; warm latency only.

## The allocator

Native Rust here means Rust as the library ships it, and the library (`rust/lite-ffi`, the only thing that links
lite-front into a process) sets its own global allocator: `rust/lite-ffi/src/alloc.rs`, no dependency, the same file
the timed bench binary sets. Chosen because the platform's allocator was the parse: on macOS 58% of the on-CPU
samples of the small set's expressions were in `libsystem_malloc` and the clock it reads (a 100-byte expression makes
about 22 allocations, a 4 KB model text about 900: `parser_bench_alloc`), and it does not scale across threads.

- A block of at most 1,024 bytes (aligned to at most 16) comes off the calling thread's free list for its size class
  (20 classes) and goes back onto the freeing thread's; lists move between threads a batch at a time through a
  process-wide pool (the hand-off's worker allocates an answer its caller frees). Anything larger is the system
  allocator's, untouched.
- **What it costs.** Small blocks are never returned to the system: a process keeps the most small-block memory it
  ever held at once (the tree of its largest parse), ready for the next. A block is rounded up to its class (at most
  25% past 128 bytes). `peak_rss_bytes` measures both; `alloc_bytes_per_call` does not (it counts the sizes asked
  for, under the counting allocator, and is the same whichever allocator serves them).
- **What holds it.** lite-ffi's own tests run under it (`cargo test -p lite-ffi`, `//rust/lite-ffi:lite_ffi_test`),
  two of them its own: blocks never overlap and a realloc keeps its bytes, over every class edge and alignment; blocks
  freed on another thread and threads ending lose nothing. The three front differentials and the mutation test were
  run once under it (stage G5) with the same counts and digest as under the system allocator.

## Threads

The N-thread rows found one thing no one-thread row can (2026-12-21): a write every thread makes to the same cache
line. Every empty list of a node was `Arc::<[T]>::default()`, which is one static for the whole process whose count
is written when an empty list is made and when it is dropped: the small set's lambdas parsed 6.5 million a second on
4 threads and 4.6 million on 12. An empty list is now a block of its own (`nodes::empty`, a lib test holds it), and 12
threads parse 21 million (a quick run on a shared machine: direction, not a record). When an N-thread row falls
behind its one-thread row times the cores, look for such a write first: `sample` at 12 threads shows it as own time
in the functions that touch it. lite-front holds no other process-wide state that a parse writes.

## The verdict

A gated row is `rust wins` when Rust's number is strictly better than Java's in the same run, `RUST LOSES` otherwise;
`table.md` ends with the count of rows Rust loses and names each.

## The 10% regression test

```
python3 rust/tools/parser-bench/bench.py regress      # exit 1 when red
python3 rust/tools/parser-bench/bench.py selftest     # the rule itself: 11% worse is red, 9% worse is green
```

`regress` measures Rust alone (three rounds, medians) and is red when a number is over 10% worse than the record's:

- **time**: each class and door's `pass_min_ns` (its fastest whole pass) divided by `calibration_min_ns` (the
  fastest of the calibration runs taken beside that class), against the record's same quotient. The calibration is
  a fixed workload in the bench binary that calls nothing of lite-front (a scan of UTF-16 units with a branch a unit,
  small allocations kept and freed, an ordered map), sized to stay within the processor's caches. Chosen over
  "against Java in the same run" because the test then needs no JVM, no jars and no Bazel build, and over absolute
  times because another machine would turn those red; a slower machine moves the yardstick and the parser together.
  Minima, because other work on the machine only ever adds time; the whole pass, not the percentiles, because a p99
  of microsecond calls moves more than 10% between two runs of one binary.
- **memory**: `alloc_bytes_per_call`, which is exact (the same inputs allocate the same bytes), held directly.

It is a benchmark, so it runs where benchmarks run: by hand or in a benchmark lane on a quiet machine, never in the
PR lane (a loaded runner would turn it red). It takes about three minutes.
