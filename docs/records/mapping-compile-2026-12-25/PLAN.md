# The mapping compile: the plan of record, item by item (2026-12-25)

The user, 2026-12-25: "Can we please write this down as a formal plan we can track so we do each one and not
forget/skip/get off track", and "I would like to make sure we do all of these not just for speed but for
architecture - so I don't want to skip any of them".

This page is that plan. The design it executes is `docs/designs/2026-12-23-mapping-compile.md` (signed off, steps 1
and 2), and for part 1's end state `docs/designs/2026-12-25-a-mapping-is-resolved-once-at-load.md` (signed off).
The places that need the user's word are marked **your word**.

## Where we are (2026-12-29)

**The switch is on `main`: pull request 742, `823b55c0`** (items 2.2 to 2.7), its story in `HANDOVER.md`, "The latest". One
lite edit takes 9.4% less time on projects and 11.3% less on trading in Chromium, 9.9% less on both on the JVM;
legend-engine's door is level or a little faster. Model joins came after it (item 2.9, pull request 743,
`8cea8549f7`), and item 2.11 wrote them, and cross-store associations, over their two classes as any other Pure is (pull
request 746, `d4e17e3c`): 8 to 16% faster in Chromium where there are model joins, and right where rows were lost.

**Counts: 38 done, 0 in progress, 0 not started, 5 parked** (and 4.6, which comes at the end).

**Part 1 is closed.** Its 17 items are done and on `main`: pull requests 601 (`76640d2e`), 628 (`adbb5548`), 633
(`66ab6904`), 662 (`1dc56fe6`), 707 (`40efbc6d`) and 710 (`aa582f1c`), each timed by itself: level or faster in every case
(below). Against the build before this work, legend-engine's door is 7 to 18% faster and lite's 40 to 58%: the first
table under "The numbers".

**Part 2 is closed;** what comes next is the user's to choose. It went as the design's amendment of 2026-12-27 orders it: items 2.1a and 2.1b are done, and so is 2.1c, a small one
found on the way. Of the switch (2.2 to 2.7 together), item 2.2a, its first piece, and the start of item 2.6 are pull request
741, and the rest pull request 742, both on `main`. Of 741, one edit at lite's door: -9.0% (0.5) on projects and -7.3% (0.5) on trading in Chromium, -5.1% (0.8) and -6.6%
(0.8) on the JVM. Beside it item 3.2 is done and on `main` (`f04a4d50`, pull request 740): -4.7% (1.2) and -1.8% (1.5) on the
JVM at lite's door, -1.4% (0.3) and level at legend-engine's, and in Chromium as its row says.

## How this plan is kept

1. Items are done top to bottom within a part. An item is skipped or moved only on the user's word, written into its
   row.
2. An item is **done** when all five hold: its old mechanism is deleted (named in the row); every generated function
   of the two large models types to the same result as before; the unit tests pass; its timing is in the numbers table
   and is no slower (rule 4); it is a pushed commit whose hash is in the row. It is **landed** when its pull request
   is merged.
3. No cache, memo or lookup table stands in for an item. No second type-checker.
4. **No item makes a compile slower** (the user, 2026-12-26: "we need to check timing performance to ensure lite
   getting better or at least not worse across jvm and wasm"). After each item, the check of both large models is
   timed against the commit before it, at lite's door and at legend-engine's door, on the JVM. At the end of each
   part, before it lands, the same is timed against `main` on the JVM and in Chromium, where the compiler runs as
   WebAssembly. Runs are paired and in both orders. A result slower than what it is paired with in both orders stops
   the work and goes to the user. Each timing is a row of the numbers table at the bottom.
   **Each pull request is timed by itself before its merge is asked for** (the user, 2026-12-26: "Do we need to look at
   628 and 633 from performance standpoint before we even think of merging?"): both models, both doors, both hosts, and
   the made-up model with many inheritance sets, each case level with what it lands on or faster.
5. Every report to the user leads with this page's counts: done, in progress, not started, waiting on the user.

Status words: **done** (hash), **in progress**, **not started**, **your word** (cannot start without it).

## Part 1. One walk of a mapping: the check at load and the build are the same code

Why, for architecture: the check at load was a hand-kept copy of the build that wrote nothing, and the build re-did the
copy's lookups behind 33 "the check ran first" guards. Two pieces of code had to agree on every rule. After this part
there is one piece of code a kind of set: it always decides, and builds where it is given something to build into.

Finish test for the part: `MappingReferences.missedByRecord` has no caller and is deleted; the code that writes a
mapping's functions calls no lookup of the model by name (a guard, at zero); and the check of a model is no slower
than `main`'s at either door, on the JVM and in Chromium.

| # | Item | Old mechanism that goes | Status |
|---|---|---|---|
| 1.1 | A relational set's join chains | the check's `chain`, `landing`; 1 guard | done `9d0a78ee` |
| 1.2 | Its structural pass and its routes | the check's structural walk; a second collection of routes; 3 guards | done `01676f38` |
| 1.3 | One driver for the set | `MappingReferences.RelationalWalk`; the build's `synthTableBackedParts` body | done `9ed50679` |
| 1.4 | Each line's value | the build's `translatePmToField`, `readField`, three embedded materializers, `terminal`; 6 guards | done `9ae2f9e4` |
| 1.5 | Its filter, its main table, a route's joins | second lookups of the filter and the main table; 7 guards | done `af4d5f0c` |
| 1.6 | Built from the set as written | the build's own notion of which properties are routed | done `e153e3c7` |
| 1.7 | Union members; model-to-model bindings; relation-function columns | the check's `union`, `m2m`, `relationColumns`; 6 guards | done `78c11757` |
| 1.8 | The walk's state is final; the guards' records follow the code | four mutable fields; a lazily filled field of the ledger | done `333e7384` |

Items 1.1 to 1.8 are pull request 628: one walk, run decide-only at load and decide-and-build on demand.

**From here part 1 follows `docs/designs/2026-12-25-a-mapping-is-resolved-once-at-load.md`** (the user, 2026-12-25:
"Yes write it and then let's do it"): load resolves every name once and keeps what it found; a mapping's functions are
written from that, by code that looks nothing up. It replaces what this table held as 1.8 to 1.14 (association
mappings, inheritance sets, the column check, a property found once, the whole-set rewrites, one walk at load, the
last guard): each of those is one of the rows below, and "one walk at load" needs no separate switch any more.

| # | Item | Old mechanism that goes | Status |
|---|---|---|---|
| 1.9 | The resolved set, riding the mapping's record; join hops resolved at load | the build's lookup of each hop's join; a second lookup of a direct filter; a scan of the mapping's sets for each Inline line | done `55727785` |
| 1.10 | **Stop or go:** both doors timed on the JVM. If legend-engine's door is slower beyond noise, stop and bring it to the user | | done: **go** (numbers below) |
| 1.11 | A line's property resolved once a set; a set that extends another shares its parent's | the lookups of one property by the walk's passes, `declaredValues`, `coerceColumnToDeclared`, `declaredAlike` | done `d93723d7`, `b4c44535`, `b0bcbc04`, `6a9da4db` |
| 1.12 | Filters, enumeration mappings, embedded blocks, Inline splices, the main table, routes, unread lines | the build's second run of each decision; the walk's collection of the routes at load and twice at build, `readLines`, the lookups in `classifyUnionRoutes`; the main table looked up again for a set that writes its parent's (`collectRoutedJoins` stays for the implied-inheritance step alone, item 1.15); 1 guard | done `a82a9070`, `165a2f66`, `33e61881` |
| 1.13 | Columns: the load step's column check is part of the one pass, errors in today's order; the build reads the column each line's resolution found | `checkColumns` and its helpers, a third pass over every line; the build's two lookups of a column by name, for every column line and every join terminal (`coerceColumnToDeclared`, `declaredAssertion`) | done `63fc983f`, `950cc6bb` |
| 1.14 | The load step's shape rules read the resolved properties | the lookups in `shapes`, `onceEach`, `structureOf`: an embedded block's class and each of its lines' properties by name, an AggregationAware view's lines, a second written line's property | done `f9c24cfe` |
| 1.15 | Association mappings, unions, inheritance sets, Pure sets, Relation sets, cross-store lines | the check's `checkAssociation`, `predicate`, `firstLine`, `inheritance`; the implied-inheritance step's own collection of routes (`collectRoutedJoins`, 1.9 to 2.4 ms of a compile at legend-engine's door); the nine places that work out another set's main table again (`inferMainTableQuiet`); the structure rules' second resolution of a filter's chain and of an association line's (`filterJoinFromItsTable`, `associationChainsFromTheirTables`, left by item 1.14); the last 9 guards; the map of every set a mapping sees, built four times a mapping, and each mapping's copy of the root sets of all it includes | done: seven steps, listed below the table |
| 1.16 | A set over a view: the resolution keeps the view, and the set over it is derived from the resolved one, nothing resolved again. Four wrong answers of `main`'s went with it: a view's column worked out from an aggregate, `joinStrings(T.X, ',')` in a view, a view that aggregates without a `~groupBy`, `count(distinct(...))` | `ViewRelation.throughFrame` and its helpers, the second resolution of such a set at build; the kind of a column read in a view, asked by name (`coerceColumnToDeclared`'s view case, left by item 1.13) | done `02487731`, `dca9f7e0` |
| 1.17 | The guard: the writing code calls no lookup of the model by name, zero (`missedByRecord` went with item 1.15's second step, its last caller gone) | the guard function itself; the build's question of a second line's property kind by name (`dataTypeMappedAgain`, from `putField`); the model handed to every method that writes, 70 calls of a lookup reached from the two entries in 38 methods, half of them whether a table is a view; the five or six walks of a join's condition for each hop of each line, and the two of the rule that a join names two tables at most; a view lifted where it is read; a routed property's first join written once more for nothing, over which a set was refused; a view's main table worked out from its columns for each join that meets the view; the row of a join an expression reads, found by how the chain is written; the search by its name for the set a distinct set splices | done `00daada0` to `24b197d3`: `ArchitectureTest.theWritingOfAMappingLooksNothingUpByName`, at zero |

**Item 1.15's steps**, in order (each a commit; an item is done when the last is):

| Step | What | State |
|---|---|---|
| 1 | An association mapping's association is found once, where the mapping's record is made (it was looked up by name in nine places: the implied-inheritance step, the check, the structure rules, the build six times) | done `8c246ab6` |
| 2 | What the check finds of an association mapping is kept on the record and read where its function is written: the line its predicate is made of, the two ends' tables, the join; for a cross-store one, which end each line maps. The build's last 9 guards and `missedByRecord` are deleted | done `bfcf0008` |
| 3 | A union's and an inheritance set's member sets, found at load and read by the build and by the routes' classifier (which found an inheritance set's members again for every routed property that goes to its class). Measured: 1.7 to 2.5 ms of a check of the trading model at lite's door went to finding members, 77 times; none on the projects model | done `0e867861` |
| 4 | A Pure set's and a Relation set's lines: what their class declares of each is found at load (the check runs the build's own walk in a deciding mode today, and the build runs it again) | done: Pure sets `ed4da934` (the two-mode walk `m2mBindings` deleted); Relation sets and bound documents `04f336e7` (the two-mode walk `relationCols` and the instance builder that read the model deleted; what a line reads through its JSON Binding is a shape found once, for a relational set's line too). Left for item 1.17's count: a Relation set another set's line references still finds that set's function where it is asked (`ResolvedRelation.rows`, two callers), and the record's typing programs look their lines up themselves (`M2mTypings`) |
| 5 | The structure rules read a filter's chain and an association line's from the resolved set (`filterJoinFromItsTable`, `associationChainsFromTheirTables`) | done: the filter's chain is found once, in the set's frame, and its rule reads it there (`db102d1c`). An association mapping's lines are one list on the mapping's record (`AssociationLines`), each with the sets it goes between and its joins, read by the injection into the source sets, the predicate, the withheld reason, a distinct set's keys and both rules, each of which went over the lines and looked their sets and joins up itself (`ada69792`) |
| 6 | A set's main table is found once (`inferMainTableQuiet`, eight call sites), and so is the set a line names | done: every set's frame is made before anything asks for a table (`db102d1c`, `69af868b`); the set each routed line goes to, with its table, is kept with the line (`8e827216`), and `inferMainTableQuiet` is deleted; a set is written over the table its frame found (`4026262b`); a cross-store's and a model join's ends are found at load (`c40ba4af`) |
| 7 | The implied-inheritance step reads what each set's class declares of its lines (`collectRoutedJoins`) | done `bbcd7312`: `collectRoutedJoins`, `recordOwner` and `embeddedOwner` deleted. The step and the one before it: 4.2 ms less of a compile on the projects model and 3.2 ms on the trading model, at legend-engine's door on the JVM, by a timer inside them |

**Why steps 5 and 6 are one piece of work (2026-12-26).** The structure rules are asked of a set the record refused
too, so what they read must be kept whether or not the set's rules hold. A set's frame (`SetFrame`) is that: its main
table, or why its columns name none, and the chain of a filter it reads through joins, found once for each relational
set of the mapping's view.

**What step 7 needs (2026-12-26, corrected the same day).** The implied sets decide which lines are read, and the sets
are resolved after them, so a set's resolution cannot feed the step. What can is the check of the lines' names, which
already finds each line's property and its class: it moves before the implied step, which then goes over the lines the
check kept as going to a named set. The first writing of this finding split the resolution of a set in two; that was
larger and gained nothing over this. What the implied step costs is measured under the numbers below.

**A finding for steps 6 and 7 (2026-12-25, corrected 2026-12-26).** Both are asked before a set is resolved: the
pre-pass gives a set its ancestor's lines by its main table, and adds the implied inheritance sets from the routes,
and only then does the record resolve the sets (over the expansion's view, which is made from the implied sets). So
these two steps need the pre-pass's rewrites (a parent's lines, an ancestor's lines, the implied sets) to be the
first part of the one pass over a set. That is the design's "one pass over each set", and it is the largest piece
of item 1.15. A probe of the main table's eight call sites (never committed): no set of either large model reaches
one without a written main table; in the unit tests three of them do, and one is asked of a set the record did not
resolve.

**A set of an included mapping is bound where the line that references it is resolved, in the referencing
mapping's record** (the correction). The first writing of this finding said an included set should be read from
its own mapping's record. It cannot be: an include's store substitutions change the set as the including mapping
sees it (`MappingClosures.walkSets`), and a tolerant build walls a failing included mapping without walling the
mapping that includes it. What a line of mapping M references of another set (a route's target and its main
table, a union's members, a cross-store association's ends) is resolved in M's own record, at that line. Step 3
already does it this way for an included inheritance set's members.

By a count of the source (2026-12-25, after step 2): the classes that write a mapping's functions hold 104
lookups of the model by name (`MappingNormalizer` 24, `JoinChainEmission` 24, `UnionSynthesis` 13, `M2mTypings`
13, `AssociationSynthesis` 9, `ViewRelation` 6, `RelationReads` 4, `BoundDocument` 4, `DeclaredCoercions` 3,
`ModelJoinNesting` 2, `SetWalk` 1, `M2mRouteGuards` 1). Items 1.15 to 1.17 take that to zero; item 1.17's guard
will count it by the compiled calls.

## Part 2. Typed nodes from the start (the signed design's step 2, and step 1's second half)

Why, for architecture: the design says the type-checker's operations take typed operands and the normalizer is one
caller of them. Today the normalizer builds a tree of set nodes and two more passes in the type-checker walk that tree.
After this part the walk of part 1 calls the type-checker's operations as it goes and there is no tree in between.

Finish test for the part: `SetNode`, `SetTyper` and `ExtendedSet` are deleted; the test-only Pure writer and its
comparison guard are deleted; the layer table's ModelNormalizer row says "typed set functions".

| # | Item | Old mechanism that goes | Share of a lite-door check today (JVM profile, trading / projects) | Status |
|---|---|---|---|---|
| 2.1 | Set nodes in place of written Pure | the Pure the normalizer wrote, its name resolution, its overload search | (in pull request 601's numbers) | **done** `76640d2e`, pull request 601 |
| 2.1a | A line lite does not support refuses its own property, not its class (the design's amendment of 2026-12-27: the one answer that changes) | a set left unbound for one of its lines; a property routed under two classes refusing the model | none | **done** `6eeac914`, pull request 729 |
| 2.1c | A row's columns say, when they are made, whether any of their types names a variable, and `resolve` hands back a row that names none. Found 2026-12-27 in a profile, in no plan before; the user: "Let's try to do it next" | the visit of every column at each call over the row | 1.0% / 3.4% | **done** `cd99da79`, pull request 736: timed level in all eight cases (2026-12-27; the clock shows nothing of the share sampled) |
| 2.1b | What writes a mapping goes through one set of building operations and looks inside nothing it built; every generated function stays the same | nodes made in place, in 16 files; the eight places that look inside one | none | **done** `1ccdba83`, pull request 739: timed level in all eight cases |
| 2.2a | A form lite writes itself is typed by a rule that states what its parts make known (a filter, an extent, a join, a link to another class, an association's condition, a comparison): what the switch's operations will do, put where those forms are typed today, so that it is timed alone and lands alone | the search for an overload, the solving of its variables and the closing of a function type, at each of those calls | within 2.2's share | **done**, pull request 741: 4.5% / 7.3% fewer calls and 7.4% / 13.2% fewer bytes in one check at lite's door (2.6's start counted in), -9.0% (0.5) / -7.3% (0.5) on the clock in Chromium |
| 2.2 | A set's rows built typed: table reference, join hop, filter | those cases of `SetTyper.direct` | 9.5% / 11.6% for all of `SetTyper.direct` on class sets | **done** `823b55c0`, pull request 742 |
| 2.3 | The construction and plain columns built typed; a field checked against its property where it is bound | `NewChecker.ofSet` as a separate pass | 5.9% / 4.8% | **done** `823b55c0`, pull request 742 |
| 2.4 | A line's expression built typed | the expression cases of `SetTyper` | within 2.2's share | **done** `823b55c0`, pull request 742 |
| 2.5 | Unions, associations, model-to-model sets built typed | `SetTyper.call` on the other functions | 2.7% / 3.2% | **done** `823b55c0`, pull request 742 |
| 2.6 | A set that extends another is built from its parent's typed set by construction | `ExtendedSet` (comparing two functions as written); the normalizer's `extended` and `declaredAlike` | 4.1% / 2.4%, and 3.2% / 0% in the build | **done** `823b55c0`, pull request 742 |
| 2.7 | Delete `SetNode`, `SetTyper`, the test-only Pure writer and the comparison guard | the tree in between | | **done** `823b55c0`, pull request 742 |
| 2.8 | The layer table's ModelNormalizer row, and this design's text, say what the code is | | | **done** (the user, 2026-12-29: "Make the wording change") |
| 2.9 | A model join is checked where it is typed. The user, 2026-12-28: "We want everyone to move to model joins going forward", "keep fixing it correctly without the double pass" | the search of every set for each join; the condition typed again over the classes, where the rows answer | none: the two large models hold two model joins between them | done, `8cea8549f7` |
| 2.10 | A relation-function set's line is checked where it is typed (found 2026-12-28) | `RelationFunctionChecks.property`'s typing of each line apart from the set's function | 6 to 7% at 600 such classes | **done** `4a19f497`, pull request 748: about 6% at 600 such classes, JVM and Chromium, level elsewhere |
| 2.11 | A model join and a cross-store line are written over their two classes, as any other Pure is (found 2026-12-28; HANDOVER.md, "The latest") | the condition over rows; the check's own typing; three wrong answers of `main`'s | 8 to 16% where there are model joins; right answers | **done** `d4e17e3c`, pull request 746 |

Items 2.2 to 2.7 are one switch, in one pull request: a relational expression is a line's, a filter's, a view's or an
association's alike, so what it is built as changes everywhere at once; and what a set shares with its parent is found by
comparing the nodes that go.

What is not known: how much of those shares goes. The design's spike measured typing at about a quarter of the cost
where sets were built directly; that was scratch code on the plainest sets.

## Part 3. The small fixes found on the way

Each is its own small pull request, measured alone, after parts 1 and 2 so it is not written twice.

| # | Item | Where it is | Status |
|---|---|---|---|
| 3.1 | A table is resolved once for a set's column check | branch `claude/bind-once-1798210000`, tested | parked (1.10 may absorb it) |
| 3.2 | One string a name in the tokenizer, as the reader of a model's JSON has it | `lexer/Names`, one table a source | **done**, pull request 740: one edit in Chromium -5.2% (0.7) on projects and -3.4% (1.1) on trading at lite's door, -1.1% (0.5) and -1.2% (0.5) at legend-engine's |
| 3.3 | Three name guards run only on calls a person wrote | same branch, not tested | parked (2.7 may make it moot) |
| 3.4 | A set's class and main table found once for its lines | branch `claude/set-declared-once-1798160000` | parked (1.11 absorbs it) |
| 3.5 | A condition of column equalities typed from the set's record | branch `claude/set-conditions-1798150000` | parked (2.2 absorbs it) |
| 3.6 | Fewer allocations in relational operations | a stash on `claude/alloc-round-1798200000`, never measured | parked |

Measured for 3.1 to 3.3 together, Chromium, lite's door, 21 pairs each order: the projects model 685 to 646 ms and
658 to 639 ms; the trading model 734 to 716 ms and 765 to 732 ms.

## Part 4. Landing

| # | Item | Status |
|---|---|---|
| 4.1 | The one-seam scoreboard: the count of calls into the edition rows 144 to 145, for pull request 601: the set typer hands an expression a person wrote in a mapping to the type-checker (146 and one new chain end until `f4b893ab`, 2026-12-26: its table reads also asked for a case no mapping has) | **done** `3100dacf`, on the user's word (2026-12-26: "Yes on scoreboard count") |
| 4.2 | Pull request 601: CI green, the independent review, a merge of `main`, landed | **done** `76640d2e` (2026-12-26), after five reviews |
| 4.3 | Pull request 628 (items 1.1 to 1.8, stacked on 601): CI, the review of its own commits, then after 601 lands a merge of `main` and a review of its whole diff | **done** `adbb5548` (2026-12-26): reviewed five times, timed by itself, level with `main` or faster in every case |
| 4.4 | Items 1.9 to 1.17: stacked on 628, the commits in the items' order | **done** `aa582f1c` (2026-12-27). Pull request 633 holds items 1.9 to 1.14 and item 1.15's steps 1 to 3 and the Pure half of step 4. The review of its own commits passed, its one point fixed (`d2c8cd93`). Timed by itself with 628 below it, it was slower in one case; that is found and gone (`ad36130d`, `1bcd15ef`, `cfea14bb`), and every case is level or faster. The review of its whole diff found two shapes that crashed, and looking for more like them found an answer that moved; all are fixed at their cause (`6391f3da`, `d125ca68`), the second look passed, and it is on `main` (`66ab6904`). Pull request 662 holds the rest of item 1.15 and is on `main` (`1dc56fe6`): timed by itself, its review found nothing. The user's go for 633 and 662, 2026-12-26: when the tests pass, the head has a review and the timing is better or neutral. Items 1.16 and 1.17 are a pull request each, 707 (`40efbc6d`) and 710 (`aa582f1c`). The review of 710's whole diff found a crash, a filter whose condition takes a join of its own; it is fixed at its cause with one more place like it (`07e4e03a`, `24b197d3`), and the second look passed. The user's go for both, 2026-12-27, on the same three conditions |
| 4.5 | Part 2: one pull request a family of construct, as the design orders them, each deleting what it replaces | **done**: pull requests 739, 741, 742 and 743, each timed by itself |
| 4.6 | Close what this replaces: pull request 540 (a proposed design), the spikes 547 and 554 | at the end |

## Recorded so it is not lost, not part of this plan

- The front half of a compile (the tokenizer and the parser 15% to 18% of a lite-door check and 29% to 32% of an
  engine-door compile; name resolution 4% and 7%; the model's elements 5% and 8% to 10%). Three pull
  requests of another session's worked there. 614 (`702f64fd`) and 612 (`45424d54`) landed on 2026-12-27 on the user's
  word, timed again ("The numbers"); 615, timed level twice, is closed on the user's word ("Okay merge and close").
- `InferenceKernel.hasFreeTypeVars` looks through a row's columns as `resolve` did before item 2.1c. A model's check asks it
  at most 4,108 times; its other caller, `UserCallInliner.resolveStamps`, is a query's. For the work on queries.
- The design's step 3 (the mapping compile reads the protocol records): not signed off; measured again after parts 1
  and 2.
- Pull request 497 (a class's lookup expands only the mappings that map it): held, the user declined to sign.

## The numbers

### Pull requests 740 and 741, each against `main` (2026-12-28)

`main` (`1ccdba83`) against `main` with one of them, one edit in Chromium, 240 compiles of each build a case, taking turns in
one page. Compare within one table only.

| Pull request | Model | Door | Before, ms | After, ms | Change |
|---|---|---|---|---|---|
| 740, one string a name | Projects | lite's, text | 433 | 411 | -5.2% (0.7) |
| 740 | Trading | lite's, text | 500 | 483 | -3.4% (1.1) |
| 740 | Projects | legend-engine's, JSON | 210 | 208 | -1.1% (0.5) |
| 740 | Trading | legend-engine's, JSON | 207 | 205 | -1.2% (0.5) |
| 741, the forms lite writes state their types | Projects | lite's, text | 413 | 376 | -9.0% (0.5) |
| 741 | Trading | lite's, text | 417 | 387 | -7.3% (0.5) |

741 does the same work as `main` at legend-engine's door, by count (0.00% and -0.03%), so it was not timed there.

### Pull requests 614 and 612, the front half (2026-12-27)

`main` before them (`cd99da79`) against `main` with both, one edit in Chromium, 240 compiles of each build a case, taking
turns in one page. The machine was slower that evening than for the tables below: compare within one table only.

| Model | Door | Before, ms | After, ms | Change |
|---|---|---|---|---|
| Projects | legend-engine's, JSON | 330 | 287 | -12.9% (1.6) |
| Trading | legend-engine's, JSON | 336 | 310 | -7.7% (1.2) |
| Projects | lite's, text | 550 | 517 | -6.0% (1.2) |
| Trading | lite's, text | 460 | 434 | -5.6% (0.6) |

614 gave most of it (-8.5%, -7.3%, -5.5% and -7.1% alone); 612 gave -2.9% on the projects model at legend-engine's door, is
level on trading, and changes nothing at lite's. On the JVM 614 changes nothing, and 612 (timed with 615) is level at
legend-engine's door: -0.9% (4.1) on projects, -1.7% (2.7) on trading.

### The benchmark of record: part 1 closed (2026-12-27)

**Legend-engine's door is measured on the model in JSON** (the user, 2026-12-26: "We have to measure against engine in
json not grammar"): Studio sends it a model that way. Lite's door is measured on text, which its own pages send.
Medians, in ms, of one run (five rounds on JSON, three on text):

| Model | Door | Host | legend-engine 4.145.0 | Before this work (`b2525b6d`) | `main` with part 1 (`aa582f1c`) | Change |
|---|---|---|---|---|---|---|
| Projects | legend-engine's, JSON | JVM | 165 | 102 | 97 | -7.4% |
| Projects | legend-engine's, JSON | Chromium | | 259 | 253 | -6.8% (1.3) |
| Trading | legend-engine's, JSON | JVM | 444 | 117 | 98 | -13.2% |
| Trading | legend-engine's, JSON | Chromium | | 281 | 227 | -18.3% (0.9) |
| Projects | lite's, text | JVM | | 264 | 169 | -39.9% |
| Projects | lite's, text | Chromium | | 734 | 407 | -43.3% (1.4) |
| Trading | lite's, text | JVM | | 338 | 161 | -52.5% |
| Trading | lite's, text | Chromium | | 1,017 | 431 | -57.6% (0.8) |

The change on the JVM is the middle of the rounds' own. In Chromium it is the two builds taking turns in one page
(`scripts/pair.sh`; eight launches on JSON, three on text; the standard error over them in brackets), since a tab a build
moves by several percent from one round to the next. On the JVM lite is 1.7 times faster than legend-engine on the
projects model and 4.5 times on the trading model; in the browser it is twice as fast as legend-engine on the JVM on the
trading model and takes 1.5 times as long on the projects model. legend-engine's 165 ms are 44 reading the JSON and 120
compiling; its 444 ms are 38 and 402. Compare within one table only.

### The run before 707 and 710 (2026-12-27)

Medians, in ms, of one run (five rounds on JSON, three on text; the rest as the run below was taken):

| Model | Door | Host | legend-engine 4.145.0 | Before this work (`b2525b6d`) | `main` (`1dc56fe6`: 601, 628, 633, 662) | With item 1.16 (`fedcd192`) |
|---|---|---|---|---|---|---|
| Projects | legend-engine's, JSON | JVM | 191 | 113 | 107 | 107 |
| Projects | legend-engine's, JSON | Chromium | | 291 | 269 | 271 |
| Trading | legend-engine's, JSON | JVM | 525 | 130 | 110 | 110 |
| Trading | legend-engine's, JSON | Chromium | | 315 | 252 | 253 |
| Projects | lite's, text | JVM | | 296 | 175 | 182 |
| Projects | lite's, text | Chromium | | 862 | 488 | 474 |
| Trading | lite's, text | JVM | | 380 | 184 | 189 |
| Trading | lite's, text | Chromium | | 1,208 | 508 | 499 |

`main` against December 23, over the rounds: at legend-engine's door 7.5 and 14.8% faster on the JVM (projects,
trading), 8.3 and 19.6% in Chromium; at lite's 40.7 and 51.6%, 43.4 and 57.9%. Against legend-engine on the JVM, lite
is 1.8 times faster on the projects model and 4.8 times on the trading model; in the browser it is 2.1 times faster on
the trading model and still takes 1.4 times as long on the projects model. legend-engine's 191 ms are 53 reading the
JSON and 138 compiling; its 525 ms are 44 and 481. The machine ran faster than the day before: compare within one table
only.

### The run of the day before (2026-12-26)

Medians, in ms:

| Model | Door | Host | legend-engine 4.145.0 | Before this work (`b2525b6d`) | `main` (`34f8806f`) | With 628 and 633 (`37ca487d`) |
|---|---|---|---|---|---|---|
| Projects | legend-engine's, JSON | JVM | 216 | 125 | 125 | 125 |
| Projects | legend-engine's, JSON | Chromium | | 346 | 317 | 337, about 5% slower |
| Trading | legend-engine's, JSON | JVM | 561 | 146 | 127 | 123 |
| Trading | legend-engine's, JSON | Chromium | | 351 | 306 | 303 |
| Projects | lite's, text | JVM | | 320 | 215 | 216 |
| Projects | lite's, text | Chromium | | 993 | 573 | 569 |
| Trading | lite's, text | JVM | | 406 | 232 | 221 |
| Trading | lite's, text | Chromium | | 1,340 | 627 | 558 |

What they say. On the JVM lite is 1.7 times faster than legend-engine on the projects model and 4.4 times on the
trading model. In the browser it is 1.8 times faster on the trading model and **1.5 times slower on the projects
model**: a third of that compile has to go before it is level. legend-engine's 216 ms are 60 reading the JSON and 154
compiling; its 561 ms are 47 and 514. The network a client needs to send legend-engine the JSON is in no number.

How they were taken: a round is a fresh process or browser tab for every cell, one at a time on a quiet machine, the
builds' order turned each round; seven rounds on JSON, three on text. A round is 60 compiles on the JVM, the last 30
counted, and 21 in Chromium, the last 15. The clock runs around the call into the compiler alone, at the same door on
both hosts (`compilation/compile`; `planner.Boundary.modelCheck`); legend-engine reads the JSON with its server's
mapper and compiles it, as its route does. The last column's slowdown was real, though less than it reads here, and
is fixed: the next section.

One model for every compiler. Projects: this repository's `projects/` as one file, 3.2 MB, as it is. Trading: the 2.4 MB
stress model with the twenty tables its `###Lakehouse` section makes written out as plain tables, and the forty test
suites whose data is not in the file blanked (`scripts/plain-trading.py`): legend-engine compiles its 3,181 elements
without an error, and lite answers it as it answers the original (five errors at lite's door, none at legend-engine's;
the oldest build has eight at lite's). The JSON is legend-engine's own: its parser's elements by its server's mapper,
without source information, 9.6 MB and 7.9 MB. `scripts/bench.sh` runs the text, `scripts/bench-json.sh` the JSON.

### Each pull request by itself (2026-12-26)

628 (`e662871a`) and 633 on top of it (`cfea14bb`) against the `main` both were built on (`34f8806f`). Every case is
level or faster. In Chromium the two builds take turns in one page (`scripts/pair.sh`, four launches; the standard
error over them in brackets); on the JVM a process a build, the middle of six rounds, of twelve on the projects model
as JSON:

| Model | Door | Host | `main`, ms | 628 | 628 and 633 |
|---|---|---|---|---|---|
| Projects | legend-engine's, JSON | Chromium | 293 | -2.7% (0.4) | level: -1.1% (0.7) |
| Trading | legend-engine's, JSON | Chromium | 287 | -2.3% (0.5) | -4.7% (0.6) |
| Projects | lite's, text | Chromium | 550 | +0.7% (1.1) | -5.8% (1.1) |
| Trading | lite's, text | Chromium | 618 | +0.6% (0.6) | -11.3% (0.5) |
| Projects | legend-engine's, JSON | JVM | 115 | +0.8% | -1.1% |
| Trading | legend-engine's, JSON | JVM | 119 | -0.4% | -4.3% |
| Projects | lite's, text | JVM | 211 | +0.5% | -8.5% |
| Trading | lite's, text | JVM | 228 | -3.3% | -13.1% |

Launches differ by about 2% whatever the builds, so less than that is level. What came after the two commits timed is a
rule on filters over views and one frame's fields: 633's head (`113612c0`) reads the same as `cfea14bb` on both models
as JSON in Chromium (-0.5% and -0.1%).

The head 633 landed with (`39bb7cb9`), against the `main` it went into, with 628 on it: level on the projects model as
JSON on both hosts (Chromium 288 ms to 287, -0.6% (1.3); the JVM 110.4 to 110.2, +0.8% (1.3), 14 rounds), faster in
the other six: trading as JSON -5.1% (0.8) in Chromium and -5.2% on the JVM; as text at lite's door, projects -3.5%
(1.2) and -7.4%, trading -10.5% (0.7) and -8.6%.

662's code (`0d7e3caa`) against the `main` with 633 on it (`66ab6904`): level in Chromium, projects as JSON 290 ms to
288 (-0.7% (1.0)), trading 269 to 265 (-1.4% (0.8)), as text at lite's door projects 490 to 481 (-1.9% (0.9)) and
trading 513 to 506 (-1.4% (1.0)); on the JVM, six rounds, projects as JSON 108 to 105 (-3.7%), trading 113 to 109
(-3.3%), as text 192 to 181 (-5.0%) and 195 to 192 (-2.3%).

Item 1.16 (`fedcd192`) against the `main` with 662 on it (`1dc56fe6`): level in all eight cases. In Chromium projects
as JSON 280 ms to 283 (+1.0% (0.6)) in four launches and 275 to 276 (+0.3% (0.4)) in eight more, trading 287 to 287
(0.0% (1.2)), as text at lite's door projects 520 to 519 (0.0% (1.8)), trading 530 to 524 (-1.2% (1.2)); on the JVM, 11
rounds as JSON, projects -2%, trading -1%, 17 rounds as text, +1% and +1%.

Item 1.17 (`8cc9e0c0`) against item 1.16, which it stands on: faster in Chromium in all four cases, projects as JSON
297 ms to 293 (-1.1% (0.5)) and trading 267 to 262 (-2.1% (0.5)), eight launches, as text at lite's door projects 493 to
480 (-2.5% (0.6)) and trading 524 to 512 (-2.4% (0.5)), six launches. On the JVM level in all four, at `0f04e67a`: as
JSON projects 116 ms to 116 (+0.6%, 24 rounds) and trading 121 to 119 (-1.4%, 8), as text projects 195 to 193 (-1.6%, 8)
and trading 200 to 195 (-1.7%, 8). Counted, one compile at `0f04e67a` allocates 3.7% (projects as JSON), 7.8% (trading as
JSON), 6.1% (projects as text) and 4.5% (trading as text) fewer bytes than at item 1.16, in 0.5% to 2.6% fewer calls.

Item 2.1a (`c5734da1`, 2026-12-27) against the `main` part 1 closed with (`aa582f1c`): level in all eight cases, as it changes an
answer and not the work. On the JVM, 12 rounds, projects as JSON 92 ms to 90 (+0.3% by round), trading 89 to 88 (-2.5%), as
text projects 150 to 149 (-0.2%) and trading 161 to 159 (-0.8%); in Chromium, three launches, projects as JSON 225 to 225
(0.0% (1.1)), trading 217 to 216 (-0.4% (1.9)), as text projects 420 to 419 (-0.4% (1.2),
six launches) and trading 425 to 425 (-0.2% (1.1)). Counted, one compile allocates 0.0% to 0.1% more bytes in 0.2% to 0.3% more calls.

The same item at its head (`d98bbd81`, 2026-12-27), against the `main` merged into it (`ad488012`): level in all eight
cases. The machine was slower and less even that day, so on the JVM both builds ran at the same moment, two cores each,
the cores swapped every round: projects as JSON 174 ms to 177 (+0.9% by round, 36 rounds), trading 166 to 165 (-2.0%, 24),
as text projects 249 to 245 (-1.5%, 12) and trading 293 to 279 (-3.5%, 12), standard errors 1.3 to 2.2. In Chromium, the
two builds in turn in one tab: projects as JSON 283 to 283 (0.0% (1.8)), trading 353 to 354 (+0.4% (0.6)), as text
projects 549 to 529 (-3.6% (3.3)) and trading 522 to 517 (-1.0% (1.9)). Counted, one compile allocates 0.0% to 0.1% more
bytes in 0.2% to 0.3% more calls.

Item 2.1b (pull request 739, `cb34e5f3`, 2026-12-27) against the `main` merged into it (`45424d54`): level in all eight
cases, as it changes nothing a mapping's functions are. On the JVM, both builds at the same moment, mean of the rounds'
own changes with its standard error: projects as text 187 ms to 174 (-3.2% (2.2), 16 rounds), trading 200 to 208 (+0.9%
(2.4), 16), projects as JSON 107 to 108 (+1.9% (2.4), 24 rounds; a first run of 12 was too uneven to read), trading 132
to 119 (-5.2% (3.4), 12). In Chromium, the two builds in turn in one tab, 192 compiles of each: projects as text 419 to
418 (-0.4% (0.5)), trading 472 to 463 (-1.9% (1.0)), projects as JSON 241 to 240 (-0.2% (0.7)), trading 216 to 217
(+0.2% (0.4)). Counted, one compile makes 0.4% fewer calls and allocates 0.5% fewer bytes at lite's door, 0.1% to 0.2%
fewer calls and 0.0% to 0.1% more bytes at legend-engine's.

A made-up model, a hundred mappings that each include one of a hundred inheritance sets, on the JVM at legend-engine's
door: 628 level, 633 32 ms to 24.

**What 633's slowdown was.** As first pushed (`37ca487d`) it read 5% slower on the projects model at legend-engine's
door in Chromium, a tab a build; the turns say 1.7% (0.9). On the made-up model it was 17% slower. Three causes:

- Every line of every set was walked with two new hash sets that only an Inline line uses, on `main` too: now none.
- A resolved set kept objects that said nothing: one a hop, empty collections, places for blocks in sets with none.
  What is kept lives as long as the model, and the collector copies it.
- An inheritance set's few subclasses were put in the model's order by a pass over every class of the model and of the
  platform. `main` makes that pass once a set; 633's load made it again for each mapping that routes to such a set. An
  element's place in the model is now kept where it is registered, one array in place of a linked set of numbers.

**What item 1.17's slowdown was.** As first pushed (`c183067e`) it read about 3% slower on the projects model as JSON
in Chromium, and once that was gone, 2.5% (0.6) on the JVM (24 rounds). What the load step finds more of,
legend-engine's door pays for and never reads. Two causes in what was new, and an older waste beside it:

- Where a join that meets a view lands is found at load, and each time the view's main table was worked out from every
  column it has: 162 times for 50 views. It is its record's now, found once where the view itself is checked
  (`e1b94928`).
- A line's one column was looked for twice in its table (`99499e97`).
- What each line's property holds costs 0.9 ms on the JVM, a lookup by name a line, and stays: it is what the writing
  code reads. The same step built a text key and a list for each line of each set that extends another, and looked at
  every inherited line for each own one, about 2 ms: now one pass (`8cc9e0c0`).

Counted (`scripts/Work.java`), one compile of the projects model as JSON allocates 81.6 MB where 707 allocates 84.8, and
makes 55.1 million calls where 707 makes 55.6.

### The benchmark's other rows

The same door on text, for the record (three rounds): the projects model 143, 126 and 127 ms on the JVM, 358, 315 and
328 in Chromium; the trading model 154, 129, 129 and 391, 316, 315. legend-engine takes 1,752 and 2,074 ms there,
1,546 and 1,368 of them in its grammar's parser: no client of its compile route waits for that.

**Where the time goes in Chromium, with 628 and 633** (CPU profiles, a sample to the innermost step; the two models'
shares):

| Step | Legend-engine's door, JSON | Lite's door, text |
|---|---|---|
| Loading the mappings (part 1) | 18 and 23% | 10 and 11% |
| Typing what the mappings are written as (part 2) | 0 and 3% | 20 and 23% |
| Writing the mappings' functions (part 2) | none | 9 and 7% |
| Reading the model's JSON into records | 21 and 21% | |
| Parsing the text into records | | 10 and 11% |
| The garbage collector | 16 and 15% | 16 and 16% |
| Checking every other function, and the walks after typing | 18 and 12% | 16 and 15% |
| Building the model, then checking it whole in a second walk | 10 and 7% | 5 and 4% |
| Resolving names | 6 and 5% | 3 and 3% |
| Copying the records into the model's own elements | 5 and 5% | 2 and 3% |
| Reading the request around the text | | 2 and 2% |

### The rows before it

A model check, median. JVM: 160 runs, the later half, three pairs. Chromium: interleaved pairs in one tab.

| State | Engine door, trading (JVM) | Engine door, projects (JVM) | Lite door, trading (JVM) | Lite door, projects (JVM) | Lite door, trading (Chromium) | Lite door, projects (Chromium) |
|---|---|---|---|---|---|---|
| `main` at pull request 601's merge base | | | | | 871, 885 ms | 681, 750 ms |
| Pull request 601's head | 119 to 121 ms | 115 ms | 227 to 230 ms | 203 to 211 ms | 749, 749 ms | 670, 656 ms |
| Items 1.1 to 1.3 (`9ed50679`) | 115 to 116 ms | 117 ms | 226 to 232 ms | 207 to 212 ms | not run | not run |
| Items 1.4 to 1.8 (`333e7384`) against item 1.9, the same hour, pairs interleaved | 122 to 127 against 118 to 127 ms | 117 to 120 against 118 to 121 ms | 221 to 242 against 228 to 247 ms (item 1.9's first form) | 219 to 225 against 216 to 226 ms (the same) | not run | not run |
| Item 1.9 against item 1.11's first three commits (`b0bcbc04`), pairs interleaved | 115 to 121 against 115 to 116 ms (means) | 119 to 128 against 118 to 124 ms (means) | 234 to 246 against 218 to 231 ms | 213 to 226 against 212 to 214 ms | not run | not run |
| Item 1.11's first three commits against item 1.11 (`6a9da4db`), pairs interleaved | 116 to 120 against 114 to 117 ms (means) | 119 to 122 against 116 to 124 ms (means) | 209 to 220 against 210 to 228 ms | 204 to 210 against 200 to 203 ms | not run | not run |
| `main` at the merge base (`3327010c`) against item 1.13 (`950cc6bb`), pairs interleaved, on a machine about 15% slower and far noisier than the rows above (the fastest runs in brackets) | 116 to 161 against 123 to 140 ms (99 to 125 against 97 to 110) | 125 to 140 against 116 to 138 ms (102 to 107 against 102 to 107) | 247 to 276 against 206 to 239 ms (207 to 239 against 166 to 181) | 240 to 252 against 214 to 238 ms (192 to 205 against 180 to 192) | 836, 883 against 695, 697 ms | 719, 708 against 632, 679 ms |
| Item 1.11 against item 1.12 (`33e61881`), pairs interleaved | 102 to 107 against 103 to 104 ms | 108 to 110 against 108 to 109 ms | 187 to 197 against 187 to 193 ms | 192 to 218 against 204 to 218 ms (the machine restarted before these three pairs; the fastest runs 177 to 192 against 179 to 191 ms) | not run | not run |
| `main` (`b9cdb686`) against pull request 633's head (`ec59f02b`: items 1.1 to 1.14, part of 1.15), the two builds in one process, one run of each in turn (`scripts/Paired.java`), 70 pairs, 100 at the second door | 116.8 against 112.4 ms; of a pair -3.6%, the head faster in 62 of 70 | 136.9 against 136.6 ms; -0.6%, 59 of 100 | 255.5 against 206.2 ms; -19.5%, 69 of 70 | 236.5 against 223.0 ms; -5.5%, 62 of 70 | not run | not run |
| The same `main` against item 1.15 as far as the routes' target sets (`8e827216` and the commit after it) | 117.7 against 114.1 ms; -3.2%, 56 of 70 | 137.8 against 137.7 ms; 0.0%, 50 of 100 | 257.2 against 204.1 ms; -20.5%, 70 of 70 | 235.9 against 219.7 ms; -7.1%, 68 of 70 | not run | not run |

The last two rows' control, `main` against itself at legend-engine's door on the projects model: 137.5 against 137.3
ms, 0.0%, the second faster in 50 of 100. Three rounds of separate processes in the same hour, in both orders, agree
with them and are noisier: one build's medians there differ by up to 9% from round to round.

Item 1.10's reading: the resolved sets cost a compile at legend-engine's door nothing that the pairs can tell
(the fastest runs: 112 to 114 against 112 to 117 ms on the trading model, 112 to 115 against 113 to 115 ms on the
projects model). A first form that made an object for every line was 2 ms slower in every pair; the form that landed
makes none for a line that carries no join and holds no line, and a set that holds its parent's lines takes its
parent's. The machine ran about 5% slower in this hour than in the row above it: a row is compared with the row
beside it, not above.

Item 1.11's first three commits, by the load step's own clock (a timer around each phase, the later half of 240 compiles at
legend-engine's door, three pairs). The trading model, where 1,853 of 2,681 relational sets extend another: the
rules of each mapping 5.3 to 5.9 ms became 3.8 to 3.9 ms; the record's walk of the sets 5.6 to 5.8 ms became 4.9 to
5.2 ms. The projects model, where 124 of 1,363 do: the rules 3.2 to 3.4 ms became 3.4 to 3.6 ms (the one walk now
finds a property's stored definition too), the sets 4.1 to 4.7 ms became 3.9 to 4.2 ms. What is left of the load
step on the trading model, of a 115 ms compile: the rules 3.9 ms, the expansion's view 2.5 ms, the sets 5.0 ms, the
columns 4.5 to 5.0 ms (item 1.13), the rest 1.6 ms.

Item 1.11's last commit (`6a9da4db`: the build reads what was found at load) moves nothing at legend-engine's
door, which builds no set: the load step's clock reads the same in three pairs on both models. At lite's door the
projects model's check is about 2% faster (the fastest runs 198 to 206 ms became 192 to 197 ms); on the trading
model the pairs cannot tell (201 to 206 against 202 to 217 ms). After it the walk of a relational set and the chain
walk hold no lookup of a property or of a class by name; the property lookups left in the normalizer are the
routes' (item 1.12), the shape rules' (1.14), and the association, Pure and Relation sets' (1.15).

Item 1.12 moves nothing the pairs can tell at either door, and takes work out of the build: the walk gathered a
set's routes at load and twice more at build, ran the unread-lines rule a second time, and the routes' classifier
looked each routed property's owner and type up by name; all of that now reads what the set's one resolving walk
kept. By the load step's own clock (three pairs, legend-engine's door), the sets' phase: the trading model 4.8 to 5.0
ms before the routes' step and 4.7 to 4.9 ms after; the projects model 3.8 to 3.9 ms and 4.2 to 4.7 ms (the class
each routed property holds and the unread-lines rule are resolved at load now, where the old code did them at build
alone; 536 of its 981 sets route). The main table: the trading model looked a written main table up 2,413 times a
compile and looks it up 561 times; the projects model 904 and 812. Neither model has a set whose main table is
inferred, an unread line, a property routed under two classes, or a splice that returns to itself: those paths are
proven by the unit tests and by a probe that compared the new routes and read lines with the old rules on every set
the integration, resolver, normalizer, compiler and model tests resolve (never committed). After item 1.12 the
`missedByRecord` guards left are 9: five in the association mappings' code, two in the mapping's driver, two in the
cross-store lines' (item 1.15).

Item 1.13 deletes the load step's third pass over every line. By the load step's own clock (the 10th percentile of
100 compiles at legend-engine's door, three pairs, item 1.12 against `63fc983f`): the trading model's record 14.0 to
14.7 ms became 11.9 to 12.6 ms; the projects model's 11.2 to 11.9 ms became 9.8 to 10.0 ms. The trading model looked
a column up 28,078 times a compile and looks it up 9,281 times (a set that holds its parent's lines takes its
parent's columns; a set's main table is found once for its lines); the projects model, where 899 of 981 sets resolve
alone, 12,344 and 12,235, each now a scan of one table found once a set where it was a lookup of the database, the
table and the column by name. The second commit (`950cc6bb`) is the build's half: the build's value pass looked each
column line's column up again by name (5,879 times a check of the trading model at lite's door, 9,141 of the projects
model, about 2 ms each by the walk's own clock) and each join terminal's (202 and 1,396); it reads the column the
resolution kept. Whole-check pairs cannot tell either commit at either door on this machine (lite's door, item 1.12
against item 1.13, the 10th percentile of 80 checks: the trading model 203 to 210 against 203 to 217 ms, the
projects model 193 to 220 against 198 to 223 ms). Both were proven by a probe run beside the new code under the
normalizer, compiler, model, resolver, integration, lowering, planner and root tests (never committed): the old
column pass refused the same sets for the same columns in the same order, and the old lookup by name gave the same
column at every column line and join terminal the build wrote.

`main` against item 1.13, the whole stack (pull requests 601, 628 and 633), both doors. Lite's door, the model check:
in Chromium the trading model is 17 to 21% faster (836 and 883 ms against 695 and 697) and the projects model 4 to
12% faster (719 and 708 ms against 632 and 679); the head was the faster of the pair in 26 and 29 of 31 pairs on the
trading model, in 27 and 22 of 31 on the projects model. Legend-engine's door, compilation/compile of the model's
text: in Chromium the projects model reads the same (378 and 372 ms against 396 and 375, the head faster in 18 and 12
of 31 pairs); on the JVM the pairs cannot tell either model apart. The trading model cannot be compiled at
legend-engine's door in the browser at all: it holds a `###Lakehouse` section, which that door's parser refuses (a
400 in about 55 ms on both builds); its JVM number comes from the compiler's own entry point. The check's answer for
the trading model is the same five errors in the same order on both builds; two of them are shorter at the head, by
pull request 601's recorded change (a refused binding no longer prints the generated code after its message).

Item 1.14 is for the design, not for speed: the structure rules run only where legend-pure's or lite's edition
asks them, and the lookups they repeated were few. A check of the trading model at lite's door reads 37 embedded
blocks and their 444 lines from the set's resolved declarations where it looked each line's property up by name; the
projects model 12 blocks and 63 lines; neither model has a second written line of a property. No timing was run for
it. Every compile failure of both models at all three editions is the same text before and after.

### Where a compile goes, by phase (at `f9c24cfe`, 2026-12-25)

A timer around each phase, the 10th percentile of 80 compiles on the JVM (never committed); and for Chromium, a
CPU profile of 20 compiles of the projects model at legend-engine's door, about 335 ms each, split by the phase
each sample is under.

| Phase | Engine door, trading (JVM) | Engine door, projects (JVM) | Engine door, projects (Chromium) | Lite door, trading (JVM) | Lite door, projects (JVM) |
|---|---|---|---|---|---|
| The whole compile | 102.8 ms | 106.6 ms | about 335 ms | 180.4 ms | 194.1 ms |
| Parse the text | 35.8 ms | 38.7 ms | 28.6% | 34.6 ms | 40.0 ms |
| Resolve names | 7.4 ms | 7.3 ms | 7.5% | 7.1 ms | 7.2 ms |
| Index the elements | 3.0 ms | 1.6 ms | in the next row | 2.9 ms | 1.6 ms |
| The mapping load step (phase E) | 25.6 ms | 22.9 ms | 22.6% | 24.4 ms | 23.8 ms |
| Build the elements (phase F) | 9.2 ms | 10.7 ms | 12.2% | 8.5 ms | 12.0 ms |
| The edition's check of the bodies | 17.0 ms | 20.6 ms | 22.0% | 96.6 ms | 100.1 ms |

Inside the mapping load step, the same run, legend-engine's door:

| Its part | Trading | Projects |
|---|---|---|
| A set that extends another is given its parent's lines (`resolveExtends`) | 2.8 ms | 1.9 ms |
| A class's set is given its mapped ancestor's lines (`ImplicitInheritance.apply`) | 1.1 ms | 0.8 ms |
| The implied inheritance sets, each set's routes collected for them (item 1.15) | 2.0 ms | 2.6 ms |
| The rules of each mapping (`MappingValidation.run`) | 3.9 ms | 3.4 ms |
| The record: the expansion's view, each set resolved and held to its rules | 10.5 ms | 9.9 ms |
| The rest (the views' lift, the elements written) | about 5 ms | about 4 ms |

The implied inheritance sets' 2.0 to 2.6 ms, split by a timer inside the step: finding the sets by id and the
association mappings' ends 0.6 to 0.7 ms; collecting each set's routes 0.3 to 0.4 ms; the rest, about 1 to 1.6 ms,
is asking each routed property's class by name (1,431 and 1,591 routed properties), which the set's resolution asks
again. Reading it from the resolved set needs the sets resolved before the implied sets are added, and the
expansion's view, which is made between the two, reads the implied sets: item 1.15 has to settle that order.

### The mapping load step by a sampling profile (2026-12-26, the JVM, the projects model, legend-engine's door)

400 compiles under the JVM's sampling profiler at `ed4da934`; shares of the load step's own samples (the step is
20.5% of the compile). It says where the walks still repeat, which is what steps 5 to 7 of item 1.15 remove.

| Its part | Share of the load step |
|---|---|
| The record (`MappingValidation.record`) | 48.7% |
| of it, each set resolved (`ResolvedSet.of`: the lines, the columns, the joins) | 19.8% |
| of it, the expansion's view (the association lines given to their source sets) | 12.2% |
| The pre-pass of each mapping (`MappingPrePass.prePass`) | 35.3% |
| of it, each line's property found on its class, once (`lineNames`) | 12.7% |
| of it, the implied inheritance sets (the routes collected a second time) | 11.4% |
| of it, a set given its parent's lines (`resolveExtends`) | 8.1% |
| of it, a set given its mapped ancestor's lines (`ImplicitInheritance.apply`) | 5.6% |
| of it, the mapping's record made again after each rewrite (`ResolvedMapping.<init>`) | 5.0% |

Two scans it shows that are not walks: a column is found in its table by a scan of the table's columns
(`ResolvedSet.Relation.column`, 4.7% of the step), and a property in its class through a locked index made at
the first lookup (`KnowledgeLayer.ownProperty`, 7.4%). Neither is changed yet.

### The root tests' heap (2026-12-26)

The stack merged with `main` died of "Java heap space" in the root package's tests (ArchUnit imports every class of
`com.legend`; `main`'s own run peaked at 510 MB of 512). The fix, 1024 MB by the build file's own sizing rule, was
opened as pull request 657; `main` took the same change, word for word, with pull request 654 before 657's review,
so 657 was closed unmerged.

### The parse phase (2026-12-26): one fix landed, pull request 656

The same profile showed the parser copying each aggregation-aware lambda into a string padded with a newline for
every line above it and lexing it again, and the model's door scanning the text for its lines a second time. Both
are gone (`main` at `51f613bda6`): the parse phase 35.8 to 30.6 ms on the projects model and 31.0 to 29.0 ms on
the trading model (the JVM, 10th percentile); an engine-door compile of the projects model in Chromium 2.5% to
3.3% faster (31 interleaved pairs, both orders), same answers. A second suspect, the keyword table as plain
arrays, measured no gain and was dropped. What is left of the parse is structure: the text is parsed into records
and every record is walked again into the model's elements (8% of a compile at that door).

What it says: at legend-engine's door the mapping load step, the only part of that door this plan changes, is a
fifth to a quarter of a compile; parsing is over a third on the JVM and the largest phase in Chromium, and the
check of the bodies is a fifth. Neither is in this plan. At lite's door the check of the bodies, which types every
function the mappings are written as, is over half: that is part 2.
