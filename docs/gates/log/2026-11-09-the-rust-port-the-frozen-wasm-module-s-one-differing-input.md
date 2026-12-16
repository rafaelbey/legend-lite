# 2026-11-09 — The Rust port: the frozen wasm module's one differing input

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-09 — `wasm/round_trip.mjs` gains `FROZEN_MODULE_DIFFERS`, one input (`TestProfile.java#52`): the JVM's parser refuses
it with a placed parse error (docs/rust-port/PHASE2.md §6, ruling 4; PARITY row 9) and the frozen `//wasm:planner`, TeaVM's
last build of the Java parser, keeps the raw answer. Held both ways; it goes with the Rust wasm32 build. Branch
`worktree-rust-port-phase0`.
