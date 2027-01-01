# 2026-12-24 — the reference lane re-blessed: a class mapping ends where legend-pure ends it (three more upstream sources load)

Branch `claude/parity-pure-files` (PR #503). `//spec:update_reference_lane_test` moved, and every moved line has one
cause: a Pure class mapping whose line has no comma after it (a `;`, or the next line at once) was a parse error, which
dropped the whole source file. legend-pure ends the mapping there and reads nothing after it, and the grammar lite reads
upstream's files with does the same now. Three of legend-engine's own test sources load: `m2m/tests/legend/simpleObject.pure`,
`graphFetch/tests/sourceTreeCalc/subType/testOnSourceRoot.pure` and `binding/executionPlan/tests/executionPlanTests.pure`.

| line | was | now | cause |
|---|---|---|---|
| our functions | 16,713 | 16,827 | theirs |
| our bodies typed | 17,818 | 17,933 | theirs, and 16 bodies elsewhere that named their mappings and failed before |
| our bodies FAILED | 940 | 941 | 16 leave; 17 come, every one in the three files, which lite reads for the first time |
| functions in both | 12,036 | 12,108 | theirs |
| reference only | 344 | 272 | the same functions |
| ours only | 4,677 | 4,719 | their mappings' own functions |
| reference typed, we FAILED | 804 | 803 | the same 16 and 17, as the reference types them |
| AGREE | 80,657 | 81,071 | the new bodies' calls |
| ABSENT | 81,274 | 81,790 | the same |
| EXTRA | 18,539 | 18,575 | the same |

No body that typed before fails now. Of the 17, 14 hold a graph fetch tree in a `let` that nothing at the call types.
