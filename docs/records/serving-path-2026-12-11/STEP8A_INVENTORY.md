# Step 8a's reading half: core's DuckDB use against the warehouse's C binding (2026-12-12)

> **A record** of the serving path's plan (`PLAN.md`, step 8a; summarised in `HOMEWORK.md` 20): the inventory as
> the session that read it wrote it, 2026-12-12. It is a reading at one commit, not a rule and not a design; its
> file and line numbers are that commit's. The spike that 8a also asks for (the binding's sessions under the
> server's and exec's tests) is not in it.

Read-only, at `98570429ad` (`origin/main`). No build, no test,
no Bazel was run; nothing in the repository was changed. Evidence is file reads, `git grep`, and `javap` on the pinned
driver jar already on disk (`.../external/+product_jars+duckdb_jdbc/jar/duckdb_jdbc-1.5.6.0.jar`; cited as "javap").
"Not established" = could not be shown by reading.

Path shorthand: `W/` = `warehouse/src/main/java/com/legend/warehouse/server/duck/`; `E/` =
`core/src/main/java/com/legend/exec/`; `D` = `core/src/main/java/com/legend/sql/dialect/DuckDb.java`; `A` =
`core/src/main/java/com/legend/sql/dialect/AnsiSqlRenderer.java`; `P` =
`core/src/main/java/com/legend/executionplan/ExecutionPlan.java`; `T/` = `core/src/test/java/com/legend/`.

HOMEWORK.md section 10, re-checked here and still true: the product's code names `jdbc:duckdb` only in
`E/DuckDbConnector.java:35` (file) and `:51` (in-memory), and two javadoc comments in
`core/src/main/java/com/legend/sql/dialect/DuckDb.java` (`:180`, `:185`) mention it; `org.duckdb` is imported in the product only by
`core/src/main/duckdb/com/legend/exec/DuckDbCells.java:6`; no `Appender`, `setFetchSize`, `setQueryTimeout`,
`Statement.cancel`, `jdbc_stream_results` or `duckdb_interrupt` in `core/src/main`.

## A. What core's DuckDB sessions do through JDBC, and what the binding has

The binding: 13 files, 2,223 lines. Every C function it calls is one table, `W/Duck.java:92-213`; its header says
"duckdb.h, v1.5.5" (`W/Duck.java:24`). A grep of `Duck.java` for
`stream|pending|appender|get_vector|vector_get|bind_value|bind_decimal|bind_date|bind_timestamp|bind_hugeint|bind_blob|query_progress|duckdb_config`
finds nothing.

### A1. Parameter binding

What reaches a DuckDB bind is fixed by `E/PlanParameters.java:144-168` (Integer->Long, Float->Double,
Decimal->BigDecimal, Boolean, String, StrictDate->LocalDate, DateTime->LocalDateTime, enum->its name), by the dialect
(`D:279-284`: FLOAT/DECIMAL/NUMBER bound bare, DATE/DATE_TIME as text cast to TIMESTAMP), and by
`E/JdbcStatements.java:696-772`. The binding's only binds: varchar, int64, null (`W/Duck.java:135-137`), double,
boolean (`:139-140`); `W/Conn.java:167-203` takes null/Long/Double/Boolean/String and throws for anything else
(`:187-190`, "which the warehouse does not bind").

| Value core binds on DuckDB | How today | Binding | Gap |
|---|---|---|---|
| Long (Integer; `Update` counts) | `setObject`, `JdbcStatements.java:738` | `duckdb_bind_int64`, `Conn.java:183` | none |
| Double (Float) | `:738` | `duckdb_bind_double`, `Conn.java:184` | none |
| Boolean | `:738` | `duckdb_bind_boolean`, `Conn.java:185` | none |
| String (text, an enum's name, the execution id) | `:738` | `duckdb_bind_varchar`, `Duck.java:135` | none |
| BigDecimal (Decimal, bound bare) | `setObject`, `:738`; `bindable` `:786-800` | none | **missing**: `duckdb_bind_decimal`, or `duckdb_bind_value` over `duckdb_create_decimal` (`Duck.java:192` exists, `bind_value` does not). Width and scale the driver's native side gives a bare BigDecimal: not established (a probe record, `docs/execution-plan-boundary-2026-10-05/probes/literal-results.txt`, shows it typed as its literal on DuckDB 1.4.4) |
| LocalDate (StrictDate, bound bare: `bindsJavaTime` true, `DuckDbConnector.java:74-76`) | `setObject`, `:738` | none | **missing**: `duckdb_bind_date` (or `bind_value` over `duckdb_create_date`, `Duck.java:196`) |
| Date / DateTime as text | `setString`, `:728` (`PlanRunner.dateTimeText`, `PlanRunner.java:1091`), `:731`; the cast is in the SQL (`A:2325-2366`) | varchar | none |
| null | `setNull(index, type)`, `:741`; the driver ignores the type (javap: `DuckDBPreparedStatement.setNull` -> `setObject(i, null)`) | `duckdb_bind_null`, `Duck.java:137` | none |
| A list, for `= ANY(?)` (`A:2481-2505`, `Binding.Array` `P:971`) | `setArray(createArrayOf(elementSqlType, items))`, `:705-717`; elements Long, String, Boolean, LocalDate, `java.sql.Timestamp` (`arrayElement`, `:804`); element types BIGINT, VARCHAR, BOOLEAN, DATE, TIMESTAMP (`core/src/main/java/com/legend/planner/QueryParameters.java:42-110`; lists of decimals refused there) | none | **missing**: a list bind. Needs `duckdb_bind_value` (absent) over `duckdb_create_list_value` (`Duck.java:206`) and the element creators (`:179-211`, present) |
| A key cell (`Binding.Key`, `P:979`) | `setString`, `:752` | varchar | none |
| A JSON payload (`Binding.Payload`, `P:1005`) | `setString`, `:761` | varchar | none |
| A source path (`Binding.Source`, `P:991`) | `setString`, `:769` | varchar | none |
| A staged CSV's path | `readsFile`: `getParameterCount() == 1`, then `setString(1, path)`, `:337-349` | `duckdb_nparams` (`Duck.java:129`) + varchar | none |

Missing, in all: three bind kinds (decimal, date, list) and one downcall they share (`duckdb_bind_value`).

### A2. Result decoding

**The binding reads no DuckDB vector.** It declares no `duckdb_data_chunk_get_vector` / `duckdb_vector_get_data` /
`_validity`; its one read is each chunk exported as an Arrow C array (`duckdb_fetch_chunk`, `Duck.java:113`;
`duckdb_data_chunk_to_arrow`, `:117`; `W/Result.java:109-122`), copied into a heap `Columnar` by `W/ColumnData.java`.
`Columnar`, `DuckType` and `ApiValues` are `com.legend.warehouse.sqlapi` types (imported by `ColumnData`, `Collect`,
`DuckValues`, `ArrowStreams`, `TypeTree`). So "does the binding read type X" below means "does `ColumnData` copy X's
Arrow array".

**Core decodes by the driver's Java class**, per slot kind: `E/JdbcDecode.java:132-152` (kinds), `:246-316` (dispatch).
There is no decoder from the binding's columns (or from Arrow buffers) to core's typed cells: it has to be written.

| DuckDB type | Driver hands (javap `DuckDBVector.getObject`) | Core's arm | Binding's Arrow copy |
|---|---|---|---|
| BOOLEAN | Boolean | `bool`, `JdbcDecode.java:439` | yes, bits, `ColumnData.java:88` |
| TINYINT..BIGINT, UTINYINT..UINTEGER | Byte/Short/Integer/Long | `integral`, `:388-401` | yes, fixed width (scalar arm, `:77`) |
| UBIGINT | BigInteger | `integral` | yes, fixed width |
| HUGEINT (lite answers it: `D:111-126`) | BigInteger | `integral` | yes, 16 bytes |
| UHUGEINT | BigInteger | "not yet decided" in the dialect's catalog table (`D` about `:391-453`) | yes, 16 bytes |
| FLOAT, DOUBLE | Float, Double | `floating`, `:403-415` | yes |
| DECIMAL | BigDecimal | `decimal`, `:417-429` | yes; the byte width of a narrow DECIMAL in the export: not established |
| VARCHAR | String | `text`, `:450` | yes, offsets and bytes, `:84` |
| JSON | `org.duckdb.JsonNode`, read as text by `DuckDbCells.java:6-15` | `jsonText`, `:467` | yes, as text; JSON is a VARCHAR alias (`W/TypeNames.java:48`). `DuckDbCells` and its ServiceLoader join (`E/DriverCells.java`) are not needed on this path |
| DATE | LocalDate | `temporal`, `:321-348` | yes |
| TIME | LocalTime | `time`, `:379` | yes |
| TIMESTAMP (microseconds) | `java.sql.Timestamp`, re-read as `LocalDateTime` (`Reader`, `:65-119`; `reread`, `:207-221`) | `temporal` | yes |
| TIMESTAMP_NS (lite writes it: `D:79-93`, `:307-317`) | `java.sql.Timestamp` | `temporal` | named (`TypeNames.java:58`); what the export gives on the pinned library: **not established** (D20; must be run) |
| TIMESTAMP_S, TIMESTAMP_MS | `java.sql.Timestamp` | `temporal` | named (`TypeNames.java:56-57`); unit handling not established |
| TIMESTAMPTZ | OffsetDateTime, must be UTC | `temporal`, `:321-348` | yes, a UTC instant |
| TIME_TZ | OffsetTime | not established | named only (`TypeNames.java:60`) |
| BLOB | `java.sql.Blob` | left out of the dialect's catalog table | yes, bytes, `:84` |
| UUID | `java.util.UUID` | "other" in the catalog table | yes, `:84` |
| INTERVAL | String | "other" | yes, 16 bytes |
| ENUM | String | `text` | yes, dictionary, `ColumnData.java:95-119` |
| LIST, ARRAY | `java.sql.Array` | `array`, `:481` | yes, `:72` |
| STRUCT | `java.sql.Struct` | `struct`, `:508` | yes, `:76` |
| MAP | `java.util.Map` | `map`, `:545` | yes, `:75` |
| UNION, BIT | Object, String | by pure type, `:593-675` | named (`TypeNames.java:61-62`); copy not established |
| TIME_NS, VARIANT, GEOMETRY, BIGNUM | LocalTime, Object, Blob, - | - | unknown to the binding: its type ids stop at 33 (`Duck.java:53-57`), so `TYPE<id>` (`TypeNames.java:79`) |

Three behaviours a new decoder must reproduce or replace on purpose:

1. **A text slot is read with `getString`** (`JdbcDecode.java:197`). On the pinned driver that is DuckDB's own VARCHAR
   cast only for BLOB, GEOMETRY, LIST, STRUCT, MAP, ARRAY, UNION; for every other type it is Java's `toString()` of
   the driver's object (javap `DuckDBResultSet.getString`): a DOUBLE's text is `Double.toString`, a TIMESTAMP's is
   `java.sql.Timestamp.toString`. How often a text slot sits over a non-VARCHAR DuckDB column: not established.
2. **The tagged lane finds columns by label** (`rs.findColumn(slot.name())`, `JdbcDecode.java:169-185`).
3. **Reported columns** (`JdbcStatements.java:326-334`: label, type name, JDBC type with precision and scale,
   nullable). The driver reports HUGEINT, UHUGEINT, UBIGINT, JSON, UUID, MAP, ENUM, INTERVAL as OTHER (javap
   `DuckDBResultSetMetaData.type_to_int`), which `E/WireTypes.java:24-40` turns into no type, and reports every
   column nullable. The binding gives names and logical types (`Duck.java:124-126`, `W/Result.java:56`, written "as
   DuckDB's JDBC driver reports it", `W/TypeNames.java`), decimal width and scale included (`TypeNames.java:46`). The
   table from a DuckDB type id to core's `SqlType` has to be written, and to match today's answers.

### A3. Session set-up

- Two statements, both plain `SET`: `SET TimeZone='UTC'` (`D:238-240`) and, for a repeatable run, `SET threads TO 1`
  (`D:249-251`); made into a target's session statements at `core/src/main/java/com/legend/planner/Targets.java:26`,
  `:64`, `:70` and sent as ordinary statements. No database settings (`D:103-105`), no raise read-back (`D:98-100`).
- No `INSTALL`, `LOAD`, `ATTACH` or `PRAGMA` text in `DuckDb.java`, exec, the planner or the database package (grep).
- Functions that need DuckDB's bundled extensions: `read_csv` (`D:1061`), `read_json_objects` (`D:1116`),
  `json_each(CAST(? AS JSON))` (`D:1144`), and `SET TimeZone` itself. Whether the library the binding loads carries
  them: not established (`W/DuckLibrary.java` takes `--duckdb-library` or the file beside the executable; the
  warehouse's build takes it out of its own driver jar, `warehouse/BUILD.bazel:323-325`).
- The binding: `Database.open(null)` is an in-memory database, a path a file (`W/Database.java:38-48`), opened with no
  configuration (`:43`). `Database.connect` does more than core wants: it binds a principal and creates two TEMP
  MACROs over the warehouse's `AuthenticatedUser` function (`:70-76`); its own `SET SESSION TimeZone = 'UTC'` is
  `:64`. Core needs a plain connect.

### A4. Loads

`P:1246` permits six kinds; exec delivers three and refuses three (`E/PlanRunner.java:519-607`).

| Kind | Delivery on DuckDB | Binding |
|---|---|---|
| `Statement` (`P:1250`) | the statement, executed (`PlanRunner.java:523-526`) | `Conn.execute(sql)`, `W/Conn.java:45` |
| `Statements` (`P:1272`) | each statement of the data blob, executed (`:527-544`) | same |
| `File` with `Delivery.Reads` (`P:1294`) | the file staged, then `INSERT ... SELECT * FROM read_csv(?, ...)` with the path bound (`:545-597`; `D:1054-1065`) | `duckdb_nparams` + varchar: present |
| `Bound`, `Stream`, `Attach` (`P:1352`, `:1381`, `:1411`) | refused by exec, host-only (`:599-607`) | nothing needed |

JSON sources are the same shape: a path or a payload bound as text (`D:1113-1121`, `:1132-1146`). A load's statements
run as one script, `BEGIN TRANSACTION; ... COMMIT;` (`D:258`), plain SQL. **No Appender anywhere:** none in
`core/src/main`, none declared in `Duck.java`. Nothing is missing for loads.

### A5. columns, describe, transactions, cancel, the raise read-back, JSON cells

| Need | Today | Binding | Gap |
|---|---|---|---|
| `columns` | executes, reads metadata (`JdbcStatements.java:304`); live at `PlanRunner.java:776` | `Conn.execute` + `Result.columns()`, `W/Result.java:56` | the type table of A2.3 |
| `describe` | prepares, reads metadata, runs nothing (`JdbcStatements.java:314`) | `Conn.describe`, `W/Conn.java:67-94`; it answers no columns when a type is INVALID and the statement has parameters | that case. No caller of `PlanRunner.describe` / `PlanRunner.columns` found in the repository (grep) |
| A transaction | `setAutoCommit(false)`, `commit`, `rollback` (`JdbcStatements.java:352-388`; `E/Sessions.java:457-531`) | none as such; `Conn.exec(sql)`, `W/Conn.java:206` | small: the driver itself sends `BEGIN TRANSACTION`, `COMMIT`, `ROLLBACK` as SQL (javap `DuckDBConnection`). "Is a transaction open" (`getAutoCommit`, `Sessions.java:457`) becomes a flag kept in Java |
| A snapshot | `inSnapshot`, `JdbcStatements.java:496-569` | - | none: DuckDB's is a plain transaction (`D:1620`); the driver refuses `setTransactionIsolation` anyway (javap) |
| A failed statement inside a transaction | rollback, since DuckDB aborts the whole transaction (`DuckDbConnector.java:61`; `JdbcStatements.java:87-101`) | `ROLLBACK` through `exec` | none |
| Cancel | **core has none today** | `Conn.interrupt()`, `W/Conn.java:226` (`duckdb_interrupt`, `Duck.java:98`); `DuckException.interrupted()` | none in the binding |
| The raise read-back, `held(...)` | `JdbcStatements.java:155-219`, null when the dialect declares none | - | none: DuckDB declares none (`D:98-100`) |
| Rows changed; has a result | `update`, `:293`; `execute`, `:283` | `Result.changed()`, `W/Result.java:86`; `hasRows()`, `:81` | none |
| JSON cells | `DuckDbCells` | text | none (A2) |
| An error's record | built on `java.sql.SQLException`: `E/RaisedErrors.java:229` (`dataErrorOf`, message and SQLSTATE verbatim), `:248` (`lost`, by JDBC exception type), `:158`, `:177` | `W/DuckException.java`: a kind and a message, no SQLSTATE | **a gap in parity, not in function.** A non-JDBC door exists (`RaisedErrors.dataError(String, Throwable, sites)`, `:210`, MongoDB's). Whether `duckdb_result_error`'s text equals the driver's message, and what SQLSTATE the driver sets: not established |

### A6. Streaming

- **Absent from the binding:** `duckdb_execute_prepared_streaming`, `duckdb_pending_prepared_streaming` and the rest
  of the pending family, `duckdb_stream_fetch_chunk`, `duckdb_result_is_streaming`. `duckdb_fetch_chunk` is there
  (`Duck.java:113`). Which streaming entry point the pinned header still supports: not established (no `duckdb.h` on
  this machine; `PLAN.md:306` records that the driver's own native library exports them).
- **Where they go:** `Conn.runPrepared`, `W/Conn.java:139-159`, the one place that calls `duckdb_execute_prepared`
  (`:143`). `Result.chunks` (`W/Result.java:100-143`) keeps its shape.
- **After a failed execute, the error is read:** `Conn.java:143-150` (prepared; message and error type) and
  `:206-214` (`duckdb_query`).
- **After a null chunk, it is not:** `W/Result.java:113` is `if (chunk.equals(MemorySegment.NULL)) return;`. The read
  ends as a normal end and `duckdb_result_error` is never asked. On a streamed result that is the same silent short
  answer the pinned driver gives. It must be fixed with the streaming calls, and tested by a query that fails late.
  (The Arrow conversion's own error is checked, `Result.java:116-122`. `Database.keywords` checks a state and reads no
  message, `W/Database.java:149-155`.)
- Not established: whether exec ever sends a statement on a connection whose result is still being read (a streamed
  result allows one open result a connection; `PLAN.md:606-607` asks for that proof).

### A7. Callbacks

**None.** Core registers no function with DuckDB and hands it no Java method (grep of `core/src/main` for
`upcall|scalar_function|registerFunction|create_function`: comments only). The binding's only upcalls are the
warehouse's `AuthenticatedUser` (`W/AuthenticatedUser.java:61`), reached from `Database`'s constructor (`:30`),
`connect` (`:73-76`) and `close` (`:175`) and from `Conn.close` (`W/Conn.java:259`). Core needs none of them.

## B. The tests

### Counts at this commit

Occurrences in `*.java` outside `docs/` (the plan's 332 and 112 are line counts):

| Call | Occurrences | By tree |
|---|---|---|
| `TestBackends.platform()` | 333 | core 233, compatibility 52, test-runner 42, spec 4, pct 2 |
| `TestBackends.platformFile(` | 2 (5 more under `docs/records/serving-path-2026-12-11/probes/`) | core |
| `TestSessions.over(` | 121, in 54 files | core 90, compatibility 21, test-runner 7, pct 3 |

### The sort

`platform()` returns a `TestBackend`, not a connection (`T/testbackend/TestBackends.java:88`), so a fourth group is
needed: sites that open nothing.

| Class | `platform` / `platformFile` (335) | `TestSessions.over(` (121) | Total (456) |
|---|---|---|---|
| (0) opens no connection | 71 | 0 | 71 |
| (i) SQL only, set-up or inspection | 36 | 0 | 36 |
| (ii) hands the connection to the product | 220 | 108 | 328 |
| (iii) needs JDBC itself | 8 | 13 | 21 |

- **(0), 71:** 50 are `.dialect()`, `.type()`, `.name()`, `.withStorelessRuntime()`, `.connectionBody()`,
  `.specificationAndAuth()`; 21 are a bare `platform()` compared, named or used for a model's text or a plan only
  (`T/integration/TsIslandTest.java:2154`, `compatibility/test-runner/src/test/java/com/legend/integration/StressSuites.java:90`).
- **(i), 36:** 28 run SQL on the connection and never hand it on: the resolver tests, which run the product's planned
  SQL text themselves (`T/resolver/ResolveNestedNavTest.java:79`, `:102`), `T/lowering/SqlCanonConformanceTest.java:37`,
  `T/lowering/JoinTortureTest.java:51`; 2 write a DuckDB file the server then opens by path
  (`T/server/ArrowScorecardTest.java:352`, `T/server/ArrowScorecardTimingTest.java:159`); 6 open a connection and never
  use it (`T/integration/StressTest.java:21` and its five siblings).
- **(ii), 328:** 179 `.open(` sites pass the connection to a product run, most through `Lean.run`
  (`T/testing/Lean.java:47`, which wraps it at `:98-99`), `Program.last`, `EdgeProgram`, `PlanCases`; 41 bare sites
  pass the backend to a helper that opens and runs (`T/testing/LaneFloor.java:58`,
  `pct/src/test/java/org/finos/legend/lite/pct/extension/PctBackend.java:37`,
  `spec/src/test/java/com/legend/rcorpus/MinimalCorpus.java:511`: the lanes behind PCT and the corpus); 108
  `TestSessions.over(` sites, 18 of them in shared helpers (`Lean` 10, `PlanCases` 4, `ChannelB` 2, `Program` 1,
  `PctBackend` 1). At least 33 of the `.open(` sites also run their own fixture SQL on the same connection first
  (`compatibility/test-runner/src/test/java/com/legend/DecimalKindsTest.java:78-88`): those are the trap's cases.
  At least 14 `over(` sites are in files named for H2 or Postgres (`T/exec/PlanRunnerH2Test.java` 5,
  `T/exec/SessionStatementsOnceH2Test.java` 5, `T/edge/PureMeaningPostgresTest.java` 2, `T/exec/RowLoadH2Test.java` 1,
  `T/integration/WritePlansH2Test.java` 1) and are untouched by this step.
- **(iii), 21 sites in 12 files, the complete list:**
  1. `T/exec/TaggedSelectionTest.java:97`, `:132`: `JdbcDecodeCases.row(c, ...)` (`:53`, `:61`), the JDBC decoder
     itself.
  2. `test-runner/src/test/java/com/legend/exec/ExecuteInDbProbeCountTest.java:43`: a counting `Proxy` over the
     connection (`:54-62`).
  3. `test-runner/src/test/java/com/legend/planner/SentStatementsAreThePlansTest.java:222` and its 2 `over(` sites:
     `RecordingConnection`, `Wrapper.unwrap`, `prepareStatement`, `getMetaData` (`:222-235`).
  4. `test-runner/src/test/java/com/legend/ladder/LadderRender.java:196`: a recording `Proxy` (`:208-248`).
  5. `T/integration/CypherParityTest.java:37`: `setAutoCommit(false)` / `rollback()` between cases (`:206-212`).
  6. `T/integration/CypherParityNativeTest.java:40`: the same.
  7. `T/integration/SqlParityTest.java:45`: the same.
  8. `T/integration/StreamingIntegrationTest.java` (4 `over(` sites, `:119-131`): a row-counting `Proxy` (`:486-515`).
  9. `T/integration/WritePlansTest.java` (1): asserts `getAutoCommit()` after a run, joins a JDBC transaction
     (`:86-120`).
  10. `T/integration/CypherWritePlansTest.java` (2): `setAutoCommit` / `rollback` (`:144-149`).
  11. `T/exec/CatalogTurnFailureTest.java` (3): `c.rollback()` under the session (`:94`).
  12. `T/sql/dialect/CatalogModelTest.java` (1): its own `DriverManager.getConnection("jdbc:duckdb:")` (`:259-267`).

  Items 5 to 7 and 9 to 11 use only JDBC's transaction calls, which are `BEGIN` / `ROLLBACK` statements on DuckDB:
  they could be re-spelled. Items 1 to 4, 8 and 12 observe or test JDBC itself.

### How I classified, and where I am unsure

- By script over each site's scope (a `try` block, the method, or the whole file for a field), reading how the
  connection's variable is used; then by hand for every site the script could not place, for every local helper that
  takes a connection, and for every file with a JDBC marker (`Proxy`, `RecordingConnection`, `unwrap`,
  `prepareStatement`, `getMetaData`, `setAutoCommit`, `rollback`, `JdbcDecode`, `JdbcStatements`, `DriverManager`).
  The scripts and their per-site output were scratch and are not kept; the lists that decide anything are in this
  file in full.
- A site that does both set-up SQL and a product run is (ii). A site is (iii) only where the test observes or drives
  JDBC, not where it merely reads a `ResultSet`.
- **Unsure:** (a) which database each of the 108 `over(` sites runs on: read per file, not per site, for the files
  that take their database from a list or mix H2 and the platform (`T/planner/DateTimeFractionTest.java`,
  `T/planner/ZonedDateTimeParameterTest.java`, `T/integration/DeliveryFixtures.java`, `T/exec/DataSourceServersTest.java`,
  `compatibility/.../integration/DataDeliveryMatrixTest.java`, `compatibility/.../edge/FrameBoundaryTest.java`).
  (b) "At least 33" fixture-SQL sites is a floor: fixture SQL inside a helper was not traced. (c)
  `T/exec/DataLoadsTest.java:170` calls `Sessions.owned(c, folder)` and `Sessions.borrowed` directly; I counted it
  (ii). (d) The 41 bare (ii) sites were read from the helper's name and a spot check, not each to its end.

### What the three calls do not count

- **Every platform connection in a test is the product's own JDBC connection.** `TestBackend.open()` returns
  `java.sql.Connection` (`T/testbackend/TestBackend.java:40`); the in-process backends get it from
  `Connectors.of(t).openPrivate(...)` (`T/testbackend/InProcessBackend.java:26-37`), which is
  `DuckDbConnector.openPrivate` (`E/DuckDbConnector.java:49-52`). When that method stops returning a JDBC connection,
  the root of all 328 (ii) sites changes, not 328 separate places.
- The product's own API takes JDBC from tests: `Sessions.borrowed(Connection)` and `owned(Connection)`
  (`E/Sessions.java:285-302`), `Sessions.Opener` (`:412-414`), `SessionSource.Fresh` (`E/SessionSource.java:72`; 8
  uses in 5 test files); `TestSessions.over` / `owning` / `readsFilesFrom` / `connectionOf`
  (`T/testbackend/TestSessions.java:40`, `:52`, `:65`, `:91`).
- Other doors to the same DuckDB: `TestBackends.of(` / `all()` / `inProcess()` / `named(`, 237 occurrences in 107
  files; `jdbc:duckdb` written out in 25 test files (`T/sql/dialect/CarrierDifferentialTest.java` 21 times,
  `T/exec/JdbcDecodeDuckDbTest.java` 5); 28 test files named for DuckDB.
- The DuckDB test backend is built on the driver: `DuckDBConnection.duplicate()`
  (`T/testbackend/DuckDbBackend.java:30`, `:82`), `getCatalog()` (`:78`), and workspaces as `ATTACH` / `USE` /
  `DETACH` behind a closing `Proxy` (`T/testbackend/DuckDbWorkspaces.java:78-129`).
- Fixtures and referees that use typed JDBC: seeds through `PreparedStatement` with `setObject` / `setTimestamp`
  (`T/testcases/SqlParity.java:210-244`, `T/testcases/IqParity.java:446-496`, `T/integration/TsIslandTest.java:129-191`);
  referees that read the driver's own objects (`SqlParity.java:439-457`, `:505` names `org.duckdb.JsonNode`;
  `T/testcases/CypherValues.java:441-486`). They sit behind (ii) sites and need the missing binds of A1 or a re-spelling.
- A precedent for a backend with no JDBC session: `TestBackend.opensJdbc()` (`TestBackend.java:50`), false for
  MongoDB (`T/testbackend/MongoDbBackend.java:46`), read in one place (`T/exec/ProductRaiseProbeTest.java:71`).

## C. Sizes for 8b to 8f

| Step | Item | Size | Reason |
|---|---|---|---|
| 8b | The batch seam, every database | medium | `Statements.rows` hands a row at a time (`E/Statements.java:139`; `JdbcStatements.java:414-460`); two implementations to change (JDBC's 807 lines, MongoDB's 392) and every reader of `Cells`. `Batch`, `Batcher` and `ResultSink.batch` exist. Not inventoried further here |
| 8c | The module move | medium | 2,223 lines; five files import `com.legend.warehouse.sqlapi` (`Columnar`, `DuckType`, `ApiValues`), which must move or be replaced; ten warehouse classes use the folder |
| 8c | `AuthenticatedUser` stays behind | small | four call sites: `Database.java:30`, `:73-76`, `:175`; `Conn.java:259` |
| 8c | One DuckDB version | small to write, uncertain to prove | 1.5.6.0 and 1.5.5.1 (`tools/deps/jars_table.bzl:27`, `:35`); the header the binding was read from is 1.5.5 (`Duck.java:24`) |
| 8c | Streaming calls and the null-chunk check | small in lines, high in risk | A6: a handful of downcalls, `Conn.java:139-159`, `Result.java:113` |
| 8c | The missing binds | small | A1: decimal, date, list; one shared downcall |
| 8d | The Arrow-backed batch and the decode | **large** | no decoder from Arrow buffers to core's cells exists; `JdbcDecode` is 684 lines over 14 slot kinds, keyed on the driver's classes; nested values, the tagged lane, text slots (A2.1), HUGEINT, decimals, the timestamp ruling (D20) |
| 8e | The connector and sessions | **large** | `Sessions.Session.connection()` is a JDBC connection (`Sessions.java:66`); `DatabaseConnector.openPrivate` returns one (`E/DatabaseConnector.java:41`); DuckDB is the platform's engine, and the own-sessions seam refuses loads (`E/PlanSessions.java:310-311`, `:407`) while the platform arms open JDBC (`:307`, `:344`); the system catalog's turn is JDBC transaction calls (`Sessions.java:508-531`); a whole `Statements` to write |
| 8e | Error records | medium | A5's last row: `RaisedErrors` on `SQLException`, SQLSTATE and message parity |
| 8e | The tests | **large** | B: 328 (ii) sites on one root, 21 (iii) sites in 12 files, the test backend's `duplicate()` and workspaces, typed fixtures |
| 8e | The guard, the driver off the product's list | small | two sites (`DuckDbConnector.java:35`, `:51`), `DuckDbCells`, `core/BUILD.bazel:417`, `:529`, `:2798` |
| 8f | The native library ships | medium | outside A and B; `DuckLibrary` (77 lines) already takes a path. Which extensions the shipped library carries: not established |

### The riskiest

1. **The decode (8d).** Every answer type PCT and the corpus produce, rebuilt from Arrow buffers with no existing
   decoder, including one behaviour that is Java's `toString` of driver objects (A2.1).
2. **The tests and the two copies (8e).** 328 sites hand a `java.sql.Connection` that is today the product's own;
   at least 33 put fixtures on it first. Any test left on JDBC beside a product on C has its fixtures in the other
   copy.
3. **Streaming (8c).** The binding ends a read on a null chunk without asking for the error (`Result.java:113`), the
   streaming calls are absent, and which of them the pinned library still supports was not established.
4. **Sessions for the platform's engine (8e).** The seam MongoDB uses is not enough as it stands: loads are refused
   on it, and the platform, system-catalog and transaction paths hold a JDBC connection; error text and SQLSTATE
   parity ride on the same change.
