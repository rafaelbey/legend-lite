# Rust port — phase 1: the dialects (2026-11-02)

Phase 1 of [`ROADMAP.md`](ROADMAP.md): `sql/dialect` -- 44,195 lines, 16 dialects, the rewrite passes -- moves to Rust
and its Java is deleted. This file holds what was measured before any of it moved, and the design that follows.

## 1. libcompiler can call Rust from inside its image

`//native:compiler` compiles core with GraalVM, so once a dialect is a Rust call, libcompiler makes that call from
inside a native image. Measured with a throwaway entry point (`lite_rust_echo`) that called `com.legend.ffi.Lite` from
the image, through Python's `ctypes` exactly as the bindings load libcompiler:

- **`MethodHandleProxies` does not survive the image**: every call answered `IllegalArgumentException: no method in :
  com.legend.ffi.Lite$Nullary` -- the proxy's interface is resolved by runtime reflection the image does not carry.
- **`invokeExact` does**: `OK\nhéllo from inside the image`, multi-line and empty text, all through the Bazel-built
  `liblite_ffi.dylib`. The shim is now that shape (one guarded downcall site, pinned in `ErrorShapeGuardrailTest`;
  `rust/RETIRED_TESTS.md`).

The recipe, reverted after the measurement and re-applied when DuckDB switched (§4 step 3, 2026-11-03):
`--enable-native-access=ALL-UNNAMED` in the image's `extra_args`; `//core:ffi` among `//native:entry`'s deps; every
descriptor of `Lite` declared under `"foreign": {"downcalls": [...]}` in
`native/src/main/resources/META-INF/native-image/com.legend/native/reachability-metadata.json` (`void*` for an address,
`jint`, `jlong`, `void`); and `liblite_ffi` shipped beside libcompiler, in the Python wheel too. The descriptors and the
metadata must stay one list: a check that the JSON names every `Lite` descriptor comes with the switch.

## 2. What of `sql/dialect` stays Java

The package's types, by who uses them outside it:

| type | outside users | in phase 1 |
|---|---|---|
| `SqlDialect` | 62 references: planner, setup, driver, server, testdatagen, judge, `Compiler`, `Execution` | **stays**: the shim. A Rust-backed implementation behind `Databases.dialect(type)` |
| `RenderedStatement` (+ `Bind`, `Region`) | `planner/PlanMaker` | **stays**: a record the shim builds from Rust's answer |
| `DialectCapability` | `server/PureV1Api`, `driver/DatabaseJudge`, `judge/VerdictBatch` | **stays**: the exception a Rust refusal of that kind is rethrown as |
| `HostOperations` (+ `HostOperation`) | `setup/ProjectData` | **stays** as the interface; `DuckDbHostOperations`, `PostgresHostOperations` move |
| `DdlSpelling` | `setup/Ddl` | **stays** (vocabulary) |
| `RawSqlBoundary` | `ExecuteOptions`, `setup/Ddl` | **stays** (vocabulary) |
| `EngineTextDialect` | `driver` (EngineText, BodyDriver, PlanEnvelope), `testdatagen` | **stays**: the interface; `EngineStyleH2`'s implementation moves |
| `ExplosionMarkers` | none -- every reference is inside the package | moves |
| the 16 renderers, `AnsiSqlRenderer`, `SqlWriter`, the passes, the spellings | none | move, then deleted |

`Databases.dialect(type)` makes a new dialect per call; only `H2.forServer` differs (`H2Modern` for an unpinned
server). A caller keeps one dialect for several statements, and three of them carry counters across renders
(PHASE0.md §4), so the Rust side keeps per-dialect state behind each Java dialect object: Java's text, exactly,
until a decision to reset per render is posted and ledgered.

## 3. The FFI shape

One export, `lite_dialect(handle, op, json) -> folded answer`, dispatched in Rust, not one symbol per method: a dialect
is opened (`type`, server version) into a handle that holds its per-dialect state; its facts (`temporaryTables`,
`loadsRowsInBulk`, `relational`, `inProcess`, ...) come back once as a descriptor the Java side caches; `render`,
`renderStatement`, the DDL/DML forms and the helpers (`storedName`, `insertColumnName`, `raw`, `wireTypeName`,
`catalogType`, ...) are ops over `MirJson`. A refusal of kind `DIALECT_CAPABILITY` is rethrown as `DialectCapability`.

## 4. Order

1. Pre-deletion records -- **done 2026-11-02**: the receipt
   `docs/build-inventory/program/evidence/compiler/BASELINE_2026_11_02.md` (the machine was not quiet: load 10.4 at its
   start, recorded in the receipt; the render stage, phase 1's comparison, is p50 0.01 ms over the stress corpus's
   4,733 queries and 0.04 ms over the DataCube set's 69); the conformance families and their JVM run moved to
   `//rust/oracles/conformance`, regenerating the frozen snapshot byte for byte (its SHA-256 in `MANIFEST.tsv`), the
   TeaVM exports left in `//wasm` until it goes.
2. `lite-json` (a port of `json/`: insertion order, raw number tokens) and `lite-sql`'s MIR, mirroring `MirJson`'s tags,
   with its reader; a golden dump from the probe -- `(dialect, server, MirJson, Java's render)`, deduplicated and
   measured before deciding what is committed. **Done 2026-11-02**: the dump is 28,951 statements answered on fresh
   dialects (DuckDB 16,154; 138 refusals), 2.9 MB compressed (`rust/oracles/mir/`, decompressed for tests by the
   hermetic zstd); `lite-sql` reads every one into the MIR and writes it back to the bytes Java wrote
   (`//rust/lite-sql:mir_round_trip_test`). The deepest tree needs more than 1 MB of stack in a debug build (256 KB in
   release): the dialect calls run on a big-stack thread or behind a depth limit (TRIAGE A3). The DuckDB slice of step
   3 is measured at about 16K lines of Java (`AnsiSqlRenderer`, `SqlTyping`, `CarrierStrategies`, `DuckDb`, and about
   60 passes and helpers, without the other dialects).
3. The shared passes, `AnsiSqlRenderer` as a trait with defaults, the writer; DuckDB to byte parity on the dump and the
   probe's differential. Then **DuckDB alone switches**: `Databases.dialect(DUCKDB)` answers the Rust-backed dialect,
   `DuckDb.java` is deleted, the other fifteen stay Java. The TeaVM planner targets go in the same commit (core's
   planning code can no longer be compiled by TeaVM), and the libcompiler recipe of §1 is applied.

   **Done 2026-11-03.** DuckDB renders all 16,154 dump statements as Java did (rust/lite-dialect/PARITY.md), and
   `Databases.dialect(DUCKDB)` answers a shim: `com.legend.sql.dialect.DuckDb` delegates every `SqlDialect` method,
   through the `RustDialects` SPI (the SQL layer stays standalone; the provider, `com.legend.ffi.RustDialectProvider`,
   is found by `ServiceLoader`), to `RustDialect`, one `lite_dialect` call each over MirJson
   (rust/lite-dialect/SEAM.md). Its tables (`LEXICON`, `CATALOG_TYPES`, `CATALOG_REFUSED`) and `readsStored` are the
   seam's `duckdb.tables` and `duckdb.readsStored`; `StableScanOrder.firings()` adds the library's own count
   (`scanOrderFirings`), so the corpus lanes' engine-order registers came back byte for byte (872 and 980 tests, each
   with its firing count). The Java renderer and `DuckDbHostOperations` are deleted; the guards that pinned them
   follow the code (rust/RETIRED_TESTS.md). The TeaVM modules were frozen instead of deleted (§5).

   libcompiler takes §1's recipe: native access; the six downcall shapes declared, held to `Lite`'s descriptors by
   `//core:ffi_test` (the image registers five: `jlong()` and `void*()` are one native shape); and the Rust library
   found BESIDE it (`native/.../RustLibrary.java`: the address of one of its own entry points names its file,
   `ProcessProperties.getObjectFile`, an `--initialize-at-build-time` class holding the literal). The wheel ships the
   two side by side in `_native/` (`//python:wheel_rust_library`), and `//python:wheel_test` measures both and runs the
   installed wheel with nothing pointing anywhere. Bazel's runs carry `//rust/lite-ffi:lite_ffi` beside
   `//native:compiler` and find it in their runfiles. Probed by hand before the wiring: libcompiler and liblite_ffi
   alone in a folder, no runfiles, Python planning a DuckDB query -- answered, 0 unfreed. The lookup runs when an entry
   class that can reach the dialects loads: `nativelib.Compiler` (through `//wasm:boundary`) and `ModelHome` (through
   `//sdlc-server/grammar`); by `bazel query`, the warehouse's, the saved queries' and the depot's entries reach no
   dialect -- what phase 4's entry-point drop needs to know.

   `bazel test //...` against rust/BASELINE.tsv: every baseline target keeps its status; the new targets are the Rust
   crates' tests and `//core:ffi_test`.

   Open, each small: a libcompiler without the Rust library beside it answers `ExceptionInInitializerError: null`
   (DuckDb's tables are read when the class loads) -- the wheel and Bazel never lack it, but the message should name
   the file; `docs/dialect-capability` lost DuckDB's column (the matrix is read from Java sources) until the Rust
   dialects generate theirs; the Windows wheel's Rust library imports, and its Linux glibc floor, are measured by the
   first CI run on those systems (macOS is measured here); `RustDialectProvider` asks for `duckdb.tables` three times
   at class load, where one would do.
4. Then by lane: H2 with the engine-style dialects (`corpus_h2`, `pct_h2`), Postgres, SQLite; the cloud dialects;
   MongoDB (and its pipeline) as an implementation of its own. `AnsiSqlRenderer` and the passes are deleted with the
   last.

   **H2 and the engine-style dialects** (`H2`, `H2Modern`; `EngineStyleH2`, `EngineStyleDB2`, `EngineStyleComposite`):
   4a an oracle, 4b H2 and H2Modern, 4c the engine-style three, 4d the switch.

   - **4a, done 2026-11-03: the oracle.** The first dump holds the engine-style dialects thinly (39, 10, 10 entries:
     DDL and DML only): its probe hooked `AnsiSqlRenderer`'s render, which `EngineStyleH2` overrides, and could keep
     nothing from the corpus lanes, which run as build actions. A second probe (`rust/tools/h2-dump-probe.patch`, never
     committed to the sources) rode the whole suite, the lanes' judge passes included (a `java_run` action's
     `java.io.tmpdir` is its declared scratch directory), and dumped the H2 family's every entry point:
     `rust/oracles/mir/h2-dump.jsonl.zst`, 24,001 entries, no input with two answers -- H2 21,453 (2,190 of them
     `fromEngineText`), H2Modern 386, EngineStyleH2 about 2,100 over five configurations (`quoteIdentifiers`, the plan
     text's time zone: none, GMT, EST, US/Arizona) with every `EngineTextDialect` method, DB2 51, Composite 19. An
     engine-text dialect is made with arguments, so each line carries its `config`, and the seam's spec must too.
   - **4b, done 2026-11-03: H2 and H2Modern in Rust** (`rust/lite-dialect/src/h2.rs`, `h2_passes.rs`;
     `rust/lite-dialect/PARITY.md`). Every input of both oracles renders as Java's -- H2 21,847 of 21,847 distinct
     inputs, H2Modern 394 of 394, the SQL, binds and regions exact and every refusal Java's class and message -- and
     DuckDB stays at 16,154; the typing rules hold over both oracles (2,257,711 facts, 0 different) and lite-sql reads
     back every MirJson text of both (26,887). H2Modern is H2's struct with a `modern` flag (its ten overrides branch on
     it). The passes `H2.passes()` installs are ported (`QualifyToSubselect`'s plain form, never installed on H2, and
     `ConstantLateralsAsRows`, `LateralExplodeToUnion`, `AggregatesDeliverDouble`, `SourceSpelling`), and
     `CarrierStrategies` ran under H2's caps for the first time, unchanged. The differential is one test file for every
     dialect (`tests/dialect_differential.rs`, `//rust/lite-dialect:dialect_differential_test`, a floor per dialect).
     The seam opens `H2` and `H2Modern` and answers a new op, `forServer` (the chosen dialect's name, for the shim to
     build: no Java code chooses a dialect by its class), and `facts` writes H2Modern's refused `serverVersions`
     (`rust/lite-dialect/SEAM.md` §3a). For the switch (4d): the shims of `H2` and `H2Modern` (`H2Modern extends
     H2` kept), `forServer` through the op, `serverVersions` rethrown from the facts, and the guards listed below.
   - **One engine-text query holds a `SqlExpr.Tagged`** (`sqlstring::testGreatestLeast`, met four times: the H2 and
     DuckDB lanes' two passes each), which MirJson refuses by design (a tagged value is resolved before a plan is
     written) and lite-sql has no variant for; `EngineStyleH2.tagged` writes the value's `comparable` alone.
     **Decided 2026-11-03, measured:** the engine-text shim replaces each `Tagged` by its comparable before it writes
     MirJson. A probe on the lane rendered both on fresh dialects: the substituted query's text equals Java's text of
     the original exactly, and MirJson writes it. `rust/oracles/mir/tagged-engine.jsonl` holds it (the substituted
     MIR, Java's answer for the original) for 4c's differential.
   - **4c, done 2026-11-03: the engine-text dialects in Rust** (`rust/lite-dialect/src/engine_style.rs`,
     `java_time.rs`, `decode_shapes.rs`; `rust/lite-dialect/PARITY.md`). Every input of the three oracles answers as
     Java's -- EngineStyleH2 2,105 of 2,105 distinct inputs over its five configurations (the tagged query among them),
     EngineStyleDB2 56 of 56, EngineStyleComposite 24 of 24: the text, every engine-text op and every refusal exact,
     the first measurement already 100 % -- and DuckDB, H2 and H2Modern stay at 16,154, 21,847 and 394; the typing
     holds over the three oracles (2,257,734 facts of 24,645 statements). The three are one struct with a profile:
     each of DB2's twelve overrides and Composite's `call` is a branch where EngineStyleH2's method is written, a
     `super.call` is `h2_call`. Java's `EngineTextDialect` is a trait the seam reaches through
     `SqlDialect::engine_text`. The seam opens the three with their configuration (`quoteIdentifiers`, `timeZone`;
     refused on any other dialect; Composite has only its default) and answers five `engine.*` ops (SEAM.md §3b).
     `renderedAlias`, the one stateful method (it reads the alias plan of the dialect object's last `render` or
     `selectList`), takes the query the caller rendered and replays its plan; the differential holds 5,158 aliases to
     the stateful answer. A date-time constant under a connection's zone is shifted exactly as Java's: **decided
     2026-11-03 (the user: reproduce Java, no refusal)**, the dialect library embeds the build JDK's whole tzdb --
     `rust/oracles/tzdb` (`TzdbData.java`, the build action `//rust/oracles/tzdb:tzdb_data` on remotejdk_25: JDK
     25.0.4+7, tzdb 2026b; 604 regions, 345 rule sets, the 28 short IDs; each rule set `ZoneRules`' own arrays), 145,799
     bytes in `tzdb.bin` (its SHA-256 in MANIFEST.tsv; the release `liblite_ffi` grows by 135,200 bytes, 3.2 %) -- and
     `java_time.rs` answers `ZoneRules`' `getOffset`, `getStandardOffset`, `getValidOffsets`, `getTransition` and
     `ZonedDateTime.of`'s resolution as the JDK 25 source does, for any year. Held to java.time with 0 different: 119,376
     instants (and their `timestampLit` shifts) and 196,892 local date-times (gaps and overlaps) over every ID and every
     rule set's transitions of 1800-2100 and years 1, 1000, 5000 and 9999 (`zone-golden.tsv.zst`), and 684 renders of
     Java's own `EngineStyleH2(false, zone)` over 30 zones (`engine-text-zones.tsv`, run on core's built jars). For the
     switch (4d): shims of `EngineStyleH2()`, `(boolean)`, `(boolean, String)`, `EngineStyleDB2()`, `(boolean, String)`
     and `EngineStyleComposite()` sending their arguments in the spec; each `Tagged` replaced by its comparable before
     MirJson; `selectList`'s JSON null as Java's null; the shim remembering the last query it passed to `render` or
     `selectList` (and none after `renderAsAliased`) for `renderedAlias`; a `PlanParam`'s MirJson for
     `collectionSplice`; and the tzdb regenerated whenever the build's JDK changes.
   - **What a shim must keep** (an inventory of every use outside the five files): production code only constructs
     them -- `H2()`, `H2Modern()`, `EngineStyleH2()`, `(boolean)`, `(boolean, String)`, `EngineStyleDB2()`,
     `(boolean, String)`, `EngineStyleComposite()` -- and calls `SqlDialect` / `EngineTextDialect` methods; no static
     of theirs is read outside them. Tests type a dialect as `H2` (`TempTableAsTest:80`), so `H2Modern extends H2`
     stays, and several pin a refusal's text holding the dialect's own simple name (`StoreWritesTest:202`,
     `TempTableAsTest:121`, `HostOperationsTest:122`, `TranslateTest:76,107`, `SqlWriterTest:84`,
     `CatalogGridTest:164`). The guards shape the shims: a shim declares `implements SqlDialect, EngineTextDialect`
     (`DialectOwnerExclusivityTest:194-224` finds dialects by that text); no `instanceof` / `X.class` /
     `getClass() ==` on a dialect in main code (`noDialectIsDecidedByItsClass`, `CodeShapeGuardrailTest:415`), so
     `forServer` and the DB2/Composite choice pass a name; `com.legend.ffi` may not name a dialect class
     (`DialectLeakRatchetTest:58`) nor depend on `EngineTextDialect` (`ArchitectureTest:269`).
   - **Guards that move at 4d:** `DialectVocabularyTest:101` (15 `AnsiSqlRenderer` dialects -> 10),
     `ParkedWorkLedgerTest:144` (PARK-18 pins a hook in `EngineStyleH2.java`; with `docs/PARKED_WORK_LEDGER.md`),
     `TestLaneOrderGuardrailTest:66` (`LateralExplodeToUnion.java` mints RowOrder), and the regenerated
     `docs/dialect-capability`. The H2 family is the last user of `ConstantLateralsAsRows`, `SourceSpelling`,
     `LateralExplodeToUnion` and `DuckDbSpellings`, which go with it; `QualifyToSubselect`, `AggregatesDeliverDouble`
     and `CarrierStrategies` stay for the other dialects.
   - **4d, done 2026-11-03: the switch.** `H2`, `H2Modern`, `EngineStyleH2`, `EngineStyleDB2` and
     `EngineStyleComposite` are shims over the Rust library, keeping their names, constructors and hierarchy
     (`H2Modern extends H2`; DB2 and Composite extend the engine text), each method one seam call through
     `RustDialects` (the SQL layer still depends on nothing outside itself). `H2.forServer` asks the library which
     profile a version takes (`forServer`) and makes `H2Modern` by name; an engine-text dialect is made with its
     configuration (`RustDialects.engineText`), replaces each tagged value by its comparable before the seam
     (`TaggedComparables`), and remembers the query it last rendered for `renderedAlias`. The Java renderers are gone,
     with `ConstantLateralsAsRows`, `SourceSpelling`, `LateralExplodeToUnion` and `DuckDbSpellings`, whose last users
     they were; ten dialects remain on `AnsiSqlRenderer`. Three guards moved with the code (`rust/RETIRED_TESTS.md`):
     `DialectVocabularyTest`'s floor, the RowOrder mint list, and PARK-18's anchor (re-pointed to
     `engine_style.rs`); `docs/dialect-capability` regenerated without the five columns.

     **The shipped server jar carries the library** (found by this switch's full run). `//core:server_deploy.jar`,
     "the one self-contained jar to ship", run as `java -jar` outside Bazel had no way to find `liblite_ffi` -- no
     property, no runfiles -- so since the DuckDB switch its first Rust dialect call failed; every test runs under
     Bazel, and `//fixtures/saved-queries:gen`, which starts the jar to record saved queries on H2, was the first to
     call one. `//core:ffi`'s jar now carries the library its build made (`//rust/lite-ffi:lite_ffi_jar_resource`),
     which `Lite.locate` writes out to a file of the process's own when neither the property nor the runfiles name one
     (as the DuckDB driver beside it does with its own), and the jar's manifest allows native access. The jar is now
     the build platform's (it was platform-independent Java; the DuckDB driver already bundles every platform's
     natives): a jar for several platforms would carry each platform's library, built where CI builds the wheels.

     The gates: the H2 and DuckDB corpus verdicts pass and all ten of their roster diffs regenerate byte for byte;
     `pct_h2` and PCT channel B on H2 pass; the frozen browser module's differential passes; `bazel test //...` against
     rust/BASELINE.tsv -- 517 pass, the same 2 skipped, every baseline target at its baseline status, the new targets
     the Rust crates' tests and `//core:ffi_test`.

   **Postgres** (step 5; the cloud dialects, MariaDB/MySQL, SQLite and MongoDB follow over the same oracle):

   - **5a, done 2026-11-03: the oracle.** `rust/oracles/mir/dialects-dump.jsonl.zst` (`//rust/oracles:dialects_dump`;
     its `MANIFEST.tsv` line): the ten Java dialects left after the H2 family's switch, rendered over `bazel test //...`
     by a probe never committed to the sources -- 13,918 entries, Postgres 11,613 of them, SQLite 2,081, the others 8 to
     39 each.
   - **5b, done 2026-11-03: Postgres in Rust** (`rust/lite-dialect/src/postgres.rs`, `src/shared_passes.rs`;
     `rust/lite-dialect/PARITY.md`, `SEAM.md` §3c). Every Postgres input of both oracles answers as Java's -- **11,630
     of 11,630** distinct inputs (11,613 dialects-dump lines, 2,081 of the first dump), the SQL, binds and regions exact
     and all 9 of Java's refusals by class and message, **the first measurement already 100 %** -- and the seam answers
     every op as a direct call does (11,630 ops, 42 inline renders); DuckDB, H2, H2Modern and the engine text stay at
     16,154, 21,847, 394, 2,105, 56 and 24. The typing holds over the three dumps (34,069 statements, 4,045,363 facts, 0
     different), and lite-sql reads back every MirJson text of the three (36,330; the new dump's ten dialects 9,443 of
     them). The oracle exercises 153 of the 181 `SqlFn` arms; the other 28 (but `FLOAT_CANON`'s, which the Float
     expansion leaves nothing to reach), the refusals and `fromEngineText` (no oracle line) are unit-tested from the
     Java (`src/postgres/tests.rs`, 22 tests). The passes Postgres installs that no
     earlier dialect ran (`StarExceptToColumns`, `WholePartitionOrderedSets`, `StringCountsAsInt`, `RootNumericTypes`,
     `QualifyToSubselect(true)`) are in `src/shared_passes.rs` with `QualifyToSubselect`'s plain form and
     `AggregatesDeliverDouble`, where the remaining dialects find them; `CarrierStrategies` ran under Postgres's caps
     unchanged. The renderer trait took what Postgres's overrides need: `call`, `case_expr` and `struct_get` see the
     node's type fact, `fold_call` the node, and `string_lit`, `bound`, `row_order_column` and `star_except_keyword` may
     refuse (DuckDB's, H2's and the engine text's output unchanged). Under Bazel the differential takes 54 s (47 s
     before) and the round trip 67 s, both `size = medium`.

     For the switch (5c): a `Postgres` shim (`new Postgres()`, `Databases.dialect(Postgres)`; `PostgresCatalogTest`
     tests `instanceof Postgres`) whose every method is one seam call, the facts read once; `hostOperations()` through
     the `host.*` ops (`PostgresHostOperations` moves); and two protected methods core's same-package tests call on a
     Postgres object, answered by two new ops every dialect answers -- `readsStored` (`StoredReadsTest:49`, `new
     StoredReads(new Postgres()::readsStored)`) and `tableName` (`TempTableAsTest:71`). No public static of Postgres's
     (`LEXICON`, `CAPS`, `CATALOG_TYPES`, `CATALOG_RULES`) is read outside `Postgres.java`, and Postgres keeps no state
     between renders. `StarExceptToColumns`, `WholePartitionOrderedSets`, `StringCountsAsInt`, `RootNumericTypes`,
     `QualifyToSubselect`, `AggregatesDeliverDouble`, `ConstantKeysAsExpressions` and `SubstringClamp` stay Java for
     the dialects still Java.
   - **5c, done 2026-11-03: Postgres switches.** `Postgres` is a shim over the Rust library -- its name, its
     constructor, and `readsStored` and `tableName`, which same-package tests call, through the seam's general
     `readsStored` and `tableName` ops (`RustDialects`). `PostgresHostOperations` and `StringCountsAsInt`, whose last
     user it was, are deleted. Two guards moved (`rust/RETIRED_TESTS.md`): `RawSqlLedgerTest`, whose ledger is empty (no
     Java caller of the raw translation is left), and `DialectVocabularyTest`'s floor (10 -> 9); `docs/dialect-capability`
     regenerated. `bazel test //...` against rust/BASELINE.tsv: 517 pass, the same 2 skipped, every baseline target at its
     baseline status (run with the counter reset below).
   - **Fresh-name counters reset per render (the user's ruling, 2026-11-03).** SQLite's `__b<n>`, Snowflake's `__f<n>`,
     `__s<n>`, ... and `CommonSubexpressions`' `__cse<n>` were numbered by counters that, in Java, could outlive a render
     (PHASE0.md §4): the text a dialect object wrote depended on the statements it had written before, and the seam
     makes a fresh dialect per call. Posted with both options -- keep Java's counters through the seam, or reset per
     render -- and the user ruled: reset per render, and asked whether Java could do the same. Measured: the
     `CommonSubexpressions` pass already reset (`renderPasses` builds a fresh one for each render); SQLite's and
     Snowflake's names are a statement's own ("unique within a statement", SQLite's comment), no caller pastes one
     render into another statement, and no test pins their numbers. So Java took the ruling first: SQLite and Snowflake
     start their names over at each outermost query render (their `roots` stack empty). The same full run as 5c held
     every baseline target, so the change is invisible to the suite, and their Rust ports reproduce Java exactly; the
     golden dumps, made on fresh dialects, hold as they are.
   - **5d, done 2026-11-03: SQLite in Rust** (`rust/lite-dialect/src/sqlite.rs`, `src/sqlite/` -- the dialect,
     `SqliteRegex`, `SqliteDigests` -- and, shared for the dialects still to come, `src/explosion_markers.rs` and
     `src/common_subexpressions.rs`; `rust/lite-dialect/PARITY.md`, `SEAM.md` §3d). Every SQLite input of the oracles
     answers as Java's -- **2,529 of 2,529** distinct inputs, the SQL, binds and regions exact and all 140 of Java's
     refusals by class and message, **the first measurement already 100 %** -- and the seam answers every op as a direct
     call does (2,529 ops, 46 inline renders); every other dialect stays at its floor. The dumps hold 2,158 distinct
     SQLite inputs, which reach 138 of the 181 `SqlFn` arms and never the regular expressions' find path, the maps or a
     firing `CommonSubexpressions`, so `rust/oracles/mir/SqliteArms.java` builds 371 more with Java's constructors,
     writes each as MirJson, reads it back and renders it on a fresh `new SQLite()` on core's built jars
     (`mir/sqlite-arms.jsonl.zst`, `//rust/oracles:sqlite_arms`, its MANIFEST row): every `SqlFn` arm is held now, and
     each is Java's own answer, not a hand-derived text (367 of 367 identical at the first Rust measurement). Two
     identity questions were settled by Java's answers: SQLite's root selects are Java's `IdentityHashMap`, but its last
     pass, `CommonSubexpressions`, hands every equal select one object, so a root select met again inside another branch
     is delivered there too -- Rust keeps them by content; and `CommonSubexpressions`' own identity over its pooled tree
     is equality (a hash-consed DAG in Rust). The per-render state (`laterals`, `rowLaterals`, `roots`, `rootSelects`,
     `binds`) lives in `RefCell`s for one call; `__b<n>`, `__cse<n>` and `__unnest<n>` start at 0 per render, as the
     ruling above made Java's. Not exact, none reached by an oracle (`PARITY.md`): `CommonSubexpressions`' tie between
     two largest repeated nodes (Java's identity-hash order, which varies between JVM runs; Rust's first met), and
     an unterminated named group in a regular expression (Java overflows its stack; Rust refuses as
     `java.lang.StackOverflowError`). `Character.isLetterOrDigit` and `isDigit` (and, across the dialects, `isDigit` in
     DuckDB's `structGet` and Postgres's `timestampLit`, `isWhitespace` in the JSON and raw-SQL readers) are the build
     JDK's own classes per UTF-16 unit, `lite_javacompat::character`, walked over every code point against
     `char-classes.tsv` (`//rust/lite-javacompat:char_classes_test`). Under Bazel the differential
     takes 54 s and the round trip 68 s (both unchanged, `size = medium`).

     For the switch (5e): a `SQLite` shim (`new SQLite()` in `Databases` and seven core tests, its simple name in their
     refusal assertions) whose every method is one seam call, the facts read once. No public static of SQLite's
     (`LEXICON`, `CAPS`) is read outside `SQLite.java`, and no test calls a non-interface method of a SQLite object, so
     no new op is needed; SQLite keeps no state the shim must carry between calls (its per-render state is a call's own;
     a JVM object that rendered a query and then a `CREATE TEMPORARY TABLE ... AS` kept counting `__b<n>` across the two
     in Java, a fresh seam dialect does not -- no test of core, pct, spec or parser-equivalence names a `__b<n>`,
     `__cse<n>` or `__unnest<n>`, grepped; `TempTableAsTest:130` renders one query three times on one object and holds
     the third to the first, which both keep: each is an outermost render). `SqliteArms.java` freezes Java's current
     answers: rerun it if `SQLite.java` changes before the switch. `SqliteRegex` and `SqliteDigests`
     go with `SQLite.java`; `ExplosionMarkers` and `CommonSubexpressions` stay Java for Snowflake, BigQuery, MariaDB,
     ClickHouse and Trino, so `CodeShapeGuardrailTest:278`'s `ExplosionMarkers.next` pin does not move. What reads
     `SQLite.java`'s source moves with it: `DialectVocabularyTest`'s floor of `AnsiSqlRenderer` dialects (9 -> 8; its
     switch finder names `SQLite.calls`, line 282) and the regenerated `docs/dialect-capability` (`CapabilityMatrix`,
     which loses SQLite's column as it lost DuckDB's); the name censuses (`DialectLeakRatchetTest:59`,
     `DialectBoundaryTest:185`) hold as long as the shim keeps the name `SQLite` and its constructions stay where they
     are. The switch's gates are the SQLite lanes: `//core:core_tests_integration_sqlite`, `//pct:pct_sqlite` and PCT
     channel B on SQLite.
   - **5e, done 2026-11-04: SQLite switches.** `SQLite` is a shim over the Rust library (its name and constructor;
     every method one seam call); `SqliteRegex` and `SqliteDigests` are deleted with it. `DialectVocabularyTest`'s floor
     moved (9 -> 8; `rust/RETIRED_TESTS.md`) and `docs/dialect-capability` was regenerated. `bazel test //...` against
     rust/BASELINE.tsv: every baseline target at its baseline status, 518 pass and the same 2 skipped -- the run went
     through a night's sleep, which timed out 80 targets (`//core:ffi_test`, a second's work, among them) and a browser
     wait; those 81 were rerun awake and all pass.

   **The eight left** (step 6: Snowflake, BigQuery, Databricks, Trino, ClickHouse, MariaDb, MySql, MongoDb):

   - **6a, done 2026-11-04: their arms oracle.** No lane runs them, so the whole-suite dump holds 8 to 39 lines of each.
     `rust/oracles/mir/DialectArms.java` builds 2,599 inputs with Java's constructors (SqliteArms' builders where they
     fit), writes each as MirJson, reads it back, and renders it on a fresh dialect of each class on core's built jars
     (JDK 25.0.4+7; its command in its header): `mir/dialect-arms.jsonl.zst` (`//rust/oracles:dialect_arms`, its
     MANIFEST row), 20,786 lines, about 2,600 per dialect, 3,023 of them refusals, the five render ops and
     `fromEngineText` (every one a refusal). MirJson refuses 2 inputs, by design (a `Tagged`, a `TaggedList`); 6 answers
     are no line, a `ClassCastException` whose message names the JVM's class loader -- Java's own defects, a failed cast
     inside the renderer: LIST_TRANSFORM without a lambda on Snowflake, Databricks, Trino and ClickHouse (a shape no
     lowering builds), and two shapes lowering does build, a Databricks pivot of AVG (`AggregatesDeliverDouble` wraps
     the pivot's reducer in a cast) and a MongoDB window over a grouped aggregate: each a defect for the user to rule
     on, a fix or a refusal by name.
     lite-sql reads every line's MirJson back to Java's bytes (`mir_round_trip_test` reads the file).

     Measured, not reasoned: `rust/tools/dialect-arms-coverage.py` instruments a copy of the eight dialects' sources
     (MongoDb with `MongoDbPipeline` and `MongoJson`; every switch's selector, every `DialectCapability` built and
     every pass's effect recorded per dialect, the lines kept), compiles it before core's jars, reruns the generator
     with the dump's 224 lines of the eight replayed (each answered as the dump says), and holds the instrumented
     oracle to the plain one byte for byte. What the two oracles reach together (a label of MySql's is MariaDb's
     where MySql delegates; MariaDb's methods MySql overrides without `super` are not MySql's):

     | dialect | `SqlFn` (`call`) | `SqlAgg.Fn` (exhaustive) | `SqlAgg.Fn` (others) | own walls | other enum labels | pattern labels | passes changing a query |
     |---|---|---|---|---|---|---|---|
     | Snowflake | 181/181 | 80/80 | -- | 64/65 | 168/174 | 42/42 | 9/10 |
     | BigQuery | 181/181 | 40/40 | -- | 69/70 | 148/150 | 39/39 | 12/12 |
     | Databricks | 181/181 | 40/40 | 11/11 | 35/35 | 171/176 | 23/23 | 9/10 |
     | Trino | 181/181 | 40/40 | 8/8 | 33/33 | 156/161 | 21/21 | 15/16 |
     | ClickHouse | 181/181 | 40/40 | 45/46 | 56/56 | 198/209 | 55/55 | 13/14 |
     | MariaDb | 181/181 | 40/40 | 6/6 | 59/61 | 229/250 | 28/28 | 11/11 |
     | MySql | 181/181 | 80/80 | 6/6 | 53/62 | 234/259 | 28/28 | 12/12 |
     | MongoDb | 179/181 | 79/80 | 23/23 | 74/80 | 153/178 | 148/158 | 3/4 |

     Every arm not reached is dead in Java or refused before it, each read in the source:
     - `CarrierStrategies` changes no query where `CAPS.nativeLists` holds (Snowflake, Databricks, Trino, ClickHouse,
       MongoDb): its three hooks return their input (`CarrierStrategies.java:95,354,790`). Their ports need not run it.
     - A helper's switch whose one caller passes only its labels: `bitOp`'s default on all eight; `listCall` on
       Databricks, Trino and ClickHouse (LIST_REVERSE, RANGE_FN, REPEAT_VALUE, which `call` spells itself, and default)
       and MongoDb (default); Snowflake's `list` and `format` defaults (its directive pattern admits s, d, f);
       BigQuery's and MariaDb's `maps`, MariaDb's `lists`; ClickHouse's `temporal` and inner `reduceCollection`
       defaults; MongoDb's `timeBucket`, `strftime`, `jsonText`, `accumulator`, `emptyInput` and the pipeline's two
       subquery defaults.
     - An earlier check takes it: Snowflake's `dateTrunc` NANOSECOND, DAY_OF_YEAR, ISO_DAY_OF_WEEK and its wall (`unit`
       refuses them first, :2355); ClickHouse's `outsideDates` QUARTER and the three (ADD_INTERVAL's unit wall, :2052)
       and `jodaText` SUBSEC_MIN (cut by `formatted`, :2776); MariaDb's `extract` YEAR (`yearOf`, :2720) and nine labels
       of its second switch (:2734), `scalarOfText` BOOLEAN, VARCHAR, TEMPORAL_TEXT, DECIMAL_TEXT (:1139, :1143);
       MongoDb's `reduceArray` COUNT (`$size`, :2313) and `scalarTypeName` BOOLEAN, TIMESTAMPTZ, JSON and its wall
       (`variantAwareCast` takes them first).
     - No caller: MongoDb's `ddlType` (21 labels, 2 walls: its `render(SqlDdl)` writes no column type), its
       `structTypeName` and depth-above-0 query walls (its `query` replaces the base's) and the pipeline's flat-join
       wall (`join`/`oneSource` refuse first); MariaDb's (and MySql's) `scalarTypeName` JSON, TEMPORAL_TEXT, TIME,
       DECIMAL_TEXT and `structTypeName` wall (no `castTypeName` entry left to MariaDb carries them).
     - No such value: BigQuery's NULL list of unknown element (a `NullLit` is always bottom) and MariaDb's non-finite
       float (a `FloatLit` cannot hold one).
     - MySql: MariaDb's seven walls behind `!correlatesDerived()` (MySql's is true, `MySql.java:365`).
     - MongoDb: `Tagged`/`TaggedList` (MirJson refuses them) and FLOAT_CANON/FLOAT_PRINT, expanded before every pass,
       which reach the other dialects' arms only in an `InsertValues` row (a DML row is written with no pass,
       `AnsiSqlRenderer.java:1778`) -- MongoDb's insert refuses a cell that is no literal.

     Off the ops (their decisions are the seam's facts, not a render's): `wireTypeName`, `typingWireName`,
     `deliversOwn`, `sessionTable`, `sessionSetup`, `keysSnapshot`, `resultColumnLimit`, `needsStaticPivot`,
     `temporaryTables` -- 4 labels on BigQuery, 15 on ClickHouse, 8 on MariaDb and MySql, one wall each on Databricks
     and Trino. Java's oddities the ports must reproduce, as the oracle holds them (each a defect for the user to rule
     on): MongoDb writes `{"_id": 0"t0": {}}` (no comma) for a source of no fields; a quantified comparison by
     IS_DISTINCT_FROM is a `NullPointerException` on five dialects; a collection's CORR, COVAR_SAMP or COVAR_POP over a
     list of structs is an `IndexOutOfBoundsException` on MariaDb and MySql, as is a window's NTH_VALUE of one argument
     on MongoDb. `DialectArms.java` freezes Java's current answers: rerun it (and the measure) if a dialect's source
     changes before its switch.
   - **6b, done 2026-11-04: Trino and Databricks in Rust** (`rust/lite-dialect/src/trino.rs`, `src/trino/`,
     `src/databricks.rs`, `src/databricks/`; `PivotAsGroupBy` and `AsOfAsPick` in `src/shared_passes.rs`, where
     Snowflake and ClickHouse will find the first; `PARITY.md`, `SEAM.md` §3e and §3f). Every input of the three oracles
     answers as Java's -- **Trino 2,630 of 2,630** distinct inputs (2,598 arms-oracle lines, 52 of the two dumps; Java's
     350 refusals by class and message, the quantified IS_DISTINCT_FROM's `NullPointerException` among them) and
     **Databricks 2,631 of 2,631** (2,597 and 55; 359 refusals), the SQL, binds and regions exact -- and the seam answers
     every op as a direct call does (2,706 and 2,707 ops with the inline renders). Databricks' first measurement was
     already 100 %, Trino's 2,626 (four `regexp_replace` group digits, a port slip, fixed). The differential now reads
     `//rust/oracles:dialect_arms` too: every other dialect stays at its floor, and the typing holds over 36,890
     statements, 4,057,096 facts, 0 different. Both dialects' every `@Override` is a renderer hook as before; one hook
     widened -- `values_source` takes the VALUES' declared outputs (Java's `SqlSource.Values v`), which Databricks' typed
     NULL column reads, the other dialects' output unchanged -- and the walk's pivot-USING cast now words Java's
     `ClassCastException` as Java does (`com.legend.sql.SqlAgg$Reducer`, less the class-loader clause). The six answers
     the arms oracle dropped (a list lambda that is no lambda, a Databricks pivot of AVG) are Java's
     `ClassCastException`, refused in Rust with Java's class (`CLASS_CAST` at the seam) and Java's message less the
     JVM's class-loader clause, unit-tested. What the oracles cannot reach is unit-tested from the Java
     (`src/trino/tests.rs` 7, `src/databricks/tests.rs` 9, `src/seam/trino_tests.rs` 7, `src/seam/databricks_tests.rs`
     5, 2 more in `src/shared_passes/tests.rs`): `listCall`'s and `bitOp`'s unreached arms, the frame intervals,
     Databricks' session table (a temporary view over its rows: no oracle line asks `sessionTable`). Under Bazel the
     differential takes 53 s (54 s before) and the round trip 65 s, both `size = medium`.

     For the switch: a `Trino` and a `Databricks` shim (`new Trino()`, `new Databricks()` in `Databases` and five core
     tests -- `TranslateTest`, `StoreWritesTest`, `CatalogGridTest`, `TempTableAsTest`, `WireTypeNamesTest`, and
     `SeedSpellingTest` for Databricks -- their simple names in refusal messages) whose every method is one seam call,
     the facts read once. No public static of either (`LEXICON`, `CAPS`) is read outside its class, no test calls a
     non-interface method of either, and neither keeps state between renders, so no new op is needed; Databricks'
     `sessionTable` is the seam's existing op. `AsOfAsPick` goes with `Trino.java`; `PivotAsGroupBy` stays Java for
     Snowflake and ClickHouse. What reads their sources moves with them: `DialectVocabularyTest`'s floor of
     `AnsiSqlRenderer` dialects (8 -> 6 after both), the regenerated `docs/dialect-capability`, and
     `PlatformNamesGuardrailTest`'s count of bare-name arms (Trino's and Databricks' date-part tables among them, a
     ceiling). The switch's gates are `//pct:pct_trino` (manual, in `//gates:heavy`: a Trino 483 coordinator the test JVM
     starts from the pinned `@embedded_trino`, no Docker) and `//pct:pct_databricks` (a cloud lane: a real warehouse,
     its credentials in `LEGENDLITE_PCT_CLOUD_PROPERTIES`).
   - **6c, done 2026-11-04: ClickHouse and BigQuery in Rust** (`rust/lite-dialect/src/clickhouse.rs`, `src/clickhouse/`
     with `ArrayJoinColumnsNamed` and `OuterJoinResidualsAsMatches`; `src/bigquery.rs`, `src/bigquery/` with
     `FoldsAsRecursiveCtes`; `PARITY.md`, `SEAM.md` §3g and §3h). Every input of the three oracles answers as Java's --
     **ClickHouse 2,643 of 2,643** distinct inputs (2,598 arms-oracle lines, 74 of the two dumps; Java's 415 refusals by
     class and message, the quantified IS_DISTINCT_FROM's `NullPointerException` among them) and **BigQuery 2,643 of
     2,643** (2,599 and 74; 444 refusals), the SQL, binds and regions exact -- and the seam answers every op as a direct
     call does (2,729 and 2,726 ops with the inline renders). BigQuery's first measurement was already 100 %,
     ClickHouse's 2,607 (its 36 ADD_INTERVAL statements, two slips in the date-range guard, fixed). Every other dialect
     stays at its floor; the typing holds unchanged (36,890 statements, 4,057,096 facts, 0 different). The three passes
     no other dialect installs are ported with their dialects (`OuterJoinResidualsAsMatches` and `FoldsAsRecursiveCtes`
     have no other user, so they live in their dialect's module); `CarrierStrategies` changes no ClickHouse query
     (native lists) and rewrites BigQuery's, and BigQuery is the first Rust dialect to bind a Float's print form. Each
     dialect's per-render state is the dialect object's own -- ClickHouse's query nesting and the root's
     correlated-subquery flag (`Cell`s), BigQuery's statement labels, markers in scope and counted MODEs (`RefCell`
     stacks) -- pushed, popped and reset where Java does, so a fresh dialect per call is exact. Three renderer hooks
     widened to refusals (`date_lit`, `timestamp_lit`: ClickHouse's dates outside 1900 to 2299; `array_type_name`:
     BigQuery's list of lists), every other dialect's output unchanged, and the base's `starsAsSourceColumns` is
     ported for MariaDB too. Unit-tested from the Java where the oracles cannot reach (`src/clickhouse/tests.rs` 10,
     `src/bigquery/tests.rs` 9, `src/seam/clickhouse_tests.rs` 5, `src/seam/bigquery_tests.rs` 5): the helpers'
     defaults, ClickHouse's `ClassCastException` of a list lambda that is no lambda (refused with Java's class and its
     message less the class-loader clause, as Trino's), BigQuery's NULL list of unknown element type (made by hand: a
     built `NullLit` is always bottom), the closed fold hoisted, the regular-expression rewrites, the literals, the
     frame offsets' overflow and the Java oddities `PARITY.md` lists. Under Bazel the differential takes 57 s (53 s
     before) and the round trip 70 s, both `size = medium`: no split needed.

     For the switch: a `ClickHouse` and a `BigQuery` shim (`new ClickHouse()`, `new BigQuery()` in `Databases`; core's
     tests construct them -- `ClickHouseDialectTest`, `BigQueryDialectTest`, `TranslateTest`, `StoreWritesTest`,
     `CatalogGridTest`, `TempTableAsTest`, `WireTypeNamesTest`, `HostOperationsTest` (ClickHouse, its refusals asserted
     to contain ` on ClickHouse is not built` by `getClass().getSimpleName()`), `SeedSpellingTest` (BigQuery) -- their
     simple names in refusal messages) whose every method is one seam call, the facts read once. No public or
     package-private static of either (`LEXICON`, `CAPS`; ClickHouse's `SETTINGS`, `CORRELATED`, `UNCORRELATED`;
     BigQuery's `onlyGroup`) is read outside its class, no test calls a non-interface method of either, and neither
     keeps state between renders, so no new op is needed. When both switch, `OuterJoinResidualsAsMatches` and
     `FoldsAsRecursiveCtes` (each its one dialect's) and `CommonSubexpressions` (BigQuery was its last Java user) go;
     with Trino and Databricks switched too, `AggregatesDeliverDouble`, `AsOfAsPick` and `UnqualifyPivotArgs` have no
     Java user left. `PivotAsGroupBy`, `RootNumericTypes` and `CheckedDefectsToLists` stay for Snowflake;
     `CarrierStrategies`, `SubstringClamp`, `ConstantKeysAsExpressions` and `ExplosionMarkers` for Snowflake and
     MariaDB; `StarExceptToColumns`, `QualifyToSubselect` and `starsAsSourceColumns` for MariaDB and MySQL. What reads
     their sources moves with them: `DialectVocabularyTest`'s floor of `AnsiSqlRenderer` dialects (its switch finder
     names `ClickHouse.reducerIn`), `CapabilityMatrix` and the regenerated `docs/dialect-capability`, and
     `PlatformNamesGuardrailTest`'s count of bare-name arms (ClickHouse's date-part table among them, a ceiling). The
     switch's gates are `//pct:pct_clickhouse` and `//pct:pct_channel_b_clickhouse` (manual, in `//gates:heavy`: a
     ClickHouse 25.8 server the test JVM starts from the pinned `@embedded_clickhouse`, no Docker) and
     `//pct:pct_bigquery` and `//pct:pct_channel_b_bigquery` (cloud lanes: a real account, its credentials in
     `LEGENDLITE_PCT_CLOUD_PROPERTIES`).
   - **6d, done 2026-11-04: Trino, Databricks, ClickHouse and BigQuery switch.** The four are shims over the Rust
     library (their names and constructors; every method one seam call; no new op, as 6b and 6c measured). Deleted with
     them, every Java class of the dialect package no main source named any more: `AggregatesDeliverDouble`,
     `AsOfAsPick`, `CommonSubexpressions`, `FoldsAsRecursiveCtes`, `OuterJoinResidualsAsMatches` and `UnqualifyPivotArgs`
     (their last users these four), and `CatalogRules`, `FoldToListReduce`, `InformationSchemaCatalog`,
     `OuterJoinSubqueryFilters`, `QuantileOrder`, `VariantEgress` and `WholePartitionOrderedSets` (dead since the DuckDB,
     H2, Postgres and SQLite switches; their tests only name them in comments). `StableScanOrder` stays: the corpus
     runner reads its firings. Guards moved (`rust/RETIRED_TESTS.md`): `DialectVocabularyTest`'s floors (dialects 8 ->
     4, function tables 15 -> 8) and the RowOrder mint list (`UnqualifyPivotArgs.java` out); `docs/dialect-capability`
     regenerated. `bazel test //...` against rust/BASELINE.tsv: 518 pass, the same 2 skipped, every baseline target at
     its baseline status. The heavy and cloud lanes (`pct_trino`, `pct_clickhouse`, `pct_databricks`, `pct_bigquery`
     and their channel B) are manual and were not run here.
   - **6e, done 2026-11-04: Snowflake in Rust** (`rust/lite-dialect/src/snowflake.rs`, `src/snowflake/`; `PARITY.md`,
     `SEAM.md` §3i). First the piece helpers six dialects had copied (`P`, `pc`, `text`, `ex`) moved to one module,
     `src/pieces.rs`: no output changed, every dialect at its floor over every oracle. Every input of the three oracles
     answers as Java's -- **Snowflake 2,645 of 2,645** distinct inputs (2,598 arms-oracle lines, 77 of the two dumps;
     Java's 374 refusals by class and message, the quantified IS_DISTINCT_FROM's `NullPointerException` among them), the
     SQL, binds and regions exact -- and the seam answers every op as a direct call does (2,733 ops with the inline
     renders). The first measurement was 2,644 (printf's `%f` piece a parenthesis short, fixed). Every other dialect
     stays at its floor; the typing holds unchanged (36,890 statements, 4,057,096 facts, 0 different). Java's per-render
     state -- `roots`, the lambda `scopes`, the lateral FLATTENs in scope and the `fresh` counter -- is the dialect
     object's (`RefCell` stacks and a `Cell`), the counter started over by each outermost query render as Java's is, so
     a fresh dialect per call is exact for every query; a lambda scope's substitutions are data written where a name is
     read, in that read's scopes, as Java's pieces are. Two finds while porting: `Snowflake.passes()` installs
     Snowflake's own nested `PivotAsGroupBy` (it shadows the package's class: an aggregate of no argument left for the
     writer, an unnamed value refused in Snowflake's words), ported as `Snowflake.PivotAsGroupBy` over the shared
     rewrite (`shared_passes::pivot_as_group_by` and its words; the package pass unchanged); and the base's
     `reduceCollection` hook passes no node type where Snowflake reads `typeOf(rc)`, so Snowflake's expression walk
     passes it (no hook widened). Unit-tested from the Java where the oracles cannot reach (`src/snowflake/tests.rs` 12,
     `src/seam/snowflake_tests.rs` 5): `list`'s and `bitOp`'s defaults, a list lambda that is no lambda (Java's
     `ClassCastException`, refused with Java's class and its message less the class-loader clause, as Trino's),
     `dateTrunc`'s three parts refused by `unit` before its own (dead) wall, the nested pivot pass, the fresh names,
     printf (`format`'s default is dead: its pattern admits s, d, f), the regular expressions, the literals, a raise in
     a tagged slot, the wire names, the facts and the pass list. Under Bazel the differential takes 57 s (57 s before)
     and the round trip 70 s (cached, its inputs unchanged), both `size = medium`.

     For the switch: a `Snowflake` shim (`new Snowflake()` in `Databases`; core's tests construct it --
     `SnowflakeDialectTest`, `TranslateTest`, `StoreWritesTest`, `CatalogGridTest`, `TempTableAsTest`,
     `WireTypeNamesTest`, `HostOperationsTest` -- its simple name in refusal messages) whose every method is one seam
     call, the facts read once. No public or package-private static (`LEXICON`, `CAPS`, the nested `PivotAsGroupBy`)
     is read outside the class, no test calls a non-interface method (they ask `render`, `wireTypeName`,
     `typingWireName` and `hostOperations`), so no new op is needed. Its one state between renders, `fresh`, needs none
     either: Java starts it over at each outermost query render; a DML render does not start it over in Java, where the
     seam's dialect per call starts at 0 -- only a DML row's cell that spells a lambda names one, the name the lambda's
     own (`PARITY.md`, "not reproduced exactly"). When Snowflake switches, `CheckedDefectsToLists` and
     `RootNumericTypes` have no Java user left, and the package's `PivotAsGroupBy.java` has none already (Snowflake's
     `passes()` names its nested class); `CarrierStrategies`, `SubstringClamp`, `ConstantKeysAsExpressions` and the
     `ExplosionMarkers` passes stay for MariaDB and MySQL (`CarrierStrategies` for MongoDB too). What reads its source
     moves with it: `DialectVocabularyTest`'s floors (concrete dialects 4 -> 3, function tables 8 -> 6, two each),
     `CodeShapeGuardrailTest`'s mutable-field allowlist entry `Snowflake.fresh` (a membership list: stale, not failing,
     once the shim has no such field), `PlatformNamesGuardrailTest`'s `BARE_NAME_ARMS_MAX` (Snowflake's date-part
     table among its count, a ceiling), the dialect-name patterns of `DialectLeakRatchetTest` and `DialectBoundaryTest`
     (names, the construction census unchanged: the shim keeps `new Snowflake()`), and the regenerated
     `docs/dialect-capability`. The switch's gates are `//pct:pct_snowflake` and `//pct:pct_channel_b_snowflake`
     (cloud lanes: a real account, its credentials in `LEGENDLITE_PCT_CLOUD_PROPERTIES`).
   - **6f, done 2026-11-04: MariaDB and MySQL in Rust** (`rust/lite-dialect/src/mariadb.rs`, `src/mariadb/`;
     `PARITY.md`, `SEAM.md` §3j and §3k). One struct, `MariaDb`, its `mysql` profile MySQL's: `MySql.java` overrides 28
     methods, 19 of them MariaDb's own extension points (`compact`, `arrayAgg`, `indexPath`, `groupRef`, `product`,
     `jsonTable`, both `jsonText`s, `jsonMember`, `booleanColumn`, `jsonIsBinary`, `correlatesDerived`,
     `windowQuantilesNative`, `groupedModesCounted`, `jsonAsText`, `twoRows`, `yearOf`, `format`, `regexpReplace`), each
     a branch in the one method that is Java's hook (as are `passes`, `stringLit`, `hugeIntLiteral`, `sessionSetup` and
     `windowCall`; its `scalarTypeName`, `formatText`, `reducer` and `call` delegate every arm). Every input of the
     three oracles answers as Java's -- **MariaDb 2,634 of 2,634** distinct inputs (2,599 arms-oracle lines, 56 of the
     two dumps; Java's 394 refusals by class and message, the IndexOutOfBoundsException of a collection's CORR,
     COVAR_SAMP and COVAR_POP over a list of structs and the quantified IS_DISTINCT_FROM's `NullPointerException` among
     them) and **MySql 2,634 of 2,634** (383 refusals), the SQL, binds and regions exact; the first measurement of each
     was already 100 %. The seam answers every op as a direct call does (2,710 ops of each with the inline renders).
     Every other dialect stays at its floor; the typing holds unchanged (36,890 statements, 4,057,096 facts, 0
     different). The arms oracle dropped no MariaDb or MySql answer (no `ClassCastException`: MariaDb refuses a lambda
     that is no lambda by name). The two passes no other dialect installs are ported with their family
     (`src/mariadb/passes_family.rs`): `WindowAggregatesAsCorrelated` (a windowed GROUP_CONCAT as a correlated subquery
     over the numbered rows of its frame) and MySQL's `WindowsComputedBelow` (a window inside an expression computed in
     a select below). Java's per-render state -- `laterals`, `asText`, `roots`, `rootSelects`, `modeCounts` -- is the
     dialect object's, pushed and popped within each `render` and `renderStatement`, so a fresh dialect per call is
     exact; the two identity maps (`rootSelects`, `asText`) are addresses of the nodes being written (`PARITY.md`,
     "Identity and state": a node a pass shared between the root and elsewhere would differ, and no pass shares one).
     Unit-tested from the Java where the oracles cannot reach (`src/mariadb/tests.rs` 21, `src/seam/mariadb_tests.rs`
     5): `bitOp`'s, `lists`' and `maps`' defaults, the cast type names no cast reaches, the non-finite Float wall,
     MySQL's seven answers behind MariaDB's `!correlatesDerived()` walls, every family hook of both, the facts and wire
     names, a root select's delivered values, a MODE and a ranked quantile no count reached,
     `ConstantKeysAsExpressions()` naming Postgres (as Java's), the RANGE frame's days, printf both ways, the
     replacements' group references, the two passes, and every seam op of both. Under Bazel the differential takes 57 s
     (57 s before) and the round trip 68 s (cached, its inputs unchanged), both `size = medium`.

     For the switch: a `MariaDb` and a `MySql` shim whose every method is one seam call, the facts read once, as H2's
     and H2Modern's -- `MariaDb` non-final with a protected constructor taking the dialect's name, and `final class
     MySql extends MariaDb` kept (the owner guard, `DialectOwnerExclusivityTest` over `DatabaseOwners`, lets a dialect's
     file name its parent's database: `MySql.java` names MariaDB). `new MariaDb()` and `new MySql()` in `Databases` and
     five core tests (`TranslateTest`, `StoreWritesTest`, `CatalogGridTest`, `TempTableAsTest`, `WireTypeNamesTest`),
     their simple names in refusal messages; no test holds a `MySql` as a `MariaDb` (all as `SqlDialect`). No public
     static of either is read outside the two classes (`LEXICON` by MySql's constructor alone, `CAPS` by none), no test
     calls a non-interface method of either, `exec.MariaDbConnector` (and `MySqlConnector`) read no dialect member, and
     neither keeps state between renders, so no new op is needed. When both switch, `WindowAggregatesAsCorrelated`,
     `WindowsComputedBelow`, `StarExceptToColumns`, `QualifyToSubselect` and the base's `starsAsSourceColumns` have no
     Java user left; `SubstringClamp`, `ConstantKeysAsExpressions` and the `ExplosionMarkers` passes keep Snowflake
     until it switches, and `CarrierStrategies` keeps MongoDB (and Snowflake). What reads their sources moves with them:
     `DialectVocabularyTest`'s floors (concrete dialects and function tables, two each), `PlatformNamesGuardrailTest`'s
     `BARE_NAME_ARMS_MAX` (a ceiling), the dialect-name patterns of `DialectLeakRatchetTest` and `DialectBoundaryTest`
     (names; the shims keep `new MariaDb()` and `new MySql()`), `CapabilityMatrix` and the regenerated
     `docs/dialect-capability`. The switch's gates are `//pct:pct_mariadb`, `//pct:pct_mysql`,
     `//pct:pct_channel_b_mariadb` and `//pct:pct_channel_b_mysql` (manual, in `//gates:heavy`: a MariaDB 11.4 and a
     MySQL 8.4 server the test JVM starts from the pinned `@embedded_mariadb` and `@embedded_mysql`, no Docker).
   - **6g, done 2026-11-04: MongoDB in Rust, the last dialect** (`rust/lite-dialect/src/mongodb.rs`, `src/mongodb/`;
     `PARITY.md`, `SEAM.md` §3l). Java's `MongoDb` with its two helpers ported as its own modules: `MongoDbPipeline`
     (`src/mongodb/pipeline.rs`: the command, a select's stages, the `$lookup` subqueries and joins, the `$group` and
     its markers, the `$setWindowFields` stages, the sort carries, the `$replaceWith` projection) and `MongoJson`
     (`src/mongodb/json.rs`), beside the `call` table (`functions.rs`), the accumulators and window outputs
     (`aggregates.rs`), the casts and long texts (`texts.rs`) and the records' `toString` the lowering-bug refusals
     embed (`java_text.rs`). Every one of `MongoDb.java`'s 50 overrides is a renderer hook (its `expr` the whole
     expression writer) or a `SqlDialect` method. Every input of the three oracles answers as Java's -- **MongoDb
     2,606 of 2,606** distinct inputs (2,598 arms-oracle lines, 15 of the two dumps; Java's 408 refusals by class and
     message, the NTH_VALUE of one argument's `IndexOutOfBoundsException` among them), the text, binds (the marker
     document `{"$legendParam": "?"}`, through the writer's existing `bind_as`/`bind_key_as`: no other dialect's output
     changed) and regions exact; **the first measurement was already 100 %**. The seam answers every op as a direct
     call does (2,673 ops with the inline renders). Every other dialect stays at its floor; the typing holds unchanged
     (36,890 statements, 4,057,096 facts, 0 different). Java's per-render state -- `scopes` (each pipeline level's
     variable aliases, flat alias, registered reads and sole alias) and `lambdaVariables` -- is the dialect object's
     (`RefCell` stacks), reset by every query render as Java's `query` resets them, a lookup's level and a lambda's
     variables popped even when what they wrap is refused (Java's `finally`), so nothing outlives a render and a
     fresh dialect per call is exact (a DDL or DML render reads neither). Java's `SqlWriter.Piece` is a closure handed
     the dialect when written; a read a stage registers owns what it writes. Java's own oddities reproduced: a source of
     no fields writes `{"_id": 0"t0": {}}` (no comma; 4 oracle lines), and `render(SqlDml)` and `renderStatement(SqlDml)`
     word a store write's refusal differently. The answer the arms oracle dropped -- a window over a grouped SUM, Java's
     `ClassCastException` -- is refused with Java's class (`CLASS_CAST`) and its message less the class-loader clause,
     as the earlier ports'. Unit-tested from the Java where the oracles cannot reach (`src/mongodb/tests.rs` 16,
     `src/seam/mongodb_tests.rs` 5): the helpers' defaults, the cast type names `variantAwareCast` takes first,
     `ddlType` (no DDL writes a column type), `structTypeName`, the nested-query and flat-join walls, `reduceArray`'s
     COUNT, the Float forms, the dropped `ClassCastException`, the JSON writer's names, keys and BSON dates, the
     insert's values, the records' text, a dialect reused after a refusal inside a lookup, the facts and the pass list,
     and every seam op. Under Bazel the differential takes 57 s (57 s before) and the round trip 70 s (cached, its
     inputs unchanged), both `size = medium`; `bazel test //rust/... //tools/guards/...` green, the lanes query empty.

     For the switch: a `MongoDb` shim (`final class MongoDb implements SqlDialect` through `RustDialects`, `new
     MongoDb()` in `Databases` and in `MongoDbPlanTest`, its simple name in refusal messages) whose every method is
     one seam call, the facts read once. No static of `MongoDb`, `MongoDbPipeline` or `MongoJson` is read outside the
     three files, no test calls a non-interface method (`MongoDbPlanTest` asks `render` of a query as a `SqlDialect`,
     `MongoDbDialectTest` plans through the compiler), and the connector (`core/src/main/mongodb`) runs the command
     text, its own `$legendParam` constant replacing the markers in order, reading no dialect class -- so no new op is
     needed. What reads the three sources moves with them: `CodeShapeGuardrailTest`'s mutable-field allowlist entry
     `MongoDbPipeline.written` (a membership list: stale, not failing; no guard names `MongoJson`), the dialect-name
     patterns of `DialectLeakRatchetTest` and `DialectBoundaryTest` (names; the shim keeps `new MongoDb()`),
     `DialectVocabularyTest`'s floors, `CapabilityMatrix` and the regenerated `docs/dialect-capability`. The switch's
     gates are `//core:mongodb_plan_test` and `//pct:pct_mongodb` (its five suites; manual, in `//gates:heavy`: the
     embedded MongoDB 8.0 the test JVM starts from `@embedded_mongodb`, no Docker).

     **When Snowflake, MariaDb, MySql and MongoDb have all switched** (measured over every main Java source by simple name, comments
     dropped, to a fixed point): the Java implementation of the dialect
     package has no main user left -- `AnsiSqlRenderer`, `SqlWriter`, `CarrierStrategies`, `PivotAsGroupBy`,
     `CheckedDefectsToLists`, `ConstantKeysAsExpressions`, `RootNumericTypes`, `SubstringClamp`, `ExplosionMarkers`,
     `StarExceptToColumns`, `Stars`, `QualifyToSubselect`, `WindowAggregatesAsCorrelated`, `WindowsComputedBelow`,
     `StoredReads`, `FloatCanonText`, `FloatPrintText` and `StableScanOrder` (with `MongoDbPipeline` and `MongoJson`)
     -- and are deleted. `StableScanOrder` keeps two test readers: the corpus runner (`spec/.../MinimalCorpusTest`, the
     corpus lanes) reads its `firings()` -- the Java pass's count plus the seam's `scanOrderFirings` through
     `RustDialects` -- which must outlive the class (the runner reading `RustDialects`' count directly), and
     `TestLaneOrderGuardrailTest` reads its file by path. `SqlWriter`'s test readers (`SqlWriterTest`, `CapabilityMatrix`, `DialectVocabularyTest`,
     `CodeShapeGuardrailTest`) and `StoredReadsTest` go with it. What stays, each with a main reader outside the
     implementation: `SqlDialect` (the planner, the driver, setup, the server, testdatagen, the shims), `RenderedStatement`
     (`planner/PlanMaker`, `ffi/RustDialect`), `DialectCapability` (`server/PureV1Api`, `driver/DatabaseJudge`,
     `judge/VerdictBatch`, `ffi/RustDialect`), `HostOperations` and `HostOperation` (`setup/ProjectData`, the ffi and
     wasm boundaries), `DdlSpelling` (`setup/Ddl`), `RawSqlBoundary` (`ExecuteOptions`), `EngineTextDialect` (the
     driver, testdatagen), `CatalogModel` and `CatalogType` (the shims, `ffi/RustDialect`, the wasm boundary),
     `WireNames` (`SqlDialect`'s default `wireTypeName`), `Lexicon` (the DuckDb shim, `RustDialects`,
     `ffi/RustDialectProvider`), `TaggedComparables` (the EngineStyleH2 shim's Tagged substitution before MirJson),
     `RustDialects` and the sixteen shims.
   - **6h, done 2026-11-04: the last switch -- every dialect is the Rust library's.** Snowflake, MariaDb, MySql (still
     `extends MariaDb`, which the owner guard needs) and MongoDb are shims over the Rust library; no new op. With them the
     Java renderer goes: `AnsiSqlRenderer`, `SqlWriter`, every remaining pass (`CarrierStrategies`, `PivotAsGroupBy`,
     `CheckedDefectsToLists`, `ConstantKeysAsExpressions`, `RootNumericTypes`, `SubstringClamp`, `ExplosionMarkers`,
     `StarExceptToColumns`, `Stars`, `QualifyToSubselect`, `WindowAggregatesAsCorrelated`, `WindowsComputedBelow`,
     `StoredReads`, `FloatCanonText`, `FloatPrintText`) and MongoDB's `MongoDbPipeline` and `MongoJson`.
     `StableScanOrder` keeps only `firings()`, the corpus runner's count, read from the seam. `com.legend.sql.dialect` is
     now the sixteen shims and what the rest of core reads: `SqlDialect`, `EngineTextDialect`, `RustDialects`,
     `RenderedStatement`, `DialectCapability`, `HostOperations`/`HostOperation`, `DdlSpelling`, `RawSqlBoundary`,
     `CatalogModel`/`CatalogType`, `WireNames`, `Lexicon`, `TaggedComparables`, `StableScanOrder` -- 32 files, where the
     phase began with 44,195 lines of Java dialect code. Retired with the Java renderer (`rust/RETIRED_TESTS.md`):
     `SqlWriterTest`, `StoredReadsTest`, `DialectVocabularyTest`, and the capability matrix's generator
     (`CapabilityMatrix`, `CapabilityReach`, their targets, `//docs:update_dialect_capability_test`);
     `docs/dialect-capability/` is restored to its last full generation and marked frozen -- the Rust dialects answer as
     that Java did. `TestLaneOrderGuardrailTest` follows the pass to Rust. `bazel test //...` against rust/BASELINE.tsv:
     517 pass, the same 2 skipped, every baseline target at its baseline status but the retired docs diff test. The
     manual heavy and cloud lanes of Snowflake, MariaDB, MySQL and MongoDB were not run here.

   **The heavy lanes, run on the last switch (2026-11-04).** Of `//gates:heavy`'s dialect lanes, those that start their
   own server on macOS pass against their committed floors: PCT and channel B on Trino (all ten), SQLite (nine of ten),
   Postgres's channel B (five) and H2's channel B relation. ClickHouse's, MariaDB's, MySQL's and MongoDB's are
   incompatible with macOS (their embedded servers are Linux's) and the cloud lanes (Snowflake, Databricks, BigQuery)
   need credentials: CI's to run. Two failed, and both fail identically on rust-port's base (`cf73e6ef7`, before any
   dialect moved) and, for the first, on the last commit SQLite rendered in Java (`9967415c2`) -- upstream defects,
   not the port's: `//pct:pct_channel_b_sqlite_essential` (332 < its pin of 333: the mixed-types `removeDuplicates`
   statement passes SQLite's 1 MB cap, `SQLITE_TOOBIG`) and `//spec:corpus_warehouse_verdict` (two tests lost --
   `testSpecialUnion_m2m2r`, `testParametrizedEnumFilter` -- "the setup has rows for a bulk loader, and the session's
   database has none"). Neither pin is touched here.

   **Phase 1's dialects are done** (2026-11-04): all sixteen render in Rust, each held to Java's every answer over the
   golden oracles (the first dump, the H2 family's, the remaining ten's, SQLite's and the eight dialects' every-arm
   oracles, the tagged engine-text query), and the full suite answered as the baseline did after each switch.

## 5. The browser keeps a frozen planner (decided 2026-11-03)

Switching DuckDB to Rust takes core's dialects out of what TeaVM can compile. Deleting the TeaVM planner would have
broken 103 test targets (DataCube 71, Studio 8, Query 5, the Python wheel and notebook, engine-client, the site, guards)
and in-browser planning in DataCube, Query and Studio; `//sdlc-server:page` compiles core too. Because the Rust
dialects render exactly as Java's, the user chose to **freeze** instead: `//wasm:planner` and `//sdlc-server:page` are
the modules TeaVM last built (at `6f61be3f0`), committed under `wasm/planner/` and `sdlc-server/page/` and served by
filegroups of the same names. All 243 tests that reach them pass on the frozen files; `//wasm:differential_test` now
holds the frozen Java module to the live JVM's answers, a differential of its own once DuckDB renders in Rust.
`//:wasm` therefore registers no action, so `CompileOnlyTest` no longer expects a TeaVM compile or a javac plugin in
that tier (`rust/RETIRED_TESTS.md`). The Rust wasm32 build replaces both modules later.

**Re-frozen 2026-11-11** (the owner's ruling 16, PHASE3_SHIM_DESIGN.md §10): after the merge of `main` at `c4a39e06d`
the module above wrote PlanJson version 19 and `main`'s host runner reads 31, so both modules are now TeaVM's build of
`//wasm:planner` and `//sdlc-server:page` on pristine `main` at `c4a39e06d`, in a scratch worktree there. SHA-256: the
planner's `classes.wasm` `34db9435ffb369479140fb762aec3bfc1618d3db8ee54b8d7c1acda323ac96fd` (was `f4b7caf0...`), the
page's `88260212440278ded0c3026acede015752e63a6735a651d6ac199c221b90ccc3` (was `392d446a...`), both runtimes
`05a76aaced9113a89533c1b6609e19dcb2a484bb7f20593f4980e0cfbb6b9787`, unchanged; the BUILD comments carry them. The
TeaVM actions were served from the build's disk cache by their keys (the output of an earlier build of the same
inputs). Compiled again with no cache, the page came out byte for byte the same; the planner did not: one function
body differs, the module's start function (TeaVM's start-up initialiser, 548 KB), in 521 bytes at the same length.
TeaVM's planner build is not byte-reproducible, so the planner's hash names the build committed, not every build of
`c4a39e06d`. PHASE2.md §4 has the rest ("Browser modules re-frozen, baseline moved").

**Re-frozen 2026-11-24** (the owner's rulings 16 and 46, PHASE3_SHIM_DESIGN.md §10; stage A, the merge of `main` at
`4dfbb5b76`): after that merge the module of 2026-11-11 wrote PlanJson version 31 where `main`'s host runner reads 51,
and lacked the exports `main`'s TypeScript calls (`snapCopyOrError`, `fileLoadOrError`, `remoteMountOrError`,
`snapStreamOrError`, `synthesizeOrError`, `outputPlanOrError`; the lite API `grammar/tsItem`), so 45 targets of
datacube, engine-client, query, site, studio and wasm were red. Both modules are now TeaVM's build of `//wasm:planner`
and `//sdlc-server:page` on pristine `main` at `4dfbb5b76`, in a checkout there; the 45 pass on them, and fail again at
the same head with the old modules put back. SHA-256: the planner's `classes.wasm`
`dc60bd41f8ea88ff0370e299146d118d41c406d724ec97cea874d2fcbf0dd192` (9,217,484 bytes; was `34db9435...`), the page's
`bc9b2a00dfdaa57b7f4ae6756ca8822836ed8b2d39bd2cec352f8fdee90abb49` (5,190,556 bytes; was `88260212...`), both runtimes
`05a76aac...`, unchanged; the BUILD comments carry them. The TeaVM actions were local action-cache hits on the outputs
that `main`'s own baseline suite (`bazel test //...` at `4dfbb5b76`, 594 of 598 targets passed, 4 skipped) built in
that checkout, so the frozen files are the ones that suite passed on. Compiled again with no cache, this time the
planner came out byte for byte the same and the page did not: its start function (300 KB) differs in 28 bytes at the
same length. So both TeaVM builds can vary in the start function alone, and each hash names the build committed.
`wasm/frozen_module_differs.json`, regenerated as on 2026-11-11, is byte for byte the file it replaces (66 inputs).

**Re-frozen 2026-12-01** (the owner's rulings 16 and 46, PHASE3_SHIM_DESIGN.md §10; stage B, the merge of `main` at
`8d6bc27c5`): after that merge the planner of 2026-11-24 wrote PlanJson version 51 where `main`'s host runner reads 61,
and lacked the lite API v1 exports `main`'s TypeScript calls (`queryParseOrError`, `queryPrintOrError`,
`queryPlanHeldOrError`, `queryTypeHeldOrError`, `modelElementsOrError`, `modelCreateClassOrError`, `tsItemOrError`, ...).
`//wasm:planner` and `//sdlc-server:page` are now TeaVM's build on pristine `main` at `8d6bc27c5` (mainB-base), beside
`//wasm:engine_planner` (`main`'s new engine module, frozen from the same checkout at the merge, B1). SHA-256: the
planner's `classes.wasm` `b9fb09813d064da633571a4a06cf5f44b0671113ff81285d67cac39a01118f76` (9,214,558 bytes; was
`dc60bd41...`), the page's `92e68f3f2f7235ef70382d5c7edc3e6aca9e33b4c33abef4efdfe021244823a5` (5,249,192 bytes; was
`bc9b2a00...`), the engine module's `3c3920d0...` (9,465,007 bytes, unchanged since B1), the three runtimes `05a76aac...`,
unchanged; the BUILD comments carry them. All three are the bytes `main`'s own suite at `8d6bc27c5` (693 of 697 targets
passed, 4 skipped) built and passed on in that checkout (its build-event digests), served again from the action cache.
Compiled again with no cache, the planner came out byte for byte the same; the engine module's start function (618 KB)
differs in 751 bytes and the page's (304 KB) in 22, at the same lengths, so each hash names the build committed. Of the
118 tests that read the three modules, 113 pass without cached results; 88 of them fail at the same head with the
planner and page of 2026-11-24 put back (their missing exports, the plan's version). The 3 others fail the same with
either: `//datacube:timeseries_sql_measure` and `:ts_examples_measure` (manual measures, failing the same on pristine
`main` at `8d6bc27c5`, "inRun, G4"), and `//core:guardrails_edge` (ten source guards the edge's upstream style's
guard fits close; no module is read). `wasm/frozen_module_differs.json`, regenerated as before, is byte for byte the
file it replaces (66 inputs; engine corpus 9,134 inputs, 9,068 matched; showcase 123 of 123; lite projects 168 of 168).

**Re-frozen 2026-12-02** (the owner's rulings 16, 46 and 51, PHASE3_SHIM_DESIGN.md §10; stage C, the merge of `main` at
`f9d7c7c530`, by the recipe below): `//wasm:planner`, `//wasm:engine_planner` and `//sdlc-server:page` are now TeaVM's
build on pristine `main` at `f9d7c7c530` (mainC-base). They are the files that checkout's `bazel-bin` held after `main`'s
own suite ran there (702 targets: 697 passed, 4 skipped, and `//spec:door_parity_corpus_h2` failed on a pin of `main`'s
own), snapshotted before any other Bazel run in it. Each digest is the one that suite's build events name. `main` added
no `teavm_wasm` target (the same seven at both merge points) and its PlanJson stays 61. Each module exports the same
names as before (52, 20 and 22), so what moved is `main`'s Java they compile (#142 to #146). SHA-256: the planner's
`classes.wasm` `6ae1bebf64fb5610f0b61770b8db0d62acc5084bc3762949bf9622ef7260100e` (9,209,132 bytes; was `b9fb0981...`),
the engine module's `7d6e26d8f7a766fe794b5693e8018a95d35d76fe34a63350bc54b6e0779847a9` (9,466,249 bytes; was
`3c3920d0...`), the page's `2bafb4aa7dae3c4ab15a1a978efd5531678ebd58673f571f2bb1bc226be31bab` (5,249,421 bytes; was
`92e68f3f...`), the three runtimes `05a76aac...`, unchanged. The BUILD comments carry them. No rebuild or no-cache compile
was made at `f9d7c7c530`, so the start-function notes above are the ones measured at `8d6bc27c5`. Of the 120 tests that
read the three modules (stage B's 118, `//compatibility/test-runner:guardrails` and
`//tools/deps:shipped_artifacts_hold_no_test_machinery_test`; two guards incompatible, as in `main`'s suite), 116 of 118
pass without cached results. Among them is `//wasm:differential_test` (69 of 69: 55 planned, 14 refused identically).
The two others fail the same with stage B's modules put back: `//datacube:timeseries_sql_measure` and
`:ts_examples_measure`, manual measures with the same "inRun, G4" refusal thrown by `engine-client/src/run-frame.ts`.
That file and both measures are byte-equal to `main`'s, and they failed the same way on `main` at `8d6bc27c5`; that
`main` fails them at `f9d7c7c530` too is inferred, not run. `wasm/frozen_module_differs.json`, regenerated as before
against the new engine module, is byte for byte the file it replaces (66 inputs, none left, none joined, no answer moved;
engine corpus 9,134 inputs, 9,068 matched; showcase 123 of 123; lite projects 168 of 168).

**Re-frozen 2026-12-08** (the owner's rulings 16, 46 and 53, PHASE3_SHIM_DESIGN.md §10; stage D, the merge of `main` at
`2a35b99442`, by the recipe below with one difference): `//wasm:planner`, `//wasm:engine_planner` and `//sdlc-server:page`
are now TeaVM's build in `main`'s own suite at `2a35b99442` (mainD-base: 697 targets, 692 passed, 4 skipped, and
`//pct:pct_channel_b_lite_postgres_standard` failed, `main`'s own). The difference: mainD-base's `bazel-bin` planner and
engine module had been rebuilt by another helper's probe before the snapshot, so all three modules were taken from the
disk cache by the digests that suite's build events name; each file's SHA-256 is its digest. `main` added no
`teavm_wasm` target (the same seven at both merge points) and its PlanJson stays 61. Each module exports the same names
as before (52, 20 and 22), so what moved is `main`'s Java they compile (#148 to #162). SHA-256: the planner's
`classes.wasm` `c293510e2145fe8efedb9edc6de785e0b8e5d81d8c24bf5e9003d2b7af65f3e8` (9,264,637 bytes; was `6ae1bebf...`),
the engine module's `03cb118f611b80d69034cdb5f3b30bb1f8b18d7aa211c517869febabfb2c3897` (9,401,180 bytes; was
`7d6e26d8...`), the page's `787f72a4d666f6fca49797091e9522ac6c5eb66c7936bc520b6f6756867b9f3d` (5,292,790 bytes; was
`2bafb4aa...`), the three runtimes `05a76aac...`, unchanged. The BUILD comments carry them. No rebuild or no-cache compile
was made at `2a35b99442`, so the start-function notes above are the ones measured at `8d6bc27c5`. Of the 121 tests that
read the three modules (stage C's 120 and `//tools/guards:inventory_test`, which reaches them as repository files; two
guards incompatible, as in `main`'s suite), 117 of 119 pass without cached results, among them `//wasm:differential_test`
(69 of 69: 55 planned, 14 refused identically). The two others are stage C's: `//datacube:timeseries_sql_measure` and
`:ts_examples_measure`, manual measures with the "inRun, G4" refusal thrown by `engine-client/src/run-frame.ts`, which
`main` has not changed since `8d6bc27c5`, where they failed the same way; `main`'s answer at `2a35b99442` is inferred, not
run. `wasm/frozen_module_differs.json`, regenerated as before against the new engine module, is byte for byte the file it
replaces (66 inputs, none left, none joined, no answer moved; engine corpus 9,134 inputs, 9,068 matched; showcase 123 of
123; lite projects 168 of 168).

**Re-frozen 2026-12-20** (the owner's rulings 16, 46 and 53, PHASE3_SHIM_DESIGN.md §10; stage E, the merge of `main` at
`5947f98e7b`, by stage D's way): `//wasm:planner`, `//wasm:engine_planner` and `//sdlc-server:page` are now TeaVM's
build in `main`'s own suite at `5947f98e7b` (713 passed, 5 skipped), taken from the disk cache by the digests that
suite's build events name (mainE-base's `bazel-bin` had been rebuilt by a probe); each file's SHA-256 is its digest.
`main` added no `teavm_wasm` target (the same seven at both merge points); its PlanJson moved 61 -> 62. The engine module
and the page export the same names in the same order as before (20 and 22), the planner the same 52 names
(`teavm.stringToJs` one place later), so what moved is `main`'s Java they compile. SHA-256: the planner's `classes.wasm`
`ce163eecf722044b5b6358cbd4ab7fc26c515d1c78140a2513be05f2aeef1f71` (9,510,644 bytes; was `c293510e...`), the engine
module's `8a36aefe43785a68c4e11744ff03f46ddc72be99caae11a0aa8a8d65c423161c` (9,659,259 bytes; was `03cb118f...`), the
page's `7a44cb314c36f72e4ae207a800e43143a0ac90b917e5a4a4a8de37dc3e499d60` (5,393,648 bytes; was `787f72a4...`), the
three runtimes `05a76aac...`, unchanged. The BUILD comments carry them; snapshot and README in
`port-scratch/mergeE/wasm_snapshot/`. No rebuild or no-cache compile was made at `5947f98e7b`. Of the 126 tests that read
the three modules (two guards incompatible, as in `main`'s suite), 124 of 124 pass without cached results, among them
`//wasm:differential_test` (69 of 69: 55 planned, 14 refused identically) and stage C's two manual measures
`//datacube:timeseries_sql_measure` and `:ts_examples_measure`, which failed at stage D and pass now.
`wasm/frozen_module_differs.json`, regenerated by the emptied round trip against the new engine module, is byte for byte
the file it replaces (61 inputs since stage J's J3, none left, none joined, no answer moved; engine corpus 9,134 inputs,
9,073 matched; showcase 123 of 123; lite projects 168 of 168).

**How the next merge of `main` re-derives the three modules** (stage B's recipe, 2026-12-01; the port cannot build them:
TeaVM cannot compile core's Rust-backed dialects): in a pristine checkout of the merged `main` commit, after `main`'s own
suite has run there, snapshot `bazel-bin/{wasm/planner,wasm/engine_planner,sdlc-server/page}/{classes.wasm,
wasm-gc-module-runtime.js}` before any other Bazel run in it, check each digest against that suite's build events (a
cached rebuild must give the same bytes; never freeze a fresh compile, TeaVM's start function varies), check `main` added
no other `teavm_wasm` target that reaches core (one that does is frozen as the engine module was), copy the files (mode
644) into the port's three directories with their SHA-256s in the BUILD comments, regenerate
`wasm/frozen_module_differs.json` with the round-trip test, and run the targets that read the modules.

## 6. CI, emulated locally (2026-11-04)

The user ruled out a CI run on the branch: `tools/ci-local` runs `gates-run.yml`'s lanes here instead -- macOS
natively, Linux in a container of CI's runner (its README). The first Linux arm64 run, all fifteen lanes with CI's
Linux job's flags, found three defects of the port, each fixed before landing:

- **The wheel's glibc floor.** `liblite_ffi.so` names glibc 2.25 (Rust's standard library's weak `getrandom`), past
  the `manylinux_2_17` tag. The user ruled the tag up to `manylinux_2_25`; `//python:wheel_test` holds it to the most
  any library in the wheel needs (`rust/RETIRED_TESTS.md`).
- **Bazel 10's check** (`--config=bazel10`, the product lane): `zstd_decompress` names its toolchain on its action.
- **The unlisted platform (A25, the product lane).** `//rust/lite-ffi:lite_ffi` failed toolchain resolution for
  `//tools/platforms:unlisted_test`; it now says the platforms a Rust toolchain is registered for. A consequence the
  port makes: core's JVM reaches the library through `//core:ffi`, so on a platform without a Rust toolchain it is
  skipped with it -- before the port it built anywhere Java runs. The user accepted this (2026-11-05): the Java goes
  at the end of the port, and the six platforms are already the shipped set; no Rust toolchain is added for others.

Everything else passed but for what this machine cannot judge: the warehouse's GraalVM native image segfaults under
Docker Desktop (as it does on `cf73e6ef7`, before the port), failing the six tests that start it, and three browser
tests crashed four at a time in the VM's 10 GB and passed alone.
