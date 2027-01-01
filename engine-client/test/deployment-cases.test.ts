// The page's runner of a deployment's commands on the tab's own DuckDB (doors/deployment.ts;
// docs/designs/2026-12-25-load-and-refresh-from-anywhere.md), opened as the tab's door opens it: the runners' shared cases
// (deployment-cases.ts), and what is the tab's own.

import assert from 'node:assert/strict';
import { before, describe, it } from 'node:test';
import type { AsyncDuckDB } from '@duckdb/duckdb-wasm';

import { runfilesFromEnv } from '../../tools/js/runfiles.mts';
import { runInTab, runsInTab, type PageCommand } from '../src/doors/deployment.ts';
import { HistoryDoor } from '../src/doors/history.ts';
import { openedInTab } from '../src/doors/tab-duckdb.ts';
import { connectDuckDbInTab, type DuckDbInTab } from '../src/duckdb-tab.ts';
import { unfold, WasmGrammar } from '../src/legend/wasm-grammar.ts';
import type { TablesSource } from '../src/planner-sources.ts';
import { PlanRefusal, runPlanRows } from '../src/plan-runner.ts';
import { DEPLOY, DEPLOYMENT, MODEL, modelOn, sharedCases, trades, TWO } from './deployment-cases.ts';
import { startNodeDuckDb } from './node-database.ts';
import { loadPlannerPort } from './planner.ts';
import { asTest, unplanned } from './unplanned.ts';

let planner: WasmGrammar;
let landed: TablesSource['landed'];

/** A tab's own DuckDB, empty, and the names of the files registered in it now. */
async function opened(): Promise<{ readonly tab: DuckDbInTab; readonly registered: ReadonlySet<string> }> {
  const registered = new Set<string>();
  const tab = await openedInTab(async () => ({ db: await startNodeDuckDb(runfilesFromEnv('DUCKDB_EXTENSIONS'), planner) as unknown as AsyncDuckDB }),
    'https://site/vendor/duckdb-extensions', planner, connectDuckDbInTab);
  return {
    registered,
    tab: {
      ...tab,
      data: {
        // the buffer handed over, as the browser's DuckDB takes it: the view it came from is empty after
        registerFileBuffer: async (name, bytes) => {
          registered.add(name);
          await tab.data.registerFileBuffer(name, structuredClone(bytes, { transfer: [bytes.buffer] }));
        },
        dropFile: async (name) => {
          registered.delete(name);
          await tab.data.dropFile!(name);
        },
      },
    },
  };
}

async function rows(tab: DuckDbInTab, sql: string): Promise<unknown[][]> {
  const t = await asTest(tab.engine).run(unplanned(sql), 0);
  return Array.from({ length: t.rowCount }, (_, r) => t.columns.map((c) => c.values[r]));
}

before(async () => {
  const port = await loadPlannerPort();
  planner = new WasmGrammar(port);
  landed = async (model) => JSON.parse(unfold(await port.ask({ kind: 'deephaven', op: 'tables', args: JSON.stringify({ model }) }))) as Awaited<ReturnType<typeof landed>>;
});

sharedCases("the page's runner on its own DuckDB", () => planner, async () => {
  const { tab, registered } = await opened();
  return {
    command: (deployment, command) => runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, deployment, command),
    runs: runsInTab(tab, tab.engine, planner),
    run: (plan, files) => runInTab(tab, planner, plan, files),
    rows: (sql) => rows(tab, sql),
    kept: () => [...registered],
  };
});

describe("a deployment's commands on the page's own DuckDB", () => {
  it('starts nothing more once it is stopped: what has landed stays, and no view follows it', async () => {
    const { tab } = await opened();
    const runs = runsInTab(tab, tab.engine, planner);
    await runs.deploymentRun(MODEL, DEPLOYMENT, DEPLOY);
    const fills = { load: { ingest: 'feed::Fills', attributes: { businessDate: '2026-12-24' },
      files: [{ dataset: 'FILL', name: 'fills.csv', bytes: new TextEncoder().encode('ID,N\na,1\n') }] } };
    await assert.rejects(runs.deploymentRun(MODEL, DEPLOYMENT, fills, AbortSignal.abort(new Error('stopped'))), /^Error: stopped$/);
    const stop = new AbortController();
    const engine: typeof tab.engine = Object.create(tab.engine, { databaseType: { value: tab.engine.databaseType }, exclusive: { value: async (work: never) => {
      const done = await tab.engine.exclusive(work);
      stop.abort(new Error('stopped'));
      return done;
    } } });
    const { rows: landed, next } = await runsInTab({ engine, data: tab.data }, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, fills, stop.signal);
    assert.equal(landed.length, 1);
    assert.deepEqual(next.map((n) => 'failed' in n && n.failed), ['stopped', 'it reads the views of feed::Filled, not refreshed']);
  });

  it('says that the history ends with the tab, and a query on the deployment reads what has landed', async () => {
    const { tab } = await opened();
    await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, DEPLOY);
    const landed = await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, trades(TWO));
    assert.deepEqual(landed.columns.map((c) => c.name), ['dataset', 'batch', 'already_landed', 'incoming', 'inserted', 'updated', 'terminated']);
    assert.match(landed.kept ?? '', /in this tab's memory: it is gone when the tab is closed or reloaded/);
    const lite = runsInTab(tab, tab.engine, planner);
    const read = await lite.queryRun(MODEL, await planner.queryParse('|#I{feed::Trades.TRADE}#->select(~[ID, QTY])->sort(~ID->ascending())'), DEPLOYMENT);
    assert.deepEqual(read.rows, [['a', 10], ['b', 5]]);
  });

  it('reads each version it keeps, the current ones, and a table as it stood at an earlier batch', async () => {
    const { tab } = await opened();
    const quote = (bid: string): PageCommand => ({ load: { ingest: 'feed::Quotes', files: [{ dataset: 'QUOTE', name: 'quotes.json',
      bytes: new TextEncoder().encode(`{"SYMBOL": "A", "BID": ${bid}, "OPEN": true, "GONE": "N"}\n`) }] } });
    await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, DEPLOY);
    await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, quote('1.5'));
    await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, quote('2.5'));
    const lite = runsInTab(tab, tab.engine, planner);
    const read = async (query: string): Promise<unknown> =>
      (await lite.queryRun(MODEL, await planner.queryParse(`|#I{feed::Quotes.QUOTE}#${query}`), DEPLOYMENT)).rows;
    assert.deepEqual(await read('->select(~[BID, LAKE_IN_ID, LAKE_OUT_ID])->sort(~LAKE_IN_ID->ascending())'), [['1.5000', 1, 1], ['2.5000', 2, 999999999]]);
    assert.deepEqual(await read('->latest()->select(~[BID])'), [['2.5000']]);
    assert.deepEqual(await read(`->latest()->forVectorJSON('{"feed__Quotes": {"batchId": 1}}')->select(~[BID])`), [['1.5000']]);
  });

  it("leaves the caller's bytes as they were: the same file is loaded again", async () => {
    const { tab } = await opened();
    const again = trades(TWO);
    await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, DEPLOY);
    assert.deepEqual((await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, again)).rows, [['TRADE', 1, false, 2, 2, 0, 0]]);
    assert.deepEqual((await runsInTab(tab, tab.engine, planner).deploymentRun(MODEL, DEPLOYMENT, again)).rows, [['TRADE', 1, true, 2, 2, 0, 0]]);
  });

  it('refuses by name what it does not run: another database, and, of a host that checks no lines, a file whose lines databases do not all read alike', async () => {
    const { tab, registered } = await opened();
    const server = modelOn("type: Postgres; specification: Static { name: 'd'; host: 'h'; port: 5432; }; auth: UserNamePassword { baseVaultReference: 'LAKE_'; userNameVaultReference: 'USER'; passwordVaultReference: 'PASSWORD'; };");
    await assert.rejects(runsInTab(tab, tab.engine, planner).deploymentRun(server, DEPLOYMENT, trades(TWO)),
      new PlanRefusal('a plan of a Postgres database is not run on this DuckDB one'));
    const [csv] = MODEL.match(/CSV\([^)]*\)/)!;
    for (const [format, why] of [["CSV(quoteCharacter='\"', escapeCharacter='\\\\', parseHeader=true)", 'names an escape character'],
      ["CSV(quoteCharacter='\"', headerRowsToSkipCount=2)", 'leaves lines out at its top']] as const) {
      const { plan } = await planner.deploymentPlan(MODEL.replace(csv, format), DEPLOYMENT, { load: { ingest: 'feed::Trades', files: [{ dataset: 'TRADE', name: 'trades.csv', size: 1, digest: 'a'.repeat(64) }] } });
      await assert.rejects(runPlanRows(plan, { databaseType: 'DuckDB', run: async () => assert.fail('nothing is sent') }, { files: { located: async () => 'a file' } }),
        new PlanRefusal(`the file 'trades.csv': its format ${why}, and this runner does not check such lines: the load command does`));
    }
    assert.deepEqual(await rows(tab, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'main'"), []);
    assert.deepEqual([...registered], []);
  });
});

describe("the histories a page's own DuckDB keeps", () => {
  const FILE = (name: string, path: string): string =>
    `RelationalDatabaseConnection feed::${name} { store: feed::DB; type: DuckDB; specification: DuckDB { path: '${path}'; }; auth: Test; }\n`;
  const TWIN = `${MODEL}\n###Lakehouse\nDeployment feed::Twin { deploys: [ feed::Trades, feed::Views, feed::desk ]; history: feed::Elsewhere; }\nDeployment feed::Again { deploys: [ feed::Trades ]; history: feed::Same; }\n###Connection\n${FILE('Elsewhere', 'elsewhere.duckdb')}${FILE('Same', './history.duckdb')}`;
  const trade = (id: string): ReturnType<typeof trades> => trades(`ID,SYMBOL,QTY,PX,AT\n${id},AAPL,10,190.25,\n`);

  it('with what a batch says of itself, which a query on the deployment reads', async () => {
    const { tab } = await opened();
    const door = new HistoryDoor({ databaseType: tab.engine.databaseType, engine: tab.engine, connect: tab.connect, data: tab.data }, planner, { landed });
    const history = await door.of(MODEL, DEPLOYMENT);
    await history.deploymentRun(MODEL, DEPLOYMENT, DEPLOY);
    await history.deploymentRun(MODEL, DEPLOYMENT, { load: { ingest: 'feed::Fills', attributes: { businessDate: '2026-12-24' },
      files: [{ dataset: 'FILL', name: 'fills.csv', bytes: new TextEncoder().encode('ID,N\na,1\n') }] } });
    const day = "->extend(~DAY: r|$r.additional_metadata->get('batch_attributes')->to(@feed::BatchInfo).businessDate)->select(~[table_batch_id, DAY])";
    const read = async (dataset: string): Promise<unknown> =>
      (await history.queryRun(MODEL, await planner.queryParse(`|#I{${dataset}|metadata}#${day}`), DEPLOYMENT)).rows;
    assert.deepEqual([await read('feed::Fills.FILL'), await read('feed::Filled.FILLED')], [[[1, '2026-12-24']], [[1, '2026-12-24']]]);
  });

  it('a whole number a batch says of itself is exact in its record and in that of the views that follow it', async () => {
    const { tab } = await opened();
    const model = MODEL.replace(/(Class feed::BatchInfo[^{]*\{)/, '$1 ticket: Integer[0..1];');
    assert.notEqual(model, MODEL);
    const door = new HistoryDoor({ databaseType: tab.engine.databaseType, engine: tab.engine, connect: tab.connect, data: tab.data }, planner, { landed });
    const history = await door.of(model, DEPLOYMENT);
    await history.deploymentRun(model, DEPLOYMENT, DEPLOY);
    await history.deploymentRun(model, DEPLOYMENT, { load: { ingest: 'feed::Fills', attributes: { businessDate: '2026-12-24', ticket: 9007199254740993n },
      files: [{ dataset: 'FILL', name: 'fills.csv', bytes: new TextEncoder().encode('ID,N\na,1\n') }] } });
    for (const dataset of ['feed::Fills.FILL', 'feed::Filled.FILLED']) {
      const ticket = "->extend(~T: r|$r.additional_metadata->get('batch_attributes')->to(@feed::BatchInfo).ticket->toOne()->toString())->select(~[T])";
      const read = await history.queryRun(model, await planner.queryParse(`|#I{${dataset}|metadata}#${ticket}`), DEPLOYMENT);
      assert.deepEqual(read.rows, [['9007199254740993']], dataset);
    }
  });

  it('each in the database its connection names, as on a server: another file shares nothing, one file is shared, and an edited model finds its rows', async () => {
    const { tab, registered } = await opened();
    const door = new HistoryDoor({ databaseType: tab.engine.databaseType, engine: tab.engine, connect: tab.connect, data: tab.data },
      planner, { landed });
    const [one, twin] = await Promise.all([door.of(TWIN, DEPLOYMENT), door.of(TWIN, 'feed::Twin')]);
    const read = async (on: 'feed::Twin' | 'feed::Deployed', query: string): Promise<unknown> =>
      (await (on === 'feed::Twin' ? twin : one).queryRun(TWIN, await planner.queryParse(query), on)).rows;
    await one.deploymentRun(TWIN, DEPLOYMENT, DEPLOY);
    await one.deploymentRun(TWIN, DEPLOYMENT, trade('a'));
    assert.deepEqual(await read('feed::Deployed', '|#I{feed::Trades.TRADE}#->select(~[ID])'), [['a']]);
    assert.deepEqual(await read('feed::Deployed', '|#I{feed::Views.BY_SYMBOL}#'), [], 'deployed, and nothing has landed in it');
    // the other is not deployed yet, and neither a view, an access point nor the record of its batches answers DuckDB's words
    for (const [on, query, table] of [['feed::Twin', '|#I{feed::Trades.TRADE}#', 'feed::Trades.TRADE'], ['feed::Twin', '|#I{feed::Views.BY_SYMBOL}#', 'feed::Views.BY_SYMBOL'],
      ['feed::Twin', '|#I{feed::Trades.TRADE|metadata}#', 'feed::Twin']] as const) {
      await assert.rejects(read(on, query), (e: Error) => {
        assert.equal(e.message, `${table} has no table yet: deploy ${on} first. This history is in this tab's memory: it is gone when the tab is closed or reloaded.`);
        return true;
      });
    }
    await assert.rejects(read('feed::Twin', '|#P{feed::desk.trades}#'), (e: Error) => {
      assert.match(e.message, /^feed::desk\.trades \(feed__desk\.trades\) is not there as this model has it: deploy feed::Twin first\. The database says: /);
      assert.ok(e.message.endsWith("This history is in this tab's memory: it is gone when the tab is closed or reloaded."), e.message);
      return true;
    });
    await twin.deploymentRun(TWIN, 'feed::Twin', DEPLOY);
    await twin.deploymentRun(TWIN, 'feed::Twin', trade('b'));
    assert.deepEqual(await read('feed::Twin', '|#P{feed::desk.trades}#->select(~[ID])'), [['b']]);
    assert.deepEqual(await read('feed::Twin', '|#I{feed::Trades.TRADE}#->select(~[ID])'), [['b']]);
    assert.deepEqual(await read('feed::Deployed', '|#I{feed::Trades.TRADE}#->select(~[ID])'), [['a']]);
    assert.deepEqual(await rows(tab, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'main' AND table_catalog = current_database()"), []);
    // another deployment on the same file, and the project edited: the rows loaded before
    const EDITED = `${TWIN}\n###Pure\nClass feed::Added { name: String[1]; }\n`;
    for (const [model, on] of [[TWIN, 'feed::Again'], [EDITED, 'feed::Deployed']] as const) {
      const read = await (await door.of(model, on)).queryRun(model, await planner.queryParse('|#I{feed::Trades.TRADE}#->select(~[ID])'), on);
      assert.deepEqual(read.rows, [['a']], on);
    }
    assert.deepEqual([...registered], []);
  });
});
