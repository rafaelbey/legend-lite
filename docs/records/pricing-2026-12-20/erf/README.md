# lite's `erf`: its formula measured (2026-12-22)

`docs/designs/2026-12-21-erf.md` is the design. `formula.py` compares the formula lite writes for a database with no
`erf` (`lowering/ErfFormula`) with #107's, on numpy's doubles and on DuckDB 2.0.1 (one thread, a 4-core cloud machine).

**How far it is from erf at 40 digits** (`accuracy`, 20,000 values a row):

| Piece | From | To | At most, in units in the last place |
|---|---|---|---|
| Sun's fraction | 0 | 0.84375 | 0.85 |
| Cody's second fraction | 0.84375 | 4 | 1.37 |
| Cody's second fraction, past where he gives it | 4 | 6 | 0.50 |
| Cody's third fraction, which #107 used there | 4 | 6 | 0.50 |

No piece ever steps down. erf is 1 in a double from 5.9216, so past 6 the formula writes 1.

**What it costs** (`speed`, 3 million values, the best of five; the range of four runs):

| | #107's | lite's |
|---|---|---|
| Of a computed value | 145 to 220 ns, 5,373 characters | 24 to 41 ns, 2,406 characters |
| Of a column | 142 to 252 ns, 3,494 characters | 24 to 40 ns, 1,352 characters |

The two gave the same value to the last bit for all 3 million, and for 400,000 more in each range from 0 to 0.84375, 4,
6, 27 and 1,000. Most of what went is #107's care to keep each branch safe to evaluate anywhere, `LEAST` and `GREATEST`
around its reads; DuckDB evaluates a branch only on the rows that take it.

**The options book** (100,002 options, `../spikes/scripts/duckdb_speed/pure/options.pure`, three calls of `erf`; the best
of seven, one thread / four):

| | Characters | Time |
|---|---|---|
| With #107's formula | 56,943 | 0.95 / 0.46 s |
| With lite's | 33,767 | 0.61 / 0.31 s |
| With #107's, its inner values made columns by hand | 37,760 | 0.65 / 0.33 s |
