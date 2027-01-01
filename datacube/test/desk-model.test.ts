// THE TRADING DESK'S MODEL (demo/deephaven/market/market.pure; the user, 2026-10-27: "screens as model") AND ITS PAGE, a
// saved file (trading-desk.page.json): every source the page's grids read is a function of the desk's own model, and each
// is planned here on both of its data space's contexts (environments.pure: docs/ONE_CONNECTION_DESK_2026_10_28.md D2) by
// the product's planner -- no server: the model compiles, each function's body types against the columns it declares, and
// each plan is Deephaven's table operations on the one context and DuckDB's SQL on the other. Running the plans is the desk's own lanes' (on a server,
// each screen against DuckDB's answer to the same call: //datacube:deephaven_corpus_test, in every pull request's
// lane, //gates:deephaven; in the tab, //datacube:verify_live_desk_test).

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { describe, it } from 'node:test';
import { runfileFromEnv } from '../../tools/js/runfiles.mts';
import { DESK_IN_TAB, DESK_MODEL, DESK_ON_DEEPHAVEN, DESK_SPACE, IN_TAB, MARKET_PROJECT, ON_DEEPHAVEN } from '../demo/deephaven/market/model.ts';
import { MARKET_TABLES } from '../demo/market-sim/tables.ts';
import { modelShelf } from '../src/project-sources.ts';
import { engineOf, runtimeConnections, runtimesOf } from '../src/runtime-connections.ts';
import { OPENED_BY } from '../src/saved-queries.ts';
import { plannerFor } from './catalog-builder.ts';
import { checkDeskFile, readsOf } from './desk-file.ts';
import { statementRequest, type StatementRequest } from '../../engine-client/src/deephaven-requests.ts';

const corpus = readFileSync(runfileFromEnv('TRADING_MODEL'), 'utf8');
const desk = readFileSync(runfileFromEnv('MARKET_PURE'), 'utf8');
const environments = readFileSync(runfileFromEnv('ENVIRONMENTS_PURE'), 'utf8');
const model = DESK_MODEL(corpus, desk, environments);
const planner = plannerFor(model, ON_DEEPHAVEN.runtime);
/** The same model on the data space's other context: the tab's DuckDB. */
const inTab = plannerFor(model, IN_TAB.runtime);
/** And on each of its deployments, where its tables are read. */
const deployed = planner.withModel(model, DESK_ON_DEEPHAVEN);
const deployedInTab = planner.withModel(model, DESK_IN_TAB);

/** The desk's page, and every query its grids read. */
const file = readFileSync(runfileFromEnv('DESK_PAGE'), 'utf8');
const onPage = readsOf(file);
/** The model's functions no grid of the page reads: every print, a stock's day, and the names the page starts on. */
const sources = [...onPage, 'market::screens::tape()', 'market::screens::day()', 'market::screens::largestNames(1)', 'market::screens::largestNames(5)'];

/** A source's plan: its operations as the Deephaven target writes them -- its statement's text, the readable form
 *  (docs/designs/2026-12-17-deephaven-statement-request.md: a person's and a test's; no session reads it) -- and the
 *  request a session sends for it. */
async function opsOf(text: string, on = planner): Promise<{
  readonly ops: readonly Record<string, Record<string, unknown>>[];
  readonly columns: number;
  readonly request: StatementRequest | undefined;
}> {
  const plan = await on.plan(await on.parse(`|${text}`));
  const ops = (JSON.parse(plan.sql) as { ops: Record<string, Record<string, unknown>>[] }).ops;
  // the statement's request read as the session reads it (deephaven-requests.ts)
  return { ops, columns: plan.columns.length, request: statementRequest(plan.request, text) };
}

/** The planner's answer to one of a Deephaven server's planning operations (its `deephaven` door): its JSON. */
async function deephaven(op: string, args: Readonly<Record<string, unknown>>): Promise<Record<string, unknown>> {
  const answer = await planner.deephaven(op, args);
  assert.ok(answer.startsWith('OK\n'), `${op}: ${answer}`);
  return JSON.parse(answer.slice(3)) as Record<string, unknown>;
}

describe('the trading desk\'s model', () => {
  it('its contexts run on the tab and on the Deephaven server its environments name, read from its elements', async () => {
    // the model's elements as DataCube reads them to open a query (lite's own JSON: its Deephaven connection's)
    const elements = await planner.modelElements(model, OPENED_BY);
    assert.deepEqual(engineOf(IN_TAB.runtime, runtimeConnections(elements, IN_TAB.runtime)), { kind: 'tab' });
    assert.deepEqual(engineOf(ON_DEEPHAVEN.runtime, runtimeConnections(elements, ON_DEEPHAVEN.runtime)), {
      kind: 'deephaven', server: { host: 'localhost', port: 10000, useTls: true, keyVaultReference: 'deephaven.psk' },
    });
    // every runtime and deployment of the model runs on what the whole list says it does
    assert.deepEqual(runtimesOf(elements), runtimesOf(await planner.modelElements(model)));
  });

  it('its server lands by its deployment: a plan for lite\'s loader, each table from its topic or its delivered file', async () => {
    assert.deepEqual(await deephaven('validate', { model, deployment: DESK_ON_DEEPHAVEN }), { problems: [] });
    const plan = (await deephaven('plan', { model, deployment: DESK_ON_DEEPHAVEN })).plan as {
      readonly kind: string; readonly deployment: string;
      readonly tables: readonly { readonly name: string;
        readonly source: { readonly kind: string; readonly brokers?: string; readonly url?: string } }[];
    };
    assert.equal(plan.kind, 'legend.deephaven.load');
    assert.equal(plan.deployment, DESK_ON_DEEPHAVEN);
    // the start of the day delivered as files at the positions' drop location; every other table its topic's, on the
    // market's brokers (in tests, lite's own Kafka door: phase 4's unit 2)
    assert.deepEqual(plan.tables.filter((t) => t.source.kind === 'file').map((t) => [t.name, t.source.url]), [
      ['POSITION', 'file:///tmp/legend-desk/positions/POSITION.csv'], ['BOOK', 'file:///tmp/legend-desk/positions/BOOK.csv']]);
    const topics = plan.tables.filter((t) => t.source.kind === 'topic');
    assert.ok(topics.length >= 10 && topics.every((t) => t.source.brokers === '127.0.0.1:19092'),
      `the topics' tables: ${topics.map((t) => `${t.name} ${t.source.brokers}`).join(', ')}`);
    // what the desk's runtime checks when it connects: every table the deployment lands, each read whole by its own
    // request (the statement design as amended, 2026-12-18)
    const held = (await deephaven('holds', { model, runtime: ON_DEEPHAVEN.runtime })).tables as readonly {
      readonly connection: string; readonly deployment: string; readonly table: string; readonly request: unknown }[];
    assert.deepEqual(held.map((h) => h.table).sort(), plan.tables.map((t) => t.name).sort(), 'each table checked');
    for (const h of held) {
      assert.equal(h.deployment, DESK_ON_DEEPHAVEN);
      assert.ok(statementRequest(h.request, h.table) !== undefined, `${h.table} is read by its request`);
    }
  });

  it('its page is a saved one: every source a function of the desk\'s model over its data space, of the columns the compiler gives', async () => {
    assert.ok(onPage.length >= 17, `the page's sources: ${onPage.join(', ')}`);
    await checkDeskFile(file, inTab, { of: /^market::screens::\w+\((?:[\d.]+(?:, [\d.]+)*)?\)$/, project: MARKET_PROJECT, space: DESK_SPACE, context: IN_TAB.name });
  });

  for (const text of sources) {
    it(`${text} plans on the market's Deephaven runtime as one statement the server is sent as its request`, async () => {
      const { ops, columns, request } = await opsOf(text);
      assert.ok(ops.length > 0 && columns > 0, `${text}: ${ops.length} operations, ${columns} columns`);
      // its statement's request, an answer an operation, its result the last export: the table the session keeps on
      // the server while it is read, by the request's identity
      assert.ok(request !== undefined, `${text}: its plan carries no request`);
      assert.equal(request.answers, ops.length, `${text}: an answer an operation`);
      assert.equal(request.exports.at(-1)!.op, ops.length - 1, `${text}: its result is its last operation`);
      assert.match(request.identity, /^[0-9a-f]{64}$/);
    });

    it(`${text} plans in the tab too: the same query, DuckDB's SQL, the same columns`, async () => {
      const [onServer, here] = await Promise.all([planner.parse(`|${text}`).then((q) => planner.plan(q)), inTab.parse(`|${text}`).then((q) => inTab.plan(q))]);
      assert.match(here.sql, /^\s*(SELECT|WITH)\b/i, `${text} in the tab: ${here.sql.slice(0, 120)}`);
      assert.ok(here.columns.length > 0, `${text}: no column`);
      for (const c of here.columns) assert.ok(c.name !== '' && c.type !== '', `${text}: a column unnamed or untyped`);
      assert.deepEqual(here.columns.map((c) => [c.name, c.type]), onServer.columns.map((c) => [c.name, c.type]));
    });
  }

  it('its data space offers its classes to a grid on both of its contexts; an area\'s own names no runtime, and says so', async () => {
    const models = modelShelf(await planner.modelElements(model), (...of) => planner.mapped(model, ...of));
    const open = models.places.filter((at) => at.why === undefined);
    assert.deepEqual(open.map((at) => at.title), ['Trading desk: In this tab (DuckDB)', 'Trading desk: Deephaven (localhost:10000)']);
    for (const at of open) {
      const classes = models.at(at.id).map((o) => `${o.of}::${o.name}`);
      assert.equal(classes.length, 21, `${at.title}: ${classes.join(', ')}`);
      assert.ok(classes.includes('marketdata::MarketTrade') && classes.includes('market::WorldItem'), classes.join(', '));
    }
    const closed = models.places.filter((at) => at.why !== undefined);
    assert.ok(closed.length === 9 && closed.every((at) => at.why === 'it names no runtime'), JSON.stringify(closed));
  });

  it('both its deployments serve every table: each dataset the world writes, and what its data product publishes', async () => {
    const tables = await planner.tables(model);
    assert.deepEqual(tables.filter((t) => !t.accessPoint).map((t) => t.name).sort(), MARKET_TABLES.map((t) => t.name).sort());
    assert.deepEqual(tables.filter((t) => t.accessPoint).map((t) => `${t.of}.${t.name}`),
      ['desk::Desk.quotes', 'desk::Desk.working_orders', 'desk::Desk.trades_at']);
    for (const t of tables) assert.deepEqual([...t.on].sort(), [DESK_IN_TAB, DESK_ON_DEEPHAVEN], `${t.of}.${t.name}: ${t.why}`);
  });

  for (const table of ['#I{marketdata::MarketDataFeed.MARKET_TRADE}#', '#P{desk::Desk.quotes}#', '#P{desk::Desk.working_orders}#',
    '#P{desk::Desk.trades_at(\'XNAS\')}#']) {
    it(`${table} plans on each deployment: one statement on the server, DuckDB's SQL in the tab, the same columns`, async () => {
      const { ops, request } = await opsOf(table, deployed);
      assert.ok(request !== undefined && request.answers === ops.length, `${table}: its plan carries no request, or not all of it`);
      const [onServer, here] = await Promise.all([deployed, deployedInTab].map(async (on) => on.plan(await on.parse(`|${table}`))));
      assert.match(here!.sql, /^\s*(SELECT|WITH)\b/i, `${table} in the tab: ${here!.sql.slice(0, 120)}`);
      assert.ok(here!.columns.length > 0, `${table}: no column`);
      assert.deepEqual(here!.columns.map((c) => [c.name, c.type]), onServer!.columns.map((c) => [c.name, c.type]));
    });
  }

  it('the world\'s status, read through its class, plans on both contexts: each item\'s open version, the same columns', async () => {
    // the read the market's and the feed's pages make (test/deephaven/market-page.ts, feed-page.ts: on the server):
    // market::WorldItem, its data product's class, whose mapping keeps each item's open version (market.pure,
    // World_Latest) -- in the tab too, where the desk's data space reads it
    const world = 'market::WorldItem.all()->project(~[item:x|$x.item, state:x|$x.state, detail:x|$x.detail])';
    const [onServer, here] = await Promise.all([planner.parse(`|${world}`).then((q) => planner.plan(q)), inTab.parse(`|${world}`).then((q) => inTab.plan(q))]);
    assert.match(onServer.sql, /LAKE_OUT_ID == 999999999/, `on the server, the open version: ${onServer.sql}`);
    assert.match(here.sql, /^\s*SELECT\b[\s\S]*\bworld\b[\s\S]*LAKE_OUT_ID = 999999999/i, `in the tab, the open version: ${here.sql}`);
    assert.deepEqual(here.columns.map((c) => c.name), ['item', 'state', 'detail']);
    assert.deepEqual(here.columns.map((c) => [c.name, c.type]), onServer.columns.map((c) => [c.name, c.type]));
  });

  it('Black and Scholes, written as a textbook writes it, reaches the server as short formulas: each shared piece once', async () => {
    // the model's functions inlined write d1 wherever they read it -- each greek a thousand characters and more, which
    // the server parses in time growing faster than their length; the Deephaven target computes a subtree its columns
    // share once, as a helper column (DeephavenBatch.withShared), so no formula is long
    const options = sources.filter((q) => /::option(Chain|Book)\(/.test(q));
    assert.equal(options.length, 2, 'the page reads the option chain and the option book');
    for (const text of options) {
      const { ops } = await opsOf(text);
      const formulas = ops.flatMap((o) => (Object.values(o)[0]?.['columnSpecs'] as string[] | undefined) ?? []);
      const longest = formulas.reduce((a, b) => (b.length > a.length ? b : a), '');
      assert.ok(longest.length < 1_000, `${text}: its longest formula ${longest.length} characters: ${longest.slice(0, 200)}`);
      assert.ok(formulas.some((f) => /^price = .*__e\d+/.test(f)), `${text}: the price reads its shared pieces by name`);
    }
  });

  it('a watchlist starts on the market\'s five largest names, ranked on the server', async () => {
    // the watchlist itself is the person's (its pane's filter, saved with the page); its first names are the model's ranking
    const { ops } = await opsOf('market::screens::largestNames(5)');
    const kinds = ops.map((o) => Object.keys(o)[0]);
    const head = ops.findIndex((o) => o['head']?.['numRows'] === '5');
    assert.ok(head > 0 && kinds[head - 1] === 'sort', `the five largest: ${kinds.join(' ')}`);
  });
});
