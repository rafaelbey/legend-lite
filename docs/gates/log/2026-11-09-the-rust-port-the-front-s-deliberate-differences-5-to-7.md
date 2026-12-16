# 2026-11-09 — The Rust port: the front's deliberate differences 5 to 7 (rulings 11 to 13)

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-09 — `rust/oracles/front/deliberate-differences.tsv` 5 -> 7 asks (`00dc41c7` at `pmcd`/`LEGEND_ENGINE`, ruling 13;
`672e812e` at `spec`/`LEGEND_ENGINE`, ruling 11, from `raw-left-for-user.tsv`, deleted with its readers); the front
differentials fail on any `java.*` answer over the frozen questions, which stay Java's; no floor lowered
(docs/rust-port/PHASE2.md §6, rulings 11 to 13). `OwnDialectCensusTest.EXTENSION_HOST_PINS`' `ProbeWireShapes.java` 1 -> 2:
the instrument's probe the engine refuses is refused at `LEGEND_ENGINE` now. Commit `1c9920466`. Branch
`worktree-rust-port-phase0`.
