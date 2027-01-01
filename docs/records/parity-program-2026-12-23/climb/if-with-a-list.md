# An if with a list on one side is a list

**What was wrong.** `if($x.id == 1, |'none', |$x.s->split(','))` wrote a `CASE` with a text on one side and a list on the
other, which DuckDB refuses with its own error. So did every reading of such an `if`: `size()`, `contains`,
`joinStrings`, `concatenate`. H2 and SQLite took it and answered wrongly: `if($x.s == 'A', |[1, 2], |$x.v)->first()` was
empty on SQLite where the one value was 7, and `toOneMany()->size()` 0 on both. And inside a lambda the `name` of an enumeration's value was read as a field of a struct:
`[DurationUnit.DAYS]->map(u|$u.name)`.

**What changed.** Where one side is a list, one value on the other is the list of it, and a value that is not there is
the empty list. What the SQL carries decides, not the declared multiplicity: a joined column is declared many and is one
value a row. An `if` of lists is concatenated as the list it is. The `name` of an enumeration's value is the value
itself, inside a lambda as outside one.

**Measured.** With the reduces that read a group as a list: `group-lists.md`.

**Tests.** `ScalarFunctionIntegrationTest`: `anIfWithAListOnOneSideIsAList`, `anEnumerationValuesNameInsideALambda`. H2
refuses both as it refuses lists elsewhere: a line each in `lanes/h2.txt`.
