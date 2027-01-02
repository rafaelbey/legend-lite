# The dialect seam (2026-11-03)

How the JVM uses a Rust dialect (docs/rust-port/PHASE1.md §3, step 3): one C export, `lite_dialect`, answering one
method of Java's `SqlDialect` (and its `HostOperations`) per call, JSON in and JSON out. The JVM side is written against
this file; `src/seam.rs` (`lite_dialect::dispatch`) and `lite-ffi`'s `lite_dialect` implement it, and their tests hold
every op below (`src/seam/tests.rs`, `src/seam/h2_tests.rs`, `src/seam/engine_tests.rs`, `lite-ffi/src/lib.rs`, and
`tests/dialect_differential.rs`'s `the_seam_answers_as_<dialect>s_renderer_does` over every op of each dialect's inputs
in the golden oracles; `src/seam/postgres_tests.rs` for Postgres, `src/seam/sqlite_tests.rs` for SQLite,
`src/seam/trino_tests.rs` for Trino, `src/seam/databricks_tests.rs` for Databricks, `src/seam/clickhouse_tests.rs` for
ClickHouse, `src/seam/bigquery_tests.rs` for BigQuery, `src/seam/snowflake_tests.rs` for Snowflake,
`src/seam/mariadb_tests.rs` for MariaDb and MySql, `src/seam/mongodb_tests.rs` for MongoDb).

Rust answers DuckDB, H2 and H2Modern (docs/rust-port/PHASE1.md §4, steps 3 and 4b), Postgres (step 5b), SQLite (step 5d), Trino and
Databricks (step 6b), ClickHouse and BigQuery (step 6c), Snowflake (step 6e), MariaDB and MySQL (step 6f), MongoDB (step
6g); each in the product's style alone (the compatibility edge's upstream style, the owner's ruling 48, and the tests'
harness's, ruling 52, went 2026-12-08 at the merge of main at `2a35b99442`, the owner's ruling 54: §2). (The engine-text dialects -- `EngineStyleH2`, `EngineStyleDB2`, `EngineStyleComposite`, step 4c -- and their
ops, `fromEngineText` and the five `engine.*`, went 2026-11-30, as main's A2 deleted the Java printers: §3b.) Every
answer below is DuckDB's -- `DuckDb.java`'s overrides, `AnsiSqlRenderer`'s implementations
and `SqlDialect`'s defaults, exactly as Java answers them -- unless §3a gives H2's and H2Modern's (`H2.java`'s and
`H2Modern.java`'s overrides over the same base), §3c Postgres's (`Postgres.java`'s), §3d SQLite's
(`SQLite.java`'s, with `SqliteRegex.java`, `SqliteDigests.java` and the passes it installs), §3e Trino's (`Trino.java`'s,
with `PivotAsGroupBy.java` and `AsOfAsPick.java`), §3f Databricks' (`Databricks.java`'s), §3g ClickHouse's
(`ClickHouse.java`'s, with `OuterJoinResidualsAsMatches.java`), §3h BigQuery's (`BigQuery.java`'s, with
`FoldsAsRecursiveCtes.java`), §3i Snowflake's (`Snowflake.java`'s, its own nested `PivotAsGroupBy` among them), §3j
MariaDb's (`MariaDb.java`'s, with `WindowAggregatesAsCorrelated.java`), §3k MySql's (`MySql.java`'s over MariaDb's,
with `WindowsComputedBelow.java`) or §3l MongoDb's (`MongoDb.java`'s, with `MongoDbPipeline.java` and `MongoJson.java`).

**Since `main`'s merge at `c4a39e06d` (2026-11-10; docs/rust-port/PHASE2.md §4, the merge's entry).** The seam
answers `main`'s `SqlDialect`: `forServer`, `serverVersions` and `failingStatement` are gone from the interface (lite's
one H2, 2.5.252, since 2026-11-05; no plan names a server version), so the `forServer` and `failingStatement` ops and
the `serverVersions` fact are gone, and a spec naming a `server` is refused (`a dialect's spec names no server version:
no dialect is chosen by one (main's SqlDialect, 2026-11-05)`); `H2Modern` is no dialect the seam opens (its overrides
are H2's, §3a). New: the `csvLoad` op (§3) and the `verdictSavepoint` and `fusedStatementBudget` facts. A refusal of
kind `DIALECT_CAPABILITY` is `com.legend.sql.DialectCapability` (§5; in `com.legend.sql` since `main`'s 2026-11-09).
Where a section below still names `forServer`, `failingStatement`, `serverVersions` or H2Modern, it describes the seam
before the merge.

## 1. The call

```c
char *lite_dialect(const char *spec, const char *op, const char *args);  /* freed with lite_free */
```

Every argument is a NUL-terminated UTF-8 string. The answer is a new string the caller frees with `lite_free` (and
`lite_unfreed` counts), folded as every export of `liblite_ffi` folds:

```
OK\n<the answer, compact JSON>
ERR\n<kind>\n-\n-\n<message>
```

The phase and position fields are always `-`; the message is the rest of the text and may hold newlines.

- **Thread and stack.** Each call runs on the calling thread's worker, waited for before `lite_dialect` returns: a
  thread of its own with at least 256 MB of stack reserved (`DIALECT_STACK_BYTES`; reserved, not committed; the
  worker's is the parser's 512 MB, since the parser doors share it), made on the calling thread's first call and kept
  for its next ones, ended when the calling thread ends (2026-11-05: a thread per call cost about 35 µs). The calling
  thread's stack (a JVM thread's 1 MB) is never used for the tree. The worker answers a MIR nested at most 4,096
  levels itself (`lite_dialect::stack::FAST_LEVELS`; measured: 2,045 nested calls need between 32 and 64 MB in a
  debug build and more than 1 MB in release). **A deeper MIR is answered on a thread made for that call**
  (`lite_dialect::stack::on_deep_stack`, since stage S step S3, 2026-12-24): its stack holds the seam's two depth
  limits (§2) at 3 times the most a level was measured to take (4,930 bytes a level outside a type, 336 inside one;
  2.1 GB reserved in a release build, committed only as deep as the call goes, given back when the call ends), so
  the answer never depends on the calling thread's stack: `lite_dialect::dispatch` gives the same answer natively on
  a thread of 512 KB, on an 8 MB main thread and on the worker (a thread that is not the worker is taken for 1 MB
  and answers 128 levels itself). Which thread answers is decided by a COUNT of the args' nesting, never by the
  stack's state. A stack overflow aborts the process (it is not a panic); the depth limits and that headroom are
  what keep it out of reach. What a call commits of the worker's stack stays committed while the worker lives. If
  the host reserves no stack for a deep call, the call is refused `STACK_OVERFLOW` with the reason.
- **How the JVM reads an answer** (stage S step S4, 2026-12-29; `com.legend.ffi.Lite.dialectAnswer`,
  `RustDialectAnswer`, `RustDialect.asked`). The shim does not make the answer a `String`. It keeps the library's
  allocation (`Lite.Answer`, closed = `lite_free`), finds the answer's end itself (the library hands no length:
  a word-aligned scan for the NUL), and reads the bytes where they are. An answer of 65,536 bytes or more whose
  form is one of the four an op answers SQL text in -- a JSON string; a statement `{"sql":"...",...}` (`sql` its
  first field, §4); either as the `answer` of a hand-off's `{"types":[...],"answer":...}` (§2) -- has its TEXT
  decoded straight from the bytes (JSON's escapes, UTF-8 of every width, a `\uD800` kept as the char it is) into
  a `StringBuilder` of exactly the text's chars and that builder's `String`; the bytes around the text go through
  `Json.parse` with the text's place left empty, and the text's node is put back at its place. Anything else -- a
  shorter answer, another form, a text that is not strictly a JSON string of well-formed UTF-8 -- is read as it
  always was (the bytes as a `String`, `Json.parse`: its errors its own). The two readings give equal nodes
  (`RustDialectAnswerTest`; and every answer of the four render oracles, 48,463 answers in both forms: measured,
  `docs/rust-port/SQL_FUZZ.md` round 13). The six ops that answer SQL text make their args INSIDE the call
  (`asked` takes a supplier): the request's maps, its JSON text and its native copy are all gone before the answer
  is read. So while a large answer crosses, the JVM's heap holds of the hand-off the text's builder (one byte a
  char while every char is Latin-1, two after) and its `String`: the least main's own `StringBuilder` and
  `toString` hold. This is what makes the swapped product answer wherever main answers at a given heap (§5,
  `OUT_OF_MEMORY`). **A change of the answer's form must keep those four forms' starts** (`"`, `{"sql":"`,
  `{"types":`...`,"answer":`): a form the reader does not know is still read, by `Json.parse`, at the old cost.
- **Panics.** A panic on the worker, or a worker that cannot start, is answered `ERR\nINTERNAL\n-\n-\n<the panic's
  message>`; the panic is caught on the worker, so the worker outlives it, and nothing unwinds into the caller.
- **Fresh per call.** The dialect is made from `spec` for each call and dropped after it: DuckDB, the H2 family,
  Postgres, Trino and Databricks carry no state from one render to the next, and SQLite's is a statement's own (its
  markers, its root's labels and selects, and its fresh names `__b<n>`, started over at each outermost render: the
  user's ruling, 2026-11-03), as ClickHouse's (its query nesting and the root's correlated-subquery flag),
  BigQuery's (the markers in scope, the statement's labels, each select's counted MODEs) and Snowflake's (the
  statement's labels, the lambdas and FLATTENs in scope, its fresh names `__f<n>`, `__s<n>`, ..., started over at each
  outermost query render) and MariaDB's and MySQL's (the statement's labels and root selects, the markers and counted
  MODEs in scope, the root values written as their text) are. (This supersedes
  PHASE1.md §3's handle: no dialect state is held
  between calls.) The JVM may read `facts` once per dialect and cache it.

## 2. Arguments

### `spec`

```json
{"dialect": "DuckDb" | "H2" | "Postgres"
             | "SQLite" | "Trino" | "Databricks" | "ClickHouse" | "BigQuery" | "Snowflake" | "MariaDb" | "MySql"
             | "MongoDb",
 "server": null, "settings": [["MODE", "LEGACY"], ["DEFAULT_NULL_ORDERING", "HIGH"]]}
```

| field | | |
|---|---|---|
| `dialect` | required string | Java's simple class name: `DuckDb`, `H2`, `Postgres`, `SQLite`, `Trino`, `Databricks`, `ClickHouse`, `BigQuery`, `Snowflake`, `MariaDb`, `MySql` or `MongoDb`; any other is refused (`unknown dialect '<name>': Rust answers DuckDb, H2, Postgres, SQLite, Trino, Databricks, ClickHouse, BigQuery, Snowflake, MariaDb, MySql, MongoDb`; the engine-text dialects' names among them since 2026-11-30). |
| `server` | null or missing | (since the merge: a string is refused, no dialect is chosen by a server version) the server version a session reported: until 2026-11-10 the dialect was taken `forServer(server)` when given. DuckDB's `forServer` keeps itself and its `serverVersions` is null, so DuckDB ignores it; H2 is taken as H2Modern for a version that starts with neither `2.1` nor `2.2` (§3a); H2Modern, Postgres, SQLite, Trino, Databricks, ClickHouse, BigQuery, Snowflake, MariaDb, MySql and MongoDb keep themselves. |
| `settings` | a list of `[name, value]`, each a string, or missing (the product's) | (since the merge of main at `2a35b99442`, 2026-12-08, the owner's ruling 54) H2's database settings, its connection's data: main's `new H2(List<Setting>)` (L6, 2026-12-03), the H2 the JVM's shim makes for a connection whose settings are not the product's own (`MODE=REGULAR`, `DEFAULT_NULL_ORDERING=LOW`) -- legend-engine's door's `MODE=LEGACY` and `DEFAULT_NULL_ORDERING=HIGH` among them; its facts' `databaseSettings` and its renders read them (`src/h2.rs`, `H2::with_settings`). An empty list is refused in main's words; a malformed one is refused (`a dialect's settings are a list of [name, value], each a string`), and so is a list for any other dialect (`a dialect's spec holds settings for H2 alone (main's new H2(List<Setting>)), not for <Dialect>`). (`style`, the compatibility edge's upstream style -- main's `edge.PureText.<Dialect>`, `src/upstream.rs`, the owner's rulings 48 and 52 -- and the tests' harness style -- main's `compat.HarnessText.DuckDb` and `.Postgres`, legend-engine's H2 text translated by `raw`, `src/raw_sql.rs`: gone 2026-12-08 with main's, the owner's ruling 54; a spec naming one is refused by name below.) |

A field the table does not name is refused (`a dialect's spec holds no field '<field>': its fields are dialect, server,
settings`): the engine-text dialects' `quoteIdentifiers` and `timeZone` among them since 2026-11-30, `engineScanOrder`
since 2026-12-02 (legend-engine's scan order the edge's DuckDB read behind `legend.exec.engineScanOrder`,
`StableScanOrder`: deleted with main's B9, `b014747715`, S446; the owner's ruling 52), and `style`, whatever its value,
since 2026-12-08 (ruling 54).

### `op` and `args`

`op` is one of the ops of §3. `args` is a JSON object (for `facts`, `{}`; its fields are ignored).

**Depth** (stage S step S3, 2026-12-24; until then 4,096 levels, refused past it as an `IllegalArgumentException`,
which main's Java does not give: main holds the tree and answers while its thread's stack lasts). The args object
holds a MIR nested at most **65,536 levels of JSON outside a type's own nesting** (`lite_sql::MAX_DEPTH`) and
**1,048,576 levels in all** (`lite_sql::MAX_JSON_DEPTH`; an object tagged `array`, `map` or `struct` and everything
under it is a type's nesting). A deeper one is refused as **`java.lang.StackOverflowError`** (kind `STACK_OVERFLOW`),
the class main's own Java ends such a tree with, its message `a MIR nests more than <limit> levels of JSON outside
its types` (or `in all`). Both limits are above what main's Java was MEASURED to answer on every shape of the
mutation test's 29 (`docs/rust-port/sql-fuzz/depth-main.tsv`, JDK 25.0.4, a default 2 MB thread, warmed): the
deepest answer of a shape whose rendering recurses is 52,807 levels (struct literals, MongoDb; then 41,095 and
37,895), every such shape overflows main's stack at some dialect below 61,703 levels; array types are answered to
131,079 levels and struct types to the measurement's cap, 393,223, with no overflow seen -- so a type's nesting has a
limit of its own, 2.67 times that cap. Main's deepest answers themselves are frozen and held byte for byte
(`rust/oracles/mir/depth-answers.tsv.zst`, 348 cells: 322 held; NOT held are 8 cells at BigQuery and MongoDb that
need more than 8,000 MiB at main's depth, and 18 cells of a DML statement past the limit that main refuses for another
reason: `rust/oracles/mir/listed-differences.tsv`; the two nests of typed struct and array literals are frozen there
at 1,000 nested, in MirJson's own form, whose text is the square of the nesting, and are held at main's 17,600 and
20,544 through the type table below: `SeamDepthTest`, `seam/tests.rs`). The limit bounds the STACK, not the work: on some shapes a pass's work
grows as the square of the nesting (docs/rust-port/SQL_FUZZ.md, round 4, lists the cells and their cost at the
limit).

A **MIR** is MirJson exactly as `com.legend.executionplan.MirJson` writes it at the seam: a query is
`MirJson.seamQuery(q)`, a DDL statement `MirJson.ddl(d)`, a DML statement `MirJson.seamDml(d)`, a source
`MirJson.seamSource(s)`, a type `MirJson.type(t)`; a tree the seam answers is read back by `MirJson.readSeamQuery`
(`readSeamSource`, `readSeamExpr`). It is read with MirJson's reader rules and refused in its words (`unknown query tag
'x'`, `unknown scalar type 'X'`, ...). The seam's entries write and read one form a plan never holds (the merge of main
at `8d6bc27c5`, 2026-11-30): a tagged value or list (`SqlExpr.Tagged`, `SqlExpr.TaggedList`), which main's MirJson
refuses before a plan is written, crosses as `{"_type": "tagged", "type", "tag", "comparable", "candidates": [{"kind",
"slot", "value"}]}` and `{"_type": "taggedList", "type", "positions", "tags", "comparable", "channels": [{"kind",
"slot", "values"}], "rows" (null where none), "order"}`, so the dialect answers it where main's Java does (its
renderer's refusal by name; a pass carrying it). Every other node is written at the seam as in a plan.

**The type table** (stage S step S4, 2026-12-29). Main's records share a type: a struct literal's type holds its
fields' types and an array literal's its elements' (`SqlTyping.structLitType`, `arrayLitType`), the same objects, so a
nest of n typed literals has n type objects, each holding the one below. MirJson writes a type in place wherever it
is used, so the nest's text is the square of n (25.2 MB at 1,000 struct literals, 7.8 thousand million chars at main's
deepest answer, 17,600), and the swapped product's JVM ended in `OutOfMemoryError` writing it. At the seam a type is
therefore written ONCE:

- the args object carries **`"types": [entry, ...]`** beside the MIR, and a use of a tabled type is
  **`{"_type": "ref", "n": k}`** (k an index into `types`). An entry is a type in MirJson's form whose own tabled
  types are refs to EARLIER entries (k below the entry's index), so the table is read in one pass and holds no cycle.
- only **a type that holds a type that holds types** is tabled (an array of arrays, a struct with a struct field, a
  map of lists, ...); every other type is written in place, as MirJson writes it. A statement with no such type
  crosses in MirJson's own text plus `"types":[]`.
- the writer tables by IDENTITY (the JVM: the record object; Rust: the shared child, `lite_base::identity`), never by
  equality: what the tree shares the text shares, and reading it gives back a tree that shares the same
  (`lite_sql::SqlType`'s children are `Arc`s; a reference read is a clone of the entry, a count).
- **the answer**: a request that carries `types` is answered with **`{"types": [...], "answer": <the op's answer>}`**,
  the answer's own table written the same way (a tree the seam answers -- `passed`, `deliver`, a facts' type --
  refers to it); a request WITHOUT `types` is read and answered as before, every type in place, the answer bare (the
  saved oracles and the fuzz corpus are that form; `ref` without a table is refused as `unknown SQL type tag 'ref'`).
- **depth**: a tabled type nests as deep as its entries do in place: the seam measures the args with each reference
  counted as the entry it names (`lite_sql::table_depth`), reads on a deep stack past this thread's levels, and
  refuses past `MAX_JSON_DEPTH` in all with the depth's own refusal (`a MIR nests more than 1048576 levels of JSON in
  all`, `java.lang.StackOverflowError`), as it would the same type written in place.
- **refusals** (`IllegalArgumentException`): `a type reference to entry <n> of a type table of <len> entries read`
  (a forward or self reference, an index past the table; `<len>` the entries read so far). Nothing else: **the table
  is sized by its ENTRIES and by nothing they stand for.** A type held twice a level is as many records as levels in
  main's heap and two to the levels written in place; main answers it wherever its own Java reads no type through
  (MEASURED: 40 levels at DuckDb, Postgres, Databricks, Snowflake, MariaDb, MySql, MongoDb in milliseconds; 17,600
  levels at MongoDb), so the library reads none through either: the table's reader and its depth count take each
  entry once; `lite_sql::SqlType` is equal by IDENTITY first (Java's `Objects.equals`; `Arc`'s `Eq`), and its hash and its text in
  a key are made once a shared part while a `lite_sql::TypeMemo` is open (`CommonSubexpressions`' pooled tree and
  its memo of selects, the raise sites' lookup). Where main's own Java reads a type through -- a dialect that WRITES
  the type (Trino, ClickHouse, BigQuery: the text is the two to the levels and main ends in its `String`'s
  `OutOfMemoryError`), or `CommonSubexpressions`' `HashMap` of records (SQLite, BigQuery: main's time doubles a
  level) -- the swapped product's answer is main's at every level main was measured to answer
  (docs/rust-port/SQL_FUZZ.md, round 10). **One bound, at main's own end**: a type's NAME (`ansi::cast_type_name`,
  BigQuery's `bq_type`) or its text in a refusal's message (`java::sql_type_text`) is a text of its own, built before
  the writer's cap sees it; longer than the 2,147,483,645 chars a Java `String` holds it is refused in the cap's own
  words (`java.lang.OutOfMemoryError`), where main ends in the same class (MEASURED; listed, error-only). Without it
  the name of a type held twice a level grew past 32 GB with no end. Under one `cast_type_name` a struct's name is
  spelled once a shared type past its 64th struct (`ansi::struct_name`, by the fields' identity): where the name is a
  constant (Snowflake's `OBJECT`) the walk is as long as the table, not two to the levels as main's Java walks it.

The JVM side is `SeamMirJson.typeTable()` (generated: `core_rust/src/main/seam/SeamMirJson.members.java.txt`), opened
by `RustDialect.handed` around each attempt of a hand-off; `RustDialect.asked` adds `types`, reads the answer's table
and hands back `answer`.

A field read as a **string** must be present and a JSON string; a **boolean** present and `true`/`false`; a
**nullable** field may be null or missing. JSON-level refusals are `lite_json`'s (Java's `Json`) words: `missing field
'name'`, `field 'name' is null, not a string` (`an object`, `an array`, `a string`, `a number`, `a boolean`, `null`),
`field 'x' is not an integer: 1.5`, and a parse error's `<what> at line L col C`.

### Refusal order

The spec (its JSON, its `dialect`, its fields), then the op (`unknown dialect op '<op>'`, before `args` is read), then
`args`' JSON (`the args of '<op>' are a JSON object` when it is not an object), then whatever the op itself refuses.

## 3. Ops

Each answer is one JSON value. "string" is a JSON string, `[string]` an array of them.

| op | args | answer (DuckDB) |
|---|---|---|
| `facts` | `{}` | the facts object (below) |
| `query.render` | `{"query": MIR query}` | string: `render(SqlQuery)` |
| `query.renderInline` | `{"query": MIR query}` | string: `renderInline(SqlQuery)` (one line) |
| `query.renderStatement` | `{"query": MIR query}` | STATEMENT: `renderStatement(SqlQuery)` |
| `query.renderAlone` | `{"query": MIR query}` | STATEMENT: `renderAlone(SqlQuery)` (main's at `e1ec68ff6f`; stage R, T4, the owner's ruling 72: ported). Every dialect's but Snowflake's is its `query.renderStatement` (the interface's default, answered here and not by main's Java). Snowflake's §3i: the statement written to go alone, `alone` beside it (§4), where nothing keeps it; else its `query.renderStatement` |
| `ddl.render` | `{"ddl": MIR DDL}` | string: `render(SqlDdl)` |
| `dml.render` | `{"dml": MIR DML}` | string: `render(SqlDml)` (a `createTableAs` -- a host's copy, main's 2026-11-12 -- DuckDB's `CREATE TABLE ["<schema>".]"<table>" AS <query>`, every other dialect's refused by name) |
| `dml.renderStatement` | `{"dml": MIR DML}` | STATEMENT: `renderStatement(SqlDml)` (a `loadCsv` refused: `IllegalStateException`, its placeholders are the runner's) |
| `csvLoad` | `{"load": MIR loadCsv}` | `{"statements": [string], "after": [string], "sites": [RAISE SITE]}` (§4; its statements' one site table, main's at `8d6bc27c5`): `csvLoad(SqlDml.LoadCsv)` (main's A3 of the data delivery design, merged 2026-11-23), the database's reader over the runner's copy, each `?` the copy's path, and the statements that undo what they set on the session. DuckDB's one `INSERT INTO <t> (<columns>) SELECT * FROM read_csv(?, header = true, delim = <d>, quote = <q>, escape = <q>, auto_detect = false, strict_mode = true, nullstr = '', max_line_size = <limit>, buffer_size = <limit>, columns = {'c0': 'VARCHAR', ...})` (the limit the load's megabytes in bytes), `after` none; H2's `SET @legend_csv = ?` then `INSERT INTO <t> (<columns>) SELECT NULLIF(C0, ''), ... FROM (SELECT * FROM CSVREAD(@legend_csv, 'C0<d>C1<d>...C<width>', 'charset=UTF-8 fieldSeparator=<d> fieldDelimiter=<q> escape=<q> preserveWhitespace=true') OFFSET 1 ROW) AS x WHERE <record check>` (a cell in the column past the table's raises), `after` `SET @legend_csv = NULL`, a white-space delimiter or quote refused (`a CSV file whose delimiter or quote is white space: H2's CSVREAD takes none in its options`); MongoDB's refused in its own words; every other dialect refuses it (`a CSV file's load into <table> reached <Dialect>, whose database reads no file of the runner's: refused by name, not split by the platform`). `dml.render` of a load is its statements joined by `;\n` |
| `deliver` | `{"payload": {"source": MIR sourceUrl, "elements": [string], "boundBefore": n, "runValues": boolean}}` | MIR source: `deliver(DataPayload)` (main's JSON pass, 2026-11-11, merged 2026-11-23), the source a statement reads the payload from. DuckDB's (and Postgres', SQLite's, Trino's, ClickHouse's, BigQuery's, Snowflake's, MariaDB's, MySQL's) the payload bound: the `sourceUrl` of `data:application/json,<the elements' array>`, its alias, outputs and form kept, which each such dialect's render splits from one bound `payload` (§4); Databricks' bound while `boundBefore` and the array fit 1,048,576 characters and `runValues` is false, else the statement's own rows; H2's and MongoDB's the statement's own rows (`inlineRows`: a `values` of each element cast to JSON, its place an integer where the source is placed; no element a `subselect` of one typed NULL row under `WHERE FALSE`); Refused: a negative `boundBefore` (`a payload's characters bound before it: <n>`), a source that is no `sourceUrl` (`deliver's payload source is a sourceUrl, not <_type>`) |
| `physicalName` | `{"name": string}` | string |
| `storedName` | `{"name": string, "declaredQuoted": boolean}` | string |
| `insertColumnName` | `{"name": string, "declaredQuoted": boolean}` | string |
| `wireTypeName` | `{"driverTypeName": string \| null}` | string, never null: `WireNames.fold` (`""` for null) |
| `typingWireName` | `{"driverTypeName": string \| null}` | string or null; DuckDB's is `wireTypeName`'s, always a string |
| `deliversOwn` | `{"label": MIR type, "wire": string}` | boolean; DuckDB's is `false` |
| `script` | `{"statements": [string]}` | string: `BEGIN TRANSACTION;\n<s1>;\n<s2>;\nCOMMIT;` (no statements: `BEGIN TRANSACTION;\n;\nCOMMIT;`) |
| `catalogType` | `{"column": Column}` | CatalogType |
| `catalogColumnsQuery` | `{"schema": string, "table": string}` | string: DuckDB's catalog question, each name a string literal |
| `bareNameReaches` | `{"catalogName": string}` | boolean; DuckDB's is `true` |
| `copySelectList` | `{"conversions": [Conversion]}` | string: `*`, or `* REPLACE (<sql> AS "<column>", ...)` |
| `host.openDatabase` | `{"name": string}` | `[string]`: `ATTACH ':memory:' AS "<name>"` |
| `host.useDatabase` | `{"name": string}` | `[string]`: `USE "<name>"` |
| `host.closeDatabase` | `{"name": string}` | `[string]`: `DETACH DATABASE IF EXISTS "<name>"` |
| `host.statements` | `{"operation": HostOperation}` | `[string]`, in order; empty when the operation has nothing to do |
| `duckdb.tables` | `{}` | (DuckDB only) DuckDB's own tables, which the JVM's `com.legend.sql.dialect.DuckDb` still offers by name (`LEXICON`, `CATALOG_TYPES`, `CATALOG_REFUSED`): `{"lexicon": {"quoteChar": string, "reservedWords": [string] (sorted)}, "catalogTypes": {<canonical type>: CatalogType, ...} (Java's order), "catalogRefused": {<canonical type>: <reason>, ...} (Java's order)}` |
| `duckdb.readsStored` | `{"type": MIR column type}` | (DuckDB only) boolean: `readsStored(ColumnType)`, the `StoredReads` pass's question (a plain `OTHER` or `DISTINCT` column is read as text); `readsStored` answers the same for DuckDB |
| `readsStored` | `{"type": MIR column type}` | (every dialect) boolean: Java's protected `AnsiSqlRenderer.readsStored(ColumnType)`, the dialect's override or the base's rule (a plain `OTHER` or `DISTINCT` column read as text): what `new StoredReads(new Postgres()::readsStored)` asks in core's same-package tests. DuckDB's is the base's; Postgres's §3c |
| `tableName` | `{"name": string, "quoting": {"schema": boolean, "table": boolean}}` | (every dialect) string: Java's protected `AnsiSqlRenderer.tableName(name, quoting)`, a stored table's name as a query reads it (`quoting` is `NameQuoting`, its components by name): what `new Postgres().tableName(...)` asks in `TempTableAsTest`. DuckDB's is the base's (a schema-qualified name each part delimited, else `delimited` when declared quoted, `ident` otherwise) |
| `sharedRelationsInPlace` | `{"query": MIR}` | MIR query (every dialect's; the JVM asks DuckDb's): the query with each relation it reads more than once (`WITH __let<n>`, `SqlWith.SHARED_PREFIX`) written back where each read stands, a derived table whose aliases are prefixed `s<n>_` (main's `SharedRelationsInPlace.all()`, `4c3a2cfbe`; `RustDialects.sharedRelationsInPlace`, which testplan's `BodyDriver.planValue` asks for the database judge's side), written as MirJson writes it |
| `passed` | `{"query": MIR query}` | MIR query: `AnsiSqlRenderer.passed(query)` (main's E-4 of 2026-11-12, the cast-and-case census's reader, `PassedTrees`; stage B's replay, 2026-11-30): the query after the dialect's render passes (`ansi::passed`: the expansions first, the dialect's `passes()`, the stored reads last), before its result's labels and its text, as MirJson writes it. The JVM asks it through `RustDialects.passed(dialect, query)`: a shim's dialect by its class's simple name, or a `RustDialect` itself |
| `inlineRows` | `{"payload": ...}` (as `deliver`'s) | MIR source (every dialect's, one answer): Java's `SqlDialect.inlineRows(DataPayload)`, the interface's default no dialect overrides -- the payload's elements as the statement's own rows (`dialect::inline_rows`); H2's, Databricks' and MongoDB's `deliver` call it. The JVM's `RustDialect` and every dialect shadow answer the method here, so main's default method's body is not run on the swapped path (stage S, 2026-12-23, the SQL gate's call 1) |
| `quotedIdentifier` | `{"name": string, "quote": string}` | (every dialect's; the JVM asks DuckDb's) boolean: Java's static `AnsiSqlRenderer.quotedIdentifier(name, quote)` (`ansi::quoted_identifier`); `quote` is one character (a `char` that is half a surrogate pair is not expressible: refused) |
| `inASessionsZone` | `{"expr": MIR expression}` | (every dialect's; the JVM asks DuckDb's) boolean: Java's static `AnsiSqlRenderer.inASessionsZone(e)` at `e1ec68ff6f` (`ansi::in_a_sessions_zone`): whether `e` is typed `TIMESTAMPTZ`. Asked by main's un-shadowed `SnowflakeLoneStatements.keptBy`, which its own test alone runs under the swap (stage R, T4) |
| `snowflake.columnName` | `{"column": MIR column}` | (answered with Snowflake's, whatever the spec) string: Java's protected `Snowflake.columnName(Column)` (a stored column declared bare its physical name, any other as it is spelled); a `column` that is no column refused (`IllegalArgumentException`: `field 'column' is a column`) |
| `snowflake.plainDate`, `snowflake.plainDateTime` | `{"iso": string}` | (answered with Snowflake's, whatever the spec) boolean: Java's statics `Snowflake.plainDate(iso)` and `plainDateTime(iso)` at `e1ec68ff6f` -- whether the text is `dddd-dd-dd`, or `dddd-dd-dd[T ]dd:dd:dd` and nothing or a point and one to nine digits after it (a digit Java's `Character.isDigit` of a UTF-16 unit) |
| `operandsInAQuery` | `{}` | (Postgres and SQLite only) `[string]`: Java's `Postgres.OPERANDS_IN_A_QUERY` / `SQLite.OPERANDS_IN_A_QUERY`, each a `SqlFn` name, in the library's order (`SelectMerge`'s `Queried::By` constant) |
| `ddlSpelling.engineText` | `{"type": MIR column type}` | (every dialect's; the JVM asks DuckDb's) string: Java's static `DdlSpelling.engineText(ColumnType)` (`ddl_spelling::engine_text`), which `setup.Ddl` writes a store's engine-text DDL with; a plain `DISTINCT`, `ARRAY` or `OBJECT` refused, `IllegalStateException`: `no DDL spelling for declared column type <KIND>`. `DdlSpelling.sized` and `scaled` are this op over a sized / scaled type |
| `ddlSpelling.unspelled` | `{"kind": string}` | (every dialect's) string: the message of Java's `DdlSpelling.unspelled(kind)` (the JVM makes the `IllegalStateException` it returns) |
| `h2.settings` | `{"settings": [[name, value], ...]}` | (H2 only) `{"required": [{"name", "value"}], "readBack": string}`: Java's public static `H2.settings(required)` (`h2::database_settings`); an empty list's statement is answered, as Java's method builds it (the record `DatabaseSettings` then refuses it on the JVM, main's own check) |
| `h2.freedByTheEngine` | `{}` | (H2 only) `[string]`: Java's `H2.FREED_BY_THE_ENGINE`, lower case, sorted |
| `duckdb.joinCondition` | `{"kind": string, "on": MIR expression}` | (DuckDB only) `{"kept": true}` where Java's protected `DuckDb.joinCondition(kind, on)` returns `on` itself (the JVM returns its argument, the same object), else `{"kept": false, "on": MIR expression}` |
| `catalogModel.database` | `{"path": string, "schema": string or null, "table": string, "columns": [Column], "convertible": boolean}` | (every dialect's) `{"text", "accessor", "conversions": [Conversion], "excluded": [string]}`: Java's static `CatalogModel.database(path, schema, table, columns, dialect, convertible)` (`catalog_model::database`) -- the Pure `###Relational Database` text, the accessor `#>{db.schema.table}#`, each declared column's conversion (the dialect's template over the column's name, `"`-quoted) and the columns left out; its refusals in Java's order (no columns; a schema or table name the accessor cannot carry; a column named twice by its lower case; the dialect's capability refusal as `column '<name>': ...`; no column left to read). The overlay's shadow of `CatalogModel` asks it (stage S step S4) |
| `catalogModel.several` | `{"path": string, "tables": [{"schema": string or null, "table": string, "columns": [Column], "convertible": boolean}]}` | (every dialect's) `{"text", "tables": [{"accessor", "conversions", "excluded"}]}`: Java's `CatalogModel.database(path, tables, dialect)` (`catalog_model::database_several`); the whole Database's text once (the JVM gives it to each table's record); no table and a table given twice (checked as each table is read) refused |
| `catalogModel.copyConversions` | `{"columns": [Column]}` | (every dialect's) `[Conversion]`: Java's `CatalogModel.copyConversions(columns, dialect)` (`catalog_model::copy_conversions`) |
| `catalogModel.ident` | `{"name": string}` | (every dialect's) string: Java's package-private `CatalogModel.ident(name, dialect)` (`catalog_model::ident`): bare when the name is a plain identifier and the dialect's `bareNameReaches` says so (asked of a plain name only), else quoted with backslash escapes |
| `catalogModel.sqlIdent` | `{"name": string}` | (every dialect's, one answer; the JVM asks DuckDb's) string: Java's package-private `CatalogModel.sqlIdent(name)` (`catalog_model::sql_ident`) |

### `facts`

`SqlDialect`'s answers that take no argument, in this order (DuckDB's shown):

```json
{"relational": true, "inProcess": true,
 "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": false,
 "inMemoryPath": ":memory:", "scriptAbort": "ROLLBACK", "sessionSetup": ["SET TimeZone='UTC'"],
 "keysSnapshot": "TRANSACTION", "resultColumnLimit": null, "verdictSavepoint": null, "fusedStatementBudget": 2147483647}
```

- `inMemoryPath`, `scriptAbort`: string or null; `sessionSetup`: `[string]`. (`serverVersions` went at the merge.)
- `verdictSavepoint` (main's 2026-11-01): null, or `{"set", "rollbackTo", "release"}`, the texts that guard a fused
  verdict statement where the database aborts a transaction on a failing one -- Postgres's `SAVEPOINT legend_verdicts`,
  `ROLLBACK TO SAVEPOINT legend_verdicts`, `RELEASE SAVEPOINT legend_verdicts`; null on every other dialect.
- `fusedStatementBudget` (main's 2026-11-05): the most characters a fused verdict statement may have -- SQLite and
  BigQuery 500,000, ClickHouse 100,000, every other 2,147,483,647 (Java's `Integer.MAX_VALUE`).
- `finestTimestampDigits` (main's #153, `49c17cc978`; since the merge of main at `2a35b99442`, 2026-12-08): the digits
  of a second the database's finest date-time keeps (`SqlDdl.ColumnType.Kind.TIMESTAMP_FINEST`) -- 9 where it has a
  nanosecond type (DuckDB, H2, SQLite, Trino, ClickHouse, Snowflake), 6 for Postgres, Databricks, BigQuery, MariaDB and
  MySQL, 3 for MongoDB, as main's Java states each; a finer value is refused, never cut (S181). The JVM shim's
  `finestTimestampDigits` reads it (`ffi.RustDialect`), as it reads `timestampColumnDigits`.
- `hasErf` (main's at `e1ec68ff6f`, abstract on `SqlDialect`; stage R, the resync, 2027-01-01): whether the database
  writes `erf` itself -- true for ClickHouse, Postgres and Trino, false for every other (main's renderer base). The
  JVM shim's `hasErf` reads it, and main's default `SqlDialect.facts()` composes it for the lowering.
- `landingSessionSetup` (main's at `e1ec68ff6f`; stage R): what a session that writes the rows a table keeps runs
  after `sessionSetup`, read also for every host plan (`planner.HostPlans`) -- Postgres's `SET DateStyle='ISO'` and
  `SET extra_float_digits=3`, none elsewhere. Both are the facts object's last two keys.
- `keysSnapshot`: a `SqlDialect.KeysSnapshot` name (`TRANSACTION`, `REPEATABLE_READ`, `SERIALIZABLE`, `NONE`), or,
  where the dialect refuses it, `{"refused": {"kind": <kind>, "message": <message>}}` (§5's kind and message; the JVM
  throws it when `keysSnapshot()` is called, not when the facts are read).
- `resultColumnLimit`: an integer, null (no limit, or none known: DuckDB's), or `{"refused": ...}` likewise. Null and
  a refusal are different answers.

### 3a. H2 and H2Modern

H2 and H2Modern answer every op above but `duckdb.tables` and `duckdb.readsStored`; where their answer differs from
DuckDB's it is:

| op | H2 | H2Modern |
|---|---|---|
| `facts` | `{"relational": true, "inProcess": true, "dropsStagedTablesWithTheirTransaction": true, "needsStaticPivot": true, "serverVersions": ["2.1", "2.2"], "inMemoryPath": null, "scriptAbort": null, "sessionSetup": ["SET NON_KEYWORDS ANY,ASYMMETRIC,...,YEAR,OVER"] (the engine's non-keywords, main's J22), "keysSnapshot": "REPEATABLE_READ", "resultColumnLimit": 16384}` | H2's, but `"serverVersions": {"refused": {"kind": "DIALECT_CAPABILITY", "message": "H2Modern: a plan is written for H2's servers [2.1, 2.2], and H2Modern is chosen for any other at run time"}}` |
| `forServer` | `"H2"` for a version that starts with `2.1` or `2.2` (Java's `startsWith`: `2.10` does), `"H2Modern"` for any other (the empty one too) | `"H2Modern"` |
| the renders | H2's: every alias and derived label quoted, a physical name as its DDL spelled it, a placeholder cast to its type (`TIMESTAMP(9)` for a date-time), one of a declared kind to its kind's fixed type (main's P4: a Float `FLOAT`, a Decimal and a Number `DECFLOAT`, a Date and a DateTime `TIMESTAMP(9)` bound as its text), the H2 family's passes (`PARITY.md`) | H2's, and typed-JSON navigation: `(x)."key"`, `(x)[i+1]`, `JSON_OBJECT(...)` for a struct, `CARDINALITY(x)` for a list's length |
| `physicalName` | the name as written when pre-quoted (`"x"`), else bare when it is `[A-Za-z_][A-Za-z0-9_$]*` and not reserved (the engine's H2 words and `right`), else double-quoted | H2's |
| `storedName` | delimited when declared quoted, else `physicalName`'s | H2's |
| `insertColumnName` | delimited when declared quoted, else bare unless needed (`[A-Za-z_][A-Za-z0-9_]*`, not reserved; no `$`) | H2's |
| `wireTypeName`, `typingWireName`, `deliversOwn`, `script` | the interface's defaults: `WireNames.fold`, the same name, `false`, the statements joined by `;\n` with a `;` last (`;` for none) | H2's |
| `failingStatement` | the index of the first statement whose stripped text starts the stripped quote after `SQL statement: ` in the message (an empty statement starts every quote), or null when the message has no such marker or no statement starts it | H2's |
| `catalogType`, `catalogColumnsQuery`, `bareNameReaches`, a converting `copySelectList` | the interface's refusals, naming `H2` (`copySelectList` of no conversion: `"*"`) | the same, naming `H2Modern` |
| `host.*` | refused: `a project's own database on H2 is not built: only DuckDB makes one so far (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5)`; `host.statements`: `a host's <Operation> on H2 is not built (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md D5)` | the same, naming `H2Modern` |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not H2's` | the same, naming `H2Modern` |

The refusals H2's Java words with the literal "H2" keep it on H2Modern: `a TYPEOF compared with <TYPE>'s name reached
H2`, `plan parameter '<name>' has no type and is not typed by its value, and H2 types a parameter when it prepares the
statement: not bound on H2`, `origin-less column reference reached the case-sensitive H2 renderer: <ref> — ...`.

### 3b. The engine-text dialects (deleted 2026-11-30)

`EngineStyleH2`, `EngineStyleDB2` and `EngineStyleComposite` -- legend-engine's own SQL text, never executed, with
`fromEngineText` and the five `engine.*` ops (Java's `EngineTextDialect`) -- went 2026-11-30 with stage B's replay of
main at `8d6bc27c5` (the owner's ruling 48: main's A2 deleted the Java printers), with `src/engine_style.rs`, the JDK
time-zone rules only they read (`src/java_time.rs`) and their seam tests. A spec naming one is refused as an unknown
dialect, an op of theirs as an unknown op.

### 3c. Postgres

PostgreSQL 16+ (`Postgres.java`; `src/postgres.rs`). Postgres answers every op of §3 but
`duckdb.*` and `engine.*`; where its answer differs from DuckDB's it is:

| op | Postgres |
|---|---|
| `facts` | `{"relational": true, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": "ROLLBACK", "sessionSetup": ["SET TimeZone='UTC'"], "keysSnapshot": "REPEATABLE_READ", "resultColumnLimit": 1664}` |
| `forServer` | `"Postgres"` whatever the version |
| the renders | Postgres's (`PARITY.md`): every name the query writes delimited (an alias, a derived label), a store's bare name folded to lower case, an alias-less projection labelled from its declared output; lists as native arrays (a nested list, a struct or a map element held as jsonb), structs and Variants as jsonb, maps as a `JSONB[]` of `{"key", "value"}`; error() a TIMESTAMPTZ cast of the sentinel-wrapped message; a placeholder bound bare, a declared Date's and DateTime's cast to a `TIMESTAMP` of six digits, bound as its text, a finer value refused by the statement's own raise (main's P4, S181); a date-time literal of a finer digit refused (S181); Postgres's passes (the portable carrier strategies with FULL OUTER native, the star exclusion spelled out, whole-partition ordered sets correlated, the substring clamp, string counts as INTEGER, the Float aggregates as DOUBLE, QUALIFY by outputs, constant keys typed, the root's numeric types stated) |
| `physicalName` | the name as written when pre-quoted (`"x"`, its interior a valid quoted body), else folded to lower case: bare when `[a-z_][a-z0-9_]*` and not one of Postgres's reserved words, else delimited |
| `storedName` | delimited when declared quoted, else `physicalName`'s |
| `insertColumnName` | delimited when declared quoted, else `physicalName`'s |
| `wireTypeName`, `typingWireName`, `failingStatement`, `catalogColumnsQuery`, a converting `copySelectList` | the interface's defaults, the refusals naming `Postgres` |
| `deliversOwn` | `true` for a map label at the wire `ARRAY` (a map is carried as its entries' jsonb[]), else `false` |
| `script` | DuckDB's: `BEGIN TRANSACTION;\n<s1>;\n<s2>;\nCOMMIT;` |
| `catalogType` | Postgres's own catalog (`pg_catalog`'s type names, upper-cased; `CATALOG_RULES`, database `Postgres`): a number, a text, a date or a timestamp as itself (`int4` `INTEGER`, `bool` `BIT`, `text` `VARCHAR(4096)`, ...), `timestamptz` `COPY_CONVERTED` to `TIMESTAMP` (`CAST(timezone('UTC', %s) AS TIMESTAMP)`), json and jsonb `SEMISTRUCTURED`, `bytea` `LEFT_OUT`, every other built-in type and the kinds `ARRAY`, `ENUM`, `COMPOSITE`, `RANGE`, `USER-DEFINED` `OTHER`; a `numeric` with precision and scale `DECIMAL(p,s)`, without them `DOUBLE`; any other refused (`a column of Postgres type '<dataType>' cannot be declared in a Pure Database (<why>)`) |
| `bareNameReaches` | `true` when the catalog name is its own lower-case fold |
| `host.openDatabase`, `host.useDatabase`, `host.closeDatabase` | refused: `a project's own database on Postgres is not built: only DuckDB makes one so far (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5)` |
| `host.statements` | every operation refused by name (main's `Postgres.hostOperations`, `HostOperations.Refused("Postgres")`, since the final audit of 2026-11-12 deleted `PostgresHostOperations` with the `query` source): `a host's <Operation> on Postgres is not built (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md D5)`; `host.transaction` null |
| `readsStored` | `true` for a plain `JSON` (read `CAST(x AS JSONB)`), `ARRAY` or `OBJECT` (read `to_jsonb(x)`), `OTHER` or `DISTINCT` (read as text); `false` for every other type |
| `tableName` | each part (a schema before the first `.`, at a place past the first character) a `storedName` by its `quoting` part: `legend_stage_rowsA` is `legend_stage_rowsa` |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not Postgres's` |

Postgres's public statics (`LEXICON`, `CAPS`, `CATALOG_TYPES`, `CATALOG_RULES`) are read by no Java code outside
`Postgres.java` (main and test sources), so no op offers them; the two protected methods core's same-package tests ask
of a Postgres object are `readsStored` and `tableName` above.

### 3d. SQLite

SQLite 3.47 through the xerial driver (`SQLite.java`, `SqliteRegex.java`, `SqliteDigests.java`; `src/sqlite.rs`,
`src/sqlite/`). SQLite answers every op of §3 but `duckdb.*`; where its answer differs from DuckDB's it
is:

| op | SQLite |
|---|---|
| `facts` | `{"relational": true, "inProcess": true, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": ["PRAGMA case_sensitive_like = ON"], "keysSnapshot": "TRANSACTION", "resultColumnLimit": 2000}` |
| `forServer` | `"SQLite"` whatever the version |
| the renders | SQLite's (`PARITY.md`): every value as its storage class holds it (a boolean 1 or 0, a date and a date-time their ISO text, a decimal a REAL and a root decimal its text at its scale, a big integer raised past 64 bits), lists, structs, maps and Variants as JSON text, each list operation a correlated subquery over `json_each`, a fold a correlated `WITH RECURSIVE`, an explosion a marker over `json_each` positions, a lateral subquery as JSON rows, a literal regular expression as its automaton's walk, the digests in SQL, a large repeated operand bound once (`__b<n>`) and a large repeated subexpression written once (`__cse<n>`); a declared date or date-time placeholder cast to `TEXT`, bound as its text (main's P4); SQLite's passes (the portable carrier strategies with FULL OUTER native, the star exclusion spelled out, the substring clamp, whole-partition ordered sets correlated, the three explosion-marker passes, QUALIFY by outputs, constant keys typed, common subexpressions) |
| `ddl.render` | a schema's table one delimited name (`"S.Trades"`), its columns by storage class (`INTEGER`, `REAL`, `TEXT`, a binary `BLOB`), the keys joined by `,`; a schema's creation and drop `SELECT 1;` |
| `dml.render`, `dml.renderStatement` | the base's spellings, a schema's table named as the DDL names it; the store writes (`InsertSelect`, `Update`, `DeleteWhere`, `Merge`) refused naming SQLite; a temporary table from a query in the standard spelling, its query a root |
| `physicalName`, `storedName`, `insertColumnName` | the base's identifier rule over SQLite's reserved words (`key`, `order`, ... delimited) |
| `wireTypeName` | `WireNames.fold` of the driver's name, `FLOAT` read as `DOUBLE` and `NUMERIC` (a NULL first value's) as `NULL`; `typingWireName` the same |
| `deliversOwn` | `true` at the wire `NULL`; at `INTEGER` for a BOOLEAN or HUGEINT label; at `VARCHAR` for a DATE, TIMESTAMP, TIMESTAMPTZ, JSON, list, struct, map or decimal label; else `false` |
| `script`, `scriptAbort`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `SQLite` |
| `readsStored` | the base's: a plain `OTHER` or `DISTINCT` read as text |
| `tableName` | a name with a schema (a `.` past its first character) one delimited name, whatever the quoting; else the base's |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not SQLite's` |

SQLite's public statics (`LEXICON`, `CAPS`) are read by no Java code outside `SQLite.java` (main and test sources), and
no test calls a method of a SQLite object that is no `SqlDialect` method: the core tests that make one
(`TempTableAsTest`, `SchemaDdlTextTest`, `TranslateTest`, `StoreWritesTest`, `CatalogGridTest`, `HostOperationsTest`,
`WireTypeNamesTest`) ask it `render` (of a query, a DDL and a DML statement), `renderInline`, `hostOperations` and
`typingWireName` alone, and assert refusals naming its simple class name (`SQLite`), so no op beyond §3 is needed.

### 3e. Trino

Trino 483 through its JDBC driver, its memory connector (`Trino.java`, with the passes `PivotAsGroupBy.java` and
`AsOfAsPick.java`; `src/trino.rs`, `src/trino/`, `src/shared_passes.rs`). Trino answers every op of §3 but `duckdb.*`; where its answer differs from DuckDB's it is:

| op | Trino |
|---|---|
| `facts` | `{"relational": true, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": ["SET TIME ZONE 'UTC'"], "keysSnapshot": "NONE", "resultColumnLimit": null}` |
| `forServer` | `"Trino"` whatever the version |
| the renders | Trino's (`PARITY.md`): every identifier double-quoted (a valid double-quoted declaration as it is), every cast to a date-time a `TIMESTAMP(9)` (a microsecond's arithmetic, a difference and a time bucket exact from its nine digits), every integer literal a BIGINT (`BIGINT '1'`), a big integer `DECIMAL '<digits>'`, a decimal past 38 digits `DOUBLE '<digits>'`, a timestamp's `T` a space, `OFFSET` before `LIMIT`; lists as typed `ARRAY(T)` with lambdas (an index lambda over `zip_with` and the positions), structs as typed `ROW`s (a root ROW column cast to JSON), maps as `MAP`, Variants as `JSON`; an explosion one `UNNEST` in FROM (a bare marker's `WITH ORDINALITY`), a list's moments, median and mode as its rows reduced (a correlated subquery), a quantile and a mode from the group's values sorted, banker's ROUND unrolled, the raise `fail(...)` cast to its slot, a NULL or raise in a declared slot cast to it; Trino's passes (the carrier strategies standing aside, a static pivot as a grouped CASE aggregation, an as-of join as a window pick, the star exclusion spelled out, the three explosion-marker passes, the checked defects as lists, the substring clamp, AVG as DOUBLE, QUALIFY by outputs, constant keys typed, the root's numeric types stated) |
| `ddl.render` | the base's statements with every name quoted, a nullable column saying nothing (an explicit `NULL` is a syntax error), Trino's types (`TIMESTAMP(6)`, `TIMESTAMP(9)`, `TIME(6)`, `BOOLEAN` for a BIT, `DOUBLE` for a FLOAT) |
| `dml.render`, `dml.renderStatement` | the base's spellings, every name quoted, a cell's integer a BIGINT; the store writes (`InsertSelect`, `Update`, `DeleteWhere`, `Merge`) and a temporary table from a query refused naming Trino |
| `physicalName`, `storedName`, `insertColumnName` | every name delimited (`"x"`, a quote doubled), a valid double-quoted declaration (`"date"`) as it is |
| `deliversOwn` | `true` for a struct label at the wire `JSON` (a ROW column is delivered as its JSON text), else `false` |
| `wireTypeName`, `typingWireName`, `script`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `Trino` |
| `readsStored` | the base's: a plain `OTHER` or `DISTINCT` read as text |
| `tableName` | the base's: a schema-qualified name each part delimited, else delimited (Trino's `ident` quotes every name) |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not Trino's` |

### 3f. Databricks

A Databricks SQL warehouse through its JDBC driver (`Databricks.java`; `src/databricks.rs`, `src/databricks/`).
Databricks answers every op of §3 but `duckdb.*`; where its answer differs from DuckDB's it is:

| op | Databricks |
|---|---|
| `facts` | `{"relational": true, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": ["SET TIME ZONE 'UTC'", "SET ANSI_MODE = true"], "keysSnapshot": "NONE", "resultColumnLimit": null}` |
| `forServer` | `"Databricks"` whatever the version |
| the renders | Databricks' (`PARITY.md`): every identifier in backticks (a double-quoted declaration its inner name), a string literal's backslash and quote escaped by a backslash, every integer literal a BIGINT (`1L`); lists as typed `ARRAY<T>` with lambdas (an index parameter read 1-based from Spark's 0-based one), structs as `named_struct`, maps as `MAP`, Variants as `VARIANT`; native QUALIFY, PIVOT (a value's column `v__\|__agg`) and `SELECT * EXCEPT`; an as-of join's select a LEFT JOIN picked by its QUALIFY, several unnests side by side one `inline(arrays_zip(...))`, a VALUES unparenthesized (a column of NULLs alone typed), a quantified comparison its truth table, a list's moments DuckDB's own update, an ordered list a sorted `collect_list`, the raise `raise_error(...)` cast to its slot; Databricks' passes (the carrier strategies standing aside, the pivot's arguments unqualified, the checked defects as lists, the substring clamp, AVG as DOUBLE, constant keys typed, the root's numeric types stated) |
| `ddl.render` | the base's statements with every name in backticks, a nullable column saying nothing, Spark's types (`STRING` for an unbounded VARCHAR, `BOOLEAN` for a BIT; a TIME or a nanosecond timestamp refused) |
| `dml.render`, `dml.renderStatement` | the base's spellings, every name in backticks, a cell's integer a BIGINT; the store writes and a temporary table from a query refused naming Databricks |
| `physicalName`, `storedName`, `insertColumnName` | every name in backticks (a backtick doubled); a valid double-quoted declaration its inner name, its doubled quotes single |
| `wireTypeName`, `typingWireName`, `deliversOwn`, `script`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `Databricks` |
| `readsStored` | the base's: a plain `OTHER` or `DISTINCT` read as text |
| `tableName` | the base's: a schema-qualified name each part in backticks, else in backticks |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not Databricks's` |

Trino's and Databricks' public statics (`LEXICON`, `CAPS`) are read by no Java code outside their classes (main and test
sources), and no test calls a method of a Trino or Databricks object that is no `SqlDialect` method: the core tests that
make one (`TranslateTest`, `StoreWritesTest`, `CatalogGridTest`, `TempTableAsTest`, `WireTypeNamesTest`, and
`SeedSpellingTest` for Databricks) ask it `render` (of a query, a DDL and a DML statement) and `typingWireName`, as a
`SqlDialect`; `Databases` constructs each with `new Trino()` and `new Databricks()`. So no op beyond §3 is needed.

### 3g. ClickHouse

ClickHouse 25.8, its Memory engine, over HTTP (`ClickHouse.java`, with `OuterJoinResidualsAsMatches.java`;
`src/clickhouse.rs`, `src/clickhouse/`). ClickHouse answers every op of §3 but `duckdb.*`; where its
answer differs from DuckDB's it is:

| op | ClickHouse |
|---|---|
| `facts` | `{"relational": true, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": [], "keysSnapshot": "NONE", "resultColumnLimit": null}` |
| `forServer` | `"ClickHouse"` whatever the version |
| the renders | ClickHouse's (`PARITY.md`): every root statement closing with its SETTINGS clause (`join_use_nulls = 1`, `union_default_mode = 'DISTINCT'`, `cast_keep_nullable = 1`, `session_timezone = 'UTC'`, `query_plan_merge_expressions = 0`, `query_plan_filter_push_down = 0`, `optimize_functions_to_subcolumns = 0`, `query_plan_use_new_logical_join_step = 0` and the correlated subqueries' setting, on exactly where the statement holds a correlated subquery whose filter is null-rejecting); every identifier double-quoted, a quote and a backslash inside it escaped by a backslash (a valid double-quoted declaration its inner name, so spelled), each raise numbered by its own `rand(n)`, a computed GROUP BY key its select names written by that name, a string literal's backslash, quote and NUL escaped by a backslash, an integer literal `toInt64(n)`, a Float or Decimal literal an exact `Decimal(p, s)`, a date `toDate32(...)` and a date-time `toDateTime64(..., 6, 'UTC')`, or `9` where a digit past the microsecond is nonzero (a year outside 1900 to 2299 refused), a declared Date's or DateTime's placeholder read in range or raised, every cast to a `Nullable(T)`; a table of the database's own `ENGINE = MergeTree ORDER BY` its key (or `tuple()`), a session's temporary table from a query `CREATE TEMPORARY TABLE ... ENGINE = Memory AS`, its drop `DROP TEMPORARY TABLE IF EXISTS`; lists as `Array(T)` with lambdas, never NULL (the empty collection the empty array), structs as `Tuple`s (a struct field its `Variant`), maps as `Map`, Variants as their JSON text; a lateral explosion an `ARRAY JOIN` (its columns named after a star), several unnests one zipped ARRAY JOIN, an as-of join's lone inequality keyed by its operands' hashes, an outer join reading one side re-keyed, a lateral filter a join, a null-safe join key `isNotDistinctFrom`, a correlated IN as its three-valued EXISTS, a quantified comparison answered over no rows first, a VALUES the `values` table function; ClickHouse's passes (the carrier strategies standing aside, a static pivot as a grouped CASE aggregation, an outer join's residual as its matches, the explosion markers, the checked defects as lists, the substring clamp, AVG as DOUBLE, constant keys typed, the root's numeric types stated) |
| `ddl.render` | the base's statements with every name quoted, ClickHouse's types (`Bool` for a BIT, `DateTime64(9)` for a nanosecond timestamp; a TIME refused) |
| `dml.render`, `dml.renderStatement` | the base's spellings, every name quoted, a cell's integer `toInt64(n)`; the store writes and a temporary table from a query refused naming ClickHouse |
| `physicalName`, `storedName`, `insertColumnName` | every name double-quoted (a quote doubled), a valid double-quoted declaration as it is |
| `wireTypeName`, `typingWireName` | ClickHouse's names, the `Nullable(...)` wrappers (Java's `trim` around each) dropped: `Int64`/`UInt32` `BIGINT`, `Int32`/`Int16`/`Int8`/`UInt16`/`UInt8` `INTEGER`, `Int128`/`UInt64` `HUGEINT`, `Float64` `DOUBLE`, `Float32` `FLOAT`, `Date32`/`Date` `DATE`, `DateTime...` `TIMESTAMP`, `Decimal...` `DECIMAL`, `Tuple(...)` `STRUCT`, `Nothing` `NULL`, any other its own name, each through `WireNames.fold`; null the empty string |
| `deliversOwn` | `true` for a JSON label at the wire `VARCHAR` (a Variant is its JSON text), else `false` |
| `script`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `ClickHouse` |
| `readsStored` | the base's: a plain `OTHER` or `DISTINCT` read as text |
| `tableName` | the base's: a schema-qualified name each part double-quoted, else double-quoted |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not ClickHouse's` |

### 3h. BigQuery

Google BigQuery (GoogleSQL) through Google's JDBC driver (`BigQuery.java`, with `FoldsAsRecursiveCtes.java`;
`src/bigquery.rs`, `src/bigquery/`). BigQuery answers every op of §3 but `duckdb.*`; where its answer
differs from DuckDB's it is:

| op | BigQuery |
|---|---|
| `facts` | `{"relational": true, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": [], "keysSnapshot": "NONE", "resultColumnLimit": 10000}` |
| `forServer` | `"BigQuery"` whatever the version |
| the renders | BigQuery's (`PARITY.md`): every identifier in backticks (a backtick and a backslash escaped by a backslash; a double-quoted declaration its inner name), a string literal's quote, backslash, control characters and `?` escaped (`\'`, `\\`, `\xHH`, `\x3f`), a Float or Decimal literal `BIGNUMERIC '...'`, a date-time `DATETIME '...'` (a literal of a finer digit than six refused, S181), `UNION DISTINCT`, a union's ordered or limited branch parenthesized, an OFFSET without a LIMIT the largest one, a FROM-less select with a filter over one row; lists as `ARRAY<T>`, lambda-less (each list operation a correlated subquery over `UNNEST(xs) AS e WITH OFFSET AS o`), structs as `STRUCT`, maps as `ARRAY<STRUCT<key, value>>`, Variants as `JSON`; an explosion over its marker's positions (`UNNEST(GENERATE_ARRAY(...))`), any other lateral derived table an unnested array of structs, a VALUES an unnested typed array of structs, a MODE counted in a select over its source, a quantified comparison counted in three-valued logic, the grouped quantiles over the sorted values, a Float's text DuckDB's (`floatText`); BigQuery's passes (the carrier strategies, a closed fold as a top-level recursive expression, the substring clamp, the three explosion-marker passes, AVG as DOUBLE, constant keys typed, the common subexpressions written once), a Float's text and print forms bound once |
| `ddl.render` | GoogleSQL's: `CREATE [TEMP ]TABLE <name> (<column> <type>[ NOT NULL], ..., PRIMARY KEY (<keys>) NOT ENFORCED);`, `DROP TABLE IF EXISTS ...;`, `CREATE SCHEMA IF NOT EXISTS ...;`, `DROP SCHEMA IF EXISTS ... CASCADE;`; its types (`INT64`, `FLOAT64`, `BOOL`, `DATETIME`, `STRING`, `NUMERIC(p, s)` or `BIGNUMERIC(p, s)`; a nanosecond timestamp, `OTHER`, `DISTINCT`, `ARRAY` and `OBJECT` refused) |
| `dml.render`, `dml.renderStatement` | the base's spellings, every name in backticks, a `DeleteAll` with `WHERE TRUE`; the store writes and a temporary table from a query refused naming BigQuery |
| `physicalName`, `storedName`, `insertColumnName` | every name in backticks, a backtick and a backslash escaped by a backslash; a valid double-quoted declaration its inner name |
| `wireTypeName`, `typingWireName` | `INT64` `BIGINT`, `FLOAT64` `DOUBLE`, `DATETIME` `TIMESTAMP`, any other its own name, each through `WireNames.fold`; null the empty string |
| `deliversOwn` | `true` for a map label at the wire `ARRAY`, and at the wire `BIGNUMERIC` for a HUGEINT, a DOUBLE or a DECIMAL of at most 38 digits each side of the point; else `false` |
| `script`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `BigQuery` |
| `readsStored` | the base's: a plain `OTHER` or `DISTINCT` read as text |
| `tableName` | the base's: a schema-qualified name each part in backticks, else in backticks |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not BigQuery's` |

ClickHouse's and BigQuery's public statics (`LEXICON`, `CAPS`; ClickHouse's package-private `SETTINGS`, `CORRELATED`,
`UNCORRELATED`; BigQuery's package-private static `onlyGroup`) are read by no Java code outside their classes (main and
test sources, grepped), and no test calls a method of either object that is no `SqlDialect` method: the core tests that
make one (`ClickHouseDialectTest`, `BigQueryDialectTest`, `TranslateTest`, `StoreWritesTest`, `CatalogGridTest`,
`TempTableAsTest`, `WireTypeNamesTest`, `HostOperationsTest` for ClickHouse, `SeedSpellingTest` for BigQuery) ask it
`render` (of a query, a DDL and a DML statement), `typingWireName` and `hostOperations`, as a `SqlDialect`;
`Databases` constructs each with `new ClickHouse()` and `new BigQuery()`. So no op beyond §3 is needed.

### 3i. Snowflake

Snowflake through its JDBC driver (`Snowflake.java`, its own nested `PivotAsGroupBy` among its passes;
`src/snowflake.rs`, `src/snowflake/`). Snowflake answers every op of §3 but `duckdb.*`; where its answer
differs from DuckDB's it is:

| op | Snowflake |
|---|---|
| `facts` | `{"relational": true, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": ["ALTER SESSION SET TIMEZONE = 'UTC', WEEK_START = 1, WEEK_OF_YEAR_POLICY = 1, TIMESTAMP_TYPE_MAPPING = 'TIMESTAMP_NTZ', QUOTED_IDENTIFIERS_IGNORE_CASE = FALSE, MULTI_STATEMENT_COUNT = 0, JSON_INDENT = 0, STRICT_JSON_OUTPUT = TRUE"], "keysSnapshot": "NONE", "resultColumnLimit": null}` |
| `forServer` | `"Snowflake"` whatever the version |
| the renders | Snowflake's (`PARITY.md`): every identifier and CTE name double-quoted (a valid double-quoted declaration as it is), a string literal's backslash escaped and its quote doubled (a NUL as `chr(0)`), a decimal or Float literal whose trailing zeros carry its scale spelled with its type (`CAST(1.0 AS NUMBER(2,1))`), NaN and the infinities as FLOAT text, a date-time literal's every digit (Snowflake keeps nine), `LIMIT NULL OFFSET n`; lists as semi-structured `ARRAY`s of VARIANT elements, each cast to its type where it is read, structs and maps as `OBJECT`s, Variants as `VARIANT`; lambdas of one parameter (an index lambda over the positions, a captured name carried through a REDUCE's OBJECT state, any other read of an enclosing lambda's name refused); an explosion a `FLATTEN` over its marker's positions read at its `INDEX` (`CROSS JOIN LATERAL FLATTEN(...)`, `OUTER => TRUE` for a LEFT one), an as-of join's inequality its `MATCH_CONDITION`, a VALUES of constants only (else a UNION ALL of selects), error() a sentinel-wrapped message cast to its slot's type, a Float's text, literal spelling and print form from its shortest digits computed in SQL, Jaro-Winkler as three REDUCEs; Snowflake's passes (the carrier strategies standing aside, its own static pivot as a grouped CASE aggregation, the checked defects as lists, the substring clamp, the three explosion-marker passes, constant keys typed, the root's numeric types stated) |
| `ddl.render` | the base's statements with every name quoted, Snowflake's types (`BOOLEAN` for a BIT, `TIMESTAMP_NTZ` and `TIMESTAMP_NTZ(9)`, `VARIANT` for JSON, `ARRAY`, `OBJECT`; `OTHER` and `DISTINCT` refused) |
| `query.renderAlone` | Java's `Snowflake.renderAlone` (`src/snowflake/lone.rs`, `src/statement_forms.rs`, `ansi::alone`): the query after the passes and its labels is asked what keeps it (`SnowflakeLoneStatements.keptBy`: a form outside `FORMS`, a document answered, a value handed to it, a table a function makes or written in it, a name a session may read in capitals or two it may read as one, an instant, a date or date-time text with no plain form, a comparison of no known type or of a text beside a date). Nothing: the statement in a text ANY SESSION reads (`anySession()`) with `"alone": {"TIMEZONE": "UTC"}` -- a date `TO_DATE('<iso>', 'YYYY-MM-DD')`, a date-time `TO_TIMESTAMP_NTZ('<date> <time to nine digits>', 'YYYY-MM-DD HH24:MI:SS[.FF9]')`, a time `TO_TIME(...)`, today `CAST(SYSDATE() AS DATE)`, now `SYSDATE()`, a date-time of parts `TIMESTAMP_NTZ_FROM_PARTS`, a week's first day `CAST(DATEADD(DAY, 1 - DAYOFWEEKISO(x), x) AS DATE)`, a date to text `TO_CHAR(x, 'YYYY-MM-DD')` (a cast and a `%s`). Anything: its `query.renderStatement`, no `alone`. `query.render`, `query.renderInline` and `query.renderStatement` never write the lone forms. NOT PORTED with it: the other half of main's mode, a deployed view's kept text (`keptText()`, `renderNamed`: areas `deployed-views` and `named-rendering`, rulings 71 and 72) |
| `dml.render`, `dml.renderStatement` | the base's spellings, every name quoted; the store writes and a temporary table from a query refused naming Snowflake |
| `physicalName`, `storedName`, `insertColumnName` | every name double-quoted (a quote doubled), a valid double-quoted declaration as it is |
| `wireTypeName`, `typingWireName` | the driver's `NUMBER` (trimmed, in any case) `"DECIMAL"` at the wire and null for typing (its scale, not its name, says integer or decimal); any other name through `WireNames.fold`, the same for both; null the empty string |
| `deliversOwn` | `true` for a BIGINT or INTEGER label at a wire `DECIMAL(...,0)`, and for a struct or map label at the wire `OBJECT`; else `false` |
| `script`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `Snowflake` |
| `readsStored` | the base's: a plain `OTHER` or `DISTINCT` read as text |
| `tableName` | the base's: a schema-qualified name each part double-quoted, else double-quoted |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not Snowflake's` |

Snowflake's public statics (`LEXICON`, `CAPS`) and its package-private nested `PivotAsGroupBy` are read by no Java code
outside its class (main and test sources, grepped), and no test calls a method of a Snowflake object that is no
`SqlDialect` method: the core tests that make one (`SnowflakeDialectTest`, `TranslateTest`, `StoreWritesTest`,
`CatalogGridTest`, `TempTableAsTest`, `WireTypeNamesTest`, `HostOperationsTest`) ask it `render` (of a query, a DDL and a
DML statement), `wireTypeName`, `typingWireName` and `hostOperations`, as a `SqlDialect`; `Databases` constructs it with
`new Snowflake()`. So no op beyond §3 is needed. Its one counter that outlives a render, `fresh`, is started over by
each outermost query render (the user's ruling, 2026-11-03), which a dialect made per call reproduces; a DML render does
not start it over in Java (§6).

### 3j. MariaDb

MariaDB through MariaDB Connector/J (`MariaDb.java`, with `WindowAggregatesAsCorrelated.java`; `src/mariadb.rs`,
`src/mariadb/`). MariaDb answers every op of §3 but `duckdb.*`; where its answer differs from DuckDB's
it is:

| op | MariaDb |
|---|---|
| `facts` | `{"relational": true, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": true, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": ["SET SESSION optimizer_switch = 'condition_pushdown_for_derived=off'", "SET SESSION sql_mode = 'ANSI_QUOTES,PIPES_AS_CONCAT,NO_BACKSLASH_ESCAPES,STRICT_ALL_TABLES,NO_ENGINE_SUBSTITUTION'", "SET SESSION time_zone = '+00:00'", "SET NAMES utf8mb4 COLLATE utf8mb4_bin", "SET SESSION group_concat_max_len = 1073741824", "SET SESSION max_recursive_iterations = 100000000", "SET SESSION div_precision_increment = 30"], "keysSnapshot": "REPEATABLE_READ", "resultColumnLimit": 4096}` |
| `forServer` | `"MariaDb"` whatever the version |
| the renders | MariaDB's (`PARITY.md`): every identifier double-quoted under the session's ANSI_QUOTES (a valid double-quoted declaration as it is), a quote doubled in a string literal (a text with an odd run of backslashes before a quote spelled around `CHAR(92 USING utf8mb4)`), a date-time `CAST('...' AS DATETIME(6))`, a Float literal a DOUBLE by its exponent (`1.5E0`; NaN and the infinities refused), NULLs placed by a key of their own (`(x IS NULL), x`), a union's ordered or limited branch parenthesized, an ordered derived table and an OFFSET given the largest LIMIT, a VALUES a union of one-row selects; lists, structs, maps and Variants as JSON text, each list operation a correlated subquery over `JSON_TABLE`, a fold, a list reduction, an edit distance and a Jaro-Winkler similarity a recursive CTE over values that read no row (one that reads a row refused), an explosion over its marker's positions (`JSON_TABLE(... FOR ORDINALITY)`), any other lateral derived table its rows as JSON read back by `JSON_TABLE`, a MODE counted in a select over its source, a root select's values delivered as its labels say, error() kept in `@legend_raise` and failed by a two-row subquery, printf through SFORMAT, a Float's text DuckDB's; MariaDB's passes (the carrier strategies, star exclusions spelled out, the substring clamp, the three explosion-marker passes, QUALIFY as a wrapping subselect, a windowed GROUP_CONCAT as a correlated subquery, constant keys typed), a Float's literal spelling its own and its print form expanded |
| `ddl.render` | the base's statements with every name quoted, MariaDB's types (`INT`, `BOOLEAN` for a BIT, `DOUBLE`, `DATETIME(6)`, `TIME(6)`, `LONGTEXT` for JSON, VARCHAR, OTHER, DISTINCT, ARRAY and OBJECT, `VARCHAR(n)` or `LONGBLOB` for a binary, `DECIMAL(p,s)`; a nanosecond date-time refused) |
| `dml.render`, `dml.renderStatement` | the base's spellings, every name quoted; the store writes and a temporary table from a query refused naming MariaDb |
| `physicalName`, `storedName`, `insertColumnName` | every name double-quoted (a quote doubled), a valid double-quoted declaration as it is |
| `wireTypeName`, `typingWireName` | `LONGTEXT`, `MEDIUMTEXT`, `TEXT`, `TINYTEXT`, `CHAR` and `UUID` `VARCHAR`, `DATETIME` `TIMESTAMP`, any other its own name, each through `WireNames.fold`, the same for both; null the empty string |
| `deliversOwn` | `true` at the wire `NULL`; for a BOOLEAN label at `INTEGER`, `BIGINT` or `TINYINT`; for an integer label at a `DECIMAL(...,0)` or `BIGINT UNSIGNED`; for a DECIMAL label at a `DECIMAL(...)` of its scale; for a list, struct, map or Variant label at `JSON` or `VARCHAR`; else `false` |
| `script`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `MariaDb` |
| `readsStored` | the base's: a plain `OTHER` or `DISTINCT` read as text |
| `tableName` | the base's: a schema-qualified name each part double-quoted, else double-quoted |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not MariaDb's` |

### 3k. MySql

MySQL through MariaDB Connector/J (`MySql.java`, `extends MariaDb`, with `WindowsComputedBelow.java`; the same struct,
its `mysql` profile). MySql answers every op as §3j's MariaDb, its name `MySql` wherever MariaDb's refusals name the
dialect (`getClass().getSimpleName()`) and `MySQL` wherever they name the database (`product()`), except:

| op | MySql |
|---|---|
| `facts` | MariaDb's, but `"sessionSetup": ["SET SESSION sql_mode = 'ANSI_QUOTES,PIPES_AS_CONCAT,NO_BACKSLASH_ESCAPES,STRICT_ALL_TABLES,NO_ENGINE_SUBSTITUTION,NO_UNSIGNED_SUBTRACTION'", "SET SESSION time_zone = '+00:00'", "SET NAMES utf8mb4 COLLATE utf8mb4_bin", "SET SESSION group_concat_max_len = 1073741824", "SET SESSION cte_max_recursion_depth = 100000000", "SET SESSION div_precision_increment = 30"]` |
| `forServer` | `"MySql"` whatever the version |
| the renders | MariaDB's with MySQL's hooks (`PARITY.md`): a quote and a backslash in a string literal each its own character (`CONCAT('', 'it', CHAR(39 USING utf8mb4), 's')`), a HUGEINT literal `CAST(... AS DECIMAL(38,0))`, a JSON value normalized by its CAST to JSON, an ordered or distinct JSON array GROUP_CONCAT's, a negative JSON index `$[last-n]`, a JSON scalar read by `JSON_EXTRACT` unquoted, a table function's argument bound first in a LATERAL derived table, a raise's two rows a UNION's, a year cast to SIGNED, a JSON value's text without its spaces, printf written out piece by piece, ICU's `$n` group references and REGEXP_REPLACE's occurrence, a JSON_TABLE boolean an INT, a root list, struct, map or Variant delivered as its text, a grouped MODE counted, a whole partition's quantile read from each row's rank (an ordered or framed one refused), a fold, reduction or walk that reads a row allowed, LATERAL; MySQL's passes (MariaDB's, then each window call inside an expression computed in a select below) |

MariaDb's and MySql's public statics (`LEXICON`, `CAPS`) are read by no Java code outside their classes (main and test
sources, grepped; `MySql`'s constructor reads `MariaDb.LEXICON`), and no test calls a method of either object that is
no `SqlDialect` method: the core tests that make one (`TranslateTest`, `StoreWritesTest`, `CatalogGridTest`,
`TempTableAsTest`, `WireTypeNamesTest`) ask it `render` (of a query and a DML statement), `wireTypeName` and
`typingWireName`, as a `SqlDialect`, and no test holds a `MySql` as a `MariaDb`; `Databases` constructs each with `new
MariaDb()` and `new MySql()`. So no op beyond §3 is needed. Neither keeps state between renders: the statement's labels
and root selects, the markers and counted MODEs in scope and the root values written as text are pushed and popped
within each render, which a dialect made per call reproduces. `exec.MariaDbConnector` (MySQL's connector extends it)
reads no dialect member: it reads a failed session's held raise back by its own two statements.

### 3l. MongoDb

MongoDB through its own connector, which runs the command text as an `aggregate` (`MongoDb.java`, with
`MongoDbPipeline.java` and `MongoJson.java`; `src/mongodb.rs`, `src/mongodb/`). MongoDb answers every op of §3 but
`duckdb.*` and `engine.*`; where its answer differs from DuckDB's it is:

| op | MongoDb |
|---|---|
| `facts` | `{"relational": false, "inProcess": false, "dropsStagedTablesWithTheirTransaction": false, "needsStaticPivot": false, "serverVersions": null, "inMemoryPath": null, "scriptAbort": null, "sessionSetup": [], "keysSnapshot": "NONE", "resultColumnLimit": null}` |
| `forServer` | `"MongoDb"` whatever the version |
| the renders | MongoDB's (`PARITY.md`): an `aggregate` command in Extended JSON, `{"aggregate": "<collection>" \| 1, "pipeline": [...], "cursor": {}}`, its stages written by the pipeline (the scan `$project`, `$documents`, `$lookup` and `$unwind`, `$match`, `$group`, `$setWindowFields`, `$addFields`, `$replaceWith`, `$unionWith`, `$sort`, `$skip`, `$limit`, `$unset`); its expressions MongoDB's operators, a comparison three-valued through a `$let` null guard, a raise a conversion that cannot succeed. A plan parameter is the marker document `{"$legendParam": "?"}`, bound by its place among the markers as `?` is (a key cell likewise, in its region): `renderStatement`'s binds are the base's records, the placeholder MongoDB's own. `renderInline` writes the same text (a pipeline has no lines). Its one pass, `CarrierStrategies`, changes no query (lists are native) |
| `ddl.render` | a table is a collection: `{"create": "<name>"}` (no column is declared, so no column type is spelled) and `{"drop": "<name>"}`; a temporary table, a schema-qualified name (a schema neither empty nor `default`, or a dotted table) and a schema refused (`DialectCapability`) |
| `dml.render` | rows in: `{"insert": "<name>", "documents": [{...}]}`, each cell a literal value (a cast's literal itself; any other cell refused, naming its record); rows out: `{"delete": "<name>", "deletes": [{"q": {}, "limit": 0}]}`; a copy from a table, the store writes and a temporary table from a query refused |
| `dml.renderStatement` | the base's: an insert, a copy or a delete-all its `dml.render` text with no binds; a temporary table from a query and the store writes the base's hooks' refusals naming MongoDb (worded unlike `dml.render`'s, as Java's) |
| `physicalName`, `storedName`, `insertColumnName` | the name as it is: no quoting, no reserved words (a collection's or a field's name is a JSON string) |
| `wireTypeName`, `typingWireName`, `deliversOwn` | the interface's defaults (`WireNames.fold`; no carrier convention of its own) |
| `script`, `failingStatement`, `catalogColumnsQuery`, `catalogType`, `bareNameReaches`, a converting `copySelectList`, `host.*` | the interface's defaults, the refusals naming `MongoDb` |
| `readsStored` | a plain `OTHER` (a stored objectId, read as its hex text) alone; `DISTINCT` not |
| `tableName` | the base's, every part as it is: `Sales.Orders` |
| `duckdb.tables`, `duckdb.readsStored` | refused (`IllegalArgumentException`): `'<op>' is DuckDb's op, not MongoDb's` |

MongoDb's public statics (`LEXICON`, `CAPS`) and package-private ones (`AGGREGATE_MARKER`, `SUBQUERY_MARKER`,
`WINDOW_MARKER`, `JSON_DEPTH`, the `GroupField` record, `windowOutput`, `accumulator`, `emptyInput` and the scope
methods) are read by no Java code outside `MongoDb.java`, `MongoDbPipeline.java` and `MongoJson.java` (main and test
sources, grepped); no test calls a method of a MongoDb object that is no `SqlDialect` method: `MongoDbPlanTest` makes
one as a `SqlDialect` and asks it `render` of a query, `MongoDbDialectTest` plans through the compiler, and
`CodeShapeGuardrailTest` names `MongoDbPipeline.written` (the stage counter) in its allowlist of mutable fields, a
membership list (stale, not failing, once the class is gone); no test names `MongoJson`. `Databases` constructs it with
`new MongoDb()`. The connector
(`core/src/main/mongodb/.../MongoDbStatements.java`, `MongoDbConnector.java`) runs the command text and replaces the
marker documents in order (its own `$legendParam` constant), reading no dialect class. So no op beyond §3 is needed. Nothing outlives a render: the
pipeline's scopes and the lambda variables are reset by each query render (Java's `reset()` at `query`), and a DDL or
DML render reads neither, which a dialect made per call reproduces.

### Op refusals

Beyond MirJson's and `lite_json`'s words (§2), each op refuses as Java's method throws, class and message:

- the renders: whatever Java's renderer throws for the statement -- `DialectCapability` (a capability wall), and
  `IllegalStateException` for a statement that binds a parameter asked for as text (`a statement with bound parameters
  [Bind[...]] was asked for as text: render it as a statement`), among others. The golden dump's ten DuckDB refusals
  are all reproduced, class and message (`PARITY.md`).
- `script`, `failingStatement`: `field 'statements' is an array of strings`.
- `forServer`: `missing field 'version'`, `field 'version' is null, not a string`.
- `duckdb.tables`, `duckdb.readsStored`, `duckdb.joinCondition` asked of another dialect: `'<op>' is DuckDb's op, not
  <Dialect>'s`; `h2.settings`, `h2.freedByTheEngine`: `'<op>' is H2's op, not <Dialect>'s`; `operandsInAQuery`:
  `'operandsInAQuery' is Postgres's and SQLite's op, not <Dialect>'s`.
- `inlineRows`: `deliver`'s refusals, naming itself (`inlineRows's payload source is a sourceUrl, not <tag>`).
  `quotedIdentifier`: `field 'quote' is one character`. `ddlSpelling.unspelled`: `unknown column kind '<name>'`.
  `duckdb.joinCondition`: `unknown join kind '<name>'`. `h2.settings`: `missing field 'settings'`, and the spec's
  settings' words for a malformed list.
- `readsStored`: `missing field 'type'`, and the column type reader's words. `tableName`: `missing field 'name'`,
  `missing field 'quoting'`, `missing field 'schema'` / `'table'`, `field 'schema' is ..., not a boolean`.
- `catalogType`: `DialectCapability` -- `a DECIMAL column whose catalog gives no precision and scale ('<dataType>')
  cannot be declared`; `a column of DuckDB type '<dataType>' cannot be declared in a Pure Database (<why>)`, `<why>`
  the refused type's recorded reason, `a type this dialect does not read`, or `its catalog names no canonical type`.
  A `precision` or `scale` past an int: `field 'precision' is not an int: <n>`.
- `host.statements`: `missing field 'operation'`, and the HostOperation reader's and DuckDB's refusals (§4).
- A dialect without these (not DuckDB) refuses as `SqlDialect`'s defaults do, naming itself: `catalogColumnsQuery`
  (`UnsupportedOperationException`: `the platform asks no catalog question of <Dialect>`), `catalogType`,
  `bareNameReaches`, a converting `copySelectList`, the host operations (`DialectCapability`).

## 4. The records' JSON

Each record is an object of its Java components by name, in declaration order; a nested record the same way; a Java
enum by its `name()`; an absent nullable component `null`, always written.

**STATEMENT** (`RenderedStatement`):

```json
{"sql": string,
 "binds": [{"parameter": string, "binding": BINDING}],
 "regions": [{"start": n, "end": n, "lead": string, "separator": string, "empty": string | null,
              "firstBind": n, "bindCount": n, "counters": [n]}],
 "sites": [RAISE SITE]}
```

Every position (`start`, `end`, `counters`) is Java's: a UTF-16 index into `sql` (`String.length()`
counts), so the JVM uses them as they come. The JVM builds its records through their constructors, whose checks hold.

`alone` (main's `RenderedStatement.alone` at `e1ec68ff6f`; stage R, T4): after `sites`, WRITTEN ONLY WHERE THE
STATEMENT GOES ALONE -- `"alone": {<setting>: <value>, ...}`, the settings its request is sent beside, each a string,
in the library's order (`query.renderAlone` of Snowflake's: `{"TIMEZONE": "UTC"}`). A statement that does not go alone
has no such key (Java's null), so every statement of the ops that were here before it is byte for byte what it was
(the committed stores hold them). This is the one component §4's "an absent nullable component `null`, always written"
does not hold for. Read: a missing or null `alone` is none; an object of strings is the settings; anything else is
refused (`IllegalArgumentException`); a statement with `alone` and a bind or a region is refused as Java's constructor
refuses it (`a statement that goes alone holds every value it reads, and this one is handed <n> and written per key
<m> times`).

**RAISE SITE** (`RaiseSite`, main's phase D Phase 2, raises as sites at `8d6bc27c5`, merged 2026-11-30): the `n`th raise
the render wrote, numbered 1..k as written (the statement's text raises its token `LG#<n>`), its kind a `RaiseKind`'s
`name()`, its operands MirJson expressions; read strictly, exactly these components, through `RaiseSite`'s constructor
(numbered from 1, never `USER_FAIL`) and the statement's (numbered in order):

```json
{"n": n, "kind": string, "operands": [MIR expr]}
```

Main's two components of `e1ec68ff6f` (stage R, T5), each WRITTEN ONLY WHERE IT HOLDS SOMETHING (a site of before
them is byte for byte what it was; the JVM reads a missing one as empty): `"among": [{"operand": n, "texts":
[string]}]` after `operands`, in the order of the places -- as the raise's own (`SqlExpr.RaiseText.among`, MirJson's
form); and `"codes": [string]` -- what the database refuses the statement with where it raises no token. Main writes
codes only for what a statement reads as it is deployed (`AnsiSqlRenderer.refusals`, the area `deployed-read`, ruling
72), so the library writes none.

**BINDING**, by its record (main's at `4dfbb5b76`: the type hole and its `TYPEHOLE` went with P4, `4793298ba`, merged
2026-11-23; the JVM reads a binding strictly, exactly its components):

```json
{"_type": "one", "nullType": string, "asText": {"fraction": n | null} | null}
{"_type": "array", "elementSqlType": string, "fraction": n | null}
{"_type": "key", "cell": n}
{"_type": "source", "location": string}
{"_type": "payload", "json": string}
```

- `declared` (`one`'s, main's at `e1ec68ff6f`; stage R, T5): `"declared": <DeclaredKind name>` after `asText`,
  WRITTEN ONLY WHERE THE PARAMETER HAS A DECLARED KIND (`SqlExpr.PlanParam.declared`: `FLOAT`, `DECIMAL`, `NUMBER`,
  `DATE`, `DATE_TIME`); missing is Java's null.
- `asText` (`RenderedStatement.AsText`): set where the placeholder is a date or date-time cast to its declared type's SQL
  type, the value bound as its text; `fraction` the digits of a second the slot keeps (0 to 9), a finer value refused by
  the statement's own raise (S181), null for all nine.
- `array`'s `fraction`: the digits of a second a date's or date-time's element keeps where its database keeps fewer than
  nine (S181), else null. (2026-12-08, the merge of main at `2a35b99442`: S181 was amended on main by edition, #153's
  `dfa07c8a5a` -- legend-engine's door sends an `executeInDb`'s text whole for the database to hold as it does; lite's
  refusal, never cut, is unchanged, and so are these two fields.)
- `source` (`Binding.Source`): a live source's location (a `file:` URL), the runner's to bind as the path it admits.
- `payload` (`Binding.Payload`): a `data:` payload's one JSON array, bound as its text (a dialect's `deliver`).

**Column** (`CatalogModel.Column`), read:

```json
{"name": string, "dataType": string, "logicalType": string | null, "precision": n | null, "scale": n | null,
 "notNull": boolean}
```

`logicalType`, `precision` and `scale` may also be missing.

**Conversion** (`CatalogModel.Conversion`), read: `{"column": string, "sql": string}`.

**CatalogType**, answered: `{"read": "AS_STORED" | "CONVERTED" | "COPY_CONVERTED" | "LEFT_OUT", "declared": string |
null, "conversion": string | null, "reason": string | null}`.

**HostOperation**, read: one operation object as the JVM writes it (`core/src/main/java/com/legend/ffi/RustDialectJson.java`,
main's `HostOperation` records at `4dfbb5b76`, merged 2026-11-23: no SQL text in any operation since main's final
audit of 2026-11-12). Each operation is closed over its keys; each record's constructor checks are the reader's. The
browser's planner (`wasm/src/main/java/planner/HostOperationsJson.java`) reads its share of the same encoding in the same
words, and refuses the planned ones (an insert, a secret, a host's file, a remote file) a host never hands it. Tags and
fields:

| `op` | fields | record |
|---|---|---|
| `relation` | `kind`, `target` NAME, `replace`?, `convert`? `[Column]` (the source's catalog rows, §4's Column), `from` SOURCE | `MakeRelation` |
| `insert` | `target` NAME, `columns` `[{"target","from"}]`, `from` SOURCE | `Insert` |
| `synthesize` | `target` NAME, `count` n (0 to 2^32), `columns` `[FORMULA]` | `Synthesize` |
| `drop` | `kind`, `target` NAME | `Drop` |
| `schema` | `database`?, `name` | `MakeSchema` |
| `dropSchema` | `database`?, `name` | `DropSchema` |
| `count` | `from` SOURCE | `Count` |
| `secret` | `name`, `scope`, `fields` `[string]` (credentials by name, each once) | `Secret` |
| `setVariable` | `held` (a word) | `SetVariable` |
| `resetVariable` | `held` (a word) | `ResetVariable` |
| `dropSecret` | `name` | `DropSecret` |
| `extensions` | `names` `[string]` | `Extensions` |
| `extensionRepository` | `url` | `ExtensionRepository` |
| `extensionDirectory` | `folder` | `ExtensionDirectory` |
| `fileSearchPath` | `folder` | `FileSearchPath` |
| `transaction` | `step`: `begin`, `commit` or `rollback` | `Transaction` |
| `nameTaken` | `name` | `NameTaken` |
| `relationExists` | `name` NAME | `RelationExists` |
| `tablesIn` | `database`?, `schema` | `TablesIn` |
| `schemaExists` | `database`?, `schema` | `SchemaExists` |
| `currentDatabase` | | `CurrentDatabase` |
| `platform` | | `Platform` |
| `icebergManifestLists` | `url` | `IcebergManifestLists` |
| `icebergManifests` | `lists` `[string]` | `IcebergManifests` |
| `icebergDataFiles` | `url` | `IcebergDataFiles` |
| `clear` | `target` NAME, `whole` WHOLE, `from` `{"relation": NAME}` | `Clear` (main's at `e1ec68ff6f`, as the six below; stage R, step R3) |
| `upsert` | `target` NAME, `columns` `[{"target","from"}]`, `key` `[string]` (at least one, each a column's `target`), `from` `{"relation": NAME}`, `milestones` `{"digest","batchIn","batchOut","openBatch" n}`, `delete`? `{"field","values" [string]}` (at least one value), `whole`? WHOLE | `Upsert` |
| `bound` | `target` NAME, `rows` n (at least 1) | `Bound` |
| `ownDatabase` | `step`: `open`, `use` or `close`; `name` | `OwnDatabase` (the statements of `host.openDatabase`, `host.useDatabase`, `host.closeDatabase`) |
| `databaseSetup` | | `DatabaseSetup` |
| `databaseSetupHeld` | | `DatabaseSetupHeld` |
| `attachedDatabases` | | `AttachedDatabases` |

- WHOLE is `{"partitions": [string]}`: the whole set, or of each partition (columns of the target and the source
  alike) the source has a row in. `ownDatabase`, `databaseSetup`, `databaseSetupHeld` and `attachedDatabases` are
  written as the browser's planner reads them; `clear`, `upsert` and `bound` are an ingest's plans' (no host sends
  them), written by their records' components. Their refusals: `an upsert names its table's key`, `an upsert puts
  in its key's column <k>`, `a delete indicator names at least one value`, `a table keeps at least one row, not <n>`,
  `a database's step is open, use or close, not <s>`, `an operation's from is a relation of the database (a table the
  batch is attached as)`.
- `kind` is `table` or `view`. NAME is `{"database"?, "schema"?, "name", "declared"?}`; a declared name's schema
  `default` is no schema (`HostOperation.Name`'s constructor).
- SOURCE is `{"relation": NAME}`, `{"hostFile": {"format": "csv" | "csvText" | "parquet" | "json"}}` (a host's own
  file, read through the statement's one `?`) or `{"remote": {"location": {"url": string} | {"variable": string},
  "format": "csv" | "parquet" | "iceberg"}}` (an address written as it is -- refused with a query string or a user in
  its authority -- or the session variable a held bearer URL is bound to, `getvariable('lite_url_<hex>')`).
- FORMULA, by `_type`: `cycle` (`column`, `values` `[{"text", "number"}]`, at least one, `every`), `numbered` (`column`,
  `prefix`, `k`, `every`), `spread` (`column`, `lo`, `hi` (plain decimal text), `scale`, `multiplier`), `days`
  (`column`, `from`, `to`, `seconds`, `multiplier`), `alternate` (`column`, `every`).
- `?` marks an optional field: a string one may be missing or null; a boolean one missing is `false`; `convert` missing
  is none.
- Its refusals (`IllegalArgumentException`): `an operation is a JSON object`, `an operation's <field> is a string`,
  `an operation's <field> is true or false`, `an operation's <field> is a whole number`, `an operation names no
  <field>`, `an operation's <field> is a JSON object`, `a host's operation is not one this platform names: <op>`, `a
  host's <op> operation has no key <key> (names and fields only, never a value)` (and a NAME's, a source's, a
  column's, a catalog column's, a formula's own), `a host operation takes no SQL, and <selectList | replacing> is SQL:
  a copy's conversions are written by the platform from its columns' catalog (convert)`, `a relation's kind is table
  or view, not <k>`, `a source is a relation, a host's file or a remote file`, `a host's file is read by a planned load
  (fileLoad), not an operation` (a `file` source), `a query is planned from its pull (snapCopy, or a Pure query's plan),
  never handed to a host operation` (a `query` source), `a file is read as csv, csvText, parquet or json, not <f>`, `a
  remote file is csv, parquet or iceberg, not <f>`, `a remote file's location is a url or a variable`, `a URL with a
  query string carries its token: the host holds it, and the plan names it`, `an address that names a user
  (user:password@host) carries a credential: the host holds its credentials by name, and the plan names none`, `a value
  a host holds is named by a word of letters, digits and '_', not <held>`, `a relation's convert is an array of catalog
  columns`, `rows put in name their columns, an array`, `a column is a JSON object`, `an operation's <field> is an
  array of strings`, `a secret names each of its fields once: <fields>`, `a synthesized table's row count is <n>, not 0
  to 4294967296`, `a cycle of no value for <column>`, `a formula is a cycle, numbered, spread, days or alternate, not
  <t>`, `a transaction's step is begin, commit or rollback, not <s>`.
- DuckDB's own (`IllegalArgumentException`): `a secret's credential is one of [ENDPOINT, KEY_ID, REGION, SECRET,
  SESSION_TOKEN, URL_STYLE, USE_SSL], not <key>`; `an extension's name is a word of lower-case letters, digits and
  '_', not <name>`; a copy's `a copy's columns name '<c>' twice`, and a column DuckDB cannot declare refused naming it
  (`column '<c>': <why>`, `DialectCapability`). A secret of no field answers `[]`. Every secret value and the scope is a
  bound `?` (`CREATE OR REPLACE TEMPORARY SECRET`). Postgres's host operations are all refused by name since main's final
  audit (its count of a planner's query went with the query source).

## 5. Refusals

A refusal crosses as `ERR\n<kind>\n-\n-\n<message>`. The kind is the seam's, from the Java class the dialect threw,
matched exactly (a subclass not listed is not its parent's kind):

| Java class | kind | the JVM throws |
|---|---|---|
| `com.legend.sql.DialectCapability` (`com.legend.sql.dialect` until main's 2026-11-09) | `DIALECT_CAPABILITY` | `new DialectCapability(message)` |
| `java.lang.IllegalStateException` | `ILLEGAL_STATE` | `new IllegalStateException(message)` |
| `java.lang.IllegalArgumentException` | `ILLEGAL_ARGUMENT` | `new IllegalArgumentException(message)` |
| `java.lang.UnsupportedOperationException` | `UNSUPPORTED_OPERATION` | `new UnsupportedOperationException(message)` |
| `com.legend.error.NotImplementedException` | `NOT_IMPLEMENTED` | `new NotImplementedException(message)` |
| `java.lang.NullPointerException` | `NULL_POINTER` | `new NullPointerException(message)` |
| `java.lang.ClassCastException` | `CLASS_CAST` | `new ClassCastException(message)` |
| `java.lang.IndexOutOfBoundsException` | `INDEX_OUT_OF_BOUNDS` | `new IndexOutOfBoundsException(message)` |
| `java.lang.NumberFormatException` | `NUMBER_FORMAT` | `new NumberFormatException(message)` |
| `java.lang.StackOverflowError` | `STACK_OVERFLOW` | `new StackOverflowError()` (an `Error`; no message, as the JVM's own), or `new StackOverflowError(message)` where the seam names the depth limit a MIR is past (§2) |
| `java.lang.StringIndexOutOfBoundsException` | `STRING_INDEX_OUT_OF_BOUNDS` | `new StringIndexOutOfBoundsException(message)` |
| `java.lang.ArithmeticException` | `ARITHMETIC` | `new ArithmeticException(message)` |
| `java.util.NoSuchElementException` | `NO_SUCH_ELEMENT` | `new NoSuchElementException(message)`, or `()` for no message |
| `java.lang.OutOfMemoryError` | `OUT_OF_MEMORY` | `new OutOfMemoryError(message)` (an `Error`, as main's) |
| anything else | `INTERNAL` | `new IllegalStateException("INTERNAL: <class>: <Java's message>")` |

A MIR reading failure is `ILLEGAL_ARGUMENT`, its message the reader's -- but a PLACED REFUSAL UNDER THE SWAP that the
reader meets (stage R, 2027-01-01; rulings 71 and 72: the sources `held`, area `deephaven`, and `deployed`, area
`deployed-read`; a name's quoting `in` and a createSchema's `in`, a catalog beside the connection's own database, which
only the landing of a batch in a catalog builds, area `landing`; `lite_sql::swap_refusal`), which is
`NOT_IMPLEMENTED`: `<what> is not in the Rust SQL layer yet: refused under the swap [<area>] (--//core_rust:swap;
ruling <n>); main's Java answers it with the flag unset`.

NO KEY IS DROPPED (stage R, step R3; the coordinator's call under ruling 72). A key of a MIR object that the reader
does not read is `ILLEGAL_ARGUMENT`: `unknown key '<key>' of a '<tag>'` (`of an object` where the object has no tag)
`: the Rust SQL layer's reader does not read it (refused by name, never dropped)` -- so a component main's records
gain is a refusal that names it until the reader reads it, and never a statement written without it. The rule is
the reader's own (`lite-sql/src/read.rs`, `Keyed`: every object is read through getters that mark the key asked
for), held by `lite-sql`'s unit tests over every tag's sample and by `mir_round_trip_test` over every kind of
object the frozen statements hold. The keys main's MirJson and the seam's DDL codec write since `e1ec68ff6f`:
`createTable.ifNotExists` is read and written (`if not exists `; BigQuery's `IF NOT EXISTS `); `raiseText.among`
is read and carried to the renderer, where the base does not write it yet -- `ILLEGAL_ARGUMENT`,
`raiseText.among is not replayed yet (stage R, R3)` (the base renderer's replay closes it); `quoting.in` and
`createSchema.in` are the landing's placed refusal above.

**The names of main's tip** (`e1ec68ff6f`; stage R, step R3): the reader knows every constant main's MirJson can
write -- `SqlFn` 203 (`ERF`, `CLOCK`, `ASKED_BEFORE`, `LIST_HOLDS_OTHER`, `JSON_DATE_TIME`), `SqlAgg.Fn` 41 (`EMA`),
`RaiseKind` 103 (a kind travels by its name; the statement sends its site's token) -- and each dialect answers main's
own arm: `ERF` written by Postgres, ClickHouse and Trino (`hasErf`), `renderer bug: ERF is expanded before any dialect
reads it` elsewhere (the lowering wrote its formula); `CLOCK` beside `NOW` (Postgres: `(clock_timestamp() AT TIME ZONE
'UTC')`); `ASKED_BEFORE` main's `DialectCapability` everywhere but DuckDB (`CAST(getvariable('lite_asked_<n>') AS
BIGINT)`); `LIST_HOLDS_OTHER` main's `DialectCapability` (a function's list: no kept text is written
here); `EMA` `aggregate EMA reached <Dialect>: no spelling yet`. Three are LOUD TEMPORARIES, `<what> is not replayed
yet (stage R, R3)`, each where a pass of main's is not in the library yet: `SqlFn.JSON_DATE_TIME (the base renderer's
pass dialect.JsonDateTime)`, `AggFn.EMA on DuckDb (DuckDb.windowCall's fold of an ordered window)`,
`RaiseKind.<KIND>'s counts (sent(site))` (a raise of a kind that counts: a landing's).

The first thirteen classes are every class the dialects' code throws (2026-12-23, stage S, S2: until then the last five
were `INTERNAL` with the class in the message, and the JVM rethrew an `IllegalStateException` where main throws the
class itself). Where each comes from in main's Java (the sites as this section and `PARITY.md` listed them before
that day; read again on it: ClickHouse's `inRange` and `raiseGuards`, MongoDB's `scopes.getFirst()`; RUN, main's
dialect beside the shadow, a `NumberFormatException`, a `StackOverflowError` and three classes with a NUL in the
message: `core_rust/src/test/java/com/legend/sql/dialect/SeamRefusalClassesTest.java`):
`NumberFormatException` is the JDK's (a NaN or infinite float written as a decimal, `new BigDecimal(double)`'s
refusal; a malformed JSON number in `CarrierStrategies`; `Integer.parseInt` of a printf width or precision, a regex
count or a date's year past an int, `For input string: "<digits>"`); `StackOverflowError` is the JVM's own, of main's
unbounded recursion (ClickHouse's raise in the condition of a lambda's raising CASE branch, `raiseGuards`; SQLite's
regex with an unterminated named group, section 6), which Rust refuses before its own stack ends -- its message is
empty at the seam and `null` on the JVM, as main's; `StringIndexOutOfBoundsException` (a JSON literal cut off, in
`CarrierStrategies`, which DuckDB does not run); `ArithmeticException` (`long overflow`: `Math.multiplyExact` of a
week-long window frame offset past a long); `NoSuchElementException` (MongoDB's `ArrayDeque.getFirst` on no scope:
no message). So an `INTERNAL` answer of `lite_dialect` is a panic of the Rust side and nothing else, and
`//rust/lite-ffi:ffi_dialect_fuzz_test` fails on one.

`OUT_OF_MEMORY` (the fourteenth, 2026-12-24, stage S, S3) is no class of the dialects' code: it is the JVM's, where
main's writer cannot hold the SQL text. Main writes a statement into one `StringBuilder` (`SqlWriter.sql`); MEASURED
on main's jars (JDK 25.0.4, aarch64, one char at a time: `rust/oracles/mir/SizeMain.java`,
`docs/rust-port/SQL_FUZZ.md` "The writer's cap") the longest text it answers is 2,147,483,645 chars of Latin-1 alone
and 1,073,741,822 chars once a char is above U+00FF, and one char more ends in `java.lang.OutOfMemoryError`
(`Requested array size exceeds VM limit`, `Required length exceeds implementation limit` or `Required array length
<n> + <m> is too large`, by how the builder grew: the JVM's words, not held). The Rust writer refuses the same texts
(`writer::JAVA_TEXT_MAX_LATIN1`, `JAVA_TEXT_MAX_UTF16`; `SqlWriter::within`) with this kind and its own words (`the
SQL text is longer than the <n> chars a Java StringBuilder holds (...)`), so that the caller sees main's class; a
text of the limit's length is answered, main's byte for byte (`tests/dialect_text_cap.rs`). The limit is the JDK's
array limit, which no heap moves; a JVM with too small a heap ends earlier, with the same class (`Java heap space`),
where Rust still answers. That is the library natively: under the swap the answer crosses into the JVM's heap, where
its text is held as main's own is and nothing else of the hand-off beside it (§1, how the JVM reads an answer), so
THE SWAPPED PRODUCT ANSWERS EVERY LEVEL MAIN ANSWERS AT THE SAME HEAP, with main's bytes, in every cell measured:
per level at each of the suite's ten heaps (every `junit_test` carries `-Xmx<memory_mb>m`, 256 MB to 4,096 MB) for
the literal pick and the canon nests at DuckDb and Databricks, at four and two of them for SQLite and BigQuery, and by
the smallest heap that answers, which is the swapped product's at or under main's in all 23 cells bisected
(`docs/rust-port/SQL_FUZZ.md` round 13; `query.renderStatement`, and `query.render` at six heap edges). An op that
answers a TREE still crosses as a `String` through `Json.parse` and was not measured against main at a heap. Before stage S step S4's change of the reader it answered one level
fewer at `-Xmx512m` and `-Xmx4096m` (round 12; the listed row `behaviour-through-the-hand-off heap`, now gone).
Where main's own heap ends, the swapped product sometimes still answers (main's builder doubles as it grows and can
hold up to 3 times the text; the reader's holds 2): listed as `resource-limit, heap-dependent`.

The same kind refuses, BEFORE it is walked or written, a nest of literal picks of more than 153,391,688 `WHEN` arms
(2026-12-29, stage S, S3 round 3; `rewriter::shared_whens`, `ansi::shared_case`: `a CASE of <n> WHEN arms (a literal
array read at a computed position, nested) is longer than the 2147483645 chars a Java StringBuilder holds`): 14
chars are the least a dialect writes an arm in, so its text is past the limit above, and main ends it with the
same class at any heap or does not end (`docs/rust-port/SQL_FUZZ.md`, round 5). Below that count a pick is
answered, main's byte for byte, as far as the limit above: past 4,096 arms it holds its arms as shared lists
(`lite_sql::Whens::Shared`, `carrier::PICK_SHARED_FROM`), as main's Java holds the one position object, and its
tree is linear in the nesting. Knobs of the tests alone: `LITE_PICK_SHARED_FROM=<arms>` (the threshold; `0` puts
every pick on the shared path), `LITE_PICK_BOUND_AUDIT` (the text a shared CASE is written in is asserted to be 14
chars an arm or more).

And it refuses, BEFORE the copies are made, a nest of `DATETIME_CANON_TEXT` whose text is PROVED longer than the
limit above (2026-12-29, stage S step S4; `texts::canon_text_refused`): a column of the statement's own select
that is 16 calls or more each directly the first argument of the one above, at every dialect whose passes bind no
repeated part (all but SQLite and BigQuery; a nest anywhere else may be left out of the statement by a later
pass, and is walked as main walks it) --
a level is its operand's text three times and 98 chars of its own at the least, so 16 levels are 2,152,336,001
chars at the least whatever the operand -- with the cap's own refusal (`the SQL text is longer than the 2147483645
chars a Java StringBuilder holds (a text of Latin-1 alone: a byte a char)`); 15 levels are never refused before
they are written. Where no such count is held it refuses `DATETIME_CANON_TEXT` nested 23 deep or more through its
first argument
(2026-12-29, stage S, S3 round 4's close; `texts::CanonNest`: `DATETIME_CANON_TEXT nested 23 deep writes its
innermost operand 94143178827 times (8388608 where its repeated parts are bound): longer than the 2147483645 chars a
Java StringBuilder holds`). The expansion writes its operand three times, and the text grows by a constant factor a
level at every dialect (MEASURED, twelve dialects: twice at the least, BigQuery and SQLite; 504 chars a copy at
BigQuery), so 23 levels is the first nest whose text is past the limit above at all of them; main's end there was
not measured (no answer in 300 s at 20 levels; `StackOverflowError` at once where the nest is deeper than its
stack). Under 23 the expansion is main's and so is its end (2026-12-29, S3 round 5; `docs/rust-port/SQL_FUZZ.md`,
round 7): where the nest is 4 levels or more the composition's operand is ONE shared list
(`lite_sql::Args::Shared`, `texts::CANON_SHARED_FROM`), as main's Java holds the one operand object under three
parents, so the nest's memory is linear in its depth; the same bytes are written at every level main was measured
to answer (DuckDb 15 levels, Databricks 12, SQLite 16, BigQuery 18), and the writer's cap refuses the level main's
StringBuilder ends at, with its class (DuckDb 16, Databricks 13). Knob of the tests alone:
`LITE_CANON_SHARED_FROM=<levels>` (the threshold; `0` shares every composition). The same shared lists hold the
arguments of every call of a tree nested past what an ordinary thread's stack holds (`rewriter::CallListsShared`),
so a copy of a nested call there is a count.

**A message that holds a NUL** (a refusal quotes a string of its input, and a string of the MIR may hold U+0000)
cannot stand in a C string as it is. `lite_dialect` answers it as `ERR\n<kind>\nNUL_ESCAPED\n-\n<escaped>`: the
phase slot, which a dialect's refusal otherwise leaves `-`, says the message is escaped, every `\` written `\\` and
every NUL written `\0` (a backslash and the digit). `com.legend.ffi.Lite.dialect` undoes it and throws the refusal
with its kind, no phase and the message whole, so the JVM rethrows main's class with main's message. A message of
no NUL crosses as it always did, byte for byte, a backslash or the two characters `\0` in it too; an `OK` answer is
JSON, which writes a NUL `\u0000`, and is not touched. The escape is `lite_dialect`'s alone (`dialect_refusal`): no
parser export writes the phase. (Until 2026-12-23 such a refusal was `INTERNAL`, `an answer held a NUL character`,
its class and message lost.)

`lite-ffi` itself answers `INVALID_ARGUMENT` for an argument that is null (`spec is null`, `op is null`, `args is
null`) or not UTF-8 (`<name> is not UTF-8: ...`) and for an answer of more bytes than its caller takes, and `INTERNAL`
for a panic or a thread that cannot start (`the dialect's thread did not start: ...`). (`an answer held a NUL
character` is left for a panic whose own message held one.)

## 6. What stays on the JVM, and what is not exact

- `CatalogModel.database` (the Database writer over a dialect's `catalogType` and `bareNameReaches`) and
  `RawSqlBoundary`'s ledger (`Recorder`) are not dialect methods and stay Java; the seam answers the methods they call.
- SQLite's own: `PARITY.md` (an unterminated named group refused as `java.lang.StackOverflowError` where Java's stack
  overflows, `CommonSubexpressions`' tie order).
- A `ClassCastException` Java's renderer throws (Trino's, Databricks', ClickHouse's and Snowflake's list lambda that is
  no lambda, Databricks' pivot of AVG, MongoDB's window over a grouped aggregate) crosses as `CLASS_CAST` with Java's message less the JVM's class-loader clause (`(... are in unnamed module of
  loader 'app')`), which names the loader of the JVM that threw it (`PARITY.md`).
- `forServer` answers "this dialect" as `None` in Rust (Java's `return this`) and another dialect as that dialect (H2's
  H2Modern), which the seam takes for the call (a spec's `server`); the `forServer` op answers the chosen dialect's
  name, and the JVM makes its own shim of it.
- `WireNames.fold` and `CatalogRules.typeOf` upper-case with Rust's `to_uppercase` where Java uses
  `toUpperCase(Locale.ROOT)`: the same special casing (`ß` is `SS`), each from its own Unicode version. Java's `trim`
  (every character at or below U+0020) is kept as is.
- `Boolean.parseBoolean` (a secret's `USE_SSL`) is ASCII case-insensitive `true`, as Java's `equalsIgnoreCase` is on
  that word; `extensionName`'s pattern is ASCII, as Java's.
- Postgres's `physicalName` and `bareNameReaches` fold with Rust's `to_lowercase` where Java uses
  `toLowerCase(Locale.ROOT)`: the same casing (a final sigma too), each from its own Unicode version.
- Snowflake's fresh names in a DML render: Java's `fresh` is started over only by a query's render, so a DML render
  on a Java object that rendered before counts on from there; the seam's dialect, made per call, starts at 0. The
  name is a lambda's own (a row's cell spelling a lambda: a Float's text, a list call, a map), so the SQL means the
  same (`PARITY.md`).
- ClickHouse's numbered raises (main's `raises`, `substring(toString(rand(n)), 1, 0)`): Java's counter is never started
  over, so a render on a Java object that rendered before numbers its raises on from there; the seam's dialect, made per
  call, starts at 1 (a fresh-name counter that outlives a render, `docs/rust-port/TRIAGE.md` item 6). A number only
  keeps the raises of one statement apart, so the SQL means the same. Register row S1163 (fresh names per render, the
  FFI seam's shape; ruling 60's call (4)), with SQLite's binds and Snowflake's fresh names above: since 2026-12-20 (the
  merge of main at 5947f98e7b, stage E) one frozen identity key differs by it, `ts_ewma_forms_test`'s
  `executionPlan@e::RT`, held out of the identity and plan oracles as a RULED row (its dated note there).
- The renders' own differences from Java, none of which the golden dump reaches, are `PARITY.md`'s.
