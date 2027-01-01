# The parity program's evidence: what legend-engine tests exist at the pin, and what lite runs (2026-12-23)

The numbers behind `docs/designs/2026-12-23-parity-program.md`. Counted on 2026-12-23 over legend-engine's sources at
the pinned release (4.145.0, commit `230c159196`, a shallow clone of the tag) and over `main` at `1b68b2e4`. Nothing
was built and neither engine was run: these are counts of what exists, not verdicts. Lite's verdicts quoted here are
the committed ones, each with its source.

Reproduce the upstream counts with the two scripts beside this file, each given the root of a legend-engine checkout
at the pin:

```
python3 -I docs/records/parity-program-2026-12-23/scripts/test_census.py <legend-engine>
python3 -I docs/records/parity-program-2026-12-23/scripts/emit_census.py <legend-engine>
```

## 1. Upstream has four kinds of test, and lite runs two of them

| Upstream's harness | What it tests | Size at the pin | Lite today |
|---|---|---|---|
| PCT | one platform function, on every database | 872 `<<PCT.test>>` functions in legend-engine, more in legend-pure | runs 1,249 tests in five suites, on twelve databases |
| Pure tests (`<<test.Test>>`) | whatever its author wrote, asserted in Pure, often on SQL text | 5,643 functions | runs 2,613, every one from the relational tree |
| MFT, mapping feature tests | a mapping feature crossed with a query form, per store | 26 features, 22 query collections, 416 expected results | none: its files are walled (`EagerCorpusCompileProbe.WALLED_FILES`) |
| EMIT, engine model integration tests | a whole model end to end: parse, compile, generate, run its tests, plan | 114 models, 274 files, 14,638 lines | none: read as the stress report's taxonomy and as spec, never run |

EMIT's own document (`docs/emit/emit.md`, sections 2.1 to 2.3) places the three harnesses the same way: PCT for a
function, MFT for a mapping feature against a store, EMIT for a model.

## 2. The Pure tests, by family

5,643 functions carry `test.Test` (the corpus's own census regex counts 5,617). 153 more are `test.ToFix`. A further
511 carry `paramTest.Test`, a third profile lite's discovery does not read.

| Family (package) | Tests | Lite runs it | What it is |
|---|---|---|---|
| `meta::relational::tests::mapping` | 801 | yes | relational mapping features |
| `meta::relational::tests::query` | 347 | yes | queries over relational mappings |
| `meta::relational::tests::functions` | 345 | yes | functions in store queries, much of it SQL text |
| `meta::relational::tests::tds` | 287 | yes | TDS operations |
| `meta::relational::tests::milestoning` | 274 | yes | milestoning |
| `meta::relational::tests::projection` | 233 | yes | projections |
| `meta::relational::graphFetch::tests` | 135 | yes | graph fetch over relational |
| `meta::pure::executionPlan::tests` | 141 | where the file is in the tree; 74 fail | plan text |
| relational semistructured (`paramTest.Test`) | 157 | **no, never discovered** | semi-structured columns |
| `meta::pure::mapping::modelToModel` | 267 | **no** | model-to-model mappings |
| `meta::pure::graphFetch::tests` | 123 | **no** | graph fetch outside a store |
| `meta::external::format::json`, `meta::json::tests` | 248 | **no** | JSON binding and the JSON functions |
| `meta::pure::functions::*` (not PCT) | about 200 | **no** | platform functions' older tests |
| `meta::pure::tds::toRelation`, `meta::pure::tds::tests` | 37 | **no** | legacy TDS, and TDS to relation |
| flat data, XML, Avro, service store | 34, 12, 50, 8 | **no** | external formats and the service store |
| other databases' extensions (Sybase IQ, Snowflake, Presto, Databricks, Postgres, MemSQL, ...) | 501 | no | each dialect's SQL text |
| `meta::external::query::sql` | 220 | no; lite's own lane runs upstream's SQL parity file instead (1,651 pass) | SQL to Pure |
| `meta::pure::router::preeval` | 102 | no | the router's internals |
| change tokens | 192 | no | a code generator |
| GraphQL | 91 | no | GraphQL to Pure |
| data quality | 93 | no | data-quality validations |
| `meta::external::language::java::generation::featureBased` | 8, two of them to fix | no; lite has no such generator | Java classes from a class model (1,040 lines of Pure, 1,307 lines of expected Java) |
| the Java metamodel, the Java platform binding | about 130 | no | the Java legend-engine writes for itself |
| lineage and analytics | about 150 | one file loaded, skipped by name | lineage |
| persistence | 29 | no | persistence |

Lite's verdicts on the 2,613 (the committed rosters, `spec/src/test/resources/rcorpus/`): DuckDB 2,206 pass, 277 fail,
50 accepted, 75 pass with nothing compared, 5 skipped; H2 2,079 pass, 410 fail. The fail rosters hold names only.

## 3. EMIT at the pin

114 models (`*.emit.yaml`, each beside its `.pure` files): relational 45, relation-function mappings 23, core 20,
persistence 9, grammar 7, model-to-model 4, service 4, one configuration model and one deliberate failure. 77 are
`basic`, 37 `intermediate`.

- 75 models hold embedded test suites (`testSuites:`), 160 `EqualToJson` assertions in all; two hold legacy mapping
  tests and one a legacy service test. The models declare 77 mappings and 8 services, so most suites are **mapping**
  test suites.
- Every model is tagged by its authors with the features it exercises (`domain:capability`). The taxonomy table
  (`emit.md` section 6.2) lists 108 features beside 9 scaffolding ones: execution 19, grammar 10, mapping 40,
  milestoning 7, persistence 12, store 20 (109 with one a model uses that the table omits, the stress plan's count).
  The models at the pin use 91 of them.

**EMIT is thin where features meet.** Of the 67 mapping, store, milestoning and grammar features its models use, 34
appear in exactly one model. No model stacks more than six of them: 34 models stack none, 19 one, 29 two, 14 three, 10
four, 3 five, 5 six. No model is rated `advanced`. The stress corpus stacks up to 15 constructs in one test
(`stacking.py`), and legend-engine fails 116 of its tests, about 40 findings (`scripts/corpus/quarantine.py`,
`docs/UPSTREAM_FINDINGS.md`). So EMIT and MFT are a floor to pass, not a measure of completeness (the user,
2026-12-23: "it's a big blind spot of legend-engine itself which is why I started stress corpus").

Lite's test runner (`compatibility/test-runner`, `ServiceTestRunner`) runs **service** suites whose assertion is
`EqualToJson`; any other assertion kind fails by name. Nothing runs a mapping test suite or a function test suite, so
the 60 mapping suites the stress corpus generates (`99-mapping-tests`) and most of EMIT's 75 cannot run today.

## 4. MFT at the pin

`core/pure/test/mft.pure` defines the harness: a test names a mapping, its setup data and its assertions; an adapter
loads the data and builds the runtime for a store; an evaluator runs the query or the lineage. 416 assertions in 15
files: relational cross-store 53, embedded 51, filter 50, extension 50, group-by 35, distinct 35, model chain 26,
union 25, simple 25; model-to-model row explosion 20, filter 20, union 10, simple 10, merge 1; and 5 in the
test-coverage module, whose `testFeatureMatrix.pure` is upstream's own feature matrix over these.

## 5. Lite's own corpus, as committed

- **Stress:** 6,202 tests. On PR #426's branch, 2026-12-22 (the parked `2026-12-22-parity-grid.md`): 5,813 right, 57
  wrong, 284 refused, 36 whose assertion the runner does not judge, 12 skipped. The gate is a count
  (`StressServiceSuitesTest.MIN_PASS = 5614`, H2 `5519`); no committed file names a failing test or its cause.
- **Its coverage gates** (`scripts/corpus`): `executed.py` 138 of 138 features, `stacking.py` 381 of 820 pairs (46%)
  and 1,571 of 10,660 triples (15%) over 41 constructs. Each counts a service legend-engine passes; none reads lite's
  verdict.
- **Legend-engine's verdict on it** (run by hand, `engine-verdict.yml`, 2026-12-19): 6,055 of 6,172 pass, 116
  quarantined as upstream findings.
- **Feature lists in the repository that are not joined:** EMIT's 109 (the stress report), `ENGINE_SURFACE.tsv` 263,
  `executed.py` 138, `stacking.py` 41, `ENGINE_FUNCTIONS.tsv` 262, the dynafunctions' 232, the parked grid's 50.
- **Refusals:** about 634 `NotImplementedException` sites in `core/src/main`, each with words and no feature id.
- **Compile parity** (PR #440, draft): 1,296 small models, lite's `engine` edition agrees with legend-engine's compiler
  on 1,247.

## 6. Step 0

What the design's first step measured, 2026-12-23: `STEP-0.md`, its tables in `step0/`, its scripts in `scripts/`.
What step 1 built on it: `STEP-1.md`. The DuckDB floor's dated notes, kept when the rows replaced it: `MIN_PASS-history.md`.
The causes fixed since, one entry each: `CLIMB.md`. What is left of model to model:
the plan of record and hand-over `MODEL-TO-MODEL-PLAN.md`, how to work on it `MODEL-TO-MODEL-WORKING.md`, and the queries `FOLLOW-UPS.md`.
