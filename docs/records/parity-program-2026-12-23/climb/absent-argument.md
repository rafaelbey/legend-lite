# A mapped function of an absent column (no corpus test)

Found by a sweep of every mapping function over columns that are null (137 functions, lite on DuckDB against
legend-engine on H2).

**What was wrong,** each where legend-engine answers null:

- `decodeBase64(T.S)` answered an empty text: the padding is a concatenation, which reads a null as an empty text.
- `substring(T.S, T.N)`, `N` null, answered the whole text: DuckDB's `greatest`, which clamps the start, skips a null.
- `bitShiftLeft(T.I, T.N)` and `bitShiftRight`, `N` null, raised "max bits allowed is 62": the check asked whether the
  count is in range and raised otherwise.

**What changed.** A decoder that needs the padding (DuckDB, Postgres, Trino) has it joined by `||`, which a null makes
null, and one that does not (SQLite, MariaDB, MySQL) reads the text without it. The clamp keeps a start that may be null
where the text is not. The check asks whether the count is out of range. No SQL size pin rises.

**What is left.** BigQuery, ClickHouse, Databricks, Snowflake and MongoDB join the padding by a concatenation that skips a
null, as read from their dialects; not run.

**Tests.** `AbsentArgumentIntegrationTest`, and `AbsentArgumentPostgresTest` on the embedded Postgres.
