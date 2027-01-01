# Computed (derived) properties of an object that may not be there: what we know, written while fresh

Status: NOTES for a one-page design, 2026-12-25 ~20:00 UTC. Not signed, not built. Its turn: after model to model.
The user asked "Should we design it now while hot or later"; decided: notes now, design and build later.

## The rule (Pure's own, and the user's ruling "Yes pure's answers")
`$p.boss.fullName` is `$p.boss->map(b | $b.fullName)` whenever `$p.boss` is not exactly one (legend-pure's map.pure: the map
is generated when `.` reads a property of an element whose multiplicity is not [1]). So: nothing for nobody, one value an
object for many. `main` writes the body in place for [0..1] (`Lite.TRUST_ONE`), on purpose, to match legend-engine.

## Why the fix pass went wrong
The type-checker's change itself is right and small (`whole-fix-pass.diff`: `Typer.derived`). What was wrong: four later
places each met the new `map over one optional object` and each got its own special case:
1. `Questions.led`: a list that starts at an optional object; it turned `o->map(e|$e.opt)` into `$x.o.opt`, a plain path,
   which the row answers differently: `count` crashed, `contains` answered null for false, `joinStrings` null for ''.
2. `QuestionPlanner.planned(TypedMap)`: whether the value needs a check that the object is there.
3. `SyntheticHeads.filteredHead`: a map over the objects a filter keeps.
4. `PresenceChecks`: taking needless checks out of the SQL again.
And a call typed through `synth` was stamped as its own origin, so two readings of one let were two evaluations
(`testSimplePropertyFuncGetAllWithJoin`; OBJECT_IDENTITY 3.2): type the call with `applyGeneric`, only the map with `synth`.

## What the design must say
- ONE normal form for `map over one optional object`, made once, before any question is taken: where the body only walks
  on from the object it IS the path; where it computes, it is a guarded value. Every later stage reads that form.
- A question answered on the row (`count`, `contains`, `joinStrings`, ... of one optional value) must answer as the same
  question over a list of none or one: `count` 0/1, `contains` false, `joinStrings` ''. Today the plain spelling on `main`
  differs from the mapped spelling. (zz137: 180 questions, both spellings.)
- Model to model needs the same normal form: a mapping's line is written `base->map(_s | line)`. Build it there, once.

## What it changes, measured (the fix pass, DuckDB, against `main`)
- 4 more of legend-engine's own tests fail (all read a computed property of somebody who is not there):
  `testQualifierWithInThroughJoin`, `testQualifierWithVariableArg`, `testQualifierWithVariableArgReferencedFirstInFilterEqualCriteria`,
  `testSimpleTriangularJoinViaIsEmpty` (H2 refuses the last).
- SQL 1,193 characters longer in 10 groups (218 in 3 without it); saved plans 19,891 longer in 14 (7,685 in 7 without).
- `$p.boss.fullName->toUpper()` stops compiling, as in legend-engine, which refuses it with the same message.
- Asked of the user once, 18:12 UTC, not answered; to be asked again with the design, not before.

## Where things are
`computed-properties-answers.txt` beside this page: 44 worked answers. The first attempt, taken out, is not kept.
Question sets: zz133, zz134, zz135 (56, expected zz135.json), zz136 (22, zz136.json), zz137.
