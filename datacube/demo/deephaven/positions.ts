// THE POSITIONS SOURCE ON THE DESK'S DEEPHAVEN (docs/DEEPHAVEN_PLAN_2026_10_22.md D0, DH23; phase 5 of
// docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third unit: the risk demo's pages moved onto the market demo's
// tables): what a cube page over the desk's Deephaven reads -- the desk's model (market/model.ts: the one trading
// model, the desk's own, its environments), the planner and the engine, the source every grid reads (each position with
// its book, desk and instrument, at its live price, valued) and its columns as a cube shows them. Shared by the cube
// page (cube.ts) and the page of several grids (board.ts). The tables are the market world's, landed on the server by
// lite's loader from the desk's deployment (market/on-deephaven.ts); the risk demo's own source (risk.ts, on the
// Deephaven line) read its server script's five tables.

import type { CubeSource, QuerySource } from '../../src/cube-document.ts';
import { LitePlanner } from '../../src/lite-planner.ts';
import type { ColumnSpec, CubeSnapshot } from '../../src/snapshot.ts';
import type { ValueSpecification } from '../../../pure-protocol/src/index.ts';
import { openDeephaven } from '../../../engine-client/src/doors/deephaven.ts';
import { DESK_MODEL, DESK_SPACE, MARKET_PROJECT, ON_DEEPHAVEN } from './market/model.ts';

/** The engine, as its door hands it. */
type DeephavenEngine = Awaited<ReturnType<typeof openDeephaven>>;

/** The runtime the grids plan against: the desk's data space's Deephaven context's (environments.pure). */
export const RUNTIME = ON_DEEPHAVEN.runtime;

/**
 * The cube's source, the risk demo's columns: every position, with its book's desk (the desk's name and region) and its
 * instrument (its sector and currency), at its instrument's live mid, valued (mv: its quantity at the mid, in the
 * instrument's own currency, as the risk demo's) -- read through the trading model's classes, as every screen of the
 * desk reads them (market.pure `riskPositions`), and joined to the quotes LEFT, as the risk demo's source joined its
 * prices: a position whose instrument has no quote yet keeps its row, its price and value none.
 */
export const SOURCE = 'positions::Position.all()'
  + '->project(~[pid:x|$x.positionId, desk:x|$x.book.desk.name, region:x|$x.book.desk.region,'
  + ' sector:x|$x.instrument.sector.name, ccy:x|$x.instrument.currency,'
  + ' inst_id:x|$x.instrument.instrumentId, qty:x|$x.quantity])'
  + '->join(marketdata::MarketQuote.all()->project(~[px_iid:x|$x.instrument.instrumentId, px:x|$x.mid]),'
  + ' meta::pure::functions::relation::JoinKind.LEFT, {p, q|$p.inst_id == $q.px_iid})'
  + '->extend(~[mv:x|$x.qty * $x.px])';

/** The columns the cube shows, and how each aggregates: the risk demo's. Each aggregated column is declared a measure:
 *  the market's position id is text ('POS-00001'), which a cube takes for a dimension unless told (snapshot.ts
 *  `kindOf`), where the risk demo's was a number, a measure by its type; counted, it is spread across a pivot's values
 *  as the risk demo's was. */
const SHOWN: Readonly<Record<string, ColumnSpec['aggregate'] | null>> = {
  desk: null, sector: null, region: null, ccy: null, inst_id: null,
  pid: 'count', qty: 'sum', px: 'average', mv: 'sum',
};

/**
 * THE SOURCE AS A SAVED PAGE WRITES IT DOWN (docs/DEEPHAVEN_PLAN_2026_10_22.md B2): the query it is -- its text and
 * the context it runs on, a saved query of the desk's own project (market/model.ts MARKET_PROJECT) -- and its columns,
 * never its rows: they are the server's. A page opens a grid over it again where its text is the source's
 * (`isPositionsSource`).
 */
export function positionsSource(columns: readonly ColumnSpec[]): QuerySource {
  return {
    _type: 'savedQuery',
    name: 'Positions',
    query: {
      name: 'Positions', ...MARKET_PROJECT,
      // the desk's classes, through the desk's data space, on its Deephaven context
      executionContext: { _type: 'dataSpaceExecutionContext', dataSpacePath: DESK_SPACE, executionKey: ON_DEEPHAVEN.name },
      content: SOURCE,
    },
    columns: columns.map((c) => ({ name: c.name, type: c.type })),
  };
}

/** Whether a saved cube's source is the positions source: its query's text. */
export function isPositionsSource(source: CubeSource): boolean {
  return source._type === 'savedQuery' && source.query.content === SOURCE;
}

/** The desk's server as the page reaches it: its address and its (test) key, from the page's config.json. */
export interface PositionsConfig {
  readonly url: string;
  readonly psk: string;
}

/** The page's config.json, as its site writes it (demo/deephaven/site.mjs serveDemo): the desk's server. The pages'
 *  one read of it, beside their one read of the desk's model files (`deskModel`): this module is where a page over the
 *  positions source reads its site (tools/guards/PlannedSqlTest.java FETCHES). */
export async function positionsConfig(): Promise<PositionsConfig> {
  const got = await fetch('config.json');
  if (!got.ok) throw new Error(`the page's site serves no config.json (${got.status})`);
  return await got.json() as PositionsConfig;
}

/** What a page over the positions source starts from: its model, planner and engine, and a cube of the source. */
export interface Positions {
  readonly model: string;
  readonly planner: LitePlanner;
  readonly engine: DeephavenEngine;
  /** The source's query and its columns as a cube shows them, and the source as a saved page writes it down. */
  readonly query: ValueSpecification;
  readonly columns: readonly ColumnSpec[];
  readonly source: QuerySource;
  /** The source, grouped by `rows` and pivoted on `pivotOn` (none: flat). */
  cube(rows: readonly string[], pivotOn?: readonly string[]): CubeSnapshot;
}

/** The desk's model as the page's site serves it: its three files (market/model.ts DESK_MODEL), the environments the
 *  site's copy, its Deephaven context at the site's server. */
export async function deskModel(): Promise<string> {
  const [corpus, desk, environments] = await Promise.all(['trading-model.pure', 'market.pure', 'environments.pure']
    .map(async (file) => {
      const got = await fetch(file);
      if (!got.ok) throw new Error(`the page's site serves no ${file} (${got.status})`);
      return got.text();
    }));
  return DESK_MODEL(corpus!, desk!, environments!);
}

/** Plans in this tab on the desk's Deephaven runtime, signs in to the server, and types the source's columns. */
export async function openPositions(config: PositionsConfig): Promise<Positions> {
  const model = await deskModel();
  const planner = new LitePlanner({ model, runtime: RUNTIME, assetBaseUrl: './' });
  await planner.warmUp();
  const engine = await openDeephaven({
    url: config.url,
    signIn: { type: 'io.deephaven.authentication.psk.PskAuthenticationHandler', token: config.psk },
  });
  const source = await planner.parse(SOURCE);
  const query = source.body[0];
  if (query === undefined) throw new Error('the positions source parsed to no expression');
  const types = new Map((await planner.relationType(source)).map((c) => [c.name, c.type]));
  const columns: ColumnSpec[] = Object.entries(SHOWN).map(([name, aggregate]) => {
    const type = types.get(name);
    if (type === undefined) throw new Error(`the positions source has no column '${name}'`);
    return aggregate ? { name, type, kind: 'measure', aggregate } : { name, type };
  });
  return {
    model,
    planner,
    engine,
    query,
    columns,
    source: positionsSource(columns),
    cube: (rows, pivotOn = []) => ({
      source: { query },
      columns,
      derived: [],
      rows: [...rows],
      pivotOn: [...pivotOn],
      sorts: [],
      epoch: 1,
    }),
  };
}
