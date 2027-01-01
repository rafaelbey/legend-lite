# A legacy TDS a real type (2026-12-21)

**Signed off:** the user, 2026-12-21: "first we have to design m2m properly ... Then we can get you TDS and function
gap", the order of `docs/records/m2m-one-pass-2026-12-21.md` ("the legacy TDS as a real type ... deleting the mark");
this page records that change as built.

## The problem

- lite types a legacy TDS as a table whose columns it knows (the TDS erasure's Model B,
  `docs/TDS_ERASURE_DESIGN_2026_09_11.md`). Two checks need to know a TDS from a Relation
  (`docs/designs/2026-12-20-legacy-tds-by-edition.md`): a legacy call's missing column (legend-engine raises it at
  run) and `concatenate` (a TDS's by position on every edition, two Relations' by name on the upstream editions).
- PR #407 told them apart by a flag on the column list (`Type.RelationType#legacyTds`) that equality ignored. Every
  place that makes a TDS had to set it, and every place that rebuilds a type had to carry it. Four audits found places
  that did neither: `tableToTDS`, `cast(@TabularDataSet)`, `executeInDbToTDS`, a `union`, a `let`.
- upstream: legend-engine's `TabularDataSet` is a plain class (`core/pure/tds/tds.pure:18`), with no type parameter and
  no `Relation` above it.

## The design

1. **A legacy TDS's type is `TabularDataSet<schema>`**, or the subclass its declaration names (`TableTDS`,
   `TabularDataSetImplementation`): a TDS carrier (`PlatformTypes.TDS_CARRIERS`). It is a table, and every reader of a
   table reads it as one (`PlatformTypes.isRelationCarrier`, read by `Type.isRelation` and `Type.relationSchema`). Its
   raw class is the fact a TDS is told by (`Type.isLegacyTds`). The schema argument is lite's alone: upstream's
   `TabularDataSet` has none, and lite prints none to a user. The flag is deleted.
2. **A TDS is made by a declaration**, each in the place that already typed it: a native declared to return a TDS
   (the erasure's result half, `TdsErasure.refineResult`), a user function so declared and `tableToTDS`
   (`LegacyTdsColumns.asDeclared`), `executeInDbToTDS`'s grid (`Overloads.rawGridOrSelf`), a legacy call
   (`LegacyTdsColumns`), and `cast(@TabularDataSet)` (`CastChecker`).
3. **A table function applied to a TDS returns a TDS** (`TdsErasure.keptTds`, in the same place as the erasure's
   result half, which every resolved call passes): lite declares none of legend-engine's TDS `distinct`, `drop`,
   `slice`, `paginated`, `union`, so a legacy TDS call resolves to the Relation function, and its result is a TDS, as
   legend-engine's declaration says.
4. **Nothing carries it by hand.** Unification carries a raw class like any type: a `let`, an `if`, `toOne`, `at`, a
   generic function keep a TDS one. The type-checker's join: two TDSs join to a TDS, a TDS and a Relation to a Relation.
   A `Relation` parameter accepts a TDS (Model B, as before), and the overload matcher reads a TDS as the table it is
   (`InferenceKernel.asTables`): a TDS's class never ranks legend-engine's TDS overloads, whose rows are untyped
   (`TDSRow`), above the Relation functions lite types a TDS's rows by. (Without it, CI's corpus caught a filter on a
   TDS's enum column typed `Enum` and answering no rows: `tdsFilter::testFilterOnEnum` and two more.)

## What moves

- No test answer: the two checks read the raw class where they read the flag (`ConcatenateChecker`,
  `LegacyTdsColumns`), and `LegacyTdsByEditionTest`'s grid of every TDS function, its concatenates and its handed-on
  forms passes unchanged.

## Limits and next

- Rule 3 stands in for declarations lite lacks. Declaring legend-engine's TDS functions by their exact signatures (the
  function gap, next) makes each of them rule 2.
