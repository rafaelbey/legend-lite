# tail and init over a class's objects

**What was wrong.** `Person.all()->sortBy(x|$x.id)->tail()->project(...)`, and `init()`, were a raw database error. Over two
sorts (`->sortBy(a)->sortBy(b)`), the objects the later sort holds equal are in the earlier sort's order; main left that
order to the database, and `last()` and `reverse()` turned only the later sort round.

**What changed.** `tail()` of stored objects is their `drop(1)`. `init()` is the order turned round, its first dropped, and
the rest sorted back; with no sort beneath it, it is refused in lite's words. The other way round of an order is by every
key of it (`ChainNormalizer.reversed`), and a sort over a sorted source keeps that source's keys as its tie-breakers in one
`ORDER BY` (`Sorts.sortBy`), a `toOneMany()` between the two passed over. So `tail()`, `init()`, `last()` and `reverse()`
over two sorts answer Pure's rows on every database, and the sort tests' SQL is smaller (the lean SQL baseline went down).

**The difference.** legend-engine passes over both, and over `first`, `last` and `reverse`: every object comes back. Lite
answers Pure's rows (register: `order-functions-over-stored-objects`, ruled by the user, 2026-12-24).

**Where they are answered, and refused by name elsewhere.** A cut counts rows, and the rows are the objects only where
each object is one row. So `tail()` and `init()` are answered over the class's objects filtered, sorted by a key and cut
(`take`, `drop`, `slice`, each other), where no to-many property is read beneath the cut or in a function over the objects
left. Refused: a to-many read in a `filter` or a sort key beneath the cut; a navigation or a `map` beneath it
(`Person.all().tasks->sortBy(...)->init()`), whose rows are no object each; a `project` or `groupBy` column, a `filter` or
a `map` over the objects left that reads a to-many (`->tail()->project([x|$x.tasks.title], ['t'])`). The cut over joined
rows is wrong on main for `take`, `limit`, `slice`, `drop`, `first` and `last`; it is pull request #393's (a cut before a
fan-out), and `tail` and `init` take its rule once it is in. The refusal is wider than the wrong answers: a `count()` of
the to-many in a column, or a filter after a navigation, would have been right. Navigating from the cut
(`->tail().tasks.title`) is answered.

**Not here.** `last()` and `reverse()` of objects in no order, still a raw database error; `tail()` of a to-many inside a
property's expression, refused; the order of a sort over a navigation over a sort, which the database decides on main
too.

**Tests.** `ClassOrderFunctionsIntegrationTest`.
