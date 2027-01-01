# A graph fetch answers objects; the JSON is written outside the database (2026-12-25)

**Signed off:** Not yet signed off.

**In one line:** the database gives each fetched object as an object, its values with their types, and Java writes the
JSON from it. Today the database writes the JSON text itself, and Java passes that text on.

**The question this answers** (the user, 2026-12-24): "we want to see if makes sense to return typed objects from the
database like structs instead of json strings from m2m and graph fetch - I'm not 100% sure it's possible or even the
right thing to do". **Possible: yes, measured. Right: yes, for correct answers and for readers that want values. Not for
speed: a JSON answer costs the same.** Model to model is one road with graph fetch (its design, signed 2026-12-25), so
one change covers both.

## The problem

```
today   SELECT CAST(json_object('name', t.NAME, 'born', strftime(t.BORN, …), 'addresses',
               (SELECT json_group_array(json_object('city', a.CITY)) …)) AS VARCHAR)
then    SELECT {'name': t.NAME, 'born': t.BORN, 'addresses': (SELECT list({'city': a.CITY}) …)}
```

1. **The types are lost.** A date is text before it leaves the database. Asked for Arrow, lite sends one column of JSON
   text, and legend-engine's door refuses; a Java caller gets a string to parse.
2. **How the JSON is spelled is done in SQL, per database.** Leaving out nulls is a merge-patch trick
   (`SnapshotEnvelope.mergePatchObject`), a date's text is a wrapper (`Fold.jsonDateWrap`), the whole is cast to text
   (`Lowerer.conformJsonEgress`). It keeps costing bugs: #605's review of 2026-12-25 found an empty list written where the
   option leaves it out; on SQLite the same option fails for an object of three properties; one of a single property keeps
   its null.
3. **It is the one answer that is still text.** `Class.all()` and `^Class(...)` already answer objects.
4. **At legend-engine's door the text is read again,** character by character, to put its key names in (register S465).

**Measured** (DuckDB 2.0.1, lite's own SQL and the same SQL building objects, warm, milliseconds, 4 cores; the answers
were the same but for a date's zone):

| | JSON from the database (today) | objects, JSON written in Java | objects, values read |
|---|---|---|---|
| 1,000,000 flat objects, 5 properties | 293 to 298 | 260 to 265 | 101 to 106 |
| 200,000 people, each a home and 5 addresses | 350 to 356 | 395 to 402 | 280 to 326 |

## The rulings it rests on

The print rule: typed results come back to Java, and the edge prints the text; the product's SQL never imitates it. The
text rule. Tenet 3 of the six (re-spell, never re-compute). G1 (one road), G4 and G11 (the plan is data), G6. It changes
no ruling.

## The approach

1. **The plan says what the object looks like,** as data: for each node its properties in order, each with its key as
   written, its type, and whether it is a list; and what the reader asked of the writing (the type's key, leave out
   nulls, leave out empty lists). It is the fetch tree the planner already has, kept in the plan's one column.
2. **The SQL builds objects with the node `Class.all()` uses** (`SqlExpr.StructLit`, a list for a to-many). DuckDB,
   BigQuery, ClickHouse, Databricks and Trino hold it natively. H2, SQLite, Postgres, MariaDB and Snowflake hold it as
   their own JSON, read back by the plan's types, as they do for `Class.all()` today.
3. **Each format has one writer of a nested object:** lite's JSON, legend-engine's JSON at its door, Arrow. The options
   of 1 are decided there, once, for every database.
4. **"Not there" is not "empty".** Only a subtype's own properties can be missing from some objects. Each object says
   which type it is, the plan lists each type's properties, and the writer leaves the others out.

No new mechanism: the object node, its decoding by the plan's types, and the writers all exist.

**Deleted by the end:** `jsonDateWrap`, `mergePatchObject` and the cast to text, for answers; the re-reading of a
fetch's JSON at legend-engine's door.

## What it will not do

- Change a JSON answer. The bytes stay as they are on every door; that is the test.
- Remove JSON from SQL where a query asks for it: `serialize(...)` used as a String inside a query, a Variant, `toJson`.
- Promise speed for JSON answers.

## The proof

- Every graph-fetch and model-to-model test on every door and database answers the same bytes: the corpora, the PCT
  suites, the stress corpus, both judges.
- New: a fetch in Arrow is a struct column with its types; the options on every database, the three bugs above among
  them.
- The table above measured again on the finished build. On a database that holds objects as JSON, a JSON answer is read
  and written again instead of passed on: not measured yet, so step 2 starts with that number, on H2 and Postgres.
- SQL size pins of the fetch families only go down.

## Tier and landing

Tier 2, `core/`, after model to model's steps 3 and 4 (they change the same builder). Three pull requests, each leaving
one way to answer: (1) DuckDB and lite's JSON, legend-engine's door with it; (2) the other databases, with no work
of its own on BigQuery (the user, 2026-12-25), which already builds objects by the same node; (3) the options, the
deletions and Arrow.

## For the user's decision

1. Do it, after model to model? Recommended: yes.
2. If the JSON databases turn out slower for a JSON answer (step 2's number), accept it for one road? Recommended: yes up
   to a fifth slower, and bring it back to you above that.
