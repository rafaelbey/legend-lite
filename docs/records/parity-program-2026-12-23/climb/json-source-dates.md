# Dates read from a JSON source

2026-12-24. A `Date` or `DateTime` property of a `JsonModelConnection`'s class, alone, in a list, or inside an object the
document holds, read by both kinds of connection. Asked of legend-engine with 32 texts, each as a `Date`, a `DateTime`, a list and a `StrictDate`.

| the document writes | legend-engine | lite before | lite now |
|---|---|---|---|
| `2020-01-02T03:04:05-0500`, `...+0100`, also after a minute or a fraction | the instant, in UTC | the offset dropped: a wrong time | the instant, in UTC |
| `...+01:00`, `...-05`, an offset after an hour alone, an offset with a space for the `T` | refused | the offset dropped, or refused | refused by name |
| `.123456789`, any digit past the sixth that is not zero | kept | cut to six digits | refused by name (register: `json-source-date-digits`), on Trino and Snowflake kept |
| nine digits that end in zeros, no offset, `Z`, a day alone | answers | answers; on ClickHouse a date that ends in `Z` was null | the same, on ClickHouse too |

Held on DuckDB, H2 and SQLite (`JsonM2MIntegrationTest`), on MariaDB, MySQL, Trino, ClickHouse and Postgres
(`DataSourceServersTest`), and on BigQuery and Databricks (four of the first's cases, in `//core:values_<cloud>_test`).
BigQuery refuses a time without its second (`T03:04`, `T03:04-0500`), as before; Databricks reads it.
BigQuery takes no raise beside a `DATETIME` ("Function is not implemented. id: cast_datetime_to_datetime"), so a zoned read
is guarded around its text. Snowflake was asked for the expression alone, over constants: it reads no JSON source (below).

What was wrong: the text was cast to a date-time, and a cast drops an offset and cuts digits. Now `valuesIn`, the reader of
a document's lists, reads a date too, as `SqlFn.JSON_DATE_TIME`, which every dialect writes (`dialect.JsonDateTime`).

A date a program reads from a Variant by its own `to(@Class)` is the database's cast, as before.

**Not covered:** a `StrictDate` written with a time is its day as written. `2020`,
`2020-01` and `2020-01-02T03` are refused, where legend-engine answers them. The text of a date is lite's, nine digits.

**Found and left:** Snowflake refuses every query over a JSON source, `invalid identifier '"t0".DATA'`: the records' column is
written `"data"` and read `"DATA"`; the smallest case is any property of any document. And a `data:` URL is not percent-decoded: `{"s":"a%20b"}` answers `a%20b` (legend-engine `a b`),
`100%25` answers `100%25` (`100%`), `%C3%A9` answers `%C3%A9` (`é`); a bare `+` stays `+`, where legend-engine reads a
space. Its place is `DataSources.content`; `ServiceTestRunner` writes a test's data into such a URL unencoded.
