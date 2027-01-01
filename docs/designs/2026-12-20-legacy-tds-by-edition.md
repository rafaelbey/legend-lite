# A legacy TDS by edition (2026-12-20)

**Signed off:** the user, 2026-12-20: "Go ahead with both", answering "Should I go ahead with the principle for lite
and the corrected TDS design?" (the design below, as described that day; the principle is
`docs/decisions/check-what-is-asked.md`, which this design applies).

## The problem

- **legend-engine checks no column name of a legacy TDS at compile.** Its `TabularDataSet` has no column types; the
  legacy API names columns by `String` (`groupBy(tds, columns:String[*], ...)`, `olapGroupBy`, `sort(tds,
  column:String[1])`, `restrict`, `renameColumns`, `join(..., columns:String[*])`, the row getters
  `getString(row, column:String[1])`), so a wrong name fails when the query runs. lite types a legacy TDS as a
  relation whose columns it knows (`docs/TDS_ERASURE_DESIGN_2026_09_11.md`) and refuses a wrong name at compile in
  every edition: four of legend-engine's compile tests turned away (`testGroupByTDS` 1, `testOlapGroupByTDS` 3).
- **legend-engine refuses a `concatenate` of two Relations whose column names differ** (its handler calls
  legend-pure's `_RelationType.canConcatenate`: the common prefix's names and types, by position), and compiles a
  legacy TDS `concatenate` whatever its names (that overload is schema-erased). lite unites both by position (the
  user's ruling of 2026-09-05, made on `testTableToTdsWithConcatenate`, a legacy TDS concatenate). The compile parity
  ledger's last missing check (`testConcatenateError`).

## The design

1. **A column a legacy TDS call names by a string** is refused as its own kind (`CompileKind.LEGACY_TDS_COLUMN`),
   where the legacy call is rewritten to the relation form (the rewrite knows the names it wrote) and where a row
   getter names its column. The typing is the same in every edition; only the compile check asks whether the
   refusal counts there (the principle: the edition decides what is an error at compile). The kind is one upstream
   raises at run (`CompileKind.Raised.RUNNING`, beside the four read from the pinned sources before it), and the
   compile check's rule is the kind's, not the TDS's: lite's edition, which types every body in full
   (`EditionRules.MappingChecks.STRUCTURE_AND_TYPES`), reports a kind raised at run; legend-engine's and
   legend-pure's do not, and the first query that reaches the function is refused, in the same words. No new read of
   the edition: the compile check's one answer already says which edition types in full. A getter in a filter's
   lambda reads an erased row, typed by its declaration in every edition already, as legend-engine types it.
2. **`concatenate`** asks the edition (`EditionRules.concatenation`: lite's `BY_POSITION`, the user's ruling of
   2026-09-05; legend-engine's and legend-pure's `BY_NAME`). Under `BY_NAME` two Relations whose names differ at a
   position of their common prefix are refused. A legacy TDS on the left is never refused: whether an operand is a
   TDS is a fact of its type (`Type.RelationType#legacyTds`), set where a TDS is made (a legacy TDS call, a function
   declared `TabularDataSet`) and kept by every function that returns a TDS (each legacy TDS function, as
   legend-engine declares it, and a generic function of a TDS argument); anything else is a Relation. One read of
   the edition more, in `ConcatenateChecker` (the user's "Concat yes", 2026-12-20, to a question that named it).

**Amended 2026-12-21** (PR #407's second and third audits; the mechanism, not the decision): point 2 named a helper
that followed the left operand as written, which an operand reached through a collection, a lambda or a `let` ended,
and a TDS concatenate's own result lost; a TDS is now told by its type. In point 1, a legacy call types its sources
first, each once, and only a name the call writes as a string that a source lacks is its own kind (an error of a
source is the source's). A legacy call over a Relation, which legend-engine has none of (lite's own spelling), makes a
Relation, so a column it names that the Relation lacks is the model's error on every edition, as before this design
(PR #407's fifth audit). Later on 2026-12-21 the flag of point 2 was deleted: a TDS is told by its type's class,
`TabularDataSet<schema>` (`docs/designs/2026-12-21-legacy-tds-a-real-type.md`).

## What moves

- `CompileParityTest` (run 2026-12-20): four turned-away rows (`testGroupByTDS` 1, `testOlapGroupByTDS` 3) and the
  last missing check (`testConcatenateError`) leave; one row is the limit below, the user's ruling (unruled missing
  1 to 0, turned away 63 to 59, ruled 3 to 4). Register rows `legacy-tds-column-at-compile` and
  `concatenate-by-edition`.
- In legend-engine's and legend-pure's editions a legacy TDS's wrong column moves from compile to the first query;
  a Relation `concatenate` of differently named columns is refused. lite's edition is unchanged.

## Limits

- In legend-engine's and legend-pure's editions, a function whose typing meets a wrong legacy TDS column is typed no
  further at compile: another error later in it, which legend-engine refuses at compile, is met at its first query.
  Typing on past an unknown column would need a typer that continues on an unknown type. legend-engine's compile
  tests hold one such model (`testGroupByTDS`: `getwFloat` after an unknown `'prodName'`), its ledger row naming
  `legacy-tds-column-at-compile`.
- **For the user's word (PR #407, 2026-12-22):** point 1 holds for a row getter inside a legacy call's lambda
  (`project`, `extend`, `groupBy`, a join's condition). Outside one (`$tds.rows->map(r|$r.getString('nope'))`,
  `$tds.rows->at(0).get('nope')`) a row does not say which TDS it came from, so an unknown name is refused at compile on
  every edition, as before this design; legend-engine compiles it and fails when the query runs. Nothing that can run
  is refused.
- The lambda routes (`lambdaReturnType`, `lambdaRelationType`) type their lambda as a query does, so they refuse a
  wrong legacy TDS column in every edition.
- Not in this design: nine more of `testOlapGroupByTDS`'s rows are `olapGroupBy` and `func` forms lite does not
  declare yet (a declaration gap, its own fix), and `testTDSContainsWithLambdaInferenceWithClass` is a qualified
  property declared twice.

## The proof

`CompileParityTest` (the rows above); an edge test by edition: a legacy TDS's wrong column in a function (lite's
edition refuses it at compile; the others compile, and refuse the query that calls the function); a Relation
`concatenate` of different names (refused in legend-engine's and legend-pure's editions, compiled in lite's); a legacy
TDS `concatenate` of different names (compiled in every edition); the compatibility corpus's legacy TDS tests
(`testTableToTdsWithConcatenate` among them) unchanged.
