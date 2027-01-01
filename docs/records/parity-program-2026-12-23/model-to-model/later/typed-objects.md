# Typed objects or JSON text from the database, for graph fetch and model-to-model: what was measured (2026-12-23)

**The answer:** possible, and the right place to end up, but not for speed, and not first. Do it once a graph fetch's
nodes are planned as rows (the model-to-model design's step 2): then it is one change in one place.

## Measured

Lite's own SQL for a graph fetch, and the same SQL building DuckDB structs in place of JSON, run by the product's
runner on DuckDB 2.0.1. Both answers were the same but for the date's zone. Warm runs, milliseconds, 4 cores.

| | JSON written by the database (today) | objects, JSON written in Java | objects, nothing written |
|---|---|---|---|
| 1,000,000 flat objects, 5 properties | 293 to 298 | 260 to 265 | 101 to 106 |
| 200,000 people, each a home and 5 addresses | 350 to 356 | 395 to 402 | 280 to 326 |

A JSON answer costs about the same either way (11% less flat, 13% more nested). Only a reader that wants values, not
text, gains: up to three times.

## Why it is still right

- The types survive. A date, a decimal or an enumeration reaches the writer as itself. Today the edge scans the JSON
  text to put legend-engine's key names and object references in it (register rows S465 and S362).
- A graph fetch could answer Arrow with its types. (Corrected 2026-12-25: lite's own door answers Arrow today, one column of JSON text; only legend-engine's door refuses it.)
- It is one road. `Class.all()` and `^Class(...)` already answer objects; a graph fetch is the answer that is still text.
- No new mechanism: lite's SQL tree has one object node, which each dialect already writes. DuckDB, BigQuery,
  ClickHouse, Databricks and Trino hold it natively; H2, SQLite, Postgres, MariaDB and Snowflake hold it as their own
  JSON, which the reader decodes by the plan's types.

## What it costs

- An object's fields are fixed, and a graph's are not always: a subtype tree gives some rows properties others lack (7
  uses in the stress corpus), so "not there" needs a mark apart from "empty".
- `serialize(...)` is a String in Pure. Where a query goes on to use it, the database must still write one, so the JSON
  spelling in SQL stays for that use.
- The writers for JSON, legend-engine's format and Arrow each learn to write a nested object.
