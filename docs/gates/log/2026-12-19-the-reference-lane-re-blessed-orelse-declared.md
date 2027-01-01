# 2026-12-19 — the reference lane re-blessed once: `orElse` is the platform's declaration (five counts move by one; two spec ratchets with them)

Branch `claude/orelse-engine-handler`. `//spec:update_reference_lane_test` moved, and every moved number has one
cause: lite declares `meta::pure::functions::lang::orElse<T>(maybe:T[0..1], dflt:T[1]):T[1]`
(`Pure.OR_ELSE__T_0_1__T_1`, verbatim from legend-engine's `core/pure/corefunctions/langExtension.pure:25`), with one
rule, the `coalesce` its body is upstream. In this lane's world the function was upstream's own bodied one, loaded
from the pinned sources; a function the platform declares is called by its rule, never by its body
(`ImplementationTable`), so that one body is no longer one of ours.

| line | was | now | cause |
|---|---|---|---|
| our functions | 16,426 | 16,425 | upstream's bodied `orElse` is the platform's declaration |
| our bodies typed | 17,544 | 17,543 | its body is not typed |
| functions in both | 11,938 | 11,937 | the same function |
| reference only | 442 | 443 | the same function, counted as the reference's alone |
| AGREE | 80,092 | 80,091 | the one call in its body (`coalesce`) is no longer paired |

No other line moved: the failed bodies stay 967, and the calls of `orElse` in other bodies (`EXTRA
meta::pure::functions::lang::orElse 3`, `ABSENT orElse 1`) are as they were. The spec ratchets move with it
(`bazel run //spec:update_ratchets`): `engine.handlers.undeclared` 142 -> 141 and `implementation.kinds.Intrinsic`
848 -> 849.

No answer moves for a user's query in this lane (it measures the type-checker's calls). What moves for a user is
outside it: a model that calls `orElse` compiles (`OrElseTest`; `docs/UPSTREAM_FINDINGS.md`, F7).
