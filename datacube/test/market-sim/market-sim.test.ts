// The market world in the tab (demo/market-sim, docs/DUCKDB_LIVE_2026_10_25.md L2): Java's random exactly (the server's
// world's draws, held to values Java printed), every table's shape the store's declaration, and a world run on a clock
// of the test's own -- its reference, its morning's tape, its beats' quotes, prints, stories, orders, fills, rates and
// requests, each as a market's are -- the same rows from the same seed.

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { describe, it } from 'node:test';

import type { MadeColumn } from '../../../engine-client/src/made-columns.ts';
import { runfile } from '../../../tools/js/runfiles.mts';
import { MarketWorld, type MarketSettings } from '../../demo/market-sim/market.ts';
import { JavaRandom } from '../../demo/market-sim/random.ts';
import { DESK, MARKET_TABLES, type ColumnKind, type MarketTable } from '../../demo/market-sim/tables.ts';

/** A column's values, row by row: text as its strings, every other kind as made. */
function values(c: MadeColumn, count: number): unknown[] {
  const out: unknown[] = [];
  for (let i = 0; i < count; i++) {
    if ('text' in c) {
      const k = c.pick(i);
      out.push(k === null ? null : c.text[k]);
    } else if ('doubles' in c) out.push(c.doubles(i));
    else if ('integers' in c) out.push(c.integers(i));
    else if ('instants' in c) out.push(c.instants(i));
    else if ('days' in c) out.push(c.days(i));
    else out.push(c.truths(i));
  }
  return out;
}

/** Rows grouped by a key: each key's rows, in the order first seen. */
function grouped<T>(rows: readonly T[], key: (r: T) => string): Record<string, T[]> {
  const out: Record<string, T[]> = {};
  for (const r of rows) (out[key(r)] ??= []).push(r);
  return out;
}

/** Every row the world wrote, by table: each a record of its columns. */
type Written = Map<string, Record<string, unknown>[]>;

/** A world on a clock of the test's own (no timers, no feed), its writes kept. */
async function world(settings: MarketSettings = {}): Promise<{ world: MarketWorld; written: Written; tick: (ms: number) => void }> {
  let now = Date.UTC(2026, 9, 26, 15, 0, 0);
  const written: Written = new Map();
  const w = await MarketWorld.open({ feed: 'off', timer: false, names: 40, morning: 120, clock: () => now, ...settings },
    async (table, count, rows) => {
      const columns = Object.fromEntries(Object.entries(rows).map(([name, c]) => [name, values(c, count)]));
      const out = written.get(table.name) ?? [];
      for (let i = 0; i < count; i++) out.push(Object.fromEntries(Object.entries(columns).map(([name, v]) => [name, v[i]])));
      written.set(table.name, out);
    });
  return { world: w, written, tick: (ms) => { now += ms; } };
}

/** `seconds` of the world's clock, a beat every 50 ms, a flush every 250. */
async function run(w: { world: MarketWorld; tick: (ms: number) => void }, seconds: number): Promise<void> {
  for (let b = 0; b < seconds * 20; b++) {
    w.tick(50);
    w.world.beat();
    if (b % 5 === 4) await w.world.flush();
  }
  await w.world.flush();
}

describe('the market world in the tab', () => {
  it('draws as Java\'s Random does, seed for seed (values Java printed: the server\'s world\'s draws)', () => {
    const r = new JavaRandom(20261024);
    assert.deepEqual([r.nextInt(), r.nextInt(26), r.nextInt(64), r.nextInt(1000000007)], [-1849726331, 23, 42, 89086152]);
    assert.deepEqual([r.nextDouble(), r.nextBoolean()], [0.18881116249226948, false]);
    assert.deepEqual([r.nextGaussian(), r.nextGaussian(), r.nextGaussian()], [0.7224297159524398, -0.5206664772544368, 0.5805108930557601]);
    assert.deepEqual(r.shuffle([0, 1, 2, 3, 4, 5, 6, 7, 8, 9]), [8, 5, 4, 7, 1, 9, 6, 3, 0, 2]);
    let sum = 0;
    for (let i = 0; i < 100000; i++) sum += r.nextGaussian() + r.nextDouble() + r.nextInt(7);
    assert.equal(sum, 350275.735684089);
  });

  it('writes every table the trading model declares, every column, of its type', () => {
    const model = readFileSync(runfile(process.env.TRADING_MODEL!), 'utf8');
    const kinds: Record<string, ColumnKind> = { VARCHAR: 'text', DOUBLE: 'double', INTEGER: 'integer', TIMESTAMP: 'instant', BIT: 'truth', DATE: 'day' };
    const precise: Record<string, ColumnKind> = { Varchar: 'text', Double: 'double', Int: 'integer', Timestamp: 'instant', Boolean: 'truth', StrictDate: 'day' };
    const split = (columns: string): string[] => columns.split(/,\s*(?![^(]*\))/).map((c) => c.trim());
    // a name as a pattern's literal text: every character a pattern reads specially escaped, the backslash included
    // (CodeQL's incomplete-escaping alert, PR #204, 2026-12-10: only the dot was)
    const literal = (text: string): string => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const table = (name: string): string | undefined =>
      new RegExp(`^\\s*Table ${literal(name)} \\((.*)\\)\\s*$`, 'm').exec(model)?.[1];
    // a table the store declares itself, or an ingest's dataset (docs/DESK_DATA_ROADMAP_2026_10_29.md A2): one that
    // reads a source's table takes its columns, one written out its own
    const declared = (name: string): Record<string, ColumnKind> | undefined => {
      const own = table(name);
      if (own !== undefined) {
        return Object.fromEntries(split(own).map((c) => {
          const [column, type] = c.split(/\s+/) as [string, string];
          return [column, kinds[type.replace(/\(.*$/, '')]!];
        }));
      }
      const dataset = new RegExp(`^\\s*${literal(name)}\\( (.*) \\) pk=`, 'm').exec(model)?.[1];
      if (dataset === undefined) return undefined;
      const read = /^\|#>\{[\w:]+\.(\w+|"[^"]+")\}#$/.exec(dataset);
      if (read) {
        const source = table(read[1]!);
        return source === undefined ? undefined : Object.fromEntries(split(source).map((c) => {
          const [column, type] = c.split(/\s+/) as [string, string];
          return [column, kinds[type.replace(/\(.*$/, '')]!];
        }));
      }
      return Object.fromEntries(split(dataset).map((c) => {
        const [column, type] = c.split(/\s*:\s*/) as [string, string];
        return [column, precise[type.replace(/[([].*$/, '')]!];
      }));
    };
    for (const t of MARKET_TABLES.filter((m: MarketTable) => m.name !== 'world')) {
      const columns = declared(t.name);
      assert.ok(columns !== undefined, `the model declares ${t.name}`);
      assert.deepEqual(t.shape, columns, t.name);
    }
  });

  it('writes the reference once, then the morning\'s tape and wire, then each beat\'s rows', async () => {
    const w = await world();
    const { written } = w;
    const count = (t: string): number => written.get(t)?.length ?? 0;
    assert.equal(count('EXCHANGE'), 5, 'New York\'s two, London, Frankfurt and Tokyo');
    assert.equal(count('SECTOR'), 13, 'the eleven GICS sectors, crypto and FX');
    assert.equal(count('EQUITY'), 40);
    assert.equal(count('INSTRUMENT'), 40 + 8 + w.world.bank.options.length + 10, 'every name, coin, listed option and pair');
    assert.equal(w.world.bank.options.length, 4 * 3 * 9 * 2);
    assert.deepEqual([count('BUSINESS_UNIT'), count('TRADER'), count('DESK'), count('BOOK'), count('COUNTERPARTY')], [1, 24, 8, 14, 20]);
    assert.equal(count('RISK_LIMIT'), 16, 'a day loss and a gross limit for each desk, every one holding positions');
    assert.equal(count('FX_RATE'), 10, 'every pair priced at the start');
    // the morning: the session opened two minutes ago, each print in order, numbered by its place
    const tape = written.get('MARKET_TRADE')!;
    assert.ok(tape.length > 50, `a morning's prints: ${tape.length}`);
    tape.forEach((p, i) => {
      assert.equal(p.SEQUENCE_NUMBER, i + 1);
      assert.ok((p.PRINT_TIME as number) >= w.world.sessionOpen && (p.PRINT_TIME as number) < w.world.sessionOpen + 120_000);
      if (i > 0) assert.ok((p.PRINT_TIME as number) >= (tape[i - 1]!.PRINT_TIME as number));
    });
    // a quote is the latest: the morning writes none of a name's; the opening quotes every pair and listed option
    const kindOf = new Map((written.get('INSTRUMENT') ?? []).map((i) => [i.INSTRUMENT_ID, i.ASSET_CLASS]));
    assert.deepEqual(Object.entries(grouped(written.get('MARKET_QUOTE') ?? [], (q) => String(kindOf.get(q.INSTRUMENT_ID))))
      .map(([k, qs]) => [k, qs.length]).sort(), [['FX', 10], ['OPTION', w.world.bank.options.length]]);
    const morning = tape.length;
    assert.equal(w.world.counts.morningPrints, morning);

    await run(w, 20);
    const quotes = written.get('MARKET_QUOTE')!;
    assert.ok(quotes.length >= 40 + 10 + w.world.bank.options.length, 'every equity quoted at the first beat');
    for (const q of quotes) {
      assert.ok((q.BID as number) < (q.ASK as number), `${String(q.QUOTE_ID)}: bid under ask`);
      assert.equal(q.MID, ((q.BID as number) + (q.ASK as number)) / 2);
      assert.ok((q.BID_SIZE as number) > 0 && (q.ASK_SIZE as number) > 0);
    }
    const prints = written.get('MARKET_TRADE')!.slice(morning);
    assert.ok(prints.length > 100, `twenty seconds' prints: ${prints.length}`);
    for (const p of prints) {
      assert.ok(['B', 'S', null].includes(p.AGGRESSOR_SIDE as string | null));
      assert.equal(p.IS_OFF_EXCHANGE, p.AGGRESSOR_SIDE === null, 'only an off-exchange print has no aggressor');
      assert.ok(['@', 'I'].includes(p.TRADE_CONDITION as string));
    }
    assert.deepEqual(written.get('MARKET_TRADE')!.map((p) => p.SEQUENCE_NUMBER), written.get('MARKET_TRADE')!.map((_, i) => i + 1));
    // the bank's day: orders worked into fills and routes, priced requests, the world said
    const orders = written.get('TRADE_ORDER') ?? [];
    assert.ok(orders.length > 0, 'orders arrive');
    const executions = written.get('EXECUTION') ?? [];
    const ids = new Set(orders.map((o) => o.ORDER_ID));
    for (const e of executions) assert.ok(ids.has(e.ORDER_ID), 'a fill is of an order');
    for (const r of written.get('FX_RATE')!) assert.ok((r.BID_RATE as number) < (r.ASK_RATE as number));
    const rfqs = written.get('RFQ') ?? [];
    assert.ok(rfqs.length > 0, 'clients ask for prices');
    assert.ok(rfqs.every((r) => ['NEW', 'QUOTED', 'DECLINED', 'DONE', 'MISSED', 'EXPIRED'].includes(r.STATUS as string)));
    assert.deepEqual((written.get('world') ?? []).slice(0, 4).map((r) => [r.item, r.state]),
      [['equities', 'simulated'], ['crypto', 'simulated'], ['news', 'simulated'], ['filings', 'simulated']]);
    w.world.close();
  });

  it('a minute of news: stories in time order, each with a source, a category and an urgency; a story\'s move its sign', async () => {
    const w = await world({ news: 120 });
    await run(w, 60);
    const stories = w.written.get('NEWS_STORY')!;
    assert.ok(stories.length > 50, `a busy wire's minute: ${stories.length}`);
    stories.forEach((s, i) => {
      assert.match(s.STORY_ID as string, /^NS-\d{7}$/);
      assert.ok(typeof s.HEADLINE === 'string' && (s.HEADLINE as string).length > 10);
      assert.ok(['FLASH', 'STORY', 'BRIEF'].includes(s.URGENCY as string));
      if (i > 0) assert.ok((s.PUBLISH_TIME as number) > (stories[i - 1]!.PUBLISH_TIME as number), 'a story a millisecond after the last at least');
      const sentiment = s.SENTIMENT as number | null;
      if (sentiment !== null) assert.ok(sentiment >= -1 && sentiment <= 1);
    });
    const categories = new Set(stories.map((s) => s.CATEGORY));
    for (const c of ['Macro', 'Industry', 'Analyst']) assert.ok(categories.has(c), `a minute has ${c} stories`);
    w.world.close();
  });

  // THE RISK DEMO'S WORLD, ON THE MARKET'S (phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third unit): its
  // DEMO_POSITIONS, DEMO_INSTRUMENTS and DEMO_STORM as the market's `positions`, `names` and `storm`
  it('`positions` over every book, each what its desk trades; `storm`, every name, pair and option re-quoted ten times a second', async () => {
    const w = await world({ positions: 1000, storm: true });
    const positions = w.written.get('POSITION')!;
    assert.equal(positions.length, 1000);
    assert.equal(new Set(positions.map((p) => p.POSITION_ID)).size, 1000, 'each position its own id');
    const books = new Map(w.written.get('BOOK')!.map((b) => [b.BOOK_ID, b]));
    const desks = new Map(w.world.bank.desks.map((d) => [d.DESK_ID, d]));
    const instruments = new Map(w.written.get('INSTRUMENT')!.map((i) => [i.INSTRUMENT_ID, i]));
    const regionOf = new Map(w.world.equities.map((n) => [n.instrumentId, n.region]));
    const holding = new Set<unknown>();
    for (const p of positions) {
      const book = books.get(p.BOOK_ID);
      assert.ok(book !== undefined, `${String(p.POSITION_ID)}'s book is the bank's`);
      holding.add(book.DESK_ID);
      assert.ok((p.QUANTITY as number) > 0, 'held long');
      const desk = desks.get(book.DESK_ID as string)!;
      const instrument = instruments.get(p.INSTRUMENT_ID)!;
      assert.equal(p.CURRENCY, instrument.CURRENCY, 'a position in its instrument\'s currency');
      const holds = { CRYPTO: 'CRYPTO', EQUITY: 'EQUITY', EQUITY_DERIVATIVES: 'OPTION', FX: 'FX' }[desk.ASSET_CLASS as string];
      assert.equal(instrument.ASSET_CLASS, holds, `a ${String(desk.ASSET_CLASS)} book holds ${String(holds)}`);
      if (holds === 'EQUITY') assert.equal(regionOf.get(p.INSTRUMENT_ID as string), desk.REGION, 'an equity desk holds its region\'s names');
    }
    assert.deepEqual([...holding].sort(), ['DESK-APAC', 'DESK-CYC', 'DESK-DIG', 'DESK-EMEA', 'DESK-EQD', 'DESK-FX', 'DESK-HCF', 'DESK-TMT'],
      'every desk holds positions, each in instruments the market quotes');
    // every name, coin and pair held; of the options, the derivatives books' 71 positions each, both walking the chain from its start
    assert.equal(new Set(positions.map((p) => p.INSTRUMENT_ID)).size, 40 + 8 + 10 + 71, 'every name, coin and pair held, and 71 options');
    const opened = w.written.get('MARKET_QUOTE')!.length;
    assert.equal(opened, 10 + w.world.bank.options.length, 'a quote is the latest: the morning writes none of a name\'s; the opening every pair\'s and option\'s');
    await run(w, 2);
    const quoted = new Map<unknown, number>();
    for (const q of w.written.get('MARKET_QUOTE')!.slice(opened)) quoted.set(q.INSTRUMENT_ID, (quoted.get(q.INSTRUMENT_ID) ?? 0) + 1);
    const every = [...[...w.world.equities, ...w.world.coins].map((n) => [n.sym, n.instrumentId]),
      ...w.world.bank.day.pairs.map((p) => [p.pair, p.instrument]), ...w.world.bank.options.map((o) => [o.ticker, o.instrument])];
    for (const [sym, id] of every) {
      assert.ok((quoted.get(id) ?? 0) >= 20, `${sym} re-quoted every 100 ms for two seconds: ${quoted.get(id)}`);
    }
    w.world.close();
  });

  // THE RISK DEMO'S PIVOTS, ON THE MARKET'S (phase 5's third unit; the user, 2026-12-19: desks in three regions,
  // instruments in several currencies, FX and option positions with live quotes)
  it('desks in three regions; names in four currencies; the FX and derivatives desks holding pairs and options, each quoted', async () => {
    const w = await world();
    const desks = w.written.get('DESK')!;
    assert.deepEqual(Object.fromEntries(Object.entries(grouped(desks, (d) => String(d.REGION))).map(([r, ds]) => [r, ds.map((d) => d.DESK_ID)])), {
      AMER: ['DESK-TMT', 'DESK-HCF', 'DESK-CYC', 'DESK-DIG', 'DESK-EQD'], EMEA: ['DESK-FX', 'DESK-EMEA'], APAC: ['DESK-APAC'],
    });
    const instruments = w.written.get('INSTRUMENT')!;
    const listed = (kind: string): Record<string, number> => Object.fromEntries(Object.entries(grouped(
      instruments.filter((i) => i.ASSET_CLASS === kind), (i) => String(i.CURRENCY))).map(([c, is]) => [c, is.length]));
    assert.deepEqual(listed('EQUITY'), { USD: 32, GBP: 2, EUR: 2, JPY: 4 }, 'one name in ten listed in Europe, one in Tokyo');
    assert.deepEqual(listed('FX'), { USD: 4, JPY: 3, CHF: 1, CAD: 1, GBP: 1 }, 'each pair in the currency it is quoted in');
    assert.deepEqual(listed('OPTION'), { USD: w.world.bank.options.length });
    // a name abroad: its exchange's, its price a local one, its prints there
    const tokyo = w.world.equities.find((n) => n.currency === 'JPY')!;
    assert.deepEqual([tokyo.exchange, tokyo.region, tokyo.tick, Number.isInteger(tokyo.prevClose)], ['XTKS', 'APAC', 1, true]);
    await run(w, 5);
    const venues = new Set(w.written.get('MARKET_TRADE')!.filter((t) => t.INSTRUMENT_ID === tokyo.instrumentId).map((t) => t.VENUE));
    assert.ok([...venues].every((v) => v === 'XTKS' || v === 'XOFF') && venues.has('XTKS'), `Tokyo's prints: ${[...venues].join(', ')}`);
    // every position in its instrument's currency; the FX desk's in the pairs, in millions; the derivatives desk's in options
    const positions = w.written.get('POSITION')!;
    const byId = new Map(instruments.map((i) => [i.INSTRUMENT_ID, i]));
    const bookDesk = new Map(w.written.get('BOOK')!.map((b) => [b.BOOK_ID, b.DESK_ID]));
    for (const p of positions) assert.equal(p.CURRENCY, byId.get(p.INSTRUMENT_ID)!.CURRENCY, `${String(p.POSITION_ID)}'s currency`);
    const fx = positions.filter((p) => bookDesk.get(p.BOOK_ID) === 'DESK-FX');
    assert.equal(fx.length, 10, 'the FX desk holds every pair');
    assert.ok(fx.every((p) => byId.get(p.INSTRUMENT_ID)!.ASSET_CLASS === 'FX' && (p.QUANTITY as number) % 1e6 === 0));
    assert.ok(positions.filter((p) => bookDesk.get(p.BOOK_ID) === 'DESK-EQD').every((p) => byId.get(p.INSTRUMENT_ID)!.ASSET_CLASS === 'OPTION'));
    assert.deepEqual([...new Set(positions.map((p) => p.CURRENCY))].sort(), ['CAD', 'CHF', 'EUR', 'GBP', 'JPY', 'USD']);
    // the pairs' and the options' quotes: each its instrument's, its bid under its ask; an option's moved with its underlying
    const quotes = w.written.get('MARKET_QUOTE')!;
    const pairQuotes = quotes.filter((q) => byId.get(q.INSTRUMENT_ID)!.ASSET_CLASS === 'FX');
    assert.equal(new Set(pairQuotes.map((q) => q.INSTRUMENT_ID)).size, 10);
    const optionQuotes = quotes.filter((q) => byId.get(q.INSTRUMENT_ID)!.ASSET_CLASS === 'OPTION');
    assert.ok(optionQuotes.length > w.world.bank.options.length, `the options re-quoted as their underlyings moved: ${optionQuotes.length}`);
    for (const q of [...pairQuotes, ...optionQuotes]) assert.ok((q.BID as number) > 0 && (q.BID as number) < (q.ASK as number));
    w.world.close();
  });

  it('a change by hand: a desk\'s row, moved to another region, written as the world writes any', async () => {
    const w = await world();
    const before = w.written.get('DESK')!.length;
    const moved = { ...w.world.bank.desks.find((d) => d.DESK_ID === 'DESK-DIG')!, REGION: 'APAC' };
    await w.world.publish(DESK, [moved]);
    const after = w.written.get('DESK')!;
    assert.equal(after.length, before + 1);
    assert.deepEqual([after.at(-1)!.DESK_ID, after.at(-1)!.REGION], ['DESK-DIG', 'APAC']);
    assert.equal(w.world.bank.desks.find((d) => d.DESK_ID === 'DESK-DIG')!.REGION, 'AMER', 'the bank\'s own row as it was');
    w.world.close();
  });

  it('the same seed, the same world; another seed, another', async () => {
    const a = await world();
    const b = await world();
    const c = await world({ seed: 7 });
    await run(a, 5);
    await run(b, 5);
    await run(c, 5);
    const first = (w: { written: Written }, t: string): unknown => w.written.get(t)!.slice(0, 200);
    assert.deepEqual(first(a, 'MARKET_TRADE'), first(b, 'MARKET_TRADE'));
    assert.deepEqual(first(a, 'INSTRUMENT'), first(b, 'INSTRUMENT'));
    assert.notDeepEqual(first(a, 'INSTRUMENT'), first(c, 'INSTRUMENT'));
    for (const w of [a, b, c]) w.world.close();
  });
});
