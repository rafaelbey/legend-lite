// STORES LIVE IN THE TAB (docs/ONE_CONNECTION_DESK_2026_10_28.md step 5; docs/DUCKDB_LIVE_2026_10_25.md L1, L3): a
// runtime whose stores a source has made live in the tab's own DuckDB, or the deployment that lands them there -- their
// tables written as rows arrive (the Market data source, step 6; until it lands, the trading desk's simulator) -- has
// its grids follow the live engine: each grid its own reader, following what its views read, ticking when those rows
// change, resting while no sheet shows it. Any other runtime on the tab's DuckDB is planned and run as every grid is.
// The page's services keep which are live (services/browser.ts `live.serve`); this code is fetched when a source is
// served, never with the page.
//
// LAZY: a source served starts when a grid first reads its rows (or its own owner starts it): its model held, its tables
// made, its writer begun. Until then it is a name and a way to start.

import type { openLiveDuckDb } from '../../engine-client/src/doors/live-duckdb.ts';
import type { QueryEngine, RawTable } from '../../engine-client/src/query-engine.ts';
import type { Plan } from '../../engine-client/src/relation-type.ts';
import type { ResultTable } from '../../engine-client/src/result.ts';
import { measured } from '../../engine-client/src/timeline.ts';

/** A grid's reader of the live engine, as its door hands the engine. */
type DuckDbLiveReader = Awaited<ReturnType<Awaited<ReturnType<typeof openLiveDuckDb>>['live']['reader']>>;
import type { GridRows, LiveGrid, LiveRows } from './app/services.ts';
import type { Planner } from './cube.ts';
import { PlanThenRun } from './runner.ts';

/** A source's stores live in the tab, started: the model they are declared by, the planner of the queries on each place
 *  (`LiveSource.on`), and a reader of each. */
export interface LiveStarted {
  readonly model: string;
  planner(on: string): Planner;
  /** A reader of the live engine (engine-client's duckdb-live.ts): its own connection, what it follows its own. */
  reader(): Promise<DuckDbLiveReader>;
}

/** A source that makes stores live in the tab, and how it starts (once: its owner keeps it started). */
export interface LiveSource {
  /** Where its stores are read, each by its path: a runtime bound to them, the deployment that lands them. */
  readonly on: readonly string[];
  start(): Promise<LiveStarted>;
}

/** A query's rows on `source`'s live stores, run on `on` (one of the source's): planned by its planner, run by a reader
 *  of the live engine. */
export function liveRows(source: LiveSource, model: string, on: string): GridRows {
  /** Its planner, for a query over `model`: a model other than the one its stores are declared by is refused, by name,
   *  never run on them. */
  const held = async (): Promise<Planner> => {
    const s = await source.start();
    if (s.model !== model) throw new Error(`${on} is live in this tab over the model its source holds; this query's project names another model`);
    return s.planner(on);
  };
  /** The reader a source's one-off runs share (a grid's own rows have a reader each, `grid`). */
  let scratch: Promise<DuckDbLiveReader> | undefined;
  const shared = (): Promise<DuckDbLiveReader> => (scratch ??= source.start().then((s) => s.reader()));

  /** One grid's rows: its own reader, its views followed, a tick each time what they read changes. */
  const grid = (): LiveGrid => {
    // its reader opened when it is first asked for: a grid never read opens none
    let opened: Promise<DuckDbLiveReader> | undefined;
    const own = (): Promise<DuckDbLiveReader> => (opened ??= source.start().then((s) => s.reader()));
    let stop: (() => void) | undefined;
    let closed = false;
    const rows: LiveRows = {
      viewed: (epoch) => {
        void own().then((r) => r.follow(epoch)).catch((e: unknown) => console.warn('a live grid could not follow its view', e));
      },
      onChange: (grid) => {
        void own().then((r) => {
          if (closed) return;
          stop?.();
          stop = r.onLive((e) => {
            if (e.failed !== undefined) {
              console.warn('a live grid will not tick', e.failed);
              return;
            }
            const ticked = grid.tick();
            // its sheet not shown: nothing followed until it is -- the app runs the grid when a sheet shows it, and its
            // view followed then (the tab's one DuckDB runs no hidden sheet's grids at an emit)
            if (ticked === undefined) {
              r.rest();
              return;
            }
            // a tick on the browser's timeline: from its rows to the grid painted again with them
            void ticked.then(() => requestAnimationFrame(() => measured('tick', e.since)));
          });
        }, () => undefined);
      },
      close: () => {
        closed = true;
        stop?.();
        void opened?.then((r) => r.close(), () => undefined);
      },
    };
    return { runner: new PlanThenRun(later(held), new LaterEngine('duckdb-live', own)), rows };
  };

  return { runner: new PlanThenRun(later(held), new LaterEngine('duckdb-live', shared)), live: grid };
}

/** A planner whose module is had later: each question waits for it. */
function later(planner: () => Promise<Planner>): Planner {
  return {
    plan: async (query, signal) => (await planner()).plan(query, signal),
    relationType: async (query, signal) => (await planner()).relationType(query, signal),
    parse: async (text, signal) => (await planner()).parse(text, signal),
    print: async (query, style, signal) => (await planner()).print(query, style, signal),
  };
}

/** An engine of the tab's DuckDB opened when first asked to run (a live source's reader, a history): each run waits for
 *  it. Closing it is its owner's: a runner's engine is never closed by the runner. */
export class LaterEngine implements QueryEngine {
  readonly name: string;
  readonly #open: () => Promise<Pick<QueryEngine, 'execute' | 'stream' | 'run'>>;

  constructor(name: string, open: () => Promise<Pick<QueryEngine, 'execute' | 'stream' | 'run'>>) {
    this.name = name;
    this.#open = open;
  }

  async execute(plan: Plan, epoch: number, signal?: AbortSignal): Promise<ResultTable> {
    return (await this.#open()).execute(plan, epoch, signal);
  }

  async stream(plan: Plan, epoch: number, onChunk: (chunk: ResultTable) => void, signal?: AbortSignal): Promise<void> {
    return (await this.#open()).stream(plan, epoch, onChunk, signal);
  }

  async run(...args: Parameters<QueryEngine['run']>): Promise<RawTable> {
    return (await this.#open()).run(...args);
  }

  async close(): Promise<void> {
    // the reader's owner closes it
  }
}
