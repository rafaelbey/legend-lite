# 2026-12-29 — the corpus rosters, the boards and the reference lane re-blessed: an association over its two classes

Branch `claude/model-join-over-classes-17985006555743` (PR #746). Every line that moved has one cause, the change the user
approved on 2026-12-28 (the last amendment of `docs/designs/2026-12-23-mapping-compile.md`): a model join, and a
cross-store association, is its condition over an object of each of its two classes, where it was a condition over a row
of one set of each.

**legend-engine's own tests that pass now, refused before: 8.** None is lost.

- `mapping::modelJoin::advanced::testNestedModelJoinCompoundInnerCondition`, off both fail rosters
  (`rcorpus/{duckdb,h2}-fail-roster.txt`: GAINED 1, LOST 0) and on both of the edge's boards.
- Six of `mft::mapping::crossstore::testcrossstoreUnionMapping`, a cross-store association between two unions
  (`parity/pure-rows.tsv`): `simpleTDS`, `sortAssociationTDS`, `filterAssociationTDS`, `filterAssociationIsEmptyTDS`,
  `existsTDS`, `existsRecursiveTDS`. Three graph fetches of the same mapping answer too, and have no answer of
  legend-engine's to be held to.
- `rankedBySalaryWithinFirm` of `relation-window-function` (`parity/emit-rows.tsv`).

**The product's SQL** (`rcorpus/lean-sql-baseline.tsv`), DuckDB and H2. One family grew, by the test it answers now:

| family | statements | characters, DuckDB | characters, H2 |
|---|---|---|---|
| `mapping::modelJoin::advanced` | 48 -> 50 (refused 1 -> 0) | 30,635 -> 32,672 | 31,992 -> 34,162 |
| `mapping::modelJoin::union` | 8 | 5,987 -> 5,894 | 6,203 -> 6,098 |
| `projection::exists` | 6 | 2,400 -> 2,270 | 2,570 -> 2,426 |

The last two are shorter because a relation that a query reads twice, and so writes once, has the columns read of it
alone, also where an `EXISTS` is a reader or its rows are a union's.

**The door's plans** (`rcorpus/door-parity-{duckdb,h2}.tsv`): two bodies that differed without a reason are alike,
`XStore::ordered::testOrderedCrossStoreGraphFetchWithComplexQualifierExpression` and `...Reuse`, and one more is answered.

**The rest:** the reference lane has one failed body less (987 -> 986, the nested model join's); two natives that only the
form over rows needed are gone (`implementation.kinds.Intrinsic` 856 -> 854); `native-claims.tsv` names the class that
writes such a condition (`AssociationConditions`); two worked answers of `mapped-links.txt` (R1, a union one of whose sets
has a line) were a refusal, and are the rows the seed gives by hand.
