# Legend Lite

A **clean-sheet implementation** of the [FINOS Legend](https://legend.finos.org/) platform's Pure language and engine in modern Java 21 — ~120K lines of compiler, designed and written anew, with [legend-pure](https://github.com/finos/legend-pure) and [legend-engine](https://github.com/finos/legend-engine) as its specification, and [legend-studio](https://github.com/finos/legend-studio) as its apps' (credited in [`NOTICE`](NOTICE); Apache-2.0, [`LICENSE`](LICENSE)). Legend Lite compiles Pure models and queries to SQL and executes them entirely inside the database — **zero rows are ever fetched into the JVM**.

**Start here:** [`AGENTS.md`](AGENTS.md) for the invariants, [`core/README.md`](core/README.md) for the per-package spec, [`docs/GATES.md`](docs/GATES.md) for what must be green.

---

## Architecture

Legend Lite compiles Pure models and queries to SQL and executes them entirely
inside the database — **zero rows are ever fetched into the JVM**.

The compiler is `core/src/main/java/com/legend/`. One driver — `com.legend.Compiler` —
owns step ordering across eleven phases. Every phase is the same method its own
unit tests exercise; there is no orchestrator-only code path.

```
text                                                             [FRONTEND]
  A  lexer/            Lexer.tokenize                 text → TokenStream
  B  parser/           ElementParser.parse            tokens → ParsedModel
  C  parser/           SpecParser.parse               tokens → ValueSpecification
  D  compiler/         NameResolver.resolve           simple name → FQN
  E  normalizer/       ModelNormalizer.normalize      ParsedModel → NormalizedModel
  F  compiler/element/ PureModelContext.from          → TypedElement + ModelContext
  G  compiler/spec/    SpecCompiler                   spec + model → TypedSpec
  G½ compiler/spec/    UserCallInliner.inlineBody     β-inline user calls
                                                                 [MIDEND]
  H  resolver/         StoreResolver.resolve          logical → physical TypedSpec
  I  lowering/         Lowerer.lower                  TypedSpec → sql.SqlQuery
                                                                 [BACKEND]
  J  sql/dialect/      SqlDialect.render              SqlQuery → SQL string
                                                                 [RUNTIME]
  K  exec/             PlanRunner.stream              a plan + a session → typed rows to a sink
```

**Phases A–F are model loading** — once per source. **G–K are query
execution** — once per query. `ModelContext` is the boundary: built once,
reused across queries.

Two things worth knowing before reading the code:

- **The parser is hand-written recursive descent.** There is no ANTLR in any
  pom. It is a byte-for-byte drop-in candidate for legend-engine's ANTLR
  parser — 22,725/22,725 elements currently emit identical protocol JSON
  (`docs/PARSER_DROP_IN.md`).
- **Errors carry a phase, not a letter.** `error/LegendCompileException.Phase`
  is `PARSE, RESOLVE, NORMALIZE, MODEL, TYPE, MAPPING, LOWER, EXECUTE`.

### Architectural invariants

The full list, with honest per-rule enforcement status, is in
[`AGENTS.md`](AGENTS.md). The four that matter most:

1. **The frontend does ALL typing** — single source of truth. If a type is
   missing downstream, fix the frontend.
2. **The Lowerer does NO type inference** — it reads typed HIR for structure
   and never infers. No SQL syntax, no SQL function names, no dialect import.
3. **The dialect owns ALL SQL rendering.** Core has exactly one entry point:
   `SqlDialect.render(SqlQuery)`. The MIR under `sql/` is sealed, pure data —
   no `toSql()`, no `String` field encoding a SQL operation.
4. **No fallbacks, no defaulting** — fail loudly. Every default branch is a
   hidden bug.

> **`engine/src/main/java/com/gs/legend/` is a frozen legacy implementation.**
> Its parser, compiler, model, plan and sqlgen packages are superseded by
> `core`. Only the HTTP server, LSP, diagram service, JSON writer and result
> serializers are still live. See `AGENTS.md` for when opening it is legitimate.

---

## What is Legend?

[Legend](https://legend.finos.org/) is an open-source data management platform created by Goldman Sachs and donated to FINOS. Define your data model once in Pure, map it to databases, query it with type-safe semantics.

Legend Lite reimplements this in a fraction of the code, with 100% SQL push-down.

| Dimension | Legend Engine (FINOS) | Legend Lite |
|-----------|----------------------|-------------|
| **Codebase** | ~2M LOC, 400+ Maven modules | ~171K LOC, 5 modules (compiler: 120K) |
| **Execution** | Mixed: some SQL, some in-memory | 100% SQL push-down — always |
| **Parser** | ANTLR4 (156 `.g4`, 14,568 generated lines) | hand-written recursive descent, **no ANTLR** |
| **Dependencies** | Hundreds of JARs | DuckDB, H2, JUnit |
| **Java version** | Java 11 | Java 21 (records, sealed interfaces, pattern matching) |
| **Databases** | Postgres, Databricks, Snowflake, etc. | DuckDB (primary), H2, SQLite |

---

## Feature Set

### Pure Language Support

| Feature | Status | Details |
|---------|--------|---------|
| **Classes** | ✅ | Properties with multiplicities (`[1]`, `[0..1]`, `[*]`), inheritance |
| **Associations** | ✅ | Bidirectional, to-one and to-many, navigable in queries |
| **Enumerations** | ✅ | Enum types with values |
| **Databases** | ✅ | Tables, columns, primary keys, joins |
| **Relational mappings** | ✅ | `~mainTable`, column mappings, `~filter`, `~distinct` |
| **M2M mappings** | ✅ | `~src`, expressions, conditionals, `~filter` |
| **Chained M2M** | ✅ | Multi-hop: A→B→C resolves to single SQL |
| **Association mappings** | ✅ | `@JoinName` traversal in M2M and relational |
| **Runtimes & connections** | ✅ | DuckDB InMemory, file-based, SQLite |
| **Imports** | ✅ | `import package::*;` |

### Query Operations (Relation API)

| Operation | SQL Translation | Example |
|-----------|----------------|---------|
| `filter({p\| ...})` | `WHERE` | `->filter({p\|$p.age > 30})` |
| `project(~[...])` | `SELECT` | `->project(~[name: p\|$p.name])` |
| `extend(~[...])` | `SELECT ... , expr AS col` | `->extend(~[full: p\|$p.first + ' ' + $p.last])` |
| `groupBy(~[keys], ~[aggs])` | `GROUP BY` + aggregates | `->groupBy(~[dept], ~[avg: x\|$x.salary : y\|$y->average()])` |
| `sort(ascending(~col))` | `ORDER BY` | `->sort(ascending(~name))` |
| `limit(n)` / `drop(n)` | `LIMIT` / `OFFSET` | `->limit(10)->drop(5)` |
| `slice(start, end)` | `LIMIT + OFFSET` | `->slice(0, 100)` |
| `distinct()` | `SELECT DISTINCT` | `->distinct()` |
| `select(~[cols])` | Column selection | `->select(~[name, age])` |
| `rename(~old, ~new)` | `AS` alias | `->rename(~firstName, ~first)` |
| `concatenate(rel)` | `UNION ALL` | `->concatenate(other)` |
| `join(rel, JoinKind)` | `JOIN` | `->join(other, JoinKind.INNER, ...)` |
| `size()` | `COUNT(*)` | `->size()` |
| `if(cond, \|then, \|else)` | `CASE WHEN` | `if($p.age < 18, \|'Minor', \|'Adult')` |
| `fold({e,a\| ...}, init)` | `LIST_REDUCE` | `->fold({e,a\|$a + $e}, 0)` |
| `match([...])` | `CASE WHEN` chain | Type-matching dispatch |

### Aggregate Functions

`sum`, `average`, `mean`, `count`, `min`, `max`, `stdDevPopulation`, `stdDevSample`, `variancePopulation`, `varianceSample`, `percentile`, `joinStrings`

### Scalar Functions

| Category | Functions |
|----------|-----------|
| **String** | `toLower`, `toUpper`, `trim`, `ltrim`, `rtrim`, `length`, `substring`, `indexOf`, `contains`, `startsWith`, `endsWith`, `replace`, `lpad`, `rpad`, `split`, `format`, `matches` (regex) |
| **Math** | `plus`, `minus`, `times`, `divide`, `abs`, `ceiling`, `floor`, `round`, `sqrt`, `pow`, `mod`, `rem`, `exp`, `log`, `log10`, `cbrt` |
| **Date/Time** | `today`, `now`, `adjust`, `dateDiff`, `datePart`, `year`, `month`, `dayOfMonth`, `dayOfWeek`, `dayOfYear`, `hour`, `minute`, `second`, `epochSecond`, `firstDayOfWeek`, `firstDayOfMonth`, `firstDayOfQuarter`, `firstDayOfYear`, `timeBucket` |
| **Boolean** | `and`, `or`, `not`, `isEmpty`, `isNotEmpty` |
| **Comparison** | `equal`, `lessThan`, `greaterThan`, `lessThanEqual`, `greaterThanEqual`, `in`, `isNull`, `isNotNull` |
| **Type** | `cast`, `toOne`, `toOneMany`, `toString`, `toInteger`, `toFloat`, `toDecimal`, `toBoolean`, `toDate`, `toDateTime` |
| **Collection** | `first`, `last`, `at`, `size`, `contains`, `range`, `zip`, `flatten` |
| **Variant** | `get`, `to(@Type)`, `toMany(@Type)`, `toVariant` |

### Window Functions

| Feature | Example |
|---------|---------|
| **Partition + sort** | `over(~dept, ascending(~salary))` |
| **Row number** | `extend(over(...), ~rn: {p,w,r\|$r->rowNumber($w)})` |
| **Rank / Dense rank** | `$r->rank($w)`, `$r->denseRank($w)` |
| **Ntile** | `$r->ntile($w, 4)` |
| **Lead / Lag** | `$r->lead($w, ~col, 1)`, `$r->lag($w, ~col, 1)` |
| **Running aggregates** | `$r->runningSum($w, ~col)`, `$r->runningAverage($w, ~col)`, `$r->runningCount($w)`, `$r->runningMin/Max($w, ~col)` |
| **Frame specs** | `rows(preceding(2), following(1))`, `range(preceding(unbounded()), current())` |

### Graph Fetch (Nested JSON)

Compiles the entire object graph to a **single SQL statement** using correlated subqueries:

```pure
Person.all()
  ->graphFetch(#{ Person {
      name,
      firm { legalName },
      dept { name, org { name } },
      addresses { city, country { name }, tags { label } }
  } }#)
  ->serialize(...)
```

| Feature | Status |
|---------|--------|
| Scalar properties | ✅ |
| To-one nesting (correlated subquery → `json_object`) | ✅ |
| To-many nesting (correlated subquery → `json_group_array`) | ✅ |
| **N-level recursive nesting** | ✅ |
| Multiple disjoint branches (firm + dept + addresses) | ✅ |
| Nested to-many inside to-many (addresses[*] → tags[*]) | ✅ |
| NULL FK handling at any depth | ✅ |
| `serialize()` pass-through | ✅ |
| Composition with `filter`, `sort` | ✅ |

### Association Navigation

| Pattern | SQL Strategy |
|---------|-------------|
| To-one in `project` | `LEFT OUTER JOIN` |
| To-many in `project` | `LEFT OUTER JOIN` (row expansion) |
| To-one in `filter` | `WHERE EXISTS (...)` — no row explosion |
| To-many in `filter` | `WHERE EXISTS (...)` — no row explosion |
| Multi-hop (Person→Dept→Org) | Chained JOINs |
| Self-join (Employee→Manager) | Aliased self-JOIN |
| Graph fetch nesting | Correlated subqueries |

### Model-to-Model (M2M)

| Feature | Status |
|---------|--------|
| Simple property transform (`$src.prop`) | ✅ |
| Expression transforms (`$src.a + ' ' + $src.b`) | ✅ |
| Conditional (`if/else → CASE WHEN`) | ✅ |
| Mapping filter (`~filter`) | ✅ |
| Chained M2M (A→B→C→relational) | ✅ |
| Association navigation via `@JoinName` | ✅ |
| Deep fetch (nested objects through M2M) | ✅ |
| Graph fetch through M2M | ✅ |

---

## Package Structure

The compiler lives in `core/`. See [`core/README.md`](core/README.md) for the
per-package contracts and [`AGENTS.md`](AGENTS.md) for the invariants.

```
core/src/main/java/com/legend/          418 files   120,629 LOC
├── lexer/          5 files    1,176   text → tokens (JDK-only)
├── parser/         9 files    9,287   ElementParser, SpecParser (hand-written
│                                      recursive descent — no ANTLR anywhere)
├── protocol/      35 files    5,318   upstream-shaped wire records + emitter
├── model/         40 files    3,649   parsed element definitions
├── compiler/     154 files   20,312   NameResolver; element/ (phase F);
│                                      spec/ (phase G — Typer, InferenceKernel,
│                                      32 per-construct checkers)
├── normalizer/    18 files   10,781   legacy mapping DSL → synthesized functions
├── resolver/      26 files   24,953   StoreResolver — logical → physical (phase H)
├── lowering/      34 files   11,483   Lowerer — TypedSpec → SqlQuery (phase I)
├── sql/           33 files    7,290   MIR (sealed, pure data) + dialect/ (phase J)
├── exec/          53 files    9,722   PlanRunner — a plan + a session → typed rows to a sink
├── plan/           5 files    1,601   plan representation
├── builtin/        1 file     1,959   the platform prelude (Pure.java)
├── lineage/        3 files    3,043   column-level lineage
├── testdatagen/    1 file     1,656   test-data generation
├── harness/       14 files    6,832   test-support surfaces
├── validation/     3 files      675   desugar validation
├── ide/            4 files      616   demand-driven indexing (dormant)
├── values/ error/ cache/               leaves
└── Compiler.java                      the one driver; BodyDriver (the body driver) is
                                       package-private behind Execution.runProgram
```

`engine/src/main/java/com/gs/legend/` (341 files, 47,949 LOC) is the **frozen
legacy implementation**. Only its HTTP server, LSP, diagram service, JSON
writer and result serializers are still live — everything else has a `core`
counterpart that supersedes it. See `AGENTS.md`.

---

## Quick Start

### Prerequisites

- **[Bazelisk](https://github.com/bazelbuild/bazelisk)** (as `bazel`) — it runs the
  Bazel release `.bazelversion` pins. Bazel fetches the JDK, every jar
  (MODULE.bazel, pinned by lock files) and the legend-engine / legend-pure release
  sources the tests read as the spec (pinned by sha256).
- **For the native warehouse, the platform's C toolchain on macOS and Windows** (on Linux Bazel fetches
  LLVM, a C library and zlib; its linker needs only the host's `libxml2`): on macOS Apple's Command Line Tools (`xcode-select
  --install`), on Windows Visual Studio 2022 Build Tools 17.6+ (below). A native build checks for it
  first and names what is missing (`tools/cc/host_cc.bzl`).
- An IDE: IntelliJ with the Bazel plugin opens the BUILD files as the project.

**On Windows**, four more things, once:

- **Developer Mode** on (Settings → System → For developers). Bazel makes real symlinks for
  the tests' runfiles (`.bazelrc`), which Windows allows only in Developer Mode or as admin.
- **[Git for Windows](https://git-scm.com/download/win)** at its default path. Bazel runs its
  bash (`.bazelrc` names `C:/Program Files/Git/usr/bin/bash.exe`). If your Git is elsewhere, or
  you use MSYS2's bash, repeat those two `.bazelrc` lines with your path in
  `%USERPROFILE%\.bazelrc`. The `.bazelrc` lines take precedence over finding MSYS2 on its own,
  so without that the first shell action fails, naming the missing `bash.exe`.
- **Bazelisk** as `bazel`: `winget install Bazel.Bazelisk` installs it as `bazelisk`, then, in
  a new PowerShell,
  `New-Item -ItemType SymbolicLink -Path "$env:LOCALAPPDATA\Microsoft\WinGet\Links\bazel.exe" -Target (Get-Command bazelisk).Source`.
- **Visual Studio 2022 Build Tools**, "Desktop development with C++": `bazel build //...` builds the
  native warehouse, which links with MSVC. Install it before Bazel first runs, or run
  `bazel fetch --configure --force` once after, since Bazel keeps the C++ toolchain it found first.

Bazel keeps its outputs in `C:\bzl` on Windows (`.bazelrc`, `startup:windows --output_user_root`), not under
your profile: the default path is long enough to push some test files past Windows' path limit. It needs
permission to create `C:\bzl` once.

Line endings need nothing in a fresh clone: `.gitattributes` keeps text files LF in the working
tree, whatever `core.autocrlf` says, and normalizes an editor's CRLF to LF on commit (the corpus and
the generated files are compared byte for byte). A clone made with `core.autocrlf=true` before
`.gitattributes` existed keeps its CRLF files until they are checked out once more.

### Build & Test

```bash
bazel build //...                 # everything
bazel test //core:core_tests      # the compiler suite (+ NullAway, which runs on every compile)
bazel test //...                  # every gate, and every generated file checked against its generator
bazel run //:update_generated     # regenerate every generated file from the pinned upstream release
bazel run //tools/bump -- 4.146.0 # move upstream to another release (docs/GATES.md)
```

Each gate is one test target; `docs/GATES.md` lists them.

### Run the Server

```bash
bazel run //core:server                  # LSP, query execution, SQL, diagrams
bazel build //core:server_folder         # what ships: bazel-bin/core/server_folder
```

The folder holds `server_deploy.jar` and DuckDB's native library beside it: `java -jar server_deploy.jar` finds the
library there. The jar moved alone reads DuckDB only where `--duckdb-library FILE` names the library.
On Windows, start it as `bazel run` does, with each thread's stack committed as it starts:
`java -XX:+UnlockDiagnosticVMOptions -XX:+AlwaysPreTouchStacks -jar server_deploy.jar` (why: `WINDOWS_STACK_FLAGS` in
`tools/java/defs.bzl`). Started there without them, it refuses to start and names them.

The server starts on **port 8080**. Point any legend-engine client (DataCube, for one) at `http://localhost:8080`.
It listens on the loopback interface only and serves pages from loopback origins (any port); set
`LEGEND_LITE_ALLOWED_ORIGINS` (comma-separated exact origins) to serve another page, and `LEGEND_LITE_BIND` to listen
on another address. A request whose `Origin` is not allowed is refused with 403.

**List the rights that each account needs**, on Postgres or Snowflake, before anything is deployed:

```bash
java -jar server_deploy.jar rights --model my-model --deployment trades::OnPostgres
```

It asks no database. It prints a script with a list for the account that gives rights (an administrator, your entitlements
service), one for the account that deploys, one for each ingest's account and one for each data product's readers: each right,
the statement that gives it, and why. Each list says who runs it and when, before the first deploy or after it, and a
statement says `<loads trades::Trades>` where that account's name goes. legend-lite runs none of it, and gives nobody a right.
An ingest's account can load and refresh, and can make, drop and give nothing; a reader can read the data product, and no table
behind it. After a change to the model, run it again: the lines that are new are given again. DuckDB has no accounts, and
BigQuery and Databricks are not listed yet.

**Make a deployment's tables**, on its history target (DuckDB, Postgres, Snowflake or BigQuery), before the first load, and
again after each change of the model:

```bash
java -jar server_deploy.jar deploy --model my-model --deployment trades::OnPostgres
```

A table that is there already keeps its rows and is given each column that the model has and it lacks: a dataset's has
to be optional, and a materialized view's is filled by its next refresh. A column taken away or of another type, or
another key, is refused by name before anything is changed. No other command makes a table or a column: whoever loads
and refreshes needs no right to make anything.

**Load a delivery's files** as an ingest's next batch, on a deployment's history target (DuckDB, Postgres, Snowflake
or BigQuery):

```bash
java -jar server_deploy.jar load --model my-model --deployment trades::OnPostgres --ingest trades::Trades \
  --file TRADES=emea.csv --file TRADES=amer.csv --rows TRADES=240
```

All the files of a delivery are named, and it lands whole or not at all. One that is empty is refused by its name, unless
`--may-be-empty TRADES` says that it is meant, and `--rows` is how many rows were sent: any other number is refused. A file whose format says that it has a header is read by its columns' names, in any order: a column that
the model lacks is not read, and the answer says so (`not_read`); one that the file lacks is refused, unless
`--may-be-missing BOOK` says that it may be, and is then empty in each of its rows. A value that its column does not hold
is refused by its file and the line of it, the header's being line 1. A file is laid out as the ingest's format says, and what that leaves out is Legend's default: a comma between values,
no header and no quote. A file with a first line of its columns' names and values in double quotes is
`Delta<CSV(parseHeader=true, quoteCharacter='"')>`. On DuckDB and Snowflake a file may be a Parquet one
(`Delta<Parquet>`): the dataset's columns are read by their names, any other column of the file is not read, and a
file that has not one of them is refused. On DuckDB, Postgres and Snowflake it may be a JSON
one (`Delta<JSON>`): one object a line, a member of a column's name that column's value; a member of any other name
is not read.
`java -jar server_deploy.jar load --help` says the rest: a delivery's id, how a model says for good that a file may be empty, how a load
signs in, what it answers. Snowflake's JDBC driver and BigQuery's are not in the jar: with one, a load is
`java -cp server_deploy.jar:snowflake-jdbc.jar com.legend.server.jetty.Main load ...`.

On Snowflake a file that is in S3 already need not come down to be sent up again: `--address` says where it is, and
Snowflake reads it there.

```bash
java -cp server_deploy.jar:snowflake-jdbc.jar com.legend.server.jetty.Main load --model my-model \
  --deployment trades::OnSnowflake --ingest trades::Trades --request eod-2026-12-22 \
  --address TRADES=@LANDING/2026-12-22/trades.csv
```

`LANDING` is a stage over the bucket, which somebody with the rights makes once and grants to whoever loads: no key to the
bucket is in the model, the plan or legend-lite. It is looked for in the schema the ingest's tables are in, unless its name
says another (`@OPS.LANDING/...`). A file in a public bucket is named by its own address (`s3://bucket/trades.csv`). Such a
load needs a `--request`.

On Snowflake the tables can be Iceberg ones, which other programs read too: the deployment says
`history: trades::Snowflake as Iceberg;`, and nothing else changes. They are in Snowflake's own
catalog, in the storage the database or the account names, else Snowflake's own. A text there has no length to be held to,
and a `Timestamp` keeps nanoseconds from 1677 to April 2262, a `DateTime` microseconds and any year. A view's column that
may hold a `Timestamp`'s time keeps what that one does, so a "no end" of 9999-12-31 beside one needs a `DateTime`. A table
that is there already is not turned into one: give the ingest a dataset group of its own.

**The same `deploy` puts a data product's access points** in that database, so that any tool that speaks SQL reads them:
each becomes a view, or a function where it takes parameters, in a schema named for its product.

```sql
SELECT * FROM trades__desk.positions;
SELECT * FROM trades__desk.trades_at('XLON');          -- on Snowflake: FROM TABLE(trades__desk.trades_at('XLON'))
```

`#P{trades::Desk.positions}#` reads that view, so whoever may read it needs no right on the tables behind it, a product is
deployed before it is read, and a change to it is seen once it is deployed again. Another team reads it on a deployment of
its own, on the same database, joined to its own tables and classes. A deployment works out from its tables only what its
`deploys` names; a team that only asks writes `deploys: [ ]`. `currentUserId()` alone is its reader's, the database user who is querying, so a filter on it gives each
reader their own rows. Deployed again, one may compute something else and gain columns, and is refused where a column is taken away,
renamed or of another type: such a change is an access point of its own. A new column may stand anywhere in the model; on
Postgres and Snowflake each deployed one keeps its place in the view and the new one goes last, and on DuckDB they stand as
the model gives them. Where nobody uses it yet, its owner may choose to drop it instead, by the statement that the refusal
gives, and deploy again; whoever read it has to be given the right again. A model that is newer than what is deployed is
told so: "... is not there as this model has it: deploy trades::OnPostgres first".

After the first deploy an administrator, or your entitlements service, says who may read, on Postgres and Snowflake, by the
statements that `rights` lists; what they give stays when it is deployed again:

```sql
GRANT USAGE ON SCHEMA trades__desk TO reader;
GRANT SELECT ON trades__desk.positions TO reader;
GRANT EXECUTE ON FUNCTION trades__desk.trades_at(varchar) TO reader;   -- on Snowflake: GRANT USAGE ON FUNCTION
```

**A team that builds on another's product** keeps rows worked out over it as a materialized view, or shares a product of its
own over it. For that it is given, beside each access point it reads, the view of that name and `_refreshed`, which every
deploy makes: which state of its feeds the access point is of, and what it stands on of other teams.

```sql
GRANT SELECT ON trades__desk.positions_refreshed TO reader;
```

Its `refresh` lands nothing where the other team has changed no row and no logic, and its record says which state it read. All
of a refresh is of one state of the others. A deploy that would close a circle is refused, and so is one that may not read
what it stands on. `refreshed` and `refreshed_from` say the same of a whole product, for people.

`java -jar server_deploy.jar deploy --help` says the rest: what is refused, and who may read.

**Check a data quality rule** over what has landed, or over any table the rule's query reads:

```bash
java -jar server_deploy.jar check --model my-model --deployment trades::OnPostgres --rule trades::TradeRules --rows 10
```

It prints how many rows break each of the rule's validations, then up to that many of the rows, each with an id that is
the same whenever it is asked for. Of a rule on a class, which says itself where it runs, it prints how many objects
break each constraint the rule names, then those objects, one a line as JSON, each with every constraint it breaks. Of a
comparison of two relations, as a dataset and the table it is loaded from, it prints how many rows differ, then what
either side holds of each: a row that changed, one that only one side has, and one that a side has twice. It exits with 1
where anything breaks the rule, so whatever runs it after a load can hold back who reads. A rule is a query as any other,
and changes nothing. `java -jar server_deploy.jar check --help` says the rest.

**From anywhere else:** the compiler answers the plan of the same load, refresh or deploy (`POST
/api/lite/v1/deployment/plan`, on every build of it), and a runner beside your code runs it. A page runs one on its own
DuckDB, from the files a person chose in it (`engine-client/src/doors/deployment.ts`), and the history it keeps there is
gone when the tab is closed or reloaded:

```ts
const file = input.files[0];
await runsInTab(tab, tab.engine, planner).deploymentRun(model, 'trades::OnDuckDb', {
  load: { ingest: 'trades::Trades', files: [{ dataset: 'TRADES', name: file.name, bytes: new Uint8Array(await file.arrayBuffer()) }] },
});
```

On Snowflake a page needs no server either: it sends the plan to Snowflake itself, as the person signed in there
(`engine-client/src/doors/snowflake.ts`), whose own rights decide what they may do. A load names a file that Snowflake can
already read:

```ts
const snowflake = runsOnSnowflake({ signIn: async () => ({ token, kind: 'OAUTH' }) }, planner);
await snowflake.deploymentRun(model, 'trades::OnSnowflake', {
  load: { ingest: 'trades::Trades', request: 'eod-2026-12-22', files: [{ dataset: 'TRADES', address: '@LANDING/2026-12-22/trades.csv' }] },
});
```

One that a person chose on their computer is given by its bytes. The page sends it as text, and Snowflake writes it into the
person's own storage there (`@~`), which nobody else can read. The load reads it there and takes it away as it ends:

```ts
await snowflake.deploymentRun(model, 'trades::OnSnowflake', {
  load: { ingest: 'trades::Trades', files: [{ dataset: 'TRADES', name: file.name, bytes: new Uint8Array(await file.arrayBuffer()) }] },
});
```

That is for a CSV or a JSON file in UTF-8, of 128 MB at most, on an account that lets its people write to their own storage:
where an administrator has set `PREVENT_UNLOAD_TO_INTERNAL_STAGES`, Snowflake refuses it, in its own words. For those
accounts, for larger files and for Parquet, give the page a `link`: a service of yours that answers where to send a file, on
S3. A page that has one sends every file by it, whatever its kind; one that has none sends text, and refuses the others by
name. Lite never tries the other way.

```ts
// {name, size, digest} -> {link, headers, address}: S3's signed PUT, the headers it was signed with, where Snowflake reads it:
// a new address each time, since a load takes away the file at its own
const link = async (file) => (await fetch('/upload-link', { method: 'POST', body: JSON.stringify(file) })).json();
const snowflake = runsOnSnowflake({ signIn, link }, planner);
```

The headers hold the file's SHA-256 (`x-amz-checksum-sha256`), so that S3 takes that file alone. Somebody sets the bucket up
once: it takes files with such headers from your page's address, and lets the page read that one of the answer; Snowflake may
read the folder and delete in it, since a load takes its file away as it ends; and what is left there is deleted after a day.

Lite's server gives such links too, to a person it knows by their Kerberos ticket, so to a page on the server's own address. It is
started with `--kerberos-keytab` and with `--uploads FILE`, which says where the files go and with which key:

```
bucket = acme-uploads
region = us-east-2
folder = lite
address = @LAKE.LANDING.UPLOADS
keyId = ...
secretKey = ...
```

`address` is the stage that reads that folder. The key needs one right, `s3:PutObject` on `arn:aws:s3:::acme-uploads/lite/*`. FILE is
a secret, so let the server's own user alone read it; another key put in it signs the next link.

```ts
const lite = new LiteServer('/api');
const snowflake = runsOnSnowflake({ signIn, link: (file) => lite.deploymentLink(file) }, planner);
```

Each of these loads then refreshes the ingests marked `autoTrigger=true` whose materialized views read what it landed, as the
server's command does, and answers in `next` what each of them did or why it failed.

Python runs one on a DuckDB file, on Postgres, on Snowflake, or by DuckDB on Iceberg tables in a catalog
([`python/README.md`](python/README.md)).

Lite's server runs one too, in Postgres as the person who asks, so Postgres's own grants say what they may do. It knows them
by the Kerberos ticket their request hands on, so the server is started with a key (`--kerberos-keytab`) and the model's
connection says `auth: DelegatedKerberos;`. A load's file goes first, by its SHA-256:

```bash
curl --negotiate -u : --delegation always -T trades.csv \
  http://lite.example.com:8080/api/lite/v1/deployment/files/$(sha256sum trades.csv | cut -d' ' -f1)
curl --negotiate -u : --delegation always -d @load.json http://lite.example.com:8080/api/lite/v1/deployment/run
```

`load.json` is what `deployment/plan` takes: the model's text, the deployment and the command.

On Snowflake it knows them by a token of their own, in place of the ticket, and needs no key: each request carries it in
`X-Snowflake-Token`, and its kind, `OAUTH` or `PROGRAMMATIC_ACCESS_TOKEN`, in `X-Snowflake-Token-Type`. The server opens
Snowflake with it for that request alone, keeps and logs it nowhere, and never uses the key that the model's connection
names. Put https in front of a server that other machines reach. Snowflake's JDBC driver is not in the jar, and reads its
answers only in a Java that is started so:

```bash
java --add-opens=java.base/java.nio=ALL-UNNAMED -cp server_deploy.jar:snowflake-jdbc.jar com.legend.server.jetty.Main 8080
```

**Ask it a query** from a page's own code, or from Python, as whoever is signed in to that database, so that its own grants
and row policies say what they see. A page asks Snowflake itself:

```ts
const query = await planner.queryParse('{desk: String[1]|#I{trades::Trades.TRADES}#->latest()->filter(t|$t.DESK == $desk)}');
const { columns, rows } = await snowflake.queryRun(model, query, 'trades::OnSnowflake', { desk: 'FX' });
```

A value that a query takes goes to the database beside it, and is never written into it. A pivot may leave its columns to the
data: it is two queries then. From a page, Snowflake takes no value declared a `Number`, since only the value itself says
which kind it is: declare it an `Integer`, a `Decimal` or a `Float`.

Each value comes back exact, as a page's own DuckDB and lite's server (`LiteServer.queryRun`, which a page asks for Postgres)
give one: a whole number past 2^53 with every digit, a decimal's digits as they are, a day, a time and a date-time as their
text. Python's `ll.run_query` asks DuckDB, Postgres and Snowflake.

**Check a data quality rule** wherever a query runs, from a page (`engine-client/src/doors/rule-check.ts`) or from
Python (`ll.check_rule`): each validation, how many rows break it, and those asked for; of a rule on a class, each
constraint it names, how many objects break it, and those; of a comparison, the rows that its two sides do not hold alike.

```ts
const asked = { rule: 'trades::TradeRules', deployment: 'trades::OnSnowflake', rows: 10 };
const { columns, rules } = await checkRule(snowflake, planner, model, asked);
```

**DataCube opens a deployment or a data space on Snowflake** with no server of lite's: its queries, Load a file (a CSV or a
JSON one), Refresh and Deploy go from the page to Snowflake as the person signed in there. They paste a token of their own, which stays in the tab, or a
service of your company's gives the page one, which `config.json` names beside the page:

```json
{ "signIn": { "Snowflake": "https://auth.example.com/snowflake" } }
```

The page asks that address with the person's cookies and `?account=<the account's address>`, and again when Snowflake no
longer takes the token. It answers as OAuth does: `{"access_token": "..."}`.

With `"roads": { "Snowflake": "server" }` beside `legendLite`, the same goes through lite's server, to which the page sends the
person's token. The address of that server is then the one `config.json` names, and never one that a link to the page does.

**Your own Deephaven server** (queries run on it, and a deployment's data loaded into it): read
[`docs/USING_DEEPHAVEN.md`](docs/USING_DEEPHAVEN.md) first. Deephaven is not under Apache 2.0, and its licence limits who
may define the schemas of the tables lite's loader makes there.

---

## HTTP API

legend-lite serves legend-engine's own `pure/v1` API: the same requests and the same answers,
so a client written for legend-engine runs against legend-lite unchanged
(`datacube/docs/ENGINE_API_CONTRACT.md`; parity tests in `core/src/test/java/com/legend/server/`).

| Method | Endpoint | legend-engine's call |
|--------|----------|----------------------|
| `POST` | `/api/pure/v1/grammar/grammarToJson/lambda` | a query's text to its lambda JSON |
| `POST` | `/api/pure/v1/grammar/grammarToJson/model` | a model's text to its PMCD JSON |
| `POST` | `/api/pure/v1/compilation/lambdaRelationType` | a query's result columns and their types |
| `POST` | `/api/pure/v1/execution/generatePlan` | the query's execution plan, carrying its SQL |
| `POST` | `/api/pure/v1/execution/execute` | the query run: its columns, the SQL it ran, its rows |
| `POST` | `/lsp` | LSP JSON-RPC: diagnostics, completions, hover |
| `POST` | `/engine/diagram` | a class diagram from a Pure model |
| `GET` | `/health` | health check |

The model travels as text (`{"_type": "text", "code": ...}`); the runtime rides the query
(`->from(runtime)`) or the request (`"runtime": {"_type": "runtimePointer", "runtime": ...}`).

---

## The Pure Language

Pure is Legend's modeling and query language. Define **what your data looks like** (classes), **where it lives** (databases + mappings), and **how to access it** (runtimes). Query with type-safe expressions that compile to SQL.

### Classes & Associations

```pure
Class model::Person {
    firstName: String[1];
    lastName:  String[1];
    age:       Integer[1];
}

Class model::Address {
    street: String[1];
    city:   String[1];
}

Association model::Person_Address {
    person:    Person[1];
    addresses: Address[*];
}
```

Multiplicities: `[1]` required, `[0..1]` optional, `[*]` collection.
Types: `String`, `Integer`, `Float`, `Decimal`, `Boolean`, `Date`, `DateTime`, `StrictDate`.

### Databases & Mappings

```pure
Database store::DB (
    Table T_PERSON (ID INTEGER PRIMARY KEY, FIRST_NAME VARCHAR(100), LAST_NAME VARCHAR(100), AGE INTEGER)
    Table T_ADDRESS (ID INTEGER PRIMARY KEY, PERSON_ID INTEGER, STREET VARCHAR(200), CITY VARCHAR(100))
    Join Person_Address(T_PERSON.ID = T_ADDRESS.PERSON_ID)
)

Mapping model::M (
    Person: Relational {
        ~mainTable [store::DB] T_PERSON
        firstName: [store::DB] T_PERSON.FIRST_NAME,
        lastName:  [store::DB] T_PERSON.LAST_NAME,
        age:       [store::DB] T_PERSON.AGE
    }
    Address: Relational {
        ~mainTable [store::DB] T_ADDRESS
        street: [store::DB] T_ADDRESS.STREET,
        city:   [store::DB] T_ADDRESS.CITY
    }
    model::Person_Address: AssociationMapping (
        person:    [store::DB]@Person_Address,
        addresses: [store::DB]@Person_Address
    )
)
```

### Model-to-Model Mappings

```pure
Class model::RawPerson { firstName: String[1]; lastName: String[1]; age: Integer[1]; isActive: Boolean[1]; }
Class model::Person    { fullName: String[1]; ageGroup: String[1]; }

Mapping model::M2M (
    Person: Pure {
        ~src RawPerson
        ~filter $src.isActive == true
        fullName: $src.firstName + ' ' + $src.lastName,
        ageGroup: if($src.age < 18, |'Minor', |if($src.age < 65, |'Adult', |'Senior'))
    }
)
```

Chained M2M: `PersonSummary →(Pure) Person →(Pure) RawPerson →(Relational) T_PERSON` — resolves to a single SQL statement.

### Runtimes & Connections

```pure
RelationalDatabaseConnection store::Conn { type: DuckDB; specification: InMemory { }; auth: NoAuth { }; }
Runtime test::RT { mappings: [model::M]; connections: [store::DB: [environment: store::Conn]]; }
```

### Queries

```pure
// Tabular
Person.all()->filter({p|$p.age > 30})->project(~[name: p|$p.firstName, age: p|$p.age])

// Association navigation
Person.all()->filter({p|$p.addresses.city == 'NYC'})->project(~[name: p|$p.firstName])

// GroupBy
Person.all()->project(~[dept: p|$p.dept.name, sal: p|$p.salary])
  ->groupBy(~[dept], ~[avg: x|$x.sal : y|$y->average()])

// Graph fetch — N-level nested JSON
Person.all()
  ->graphFetch(#{ Person { name, firm { legalName }, addresses { city, country { name } } } }#)
  ->serialize(#{ Person { name, firm { legalName }, addresses { city, country { name } } } }#)
```

Every query compiles to a **single SQL statement**. Associations → JOINs, to-many filters → EXISTS, graph fetch → correlated subqueries, M2M → inline expressions.

---

## Testing

```bash
bazel test //...                  # all of it
bazel test //core:core_tests      # gate 1: the compiler suite + guardrails
bazel test //spec:judge_lanes     # the corpus on DuckDB and H2 under both judges
bazel test //pct:pct_duckdb       # the engine's own PCT suites against legend-lite
bazel test //parser-equivalence:parser_parity   # byte-equivalence vs legend-engine's parser
```

The upstream sources are declared inputs, so these never skip for a missing
checkout, and never run against the wrong one. Test logs and outputs land in
`bazel-testlogs/<package>/<target>/`.

---

## Project Stats

Derived 2026-08-06. Counts are `find src/main -name '*.java'`; test totals are
from surefire reports.

| Metric | Value |
|--------|-------|
| `core` (the compiler) | 418 files / 120,629 LOC main; 91 test files |
| `engine` (legacy + server) | 341 files / 47,949 LOC main; 104 test files |
| Total main source | ~171,000 LOC across 5 modules |
| `core` tests | 1,713 |
| `engine` tests | 2,730 (default suite; `heavy` group excluded) |
| PCT | 1,109 run, 0 failures, 36 ledgered expected failures, **nothing skipped** |
| Parser equivalence | **22,725 / 22,725** byte-identical, 0 DIFF |
| Rejection parity | 43 / 43 pins, 40 line-exact, 28 column-exact |
| Relational corpus | 2,575 run / 2,298 pass (2,798 / 2,398 incl. excluded stereotypes) |
| Java version | 21 |
| Dependencies | DuckDB, H2, JUnit 5 — **no ANTLR** |

---

## License

Apache License 2.0 ([`LICENSE`](LICENSE); SPDX: `Apache-2.0`). What legend-lite takes from FINOS Legend's legend-pure, legend-engine and legend-studio, and the notices it carries, are in [`NOTICE`](NOTICE); the third-party software its products redistribute, with their licenses, is in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
