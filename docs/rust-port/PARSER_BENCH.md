# The parser benchmark: native Rust against warm Java

The parser gate's seventh item (docs/rust-port/PHASE3_SHIM_DESIGN.md section 10, ruling 63's last bullet): the Rust
parser (`rust/lite-front`), called natively, must beat main's Java parser (`com.legend.lexer`, `com.legend.parser` in
`//core`) on a warm JVM on latency, throughput and memory; a test holds later runs within 10% of the committed record.

The records are in `docs/rust-port/parser-bench/`: `record.tsv` (machine-readable) and `record.md` (the table) are
the first one, of 2026-12-21, before the parser was tuned (Rust lost 27 of the 57 gated rows); every later record is
written beside it as `record-<yyyymmdd-hhmm>.tsv` and `.md` and none is ever overwritten. The regression test holds a
run to the newest. The records to `record-20261222-0524` were taken with a hand-written allocator that is deleted
since ("The allocator" below); a record whose first line names `allocator mimalloc` was taken with mimalloc.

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
side's parser classes come from the overlay's jars, or the hand-off side's `PmcdParser` does not. `BENCH_ALLOCATOR`
names the allocator of the Rust side (`mimalloc`, the library's and the default; "The allocator" below); the
record's first line and `head.txt` say which it was.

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
shipped library is). A fixed harness with no dependency of its own (no criterion). The benches are cargo-only (no
Bazel target). Three binaries of the one harness, each printing the allocator it set (`# allocator ...`; the driver
stops if a binary is not the allocator it is timed as): `parser_bench_native`, under the library's allocator
(mimalloc, below), is the one timed; `parser_bench_alloc`, under the counting allocator, measures bytes a call;
`parser_bench`, under the system allocator, runs the regression test's calibration (a yardstick must not move when
the library's allocator does) and is the Rust side of `BENCH_ALLOCATOR=system` (a comparison, a seeded regression).
`only=DOOR` narrows a warm or throughput run to one door and the `items` mode prints each door's slowest items:
tuning aids, in no record.

**Through the hand-off** (reported, not gating): the same Java harness with the parser overlay's jars
(`//core_rust:parser` under `--//core_rust:swap=//core_rust:parser`) ahead of main's and
`-Dlegend.lite.library` naming cargo's release `liblite_ffi`; warm latency only.

## The allocator

Native Rust here means Rust as the library ships it, and the library (`rust/lite-ffi`, the only thing that links
lite-front into a process) sets its own global allocator, because the platform's allocator was the parse: on macOS
58% of the on-CPU samples of the small set's expressions were in `libsystem_malloc` and the clock it reads (a
100-byte expression makes about 22 allocations, a 4 KB model text about 900: `parser_bench_alloc`), and it does not
scale across threads.

**mimalloc** (the owner's ruling of 2026-12-22): the crates.io crate `mimalloc`, pinned exactly in `rust/Cargo.toml`
(`[workspace.dependencies]`, `=0.1.52`; `libmimalloc-sys` 0.1.49; `rust/Cargo.lock` holds every checksum), with the features `local_dynamic_tls` (the
library is loaded with `dlopen`) and `v2` (the crate then compiles mimalloc v2.3.2's C sources). The crate's default
sources, mimalloc v3.3.2, were tried first and KILLED THE JVM: a SIGSEGV in `mi_thread_init` at a pool thread's first
allocation inside `lite_front_model`, in `//test-runner:equality_positions_pin_test` under the parser's swap, 3 runs
of 3 (2026-12-22, the full swapped suite at abbc35539b and two reruns); with v2's sources the same test passed 6 runs
of 6. The record of 2026-12-22 14:01 (`record-20261222-1421`) was taken with v3's sources and stays as history; THE
GATE'S RECORD is `record-20261223-0907` (2026-12-23 08:48 to 09:07, v2's sources, on AC, no other build or test running, load 1.95 at the
start and 1.5 to 3.1 at its warm rounds): native Rust loses 0 of the 57 gated rows; the thinnest are the small set's `spec` p99 at 1.05 times (Java
2,834 ns, Rust 2,708 ns), the medium `pmcd` p95 at 1.10 and the small `lambda` p95 at 1.12.
mimalloc is C: libmimalloc-sys's build script compiles it, so every lane that builds `//rust/lite-ffi:lite_ffi` needs
a C toolchain. On macOS that is measured (every suite run here). That a Linux lane with no C toolchain would fail to
build `//core_rust:ffi_test` is INFERRED from the build script, not run.
It is the workspace's one crates.io crate; `rust/lite-guards/crate-layers.txt` lists it and the guard refuses any
other.

- **Which allocator the gate's numbers are taken with, and that both link it.** The timed binary
  (`parser_bench_native`) and the library (`liblite_ffi`, cargo's release build, the one the hand-off view loads) set
  `mimalloc::MiMalloc` as `#[global_allocator]` from the SAME crate, version, features and profile: one
  `[workspace.dependencies]` line, one build of `libmimalloc-sys` in cargo's target directory. So a native call in
  the benchmark allocates as a call through the hand-off does. Bazel's library (`//rust/lite-ffi:lite_ffi`, what the
  overlay's jar carries) is the same crate and sources through the crate universe (`MODULE.bazel`, read from the same
  `Cargo.toml` and `Cargo.lock`), compiled by Bazel's C toolchain: `-O3` as cargo's, plus Bazel's own flags
  (`-fstack-protector -fno-omit-frame-pointer`) and, in fastbuild, without `NDEBUG` (mimalloc's own checks are off
  either way: `MI_DEBUG=0`). Measured with the
  benchmark binary built that way (2026-12-22): 0.25%, 0.26% and 0.54% more instructions over the small, medium and
  large sets' fixed passes than cargo's build -- the same allocator for the purposes of this table.
- **How the bytes-per-call binary relates.** `parser_bench_alloc` counts under the system allocator: every
  allocation's and reallocation's requested size. `alloc_bytes_per_call` is therefore the same whichever allocator
  serves the requests; what an allocator adds (rounding, pages kept) shows in `peak_rss_bytes`, which is measured on
  the timed binary.
- **The history.** A hand-written small-block allocator (`rust/lite-ffi/src/alloc.rs`, no dependency) was the
  library's from 2026-12-21 and is the allocator of the records to `record-20261222-0524`. It was tried against
  mimalloc and measured -- the comparison below, and the two records `record-20261222-0524` (hand-written) and
  `record-20261222-1421` (mimalloc), each losing 0 of the 57 gated rows -- and deleted on 2026-12-22 with its cargo
  feature and its benchmark binary, by the owner's ruling (mimalloc wins every row: keep one allocator).
- **What holds it.** lite-ffi's tests run under the library's allocator under cargo and Bazel (`cargo test -p lite-ffi`,
  `//rust/lite-ffi:lite_ffi_test`, the boundary's mutation lane `//rust/lite-ffi:ffi_fuzz_test`). The three
  front differentials and the mutation test were run once with mimalloc set in the test binaries (stage G5 round 4)
  with the same counts and digest as under the system allocator.

**The comparison** (2026-12-22 10:39 to 11:19, `bench.py compare` at record length, one Java side and the Rust side
under each of three allocators in the same run; a shared machine, 1-minute load average 3.3 at the start and 4.6 at
the end, so a comparison and no record; measured). Gated rows Rust loses, of 57: mimalloc 0; the hand-written
allocator 1 (the small set's `spec` at one thread, 0.850 of Java's calls a second: one take of a throughput step,
taken while other work ran, 11:02 to 11:09 -- that comparison took each step once); the system allocator 11 (among
them the medium model texts at 12 threads, 0.488 of Java's calls a second). Peak RSS, small / medium / large set:
mimalloc 4,489,216 / 13,860,864 / 459,816,960 bytes; hand-written 4,096,000 / 14,270,464 / 483,852,288; system
4,866,048 / 15,040,512 / 461,389,824. Bytes a call are the same under all three (the counting binary). Instructions
retired over the sets' fixed passes (the least of 3): mimalloc 2,397,368,877 / 6,305,417,633 / 20,201,378,190;
hand-written 2,719,161,777 / 6,890,693,912 / 21,310,240,589; system 4,904,363,960 / 10,369,271,111 /
29,882,060,203. A second comparison after the deletion (15:36 to 16:16, the same machine in use, its rounds
undisturbed): mimalloc loses 0 of 57, the system allocator 11.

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
python3 rust/tools/parser-bench/bench.py regress      # exit 1 when red, 2 when the take was disturbed (no verdict)
python3 rust/tools/parser-bench/bench.py selftest     # the rule itself, each kind of row: over its line red, under it green
```

`regress` times Rust BESIDE JAVA in one run (three rounds; it needs main's jars as a record does: `BENCH_JARS`, or
this tree's Bazel) and is red when a number is worse than the newest record's by more than 10% plus the row's
measured allowance. 52 numbers, four kinds:

- **pass** (7): each class and door's `pass_min_ns` (its fastest whole pass) divided by `calibration_min_ns` (the
  fastest of the calibration runs taken beside that class), against the record's same quotient. The calibration is
  a fixed workload in the bench binary that calls nothing of lite-front (a scan of UTF-16 units with a branch a unit,
  small allocations kept and freed, an ordered map), sized to stay within the processor's caches, under the system
  allocator. Minima, because other work on the machine only ever adds time. No allowance: 10%.
- **alloc** (7): `alloc_bytes_per_call`, which is exact (the same inputs allocate the same bytes), held directly: 10%.
- **ratio** (35): `p50_ns`, `p95_ns`, `p99_ns` of every class and door (21) and `calls_per_s_1t`, `calls_per_s_Nt`
  (14), each as Rust's COST AGAINST JAVA'S IN THE SAME RUN -- rust/java of a latency, java/rust of a throughput --
  against the record's same ratio. Not the absolute number: Java's own 12-thread figure for the medium model texts
  moved 9% between two records, and a p99 of microsecond calls moves more than 10% between two runs of one binary,
  but both sides of one run share the machine's state, so the ratio moves less than either. The run's number is the
  BEST of its three rounds, each round's ratio from that round's two sides (they are measured minutes apart), so
  a round in which Rust was held up does not turn the test red.
- **peak** (3): `peak_rss_bytes` of the Rust side against the record's.

**The allowance** of a ratio or peak row (`rust/tools/parser-bench/regress-allowance.tsv`, written by
`bench.py spread`) is measured, not chosen: the most the test's number of an undisturbed take was past the record's
number (`bench.py spread OUT <the record's raw.tsv> fresh=<a take's raw.tsv>...`; a run's `raw.tsv` is in its
directory, not committed). Measured 2026-12-23 against
`record-20261223-0907` over the FIVE regress takes of eight (09:07 to 12:05, on AC) that no other program's Bazel
command overlapped; three were left out because another session's `bazel test` ran inside them (that server's log
gives the windows; one of the three read its first large round double on both sides, one ran at load 20 to 26), and
the screen below had passed all eight. 21 of the 38 rows need none, 16 need at most 7.8% (the small `lambda` p50; then
6.0%, the large `pmcd` 12-thread throughput), and ONE NEEDS 32.5%: the large set's `lex` p95. Rust's number on that
row ranges from 3.2 to 5.1 ms per round, with no relation to the load found, while Java's stays at 7.9 to 8.9 ms
(Rust wins the row anywhere in the range); the cause of the range is NOT FOUND. The record drew 3.2 to 3.8 ms in its
three rounds. The test takes the best of three rounds, so it reads the top of the range only when all three rounds
draw it: 1 take of the 5 did (11:48: 4.7 to 4.9 ms), and under the allowance of the first six takes (8.9%) that take
was red on this one row of 52. ("No overlap" above is measured against that one session's Bazel log only; a
video-call program was running, and no sampler of other processes ran before 12:09.) The row's line is therefore
1.425 times, which is weak: a real regression of up to 42% in the large `lex` p95 alone would pass. (Ruled by the
owner on 2027-01-01, ruling 70: "Switch at the resync re-gate" -- the p95 of per-item medians is adopted inside the
resync stage, where this record is retaken; until then the 32.5% stands.) Every other
row's line is between 10% and 17.8%. (The first measurement, of 2026-12-22, was over two takes on a machine in use
against the mimalloc v3 record, and reached 13.2%: in history.) A clean row that goes red on a quiet machine is a
reason to measure again with more takes, never to edit a number. A row with no allowance is red, and so
is a row of the record that the run did not measure (no silent skip). The cold rows (first call of a fresh process)
are gated by the record and not held by this test.

**What the test promises, and its two limits** (both measured, 2026-12-22). A ratio row is red when Rust's best round
against Java's same round is more than 10% + `a` past the record's ratio.

1. *The record's number is not the test's.* A record holds each side's median over its rounds, and one take of a
   throughput; the test reads the best round. On some rows an undisturbed take therefore sits UNDER the record, and
   a loss must use that slack up before it shows. Over the four undisturbed takes of the day: the large `lex` p95 in
   every take (by 11% to 21%); in some takes the medium `pmcd` p99, p95 and p50 (by up to 18%, 16%, 9%) and its
   throughputs (one thread up to 28%, 12 threads up to 16%), the medium `lex` p99 (up to 9%) and 12-thread row (up
   to 14%), the large `pmcd` 12-thread row (up to 26%). Where a take sits under the record by `s`, red starts near
   10% + `s`, not 10%. Closing it needs a record that keeps its rounds (and takes each throughput three times), so
   that both sides of the comparison are the same statistic: not done.
2. *A round in which Java was held up flatters Rust.* In a regress take during which another program had the machine,
   Java's small `lambda` p50 was 3,167 ns in one round and 1,125 in the others; that round became Rust's best, at
   0.16 to 0.35 of the record's cost: a fivefold loss would have passed. In another, whose latency rounds were clean,
   Java's 12-thread figures for the large texts were 18 times (`lex`) and 57 times (`pmcd`) apart between rounds,
   and those rows' costs a tenth and a half of the record's. So a take is screened: when a side's p50 of any class
   and door is over 1.5 times apart between rounds, or its calls a second over 2.0 times (the record and the six
   takes nothing else touched: at most 1.11 and 1.59 -- Java's 12-thread figure for the large texts moves by
   itself; the six disturbed ones: 1.56 to 7.43 and 2.0 to 57), the take is DISTURBED, gives no verdict, and
   `regress` exits 2: run it again.

It is a benchmark, so it runs where benchmarks run: by hand or in a benchmark lane on a quiet machine, never in the
PR lane (a loaded runner would turn it red). It takes about 18 minutes (18:00 to 18:21 over the five undisturbed
takes; 19 to 24 when disturbed).

**The proof** (2026-12-22, every take on the machine in use described above; measured):

- `selftest`: 22 cases hold -- each kind of row just under its line green and just over it red, on a machine half as
  fast too; a row with no allowance, a side not measured, a disturbed take of each kind.
- **Controls of 2026-12-23**, held to `record-20261223-0907` with the re-measured allowances, neither an input of
  them: two takes green, 52 numbers and 0 red each (12:09 and 12:28); the
  nearest row to its line was the medium `pmcd` fastest pass, 1.054 times against 1.100. NEITHER RAN ALONE:
  another session's Bazel tests and Java probes ran inside both (12:10, 12:16 to 12:25, 12:33 to 12:35; a sampler of
  the processes over 30% CPU listed them) and a video call ran from 12:20, so they show the test is not red under
  load, not what a quiet take reads. Before them, under the allowance of the first six takes: the take of 11:29 was
  green but ran under another session's `bazel test` at load 20 to 26 (void), and the take of 11:48 was red on the
  one row described above (it is now an input of the allowance, so no longer a control).
- **Controls of 2026-12-22** (as were the screen's and the seeded takes below: mimalloc v3, the record
  `record-20261222-1421`, the first allowances), neither take an input of the allowances: two takes green, 52 numbers and 0 red each (19:39 and 20:43); the nearest row to its line was 3% under
  it (the large `pmcd` p95).
- **The screen at work**: of the ten regress takes of the day, five were disturbed and gave no verdict (17:17, 18:07,
  18:30, 18:51, 19:13: 4 to 27 numbers too far apart between rounds), and one of the two comparisons (16:16); each
  control and seeded take among them was taken again.
- **Seeded regression 1, the system allocator** (`BENCH_ALLOCATOR=system`, 20:18): red, 30 of the 52 numbers -- every
  timed row (pass, percentiles, throughput) of the small set's three doors and of `pmcd` over the medium and large
  texts; the lexer's rows over the medium and large texts (it allocates little), the 7 exact `alloc` rows and the 3
  peaks stay green --
  among them the rows a comparison loses to Java under that allocator (the medium `pmcd` 12-thread row at 2.13 times
  the record's cost, the small p95s and p99s at 1.3 to 2.1 times). The same holds for the undisturbed
  comparison's own system side put in Rust's place (`bench.py check`): 31 red.
- **Seeded regression 2, the shared empty list** (a patch under which every record's drop takes its lists out and
  leaves std's process-wide empty list in their place: the one cache line every thread writes, "Threads" above;
  19:59): red, 3 numbers, all 12-thread rows -- the small `lambda` at 3.51 times the record's cost (it LOSES to
  Java: 1.03), the small `spec` at 2.45 times, the large `pmcd` at 1.29 times. These are the rows
  the records of 2026-12-21 19:15 and 2026-12-22 00:19 lost for that cause (small `lambda` and `spec` at 12
  threads); the medium `pmcd` 12-thread row, which the 00:19 record lost by 5.6%, stayed green here (0.97).
