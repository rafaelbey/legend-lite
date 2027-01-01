# A property is read through a list of objects in a runtime's JSON

**What was wrong.** A class whose objects a runtime gives as JSON (`JsonModelConnection`) may declare a list of objects
(`firms: Firm[*]`). A property read through one (`$src.firms.name`) was computed over nothing until the runtime's JSON
was read from the runtime (`json-connections.md`), and refused by name since; so was whether such a list is empty.
(A list of plain values, `tags: String[*]`, is read since #535.)

**What changed.** The property is read from each object: a list's own lists are joined into one, and an object without
an optional value gives none. One object where the class declares a list is the list of it, as legend-engine's reader
takes it, and an absent or null list is empty. `isEmpty()` and `isNotEmpty()` of the list count its objects. A plain
list below an object (`$src.main.tags`) is read by the same native as one at the top (`valuesIn`).

What the class says is held, as legend-engine holds it: a required object or value the JSON does not give raises where
it is read through, and so do fewer or more objects than the multiplicity allows. What is required is required of the
object above it: below an optional object that is not there nothing raises, and below one that is, what its class says.
Each object of a path is checked once, on its plain path: until then the statement doubled with every required level.

A date read through a list is read as any date of a JSON source is (`ListEncodings.valuesIn`): by its own offset, and
refused where the database would cut its digits.

A list projected (`project([x|$x.key, x|$x.tags], ['k', 't'])`) has a row for each value, in the JSON's order: the
record's, then the value's in its list. An empty list has one row with an empty cell. So does a list a function gives of
one (`sort()`, `distinct()`, `concatenate`, `map`, an `if`), and a `take` or a `slice` keeps the first of those rows
(`DataSources.elements`: each value read beside its place in the list). A query's `map` over the property is a map of the
list (`Substitution.listOfADocument`): it was applied to the list as to one value, a raw error of DuckDB's. An element a
function gives nothing for has no row, and nothing after reads it (`CollectionLanes.buildsEmptySlots`, which knew only the
lists a query writes). Under a sort of the query's own the values keep their order in each record, wherever the sort
stands: Pure's sort is stable, and SQL's is not. Lite put the list in one cell, for a list of
plain values too, but for `concatenate`, whose rows came in no order.

legend-engine was asked (4.145.0) and answers none of these: any projection over a JSON connection is refused, "Found
unexpected connection type for TabularDataSet Query: JsonModelConnection" (F178). What this stands on is its own Pure:
`meta::pure::tds::project` (`core/pure/tds/tds.pure`, line 321) maps the objects in order, and for each column gives a row
for each value, or one row with `TDSNull` where there is none. The stress corpus's rows, by its calculator, are the same.

Two lists side by side are refused by name, as two to-many values in one projection are. That same Pure gives every value
of the one with every value of the other. Lite put each list in its cell.

**Measured.** 50 transforms over such a class, asked of legend-engine 4.145.0 and of lite, over a record that has
everything, one with empty lists, one without them and one with nulls:

| | same rows | both refuse | other rows | lite alone refuses | legend-engine alone refuses |
|---|---|---|---|---|---|
| before | 1 | 5 | 0 | 44 | 0 |
| after | 38 | 4 | 2 | 5 | 1 |

The two: a date-time, written with nine digits of a second as lite writes any, and `average()` of an empty list, which
lite leaves empty and legend-engine's Java makes 0.0. The one: a null among a list's objects, an optional property read
of it, where legend-engine raises for a required property nothing reads.

84 more, of required and optional objects below one another, each there, absent, null or without its own object: 57 the
same rows, 27 refused by both. A null among a list's objects is one that gives nothing: an optional property read of it
is no value, a required one raises.

Two list functions one after the other over a projected list, every pair of 14 and 25, and a `take`: 556 queries on DuckDB
and on SQLite, against the same computed in Python by Pure's rules: 522 the same rows in the same order, 34 refused by name
(`sum`, `size` or `joinStrings` of a list that a `map` gives). 42 more, of other types, sorts, filters and cuts before and after
the projection: none has other rows but the ones under "Seen beside it".

In the stress corpus 28 refused tests answer the rows they expect, and none turns wrong.

**Left.** Two lists side by side, as Pure combines them. SQLite, MariaDB, MySQL and BigQuery read a list's values by
position and write the list again for each read, so this projection's statement is long there (one list of plain values: 400
characters on DuckDB, 5,500 on SQLite).

**Refused by name.** A list of objects as a value (`$src.firms->size()`, a fetched child); `map` and `filter` over a list
inside a transform, `filter`, `take` and `drop` over one in a query's column; a computed property of each object; an association's end read through a list. H2 refuses these lists
as it refuses lists elsewhere: its floor file has a line for each test.

**Seen beside it, open.**
- A class's `groupBy` by such a list groups by the whole list, where Pure groups by each value. An aggregate over one reads
  the whole list as one value: `agg(x|$x.tags, y|$y->count())` counts 1 a record, `max()` gives the list, `sum()` is a raw
  error of the database's. All as on `main`.
- `sortBy(x|1)`, a constant, is written `ORDER BY 1`, which a database reads as its first column: the rows come sorted by it, on `main` too.
- `$src.firms.size->count()` is refused with a raw message (`serialize leaf 'p' references column 'aggregate
  ...count''`); `size()` answers.
- `$src.a.b->isEmpty()`, where the object asked about is itself inside another, is refused with a raw message ("The type
  ... is not supported yet!").
- `average()` of an empty list in a model-to-model transform: legend-engine's Java gives 0.0, lite nothing (S19 is about
  the relational one only).

**Tests.** `JsonM2MIntegrationTest`: `aListOfValuesIsAList`, `oneValueOfAListIsAListOfOne`, `aListIsAskedLikeAnyOther`,
`aPropertyIsReadThroughAListOfObjects`, `aReadThroughAListOfObjectsIsComputedOver`,
`aDateOfAnObjectOfAListIsReadWithItsOffset`, `anObjectOfAListIsWhatItsClassSays`, `whatIsRequiredIsRequiredOfTheObjectAbove`,
`theChecksOfAPathAreWrittenOnce`, `whetherThereAreObjects`, `aQueryFiltersOnAList`,
`aProjectedListHasARowForEachValue`, `theFirstRowsOfAProjectedList`, `aProjectedListUnderASort`, `aListOfObjectsAsAValueIsRefused`.
`DataSourcesDeliveryTest.aProjectedListIsOrderedByItsRecordsPlaceThenItsElementsOnEveryDatabase`: the order in each
database's SQL. H2 refuses a list as rows by name.
