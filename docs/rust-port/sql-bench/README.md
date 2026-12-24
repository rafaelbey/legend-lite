# The SQL generation benchmark's records

`record-<yyyymmdd-hhmm>.tsv` and `.md`, written by `python3 rust/tools/parser-bench/bench.py sql record`
(docs/rust-port/SQL_BENCH.md), never overwritten; the newest is what `bench.py sql regress` holds later runs to.

No record is taken yet (2026-12-23): the harnesses are ready and a trial shows native Rust losing gated rows
(SQL_BENCH.md, "The trial").
