# 2026-11-06 — The Rust port: FrontRead's cursor fields allowed as mutable

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-06 — `CodeShapeGuardrailTest.MUTABLE_FIELD_ALLOWLIST` gains `FrontRead.pos` and `FrontRead.depth`: the Rust
port's shim reads the parser's answer through a pull cursor instead of a `Json` tree (which overflowed
`//core:corpus_differential_test`'s 768 MB), and a cursor's position is its state, as `NonFiniteJson.at`'s and
`Json.i`'s are. Branch `worktree-rust-port-phase0`.
