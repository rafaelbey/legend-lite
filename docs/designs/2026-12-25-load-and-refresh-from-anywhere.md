# Load and refresh as calls that run from anywhere (2026-12-25)

**Signed off:** the user, 2026-12-25, to this page's four open choices: "Load/refresh / 1 yes / 2 are you sure you can't
issue copy command to a file on s3? / 3- agreed / 4 yes but then load after too"; then, told that a page can have
Snowflake copy a file from S3 but cannot send one from the person's computer: "For web page load we should let people
choose a file from computer and then we copy to s3?  Start the whole thing in new session with opus max please".

Their 1: a page's own DuckDB may keep a history, said plainly to end with the tab. Their 2 is Snowflake from a page.
Their 3: through lite's server, the database's own grants decide who may load. Their 4 is lite's warehouse. Phase 6
(`docs/designs/2026-12-22-lakehouse-end-to-end.md`).

**Signed off:** the user, 2026-12-25, asked whether lite's server may keep the files people choose on their computers
in one shared folder, where whoever may load through it can read what others have waiting: "Yes to shared lite for
now - but should not close door to many private folders I think right?"

What they said before that, the same day:

- "But aren't load and refresh API calls that should be able to be run from anywhere?  Or should they be if not?"
- "Load and refresh - remember that we have native and wasm versions of compiler so they can be API call there OR if
  that is not the right place we should have python and JS and java server versions of the same thing?"
- "1 Makes sense for load/refresh but we do want JavaScript one for warehouse and for databases like snow that have http
  and for its own duckdb wasm?"

## What it gives

Today `load`, `refresh` and `deploy` are words of the server's program: they need Java, the model and the database's
password on one machine. After this each is a call: the compiler answers its plan wherever the compiler runs, and a
page, Python or lite's server runs the plan as the person who asked.

```
POST /api/lite/v1/deployment/plan
{"model": "...", "deployment": "trades::OnSnowflake",
 "command": {"load": {"ingest": "trades::Trades", "request": "eod-2026-12-22",
   "files": [{"dataset": "TRADE", "name": "trades.csv", "size": 1234, "digest": "9f2c..."},
             {"dataset": "FILL", "address": "@LANDING/2026-12-22/fills.csv"}]}}}
→ {"plan": { ... }}                           the same bytes from every build
```

## The problem

Read from the code on `main`, 2026-12-25:

- **A command becomes a plan in one place,** `planner.DeploymentCommand.plan`, and only Java's door reaches it. The
  compiler's shared door (`LiteV1Api.operate`: the server, the WebAssembly module, the native library) has no such
  operation.
- **Only Java's runner runs one.** Python's and the page's each refuse a load inside a sequence of steps.
- **The lock, the batch's number, its record and the check that a delivery lands once are all SQL in the plan.** What
  the Java runner does beside the plan's statements is: sign in, to a session of the command's own, and close it; find
  each file by its digest, and refuse one whose size or SHA-256 differs; check a CSV file's lines
  (`executionplan.CsvAsWritten`: where the format has an escape character or skips lines at the top, and every CSV file
  on Postgres); hand the bytes to the driver; put one transaction round the steps where the plan has none of its own
  (DuckDB, Postgres); answer only after the commit; and on DuckDB send the plan again where another writer clashed.

## The rulings it rests on

- **Plan only plans, exec only execs** (G4), and the plan is SQL and data only. So a runner in another language writes
  no SQL either: it sends the plan's statements and does the list above, nothing more.
- **One road** (G1): every binding of lite's API answers an operation by the same code.
- **It changes three texts,** each in the pull request that needs it: `docs/DATA_IN_THE_PLAN_2026_11_09.md`, which has a
  digest name every file; the phase page's answer 4, "Loading is a command, not a web address"; and the sign-in page's
  item 7, that `load`, `deploy` and `refresh` stay commands.
- The grid page's download budget and the door's hooks rise only on the user's word.

## The approach

### The compiler call

**One operation, `deployment/plan`,** beside `query/plan`: `{model, deployment, command}` in, `{plan}` out. The command
is one of `load`, `refresh` and `deploy`, the Java door's own, so a plan asked here is the one the command line runs. It
is on every host as `query/plan` is. The compiler reads no file: the caller says each one's name, size and SHA-256.
Downside: a caller reads a file once to hash it, and again to send it.

### A runner

It is handed the plan, the files by their digests, and what opens a session as the caller, never a connection in use: a
Snowflake plan sent twice in one session is refused there ("Object '__LANDED_1' already exists"). The database sees the
caller, so its grants decide. Downsides: a role that may write a table by hand may load it, and one who may load one
ingest of a schema can write the record of another.

| Runner, on | How a load's file gets there |
|---|---|
| A page, its own DuckDB | the page hands DuckDB its bytes; the history it keeps is gone when the tab is |
| Python, DuckDB | DuckDB reads it by its path |
| A page, Snowflake by HTTPS | by its address; one chosen on the computer is sent to S3 first, or, with no server and no bucket, as a statement's value (amended 2026-12-26: `docs/designs/2026-12-26-query-from-anywhere.md`) |
| Python, Postgres | the driver's `COPY`, the bytes as they are |
| Python, Snowflake | the connector's upload, or by its address |
| A page, lite's warehouse | the warehouse is sent it by its digest, and keeps it for the command's own session |

Each refreshes and deploys too. Lite ships no database driver for Python: the runner takes psycopg 3 (LGPL-3.0-only) or
Snowflake's connector (Apache-2.0) from its caller. A page on Snowflake sends the whole plan as one request, since a
temporary stage lives in one session.

**The checks of a file's lines, and the cutting of a large one,** are the Java routines compiled once more into the
WebAssembly module and the native library, so there is one source. Until then a runner that is not Java refuses by name
a format with an escape character or skipped lines, and every CSV file on Postgres. Downsides: the builds grow, by how
much is not measured; a page holds the file once more while it is checked.

### A file named by its address

**A load may name a file by the address the database itself reads,** a path on a stage or a public `s3://` address, in
place of one the caller sends. Snowflake's own `COPY` then reads it there. One file a dataset, as today. Every runner
has it, `load --address FILL=@LANDING/2026-12-22/fills.csv` first. Any other database refuses it by name for now.
*Amended 2026-12-29:* a list of them for each dataset, on every road (`2026-12-29-getting-data-in.md`, its step 2).

- **The right to read is the database's:** somebody with the rights makes a stage over a private bucket once, and grants
  it. No key to read one is in a model, a plan, a page or lite.
- **It is lite's own `LoadPlanner.PlainLocation`,** which names a DuckDB mount's file today, and refuses an address with
  a token in it. No second way.
- **It is named exactly.** To Snowflake a path is only the start of a name: `trades.csv` loaded `trades.csv_old` too,
  and a missing file loaded nothing, with no error. So the `COPY` names the file (`FILES = ('fills.csv')`), which makes
  a missing one an error, and every other read of it, its header's among them, is held to that file's own name.
- **Lite never sees it,** so its load needs an id from the caller, and a format whose lines lite must check is refused.
- **The same id with other files is refused, as today.** The record holds the address and Snowflake's own checksum of
  the file, as its `LIST` says it, which a file with no rows has too. So a corrected file at the same address is not
  taken for the one that landed. Downside: Snowflake encrypts each sending to a stage of its own with a new key, so
  there the very same bytes, sent again under the same id, are refused too (not on a stage made with
  `ENCRYPTION = (TYPE = 'SNOWFLAKE_SSE')`).
- **The plan's format gains one load step,** which says what the statements after it read. A runner sends nothing for
  it:

```
{"_type": "located", "address": "@LANDING/2026-12-22/fills.csv", "digest": null, "format": {"_type": "csv", ...}}
```

  `docs/DATA_IN_THE_PLAN_2026_11_09.md` designed it for later (its 2.4: a location that the database reads itself). With
  no digest the plan says that it is not pinned to its data: run later, it may read other bytes.

### A file chosen on the person's computer, for Snowflake from a page

The page works out the file's size and SHA-256, asks for a link to send exactly that file, sends the bytes straight to
S3, and loads by the address it was given. The digest is known, so the load is as today: no id is needed, the record
holds the digest and the address, and the page checks the lines itself, before it sends the file.

- **The page is handed the function that gives a link,** as it is handed what opens a session: a file's name, size and
  digest in; the link, the headers to send with it and the address out. So no AWS is in the page, and a company plugs in
  its own.
- **A link takes one file, once,** for as long as it lasts. AWS says so, and S3 did so when it was tried (2026-12-26): it
  refuses bytes that are not those of the SHA-256 sent with them (`400 BadDigest`), a second file where the first was
  sent with `If-None-Match: *` (`412 PreconditionFailed`), and a link past its end (`403 AccessDenied`). The link signs both
  headers.
- **Each link's address is a new one,** for the same file too. A load takes away what is at its address as it ends, and would
  take another load's file.
- **The page holds the store to it.** Nobody reads the bytes again once they are sent. So the page loads only where the
  store's answer says which SHA-256 it kept, and it is the file's; a company's link that does not have its store say so
  is refused by name. In `deployment/plan` a digest beside an address is its sender's word, as every digest there is.
- **The load takes the file away as it ends,** landed or refused, so it lies there only from its sending to then. In
  `deployment/plan` such a file says `"sent": true` beside its address and its digest: its sender put it there for this
  load alone and has checked its lines, so no layout is refused. The plan's own text removes it (`REMOVE`, held to that
  one file). Downside: it stays until the bucket's own settings delete it where Snowflake may not delete there, where the
  load is stopped, and where it never begins: another of its files is not taken, the person is signed in no longer, or
  they may not use the schema.
- **Lite's server gives links too** (`POST /api/lite/v1/deployment/link`: a file's name, its size and its SHA-256), to a
  caller it knows by their Kerberos ticket and to nobody else; and to nobody at all unless it was started with
  `--uploads FILE`. FILE says the bucket, its region, the folder in it, the address a database reads that folder at (Snowflake
  alone reads there today), and a key.
- **The key needs one right:** to put files into that folder (`s3:PutObject` on `arn:aws:s3:::<bucket>/<folder>/*`). FILE is the
  server's own secret, for its own user alone to read. No answer, log line or refusal holds any of the secret; a link names the
  key it was signed with, as each such link does. FILE is read anew for each link, so another key can take that one's place.
- **Such a link takes one file, once, within five minutes.** The file's size is signed too. The server says where the file
  goes: the caller's own folder, in it one for this link alone, and there the file's name, each odd character of it by its
  code. Whoever holds a link can send by it, so it is in no plan, no log line and no error. What no load takes away, the
  bucket deletes after a day. Downside: a browser says who a person is to the page's own address alone, so the page and the
  server have to share one.
- **The bucket's own settings, made once:** it takes files, with a link's headers, from the page's address, and lets the
  page read `x-amz-checksum-sha256` of its answer; it deletes the folder's files after a day; and Snowflake may read the
  folder and delete in it.
- **Downside: whoever may load through a stage can read what others sent there,** until it is deleted. In Snowflake the
  right to use a stage is also the right to list it and read its files. So people who may not see one another's files
  need a folder and a stage each. Lite's server has one shared folder for now, and the door stays open: one place
  decides a caller's folder, from who the caller is; each caller's files go into a folder of their own inside it, so
  that private ones later are a grant and a setting; and a load knows an address, and nothing else of folders.

### The server call

`deployment/run`, the same request as `deployment/plan`'s, run in the database as the person who asks, on the databases
sign-in reaches, Postgres first; then what follows it. It answers the rows the command prints.

```
curl --negotiate -u : --delegation always -T trades.csv https://lite.example.com/api/lite/v1/deployment/files/9f2c...
curl --negotiate -u : --delegation always -d @load.json https://lite.example.com/api/lite/v1/deployment/run
→ {"rows": [{"dataset": "TRADE", "batch": 1, "already_landed": false, "incoming": 2, "inserted": 2, "updated": 0, "terminated": 0}],
   "next": [{"name": "trades::Views", "rows": [...]}, {"name": "trades::Late", "failed": "..."}]}
```

- **A file goes up first, by its SHA-256,** and is its sender's alone. It serves one run: the run takes it, and it is gone
  when the run ends. One that no run takes is gone after an hour, and all are when the server stops; one that is killed
  leaves them in its temporary folder, where its own user alone may read them. Downside: a load that fails is sent its
  files again.
- **The server does nothing as itself.** Whoever does not show who they are is refused before their request is looked at. A
  connection that does not open as the caller is refused by name: a DuckDB file, which has no users to grant to, and one
  that names a password. So is a view that reads a file of the server's machine (`sourceUrl('file:...')`), in the same
  words whether the file is there or not.
- **The ordinary caller makes no table** ("What a person is granted", below). Their load lands and is refreshed from; an
  ingest whose tables nobody has made yet, or a deploy, is refused in Postgres's own words, and nothing of it stays.
- **What landed stays landed.** So an answer whose `next` holds `failed` is still an answer, `200`; a refusal of the
  command itself is a refusal, and nothing follows it.
- **A run ends at the server's time limit** (`--run-deadline`, 10 minutes unless set), and where its caller leaves. A load
  that is stopped leaves nothing, and is sent again, its files too; where it had landed by then, it stays, and what was to
  follow it is named as failed. A load that needs longer goes by the command, which sets no limit.
- **A file is bounded as every request's body is** (`--max-body`, 64 MiB unless set).

## What was tried, 2026-12-25

| Tried by hand | What it answered |
|---|---|
| The call in the three builds: a load, a refresh, a deploy on three databases; a refusal | the same bytes, 10 of 10 |
| A statement by Snowflake's SQL API, with a page's `Origin` | 673 ms; a page may read the answer |
| `PUT` of a file by it; the REST API's link for a stage's file | refused; a link for reading only (2026-12-26: it gives one for sending too, which a page may not use) |
| In one request: a temporary stage on a public `s3://` address, a `COPY` from it, a read | 5 rows, 1,921 ms |
| `FILES` naming one file of a stage; a missing one; one with a space and a quote in its path | it alone; an error; it |
| In one text: `LIST`, one file's header beside a neighbour's, the `COPY` | its checksum, its header, its rows |

The `COPY` was in a transaction, with a batch's number beside each row and the file's name, line and checksum. A
private bucket was not tried. On 2026-12-26, on a stage of Snowflake's own, a load took its file away where it landed,
where it had landed before and where it was refused, and left the files whose names begin or end as its own does. The same
day a page in a real browser sent chosen files to a private bucket of S3's, and Snowflake loaded them from there and took each
away (`//datacube:file_chosen_on_s3`, by hand: 13 of 13 checks, by links of the trial's own; and then 15 of 15, by the links
lite's server gives, with a key that may only put files, the file's size signed). The call adds 200,422 bytes to the
WebAssembly module (1.9%; 83,445 gzipped) and 1,900,544 to the native library (2.0%), on Linux x86-64. It adds nothing to the
grid page until a page's runner uses it, and that pull request measures it first.

## What a person is granted

The user, 2026-12-25: "Obviously some lakehouse service identity is going to create the views, users are not going to be
able to create stuff". So whoever runs the lakehouse deploys, which makes each table (amended 2026-12-28,
docs/designs/2026-12-28-who-makes-and-who-loads.md: until then the first load of each ingest did). A person who loads or
refreshes makes nothing. On Postgres and on Snowflake they need:

| | On its schema | On its tables |
|---|---|---|
| An ingest they load | `USAGE` | `SELECT`, `INSERT`, `UPDATE` on each dataset's table, on `batch_metadata`, and on `batch_lock` (Postgres: one in the schema; Snowflake: `batch_lock_<ingest>`); where it keeps business dates, on `batch_dates` too |
| An ingest whose views they refresh | `USAGE` | the same |
| An ingest that a view reads | `USAGE` | `SELECT` on the same |

On Snowflake also `USAGE` on the database, on the warehouse and on the stage a file is read from (`READ` on a stage of
Snowflake's own, and `WRITE` for the load to take away a file it was sent). On Postgres also `CONNECT` and `TEMPORARY` on the
database, which everybody has there unless it was taken away: a file's rows wait in a temporary table. What else a load makes is
its session's own too, and needs no more. A table that nobody has made yet is named, with the deployment
to deploy, and nothing of that load stays.

A deploy asks the database to make a table or a schema only where it is missing (`BatchLanding.whereMissing`), since
Postgres and Snowflake refuse `IF NOT EXISTS` to whoever may make none, though it is there. On BigQuery it asks with
`IF NOT EXISTS` for a schema, and on Databricks for both: whether they refuse that too is not tried.

## What it will not do

- No runner writes SQL, compares rows or decides what a batch holds. No second way to plan. No sign-in of lite's own.
- No folder or pattern of files, and no address on any database but Snowflake.
- Nothing for BigQuery or Databricks.

## The proof

- **The call:** cases for the three commands among those every binding answers alike (`lite-api-cases.json`).
- **Each runner:** shared cases, made before the first: a small model, its files, and what each table holds after each
  batch. The Java runner passes them first, on DuckDB.
- **Snowflake,** with `run-cloud`: the same batches; a load by address reads a stage the test fills itself. A link's
  signature is held to AWS's published examples, and a page's sending to a small server of the test's own, until there
  is a bucket.

## The order of work

Small pull requests, tier 2, each useful alone. A runner that answers otherwise than Java's is a defect, not a row.

1. `deployment/plan`.
2. The runners' shared cases, passed by the Java runner on DuckDB.
3. A page on its own DuckDB: load, refresh, deploy.
4. Python on DuckDB.
5. A load by address on Snowflake, the `load` command first.
6. A page on Snowflake: refresh, deploy, load by address.
7. The checks of a file's lines, for a page and for Python.
8. A file chosen on the computer: the link, the sending, the load.
9. Python on Postgres, then on Snowflake.
10. Once sign-in is on `main`: the server call, its links, and the two pages it amends.
11. A page on lite's warehouse: refresh and deploy, then a load. It rests on neither 8 nor 10, which waited, 8 for the
    user's word and 10 for sign-in, so it went before them.
