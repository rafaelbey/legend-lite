# 2026-12-20 — the reference lane re-blessed: a graph-fetch tree written as a value types (nine more upstream bodies)

Branch `claude/engine-checks` (PR #407). `//spec:update_reference_lane_test` moved, and every moved number has one
cause: a tree literal `#{C{...}}#` outside a graph fetch or a serialize types as legend-engine's
`RootGraphFetchTree<C>[1]` (`GraphFetchChecker.treeValue`, `TypedGraphTreeValue`; planning one is refused, not yet
supported), where lite refused it while typing until now. Nine upstream bodies that write a tree as a value type in lite
for the first time: `jsonSchemaFormatContract`, `dataQuality::defaultDefectTree`, six of `platformBinding::typeInfo`'s
tests, and `modelToModel::test::alloy::constraints::_B`'s constraint (`isEqual(..., #{A {b}}#)`).

| line | was | now | cause |
|---|---|---|---|
| our bodies FAILED | 966 | 957 | those nine bodies type |
| reference typed, we FAILED | 782 | 776 | six of them the reference types |
| AGREE | 80,093 | 80,163 | their calls the reference resolves and lite types alike |
| ABSENT | 80,926 | 80,933 | their seven calls lite types as constructs, not calls: six `letFunction`, one `map` |

No other line moved. What moves for a user is outside the lane: legend-engine's
`testCompilationForGraphFetchTreeWithSubTypeTreeAtRootLevel` and `testGraphFetchTreeWithQualifierCompilation` models
compile, and the first's three refusals are legend-engine's two rules of a root tree's subtype trees, in its words
(CompileParityTest, turned away 34 -> 30, no new missing check).
