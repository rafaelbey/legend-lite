# Phase 6: the Lakehouse end to end, reads first, then history (2026-12-22)

**Signed off:** the user, 2026-12-22: "Yes", asked "Do you sign the phase 6 page with all five as recommended, so I can
merge it after its one review and start step 1?"

This page sets the order of the whole phase and details its first two steps. Each later step gets a page of its own
when it is reached. It replaces the draft of 2026-12-20, which held only `#I{}`, `#P{}` and materialized views.

## The problem

The user, 2026-12-22: phase 6 is "getting all the Lakehouse constructs working end to end on most of the databases we
support". What `main` does today (read at `f1aae6aab1`; the partition row was also run):

| Construct | Today |
|---|---|
| Reading `#I{ingest.dataset}#` and `#P{product.accessPoint}#` | not read; `#P{}` is a parked draft (#397) |
| Append only | lands in live tables, a browser's and Deephaven's |
| Snapshot | the new rows replace the old ones, and no history is kept |
| Incremental by key | the new row replaces the old one, and no history is kept |
| Partitions (`ingestPartitionColumns`) | accepted, then ignored: a snapshot holding only Tuesday removed Monday's rows |
| Loading a batch into any other database | nothing does it; a deployment's `history` target is refused by name |
| Signing in to a database | lite's own runner refuses a connection that names a password, and does not open Snowflake, BigQuery or Databricks at all; CI hands it a connection opened elsewhere |
| Materialized views; access points as views | refused by name; not built |
| Barriers and availability | not read |
| Data quality rules | read and kept, never run |

## The rulings it rests on

- **The scope and the order:** the user, 2026-12-22. The scope is their list: write modes, matviews, access points as
  views or functions, barriers, data quality, `#I` and `#P`; "I think we start with #I and #P". The order below: "Yes
  seems like good plan".
- **How data lands:** `docs/DEPLOYMENT_DESIGN_2026_11_14.md`, agreed 2026-11-15 (§5: a version closes at the batch
  before; §8: a deployment's `live` and `history` targets). Answers 1 and 2 below change it.
- **`#P{}`:** `docs/designs/2026-12-18-querying-data-products.md`, signed 2026-12-19.
- **Files:** a database reads a file with its own reader, never through Java (the user, 2026-11-09).
- **Signing lite's server in to a database** is a design of its own, "next" (the user, 2026-12-15): it cannot be parted
  from who is calling the server.
- **Materialized views:** the user's answers of 2026-12-20, which stand for step 4: the author picks a view or an access
  point; Deephaven's loader makes each view at every start; a browser's live tables recompute a view after each
  batch that changes what it reads.
- **The reference is legend-engine's open-source loader,** its persistence component (Apache-2.0, read at the pin). The
  Lakehouse is closed, but its batch record, as legend-studio reads it (`#I{…|metadata}#`), has exactly the nine
  columns of this loader's, so the Lakehouse very likely runs it.

## The order

1. **Reads:** `#I{}` with `latest()`, and `#P{}` with parameters.
2. **History on DuckDB and Postgres:** append only, snapshots, incremental and partitions, with a load command, safe
   re-runs and reads of the past.
3. **Access points as views,** or as functions where they take parameters.
4. **Materialized views.**
5. **Snowflake, BigQuery and Databricks:** steps 3 and 4 there. It needs lite's server to sign in to a database first:
   the design named above, which nobody has started and which can be built beside steps 2 to 4. Step 2's loads need no
   server, so they do not wait for it: one database a pull request. (Amended 2026-12-23; this had step 2 wait with the
   others. The user: "We need to also run these on the cloud databases", "Append and snapshot too, everything we built
   needs to run on those".)
   (Amended 2026-12-25: nothing more is built for BigQuery; its loads, which had landed, stay as they are. The user:
   "Stop doing anything on bigquery, who asked you to even do that?  Waste of time and energy and focus".)
   (Amended 2026-12-25: `load` on Databricks is built, for lite's own tests only: "On Databricks", in step 2. Whoever
   asks for one is refused until a Unity Catalog table has shown that a broken load leaves nothing behind. The user:
   "Databricks are you sure we don't have UC access?  If not can we build the unsafe version then wrap in UC transaction
   later?  Or bad idea", and to the answer that it be built in the tests alone, "Yes Databricks test only".)
6. **Barriers, availability and schedules.**
7. **Data quality rules,** run as ordinary queries.

Steps 2 to 4 are built on two databases from the start, so that neither one's habits become the design. Deephaven takes
part in steps 1, 3 and 4; it keeps current rows only, as ruled in November.

## Step 1: reads

- **`#P{product.accessPoint}#`** is built as its signed design says, from #397, and gains parameters: their values in
  brackets, in the order of the access point's function, `#P{trades::Desk.positions(%2026-12-22, 'C1')}#`. A value can
  be a variable of the query around it. Legend-studio prints the brackets with the parameters' names and says "Replace
  each parameter with a value"; how it spells a value is not shown, so lite takes Pure's own spelling.
- **`#I{ingest.dataset}#`** gives every version the database keeps, with the milestoning columns, as upstream's does:
  legend-studio's own checklist for a real Lakehouse adds a filter for the current rows
  (`docs/wip/legend-cube/PLAN.md` §11.2 at `d0dd7ee`). In live tables, a
  browser's and Deephaven's, that is the current rows.
  (Corrected 2026-12-26: this page called a browser's live tables "the tab". The browser's own DuckDB is another
  thing: a deployment's `history:` target, it keeps every version as a server's DuckDB does, until the tab is closed.
  The user: "I think we keep mixing up the browser with DeepHaven and the fake DeepHaven we built in duckdb, but the
  browser should be identical to the server with regular duckdb wasm, everything server does should be able to be done
  in browser duckdb - like hold history and milestone and incremental matview etc - we already discussed this".)
- **`->latest()`** keeps the current rows (`LAKE_OUT_ID = 999999999`). It is upstream's function, called by its name;
  its declaration is not public, so lite writes its own. A relation without that column is refused by name.
- **The qualifiers** are read and written back. `|metadata` reads the record of the dataset's batches, on a history
  target (step 2). `|milestoned` reads what the plain read does: legend-studio types the two alike, and lite keeps one
  table a dataset. `|incoming` and `|incomingMilestoned` are refused by name when compiled, until step 4. (Amended
  2026-12-24, with step 2's reads of the past; this had each refused until its step, and `|milestoned` "once its meaning
  is known". What rows the Lakehouse answers for `|milestoned` is still not public: only its type is. The user:
  "5 okay", to the question quoted under "Reading the past" below.)
- **Partitions are refused by name** where a deployment would land them, until step 2. The model still compiles.
- **Query, DataCube and saved queries** open models through a data space, whose execution context says where to run, and
  tables (a project's datasets and access points; DataCube only) on a deployment, which says where the rows are. A table
  no deployment loads is listed with why, and does not open. A read is an ordinary query, so it needs nothing new from
  any database. (Amended 2026-12-22; this said "on the runtimes that hold them". The user: "Yes, data space for models
  and deployment for tables", what was put and its downsides being answer 2 of
  `docs/designs/2026-12-18-querying-data-products.md`.)

## Step 2: history on DuckDB and Postgres

A deployment turns history on with the `history` target it already has. On it, `keep` takes only these two words:

```
Deployment trades::OnPostgres
{
  deploys: [ trades::Trades ];
  history: trades::Postgres keep [ appended: all, milestoned: versions ];
}
```

**What a row says.** Every table has the same two columns after its dataset's own: `LAKE_IN_ID`, the batch a row came
in, and `LAKE_OUT_ID`, the last batch it was current in, which is 999999999 while it is. So one rule reads the current
rows of any table, and one reads any table as of a batch. All else about a batch is in `batch_metadata`, below.

**What a batch does.** To close a row is to set its `LAKE_OUT_ID` to the batch before.

| The dataset | The batch |
|---|---|
| Append only | adds its rows, and none is ever closed |
| Snapshot | compares: closes the rows that changed or are gone, adds the changed and new ones, leaves the rest alone |
| Snapshot with `OverwriteOnSnapshot` | closes every open row and adds every row, with no compare and no digest |
| Snapshot with partitions | does either of those, but only within the partitions its rows hold |
| Incremental, with partitions or without | matches by key: closes and adds what changed, only closes what is marked deleted, touches no other key |

**A partition is part of the key,** so to match by key is to match by partition too. A snapshot or an incremental whose
key leaves out one of its partition columns is refused by name: one key could be current in two partitions at once, and
a join would take both.

**What marks a row deleted** is the ingest's `deleteIndicator`: a field, and the values of it that say so. A field that
is one of the dataset's columns stays in its table, as on a live target. One that is not, as in most of legend-studio's
own examples, is the file's last column, read only to mark. (Added 2026-12-23.)

**A row's digest,** `LAKE_DIGEST`, which a milestoned table has before those two columns, is worked out only where rows
are compared. With `OverwriteOnSnapshot` the column is there and empty: legend-studio lists it for such a dataset too,
and a dataset can then go from one way to the other without its table being made again.

(Amended 2026-12-22. The user: "Data tables need batch in and batch out right?", "Append only only ever adds 99999999
rows", "Partition does by PK and partition", "Then everything else goes in metadata table?"; then "Digest of each row
for snapshot only if not doing the full rewrite please"; and "Let's do it" to what was put, the lock's own table and the
index below among it. This page had an append-only table keep `LAKE_BATCH_ID` and `LAKE_APPEND_TIME`, wrongly as
upstream's: in legend-studio those are the columns of a dataset's append log, `|incoming`. And it had an incremental
batch match a key whichever partition the old row was in.)

Batch 2 is a corrected Tuesday, in a snapshot partitioned by day:

| DAY | ID | QTY | LAKE_IN_ID | LAKE_OUT_ID | |
|---|---|---|---|---|---|
| Monday | A | 1 | 1 | 999999999 | untouched: batch 2 holds no Monday |
| Tuesday | A | 3 | 1 | 1 | closed by batch 2 |
| Tuesday | A | 30 | 2 | 999999999 | added by batch 2 |

A browser's live tables get partitions too, keeping only the current rows.

**A batch lands whole or not at all.** In one transaction it loads the files into temporary tables, each value
converted to its column's type; checks that every key is there once; takes the
ingest's lock, which gives its number; closes and adds; and records itself. Any failure undoes everything and names the
cause. (Amended 2026-12-23: the lock came first. This order is one that every database can follow.
Amended 2026-12-28: a deploy makes the tables, and a load none.)

**Two loads never mix.** On Postgres the second waits for the first. DuckDB lets one program at a time write a file, so
there the second is refused at once, and so is a load into a file that a running lite server has open: the server lets
go ten minutes after its last query.

**Lite's own two tables** sit beside the data, in the schema its ingest's tables are in: `batch_metadata`, with the nine
columns `#I{…|metadata}#` returns, a row for each dataset in each batch; and `batch_lock`, a row for each ingest, with
its last batch number (on Snowflake and BigQuery, a table for each ingest). (Amended 2026-12-23: they were in the
database's own schema, whatever the ingest's.) The lock is a table of its own, as it is in legend-engine's loader: it
has to be there before a batch begins, and `batch_metadata` lists the batches that landed. A dataset's table that holds
rows, and of which that `batch_metadata` has no batch, is refused: numbered from 1, the next batches would be mixed with
the ones that brought those rows.

**The same load twice lands once.** A load has a request id: the caller's (`eod-2026-12-22`), or else the SHA-256 of its
files. An id that has landed does nothing and says which batch it was; the same id with other files is refused. Two
deliveries that really are alike, byte for byte, each need an id of their own. (Amended 2026-12-26: but for a dataset that
takes its day from what its delivery says of itself: the day is part of the id, so the same file of another day is a new
delivery. `2026-12-26-bitemporal-milestoning.md`, signed that day.)

A snapshot's file that landed before and comes again with no id of the caller's does nothing while its rows are as it
left them. Once a later batch has changed them, in its partitions where it has any, its delivery is refused: it may come
late, or the data may have gone back to it, and only its sender knows which. An incremental's file is the same for the
keys it holds. So is either's where its delivery would do nothing, and the model has since changed how it is read: its key
or partitions, what marks a row deleted, or how it writes its dates. Its rows are then not what it says now. Downside: a
script that sends no ids can stop at an old file, or after such a change.
(Added 2026-12-22; this page had such a snapshot do nothing, which left the table wrong where the data had gone back.
The user: "Okay", asked "Want me to build option 5 into #448, and then merge it into main once its checks and the second
review pass?", option 5 being this, the narrowest of five put with their downsides. Amended 2026-12-23: it was said of
snapshots alone, and of a whole delivery, so an old file sent beside another dataset's new one still landed; and a file
sent again once the model's reading of it was put right did nothing.)

**A key now has many rows.** Lite's class queries match rows by a table's declared key, so over every version they could
mix a key's versions together. The table's key becomes the dataset's key with `LAKE_IN_ID`, as legend-engine's own
tests declare theirs. A live landing, which keeps one row a key, goes on matching by the dataset's own key.

**On Postgres a milestoned table has an index of its open rows alone,** since every full rewrite leaves another whole
set of closed ones to read past. With 200,000 rows a batch, reading the current rows took 21 ms after one batch and
180 ms after twenty; with the index it took 19 ms, and the next batch 2.8 s where it had taken 2.7 s. DuckDB took under
2 ms throughout, and needs none.

**Reading the past.** `->forVectorJSON('{"trades__Trades": {"batchId": 102}}')`, upstream's, gives the rows as they were
at batch 102: `LAKE_IN_ID <= 102 AND LAKE_OUT_ID >= 102`, on every table. A plain read of an append-only dataset shows
neither column, as in legend-studio. A read at a batch shows the two batch columns as they stood at it: every row it
returns was open then, so its `LAKE_OUT_ID` reads 999999999 whatever batch has closed it since; `latest()` over such a
read keeps every row, and the read gives the same rows before and after a later load. (Added 2026-12-24. The user:
"5 okay", asked "Reading the past: `|milestoned` becomes another name for the plain read, and one sentence is added to
your signed page (a read as of a batch shows each row as it stood then).")
A class mapped over an append-only dataset needs nothing of lite's own: with a right key it already answers right, and
nothing is built for a wrong one. (Added 2026-12-25. The user: "If the key is defined wrong there should be no
expectation that lite works correctly".)

**The load command** is `load`, in the server's own program. It takes the model, the deployment, the ingest, a file for
each dataset and an optional request id, and prints the batch's number and its counts. The planner writes the plan, SQL
and data only; exec opens the session and runs it.
- *Signing in:* the model names the user and the password (`auth: UserNamePassword`), and the command reads each from
  the environment variable of that name, as legend-engine's environment vault does. Whoever runs it is the caller.
- *Files:* DuckDB reads the file itself, as today. Postgres is on another machine, so the plan gains one kind of step:
  lite hands the file's bytes to Postgres's own reader (`COPY`) and changes none of them. It refuses a file with a line
  that reader would take, without an error, for other rows. (Amended 2026-12-22; this said "and parses nothing".)
- *Dates and times in a file* are written as the ingest says, in Legend's own settings, for the whole file or for one
  column: `Delta<CSV(dateFormat='dd/MM/yyyy', timestampFormat='dd/MM/yyyy HH:mm', timeZone='America/New_York')>`. Where
  it says nothing they are ISO 8601's, in UTC. A value written any other way is refused, so a file means the same on
  every database. (Added 2026-12-22; the user: "Why not do it properly right now".) A time keeps nine digits of a second
  on Snowflake, and six on DuckDB, Postgres and BigQuery; one with more is refused, never cut. (Added 2026-12-23;
  BigQuery 2026-12-24.)
- *How a file is laid out* is its ingest's to say too, in the spec's own settings:
  `Delta<CSV(fieldDelimiter='|', headerRowsToSkipCount=0)>`. What a format leaves out is the default of legend-studio's
  own model of the format, in a format that says nothing too: a comma between values, no header and no quote. A file
  with a first line of its columns' names and values in double quotes says so:
  `CSV(parseHeader=true, quoteCharacter='"')`, which is also the one layout a live target reads. What the databases' own
  readers do not read alike is refused by name (the register's `ingest-csv-layout`). (Added 2026-12-24, with step
  2(f). The user, asked whether a format that says nothing keeps lite's header and double quote or follows Legend
  everywhere: "CSV option B unless it's expensive", B being Legend everywhere.)
- *A Parquet file* is read by DuckDB's and Snowflake's own readers where the ingest's format says so
  (`Delta<Parquet>`): it has the dataset's columns by their names, in any order, each of its column's kind. A column
  the dataset has not is not read; a file that has not one of the dataset's, or holds a value its column does not, is
  refused by the file's name and the column's (the register's `ingest-parquet-files`). (Added 2026-12-24, with step
  2(f). A column more is not read since 2026-12-25: the user, asked whether a Parquet file follows a JSON one,
  "should we drop extra columns but refuse missing?  Or is that too confusing"; and, asked to confirm that rule,
  "Accept parquet".)
- *A JSON file* is one object a line where the ingest's format says so (`Delta<JSON>`, `Snapshot<JSON>`), on DuckDB,
  Postgres and Snowflake: a member of a column's name is that column's value, in any order, and a member of any other
  name is not read, as in legend-engine's open loader. Each value is of its column's kind, a date and a time a text
  as ISO 8601 writes one; a number in quotes is that number, and `"true"` and `"false"` a boolean's. A line that is
  no object or has a name twice, a column that must have a value and has none, and a value of another kind are
  refused by the file's name (the register's `ingest-json-files`). A file handed to `load` is a file whatever its
  format: where rows come from is the source's to say. (Added 2026-12-25, with step 2(f). The user, asked whether a `Delta<JSON>` is a file or a topic: "why would
  file type dictate anything about topic or file?  That should be the source no?")
- *A document in a file* is JSON, in a column the model types `Variant`: a `VARIANT` on Snowflake, a `jsonb` on
  Postgres, a `JSON` on DuckDB and on BigQuery. One that is not JSON is refused, but for what a database's own reader
  takes (a comma after a list's last element, `NaN` and `Infinity`, on DuckDB and Snowflake). Where rows are compared a
  document is compared as its database keeps it. Snowflake, Postgres and BigQuery keep what it says, so its spaces and
  the order of its members are no change. DuckDB keeps its text, and has no function that orders a document's members
  without rounding its numbers, so there a document written another way is a new version. BigQuery keeps a document's
  number as a whole number or a double, so one with a number of more digits than a double keeps is refused there, never
  rounded. A document is never a key, a partition or what a table is sorted by. (Added 2026-12-23; the user's time
  series has its "data as variant". BigQuery 2026-12-24.)

**On Snowflake** the same deliveries leave the same rows, sent in the way Snowflake is fast at. (Added 2026-12-23. A
first version sent Postgres's steps there, some 30 statements, with one lock for all of a schema: two rows took 16
seconds or more, and loads of different ingests waited for one another. The user, to the way below: "that should be a
single very very very fast copy into command, then a merge from that to real table, we can skip that step completely for
append only and for snapshot that do full insert", "with right cluster key/knobs merge can be fast", "lock should only be
by ingest spec".)
- *The files* go to a temporary place of the load's own. Lite checks that each is the one planned, cuts one of over 16 MB
  between two of its rows, and compresses and sends the parts eight at a time: Snowflake reads one file on one thread, and
  many at once.
- *One `COPY INTO` reads a file,* converts its values and makes every check of a value: straight into the dataset's table
  where that is append only or a snapshot rewritten in full, else into a private table, whose rows are then compared with
  the current ones by their digest. The digest is the other databases' `MD5` (the user: "I think keep MD5 so it's
  consistent everywhere").
- *All that follows the files is one text,* which Snowflake runs as one transaction by itself. It finishes or undoes the
  batch whatever becomes of the program that sent it, so a load that dies holds up no other. A
  statement that makes a table ends the transaction it is in, so a load makes only its session's own.
- *Each ingest has a lock of its own,* a table `batch_lock_` and its path, with its last batch's number, since an update
  there locks its whole table. Loads of one ingest take turns for the last step. Loads of different ones wait for each
  other only as they commit, since all of them write a row to `batch_metadata`: a second or two, with eight at once.
- *A cluster key:* a table whose rows are compared is made `CLUSTER BY` its partition columns, then `LAKE_OUT_ID`, so
  that each partition's rows lie together, and among them its current ones. Closing and adding 10,000 rows among 27
  million took 4 seconds with a key and 8 without. Downside: Snowflake sorts the table again after loads, and bills for
  that. (Amended 2026-12-23; this said `LAKE_OUT_ID` alone, and that sorting then mixed the days of a time series. After
  a month of daily loads into a billion rows, one day was spread over 124 to 347 of Snowflake's files; sorted by day
  first, over 4 to 8.)
- *A large table partitioned by day* (the user: "that one we want to try at massive scale because that is how our time
  series gets into lakehouse"). A load names its file's days to Snowflake beside its keys. A key that is new is in none
  of the table's files, and Snowflake would read them all to find that out; with the days named it reads only theirs. So
  a load costs what its own days cost, not what the table holds: a new day of a million rows took 16 seconds in a table
  of ten billion rows, as in one of a billion (30 seconds with the days not named). Downside: Snowflake rewrites every
  file that holds a row a load closes. A new day with 31,000 corrections to 13 older days took 24 seconds. 101,000
  corrections spread over all 1,010 days of a billion rows took over two and a half minutes, and nearly all of the table
  was written again. (Added 2026-12-23; measured on a Small warehouse, with the program as shipped.)
- *What a table is sorted by* is the model's to say, in Legend's own setting. With
  `storageLayoutClusterColumns=[ TS, SYMBOL ]` a table is made `CLUSTER BY` the day of `TS`, then `SYMBOL`, in place of
  the key above. The rows of every batch then arrive in that order, an append-only table's too, which takes them through
  the private table. A load names its file's own values of those columns wherever each row it looks for shares them.
  What the setting means to Legend's own lakehouse is not public. It changes nothing on DuckDB and Postgres, and
  `storageLayoutPartitionColumns` changes nothing anywhere. Downsides: Snowflake bills for keeping an append-only table
  in order too, and a table made before the model said so keeps its own order until its owner changes it. (Added
  2026-12-23.)
- *A time series's corrections* cost the files they fall in, not the rows they change: to change one row Snowflake
  writes its whole file again, some 600,000 rows. (Added 2026-12-23, from a trial the user asked for: files of three
  million rows, "the worst case you can think of where we know nothing about the incoming data at all".) A file whose
  corrections fell in the last seven days took 59 seconds into one billion rows, with one million of them as with three,
  and 82 into ten billion. A million corrections of random days and symbols took 8 minutes and 71: nearly every file of
  the table was written again; a thousand of them still took 4 and 7. So a series whose corrections fall in a few days
  is an incremental dataset, sorted by day and symbol. One whose corrections fall on hundreds of days at once is best
  only added to: an append-only dataset, where a correction is one more row of its key with a later update time, and an
  access point of its data product that shows each key's newest row. The same random file then took 25 seconds into one
  billion rows and 24 into ten. One symbol's rows of one day were read in under a second either way. Downsides of only
  adding: a read of the whole table has to find the newest rows first (98 seconds at one billion rows, 3 where they were
  corrected in place); everyone reads through the access point; a correction needs a later update time, and a row taken
  back comes as one marked so.
- *A refusal* by Snowflake's own conversion is in its words, with the file, the line and the column. The name of a file's
  later part says which line of the file it begins after.
- *An old file* of a partitioned snapshot rewritten in full is judged before it is read, by the partitions of the rows
  its batch added. Where that batch still compared, and left some rows as they were, the file is refused once any
  partition has changed, not only its own.
- *Signing in* is by key: the model names the user (`auth: SnowflakePublic`), and the command reads the private key and
  its pass phrase from the environment, as it reads a password.
- *The driver,* Snowflake's own, is about 100 MB, so it is not part of the program. Whoever loads there puts its jar on
  the class path, and a load without it is refused in those words.
- *Time,* with the program as shipped, its start and its signing in included: two rows took 11 to 15 seconds. A million
  rows of four columns took 15 to 17 appended, and 20 to 21 as a snapshot, the first or one with 1% changed; of 50
  columns (495 MB), 23 appended, 30 as a first snapshot and 26 as a later one. Eight loads of eight ingests, sent at the
  same moment by one running program, were all in after 14 seconds, where the first version took 76. A load killed in
  its last step was finished by Snowflake, and the next one took its usual time.

**On BigQuery** the same deliveries leave the same rows, sent in the way BigQuery is quick at and bills least for.
(Added 2026-12-24, with its loads. A first version sent Postgres's steps there, one statement at a time: two rows took
28 to 32 seconds (measured 2026-12-23). Tried by hand on the test account before it was built, and measured after with
the program as shipped.)
- *The files* are each loaded into a table of the session's own whose columns are texts, by a job of BigQuery's own
  loader, which costs nothing. That loader converts a value its own way and cannot say which batch a row came in, so no
  file is read straight into a dataset's table: a statement converts the texts, with lite's checks, into a second table
  of the session's. Lite checks that each file is the one planned and that it is UTF-8, since BigQuery puts another
  letter where it cannot read one. The loader keeps no order of lines, so a header that is read (`parseHeader=true`)
  is told by its values: a file with a row that is its header again is refused.
- *How a file is laid out* is told to that loader as the ingest's format says it: what parts the values, the quote,
  none where the format names none, and how many lines at the top to leave out, any number. What it does not read as
  the others do is refused by name. It has no escape character, a quote inside a value being written twice, so a
  format that names one is refused on a BigQuery target. And three things it reads its own way with no error, so lite
  refuses them as the file's bytes pass, in the one reader that already holds Postgres's rules: a byte-order mark,
  which it takes for text of the first value, where the first line is a row; a carriage return inside a value in
  quotes, which it lands as a line feed, and one that no line feed follows, which it takes for a line's end; and a
  quote that is not a value's first or last character or written twice inside it, since it opens a value in quotes
  after a blank of its own choosing and reads past one after it. So BigQuery, like Postgres, is given only files
  written by the rule. (Added 2026-12-24, when step 2(f) landed. Tried by hand on the loader first: a bar, a tab and
  U+0001 between values, no quote and a single quote, one to three lines left out in sixty generated files, a mark
  before a row and in a line left out, an empty file. The carriage return and the blanks were found by this change's
  review, each on the real loader. Then generated files of risky bytes were read by DuckDB's reader, as lite reads
  them, and by BigQuery's loader side by side: of 400, the 62 that both landed otherwise each held a carriage return
  inside a value in quotes; and of 600 more, with every kind of blank around quotes, lite's reader accepted 378 for
  BigQuery, of which both landed the same rows for 367, both refused 4, DuckDB alone refused 7 (a line feed inside
  quotes in a file of CRLF lines, which BigQuery lands as written), and none landed as other rows.)
- *All that follows the files is one text,* a script with one transaction in it, which BigQuery finishes or undoes
  whatever becomes of the program. A transaction that a program holds open itself outlives the program there and holds
  its tables for hours, so lite opens none on BigQuery: every program it runs there sends its statements one by one, as
  on ClickHouse. A load killed in its last step was finished by BigQuery, both rows and their record, and the next load
  took 19 seconds. Lite never tells BigQuery to stop a statement it has sent: a script stopped inside its transaction
  does not undo it, and the tables it changed stay held against every other load. A run that is stopped reads its stop
  once the statement has ended. (Tried by hand: a quarter of an hour after a script was stopped its table was still
  held, and neither a rollback, which found no transaction, nor ending its session had freed it.)
- *A script takes as long as its statements:* a third of a second between two, over a second for each change of a table,
  up to half a second for a question. So a batch asks all it checks before its transaction in one question, counts its
  rows before it changes them, and makes a table only where the catalog has none. That last is also a limit: BigQuery
  lets a table be changed five times in ten seconds, counts a `CREATE TABLE IF NOT EXISTS` of a table that is there, and
  refuses the sixth.
- *Each ingest has a lock of its own,* as on Snowflake. BigQuery has the second of two loads of one ingest wait for
  nothing: it refuses it at once. Lite sends that load's text again, after one second, then two, up to sixteen, sixty
  times: a quarter of an hour at the least. It sends again, the same way, a statement BigQuery refuses as one too many
  of its user in a second (it refused one so in CI, where five jobs of tests sign in as one user). Loads of different
  ingests do not wait for each other: eight, begun at the same moment by one running program, were all in after 17.5
  seconds, as long as one alone.
- *A table that keeps a key's versions is clustered* by its partition columns, then `LAKE_OUT_ID`, or as the model says
  (`storageLayoutClusterColumns`: a time by itself, since BigQuery clusters by a column, not by its day). It is not
  partitioned: BigQuery changes at most 4,000 partitions in one job (its documented limit), which a first load of eleven
  years of days would pass, and clustering read nearly as little (below). Clustering costs nothing there.
- *What a load costs is what it reads.* BigQuery bills a statement for the columns it reads, and leaves part of a table
  unread only for values it knows as the statement begins: a list worked out inside the statement does not count. So a
  batch first works out its file's own values of the columns its table lies by (a list of up to 2,000; of a time, the
  first and the last day) and names them to every statement. All a batch's lists share one room, half of what a script's
  variable holds (a megabyte; a number in a list takes 16 bytes of it and a text some 50 beside its own, measured), so
  that no file is refused for what is told of it: a list of more than 2,000 values, or one that does not fit its share,
  is left out, and its statements read the table whole. By hand, with the load's own two statements, on 100 million rows
  of 1,000 days clustered by day: a million rows of ten recent days closed and added in 9 seconds reading 0.3 GB, where
  naming the days by a subquery read 10.2 GB, nearly all the table; ten new days took 8 seconds and 0.13 GB; a million
  rows spread over all 1,000 days took 13 seconds and 11.7 GB, and 10,000 so spread 9 seconds and 11.6 GB. So a
  scattered batch is not slow there, as it is on Snowflake: it is billed for the table. Partitioned by day as well, the
  ten recent days read 0.2 GB. With the program as shipped, 100,000 rows of two days into five million of fifty read, to
  close its rows, 21 to 81 MB (three such loads, one after another) of the some 300 MB the columns it compares hold: a
  small table has few blocks to leave out.
- *A model's delete values* are read as a file's would be: BigQuery compares a text with nothing but a text. And it
  reads only `true` and `false` as a Boolean, so lite reads there the words every database here takes: `true`, `t`,
  `yes`, `y`, `1` and `false`, `f`, `no`, `n`, `0`, in any case.
- *A refusal* by BigQuery's own conversion is in its words, after the file's name. They do not say which column: a
  document it cannot keep (a text that is no JSON, or a number it would round) is refused by lite, with the column.
- *Signing in* is as Google's own tools do (`auth: GCPApplicationDefaultCredentials`): `GOOGLE_APPLICATION_CREDENTIALS`
  names a service account's key file. A session runs, for good, where its first statement does, so that is the one that
  makes its first table, in the part of the world the connection's dataset is in; a dataset a load makes is made there
  too.
- *The driver,* Google's own, is 68 MB, so it is not part of the program, as Snowflake's is not.
- *Time,* with the program as shipped, its start and its signing in included: two rows took 16 to 18 seconds, 22 the
  first time, when their tables are made. A million rows of four columns (39 MB) took 25 to 29 appended, 32 to 35 as a
  snapshot rewritten in full, and 38 to 39 as one compared, the first or one with 1% changed. Of the 38, 3 are the
  program's start, 6 the file's sending and loading, 26 the script (9 of them the rows converted with their digests, 6
  the closing) and 2 the driver reading what each statement did. Five million rows of fifty days (193 MB) took 67 as a
  first partitioned incremental. A double's seventeen digits are written by a function in JavaScript, as on Snowflake,
  which is slow there: ten columns of doubles in a million rows took 14 seconds by it, and 8 by BigQuery's own exact
  decimal, which gave the same digits wherever the two were compared (100,000 values one by one, and the digests of
  980,000 rows), and is not built.

**On Databricks** the same deliveries leave the same rows, counts and records, in lite's own tests alone. (Added
2026-12-25, tried by hand on the test account first. The account can make no Unity Catalog table, so its loads run on
ordinary tables, `hive_metastore`'s, which can join no transaction. The user: "Yes Databricks test only".)
- *Whoever asks for a load is refused,* by the command and by `deployment/plan`, by name: "a load there cannot yet be
  undone when it breaks halfway". So are a refresh, a deploy and a query on such a deployment, which does not validate.
- *The statements* are one text, in the order a transaction would hold them. First, outside it: each file is found, its
  header read and its rows converted into a table of the session's own. Then:
  the batch's number is worked out and all that may refuse the batch is asked; each table is changed by one `MERGE`
  (which closes and adds; an appended table by one `INSERT`); one `INSERT` records every dataset; the number is taken
  last. So a batch that is refused leaves no row, though nothing undoes it, but in one case: an incremental's row that
  brings its key alone and is not marked deleted is refused by its own table's `MERGE`, when the tables of the datasets
  before it have landed. So has whatever the database itself breaks off between two statements.
- *The file* is read where it is, by `read_files`, at the address the load is given (`dbfs:/...`). Lite sends it none:
  the tests put theirs there. It is told from another by the SHA-256 of its bytes, which the database works out by
  reading it whole, so a file above 2 GB is not read.
- *Read there:* CSV files, append only, snapshots compared or overwritten, incrementals, and partitions. A format that
  names an escape character or leaves out lines is refused, as everywhere a file is read where it is. Parquet and JSON
  files, upstream's cleaning settings and materialized views are refused by name. A key is not kept with the table (only
  Unity Catalog's tables say one), a changed size of a text is not noticed, and a table is not kept sorted by
  `storageLayoutClusterColumns`.
- *Not built, since the transaction will do both:* finding a batch that landed and was not recorded, where the load broke
  between two of its statements; and a lock against two loads of an ingest at once.
- *What is left:* the tables made as Unity Catalog's managed ones with `delta.feature.catalogManaged`, the text from the
  batch's number on put between `BEGIN ATOMIC` and `END`, and the proof, on such a table, that a load broken halfway
  leaves nothing behind and that two at once follow one another. Whether that transaction reads a session's own tables is
  not tried. Then the refusal goes.

**Upstream's cleaning settings** (`preprocessors`: drop exact duplicates, the highest version wins, trim spaces, keep
the times beside the batch numbers) come last in the step. (Built 2026-12-25, on DuckDB, Postgres and Snowflake, but the
last: a delivery's rows that are the same in every column are one; of a key's rows the one of the highest version is
taken, and on an incremental dataset a version that must increase leaves out a late older correction; a text is read
without the whitespace at its ends. Keeping the times beside the batch numbers stays refused by name. What each means,
and where lite goes beyond legend-engine's open loader, is the register's `ingest-cleaning-settings`.)

## The later steps: what is known, and what each page must settle

- **Step 3:** whether lite's own `#P{}` reads use the deployed view. Recommended: no, so that an answer never depends on
  what is deployed. The views and functions are for other tools.
- **Step 4:** the loader's stage is tested (`docs/records/deephaven-matview-spike-2026-12-20.md`). On a history target a
  view's rows land as a batch: a snapshot of its function, or only what `|incoming` holds (whose `LAKE_BATCH_ID` and
  `LAKE_APPEND_TIME` are a row's `LAKE_IN_ID` and that batch's time).
- **The loads on BigQuery and Databricks:** one small partitioned load was tried on each cloud database on 2026-12-22,
  and a batch that broke halfway left nothing behind on any of them
  (`docs/records/lakehouse-cloud-trial-2026-12-22.md`). Snowflake and BigQuery do it in one transaction. Databricks'
  ordinary tables cannot join one, so there a batch is one `MERGE` a table, and its record is a second statement: a
  re-run must notice a batch that landed unrecorded. (BigQuery's loads are built, 2026-12-24: "On BigQuery", in step 2.
  It needs a lock for each ingest too, since it refuses at once the second of two transactions that change one table.
  Databricks' are built in lite's tests alone, 2026-12-25: "On Databricks", in step 2, which says what is left.)
- **Step 6:** only the shape of a barrier and of an availability is public, not how they run. Watermarks, which
  `asReproducible` and `forWatermarkId` name, belong here.
- **Step 7:** upstream has three kinds of rule: on classes, on relations, and a comparison of two relations.

## What it will not do

- **History on Deephaven,** topics landing into history, partitions on Deephaven, or Deephaven reading history.
- **Lite's server signing in to a database:** until its own design, it goes on refusing a connection with a password.
  (Amended 2026-12-25: a Postgres connection that says `auth: DelegatedKerberos` runs as the person who sent the query,
  `2026-12-24-server-auth-delegation.md`. One with a password is still refused.)
- **Time-based retention** stays refused by name. (Amended 2026-12-26: this line refused business time too, that is
  `batch_milestoned_business_temporal` and `asOf`. They have a page now, `2026-12-26-bitemporal-milestoning.md`.)
- **Changing a table once it is made:** a table whose columns differ from the model's is refused by name.
- **Avro files,** and Parquet files on Postgres, which cannot read them.
- **The SQL forms** `i('…')` and `p('…')`, and a product's tests, sample values and secure views.
  *Amended 2026-12-29:* `p('…')` is to be built (`2026-12-29-teams-use-each-others-models.md`).

## The proof

- **Step 1:** an access point's rows are its function's; `#I{}` answers what `#>{ingest.DATASET}#` answers; `latest()`
  over a table holding closed rows; each refusal by name; one dataset and one access point opened as a grid and as a
  saved query, in a browser's live tables and on a real Deephaven server.
- **Step 2, on DuckDB and Postgres with every pull request, and on each cloud database, once its loads are there, every
  night:**
  - legend-engine's own cases, its input files landed by lite and compared with its expected rows (every column but the
    digest, which its files name): append only, snapshots with and without partitions, incremental with and without
    deletes;
  - the two snapshot options give the same current rows, their digests aside, and so do a history target and a
    browser's live tables given the same deliveries;
  - after every batch the current rows are saved, and at the end a read at each batch gives them back;
  - a class read over every version, with a total over its children, gives each version its own total;
  - a batch that breaks at each stage leaves nothing; the same load twice lands once; two loads at once never mix;
  - a load of 1,000,000 rows, its time reported in the pull request.
- **A test's answer moves** in step 2's third pull request, for the wider key, and goes to the user with it:
  `LakehouseIngestTest.aStoreIncludingAnIngestReadsItsDatasetsAsTables` says today that `LAKE_IN_ID` is no part of a
  dataset table's key. Any other that a step moves goes to the user the same way. (Corrected 2026-12-22: this page
  first said that no test's answer moves; its review found this one.)

## Answered by the user

Five questions, put on 2026-12-22 and answered "Yes" the same day, each as recommended here:

1. **The dataset's own setting picks how a snapshot lands.** With `OverwriteOnSnapshot`, everything is closed and
   written. Without it, lite compares, and an unchanged row is left alone; an incremental batch always compares.
   November's default closed everything, with the compare as an option. That the setting means this is read from two
   public sources, not seen on a real Lakehouse: legend-studio drops the digest for such a dataset, and the loader needs
   a digest only to compare. Downside: a large snapshot that does not set it loads more slowly. (Corrected 2026-12-22:
   not where few rows change. Of 1,000,000 rows with 1% changed, the compare took 4.1 s on Postgres, and closing and
   writing everything 7.3 s.)
2. **Batches are numbered for each ingest, not for each table,** as November had it. Upstream reads the past by one
   batch number for each ingest, and its loader can number several datasets together. Downside: two datasets of one
   ingest cannot load at the same moment.
3. **An empty snapshot is refused,** unless the command says it is meant. legend-engine's loader closes every row, and
   an empty file is more often a broken delivery. Downside: a day that is really empty needs a flag.
   (Amended 2026-12-26, on the user's "instead of 50% hard coded maybe a tag value or something that let's users choose
   the threshold including empty?" and their "Yes to all" to it as a tag: an ingest may say the least share of a table's
   rows a full load leaves, `{lake::landing.keepAtLeast = '50%'}`, so that one which loses most of them is refused too;
   `0%` lets a table be empty with no flag. The register's `ingest-keep-at-least`.)
   (Amended 2026-12-29: a file of changes, or of rows only added, that has no rows is refused too:
   `2026-12-29-getting-data-in.md`.)
4. **Loading is a command, not a web address.** Lite's server does not know who is calling, so anyone who could reach it
   could write to the database. Downsides: whoever runs the command needs the model and the database's password on that
   machine, and a DuckDB file must not be open in a running lite server.
   (Amended 2026-12-26: it is a call too, and the command stays. The user, 2026-12-25: "But aren't load and refresh API
   calls that should be able to be run from anywhere?", and of the database's own grants deciding who may load through the
   server, the same day: "3- agreed". A server that knows who is calling, by their Kerberos ticket, runs it in Postgres as
   them, so whoever may not write there by hand may not through it: `deployment/run`,
   `docs/designs/2026-12-25-load-and-refresh-from-anywhere.md`.)
5. **A snapshot keeps history only in a dataset declared `BatchMilestoned`.** The user's words of 2026-12-18 gave an
   append-only one the same. Its rows are never closed, and a plain read of it would show every snapshot's rows with
   nothing to tell the current ones by, so a history target refuses the pair by name and says which word to write.
   Downside: a model that pairs them must change that word; none of the demos does. (Amended 2026-12-22; this said that
   an append-only table has no columns to close a row with, and it has them now.)

## Tier and landing

This page lands on the user's word. Its pull requests are tier 2, in order:

- **Step 1:** (a) partitions refused; (b) `#P{}` in core, with parameters; (c) `#I{}` and `latest()` in core; (d) both
  in Query, DataCube, saved queries and the demo.
- **Step 2:** (a) the history target, its two tables and append only, from CSV files; (b) the `load` command, its
  sign-in and safe re-runs; (c) snapshots, both options, with partitions, the wider key and the index; (d) incremental;
  then all of these on Snowflake, on BigQuery and on Databricks, one each; (e) reading the past and `|metadata`; (f)
  Parquet and JSON files, and the cleaning settings.

The three for the cloud databases need `run-cloud`; the others do not. New register rows: `#I{}`, `latest()`, the
history target and the empty snapshot. Amended: `data-product-shape`, `batch-milestoned-digest`, `ingest-read-modes`,
`lakehouse-ingest-grammar`, `deployment-element`.
