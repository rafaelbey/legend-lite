# Streamed JSON, the spike for step 1 of #171 (2026-12-11): the rows, written before any measurement

**What this is.** A measure-only spike for step 1 of neems2/legend-lite#171: "Stream JSON and CSV on both doors". It
implements the owner's ruling of 2026-12-09 on #165, "one streaming mode for every answer": every answer, on every door
and in every format, is written by its writer to the response as the run produces it, and a whole answer exists only
for a caller that needs one (HTTP/1.0, in-process hosts), as the same writer writing into a buffer. Nothing in this
branch lands. It is a scratch branch, `claude/json-stream-spike-171`, cut from `origin/main` at 5f086190b7, and pushed
only to the contributor's fork.

**The rule for a verdict.** These rows were written before anything was measured. A row's verdict is PASS or FAIL as
its criterion reads here; a criterion is not changed after its measurement. If any byte of a successful answer differs,
the spike stops there and the difference goes to the contributor, because a change to an answer's bytes is the owner's
to rule, never a session's.

## What exists today (read from the code at 5f086190b7)

- **lite's `query/run` in JSON** builds the whole answer as a tree (`LiteV1Planning.Answered`: a `Json.Node` for every
  cell, a list for every row), prints it with `Json.toCompact`, and answers the text. The route spells a Decimal itself:
  a `BigDecimal` cell of a column that is not a Float is a JSON string of `toPlainString()`. Every other cell is
  `CellText.pureJson`.
- **legend-engine's `execute` in JSON** writes through its streaming writer (`edge.PureV1Writer`), but into a
  `StringWriter`, and answers the string (`PureV1Routes.execute`).
- **CSV:** no door serves CSV. lite's `query/run` takes `json` or `arrow` (lite's API v1 spec section 4).
  legend-engine's `execute` answers JSON or, with `serializationFormat=ARROW_IPC`, Arrow. No route makes
  `result.Output.Csv`. Its writer, `result.CsvWriter`, already writes and flushes each batch as it arrives.
- **What P0 built:** `LiteV1Api.Response` (the host's transport: the server's `LegendHttpServer.Streamed`, which holds
  the first 64 KiB and then goes chunked; `LiteV1Api.Buffered`, a whole answer in memory for HTTP/1.0 and in-process
  hosts), `WriteStall`, and the scorecard.

## What the spike builds (scratch only)

1. A streaming writer for lite's typed rows, `{shape, columns, rows}`: the frame at the columns, each batch's rows as
   they arrive, the closing brackets at the end. The Decimal spelling moves into it.
2. lite's `query/run` in JSON writing through it to the response. The old route stays beside it as the reference.
3. legend-engine's `execute` in JSON writing to the response instead of a string. The old route stays as the reference.
4. A text body for `LiteV1Api.Response`, so a held answer (HTTP/1.0, in-process) comes back as the text it was, not as
   bytes.
5. A shadow, on the spike branch alone: every writer `Output.writerFor` makes is shadowed by the old typed-rows build
   and the new streaming writer, fed the same columns and batches, their bytes compared at the end. The old build is a
   verbatim copy of `LiteV1Planning.Answered` in the result package (the result package may not depend on the server's,
   so the original cannot be called from there). A difference is counted and its first bytes printed, never thrown: a
   throw inside a run can be caught by a route's refusal or by a test that expects a failure, and the suite would stay
   green. When the JVM exits it prints `[json-spike] compared=N mismatched=M skipped=K`. Answers past 50,000 rows are
   skipped, to bound the shadow's memory. The allocation row (R3) runs with the shadow off.

## The rows (pass/fail criteria)

| Row | What is measured | PASS when |
|---|---|---|
| **R1. lite's JSON, byte for byte** | (a) In process: a set of `query/run` requests, each answered by the old route and by the streamed one. The set: a relation holding every cell kind on DuckDB (Integer including 2^63-1, Decimal, Float, String with quotes, backslashes, control characters and non-ASCII text, Boolean, StrictDate, DateTime, null), a relation of no row, a value (one and many), and a graph fetch. Added before any run (2026-12-11), the cells where today's path (a node, then `Json.toCompact`) and a direct write could spell differently: a whole-valued Float (`1.0`), `-0.0`, NaN and the infinities; a Float the database carries as a decimal with a whole value; an Integer beyond 64 bits; a StrictTime; a List and a structure holding a Decimal; and a column whose name needs escaping. A graph fetch's object is a JSON string cell in the typed rows, not the raw object `JsonRowsWriter` writes. (b) Over HTTP/1.1, an answer larger than 64 KiB (chunked), and over HTTP/1.0 (held whole). (c) The shadow over every run of core's test suites `core_tests_server`, `core_tests_exec`, `core_tests_integration` (DuckDB), `core_tests_integration_h2` and `core_tests_integration_sqlite`, and the test runner's `runner_tests_testexec`. | Every body is byte-identical to the old route's, with the same status, media type and the run's id header. In every suite's `test.log`, `mismatched=0` and `compared` above zero. A difference between a direct write and today's node path is a defect of the new writer, fixed in the writer (writing the same node reproduces today's bytes by construction); only a difference that remains then is a change to an answer's bytes. |
| **R2. legend-engine's JSON, byte for byte** | (a) In process: a set of `execute` requests, each answered by the old route and by the streamed one: a relation, a value, a folded constant, a graph fetch of 0, 1 and several objects, a print at the end of a query, and a request refused before its first byte. (b) Over HTTP/1.1, an answer larger than 64 KiB (chunked), and over HTTP/1.0. (c) The route's own tests, unchanged: `PureV1ApiTest` (`//compatibility/test-runner:tests`), `PureV1EdgeGoldenTest`, `PureMeaningEngineTest`, `PureV1HttpTest`. | Every body and status byte-identical to the old route's; the existing tests green. |
| **R3. Allocation per row, against today's whole build** | The bench relation of the Arrow scorecard (five columns), 100,000 rows; each door's JSON route called in process on the test's thread, median of three after two warm-up calls. The whole build counts the text's bytes too (`Answer.body()`, which the server takes before it sends a whole answer). Reported for each door: bytes per row and per answer byte (x100), old and new. | The streamed route allocates no more per row than the whole build, on both doors. |
| **R4. Memory per request is a batch, not the answer** | lite's `query/run` in JSON for 2,000,000 bench rows, asked of the server over a socket in a JVM whose heap is 256 MB (the Arrow scorecard's capped heap, in JSON), the client keeping nothing. The old route is asked the same, for contrast. | The streamed route answers whole (status 200, the chunked body complete). The contrast is reported, not gated. |
| **R5. CSV** | Whether any door serves CSV (each route's formats read from the code), and whether `CsvWriter` writes each batch before the next arrives (a test reads its stream after one batch). | No door serves CSV, and the writer streams. Then step 1 has no CSV to build; a CSV format on a door would change an API spec, which is the owner's to rule. |

**Stated, not measured: an answer that fails after its first 64 KiB.** Today a JSON answer is built whole, so a run
that fails after many rows is answered as its refusal (a 500 and the error's JSON). Streamed, a failure before the first
64 KiB is still answered as its refusal, and a failure after them is cut short with no terminal chunk. That is #165's
decision 4, accepted by the owner on 2026-12-09, applied to JSON by the owner's ruling for one streaming mode. No byte of
a successful answer depends on it.

**Stated, not measured: a kept database held while the client reads.** A streamed JSON answer holds a kept in-memory
database's lock (`Sessions.Opening`: `Held`, `Named`) while its client reads, as an Arrow answer has since P0. Today the
JSON is built under the lock and sent after it is let go. #171's steps 2 and 3 (admission control, a connection per
read) own the fix; `WriteStall` cuts a client that stops reading, as for Arrow.

**Stated, not measured: what still holds a value whole by its nature.** On legend-engine's door: a print at the end of a
query (the print rule's step 3 prints legend-pure's text of the relation from its typed rows, one value), a folded
constant (`PureV1Writer.Bare`, a value the program wrote), and a graph fetch's first object (whether it is alone decides
the layout). Out of scope: the test-data routes' one text (`TestDataRoutes`) and a host's answer from rows it hands in
(`HostAnswers`).

## Verdict

(Written after the measurements, below this line.)
