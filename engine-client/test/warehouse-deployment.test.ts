// A page's runner of a deployment's commands on lite's warehouse (doors/warehouse-deployment.ts;
// docs/designs/2026-12-25-load-and-refresh-from-anywhere.md), on the native server itself: the runners' shared cases
// (deployment-cases.ts), each on a catalog of its own, and what is a warehouse's own.

import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync, readdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, before, describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

import { runfileDirUrl, runfileFromEnv } from '../../tools/js/runfiles.mts';
import { runOnWarehouse, runsOnWarehouse } from '../src/doors/warehouse-deployment.ts';
import type { CommandRows, LiteRuns } from '../src/doors/runs.ts';
import type { WasmGrammar } from '../src/legend/wasm-grammar.ts';
import { BINDING_OPTIONS, signIn, WarehouseBinding, WarehouseEngine, type SqlApiModule } from '../src/warehouse.ts';
import { CASES, DEPLOY, DEPLOYMENT, MODEL, sharedCases, trades, TWO } from './deployment-cases.ts';
import { loadPlanner } from './planner.ts';
import { cases, given, holds, modelOn, runtime } from './typed-answers.ts';
import { asTest, unplanned } from './unplanned.ts';

// one for each shared case, and for each test below
const CATALOGS = Array.from({ length: CASES + 8 }, (_, n) => `lake${n}`);
const data = mkdtempSync(join(process.env.TEST_TMPDIR ?? tmpdir(), 'warehouse-deployment-'));
const server = spawn(runfileFromEnv('WAREHOUSE_BINARY'), ['--port', '0', '--data', data, ...CATALOGS.flatMap((c) => ['--catalog', c]),
  '--user', 'alice:alice-pw', '--user', 'rita:rita-pw', '--owner', 'alice', '--duckdb-library', runfileFromEnv('WAREHOUSE_DUCKDB_LIBRARY')],
{ stdio: ['ignore', 'ignore', 'pipe'] });
const stopped = new Promise((done) => { server.once('exit', done); });
let url: string;
let binding: WarehouseBinding;
let planner: WasmGrammar;

before(async () => {
  let said = '';
  url = await new Promise((done, fail) => {
    server.stderr.on('data', (b) => {
      said += String(b);
      const port = /listening on 127\.0\.0\.1:(\d+)/.exec(said);
      if (port) done(`http://127.0.0.1:${port[1]}`);
    });
    server.on('error', fail);
    server.on('exit', (code) => { fail(new Error(`the warehouse exited (${code}): ${said}`)); });
  });
  const dir = runfileDirUrl('SQLAPI_PAGE');
  const runtime = await import(new URL('wasm-gc-module-runtime.js', dir).href) as { load(src: string, options?: unknown): Promise<SqlApiModule> };
  binding = new WarehouseBinding(await runtime.load(fileURLToPath(new URL('classes.wasm', dir)), BINDING_OPTIONS));
  planner = await loadPlanner();
});

after(async () => {
  server.kill();
  await stopped;
});

let taken = 0;
/** A catalog nothing has written to. */
const empty = (): string => CATALOGS[taken++]!;

const as = async (user: string, catalog: string): Promise<WarehouseEngine> =>
  new WarehouseEngine(binding, await signIn(binding, url, user, `${user}-pw`), catalog, 'DuckDB');

async function rows(on: WarehouseEngine, sql: string): Promise<unknown[][]> {
  const t = await asTest(on).run(unplanned(sql), 0);
  return Array.from({ length: t.rowCount }, (_, r) => t.columns.map((c) => c.values[r]));
}

/** What the server keeps of the files it was sent. */
const kept = (): string[] => readdirSync(join(data, 'sent'));

sharedCases("the page's runner on lite's warehouse", () => planner, async () => {
  const on = await as('alice', empty());
  return {
    command: (deployment, command) => runsOnWarehouse(on, planner).deploymentRun(MODEL, deployment, command),
    runs: runsOnWarehouse(on, planner),
    run: (plan, files) => runOnWarehouse(on, planner, plan, files),
    rows: (sql) => rows(on, sql),
    kept,
  };
});

describe("a query on lite's warehouse, as its owner and as a reader", () => {
  const asked = async (who: string, query: string, params?: Parameters<LiteRuns['queryRun']>[3]): ReturnType<LiteRuns['queryRun']> =>
    runsOnWarehouse(await as(who, CATALOGS[0]!), planner).queryRun(modelOn('type: DuckDB; specification: DuckDB { }; auth: Test;'), await planner.queryParse(query), runtime, params);

  for (const its of cases) {
    const twice = its.name.includes('pivot');
    it(twice ? `refuses ${its.name}, before anything is sent` : `answers ${its.name}, as every runner does`, async () => {
      for (const who of ['alice', 'rita']) {
        const answer = asked(who, its.query, given(its));
        if (!twice) holds(its, await answer);
        else await assert.rejects(answer, { message: "a pivot whose columns only the data names is two queries that read as of one moment, and lite's warehouse takes each by itself: name its columns with a cast" });
      }
    });
  }

  it('refuses one that writes, before anything is sent', async () => {
    const write = '{n: Integer[1]|#>{values::DB.T}#->filter(r|$r.id > $n)->write(#>{values::DB.T}#)}';
    const model = modelOn('type: DuckDB; specification: DuckDB { }; auth: Test;').replace('values::DB ( )', 'values::DB ( Table T ( id INTEGER PRIMARY KEY ) )');
    await assert.rejects(async () => runsOnWarehouse(await as('alice', CATALOGS[0]!), planner).queryRun(model, await planner.queryParse(write), runtime, { n: 1 }),
      { message: "this query is several statements that need one session, as one that writes is, and lite's warehouse takes each by itself" });
  });
});

describe("a deployment's commands on lite's warehouse", () => {
  it('lands every one of the loads that come at once, each from a session of its own', async () => {
    const catalog = empty();
    await runsOnWarehouse(await as('alice', catalog), planner).deploymentRun(MODEL, DEPLOYMENT, DEPLOY);
    await runsOnWarehouse(await as('alice', catalog), planner).deploymentRun(MODEL, DEPLOYMENT, trades(TWO));
    const landed = await Promise.all([1, 2, 3, 4].map(async (n) =>
      (await runsOnWarehouse(await as('alice', catalog), planner).deploymentRun(MODEL, DEPLOYMENT, trades(`ID,SYMBOL,QTY,PX,AT\nn${n},AAPL,1,,\n`))).rows[0]![1]));
    assert.deepEqual(landed.toSorted(), [2, 3, 4, 5]);
    const { rows: read } = await runsOnWarehouse(await as('alice', catalog), planner).queryRun(MODEL,
      await planner.queryParse('|#I{feed::Trades.TRADE}#->select(~[ID])->sort(~ID->ascending())'), DEPLOYMENT);
    assert.deepEqual(read.flat(), ['a', 'b', 'n1', 'n2', 'n3', 'n4']);
    // what a query raises is said in lite's words, with its kind
    for (const [raises, said, kind] of [["if($r.QTY > 0, |fail('no trades'), |true)", 'no trades', undefined],
      ['$r.ID->parseInteger()', "Could not convert string '<computed>' to INT64", 'TEXT_NOT_INTEGER'], ['1 / ($r.QTY - $r.QTY)', 'Division by zero', 'DIVIDE_BY_ZERO']] as const) {
      await assert.rejects(async () => runsOnWarehouse(await as('alice', catalog), planner).queryRun(MODEL,
        await planner.queryParse(`|#I{feed::Trades.TRADE}#->extend(~X: r|${raises})->select(~[X])`), DEPLOYMENT), (e: Error & { kind?: string }) => {
        assert.deepEqual([e.message, e.kind], [said, kind]);
        return true;
      });
    }
    assert.deepEqual(kept(), []);
  });

  it('refuses a reader, and says why', async () => {
    const catalog = empty();
    const reader = await as('rita', catalog);
    await assert.rejects(runsOnWarehouse(reader, planner).deploymentRun(MODEL, DEPLOYMENT, trades(TWO)), /only an owner may send a file/);
    await assert.rejects(runsOnWarehouse(reader, planner).deploymentRun(MODEL, DEPLOYMENT, DEPLOY), /not allowed|only|may not/);
    assert.deepEqual(await rows(await as('alice', catalog), "SELECT table_name FROM information_schema.tables WHERE table_schema = 'main'"), []);
  });

  it('says that a load may have landed where the answer to its COMMIT is lost, and not where an earlier one is', async () => {
    const on = await as('alice', empty());
    await runsOnWarehouse(on, planner).deploymentRun(MODEL, DEPLOYMENT, DEPLOY);
    const load = (): Promise<CommandRows> => runsOnWarehouse(on, planner).deploymentRun(MODEL, DEPLOYMENT, trades(TWO));
    /** `run`, the answer to the statement that has `words` in it lost: on its way, or `cut` while it is read. */
    const losing = async (words: string, run: () => Promise<unknown>, cut = false): Promise<void> => {
      const fetch = globalThis.fetch;
      globalThis.fetch = async (to, init) => {
        const answer = await fetch(to, init);
        if (typeof init?.body !== 'string' || !init.body.includes(words)) return answer;
        if (!cut) throw new TypeError('fetch failed');
        return new Response(new ReadableStream({ start: (c) => { c.error(new TypeError('terminated')); } }), { status: answer.status });
      };
      try {
        await run();
      } finally {
        globalThis.fetch = fetch;
      }
    };
    await losing('read_csv', () => assert.rejects(load(), (e: Error) => {
      assert.match(e.message, /^the file 'trades\.csv': cannot reach the warehouse at .* — fetch failed$/);
      return true;
    }));
    const unknown = /^Error: How the command ended is not known \(cannot reach the warehouse at .*\): it may have landed\. The same command again lands nothing twice\.$/;
    await losing('COMMIT', () => assert.rejects(load(), unknown));
    await losing('COMMIT', () => assert.rejects(load(), unknown), true);
    assert.deepEqual((await load()).rows, [['TRADE', 1, true, 2, 2, 0, 0]]);
  });
});
