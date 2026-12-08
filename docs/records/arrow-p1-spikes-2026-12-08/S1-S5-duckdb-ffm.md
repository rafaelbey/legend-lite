# Spikes S1 and S5: DuckDB's ADBC driver through FFM, and one database from both routes (2026-12-08)

> Measure only; nothing here lands. Pre-registered before any timing was taken (this section is committed first):
>
> **Which row judges S1's "10M x 5 to IPC bytes in 1.5 s or less".** The ADBC route with the spike-local framer that
> builds each record batch's header from the buffers' lengths and hands DuckDB's buffers to the sink as they are (the
> shape the plan's P2 item 4 adds to `//arrow_ipc`), from `StatementNew` to the end-of-stream marker, every buffer
> released, the bytes into a sink that reads every byte once (a CRC32 and a count, the scorecard's `Counting` sink
> extended to foreign memory), the database and connection already open (as a held one is). The median of at least
> five repetitions after one warm-up. The repository's writer as it is (`ArrowIpc.recordBatch`, which takes heap
> `byte[]` and copies) is measured beside it and reported, but does not judge: if only the as-is writer's row met
> 1.5 s and the judged row did not, the verdict would be PARTIAL with both numbers.

Branch `claude/arrow-p1-s1-s5` (pushed to the fork `rafaelbey` only), the spike in `spikes/arrow-p1/s1-s5/`. The plan is
`docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`, section 4, P1.

## The questions and the pass lines (verbatim, the plan's P1 table)

| Spike | Question | Pass |
|---|---|---|
| S1 | Does the pinned DuckDB library (`duckdb_jdbc` 1.5.6.0's native entry) export an ADBC driver entry, and does a 12-function FFM binding stream `ArrowArrayStream` batches with correct release? | The entry is found; 10M x 5 to IPC bytes in 1.5 s or less; pyarrow reads values equal to the JDBC route; no leak under Native Memory Tracking |
| S5 | Can one DuckDB database (a held or named in-memory one) be reached through JDBC and through FFM at once? | Yes, or a held database's route is all-JDBC or all-ADBC, written down |

## Verdicts

- **S1: PASS** (preliminary timings: a shared machine, below).
  - The entry is found: `duckdb_adbc_init` is exported by the jar's native library for all four platforms it ships.
  - The judged row: ADBC with the `lengths` framer into the CRC sink, median **258.0 ms** (min 254.1) over 7 reps after a warm-up, against the bar of 1,500 ms.
  - pyarrow reads values equal to the JDBC route's: 0 differences in 10,000,000 rows, for three streams.
  - No leak: over 25 full cycles the release counter balances exactly and malloc in use stays flat. RSS steps once,
    by about 150 MB, then stays flat.
  - The caveat, stated with the verdict: Native Memory Tracking is blind to DuckDB's memory. A planted leak of
    about 608 MB per cycle moved NMT by nothing. "No leak under NMT" holds, but only because NMT cannot see this
    leak. The two witnesses that do see it (macOS's malloc zone statistics and RSS) and the exact release counter are
    what carry the clause.
- **S5: PASS, by the clause "a held database's route is all-JDBC or all-ADBC, written down".**
  - ADBC cannot reach lite's held database: no supported mechanism shares an in-memory database between DuckDB's JDBC
    driver and its ADBC driver (or the C API).
  - Every mechanism DuckDB 1.5.6 offers was tried, with a row written through one route and read through the other.
  - Lite's held form (`jdbc:duckdb:`, `DuckDbConnector.openPrivate`) is a private, uncached instance: even two JDBC
    opens do not share it.
  - Both forms the clause names work:
    - all-JDBC is today's held database;
    - all-ADBC is one `AdbcDatabase` on `:memory:`, kept as the held identity. Its connections share it (a second
      connection read the first's table; it is in memory, path NULL), and a second `AdbcDatabase` does not.
  - The held database is still reachable through FFM in one supported way that is not ADBC: JDBC executes, and FFM
    reads JDBC's own Arrow export of that result (`duckdb_jdbc_arrow_stream`, the function behind the public
    `DuckDBResultSet.arrowExportStream`). This "hybrid" route measured as fast as ADBC. It is a finding for the owner,
    not a verdict.

## The machine, the load, the commands

- **Machine:** Apple M4 Max, 16 cores, 64 GB, macOS 26.7.3.
- **JDK:** Temurin 25.0.4.1+1 (`/Library/Java/JavaVirtualMachines/temurin-25.jdk`).
- **DuckDB:** `org.duckdb:duckdb_jdbc:1.5.6.0`, sha256 `04ae3375d7c40dc88dc9bf0014b82ba5e66715564584af4e3abea39c7ba144d3`
  (the pin in `tools/deps/jars_table.bzl`, checked by the script). Its library reports `v1.5.6 069cc9f9b5`.
- **Other work on the machine:** other agents ran Bazel builds and tests during the measurement. The script prints
  `ps -Ao pcpu,comm -r | head` before and after the timings (both snapshots below). **Every timing here is
  PRELIMINARY**: a quiet machine and Linux are not measured.
- **The one command,** from a cold shell with no arguments:
  `spikes/arrow-p1/s1-s5/run-timings.sh`
  - The numbers below are from `env -i PATH=/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin S1S5_WORK=<scratch>
    /bin/bash spikes/arrow-p1/s1-s5/run-timings.sh`, run on the tree of commit 4d79ed9412. The script printed that
    commit's parent, 730556d2e6, as `HEAD`: the spike's sources were not yet committed when it ran.
  - After that run, two changes were made, and only `table` and S5 were run again (the commands below). The timed
    modes, the leak check and the value check did not change.
    - `S1.java`'s `table` mode asks for ADBC 1.1.0 as well.
    - `S5.java` adds the in-memory checks.
    - Commands: `java ... spike.S1 table` and `java ... spike.S5 <work>/s5`, from the work directory.
  - The script compiles the spike into a work directory outside the repository and regenerates the table.
  - It runs every timed mode in its own JVM (a warm-up, then 7 reps; the JDBC row 5 reps) and prints the median and
    min in ms.
  - It then runs the leak check, the value check and S5.
    - The value check installs pyarrow 23.0.1 into a venv from PyPI with `--require-hashes`, using the hashes of
      `tools/python/requirements_lock.txt`.
    - The wheel installed here: `pyarrow-23.0.1-cp313-cp313-macosx_12_0_arm64.whl`, sha256
      `6b8fda694640b00e8af3c824f99f789e836720aa8c9379fb435d4c4953a756b8` (one of the lock's hashes; Python 3.13).
    - The only other download is the jar, which the script fetches from Maven Central only when no copy is found; here
      it found Bazel's copy.
  - Every number is a `RESULT` line of its output.
- **The JVM:** `java --enable-native-access=ALL-UNNAMED -XX:ErrorFile=<work>/hs_err_%p.log -cp <classes>:<jar>`, the
  default heap. The leak runs add `-Xms512m -Xmx512m -XX:+AlwaysPreTouch -XX:NativeMemoryTracking=summary`.
- **The table:** the scorecard's BENCH (`ArrowScorecardTest.generate`'s SQL) at 10,000,000 rows, a DuckDB file of
  about 66 MB (66,596,864 bytes in the script's run, 65,810,432 in an earlier generation), made in about 3.2 s. The query is `SELECT ID, NAME, AMOUNT, TS, BUCKET FROM BENCH ORDER BY ID`. EXPLAIN shows a real
  `ORDER_BY` over a `SEQ_SCAN`.
  - The columns arrive as Arrow formats `l` (int64), `u` (utf8), `d:18,2,128` (decimal128(18,2)), `tsu:` (timestamp
    in µs, no time zone) and `i` (int32, 1,000,000 nulls).
  - There are 4,883 batches of at most 2,048 rows (one DuckDB vector each), 511,897,224 bytes of IPC stream.

The machine's load, as the script printed it (`ps -Ao pcpu,comm -r | head`, long paths shortened):

```
before the timings                                      after the timings
 %CPU COMM                                               %CPU COMM
499.8 bazel test: compatibility/test-runner:guardrails  711.7 bazel's own JDK 25 (another worktree's build)
118.0 bazel test: core:guardrails                       315.0 bazel test: compatibility/test-runner:guardrails
 90.3 XprotectService                                    54.9 bazel(mainD)
 84.9 photoanalysisd                                     18.9 fseventsd
 52.5 mediaanalysisd                                      7.1 WindowServer
 15.2 mobileassetd                                        6.2 Google Chrome Helper
 10.2 claude                                              4.5 Google Chrome
  7.9 WindowServer                                        3.0 Finder
  6.9 photolibraryd                                       2.6 mds
```

## S1

### The entry and the binding

- **The entry.** `duckdb_adbc_init` is exported by every native library in the jar:
  - `libduckdb_java.so_osx_universal`;
  - `_linux_amd64` and `_linux_arm64`;
  - `_windows_amd64`.

  Only the macOS one was run.
- **What `duckdb_adbc_init(ADBC_VERSION_1_0_0, &driver, &error)` fills, the version the binding asks for.** The
  table has 58 pointer-sized words (ADBC 1.1.0's size); the 1.0.0 part is the first 29.
  - 25 words are set, every one inside the same image. dladdr names each, e.g. `duckdb_adbc::StatementExecuteQuery`.
  - Left NULL among the first 29: `private_data`, `private_manager`, the driver's own `release`, and
    `StatementSetSubstraitPlan`.
  - The 1.1 words are untouched, as a 1.0.0 init must leave them.
- **Asked for ADBC 1.1.0 (`1001000`), the same entry answers OK and fills 54 of the 58:**
  - all 29 of the 1.1 functions, `ConnectionCancel` and `StatementCancel` among them;
  - the same four NULL as under 1.0.0.

  DuckDB 1.5.6's built-in driver is an ADBC 1.1.0 driver. Whether `StatementCancel` stops a running query was not
  tried.
- **The binding is 12 ADBC functions:**
  - `duckdb_adbc_init`;
  - DatabaseNew, DatabaseSetOption, DatabaseInit and DatabaseRelease;
  - ConnectionNew, ConnectionInit and ConnectionRelease;
  - StatementNew, StatementSetSqlQuery, StatementExecuteQuery and StatementRelease.
- **Beside the binding, 7 more function pointers are called:**
  - five Arrow C data callbacks: the stream's `get_schema`, `get_next` and `release`, each array's `release`, and the
    schema's `release`;
  - two on the error path: the stream's `get_last_error`, and `AdbcError.release`.
- **The downcall descriptors.** All 19 are called through 7 descriptors:
  - `(fn, a, b) -> uint8`, `(fn, a, b, c) -> uint8` and `(fn, a, b, c, d) -> uint8`, for the ADBC calls;
  - `duckdb_adbc_init`'s own, `(int, ptr, ptr) -> uint8`;
  - `(fn, a) -> void`, for the releases;
  - `(fn, a, b) -> int`, for `get_schema` and `get_next`;
  - `(fn, a) -> ptr`, for `get_last_error`.

  Files: `Adbc.java` and `CData.java`.
- **Loading.** The library is reached through the image the JDBC driver already loaded:
  1. `Class.forName("org.duckdb.DuckDBNative")`, which extracts the library to `java.io.tmpdir` and runs `System.load`;
  2. then `SymbolLookup.loaderLookup()`.

  No second copy and no second artifact is needed: P2's "pinned artifact" can be the jar already pinned.
- **Release discipline.** The binding counts every stream, schema and array it receives and every release it calls.
  After each release it checks that the callee cleared the `release` pointer, as the C data interface requires.

### The timings (10M x 5; ms; median and min of 7 reps after a warm-up unless stated)

| Row | total, median | min | execute | get_next | frame | release |
|---|---|---|---|---|---|---|
| JDBC, a getter per cell (5 reps) | 5,515.0 | 5,449.8 | 32.6 (`executeQuery`) | the getters: about 5,480 | | |
| ADBC, `none` (consumption alone) | 211.0 | 202.9 | 19.8 | 187.3 | 0.3 | 1.9 |
| ADBC, `copy` (the repository's writer as it is) | 363.2 | 352.1 | 21.6 | 189.2 | 148.0 | 2.4 |
| **ADBC, `lengths` (the judged row)** | **258.0** | **254.1** | 18.0 | 184.8 | 52.1 | 2.2 |
| hybrid, materialized, batch 2048, `none` | 144.6 | 143.0 | 31.6 (`executeQuery` + export) | 110.0 | 2.0 (frame + release) | |
| hybrid, materialized, batch 2048, `lengths` | 204.0 | 200.3 | 34.1 | 113.9 | 55.2 (frame + release) | |
| hybrid, streamed, batch 2048, `lengths` | 326.7 | 266.2 | 26.9 | 237.2 | 57.2 (frame + release) | |
| hybrid, materialized, batch 122,880, `lengths` | 232.7 | 200.6 | 39.6 | 124.5 | 54.5 (frame + release) | |

- **Every rep** is in the script's output (`all=[...]`). Examples:
  - the judged row: 264, 264, 254, 258, 259, 256 and 254 ms;
  - the streamed hybrid, the noisiest: 410, 341, 540, 327, 268, 266 and 271 ms, while Bazel ran at 300-700% CPU.
- **Paid once per process, outside the rows:**
  - loading the library and `duckdb_adbc_init`: 1,645 to 1,741 ms. This is JDBC's own extraction of the 107 MB
    library to `java.io.tmpdir` and its `System.load`; the JDBC route pays it too.
  - `DatabaseNew`/`Init` and a connection: 13 ms.
- **Written to a file** (one run each, the `file` mode): `lengths` 461 ms and `copy` 483 ms for 511,897,224 bytes.
- **The bytes per answer:** 511,897,224 at batch 2048 and 510,168,864 at batch 122,880 (82 batches).

- **The routes:**
  - ADBC opens the database file through DuckDB's ADBC driver and runs the query there.
  - "Hybrid" runs it through JDBC (`executeQuery`) and reads JDBC's own Arrow export of the result through FFM.
  - "Materialized" is JDBC's default; "streamed" sets `jdbc_stream_results`.
- **The framers:**
  - `none` reads every batch and releases it, writing nothing.
  - `copy` is the repository's `ArrowIpc.recordBatch` as it is: it needs each buffer as a heap `byte[]`, so every
    buffer is copied out of DuckDB's memory first.
  - `lengths` builds the same header from the buffers' lengths (the `ArrowIpc` code, mirrored with `FlatBuilder`) and
    hands DuckDB's buffers to the sink as they are.
- **The sink** reads every byte once (CRC32 over each segment) and counts them.
- **The time split** (the `adbc.*` rows): `execute` is StatementNew through StatementExecuteQuery; `schema` is
  get_schema; `next` is the time inside get_next; `frame` is the framer; `release` is the arrays' and stream's
  releases.
  - DuckDB's ADBC executes as a stream (`duckdb_execute_prepared_streaming`), so the sort's work lands in the first
    get_next, not in `execute`.
  - Consumption alone (the `none` row) is 211.0 ms median (execute 19.8, get_next 187.3, release 1.9).
  - Framing adds 47 ms with the `lengths` framer (frame 52.1 ms, total 258.0) and 152 ms with the `copy` framer (frame 148.0 ms, total 363.2): the copy out of DuckDB's memory triples the framing.
- **The JDBC baseline** is the scorecard's `rawRead` shape: a getter per cell (`getLong`, `getString`,
  `getBigDecimal`, `getObject(LocalDateTime)`, `getInt`), 5 reps.

### The values

- **The streams.** Three IPC streams were written to files by the script's `file` and `hfile` modes:
  - ADBC with the `lengths` framer;
  - ADBC with the `copy` framer;
  - hybrid, materialized, batch 2048.
- **The comparison.** pyarrow 23.0.1 read each stream and `compare.py` compared it, cell for cell, with the JDBC
  route's values. Those values were read with JDBC getters (`dump` mode) and written as raw little-endian column files,
  so the JDBC side never goes through Arrow.
- **Result:** **0 differences in each of the three streams**: 10,000,000 rows in 4,883 batches, every column, BUCKET's 1,000,000 nulls in the same places, and the 1,004-row sample by Python values.
- **How each column is compared** (the full statement is `compare.py`'s docstring):
  - **ID**: int64 against `getLong`.
  - **NAME**: utf8 bytes against `getString`'s UTF-8 bytes.
  - **AMOUNT (DECIMAL)**: the type is asserted `decimal128(18, 2)`. Each row's 128-bit unscaled integer is compared
    with `BigDecimal.unscaledValue()`, with `BigDecimal.scale()` asserted 2 on every row. This compares the number
    exactly, not its spelling. On a 1,004-row sample, `decimal.Decimal(arrow value) ==
    decimal.Decimal(BigDecimal.toPlainString())` too.
  - **TS (TIMESTAMP)**: the type is asserted `timestamp[us]` with no time zone. Each row's int64 is compared with
    `LocalDateTime`'s epoch microseconds, computed in UTC arithmetic: `toEpochSecond(UTC) * 1e6 + nano / 1000`, with
    the sub-microsecond part asserted 0. On the sample, the ISO text is compared with `LocalDateTime.toString()`.
  - **BUCKET**: the null masks must be equal (1,000,000 nulls), and the values where valid against `getInt` with
    `wasNull`.
- **The repository's oracle** (`core/src/test/python/arrow_matches_rows.py`) is not usable as it is. It reads
  `JsonRowsWriter`'s rows.json, wants a `legend.type` in each field's metadata, and reads timestamps as nanoseconds
  (D55's `timestamp[ns]`). DuckDB's export carries no metadata, and its timestamp is in µs. P2's "the pyarrow oracle
  reads equal values" needs either lite's writer between them or an oracle that reads the raw export.

### The bytes are not deterministic from one run to the next

- **What differs.** Two runs' streams have the same length but are not byte-identical.
  - `where_bytes_differ.py` maps every differing byte: 7,238 bytes differ between the `lengths` stream and the `copy` stream, each written by its own run (4,631 in an earlier pair of runs). All of them are BUCKET's value bytes under null
    slots: DuckDB leaves a null slot's value uninitialised, and the export hands it over as it is.
  - Otherwise the `copy` and `lengths` framers write identical bytes.
- **Why it matters.** A byte-identity gate over an export that is passed through (`arrow.same_answer` compares the HTTP
  answer with the in-process run's, byte for byte) holds only if both runs come from the same buffers. Two separate
  runs of the same query can differ in null slots. Arrow's own equality ignores those bytes; a byte comparison does
  not.

### Leaks

Each iteration is a full cycle:
1. DatabaseNew and Init;
2. a connection;
3. the 10M read with the `lengths` framer;
4. every release;
5. the connection and the database released.

Three witnesses, sampled after each cycle, in a JVM with a fixed, pre-touched 512 MB heap (so RSS does not count the
heap growing):

| Witness | 25 cycles, every release made | 4 cycles, each batch's release skipped (the plant) |
|---|---|---|
| The release counter | streams 25/25, schemas 25/25, arrays 122,075/122,075 released; the `release` pointer cleared after every release | arrays 19,532 received, 0 released: unbalanced |
| malloc in use (`malloc_zone_statistics(NULL)`, the system allocator, which DuckDB uses) | 63,284 KiB after cycle 6, 52,137 KiB after cycle 25: slope -536 KiB a cycle | +608,028 KiB a cycle |
| RSS (`ps -o rss`) | 1,429,744 KiB after cycle 6, then one step to 1,578,768 at cycle 8, then 1,585,712 at cycle 25 (+6,944 KiB over 17 cycles). The least-squares slope from cycle 6 is 4,445 KiB a cycle, which is that step | +615,024 KiB a cycle |
| NMT committed (`jcmd VM.native_memory summary`, through its MBean) | 636,820 KiB before, 642,316 after: slope -302 KiB a cycle | 635,525 KiB before, 649,315 after: slope -19 KiB a cycle |
| NMT malloc | 40,948 KiB before, 44,300 after | 39,701 KiB before, 51,763 after (51,616 after cycle 1): flat |

- **RSS steps while malloc in use stays flat.** Why was not measured: memory the allocator keeps after a free is the
  likely reading, but the allocator's `size_allocated` was not read.
  - An earlier run (single, before the script) showed the same shape: 1,297,632 KiB at cycle 6 and 1,311,616 KiB at
    cycle 20, then steps at cycles 21 and 23 that coincided with the JVM's own NMT malloc growing. Its slope was
    3,397 KiB a cycle.
- **Against the plant** (608,028 KiB a cycle):
  - the least-squares RSS slope from cycle 6, 4,445 KiB a cycle, is 0.7% of it;
  - after the step at cycle 8 the growth is 408 KiB a cycle (6,944 KiB over 17 cycles), 0.07%.

- **NMT cannot see DuckDB's memory.** NMT counts the JVM's own allocations only. On macOS, DuckDB's `malloc` goes to
  the system allocator, which NMT does not track. The planted leak shows it: NMT stayed flat while the process lost
  about 608 MB a cycle.
- **What P2 should use instead.** A leak guard for an FFM route can use:
  - the release counter, which is exact and portable;
  - on macOS, the allocator's statistics, `malloc_zone_statistics(NULL)`, as here;
  - not NMT.
- **Linux was not tried, and its allocator differs.** The jar's Linux libraries carry their own jemalloc: `strings`
  finds 790 `duckdb_je_*` symbols in `_linux_amd64` and 779 in `_linux_arm64`; the macOS and Windows libraries have
  none. So glibc's statistics (`mallinfo2`) would likely not see DuckDB's memory there. Possible Linux witnesses,
  untested: DuckDB's own accounting (`duckdb_memory()`) and jemalloc's statistics.

## S5

### One library image

The FFM side resolves from the same image the JDBC driver loaded.
- `SymbolLookup.loaderLookup()`'s address of `duckdb_adbc_init` equals `SymbolLookup.libraryLookup(<the file JDBC
  extracted>)`'s.
- JDBC's own JNI entry (`Java_org_duckdb_DuckDBNative_duckdb_1jdbc_1startup`) is in the same image by dladdr.
- vmmap lists one `__TEXT` image named `libduckdb_java*`.
- The negative control: loading a copy of that file gives a second image, at another address (vmmap: 2 images). Two
  images share no static state, so any sharing must go through the one image.

### Every way to share, a row written through one route and read through the other

| Writer -> reader, the name | What was read |
|---|---|
| JDBC -> JDBC, `jdbc:duckdb::memory:s5named` (control) | shared: 42 |
| JDBC -> JDBC, `jdbc:duckdb:` twice (lite's held form) | not shared: Catalog Error |
| JDBC -> ADBC, `:memory:s5named` | not shared: Catalog Error |
| ADBC -> JDBC, `:memory:s5named` | not shared: Catalog Error |
| ADBC -> ADBC, `:memory:`, one AdbcDatabase kept, a second connection (an all-ADBC held database) | shared: 3. In memory: one database, path NULL |
| ADBC -> ADBC, `:memory:`, a second AdbcDatabase (the control) | not shared: Catalog Error |
| ADBC -> ADBC, `:memory:s5named`, the same AdbcDatabase, a second connection | shared: 7. A FILE (path set, below) |
| ADBC -> ADBC, a second AdbcDatabase, `:memory:s5named` | "shared": 7. It is a FILE, below |
| JDBC -> the C API's instance cache (`duckdb_get_or_create_from_cache`) | not shared: Catalog Error |
| C API cache -> C API cache, the same cache object | shared: 9. In memory: `duckdb_databases()` names `memory`, path NULL; ADBC's file table `u` is not there |
| C API cache -> JDBC | not shared: Catalog Error |
| C API `duckdb_open_ext(":memory:s5plain")` twice, no cache | "shared": 11. A FILE, below |
| C API `duckdb_open_ext` -> ADBC, `:memory:s5plain` | "shared": 11. A FILE |
| C API `duckdb_open_ext` -> JDBC, `:memory:s5plain` | not shared: Catalog Error |
| Controls: `duckdb_open_ext(":memory:")` twice; another name (`:memory:s5other`) | not shared |
| ADBC options naming an instance: `database`, `duckdb_database`, `instance_cache` | refused at DatabaseInit: "The following options were not recognized" |

- **`:memory:NAME` is a file through `duckdb_open_ext` and ADBC.**
  - **Named in memory, through an instance cache.** A `DBInstanceCache` makes `:memory:NAME` a named in-memory
    database. There are two such caches:
    - JDBC's, a static inside the JNI. `duckdb_databases()` names `memory` with a NULL path, and no file appears.
    - A C API cache object the caller creates and holds (`duckdb_create_instance_cache`): again `memory`, path NULL.
  - **A file, without a cache.** `duckdb_open_ext`, which ADBC's DatabaseInit calls, has no cache. It takes
    `:memory:NAME` as a file path relative to the working directory.
    - `duckdb_databases()` on two such handles names the path `<cwd>/:memory:s5plain`.
    - The two handles are two different `DuckDB*` objects (in the script's run, 0xbca3513f8 and 0xbca459a28).
    - ADBC's own `:memory:s5named` counts 0 databases in memory and 1 file.
  - **What is left behind.** The run leaves files named `:memory:s5named` (274,432 bytes), `:memory:s5plain` and
    `:memory:s5other` in the working directory. The script removes them.
  - **What this explains.** The apparent ADBC-to-ADBC and `duckdb_open_ext` sharing by name is two instances opening
    one file, the hazard below. ADBC's plain `:memory:` is in memory and private to its `AdbcDatabase`.
- **The JDBC cache and the C API cache are two different caches.** They are two `DBInstanceCache` objects in one
  image: JDBC's is a static inside the JNI, and the C API's is the one the caller creates. No exported function
  reaches JDBC's.

### The held database: what reaches it

Lite opens DuckDB's in-memory database as `Sessions.Opening.Held` (`core/src/main/java/com/legend/exec/DuckDbConnector.java`,
`openPrivate`: `DriverManager.getConnection("jdbc:duckdb:")`). It is kept in `PlanSessions.SHARED` and locked per use.
`DuckDbConnector` is not a `DatabaseConnector.NamedMemory` (only H2's connector is), so no lite DuckDB database is
named. What reaches the held instance:

| Route | Supported? | Measured |
|---|---|---|
| ADBC (its own `AdbcDatabase`) | no mechanism | cannot see the instance (above). An all-ADBC held database would be its own `AdbcDatabase` on `:memory:`, kept (measured above), in place of JDBC's |
| JDBC executes; FFM reads JDBC's Arrow export of the result (`duckdb_jdbc_arrow_stream`, reached reflectively; the public `DuckDBResultSet.arrowExportStream` calls it but needs Apache Arrow Java) | the JNI function is the one the public API calls; calling it directly is private API | materialized result, on lite's held connection: all 5 rows; survives a second JDBC statement on the same connection mid-stream |
| The same, a streamed result (`jdbc_stream_results`, on a `duplicate()` connection) | as above | alone: all 5 rows. With a JDBC statement on the same connection mid-stream: **only 2 of 5 rows, and no error** |
| "The pun": the C API on JDBC's instance. `duckdb_jdbc_create_db_ref` returns a `DBHolder*` whose first word is the `DuckDB*` (equal to `DuckDBConnection`'s `dbAddress`), which is the layout of the C API's `DatabaseWrapper`, so it can be passed as a `duckdb_database` | **unsupported**: it relies on two private C++ layouts matching | works: a C API connection reads JDBC's rows (5), JDBC reads the C API's insert (6), and an insert while a JDBC result is open works (7) |

### Hazards found (each would bite an implementation; none is lite's today)

1. **One file opened by both routes gives two diverging instances in one process, with no refusal.**
   - DuckDB's file lock does not stop a second open in the same process.
   - The ADBC instance reads JDBC's table as it was at ADBC's open (count 1). It never sees JDBC's later insert (still
     1).
   - Its own insert is not seen by JDBC (JDBC reads 2, its own two rows).
   - Both write to the same file. A route chosen per file would have to own the file alone.
2. **A streamed JDBC result exported to Arrow ends silently short** when its connection runs another statement. The
   control without the second statement reads all rows. ADBC's own stream behaves differently: a second statement on
   the same ADBC connection materializes the open stream first, and all 10,000 rows arrive.
3. **`:memory:NAME` means a file through ADBC and `duckdb_open_ext`** (above). Code that names an in-memory database
   there, expecting JDBC's meaning, creates files in the working directory. Only an instance cache (JDBC's, or a C API
   cache object) names an in-memory one.

## What was not verified

- **Other platforms.**
  - Linux and Windows were not run: only the presence of `duckdb_adbc_init` in their libraries was checked (their
    symbol tables).
  - The timings are macOS arm64 only, on a shared machine.
- **Throughput:**
  - S1's numbers are a single client;
  - nothing measured concurrency over ADBC;
  - nothing measured the HTTP route.
- **Bindings and failures:**
  - Parameters (P2 item 3, `StatementBind`) were not exercised.
  - Error paths were exercised only by the refusals above (unknown options, a missing table).
  - A failure in the middle of a stream was not provoked.
- **Cancelling a running query over ADBC.** The driver fills `StatementCancel` and `ConnectionCancel` when asked for
  1.1.0. The binding asks for 1.0.0, and no cancel was called.
- **The all-ADBC held database at scale:** it was shown with one 1-row table and two connections. It was not run with
  lite's statements, transactions or concurrent use.
- **The pun's safety** under concurrency, closing order and DuckDB upgrades was not examined. It is reported as
  possible, not as a route.
- **The leak check:**
  - It ran 25 cycles in one process. A longer soak was not run.
  - No Linux witness was tried; the Linux libraries bundle jemalloc (above).
  - Why RSS steps while malloc in use stays flat was not measured.
- **The `jdbc_stream_results` truncation** was not traced to DuckDB's source. The behaviour is measured; the cause is
  not.
- **The hybrid route's streamed variant** was timed alone, never with a concurrent statement.

## Surprises and open questions for the owner

- **S1's pass line asks for "no leak under Native Memory Tracking", which cannot see this kind of leak.**
  - P2's guard wants the release counter and an allocator witness.
  - On Linux that witness is not glibc's: the jar's Linux libraries carry their own jemalloc.
- **DuckDB 1.5.6's ADBC driver is a 1.1.0 driver, cancel included, when asked for 1.1.0.** The spike's binding asked
  for 1.0.0. A cut answer (the P0 decision 10 proposal: a client that stops reading lets its database go) could call
  `StatementCancel` before releasing the stream and the statement. That is untested.
- **The held database's route is the owner's choice.** It can stay all-JDBC (today's), or become all-ADBC: one
  `AdbcDatabase` on `:memory:` kept as the held identity, which works (above).
- **The hybrid route is a third option that the plan does not list:** JDBC executes and FFM reads the export.
  - It reaches lite's held database as it is today (ADBC cannot).
  - It keeps JDBC's sessions, transactions and the `Statements` seam.
  - It needs no new artifact.
  - It measured 204.0 ms (materialized, batch 2048, the `lengths` framer) against ADBC's 258.0 ms.
  - Its cost is a private JNI call (`duckdb_jdbc_arrow_stream`) and the streamed variant's silent truncation.
  - The owner rules whether P2 builds ADBC, the hybrid, or both (decision 3's question, where the binding lives,
    applies to either).
- **The export's bytes differ between runs under null slots**, which matters to any byte-identity pin downstream of a
  passed-through buffer.
- **`:memory:NAME` and same-file opens** (the hazards above) are traps for whoever writes P2's connector.

## Draft `docs/GATES.md` entry (not added to GATES.md)

```
## 2026-12-08 — The Arrow data path's P1: spikes S1 and S5 (DuckDB's ADBC driver through FFM; one database, two routes)

Branch `claude/arrow-p1-s1-s5` (the fork `rafaelbey`), measure only, nothing lands; the record
`docs/records/arrow-p1-spikes-2026-12-08/S1-S5-duckdb-ffm.md`, every number reproduced by
`spikes/arrow-p1/s1-s5/run-timings.sh` with no arguments. **S1 PASS:** `duckdb_jdbc` 1.5.6.0's native library exports
`duckdb_adbc_init` on all four platforms it ships (an ADBC 1.1.0 driver when asked, cancel included). A binding of 12 ADBC functions
through FFM, resolved from the image the JDBC driver already loads, streams the scorecard's 10M x 5 to IPC bytes in
258 ms. That is the median of 7, the pre-registered row: each header written from the buffers' lengths, DuckDB's
buffers passed as they are. The repository's copying writer took 363 ms and the raw JDBC read 5,515 ms. pyarrow reads
values equal to JDBC's getters: 0 differences in 10M rows, DECIMAL by its unscaled value and scale, TIMESTAMP by epoch
microseconds. 25 full cycles leak nothing by an exact release counter and macOS's allocator statistics. Native Memory
Tracking cannot see DuckDB's memory: a planted leak of 608 MB a cycle moved it by nothing. On Linux the jar's library
carries its own jemalloc, and no witness was tried there. **S5 PASS, by its second clause:** no supported mechanism
shares an in-memory database between DuckDB's JDBC driver and its ADBC driver or C API (each was tried, a row written
through one route and read through the other). So a held database's route is all-JDBC (today's) or all-ADBC (one
`AdbcDatabase` on `:memory:`, kept, whose connections share it; measured). JDBC's own Arrow export of a JDBC result,
read through FFM, reaches today's held database (204 ms for the same job), a route for the owner to rule on. Hazards
found: through ADBC and `duckdb_open_ext`, `:memory:NAME` is a file in the working directory; one file
opened by both routes is two diverging instances, with no refusal; a streamed JDBC result's export ends short, with no
error, when its connection runs another statement; and the export's bytes under null slots differ from run to run.
Timings preliminary: macOS arm64 (M4 Max), on a machine shared with Bazel builds.
```
