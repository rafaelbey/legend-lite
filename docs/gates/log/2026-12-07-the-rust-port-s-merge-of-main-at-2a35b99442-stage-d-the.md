# 2026-12-07 to 2026-12-08 — The Rust port's merge of main at 2a35b99442 (stage D): the moved pins

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-12-07 to 2026-12-08 — the merge of main at `2a35b99442` into the Rust port (the owner's ruling 53, stage D;
ruling 54; docs/rust-port/PHASE3.md, its entry): seven rises of main's exact pins, each a ruled port change the
coordinator accepted -- `SystemOneEditionFinishLineTest.HARNESS_PROPERTIES` gains `legend.lite.library` (2),
`OneSeamScoreboardTest`'s EditionRows M2 147 -> 151, `RAW_TOTAL` 318 -> 322, `METHOD_TOTAL` 315 -> 319 and
`LAYER_TOTAL` 255 -> 259, `IdentityGuardrailTest.LOCAL_NAME_COMPARE` 85 -> 86 and
`ErrorShapeGuardrailTest.DEFAULT_LITERAL_FALLBACKS` 5 -> 6; two coverage floors lowered by the 83 core sources the
port deleted, 1,060 -> 977 (OneEqualityGuardTest) and 1,000 -> 917 (SystemArchitectureTest's core);
`CoreContractLedgerTest`'s `CONTRACT_MEMBERS` 1,395 (main's, equal) and `TEST_ONLY_DOORS` 255 -> 252;
`OneEqualityLedgerTest.LINES` 13,857 -> 13,644; `DoorInputsRegistryTest`'s GrammarLevel doors 9 -> 8;
parser-equivalence's `own_corpus.matched` 3,697 (main's 3,463) -> 3,775 and `PURE-DIALECT-generics` 18; each
measured on the merged tree (`6656ce87ac`); EdgeOnlyDataTest's `RUST_READS` and HookRulingTest's spelling hooks and
style readers fitted to the library with no style (`777a086fd6`, `480419ade0`, `0b57538d4c`); lite-types' `FLOOR`
34,889 -> 34,773, main's PLAN_TEST_DATA_GENERATION gone (`e5419e8b52`; re-measured over the re-frozen oracle,
`4b3e387573`); lite-dialect's twelve floors re-measured to all their statements over the re-frozen oracles -- DuckDb
152,424, H2 140,911, Postgres 58,152, SQLite 44,983 (its 44,989 less S1113's six), Snowflake 43,069, ClickHouse
43,016, BigQuery 25,857, Databricks 25,847, MariaDb 25,787, MySql 25,781, Trino 25,774, MongoDb 23,365, all but
H2's lower than stage C's (the raw statements deleted, the style statements merged into their product twins;
`33eaee3e86`); lite-front's floors re-measured, unmoved (`baa04816c7`). Each dated beside it and in
rust/RETIRED_TESTS.md. Branch `worktree-rust-port-phase0`.
