// THE TRADING DESK'S MODEL (docs/DEEPHAVEN_TRADER_DEMOS_2026_10_24.md K2, DH34; docs/ONE_CONNECTION_DESK_2026_10_28.md
// D2): three files, in order --
//   1. the ONE TRADING MODEL: the stress corpus's classes, store and mappings (//scripts/corpus:trading_model, `corpus`
//      here), whose tables the desk's deployments land in the tab's DuckDB and on a Deephaven server (environments.pure);
//   2. the DESK'S OWN MODEL (market.pure): each area's data product and data space, the desk's mapping and data product
//      over them, the world's status (its table, and its own small product), the options' and the screens' functions --
//      what every screen of the desk shows;
//   3. its ENVIRONMENTS (environments.pure): a pair of connections and a runtime for the tab's DuckDB and for a Deephaven
//      server, each an execution context of the data space `market::TradingDesk`.
// A page plans the corpus's classes (marketdata::MarketTrade, products::Instrument, ...) through the desk's data space:
// its contexts read the desk's data product, whose mapping includes each area's data space (market.pure). The desk's
// saved queries name the screens' functions and the data space; the page names the context it runs on (Open With ▸).

/** The desk's model: its three files' text, joined as a project's files are (the corpus, the desk's own, the
 *  environments). */
export const DESK_MODEL = (corpus: string, desk: string, environments: string): string =>
  `${corpus}\n${desk}\n${environments}`;

/** The desk's data space (environments.pure). */
export const DESK_SPACE = 'market::TradingDesk';

/** The project the desk's three files are, a version the site releases (demo/releases/index.json, its trading model the
 *  markets project's copy): every screen's saved query belongs to it, and the desk reads its model from the model
 *  home by it (desk.ts). */
export const MARKET_PROJECT = { groupId: 'org.finos.legend.lite.demo', artifactId: 'trader-screens', versionId: 'local' } as const;

/** The desk among Open…'s Examples (`#example=trading-desk`). */
export const DESK_ID = 'trading-desk';

/** An execution context of the desk's data space: its name, and the runtime it runs on. */
export interface DeskContext {
  readonly name: string;
  readonly runtime: string;
}

/** The tab's own DuckDB: the data space's default. */
export const IN_TAB: DeskContext = { name: 'In this tab', runtime: 'market::InTabRuntime' };

/** A Deephaven server. */
export const ON_DEEPHAVEN: DeskContext = { name: 'Deephaven', runtime: 'market::DeephavenRuntime' };

/** What lands on the Deephaven server, from where, keeping how much (environments.pure; docs/DEPLOYMENT_DESIGN_2026_11_14.md
 *  §8): its plan is data for lite's fixed loader. */
export const DESK_ON_DEEPHAVEN = 'market::DeskOnDeephaven';

/** What lands in the tab's own DuckDB, from the world simulated in it, keeping how much (environments.pure): the tab's
 *  landing asks each table's plans with it. */
export const DESK_IN_TAB = 'market::DeskInTab';
