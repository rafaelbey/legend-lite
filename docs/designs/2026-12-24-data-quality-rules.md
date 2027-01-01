# Data quality rules, checked when the model is compiled and run as ordinary queries (2026-12-24)

**Signed off:** the user, 2026-12-26: "For data quality we should just do whatever we think is actually correct and most
useful for users"

Step 7 of phase 6 (`docs/designs/2026-12-22-lakehouse-end-to-end.md`). What was decided, 1 to 6, is at the end.

## The problem

Lite reads all three kinds of rule, as text and as JSON, and keeps them. Nothing checks one: a model whose rules name a
class, a mapping, a table and a column that do not exist compiles, and answers queries. Nothing runs one: no entry point
takes a rule, not the planner, not the server, not Query or DataCube.

**The queries themselves nearly all work already, and give legend-engine's answers.** Measured on 2026-12-26, on `main`
at `7bc75b66`, with probes that are not committed: legend-engine 4.145.0 ran rules of all three kinds on its own DuckDB,
and lite ran the queries upstream's generator writes for them, written by hand, on DuckDB and Postgres. Of 30 runs, 24
gave the same answer on DuckDB, digests included. Over five trades (2 and 4 with a quantity of zero or less, 6 with
none, 3 with no desk) and a copy of them (2 changed, 4 and 6 gone, 5 added), before what is decided at the end:

| The rule | legend-engine's answer | Lite's, by hand |
|---|---|---|
| on a class, `$this.qty > 0` | trades 2 and 4, as JSON, each with its defects | the same, and 6 too as decided in 3; **refused on Postgres** |
| on rows, `row\|$row.QTY > 0` | rows 2, 4 and 6 | the same |
| on the whole table, `rowsWithEmptyColumn(~DESK)` | row 3, and not 4, whose desk is an empty text | the same, the helper written out |
| those two at once | 2, 4 and 6 for one, 3 for the other, each row with its rule's name | the same |
| a comparison with the copy, by key | 2 changed, 4 and 6 only in the source, 5 only in the target | the same |
| comparisons with no keys, with a key that is missing, by a digest column of the rule's own, and of dates, date-times, Booleans, decimals and Floats | their breaks | the same |

The 6 that differ:

- **A row's logical id** (3 runs). `DQ_LOGICAL_DEFECT_ID` is a digest of the text of the row's values, and lite writes a
  date-time, a document and a very large or small Float (1e20, 1e-6) as text its own way.
- **The count of all breaks beside the first rows** (1). legend-engine has both, and its SQL generator refuses them
  together. Lite answers both in one query, for several rules at once.
- **A required value that is missing, where a constraint asks for it,** `$this.qty->isNotEmpty()` (1). legend-engine's
  run starts its answer and breaks off ("Property of multiplicity [1] can not be null"). Lite answers trade 6, with its
  defects (decided, 3).
- **Two Floats a rounding error apart,** 0.30000000000000004 and 0.3 (1). A break in legend-engine and none in lite,
  whose `round` sends an exact half to the even neighbour, as Pure's does (register row S422).

What lite lacks:

- **A checked fetch on Postgres,** and so every rule on a class: refused by name, for a list that is empty. With one
  small change put in to try it, and taken out again, Postgres gave DuckDB's answers.
- **The defects of an object below the rule's own,** where that object's class has constraints: refused by name on
  Postgres and Snowflake.
- **A Binary column:** "no SQL type for Pure primitive BYTE". legend-engine cannot compile a rule over one.
- **The 15 helper functions rules are written with:** refused by name.

Everything else was planned for Snowflake too, and nothing was refused; none of it was run there. So step 7 needs no new
way to compute anything. It needs the rules checked, the step that writes a rule's query, a place to ask for it, the 15
helpers, and a checked fetch on Postgres.

## What upstream publishes (read, not recalled)

legend-engine 4.145.0, the pin: `legend-engine-xts-dataquality`. legend-studio at `d0dd7ee`:
`legend-extension-dsl-data-quality`. All three kinds are elements of `###DataQualityValidation`.

- **`DataQualityValidation`, on classes.** It declares a class, some of its constraints, the properties to show, a
  filter, and where it runs: a data space's execution context, or a mapping and a runtime. Its query: the class's
  objects, filtered, then only those that break one of the constraints it names, fetched checked. A run answers JSON:
  each such object with its defects. A rule may name no constraint, and the generator then writes no such step
  (`generateConstraintsNegatedORQuery`): a run answers every object the filter keeps, clean ones too (decided, 2).
- **`DataQualityRelationValidation`, on a relation.** It declares a query, and rules: a name, a description, an
  assertion and a type. A row rule (`ROW_LEVEL`) is the query's rows where the assertion is false. A rule on the whole
  relation, the default, has an assertion that must end in `assertRelationEmpty(~[columns])`, whose rows are the
  breaks, or in `assertRelationNotEmpty()`, which gives one row when there are none. Several rules are one query,
  their rows one after another, the columns in the order of their names and a rule's missing ones empty. A run
  answers rows: the breaking rows, with `DQ_RULE_NAME`, `DQ_LOGICAL_DEFECT_ID` (an MD5 of the text of every value in
  the row and of the rule's name) and `DQ_DEFECT_ID` (a random id).
- **`DataQualityRelationComparison`, of two relations.** It declares a source and a target query, keys, the columns
  to compare, a strategy (`MD5Hash`, the only one) and `expectedMatch`. Its query: each side's MD5 digest of the
  compared columns, a full join on the keys, and the rows whose digests differ. A run answers rows: both sides' keys,
  `DIGEST_SOURCE` and `DIGEST_TARGET`, and both sides' compared values where the request asks for them
  (`includeColumnValues`). Each side may name a runtime of its own. With no columns named, every column is compared;
  with no keys, the join is on the digest itself.
- **A rule fails only in that its run has rows,** and a rule on a class that names no constraint always has them
  (decided, 2). Upstream runs one from an HTTP request (`pure/v1/dataquality/execute` and `…/reconciliation`), and
  legend-studio shows the rows in a grid, with a limit on how many. A caller can pick rules by name, ask for the count
  of all breaks (`DEFECT_COUNT`), and run the rule's query alone.
- **Not public:** what a failing rule does to a load or a view; where breaks are kept (`persistenceStrategy` is in
  the grammar, and no kind of it is public); what `expectedMatch` does (it is declared, and nothing reads it); what
  runs a rule on a schedule. Where lite has to answer one of these, the answer is lite's own, a register row the user
  rules.
- A relation rule or a comparison can also hold test suites (data, and the breaks expected as JSON).

## The rulings it rests on

- **The signed page:** step 7 is "Data quality rules, run as ordinary queries".
- **One road** (G1), **the database does the work** (G6) and **the execution tenet**: a rule's rows come from one
  query, planned and run like any other. Java writes the query and computes nothing.
- **Check what is asked** (`docs/decisions/check-what-is-asked.md`): a compile checks every rule; a query checks only
  what it reaches, so a model with a broken rule still answers the queries that do not touch it.
- **Upstream fidelity:** what a rule means is what upstream's generator makes of it (`dataquality.pure`,
  `datarecon.pure`, read at the pin). That generator is Pure; by the world-map tenet lite's is Java designed from it,
  which arranges shapes and computes no value.
- **Where things run:** a model through a data space, a table on a deployment (the user, 2026-12-22).
- **From anywhere, as the person asking:** a load is a word of the server's program and a call, of the program, Python,
  a page or lite's server (`docs/designs/2026-12-25-load-and-refresh-from-anywhere.md`). And what a server does on
  DuckDB the browser's own DuckDB does too (the user, 2026-12-26: "everything server does should be able to be done in
  browser duckdb").
- **No fallbacks:** what is not built is refused by name.

## The approach

**One new mechanism: the rule's query.** Given a rule, lite writes the query upstream's generator would, as Pure, and
hands it to the compiler as if a user had typed it. Nothing existing can do this: the only step that turns an element
into queries is the normalizer, for mappings.

```
###Lakehouse
Ingest trades::Trades Snapshot<CSV> writeMode=BatchMilestoned
[ TRADES( ID: Int, QTY: Int, DESK: Varchar(20) ) pk=[ ID ]; ]

###DataQualityValidation
DataQualityRelationValidation trades::TradeRules
{
   query: |#I{trades::Trades.TRADES}#->latest()->select(~[ID, QTY, DESK]);
   validations: [
     { name: 'quantityIsPositive'; assertion: row|$row.QTY > 0; type: ROW_LEVEL; },
     { name: 'everyTradeHasADesk'; assertion: rel|$rel->rowsWithEmptyColumn(~DESK)->assertRelationEmpty(~[ID]); }
   ];
}
```

```
java -jar server_deploy.jar check --model trades/ --deployment trades::OnPostgres --rule trades::TradeRules --rows 10
rule,breaks
quantityIsPositive,3
everyTradeHasADesk,1

DESK,DQ_LOGICAL_DEFECT_ID,DQ_RULE_NAME,ID,QTY
FX,fbe89212b7177108a8ab3e46a6be2a4d,quantityIsPositive,2,-5
RATES,dfc0bbd03f80815da888344f53c8c8a2,quantityIsPositive,4,0
FX,351613850f42230bed1801f0d8e5f5f4,quantityIsPositive,6,
,8797b2b01a8f8ae32893bb5786d83909,everyTradeHasADesk,3,
```

This is what it prints over five trades, 1 (10, RATES), 2 (-5, FX), 3 (7, no desk), 4 (0, RATES) and 6 (no quantity,
FX). Before it was built the rows came from one run each of legend-engine, on DuckDB, and of lite's query by hand, on
DuckDB and Postgres: all three gave these. The ids are lite's own (decided, 1), the same on both; the first is what
`printf '\x1e\x1f\x1d%s' DESK FX DQ_RULE_NAME quantityIsPositive ID 2 QTY -5 | md5sum` gives. The second rule shows the
ID alone, so its row has no quantity. `trades::OnPostgres` is the deployment of the signed page's example. (Amended
2026-12-26, as the command was built: the query names its columns. A deployment's table has the batch columns too,
`LAKE_IN_ID` among them, so a rule over all of its columns shows them, and digests them, as it does any other.)

- **A rule is checked** by edition, as every element is (`docs/decisions/check-what-is-asked.md`). Legend-engine's
  edition checks at compile all that its compiler checks (`DataQualityCompilerExtension`, `DataQualityValidationUtils`):
  the class and the tree's properties are there; a query and an assertion are one statement each, and the query gives a
  relation; a row rule's assertion takes one parameter, the row, and gives a Boolean; any other takes the relation, as
  `rel`, and ends in one of the two `assert…` functions; a rule's names are not repeated; a comparison's keys and
  columns are on both sides and named once, and a digest column of its own is on its side. It does not check a tree's
  constraints: its compiler drops a name the class does not have (`resolveNodeConstraints`), and the rule runs without
  it (decided, 2). Lite's edition checks all of those and, at compile too, that each constraint a tree names is the
  class's, and what upstream refuses only when it writes the query, a constraint on a nested property for one;
  legend-engine's edition refuses both when the rule is first run. What lite has not built ("What it will not do") fails
  no compile in any edition: it is refused by name when the rule is run.
- **Where it runs.** A rule on a class runs where it says: its data space's execution context, or its mapping and
  runtime. A relation rule or a comparison whose query ends in `->from(…)` runs there. One that reads datasets or
  access points (`#I{…}#`, `#P{…}#`) names no place, and runs on the deployment its caller names, as any query over a
  table of the Lakehouse does (register row `deployment-element`). Two places, or none, is refused by name.
- **Who asks.** One operation of the compiler, on every host as `query/plan` is, takes a rule's name, the deployment
  where one is needed and how many rows to show, and gives the rule's query. Whoever asked plans and runs it as any
  query, as themselves: no second runner. `check` is that call by name: a word of the server's program beside `load`,
  and a function of Python's and of a page's code. The word prints the count of breaks of each rule, then the rows asked
  for, as CSV, or as JSON for a rule on a class, one object a line. It ends with 0 when no rule has a break, 1 when one
  has or the run fails, 2 when its command line is wrong, and it signs in as `load` does. A page and Python can check
  wherever they can run a query: the browser's own DuckDB and Python's now, Postgres and Snowflake with the page that
  lets a query run there as the person asking (the user, 2026-12-26: "we want to close the gaps you found too please").
- **What it asks of the database.** A relation rule, or a comparison, is one query for the counts and the rows together
  (tried on DuckDB and Postgres). A rule on a class is two: its count, then its objects. Which rows are shown is the
  database's choice, as under upstream's limit: nothing sorts them.
- **A comparison** digests each row as upstream does, and counts the rows of both sides, in one database, by their keys
  and digest (decided, 4 and 5). Its rows are upstream's, with both sides' compared values beside the digests, so that
  they say what changed, and how many rows each side has. A Float's text is upstream's, 16 digits and a power of ten,
  each worked out once in a column of its own. The digests are legend-engine's, but where two scales are brought to one;
  the SQL is 3,882 characters where upstream's makes it 17,784; and 1,000,000 rows took 0.4 s and not 1.4 (DuckDB).
- **The 15 helpers** (`rowsWithEmptyColumn`, `rowsWithValueOutsideRange`, `rowCountGreaterThan`, `relationEmpty`, the
  two `assert…` and the rest) become platform functions with upstream's signatures, verified against the pin, and but
  for one its meaning (decided, 6).
- **Where rules meet the Lakehouse.** After a load: a rule over `#I{…}#->latest()` judges the current rows, and with
  `->forVectorJSON(…)` (step 2e) the rows as of a batch. On a data product: a rule over `#P{product.accessPoint}#`.
  On a materialized view (step 4): it is a dataset, read the same way. A comparison holds a dataset against its
  source's table, or a view against the query it was made from.
- **The apps,** later and only if asked: Query and DataCube list a project's rules beside its tables, and a rule opens
  as the grid of its breaks, on the deployment or the data space it runs on, since its query is an ordinary one. The
  demo shows each rule's count after a load. The first pull requests build none of this.

## What it will not do

- **Stop a load or a view** (agreed, below), or run by itself: what calls `check`, and when, is the page on views and
  availability's (`docs/designs/2026-12-24-materialized-views-and-availability.md`).
- **Keep breaks anywhere:** `persistenceStrategy` stays refused, as it is today and as the open-source engine refuses
  it, having no kind of it. A caller keeps the rows it is given.
- **`DQ_DEFECT_ID`** (decided, 1), **or the count of a rule on a class that names no constraint** (decided, 2).
- **In a comparison:** two sides in two databases, as lite refuses any query across two (register row S12);
  legend-engine runs one, by carrying the first side's digests to the second side's database (tried on two DuckDB
  files). A Binary column. And `aggregatedHash: true`, one digest for a whole group of rows, whose order upstream's own
  note says its SQL does not keep. Each is refused by name when the comparison is run; two columns whose types never
  compare, sooner in lite's edition (decided, 4). `expectedMatch` is kept and changes nothing, as upstream.
- **A rule whose query takes parameters,** and so a rule on a class with business or processing dates: refused by
  name. **A rule's test suites** stay read and are not run.
- **Upstream's other requests:** profiling a relation, suggesting rules, sample values, a query's row count.

## The proof

- **Checked:** the models upstream's own compiler test accepts and refuses (`TestDataQualityCompilationFromGrammar`),
  accepted and refused the same by a compile in legend-engine's edition; a broken rule fails a compile and no query that
  does not reach it; a constraint the class does not have, one on a nested property, and compared columns whose types
  never compare, each fail a compile in lite's edition, and in legend-engine's the first run of the rule.
- **Run, on DuckDB (a server's, Python's and the browser's own, by one shared case) and Postgres with every pull
  request, and on Snowflake with its label:** the 30 runs above, legend-engine's answers the expected ones, and each
  that differs naming its register row; and for each kind, nothing when the data is clean. For what is decided: two ids
  for two rows whose values read as one text; a rule on a class with no constraint refused by `check`, its query
  answering every object; trade 6 a break of `$this.qty > 0`; `1.00` against `1.0000` none; a target loaded twice, by
  key, by a key that may be missing and with no key; source {A, B} against {A, A, B, B} under one key, two breaks, each
  one row against two; {A, B, C} against {B, C}, one break; {A, B} against itself, none; zero not negative.
- **On a history target:** after a load a rule over `latest()` sees a bad row; after the corrected batch it does not.
- **The command:** its three exit codes, its counts, its rows, and each refusal by name.
- **Speed:** over 1,000,000 rows on DuckDB, written by hand, a row rule's count took 10 to 15 ms, and a comparison of a
  decimal column 0.22 to 0.27 s, by key or with none, and of a Float column 0.37 to 0.44 s. Those are the target; each
  pull request shows its own beside them.
- **Tests whose answer could move:** none found. No model in the repository's projects holds a rule; the parser's
  fixtures do, and are only parsed. Any that a compile newly refuses goes to the user with its pull request.

## Agreed already

**A failing rule stops no load and no view.** Put to the user on 2026-12-24 as "What a failing rule does: it holds the
watermark, never the load. Bad rows are in the table until a corrected batch arrives", and agreed ("Agree on everything
for matview/barrier except (3) … (5) …", two other points). A load lands, `check` runs after it, and what holds readers
back from a bad batch is a watermark, which a rule with a break holds (step 6, the views page's "Agreed" list).

## Decided

1 to 3 stand as recommended to the user. The logical id in 1, the second half of 3, and 4 to 6 came from the runs since,
by the measure of the user's answer. Each of the six is a register row and holds in every edition: 2 to 6 are bugs of
legend-engine's (a rule that checks nothing, a run that breaks off, amounts compared as texts, rows matched with the
wrong ones, zero called negative), and 1 is the form of lite's own answer.

1. **What a run gives:** for each rule the count of all its breaks and, when asked for, up to that many of the rows, as
   upstream shapes them but without `DQ_DEFECT_ID`: that id is random, so nothing can be looked up by it (and G10), and
   upstream's own second shape leaves it out too. The rows alone would send a million rows for a million breaks, or with
   a limit hide how many there are. **A row's logical id is lite's own:** the MD5 of the text a comparison digests, the
   rule's name in it as one more column, `DQ_RULE_NAME`. In the order of the names it is each column's name and its
   value, three control characters before each (U+001E, U+001F, U+001D: upstream's, unseen in its source); a missing
   value is left out with its name. Two different rows are two texts, but where a value holds those three itself.
   Upstream's id runs the bare values together: row 1 with a quantity of 0 and row 10 with none, both of FX, are one
   text, `10FX`, and one id. Downsides: a tool that reads `DQ_DEFECT_ID` finds none, and breaks kept from legend-engine
   do not match by id.
2. **A rule on a class that names no constraint, or one its class does not have, does not pass in silence.**
   legend-engine accepts both and then checks nothing: over five valid trades each of the two rules answered all five,
   with no defect. A name the class does not have is an error: when the model is compiled in lite's edition, and when
   the rule is first run in legend-engine's, whose compiler accepts it (a bug of legend-engine's, under the user's rule
   of 2026-12-24: "we should fix bugs in engine"). A rule that names no constraint is refused by `check`; its query is
   still upstream's, so an app shows what legend-studio shows. Downsides: a model that legend-engine runs with a
   misspelt name is refused here until the name is put right; a rule written only to list objects is not counted.
3. **A missing value breaks a constraint, and stops no run.** Where a constraint asks for a required value that is
   missing, legend-engine reports success (HTTP 200), starts its answer and breaks off in the middle, so one such row
   loses the answer for every other. Lite answers the object with its defects, as its checked fetch does today. **And
   trade 6, which has no quantity, breaks `$this.qty > 0` too:** legend-engine keeps an object only where the constraint
   is false, and lite also where it cannot be told, as both do for a rule on rows (tried on DuckDB and Postgres).
   Downside: such a rule finds more objects here than there.
4. **Equal amounts at two scales are no break, and types that never compare are refused.** legend-engine compares texts,
   so `1.00` and `1.0000` are a break there. Lite writes both at the wider scale first (tried on both databases: only
   the amount that changed was left). Two columns lite's `==` never compares, a text and a number or a Float and an
   exact number, are refused by name: at compile in lite's edition, at the first run in legend-engine's.
5. **Every row is counted on both sides.** legend-engine joins the sides by key, so each row meets every row of its key:
   a target loaded twice shows no break, and a table compared with itself, two rows under one key, shows two. Lite
   counts the rows of each key and digest on both sides: where the two counts differ is one break, which says both. A
   row on one side only is shown beside one of its key on the other side only, in the order of their digests, as changed
   (with no keys, alone). Where a key is on one row a side, the breaks are legend-engine's. There is no join, so every
   key may be missing, where Postgres refuses legend-engine's query. 1,000,000 rows a side took 0.22 to 0.27 s on DuckDB
   where few differ (upstream's 0.21 to 0.29), and 0.41 to 0.46 where all do (0.22 to 0.31).
6. **`rowsWithNegativeValue` gives the rows below zero.** Upstream's gives those at zero too.

## Tier and landing

This page lands on the user's word. Its pull requests are tier 2, each with `Design:` this page, on DuckDB and Postgres,
in order: (a) rules checked at compile, and the helpers; (b) the relation rule's query, the entry point and `check`; (c)
rules on classes, with what a checked fetch lacks today: all of it on Postgres, and on Snowflake the defects of an
object below; (d) comparisons. `run-cloud` on (b) to (d), since MD5, a number's text and a checked fetch are each
database's own. Six new register rows, 1 to 6 above, each with the pull request that builds it.
