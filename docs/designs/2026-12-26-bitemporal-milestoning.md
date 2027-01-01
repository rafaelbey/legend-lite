# Bitemporal milestoning in the lakehouse: when a fact is true, and when we knew it (2026-12-26)

**Signed off:** the user, 2026-12-26: "Yes go for bitemporal including whatever fixes or pins or changes needed to fix
to make it super fast".

## The idea

Pure's guide: "every fact must be recorded against both the date it was true in the real world (business date) and the
date the system learned about it (processing date)". The two part whenever news comes early, late or wrong.

One position, and three things we were told of it:

| We heard on | Batch | What we heard |
|---|---|---|
| 2 November | 1 | it is 100 from 1 November |
| 20 November | 2 | it will be 150 from 1 December |
| 5 December | 3 | it had really been 120 since 15 November |

```
 true on     1 Nov              15 Nov             1 Dec
 batch 1     [=================== 100 ===========================>
 batch 2     [================ 100 ===============][==== 150 ====>
 batch 3     [====== 100 ======][====== 120 ======][==== 150 ====>
```

A line is all we believed once that batch was in. A column is how what we believed of one day changed. A question names
one place on this picture:

| The question | The answer |
|---|---|
| What was it on 25 November? | 120 |
| What did we say it was on 25 November, when we looked on 1 December? | 100 |
| What is the last we know? | 150 |

The second is what a report printed on 1 December says, and it must say so for ever. Two rules see to that:

- **Nothing is written over.** What we no longer believe is closed, and what we believe instead is added beside it.
- **A key has one row at most** on any one day, as known at any one batch.

The lakehouse has kept the second date since its first history, as batches: the one a row came in with, and the last one
it stood at. This page adds the first date, and lets every way of reading ask by both.

## What is there today

Run on `main`, on DuckDB (probes, not committed):

- **A class asked with dates is right over an ordinary table that declares them:** with one date or two, `%latest`,
  every version, a range of days, and along a link with each row's own days. So it is through a function that reads the
  table, and through a data product's access point. (Amended 2026-12-29: on Postgres and Snowflake, where lite reads a
  product as it is deployed, `%latest` alone, of a class with a processing date, and only where the product gives what is
  known now; every other date is refused by name: `docs/designs/2026-12-29-lite-reads-a-product-as-it-is-deployed.md`,
  register: lakehouse-dated-classes.)
- **Over an ingest's dataset the date is ignored.** Every version comes back, whatever the date, and nothing says so. An
  ingest's table does not say which dates it keeps.
- **An ingest that keeps business dates is refused** when its table is made.

## The rulings it rests on

- The user, 2026-12-26: "Business date is bitemporal milestoning, you should learn how that concept is supposed to work
  holsitically and then write up a design on it for lakehouse"; 2026-12-23: "Add business dates also as a mode to
  implement too please".
- The user, 2026-12-25: "business date or any other data should be given as part of batch as extra data that is modeled
  as legend object".
- `2026-12-22-lakehouse-end-to-end.md` for all this page does not say: a batch, its lock, its number and its record. Its
  line that business time stays refused is amended with this page.
- Pure is the spec of what a class answers. The ingest's words and columns are legend-studio's (`d0dd7ee`). What
  Legend's own lakehouse does with them is not public. "Legend's loader" below is legend-engine's open one.

## Ingest

```
Ingest desk::Positions Delta<CSV> businessTemporalField=AS_OF writeMode=BatchMilestonedBusinessTemporal
[ POSITION( ID: Varchar(12)[1], AS_OF: StrictDate[1], QTY: Int ) pk=[ ID ]; ]
```

**The table** has five columns after the dataset's own, in legend-studio's order. After batch 3 (`LAKE_DIGEST` left out,
times written as days, 9…9 for 999999999):

| ID | AS_OF | QTY | LAKE_IN_ID | LAKE_OUT_ID | LAKE_FROM | LAKE_THRU |
|---|---|---|---|---|---|---|
| P1 | 1 Nov | 100 | 1 | 1 | 1 Nov | 9999-12-31 |
| P1 | 1 Nov | 100 | 2 | 2 | 1 Nov | 1 Dec |
| P1 | 1 Dec | 150 | 2 | 9…9 | 1 Dec | 9999-12-31 |
| P1 | 1 Nov | 100 | 3 | 9…9 | 1 Nov | 15 Nov |
| P1 | 15 Nov | 120 | 3 | 9…9 | 15 Nov | 1 Dec |

A row is true from `LAKE_FROM` up to, and not on, `LAKE_THRU`. No end is `9999-12-31 23:59:59`, as in Legend's loader.
Closing a row changes its `LAKE_OUT_ID` and nothing else.

**What a file says** is told by its read mode, and by the dates its rows give:

| The file | One date: `businessTemporalField` | Both: `temporalPassThrough(lakeFrom=…, lakeThru=…)` |
|---|---|---|
| `Delta`: what changed | the key is this from its date until the next date known for it | the row takes the place of the one with its key and start |
| `Snapshot`: everything on a day | all that is true, from that day until the next day a file was landed for | refused: a file of one day has no ends |
| `TemporalSnapshot`: everything, on every day | the whole timeline, each row until its key's next | the whole timeline, as written |

- **With one date** the sender says when something starts and lite works out where it ends. News may land late or out of
  order, deletes too: what is known at the end is the same, and where one day is told twice the last word counts.
- **With both dates** the sender keeps the timeline, and it is kept as written. Two rows of a key that overlap refuse
  the file, unless the model says `disableBusinessTimelineValidation=true`. An end that is empty, or on 9999-12-31, is
  no end; `infinityDate` and `lakeThruInfinityCutoff` say another.
- **A key missing from a file of a day** ended that day. A file for an old day, sent again, changes that day alone:

  | Landed, in this order | What we then know |
  |---|---|
  | 2 November: A 100, B 50 | A 100 and B 50 from 2 November |
  | 3 November: A 100 | A as it was; B 50 for 2 November alone |
  | 2 November again: A 120, B 50 | A 120 for 2 November, 100 from the 3rd; B as it was |

- **A row marked deleted** ends its key on its date, until the next date known for it. It counts where there is nothing
  to end yet: a row for an earlier day that comes in after it still ends there. With both dates it takes away the row
  with its key and start.
- **Where the date comes from.** A column of the file. Where the dataset has none of that name, the delivery's own
  document has it (`batchAttributesType`), as a barrier reads it today: `businessTemporalField=businessDate`, and
  `load … --attributes '{"businessDate": "2026-11-05"}'`. A daily file that does not say its day is landed so. So is a
  day with nothing in it, an empty file with `--may-be-empty`, which no column could date. The day is then part of the
  delivery's own id, so the same file again for another day is a new delivery: an empty Monday, a full Tuesday and an
  empty Wednesday all land.
- **With partitions** a full file is everything within each partition it has a row of. Another desk's rows and days are
  untouched. An empty file has no partition's rows, so there it changes nothing, as today (row `snapshot-empty`). With
  no partitions, an empty file whose rows alone would say its day is refused.
- **A day on which nothing changed** adds no row, from a file of a day. Among changes, each row sent keeps its own.
  `coalesceTimelineMode` says otherwise for either.
- **The least share to keep** (`keepAtLeast`) is asked of a file's day: its rows against those known for that day
  before.

A trade or a tick has a time but is never "true until", so its table stays as it is. This is for what holds until it
changes: positions, ratings, limits, reference data.

## Materialized views

- **A view over such a dataset** reads it as any other. Among the rows `|incoming` brings are some that only end sooner
  than they did.
- **A view that keeps business dates** names its function's columns, the start or both. Its function gives the whole
  timeline at each refresh, or what changed where it reads `|incoming`. Its days come from its rows, never from the
  delivery it follows, whose day may be an old one put right.
- **A view that names the start alone does not know that a key ended.** Over a dataset where one is deleted, it goes on
  showing it: nothing in its rows says that it ended. Over a dataset with ends, name both dates. (Amended 2026-12-26.)
- **What a refresh takes** (measured 2026-12-26 on a DuckDB file, 4 cores: a new day of each of a million keys, six days
  running). A view that reads `|incoming`: 1.2 to 1.5 s a day, however long its history. One that gives the whole timeline
  grows with it: 1.1 s at one million periods and 3.2 s at six million where it names the start, 0.8 s and 2.6 s where
  it names both dates. Postgres and Snowflake were not timed.
- **Barriers and the trigger** do not change.

## Data products

An access point gives the periods, or takes the day and is deployed as a function:

```
positions:   LH(|#I{desk::Positions.POSITION}#->latest()),
positionsOn: LH({day: StrictDate[1]|#I{desk::Positions.POSITION}#->asOf($day)})
```

## Querying

**A table.** `#I{desk::Positions.POSITION}#` stays every row ever landed.

| Written after it | Gives |
|---|---|
| `->latest()` | every period, as known now |
| `->asOf(%2026-11-25)` | what was true that day, as known now: 120 |
| `->asOf(%latest)` | the last we know, the rows with no end: 150 |
| `->asOf(%2026-11-25)->forVectorJSON('{"desk__Positions": {"batchId": 2}}')` | that day, as known at batch 2: 100 |

`asOf` is Legend's name: "Only the rows of its input in effect on the business date it is given" (legend-studio's words;
its declaration is not public). Lite's gives them as known now, so a forgotten `latest()` cannot give a key twice.

**A class.** Nothing more is declared: lite makes the table, so the table says which dates it keeps.

| The class is | Asked | Gives |
|---|---|---|
| `<<temporal.businesstemporal>>` | `Position.all(%2026-11-25)` | what was true that day, as known now |
| `<<temporal.processingtemporal>>` | `Position.all(%2026-12-01)` | every period, as known then |
| `<<temporal.bitemporal>>` | `Position.all(%2026-12-01, %2026-11-25)` | what was true on the second, as known on the first |
| not dated | `Position.all()` | every row, as today |

- **A processing date becomes a batch.** A class asks "as known on 1 December", and the lakehouse counts in batches.
  Lite looks up, once a query, the last batch its ingest had recorded by then, and reads as of it. So one date serves
  classes over several ingests, each with batches of its own. A date with no time is its midnight, in UTC.
- **It holds for the history there is,** `BatchMilestoned` or appended, on DuckDB, Postgres and Snowflake, with nothing
  landed again.
- **`%latest`** is what is known now, and for the business date the rows with no end: 150 here, even on 25 November.
- **A date the dataset does not keep is refused by name,** where today it is ignored.
- **Along links as Pure has it:** a bitemporal object passes both its dates on, one date given is the business date, and
  each row's own day works: `$trade.position(%latest, $trade.day)`.
- Whoever asks by a processing date reads `batch_metadata`, so needs to be allowed to.

**The last we know** (amended 2026-12-26, the user, of what a dataset is asked for unless another day is said: "Business
date I think should default to equals infinity date for fast query, like out=99991231 , you should only take the query
speed hit of in<date, out>date if you truly want to do asof - what do you think?"). `asOf(%latest)` gives the rows with
no end that no batch has closed; at a batch, those that had no end then. That is what `%latest` means for a class's
business date. *Downside:* it is not what is true today. A change dated ahead shows before its day (150, even on
25 November), and a row whose end is known ahead is left out though it still holds. Whoever wants what is true today
types the day.

**DataCube** asks a dated class for its dates already. It asks a dataset that keeps business dates for its day, which
starts at `%latest` as a class's does (amended 2026-12-26, on the same words), and, if wanted, its batch. **Query and
Python** need nothing.

**Every road.** The planner writes all of it, so it works wherever that database's loads and queries do, with lite's
server or without: DuckDB (a browser's own too), Postgres and Snowflake.

## How it is built

- **The ingest's table declares its dates,** as a table of a `Database` does: `LAKE_FROM` and `LAKE_THRU`, and its
  batches. The class machinery then reads it as any table. A processing date is applied where the dataset is read, by
  the rule `forVectorJSON` has, so a function's own `latest()` means the latest as of then.
- **A batch's recorded time** is when its transaction began on Postgres, which two loads that wait for each other can
  put out of order. It becomes the clock's.
- **A batch lands** under the present lock, transaction and record. Between the file's private table and the record are
  three statements, whatever the number of days or versions: what changes, worked out once into a second private table;
  an `UPDATE` that closes what no longer stands; an `INSERT` of what stands instead. For changes that is one join of the
  file with the row that stands on each of its dates, whose end is the next date known. For days that are joined, and for
  files of a day, only the keys that change are worked through. A row that is right already is left alone. (Amended
  2026-12-26, when the shape was settled by trial: this said the timeline of every key the file touches, and a `MERGE`
  on Snowflake.)
- **`batch_dates`,** a small table of lite's own, keeps the days that something was said for and no row may show: each
  file of a day (by its partition, where there are any), each delete, and each change where changes are joined. Without
  it 3 November's file, which changed nothing for A, would be forgotten, and the correction to the 2nd would run on over
  it; and a row that comes in after its own delete would never end. It is only ever added to, by one more `INSERT`, and
  whoever loads is granted it as `batch_metadata`.
- **One way for a table's whole life.** `batch_metadata` keeps how a dataset's files say their dates, and a file is refused
  by name once the model says another way (its read mode, its partitions, days joined or not, one date or both): each
  way remembers only what it needs, so going on would lose days without a word. The dataset is then landed under
  another name. (Amended 2026-12-26, in step 2's review, which found three such losses.)

**Tried by hand,** with scratch statements of this shape. Random batches, each held to an answer worked out day by day
in Python, every earlier batch read again after each: changes and files of days, 7,539 batches on DuckDB, 1,514 on
Postgres and 59 on Snowflake; whole timelines and both dates, on DuckDB alone, 1,198 landed and 802 refused for an
overlap. Those statements forgot a delete that ended nothing, and a change that was joined. Keeping their days was tried
on the rule alone, in Python: up to five pieces of news on a key, in every order and cut into batches in every way,
64,840 runs with changes joined and as many without, none wrong. With the deletes forgotten, 29% were.

| A file of a million rows into 99 million (half of them closed, 50 days, ten partitions) | Snowflake, Small | DuckDB, 4 cores |
|---|---|---|
| Changes: a new day of every key | 22 s | 2.0 s |
| Changes: corrections in the last five days / on any of the 50 | 26 s / 57 s | 3.5 s / not run |
| A file of a day: a new one / one ten days back, 1% changed | 10 s / 22 s | not run |

Postgres, a tenth of that: 5.5 s a new day, 6.5 s corrections. Those were the first statements to leave the right rows.
The shape above, tried after them (amended 2026-12-26; the statements that change the table alone, beside today's shipped
load of as many rows into its own history):

| | Snowflake, Small | today's there | DuckDB, 4 cores | Postgres, a tenth |
|---|---|---|---|---|
| Changes: a new day of every key | 7 to 10 s | 6 and 14 s | 0.5 s | 5 s |
| Changes: corrections in the last five days / any of the 50 | 13 s / 29 s | not run | 0.4 s / 0.5 s | 5 s / 9 s |
| A file of a day: a new one / one ten days back, 1% changed | 7.5 s / 17 s | 6 s / not run | 0.4 s / 0.4 s | 1 s / 3 s |

Of Snowflake's first 22 seconds nearly all went into writing its files again: the rows with no end were spread over every
partition. So the table is kept sorted by `LAKE_OUT_ID`, `LAKE_THRU` and then its partitions, and every key on one day
reads 2 of its 48 files, as known now or then. *Downside:* one key of one partition reads 25, where partitions first read
4 (0.2 s, not 0.1). Others used that warehouse meanwhile, so a time there is good to about a half. On Postgres the index of
current rows begins with `LAKE_THRU`.

**The whole command, as built in step 2** (amended 2026-12-26), beside today's of the same rows into its own history. On
Postgres, 100 thousand rows into 10 million: 9 to 10 s a new day and 8 s corrections, where today's takes 10. On DuckDB, a
million into 99 million: **19 s a new day and 14 s corrections, where today's takes 11**. That stays slower because a new
day writes two rows a key, the old one with its end and the new one, and DuckDB writes each new row into the table's
primary key: about 8 of the 19 seconds, 0.1 without the key. One day of it is read in 0.4 s and 0.1 s.
So DuckDB's tables have no index of their key any more, of both kinds of history: 6 to 7 s a new day and corrections, where
today's takes 3 to 4 (amended 2026-12-26).

**As built in step 3** (amended 2026-12-26), 1% of the file changed, beside today's full file of as many rows, 1%
changed: a file of a day, for a new day and for one gone by, 7.5 and 6 s on Postgres where today's takes 5, and 4 and
5 s on DuckDB where today's takes 3 (measured again without the index of the key; with it 10, 11 and 6). One desk's whole
timelines: 0.5 million rows in 10 s on Postgres, 5 million in 20 s on DuckDB, with the index still.

**As built in step 4** (amended 2026-12-26), on Snowflake (Small), a file of a million rows into 99 million, the whole
command:

| | as built | today's |
|---|---|---|
| Changes: a new day of every key, the first / the tenth in a row | 24 s / 24 s | 27 to 30 s |
| Changes: corrections in the last five days, before / after those ten | 29 s / 26 s | not run |
| A file of a day, 1% changed: a new one / one ten days gone | 24 s / 29 s | 19 s / not run |

Ten new days in a row took 20 to 28 s each, the tenth 24 s as the first did. Snowflake's own background sorting is on for
such a table (`CLUSTER BY` turns it on) and keeps up: a day is spread over 1.7 of its files on average before the ten and
after them, 4.4 just after corrections on top, and 1.3 five minutes later. *Downside:* that sorting is paid for apart from
the warehouse. What it costs our role cannot say: Snowflake's own list of it was still empty for this table.
One day of it is read in 0.2 s.

**Fast,** as the user asked with their yes. Those statements were the first to leave the right rows, not the quickest
that do.

- **Their shape is settled by trial before they are built,** over the same 99 million rows: the table above. A `MERGE`,
  and new rows written in the table's order, bought nothing.
- **Every statement asks only for what ends after the file's earliest date,** so that a database can pass over what cannot
  change: whole files of the table on Snowflake, by the index of current rows on Postgres.
- **The aim is today's history:** a new day, of changes or a whole file, lands in the time that takes for the same file,
  and a question of one day reads only what can hold it. Each pull request gives its times beside today's, and what
  stays slower is said, with its time.
- **A size pin may rise where that buys speed,** each with its note of what it bought.

## The choices, with their downsides

1. **What the three kinds of file mean.** Legend's words for it are not public, so this is read from the names and from
   legend-studio's three examples: a `Delta` with one date, `TRADE_DATE`; a `Snapshot` with one, `asOf`; a
   `TemporalSnapshot` with two, `validFrom` and `validThru`. *Downside:* should Legend's own lakehouse mean something
   else, the same ingest keeps other rows there. Its open loader has no file of a day, and calls that part unfinished.
   And a daily file declared `TemporalSnapshot` by mistake closes every other day, which only an earlier batch then
   shows.
2. **A delete ends its key on its date.** Legend's loader drops only a version that began on that very date, and lets
   the one before it run on. *Downside:* a sender who means "take that version back" gets a gap, and has to send the
   earlier value for that date instead.
3. **A file that does not say its day takes its delivery's.** Lite's own, after the user's words above. *Downside:* a
   model that relies on it is not one Legend's own lakehouse can be expected to load.
4. **`asOf`, and a class with a business date alone, are as known now.** *Downside:* over an ordinary table that
   declares both dates such a class gets every version ever known, as in legend-engine, so the two do not answer alike.
   To see all that was ever believed of one day, filter on the two columns.
5. **A processing date goes by the time a batch was recorded.** *Downside:* it is as exact as that time is, no more, and
   batches already recorded keep the times they have. A batch's number stays the exact way to repeat a read, for tables.
6. **It costs more than today's history.** A change adds two rows where it adds one now: the new period, and the old one
   cut to where it ends. And a load does more work: the times above.

## What is refused, by name

- An ingest that keeps business dates and names none; or a name that is neither a column nor in its batches' document;
  or one that may be empty, or is no date. A file of a day whose date is a `Timestamp`: it is for a day.
- Both ways of giving dates at once; a file of a day with both dates; a partition that is the date column; a column of
  the dataset's own called `LAKE_FROM` or `LAKE_THRU`.
- A key and a date twice in one file; two rows of a key that overlap; a row that ends no later than it starts.
- An empty file of a day with no document to date it; a delivery with no document, where the document has the date.
- `asOf`, or a class's business date, where none are kept. A processing date that is each row's own
  (`$trade.position($trade.booked, …)`), and `milestoning.in` and `.out`, over a dataset.
- `temporalDateGenerator`, and `OverwriteOnSnapshot` with this mode.
- On the live tables (Deephaven, or its stand-in in a browser), which keep one row a key and no history: such a dataset,
  and a class's processing date over any dataset. On BigQuery the same two, since nothing is tried there.

## What it will not do

Anything for BigQuery but those refusals. Databricks gets what the shared planner gives, in lite's tests only.
Time-based retention. A table read by a processing date, for which Legend has no function. Nothing is built for a wrong
key.

## The proof

- The example, and each cell and rule of "What a file says", on DuckDB, Postgres, Snowflake and the browser's own
  DuckDB.
- The random batches against the day-by-day answer, as a test, on DuckDB and Postgres, deletes and joined changes that
  come in before earlier news among them. A question asked again after later batches answers the same.
- Classes over a dataset held to the same classes over an ordinary table with the same dates, but for choice 4: one
  date, two, `%latest`, every version, a range, along links; through a function with `latest()` in it, and an access
  point.
- Speed, in every pull request that lands or reads such rows: its times beside today's history over the same rows
  (*Fast*, above).

## Tier and landing

Tier 2. This page lands on the user's word. Then pull requests, each useful alone:

1. **Classes by processing date,** over the history there is today: DuckDB, Postgres, Snowflake.
2. **Changes that keep business dates,** with deletes, both ways of giving dates and the document's; `asOf`, and classes
   by one date and two. DuckDB (a browser's too) and Postgres; Snowflake refuses the mode by name until step 4.
3. **Files of a day and whole timelines,** on the same, with the least share to keep.
4. **Snowflake,** for 2 and 3.
5. **Views** that keep business dates.
6. **DataCube** asks a dataset for its day.

One test's answer moves: `LakehouseIngestTest` says the mode is refused. No test or demo asks an ingest's dataset by
date today. **Register rows,** each ruled with this page: `ingest-business-dates` (choice 1), `ingest-business-deletes`
(2), `ingest-business-date-of-a-batch` (3), `lakehouse-as-of` (4) and `lakehouse-dated-classes` (5). Amended:
`batch-milestoned-columns`, `ingest-read-modes`, `ingest-keep-at-least`, `lakehouse-ingest-grammar`, `history-target`.
