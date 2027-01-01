# Reading a Deephaven answer: lite's own loader (2026-12-17)

**Signed off:** the user, 2026-12-17: "1 okay" (to lite's own reader of an ordinary answer with its one stated
shortcut, and to the pinned test server moving from 42.7 to 43.1 when it lands; a live read stays Deephaven's own
library, loaded from the server the user brings).

Spike 1 of the Deephaven landing plan's phase 0 (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`). The numbers, and how to
make them again, are in `docs/records/deephaven-43-reader-2026-12-17/`.

## The problem

An ordinary read already uses no Deephaven code: lite's own sender asks Arrow Flight's `DoGet`, lays the answer out as
an Arrow stream, and the `apache-arrow` library (17.0.0, Apache 2.0) reads the stream. On the pinned 42.7 server that
works. On a 43.1 server it does not:

- Deephaven 43 writes a column it holds as runs **run-end encoded** (Arrow's type 22): a constant, a window's rank. It
  writes others **dictionary-encoded**, and the runs' values themselves as a dictionary's entries.
- The Arrow JS library reads dictionaries but not type 22. It fails on the schema, so the whole answer is lost, and so
  is the schema of a table the session made.
- Measured on 43.1 before this change: `//datacube:deephaven_test` passed 71 checks and failed every window-rank query
  and the constant-column group, each with `Unrecognized type: "RunEndEncoded" (22)`.

## The rulings it rests on

- The landing plan's ruling 4 (the user, 2026-12-17): ordinary reads are lite's own, over Deephaven's Apache 2.0
  protocol only; live reads use Deephaven's own JS library for now, loaded from the server the user brings.
- The landing plan's phase 2: Deephaven 43 becomes real on `main`.
- AGENTS.md invariant 4: no fallbacks. What the loader does not read it refuses by name.

## The approach

One loader, `engine-client/src/deephaven-ipc.ts` (about 330 lines), reads every ordinary answer and every made table's
schema.

- **What is lite's:** walking the stream's messages, and finding each column's buffers by the schema's order and each
  type's layout. A run-end encoded column's row takes the value of the first run that ends after it. A
  dictionary-encoded column's row takes the entry it names, from the dictionary as the stream had made it by then (a
  later message may add to a dictionary or replace it). A column may be both. Each run and each entry is decoded once.
- **What stays the library's:** a type's object, a vector over the buffers lite hands it (`makeData`), and the decoding
  of a message's metadata. So the tab's one set of value decoders reads Deephaven's values exactly as it reads DuckDB's,
  and `values.ts` does not change.
- **One shortcut, stated.** The library's schema decoder refuses type 22. The loader hands it a copy of the schema
  message with that one number changed to a struct's: the two types hold the same two children and no fields of their
  own. The alternative is a schema decoder of lite's own for every Arrow type, about 300 more lines; it is not proposed
  now.
- **Refused by name, never guessed:** a union; a run-end encoded or dictionary-encoded column inside a list or a
  struct; a batch whose arrays or buffers do not match its schema; bytes that are not a stream.
- **Written from Arrow's published format alone** (`Message.fbs`, `Schema.fbs`, the columnar layout; Apache 2.0). No
  Deephaven client code was read or used. Deephaven's own JS library stays where ruling 4 put it, on live reads only.

## The proof

Every run is the real server driven from a browser page, in this session's container, one test at a time.

| | 42.7 (pinned), the library's reader | 43.1, the library's reader | 43.1, lite's loader | 42.7, lite's loader |
|---|---|---|---|---|
| `deephaven_test` | passes | **fails** (type 22) | passes | passes |
| door, feed, flat, market | pass | not run | pass | pass |
| The stress corpus | 4,936 of 6,202 as the oracle; 17 differ; 1,249 have no plan | not run | **the same three numbers, the same 17 tests** | the same |
| The desk's 23 screens against DuckDB | all equal | not run | all equal | all equal |
| The trading desk page, live | passes | not run | passes | passes |

The unit test (`//engine-client:deephaven_ipc_test`, no server) holds the loader against two other readers of the same
bytes:

- the answer the 42.7 server sent in October, against the Arrow JS library's reader, value by value;
- three answers the 43.1 server sent (runs; dictionaries alone and as runs' values; runs of a Boolean dictionary),
  against the values **pyarrow** reads, which is Apache Arrow's C++ reader;
- a dictionary a later message adds to, and one a later message replaces;
- each refusal.

## What it decides, and what it will not do

1. **Lite's loader is the one path for an ordinary read from Deephaven.** The library's stream reader leaves that path;
   it stays for DuckDB and the warehouse, and as the unit test's reference.
2. **The pinned test server moves from 42.7 to 43.1 when the reader lands (phase 2).** The lanes then prove 43 on every
   pull request. 42.7 stays covered by its recorded answer in the unit test and by this page's by-hand run. Running
   both servers in CI would double the lane's cost (about 14 runner-minutes a run today) and is not proposed.
3. **It will not** change live reads (ruling 4 and the plan's end follow-up), add a reader for Python or Java (pyarrow
   read all three 43.1 answers as they are, which is what a Python run side would use), or write a schema decoder of
   lite's own.

## Tier and landing

Tier 1 (TypeScript outside `core/`). It lands in phase 2 of the landing plan, with `deephaven-rows.ts` and
`deephaven-steps.ts`, which already read through it on the branch. The pin's move is one line of
`tools/deephaven/deephaven.bzl` and its checksum, in the same pull request.

## As it lands on `main` with unit 3 (#346) of phase 2

A note of what `main` holds with this page, changing nothing decided above.

- The loader and the ordinary half of `deephaven-rows.ts` land with their tests and the recorded answers, no server.
  `ipcStream`, which lays Arrow Flight's messages out as the stream, is in `deephaven-ipc.ts`: on the branch it was in
  the session's file, which lands with the browser driver (unit 4: `deephaven.ts` reads a result's rows through it).
  A followed table's rows (a live read's) stay on the branch until live reads land.
- `deephaven-steps.ts` became `deephaven-requests.ts` on the branch (2026-12-18). It landed with the driver, unit 4
  (#348); the statement's request, unit 2 (#347), landed without it.
- The pinned test server (`tools/deephaven/deephaven.bzl`), and so its move to 43.1 (decision 2), land with the
  real-server lanes, the phase's last unit (unit 5, #349), with the `deephaven` lane and the stress corpus on a real
  server (`//datacube:deephaven_corpus_test`), as `docs/designs/2026-12-18-deephaven-landing-phase-2.md` has it. The
  rest of the proof's table lands after phase 2 (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`):
  `//datacube:deephaven_test`, which reads with the live reader, with phase 3 (#350; the plan's §6a, item 3), and the
  other lanes in phases 3 to 5 (its §3 and §6a). Each is the branch's until it lands.
