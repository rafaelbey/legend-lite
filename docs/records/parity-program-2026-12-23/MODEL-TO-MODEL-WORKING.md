# Model to model: how to work on it (2026-12-27)

For the session that takes up `MODEL-TO-MODEL-PLAN.md`. `AGENTS.md` holds; `LANES.md` has the set-up of a cloud session and what to run before a push.

## The quick loop

Questions first, Bazel last. `model-to-model/ask/ask.sh` asks lite a file of questions in about 4 seconds:

    bazel build --jobs=3 //core:core_tests_integration       # once; again after a merge of main
    A=docs/records/parity-program-2026-12-23/model-to-model/ask/ask.sh
    bash $A build before;  <edit>;  bash $A build after       # under a minute each; builds stay side by side in /tmp/ask-lite
    bash $A after questions.q > after.txt                     # `h2` or `sqlite` as a third word: that database

A question file is written as core's worked answers are, with no answers (`core/src/test/resources/worked-answers/*.txt`; `model-to-model/step-2c/col.q`).
Any worked-answers file can be asked as it is. Pitfalls: model names have no underscore; every table named in a `@@seed` line needs a row; a model
with no `###Relational` has no `@@seed`; a line of a `[0..1]` property that ends in a filter or a map needs `->first()`.

| Ask | How |
|---|---|
| legend-engine | `bazel run --jobs=2 //tools/engine-runner:testable -- <file.pure> --testable=demo::S --report=<f> --dump=<dir>` (`step-3/questions.py` writes such a file) |
| Pure itself | `bazel run //tools/reference:pure_ask -- <file.pure>` |
| legend-engine's own tests of lite | `bazel build //spec:model_to_model_verdicts`, then `python3 model-to-model/legend-engine-tests.py <the tsv>`: each failure by step |

## The measures

| What | How | Today |
|---|---|---|
| Features | `python3 features.py <dir>`, `ask.sh <build> <dir>/features.q > a.txt` (`T=280` before it), `python3 features-judge.py <dir>/features.json a.txt` | 86 and 86 of 94 |
| Nested JSON | `bazel run //compatibility/test-runner:stress_tool -- --only NJ_ --out <dir>` | 232 of 242 |
| Legend-engine's own | above | 44 of 231 |
| **Nothing lost:** copied services | `python3 twins.py . <file> [twice\|union]`, then `stress_tool -- --data <file> --only TW_ --out <dir>` (minutes; 14 MB, not for the repository) | union: 5,640 of 5,713; the 464 graph fetches: 457 in each of the three |
| **Nothing lost:** the matrix | `stress_tool -- --only MX --out <dir>` | 345 of 359 |
| Worked answers | `//core:core_tests_integration` with `WorkedAnswersTest`, on DuckDB, H2, SQLite | 3,496 |

CI runs neither the copied services nor legend-engine's own model to model tests: run both before a push that changes the planner. After a change to how something is written in SQL,
run that database's whole lanes and the size pins (`//core:lean_sql_baseline_test`, `//spec:lean_sql_corpus_*`, `pricing/sizes.tsv`) before the push.

## The code

All in `core/src/main/java/com/legend/resolver/`, but for the last three.

| Class | What it does |
|---|---|
| `SourceQueries` | writes a query over a class mapped in Pure as the query over its source. A value is `Plain` or `Mapped` (objects seen through a set). `NotHere`: falls to the old composition; `Cannot`: refused by name |
| `SourceTrees` | the same for a fetch's tree: a node is the source's own node under the class's key, or one that holds its line's value |
| `ListsTogether` | a merged class at a query's root: each set answers, the rows are put together |
| `ClassSources` | the rows and bindings of a class: `get(mapping, class, set, context)`; a Pure set is a `PureSet`; `composeModelToModel` is the old way |
| `SourceRows` | what the rows a line leads to hold, asked before a property is said to be missing |
| `JsonSourceFrame` | a JSON document as rows: a record is a row; an object or a list of them is a step (`TypedNavigate`) to rows of its own, keyed by the record and the place |
| `RowReads` | a row's bindings, and what is read in place of the record it holds: names `$held:<path>`, `$row:<column>`, `$none:<type>` |
| `Questions`, `QuestionPlanner` | a question about other objects (`size`, `exists`, a sum) as a query of its own |
| `GraphEmission`, `GraphValues` | the one builder of a fetch's nodes; values worked out of a row |
| `CheckedObject`, `ConstraintReads` (`compiler/spec`) | a checked fetch's rules, and what they read |
| `lowering/VariantShapes`, `ListEncodings`, `CollectionLanes` | JSON values in SQL: one object or a list of one, toOne(), lists |
| `lowering/CheckedEnvelope`, `Lowerer.serializeGraph` | writes `defects` and `value` |

- **Rows or in place:** what a mapping's line reads by a plain path of a document's record is read in place, as one value; objects are rows; a path the query writes has a row for each object.
- **Who orders a document's rows:** `FlattenOps.byDeclarationOrder`, by the columns `JsonSourceFrame.places` names.
- **H2** has no list read out of a JSON document yet, and no way to name a value inside an expression. **SQLite** copies a shared relation into each of its readers unless it is written
  `AS MATERIALIZED` (`SQLite.cteAs`).
- **The browser build** (`//wasm:planner`, `//wasm:engine_planner`) breaks on a string constant that holds `\u0001` or `\u0002`.

## What went wrong before, so that it does not again

- **Rabbit holes.** Once a finish line was met, new kinds of questions kept being invented. Fixed list, one review, one round of fixes, merge; the rest on `FOLLOW-UPS.md`.
- **Compare with `main`, every recorded file,** and list what is NEWLY ANSWERED too: a refusal that becomes a wrong answer is worse than a refusal.
- **A new way to write SQL:** measure its size at growing depth, for values, lists and `toOne()` paths, on every database, with values and objects missing. (#727's second review found a list whose SQL doubled at
  each object.)
- **Two readers of one thing need one rule.** (#727's first review: an object written as a list of one, read right as a row and wrong in place.)
- **Look for the planner's own home for a thing before writing a new one;** a guard that names one spelling is a hole; a `null` that means two things is a fallback.
- **Ask legend-engine and Pure before writing a rule** taken from one expected answer or from reading code.
- **Say only what was measured,** and on which database.
- Recorded lists move with a change: `//:update_generated`, `//scripts/corpus:update_parity`, `//parser-equivalence:update_ratchets`, the floors `core/src/test/resources/lanes/{h2,sqlite}.txt` (a query is named by its place, so new
  worked answers go at the end of the last file).

## Branches that must not be deleted

| Branch | What |
|---|---|
| `claude/parity-corpus-growth` (`ab1b68471c`) | the prototypes of steps 3 to 5 (commits in the plan), all of 4 and 5 together (`0d7708bb55`), 49 written tests, and `docs/records/parity-program-2026-12-23/climb/pure-extras-findings.md`, `step-5-tests-and-rows.md`, `union-findings.md`, `pure-extras-probes/` |
| `claude/parity-model-to-model` (`5b811b12b6`) | the first whole draft (#604) |
| `claude/parity-chains-and-unions` (#603), `claude/parity-union-direct-join`, `claude/parity-gathered-lists` | parked, not model to model: `FOLLOW-UPS.md`, section 6 |

## Everything else that session had

An archive of 1,160 files, out of the tree and in the history:

    git show 56a83c824d1ae733e9a30816d8d11e99c6a5cf8c:docs/records/parity-program-2026-12-23/model-to-model/scratch-2026-12-27.tar.xz | tar xJ -C <an empty folder>

| In it | What |
|---|---|
| `m2m/*.q`, `step2*/*.q`, `*.json` | the question files, the 5,100 random ones (`fz*`) and the computed properties' (`zz133` to `zz137`) among them, some with their right answers beside them |
| `climb/probe-*/` | 76 things asked of legend-engine: the file, the names, its answers. `pure/*.pure`: asked of Pure |
| `step2*/*.py` | what wrote and judged the questions; paths in them are the old session's |
| `handover/trials/` | trial changes that were never pushed: `unpushed-commits.bundle` (`git fetch <it> 'refs/heads/*:refs/heads/old/*'`) and four diffs. Older drafts of what has landed since; nothing in the plan needs them |
