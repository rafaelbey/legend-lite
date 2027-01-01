# A map over a navigation that reaches nothing (no corpus test)

**What was wrong.** `Person.all()->project([x|$x.id, x|$x.tasks.title->map(n|'a ' + $n + ' z')], ['id', 't'])` answered
`a  z` for a person with no tasks, and any function that answers a value for a null did the same: `map(n|7)` was 7, an
`if` its else. Pure's map over no element is no element. Over an optional value lite was right already (the user's
ruling of 2026-11-28, "Yes fix all map family"); a navigation to many was left out.

**What changed.** The same rule holds there: the function's answer stands only where the element is there
(`Substitution.appliedWhereItHoldsAValue`). No SQL size pin moves.

**What differs from legend-engine.** It answers `a  z`, finding F68 (register
`map-over-no-value`).

**What is left.** A map over the objects themselves (`$x.tasks->map(t|'a ' + $t.title->toOne())`, `$x.tasks->map(t|1)`)
still answers for a person with no tasks, and the second answers one row for two tasks,
where legend-engine answers two. So does
a map over `distinct()` of a navigation.

**Test.** `MapOverNoElementIntegrationTest`.
