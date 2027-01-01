# Step 3: a checked fetch says where each object came from (built 2026-12-30)

`questions.py` writes the 26 questions, `answers.txt` holds what legend-engine 4.145.0 gave; core's worked answers
`mapped-checked` hold the same 26 with lite's answers, and 19 more that legend-engine was not asked (a rule's guard, a JSON
column's rules, sources over tables whose rules a fetch that works them out refuses, cannot read or would answer wrongly). **Agreed:** the user, 2026-12-27, to the 15 recorded answers over
tables that gain their `source`: "Agreed on step 3".

**The source's own rules are not read or worked out yet:** its `defects` are empty, where legend-engine lists the broken
rules of its class, and it holds nothing that only those rules read. The user, 2026-12-30, asked "Shall I finish #766's safe part and land it on `main` through its pull request,
accepting that a source object's own broken rules stay unreported, as today, until the rule fixes land?": "Yes".
Register: `checked-source-rules-not-worked-out`. Why: "The source's rules" below.

**Measured:** 75 of legend-engine's 231 (44 before, none lost); the line was 80. What is left: the last section.

## What legend-engine writes
`{"defects":[...],"source":{<the checked object it was made from>},"value":{...}}`, layer under layer, the innermost
`"source":{"number":<record's place, from 1>,"record":"<the record's own text>"}`.
- a source's `value` holds what the lines read of it, what the rules read of it, and what its own class's constraints read
- a source's `defects` are its own class's constraints (a mapped layer's too), with paths into its lists
- over tables: ASKED already (probe-bothchecked, legend-engine 4.145.0): `"source":{"defects":[],"value":{"k":1}}`, the source's
  checked object with no inner `source`, a table's row having no record. So ONE rule: every layer is written, the record only from JSON.
  A union of Pure sets: one tree for all its sets, a property only the other set reads is null there


## Is there another judge?
Pure itself: `graphFetchChecked` is legend-engine's own function (a NotImplementedFunction in core/pure/graphFetch/graphFetch.pure:32,38, run only by its plan), so legend-engine is the
only answer there is; `Checked<T>` (core/pure/dataQuality/dataQuality.pure:39) says what `source` is.

## What a source's `value` holds: read in legend-engine's code
graphExtension.pure:396-500 (`calculateSourceTree`), :772-797 (`enrichSourceTreeNode`), modelToModel.pure:295-312:
1. the target's tree first gets what the target's own rules read (only rules whose required properties are mapped);
2. for each property of that tree: every path its line reads of `$src`; a nested object's set puts its own paths at the end of the path that leads to it;
3. what the set's `~filter` reads, where the node is of the set's source class;
4. what the source class's own rules read (every level below too); the query's own filter adds nothing (its paths are the target's);
5. an explosion: the paths of every line of the set;
6. `sortTree()`: by the properties' names. A union: the first set's tree, the others' as subtype trees (asked: one tree, null for what a set does not read).
A property given the source's object as it is (no set): the target's tree below it.

## Asked: 26 basic checked fetches, 13 from JSON (J) and the same 13 over tables through a chain (T): `answers.txt`
- J and T answer alike in every one of the 13 but for the innermost `"source":{"number":n,"record":"..."}`, which only J has. So ONE rule for every kind of source.
- `narrow` {id}; `rule` (a target's rule reads v) {first,id}; `srcrule` {id,age} with the source's defect; `setfilter` {id,last}; `child` {id,orders:[{item}]};
  `childrule` defects `few@os[0]`, and in the source `less@orders[0]`; `path` {firm:{name},id}, `firm: null` where there is none; `nolinedown` as if the line were written;
  `computed` {first,id,last}: what the computed property reads, not itself; `itself` {first,id}; `layers`: the middle object with its own defects, then its own source.
- the names are in alphabetical order; what a rule adds comes after (`{"id":1,"age":30}`).
- legend-engine's own faults, not followed: `computedT` v is null over tables (a computed property read through a chain); `queryfilterT` {id} where `queryfilterJ` has {first,id}: from
  JSON the query's own filter adds what it reads, over a chain it does not. Lite has both as legend-engine has them: it makes every object of a record before it filters them,
  and filters a table's rows where they are.

## How it is built
- A node of a fetch's tree says where it is written: `TypedGraphTree.Place`, in the value, its defects only, or as the object's
  SOURCE (`TypedSerializeGraph.Child` carries it to the lowering). No new part of a fetch, and no special property names.
- `SourceTrees.serialize`: a checked fetch of objects that a set mapped in Pure makes gets one node more (`withSource`), an own
  object (`x|x`) over the set's source: what the tree's nodes and rules read of it (`read`), what the set's `~filter` reads,
  from records what the query's own filter reads (`filtered`), by their names (`asked`). `again` carries the node through the next mapping layer, written as a fetch that is not checked writes an object of
  its class, and the next source goes inside.
- A property of the source that a table's JSON column holds is written as the graph of the document's object (`ofAColumn`).
- `GraphEmission.itsSource`: the innermost source, read from its store, is written as a fetch that is not checked writes
  an object of its class; a JSON connection's record adds `number` and `record` (`JsonSourceFrame.ofItself`) as its
  own source.
- `Lowerer.sourceOf`: a SOURCE child is written with its own hoisted defects; `CheckedEnvelope.wrap` writes
  `{"defects","source","value"}`.
- **A source is no checked object.** It is written as a fetch that is not checked writes an object, in an envelope with
  empty `defects`; the code that reads and works out rules (`CheckedObject`, and what asks it) is `main`'s, unchanged, and
  never sees a source. So its `value` holds what the lines and the filters read and nothing else, and a rule of its
  class, or of a class below it, changes nothing in the SQL: `SourceIsNotCheckedTest` asks each kind of rule with and
  without (a value behind a join to many, a line or a function lite does not read, a rule that does not type, two
  layers, records). The rules of the fetched class itself are worked out as before.

## The source's rules: why they wait
Worked out, they made fetches that answer on `main` raise, by two faults that are `main`'s own. Two reviews of #766 found
it, and each fix inside this step was a patch. Read and not worked out, so that the source would hold what they read,
they still made a fetch that `main` answers fail: where a rule reads a property that the source's mapping leaves out
("property 'firm' of class 's::P' is not mapped"), or cannot be read at all. The third review found that. Reading a rule
is part of working it out, and both come together. Then the source was still built as a checked object, its rules
switched off where they are worked out; three other places still read them, so a rule over a value behind a join to
many gave an object once for each row, and a rule lite cannot read failed the fetch. The fourth review found that. Four
patches of one mistake: the source went through the rule code, with a switch. It does not go through it now ("How it
is built"), and the rules come back with the piece that works them out. Each fault is a piece of its own, in the plan's order:
1. `&&` and `||` read as a value (a column, a rule's verdict) work out both sides. The usual guarded rule,
   `$this.age->isNotEmpty() && ($this.age->toOne() > 18)`, raises over a record with no `age` (`mapped-checked`,
   `ownguardJ`, a rule of the fetched class: `main`'s answer); `($x.age != 0) && ((100 / $x.age) > 5)` as a column raises
   "Division by zero". Any query's, not model to model's.
2. A rule that raises fails the whole fetch. Legend-engine catches it and writes the defect "Unable to evaluate
   constraint [id]: " with the error's message (`legendJavaPlatformBinding/shared/constraints.pure:157-178`).
The source's rules are switched on after them, and then a rule that reads what the mapping leaves out is a defect as
legend-engine has it ("Unable to evaluate constraint"), never a failed fetch. Six of legend-engine's tests wait: the
last section.

## Where lite's text differs from the recorded answers
A source's `defects` are empty where legend-engine lists its class's broken rules (`srcrule`; `childrule`, the `less`
of the source's order; `layers`, the `short` of the layer between), and its `value` lacks what only its class's rules
read (`srcrule`: `{"id":1}` where legend-engine has `{"id":1,"age":30}`): above. Nothing else in what is said. In how it is
written: lite writes an object's plain values before its objects (`{"id":1,"firm":{…}}`
where legend-engine has `firm` first), as it does in any fetch, and legend-engine's tests compare JSON without regard to
the order of keys; the recorded `ruleDefinerPath` carries the recording's own package; the items of a table's list come in the
database's order. `computedT` is legend-engine's own fault (above), and lite's value there is what `main` gave before.

## Recorded answers that moved
19, each gaining its `source` and changing in nothing else: mapped-features (T and J: checked_fetch, checkedchild_fetch),
mapped-fetched (K l1-l5; O checked_with_no_rules, a_rule_below_an_object_of_the_row, a_rule_below_what_only_a_rule_reads;
P a_rule_at_its_object_s_date), mapped-links (EV checked_at_a_date), mapped-unions (U checked, U checked_own, R nav_checked),
json-column (checkedC g0, checkedchildC g0).

## What is left
- The source's own rules (above). 4 tests: `alloy::dataQuality::returnCheckResultWithDefectForConstraintViolationOnSource`,
  `alloy::dataQuality::fetchGraphIsExpandedToAccomodateImplicitConstraintPropertiesOnSource`,
  `alloy::chain::dataQuality::constraintFailureAtRootChain`, `alloy::chain::dataQuality::constraintFailureAtNestedPropertyChain`.
  With them: a rule that reads a property the source's mapping leaves out, or that lite cannot read, answers as
  legend-engine does and never fails the fetch (`mapped-checked`, `unmappedT`, `unreadruleT`, `untypedruleT`), and one
  that reads a value behind a join to many gives each object once (`manyruleT`). Two tests that pass now need more
  then: their source's rule calls `isDistinct` and `isEqual` by a tree (`alloy::constraints::testIsDistinctConstraint`,
  `testIsEqualConstraint`), which lite does not have (step 6's).
- An object of the source with nothing read of it (a rule reads `$this.employees->size()`, the tree asks nothing below):
  legend-engine writes it empty (`"employees":[]`), lite leaves it out. 2 tests.
- A source's rule that reads through a list of the record (`$this.employees.address.street`): refused when it is worked
  out; until then its test fails for the source's empty `defects`. 1 test.
- A source's rule that makes an object (`^CurrentCarData(…)`): an internal error when it is worked out, step 8's; until
  then its test fails for what the rule reads, which the source does not hold
  (`alloy::constraints::testSourceConstraintsWithNew`). 1 test.
- A rule that reads a required property the mapping leaves out: legend-engine reports the defect "Unable to evaluate
  constraint [0]: No mapping for property 'expected'", lite refuses the fetch. 4 tests.
- Refused, where `main` answers without a source: a source row with a JSON column whose document the source cannot
  write yet (a document of another row behind a join, of rows a relation function makes, a document's list handed on
  through a second mapping layer). Six of the 844 recorded graph fetches asked as checked ones; the other 838 answer as
  on `main`, 578 of them with their source. `FOLLOW-UPS.md`, "A checked fetch".
- A property a line reads at a date: left out of the source. `FOLLOW-UPS.md`, "A checked fetch".
- The checked fetches of the object itself (`view: $src`) with rules below: `FOLLOW-UPS.md`, "In a graph fetch".
- Not solved, stay out: a record that cannot be read (2), rules switched off by an option (2), a rule on a child through an
  association (2).

The tests, one by one: `../legend-engine-tests.tsv`.
