# 2026-12-20 — the reference lane re-blessed once: a constructor sets a temporal class's generated dates (one more upstream body types)

Branch `claude/engine-checks` (PR #407). `//spec:update_reference_lane_test` moved, and every moved number has one
cause: `^Class(businessDate=$d)` types on a temporal class (`NewChecker` reads `Temporal.generatedMember`, the one
registry of the members real pure adds to a temporal class), so upstream's
`meta::json::tests::testToJsonForMilestonedClassInstance__Boolean_1_`, which constructs a milestoned instance with its
`businessDate`, types in lite for the first time.

| line | was | now | cause |
|---|---|---|---|
| our bodies FAILED | 967 | 966 | that body types |
| reference typed, we FAILED | 783 | 782 | the same body |
| AGREE | 80,091 | 80,093 | its two calls the reference resolves and lite types alike |
| ABSENT | 80,922 | 80,926 | its four calls lite types as constructs, not calls: two `letFunction`, two `new` |

No other line moved. What moves for a user is outside the lane: legend-engine's
TestMilestonedPropertyUsageInFunctionExpresions models compile (CompileParityTest, turned away 59 -> 47).
