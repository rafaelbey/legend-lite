# Any query lite can run, as a materialized view and as a data product (2026-12-26)

**Signed off:** the user, 2026-12-26: "We should refuse matview and data product on anything we don't own/load ourselves
that should stay an invariant / For everything else it should just work exactly like any query lite can run / Including
incremental matview through classes and graph fetch/not flattened - those should just be stored or returned as variant
right? / I don't see anything outside of data we dont load ourselves that should not be supported (maybe non
reproduceable functions in matviee is the other case) - what do you think?"

They were answered the same day with what this page says and with the order it is built in. It amends
`2026-12-23-access-points-as-views.md` and `2026-12-24-materialized-views-and-availability.md`; each says where.

## What it gives

A materialized view (below, a "view") is a query whose rows are kept. A data product is queries given out for others to
read. After this, each takes any query that lite can run over the tables it loads:

```
Ingest desk::Views
[
  // over classes: what each trader holds
  HOLDINGS( |desk::Trade.all(%latest)->project(~[TRADER: x|$x.trader, DESK: x|$x.book.desk, QTY: x|$x.qty])
              ->groupBy(~[TRADER, DESK], ~[QTY: r|$r.QTY : y|$y->sum()])->withMapping(desk::Map) )
    pk=[ TRADER, DESK ] writeMode=BatchMilestoned;

  // a tree as it is: a row for each trade, all of it in one column, its key beside it
  TRADES( |desk::Trade.all(%latest)->graphFetch(#{desk::Trade {id, qty, instrument {symbol, sector}}}#)
             ->serialize(#{desk::Trade {id, qty, instrument {symbol, sector}}}#)->withMapping(desk::Map) )
    pk=[ id ] writeMode=BatchMilestoned;
]
```

| | A view, until now | A data product, until now | Built in |
|---|---|---|---|
| A query of classes, through their mapping | refused by name | taken, where its deployment also names each ingest behind the classes | step 1 |
| The record of an ingest's batches (`\|metadata`) | refused by name | taken | step 1 |
| A tree (`graphFetch`), or whole objects | refused by name | refused by name | step 2 |
| Computing again only what changed | only where its author writes `\|incoming`, over the rows added to one dataset | does not arise | step 3 |
| One value, or a list of values | refused by name | refused by name | step 4 |

Every way to refresh or to deploy does all of it: the command line, Python, a page's own code, DataCube's buttons and
lite's server run the same plan, on DuckDB, a browser's own too, on Postgres and on Snowflake. A deployed text holds
whatever SQL lite runs (`2026-12-23-access-points-as-views.md`, amended 2026-12-27).

## The invariant

**A materialized view and a data product read only tables that an ingest of the model makes,** however their function
comes to one: written (`#>{db.table}#`), in SQL, through a store's own view, a function, another access point, a class,
a link between classes, or a class made of a function's rows. Lite loaded such a table, so it knows which batches it
holds and what stood in it at each. Of any other it knows neither, and a view could not say what it was computed from.
`AGENTS.md` has it as invariant 9.

- **Where it is said.** Of a data product: when its deployment is checked, when it is read there and when it is
  deployed. Of a view: when it is read and when it is refreshed, so a wrong view stops its own refresh and no load. Each
  says "the table BOOK of desk::Store, which no ingest makes". Of a data product's function that lite cannot plan, a
  deployment's check says nothing of the tables behind its classes: its read and its deploy say why it cannot.
- **What it does not touch.** A query may read any table lite can reach. A data product asked on an ordinary runtime,
  with no deployment, is such a query.

## Step 1: over classes

A class is another way to write a query of tables: its mapping says which tables and joins stand behind it. Lite makes
those tables of a view's function as it does of a query, and then reads each one as a view reads any: as of the last
batch its ingest had landed when the refresh began.

| What the function asks | What the view keeps |
|---|---|
| `Trade.all(%latest)`, and what its links lead to | the rows current at that batch |
| `Trade.all(%2026-11-20)` | the rows known on that day, among the batches up to that one |
| `Trade.allVersions()`, or between two dates | those versions, among the batches up to that one, each ending as it did then |
| A class that says nothing of versions, or a plain `#I{...}#` | the rows current at that batch |
| `\|metadata` | the batches up to that one; of the view's own ingest, those before the one being landed |

- **Nothing new is written in the model.** The function names its mapping as a query on a deployment does, by
  `->withMapping(desk::Map)` or by `->from(desk::Map, desk::RT)`.
- **A deployment loads what stands behind a data product's classes,** so one that names only the data product is enough.
- **A view that comes round to itself,** through a class, a function or another view, is refused by name where its rows
  would be computed, with the way round: it could never have a first batch.
- **What is built.** No new mechanism. Holding a table to its batch moves from the function as written to the function
  once its classes are tables; a table's reference says "now", "as of a day" or "every version" where it had one flag
  for the second; and what a function reads is worked out once and kept.
- **Downside.** Asked as a query, a class with no dates over a table that keeps history gives every version of every
  row; in a view it gives the current ones. A plain `#I{...}#` has been read so in a view from the start, and its class
  now is.

## Step 2: a tree is a row for each object

- **The column.** Each object at the top of the tree is one row: one document, in a column named `result`, of type
  `Variant` (`JSON` on DuckDB, `JSONB` on Postgres, `VARIANT` on Snowflake). It is a document and not its text, so
  whoever reads it asks into it: `$r.result->get('qty')->to(@Integer)` in lite, `result->>'qty'` or `result:qty` in SQL.
  Whole objects, with no tree, are the same.
- **The key.** A view's `pk` names properties at the top of its tree. Each is a column of its own beside the document,
  which holds it too, and a refresh matches rows by it as by any view's key.
- **Lists keep one order.** A list inside a tree comes in the order the database found its rows: asked six times on
  DuckDB, one tree of four million rows came in six orders. A view that kept it so would close and add rows that had not
  changed. So a view's lists come in the order its query says, and then by each member's own text. A data product's are
  a query's.
- **What is built.** One typed node, "these objects, a row each", which stands where a view's or an access point's
  function is typed. Pure has no function for it: `serialize` makes one text of all the objects. The SQL for a row an
  object, with values of its row beside it, is there already.
- **Downsides.** A change anywhere in a tree makes a new version of the whole of it. A document is no key and no
  partition. Postgres and Snowflake give a document's members back in an order of their own.

## Step 3: a refresh computes what changed

A refresh writes only what differs, but to find it computes the whole query again. After this it computes the rows that
a change could have touched, for any view, with nothing written in the model:

1. **What changed** in each table the query reads, since the batches that the view's last record names, are the rows
   whose `LAKE_IN_ID` or `LAKE_OUT_ID` lies between.
2. **Which of the view's keys that touches** is asked by the view's own query, with one table narrowed to its changed
   rows: those added, among the other tables as they are now, and those closed, among the others as they were then.
3. **The query is computed for those keys alone.** What the view holds of such a key and the query no longer gives is
   closed, and what is new is added, as at any refresh.

So when an instrument moves to another sector, the sector it left and the one it joined are both computed again, and no
other. Tried in plain SQL on DuckDB, over 10 million trades with their instruments and exchange rates:

| What was loaded | The whole query | What changed alone |
|---|---|---|
| 100,000 trades | 1.31 s | 0.28 s |
| 5 instruments, in another sector | 1.32 s | 0.26 s |
| 1 exchange rate, which 498,722 trades use | 1.50 s | 0.75 s |

After 240 random loads of three tables, each of three views refreshed so held what a full refresh gave: 720 of 720. By
the changes of the first table alone, which is the simple way, 266 of 360 did not.

- **It is about speed, never about the answer.** Where one change can touch any row (a rank over all of them, the ten
  largest), where a view has no key, and for any form not yet shown to keep to its keys, the whole query is computed.
- **`|incoming` stays** its author's own word for what a batch adds, with upstream's meaning.
- Postgres and Snowflake are measured when it is built.

## Step 4: one value

A function that gives a value, or a list of values, is a relation of one column, `value`, with a row for each.

## What stays refused, each by name

| | A view | A data product |
|---|---|---|
| A table no ingest makes | refused: the invariant | refused: the invariant |
| The clock, a random value, who is asking | refused: its rows are computed once and kept | taken: each read computes them |
| Parameters | refused: it is one table | taken: it is a function |
| Columns that only the rows can name (a pivot that does not list its values) | refused: a table's columns are fixed | read through lite, not deployed: a database's view has fixed columns too. *Amended 2026-12-29:* an error at compile once a deployment deploys it (`2026-12-28-who-makes-and-who-loads.md`, point 3) |
| A function that says of its rows only `Relation<Any>` | refused until it says its columns | taken, and read whole |
| A column no dataset's table can keep so far: a time with its zone, a list, a map, a date at its own precision (`$x.businessDate` of a class asked on a day) | refused | as a query answers it |

**A total of floating-point numbers** is taken. Added in another order it can differ in its last digits, so a refresh
may close a row and add it again though nothing in it changed: four million numbers gave six different last digits in
six runs. A total of Decimals does not.

## What it will not do

- **Ask a class as of a batch.** `forVectorJSON` is asked of a relation. What a batch of a view over classes landed is
  worked out again by the refresh's own statement at the batches its record names; a query has no way to say that of a
  class.
- **Change what a query gives** of a class with no dates over a table that keeps history. Whether lite should refuse one
  is a question of its own, and with the user.
- **BigQuery and Databricks:** nothing.

## The rulings it rests on

- The user's words above. The first of them keeps what they had said of views on 2026-12-24 ("6 refuse", to "Views over
  tables lite did not load: refused in the first version unless you want them") and makes it the rule for both.
- The execution tenet: the planner writes every statement, and exec only sends it. The database finds what changed.
- The roads rule: nothing here is one road's.
- Lite follows Pure: a query answers in a view what it answers when it is asked, but for the versions above, since a
  view is of one batch.

## The proof

On DuckDB and Postgres with every pull request, on Snowflake before each lands.

- **The invariant:** ten ways to a table, each as a data product (checked, read, deployed) and as a view (read,
  refreshed), over a table no ingest makes and over one that an ingest does.
- **Classes:** twelve questions of a trading desk's classes (links three deep, totals, "exists", a class made of a
  view's rows), each kept as a view: after every load it holds the rows of SQL written by hand, and each earlier batch
  still reads as it was. 43 questions of classes with processing dates and 24 of classes with business dates, each kept
  as a view that holds what the question answers.
- **Trees:** the desk's trees kept as views and deployed as data products: after every load, the documents that the same
  question gives; and a load that changes nothing in them changes no row.
- **What changed alone:** random loads of several tables, views of every form, each held to a full refresh; and the
  times above on the three databases.

## Tier and landing

Tier 2. A pull request for each step, in this order, the first with this page. Each names it (`Design:`) and runs the
cloud tests on its last commit. No answer of a test moves but where it said "refused" of what is now taken. Register
rows amended by step 1: `access-points-as-views`, `materialized-view-refresh`, `ingest-function-dataset`,
`data-product-shape`, `deployment-element`; by the later steps the first four again, and `batch-milestoned-digest`.
