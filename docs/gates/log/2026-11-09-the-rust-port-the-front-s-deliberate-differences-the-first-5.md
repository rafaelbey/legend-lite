# 2026-11-09 — The Rust port: the front's deliberate differences, the first 5

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-09 — `rust/oracles/front/deliberate-differences.tsv` (5 asks: `109b58da`'s `pmcd` at three dialects and `document`,
`00dc41c7`'s `document`) and `raw-left-for-user.tsv` (`672e812e`) are new: the front differentials and `//core:front_shim`
hold identical + listed == total both ways, and fail on any other `java.*` answer over the frozen questions, which stay
Java's; no floor lowered (docs/rust-port/PHASE2.md §6, ruling 4). Commit `f5175c9c3`. Branch `worktree-rust-port-phase0`.
