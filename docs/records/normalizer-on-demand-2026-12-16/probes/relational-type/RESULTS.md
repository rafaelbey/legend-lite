# The six relational shapes: legend-engine and lite, run 2026-12-17

Each probe is a whole model (the class `w::Person`, with `name: String[1]`, `age: Integer[0..1]` and
`kind: w::Kind[0..1]`, a `Firm` through an association, an enumeration mapping of `w::Kind`) with services whose test
suites run a query over two rows (`PERSON`: `1,x,1,10` and `2,y,30,10`).

- legend-engine 4.145.0: `bazel-bin/tools/engine-runner/testable <probe> --testable=<service> --dump=<dir>`.
- lite, `main` at `1fa8e0fb`: the compile route (`Compiler.compileFailures`, edition lite), and each query planned to
  SQL on a module build (a scratch harness, not committed).

`S_proj` projects `name` and `age`; `S_graph` graph-fetches `name`; `S_startsWith` filters on `name`; `S_firm`
projects `firm.legal`; `S_ageonly` and `S_nameonly` project a property the broken mapping is not.

| probe | mapping | legend-engine: compile | legend-engine: query using it | legend-engine: query not using it | lite: compile route | lite: any query on the class |
|---|---|---|---|---|---|---|
| r04 | `name: plus(PERSON.AGE, 1)` | compiles | `S_proj`: `"name": 2`, `"name": 31`; `S_graph`: "Error reading in property 'name' of type String from SQL column of type 'INTEGER'"; `S_startsWith`: the database's "No function matches ... '~~(INTEGER, STRING_LITERAL)'" | answers | refused: "property 'name' of 'w::Person': expected String, got Integer" | refused, the same words |
| r16 | `name: equal(PERSON.NAME, 'x')` | compiles | `S_proj`: `"name": true`, `"name": false`; `S_graph`: "... from SQL column of type 'BOOLEAN'" | answers | refused: "expected String, got Boolean" | refused |
| r17 | `name: case(equal(PERSON.AGE, 1), 'one', PERSON.AGE)` | compiles | "Type inference not supported yet! Dyna function: case" | answers | refused: "expected String, got ... Any" | refused |
| r05 | `name: noSuchFn(PERSON.NAME)` | compiles | "dyna function [noSuchFn] is not registered in ...DynaFunctionRegistry" | answers | refused: "unknown function 'noSuchFn'" | refused |
| r13 | `firm: PERSON.FIRM_ID` | compiles | "meta::pure::router::store::routing::Void not supported!" | answers | refused: "property 'firm' of 'w::Person': expected w::Firm, got Integer" | refused |
| r14 | `name: @PersonFirm` | compiles | "Cannot cast a collection of size 0 to multiplicity [1]" | answers | refused: "expected String, got (ID:Integer[1], LEGAL:String[0..1])" | refused |
| r01 | `name: PERSON.ID` (an INTEGER column) | compiles | `S_proj`: `"name": 1`, `"name": 2`; `S_graph`: "... from SQL column of type 'INTEGER'" | answers | compiles | `CAST(t0.ID AS VARCHAR)`: the text the property's type names |
| r00 | `name: PERSON.NAME` | compiles | `"name": "x"`, `"name": "y"` | answers | compiles | plans |

r01 is not one of the six: lite reads a column as its property's type (a cast) where that type is a platform
primitive, and legend-engine hands back the column's own. A user-declared primitive (`ExtendedString`, based on
String) was not converted until PR #333, so lite refused the column ("expected String, got Integer"), where legend-pure's
own test model maps one (PR #332's second audit; STEP2.md's fidelity step). Not among the six and not probed here, the same audit found two
more that lite compiles: a String formula for a Boolean property (lite casts it to the declared type,
`DeclaredCoercions.coerceToDeclaredNumeric`, as legend-engine converts it; they differ only on a string other than
'true' or 'false': audit 19 F6, lite's cast errors where legend-engine reads false) and an Integer column for a
Boolean property. The ruling on the six (the user, 2026-12-17, "Agree with six as recommended"): register row
`relational-mapping-type-at-compile`.
