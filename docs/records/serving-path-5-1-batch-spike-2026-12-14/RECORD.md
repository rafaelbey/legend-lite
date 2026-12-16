# Phase 5.1's spike: one Arrow-layout batch, the record

**A section ready to drop into `docs/records/serving-path-2026-12-14/HOMEWORK.md`** (as its next numbered section,
after the last one there; its heading and numbering follow that file's when it is dropped in). The proof list it
answers, written before any code: `PROOF.md` beside this file (commit `bc840c65c7`). The branch,
`claude/serving-5-1-batch-spike` on the fork, is a spike: never merged, its commits the story, one step each. A choice
the owner has not ruled is marked PROPOSED.

## What was built, a commit a step

| Step | Commit | What it shows |
|---|---|---|
| 0 | `bc840c65c7` | The proof list, before any code |
| 1 | `1f0b60bbd0` | `result.Batch` in Arrow's layout; the cell read and the whole-column read (proofs 1 to 3) |
| 2 | `63fe4d615e` | JDBC fills the batch as it reads each row; a timestamp's unit read from the result's metadata (proofs 4, 5) |
| 3 | `0e283f4b3c` | ArrowWriter frames the batch's own buffers; each timestamp field in its column's unit (proof 6) |
| 3, fixed | `f26728e9ed` | A sink step 3 missed (the test runner's); the scorecard's pins moved down to step 3's measure |
| 4 | `017ee19670` | The framer writes the batch's buffers as they are: no message body assembled, no frame copied |
| guards | (this record's commit) | Four guard failures of steps 2 to 4 fixed; two left red for the user's word (below) |
| 5 | to come | DuckDB's C library fills the batch from its own Arrow export (proofs 9, 10) |
| 6 | to come | The scorecard on main, JDBC and C; the text path's cost (proofs 8, 11) |

### Step 1: the batch's columns

Each column's layout is the answer's Arrow kind, read once from the plan's facts (`Batch.layoutOf`, which reads
`ArrowWriter.kindIfAny`: the writer's own rule, made total, so the batch and the writer can never disagree on a
column's kind). Scalar columns are held as Arrow lays them out, in `byte[]` buffers written little-endian through a heap
`ByteBuffer` (no `VarHandle`: `REFLECTION_BANNED` bans `java.lang.invoke` in the judged jars; no FFM type in
`//core:result`):

| Layout | Bytes | Column |
|---|---|---|
| int64 | 8 a value | a whole number the database holds as `BIGINT`, `INTEGER`, `SMALLINT`, `TINYINT` (V9 (a)'s widening, still open: the writer widens, as today) |
| float64 | 8 | `DOUBLE`, `FLOAT`, `REAL` |
| bool | a bit | `BOOLEAN` |
| decimal128(p, s) | 16, the unscaled digits at the column's scale | `DECIMAL(p, s)`; `HUGEINT` as (38, 0) |
| date32 | 4, days since the epoch | `DATE` |
| timestamp | 8, the column's unit since the epoch | `TIMESTAMP`, `TIMESTAMPTZ` |
| utf8 | n + 1 int32 offsets and the UTF-8 bytes | `VARCHAR`, `CHAR`, `TEXT`; a Variant's JSON text |
| object | the session's carrier a cell | a structure, a list, a map, a bare `DECIMAL`, a written temporal, a time, a class's JSON |
| tagged | the carrier and its slot a cell | a tagged column |

Every scalar column has its validity bitmap (none written where nothing is null, as Arrow allows), and zeros under a
null slot: the buffers are fresh arrays and a null writes nothing.

Two reads. The cell read (`get`, `isNull`, `tag`, `row`) gives back the session's carrier exactly as it came in, its
class and a decimal's scale included: every judge, test and writer that spells a cell reads it unchanged. The
whole-column read (`validity`, `values`, `offsets`) is read-only, as `ByteBuffer` views.

A cell that is not its column's exact form is **held beside the column**, exactly as it came, its bytes in the column
zero: a `BigInteger` within 63 bits (a host's carrier; the decode gives a `long` there), a decimal at another scale
than its column's or past its precision, a timestamp finer than its column's unit or past the unit's range, a carrier
of another kind (a day under a timestamp column, a host's `DateWithSecond`), a text with an unpaired surrogate (no UTF-8
holds it). A column holding such a cell is written a cell at a time, as before, so the writer refuses what it refused
before, by the same words.

### Step 2: JDBC fills the batch

The typed path hands on batches (`Statements.batches`, the plan's 5.2 shown on the typed path). A session that reads
cells (MongoDB's, and every path of rows) keeps its row read, its rows added to a batch of a host's units; the JDBC
session writes each cell into its column as the driver answers it (`exec.JdbcFill`). Each column's read is chosen once,
before the first row, from three facts: the batch's layout of the plan's column, the JDBC type the result reports, and
the connector's:

| Read | Where |
|---|---|
| `getLong`, `wasNull` | an int64 column the result reports as an integer type (never `HUGEINT`) |
| `getDouble`, `wasNull` | a float64 column of slot `DOUBLE` reported as `DOUBLE` (DuckDB reports its four-byte `FLOAT` as JDBC's `FLOAT`: that, and every `REAL`, keep the decode's shortest-digits read) |
| `getBoolean`, `wasNull` | a bool column reported `BOOLEAN` or `BIT` |
| `getString` | a utf8 column of a text slot (the decode reads a text slot's cell as its text, whatever the database holds) |
| `getBigDecimal` | a decimal128 column reported `DECIMAL` or `NUMERIC`, on a driver that keeps a decimal's zeros |
| `getObject(LocalDate)` | a date32 column reported `DATE`, where the driver re-reads java.time |
| `getObject(LocalDateTime)` | a timestamp column of slot `TIMESTAMP` reported `TIMESTAMP`, where the driver re-reads java.time |
| the decode's read | every other column: `HUGEINT`, `TIMESTAMPTZ`, a four-byte float, a tagged column, a structure, BigQuery's dropped zeros, a column the plan reads as its result reports it, and **every SQLite column** (`DatabaseConnector.typedCells`: a SQLite cell carries its own storage class, whatever its column declares) |

The decode's read is one cell read (`JdbcDecode.Reader.cellAt`), shared with the row path, so the two cannot drift. No
list is made a row; no carrier is made for a cell a getter reads into a scalar column. A text is still a `String`, a
decimal a `BigDecimal` and a timestamp a `LocalDateTime`, because JDBC answers them so: the C fill (step 5) is where
those go.

**Shown by** `JdbcBatchFillTest`, on DuckDB, H2 and SQLite: one statement read through the runner (the batch the
session filled) and through the decode's row read, every cell equal, every scalar column in its layout with no cell
held (SQLite aside), and the timestamp column in the connector's unit, which a session of cells (nanoseconds) would not
give.

### Proof 5: where a JDBC database's timestamp unit is read from

The probe (`probes/timestamp-unit-probe.java.txt`, its output `probes/timestamp-unit-probe.out.txt`), each driver on a
timestamp column of each precision it declares, holding `2024-01-01 10:30:00.123456789`:

| Driver | `getColumnTypeName` | `getPrecision` | `getScale` | What it says of the unit |
|---|---|---|---|---|
| DuckDB 1.x (JDBC) | `TIMESTAMP`, `TIMESTAMP_S`, `TIMESTAMP_MS`, `TIMESTAMP_NS`, `TIMESTAMP WITH TIME ZONE` | 29 for every one | 0 for every one | the type's name alone |
| H2 2.5 | `TIMESTAMP` for every precision | 19 + digits | the fractional digits: 0, 3, 6 (the default), 9; a literal 9 | the scale |
| PostgreSQL 42.7 | `timestamp`, `timestamptz` | 22 + digits | the fractional digits: 0, 3, 6 (the default) | the scale |
| SQLite 3.53 | the declared word (`TIMESTAMP`, `DATETIME`) | 0 | 0 | nothing: the cell is text |

No one rule of JDBC's metadata reads all four: DuckDB's scale of 0 means "not said", H2's means "no fraction". So
**the rule is the connector's** (PROPOSED), `DatabaseConnector.timestampUnit`, read once a column before the first row:

- the default, JDBC's scale: the coarsest Arrow unit that holds the digits exactly (0 seconds, 1 to 3 milliseconds,
  4 to 6 microseconds, 7 to 9 nanoseconds): H2 and PostgreSQL;
- DuckDB's, by its type's name: `TIMESTAMP_S` seconds, `TIMESTAMP_MS` milliseconds, `TIMESTAMP_NS` nanoseconds,
  `TIMESTAMP` and `TIMESTAMP WITH TIME ZONE` microseconds (D20's own examples);
- SQLite's, nanoseconds: it states no precision, and the decode reads its text to nine digits, the unit every answer
  had before.

A driver the probe did not reach (the cloud databases, MySQL, MariaDB, ClickHouse) takes the default unmeasured; a
driver that reported scale 0 for every timestamp would put a fractional value beside the column, and the writer would
refuse it by name, never cut it. A column the plan types a timestamp whose database answers another JDBC type (a
`DATE`, the decode's day) is held as the decode's carriers, in nanoseconds. A nested timestamp (a list's element, a
structure's field, a union's member) is a structure's carrier and stays in nanoseconds: whether D20 reaches inside a
structure is a question for the owner.

What each answer's Arrow field becomes, by driver and declared precision (every Arrow timestamp field was `ns`
before the spike; a JSON, TDS JSON or CSV answer's text does not move, its cells being the same carriers):

| Driver | Column | Field before | Field on the spike |
|---|---|---|---|
| DuckDB | `TIMESTAMP`, `TIMESTAMPTZ` | `ns` | **`us`** |
| DuckDB | `TIMESTAMP_S` / `TIMESTAMP_MS` | `ns` | **`s`** / **`ms`** |
| DuckDB | `TIMESTAMP_NS` | `ns` | `ns` |
| H2 | `TIMESTAMP` (its default, 6 digits) | `ns` | **`us`** |
| H2 | `TIMESTAMP(0)` / `(3)` | `ns` | **`s`** / **`ms`** |
| H2 | `TIMESTAMP(9)`; a literal or an expression (scale 9) | `ns` | `ns` |
| PostgreSQL | `timestamp`, `timestamptz` (6 digits) | `ns` | **`us`** |
| PostgreSQL | `timestamp(0)` / `(3)` | `ns` | **`s`** / **`ms`** |
| SQLite | any | `ns` | `ns` |
| any other JDBC database | by its scale, unmeasured | `ns` | the scale's unit |

One consequence to put to the owner: on H2 a column and an expression over it can answer in different units (a
`TIMESTAMP` column `us`, a literal or an expression `ns`, its scale 9), where on DuckDB every `TIMESTAMP`, column or
expression, is `us`. That is D20's rule read literally ("the column's own").

**The tests that hold each driver's answer** are named for their databases (`DuckDbTimestampUnitTest`,
`H2TimestampUnitTest`, `SqliteTimestampUnitTest`): a test about every database may name none (the dialect-leak
ratchet is a ban, "never a pin"). `JdbcBatchFillTest` checks that the batch's unit is the connector's answer for the
result it read.

**PROPOSED, the alternative: the unit as plan data.** The store's declared type reaches the plan's slot: a
`TimestampNs` column is `TIMESTAMP_NS` there, every other timestamp `TIMESTAMP`. A unit read from the slot (`ns` for
`TIMESTAMP_NS`, `us` for every other) needs no road at run time, no new method on the sink (below: the road built here
is what moves the one-seam ledger) and nothing special for a result of no row. It loses what the store does not
model: H2's and PostgreSQL's declared precision (`TIMESTAMP(3)` is `ms` on the spike, `us` by the slot) and H2's
expressions at nine digits, whose values would then be finer than their field and refused by name, never cut, unless
the fill cut them, which tenet 2 does not allow. The choice is the owner's.

A finding beside it: SQLite's driver answers `getObject(i, LocalDateTime.class)` on a nine-digit text with a wrong
instant (`2024-01-02T20:47:36.789` for `2024-01-01 10:30:00.123456789`). Lite never calls it on SQLite (the decode reads
the text), and the fill keeps it so.

### Step 3: ArrowWriter frames the batch's own buffers

The stream's schema is written when the sink starts, so a timestamp field's unit must be known then, with no batch
in hand (a result of no row has none). The session tells its units once its statement has answered
(`Statements.Batches.units`), the runner starts the sink with them at the first batch or the end, as before (a statement
the database refuses still writes nothing), and the sink takes them as `ResultSink.columns(columns, units)`. The
one-argument `columns` means a host's batches (nanoseconds). Every receiver that hands its calls on hands this one on,
seven of them, across core, the test runner and compatibility. A batch in another unit than the one the stream was
told is refused by name, never re-counted.

A scalar column the batch holds in its layout, every cell in it, is framed as it is: `ArrowIpc.Layout.buffer(bytes,
length)` takes a prefix of the batch's own array (ArrowWriter is in the batch's package and reads the arrays there;
everyone else gets the read-only views). No cell is read and no array of the writer's is made for such a column; the
framer still copies each buffer once into the message body (step 4 measures removing that copy). A column with a cell
held beside it, and every object column, is written a cell at a time, as before. The timestamp encoder counts in the
column's unit, refusing a value finer than the unit or past its range by name; in nanoseconds it is today's encoder.

## The numbers so far (step 4; step 5's C fill and step 6's text path to come)

The scorecard's bench, a million rows of `ID BIGINT, NAME VARCHAR, AMOUNT DECIMAL(18,2), TS TIMESTAMP, BUCKET INTEGER`
(a tenth null) on DuckDB through JDBC, answered as Arrow over `query/run`; macOS arm64, the same machine and the same
day for every column, `main` being the branch's base, `db3e5b69c7`:

| Row | `main` | Step 3 | Step 4 |
|---|---|---|---|
| `arrow.alloc_bytes_per_row` | 1397 | 791 | **508** |
| `arrow.alloc_x100_per_answer_byte` | 2570 | 1455 | **935** |
| `arrow.same_answer` | 1 | 1 | 1 |
| `arrow.speed_x100`, three runs (the answer's time against the raw JDBC read, a getter a cell) | 128, 126, 131 | 121, 102, 116 | 120, 121, 120 |
| `arrow.first_byte_x100` / `arrow.run_ahead_x100` | 2-3 / 4 | 2 / 4 | 2 / 4 |

The raw JDBC read alone (the speed row's floor, its own getters) allocates **297 bytes a row**: of the answer's
allocation, lite's own share goes from about 1100 bytes a row on `main` to about **211** on the spike. What is left is
the driver's: a `String`, a `BigDecimal` and a `LocalDateTime` a row, which JDBC answers as objects (the C fill is
where they go). The speed row moves less, from about 1.28 times the raw read to about 1.20: the read is most of the
time, and the driver's getters are the same.

The pins move down with each step, dated (`ArrowScorecardTest.PINS`): step 3's commit left the card red, because the
planted eight copies no longer cleared the old pins' limit.

## Proof 7: every answer the same, but V9's unit

Run on step 4 (`017ee19670`), from a clean worktree: `//core:core_tests_exec`, `core_tests_server`, `core_tests_root`
and `core_edge_tests`; the test runner's eleven suites (`//test-runner:runner_tests`); PCT's default suites on DuckDB
and on H2 (`//pct:pct_duckdb`, `//pct:pct_h2`, ten suites and the discipline check); compatibility's `tests`,
`tests_as_legend_engine`, `tests_integration_h2`, `tests_integration_sqlite` and the door parity canary. **All green:
no answer moved.** (The proof list named `core_tests_result`, which does not exist: result's tests run in
`core_tests_root` and the edge tests.) No test in them reads an Arrow timestamp field's unit: the unit's move is
seen by `ArrowWriterTest`'s new round trip and the unit tests above alone, and the pyarrow comparator, which assumed
nanoseconds, now reads the field's unit.

## The guards the spike moves

Fixed (`compatibility/test-runner:guardrails` and `//core:guardrails`, run on step 4):

- `SystemArchitectureTest`: step 4's padding was a static array (mutable state); a local one now.
- `EdgeOnlyMembersTest`: step 2's `Batch.builderLike` was a public member only the edge used; deleted, the edge's
  presenter builds with `Batch.builder(columns, units, n)`.
- `SystemDialectLeakRatchetTest` (a ban): `JdbcBatchFillTest` named the databases; it reads the connector now, and
  each driver's units are held by a test named for it.
- `SystemJavaEvalLedgerTest`: the test runner's cardinality sink grows 281 to 286 lines, a forwarded call (a dated
  note on the pin).
- `CodeShapeGuardrailTest`, `WriterCarriageGuardTest`, `JdbcSurfaceCensusTest`, `TenetRatchetTest`
  (`RESULT_SET_ACCESSOR_SITES` 9 to 16, the typed getters): rows moved with dated notes in steps 2 and 3.

**Left red, for the user's word** (AGENTS.md: these pins move up on the user's own word, never by a dated note):

- `OneSeamLedgerTest`: `ResultSink`'s call sites 5 to 6 ("hooks 22 (target 4), call sites 94 (target 4)"): the new
  one is `Batcher#batch`, the session's whole batch handed to the sink. A session that hands on batches while the row
  path still exists is one more call into the sink, whatever its shape; funnelling the calls through a helper would
  lower the count and change nothing.
- `OneSeamScoreboardTest` (M2, two views): two new chain ends, `Batcher#batch` (the same) and `ResultSink#columns` (the
  sink's two-argument default, which carries the session's units to the sink before the first batch).
- `CoreContractLedgerTest` (the core's contract with the test runner only shrinks): 1395 to 1397, the test runner's
  two forwarding sinks reaching the two-argument `columns` and `Batch.hostUnits`.

Each is a cost of phase 5's design, to weigh in the owner's PRs: a batch reaching the sink whole is 5.2's own step,
and the units road is the price of D20's unit read from the session (the plan-data alternative above costs none of
the last two).

## Step 5's first facts (in progress)

- The owner's binding (`//duckdb`, from `42690b86fc`) builds on the spike unchanged but for its test target's flags
  (the library and native access; the owner gives them to every `junit_test`), `//base`'s visibility and the test
  jars' pool, as the owner's commit does. Its rules test (no reflection, downcalls only) is green.
- Added beside it, `DuckArrow`: a streamed result's column formats (`duckdb_to_arrow_schema`, one signature added to
  `Duck.DOWNCALLS`) and each chunk's export (`duckdb_data_chunk_to_arrow`), the buffers handed to a reader as
  read-only views of DuckDB's memory, nothing copied in the binding.
- Measured: DuckDB's export writes `DECIMAL(18,2)` as `d:18,2,128` (the width spelled), `VARCHAR` as `u`, `TIMESTAMP`
  as `tsu:`, `INTEGER` as `i` (32 bits, under the batch's 64-bit layout), and **a validity bitmap even where nothing
  is null**: the fill reads the null count, never the bitmap's presence.
