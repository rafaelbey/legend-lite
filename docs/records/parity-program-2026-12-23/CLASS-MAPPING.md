# How a class is mapped, crossed with what a query asks of it (from 2026-12-24)

The design: `docs/designs/2026-12-23-parity-program.md`, part 4: how a class is mapped, and MFT's grid of a mapping
feature against a query feature. The generator is `scripts/corpus/classmap.py`; its services are `stress::CM_*` in
`99-classmap-services.pure`, and their rows are with the rest of the corpus's (`bazel run //scripts/corpus:parity`).

- **A model is ten choices:** what the class is read from, how many mappings it has, what its mapping extends, which
  mapping it is written in, how the property asked for is mapped, the mapping's own filter and grouping, its dates;
  then which objects are asked for, what is done to the rows, and the answer's form (a TDS, a Relation, a graph fetch).
  The models are the fewest found that hold every pair of choices the grammar can write together, and every three of
  the number of mappings, `extends`, the place and what is asked, and of a query's own steps. What cannot be written,
  and why, is the table `RULES`; what can be written and answers nothing is `UNHELD`. The generator fails on a
  combination it finds no model of that neither explains.
- **The answers** come from the calculator in the same file, which computes a model's rows from its choices and the
  tables, and never reads the Pure it writes. `oracle.py` could not: it reads one mapping a class.
- **On legend-engine** 248 of the 262 answer the same. The other 14 are one small model of each shape it fails, F96 to
  F108 in `docs/UPSTREAM_FINDINGS.md` (`FINDINGS`), which the other models leave out.
- **A name says what is special:** `CM_Union_Split_Chained_Absent_Cut_Graph` is a union, its parts in an included
  mapping, a column through two joins, the objects that lack it, sorted and cut, fetched as a graph.

One model alone, a file either engine runs:

    python3 scripts/corpus/classmap.py CM_Case_Distinct > one.pure

**What lite does with them** (2026-12-24, DuckDB): 247 right, 3 wrong, 12 refused. Before they were committed 9,900 more
were run on lite alone, and the smallest of each cause they showed is kept in `KEPT`. The one wrong answer where
legend-engine is right: under `~distinct`, a property computed from a column is kept distinct by the column.

**Not in it yet:** `Otherwise` (F13), a cross-store association over two databases, a model-to-model merge (F86) and row
explosion, a service's parameters, a pivot, an as-of join.

## The pair matrix, widened to every feature

A pair is two features one test reaches. Until this change it counted 41 constructs; it counts all of `features.tsv` now.

- `executed.by_service` asks `executed.py`'s own predicates of each service alone, so a row names every feature its test
  reaches, with no second definition of any.
- The deep-stack services (`deepstack.py`, 2,562 of them) were in no scoreboard: `all_specs` left them out.
- A construct a property is mapped with counts where a query reads that property, not wherever its class is read.

    before (main):  features in scope 148: right in lite 141; pairs right in lite 376 of 382; tests 6531
    after:          features in scope 197: right in lite 190; pairs right in lite 1953 of 2004; tests 6793
