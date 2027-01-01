# 2026-12-20 — the reference lane re-blessed: upstream functions declared with their bodies withheld

Branch `claude/engine-checks` (PR #407). `//spec:update_reference_lane_test` moved, and every moved number has one
cause, the user's ruling of 2026-12-20 ("1 yes", to declaring the upstream functions lite lacks by their exact
signatures, with no bodies):

- **The declarations.** The prelude declares 24 upstream functions as natives, their bodies withheld
  (`PreludeGenerator.ENGINE_DECLARED_FUNCTIONS`): core_relational's TDS extensions (`columnValueDifference`,
  `rowValueDifference`, `zScore`, `iqrClassify`, `extendWithDigestOnColumns`; 8), the external format's `internalize`
  and `externalize` (14) and the one-argument URL codec (2). The lane's loader keeps the platform's declaration and
  drops upstream's body of each one, as it drops upstream's natives (`OurResolutions.keptOverThePlatform`, shared with
  the spec body census). Only the one element drops, never its file: `our sources DROPPED` stays 10. Without that, four
  whole files (`tdsExtension.pure`, the binding's `functions.pure`, `encodeUrl.pure`, `decodeUrl.pure`) were dropped.
- **The calls that reach them now type:** a bare call finds legend-engine's compiler extensions' handlers (the external
  format's `internalize`, the relational extension's `columnValueDifference`, ...; `engine-handlers.tsv` reads the
  extensions beside `Handlers.java`), and a Binding element is a value of legend-engine's `Binding` class.

| line | was | now | cause |
|---|---|---|---|
| our functions | 16,425 | 16,416 | the 9 declared functions' upstream bodies, no longer loaded (the platform's declarations stand for them) |
| functions in both | 11,937 | 11,928 | the same 9 |
| reference only | 443 | 452 | the same 9 |
| our bodies typed | 17,543 | 17,519 | the declared functions' 24 upstream bodies, no longer typed, against the bodies below that now type |
| our bodies FAILED | 958 | 904 | 48 bodies type now (38 of the JSON execution-plan tests, `fromJson` and `toJson` (6), 2 execution-plan tests, 2 TDS-extension tests), all of which `internalize` and `externalize` through a binding or call the TDS extensions; the 8 upstream bodies of the TDS extensions that failed are no longer loaded; 2 fail now (below) |
| reference typed, we FAILED | 777 | 770 | the same bodies |
| AGREE | 80,161 | 80,188 | their calls, compared now |
| ABSENT | 80,929 | 80,939 | the same |
| EXTRA | 18,507 | 18,482 | the same |

**The two that fail now**, `meta::pure::tds::tests::extensions::testExtendDigest_InMemory` and
`testExtendDigest_Relational`, read the `_digest` column `extendWithDigestOnColumns` adds. Lite types a TabularDataSet
a call returns as its argument's relation (`compiler.spec.TdsErasure`), so the declaration's output lacks the added
column: "unknown column '_digest'". With upstream's body loaded, the call was typed through it. A nominal TabularDataSet
for a function lite declares without implementing was tried and measured worse: nine upstream bodies that sort or join
after `columnValueDifference` stopped typing, since lite's legacy TDS operations need known columns (the same gap as a
parameter declared `TabularDataSet`). The cure is a TabularDataSet of unknown columns that those operations accept,
which is its own design (a follow-up). Until then, on lite's edition a read of a column such a function adds is
refused at compile; on legend-engine's and legend-pure's editions the legacy column is the first query's.
