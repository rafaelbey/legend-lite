# Step 1: a row for every stress test, and the features counted on lite's answers (2026-12-23)

The design: `docs/designs/2026-12-23-parity-program.md`, signed off by the user on 2026-12-23 for DuckDB only.

## What landed

- **The run lists what it never starts.** `StressSuites` writes a fourth ledger beside pass, fail and skipped: the
  mappings' and functions' own tests, and the tests of the files lite leaves out, each parsed alone. Every test of the
  corpus now has a verdict: 6,283 tests over 6,172 testables, the same testables legend-engine's run lists.
- **The run is a build action** (`//compatibility/test-runner:stress_verdicts`), as PCT's engine lane is, so its
  ledgers are an output other targets read.
- **`scripts/corpus/parity.py` joins them** into two pinned files under `scripts/corpus/parity/`:
  - `stress-rows.tsv`, one line a test: legend-engine's verdict (the quarantine's finding, or `same`), lite's verdict
    on DuckDB (`same`, `refused`, `wrong`), its cause, and the pair matrix's constructs the test reaches.
  - `features.tsv`, one line a feature (`executed.py`'s 138 and `stacking.py`'s 10 query shapes that are not among
    them): whether a test that passes on legend-engine reaches it, whether one lite also gets right does, and the
    causes that block it.
- **The gate is the diff** (`//scripts/corpus:parity_test`, in the `stress` lane): a pull request that moves a row
  fails until the files are written again (`bazel run //scripts/corpus:update_parity`), so the row is in its diff.
  A row that leaves `same` is a test whose answer moved: the user's call.
- **`MIN_PASS` is gone on DuckDB.** `StressServiceSuitesTest` is deleted; its dated notes are kept in
  `MIN_PASS-history.md`. H2 keeps its floor.
- **No count is committed.** `bazel run //scripts/corpus:parity` counts the scoreboard and the work list from the
  rows; `-- --cause <words>` and `-- --feature <id>` list the rows of one.

## What the rows say (DuckDB)

    features in scope 148: right in lite 112, refused 31, wrong 5, no test 0; pairs right in lite 349 of 381
    tests 6283: same 5813, refused 405, wrong 65

The work list, largest first: a service whose query takes a parameter (171 tests, 4 features); a mapping's tests
(60, 1); a value differs (47, 5); an assertion kind the runner does not judge (36, 3); no mapping of the test runtime binds
the class (35, 8: the model-to-model services); a file lite leaves out (17, 4); test data with a quoted CSV cell (15, 6).

Two runs of the corpus on DuckDB gave the same three ledgers byte for byte, messages included.

## Where it is short of the design, and why

- **The catalog is the two lists that already attribute tests to features** (`executed.py`, `stacking.py`). The
  grammar's 263 constructs (`ENGINE_SURFACE.tsv`), the 262 functions (`ENGINE_FUNCTIONS.tsv`) and the scope table's
  rows with no test yet (Java classes, the later families) join it when their attribution does: a row of the catalog
  with no way to say which tests reach it would be a name, not a measure.
- **A row's features are the pair matrix's 41 constructs.** `executed.py` attributes by service, not by test, and
  107 of its features are outside the matrix (step 0). Widening the matrix is step 4.
- **The cause is read from lite's message** by a table of patterns in `parity.py`, until a refusal carries its
  feature's id (step 3). A message no pattern takes is refused under its own first words, so a new refusal never
  hides in an old cause.
- **`executed.py`'s and `stacking.py`'s own gates still count on legend-engine's verdicts.** Lite's side is
  `features.tsv`, pinned, which `parity.py` computes by running their reports with the tests lite does not answer
  the same taken out.
- **The design's other failing conditions are not built.** Its part 6 also fails a pull request when a `wrong` row
  names no register row, when the refused rows grow, and when a feature in scope has no test. Today the gate is the
  diff alone: any move passes once the files are written again and committed, so a reviewer reads the moved rows.
  33 rows are `wrong` where legend-engine is `same`, and none names a register row yet.
- **Step 0 named two causes wrongly,** and this step's first rows repeated them; the review caught it. Of the 54
  tests under "several mappings of the runtime bind the class", 3 are that: 35 are no mapping of the test runtime
  binding the class (the model-to-model services), 10 an inner-joined mapping `~filter` whose condition is true of an absent value, 6 a mapping's
  dynafunction lite does not have. "A StrictTime literal" is a StrictTime property over a column lite reads as
  text. A class the mapping could not be read for now takes its cause from the reason lite gives. `STEP-0.md` is
  corrected.
- **Step 0 said 6,286 tests.** The run lists 6,283: 17 tests in the files lite leaves out, not 20. `STEP-0.md` is
  corrected.
