# 2026-12-17 — the reference lane re-blessed: a column mapped to a user-declared primitive types

PR #333, the normalizer on demand's step 2 fidelity (`docs/designs/2026-12-16-normalizer-on-demand.md`, step 2,
amended 2026-12-17; `docs/records/normalizer-on-demand-2026-12-16/STEP2.md`, step 3). `//spec:update_reference_lane_test`
moved by one body, which now types.

legend-engine's core_relational Pure, which legend-pure compiles, maps an INT column to a property of a
user-declared primitive
(`Interaction_ExtendedPrimitives.id : ExtendedString[1]`, `Primitive ExtendedString extends String`,
`relationalSetUp.pure:885`). Lite converted a column to a platform primitive property's type and not to a declared
one's, so the class function read the column as an Integer where the property is a String and failed ("expected String,
got Integer"). `DeclaredCoercions.declaredPlatformKind` now reads a declared primitive as the platform primitive it is
based on, as the type-checker reads it, and the column is cast to its base's text, as a plain String property's column
is.

| line | was | now | cause |
|---|---|---|---|
| our bodies FAILED | 969 | 968 | `simpleRelationalMapping$class$...Interaction_ExtendedPrimitives` types |

**2026-12-19, merged onto `main`:** `main`'s own count had moved from 969 to 968 in between, by another change's
body (`38783b6ec5`, a name lite invented yielding to a function of the name), so on the merged tree this change's
one body takes the line from 968 to 967, re-blessed again (`bazel run //spec:update_reference_lane`). The same one
line of the list is gone and no other line moved.

No other line moved. The manifest census of the same world (`//spec:manifest_world_census`, its core_relational
report, run at the PR's head) counts 934 failing bodies, under its ceiling of 935 (PR #323's count), and that class
function is not among them. On the merged tree (2026-12-19) it counts 925, `main`'s other changes having
moved it, and that class function is still not among them.
