# 2026-11-09 — The Rust port: ArchitectureTest 6i pins PmcdParser beside SpecParser

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-09 — `ArchitectureTest.parseMachineryIsUsedOnlyWhereSanctioned` (6i) pins `PmcdParser` beside `SpecParser`
(docs/rust-port/PHASE2.md §6, ruling 2: both text doors pinned to the parse-entry packages), with the three classes
outside those packages that are parse entries by role, the only dependents the widened rule found, named:
`door.ModelFromText`, `ffi.FrontReader`, `ffi.FrontRecords`. Branch `worktree-rust-port-phase0`.
