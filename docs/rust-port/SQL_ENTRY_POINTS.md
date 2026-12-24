# SQL generation's entry points, and who still reaches main's SQL Java under the swap

Stage S, step S2 (the SQL generation gate), bar item 5: *every public entry point of main's layer has a Rust twin or
is listed out of scope, and a guard test in a lane proves no Java class of the layer is reached on the swapped path.*
This file says what the three tables hold, how they were measured, what guards them, and what is listed. Numbers are
measured (2026-12-23, on AC, at 991b219f45 plus this work) unless marked inferred. The parser's counterpart is
`PARSER_ENTRY_POINTS.md`; the agent, the member reader, the census, the reach report and the tables' writer are the
same programs, taking the layer (`com.legend.corerust.reach.ReachLayer`, `core_rust/swap/layers.py`).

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
  of `SqlDialect`: every one of its 41 methods is declared by each of the twelve dialect shadows AND by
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

## The guards

- `//core_rust:sql_entry_points_test` (lane `core`), from class files: table A names every public class and member of
  the layer in //core's jar and no other; every `twin` is a member the overlay's jars have (its own, an extended
  shadow's, or every dialect shadow's); each of `SqlDialect`'s 41 methods is declared by each of the 12 dialect shadows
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
   runs an unshadowed class of the layer from an origin that is not a test.
