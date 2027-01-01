# Model-to-model over a JSON record with objects inside it (from 2026-12-24)

The design: `docs/designs/2026-12-23-parity-program.md`, part 4. The generator is `scripts/corpus/nested.py`; its services
are `stress::NJ_*` in `99-nested-services.pure`.

- **A shape** is what a mapping reads of the nested objects: an object, a list of them, two levels of them; a property
  computed in the child's set; a filter in the parent's line, in the child's `~filter` or in the root's, one of them two
  levels down; sizes; values flattened out of the objects, sorted, joined; the first of a list; a filter of the query.
  31 of them, and one more where two mappings of a chain each compute.
- **The records** leave an object out, say `null`, hold an empty list, leave a list out and hold a null. One record is
  there twice, and one list holds the same object twice.
- **Each is a graph fetch by four routes:** the JSON given as the service's test data; the connection's own; over a second
  mapping that copies the objects; beneath one. A chain reads its connection's JSON, and two more give it as test data.
  Where a test gives the data its connection holds another record, so an engine that read the wrong one would answer
  wrongly: legend-engine reads the test's, beneath a chain too.
- **Each is a projection too,** then kept by a value, sorted and cut, and counted by value, where the rows tell those
  apart: 115 services, one of them to a Relation.
- **The answers** are computed in the same file from the records and each line's own Python. A projection's rows are what
  legend-engine answers of the same projection over a relational source: a row for each value, and one where there is
  none.
- **On legend-engine** 123 of the 127 graph fetches answer the same. The other four filter in the query over a chain
  (F179). It refuses every projection over a JSON connection (F178), so no engine judges those 115. Their rows were
  checked another way: the same records as tables, and 15 of the projections (`One`, `One_Deep`, `Many`, `Many_Deep`;
  plain, kept, cut and counted) over a relational mapping. legend-engine answers the calculator's rows in all 15, an
  empty list in the middle of a list included.

**What lite does with them** (2026-12-24, DuckDB): refuses all 242. With #727 (2026-12-27) 232 of them are right.

| Tests | Cause |
|---|---|
| 124 | a line that reads a list of nested objects (`m5-m2m-transform-over-a-to-many`) |
| 98 | a line that reads a nested object, or a filter or a map in a line (`m5-m2m-transform`) |
| 13 | a projection two steps past a nested object |
| 2 | a query's filter through a model-to-model object (`m5-m2m-nested-set`) |
| 2 | a model-to-model object used as a whole value, in a query's filter over a chain |
| 2 | the test runner: a JSON document is taken for a runtime of one JSON connection, not for a chain of mappings |
| 1 | the first of a list fetched over a chain (`q-graph-fetch`) |

    before: features in scope 197: right in lite 190; pairs right in lite 1953 of 2004; tests 6793
    after:  features in scope 214: right in lite 190; pairs right in lite 1953 of 2080; tests 7035
