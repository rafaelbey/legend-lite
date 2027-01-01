# While lite plans, it visits each part of a program once (2026-12-22)

**Signed off:** the user, 2026-12-22: "Yes do both now if they don't conflict with the library work - let's keep
moving", to "should I start on the planning fix and `erf` now, and send the library session the order?" The fix was put
to them as: lite "re-reads shared parts of a program hundreds of times", and fixing it left the SQL "identical". Three
shapes were found since whose SQL gets shorter (*What it gives*).

## The problem

Lite takes longer to plan two of the pricing programs than DuckDB takes to run them on four threads: 2.9 s for the
swaps' deltas, 4.8 s for the scenarios (`docs/records/pricing-2026-12-20/spikes/`, its `BUGS.md` 25).

The inliner puts a `let`'s value in the place of each of its reads. It puts the same object there, so the typed program
is a graph, not a tree. About twenty of the planner's passes walked it as a tree: at each read they went through the
value again. Lets that read lets multiply. The deltas' program has 5,669 nodes, and each of those passes made 2.1 million
visits. Fourteen lets, each reading the one before it twice, took 0.9 s; every further one doubles that.

Which passes a program meets depends on its shape. A function's body adds seven, a class query one, and a parameter one:
the pass that renames a lambda's variable spelled like it. The pricing library's first program is some 35 lets in
functions, with a class query joined at the end. It did not plan in two minutes.

## The rulings it rests on

- **Call by value:** a Pure `let` binds one value ("lets bind eagerly, as Pure does", 2026-11-12). Visiting it once is
  its meaning.
- **A relation read twice is lowered once** (`lowering.SharedRelations`, 2026-11-04). This is the same rule for the
  passes before it.
- **The north star:** demand-driven work.

## The approach

1. **The typed tree gives every pass three walks that visit a node once** (`TypedSpec`): `anyNode` finds one, `eachNode`
   visits them all, `rewriteNodes` rewrites them. What a shared node is rewritten to stands at each of its reads, so it
   is shared still.
2. **`FreeVars` works each node's free variables out once,** from the bottom up. A walk from the top cannot: what is
   free at a node depends on the way down to it.
3. **Every pass that a query over tables goes through uses them,** or keeps the nodes it has met where it stops early:
   the inliner's, a function's body and a parameter's among them; the resolver's, a class query's among them; the
   planner's checks; and the lowering's look at raw grids.

The inliner, what is shared, and the lowering are as they were.

## What it gives

Planned the fourth time in one process. Lite writes the same SQL for all ten pricing programs, byte for byte.

| Program | Nodes | Before | After |
|---|---|---|---|
| Swaps | 4,034 | 0.3 s | 0.1 s |
| Their deltas | 5,669 | 2.9 s | 0.2 s |
| Them under 89 scenarios | 12,620 | 4.8 s | 0.4 s |
| Eighty lets, each reading the one before it twice | | never ends | 0.1 s |
| Forty such lets in a function, under a parameter, or joined to a class query | | never ends | 0.1 s |

The seven other programs also plan faster, by 13 to 57%.

**Three shapes also get shorter SQL.** Where a pass rebuilt a let at each of its reads, lite no longer saw one relation
read twice, so it wrote the relation out at each. Now it writes it once, as it does every other let.

| Shape | Before | After |
|---|---|---|
| A step of a function that compares a `Date` | written at each read | written once |
| Twelve lets, under a parameter named like a lambda's variable | 655,903 characters | 1,850 |
| Twelve lets in a function generic over its relation | 2,024,336 characters | 2,942 |

## What it will not do

- **Change an answer, or make any SQL longer.** A test that shows either is a defect of this change.
- **Change the passes of a graph fetch or an association join.** They walk a class query's chain, and are measured when
  one is slow.
- **Change the two passes that still go through a shared part at each read.** The lowering works through a formula's
  every path: sixteen lets of a number, each read twice, take 2.1 s. The inliner does so for a generic function's lets:
  sixteen take 0.5 s. What each writes for a part depends on where it stands, so each needs a design of its own.
- **Shorten SQL that itself doubles.** A `let` over a class query is resolved again at each read, and one read inside a
  filter is written at each read. Twelve such lets came to 1.1 million and 385,000 characters. Fixing that changes SQL,
  so it is a design of its own.

## The proof

- `SharedNodeWalksTest` and `FreeVarsTest` count the visits on sixty values, each reading the one before it twice.
- `LetSharingTest` plans forty lets that each read the one before it twice (joined, grouped, windowed and in a union) on
  DuckDB, H2 and SQLite: in the query, in a function over a table and over written rows, joined to a class query, and
  under a parameter. Eight of the passes were put back as they were, one at a time: it fails each time and names the
  cause.
- Every lane a PR runs, with no answer moved and no SQL pin risen.

## Tier and landing

Tier 2 (`core/`). One PR, with its review.
