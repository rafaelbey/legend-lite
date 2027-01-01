# Deploy makes every table, view and function; people and teams make none (2026-12-28)

**Signed off:** the user, 2026-12-28, for the accounts and for who makes what: "I really like the access design", asked
whether the page should say that deploy creates and owns everything, users create nothing lasting, queries and loads run
as the user, and a separate account handles access. And the same day, "Yes", asked "Are you OK with leaving the lock and
record tables as they are, and with deploy refusing any data product change except new logic or new columns at the end?"
And on 2026-12-29, "Yes", asked "Should a data product with columns that aren't fixed be a compile error once a deployment
includes it, with deploy refusing as a whole when the database can't run one?"
And later that day, "Yes merge part 1 and add both fixes to part 2", asked "Shall I merge part 1 now, and add both fixes
to part 2?" after being shown the two that the section "A table only grows" below holds: deploy adds a new optional column
to a table that already has data, and refuses other changes with a message saying what to do; making a column longer could
come later; a view that lite cannot run is a compile error, as already decided for data products.

Asked for by the user, 2026-12-28: "I don't want to do fake security or fake sense of not being able to see the data as
platform. But it would be ideal to: 1/ have platform least privilege as possible 2/ not have users be able to create
stuff so platform is locked down. 2 is more important than 1".

## The problem

- **The first load of an ingest makes its tables.** So whoever loads first needs the right to create, or the platform has
  to load every ingest once itself, and so handles a team's data.
- **Deploy makes only views and functions,** and fails where an ingest has not been loaded yet.
- **A deploy can take readers' access away.** Where a view's columns change in a way Postgres does not take in place, lite
  drops the view and makes it again, and whoever could read it no longer can.
- **A deploy touches access once.** Postgres lets everybody call a new function, so lite's deploy takes that away itself.

## The rulings it rests on

- The user, 2026-12-25: "Obviously some lakehouse service identity is going to create the views, users are not going to be
  able to create stuff". Loads have asked for a table only where it is missing since then
  (`2026-12-25-load-and-refresh-from-anywhere.md`, "What a person is granted"). This page finishes that, and amends it.
- **Plan only plans** (G4): deploy's tables are statements of its plan, from the one place that makes them today.
- The user, 2026-12-28: "the invariant is that only the entitlements service cans do any entitlements no matter what".
- The user, the same day: "I think we might want data products to always only be backwards compatible".
- The user, the same day: "1 schema will be for one 'app'".
- **No modes:** one rule on every database, a DuckDB file and a page's own DuckDB too.

## The accounts

| Account | May | May not |
|---|---|---|
| **Deploy**, the platform's, used only in a deploy | make and own every table, view and function in the platform's schemas | anything outside them |
| **Lite's server**, the platform's, always on | run what a person asks, as that person | read anything as itself |
| **A team's loading account** | read and write its own ingests' tables, read what its views read | make, drop, empty or share anything lasting |
| **People** | read what they are given | write, or make anything |
| **The entitlements service** | give and take away access, and nobody else does | nothing stops it from giving itself what it can give |

**What this does not hide.** Deploy owns the tables, so it can read them. What limits it is when it is used: a login that
lives as long as the deploy and that no person holds, and an alert on any read by it. What can be said truthfully: "The
platform does not read your data in normal use. Its deploy account could, and we would see it." The login and the alert
are the company's to set up; lite can do neither. The entitlements service can read and write whatever it can give others
the right to read and write, on every database, so it is alerted on too.

## The approach

1. **Deploy makes the tables,** then the views and functions, in one command: each ingest's and each materialized view's
   tables, and the schema's record, locks and dates. One that is there with the same columns and key is left as it is; with
   others it is refused by name, as a load refuses it today. Deploy never drops a table. It names each table in its schemas
   that no deployed ingest has.
   *Amended 2026-12-29:* one that is there and lacks a column of the model's is given it (the section below).
   - **A deployment that serves no data product** is a deploy of its tables alone.
   - **A data product that its database cannot run,** such as a full join on no equality on Postgres, refuses the whole
     deploy by name, before anything is changed, as today. Downside: an app's first load waits for its first deploy to
     succeed. Once its tables are there, a later deploy that is refused stops no load.
   - **BigQuery** gets its tables so, and nothing more is built for it: its data products are named in the answer as not
     deployed there. Databricks takes no load of lite's yet, since one there cannot be taken back whole, and so no deploy.
   - **A schema** is asked for only where it is missing. On Snowflake the entitlements service's account makes it (below).
2. **A load and a refresh make nothing lasting.** Where a table is missing they refuse and say what to do: "desk::Trades
   has no table TRADES yet: deploy desk::OnSnowflake first". Downside: trying lite on a DuckDB file takes a deploy before
   the first load.
3. **A data product only grows.** Deploying one again may change its logic and add columns. A column taken away, renamed or
   of another type is refused by name, on every database, before anything is changed, and so are other parameters of a
   function, or a view where a function was. A breaking change is a new data product, with access of its own. So no view or
   function that people read is ever dropped by a deploy. Downside: some changes that would break nobody are refused too, a
   wider decimal among them, since Postgres takes none of a view in place.
   - *Amended 2026-12-29:* **a new column may stand anywhere in the model, and one that moves is no change,** where this
     page had new ones last and refused one that moved. A product that shows a dataset whole gets its columns before those
     that lite adds, so with the old rule it could never grow. Lite reads a product by its columns' names. For whoever reads
     it by their places, in SQL of their own, each deployed column keeps its place on Postgres and Snowflake, and a new one
     goes last there. **On DuckDB the columns stand as the model gives them,** since a view there cannot be made from a list
     of columns that only the file knows: a reader's own `SELECT *` may find them in other places after a deploy, and one
     that names them does not.
   - *Amended 2026-12-29:* **a mistake in a first deploy** is held to the same rule, since lite cannot know who reads a
     product. The refusal says both ways out: a new access point beside it, or, if nobody uses it yet, the statement that
     drops the view or the function (`DROP VIEW desk__book.positions`, and on Postgres the type of a function after it), and a
     deploy after it. Which one is the owner's
     choice, and so is the cost: no deploy runs that statement, and whoever read it loses it until the entitlements
     service gives the right again. Downside: on Snowflake whoever drops a function that has other parameters looks up
     their types there first, since a plan knows the model's alone.
   - **What is wrong with the product itself is an error at compile,** once a deployment includes it: columns that only its
     rows can name, as of a pivot that does not list its values, since they could come, move or go on any day; two columns
     that are one name to a database; a function that answers no table. A query may have such a pivot still. Downside: its
     author lists the values, and adds each new one by hand.
   - *Amended 2026-12-29:* so is what is wrong with a materialized view itself, once a deployment lands it (below).
   - **A data product sorted by a column that it does not show** is refused by the deploy alone, on Postgres and Snowflake
     (`2026-12-29-lite-reads-a-product-as-it-is-deployed.md`). Which value its rows are ordered by is told from the statement
     that lite writes for the database, and a compile writes none of a data product.
   - These errors are lite's edition's, which holds every check (`docs/decisions/check-what-is-asked.md`). A model of another
     edition compiles as it does there, and its deploy is refused by name.
4. **No statement of lite's gives, takes or restores access.** Postgres lets everybody call a new function, which a deploy
   takes back itself today. An administrator sets it once instead, for deploy's account (`ALTER DEFAULT PRIVILEGES FOR ROLE
   ... REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC`), and a deploy that has a function to make is refused where that is not set,
   so none ever stands open. On Snowflake a view or a function replaced keeps what it was given (`COPY GRANTS`), and a
   deploy adds nothing.
5. **A Postgres function's columns** are those of a type of the function's own name, since Postgres gives a type a new last
   column in place and a function's own columns none. (*Amended 2026-12-29:* a type, where this page had an empty view
   beside the function, which people saw in their lists of tables.) A function that lite deployed before this has another
   form, which Postgres does not turn into this one: a deploy refuses it with the one statement that drops every function of
   the deployment, and whoever read one is given the right again after the next deploy.
6. **Lite prints the rights each account needs,** one list per ingest and data product, for the entitlements service to give.

## A table only grows, as a data product does

*Added 2026-12-29.* A deploy refused a whole app for a new optional column of an ingest, or a new column of a materialized
view, though adding it by hand worked. So:

1. **A deploy adds each column that the model declares and a table lacks,** wherever in its list the model writes it, on
   every database: a table is read by its columns' names. No row is read or changed.
   - **An ingest's new column has to be optional,** since the rows already there have nothing in it. A required one is
     refused, and told so: "declare it optional ([0..1])".
   - **A materialized view's new column may be required,** as a count or a sum always is and its author cannot say
     otherwise. The table takes it as one that may be empty. The view's definition has then changed, so its next refresh
     fills the column; the deploy's answer names each view to refresh. Rows closed before stay empty there.
   - **A view that reads `|incoming`** computes no row again: those it holds stay empty in the new column, and the answer's
     line says so.
2. **Everything else is refused,** as before: a column taken away, one of another type, another key, an ordinary table where
   the model keeps an Iceberg one. So is a longer text, for now, on Postgres and in Snowflake's own tables. On DuckDB, on
   BigQuery and in an Iceberg table a text has no length, and a longer one changes nothing. The words say what is wrong, what
   the model says and what to do, which is often a dataset of another name.
3. **A load or a refresh adds no column.** Where a table lacks one it is refused, and says which deployment to deploy first.
   One planned from the model as it was before is refused too, once the table has the new column.
4. **Every check of a deploy comes before its first change,** so that one refused leaves nothing half grown on a
   database that cannot take a change back: Snowflake, BigQuery, and a catalog of Iceberg tables. A Postgres database
   and a DuckDB file take back all of it.
5. **A load under way** while a deploy adds a column to its table lands whole, before the column is there or after; or it is
   refused, whole and by name. On Postgres the deploy waits for it.

**What is wrong with a materialized view itself is an error at compile,** in lite's edition, once a deployment that keeps
history lands the view, by naming its ingest or a data product that reads it. What only its database cannot do refuses the
whole deploy by name, before anything is changed.

| A view is not landed, because | Said at compile | Said by the deploy |
|---|---|---|
| its rows are a snapshot, and its write mode keeps no versions | yes | yes |
| it reads `\|incoming`, and is neither AppendOnly nor BatchMilestoned | yes | yes |
| its function does something besides giving its rows, as an assert before them | yes | yes |
| it calls a function that asserts something or changes a store, which only a test may | no | yes |
| its rows ask for the time or today's date, who is asking, a random number or a new identifier, told from the statement that lands them: one that they do not need is no matter | yes | yes |
| it reads itself, through functions and other views | yes | yes |
| it reads itself, or a table that no ingest makes, through a class | no: told of a class's tables, as its refresh is planned | yes |
| two of its columns are one name to a database, or one has the name of a column its history adds | yes | yes |
| it has no column that its ingest's delete mark reads | yes | yes |
| its ingest says how many rows a snapshot must keep, and it gives none | yes | yes |
| a column is a time of day, which no table of lite's keeps | yes | yes |
| a column is of another type that no table of lite's keeps, as its statement gives it | no | yes |
| a column's name is longer than its database keeps | no | yes |
| its database does not read it by one statement, or has no words for it | no | yes |
| lite does not plan it yet | no: a gap of lite's own fails no compile | yes |
| its database lands no views (BigQuery) | no | the view is left out, and the answer says so |

**What this costs, and what it does not do:**

- **A compile in lite's edition writes the statement of each view that a deployment lands,** as its deploy does. A model of
  60 such views, two in three of them a join with two computed columns, took 0.1 seconds to compile where it took 0.03, and
  half a second more in a process that has just started.
- **The first full load after a column is added writes one more version of each row,** once, though nothing in it changed:
  rows are compared by a digest of all their columns, and there is now one more. A view that reads `|incoming` over that
  dataset then sees them all again. A full load of 1 million rows into a DuckDB file, ten of them changed, took 5 to 6
  seconds before the column was added and after; the first one with it took 7, and the file grew from 40 MB to 73 MB.
- **No database is asked whether a column may be empty,** as before. A table made with a required column that the model now
  has as optional refuses an empty value as it lands.
- **A required column of a view that is still empty is read as empty,** in a query and through a class whose property must
  have one. As in SQL, what orders it (`$x.CNT > 1`) says neither yes nor no, so such a row is in no answer to that nor to
  its opposite.
- **Two deploys at once** make each other wait, or the later is refused and run again. Neither leaves a column out.

**The lock and the record stay as they are.** Loads of two ingests do not wait for each other today: Postgres and a DuckDB
file lock the ingest's row, Snowflake has a lock table for each ingest, and a catalog of Iceberg tables both for each. A
team that may load one ingest can write another's record in the same schema; a schema is one app's, so its teams trust
each other.

## Where the database enforces it, and where it does not

| | People and teams make nothing | Deploy gives no access |
|---|---|---|
| **Snowflake** | enforced | enforced, in schemas "with managed access" that another account owns |
| **Postgres** | enforced | a rule that lite keeps: an owner can always give access. It is logged, not stopped |
| **Databricks** | not proven: the test workspace has one login | a rule, as on Postgres |
| **Polaris** | not until Polaris takes our change: to save several tables at once a team needs the right to make tables in its own area | enforced: a right of its own |
| **A DuckDB file** | nothing: a file has no accounts | nothing |

- **On Snowflake the entitlements service's account owns the schemas,** since only a schema's owner, or one who may give
  access in the whole account, gives it there. So it can also make things in them, and drop a whole schema with all that is
  in it, though not one view of deploy's by itself. It is used only to give and take access, and alerted on as deploy is.
- **Nobody can stop a person from copying what they may read** to a place of their own.
- **A person who loads from a page** needs the loading account's rights, and so can change those rows by hand. For
  production the team's own account loads, and no person has its login.
- **On Postgres an administrator sets up the entitlements service once,** since only the owner of a thing, or one whom the
  owner's defaults name, can give access to it: `ALTER DEFAULT PRIVILEGES FOR ROLE <deploy> GRANT ... TO <the service> WITH
  GRANT OPTION`. Making the service a member of deploy's role would work too, and would let it do all that deploy can: not
  that.

## What it amends

- `2026-12-23-access-points-as-views.md`: a deploy makes the tables, before any load (its point 2 and "What it will not
  do"); a function's parameters stay (point 4); lite takes back no right, and none is lost (point 7).
- `2026-12-26-any-query-as-a-view-or-a-product.md`: a pivot that does not list its values is no data product that a
  deployment may include, where that page has it "read through lite, not deployed".
  *Amended 2026-12-29:* a view that cannot be landed stops its deployment's deploy, and lite's compile where the fault is the
  view's own, where that page has it stop "its own refresh and no load".
- `2026-12-27-iceberg-tables.md` and `2026-12-25-load-and-refresh-from-anywhere.md`: a first load makes no table.

## What it will not do

- No publish procedure that makes views for a platform that cannot read. It protects against little, since lite writes every
  view and every load, and it says more than is true. It can be added for one data product that must be hidden.
- No sign-in, no accounts and no alerts of lite's own.
- No change of a table that is there but a column added to it (*amended 2026-12-29*; until then, no change at all): no
  column made longer, renamed or dropped, and no key changed.

## What was tried, 2026-12-28

On the Snowflake test account, two roles, each with only the rights named:

| Tried | What it answered |
|---|---|
| A loading role with no right to create: a temporary table, stage, file format, view and function; the lock; an insert | all of them worked |
| The same role: a table, a transient table, a view, a function, a stage, a sequence, a task, a dynamic table, a schema | all nine refused |
| The same role: to empty, delete from, change, drop or share the table | all five refused |
| Deploy's role, in a managed schema it does not own: a table and a view; to share either | made; refused |
| A reader given the view alone | reads the view; the table is refused |
| Deploy replaces that view, with one more column | the reader still reads it |
| The schema's owner: to make a table there; to drop deploy's view; to drop the schema with deploy's table in it | made; refused; dropped |
| A right to give access in one schema only | "Unsupported feature" on this account |

Lite's own loads by an account that may make no table already pass on both: `whoeverMayMakeNoTableLandsInThoseThatStand`
(Snowflake) and `whoeverMayMakeNoTableLoadsIntoThoseThatStand` (Postgres).

And on Postgres 16, a view and a function that a reader may use, deployed again:

| Changed | What it answered |
|---|---|
| A view: its logic; a new last column | in place, and the reader still reads it |
| A view: a column in the middle, moved, renamed, taken away; a whole number made bigger, a decimal wider, a text longer | all refused |
| A function: its logic; a new last column | in place; refused |
| A function whose columns are an empty view's: a new last column | in place, and the reader may still call it |
| *2026-12-29:* a function whose rows are of a type: a new last column of the type, then the function again | in place; the reader's own views over it and prepared statements read on |
| A new function, before and after the setting of point 4 | everybody may call it; nobody but its owner |
| A function of an earlier form (`RETURNS TABLE`), made again in point 5's | refused |
| The entitlements service, no member of deploy's role: to make the setting of point 4; to give a reader deploy's view | both refused |
| The same, named in deploy's defaults with the right to give: to give a reader the view and the function; to insert | given; refused, having been given only the right to read |
| Prices loaded while Trades holds its lock for 3 s, in one lock table | 32 ms; a second load of Trades waited |

## The proof

- On Postgres, Snowflake and DuckDB: deploy on an empty database, then each load and refresh by an account that may make
  nothing. Every existing loading case runs so, not a few new ones.
- A load before any deploy is refused by name, and leaves nothing.
- A deployment with no data product gets its tables, and loads. One with a product its database cannot run is refused whole,
  with nothing changed. One with a product of columns that are not fixed does not compile.
- No statement of a deploy's plan reads a row of an ingest's table.
- *Added 2026-12-29:* load, grow, load, refresh and read, on every database that a deploy serves; each change that is refused,
  refused by the deploy and by a load, with every table as it was; a load under way as its table grows. Of the table of
  views above, each line that a compile says, said by the compile and by the deploy; and of the others, by the deploy alone,
  an assert that is called, a class, a long name and what lite does not plan yet.
- On every database: each change of point 3 that is refused, refused with nothing changed; each that is taken, taken with
  the reader's access as it was.
- *Added 2026-12-29:* a product that shows a dataset whole, a materialized view whole, more than the whole of one, and two
  joined, each as a view and as a function, grown by a column at the end, by one in the middle, and with one moved: read
  after each by the model before it and the one after, and by `SELECT *` in the old places where the database keeps them.
- No statement of any plan of lite's gives or takes access (a guard over every dialect's deploy).

## Tier and landing

Tier 2. Three pull requests, after DuckDB's loads into Iceberg tables: (1) points 1 and 2; (2) points 3 to 5, the errors at compile among them; (3) point 6.
The first two need `run-cloud`. The tests that load without a deploy change what they do first, not what they expect.
