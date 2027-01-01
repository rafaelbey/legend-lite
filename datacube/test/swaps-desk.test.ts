// THE SWAPS DESK IN THE TAB (demo/swaps), run whole on a real DuckDB with the page's own planner: its project compiles, its
// tables land by their ingests, the pricing library prices its swaps from their own terms, and every query its saved page
// holds answers. That a value is right is the library's tests' to say (core's PricingValuesTest, against QuantLib); here,
// that the desk hands the library all it needs, and shows what it answers. In a browser: demo/verify-swaps-desk.mjs.

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { after, before, describe, it } from 'node:test';

import { DuckDbEngine, type ArrowishConnection } from '../../engine-client/src/duckdb.ts';
import type { NodeDuckDb } from '../../engine-client/src/node-require.ts';
import { startNodeDuckDb } from '../../engine-client/test/node-database.ts';
import { runfileFromEnv, runfilesFromEnv } from '../../tools/js/runfiles.mts';
import { openLiveSwaps, type LiveSwaps } from '../demo/swaps/live-swaps.ts';
import { SWAPS_DEPLOYMENT, SWAPS_IN_TAB, SWAPS_MODEL, SWAPS_PROJECT, SWAPS_SPACE } from '../demo/swaps/model.ts';
import { readPage } from '../src/page-document.ts';
import { modelShelf } from '../src/project-sources.ts';
import { localHost } from '../src/runner.ts';
import { plannerFor } from './catalog-builder.ts';
import { checkDeskFile, readsOf } from './desk-file.ts';

const model = SWAPS_MODEL(...(['TRADING_MODEL', 'PRICING_LIBRARY', 'SWAPS_PURE', 'SWAPS_ENVIRONMENTS'] as const)
  .map((name) => readFileSync(runfileFromEnv(name), 'utf8')) as [string, string, string, string]);
const planner = plannerFor(model, SWAPS_IN_TAB.runtime);
const deployed = planner.withModel(model, SWAPS_DEPLOYMENT);

/** The swaps on its books, how many of them it dealt this morning, and the new ones it quotes: three currencies at nine maturities. */
const SWAPS = 60;
const MORNING = 6;
const QUOTED = 27;
/** A Wednesday afternoon, the desk's day. */
const TODAY = '2026-12-23';
const START = Date.parse(`${TODAY}T14:00:00Z`);

type Row = Readonly<Record<string, unknown>>;

/** The desk's page, the saved file as it is, and the queries its grids read. */
const file = readFileSync(runfileFromEnv('SWAPS_PAGE'), 'utf8');
const [BOOK, RISK, LADDER, QUOTES, HISTORY, SCENARIOS, STRESS] = ['book', 'risk', 'ladder', 'quotes', 'history', 'scenarios', 'stress'].map((name) => readsOf(file).find((q) => q === `swaps::screens::${name}()`)!) as [string, string, string, string, string, string, string];

let db: NodeDuckDb;
let desk: LiveSwaps;
let now = START;

const connect = (): DuckDbEngine => new DuckDbEngine(db.connect() as ArrowishConnection, { whole: true });

/** A query's rows, read as a grid of the page reads them: through the live desk's own reader. */
async function rows(text: string, on = planner): Promise<Row[]> {
  const reader = await desk.live.reader();
  try {
    const { rowCount, columns } = (await localHost(on, reader).planAndRun(await on.parse(`|${text}`), 1)).rows;
    return Array.from({ length: rowCount }, (_, i) => Object.fromEntries(columns.map((c) => [c.name, c.values[i]])));
  } finally {
    await reader.close();
  }
}
const number = (row: Row | undefined, column: string): number => {
  const v = row?.[column];
  assert.equal(typeof v, 'number', `${column} is ${String(v)}`);
  return v as number;
};
const near = (a: number, b: number, within: number, what: string): void => assert.ok(Math.abs(a - b) <= within, `${what}: ${a} against ${b}`);

/** Every swap's day P&L, the book priced twice, against its DV01s times how far each rate moved; and the ladder's sums. */
async function explained(): Promise<void> {
  const made = new Map<string, number[]>();
  const along = new Map<string, { made: number; moved: number | null }>();
  let furthest = 0;
  for (const r of await rows(RISK)) {
    const [at, point] = [String(r['trade']), `${String(r['curve'])} ${String(r['tenor'])}`];
    const moved = r['rateMove'] === null ? null : number(r, 'rateMove');
    furthest = Math.max(furthest, Math.abs(moved ?? 0) / 10_000);
    near(number(r, 'pnlRates'), number(r, 'dv01AtClose') * (moved ?? 0), 0.01, `${at} ${point}`);
    made.set(at, [...made.get(at) ?? [], number(r, 'pnlRates')]);
    const so = along.get(point) ?? { made: 0, moved: null };
    along.set(point, { made: so.made + number(r, 'pnlRates'), moved: moved ?? so.moved });
  }
  assert.ok(furthest > 0.00001 && furthest < 0.001, `the rates moved, by a day's worth: ${furthest * 10_000}bp`);
  for (const s of await rows(BOOK)) {
    const [at, points] = [String(s['trade']), made.get(String(s['trade']))!];
    near(points.reduce((a, b) => a + b, 0), number(s, 'pnlRates'), 0.01, at);
    near(number(s, 'pnlRates') + number(s, 'pnlNewTrades') + number(s, 'pnlUnexplained'), number(s, 'dayPnl'), 0.01, at);
    if (s['today'] === true) assert.deepEqual([s['pnlRates'], s['pnlNewTrades']], [0, s['dayPnl']], at);
    // the two pricings and the DV01s are worked out apart; what they leave is of the second order: a rate's own move
    // again, over the thirty years a swap lasts at most
    else near(number(s, 'dayPnl'), number(s, 'pnlRates'), 1 + 30 * furthest * points.reduce((a, b) => a + Math.abs(b), 0), at);
  }
  const ladder = await rows(LADDER);
  assert.equal(ladder.length, along.size, 'the ladder has each point the risk has, once');
  for (const l of ladder) {
    const point = `${String(l['curve'])} ${String(l['tenor'])}`;
    near(number(l, 'pnlRates'), along.get(point)!.made, 0.01, point);
    assert.equal(l['rateMove'], along.get(point)!.moved, point);
  }
}

describe('the swaps desk in the tab', () => {
  before(async () => {
    db = await startNodeDuckDb(runfilesFromEnv('DUCKDB_EXTENSIONS'), planner);
    desk = await openLiveSwaps({ connect, on: connect(), planner, model, swaps: SWAPS, clock: () => now, timer: false });
  });
  after(async () => { await desk?.close(); });

  it('prices both legs of every swap it dealt and every one it quotes: now, and as the day opened', async () => {
    const legs = await rows('swaps::SwapValue.all()->project(~[at: v|$v.valuationId, trade: v|$v.tradeId])');
    const trades = (at: string) => new Set(legs.filter((l) => l['at'] === at).map((l) => l['trade'])).size;
    assert.deepEqual({ now: trades('NOW'), open: trades('OPEN'), legs: legs.length },
      { now: SWAPS + QUOTED, open: SWAPS + QUOTED - MORNING, legs: 2 * (2 * (SWAPS + QUOTED) - MORNING) });
  });

  it('shows every swap in its book: who it is with, what it is worth and what a basis point is', async () => {
    const book = await rows(BOOK);
    assert.equal(book.length, SWAPS);
    assert.deepEqual([...new Set(book.map((s) => s['currency']))].sort(), ['EUR', 'GBP', 'USD']);
    for (const s of book) {
      const at = String(s['trade']);
      for (const name of ['book', 'trader', 'client', 'index', 'maturityBucket']) assert.ok(s[name], `${at} has no ${name}`);
      // its size is in its own currency, as it was dealt, and in dollars beside it
      assert.equal(number(s, 'notional') % 1_000_000, 0, at);
      if (s['currency'] === 'USD') assert.equal(s['notionalUsd'], s['notional'], at);
      // paying the fixed rate is worth something where a new swap's is higher, and gains when rates rise
      const pays = s['direction'] === 'We pay fixed' ? 1 : -1;
      assert.equal(Math.sign(number(s, 'npv')), pays * Math.sign(number(s, 'breakEvenRate') - number(s, 'fixedRate')), at);
      if (number(s, 'yearsToMaturity') > 2) assert.equal(Math.sign(number(s, 'dv01')), pays, at);
    }
    // a swap dealt today, a few days longer than its tenor, stands in its tenor's group; it opened at nothing: all it is
    // worth, it made today
    const GROUP: Record<string, string> = { '01Y': '00-01Y', '02Y': '01-03Y', '03Y': '01-03Y', '05Y': '03-07Y', '07Y': '03-07Y', '10Y': '07-12Y', '15Y': '12-30Y', '20Y': '12-30Y', '30Y': '12-30Y' };
    const today = book.filter((s) => s['today'] === true);
    assert.equal(today.length, MORNING);
    for (const s of today) {
      assert.equal(s['maturityBucket'], GROUP[String(s['tenor'])], String(s['trade']));
      assert.equal(s['dayPnl'], s['npv'], String(s['trade']));
      // and is worth a basis point for each its rate is away from a new swap's
      const away = (number(s, 'breakEvenRate') - number(s, 'fixedRate')) * 10_000;
      near(number(s, 'npv') / number(s, 'dv01'), away, 0.06 * Math.abs(away), String(s['trade']));
    }
  });

  it('shows what moves each swap: what it gains as the rate at each point of its curves rises by a basis point', async () => {
    const book = new Map((await rows(BOOK)).map((s) => [String(s['trade']), s]));
    const points = new Map<string, Row[]>();
    for (const r of await rows(RISK)) points.set(String(r['trade']), [...points.get(String(r['trade'])) ?? [], r]);
    assert.deepEqual([...points.keys()].sort(), [...book.keys()].sort());
    const of = (r: Row): number => Math.abs(number(r, 'dv01'));
    for (const [at, all] of points) {
      const s = book.get(at)!;
      // together, what the book says a basis point is worth to it
      near(all.reduce((sum, r) => sum + number(r, 'dv01'), 0), number(s, 'dv01'), 0.01, at);
      // most of it at the point before its end or the one after, and none of them more than five years apart
      const most = all.reduce((a, b) => of(b) > of(a) ? b : a);
      if (number(s, 'yearsToMaturity') > 2) near(number(most, 'tenorYears'), number(s, 'yearsToMaturity'), 5, at);
      for (const r of all) {
        const opened = s['today'] === true ? 0 : number(r, 'dv01AtClose');
        assert.deepEqual([r['dv01AtClose'], r['book'], r['currency']], [opened, s['book'], s['currency']], at);
        near(number(r, 'dv01Change'), number(r, 'dv01') - opened, 0.01, at);
      }
    }
    // each point stands in the group of its tenor
    const groups = new Map([...points.values()].flat().map((r) => [r['tenor'], r['tenorBucket']]));
    assert.deepEqual(['00Y 9M', '01Y 6M', '07Y', '08Y', '15Y'].map((t) => groups.get(t)), ['00-01Y', '01-03Y', '03-07Y', '07-12Y', '12-30Y']);
    // each point is named so that they sort along the curve
    const along = [...new Map([...points.values()].flat().map((r) => [String(r['tenor']), number(r, 'tenorYears')]))].sort(([a], [b]) => a < b ? -1 : 1);
    assert.deepEqual(along.map(([, years]) => years), along.map(([, years]) => years).sort((a, b) => a - b));
    assert.ok(along.length > 15 && along.some(([name]) => name === '00Y 6M') && along.some(([name]) => name === '10Y'), along.map(([name]) => name).join(', '));
  });

  it('says why it made what it made: what the rates did to the DV01s it had, and its new trades', explained);

  it('quotes a new swap at the rate that makes it worth nothing', async () => {
    const quotes = await rows(QUOTES);
    assert.equal(quotes.length, QUOTED);
    // the world wrote each quoted swap at its own rough sum over the opening curve (world.ts dealt), of whole years: the
    // library's rate, from its every date, is within a basis point of it
    const struck = new Map((await rows("swaps::Swap.all()->filter(s|$s.book.bookType == 'QUOTES')->project(~[index: s|$s.floatingIndex, years: s|dateDiff($s.startDate, $s.maturityDate, DurationUnit.YEARS), rate: s|$s.fixedRate])"))
      .map((s) => [`${s['index']} ${s['years']}`, number(s, 'rate') * 100]));
    for (const q of quotes) near(number(q, 'parRateAtClose'), struck.get(`${q['index']} ${q['years']}`)!, 0.01, `${q['index']} ${q['tenor']}`);
  });

  it('says what a bad day would cost: every past day again on the whole book, and what would do it, point by point', async () => {
    assert.deepEqual(await rows(SCENARIOS), [], 'worked out once it is asked for');
    await desk.stress();
    const scenarios = (await rows(SCENARIOS)).sort((a, b) => number(a, 'place') - number(b, 'place'));
    const [past, whatIfs] = ['Past day', 'What if'].map((kind) => scenarios.filter((s) => s['kind'] === kind)) as [Row[], Row[]];
    assert.deepEqual(whatIfs.map((s) => s['scenario']).sort(),
      ['All rates +100bp', 'All rates -100bp', 'Flatter: 2Y +25bp, 10Y -25bp', 'Steeper: 2Y -25bp, 10Y +25bp']);
    // two years of days, each once, the worst first; and one in a hundred is worse than the one marked VaR
    assert.ok(past.length > 500 && new Set(past.map((s) => String(s['day']))).size === past.length, `${past.length} days`);
    for (const all of [past, whatIfs]) all.forEach((s, i) => assert.ok(s['place'] === i + 1 && (i === 0 || number(s, 'pnl') >= number(all[i - 1], 'pnl')), String(s['scenario'])));
    assert.deepEqual(past.filter((s) => s['mark'] !== '').map((s) => [s['mark'], s['place']]), [['Worst', 1], ['VaR', Math.floor(past.length / 100) + 1]]);

    const total = (of: readonly Row[], column: string): number => of.reduce((sum, r) => sum + number(r, column), 0);
    const parts = new Map<string, Row[]>();
    for (const r of await rows(`${STRESS}->filter(s|$s.place <= 10)`)) parts.set(String(r['scenario']), [...parts.get(String(r['scenario'])) ?? [], r]);
    const byPoint = new Map<string, Row[]>();
    for (const s of scenarios.filter((s) => number(s, 'place') <= 10)) {
      const at = String(s['scenario']);
      const all = parts.get(at)!;
      near(total(all, 'pnl'), number(s, 'pnl'), 0.01, at);
      const points = all.filter((r) => r['point'] !== 'Convexity');
      for (const r of points) near(number(r, 'pnl'), number(r, 'dv01') * number(r, 'rateMove'), 0.01, `${at} ${String(r['point'])}`);
      // the swaps were priced again and the DV01s before it: what they leave is of the second order, as the day's P&L's is
      const furthest = Math.max(...points.map((r) => Math.abs(number(r, 'rateMove')))) / 10_000;
      near(total(points, 'pnl'), number(s, 'pnl'), 1 + 30 * furthest * points.reduce((sum, r) => sum + Math.abs(number(r, 'pnl')), 0), at);
      byPoint.set(at, points);
    }
    // a hundred basis points up everywhere is a hundred times the DV01 the Risk tab shows
    near(total(byPoint.get('All rates +100bp')!, 'pnl'), 100 * total(await rows(RISK), 'dv01'), 0.01, 'DV01');
    // and a past day's moves are those between its close and the one before, as the History tab has them
    const named = new Map((await rows('#>{swaps::Lake.RSK_RISK_FACTOR}#->select(~[FACTOR_ID, FACTOR_NAME])')).map((f) => [f['FACTOR_NAME'], String(f['FACTOR_ID']).replace('_', ' ')]));
    const worst = past[0]!;
    const closes = new Map<string, number[]>();
    for (const h of await rows(`${HISTORY}->filter(h|$h.date <= %${String(worst['day']).slice(0, 10)})->sort(~date->ascending())`)) {
      const point = `${named.get(h['curve'])} ${String(h['tenor'])}`;
      closes.set(point, [...closes.get(point) ?? [], number(h, 'rate')]);
    }
    const checked = byPoint.get(String(worst['scenario']))!.filter((r) => closes.has(String(r['point'])));
    assert.ok(new Set(checked.map((r) => r['point'])).size > 20, `${checked.length} points of the worst day`);
    for (const r of checked) {
      const [before, then] = closes.get(String(r['point']))!.slice(-2) as [number, number];
      near(number(r, 'rateMove'), (then - before) * 100, 0.02, `${String(worst['scenario'])} ${String(r['point'])}`);
    }
  });

  it('moves with the market, a client dealing every few moves', async () => {
    const before = await rows(QUOTES);
    for (let i = 0; i < 5; i++) {
      now += 60_000;
      await desk.move();
    }
    assert.deepEqual({ moves: desk.counts.moves, deals: desk.counts.deals, failed: desk.counts.lastFailure }, { moves: 5, deals: 1, failed: null });
    const book = await rows(`${BOOK}->sort(~tradeTime->descending())`);
    assert.equal(book.length, SWAPS + 1, 'the new swap is in the book');
    assert.deepEqual([book[0]!['today'], book[0]!['dayPnl']], [true, book[0]!['npv']], 'and is the last dealt, priced');
    const after = await rows(QUOTES);
    assert.ok(after.every((q, i) => q['parRate'] !== before[i]!['parRate'] && q['parRateAtClose'] === before[i]!['parRateAtClose']), 'every rate moved, and none the day opened with');
    // the last day of each curve's past is today's, as it stands
    const days = await rows(`${HISTORY}->filter(h|$h.tenor == '10Y')->sort(~date->descending())->limit(8)`);
    assert.deepEqual(days.slice(0, 4).map((d) => String(d['date']).slice(0, 10)), [TODAY, TODAY, TODAY, TODAY]);
    assert.ok(days.slice(4).every((d) => String(d['date']) < TODAY), 'and one day of each');
  });

  it('says what a bad day would cost the desk it has become, once asked again', async () => {
    await desk.stress();
    assert.equal(desk.counts.stresses, 2);
    const sum = (of: readonly Row[], column: string): number => of.reduce((all, r) => all + number(r, column), 0);
    const up = await rows(`${STRESS}->filter(s|($s.scenario == 'All rates +100bp') && ($s.point != 'Convexity'))`);
    near(sum(up, 'pnl'), 100 * sum(await rows(RISK), 'dv01'), 0.01, 'after five moves of the market and a new deal');
  });

  it('says why at every moment of a move: the rates landed, the values not yet priced from them', async () => {
    await explained();
    const conn = db.connect() as { query(sql: string): { toArray(): Record<string, unknown>[] } };
    const [own] = conn.query("SELECT table_catalog || '.' || table_schema AS place FROM information_schema.tables WHERE table_name = 'MD_CURVE_KNOT'").toArray();
    const landed = conn.query(`UPDATE ${String(own!['place'])}.MD_CURVE_KNOT SET KNOT_VALUE = KNOT_VALUE + 0.001 WHERE MARKET_ID = 'NOW' RETURNING PILLAR`).toArray();
    assert.ok(landed.length > 50, `${landed.length} rates moved, by ten basis points`);
    await explained();
  });

  it('answers its tables on its deployment, as its data product publishes them', async () => {
    const values = await rows('#P{swaps::Desk.swap_values}#', deployed);
    assert.equal(values.length, 2 * (SWAPS + QUOTED) - MORNING + 1);
    const deltas = await rows('#P{swaps::Desk.swap_deltas}#', deployed);
    assert.equal(new Set(deltas.map((d) => `${d['VALUATION_ID']} ${d['TRADE_ID']}`)).size, values.length, 'each has its deltas');
    const stress = await rows('#P{swaps::Desk.book_stress}#', deployed);
    assert.ok(new Set(stress.map((s) => s['SCENARIO_ID'])).size > 500 && stress.every((s) => typeof s['PNL'] === 'number'), `${stress.length} rows of the stress run`);
    const fixings = await rows("#P{swaps::Desk.fixings_of('USD-SOFR')}#", deployed);
    assert.ok(fixings.length > 250 && fixings.every((f) => number(f, 'FIXING_RATE') > 0), `${fixings.length} fixings`);
    const tables = await planner.tables(model);
    const loaded = tables.filter((t) => t.on.includes(SWAPS_DEPLOYMENT));
    assert.ok(loaded.some((t) => !t.accessPoint && t.of === 'swaps::PricingFeed' && t.name === 'SWAP_RESULT'), loaded.map((t) => `${t.of}.${t.name}`).join(', '));
  });

  it('keeps its tables in a database of its own, so another desk in the tab has its own of the same names', async () => {
    const tabs = connect();
    try {
      await assert.rejects(localHost(planner, tabs).planAndRun(await planner.parse(`|${BOOK}`), 1), /does not exist/);
    } finally {
      await tabs.close();
    }
  });

  it('has a page saved as any is: its queries the model\'s own functions, over its data space, of the columns the compiler gives', async () => {
    assert.deepEqual(readPage(file).sheets.map((s) => s.name), ['Book', 'P&L', 'Risk', 'Stress', 'Swaps', 'Rates', 'Clients', 'History']);
    await checkDeskFile(file, planner, { of: /^swaps::screens::\w+\(\)$/, project: SWAPS_PROJECT, space: SWAPS_SPACE, context: SWAPS_IN_TAB.name });
  });

  it('offers its classes to a grid of a person\'s own, through its data space', async () => {
    const models = modelShelf(await planner.modelElements(model), (...of) => planner.mapped(model, ...of));
    const at = models.places.find((p) => p.title === 'Swaps desk: In this tab (DuckDB)');
    const classes = models.at(at!.id).map((o) => `${o.of}::${o.name}`);
    for (const name of ['swaps::Swap', 'swaps::SwapValue', 'swaps::SwapDelta', 'swaps::BookStress', 'swaps::BookDelta', 'curves::CurvePoint', 'counterparty::Counterparty', 'positions::Book']) {
      assert.ok(classes.includes(name), `${name} among ${classes.join(', ')}`);
    }
  });
});
