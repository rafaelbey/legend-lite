# 2026-12-20 — The Rust port's lite-dialect floors re-measured over the oracles re-frozen at 5947f98e7b

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** The twelve `rust/lite-dialect/tests/*-floor.txt` floors of //rust/lite-dialect:dialect_differential_test,
  each raised (a tightened pin) to all its dialect's distinct statements over every committed MIR oracle, SQLite's less
  register S1113's six listed, each dated: DuckDb 152,424 -> 166,901, H2 140,911 -> 150,287, Postgres 58,152 -> 64,506,
  SQLite 44,983 -> 49,140, Snowflake 43,069 -> 46,857, ClickHouse 43,016 -> 46,802, BigQuery 25,857 -> 29,554,
  Databricks 25,847 -> 29,538, MariaDb 25,787 -> 29,480, MySql 25,781 -> 29,473, Trino 25,774 -> 29,465, MongoDb
  23,365 -> 27,032.
- **Why.** The MIR oracles re-frozen from main's Java at `5947f98e7b` (`ed28b63756`) gain main's own suite's calls at the
  pin (`suite-5947f98e7b`, 18,248 lines, and `-settings`, 1,686) and stage E's arms (44,137 lines); no statement lost.
- **Measured.** dialect_differential_test on the mir helper's tree, the one committed (Bazel, on AC, 2026-12-20):
  identical == floor on every dialect, SQLite's six met of six, 0 mismatches (`port-scratch/mergeE/helpers/mir/runs/bz1.log`).
- **Commit.** `f9e0ad3983`; its row in `rust/RETIRED_TESTS.md` (`e35aa545cf`).
