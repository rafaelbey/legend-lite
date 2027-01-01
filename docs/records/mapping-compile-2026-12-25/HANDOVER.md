# Handover: the mapping compile (2026-12-27)

For a session that takes this work over with none of its conversation. The plan is `PLAN.md` beside this page and it
governs: this page adds only what the plan, the designs and the pull requests do not say. Delete it when part 2 has
landed and nothing here is news any more.

## The latest: a model join is to be written as any other Pure is (2026-12-28)

**Read this first; where it and the rest of the page differ, this is right.** Pull requests 740, 741, **742, the switch**
(items 2.2 to 2.7) and **743, model joins** (item 2.9) are on `main` (`8cea8549f7`).

**The user asked why a model join is any different** from a constraint, a derived property, a user's function or any other
Pure. In Pure it is not. A constraint is typed once, over its class, and the query side swaps each property for the
column its set maps it to (`Substitution`). Lite alone writes a model join in the form of a table join: a function over
two *rows*, its properties swapped for columns while the model compiles. That is why it was typed twice, and the columns
come from one set of each class, whichever set a query then joins.

**So `main` answers wrongly, and did before 743** (the models are in the kit, `mj/class-form`):

| The mapping | What `main` does |
|---|---|
| A class mapped as a union of tables whose key columns have different names, at either end | the key of every set but the first is `CAST(NULL AS ...)`: their rows never join, and nothing says so. Table joins are right |
| A class mapped twice, its root set second | refused: "relation has no column" |
| A class mapped by its root set and by a relation function | the join names a column its table does not have |

**The user said yes (2026-12-28)** to "rewrite model joins and cross-store associations together, and then fix the
relation function lines". Two pull requests, in that order; each merge needs a go of its own. The first is #746, branch
`claude/model-join-over-classes-17985006555743`, this page with it; the design's last amendment says what it changes.

| Step | State |
|---|---|
| A. Both kinds of association written over their two classes; the form over rows gone from them | built |
| B. The faults above held by tests that run on data, a union at either end and a cross-store line among them | written (`AssociationOverClassesTest`; `ClassWritesExecutionTest` for writes) |
| C. What a compile refuses, and the SQL, held against `main` on the kit's models; every difference explained | done: 1,838 models in three editions, 5,913 statements over 900 random mappings |
| D. An edit timed against `main`, JVM and Chromium, both modes: level or better | JVM: 7 to 16% faster on model joins, with 8 to 21% less memory. Chromium: 8 to 16% faster. Level elsewhere, in both. The tables are in the text of #746 |
| E. The lists that hold legend-engine's tests, brought up to date: eight that were refused pass, none is lost | done (`docs/gates/log/2026-12-29-eight-of-legend-engine-s-tests-pass-an-association-over-its-two-classes.md`) |
| F. #746: CI green, one review at tier 2, then the table of answers that move brought to the user, whose go the merge needs | done: `d4e17e3c`. The review found two mappings answered wrongly, both cross-store lines between unions; fixed, and held against `main` on 900 random mappings whose pairs are worked out apart in SQL: none is wrong, 227 are on `main` before it. What still needs a condition for each pair of sets is refused by name (`docs/PARKED_WORK_LEDGER.md`, PARK-1) |
| G. The second pull request: a relation function's line checked where it is typed (item 2.10) | done: `4a19f497`. The set's function says what it found of its lines (`compiler/spec/RelationLines`), and the check asks it; pull request 748 |

**What A is, in the code:**

1. `normalizer/AssociationConditions` writes both kinds: the function is the condition over its two parameters. Its load
   half finds the sets the lines go between, pairs a model join's parameters with the ends, and holds a cross-store
   association's lines to one condition. A property of a set's own (`+key`) is read with the type it declares.
2. `compiler/spec/ModelJoinChecks` takes the function's typing, and types the condition again only for a pair of sets of
   another class, or whose own properties the condition reads differ in type.
3. `resolver/AssociationJoins` puts each set's columns in (`propertyCondToColumns`), and joins what a condition reads
   through another association (`joinOfRows`, `OwnerHops`). A value that the owner's set takes from a table it joins is
   read under that table's prefix, and the reads of a condition ask for the table wherever an end is read
   (`Pipelines.tablePrefix`, `readsOfConditions`). A condition that reads its own association is refused by name
   (`refuseCircular`).
4. A union some of whose sets alone have a line carries a column of its own, `__lines_<end>`, true in their rows
   (`StackBuilder`, `ClassSources.linedArms`); the condition asks for it. Two unions whose lines link some pairs of their
   sets and not others are refused by name (`AssociationJoins.requireLinesAlike`).
5. A relation a query reads twice is written once (`SharedRelations`), and now with the columns read of it alone, also
   where an `EXISTS` is one of its readers or its rows are a union's (`SubselectPrune`).
6. Deleted: `XStorePureEnds`, `ModelJoinNesting`, `RelationReads`, `ResolvedEnd`, `ConditionReads`, and two natives.

**Every other Pure a mapping holds was looked at** (2026-12-28): model-to-model lines and filters are typed once, over the
source class, with the set's function; an aggregate view's specification once, over the class. A relation function is
typed once; a line of its set names a column, so typing it over the row is right, but `RelationFunctionChecks.property`
types it a second time for its multiplicity (item 2.10).

**What 743 did** (item 2.9).
The user wants every project on them: "We want everyone to move to model joins going forward", and then: "keep fixing it
correctly without the double pass". The two large models hold two between them, so stress models were made (the kit's
`joins`). Three faults, all fixed there:

1. The compile check looked through every set of the mapping for each join and each set of its first end, so its time grew
   with the square of the project. The sets are grouped by class, once a mapping (`M2mTypings.joinSets`).
2. The load looked through every set for each end of each join (`ResolvedEnd.of`). The grouping by class that held
   relational sets alone holds every kind now (`ResolvedMapping.setsWritten`), and answers both.
3. A join's condition was typed twice: over the two ends' rows, where the association's function is written, and over
   their classes, by `ModelJoinChecks`, once for each pair of sets. The function's typing answers the check now
   (`BodyBuilder.condition` leaves a `ConditionReads`). Typed over the classes as well is only a condition the rows cannot
   answer for: a comparison by order, or a call, over a column of another type or multiplicity than its property's; a
   property of a property; a lambda; an enumeration's value.

Its numbers are in its description.

**Next to it, found and not started:**

- `RelationFunctionChecks.property` types each line of a relation-function set apart from the set's own function, 6 to 7%
  of an edit at 600 such classes. The same way out: the function's typing answers it.
- A project on model joins still costs more than on table joins: in Chromium, at 600 classes and 1,200 joins, 227 ms an edit
  against 167 in lite's mode and 283 against 211 in legend-engine's. Nothing is done twice. The text is 16% longer, a
  condition is Pure that has to be typed over the two sets' rows and held against their classes, and the collector takes
  about 20 ms of the 60 more. In legend-engine's mode lite types nothing for a table join, as no upstream compiler does.
- Refused by name still, by `main` too: a condition that reads through a property whose class a table join leads to
  (`$staff.badge.code`); an `exists` or a count over a condition that reads on through another association on the far
  side, or that reads two joined tables on one side; an end to a union after such a property. An association that two
  included mappings each map is not refused by name: "resolver bug: association predicate ... has 2 overloads".
- At legend-engine's door a query whose lets read lets, each twice, is walked again at each read
  (`edition/OfTheDatabase.settle`): forty deep it never ends. `LetSharingTest` asks lite's own door alone.

### The switch, as it landed

| Commit | What it does |
|---|---|
| `b402992801`, `d688908ffb` | A function lite writes is written where it is compiled (`BodyWriter`); a set lite cannot write is declared, with the reason for a body |
| `6c82f1f458`, `daec9cffcd` | The operations answer typed code (`BodyBuilder`); the nodes in between and what typed them are gone |
| `cc5a6657a0` | A set that extends another takes its parent's typed parts where it makes the same steps |
| `6531a642e7` | A typed body is walked again only for a rule it holds a node of (`BodyNote`) |
| `e9d00e3c86` | A set that reads as its parent takes it whole (`SetWalk.Written`) |
| `683d7d17b8` and after | The tests compare typed code as text (`testing/TypedCode`); two faults they found, fixed: a view's mistake was said again at each set that reads it, and a set shared with its parent the identity of the call a route names a set by |

**One edit on the JVM, the branch at `558f6b84dc` against `main`** (6 launches each, by pairs; the table is in 742's
description): lite's mode, projects 152 to 137 ms, 9.9% less (0.8), trading 172 to 155 ms, 9.9% less (1.0);
legend-engine's mode, projects 1.3% less (0.6), trading 0.3% less (1.1), so level or a little faster.

**One edit in Chromium, at `a42586d321`** (12 launches of 12 pairs): lite's mode, projects 490 to 445 ms, 9.4% less (1.2),
trading 554 to 491 ms, 11.3% less (1.9); legend-engine's, 300 to 296 ms, 1.3% less (0.9), and 298 to 292 ms, 2.0% less
(1.6). 740 and 741 cost legend-engine's mode nothing: the unsettled cell (trading, JVM) is level; the
build loaded second in one JVM reads about 3% slow there.

**Checked.** Both large models and 3,614 random ones (96,456 answers): none is answered by one build and refused by the
other. The stress corpus: 4,304 generated mapping functions, each with the same typed code as `main`'s but 5 the printer
has no text for. `MappingNormalizerTest`'s 118 tests pass on `main`'s compiler with the texts they now hold. Every set of
the corpus is written after its parent as it is alone (`ExtendedSetCorpusTest`).

The head's queries: on both large models and the random ones, every answer to a query is what it was at `e9d00e3c86`, the
last step before the two fixes. The typed functions print differently by the identity a route's set call no longer has.

**CI's first run** (at `82e3385858`) was red in six jobs, and everything it showed is fixed in the commits after it: the
claims table, the reference lane's list (one association more, declared now), the gap test, the architecture guards, and
one call too many into the type-checker (`BodyBuilder` had two places that call `Typer.typeBody` where `main` has one: the
one-seam scoreboard may not rise). **Its second run** (at `558f6b84dc`) was
red in the two guard suites alone, for two guards that read the source's text, both fixed. The two suites print more than
CI shows: the kit's `s2/cifail.sh <commit>` names each failing test from the run's kept `test.xml`. **Its third run** (at
`a42586d321`) passed every test and wanted one dated note for a renamed test, which is written.

**The answers and tests that moved,** which the user was told of before the merge: `worked-answers/mapped-links.txt`, question W2/t, is
refused as before for the other of its two true reasons; the reference lane lists one association more; a class with an aggregate view lite cannot write answers but for the queries that
go to that view, where `main` refuses every query of it; the tests that read
written Pure read typed code; `PureWriter` and `ResolvedAgain` are deleted.

**Also:** a set or an association lite cannot write is now declared, so the metamodel's rows
list it, and a data product and column lineage count its table and database; where a line has two true reasons to be
refused, another may be named; a reason `main` said twice is said once; one program's internal error is a plain refusal.
The resolver's second run over written Pure (`ResolvedAgain`) has nothing left to run over: its two tests ask instead that
what lite writes compiles.

**To look at once more:** a built JSON array is a cast now, not a `TypedNewInstance` (`takenAsItIs`); the handling of an
expansion that fails as a whole (`ModelBuilder.expandAll`, `SpecCompiler.checkEveryBody`) was kept.

**Small speed-ups a profile shows, for part 3 and not for this pull request:** the model's names are indexed twice
(`NameResolver.knownFqns`, `SynthesizedNames.universe`: about 0.9% of an edit); three maps a set for its properties
where one would do; `Columns.named` compares a slot's name with up to 16 others; `Pipeline`'s 14 collections a set;
`DynaFn.of` by name each time; `NewChecker.made` walks the class's hierarchy for defaults at every construction. Writing
and typing the generated functions is now about 14% of a lite edit on projects and 18% on trading, before `e9d00e3c86`.

**Three more faults of `main`'s own, not fixed:** the key of a class's rows is the first one a set of the class declares,
not that of the set the rows are made from (`RelationalRootForm.primaryKeyColumns`); where a class's root cannot be written and the mapping has no other written
set of the class, a line's routes to an included mapping's sets are answered though they are not the root's; an
inheritance operation whose one mapped subclass maps a data type's property twice refuses every query of the class where
the property is required, and answers with the last line where it is optional.

**The tools** are on the branch `claude/compile-bench-kit-179807194316838` (never to merge), the newest in
`scratch-kit-2026-12-28`, whose `README.md` says what each does. Never re-run by hand a CI job in which a test failed.

## Read, in this order

1. `AGENTS.md`, whole. In a cloud session, `docs/CLOUD_SESSIONS.md` before the first build.
2. `PLAN.md`: its rules, part 2's table, "The numbers".
3. `docs/designs/2026-12-23-mapping-compile.md` (signed off, steps 1 and 2, with its amendment of 2026-12-27): part 2's.
   `docs/designs/2026-12-25-a-mapping-is-resolved-once-at-load.md` (signed off): part 1's end state, which part 2 is
   built on, and what it will not do.
4. The description of pull request 729, and its review's report.
5. The rest of this page.
6. The code, in `core/src/main/java/com/legend`: `normalizer/ResolvedMapping` and `ResolvedSet` (what the load found),
   `normalizer/SetWalk` (the one walk, deciding or building), `compiler/spec/BodyBuilder` (the operations it builds
   with; on item 2.1b's branch), `compiler/spec/SetTyper` and `NewChecker` (what types their nodes today),
   `compiler/spec/ExtendedSet` (what the switch deletes).

## What is wanted

Faster model edits in the browser's tab, at both doors, legend-engine's (`compilation/compile`) first; and a mapping
compile an expert would write: one pass, typed nodes, no written Pure, one piece of code a rule. The user asks for
every item of the plan, for the architecture as well as the speed. Settled, so not to be proposed again:

- No cache, memo, index or lookup table in place of the one walk. No second type-checker.
- "Edit less" (a delta compile) is not the answer to a compile that is slow.
- No side projects. An item is not swapped for an easier one.
- Before a step is built or merged, say whether a better design is known.
- Nothing is pushed to `main`; a pull request merges only when the merge flow's conditions hold.

## Where it stands

Counts: `PLAN.md`, its first section.

Part 1 is closed: pull requests 601 (`76640d2e`), 628 (`adbb5548`), 633 (`66ab6904`), 662 (`1dc56fe6`), 707 (`40efbc6d`)
and 710 (`aa582f1c`) are on `main`. What each is worth: `PLAN.md`, "The numbers".

**Where it stands, 2026-12-28, 13:20 UTC.** Part 2 is three steps, in this order:

1. **Item 2.1a, pull request 729:** a line lite does not support refuses its own property, not its class. **On `main`**
   (`6eeac914`, 2026-12-27, on the user's word: "Okay let's merge"). Beside it, **item 2.1c, pull request 736** (branch
   `claude/closed-rows-1798400826`): a table's row is not looked through again at every call over it. Built, everything
   both large models produce identical, 5.0% and 2.9% fewer calls in a check at lite's door, and level on the
   clock in all eight cases. **On `main`** (`cd99da79`).
2. **Item 2.1b, pull request 739:** every generated function written through `BodyBuilder`, output identical, level on the
   clock. **On `main`** (`1ccdba83`, on the user's word: "Okay merge and close").
3. **The switch**, items 2.2 to 2.7. Its first piece is pull request 741 (branch `claude/typed-as-written-1798414087`): the
   forms lite writes itself typed by rules of their own (item 2.2a; "The switch, a piece at a time", below), and a set
   that extends another taking its parent's lines as the parent's function holds them (the start of item 2.6). Output
   identical; one edit at lite's door in Chromium -9.0% (0.5) on projects and -7.3% (0.5) on trading. Its merge is on the
   user's word ("Great let's do it!"). Each piece is timed before the next is built.

Beside them, **item 3.2, pull request 740**: one string a name in the tokenizer. **On `main`** (`f04a4d50`). Output identical; -5.2% (0.7) and -3.4% (1.1) at lite's door, -1.1% (0.5) and -1.2% (0.5) at legend-engine's.

What is known of item 2.1b: held to 729's head by `compare.sh`'s programs, both large models are identical, all 12,663
lines, but for one claim made once instead of twice (`trustOne(trustOne(x))`, 24 functions of the trading model, no plan
different). Of 2,714 random models 12 differ, and only in which of two true reasons is named: a link of a `~groupBy` set
to a set that does not exist (a mistake the compile reports either way), and a line with two gaps at once (the view it
lands on, and `chr` in its join). Its description says all three.

**The programs of the session that wrote this** (paired random models, whole typed trees side by side, timings in random
order) are saved as they stood on branch `claude/compile-bench-kit-179807194316838`, folder `scratch-kit-2026-12-27`, with a
README; both large models are there too (`scratch/compile-bench-kit/models`). Never for merging.

**Still to be offered to the user:** `main`'s own faults, listed below under "Faults of `main`'s". Three look like
one-line fixes. They were told that a few return wrong rows, and that a pull request of their own is recommended; nothing
is made. Ruled with 729: a graph fetch over a `~groupBy` set follows the rule for `~distinct`
(`docs/register/grouped-set-graph-fetch.md`); the refusal for code of legend-engine's edition is built for neither yet.

**How each lands:** merge `main`, time it by itself (rule 4 of the plan), have its whole diff reviewed
(`tools/ci/AUDIT_BRIEF.md`, the report posted on the pull request), land it on a green CI. Push only when its CI is
idle. Watch `main` after each. The user's go covered part 1's; their word on the one-seam scoreboard (2026-12-26, "Yes on
scoreboard count") covered the count 601 raised and its three totals, nothing else on a strict ledger.

Where `native-claims.tsv` or `ratchets.tsv` conflicts in a merge, regenerate it: `bazel run //core:update_generated`,
`bazel run //parser-equivalence:update_ratchets`.

**What 601's five reviews taught.** A row that an expression a person wrote reads by another name has a name of its
own (`SetNode.Row.own`), which nothing the expression binds can take. A new place that gives such a row a name uses
it: a name fresh against what has been seen so far misses what is written into the expression later.

## What part 1 leaves to build on

The load step has the model. What writes a mapping's functions has not, and reads only what the load step found, held
by the thing that names it: `ArchitectureTest.theWritingOfAMappingLooksNothingUpByName` walks every call from the two
entries that write (`LegacyExpansion.expand` and `check`) and holds the lookups of the model it reaches at zero. Where
each thing the load found is:

- *A set*: `ResolvedSet`, its lines and the chains they join; its frame, `SetFrame`; its routes, `Routes`.
- *A join and what its condition reads*: `ModelBuilder.IndexedJoin`, once, where its database declares it. Where a hop
  whose join names a view lands, and on what condition: `Landing`, on the chain (`ResolvedSet.Chain`).
- *A table or a view by its columns*: `StoreRelation`. A view's rows: `LiftedViews.body`, lifted at load, a view it
  reads first. Whatever follows a view's columns into what they read steps through `ViewColumnPath`: a ring of views is
  the view's error, never a loop.
- *What a property holds, its class and its declared type*: `Declared`, `Held`.
- *An association mapping's lines and where they land*: `AssociationLines`, `ResolvedAssociation`.
- *The mappings a mapping includes*, as a tree with their substitutions: `MappingClosures`.

**Kept true throughout.** A set of an included mapping is resolved in the including mapping's record, never read from
its own mapping's (store substitutions change it, and a failing included mapping is walled without walling the one
that includes it). An inferred main table is never written into the set: code asks whether a main table is *written*
(`UnionSynthesis.tableKey`, `ownSharedKeys`, `recordKeyThreads`, `StoreSubstitutionRewrite`, `MappingPrePass`,
`MappingReferences`, `SetWalk.mainTableOf`). `ImplicitInheritance.apply` compares tables before store substitution. A
failure met at load that only the writing raised is kept as data (`Found`) and raised where it is read.

What the four entries that type legend-engine's rules of a mapping ask (`M2mTypings`, `BoundDocument`: 33 calls)
writes no function. It is read at legend-engine's door alone, once a mapping, and is not in the guard's count.

**The next work is part 2** (below). By samples of part 1's code on the JVM (60 checks at
lite's door), what it replaces is 26% of a check of the projects model and 30% of the trading model's: a mapping's functions
written, their rows, lines and constructions typed, a set compared with its parent. Only part of that goes, and how much is
not known until item 2.2 is measured. Legend-engine's door, which writes few of a mapping's functions, gains 0 to 3%.

## Part 2, as designed

The signed design's step 2 with its amendment of 2026-12-27 (`docs/designs/2026-12-23-mapping-compile.md`), which says what
and why. How, worked out on part 1's code:

**A function is written when it is compiled, in one walk, and typed as it is written.** Today a mapping's functions are all
written, as set nodes, when the first of them is needed; each is typed later from its nodes; and a set that extends another
is compared with its parent, node by node, to find what the two share.

1. *The operations.* One class in `compiler.spec`: the type-checker's rules on operands typed already, what `SetTyper`'s
   cases call now. A row's variable is made from the rows it is one of, so it has their type; a value is written over it; the
   two together are a function, closed against the type the call's parameter declares (`Overloads.closeLambda`), which must
   give the variable the same type. A call whose function is known names it; one that turns on its operands' types (`plus`)
   goes through the type-checker's rule.
2. *A generated function's body is what writes it*, given the operations. It holds what the load found and nothing else.
3. *The writing never looks inside what it is given back.* A guard holds it. The places that look today:
   `GroupBySynthesis` (its grouped columns, a grouped row's navigation renamed), `MappingNormalizer`'s `line`, `decode` and
   `declaredValue`, `RelOpTranslator.toOneAll`, `JoinChainEmission.filterThroughJoins`. Each has its fact at load: a column's
   name and whether it holds one value, a literal written on the relational operation, the row a table is read by.
4. *What lite cannot write.* A line's gap is its property's (`NewChecker.bind`), a gap of the rows the function's own: it is
   declared with the gap for a body (`MappingNormalizer.unwritten`, `FunctionDefinition.Synthesized.withWall`), as every
   set will be declared at load. Every set is bound then, so no mapping's table waits on the writing.
5. *A set that extends another* takes its parent's typed parts where its walk makes the same step: its hops while they are
   its parent's in the same order, by the join each takes; a line whose resolution is its parent's own, where their rows are
   of one type. Nothing is compared as written.
6. *A row's type is handed on as it is.* Sampled on 729's head (`d98bbd81`, lite's door, the JVM), a quarter of the typing of
   what mappings are written as goes there on the projects model (8.1 of 33.7 ms, a check being 241 on that machine), 2.5 of
   31.5 ms on trading: each step of a set closes a call over its row's type, and `InferenceKernel.resolve` then visits every
   column of the row again (298,000 visits a check of projects) to find that it names no type variable. Item 2.1c
   (pull request 736) ends it for every caller: a row's columns say, from when they are made, whether any of their types
   names a variable, and `resolve` hands back a row that names none. What is left of its kind: each join a set takes makes
   the row's type anew, every column copied and its names indexed (`resolveSchemaAlgebra`); rows given all their joins at
   once would make it once. *On the clock 2.1c gave nothing that could be measured,* where the profile had put 3% there: a
   share a profile samples is no gain, so time the switch's first piece before the rest is built.

**What item 2.1b built** (`compiler/spec/BodyBuilder.java`). One operation for each thing a function's body holds: rows (a
table, an extent, a filter, a join's slot, a class's slot by one join or by routes, a grouping, a projection, `distinct`,
`concatenate`, a map), values (a read, a literal, a call, a choice, a conversion, a line a person wrote with the rows its
names stand for), instances and a set's body. The operations hold the nodes; the writing hands on what they answer.

- *Rows first.* A function of a row is given as one (`row -> ...`) and asked once, over the rows as they are then. So a
  joined table's rows are written before the join's condition; where one line has two things lite lacks, the other may be
  the one named.
- *A row's readers.* `Pipeline.over(row)` is the reader of an expression over the pipeline's rows as they are at that
  moment (which table each slot reads, which tables are ambiguous); `RelOpTranslator` is that reader, with
  `with(table, from)` for a join's terminal.
- *What was looked at is said before.* A grouped set's link: its condition over the keys' names (`GroupBySynthesis.overKeys`),
  then checked (`requireKeys`). A column a set's body reads plainly: `BodyBuilder.set` tells it, from the value it holds.
  A Boolean's `'true'` and `'false'`: the relational operation's (`RelOpTranslator.truths`), needed only for a join's
  terminal that is no column, as any other goes through a declared cast. A cross-store association's lines: compared as
  what each variable is and what its properties are read as (`XStorePureEnds.Stated`, `Side`). A property one of whose
  lines lite cannot write: `Field.refused()`.
- *One claim, once.* An operand taken as one value was claimed so twice (`trustOne(trustOne(x))`); it is once.
- *A check of 729's that ran for nothing.* `SetWalk` asked of every line at load whether the writing leaves it out (`leftOut`),
  which only the writing reads. Asked there alone, 729's 0.15 to 0.30% more calls than `main` are 0.03 to 0.13%, by count.

**What the switch finds there.** Nine places write a function's body, each with a builder made for it: `MappingNormalizer`'s
`synthesizeClassMapping` (five kinds of set), its cross-store association and its model join, `XStorePureEnds`,
`AssociationSynthesis` (a table-backed one), `LiftedViews` (a view); two more write what the type-checker is given of a
property (`M2mTypings`). The builder's operations that look at a node's kind are private to it: a field held to its
property (`asDeclared`), a plain column (`columnOf`), a value taken as it is. `ArchitectureTest
.theWritingOfAMappingNeverLooksInsideWhatItWrote` holds the rest.

**The order that keeps each step provable.** Item 2.1b put the operations in with the nodes of today as what they answer.
That settled the order things are written in (the rows before the variable that is one of them, a pipeline complete before
a line reads it) while every generated function could still be compared as it is. The switch then changes what the operations
answer and when a function is written, and little of the code that calls them.

**The switch, a piece at a time.** A form lite writes itself has a type its parts make known: a filter's is its rows', a
link's is its rows with one column beside them. Before item 2.2a each went through the machinery a person's own call needs
(candidates by name, the arguments' shapes, a ranking, bindings, unification, a function type closed). Such a rule, as
`NavigateChecker.linked` or `JoinChecker.beside`, is what an operation of `BodyBuilder` does once it answers typed nodes; until
then `SetTyper` calls it, so it is compared, timed and landed by itself. A person's own call still goes the general way:
this is no second type-checker. Then a variant of `SetNode` that holds a typed node lets one operation at a time answer
typed, under one condition: a function is written when it is compiled, by the type-checker that types it. What the writing
records today must come from the load by then: the ledger's dropped lines (`SetWalk`), a union's members and keys
(`UnionSynthesis`), the sets that extend another (`ledger.built`), and the gaps (`ledger.withhold`).

**Where typing them goes** (one lite check of the projects and of the trading model, own time of each form, milliseconds on a
loaded machine, so read the shares): all 98 and 109. Projects: a link to another class 17.7 (13.7 microseconds each), a
grouping by computed keys 12.3, a table reference 12.0 (the first at each table makes the table's type), a column's read 8.2, an association's condition 7.6, an extent 6.8, a comparison 6.4, a filter 4.1. Trading: a filter 27.0
(14 microseconds each), a table reference 8.6, a column's read 8.6, a person's own code 7.4, a link by its routes 6.8, a
comparison 6.7. How many: 18,695 and 12,570 column reads, 4,460 and 2,746 comparisons, 3,206 and 1,485 table references,
1,252 and 140 links, 108 and 1,911 filters.

**What such a rule must keep.** The signature it replaces also refused things: a column held twice, an operand that is no
table. Pull request 741's first version lost both, each ending in an internal error instead of a compile error, and a set
that extends such a grouped set stopped answering. The two large models hold neither, so their output was identical; the
random models and the review found it. So, for each form: list what its signature refuses, keep one rule for each that both
ways use, and run the random models before the review.

**What the strict scoreboard counts.** `OneSeamScoreboardTest` counts every place that calls `Typer.synth`, `typeBody`,
`inEditionOf`, `inFunctionScope`, `typeLambda` or `asItsAuthors` as a call into a hook, and its pin rises only on the user's
word: a new rule reaches them through a place that calls them already.

**A set that extends another** (`ExtendedSet.Parts`). The parent's rows and lines are found by comparing the two records;
a line both write alike, for a property that is one and the same in both classes, is put in the child's construction as
the parent's holds it. What is left of item 2.6: the parts are still found by comparing, a value that is more than a column
is still walked twice for what must be the child's own (`refused`, `of`), and the lines are looked for again where the
child's record is made. A child whose record names its parent's lines, rather than repeating them, needs none of it.

**Memory.** Of what a lite check keeps alive the nodes `SetTyper` reads are 4.9% (projects) and 2.3% (trading), the typed tree 3.9%
and 3.0%: the switch gains by doing less, not by less garbage. The largest part was strings, three quarters of them copies
(`PLAN.md`, item 3.2). In Chromium the collector of young objects takes about a quarter of an edit.

**To watch.** Fresh names are numbered in the order things are typed. A construction and a call of a function of the model
have an identity of their own (`Evaluation`, `TypedUserCall.origin`), a set's own even where its parent's typed part is
taken. A property two lines write keeps the last, and a data type's is refused (`MappingNormalizer.putField`). An expression
a person wrote names a row by its own names: what each stands for is handed to the type-checker, which asks it for a
property (`SetNode.View` today).

**What item 2.1a taught.**

- *Where a refused property is read by its name, not by its binding, something else answers for it.* A refused link was read
  through an embedded block's link of the same name; a withheld set's class through another set, or another mapping of the
  runtime. `ClassSource.refuseUnreadable` asks the binding first. With a step for each link line there is nothing of the
  same name to find.
- *Ask of every kind of gap whether it decides the set's rows* before its refusal is narrowed to a property. Two did and
  were missed at first, an explosion and a join under a `~groupBy`; both gave wrong answers in silence. The corpus boards
  found one, the review the other.
- *Much is registered before it is known to be read* (what an `exists` needs, a nested scope, a union's lifted columns). A
  registration that meets a refusal returns; the read refuses.
- *In a union a refusal is narrowed to its property only where it is lite's gap* (`TypedRefusal.gap`). A mistake in a
  member's line, and a function nothing defines, refuse the union.
- *A chain's gap belongs to the hop it stops at* (`Pipeline.unreached`), not to the line that takes it: a filter that takes
  the same join gives the same reason.
- *A refused line leaves nothing in the rows that a later step cannot read past.* A block's link under a `~groupBy` stopped
  every query on the class, in internal words: on a grouped set only a value's joins go under the grouping
  (`SetWalk.passes`). `--random` over whole mappings found it, not the models made for this rule: ask it for messages `main`
  never gives.
- Refused more widely than need be, each with the right reason: every line that joins to a view one of whose columns lite
  does not support, and a set over such a view, whole; in a union, a property embedded with an Otherwise whose block holds
  such a line.

**Not chosen.** *The writing generic in what it builds, nodes or types*: two ways to build at once, one of them only to be
deleted. *A second walk that types nothing*, to find what lite cannot write before a function is compiled: item 2.1a makes
it needless. *Typing where the mapping is expanded*: a query would type every set of a mapping it reads one of.

## How a change is checked

`scripts/compare.sh [<commit>]` holds the working tree to a commit (`HEAD` unless one is given): both large models'
generated functions typed, every failure at every edition, and four probes of good and refused sets, one line each,
IDENTICAL or DIFFERS. It builds what it needs from the repository, the two models too: the projects' text
(`docs/records/pmcd-json-speed-2026-12-15/scripts/make-model.sh`) and `//scripts/corpus:trading_model`. About 100
seconds on four cores once Bazel has built the libraries. `compare.sh --time [<commit>]` times both, on the JVM. Any
difference is a defect or the user's decision. Neither large model has a set whose main table is inferred, an unread
line, a property routed under two owners or a splice that returns to itself: a change to such a rule needs its cases
added to the probes, refused ones included.

**`scripts/compare.sh --random <seed> <models> [<commit>]`** holds the working tree to a commit on random small models:
classes, associations, views, every kind of set, includes and operations over them, some with a mistake. Each model's
failures at every edition, what its mappings say, its functions typed and a few queries' SQL are compared. 1,500 models
take about two minutes. It found by itself both faults the second review of 633 found and the probes had missed (an included
inheritance set's members, a property an association's end hides), so run it before a push, on a seed not used before.
It finds only what its models hold. 710's third review found a filter whose condition takes a join of its own, which no
model had: they have such filters and views now, and 45 of 400 crashed before the fix. So give the models the shapes a
step touches before trusting them.

**`scripts/compare.sh --gaps <seed> <models> [<commit>]`** does the same with lines lite does not support in the models.
The rule such a line is held to (it refuses its own property, and nothing answers in its place) is
`RefusalInvariantTest`'s, over 13 kinds of set. What that test had not found, and pairs of random models did, one with
`chr` where the other had a supported text: a refused link read through another link of its name.

**What the stack is known to answer differently from `main`** (`compare.sh f546d6ed` on 662, 2026-12-26; anything
else is new):

- Trading model, typed: 22 generated functions. In 20 a Relation set's row is named `src` where it was `rf_row`; two
  are refused in fewer words. The same two are its two differing failures. Pull request 601 says so.
- Two broken shapes crash `main`'s check and are answered from pull request 628 on. A Relation set whose Inline line
  returns to itself overflowed the stack; it is a gap of lite's now, raised where the set's function is written. An
  enumeration mapping that does not exist, on a line read through a Binding, was an internal error; it is a model
  error now.
- A third crashed `main`'s build that goes past an element's failure, and is answered from 662 on: a mapping that
  includes one that maps an association the model lacks. The failure is the included mapping's alone.
- The projects model and the probe of relational sets: nothing.
- From 628 on, a table's direct filter that reads a view's column reads it through the joins the view takes, and only
  where the column is one row's own value. A view with a filter of its own, a column that aggregates at any depth, and
  a column of a grouped view that is none of its keys are refused by name at the query; `main` answers them from single
  rows. legend-engine's SQL for such a filter names a view nothing joins, so it has no answer to follow.

Then, before a push (`--jobs=3 --local_test_jobs=2` on four cores):

```
bazel test //core:core_tests_normalizer //core:core_tests_compiler //core:core_tests_architecture \
  //core:core_tests_model //core:core_tests_resolver //core:core_tests_root //core:core_tests_parser \
  //core:core_tests_integration //core:guardrails //core:guardrails_edge //compatibility/test-runner:guardrails
```

`//parser-equivalence:update_ratchets_test` as well where a test file was added or changed, and
`//core:update_generated_{0..5}_test` where a native or a generated file was.

Chromium: build `//wasm:planner_dir` (lite's door) and `//wasm:engine_planner_dir` (legend-engine's) at each commit,
keep the folders, and run `scripts/pair.sh` on the two: it says each difference with its error, about 1 in 100 at four
launches. A compile of a large model fills the browser's young heap about five times, so a launch in which the collector
always falls at the same points of a compile reads some hundredths too fast or too slow; the script moves them about.
The JVM: `scripts/OneCheck.java`, one build a process, six rounds and more. Two builds in one JVM disturb each other:
the one loaded first read 10 to 30 in 100 slower in half the runs, whichever it was.
Legend-engine's door is timed on the model as JSON (`scripts/EngineJson.java` writes it), lite's on its text. Nothing
else may run during a timing; `bazel shutdown` first.

**Under about 2% no timing tells two builds apart; a count does.** `scripts/Work.java` counts what one compile does, the
same on every run: the bytes it allocates, how often each of our methods is entered and each platform method called.
`Work compare` lists what a change added, method by method. It found both causes of item 1.17's slowdown (PLAN.md, "The
numbers") after the timings had only said that there was one.

**Guards this work has met,** each of which moves only with a dated note naming the task:
`ArchitectureTest.theExpansionRaisesNoModelError` (its list of methods that make a model error),
`ErrorShapeGuardrailTest.catchThatReturnsValueOnlyShrinks` (33 on `main` and 601, 34 on 628, 35 on 633, 36 on 662),
`FallbackLedgerTest.theEmptyAnswerFunnelIsPinned`, `CodeShapeGuardrailTest.mutableInstanceStateIsExplicit`,
`SystemArchitectureTest.theNormalizerBuildsNoPure` (zero, and stays zero).

## Tried, and not to be tried again

- **The spikes, pull requests 547 and 554.** Fast because they left things out, on the plainest sets. Read for ideas,
  never merged.
- **A resolved object for every line.** 2 ms slower in every pair. A line that carries no join and holds no line gets
  none, and a set that shares its parent's lines shares its parent's resolved ones.
- **Reading an included set from its own mapping's record.** Wrong, above.
- **A fallback lookup where a resolution is missing.** The design forbids it. A missing resolution is a bug, raised as
  one.

## Faults of `main`'s, found and left

The first four give wrong rows; the others refuse what could be answered, or refuse in words that say nothing.

- **Links of one name in two places of a set** (a class embedded in itself with a link of one name in both places; an
  Inline of a set whose link has the name of another link) share one step, so one is read through the other's join: a
  link's step is named and found by its property's name (`JoinChainEmission.navSlotFor`, `Pipeline.navSlotByProp`). The
  switch gives each line a step of its own.
- **A union's rows are multiplied by a join to many of a member's line the query does not read.** A set alone is not.
- A class's property joined twice to one set: `DIFFERENCES_FROM_LEGEND_ENGINE.md`, section 42.
- In a union, an Otherwise block's own lines are passed over for its join (seen in SQL, not looked into).
- Two sets of a hierarchy on one table, one extending the other, each with a link and a local property, reached by a link
  that names both: "resolver bug: the arms of the single-table hierarchy … differently". `StackBuilder.collapseOntoOneScan`
  compares the first arm's readings as they stand with the others' moved onto its row; moving the first's too ends it.
- An Otherwise block whose property is named as a column of the set's table, whatever the case (property `firm`, column
  `FIRM`), is refused "relation has no column 'firm'" and fails lite's check: the step is then `firm_nav`, and
  `SetWalk.read` looks for the block's by the property's name. In a union a block's link so named meets an
  "IsolationWall" (`StackBuilder.collectLeaves`).
- An Inline line that takes in an included mapping's set whose lines take joins no other line carries is refused
  "relation has no column 'y'". A `~groupBy` set's link on a key no line maps, "relation has no column 'firm'".
- A line of a class's own property that names a set nothing has is passed over, and the property refused as not mapped,
  without the reason; an association's property gets it.
- A query over model-to-model sets whose sources form a ring goes round until the stack runs out.
- A `~groupBy` set (not a view) with a line worked out from an aggregate, `plus(max(T.X), 1)` or
  `joinStrings(T.N, ',')`, is refused at the query with words that say nothing ("relation has no column 'i'");
  legend-engine answers it. A view's such column is answered since item 1.16 (`GroupBySynthesis.viewRows`), and a set's
  could be written the same way.
- A view's column whose worked-out type is another than the one lite infers for it, `divide(T.X, 2)` or
  `plus(average(T.X), 1)` over an INTEGER column, is refused where the view is read directly ("declares return type …
  but body returns …"): the inference of a view's signature (`ViewSignatures`, `RelationalTypeInference`).
- A property routed to one set alone of a class that several map, where that set is over a view and another set's table
  has a key the view does not show, is refused at the query with words that say nothing ("union key thread 'ID_1' reads
  column 'ID', which no arm's row carries", `StackBuilder.threadType`). A line to a set over its own class's table, by a
  join to a view of that table, is refused by name. legend-engine answers both.
- A property's line that names no set, beside one that does, where its class has no set of the default id: lite passes
  over the line and answers; legend-engine refuses the query ("Did not find setID t_C from properties r in any in scope
  mapping"). Two lines of one property to one set are the register's row `relational-property-mapped-twice`.
- Refused or wrong at the query, each with a rare shape: a model's ordinary function called in a relational line;
  `paginated(T.A, 1, 2)`; a condition's lambda parameter named as a table's alias in the SQL (`t0`); a user function
  in a condition over a set with an expression line, or taking a lambda; a filter over a view's column read through a
  join to that view, where the column joins further.
- The lineage of a query (`ScanRelations.flatten`, `viewExpansion`) and the test data generator
  (`TestDataPlanner.columns`, `view`) expand a whole view, its joins and all, and go round one that reaches itself until
  the stack runs out. Such a model fails its compile, so only a build that goes on past errors gets there.

## Not this work's

Of the front half's pull requests (another session's), 614 and 612 are on `main` (`PLAN.md`, "The numbers"); 615, timed
level, is closed on the user's word. 497 is held: the user declined to sign it. 540, 547 and 554 are closed at the end (item 4.6).

`//datacube:deephaven_test` holds gestures of a grid to 150 and 250 ms. It failed now and then, on `main` too, for a reason of
nobody's change: it shared its runner with six other tests. Since pull request 741 it runs alone, in the job of the other tests
that judge time on screen. A job with a failed test is never run again by hand (`tools/ci/rerun.py` runs again only what no
test failed in): read which check failed, and why.
