# Compute once per row, step 1, measured (2026-12-22)

The design is `docs/designs/2026-12-21-compute-once-per-row.md`. Each statement is as lite writes it with the rule off
and with it on, run one after the other in one session, result caches off.

| Statement | Database | SQL characters | Time |
|---|---|---|---|
| An option book: the price and four Greeks, written as functions with lets | DuckDB, 100,000 options | 677,538 → 8,434 | 4.8 → 0.08 s |
| | Databricks, 100,000 | 868,633 → 10,522 | 9.7 → 1.3 s |
| | BigQuery, 1,000 | 933,940 → 14,323 | 7.5 → 1.0 s |
| | Snowflake, 100,000 | 852,623 → 11,404 | 39 → 33 s |
| Monte Carlo, a European option, the inverse normal a function | DuckDB, a million paths | 51,776 → 4,849 | 1.0 → 0.45 s |
| | Databricks, 100,000 | 62,432 → 5,733 | 1.8 → 1.2 s |
| | BigQuery, 1,000 | 156,938 → 10,903 | 1.5 → 1.0 s |
| | Snowflake, 100,000 | 75,063 → 6,188 | 10 → 10 s |
| Monte Carlo, an Asian option, the same function | DuckDB, a million paths | 54,149 → 5,990 | 6.8 → 3.3 s |
| | Databricks, 100,000 | 65,486 → 7,408 | 2.3 → 1.4 s |
| | BigQuery, 1,000 | 86,321 → 9,664 | 4.0 → 0.8 s |
| | Snowflake, 100,000 | 78,923 → 7,762 | stopped at 265 s, still compiling → 342 s |

Each pair's answers agree to 14 digits. The Asian option's long form never finished on Snowflake, so there is no pair
there.

- **Snowflake gains size and little time.** Nearly all of its time is compiling: the option book ran in 0.3 and 0.4 s,
  the Asian option's short form in 3 s. As it compiles, it writes a subquery's columns back into what reads them. One
  more change to the SQL stops that, and the option book then compiles in 0.35 s: `snowflake-compile.md`, a change of
  its own.
- **BigQuery at 100,000 paths** refused the European option's short form for its CPU use, after 350 s. The long form was
  still running when it was stopped at 347 s. The cause was not looked into.
- **The other spikes** (trees, linear rates, options with `erf`, exact deltas) are written the same to the byte: their
  columns were made by hand. The curve bootstrap is 5% shorter, its recursion's step untouched.
- **The curve bootstrap** finishes compiling on Snowflake in neither form (stopped at 90 s; the spikes saw 735 s). It
  needs another program there: `snowflake-by-hand.md`.
- **Random programs** of nested lets, functions, CASEs, raises, filters, groups, windows and joins, off and on: 450 on
  DuckDB, Postgres, H2 and SQLite, and 100 on each of Snowflake, Databricks and BigQuery. No answer differed, and none
  that answered raised. Databricks and BigQuery refused nine as lite wrote them before (a subquery reading an outer
  column; a group key's copy not taken for the key) and answer them now.
- **A second set, other seeds:** 1,150 more on DuckDB, 375 on Postgres, 450 each on H2 and SQLite. No answer differed.
  One program on H2 raises where it answered before: an AND whose first part raises, the case the design names. SQLite
  answers two that were too long for it before.
- **Four more databases:** 675 programs on ClickHouse, 675 on MySQL, 1,125 on MariaDB and 165 on Trino.
  - No answer differed at the rule's own setting. One MariaDB program raises where it answered, with the budget cut to a
    fifth: a bug `main` has there without this rule (`spikes/BUGS.md` 22).
  - ClickHouse answers 29 whose longer SQL it refused, and Trino 10.
  - The programs ran 3 to 6 times faster, all together.
- **The time series tests:** 679 statements planned for each of Snowflake, Databricks and BigQuery, off and on, none
  run: none changes.
