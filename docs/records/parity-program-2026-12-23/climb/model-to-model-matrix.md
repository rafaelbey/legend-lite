# The model-to-model matrix (212 new services)

**What was missing.** The corpus had 34 model-to-model services, each a feature by itself; none crossed how a property is
computed with how it is used, which set it comes from and how that set is reached.

**What it is.** `scripts/corpus/m2m_cross.py`: 17 ways of computing a property (a copy, a condition, a function of
yours, a value through a link, a count, a sum, an enumeration, a constant) by 15 uses (projected, computed on, filtered
six ways, grouped, totalled, sorted, distinct, fetched as a graph), over six shapes of Pure set (plain, two with a
`~filter`, a union, routed by set id, included), reached as itself, through its own source, through a to-one link and
through a to-many one, one or two Pure mappings deep. The services cover every pair of those choices, and the answers
are the corpus's own calculator's.

**Legend-engine 4.145.0.** 104 of the 212 pass. Each of the other 108 has one cause in `quarantine.py`: 33 are unions
over a chain (F86), 24 a nested set's `~filter` (F160, new), 15 a count or a sum in a transform (F162, new), 13 `size()` over
a filtered to-many end (F43), 13 a value computed on an object that is not there (F8, F54, F68), 4 a sum of nothing (F82), 2
a filter through a link to a filtered class (F161, new), 2 a source's derived property in a graph (F84), and one each of F87 and
F163 (new). 31 of the 108 are wrong answers with no error.

**Lite.** 39 pass, 173 are refused by name, none is wrong. The refusals are of three kinds: a projection through a
model-to-model property over an association of its source (the to-many `views` among them), a transform that navigates
or calls a function inside an expression, and a graph fetch's children reached so. One change closes them: a query over
a mapped class planned as a query over its source (`docs/designs/2026-12-23-model-to-model-as-source-queries.md`).
