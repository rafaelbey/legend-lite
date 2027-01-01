# toOneMany over stored objects

**What was wrong.** `x|$x.tasks.title->toOneMany()` in a projection answered the right number of rows, each value in a list
of one. `Person.all()->toOneMany()->project(...)` was a raw database error, and `$x.tasks->toOneMany().title` was refused.

**What legend-engine does** (probed on 4.145.0): it passes over the call inside a store query, as it does over `toOne()`.

**What changed.** The resolver takes the call off in two places before anything else reads the query
(`ChainNormalizer.withoutToOneMany`): on stored objects themselves, and where it is the whole value of a projection's
column, a group's key or an aggregate's values. There the column holds what it holds without the call.

**Not here, and why.** A call whose values a function reads (`->exists(...)`, `->count()`, `->isEmpty()`, `->contains(...)`
and the rest) stays as written and answers as it did. The call makes a list of each joined row, which `exists`, `find`,
`map`, `sort` and `take` need, since they cannot read plain values inside a row yet, and which makes `count`, `size`, `sum`,
`joinStrings`, `isEmpty`, `isNotEmpty`, `contains` and `in` wrong or refused. Both are one gap, the read of a list of plain
values reached through a join, which is being built on its own; with it the call can come off everywhere. Three attempts to
take it off further first each broke a query that answers today.

A call over what a function computes (`$x.name->toOne()->toUpper()->toOneMany()`), and a model-to-model transform's own
call, still answer a list of one. A list the query wrote keeps its check.

**Tests.** `ToOneManyIntegrationTest`.
