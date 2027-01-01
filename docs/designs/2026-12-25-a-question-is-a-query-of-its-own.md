# A question about other objects is a query of its own (2026-12-25)

**Amends** `2026-12-23-model-to-model-as-source-queries.md`, and the page the user signed on 2026-12-25 to carry it
through every part (`2026-12-24-model-to-model-whole.md`; it lands with step 2, which is its build). Their rewrite stands:
a query over a class mapped in Pure becomes the same query over the class it is mapped from. What they left out is why
that was not enough.

**Signed off:** the user, 2026-12-25. Told the four steps under "Landing", and which parts were known and which were
guesses: "only focus 100% only on getting m2m done properly ... do the real work to get to the right design and then
execute properly". Told the two answers that change, after the design had been proved: "Yes pure's answers". Told the
third, and what was left to do: "Yes leave it failing, finish and land step 1". Told which tests' SQL and saved plans
grow, and by how much ("Measured"): "Yes to all sql / plan size".

**In one line:** what a query asks about other objects than its own row's is planned as a query over those objects, by
the same planner, and never worked out on a row joined to them.

## The root cause

The planner lays a query out as one joined row and works every expression out in that row. Two kinds of expression do
not belong there, whatever the mapping:

1. **A question about other objects.** "The heaviest of my boss's pets" is asked of all the pets together. In the row
   there is one pet at a time. The planner knew some shapes of question and wrote each its own way (2,895 lines of
   `CorrelatedSubselects`, and `ExistsSub` with four classes that make them); any other shape it refused, or answered
   pet by pet without an error.
2. **A function of an object that is not there.** Ann has no boss. In the row her boss's columns are empty, and
   `name + '!'` of an empty name is `!`: a value made out of nobody.

Model to model asks both all the time (a mapped property is a function of a source object, reached through others), so
it met the two faults first, and thirty special cases grew around the rewrite to dodge them. No mapping is needed to
see them: the queries the rewrite writes were asked of plain classes over tables, 516 of them, and `main` answers 211
right, 176 wrong without an error, and refuses or fails on 129.

## The rulings it rests on

G1, one road: a question is planned by the one planner, not by a writer for each shape of question. Invariant 4, no
fallbacks: what neither side of the rule covers is refused by name, never answered value by value. The upstream-fidelity
tenet, as amended 2026-12-24: where legend-engine's answer is its own bug, every edition gives Pure's. The execution
tenet: the database computes every value. It changes no ruling; the answers it moves were put to the user (below).

## The rule

1. **A question is a query of its own.** A function that takes a list and gives one value, asked of a list the row
   leads to, is resolved as any query is, over the rows the list's first step to many leads to: an object before that
   step (`$x.firm.people`) the row joins once, as it does for its columns. What the question reads of the row around
   stays as values to be filled in (`TypedSubQuery`). Its conditions, sorts, and the questions inside it need nothing
   of their own: it is the same planner, called again. The tables a mapping joins on the way belong to the question,
   never to the row. Three kinds of list are read so and need no planner beside it: objects, values of objects, and
   values a mapping reads through a join (`names: @PF | PERSON.NAME`). Two lists joined together (`concatenate`) are
   asked one by one where the answers can be put together (a size is the sum of the sizes, `exists` holds where either
   does); else the rows of two lists of values are read together, each found by its own keys.
2. **That is the default, and the row's list is closed.** On the row stay: values and functions of an object a to-one
   path leads to; what is asked of one such value, however it is spelled: `$x.firm.name` and `$x.firm->map(f|$f.name)`
   are one path, and a sort, a `distinct`, a filter or a map of one value at most is that value, or none; a list asked
   for as it is, a row a value; and `==`, asked of each value of a list. What is on neither side is refused by name.
3. **A function of an object stands where the object is there**: where a column the join compares holds a value, or
   else the key of its table does. An object with neither is refused by name. A derived property read with a dot is not
   one yet ("Left for later").

**Dates.** Every object and table a question reads is read at the one date the planner gives it (`TemporalFrame`): the
date stated on the way to it, else its owner's, else the query's. The stated date may be the row's own
(`$x.prods($x.day)`). A class query steps through objects at dates of their own the same way
(`Prod.all(%2020-06-01).parts(%2021-06-01).name`): the dates it states are read before the first step is taken
(`StepDates`), and each step joins its rows at its own.

**Cuts.** `take`, `limit`, `drop`, `slice`, `first` and `at` count objects at their dates. So a cut stands above its
class's dates and beneath every join but those that it, its sort or a filter before it reads:
`P.all()->sortBy(x|$x.id)->take(1).tags` is every tag of the first person (`main` gives one of them). SQL keeps the order of
such a cut only inside its own table, so where something is joined to what it leaves, its sorts are stated again above it.
Not yet so, as on `main`: a cut made after a step in a plain query (`F.all().people->sortBy(p|$p.id)->take(2).tags`) counts
rows, and the order a cut leaves is lost where the next thing is a step.

One piece of lite's own had to say what it meant. `#Cypher{...}#` asked "is there a node" of a row's whole list of
relationships, and relied on being answered row by row; it now asks it of the row's own node (`CypherToPure`). Its
answers stay as they were but for one kind: the node an `OPTIONAL MATCH` reaches through a table between, by a link that
leads to nobody, is absent (`main` answers a node with no id) (`CypherDanglingEdgeTest`).

## How a question is written

| | SQL | why |
|---|---|---|
| Whether there is one (`isEmpty`, `exists`, `forAll`, `contains`, `in`) | `EXISTS (SELECT 1 FROM ... WHERE p.firm = f.id ...)` | the database stops at the first |
| Any other, its rows found by the row's own keys | one `LEFT JOIN (SELECT p.firm, SUM(p.age), MAX(p.age) FROM ... GROUP BY p.firm)`, shared by every question asked of the same rows | each question as its own subquery reads the list again |
| Any other | a subquery in its place | no key to group by |

One million firms and five million people, DuckDB, in seconds:

| | a subquery for each question | one shared join |
|---|---|---|
| 1 question of each firm | 0.23 | 0.16 |
| 3 questions of one list | 0.63 | 0.21 |
| 10 questions of one list | 2.23 | 0.39 |
| 1 question, the firms of one town in a hundred | 0.02 | 0.08 |

Three passes over the finished SQL do this, and know nothing of classes or mappings: `QuestionJoins` (the table above),
`JoinedTables` (a question's tables are joined to it directly, not each as a query of its own) and `PresenceChecks` (the
check that an object is there is left out where its value is empty without it).

**No table inside a table reads the row around.** H2 has no way to write it, for any function (every version from 2.1
to 2.5 was tried). So a condition on the row around stands above the question's joins, and the values that find the rows
of a `DISTINCT` or of two lists read together are columns of theirs, compared outside. What is left (rows of each row's
own, sorted and cut) H2 refuses by name.

## Answers that change

Asked, and ruled for every edition ("Yes pure's answers"). Six of legend-engine's own tests expect its answers, and
join the corpus's fail rosters on both databases:

- **A question about a list is asked of the whole list** (register `question-of-a-list`): 3 tests.
- **A function of an object that is not there is nothing** (register `function-of-a-missing-object`): 2 tests.
  `map-over-no-value` had left this case open. Not yet a derived property read with a dot ("Left for later").
- **Two lists of objects joined together keep their own rows** (register `lists-joined-together`): 1 test. Ruled on
  its own: "Yes leave it failing".

Kept as legend-engine has it: the row a query's own root keeps for an object that leads to none, its values empty; a
sum, a maximum or a joined text of no values is null; `$f.people.name == 'ann'`, asked of each value.

## Left for later

**A derived property of an object that is not there, read with a dot.** `$p.boss.fullName` of a person with no boss is a
single space here, as on `main` and in legend-engine; `$p.boss->map(b|$b.fullName)` is nothing. By the ruling both are
nothing. The first review of this step found it. The type-checker has to write it as the function of an object it is;
tried here, that took a special case in each of four places that read paths, and four more of legend-engine's tests
expect the space. Model to model writes every mapped property as such a function, so step 2 gives it one form first; then
it gets a page of its own, for the user to sign. Asked whether to leave it out of this step, the user: "Dunno what do you
think? Should we design it now while hot or later"; answered: later.

## What is deleted, and when

A step is done when its old way is gone. Until a step lands, what it moves still asks the old way:

| Step | Moves | Then deleted |
|---|---|---|
| 1, this page | stored classes: columns, filters, sorts, groups, and conditions inside a list | the hook that rewrote casts while filters were lifted (`SyntheticHeads`); classes mapped in Pure still ask every other old way |
| 2 | classes mapped in Pure: only the rewrite is left (`SourceQueries`) | the thirty special cases beside the rewrite; `ClassSources`' composition; the old aggregates (`aggScan`, `foldAssociationJoins`' second half, `foldChainMid`) |
| 3 | graph fetch: a node's computed value is a value of the row or a question | `ExistsSub` and what makes it, `NavReducer`, `GraphAggDecorrelate`, `GraphEmission`'s own evaluators of a derived property |

## Measured

On DuckDB, `main` before this step and after it. "Right" is Pure's answer, worked out from the rows, or null for a sum,
a maximum or a joined text of no values (kept, below "Answers that change").

| Asked | before | after |
|---|---|---|
| The 516 queries the model-to-model rewrite writes, over plain classes | 211 right, 176 wrong, 129 refused or failed | 472 right; the other 44 keep legend-engine's row for an object that leads to none |
| 254 questions inside a condition on a list | 86 right, 26 wrong, 142 refused | 246 right; 8 as before (a list asked for as it is, `==` value by value) |
| 865 functions of a list | 281 right, 180 wrong, 404 refused or failed | 806 right; 42 refused by name; 17 as before (`==` value by value) |
| 1,200 questions about the values of an object that may not be there, in every spelling | 972 right, 6 wrong, 222 refused or failed | 1,200 right |
| 2,544 questions about one value or object at most, after a sort, a `distinct`, a filter, a map or a cut | 892 right, 97 wrong, 1,555 refused or failed | 1,997 right; 528 refused or failed and 19 wrong, as before |
| 1,332 questions about lists read through tables with dates | 430 right, 161 wrong, 741 refused or failed | 1,332 right |
| 1,545 class queries that step from objects at one date to objects at another | 192 right, 15 wrong, 1,338 refused or failed | 1,527 right; 18 refused or failed as before |
| 662 of the last two over tables without dates | 261 right, 48 wrong, 353 refused or failed | 660 right; 2 failed as before |
| 8,100 random questions, in columns, filters, class queries, groups and joins of text | 2,173 right, 698 wrong, 5,229 refused or failed | 7,757 right; 340 refused or failed as before; 3 wrong |
| 1,500 random questions with a cut in them | 428 right, 64 wrong, 1,008 refused or failed | 1,232 right; 265 refused or failed and 3 wrong, as before |
| 13,829 of the same over the same rows mapped otherwise: with dates, with a filter, as a union of two halves | 3,347 right, 1,141 wrong, 9,341 refused or failed | 12,706 right, none lost; 1,112 refused or failed as before; 11 wrong |
| 56 `#Cypher{...}#` queries over plain associations with links to nobody | 10 of them count nobody as a node | those 10 right; the others as before |

The wrong ones among the random questions are of three kinds. A sum of no values is null, kept, so a filter `!(... > 2)`
over it leaves its row out. `P.all()->sortBy(x|$x.id)->first().nick` of a person without one shows an empty cell, as on
`main`. And one, which `main` answers right, is DuckDB's own: its optimizer `common_subplan` (2.0.1) reads two joins of
the same two tables as one where the second must not keep the rows of the first. The smallest statement it gets wrong,
right with that optimizer off:

```sql
SELECT b.ID, c.V FROM T a LEFT JOIN T b ON a.UP = b.ID
LEFT JOIN (SELECT x.ID, y.V FROM T x LEFT JOIN T y ON x.UP = y.ID) c ON c.ID = b.ID
```

None of 2,500 statements `main` writes meets it, and one of 7,736 of this step's. Lite turns another faulty optimizer off
in every database it opens, by the user's word (`2026-12-20-duckdb-2.md`, J), and asks the same of a connection it is
given; whether to turn this one off too is asked of the user, and is a change of its own.

legend-engine's own tests: the six above fail. Two that `main` refuses pass (`testembeddedMapping::existsRecursiveTDS`,
and EMIT's `headcountAcrossTwoHops`), and a third on H2 (`map::testSubAggregationMultiLevelJoinString`). Three more pass but
for an object legend-engine's rows repeat and Pure gives once, the first ruling again (named in its register row). No
other moves. The stress corpus loses none and gains none (what it stacks is mapped in Pure or fetched as a graph: steps 2
and 3).

**SQL and saved plans** of legend-engine's own tests, against `main`: DuckDB's SQL is 218 characters longer in 3 groups of
tests and 16,836 shorter in 29; its saved plans 7,165 longer in 7 and 263,024 shorter in 28. H2's SQL is 253 longer in 3 and
18,853 shorter in 28; its plans 7,098 longer in 6 and 265,374 shorter in 28; the group with the test H2 newly answers holds
three more queries, and its SQL is 637 longer. Of lite's own queries two groups are longer, by 46 characters in all.

## Refused by name

- As on `main`: the size of a `limit`, `take`, `drop` or `slice` of a list of values; a value of the first object of a
  list; a map as an answer (`groupBy` of a list); the text or sum of a list joined with a written value; two lists of
  objects joined together, then told apart, sorted or cut.
- An association whose condition reads what further objects of its target hold.
- Inside a question, a list read off the objects a cut leaves of those a step leads to.
- Two dates of one join: an object kept in its owner's row, or reached through tables its owner's row joins, read at one
  date in a filter and at another in the step after it.
- A function of an object whose table has no key and which no equality joins.

## The proof and its guards

`WorkedAnswersTest`: 1,081 queries whose answers are worked out from the rows by Pure's rules, apart from any
run, on DuckDB, H2 and SQLite. `StoreEscapees` refuses a question left unplanned. The stress corpus and legend-engine's
own tests judge that nothing is lost.

## Tier and landing

Tier 2. One pull request a step, none started before the one before it has landed:

1. **The two faults in the planner**, no model to model in it (this page's build).
2. **Model to model is only the rewrite.** At least 5,632 of the stress corpus's 5,713 services copied behind a Pure
   mapping are right (`main`: 3,230), none lost that `main` answers.
3. **Nested JSON on the same two rules.**
4. **The rest, one at a time:** checked fetches, merges and explosions, JSON in a table's column, computed properties
   of table mappings.
