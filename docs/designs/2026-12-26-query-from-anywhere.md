# A query runs on Snowflake and Postgres from a page, from Python and from DataCube, with lite's server and without one (2026-12-26)

**Signed off:** the user, 2026-12-26, in two answers: "Okay for snowflake yes thru wasm, and do the fast version without
the settings", and "Yes exactly". In full, and what each answered:

- To Snowflake straight from the page, with both ways to sign in, and to 1.0 seconds a click instead of 2.4: "Okay for
  snowflake yes thru wasm, and do the fast version without the settings, but we have to be careful bc with datacube and
  wasm there might not be any server at all to call, so we should not assume there will be or build/rely on features
  that only work through server or need to disable feature if no server / For Postgres let's be careful, I think it's
  cool to have postgres through server but we also have warehouse that is non server version I think / Same with
  Snowflake we might want both roads - direct over http and EVERYTHING through server so can get to any database through
  server in single interface".
- To both roads as this page has them, each told with its downside, and to "Shall I build those three in that order, and
  make averages on Snowflake exact, as on DuckDB?" (an address of lite's server in DataCube, with Postgres as the
  person; the lakehouse on Postgres through lite's warehouse, reading only; Snowflake through the server): "Yes
  exactly", with the rule that is now [the roads rule](../decisions/roads-rule.md).

It closes two gaps, of which they had said "Yes to all, and we want to close the gaps you found too please":

- "Gap in DataCube: it opens lakehouse tables from the browser's own DuckDB and Deephaven, but not from Postgres or
  Snowflake."
- "Gap on Snowflake: lite writes a query's SQL, but your own code or tool has to send it."

## What it gives

A page's own code asks Snowflake as the person signed in there, and Python asks Snowflake or Postgres. Typed rows come
back:

```ts
const { columns, rows } = await runsOnSnowflake({ signIn }, planner).queryRun(model, query, 'trades::OnSnowflake');
```
```python
query = "|#I{trades::Trades.TRADE}#->latest()"
rows = ll.run_query(model, query, "trades::OnPostgres", opens=lambda: psycopg.connect(...))  # by itself
rows = ll.run_query(model, query, "trades::OnPostgres", server=lite)                         # through lite's server
```

(Amended 2026-12-26: the page's first line was `queryOnSnowflake(...)`, a call of Snowflake's own. It is gone, and so is
`commandOnSnowflake`: Snowflake, lite's server and the browser's own DuckDB are now asked by the same two calls,
`queryRun` and `deploymentRun` (`LiteRuns`).)

DataCube opens a deployment's datasets and access points there, and the classes of a data space whose rows are there.
Its Load a file, Refresh and Deploy work there too.

## The problem

Read from the code on `main`, 2026-12-26:

- `commandOnSnowflake` sends a load, a refresh or a deploy. Nothing sends a query. Python's `opens=` is for the three
  commands alone, and Python cannot ask lite's server anything.
- DataCube lists a deployment on either database with "keeps its history alone, with no live tables to open". A data
  space on one is planned for that database, and then sent to the browser's own DuckDB.
- DataCube opens plain Postgres tables through lite's warehouse, and none of the lakehouse's there.

## The rulings it rests on

- The user, 2026-12-25: "we do want JavaScript one for warehouse and for databases like snow that have http and for its
  own duckdb wasm?"; "is there any real solution where the server does not hold some God mode secret". 2026-12-24: "a
  lot of our code queries from wasm and python build in on client side / Server needs to do auth delegation as the
  original user"; "We need views and functions to respond with the rows of the user that is querying"; and of sign-in,
  "what's the dumbest most simple we can do since this won't be the real enterprise version - but with some
  interface/abstraction to plug in real".
- The planner writes all the SQL, and a runner only sends it (G4). One road (G1): a page plans with the same compiler as
  the server.

## The two roads

| | With no server of lite's | Through lite's server |
|---|---|---|
| **Snowflake** | the page plans, and sends the SQL to Snowflake's HTTPS API itself, as the person signed in there | the server plans and runs with the person's own token, which each request carries and nothing keeps |
| **Postgres** | the page plans, and lite's warehouse, a small program with no compiler in it, passes the SQL on: reading only, everyone as the one login it was started with | the server plans and runs as the person, by the Kerberos ticket their browser sends |
| **DuckDB** | the browser's own, as today | queries, as today; a load, a refresh and a deploy are the last step below |
| **Python** | the compiler inside it plans, and the plan runs on the connection its caller opens | the same functions, given the server |

- **Nothing in a page assumes a server.** DataCube's settings may name one (`legendLite` in `config.json`, which it has
  today, for planning). Without it, what needs one is off, and says why where a person would look for it.
- **The road is a setting of its own, by database** (`roads` in `config.json`: `server` or `warehouse` for Postgres,
  `direct` or `server` for Snowflake), read once as the page opens, and shown. Left out, it is the only one the page
  has: Postgres by the server or by the warehouse, whichever of the two the page names, and Snowflake direct. A page
  that names both and does not say which one Postgres goes by has Postgres refused with that reason: lite does not pick.
  A road that fails is said; lite never takes the other in its place, as it never takes another planner today.
- **Downside of the warehouse:** whoever reads there reads what its one login may read. `currentUserId()` would answer
  that login and not the person, so a query or an access point that asks it is refused on this road by name. Nothing is
  loaded there.
- **Downside of Snowflake through the server:** the server sees each person's token as it passes.
- **Deephaven's live tables stay direct,** for now: Deephaven is a server itself, and a page needs each change as it
  happens. Suggested to the user on 2026-12-26, who has not answered yet.

## The approach

**Where a grid runs is decided by its connection, in the one place that decides it today** (`runtime-engines.ts`), alike
for a deployment's tables and for a data space's classes. The picker names the database of each deployment.

**Snowflake from the page.** One sender for a page's own code and for DataCube. The plan names the account, and the
person's token goes to that account's address alone. Each query is sent so that it can be stopped at any moment, and a
query that the grid has moved on from is stopped. The answer is read part by part.

**A click takes 1.0 seconds and not 2.4.** Lite sets fourteen of the session's settings before each query, since a
company's own could change an answer. Snowflake's API has no session, so they go with every query, and take about half
of each click. The request itself can carry five of the fourteen: the time zone, how a day, a time and a date-time are
written, and the count of statements. Lite's plan says which of the other nine its own SQL depends on, and a query that
depends on none is sent alone. In such a query a date is written with its format,
`TO_DATE('2026-12-10', 'YYYY-MM-DD')`, which no setting changes, and so it is in a load's own check queries that depend
on none; no other query is written differently. (Amended 2026-12-26: this said that no SQL is written differently. The
user, asked whether to "write dates the longer, safe way in the faster Snowflake queries": "Yes go for bitemporal
including whatever fixes or pins or changes needed to fix to make it super fast".) **Downsides:** the plan has to be right
about the nine, so each is held to a check on the account; and a query that does depend on one stays at 2.4 seconds. A
table can also be a view of the company's own that leans on one of the fourteen: a query sent alone carries the time zone
and no other, so it answers from that view as the account is set, where lite's Java and Python set all fourteen first.

**One reader of Snowflake's values.** Its API writes each value as text, by its type. The reader makes of it what a page
has for the browser's own DuckDB (`values.ts`): a whole number past 2^53 with every digit, a decimal's digits, a day, a
time and a date-time to the microsecond, NaN and the infinities, a document as its JSON, null. The reading of a
command's three types today becomes this one.

**An average on Snowflake keeps its digits.** Lite writes an average as legend-engine does, `avg(1.0 * x)`. Snowflake
reads that `1.0` as an exact decimal and cuts the answer: 2.3333333, where DuckDB answers 2.3333333333333335. Lite will
average whole numbers and decimals in 38 digits there, since a floating-point number only comes near most decimals, and
near a sum of whole numbers past 2^53. It is a difference from legend-engine's answer on Snowflake, with a row of its
own. What it costs: 50 million whole numbers in a thousand groups take 0.7 s for 0.4 s, and decimals no longer than they
did; in 5 million groups either takes about 1.2 s for 0.7 s; an average of the last 20 rows, 2 million times, 0.9 s for
0.4 s; and one of every row so far 3 s for 0.4 s.

**A value that a query takes goes beside it, never into it.** A request of Snowflake's takes values beside one statement
alone, and its session needs lite's settings first. So the planner writes such a query as one statement, the call of a
procedure that has no name in the account and leaves nothing there: it takes the values, sets its session up, and answers
the query's rows. Python hands Postgres each value once, by its number. A plan that a host asks for (`query/plan`) has
that second text beside the first: the planner writes the same query once more, told how a value is spelled, and a test
holds the two alike. A plan that Java runs has none of it. A pivot whose columns only the data names is two queries, its
keys' and then its own; on DuckDB and Postgres both read as of one moment, and on Snowflake one reads after the other, as
from lite's server. **Downside:** such a query is never sent without the settings, so it takes as long as one after them.
(Added 2026-12-26: until then a page's own code on Snowflake, and Python on all three, refused a query that takes values and
a pivot whose columns only the data names.)

**Through lite's server** (`query/run`, `deployment/run`), a grid sends its query and not its SQL, and typed rows come
back, which a page reads already. On Postgres the connection says `auth: DelegatedKerberos`; one that names a password
is refused in the server's words, as today. DataCube is served from the address of lite's server for that, as every page
that uses tickets is.

**Snowflake through lite's server** runs as the person whose own Snowflake token the request carries. (The user, 2026-12-26,
of this road and of a one-day token that our tests make on our own test user: "Yes do snowflake stuff if it allows us to";
of trying one by hand: "Yes please"; and of tests that do so by themselves, at night too: "Do whatever you need to do to get
snowflake working through server".)

- **How it is carried:** in two headers of its own, `X-Snowflake-Token` and `X-Snowflake-Token-Type`
  (`PROGRAMMATIC_ACCESS_TOKEN`, or `OAUTH` for one of the company's own sign-in service, which goes to the driver the same
  way and has not been tried). Never in the address, the body or the model. A page and Python send it to a server on
  their own machine or over https, and to no other.
- **What is kept:** nothing. The server opens a session with it for that one request and closes it. No two requests share
  one.
- **What is never written:** the token, in a log, an error, an answer or a plan. The driver's own words are held to that.
- **Who it runs as:** whoever Snowflake says the token is. No user is named beside it, and the key that the model's
  connection names is never used: a request with no token is refused by name, with nothing opened.
- **Where it may go:** to the account's own address at snowflakecomputing.com. A model may be another person's, so a part
  of an account's address that would lead elsewhere is refused.
- **In DataCube** (`roads: {"Snowflake": "server"}`), the person signs in once, as they do straight from the page. A link
  to the page can name another server (`?legendLite=`); the token goes only to the one that `config.json` names.
- **How the SQL is sent:** by the Java driver, as to every other database, and by the code that runs a query and a command
  there today. A file chosen on the computer goes to the server first and from there to Snowflake, of any format that a
  load reads there. Whoever starts the server puts Snowflake's driver beside it and gives Java one option (README.md),
  without which the driver cannot read a number with a fraction in all its digits; a server that lacks either says so.
- **Downsides:** the server sees each token as it passes. A session is opened for each request: a small query takes 0.4
  seconds, 0.3 of them to sign in, where one that the page sends itself takes 0.1 (measured on our account, 2026-12-26). A
  date-time comes to a page in microseconds, so one with more digits is refused by name. So is a day of the 26 months
  before November 1582 of which Snowflake's Java driver gives some days for others. A file is kept for whoever holds the
  token, before Snowflake has judged it: so whoever reaches the server can leave a file there, as large as
  `--max-body` allows, until it is loaded or its time is over.

**Python** runs the plan on the connection its caller opens, as it runs a command, and answers rows as dictionaries of
Python's own types. Given `server=` in place of `opens=`, each function asks lite's server instead, with nothing but
Python's own library: the server's address, and a function of the caller's that answers who they are, as `opens=` is one
that answers a connection.

**The first 1,000 rows.** A grid on either database opens on its first 1,000 rows and says how many there are, as grids
that share a page do today. Downside: to see more, a person raises the grid's limit, and pays for the wait: a million
rows are 185 MB.

**The buttons** are more answers behind the interface that the browser's own history has (#667; `LiteRuns` since #680):
Snowflake's, and `deployment/run`.

**A file chosen on the computer needs no server on Snowflake.** The page sends a CSV or a JSON file's text as the one
value of a statement that has Snowflake write it as a file, byte for byte, into the person's own storage there (`@~`),
which every person has and nobody else can read. The load reads it there, and takes it away. The planner writes that
statement as it writes the others. **Limits:** 128 MB a file, the most one value may
be, said before it is sent; a file that is not UTF-8 is refused by name, never changed; and Parquet, whose bytes are no
text, goes by the link that lite's server gives, and is off where the page is given none. **Each sending has a folder
of its own,** by a random name, inside one folder of lite's, so two tabs that send files of one name do not touch each
other's. What no load takes away the page removes itself, after a refusal or where the person gives up. What a closed
tab leaves, or a connection cut just as Snowflake takes the file, the person's next upload clears once it is a day old: from
lite's folder alone, so what else the person keeps in their storage is never touched. (Amended 2026-12-26: a page that is given a link sends every file by it, whatever
its kind, and one that is given none sends a CSV or a JSON file as text: the page's setting decides, and lite never tries
the other. A file of fewer than two bytes is refused by name too: Snowflake says that it wrote one, and there is none. And
a downside: an administrator can forbid their people to write to any storage of Snowflake's own, by its setting
`PREVENT_UNLOAD_TO_INTERNAL_STAGES`, which is off unless set. Snowflake then refuses the file in its own words, and the page
needs a link.)

**The page's first download does not grow.** The new code is fetched when a model on such a database is first read.

### How a person signs in to Snowflake from DataCube

Lite ships no secret and holds none. A page is given a function that answers a token: that is the place to plug in the
real one. Two ways fill it:

| | The person | Snowflake's administrator, once | It lasts |
|---|---|---|---|
| **a.** The company's own service gives the page a token (`config.json` names its address) | nothing | an integration that makes Snowflake trust that service | as the company sets; the page asks again |
| **b.** Where there is none, the person pastes a token of their own | makes it on Snowflake's site, needing no right | by default a network policy for that person, or a setting that lifts the need | 15 days unless they say otherwise, 365 at most |

- **Downside of a:** a company has to run such a service. The one lite has is for its tests alone.
- **Downside of b:** the token does all its person may do, unless they limited it to one role as they made it. It stays
  in this tab's memory and nowhere else, so a reload asks again; but a bad script on the page could take it, and use it
  until it ends.
- **Not possible:** Snowflake's own sign-in window. A page alone cannot finish it (tried: below), so a server would have
  to.

A sign-in that ends in the middle: Snowflake refuses the next query before it runs anything. The page asks for a new
token and sends the query again; where none comes, the grid keeps its rows and offers to sign in.

## Tried by hand, 2026-12-26

DataCube's own page, changed for the trial, over 1,000,001 trades in the table that lite's own load had made: on our
Snowflake account (a Small warehouse, which others used at the time), and on a Postgres of the tests'. All of it is gone
again.

| Tried | Got |
|---|---|
| An access point through its deployment, and a class through its data space, on both | open; sorted, filtered, grouped, pivoted |
| Postgres in Firefox, signed in by ticket as alice and as bob | alice's three regions and bob's one; no session left behind |
| A click on Snowflake, the middle of 18, no query asked before | 2.4 s; 1.0 s without the settings. Opening: 3.3 s and 2.1 s |
| The queries of the same clicks, sent without the settings and with no page around them | 0.9 s a click, and 1.6 s with the settings before them; one that is waited for this way can still be stopped |
| Which of the fourteen settings a request can carry | five, and they hold in its query; the other nine are refused |
| A click on Postgres, nine of them once | 0.8 s for rows; 2.9 to 5.0 s for groups, nearly all of it Postgres counting |
| What lite itself adds to a query on Postgres, sign-in and planning | 24 ms with a small model, 0.2 s with one of 2.3 MB |
| Every row of the million, as a grid alone on its page asks today | Snowflake: 24 s, and again at each sort. Postgres, by lite's server and no page: 3.8 s |
| Each type's hard values by Snowflake's API | exact, and in one form whatever the session's settings are |
| A query stopped | Snowflake says it was stopped; Postgres has let go of it after 58 ms |
| A token that has ended | refused before anything ran, and a page may read the refusal |
| The answer of Snowflake's own sign-in | a page may not read it |
| A parameter sent beside the settings | a whole number past 2^53 came back one off, and Snowflake's documents allow none |
| A query that takes values, as the call of a procedure with no name | each type exact; a small one 0.44 to 0.64 s, where one after its settings takes 0.44 to 0.76 s and one alone 0.15 to 0.63 s |
| An answer of 200,000 rows from such a call | in 7 parts, all there and in order, 3.9 s |
| Such a call stopped while its query ran | Snowflake stopped the query with it, in the same moment |
| A plain query straight after one, with the same token | in the account's own time zone again: what the call sets ends with its request |
| A pivot whose keys are handed over so: 100 of them, 400, and 1,500 | 0.4 to 0.9 s, 3.8 to 5.4 s, and 34 s |
| A CSV file of 30.5 MB, chosen in Chromium, sent as text into the person's own storage | 4.0 s, its bytes and its 500,000 rows all there |
| Larger ones, and a small CSV and a small JSON file loaded from there as any file is | 60 MB in 3.9 s, 127 MB in 7.2 s, 140 MB refused; every quote, line end, accent and digit past 2^53 as it was |
| What a closed tab left there, cleared by its age | one statement, 0.9 s for two files, a quote and a space in one's name; a newer file stayed |
| A link of Snowflake's own to send a file by (its REST API's `presigned-url`) | a page is given one, and the storage behind it takes a file from no page but Snowflake's |
| Bytes that are no text, as Parquet's are | not as text; by a Python procedure inside the request, 9.1 s for 3 MB: not built |

A token pasted by a person was not tried: making one changes a user of the shared account.

**What a click costs.** It sends one to three queries. Snowflake bills the time its warehouse is awake, not the query: a
minute at least each time it wakes, then by the second until it falls asleep. So an hour of clicking costs an hour of
that warehouse, for one person or for twenty who share it; ours, a Small one, uses 2 credits an hour. A session of
twelve steps sent 22 queries: 13 ran, for 3.1 to 3.7 s in all, and 9 came from Snowflake's memory of earlier answers. On
Postgres each query is a sign-in of its own.

## What it will not do

- Nothing for BigQuery or Databricks: a database is added to a road when the user names it.
- No grid follows its table: it reads again when a person asks, or when a command from its own page has landed.
- What needs the browser's own DuckDB stays refused there by name, as on Deephaven: a join of two grids, a copy into the
  browser (Snap), and an Output into a table.
- A page on Snowflake refuses, by name, a value declared a `Number`, since only the value itself says which kind it is:
  declare it an `Integer`, a `Decimal` or a `Float`. (Amended 2026-12-26: this said that every query that takes values is
  refused at first, and a pivot whose columns only the data names.)

## The proof

- **Two lists hold the roads together,** and each road runs both: the commands' cases (`deployment_cases`, there today),
  and one list of values, each type with its hard ones, that every runner answers alike. A case that a road cannot do
  stands in its list with the refusal.
- **On every pull request:** DataCube in Chromium over a stand-in for Snowflake that answers what the account answered,
  a stopped query, an ended sign-in and a page with no server among it; DataCube in Firefox on Postgres, as alice and as
  bob.
- **On the account** (`run-cloud`), in a schema of the test's own: the list of values, an answer in parts, a query
  stopped, a chosen file, and DataCube itself.
- **Three tests' answers move:** `HistoryPlannerTest` and `runtime-connections.test.ts` hold that a page opens no
  deployment kept on Postgres. It will. And `snowflake-commands.test.ts` held that a page given no link refuses a file a
  person chose. It sends it. (The third added 2026-12-26. And two more that day, since a query that takes values runs:
  `snowflake-commands.test.ts` and `test_queries.py` held that one is refused, and a pivot whose columns only the data
  names.)

## The order of work

Small pull requests, tier 2, each useful alone. The average on Snowflake is one more, beside them.

1. A page's own code on Snowflake, and Python on Snowflake and Postgres, with the list of values; a query without the
   settings that it does not depend on.
2. DataCube on Snowflake with no server: its queries, its three buttons, a chosen file, both ways to sign in. A file
   sent as a statement's one value is a new way for data to arrive, so `docs/DATA_IN_THE_PLAN_2026_11_09.md` is amended
   with it.
3. DataCube on Postgres through lite's server, its three buttons too.
4. Python through lite's server.
5. DataCube over the lakehouse on Postgres through lite's warehouse, reading only.
6. Snowflake through lite's server, as the person whose token each request carries.
7. A load, a refresh and a deploy on a DuckDB file through lite's server. Such a file has no users of its own, so who
   may is put to the user first.

The sign-in facts are from Snowflake's documents, read 2026-12-26: programmatic access tokens, Snowflake OAuth for
custom clients, External OAuth, the SQL API's responses and its several statements in a request, and what a warehouse
costs. So is what a request and a call may do: "Snowflake does not currently support variable binding in multi-statement
SQL requests" (`developer-guide/sql-api/submitting-multiple-statements`); "The SQL API does not support certain types of
stored procedures", which are those in Python, Java and Scala that answer in Arrow, and lite's is in SQL
(`developer-guide/sql-api/intro`); and of a procedure with no name, "The procedure runs with caller's rights" and "You need
not have a role with CREATE PROCEDURE schema privileges for this command" (`sql-reference/sql/call-with`).
