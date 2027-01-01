# The store's `sqlNull()` in an arm of a `case`

**What was wrong.** A property mapped to `case(c, v, sqlNull())` (or `if`), found while reading other rows; no corpus
service had one. Over a number or a date the value read right, but `isEmpty` was false of it on every row. Over a text
the property was refused, and `coalesce` over such a case failed. A property mapped to `sqlNull()` alone was refused.

**Why.** `sqlNull()` is declared to answer an instance of a class, so the choice between it and a value was typed `Any`,
which is held as a JSON document, and its null as the document `null`, which is there.

**What changed.** Where a mapping's `case`, `if` or property chooses `sqlNull()`, it is Pure's `[]`: no value, of the
other arm's type.

**A second wrong answer, on the same road.** A String chosen by a column, `if($x.k == 'A', |'yes', |[])`, has the shape
of an enumeration's decode, and a comparison of it with a String was written over the column it tests: `== 'yes'` kept
no row, and `== 'A'` kept the row whose value is `'yes'`. Grouped by it, each code was a group of its own. Both now read
the column only for an enumeration. A mapped text met
it too, once it was no longer refused.

**Tests.** `StoreNullArmIntegrationTest`; 36 new corpus services (`UO_Arm*`): the last arm and the first, over a number,
a text, a date and an enumeration, projected, tested for absence, compared, sorted and grouped; and a literal text for two
codes, compared and grouped.

**Left.** On H2, grouping by an enumeration mapped over an expression (not a column) fails in the database, as before.
