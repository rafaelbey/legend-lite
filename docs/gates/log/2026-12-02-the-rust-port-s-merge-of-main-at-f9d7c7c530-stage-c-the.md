# 2026-12-02 to 2026-12-07 — The Rust port's merge of main at f9d7c7c530 (stage C): the moved pins

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-12-02 to 2026-12-07 — the merge of main at `f9d7c7c530` into the Rust port (the owner's ruling 51, stage C;
docs/rust-port/PHASE3.md, its entry): `PlatformNamesGuardrailTest.BARE_NAME_ARMS_MAX` 206 -> 205 and
parser-equivalence's `own_corpus.matched` 3,676 (main's 3,385) -> 3,697, each measured on the merged tree; two
coverage floors 1,100 -> 1,016 (OneEqualityGuardTest) and 1,000 -> 916 (CompatSpellingGuardTest), the port's core
holding 84 fewer sources; `CoreContractLedgerTest`'s `CONTRACT_MEMBERS` 1,361 -> 1,360 and `TEST_ONLY_DOORS` 240 ->
238 (`19e4976495`); lite-dialect's floors re-measured to all their statements over the re-frozen oracles and the
crash file's pin loosened by 25 H2 JDK crashes (`7bf1009827`, `1e9fe20fe3`); lite-types' and lite-front's floors
re-measured, unmoved (`70dcc0d7c0`). Each dated beside it and in rust/RETIRED_TESTS.md. Branch
`worktree-rust-port-phase0`.
