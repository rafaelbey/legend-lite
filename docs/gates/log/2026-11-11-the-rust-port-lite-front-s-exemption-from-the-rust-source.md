# 2026-11-11 — The Rust port: lite-front's exemption from the Rust source guards lifted

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-11 — lite-front's exemption from the Rust source guards lifted (docs/rust-port/PHASE3.md step 1): `rust/lite-guards/tests/guards.rs`'s `CARGO_ONLY` loses `lite-front`, its one entry (dated comment), so `//rust/lite-guards:guards_test` scans lite-front's sources under Bazel too (its new `sources` filegroup, in the test's `_SOURCES`) and holds its root's new `#![forbid(unsafe_code)]` under both builds; a tightening, every other guard list unchanged. Branch `worktree-rust-port-phase0`.
