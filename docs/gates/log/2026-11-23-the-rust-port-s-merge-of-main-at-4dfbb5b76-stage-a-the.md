# 2026-11-23 to 2026-11-29 — The Rust port's merge of main at 4dfbb5b76 (stage A): the moved pins

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-23 to 2026-11-29 — the merge of main at `4dfbb5b76` into the Rust port (the owner's ruling 46, stage A;
docs/rust-port/PHASE3.md, its entry): `IdentityGuardrailTest`'s `NAME_AFFIX_TEST` 55 -> 48 and
`PlatformNamesGuardrailTest.BARE_NAME_ARMS_MAX` 188 -> 208, measured on the merged tree (`703432751`; the seam's
binding reader folded into one switch keeps it at 208, `45d3d6f59`); `OwnCorpusConformanceTest`'s
`PURE-DIALECT-generics` 12 (main) and 11 (the port) -> 13 and `own_corpus.matched` 3404 (the port) and 3262 (main)
-> 3574, each measured on the merged tree, never added (`703432751`); main's `FixtureWriteCensusTest` without the
pins of the two tests the port deleted with the Java renderer (`0476ee6b0`); lite-front's six floors up with stage
A's 35 supplementary texts (block 5 -> 80, lambda 876 -> 901, spec 22151 -> 22226, pmcd 87564 -> 87594, document
29188 -> 29198, lambdaJson 876 -> 901; `ccb4714ed`); lite-dialect's fifteen floors up to all their statements (DuckDB
16225 -> 69929, H2 22259 -> 33610, Postgres 11701 -> 20602, the rest likewise; `375aab7f9`); lite-types' `FLOOR`
26,429 -> 26,339, lowered because main's `8e5f43c4a` deletes `PlatformTypes.ASSERT_SQL_EQUALS_TDG` (90 lines fewer
asked, `82e2d02e8`); `ModelTextInjectionFuzzTest`'s pin at "createClass, the source's column" 28 -> 24 (ruling 47,
`cbc3cee77`). Each dated beside it and in rust/RETIRED_TESTS.md. Branch `worktree-rust-port-phase0`.
