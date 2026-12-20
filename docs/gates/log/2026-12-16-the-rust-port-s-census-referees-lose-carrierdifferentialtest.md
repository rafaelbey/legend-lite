# 2026-12-16 — The Rust port's census REFEREES lose CarrierDifferentialTest, at the merge of main at 5947f98e7b

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** `core/src/test/java/com/legend/TestsHoldSessionsCensusTest.java`'s `REFEREES` set loses main's
  `core/src/test/java/com/legend/sql/dialect/CarrierDifferentialTest.java`, a dated comment in its place. A shrink of a
  roster main added in its serving path (#314, #316); the compatibility twin names no such file.
- **Why.** The port deleted CarrierDifferentialTest with the Java renderer it judged (`rust/RETIRED_TESTS.md`), so the
  entry named a file that is not there and failed //core:census and the compatibility guardrails. The survey's
  breaker 8 and the coordinator's call C12 (`port-scratch/mainsyncE/FINDINGS_TAIL.md` sections 3.2 and 6).
- **Measured.** main's shrink check with the edit overlaid gives no failure, a removal being a shrink (the survey's run,
  with a negative control); the guards and the merge's lanes as the merge's message reports them.
- **Commit.** `cf6b8993d8` (the merge).
