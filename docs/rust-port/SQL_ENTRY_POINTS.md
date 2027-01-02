# SQL generation's entry points, and who still reaches main's SQL Java under the swap

Stage S, step S2 (the SQL generation gate), bar item 5: *every public entry point of main's layer has a Rust twin or
is listed out of scope, and a guard test in a lane proves no Java class of the layer is reached on the swapped path.*
This file says what the three tables hold, how they were measured, what guards them, and what is listed. Numbers are
measured (2026-12-23, on AC, at 991b219f45 plus this work) unless marked inferred. The parser's counterpart is
`PARSER_ENTRY_POINTS.md`; the agent, the member reader, the census, the reach report and the tables' writer are the
same programs, taking the layer (`com.legend.corerust.reach.ReachLayer`, `core_rust/swap/layers.py`).

**The current numbers are the last dated section's** ("the full reach run at 07b64fb573", 2026-12-31, which
supersedes "the full reach run at eeea4fb8ed" of 2026-12-30); what follows first is the state at S2/S3, kept as
written.

**Item 5: met with list.** No row of table A is `OPEN`; no class of main's layer that is neither a shadow nor a
shared type is reached from main's product code, a build action or the overlay. The list is the SHARED TYPES: the
coordinator called `SqlDialect`, `HostOperation(s)`, `RenderedStatement` and `RaiseSite` shared (S2, answer 1), and
**`CatalogModel`, `CatalogType` and `Lexicon` are LISTED SHARED** (the coordinator's S3 call 4, 2026-12-24) --
**flagged for the owner's ruling**: table C's section below gives, per class, what was measured, and one finding the
ruling should see (`CatalogModel` puts a SQL fragment together in main's Java). Main's Java of the shared types DOES
run on the swapped path, by design: table C lists it, 32 of its rows being methods of more than 8 instructions entered
from product code -- each named below (26 of `HostOperation`'s family, 4 of `CatalogModel`'s, 2 of `SqlDialect`'s
records; none of `CatalogType` or `Lexicon`, whose constructors are entered from the overlay only).

## The layer

Main's SQL generation layer is the classes of `com.legend.sql.dialect` in //core's jar `core/libsql_dialect.jar`
(74 source classes): 244 class files, 106 of them public as source sees it, with 785 public constructors, methods and
fields (read from the class files by `LayerMembers`; compiler-made members left out). Stage S1's census said 107 and
1,009, both reproduced with `javap -public` over the 244 class files: 107 classes carry the public flag (the 107th is
`AnsiSqlRenderer$Infix`, a protected nested class whose class file's flag says public), and 1,009 is the public-flag
members of ALL 244 class files, those of classes that are not public included (790 in the 107). This table counts
what source can reach from outside the package. The overlay (`--//core_rust:swap=//core_rust:sql`) puts a class of main's name ahead of main's
for 15 of them: the renderer base `AnsiSqlRenderer`, the twelve dialects, `DdlSpelling` and `SharedRelationsInPlace`.
The layer's input (`com.legend.sql`: the SQL tree, `SqlTyping`, `SqlRewriter`) stays main's Java.

## Table A: `core_rust/swap/sql/SQL_ENTRY_POINTS.tsv` -- every public class and member, one row each

| disposition | members | classes | what it means |
|---|---|---|---|
| `twin` | 201 | 15 | the overlay has the member under main's name and descriptor; the row names the Rust door. 187 call the Rust library (`RustDialects.<op>` or the delegate's `SqlDialect.<method>`); 11 are `SqlDialect` methods on the renderer base, abstract in the overlay's base and declared by each of the 12 dialect shadows; 1 is inherited (`MySql.sessionSetup`, `MariaDb`'s); 2 are the overlay's own Java with no Rust call (`H2.PRODUCT_SETTINGS`, main's two settings as a constant; `SharedRelationsInPlace.all`, which makes the shadow whose `rewriteRoot` is Rust's) |
| `shared` | 504 | 77 | a member of one of the hand-off's own types (below). By measured reason: `no logic` 22 (abstract), `a constant` 24, `no logic beyond the carrier` 372, `logic, answered by main's Java itself` 61 (49 constructors with their records' checks, 12 methods), `a default, never run on the swapped path` 25 |
| `out-of-scope`, `no-outside-caller` | 75 | 8 | no class outside main's layer links it |
| `out-of-scope`, `test-direct` | 5 | 6 | linked from outside the layer by main's tests only: `CarrierStrategies` (constructor; with `Caps`), `SqlWriter.append` / `.text` (with `Expressions`), `SpellingArm`, `WireNames.fold`, and `H2.CAPS`, which the shadow does not carry (typed by main's `CarrierStrategies$Caps`; the coordinator's call 2) and only `CarrierDifferentialTest`, a listed class, links |
| `OPEN` | 0 | 0 | |

The shared types are 8 top-level classes with their nested ones, 79 classes in all (77 public): `SqlDialect` (the
interface; 8 with its records and enum), `HostOperation` (46), `HostOperations` (3), `RenderedStatement` (10),
`RaiseSite`, `CatalogModel` (6), `CatalogType` (2), `Lexicon`.

How each disposition is decided (`core_rust/swap/entry_points.py sql`; nothing is written by hand but the eight
shared types' reasons and who called each shared, five constants' doors and two notes):

- `twin`: the overlay has the member under main's name and descriptor -- its own, one the shadow inherits from the
  shadow it extends (`MySql` from `MariaDb`), or, for the renderer base, a method of `SqlDialect` that the overlay's
  base leaves abstract and each of the twelve dialect shadows declares. The row names the Rust door, READ FROM THE
  OVERLAY'S CLASS FILES (`LayerMembers ... bodies`): the calls the member's body makes, through the overlay's own
  methods -- `RustDialects.<op>` or the delegate's `SqlDialect.<method>` (MEASURED from class files: the delegate is
  `com.legend.ffi.RustDialect` and it declares the method. INFERRED, from core_rust/BUILD.bazel's and
  `rust/lite-dialect`'s own statements: that each of its methods is one seam call into `lite-ffi`'s `lite_dialect`;
  `RustDialect`'s body is outside the layer's package and is not read here). A member with no such call says "the
  overlay's own Java" with its size (`AnsiSqlRenderer.terminatedEach`, a constant).
- `shared`: a member of one of the hand-off's own types -- the classes of main's layer that the overlay's jars' constant
  pools name and the overlay does not shadow (a census of the overlay's three jars; exact: a class entered from the
  overlay that is not one of them is a fault), with the classes nested in them. Each member's row gives the MEASURED
  reason, from main's class file: `no logic` (abstract); `no logic beyond the carrier` (at most 8 instructions and no
  call of the layer outside its own class: an accessor, a plain constructor -- the line is this file's, the count is in
  the row); `logic, answered by main's Java itself` (a record's checks, a carrier's own methods: the row gives the
  instruction count and what it calls of the layer); `a default, never run on the swapped path` (the 25 default methods
  of `SqlDialect`: every one of its 41 methods -- 58, 41 of them defaults, at main's `e1ec68ff6f`: the stage R section below -- is declared by each of the twelve dialect shadows AND by
  `com.legend.ffi.RustDialect`, the dialect behind them -- held statically by the table's test, from class files;
  dynamically, the reach run and the guard saw no default entered from an origin that is not a test).
- `out-of-scope`: `no-outside-caller` (no class outside main's layer links it), `test-direct` (linked from outside the
  layer by main's tests only: they test main's Java itself, ruling 65's kind; where the member is one a shadow does not
  carry, the row says whether every linking test class is listed in `SWAP_DIFFERENCES.tsv`), `generator`.
- `OPEN`: main's product code links or enters it and it has no twin -- none; the writer exits 1 on one and the table's
  test has no such disposition.

"Links" is a constant-pool census of main's first-party jars, product and test (`core_rust/swap/layer_census.py sql`;
438 jars, 6,387 classes -- the jar list is the reach run's own build events, header jars skipped: stage S1's trap). "Enters" is the
reach run below.

## Table B: `core_rust/swap/sql/SQL_REACH.tsv` -- every class of the layer, and who reaches it under the swap

Measured by the reach agent (`//core_rust:reach_agent_deploy.jar`, argument `sql:DIRECTORY`) over main's full suite
under SQL generation's swap: 776 targets; the 39 listed cases fail and no other (`swap_check.py sql` exit 0). 267 test JVMs and 134 `java_run`
actions reported; 131 + 42 swapped JVMs held a class of the layer; 0 classes the agent failed to instrument. Three
test JVMs are **not swapped by construction** and are kept apart (child processes of jetty `Main` x2 and
`PlanOnJavaBase`, the one java_test that is no junit_test): main's Java answers there. An event's **origin** is the
nearest caller that is neither the layer nor the JDK nor a class the layer's classes extend: main's
`com.legend.sql.SqlRewriter` is the base class of 62 classes of the layer, and its walk calling a pass's own methods
is the pass working for whoever started it (the first run, before the agent read that from the class files, gave 11
classes the origin `SqlRewriter`, "product": an artefact, every one started by a test).

| reach | classes | who |
|---|---|---|
| `shadow` | 15 | the overlay's class answers; main's class of the name was loaded in no swapped JVM |
| `shared` | 79 | the hand-off's own types; 65 entered from main's product code, 63 from the overlay, 14 from build actions |
| `test-direct` | 14 | entered only from a class of a testonly target: `MongoJson` (MongoDbDialectTest), `ProjectionWrapsFold` (its test), `SelectLayers` and `SelectMerge` with their 8 nested classes, `SqlWriter` (SqlWriterTest), `WireNames` (WireTypeNamesTest, and the guard's own deliberate call) |
| `loaded-only` | 136 | defined in a JVM and never entered: a test's class scan, and one build action, core's `CapabilityMatrix` (testonly; `Class.forName` without initialising, 67 classes). 38 of them are nested classes of the 15 shadowed names, loaded from main's jar by such scans; their outer classes never are |
| `PRODUCT` | 0 | a class that is neither a shadow nor shared, entered or loaded from main's product code: a fault, the writer exits 1 |
| `generator` | 0 | a class that is neither, entered from a build action |

**Product origins.** Main's product code enters main's layer under the swap in the shared types ONLY: 17 product classes
(`com.legend.database.Databases`; `com.legend.planner.DataSources$Rewriter`, `LoadPlanner` with its two locations,
`PlanAllocations`, `PlanMaker`, `PlanMaker$6`, `SnapCopy`, `Synthesize`, `Targets`; `com.legend.setup.LoadSteps`,
`ProjectData`; `com.legend.testplan.HostAsserts`, `JudgePlans$1`; and `planner.Boundary`, `planner.HostOperationsJson`
of //wasm:boundary, whose package is `planner`) enter 98 methods of 65 shared classes -- constructors and
accessors of the carriers and `CatalogModel.database`. `DdlSpelling` and `SharedRelationsInPlace`, which
`setup.Ddl` and `testplan.BodyDriver` call, are shadows: main's classes of those names were loaded in no swapped JVM
(with the two shadows taken out, the guard is red on both: the negative check below). No default of `SqlDialect` was
entered from product code, a build action or the overlay.

**The two cases of `SelectMergeQueriedOperandsTest`** (`selectLayersNeverLiftsAWindowUnderAListRead`,
`aWindowReadThroughAListOperationStaysALevelWhereTheListIsAQuery`) pass under the swap through MAIN'S `SelectMerge` /
`SelectLayers`, fed the shadow's `OPERANDS_IN_A_QUERY` (the Rust library's set): the table shows both classes with
origin `test` and that note. The same holds, by the same measurement, for the other `test-direct` classes: main's tests of
`MongoJson`, `ProjectionWrapsFold`, `SelectLayers`, `SqlWriter` and `WireNames` pass under the swap against MAIN'S
Java (unshadowed classes with no outside caller but the test): they are not checks of Rust either. That is ruling
65's "structure" kind passing rather than failing; whether to count or list them is the lead's call.

The coordinator's S3 call 3 settles the two cases: `OPERANDS_IN_A_QUERY` is kept, and the two cases are **not evidence
of the Rust renderer**. `core_rust/swap/sql/NOTES.md` says so beside the list, claim by claim (read in code or
inferred), and names their Rust twins: `lite_dialect::select_levels::queried_twin_tests::select_layers_never_lifts_a_window_under_a_list_read`
and `lite_dialect::select_levels::tests::a_window_read_through_a_list_operation_stays_a_level_where_the_list_is_a_query`
(`//rust/lite-dialect:lite_dialect_test`).

## Table C: `core_rust/swap/sql/SQL_SHARED_REACH.tsv` -- the shared types on the swapped path

Every method of a shared class entered directly, under the swap, from an origin that is not a test (main's product
code, a build action, the overlay itself), with what its body is: 200 methods (114 of
`HostOperation`'s family, 30 of `RenderedStatement`'s, 26 of `SqlDialect`'s nested records and enum, 18 of
`CatalogModel`'s, 5 of `HostOperations`', 4 of `RaiseSite`, 2 of `CatalogType`, 1 of `Lexicon`), 98 entered from
product code, 110 from the overlay, 36 from build actions. This is main's Java that runs on the
swapped path by design -- the carriers' own code. A row whose body called an unshadowed class of the layer would be a
fault (the writer exits 1): none. The table's head lists the eight shared types, each with who called it shared and
its reason; its seventh column marks the 32.

### The list: the 32 methods with logic that main's product code enters

The rule (the writer's, `CARRIER_INSTRUCTIONS = 8`; MEASURED from main's class files and the reach run): a method of a
shared class whose own body is more than 8 instructions and that main's product code enters directly under the swap.
32 rows, the seventh column's `logic-from-product`. The instruction line is coarse: a record's canonical constructor
of two fields is already 9. READ IN SOURCE (`HostOperation.java`, `SqlDialect.java`, `CatalogModel.java`), 13 of the
32 are such plain constructors with no check, 16 are a record's compact constructor with its checks or defensive
copies, 1 is a static check (`noUserinfo`) and 2 are `CatalogModel`'s builder. None of the 30 constructors and checks
keeps a text it wrote: they build refusals' messages, and the three `*Variable` constructors call
`HostOperation.variable`, which checks the held name and spells `lite_url_<hex>`, a value they discard.

| # | method (`com.legend.sql.dialect.`) | instructions | entered from (product) | what its body is (read in source) |
|---|---|---|---|---|
| 1 | `CatalogModel.database(path, schema, table, columns, dialect, convertible)` | 23 | `planner.Boundary` | the builder, one table: see `CatalogModel` below |
| 2 | `CatalogModel.database(path, tables, dialect)` | 110 | `planner.Boundary` | the builder, several tables: refuses none and a table given twice, then as 1 |
| 3 | `CatalogModel$Column.<init>` | 21 | `Boundary`, `HostOperationsJson` | plain canonical constructor, six fields |
| 4 | `CatalogModel$Table.<init>` | 15 | `Boundary` | plain canonical constructor, four fields |
| 5 | `HostOperation$Column.<init>` | 9 | `LoadPlanner` | plain, two fields |
| 6 | `HostOperation$Drop.<init>` | 9 | `HostOperationsJson`, `LoadPlanner`, `SnapCopy` | plain, two fields |
| 7 | `HostOperation$DropSchema.<init>` | 9 | `HostOperationsJson` | plain, two fields |
| 8 | `HostOperation$DropSecret.<init>` | 10 | `HostOperationsJson` | `name` not null |
| 9 | `HostOperation$Extensions.<init>` | 9 | `HostOperationsJson`, `LoadPlanner` | copies its list |
| 10 | `HostOperation$Formula$Alternate.<init>` | 9 | `Synthesize` | plain |
| 11 | `HostOperation$Formula$Cycle.<init>` | 24 | `Synthesize` | copies its list; refuses a cycle of no value |
| 12 | `HostOperation$Formula$Days.<init>` | 18 | `Synthesize` | plain, five fields |
| 13 | `HostOperation$Formula$Numbered.<init>` | 15 | `Synthesize` | plain, four fields |
| 14 | `HostOperation$Formula$Spread.<init>` | 18 | `Synthesize` | plain |
| 15 | `HostOperation$IcebergManifests.<init>` | 9 | `HostOperationsJson` | copies its list |
| 16 | `HostOperation$Insert.<init>` | 15 | `LoadPlanner` | copies its list |
| 17 | `HostOperation$Literal.<init>` | 9 | `Synthesize` | plain, two fields |
| 18 | `HostOperation$Location.noUserinfo` | 38 | `LoadPlanner$BearerLocation`, `LoadPlanner$PlainLocation` | refuses an address whose authority names a user; returns the address as it came |
| 19 | `HostOperation$Location$Url.<init>` | 22 | `LoadPlanner` | not null; refuses a query string; `noUserinfo` |
| 20 | `HostOperation$Location$Variable.<init>` | 9 | `LoadPlanner` | the held name is a word (`HostOperation.variable`) |
| 21 | `HostOperation$MakeRelation.<init>` | 21 | `HostOperationsJson`, `LoadPlanner` | copies its list |
| 22 | `HostOperation$MakeSchema.<init>` | 9 | `HostOperationsJson`, `LoadPlanner`, `SnapCopy` | plain, two fields |
| 23 | `HostOperation$Name.<init>` | 27 | `HostOperationsJson`, `LoadPlanner`, `SnapCopy` | `name` not null; a declared `default` schema is no schema |
| 24 | `HostOperation$ResetVariable.<init>` | 9 | `HostOperationsJson` | the held name is a word |
| 25 | `HostOperation$SchemaExists.<init>` | 9 | `HostOperationsJson` | plain, two fields |
| 26 | `HostOperation$Secret.<init>` | 38 | `LoadPlanner` | not null twice; copies its fields; refuses a field named twice |
| 27 | `HostOperation$SetVariable.<init>` | 9 | `LoadPlanner` | the held name is a word |
| 28 | `HostOperation$Source$Remote.<init>` | 17 | `LoadPlanner` | not null twice |
| 29 | `HostOperation$Synthesize.<init>` | 29 | `Synthesize` | copies its list; refuses a row count out of range |
| 30 | `HostOperation$TablesIn.<init>` | 9 | `HostOperationsJson` | plain, two fields |
| 31 | `SqlDialect$DataPayload.<init>` | 32 | `DataSources$Rewriter` (also as a build action) | not null; copies its list; refuses a negative bound |
| 32 | `SqlDialect$Setting.<init>` | 17 | `database.Databases` (also a build action, and the overlay) | not null twice |

What the 32 do not show: the table lists methods entered DIRECTLY from outside the layer, and counts a method's own
body. `CatalogModel.database` runs, inside main's `CatalogModel`, its private `part` (173 instructions), `text` (86),
`ident` (19), `accessorName` (16), `sqlIdent` (6) and `Part.block` (12) (MEASURED: `LayerMembers ... bodies` of main's
jar; they are entered from the layer itself, so they have no row). And the fifth column's `- | -` is of calls to
unshadowed and shadowed classes: a call of another SHARED type is not listed there, so `part`'s call of
`SqlDialect.catalogType` and `ident`'s of `SqlDialect.bareNameReaches` are not in the table (MEASURED from the same
bodies file).

### `CatalogModel`, `CatalogType`, `Lexicon`: listed shared -- flagged for the owner's ruling

The coordinator's S3 call 4 lists the three shared, as input-side model rather than SQL-generation logic. What was
measured, per class (main's source under `core/src/main/java/com/legend/sql/dialect/`, table A's "linked by" and
"entered from" columns, the overlay's source under `core_rust/src/main/java/`):

- **`Lexicon`** (a record: `quoteChar`, `reservedWords`; 20 lines). MEASURED: its one body with logic is the
  constructor (15 instructions), which wraps the set unmodifiable; it computes nothing else and writes no text. Under
  the swap its constructor is entered from the overlay's `RustDialectProvider` alone (`lexicon(name)`, from the seam's
  answer, for the shadow's `DuckDb.LEXICON`); no product class enters any of its methods, and no class of //core
  outside the layer links one (its readers `quoteChar` / `reservedWords` are linked by main's renderer classes, which
  are shadowed, and by `DuckDbKeywordsTest`). It is a value Rust's answer is carried in: OUTPUT side of the seam, not
  input. Model, not logic: holds as the call says.
- **`CatalogType`** (a record: `read`, `declared`, `conversion`, `reason`; four factories; the enum `Read`).
  MEASURED: the constructor (84 instructions) checks that the four fields agree with `read` and refuses otherwise
  (the message names the values; no SQL is written); the factories (8 each) only call it. Under the swap the
  constructor and `Read.valueOf` are entered from the overlay's `RustDialect.catalogType` and
  `RustDialectProvider.catalogTypes` alone, building the record from the seam's answer; main's `CatalogModel` then
  reads it (`read`, `declared`, `conversion`). Its `conversion` field HOLDS a SQL template (`CAST(%s AS ...)`), which
  under the swap is Rust's text. OUTPUT side of the seam; model, not logic: holds as the call says.
- **`CatalogModel`** (a final class of static methods and five public records). MEASURED: the records
  (`Column`, `Conversion`, `Table`, `Database`, `Several`) are plain; `Column` is the one true seam INPUT (the
  parameter of `SqlDialect.catalogType`, written by `RustDialectJson`). The class's static methods are NOT plain:
  `database` (both forms; entered from `planner.Boundary` at three places, //wasm:boundary's catalog entry points)
  and `copyConversions` (entered under the swap from tests only: its one caller outside tests is main's
  `DuckDbHostOperations`, which table B shows `loaded-only` under the swap: `RustDialect` answers `HostOperations`) walk the catalog rows, refuse a column named twice, ask the
  dialect per column (`catalogType`, `bareNameReaches`), decide which columns are declared, left out or converted,
  and write three texts: (a) the Pure `###Relational Database ... ( Table ... )` declaration -- Pure grammar, not SQL;
  (b) the accessor `#>{db.schema.table}#` -- Pure; (c) each conversion's **SQL fragment**:
  `t.conversion().replace("%s", sqlIdent(c.name()))`, the dialect's template with the column's name quoted by
  `CatalogModel.sqlIdent` (always `"`, a `"` doubled). So the statement "no SQL text is written there" does NOT hold
  for `CatalogModel` as written: (c) is SQL text put together by main's Java on the swapped path. What bounds it,
  MEASURED: the template is the dialect's answer (the shadow's, so Rust's), no `SqlQuery` or `SqlExpr` is rendered,
  no pass of the layer runs, and the only SQL spelling main's Java adds is that fixed identifier quoting; the
  dialect `Boundary.dialectOf` hands in is `database.Databases.dialect`'s `new com.legend.sql.dialect.<Name>()`
  (read), which under the swap is the shadow (table B: main's class of no shadowed name was loaded). What Rust has,
  READ in `rust/lite-dialect/src/catalog_model.rs`: `CatalogColumn`, `Conversion`, `CatalogType` with `Read`,
  `CatalogRules`, `sql_ident` (Java's `sqlIdent`, the same spelling) and `copy_conversions` (Java's
  `copyConversions`, the same steps, used by `host_ops.rs`'s made relation with the dialect's `copy_select_list`);
  and the module's own head says `CatalogModel`'s Database writer (`database`) "stays on the JVM, over any dialect".
  So: `copyConversions` and `sqlIdent` have Rust twins (main's `copyConversions` is entered from tests only under
  the swap; main's `sqlIdent` still runs inside `part`);
  `database` with its private `part` / `text` / `ident` / `accessorName` has NO Rust twin, by that stated decision,
  and is what `Boundary` enters. INFERRED: that the fragment (c) main's `part` writes equals what Rust's
  `copy_conversions` would write for the same column (same template, same quoting, read side by side; no test was
  found or run that holds the two together).

**For the owner's ruling.** (1) `Lexicon` and `CatalogType`: carriers of the seam's answer; listing them shared costs
nothing that was measured. (2) `CatalogModel`: its records are carriers, and `copyConversions` / `sqlIdent` have Rust
twins; its Database writer (`database`) is logic of main's Java that runs under the swap from product code
(`planner.Boundary`), writes Pure text and one kind of SQL fragment, and has no Rust twin (the port's stated choice:
it stays on the JVM). Listing the class shared says that writer is the catalog's model on the SQL layer's INPUT side
(it turns catalog rows into a Pure Database, before any query exists) and stays main's; the alternative is a shadow
with a Rust twin, as `DdlSpelling` and `SharedRelationsInPlace` got. Item 5 is **met with list**, as the coordinator
called it; the `CatalogModel` Database writer is the one row of the list the owner could reopen.

## Stage S step S4 (2026-12-29): `CatalogModel` is SHADOWED; the shared list's logic is 28 methods

**This section supersedes, for `CatalogModel`, everything above** (the head's "listed shared", the count of 32, rows
1-4 of the list of 32, the `CatalogModel` bullet and item (2) of "For the owner's ruling"): those are the state at S3
and are kept as written. The coordinator's S4 call 4: `CatalogModel.database` writes SQL fragments in main's Java on
the swapped path -- state exactly what, and give dialect text a Rust twin. Every statement below is MEASURED unless
marked; none is a timing, so the power state (battery, 2026-12-29) does not bear on them, but each Bazel run named
here was a battery run and is listed for the lead's AC re-run.

**The six logic-bearing shared methods that were not `HostOperation`'s** (main's Java, `core/src/main/java/com/legend/sql/dialect/`):

| method | file:line | text it writes | dialect-dependent? | now |
|---|---|---|---|---|
| `CatalogModel.database(String path, String schema, String table, List<Column> columns, SqlDialect dialect, boolean convertible)` | `CatalogModel.java:124` (its private `part` :178, `text` :158, `ident` :244, `sqlIdent` :253, `accessorName`) | (a) the Pure element `###Relational\nDatabase <path>\n( [Schema <s> (] Table <t> ( <col> <declared>[ NOT NULL], ... ) [)] )`; (b) the accessor `#>{<path>.[<s>.]<t>}#`; (c) per declared column with a conversion, the SQL fragment `t.conversion().replace("%s", sqlIdent(name))` (:214), e.g. `CAST("x y" AS DECIMAL(20,0))`; (d) its refusals' messages | **YES**: it calls `dialect.catalogType(c)` (:196: the declared type's text, whether the column is read / left out / converted, the conversion's template) and `dialect.bareNameReaches(name)` (:245: whether each schema, table and column name is written bare or quoted, in (a) and (b)). The same rows on two dialects are two texts: DuckDb `Table T`, Postgres `Table "T"`; of 1,678 constructed inputs asked of more than one configuration, 1,006 are answered differently. What is NOT the dialect's: `sqlIdent`'s quoting (always `"`, doubled) and the layout | **shadow + Rust twin** (`catalog_model::database`; seam `catalogModel.database`) |
| `CatalogModel.database(String path, List<Table> tables, SqlDialect dialect)` | `CatalogModel.java:136` | the same per table, one Database text (the default schema's tables, then each schema's in the order its first table came); refuses none and a table given twice | **YES**, as above | **shadow + Rust twin** (`catalog_model::database_several`; seam `catalogModel.several`) |
| `CatalogModel$Column.<init>` | `CatalogModel.java:39` | none (the canonical constructor of six fields) | no | the shadow's own record (the same declaration) |
| `CatalogModel$Table.<init>` | `CatalogModel.java:59` | none (four fields) | no | the shadow's own record |
| `SqlDialect$DataPayload.<init>` | `SqlDialect.java:142` | no SQL: `source` not null, `elements` copied, a negative `boundBefore` refused (`a payload's characters bound before it: <n>`) | no: no dialect is in scope (a record nested in the interface) | **listed shared**: a carrier's own checks on the layer's INPUT, built by main's `DataSources$Rewriter` before any dialect is asked |
| `SqlDialect$Setting.<init>` | `SqlDialect.java:107` | none: `name` and `value` not null | no | **listed shared**: a carrier's own checks (built by `database.Databases`, and by the overlay from the seam's answer) |

`CatalogModel.copyConversions` (:74) writes the same fragment (c) (:88) and asks `catalogType` likewise; under the
swap it was entered from tests only (its one product caller is main's `DuckDbHostOperations`, `loaded-only` under the
swap); it is the shadow's too (`catalog_model::copy_conversions`, which the library's own host operations already
used; seam `catalogModel.copyConversions`), as are the package-private `ident` (which `CatalogModelTest` asks) and
`sqlIdent`.

**Which dialect calls reach it.** (1) The reach run under the swap (FA3, on AC, 2026-12-23; `REACH_ORIGINS.tsv`):
main's `CatalogModel` entered from product code by `planner.Boundary` alone, 14,554 times in one JVM (`database`,
both forms), and from the tests `CatalogModelTest` 169, `PostgresCatalogTest` 51, `HostOperationsTest` 13,
`TsReplayTest` 220, `TsGsquantParityTest` 99. (2) The arguments, captured under MAIN'S Java with the flag unset
(an agent that swaps main's class for a copy that writes each call's arguments; the whole of `//core:core_tests_sql`,
`//core:core_edge_tests` and `//core:core_tests_planner`, 1,238 test cases, no filter; battery): 3,131 calls, 1,662
distinct. Through `planner.Boundary`'s `databaseFromCatalog` 300, `tableModel` 481, `tablesModel` 1,635 (2,416):
**DuckDb 2,346 calls; BigQuery, ClickHouse, Databricks, H2, MariaDb, MySql, Postgres, SQLite, Snowflake and Trino 7
each** (the request-field tests' refusal paths); MongoDb none. From tests directly (`CatalogModelTest` 25,
`PostgresCatalogTest` 2, `HostOperationsTest` 3): DuckDb and Postgres. `copyConversions`: 685 from main's
`DuckDbHostOperations.columns`, 2 from `HostOperationsTest`. Not captured: the suite's other targets (the reach run
names two more callers, `TsReplayTest` and `TsGsquantParityTest`: size large, live backends; READ, their one call is
the several-tables form over `Databases.dialect(type)` of a backend).
(3) Which dialects ANSWER: main's class answers `database` / `several` on **DuckDb and Postgres only** (4,578 of the
oracle's 15,840 lines are answers); the other ten have no catalog and refuse the first column
(`DialectCapability`, 8,557 lines; `IllegalArgumentException` 2,705 for the writer's own refusals).

**The twin.** The overlay's `core_rust/src/main/java/com/legend/sql/dialect/CatalogModel.java` (in `libsql_doors.jar`:
the five records as main declares them; the statics through `RustDialects.provider()` to the seam's five
`catalogModel.*` ops, `rust/lite-dialect/SEAM.md`), `rust/lite-dialect/src/catalog_model.rs` (`database`,
`database_several`, `ident`, with main's refusals in main's order). **The oracle**:
`rust/oracles/mir/ops-catalog.jsonl.zst` (`OpsArms.java catalog`; `MANIFEST.tsv`): 15,840 lines answered by main's
class = 14,179 constructed (13 configurations) + 1,661 of the suite's captured calls. **The differential**
(`dialect_differential.rs`, `every_op_with_no_render_oracle_answers_as_java_does`; `tests/ops-counts.tsv`):
**15,840 of 15,840 identical called directly, 15,840 of 15,840 identical through the seam, 0 different** (text and
refusal class + message); no other row of the ops counts moved (200,018 -> 215,858 lines). Main's own
`CatalogModelTest`, `PostgresCatalogTest`, `HostOperationsTest` and the three `Boundary` test classes run against the
shadow under the swap (the runs are named in `port-scratch/stageS/s4/catalog/RESUME.md`).

**What the shadow does not reproduce (listed: `rust/oracles/mir/listed-differences.tsv`, the S4 rows).**
(i) *error-only*: a null argument. The shadow refuses a null `table`, `columns`, `tables`, `dialect` or `name` with a
`NullPointerException` BEFORE the seam; main's class throws one where it first reads the argument, after its earlier
refusals (an empty column list, an accessor name), with the JVM's message. A null `path` is written `null` by both.
No caller passes one: `Boundary` reads every field with `getString` (READ). (ii) *GONE, 2026-12-30 (the coordinator's
S4 call 2)*: until then a `SqlDialect` that is not one of the layer's was refused by name (`IllegalStateException`), a
row flagged NOT RULED. It is not listable -- the owner ruled that a dialect may stay Java under the swap (Deephaven's,
at the resync with main), so a Java dialect reaching the shadowed class is a real path -- and the row is removed:
see the next paragraph.

**A dialect that is not the layer's own is answered as main's class answers it (2026-12-30).** The shadow decides per
call (`CatalogModel.rust`): a shadow whose `catalogType` and `bareNameReaches` are both declared by a class of the
overlay's jar (`libsql_doors.jar`: the code source of the declaring classes, read once a class), and the library's own
dialect object (`RustDialects.librarys`, the provider's `instanceof RustDialect`), go to Rust as before. ANY OTHER
`SqlDialect` -- another implementation, or a subclass of a shadow (or of the shadows' base) that declares either
method itself -- takes the shadow's Java path: main's own logic (`copyConversions`, `database` both forms, `text`,
`part`, `Part.block`, `accessorName`, `ident`, `sqlIdent`), carried in the shadow as the private `asMains*` methods
for that path only, asking the object it is given and taking the arguments as they came (no null check of the
shadow's before it, so its refusals are main's in class, message and order). The shadow's comment names the lines of
main's `CatalogModel.java` at the pin (git blob `ffdd00f88d`) each method mirrors: **the weekly merge re-reads them
when that file moves** (owed: a line of `port-scratch/WEEKLY_MERGE.md` saying so, the lead's file). Two spellings differ and no answer: main's private record
`Part` and its enum switch (`CatalogModel$Part`, `CatalogModel$1`) are not classes of the overlay (a class of either
name in the overlay's jar would stand for main's in table B: `SqlEntryPointsTest` holds a shadow to be exactly a class
the overlay has under main's name). MEASURED (`//core_rust:seam_tests`, `SqlShadowMembersTest.
catalogModelAnswersADialectThatIsNotTheLayersOwn_asMainsClassDoes`, swapped and unset): MAIN'S CLASS ITSELF, defined
from main's jar's bytes beside the shadow (its five public records the overlay's, the types `SqlDialect.catalogType`
carries), over (1) a `SqlDialect` implementation the layer does not have, (2) a subclass of the `DuckDb` shadow
answering `catalogType`, (3) a subclass of the `Postgres` shadow answering `bareNameReaches`: 628 calls each (the
Database of one table over 8 column lists x convertible or not x 6 schemas x 6 tables, of several tables, `copyConversions`,
`ident`, and 9 calls with a null argument or element), 1,884 in all, 0 different in answer, refusal class or message
(122 / 122 / 56 answers; the rest refusals of `IllegalArgumentException`, `DialectCapability` and -- compared by class,
its message being the JVM's -- `NullPointerException`). The same test holds WHICH WAY a call goes, by the one thing
that tells (a null name is refused with the message `name` before the seam on the library's way, with the JVM's own
on the other): each of the twelve shadows, a subclass answering neither method and the library's dialect object go to
the library; the three dialects above do not. The expectations are main's class run live at every build, not a frozen
oracle file: nothing to regenerate at a merge, and a change of main's answers is red there first.
**A dialect that extends the shadows' base and is none of the twelve (RUN, 2026-12-30, the follow-up; test code only).**
The same test, three more dialects, each a class compiled AT RUN TIME against the class path as the JVM resolves it
(the overlay's `AnsiSqlRenderer` first) and defined in the test's loader, package and jar's protection domain -- the
test's own sources compile against //core, where the name is main's renderer, so no source of the file can extend the
shadows' base in both configurations: a direct subclass of the base answering neither method (`SqlDialect`'s defaults
refuse), `catalogType` alone, and both. MEASURED, swapped and unset: 628 calls each against main's class run live, 0
different (7 / 11 / 122 answers); `delegate()` asked by no call of `CatalogModel`'s. Six dialects, 3,768 calls in all.
*Its other doors under the swap, each measured by a call (the test prints them; nothing outside `CatalogModel` was
changed -- for the lead):* `render` / `renderInline` / `renderStatement` are ABSTRACT in the shadows' base, so such a
class answers them in its own Java or not at all; the base's `inlineRows` and `passed` ask its `delegate()` (whatever
it gives: here it throws); `sessionSetup`, `script`, `hostOperations`, `catalogColumnsQuery` are main's `SqlDialect`
DEFAULTS, Java (`[]`, `a;\nb;`, `HostOperations$Refused`, `UnsupportedOperationException: the platform asks no catalog
question of DirectOfBase`); the provider's own hand-off of such an object (`RustDialects.passed(it, query)`) goes to the
library under the spec of the class's SIMPLE NAME and is refused: `IllegalArgumentException: unknown dialect
'DirectOfBase': Rust answers DuckDb, H2, ...`.
**A dialect compiled against MAIN'S base cannot be constructed beside the overlay (MEASURED; OPEN, the lead's).**
main's Deephaven dialect at main's tip `677faed55a` is `public final class Deephaven extends AnsiSqlRenderer` in
`com.legend.sql.dialect`, its constructor `super(LEXICON)` (READ: `git show origin/main:core/src/main/java/com/legend/
sql/dialect/Deephaven.java`), and it inherits `render` from main's base. A class of that shape -- compiled at run time
with main's jar first, main's base's twelve abstract members stubbed -- linked where the name is the shadows' base:
`new` -> `java.lang.NoSuchMethodError: 'void com.legend.sql.dialect.AnsiSqlRenderer.<init>(com.legend.sql.dialect.
Lexicon)'`. It never reaches `CatalogModel`. So "Deephaven stays Java under the swap" needs more than this shim: the
name `AnsiSqlRenderer` is the shadow's under the swap, which has neither main's constructor nor main's renderer, and
main's renderer Java is not reachable under that name. Not fixed here.

**How the tables class it**: the three rows of `CatalogModel`'s statics that take a dialect stay `twin`, and each row's
door now says both paths -- the seam's op, then "a dialect that is not the layer's own: the overlay's Java mirror of
main's logic (`asMains...`: N instructions), asking the given object (...), no call of the Rust library" (79, 329 and
463 instructions; `entry_points.py`'s `MIRROR`, which also faults a mirror method that calls the Rust library, or a door
that has the mirror and no seam op). No other row of the three tables moved (MEASURED: the generator over this tree's
class files and overlay census, with the product census and the reach run of `s4/reach` (taken before this change:
main's jars are unchanged, the test jars' census and a reach run with the new test are owed at the lead's next full
reach run; INFERRED harmless -- main's class as the test defines it, from bytes with no code source, is what
`DdlSpelling`'s differential already does, and the reach report of `s4/reach` has no row of main's `DdlSpelling`
-- **REFUTED by the full reach run of 2026-12-31**, the section of that date below: the generator exited 1 on it); over
the base's class files the generator writes the committed tables byte for byte). This is Java logic of the layer in the overlay, on a path the twelve dialects never take: it is entered only by
a dialect that is itself Java.

**The tables.** `entry_points.py` no longer lists `CatalogModel` shared; `SQL_ENTRY_POINTS.tsv` gives its 4 public
statics and the records' members `twin`, `SQL_REACH.tsv` its six public classes `shadow` (21 shadows; 71 shared
classes), `SQL_SHARED_REACH.tsv` the logic entered from product code as **28** (`HostOperation` 26, `SqlDialect` 2).
**PROVISIONAL reach columns for the 8 `CatalogModel` classes**: the tables were written by `entry_points.py` from the
class files of this tree (members, bodies, the overlay's census: re-read) and FA3's reach reports WITHOUT the rows
of main's 8 `CatalogModel` classes (with them the generator refuses, rightly: "main's CatalogModel was loaded under
the swap although the overlay shadows it" -- true of FA3's overlay, not this one). Every other row's reach is FA3's,
unchanged. The full reach run (re-measuring, step 2) is owed on AC; the guard below asks the door meanwhile.
**Not in the mutation engine**: `rust/lite-dialect/tests/support/fuzz.rs`'s `OPS` names 31 ops; the seam's 8 shadow
ops of S2 and these 5 are not among them (adding one moves the lane digests): the engine's own check
(`the_engine_names_the_seams_dialects_and_ops`, not `#[ignore]`d, so not run by the Bazel target's `--ignored`) is
RED under cargo at 3aab2e59de already. Open, the lead's call.

## Stage S step S4 (2026-12-30): the full reach run at eeea4fb8ed -- no provisional row

**This section supersedes the numbers above wherever they differ** (the S2/S3 text and the 2026-12-29 section are
kept as written; the "PROVISIONAL reach columns" paragraph is closed by this run). Every statement is MEASURED on AC
(`heavy.sh`, run `RA`, `port-scratch/stageS/s4/reach/`) unless marked.

**The run.** Main's whole suite under `--//core_rust:swap=//core_rust:sql`, the reach agent in every test JVM
(`--jvmopt`) and every `java_run` action (the uncommitted probe line in `tools/java_run/defs.bzl`, applied and
reverted by the run: afterwards `git status` is empty and the file's blob is HEAD's): **776 targets -- 766 pass, 5
fail, 5 skipped as incompatible with the platform; 39 failing cases in the 5 targets, the list's 39 exactly**
(`swap_check.py sql`: 0 differences, 0 faults of the list's form; no row of `SWAP_DIFFERENCES.tsv` moved). 267 test
JVMs and 134 `java_run` actions reported (131 + 42 swapped JVMs held a class of the layer; the same 3 test JVMs are
not swapped by construction); 0 classes the agent failed to instrument. The census: 438 first-party jars of the
run's own build events, 6,398 classes, 6,384 members and classes of the layer referenced. `entry_points.py sql` over
this tree's class files, that census and the run's reports ALONE: exit 0, no fault.

**Table A** (`SQL_ENTRY_POINTS.tsv`; 106 public classes, 785 public members -- main's layer is unchanged):

| disposition | members | classes |
|---|---|---|
| `twin` | 242 | 21 (the renderer base, the twelve dialects, `DdlSpelling`, `SharedRelationsInPlace`, `CatalogModel` and its five records) |
| `shared` | 463 | 71 (`no logic` 22, `a constant` 24, `no logic beyond the carrier` 339, `logic, answered by main's Java itself` 53 = 44 constructors + 9 methods, `a default, never run on the swapped path` 25) |
| `out-of-scope`, `no-outside-caller` | 75 | 8 |
| `out-of-scope`, `test-direct` | 5 | 6 |
| `OPEN` | **0** | **0** |

**Table B** (`SQL_REACH.tsv`; 244 classes): `shadow` 21, `shared` 71 (56 entered from main's product code, 61 from
the overlay, 14 from build actions), `test-direct` 14 (the same 14), `loaded-only` 138 (40 of them nested classes of
shadowed names, defined from main's jar by tests' class scans; their outer classes never are), `PRODUCT` 0,
`generator` 0. Main's product code enters main's layer in the shared types only: the same 17 product classes, now 86
methods of 56 shared classes; no default of `SqlDialect` was entered from product code, a build action or the
overlay (one, `inlineRows`, from a test: `SqlShadowMembersTest`).

**Table C** (`SQL_SHARED_REACH.tsv`): 182 methods (`HostOperation`'s family 114, `RenderedStatement`'s 30,
`SqlDialect`'s records and enum 26, `HostOperations` 5, `RaiseSite` 4, `CatalogType` 2, `Lexicon` 1), 86 entered from
product code, 102 from the overlay, 36 from build actions. **The logic entered from product code is 28 methods**,
rows 5-32 of the list of 32 above, by name, each still shared for the reason its row there gives (a carrier's own
constructor or check on the layer's INPUT; no dialect in scope, no SQL text kept): `HostOperation$Column`, `$Drop`,
`$DropSchema`, `$DropSecret`, `$Extensions`, `$Formula$Alternate`, `$Formula$Cycle`, `$Formula$Days`,
`$Formula$Numbered`, `$Formula$Spread`, `$IcebergManifests`, `$Insert`, `$Literal`, `$Location$Url`,
`$Location$Variable`, `$MakeRelation`, `$MakeSchema`, `$Name`, `$ResetVariable`, `$SchemaExists`, `$Secret`,
`$SetVariable`, `$Source$Remote`, `$Synthesize`, `$TablesIn` (25 constructors), `HostOperation$Location.noUserinfo`
(26 of `HostOperation`'s), `SqlDialect$DataPayload.<init>` and `SqlDialect$Setting.<init>` (2).

**What moved against the committed (provisional) tables**, row by row (`s4/reach/tools/rowdiff.py`; the generator
was run twice, once over the new class files with the provisional reach, once with this run's):

- *The census column only* ("linked from outside the layer by"): 43 rows of table A, 16 of table B. The
  `CatalogModel` shadow (24 + 6 rows; `CatalogType` 2 + 1): its linkers are now the overlay's `RustDialect`,
  `RustDialectJson`, `RustDialectProvider`, `RustDialects` and the tests `SqlShadowMembersTest`, `SqlReachGuardTest`
  (the provisional tables kept S2's census). New test classes `SeamDepthTest` (449846b754) and `SeamRefusalClassesTest`
  (8b416b3f20) link seven dialects (`ClickHouse`, `Databricks`, `MariaDb`, `MongoDb`, `MySql`, `Postgres`,
  `Trino`), `AnsiSqlRenderer` and `SqlDialect` (17 + 9 rows). The type table's classes --
  `com.legend.ffi.RustDialectAnswer`, `Lite$Answer`, `executionplan.SeamMirJson$TypeTable`, the three classes the
  overlay's jars gained -- name no class of main's layer: **0 rows**.
- *The reach*: no row of table A, none of table C; 13 rows of table B. `CatalogModel$1` and `CatalogModel$Part`
  `not-loaded` -> `loaded-only` (the only two dispositions that moved: main's nested classes, defined in 2 JVMs by
  `ArchitectureTest`'s and `NoEagerTypeReferencesTest`'s class scans and never entered -- the kind the other 38 are).
  **Main's `CatalogModel` and its six public classes were loaded in no swapped JVM**: the shadow answered
  `planner.Boundary` and the five test classes. `CatalogType` and `CatalogType$Read` are no longer entered from
  product code (17,034 entries -> 0; the overlay builds them. In the older run their origin was
  `planner.Boundary.databaseFromCatalog`; INFERRED: through main's `CatalogModel`, whose frames the agent sees through). The load and
  entry counts of `RenderedStatement` (3 rows; `RustDialectAnswerTest`, ac563197e1, compares answers) and of six rows of
  `SqlDialect` and its records (the shadow's `CatalogModel` is now a class that loads them).

**The guards at this tip**, uncached: `//core_rust:sql_entry_points_test` and `//core_rust:sql_reach_guard_test`
pass under the swap (the doors hold 30 classes of main's layer, every one shared; 0 methods of `SqlDialect` itself)
and with the flag unset.

**The oracle, completed (2026-12-30).** The calls of the two test classes the 2026-12-29 capture left out, captured
the same way (main's Java, the flag unset, the same agent; `//core:ts_gsquant_parity_test` and
`//core:ts_replay_postgres_test`, both passing, 0 skipped): 4 + 4 calls, all `CatalogModel.database(path, tables,
dialect)` over DuckDb, 3 distinct inputs (3, 1 and 8 tables), none of them a line of the oracle. Main's class
answers all three; `ops-catalog.jsonl.zst` is **15,843 lines** (the first 15,840 byte for byte the lines of before;
`OpsArms.java catalog` reproduces the old file from the old inputs first). The differential:
`catalogModel.several` **2,472 of 2,472 identical called directly and through the seam**, the ops table's TOTAL
215,861 lines, no other row moved (`tests/ops-counts.tsv`). Not captured: `TsReplayTest`'s ClickHouse lane (the
target is incompatible with the Mac) and its Snowflake parts (manual); READ, `TsReplayTest.model` calls over
`reference()` = `TestBackends.platform()` whichever lane, so INFERRED the same input.
**A consequence outside the counts**: the mutation engine reads the same files in name order and picks a lane's
lines of the later ops by their index over all of them (`tests/support/fuzz.rs`, `g % LANE_STRIDE`), so three more
lines in `ops-catalog` shift the picks in `ops-derived` behind it: the lane is 20,253 inputs (was 20,252; the later
ops' picked lines 460 -> 461; the 18,856 inputs of before stage S4 keep their count, and every tally of the two
runs' logs that moved -- 3 calls, 2 answers, 1 refusal -- is the later ops' `inlineRows` and `duckdb.joinCondition`), and **the lane digests moved, seam
`5c8b5632c302e3d8` -> `906b0e4cf5e024b0`, C boundary `966d1354b8f650dd` -> `22f70fe72ffb27c1`** (both targets pass:
0 panics, aborts, hangs, calls past the memory bound). No answer moved: the same library answered. The full-size
digests move likewise (not re-measured here).

**Item 5, for the gate: met with list.** Every public class and member of main's layer is a `twin` (21 classes, 242
members), `shared` (71, 463) or out of scope (14, 80); `OPEN` 0. Under the swap no class of main's layer that is
neither a shadow nor a shared type is entered or loaded from main's product code, a build action or the overlay
(`PRODUCT` 0, `generator` 0), measured over the whole suite and held in the `core` lane by the two tests. The list
is the seven shared types (`SqlDialect`, `HostOperation`, `HostOperations`, `RenderedStatement`, `RaiseSite`,
`CatalogType`, `Lexicon`) and, of their Java that runs on the swapped path, the 28 methods above.

## Stage S step S4 (2026-12-31): the full reach run at 07b64fb573 -- the test of call 2, and three corrections of the probe

**This section supersedes the 2026-12-30 section's numbers wherever they differ.** Every statement is MEASURED on AC
(`heavy.sh`; runs `R2A` and `R2B`, `port-scratch/stageS/s4/reach2/`) unless marked. The product is the lead tip
07b64fb573's in both runs; `R2B`'s tree is that tip plus three commits of the port's own tooling (the agent, the
report, the generator).

**Why a second run.** Since `RA` the product changed in three overlay files (the `CatalogModel` mirror of call 2,
`RustDialects.librarys`, `RustDialectProvider`) and `SqlShadowMembersTest` gained the differential of call 2
(b83682330b) and its follow-up (d0b1546054): main's `CatalogModel` class file defined beside the shadow by the test's
own loader, and dialects that extend the shadows' base and leave `catalogType` / `bareNameReaches` to the interface.
No reach run had seen either.

**`R2A`, at 07b64fb573 with the probe as it was: the generator exited 1.** `SqlDialect's default bareNameReaches ran
under the swap, entered from product: CatalogModel`, and the same for `catalogType`; `OPEN` 0, `PRODUCT` 0, and the
"logic entered from product code" 29. Three things, each measured (the run's reports, and a diagnostic run of
`//core_rust:seam_tests` under an agent keyed on the origin's jar too, `D1`):

1. *Attribution.* The test's copy of main's `CatalogModel` has NO CODE SOURCE (`ClassLoader.defineClass` with no
   protection domain); the agent wrote its jar as `?`, and the report's last rule called a jar that is neither the
   overlay's, a test's nor Maven's `product`. 3 rows of the run, all one test JVM (`seam_tests`): `SqlDialect` 515
   entries, `CatalogType.declared` 1,991, `CatalogType$Read.values` 1 -- test code read as main's product code.
   **Corrected (6609344048):** the agent records, for a class with no code source, what the JVM can still say of it --
   its DEFINING LOADER's class and that class's code source (`?loader:<loader class>@<jar>`), and the report classes
   the origin `test` when that jar is a testonly target's, `product` otherwise as before
   (`reach_report.py sql --self-test`: 17 fixed rows; python only, not a Bazel target). A table cell names such an
   origin `CatalogModel(defined-by:SqlShadowMembersTest)`.
2. *A dropped row.* The agent sorted its rows in a map keyed on the origin's NAME: of the two classes named
   `com.legend.sql.dialect.CatalogModel` that were origins in that JVM (the test's copy, the overlay's shadow) one row
   per member replaced the other, its count lost -- `D1`: `bareNameReaches` 207 + 207, `catalogType` 308 + 308, where
   the run's report held one of each. **Corrected (c35e434c5b):** the key is the name and where the class comes from;
   rows equal in both are summed.
3. *The rule.* With 1 and 2 right the generator still exits 1, and rightly by its rule as written: the OVERLAY'S
   shadow `CatalogModel`, on its `asMains*` path, asks the object it is given (call 2), and for a Java dialect that
   leaves `catalogType` or `bareNameReaches` to the interface main's DEFAULT body runs -- as it does under main's own
   `CatalogModel`. **Listed (54e3c0cc5c; a separate commit, so that it can be dropped alone -- the tables below then
   fault again):** the row kind `a default, run under the swap by THE MIRROR only`, for these two members only, when
   the mirror's bytecode calls the member, its only origin that is not a test is the overlay's class `CatalogModel`,
   and every receiver is a class that is none of the twelve dialect shadows and of no jar of the overlay's. The agent
   now records the RECEIVER'S CLASS of an interface's default method (`ReachLog.enterOn`), which the stack does not
   say; a report without receivers gets no exception. Any other default of `SqlDialect` under the swap, either of the
   two from another origin, or on one of the twelve, is the fault it was (each measured as exit 1 by the generator
   over `R2A`'s reports with the seam JVM's rows in the new form and one of them changed: no receivers; a receiver
   `DuckDb`; a receiver of the overlay's jar; `sessionSetup` from the overlay's `CatalogModel`; `catalogType` from
   another overlay class).

**`R2B`, at 54e3c0cc5c: the generator exits 0, no fault.** Main's whole suite under
`--//core_rust:swap=//core_rust:sql`, the agent in every test JVM and every `java_run` action (the probe line applied
and reverted: `git status` empty, the file's blob HEAD's): **776 targets -- 764 pass, 7 fail, 5 skipped; 41 failing
cases = the list's 39 exactly, and 2 of MAIN'S OWN**: `//core:iq_parity_test` and `//core:iq_parity_postgres_test`
fail one case, `lite/iq_reals/two_clock_readings_under_iqs_engine@iq17-default` (`b` expected 5, got 6), which main's
Java fails the same way with the flag unset and no agent (measured the same night) -- main's `iq_reals.yaml` says the
case turns on 2026-12-31 and names the answers row to change; not a difference of the port, and every UNCACHED full
run shows it from that date (`swap_check.py sql` exits 1 on those 4 lines; 0 faults of the list's form). 267 test
JVMs and 134 `java_run` actions reported (131 + 42 swapped held a class of the layer; the same 3 not swapped by
construction); 0 classes the agent failed to instrument. The census: 438 first-party jars, 6,400 classes, 6,442
members and classes of the layer referenced.

**Table A** (106 public classes, 785 public members): `twin` 21 classes / 242 members; `shared` 71 / 463 (`no logic`
22, `a constant` 24, `no logic beyond the carrier` 339, `logic, answered by main's Java itself` 53, `a default, never
run on the swapped path` **23**, `a default, run under the swap by THE MIRROR only` **2**: `SqlDialect.catalogType` on
receivers `DirectOfBase`, `SqlDialect.bareNameReaches` on `DirectOfBase` and `DirectOfBaseTypes`, both classes of the
test's jar); out of scope 14 / 80 (`no-outside-caller` 8 / 75, `test-direct` 6 / 5); **`OPEN` 0**.

**Table B** (244 classes): `shadow` 21, `shared` 71 (56 entered from main's product code, **62** from the overlay --
`SqlDialect` itself now among them, by the two listed defaults -- 14 from build actions), `test-direct` 14,
`loaded-only` 138, **`PRODUCT` 0**, `generator` 0. Main's product code enters the same 17 product classes' 86 methods
of 56 shared classes: no row of product origin moved against `RA`.

**Table C**: 187 methods (`HostOperation`'s family 114, `RenderedStatement`'s 30, `SqlDialect`'s 28, `HostOperations`
5, `CatalogType` 5, `RaiseSite` 4, `Lexicon` 1), 86 entered from product code, 107 from the overlay, 36 from build
actions. **The logic entered from product code is the same 28 methods** (`HostOperation` 26, `SqlDialect`'s records 2).

**What moved against the committed tables** (`rowdiff.py`; no disposition cell of A or B moved):

- *The new test code, as census and test-origin cells*: table A, 3 rows in the census column alone
  (`CatalogModel$Column.dataType`, the class `HostOperations`, `SqlDialect.render`: `SqlShadowMembersTest` links them),
  7 in the census and the reach column (`CatalogType.converted`, `copyConverted`, `leftOut`, the factories the
  test's dialects answer with; `SqlDialect.catalogColumnsQuery`, `hostOperations`, `script`, `sessionSetup`, defaults
  a `DirectOfBase` leaves to the interface, called by the test itself), 2 in the reach column (`CatalogType.asStored`
  from the test, `CatalogType$Read.values` from the test's copy of main's `CatalogModel$1`). Table B: `HostOperations`
  (census), `HostOperations$Refused` (loaded in 3 JVMs, was 2; entered from a test in 1, was 0), the test-origin
  counts of `CatalogType` (86 -> 18,553 entries, 2 JVMs), `CatalogType$Read` (1 -> 2) and `SqlDialect` (12 -> 531),
  and one of `CatalogType`'s loads (overlay 109 -> 108, third-party 0 -> 1: in the seam JVM ArchUnit's test engine
  reflects over the test class first).
- *The mirror reading a shared type*: `CatalogType.conversion`, `declared`, `read` are entered from the overlay's
  `CatalogModel` (3 rows of A's reach column; 7,566 of `CatalogType`'s overlay entries in B, 3,644 -> 11,816; 3 new
  rows of C, none of them logic from product code). Each kept stack of these rows and of the two defaults' starts in
  `CatalogModel.asMainsPart` or `asMainsIdent` (one stack is kept per row).
- *The twelve's own answer, asked by the same test*: the other 606 of `CatalogType`'s overlay entries and all of
  `CatalogType$Read`'s (3,754 -> 4,360) are `RustDialect.catalogType` building its answer (`CatalogType.<init>`,
  `CatalogType$Read.valueOf`) under `Postgres.catalogType` < `CatalogModel.part`, in the seam JVM (`RustDialect` is
  an origin of them in 2 JVMs, was 1); no row of A or C moves by it.
- *The two listed defaults*: 2 rows of A (the reason, and the reach column `overlay: CatalogModel; test:
  CatalogModel(defined-by:SqlShadowMembersTest)`), `SqlDialect`'s overlay entries in B 0 -> 515 (1 JVM), 2 new rows
  of C.

Totals: A 17 rows, B 5, C 182 -> 187.

**The guards at the tables' commit**, uncached: `//core_rust:sql_entry_points_test` and
`//core_rust:sql_reach_guard_test` pass under the swap and with the flag unset; `//core_rust:seam_tests` likewise;
`//rust/lite-guards:all`. No lane test holds the receiver column: the rule fails closed without it.

**Item 5, for the gate: met with list.** As the 2026-12-30 statement, with two additions to the list: of the 25
defaults of `SqlDialect`, 23 never run on the swapped path and 2 -- `catalogType`, `bareNameReaches` -- run from the
overlay's `CatalogModel` mirror alone, for a dialect that is itself Java and is none of the twelve (in the suite: a
test's classes only). `OPEN` 0, `PRODUCT` 0, `generator` 0; the 28 methods of logic entered from product code are
unchanged.

## Stage R step R3 (2027-01-01): main at `e1ec68ff6f` -- what the class files say, and what waits for the re-measure

The tables are NOT re-measured here: they are the pin's (`5947f98e7b`), and the re-measure below (a reach run) writes
them. MEASURED on the helper branch `stageR-sqlwire` (`//core_rust:sql_entry_points_test`, unswapped, and
`//core_rust:sql_reach_guard_test` under the swap; the counts are read from the two logs):

- **`SqlDialect` has 58 methods at the tip** (`javap` of //core's class: 17 abstract, 41 defaults; 41 and 25 at the
  pin). `everyMethodOfSqlDialectIsDeclaredByEveryDialectShadow` PASSES again (at the merge it named 14 members, 161
  (class, member) pairs). The fourteen defaults new at the tip -- `accountRights`, `batchLanding`, `deployedViews`,
  `facts`, `hasAccounts`, `icebergLanding`, `keepsRelationLets`, `landingInACatalog`, `ofAFunction`,
  `renderNamed(SqlQuery)`, `renderNamed(SqlDml)`, `signsIn`, `tablesMadeAtStartup`, `writesTableOperations` -- are
  WRITTEN OUT, main's default body word for word, in the shadows' base (`com.legend.sql.dialect.AnsiSqlRenderer`) and
  in `com.legend.ffi.RustDialect`: no default of the interface answers through a shadow or behind one. Where main's
  own class of a dialect overrides one, that dialect's shadow declares it: the 21 (dialect, member) pairs of the
  owner's rulings 71 and 72 are placed refusals (`landing`, `deployed-views`, `account-rights`, `named-rendering`);
  `keepsRelationLets`, `tablesMadeAtStartup` and `writesTableOperations` are overridden by Deephaven alone, which has
  no shadow (refused in the base's constructor, area `deephaven`). `SqlResyncShadowTest` holds the answers: 13 members
  over 12 dialects and `facts()`.
- **Members the resync PORTED** (twins in the library; `rust/lite-dialect/SEAM.md` has each operation's row):
  `renderAlone(SqlQuery)` (ruling 72; op `query.renderAlone`, every dialect's), `hasErf()` (fact `hasErf`), the static
  `AnsiSqlRenderer.inASessionsZone` (op `inASessionsZone`), Snowflake's `columnName`, `plainDate`, `plainDateTime`
  (ops `snowflake.columnName`, `snowflake.plainDate`, `snowflake.plainDateTime`), the seven `HostOperation` records
  of the tip (`Clear`, `Upsert`, `Bound`, `OwnDatabase`, `DatabaseSetup`, `DatabaseSetupHeld`, `AttachedDatabases`:
  op `host.statements`), and the output seam's `RenderedStatement.alone`, `RaiseSite.among` / `.codes`,
  `Binding.One.declared`.
- **Three methods of the test stay red until the tables are written again**, each for the tables' age alone:
  `theTableNamesEveryPublicMemberOfMainsLayerAndNoOther` (769 member rows in its message; by class: `BatchLanding`
  182, `LandingInOneText` 151, `DeephavenLoad` 84, `HostOperation` 77, `DeployedViews` 55, `AccountRights` 48,
  `LandingInSteps` 35, `RenderedStatement` 34, `Deephaven` 21, `CatalogSignIn` 20, `SqlDialect` 17, `StatementForms`
  12, the rest 33), `theReachTableNamesEveryClassOfMainsLayer`, and `coreLinksOnlySharedTypesAndTwinsOfMainsSqlJava`
  (506 links of //core past the overlay: `BatchLanding` 202, `LandingInOneText` 103, `DeployedViews` 48,
  `LandingInSteps` 37, `AccountRights` 37, `DeephavenLoad` 29, `HostOperation` 16, `CatalogSignIn` 15,
  `RenderedStatement` 13, `Deephaven` 6). Under the swap the guard names 13 classes that table B does not call
  `shared` (`AccountRights`, `BatchLanding`, `CatalogSignIn`, `Deephaven`, `DeployedViews`, seven of
  `DeephavenLoad`'s, `RenderedStatement$Named`): the carriers of the refused areas, loaded as types and never
  answered by.
- **Main's tests of the layer's own Java, for `SWAP_DIFFERENCES.tsv` at the re-measure** (`NoSuchMethodError` on a
  shadow, the kind the table lists as `L`): the 12 rows it has (`H2.passes()` 7, `AnsiSqlRenderer.passes()` 4,
  `DuckDb.readsStored` 1 -- the member takes `(NameQuoting, ColumnType)` at the tip, the row's case is the same), and
  ONE NEW case of the tip, not listed yet: `sql.dialect.ErfSqlTest.aDialectWithNoneIsNeverHandedOne()`, which calls
  the renderer's protected hook `H2.call(SqlWriter, SqlExpr.Call, int)` (`SqlWriter` is main's, unshadowed).

## The guards
- (S4) `//core_rust:sql_reach_guard_test` also asks `CatalogModel.database` (both forms) and `copyConversions` of
  every database's dialect before it reads the classes the JVM holds; `SqlShadowMembersTest` holds the shadow's
  classes to `libsql_doors.jar` and the writer to main's answers on DuckDb and Postgres.

- `//core_rust:sql_entry_points_test` (lane `core`), from class files: table A names every public class and member of
  the layer in //core's jar and no other; every `twin` is a member the overlay's jars have (its own, an extended
  shadow's, or every dialect shadow's); each of `SqlDialect`'s 41 methods (58 at main's `e1ec68ff6f`) is declared by each of the 12 dialect shadows
  and by `com.legend.ffi.RustDialect` (so no default of main's answers through a shadow or behind one); table B names every class, a shadow being exactly a class the
  overlay has; and no class of //core's 34 jars outside the layer links a class of it that is neither a shadow nor
  shared, or a member of a shadowed class that has no twin (3,012 classes read; they link 14 members of shadowed
  classes). Its reach is //core's jars: `testplan.BodyDriver` (test-runner, product code of another Bazel package,
  whose call of `SharedRelationsInPlace.all().rewriteRoot` is a twin) is covered by the census and the reach run.
- `//core_rust:sql_reach_guard_test` (lane `core`), under the agent: (1) the doors -- a fixed sample of the MIR oracle's queries (//rust/oracles:mir_dump read back by main's `MirJson`: 3,317
of its 13,267 queries) rendered by every database's dialect as `database.Databases` gives it (12 databases, `render`
and `renderStatement`: 79,608 renders); every no-argument method of `SqlDialect` asked of each (252 calls);
`SharedRelationsInPlace.all().rewriteRoot` over the same queries; `setup.Ddl.dataTypeToSqlText` and
`DdlSpelling.engineText`; a model compiled and a query planned -- after which every
  class of main's layer the JVM holds must be `shared` in table B, and no method of main's `SqlDialect` itself (its
  defaults) may have been entered, from any origin; (2) one deliberate call from the test into main's `WireNames.fold`
  (unshadowed) must be in the record. With the flag unset, or under a layer that does not swap SQL generation, it says
  "SQL generation is NOT swapped in this build" and passes after a few queries (main's renderer answers under the
  agent).
- Negative check (uncommitted, restored): `DdlSpelling` and `SharedRelationsInPlace` taken out of the overlay's doors -> both tests red
under the swap: the guard names `DdlSpelling` (entered; `DdlSpelling$1` loaded from `com.legend.setup.Ddl`) and
`SharedRelationsInPlace` as classes that are not shared types; the table's test names their 7 twin rows the overlay
no longer has.

## Re-measuring (at each merge of main)

1. `bazel build //core:sql_dialect //core_rust:overlay_sql_jars //core_rust:reach_agent_deploy.jar`, then
   `java -cp <agent jar> com.legend.corerust.reach.LayerMembers sql [bodies] <jars>` four times: members and bodies of
   main's jar and of the overlay's (`libsql_doors.jar`, `librust_dialect.jar`).
2. The reach run: `bazel test //... --keep_going --//core_rust:swap=//core_rust:sql
   --jvmopt=-javaagent:<agent jar>=sql:<dir>`; for the `java_run` actions add the same flag to
   `tools/java_run/defs.bzl`'s pinned flags for the run and take it out again (never committed). The guard's own
   report is in its `test.outputs`. `core_rust/swap/reach_report.py sql` sums the directories.
3. `core_rust/swap/layer_census.py sql` twice: over the first-party jars the run's build events name (never
   `ls bazel-bin`), and over the overlay's three jars.
4. `core_rust/swap/entry_points.py sql <main members> <overlay members> <census> <testonly labels> <reach dir> <out>
   <main bodies> <overlay bodies> <overlay census> core_rust/swap/sql/SWAP_DIFFERENCES.tsv` writes the three tables; it
   exits 1 on an `OPEN` / `PRODUCT` row, on a class entered from the overlay that is not a shared type, on a default
   of `SqlDialect` a dialect shadow does not declare or that ran under the swap, and on a shared type's method that
   runs an unshadowed class of the layer from an origin that is not a test. ONE LISTED EXCEPTION to "a default that
   ran under the swap" (`MIRROR_ASKS`, 2026-12-31): `catalogType` and `bareNameReaches`, entered from the overlay's
   `CatalogModel` alone (its `asMains*` mirror asking a dialect that is not the layer's own), on receivers that are
   none of the twelve dialect shadows and no class of the overlay's jars -- the agent records the receiver's class
   of an interface's default method, and where that class comes from.
   Such a row's reason is `a default, run under the swap by THE MIRROR only`; the writer counts and prints them. Any
   other default, either of the two from another origin or on one of the twelve, or a report with no receivers,
   exits 1 as before.
