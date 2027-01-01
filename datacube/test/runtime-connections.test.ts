// What a runtime runs on (src/runtime-connections.ts; docs/ONE_CONNECTION_DESK_2026_10_28.md step 5): each store a
// runtime binds and its connection, read from the model's elements -- a pointer followed, a Deephaven server's address
// and key reference read -- and where its grids run: the tab, one Deephaven server, or refused by name. A deployment
// runs on its live connection; in the tab, where a source loads it (src/runtime-engines.ts).

import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import { engineOf, runtimeConnections, runtimesOf } from '../src/runtime-connections.ts';
import type { HistoryDoor } from '../../engine-client/src/doors/history.ts';
import type { Roads } from '../src/app/services.ts';
import { roadTo, whereRuns } from '../src/roads.ts';
import { RuntimeEngines } from '../src/runtime-engines.ts';

const connection = (name: string, value: unknown): unknown => ({ _type: 'connection', package: 'p', name, connectionValue: value });
const relational = (databaseType: string, spec: unknown, auth: unknown = { _type: 'test' }): unknown =>
  ({ _type: 'RelationalDatabaseConnection', databaseType, datasourceSpecification: spec, authenticationStrategy: auth });
const deephaven = (host: string, port: number): unknown => relational('Deephaven',
  { _type: 'deephaven', host, port, useTls: true }, { _type: 'preSharedKey', keyVaultReference: 'dh.psk' });
const runtime = (name: string, bindings: readonly (readonly [string, string])[]): unknown => ({
  _type: 'runtime', package: 'p', name,
  runtimeValue: {
    _type: 'engineRuntime', connectionStores: [], mappings: [],
    connections: bindings.map(([store, conn]) => ({
      store: { path: store }, storeConnections: [{ id: 'c', connection: { _type: 'connectionPointer', connection: conn } }],
    })),
  },
});

const noWarehouse = { signedIn: () => undefined, live: () => { throw new Error('no warehouse here'); } };
const road = (o: Partial<Roads>): Roads => ({ legendLite: '', warehouse: '', by: {}, signIn: {}, ...o });

const elements = [
  connection('Duck', relational('DuckDB', { _type: 'duckDB' })),
  connection('Live', deephaven('localhost', 10000)),
  connection('Status', deephaven('localhost', 10000)),
  connection('Other', deephaven('dh.example', 10000)),
  runtime('InTab', [['s::DB', 'p::Duck']]),
  runtime('OnServer', [['s::DB', 'p::Live'], ['s::World', 'p::Status']]),
  runtime('Mixed', [['s::DB', 'p::Live'], ['s::World', 'p::Duck']]),
  runtime('TwoServers', [['s::DB', 'p::Live'], ['s::World', 'p::Other']]),
  runtime('Dangling', [['s::DB', 'p::Gone']]),
];

describe('what a runtime runs on', () => {
  it("reads each store's connection, a Deephaven server's address and its key's reference", () => {
    assert.deepEqual(runtimeConnections(elements, 'p::OnServer'), [
      { store: 's::DB', connection: 'p::Live', databaseType: 'Deephaven',
        deephaven: { host: 'localhost', port: 10000, useTls: true, keyVaultReference: 'dh.psk' } },
      { store: 's::World', connection: 'p::Status', databaseType: 'Deephaven',
        deephaven: { host: 'localhost', port: 10000, useTls: true, keyVaultReference: 'dh.psk' } },
    ]);
    assert.deepEqual(runtimeConnections(elements, 'p::InTab'), [{ store: 's::DB', connection: 'p::Duck', databaseType: 'DuckDB' }]);
  });

  it('runs a runtime on the tab, or on its one Deephaven server', () => {
    assert.deepEqual(engineOf('p::InTab', runtimeConnections(elements, 'p::InTab')), { kind: 'tab' });
    assert.deepEqual(engineOf('p::OnServer', runtimeConnections(elements, 'p::OnServer')),
      { kind: 'deephaven', server: { host: 'localhost', port: 10000, useTls: true, keyVaultReference: 'dh.psk' } });
  });

  it('refuses, by name, a runtime the model lacks, a connection it lacks, a server beside another database, two servers', () => {
    assert.throws(() => runtimeConnections(elements, 'p::Nope'), /the model declares no runtime p::Nope/);
    assert.throws(() => runtimeConnections(elements, 'p::Dangling'), /binds s::DB to p::Gone, which the model does not declare/);
    assert.throws(() => engineOf('p::Mixed', runtimeConnections(elements, 'p::Mixed')), /a Deephaven server beside another database/);
    assert.throws(() => engineOf('p::TwoServers', runtimeConnections(elements, 'p::TwoServers')), /binds two Deephaven servers/);
  });

  it('says what every runtime runs on, or why it cannot run', () => {
    const all = runtimesOf(elements);
    assert.deepEqual([...all.keys()], ['p::InTab', 'p::OnServer', 'p::Mixed', 'p::TwoServers', 'p::Dangling']);
    assert.deepEqual(all.get('p::InTab'), { engine: { kind: 'tab' }, connections: runtimeConnections(elements, 'p::InTab') });
    const mixed = all.get('p::Mixed');
    assert.ok(mixed instanceof Error && /beside another database/.test(mixed.message));
    const dangling = all.get('p::Dangling');
    assert.ok(dangling instanceof Error && /p::Gone/.test(dangling.message));
  });

  it('refuses a Deephaven connection whose sign-in is not a key by vault reference', () => {
    const bad = [connection('Bad', relational('Deephaven', { _type: 'deephaven', host: 'h', port: 1, useTls: true })),
      runtime('R', [['s::DB', 'p::Bad']])];
    assert.throws(() => runtimeConnections(bad, 'p::R'), /a key by vault reference/);
  });

  it("refuses, by name, a Deephaven connection that lacks its host, port, TLS or key's vault reference", () => {
    const key = { _type: 'preSharedKey', keyVaultReference: 'dh.psk' };
    const full = { _type: 'deephaven', host: 'h', port: 1, useTls: true };
    const of = (spec: unknown, auth: unknown = key): unknown[] =>
      [connection('Bad', relational('Deephaven', spec, auth)), runtime('R', [['s::DB', 'p::Bad']])];
    const { host: _h, ...noHost } = full;
    const { port: _p, ...noPort } = full;
    const { useTls: _t, ...noTls } = full;
    assert.throws(() => runtimeConnections(of(noHost), 'p::R'), /p::Bad: a Deephaven server names no host/);
    assert.throws(() => runtimeConnections(of(noPort), 'p::R'), /p::Bad: a Deephaven server names no port/);
    assert.throws(() => runtimeConnections(of(noTls), 'p::R'), /p::Bad: a Deephaven server does not say whether it/);
    assert.throws(() => runtimeConnections(of(full, { _type: 'preSharedKey' }), 'p::R'), /names no vault reference/);
    assert.equal(runtimeConnections(of(full), 'p::R')[0]?.deephaven?.port, 1);
  });
});

const deployment = (name: string, live?: string, history?: string): unknown => ({
  _type: 'lakehouseDeployment', package: 'p', name, deploys: [], sources: [],
  ...(live === undefined ? {} : { live: { connection: live, keep: [] } }),
  ...(history === undefined ? {} : { history: { connection: history, keep: [] } }),
});

describe('what a deployment runs on', () => {
  it('its live connection, or why it cannot be read', () => {
    const all = runtimesOf([...elements, deployment('OnServer2', 'p::Live'), deployment('Archive'), deployment('Lost', 'p::Gone')]);
    assert.deepEqual(all.get('p::OnServer2'), {
      engine: { kind: 'deephaven', server: { host: 'localhost', port: 10000, useTls: true, keyVaultReference: 'dh.psk' } },
      connections: [{ store: 'p::OnServer2', connection: 'p::Live', databaseType: 'Deephaven',
        deephaven: { host: 'localhost', port: 10000, useTls: true, keyVaultReference: 'dh.psk' } }],
      loads: 'live',
    });
    const why = (path: string): string => {
      const on = all.get(path);
      return on instanceof Error ? on.message : 'it runs';
    };
    assert.equal(why('p::Archive'), 'the deployment p::Archive has no live tables to read');
    assert.equal(why('p::Lost'), 'the deployment p::Lost runs live on p::Gone, which the model does not declare');
  });

  it("the tab's DuckDB, where its history alone is on one: an engine of its own, the same for every grid; on a database no page reaches, refused by name", async () => {
    const asked: string[] = [];
    const at = new RuntimeEngines({
      module: undefined as never, vault: {}, served: new Map(), deephaven: () => Promise.reject(new Error('no server here')),
      roads: road({}), warehouse: noWarehouse,
      histories: () => Promise.resolve({ of: (model: string, on: string) => { asked.push(`${model} ${on}`); return Promise.reject(new Error('asked')); } } as unknown as HistoryDoor),
    });
    const model = [connection('Duck', relational('DuckDB', { _type: 'duckDB' })), connection('Server', relational('BigQuery', { _type: 'bigQuery' })),
      deployment('Kept', undefined, 'p::Duck'), deployment('Other', undefined, 'p::Duck'), deployment('OnServer', undefined, 'p::Server')];
    const engines = await at.read(model);
    const kept = engines.rows('model', 'p::Kept');
    assert.ok(kept !== undefined && kept.runner === undefined);
    await assert.rejects(kept.engine.run('SELECT 1' as never, 0), /^Error: asked$/);
    assert.deepEqual(asked, ['model p::Kept']);
    assert.equal((await at.read(model)).rows('model', 'p::Kept')?.engine, kept.engine);
    assert.notEqual(engines.rows('model', 'p::Other')?.engine, kept.engine);
    assert.throws(() => engines.rows('model', 'p::OnServer'),
      /^Error: the deployment p::OnServer has no live tables to read, and its history is on BigQuery: a page reads one on DuckDB or Postgres or Snowflake$/);
  });

  it("in the tab, the source that loads it; one nothing loads is refused, never read as the project's own rows", async () => {
    const source = { on: ['p::InTab', 'p::Loaded'], start: () => Promise.reject(new Error('not started here')) };
    const engines = await new RuntimeEngines({
      module: undefined as never, vault: {}, served: new Map(source.on.map((on) => [on, source])),
      deephaven: () => Promise.reject(new Error('no server here')), histories: () => Promise.reject(new Error('no history here')),
      roads: road({}), warehouse: noWarehouse,
    }).read([connection('Duck', relational('DuckDB', { _type: 'duckDB' })), runtime('InTab', [['s::DB', 'p::Duck']]),
      runtime('Project', [['s::DB', 'p::Duck']]), deployment('Loaded', 'p::Duck'), deployment('Alone', 'p::Duck')]);
    assert.ok(engines.rows('model', 'p::InTab')?.live, 'a runtime the source serves');
    assert.ok(engines.rows('model', 'p::Loaded')?.live, 'the deployment the source loads');
    assert.equal(engines.rows('model', 'p::Project'), undefined, 'a runtime no source serves: the page plans and runs it');
    assert.throws(() => engines.rows('model', 'p::Alone'), /^Error: the deployment p::Alone lands its tables in this tab, and nothing here loads them$/);
    assert.throws(() => engines.rows('model', 'p::Nope'), /declares no runtime or deployment p::Nope/);
  });
});

describe('the road to a database outside the page', () => {
  const lite = 'http://lite.example';
  const warehouse = 'http://warehouse.example';
  const why = (o: Partial<Roads>): string => roadTo('Postgres', road(o)).why ?? 'it is reached';

  it('is the one config.json says, else the only one it names; never picked, and never another in its place', () => {
    assert.deepEqual(roadTo('Postgres', road({ legendLite: lite })), { by: 'server' });
    assert.deepEqual(roadTo('Postgres', road({ legendLite: lite, warehouse, by: { Postgres: 'server' } })), { by: 'server' });
    assert.match(why({}), /^Postgres is not reached from this page: it goes through lite's server or lite's warehouse, and config\.json names neither \(legendLite, warehouse\)$/);
    assert.match(why({ warehouse, by: { Postgres: 'server' } }), /config\.json names none \(legendLite\)$/);
    assert.match(why({ legendLite: lite, warehouse }), /names both .* do not say which one to go by$/);
    assert.deepEqual(roadTo('Postgres', road({ warehouse })), { by: 'warehouse' });
    assert.deepEqual(roadTo('Postgres', road({ legendLite: lite, warehouse, by: { Postgres: 'warehouse' } })), { by: 'warehouse' });
    assert.match(why({ legendLite: lite, by: { Postgres: 'Server' } }), /roads say 'Server', and it goes by 'server' or by 'warehouse'$/);
  });

  it('goes straight to Snowflake, whatever servers the page names; by lite\'s server it is refused with why', () => {
    const to = (o: Partial<Roads>) => roadTo('Snowflake', road(o));
    for (const o of [{}, { legendLite: lite, warehouse }, { by: { Snowflake: 'direct' } }]) assert.deepEqual(to(o), { by: 'direct' });
    assert.deepEqual(to({ legendLite: lite, by: { Snowflake: 'server' } }), { by: 'server' });
    // a link to the page may name any server, and none that it names is sent a person's token
    assert.match(to({ legendLite: 'https://evil.example', linked: true, by: { Snowflake: 'server' } }).why ?? '', /your Snowflake token goes to the server that config\.json names/);
    assert.match(to({ by: { Snowflake: 'server' } }).why ?? '', /config\.json names none \(legendLite\)$/);
    assert.match(to({ by: { Snowflake: 'warehouse' } }).why ?? '', /roads say 'warehouse', and it goes by 'direct' or by 'server'$/);
  });

  const model = [connection('Server', relational('Postgres', { _type: 'static' })), connection('Duck', relational('DuckDB', { _type: 'duckDB' })),
    deployment('OnServer', undefined, 'p::Server'), deployment('Kept', undefined, 'p::Duck'), runtime('Asks', [['s::DB', 'p::Server']]),
    runtime('Here', [['s::DB', 'p::Duck']]), runtime('Both', [['s::DB', 'p::Server'], ['s::Other', 'p::Duck']]),
    connection('Cloud', relational('Snowflake', { _type: 'snowflake' })), deployment('OnCloud', undefined, 'p::Cloud')];

  it('is said where a person chooses, or why there is none', () => {
    const runs = whereRuns(model, road({ legendLite: lite }));
    assert.deepEqual(['p::OnServer', 'p::Kept', 'p::Asks', 'p::Here', 'p::OnCloud'].map(runs),
      [{ on: "Postgres, through lite's server" }, { on: 'DuckDB' }, { on: "Postgres, through lite's server" }, {}, { on: 'Snowflake, straight from this page' }]);
    assert.match(whereRuns(model, road({}))('p::OnServer').why ?? '', /^Postgres is not reached from this page/);
  });

  it('refuses a runtime that binds one beside another database', () => {
    const both = runtimesOf(model).get('p::Both');
    assert.ok(both instanceof Error && /binds a Postgres database beside another: s::DB on Postgres, s::Other on DuckDB/.test(both.message));
  });
});
