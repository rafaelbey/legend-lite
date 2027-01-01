# 2026-12-25 — JSON answers stream in large pieces, and say when they fail

PR #623 lands the serving path's step 5 (#262, its entry `2026-12-14-the-serving-path-s-step-5-every-json-answer-written-as-the-run-produces-it.md`)
with the two fixes its review of 2026-12-24 asked for. The second is step 7's JSON half (D15), which that entry left to
a later change. Step 5 was accepted as built, its guard rows and pins as listed, on 2026-12-24
(https://github.com/neems2/legend-lite/pull/262#issuecomment-8043392418): what that entry and the guards' dated notes
mark PROPOSED is settled.

## What changed on top of #262

- **A streamed text answer goes out in large pieces.** A write to an answer's body is a chunk of its own on the wire,
  and the JDK's text encoder hands its bytes on 512 at a time until one call gives it a longer text.
  `LegendHttpServer.Streamed.openText` now puts a 64 KiB buffer between the encoder and the body.
- **A failed JSON answer of lite's `query/run` says why** (the API's spec, `docs/records/lite-api-v1-2026-11-17.md`,
  section 4): its last field is `status`, the record an Arrow answer ends with, its closing brace is never sent, and it
  is still cut. A whole answer's bytes did not change; its closing brace is now sent once the run has ended.
- **The clients:** lite's reads the status and throws the run's error. legend-engine's API keeps the cut alone, and both
  its clients say in words that the query failed or the connection was lost.
- **The server's log:** a warning for each answer cut short, with the request and the status its error would have had.
  The error's own words can quote data, so they are logged at DEBUG only. A client that left is not logged.

## What moved

No test's expected answer. `CodeShapeGuardrailTest`'s list of mutable fields gains `TypedRowsWriter.ended` and
`LiteV1Planning.said`, each one answer's own.

## Measured

A graph fetch of 500,000 objects on legend-engine's API, #262 merged with `main` at `5dfa3a0a07`, DuckDB on 4 cores. The
last row is the median of 16 rounds; the first two are from a run just before it:

| | Chunks sent | Total |
|---|---|---|
| `main`, the answer whole in memory | not streamed | 550 ms |
| #262 | 46,316 | 1,060 ms |
| #262 with the buffer | 490 | 537 ms |

The proof is in PR #623's text and its CI.
