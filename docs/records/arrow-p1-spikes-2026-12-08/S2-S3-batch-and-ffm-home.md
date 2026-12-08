# Spikes S2 and S3 of the Arrow data path: where the batch's buffers and the FFM downcalls live (2026-12-08)

MEASURE ONLY: nothing here lands. Branch `claude/arrow-p1-s2-s3`, cut from `841c5bf3e4`; the plan is
`docs/ARROW_DATA_PATH_PLAN_2026_12_06.md` (P1, section 5's decisions 1 and 3, section 6's guard edits). Measured on
macOS arm64 (one machine), Bazel through the session's wrapper (`bz.sh`, `--jobs=4 --local_test_jobs=2`), JDK 25 at
run time, bytecode 21. Commits: `5a11028ccb` (S2's code), `1e8c590583` (S2's one guard row), `32d84cf250` (S3 and this record), and a docs-only commit after it
that scopes three of this record's claims to what was measured.

## 1. The questions and their pass lines (the plan's P1 table, verbatim)

| Spike | Question | Pass |
|---|---|---|
| S2 | Can `Batch` expose its representation through an accessor in `//core:result` (buffers as `ByteBuffer`, no FFM type) whose Arrow-backed implementation lives exec-side? `//core:result` compiles into `//wasm:planner` (TeaVM) and `//native:compiler`, and the 2026-10-26 ruling keeps an Arrow-backed batch out of both | Both build, with no Arrow-backed class reachable in either; the exec-side implementation passes `//core:arrow_writer_test` |
| S3 | Where do FFM downcalls live under `REFLECTION_BANNED`? Build `//adbc` outside the judged jars; exec's glue in `com.legend.exec` (`core/src/main/adbc`, MongoDB's shape) calls it through plain methods | `//core:guardrails` and `//compatibility/test-runner:guardrails` green, every guard edit listed with its reason |

## 2. Verdicts

- **S2: PASS.** `//wasm:planner`, `//wasm:engine_planner` and `//native:compiler` build; no exec class is on any of
  their classpaths, so the Arrow-backed batch cannot be reached in them (section 3.3); `//core:arrow_writer_test`
  passes with the exec-side implementation (14 tests, 3 new). One guard row (section 3.4).
- **S3: PASS, with the guard edits of section 4.4** (seven, one of them a loosened rule) and the coverage gaps of
  section 4.6. `//core:guardrails`, `//core:census`, `//core:guardrails_edge` and
  `//compatibility/test-runner:guardrails` are green; DuckDB's ADBC driver is initialized through the binding and
  through exec's glue.

## 3. S2: the batch's representation behind an accessor

### 3.1 What was built (`5a11028ccb`)

- `result.Batch` stays the one batch type and stays `final`. What it holds is behind one accessor,
  `Batch.Representation` (a public nested interface: `isNull`, `get`, `tag`, `arrowColumns`); today's vectors are one
  private implementation (`Vectors`, whose `arrowColumns()` is null). `Batch.ArrowColumn(kind, nodes, buffers)`
  carries the writer's own `ArrowWriter.Kind`, the field nodes (length, null count) and `java.nio.ByteBuffer`s: no
  FFM type and no exec type in `//core:result`. `Batch.of(columns, size, representation)` builds one.
- `result.ArrowWriter.batch()`: a batch that holds Arrow buffers is framed as they are (`framed`); a column whose
  buffers are not its schema's kind is refused by name ("its batch holds K buffers and its schema announced K2; a
  batch's buffers are framed as they are, never converted"). Each buffer is copied once into the IPC body
  (`bytes()`): not zero-copy.
- `exec.ArrowBackedBatch implements Batch.Representation`, exec-side: int64, float64, bool and utf8 only; another
  kind, a kind other than `ArrowWriter.kind(column)`, a node count or length, a buffer count, a short values or text
  buffer, each refused by name. Its cells are the carriers the JDBC session hands (`Long`, `Double`, `Boolean`,
  `String`); it computes and compares nothing; `tag` refuses (no tagged slots).
- Three tests in `ArrowWriterTest`: an Arrow-backed batch of the four kinds (one row all null) reads the same rows
  through the accessor and writes byte-identical IPC, JSON and CSV to the vector batch of the same rows, which
  pyarrow reads equal (`arrow_matches_rows`); a representation whose every cell read throws still writes the same
  bytes (the writer frames, never reads a cell); buffers of another kind are refused, by the writer and by
  `ArrowBackedBatch`.

### 3.2 Commands and results

| # | Command | Result |
|---|---|---|
| 1 | `bz.sh build //wasm:planner //wasm:engine_planner //native:compiler --jobs=4` on `841c5bf3e4` | green, 63 s (baseline artifacts kept) |
| 2 | the same on S2 | green, 55 s |
| 3 | `bz.sh test //core:arrow_writer_test --jobs=4 --local_test_jobs=2 --test_output=errors` | PASSED, 14 tests. The pyarrow judge was checked once on a garbage stream: it exits 1 (`ArrowInvalid`), so it judges |
| 4 | `bz.sh query "deps(//wasm:planner) intersect //core:exec"`, and for `//wasm:engine_planner`, `//native:compiler` | empty, all three; `//core:result` is in all three |
| 5 | the classpaths of the compile actions: TeaVM's (62 and 66 jars), native-image's `-cp` (40 entries, `bz.sh aquery 'mnemonic("NativeImage.*", //native:compiler)'`), each jar listed for `com/legend/exec/` | no `com/legend/exec/` class in any; `ArrowBackedBatch` is in `libexec.jar` alone; `libresult.jar` holds `Batch$Representation` |
| 6 | the artifacts, baseline against S2 | `planner.classes.wasm` byte-identical (9,264,637 B); `engine_planner.classes.wasm` +136 B (9,402,011 to 9,402,147); native-image: 14,261 types, 20,688 fields, 61,803 methods reachable, before and after (`Batch`'s four new nested types would add types were `Batch` reachable); `libcompiler.dylib` 32 B smaller (78,057,376 to 78,057,344), not byte-identical |
| 7 | the guard round of section 3.4 | one objection, answered by a register row |

**A surprise (row 6):** `ArrowWriter` is reachable in `//wasm:engine_planner` (legend-engine's Arrow answer), so the
writer's new branch (`ByteBuffer.duplicate`, `get(byte[])`) is compiled by TeaVM there; it built, and its 136 bytes
are that branch. The accessor (`Batch.Representation`, `ArrowColumn`) is in the module; no Arrow-backed class is, as
none is on its classpath. Searching the artifacts for class names was not used as evidence (`com.legend.exec` is a
prefix of `com.legend.executionplan`).

### 3.3 Why the Arrow-backed batch is unreachable in both, from build outputs

The proof is the classpath (rows 4 and 5): the TeaVM and native-image actions are given no `//core:exec` jar, so no
class of it, `ArrowBackedBatch` included, can be compiled into either. The artifacts (row 6) agree: the planner's
module is byte-identical and the native image's reachable counts are unchanged.

### 3.4 The guards that judged S2

Round, `--keep_going`: `bz.sh test //core:guardrails //core:census //core:guardrails_edge
//compatibility/test-runner:guardrails //tools/deps:core_layering_test //tools/deps:arrow_closure_test`.

- **Objected, one:** `//core:census`, `JavaEvalLedgerTest.theFunnelPackagesAreClosedRegisters`:
  `com.legend.exec.ArrowBackedBatch` an unregistered exec class. Edit: a dated row in `EXEC_CLASSES`
  (`1e8c590583`). **A register entry.** Green since (S3's rounds 2 and 3).
- **Passed unchanged:** `ArchitectureTest` (98 in `//core:guardrails_edge`, 29 in the system target; exec reaches
  `result`, which `EXEC_MAY_REACH` allows), `WriterCarriageGuardTest` and `CodeShapeGuardrailTest`
  (`//core:guardrails`), `SystemArchitectureTest` (64; `Batch` stays final, so `CALLER_INTERFACES`'s data rule is
  unaffected), `OneSeamLedgerTest` (3; only core classes implement `Representation`, so it is no hook),
  `CoreContractLedgerTest`, `EdgeOnlyMembersTest`, `//tools/deps:core_layering_test` and `arrow_closure_test` (no
  BUILD dependency changed, so `tools/deps/core-layers.txt` needs no line).

## 4. S3: where the FFM downcalls live

### 4.1 What was built (`32d84cf250`)

- **`//adbc`** (`adbc/BUILD.bazel`, package `com.legend.adbc`, visible to `//core` alone): `DuckDbAdbc` loads DuckDB's
  native library (taken out of the pinned `@duckdb_jdbc` 1.5.6.0 jar by the warehouse's `jar_entry` rule, never at
  run time), downcalls `duckdb_adbc_init(ADBC_VERSION_1_1_0, driver, error)` into a zeroed `struct AdbcDriver` (58
  pointers) and `struct AdbcError` (48 bytes), counts the entry points set, and calls the table's `release` where it
  sets one. Its public surface is JDK-typed: `Init init(Path)`, `Init` a record of `int`s, a `List<Integer>` and a
  `String`.
- **`//core:adbc_glue`** (`core/src/main/adbc/com/legend/exec/DuckDbAdbcDriver.java`, package `com.legend.exec`):
  `int entryPoints(Path library)`, refused by name unless the initialization answered OK, set entry points, and any
  release it set answered OK. On `//core:product_jars` and `//core:core_jars` (as `:mongodb_connector` is);
  `//adbc` is on neither (`transitive = False`). Its class file names no `java.lang.foreign` type and no
  `MethodHandle` (`javap -v`): its `java.lang.invoke` entries are javac's string-concatenation bootstrap
  (`StringConcatFactory`, `MethodHandles$Lookup`), as in every judged class that joins strings.
- **`//adbc:adbc_test`**, two tests, through the binding and through the glue.

**Measured:** `Init[status=0, entryPoints=54, unset=[28], releaseStatus=-1, message=]`. DuckDB 1.5.6.0's driver
answers OK for ADBC 1.1.0 and sets 54 of the 55 entry points; slot 28 is `StatementSetSubstraitPlan` (the member
order of `adbc.h`, apache/arrow-adbc `c/include/arrow-adbc/adbc.h`, read 2026-12-08). Its table sets no `release`
(whether ADBC lets a driver leave it null was not checked against the specification or the driver manager); the
test pins it, so a bump that changes it is seen. A bug of the
binding found on the way: `AdbcError`'s padding after SQLSTATE is 7 bytes, not 3 (FFM refused the first layout:
"Invalid alignment constraint for member layout: a8(release)").

### 4.2 Commands and results

| # | Command | Result |
|---|---|---|
| 1 | `bz.sh test //adbc:adbc_test --jobs=4 --local_test_jobs=2 --test_output=errors` | refused at analysis by `tools/deps/pools.bzl` (edit 1) |
| 2 | the same | the binding's layout bug (above), fixed |
| 3 | the same | the table's `release` was null; the binding records it, the glue accepts no release (`NO_RELEASE`) |
| 4 | the same | PASSED, 2 tests |
| 5 | the same with `--enable-native-access=ALL-UNNAMED` taken out of the target | PASSED, with JDK 25's four warnings (section 4.5) |
| 6 | the round: `bz.sh test //core:guardrails //core:census //core:guardrails_edge //compatibility/test-runner:guardrails //tools/deps:core_layering_test //tools/deps:arrow_closure_test //adbc:adbc_test --jobs=4 --local_test_jobs=2 --test_output=errors --keep_going`, no guard edited but `pools.bzl` | 5 of 7 targets failed, six tests in all: objections 2 to 6 of section 4.4 (objection 5 twice, in the core and in the system target) |
| 7 | the same round after edits 2 to 6 | 7 of 7 PASSED (`//compatibility/test-runner:guardrails` 133 s, `//core:census` 13 s, `//core:guardrails` 18 s, `//core:guardrails_edge` 19 s; `core_layering_test` from cache: section 4.6) |
| 8 | `bz.sh query 'rdeps(//..., //core:core_jars + //core:product_jars + //core:adbc_glue, 2)'` | the readers of the changed jar lists: the guard targets above, `guard_classpaths`, `guard_markdown`, `//core:product_test_targets_closure`, `//gates:checks` |
| 9 | CI's lane guard, run locally: `bz.sh query 'tests(//...) except tests(//gates:lanes) except tests(//gates:heavy)'` | `//adbc:adbc_test`: in no lane (edit 7) |
| 10 | CONTROL: `//adbc` put on `//core:core_jars` for one run, `bz.sh test //compatibility/test-runner:guardrails` | FAILED, as expected: `reflectionIsBannedInProduction` names `DuckDbAdbc.init`'s two `MethodHandle.invokeExact` calls (lines 94 and 110), and no other rule of the target objects. Reverted |
| 11 | the confirming round, on the final tree: row 6's targets plus `//core:arrow_writer_test`, `//test-runner:guardrails`, `//tools/guards:inventory_test`, `//tools/guards:compile_only_test`, `//tools/guards:classpath_test`, `//tools/guards:markdown_inputs_test`, `//tools/deps:core_tests_reach_no_test_machinery_test`, `//tools/deps:core_closure_test`, `//tools/deps:shipped_artifacts_hold_no_test_machinery_test`, `//tools/deps:pools_list_test` | 15 of 15 run PASSED (`//compatibility/test-runner:guardrails` 130.5 s, `//core:census` 12.2 s, `//core:guardrails` 17.2 s, `//core:guardrails_edge` 18.5 s; six from cache). `classpath_test` and `markdown_inputs_test` were not analyzed: on macOS they are incompatible through `//core:product_raise_probe`, which this branch does not change (no line of its diff names it); CI runs them on Linux. Then row 9's query is empty, and `//adbc:adbc_test` passes after comment-only edits |
| 12 | on `32d84cf250`: `bz.sh test //tools/guards/... //core:guardrails //core:census //core:guardrails_edge //compatibility/test-runner:guardrails --keep_going` | the four guard targets `(cached) PASSED` (the edits after row 11 changed no guard input); `//tools/guards`: 11 PASSED (`ci_scripts`, `compile_only`, `edge_normalize`, `host_sql`, `inventory`, `locks`, `planned_sql`, `shrink_only_test`, `workflows`, and the two above), `classpath_test` and `markdown_inputs_test` SKIPPED (incompatible on macOS) |

### 4.3 Where the downcalls live, and why

`REFLECTION_BANNED` (`ArchitectureTest`, run as the system target's `reflectionIsBannedInProduction` over core, the
hosts' doors and the edge) refuses any dependency on `java.lang.invoke..` outside `com.legend.edge..` and
`com.legend.compat..`, and a downcall is a `MethodHandle`. So the binding stands outside the judged jars, as the
warehouse's DuckDB binding does, and the glue inside them calls it through JDK types. Measured, not only read (row 10): with `//adbc` on the judged jars for one run, the rule names the binding's two `MethodHandle.invokeExact` calls and nothing else (the system target alone: the
core's guard targets were not run with the binding judged). The `Linker.downcallHandle` that returns each handle, the library lookup and every `java.lang.foreign` use pass it: the rule bans `java.lang.invoke..` and `java.lang.reflect..`, not `java.lang.foreign..`. So a binding inside the judged jars needs an entry in `REFLECTION_BANNED`, the pardon its text refuses.

Rejected: the binding in package `com.legend.exec` inside `//adbc` (a split package). It would pass
`EXEC_MAY_REACH` without an edit only by hiding the reach: stuffing to dodge the rule (G4).

### 4.4 Every guard edit, with its reason

| # | Guard (target) | What it said | The smallest edit | Kind |
|---|---|---|---|---|
| 1 | `tools/deps/pools.bzl`, `POOL_USERS` (analysis of `//adbc:tests_lib`) | "//adbc:tests_lib depends on @maven_test, which only //compatibility/test-runner, //core, ... may use (tools/deps/pools.bzl, Bazel workplan P1-25): add it there, with the reason, if it really needs those jars" | `"adbc"` among `maven_test`'s users, dated | register entry |
| 2 | `CoreLayeringTest.everyCoreLibraryDependsOnExactlyItsListedLayers` (`//tools/deps:core_layering_test`) | "//core:adbc_glue is a library with no line in tools/deps/core-layers.txt (add its allowed layers, or name it in core/BUILD.bazel's not_layers with why)" | a `not_layers` entry with its reason, as `mongodb_connector`'s | register entry in form; in effect it exempts the library from the layering policy (section 4.6) |
| 3 | `NoEagerTypeReferencesTest.noForbiddenTypeFieldsOutsideAllowlist` (`//core:guardrails`) | "com.legend.exec.AdbcDrivers : does not load (java.lang.ClassNotFoundException ...) -- the guard cannot check it" | `:adbc_glue` on `//core:guardrails`'s `runtime_deps`, as `:mongodb_connector` is | register entry (a classpath row) |
| 4 | `ArchitectureTest.execReachesNoPlanning` (`//core:guardrails_edge`) | "the runtime reaches planning (the wall, D72): move the work to the plan side or the driver, or carry the fact in the plan records -- {AdbcDrivers=[com.legend.adbc.DuckDbAdbc]}" | `com.legend.adbc` in `EXEC_MAY_REACH`, dated (the plan's section 6 named this row) | **a loosened rule**: an allowlist widened by one package, for every exec class, not the glue alone. A narrower edit exists and was not tried: a pin of the one reach (`DuckDbAdbcDriver` to `com.legend.adbc`), class by class |
| 5 | `DialectLeakRatchetTest.noDatabaseIsNamedOutsideItsOwners` (`//core:census`) and its system twin `SystemDialectLeakRatchetTest` (`//compatibility/test-runner:guardrails`) | "a database named outside its owners (DatabaseOwners: a dialect, a connector, a test backend, an input language, the registries) -- move the decision into its owner: [core/src/main/adbc/com/legend/exec/AdbcDrivers.java product-name 6]" | `core/src/main/adbc/` an owner's source set in `DatabaseOwners.of`, beside `core/src/main/mongodb/`, dated | register entry. **Plus a code change the guard forced (not a guard edit):** the glue renamed `AdbcDrivers` to `DuckDbAdbcDriver`, so it owns the one database it names (its method `duckDbEntryPoints` to `entryPoints`) |
| 6 | `SystemArchitectureTest.staticStateIsConstantOrRegistered` (`//compatibility/test-runner:guardrails`) | "com.legend.exec.AdbcDrivers cannot be loaded on the test's classpath (java.lang.ClassNotFoundException ...): put its library on the runtime classpath, or its static state is judged by no one" | `//core:adbc_glue` on `:jars_runtime`, as `//core:mongodb_connector` is | register entry (a classpath row) |
| 7 | CI's lane guard (`gates/BUILD.bazel`'s header; CI's product job) | `//adbc:adbc_test` in no lane | `//adbc:adbc_test` in `//gates:core`, dated | register entry |

S2's one edit (`JavaEvalLedgerTest.EXEC_CLASSES`, section 3.4) is the eighth. Build edits that are not guards:
`//core:adbc_glue` itself, and `:adbc_glue` on `//core:product_jars` and `//core:core_jars`.

**Against the plan's section 6:**

| Section 6's row | Fired? |
|---|---|
| `core-layers.txt`, `CoreLayeringTest` | yes (edit 2) |
| `ArchitectureTest.EXEC_MAY_REACH` | yes (edit 4) |
| `SESSION_SEAM`, `execPluginsAreExecClasses`, `ServiceLoaderSitesTest.PROVIDERS` | not exercised: the spike has no `Statements` and no provider |
| `SystemArchitectureTest.PRODUCT_LIBRARIES` | no: `theImportIsEveryProductLibrary` checks that each LISTED library is imported, not that each library is listed; the glue is judged unlisted |
| `JavaEvalLedgerTest` `EXEC_CLASSES` | yes for S2's `ArrowBackedBatch`; no for the glue: its scan reads `core/src/main/java/com/legend/exec` alone (section 4.6) |
| `WriterCarriageGuardTest.REGISTERED`, `CodeShapeGuardrailTest.MUTABLE_FIELD_ALLOWLIST` | no |
| `CoreClosureTest.DRIVER_JARS` | no: the glue is on the judged jar lists, not on `//core:drivers`, so no jar joined the drivers' closure |
| `OneSeamLedgerTest`, `CALLER_INTERFACES`, `CoreContractLedgerTest` | no, as predicted |
| not predicted | edits 1, 3, 5, 6 and 7 |

### 4.5 Native access

- **The tests:** `--enable-native-access=ALL-UNNAMED` in `//adbc:adbc_test`'s `jvm_flags`, as the warehouse's tests
  carry it. Without it JDK 25 runs the downcalls and the tests pass, printing four warnings, the first "WARNING: A
  restricted method in java.lang.foreign.SymbolLookup has been called" and the last "Restricted methods will be
  blocked in a future release unless native access is enabled".
- **The server:** `//core:server` is a `legend_java_binary`, which passes its arguments to `java_binary`. `bazel run
  //core:server` would take `jvm_flags = ["--enable-native-access=ALL-UNNAMED"]` (as `//warehouse:server` does); the
  shipped `server_deploy.jar`, run with `java -jar`, needs the manifest attribute `Enable-Native-Access: ALL-UNNAMED`
  (JDK 22 and later, executable jars only), through `java_binary`'s `deploy_manifest_lines`, which no target in the
  repository uses yet. Neither was built here; any other launcher (images, scripts) was not surveyed.
- **No guard watches JVM flags.** The one check on them is `tools/junit/defs.bzl`'s refusal of `-Xmx` in a
  `junit_test`'s `jvm_flags`; nothing requires or forbids `--enable-native-access`, or ties it to the modules that call
  restricted methods.

### 4.6 What the existing guards do not see (G9: unseen is not compliant)

- **`//adbc` is read by no ArchUnit rule and no census source scan.** By design it is on no judged jar list; and it
  is not among the census's sources (`_CENSUS_READS` has no `adbc/`), so the DuckDB names in `DuckDbAdbc` count
  nowhere. (It calls `guards_package()`, so `//tools/guards`' content tests read its files: those that run on macOS
  passed, row 12.)
- **`core/src/main/adbc` is missed by two source scans:** `JavaEvalLedgerTest`'s exec register (it reads
  `core/src/main/java/com/legend/exec`; it refused S2's `ArrowBackedBatch` and not the glue) and
  `WriterCarriageGuardTest.EXEC` (the exec folders of `core/src/main/java`, `mongodb`, `duckdb` and `postgres`).
  `JdbcSurfaceCensusTest`'s roots take all of `core/src`, the glue included; `adbc/` is outside them.
- **Edit 2 exempts the glue's library from the layering policy entirely:** with `adbc_glue` in `not_layers`, no
  query is made for it, and `//tools/deps:core_layering_test` ran from cache after the edit (its inputs equal the
  baseline's). The glue's edge to `//adbc`, and any edge it grows, is judged by nothing.
- **`tools/deps/jars_table.bzl`'s users are checked on Java dependencies alone** (`check_pool_use`):
  `//adbc:duckdb_library` takes DuckDB's library out of `@duckdb_jdbc` through `jar_entry`, `adbc` is not among that
  jar's users, and nothing objected.
- **No rule bans `java.lang.foreign` as such.** `REFLECTION_BANNED` names `java.lang.invoke..` and
  `java.lang.reflect..`. In the control run (row 10) no rule of the system target objected to the binding's library
  lookup, its native memory or its `downcallHandle`, only to the two `invokeExact` calls; the core's guard targets were
  not run with the binding judged.
- **`REFLECTION_BANNED` does not read invokedynamic bootstraps:** every judged class that joins strings names
  `java.lang.invoke` in its constant pool and passes. Only a dependency the rule's importer sees (a type in a
  signature, a call, a field) is judged.

## 5. Draft decisions (the plan's section 5 style)

**Decision 1, how Arrow buffers reach the writers: PROPOSED 2026-12-08 by the contributor ("Propose S2's shape"), awaiting the owner's ruling
(2026-12-08, from spike S2).** `result.Batch` stays the one batch type, and final; what it holds is behind one
accessor in `//core:result`, `Batch.Representation`, whose Arrow-backed form hands the writer `Batch.ArrowColumn`s:
the writer's own kind, the field nodes and `ByteBuffer`s, no FFM type and no exec type. The Arrow-backed
implementation lives exec-side (`com.legend.exec.ArrowBackedBatch`); `ArrowWriter` frames its buffers as they are and
refuses by name a column whose buffers are not its schema's kind, never converting; JSON and CSV read the same batch
through the cell accessor, unchanged; no second sink. The 2026-10-26 ruling's "never in the compiler or the native
image" is kept, and S2 measured it from build outputs (no exec jar on either classpath; the wasm planner
byte-identical; the native image's reachable counts unchanged). Its "never the default" is lifted per database only:
a database's connection data takes its Arrow route once its lanes pass at JDBC's counts. Open with it: the writer's
framing branch (no Arrow-backed class) compiles into `//wasm:engine_planner`, where `ArrowWriter` is reachable;
whether the ruling's "never in the compiler" covers that branch is the owner's question. And
`Representation` is a public, open interface (Java cannot seal it across packages); today only core classes
implement it, so `OneSeamLedgerTest` counts no hook, and a guard that only `exec` and `result` implement it would hold
that.

**Decision 3, where FFM downcalls live: PROPOSED 2026-12-08 by the contributor ("S3's home, narrowed": exec's reach into
`//adbc` pinned to the glue's own classes, not `com.legend.adbc` opened to every exec class), awaiting the owner's ruling (2026-12-08, from
spike S3).** The downcalls live in a module of their own, `//adbc` (package `com.legend.adbc`), outside every jar list
the core's and the system's guards judge, so `REFLECTION_BANNED` stays as written, "no pardons", with no entry (S3
measured the other home: on the judged jars the binding fails the rule on its two `invokeExact` calls). Exec's
glue lives in `com.legend.exec` in MongoDB's shape (`core/src/main/adbc`, `//core:adbc_glue`, on the judged jars) and
calls the binding through plain methods of JDK types. Its cost is two widenings, each a dated row:
`ArchitectureTest.EXEC_MAY_REACH` gains `com.legend.adbc` (for every exec class; a class-level pin of the glue's one
reach would be narrower), and `DatabaseOwners` gains
`core/src/main/adbc/` as an owner's source set. Since no ArchUnit rule and no census scan reads `//adbc`, the decision carries guards
of its own (P2 item 6), each with a planted violator: `java.lang.foreign` and method handles only in `//adbc` (and the
warehouse's binding), measured over every main jar; `//adbc`'s public signatures JDK-typed; the glue's library given a
`core-layers.txt` line, not a `not_layers` exemption; the census's source scans extended to `core/src/main/adbc`; and
`--enable-native-access=ALL-UNNAMED` on every JVM that loads `//adbc` (the server's run target and its deploy jar's
manifest), which no guard watches today.

## 6. NOT verified

- **S2:** kinds other than int64, float64, bool and utf8 (date, timestamp, decimal, nested, the tagged slots); a
  buffer with a non-zero offset; a null count that disagrees with the validity bitmap; zero-copy framing (the writer
  copies each buffer once); buffers that came from native memory (the tests' are direct `ByteBuffer`s filled in Java);
  dictionary encoding; a reader other than pyarrow (the browser's fzstd and Arrow JS).
- **S3:** any ADBC call beyond the driver's initialization (database, connection, statement, `ArrowArrayStream`, an
  array's release: S1's question); the binding's release downcall (DuckDB sets none, so it never ran); threads;
  Linux and Windows (built and run on macOS arm64 alone; the other platforms' library names are mapped, not tried); the
  server's native access (no deploy jar built); the shipped-closure guards judged nothing new (they ran from cache:
  nothing ships the glue, only the tests' targets carry it); `//tools/guards:classpath_test` and
  `markdown_inputs_test` (incompatible on macOS).
- **Both:** `//:generated` (73 diff tests of generated files, most re-derived from the product S2 changed) and the
  rest of `//gates:checks`; the full round, CI, the database lanes, and an independent audit.

## 7. A draft `docs/GATES.md` entry (not added; the 2026-12-07 entry's style)

```
## 2026-12-08 — The Arrow data path's spikes S2 and S3: the batch's buffers behind an accessor, the FFM downcalls in a module of their own

Branch `claude/arrow-p1-s2-s3` (measure only; nothing landed); the plan `docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`
(P1); the record `docs/records/arrow-p1-spikes-2026-12-08/S2-S3-batch-and-ffm-home.md`. Proposed by the contributor
2026-12-08, each awaiting the owner's ruling: decision 1 (an accessor on `Batch`, its Arrow-backed implementation
exec-side, no second sink) and decision 3 (the downcalls in `//adbc`, outside the judged jars; exec's glue in
`com.legend.exec`).
- **S2, PASS.** `result.Batch` holds a `Batch.Representation` (`ByteBuffer`s, the writer's kinds; no FFM or exec
  type); `exec.ArrowBackedBatch` holds int64, float64, bool and utf8 buffers, any other kind refused by name;
  `ArrowWriter` frames such a batch's buffers as they are (one copy each). `//core:arrow_writer_test` green (14, 3
  new: the same IPC, JSON and CSV bytes as the vector batch, pyarrow equal; the writer reads no cell; another kind
  refused). `//wasm:planner`, `//wasm:engine_planner` and `//native:compiler` build with no exec jar on their
  classpaths; the planner's module byte-identical, the engine planner's 136 bytes larger (`ArrowWriter` is reachable
  there), the native image's reachable types, fields and methods unchanged (14,261, 20,688, 61,803). One guard row:
  `JavaEvalLedgerTest.EXEC_CLASSES`.
- **S3, PASS.** `//adbc` downcalls DuckDB 1.5.6.0's `duckdb_adbc_init` from the pinned JDBC jar's library: OK for
  ADBC 1.1.0, 54 of 55 entry points (not `StatementSetSubstraitPlan`), no `release` in its table; through
  `com.legend.exec.DuckDbAdbcDriver` (`core/src/main/adbc`) the same. `//core:guardrails`, `//core:census`,
  `//core:guardrails_edge` and `//compatibility/test-runner:guardrails` green after seven edits: `pools.bzl`'s
  `maven_test` users; a `not_layers` entry; the glue on two guard classpaths; `DatabaseOwners`' source sets (and the
  glue named for DuckDB); `//gates:core`; and one loosened rule, `EXEC_MAY_REACH` + `com.legend.adbc`. A control run with `//adbc` put on the judged jars fails `REFLECTION_BANNED` on the binding's two `invokeExact` calls alone.
- **Not seen by the ArchUnit rules or the census:** `//adbc` (no jar list, no census source); `core/src/main/adbc` in
  two source scans;
  the glue's layers (`not_layers`); `@duckdb_jdbc`'s users through `jar_entry`; JVM flags (`--enable-native-access`
  on the tests only; without it JDK 25 warns and runs).
- **Measured locally (macOS arm64):** the targets above, `//adbc:adbc_test`, `//core:arrow_writer_test`,
  `//tools/deps:core_layering_test`, `//tools/deps:arrow_closure_test`, `//test-runner:guardrails`,
  `//tools/guards:inventory_test`, `//tools/guards:compile_only_test`, and `//tools/deps`'s closure, pool and
  shipped-artifact tests; CI's lane query empty. `//tools/guards:classpath_test` and `markdown_inputs_test` are
  incompatible on macOS and were not run.
- **Not measured:** CI, the full round, the database lanes, Linux and Windows, an independent audit.
```
