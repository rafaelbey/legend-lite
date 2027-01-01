# The SQL generation benchmark's records

`record-<yyyymmdd-hhmm>.tsv` and `.md`, written by `python3 rust/tools/parser-bench/bench.py sql record`
(docs/rust-port/SQL_BENCH.md), never overwritten; the newest is what `bench.py sql regress` holds later runs to.

No record is taken yet (2026-12-23): the harnesses are ready and a trial shows native Rust losing gated rows
(SQL_BENCH.md, "The trial").

`reference-<yyyymmdd-hhmm>.tsv`, written by `python3 rust/tools/parser-bench/bench.py sql reference RAW...` from five
finished regress-length takes (SQL_BENCH.md, "The redesign of the 10% test"), never overwritten; the newest is what
`bench.py sql regress` holds a take to under `BENCH_REGRESS_RULE=reference`. `reference-<...>.unheld.tsv` lists the
tail rows that reference leaves unheld. The takes' raw files stay in the stage's scratch; the reference names each by
path and sha256 and holds each take's statistic of every row.
