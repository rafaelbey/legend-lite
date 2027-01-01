# Querying a data product: its model access group and its access points, from a query, Query and DataCube (2026-12-18)

**Signed off:** the user, 2026-12-19: "2 - A yes", to this page as put, with its one question answered as recommended
("the product lists its runtimes, as legend-studio's products do"). That answer rested on an upstream fact this page
had wrong: legend-studio's products list no runtimes. Put to the user again the same day with the fact corrected:
"Dataproducts yes", to following legend-studio (below, "Answered by the user"). What it rests on: the user, 2026-12-18,
asked whether the consumer side of data products needs fixing too, and given the recommendation (a design now, built
as a unit of its own right after phase 1 of `docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md` lands): "Data product yes".
Phase 1 landed on 2026-12-19 (its last unit, the market demo, #345).

**Amended 2026-12-22** by `docs/designs/2026-12-22-lakehouse-end-to-end.md`, signed that day, whose step 1 builds this
page: an access point whose function takes parameters is read with their values in brackets, and `#I{ingest.dataset}#`
is read in that step too, not by the materialized views' step first. Lite's own compile types every access point's
function, as it types every body (`docs/decisions/check-what-is-asked.md`).

**Amended again 2026-12-22**, the user: "Yes, data space for models and deployment for tables". A model opens through a
data space, and a table (an access point, a dataset) on a deployment. This replaces offering a product the project's
runtimes; the approach, the proof and "Answered by the user" below say it.

## The problem

On `main` a data product (`###DataProduct`) is declared, checked and deployed: a deployment lands what it reads
(`planner/DataProducts.java`, upstream's `dependencyDatasets`). A consumer reaches it one way only: a data space's
execution context that names `mappingProvider: product.group`, whose mapping the compiler checks
(`ModelIntegrity.requireProvider`) and the query store uses (`query-store/src/context.ts` `providedMapping`). Nothing
else reads a product:

- an access point's function is checked and run by no consumer: no query can read it;
- Query and DataCube cannot open a product, only a data space whose context names one;
- a saved query whose context is a product's is refused ("the query has no execution context legend-lite serves").

The Deephaven line never had more (its data product files are `main`'s), so no phase of the landing plan builds this.
The deployment design ordered it after the Deephaven line ("Data products served", §15.7 item 4, 2026-11-16).

## What upstream does (read, not recalled)

- **legend-engine 4.145.0, the pin**: a saved query's execution context may be a product's
  (`legend-engine-application-query`, `QueryExecutionContext`'s subtypes): `dataProductModelAccessExecutionContext`
  (`dataProductPath`, `accessPointGroupId`), `dataProductLakehouseAccessExecutionContext` (`dataProductPath`,
  `accessGroupId`, `accessPointId`) and `dataProductNativeExecutionContext` (`dataProductPath`, `executionKey`). The
  pinned engine has no data product grammar or compiler, and no `P` accessor: those are legend-studio's and the
  Lakehouse's. Read in the pinned source (Bazel's `@legend_engine_src`, the tag `legend-engine-4.145.0`):
  `legend-engine-application-query/src/main/java/org/finos/legend/engine/application/query/model/`, its
  `QueryExecutionContext.java` (`@JsonSubTypes`), `QueryDataProductExecutionContext.java` (`dataProductPath`) and the
  three `DataProduct*ExecutionContext.java`; none of its 156 grammars (`*.g4`) names a data product or an access point.
- **legend-studio**, read at `d0dd7ee` (2026-12-17): `packages/legend-graph`'s data product protocol
  (`V1_DataProduct.ts`, `V1_DataProductSerializationHelper.ts`, `V1_RelationStoreAccessor.ts`) and
  `packages/legend-query-builder`'s `DataProductQueryBuilderState.ts`. The Query app opens a product three ways.
  **Model access**: a model access group's mapping with a runtime the app offers, not one the product names. A model
  access group (`V1_ModelAccessPointGroup`) holds its mapping, featured elements, diagrams and secure views, and no
  runtime: `V1_DataProductRuntimeInfo` (an id, a description, a runtime) is declared and held by no field, as the
  deployment design found at `9775e72` (§15.3: "a model group carries no runtimes"). The runtimes the app offers a
  group are the project's own Lakehouse runtimes, then its dependencies' (`GraphManagerState.usableRuntimes`, kept to
  `LakehouseBaseRuntime`), the first chosen and a picker shown when there are more, or a Lakehouse runtime the app
  makes (`withAdhocRuntime`); an access point is offered the same list. **Lakehouse access**: an access point read as
  a relation, `#P{product.accessPoint}#` (the value specification's accessor kinds `>`, `I`, `P`, `SQL`), in the
  protocol a class instance of type `P` holding `path` (the product's full name, then the access point's id) and
  `parameters` (`V1_DataProductAccessor`). **Native**: an execution key naming a mapping and a runtime. How an access
  point is served on its target is not public. This page first read these from
  `docs/DEEPHAVEN_TABLES_AND_SOURCES_2026_10_29.md` (Appendix A, at `18a8f8f`) and
  `query/docs/UPSTREAM_QUERY_CENSUS.md` (§3.4 and §4, at `8dc8e4ce`), and said the group carries compatible runtimes
  and a default: corrected 2026-12-19, before any of it was built.
- **How a query on a product is written**, at `d0dd7ee`: a model access query `->with(product)->from(runtime)`
  (`attachWithFromQuery`), an access point's `#P{product.accessPoint}#->...->from(runtime)`
  (`attachRuntimeFromQuery`; legend-cube's own test writes
  `#P{sales::products::OrdersProduct.daily_orders}#->limit(11)->from(cube::dataProduct::Runtime)`). The census at
  `8dc8e4ce` had recorded `->from(dataProduct, runtime)`. The second pull request writes what upstream writes, at the
  commit it names.

## The approach

No new mechanism: one accessor kind beside `#>{db.table}#`, compiled by the machinery that already inlines a function,
and the provider context `main` already resolves.

1. **An access point read as a relation, `#P{product.accessPoint}#`.** The parser reads the accessor kind `P`
   (`SpecParser`'s island switch, beside `>`) when the island holds a product's name, a `.` and an access point's name,
   and nothing else. legend-pure's legacy graph fetch rooted at a class named `P` (`#P{name}#`, read at the platform
   door alone: `SpecParser.parseDsl`'s `default` arm) holds a tree of properties, never a name with a `.` in it, so it
   parses as today and no program changes meaning; at another door a `#P{...}#` that is no access point's read is
   refused by name, naming the form. The compiler finds the product by its full name (`ModelContext.findDataProduct`)
   and the access point in it, type-checks the access point's function when a query first reads it (demand-driven, as a
   function body is), and the read is that function's relation, the rest of the query composed on it, as a call to a
   function returning a relation is inlined (step G½). No new SQL: what the function reads (`#>{db.table}#` over the
   ingest's database) lowers as it does today. It runs on the runtime the query is run on, as a query over the ingest's
   database does today; an access point with a target is served only on a runtime of that engine and refused by name
   elsewhere (the deployment design's §7). What it reads is there where a deployment landed the product (§7: with no
   target, an access point is served wherever its product is deployed): a tab's DuckDB lands what its deployment lands;
   a Deephaven server is checked when a desk first connects to it, every table missing named before any query runs (the
   register's `check-on-connect`); on any other database a read of a table nobody landed fails as a query of that table
   fails today, naming it. The product names no runtime, as upstream's names none: the access point is opened on a
   deployment (answered below).
2. **A model access group is opened through a data space** whose execution context names it (`mappingProvider:
   product.group`) and a runtime, as `main` already resolves one. A group no data space names is not opened by itself
   (answered below).
3. **A query runs on a deployment** as it runs on a runtime: whoever runs it names the deployment where they would name
   a runtime (a query's own `->from(...)` still takes a runtime alone). Its live target is the database, and the tables
   it loads are the ones the query may read: a read of any other is refused by name when the query is planned. The
   compiler lists a project's tables, each with the deployments that serve it, or why there is none; an access point
   that reads a class rather than a table is held to that class's tables when it is opened, not in the list.
4. **Query, DataCube and the query store.** Query opens models, through data spaces. DataCube's source picker lists a
   project's models (a data space's context, then a class) and its tables (a deployment, then a dataset or an access
   point, the values it takes asked for). The query store reads upstream's contexts by their names and fields. An access
   point's and a dataset's open in DataCube on a deployment, asked for where several serve the table; Query refuses
   them, naming DataCube. A model group's own, which only upstream's Query writes, is refused, saying to open the model
   through a data space. A DataCube page keeps the deployment each grid was opened on.
5. **The market demo shows it**: `desk::Desk` (`datacube/demo/deephaven/market/market.pure`, phase 1) gains access
   points over the desk's tables, opened as grids in the tab and on the Deephaven server.

Each lite choice that upstream does not show is a register row: the data product's row
(`docs/register/data-product-shape.md`) is amended for the accessor (legend-studio's, which the pinned engine does not
read). A product names no runtimes, as upstream's names none, so their fields stay refused by name, as today.

## What it will not do

- **Native model access** (`nativeModelAccess`) stays refused by name, as today.
- **Entitlements, access requests, contracts, the marketplace**: the Lakehouse's services, not lite's.
- **`#I{ingest.dataset}#`**, an ingest's dataset read directly: the materialized views' step reads it first
  (§15.7 item 3).
- **A product's tests, sample values, secure views, diagrams and featured elements** stay refused by name.
- **Nothing for Deephaven**: an access point on a Deephaven runtime plans like any query (phase 2, on `main`).

## The proof

- Core tests on DuckDB: `#P{}#` parsed, compiled and run (an access point's rows are its function's, and a query on it
  composes); an access point read where its tables were never landed failing as a query of them fails, naming the table;
  an access point with a target refused by name on another engine; an unknown product or access point refused by name; a
  `#P{...}#` that is no access point's read refused by name at the lite and engine doors; the legacy `#Class{...}#`
  graph fetch unchanged at the platform door, for a class named `P` too.
- A query on a deployment: planned over what it loads, a read of any other table refused by name; every table of a
  project listed with its deployments, or why there is none.
- The query store: an access point's and a dataset's contexts read as the table they name; the model group's own and the
  native one refused by name.
- DataCube, in the tab and on a real Deephaven server: a class of the desk's data space, a dataset and one of
  `desk::Desk`'s access points opened from the source picker as grids that tick, the page saved and opened again; the
  same dataset and access point opened from saved queries, the deployment asked for.
- No test's answer moves: every program `main` runs today is untouched (no program reads `#P{}#` yet).

## Answered by the user

1. **Where a model group's runtime comes from when it is opened directly.** First answered 2026-12-19, "2 - A yes", to
   the recommendation then put: carry the group's `compatibleRuntimes` and `defaultRuntime`, "as legend-studio's
   products do". legend-studio's products carry neither (above, read at `d0dd7ee`), so the answer's two halves
   disagreed, and the question went back to the user the same day with the fact corrected and three choices: follow
   legend-studio; carry runtimes of lite's own on the product (a new difference from upstream, with a register row,
   that legend-studio could not read back); or the runtime of a deployment that deploys the product (every project that
   queries one would need a deployment). **Answered** 2026-12-19, "Dataproducts yes", to the first: the product
   declares no runtimes (their fields stay refused by name, as today); opening a model group or an access point offers
   the project's runtimes that can serve it, the project's own before its dependencies', the first by default and the
   others in Run on. Its downside, as put to the user: the model's author cannot choose which runtime opens first; the
   reader switches in Run on. Which runtimes "can serve it" is lite's reading, since upstream keeps the project's
   Lakehouse runtimes (`LakehouseBaseRuntime`), a kind lite has not: a runtime one of whose connections binds each store
   the group's mapping or the access point's function reads; where none can, opening it is refused by name, naming the
   stores (upstream makes a Lakehouse runtime of its own, `withAdhocRuntime`, which lite cannot). The second pull
   request records both in the data product's register row.
2. **Where one is opened, asked again.** Building answer 1 showed what it needs: a rule that picks among the project's
   runtimes (the desk's project has 55, all but two of them the trading model's own), when the model already says where
   each thing runs. A data space's execution context names its model's runtime; a deployment says which database loads
   which tables. **Answered** 2026-12-22, "Yes, data space for models and deployment for tables", in place of the first
   answer. Its downsides, as put to the user: a table nobody has deployed cannot be opened, and DataCube says why, a
   product over tables something other than lite loads among them; and a deployment is lite's own element (Legend
   deploys by a button, its servers remembering where), so a project written for Legend has none until one is added. Not
   chosen: a runtime made up for each deployment, in the model or by each app; picking a runtime by its connections. Once
   a deployment keeps history (step 2 of `docs/designs/2026-12-22-lakehouse-end-to-end.md`), what is picked is the
   deployment and which of its two targets, live or history.

## Tier and landing

Tier 2 (`core/`'s parser and compiler; a register row amended), with the query store's and DataCube's TypeScript. Two
pull requests off `main`, each audited and merged by the merge flow, now that phase 1 has landed: first the accessor
(core, with its tests and the register row), then a query on a deployment, Query, DataCube, the query store and the
demo's access points.
