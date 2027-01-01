# Deephaven 43.1 read by lite's own loader: the record (2026-12-17)

The numbers behind `docs/designs/2026-12-17-deephaven-answer-loader.md` (spike 1 of the Deephaven landing plan's phase
0), and how to make them again. Measured on the branch `claude/deephaven-3-browser` after `main` (`1fa8e0fb`) was
merged in, in a cloud session's container, one Bazel test at a time (`--jobs=2 --local_test_jobs=1`).

**On `main` with unit 3 (#346) of the landing's phase 2:** this record is the branch's, kept as it was written. Of what
it names, `main` holds the loader, its tests and the recorded answers. The rest lands later, as
`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md` orders it, and is the branch's until then: the pinned test server, at 43.1
(`tools/deephaven/deephaven.bzl`), `//gates:deephaven` and the stress corpus on a real server
(`//datacube:deephaven_corpus_test`) with the real-server lanes (unit 5, #349, of
`docs/designs/2026-12-18-deephaven-landing-phase-2.md`); `deephaven_test`, which reads with the live reader, with
phase 3 (#350; the plan's §6a, item 3); and the rest of what the runs below ran, the desk's screens against DuckDB
among them, in phases 3 to 5 (the plan's §3 and §6a).

## How

- **The server.** The pinned test server is 42.7 (`tools/deephaven/deephaven.bzl`). For the 43.1 runs its two lines
  were changed by hand, and not committed: `VERSION = "43.1"`,
  `SHA256 = "855299f35e07921933723d4b147bd7c18b1f2dbca7237717b9da16655dbb8628"` (the release's
  `server-jetty-43.1.tar`, its checksum computed from the download).
- **The lanes.** `bazel test //gates:deephaven`: the seven real-server tests, each a real server driven from a page in
  the pinned Chromium.
- **The reader.** "The library's reader" is `apache-arrow` 17.0.0's `tableFromIPC`, the branch's reader until this
  change. "Lite's loader" is `engine-client/src/deephaven-ipc.ts`.

## What each run answered

| Run | Result |
|---|---|
| 42.7, the library's reader (the branch as merged) | `deephaven_test`, door, feed, flat, market, corpus and desk pass |
| 43.1, the library's reader | `deephaven_test`: 71 checks pass; every window-rank query (`rowNumber`, `rank`, `denseRank`, `percentRank`, `cumulativeDistribution`, `ntile`) and the constant-column group fail with `Unrecognized type: "RunEndEncoded" (22)`. The other lanes were not run. |
| 43.1, lite's loader reading runs only | Five lanes pass. Corpus: 4,857 pass, 81 refused ("holds a dictionary"). Desk: the news feeds and one order-flow grid are not drawn. |
| 43.1, lite's loader reading runs and dictionaries | All seven lanes pass. Corpus: 4,936 of 6,202 as the oracle, 17 differ, 1,249 have no plan; the desk's 23 screens equal DuckDB's. |
| 42.7, lite's loader | All seven lanes pass, with the same corpus numbers. |

**The 17 corpus tests that differ are the same 17 on 42.7 and on 43.1** (compared by name): `CF_Confluence`,
`CV0_CurvePillars`, `DSLocal_PriceSourceRecord`, `F32_TradeRollupEverything`, `MD1_ObservationHistory`,
`O1_CounterpartyOtherwise`, `SRCX_All`, `SRCX_ConsolidatedTapeSource`, `SRCX_ExchangeFeedSource`, `TF_TapeEma`,
`TQ_NotAnd_Hop`, `TQ_NotGt_Hop`, `TQ_NotLe_Hop`, `TQ_NotOr_Hop`, `VC_MapSumTrades`, `VGS_StdDevSampleQuantity`,
`VGS_VarianceSampleQuantity`. They are the corpus lane's known differences, under its floor of 4,936; none is the
reader's.

## What a 43.1 server writes that 42.7 does not

Read from the answers the corpus lane received (a temporary line printed each answer's schema; never committed):

- a column **run-end encoded**, its values a string, a 64-bit integer, a float, a day or a Boolean;
- a column **dictionary-encoded**, its values a string, a day or a Boolean;
- a run-end encoded column **whose values are a dictionary's entries**, the most common of the three;
- one answer held seven dictionaries. No answer sent a dictionary twice (a delta or a replacement); the loader reads
  both, tested with the Arrow library's own writer.

## The fixtures

`engine-client/test/deephaven/answer-43-*.hex` are three of those answers as the session laid them out, and the
`.json` beside each is its values as **pyarrow 26.0.1** reads them (`make-fixtures.py` here, a hand tool: runs are
expanded from the array's own parts, since pyarrow's own kernel does not decode runs of dictionary entries).
`//engine-client:deephaven_ipc_test` holds lite's loader equal to them.

## The lane in CI

The lane's first run on the branch's pull request (run 50133057553, all seven tests in one job, four at a time): six
passed; the flat grid's test failed only its 15 ms tick budget (36 to 73 ms on the shared runner, every answer right).
The job's tests took 857 s, the desk 541 s and the corpus 448 s of it. Since then the budget is judged by a by-hand
measurement (`//datacube:deephaven_flat_measure`) and said, not judged, in the lane; and the desk and the corpus each
run in a job of their own.

## The pin moved on the branch (2026-12-18)

The reader's design signed ("1 okay", with this move), the branch's test server is 43.1
(`tools/deephaven/deephaven.bzl`), as the user ruled for the branch on 2026-12-11 (D7) and as was undone that day for
want of this reader. The lanes' seven tests passed on 43.1 with the final loader the day before (the table above).

The by-hand lanes of the old risk demo, run on both servers with nothing else changed:

| | 42.7 | 43.1 |
|---|---|---|
| `//datacube:deephaven_cube_test` | 16 checks pass, 6 fail | the same 16 and the same 6 |
| `//datacube:deephaven_board_test` | 19 pass, 4 fail | the same 19 and the same 4, in two runs of three |

Every failure is a check of the grid's shared base ("0 bases made", "the grids read 0 bases"): the branch makes no
base today, which is phase 5's build (the landing plan's §6a, item 6), not the server's version. One of three runs of
the board on 43.1 failed a fifth check, "after the restart, ticking: 0 sent, 1 fetched" (a read that landed inside the
three quiet seconds after the server came back); the other two passed it.
