# A grid's base on Deephaven: one identity for every grid over it (2026-12-17)

> **Superseded** (2026-12-20) by [the phase 5 design](2026-12-18-deephaven-landing-phase-5.md): a grid's base is a relation `let`, kept in the session on Deephaven.

**Signed off:** Not yet signed off. (The user, 2026-12-17: "3 okay", to its staying unsigned until phase 5; it is
brought back to them before that phase's build starts.)

Spike 3 of the Deephaven landing plan's phase 0 (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`, phase 5: shared
datasets). **It is a design and a gate, not a measurement:** see "What phase 0 did not measure".

## The problem

A grid's base is its source and its leaf-level calculated columns, the part every query of the grid starts from. On
Deephaven a followed result recomputes its joins and calculated columns on every tick, so the base should be made once
on the server and read by every query, grid and chart over it.

"Made once" only works if every one of those queries plans **the identical base**: the session keeps a table by a name
derived from its bytes, and makes it only if it does not hold that name. Bytes that differ by one alias mean a second
table, ticking beside the first, and the sharing is silently lost. Today the base is read inline (the interim of the
run-side design's §10.2), and the cube and board lanes fail their base checks by design.

## The rulings it rests on

- The user, 2026-11-16 (`docs/DEEPHAVEN_RUN_SIDE_2026_11_16.md` §5 and §13): "a grid's base written as a `let`, the
  planner's, kept as a step on Deephaven"; "every kept table is a planned step"; a session table named by its
  definition's hash, with the verbs create if it does not exist and drop.
- The landing plan's phase 5: a grid's base kept once on the server and read by every grid over it.
- It changes no ruling. It says how the ruled base sits in `main`'s plan, and what holds the identity.

## The approach

1. **DataCube writes the base as a `let`**, as ruled: `{| let base = <the base>; <the query, reading $base> }`. It is
   ordinary Pure. On a SQL database the `let` is spliced as every query `let` is, so DuckDB's SQL does not change.
2. **One fact of the database decides, never the query:** does a table it makes from a query keep itself current as its
   sources change? Deephaven's does. On such a database the planner plans a relation `let` as a **statement of its own,
   planned alone**: from the `let`'s own value and the `let`s before it, and nothing of what reads it.
3. **In the plan** this needs no new kind of node (the statement design,
   `2026-12-17-deephaven-statement-request.md`): the plan's root is a sequence; the base is an effect step whose
   statement carries its request; the answer's request gains `reads`, the places where a session writes the number it
   holds each kept table under, each named by that table's identity.
4. **The identity** of a kept table is SHA-256 over its request's bytes with every place zeroed, and the identities of
   the kept tables it reads. A session makes the table unless it holds that identity, and lets it go when nothing reads
   it; both are the session's requests, declared on the target.

## Why the identity is the same in every grid

Because the base is planned alone, three things could still make two plans of one base differ. Each is closed by the
design and pinned by the guard below.

| What could differ | Why it does not |
|---|---|
| The text DataCube writes for the base | One function writes it (`sourceWithDerived`), from the grid's source and calculated columns only: never from the gesture |
| What the reader needs (a pruned column, a filter pushed down, a shared alias counter) | The base's statement is prepared and lowered before, and without, the statement that reads it |
| The order things are written in | The planner and the dialect are deterministic (goal G10) |

The cost, accepted as ruled: a base holds every column of the grid's base, not only those a given query reads, as the
base did before the interim.

## The proof: a gate, before anything is built on it

Phase 5's first commit is the guard test, and nothing else of phase 5 is built until it passes:

- For each query shape of the cube lane (the tree's levels, a pivot's two queries, a filter's values, the row count, a
  window, a chart, a page filter), plan it on Deephaven with the base as a `let`, and assert that the base step's
  bytes, and so its identity, are the same in every one.
- Two grids over one base plan one identity; a base with one more calculated column plans another.
- Then the cost is measured on the same gestures, with the base a table of its own (the run-side design's H5: a filter
  measured 70 ms slower in November, inside its 250 ms budget). A worse number stops the build and comes back to the
  user.

## What phase 0 did not measure

Measuring identity needs the kept `let` built on today's tree, which is phase 5's first package. The earlier attempt
(branch `claude/deephaven-kept-let-wip`) was written before `main`'s lean SQL changed how a `let` is planned, and was
never compiled. So this page argues the identity from how the statement is planned and commits to the guard as the
gate; it does not claim a measured result.

## What it will not do

It keeps no table the query did not name by a `let` (the run-side design's §5.4: no guessing what is shared), and it
gives a SQL database no kept table (a copy there is frozen, not current).

## Tier and landing

Tier 2 (`core/`, the planner). Phase 5, after the statement's request (phase 2) and DataCube on Deephaven (phase 3). The interim inline base
(`datacube/src/server-base.ts`) and its model fragment are deleted in the same phase, and the cube and board lanes'
base checks join the lane every pull request runs.
