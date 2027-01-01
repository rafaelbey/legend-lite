# A model's function tables answered when asked (2026-12-20)

**Signed off:** the user, 2026-12-20, when the change was put to them in plain words (each function's declaration and
row worked out when a call first asks for it, instead of the whole table built for every request): "Do the on demand";
and on finishing it, once measured: "Finish it if it really does give then performance benefit especially in wasm",
then "2.5% of 400ms compile is still pretty good win".

## The problem

A model built its declaration and implementation tables (`platform/DeclarationTable`, `platform/ImplementationTable`)
whole at its first typed call: every function the model's tables hold (3,096 in the 1,570-element benchmark model:
1,028 the catalog's, 2,068 the model's and the platform's Pure), each id spelled, each row decided. That cost every
request 6 to 11 ms (5.9 to 8.7 on the JVM, 8.3 to 10.8 in Chromium). A compile asks 72 rows, all the model's own; a
lambda that calls one model function asks one. No product code reads a model table's whole reports (its ids, its
duplicates, its dangling and conflicting registrations): the catalog's table, built once a process, is where the
census reads them.

## The rulings it rests on

The tenets' test (`docs/TENETS.md`): a lazy fact must not turn a compile-time guarantee into a run-time surprise. No
compile-time check read a model table's whole reports, and every row is decided by the same rule whenever it is asked,
so nothing is lost; the work only matters for the rows a call reaches. The user's rule for this program: no second
pipeline and no fallback, and nothing held between requests before the parser, the normalizer and the typer are fast.

## The approach

- **One rule for a row.** The row of a declaration is decided by one method (`ImplementationTable.decide`) from the
  registrations' rules (indexed by id and by name when a table is made, 0.08 ms on the JVM): the whole build calls it
  for every id, a table answered when asked for the id asked.
- **Two kinds of table.** A table built whole (`of`, `build`) is an immutable value, as on `main`; the catalog's
  declaration table is built once a process (`DeclarationTable.catalog()`) and the lowering's catalog-only table reads
  it. A model's table is answered when asked (`DeclarationTable.asked`, `ImplementationTable.asked`): an id's
  declaration, a name's overloads, an id's row, each worked out the first time and kept. A whole view of a model's
  table (`ids`, `size`, `duplicates`, `rows`, `dangling`, `conflicts`, `memberWalls`) builds its whole table once, by
  the same rule; nothing in the product asks one.
- **The same moment.** The whole table was built at the model's first typed call, so a function the index met later (a
  mapping's, written when the mapping is expanded on demand) was in neither table, and the inliner reads that absence.
  A table answered when asked answers as of the moment it was made: the index records the functions it meets after a
  table's first question (`ModelBuilder.functionsMet`), and nothing before one, so a request whose tables nobody asks
  pays nothing. The index's own order cannot serve: it keeps its functions by name and by id, not in the order it met
  them all, so "met before the moment" is not in it.

## What it will not do

- Not a cache: nothing is kept across requests; the catalog's declaration table is a constant of the process, as the
  lowering's catalog-only table already was.
- Not approach 3 of the typer's design (`docs/designs/2026-12-16-typer-hotspots.md`, on #325's branch), though it
  answers that page's open question (eager or on demand) the user's way: that page would delete a model's whole build,
  where this one keeps it behind the whole views, built only when asked.

## The proof

- Every answer is the whole table's over the same declarations (the catalog's, one per id, then the model's): held by
  `AskedTables` in the unit tests (hand-made tables and two compiled models, the moment included), by `NormBench
  verify-tables` on the benchmark model (3,096 ids, 2,645 names), and by the first audit's run over the repository's
  310 models (448,305 ids, none differing).
- Measured (`docs/records/compiler-perf-2026-12-19/`, "The function tables answered when asked"): in Chromium, as it
  lands, compile from JSON 1 to 2% faster and from text about 5% (the version before it: 2.6 and 2.7%), a lambda that
  calls a model function 2 to 4%, lite's `model/check` 1 to 6%; the routes that ask no table flat.

## Tier and landing

Tier 2 (`core/`). One PR, #398, with the homework record it measures in; the per-push lanes, no label.
