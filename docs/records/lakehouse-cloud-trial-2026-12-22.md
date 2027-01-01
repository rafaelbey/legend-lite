# Trial: can a batch land whole, or not at all, on each cloud database? (2026-12-22)

A record for step 5 of phase 6 (`docs/designs/2026-12-22-lakehouse-end-to-end.md`). One small load on each database's CI
account, in tables of its own that were dropped afterwards. The scripts were scratch and are not kept.

**The load.** A table keyed by day and id holds Monday's and Tuesday's rows at batch 1. Batch 2 is a new Tuesday: it
closes Tuesday's open rows at batch 1 and adds its own, and leaves Monday alone. Batch 3 is the same with a value that
is not a number, found only when the statement runs.

| | Batch 2 closes and writes only Tuesday | Batch 3 leaves nothing | Also tried |
|---|---|---|---|
| Snowflake, one transaction | yes | yes | a reader during the load sees the batch before it; a loader that disappears halfway leaves nothing |
| BigQuery, one script holding `BEGIN TRANSACTION` and `COMMIT TRANSACTION` | yes | yes | nothing |
| Databricks, ordinary tables, one `MERGE` | yes | yes, in strict mode | a transaction, refused: "Only UC-managed tables can be written in a transaction" |

**What step 5 takes from it:**

- **Databricks needs strict mode** (`SET ansi_mode = true`, which lite's dialect sets). As the warehouse comes, a bad
  number becomes null without a word, and batch 3 lands.
- **Databricks' batch record is a second statement,** after the `MERGE`. A re-run must notice a batch that landed and
  was not recorded.
- **Not tried:** a Databricks transaction over Unity Catalog tables, which the account cannot make; a reader during a
  load, and a loader that disappears, on BigQuery and Databricks; any large load.

**The Databricks statement that worked.** Each open row of the partitions being replaced comes in once as `close`, and
each new row once as `new`, so one `MERGE` does both:

```sql
MERGE INTO t USING (
  WITH stage (day, id, qty) AS (VALUES ...)
  SELECT day, id, CAST(qty AS INT) AS qty, 'new' AS kind FROM stage
  UNION ALL
  SELECT day, id, qty, 'close' FROM t WHERE lake_out_id = 999999999 AND day IN (SELECT day FROM stage)
) s
ON s.kind = 'close' AND t.lake_out_id = 999999999 AND t.day = s.day AND t.id = s.id
WHEN MATCHED THEN UPDATE SET lake_out_id = 1
WHEN NOT MATCHED THEN INSERT (day, id, qty, lake_in_id, lake_out_id) VALUES (s.day, s.id, s.qty, 2, 999999999)
```
