# A data product is the only thing one team uses of another's

**Signed off:** the user, 2026-12-29, on the design and the answers that move: "Okay merge 750 but why didn't we fix past date and
business dates while we have been waiting?"

The user, 2026-12-29: "Teams should not be able to see/use other people's ingest specs, only data products that's an
invariant - data product is the public API. Its a graph/DAG so data products need to know when their inputs are refreshed so
others that depend on it can also be - that's part of availability/barriers I think right?" And the same day: "Didn't we
already at we wanted a current view and an asof function?" (2026-12-28: "should we create two versions bysince they are free?
One that ALWAYS filters everything for 9999999 and one that is fully reproducable on all?")

Its first step has a page of its own, `2026-12-29-lite-reads-a-product-as-it-is-deployed.md`. This one adds to steps 3 and 4 of
`2026-12-24-materialized-views-and-availability.md`.

## The rules

1. **The wall is the deployment.** Its ingests, its materialized views and their record of batches are its own. Anything outside
   it uses its data products and nothing else. Another deployment's ingest or view is a compile error by name, in a query, a
   view, a data product or a barrier; so is listing it in one's own deployment on the same database.
2. **Rights on the product are enough.** On Postgres and Snowflake a product is read as it is deployed: its view or its
   function. A team with nothing else can query it, and build a materialized view or a product on it.
3. **A deploy makes two of each access point, from its one query:** as it is now (`sectors`, a view), and as it stood at a time
   (`sectors_as_of(time)`, a function; `held_as_of(symbol, time)` for one with parameters). The time becomes each ingest's last
   batch recorded by then, as for a class asked with a processing date (`2026-12-26-bitemporal-milestoning.md`, choice 5): so
   the caller gives one time, and names no ingest. Lite reads the second where a class with dates, or a query, asks a product
   for a past time. The two are given to people separately, since the second also shows what was corrected since.
4. **Each access point says when it was refreshed:** a number that only goes up, the time, and the business date where its
   feeds give one. It is worked out from the record of batches lite keeps already, in a view of the product's own schema which
   whoever may read the product may read. It names no ingest. Nothing new is written by a load.
5. **It counts once the views under it have caught up:** those that follow a load by themselves (`autoTrigger=true`). One that
   is refreshed by hand holds nothing up.
6. **A dependent treats an access point as an ingest.** A refresh is behind when one it reads has a higher number; its record
   says the number it read; `latest` in a barrier has a row for each. So its own products move in turn, and the graph goes on.

## Left for later, on purpose

- **A condition of the owner's on a product.** The barrier on the view under it does that today. Where a product has no view
  under it, upstream has an element for this, `Availability`: that is what to build then, no field of our own.
- **The product's public description,** so that a dependent compiles without the owner's model. Until then it can see the
  ingests, though it can use none.
  *Amended 2026-12-29:* no longer left for later: it is the public file of a data space
  (`2026-12-29-teams-use-each-others-models.md`).

## Downsides

- A load does not start another team's refresh: lite runs nothing in the background. Their scheduler does, and it does nothing
  where no number is higher.
- Two access points can be at different moments. Who joins them reads both at one time, or says so in a barrier.
- Twice as many views and functions to give rights on.
- One that asks for today's date, who is reading, or a live table has no second form: a deploy says which.
- A time that has only just passed can still change, since a load is seen a moment after the time it records. And the second
  form fixes the data, not the logic: a changed query answers for old times too.
- A query of another deployment's ingest works today, and will not.
- On Postgres and Snowflake lite reads a product as its last deploy made it, so:
  - it must be deployed first, and an edit is seen after the next deploy;
  - until its second form is built, a class with a processing date that reads a product is answered for now alone, and only where
    the product's function reads every dataset through `latest()`: a past date, answered before, is refused, and so is any
    date over a product that keeps older rows;
  - a class with a business date that reads a product is refused at every date, now too: rule 3 gives a time alone, so what the
    second form takes for a business date is still to be said here;
  - one that cannot be saved as a view or a function, that sorts by a column it does not show, or that sorts
    before its rows are made distinct or grouped, cannot be deployed or read;
  - on Postgres one with a parameter is slower where the query filters its answer;
  - an error raised inside it keeps its words and loses its kind, and a Decimal from a function that takes one can have more
    digits. The step's own page has these in full.
- DuckDB on an Iceberg catalog cannot share a product yet: its views are in the deployer's own file.

## Order and proof

(1) A person with the product alone reads it by Python, the server and DataCube. (2) The two of each access point. (3) The
wall, and views and products over another team's product. (4) When it was refreshed. Each on Postgres with every pull
request, by teams with accounts of their own: the second builds on the first's product with nothing else, a third reads
that, and every number is worked out apart from lite. On Snowflake with our one user, so rights are not proven there.

## Tried, 2026-12-29

On Postgres 16, with lite as it is on `main` today: an access point written by hand with a time as its parameter, over a class
with dates, was deployed as a function. An account given the product alone called it: as of after the first day's loads, after
the second day's, before any, and far ahead, all four as worked out apart from lite; far ahead equals the view; the tables and
the record of batches stayed refused. Not tried: Snowflake, a second form that lite makes by itself, business dates.
