# An object made in a mapping's line (2026-12-30)

**Signed off:** the user, 2026-12-30: "Okay your recommendations for both" (asked: "do you sign off the `^Class`
design page, and should a made object whose class has no mapping at all be handed on as it is (my recommendation) or
refused as Pure does?").

**In one line:** `^Class(…)` in a line of a mapping written in Pure is read as Pure reads it: the object is handed to the
set that maps from its class, and that set reads what the object was given. Lite never builds the object: the database
works out its values.

    *t::Person: Pure { ~src s::Row   id: $src.id,   firm: ^s::RawFirm(name = $src.firmName, city = $src.city) }
    *t::Firm:   Pure { ~src s::RawFirm   name: $src.name,   city: $src.city->toUpper() }

## The problem

The user, 2026-12-29: "the big chunky important use cases are still in Pure and cannot move to engine bc it doesn't
support ^Class". Lite refuses it too: every fetch of a made object is refused by name.

Measured on `main` (655488251f), from a JSON document, against legend-pure 5.99.0 and legend-engine 4.145.0
(`model-to-model/step-8/ANSWERS.md`):

| | Pure | Legend-engine | Lite today | The trial |
|---|---|---|---|---|
| 19 ways to make an object in a line | 17 right; 2 mappings it refuses | 10 right, 4 wrong with no error, 4 fail inside | 2 | 18 |
| Upstream's own 8 mappings that do it (legend-engine's Pure sources) | | | 1 | 5 |

Legend-engine's wrong answers: a value inside the object worked out with an operator keeps its first operand
(`^O(n = $src.first + ' ' + $src.last)` gives `Ann` for `Ann Lee`), with no error.

## What is right: Pure's answers

How Pure does it (`inMemory.pure`): it runs the line, which makes a real object; finds the set the property points to;
checks the object is of the class that set maps from; and feeds the object in as that set's source.

1. **A made object is handed on like any object a line gives:** to the set of the property's class that maps from the
   made object's class. `$src.name` in that set is the value `name = …` was given.
2. **One for each.** `$src.orders->map(o | ^Item(…))` makes one an order, in the list's order; `[^A(…), ^A(…)]` makes
   them in the order written; `if(c, |^A(…), |[])` makes none where `c` is false.
3. **Objects inside it** are handed on in turn, made ones and the source's own alike.
4. **A function of the project that makes the object** is the object written in the line.
5. **A copy,** `^$x(city = 'moved')`, is `$x` with those values in place of its own.
6. **A made object whose class no set maps from is refused,** as Pure refuses the mapping, where the property's class
   has a set. The message names the fix: a set for the property's class that maps from the made object's class.

**One answer is not Pure's, by the user's choice (2026-12-30):** a made object of the property's own class, where
that class has no set at all, is handed on as it is, with the values it was given. Lite hands on a source's own
object of a class with no set that way today (legend-engine answers it too; Pure refuses the mapping), and a made
object gets the same. A register row.

## The approach

The user's two constraints (2026-12-29): "reuse all the stuff we have for Mapping Normalizer and not reinvent new
concepts or mechanisms - and make sure everything gets pushed down to database".

**One form.** Every way to make objects in a line is read as one thing: *for each of some objects, an object made of
it.*

| The line | For each of | The object |
|---|---|---|
| `^A(…)` | the row | `^A(…)` |
| `if(c, \|^A(…), \|[])` | the row, where `c` | `^A(…)` |
| `if(c, \|^A(p = x), \|^A(p = y))` | the row | `^A(p = if(c, \|x, \|y))` |
| `$src.orders->map(o \| ^A(…))` | the orders | `^A(…)` |
| `[^A(p = x), ^A(p = y)]` | the places 1 and 2 | `^A(p = …)` by its place |
| a function that returns one of these | as its body | |

- **Nothing new.** That form is the one the normalizer already gives every set (for each object of its source, an
  object made of its lines), and the rewrite already has the notion that reads it: objects seen through a set
  (`SourceQueries.Mapped`). A made object is given to its set as any object a line gives is. No kind of node, no
  second reader, no new SQL form.
- **A read of the object's property is the value it was given.** `^A(n = e).n` is `e`, as lite has it today for a
  value read at once. So `firm.city` above is `upper(CITY)` in the query's own SELECT.
- **Nothing is built.** The object is never a value in the database: only its values are. Fetched, its JSON is put
  together by the database as any fetch's is: no join, no query of its own, nothing in Java.
- **One place.** One function turns a line into the form, and one branch of the fetch's tree builder reads it. The
  trial had a branch a shape; the build does not.

## The build, in two parts

1. **What the trial shows** (80 lines in `SourceQueries` and `SourceTrees`, on today's `main`): the first, second and
   fourth rows of the table, objects inside objects, a source's object held, a function, a copy, values worked out. 18 of
   the 19 shapes, 5 of upstream's 8. Of the features' 188 questions two more are right (174 to 176), and no other answer
   moves.
2. **What the trial does not show, each tried before it is built:**
   - an `if` that makes an object on both sides (legend-engine's own test `canHandleNilInNewInComplexProperty`);
   - a list of made objects written out (legend-engine answers it; upstream's tests use it);
   - a function's list of made objects read through a lambda inside a line: an internal error in lite today, in a
     mapping only (the same code answers in a plain query);
   - an object made only for some rows, over tables (from JSON it answers).

   If one of these turns out to need something new, it comes back to the user before it is built.

## Where lite will differ from legend-engine

| | Pure | Legend-engine | Lite |
|---|---|---|---|
| A value inside the object worked out with an operator | the value | its first operand, no error | Pure's, in every edition (the user, 2026-12-30: "Yes we should fix wrong answers like #2"). A register row |
| A made object that holds a source's object; a copy; a set whose line reads a made object | the answer | fails inside | Pure's. A register row |
| A made object of a class no set maps from, where the property's class has a set | refuses the mapping | fails when it runs | refuses the mapping, as Pure |
| A made object of the property's class, where that class has no set at all | refuses the mapping | fails inside | the object as it was made, as a source's own object of such a class is handed on today (the user, 2026-12-30). A register row |
| A made object of a subclass of the class its set maps from | refuses the mapping | the object | the rule a source's object has today (the register's `m2m-narrowing-refused`): Pure's on the `pure` edition, else the object |

## Not in it

- A function that calls itself to build objects to any depth: refused by name, as such a function is today.
- `^` of a class with type parameters (`Pair`, `List`); a checked fetch's rules on a made object.
- A mapping written in the query (`Row.all()->map(r | ^Person(…))`): later, by the user's word of 2026-12-29.
- The five other kinds of line lite refuses and Pure answers: their own piece. `fold`, `match` on a value and an
  enumeration's value by its name are each a case the rewrite of `$src` does not pass through yet; `at()` needs the
  list's order (the rest of step 2d); a function that calls itself cannot be written as one statement, and stays refused.

## Done when

- The 19 shapes answer as Pure does (17), or are refused as Pure refuses them (2). Upstream's 8 answer. From JSON and
  from tables, fetched and as columns, on DuckDB; on H2 and SQLite as far as their lists go. Each is a recorded answer.
- Legend-engine's test `canHandleNilInNewInComplexProperty` passes.
- Nothing `main` answers right is lost, and no SQL size pin rises. Every guard and pin is measured before the first
  push (the lesson of the `&&` fix).

## Built, 2026-12-30

Part 1, and the first shape of part 2 (an `if` that makes an object on both sides: it is one more line of the one
function, and needed nothing new). `SourceQueries.madeIn` reads a line as the form; `SourceTrees.made` is the tree
builder's one branch. 188 recorded questions (`core/src/test/resources/worked-answers/mapped-made.txt`): 48 ways, from
JSON and from tables, fetched and as columns. `main` refused or failed 146 of them, and 37 are refused now. 111 that
`main` refused answer; 14 that `main` answered wrongly, with no object made, answer as Pure does (a value for an
object that is not there); 1 that `main` answered with a list in one cell gives a row for each object; 25 answer as
before. Refused, each by name but the last:

- an object made only for some rows **of a table**, fetched (from JSON it answers, and as columns from both);
- one for each of a list whose values also read the list's owner, fetched (as columns it answers, within the next
  item's rule);
- a value of an object made for each item of a list that holds or reads a list other than the item's own: a list
  of the list's owner (`$src.orders->map(o|^E(all = $src.orders.item, item = $o.item))`, read as `$t.l.all` or under
  a question, `$t.l.all->size()`), or one written in place (`all = [$src.first, $o.item]`). It is refused where the
  value is read (`SourceQueries.ofItsItem`), from tables and from JSON, however the list is reached: held as it is,
  through a filter or a function, in the condition the object is made under, or through the owner or a list that the
  made object holds and its set reads. Written on the item's rows the owner's list is read a row an item, a fault
  `main` has in a query with no mapping (`FOLLOW-UPS.md`, row k), and a written one comes as one list in a cell,
  counted once an item. What a value may hold, and is answered: its item and lists of the item's own; one value of
  the list's owner; a list of the owner's inside a question about it (`$src.orders.qty->sum()`), which is answered
  apart from the rows; and a list written in place inside a question about it (`[$o.qty, $src.id]->sum()`, and so
  `+`). The other values of the same object answer. From JSON a list's `toOne()` is one value by the time it is read
  here, or an error where the list is not one value long, and answers. Objects made of plain values in one list stay
  as on `main`, which answers them: a list that a JSON record holds (`$src.orders.item->map(i|^E(…))`,
  `$src.tags->map(…)`) or one written in place (`[1, 2]->map(i|^E(…))`). Their function is worked out on the list
  where it is, and no row is an item; read as a column, those of a list written in place come as one list in a cell,
  on `main` too. A question about such a list reaches the planner as a question about a list value's `map`, which it
  refused where the function was more than a path; it answers again, and with no object made too
  (`$t.tags->map(x|$x + '!')->size()`);
- one for each of a list of values that are no objects (`$src.orders.item->map(i|^O(n = $i))`), fetched (as columns
  it answers);
- a list of made objects written out, fetched;
- a made object handed to a set that has a `~filter` (refused, not recorded);
- a checked fetch of a made object (its rules: not in this design);
- a fixed value of each object of a sorted list, as a column: `main` gave it once a row, however many objects the
  list held;
- a question about a list's values that read only the row the list is of (`$t.l.m->sum()`, where every `m` is the
  row's own value): a database gives an aggregate to the innermost query one of whose columns its argument reads,
  itself or through a query inside it, so one that reads only rows around its query is the outer query's. On `main`
  SQLite answered one row for the whole table with no error, with no object made too, and DuckDB refused the
  statement. The lowering (`OwnAggregates`) makes such an aggregate the list's own, and it answers on every database.
  Where the list's rows are joined to the row by a whole number (`t0.ID = t1.PID`), a read of that key of the row is
  written as the list's own column, the same value on every row the aggregate sees (`$t.orders->map(x|$t.id)->sum()`,
  and `$t.l.m->sum()` where `m` is `$src.id`). Text is not tied so: equal text may be two spellings, where a database
  compares it without case. Any other value (`m = $src.first`, another column of the row, a list from JSON) is made a
  column of the list's rows first, in a select of those rows, and the aggregate reads that column (`SELECT SUM(q.v0)
  FROM (SELECT t0.AGE AS v0 FROM ORD t1 WHERE t0.ID = t1.PID) q`). Databases differ on what tells whose an
  aggregate is: some count a column read by a query inside its arguments, some only the columns the arguments name
  themselves. So an aggregate that names a column of the row, and reads its own rows only through a query inside it,
  has its values made first too. H2 works an aggregate out where it is written and reads no row around a select
  inside a select, so its dialect writes the two selects as one again (`ValuesInTheirAggregates`); on the others the
  dialect's merge of selects is not made where it would leave the aggregate reading no row of its own. Around grouped
  rows
  an aggregate that reads only the group's rows may be the group's own, read where a lookup needs it, and is left as
  it is; but in the grouped query's filter, in a key it groups by or inside another aggregate it is no group's own,
  and is made the list's own like any other. An aggregate that reads the rows around only through a query inside it is
  the outer query's too, on SQLite and PostgreSQL, and is made the list's own the same way: how many values there
  are where each is a question about the row's list (`$s.orders->map(o|$s.orders->size())->size()`), which SQLite on
  `main` took for the outer query's, answering one row for the whole table;
- a question about a list, other than whether one is there (its size, a sum, its values joined, its first), whose
  function reads a list of the row the question is asked of, that list again or another, where the list read has
  rows of its own (`$t.orders->map(o|$t.orders.item)->size()`): the resolver gives a value the question reads of its
  row a place the row fills, and a row joined to a list's rows is there once for each, so the question would be
  answered of each (`[1, 2] [1, 2]` where it is `[1, 4]`). On `main` the database refuses most of these statements
  and a few from JSON answer so; here they are refused by name where the question is planned
  (`QuestionPlanner.answered`, by the planner's own test of a step that leads to rows of its own). A list the row
  holds itself is one value of the row and answers: a JSON record's list of values, and the list a made object's
  value holds of its owner (`m = $src.orders->map(z|$src.orders.qty)->sum()` from JSON). Whether one is there
  (`->isEmpty()`, `->exists(…)`) answers too, as on `main`: the lists sheet judges every spelling against Pure
  (`FOLLOW-UPS.md`, "A list of the row read inside a question about another");
- in a query with no mapping, a list read again inside a function of each of its items
  (`$t.orders.item->map(i|$t.orders.item)`), which `main` answers wrongly (one value an item, where it is every
  item's): refused in the planner where the read is the list itself (`Substitution.inlineParam`; `read-again.txt`).
  Read by another path it is as on `main`. A list kept by a question about the whole of it
  (`$t.orders->filter(o|$o.qty == $t.orders.qty->max()).item`) answers as a column: on `main` the join's condition
  held the question and the resolver stopped on it (`Pipelines.rewriteRowReads`);
- a made object of a class that no set of the property's class maps from: the mapping does not compile, as in Pure.

The first three are part 2's, each still to be tried before it is built.

**Four reviews failed on one kind of fault,** a fault of `main` that a made object reaches more often: a function
applied to each object of a list, or to an object that may not be there, that reads nothing of that object, or reads
the list's owner. The value was given where there was no object, once a row where there were several, its aggregate
collapsed the query's rows, and a list of the owner's was read a row an item. It is answered where the object says it
is there (`Substitution.readOf`), and refused by name where it cannot be yet (the refusals above; `FOLLOW-UPS.md`,
"What is left of an object made in a line", has three shapes still wrong on `main` and here). Since the fourth
review the made objects say what a value of one made for each item may read, and refuse every other value, where
before they refused the shapes found wrong.
