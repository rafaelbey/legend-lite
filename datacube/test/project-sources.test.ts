// What a project offers a grid (src/project-sources.ts), by legend-lite's own compiler: a data space's classes and a
// deployment's tables, each opened as the query a saved query keeps -- printed, read back (saved-queries.ts) and planned
// where it says it runs.

import { sessionExpired, SessionExpired, type LiveWarehouse, type WarehouseSession } from '../../engine-client/src/warehouse-session.ts';
import { deploymentAsks } from '../src/app/deployment-asks.ts';
import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import { lambda } from '../../pure-protocol/src/index.ts';
import type { Query } from '../../query-store/src/wire.ts';
import { deploymentFor, modelShelf, tableShelf, type Offer, type Shelf } from '../src/project-sources.ts';
import { deploymentPick } from '../src/app/project-picks.ts';
import type { LitePlanner } from '../src/lite-planner.ts';
import type { ModelOptions } from '../src/planner.ts';
import type { CubeSnapshot } from '../src/snapshot.ts';
import { savedQueryOpened, savedQueryRead, type DeploymentOf } from '../src/saved-queries.ts';
import { sourceColumns } from '../src/source-columns.ts';
import { loadLibrary } from '../src/pure-library.ts';
import { WarehouseGrids, type PageWarehouses } from '../src/warehouse-grids.ts';
import { plannerFor } from './catalog-builder.ts';

const MODEL = `
###Pure
Enum t::Side { BUY, SELL }
Class t::Order { id: String[1]; side: t::Side[1]; qty: Integer[0..1]; note: String[0..1]; fills: t::Fill[*]; }
Class t::Fill { id: String[1]; }
Class t::Book { name: String[1]; order: t::Order[0..1]; }
Class <<temporal.businesstemporal>> t::Rated { firm: String[1]; }
Class t::Rating extends t::Rated { grade: String[1]; }
Class <<temporal.bitemporal>> t::Limit { amount: Integer[1]; }

###Relational
Database t::Topics
(
  Table "orders.v1" (ID VARCHAR(20) PRIMARY KEY, SIDE VARCHAR(4), QTY INTEGER)
  Table "news.v1" (STORY VARCHAR(20) PRIMARY KEY)
)
Database t::Ref
(
  Table RATING (FIRM VARCHAR(20) PRIMARY KEY, GRADE VARCHAR(4), FROM_Z DATE, THRU_Z DATE,
    milestoning ( business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z, INFINITY_DATE = %9999-12-31) ))
  Table AMOUNT (AMOUNT INTEGER PRIMARY KEY, FROM_Z DATE, THRU_Z DATE, IN_Z TIMESTAMP, OUT_Z TIMESTAMP,
    milestoning ( business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z, INFINITY_DATE = %9999-12-31),
      processing(PROCESSING_IN = IN_Z, PROCESSING_OUT = OUT_Z, INFINITY_DATE = %9999-12-31T00:00:00) ))
)
Database t::DB ( include Ingest t::Feed )

###Lakehouse
Ingest t::Feed Delta<JSON>
[
  ORDERS( |#>{t::Topics."orders.v1"}# ) pk=[ ID ] writeMode=AppendOnly;
]
Ingest t::News Delta<JSON>
[
  'THE NEWS'( |#>{t::Topics."news.v1"}# ) pk=[ STORY ] writeMode=AppendOnly;
]
Deployment t::OnServer { deploys: [ t::Feed ]; sources: [ t::Brokers: [ t::Topics ] ]; live: t::Server keep [ appended: all ]; }
Deployment t::InTheTab { deploys: [ t::Feed ]; sources: [ t::World: [ t::Topics ] ]; live: t::Tab keep [ appended: all ]; }

###DataProduct
DataProduct t::Orders
{
  title: 'Orders'
  accessPoints: [
    model Model { mapping: t::Mapping; } [
    ],
    tables [
      all: LH(|#I{t::Feed.ORDERS}#),
      bySide: LH({side: String[1], least: Integer[1]|#I{t::Feed.ORDERS}#->filter(r|($r.SIDE == $side) && ($r.QTY >= $least))}),
      ofSides: LH({sides: String[*]|#I{t::Feed.ORDERS}#->filter(r|$r.SIDE->in($sides))})
    ]
  ]
}

###Mapping
Mapping t::Mapping
(
  *t::Order: Relational { ~mainTable [t::DB] ORDERS
    id: [t::DB] ORDERS.ID, side: EnumerationMapping Sides: [t::DB] ORDERS.SIDE, qty: [t::DB] ORDERS.QTY }
  *t::Book: Relational { ~mainTable [t::DB] ORDERS order ( id: [t::DB] ORDERS.ID ) }
  t::Side: EnumerationMapping Sides { BUY: ['BUY'], SELL: ['SELL'] }
)
Mapping t::RefMapping
(
  *t::Rating: Relational { ~mainTable [t::Ref] RATING firm: [t::Ref] RATING.FIRM, grade: [t::Ref] RATING.GRADE }
  *t::Limit: Relational { ~mainTable [t::Ref] AMOUNT amount: [t::Ref] AMOUNT.AMOUNT }
)

###Connection
RelationalDatabaseConnection t::Server
{
  store: t::DB; type: Deephaven;
  specification: Deephaven { host: 'localhost'; port: 10000; useTls: false; };
  auth: PreSharedKey { keyVaultReference: 'dh.psk'; };
}
RelationalDatabaseConnection t::Tab { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
RelationalDatabaseConnection t::Brokers
{
  store: t::Topics; type: Kafka; specification: Kafka { bootstrapServers: '127.0.0.1:19092'; }; auth: Test;
}
RelationalDatabaseConnection t::World { store: t::Topics; type: Simulated; specification: Simulated { world: 'market'; }; auth: Test; }

###Runtime
Runtime t::TabRuntime { mappings: [ t::Mapping ]; connections: [ t::DB: [ c: t::Tab ] ]; }
Runtime t::RefRuntime { mappings: [ t::RefMapping ]; connections: [ t::Ref: [ c: t::Tab ] ]; }

###DataSpace
DataSpace t::space::Orders
{
  executionContexts: [ { name: 'model'; mappingProvider: t::Orders.model; } ];
  defaultExecutionContext: 'model';
}
DataSpace t::Desk
{
  executionContexts:
  [
    { name: 'tab'; title: 'In this tab'; mappingProvider: t::Orders.model; defaultRuntime: t::TabRuntime; },
    { name: 'ratings'; mapping: t::RefMapping; defaultRuntime: t::RefRuntime; }
  ];
  defaultExecutionContext: 'tab';
  title: 'The desk';
}
`;

const planner = plannerFor(MODEL, 't::TabRuntime');
// a query is opened from the kinds of element it asks for, and nothing else of the project
const reading = { elements: (model: string, kinds?: readonly string[]) => planner.modelElements(model, kinds), parse: (text: string) => planner.parse(text) };
const models = async (): Promise<Shelf> => modelShelf(await reading.elements(MODEL), (...of) => planner.mapped(MODEL, ...of));
const tables = async (): Promise<Shelf> => tableShelf(await reading.elements(MODEL), await planner.tables(MODEL));

const named = (offers: readonly Offer[], name: string): Offer => {
  const found = offers.find((o) => o.name === name);
  assert.ok(found, name);
  return found;
};

/** An offer as the record a saved query keeps of it. */
async function record(offer: Offer, values: readonly string[] = []): Promise<Query> {
  const { query, executionContext } = await offer.read(values, (text) => planner.parse(text));
  return { id: offer.name, name: offer.name, groupId: 't', artifactId: 't', versionId: '1',
    content: await planner.print(lambda([], query), 'standard'), executionContext };
}

/** The record opened as a page opens a saved query and planned where it runs: its place and its columns. */
async function opened(q: Query, on?: DeploymentOf): Promise<{ place: string; columns: string[]; sql: string }> {
  const at = (runtime: string, how: ModelOptions): LitePlanner => plannerFor(MODEL, runtime, how.mapping === undefined ? {} : { mapping: how.mapping });
  const read = await savedQueryOpened(q, MODEL, reading, at, on);
  const there = at(read.runtime, read.how);
  const columns = await sourceColumns(there, read.source);
  return { place: read.runtime, columns: columns.map((c) => `${c.name}:${c.type}`), sql: (await there.plan(lambda([], read.source))).sql };
}

describe('the models a project offers, each through a data space', () => {
  it('a place each execution context, one that names no runtime said', async () => {
    assert.deepEqual((await models()).places, [
      { id: 't::space::Orders model', title: 't::space::Orders: model', why: 'it names no runtime' },
      { id: 't::Desk tab', title: 'The desk: In this tab' },
      { id: 't::Desk ratings', title: 'The desk: ratings' },
    ]);
  });

  it('the classes the context maps, a data product\'s model among them; opened on its runtime, an enumeration a column', async () => {
    const offers = (await models()).at('t::Desk tab');
    assert.deepEqual(offers.map((o) => [o.name, o.of, o.kind]), [['Order', 't', 'class'], ['Book', 't', 'class']]);
    const q = await record(named(offers, 'Order'));
    assert.equal(q.content, '|t::Order.all()->project(~[id:x|$x.id, side:x|$x.side, qty:x|$x.qty])');
    assert.deepEqual(q.executionContext, { _type: 'dataSpaceExecutionContext', dataSpacePath: 't::Desk', executionKey: 'tab' });
    const at = await opened(q);
    assert.deepEqual([at.place, at.columns], ['t::TabRuntime', ['id:String', 'side:String', 'qty:Integer']]);
  });

  it('a class opens on what its mapping maps of it, and one it maps nothing of that a grid shows is refused', async () => {
    const offers = (await models()).at('t::Desk tab');
    assert.doesNotMatch((await record(named(offers, 'Order'))).content, /note/);
    await assert.rejects(record(named(offers, 'Book')), /^Error: t::Mapping maps no property of t::Book a grid can show$/);
  });

  it('a class that keeps versions asks for its dates, the latest offered', async () => {
    const offers = (await models()).at('t::Desk ratings');
    assert.deepEqual(named(offers, 'Rating').asks, [{ name: 'business date', type: 'Date', value: '%latest' }]);
    assert.deepEqual(named(offers, 'Limit').asks.map((a) => a.name), ['processing date', 'business date']);
    const q = await record(named(offers, 'Rating'), ['2026-12-22']);
    assert.match(q.content, /^\|t::Rating\.all\(%2026-12-22\)->project/);
    assert.match((await opened(q)).sql, /2026-12-22/);
    await opened(await record(named(offers, 'Limit'), ['%latest', '%latest']));
    await assert.rejects(record(named(offers, 'Rating'), [' ']), /business date needs a value/);
  });
});

describe('the tables a project offers, each on a deployment', () => {
  it('a place each deployment, offering what it loads, and what none loads with why', async () => {
    const shelf = await tables();
    assert.deepEqual(shelf.places.map((p) => p.id), ['t::OnServer', 't::InTheTab']);
    assert.deepEqual(shelf.at('t::InTheTab').map((o) => [o.of, o.name, o.kind, o.why]), [
      ['t::Feed', 'ORDERS', 'dataset', undefined],
      ['t::News', 'THE NEWS', 'dataset', 'no deployment loads it'],
      ['t::Orders', 'all', 'access point', undefined],
      ['t::Orders', 'bySide', 'access point', undefined],
      ['t::Orders', 'ofSides', 'access point', undefined],
    ]);
    assert.deepEqual(shelf.at(undefined).map((o) => o.name), ['THE NEWS'], 'before a deployment is chosen');
  });

  it('opened on its deployment: a dataset, and an access point with its values', async () => {
    const offers = (await tables()).at('t::OnServer');
    const orders = await record(named(offers, 'ORDERS'));
    assert.equal(orders.content, '|#I{t::Feed.ORDERS}#');
    assert.deepEqual(orders.executionContext, { _type: 'ingestExecutionContext', ingestDefinitionPath: 't::Feed', dataSet: 'ORDERS' });
    assert.deepEqual(named(offers, 'bySide').asks.map((a) => `${a.name} ${a.type}`), ['side String', 'least Integer']);
    const bySide = await record(named(offers, 'bySide'), ["it's", ' 10 ']);
    assert.equal(bySide.content, "|#P{t::Orders.bySide('it\\'s', 10)}#");
    assert.deepEqual(bySide.executionContext, { _type: 'dataProductLakehouseAccessExecutionContext', dataProductPath: 't::Orders', accessGroupId: 'tables', accessPointId: 'bySide' });
    for (const on of ['t::OnServer', 't::InTheTab']) {
      for (const q of [orders, bySide]) {
        assert.deepEqual(await opened(q, () => Promise.resolve(on)).then((o) => [o.place, o.columns]),
          [on, ['ID:String', 'SIDE:String', 'QTY:Integer']], `${q.content} on ${on}`);
      }
    }
  });

  it('a dataset that keeps business dates is asked for a day, the latest offered, and a batch; either may be left empty', async () => {
    const dated = `###Lakehouse
Ingest t::Positions Delta<CSV> businessTemporalField=AS_OF writeMode=BatchMilestonedBusinessTemporal
[ POSITION( ID: Varchar(12)[1], AS_OF: StrictDate[1], QTY: Int ) pk=[ ID ]; ]
Ingest t::Plain Delta<CSV> writeMode=BatchMilestoned [ PLAIN( ID: Varchar(12)[1] ) pk=[ ID ]; ]
Deployment t::Kept { deploys: [ t::Positions, t::Plain ]; history: t::Lake; }
###Relational
Database t::Store ( )
###Connection
RelationalDatabaseConnection t::Lake { store: t::Store; type: DuckDB; specification: DuckDB { path: 'lake.duckdb'; }; auth: Test; }
`;
    const offers = tableShelf(await planner.modelElements(dated), await planner.tables(dated)).at('t::Kept');
    assert.deepEqual(named(offers, 'PLAIN').asks, []);
    const position = named(offers, 'POSITION');
    assert.deepEqual(position.asks, [
      { name: 'Business date', type: 'Date', value: '%latest', means: '%latest: the rows with no end; empty: every row' },
      { name: 'Batch', type: 'Integer', value: '', means: 'empty: as known now' },
    ]);
    const every = '|#I{t::Positions.POSITION}#';
    const day = '->meta::external::catalog::dataProduct::transformation::asOf(%2026-11-25)';
    const batch = `->meta::lakehouse::forVectorJSON('{"t__Positions": {"batchId": 2}}')`;
    for (const [values, content] of [[['2026-11-25', ''], every + day], [['%2026-11-25', ' 2 '], every + day + batch],
      [position.asks.map((a) => a.value), every + day.replace('%2026-11-25', '%latest')], [['', ' '], every], [['', '2'], every + batch]] as const) {
      const q = await record(position, values);
      assert.equal(q.content, content);
      assert.deepEqual(q.executionContext, { _type: 'ingestExecutionContext', ingestDefinitionPath: 't::Positions', dataSet: 'POSITION' });
      const read = await planner.parse(q.content);
      assert.deepEqual((await sourceColumns(plannerFor(dated, 't::Kept'), read.body[0]!)).map((c) => c.name).slice(0, 3), ['ID', 'AS_OF', 'QTY'], content);
    }
    for (const wrong of ['1.5', '0', '-2', 'two', "2}}')"]) {
      await assert.rejects(record(position, ['', wrong]), { message: `Batch is a whole number from 1, or empty for now: '${wrong}' is neither` });
    }
  });

  it('a saved query over a table is refused by a host that reads no deployment', async () => {
    const q = await record(named((await tables()).at('t::OnServer'), 'all'));
    await assert.rejects(savedQueryRead(q, MODEL, reading),
      /^Error: the query reads the access point all of t::Orders, which is read on a deployment that loads it: this host reads none$/);
  });

  it('a parameter\'s saved value reaches an access point\'s values', async () => {
    const q: Query = {
      ...await record(named((await tables()).at('t::OnServer'), 'bySide'), ['BUY', '1']),
      content: '{side: String[1]|#P{t::Orders.bySide($side, 1)}#}', defaultParameterValues: [{ name: 'side', content: "'SELL'" }],
    };
    assert.match((await opened(q, () => Promise.resolve('t::InTheTab'))).sql, /SELL/);
    const inAList = { ...q, content: "{side: String[1]|#P{t::Orders.ofSides([$side, 'BUY'])}#}" };
    assert.match((await opened(inAList, () => Promise.resolve('t::InTheTab'))).sql, /'SELL'.*'BUY'/s);
  });
});

describe('the deployment a query over a table runs on', () => {
  const orders = { of: 't::Feed', name: 'ORDERS', accessPoint: false };

  it('the one that loads it; of several, the one chosen; none, why', async () => {
    const all = await planner.tables(MODEL);
    const asked: (readonly string[])[] = [];
    const choose = (on: readonly string[]): Promise<string | undefined> => { asked.push(on); return Promise.resolve(on[1]); };
    assert.equal(await deploymentFor(orders, all, choose), 't::InTheTab');
    assert.deepEqual(asked, [['t::OnServer', 't::InTheTab']]);
    const one = all.map((t) => ({ ...t, on: t.on.slice(0, 1) }));
    assert.equal(await deploymentFor(orders, one, choose), 't::OnServer', 'nothing to choose');
    assert.equal(asked.length, 1);
    await assert.rejects(deploymentFor(orders, all, () => Promise.resolve(undefined)), /no deployment was chosen to read the dataset ORDERS of t::Feed on/);
    await assert.rejects(deploymentFor({ ...orders, of: 't::News', name: 'THE NEWS' }, all, choose),
      /the dataset THE NEWS of t::News cannot be read: no deployment loads it/);
    await assert.rejects(deploymentFor({ ...orders, name: 'GONE' }, all, choose), /its project has no dataset GONE of t::Feed/);
  });

  it('is not asked for where one alone opens on this page, and says why where none does', async () => {
    const on = (name: string, connection: string, databaseType: string): unknown[] => [
      { _type: 'connection', package: 'p', name: connection, connectionValue: { _type: 'RelationalDatabaseConnection', databaseType,
        datasourceSpecification: { _type: 'static' }, authenticationStrategy: { _type: 'test' } } },
      { _type: 'lakehouseDeployment', package: 'p', name, history: { connection: `p::${connection}` } }];
    const read = (elements: unknown[], names: string[]) => ({
      parse: () => Promise.reject(new Error('unasked')), tsItem: () => Promise.reject(new Error('unasked')), elements: async () => elements,
      roads: { legendLite: '', warehouse: '', by: {}, signIn: {} },
      project: { mapped: async () => [], tables: async () => [{ of: 't::Feed', name: 'ORDERS', accessPoint: false, view: false, businessDates: false, on: names, why: null }] },
    });
    const asks = () => assert.fail('a window was opened') as never;
    const [dev, prod, more] = [on('Dev', 'Duck', 'DuckDB'), on('Prod', 'Pg', 'Postgres'), on('More', 'Pg2', 'Postgres')];
    assert.equal(await deploymentPick(asks, 'q', orders, read([...dev, ...prod], ['p::Dev', 'p::Prod']), 'm'), 'p::Dev');
    await assert.rejects(deploymentPick(asks, 'q', orders, read([...prod, ...more], ['p::Prod', 'p::More']), 'm'),
      /ORDERS of t::Feed cannot be read: p::Prod: Postgres is not reached .*; p::More: Postgres is not reached/);
  });
});

describe('a command given to a deployment', () => {
  it('that failed says so by whether it landed nothing or may have, where the grids are read again', async () => {
    for (const [thrown, lines, again] of [[new Error('permission denied'), 'Nothing landed: permission denied', 0],
      [Object.assign(new Error('How it ended is not known.'), { kind: 'OUTCOME_UNKNOWN' }), 'How it ended is not known.', 1]] as const) {
      let read = 0;
      const said = await deploymentAsks('m', 't::D', [], [], { queryRun: () => Promise.reject(thrown), deploymentRun: () => Promise.reject(thrown) }, () => { read += 1; }).run({ deploy: true } as never);
      assert.deepEqual([said.lines.map((l) => l.text), read, said.refused ?? false], [[lines], again, again === 0]);
    }
  });
});

describe('a deploy of a deployment', () => {
  it('is offered whatever it deploys, and says each access point, each table that none of its ingests has, or that its tables are made', async () => {
    const said = async (rows: (string | null)[][]): Promise<string[]> => {
      // an answer with no rows says no columns where lite's server gives it
      const answer = { columns: (rows.length === 0 ? [] : ['access_point', 'name', 'kind']).map((name) => ({ name, type: 'String' })), rows, next: [] };
      const asks = deploymentAsks('m', 't::D', [], [], { queryRun: () => Promise.reject(new Error('unasked')), deploymentRun: () => Promise.resolve(answer) } as never, () => undefined);
      return (await asks.run({ deploy: {} })).lines.map((l) => l.text);
    };
    assert.deepEqual(await said([['t::Desk.now', 't__Desk.now', 'view'], ['t::Desk.live', null, 'left out: its target is Deephaven'], [null, 'main.OLD', 'table of no ingest it deploys']]),
      ['t::Desk.now is deployed as the view t__Desk.now.', 't::Desk.live: left out: its target is Deephaven.', 'main.OLD: table of no ingest it deploys.']);
    assert.deepEqual(await said([]), ['Its tables are made.']);
  });
});

describe("a lakehouse's rows through lite's warehouse", () => {
  const model = `###Lakehouse
Ingest t::Feed Delta<CSV(parseHeader=true)> writeMode=BatchMilestoned [ FILL( ID: Varchar(8)[1], AT: StrictDate[1], N: Double[1] ) pk=[ ID ]; ]
Deployment t::On { deploys: [ t::Feed ]; history: t::Lake; }
###Relational
Database t::DB ( )
###Connection
RelationalDatabaseConnection t::Lake { store: t::DB; type: Postgres; specification: Static { name: 'shop'; host: 'h'; port: 1; }; auth: Test; }
`;
  const session = (principal: string, token = 'first', baseUrl = 'https://w'): WarehouseSession => ({ principal, token, baseUrl, expiresAt: '' });
  /** A page's warehouse, `on` signed in; what each engine it opened read, as whom and by which token. */
  function page(on: { session?: WarehouseSession; expired?: boolean }): { readonly warehouse: PageWarehouses; readonly read: string[] } {
    const read: string[] = [];
    return { read, warehouse: {
      signedIn: () => on.session && { session: on.session, objects: [{ schema: 'public', name: 'fill', kind: 'TABLE', catalog: 'shop', databaseType: 'Postgres', columns: [] }] },
      live: (first) => {
        let its = first;
        const execute = async (): Promise<unknown> => {
          if (on.expired) {
            throw Object.assign(new SessionExpired(its.baseUrl, its.principal), { signInAgain: async () => { on.session = its = session(its.principal, 'again'); on.expired = false; } });
          }
          read.push(`${its.principal} ${its.token}`);
          return { columns: [], rowCount: 0 };
        };
        return { execute, renew: (s: WarehouseSession) => { assert.equal(s.principal, its.principal); its = s; } } as unknown as LiveWarehouse;
      },
    } };
  }
  const query = '|#I{t::Feed.FILL}#';
  const grid = (grids: WarehouseGrids, how: ModelOptions = {}) => {
    const { runner } = grids.rows('Postgres', 'shop', model, 't::On', how);
    return async (text = query) => runner.run(await plannerFor(model, 't::On').parse(text), { epoch: 1 } as CubeSnapshot);
  };

  it('are read by who opened each grid, their session renewed, whoever signs in after', async () => {
    const on: Parameters<typeof page>[0] = {};
    const { warehouse, read } = page(on);
    const grids = new WarehouseGrids(plannerFor('', 'local::RT'), warehouse, '');
    const alices = grid(grids);
    await assert.rejects(alices(), /nobody is signed in to it/);
    on.session = session('alice');
    await alices();
    on.session = session('bob');
    await grid(grids)();
    await alices();
    on.session = session('alice', 'second');
    await alices();
    assert.deepEqual(read, ['alice first', 'bob first', 'alice first', 'alice second']);
    // the sign-in ended: the same person signs in again where it says so
    on.expired = true;
    const expired = await alices().then(() => assert.fail('it was read'), (e: unknown) => sessionExpired(e));
    await expired!.signInAgain!('pw');
    await alices();
    assert.equal(read.at(-1), 'alice again');
  });

  it("come from the warehouse the page's settings name and from no other", async () => {
    const { warehouse, read } = page({ session: session('alice', 'first', 'https://other') });
    await assert.rejects(grid(new WarehouseGrids(plannerFor('', 'local::RT'), warehouse, 'https://w/'))(), /at https:\/\/w\/, and you are signed in to the one at https:\/\/other/);
    assert.deepEqual(read, []);
  });

  it("are read by a query that calls DataCube's library, and by none that asks who is querying", async () => {
    const { warehouse, read } = page({ session: session('alice') });
    const grids = new WarehouseGrids(plannerFor('', 'local::RT'), warehouse, '');
    const called = `${query}->timeseries::mean(over(~[ID], [~AT->ascending()], rows(-2, 0)), ~N, 3, ~mean3)`;
    await grid(grids)(called);
    await grid(grids, { overLibrary: { model, library: await loadLibrary() } })(called);
    assert.equal(read.length, 2);
    await assert.rejects(grid(grids)(`${query}->filter(f|$f.ID == currentUserId())`), /asks who is querying/);
    assert.equal(read.length, 2);
  });
});
