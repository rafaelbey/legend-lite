# A ~distinct set was distinct by the wrong things (a wrong answer)

**What named it.** `CM_Case_Distinct`, of the class-mapping generator: `~distinct` over `case(equal(KIND, 'E'), 'staff',
'other')`. Lite answered 7 rows, legend-engine and the calculator 6. No row of the corpus had it.

**What was wrong.** The set was distinct by the columns its expressions read, so two rows that compute one value stayed two.
And a join no query read was dropped with its key, so rows that differ by the key became one.

**The rule** (legend-engine 4.145.0, asked for each shape in the tests). A `~distinct` set is distinct, whatever the
query reads, by:

- its columns, and the values its expressions compute: a value computed through a join counts as its value, and the join
  gives no key;
- the main table's columns its own joins start from: a joined property's, each route's of a property routed to several
  sets, and an association's line written from the set, which is the set's line;
- an enumeration by its code: two codes of one value are two rows.

A join only the `~filter` reads keeps rows and gives no key.

**What changed.** The values are computed beneath the distinct and read back above it. The keys are those of the
set's own lines, taken where the lines' joins are written (not from every join the set's function happens to make), with
each route's and each association line's; the resolver counts a joined table's columns only for a join the set names.

**What is refused more.** A set one of whose lines lite cannot compute is refused at every query of it, not only where the
line is read: without the value, which rows are one is not known.

**The owner's ruling** (2026-12-24, "Yes, both (Recommended)", passed on by the coordinating session): the refusal
above stands, and the SQL size pins of upstream's `distinct` family rise by the keys the rule adds, 6051 to 6159
characters on DuckDB and 7516 to 7630 on H2 (`spec/src/test/resources/rcorpus/lean-sql-baseline.tsv`).

**What is left, as on `main`.** Legend-engine refuses every graph fetch of such a set ("Store distinct not allowed in
graph fetch flow"); lite answers one (register: distinct-set-graph-fetch). A line of an embedded or inlined mapping:
legend-engine cannot run a query that reads it and leaves an embedded join out of what the set is distinct by (finding
F141); lite counts it and answers (register: distinct-embedded-line). A projection through a property routed to a
union's members answers other rows than legend-engine's (9 for 15 on the test's model): that is the union's navigation,
not the distinct.

**Tests.** `DistinctMappingIntegrationTest`, each answer legend-engine's but the embedded and inlined lines', which it
cannot run. `MappingNormalizerTest` expects the join's key beside its slot.
