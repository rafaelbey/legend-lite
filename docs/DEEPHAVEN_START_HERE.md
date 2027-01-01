# Deephaven in legend-lite: start here

## What it is to lite

Deephaven is a database a user brings at run time: a connection to a Deephaven server, like any other. Lite plans a
query as Deephaven's own statements and reads the rows back; the server is the user's, never shipped by lite.

The server under `tools/deephaven` is **test input only**: the pinned Deephaven Community server the real-server tests
start. It is under the Deephaven Community License, not lite's licence; nothing of it ships in a product artifact.

## Where to read next

- `docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md`: the six phases, what landed and how (its close-out is at the end).
- `docs/DEEPHAVEN_RUN_SIDE_2026_11_16.md`: the run side, how a plan reaches the server and its rows come back.
- The phase designs in `docs/designs/` whose names contain "deephaven": the answer loader, the statement request,
  the base identity (superseded), and landing phases 1 to 5. Phase 6 is the Lakehouse end to end, on Deephaven and the
  other databases: `docs/designs/2026-12-22-lakehouse-end-to-end.md`.

## The demos

`datacube/demo/deephaven/`: the market demo (`market/`), the board (`board.html`), the cube (`cube.html`), the
positions page, and the trading desk. They talk to a Deephaven server from the browser tab.

## The real-server tests

The `//gates:deephaven` group in `gates/BUILD.bazel` starts the pinned Deephaven Community server and runs the corpus,
the board, the cube and the desk against it. It is in the every-PR lanes.

## The old branch

The records written on `claude/deephaven-3-browser` (PR #204) are history: the plans and studies of 2026-10 to
2026-12, the handoff, the inventory, and the landing ledger under `docs/records/deephaven-landing-ledger/`. Read them
for why, never for what is on `main`; the landing plan says what is.
