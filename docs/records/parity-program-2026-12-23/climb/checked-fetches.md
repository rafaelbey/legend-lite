# Checked graph fetches (14 tests)

**What the rows named.** 11 tests refused, "a graph fetch leaf that is a derived property over another class"; 3 wrong
with no error (`CK_LineChecked`, `CK_LineBasketDefects` and the mapping's copy of it).

**What was missing.** A constraint could not ask `exists`, `forAll` or `size()` of a property that goes to other
objects. And a checked fetch looked at the objects the query wrote and no others: legend-engine reads what the
constraints read too, and checks the objects it so reaches.

**What changed.**

- `exists` and `forAll` over a navigation from `$this`, their predicate free to read `$this` as well; `size()` and
  `count()` of one, filtered or not. Elements are asked in primary-key
  order, and the first that decides does: a match, or one the predicate has no value for, which the defect says.
- Each object is checked as legend-engine does: an object only the
  constraints reach is checked in full unless its class is already on the path from the root, then only by what was
  read of it anyway. Its defects are answered with their path and its value is not.
- A supertype's constraints come first, then the class's own; the objects below, by property name. The calculator had
  the class's own first: no corpus test had both, and none's answer moved.

**What is refused by name.** A constraint on a property its mapping leaves out, as before: legend-engine
skips it over a store and checks it without the property over a model. Constraints of an embedded object. An object only the constraints reach that two objects
above may share: legend-engine reports its defects once, under the first. One below a class met again on the path, whose
constraints legend-engine runs without their data. A derived property inside a constraint, as before: legend-engine
evaluates it without the properties it reads. A constraint or a derived property that reads, of the objects of
several sets (a union's, a merge's or an inheritance's: its own class's, or ones it reaches), a property that one of the
sets it runs over leaves out, a property of an embedded object included. legend-engine fails there in a constraint, and
elsewhere answers from another set's row (F112). A subtype's derived property runs over the subtype's own sets, and is
answered.

**What differs on purpose.** An object below an inherited property is checked like any other; legend-engine skips it
(F111). Ruled by the user, 2026-12-24: register row `checked-below-inherited-property`.

**What is left.** `toOne()` of nothing inside a constraint: legend-engine's defect says "Cannot cast a collection of
size 0 to multiplicity [1]", lite's "data not available", and `$this.desk->toOne().region == 'EU'` with no desk is a
violation in lite where legend-engine cannot evaluate it. Both were so before. On H2 and SQLite a checked fetch with
constraints is refused, as before.

**How the rows moved.** All 14 are `same`; no test left it.

    before: features in scope 148: right in lite 129, refused 18, wrong 1; tests 6283: same 6105, refused 128, wrong 50
    after:  features in scope 148: right in lite 131, refused 17, wrong 0; tests 6283: same 6119, refused 117, wrong 47

Three of upstream's own checked fetches pass on H2 now: an object with nothing to check no longer needs what H2 lacks.

**Tests.** `GraphFetchCheckedIntegrationTest`: `aConstraintsNavigationsAreEvaluatedAndCheckedInTheirTurn`,
`aClassMetAgainIsCheckedByWhatWasReadOfIt`, `anAbsentObjectHasNoDefects`, `theFirstElementThatDecidesDoes`, `aReachNotDoneIsRefusedByName`.
