# coalesce of a literal list (1 test)

**What the rows named.** "A collection of optional values": `UO_LiteralListCoalesce`, `coalesce([T.V, T.K])`.

**What was wrong.** The list was written as Pure's collection, whose elements are never absent, so the mapping was refused.
`coalesce([a, b])` is `coalesce(a, b)`.

**The answer** is the calculator's: legend-engine 4.145.0 fails on the list (finding F83).

**Beside it.** A list of columns that may be absent was refused under `in`, `greatest` and `least` too, for the same reason:
an element was not taken as one value, as every other operand of a store's function is. It is now. (H2 has no spelling
of `greatest` and `least`, of a list or not, as before.)

**Tests.** `DynaFunctionIntegrationTest` (`testCoalesceOfAList`).
