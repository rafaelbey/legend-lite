// A SERVER'S MATERIALIZED VIEWS, READ (//datacube:deephaven_views_test;
// docs/designs/2026-12-24-materialized-views-and-availability.md, "The tab and Deephaven"): the page holds the test's
// model with the WebAssembly planner and a session of its own on the server, never the loader's, and answers the driver
// (views.mjs): the check on connect, as a page makes it, a query's rows on the runtime bound to the server, and the rows
// of a table the server holds, opened by its name as any other client of the server opens one. Beside them, grids of
// DataCube's own (src/deephaven-grids.ts), which the page leaves open while the server restarts.

import { DeephavenSession, type DeephavenServer } from '../../../engine-client/src/deephaven.ts';
import { LiveClient, type Followed, type FollowedRows } from '../../../engine-client/src/deephaven-live.ts';
import { deephavenApi } from '../../../engine-client/src/doors/deephaven-api.ts';
import { followedTable } from '../../../engine-client/src/deephaven-rows.ts';
import { DeephavenGrids } from '../../src/deephaven-grids.ts';
import { LitePlanner } from '../../src/lite-planner.ts';
import type { CubeSnapshot } from '../../src/snapshot.ts';
import { checkHeld, heldTablesOf } from '../../../engine-client/src/deephaven-held.ts';
// @ts-ignore the module's runtime, served beside the page from //wasm:planner
import { load } from './wasm-gc-module-runtime.js';
import { plannedHeld } from './held-plan.ts';

const RUNTIME = 't::OnServer';
/** The server's key, by the reference its connection gives it. */
const KEY = 'dh.psk';
const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));

/** The server's JS library, as much of it as a client reads a table with. */
interface Library {
  readonly CoreClient: new (url: string) => {
    login(credential: DeephavenServer['signIn']): Promise<unknown>;
    getAsIdeConnection(): Promise<{ getObject(o: { readonly type: string; readonly name: string }): Promise<Table> }>;
  };
}
interface Table {
  readonly columns: readonly unknown[];
  setViewport(first: number, last: number): unknown;
  getViewportData(): Promise<{ readonly rows: readonly { get(column: unknown): unknown }[] }>;
  close(): void;
}

const views: {
  ready: boolean;
  setupError?: string;
  /** A query's rows on the runtime, its first snapshot, each value as text. */
  rows?: (query: string) => Promise<string[][]>;
  /** The rows of the server's table `name`, its first snapshot, each value as text: lite plans nothing for it. */
  table?: (name: string) => Promise<string[][]>;
  /** The check on connect, refused as it refuses a page: every table it asked the server for. */
  connect?: () => Promise<string[]>;
  /** A grid of DataCube's, `name`, made over a query and left open: it runs as it is made, then as its host tells it to
   *  alone. */
  open?: (name: string, query: string) => void;
  /** What each run of each grid answered, in order: its rows, or why it was refused. */
  readonly opened: Record<string, (string[][] | string)[]>;
} = { ready: false, opened: {} };
(window as unknown as { __views: typeof views }).__views = views;

try {
  const config = await (await fetch('config.json')).json() as { url: string; psk: string };
  const server: DeephavenServer = {
    url: config.url,
    signIn: { type: 'io.deephaven.authentication.psk.PskAuthenticationHandler', token: config.psk },
  };
  const model = await (await fetch('model.pure')).text();
  const teavm = await load('classes.wasm', { stackDeobfuscator: { enabled: false } });
  const exports = teavm.exports as {
    holdModelOrError(model: string): string;
    queryParseOrError(request: string): string;
    queryPlanHeldOrError(handle: number, request: string): string;
    deephavenOrError(op: string, args: string): string;
  };
  const held = exports.holdModelOrError(model);
  if (!held.startsWith('OK\n')) throw new Error(`the model did not compile: ${held.replace(/\n/g, ' | ')}`);
  const handle = Number(held.slice(3));
  const session = await DeephavenSession.open(server);
  const live = await LiveClient.open(server, (why) => { views.setupError ??= `the live reader ended: ${why}`; },
    deephavenApi(server.url));

  views.rows = async (query) => {
    const plan = plannedHeld(exports, handle, query, RUNTIME);
    const kept = await session.keepAlive(plan);
    try {
      const name = await session.publishKept(kept.exportId);
      let first: string[][] | null = null;
      let failed: unknown = null;
      const followed: Followed = await live.follow(name, (r: FollowedRows) => {
        try {
          const table = followedTable(r, plan, 0, 0);
          first ??= Array.from({ length: table.rowCount }, (_, i) => table.columns.map((c) => String(c.values[i])));
        } catch (e) {
          failed ??= e;
        }
      }, (e) => { failed ??= e; });
      for (let i = 0; i < 200 && first === null && failed === null; i++) await sleep(50);
      followed.close();
      if (failed !== null) throw failed;
      if (first === null) throw new Error(`no rows in 10 s for ${query}`);
      return first;
    } finally {
      kept.release();
    }
  };
  // a client that knows nothing of lite: the server's own library, a session of its own, a table by its name
  const library = await deephavenApi<Library>(server.url);
  const client = new library.CoreClient(server.url);
  await client.login(server.signIn);
  const ide = await client.getAsIdeConnection();
  views.table = async (name) => {
    const table = await ide.getObject({ type: 'Table', name });
    try {
      table.setViewport(0, 99);
      return (await table.getViewportData()).rows.map((r) => table.columns.map((c) => String(r.get(c))));
    } finally {
      table.close();
    }
  };
  const lite = new LitePlanner({ model, runtime: RUNTIME, assetBaseUrl: './', cache: false });
  const at = new URL(config.url);
  const rows = new DeephavenGrids({ module: lite, vault: { [KEY]: config.psk } })
    .rows({ host: at.hostname, port: Number(at.port), useTls: true, keyVaultReference: KEY }, model, RUNTIME);
  views.open = (name, query) => {
    const answers = views.opened[name] ??= [];
    const grid = rows.live!();
    let epoch = 0;
    const run = async (): Promise<void> => {
      epoch += 1;
      const snapshot = { epoch } as CubeSnapshot;
      try {
        const table = (await grid.runner.run(await lite.parse(query), snapshot)).rows;
        answers.push(Array.from({ length: table.rowCount }, (_, i) => table.columns.map((c) => String(c.values[i]))));
        grid.rows.viewed(snapshot.epoch);
      } catch (e) {
        answers.push(e instanceof Error ? e.message : String(e));
      }
    };
    grid.rows.onChange({ tick: run, refresh: () => { void run(); } });
    void run();
  };
  views.connect = async () => {
    const tables = heldTablesOf(exports.deephavenOrError('holds', JSON.stringify({ model, runtime: RUNTIME })));
    await checkHeld(tables, (table) => session.keepAlive(table));
    return tables.map((t) => t.table);
  };
  views.ready = true;
} catch (e) {
  views.setupError = String((e as Error)?.stack ?? e);
}
