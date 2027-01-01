# A `~filter` through typed joins (10 tests)

**What the rows named.** 10 tests refused with "an inner-joined mapping ~filter whose condition is true of an absent
value".

**What was wrong.** A class mapping's `~filter` through joins was taken for an `(INNER)` one as soon as its first join
had a type, `(OUTER)` too, and an `(INNER)` one was planned as a left join with the condition after it. That is right
only where no null passes the condition. Two of the conditions a null passes were not known as such, and kept rows
whose join had found nothing, with no error: `not(LABEL = 'Prime')`, and two columns compared that are both null.

**What changed.** Each join keeps its own type. A leading `(INNER)` join drops the rows it finds no match for: its own
condition is added to the filter's wherever a null would pass that. An `(OUTER)` or untyped one keeps them. The store
function `nullSafeEqual`, which such conditions use, is known.

**Refused where `main` answers.** An `(INNER)` join after an outer one, where a null passes the condition:
legend-engine nests the two (`orders LEFT JOIN (allocations INNER JOIN accounts)`), so an order with one allocation
that has an account and one that has none is one row there. Lite's plain left joins made it two.

**How the rows moved.** All 10 are `same`, from refused.

**Tests.** `FilterThroughJoinsTest`: every condition over every typing, its answers legend-engine's own.

## A self join, a view and a group (2026-12-25)

**What was wrong.** A filter through an `(OUTER)` or untyped join of a table to itself tested the main row, not the row
the join finds, with no error. So did a filter of a class mapped on a view, under every join type, where its joins end
at a table that view reads. A view's filter through joins, and a grouped class's, were refused.

**What changed.** The filter reads the table its joins end at before any other. A view's is written as a class
mapping's is. One of a view that reads another table is the model's error, raised by the first query that reads the
view (register: views-by-edition). A grouped class or view answers under every join type, where legend-engine's SQL
fails for an `(OUTER)` or untyped one (F180, register: grouped-filter-through-an-outer-join).

**Measured.** 351 shapes against `main`: 115 refusals answered; 73 answers moved, 18 of a class on a table joined to
itself and 55 of a class on a view. 51 of the shapes on legend-engine 4.145.0: 41 answer as lite does, 4 are F180, and
6 it fails (below, and the view's error).

**Gaps, each as on `main`.**
- A class mapping's filter through joins that reads its main table and not the table the joins end at: lite answers,
  legend-engine fails ("ORDERS not found in unionBase, root, ..."), as it does for a view.
- A filter through joins whose own condition navigates another join is refused, in an internal sentence ("join chain
  [Account] was never emitted on this pipeline").
- A `~distinct` class with an `(INNER)` filter through joins is refused ("has TypedSelect above join slot(s)").
- A view with a filter through joins whose own table is another database's, not included, is refused by the query that
  reads it. legend-engine compiles such a view.
