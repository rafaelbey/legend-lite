# 2026-12-27 — the corpus boards and the reference lane re-blessed: a line lite does not support refuses its own property

Branch `claude/part-one-closed-1798375995` (PR #729). `//scripts/corpus:update_parity_{0,1,2}_test`,
`//scripts/corpus:update_pure_tests_test` and `//spec:update_reference_lane_test` moved, and every moved line has one
cause, the change the user approved on 2026-12-27 (the amendment of `docs/designs/2026-12-23-mapping-compile.md`): a
line of a mapping that is correct and lite does not support refuses the queries that read its property, where it refused
every query on its class.

**legend-engine's own tests that pass now, refused before: 20.** Thirteen of the generated models
(`parity/emit-rows.tsv`: seven of `relational-semistructured-array-survey`, five of
`relational-semistructured-wildcard`, one of `relational-semistructured-binding`) and seven Pure tests
(`parity/pure-rows.tsv`: six queries of `testGroupByMapping`, and `arrayStore::testArrayFunctionInFilter`). Each reads
other properties of a set one of whose lines lite does not support.

**Answers that are not legend-engine's, on sets that were refused whole: 8**, all of `testGroupByMapping`:

- `sliceTDS` and `takeTDS` cut an unordered answer to one row: legend-engine keeps `Joe`, DuckDB `John`. The same two
  tests of `testDistinctMapping` have it, and the board names the reason.
- six graph fetches of a `~groupBy` set answer where legend-engine refuses ("Store group by not allowed in graph fetch
  flow"). `main` answers them of any grouped set it supports; this set's embedded address hid it.

**Refused before and after, now with the reason of the line read** (the board's causes gained their names):

| tests | cause, was | now |
|---|---|---|
| 4 of `testGroupByMapping` | an embedded mapping in a `~groupBy` set | a link of a `~groupBy` set over a column it does not group by |
| 2 of `testGroupByMapping` | the same | a column of a `~groupBy` set that it neither groups by nor aggregates |
| 16 of `testGroupByUnionMapping` | the same | a union of `~groupBy` sets |
| 4 of `alloy::explosion` | a graph fetch child mapped by an embedded or model-to-model property | a model-to-model explosion |
| `testParseJsonInMapping` | a model connection of objects as the source | the store function `parseJson` |
| `testSemiStructuredUnionMappingWithBinding`, and `…AndFilter` | a union that names a set lite does not have | a document taken whole out of another |
| `reconcileShapes` (`emit-rows.tsv`) | a union that names a set lite does not have | a store function lite does not have |
| `MX_LocalProperty`, `MX_LocalPropertyTree` (`stress-rows.tsv`, `features.tsv`) | a local property named like a declared one | the same, in the words of the property |

**The reference lane.** A set, a union or an inheritance lite does not support is declared now, its signature and the
reason, where it was absent:

| line | was | now | cause |
|---|---|---|---|
| our functions | 16,835 | 16,885 | 50 declared with their reason |
| our bodies typed | 17,940 | 17,990 | the same 50 |
| our bodies FAILED | 938 | 986 | the same 50, which have the reason and no body, less the two below |
| ours only | 4,728 | 4,778 | the same 50 |

Two that failed type now: `groupByUnionTestMapping`'s unions of `Firm` and of `Person`, whose member sets were absent.

**What a first run showed:** 24 explosion tests (`property*` of a model-to-model set) moved from refused to an answer,
some of them with one person where legend-engine makes two: an explosion says how many instances its set has. Such a set
is refused whole, as before, and none of those rows moved.
