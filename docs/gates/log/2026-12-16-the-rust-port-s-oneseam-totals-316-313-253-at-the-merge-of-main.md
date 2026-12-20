# 2026-12-16 — The Rust port's OneSeamScoreboard totals 316, 313 and 253, at the merge of main at 5947f98e7b

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** `compatibility/test-runner/src/test/java/com/legend/OneSeamScoreboardTest.java`'s five totals: `RAW_TOTAL`
  314 -> 316, `METHOD_TOTAL` 311 -> 313 and `LAYER_TOTAL` 251 -> 253 against main's; `RULED_TOTAL` 160 and
  `COUNTED_TOTAL` 23 are main's. Three rises of main's exact pins (rulings 52 and 54), each dated beside the totals.
- **Why.** The rise of stage D, carried (`docs/gates/log/2026-12-07-the-rust-port-s-merge-of-main-at-2a35b99442-stage-d-the.md`):
  EditionRows' row, 147 -> 149, its two Typer.synth callers of the owner's ruling 42, `IfChecker#check` and
  `TableReferenceChecker#malformed`, error fixes kept by rulings 59 to 61 (stage J undid the other two of stage D's four).
  main's serving path took its own totals down by four (`Batcher#row`, `Batcher#start`); the port's +2 sit on them.
  Accepted by the coordinator with the merge, 2026-12-16 (call 2).
- **Measured.** By the guard's run on the merged tree (the survey predicted 160/316/313/23/253), set from a placeholder
  (`port-scratch/mergeE/TEMPORARIES.md`, row 2).
- **Commit.** `cf6b8993d8` (the merge).
