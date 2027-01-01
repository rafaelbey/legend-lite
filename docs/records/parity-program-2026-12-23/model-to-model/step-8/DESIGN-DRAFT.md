# An object made in a mapping's line (2026-12-29)

**A draft, not a design of record.** Not signed: for the user. It becomes a page of `docs/designs/` when it is signed, and no code
of it is written before.

**In one line:** `^Class(…)` in a line of a mapping written in Pure is a set written in place. What it is given are its
lines, what it is made from is its source, and whatever reads it reads it as it reads any set's object.

    *t::Person: Pure { ~src s::Row   id: $src.id,   firm: ^t::Firm(name = $src.firmName, city = $src.city->toUpper()) }

## The problem

The user, 2026-12-29: "the big chunky important use cases are still in Pure and cannot move to engine bc it doesn't
support ^Class and possibly other things but I know new ^Class was a big part of not being able to migrate".

19 ways to make an object in a line were asked of legend-pure 5.99.0, legend-engine 4.145.0 and lite, from one JSON
document (`model-to-model/step-8/ANSWERS.md`, with 23 other shapes):

| | Answers right | Wrong, with no error | Fails inside | Refuses |
|---|---|---|---|---|
| Pure | 17 | | | 2, when the mapping is compiled |
| Legend-engine | 10, and 1 that Pure refuses | 4 | 4 | |
| Lite today | 2 | | | 17, by name |

- **Legend-engine is wrong where a value inside the object is worked out with an operator.** `^O(n = $src.first + ' ' +
  $src.last)` gives `Ann` for `Ann Lee`; `^O(q = $src.id * 10 + $src.orders->size())` gives `1` for `12`. It keeps the
  first operand and says nothing. A value that is a property, a constant or a function of one value is right.
- **It fails inside** on a made object that holds an object of the source, a copy (`^$x(city = 'moved')`), a set whose
  line reads a made object, and an object of a class no set maps.
- **Lite** answers a made object whose value is read at once (`^O(…).n`), and refuses it when it is fetched.

So a project whose mappings make objects cannot move to legend-engine, and cannot move to lite either.

## The rulings it rests on

The upstream-fidelity tenet: lite follows Pure; each difference from legend-engine is below, for the user. The signed
design of model to model (`2026-12-24-model-to-model-whole.md`): one rewrite, one graph builder. The execution tenet: the
rewrite works out no value. It changes no ruling.

## What is right

Pure's answers, which are legend-engine's wherever legend-engine is not wrong:

1. **A made object is given on like any object a line gives:** to the set of the property's class that maps from the
   made object's class. That set reads what the object was given: `$src.name` is `name = …`'s value.
2. **One for each.** `$src.orders->map(o | ^Item(…))` makes one object an order, in the list's order. `[^A(…), ^A(…)]`
   makes them in the order written. `if(c, | ^A(…), | [])` makes none where `c` is false.
3. **Objects inside it** are given on in turn, made ones and the source's own alike:
   `^Firm(name = $src.firmName, head = ^Person(…), sites = $src.sites)`.
4. **A function of the project that makes the object** is the object written in the line.
5. **A copy,** `^$x(city = 'moved')`, is `$x` with those values in place of its own.
6. **Its values are worked out like any line's,** in the database.

## The approach

**Two constraints, the user's** (2026-12-29: "I hope your suggestion is to reuse all the stuff we have for Mapping
Normalizer and not reinvent new concepts or mechanisms - and make sure everything gets pushed down to database"):

- **Nothing new.** The normalizer gives every set of a mapping one form: for each object of its source, an object made
  of its lines (`ClassSources.PureSet`: the extent, and the `^Class(…)` of the lines). An embedded mapping and a
  document in a column are that form too. A `^Class(…)` written in a line is the same form, and is read by the code
  that reads a set: no kind of node, no reader and no form of SQL is added. What is reused is the form and its reader;
  the normalizer gains no pass, since the object stands inside a line that the type-checker types, which the normalizer
  does not look inside.
- **The database works out every value.** `firm: ^t::Firm(name = $src.firmName, city = $src.city->toUpper())` read as
  `firm.city` is `upper(CITY)` in the query's own SELECT; fetched, its nested JSON is put together by the database as
  any fetch's is. No join, no query of its own, and nothing in Java.

The rewrite already has the notion it needs: objects seen through a set (`SourceQueries.Mapped`: the objects, and the
set). Nothing in it says the objects are rows. So:

- **A made object is given to its set as any object a line gives is** (`given`), and a read of its property is the
  value it was given: `^O(n = e).n` is `e`, as the rewrite has it today for a value read at once. A copy reads what it
  changes, and the rest of the object copied. Nothing holds a made object: it has no rows, and no join leads to it.
- **In a fetch's tree it is written in place,** as the row's own object is today (`own: $src`): its nodes are worked out
  of its maker's row, with no join and no query of its own. One for each item of a list is the list's own objects,
  each seen through the made object.
- **Where it is there only for some** (`if(c, |^O(…), |[])`), it is the row's own object, kept where the condition
  holds. From a JSON record that is answered today. Over a table the graph builder refuses it by name ("a graph child
  that is its owner's own object, kept where a condition holds"), and gains it here.

The made object is never a value in the database when it is fetched or read as columns: only its values are. No new SQL
form, and no SQL size rises. `SourceTrees`' refusal by name goes.

**Measured on a trial** (80 lines in `SourceQueries` and `SourceTrees`, on #727's code: `model-to-model/step-8/spike.patch`):

| | Before | With the trial |
|---|---|---|
| The 19 shapes, fetched from a JSON document | 2 | 18: 16 with Pure's answer, 2 where Pure refuses the mapping (the table below) |
| Six of them over tables, fetched | 0 | 5: the object that is there only for some waits for the graph builder |
| The same six over tables, as columns, in a filter and summed | 2 of 14 questions | 14 |
| The features' 188 questions | 172 | 174: the made object from tables and from JSON; no other answer moves |

The one left of the 19 is a list written out, which is not in it.

## Where lite will differ

| | Pure | Legend-engine | Lite |
|---|---|---|---|
| A value inside the object worked out with an operator | the value | its first operand, no error | Pure's. A register row |
| A made object holding a source's object; a copy; a set whose line reads a made object | the answer | fails inside | Pure's |
| An object of a class that no set of the mapping maps from | refuses the mapping | fails when it runs | question 1 |
| An object of a subclass of the class its set maps from | refuses the mapping | the object | as a source's object handed on is today: Pure's on the `pure` edition, else the object (the register's `m2m-narrowing-refused`) |

## Not in it

- A list of made objects written out, `[^A(…), ^A(…)]`: refused by name. It needs a list of the row's own objects,
  which nothing else asks for yet.
- A function that calls itself to build objects to any depth: refused by name, as a function that calls itself is today.
- `^` of a class with type parameters (`Pair`, `List`); a checked fetch's rules on a made object.
- A mapping written in the query (`Row.all()->map(r | ^Person(…))`): the same rule at the query's root, later by the
  user's word of 2026-12-29.

## Done when

- 18 of the 19 shapes answer: Pure's answers, and question 1 as ruled. From JSON and from tables, fetched and as
  columns, on DuckDB; on H2 and SQLite as far as their lists go. Each is a worked answer.
- The features' question of a made object is right from tables and from JSON.
- Nothing `main` answers right is lost; no SQL size rises.

## For your decision

1. **An object made of a class that no set of the mapping maps from** (`firm: ^t::Firm(…)`, with no set for
   `t::Firm`). Pure refuses the mapping; legend-engine fails when it runs. **Recommended: the object as it was made.**
   It is what the line says, and it is the rule lite and legend-engine already have for a source's own object handed
   on to a class with no set. The other choice: refuse it as Pure does, so that every such class needs a set that
   copies each property. A register row either way.
   **The user, 2026-12-29:** "don't we have a shortcut /function /sugar in normalizer that we can reuse for copying whole
   objects when its just 1-1? That's what you mean by made object with no set map right?" Yes: the rule that is there
   for a source's object handed on to a class no set maps (the signed model to model design: "written as the source's
   object") is the one used, and nothing is added. Read as their answer to this question; the page is not signed yet.
2. **Legend-engine's wrong values** (the first row of the table above): lite gives Pure's, in every edition, with a
   register row. Recommended: legend-engine's are a fault of its own, which the ruling of 2026-12-24 does not keep.
