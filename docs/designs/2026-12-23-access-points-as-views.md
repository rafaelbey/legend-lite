# Access points as views and functions (2026-12-23)

**Signed off:** the user, 2026-12-24: "Please spin up parallel sessions at Fable extra to do each of these things in
parallel now", asked "Shall I merge #473, open the time series change as a pull request, and start building the views as
recommended?"

Step 3 of phase 6 (`docs/designs/2026-12-22-lakehouse-end-to-end.md`). The user's words for it, 2026-12-22: "deploy data
product access points as views or udtfs (if they have parameters)".

## What it gives

Today only lite can read a data product's access points. After this, one command puts them in the database, and any tool
that speaks SQL reads them: a dashboard, a notebook, another team's job. (November's design,
`docs/DEPLOYMENT_DESIGN_2026_11_14.md` §9, called the command `install`.)

```
java -jar server_deploy.jar deploy --model trades/ --deployment trades::OnSnowflake

access_point,name,kind
trades::Desk.positions,TRADES__DESK.POSITIONS,view
trades::Desk.trades_at,TRADES__DESK.TRADES_AT,function
```

```sql
SELECT * FROM trades__desk.positions;                  -- no parameters: a view
SELECT * FROM TABLE(trades__desk.trades_at('XLON'));   -- parameters: a function (no TABLE( ) on DuckDB and Postgres)
```

A view or a function answers what lite answers for `#P{trades::Desk.positions}#` on that deployment, because its SQL is
the SQL lite writes for that read. Lite's own reads do not use it, as the signed page recommends: what lite answers
never depends on what is deployed. (Amended 2026-12-29: on Postgres and Snowflake they read it, and nothing else:
`docs/designs/2026-12-29-lite-reads-a-product-as-it-is-deployed.md`.)

## How it works

1. **Where.** On a deployment's history target: DuckDB, Postgres and Snowflake. The command signs in as `load` does.
2. **What.** Every access point of every data product the deployment deploys. One whose target is another engine is left
   out, and the answer says so. (Amended 2026-12-28: the same deploy makes the tables first,
   docs/designs/2026-12-28-who-makes-and-who-loads.md.)
3. **Names.** Each product has a schema of its own, named with its package: `trades::Desk.positions` is
   `trades__desk.positions`. Tables, columns and parameters are written as each database's data tables are (small
   letters on Postgres, capitals on Snowflake), so nobody has to put quotes round one.
4. **Deploying again** replaces each one. Each carries, as its comment, the access point's description and its path, and
   a view or a function of that name without them is somebody else's: it is refused by name, never replaced. A function
   whose parameters have changed is replaced too, not left beside the new one.
   *Amended 2026-12-29:* a deployed data product only grows: a deploy may change its logic and add columns, and is refused by
   name where a column is taken away, renamed or of another type, where a function's parameters changed, and where one kind
   became the other (`2026-12-28-who-makes-and-who-loads.md`, point 3).
5. **An access point taken out of the model** stays in the database, and the answer lists it as left over.
6. **All or nothing** on DuckDB and Postgres. On Snowflake each such statement stands by itself: a deploy that breaks
   there leaves the ones before it done, each whole, and running it again finishes it.
7. **Who may read.** Lite gives nobody a right. A reader needs one on the schema and the view or function, and none on
   the tables behind it. On Postgres a function therefore runs with its owner's rights, and lite takes back the right to
   call it that Postgres gives everybody. Rights already given stay when it is deployed again (on Postgres, unless its
   columns or its parameters changed). Downside there: a filter written round the function is applied to all of its
   rows, not inside it (40 ms against 0.04 ms, of 100,000 rows).
   *Amended 2026-12-29:* lite takes back no right either, and none is lost: a deploy that has a function to make on
   Postgres is refused where everybody may call a new one, which an administrator turns off once for deploy's account
   (the same page, points 4 and 5).
8. **The same answer whoever reads.** `today()`, `now()` and the start of a week are lite's in every session (UTC,
   Monday). Lite's own queries set that for their session; a view's reader has not, so its text says it itself. Lite's
   own queries stay as they are. *Amended 2026-12-24:* `currentUserId()` alone is its reader's (the last section).

   **Amended 2026-12-27: a view holds whatever lite runs.** From 2026-12-25 a view's text held only the forms of SQL
   that a session with every setting turned another way had been shown to read as lite does, and `deploy` refused any
   other by name. That list is deleted. The user, 2026-12-27: "I think we should assume that users are reading and
   writing through platform", and of the list: "Yes delete, keep deploy / We still want deploy - notebooks and dashboards
   etc will still get sql from platform even if they run themselves".
   - `deploy` refuses only what the database itself takes in no view or function, and what this page says is not built.
   - What a text already says for itself it goes on saying: the clock, the first day of a week, a date's text, a sort's
     direction.
   - **Settings.** Lite's own sessions, its Python library's on a person's own DuckDB connection among them, are set as
     its SQL expects before a query runs, and a plan carries the statements that do it. One who copies a query's SQL, or
     reads a deployed view, on a session of their own sets it the same: the time zone UTC, and on Snowflake the week
     (`WEEK_START = 1`, `WEEK_OF_YEAR_POLICY = 1`) and `TIMESTAMP_TYPE_MAPPING = 'TIMESTAMP_NTZ'`. Downside: on a session
     set another way a few answers can differ, and nothing says so: a text read as a date, a time bucket of weeks on
     Snowflake, a Float's digits on Postgres.
   - On DuckDB a view answers as its reader's own queries do under the settings the reader's own session changed. The
     user, 2026-12-25: "1 duckdb accept but when do we not control the duckdb in lite?" The register's row
     `access-points-as-views` holds the measurements.

## On Deephaven

*Added 2026-12-25, as built; this page had said that they "come with step 4, whose loader makes them".* There is no
`deploy` there: the deployment's plan lists the access points after its materialized views, and lite's loader makes each
as it makes a view, at every start, and the server keeps it current.

- **Its name** is `trades__Desk__positions` for `trades::Desk.positions`, written as the model writes it: a server has one
  namespace of tables, and no schemas. Any client of the server opens it by that name; lite's own reads never use it.
- **One that takes parameters is not made,** since a table there takes none, nor one that names another target, nor one
  the server's own refusals leave out (a function lite does not write there, `currentUserId()` among them: whoever signs
  in to such a server reads all of it). The server's log names each at every start, and why.
- **One that fails as it is made,** or that reads a materialized view that did, is named in the log and passed by, as a
  view is.
- **Downside:** each is kept current all the time, whether or not anybody has it open. An access point given another
  target (`LH(DuckDB, |...)`) is left out.

## What it will not do

- **An access point over classes** is refused by name, as lite's own `#P{}` read of one is.
  *Amended 2026-12-27:* one is taken, deployed as any other, and the deployment loads the tables that stand behind its
  classes; one that gives a tree or whole objects is still refused
  (`2026-12-26-any-query-as-a-view-or-a-product.md`).
- **Parameters** that are lists, enumerations, `Decimal`, `Number` or `Date` are refused by name. `String`, `Integer`,
  `Float`, `Boolean`, `StrictDate` and `DateTime` are taken, optional or not.
  *Amended 2026-12-26:* a `Decimal`, and a list of `String`, `Integer` or `StrictDate`, are taken too (the section
  "Lists and decimals"), and a `Number` as a `Decimal` is and a `Date` as a `DateTime` is, a day being its first moment.
  *Amended 2026-12-27:* a value of an enumeration is taken too, by its name; a text that is none of its names, or none at
  all, is refused where the function reads it, never matched to nothing; and so is a list of fewer values than the
  parameter takes (`String[1..*]`), and no value (`NULL`) for a parameter that takes one, of any type; an optional one is
  given none as before. A list of an enumeration's values is taken the same way, and refused whole where one of them is no
  name of it. A list of anything else is still refused.
- **BigQuery and Databricks** get their loads, views and matviews together, after step 4. (Amended 2026-12-25:
  nothing more is built for BigQuery, and Databricks is not started. The user: "Stop doing anything on bigquery".)
- **Dropping what a deployment made, secure views, and giving rights.**
  *Amended 2026-12-24:* a view or a function that asks who reads it is made as the protected kind (the last section).

## The proof

On DuckDB and Postgres with every pull request, on Snowflake every night and before a landing:

- each kind of access point, read by a second session in another time zone, gives the rows lite gives;
- a parameter named as a column of the table it filters, called by place and by name;
- deployed twice, and changed: a column, a parameter, the filter; one taken out of the model is listed;
- somebody else's view of the same name is refused, and is as it was;
- on Postgres, a reader with a right on the view alone reads it, and one with none does not.

## The two choices, settled as recommended

1. **The schema's name** is the product's, with its package: `trades__desk.positions`. Two products never clash (each of
   our demos has one named `Desk`), and a schema holds one product alone, so a right can be given on all of it.
   Downside: it is longer than `desk.positions`.
2. **An access point taken out of the model** is left where it is, and the answer lists it, so no report breaks on the
   day of the deploy. Downside: somebody has to drop it. (Dropping it at the next deploy would keep the database tidy,
   and break whatever still reads it.)

## The rulings it rests on

- The phase's page, `docs/designs/2026-12-22-lakehouse-end-to-end.md`: this is its step 3, and its answer that lite's own
  `#P{}` reads do not use the deployed view (amended 2026-12-29, as above).
- `#P{}`: `docs/designs/2026-12-18-querying-data-products.md`. The command: `docs/DEPLOYMENT_DESIGN_2026_11_14.md` §9.
- The execution tenet: the planner writes each view's and each function's text; exec only sends it.

## Tier and landing

Tier 2. One pull request, with `run-cloud` for Snowflake, carrying this page. It lands on the user's word. New register
row: the `deploy` command, which is lite's own (upstream's deploy of a data product is not public).

## Lists and decimals

*Added 2026-12-26, on the user's ruling of that day on what a data product deploys: "For everything else it should just work
exactly like any query lite can run".* For `by_desks: LH({desks: String[*]|...->filter(t|$t.DESK->in($desks))})` and
`over: LH({least: Decimal[1]|...->filter(t|$t.PX > $least)})`, what a person writes:

| | a list | a Decimal |
|---|---|---|
| DuckDB | `FROM trades__desk.by_desks(['FX', 'RATES'])` | `FROM trades__desk.over(1.005)` |
| Postgres | `FROM trades__desk.by_desks(ARRAY['FX', 'RATES'])` | `FROM trades__desk.over(1.005)` |
| Snowflake | `FROM TABLE(trades__desk.by_desks(['FX', 'RATES']))` | `FROM TABLE(trades__desk.over(1.005::NUMBER(38,18)))` |

- **A list with nothing in it** (`[]`, on Postgres `'{}'`), and one that is not there (`NULL`, on Snowflake `NULL::ARRAY`),
  matches no row; a missing value in a list matches none either, not even a row that has no value there. That is what
  lite answers.
- **A Decimal keeps the digits it is given.** Postgres holds any number of them. DuckDB keeps up to 37, and
  itself reads a longer number, and one in quotes, as a floating-point one. Snowflake's `NUMBER` with no digits said is
  a whole number, so the parameter says its own: 20 before the point and 18 after. It takes no number of another kind, `1.005` alone included, so none is
  rounded without a word; the reader's own `::NUMBER(38,18)` refuses more than 20 before the point, and rounds past 18.
- **What a function does not do with them yet,** refused by name at `deploy`: a list read by anything but `in`, `contains`,
  `isEmpty`, `isNotEmpty` and `size` (so "none means all", `$desks->isEmpty() || $x.DESK->in($desks)`, is taken; no list
  at all is an empty one, and `size` counts every value given, a missing one too), and the text of a `Date` parameter, or on Postgres of a
  `Decimal` one.

## Amended 2026-12-24: `currentUserId()` answers the user who is querying

The user, 2026-12-24, asked whether to refuse an access point that reads `currentUserId()`: "I mean we need
currentUserId in views and udtfs that how we do row level permissions no!" And on what a view and a function answer: "We
need views and functions to respond with the rows of the user that is querying - a lot of our code queries from wasm and
python build in on client side / Server needs to do auth delegation as the original user". And on how Snowflake is asked
(the third of the choices put to them, legend-engine's text): "3 engine users please for current uaee".

1. **One meaning.** `currentUserId()` is the database user of the session that runs the query. Read through lite, that
   session is lite's, so it is the user lite signs in as, as it was. Read from a deployed view or function, it is the
   reader. It is the one exception to point 8: every other answer is the same whoever reads.
2. **The text asks the database** and never holds a name: deployed by one user and read by another, it answers the
   reader.
3. **Postgres.** A view's and a function's text asks for the role its reader's session acts as:
   `COALESCE(NULLIF(current_setting('role'), 'none'), session_user)`. That is what `current_user` answers in a view. In
   a function it is still the reader, where `current_user` is the owner, because the function runs with its owner's
   rights (point 7). Lite's own statements keep `current_user`, which answers the same in them. Measured on Postgres
   16, the view and the function owned by a third role and neither reader with a right on the table:

   | The reader's session | `current_user` in the view | `current_user` in the function | what the text asks, in both |
   |---|---|---|---|
   | signed in as alice | alice | the owner | alice |
   | alice, then `SET ROLE bob` | bob | the owner | bob |
   | a superuser, then `SET SESSION AUTHORIZATION alice` | alice | the owner | alice |
   | the same, then `SET ROLE bob` | bob | the owner | bob |

4. **Snowflake** is asked as legend-engine asks it, in lite's own statements and in a view's text alike:
   `COALESCE(SYS_CONTEXT('SNOWFLAKE$ORGANIZATION_SESSION','PRINCIPAL_NAME'),
   SYS_CONTEXT('SNOWFLAKE$SESSION','PRINCIPAL_NAME'))`, the name an organization gives one who signed in through it, and
   the account's name of any other. Lite wrote `CURRENT_USER()` before, so a statement that asks is 109 characters
   longer (the plain one, 32 to 141). Measured on the test account, whose one user is not an organization's: the answer
   is `CURRENT_USER()`'s, read directly, in a secure view and in a secure function.
5. **Snowflake is asked first whether it tells a view a user.** Snowflake's page for the function says of code that
   runs with its owner's rights that it may call it "provided that the owner role has been granted the READ SESSION
   privilege on the account", and: "In any other context, the function returns NULL." On the test account a secure view
   and a secure function are told the user. Where an account's deploying role is told none, a filter on the reader
   would give every reader no rows and say nothing. So a deploy with an access point that asks who reads it first makes
   a secure view of that question, its session's own (a temporary one, so that two deploys at once do not meet) and
   owned as the views it is about to make, reads it, drops it, and only then judges the answer: where it is no user the
   deploy stops and names those access points, before any is made and with no view left behind. One statement: by hand
   1.1 to 1.5 s, in a deploy that takes seven to ten.
6. **DuckDB** writes `current_user`, as lite's own statements do there. A DuckDB file has no users to tell apart.
7. **The protected kind.** A view or a function whose text asks who reads it is made as the kind its database lets no
   reader see behind, and no other is: a view `WITH (security_barrier)` on Postgres (a function there is closed
   already: point 7), `SECURE` on Snowflake. Without it a reader can be shown the rows the filter hides, through a
   function or an error that the database runs before the filter. Deploying again gives or takes away the protection
   as the text then asks.
8. **Not yet.** Through lite's own server every caller is still lite's database user, until the server signs in as its
   caller, which is a design of its own. Until then each reader's own rows are for readers of the deployed views and
   functions. (Amended 2026-12-25: on Postgres it now does, for a connection that says `auth: DelegatedKerberos`:
   `2026-12-24-server-auth-delegation.md`.)
