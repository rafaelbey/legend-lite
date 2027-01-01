# 2026-12-23 — the reference lane re-blessed: a `from()`'s runtime kept as written until it is inlined (59 more calls seen)

Branch `claude/optimistic-clarke-4jpkaz` (PR #469). `//spec:update_reference_lane_test` moved, and every moved line has
one cause: where a `from()`'s runtime is a value that may hold a model connection, the typed tree now keeps that value
(`TypedFrom.runtimeValue`), until the inliner has read its connections. Any call may hold one until its function stands
inlined, so a runtime a helper answers is kept whichever helper it is. Until now the type checker read the value and
dropped it, so the calls written inside it were in no typed tree. No node that was there has gone.

| line | was | now | cause |
|---|---|---|---|
| AGREE | 80,603 | 80,657 | 54 of those calls, typed as the reference types them |
| ABSENT | 81,328 | 81,274 | the same 54, of twelve functions that answer a runtime; none of the twelve is absent anywhere now |
| EXTRA | 18,534 | 18,539 | one `plus`, the `'data:application/json,' + $sourceFirms` of `chainWithFilter`'s runtime, and four `getConnection`, the connections those runtimes are given |
