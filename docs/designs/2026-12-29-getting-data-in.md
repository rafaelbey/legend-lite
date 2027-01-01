# Getting data in: a delivery is all its files

**Signed off:** the user, 2026-12-29: "Okay do it", asked "Do you approve this design, including refusing empty files?" after
being told that it reverses the ruling of 2026-12-22 by which a feed of changes may be empty, and why.

It comes from a story played on DuckDB, Postgres and Snowflake: a desk brings in a new feed, three files of trades and one of
prices every evening, with four weeks of history to begin with. It stands on `2026-12-25-load-and-refresh-from-anywhere.md`
and `2026-12-28-who-makes-and-who-loads.md`.

## The rule

**A delivery is all the files that belong together. It lands whole or not at all, as one batch. What would lose data, or
hide that some is missing, is refused by the file's name until you say that it is meant. What only adds lands, and the load's
answer says so.**

The worst case today: a prices file with no rows lands without a word, and everybody reads Wednesday's trades at Tuesday's
prices.

## One feed, followed through

```python
ll.load(MODEL, DEPLOY, "desk::Trades", {"TRADE": ["emea.csv", "amer.csv", "apac.csv"]},
        rows={"TRADE": 240}, attributes={"businessDate": "2026-11-25"})
```

1. **The three files land together:** one batch, and one row in the record that names all three.
2. **One evening the prices file is empty.** The load is refused and nothing lands. The views wait, and readers stay on
   Tuesday, right and complete, until the real file comes.
3. **One evening a file is cut short.** It has 236 rows and 240 were sent: refused.
4. **New York adds a column, VENUE.** The evening goes on, and the answer says that VENUE was not read. If the desk wants it, it
   adds it to its model, deploys, and sends that evening's files again.
5. **Monday's prices were wrong, seen on Tuesday morning.** The desk sends the right file for Monday, as today, and everything
   that reads it follows.

**The history is twenty such deliveries in a loop,** one an evening, the oldest first. Each evening keeps its own date, and a
trade that was amended later ends up right. All 60 files in one load works too, where no trade is in two of them, or where the
model says which one wins (Legend's own `TakeMaxVersionFieldRecord(versionField='DAY')`). Either way lite says, truly, that it
knew none of it before today.

## Choices

| Question | Recommended | Downside, or why not the other |
|---|---|---|
| How to give many files | A list, on every road; `--file TRADE=emea.csv --file TRADE=amer.csv` on the command line. No folder and no pattern. | You name each file. That is the point: a folder loads what happens to be there, and nobody hears that New York's file did not come. |
| A file with no rows | Refused, each file by itself, in every feed. Today only a whole-table feed is asked. For one evening: `may_be_empty=["PRICE"]`. For good: the model's tag of today, `keepAtLeast = 'PRICE 0%'`. | **Changes a ruling of 2026-12-22,** by which a feed of changes may be empty. A feed that is rightly empty some days has to say so once, and so does an export that writes empty parts. |
| How many rows were sent | `rows=`, if the sender says it. The database counts and compares. | Without the sender's count, a file cut between two lines still lands. Lite does not guess at "fewer than usual": a holiday would stop a good load. |
| A column that the model lacks | Not read, and the answer names it. Every format is read by its columns' names, as Parquet and JSON are today. | Two gaps at first: JSON stays silent, since each line has names of its own; and a CSV file that Snowflake reads from a bucket keeps today's rule, since the caller cannot see its header. |
| A column that the file lacks | Refused, optional or not, as CSV and Parquet are today. Where it is meant, say so for that load: `may_be_missing=["VENUE"]`. JSON is held to the same: a column that no line of the file names is missing. | Once VENUE is deployed, a region that has not switched yet has to say so. Landing it as empty instead would wipe what was there: a trade sent again without its book loses its book, without a word. That is what a JSON file does today. |
| Where the fault is | Snowflake names the row too. Half a Parquet file is called that, and no longer blamed on the model. After that, all three name the row for every fault: today a wrong date is told by its column alone. | On DuckDB and Postgres, numbering rows costs 0.13 to 0.28 s for a million rows. |
| Who loaded | The account the database names, kept in the record. | Through lite's server it is the server's account. A DuckDB file has no accounts. |

**Legend's words.** Its open loader keeps `file_paths`, `filesLoaded` and `incomingRecordCount` for each batch, and can refuse
an empty one (`FailEmptyBatch`). Lite writes the first and the third today, and takes the second. For the account it has none.
What its lakehouse does with a CSV column it does not know is not public.

*Amended 2026-12-29, as step 1 was built:* **a file of 0 bytes is a file with no rows,** in CSV and JSON alike: refused as
empty, and landed where it may be. A CSV one was refused for its header, even where the load said that it may be empty. A
Parquet file of 0 bytes is no empty file but a broken one, and is called that whatever the load says: `the file
'prices.parquet' is not a whole Parquet file: it has no bytes`. A file named by its address is read before its size is
known, so a CSV one of 0 bytes there is still refused for its header.

*Amended 2026-12-29, as step 3 was built:* **in JSON, the field that marks a row deleted may be on no line of a file,** where
the dataset has no such column: a sender that writes it only when something is deleted would otherwise be refused every quiet
evening. The load's answer says it, `no_deletes: the file 'trades.json' has no field GONE`, so that a sender who renames the
field is seen the same evening. In CSV and Parquet, whose files name their columns, it is refused as any other.

*Amended 2026-12-30, as step 4 was built:* **the place is said as an editor numbers it:** `the file 'emea.csv', line 118: its
column DAY is not written as yyyy-MM-dd`, the header being line 1, on every database, whatever lines the values before it
take. A Parquet file has no lines: `row 117`. A line ends where a row does, or
at a line feed inside a value, on every database. On DuckDB a row of the wrong width in a CSV file of over 1 GB is told in
DuckDB's own words. Where only the row is known (on DuckDB, a file with an empty line between its
rows; on Snowflake, a JSON one whose values are not one a line) it is said as that: `row 118, its header counted`.

**DuckDB cannot read one kind of header:** one with a line break in a column's name, where the file's lines end in another kind of
line break. Excel writes such a file where a heading is broken over two lines. DuckDB's reader finds no rows in it and says
nothing, so lite refuses it: `the file 'emea.csv' has a line break in the name of a column, and its lines end in another kind of
line break, which its database cannot read: write the names of its columns on one line`. Postgres and Snowflake land it.

**It is looked for only once a load is refused.** Numbering every row made the load of two million rows on DuckDB take twice as
long (2.1 s to 4.4 s): the file is then read by one thread. So a load that is right costs what it did, and one that is refused
reads its files a second time.

## The same file twice

- The same files again, in any order: nothing lands, as today.
- One file named twice in a delivery: refused.
- A file that landed before, now among others: refused where its rows have changed since, as today, and always where the table
  only grows, since its rows would be there twice. An id of its own (`request=`) says that it is meant.

## What a person reads

| What happened | What lite says |
|---|---|
| no rows | `the file 'prices.csv' is empty: say that it may be (--may-be-empty PRICE)` |
| fewer rows than were sent | `the files of TRADE have 236 rows, and 240 were sent` |
| one trade in two files | `the files 'emea.csv' and 'amer.csv' have rows with the same ID` |
| a column that the file lacks | `the file 'emea.csv' has no column BOOK: say that it may be missing (--may-be-missing BOOK)`; for one the model marks `[1]`, `... has no column QTY, which the model says every row has` |
| half a Parquet file | `the file 'prices.parquet' is not a whole Parquet file` |
| a bad value | `the file 'emea.csv', row 117: its column DAY is not written as yyyy-MM-dd` |
| landed, with something odd | the usual answer, with `not_read: VENUE` beside the counts |

## What "is it ready" will read

A load writes what it writes today, and more names in the same record. So rule 4 of
`2026-12-29-data-products-are-the-public-interface.md` holds as it is written:

| What happened | A reader sees |
|---|---|
| three files in one load | the new date, once; no part is ever seen, by a barrier either |
| files that come hours apart, a load each | yesterday, until the load that says `last` |
| a delivery refused | yesterday: there is no batch |

Another team sees only that number, time and date, never a file, a count or an account. Whoever loads may do all of this, and
still needs no right to make anything.

## Left out, and why

- **Taking a delivery back** (rows that should never have come, which a corrected file cannot remove). It is wanted, and it is
  the largest piece: the views that read the delivery have to go back with it, and tables that only grow must learn to leave out
  rows. It gets a page of its own after these four. Tried by hand on DuckDB and Postgres: right with the views, and wrong
  without them.
- **What rights each account needs:** already signed, as the third part of `2026-12-28-who-makes-and-who-loads.md`.
- **Being told that a file is late:** lite runs nothing by itself. The team's scheduler knows the hour.
- **Setting bad rows aside:** ruled on 2026-12-24: a load is whole, and rules check what landed.
- **Compressed files, a trailer line, Excel, Avro:** nobody in the story had one, and unpacking is one line in the caller.
- **A dry run:** useful, and most of the need goes once a delivery can be taken back.
- **Two feeds in one load:** the barrier already holds readers until both are in.

## What was tried (2026-12-29, lite with the second part of the access work)

| What | Result |
|---|---|
| A feed of changes given a file with no rows | lands without a word on all three; a feed of events too, on DuckDB and Postgres |
| Twenty evenings, a delivery each, one trade amended later | right on DuckDB (16 s) and Postgres (60 s) |
| Several files into one waiting table, and which file each row came from, in SQL by hand | works on all three |
| A CSV file read by its own header, a column more and in another order, by hand | works on all three |
| A whole table sent in two parts, a load each | the second part ends the first's rows (on DuckDB): a list is the only way |
| A trade sent again by a JSON file without its book (DuckDB) | lands, and the book that was there is gone, without a word; the same as CSV is refused |
| Prices taken back by hand with the views that read them, then the right file | right on DuckDB and Postgres. Without the views, readers keep the wrong prices until the right file comes |
| The row of a bad line on Snowflake | Snowflake says it, and lite drops it. As lite writes its check the row is wrong; a small change makes it right |
| Half a Parquet file on Snowflake | it answers that the file has no columns at all, which is how to tell |

Not tried: taking back on Snowflake, the twenty evenings on Snowflake, tables in an Iceberg catalog, the browser.

## Order, each on DuckDB, Postgres and Snowflake

1. A file with no rows is refused. The smallest, and the one that gave wrong numbers in the story.
2. Many files in one delivery, with the count of rows sent, and the files and the account in the record.
3. Files read by their columns' names: one more is told in the answer, one missing is refused, JSON's too.
4. The row and the file named in every refusal: Snowflake and half a Parquet file first.

**What it changes in signed pages:** the empty feed of changes (register `snapshot-empty`, 2026-12-22); "one file for each
dataset" (`history-target`); a CSV file's columns in the model's order (`ingest-csv-layout`). "No folder or pattern of files"
(2026-12-25) stays.
