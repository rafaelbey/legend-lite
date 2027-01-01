# Model to model, whole: one rewrite and one graph builder (2026-12-24)

**Signed off:** the user, 2026-12-25: "Yes to both model to model and dates in json", their answer in the parity
program's coordinating session to "Do you sign off the model-to-model design and its build order, including the two
tests that change, and may #600 raise those two SQL size limits?". That session saw the answer typed and wrote this
line. It signs items 1 and 2 under "For your decision"; item 3 was not put to them and comes with the subtypes step.

**In one line:** a query over a class mapped in Pure is rewritten, before anything else reads it, into the same query
over the class it is mapped from. From there it is an ordinary query, planned by the code every other query uses.

## The problem

The design of 2026-12-23 (`2026-12-23-model-to-model-as-source-queries.md`) was proved on a build that ran beside the
old composition, and only for half of model to model. The composition was then deleted before associations and unions
were covered, and the holes were filled with a second graph builder and a route that read a mapped class "as rows".
Neither is the design: with them the branch gave 7 wrong answers with no error among 425 probe queries, and refused 39
that `main` answers. This page carries the same rule through every part, measured on a spike **with the old code and
both stopgaps deleted**: what the rewrite cannot say is a refusal by name, so each part below has the rule's own
answer or says "not solved". Nothing lands before it is signed.

## The rulings it rests on

G1, one road: one rewrite and one graph builder, no second evaluator. The execution tenet: the rewrite computes no
value. The upstream-fidelity tenet: lite follows Pure, and legend-engine's own tests are read for its answers; each
difference from legend-engine is posted below, as that tenet asks. It changes no ruling.

## The approach: a query over a mapped class, from start to end

```
T.all()->filter(t | $t.name == 'x')->graphFetch(#{T{name, firm{id}}}#)->serialize(…)     the query, T mapped in Pure from S
      │  SourceQueries: T.all() is S.all() kept by the set's ~filter; every property of T read is its line
      ▼
S.all()->filter(s | <name's line> == 'x')->graphFetch(<the tree, each node over S>)       the same query over S
      │  S mapped in Pure too: the rule again.  T a union: once a member, the rows put together
      ▼
a query over a class with a store (tables, a JSON record)
      │  the resolver's one funnel and its one graph builder (GraphEmission), as for any class
      ▼
SQL
```

A node of the tree becomes one of two things. Where its line is one property of the source, it is **the source's own
node under the class's key**, and the builder cannot tell it from a hand-written fetch. Otherwise it is **a node that
holds its line's value**: a value of the row; the row's own object under a key; or the objects a navigation reaches,
which are read by a query of their own. Nothing else builds JSON.

**Three parts, and calls go one way.** `SourceQueries` writes the query and the tree over the source; it asks only
what a mapping says. The resolver reads the rows, and resolves each child that needs a query of its own as it resolves
any query, before the builder runs. `GraphEmission` then emits: it is handed the row, the row's values and the built
children, and asks the resolver nothing. The spike first had the builder call the resolver back; that interface is
deleted, and no measure below moved. (Two classes that call each other is how the first build grew a second builder.)

### Part by part

Probes: 425 queries no test asks, run on `main` (ce1cc607) and on the spike, DuckDB: "as `main` / more / lost".
"Beside it": tried on `claude/parity-corpus-growth` (0fd6dc35, `climb/pure-extras-findings.md`), which sits on this
spike and is not merged into it; its counts are of legend-engine's own tests.

| Part | Its one rule | Measured | State |
|---|---|---|---|
| A query (filter, project, group, sort, cut, count) | the picture's first step | 78 / 34 / 0 | solved |
| A line of any shape (an `if`, a function, a derived property, a `map` or `filter` over a list) | it is ordinary Pure over `$src` | 33 / 17 / 0 | solved, but: a line that builds an object for another set, an enumeration read as a value (7 tests) |
| A graph fetch | the two kinds of node above | every probe with a fetch | solved, but: a computed child below an embedded or composite-key step is refused; one known wrong answer, below |
| An association between two mapped classes | it is an association between their two sources, its condition written over them | 44 / 22 / 0 | solved |
| A chain of mappings | the rule again | 10 / 10 / 0 | solved |
| An object passed on to a class no set maps | written as the source's object | in the rows above | solved |
| Shape and absence | a node is written as its own class declares, one or a list; a property with no line is empty | 3 of legend-engine's tests more | solved; answers change, below |
| A union | each member answers and the rows are put together; a sort or a cut is over those rows; a navigation to members told apart by a literal reads them as one set (`union-findings.md`) | 11 / 13 / 0; legend-engine's 4 union tests | solved. Not: a list after a cut |
| A checked fetch | the class's constraints are rules on its node, each written over the source as a line is; its source is the source's own checked object, one more node over the same row, and under it the JSON record's number and text | 9 / 4 / 0; 32 of legend-engine's tests more | solved where the chain ends at a JSON record; 12 tests left, below. Over tables no source is written, as on `main` |
| Dates | the query's date is the source's; a line of `p` is its value at the date asked; a line of `pAllVersions` gives versions, picked by their own dates; an object with no dates is the same at every date | 23 / 25 / 0; legend-engine's 13 dated tests: 5 to 9 | solved. Not: dates held inside a JSON record (4 tests) |
| Nested JSON | an object in a record is a row of its own, reached as a join is; a list keeps the document's order (`nested-json-findings.md`) | its own page; the stress tests below | solved there; 22 answers differ from the calculator, listed there |
| A merge | one set over the first member's source; each other source is reached by the merge's condition, as an association is | beside it: 4 of 4 | solved beside it |
| One source object making many (`p*`) | a set over the elements of the list its lines read | beside it: 14 of 29 | partly. Not: two lists, a list written out, sources that are not JSON |
| Several lines for one property | the lines' values put together | beside it: 5 of 7 | partly. Not: as a projection's column; one object given by two lines |
| Subtypes (`instanceOf`, a cast, `match`) | an object is of the class its `@type` names; a test of it is a read of `@type` | beside it: 12 tests, 8 of the 12 at a record's root and 4 of an object inside one | partly. Not: `typeName()`; over tables, untouched |
| JSON held in a table's column (a `Binding`) | the nested-JSON frame, its row the table's row and key in place of a record and its place | beside it: semi-structured tests 32 to 41 of 156, 1 lost | **yes, one mechanism**; most is left: a table or relation function with no single key, a column reached through a join, `extractFromSemiStructured` |
| Typed objects in place of JSON text | the tree of nodes names no JSON; only the lowering writes text | not tried | stays open, below |

**Totals on the spike.** Probes: 220 as `main`, 133 more, 61 refused by both, 9 differ, 2 lost; those 11 are the
"answers that change". Stress corpus: 6,902 of 7,049 right (`main` today: 6,528); 374 more right, none lost.
Legend-engine's own Pure tests: model to model 28 to 80 of 231, mapping features 253 to 260, none lost; beside it, 35
more. Its relational tests in this area: 26 of 30 and 5 of 7, the others on the roster as before; the 12 this lane
began with pass. The core's own tests: 2,391 of 2,393 on each of DuckDB, H2 and SQLite; the two are below.

### What is deleted, and what is not

Gone from `main`: `ClassSources.composeModelToModel` and what served it (`substituteSourceReads`, `transformOver`,
`wholeSourceStep`, `handedOn`, `castOver`, `navTarget`, `readsUnmapped`), `CastNav`, `GraphEmission.m2mAssocChild`,
`GraphEmission.datedNonTemporalChild`, `UnionFetch`. Gone from this lane's first build: the second graph builder in
`StoreResolver` (`valuedNode`, `lay`, `hold`, `build`, `NodeFrame`, `resolveObject`), the rows route (`pureSource`,
`pureRows`, `pureSetSource`, `rowsOf`, `mergedRows`) and the builder's way back into the resolver (`Valued`). Nothing
of them stays: a mapped class read as rows throws. With the column's frame, `BoundDocument`'s embedded instance goes
too, and drafts #486, #521, #565 and #567 are replaced by it, not merged.

**Not deleted, and the first page said they would be:** the builder's own evaluators for a relational class's derived
property (`derivedLeaf`, `derivedChild`, `chainedDerivedChild`, `navLeafSubquery`, `navAggSubquery`). A derived
property is a line over `$this`, so the node that holds a value can replace them. Not tried: it needs the whole
relational corpus as its judge, and is a step of its own after the rest lands.

## Answers that change

**Told.** No test expects `main`'s answer to these; each moves to Pure's answer or legend-engine's own tests.

1. A list property given one value, or one object, is written as a list (`"words":["a"]`; `main`: `"a"`), and a list
   property with no line is `[]` (`main`: `null`).
2. A dated key holds the versions of that date (`"vs(2020-06-01)":[old]`). `main` writes every version under it.
3. `toOne()` of a list in a JSON record is one value, and raises where there are several. `main` ignores the
   `toOne()` and answers the whole list. No mapping is involved: it can land apart.
4. A union with a relational member: `main` leaves that member's object and list empty.

**Asked.** Two tests of `main` expect a refusal and would get an answer: a constraint that reads a property with no
line (`GraphFetchCheckedIntegrationTest.aConstraintOnAnUnmappedPropertyIsRefused`: the defect is reported, as
legend-engine's tests expect) and a union's object projected (`LineSetRowsTest.aUnionsMembersRouteApart`: the same
values its graph fetch gives; legend-engine has not been asked this one yet, and is before the test changes). (Asked
2026-12-26: its graph fetch gives those values, and its projection fails with an internal error; register
`union-object-projected`.)

## What it will not do: not solved, or not this design's

- **A checked object's source, over tables.** Legend-engine's tests show the source only over a JSON record, and
  there the spike writes it, through a chain of three too. Over tables `main` writes none and legend-engine has no
  test: the spike keeps `main`'s answer. Written there as well, 9 probe answers would gain one; legend-engine is to
  be asked first. Of the 44 tests that expect a source, 12 are left: the words of a defect for a required property
  with no line (3), a source's object or list read whole (2), a constraint lite cannot yet evaluate over a record or
  a function it lacks (4), a record that cannot be read at all (1), and constraints switched off by an option (2).
- **A known wrong answer, with no error.** A child two steps away whose line joins a list (`hops: $src.body.legs`,
  with `ats: $src.stops.at->joinStrings('+')`) comes back once a value, and as one empty object where there is none.
  The rewrite is right and the source's own query is wrong, on `main` too:
  `Body.all().legs->project(~[a: l|$l.stops.at->joinStrings('+')])`. It is fixed in the resolver in the first step's
  pull request, with its test (`n_twostep.txt` in the record). (Corrected 2026-12-25: that pull request refuses it by
  name wherever a class mapped in Pure asks it, so there is no wrong answer there. The source's own query is fixed with
  the lists gathered through joins, a pull request of its own, since it needs no mapping to go wrong.)
  (Amended 2026-12-26: the planner answers the source's own query right since
  `2026-12-25-a-question-is-a-query-of-its-own.md` landed, so a table over the mapped class does too, and its graph
  fetch.)
- **A dated step at a date of the row that its join cannot read, shown as rows**: a step behind another
  (`$x.next.prices($x.day).amount`), and one step at a date worked out of the row
  (`$x.prices($x.day->adjust(1, DurationUnit.DAYS)).amount`). Refused by name, over a class mapped in Pure or over tables:
  `main` reads every version there, a wrong answer with no error, or fails inside. The steps need joining where both the
  object and the row that holds the date are at hand; until then there is no answer rather than a wrong one. A question
  about such a list (its size, whether one exists, its joined text) answers where `main` answers it.
- **More than one value of the row's own object, where its set's `~filter` may leave it out** (`kept: $src`, given to a set
  with a `~filter`): a list of it (`$x.kept.tags`), shown or asked about, whether it is there, and the object itself as a
  child of a graph fetch. Refused by name. One value of it answers, and so does one value of an object it leads to. Under a filter of the query's
  own (`$x->filter(y|$y.amt > 10).tags`), over tables or over a mapped class, such a list stays as `main` reads it, which
  is wrong: an object left out has a row for each of its values, where legend-engine gives it one, and a question about
  the list is asked a row at a time. The list needs the filter as the condition of its join: a change of its own.
- **Another set's objects as a query's rows** (`Firm.all().people->filter(…)`, where `people`'s line hands them to a set
  of the mapping, written in Pure or over a table, or an association leads to a set written in Pure). Refused by name, as
  `main` refuses it. The rewrite is right; the planner is not, after such a step: over plain tables, on `main` too, a cut
  counts rows in place of objects, an order is lost, an object's own date is taken for the query's. Step 4 fixes those
  first and then lets the step through (`docs/records/parity-program-2026-12-23/FOLLOW-UPS.md`, section 1). What is read
  of such objects for the query's own rows answers (`Firm.all().people.name`, or `$f.people->size()` in a column or a
  filter), and so does a step to objects of the source's that no set of the mapping takes, as on `main`. (Added
  2026-12-26. The refusal is `main`'s, put back; the user: "First 2 changes for sure".)
- **A fetched value worked out of a list and of a value of the object's own** (`$src.name->map(n|$src.names)`,
  `$src.name->concatenate($src.names)`, `if($src.id == 1, |$src.names, |[])`): refused by name, as on `main`. The object
  would come back once for each value of the list. As a column of a table it answers where `main` answers it. (Added
  2026-12-26.)
- The parts marked "not" in the table. Out of this design: XML (12 tests), units of measure (6), a model connection
  of objects (7). 58 more fail on something else: 48 outside model to model, 10 small ones inside it, each listed in
  the record.

**Differences from legend-engine, posted as the fidelity tenet asks.** Each gets its register row in its own step's
pull request; the tables are on the pages named above. A merge of several records: legend-engine makes one object of
the first of each and drops the rest; here, one for each record of the first source. An exploded set cut by
`first()`, `slice` or `drop`: legend-engine passes over the cut; here the objects made are cut (8 of its tests).
(Corrected 2026-12-25: this page said legend-engine cuts the source's objects. It does not: it passes over `take`,
`limit`, `slice`, `drop` and `first`, and a filter before them, for any class mapped in Pure over JSON.) A record
whose `@type` is `null`: legend-engine fails; here it is the connection's class. A `@type` that names nothing usable:
legend-engine reads the connection's class and says nothing. (Corrected 2026-12-25: this page called three of these
answers Pure's. For a merge, an explosion and an `@type` there is no answer of Pure's: legend-pure never runs them.
What was meant is legend-engine's own older executor, `core/store/m2m/inMemory.pure`, and its `fromJson`. The record:
`climb/step-5-tests-and-rows.md` on `claude/parity-corpus-growth`.)

### What typed objects need of the builder

`SourceQueries` and `GraphEmission` decide which objects and values a node has, the class it is written as and its
rules. They name no JSON, and must not start to: the lowering alone chooses JSON text today, typed rows later. Two
things in the tree are spellings of the JSON and would move to the lowering then: a dated key's text
(`vs(2020-06-01)`) and the checked object's `defects` and `value`.

## The proof: guards and cost

The measures are the table and the totals above; the evidence is in
`docs/records/parity-program-2026-12-23/climb/model-to-model-probes/` (the probes, both sides' answers, every count
here) with `union-findings.md`, `nested-json-findings.md` and, on the other branch, `pure-extras-findings.md`.

- **Ledgers: none that rises only on your word rises.** This lane's first build had raised three; a five-line fix is
  applied. `SystemEditionReadsLedgerTest` and `OneSeamScoreboardTest` now end one read below `main`'s pins, which go
  down at landing. `IdentityGuardrailTest` is 209 against a pin of 207: both extra name comparisons are in the union
  spike's code and go in its build.
- **Guards the spike trips, each fixed in the build and none by moving a pin:** two methods over 250 lines
  (`GraphEmission.buildGraphNode0`, `StoreResolver.resolveRows`); an empty list written as an array literal in the
  lowering, which must be a node of its own; one unordered set; the union spike's debug switch and one more walk of a
  class's subclasses; a test fixture for the new rule record.
- **SQL size.** One corpus family grows 1.6% (27,275 to 27,717 characters): objects read from a JSON payload are
  listed in the record's order, 38 characters a statement. That order is the document's own and is data: it stays
  when draft #591 takes a fetch's sort by primary key away, and nothing else here depends on #591. One SQLite pin
  grows 18 characters; its cause is not found yet. Against a hand-written twin: not measured on the spike.
- **Mostly DuckDB.** The core's tests ran on H2 and SQLite too, with the same two results; the probes, the stress
  corpus and legend-engine's tests ran on DuckDB alone.

## Tier and landing

Tier 2, DuckDB first, H2 and SQLite green. The spike is not for merging: the build for landing is written from it,
with the probes turned into tests, one pull request a step, `main` (140 commits on) merged first. The order: the query
and the graph fetch with associations, chains, passed-on objects, shape and dates; unions; nested JSON; the checked
fetch's source record; merges, several lines, explosions and subtypes; JSON in a column; last, the relational
derived-property evaluators. The first two land in one pull request: the first alone, on today's `main`, loses five
stress tests `main` answers, each a union of Pure sets (`CM_M2M_Union`, `MXC_Gross_Compute_Union_Root2`,
`MXC_Gross_Equals_Union_Root2`, `MXC_Qty_Groups_Union_Root1`, `MXC_Ref_Distinct_Union_Root2`), which `main` answers
through the composition the first step deletes.

(Amended 2026-12-26: the query, the graph fetch and unions land in three pull requests, not one, each with its finish
line written before its code; the user was told so before the first: "split step 2 into smaller pieces that each merge
on their own". Nothing is lost between them, because the old composition stays until the last, for what no piece has
taken yet and for nothing else:

1. A query that answers a table, over a class mapped in Pure from one class over tables, and mapping over mapping; but
   for the step above, which waits for step 4.
2. A graph fetch and a query that ends in objects, over the same.
3. A union one of whose sets is mapped in Pure, and an association between two such sets. Left as they were: the whole
   objects of a sorted or cut union with no tree given; after a sort or a cut, `distinct()`, a cast or another function,
   and a step to objects of tables from sets all mapped in Pure; what leads to a union whose sets are not told apart, or
   are partly in tables. A list or a step after a cut that no row holds is refused by name.

A source a JSON text gives, and a dated class made of one that keeps no dates, come with step 3, the sources that are
nested JSON: both are read there in the one way a record is. The second needs an answer first, because legend-engine has
two: over JSON its own four tests give the object at any date, over tables none at all.

`SourceQueries.NotHere` is the list of what is still read as it was: what a piece takes leaves it, and with the last of
them the list, the exception and the old composition are gone.

Each piece is held to one rule, told to the user before the first landed: a query over a mapped class answers as the same
query over its tables, and nothing `main` answers right is lost. What a query over plain tables gets wrong too is the
planner's: it goes on the list of `FOLLOW-UPS.md` and does not hold a piece up.)

(Amended 2026-12-26: what is left, in what order and with which finish lines, is in the plan of record,
`docs/records/parity-program-2026-12-23/MODEL-TO-MODEL-PLAN.md`. The user: "Let's write this down as the formal execution
plan". The steps above are renumbered there: what this page calls step 3 and step 4 are its steps 2 to 7. The question of a
dated class made from one that keeps no dates is answered: Pure gives the object, at any date, as legend-engine does over
JSON. A property with no line, "empty" in this page's table, takes the plain value of the same name that the source class
itself declares, where it can hold it, as Pure and legend-engine have it, and is empty where there is none: the plan's step
2. The user's go-ahead on the plan, 2026-12-27, is quoted there.)

## For your decision

1. **Sign the design and its build order.**
2. **The two tests** under "Asked": may their expected refusals become the answers above?
3. Only if legend-engine's silent answer to a `@type` that names nothing usable is to be kept for its own projects:
   that is one more read of the edition in the type-checker, which rises only on your word. It is asked here once, for
   the subtypes step.
