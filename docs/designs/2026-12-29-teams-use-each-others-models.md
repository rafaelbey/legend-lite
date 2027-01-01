# Teams use each other's data through data spaces

**Signed off:** the user, 2026-12-29: "Yes let's go", asked "Do you approve the design with these changes, and may I push a
second branch for part 2?" after "Is the data space design right?  Do you like it?".

Before it, the user, the same day: "we want model joins with data spaces so no team depends on other teams
internal/implementation/mappings so we should focus on that maybe on top of data products?" and "I thought we always want
consumers to consume through models". On the first draft, the same day: "Yes for 1, I think we already do this for datacube
trading demo / For 2 it should be a data products execution context in data space right? We use this already in data cube for
the trading demo? / For 3 can they get to the data product thru the data space at least? Maybe with #SQL?" Choices 2 and 3 below
are now as those words have them.

It stands on `2026-12-29-data-products-are-the-public-interface.md`.

## The rule

**The data product is what a team is given access to. The data space is the one door to it.** Through that door RISK uses the
desk's classes, joined to its own by a model join, or the product's tables, in SQL or as `#P{}`. It never names a mapping, an
ingest or a view of the desk's.

## Step by step

1. **The desk publishes its data space.** Lite follows it down to the desk's products and writes one public file: the classes, how
   they are filled from the products, and each product's columns. If it reaches an ingest or a view on the way, it refuses and
   says to put that in the product.
2. **RISK depends on that file.** It writes its own classes, its join, its views and its product. Everything runs on RISK's own
   deployment and reads the desk's product as the desk deployed it.
3. **FINANCE does the same with RISK,** and needs nothing from the desk unless it uses the desk's classes itself.

```
DataSpace desk::Positions
{ executionContexts: [ { name: 'model'; mappingProvider: desk::Book.model; } ]; defaultExecutionContext: 'model'; }

Association risk::Position_Limit { position: desk::Position[0..1]; limit: risk::Limit[0..1]; }
Mapping risk::Composed (
  include dataspace desk::Positions
  include mapping risk::LimitMap
  risk::Position_Limit: ModelJoin { {position: desk::Position[1], limit: risk::Limit[1] | $position.symbol == $limit.symbol} }
)
|desk::Position.all()->project(~[symbol: p|$p.symbol])->from(desk::Positions)      new: ask through the data space
|#SQL{ select symbol, qty from p('desk::Book.positions') }#                        new: the product's table, in SQL
```

The data space and its include are how the trading demo is written today: each area's data space names its data product and no place to run,
and the desk includes the areas' data spaces, never their mappings (`datacube/demo/deephaven/market/market.pure`). What the demo
does not have is separate projects: every area's mappings and ingests are in its one project.

## Choices

| Question | Choice | Downside, or why not the other |
|---|---|---|
| Where the public file lives | With the desk's released version, in the depot, or in git where there is none. The database keeps what only it knows: which columns are deployed, when they were refreshed, what they read. | The file and the database can disagree: a column not deployed yet is refused in plain words. |
| Who decides what is public | The desk, by what its data space lists. Lite works out the rest. | The file holds the desk's mapping, since the compiler needs it: RISK can read it, and is refused when it names it. **RISK uses the mapping of the version it took:** a mistake the desk mends in its mapping reaches RISK with the next version and RISK's next deploy; one mended in the product reaches everybody at once. So logic belongs in the product, and the mapping only names columns. |
| What a data space's context names | The data product (`mappingProvider`), as the trading demo's do. No deployment, and no runtime needed. | DataCube must learn to open one: today it says "it names no runtime". |
| Who has to write something | Whoever only asks writes nothing: the public file says which databases the desk's product is deployed in, without a password, and they sign in as themselves. Whoever builds a view or a product runs it on their own deployment. | The file says where the desk's product is. Where it is in more than one place, as test and production, the asker picks. |
| What DuckDB reads | The product as it is deployed, as Postgres and Snowflake do: one behaviour on all three. Today it works a product out from the tables behind it, and so refuses a class with dates over a product that is itself written over a class with dates, which this design makes common. | On DuckDB too, a product must be deployed before it is read, and a change to it is seen after the next deploy. |
| A team with a product and no classes | One command writes the first class, mapping and data space from the product's columns, for the team to edit. It comes with publishing, so that nobody is held up by a product without a data space. | A class made from columns is only a start. |
| The product's tables, without classes | Through the data space too, for questions and for what a team deploys: `#SQL{ ... p('desk::Book.positions') }#`, legend-studio's own spelling, or `#P{desk::Book.positions}#`. A product that no data space publishes cannot be built on. | Two ways to build on a product. The names of its columns become a promise as its classes are; a deploy already refuses a change that breaks them once "a data product only grows" has landed. |

## The graph

Each deploy records which products it reads, beside the team's own product, from the first deploy.

- **"Am I behind?"** needs only the products that RISK reads directly, so no central service.
- **Circles.** A team may read the records of the products it was given, and no further. So a record names everything behind
  its product, not only what it reads itself, and each refresh writes it again. A deploy that finds itself in such a record is
  refused. A longer circle made within one day can slip through, and is told at the next refresh.
- **"Who uses my product?"** needs an account that may read every team's record: RISK cannot write into the desk's area.
- The drawn picture comes later.

### As built (step 2, 2026-12-29)

A deploy makes a view beside each access point, `positions_refreshed` beside `positions`. A team that gives an access point to
one that builds on it gives this with it; a deploy gives no right by itself. A row for the access point, then one for each
other team's access point behind it:

| Column | Of the access point itself | Of one behind it |
|---|---|---|
| `access_point` | its path | that one's path |
| `direct` | empty | whether it is read by the access point itself, or by a view of its team's |
| `number` | the sum of the last batch that changed a row of each dataset it reads and of the number of each other team's access point | the one it is of; empty where that is not known, or no refresh has read it yet |
| `digest` | of its logic, with that of theirs | the one it is of |
| `refreshed_at` | its last batch | when a view read it; empty where it is read as it is asked |

`<product>.refreshed` and `<product>.refreshed_from` say the same of the whole product, for people; no other team's plan reads
them. The first build had those two alone. Two teams that read each other, with no circle between their access points, then had
two views that read each other, which every database refuses: tests/graphs.py found it.

- **Behind** is a number or a digest that differs, not one that is lower: a change of the desk's logic that loads nothing
  counts too. A batch that changed no row does not: the views of one ingest land together, so two teams whose views read each
  other's would each have been behind for ever. A view that says `OverwriteOnSnapshot` compares nothing, so each of its
  batches counts: where one of two such views overwrites, both land again at every refresh, with the same rows.
- **A refresh reads the state in the statement that reads the rows**, and each view's statement asks again for what the views
  before it read, so that the whole refresh is of one state of the others. Where one has moved nothing lands, and the
  refresh runs again by itself, a few times; so does a command that Postgres takes back for a deadlock.
  What moved it can be this refresh, where the desk has deployed since that it reads a view of RISK's and RISK's model does not
  say so. The views that read no other team land first, so that such a model mostly goes on working; where one cannot, the
  refusal says what the desk's product stands on, and that a newer model is needed.
- **What the state views cost** grows as the products' own do: each names another team's once, whatever it says of it.
- **What a kept view stands on further back is named without a number**: only its state now is known, not the one RISK read.
- **A circle** is refused by the deploy that would close it, by what the other products say they stand on, from their deploy on
  and before any refresh: no model has to have it whole. A refresh asks the same, of a text that is not deployed. On Postgres
  deploys wait for one another, and a DuckDB file is one writer's at a time. On Snowflake two at one moment can still close
  one between them; it then refuses to read the state views of either.
- **What is not there, or may not be read, is refused by the deploy and by the refresh** before anything is made: each access
  point with the columns that are read, then its state. A column that the desk has not deployed is refused so too.
- **Refused of a kept view:** another team's access point that asks for the time, for its reader or for a random value.
- `refreshed`, `refreshed_from` and `refreshes` are names no access point may have. Nor is `x_refreshed`
  beside an access point `x`. Where that name is longer than the database keeps, the deploy says that nobody can build on `x`.

## What is refused, each naming the way through

| Refused | The way it names |
|---|---|
| Including or naming another team's mapping | its data space |
| Reading another team's ingest, view or table | its product |
| Building on another team's runtime, connection or deployment | your own deployment |
| Another team's product in your `deploys` | leave it out |
| A view or a product built on another team's product that no data space publishes | ask its owner for a data space |

Whose an element is, is told by where its text came from, never by its package.

## What this changes in signed pages

- `2026-12-29-data-products-are-the-public-interface.md`: "the product's public description" is no longer left for later; it is
  this public file.
- `2026-12-22-lakehouse-end-to-end.md`: the SQL form `p('...')` is no longer left out.

## What was run (Postgres 16 where nothing else is said, an account for each team, #750's code)

| What | Result |
|---|---|
| RISK holds the desk's public text alone and joins its class to the desk's | right, on a deployment that names both teams |
| The same on Snowflake, whoever asks holding a role that was given RISK's tables and the desk's product alone | right, on a deployment written for reading that names both teams |
| FINANCE, with rights on the two products alone, joins the desk's and RISK's classes from their public texts | right |
| The desk remaps behind its class | right, nothing changes at RISK |
| A view and a product over two teams' classes, deployed, refreshed and read | right, by an administrator on one deployment that holds everything |
| The join on RISK's own deployment; kept as RISK's view | refused: to build |
| A class with dates over a product written over a class with dates | right on Postgres, with #752's code; refused on DuckDB: to fix. *Corrected 2026-12-29: #750's and #753's code refuse it on Postgres too. Since then: another team's is answered at `%latest` on all three; one's own on DuckDB is still refused, since dated classes there stay on the tables until past dates come.* |
| 1,000,000 trades of the desk's joined to RISK's limits by both teams' classes, one symbol asked for (DuckDB) | the rows of the same SQL written by hand; 73 ms against 12 ms, most of it lite's planning |
| The same with 300,000 trades (Postgres, reading the deployed products) | the same rows; 56 ms against 35 ms |
| RISK names the desk's mapping | accepted: to refuse |
| A data space that names the product and no runtime | checks; its class is asked by naming the mapping, not yet by naming the data space |
| `#SQL{}#` over the product, a class or a data space | refused: lite's SQL reads only `tb('database.table')` today |

The public texts were written by hand, with a stand-in for the product's columns. Not tried: a view or a product built so on
Snowflake, DataCube, Query.

## Order, each on DuckDB, Postgres and Snowflake

1. Another team's product read on my own deployment; every product read as deployed on DuckDB too. Shown on Snowflake with two
   accounts before anything else is built on it.
2. The same inside a view's refresh and a deploy; each deploy's record of what it reads; circles refused.
3. A product's columns without its logic; publishing a data space, and the first one written from a product's columns; the
   refusals above.
4. Asking through a data space with nothing written, in DataCube too; `p('...')` in SQL.
5. The depot gives a dependency the public file rather than the whole project.

**The biggest limit:** both teams' data is in one database. A desk on Snowflake and a team on Postgres cannot join yet.

**Left out:** the picture of the graph, two versions of one public file side by side, and asking
for access.
