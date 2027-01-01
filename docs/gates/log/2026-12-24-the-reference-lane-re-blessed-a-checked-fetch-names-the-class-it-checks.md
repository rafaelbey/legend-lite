# 2026-12-24 — the reference lane re-blessed: a checked fetch's type names the class it checks

Branch `claude/parity-checked-fetches` (PR #581). `//spec:update_reference_lane_test` moved, and every moved line has one
cause: `graphFetchChecked` over a class is typed `Checked<Person>`, where it kept its signature's own `Checked<T>` and
the call around it failed for an unbound type variable. Four of legend-engine's own tests hold a `from()` over such a
fetch, and their bodies type now.

| line | was | now | cause |
|---|---|---|---|
| our bodies FAILED | 942 | 938 | `testM2MChainingWithJsonAndCompleteCheckedTree`, `testM2MChainingWithJsonAndOnlyDefectsCheckedTree` and `testMultiLevelM2MChainingWithJsonAndChecked` (`core_external_format_json`), `filterOnAssociationChecked` (`filterGraphFetch`) |
| reference typed, we FAILED | 803 | 802 | `filterOnAssociationChecked`, the one of the four the reference types |
| AGREE | 81,069 | 81,073 | that body's calls, compared for the first time |
| ABSENT | 81,790 | 81,798 | the same: `letFunction` twice, `filter`, `getAll`, `graphFetchChecked`, `from`, `new` and `serialize`, forms lite types as nodes |

No body that typed before fails now, and no disagreement is of a new kind.
