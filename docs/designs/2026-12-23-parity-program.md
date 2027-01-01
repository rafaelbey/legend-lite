# The parity program: the stress corpus is the measure, and the differences decide the work (2026-12-23)

**Signed off:** the user, 2026-12-23: "Yes signed off, focus on duckdb only, h2 can come later if we want". So the
rows, the gates and the work list are DuckDB's; H2 keeps its own floor (`StressServiceSuitesH2Test.MIN_PASS`) until
its column is wanted.

**In one line:** the stress corpus is the measure of parity: every feature legend-engine can express, stacked in
combinations, its answers from its own calculator. Make it complete, give every test a row (the features it reaches,
legend-engine's answer, lite's verdict and its cause), fail a pull request on the rows, and let the rows grouped by
cause be the work list. Upstream's own suites are a floor lite must also pass, never the measure. The numbers are in
`docs/records/parity-program-2026-12-23/README.md`.

## The problem

Nothing answers "which legend-engine features does lite's `engine` edition match, and what is next" from one place.

- **Upstream's tests cannot be the measure.** Where features meet is legend-engine's own blind spot, which is why the
  stress corpus exists (the user, 2026-12-23: "stress test was supposed to be emit on steroids adding every feature we
  could find and stacking them in combinations"). EMIT's 114 models show it: 34 of its 67 mapping, store, milestoning
  and grammar features appear in exactly one model, no model stacks more than six, 82 stack two or fewer. The corpus
  stacks up to 15 in one test, and legend-engine fails 116 of its tests, about 40 findings (`UPSTREAM_FINDINGS.md`).
- **The corpus gates a count.** 6,202 tests: 5,813 right, 57 wrong, 284 refused, 36 not judged, 12 skipped. The floor
  is 5,614, about 200 below what passes, and no committed file names a failing test or why it fails.
- **Its coverage gates never read lite's verdict.** 138 of 138 features and 46% of pairs (15% of triples) count what
  legend-engine passes. The pair matrix holds 41 constructs, not the 138 features.
- **It does not yet cross how a class is mapped:** several mappings of one class, one that extends another, one in an
  included mapping. In a hand sample, of 50 such queries legend-engine answers, lite gets 11 wrong and refuses 22.
- **Seven feature lists do not join:** `ENGINE_SURFACE.tsv`'s 263, `ENGINE_FUNCTIONS.tsv`'s 262, `executed.py`'s 138,
  `stacking.py`'s 41, the dynafunctions' 232, EMIT's 109, the parked grid's 50.
- **Lite does not stand on upstream's floor either.** It runs neither EMIT nor MFT (416 expected results), and its
  runner runs only service suites asserting `EqualToJson`: mapping and function suites have no runner, so the 60
  mapping suites the corpus already generates never run.
- **A refusal does not say which feature it refuses:** about 634 `NotImplementedException` sites, words only. So 284
  refusals cannot be grouped, and nobody can say which fix turns the most tests.

## The rulings it rests on

The stress plan's rule 1 (answers come from the calculator, checked on legend-engine, never copied from an engine).
The upstream-fidelity tenet (a difference is a register row the user ruled; here a `wrong` row must name one). Check
what is asked (lite's gaps fail no compile and are refused at the first query that reaches them; part 3 gives that
refusal a name). The reference-checkout tenet. Guard pins move with a dated note. It changes no ruling. It replaces the
parked `2026-12-22-parity-grid.md` (`claude/parity-plan`, never signed off): its grid becomes a generator of the
corpus, its five lanes stay.

## The approach

1. **The catalog.** One generated file, a row a feature: its id, its family, its scope. The list is what legend-engine
   can express and run, read from its grammar, its registries and its test forms: the lists the corpus already keeps,
   joined under one id. It is never what upstream happens to test. EMIT's and MFT's tags are checked against it: a tag
   the list lacks is a hole in the list.
2. **A row for every test.** One committed line a test: the features it reaches, legend-engine's answer, and lite's
   verdict on DuckDB and on H2, one of *same*, *refused*, *wrong*, *extra*, with its cause. Written by the run. No
   count is committed anywhere: counts are computed from the rows (a committed count is what made `ratchets.tsv`
   conflict in 79 commits in a week). It replaces `MIN_PASS`; `executed.py` and `stacking.py` read it, so a feature
   or a pair counts only when lite is right on it.
3. **A refusal names its feature.** `NotImplementedException` takes a catalog id, the sites the corpus reaches first,
   under a count of sites without one that only shrinks. The refused rows then group themselves.
4. **The corpus grows where it is thin,** each as a generator under its own rules (the calculator's answers,
   legend-engine the second judge): how a class is mapped (the grid's axes: 118 models cover every pair, 948 every
   triple); the pair matrix widened from 41 constructs to every feature; mapping and function suites; more
   model-to-model. The parked page recorded legend-engine's answer for each grid model. This page does not: where
   features meet, legend-engine's answer is the least tested thing there is, and recording it would copy its blind spot
   into our expectations (the user, 2026-12-23: "Yes to calculator").
5. **The floor.** What upstream passes, lite passes:

   | Floor | Size | Today | What it needs |
   |---|---|---|---|
   | The test runner: a project's own mapping and function suites, every assertion kind | about 130 suites waiting | service suites, `EqualToJson` | a product feature, with its own design |
   | EMIT models | 114, 75 with suites | not run | the runner |
   | MFT | 416 expected results | walled | a lite adapter, as PCT has |
   | Older Pure tests | 2,613 run, relational only | 277 fail, by name only | semi-structured (157, in the tree, never discovered), then model-to-model (267), graph fetch (123) |

   Anything the floor reaches that the corpus does not becomes a generator of the corpus. PCT and the compile-parity
   census join the catalog as they are.
6. **The loop.** A pull request fails when a *same* row is no longer the same, a *wrong* or *extra* row names no
   register row, the *refused* rows grow, or a feature in scope has no test. The nightly asks legend-engine again and
   fails if its verdict moved. A bump of the pin brings new grammar, functions and upstream tests as catalog rows with
   no test. The work list is the refused and wrong rows grouped by cause, most tests first; a lane is one cause family
   and one session. Every report leads with: features in scope N: right in lite S, refused R, wrong W, no test T; pairs
   right in lite P of Q; the floor F of G.

**Scope, ruled by the user, 2026-12-23** ("Looks mostly correct", with two changes: "I actually do want java pojo
generation as an \"in\"", "GraphQL can also be a later, not never"; "Everything else looks good"):

| Scope | Families |
|---|---|
| in | the model and its grammar; relational mappings and stores, semi-structured included; relation-function mappings; model-to-model; milestoning; TDS, relation and graph-fetch queries; platform functions; services with parameters; a project's own tests; legend-engine's compile checks; cross-store associations; Java classes generated from a class model, for a person's own Java project |
| later | JSON binding (model-to-model tests feed on it), then flat data and XML; the service store; lineage; data quality; GraphQL; the legacy test forms |
| never | legend-engine's SQL text and plan text (lite's are its own); other databases' text tests (lite's PCT lanes cover each database); the router's internals; the platform's own Java (the plan's platform binding, the protocol's classes) and other code generators; change tokens; persistence; function activators |

Java classes from a class model is upstream's `meta::external::language::java::generation::featureBased` (fields,
accessors, constructors, `equals` and `hashCode`, `toString`), not the Java the platform writes for itself. Lite has no
such generator, so it is a feature to build, with its own design. Its floor is upstream's 8 tests and their expected
sources; its measure is the corpus's 2,330 classes, each generated class compiled and its shape checked.

## What it will not do

Take an expected answer from an engine. Treat EMIT or MFT as complete. Run legend-engine on a pull request. Imitate
SQL or plan text. Score a percentage of 263: the tables are per family, the missing rows named. Touch legend-pure's
edition or speed.

## The proof

Step 0 measured before anything was built (2026-12-23, no product code;
`docs/records/parity-program-2026-12-23/STEP-0.md`). The design's test was that the failing tests become a list a lane
can take from, and that the features and pairs lite gets wrong or never meets are named. Both held:

- **Tests:** of the corpus's 6,283, lite is right on 5,813 on DuckDB and 5,725 on H2. The rest fall into 12 causes.
  One is 171 tests: a service whose query takes a parameter, every such service in the corpus but one.
- **Features, counted on lite's verdicts for the first time:** 102 of 138 on DuckDB, 94 on H2, against legend-engine's
  138. Pairs: 349 of legend-engine's 381. The 36 lost features have seven causes.
- **The pair matrix counts 41 constructs;** 107 of the 138 features are outside it.
- **MFT's grid read off the corpus** (a mapping feature against a query feature): 51 of 96 cells have a test, 43 right
  in lite. That is where upstream's suites reach and the corpus does not: combinations, not features.
- **EMIT:** lite parses all 114 models and compiles 113 as legend-engine expects (the one difference is a Measure).
  Of their 147 tests lite runs 7; the other 140 are mapping tests, which lite has no runner for.
- **33 wrong answers** where legend-engine and the calculator agree have no register row.

## Tier and landing

Tier 2 (guards, CI, `core/`'s exception type). One pull request a step: 1 the catalog, the stress rows and the
coverage gates on lite's verdicts, replacing `MIN_PASS`; 2 the runner's suites and the EMIT lane (moved up by step 0:
254 tests wait on the runner alone); 3 refusal ids; 4 the class-mapping generator, then the wider pair matrix, MFT's
grid first; 5 the MFT adapter; 6 Pure-test families. Steps 2 and 4 touch different code and run side by side. The
feature lanes start after step 1 and run beside the rest, each with its own design where it needs one. Step 0 names
the first: service parameters, model-to-model, semi-structured documents, the 33 wrong answers.

## Amended 2026-12-24: a Lakehouse refusal names a part of the Lakehouse

**Signed off:** the user, 2026-12-24: "7 yes", to the lead session's question whether the Lakehouse's refusals may name
Lakehouse features instead of raising this program's count by a dated note each time.

What changes from part 3 above ("A refusal names its feature"): the count of refusals that name no feature stays
shrink-only, and a refusal names a feature in one of two ways. One the corpus can reach names its id of the catalog,
as before (`error.CatalogFeature`). One for what the Lakehouse program has not built yet
(`docs/designs/2026-12-22-lakehouse-end-to-end.md`) names a part of the Lakehouse (`error.LakehouseFeature`), coarse,
one for a step or a sub-step of that page and never one a refusal: reads, history loads, reading the past, file
settings, views and functions, materialized views.

What does not change: the catalog, its rows and the refused rows' grouping. No test of legend-engine's reaches the
Lakehouse, so a Lakehouse part is no catalog id, `scripts/corpus/parity/features.tsv` does not list one, and nothing
of the corpus reads the second list (`//scripts/corpus:refusals_test` reads `CatalogFeature` alone). What a command or
a model was wrongly asked stays an error of its own kind and is no refusal; no refusal changes its kind or its words
to leave the count.

The four refusals on `main` that are the Lakehouse's name their part with this amendment (a read of an access point
in a mapping's or a class's code; the two of a read as of a batch; the rows a batch brings to a materialized view),
and the count's pin comes down by those four.
