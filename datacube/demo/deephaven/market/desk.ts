// THE TRADING DESK, AN EXAMPLE OF DATACUBE'S (docs/DEEPHAVEN_TRADER_DEMOS_2026_10_24.md, the trading desk;
// docs/ONE_CONNECTION_DESK_2026_10_28.md), the same on every site -- where its grids run is DataCube's, by its runtime's
// connections (step 5: the tab's DuckDB, or a Deephaven server):
//
//   * THE PROJECT the desk's saved queries belong to: the one trading model, the desk's own
//     and its environments (environments.pure: the data space market::TradingDesk, a context for the tab's DuckDB and
//     one for a Deephaven server) -- a version the site releases (demo/releases/index.json);
//   * THE MARKET IN THIS TAB: the stores of the data space's tab context made live in the tab's DuckDB, a world simulated
//     in it writing them (market-sim/local-host.ts);
//   * THE PAGE (trading-desk.page.json): a sheet per screen, on the context the deployment names (config.json
//     `contexts`), else the tab's.

import type { LiveDesk } from '../../live-desk.ts';
import { DESK_ID, DESK_IN_TAB, DESK_SPACE, IN_TAB, MARKET_PROJECT, ON_DEEPHAVEN } from './model.ts';

export const TRADING_DESK: LiveDesk = {
  id: DESK_ID,
  project: MARKET_PROJECT,
  space: DESK_SPACE,
  words: {
    [IN_TAB.name]: {
      label: 'Trading desk: ten screens, live in this tab',
      about: 'A trading floor on one page, a tab a screen, every figure computed by DuckDB in this tab from a market world '
        + 'simulated in it, ticking: the market map and movers; a stock from the open, its candles, quote, prints and news; a '
        + 'news terminal; the order flow; a crypto desk, its coins live from Coinbase Exchange\'s public feed where this '
        + 'browser reaches it and simulated where it does not; the execution blotter; TCA and markouts; P&L against limits; '
        + 'the options chain and its risk; FX rates, crosses and RFQs.',
    },
    [ON_DEEPHAVEN.name]: {
      label: 'Trading desk: ten screens, live on Deephaven',
      about: 'A trading floor on one page, a tab a screen, every figure computed by the market\'s Deephaven and ticking: '
        + 'the market map and movers; a stock from the open, its candles, quote, prints and news; a news terminal; the order '
        + 'flow -- bought against sold, blocks, venues; a crypto desk on Coinbase\'s feed; the execution blotter; TCA and '
        + 'markouts; P&L against limits; the options chain and its risk; FX rates, crosses and RFQs.',
    },
  },
  on: [IN_TAB.runtime, DESK_IN_TAB],
  start: async (tab) => (await import('../../market-sim/local-host.ts')).startMarket(tab),
  page: 'releases/trader-screens/trading-desk.page.json',
};
