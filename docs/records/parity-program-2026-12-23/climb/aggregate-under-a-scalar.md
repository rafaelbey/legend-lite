# A reduce that computes with its reducers (no corpus test)

**What was missing.** `agg(x|$x.v, y|$y->sum() + 1)` ended in an internal error, "aggregate reducer argument of kind
TypedCollection": `plus` is also a reducer (`$y->plus()`), so `+` between two values was read as one over a group.
`y|$y->isEmpty()` and `y|$y->sum() - $y->min()->toOne()` ended in another, "no row scope".

**What changed.** A reducer's arguments are read by their place: first the group's values (the reduce's own
collection, bare, made distinct or cast), then its constants. Read by their kind, any variable was taken for the
collection. So a `plus` written between values is arithmetic; whether a group holds a value is read off its values'
count; and a query's parameter is the value it is: `$y->joinStrings($z)` had dropped its separator, and `$z->isEmpty()`
would have counted the group. The path for a scalar over one reducer is gone: the path for several takes it.

**What is left.** A reducer over a parameter's list (`$z->count()` in a reduce) is refused. H2 reads a `joinStrings`
separator before a parameter has its value, so that one is refused there.

**Legend-engine.** 4.145.0 answers `$y->sum() + 1` alike (asked over 12 kinds of value, grouped, over no key, over no row
and over TDS). Its `isEmpty` in a reduce is wrong or refused (F40).

**Test.** `AggregateUnderAScalarIntegrationTest`.
