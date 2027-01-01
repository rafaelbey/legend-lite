# Functions over arrays in a mapping (6 tests)

**What the rows named.** 6 tests refused, "a mapping whose dynafunction lite does not have": `array_to_string`,
`array_size`, `array_max`, `array_sum`, `array_contains` and `array_sort` over `legs[*].hop`, a wildcard path into a JSON
column.

**What was missing.** Lite checked a wildcard path and an array's lambda as legend-engine does, and wrote neither.

**What changed.** `normalizer/SemiStructuredArrays` writes them as Pure's collection functions: an extraction typed
`'VARCHAR[]'` is a collection, a wildcard is a `map` over one (the rewrite the checks already had), and
`array_filter`, `array_transform`, `array_flatten`, `array_reverse`, `array_distinct`, `array_append`,
`array_concatenate` and `array_min` came with the six. `array_sum` and `array_to_string` answer nothing over an array
with no element, where Pure's `sum` answers 0 and its `joinStrings` the empty string, so each is a function of its own.

**How the rows moved.** SD_HopList, SD_LegCount, SD_MaxQty, SD_OnXnas, SD_SortedHops and SD_SumQty are `same`.

**What is left, each refused by name.**

- `array_size` and `array_transform` over an array of values, and `array_position`: legend-engine counts an element whose member is null or
  absent (4 for four legs of which two have a hop), and a Pure collection does not hold one (2). The owner's to rule.
- `array_to_string` over an array of Boolean: lite casts no Boolean to a String.
- `array_first`, `array_last`, `array_init`, `array_tail`, `array_slice`, `array_take`, `array_drop`, `array_reduce`:
  the same null, which lite's own `last`, `init` and `fold` over a mapped list still count.
- An array mapped as it is, which legend-engine answers as one text (its issue 5099).
- H2: lite writes no aggregate of a list there yet.
- SQLite: a null among a document's elements is counted through what derives a list from them (a filter, a
  reverse, a tail, a `map`, a flattening), and lost where they are joined with a list whose function may answer
  nothing (`$docs->concatenate($docs->map(d | $d->get('a')))`), joined with a value that may be absent, or chosen by an
  `if` beside such a list. SQLite's lists are JSON, where the place of an absent answer is a JSON null too, and the
  filter that drops the one drops the other; a list is read without it only where its text shows it holds no such
  place (`CollectionLanes.holdsNoEmptySlot`). DuckDB answers all of these.
- A `take` or a `slice` of a document's values with a null among them (`fromJson('[1,null,2]')->toMany(@Integer)
  ->take(2)`) still counts the null's place, and answers one value for two, on every database and on `main`. The
  other rule, the one that says where a list is built with such places (`CollectionLanes.buildsEmptySlots`), does
  not know a document's values hold any. Teaching it was tried: all 516 answers of the probe were then right on
  DuckDB and SQLite, but every statement that reads a document's values gains a filter (the lean SQL pins rise on
  each database) and H2 refuses two more of the pinned queries. A change of its own.

**Tests.** `JsonMappingIntegrationTest.ArrayTests`; legend-engine was asked each of its answers.
