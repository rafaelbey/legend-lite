# EMIT on lite: legend-engine's engine model integration tests as rows (from 2026-12-24)

The design: `docs/designs/2026-12-23-parity-program.md`, part 5. EMIT is a floor lite must pass, never the measure, so
its tests are counted apart from the stress corpus's.

    bazel run //scripts/corpus:parity               # the floor's causes, after the corpus's
    bazel run //scripts/corpus:parity -- --emit     # each cause's tests
    bazel run //scripts/corpus:update_parity        # run both and write the rows again

- **The rows** are `scripts/corpus/parity/emit-rows.tsv`: one line for each model's compile and one for each test, with
  lite's verdict on DuckDB, its cause (the corpus's own table of causes, `parity.py`) and the features the model's
  authors tag it with. `//scripts/corpus:parity_test` holds a pull request to them. A test lite does not pass is a row,
  never a red test.
- **The models** are the 114 at the pin (`scripts/corpus/emit_models.py`), their files resolved as `EMITModelLoader`
  does. A model's tests are its own files'; a dependency's are run by the model that owns them, as EMIT runs them.
- **The run** (`//compatibility/test-runner:emit_verdicts`, `EmitTool`) compiles each model in the `engine` edition and
  runs its services', mappings' and functions' suites with the runner the corpus uses. It takes a few seconds.
- **Written to fail:** two models named `compile-failure`, and one test of `m2m-mixed`. Lite is right when it fails
  them so: refuses the model, answers something else.
- **What legend-engine does** is upstream's word: its own build runs these models and they pass. This lane does not run
  legend-engine.
- **Not in the counts:** persistence's 10 tests, out of the program's scope. Their rows are there.
- **`legend-engine-emit/clash-test`** (`diamond-clash-test` in its yaml) is a test of EMIT's own file loader, which
  refuses it before anything compiles. Its row says `not run` for legend-engine, and it is not counted.
