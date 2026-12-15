# Phase 5.1's spike: one batch in Arrow's layout, the proof list (2026-12-14)

The plan's rule 4: this list first, then the code, then the runs. A spike branch on the fork,
`claude/serving-5-1-batch-spike`, built from `main` at `db3e5b69c7` and never merged. The plan is
`docs/records/serving-path-2026-12-14/PLAN.md` (phase 5.1, V9) and the design is
`docs/designs/2026-12-14-serving-path-end-to-end.md` ("One batch"), both on PR #294's branch. The spike's record, a
section ready for `HOMEWORK.md` (which lives on #276's branch), will be `RECORD.md` beside this file.

**The scope, as promised to the owner on #294:**
- `result.Batch` in Arrow's layout: fixed-width scalar columns with validity, and text as offsets plus UTF-8;
- filled by JDBC as it reads each row, with no list a row and no box;
- filled by DuckDB's C library from `duckdb_data_chunk_to_arrow`;
- `ArrowWriter` framing the columns as they are;
- measured on the scorecard (allocation, and speed against the floor), with every answer unchanged but V9's unit;
- 8a's null-slot finding carried: the bytes under null slots zeroed, and the cost measured;
- the program and the numbers written up for the owner's phase 5 PRs.

Nothing else: no change to the planner, the plan, the routes or the server, and no other database's read.

## The batch's shape, as the spike will build it

- **A column's layout follows the answer's Arrow kind,** read from the plan's facts by `ArrowWriter.kind`'s rule
  (slot first, then the Pure type), decided once before the first row:

  | Kind | Layout | A cell read back as (today's carrier) |
  |---|---|---|
  | int64 (`BIGINT`, `INTEGER`, `SMALLINT`, `TINYINT`, or `Integer` with no slot) | validity, 8 bytes a value | `Long` |
  | float64 (`DOUBLE`, `FLOAT`, `REAL`, or `Float` with no slot) | validity, 8 bytes a value | `Double` |
  | bool | validity, a bit a value | `Boolean` |
  | decimal128(p, s) (`DECIMAL(p,s)`; `HUGEINT` as (38, 0)) | validity, 16 bytes a value at the column's scale | `BigDecimal` at the column's scale; `HUGEINT` as `Long` or `BigInteger` |
  | date32 (`DATE`, `StrictDate`) | validity, 4 bytes a value | a `StrictDate` |
  | timestamp, in the column's unit (`TIMESTAMP`, `DateTime`) | validity, 8 bytes a value, and the unit | the `PureDateLiteral` of nine subsecond digits that today's decode gives |
  | utf8 (`VARCHAR`, `CHAR`, `TEXT`, a text under a numeric slot) | validity, offsets, UTF-8 bytes | `String` |
  | object: a structure, a tagged cell, a bare Decimal, a written temporal, a time, a JSON or a class value | the carrier a cell, as today | as today |

- **Two reads:** a cell's (`get`, `isNull`, `tag`), which stays for the judges and the tests; and a whole column's,
  read-only, for a writer that frames it.
- **A cell past its column's width** (an integer past 64 bits under an int64 column; a decimal with more places than
  its column's scale) is held exactly beside the column, as today's batch holds it. It is refused by name where it
  is framed as Arrow, as today, and never rounded or cut.
- **The widening, V9 (a), still open for the user:** a column narrower than the answer's type (DuckDB's `INTEGER`
  under Pure's Integer) is widened to int64 a whole column at a time.

## The proofs

Each proof is a named test or measurement. A test counts only if it fails on `main` without the change.

1. **The layout.** `BatchLayoutTest` (new): for each kind in the table, the cells go in and the column's buffers
   come out byte for byte equal to Arrow's layout written by hand:
   - the validity bitmap least significant bit first, and no bitmap where nothing is null;
   - zeros under every null slot;
   - the offsets of a text column.

   `get` gives back each cell's carrier exactly (`equals`, and a `BigDecimal`'s scale too). The whole-column read
   gives the same bytes and refuses a write.
2. **The object column's list.** The same test pins which plan columns stay an object a cell: the list above, and
   nothing else.
3. **A cell past the width.** The same test: a `BigInteger` past 63 bits under an int64 column, and a decimal of
   more places than its scale, are read back exactly by `get`, and `ArrowWriter` refuses both by name, as on `main`.
4. **JDBC fills the columns as it reads each row.** `JdbcStatements` fills a batch's columns from the driver's
   getters, with each column's filler chosen once from its kind and the driver's facts (`DatabaseConnector.Decoding`).
   No `List` is made a row and no carrier a cell; a quirk today's decode handles goes through that decode, named in
   the record, never guessed. Shown by:
   - the typed path no longer calling `Statements.Cells` (a test of the runner's read);
   - the scorecard's `alloc_bytes_per_row` on JDBC against `main`'s (proof 11).
5. **Where a JDBC database's unit is read from.** A probe of each driver lite ships (DuckDB, H2, SQLite, PostgreSQL)
   on a timestamp column of each precision it declares. It records what the driver reports (`getColumnTypeName`,
   `getPrecision`, `getScale`), and from that a rule is proposed: the driver's metadata, or a fact the dialect
   states. The rule is applied in the fill, and the record names the driver each part is read from.
6. **`ArrowWriter` frames such columns as they are.** For each fixed-width or text column, the framer gets the
   batch's own buffers: no read a cell and no new array. A test checks that the column path calls no `get`, and
   that a timestamp field's unit is the column's. The record also says, as a separate commit with its own number,
   whether the framer copies a body before it writes (`ArrowIpc.recordBatch`).
7. **No answer moves but V9's unit.** These targets run on `main` and on the spike, and every difference is listed
   with its cause:
   - `//core:core_tests_result`, `core_tests_exec`, `core_tests_server`, `core_tests_root` and `core_edge_tests`;
   - the test runner's `runner_tests_*`;
   - PCT's default suites on DuckDB and on H2.

   The tests that move only a timestamp's unit are listed for the user, as the design asks. Any other move is a
   failure of the spike, unless it is fixed in the fill.
8. **The cost of the 2026-10-26 ruling's objection.** A JDBC answer written as text goes from the driver's object to
   a column to text. Measured on the bench's decimal and timestamp columns alone, as JSON and as CSV over
   `query/run`: time and allocation a row on `main` and on the spike, the same JVM, runs repeated.
9. **DuckDB's C library fills the batch.**
   - The binding is the owner's at `42690b86fc` (`//duckdb`: its C calls, which phase 6 starts from), with no
     change to its decode or its JDBC emulator, and with a read of the chunk's Arrow export added beside it
     (`duckdb_data_chunk_to_arrow`, the Arrow C data interface walked with `java.lang.foreign` alone).
   - A DuckDB session on it is used where the spike's flag says so, for the measurement alone, on the connector's
     own-sessions seam that MongoDB's uses today.
   - Same answer: the bench's Arrow answer through C is byte for byte the answer filled by JDBC.
10. **8a's null-slot finding.** The C fill zeroes the bytes under null slots. Tested with a planted dirty buffer: an
    earlier query's doubles, then a nullable `INTEGER` read, give the same bytes on every run, where without the
    zeroing they differ. The fill's time is measured with and without it.
11. **The scorecard,** on `main`, on the spike filled by JDBC, and on the spike filled by C:
    - `arrow.alloc_bytes_per_row` and `arrow.alloc_x100_per_answer_byte`;
    - `arrow.same_answer` at 1;
    - the served answer's time against the floor (DuckDB's own Arrow export of the same rows, copied out, in the same
      JVM), the runs repeated, reported on macOS and not gated.
12. **The rules held.** These run green on the spike:
    - `WriterCarriageGuardTest`, `ArchitectureTest` (`REFLECTION_BANNED` among its rules) and
      `SystemArchitectureTest`;
    - the `//duckdb` binding's own rules test.

    No Arrow library, no ADBC, no emulator. Every guard row the spike moves is listed with its dated note and its
    reason, for the owner's phase 5 PRs to weigh.

## What would fail the spike

- An answer that moves, other than a timestamp's unit, and that the fill cannot keep (proof 7).
- Text written from a column that costs more than `main`'s read of the driver's object, by the numbers of proof 8,
  put to the owner.

Either takes the ruling's own way back: today's batch for JDBC, and an Arrow-backed one beside it for DuckDB. The
record would then say which proof failed, and by what.

## Not in this spike

- MongoDB's read;
- exec's other readers (a keyed plan's keys, a program's rows);
- deleting the row reader (5.4);
- JSON, TDS JSON and CSV reading columns by typed reads (5.3);
- a streamed C read's late error, cancel, loads, transactions and kept files (phase 6);
- the cloud databases.
