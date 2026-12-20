# 2026-12-16 — The Rust port's TEST_ONLY_DOORS 254 -> 251, at the merge of main at 5947f98e7b

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** `compatibility/test-runner/src/test/java/com/legend/CoreContractLedgerTest.java`'s `TEST_ONLY_DOORS`,
  main's 254 -> 251, with its dated note; `CONTRACT_MEMBERS` holds at 1,395. A shrink (one of the exact pins of
  rulings 52 and 54).
- **Why.** The net three of stage D carried onto main's 254 (main's serving path took it 255 -> 254, `Batch#row`): the
  list in the test's outputs holds the port's two doors (`RustDialects#sharedRelationsInPlace(SqlQuery)` by
  `testplan.BodyDriver`, `SqlDialect#csvLoad(LoadCsv)` by `testplan.EffectPlanner`) and no error constructor -- the
  port's core builds those from the Rust library's error records (the owner's ruling 48), as at stages C and D. Not
  diffed against main's own list.
- **Measured.** By the guard's run on the merged tree (a bytecode guard; the survey predicted 251), set from a
  placeholder (`port-scratch/mergeE/TEMPORARIES.md`, row 1).
- **Commit.** `cf6b8993d8` (the merge).
