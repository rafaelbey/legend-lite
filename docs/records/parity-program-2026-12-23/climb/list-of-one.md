# A property declared a list is fetched as one

**What was wrong.** A property its class declares a list (`names: String[*]`) may be mapped to one column, or to one
value of a source object. A graph fetch wrote that value alone, `"names":"Ann"`, and `null` where there was none.
legend-engine 4.145.0 writes `"names":["Ann"]` and `"names":[]`, over a relational mapping and a model-to-model one, at
the root and in a child. Nothing said so.

**How found.** Three of legend-engine's own model-to-model tests (`multiplicities`), once lists in a JSON record were
read as lists.

**What changed.** A fetched property's leaf says how many values the class declares, and a leaf declared a list that
the mapping gives one value is written as the list of it, without an empty one. On H2, which has no list filter, a list
written with one element is that list or the empty one. A derived property declared a list (`copy() { $this.names }:
String[*]`) is written so too.

So is a count of a source's objects (`desks: $src.desks->size()` to an `Integer[*]`). Under `removePropertiesWithEmptySets`
an empty one is left out, at the root, in a child and in an embedded object, as legend-engine does; one place writes an
object under that option now (`SnapshotEnvelope.object`). H2 refuses the option by name, as before.

**Not changed.** A table's cell holds the value, as legend-engine's does. A `String[1..*]` property on one column stays
refused (register `relational-mapping-type-at-compile`).

**How it was compared.** 60 queries that no test asks, over one model of list properties of every kind (columns,
constants, enumerations, joined values, an embedded object, a union, a derived property, a checked and a filtered fetch),
on `main`, on this change and on legend-engine 4.145.0. 22 fetches went from the bare value to legend-engine's list, 3
more where legend-engine fails, 32 answer as they did (21 of them as legend-engine) and 3 are refused as they were. No
answer `main` had right is lost. A list of values gathered through a join still writes `[null]` for a value that is not
there, on `main` and here: that is the next change's.

**Tests.** `ListOfOneValueTest`, on DuckDB, H2 and SQLite.
