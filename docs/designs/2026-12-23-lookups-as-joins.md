# On Snowflake and Databricks, a lookup is a join (2026-12-23)

**Signed off:** the user, 2026-12-23: "Do it" (to "Do you approve the design ..., so I can start with the key lookups in
PR #456?").

## The problem

Looking a value up by key is what a pricing program does most:

```
trades->extend(~rate: t | rates->filter(r | $r.ccy == $t.ccy)->map(r | $r.rate)->toOne())
```

Lite writes the lookup as a subquery that reads the trade's row. DuckDB, BigQuery and H2 answer that. Snowflake refuses
it ("Unsupported subquery type cannot be evaluated"), and so does Databricks ("Correlated scalar subqueries must be
aggregated to return at most one row").

The first version of PR #456 made each subquery an aggregate, which both accept. It passed its review, but measured
against SQL written by hand it is the wrong form, so it is not merged:

- **Each value is a join of its own.** Ten values from one table are ten joins of that table.
- **A lookup by key and date may never finish.** With 750,000 instruments of three versions each, Databricks had not
  answered 2,845 trades after 25 s. A join written by hand takes 0.6 s.
- **Snowflake fails on a row nobody asks for.** Where the value is a text read as a number, it reads the whole table's
  texts first, so one bad row fails the statement.

## The rulings it rests on

- What one database alone needs is that database's dialect's, written from a closed tree (invariants 3 and 3a;
  `docs/designs/2026-12-15-ts-lean-sql-three-homes.md`).
- Two rows where `toOne()` asks for one are an error, as in Pure, never an empty value (the upstream-fidelity tenet).
- No database is customized: this uses no setting, hint or extension.

## The approach

One pass in the two dialects, `LookupsAsJoins`, in place of #456's `RowLookupsAsAggregates`. A select joins the table it
looks values up in once, grouped by the key:

```sql
SELECT t.id, CASE WHEN l.n > 1 AND l.k = t.ccy THEN <the error> ELSE l.rate END AS rate
FROM trades AS t
LEFT JOIN (
  SELECT r.ccy AS k, COUNT(*) AS n, ANY_VALUE(r.rate) AS rate
  FROM rates AS r
  GROUP BY r.ccy
) AS l ON l.k = t.ccy
```

1. **Lookups of the same rows share the join.** It brings back the columns they read, and how many rows there were.
2. **The join never fails; the trade that asks does.** The error, and any work on the columns, is in the trade's own
   value, so a bad or doubled row that nobody asks for does no harm. The error also reads the trade's key. Without that,
   Snowflake can join the rates to a third table first, and raise for a key no trade has: it did in four of the eight
   places tried, and with it in none.
3. **A condition that is more than equal keys is answered once for each different question.** Trades share currencies
   and days: 15 million of them ask 60,150 different questions.

   ```sql
   LEFT JOIN (
     SELECT q.ccy, q.day, COUNT(*) AS n, ANY_VALUE(r.rate) AS rate
     FROM (SELECT DISTINCT t.ccy, t.day FROM trades AS t) AS q
     JOIN rates AS r ON r.ccy = q.ccy AND r.start <= q.day AND q.day < r.until
     GROUP BY q.ccy, q.day
   ) AS l ON l.ccy = t.ccy AND l.day = t.day
   ```

   The trades' own filter goes into the list of questions. Where the trades are a subquery, both read it from one
   `WITH`, as lite writes any rows a statement reads twice. Neither database lost a trade that way, even where the
   trades were cut by a limit or drawn at random (measured).

   Keys of two types go this way too. A Float can equal two different whole numbers, and with the rates grouped by the
   whole number the trade would come out twice, with no error (measured). Lite refuses to compare the two in a program,
   but a join declared in a store can.
4. **Lookups nest.** One keyed by another's value joins after it. An object inside a looked-up object joins inside that
   object's lookup. One read after a group (a filter on a sum) joins the groups, not the trades.

`ExistsJoins` also joins grouped keys, for ClickHouse, but only for an `EXISTS` in a filter: it brings back no value and
counts nothing.

**What changes for a program:** only statements these two databases refuse today. Their answers are DuckDB's.

## What it gives

SQL by hand, in seconds as a program waits for it, the median of two or three runs: 15 million trades on Snowflake, 7.5
million on Databricks. "Over 25" was cancelled there.

| Lookup | #456 | This | Joined by hand, nothing checked |
|---|---|---|---|
| Snowflake: one value, 25 keys | 0.53 | 0.34 | 0.28 |
| Snowflake: ten values, 25 keys | 0.99 | 0.42 | 0.29 |
| Snowflake: ten values, 1.5 million keys | 3.3 | 1.2 | 0.88 |
| Snowflake: by day, 25 keys of 2,500 days each | over 25 | 1.3 | over 25 |
| Snowflake: by day, 1.5 million keys of 3 versions each | 1.9 | 2.0 | 1.1 |
| Databricks: one value, 25 keys | 0.61 | 0.58 | 0.59 |
| Databricks: ten values, 750,000 keys | 1.4 | 0.74 | 0.66 |
| Databricks: by day, 25 keys of 2,500 days each | 0.77 | 1.3 | over 25 |
| Databricks: by day, 750,000 keys of 3 versions each | over 25 | 1.0 | 0.86 |

- #456 is ahead in two rows: by 0.1 s on Snowflake's three versions, and on Databricks' 25 keys by day. Databricks asks
  by the day alone there, for every key at once: quicker for 25 keys, and not done in 25 s for 750,000.
- A few trades against a large table (150 million rows, on Snowflake) take 2 s, as by hand. Both databases pass the
  trades' keys down before they group.
- It also answers what #456 leaves refused: a value that reads the trade's own columns and a lookup inside a lookup's
  filter, on Snowflake, and objects three deep, on Databricks.

## What it will not do

- **Change any other database's SQL.** DuckDB is at a join's speed for one value. Ten values from one table could go
  from 1.07 s to 0.19 s there (five million rows): a change of its own, after this one.
- **Use an ASOF join.** It is the fastest form where every trade has its own time (1.5 million trades on Snowflake:
  0.3 s against 6.6 s). But it finds one row and cannot see that there are two, and Databricks has it switched off. A
  program that wants it writes `asOfJoin`, which lite already sends to Snowflake as its own ASOF join.
- **Drop the count where the model says a key is unique.** Neither database enforces a key, and the count costs 0.1 to
  0.4 s on 15 million trades.
- **Answer every lookup.** These stay refused, as today: on Snowflake, one whose rows are first cut (`limit(1)`); on
  both, one keyed by two of the rows around it, one keyed by a list's element, and one inside a join's own condition.

## The proof

- The 53 lookup queries already compared with DuckDB, on both databases: DuckDB's answer, or its error for two rows, but
  for those listed above as refused.
- Bad and doubled rows that nobody asks for, with the value read in the same eight places (a column, a filter, a group's
  key, a join's key, another lookup's key), over tables large enough for the database to reorder the joins.
- The table above, measured again with lite writing the SQL.
- `LookedUpValuesTest` and `LookedUpRowsTest` on every database, a focused test for each rule, and `run-cloud`.
- The 230 time series statements tuned for Snowflake do not change by a letter.

## Tier and landing

Two PRs, so that each stays small, both tier 2 (`core/`), each with its own review and `run-cloud`:

1. **The keys** (rules 1, 2 and 4), in #456, in place of what it holds now. Lookups by day stay refused, as today.
2. **The days** (rule 3).

## Changed since the sign-off

- A lookup of `distinct()` rows is answered too, on both databases. This page had it stay refused on Snowflake.
- Where a key is itself looked up, one more join counts the rows that meet the lookup's other conditions: two rows for that
  key are an error only for a trade with a row to compare it with. It takes 0.01 to 0.3 s on 15 million trades.
