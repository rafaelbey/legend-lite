# 2026-11-11 — The Rust port's rulings 16 and 17: the browser modules re-frozen

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-11 — the owner's rulings 16 and 17 (docs/rust-port/PHASE3_SHIM_DESIGN.md §10): the browser modules re-frozen from TeaVM's build of `main` at `c4a39e06d` (`c75194013`: PlanJson 31, so the three targets the merge left red pass), and `FROZEN_MODULE_DIFFERS` (`wasm/frozen_module_differs.json`) regenerated against them, unchanged: 66 inputs, byte for byte; `CodeShapeGuardrailTest`'s allowlist loses `EngineStyleH2.frameDepth` and `anonDistinctDepth`, fields gone since the Java renderer became a shim (`c944218fc`); `rust/BASELINE.tsv` is `main` at `c4a39e06d` (552 targets, 550 passed, 2 skipped), the first kept as `rust/BASELINE-cf73e6ef7.tsv` (`9360a3950`). Branch `worktree-rust-port-phase0`.
