# A graph fetch sorts only where the program asks (2026-12-24)

**Signed off:** the user, 2026-12-24: "do all the graph fetch fixes", to the question whether to build the sort fix with
this page, S131's amendment and the corrected tests. The rule is theirs of the same day: "even sorting inside in product
is bad unless asked for by user/query".

## The problem

Every graph fetch sorts by primary key, its objects and every array below them, though no query asks for it:

```sql
SELECT json_group_array(json_object('name', t0.NAME, 'people',
         (SELECT json_group_array(json_object('name', t1.NAME) ORDER BY t1.ID ASC) FROM PERSON AS t1 WHERE ...))
       ORDER BY t0.ID ASC) FROM FIRM AS t0
```

It was written on 2026-07-29 so that five of legend-engine's tests would compare in a stable order. Tests and product
share one compiler, so the product got it too. legend-engine writes no such sort (`relationalGraphFetch.pure`,
4.145.0), so removing it brings lite closer to upstream.

A database must read every row before it can sort, so nothing streams until then. Through the product on DuckDB, with 4
threads, over a table stored in its key's order and over one that is not (medians of three runs):

| | with the sort | without |
|---|---|---|
| 3 million objects: the first arrives after | 113 / 156 ms | 27 / 24 ms |
| the whole answer | 384 / 525 ms | 545 / 539 ms |
| 300,000 objects, 3 million in their arrays: the first | 995 / 942 ms | 383 / 439 ms |
| the whole answer | 1,115 / 1,066 ms | 884 / 969 ms |
| the memory DuckDB takes for 3 million, beyond the table | 225 MB | 5 MB |

**The whole answer of a fetch with no arrays gets no faster, and slower over a table stored in key order.** The cause is
a fault of DuckDB 2.0.1, not the missing sort: it runs the last step of a prepared statement on one core, and lite
prepares every statement it sends. Without a sort that step is the whole query; with one it only reads the sorted rows
out. Every DuckDB query that answers many rows pays it, on `main` too: over 3 million rows DuckDB takes 1.7 to 6.5 times
as long as its 2.0.2 test build does, a sorted query 1.8. DuckDB has fixed it for 2.0.2, planned for 2027-01-13, and
moving to it is a follow-up. A million objects through lite, whole:

| | DuckDB 2.0.1 | the test build 2.0.2.dev2612181210 |
|---|---|---|
| `main`, sorted by the key | 173 ms | 156 ms |
| this change | 221 ms | 110 ms |

`preserve_insertion_order=false` is no way round it: with it DuckDB 2.0.1 answers a prepared `ORDER BY` out of order (6
runs of 6).

## The rulings it rests on

- **"Product SQL carries no ordering it did not ask for"** (the user, 2026-09-20), built for tables then and never for
  graph fetches.
- **S131**: a sorted side compares in order, one with no sort in any. Its row still listed a JSON document's arrays as to
  follow; this change amends it.
- **Tenet 6 of the six**, no modes in the core: the answer is not a flag that sorts for tests.

## The approach

1. **The sort is deleted, not switched off.** A graph fetch's statement has an `ORDER BY` only where the program defines
   the order: a sort in the query, or in the function its mapping reads, or a `concatenate` the query writes.
2. **An order asked for holds.** `Person.all()->sortBy(p | $p.name)` is written once, by the envelope the objects are
   built in. Under a `take(n)` it is written twice, inside to choose the rows and outside to order them, as an inner
   order promises nothing outside.
   - **Distinct objects.** The `distinct` is written under the sorts asked before it, as equal objects sort alike:
     Postgres and H2 refuse a `SELECT DISTINCT` sorted by a value outside its list, which DuckDB and SQLite take.
   - **Collections put together.** Pure's `concatenate` keeps the first's objects before the second's. Each side's
     graph writes its own objects, and its branch of the `UNION ALL` shows beside each its own number and, where a side
     is sorted, the row's. One graph over both sides' rows, as before, wrote the second's objects as the first's: read
     at two dates, all said the first. The sets of a mapping's union, and two relations put together, have no order, so
     none is written.
3. **The judges compare an array with no order of its own in any order, at every level of the document.** What has an
   order is `OrderView`'s to say, as it already is for rows; `UnorderedArrays` asks it of each array of a tree. The host
   judge compares such an array as a multiset. The database judge writes both sides' in one order, by the elements' own
   text, and compares the texts. An array with an order still compares in it. The host judge finds the array in the text
   legend-engine's door writes too: inside its envelope, and under its spelling of a key that calls a property.
4. **The same sort leaves joined texts over a union mapping.** A `joinStrings` over a mapping's several sets numbered
   and sorted their rows. It stays where the query itself writes a `concatenate`, whose order Pure defines.

## What it leaves, each for the user to see

- **A union sorted or cut before a graph fetch answers now.** It failed with an internal error, the added sort reading a
  column the cut had dropped. legend-engine sorts and cuts each set of the union apart, a bug of its own (F103), so this
  is a new difference: register `union-cut-before-a-graph-fetch`, ruled by the user, 2026-12-25 ("I accept the 2
  objects").
- **A checked fetch's arrays compare strictly.** A defect names its element by its place (`addresses[1]`), so moving
  elements would move what it says. Place and array are read from one array, so they agree at every run.
- **A constraint over a to-many still picks one row by primary key** (`GraphEmission.firstOf`), where its predicate has
  no value for some element. It orders no answer: without it the same data could pass at one run and fail at the next.
- **Nine databases' own judge refuses such an array by name**: BigQuery, ClickHouse, Databricks, Deephaven, MariaDB,
  MongoDB, MySQL, Snowflake and Trino, for which no order of texts by code point is measured. DuckDB, H2, Postgres and
  SQLite have one. The host judge compares on all.
- **There is no way to ask for a sorted child array** but a mapping whose function sorts. Before, every child came by
  key; a program that leaned on that has nothing to write in its place yet. A follow-up.
- **Two of legend-engine's tests read an unordered fetch by place:** one picks object references by position, one joins a
  fetch's objects into a text. They pass because the test database answers in a stable order, as legend-engine's own runs
  of them do.
- **Some orders asked for are still lost, as before this change:** a sort and a cut, then a filter or a `distinct`; a
  sort, then `distinct` twice; a sort by whether some linked object matches, then a `distinct`. The rows come from a
  subselect whose order nothing outside it states. A follow-up.
- **The size of two collections of objects put together is wrong, as before this change:** `size()` counts the letters
  of their JSON (285 for eight people), and `isEmpty()` says no of two empty ones. A follow-up.
- **One statement grows**, by 33 characters: a `sortByReversed(...)->take(3)` over a table with no primary key, which
  had no order outside its limit and could answer its three rows in any.

## The proof

- `GraphFetchOrderTest`: no fetch that asks for no order writes one, over every shape of tree (children, embedded, a
  subtype's, a union's, a model-to-model's, checked, with object references); one that asks is answered in it; a union
  is sorted and cut as one; collections put together come in turn, each object at its own side's date, and distinct
  objects in the order asked for, by the statement's own `ORDER BY`. On DuckDB, H2 and SQLite.
- `FetchedArraysInAnyOrderTest`, `EqualityJsonOrderTest`: both judges, on DuckDB, H2 and SQLite, pass an array in any
  order, and fail one with a wrong, missing or repeated element, or a sorted one out of order. `UpstreamPrintsTest`: the
  host judge does through legend-engine's envelope and keys.
- legend-engine's whole relational corpus, by the host judge, on DuckDB and on H2: no verdict moves.
- The same corpus on DuckDB with every array and every fetch that has no order delivered backwards, by a change this
  pull request does not hold: nine more tests fail than forwards, none for a graph fetch's array compared in an order it
  does not have. They are the two that read by place, one checked fetch, and six over a table's rows written as JSON,
  which this change does not touch (four of the six fail only because one other does).
- The stress corpus, 7,035 tests: one moves, from refused to right, the union's cut.
- Sixteen of lite's own tests had the key's order written into their expected answers. Each asks for its order now, or
  compares in any.
- The size pins: every graph fetch's SQL gets shorter, but the statement above.

## Tier and landing

Tier 2, one pull request, with `run-cloud` on its last commit: a graph fetch runs on Snowflake in
`LookedUpRowsTest`. The user's word for the change is above, and for the union's row in the register.
