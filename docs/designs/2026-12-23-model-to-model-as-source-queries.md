# A query over a class mapped in Pure is planned as its source's query (2026-12-23)

**Signed off:** the user, 2026-12-24: "Start the model to model work"

**In one line:** a model-to-model mapping is a function, so inline it like one. Then a mapping may say whatever a query
may say, and any query works over the class it makes. That is what Pure does, and more than legend-engine does.

## The problem

In Pure a model-to-model mapping turns a source object into a target object. A property is any expression over `$src`,
and the target is an object like any other: a program filters it, projects it, groups it, or reads on through it
(legend-pure's reference, section 2; its executor, `core/store/m2m/inMemory.pure` at the pin). Legend-engine keeps part
of that: over objects and JSON it answers only a graph fetch, and over tables only what its SQL generator can translate.

Lite does neither. It turns a mapping's properties into columns and navigations, and refuses a property that is
neither. A graph fetch then has a second evaluator of its own for the same expressions (`GraphEmission`, 3,296 lines),
and that one knows fewer.

| What Pure has | What it gives people | legend-engine | lite today |
|---|---|---|---|
| Any expression in a mapping: navigation, `map`, `filter`, `if`, a function, a derived property, an object built in place | the whole language, not a subset | in a graph fetch | refused unless it comes to columns |
| Any query over the class made | reports over a model, not only JSON | over tables | for the mappings it can compose |
| A property with no line copies the source's of that name, all the way down | a new version of a model is written as what changed | in a graph fetch | refused |
| `name* : $src.staff.name` | one source object makes many | in a graph fetch | refused |
| Several sets merged into one object, several lines for one property | one object from several sources | in a graph fetch | refused |
| Enumeration mappings, associations between two such classes, constraints | codes become enumerations, models link, bad data is reported | yes | in part |

On DuckDB, after #469: of the stress corpus's 57 model-to-model tests, 19 are right, 21 are refused for what the mapping
says, 16 sit in a file lite leaves out and 1 uses an assertion the test runner does not judge. The graph fetch's
evaluator refuses 10 relational tests more. Of upstream's 245 model-to-model tests, 231 load; lite passes 2, and gets 23
more right but for one object written as a list of one.

## The rulings it rests on

G1, one road: two evaluators of one language is the second road this removes. The execution tenet: the database computes
every value; the rewrite computes none. The upstream-fidelity tenet: lite follows Pure. Register rows S21, S27, S30,
`m2m-narrowing-refused` and `m2m-passthrough-refused-at-build` stand. It changes no ruling.

## The approach

1. **Inline the mapping.** `T.all()` over a set mapped in Pure means
   `S.all()->filter(<its ~filter>)->map(s | ^T(name = <its line>, …))`. The resolver writes that, where it knows the
   mapping in force, and the inliner's own rule does the rest: `(^T(name = e)).name` is `e`. What is left is a query
   over `S`. If `S` is mapped in Pure too, the rule applies again, so a chain of any length ends as a query over tables,
   JSON or data, planned as one written by hand.
2. **Plan a graph fetch's node as a projection's row.** A leaf is its property's expression over the node's object; a
   child is the rows its property's expression gives. The SQL that writes the JSON stays.
3. **An object inside a JSON record is a row of its own.** The object or list a record holds under a property is
   reached as a navigation, as a join is: a list gives one row an element, with its place; one object gives one row;
   each is found by its record's place and its own. A child, a filter, a count and a path through it are then planned
   by 1 and 2 as over a table. Today a record is one cell and only its plain values are read.
4. **Write each of Pure's extras in that one rule**, none as a mechanism. An unmapped property is `$src.<its name>`. An
   exploded one maps over the list with its position. An enumeration mapping wraps its line. A merge builds one object
   from several sources' lines. A union asks the query of each member and puts the rows together, as a relational one
   does today.

**It deletes** the composition of bindings (`composeModelToModel`, `substituteSourceReads`, `CastNav`) and the graph
fetch's evaluators (`derivedLeaf`, `derivedChild`, `chainedDerivedChild`, `navLeafSubquery`, `navAggSubquery`,
`m2mAssocChild` and their like): about 1,400 lines, for about 1,000 new. A step is done when what it replaces is gone.

## What it will not do

XML sources and units of measure, for now. No new SQL vocabulary, no new flag, no change to what a relational mapping
means. Whether a graph fetch answers typed objects in place of JSON text is a question of its own, measured apart.

## The proof

- **A throwaway build** of 1 and 2 (about 1,000 lines, never committed) ran on 2026-12-23. Of the 21 stress tests
  refused for what a mapping says, 20 are right on it; the last is a merge, which is 4's. None that was right broke.
- **Run again on 2026-12-24**, with 212 new stress tests that cross 17 ways of writing a property with 15 kinds of
  query: 163 are right on it, 100 of them among the 104 legend-engine gets right. Lite with #490 gets 44. The 56 older
  model-to-model tests go from 37 right (with #490) to 52. Of the 6,181 stress tests right today, none broke. Of the
  49 not right, 31 map to a union, which is 4's; 9 add up an empty list, where lite answers nothing as legend-engine
  does and Pure answers 0, a question of its own; 3 lose or misread a row; 6 are other shapes lite cannot plan yet.
- **Nested JSON, tried on 2026-12-24** with 22 cases asked of both engines: one object, a list, two levels, a computed
  value, a filter at each level, counts, flattened values, a null object, identical records, identical elements, a
  missing list, the first of a list, exists, emptiness, a sort, a joined text and a chain of two mappings. The trial
  with 3 matches legend-engine on 19. Lite with #490 gets 1 right, 4 wrong and refuses 17. Of the trial's other three, two are
  wrong (a list two levels down keeps a null for an empty middle and loses its order; a joined text of nothing is null
  where legend-engine writes the empty text) and both are right on a branch not yet pushed, which fixes the same reads
  over joins; one is refused, an `exists` two levels down. With it the whole stress
  corpus ran again: 134 more tests right than on the code it sits on, none lost.
- **Its SQL is as lean as hand-written SQL.** 26 of the model-to-model tests it gets right have a twin, the same query
  written straight over the tables. For 24 the two texts are identical. The other two pairs differ in what they ask.
- Of upstream's 245 it loses 2 answers lite gets right today (an enumeration value's name read off JSON): they must be
  won back before 1 lands.
- **The stress corpus grows first:** a generator for the table above, each row crossed with the others, over one and two
  layers, tables and JSON, under a projection, a filter, a sort, a group and a graph fetch. Its answers come from the
  calculator.
- **The SQL stays lean:** a guard holds a model-to-model test's SQL to its twin's.
- Upstream's 245 become a floor that only rises. Its 2,417 relational tests, and every stress test now right, stay so.

**What is still to solve.** The throwaway build ran beside today's code and left it three shapes: dated classes (14 of
upstream's 245), a property with no line (8) and a child whose class is mapped to a table (7). Two are solved since: a
child whose set has a filter of its own (5), as a filter on the values it is given; and a JSON record's nested objects
(27), by 3, with these left to the build: a nested list keeps its order by its place, written in each dialect's own
way; an `exists` two levels down; a list written in the JSON as one object. Upstream's 27 nested tests have not been
run on the trial yet: the 22 cases above stand in for them until the corpus has its own. It did not try associations between two such classes, or unions as one query. Each must be covered
before today's code can go, so 1 and 2 land only as they retire what they replace. If one of these cannot be written
as its source's query, the work stops there and comes back to you.

## Tier and landing

Tier 2, on DuckDB first; H2 and SQLite stay green. In order: the generator; 1, and the composition goes; 2, and the
evaluators go; 3; then 4, a pull request a row of the table, each with its stress tests.
