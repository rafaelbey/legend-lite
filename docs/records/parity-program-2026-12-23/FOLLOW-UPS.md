# Model to model: what is left, so that none of it is lost (2026-12-26)

Written when step 2's first piece landed (#665), kept as each later piece lands. The user, 2026-12-26: "Let's do nested json but let's not lose all the
planner fixes as follow-up / Let's also not lose pure m2m and typed m2m/graph fetch as later follow-ups too".

An item leaves this page in the pull request that settles it. **The order, and what each step has to reach:
`MODEL-TO-MODEL-PLAN.md`**, the plan of record; the steps named here are its steps.

## The order

| | What | Its page |
|---|---|---|
| Step 2 | JSON in a table's column under a class mapped in Pure; a dated class made of one that keeps no dates (**Over a JSON document**, in section 2) | `MODEL-TO-MODEL-PLAN.md` |
| Steps 3 to 6 | checked fetches; merges, several lines, explosions; subtypes; small gaps | the same |
| Step 7 | **sections 1 and 2 of this page**, then `Firm.all().people->…` through a mapping | this page |
| Then | JSON in a table's column under a table's mapping; computed properties of an object that is not there | section 3; needs a design page |
| Then | what only Pure has of model to model; typed objects in place of JSON text | sections 4 and 5 |

## 1. The planner, after a step (step 7, first)

`F.all().people->…` asks of other objects than it starts from. After such a step the planner has faults, and they are
`main`'s: a query over plain tables shows each. In these rows firm 1 has Ann (1) and Bob (2), Ann the pets rex and tom
and the tags x and y, Bob the pet rex and the tag x.

| | The query | It answers | Right |
|---|---|---|---|
| a | `F.all().people->sortBy(p\|$p.id)->first()->project([y\|$y.id, y\|$y.pets.pn],['id','v'])` | `[1, rex]` | `[1, rex] [1, tom]` |
| b | `F.all().people->sortBy(p\|$p.id)->take(2).tags` | `x, y` | `x, y, x` |
| c | `F.all().people->sortBy(p\|$p.id)->drop(1)->project(…)`, the columns of a | from `[1, tom]` on | from `[2, rex]` on |
| d | `P.all()->sortBy(p\|-$p.id)->take(5).pets.pn`; with no cut too: `S.all()->sortBy(x\|-$x.k).nxt->project(~[k: x\|$x.k])` | the pets in any order | in the order of the people |
| e | `F.all().people->toOne()->project([y\|$y.id],['id'])` | every person | an error: there are several |
| f | `V.all(%2020-06-01)->map(v\|$v.of)->project(~[a: s\|$s.vs(%2021-06-01).now])`, `now` being `$this.same($this.businessDate).txt` | the version of 2020 | the version of 2021 |
| g | `$x.boss.nxt->filter(z\|$z.k > 1).nxt.name`, a column | an internal error, "converted-slot read in unrecognized shape" | an answer, or a refusal by name |
| h | `$x.boss.nxt->filter(z\|$z.nxt.name == 'b').name`, a column | refused; before #665 the filter was dropped | an answer |
| i | `S.all().nxts->filter(y\|$y.boss.k > 1).nxts->project(~[k: x\|$x.k])`, and `$x.nxts.nxts->filter(y\|$y.boss.k > 1).nxts->size()`, a column; `boss` is an association's end | asks the boss of the object the step was made from | the boss of the object it leads to |
| j | `$x.nxts->drop(1).boss.reports.name->joinStrings(',')`, a column | drops one of the reports | drops one of `nxts` |
| k | `S.all()->project([s\|$s.id, s\|$s.orders->map(o\|$s.orders.item)],['k','a'])`; `$s.orders->map(o\|$s.orders->map(z\|$o.item + $z.item))` too | refused by name since the made objects' pull request; `main` answered one value an item, `[1, pen] [1, ink]` | every item's whole list: four rows for an owner of two |
| l | `S.all().orders->project([o\|$o.item, o\|$o.qty],['i','q'])` | a row of nothing for an owner with no orders | Pure: no row for it. Not a fault of the code: `main` keeps legend-engine's left join on purpose (`StoreResolver`, "the engine's null rows are asserted by the corpus"); over records it has no such row. Kept by the signed design of 2026-12-25 (`a-question-is-a-query-of-its-own`) and the register's `function-of-a-missing-object`; the user, 2026-12-31: "Yes make all the engine quirks on engine door/edition", so legend-engine's edition keeps the row and lite's and Pure's have none (its design page is next) |

- a to c: a cut after a step counts the rows of the joins above it. `StoreResolver.cutFirst` puts a cut beneath them, but
  not after a step.
- d: `FlattenOps.sortAboveCuts` does not state the sort again where the next thing is a step.
- f: `TemporalFrame.inForceAt` gives an object reached by a step the query's own dates.
- i: `StoreResolver.scopeMaterials` joins what an operation before the next step reads. The association's condition reads
  the first object's columns there: it is not put over the step's (`overRowOf`), as the two other places that join an
  association do. Of 3,000 random chains in a column over plain tables, 73 are wrong on `main`: 72 have this form, one is j.
- k: a list read again inside a function of each of its items is flattened onto the list's own rows
  (`Substitution.inlineParam`), so each item sees its own value where it should see every item's. Answering it needs
  the list joined a second time. A question about the list (its size, a sum, `joinStrings`) is asked apart and is
  right. An object made for each item that holds a list of the same items reached it through a mapping's line, so the
  refusal went in with the made objects; `read-again.txt` records it. The planner's refusal is of the list itself
  read again; by another path (`$t.orders.maker->map(m|$t.orders.item)`) a query with no mapping still answers one
  value an item. A made object's value is refused for any list that is not its item's, by whatever path
  (`SourceQueries.ofItsItem`).
- A filter that reads two objects, before a step to one of them (`S.all()->filter(x|$x.nxt.k == $x.boss.k).nxt`), answers
  since #665, where `main` fails inside. With a sort or a cut beside it, it has the faults of a to d, as a filter of one
  object has.
- g is not of a step alone: `main` refused it by name over a class mapped in Pure, and since #665 it fails there as it
  does over tables. The user was told and agreed that it waits.

**Then lift the refusal.** Because of these, a query over a class mapped in Pure still refuses to take the objects of
another set of the mapping as its rows (`SourceQueries.stepOf`), as `main` does. The user, 2026-12-26, to putting it back:
"First 2 changes for sure". What it holds back is known to be right already: the 21 queries of `climb/steps-as-rows.txt`, each
asked and refused in `WorkedAnswersTest` under the same name, three of
`ModelToModelNavigationTest.whatIsNotReadYetIsRefused`, and 782 of the 5,100 random questions.

## 2. The rest of what was found on the way

All of it is `main`'s too, over plain tables. `x` is a person: an optional `boss`, `firm`, `nick` and `age`, lists of `pets`,
`friends`, `staff` and `tags`; Ann has no nick, the pets rex and tom, and the tags x and y.

**Wrong, with no error.** Asked again on 2026-12-26, each as a column of `P.all()->project(…)`:

| The query | It answers | Right |
|---|---|---|
| `$x.pets->filter(t\|$t.pn != 'rex')->first().pn` | every pet's: the `first()` is dropped | the first one's |
| `$x.boss.home->filter(h\|$h.city != 'a').rooms.nm`, `home` an embedded object; and compared in a filter | the rooms of a home in `a` too: the filter is dropped. With no step before it (`$x.home->filter(…)`) an internal error | the rooms of the homes kept |
| `if($x.id > 1, \|$x.pets.pn, \|[])->isEmpty()` | a row for each pet; on H2 and SQLite an error | one answer |
| `$x.tags->concatenate('z')->joinStrings(',')`, and `$x.nick->concatenate($x.tags)->joinStrings(',')` | a row for each tag: `x,z` and `y,z` | `x,y,z` |
| `$x.nick->map(n\|$x.tags)->isNotEmpty()`, and with `contains('x')` | a row for each tag | one answer |
| `$x.tags->sort()->take(1)` | every tag | the first |
| `$x.tags->toOne()`, for two tags | a row for each | an error |
| `$x->filter(y\|$y.age > 35).tags` | for Ann, whom the filter leaves out, an empty row for each tag | one empty row, as legend-engine |
| `$x->filter(y\|$y.age > 35).tags->size()` | a row for each tag, each 0 or 1 | one number |
| `$x.pets.pn->sort()->tail()->isEmpty()`, and with `init()` | false for a list of one | true |
| `$x.pets->distinct()->map(t\|1)` | 1, once for everybody | a row for each pet |
| `$x.pets.pn->distinct()` | each name as a list of its own, `[rex]` | `rex` |
| `$x.nick->contains('n')` | looks inside the text: true for the nick `ann` | no nick is `n`; ask legend-engine |
| `$x.tags->map(t\|$t == 'x')->or()`, for nobody's tags | null | false |
| `'<' + $x.nick->toOne() + '>'`, for Ann; `$x.pets->toOneMany()`, for no pets | `<>`; no pets | an error (S384) |
| `$x.tags->plus()` on SQLite | 0 | the texts joined; DuckDB and H2: an error |
| `P.all().nick->sort()` on H2 and SQLite | an empty row for each person without | none |
| `P.all()->filter(x\|$x.nick->isEmpty()).nick->isEmpty()`: the only rows hold no value | false | true |

And DuckDB 2.0.1's `common_subplan` optimizer gives a wrong answer for one of the random questions. It would be switched off
where `projection_pullup` is: `DuckDatabase`, `DuckDbHostOperations`, `python/legend_lite`.

**A test of a list, where there is nothing in the list.** It is nothing in place of false, so an object is left out that Pure
keeps (asked 2026-12-27; legend-engine keeps it too, asked with `!` and `!=`). Over plain tables too, where one old test
expects the wrong answer (`ResolveTemporalContextTest.liftedFilterUnderNotEqualExcludesUnmatchedParents`). With `T` for
`$x.pets->filter(t|$t.age > 3).pn == 'rex'`, of somebody none of whose pets the filter keeps:

- `!T`, and `!=` in place of `==`. Right where nothing filters the list. Built in `3da18ef86d`
  (`SyntheticHeads.FilterCtx.beneathNot`, and the negated comparison in `Substitution`).
- `T == false`, `eq(T, false)`, `T->in([false])`, `T->toString() == 'false'`, `xor(T, true)`, and `T` compared with another
  test; a list that nothing filters has this fault too (`($x.pets.pn == 'rex') == false` of somebody with no pets). Two such
  values that are both missing are not equal. In a sort by `T` the object comes last. As a column, or in a tree, `T` is null.
  Not built.

`T` itself, under `&&` and `||`, and as the condition of an `if` is right, but that two pets that match give the object
twice, as legend-engine's rows do; in Pure `['rex', 'rex'] == 'rex'` is false.

Until the fix, a graph fetch of objects told, or sorted, by a list that the query or a line filters is refused, `T` itself too
(`SyntheticHeads.filtersAList`), as it always was: `T.all()->filter(t|$t.mainPet.pn == 'rex')->graphFetch(…)`, `mainPet` a line
that filters. But where the tree holds a value that a line works out, the fetch is planned as a table's rows (`GraphValues`)
and answers: `T` right, the rest of the list above wrong, as on `main`. Whole objects with no tree are read alike, and are refused
since #665 where no line works a value out; before it `T` was right there and `!T` wrong.

Several lists put together, a merged class's sets or two that the query puts together, are answered as one of them is, so
wrong in a table where that is wrong; a fetch of them is refused whatever the lines (`ListsTogether.requireOfEachObject` asks each
list for a fetch of no property: that goes with the fix). Where two steps are filtered,
`$x.os->filter(…).qs->filter(…).nm != 'a'`, legend-engine makes the first filter a condition of the row, and the fix does too.

**A cut that counts rows.** Over plain tables: `P.all()->sortBy(x|-$x.id)->take(3)->filter(x|($x.pets.pn == 'rex') ==
false)->take(5)`: only the last cut is put beneath the join of the list (`FlattenOps.cutBeneathAList`), and the first counts a
person once for each pet. A sort by such a value, `sortBy(x|$x.pets.pn == 'rex')`, gives a person once for each pet too.

**Refused, or an internal error.** Asked again the same day:

- A join named as a column of the main table: every query of a class that reads through it, "the column 'ST' already exists in
  the relation".
- An internal error: `$x.friends->filter(c|$c.boss.boss.firm.nm == 'one').staff->size()`; `$x.tags->tail()->count()`, and
  with `init()`; `$x.tags->sort()->reverse()`; `P.all()->distinct().tags`; `P.all()->exists(p|$p.id == 1)`, but on SQLite.
- A raw database error: `if($x.id > 1, |$x.tags, |[])->joinStrings(',')`; `$x.tags->sort()->map(…)`.
- Refused: `$x.nick->map(n|$x.tags)->size()`, and with `joinStrings`. For these, for the `if` and for the two rows of the
  table above there is one idea to try: `v->map(n|list)` is `list->filter(_|v is there)` and `if(c, |list, |[])` is
  `list->filter(_|c)`, both of which the planner asks right today. A single value put beside a list is what remains.
- Refused: `$x.pets->sortBy(…).pn`, and with `first()`; `$x.pets->take(1).pn`; `$x.pets.pn->filter(…)` as rows;
  `$x.tags->limit(1)->size()` and `$x.nick->take(1)`, with `limit`, `take`, `drop` and `slice` alike;
  `$x.pets.w->concatenate(1)->sum()`; `P.all()->distinct().pets->…`.

**In a graph fetch.** Found with step 2's second piece, and `main`'s too:

- Wrong, with no error. Of an object that its owner's row holds in part, `o(item: …) Otherwise([oset]: @SO)`, a fetch of
  the class of the tables writes null for `item`; a column is right. Over a class mapped in Pure from it the fetch is refused.
- Wrong, with no error. The object comes back once for each value: `$src.tags->toOne()` where there are several,
  `['k', 'l']->concatenate($src.tags)->joinStrings(',')`, and a list whose mapping works out a value of a join
  (`tagged: concat('t', @J | G.TAG)`; over the class of the tables too). A dated step behind another in one tree, over the
  class of the tables (`vs(%2020-06-01){txt, w(%2021-06-01){lab}}`), reads the second at another date. A list read through
  a join (`tags: @J | G.TAG`) writes a row whose column is empty as `null` (`["x",null]`); legend-engine leaves it out.
- An internal error: a fetch through a line that maps over a path, `$src.os->map(z|$z.s.o)`, where any property of the class `s` leads
  to is mapped with `Otherwise` ("association-leaf rewrite hit TypedNewInstance"). A column answers.
- `joinStrings`, `and()` and `or()` of an empty list are Pure's `""`, true and false in a fetch over a class mapped in Pure, and null
  in a column, over the class of the tables too.
- Refused: a value worked out of a list and of a value of the object's own; the object itself as a child, where its set's
  `~filter` may leave it out (answered over a JSON document); two lists of objects put together and then fetched; a list sorted and then cut or mapped, the
  second in words that name no feature.
- Refused, over the class of the tables too: a fetch of what a step leads to whose tree goes on through a join
  (`S.all().ws->graphFetch(#{W{lab,zs{zz}}}#)`), so a line of two steps (`ws: $src.next.ws`) whose objects are fetched with such a list.
- Refused, and left of step 3: a checked fetch of the object itself (`view: $src`), or of an embedded one, whose
  class has constraints, and of a list of one (`views: $src`) with constraints below it. legend-engine reports them, the path of a list's with
  its index, 0. The place is `GraphEmission.ofTheRow`; `CheckedDefectsToLists.prefixed` writes no index but a path's last.
- A computed property of a class over tables that gives a list (`$this.tags->map(…)`): refused; with `first()`, `sort()` or
  `distinct()` an internal error; `$this.pets.pn` a raw database error. Over a class mapped in Pure the same lines answer.

**A checked fetch.** Left of step 3 (2026-12-30):

- **The source's own rules are not read or worked out:** its `defects` are empty, where legend-engine lists its class's
  broken rules, and it holds nothing that only those rules read (register: `checked-source-rules-not-worked-out`; the
  user, 2026-12-30: "Yes"). Six of legend-engine's tests wait. Switched on after the two fixes below, each a piece of the
  plan's order. When they are, a rule that reads what the source's mapping leaves out, or that lite cannot read, must not
  fail the fetch (the third review of pull request 766: read without being worked out, such a rule failed fetches that
  `main` answers; `mapped-checked`, `unmappedT`), and one that reads a value behind a join to many must not give an
  object once for each row (the fourth review; `manyruleT`). Two tests that pass while the rules are not read have a
  source's rule that calls `isDistinct` and `isEqual` by a tree, step 6's. `SourceIsNotCheckedTest` goes with the switch:
  it holds that a source's rules change nothing.
- **A raw database error on H2, `main`'s, not met in a fetch any more:** a column of a relation that the statement
  reads twice, bound at its head (`WITH __let0 AS (…)`), is read there without its quotes where the relation is a
  connection's records, and H2 does not find it (`Column "t1.U_FRAME_ORD__" not found`). A cut fetch reached it, for an
  object written over its owner's row counted as a second read of the rows (`me: $src` on `main`; every source of a
  checked fetch, the fifth review of pull request 766): it is no read now (`SharedRelations`; `mapped-checked`, `cut`,
  `rest`, `plaincut`). Records that a statement really reads twice still would; the one join the review tried did not.
- **Fails the fetch, where legend-engine writes a defect:** a rule that raises (a division by zero, a `toOne()` of none or
  of several). Legend-engine catches it and writes "Unable to evaluate constraint [id]: " with the error's message, or
  "data not available - check your mappings" for a value that is not there
  (`legendJavaPlatformBinding/shared/constraints.pure:157-178`). A piece of its own, with its design.
- A raw database error, `main`'s: a rule that reads the first of a list (`$this.orders->first()->toOne().qty > 1`), "More
  than one row returned by a subquery used as an expression", in a checked fetch of its class, from JSON and over tables.
- **Refused, where `main` answers without a source:** a checked fetch of a class made of a row that holds a JSON column,
  where the source has to write the document's object and cannot yet. Three shapes, six of the 844 recorded graph
  fetches asked as checked ones (2026-12-30; the other 838 answer as on `main`, 578 of them with their source): a document
  of another row that a join leads to (`bf: $src.boss.doc.first`, "'doc' used as a whole value is read through a
  Binding"; `json-column` `col/joined_g`, `table-column` `joined/own_and_boss_first_fetch`); a document of rows that a
  relation function makes (`~func`; `relation-column`, the three `line_fetch`), what holds such rows not being told to
  the source; objects of a document's list handed on through a second mapping layer (`json-column` `chainC/g2`, "a graph
  child whose objects its owner's own record holds"). The way is a graph child that is a JSON column's object, written by
  the graph fetch itself at any depth (the last item of this list), in place of the source's own top-level case
  (`SourceTrees.ofAColumn`).
- **Refused on H2 alone, where `main` answers without a source:** a checked fetch of a class whose line takes the one
  element of a JSON list (`v: $src.doc.orders->toOne().item` of a JSON column, `json-column`'s `ways`, `t::C`;
  `x: $src.orders->toOne().item` of a JSON connection's record). The source writes the whole list, which lite's H2 dialect
  does not write yet ("a list's places over a list that is no literal reached H2"); the line alone needs one element.
  DuckDB and SQLite answer, with the source. Found by the second look of pull request 766's last review; it goes with the
  H2 dialect's lists. No recorded question holds it yet.
- **A condition nested in another's guard doubles in size at each level** (found 2026-12-30 by the second look of the
  `&&` fix's review, pull request #769). An `&&` or `||` read as a value keeps its guard's NULL by writing the guard
  twice (`docs/designs/2026-12-30-and-or-in-order.md`), so `((((a && r1) || r2) && r3) || r4)`, each `r` able to
  raise, writes `a` 16 times. As a column the copies are shared (compute once). In a list's lambda nothing shares them:
  on DuckDB 4 operators are 2,461 characters (582 on `main`), 8 are 40,100, 12 are 643,000, 14 are 2.6 million and take
  12 seconds, and 20 ran out of memory. Hand-written conditions rarely nest past a few levels; derived properties
  that read one another can. No form of SQL's searched CASE reads a guard once and keeps its NULL (the form
  that drops the NULL was tried and withdrawn: a NULL guard is also an object that is not there, the design page's
  last section): the way is a CASE that reads its operand once (`CASE g WHEN TRUE THEN r WHEN FALSE THEN FALSE END`,
  NULL where the guard is; or exact, with `ELSE NULL AND r`, the smaller side written twice), a kind the SQL data
  does not have and that 26 files of the core would read. The size is pinned at each depth by
  `SidesInOrderTest.aGuardThatIsItselfSuchACaseDoublesAtEachLevel`.
- **A group's key read again beside a second condition, `main`'s** (found 2026-12-30 by the review of the `&&` fix,
  pull request #769): a relation grouped by a condition, then filtered by that key and something more
  (`->groupBy(~[k], …)->filter(r|$r.k->toOne() || ($r.n > 1))`), or read by an `if`. H2 answers "Column "t0.AGE" must
  be in the GROUP BY list": it knows a key's reading only where the reading is the whole test. DuckDB does the same
  where the key is an AND and the filter adds an `&&` (the two are written as one AND of three sides, which is no
  reading of the key). Four questions of `sides-in-order` are on H2's floor for it.
- A property that a line reads at a date (`$src.w(%2020-06-01).lab`) is left out of the source. What legend-engine writes
  there was not asked.
- An object of the source with nothing read of it (a rule reads `$this.employees->size()`, the tree asks nothing below it):
  legend-engine writes it empty in the source (`"employees":[]`), lite leaves it out. Two of legend-engine's tests.
- Refused when the source's rules are worked out: one that reads through a list of the record
  (`$this.employees.address.street`), "derived graph leaf 'constraint$0' … not inlinable yet". One test.
- Refused, where legend-engine reports a defect ("Unable to evaluate constraint [0]: No mapping for property 'expected'"): a
  rule that reads a required property the mapping leaves out. Four tests.
- An internal error when the rule is worked out: a class whose rule makes an object
  (`$this.make->in(^CurrentCarData(allowed=[…]).allowed)`), "MULTIPLICITY-STAMP INVARIANT VIOLATED", in a checked fetch of
  that class itself. Step 8's (`^Class`). As a source its rule is not worked out, and legend-engine's test of it passes.
- A graph fetch of a table's class that asks the object of its JSON column (`s::Row{doc{id,first}}`) is refused ("'doc' used as
  a whole value is read through a Binding"); a checked fetch's source writes such an object, as the graph of the document's
  object, so the way is there.

**Dates.** Asked again the same day:

- A step at a date of the row, behind another step, shown as rows (`$x.next.prices($x.day).amount`), and one step at a date
  worked out of the row (`$x.prices($x.day->adjust(…)).amount`): refused by name; `main` reads every version, or fails
  inside. The step should join where the object and the row are both at hand. For the second,
  `TemporalFrame.outerColumnDate` with a left row and a chain of one is the start.
- A dated step from every version of an object, as a column (`$x.wsAllVersions.zs.zz`): refused, over the class of the tables too; a graph
  fetch answers it, at the owner's date.
- A dated property read where no date is in force, because its owner's class keeps none (`$x.undated.ws`): refused over tables, as
  legend-engine asks for a date; every version through a mapping, as on `main`.
- A class with one kind of date (business) made of one with the other (processing): refused where the date asked for would have to be the
  source's; a date the query states itself (`$x.ws(%2020-06-01)`) reads the source's versions by it, as on `main`.
- `S.all()->map(x|$x.prices($x.day))`; a further step at the object's own date, under a root with no dates
  (`$s.vs(%2021-06-01).now` of f above; legend-engine answers it); a dated list behind the row's own filtered object:
  refused.

**Over a JSON document.** Found with step 2's JSON part, each asked on 2026-12-27; `main` refuses them or answers the same, unless
it says otherwise. `x` is an order with lists of objects (`firms`, each with a `name`, `tags` and `staff`) and of values (`nums`, `tags`).

- **A dated class made of one that keeps no dates.** Pure gives the object at any date, and so does legend-engine from JSON; from
  tables legend-engine gives nothing, held by its test `nonMilestonedSourceToMilestonedTargetProperty::testWithHardcodedDate`,
  which lite passes. Which of the two lite answers from tables is the user's to say, and JSON goes with it. Over JSON a plain
  fetch answers today; a column, a question of the object and a fetch at a second date are refused, the last in words that mislead
  ("0 mappings binding class"). With it go the last lines of the old composition that step 2 left (two `NotHere` of `SourceQueries`).
- Wrong as over tables, with no error, and one fix for both: `tail()` and `init()` of a path the query writes give nothing
  (`$x.firms.name->tail()`), `concatenate('z')` a `z` for each row, `distinct()` a list of one for each;
  `$x.firms.tags->map(t|$t + '!')->joinStrings(',')` counts what isn't there (`p!,!`); a filter by a list,
  `$x.firms.name == 'F'`, gives an order once for each match; `toOne()` after a filter, and of a list of the document's own
  class, gives no value for none and a row each for several, where Pure raises. The first four are right where a mapping's line
  writes them over the list itself; `distinct()` after a `filter` or a `map` in a line is the next entry's.
- **Wrong on DuckDB, where `main` refuses the line** (found 2026-12-30 by the reviews of the JSON column work, pull request 760;
  the first fixes after the landings). Equal keys of a sorted list lose the list's order: `$src.orders->sortBy(o|$o.qty).item` over
  cup 1, ink 5, art 5 gives cup, art, ink, where Pure's sort keeps equal elements in place (legend-pure's `Sort.java`,
  `toSortedList`) and SQLite gives cup, ink, art; the sort of a list's rows needs each element's place as its last key. And
  `distinct()` after a `filter` or a `map` (`$src.orders->filter(o|$o.qty>0).item->distinct()`) is fetched in an order that
  changes from run to run, the rows being put together again with nothing that says their order; in a column it does nothing.
- Null where Pure says 0: a query's `sum()` of one value that is not there, and a `groupBy`'s over an object with none.
  `distinct()` of such a value is a list of one null.
- Null where legend-engine raises, as on `main`: a required plain value that a record does not give, and `toOne()` of a value behind an
  object (`$src.main.name->toOne()`), unless `toOne()` holds an object on the way too. A `null` in a list of objects
  is an object with nothing in it, as legend-engine has it, so what is read of it is null too; a line that
  reads it through the list (`$src.firms.name`) raises.
- `[null]` written for one object is read in two ways (the fourth review of pull request 727, its second look, 2026-12-30). For
  one value behind up to three objects, and for a list, it is no object, as `[]` is: null below an optional one, an error for a
  required one, as on `main`. A single value behind four or more objects is read by rows, where it is still an object with
  nothing in it: `$src.n.m.n.m.k` over `{"n":[null]}` raises where `main` gives null. Which reading is right is not settled
  (legend-engine was not asked); the rows of a record's single object are made in `JsonSourceFrame`.
- Wrong, and on `main`: a plain value that a record writes as a list. `"name":["Ann"]` is read as the text `["Ann"]` and `[]` as the
  text `[]`, where legend-engine gives `Ann` and nothing, and an error for two. An object written so is read right.
- Wrong as over tables, and on `main`: whole objects, with no tree, of a merged class that has a list of values, sorted or cut: an
  object once for each value.
- An internal or a raw error: `count()` of a list; a class's `groupBy` over a record's own list of values; a `null` inside a list
  of whole numbers; `$x.firms.name->reverse()`.
- Refused in unclear words: a property that leads to a class mapped by a union whose sets may both keep an object ("0 mappings binding
  class"). Over tables `size()`, `max()`, `isEmpty()` and `exists(…)` of one give a row for each of the two: wrong, and step 4's.
- Refused: the first object of a list (`$src.firms->first()`, `->at(0)`); `take`, `drop`, `slice` and a filter of a record's own list
  of values; a `map` over such a list and then `sum`, `joinStrings` or `and`; an association's end that a line reads through a
  list; a list read after a sort and a cut of a merged class (`main` answers that one, wrong in most of the cases asked); an
  object that is the record itself, kept where its set's `~filter` holds, as a child of another such object in one fetch.
- Refused, over tables too: a question of what the row's own object leads to, where that object's set may leave it out
  (`$x.dear.next->isEmpty()`; of the object itself it is answered); the names of an enumeration's values through a list, fetched over
  tables; a column of a line that computes (`k: $src.k + '?'`) through a list whose sets have a `~filter` in both of two mapped
  layers ("reached substitution unlifted"; the fetch and the count are right).
- More SQL than `main`'s: at each object on the way to what a line reads, the SQL asks whether the record holds the object or a list
  of one. That adds the same text for each object, whatever lies behind them: on DuckDB a list behind ten takes about 5,700
  characters where `main` takes 2,100, and a value 8,100 where it takes 440. Each object's question is a function over a list of at
  most one, and they are a chain, none written inside another: DuckDB pays double for each function inside another (written so, a
  list behind 14 objects took 1.8 s and one behind 16 ran out of memory; as a chain, 40 take 12 ms). SQLite answers behind 12 as
  `main` does, and a value behind 12 that `toOne()` holds, which `main` refuses on every database.
- A JSON column under a mapping in Pure (step 2c), refused with a message that says the wrong thing: a column that is itself a list
  (`docs: Binding … : D.DOCS`, read as `$src.docs.first`) and a document class that has lists only are refused as "its line passes on
  a property that its source's own mapping leaves out", though the mapping has the property. Also refused there, by their own names: the
  lists of a document that its Binding line reads through a join, and of a table with no primary key (their single values answer).
- The first of a list of a source's objects, in a line (`$src.orders->filter(o|…)->first()`): a value that each object has is answered
  (2026-12-29), and a fetch of the object. A `toOne()` around the first changes nothing of it (2026-12-30). Refused in a column or a
  filter, the reader of rows having no cut over a list that a row leads to: a `map` or a `filter` of the first, a property an object
  may lack, an object the first holds, and `at(n)`.
  Over tables the first is any one, their rows having no order. In a query's own code over tables, `first()` of such a list is still
  passed over (difference 46, the parity program's). Two of the refused shapes had an answer before the fix (the review of pull
  request 760, 2026-12-30): a fetch of `$src.orders->first()->filter(o|…).item` as a list, which was right, and a property the
  first may lack (`…->first().note`), right only where one object passes the filter (two gave the source's object twice). Both are
  refused by name until step 2d's "one item by its place" reads the first object as a row (the user, 2026-12-30: "sure backslash
  rule and first fine"). The review of that pull request's whole diff found two more that `main` answered where one object passes
  the filter, and that were refused though the user was told of neither. A `toOne()` around the first
  (`…->first()->toOne().item`) answers again: `main`'s answer where one passes, one answer where two pass. A value of an object
  that the first holds (`…->first().prod.col`) stays refused by name, a third shape that had an answer. Read on, it was an aggregate
  of its own over a join of its own, and over tables, whose rows have no first, it came from another order than the first's own
  item did (pen of red and pad of blu gave `pen-blu`: the second look). `main` gives the source's object once for each order that
  passes, right only where one does. A fourth is a `map` of the first
  (`…->filter(o|$o.item=='pen')->first()->toOne()->map(o|$o.item)`: the third look), which `main` answers over tables the same
  way and which is refused by name; written `…->first()->toOne().item` it answers. Both answer again when the first object is
  read as a row (step 2d, "one item by its place").
  A `toOne()` around the first of a list that holds none gives no value, as over tables on `main`; what Pure and legend-engine
  answer there is not measured.
- A line's list of a JSON column's document that a join leads to, of values or of objects, is refused by name however the line
  comes to it (2026-12-30, pull request 760's four reviews): by a path (`$src.boss.doc.tags`, `$src.subs.doc.orders.item`), by a
  function of the document (`$src.boss.doc->map(d|$d.orders.item)`, `…->filter(d|…).tags`) or inside one
  (`…->filter(d|$d.tags->first() == 'q')`). The line's evaluator asks every read of a list where its objects come from, through a
  function's parameter, a filter and an `if` (`SourceQueries.notAListBehindAJoin`). A query's own column over a class mapped in Pure
  that comes to such a list through the class's join (`$x.boss.tags`) is refused by the same words. The query's own code over the
  table's class is asked the same of every read (the review of the whole diff: `$x.boss.doc->map(d|$d.orders.item)->joinStrings(',')`
  and `$x.subs.doc.orders->first().item` were out of the document's order on DuckDB and SQLite). There such a list is a column of
  its own, a row for each value, which has no order to lose (`$x.boss.doc.orders.item`, beside `$x.boss.doc.orders.qty` of the same
  objects); any other use of it (its strings joined, its first or last, a function of the document, a filter's `contains`) is
  refused by name. The document's own lists, and a single value through the join, answer. Measured before, on DuckDB: read as one held list, the list was fetched, its strings
  joined and its first and last taken out of the document's order; read as a row for each value, which put the fetch in order,
  `toOne()` gave the source's object once for each value, `at(0)` of an empty list no value and `distinct()` in a column nothing;
  reached by a `map` or a `filter` of the document it was out of order again; a list of objects was in order through a join to
  one row and out of order through a join to several. Two sites, one cause, nothing that says where a value stands: the lowering
  unnests a held list with no place (`Fold.lateralElem`, a project's column of several values), and the rows of a document's list
  are put together with no order where they start at a table's rows (`JsonSourceFrame.places` asks only rows that start at a
  document). To answer it: a list of a document carries each value's place to where its rows are put together, whatever they
  start at (`SqlSource.ListElements` has the place). `main` refuses every read of a JSON column under a mapping in Pure, and
  every read of a document's list by a query's own code, so nothing it answers is lost.
- Rows with no key of their own find their JSON column's document by the document's text (step 2d's second piece, 2026-12-30):
  the rows of a relation function that selects no key or repeats one, a function that names its columns anew, and a table that declares none. The answer is right; the
  SQL joins on the text of each document, once for each read of a list, where a key gives a join on the key. The lean way is a
  read beside the row in place of a join back to it, the same piece of work as the list of a joined document above. One
  condition, from the review of #765: the function's rows are read a second time for the documents, so a function that cuts
  rows in no total order (a `limit` after a sort with ties, or after none) may give other rows the second time, and a row
  whose document that read missed would have no lists. Not shown (DuckDB, 6,000 rows, both ways); the read beside the row ends it.
- A set's key asked by its class's name: `RelationalRootForm.primaryKeyColumns(classFqn, ...)` answers with the first key that
  any set of the class declares, then with the first table its rows start at, by the columns' names. The key a document is
  found by no longer asks it (#765, `ClassSources.ownKey`: a set's key is its own rows', followed through their steps). Its
  other callers still do: `ClassSources.identityOf`, which feeds the primary-key pseudo-bindings, a correlated subselect's
  keys, an object reference's, a graph's. A class with two sets, one with a declared key, or rows that a function renames,
  may be told apart there by a column that is not their key. Not shown wrong there; `ownKey`'s answer is theirs to take.
- A JSON document in a text column (`VARCHAR`) of a table that declares no primary key, where the set declares none
  either, is refused ("property 'tags' of embedded 'doc' … is not mapped"): rows with no key find their document by the
  document itself only where the column's type holds documents (`ClassSources.foundBy`). One such read answered on `main`
  and is refused since #765: where ANOTHER set of the class, over the same table, declared the key, `main` borrowed it
  (the review's third look, 2026-12-30; borrowing another set's key is what gave rows each other's lists). Declaring the
  key on the set itself or on the table answers it. The cure: `foundBy` finds a document held in a text column by that
  text.
- A value of the first of a filtered list of a JSON column, for a row with no match: legend-engine's test writes `null`
  (`testSemiStructuredArrayFilterFirst`: "Anthony,Firm X,null") where lite's text of the same answer writes nothing. The edge's to write.
- `at(n)` of a list of a document's values (`$x.doc.tags->at(0)`), answered since step 2d's first piece: past the end of a list that
  has values it raises Pure's error on every database; of an empty list, or with no document, DuckDB answers no value where Pure and
  SQLite raise. The check compares the place with the list's length, and DuckDB's length of no list is no value (`Scalars`, the rule of
  `at`). Out of the worked answers until it is settled, with step 2d's "one item by its place".
- One of legend-engine's JSON column tests, right in its rows and "wrong" in the list of its tests (`pure-rows.tsv`,
  `simple::testIfElseLogicOnEnumProperties`, and since step 2d's second piece its twin over a relation function, refused
  before): a result of one column whose row has no value is a blank line of the text, and the
  comparison of the text loses it. The edge's to write, with the line above on `null`.
- A value of a document behind two joins (`boss.boss.doc.first`, three of legend-engine's tests) is refused by the reader of tables,
  as a navigation of several steps to an embedded object; behind one join it is read (step 2d's page).
- A test's CSV: `\"` and `\\` in a quoted cell are read (the user, 2026-12-29: "okay"; register S191). A backslash
  before any other character, and one in a cell that is not quoted, is a character; legend-engine's loader gives the text to a
  CSV format with the backslash as its escape, and what that makes of those is not matched.
- The 15 `SJ_` stress services (a JSON column in a table's own mapping) stop at their data, and not at a backslash: `semi::SurfaceData`
  (`99-semi-services.pure`, written by `scripts/corpus/build.py`) puts a document in a quoted cell with its quotes bare. Legend-engine
  reads it, taking each quote as a switch (register S191, amended 2026-11-11); lite refuses it by name. Read from the pinned
  sources, 2026-12-29: a connection's test data goes through `meta::alloy::service::execution::setUpDataSQLs`
  (`datasourceSpecification.pure:128`), the reader that takes each quote as a switch, and not through `parseCSV`, which legend-engine's
  own Pure tests of a JSON column use (`setUpDataSQLsV2`). So no form of a quoted document is known that both read: a doubled quote
  stays two for legend-engine, and what it makes of a backslash is not read yet. Either lite's reader learns that rule for such a
  cell, which changes a row the user ruled, or the 15 stay refused at their data. Not asked of the user yet.
- **A document that does not fit its class's shape** (found 2026-12-29, on the user's questions about a list of one; the facts are
  in `MODEL-TO-MODEL-PLAN.md`, "A list of one, and a document that does not fit"). A list where the class has one object (`"firm": [{…}]`, of one or of two) reads as
  no object, with no error: by a table's column on the session branch (measured) and on `main` (measured for #727). One value
  where the class has a list (`"tags": "x"`, `"orders": {…}`) reads as a list of one, as legend-engine's reader has it. "Is the
  document there" counts a column that holds no object (a number, a list) as not there, by how it is written; not measured.
  Recommended to the user: reject once a document, by the database's strict conversion to a typed value, as the first piece of
  typed values. Theirs to rule.
- Fails inside over tables, on `main` too: a list read through two joins, fetched (`nicks: [db]@PX > [db]@XN | N.NICK`:
  "UnfoldableRef"); and, of the objects a query's step leads to (`Firm.all().staff->graphFetch(…)`), a list that its line puts
  through a function of two values (`concat(@PT | T.TAG, '!')`). A list read through one join is answered there.
- Over tables only, refused in a fetch and wrong in a column: a line's `reverse()`, `tail()`, `init()` and `concatenate('z')` of a
  list behind a step (`$src.firms.name->reverse()`). Over a JSON document they are right.

**Classes merged from two sets, and links.** Found with step 2's third piece, 2026-12-26, and `main`'s too:

- Wrong, with no error. A union one of whose sets maps a subclass leaves that set's objects out of `T.all()` (the subtypes
  step). A cross-store association between two classes in tables, its line written for one set of a union, gives the
  other set's objects the link too.
- Wrong, with no error. A list whose line names a union of sets, `uo[uu]: @SO`, put together with another one: where the two sets
  of `uu` and `o` give three objects, `$x.uo->concatenate($x.o).lost` gives one row (its `size()` says three). Over the class of the
  tables, and over one mapped in Pure from it.
- A raw error: a list of values read through a link, after a sort or a cut of a union all of whose sets are mapped in Pure
  ("IsolationWall"); a list of a query's own values asked `count()` after `distinct()` or `concatenate(…)`, and
  `T.all().opt->count()` where the only set has no line for `opt` ("UnfoldableRef").
- Refused by name: a list read as a value, or a step, after a cut of several lists, two that the query puts together or a
  union's (a question of the list is answered): `main` refuses the first, and leaves out what the objects of the sets mapped in
  Pure hold in a union with a set in tables. To answer it the lists are to be joined after the cut, or the objects numbered
  before; a link from one set to its class's default set and to a further one, or to several, that no union puts together, where
  `main` gives the default set's objects alone; a line that names a second union of a class, and a union of unions,
  where a set of it is mapped in Pure; a list a join gathers, of a union in tables, by a property-space link that only
  some of its sets have; `reverse()`, `toOneMany()`, `distinct()`, `tail()` and `exists(…)` of two lists the query puts
  together; a checked fetch of every version of a dated class whose rules read a dated property, which `main` answers
  wrong (every version's objects counted).
- Refused in unclear words: `$o.ts->forAll(…)`, `ts` leading to a merged class; an inheritance union over sets mapped in
  Pure ("has 0 mappings binding class").
- legend-engine matches two empty keys in a cross-store it reads in memory (null is null), lite none. It reads nothing by
  the direction an association's lines leave out; lite reads that direction from the other's line, as `main` does.

**Noted while working and not asked again since: ask each before touching it.**

- The date of an object of an all-versions step is taken as the query's. An embedded object read at another date in a filter,
  its own list read after it: an internal error. A class's `~filter` through a dated table, under an embedded step at another
  date.
- An association whose own side is read through a join: an internal error. A mapping's `~filter` through the same join as a
  property: a type error. An embedded object's own step (`P.all().firm.addr.sites.id`): refused. Two columns through one
  mapped step, one of them a count: an internal error.
- A Pure class mapping that `extends`; a line to a class whose only set has an id; a one-table hierarchy that maps and
  compares its key in both sets: refused.
- Cypher: an `OPTIONAL MATCH` gives a null row for a dangling link beside a real match; a `MATCH` counts a junction row that
  leads to nobody. `$y->first()` over a window ordered descending: 3 on DuckDB, 1 on SQLite. H2: a concatenate of a joined
  value repeats rows (its floor, #1344).
- A query's variable named `_o` could be taken for the planner's own (`Questions.each`).
- Refused: a function mapped over a kept object that itself maps over a filtered step; whether one object behind a kept one
  is there (`$x.next->isEmpty()` of it); the row's own object given through `toOne`, `first`, `distinct`, `[$x]` or an `if`
  before a list is read of it; an embedded object given to a union.
- An internal or a raw error: `$x.people->concatenate($x.others)->first().name` where a column's name has a dot in it; a
  cast, at a query's root, of an object that is not there; `median` on SQLite; on H2, grouping by whether a list is empty and
  then filtering on that; a mapping's line over a derived property, or a `map` of an optional object; a question about
  `$v.milestoning`; a value the database cannot compute for a row that a filter leaves out.
- `sort()->limit(n)->sum()` and `drop(n)` of no values give 0 where a plain sum gives null. An association asked about
  through another reads the table between them twice.
- SQL that is right but more than it needs to be: `7 IS NOT NULL` for a constant; `coalesce(x IN (…), FALSE)`; DuckDB lists
  for a `+` of texts that may be absent; `ORDER BY 1` for `sortBy(x|1)`.
- At a root, what a step after a sort or a cut leads to comes in no stated order.

- **Functions in a mapping's line, what the first batch of step 6 left** (found 2027-01-01; each is recorded in
  `use-cases/functions-in-a-line`):
  - **A reader of an `if`, or of a `defaultIfEmpty`, of a list that a filter keeps is asked of each joined row: wrong
    answers, on `main` too.** `$src.employees->filter(e|$e.firstName == 'John').lastName->defaultIfEmpty('Unknown')->first()`
    answers `J`, `U`, `U` where Pure answers Johnson, Unknown, Unknown, and an object for each John where a firm has two;
    with `at(0)` it is a database's own error (legend-engine's `testDefaultIfEmptyFunctionUsageInMapping`); and the same
    line written `if(L->isEmpty(), |'Unknown', |L)->first()` answers the same wrong way. The planner knows a reader over
    the steps of a list (`L->first()` is one question of the list, and right); an `if` or a `defaultIfEmpty` between the
    list and its reader is no step, so the list becomes joined rows and the reader a function of each. Written with the
    reader inside (`if(L->isEmpty(), |'Unknown', |L->first())`) it is right, which is the plan to give: a reader handed
    into the sides of an `if`, and `defaultIfEmpty(L, d)` read as the `if` it means. The planner's piece, in the part
    that writes a query over a mapping's source. Making `defaultIfEmpty` a list of one for each joined row turns the
    test green and is wrong for two Johns: tried and dropped.
  - `extractEnumValue(E, $src.s)`, the name a row's value: refused ("no scalar lowering registered"). A name written in the
    line answers, for the type-checker reads it. For a row's name the SQL has to hold the enumeration's names, which the
    typed tree does not hand to the lowering (an enumeration's type holds its name alone, and the lowering reads no model),
    and a name that is none of them has to raise as Pure does. Both are a contract to decide before it is built. Three of
    legend-engine's tests.
  - `isNoShorterThan`: refused by name, a function the platform does not declare. Two of legend-engine's tests.
  - **`defaultIfEmpty` where its list is a list: a database's own error, as on `main`. Built, and taken out after two
    reviews (2027-01-01).** `names: $src.tags->defaultIfEmpty('none')` writes the one default as one value beside the
    list, two kinds in one `CASE` (H2 and SQLite give a bare value for one value with a list as its default). The rule
    that made the side of one value a list of one has to know whether a value stamped one or more is carried as a list
    or as one value, and the typed tree does not say: a `defaultIfEmpty` of one value is one value under that stamp, and
    an `if`, a `cast`, a `toOneMany()`, a function's body pass it on. Each review found the mismatch in a new place (one
    inside another; then through an `if` or a `cast`), each time a regression: `main` answers those, as one `COALESCE`
    in another. So the rule is `main`'s again, and this waits for the lists' own piece, which says what carries a list.
    Every question of the two reviews is recorded (`DefNested`, `DefThrough`, `DefSecond` and the lines beside them), so that piece
    starts from them.
  - `$src.name->defaultIfEmpty('Unknown')->toOne()` answers, in a line and over tables (a database's own error on
    `main`): `toOne()` reads at most one value with its one default as that value (`CollectionLanes.oneOrItsDefault`,
    beside the `if` it already reads so). With a default that is itself such a call, or read by another function of a
    list (`size()`, `first()`, `at(0)`, `toOneMany()`), it is the database's error it was.
  - `E->enumValues()->map(d|$d.name)->joinStrings($src.name)`, the separator a row's value: DuckDB's own error (its
    `string_agg` takes a constant separator); H2 and SQLite answer. Refused by name on `main`.
  - `at(k)` of a list that is NULL in the database answers no value where Pure raises: a list that a subquery collects
    is NULL where it has no row (`$src.employees->filter(e|$e.firstName == 'X').lastName->at(0)` of a firm with no such
    employee). `size()` counts such a list as a list of nothing and `at()` does not. Counting it so in `at()` grows two
    families of the SQL size pins (`at`, and a sort over a Variant's list: 13 characters a call), measured 2027-01-01:
    the user's word. The root is the collected list being NULL and not a list of nothing, which is the lists' own piece.

**The tests.** The 5,713 copied stress services (a Pure mapping put in front of each) and the 5,100 random questions are not
in the repository. They found most of this page, and are worth keeping as tests.
`MODEL-TO-MODEL-WORKING.md` says how to make the first again and where the second are kept.

**Five pricing tests that SQLite may run now.** `core/src/test/resources/lanes/sqlite.txt` marks them "not run", because SQLite copied a
shared step into each of its readers. #727 writes such a step `AS MATERIALIZED`; nobody has run them since.

## 3. Computed properties of an object that is not there

`$p.boss.fullName`, where there is no boss. Pure's own rule: the dot over anything but exactly one object is a `map`, so
nobody gives nothing. The user, 2026-12-25: "Yes pure's answers"; delivered for `->map(…)`, not yet for the dot.

- The type-checker's change is small (`Typer.derived`). What it needs is **one** normal form for "a map over one optional
  object", made before any question is taken: a path where the body only walks on, a guarded value where it computes. A
  first attempt gave four later places a special case each, and was taken out.
- It makes four more of legend-engine's tests fail (all read a computed property of somebody who is not there), and the SQL
  of ten groups longer. Both need the user's yes, with the design.

## 4. Pure's richer model to model

The user, 2026-12-24: "we should look at what pure does for model to model bc I think it let's users do richer things
than engine and we actually want to bring those features into lite".

What Pure's mapping language has and legend-engine keeps only in part. A trial of it on `claude/parity-corpus-growth`
(`0fd6dc352a`, `climb/pure-extras-findings.md` there): each fits the same rewrite, and none needs a second mechanism.

| | Of legend-engine's own tests, right in the trial | Not solved |
|---|---|---|
| A merge of sources | 4 of 4 | (what several matches give is ruled: 2026-12-25) |
| One source object making many (`p*`) | 14 of 29 | two lists at once; a list written out; over tables |
| Several lines for one property | 5 of 7 | as a column; for a property of one object |
| Subtypes (`instanceOf`, a cast, `match`) | 12 | `typeName()`; a `match` that gives a list |
| JSON held in a table's column | 41 of 156 (32 before) | a table with no single key; a column reached through a join; `extractFromSemiStructured` |

Steps 2, 4 and 5 take what legend-engine has of these. What only Pure has comes after them: the same over tables, an object
property with no line, which Pure's own `T.all()` takes from its source as it does a plain value (legend-engine writes
`null`, or refuses), and whatever else legend-pure's own reference and executor (`core/store/m2m/inMemory.pure`) allow, still
to be read through for it.

### What is left of an object made in a line (step 8)

Each is refused by name, and recorded so (`worked-answers/mapped-made`). Each is tried before it is built; one that
needs something new goes back to the user (the design, `docs/designs/2026-12-30-an-object-made-in-a-line.md`).

- **An object made only for some rows of a table, fetched:** `o: if($src.age->isEmpty(), |[], |^O(n = $src.first))`. From
  JSON it answers, and as columns from both. Over tables the fetch's node is the row's own object kept where a
  condition holds, which a fetch does not write yet (`GraphValues.inPlace`).
- **A list of made objects written out, fetched:** `l: [^O(n = $src.first), ^O(n = $src.last)]`. Read as columns it
  answers one row with the list in a cell (`[1, [Ann, Lee]]`), on `main` too, where a list of a class's objects gives a
  row for each: to be looked at with it.
- **One for each of a list, from values of the list's owner too, fetched:** `l: $src.orders->map(x|^O(n = $src.first +
  ':' + $x.item))`. As columns it answers. A list's node reads the list's objects alone.
- **One for each of a list of values that are no objects, fetched:** `l: $src.orders.item->map(i|^O(n = $i))`. As
  columns it answers a row for each. A fetch writes a list of such values as they are, so a graph of objects made of
  them has no rows to be read off yet.
- **A made object handed to a set that has a `~filter`:** refused, fetched and as columns (as columns with a message
  that does not name it: "auto-map mapper body node TypedNewInstance is not inlinable yet").
- **A fixed value of each object of a sorted list, as a column:** `l: $src.orders->sortBy(z|$z.item)->map(x|^O(n =
  'fixed', q = $x.qty))` read as `$t.l.n`; so too a source's own sorted list handed to a set whose line is fixed
  (`v: 'set'`). Fetched it answers. As a column it gave the value once a row, however many objects the list held, on
  `main` too; now it is refused by name (`Substitution.appliedWhereItHoldsAValue`: a value that reads nothing of a
  class's objects, where there may be none or several). The same list unsorted answers: a row an object.
- **A list's aggregate as a key a query groups by, from JSON on DuckDB:**
  `S.all()->groupBy([t|$t.orders->map(x|$t.id)->sum()], …)` over a JSON source. The key reads the source again, and
  each read of a JSON source is a parameter of its own, so DuckDB does not take the key written among the columns for
  the key it groups by ("column must appear in the GROUP BY clause"). SQLite answers it; over tables every database
  does. To answer, the key is a column of a select beneath the grouping one. (The question this stood under, about a
  list's values that read only the row the list is of, answers on every database since the lowering makes the value a
  column of the list's rows first: `OwnAggregates`.)
- **A list as a value of an object made for each item of a list:** a list of the list's owner (`l:
  $src.orders->map(x|^O(all = $src.orders.item))`), read as it is or through a filter, a function or the owner, or
  one written in place (`all = [$src.first, $x.item]`). Refused by name where the value is read
  (`SourceQueries.ofItsItem`), with every other list that is not the item's own; a question about the list inside
  the value (`$src.orders.qty->sum()`, `[$x.qty, $src.id]->sum()`) answers. On the item's rows the owner's list was
  read a row an item (row k above), and a written one came as one list in a cell, counted once an item. To answer,
  the value's list is joined to the item's rows as a list of its own. Objects made for each value of a list written
  in place (`[1, 2]->map(i|^O(m = $i))`) are worked out on the list where it is, as on `main`: a question about them
  is right, and read as a column they come as one list in a cell, as a list written in a column does on `main`.
- **A derived property that reads nothing of its object** (`kon() {'c'}: String[1]`), read through an object that
  may not be there: `$t.firm.kon` is `c` for a row with no firm, as a column and in a filter; fetched it is right. On
  `main` too. The step that puts a derived property's body in the call's place does not say where there is an object.
- **A list of objects reached through a function that reads nothing of its item:** `$t.orders->map(x|$t.firm)->map(
  f|'k')` gives one value a row, not one an order. On `main` too (`QuestionPlanner.at` follows the function to the
  firm and drops the step through the orders).
- **A list's filter that reads an object of the row which may not be there:** `$t.orders->exists(o|$t.firm->map(
  f|$o.item) == 'pen')`, with `firm` `[0..1]`. Refused: that the firm is there cannot be read from inside the list's
  filter yet. `main` answered it, keeping an order whose owner has no firm. With `firm` `[1]` it answers.
- **A list of the row read inside a question about another:** `$t.orders->map(o|$t.orders.item)->size()`, and the
  same with a sum, a joined text, a first; the list read may be the one asked about or another of the row's. A
  value a question reads of its row gets a place the row fills, and a list with rows of its own is filled a row
  each, so the question is answered once for each (`[1, 2] [1, 2]` for `[1, 4]`). Refused by name where the
  question is planned (`QuestionPlanner.answered`); on `main` the database refuses most and a few from JSON answer
  wrongly. A list the row holds itself (a JSON record's values, what a made object's value holds of its owner) is
  one value and answers; whether one is there (`->isEmpty()`, `->exists(…)`) answers, here and on `main`. The lists
  sheet judges every spelling against
  Pure (`AgainItems`, `AgainNums`, `AgainFiltered`, `AgainAfterFilter`). To answer a sum, a count, a greatest or a
  least, the question is asked of each item's values first (`l->map(o|v)->sum()` is `l->map(o|v->sum())->sum()`), as
  whether one is there already is (`Questions.asClassQuery`): a question inside a question's function answers today.
  For the rest (a joined text in its order, an average, a first) the read is planned inside the question's own
  query, a second list joined to the first there, and not as a value of the row.
  Two shapes beside it, found by the made objects' last review: one item of the row's list read inside a question's
  function (`$t.orders->map(o|$t.orders->first().item)->size()`, and the same with `filter(…)->toOne()`) is one
  value an item and is refused with the rest; and a list of the outermost row read two questions down
  (`$t.orders->map(o|$o.maker.made->map(z|$t.orders.qty)->sum())->sum()`) stops with an internal error, as on
  `main`. Neither answers on `main`.
- **A checked fetch of a made object:** its rules, with the rules' own piece.

### What is left of subtypes (step 5)

The step's own list is in the plan ("Step 5"). Found with its first piece:

- **A `"@type"` that is no text** (`"@type": 5`, an object): legend-engine fails inside its reader, as it does for
  `null`. Lite reads it as no `"@type"`, the declared class. The signed row (`json-record-type-null`) names `null`
  alone: **waits for the user's word** to cover these, or they are to be refused. Found by the first piece's review.
- **A source's keys, in a checked fetch of a record read as a subclass,** are written the record's own class's first
  and the subclass's after (`{"zip":"2","street":"High St"}`), where legend-engine writes them by name
  (`{"street":"High St","zip":"2"}`). The same object; a comparison of JSON does not see it.
- **An object that a subclass holds, read in a mapping's line** (`$src->cast(@Sub).lead.name`, or a `match` arm's
  `$s.lead.name`) fails, checked or not, as `property 'lead' of class 's::Sub' is not mapped in mapping …`: a JSON
  record gives a subclass's values and not yet its objects. It is lite's gap and reads as a fault of the mapping: to
  be read, or refused by name, with the piece that reads a subclass's objects and lists. Two of legend-engine's tests
  (one is `simpleSerializeOfOneObjectWithSubTypeWithNestedAssosiationChecked`, which also reads the object through an
  association).
- **A checked fetch of a record read as a class and as one under it** shows every value read, where legend-engine
  shows what was read as one of the two classes, the first by their names (register row
  `checked-source-of-nested-classes`: **waits for the user's word**).
- **Over tables a checked source shows the declared class's values,** as on `main`, and nothing of a subclass the
  mapping read the row as. What legend-engine shows there has to be asked before anything is built: the third
  review's run of it lacked the model chain connection such a mapping needs. What only a `match` arm or a cast
  reads of a row is not asked for there either, as on `main`.
- **A checked fetch of a JSON record read as two classes that one class is under both of** is refused by name: which
  of the two nodes such a record shows is not asked of legend-engine yet. No test of legend-engine's has it. Over
  tables the fetch answers as on `main`.
- **Four of legend-engine's checked tests cannot be judged** (`rootLevel::sourceRoot::*_Checked`, `*_checked`): their
  expected answer is not JSON (a comma or a quote missing in legend-engine's test). Lite answers their questions as
  legend-engine's own runner does (`model-to-model/step-5/answers-checked.txt`).
- **Legend-engine's test of a name alone**
  (`alloy::simple::simpleSerializeOfOneObjectWithSubTypeNameOnlyTypeReference`) is refused: `multiple class matches`
  for `_S_PersonB`. Its whole test model has two classes of that name under the record's class
  (`shared::src::_S_PersonB`, `alloy::simple::objects::src::_S_PersonB`), and legend-engine's harness hands
  legend-engine only the classes the mapping needs, where the name is one class's. Lite's corpus loads the whole
  model. On a whole project the two answer alike (`model-to-model/step-5/answers.txt`, `bothsimple`). To pass it the
  corpus would cut the model as that harness does.
- **The class asked of an object held in a property, or of one handed to a function:**
  `$src.lead->instanceOf(Sub)`, `f($src.lead)` whose body matches. Refused by name. A list kept by its class
  (`$src.staff->filter(x|$x->instanceOf(Sub))`) and one such object handed to the subclass's set answer.
- **A `match` over a list, and `typeName()`:** refused by name.
- **Where mappings follow each other,** a checked source shows what was read of a record's object as a class under
  its own at every layer that hands the object on as it is (`raw: $src.owns`). Still refused by name there, checked
  and not, as on `main`: the class asked of an object that an earlier mapping's line made (`^Sub(…)`), and a
  to-one object that an earlier mapping took out of a document in a column. A checked fetch through a list taken out
  of a column's document is refused whatever it reads (`a graph child whose objects its owner's own record holds`):
  that one is the JSON column piece's.
- **A property of one name in two classes under one class, with different classes behind it,** read of one object as
  both: what is read below it is kept under the property's name alone (`ConstraintReads`), so the second read is
  judged by the first's class. Nothing reaches it today, since an object that a subclass holds is not read; the
  piece that reads those has to keep the two apart.
- **H2:** a list of a record's objects kept by their class is the known limit of its JSON lists
  (`lanes/h2.txt`).

## 5. Typed objects in place of JSON text

The user, 2026-12-24: "we want to see if makes sense to return typed objects from the database like structs instead of
json strings from m2m and graph fetch - I'm not 100% sure it's possible or even the right thing to do".

**Possible, and right for correct answers and for readers that want values; not faster for JSON.** Measured on DuckDB
2.0.1, lite's own SQL, warm, in milliseconds:

| | JSON from the database (today) | objects, JSON written in Java | objects, values read |
|---|---|---|---|
| 1,000,000 flat objects | 293 to 298 | 260 to 265 | 101 to 106 |
| 200,000 people, a home and 5 addresses each | 350 to 356 | 395 to 402 | 280 to 326 |

- The plan says what the object looks like; the SQL builds it with the node `Class.all()` already uses
  (`SqlExpr.StructLit`); each format has one writer. Every JSON answer stays the same bytes: that is the test.
- It takes the spelling of JSON out of the SQL (`Fold.jsonDateWrap`, `SnapshotEnvelope.mergePatchObject`, the cast to text),
  and ends the reading again of a fetch's text at legend-engine's door (S465). A fetch asked for Arrow gets typed columns.
- To measure first: H2 and Postgres, which hold an object as their own JSON.
- Three pull requests: DuckDB and lite's JSON; the other databases; the options, the deletions and Arrow. A design page for
  the user's signature comes before the first.

## 6. Parked, on branches of their own

- #603, chains of joins between sets: green and reviewed, a draft. Six answers move, each `main`'s and legend-engine's.
- `claude/parity-union-direct-join` (`679460f73f`) and `claude/parity-gathered-lists`: no pull request.
- #604, the first whole draft of model to model: its parts are taken by the steps. Not to be merged.
- #495, #545, #586; and #486, #521, #565, #567, whose place JSON in a table's column takes: under a class mapped in Pure in
  step 2, under a table's mapping in a project of its own after the plan.
