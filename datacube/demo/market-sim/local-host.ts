// THE MARKET IN THIS TAB (docs/DUCKDB_LIVE_2026_10_25.md L3; docs/ONE_CONNECTION_DESK_2026_10_28.md step 5): the trading
// desk's simulator -- the market's tables made in the tab's own DuckDB by the planner's statements over the desk's model, a
// world simulated in the tab writing them (L2), the live engine (L1) following -- the rows of the data space's tab
// context ("In this tab": environments.pure) and of the desk's deployment in the tab. DataCube's grids on either follow
// it, each its own reader. Fetched and begun when a grid first reads its rows (live-desk.ts).

import type { LiveStarted } from '../../src/live-in-tab.ts';
import type { InTab } from '../live-desk.ts';
import { DESK_IN_TAB, IN_TAB } from '../deephaven/market/model.ts';
import { openLiveMarket } from './live-market.ts';

/** The market begun: its world sized by the page's address where it says (`market-names`, `market-tape`,
 *  `market-feed=off`: a test's), its model held by a planner of its own for each place its rows are read. */
export async function startMarket({ model, planner: page, duck }: InTab): Promise<Omit<LiveStarted, 'model'>> {
  const address = new URLSearchParams(location.search);
  const names = address.get('market-names');
  // the prints the world writes as it starts: the tape's whole bound, which the deployment keeps, measured in
  // docs/DUCKDB_LIVE_2026_10_25.md stage A -- at 25,000 every tab ticks in under a second; at 100,000 the Stock and News
  // tabs take 4-11 s a tick
  const tape = address.get('market-tape') ?? 25_000;
  const planner = page.withModel(model, IN_TAB.runtime);
  await planner.warmUp();
  const onDeployment = page.withModel(model, DESK_IN_TAB);
  const market = await openLiveMarket({
    connect: () => duck.connect({ whole: true }), planner, model,
    settings: { morningPrints: Number(tape), ...(names === null ? {} : { names: Number(names) }), ...(address.get('market-feed') === 'off' ? { feed: 'off' } : {}) },
  });
  addEventListener('pagehide', () => { market.close().catch(() => { /* the page is gone */ }); });
  // For the browser harness ONLY (demo/verify-live-desk.mjs): the market's counts -- the world's rows written and
  // the engine's emits -- which no page shows. Not product code.
  Object.assign(window, { __market: { counts: () => ({ world: market.world.counts, live: market.live.counts }) } });
  return { planner: (on) => (on === DESK_IN_TAB ? onDeployment : planner), reader: () => market.live.reader() };
}
