// THE SWAPS DESK LIVE IN THE TAB'S DUCKDB: its tables made as their ingests declare them, in a database of the project's
// own; the simulated systems' rows landed in them (world.ts); and the pricing library run over what landed, its answer
// landed beside it -- at the start for the day's open, then each time the market moves. Every number a screen shows is
// the database's, computed from those tables. No SQL is written here: each statement is the planner's.

import { openLiveDuckDb, type LiveDuckDbDoorOptions } from '../../../engine-client/src/doors/live-duckdb.ts';
import { parameterKind, type ParameterKind } from '../../../engine-client/src/types.ts';
import type { LitePlanner } from '../../src/lite-planner.ts';
import { isoDay } from '../market-sim/format.ts';
import { TableRows, type ColumnKind, type MarketTable } from '../market-sim/tables.ts';
import { PRICING_RUNTIME, SWAPS_DEPLOYMENT } from './model.ts';
import { NOW, OPEN, RatesWorld, type Published } from './world.ts';

/** The live engine, as its door hands it. */
type LiveDuckDb = Awaited<ReturnType<typeof openLiveDuckDb>>['live'];

/** What a stress run publishes in. */
const STRESS = 'SWAP_STRESS';

/** What the desk's deployment lands, by the store that includes its ingest: the desk's lake, and the trading model's. */
const LANDED: Readonly<Record<string, readonly string[]>> = {
  'swaps::Lake': ['TC_TRADE', 'TC_TRADE_VERSION', 'TC_TRADE_PAYMENT', 'TC_COUNTERPARTY', 'TC_ENTITY_CSA', 'CB_BOOK', 'PR_TERMS', 'PR_PAYOUT',
    'PR_RATE_PAYOUT', 'PR_AMOUNT_PAYOUT', 'PR_CASHFLOW', 'MD_MARKET', 'MD_CURVE_KNOT', 'MD_FIXING', 'RATE_CURVE_POINT', 'MD_CURVE', 'MD_RATE_INDEX',
    'MD_DISCOUNT_BINDING', 'MD_INDEX_BINDING', 'CC_CALENDAR', 'CC_HOLIDAY', 'PR_JOINT_CALENDAR', 'PR_CALENDAR_DAY', 'RSK_VALUATION', 'SWAP_RESULT',
    'RSK_RISK_FACTOR', 'RSK_STRESS_SCENARIO', 'RSK_SCENARIO_SET', 'RSK_SCENARIO_SET_MEMBER', 'RSK_SCENARIO_SHOCK', STRESS],
  'store::DB': ['BUSINESS_UNIT', 'DESK', 'TRADER', 'BOOK', 'COUNTERPARTY', 'FX_RATE'],
};

/** The name each batch is held under while its land plan runs (the plans are asked for with it). */
const HELD = 'batch';

/** How a simulated row holds a column, by the kind of the type the compiler gives it. */
const KIND: Readonly<Partial<Record<ParameterKind, ColumnKind>>> = {
  string: 'text', float: 'double', decimal: 'double', integer: 'integer', instant: 'instant', day: 'day', boolean: 'truth',
};

export interface LiveSwapsOptions {
  /** A connection of the tab's DuckDB, set up: the writer's, and each reader's. */
  readonly connect: LiveDuckDbDoorOptions['connect'];
  /** A connection the desk's own database is made on. */
  readonly on: NonNullable<LiveDuckDbDoorOptions['apart']>['on'];
  /** The planner over the desk's model. */
  readonly planner: LitePlanner;
  readonly model: string;
  /** How many swaps the desk has dealt. */
  readonly swaps?: number;
  /** How often the market moves, and how often a client deals: a new swap every so many moves. */
  readonly everyMs?: number;
  readonly deals?: number;
  /** How many moves a stress run stands for, while a screen shows it. */
  readonly stressed?: number;
  /** Whether the page is being looked at (absent: it is). */
  readonly watched?: () => boolean;
  /** The time now (Date.now): a test's own; and false for no timer, the caller moving the market (`move`). */
  readonly clock?: () => number;
  readonly timer?: boolean;
}

/** What the desk did, for a page's harness and a test: its moves, what the last took, and why one failed. */
export interface SwapsCounts {
  moves: number;
  deals: number;
  /** The last move, ms: the pricing run, then every screen's queries. */
  pricedMs: number;
  shownMs: number;
  /** The stress runs, and what the last took, ms. */
  stresses: number;
  stressedMs: number;
  lastFailure: string | null;
}

export interface LiveSwaps {
  readonly live: LiveDuckDb;
  readonly world: RatesWorld;
  readonly counts: SwapsCounts;
  /** How long each part of the start took, ms. */
  readonly started: Readonly<Record<'asked' | 'made' | 'landed' | 'priced', number>>;
  /** The market moved once, the desk priced at it, and every screen told. */
  move(): Promise<void>;
  /** The desk priced under every scenario, and every screen told. */
  stress(): Promise<void>;
  close(): Promise<void>;
}

export async function openLiveSwaps(o: LiveSwapsOptions): Promise<LiveSwaps> {
  const clock = o.clock ?? Date.now;
  const pricing = o.planner.withModel(o.model, PRICING_RUNTIME);
  const planned = async (text: string) => pricing.plan(await pricing.parse(`|${text}`));
  const tables = Object.entries(LANDED).flatMap(([database, names]) => names.map((table) => ({ database, schema: 'default', table })));
  const [{ live, askedMs, madeMs }, shapes] = await Promise.all([
    openLiveDuckDb({
      connect: o.connect, planner: o.planner, timer: false, apart: { model: o.model, planner: o.planner, on: o.on },
      landing: { model: o.model, deployment: SWAPS_DEPLOYMENT, held: HELD }, tables,
    }),
    // each table's columns as the compiler types them, so none is written down here
    Promise.all(tables.map(async ({ database, table: name }): Promise<MarketTable> => ({
      name, shape: Object.fromEntries((await o.planner.relationType(await o.planner.parse(`|#>{${database}.${name}}#`))).map((c) => {
        const type = parameterKind(c.type);
        const kind = type && KIND[type];
        if (kind === undefined) throw new Error(`${name}.${c.name} is a ${c.type}, which no simulated row holds`);
        return [c.name, kind];
      })),
    }))),
  ]);
  const shape = new Map(shapes.map((t) => [t.name, t]));
  const land = async (rows: Published): Promise<void> => {
    for (const [table, more] of Object.entries(rows)) {
      const made = new TableRows(shape.get(table)!);
      for (const row of more) made.add(row);
      if (made.count > 0) await live.write(table, made.count, made.rows());
    }
  };

  let at = performance.now();
  const since = (): number => {
    const was = at;
    at = performance.now();
    return at - was;
  };
  const world = new RatesWorld({ now: clock(), ...(o.swaps === undefined ? {} : { swaps: o.swaps }) });
  // the pricing runs planned while the tables land: both valuations in one, then now's alone each time the market moves
  const days = planned(`pricing::calendarDays(%${isoDay(world.from)}, %${isoDay(world.to)})`);
  const every = planned(`swaps::priced(['${OPEN}', '${NOW}'])`);
  const valued = planned(`swaps::priced(['${NOW}'])`);
  valued.catch(() => { /* said when the market first moves */ });
  await land(world.first());
  await live.fill('PR_CALENDAR_DAY', await days);
  const landed = since();
  await live.fill('SWAP_RESULT', await every);
  const counts: SwapsCounts = { moves: 0, deals: 0, pricedMs: 0, shownMs: 0, stresses: 0, stressedMs: 0, lastFailure: null };
  const started = { asked: askedMs, made: madeMs, landed, priced: since() };

  let stressed: ReturnType<typeof planned> | undefined;
  const stressing = () => stressed ??= planned('swaps::stressed()');
  let stressedAt = -Infinity;
  const stress = async (): Promise<void> => {
    stressedAt = counts.moves;
    since();
    if (counts.stresses === 0) await land(world.scenarios());
    await live.fill(STRESS, await stressing());
    counts.stresses++;
    counts.stressedMs = since();
    await live.emit();
  };
  let moved = clock();
  const move = async (): Promise<void> => {
    const now = clock();
    const seconds = Math.max(1, (now - moved) / 1000);
    // before anything lands, so that a move that fails is tried again no sooner than the next is due
    moved = now;
    await land(world.tick(now, seconds));
    counts.moves++;
    if (counts.moves % (o.deals ?? 5) === 0) {
      await land(world.deal(now));
      counts.deals++;
    }
    since();
    await live.fill('SWAP_RESULT', await valued);
    counts.pricedMs = since();
    // told once its values have landed, so no screen shows a market its swaps are not yet priced at
    await live.emit();
    counts.shownMs = since();
    // planned now, ready for the screen that asks for it: the planner takes a second to write it, which the desk's own first
    // screens would have waited for
    stressing().catch(() => { /* said when it is run */ });
  };
  let busy = false;
  const timer = o.timer === false ? undefined : setInterval(() => {
    // a market no one is looking at waits: pricing it takes the tab's one database half a second each time
    if (busy || !live.followed || o.watched?.() === false) return;
    // every past day's moves on the whole book take it a few seconds more: only for a screen that shows them, at once the
    // first time, and then not at every move
    const due = live.follows(STRESS) && counts.moves >= stressedAt + (o.stressed ?? 10) ? stress
      : clock() - moved >= (o.everyMs ?? 3000) ? move : undefined;
    if (due === undefined) return;
    busy = true;
    due().then(() => { counts.lastFailure = null; }, (e: unknown) => {
      // the screens keep the values of the last run that ended, so one that did not is said
      counts.lastFailure = e instanceof Error ? e.message : String(e);
      console.error(`the swaps desk was not priced: ${counts.lastFailure}`);
    })
      .finally(() => { busy = false; });
  }, 200);
  return {
    live, world, counts, started, move, stress,
    close: async () => {
      if (timer !== undefined) clearInterval(timer);
      await live.close();
    },
  };
}
