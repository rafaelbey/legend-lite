# Spike S6: the Snowflake ADBC driver inside the JVM through FFM (2026-12-08 and 09)

The question (the plan's P1, S6): does the Snowflake ADBC driver, written in Go, run inside the JVM through FFM? Its
signal handling, its rate at 10M rows, the process's resident memory. And decision 6: the Arrow type of a Snowflake
`NUMBER(38,0)` column.

**Verdict: PASS, on macOS arm64 and on Linux arm64.** The driver loads and runs in the JVM through FFM. No signal path
of the JVM's broke with it loaded, and no memory leaked. Linux was measured once (run 6), in a container under Docker
Desktop on the same Mac and over the same home link; Linux x86_64 was not run. The rate is preliminary: on this home
link, ADBC and JDBC on 8 threads moved together round by round on both systems, consistent with both stopping at the
link's speed (run 6 read the link at about 130 Mbit/s), so the runs measured the link, not the routes. CPU per answer
is unsettled: on macOS, in four runs of six, ADBC took about half of what either JDBC route took; in the other two (one
JVM), and in every run on Linux, it took about as much as 8-thread JDBC.

| Row (pre-registered) | macOS arm64 (runs 1-5) | Linux arm64 (run 6, Docker) |
|---|---|---|
| Loads | PASS. `AdbcDriverInit` at ADBC 1.1.0 fills all 55 function slots | PASS. The same, 55 of 55; the library loaded in 1-2 ms |
| Runs | PASS. Every completed 10M x 5 stream had the right row count, ID sum and null count, and every stream, schema and array was released once. One stream failed: its S3 connection was reset while the machine slept (finding 3) | PASS. Every answer on every route had the right row count, ID sum and null count; all 41 ADBC streams, with their schemas and arrays, were released once. None failed |
| Signals | PASS. Every signal exercise passed in every run (three plain, three under `-Xcheck:jni`). Run 2's plain run failed the row by its stream, reset at batch 242 while the machine slept; run 3's plain run, awake, passed whole | PASS. Every exercise passed, plain and under `-Xcheck:jni`, each with its stream completing whole |
| Handlers | Recorded. Go replaces the JVM's SIGSEGV, SIGBUS, SIGFPE and SIGPIPE handlers, and adds `SA_ONSTACK` to the rest | Recorded. The same |
| Rate | PRELIMINARY, capped by the link: ADBC 1.09M rows/s, JDBC on 8 threads 1.07M, JDBC on one thread 0.63M (medians of 6, 10M rows, to the last row) | PRELIMINARY, the same link: ADBC 1.07M rows/s, JDBC on 8 threads 1.15M, JDBC on one thread 0.67M |
| Memory | No leak, by the footprint. Over 12 cycles in one JVM, macOS's physical footprint rose to 344 MiB and fell back to 137 MiB; malloc's bytes in use read 34 MiB after every cycle, Go's heap stayed under 10 MB, NMT flat. The resident size kept rising (to 561-989 MiB): freed pages macOS had not taken back | No leak, by the resident size: 261-291 MiB after every cycle from the third on; glibc malloc's bytes in use 32-35 MiB, NMT flat. One cycle's stream peaked at 1,003 MiB (finding 6) |
| Decision 6 | Measured. `NUMBER(38,0)` arrives as `decimal128(38,0)` by default, and as `int64` only with `use_high_precision=false`, which also turns `NUMBER(18,2)` into `float64` | The same types and field metadata |

## How it ran

- **Code:** `spikes/arrow-p1/s6/` on `claude/arrow-p1-s6` (the contributor's fork), at these commits:
  - c18ef3a9a0: the harness, with the judged rows pre-registered in its README before any timed run;
  - 25efb7a303: the SIGPIPE exercise corrected;
  - 8f6138cc86: a failed stream released;
  - 1b4ac522ce: malloc's bytes in use;
  - 9ddf1cb137: the physical footprint;
  - e80093944d: a note, after the runs, that `caffeinate -i` did not keep a closed lid's Mac awake;
  - f9e5cd125d: Linux made runnable (the JDK on `PATH`, Python's unzip, glibc's malloc reading). Run 6 ran the harness
    at this commit, unmodified.

  Each step after the first is written in the README before the run that used it, except e80093944d, a note on runs
  already done.
- **What `run.sh` fetches:** adbc-driver-snowflake 1.11.0's wheel from PyPI, pinned by sha256. It uses the repository's
  pinned snowflake-jdbc 4.4.0. It writes nothing in the tree and creates no table: Snowflake generates the scorecard's
  five columns inside the query (`Sf.sql`).
- **The connection:** the PCT lanes' Snowflake account, warehouse INTEGRATION_WH1 (us-east-2).
  - Key-pair auth, with the result cache off. The queries are tagged `legend-lite arrow-p1 S6`: about 90 of them at
    10M rows in runs 1-5, and 41 in run 6.
  - The credentials came from `tools/cloud-lane-credentials.sh snowflake` with the contributor's AWS key. The harness
    reads them from the properties file only.
  - No secret is in any output. The six committed logs of runs 1-5 and the 24 raw files behind runs 1-3 were checked
    for the key and its password. Run 6's three committed files and its six raw files were checked for those and also
    for the connection's other properties: account, user, URL, warehouse, database and schema.
- **The machine:** an Apple M4 Max (16 cores, 64 GB), macOS 26.7.3, Temurin 25.0.4.1, on a home connection. It was not
  quiet:
  - in run 2, all processes together (the benchmark's own included) used a median 391% CPU through the rate rounds;
  - another session's Bazel build ran at about 1,500% through run 2's cycles and run 3.
- **Run 6's machine:** the same Mac, on mains power, kept awake (the power log shows no sleep from 15:20 to 15:40 EST).
  - The container: Docker Desktop's Linux VM (kernel 7.0.14-linuxkit, aarch64, 16 CPUs, 9.7 GiB).
  - The image: `eclipse-temurin:25-jdk` (digest in `S6-runs/run6-docker.sh`), which is Ubuntu 26.04.1 with glibc 2.43
    and Temurin 25.0.5.1.
  - The network: the same home link, through the VM's NAT.
  - The machine's load was not sampled: the harness's sampler ran inside the container and saw only the container.
- **Six runs:**
  1. Run 1 (2026-12-08, from about 19:20 EST) was cut short when the Mac's lid was closed at 19:25 and it slept.
     Types, both signals runs and 1.7 rate rounds were done; a JDBC run that went on in a dark wake found no DNS and
     failed. `run.sh` then took `caffeinate -i`, which prevents idle sleep but, as run 2 showed, not a closed lid's
     sleep on battery.
  2. Run 2 (2026-12-09, from 07:20 EST) ran every phase. Its types and signals phases ran in the dark wakes of a Mac
     asleep with its lid closed: the power log (`pmset -g log`) has it asleep about 15 minutes at a time from 07:28 to
     08:17. The Mac woke at 08:22; the rate rounds (08:23-08:32) and the cycles ran awake. It holds the numbers of
     record for the rate.
  3. Run 3 (08:33-08:36) ran the signals phase again, because run 2's plain run lost its stream, and then 12 cycles
     with Go's GC trace on.
  4. Run 4 (08:36-08:39) ran 12 cycles with malloc's bytes in use.
  5. Run 5 (08:39-08:41) ran 12 cycles with the physical footprint.
  6. Run 6 (15:26-15:36 EST) ran every phase on Linux arm64, in the container above (`S6-runs/run6-docker.sh`).

  The power log shows no sleep after 08:22, so runs 3 to 5 ran awake.

  A Linux run in a cloud container, for a rate on a faster link, was tried twice the same day, and neither run
  started. The first, on the project's repository, failed on access to that repository (the contributor's reading of
  its error, which this session did not see); the second, on the fork, failed for a reason not seen here. That run was
  set aside.
- **Raw output:** `S6-runs/`, with the home directory written `~` and the user name `$USER`. Run 6 is
  `run6-linux-arm64.txt`, with `run6-machine.txt` (the machine and a link reading) and `run6-docker.sh` (how it was
  started). Its log needed no scrubbing: snowflake-jdbc logged no result URLs there, and the only addresses in it are
  the public cloud metadata endpoints the JDBC driver probes.

## Loads and runs

- **The library:** the driver is one shared library, `libadbc_driver_snowflake.so` (50,956,338 bytes on macOS arm64,
  66,898,528 on Linux arm64).
  - It is opened with `SymbolLookup.libraryLookup` in the global arena, because a Go runtime cannot be unloaded.
  - Its exported `AdbcDriverInit`, asked for ADBC 1.1.0, filled all 55 function slots in 2-46 ms.
- **Load time:** the first load of each freshly unpacked copy took 407-1,297 ms; later loads of the same file took
  2-16 ms. That fits macOS checking a newly written library the first time it is opened. On Linux every load, the
  first included, took 1-2 ms.
- **Cost:** loading adds about 24 MiB of resident memory and 6 threads (Go's runtime). Connecting with key-pair auth
  took 665-1,103 ms and added 17 MiB more. On Linux, loading added 50 MiB and 6 threads; connecting took 525-1,496 ms
  and added 27 MiB.
- **The binding:** S1's shape, made driver-agnostic. It takes a library path and the standard entry, so a second
  driver is data.
- **The key:** key-pair auth takes the encrypted PKCS#8 key as a PEM block (`jwt_private_key_pkcs8_value` and
  `..._password`). The lanes' file stores the key's base64 without its armour, so the harness adds the armour in
  memory.
- **Each stream:** about 900 batches of about 11,100 rows. The harness summed every ID from its buffer (decimal128's
  low 64 bits) and counted BUCKET's nulls batch by batch. It got 49,999,995,000,000 and 1,000,000 every time.

## Signals

**What Go changes.** With the library loaded, VM.info shows:
- Go's `runtime.cgoSigtramp` as the handler for SIGSEGV, SIGBUS, SIGFPE and SIGPIPE, each marked "Handler was
  modified!";
- `SA_ONSTACK` added to the JVM's own handlers for SIGXFSZ, SIGILL, SIGUSR2, SIGHUP, SIGTERM and SIGQUIT.

That is Go's documented behaviour for a c-shared library. It saves the handler it replaces, and forwards to it any
signal that arrives on a thread Go does not own. `-Xcheck:jni` prints "SIGSEGV handler modified!" (likewise for
SIGILL, SIGFPE, SIGBUS and SIGUSR2) and "Consider using jsig library."

**What still works.** Every JVM path that relies on those signals worked, in a JVM with a stream in flight on Go's
threads:

| Exercise | Every run, plain and `-Xcheck:jni` |
|---|---|
| Implicit null check in C2-compiled code (SIGSEGV or SIGBUS) | 1,000 of 1,000 NPEs |
| Stack overflow (the guard pages) | 5 of 5 `StackOverflowError`s |
| 10 `System.gc()` over 500 MiB of garbage | done, with the stream still alive |
| SIGPIPE on a Java thread | "Broken pipe", as an `IOException` (runs 2 and 3; run 1's exercise never reached the pipe, corrected before run 2) |
| SIGQUIT | a thread dump; `jcmd Thread.print` answered |
| SIGTERM | the shutdown hook ran; exit 143 |
| Crash files | no `hs_err` file |

**The one failure.** Run 2's plain run failed the row because of its stream, not a signal. It ran while the Mac slept
with its lid closed, in dark wakes about 15 minutes apart. An S3 chunk read answered "connection reset by peer" at
batch 242, and `get_next` returned `ADBC_STATUS_IO`. Its signal exercises all passed, and run 3's plain run, awake,
passed whole.

**libjsig.** Because run 2's plain run failed, `run.sh` also ran it with the JDK's libjsig preloaded
(`DYLD_INSERT_LIBRARIES`). That run passed, but its handlers were still Go's, so the preload did not take effect on
macOS. It is no evidence about libjsig either way, and libjsig was not needed.

**On Linux arm64 (run 6).** VM.info lists the same changes as on macOS:
- `runtime.cgoSigtramp.abi0`, in the driver's library, handles SIGSEGV, SIGBUS, SIGFPE and SIGPIPE, each marked
  "Handler was modified!";
- `SA_ONSTACK` is added to the JVM's handlers for SIGXFSZ, SIGILL, SIGUSR2, SIGHUP, SIGTERM and SIGQUIT.

`-Xcheck:jni` printed the same warnings. Every exercise passed in both runs, plain and under `-Xcheck:jni`, with the
stream in flight completing whole:
- 1,000 of 1,000 NPEs;
- 5 of 5 stack overflows;
- 10 `System.gc()`;
- "Broken pipe";
- SIGQUIT's dump, with `jcmd Thread.print` answering;
- SIGTERM's hook, with exit 143;
- no `hs_err` file.

libjsig was not exercised on Linux, where its `LD_PRELOAD` would take effect: `run.sh` preloads it only when the plain
run fails, and the plain run passed.

**Not tested:** what a crash looks like. A fault on a Go thread is Go's to report (a Go traceback, no `hs_err`), and a
fault in the JVM passes through Go's handler first.

## Decision 6: the Arrow types

| Column (Snowflake type) | `use_high_precision=true` (the default) | `false` |
|---|---|---|
| ID (`NUMBER(38,0)`, from `BIGINT`) | `d:38,0` (decimal128) | `l` (int64) |
| NAME (`VARCHAR`) | `u` (utf8) | `u` |
| AMOUNT (`NUMBER(18,2)`) | `d:18,2` (decimal128) | `g` (float64: lossy) |
| TS (`TIMESTAMP_NTZ(9)`) | `tsn:` (nanoseconds, no zone) | `tsn:` |
| BUCKET (`NUMBER(38,0)`, from `INTEGER`, nullable) | `d:38,0` | `l` |

- **Metadata:** each field carries Snowflake's own type as field metadata, for example
  `logicalType=FIXED, precision=38, scale=0, byteLength=16`, and `TIMESTAMP_NTZ` with `scale=9`.
- **On Linux arm64 (run 6):** the same formats and the same field metadata, in both settings.
- **The option is per connection, not per column.** An `int64` Integer therefore costs every scaled number its
  exactness, and P4's item 1 already keeps the option on.
- **What that leaves.** With the option on, an Integer slot (`Int(64)` in lite's writer) receives `decimal128(38,0)`.
  P3's conformer would have to narrow it, refusing by name any value past 2^63.

That, or another answer, is decision 6, the owner's.

## Rate (PRELIMINARY)

**How the rate rows ran** (run 2):
- three rounds, each round three JVMs in turn: ADBC, JDBC on 8 threads, JDBC on one thread;
- in each JVM, one untimed run and two timed;
- 10M x 5 per run, timed to the last row.

Snowflake reported the result as 105.7 MiB compressed and 639.8 MiB uncompressed, in 48-49 parts.

| Route | Timed runs | Total s, median (range) | Rows/s | First batch s | Rows/s after the first batch, by round | CPU s per answer | Peak resident |
|---|---|---|---|---|---|---|---|
| ADBC through FFM | 6 | 9.18 (8.90-16.80) | 1.09M | 1.82 | 0.85, 0.67; 1.40, 1.40; 1.33, 1.40 | 1.75-2.05 (round 3: 3.79, 4.03) | 322-685 MiB |
| JDBC, 8 threads over the parts | 6 | 9.38 (9.15-15.20) | 1.07M | 2.02 | 0.75, 0.84; 1.50, 1.43; 1.32, 1.39 | 4.03-4.88 | 709-759 MiB |
| JDBC, one thread | 6 | 15.90 (15.09-16.97) | 0.63M | 1.81 | 0.72, 0.75; 0.74, 0.70; 0.66, 0.66 | 3.92-5.73 | 599-616 MiB |

- **Consistent with the link capping both fast routes.** No link speed was measured on its own on macOS; run 6 read
  the same link at about 130 Mbit/s (below).
  - ADBC and 8-thread JDBC rose and fell together, round by round: both near 0.75M rows/s in round 1, both 1.3-1.5M in
    rounds 2 and 3. Round 1 began a minute after the Mac woke.
  - At the faster rate that is 105.7 MiB in about 7.1 s, some 125 Mbit/s.
  - So this run does not say which route is faster. That needs a link faster than both, which is where P4's lanes run.
  - One-thread JDBC stayed at 0.66-0.75M whatever the link did. Its limit is not the process's CPU: it used 3.9-5.7 s
    of CPU (`getrusage`, every thread) over a 15-17 s answer. What limits it was not looked into.
- **CPU per answer on macOS is measured**, as each route is used (`getrusage`: the whole process, every thread). Run 6
  did not reproduce the comparison (below), so it is unsettled.
  - ADBC hands the batches over as Arrow buffers; the harness read one column's values and one column's null count.
    JDBC builds a Java object for every cell.
  - ADBC took 1.75-2.05 s in four runs of six, about half of 8-thread JDBC's 4.03-4.88 s.
  - Round 3's ADBC JVM took 3.79-4.03 s, with a peak resident size of 649-685 MiB against 322-440 elsewhere. This is
    not explained.
- **The first batch** took 1.7-2.7 s on every route (3.1 s once in run 1): that is the query itself, generating and
  sorting 10M rows.
- **Connecting** took 665-1,004 ms for ADBC and 1,615-2,362 ms for JDBC. snowflake-jdbc 4.4.0 spends about a second
  at connect probing cloud metadata addresses (AWS, Azure and GCP), and logs each refusal at SEVERE.
- **JDBC's first query in a JVM, on one thread,** took 48-63 s on macOS and 52-53 s on Linux, against 15-17 s for the
  timed runs after it. It is not CPU-bound (run 6's took 52 s of wall time on about 6 s of CPU), and its cause was not
  looked into. Every other run, on any route, took 8.2-17 s.
- **The plan's reference numbers** (from a cloud container, 2026-11-01) are: ADBC through JNI 1.84M rows/s, JDBC on 8
  threads 2.0M, JDBC on one thread 0.81M. This link is slower, so P4's rate is not set from this run.

### On Linux arm64 (run 6)

The same rounds, in the container, over the same link. Snowflake again reported 105.7 MiB compressed in 48-49 parts.

| Route | Timed runs | Total s, median (range) | Rows/s | First batch s | Rows/s after the first batch, by round | CPU s per answer | Peak resident |
|---|---|---|---|---|---|---|---|
| ADBC through FFM | 6 | 9.34 (8.81-9.88) | 1.07M | 1.92 | 1.37, 1.26; 1.53, 1.46; 1.32, 1.26 | 2.78-3.21 | 377-734 MiB |
| JDBC, 8 threads over the parts | 6 | 8.72 (8.26-10.18) | 1.15M | 1.80 | 1.34, 1.47; 1.53, 1.54; 1.26, 1.40 | 3.11-3.43 | 692-752 MiB |
| JDBC, one thread | 6 | 14.87 (14.59-15.62) | 0.67M | 1.82 | 0.73, 0.78; 0.76, 0.73; 0.79, 0.77 | 4.11-4.52 | 502-531 MiB |

- **The link, read once.** The driver's wheel (24.8 MB) came from PyPI in 1.52 s, about 130 Mbit/s.
  - That is PyPI's CDN, not Snowflake's S3, but it matches the fast routes: 105.7 MiB at the fastest rate after the
    first batch (1.54M rows/s, about 6.5 s for 10M rows) is about 136 Mbit/s.
  - The two fast routes again moved together by round, so 1.07M against 1.15M is not a ranking.
- **CPU per answer.**
  - ADBC took 2.78-3.21 s, 8-thread JDBC 3.11-3.43 s, one-thread JDBC 4.11-4.52 s.
  - On Linux, ADBC took about as much as 8-thread JDBC, not half: macOS's 1.75-2.05 s did not recur.
  - Why the two systems differ was not looked into.
- **Connecting.** ADBC took 525-1,496 ms and JDBC 2,665-2,928 ms.
  - About 2 s of JDBC's is snowflake-jdbc probing the cloud metadata addresses, which the container cannot reach
    ("Network is unreachable", and connect timeouts of 1 s).
  - It logs each refusal at SEVERE.
- **The first batch** took 1.7-2.3 s on every route, as on macOS.

## Memory

- **Load and connect:** loading added 24 MiB of resident memory, connecting 17 MiB.
- **One 10M stream:** the peak resident size was 322-685 MiB for ADBC and 599-759 MiB for JDBC. These are resident
  sizes, which on macOS count freed pages too (below). Linux's peaks were as high (run 6: 377-734 MiB for ADBC, and
  1,003 MiB in one cycle), so the peaks are not only macOS's accounting.
- **Twelve cycles in one JVM, measured three ways:**

  | Cycle | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 |
  |---|---|---|---|---|---|---|---|---|---|---|---|---|
  | Run 3, resident MiB | 215 | 335 | 353 | 370 | 390 | 390 | 391 | 392 | 458 | 460 | 466 | 467 |
  | Run 4, resident MiB | 229 | 461 | 467 | 519 | 574 | 590 | 591 | 601 | 606 | 653 | 655 | 989 |
  | Run 5, resident MiB | 263 | 347 | 358 | 392 | 493 | 499 | 525 | 526 | 527 | 531 | 555 | 561 |
  | Run 5, physical footprint MiB | 220 | 307 | 282 | 281 | 344 | 316 | 275 | 277 | 220 | 157 | 143 | 137 |

- **What else stayed flat.**
  - malloc's bytes in use (run 4, and run 5) read 34-37 MiB after every cycle, against 43 MiB before the first. The
    driver links Arrow Go's `mallocator`, so its Arrow buffers are C malloc's. This reading has no positive control:
    it was taken after each cycle's release, never during a stream, and malloc's peak counter read 0 on every line.
    The footprint carries the no-leak verdict.
  - Go's GC trace (run 3, 130 collections) showed Go's heap at most 10 MB, at most 5 MB of it live.
  - NMT's committed total stayed flat.
- **What grew, and why.** Only the resident size grew. macOS counts pages that malloc and Go have freed and marked
  reusable as resident until it needs them back. The physical footprint, which leaves those out (it is Activity
  Monitor's "Memory"), peaked at cycle 5 and then fell.
- **Not a leak, on macOS.**
- **On Linux arm64 (run 6),** the resident size is the reading: Go returns freed memory there (`MADV_DONTNEED`).
  Twelve cycles in one JVM:

  | Cycle | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 |
  |---|---|---|---|---|---|---|---|---|---|---|---|---|
  | Resident MiB | 194 | 499 | 271 | 275 | 261 | 262 | 264 | 269 | 277 | 291 | 278 | 277 |
  | malloc in use MiB | 32.8 | 32.4 | 34.3 | 32.5 | 32.3 | 34.5 | 32.4 | 32.4 | 32.4 | 32.4 | 32.5 | 32.4 |

  - **A plateau, not a leak, by the row's pre-registered rule.** From the third cycle the resident size held at
    261-291 MiB, and it read 276 MiB after the connection closed.
  - **malloc stayed flat.** glibc's bytes in use (`mallinfo2`) read 32-35 MiB after every cycle, against 39 MiB after
    connecting. As on macOS, it was read after each release and never during a stream, so it has no positive control.
  - **NMT stayed flat.** Its committed total held at 253-256 MiB.
  - **One spike, unexplained.** The peak resident size reached 1,003 MiB during cycle 2 (499 MiB after it) and stayed
    the JVM's peak through cycle 12. Its cause was not looked into (finding 6).

## Findings for P4

1. **The stream's release callback leaves `release` set.**
   - After the driver's stream release returns, the struct's `release` pointer is unchanged, for every stream in every
     run. Its arrays and schemas clear theirs.
   - The Arrow C stream interface says the callback marks the struct released by setting that pointer to NULL.
   - Upstream's cgo template (apache/arrow-adbc `go/adbc/pkg/_tmpl/driver.go.tmpl`, `{{.Prefix}}ArrayStreamRelease`,
     read on `main`, not at 1.11.0's tag) clears only `private_data`, and guards against a second call by that.
   - P2's binding must not read a released stream's `release` to decide anything, and should clear the pointer itself.
2. **Every stream release forces a Go GC.**
   - The same function calls `runtime.GC()`: 30 forced collections in run 3's 12 cycles.
   - That is a cost per query on top of the data. It was small here, and is unmeasured under many concurrent short
     queries; P4's concurrency test should watch it.
3. **A connection reset mid-chunk ends the stream.**
   - One stream (run 2's plain signals run) lost its S3 connection at batch 242 while the Mac slept, and `get_next`
     returned `ADBC_STATUS_IO`. No retry was seen. The other 63 streams completed.
   - snowflake-jdbc retries a chunk's download. Run 1's JDBC failure, after the Mac woke without DNS, reported
     "Max retry reached ... retry: 7".
   - Whether the Go driver retries a chunk read that fails part way on an awake machine was not tested.
4. **Signals hold through Go's forwarding, with the JVM's handlers replaced.** `-Xcheck:jni` warns about it. libjsig
   was not needed, and its preload did not take on macOS.
5. **Measure memory by the footprint on macOS, not the resident size.** The resident size counts freed pages, and in
   one run it reached 989 MiB.
6. **One ADBC stream can peak far above the steady state.**
   - On Linux (run 6), one cycle's 10M stream took the process to 1,003 MiB resident, against 261-291 MiB after every
     cycle; one rate JVM peaked at 734 MiB.
   - On macOS, round 3's ADBC JVM peaked at 649-685 MiB.
   - So ADBC's peak is not below 8-thread JDBC's (692-759 MiB on the two systems).
   - The cause was not looked into. P4's concurrency test should record the peak, not only the steady state.

## Not done

- **Linux x86_64 and Windows.**
  - Linux arm64 ran once (run 6), in a container under Docker Desktop on the same Mac.
  - The x86_64 wheel is pinned in `run.sh` but was never loaded.
  - Windows' wheel is pinned by hash only, and its run is not scripted.
  - libjsig was not exercised on Linux.
- **A rate from a link faster than the routes:** a cloud container in Snowflake's region, as in the earlier
  measurement. The two cloud attempts of 2026-12-09 did not start (see "Six runs").
- **A machine that cannot sleep.** Run 2's first phases ran in a sleeping Mac's dark wakes. Run 6 ran awake on mains
  power, but on the same Mac; a cloud container has no lid.
- **ADBC through JNI** was not re-run (`adbc-driver-jni` was not fetched). The comparison here is with JDBC, in the same
  run on the same link.
