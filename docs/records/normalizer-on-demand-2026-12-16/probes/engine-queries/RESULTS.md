# Sixteen queries on each broken mapping: legend-engine and lite, run 2026-12-18

What happens when a query reads a mapping its compiler let through. The compile probes of `../three-compilers/`
(and three more written for this: `d14`, `d15`, a control) are each given a runtime and four people and two firms in
an in-memory H2 (`00_clean.pure` shows the seed: Ann, Bob and Cy are adults, Kid is filtered out), and asked the
sixteen queries of `requests.tsv`: projections of each property, a navigation, filters, a derived value, three graph
fetches.

- **legend-engine 4.145.0:** plan generation, then the plan run on H2 2.1.214, through the engine runner
  (`//tools/engine-runner:plan`'s classpath, a scratch main that asks each query in one JVM; not committed).
- **lite:** each query at legend-engine's door (`pure/v1`'s execute), in legend-engine's edition, on the build this
  record's section 12 describes as what stands (after the sixth audit of PR #336; a scratch runner, not
  committed), run on H2.

A committed test over legend-engine's recorded answers is the next change, not this one. Until then this table
cannot be run again from the repository: neither runner is committed, and legend-engine's answers to these 90
models are not kept as data (the 28 models of `../mapped-twice/` are, each answer in `engine-answers.tsv`).

## The cells: 90 models, 16 queries, legend-engine's edition

| cells | legend-engine | lite |
|---|---|---|
| 515 | answers | the same rows |
| 636 | fails | refuses |
| 161 | refuses the model when it compiles it | answers the query: it compiles eight of the thirteen models (the named gaps: `a4`, `r5`, `s4`, `s8`, `k1`, `d11`, a Binding's `c6`, `c7`), and its own compile refuses the other five (an M2M mapping's mistakes, `m2`, `m3`, `m4`, `m6`, `m7`), whose queries read another mapping |
| 43 | fails a graph fetch of a property no line maps | answers null (on `main` too) |
| 38 | fails its own graph fetch of an enumeration property whose stored code is not the value's name: a 200 whose body is a stack trace, on the correct model too | answers |
| 31 | answers | refuses: a property's type (`t1`, `t3`, `t6`, `r1`, `r3`, `r4`: 13); a join's or a line's refusal on its whole set (`t9`, `r9`: 13); an association mapping lite does not read (`a2`, `a6`, `a7`: 3); and `t2b`, a text column for an Integer property, which the database refuses when lite reads it as an Integer (2: on `main` too; legend-engine answers the text) |
| 13 | fails | answers: an Integer column for a String property, read as text (`t2`: 3, ruled); `a3`, `r7`, `s6` (6, among the fourteen places lite is looser than legend-pure); a join chain that names another table (`r2`: 1, below); a graph fetch through a class's property mapped twice (`d7`, `d14`, `d15`: 3, below) |
| 3 | answers | other rows: `d1` (2) and `d4` (1), below |

## What each side said, where it matters

| probe | the mapping | legend-engine | lite, legend-engine's edition |
|---|---|---|---|
| `s2` | `legal: FIRM.LEGAL, legal: FIRM.LEGAL` | compiles. A query not reading `legal` answers. One reading it: "Found 2 property mappings found for: "legal" in "w_Firm" in the mapping "w::M"" (`core/pure/router/store/builder.pure`: "DataType properties must have exactly one mapping per set") | compiles. A query not reading `legal` answers. One reading it is refused: "property 'legal' of 'w::Firm' has two mappings, and a property takes one". On `main` the last line answered |
| `d4` | `firm[f2]: @PersonFirm, firm[f2]: @PersonFirm` | compiles; one join: `left outer join FIRM ... on (root.FIRM_ID = firm_0.ID)`; Ann, Bob, Cy once each | compiles; a `UNION ALL` of two routes: Ann and Bob twice each. **Other rows, as on `main`: a known fault** (a class's property mapped twice is not refused at the query yet; `../mapped-twice/RESULTS.md`) |
| `d14`, `d15` | `firm[f2]: @PersonFirm, firm[f2]: @PersonFirmByAge`, and reversed | compiles; one join, either condition: `on (root.FIRM_ID = firm_0.ID or root.AGE = firm_0.ID)`, in the lines' order; the graph fetch fails | compiles; the projection answers the same rows on this seed, where no firm has an age for its id (with one that has, `../mapped-twice/`'s `y4`, the rows are the same too); the graph fetch answers. As on `main` |
| `d5` | `firm: @PersonFirm, firm[w_Firm]: @PersonFirm` | compiles; one join; answers | the same rows, as on `main` |
| `d7` | `firm(legal: PERSON.NAME), firm(legal: PERSON.NAME)` | compiles; the projection answers; the graph fetch fails ("Cannot cast a collection of size 2 ...") | answers both, the projection's rows the same. As on `main` |
| `d1` | `firm(legal: PERSON.NAME), firm: @PersonFirm` | compiles (legend-pure too); reads the embedded column: Ann, "Ann" | reads the join: Ann, "Acme". **Other rows, on `main` too** |
| `r2` | `firm: @PersonOther` where the class is mapped on FIRM | compiles; the database refuses its SQL (`other_0.LEGAL` not found) | joins FIRM and answers. On `main` too |
| `j1` | `~filter [w::DB] @Other \| [w::DB] Ys`, `Other` joining two tables that are not the set's | compiles; every query fails: "Join Other not correctly specified/mapped. It does not join to the target table PERSON" | compiles; every query on the class is refused (a join over tables that are not the set's is a gap) |
