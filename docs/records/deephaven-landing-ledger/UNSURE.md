# The ledger's least sure rows (2026-12-17)

> **History.** Written on the old Deephaven branch (claude/deephaven-3-browser, PR #204) and kept as a record. What is on main, and how it landed, is in [the landing plan](../../DEEPHAVEN_LANDING_PLAN_2026_12_17.md).

`ledger.tsv` beside this file: one row for each of the 485 files `claude/deephaven-3-browser` has and `main`
(1fa8e0fbf) has not, as of the merge of 2026-12-17; `check.py` fails on a file with no row. `also` names a second
package a file serves, or a questioned thing it holds (on an added file too). Modified files were assigned by reading
their differences; most added files by their path, header comment and imports.

## Rows that could go another way

- `planner/IngestTopics.java` and its test: p4-load. Its column types call `Deephaven.columnJavaType`, and only the
  Kafka door and the loader read topics. But `DeploymentPlanner.validate` calls it, which argues for p1-ingest.
- `planner/DeploymentPlanner.java` and its test: p1-deployment. `validate` and `keptRows` are the tab's; `deephaven()`,
  `onConnect()` and `Held` are p4-load, and the file imports `DeephavenLoad`. Phase 1 needs a cut of it.
- `demo/deephaven/market/environments.pure`: p1-market. One file holds the tab's and the Deephaven connections, both
  deployments and the data space; `type: Deephaven` does not parse before phase 2.
- `datacube/src/runtime-engines.ts`, `runtime-connections.ts`, `services/browser.ts`: p3-engine, as the brief says. The
  tab's live runtimes are routed through them too (`served`, `live.serve`), so phase 1's live desk needs them.
- `engine-client/src/deephaven-engine.ts`: p3-engine, not p2-driver: no phase 2 lane imports it.
- `engine-client/src/deephaven-held.ts`: p2-driver, as the brief lists it, though it is the check on connect (p4-load).
- `test/deephaven/page.ts`, `deephaven.mjs` (`//datacube:deephaven_test`): p2-lanes, but the page reads with the live
  reader (`deephaven-live.ts`, p3-live) and `demo/deephaven/server-log.ts`.
- `test/deephaven/desk.mjs`: p3-lanes, as the brief says. It starts the Kafka door, the deployment and the loader
  (`desk-server.ts`, p4-load), so it cannot run before phase 4.
- `test/deephaven/corpus.mjs`, `desk-rows.csv`: p2-lanes. The lane's second half is "the desk's screens equal DuckDB's",
  which the plan names as phase 3's proof; it reads `market.pure` and `environments.pure`.
- `test/deephaven/held-plan.ts`: p4-load, not p5-base. It is the market and feed pages' planner helper ("held" is the
  planner's held model), not the kept base. `server-base.ts` is p5-base's only file, and it has no test of its own.
- `demo/deephaven/model.ts`, `risk.ts`: q-risk-demo. `cube.ts`, `board.ts`, the cube, board, flat, walkthrough and
  record lanes and three benches are p3-lanes with q-risk-demo in `also`: all of them start `risk.app`.
- `demo/deephaven/site.mjs`: p2-lanes: its `startDeephaven` starts every lane's server; the rest is the risk demo's.
- `resolver/ClassSorts.java`: drop-214. It is the `sortBy->reverse` fix (inventory 1.3), independent of the cut and
  parked only because it rode in PR #214. No desk screen or trader service calls `->reverse()`.
- `resolver/StackBuilder.java`: p1-compiler (inventory 1.5). Only the `_Latest` filters need it; it may be p1-ingest's.
- `Deephaven.java`, `DeephavenBatch.java`, `SqlDialect.java`: p2-dialect, with p4-load hooks inside each.
- The planner doors `ingestPlans` (p1-ingest) and `deephaven` (p2-driver, p4-load) sit side by side in eleven files
  (`Boundary.java`, `TabExports.java`, `PlannerSurfaceTest`, the native and Python bindings, `planner-answer.ts`,
  `planner-protocol.ts`, `lite-planner.ts` and its test, `python-host.ts`). Each is p1-ingest, the other in `also`.
- `engine-client/src/timeline.ts`: p1-live-tab (`live-in-tab.ts` and `runner.ts` call it first), though it was written
  for Deephaven's steps. `types.ts`: p2-reader, since only `deephaven-rows.ts` calls its two new functions.
- `services/browser-pages.ts`: p1-datacube (code moved out of `browser.ts` unchanged). `window-columns.test.ts`:
  p2-dialect (plans on a Deephaven runtime, no server); could be p3-grids.
- `docs/TENET_CHARTER.md`, `docs/decisions/the-invariants.md`: p2-plan-node, not docs: a ruling amended for the steps.
- `docs/LITE_INVENTION_CENSUS.md` (p1-ema), `docs/OWN_CORPUS_DECISIONS.md` (p1-ingest): census documents the guards
  cite, so they go with their features. `query-store/src/context.ts`: p1-data-product; its path reads as p1-depot.

## Diffs that do not look like a feature of the branch

- Seventeen hand-written stress sources are edited in place (`30-store.pure` moves tables into ingests; thirteen files
  gain `_Latest` filters), and ten generated ones are regenerated (`94-fanout-services.pure`: +31,480, -25,567 lines).
  Ruling 3 keeps `main`'s generated copies and adds new files only: the ten should vanish, the seventeen need a home.
- `core/src/test/java/com/legend/integration/AsOfJoinCheckerTest.java`: tests of the as-of join over class queries.
  The fix is on `main` (PR #215); the tests stayed behind.
- `tools/guards/BUILD.bazel`: `-Xss16m` for `PlannedSqlTest`, added at a merge when the guard overflowed its stack on
  one of `main`'s generated files. A fix to `main`'s guard, not a feature.
- Comments only: `datacube/test/cancel.test.ts`, `HostOperationsJson.java`, `GrammarLevel.java`. `native-claims.tsv`
  (generated): one changed row exists only because of `ClassSorts` (drop-214).
- `datacube/src/ui/chart-form.ts`: the inventory's defect 2.9 (doubled "Labels:" controls) is gone from the staged file.
