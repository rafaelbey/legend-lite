# 2026-12-20 — the reference lane re-blessed: a constructor's generated date is refused where it is read (one body fails again)

Branch `claude/engine-checks` (PR #407), the fixes of its first audit (M5). `//spec:update_reference_lane_test` moved,
and every moved number has one cause: a constructor that sets a temporal class's generated date
(`^Classification(businessDate=$bd)`) now leaves the value in its place as a refusal (`NewChecker`: lite's instances
carry the properties their class declares, `ClassLayouts`), refused by the first query that reads it or the instance
(`resolver.StoreEscapees`). Until now it typed, and a query built a struct without the field (DuckDB: "Could not find
key "businessdate" in struct"). Upstream's `meta::json::tests::testToJsonForMilestonedClassInstance__Boolean_1_`,
which typed for the first time in this PR's earlier re-bless
(`2026-12-20-the-reference-lane-re-blessed-a-temporal-class-s-generated-dates.md`), holds such a refusal again: the
lane counts it failed. The model still compiles on every edition (a gap of lite's fails no compile,
`docs/decisions/check-what-is-asked.md`).

| line | was | now | cause |
|---|---|---|---|
| our bodies FAILED | 957 | 958 | that body holds the refusal |
| reference typed, we FAILED | 776 | 777 | the same body |
| AGREE | 80,163 | 80,161 | its two calls, no longer compared |
| ABSENT | 80,933 | 80,929 | its four constructs: two `letFunction`, two `new` |

No other line moved. Outside the lane: legend-engine's TestMilestonedPropertyUsageInFunctionExpresions models still
compile (CompileParityTest, unchanged).
