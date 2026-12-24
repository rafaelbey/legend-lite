# Notes beside `SWAP_DIFFERENCES.tsv` (SQL generation's swap)

Written by hand; no test or generator reads this file. `SWAP_DIFFERENCES.tsv` lists main's cases that FAIL under
`--//core_rust:swap=//core_rust:sql`. This file is about cases that PASS under the swap and must not be read as
evidence of the Rust renderer. Each statement is marked **read** (read in the code or the tables named, 2026-12-24,
in this worktree) or **inferred**. Nothing here was run for this note.

## `SelectMergeQueriedOperandsTest`: two passing cases are NOT evidence of the Rust renderer

The coordinator's S3 call 3: `OPERANDS_IN_A_QUERY` is kept on the shadows; the two cases below pass under the swap
through MAIN'S Java `SelectMerge` / `SelectLayers`, fed Rust's set, and are not counted as checks of Rust.

The cases (main's `core/src/test/java/com/legend/sql/dialect/SelectMergeQueriedOperandsTest.java`, 5 `@Test`s):

1. `selectLayersNeverLiftsAWindowUnderAListRead`
2. `aWindowReadThroughAListOperationStaysALevelWhereTheListIsAQuery`

What runs in them under the swap:

- **read** Both build a `SqlSelect` by hand and run `new SelectMerge(..., SelectMerge.queriedBy(SQLite.OPERANDS_IN_A_QUERY))`
  (case 2 also with `Postgres.OPERANDS_IN_A_QUERY` and with `SelectMerge.IN_PLACE`) and, in case 1,
  `new SelectLayers(...)`; they assert on the rewritten tree's levels. Neither calls `render`, `renderStatement` or any
  other method of a dialect object: no dialect is constructed in either case.
- **read** `SelectMerge` and `SelectLayers` are main's classes under the swap: the overlay's sources of the package
  (`core_rust/src/main/java/com/legend/sql/dialect/`) have no class of either name, and `SQL_REACH.tsv` gives both
  (with their 8 nested classes) the reach `test-direct`, entered from `SelectMergeQueriedOperandsTest`, with the
  generator's note on the two rows. So the pass that is exercised is main's Java, not `rust/lite-dialect`'s
  `select_levels`.
- **read** The one thing of Rust's they take is the set: under the swap `SQLite` and `Postgres` are the shadows, whose
  `OPERANDS_IN_A_QUERY` is `RustDialects.provider().operandsInAQuery(NAME)` (`core_rust/.../dialect/SQLite.java`,
  `Postgres.java`), which `com.legend.ffi.RustDialectProvider.operandsInAQuery` reads from the seam's op
  `operandsInAQuery` (`rust/lite-dialect/src/seam.rs`: `crate::sqlite::OPERANDS_IN_A_QUERY`,
  `crate::postgres::OPERANDS_IN_A_QUERY`, the constants Rust's own `SelectMerge` reads through `Queried::By`). Case 1's
  helper `windowsUnderSQLiteQueries` reads the same shadow constant.
- **read** That they pass under the swap: they are not rows of `SWAP_DIFFERENCES.tsv`, and `swap_check.py sql` holds a
  swapped run's failing cases to that list exactly (the records: stage S2's reach run FA3 and the gate run G1sql,
  `port-scratch/stageS/RESUME.md`). Not re-run here.
- **inferred** Their Bazel target is `//core:core_tests_sql` (the target `SelectMergeAliasTest`, of the same package,
  is listed under); not read from `core/BUILD.bazel`.

So what the two passing cases show is: main's Java merge and layout, given the Rust library's two sets, keep a
window's level below a list read. They say nothing about what the Rust renderer writes.

What the class's other three cases are (**read**): `sqliteDeclaresExactlyTheOperationsItWritesAsQueries` and
`postgresDeclaresExactlyTheOperationsItWritesAsQueries` render every `SqlFn` through `new SQLite()` / `new Postgres()`
(the shadows, so the Rust renderer) and hold the shadow's set to what was written;
`theOtherMergingDialectsWriteEveryOperationAndCastInPlace` renders through the DuckDB, H2, ClickHouse and Snowflake
shadows. Those three do exercise the Rust renderer.

### The Rust twins (the same behaviour over the Rust passes)

Both in `//rust/lite-dialect:lite_dialect_test` (crate `lite_dialect`, module `select_levels`). **read**, not run for
this note:

| main's case | Rust twin | file |
|---|---|---|
| `selectLayersNeverLiftsAWindowUnderAListRead` | `lite_dialect::select_levels::queried_twin_tests::select_layers_never_lifts_a_window_under_a_list_read` | `rust/lite-dialect/src/select_levels/queried_twin_tests.rs` |
| `aWindowReadThroughAListOperationStaysALevelWhereTheListIsAQuery` | `lite_dialect::select_levels::tests::a_window_read_through_a_list_operation_stays_a_level_where_the_list_is_a_query` | `rust/lite-dialect/src/select_levels/tests.rs` |

- **read** The first builds main's three-level chain, plants the lifted shape (the check bites), then runs Rust's
  `SelectLayers` alone and Rust's `SelectMerge::new(BareLabel::AsWritten, Queried::By(crate::sqlite::OPERANDS_IN_A_QUERY))`
  followed by `SelectLayers`: two levels, no window under a list read -- main's asserts, in main's order.
- **read** The second runs Rust's `SelectMerge` with SQLite's and Postgres's sets (the level kept), with
  `Queried::InPlace` (one level) and over the plain column (merged) -- main's four asserts.
- **read** The sets themselves are held by `lite_dialect::seam::shadow_ops_tests` (31 and 57 distinct names) and, on
  the Java side of the seam, by `//core_rust`'s `SqlShadowMembersTest` (the same two sizes, and memberships of each).

The same holds for the other `test-direct` classes of `SQL_REACH.tsv` (`MongoJson`, `ProjectionWrapsFold`,
`SqlWriter`, `WireNames`): main's tests of them pass under the swap against main's own Java
(`docs/rust-port/SQL_ENTRY_POINTS.md`, table B).
