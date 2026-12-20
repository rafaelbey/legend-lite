# 2026-12-16 — The Rust port's fixture-write CEILING 949 -> 931, at the merge of main at 5947f98e7b

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** `core/src/test/java/com/legend/FixtureWriteCensusTest.java`'s `CEILING`, main's 949 -> 931, with its
  dated note. A shrink.
- **Why.** main's total less the eighteen literal writes of the test files the port deleted: CarrierDifferentialTest 14,
  SelectLayersTest 2, SqlWriterTest 2 (each a dated row of `rust/RETIRED_TESTS.md`).
- **Measured.** The system census's total on the merged tree (the survey predicted 931), set from a placeholder
  (`port-scratch/mergeE/TEMPORARIES.md`, row 3).
- **Commit.** `cf6b8993d8` (the merge).
