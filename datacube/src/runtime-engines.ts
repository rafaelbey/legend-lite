// WHERE A GRID'S ROWS RUN, by its runtime's connections (docs/ONE_CONNECTION_DESK_2026_10_28.md step 5): from a
// model's elements, what each of its runtimes runs on (runtime-connections.ts `runtimesOf`) -- a Deephaven server's
// runtime there, each grid its own reader (deephaven-grids.ts); one a source has made live in this tab on the live
// engine (live-in-tab.ts); a deployment that keeps history alone on its history in the tab's DuckDB (engine-client's
// doors/history.ts); one on a database outside the page by the road the page has to it (`roadTo`); any other on the tab's DuckDB, as the page plans and runs every grid (services/browser.ts).
// This code is a chunk of its own, fetched with the first model the page reads; the Deephaven grids' code is fetched
// when a model read names a server -- code, not work: a server is signed in to when a grid first reads its rows.

import type { GridRows, Roads } from './app/services.ts';
import type { DeephavenGrids, DeephavenGridsOptions } from './deephaven-grids.ts';
import type { HistoryDoor } from '../../engine-client/src/doors/history.ts';
import type { LiteRuns } from '../../engine-client/src/doors/runs.ts';
import type { QueryEngine } from '../../engine-client/src/query-engine.ts';
import { lazily } from './lazily.ts';
import { LaterEngine, liveRows, type LiveSource } from './live-in-tab.ts';
import type { ModelOptions } from './planner.ts';
import { runtimesOf } from './runtime-connections.ts';
import { roadTo, type Road } from './roads.ts';
import type { RoadGrids } from './road-grids.ts';
import type { PageWarehouses, WarehouseGrids } from './warehouse-grids.ts';

export interface RuntimeEnginesOptions extends DeephavenGridsOptions {
  /** The runtimes and deployments sources have made live in this tab (services/browser.ts `live.serve`), by their
   *  path. */
  readonly served: ReadonlyMap<string, LiveSource>;
  /** The Deephaven grids' code, fetched (the page's own fetch of a part: lazily.ts). */
  readonly deephaven: () => Promise<typeof import('./deephaven-grids.ts')>;
  /** The histories the tab's DuckDB keeps, their code fetched when one is first read. */
  readonly histories: () => Promise<HistoryDoor>;
  /** What the page's settings say of its way to a database outside it. */
  readonly roads: Roads;
  readonly warehouse: PageWarehouses;
}

/** A model's runtimes and deployments, read. One the model does not declare, or that cannot run (runtime-connections.ts), is
 *  refused by name, and so is a deployment of this tab's that nothing here loads. */
export interface ModelEngines {
  /** A grid's rows where its runtime runs elsewhere than on the tab's DuckDB; the engine alone where the page plans them and
   *  a database of their own in that DuckDB runs them (a history); undefined where the tab's own connection does. */
  rows(model: string, runtime: string, how?: ModelOptions):
    Extract<GridRows, { readonly runner: object }> | { readonly engine: QueryEngine; readonly runner?: undefined; readonly live?: undefined } | undefined;
  /** What runs on `deployment`, where its rows are; undefined where the page runs none of its commands there. */
  runs(model: string, deployment: string): Promise<LiteRuns | undefined>;
}

export class RuntimeEngines {
  readonly #o: RuntimeEnginesOptions;
  #code: Promise<DeephavenGrids> | undefined;
  #grids: DeephavenGrids | undefined;
  /** What each database outside the page is reached by, its code fetched when a model on it is first read. */
  readonly #roads = new Map<string, Promise<RoadGrids | WarehouseGrids>>();
  /** One engine a history, by its deployment and its model's text, so grids on it are known to share it. */
  readonly #histories = new Map<string, Map<string, QueryEngine>>();

  constructor(o: RuntimeEnginesOptions) {
    this.#o = o;
  }

  /** What each runtime and deployment of a model with these `elements` runs on; the Deephaven grids' code fetched where
   *  one runs there.
   *  A fetch that fails refuses those runtimes' grids alone, as `runtimesOf` keeps a refusal per runtime, and the next
   *  read fetches it again (PR #354's audit, nit 3). The tab keeps the read of the model it read latest
   *  (services/browser.ts `tabEngines`), so that model's Deephaven grids stay refused until the page reads another
   *  model or is loaded again: a page whose own site failed to serve a chunk (PR #354's second audit, nit 1). */
  async read(elements: readonly unknown[]): Promise<ModelEngines> {
    const runtimes = runtimesOf(elements);
    let unfetched: Error | undefined;
    if ([...runtimes.values()].some((on) => !(on instanceof Error) && on.engine.kind === 'deephaven')) {
      await this.#deephaven().catch((e: unknown) => {
        unfetched = new Error(`the Deephaven grids' code was not fetched: ${e instanceof Error ? e.message : String(e)}`);
      });
    }
    // each database outside the page, by its road: its code, or why there is none
    const roads = new Map<string, RoadGrids | WarehouseGrids | Error>();
    for (const on of runtimes.values()) {
      if (on instanceof Error || on.engine.kind !== 'reached' || roads.has(on.engine.database)) continue;
      const { by, why } = roadTo(on.engine.database, this.#o.roads);
      const { database } = on.engine;
      roads.set(database, why !== undefined ? new Error(why) : await this.#road(database, by).catch((e: unknown) =>
        new Error(`the code that reads ${database} was not fetched: ${e instanceof Error ? e.message : String(e)}`)));
    }
    const by = (database: string): RoadGrids | WarehouseGrids => {
      const road = roads.get(database)!;
      if (road instanceof Error) throw road;
      return road;
    };
    const runs: ModelEngines['runs'] = async (model, deployment) => {
      const on = runtimes.get(deployment);
      if (on === undefined || on instanceof Error || on.engine.kind !== 'reached') return (await this.#o.histories()).runs(model, deployment);
      const road = by(on.engine.database);
      return 'runs' in road ? road.runs : undefined;
    };
    const rows: ModelEngines['rows'] = (model, runtime, how) => {
      const on = runtimes.get(runtime);
      if (on === undefined) throw new Error(`the model declares no runtime or deployment ${runtime}`);
      if (on instanceof Error) throw on;
      if (on.engine.kind === 'deephaven') {
        if (this.#grids === undefined) {
          throw unfetched ?? new Error('unreachable: a model naming a Deephaven server fetches its grids\' code as it is read');
        }
        return this.#grids.rows(on.engine.server, model, runtime);
      }
      if (on.engine.kind === 'reached') {
        const { database, name } = on.engine;
        const road = by(database);
        if ('runs' in road) return road.rows(database, model, runtime, how);
        if (name === undefined) throw new Error(`${runtime} names no one ${database} database by its name, which lite's warehouse knows it by`);
        return road.rows(database, name, model, runtime, how);
      }
      const source = this.#o.served.get(runtime);
      if (source !== undefined) return liveRows(source, model, runtime);
      if (on.loads === 'history') return { engine: this.#history(model, runtime) };
      if (on.loads === 'live') throw new Error(`the deployment ${runtime} lands its tables in this tab, and nothing here loads them`);
      return undefined;
    };
    return { rows, runs };
  }

  #history(model: string, deployment: string): QueryEngine {
    let of = this.#histories.get(deployment);
    if (of === undefined) this.#histories.set(deployment, of = new Map());
    let engine = of.get(model);
    if (engine === undefined) {
      engine = new LaterEngine('duckdb', async () => (await (await this.#o.histories()).of(model, deployment)).queries);
      of.set(model, engine);
    }
    return engine;
  }

  #road(database: string, by: NonNullable<Road['by']>): Promise<RoadGrids | WarehouseGrids> {
    const { module, roads, warehouse } = this.#o;
    let code = this.#roads.get(database);
    if (code === undefined) {
      code = lazily(() => import('./outside-grids.ts')).then((m) => (by === 'server' ? m.serverGrids(module, roads.legendLite, database, roads.signIn[database])
        : by === 'direct' ? m.snowflakeGrids(module, roads.signIn[database]) : new m.WarehouseGrids(module, warehouse, roads.warehouse)));
      this.#roads.set(database, code);
      code.catch(() => { this.#roads.delete(database); });
    }
    return code;
  }

  #deephaven(): Promise<DeephavenGrids> {
    const code = (this.#code ??= this.#o.deephaven().then((m) => {
      this.#grids = new m.DeephavenGrids(this.#o);
      return this.#grids;
    }));
    code.catch(() => { if (this.#code === code) this.#code = undefined; });
    return code;
  }
}
