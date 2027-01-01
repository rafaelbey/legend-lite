# 2026-12-25 — DuckDB 2's larger buffer slowed every streamed answer

The nightly's timing card failed on some nights and passed on others: `arrow.first_byte_x100` read 29 to 31 against a
limit of 28. Two causes, each fixed at its place.

## What changed

- **A streamed answer buffers 1 MB again.** DuckDB fills a streamed answer's buffer before it hands over the first rows.
  DuckDB 1's default was 1 MB; DuckDB 2's is 10 MiB, so since the upgrade (#405, 2026-12-20) every streamed answer began
  and ended later. `DuckDatabase.connect` sets each connection back to 1 MB: DuckDB keeps the setting by connection and
  refuses it as a database opens.
- **The first byte is held against a one-row answer's time, not against its own answer's.** A share of the whole request
  rises when the rest gets faster, and it could not tell the slow buffer from the fast one.
  `arrow.first_byte_to_one_row_x100` and `json.first_byte_to_one_row_x100` replace `arrow.first_byte_x100` and
  `json.first_byte_x100`: the fastest of 15 each, asked in turn, unsorted, pinned at the target of 100 with 15%.

The warehouse's server reads whole answers, not streamed ones, and Python's reads did not move with the setting (28.8 ms
against 29.4 for a million rows as an Arrow table), so neither sets it.

## Measured

One Linux x86_64 machine, 4 cores, a million rows in Arrow over HTTP, the three servers asked in turn, 28 rounds:

| | First byte, sorted | Whole, sorted | First byte, unsorted | Whole, unsorted |
|---|---|---|---|---|
| Before DuckDB 2 (`d70cc3fd12`) | 40 ms | 180 ms | 15 ms | 139 ms |
| `main` at `24c6141ca8` | 58 ms | 218 ms | 28 ms | 169 ms |
| The same with 1 MB | 45 ms | 194 ms | 18 ms | 144 ms |

## Until DuckDB 2.0.2

DuckDB 2.0.1 runs the last step of a prepared statement on one thread, and lite prepares every statement. A larger
buffer only pays when several threads fill it. The whole read by DuckDB alone, through its C library, 25 runs twice:

| | Unsorted | Sorted |
|---|---|---|
| 1.5.6 | 24 ms, 1.2 cores | 47 to 52 ms, 2.0 cores |
| 2.0.1 | 32 to 48 ms, 1.1 cores | 62 to 69 ms, 1.8 cores |
| 2.0.1 with 1 MB | 27 ms, 1.1 cores | 55 ms, 1.8 cores |
| 2.0.2's test build | 12 ms, 2.8 cores | 28 to 33 ms, 3.2 cores |
| 2.0.2's test build with 1 MB | 25 to 27 ms, 1.3 cores | 45 to 50 ms, 2.1 cores |

So the setting goes with the upgrade to 2.0.2. Without it, on that build, the new rows read 89 to 93 for Arrow and 99 to
106 for JSON, within the limit of 115.

The new rows, five runs each on that machine (limit 115):

| | Arrow | JSON |
|---|---|---|
| With the 10 MiB buffer | 124 to 149 | 129 to 170 |
| With 1 MB | 69 to 99 | 94 to 101 |

## What moved

No test's expected answer. The timing card's two first-byte rows are replaced, with their pins, tolerances and targets
(`ArrowScorecardTest`).
