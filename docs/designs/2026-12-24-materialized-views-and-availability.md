# Materialized views, their triggers, barriers and watermarks: one flow, built a step at a time (2026-12-24)

**Signed off:** the user, 2026-12-24: "Matviews should work almost identically to ingest only difference should be that
the source comes from the database so it's "load" is running sql instead of a copy command - that means it needs to be
able to do appends, snapshots, and incrementals, partitions etc etc - matviews should also be able to triggered from
upstream dependencies like when a dependency is ingested to rerun - that is the availability/barrier stuff - we can
build that in phases though - first version can just be manual refresh"; then "Let's go through materialized view and
barriers/availability together as one thing to have end to end holsitic view"; and, to the walk-through of this flow:
"Agree on everything for matview/barrier except (3) barriers will need to have complex logic like wait for business
date and other boolean logic , (5) the partition shouldn't close out the rows from that batch onward?"

Steps 4 and 6 of phase 6 (`docs/designs/2026-12-22-lakehouse-end-to-end.md`), as one page. Their words sign the flow,
its first two steps to build and the choices marked agreed in the list at the end. One choice, found by this page's
review, was put to them later and agreed on 2026-12-26: a triggered view that is rightly empty.

**Amended 2026-12-25,** on the user's answers of 2026-12-24 and 2026-12-25, quoted where each applies; the amendment is
put to them as this text. From the page as it landed: (1) an ingest's views land together or not at all, and its barrier
is asked once of the ingest, where this page had it asked of each view and left a current view alone (step 2 point 7,
steps 3 and 4); (2) a batch's extra data is one document of a class its ingest names, where it was `name=value` pairs of
text (step 4); (3) a `refresh` by hand has a break glass (step 4); (4) a view's partitions are agreed.

**Amendment signed off:** the user, 2026-12-25: "3 yes great", to this text put to them as its four points (a barrier
is a yes or no function over each feed's newest batch; an ingest's views land together or not at all; a batch carries
one document of a class its ingest names, kept in the batch's record; a `refresh` by hand obeys the barrier unless it is
forced, and a forced one is recorded) and their downsides.

**Step 4 has their go,** 2026-12-26: asked whether to "merge the views that wait", built and told to them with what this
page does not have (the row `ingest-barrier`), they answered "Yes to all, and we want to close the gaps you found too
please" (the row says which gaps those are).

## The flow

| Step | After it | Built |
|---|---|---|
| 1. `load` | a delivery's files are a batch of their ingest, with history | on `main` |
| 2. `refresh` | a view's SQL runs in the database and lands as a batch, as a load does; each view's record says which batch of each source it read | on `main` |
| 3. The trigger | a `load` goes on to refresh every marked ingest whose views are behind, an ingest after those its views read | on `main` |
| 4. An ingest's barrier | the views of an ingest wait, together, until a condition of its author's holds, such as "both feeds have landed the same business date" | on the user's go, given 2026-12-26 |
| 5. Watermarks | readers get one complete picture of several datasets and views, the same whenever it is read, and a rule keeps a bad batch from them without stopping a load | on the user's go |

Nothing runs in the background: `load`, `refresh`, `check` and `publish` are commands that a person or a scheduler of
the user's own runs, each safe to run twice and ending with 0, 1 or 2. The cost: someone runs and watches a scheduler,
which holds the passwords, and nothing happens "when the data arrives" unless whoever delivers it calls `load`.

## The problem

- **A view is refused today.** On `main` at `6d6421e4` the model of step 2 is refused as it is built: "the ingest
  'md::Views''s dataset 'QUOTES_BY_SYMBOL' is made by a function other than a read of a table (|#>{db.table}#): a
  materialized view, which is not typed yet". `|incoming` and `|incomingMilestoned` are refused by name.
- **Its first use is waiting.** A time series is kept append only, and an access point over it shows each key's newest
  row. On Snowflake that read took 98 seconds at one billion rows, against 3 for a table of the current rows (measured
  with the loads, 2026-12-23). A view is where that table of current rows belongs.
- **Nothing ties a view to what it reads.** Whoever delivers a file has to know which views read it, and in what order,
  and run them. A view of two feeds has no "when both are in", and a reader of two datasets cannot say "both as they
  were when the day was complete". Lite's JSON reader refuses each of upstream's shapes for these (measured).

## What upstream publishes (read, not recalled)

All of it is in legend-studio (`d0dd7ee`); the pinned legend-engine has no file named for an availability, a barrier
or a watermark. How the Lakehouse runs any of this is not written anywhere: each answer below is lite's, a register row.

- **A view** is a dataset whose source is a function, with a key, a write mode and partitions of its own, in an
  ingest beside delivered datasets. It may read a dataset's rows, its `|metadata`, and, as an incremental view, its
  `|incoming` rows ("those it has not read yet") or `|incomingMilestoned`; it must not read itself.
- **On an ingest:** `barrier?`, a function; `autoTrigger?`, a Boolean; `evaluationUser?`; `compute?`;
  `batchAttributes?`, a function, and `batchAttributesType?`, a class, which its editor shows as the batch attributes'
  type. The one example that fills them is an ingest of one view (`barrier: x|$x.ready`, `autoTrigger: true`), and an
  ingest's built artifact gives each view a `refreshType`, an `autoTrigger`, the datasets it depends on and a
  `barrierQuery?` as SQL.
- **An `Availability` element:** `barrier`, a function; `extraIngestDefinitions`, ingests by name; `owner`;
  `notification?`; and tests. A test's data is a relation named `barrier`, a row for each batch an ingest has
  completed (`event_id`, `batch_id`, `ingest_path`, `appdir_id`, `batch_attributes`, `ingest_completed_ts_utc`). It
  expects a watermark: a verdict, an id and a batch for each ingest. `meta::lakehouse::forWatermarkId('<watermark>')`
  reads "the rows of its input at the watermark it names".
- **Not public:** when a view is recomputed and what a refresh does to the rows kept; an availability's text; what a
  barrier's function is given and must answer (the two examples, `x|$x.ready` and `|1`, are placeholders); what
  evaluates one, and when; what an auto trigger starts; how a watermark gets its id. No public shape is a schedule.

## The rulings it rests on

- **The user's words above,** and of 2026-12-22: "add matview as a special kind of ingest that builds sql that
  inserts/updates/closes out rows directly in the database from tables that already exist - this also uses
  "milestoning" to keep everything reproducible".
- **The phase's page:** its step 2 is what a load is. Of step 6: "only the shape of a barrier and of an availability is
  public, not how they run"; its name for that step ends "and schedules", which here is the user's own scheduler, a line
  to amend there. A read as of a batch is its step 2e's, and commands go through the one door its step 3 builds.
- **The execution tenet:** the planner writes a refresh, a barrier and a watermark as SQL and data only. **No
  fallbacks:** what is not built is refused by name, never read and then ignored.

## Step 2: a view is a load, run by `refresh`

A materialized view (a "view" below) is a dataset of an ingest whose load runs SQL in the database, where a file-fed
dataset's runs a copy. Everything after that is a load: the same batch, lock and number, the same rules for what its
rows do to the rows kept, the same record, the same history. No row leaves the database.

```
###Lakehouse
Ingest md::Ticks Delta<CSV> writeMode=AppendOnly
[
  QUOTE( SYMBOL: Varchar(12)[1], AT: Timestamp[1], BID: Decimal(18,4) );
]

Ingest md::Views
[
  // a snapshot: all its rows at each refresh, compared with the rows kept
  QUOTES_BY_SYMBOL( |#I{md::Ticks.QUOTE}#->groupBy(~[SYMBOL], ~[QUOTES: x | $x.AT : y | $y->count()]) )
    pk=[ SYMBOL ] writeMode=BatchMilestoned;

  // incremental: of the batches of QUOTE it has not read yet, the newest row of each symbol (the higher bid in a tie)
  LAST_QUOTE( |#I{md::Ticks.QUOTE|incoming}#
                ->extend(over(~SYMBOL, [~AT->descending(), ~BID->descending()]), ~N:{p,w,r|$p->rowNumber($r)})
                ->filter(r|$r.N == 1)->select(~[SYMBOL, AT, BID]) )
    pk=[ SYMBOL ] writeMode=BatchMilestoned;
]

Deployment md::OnSnowflake
{ deploys: [ md::Ticks, md::Views ]; history: md::Snowflake keep [ appended: all, milestoned: versions ]; }
```

```
java -jar server_deploy.jar load    --model md/ --deployment md::OnSnowflake --ingest md::Ticks --file QUOTE=0932.csv
java -jar server_deploy.jar refresh --model md/ --deployment md::OnSnowflake --ingest md::Views

dataset,batch,already_landed,incoming,inserted,updated,terminated,read
LAST_QUOTE,2,false,2,1,1,0,md::Ticks 3
QUOTES_BY_SYMBOL,2,false,3,1,1,0,md::Ticks 3
```

`md::Ticks` had landed two batches (AAPL and MSFT at 09:30, then AAPL at 09:31), and the views had been refreshed once.
Its third batch brings AAPL at 09:32 and NVDA. The second refresh reads that batch alone, and `LAST_QUOTE` is then:

| SYMBOL | AT | BID | LAKE_IN_ID | LAKE_OUT_ID | |
|---|---|---|---|---|---|
| AAPL | 09:31 | 190.20 | 1 | 1 | closed by this refresh |
| AAPL | 09:32 | 190.40 | 2 | 999999999 | added |
| MSFT | 09:30 | 410.00 | 1 | 999999999 | untouched: the batch held no MSFT |
| NVDA | 09:32 | 131.00 | 2 | 999999999 | added |

Its record says what it was computed from: `{"function": "5f1c…", "landed": […], "read": {"md::Ticks": 3}}`.

### How a view is a load

1. **`refresh` is to an ingest's views what `load` is to its file-fed datasets:** one batch of the ingest for all of
   them, in one transaction, under the ingest's lock, with its next number and a row in `batch_metadata` for each, whole
   or not at all. A view is recomputed after the views it reads. The order is the phase's, which every database can
   follow, but for one step: a private table for each view's rows is made, its columns
   known from the plan, then the lock is taken, and only then are a view's rows staged. What a refresh will read, and
   each view's place in it (4 to 6), are read under the lock, so two refreshes at once read no batch twice. (Amended
   2026-12-28: a deploy makes a view's own table, and a refresh none.)
2. **The function stands where the file stands.** Its rows, as the SQL lite writes for it as a query, are staged in a
   private table where they are compared with the rows kept, and go straight into the view's table where they are not.
3. **The function says what a file's read mode says.** One that reads `|incoming` gives a delta, as a `Delta` file
   does; any other gives a snapshot, all there is. From there every setting means what it means for a file-fed dataset.

| On a history target | A file-fed dataset | A view, in the first version |
|---|---|---|
| Append only | `Delta` into `AppendOnly`: its rows are added, none is ever closed | the same, of a function that reads `\|incoming` |
| A snapshot, compared | `Snapshot` into `BatchMilestoned`: closes what changed or is gone, adds what is new or changed | the same, of any other function |
| A snapshot, overwritten | `OverwriteOnSnapshot`: closes every open row and adds every row | the same |
| Incremental by key | `Delta` into `BatchMilestoned`: matched by key, no other key touched | the same, of a function that reads `\|incoming` |
| Partitions | a snapshot is all there is within the partitions its rows hold; an incremental's key holds its partitions | the same, so a partition its function gives no row of stays as it was (agreed: the choices) |
| A delete mark | the ingest's `deleteIndicator`: a row it marks closes its key and adds none; its field is a column of the table, or the file's last column, read only to mark | the same for the ingest's incremental views, the field always a column of the function's rows and of the table; a view that gives a snapshot has no use for it |
| A snapshot into `AppendOnly` | refused by name (answer 5 of the phase's page) | the same |
| An empty snapshot | refused unless the command says it is meant (`--may-be-empty`), or its ingest does (`0%`, below) | the same |
| One that leaves too few rows (amended 2026-12-26) | refused where the ingest says the least share it keeps, unless the command says it is meant | the same |
| One key twice in a delivery | refused | the same; a view's delivery can hold several batches (5), and its function keeps one row of each key over them (below) |
| The cleaning settings | step 2f's; refused by name until then | the same: they work on the staged rows, whoever staged them |
| Its table, and reading it | made by a deploy, one whose columns differ from the model's refused; read in every version it keeps, as of a batch, and by `\|metadata` | the same, its columns the function's, in the types lite's plan gives them; its key and write mode stay as it was made (8) |
| Lock, number, record, counts, whole or not at all; the databases | step 2's; DuckDB, Postgres, Snowflake, and BigQuery being built | the same, but that a view's rows are staged after the lock (1); not BigQuery, here or in the order of work below (amended 2026-12-25: its loads landed and nothing more is built for it; the user: "Stop doing anything on bigquery") |
| **What it reads** | a file, read by the ingest's format and dates | **datasets, each ingest as of a batch** (4 and 5 below); nothing is parsed |
| **The same delivery twice** | lands once, by its request id: the caller's, or its files' SHA-256; refused where the model has since changed how it is read | **lands once, by its function, how it is landed and the batches it read** (7); what a change does is point 8 |
| **An old delivery sent again** | refused once its rows have changed | **cannot be:** a function over the same batches gives the same rows, where its order leaves nothing open ("What it will not do") |
| **When it runs** | `load`, by hand or from a scheduler | `refresh`, the same; **step 3 runs it when a dependency is loaded** |

The last four rows are the differences: each is one the source forces, but the last, which is a phase.

4. **A view reads each other ingest as of a batch:** the last one that ingest had landed when the refresh took its lock,
   read once and held for the whole refresh. Its own ingest it reads as it stands, which nothing can change while it
   holds the lock. So a refresh never sees half a batch, and a load of another ingest never waits for it.
5. **`|incoming` is the rows of the batches the view has not read:** those after the batch its last record names, up to
   the one this refresh reads, and every batch the first time, with the dataset's columns, its digest where it keeps
   one, then `LAKE_BATCH_ID` and `LAKE_APPEND_TIME`. `|incomingMilestoned` is the same rows with a plain read's columns.
6. **The record says what the batch was computed from,** in `batch_source_info`, where a load's says its file and how
   it was read: the function, by the SHA-256 of its SQL; how the view is landed (its key, write mode, partitions and
   what marks a row deleted); and the batch read of each ingest. Nothing else keeps a view's place in what it reads,
   so its rows and its place land together or not at all.
7. **The same refresh twice lands once, and an ingest's views land together.** An ingest is behind when a view's
   function or landing is not what its last record names, or an ingest its views read has had a batch since the one they
   read (its own, a load's). A refresh of an ingest that is behind lands every view of it in the one batch, as a
   delivery brings every file, and a view whose rows did not change changes no row, but one that overwrites
   (`OverwriteOnSnapshot`), which closes and adds every row at each batch. One that is not behind lands nothing, and
   the answer says which batch each view was left at. It ends as `load` does: with 0 where its views are current, 1
   where it is refused or fails, 2 where its command line is wrong.
8. **What a view's table was made with cannot change under it:** its columns, its key (so an incremental view's
   partitions, which its key holds) and its write mode. The table is made once, its key the view's with `LAKE_IN_ID`,
   and lite changes no table: a refresh that finds one changed since the last record refuses by name, as for columns
   today, and its author gives the view a new name, whose first refresh reads everything. What only a refresh reads
   makes its ingest behind and applies from the next batch: its function, what marks a row deleted, a snapshot view's
   partitions. A snapshot view is then compared whole; an incremental one lands what comes next, a batch of no rows
   where nothing has come.
9. **What each batch of a view landed can be worked out again:** it is the function, as a query, read as of the batches
   its record names (`forVectorJSON`), `|incoming` being the batches after those its record before names. A view that
   gives a snapshot holds exactly those rows at each of its batches, within its partitions where it has them.

**A view may read** datasets and views its deployment lands on the same target, `|metadata`, access points over those
(`#P{}`) and the model's functions. Its function is typed when something first reads the view.
*Amended 2026-12-27:* and classes, and a store's own views, each through the tables behind them
(`2026-12-26-any-query-as-a-view-or-a-product.md`). Every table it comes to is read as point 4 says: of a class that
says nothing of versions, and of a plain `#I{...}#`, the rows current at that batch; of a class asked for its versions
or as of a day, those; of `|metadata`, the batches up to that one, and of the view's own ingest those before the one
being landed.

**Live tables, a browser's and Deephaven's** (a deployment's `live:` target), do what the user's answers of 2026-12-20
say, and keep no history. In a browser's a view is a real table of its function's rows, replaced in one transaction
after each batch that changes what it reads. Deephaven's
loader makes each view at every start and the server keeps it ticking; one that failed is refused by the grids that read
it, where this page had the check on connect close the page for it (the user, 2026-12-25: "Deephaven matview and errror
looks great", to a missing view's error shown only on the grids that use it).

(Corrected 2026-12-26: this page called a browser's live tables "the tab". The browser's own DuckDB is another thing:
a deployment's `history:` target, it keeps history as a server's DuckDB does, with every view above, until the tab is
closed. The user: "I think we keep mixing up the browser with DeepHaven and the fake DeepHaven we built in duckdb, but
the browser should be identical to the server with regular duckdb wasm, everything server does should be able to be
done in browser duckdb - like hold history and milestone and incremental matview etc - we already discussed this".)

### What a refresh costs, tried by hand (2026-12-24)

`LAST_QUOTE` above and the same view as a snapshot, each written by hand as lite's loads write a batch:

| | The series, and a batch of it | As a snapshot | Incremental, after one more batch | The newest row of each symbol, read from the series and from the view |
|---|---|---|---|---|
| DuckDB 2.0.1 | 100 million rows, 100,000 symbols; 100,000 rows | 3.0 to 3.5 s | 0.3 to 0.4 s | 1.3 s and 2 ms |
| Postgres 16 | 10 million rows, 100,000 symbols; 100,000 rows | 9.7 to 11.6 s | 1.6 to 2.2 s | 10 s and 35 ms |
| Snowflake, a Small warehouse | 1 billion rows, 1 million symbols; 1 million rows | 61 s the first time, with nothing kept to compare; a later one was not run | 5.7 s (a batch with a tenth of the symbols) to 11.2 s (all of them) | 66 s and 0.3 s |

## Step 3: the trigger, a load goes on to the views that read it

`Ingest md::Views autoTrigger=true [ … ]`: then the `load` above prints its own lines and, after them, the lines
`refresh` prints for `md::Views`.

- **What it means.** `autoTrigger=true` on an ingest with views is upstream's field with lite's meaning: after its own
  work, a `load` or a `refresh` goes on to the marked ingests, its own among them, whose views read a dataset of the
  command's ingest, directly or through other views, current or not, and refreshes those that are behind.
- **Its order is over ingests,** an ingest's views landing together: each ingest once in a run, after the ingests whose
  views its views read. Marked ingests whose views read each other's, in a loop of any length, have no such order, and
  each refresh of one would put the next behind: a run that reaches them refuses by name to go on, and ends with 1 with
  its own work landed. Unmarked, each is refreshed by hand.
- **It is `refresh`, called,** so on a history target alone. Each is a batch of the view's own ingest, after the
  load's batch has landed, and never part of the load's transaction: a view cannot undo a delivery. A view that
  fails is named, the run ends with 1 and the load stays landed.
- **It asks which ingests are behind, not what has just landed.** `refresh` leaves a current ingest as it is. So a
  `load` whose delivery had landed already still goes on: it lands nothing, and brings up an ingest an earlier run left
  behind. A run ends with 0 only when the delivery has landed and every ingest it reaches is current.
- **A view that is rightly empty,** "trades with no price", is refused as an empty snapshot is, and a triggered
  refresh has no command of its own to say it is meant. Its ingest says it (amended 2026-12-26):
  `Ingest {lake::landing.keepAtLeast = 'UNPRICED 0%'} md::Views autoTrigger=true [ … ]`, the same tag that says how much
  of a table a full load or a refresh must leave, `'50%'` of each say (the register's `ingest-keep-at-least`).

## Step 4: an ingest's barrier, a function

With step 3 alone, a view of trades and prices is recomputed when trades land, over yesterday's prices, and again when
prices land. The user: "barriers will need to have complex logic like wait for business date and other boolean logic".
So a barrier is a function, upstream's field `barrier` on the ingest, with a meaning of lite's:

```
Class trades::BatchInfo { businessDate: StrictDate[1]; }
Ingest trades::Trades Snapshot<CSV> batchAttributesType=trades::BatchInfo [ … ]     // and trades::Prices the same
Ingest trades::Views autoTrigger=true barrier={latest |
    $latest->filter(r | !$r.is_new || $r.batch_attributes->to(@trades::BatchInfo).businessDate->isEmpty())->size() == 0
 && $latest->extend(~DAY: r | $r.batch_attributes->to(@trades::BatchInfo).businessDate)->distinct(~[DAY])->size() == 1}
[ … ]
```

"Every feed has a new batch that says its business date, and they all say the same one." Two more, as an availability
writes them:

```
// trades, and prices or the fallback feed
barrier: latest | $latest->filter(r | $r.ingest_path == 'trades::Trades' && $r.is_new)->size() == 1
      && ($latest->filter(r | $r.ingest_path->in(['trades::Prices', 'trades::Fallback']) && $r.is_new)->size() > 0);
// every ingest has a new batch
barrier: latest | $latest->filter(r | !$r.is_new)->size() == 0;
```

All three were run on DuckDB and on Postgres, over a table of these columns and six sets of batches (2026-12-25, a probe
that is not committed), and answered as their words say; Snowflake was not run. Lite reads a document as a class
(`->to(@Class)`) today. The brackets are Pure's: it reads `a && b > 0` as `(a && b) > 0`.

- **It is asked once of the ingest, whose views land together or not at all.** The user: "if you have many in single
  ingest those should all be atomic just like many files in regular ingest those should be all or nothing". It is given
  a relation with a row for each other ingest any of its views reads (for an availability, each of its ingests). A row
  holds that feed's newest landed batch ("we can start with latest"), in upstream's names where lite has the fact
  (`ingest_path`, `batch_id`, `batch_attributes`, `ingest_completed_ts_utc`), and two columns of lite's:
  `last_batch_id`, the batch the ingest's last refresh read (the last watermark's), and `is_new`, whether the feed has
  landed a batch after it. Before a first refresh or watermark every landed batch is new; a feed that has landed nothing
  has a row with no batch, and `is_new` false. The ingest itself has no row. Lite has no `event_id` or `appdir_id`.
- **When it holds, every view of the ingest lands in the one batch; when it does not, none does.** A view that must not
  wait for a feed it does not read is in an ingest of its own. An ingest that is not behind is not asked (step 2, point
  7).
- **It answers a Boolean, as a query:** true means refresh over, or publish, exactly those batches. It is typed and
  planned like any other; the database computes it, and the statements that land a batch or record a watermark carry it.
- **A batch's extra data is one document, of a class its ingest names.** The user: "business date or any other data
  should be given as part of batch as extra data that is modeled as legend object so people can pass in whatever they
  want and it gets stored in the batch metadata table as a variant column". The ingest names the class in upstream's
  field `batchAttributesType`, and `load … --attributes '{"businessDate": "2026-12-24"}'` gives the document. It is
  checked against the class as the batch lands: one that does not fit, or that comes where no class is named, refuses
  the delivery. It is kept in the batch's record, in `batch_metadata`'s variant column `additional_metadata`, under a
  member of its own, `batch_attributes`, beside the members lite keeps there, and a barrier reads it by that name, by
  `->to(@Class)`. A delivery that has landed, given again with another document, is refused by name, as one given again
  with other files is: a record is never edited, and a delivery that is new though its files are the same takes an id
  of its own (`--request`). A `refresh` by hand takes a document the same way; a triggered one carries the document of
  the command whose run made it, where its ingest names the same class. It is a fact about a delivery, not a row's
  business time. (Amended 2026-12-26: but where an ingest says that its rows take their business date from it,
  `2026-12-26-bitemporal-milestoning.md`. The day is then part of the delivery's id, and the same files for another day
  need no `--request`.)
- **No clock:** `now()` and `today()` are refused in a barrier as in a view; a "today" is a parameter of the command.
- **While it does not hold,** a triggered refresh is skipped: the load says the ingest waits, prints the rows its
  barrier was given, and can still end with 0, since a held ingest is not one left behind. A `refresh` by hand obeys the
  barrier too, and ends with 1. A barrier that cannot be evaluated is an error.
- **The break glass.** The user: "Refresh run by hand I think needs a break glass". `refresh --ignore-barrier` lands the
  ingest's views though its barrier does not hold, over the newest batch each feed has landed, as a refresh with no
  barrier reads, and each view's record says the batch was forced. A trigger never forces.

## Step 5: watermarks for readers (on the user's go)

**A watermark is a batch for each ingest, written down.** An `Availability` names the ingests of one picture, and
optionally rules and a barrier. `publish` records a watermark when some ingest has a batch the last one lacks, the
barrier holds, every view in it is in step and no rule has a break at those batches; a query then reads every dataset at
it (`->forWatermarkId('trades::EndOfDay#7')`). The order is `load`, the refreshes it triggers, `check`, `publish`. Its
detail is written on the user's go.

Four things must hold, and the rest follows from them:

1. *A read at a batch shows the table as it stood then:* its rows, and each row's `LAKE_IN_ID` and `LAKE_OUT_ID`
   as they were. Every row such a read gives was open at that batch, so its `LAKE_OUT_ID` reads 999999999,
   whatever has closed it since, and `latest()` gives the same rows whenever it is run. Asked of step 2e's read.
2. *A rule is judged by a query at the watermark:* `publish` runs each rule as a reader at the watermark about to
   be published would. Its verdict is about exactly the rows such a reader gets, whatever lands meanwhile.
3. *A view in a watermark was computed from that watermark's batches.* For each view of an ingest it names,
   `publish` checks, in SQL, that no dataset the view reads has landed a batch after the one the view's record
   names and up to the one about to be published, its own ingest's among them; otherwise it publishes nothing and
   names the view. An availability names the ingests of every view its views read through, or is refused by name.
4. *One availability publishes one watermark at a time:* `publish` holds a lock of the availability's own, kept as
   the loader keeps an ingest's. Two at once take turns on Postgres; on DuckDB the second is refused at once.

## What it will not do

- **Run anything by itself.** Whoever runs a command is the caller and signs in as `load` does. Upstream's
  `evaluationUser`, `compute` and the `Compute` element, `batchAttributes` and the three generators, notifications,
  `asReproducible` and `reproducible: true`, and an availability's tests are each refused by name.
- **Rebuild an incremental view whose function changed, or change a view's table once it is made:** a view whose
  columns, key or write mode have changed is refused by name (step 2, point 8).
- **A function that reads the clock** (`now()`, `today()`), or draws a value afresh: refused by name on every target,
  since run again it would give other rows. **One that asks who is querying** (`currentUserId()`), itself or through an access point or
  function it reads: refused by name, since a view is computed once and stored, and cannot mean the reader.
- **Settle a tie.** A function that picks rows by an order which ties leave open, as the newest row where two have one
  time, can give other rows run again. Its author makes the order total, as the example does. Lite cannot tell.
- **A view with parameters, one over classes, one that reads itself** through views or access points (refused when the
  model is compiled, naming the loop), **one that reads a table that is no dataset or a dataset on another target, and a
  function lite cannot write as one query:** each refused by name.
  *Amended 2026-12-27:* one over classes is taken; one that gives a tree or whole objects is still refused
  (`2026-12-26-any-query-as-a-view-or-a-product.md`).
- **Databricks,** which gets its views with its loads. Business time, which no dataset has yet. **Watermarks on
  live tables,** a browser's or Deephaven's, which keep current rows only.

## The proof

On DuckDB and Postgres with every pull request, on Snowflake every night and before a landing. **`refresh`:** a view
lands what a file with its function's rows would land, on the same tables, counts and record.

- Append only: an incremental view holds each incoming row once. Incremental by key: `LAST_QUOTE` and the same view
  as a snapshot hold the same current rows after every batch.
- A snapshot, compared and overwritten: after every load and refresh the view holds what its function answers as a
  query, and read as of each of its batches, what the function answers as of the batches that batch's record names.
- Partitions, with each: a view holds its function's rows within the partitions it gives, and any other as it was.
- A delete mark. Each refusal by name: a snapshot into `AppendOnly`, an empty snapshot without its flag, one key
  twice, the clock, `currentUserId()`, a view that reads itself.
- What a view's delivery adds: two loads between two refreshes; a load landed in the middle of a refresh is in the next
  one; the same refresh twice lands once, and where one view is behind every view of its ingest lands, a current one
  changing no row unless it overwrites; a changed function or delete mark lands a new batch, a changed key or write mode
  is refused; one that
  breaks leaves no rows; two at once land no row twice; a view over a view, and across two ingests.
- Speed, in the pull request: an incremental refresh after one more batch within 1 s at 100 million rows on DuckDB,
  3 s at 10 million on Postgres and 15 s at one billion on Snowflake.
- A browser's live tables: after each batch a view holds what its function answers. Deephaven: a view is read from a
  second session,
  ticks, is made again by a restart, and one that fails is refused by the queries that read it, no others.

**The trigger:** a load of an ingest leaves the marked ingests whose views read it current, a view of a view among them;
an unmarked one is untouched. A view that fails leaves the load landed and the run ending with 1; the same command again
lands nothing, brings that ingest up and ends with 0. An ingest whose views read its own delivered datasets is refreshed
once a run. Marked ingests whose views read each other's: the run lands its own work, names them and ends with 1.

**An ingest's barrier, when it is built:** each example above over batches that make it true and false, on every history
target; an ingest never refreshed, for which every landed batch is new and a feed that has landed nothing has none; an
ingest of two views held until both feeds have landed, though one view reads one alone; a landed delivery given again
with another document, refused by name; a document that does not fit its
ingest's class, or comes where none is named, refusing the load; a `refresh` by hand that ends with 0 for a current
ingest and 1 for a held one, and with `--ignore-barrier` lands it and records that it was forced; the clock refused by
name. **Watermarks:** each of step 5's four conditions, by a test that fails without it.

**Tests whose answer moves** are those that say a view or `|incoming` is refused (`LakehouseIngestTest`,
`IngestAccessorTest`). Each goes to the user with its pull request.

## The choices, each marked

The lead session put this flow to the user on 2026-12-24, and its open choices again on 2026-12-25. **Agreed** is by
their words, the last quote at the top where none is given; three of 2026-12-25 are proposals of their own ("what do you
think"), which this text puts back to them. **Follows** is from "almost identically to ingest". **Not spoken to** is
built as recommended unless they say otherwise, as they were told.

- **Agreed: the flow and its order,** with `refresh` and then the trigger built now, and nothing running in the
  background, at the cost said under the flow.
- **Agreed: a load triggers only the ingests marked `autoTrigger`.** Downsides: a load takes as long as its marked
  views, and a view that fails leaves the load landed and the run ending with 1.
- **Agreed: a view reads the last batch each source has landed, whether or not a watermark has it.** Downside: a batch
  that a rule then holds back from readers is already in the view; the corrected batch takes it out of a snapshot view,
  and of an incremental one only for the keys it brings again. Not chosen: `refresh` reads at a watermark.
- **Agreed: a failing rule holds the watermark, never the load.** Downsides: readers who name no watermark still see
  the batch, and a rule with a break holds every later watermark until a corrected batch lands.
- **Agreed: a view reads datasets its deployment has landed on the same target, not any table,** since a table lite
  did not load has no batches. Put to them as "Views over tables lite did not load: refused in the first version
  unless you want them." Their answer: "6 refuse". *Amended 2026-12-27:* the rule for a data product too, and an
  invariant (`AGENTS.md`, invariant 9).
- **Follows: what an incremental view has "not read yet" is kept in its own batch records and nowhere else.** Downsides:
  a key leaves it only by a delete mark; it does not see a row that a milestoned source closes; a changed function or
  delete mark applies from the next batch, the rows before staying as they were; a row that comes late, no newer than
  the one kept, replaces it until step 2f's "the highest version wins"; a function that passes its incoming rows on is
  refused once two batches bring one key between two refreshes, its ingest's views waiting, until it keeps one row of
  each key.
- **Follows: a view that gives a snapshot keeps history only where it is declared `BatchMilestoned`;** any other is
  refused by name on a history target. Downside: legend-studio's guide example needs that word on its two views.
- **Not spoken to: a view reads each other ingest as of a named batch, written in its record.** Downside: a slower
  read of a milestoned table's current rows on Postgres. Not chosen: the rows as they are, which as tried lets a view
  hold rows its record does not name; or holding each source's lock, which makes every load of a source wait.
- **Not spoken to: an incremental view is for a history target alone.** Downside: a model with one does not deploy
  to live tables, a browser's or Deephaven's, which keep no batches to read.
- **Agreed, 2026-12-25: a barrier is a function of the newest batch of each feed, answering a Boolean.** "4 barrier we
  can start with latest". Downside: if Tuesday's trades land before Monday's prices, Monday is never a picture. Not
  chosen: every landed batch, as upstream's test relation has.
- **Agreed, 2026-12-25: the views of one ingest land together or not at all, and its barrier is asked once of the
  ingest** (their words: step 4). Downsides: a view waits for a feed it does not read unless it is in an ingest of its
  own; a current view lands with the others, changing no row unless it overwrites (`OverwriteOnSnapshot`), which is
  then written again in full; a changed function, or a view added to the ingest, waits for the barrier as a new batch
  does; one view that fails undoes the others; ingests whose views read each other's views cannot be triggered. It
  turned round this page's "asked of each view".
- **Agreed, 2026-12-25: a batch's extra data is a document of a modeled class, kept in the batch's record** (their
  words: step 4). *Where the class is named, recommended and put to them with this text:* on the feed's ingest, in
  upstream's own field `batchAttributesType`, so a document that does not fit is refused as its batch lands. Downsides:
  a register row for what that field means here; a barrier still says which class it reads, feeds being free to name
  different ones. A mistyped document that fits its class is not corrected once its batch has landed: the delivery given
  again as a new one (`--request`) lands a batch of its own, which on an append-only feed adds its rows again. *Or*
  only where a barrier reads it: no field on the ingest, and a wrong document is found after its batch has landed, in a
  record that is never edited.
- **Agreed, 2026-12-25: a `refresh` by hand obeys the barrier, and has a break glass** (their words: step 4). Downside:
  a forced batch is a picture its barrier did not allow, and the views and watermarks that read it take it in; its
  record says so.
- **Agreed, 2026-12-24: a view with partitions is all there is only within the partitions its rows hold.** Put to them
  as: within the partitions a refresh's rows cover, a row the function no longer gives is closed from that batch on;
  only a partition it gives no row of stays as it was; a view with no partitions closes everything gone. "6 makes
  sense". Downside: a partition the function stops giving stays in the view as it was.
- **Agreed 2026-12-26: a triggered view whose right answer is empty** (step 3; found by this page's review). The model
  says it: a tag on the ingest says the least share of a table's rows that a full load or a refresh leaves
  (`lake::landing.keepAtLeast`), and `0%` that it may be empty. "instead of 50% hard coded maybe a tag value or something
  that let's users choose the threshold including empty?", then "Yes to all, and we want to close the gaps you found too
  please" to it as a tag (the register's `ingest-keep-at-least` has all that was put to them). Downside: a genuine big
  drop is stopped until somebody allows it for that run (`--may-be-empty`). Not taken: that flag passed on to the
  refreshes of a run, which every load that can trigger such a view would need; and a view's empty snapshot landing with
  no flag, by which a mistake closes all its rows in silence.

## Tier and landing

This page lands on the user's word. Each pull request is tier 2 with `Design:` this page. **Built now, `refresh`,** in
order: (a) a view typed by its function, what it may read, the loops and the refusals, and `load` passing views by;
(b) `refresh` on DuckDB and Postgres, views that give a snapshot, on step 2e's read as of a batch; (c) incremental
views; (d) Snowflake, with `run-cloud` (not BigQuery: step 2's table); (e) a browser's live tables; (f) Deephaven's
loader. No pull request lets a triggered view be empty before the user's answer on it (given 2026-12-26: the list
above). **Then the trigger:** `autoTrigger` read and written, and a load that goes on, through the phase's door for
commands. **Each on the user's go:** an ingest's barrier, with a batch's document and the break glass; then
watermarks, after step 2e and the data quality page. New register rows, each ruled by the user before it lands: how
lite runs a view; the two `incoming` qualifiers; `autoTrigger`; `barrier`, `batchAttributesType` and a batch's
document, `--ignore-barrier`; the availability element, `publish` and `forWatermarkId`. Amended:
`ingest-function-dataset`, `ingest-accessor`, `history-target`, `deployment-element`, `lakehouse-ingest-grammar`.
