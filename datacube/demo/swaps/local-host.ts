// THE SWAPS DESK IN THIS TAB: its systems simulated and its swaps priced in the tab's own DuckDB (live-swaps.ts), the rows
// of its data space's one context and of its deployment. Fetched and begun when a grid first reads them (live-desk.ts).

import type { LiveStarted } from '../../src/live-in-tab.ts';
import type { InTab } from '../live-desk.ts';
import { openLiveSwaps } from './live-swaps.ts';
import { SWAPS_DEPLOYMENT, SWAPS_IN_TAB } from './model.ts';

/** The desk begun, its size and pace the page's address's where it says (`swaps`, `swaps-every` in ms: a test's). */
export async function startSwaps({ model, planner: page, duck }: InTab): Promise<Omit<LiveStarted, 'model'>> {
  const address = new URLSearchParams(location.search);
  const number = (name: string, key: string) => (address.has(name) ? { [key]: Number(address.get(name)) } : {});
  const planner = page.withModel(model, SWAPS_IN_TAB.runtime);
  await planner.warmUp();
  const onDeployment = page.withModel(model, SWAPS_DEPLOYMENT);
  const desk = await openLiveSwaps({
    connect: () => duck.connect({ whole: true }), on: duck.engine, planner, model, watched: () => document.visibilityState === 'visible',
    ...number('swaps', 'swaps'), ...number('swaps-every', 'everyMs'),
  });
  addEventListener('pagehide', () => { desk.close().catch(() => { /* the page is gone */ }); });
  // for the browser harness only (demo/verify-swaps-desk.mjs): how the desk started and what its moves took
  Object.assign(window, { __swaps: () => ({ started: desk.started, counts: desk.counts, live: desk.live.counts }) });
  return { planner: (on) => (on === SWAPS_DEPLOYMENT ? onDeployment : planner), reader: () => desk.live.reader() };
}
