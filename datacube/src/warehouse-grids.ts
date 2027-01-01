// A GRID'S ROWS THROUGH LITE'S WAREHOUSE (docs/designs/2026-12-26-query-from-anywhere.md): the page plans each query, and the
// warehouse, which has no compiler, passes its SQL on to the database, by the one login it was started with, whoever asks.
// So a query that asks who is querying is refused here: the answer would be that login. Fetched when a model whose rows are
// reached so is first read.

import { unfold } from '../../engine-client/src/legend/wasm-grammar.ts';
import type { CatalogObject, LiveWarehouse, WarehouseSession } from '../../engine-client/src/warehouse-session.ts';
import type { Lambda } from '../../pure-protocol/src/index.ts';
import type { GridRows } from './app/services.ts';
import type { LitePlanner } from './lite-planner.ts';
import { LaterEngine } from './live-in-tab.ts';
import { neverLanded } from './never-landed.ts';
import type { ModelOptions } from './planner.ts';
import { withLibrary } from './pure-library.ts';
import { PlanThenRun } from './runner.ts';

/** The page's warehouse: who is signed in to it, with what it lists for them, and a catalog of it opened as them. */
export interface PageWarehouses {
  signedIn(): { readonly session: WarehouseSession; readonly objects: readonly CatalogObject[] } | undefined;
  live(session: WarehouseSession, catalog: string, databaseType: string): LiveWarehouse;
}

/** A database of the warehouse opened by one person (`who`), and the session it was opened or last renewed with. */
interface Opened { readonly who: string; readonly live: LiveWarehouse; session: WarehouseSession }

export class WarehouseGrids {
  readonly #module: LitePlanner;
  readonly #warehouse: PageWarehouses;
  readonly #named: string;
  /** Each database opened, by who reads it. */
  readonly #open = new Map<string, Opened>();

  /** `named`: the warehouse the page's settings name, if any: the one these are read from. */
  constructor(module: LitePlanner, warehouse: PageWarehouses, named: string) {
    this.#named = named;
    this.#module = module;
    this.#warehouse = warehouse;
  }

  /** The rows of a grid over `model` on `runtime`, whose database is the `databaseType` its connection calls `name`. */
  rows(databaseType: string, name: string, model: string, runtime: string, how: ModelOptions = {}): Extract<GridRows, { readonly runner: object }> {
    const { overLibrary } = how;
    const planner = this.#module.withModel(overLibrary ? withLibrary(model, overLibrary.library) : model, runtime, how);
    const asksWho = async (query: Lambda): Promise<boolean> => {
      const { model: text, runtime: on, lambda } = await planner.pullRequest(query);
      return (JSON.parse(unfold(await planner.deephaven('asksWho', { model: text, runtime: on, lambda }))) as { asks: boolean }).asks;
    };
    const asked = {
      plan: async (query: Lambda, signal?: AbortSignal) => {
        const plan = await planner.plan(query, signal);
        if (await asksWho(query)) {
          throw new Error("this query asks who is querying (currentUserId()), and lite's warehouse asks its database by one login for"
            + " everybody: the answer would be that login's. Lite's server asks as the person");
        }
        return plan;
      },
      relationType: planner.relationType.bind(planner), parse: planner.parse.bind(planner), print: planner.print.bind(planner),
      tsStatement: planner.tsStatement.bind(planner), dispose: () => { planner.dispose(); },
    };
    let its: Opened | undefined;
    const said = async (e: unknown): Promise<never> => {
      throw await neverLanded(e, this.#module, model, runtime) ?? e;
    };
    const engine = new LaterEngine('warehouse', async () => {
      its = this.#opened(databaseType, name, its);
      const { live } = its;
      return {
        execute: (...args) => live.execute(...args).catch(said), stream: (...args) => live.stream(...args).catch(said),
        run: (...args) => live.run(...args).catch(said),
      };
    });
    return { capped: true, runner: new PlanThenRun(asked, engine) };
  }

  /** What reads the database `name` for one grid: what it read by before (`its`), its session renewed where the same person
   *  has signed in again; for a new grid, as whoever is signed in now. */
  #opened(databaseType: string, name: string, its: Opened | undefined): Opened {
    const on = this.#warehouse.signedIn();
    if (on === undefined) {
      if (its !== undefined) return its;
      throw new Error(`the ${databaseType} database ${name} is read through lite's warehouse, and nobody is signed in to it: sign in by Data Source…, Database`);
    }
    const { baseUrl, principal } = on.session;
    const who = JSON.stringify([addressOf(baseUrl), principal]);
    if (its !== undefined && its.who !== who) return its;
    if (its === undefined) {
      if (this.#named && addressOf(this.#named) !== addressOf(baseUrl)) {
        throw new Error(`the ${databaseType} database ${name} is read through lite's warehouse at ${this.#named}, and you are signed in to the one at ${baseUrl}: sign in there by Data Source…, Database`);
      }
      if (!on.objects.some((o) => o.catalog === name && o.databaseType === databaseType)) {
        throw new Error(`lite's warehouse at ${baseUrl} lists nothing in a ${databaseType} database ${name} for ${principal}`);
      }
    }
    const key = JSON.stringify([who, name]);
    const opened = its ?? this.#open.get(key) ?? { who, live: this.#warehouse.live(on.session, name, databaseType), session: on.session };
    this.#open.set(key, opened);
    if (opened.session !== on.session) {
      opened.live.renew(on.session);
      opened.session = on.session;
    }
    return opened;
  }
}

const addressOf = (url: string): string => url.replace(/\/+$/, '');
