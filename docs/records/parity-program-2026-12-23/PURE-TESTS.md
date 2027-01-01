# legend-engine's other Pure tests on lite, as rows (from 2026-12-24)

The design: `docs/designs/2026-12-23-parity-program.md`, step 6. The relational corpus (`spec/`) runs legend-engine's
relational tests. These are four families it does not run. They are a floor lite must pass, never the measure.

    bazel run //scripts/corpus:pure_tests                      # the counts and the work list
    bazel run //scripts/corpus:pure_tests -- --cause <words>   # one cause's tests
    bazel run //scripts/corpus:update_pure_tests               # run them and write the rows again

- **The rows** are `scripts/corpus/parity/pure-rows.tsv`: one line a test, with lite's verdict on DuckDB and its cause.
  `//scripts/corpus:parity_test` holds a pull request to them. A test lite does not pass is a row, never a red test.
- **The run** (`PureFamilies`, about 15 seconds) uses the corpus's door, database and judge.
- **What legend-engine does** is upstream's word: its own build runs these tests and they pass, the semi-structured ones
  on DuckDB with none skipped, the mapping feature ones on H2. This lane does not run legend-engine. Tests upstream marks `ToFix` or `ExcludeAlloy` have
  no row.

## The families

- **Semi-structured:** the 156 `<<paramTest.Test>>` functions of `relational/tests/semistructured`. Each hands literals
  to one helper, which compiles a model file by reflection, runs one of its functions over CSV data and compares the CSV
  with its rows sorted. Lite has no reflection, so `SemiStructuredTests` reads the literals and writes the same question
  as a relational test. One spelling is adjusted in the expected text: a whole second is `01:00:00.0` in legend-engine's
  plan CSV and `01:00:00` in a relational test's.
- **Mapping feature** (MFT, the design's step 5): legend-engine's grid of a mapping's kind against a query. Over a
  relational store (`relational/tests/mft`): simple, embedded, extended, filtered, distinct, grouped, union, cross-store
  and model chain. Model to model, over JSON (`store/m2m/tests/mft`): simple, filtered, union, merged and exploded. Each has
  the same 25 queries (`core/pure/test/mft/collectionTests.pure`). `MappingFeatureTests` reads the collections' literals
  and writes each pair as a relational test.
  - 383 have an answer to match, 329 of them relational. For the other 157 upstream states none: legend-engine refuses the
    query (`refused`), or its own tests leave it out as a defect of its own (`left out`). They are out of the counts.
  - Lite answers 45 of the 148 legend-engine refuses: `extra`, the design's name for them. 36 are a table asked of a
    model-to-model mapping, 9 a graph over a `~distinct` set. The design wants a register row for each kind; none is
    written yet.
  - Written otherwise than upstream, for the question to reach lite: a graph's `serialize` before the `from`, where
    upstream has it after and lite refuses it ("object-space operation TypedGraphFetch is not supported yet"); a setup
    file's blank line as the line of dashes lite's reader ends a table at; an empty cell for `TDSNull`.
- **Model-to-model:** `core/store/m2m/tests`. Two of the tests' words are written as the relational tests write them:
  the list of legend-engine's extensions, which lite reads nowhere, and `assert(jsonEquivalent(a->parseJSON(),
  b->parseJSON()))`, which is `assertJsonStringsEqual(a, b)`. As written, lite knows neither, and every test would show
  that alone.
- **Graph fetch:** `core/pure/graphFetch/tests`.

## Not in the counts, though their rows are there

- **Tests of legend-engine's own functions** over a graph fetch tree and its router (`calculateSourceTree`,
  `propertyTreeToGraphFetchTree`, `routeFunction`): they run no query, and the program leaves the router's internals out.
  They are all but two of the graph fetch family.
- **XML** (`modelToModel::test::xmlStore`), a later family.

## The mapping feature tests' wrong answers

- **legend-engine's graph fetch passes over `first()`** (7). `Person.all()->first()->graphFetch(...)` answers every
  person there (run: `project` after it too), where Pure's is the first alone, as lite answers. A difference for the owner.
- **legend-engine's model-to-model fetch passes over `drop()`, `slice()`, `take()` and `sortBy()`** (5). Run
  2026-12-24, a service of each over JSON: every object, in the source's order. Lite answers as Pure does. Differences for
  the owner too.
- **An expected text that ignores the mapping's `~filter`** (1). The mapping keeps John alone and the query asks for Joe;
  the text says Joe. legend-engine run on the same mapping and query as a service answers nothing, as lite does (run
  2026-12-24, ten pairs of filters: both always apply). No difference.
- **Which rows a cut keeps where nothing orders them** (2): `slice` and `take` over a `~distinct` set. Neither is wrong.

**Not built: a cross-store association between two unions** (6, refused). The mapping links the second set's people to the
second set's firms, but by upstream's expected text (not run) they have no firm. Following the mapping would match none.

## What to know before taking a cause

- **A cause is what stops a test first.** Another may wait behind it.
- **Two files did not parse** until 2026-12-24, `simpleObject.pure` and `testOnSourceRoot.pure`, and 54 tests waited on
  them. In legend-pure a class mapping ends at the first line with no comma after it, and nothing reads the rest; the
  grammar lite reads upstream's Pure files with now does the same. The product's grammars still refuse both spellings,
  as legend-engine's does.
- **One more relational `paramTest.Test`**, the write test `testNonRelationalToRelational`, has no row yet.
- **No `wrong` row names a register row yet,** and nothing fails a pull request for it, though the design's part 6 asks
  for both. It is so for the stress rows too (`STEP-1.md`).
- **The design's table counts these families otherwise:** 267 and 123, by package and with the marked tests. The rows are
  by folder. Some of the graph fetch package's tests are in the relational tree, where the corpus runs them already.
