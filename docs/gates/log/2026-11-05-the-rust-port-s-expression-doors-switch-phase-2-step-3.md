# 2026-11-05 — The Rust port's expression doors switch (phase 2 step 3)

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-05 — The Rust port's expression doors switch (phase 2 step 3): `ParserBoundaryArchTest.DIALECT_CLASSES` gains
`RustParserProvider` and the front oracle's four classes (they pass on or re-ask a caller's dialect);
`DatabaseOwners`' vocabulary gains the shim's reader (`ffi/FrontRe*`) and `frontoracle/` (they name every record
as the protocol does); `tools/deps/core-layers.txt` gains `rust_parser`, `core`'s `not_layers` `front_codegen` (test
code). Branch `worktree-rust-port-phase0`.
