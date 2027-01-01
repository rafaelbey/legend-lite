# A list holds no empty (no corpus test)

Found while writing the store's array functions (`array-functions.md`). A Pure list holds no empty, and lite's SQL list
has a NULL where a mapped function answered nothing.

**What was wrong.** `first`, `last`, `init`, `tail`, `drop`, `take`, `slice`, `isEmpty` and `isNotEmpty` read
that NULL as an element: over hops `b`, `a` and an absent one, `last()` was empty and Pure's is `a`. `size`, `indexOf`
and `map` were right.

**What changed.** Each reads its list through one helper, `CollectionLanes.withoutEmptySlots`, which drops the NULLs where
the query's text shows the list is built with some; no other statement grows. It now sees them through a `sort`,
`sortBy`, `reverse`, `concatenate`, `add`, `distinct` and `removeDuplicates`, and a `map` that answers lists. On SQLite,
where a list of Variants holds an absent one as a JSON null, that null is dropped too.

**What is left,** each a longer statement, which the SQL size pins do not allow without the owner's word:

- `fold` over a mapped list: `items->map(i|$i->get('price')->to(@Integer))->fold({p, sum|$sum + $p}, 0)` is null when
  one item has no price. 38 characters a statement on DuckDB.
- A null written in a document's array and read as values (`[1, null]->toMany(@Integer)`) is an element to these nine
  and to `fold`. On BigQuery's `extend` family, 15,223 characters to 16,495.

**Tests.** `ListWithoutEmptyIntegrationTest`.
