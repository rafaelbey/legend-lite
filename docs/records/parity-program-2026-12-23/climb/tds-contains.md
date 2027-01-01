# tdsContains

**What was missing.** `x|$x->tdsContains(q|$q.id, ...)`, its function's parameter named anything but the filter's, two or
more functions, and the form with its own operation under a renamed parameter, were each refused; 30 of the parity
program's function services ask for one.

**What changed.** Each function is applied to its object on the way into the resolver (`ChainNormalizer.ofItsObject`): what
it answers stands in the call as the object's own read, so no later pass binds a parameter, and the walk that looked inside
the functions for the reads they make is gone. The rows are compared cell by cell in turn, two absent cells the same, as
legend-engine compares them. A count of functions other than the table's columns is refused in legend-engine's words. The
resolver reads a sub-query it lifts, and a let's value, a second time, so a call already given its object's values is left
as it is.

**Not here.** A `tdsContains` inside another predicate, `$x.tasks->exists(k|$k->tdsContains(...))`, refused still.

**Tests.** `TdsContainsIntegrationTest`; 27 forms compared with legend-engine 4.145.0's own runner.
