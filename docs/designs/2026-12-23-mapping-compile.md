# A mapping compiles once, to its typed form; a set that extends another takes its parent's (2026-12-23)

**Signed off:** the user, 2026-12-23: "Let's do 1 and 2"

Steps 1 and 2 below are signed off. Step 3 is not: it is measured again on both models once 1 and 2 have landed (the
user, 2026-12-23: "It might change calculus on 3 too since copying bigger models takes more time").
Step 2 is amended at the end (2026-12-27): one answer changes, and it is built in three steps.

Step 1's second half is built inside step 2, and step 2 starts with a set's rows (the user, 2026-12-23: "please go
ahead with anything else you want to do", in answer to both recommendations, with "Don't push anything to main").

## The problem

The Studio's check of a model types every mapping (lite's edition: every check lite has, every body typed in full;
`docs/decisions/check-what-is-asked.md`), so the mapping path is most of a compile. On the JVM, by stage, with stage
timers in (they slow it; the shares are what to read):

| | The trading model (2.4 MB, 210 mappings) | The projects model (3.3 MB, 57 mappings) |
|---|---|---|
| The whole check | 564 ms | 463 ms |
| The mapping path | 392 ms (70%) | about 270 ms (58%) |
| of it: mapping records (E) | 66 | 35 |
| of it: writing each mapping out as Pure | 90 | 62 |
| of it: typing that Pure | 224 | 153 |
| Relational sets that extend another | 1,848 of 2,679 | 104 |

A mapping line passes through six forms, each a copy of the last: the protocol record, the model record, that record
with names resolved, that record with inherited lines copied in, the Pure the normalizer writes, the typed tree.

Two kinds of repeated work, and the two models show one each. In the trading model most sets extend another and 1,821
add only a filter, yet each is written out whole and typed from nothing: 168 of the 256 ms that typing the generated
functions costs. In the projects model few sets extend another, and the cost is the detour itself: Pure written (62 ms),
its names resolved (18 ms), and typed as if a person had written it (153 ms, of which 42 ms is checking constructions
the normalizer built from a class it had just read).

Smaller changes do not reach either. Typing each distinct property value once took typing from 159 to 142 ms: the cost
is the whole function around the values.

## The rulings it rests on

- **G1, one road:** one type-checker. The mapping compile calls the type-checker's own operations; it holds no typing
  rule of its own.
- **Check what is asked:** lite's edition types every body at compile. The check is made cheap, never skipped.
- **The north star and the normalizer on demand** (`docs/designs/2026-12-16-normalizer-on-demand.md`): a mapping's
  record is checked in E, and its sets are compiled when a lookup first needs them. Unchanged.
- **Object identity** (`docs/OBJECT_IDENTITY_2026_10_20.md`): a construction and a call to a set's function carry an
  identity. Each set keeps identities of its own.
- **The user's brief:** fix data structures and duplicate work before any cache. Nothing here is kept between compiles.
- **It changes** the layer table's ModelNormalizer row in step 2: a mapping becomes a function for each set and
  each association, which the type-checker writes and types in one walk when it is first needed, with no Pure written in
  between.

## The approach

Three steps, each landing alone, each proven by the typed trees being today's.

1. **A set that extends another takes its parent's typed parts.** Its function is typed by the type-checker as any
   function is, with the rows it reads and the value of each property it inherits standing as the parent's function
   typed them (`Typer.withPretyped`, which exists), each identity in them replaced by one of the child's own. Its
   filter, its own lines and its construction are typed from its own code, the construction against its own class, so
   every rule of a construction still runs for it. A value the parent's function refused is typed again in the
   child; a child whose parent's function raises is typed whole, and so is one that maps rows of another type than
   its parent's (a join or a grouping of its own). An error is always the child's own code's, in its own words: a
   parent's raise is caught once, where the child asks for the parent's function, and the child is then typed whole;
   no error of the child's own typing is caught to try again. No new mechanism in the type-checker: one class finds the parts
   (`compiler.spec.ExtendedSet`), by the shape of the two functions as written, never by a function's name.

   The second half, nothing copied or written for the child, is built in step 2: the emitter that would stop writing
   the child's inherited lines is the one that writes Pure, which step 2 deletes.
2. **The normalizer builds typed nodes, not Pure.** The type-checker's operations (a table reference, a column, a
   construction, a filter, a map, a navigate and its routes, a call) take typed operands; the syntax walker is one
   caller and the normalizer's emitter the other. No Pure is written, no names are resolved in it, and no overload is
   searched for a call the emitter already chose. A set that extends another is built from its parent's typed set by
   construction, and step 1's comparison of the two functions as written goes.
3. **The mapping compile reads the protocol records** (not signed off). The model's copy of a mapping and the step that
   makes it go. The copy step is 16 of 564 ms on the trading model and 17 of 463 ms on the projects model.

After these, by the user's order: the type-checker itself, its speed and how many times a typed tree is walked.

## What step 1's first PR measured

Typing alone; the child's Pure is still written and its lines still copied. Main is `f3996fed`.

| | Main | This PR |
|---|---|---|
| The trading model's check in one Chromium tab, 11 pairs | 1,517 ms | 1,132 ms (faster in 11 of 11) |
| The projects model's check in one Chromium tab, 11 pairs | 1,107 ms | 1,008 ms (faster in 9 of 11) |
| Typing every generated function, JVM, best of 10: trading | 145 ms | 104 ms |
| the same: projects | 98 ms | 88 ms |
| The check's answer, both models | | the same text in 11 of 11 pairs |
| Typed trees of the stress corpus's 9,464 generated functions | | all the same but for identities |
| Sets that extend another and take a part of their parent's | | trading 1,840 of 1,848; projects 87 of 92 |
| Plans of the 6,199 stress queries | | all the same |
| Plans of the 12 corpus queries, in the tab | | 12 the same |

What is left of the trading model's check after it, by a sampling profile on the JVM: the pre-pass and the record
checks 11%, writing each mapping out as Pure 21% (5.6% of it resolving names in what was written), typing the set
functions 27%, parsing 13%.

## What the spike of step 2 measured

Scratch code, not committed: typed nodes built directly, compared with the type-checker's trees of the same sets.
JVM, typing only, best pass.

| Built directly | Trading | Projects | Trees the same but for identities |
|---|---|---|---|
| The plainest sets, whole | 17.8 to 4.4 ms, 341 sets | 13.1 to 3.4 ms, 362 sets | 340 of 341; 362 of 362 |
| Every relational set, in part | 132 to 98 ms | 90 to 75 ms | 2,494 of 2,516; 988 of 988 |

The plainest sets are a table mapped by plain columns. "In part" is a set's map, lambda, construction and plain
columns built, its rows and its expressions still typed from the written code.

The sets not the same were not built by the spike (model-to-model sets, and values the type-checker refuses). What it
says for the order of step 2:

- Building directly gives the same trees, at about a quarter of the cost where it applies. The plainest sets hold
  about a tenth of the typing time.
- **The time is in a set's rows.** After the second cut the rows typed from code are 62 of the 98 ms on the trading
  model and 50 of the 75 ms on the projects model. On the projects model 123 sets with four or more join hops take 41
  in 100 of the typing of class sets (200 to 1,200 microseconds each, against 30 for a plain table); on the trading
  model 1,227 sets that are a filter over one join hop take 54 in 100.
- Class sets are 82 in 100 of the typing of every generated function on the trading model and 73 in 100 on the
  projects model; derived properties and constraints, which a user wrote, are 7 and 15.
- Inside a join hop: typing its lambda through the search for an overload 46 in 100, typing its target table's
  reference again 24, the join's own check 20. Two of these are work done twice, whatever step 2 does, and are fixed
  in the type-checker on their own: a table's row type is rebuilt at every reference to it, and a relation type
  checks its column names for a repeat each time one is made.

## What it will not do

- Change an answer: an error, a plan, the SQL.
- Keep anything from one compile to the next. There is no delta here, and so nothing to go stale.
- Change how a model-to-model set or any other kind of set is compiled in step 1.
- Take a part from a set of another mapping (a set id an include resolves): those are typed whole.

## The proof

- **A tree-equality guard,** while both ways of typing exist (`ExtendedSetCorpusTest`, `ExtendedSetTest`): every
  generated function of the stress corpus, typed with its parent's parts and typed whole, is the same tree but for
  identities, which stand one to one; no set shares an identity with its parent; and at least 95 in 100 of the sets
  that extend another take a part.
- The stress corpus's plan hashes and both models' errors unchanged; the SQL size pins untouched.
- In Chromium, each model's check timed before and after each PR, pairs interleaved.

## Tier and landing

Tier 2 (`core/`). Step 1's first PR: the child's typing, with the guard. Step 2 by family of construct, where the
time is first: a set's rows (join hops and filters), then its construction and plain columns, expressions, unions,
associations; each PR deletes the Pure it wrote, and the children's copies go with the rows. Both models are
benchmarked after 1 and 2, and step 3 is decided on that. No step is done until its old mechanism is gone.

## Amended (2026-12-27): an unsupported line refuses its own property, and how step 2 is built

**Signed off:** the user, 2026-12-27: "Yes", answering "when a line is correct but lite doesn't support it yet, refuse only
the queries that read that property, instead of every query on the class?"

**The one answer that changes.** Until now a set with a line lite cannot write (a dynafunction it does not support yet)
was not bound, so every query on its class was refused with that line's reason. The set is bound now, and the line is
its property's refusal, as a line's type error already is (`TypedRefusal`): a query that reads the property is refused
for the same reason, and one that does not is answered. What lite cannot write of a set's rows, its filter, its
grouping, a join a line takes under that grouping (every aggregate is of the rows it makes), its main table, what
`~distinct` tells them apart by or a model-to-model explosion (`property*`, an instance for each of its values), still
refuses every query on the class, for the same reason as before. A compile is as it was: a
mistake fails lite's edition, and lite's own gap fails none
(`docs/decisions/check-what-is-asked.md`). What is a gap and what a mistake is decided as before, by the list of the
functions legend-engine has (`DynaFn`). For everything else "What it will not do" stands.

**What came with it when it was built:**

- *A mistake beside a gap is seen.* Nothing of a set with a gap was typed, so a mistake in another of its lines was
  reported by no compile. It is now, as in a set without a gap.
- *Lite's own gap failed a compile, and does no more.* A union or an inheritance one of whose sets lite cannot write, and a
  class with a link to it, failed lite's compile check: they call that set's function, which was not declared. It is
  declared now, with the gap for a body, so what names the set compiles, and a query that needs the set's rows is refused
  with the reason.
- *Nothing answers in the place of what is refused:* not another set of the class, not another mapping of the runtime, not
  another line, join or association mapping of the same property's name. Where one did, with rows that are not the
  mapping's, the query is refused.
- *In a union* a line lite does not support refuses its property alone too. A mistake in a member's line, and a function
  nothing defines, still refuse every query on the union.
- *A property with several lines in one set* is refused if lite cannot write one of them: the others are not its rows.
- *One property name routed under two classes of one set* (a person's `firm` and an embedded address's `firm`, each to a
  named set) is a gap of lite's: it refused the whole model, and refuses those two properties now.

**Why.** It is that ruling's own measure: the query that reaches a gap is refused. And it is what lets a function be written
once. To leave a set unbound for one of its lines, every set of a mapping a query reads would have to be written a second
time, only to look for such lines.

**What step 2 comes to.** The body of a generated function is what writes it. The type-checker runs that where it compiles
the function and gives it its own rules to write with, each over operands typed already, so the function is written and typed
in one walk, and a function nothing compiles is not written. The writing never looks inside what it is given back: what it
must know of a table, a column or a property the load step found. A set that extends another takes its parent's typed parts
where it makes the same steps.

**It is built in three steps,** each proved before the next:

1. *The answer that changes,* alone, on the code as it is.
2. *Preparation.* What writes a mapping goes through one set of building operations, still answering the nodes of today, and
   looks inside none of them. Every generated function stays the same.
3. *The switch.* The operations answer typed nodes and a function is written where it is compiled; the nodes in between,
   what typed them and what compared a set with its parent are deleted. This is the step that takes time off a check.

## Amended (2026-12-28): an association whose condition is Pure is that condition over its two classes

**Signed off:** the user, 2026-12-28: "Yes", answering "Shall I rewrite model joins and cross-store associations together,
and then fix the relation function lines?"

A model join, and a cross-store association, is a condition a person writes in Pure over an object of each of two
classes. Its function is that condition over two parameters of those classes, typed once, where it is compiled, as a
constraint or a derived property is. Until now lite wrote it as a table join is written: over a *row* of each side, each
property swapped for a column of one set while the model compiled. A query puts what each set it reads maps in the
properties' place, as it does everywhere else. The form over rows is left to table joins, whose condition is one.

**The answers that change:**

- *Right, where rows were lost or the query was refused:* a union whose sets keep the key in columns of different names,
  at either end; a class mapped twice, or by a table and by a relation function; a cross-store association with lines for
  some of a union's sets alone (an object of any other set goes with none); an end mapped from another class; a key that a
  class takes from a table it joins; a condition that reads on through another association, or that uses an object itself
  (`$firm->map(x|$x.id)`). One of legend-engine's own tests, `testNestedModelJoinCompoundInnerCondition`, is among them.
- *Refused at compile, in lite's edition alone:* a model join that compares two values of different types, as a
  cross-store line and all other Pure are already (`docs/decisions/equality-rule.md`).
- *Refused at compile, as legend-engine does:* a cross-store line that reads a property its class does not have; a line
  that a class mapped by a relation function has for itself (`+key: Integer[1]: COL`) and that names no column of it.
- *Refused by name by the query that reaches it:* a condition that reads through an end that leads to many (rows were
  repeated); a cross-store association whose lines link some of the sets of two unions and not others, so that one
  condition would join sets no line does (rows were lost); a condition that reads a property that a union's sets have for
  themselves (`+k`) with different types; in other words than before, a condition that reads its own association, and one that reads a joined table's
  column whose name another of the class's columns could have.
- *Told once and not twice:* a mistake in a model join. An association no longer reads a set's view, so a function lite
  lacks there no longer fails the association in legend-engine's edition.
