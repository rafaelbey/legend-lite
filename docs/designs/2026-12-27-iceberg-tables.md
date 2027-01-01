# The Lakehouse's tables as Iceberg tables, written by Snowflake or by DuckDB (2026-12-27)

**Signed off:** the user, 2026-12-27, for Snowflake (step 1 below, and what the points say of Snowflake): "Dude start the
iceberg this is insane, stop everything else that is not important and do iceberg what are we waiting for", asked to sign
off the Snowflake part with two downsides named: a text's length is no longer checked as a file loads, and a `Timestamp`
ends in April 2262. For DuckDB (steps 2 and 3): the user, 2026-12-28: "Merge and start building duckdb", asked after its
downsides were named.

Asked for by the user, 2026-12-26: "We should add writing iceberg tables in lakehouse through snowflake and duckdb"; and
2026-12-27: "Let's start with snow and duckdb first", "For snowflake iceberg I think there is a way to get nanos", "for
snowflake iceberg I think it's fine if everything is string - users can add dq rules if they want length checks?"

## The problem

- **A table that lite loads belongs to the database that loaded it.** Only Snowflake reads a Snowflake table, and while
  one program writes to a DuckDB file no other can open it. An Iceberg table is a set of open files in a company's
  storage, which Snowflake, DuckDB, Spark and others all read.
- **Legend's own Lakehouse keeps its tables so.** Its environments name an Iceberg catalog, and its loader writes
  `CREATE ICEBERG TABLE` on Snowflake.
- **Lite writes none.** DataCube can open somebody else's, by the address of its files. No load, view or data product
  knows one.
- **What a page's own DuckDB keeps is gone with the tab.** In storage it stays.

## What people do with it

Ingests, views and data products stay as they are written. The deployment says it, on Snowflake in one word:

```
Deployment trades::OnSnowflake
{
  deploys: [ trades::Trades, trades::Views, trades::Desk ];
  history: trades::Snow as Iceberg;
}
```

Iceberg needs a catalog: a small server that knows which files make up each table now. Snowflake has its own. DuckDB has
none, so there the deployment names one, and the namespace in it (its word for a schema) where the tables stand. A
`warehouse` is Iceberg's word for one of the catalogs that such a server keeps:

```
Deployment trades::OnDuckDB
{
  deploys: [ trades::Trades, trades::Views, trades::Desk ];
  history: trades::Duck as Iceberg(catalog=trades::Lake, namespace='desk');
}

RelationalDatabaseConnection trades::Lake
{
  store: trades::Store;
  type: Iceberg;
  specification: Iceberg { uri: 'https://catalog.example.com/api/catalog'; warehouse: 'desk'; };
  auth: UserNamePassword { userNameVaultReference: 'LAKE_ID'; passwordVaultReference: 'LAKE_SECRET'; };
}
```

DuckDB reads what Snowflake wrote where Snowflake is named as the catalog, with the connection that is there already:
`history: trades::Duck as Iceberg(catalog=trades::Snow, namespace='DESK');`. `load`, `refresh`, `deploy` and every query
are called as today.

## The rulings it rests on

- The user's words above; and 2026-12-26: "We should refuse matview and data product on anything we don't own/load
  ourselves that should stay an invariant". So this is about tables that lite writes. One that another program wrote is
  no dataset.
- `2026-12-22-lakehouse-end-to-end.md`: the deployment says where an ingest lands, a load lands whole or not at all, and
  batches are numbered, and take turns, by ingest.
- 2026-12-27, of who loads what: "We shouldn't load into same table using different engine but different tables should be
  able to have different engines"; and of a load by DuckDB: "you have to make sure duckdb ingests an ingest and all the
  tables including metadata and lock in single transaction".
- The roads rule. And goal G4: a plan is SQL and data only, so no plan holds a secret.

## The approach

1. **The same tables and the same SQL.** Every dataset, every materialized view and lite's record of batches is made as
   an Iceberg table, with the columns it has today. How rows are compared, closed and added stays. Only the dialect
   knows how such a table is made. A dataset group's schema is a namespace of its own. Another database, and a live
   target, refuse `as Iceberg` by name.
2. **On Snowflake** they are of Iceberg's format version 3, in Snowflake's own catalog. Lite names no storage: Snowflake
   takes what the schema, the database or the account says, else its own, which needs no administrator (on AWS and
   Azure). A company that wants the files in its own bucket says so once, on the database. The lock and the private
   tables a load passes through stay ordinary ones. Snowflake joins small files and removes old ones itself.
3. **With DuckDB** they are of format version 2. DuckDB joins the small files of that version only, and was a little
   faster with it. **A load changes all its tables, its record and its lock in one commit,** so DuckDB loads only where
   the catalog takes several tables at once. What decides is what the catalog does, not whose it is. Apache Polaris does;
   no other was tried. Snowflake's own does not for a program from outside, so a load by DuckDB into it is refused by
   name: DuckDB reads there, and deploys data products over what it reads. **So one engine loads a table:** Snowflake
   those in its own catalog, DuckDB those in the other. Different ingests of a project may each have their own.
4. **Two loads at once, with DuckDB.** Nobody waits. The later commit is refused whole and lite runs that load again,
   six times at most, as it does for a clashed write today (`docs/TENET_CHARTER.md` A3 (d), which gains Iceberg's words
   for the refusal). For that each ingest has a lock and a record of its own beside its tables. With one record for all,
   two different ingests refused each other. Two first loads at once work too: the later one's batch is the second.
5. **A question over several tables asks for the last batches first, with DuckDB.** DuckDB looks each Iceberg table up
   as it comes to it, so a load that lands meanwhile can show one table before it and the next one after. Naming the
   batch inside the same statement made that rarer, not impossible. So each ingest that a question reads is asked for
   its last batch in a statement of its own, a view's ingest before those the view is worked out from, and the question
   reads every table as of those batches, as a view reads its tables today. The plan's format gains statements that go
   before the query's own. Their answers stay in the database, as variables of the connection, and a runner sends them
   and reads nothing. One table is always whole, however often a question reads it. Snowflake needs none of this.
6. **What a column holds.** A value that does not fit refuses the file, as today, and is never cut.
   - A text on Snowflake has no length, and lite checks none, in any way of loading. A data quality rule can
     (`rowsWithColumnLongerThan`). It says so after the rows have landed, where an ordinary Snowflake table refuses the
     file. With DuckDB lite checks the length itself, as in its own file today.
   - A `Timestamp` on Snowflake keeps nanoseconds, from 1677 to April 2262, which is all that Iceberg's nanoseconds
     reach. So does a view's column that may hold a `Timestamp`'s time: "the next `SEEN`, else 9999-12-31" is refused as
     the view is refreshed, by a message that says the years. Read from a `DateTime` it is kept.
   - A `DateTime` on Snowflake keeps microseconds and any year, so 9999-12-31 can still mean "no end". Lite's own start
     and end dates are kept so, and a business date with more than six digits is refused by name. With DuckDB both kinds
     keep microseconds, as in its own file today.
   - A `Variant` is a document on Snowflake, and JSON text with DuckDB, as in its own file. A `SmallInt` or a `TinyInt`
     is stored as a whole number of 32 bits, the smallest there is.
7. **Small files, with DuckDB.** Every load adds a few. After a load, lite has DuckDB join a table's small files once
   twenty have gathered. The plan's format gains these too: statements after a load, which has landed whatever becomes
   of them. Asking where there is nothing to join took 8 to 28 ms. Where a load and a joining meet, the later one is
   refused (tried both ways): the load is run again, the joining left for the next time. If the joining fails for any
   other reason, the load's answer says so.
8. **Signing in.** The model names the environment variables that hold the id and the secret, as for Postgres and
   Snowflake. Whoever opens the connection hands them to DuckDB. A page is handed a token instead, as for Snowflake. The
   plan holds the catalog's address, the variables' names, and the statements that sign a session in, by an id and a
   secret or by a token, with a `?` for each value. Snowflake's catalog takes no key like ours, so lite asks
   Snowflake for a token first, good for an hour, with one more call. The catalog hands DuckDB a short-lived key to the
   files. In DuckDB the catalog is called by its warehouse and its address, `desk at catalog.example.com`, whatever a
   model calls its connection.
9. **Data products** on Snowflake are the views and functions they are today. With DuckDB they stand in DuckDB's own
   file and read the Iceberg tables. One that reads several tables looks the last batches up itself, in the same
   statement, since nothing in its text may lean on what a session has set. So plain SQL on it can still catch the
   moment of a load. (A server whose one DuckDB many people share asks for the batches first, for every reader:
   `2026-12-26-one-duckdb-many-people.md`.)
10. **A changed key is refused.** Snowflake keeps an Iceberg table's key and says it where it describes the table (tried
    2026-12-27), so a load reads it there, as it does the columns. With DuckDB an Iceberg table keeps none, so lite keeps
    it in its record and refuses a changed one from there.

## Tried, 2026-12-26 and 27

| | Snowflake: its own table | Iceberg | DuckDB: its own file | Iceberg, local disk | Iceberg, S3 |
|---|---|---|---|---|---|
| A load that changes a tenth of the rows | 8.0 s | 8.3 s | 0.15 to 0.18 s | 0.40 to 0.47 s | 1.1 to 1.3 s |
| The latest rows, summed by desk | 213 ms | 211 ms | 6 to 7 ms | 41 to 47 ms | 259 to 278 ms |
| One key | 132 ms | 176 ms | 5 to 8 ms | 46 to 60 ms | 58 to 72 ms |
| As of the first load | 198 ms | 153 ms | 4 to 5 ms | 30 to 38 ms | 90 to 125 ms |

Snowflake: 10 million rows, a Small warehouse that others use too, the middle of five rounds. One read took from 114 to
747 ms, so small differences there say nothing. DuckDB 2.0.1: a million rows, four processors, five rounds; one slower
load is left out in its own file (0.47 s) and on S3 (2.1 s). On S3 DuckDB used a key of our own, as a catalog that hands
out keys needs a role in AWS that we may not make. Handed-out keys were tried with Snowflake's catalog.

| Tried | Got |
|---|---|
| Lite's own loading tests, made to write Iceberg tables, on Snowflake | 192 of 202 pass. Of the ten, five failed because the trial kept microseconds only, two because a text that is too long now lands, one for want of the right to make Iceberg tables, two in the tests' own SQL |
| The same with DuckDB and Polaris, then still in format version 3 | 133 of 143 pass on the local disk and 86 of 90 on S3, and no answer was wrong. The others: a refused first load leaves its empty tables, a changed key goes unseen (point 10), a test's own order, the trial's own set-up |
| Two tables changed by one load and asked for together meanwhile, with DuckDB | one a batch behind the other in 16 of 4,608 questions; in 8 of 5,162 with the batch named in the same statement; in 0 of 5,440 with it asked first, which took 10 to 12 ms with the files on S3. One table asked for two or three times in a question: 0 of 1,484 |
| The same on Snowflake; and on its tables by DuckDB | 0 of 2,020; and 1 of 238, with the batch asked first 0 of 238 |
| A view and what it is worked out from, in one question while both keep landing, the catalog 30 and 60 ms away | the view ahead of its source in 16 of 558 questions with the source's batch asked first, in 0 of 557 with the view's |
| Two loads of one ingest at once, with DuckDB | the second refused whole. With no lock, two that only add rows both landed, as the same batch. Two first loads at once, which make the lock and the record too: batches 1 and 2, and one row in the lock, 20 times of 20 |
| 600 small loads into one table, with DuckDB | 133 ms a load at first, 431 ms at the end. With the small files joined every twenty loads, 162 and 235 ms, and 32 to 41 ms a load for the joining |
| The browser's own DuckDB, in a real page, on S3 | loads land whole, the second of two at once is refused, answers are right. A small load took 1.7 s to commit |
| A lock, a table and the record in one commit, by DuckDB into Snowflake's own catalog | refused, 403, and nothing lands. Snowflake's page on programs from outside says of tables that another catalog manages: "commitTransaction (multi-table commit) isn't supported" |
| The same load as a commit for each table, the record last | not good enough. Killed at four moments, the next load put it right each time. But Snowflake showed the record before a table's new rows in 12 of 727 questions, and a table's UPDATE and INSERT, one transaction in DuckDB, as two steps about a second apart. Written as one MERGE it was seen whole. DuckDB's own readers were right in 571 of 571 |
| DuckDB on Snowflake's tables, signed in with our usual key | right, nanoseconds and documents too; 1.7 to 4.4 s a question after the first, through this machine's proxy |

## On each road

| Road | On Snowflake | With DuckDB |
|---|---|---|
| The command line; Python by itself | all of it | all of it |
| A page by itself | all of it, by Snowflake's SQL API as today | all of it, where the catalog and the storage let the page's address in (CORS). Snowflake's catalog lets none in, so a page asks Snowflake itself for those |
| Lite's server | all of it, as the person who asks | with the shared DuckDB, `2026-12-26-one-duckdb-many-people.md`; until then refused by name |

## Three catalogs, and none above them

The user, 2026-12-28: "The key thing to check is if we can do catalog federation across our hosted catalog and snowflake
catalog, then also see if we can add UC catalog to for Databricks - and do we need a catalog of catalogs or just these
three talking to each other". *Ours* here is a Polaris that a company runs for what DuckDB loads. UC is Databricks' Unity
Catalog.

**No catalog of catalogs.** Each table stands in one catalog, the one of the engine that loads it. An engine that reads
several goes to each. The model's deployments already say which ingest stands where, so lite needs no other list.

| Who reads | Ours | Snowflake's | Databricks' |
|---|---|---|---|
| DuckDB | yes, tried | yes, tried: joined to ours in one question, 1.9 s at first, then 0.5 and 0.2 s | it signs in; rows not shown, since the test workspace can make no such table |
| Snowflake | by its page, writes too; not tried | its own | by its page, writes too; not tried |
| Databricks | no way in its pages | by its page, read only, where the files are in a bucket it is let into; not tried | its own |

- **A catalog in front of the others was tried, and does not carry the rows.** Our Polaris signed in to Snowflake's and
  Databricks' and listed both. It opened a Snowflake table's description, but not its files: Snowflake hands out keys to
  those, and Polaris does not pass them on. It could hand out keys of its own where the files are in a bucket of ours.
- **Databricks' catalog names no commit of several tables** among its calls, so DuckDB does not load there either. By its
  page Databricks itself changes several of its tables in one transaction, as Snowflake does.
- **Who sets it up:** Snowflake and Databricks each want an administrator to name the other catalog once, and Snowflake
  has to reach ours over the internet.
- **One bucket of the company's own for all the files** is what lets everybody in, so that is what the guide will say.

Databricks loading into its own catalog is a step of its own, not signed off.

## The downsides

- **DuckDB needs a catalog server that somebody runs.** Snowflake does not. Snowflake hosts Polaris too, as Open Catalog,
  but takes no new customers for it (its page, read 2026-12-27); we have not tried it.
- **DuckDB is slower on Iceberg than on its own file** (the table above). Nothing above 1.5 million rows was tried.
- **With DuckDB nothing removes old files.** Storage grows, and loads slow down a little, until another program that
  writes Iceberg clears them.
- **Whoever may read the files reads every row.** Rights by row need Snowflake, or lite's server in between.
- **On Snowflake a text's length is no longer checked, and nanoseconds end in 2262** (point 6). A `DateTime` or a
  business date with more than six digits is refused there, though Snowflake's ordinary tables take nine.
- **Format version 3, which Snowflake writes, is newer:** a program that knows only version 2 cannot read those tables.
- **Two ingests that land one right after the other** can be seen by a question that starts at that moment, with DuckDB,
  with the second's rows and not the first's. In its own file that cannot be. A view is not seen ahead of its source,
  unless two ingests' views read each other.
- **A deployed view over several tables, read with plain SQL on DuckDB,** can show one table a batch behind the other at
  the moment a load lands. Lite's own questions cannot. And another program that opens the DuckDB file has to attach the
  catalog, by the name of point 8, before such a view works.
- **A deploy that is refused can leave new empty tables behind,** as on Snowflake: the catalog makes each by itself.
- **On Snowflake** whoever makes the tables needs the right to make Iceberg tables in the schema. Writing the record as
  one costs about 0.3 s a load. By its pages Snowflake bills other programs' calls to its catalog.
- **More to install:** about 86 MB of DuckDB's own add-ons beside the command, which Python has already, and about 6 MB
  for a page, loaded only when asked for.

## What it will not do

- Postgres. It comes after these two, on the user's word.
- Set up Snowflake to read what DuckDB wrote. It needs two objects that only an account's administrator makes. The guide
  says which.
- Turn a table that is loaded already into an Iceberg one. A deployment that asks for it is refused by name.
- Views or data products over Iceberg tables that another program wrote.
- Lite's warehouse, BigQuery, Databricks.

## The proof

- Lite's own loading tests run a second time on Iceberg tables: loads, snapshots, incremental loads, business dates,
  views, barriers and the desk of five tables. On Snowflake in a cloud job; with DuckDB on every pull request, against
  Apache Polaris (Apache-2.0, fetched for the tests alone, nothing of it shipped): about 11 minutes of test time here,
  split over the jobs there are.
- Readers beside loads, over one ingest and over a view and its source; two loads at once, the first ones too, each with
  a batch of its own; a hundred loads in a row that leave each table with few files; and a joining that may not run,
  told in the load's answer.
- Every type both ways: a nanosecond time, one as a business date (refused), 9999-12-31, a text of any length, a
  document, a decimal of 38 digits; and a nanosecond time read by DuckDB, whose own functions round 23:59:59.999999999
  up to the next day.
- A real page on a catalog that lets it in; DuckDB on the real Snowflake's tables.
- A plan with a secret in it fails a test.

## Tier and landing

Tier 2, three steps, each useful alone and with `run-cloud` where it touches Snowflake:

1. Snowflake writes and reads them.
2. DuckDB with a catalog: the command line and Python, then a page.
3. DuckDB reads what Snowflake wrote.

New, each where nothing there can do it: the words `as Iceberg` on a deployment; the connection type `Iceberg`, since no
other says a catalog's address (lite's own, as `Kafka` and `Files` are); and in the plan's format, whose version goes
up, the statements before a query, since a session's own run only once as it opens, and those after a load, since a
load's own steps fail it. The register gets one row for the connection type, and `history-target`, `deployment-element`
and `ingest-column-types` are amended. No answer of a test on main moves.

Read: Snowflake on [its own storage](https://docs.snowflake.com/en/user-guide/tables-iceberg-internal-storage), [format
version 3](https://docs.snowflake.com/en/user-guide/tables-iceberg-v3-specification-support) and [programs from
outside](https://docs.snowflake.com/en/user-guide/tables-iceberg-access-using-external-query-engine-snowflake-horizon);
DuckDB on [writing](https://duckdb.org/docs/2.0/core_extensions/iceberg/writing_to_iceberg.html) and [joining
files](https://duckdb.org/docs/2.0/core_extensions/iceberg/iceberg_functions.html).
