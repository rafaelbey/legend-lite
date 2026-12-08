# The Arrow data path's P1 spikes, S1 to S5 (2026-12-08): the records

The plan is `docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`, section 4, P1. The spikes measure only, and nothing they built
lands. Each spike ran in its own worktree on its own scratch branch, pushed only to the contributor's fork
(`rafaelbey/legend-lite`). Each started from P0's `841c5bf3e4`. This branch carries no code: the records, the plan's P1 section and decision rows, and a `docs/GATES.md` entry. The
spike code the records cite (`spikes/arrow-p1/...`, `//adbc`, `core/src/main/adbc`, the `Batch` accessor) lives on the
spike branches, at the commits below.

| Spikes | Record | Branch (fork) | Commits | Verdict |
|---|---|---|---|---|
| S1, S5 | `S1-S5-duckdb-ffm.md` | `claude/arrow-p1-s1-s5` | 730556d2e6 (the pre-registered rows), 4d79ed9412 (measured), 83da2a57ed (corrections) | S1 PASS; S5 PASS by its second clause |
| S2, S3 | `S2-S3-batch-and-ffm-home.md` | `claude/arrow-p1-s2-s3` | 5a11028ccb, 1e8c590583 (S2), 32d84cf250 (S3), ff031e8fee (record) | S2 PASS; S3 PASS |
| S4 | `S4-jdk-vs-jetty.md`, `S4-runs/` | `claude/arrow-p1-s4` | 9b36519d82 (benchmark), 7e76e35c1e (jar route), b62d14d74b, 79960c3ac5 (record) | PASS |
| S6 | not run | none | none | Waits for Snowflake credentials |

## What the contributor proposed from them (2026-12-08; each awaits the owner's ruling)

- **Decision 1:** "Propose S2's shape": the accessor, the exec-side Arrow batch, no second sink; a database's Arrow
  route becomes its default once its lanes pass at JDBC's counts.
- **Decision 3:** "S3's home, narrowed": `//adbc` outside the judged jars with guards of its own, and exec's reach
  into it pinned to the glue's own classes, not `com.legend.adbc` opened to every exec class as S3 built it.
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
- **What S1's 258 ms covers.** The judged row runs from the statement's execution (DuckDB executes as a stream, so
  the `ORDER BY`'s work lands in the first `get_next`) through every batch framed and read once by an in-memory sink,
  about 512 MB (511,897,224 bytes). Written to a file instead it took 461 ms. It leaves out what a process pays once:
  loading the 107 MB library, about 1.7 s, which the JDBC route pays too, and opening the database, 13 ms. Compare it
  with the JDBC read of the same run (5,515 ms), not with `docs/GATES.md`'s 2026-11-01 numbers, which come from
  another run and another route.
- **DuckDB's driver table has no `release`.** That is the table's own teardown callback, not the release of a
  batch: S1 counted every array, schema and stream released exactly once.
- **The bytes under a null slot differ from run to run** in DuckDB's Arrow export (S1). A pin of an answer's bytes,
  such as the scorecard's `arrow.same_answer`, breaks on that route. P2 and P3 must compare values, or zero the null
  slots, before such a pin moves.

## The quiet re-run

Pending. It waits for the machine to go quiet, then runs `spikes/arrow-p1/s1-s5/run-timings.sh` (with
`S1S5_VALUES=0`: the value check is not a timing) and then `spikes/arrow-p1/s4/run-timings.sh`, one after the other.
