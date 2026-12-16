# The serving path's homework: Jetty's jars, Arrow's jars, and DuckDB's Arrow stream read by hand (2026-12-11)

**Question** (the user, 2026-12-11): "we should LOOK at the arrow jars and see how helpful they actually are - I would
prefer if it was one single jar for jetty with zero transitive dependencies and one single stand alone arrow jar - we
have to do the homework on both".

**Answer.** Jetty 12's core is four jars and the slf4j API, nothing else, and its idle timeout does what
`WriteStall.java` does. Arrow's Java library is ten jars at the least, three of them Jackson, with a JVM flag, a native
library and JDK internals the JDK says it will remove; and it is not needed: DuckDB's Arrow stream read with the JDK
alone, in 117 lines, is as fast. The gain is DuckDB's export, about 10 times the JDBC read, whoever reads it.

The evidence for `docs/designs/2026-12-11-serving-path.md`; the plan of work is `PLAN.md` beside this. Two cloud
sessions' measurements (sections 1 to 5 on 2026-12-11; sections 6 to 12, the clean-sheet review's spikes, section 13,
the baseline, section 14, the server choice revalidated, and section 15, the knee, on 2026-12-12), each run listed;
nothing here is a gate,
and no test reads this folder. The programs are in `probes/`, as run (but `Hand.java`, reshaped since for section 13:
section 3 says how).

**What the review's spikes added** (sections 6 to 10). A DuckDB answer read through JDBC is built whole in native
memory before its first row, outside the heap the scorecard caps; one connection property makes it a cursor, and the
server's and exec's tests pass with it on. Jetty does not tell a handler that its client left while the query runs; a
watch of the connection does, and a cancel stopped DuckDB in 2 ms. Jetty's idle timeout fires while a handler is still
computing, so it is not `WriteStall`'s equal as it stands. And the tests hold DuckDB as a JDBC connection at several
hundred call sites, which is the size of the step that takes JDBC away.

**What sections 11 and 12 added.** Jetty limits the data routes alone by a setting, and a request that waits its turn
holds no thread. Its minimum response rate cannot tell a slow reader from a slow query, so a reader that is slow but
never stops is bounded by the run's deadline, not by Jetty. Over HTTP/2 Jetty itself reports a client that leaves;
HTTP/1.1, where it does not, stays the protocol every client has.

**What section 13 added: the baseline.** Every measure of this path taken beside its floor, before any step, in a
4-core container and on GitHub's runner. A request of 1,000,000 rows is 11 to 12 times DuckDB's own Arrow export of
them, and nine tenths of it is Java work a cell at a time; the server and its socket cost nothing measurable. The
scorecard's concurrency number is the machine's cores (GitHub's runner has 2 under its 4 processors, and the raw JDBC
read with no server reads the same 50 there), and it should rise as the read gets cheaper. An answer in flight holds
twice its size outside the heap, `/health` waits seconds behind data requests, and JSON sends nothing until all of it
is built.

**What section 14 added: the server choice revalidated.** Sections 4, 9, 11 and 12 ran Jetty alone. Four servers under
the same checks, each limit set with classes the server ships: Jetty is the only one that passes every check but one,
the client that leaves while its route computes, which none of the four passes; and it is the smallest of the four by
bytes (Tomcat is fewer jars). Undertow comes closest, on eleven jars. Tomcat has no wait that holds no thread and no
limit on a body. Helidon never cuts a stalled reader, and its virtual threads are held by native calls, which is what
a DuckDB query is.

**What section 15 added: the knee.** How many queries at once are worth admitting, measured on step 2's server at the
user's question: on 4 processors nothing is finished faster with more than 4 inside, 8 take twice the memory and
time for the same bytes a second, and 16 exports at once ended the process. And a defect of today's server, the JDK's
as Jetty's: where short queries on one DuckDB file overlap, about 1 to 5 in 100 are refused with a 500, and none
with a connection to the file held open.

## Where and with what

- A Linux x86-64 container, 4 cores, 15 GB, no other job running; the build's own JDK 25 (`remotejdk_25`).
- DuckDB's JDBC driver 1.5.6.0, the product's pinned jar. From Maven Central: Arrow Java 20.0.0, Jetty 12.1.16,
  slf4j-api 2.0.20, flatbuffers-java 25.2.10, Jackson 2.23.0 (its annotations jar is 2.23).
- The table is the Arrow scorecard's (`ArrowScorecardTest.generate`): 10,000,000 rows of `BIGINT`, `VARCHAR`,
  `DECIMAL(18,2)`, `TIMESTAMP` and an `INTEGER` with NULLs, in a DuckDB file. Each program reads it four times in one
  JVM.

## 1. Reading 10,000,000 rows by 5 columns

| How the rows are read | ms, the four runs | Jars beyond the driver |
|---|---|---|
| JDBC, a getter per cell (`Spike jdbc`) | 3922, 3698, 3694, 3688 | none |
| DuckDB's `arrowExportStream` into Arrow's library, batches counted (`Spike arrow-read`) | 620, 309, 310, 304 | 10 |
| The same, written as an IPC stream by Arrow's `ArrowStreamWriter`, 515,194,376 bytes (`Spike arrow-ipc`) | 830, 371, 357, 343 | 10 |
| DuckDB's stream by hand, every buffer copied out in 64 KiB pieces, 515,139,502 bytes (`Hand`) | 391, 284, 280, 275 | none |

Not measured here: lite's own path (the runner, the batches, `ArrowWriter`), HTTP, or a socket. The plan's figures for
those, on the contributor's machine, are 4.6 to 4.95 s for the raw JDBC read and 7.0 to 7.1 s through the runner and
`ArrowWriter` (`docs/ARROW_DATA_PATH_PLAN_2026_12_06.md`).

## 2. Arrow's Java library, 20.0.0, as run

**The jars the read and the IPC write need (10, 4,473 KB):** `arrow-c-data` 121 KB, `arrow-vector` 1,585,
`arrow-memory-core` 116, `arrow-memory-unsafe` 10, `arrow-format` 118, `flatbuffers-java` 108, `slf4j-api` 68,
`jackson-core` 589, `jackson-databind` 1,676, `jackson-annotations` 82.

- Each of `slf4j-api`, `flatbuffers-java`, `arrow-format` and `arrow-memory-unsafe`, taken away alone, fails the run
  (`NoClassDefFoundError` for the first three, `ExceptionInInitializerError` for the last).
- With `jackson-annotations` missing, the run fails reading the stream's schema: `Schema.<clinit>` builds a Jackson
  `ObjectMapper`, so Jackson loads with the first schema, whatever is asked of it. Of the classes loaded for the read
  and the write, Jackson's are 569 of 1,028 (`jackson-databind` 434, `jackson-core` 79, `jackson-annotations` 56;
  `arrow-vector` 287, `arrow-memory-core` 45, `arrow-format` 33, `arrow-c-data` 24, `flatbuffers-java` 10,
  `arrow-memory-unsafe` 3; the driver 33, `slf4j-api` 24).
- `commons-codec` and `jackson-datatype-jsr310`, which `arrow-vector` also declares, can go: the run passes without.
- Without `--add-opens=java.base/java.nio=ALL-UNNAMED` the import fails: `UnsupportedOperationException: sun.misc.Unsafe
  or java.nio.DirectByteBuffer.<init>(long, int) not available`.
- With it, JDK 25 prints: `WARNING: A terminally deprecated method in sun.misc.Unsafe has been called` ...
  `sun.misc.Unsafe::arrayBaseOffset has been called by org.apache.arrow.memory.util.MemoryUtil` ...
  `will be removed in a future release`.
- `arrow-c-data` carries a JNI library for four platforms: Linux x86-64 and arm64, macOS arm64, Windows x86-64. There
  is none for macOS x86-64.

## 3. DuckDB's Arrow stream read by hand (`probes/Hand.java`)

The driver's native method returns the address of an Arrow C stream (`ArrowArrayStream`: three C structs the Arrow
project publishes as a stable interface, for consumers without its library). `Hand` reads them through
`java.lang.foreign`: the schema once (a format string a column: `l u d:18,2,128 tsu: i` here), then each batch's
buffers, their lengths worked out from the format and the row count, copied out, and released. 117 lines of code, the
JDK and the driver's jar alone; it needs `--enable-native-access=ALL-UNNAMED`, which the driver's own JNI loading
already asks for (JDK 25, with the driver alone: `WARNING: Restricted methods will be blocked in a future release
unless native access is enabled`). (The file in `probes/` is no longer the one this section ran: on 2026-12-12 it was
reshaped for section 13, the same reads as one method that keeps nothing between calls, the SQL an argument; 130 lines
with its header before, 144 after.)

What the sketch does not settle:

- **Getting the stream out of the driver.** The driver's public `arrowExportStream(Object, long)` refuses anything but
  Arrow's own allocator: its bytecode looks up `org.apache.arrow.memory.BufferAllocator`,
  `org.apache.arrow.c.ArrowArrayStream` and `org.apache.arrow.c.Data` by name. The sketch reaches past it by
  reflection, to the private field `DuckDBResultSet.resultRef` and the package-private
  `DuckDBNative.duckdb_jdbc_arrow_stream(ByteBuffer, long)`.
- **The types.** Five formats, no nested type, no dictionary, a zero offset only.
- **The lengths.** It works them out itself, with no check beyond the JDK's own bounds on each segment.

The design takes neither way out of the JDBC driver. The warehouse server already reads DuckDB through its C library
(`warehouse/src/main/java/com/legend/warehouse/server/duck/`: "no JDBC, no reflection, no library beyond DuckDB's
own"), a chunk becoming Arrow buffers in one call, and the design gives core's DuckDB connector sessions on that
binding. What this sketch shows stands: the speed is DuckDB's export, and the JDK alone reads it.

## 4. Jetty 12.1.16's core, as run (`probes/JettySpike.java`)

**The jars (5, 2,324 KB):** `jetty-server` 690 KB, `jetty-http` 472, `jetty-io` 377, `jetty-util` 717, and `slf4j-api`
68. Their published dependencies are each other and `slf4j-api`; `jetty-jmx` is optional. Jetty publishes no single
jar. The probe ran on exactly these five, on Jetty's virtual-thread pool:

- A whole download: 524,288,099 bytes in 408 ms, the first byte at 97 ms, in a JVM just started.
- A reader that reads 1 KiB and stops, with the idle timeout set to 5 s: the server's write failed at 5,009 ms
  (`TimeoutException: Idle timeout expired: 5000/5000 ms`), and `/health` on other connections took 3 ms at worst
  meanwhile.
- With no slf4j backend it prints three lines (`No SLF4J providers were found` ...) and logs nothing.
- Classes loaded: 347 of the four jars' 1,222.
- In the four jars, by `javap`: `SslConnectionFactory`, `QoSHandler` (a limit on running requests, a bounded wait, a
  refusal status), `ThreadLimitHandler`, `ConnectionLimit`, `GracefulHandler`, `StatisticsHandler`, `SizeLimitHandler`,
  `GzipHandler`, `ForwardedRequestCustomizer`, `CustomRequestLog`, `VirtualThreadPool`;
  `HttpConfiguration.setIdleTimeout`, `setMinResponseDataRate`, `setMinRequestDataRate`, `setOutputBufferSize`.

Not run: TLS, lite's own routes (the minimum data rate and `QoSHandler` under load were run later: section 11).
HTTP/2 is not in these jars (three more hold it: section 12). For
comparison, not run: Tomcat's `tomcat-embed-core` 11.0.30 is one jar of 3,639 KB with the servlet API inside.

## 5. What the pinned cloud drivers hold (read from the jars, not run)

- **Snowflake 4.4.0** carries a shaded copy of Arrow's library (778 classes under
  `net/snowflake/client/jdbc/internal/apache/arrow/vector`); no class outside the shaded packages has Arrow in its name.
- **Databricks 3.4.3** carries 998 Arrow classes and reads its results as Arrow chunks
  (`com/databricks/jdbc/api/impl/arrow/ArrowResultChunk`); its public `IDatabricksResultSet` and `IDatabricksStatement`
  show no Arrow method.
- **BigQuery 1.6.0** has `BigQueryArrowResultSet`.
- **ClickHouse 0.10.0** has `ClickHouseFormat.ArrowStream` and `QueryResponse.getInputStream()`: the answer's bytes as
  the server sent them.

So three of them can receive an answer as Arrow and unpack it into an object a cell for JDBC; whether any hands the
batches over is not found in their public interfaces, and none was run.

## 6. Where a DuckDB answer lives while JDBC reads it (`probes/MemProbe.java`, 2026-12-12)

The same table (section 1's five columns, 10,000,000 rows, a DuckDB file), read through the pinned JDBC driver with a
getter per cell, one JVM a run, the heap capped at 256 MB (`-Xmx256m`), so resident memory beyond the heap is DuckDB's
own. Resident memory is `VmRSS` and its peak `VmHWM`, from `/proc/self/status`; before the query each run stood at 92
MB. `stream` is the driver's connection property `jdbc_stream_results=true`.

| Mode | `executeQuery` returned | First row | Last row | Resident after `executeQuery` | Peak resident |
|---|---|---|---|---|---|
| default | 122, 129 ms | 130, 138 ms | 5,287, 4,912 ms | 588, 588 MB | 718, 719 MB |
| stream | 2, 2 ms | 12, 11 ms | 5,682, 5,075 ms | 98, 97 MB | 293, 294 MB |
| default, `ORDER BY ID` | 301, 314 ms | 309, 323 ms | 5,052, 5,136 ms | 1,094, 1,095 MB | 1,204, 1,214 MB |
| stream, `ORDER BY ID` | 187, 184 ms | 195, 192 ms | 5,488, 5,203 ms | 667, 667 MB | 800, 801 MB |

Two runs a mode are listed; three earlier runs that day read the same within a few MB (default 717 to 725 MB at peak
and 214 to 415 ms to `executeQuery`'s return, stream 296 MB, the sorted reads 1,184 and 802 MB).

- By default the driver has the whole answer in DuckDB's memory when `executeQuery` returns: about 500 MB for this
  answer, none of it in the JVM's heap. The scorecard's capped-heap test (`ArrowScorecardHeapTest`, 10M rows in a 256 MB
  heap) cannot see it.
- With streamed results the first row comes at 11 to 12 ms and the peak is 294 MB (DuckDB's buffers for the scan, not
  the answer).
- A sort holds its input whatever the mode: that is the engine's own memory, bounded by the engine's `memory_limit`
  (the plan's step 6), not by the read.
- The read's time is the same in every mode: the cost is JDBC's getter per cell (section 1).

## 7. DuckDB's streamed results under lite's own tests (`probes/stream-results.diff`, 2026-12-12)

The property of section 6 switched on for every DuckDB connection core opens (the diff in `probes/`: two hunks, eight
added lines, on main at `3df813cd`, never committed), then:

- `bazel test //core:arrow_scorecard_test //core:arrow_scorecard_heap_test //core:core_tests_server
  //core:core_tests_exec`: 4 of 4 targets pass.
- `bazel test //core:arrow_scorecard_timing_test`, alone, one run: passes; first byte 9, speed 177, concurrent 38,
  run-ahead 12 (without the property, the same day: 8, 206, 27, 11; speed's and concurrency's spread between runs is
  wider than these differences, `PLAN.md` section 6).

Not run: PCT, the corpus, the test runner, compatibility (a draft PR's CI runs those). A streamed result lives on its
connection until it is read or closed, so a second statement sent on that connection meanwhile would end it: these four
targets did not show one, and the step that turns the property on must show there is none.

## 8. A client that leaves while its query runs (`probes/CancelSpike.java`, 2026-12-12)

Jetty 12.1.16's four core jars, `slf4j-api` and the pinned DuckDB JDBC driver. A handler runs a query DuckDB works on
for minutes before its one row (`SELECT sum(hash(i) % 7) FROM range(400000000000) t(i)`); the client sends its request
over HTTP/1.1, waits 2 s with nothing answered, and closes its connection. Three modes, one JVM each:

| Mode | The client closed at | Jetty's failure listener | Our watch of the channel | The query |
|---|---|---|---|---|
| nothing done | 2,004 ms | never fired (20 s) | not set | still running 20 s later; `/health` 13 ms meanwhile |
| `Statement.cancel()` from Jetty's failure listener (`Request.addFailureListener`) | 2,003 ms | never fired (20 s) | not set | still running 20 s later; `/health` 15 ms meanwhile |
| `Statement.cancel()` from a watch of the connection's channel | 2,003 ms | never fired | fired at 2,003 ms | ended at 2,005 ms: `SQLTimeoutException: INTERRUPT Error: Interrupted!` |

- Over HTTP/1.1 Jetty reads nothing from a connection while its handler has not asked for more, so it does not learn
  that the client left until the handler writes. Today's JDK server is the same.
- The watch: the connection's `SocketChannel` (`SocketChannelEndPoint.getChannel()`) registered for `OP_READ` with a
  selector of our own while the answer is owed; readable then means the client closed, half-closed, or sent a second
  request before its answer (pipelining, which no client of ours does). The transport module owns it; nothing of it
  reaches core but "the client is gone".
- DuckDB stopped 2 ms after `Statement.cancel()`, from another thread, in the middle of a scan.
- Not run: TLS (a readable channel there may be a TLS record, not a close), a client that half-closes and still
  reads, the other drivers' `cancel`. HTTP/2, where Jetty is told itself: section 12.

## 9. Jetty's idle timeout while a handler computes (`probes/IdleSpike.java`, 2026-12-12)

The design's first draft set Jetty's idle timeout in `WriteStall`'s place. `WriteStall` times socket writes alone; an
idle timeout counts every quiet period. The connector's idle timeout at 3 s, a handler that computes for 8 s (nothing
read, nothing written) and then answers; one request, one JVM a mode:

| The handler registers | What Jetty did at 3 s | The answer |
|---|---|---|
| nothing | nothing the handler or the client saw | 200, whole, at 8,064 ms |
| a failure listener | called it at 3,063 ms with `TimeoutException: Idle timeout expired: 3000/3000 ms` | 200, whole, at 8,072 ms |
| an idle-timeout listener answering false (`Request.addIdleTimeoutListener`) | called it at 3,050 and 6,050 ms | 200, whole, at 8,062 ms |

**The same between two writes** (the PR's audit asked, 2026-12-12; `IdleSpike <mode> gap`): the handler writes and
flushes a first batch, computes 8 s, then writes the rest.

| The handler registers | What Jetty did in the gap | The answer |
|---|---|---|
| nothing | nothing the handler or the client saw | first byte at 74 ms; 200, whole, at 8,080 ms |
| a failure listener | called it at 3,073 ms with `TimeoutException: Idle timeout expired: 3000/3000 ms` | whole at 8,073 ms |
| an idle-timeout listener answering false | called it at 3,103 and 6,103 ms | whole at 8,105 ms |
| an idle-timeout listener answering false before the first write and true after it ("strict") | called it at 3,077 and 6,077 ms; the failure listener at 3,079 ms with the `TimeoutException` | whole at 8,079 ms |

- So the idle timeout fires for a request that is only computing, before its first write and between two writes
  alike, and reports it as a failure to a listener that asks for failures. In every run the answer still went out
  whole. Section 4's run stands: a write that makes no progress for the idle timeout fails.
- For the adapter: a quiet period is not a failure whenever no write is pending (the idle-timeout listener answers
  false then, before the first write and between batches); a failure listener must not take a `TimeoutException` of
  this kind for a client that left, and must not cancel a run on it (the plan's step 3); what bounds the computing is
  the run's deadline, not the idle timeout.
- A failure listener is called once. Where nothing failed before, it was called after the answer with `EofException`
  when the client closed its connection (the two listener modes): not a failure of the answer either.
- Not run: `setMinResponseDataRate` (a reader that reads slowly but never stops), which the idle timeout does not
  bound and `WriteStall` did not either.

## 10. What stands between core and "no JDBC for DuckDB" (read and counted, 2026-12-12, main at `9db5e751`)

- **The product** names `jdbc:duckdb` in one class (`exec/DuckDbConnector.java`: a file's URL, and the in-memory
  database's open).
- **The tests** hold the platform's DuckDB as a `java.sql.Connection`: `TestBackends.platform()` and `platformFile` at
  332 call sites (core's tests 232, compatibility's 52, the test runner's 42, `spec` 4, `pct` 2), and
  `TestSessions.over(Connection)` at 112 (core 82, compatibility 20, the test runner 7, `pct` 3); 25 test files name
  `jdbc:duckdb` themselves (`git grep -l "jdbc:duckdb" 9db5e751 -- '*/src/test/*'`); the driver's own classes
  (`org.duckdb`) are used by the product's `DuckDbCells` (the side module `core/src/main/duckdb`) and by three test
  classes (`DuckDbBackend`, `CypherValues`, `SqlParity`). A session on the C binding has no `Connection` to hand them.
- **Two copies.** The JDBC driver loads its native library from a copy it unpacks to a temporary file
  (`DuckDBNative`: `createTempFile`, then a load by path); the C binding loads the path it is given. Two paths are two
  copies of DuckDB in one process: an in-memory database exists in one of them only, and one file opened by both is
  two engines on one file.
- **The library has what the binding needs.** `libduckdb_java.so_linux_amd64`, taken out of the pinned driver jar,
  exports 541 `duckdb_*` symbols of the C API beside its JNI ones, among them `duckdb_execute_prepared_streaming`,
  `duckdb_pending_prepared_streaming`, `duckdb_stream_fetch_chunk`, `duckdb_fetch_chunk`, `duckdb_data_chunk_to_arrow`,
  `duckdb_interrupt`, `duckdb_query_progress`, `duckdb_appender_create`, `duckdb_bind_decimal`, `duckdb_bind_date`,
  `duckdb_bind_timestamp`, `duckdb_bind_hugeint`, `duckdb_bind_blob`, `duckdb_create_instance_cache`. The warehouse's
  binding (`Duck.java`) binds `duckdb_execute_prepared` and `duckdb_fetch_chunk`, not the streaming calls, and binds
  varchar, int64, double, boolean and null alone.
- **One lookup by name in the binding.** The folder's calls into C are `java.lang.foreign` downcalls. One class is
  more: `AuthenticatedUser.java` (172 lines) gives DuckDB three callbacks for the warehouse's
  `system.main.authenticated_user()`, and finds them by name:
  `MethodHandles.lookup().findStatic(AuthenticatedUser.class, u.method(), ...)` (:60 to :63) over the strings
  `"onBind"`, `"onExecute"`, `"onCopy"`, three `private static` methods of its own (its comment: "bound once through
  `MethodHandles.Lookup`: no reflection"). `Database.java` registers it for every database (:30), binds a
  principal a connection (:73), names it in each connection's `current_user()` and `session_user()` macros (:75 to
  :76) and forgets it at close (:175); `Conn.java` unbinds (:259). It is the only such site in `warehouse/src/main/java`
  (`grep` for `findStatic`, `MethodHandles.lookup`, `Class.forName`, `setAccessible`, `getDeclared`). Core gives
  DuckDB no Java callback today (nothing in `core/src/main` registers one), so its sessions need none (to confirm in
  the plan's 8a).
- **The product opens no cloud database today.** `Sessions.openingFor` refuses a connection that carries a credential,
  and the Snowflake, Databricks, BigQuery and ClickHouse connectors answer `notOpened`: the server reads in-memory
  DuckDB, H2 and SQLite, DuckDB and SQLite files, and PostgreSQL, MariaDB and Trino by a URL with no credential.
- **Exec sets no fetch size and no timeout, and cancels nothing:** no `setFetchSize`, `setQueryTimeout` or
  `Statement.cancel()` in `core/src/main/java`.

## 11. Step 2's limits on Jetty (`probes/LimitsSpike.java`, 2026-12-12)

The four spikes the plan's step 2 names, run before the design's sign-off so its limits table rests on runs. Jetty
12.1.16's four core jars and `slf4j-api` 2.0.20, JDK 25, this container (4 cores), one JVM a run.

**(a) A limit on the data routes alone (`QoSHandler`).** A pool of 8 threads (1 acceptor, 1 selector), the handler
wrapped in a `QoSHandler` with `includePath("/data/*")` and `setMaxRequestCount(2)`, no bound on the wait. Twenty data
requests of 1 s each sent at once, `/health` asked every 100 ms meanwhile:

- all twenty answered, the first at 1,085 ms and the last at 10,093 ms; never more than 2 ran at once; 18 waited;
  none was refused or expired;
- the pool's busy threads were at most 5 of 8 with 18 requests waiting: a waiting request holds no thread;
- `/health` answered in 80 ms at worst with every data slot taken.

**(b) A reader that is slow but never stops.** A minimum response rate of 256 KiB/s, set two ways:
`HttpConfiguration.setMinResponseDataRate`, which 12.1.16 marks deprecated for removal, and its replacement,
`MinimumDataRateHandler(0, 256 KiB/s)`. Three clients: a trickle (4 KiB every 100 ms, about 40 KiB/s, of a 16 MiB
body), a steady reader (640 KiB/s, 8 MiB), and a fast reader of a handler that pauses 1 s after each 64 KiB (a query
computing between batches, 1 MiB).

| | The trickle, 40 KiB/s | The steady reader, 640 KiB/s | A fast reader, the handler pausing 1 s a batch |
|---|---|---|---|
| The setting (deprecated) | not cut: all 16 MiB written by 324,668 ms, read by 425,320 ms | whole, 17,623 ms | whole, 16,087 ms |
| `MinimumDataRateHandler` | cut at 36,126 ms after 4,096 KiB, "write rate is too low"; the client got 4,160 KiB and no terminal chunk | whole, 17,627 ms | **cut at 1,072 ms after 64 KiB, "write rate is too low"** |

- The setting cut nothing here. The handler measures bytes over the time since the request began, so it cannot tell
  a slow reader from a query that is slow to produce: it cut an honest answer after its first batch. Neither is
  usable for a server whose answers are computed as they are written.
- So a reader that is slow but never stops is not bounded by a Jetty setting. What bounds it is the run's deadline
  (the plan's step 3), which runs to the answer's last byte.

**(c) The threads Jetty takes for itself.** A default `ServerConnector` on a `QueuedThreadPool` of P0's handler count,
`max(8, 2 x cores)`, at four core counts (`-XX:ActiveProcessorCount`):

| Cores | The pool | Acceptors | Selectors | Leased from the pool | The pool's reserved threads, at most |
|---|---|---|---|---|---|
| 2 | 8 | 1 | 1 | 2 | 1 |
| 4 | 8 | 1 | 1 | 2 | 1 |
| 16 | 32 | 1 | 2 | 3 | 4 |
| 64 | 128 | 1 | 8 | 9 | 16 |

- Jetty leases its acceptor and selectors from the same pool as the handlers: 2 to 9 threads here, the selectors
  growing with the pool's size. A pool of 3 is refused at start ("Insufficient configured threads: required=3 <
  max=3"); 4 starts.
- So the pool is P0's handler count plus what Jetty leases, or P0's handlers lose that many threads.

**(d) A logging provider of our own, with no service file.** With no provider slf4j prints three warnings ("No SLF4J
providers were found", ...) and Jetty logs nothing. With `System.setProperty("slf4j.provider", <our class>)` as the
first statement of `main`, Jetty's five start and stop lines reached our logger and the three warnings went; slf4j
printed one line of its own on stderr (`SLF4J(I): Attempting to load provider ... specified via "slf4j.provider"
system property`). The provider is about 60 lines over `slf4j-api`'s own helper classes. slf4j loads the class the
property names by its name (`loadExplicitlySpecified`); the other route, a `META-INF/services` file read by the JDK's
`ServiceLoader`, was not run.

## 12. HTTP/2 on the same server (`probes/Http2Spike.java`, 2026-12-12)

**Question** (the user, 2026-12-12): "Does http2 help?  Does everything support that".

Jetty 12.1.16's four core jars and `slf4j-api`, and three more jars for HTTP/2 without TLS: `jetty-http2-server`
(50 KB), `jetty-http2-common` (219 KB) and `jetty-http2-hpack` (39 KB), 309 KB together, as section 4 counts;
`jetty-http2-server`'s POM names `jetty-server`, `jetty-http2-common` and `slf4j-api`, nothing else. One connector
with an `HttpConnectionFactory` and an `HTTP2CServerConnectionFactory`, so one port answers both protocols. JDK 25,
this container.

**(a) A client that gives up 2 s into a computation of 8 s,** before any byte of the answer (section 8's case):

| The client | Protocol | Jetty's failure listener | The handler |
|---|---|---|---|
| closes its connection | HTTP/1.1 | never called | computed all 8 s and wrote its answer |
| closes its connection | HTTP/2 | called at 2,008 ms (`EofException`) | stopped at 2,019 ms |
| resets its stream (a raw `RST_STREAM`) | HTTP/2 | called at 2,042 ms (`EofException: Reset cancel_stream_error`) | stopped at 2,046 ms |
| the JDK's `HttpClient` cancels its request | HTTP/2 | called at 2,003 ms (the same) | stopped at 2,011 ms |

After its cancel the JDK's client asked `/health` on the same connection and was answered in 2 ms.

**(b) A client that stops taking a 4 MiB answer,** idle timeout 3 s (section 4's case):

| The client | Protocol | The handler's write |
|---|---|---|
| reads nothing | HTTP/1.1 | failed at 3,013 ms (`TimeoutException: Idle timeout expired: 3000/3000 ms`), 3,392 KiB into the socket's buffers |
| reads its connection but never opens its window | HTTP/2 | failed at 3,008 ms (`TimeoutException: Idle timeout 3000 ms elapsed`); the client held 65,535 bytes and was sent `RST_STREAM` (code 8) at 3,007 ms |

- **What HTTP/2 gives:** Jetty reads an HTTP/2 connection all the time, so it learns that a client closed or
  cancelled while the handler still computes, and tells the handler's failure listener within 50 ms. Section 8's
  watch of the connection is HTTP/1.1's substitute for that. A cancel also costs the client no connection.
- **What it does not give:** anything for a slow reader. A reader that stops is cut by the same idle timeout on both.
  A reader that is slow but never stops was not run over HTTP/2; flow control paces the writer to the reader and cuts
  nothing, so section 11 (b)'s finding stands and the run's deadline is still what bounds it.
- **Who speaks it** (the JDK's client as run here; the others by their own documentation, not run): the JDK's
  `HttpClient` asks for HTTP/2 by default and had it without TLS from its first request. curl speaks HTTP/2 without
  TLS only when told to (`--http2`, `--http2-prior-knowledge`). Browsers speak HTTP/2 over TLS only. Python's
  `requests` speaks HTTP/1.1 only (`httpx` has HTTP/2 as an option). A proxy in front of a server commonly speaks
  HTTP/1.1 to it, whatever its own clients speak.
- **So** HTTP/1.1 stays the protocol every client has, and the watch stays with it. HTTP/2 would be a second
  protocol beside it, for the clients that have it: three jars, and every limit of step 2 and every ending of steps
  3 and 7 proven a second time (over HTTP/2 a cut answer is a reset stream, not a body without its last chunk).
- Not run: HTTP/2 over TLS (two more jars, `jetty-alpn-server` and `jetty-alpn-java-server`, 15 KB together), a big
  answer's speed under HTTP/2's windows, many streams on one connection against step 2's limit on data routes.

## 13. The baseline: each serving measure beside its floor (`probes/ServingBaselineProbeTest.java`, 2026-12-12)

**Question** (the user, 2026-12-12, asked what the scorecard's concurrency row means, and before any step was
started): "Should we actually measure that as part of this work at understand the number and what we want it to be in
our new version?  Same with speed and the others too?  Before we start".

**What ran.** The scorecard's own bench (`ArrowScorecardTest.generate`: 1,000,000 rows of the five columns of "Where
and with what", in a DuckDB file) and its own request (every row in id order, as Arrow: about 55 MB, from (g)'s
553,656,128 bytes at ten times the rows), the same rows taken five ways in one JVM:

| Path | What it is |
|---|---|
| over HTTP | `query/run` on the server, through a socket: the product, as the timing card measures it |
| the route in process | the same route called on the test's thread, its answer written to a counter: no socket, no HTTP |
| the raw JDBC read | the request's SQL sent through DuckDB's JDBC driver, a getter a cell: the card's reference for speed, and what the read costs before lite touches a row |
| DuckDB's Arrow export | the same SQL's answer taken as DuckDB's Arrow stream, every buffer copied out (`Hand.java`, section 3): the read with no getter and no Java object a cell, the floor step 8 reads at |
| the engine alone | the same SQL's rows made into a temporary table inside DuckDB, none read out |

Each is taken once (the median of 7) and at 1, 2, 4 and 8 at once (the median of 5), with the process's CPU time
beside each wall time ("cores busy" is the one over the other). Then the same with DuckDB held to one thread, the
card's first byte and run-ahead, memory, lite's JSON, and `/health` under load. The probe asserts nothing about a time.

**Where.** Three runs in this session's container (Linux x86-64, an Intel Xeon at 2.3 GHz, 4 processors on 4 cores, 15
GB, nothing else running) and two on GitHub's `ubuntu-24.04` runner, the machine that judges the timing card (an AMD
EPYC 7763 the first time and an Intel Xeon Platinum 8573C the second, each **4 processors on 2 cores**:
`/proc/cpuinfo`'s `siblings` 4, `cpu cores` 2). JDK 25, DuckDB's JDBC driver
1.5.6.0, the server's pool at 8 threads, on both. The runs on GitHub were dispatches of the perf lane (`gate.yml`,
`gates=perf`) on a scratch branch that builds the probe as the probe's header says
(`claude/serving-path-baseline-probe-2f1ffk`, never merged): runs 48985110820 and 48985809445, the second with one
more printed line so that the cache held no answer for it. The container's first run
was an earlier form of the probe, with no Arrow path and no JSON, and its memory was taken in the one JVM, so its
memory figures are not used. Every run's printed lines are in `baseline/`.

### (a) One request

Milliseconds, the median of 7:

| Path | Container, run 1 | run 2 | run 3 | GitHub, run 1 | run 2 | Cores busy |
|---|---|---|---|---|---|---|
| over HTTP | 931 | 861 | 879 | 1,014 | 764 | 1.2 to 1.3 |
| the route in process | 846 | 871 | 852 | 979 | 699 | 1.2 to 1.8 |
| the raw JDBC read | 546 | 504 | 508 | 593 | 432 | 1.2 to 1.3 |
| DuckDB's Arrow export | | 79 | 76 | 87 | 64 | 2.2 to 2.6 |
| the engine alone | 61 | 59 | 62 | 86 | 59 | 3.1 to 3.4 |
| speed, as the card has it (HTTP over the JDBC read, times 100) | 170 | 170 | 172 | 171 | 176 | |
| HTTP over DuckDB's Arrow export, times 100 | | 1,090 | 1,146 | 1,159 | 1,176 | |

- **Where a request's time goes** (the container's three runs; GitHub's two in brackets): the engine, about 60 ms,
  7% (86 and 59 ms, 8%); reading the rows out a getter a cell, 445 to 485 ms more, about half (507 and 373 ms, half);
  lite's own work on those rows, the batch filled a row at a time and the writer reading it back a cell at a time,
  300 to 367 ms more, a third to two fifths (386 and 267 ms, 38% and 35%); the server and its socket, 85, -10 and 27
  ms, inside the spread between runs (35 and 65 ms).
- **A request is one thread's work:** it keeps 1.2 to 1.3 of the machine's 4 processors busy.
- **The floor:** DuckDB's own export of the same rows, copied out, is 64 to 87 ms. The request is 11 to 12 times
  that, in each of the four runs that took it. (`Hand` alone in a JVM of its own, on one connection, in the
  container, `Hand bench.duckdb 5` with the request's SQL: 154 ms the first read, then 56, 55, 55 and 55 ms,
  50,513,954 buffer bytes copied out each time. Here each read opens its connection.)
- **Speed as the card has it** read 170, 170, 172, 171 and 176: the steadiest number here, on every machine.

### (b) Several at once

Four at once, the card's case: the time for all four in ms; the card's ratio (that time over four singles, times 100:
100 is one at a time, 25 is free); millions of rows a second.

| Path | Container, run 1 | run 2 | run 3 | GitHub, run 1 | run 2 |
|---|---|---|---|---|---|
| over HTTP | 1,198; 32; 3.3 | 1,167; 33; 3.4 | 1,169; 33; 3.4 | 2,057; 50; 1.9 | 1,624; 53; 2.5 |
| the route in process | 1,081; 31; 3.7 | 1,068; 30; 3.7 | 1,075; 31; 3.7 | 1,929; 49; 2.1 | 1,542; 55; 2.6 |
| the raw JDBC read | 651; 29; 6.1 | 636; 31; 6.3 | 662; 32; 6.0 | 1,257; 52; 3.2 | 1,010; 58; 4.0 |
| DuckDB's Arrow export | | 185; 58; 21.6 | 194; 63; 20.5 | 242; 69; 16.5 | 195; 75; 20.5 |
| the engine alone | 204; 83; 19.6 | 203; 86; 19.6 | 203; 81; 19.7 | 288; 83; 13.9 | 214; 90; 18.7 |

The ratio at two and at eight at once (the container's three runs; GitHub's):

| Path | Two at once | Eight at once |
|---|---|---|
| over HTTP | 55, 55, 54; 56, 55 | 30, 31, 32; 50, 53 |
| the raw JDBC read | 50, 66, 56; 56, 56 | 28, 32, 31; 51, 58 |
| DuckDB's Arrow export | 83, 81; 83, 82 | 59, 57; 66, 71 |
| the engine alone | 98, 99, 94; 91, 93 | 77, 81, 79; 77, 86 |

With DuckDB held to one thread (`SET threads TO 1` on a connection kept open; another connection read `threads` as
1): one request, and all of four at once, in ms.

| Path | One: container's runs; GitHub's | Four at once: container's runs; GitHub's |
|---|---|---|
| over HTTP | 905, 906, 937; 1,018, 775 | 1,070, 1,031, 1,102; 1,953, 1,555 |
| the raw JDBC read | 562, 554, 587; 645, 482 | 604, 588, 659; 1,204, 986 |
| DuckDB's Arrow export | 134, 139; 138, 112 | 156, 169; 217, 176 |
| the engine alone | 159, 157, 166; 155, 121 | 154, 161, 164; 267, 198 |

- **The server adds nothing to what the machine allows.** At four at once the product reads 32 to 33 in the
  container and 50 and 53 on GitHub's runner; the raw JDBC read alone, with no server, reads 29 to 32 and 52 and 58.
  Nothing in the server makes requests wait on one another.
- **GitHub's 50 is its cores.** Its 4 processors are 2 cores' two threads each. A request is one Java thread's work,
  so four at once get about two cores' worth (two threads on a core do a little more than one's work), and every
  path that is one thread's work reads about 50 there: 49 to 58 at four at once across the product, the route in
  process and the raw JDBC read, and 46 to 51 with DuckDB held to one thread. The card pins the row at 50 and fails
  it above 57 (50 to 56 in the card's own five runs in this repository, 44 to 50 in the fork's four: step A's entry
  in `docs/gates/log/`), so on the runner that judges, the gate sits on what the machine allows: in the second run
  here the raw JDBC read, with no server at all, read 58. Step A's audit found the same from the other side: held to
  2 processors, the container read 58 to 67.
- **The row is low today because a request is slow in a way that overlaps.** Most of a request is one Java thread
  reading and writing cells, and four such threads share four processors well. DuckDB's Arrow export reads 58 to 63 in
  the container and 69 and 75 on GitHub, and the engine alone 81 to 86 and 83 and 90, because DuckDB already uses
  every processor for one request. Yet at four at once the export moves 20.5 to 21.6 million rows a second against the
  product's 3.3 to 3.4 (GitHub: 16.5 and 20.5 against 1.9 and 2.5). **So when step 8 takes the getter read away, this
  ratio should rise toward the export's own while the product becomes several times faster**: a gate on it would then
  fail the step it is meant to reward. What says "faster under load" is rows a second at four at once, beside the
  floor's in the same run.
- **DuckDB's threads are not what a request waits on.** Held to one thread, one request over HTTP takes the same
  (905 to 937 ms against 861 to 931) and four at once take less, not more (1,031 to 1,102 ms against 1,167 to
  1,198; on GitHub 1,953 and 1,555 against 2,057 and 1,624): at four at once DuckDB's threads and the requests' own
  compete for the same processors.
- Eight at once read as four do, on both machines: the pool is 8 threads, so none waited.

### (c) The first byte and the run-ahead

The first byte came at 68, 56 and 73 ms, 7%, 6% and 7% of the request (GitHub: 72 and 61 ms, 7% and 8%). The
run-ahead, the share of the answer's work done while a client that read 1 MB waits: 10%, 9%, 10% (GitHub: 7%, 7%).
The card pins them at 10 and 25.

### (d) Memory outside the heap

One JVM a case, its heap fixed at 512 MB and touched at its start (`-Xms512m -Xmx512m -XX:+AlwaysPreTouch`), so the
whole heap is resident throughout and what is resident beyond it is outside the heap: the JVM's own and DuckDB's. One
request to warm, the resident memory then ("at rest"), and its peak while N run at once, sampled every 5 ms
(`VmRSS`). The growth from rest to peak, in MB, at one, four and eight at once:

| Path | Container, run 2 | run 3 | GitHub, run 1 | run 2 |
|---|---|---|---|---|
| over HTTP | 121, 377, 663 | 120, 398, 688 | 122, 334, 722 | 122, 390, 722 |
| the raw JDBC read | 112, 372, 680 | 113, 342, 727 | 114, 361, 710 | 114, 381, 710 |
| the raw JDBC read, results streamed | 74, 258, 502 | 73, 260, 502 | 74, 259, 502 | 74, 260, 501 |
| DuckDB's Arrow export | 115, 365, 721 | 115, 392, 692 | 114, 354, 734 | 114, 390, 725 |

At rest the process held 612 to 619 MB without the server and 653 to 673 MB with it, 512 MB of it the heap.

- **An answer in flight holds about twice its size outside the heap,** and it is DuckDB's: about 115 MB for this 55
  MB answer, 83 to 100 MB each at four and eight at once, the same whether the server, the raw JDBC read or the Arrow
  export takes it. The driver builds the answer whole before its first row (section 6). Eight of these at once are
  0.7 GB that no heap limit sees and nothing bounds.
- **Streamed results** (`jdbc_stream_results`, the plan's step 4) lower it by a third here, to 74 MB, because this
  request sorts and a sort holds its input in the engine either way (section 6, where an unsorted read of 10,000,000
  rows fell from 718 MB to 294 MB).
- These figures repeat: within 2 MB at one at once across the four runs that took them, on three machines.

### (e) Lite's JSON

The same request with `"format": "json"`, the median of 5: 1,662 ms in the container's third run, and 1,898 and
1,507 ms on GitHub; 188, 187 and 197 against the Arrow request's 100; 70,001,216 bytes; **its first byte at 99%, 98%
and 98% of the request**, 1,647, 1,873 and 1,483 ms in. The answer is built whole and then sent (the plan's step 5).

### (f) `/health` while data requests fill the pool

Alone, `/health` answers in 0 ms at the median and 1 to 2 ms at worst (20 calls a run). With 16 data requests sent
at once to the pool of 8 threads, asked again every 20 ms until they end:

| | Container, run 1 | run 2 | run 3 | GitHub, run 1 | run 2 |
|---|---|---|---|---|---|
| `/health` at worst | 2,704 ms | 4,089 ms | 2,502 ms | 8,523 ms | 7,065 ms |
| all 16 answered whole in | 4,555 ms | 4,256 ms | 4,978 ms | 9,162 ms | 7,550 ms |

`/health` waits for a thread in the same line as the data requests, and the second eight wait for the first: nothing
is refused and no wait is bounded. (PR #165's live probe found 24 s with slow readers on the eight threads:
`PLAN.md`, section 6.)

### (g) The scorecard's own cards, the same day, in the container

`bazel test //core:arrow_scorecard_test //core:arrow_scorecard_heap_test //core:arrow_scorecard_timing_test
--cache_test_results=no`, 3 of 3 passed: 1,397 bytes of heap allocated a row (pinned 1,398) and 2,570 for every 100
bytes of the answer (pinned 2,573); 10,000,000 rows, 553,656,128 bytes, whole in a 256 MB heap; the timing card's
first byte 7, speed 178, concurrent 37, run-ahead 14.

### What the baseline says

- **Speed is step 8's.** Nine tenths of a request is Java work a cell at a time, in the driver's getters and in
  lite's batch and writer, over an engine that needs 60 ms. The floor, DuckDB's own export copied out, is 11 times
  faster. The HTTP server and the socket cost nothing that can be measured here, so the transport's step (Jetty) is
  about safety and should move no time: the server's share (HTTP over the route in process) read 110, 98 and 103 in
  the container and 103 and 109 on GitHub, and is what step 2 must not move.
- **The concurrency row measures the machine.** It reads the runner's cores today, and it should rise as the read
  gets cheaper (the export's own ratio is 58 to 75). What it was pinned for, a server gone back to one request at a
  time, is a yes-or-no a test can ask without a clock: a second request finishes while the first is held.
- **Memory outside the heap is unmeasured by the card and unbounded:** twice the answer, an answer in flight.
- **`/health` waits seconds behind data requests,** and a request beyond the pool waits with no bound and no answer.
- **JSON sends nothing until all of it is built.**

Not run: any database but DuckDB; a wider or a longer answer on these paths (sections 1 and 6 have 10,000,000 rows on
the JDBC read alone); a slow reader (PR #165's live probe); a client that leaves (section 8); macOS, Windows, arm64.

## 14. The server choice revalidated: four servers under the same checks (`probes/Bake.java`, 2026-12-12)

**Question** (the user, 2026-12-12): "Can we revalidate our server choice? Should we compare some of most minimal but
battle tested product java servers? I wonder if there are better choices?", and then: "Why not helidon".

**Why it was owed.** Until here Jetty was the only server run (sections 4, 9, 11, 12); Tomcat's jar was named once,
"not run". The choice had never been set beside another.

### (a) What each one is, as published

Each candidate's newest release on Maven Central on 2026-12-12, resolved with Maven (`dependency:copy-dependencies`,
the runtime scope) into a folder of its own: the jars a server needs as run. `servers/closures.txt` lists every jar
with its size, and each closure's class files' level, read from the jars, at that file's end.

| Server | Release | Jars as run | Size | Class files, the closure's highest | What it is |
|---|---|---|---|---|---|
| Jetty's core (`jetty-server`) | 12.1.16 | 5 | 2.4 MB | Java 17 | a server with handlers of its own, no servlet API; `slf4j-api` is the fifth jar |
| Undertow's core (`undertow-core`) | 2.4.4.Final | 11 | 3.7 MB | Java 17 | a server with handlers of its own; XNIO (2 jars), `jboss-logging`, `jboss-threads`, `wildfly-common`, `wildfly-client-config`, four `smallrye-common` jars |
| Tomcat embedded (`tomcat-embed-core`) | 11.0.30 | 2 | 3.7 MB | Java 17 | a servlet container; the servlet API is inside the jar; the second jar is 13 KB of annotations |
| Helidon SE's server (`helidon-webserver`) | 4.5.7 | 34 | 2.9 MB | Java 21 | a server on virtual threads, a request a thread |
| the same | 27.0.2 | 33 | 3.1 MB | **Java 27** | its current line: does not load on the build's JDK 25 |
| Netty's HTTP codec (`netty-codec-http`) | 4.2.22.Final | 9 | 3.6 MB | Java 11 (its own jar 8) | a toolkit: channels, an HTTP codec, handlers to compose; no server |
| Apache HttpCore (`httpcore5`) | 5.5.1 | 1 | 1.0 MB | Java 8 | a toolkit under Apache's HTTP client, with a server bootstrap; no other jar, no logging API |
| Grizzly (`grizzly-http-server`) | 5.0.3 | 3 | 1.5 MB | Java 21 | GlassFish's server |
| Vert.x (`vertx-core`) | 5.2.4 | 23 | 10.5 MB | Java 17 (its own jar 11; Jackson's are 17) | an event loop on Netty, with Jackson |
| the JDK's own (`jdk.httpserver`) | the JDK's | 0 | | | today's: its pool and `WriteStall` are ours (P0) |

### (b) Which were run, and why those

Four were run: Jetty, Undertow, Tomcat and Helidon 4.5.7 (the line that loads on JDK 25). Each is a whole server
whose limits are settings. The others, read from their jars and not run:

- **Netty and HttpCore are toolkits.** Netty ships a write timeout, an idle state and a bound on a body
  (`WriteTimeoutHandler`, `IdleStateHandler`, `HttpObjectAggregator`), and HttpCore a server bootstrap and timeouts on
  reads; neither has routes, a blocking stream over its channel, a limit on some paths, or a stop that waits. Those
  would be ours to write and to test, which is what this step exists to stop doing.
- **The JDK's own** is what the product has: section 13's `/health` at 2.5 to 8.5 s behind data requests, and
  `WriteStall` and the pool, are it.
- **Grizzly** has an idle timeout, a suspend and a graceful stop (`IdleTimeoutFilter`, `SuspendContext`,
  `GracefulShutdownRunner`); it was left out, by judgement and not by any measurement here, as the least used of the
  whole servers outside the application server it comes from. **Vert.x** is 23 jars and an event loop a blocking
  database read does not belong on.

### (c) The checks

One program (`probes/Bake.java`): seven routes written against a small exchange (a request's method, path, query and
body; an answer's status, length and stream: step 0's contract in small), and a client on raw sockets. Each server has
an adapter (`probes/JettySut.java`, `UndertowSut.java`, `TomcatSut.java`, `HelidonSut.java`: 104, 93, 111 and 80
lines) that sets each limit with classes that server ships; what an adapter had to write itself is said under the
table. One JVM a check, the build's JDK 25, a 4-processor container, loopback. The settings: 8 threads, 2 requests at
once on the data routes (`/data/*`), 3 s for a client that takes no bytes, 1 MiB for a body, 10 s to stop. Every line
printed is in `servers/runs.txt`.

| Check | Jetty 12.1.16 | Undertow 2.4.4 | Tomcat 11.0.30 | Helidon 4.5.7 |
|---|---|---|---|---|
| A reader takes 1 KiB and stops; the limit is 3 s | the route's write failed at 3,011 ms | at 3,076 ms with the socket's write timeout; **not in 8 s with its idle timeout alone** | at 3,010 ms | **not in 8 s: no setting bounds a write** (its socket options are a connect and a read timeout) |
| `/health` meanwhile, at worst | 7 ms | 4 ms | 3 ms | 6 ms |
| A route computes 8 s before its first byte, the limit 3 s | whole, 200 | whole, 200 | whole, 200 | whole, 200 |
| A route computes 8 s between two writes | whole | whole | whole | whole |
| 20 requests at a data route that admits 2, on 8 threads: inside at once | 2 | 2 | 2 | 2 |
| `/health` meanwhile | 6 ms at worst | 7 ms | **no answer in 3 s**: the 18 that wait each hold a thread | 2 ms (the 18 wait on virtual threads) |
| the same on 200 threads | | | 2 ms | |
| A body of 2 MiB, its length stated, the limit 1 MiB | 413 | 413 | **200: read whole** | 413 |
| the same in chunks | 413 | **the connection closed, no answer** (the route's read throws) | **200: read whole** | 413 |
| A header of 64 KiB | 431 | 200 (its default is 1 MiB; a setting) | 400 | 400 |
| Stop with a request in flight | the request whole, then refused; 1.7 s | the same | the same | the same |
| 8 requests inside native code for 5 s, 4 processors, 16 threads: `/health` | 3 ms at worst | 6 ms | 3 ms | **no answer in 3 s** |
| those 8 answered in | 5.1 s | 5.1 s | 5.1 s | **10.0 s**: four at a time |
| the same with the JVM's virtual-thread scheduler given 32 threads | | | | 3 ms; 5.0 s |
| A client leaves while its route computes: the route is told | no (section 8's watch of the channel is how) | no | no, and a servlet has no listener for it | no, and no listener for it |
| 524 MB streamed, three times | 274, 248, 142 ms | 302, 260, 272 ms | 525, 516, 456 ms | 571, 424, 411 ms |
| Start to the first answer | 430 to 470 ms | 310 to 440 ms | 560 to 690 ms | 510 to 640 ms |
| Classes loaded, the JDK's and the probe's among them | about 2,700 | about 2,500 | about 3,000 | about 3,250 |

How each limit was set:

- **Jetty:** the connector's idle timeout with an idle listener that answers "not idle" (section 9); `QoSHandler` on
  `/data/*`; `SizeLimitHandler`; `GracefulHandler` and the server's stop timeout.
- **Undertow:** the socket option `WRITE_TIMEOUT` (XNIO's); `RequestLimitingHandler` under a path prefix;
  `UndertowOptions.MAX_ENTITY_SIZE`; `GracefulShutdownHandler`. On JDK 25 it printed, once: "sun.misc.Unsafe::
  invokeCleaner has been called by io.undertow.server.DirectByteBufferDeallocator ... will be removed in a future
  release".
- **Tomcat:** the connector's `connectionTimeout`; `SemaphoreValve`, subclassed to choose the paths (its
  `controlConcurrency` is there for that), which waits on the request's own thread; `maxPostSize`, which bounds a
  form's parameters and not a body a servlet reads; the service's graceful stop.
- **Helidon:** `maxPayloadSize`; `shutdownGracePeriod`; its limit is a whole listener's (`concurrencyLimit`), so the
  adapter holds a `FixedLimit` around the data routes itself. It runs every request on a virtual thread and offers no
  other. A virtual thread inside native code cannot be parked, so it holds one of the scheduler's threads, as many as
  the machine has processors by default: the native check is that, and a query in DuckDB's driver is a native call.

### (d) What it says

- **Jetty is the only one that passes every check but the client that leaves, which none of the four passes.** Its
  limits are classes it ships, with one line of ours: the idle listener that tells a reader that stopped from a route
  that computes (section 9). It is the smallest of the four whole servers by bytes (5 jars, 2.4 MB); Tomcat is fewer
  jars.
- **Undertow is the nearest.** It has the same kinds of setting (a limit that queues without a thread, a body's
  bound, a stop that waits) and HTTP/2 inside its core jar. Against it: eleven jars under seven project names (Undertow,
  XNIO, JBoss Logging, JBoss Threads, WildFly Common, WildFly Client Config, SmallRye Common); a body over
  the limit sent in chunks is a dropped connection, not a 413, unless the route catches the read's failure; its idle
  timeout is not the setting that cuts a stalled reader; and it calls a JDK internal the JDK says it will remove.
- **Tomcat is the fewest jars** (one, with 13 KB of annotations) and the same cut of a stalled reader with no
  listener to write. Against it: the servlet API and its container; the only wait it ships holds a thread, so
  "control routes always answer" becomes a matter of how many threads (true at 200 until 198 requests wait); no bound
  on a body; and its one jar is larger than Jetty's five.
- **Helidon does not fit this workload.** A stalled reader holds its request, and its database, for as long as it
  likes. Its requests are virtual threads, and eight of them inside native code on four processors stopped `/health`
  and ran four at a time; the cure is a JVM-wide flag that makes the scheduler a pool of platform threads again. Its
  current line needs Java 27, and either line is 33 or 34 jars.
- **None of the four tells a route that its client left while it computes.** Section 8's watch of the connection's
  channel is the answer for Jetty, which hands the channel over; whether the other three do was not looked for.
- **Speed is not what chooses.** The slowest moved 524 MB in half a second; section 13 found the server's share of a
  request too small to measure.

**Answer: Jetty's core stands.** What would change it: a wish for one jar above all (Tomcat, and then the wait and
the body's bound are ours), or HTTP/2 without three more jars (Undertow).

Not run: TLS and HTTP/2 on any but Jetty (section 12); many connections at once (this is a check of behaviour, not a
load test); each server's request log; Netty, HttpCore, Grizzly and Vert.x (read from their jars, above); how long
each project has been run in production, which nothing here measures.

## 15. The knee: how many queries at once (`probes/KneeProbeTest.java`, 2026-12-12)

**Question** (the user, 2026-12-12, of step 2's limits): "what is the expert way to do this".

**Why it was owed.** Step 2 was built admitting `max(8, 2 x processors)` queries at once: a number chosen, not
measured. Section 13 (b) ran 1, 2, 4 and 8 exports at once on main, for their time; nothing had measured where what
the server finishes a second stops rising, what a level costs in memory, or a short query.

**What was run** (`knee/runs.txt` holds every line). One DuckDB file of 10M rows, through `query/run` on Jetty over a
socket, on PR #270's branch, in the session's container (4 processors, 15 GB). Two requests: a group-by over every
row (100 groups back, JSON, 73 ms alone: the database is the work) and the scorecard's export (every row, sorted,
Arrow, 553 MB, 12 s alone: the answer is the work). Each client sends its request again as soon as it is answered,
20 s a level. First with the transport's own limit out of the way, so the number of clients is the number inside;
then 16 clients with the limit at the processors.

### (a) The numbers

No limit (as many inside as clients):

| At once | Group-by: a second | a request | Export: MB a second | a request | resident, peak |
|---|---|---|---|---|---|
| 1 | 13.7 | 73 ms | 46 | 11.9 s | 1.7 GB |
| 2 | 23.0 | 87 ms | 90 | 12.2 s | 2.6 GB |
| 4 | 32.4 | 123 ms | 140 | 15.8 s | 4.4 GB |
| 8 | 38.3 | 209 ms | 134 | 33.0 s | 8.5 GB |
| 16 | 38.5 | 416 ms | not run in run 2; in run 1, the process killed for memory (the kernel's log: anon-rss 12,670,540 kB, about 12.1 GiB) | | |

(Run 2, but the export at 16; run 1's exports read 42, 85, 149 and 143 MB a second and 1.5, 2.5, 4.1 and 7.7 GB. The
group-by's resident memory stayed under 0.8 GB at every level.)

Sixteen clients, at most 4 inside (the processors), the rest waiting outside the database:

| Request | A second | a request, as its client saw it | resident, peak |
|---|---|---|---|
| Group-by | 39.8 and 39.2 (two runs) | 402 and 409 ms | 1.2 GB |
| Export | 147 and 170 MB | 60 and 52 s | 4.5 GB |

### (b) What it says

- **Nothing is finished faster with more than the processors inside.** The export stops rising at 4 and is no faster
  at 8. The group-by seemed to rise to 8 (38.3 a second against 32.4 at four clients), but with 16 clients and four
  inside it finishes 39 to 40 a second: the rise was the four clients' own turnaround leaving a place empty, not the
  database doing more.
- **What more inside costs is memory, and time.** A running export holds about 1 GB outside the heap: twice its
  answer's size, as section 13 (d) found of a smaller one (the driver builds the answer whole before its first row,
  until step 4's cursors). Eight at once took twice the memory and twice the time of four for the same bytes a
  second; sixteen ended the process. With four inside, sixteen clients were all answered, at the best rate measured,
  inside 4.5 GB.
- **So the limit's default is the processors**, not `max(8, 2 x processors)`: on this machine the built default (8)
  is the row that doubles memory and time for nothing. This is for a database that computes in this process
  (DuckDB). A query that waits on a database elsewhere (Postgres, Snowflake, BigQuery) uses none of this machine's
  processors while it waits, and its right number is that database's; step 6's kept databases, one bound a
  database, is where that is set. Until then the one limit is a setting, so a deployment in front of a warehouse can
  raise it.
- **What a waiting client sees** is its turn's wait: 52 to 60 s a request with sixteen exports and four inside. The
  wait is not bounded until step 6's "busy".
- **The limit is what bounds memory today**: the number inside times twice an answer's size, and an answer's size
  is the client's to choose. Step 4's cursors take the answer's size out of it.

### (c) A defect it found: a short query on a DuckDB file can fail when requests overlap

- **What was seen.** At 4 at once the group-by was refused 29 times of about 650 (run 2), and 11, 11 and 8 times in
  three more levels (run 5); with 16 clients and at most 4 inside, 6 and 41 times of about 790. Never at 1, 2, 8 or
  16 inside. Each is a 500 from where the server opens the file (`exec/Sessions.open`, the driver's
  `getConnection`): `Binder Error: Unique file handle conflict: Cannot attach "bench" - the database file "..." is
  already attached by database "bench"`.
- **It is not Jetty's.** The JDK's server, on step 0's branch with main merged, refused 7 of about 570 at 4 at once
  and none at 1, 2, 8 or 16 (run 4).
- **Its trigger is the file opened and closed once a request** (step 6's "today": "a file or server database is
  opened anew for every request"). With one connection to the file held open in the process beside the requests,
  three levels at 4 at once had no refusal, and finished 40 to 41 requests a second against 30 to 36 (run 5).
- **Its cause was not found.** The driver alone, N threads each opening the same 10M-row file, running the query and
  closing, refused nothing at 1 to 16 threads (`probes/AttachRace.java`), so what in the server's path makes the
  difference is not known. That the database is closed while another request opens it fits every run (no refusal
  while some connection always holds the file: one held on purpose, or 8 or 16 requests always inside) and is
  unproven.
- **What follows.** Step 6 as planned keeps in-memory databases and leaves a file's database as today. Today is wrong
  where requests overlap: a file's database wants keeping too, at least across overlapping requests. It is a
  decision for the user (D27).

Not run: a database elsewhere (Postgres or a warehouse), where a query's wait uses none of this machine's
processors; another machine (every number is this container's, one run or two a level); H2; lite's JSON for a large
answer; requests of mixed kinds at once.

## 16. The limits as flags and the provider by its service file, run on the shipped binary (2026-12-12)

What section 15 recommended, as built on the user's answers of that day (`PLAN.md` section 3: "should it all be
configurable based on server size and connection pool config"; "For logs your pick"), and section 11's two runs left
"for the step's code": the request's line through the provider, and the provider found by a service file. Run on the
machine of section 15 (4 processors), with `bazel-bin/core/server 18473 --max-queries 3 --max-body 8`.

*Where the figures come from (2026-12-13):* the start, the refusal of `--stop-wait -3` and the held-limits runs below as
printed, in `results/16-flags/`. Not kept: the other three refusals and their exit code 2, the run of `TransportLimitsTest` with the fix taken out ("3 of 8 waiting") and the
one SIGTERM run on the binary ("exit after 65 ms"), read off the console at the time; the stop timings after the
follow-up are the auditor's, as #273's description records them.

- **The limits in force, said at the start** (standard output): `Limits: 3 queries at once (--max-queries), 4 other
  requests (--max-control), a body of 8 MiB at most (--max-body), a stop that waits 10 s (--stop-wait); 4
  processors`. With no flag the first number was 4, the processors, in that build; it is 8 since the first audit
  (`max(8, 2 x cores)`, `main`'s number: `PLAN.md` section 3), and the line then reads `Limits: 8 queries at once
  (--max-queries), 4 other requests (--max-control), ...`.
- **The provider by its service file** (standard error, whole, the JVM's own two "Picked up" lines and the server's
  note on `--sources` aside): slf4j prints nothing of its own, neither section 11's three warnings nor the one line
  the property cost; Jetty's lines and each request's line arrive on the JDK's logger, one line each.

  ```
  2026-12-12T19:36:43.126+0000 INFO org.eclipse.jetty.server.Server: jetty-12.1.16; built: 2026-12-02T05:03:45.067Z; git: dce2fbc10abcc2da9f2bbbe3cebbc319102b21a8; jvm 25.0.4+7-LTS
  2026-12-12T19:36:43.170+0000 INFO org.eclipse.jetty.server.AbstractConnector: Started oejs.ServerConnector@6b26e945{HTTP/1.1, (http/1.1)}{127.0.0.1:18473}
  2026-12-12T19:36:43.171+0000 INFO org.eclipse.jetty.server.Server: Started oejs.Server@318ba8c8{STARTING}[12.1.16,sto=10000] @47ms
  2026-12-12T19:36:43.769+0000 INFO com.legend.server.request: GET /health 200 0 15 32
  2026-12-12T19:36:43.777+0000 INFO com.legend.server.request: POST /health 200 0 15 1
  2026-12-12T19:36:43.807+0000 INFO com.legend.server.request: POST /api/lite/v1/model/check 413 0 474 13
  ```

  The last line is a body of 9 MB against `--max-body 8`: refused, a 413, by the transport.
- **A value out of its range refuses the start by name**, exit code 2 each: `--max-queries 0` ("--max-queries must
  be from 1 to 10000, not 0"), `--max-control lots` ("--max-control takes a whole number from 1 to 10000, not
  lots"), `--max-body 4096` ("--max-body must be from 1 to 2047, not 4096"), `--stop-wait -3` ("--stop-wait takes a
  whole number from 0 to 3600, not -3").
- **Both limits full, `/health` answers:** `TransportLimitsTest`, at 2 and 2: two queries inside and six waiting, two
  of another route inside and four waiting, and twenty health checks each answered at once; the queries then let go
  all run while the other routes' line still stands.
- **And at larger limits, since the first audit** (`PLAN.md` section 3; 2026-12-12). The audit held every slot of
  both limits on the shipped binary with requests whose body never comes (its script, kept as
  `probes/shipped_starve.py.txt`) and asked for `/health`: answered on 4 and 5 processors, and unanswered in 8 s from 6
  processors up or with `--max-queries 8` or more, because Jetty by default parks `max(1, ceilPow2(min(processors,
  threads / 8)))` of the pool's threads for itself and a parked thread serves no job of the pool's queue. With
  `setReservedThreads(0)`, the same script on the rebuilt binary (`-XX:ActiveProcessorCount=N`, `--write-stall 29`):

  | Processors | Flags | Held inside | `/health` with both limits full, three checks |
  |---|---|---|---|
  | 4 | none | 8 queries, 4 others | 200 in 3, 3, 1 ms |
  | 6 | none | 12 queries, 6 others | 200 in 3, 2, 1 ms |
  | 8 | none | 16 queries, 8 others | 200 in 3, 2, 1 ms |
  | 4 | `--max-queries 16` | 16 queries, 4 others | 200 in 3, 2, 1 ms |
  | 16 | none | 32 queries, 16 others | 200 in 3, 2, 2 ms |

  `TransportLimitsTest.healthAnswersWithBothLimitsFullHoweverLargeTheLimits` holds 16 and 16 inside with 8 more of
  each waiting, then asks 20 times in turn and 32 times at once; with the fix taken out it fails where the waiting
  lines should form (3 of 8 waiting: new connections get no thread).
- **A stop whose wait elapses** (`aStopWhoseWaitElapsesReturns`: a wait of 1 s, one route blocked): the stop returns
  after the wait, the request is cut, the port is let go, and the log has the one line "stopped with requests still
  inside after the wait of 1 s (--stop-wait): their connections were closed and their threads interrupted". Not run
  on the binary under SIGTERM with a query computing (the one run made held a request reading its body, which Jetty
  closes at once on a stop: exit after 65 ms, no stack trace). **The second audit ran it** (2026-12-12; its
  harness on the shipped jar's classes, a handler computing, `stop()` in a shutdown hook as `serve` registers
  it, then `kill -TERM`; its report is on #270): at waits of 2 s and 10 s the stop returned with no stack trace and
  the handler was interrupted, and standard error held no WARNING line, nor Jetty's own "Stopped" lines: the JDK's
  logging resets its handlers in a shutdown hook of its own, which runs at once, and the line comes after the
  wait. The test sees the line only because it stops outside a JVM's shutdown. At `--stop-wait 0` Jetty waits for
  no request and reports no elapsed wait, so there is no line at all, and its pool still gives the threads 2.5 s
  before it interrupts them and 2.5 s after (its default). Both are fixed in the follow-up to #270.
- **After the follow-up** (2026-12-12; the auditor's program, `probes/StopProbe.java`, on the jar built with the
  fix, `kill -TERM` with one request inside): at a wait of 2 s the line "WARNING: stopped with requests still
  inside after the wait of 2 s (--stop-wait): their connections were closed and their threads interrupted" is on
  standard error and the JVM is gone 2.5 s after the signal (3.0 s with a handler that ignores its interrupt); at
  10 s the same line and 10.5 s; at 0 no line, and the JVM is gone after 0.5 s (1.0 s with a handler that ignores
  its interrupt), where it was 2.5 s and 5 s. The line is written to standard error, as the server's own WARNING
  and NOTE lines are; the pool is given one second to stop in both cases (half before the interrupt, half after),
  which is Jetty's own number after a wait that ran out. Since the follow-up's audit (2026-12-12, nit 3) the line
  ends "an interrupt sent to their threads", not "their threads interrupted": the uninterruptible run shows a thread may not hear it.
- **Section 15's probe** (`probes/KneeProbeTest.java`) names the limits as they were when it ran
  (`JettyTransport.Limits`, `JettyTransport.maker`); they are core's `Transport.Limits` since, carried in
  `Transport.Listen`. Its rows "limit of 4 inside" were the build's default on that machine when it ran; since
  the first audit the default there is 8 (`max(8, 2 x processors)`), and those rows are `--max-queries 4`.

## 17. A streamed DuckDB read whose query fails late (`probes/StreamLate*.java`, 2026-12-12)

Step 4's first try: the driver's `jdbc_stream_results=true` on every DuckDB connection core opens (the URL's suffix
`;jdbc_stream_results=true` works as the property does), with a test of the step's own through `PlanRunner.stream`:
a statement that fails at its row 5,000,000, whose first rows must reach the writer before the typed failure does.
The test failed: no failure came at all. Then, with the driver's jar alone (`duckdb_jdbc`, one JVM a run, JDK 25):

*Where the figures come from (2026-12-13):* the probes' console was not kept; the figures in this section, the
times, the memory, the chunked counts and the test counts, are as read off it and written down at the time.

**The win, again** (`probes/StreamProbe.java`; 10,000,000 rows by 5 columns, `-Xmx512m`): the first row at 613 ms and
681 MB resident at the peak by default; 7 to 8 ms and 216 to 218 MB streamed, by the property or by the URL; the read
takes as long either way (5.3 to 6.1 s). Section 6's numbers, on another table.

**The failure** (`probes/StreamLate.java`; `SELECT CASE WHEN i = 5000000 THEN error('met late') ELSE CAST(i AS
VARCHAR) END FROM range(10000000) t(i)`, and the same with a cast that fails at that row):

| Driver | Mode | What the read does |
|---|---|---|
| 1.5.6.0 (pinned) | default | `executeQuery` throws "Invalid Input Error: met late"; no row is read |
| 1.5.6.0 (pinned) | streamed | `next()` returns false after 4,935,680 rows; nothing is thrown |
| 2.0.1.0 | streamed | `next()` throws "Invalid Input Error: met late" (`DuckDBNative.duckdb_jdbc_fetch`) |

- **Why, on 1.5.6.0** (read from its classes): `DuckDBResultSet.next()` takes an empty chunk from the native fetch as
  the end and sets `finished`; the engine's fetch returns no chunk on a failure and keeps the error on the result,
  which the driver never asks for.
- **Nothing in JDBC says so afterwards** (`probes/StreamLateAfter.java`, on a plain and on a prepared statement): a
  second `next()` is false; `Statement.getWarnings()` and `Connection.getWarnings()` are null; `getMoreResults()` is
  false; `getUpdateCount()` is -1; `close()` succeeds; the next statement on the connection answers. `ResultSet`'s
  own `getWarnings()` and `isAfterLast()` are not supported.
- **The driver's chunked results** (`DuckDBPreparedStatement.query()`, `DuckDBChunkedResult`;
  `probes/StreamLateChunked.java`) end the same way, short and silent, with or without the property, on 1.5.6.0
  (4,937,728 rows) and on 2.0.1.0 (4,587,520 and 4,395,008): `nextChunk()` reads `duckdb_fetch_chunk`'s null as
  the end, and `checkError()`, which asks `duckdb_result_error`, is private to the driver's package and called only
  when the result is made.
- **The C library reports it**: the two functions above are its own (`duckdb_fetch_chunk`, then
  `duckdb_result_error` on a null chunk), and the warehouse's binding declares both
  (`warehouse/.../duck/Duck.java`). Step 8's read asks after every null chunk.
- **Versions** (Maven Central, 2026-12-12): `duckdb_jdbc` 1.5.6.0 is the last 1.5; then 2.0.0.0, 2.0.0.1, 2.0.1.0.
  2.0.1.0 was run for these two probes only; no test of lite's has run on it.

So the switch cannot be turned on with the pinned driver: a query that fails after its first chunk (a division, a
cast, a `fail()` in a late row) would be answered as a whole, shorter result. The change is parked as
`probes/step4-streamed.diff` (the connector's two openings, the test, `ConnectorsTest`'s pinned URL), for the day
the driver under it raises the failure. `PLAN.md` D28.

**2.0.1.0 under lite's own tests** (2026-12-12; the pin moved in `tools/deps/jars_table.bzl` in a checkout, the
jar's sha256 `3f55cea5cac918c8b4f0519be019f2323fffbdc482dfcd5f73f54189ba9ad5ce`, never committed):

- `//core:core`, `//core:drivers` and `//core:duckdb_cells` build.
- `bazel test //core:core_tests_exec //tools/deps/... //tools/guards/...`: 33 of 34 targets pass;
  `//core:core_tests_exec` fails 35 tests, every one with "Binder Error: Deprecated lambda arrow (->) detected.
  Please transition to the new lambda syntax, i.e., lambda x, i: x + i".
- So DuckDB 2 refuses the arrow that lite's DuckDB dialect writes for every lambda (`x -> ...`). A move to it
  starts with the dialect (`lambda x: ...`, five characters longer a lambda, against SQL size pins that only go
  down; not measured), and what else moves (PCT, the corpus) cannot be read before that is done.
- The pinned version already has what the cursor needs in its C library (the bullet above). `PLAN.md` D28's
  recommendation is therefore the read through the C library, on the pinned version.

**2.0.1.0 under every test a PR runs** (2026-12-13; #272, a draft probe never to merge: the pin moved and the DuckDB
dialect's lambda written `lambda x: ...`; CI run 49029466275, beside main's run 49018566761 at its parent
`98570429ad`, where every one of the 34 targets below passes). 34 targets fail, 40 test cases, none red or flaky on
main; the grouped list is the probe's comment on #272. In short:

- **Answers move** (each the user's to bring, never a pin's edit): `ROUND(DOUBLE, 2)` of -31.415 is -31.41 on 2.0.1,
  -31.42 on 1.5.6 (`testDecimalDivide`, 11 test cases); `substr` over a column no longer clamps a start before the
  string (3 battery rows); Cypher patterns of more than one hop lose rows with no error (5 cases; cause not found).
- **The judges disagree**: DuckDB 2 adds a `LINE n:` context quoting the statement to an error's text, and the host
  and database judges send different statements (4 PCT date tests).
- **The rest**: two more sites write the arrow (`DuckDb.java` `REPEAT_VALUE` and the Variant elements check); 7 tests
  pin the arrow's text; size pins rise (the keyword is 5 characters longer); a failed prepare now aborts the
  transaction; the driver types a bare `NULL` column `"NULL"` and PIVOT's metadata `unknown`; the catalog gains a
  keyword and two types.

So D28 (a) moves answers on ordinary inputs and splits the judges; (b) stands.

## 18. The other drivers' cancel, from a second thread (`probes/DriverHomework.java`, 2026-12-12)

Step 3's homework ("each pinned driver's `cancel` run once"). The pinned jars alone, one JVM a run, JDK 25: H2 2.5.252
and sqlite-jdbc 3.53.1.0 in the process; PostgreSQL's driver 42.7.13 against a PostgreSQL 16 on this machine; MariaDB's
3.5.10 against the MariaDB the tests use (`@embedded_mariadb`, 11.4.13), each server started by hand. A statement that
computes for minutes (a sum over a cross product; SQLite: a recursive count); a second thread calls
`Statement.cancel()` one second in.

*Where the figures come from (2026-12-13):* MariaDB's runs, and each driver's cancel during a read, are in
`results/18-19-drivers/` as printed. H2's, SQLite's and PostgreSQL's rows of the table below, and the drivers' own
timeouts (1,023, 1,008 and 1,011 ms; SQLite's 120 s), are as read off the console at the time; that output was not
kept.

| Database | `cancel()` returned after | The run's thread ended after | What it saw | The connection afterwards |
|---|---|---|---|---|
| DuckDB (section 8) | | 2 ms | `SQLTimeoutException`, "INTERRUPT Error: Interrupted!" | |
| H2 | 0 ms | 6 ms | `JdbcSQLTimeoutException`, SQLState 57014, "Statement was canceled or the session timed out" | answers |
| SQLite | 0 ms | 5 ms | `SQLiteException`, code 9, `SQLITE_INTERRUPT` | answers |
| PostgreSQL, computing | 3 ms | 7 ms | `PSQLException`, SQLState 57014, "canceling statement due to user request" | answers |
| PostgreSQL, waiting (`pg_sleep`) | 3 ms | 9 ms | the same | answers |
| MariaDB, computing | 2 ms | 9 ms | `SQLTimeoutException`, SQLState 70100, code 1317, "Query execution was interrupted" | answers |
| MariaDB, waiting (`SLEEP`) | 2 ms | 9 ms | the same | answers |

Every one of the five stops within 10 ms of a cancel from another thread and leaves its connection usable. Three
more things the same program found:

- **A driver's own timeout** (`setQueryTimeout(1)`, set on the run's thread): H2 ended the statement at 1,023 ms,
  PostgreSQL at 1,008 ms, MariaDB at 1,011 ms. **SQLite did not:** the statement was still computing when the run
  was ended from outside, 120 s later. H2's and PostgreSQL's failure is the one a cancel gives, word for word;
  MariaDB's has a code of its own (1969, "max_statement_time exceeded"). So the driver's timeout cannot be the
  deadline on every database, and where it works the failure does not say why the statement stopped: the reason comes
  from the run's control, which knows who stopped it.
- **A cancel while the answer is read** (20,000,000 rows; the cancel as row 100,000 is read; a cursor each, as
  section 19 makes one):

  | Database | The read after the cancel |
  |---|---|
  | SQLite | the next row fails, `SQLITE_INTERRUPT`; nothing past row 100,000 |
  | H2, `LAZY_QUERY_EXECUTION=1` | the next row fails, 57014; nothing past row 100,000 |
  | MariaDB, fetch size 1,000 | the rows already sent are read, then it fails at row 182,000, 1317 |
  | PostgreSQL, fetch size 1,000, autocommit off | **nothing: the read went on to row 20,000,000 and ended as whole**, three runs of three |

  PostgreSQL's cancel is a message to the server, which acts on it only while it is working on a statement; between
  two fetches of a cursor it is waiting for the client, and the cancel finds nothing to stop (a reading of what was
  seen; its server's sources were not read). **So a cancel alone does not end a read by cursor:** the run's own
  thread must also see that it was told to stop, between batches, and stop reading. That fits the proposal of D21 as
  written (the second thread only signals; the run's thread does every read and write), and adds to it: the signal is
  two things, the driver's cancel and a mark the run's thread reads.
- **By default there is no read to cancel on three of them:** H2, PostgreSQL and MariaDB build the answer whole
  before its first row (section 19), so a cancel during the send, the first table's, is the only one there is until
  step 4.

Not run: Trino (its server is not unpacked in this container) and MongoDB (not JDBC: the connector's own session;
its cancel is to be read from the connector first).

## 19. How each driver reads an answer: whole, or as a cursor (`probes/DriverHomework.java`, 2026-12-12)

Step 4's homework ("one row of a table a driver: how it is made a cursor, run"). The same jars and servers as section
18. 5,000,000 rows of a whole number and a text of about 47 characters (233,888,896 characters in all), read to the
last row, under a heap of 96 MiB and of 1 GiB. Core today sets no fetch size and no property on any of them. The
runs as printed: `results/18-19-drivers/read.txt` and `maria.txt`.

| Database | Opened and read | Heap of 96 MiB | Heap of 1 GiB | First row after |
|---|---|---|---|---|
| H2 | as today | fails at the send: "Out of memory" (90108), no row | whole; 845 MiB of heap in use, 1,002 MiB resident | 2,773 ms |
| H2 | a fetch size of 1,000 | the same failure: a fetch size changes nothing | | |
| H2 | `LAZY_QUERY_EXECUTION=1` in the URL | whole | | 12 ms |
| SQLite | as today | whole | | 2 ms |
| PostgreSQL | as today | fails at the send: `OutOfMemoryError` | whole; 780 MiB of heap in use, 929 MiB resident | 2,955 ms |
| PostgreSQL | a fetch size of 1,000, in autocommit | the same failure: the fetch size is not used | | |
| PostgreSQL | a fetch size of 1,000, autocommit off | whole | | 313 ms |
| MariaDB | as today | fails at the send: `OutOfMemoryError` | whole; 473 MiB of heap in use, 595 MiB resident | 1,330 ms |
| MariaDB | a fetch size of 1,000 | whole | | 4 ms |

- **SQLite is a cursor as it is.** Nothing to change.
- **MariaDB becomes one with a fetch size alone.** No transaction, no property.
- **PostgreSQL needs both a fetch size and autocommit off:** the fetch size in autocommit was run and is not used.
  That is D10's question as the plan put it (a read inside a transaction, against `docs/TENET_CHARTER.md` A3), now
  with the run behind it. Its first row still waits for the server (313 ms here: `generate_series` is built whole
  there before the first fetch).
- **H2 has a setting for it, not a fetch size:** `LAZY_QUERY_EXECUTION=1`. Not read yet, and to be read before it is
  used: what H2's documentation says the setting excludes, and what a second statement on the connection does to a
  lazy result that is still open (the test runner and the kept database reuse a connection).
- **The heap the whole answers take** is two to four times the answer's characters (234 million): 845 MiB for H2,
  780 for PostgreSQL and 473 for MariaDB (sampled; 3.8, 3.5 and 2.1 times).
  With step 2's eight queries at once that is the server's heap several times over, which is the case for step 4
  apart from DuckDB's.
- The "whole" runs under 96 MiB show only that the read fits; the heap in use there (63 to 66 MiB, sampled) is the
  collector's slack, not the read's need.

Not run: Trino. DuckDB: sections 6, 7 and 17.

## 20. Step 8a's reading half: what stands between core's DuckDB and the C binding (`STEP8A_INVENTORY.md`, 2026-12-12)

Section 10 counted; this reads. Core's every use of DuckDB through JDBC set against what the warehouse's binding
(`warehouse/.../server/duck/`, 13 files, 2,223 lines) declares, and every test that holds DuckDB, sorted. Read at
`98570429ad`, nothing run; the whole inventory, with file and line for each claim, is `STEP8A_INVENTORY.md` beside
this file.

**What the binding lacks for core:**

- **A streamed read.** It runs `duckdb_execute_prepared`, which builds the answer whole; none of the streaming or
  pending calls is declared. And where it reads chunks it takes a null chunk as the end without asking
  `duckdb_result_error`, so a streamed read through it would end short and silent on a late failure, exactly as the
  pinned JDBC driver does (section 17). Both are a handful of lines; the second needs section 17's test.
- **A decode.** The binding reads no DuckDB vector: it exports each chunk to Arrow and copies it into a type of the
  warehouse's own. Core decodes by the driver's Java classes (`JdbcDecode`, 684 lines, 14 kinds of slot). A decoder
  from Arrow buffers to core's cells does not exist and is the largest piece; one behaviour it must keep or replace
  on purpose is that a text slot today is Java's `toString()` of the driver's object for most types.
- **Three binds:** a decimal, a date, and a list (for `= ANY(?)`), all through one call it does not declare
  (`duckdb_bind_value`).
- **An error's record:** core's is built on `SQLException` and its SQLSTATE; the binding's failure has a kind and a
  message.
- **Nothing** for the session's set-up (two `SET` statements), loads (statements, and `read_csv(?)` with a bound
  path; no Appender anywhere), transactions (the driver itself sends `BEGIN`, `COMMIT`, `ROLLBACK` as SQL), cancel
  (the binding has `duckdb_interrupt`; core has none today), JSON cells (text). Core hands DuckDB no callback.

**The tests.** 456 call sites (335 of `TestBackends.platform`/`platformFile`, 121 of `TestSessions.over`):

| What the site does | Sites |
|---|---|
| Opens no connection (the dialect, the type, a plan only) | 71 |
| Runs SQL only, to set up or inspect | 36 |
| Hands the connection to the product | 328 |
| Needs JDBC itself | 21, in 12 files |

The 328 are one root, not 328 places: a platform test's connection is the product's own (`TestBackend.open()` returns
what `DuckDbConnector.openPrivate` returns). At least 33 of them put fixture SQL on that connection first: the
two-copies trap's cases. Of the 21, six files use only JDBC's transaction calls and could be re-spelled as
statements; six observe or test JDBC itself. Outside those three calls: 237 uses of the other `TestBackends` doors
in 107 files, 25 test files that write `jdbc:duckdb` out, a test backend built on the driver's `duplicate()`, and
fixtures seeded through typed JDBC binds.

**Sizes** (the inventory's part C):

| Step | Piece | Size |
|---|---|---|
| 8b | The batch seam, every database | medium |
| 8c | The binding moved out; one DuckDB version; the missing binds | medium, small, small |
| 8c | The streaming calls and the null-chunk check | small in lines, high in risk |
| 8d | The Arrow-backed batch and the decode | **large** |
| 8e | The connector and sessions (DuckDB is the platform's engine; loads are refused on the seam MongoDB uses) | **large** |
| 8e | The tests | **large** |
| 8e | Error records | medium |
| 8f | The native library ships | medium |

**Not established by reading,** so the spike's to run: what the export gives for `TIMESTAMP` and `TIMESTAMP_NS` on
the pinned library (D20); which streaming entry point the pinned library supports; whether `duckdb_result_error`'s
text is the driver's message; the width and scale of a bare decimal bind; which extensions the shipped library
carries; whether exec ever sends a statement while a result is still being read.

**What it says for D28.** The cursor that the C library would give DuckDB sits behind three large pieces. It is not
a near way to bound DuckDB's memory.

## 21. H2's lazy execution, read and run before it is used (`probes/H2Lazy.java`, 2026-12-13)

Step 4's H2 part: section 19 found that H2 reads a cursor only with `LAZY_QUERY_EXECUTION=1`, "whose limits are to be
read before it is used", and a record of 2026-11-01 (the gates log, "The product path's payoff measured") held it back
for the same reason: "H2's lazy mode has its own limits on a connection's interleaved statements". Run on the pinned
2.5.252, in memory, each case with the setting off and on. (The probe's console was not kept: the figures
below, the rows read and the times, are as read off it at the time.)

| Case | Off (H2's default) | On |
|---|---|---|
| A division by zero at row 50,000 of 100,000, plain read | fails at the send, no row read | 49,999 rows read, then the read fails, 22012, the same message but for its quote of the statement (below) |
| A second query, a `CREATE TEMP TABLE` and an `INSERT` on the connection while an answer is open (two rows read) | all run | all run |
| The open answer read on after them | 99,998 more rows, in order | 99,998 more rows, in order |
| First row of `SELECT *` over 300,000 rows | 63 ms | 0 ms |
| ... `ORDER BY` the primary key | 75 ms | 38 ms |
| ... `ORDER BY` a column with no index | 165 ms | 84 ms |
| ... `DISTINCT` | 410 ms | 464 ms |
| ... a window (`ROW_NUMBER() OVER (ORDER BY ID)`) | 360 ms | 199 ms |
| ... `GROUP BY` | 901 ms | 782 ms |

- **What it leaves out, as run:** a plain read and one in an index's order stream (a first row in 0 and 38 ms); a
  `DISTINCT` and a `GROUP BY` take as long to a first row as without it, built whole first as before; a sort with no
  index and a window are faster to a first row but still wait on their whole input. Nothing is refused. (H2's own
  documentation of the setting is not in the pinned jar and was not read, nor is its source.)
- **A late failure raises on the read,** never a short answer (DuckDB 1.5.6.0's defect, section 17, is not H2's).
  Its message no longer ends with H2's quote of the statement ("; SQL statement: ..."), which H2 adds only to a failure
  at the send: found by #276's CI, one edge golden answer moving with it (the plan's D32), not by this probe.
- **Interleaved statements work on 2.5.252:** the 2026-11-01 concern does not hold on this version for a query, a
  table made, or a row written while an answer is open; the open answer reads on whole and in order.
- **It is a setting of the session,** not of the database: the platform writes it on the URL of every in-memory H2
  it opens (`H2Connector.CURSOR`), and a file or a server a connection declares is opened as declared.

## 22. What a PostgreSQL read sends, and why not on the connection (`probes/PgWire.java`, 2026-12-13)

The user asked on D10 (2026-12-13): "what do we send and how? Why not on the connection?" Run on a scratch PostgreSQL
16.15 with every statement logged (`log_statement=all`), pgjdbc 42.7.13, a table of 3,500 rows, the cases as the probe
marks them. The server's log, as run: (also kept whole, `results/22-pgwire-log.txt`)

```
LOG:  statement: SET application_name = 'PostgreSQL JDBC Driver'
LOG:  execute <unnamed>: CREATE TABLE IF NOT EXISTS t AS SELECT g AS id FROM generate_series(1, 3500) g
LOG:  statement: SET application_name = 'PostgreSQL JDBC Driver'
LOG:  execute <unnamed>: SELECT '---- A as built: one read in its own transaction'
LOG:  statement: BEGIN
LOG:  execute <unnamed>/C_1: SELECT id FROM t ORDER BY id
LOG:  execute fetch from <unnamed>/C_1: SELECT id FROM t ORDER BY id
LOG:  execute fetch from <unnamed>/C_1: SELECT id FROM t ORDER BY id
LOG:  execute fetch from <unnamed>/C_1: SELECT id FROM t ORDER BY id
LOG:  execute S_2: COMMIT
LOG:  execute <unnamed>: SELECT '---- A after: the session back in autocommit, rows=3500'
LOG:  statement: SET application_name = 'PostgreSQL JDBC Driver'
LOG:  execute <unnamed>: SELECT '---- B autocommit on, fetch size 1000'
LOG:  execute <unnamed>: SELECT id FROM t ORDER BY id
LOG:  statement: SET application_name = 'PostgreSQL JDBC Driver'
LOG:  statement: BEGIN
LOG:  execute <unnamed>/C_1: SELECT '---- C on the connection: request 1'
LOG:  execute <unnamed>/C_2: SELECT id FROM t ORDER BY id
LOG:  execute fetch from <unnamed>/C_2: SELECT id FROM t ORDER BY id
LOG:  execute fetch from <unnamed>/C_2: SELECT id FROM t ORDER BY id
LOG:  execute fetch from <unnamed>/C_2: SELECT id FROM t ORDER BY id
LOG:  statement: SET application_name = 'PostgreSQL JDBC Driver'
LOG:  execute <unnamed>: SELECT state FROM pg_stat_activity WHERE pid <> pg_backend_pid() AND datname = 'postgres' AND state IS NOT NULL AND backend_type = 'client backend'
LOG:  execute <unnamed>: SET lock_timeout = '1s'
LOG:  execute <unnamed>: ALTER TABLE t ADD COLUMN x int
```

- **As built (A),** the probe makes the JDBC calls lite's read makes (`JdbcStatements.cursorRead`, copied; the probe
  is not lite): five around the plan's statement: autocommit read (which sends nothing to the server), autocommit off,
  the fetch size (1,000), commit (or rollback), autocommit back on. Lite writes no SQL text: the driver turns them into `BEGIN`, the plan's
  `SELECT` opened as a portal (`C_1`) and read 1,000 rows at a time (the three `execute fetch from` lines after the
  first), then `COMMIT`. The session is back in autocommit after it.
- **Autocommit left on (B):** the driver ignores the fetch size and the whole answer comes in one `execute`, no
  portal: the transaction is what makes PostgreSQL's cursor.
- **On the connection (C):** the fetch size can be a setting of the connection (pgjdbc's `defaultRowFetchSize` on its
  URL, which then applies to every statement, the probe's own marker included). Autocommit off for the connection's
  life streams the same way, but between two requests the kept connection sits `idle in transaction`, and a schema
  change on a table it read waits on it (`canceling statement due to lock timeout`, at a 1 s lock timeout), until
  something ends that transaction. With step 6's pools every pooled connection would hold one; lite's loads and its
  plans' own tables would each need a commit lite does not send today; and `idle_in_transaction_session_timeout`, if
  set, would close idle pooled connections.

## 23. A DuckDB file kept open: what each mode lets in (`probes/KeptFile.java`, 2026-12-13)

For D27 as ruled ("a file kept open across requests, closed when idle, opened read-only where lite only reads"). Run on
core's pinned driver (DuckDB JDBC 1.5.6.0), one process holding the file by a connection of its own (the HOLDER) while
others open beside it, as the probe numbers them. The output, as run: (kept, `results/23-kept-file/`, the scratch
paths shortened to `<scratch>`)

```
1 holder RO, session no props -> FAIL SQLException: Connection Error: Can't open a connection to same database file with a different configuration than existing connections
2 holder RO, session RO -> 10
3 holder RO, session READ_WRITE -> FAIL SQLException: Connection Error: Can't open a connection to same database file with a different configuration than existing connections
4 RO session write -> FAIL SQLException: Invalid Input Error: Attempting to execute an unsuccessful or closed pending query result
5 holder closed, a session still open reads -> 10
6 all closed, RW opens -> 10
7 holder RW, session no props -> FAIL SQLException: Connection Error: Can't open a connection to same database file with a different configuration than existing connections
8 holder RW, session RO -> FAIL SQLException: Connection Error: Can't open a connection to same database file with a different configuration than existing connections
9 RO on a missing file -> FAIL SQLException: IO Error: Cannot open database ".../missing.duckdb" in read-only mode: database does not exist
10 RW (no props) on a missing file -> 1 created=true
11 RO held: another process RO -> opened, count 10
12 RO held: another process RW -> FAIL IO Error: Could not set lock on file ".../t.duckdb": Conflicting lock is held in .../java (PID 12734). However, you would be able to open this database in read-only mode, e.g. by using the -readonly parameter in the CLI. See also https://duckdb.org/docs/stable/connect/concurrency
RO access_mode: read_only
RO delete: Invalid Input Error: Attempting to execute an unsuccessful or closed pending query result
RW access_mode: read_write
temp in RO: 10
transaction in RO: ok
```

- **One mode a file, in a process (1, 3, 7, 8):** the driver joins every connection to a file it holds to the same
  database, and refuses one asked in another mode, its default (no `access_mode`, which is read-write) included. So
  every session on a kept file opens in the holder's mode, and a session that writes waits until no session reads the
  file read-only, then the holder is opened again read-write (`KeptFiles.lease`). While the holder is read-write a
  session that reads joins it, read-write: nothing it sends writes.
- **Another program (11, 12):** while the file is held read-only another process can open it read-only, never
  read-write (DuckDB's lock on the file). Before D27 the file was free between two requests. The server's usage says
  so (`LegendHttpServer.USAGE`).
- **A session outlives the holder (5):** closing the holder does not close a session already open; the database is
  let go when its last connection closes.
- **A file that is not there (9, 10):** read-only refuses it ("database does not exist"), where the default made an
  empty one. A read of a file that is not there is refused now; a write makes it, as before.
- **A write on a read-only session (4):** refused, in an opaque text. Lite opens read-only only for a plan that writes
  nothing (the server's project databases, `PlanSessions.projectDatabase`, with no load on acquisition; a load or a
  plan that writes opens read-write), so the text should not be seen; a statement that writes on a read-only file
  is a lite defect.
- **What a read uses (the last lines):** a temporary table and a transaction both work read-only, and the mode is
  readable as `current_setting('access_mode')`, which `KeptDuckDbFilesTest` asks.
- **Section 15 (c)'s failure, run again on the kept file** (`probes/KneeKeptProbeTest.java`, the knee probe of
  2026-12-12 with its `KNEE_HELD_ONLY` levels changed for D27; `knee/runs.txt`, its last block), the same machine and
  file: at 4 clients at once, three levels of 20 s, 52.6, 60.2 and 60.2 requests a second, 66 to 76 ms a request, none
  failed (before D27, the file opened a request at 4 clients: 28.5 to 36.4 a second, 7 to 29 failed a level, in runs
  2, 4 and 5; with one connection held beside, 40.5 to 41.3, none failed); at 16 clients with at most 4 inside (the
  default the processors now give this machine), 60.4 and 61.9 a second, none failed (before: 39.8 and 39.2 a second,
  6 and 41 failed, runs 2 and 3). Resident memory 681 to 775 MB, as before.

## 24. An Arrow answer cut short: do the readers notice? (`probes/ArrowCut.py`, `probes/ArrowCut.mjs`, 2026-12-13)

For D15 (step 7), at the user's question of 2026-12-13, "what about arrow?": an Arrow stream already ends with its own
end marker (eight bytes, `ffffffff00000000`), so does a reader take a stream that stops before it for a failure? One
stream of 30,000 rows in three batches of 10,000, written by pyarrow, then read whole and cut: at each batch's end, in
the middle of a batch, and four bytes into the end marker; then whole with a trailer after it. Read by pyarrow 26.0.1 (`ipc.open_stream(...).read_all()`)
and by the JavaScript reader `engine-client` pins, apache-arrow 17.0.0 (`tableFromIPC` and `RecordBatchReader`), on
Node 22. As run: (the lines copied from the console at the time; the console's own output and the cut streams were
not committed)

```
pyarrow 26.0.1 | whole stream 240568 bytes, last 8: ffffffff00000000
cut at after batch 1                ( 80272 bytes): read 10000 rows, no error
cut at after batch 2                (160416 bytes): read 20000 rows, no error
cut at after batch 3                (240560 bytes): read 30000 rows, no error
cut at whole, with the end marker   (240568 bytes): read 30000 rows, no error
cut in the middle of batch 2    (120344 bytes): OSError: Expected to be able to read 80000 bytes for message body, got 39928
cut 4 bytes into the end marker (240564 bytes): ArrowInvalid: Corrupted metadata length, only 0 bytes available
trailer after the end marker: pyarrow read 30000 rows, no error
whole: tableFromIPC read 30000 rows, no error
whole: RecordBatchReader read 30000 rows, no error
cut1: tableFromIPC read 10000 rows, no error
cut1: RecordBatchReader read 10000 rows, no error
cutmid: tableFromIPC Error: Expected to read 80000 bytes for message body, but only read 39928.
cutmid: RecordBatchReader Error: Expected to read 80000 bytes for message body, but only read 39928.
trailer: tableFromIPC read 30000 rows, no error
trailer: RecordBatchReader read 30000 rows, no error
```

The trailer is a line of JSON written after the whole stream's end marker (`{"status":"complete","rows":30000}`), as
#171's would be; `cut1` is the stream cut after its first batch, `cutmid` in the middle of its second.

- **A cut between two batches is read as a whole answer** by both readers: 10,000 rows of 30,000, no error. A missing
  end marker is taken for the end; only a cut inside a message fails. So Arrow's own marker does not tell a reader an
  answer is whole, and a server that stops between batches (a run stopped, a database's failure after the first
  batches) hands these readers a short answer that looks complete.
- **What does tell them today is HTTP's framing:** lite cuts such an answer with no terminal chunk, which a client of
  HTTP/1.1 reports as a broken connection, where it checks. It does not hold for a body kept or forwarded whole
  (a file, a cache, a proxy that buffers), nor for HTTP/1.0, whose end is the connection's close.
- **So D15's recommendation stands for Arrow too:** an end-of-answer status the reader can check, written after
  Arrow's end marker (#171's trailer), which both readers ignore, as run above, so a client that does not look for
  it reads the answer as today; and the cut kept.

## 25. Step 8a's first spike: DuckDB's C library on the pinned version, read, stopped and timed (`probes/CProbe.java`, `probes/JProbe.java`, 2026-12-13)

For D16 and D20, on the user's word of 2026-12-13 ("5 I think at least some spikes are a go for sure"): what the
inventory (`STEP8A_INVENTORY.md`, section 20) could not establish by reading, run. The library is the one core pins,
`libduckdb_java.so_linux_amd64` unzipped from `duckdb_jdbc-1.5.6.0.jar` (the driver's own native library, which also
exports DuckDB's C API); `CProbe` calls it through Java's FFM (JDK 25, the Bazel toolchain's), `JProbe` reads the
same query through the same jar's JDBC driver. In the container: 4 processors, 15 GB. Nothing in the product changed.
The runs as printed: `results/25-c-library/`.

**Exported by the pinned library** (`nm -D`): `duckdb_execute_prepared_streaming`, `duckdb_pending_prepared_streaming`,
`duckdb_stream_fetch_chunk`, `duckdb_result_is_streaming`, `duckdb_fetch_chunk`, `duckdb_to_arrow_schema`,
`duckdb_data_chunk_to_arrow`, `duckdb_interrupt`, `duckdb_query_progress`, and the three binds the binding lacks,
`duckdb_bind_decimal`, `duckdb_bind_date`, `duckdb_bind_value`. So the inventory's A6 ("which streaming entry point
the pinned header still supports: not established") is answered: all of them, on 1.5.6.0.

**1. What the Arrow export gives each type** (`duckdb_to_arrow_schema` over the result's logical types, the
connection's own Arrow options, `SET TimeZone='UTC'`; "first" is the first cell's value in its data buffer):

```
  ts     format=tsu:       first=1704164645123456          TIMESTAMP: microseconds
  ts_ns  format=tsn:       first=1704164645123456789       TIMESTAMP_NS: nanoseconds
  ts_ms  format=tsm:       first=1704164645123
  ts_s   format=tss:       first=1704164645
  ts_tz  format=tsu:Etc/UTC first=1704164645123456         TIMESTAMPTZ: microseconds, UTC
  d      format=tdD        first=19724                     DATE: days
  t      format=ttu        first=11045123456               TIME: microseconds
  dec4   format=d:4,2,128  first=125                       every DECIMAL as 128-bit
  dec18  format=d:18,2,128 first=125
  v      format=u                                          VARCHAR, JSON, UUID: utf8 (not a string view)
  h      format=d:38,0     first=123                       HUGEINT: as decimal(38,0)
  iv tin; b z; e C (a dictionary); st +s; m +m; ub L; f f; ti c; l +l
  ttz    format=ttu        first=11045000000               TIMETZ '03:04:05+01': the offset is not in the export
  HUGEINT 170141183460469231731687303715884105727 -> d:38,0 first=170141183460469231731687303715884105727
  UHUGEINT 340282366920938463463374607431768211455 -> d:38,0 first=-1
```

- **D20 is answered for the export:** a `TIMESTAMP` column comes out in microseconds and a `TIMESTAMP_NS` column in
  nanoseconds, each saying so in its format. Today's answer is `timestamp[ns, UTC]` for both, so either the writer
  converts a microsecond column (a multiply a cell, in bulk) or the unit is answered as it is; that is S125's
  question, not this spike's. The conversion's cost was not measured.
- **Three types a decoder must read by DuckDB's logical type, not by the Arrow format:** HUGEINT is framed as
  decimal(38,0) while its buffer holds every 128-bit value, 39 digits included (so the declared precision is not a
  bound); UHUGEINT is framed the same way and its largest value reads as -1 (signed), so read by the format it is
  wrong; TIMETZ loses its offset. Lite's dialect has UHUGEINT "not yet decided" and TIME_TZ unread (the inventory,
  A2), so none moves an answer today; each is a test for step 8's decoder.

**2. A streamed read whose query fails late** (`SELECT i, CASE WHEN i < 1500000 THEN i ELSE error(...) END FROM
range(3000000)`, executed with `duckdb_execute_prepared_streaming`):

```
  is_streaming=true
  streamed: rows=1435648 chunks=701 error_type=32 error=Invalid Input Error: failed late at 1500000
  materialized: execute: Invalid Input Error: failed late at 1500000
```

`duckdb_fetch_chunk` ends with NULL after 1,435,648 rows, and `duckdb_result_error` then carries the failure and its
type. **So D28's (b) holds:** the C library reports a failure that the pinned JDBC driver loses (section 17), on the
condition that the read asks for the error after the last chunk, which the warehouse's `Result.chunks` does not do
today (the inventory, A6). That check, and a test whose query fails late, are step 8's.

**3. A stop from another thread** (`duckdb_interrupt` on the connection, 300 ms into a streamed cross join):

```
  interrupted: rows=34086912 chunks=16644 error_type=29 error=INTERRUPT Error: Interrupted!
  stopped after 301 ms
  the connection answers again after the interrupt
```

The read ends within a millisecond of the interrupt, as a failure of its own type (29), and the connection runs the
next statement. Step 3's stop works on this path without a cancel of JDBC's.

**4. The time to read 10,000,000 rows** of four columns (`i`, `i * 1.5`, `'row ' || i`, a timestamp), four rounds
each, one process each side:

```
  C, streamed, each chunk exported to Arrow, one cell a column touched:   825  830  839  856 ms
  C, streamed, every cell decoded (a long, a double, a String, a LocalDateTime):  1307 1151  982 1008 ms
  JDBC 1.5.6.0, materialized (core's read today), every cell by its getter:  5206 4978 4972 4893 ms
  JDBC 1.5.6.0, jdbc_stream_results=true, the same:                           4969 4843 5065 4997 ms
```

- **About five times faster with every cell decoded** (about 1.0 s against 4.9 s), and about six with the buffers
  framed as they are, which is what an Arrow answer would do (8d). The JDBC driver's streamed mode costs the same as
  its materialized one; only its memory differs.
- What this does not measure: core's own decode (`JdbcDecode` into core's cells) and the writers, the same on both
  sides; a JSON answer's text, which is most of a JSON answer's cost; DuckDB 2.0 (D28's follow-up).

**The same probes on DuckDB 2.0.1** (`duckdb_jdbc-2.0.1.0.jar` from Maven Central, its own library, for D28's
follow-up): every export format is as on 1.5.6.0, the late failure is reported the same way (after 993,280 rows,
the same message), the interrupt the same (type 29, 301 ms, the connection usable). Timed the same way:

```
  C, buffers touched:      812  791  748  720 ms
  C, every cell decoded:  1230 1176 1093 1080 ms
  JDBC 2.0.1, materialized: 4990 4764 4856 4732 ms
  JDBC 2.0.1, streamed:     4836 4759 4694 4801 ms
```

So a move to DuckDB 2 changes neither the C path's behaviour nor its lead: the JDBC driver's read costs about the
same on both versions, and the C read about the same. The move's cost is the dialect's and the answers' (section
17), not the read's.

**What is still owed for D16:** the spike branch the plan names (the binding's sessions under the server's and exec's
tests, every class that fails, listed, and the scorecard's rows). This spike removes the two risks reading could not:
the streaming calls exist on the pinned library and report a late failure, and the read is fast enough to be worth
it. The large pieces stand as sized (the decode, the sessions, the tests).

## 26. What a connection costs to open, against reusing one (`probes/ConnectCost.java`, 2026-12-13)

For the user's question of 2026-12-13, "Do we have a real plan on server connection pooling?": today every request
to a server database opens a connection and closes it, so what does that cost, and what would a pool save? Run on
the drivers core pins, PostgreSQL's 42.7.13 against a local PostgreSQL 16 (password login by SCRAM, as a managed
database asks; with and without TLS, a self-signed certificate), H2 2.5.252 and DuckDB 1.5.6.0 in the process.
Each number is the median of 30 after 5 warm-up. A proxy that holds each answer from the server for 10 ms counts
the round trips: the cost at any network distance is the local cost plus that many round trips. As printed:
`results/26-connect-cost.txt`.

```
PostgreSQL 16, local, SCRAM password login
  plain open + SELECT 1 + close:   5.54 ms local;   56.2 ms at a 10 ms round trip (5.1 round trips)
  plain SELECT 1 on an open connection:   0.09 ms local;   10.5 ms at 10 ms (1.0 round trips)
  plain isValid (a pool's liveness check): 0.06 ms; DISCARD ALL (given back clean): 0.06 ms
  TLS   open + SELECT 1 + close:  10.50 ms local;   80.9 ms at a 10 ms round trip (7.0 round trips)
  TLS   SELECT 1 on an open connection:   0.08 ms local;   10.4 ms at 10 ms (1.0 round trips)
  TLS   isValid (a pool's liveness check): 0.10 ms; DISCARD ALL (given back clean): 0.06 ms
H2 2.5.252, in the process
  in-memory, open + SELECT 1 + close: 0.80 ms; a file, the same: 4.19 ms
DuckDB 1.5.6.0, in the process
  in-memory, open + SELECT 1 + close: 6.73 ms; a file, the same: 7.04 ms; on an open file: 0.175 ms
```

- **A PostgreSQL connection costs about four round trips to open without TLS and six with it** (the query is the
  last of the 5 and 7), plus 5 to 10 ms of work at the two ends (SCRAM's key stretching, TLS's handshake). At a
  round trip of 1 ms (one data centre) a request pays about 16 ms to open a TLS connection, against about 1 ms for
  its query on one already open; at 10 ms (one region), about 70 ms against 10; across regions, more in proportion.
  Most of a short query's time today is the connect.
- **What a pool adds per request is small:** a liveness check is a statement sent to the server (`isValid`, 0.06 to
  0.10 ms timed locally; not timed through the 10 ms proxy, so its round trips were not counted, and one each is
  the expectation, not a measurement), and handing a connection back clean (`DISCARD ALL`, which resets a session's
  settings, temporary tables and prepared statements, 0.06 ms locally) is one more; #217's rules would do both. Checked only when idle long enough, the check
  costs nothing on a busy connection.
- **In the process the case is different:** H2 in memory opens in under a millisecond, DuckDB in about 7 ms, both
  without a network. DuckDB's file is kept open since D27 (section 23): its query on an open file took 0.18 ms here.
- Not measured: a cloud database's own login (IAM tokens, Snowflake's and BigQuery's sessions, which are slower
  still); a server's limit on connections (#217: 13 databases with 8 idle each can pass PostgreSQL's default of
  100); the time a connection lives before the database or a proxy drops it.

## 27. D12's and D13's numbers, measured against the suites (`probes/D12Probe.java`, 2026-12-13)

For the user's question of 2026-12-13 on D12's idle close and cap and D13's wait before "busy", "are we just
guessing or have we tested core/pct/rcorpus/stress corpus and real world to know how to calibrate properly with
data?": every kept in-memory database the suites make, timed and sized. Run on `099292d9c1` (a worktree of its own,
a 4-core, 15 GB machine) with temporary lines in exec (`probes/d12-instrumentation.diff`, `probes/D12Probe.java`;
never part of the build): at each of the six places `PlanSessions` fetches or builds a kept database, the open and
its loads timed, then its rows counted (`COUNT(*)` of every table, outside the timing) and its memory read (DuckDB's
`duckdb_memory()`; H2's heap after two collections, in separate runs so no collection falls inside a timing); each
lock on a kept database timed from the request's view taken to its close; each run timed at its outermost entry
(`PlanRunner.stream`, `ProductRun.run`, `ProgramRunner.run`). The suites run, every target passing (the corpus's by
its roster, which lists the tests it knows fail: on DuckDB 2,206 of its 2,613 answered right): core's server,
exec, integration (both databases), lowering, resolver, root, compiler and edge tests; compatibility's tests; PCT's
relation suites on DuckDB and H2; the stress suites on both; and the whole corpus (2,613 tests) on both, by
`corpus_one` (its CI pass is a build action no `--test_env` reaches). Not run: PCT's other suites, every server and
cloud lane, `//gates:heavy`, so "none" below is of the suites run. An empty engine's cost was read apart (`probes/EmptyEngine.java`,
`probes/ManyTables.java`: resident memory and threads from `/proc/self` around each open). The tables as the
scripts made them, the scripts and the empty engine's runs: `results/27-d12-d13/` (the scripts stored as `.txt`; the
probe's raw lines, 6.1 MB, and the suites' logs, 2.6 MB, were not committed).

```
Which suites keep a database at all
  the corpus, the stress suites, PCT's relation suites: none (the harness holds its own session; PCT a fresh one a query)
  core's server, exec, edge and lowering tests, compatibility's tests: 60 kept databases over 6 JVMs
    at most 19 in one JVM, none closed before its JVM ended; 35 of the 60 used by one request only
    34 distinct shapes among the 60 (a shape: the tables' names and row counts, not their data; 42 counted JVM by
    JVM); the server's tests built one 2-row shape under 6 keys, 3 on DuckDB and 3 on H2
    longest gap between two uses of one: 2.6 s (p50 7 ms; 11.5 s in the heap reruns); from its last use to its
    JVM's end, up to 34 s; the JVMs that kept them lived at most 36 s (76 s in the heap reruns, compatibility's
    tests)
Build (open + loads), after an engine's first in its JVM          p50       p95      max
  DuckDB (22)                                                    10.3 ms   26.9 ms   27.9 ms
  H2     (19)                                                     1.2 ms    4.3 ms    6.5 ms
  SQLite (6)                                                      0.59 ms   1.5 ms    1.6 ms
  the first of its engine in a JVM: DuckDB up to 289 ms (its library loads), H2 from under 2 ms to 229 ms (p50 83 ms),
    SQLite up to 96 ms
  the largest: an H2 table of 100,000 rows, 229 ms; the rest at most 2,500 rows and 2 tables
  the largest declared data in the repository (the stress corpus's, 399 tables, 5,031 rows), seeded by its harness:
    858 ms on DuckDB, 312 ms on H2
Memory once built                                                 p50       p95      max
  DuckDB, duckdb_memory() (27; the empty ones 0)                  68 KiB   1.5 MiB  1.6 MiB
  H2, heap                                                        26 KiB   925 KiB  9.9 MiB (the 100,000 rows)
  not a kept database: the stress harness's own, seeded from the stress corpus's 399 tables, on DuckDB:
    385 MiB by duckdb_memory(), what a kept database of that data would hold
  DuckDB's grows with tables times columns, about 26 KiB a column of a small table, and with rows too
    (one table: 5.3 MiB at 100,000 rows, 54 MiB at 1,000,000); resident memory against DuckDB's figure: 0.5 to 0.7
    of it for many small tables (400 x 10 columns: 101.6 MiB by DuckDB, +52.6 MiB resident), 1.1 to 1.6 times it
    for one table of many rows
An empty engine
  DuckDB: about 3 MB resident and (threads - 1) OS threads each, threads being the machine's cores by default;
    memory_limit 80% of the machine's memory for each (10.6 GiB here)
    64 at 4 threads: +182 MB, +191 threads; 64 at threads=16: +209 MB, +959 threads; the threads freed on close
  H2: about 20 KB of heap
A request's hold of a kept database (its lock, view taken to view closed; 373 holds)
  p50 0.12 to 2.7 ms by suite and kind (SQLite's the shortest), p95 at most 21.2 ms, p99 at most 23.2 ms,
  max 24.0 ms
  waits for the lock: 73, all in compatibility's tests (DataDeliveryMatrixTest's four requests at once): p50 3.4 to
  6.8 ms, max 18.0 ms
  a wait for another request's build of the same database: up to 236 ms (7 requests waited 232 to 236 ms behind
  the 100,000-row build; the 8th built it)
```

- **The suites cannot calibrate the idle close.** No kept database went unused more than 2.6 s between two uses
  (11.5 s in the heap reruns), and none outlived its JVM, which lived at most 36 s (76 s): a close after an idle time
  of seconds would fire on most of them at the end of their run, and one of 10 minutes never fires. They say nothing
  for or against 10 minutes. What they do say is the price of a close: the next request rebuilds, once its engine
  is loaded, in 0.6 ms (SQLite's p50) to 28 ms for every kept database they make but one, 229 ms for the one with
  100,000 rows (H2), and in under a second for the largest declared data in the repository. (Corrected 2026-12-13
  by #276's round 11 audit, should-fix 2, and again by the self-check before round 12: the idle times, the build
  and memory ranges, the shapes, the resident memory and the first builds were misstated at first.)
- **A count does not bound memory.** A kept database measured up to 1.6 MiB on DuckDB (`duckdb_memory()`) and 9.9 MiB of
  heap on H2 (the 100,000 rows) in the suites, and the stress corpus's
  data took 385 MiB in its harness's database; 64 of the stress corpus's size
  would be about 24 GiB by DuckDB's own figure (arithmetic on the measured numbers). What a count does bound is
  engines: every in-memory DuckDB is an engine of its own, with its own pool of threads and its own memory limit of
  80% of the machine, so 64 of them on 16 cores hold about 960 threads and 64 limits of 80% each. One DuckDB
  engine with the databases attached to it (`ATTACH ':memory:' AS ...`) would share one
  pool and one limit: not tried.
- **The holds are short in the suites and unknown in use.** The suites' queries are small (most kept databases hold
  0 to 3 rows) and no client reads slowly, so a hold of 24 ms is the suites' answer, not a server's: a request holds
  its database for its whole answer, to the last byte read.
- **Two waits no deadline stopped, found by the measure.** The wait for another request's build of the same
  database was in the keyed store (`cache/HandleStore.getOrOpenSlowly`, a `CompletableFuture.join()`), before the
  lock, and the wait for the lock itself was a `lock()` (`Sessions.locked`): neither the run's deadline nor a cancel
  stopped either, and a "busy" bound on the lock alone would not cover the first. Both are stopped with the
  request's run since 2026-12-13 (#276: `RunScope.waitControl` read every 100 ms, as the kept file's lock wait is
  since round 10; `HandleStoreTest`, `KeptSessionTurnTest`). The turn's first fix, a loop of timed `tryLock`s, lost
  the requests' order, and the system catalog's turn was a third such wait: both found by round 11's audit, both
  fixed by `exec/Turn` (in the order asked, stopped with the run; `KeptSessionTurnTest`, `SystemDatabaseTest`).
  (Since the stacked landing, 2026-12-15: `HandleStoreTest` and `exec/Turn` are gone with what they tested, the
  keyed store and the turn; the keeper and the one wait hold both, `KeeperTest` and `WaitTest`.)
- The declared data of the 20 databases built empty runs on every acquisition, inside the lock: in the hold above.
