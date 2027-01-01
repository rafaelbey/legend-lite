# Step 0 of the parity program: what was measured (2026-12-23)

The measurement `docs/designs/2026-12-23-parity-program.md` asks for before anything is built. No product code changed.
Run in one cloud session on `main` at `1b68b2e4`, legend-engine at 4.145.0. The tables this file's numbers come from
are in `step0/`; the scripts are in `scripts/`; how each was run is at the end.

**What was run:** lite's stress run on DuckDB and on H2 (`//compatibility/test-runner:stress_tool`); the corpus's
feature and pair scores on those verdicts; legend-engine's parser and compiler over the corpus
(`//tools/engine-runner:testable`, no test executed); the stress report's EMIT tools over the result; EMIT's 114 models
through lite by a probe written for this step and not committed as code. **What was not run:** legend-engine did not
execute the corpus again. Its verdict is the one the corpus's quarantine list records (the run of 2026-12-19: 6,055 of
6,172 testables pass).

## 1. The headline

| Measure | Legend-engine | Lite on DuckDB | Lite on H2 |
|---|---|---|---|
| The corpus's tests answered right, of 6,283 | 6,055 of its 6,172 testables | 5,813 | 5,725 |
| The corpus's features a passing test reaches, of 138 | 138 | 102 | 94 |
| Feature pairs a passing test reaches, of 820 | 381 | 349 | 348 |
| Feature triples, of 10,660 | 1,571 | 1,485 | 1,488 |
| EMIT's features the corpus tests, of 109 | 81 | 64 | not measured |
| MFT's grid read off the corpus, of 96 cells | 51 | 43 | 43 |
| EMIT's own tests, of 147 | all (upstream's suite) | 5 run and pass | 5 run and pass |

Until this step every feature and pair number was counted on legend-engine's verdict. Counted on lite's, 36 of the 138
features have no passing test, and they fall into seven causes (section 3).

## 2. Lite's stress verdicts as rows (a)

The corpus holds 6,283 tests: 6,219 service tests, 60 mapping-suite tests and 4 function tests. (Corrected by step 1,
whose run lists them by name: this page first said 6,286, counting 20 tests in the files lite leaves out where there
are 17.)

| Verdict | DuckDB | H2 |
|---|---|---|
| right | 5,813 | 5,725 |
| refused (lite says it cannot) | 276 | 363 |
| wrong (other rows, or the database raises) | 65 | 66 |
| not judged (an assertion kind the runner lacks) | 36 | 36 |
| skipped (test data or a service form the runner lacks) | 12 | 12 |
| never run: in a file lite leaves out | 17 | 17 |
| never run: a mapping-suite or function test, no runner | 64 | 64 |

Every row that is not right is in `step0/stress-not-right-duckdb.tsv` and `step0/stress-not-right-h2.tsv`, with its
verdict, its cause and lite's own message.

**The causes, ranked** (DuckDB; H2 has the same and one more):

| Tests | Verdict | Cause |
|---|---|---|
| 171 | refused | a service whose query takes a parameter: 151 services, every one in the corpus but one |
| 87 | refused | H2 alone: a platform function H2's dialect does not write (bit operations, list functions, 12 others) |
| 64 | never run | mapping-suite and function tests: no runner |
| 54 | refused | the class-query dispatch finds no one mapping: 35 where no mapping of the test runtime binds the class (the model-to-model services, whose model chain's mapping the test runtime loses), 10 an inner-joined mapping `~filter` whose condition is true of an absent value, 6 a mapping's dynafunction lite does not have, 3 where several mappings of the runtime bind the class. (Corrected by step 1's review: this page first named all 54 by the last.) |
| 36 | not judged | an `EqualTo` assertion |
| 17 | never run | services in two of the eight files lite leaves out (model-to-model gaps, the Money measure) |
| 15 | refused | test data with a quoted CSV cell (the semi-structured documents) |
| 12 | skipped | test data for several stores (10), a multi-execution service (2) |
| 10 | refused | a graph fetch leaf that is a derived property over another class (the checked fetches) |
| 8 | refused | a property the mapping maps another way |
| 6 | refused | a StrictTime property over a column lite reads as text (first named "a StrictTime literal") |
| 12 | refused | six smaller causes |
| 65 | wrong | below |

**The wrong answers.** Of the 65 on DuckDB, 32 are on services legend-engine itself fails (the upstream findings),
so they are not differences from legend-engine until someone reads them. The other 33 are where legend-engine and the
calculator agree and lite does not: a Float's last digits (11), a value differs (8, `substring` among them), a
different number of rows (5, a `not` over a filter among them), a checked fetch's defects (4), nothing where there is
a value (3), a value where there is nothing (2). Each needs a fix or a register row; none has one today.

**Where legend-engine fails and lite is right:** of the 115 services legend-engine fails and lite runs, lite matches
the calculator on 53.

**The parameter refusal is the oldest gap, not a new one.** The gate's own dated notes say so (2026-10-28: "the 20
others take parameters, Phase 1's bucket"). Its message, "the program road does not plan this body: no class admits
the body", does not name it: finding the cause took reading 151 services. That is what a refusal id is for.

## 3. Features and pairs on lite's verdicts (b)

**Features** (`step0/coverage-duckdb.txt`, `step0/coverage-h2.txt`). The 36 of 138 no test passes in lite, by cause:

| Features | Cause |
|---|---|
| 12 | model-to-model: the eleven M2M features and the merge operation |
| 9 | semi-structured documents (seven) and the Binding transformer (two) |
| 4 | the test runner: mapping suites, several tests in a suite, several assertions, `EqualTo` |
| 4 | parameters: `[1]`, `[0..1]`, `[*]`, a milestoning date parameter |
| 3 | checked graph fetch: `exists`/`forAll` in a constraint, a Warn with a message, a nested defect path |
| 3 | joins: not-equal, a `~filter` through an OUTER join, through an INNER join |
| 1 | store substitution: a query over two stores |

H2 loses eight more: the six other constraint features, MultiGrainFilter, a function over a list.

**Pairs.** Lite passes 349 of the 381 pairs legend-engine does. Of the 32 it misses, 9 hold the Binding transformer,
7 a model-to-model mapping, 5 store substitution, 3 a local property and 3 a cross-store association. No lite-passing
test reaches the Binding transformer or store substitution at all.

**What the pair matrix leaves out.** It counts 41 constructs. 107 of the 138 features are not among them: every
query function, relation operation, model-to-model, relation-mapping, constraint, semi-structured and test-form
feature. So "381 of 820 pairs" says nothing about how those combine with a mapping feature or with each other.

## 4. EMIT and MFT against the corpus (c)

**EMIT's 109 features** (`step0/emit-features-on-the-corpus.txt`): the corpus tests 81 on legend-engine; lite is right
on 64. The 18 lite misses are the same causes as section 3 (model-to-model, semi-structured, Binding, Measure, merge,
cross-store, multi-execution). Of the 28 the corpus does not test: 12 are persistence and 3 are activators (out of
scope); 8 are later or generation (service store, flat data, the legacy tests, file and model generation, schema
sets, post-validation); 3 cannot be reached at the pin (full and right outer joins, a literal list); **2 are in reach
and missing: a class mapping's `~groupBy` in EMIT's form, and joined-table inheritance.**

**MFT's grid** (`step0/mft-grid-duckdb.txt`). MFT runs every query feature against every mapping feature. Read the
same way, the corpus fills 51 of 96 cells and lite is right in 43:

| Mapping feature | Query features with a corpus test, of 12 |
|---|---|
| any relational mapping | 12 |
| `~filter` | 9 |
| embedded | 7 |
| model-to-model | 7 (lite right in 2) |
| union | 5 |
| cross-store | 5 (lite right in 2) |
| `~distinct` | 4 |
| `~groupBy` | 2 |

`drop`, `slice` and `first` are tested over a plain mapping only. MFT's `extend`, `merge` and model-to-model
row explosion are not constructs of the pair matrix at all. **This is where MFT reaches and the corpus does not:** not
a missing feature, a missing combination, 45 cells of them.

## 5. EMIT's 114 models through lite as it is (d)

`step0/emit-through-lite-duckdb.tsv` (H2 gives the same).

- **Parse:** 114 of 114.
- **Compile, `engine` edition:** 113 as legend-engine expects (111 compile; the two `compile-failure` models are
  refused, as they must be). The one difference: `grammar-measure` (a Measure's unit is not a type in lite).
- **Tests:** the models hold 147: 136 in mapping suites, 4 legacy mapping tests, 7 service tests. Lite runs the 7
  service tests: 5 pass, 2 are skipped (multi-execution). **The other 140 have no runner.**

So EMIT is a floor lite cannot stand on yet for one reason, and it is the test runner, not the features.

## 6. The lists (e)

Six lists, no shared key: `ENGINE_SURFACE.tsv` 263 grammar constructs (scored only as present in the corpus's text:
258), `executed.py` 138, `stacking.py` 41, `ENGINE_FUNCTIONS.tsv` 262, EMIT 109, MFT's 11 mapping and 12 query
features. They were not joined: nothing in the repository maps one list's rows to another's, and joining by hand is
step 1's work (about 770 rows before duplicates fall out). Two facts a join will have to carry: only 31 of the 138
features are in the pair matrix, and the 263 grammar constructs have no executed column at all.

## 7. What step 0 says about the plan

1. **The design's test held.** The failing tests became a list of 12 causes a lane can take from, and the lost
   features and pairs are named.
2. **One cause is 44% of it.** Parameters: 171 of the 389 tests lite ran and did not get right, and 4 features.
3. **The test runner is the gate to the floor.** Mapping suites, `EqualTo`, several stores, multi-execution: 254 tests
   between the corpus and EMIT, and 4 features. It should move ahead of the generators in the landing order.
4. **The corpus is thin where MFT is dense:** query features against mapping features. The class-mapping generator
   and the wider pair matrix are aimed at the right place.
5. **33 wrong answers have no row.** Under the upstream-fidelity tenet each is a defect until fixed or ruled.

## How it was run

```
tools/cloud-distdir.sh //compatibility/test-runner:stress_tool          # Bazel, in a cloud session
bazel run //compatibility/test-runner:stress_tool -- --out <dir>/duckdb
bazel run //compatibility/test-runner:stress_tool -- --backend h2 --out <dir>/h2
python3 scripts/rows.py <dir>/duckdb '' duckdb step0/stress-not-right-duckdb.tsv
python3 -B scripts/lite_coverage.py <repo> <pass ledger> <fail ledger> <skipped ledger>
python3 -B scripts/mft_grid.py <repo> <pass ledger> <fail ledger> <skipped ledger>
```

- **EMIT's features on the corpus:** the engine's feed of the corpus (`scripts/corpus/run.py`'s `engine_feed`) through
  `bazel run //tools/engine-runner:testable -- --jvm_flag=-Xmx9g <files> --pmcd-json=<file>`, then the stress report's
  `expectations.py`, `profile.py` and `matrix.py` with lite's DuckDB pass ledger. The engine pass list given to them
  is every testable the quarantine list does not name. The report's `run.sh` no longer runs as written: it reads a
  path the gate moved from, and gives the engine a file it cannot parse.
- **EMIT through lite:** `scripts/emit_manifest.py <legend-engine checkout> <out.tsv>` lists each model's Pure files
  with its dependencies'. `scripts/EmitProbe.java.txt` is the probe: put beside `StressTool.java`, given a binary
  target, run with the manifest, then removed. It parses, builds, compiles in the `engine` edition and runs each
  service's suites with `ServiceTestRunner`.
- **Counting rules.** A service counts for lite when every one of its tests passed. A feature or pair counts when a
  counting service reaches it (`executed.py`'s and `stacking.py`'s own rules, with lite's set in place of the
  quarantine's). The mapping-suite feature is counted as lost in lite by hand: the script credits it from the service
  that mirrors it.
