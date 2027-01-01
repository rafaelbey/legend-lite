# Step 2d: a JSON column in a table's own mapping (measured and tried 2026-12-29; its first piece built the same day)

A class one of whose properties is a document that a table's column holds (`firm: Binding s::Json : [db]PERSON.FIRM_DETAILS`), queried as it
is, with no mapping in Pure over it: `Person.all()->project([p|$p.firstName, p|$p.firm.addresses.name], …)`, in a filter, in a fetch. The
measure is legend-engine's own JSON column tests (`bazel build //spec:semi_structured_verdicts`).

## The measure, from a fresh run

On the code of step 2c (`claude/sleepy-cray-7wgmr2`, 2026-12-29): **33 of 156** are right, as on `main`.

## What is built: the first piece (2026-12-29)

The table's own mapping reads the document as an object of its single plain values (`BoundDocument`) and leaves the rest out. What it
leaves out now takes step 2c's reader, the document as a record of its row:

| | |
|---|---|
| When the rewrite looks | The normalizer stamps on a set whether one of its lines is read through a Binding (`ClassBinding.Relational.throughBinding`); a query is looked at only where its mapping has such a set (`ClassSources.mayHoldDocuments`). No set's code is compiled to tell. |
| What it writes | A read that the set's own object has stays as the program wrote it, **to the byte** (checked on the SQL of all 171 JSON column questions: one moves, `ways/row_o`, refused before). Any other read of the document is the record's: a list, what lies behind a list, an enumeration, a class inside itself, whether an object is there. |
| A row for each | A read of the query's own has a row for each object on the way, as one over tables has, so two values of the same objects stay beside each other (`orders.item`, `orders.qty`). A line's list stays one list. |
| Once only | A query that reads a record already has been written, and is not asked again. |
| A line too | A line of a mapping in Pure reads an enumeration of the document so (`kind: $src.doc.kind`), refused before. |

**Measured.** Legend-engine's JSON column tests: **33 -> 44 of 156, none lost** (the trial's 47, less three that read a value behind two
joins, which the trial sent to the record and the old reader still refuses: below). Its mapping-feature tests 348 of 540 and its model to
model tests 45 of 334, as before. Its emitted tests (`scripts/corpus/parity/emit-rows.tsv`): six go from refused to the same answer, and
one from refused to **another number of rows**, the difference below. The stress services `SD_Flatten` and `SD_FlattenLegs` pass; the
matrix (345 of 359), nested JSON (232 of 242) and the copied services (5,640 of 5,713) have the same lists; the lean SQL baseline does not
move. The step's own questions, `worked-answers/table-column.txt`: 29, of which 26 answer (3 before) and 4 are refused by name. H2 writes
no list of a document yet (18 floor lines).

**Tests whose answers move** (each from a refusal to an answer; accepted by the user, 2026-12-29: "moving to correctly answered
always good"): `BindingMappingIntegrationTest`'s
`refusesWhetherItIsThere` (now `asksWhetherItIsThere`: `$d.body.dates->isEmpty()`, in a column and in a filter, and
`$d.body->isEmpty()`; behind another class's objects and in a fetch it is still refused), `refusesWhatItDoesNotRead` (now
`readsWhatItsOwnObjectLeavesOut` and `readsItsLists`: an enumeration, a class inside itself, a list of values and of objects; a format but
JSON is still refused) and `aPropertyDeclaredAgainIsTheSubclasss` (a to-many property a subclass declares again is a list); the worked
answer `ways/row_o`.

**Left of the step, in the order to take them:**

1. **One item of a list by its place**: `orders->at(0).item`, and what the first-of-a-list fix refuses (`orders->first()` read for a
   property an object may lack, or handed to a function). A document's list has an order; the reader has no cut over it yet. Five of
   legend-engine's tests, the four `NJ_First` stress services, `own/at`. With it, a ruling: `at(n)` past the end of a list raises on every
   database, but of an empty list DuckDB answers no value where Pure and SQLite raise (`FOLLOW-UPS.md`).
2. **A fetch straight over the table's class** (`own/fetch`, `ways/row_g`), and "is it there" behind another class's objects.
3. **A value behind two joins** (`boss.boss.doc.first`, three of legend-engine's tests): the old reader's own gap, a navigation of several
   steps to an embedded object; one join is read.

**After the reviews (2026-12-30).** A line's list of a document that a join leads to, of values or of objects, is refused by name
however the line comes to it: by a path (`bs: $src.boss.doc.orders.item`, `$src.boss.doc.tags`, `$src.subs.doc.orders.item`), by a
function of the document (`$src.boss.doc->map(d|$d.orders.item)`) or inside one. The first review found it fetched out of order on
DuckDB. Reading it as a row for each value put the fetch in order and broke its `toOne()`, `at()` and `distinct()` (the second
review), so that fix is withdrawn. A refusal where a path's read is chosen missed the same list reached by a `map` or a `filter` (the
third review), so the refusal is where every read of a line is evaluated, and asks where the read's objects come from. The cause,
nothing that says where a value of such a list stands once its rows are joined, is a piece of work of its own (the follow-ups).
The review of the whole diff found the query's own code out of order the same way
(`$x.boss.doc->map(d|$d.orders.item)->joinStrings(',')`, `$x.subs.doc.orders->first().item`): the query's own reads are asked the
same question, and there such a list is only a column of its own, a row for each value, which has no order to lose.
`main` refuses every read of a JSON column under a mapping in Pure, and every read of a document's list by a query's own code; the
document's own lists and a single value through a join answer as they did. Worked answers `table-column`, the group `joined`.

## What is built: the second piece (2026-12-30)

**A JSON column of rows that a relation function makes** (`*s::Row: Relation { ~func s::rows():Relation<Any>[1]  doc: Binding s::Json :
$src.DOC->toOne() }`) is read as a table's is. Legend-engine writes its `simple`, `flattening`, `inheritance`, `match`, `typeFunctions`
and `multiBinding` tests twice, over a table and over such a function; the second family stopped at the first read past a single
value ("property 'X' of embedded 'firm' … is not mapped", "multi-hop navigation … through an embedded/slot head").

| | |
|---|---|
| When the rewrite looks | The normalizer's stamp is on every kind of set (`ClassBinding.throughBinding`): a set over a relation function has it where one of its lines is read through a Binding. |
| Rows that keep their table's key | find their document by it, as a table's rows do: the same SQL. **A set's key is its own rows' and no other's** (`ClassSources.ownKey`): the key the set declares, else the key its rows start with (a table's primary key, a document's own), followed through each step that makes them. A filter, a sort, a cut, a select or a grouping that keeps it, and a column added beside it, leave it; a rename is followed, and so is a projection that passes it on. A step that cuts a key column out or gives its name to another column, a join, a concatenation, anything else: no key, and the document finds the record. Never the key that another set of the class declares. The review's two findings, 2026-12-30, were the two halves of this asked apart (which steps; a name looked up across the class's sets); `main` had the second for a table's set too, and gave rows each other's lists. One read that `main` answered by borrowing another set's key is refused now (a text column's document in a table with no key of its own): `FOLLOW-UPS.md`. |
| Rows with no key | find their document **by the document itself**: the frame holds one record for each document that the column holds, by its text, and a row joins to its own. Rows that hold the same document hold the same lists, so each has them; a row whose column is null has none. Legend-engine's own functions select no key (`select(~[FIRSTNAME, LASTNAME, FIRM_DETAILS])`), and a table that declares no key is read the same way, refused before. |
| What it costs | A join on a document's text, where a key gives a join on the key. Right, and not lean: `FOLLOW-UPS.md`. |

**Measured.** Legend-engine's JSON column tests: **58 -> 67 of 156, none lost**; its relation-function family 12 -> 20 of 46, each test
now answering what its twin over a table answers (20 pass and 26 fail in both, pair for pair). The step's own questions,
`worked-answers/relation-column.txt`: 36, asked on DuckDB and SQLite, all answered but the whole document as a value, refused as it is
of a table; H2 writes no list of a document yet (29 floor lines).

**Tests whose answers move,** each from a refusal to an answer (the user, 2026-12-29: "moving to correctly answered always good"): four of
`worked-answers/json-column.txt` over a table with no key (`col/bare_g`, `edges/nokey_ts`, `edges/nokey_os`, `edges/nokey_g`).

**What stops the 89 left** (counted from the run of 2026-12-30):

| Tests | What stops them | Whose |
|---|---|---|
| 40 | an object's class read from the document: `match` (14), `typeName` (12), a subclass's property (14) | step 5 |
| 17 | `explodeSemiStructured` in a mapping (one row for each item of a list) | a step of its own |
| 9 | one item of a list by its place (`firm.addresses->at(0).name`; two of them past the end of a list) | this step |
| 6 | a filter, a fold or a map over a document's list | this step |
| 3 | a value behind two joins (`manager.manager.firm.legalName`) | this step |
| 14 | one of a kind: three enumerations written as their names, three filtered lists whose rows with no match legend-engine's text writes otherwise, two unions over a column, two `array_size` over values with a null, `array_first`, `parseJson`, one property not mapped, one union flattened behind an association | `FOLLOW-UPS.md`, after the big pieces |

## The trial: a query's own read takes the reader that a mapping's line takes

Step 2c's reader (`SourceQueries.asHeld`, its column arm) is asked only of a mapping's lines. `trial.patch` (four edits in `SourceQueries`, 57
lines of patch) asks it of the query's own reads too, where a path goes into a column's document and the read is not already written so:

| | Before | With the trial | With the trial and the tests' data read (below) |
|---|---|---|---|
| Legend-engine's JSON column tests (of 156) | 33 | **47**, none lost | **61**, none lost |
| Its mapping-feature tests (of 540) | 348 | 348 | |
| Its model to model and graph fetch tests (of 334) | 45 | 45 | |
| `Row.all()->project([x|$x.id, x|$x.doc.orders.item], …)`, the worked answer `ways/row_o` | refused | the mapping's own answer | |
| The 43 other questions of `ways` and `edges` | | none moves | |

So the answer to the question step 2c's page was to get a paragraph on: **yes, the way step 2c reads a column serves a table's own mapping
as it is.** The column's value is a record of the row, the row's key its place, and a read of the query's is a line's read. No second
mechanism.

What the trial left for the design, each settled above but the last three:

- **When the rewrite looks at a query.** The trial looks at every query over a mapped class. It must look only where the mapping has a
  `Binding` line. A normalized set does not say so today (`MappingDefinition.ClassBinding.Relational` holds no line): the normalizer, which
  has the line (`PropertyMapping.binding()`), is to stamp it as a fact of the set, as it stamps a set's pinned properties, so that no set's
  code is compiled to tell.
- **Once only.** A query the rewrite has written is resolved again, and must not be written again: the trial leaves a read alone that
  already reads a document's own (`$held:`), and one that comes to the program's own path.
- **A fetch straight over the table's class** (`Row.all()->graphFetch(#{Row{id, doc{first, orders{item}}}}#)`, `ways/row_g`) stays refused:
  the graph builder reads the document as an embedded object. It takes the step that step 2c put on the table's rows.
- **"Is it there" straight over the table's class** (`Deal.all()->filter(d|$d.body.dates->isEmpty())`), refused today.
- **One item of a list, by its place.** `firm.addresses->filter(a|…)->first().name` and `->at(0).name` are how a query takes "the primary
  address" out of a list, and seven of legend-engine's tests ask it. A document's list has an order, which rows of a table have not, so the
  first is the first. A value of the first is answered since 2026-12-29 (below); `at(n)`, and what else is read of the first, is refused.

## The tests' data: a quoted cell whose quotes are written `\"` (read since 2026-12-29)

**Ruled and built, 2026-12-29.** The user: "okay". `CsvSeed` reads a backslash before a quote or a backslash, in a quoted cell,
as that character (register S191, amended). Legend-engine's JSON column tests: **58 of 156, none lost**. Three tests that ran
for the first time do not pass: two show the difference below (a filtered list with no match), and
`testSemiStructuredArrayFilterFirst` has lite's rows and expects the text `null` where lite's text is empty, which is the edge's
to write (`FOLLOW-UPS.md`). The 15 `SJ_` stress services do not stop there, as this page said: their data (`semi::SurfaceData`, written by
`scripts/corpus/build.py`) puts a document in a quoted cell with its quotes bare (`"{"ref":"TKT-1001",…}"`), which
legend-engine's reader of a line reads by taking each quote as a switch (register S191, the amendment of 2026-11-11) and
lite's reader refuses by name. `FOLLOW-UPS.md`. What was written before the ruling:

Seventeen of the tests stop before any query runs, at their CSV: a JSON cell is written
`"{\"legalName\": \"Firm X\"}"`. Legend-engine's loader of these tests reads it: `setUpDataSQLsV2` (`toDDL.pure:198`) calls `parseCSV`,
which is `CSVFormat.RFC4180.withEscape('\\')` (`CsvParseHelper.java:29`, read from the pinned source). Lite's reader (`CsvSeed.records`,
register S191, the ruling of 2026-11-10: "faithful to the real data") reads a quote inside a quoted cell where it is written twice, and
refused anything else by name. A trial (two edits in `CsvSeed`) read `\"` and `\\` inside a quoted cell: with it and the trial
above, on the code that has the fix below, **61 of the 156** are right, none lost. A change to the reader amends a row the user ruled, so it is theirs to rule.

## What the tests found once their data loaded

- **The first of a list, passed over. Fixed 2026-12-29.** `…->filter(a|…)->first().name` answered with every item that matches, not the
  first. The reader of rows passes over `first()` and `head()` of a list that a row leads to, as legend-engine's SQL over tables does
  (`pureToSQLQuery.pure:10543`, `processNoOp`; lite's `SyntheticHeads.filterBehindToOne`; the "not right yet" of difference 46). In a query
  over tables that is the recorded answer. In a line of a mapping in Pure it is wrong on any source, and it was answered: over tables on
  `main`, over a JSON document since #727, over a column since step 2c (`v: $src.orders->filter(o|…)->first().item` gave both items, and
  a fetch gave the source's object twice). Refusing the shape lost one of legend-engine's own tests, whose line is this very idiom
  (`testConflictVariableInMapping`: `$src.employees->filter(x|…)->first().firstName`) and whose data has one match. So it is answered:
  a value that each object of the list has (a property of `[1]`), read of the first, is the first of the list's values, which the reader
  answers as a question of the whole list, one value for each source object. What else is read of the first where the reader would pass
  over it is refused by name (`SourceQueries.firstOfAList`: a `map` or a `filter` of it, a property an object may lack, an object it
  holds, a `toOne()` of it). A fetch of the object the line gives, and `exists`, `isEmpty` and `size` of it, answer as before, and were
  right. Recorded: `worked-answers/first-of-a-list.txt`, 23 questions over a document, a column and tables; three recorded refusals now
  answer (a column of the first of a sorted list), as the fetch recorded beside each does. **For the user:** those three moved answers.
- **A difference from legend-engine, for the user.** `p|$p.firm.addresses->filter(a|…).name` as a column: legend-engine's JSON column
  tests expect only the people with an address that matches (`testSemiStructuredArrayFilterOnly`, `…FilterMap`); lite answers every person,
  with no value where none matches, as it does for a list over tables. Pure's own `project` keeps the row: a column whose function
  gives no value has a null (`tds.pure:337`, `if ($res->size() == 0,|^TDSNull(),|$res)`, read from the pinned source). Since the first
  piece is built, lite answers it, so one of legend-engine's emitted tests reads "another number of rows" in `emit-rows.tsv`
  (`relational-semistructured-array-operations`, `mapSuite / applyMap`: it expects Alice's two rows, lite gives Bob's too, with no
  value). **Ruled, the user, 2026-12-29: "keep"** (register `json-column-list-row-with-no-match`, difference 78): the row stays,
  in every edition. Legend-engine's own test of the first of such a list (`testSemiStructuredArrayFilterFirst`) keeps every row.

## What stops the other 95, with the trial and the data

| Tests | What stops them | Whose |
|---|---|---|
| 12 | a property of an object in a list, in a filter or a count (`firm.addresses->filter(a|$a.name == …)`, `->size()`) | this step |
| 7 | a read of several steps that the old reader still gets first | this step |
| 6 | a filter, a fold or a map over a document's list | this step |
| 5 | one item of a list by its place (`firm.addresses->at(0).name`) | this step |
| 1 | the first of a filtered list, right but for how the value of a person with no match is written (`null` in legend-engine's text, nothing in lite's) | `FOLLOW-UPS.md`, after this |
| 2 | the rows with no match, above | the user's ruling |
| 17 | `explodeSemiStructured` in a mapping (one row for each item of a list) | a step of its own, after this |
| 36 | an object's class read from the document: `match` (14), `typeName` and `@type` (12), a subclass's property (10) | step 5 |
| 9 | one of a kind: two `array_size` over values with a null, `array_first`, `parseJson`, two unions over a column, two enumerations written as their names, one column name that is not found | `FOLLOW-UPS.md`, after this |

**The finish line:** 47 with the trial's edits made properly, 61 once the tests' data is read; the 30 marked "this step" are its aim,
counted again when its design is written; 91 of 156 if all of them answer.
