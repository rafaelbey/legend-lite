# Lite reads a data product as it is deployed

**Signed off:** the user, 2026-12-29, on this page and the answers that move: "Okay merge 750 but why didn't we fix past date and
business dates while we have been waiting?"

Amends `2026-12-23-access-points-as-views.md`, which says that lite's own reads never use the deployed view.

## The problem

A person who is given a data product and nothing else can read it with any SQL tool, and not with lite. Lite works the
product's logic out again on the tables under it, and the database refuses them there. Seen on Postgres 16 on 2026-12-29,
with a person given the product's schema, its view and its function: SQL right, lite "permission denied for schema desk".
So whoever uses a product in DataCube or Python must be given the raw tables too.

## What changes

1. **On Postgres and Snowflake, `#P{product.accessPoint}#` reads what `deploy` made**: the view, or the function with its
   values. What a query does after it (filters, groups, joins) is written round it as round any table.
2. **Rights on the product are then enough**: on its schema, and on the view or the function. None on a table, nor on lite's
   record of batches.
3. **No way round.** Where the view is not there, or may not be read, the query is refused by the product's name, with what
   to do: deploy it, or ask for access to it. Lite never goes to the tables instead.
4. **Everything else reads tables as today**: a query of an ingest or a materialized view, a materialized view's refresh, and
   a deploy's own text, a product that reads another product among them.
5. *Amended 2026-12-29: DuckDB too reads what `deploy` made (`2026-12-29-teams-use-each-others-models.md`), so the next
   two sentences no longer hold.* **DuckDB stays as it is.** It has no accounts, so a view there protects nothing; and with Iceberg the views are in the
   file of whoever deployed, which nobody else has. There the catalog gives rights on tables alone.
6. **A product served from somewhere else than its history** (a live target, a runtime that is no deployment) stays as it is.

## Downsides

- **A product must be deployed before lite can read it** on those two databases. Today an answer needs only the tables.
- **An answer follows the last deploy, not the model in front of you.** Whoever edits a product sees the change after a
  deploy; before one, they run its function as a query, with rights of their own on the tables.
- **Slower on Postgres for a product with parameters** where the query filters its answer: the filter is applied to all of
  the function's rows (40 ms against 0.04 ms, of 100,000 rows, as measured for the page this amends). A view has no such cost.
- **An access point that cannot be saved as a view or a function cannot be read there at all.** Before, whoever had its tables
  could.
- **An access point sorted by a column that it does not show, or sorted before its rows are made distinct or grouped, can no
  longer be deployed or read** on those two databases: a view keeps no order. The refusal names the column. Its owner shows it,
  sorts after the select, or takes the sort away. One cut to a single row is not refused.
- **These answers move**, where the tables answered before:
  - A class with a processing date, read from a product, is answered for `%latest` alone, and only where the product's function
    reads every dataset through `latest()`; over any other product it is refused at every date. A past date, a range and every
    version are refused: no date can be asked inside a view.
  - A class with a business date, read from a product, is refused at every date, `%latest` too, for the same reason.
  - An error raised inside a product keeps its words and loses its kind (`DIVIDE_BY_ZERO`).
  - A Decimal from a function that takes one is longer: 18 digits after the point on Snowflake (`5000000000.000000000000000000`),
    and on Postgres what the calculation gives. The value is the same.

## Proof

- Postgres, with every pull request: a person given the product alone reads each kind of access point through lite, by the
  command line's server and by Python, with the answers of one who has the tables; is refused an ingest's table; and is
  refused by name before the deploy.
- Snowflake: that the SQL sent names the view alone, and gives the same rows. We have one user there, so no person with the
  product alone can be tried.
- The trial's scripts again, whose "consumer" is refused today.

## What it rests on

- The user, 2026-12-29: "Lite can't read data products? That seems like a pretty important piece of work?"
- `2026-12-28-who-makes-and-who-loads.md`: a deploy makes every view and function, and rights are the entitlements service's
  alone. A data product only grows, so a view that people read keeps its columns.

Tier 2, one pull request with `run-cloud`.
