# The Arrow data path's P1 spikes, S1 to S6 (2026-12-08 and 09): the records

The plan is `docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`, section 4, P1. The spikes measure only, and nothing they built
lands. Each spike ran in its own worktree on its own scratch branch, pushed only to the contributor's fork
(`rafaelbey/legend-lite`). S1 to S5 started from P0's `841c5bf3e4`; S6 from P0's `2847277fa4` (after main's merge). This
branch carries no code: the records, the plan's P1 section and decision rows, and a `docs/GATES.md` entry. The spike
code the records cite (`spikes/arrow-p1/...`, `//adbc`, `core/src/main/adbc`, the `Batch` accessor) lives on the spike
branches, at the commits below.

| Spikes | Record | Branch (fork) | Commits | Verdict |
|---|---|---|---|---|
| S1, S5 | `S1-S5-duckdb-ffm.md` | `claude/arrow-p1-s1-s5` | 730556d2e6 (the pre-registered rows), 4d79ed9412 (measured), 83da2a57ed (corrections) | S1 PASS; S5 PASS by its second clause |
| S2, S3 | `S2-S3-batch-and-ffm-home.md` | `claude/arrow-p1-s2-s3` | 5a11028ccb, 1e8c590583 (S2), 32d84cf250 (S3), ff031e8fee (record) | S2 PASS; S3 PASS |
| S4 | `S4-jdk-vs-jetty.md`, `S4-runs/` | `claude/arrow-p1-s4` | 9b36519d82 (benchmark), 7e76e35c1e (jar route), b62d14d74b, 79960c3ac5 (record) | PASS |
| S6 | `S6-snowflake-adbc-ffm.md`, `S6-runs/` | `claude/arrow-p1-s6` | c18ef3a9a0 (the pre-registered rows), 25efb7a303, 8f6138cc86, 1b4ac522ce, 9ddf1cb137 (corrections and memory readings, each written in its README before its run), e80093944d (the sleep note), f9e5cd125d (Linux made runnable, before run 6) | PASS on macOS arm64 and Linux arm64 (Docker); the rate PRELIMINARY (a home link capped both routes) |

## What the contributor proposed from them (2026-12-08; each awaits the owner's ruling)

- **Decision 1:** "Propose S2's shape": the accessor, the exec-side Arrow batch, no second sink; a database's Arrow
  route becomes its default once its lanes pass at JDBC's counts.
- **Decision 3:** "S3's home, narrowed": `//adbc` outside the judged jars with guards of its own, and exec's reach
  into it pinned to the glue's own classes, not `com.legend.adbc` opened to every exec class as S3 built it.
- **Switchable, 2026-12-08:** "we should only use adbc in a way we can switch things". One binding of ADBC's
  standard C API serves every driver; a database's driver (library, entry point, options) and its route (JDBC or
  ADBC) are connection data, so switching either changes data, not code. S3's `DuckDbAdbcDriver` class becomes data,
  and no route that calls one driver's private functions is built.
- **Decision 11 (new):** "ADBC; held DBs move whole": P2 builds ADBC only; a held database stays all-JDBC until
  DuckDB's lanes pass over ADBC, then moves whole to one kept ADBC database; the JDBC-export route is not built.

## Read across the records

- **DuckDB's ADBC driver table.** S1 asked the entry for ADBC 1.1.0 and counted 54 of the struct's 58 slots filled,
  cancel included. S3 counted 54 of 55 entry points, `StatementSetSubstraitPlan` unset. Both found no `release` in
  the driver's table. The filled count agrees; the denominators count different things. S1's binding is the
  authority for P2.
- **The timings in the three records are preliminary.** They were taken while other agents' Bazel builds ran on the
  same machine. Section "The quiet re-run" below holds the numbers re-measured one spike at a time. Where the two
  differ, the quiet re-run is the number of record.
- **What S1's judged row covers.** The judged row runs from the statement's execution (DuckDB executes as a stream, so
  the `ORDER BY`'s work lands in the first `get_next`) through every batch framed and read once by an in-memory sink,
  about 512 MB (511,897,224 bytes). Written to a file instead it took 461 ms. It leaves out what a process pays once:
  loading the 107 MB library, about 1.7 s, which the JDBC route pays too, and opening the database, 13 ms. Compare it
  with the JDBC read of the same run (5,515 ms), not with `docs/GATES.md`'s 2026-11-01 numbers, which come from
  another run and another route.
- **One binding, two drivers.** S6 ran Snowflake's Go driver through S1's binding made driver-agnostic (a library
  path and the standard `AdbcDriverInit`); DuckDB's entry is `duckdb_adbc_init`. Both filled their tables at ADBC
  1.1.0 (Snowflake: 55 of 55 function slots). Where they differ: Snowflake's stream release leaves the stream's
  `release` pointer set (DuckDB's clears it: S1 checked after every release), so the binding counts a struct released
  when its callback returns, not by that pointer.
- **Memory on macOS.** S1 read malloc's bytes in use; S6 read malloc, Go's heap and the physical footprint
  (`proc_pid_rusage`). In S6 the resident size kept rising while all three fell back or stayed flat: macOS counts
  freed, reusable pages as resident. S1's RSS growth (about 2.2 MB a cycle) may be the same; it was not re-read.
  On Linux (S6's run 6) the resident size is the reading, and it held at 261-291 MiB from the third cycle; one
  stream's peak reached 1,003 MiB, unexplained.
- **DuckDB's driver table has no `release`.** That is the table's own teardown callback, not the release of a
  batch: S1 counted every array, schema and stream released exactly once.
- **The bytes under a null slot differ from run to run** in DuckDB's Arrow export (S1). A pin of an answer's bytes,
  such as the scorecard's `arrow.same_answer`, breaks on that route. P2 and P3 must compare values, or zero the null
  slots, before such a pin moves.

## The quiet re-run

**S1 and S5, 2026-12-08 10:00 EST**, `spikes/arrow-p1/s1-s5/run-timings.sh` at `83da2a57ed`, with `S1S5_VALUES=0` (the
value check is not a timing; it passed in the record's run). No build ran. macOS's media analysis service
(`mediaanalysisd`) used about 3 cores when the timings began, and the machine was idle when they ended. Every row's
seven reps lie within 4% of each other. These are the numbers of record:

| Row (10M x 5, ms) | Median | Min | The record's run |
|---|---|---|---|
| ADBC, `lengths` (the judged row) | **247.7** | 244.9 | 258.0 |
| ADBC, consumption alone (`none`) | 199.1 | 198.1 | 211.0 |
| ADBC, the repository's copying writer (`copy`) | 336.6 | 322.9 | 363.2 |
| JDBC, a getter per cell (5 reps) | 4,915.2 | 4,901.7 | 5,515.0 |
| Hybrid (JDBC executes, FFM reads its export), materialized, batch 2048, `lengths` | 190.0 | 187.6 | 204.0 |
| Hybrid, materialized, batch 122,880, `lengths` | 179.5 | 177.1 | 232.7 |
| Hybrid, streamed, batch 2048, `lengths` | 245.5 | 243.9 | 326.7 |

- **Paid once per process:** the library's load and the driver's init take 1,568 to 1,595 ms; the database and a
  connection take 16 ms.
- **The JDBC read** now agrees with `docs/GATES.md`'s 2026-11-01 range (4.6 to 4.95 s). The record's 5,515 ms was
  slowed by the builds that ran beside it.
- **Leaks (25 cycles):** every stream, schema and array was released exactly once (122,075 arrays). Malloc in use
  fell from 61.7 MB after the warm-up to 51.8 MB. RSS did NOT stay flat: it rose from 1,297 MB at cycle 6 to
  1,341 MB at cycle 25, about 2.2 MB a cycle. The record's run saw one step and then a flat line. Allocator
  retention would fit both, but that is not verified. P2's leak witness needs a longer run, and a Linux one.
- **The planted leak** (each batch's release skipped) grew malloc by 608 MB a cycle while Native Memory Tracking
  stayed flat, as in the record.
- **S5's results** are the record's, row for row.

**S4, 2026-12-08 14:27 EST**, `spikes/arrow-p1/s4/run-timings.sh` at 79960c3ac5, run alone after five quiet minutes
(a build had started near the end of a first quiet attempt, whose 8-client rows spread from 4.90 s to 7.72 s of the
JDK server's CPU). Raw output `S4-runs/run3-quiet.txt`; the table is `S4-jdk-vs-jetty.md` section 7a. The load
sampled every 5 s read 393-672%, which matches the benchmark's own CPU at 8 clients (about 520%), and every row's
seven reps are tight. These are the numbers of record:

| Per 515 MB answer, server CPU (median) | 1 client | 8 clients at once (4.12 GB) |
|---|---|---|
| The JDK server, chunked as P0 streams | 0.21 s | 8.5 s at 1.8 GB/s |
| The JDK server, the length stated | 0.08 s | 1.4 s at 3.9 GB/s |
| Jetty 12, its three handlers | 0.05-0.06 s | 1.1-3.4 s at 3.0-6.0 GB/s |
| Jetty's saving per GB | 0.28-0.31 s (preliminary 0.33-0.39) | 1.2-1.8 s (preliminary 1.6-2.1) |

The cause and the verdict hold: the JDK's 4,096-byte chunked encoder is the cost, `WriteStall` costs nothing
measurable, and the gap is smaller than the preliminary run's. Decision 2's evidence changes only in its numbers.
