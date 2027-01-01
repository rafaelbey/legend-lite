# The gates: what must be green, and how to read a result

## The gates' log: one file an entry, `docs/gates/log/` (since 2026-12-09)

This file holds the standing rules alone. Each record of a landing -- what ran, what passed, what moved -- is a file of
its own, `docs/gates/log/<date>-<slug>.md`: the date the entry is about, then a few words of its title. Two changes
never write to the same file, so two branches' entries never conflict (the user, 2026-12-09, on what makes concurrent
contributions painful: "gates.md and semantic register could clash all the time"). The folder sorted by name is the
log in date order (to the day: one date's entries sort by their titles); there is no index to keep.

- **A new entry** is a new file there, named the same way, its first line the entry's title as a `#` heading.
- **A citation from before the split** ("GATES.md, 2026-11-07", "GATES 2026-11-12 the B close") names an entry by its
  date and title: it is the file of that date whose name is that title's words. The 580 entries were moved whole, word
  for word, by a script; nothing was edited.
- The Maven-era sections below stay as they were written: history, not instructions.


## THE GATES UNDER BAZEL (since 2026-09-22) — read this first

Every gate is a test target, and every CI lane is a suite of them in `gates/BUILD.bazel` (since 2026-10-07, the build
rebuild's first landing; the lane set and why: "The CI lanes and why", below). CI runs
`bazel test //gates:<lane>` per lane, in parallel, on Linux (macOS, Windows and Linux arm64 by the label
`run-platforms`, and every night), and builds the product in its own job (`.github/workflows/gate.yml`,
`gates-run.yml`). Linux x86-64 runs every lane (`//gates:lanes`); macOS, Windows and Linux arm64 run the lanes of
`//gates:lanes_every_platform`, every lane but `servers`, `pct_more`, `corpora`, `browser` and `deephaven` (since
2026-12-11, CI where Bazel judges, PR 5: a suite says what a platform's CI runs, a test's `target_compatible_with`
only where it cannot run; `tools/ci/platform_suites.bzl` maps each platform to its suite; `deephaven` since
2026-12-18, phase 2's unit 5). The gate numbers are unchanged, so the log below
still reads — but **everything under this section is the Maven-era log**: its commands (`mvn`, `tools/allgates.sh`,
`-Dx.generate=1`) no longer exist.

**Before pushing to `main`: `bazel test --lockfile_mode=error //gates:local`** (`gates/BUILD.bazel`): a suite of the
light lanes (`core`, `checks`, the warehouse's JVM tests, `datacube`, `ui`, `browser`, `sdlc`). The heavy lanes (the
corpus, PCT, the stress corpus, parser equivalence, Channel B, the native image's tests, and since 2026-12-10 the server
databases, PCT's other lanes and the corpora) run in CI only; `//gates:heavy` holds what a PR does not run by default:
the by-hand tests, the night's measurements and scale tests, the cloud databases and the known reds. Every other test
is in a lane, which every PR runs, but Bazel would still skip a lane test incompatible with Linux x86-64, as it skipped
`//tools/guards:classpath_test` everywhere until it ran again (2026-12-11). The landing rule is `AGENTS.md`'s "Landing a
change".

| Lane (`//gates:<lane>`) | Gates | Members | What it holds |
|---|---|---|---|
| `product` (a `bazel build`, not a suite) | 2 | `//:java //:web //:wasm //:native //:sites //datacube:app`; then `bazel build --nobuild --config=bazel10 //...`; then A25; then the lane guard | the product compiles and nothing else (`//tools/guards:compile_only_test` holds the four compile targets to compiles and file plumbing); NullAway is a compile error; the jar pools are one version each by construction; everything still analyzes under Bazel 10's incompatible flags (G14, since 2026-10-04); every test of the repository is in some lane or in `heavy` (`bazel query 'tests(//...) except tests(//gates:lanes) except tests(//gates:heavy)'` is empty), and `heavy` is exactly its groups (`//tools/ci:heavy_groups_test`): every test but the by-hand ones, the night's measurements and scale tests, the cloud databases and the known reds is in a lane, which every PR runs (since 2026-12-10, the plan "CI where Bazel judges", PR 5), but for a lane test Bazel would skip as incompatible with Linux x86-64 (as it skipped `//tools/guards:classpath_test` on every platform until it ran again, 2026-12-11). Until 2026-10-07 this lane was `bazel build //...`, which also computed the six corpus passes and the 2 GB `//pct:ratchets` |
| `core` | 1, 3 | `//core:core_tests`, `//core:duckdb_load_test`, `//core:section_grammar_registry_test`, `//core:corpus_differential_test`, `//core:planner_on_java_base_test`, `//core:postgres_arm_test`, `//spec:spec_tests`, `//json:tests`, `//pure-protocol:twins_test`, `//tools/engine-runner:smoke_test` | the compiler suite (NullAway runs on every compile); with `//core:corpus_differential_test`, legend-lite's SQL over the stress seed against the corpus oracle (wired 2026-10-05, P3-18); spec parity: generators, census, manifest; the JSON and protocol libraries; the engine-runner binaries through their launchers (P3-26); the server's Postgres arm, one query against the embedded Postgres 16 |
| `checks` | — | `//:generated`, `//projects:tests`, `//tools/deps:all`, the five `//tools/guards:*_test` (`workflows_test` in `browser` since 2026-12-11), `//tools/junit:pins_test`, `//tools/junit:runner_test`, `//tools/java_run:pins_test`, `//tools/python:lock_matches_pyproject`, `//tools/python:uv_lock_check`, `//tools/format:format_test`, `//python:ruff_test`, `//python:ty_test`, `//tools/browser:revision_test`, `//tools/browser:proxy_args_test`, `//tools/bump:bump_test`, `//tools/js:lock_matches_package_json_test`, the five `//scripts/corpus:*_gate`, `//core:guardrails`, `//core:census`, `//pct:pct_discipline` | the guards (since 2026-10-04, Bazel workplan Phase 6): every file inventoried and in some package's `all_files`, every jar pool locked and strict, no Markdown test input, no classpath with one Maven coordinate at two versions; the build targets perform only compiles and file plumbing, and the guard's fixture tier proves it still catches a genrule, a java_run, one calling itself Javac, and a validation (since 2026-10-06); the workflows linted by the pinned actionlint (since 2026-10-07; it ran by `curl` before; the `browser` lane's since 2026-12-11); Bump's rewrites against the real pins; every pnpm lock equal to its package.json; the pinned Chromium equal to every locked Playwright's revision (since 2026-10-04, P1-14); the proxy a test's environment names given to Chromium as its own flags (since 2026-10-25, the timeseries review's G6); the Python lock (uv's `uv.lock` since 2026-12-14, #133) holding every pin of `pyproject.toml` with hashes (offline; since 2026-10-04, P1-07), and holding the resolution `uv lock` writes from it now (uv's own `uv lock --check --offline`, the pinned uv on the hermetic Python; since 2026-12-14, #133, in place of pip-compile's network re-resolution); legend-lite's Python package formatted by Ruff, clean under Ruff's default rules and under ty (since 2026-12-14, #133; Ruff and ty on Linux and macOS, the format check on every platform); every committed generated file equal to its generator (`//:generated` holds each package's diff-test suite; a missing suite fails the build — since 2026-10-03, replacing a `bazel query` whose failure ran nothing); the model projects, each compiled alone with its declared closure, the graph, the contract (P3-23); the dependency guards; the corpus ratchets (P2-04); PCT's discipline guard (no comparison machinery in the module); the source checks |
| `corpus_duckdb` | 4, 11 | `//spec:corpus_duckdb`, `//spec:update_edge_corpus_duckdb_tests` | the relational corpus on DuckDB at the legend-engine door, judged by the host judge alone (the build action `:judge_host_duckdb`; the database judge's pass left the corpus 2026-11-17, rule 4 of the compatibility program's rules of record; corrected 2026-12-06); the lane, a suite, is its verdict and the diff tests of what it measures (spec/corpus.bzl); and the edge golden net's DuckDB corpus ledgers (since 2026-11-19, slice 0.2), diffed beside the host pass they read. On macOS, five tests fail on the last digit of DuckDB's `acos`, `asin`, `atan2` and `tan`. The corpus's platform overlay (`spec/src/test/resources/rcorpus/overlay_macos.tsv`, applied by `tools/edgenet`'s `CorpusOverlay` before the diff tests of the ledger, the fail roster and the unordered register; since 2026-11-26, the user's word) names each one. A row applies only when the recording shows exactly that failure, and on every other OS its test must pass, so a stale row fails |
| `corpus_h2` | 5 | `//spec:corpus_h2`, `//spec:update_edge_corpus_h2_tests` | the relational corpus on H2 at the legend-engine door, judged by the host judge alone — :corpus_duckdb's shape (corrected 2026-12-06: the database judge's pass left the corpus 2026-11-17); and the edge golden net's H2 corpus ledgers (since 2026-11-19, slice 0.2). The corpus's platform overlay is wired here too, and has no H2 row: H2 computes in Java |
| `pct_duckdb` | 6 | `//pct:pct_duckdb` | the five PCT suites on DuckDB, a suite of one target per PCT suite (`//pct:pct_duckdb_<suite>`, each judged on its own census traffic; Bazel workplan P3-09) |
| `pct_h2` | 7 | `//pct:pct_h2` (since 2026-11-26 a suite of the five, `//pct:pct_h2_<suite>`: the user's question "Should we run full h2 pct like duck?" and the orchestrator's decision) | PCT on H2 (lite's one H2 2.5.252), each suite with H2's own expected failures pinned by message (`Test_LegendLite_H2_<Suite>Functions_PCT`): Essential 345 tests / 82 pinned (84 as measured, less the two Float `toString` tests that pass since step 8's second slice prints a Float's text at the edge), Grammar 137 / 18, Relation 469 / 17, Standard 205 / 90, Unclassified 93 / 20 (measured 2026-11-26); and since 2026-12-06, `//pct:pct_channel_b_lite_h2` (on every platform since 2026-12-10; Linux only in CI before): channel B at the lite door on H2's Relation suite, both judges, judged by its rows of `channelb/ledger.tsv` (lane `h2-lite`: 406 pass, 63 rows; docs/records/build-both-judges-2026-12-06/BUILD.md) |
| `pct_postgres` | 7P | `//pct:pct_postgres`, `//pct:pct_channel_b_lite_postgres` | PCT, all five suites, on Postgres 16.15 (one target per suite, `//pct:pct_postgres_<suite>`; P3-09) started by the test JVM from pinned binaries (`@embedded_postgres`, no Docker): 1,249 tests, Postgres's expected failures each pinned by message (`Test_LegendLite_Postgres_*Functions_PCT`), grouped as wrong answers, Postgres's own errors, leg P4's collections and Variant, and named refusals: 267 first measured, 242 after tier 1 (multi-column pivots, the self-referencing exists, half-even rounding to a scale, calendar buckets, whole-partition median/mode/quantile, maxBy/minBy, pow, ordered removeDuplicates), 230 after tier 2 (Variant over jsonb: key and index access, toVariant, parse, typed reads), 145 after tier 3 (lists of scalars as native arrays), 129 after tier 4 (structs and non-scalar lists as jsonb, held flat); its census divergence ceilings measured per suite (Essential 13, Grammar 5, the others 0; P3-09; 12 and 4 until 2026-10-11, when two more tests reached the wire with a struct as jsonb, the by-design class: `PctCensusGate.maxWireDiverge`); and `//pct:pct_channel_b_lite_postgres` (on every platform since 2026-12-10; Linux only in CI before): lite's own channel B on Postgres 16 at the lite door, both judges, lane `postgres-lite`, its five suites judged by their own rows of `channelb/ledger.tsv` (per push here since 2026-12-07, when the six bodies the judges disagreed on were fixed in lite's Postgres SQL, follow-ups 5c3 and 5c4, `docs/records/build-postgres-b-2026-12-07/BUILD.md`; in `heavy` from 2026-12-06 until then) |
| `pct_channel_b` | 9 | `//pct:pct_channel_b` | Channel B dual-verdict suites, one target per class (`//pct:pct_channel_b_<suite>`; P3-09) |
| `edge_net` | — | `//pct:edge_net` | the edge golden net (the compatibility program's slice 0.2, CP-9 ruled by the user 2026-11-19: per-push compatibility checks): every edge recording -- PCT channels A and B on DuckDB, H2 and SQLite, pure/v1's answers and plan text, the missing cases (`EdgeCasesGoldenTest`) -- diffed against its golden, and the net's planted-change proofs (`//pct:pct_edge_net_planted_test`, `//tools/guards:edge_normalize_test`); a regression unless a ruled move re-records it. The corpus's ledgers, the net's fourth part, run in `corpus_duckdb` and `corpus_h2` beside the host passes they read (the owner's call on the per-push cost, 2026-11-19); `//pct:edge_contract_test` is the whole net, for a hand run |
| `servers` (manual: run by name) | 9 | `//pct:pct_<db>` and `//pct:pct_channel_b_<db>` for MariaDB, MySQL, ClickHouse, MongoDB (channel A) and Trino; `//core:clickhouse_lambda_raise_test`, `//core:data_source_servers_test`, `//core:history_loads_iceberg_test`, `//core:mongodb_plan_test`, `//core:ts_documents_clickhouse_test`, `//core:ts_replay_clickhouse_test` | the embedded server databases (no Docker: each server unpacked from its pinned build and started by the test JVM; MariaDB, MySQL, ClickHouse and MongoDB on Linux x86-64 alone, their `target_compatible_with`; Trino on Linux and macOS alone, `LINUX_AND_MACOS`, since 2026-12-11: Trino 483 starts on no other OS; and Apache Polaris, a catalog of Iceberg tables, for DuckDB's loads, on Linux x86-64 alone): PCT's five suites on each, channel B against each lane's own channel A ledger (2026-10-11, `docs/CLOUD_BACKENDS_PCT_2026_10_11.md` §16), and their own tests. Per push since 2026-12-10 (the plan "CI where Bazel judges", PR 5); the nightly's extra lanes until then. Linux x86-64's CI alone runs the lane (not in `//gates:lanes_every_platform`, 2026-12-11: the user, "Yes keep heavy to Linux for now") |
| `pct_more` (manual: run by name) | 9 | `//pct:pct_sqlite`, `//pct:pct_duckdb_lite`, `//pct:pct_channel_b_h2`, `//pct:pct_channel_b_postgres`, `//pct:pct_channel_b_sqlite`, `//pct:pct_channel_b_twice`, `//core:ts_replay_postgres_test` | PCT on SQLite, the LITE-PCT lane's channel A on DuckDB, channel B at legend-engine's door on H2, Postgres and SQLite and run twice (G10), and #TS's replay on Postgres. Per push since 2026-12-10 (PR 5); Linux x86-64's CI alone runs the lane (not in `//gates:lanes_every_platform`, 2026-12-11) |
| `corpora` (manual: run by name) | — | `//spec:door_parity_corpus_duckdb`, `//spec:door_parity_corpus_h2`, `//spec:reference_lane`, `//spec:update_reference_lane_test`, `//spec:manifest_world_census`, `//spec:corpus_warehouse_verdict`, `//parser-equivalence:diagnostics`, `//tools/engine-runner:batteries_oracle_test`, `//tools/engine-runner:pure_v1_oracle_test` | the corpus's door parity (A10), the reference lane, the manifest world's and the grammar's census floors, the warehouse corpus's verdict (it builds the GraalVM server), legend-engine re-asked (the batteries' heavy half, the pure/v1 oracle). Per push since 2026-12-10 (PR 5); Linux x86-64's CI alone runs the lane (not in `//gates:lanes_every_platform`, 2026-12-11) |
| (cloud) | 9 | `//pct:pct_channel_b_<db>` for Databricks, Snowflake and BigQuery | Channel B on each cloud database, judged against that lane's own channel A ledger; manual, in `//gates:heavy` (the nightly's cloud jobs and a PR's `run-cloud`) |
| `parser_equivalence` | 8 | `//parser-equivalence:parser_parity`, `//parser-equivalence:round_trip_proof`, `//wasm:round_trip_test` | byte parity with legend-engine's parser; the models of legend-engine's compile tests given the verdict (compiles or refuses) its compiler gives them, but for the rows of `docs/compile-parity-ledger.tsv` (`CompileParityTest`, in `parser_parity`; the sentence where both refuse is not compared); text to JSON to text to JSON over the corpus, lite's projects and the upstream showcase projects, in the JVM and in the tab (the WebAssembly build held to the JVM's answers; the protocol program's leg 5) |
| `stress` | 10 | `//scripts/corpus:parity_test`, `//compatibility/test-runner:stress_suites_h2` | the stress corpus. On DuckDB (shared sessions) every test has a pinned row, `scripts/corpus/parity/stress-rows.tsv`: legend-engine's verdict, lite's (same, refused or wrong) and its cause, written by a run of every service suite (`//compatibility/test-runner:stress_verdicts`, a build action) and diffed; the features counted on those rows are pinned beside it (`features.tsv`). `bazel run //scripts/corpus:update_parity` writes both and `bazel run //scripts/corpus:parity` prints the scoreboard and the work list. A row leaves `same` only on the user's word. The rows replaced the DuckDB floor `MIN_PASS` on 2026-12-23 (`docs/designs/2026-12-23-parity-program.md`; its dated notes: `docs/records/parity-program-2026-12-23/MIN_PASS-history.md`). On H2, a floor on the passing tests (`StressServiceSuitesH2Test.MIN_PASS`; enforced since 2026-10-05, Bazel workplan P3-12). The measuring knobs are `bazel run //compatibility/test-runner:stress_tool` |
| `perf` | — | `//core:arrow_scorecard_test`, `//core:arrow_scorecard_heap_test` | the Arrow scorecard (`docs/ARROW_DATA_PATH_PLAN_2026_12_06.md` section 3): lite's `query/run` in Arrow over a generated DuckDB relation of 1,000,000 rows, the outcomes that repeat each held to its pin -- heap per row, heap per answer byte, the same answer, 10M rows through the server in a 256 MB heap; and the same query in JSON since the serving path's step 5 (2026-12-14): its heap per row and per answer byte, a planted copy, and both doors' JSON answers of 10M rows in the same heap, and its first byte's share among the timing rows; its timing rows are `//core:arrow_scorecard_timing_test`'s, in `nightly_reports` (the owner's ruling, 2026-12-09) |
| `warehouse` (also Linux arm64) | — | `//warehouse:tests`, `//warehouse:sqlapi_wasm_build_test`, `//warehouse:tests_native`, `//warehouse:postgres_live`, `//warehouse:postgres_live_native`, `//warehouse:launch_test` | the warehouse's suite on the JVM, and its SQL API compiled to WebAssembly (P3-24); the suite against the native binary, on Linux, macOS and Windows x64 (since 2026-10-02) and Linux arm64 (since 2026-10-04, P1-13), linked on Linux by the hermetic LLVM toolchain (P1-09); the launchers and their test went with the build rebuild's L1c (2026-10-07: the server runs as built, nothing of Bazel in it; the app as a plain folder is `//datacube:verify_app_test`'s, in `datacube`); the two tests against a live Postgres, in a lane for the first time on 2026-10-07; `:serve`'s executable is the server itself and, started with no shell, receives an argument holding `&` and a space intact (`launch_test`, since 2026-12-10), and the lane's `bazel run //warehouse:serve -- --port 'x&y z'` and its grep still check `bazel run`'s own passing of arguments (U-6; kept by the user, 2026-12-10: "Keep the bazel run check"). On Windows the lane runs in Eastern time, not the runners' UTC, so a test that reads the machine's zone shows (since 2026-10-03; the warehouse's reference session) |
| `datacube` | — | `//datacube:tests`, `//datacube:verify_app_test`, `//datacube:package_test`, `//datacube:verify_smoke_test`, `//wasm:differential_test`, `//wasm:zone_test` | DataCube's suite and typecheck, with every cube case live on the native warehouse and snapped into DuckDB-WASM, the answers compared (`live_snap_test`, plus receipts, sign-in again, token refresh); the single-user app against Postgres 16 in the pinned Chromium, on every platform (`verify_app_test`, since 2026-10-04, Bazel workplan P1-14b: its own Postgres from the pinned binaries, no psql); the smoke harness as a test on the pinned Chromium (since 2026-10-04, P1-14); the planner compiled to WebAssembly (TeaVM) and held to the JVM by differentials — its own corpus, DataCube's serialised cubes, the timezone database. The other harnesses (features, page, charts, cubes, real data, upload, remote, wasm-browser, stress, and since the class, join, flow and layout builders) are the `browser` lane's since 2026-12-11 (this lane's, as tests, from L1b of 2026-10-07 until then) |
| `ui` | — | `//studio:tests`, `//query:tests`, `//query-store:wasm_test`, `//query-store:share_test`, `//query-store:lite_test` | Studio's and Query's suites and typechecks; the saved-query store's one suite against the page's own store and against legend-lite's server (started by the test), and a saved query's share link round trip. Their browser harnesses (`//studio:verify_test`, `//query:verify_test`, `//site:verify_test`) and Query's hand tools' build are the `browser` lane's since 2026-12-11 (this lane's from L1b of 2026-10-07 until then) |
| `browser` (manual: run by name) | — | DataCube's twelve harnesses (`//datacube:run_stress_test` and every `//datacube:verify_*_test` but `verify_smoke_test` and `verify_app_test`), `//query:verify_test`, `//query:tools_build_test`, `//site:verify_test`, `//studio:verify_test`, `//tools/guards:workflows_test` | the browser harnesses on the pinned Chromium, Query's hand tools' build (its closure holds the native image) and the workflows' linter: tests whose answer is the same on every platform, which CI runs on Linux x86-64 alone (the lane is not in `//gates:lanes_every_platform`; since 2026-12-11, CI where Bazel judges, PR 5, the user: "We shouldn't just group these tests as a grouping or something?"; by the tag `ci-linux-only` from L1b, then by a constraint on each test from PR 3 of 2026-12-10). A desk runs them wherever their own `target_compatible_with` allows (the pinned Chromium's platforms). In `datacube`, `ui` and `checks` until then |
| `deephaven` (manual: run by name) | — | `//datacube:deephaven_corpus_test`, `//datacube:deephaven_test` | the stress corpus on the pinned Deephaven 43.1 server, driven from a page in the pinned Chromium with the tab's own session and reader, judged against the oracle and held to its floor (since 2026-12-18, phase 2's unit 5 of `docs/designs/2026-12-18-deephaven-landing-phase-2.md`); and Deephaven from the browser on the same server, the tab's planner, session and live reader, a result followed live (since 2026-12-18, phase 3's unit 1 of `docs/designs/2026-12-18-deephaven-landing-phase-3.md`). A job of its own on every PR (`tools/ci/shards.py`'s `WHOLE_LANES`), after the product job, whose build of core its tests read, and of the WebAssembly planner the browser's test reads (the corpus test reads no piece of the build stage: its wait is chosen, `WHOLE_LANE_WAITS`), the corpus test making its cases itself, with no build step built on a second copy of core; Linux x86-64 alone in CI, as `browser` (the user, 2026-12-18: "17 we need to get it in to PR CI without increasing wall time"). Bazel fetches the server, a 270 MB archive, through CI's download cache; by hand, `bazel test //datacube:deephaven_corpus_test` needs no account |
| `sdlc` | — | `//sdlc-server:git_repository_test`, `//sdlc-client:tests`, `//depot-client:tests` | the model home (`docs/STUDIO_DESIGN_2026_10_02.md`): the SDLC and Depot suites, each run on the page's WebAssembly module and on the server over git |
| `heavy` (manual; no per-push lane) | — | its groups (`//tools/ci:heavy_groups_test`): `heavy_dispatch` (by hand: `//scripts/corpus:engine_stress`, `//core:iq_corpus_test`, `//core:pg_regress_corpus_test`, `//core:answer_snapshot`, the probes needing an account or a database named, `//tools/guards:shrink_only_check`), `nightly_reports` and `nightly_scale` (the night's extra lanes: the seam benchmarks, the Arrow scorecard's timing rows, DataCube's measures and tour, the #TS scale measures), the `cloud_*` suites, and the known-red suites | what a PR does not run by default: the by-hand tests, which a landing runs when it needs them (`docs/build-inventory/program/START_HERE.md` §5); the measurements and scale tests, every night on Linux x86 and on a PR by `run-heavy`; the cloud databases, every night and on a PR by `run-cloud`; the known reds, the nightly's quarantine, normally empty. Until 2026-12-10 it held the heavy correctness tests too (now `servers`, `pct_more`, `corpora`: the plan "CI where Bazel judges", PR 5) |

**The Postgres lanes in a root container** (2026-10-11). The embedded Postgres refuses root (`initdb` does), so a
session that runs as root (a cloud container) runs a Postgres test as an unprivileged user, outside the sandbox:
`chmod o+x /root` once (other users may pass through the Bazel output base's parent, not list it), then
`bazel test //pct:pct_postgres --strategy=TestRunner=standalone --run_under="$PWD/tools/postgres/as_unprivileged.sh ubuntu"`
(any existing non-root user). The wrapper hands the test's own directories to the user and drops root with `setpriv`.
Measured: all five Postgres suites green as `ubuntu`. CI runs as a non-root user and needs none of this.

**`//gates:local` in a root container behind a TLS-intercepting proxy** (2026-10-12, measured at 5b05af7 in a
Claude Code cloud container). Three things differ from CI, and each has its own remedy:

1. *Postgres refuses root*: the recipe above, over the whole gate (every test then runs as `ubuntu`). With it alone,
   334 of 347 tests passed; the 13 that failed were all DataCube, Query and site tests over DuckDB-WASM or the pinned
   Chromium, not one of them a Postgres test.
2. *The proxy re-signs TLS, and a Bazel test inherits none of the variables that trust it.* DuckDB-WASM downloads its
   `json` and `parquet` extensions from `extensions.duckdb.org` when a test first reads JSON or Parquet. In Node it
   fetches them on a worker thread and waits on an `Atomics` flag that only a successful fetch sets. Without
   `NODE_EXTRA_CA_CERTS`, Node 22 refuses the proxy's certificate (`SELF_SIGNED_CERT_IN_CHAIN`, measured with the
   toolchain's node). The flag is never set, so the test hangs until its TIMEOUT. Chromium reads its trust store from
   `$HOME/.pki/nssdb`, and a test's `HOME` is its `TEST_TMPDIR`, which has none. Pass the bundle and a home whose NSS
   store trusts the proxy's CA (made once with `certutil -A -t "C,," ...` as that user):
   `--test_env=NODE_EXTRA_CA_CERTS=/root/.ccr/ca-bundle.crt --test_env=HOME=/home/ubuntu`. With these, 11 of the 13
   passed. **Since 2026-10-17 neither flag is needed:** a Node test starts DuckDB with engine-client's
   `startNodeDuckDb`, which answers its extension requests from the pinned files `node_test` gives it, so no test asks
   the network (docs/CLOUD_SESSIONS.md); the full local set passed in the container without them (the Postgres tests
   as `ubuntu`, item 1).
3. *Two tests write into their working directory*, the runfiles tree, which root owns: `//datacube:upload_test` and
   `//engine-client:model_data_test` (DuckDB-WASM's `COPY ... TO 'nested.json'`, `'tmp_made.parquet'`). As `ubuntu`
   they fail with `EACCES`. Run those two as root, without `--run_under`: both passed.

So all 347 tests passed in this container. The two hazards are the tests' own: an extension fetched from the
network at run time, and a scratch file written outside `TEST_TMPDIR`. CI doesn't see them because it has direct
internet and owns its runfiles tree.

4. *A container whose own `~/.bazelrc` passes the proxy into tests* (2026-10-14, measured at beebe47; the cloud lanes'
   containers carry `test --test_env=HTTPS_PROXY --test_env=https_proxy ...` for their JVMs). Chromium on Linux reads
   `https_proxy`, so a page sends `extensions.duckdb.org` to the proxy, which resolves it: the browser guard's
   resolver rule (`--host-resolver-rules=MAP extensions.duckdb.org ~NOTFOUND`, `tools/browser/pinned-chromium.mjs`)
   never sees the name, and `//datacube:browser_guard_test` fails ("Download is starting"). Run that test with the
   proxy cleared, `--test_env=HTTPS_PROXY= --test_env=https_proxy=`: both launches then meet `ERR_NAME_NOT_RESOLVED`,
   and it passes. A guard the proxy can step around in such a container; CI passes no proxy.

Beside the gates, in `bazel test //...`:

- **Generated files** — `//:generated` (CI's checks lane), that is `//core:update_generated_*_test`,
  `//core:update_stress_corpus_*_test`, `//core:update_ladder_*_test`, `//docs:update_generated_test`,
  `//parser-equivalence:update_generated_*_test`, `//datacube:update_generated_*_test`,
  `//query:update_generated_test`, `//fixtures/saved-queries:update_generated_*_test`: each committed generated file
  (Pure.java's signatures, DynaFn.java, CoreImports.java, the protocol's reachable classes,
  prelude.pure, native-claims.tsv, the fixture snapshot, the corpus manifest,
  the stress corpus, the SQL ladder's current pins, the protocol roster, DataCube's lite-facts.ts,
  Query's icons.ts, the saved-query fixtures) equals its generator's output.
  Regenerate: `bazel run //:update_generated`.
- **Source checks** — `//core:guardrails` (tests whose subject is core's own
  code: size and layer guardrails, shrink-only ratchets, ledgers; `@Tag("guardrail")`)
  and `//core:census` (the ones that walk other modules too; `@Tag("census")`).
  Out of `//core:core_tests`, a suite of one target per test package with no data: a behaviour test reads only
  its classpath (Bazel workplan P3-05).
- **Dependency guards** — `//tools/deps:core_closure_test` (core compiles
  against no jar; the drivers are exactly the named five: H2, DuckDB, SQLite,
  Postgres and its annotations jar, since 2026-10-03), and
  `//tools/guards:classpath_test` (no runtime classpath holds one Maven coordinate at two versions; it replaced
  `:pools_are_disjoint`, 2026-10-04).

Suites and manual targets: `//spec:judge_lanes` (all four judge lanes, the full corpus on both backends),
`//parser-equivalence:diagnostics` (the asserting grammar-coverage census),
`//parser-equivalence:diagnostics_reports` (the measurements, as cached report actions),
`//parser-equivalence:parse_speed_benchmark` (`bazel run`), `//spec:manifest_world_census`, `//core:heavy`, and three `bazel run` targets that write a DRAFT for a person to finish, never a
generated file: `//docs:draft_own_corpus_ledger` (the own-corpus ledger), `//core:draft_native_membership`
(native-membership.tsv from Pure.java's constants) and `//datacube:cut_link_dictionary` (the share link's next
dictionary version, frozen by its hash once cut). `bazel build //spec:native_declarations` lists every upstream
declaration of a membership FQN.

**Upstream.** The legend-engine / legend-pure release is pinned in MODULE.bazel
(the jars, and the source archives by sha256); tests read the sources as declared
inputs, so no gate can run against a missing or wrong checkout.
`bazel run //tools/bump -- <release>` moves it: pins, repin, regenerate, every
gate — then the judgement half (re-pin each moved ratchet with a reason).

**Reading a result.** `bazel-testlogs/<package>/<target>/test.log`, and the
test's written reports under `test.outputs/`. A corpus lane's passes are build actions: each one's log, ledger,
verdict and measured rosters are in `bazel-bin/spec/judge_host_<lane>/` and `judge_database_<lane>/`; a moved roster
is re-blessed by `bazel run //spec:update_rcorpus_<lane>` (Bazel workplan P2-15). A `(cached) PASSED` is a real
pass: Bazel re-runs a test whenever any of its inputs changed.

## Recording a moved pin, roster or ratchet

The guard files are load-bearing (`AGENTS.md`, its opening note): a ceiling, floor, pin, ratchet constant, roster,
register, golden or allowlist entry moves only on purpose, with a dated reason that names the task or the incident,
never to make a build green. Several sites send you here for that reason: `MinimalCorpusTest`'s roster and register
messages ("Every change to the roster file carries a written reason in docs/GATES.md"), `spec/BUILD.bazel`'s
reference lane and `ReferenceLaneReport` ("the GATES entry saying which lines moved and why"). This file no longer
holds one entry per landing: the gates' log does (above). The reason goes in three places:

1. **Beside what moved.** The dated comment `AGENTS.md` asks for, on the constant or the row itself. Example,
   `RejectionParityTest.MIN_PINS`: "424 -> 420 on 2026-09-10 (upstream boundary batch 1): ... a denominator move,
   not a parity loss".
2. **In the commit message.** What moved (old and new value, or the rows added and removed), why, and what was run
   to show it. This is the full record. `spec/corpus.bzl`'s roster diff test already asks for it there ("give the
   reason in the commit").
3. **An entry in the gates' log**, a new file `docs/gates/log/<date>-<slug>.md` (above, "The gates' log"): the
   date, what moved and why, and the commit (or the PR, until the commit is known). The Rust port kept these as the
   20 lines of a "Recent changes" section here until its merge of `main` at `5947f98e7b` (2026-12-16); they are log
   files now, each titled "The Rust port ...".

How each kind is re-blessed once the move is understood:

| What moved | How |
|---|---|
| A corpus roster or register | `bazel run //spec:update_rcorpus_<lane>` (above, "Reading a result") |
| The reference lane | `bazel run //spec:update_reference_lane` (`docs/build-inventory/program/START_HERE.md` §5) |
| PCT's, spec's or parser-equivalence's ratchets | `bazel run //pct:update_ratchets`, `//spec:update_ratchets`, `//parser-equivalence:update_ratchets` |
| A committed generated file | its package's writer, or `bazel run //:update_generated`; the root one also rewrites the ratchets, the ladder and other measurements, so read the diff and give each moved line its own reason (START_HERE §4) |
| A constant in a guard's source (an ArchUnit register, a ledger, a size pin, a shrink-only ceiling) | edit it with its dated comment |

A guard that grows is a finding, not a pin to raise (START_HERE §6). A register row that no longer differs is a moved
pin too: delete it, with its reason (`MinimalCorpusTest`).

Sources: `AGENTS.md`; `spec/src/test/java/com/legend/rcorpus/MinimalCorpusTest.java`; `spec/BUILD.bazel`;
`spec/corpus.bzl`; `docs/build-inventory/program/START_HERE.md` §4–§6.

## Running and reading the gates: what the log taught

Each of these was learned on a real run, between 2026-08 and 2026-11, and still holds under Bazel.

**A timing is a lane run alone.** A timed claim is one lane run on its own with `--nocache_test_results`, the
one-minute load under 3 at the start, nothing else building (the rule between sessions, `gates/BUILD.bazel`'s
header). Any other number is labelled contended. A lane's time inside a chain or the local gate is a scheduling
artefact, never a timing: on 2026-09-27 the lanes of a cold `//...` still ran two to three times their solo time after the memory fix
below (three to seven times before it), and those inflated figures were read as regressions twice. On a macOS desk,
keep the machine awake (`caffeinate -dims`; plain `-i` is not enough once the machine is in its sleep cycle). A lane
near 900 s with near-zero CPU means the machine slept; a first timing of 722 s measured 34 s awake. Treat an outlier
as suspect before treating it as data.

**Local scheduling by declared memory.** Bazel estimates a test's memory from its `size` (an `enormous` test is
assumed to need 800 MB), while our JVM lanes peak at 0.7 to 8.2 GB; with one test per core it ran up to ten large
JVMs at once on a 10-core, 32 GB desk (measured 2026-09-27). So every JVM test declares one number, `memory_mb`
(`tools/junit/defs.bzl`): it is both the JVM's `-Xmx` and the scheduler's `resources:memory:<MB>` tag. It is set
from the measured live peak plus half again, at least 512 MB, rounded up to 256 MB; a target sized otherwise says why
beside it, and each run prints its live peak ("[bazel] heap: live peak ..."). The desk's budget is `.bazelrc`'s
`test --local_resources=memory=HOST_RAM*.6`: 60% of RAM for tests, the rest for the Bazel server, the OS and anything
else on the desk. Bazel then packs tests by memory and fills the free cores with the cheap ones. Measured cold from
`bazel clean`, 2026-09-27, with the diagnostics battery also taken out of the chain: `//...` went from 10m37s to
7m11s. The 7 GB macOS runner runs one test JVM at a time instead (`build:ci-small --local_test_jobs=1`; `gate.yml` passes `low-memory: true` there).

**The shared machine.** At most two heavy Bazel or JVM jobs at once on one desk. Before a heavy run, check for other
sessions' Bazel servers and test JVMs (`ps`), and do not stack worktrees or agents that run Bazel. A browser test such
as `//studio:verify_test` times out under two full chains, and the local gate's misses on a loaded machine have been
timeouts that passed alone: rerun such a target alone before reading it as a failure. (
`gates/BUILD.bazel`'s `local`; START_HERE §4.)

**One architecture's last ULP.** CI runs Linux and Windows on x86_64 and macOS on arm64 because a single-platform
pipeline cannot see this class of difference (`gate.yml`'s header). macOS is the reference configuration: the
rosters and goldens were minted on arm64. Two cases were found:
- DuckDB's own `percentile_cont`/`quantile_cont` answered one ULP apart from the same driver binary (2026-09-09, the
  first CI runs: 44.6 on arm64, 44.599999999999994 on x86_64, over 22, 27, 38, 44, 45 at p = 0.9). Its compiled
  interpolation takes an FMA contraction on arm64. Today's DuckDB dialect spells the interpolation itself in plain SQL
  arithmetic, which is bit-identical on both and the correctly rounded value (today's Java
  `core/src/main/java/com/legend/sql/dialect/QuantileOrder.java`).
- DuckDB's `cbrt` calls the C library's cube root, which differs by one ULP between the architectures (2026-09-17,
  the stress corpus's combination battery). H2 uses Java's fdlibm and agrees everywhere.

The judges count two ULP of the larger magnitude as equal for finite doubles; that policy is register row S15. It
pairs two cells only when one of them is spelled as a floating number: two integral spellings still compare as text
(2026-09-20, the epoch-millis lesson).

**What a sweep cannot see.** A corpus sweep cannot find a disagreement about a form the corpus never contains. So
`FixtureAdjudicationTest` is the one parser-equivalence tier pointed at our own fixtures rather than upstream's files;
that is how three leniencies once survived for months, pinned by our own tests. `AdversarialParityTest` covers the
other blind spot: byte parity says nothing where the reference refuses.

**A refactor's oracle.** When a change should move no answer, the corpus judge passes rebuilt on its jars write
reports identical to the last run's, so the roster checks are cache hits and only the verdicts rerun: zero roster
movement is the proof (the 2026-10-30 package moves). A compiler change instead compares the six passes with a
baseline built before the change (START_HERE §5, "The corpus passes, done right").

**The workflows.** A workflow whose own file is invalid never starts: GitHub runs zero jobs and names the failed run
after the file path (the first `gate.yml`, 2026-09-09: a job-level `if` that read `matrix`). The pinned actionlint
runs as `//tools/guards:workflows_test` in the `checks` lane; run it before pushing a workflow change, since CI cannot
lint a file it cannot start.

**What no CI run covers.** `//gates:heavy` is manual. The MariaDB and MySQL PCT lanes and their channel B twins run
nowhere unless run by hand (corrected 2026-10-29: earlier records said "the MariaDB lane (CI alone)"); the cloud lanes
need an account's credentials. A landing's record says which of them it did not measure.

**Windows is slower inside a lane.** On the Windows runner a JVM suite ran two to three times slower inside its lane
than alone: CPU contention beside the lane's other test JVMs, with no I/O cost (diagnosed 2026-10-15, PR #44, when
`//core:core_tests_integration` hit its 300 s limit there while its Linux time fell). A Windows timeout is first a
question about the lane's margin.

**In a cloud container** (root, a TLS proxy, a disk allowance: the recipes are `docs/CLOUD_SESSIONS.md` and this
file's head):
- `//python:engine_test` dies with a segmentation fault at the headless host's V8 before its body; CI judges it.
- A run that fills the disk can leave a cached failure that looks like a result. On 2026-11-01 the DuckDB database
  judge's pass, unable to unpack DuckDB's native library, was cached as UNMEASURED. Delete that pass's outputs and run
  it again.
- The whole local gate run as the unprivileged user once filled the disk allowance (386 failures, every one "No space
  left on device"). Run it as root, with only the Postgres targets unprivileged.

Sources: this file's log entries of 2026-08-10, 2026-08-11, 2026-09-09, 2026-09-17, 2026-09-20, 2026-09-27,
2026-10-15, 2026-10-28, 2026-10-29, 2026-10-30 and 2026-11-01 (`docs/gates/log/`, and git history); `.bazelrc`;
`tools/junit/defs.bzl`; `.github/workflows/gate.yml`; `QuantileOrder.java`; `docs/SEMANTICS_REGISTER.md` S15.

## The CI lanes and why

*As the build rebuild's CI landing, L1, measured it on 2026-10-07 (folded in from the Rust port's `docs/GATES.md` at
its merge of `main` at `5947f98e7b`, 2026-12-16). CI has changed since (the clean sheet's simple nightly, the
per-PR lanes, Bazel judging: `docs/records/ci-clean-sheet-2026-12-07/NIGHTLY-SIMPLE.md`,
`docs/records/ci-bazel-judges-2026-12-10/PLAN.md`); where the two differ, those and `.github/workflows/` are now.*

**What runs** (`.github/workflows/gate.yml`, `gates-run.yml`, `tools/ci/lane-flags.sh`, `gates/BUILD.bazel`):

| | |
|---|---|
| When | every push to `main` and every pull request, unless only `**/*.md` or `progress*.txt` changed (so a documentation-only PR gets no `gates green`: the owner merges it by bypass, `AGENTS.md`); every night on `main` at 06:23 UTC, which is main's own verdict for a PR merged with `[skip ci]` and refreshes the downloads cache that branch runs start from (a branch run can read main's cache, not the reverse); by dispatch, with `gates=` (lane keys), `platforms=` and `linux_only_tests=` |
| Where | Linux `ubuntu-latest`, macOS `macos-15` (arm64; `macos-14` until 2026-11-02, when GitHub retired it) and Windows `windows-2022` run every lane; Linux arm64 `ubuntu-24.04-arm` runs `warehouse` only. The platforms are independent jobs, so the wall clock is the slowest one |
| What | 15 lane keys: `product`, a `bazel build`, and `core`, `checks`, `corpus_duckdb`, `corpus_h2`, `pct_duckdb`, `pct_h2`, `pct_postgres`, `pct_channel_b`, `parser_equivalence`, `stress`, `warehouse`, `datacube`, `ui`, `sdlc`, each `bazel test //gates:<key>`. A lane's members are listed in `gates/BUILD.bazel` and nowhere else, so a new test goes into a suite, never into a script |
| The product job | the compile targets (`//:java //:web //:wasm //:native //:sites //datacube:app`); then everything analysed under Bazel 10's incompatible flags; then A25 (the native packages analysed for a platform none of them supports); then the lane guard: every test of the repository is in a lane or in `heavy` |
| Flags | `--config=ci` and the repository cache on every command; `--config=ci-small` (one test JVM at a time) on the 3-vCPU, 7 GB macOS runner; off Linux, `--test_tag_filters=-ci-linux-only --build_tests_only`; CI runs every test every time (`test:ci --nocache_test_results`) |
| The verdict | `gates green`, the one required check: it fails unless every platform's jobs succeeded, and does not run on a dispatch, which may pick a subset. Only a PR's superseded run is cancelled; every commit on `main` gets a verdict |
| Windows | the `warehouse`, `datacube` and `ui` lanes run in Eastern time, not UTC, so a test that reads the machine's zone shows |
| Beside it | `diagnostics.yml` runs `//parser-equivalence:diagnostics` when `MODULE.bazel`, `release.MODULE.bazel`, `parser-equivalence/` or core's parser, lexer or protocol packages change |

**Why it has this shape.** Measured on 2026-10-07, before and after the build rebuild's CI landing, L1:

- **Before L1 a full run took 40 to 57 minutes.** The build lane ran `bazel build //...`, which also computed the six
  corpus passes (the corpus lanes then computed them again) and the 2 GB `//pct:ratchets`: 29, 25 and 42 minutes on
  Linux, macOS and Windows. The browser lane ran its harnesses one at a time from a shell loop on fixed ports
  (23 minutes; `verify_features` alone 4m36s). Every Linux and Windows job fetched everything cold: a lane spent
  3 to 5 minutes on checkout, Bazel start, analysis and fetching before its first test. So the product job builds
  the product and nothing else (2.2 minutes of build on Linux in L1a's run); every lane is one `//gates` suite, with
  the same name, command and members on every platform; the harnesses are Bazel tests; the heavy and hand targets are
  `manual`; and the guard makes sure no test is left in no lane (there is no "misc").
- **GitHub keeps 10 GB of Actions cache per repository.** A cache of build outputs per lane crowded every other entry
  out: on 2026-10-07 the three entries left were all macOS's, and Linux and Windows started cold on every run. The
  cache now holds the downloads only, `~/.cache/bazel-repo/content_addressable/`, one entry per platform keyed
  `bazel-repo-<platform>=<hash of the pins>`. Three fixes, each found by a run: the key leaves out the runner image's
  version (GitHub rotates images from run to run, so such a key almost never matched twice); `=` separates the platform
  from the hash, so `linux` cannot prefix-match `linux-arm` (Linux once restored the arm64 downloads); and the product
  job saves right after the product build, before its analysis of `//...` fetches every test pool's jars (the Linux
  entry had been 19 GB). Saving the whole folder also saved Bazel 9's unpacked repositories (`contents/`, 13 of
  Linux's 16 GB), and a negated pattern in the cache's `path` did not leave them out (actions/cache matches entries,
  not trees), so the path names `content_addressable/` itself. After the fix the four entries were 2.99 GB (Linux),
  2.64 GB (Linux arm64), 1.02 GB (Windows) and 0.99 GB (macOS): 7.6 GB together. Only the product job saves (and the
  linux-arm lane, which has no product job): actions/cache never adds to an existing key.
- **GitHub runs at most five macOS jobs at once.** On macOS the wall clock is the queue, roughly the lanes' minutes
  added up and divided by five (in one run macOS's last job started 27 minutes after its first). Every extra macOS lane
  costs its floor of about two minutes, divided by five.
- **The browser harnesses run on Linux only in CI**, by their `ci-linux-only` tag, as a cost policy and not a
  platform limit. Run everywhere on 2026-10-07, all of them passed on macOS and Windows, at a cost of about seven
  minutes of wall clock, all of it macOS's `datacube` lane. A desk runs them on any platform; a dispatch with
  `linux_only_tests=everywhere` runs them everywhere.
- **The remote cache** (BuildBuddy, since L1e, 2026-10-07) serves every lane the build part: the native images, the
  WebAssembly planner, the bundles, the jars (450 to 815 remote cache hits per job), which each lane had built again
  on its own runner. The product job went from 14 / 8 / 14 to 12 / 3 / 9 minutes (Linux / macOS / Windows), the
  corpus lanes from 9 / 6 / 8 to 5 / 3 / 3, `checks` from 11 / 8 / 15 to 7 / 6 / 10. The test-bound lanes (PCT,
  stress, `datacube`) did not move, because every test runs every time: with a remote cache Bazel would otherwise
  serve cached test results. Only CI writes to the cache (`.bazelrc`'s `remote` config uploads nothing; CI's own rc
  turns uploads on); the event upload is fully asynchronous, so an outage can never turn a build red; without the
  secret (a fork, a desk) Bazel builds as before.
- **The result.** L1a's first run, cold, took 30.6 minutes; L1c's took 26 minutes to the first verdict; with the
  remote cache warm, 22 minutes (38 with the harnesses run everywhere).
- **The warehouse lane builds `//native:compiler` in a step of its own**, then the lane's targets, then the tests
  (2026-10-08): a test beside a native-image build timed out (`tests_native`), and two images at once risk a 7 GB
  runner's memory.

The rest of that brief (about 80 build items: Node, the generators outside the bump, tests by their true trigger, the
renames, the final audit) was parked with the build rebuild and is in git history.

Sources: `docs/build-inventory/program/PHASE_8.md` §8; `docs/build-inventory/program/evidence/phase8/CI_LANES_2026_10_07.md`
§1–§11 (git history: docs/HISTORY.md); `.github/workflows/gate.yml`, `gates-run.yml`; `tools/ci/lane-flags.sh`;
`.bazelrc`; `gates/BUILD.bazel`.

---

Established 2026-08-02 after the engine-suite audit: 23 tests had been
failing for months because only the corpus runner was gated. The FULL
suite is the acceptance scoreboard — a runner-only cycle is not a gate.

**2026-08-11: the engine module is DELETED.** Its behavioral suite lives in
core (`com.legend.integration`), the corpus runner in `com.legend.rcorpus`,
the server shell in `com.legend.server`. Gate 3 (engine suite) folded into
gate 1; gates 4/5 run `-pl core`. Gate numbers stay stable in
`tools/allgates.sh` so logs remain comparable.

**Numbers below are refreshed 2026-08-06.** Prefer regenerating a report to
quoting one; the ratchet constants in the test sources are the authority, and
they move.

**2026-08-22: GATE 9 added — the ChannelB dual-verdict suites** (all five:
Standard/Essential/Grammar/Unclassified/Relation; discovery pins 287/137,
sql-verdict disagree=0, decline ceilings). Added because the X-slice pushed
with a ChannelB pin unvalidated: the suites were in NO gate, and their
discovery pins depend on `-Dlegend.pure.root`/`-Dlegend.engine.root` SYSTEM
properties (env-only hand-runs silently referee the stale `$HOME` checkout
and fake a 280!=287 "regression" — same trap class as the corpus root).

---

## The root flag is a SYSTEM PROPERTY, and the fallback is silent

`rcorpus/Corpus.java:47` reads `-Dlegend.engine.root`, defaulting to
`$HOME/legend/legend-engine`. It does **not** read the `LEGEND_ENGINE_ROOT`
environment variable — that name exists only for `tools/allgates.sh`, which
converts it into the `-D` flag for you (`allgates.sh:17-20`). Export the env
var and run `mvn` BY HAND and you get the default checkout with no warning.

On this machine that default is a stale July tag with 2,759 test functions
against the real checkout's 2,798, so a hand-run sweep reports a plausible
seven-family "regression" that does not exist. It cost an hour and a false
"main is red" report on 2026-08-08.

**The tells, in the order they appear:** `census: 2759` instead of `2798`;
`h2-exec 0 verified` (the goldens do not match, so nothing verifies); and a
~320s runtime instead of ~90s. Any one of them means the wrong checkout —
check the flag before reading the scoreboard. Prefer `tools/allgates.sh`,
which cannot make this mistake.

## Read this before trusting a green

Three ways this chain reports success without having checked anything:

1. **CI runs the whole chain since 2026-09-09 — through `tools/allgates.sh`
   itself.** `.github/workflows/gate.yml` runs gate 1 first (fail-fast), then
   gates 4, 5, 6, 7, 9 and 8 as parallel jobs (`GATES=2,<n>` each; gate 8 is
   `-am`). The oracle checkouts are cloned at the commits pinned in
   `tools/oracle-pins.env` (`.github/actions/gate-env`), so a green badge
   means the same nine gates the local chain runs, against the same spec.
   The diagnostics battery (`tools/diagnostics.sh`) has its own triggered
   workflow, `diagnostics.yml`, on its three triggers. **Before 2026-09-09**
   CI ran gate 1 alone on a bare runner, and even that was misreported: the
   core suite reads the spec checkouts (prelude generator, typing census)
   through `/Users/...` literal defaults, so on the runner one test failed
   outright and one assume-skipped.

   **The oracle roots now have one precedence, everywhere** (root `pom.xml`
   forwards `legend.engine.root` / `legend.pure.root` to every test JVM):
   `-Dlegend.engine.root=…` on the command line beats the
   `LEGEND_ENGINE_ROOT` environment variable beats `$HOME/legend/legend-engine`.
   So the "exported env var, hand-run mvn, silently read the default" trap
   described above is closed — export the two vars in your shell profile
   and every entry point reads the same checkouts. `tools/oracle-roots.sh`
   (sourced by both scripts) additionally FAILS when a checkout is missing or
   sits on a commit other than the pin (`ORACLE_PIN_CHECK=0` for a deliberate
   pin-bump session).
2. **`tools/allgates.sh` has no `set -e` and always exits 0.** It echoes
   `G<n>_EXIT=` lines into `$GATES_LOG` (default `/tmp/gates.log`). Pass/fail
   must be read by eye — the script's own exit code tells you nothing.
3. **Missing upstream checkouts skip rather than fail.** Gates 4, 5 and 8 all
   need `~/legend/legend-engine` (and gate 8 also `~/legend/legend-pure`).
   Without them the tests `Assumptions`-skip, which is **not** a pass. The
   corpus baseline reader is worse: `readBaseline` prints "gate SKIPPED" and
   goes green if `docs/RELATIONAL_CORPUS.md` is unreadable.

**Core must be INSTALLED before any downstream run.** `mvn -pl <module> test`
resolves `legend-lite-core` from `~/.m2`, **not** the reactor — so after
touching core it silently A/Bs the previously installed jar. Use `-am`, or run
gate 2 first. This has already produced a phantom regression report
(2026-08-06: four DIFFs and a collapsed column count that did not exist).

Sequential, never parallel — concurrent heavy JVMs get killed on this machine.
And do not BUILD while a chain runs: a `mvn install` underneath a running gate
swaps the jar it loaded and produces a fake failure (2026-08-08: G8 reported
MATCH 25,142 mid-chain; re-run clean it was 25,472, the baseline exactly).
