# A mapping's names are resolved once, at load; its functions are written from what was resolved (2026-12-25)

**Signed off:** the user, 2026-12-25: "Yes write it and then let's do it or spike first or whatever you think gets us
to the real end state - and actually get to the end we want for real"

In the conversation this was called bind-at-load. The code says "resolved", beside `ResolvedMapping`, because
"binding" already means a Binding of an external format here.

It is the end state of part 1 of `docs/records/mapping-compile-2026-12-25/PLAN.md`, under
`docs/designs/2026-12-23-mapping-compile.md`. It changes no ruling and no other design: a mapping's record is still
checked in E, and its functions are still written when a lookup first needs them
(`docs/designs/2026-12-16-normalizer-on-demand.md`).

## The problem

A mapping line names things: a property, a join for each hop, a filter, an enumeration mapping, a set, columns. Each
name is looked up in the model again by every step that meets the line:

| Who looks the name up | When |
|---|---|
| The load step's shape rules, its walk of the set, its column check | at load, every set |
| The build's walk, in several passes; its coercions of a value to the declared type | when the set is built |
| The type-checker's check of the instance the set builds | when the set's function is typed |

Looking up a class's property alone is 5.3% and 3.2% of a model check at lite's door (the trading and the projects
model) and 3.5% and 2.5% of a compile at legend-engine's door (JVM profile, pull request 601's head).

The rule that no model error is raised after load is held by guards, not by construction: the build looked each name
up again and threw "the check ran first" if it missed (33 guards at pull request 601's head; 10 after pull request
628, which made the check and the build one walk in two modes for relational sets). A set that is built is still
decided twice, once at load and once when it is built.

## The approach

Two steps, the shape every compiler has: analysis, then synthesis.

1. **Resolve, at load.** One pass over each set and each association mapping finds what every name names and applies
   every rule. Its result is the set's resolved form, or the set's first refusal. Every model error of a mapping comes
   from this pass. The resolved sets ride the mapping's record (`ResolvedMapping`), where its invalid sets and the
   expansion's view already ride.
2. **Write, on demand.** When a lookup first needs a mapping, its functions are written from the resolved sets. The
   writing code holds no lookup of a name in the model, so it has nothing to raise a model error with. A gap of lite's
   is raised where it is met today, in today's order.

Every later reader of a line's property or column (the coercions, the type-checker's instance check) reads the
resolved form.

This is not a cache. A cache is consulted to skip a lookup the code can still make. Here the writing code has no
lookup: the resolved form is its only input, and a name it has no resolution for is a bug, raised as one.

## What is resolved

| Of | What is kept |
|---|---|
| A set | its class; its main table; which of its lines it reads; its routes |
| A line | its property as its set's class declares it, and the class the property holds, if a set maps it |
| A join hop | the join; its database; the table the chain has reached |
| A filter | the database's filter; its database |
| An enumerated line | its enumeration mapping |
| An embedded block, an Inline splice | the block's class; the spliced set |
| A column read | the column, with its type |
| An association mapping | its association; the line its predicate is made of, the two ends' tables, the join; a cross-store line's end |
| A union, an inheritance set, a Pure set, a Relation set | its member sets; each binding's property; a spliced Relation set |

The resolved forms sit beside the model's line records, never inside them: those records are compared by value and
are shared with database definitions. A property belongs to the set, not the line, because a set that extends another
shares its parent's line objects and its class may declare a property again. Where its class declares every mapped
property as the parent's class does, it shares the parent's resolved lines.

## What it will not do

- Change an answer: an error, its text, which error a strict build reports first, a plan, the SQL.
- Change when anything happens. Load still checks every mapping; a mapping's functions are still written on demand, so
  a compile at legend-engine's door still writes none.
- Keep anything from one compile to the next.
- Add a fallback. No path in the writing code looks a name up when its resolution is missing.

## The proof

- Every generated function of the two large models types to the same result at each step; the unit tests; CI's corpus
  and parity lanes.
- **A guard for the goal:** the classes that write a mapping's functions call no lookup of the model by name. Pinned at
  the count when the guard lands, only going down, zero at the end. `MappingReferences.missedByRecord` is deleted.
- Both doors are timed on the JVM at each step, both models. **The first step is join chains. If a compile at
  legend-engine's door is slower beyond noise after it, the work stops there and comes back to the user.** Chromium at
  the end.

## The order of work

Each item is done when the lookups it replaces are gone from the writing code.

1. The resolved set and where it rides; join hops.
2. A line's property, once a set; a set that extends another shares its parent's.
3. Filters, enumeration mappings, embedded blocks, Inline splices, the main table, routes, unread lines.
4. Columns: the load step's column check becomes part of the one pass, its errors reported in today's order.
5. The load step's shape rules read the resolved properties.
6. Association mappings, unions, inheritance sets, Pure sets, Relation sets, cross-store lines.
7. A set over a view: its frame resolved at load.
8. The guard at zero; `missedByRecord` deleted.
9. The type-checker's instance check reads the resolved properties (this is where part 2 of the plan starts).

## Tier and landing

Tier 2 (`core/`). A pull request stacked on 628, which is stacked on 601. Its commits follow the order above, so the
work can stop after any of them and what is in still stands.
