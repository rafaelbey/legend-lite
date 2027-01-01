# A mapping's `and`, `or` and `indexOf` over a column that may be null (no corpus test)

Found by the sweep of mapping functions over null columns: `and(T.A, T.B)`, `or(T.A, ...)`, `indexOf(T.S, 'y')` and the
condition of `case` and `if` were refused where a value may be null, "multiplicity [0..1] is not compatible with [1]". Every other mapping function reads
such a column as SQL does, trusting its value; these had translations of their own that did not. They do now, and
answer as legend-engine 4.145.0, asked: unknown where the other operand does not decide.

**Test.** `NullableColumnInAMappingIntegrationTest`.
