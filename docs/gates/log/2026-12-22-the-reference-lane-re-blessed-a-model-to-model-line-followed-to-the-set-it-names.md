# 2026-12-22 — the reference lane re-blessed: a model-to-model line followed to the set it names (six more upstream sources load)

Branch `claude/m2m-set-rows` (stacked on PR #407). `//spec:update_reference_lane_test` moved, and every moved line has
one cause: a model-to-model line that names a set that is not its class's starred one (`firm[firm_set2]: $src.firm`)
was refused where its mapping was built ("a roadmap feature"), which dropped the whole source file. The set now goes
with the value and the query follows it, so six of legend-engine's own test sources load: `testSourceTreeCalc.pure`,
`testUnion.pure`, `testMultipleSubTypeWithAbstractClass.pure`, `legend/merge.pure`, `legend/propertyUnion.pure` and
`m2m/tests/simple.pure`.

| line | was | now | cause |
|---|---|---|---|
| our sources DROPPED | 10 | 4 | those six; the four left are three of units of measure and one of a JSON format |
| our functions | 16,416 | 16,713 | theirs, and nine of the association change below |
| our bodies typed | 17,519 | 17,818 | theirs, the nine, and 28 bodies elsewhere that named their mappings and failed before |
| our bodies FAILED | 904 | 940 | 28 leave; 64 come, every one in `testSourceTreeCalc.pure`, which lite reads for the first time |
| functions in both | 11,928 | 12,036 | theirs |
| reference only | 452 | 344 | the same functions |
| ours only | 4,488 | 4,677 | their mappings' own functions, and the nine |
| reference typed, we FAILED | 770 | 804 | the same 64 and 28, as the reference types them |
| AGREE | 80,188 | 80,603 | the new bodies' calls |
| ABSENT | 80,939 | 81,328 | the same |
| EXTRA | 18,482 | 18,534 | the same |

The nine are what placing each association line on its source set adds, net: a set written in an included mapping is
copied into the mapping that writes its association's lines, with its own function there, and an association none of
whose lines goes between its classes' roots has no predicate function.

No body that typed before fails now.
