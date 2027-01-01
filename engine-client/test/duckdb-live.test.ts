// The live DuckDB (duckdb-live.ts, docs/DUCKDB_LIVE_2026_10_25.md L1) against a real DuckDB-WASM, its tables an ingest's
// datasets landed by the planner's plans (an ingest's plans, docs/DESK_DATA_ROADMAP_2026_10_29.md C0): what a grid's
// reader is told and when, what runs again at an emit and what does not, a keyed table's latest row a key, a table's
// retention, and one snapshot an emit -- every statement each connection is sent, counted. What a test reads of a table
// is its own SQL, on a connection of its own: a test is not a host (tools/guards/host_sql.txt reads product sources).

import assert from 'node:assert/strict';
import { after, before, describe, it } from 'node:test';

import { DuckDbEngine, type ArrowishConnection } from '../src/duckdb.ts';
import type { RawTable } from '../src/engine.ts';
import { LiveDuckDb, type DuckDbLiveReader, type LiveRows } from '../src/duckdb-live.ts';
import type { WasmGrammar } from '../src/legend/wasm-grammar.ts';
import type { LiveEvent } from '../src/live.ts';
import type { NodeDuckDb } from '../src/node-require.ts';
import { startNodeDuckDb } from './node-database.ts';
import type { Plan } from '../src/relation-type.ts';
import { runfilesFromEnv } from '../../tools/js/runfiles.mts';
import { loadPlanner } from './planner.ts';
import { asTest, unplanned } from './unplanned.ts';

let db: NodeDuckDb;

/** The planner, which writes every statement the live engine runs (D5). */
let planner: WasmGrammar;

/** Every statement sent on a connection the live engine opened, by the connection (0: the writer's, then each reader's). */
const sent: string[][] = [];

/** Called with each statement once it is sent, on whichever connection: a test's write landing at a chosen moment. */
let afterSent: ((sql: string) => void) | null = null;

/** A connection of `db`'s that counts what it is sent. */
function counted(): ArrowishConnection {
  const conn = db.connect() as ArrowishConnection;
  const mine: string[] = [];
  sent.push(mine);
  return new Proxy(conn, {
    get(target, property) {
      const member: unknown = Reflect.get(target, property);
      if (typeof member !== 'function') return member;
      return (...args: unknown[]) => {
        const answer = (member as (...a: unknown[]) => unknown).apply(target, args);
        if (property === 'close') mine.push('closed');
        if (property === 'query' || property === 'send') {
          mine.push(String(args[0]));
          afterSent?.(String(args[0]));
        }
        return answer;
      };
    },
  });
}

/** The tables' ingest: four datasets of one delta (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5), appended (the prints
 *  keeping their latest 10) or batch milestoned, kept current. */
const MODEL = `###Lakehouse
Ingest live::Feed Delta<JSON>
[
  PRINTS( SYMBOL: Varchar(8), SEQ: BigInt[1], PRICE: Double ) pk=[ SEQ ] writeMode=AppendOnly retention=LastRows(10);
  NEWS( HEADLINE: Varchar(200)[1] ) pk=[ HEADLINE ] writeMode=AppendOnly;
  QUOTES( SYMBOL: Varchar(8)[1], BID: Double, ASK: Double ) pk=[ SYMBOL ] writeMode=BatchMilestoned;
  TAPE( SEQ: BigInt[1], PRINT_TIME: Timestamp, LIVE: Boolean ) pk=[ SEQ ] writeMode=AppendOnly;
]

###Relational
Database live::DB
(
  include Ingest live::Feed
)
`;

/** Datasets' landings, asked of the planner as the tab's live market asks them. */
const ask = (tables: readonly string[], model = MODEL, deployment?: string) => planner.ingestPlans({
  databaseType: 'DuckDB', model, tables: tables.map((table) => ({ database: 'live::DB', schema: 'default', table })), held: 'batch',
  ...(deployment === undefined ? {} : { deployment }),
});

/** A topic's trades, and materialized views of them, deployed on a live target: one appended, one kept by key, one over
 *  that one (docs/designs/2026-12-24-materialized-views-and-availability.md). */
const VIEWS = `###Relational
Database live::Topics
(
  Table "tp.trades.v1" (ID VARCHAR(20) PRIMARY KEY, DESK VARCHAR(8), QTY BIGINT)
)

###Lakehouse
Ingest live::Seen Delta<JSON>
[
  TRADES( |#>{live::Topics."tp.trades.v1"}# ) pk=[ ID ] writeMode=AppendOnly;
  BIG( |#I{live::Seen.TRADES}#->filter(r|$r.QTY > 100)->select(~[ID, DESK, QTY]) ) writeMode=AppendOnly;
]
Ingest live::Views
[
  BY_DESK( |#I{live::Seen.TRADES}#->groupBy(~[DESK], ~[QTY: x | $x.QTY : y | $y->sum()]) ) pk=[ DESK ] writeMode=BatchMilestoned;
  BUSY( |#I{live::Views.BY_DESK}#->filter(r|$r.QTY > 150)->select(~[DESK, QTY]) ) writeMode=AppendOnly;
]
Deployment live::D
{
  deploys: [ live::Seen, live::Views ]; sources: [ live::World: [ live::Topics ] ];
  live: live::InTab keep [ appended: LastRows(4) ];
}

###Relational
Database live::DB
(
  include Ingest live::Seen
  include Ingest live::Views
)

###Connection
RelationalDatabaseConnection live::InTab { store: live::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
RelationalDatabaseConnection live::World { store: live::Topics; type: Simulated; specification: Simulated { world: 'market'; }; auth: Test; }
`;

/** The same trades under four views: one that keeps a row a desk and so refuses a desk's second trade, one over that
 *  one, one over that again, and one that reads none of them. */
const REFUSING = `${VIEWS.slice(0, VIEWS.indexOf('Ingest live::Views'))}Ingest live::Views
[
  A_DESK( |#I{live::Seen.TRADES}#->select(~[DESK, QTY]) ) pk=[ DESK ] writeMode=BatchMilestoned;
  OVER( |#I{live::Views.A_DESK}#->select(~[DESK, QTY]) ) writeMode=AppendOnly;
  TOP( |#I{live::Views.OVER}#->select(~[DESK]) ) writeMode=AppendOnly;
]
${VIEWS.slice(VIEWS.indexOf('Deployment live::D')).replace('LastRows(4)', 'LastRows(2)')}`;

/** `trades`, each its id, desk and quantity. */
function trades(...rows: [string, string, number][]): [number, LiveRows] {
  return [rows.length, {
    ID: { text: rows.map((r) => r[0]), pick: (i) => i },
    DESK: { text: rows.map((r) => r[1]), pick: (i) => i },
    QTY: { integers: (i) => rows[i]![2] },
  }];
}

/** A live engine of its own, its tables made by their plans and declared: emitted by the test, no timer. `whole`: its
 *  connections read each result in one round trip (duckdb.ts), as the tab's live market's are. */
async function opened(whole = false): Promise<LiveDuckDb> {
  sent.length = 0;
  const [begin, commit] = await planner.hostOperations('DuckDB', [
    { op: 'transaction', step: 'begin' },
    { op: 'transaction', step: 'commit' },
  ]);
  const live = await LiveDuckDb.open({ connect: () => new DuckDbEngine(counted(), { whole }),
    transaction: { begin: begin ?? [], commit: commit ?? [] }, timer: false });
  const names = ['PRINTS', 'NEWS', 'QUOTES', 'TAPE'];
  const plans = await ask(names);
  await live.declare(names.map((name, i) => ({ name, held: 'batch', plans: plans[i]! })));
  return live;
}

/** A table read by the test itself, on a connection of its own. */
async function look(sql: string): Promise<RawTable> {
  const engine = new DuckDbEngine(db.connect() as ArrowishConnection);
  try {
    return await asTest(engine).run(unplanned(sql), 0);
  } finally {
    await engine.close();
  }
}

const SYMBOLS = ['AAPL', 'MSFT', 'NVDA'];

/** `n` prints, sequenced from `from`, each of SYMBOLS[i % 3] (or `symbol`), priced 100 + its sequence. */
function prints(from: number, n: number, symbol?: number): [number, LiveRows] {
  return [n, {
    SYMBOL: { text: SYMBOLS, pick: (i) => symbol ?? i % 3 },
    SEQ: { integers: (i) => from + i },
    PRICE: { doubles: (i) => 100 + from + i },
  }];
}

const plan = (sql: string, ...columns: [string, string][]): Plan => ({ sql: unplanned(sql), columns: columns.map(([name, type]) => ({ name, type })) });
const COUNT = plan('SELECT count(*) AS n FROM PRINTS', ['n', 'Integer']);
const NEWS = plan('SELECT count(*) AS n FROM NEWS', ['n', 'Integer']);
const value = (r: { columns: readonly { values: readonly unknown[] }[] }): unknown => {
  const v = r.columns[0]?.values[0];
  return typeof v === 'bigint' ? Number(v) : v;
};

/** A reader that has read `plans` in the view of epoch 1, followed, and what it is told. */
async function following(live: LiveDuckDb, ...plans: Plan[]): Promise<{ reader: DuckDbLiveReader; told: LiveEvent[] }> {
  // the test stands where a grid's runner does: each of its reads a run of its own (C5-T: asTest)
  const reader = asTest(await live.reader());
  for (const p of plans) await reader.execute(p, 1);
  await reader.follow(1);
  const told: LiveEvent[] = [];
  reader.onLive((e) => told.push(e));
  return { reader, told };
}

before(async () => {
  planner = await loadPlanner();
  db = await startNodeDuckDb(runfilesFromEnv('DUCKDB_EXTENSIONS'), planner);
});

describe('the live DuckDB', () => {
  let live: LiveDuckDb;
  after(async () => { await live?.close(); });

  it('a followed result runs again when a table it reads is appended to, and its reader is told; one over another table does not', async () => {
    live = await opened();
    const { reader, told } = await following(live, COUNT, NEWS);
    const readerSent = sent[1]!;
    const before = readerSent.length;

    await live.write('PRINTS', ...prints(0, 3));
    await live.emit();

    assert.equal(told.length, 1, 'told once');
    assert.equal(told[0]!.ended, null);
    assert.deepEqual(readerSent.slice(before).filter((s) => s.startsWith('SELECT')), [COUNT.sql], 'only the result over PRINTS ran again');
    // the grid's run at the tick: answered from what the emit kept, nothing sent
    const ticked = readerSent.length;
    const count = await reader.execute(COUNT, 2);
    const news = await reader.execute(NEWS, 2);
    assert.equal(value(count), 3);
    assert.equal(value(news), 0);
    assert.equal(count.elapsedMs, 0);
    assert.equal(count.epoch, 2);
    assert.equal(readerSent.length, ticked, 'nothing ran for the tick');
    await live.close();
  });

  it('a reader whose grid is not shown rests: an emit runs none of its results, until its grid runs again', async () => {
    // 2026-10-27, the desk in the tab: every tab visited, every hidden grid ran at each emit (an emit 7.1 s)
    live = await opened();
    const { reader, told } = await following(live, COUNT);
    const readerSent = sent[1]!;
    assert.deepEqual(['PRINTS', 'NEWS'].map((t) => live.follows(t)), [true, false], 'a table is followed while a reader follows a result of it');
    reader.rest();
    assert.equal(reader.following, 0, 'resting, it follows nothing');
    assert.equal(live.follows('PRINTS'), false);
    const before = readerSent.length;
    await live.write('PRINTS', ...prints(0, 3));
    await live.emit();
    assert.equal(told.length, 0, 'a resting reader is told nothing');
    assert.equal(readerSent.slice(before).filter((s) => s.startsWith('SELECT')).length, 0, 'nothing of it ran at the emit');
    // its sheet shown again: the grid runs -- a tick of the view it had, no view landing and no `follow` told (the
    // user, 2026-10-29: "stops ticking if you change tabs and come back") -- and it follows again what it followed
    assert.equal(value(await reader.execute(COUNT, 1)), 3);
    assert.equal(reader.following, 1, 'running again, it follows again');
    await live.write('PRINTS', ...prints(3, 2));
    await live.emit();
    assert.equal(told.length, 1, 'following again, told');
    assert.equal(value(await reader.execute(COUNT, 3)), 5);
    await live.close();
  });

  it('a reader closed in the middle of an emit is sent nothing more, and the emit goes on to the others', async () => {
    live = await opened();
    const { reader, told: gone } = await following(live, COUNT, plan('SELECT max(SEQ) AS n FROM PRINTS', ['n', 'Integer']));
    const { told } = await following(live, COUNT);
    const readerSent = sent[1]!;
    await live.write('PRINTS', ...prints(0, 3));
    const before = readerSent.length;
    afterSent = (sql) => {
      afterSent = sql === COUNT.sql ? null : afterSent;
      if (sql === COUNT.sql) void reader.close();
    };
    await live.emit();
    assert.deepEqual(readerSent.slice(before).slice(-2), [COUNT.sql, 'closed'], 'its first result ran, then it closed');
    assert.deepEqual([gone.length, told.length], [0, 1], 'the other told, the closed one not');
    await live.close();
  });

  it('an emit with no change runs nothing and tells nothing; a change that leaves a result as it was runs it, untold', async () => {
    live = await opened();
    const msft = plan("SELECT max(PRICE) AS top FROM PRINTS WHERE SYMBOL = 'MSFT'", ['top', 'Float']);
    const { told } = await following(live, msft);
    await live.emit();
    assert.equal(live.counts.reruns, 0);
    await live.write('PRINTS', ...prints(0, 2, 0)); // AAPL's: MSFT's top is as it was (none)
    await live.emit();
    assert.equal(live.counts.reruns, 1);
    assert.equal(live.counts.unchanged, 1);
    assert.equal(told.length, 0);
    await live.write('PRINTS', ...prints(2, 1, 1)); // MSFT's
    await live.emit();
    assert.equal(told.length, 1);
    await live.close();
  });

  it('a keyed table holds the latest row a key: a batch\'s last row of a key wins, a later batch replaces it', async () => {
    live = await opened();
    const quotes = (rows: [number, number, number][]): [number, LiveRows] => [rows.length, {
      SYMBOL: { text: SYMBOLS, pick: (i) => rows[i]![0] },
      BID: { doubles: (i) => rows[i]![1] },
      ASK: { doubles: (i) => rows[i]![2] },
    }];
    await live.write('QUOTES', ...quotes([[0, 1, 2], [1, 10, 11], [0, 3, 4]]));
    await live.write('QUOTES', ...quotes([[1, 12, 13], [2, 20, 21]]));
    const book = await look('SELECT SYMBOL, BID, ASK FROM QUOTES ORDER BY SYMBOL');
    assert.deepEqual(book.columns.map((c) => c.values), [['AAPL', 'MSFT', 'NVDA'], [3, 12, 20], [4, 13, 21]]);
    // each key's current version, its milestoning columns DuckDB-WASM's own: the batch that wrote it, the open batch
    // id, a 64-character digest (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5)
    const lake = await look('SELECT SYMBOL, LAKE_IN_ID, LAKE_OUT_ID, length(LAKE_DIGEST) AS DIGEST FROM QUOTES ORDER BY SYMBOL');
    assert.deepEqual(lake.columns.map((c) => c.values.map(Number)).slice(1), [[1, 2, 2], [999999999, 999999999, 999999999],
      [64, 64, 64]]);
    await assert.rejects(live.write('NOPE', ...prints(0, 1)), /NOPE is not a live table: declare it first/);
    await live.close();
  });

  it('a table keeps its retention, its latest rows by arrival, at the plan\'s cadence; a trim is a change; a time retention is refused here', async () => {
    live = await opened();
    const { told } = await following(live, COUNT);
    await live.write('PRINTS', ...prints(0, 25));
    await live.emit();
    const kept = await look('SELECT min(SEQ) AS lo, max(SEQ) AS hi, count(*) AS n FROM PRINTS');
    assert.deepEqual(kept.columns.map((c) => Number(c.values[0])), [15, 24, 10]);
    assert.equal(told.length, 1);
    assert.equal(live.counts.trims, 1);
    // a duration reads when each row arrived, which a DuckDB table does not record
    await assert.rejects(ask(['PRINTS'], MODEL.replace('retention=LastRows(10)', "retention=Last('PT30S')")),
      /keeps Last\('PT30S'\), which reads when each row arrived/);
    await live.close();
  });

  it('a result that reads the clock runs again at every emit, told only when it changes', async () => {
    live = await opened();
    // now() a TIMESTAMP: this session has no time zone loaded (the planner's sets one: engine.ts setUpSession)
    const recent = plan('SELECT count(*) AS n FROM TAPE WHERE PRINT_TIME > CAST(now() AS TIMESTAMP) - INTERVAL 1 HOUR', ['n', 'Integer']);
    const { told } = await following(live, recent);
    await live.emit();
    await live.emit();
    assert.equal(live.counts.reruns, 2, 'each emit ran it');
    assert.equal(told.length, 0, 'the same count: untold');
    await live.close();
  });

  it('what a reader follows is its view\'s: a result read before the view followed is let go, one read after it is followed', async () => {
    live = await opened();
    const reader = asTest(await live.reader());
    await reader.execute(NEWS, 1);
    await reader.follow(1);
    assert.equal(reader.following, 1);
    await reader.execute(COUNT, 2);
    await reader.follow(2);
    assert.equal(reader.following, 1, 'the view of epoch 2 read only COUNT');
    // a chart drawn after its grid's view: followed as it is read
    const top = plan('SELECT max(PRICE) AS top FROM PRINTS', ['top', 'Float']);
    await reader.execute(top, 2);
    assert.equal(reader.following, 2);
    const told: LiveEvent[] = [];
    reader.onLive((e) => told.push(e));
    await live.write('NEWS', 1, { HEADLINE: { text: ['Fed holds'], pick: () => 0 } });
    await live.emit();
    assert.equal(told.length, 0, 'NEWS is no longer followed');
    await live.close();
  });

  it('an emit\'s runs read one snapshot: a write landing among them is seen by none, and runs them again at the next', async () => {
    live = await opened();
    const again = plan('SELECT count(*) AS m FROM PRINTS', ['m', 'Integer']);
    const { reader } = await following(live, COUNT, again);
    await live.write('PRINTS', ...prints(0, 2));
    // a write on a connection of its own the moment the emit's first run is sent, before its second
    const elsewhere = db.connect() as ArrowishConnection;
    afterSent = (sql) => {
      if (sql !== COUNT.sql) return;
      afterSent = null;
      void elsewhere.query(unplanned("INSERT INTO PRINTS VALUES ('NVDA', 99, 1.0)"));
    };
    await live.emit();
    assert.equal(afterSent, null, 'the write landed among the emit\'s runs');
    assert.equal(value(await reader.execute(COUNT, 2)), 2);
    assert.equal(value(await reader.execute(again, 2)), 2, 'both read the moment before it');
    assert.equal(value(await look('SELECT count(*) AS n FROM PRINTS')), 3);
    await live.close();
  });

  it('a batch lands by its plan alone: each column by its name, whatever its order, every statement the plan\'s', async () => {
    live = await opened(true);
    const writer = sent[0]!;
    const before = writer.length;
    await live.write('PRINTS', ...prints(0, 3));
    // the same columns in another order: by name (by position it would put prices in SEQ)
    const [n, rows] = prints(3, 2);
    await live.write('PRINTS', n, { PRICE: rows.PRICE!, SYMBOL: rows.SYMBOL!, SEQ: rows.SEQ! });
    const landed = writer.slice(before);
    const { land } = (await ask(['PRINTS']))[0]!;
    assert.ok(landed.length > 0 && landed.every((sql) => land.includes(JSON.stringify(sql))), `the land plan's statements alone: ${landed.join(' | ')}`);
    const table = await look('SELECT SYMBOL, SEQ, PRICE FROM PRINTS ORDER BY SEQ');
    assert.deepEqual(table.columns.map((c) => c.values.map((v) => (typeof v === 'bigint' ? Number(v) : v))), [
      ['AAPL', 'MSFT', 'NVDA', 'AAPL', 'MSFT'], [0, 1, 2, 3, 4], [100, 101, 102, 103, 104],
    ]);
    // a reader over whole connections: followed, told, and its tick answered from what the emit kept
    const { reader, told } = await following(live, COUNT);
    await live.write('PRINTS', ...prints(5, 1));
    await live.emit();
    assert.equal(told.length, 1);
    const ticked = await reader.execute(COUNT, 2);
    assert.equal(value(ticked), 6);
    assert.equal(ticked.elapsedMs, 0);
    await live.close();
  });

  it('a table is filled from a query over the others: its answer landed as the table lands any batch, whoever follows it told', async () => {
    live = await opened(true);
    const { told } = await following(live, plan('SELECT ASK FROM QUOTES', ['ASK', 'Float']));
    // each name's lowest and highest price, its columns in an order of the query's own
    const range = plan('SELECT max(PRICE) AS ASK, SYMBOL, min(PRICE) AS BID FROM PRINTS GROUP BY SYMBOL', ['ASK', 'Float'], ['SYMBOL', 'String'], ['BID', 'Float']);
    const book = async () => (await look('SELECT SYMBOL, BID, ASK FROM QUOTES ORDER BY SYMBOL')).columns.map((c) => c.values);
    await live.write('PRINTS', ...prints(0, 6));
    assert.equal(await live.fill('QUOTES', range), 3);
    assert.deepEqual(await book(), [['AAPL', 'MSFT', 'NVDA'], [100, 101, 102], [103, 104, 105]]);
    await live.write('PRINTS', ...prints(6, 1));
    await live.fill('QUOTES', range);
    assert.deepEqual(await book(), [['AAPL', 'MSFT', 'NVDA'], [100, 101, 102], [106, 104, 105]]);
    await live.emit();
    assert.equal(told.length, 1);
    // each value goes in as the database holds it, whatever its type: none is read here on the way
    await live.fill('QUOTES', plan("SELECT 'IBM' AS SYMBOL, 1.25 AS BID, CAST(NULL AS DOUBLE) AS ASK", ['SYMBOL', 'String'], ['BID', 'Decimal'], ['ASK', 'Float']));
    assert.deepEqual((await look("SELECT BID, ASK FROM QUOTES WHERE SYMBOL = 'IBM'")).columns.map((c) => c.values), [[1.25], [null]]);
    assert.equal(await live.fill('QUOTES', plan('SELECT SYMBOL, BID, ASK FROM QUOTES WHERE false', ['SYMBOL', 'String'], ['BID', 'Float'], ['ASK', 'Float'])), 0);
    // a query that fails says why, and the table keeps what it had: so does one whose answer lacks a column it lands
    const was = await book();
    await assert.rejects(live.fill('QUOTES', plan("SELECT SYMBOL, error('no price for ' || SYMBOL) AS BID, ASK FROM QUOTES WHERE SYMBOL = 'IBM'",
      ['SYMBOL', 'String'], ['BID', 'Float'], ['ASK', 'Float'])), /no price for IBM/);
    await assert.rejects(live.fill('QUOTES', plan("SELECT 'IBM' AS SYMBOL", ['SYMBOL', 'String'])), /BID/);
    assert.deepEqual(await book(), was);
    assert.equal(await live.fill('QUOTES', range), 3, 'and the next one lands');
    await assert.rejects(live.fill('QUOTES', { ...range, params: ['AAPL'] }), /QUOTES is not filled from a query that binds values/);
    await assert.rejects(live.fill('NOPE', range), /NOPE is not a live table: declare it first/);
    await live.close();
  });

  it('a materialized view holds what its function answers after each change to what it reads, a view after the views it reads; nothing is written into one', async () => {
    sent.length = 0;
    const [begin, commit] = await planner.hostOperations('DuckDB', [{ op: 'transaction', step: 'begin' }, { op: 'transaction', step: 'commit' }]);
    live = await LiveDuckDb.open({ connect: () => new DuckDbEngine(counted()), transaction: { begin: begin ?? [], commit: commit ?? [] }, timer: false });
    // the views asked for before what they read: the order is the engine's to find
    const names = ['BUSY', 'BY_DESK', 'BIG', 'TRADES'];
    const plans = await ask(names, VIEWS, 'live::D');
    assert.deepEqual(plans.map((p) => p.reads), [['BY_DESK'], ['TRADES'], ['TRADES'], undefined]);
    await live.declare(names.map((name, i) => ({ name, held: 'batch', plans: plans[i]! })));
    assert.equal(live.counts.landed, 3, 'each view is landed as the tables are made');
    const cells = async (sql: string) => (await look(sql)).columns.map((c) => c.values.map((v) => (typeof v === 'bigint' ? Number(v) : v)));
    const { told } = await following(live, plan('SELECT count(*) AS n FROM BUSY', ['n', 'Integer']));

    await live.write('TRADES', ...trades(['a', 'x', 120], ['b', 'x', 40], ['c', 'y', 90]));
    assert.deepEqual(await cells('SELECT ID, QTY FROM BIG ORDER BY ID'), [['a'], [120]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM BY_DESK ORDER BY DESK'), [['x', 'y'], [160, 90]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM BUSY ORDER BY DESK'), [['x'], [160]], 'landed after the view it reads');
    assert.equal(live.counts.landed, 6);
    await live.emit();
    assert.equal(told.length, 1, 'a reader of a view is told when the view changes');

    // one more batch: each view is its function's rows again, a key's row its current one
    await live.write('TRADES', ...trades(['d', 'y', 200]));
    assert.deepEqual(await cells('SELECT ID, QTY FROM BIG ORDER BY ID'), [['a', 'd'], [120, 200]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM BY_DESK ORDER BY DESK'), [['x', 'y'], [160, 290]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM BUSY ORDER BY DESK'), [['x', 'y'], [160, 290]]);

    // the trades kept are the latest four: a trim changes what the views read, as a batch does
    await live.write('TRADES', ...trades(['e', 'z', 10], ['f', 'z', 20]));
    await live.emit();
    assert.deepEqual(await cells('SELECT ID FROM TRADES ORDER BY ID'), [['c', 'd', 'e', 'f']]);
    assert.deepEqual(await cells('SELECT ID, QTY FROM BIG ORDER BY ID'), [['d'], [200]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM BY_DESK ORDER BY DESK'), [['y', 'z'], [290, 30]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM BUSY ORDER BY DESK'), [['y'], [290]]);

    // a view's rows are its function's: no batch is written into one, and none is filled from another query
    await assert.rejects(live.write('BIG', ...trades(['q', 'x', 500])), /BIG is a materialized view: its rows are its function's/);
    await assert.rejects(live.fill('BUSY', plan("SELECT 'x' AS DESK, 1 AS QTY", ['DESK', 'String'], ['QTY', 'Integer'])), /BUSY is a materialized view/);
    await live.close();
  });

  it('a view whose landing is refused is behind, with the views over it; the others land, and the batch has landed', async () => {
    assert.ok(REFUSING.includes('A_DESK(') && REFUSING.includes('LastRows(2)') && !REFUSING.includes('BY_DESK'));
    const [begin, commit] = await planner.hostOperations('DuckDB', [{ op: 'transaction', step: 'begin' }, { op: 'transaction', step: 'commit' }]);
    live = await LiveDuckDb.open({ connect: () => new DuckDbEngine(counted()), transaction: { begin: begin ?? [], commit: commit ?? [] }, timer: false });
    // the view that will refuse is landed before the one that reads neither it nor what it gives
    const names = ['A_DESK', 'OVER', 'TOP', 'BIG', 'TRADES'];
    const plans = await ask(names, REFUSING, 'live::D');
    await live.declare(names.map((name, i) => ({ name, held: 'batch', plans: plans[i]! })));
    const cells = async (sql: string) => (await look(sql)).columns.map((c) => c.values.map((v) => (typeof v === 'bigint' ? Number(v) : v)));
    const { told } = await following(live, plan('SELECT count(*) AS n FROM BIG', ['n', 'Integer']));

    await live.write('TRADES', ...trades(['a', 'x', 120]));
    assert.deepEqual(await cells('SELECT DESK, QTY FROM A_DESK'), [['x'], [120]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM OVER'), [['x'], [120]]);
    assert.equal(live.behind.size, 0);
    assert.equal(live.counts.lastFailure, null);

    // a desk's second trade: the batch lands and is said to have, the view of a row a desk refuses it and keeps its
    // rows, the view over that one waits, and the view that reads neither holds its function's rows
    assert.equal(await live.write('TRADES', ...trades(['b', 'x', 140])), 1);
    assert.deepEqual(await cells('SELECT ID FROM TRADES ORDER BY ID'), [['a', 'b']]);
    assert.deepEqual(await cells('SELECT ID, QTY FROM BIG ORDER BY ID'), [['a', 'b'], [120, 140]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM A_DESK'), [['x'], [120]], 'as it was');
    assert.deepEqual([...live.behind.keys()], ['A_DESK', 'OVER', 'TOP']);
    assert.equal(live.behind.get('OVER'), 'it reads A_DESK, which is behind');
    assert.equal(live.behind.get('TOP'), 'it reads OVER, which is behind');
    assert.match(live.counts.lastFailure ?? '', /^the view A_DESK is behind: .+; the view OVER is behind: it reads A_DESK, which is behind; the view TOP is behind: it reads OVER, which is behind$/s);
    // an emit goes on: a reader of the view that landed is told, and what is behind is still said
    await live.emit();
    assert.equal(told.length, 1);
    assert.match(live.counts.lastFailure ?? '', /^the view A_DESK is behind/);

    // what it reads changes so that it can land: it lands, the view over it after it, and nothing is behind
    await live.write('TRADES', ...trades(['c', 'y', 50], ['d', 'z', 60]));
    assert.deepEqual([...live.behind.keys()], ['A_DESK', 'OVER', 'TOP'], 'two trades of a desk are still kept');
    await live.emit();
    assert.deepEqual(await cells('SELECT ID FROM TRADES ORDER BY ID'), [['c', 'd']]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM A_DESK ORDER BY DESK'), [['y', 'z'], [50, 60]]);
    assert.deepEqual(await cells('SELECT DESK, QTY FROM OVER ORDER BY DESK'), [['y', 'z'], [50, 60]]);
    assert.deepEqual(await cells('SELECT DESK FROM TOP ORDER BY DESK'), [['y', 'z']]);
    assert.deepEqual(await cells('SELECT count(*) FROM BIG'), [[0]]);
    assert.equal(live.behind.size, 0);
    assert.equal(live.counts.lastFailure, null);
    await live.close();
  });

  it('a closed reader is told nothing, and its connection is closed', async () => {
    live = await opened();
    const { reader, told } = await following(live, COUNT);
    await reader.close();
    await live.write('PRINTS', ...prints(0, 1));
    await live.emit();
    assert.equal(told.length, 0);
    assert.equal(live.counts.reruns, 0);
    await live.close();
    await assert.rejects(live.reader(), /the live DuckDB is closed/);
  });
});
