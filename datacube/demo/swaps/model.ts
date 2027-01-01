// THE SWAPS DESK'S PROJECT: the one trading model (//scripts/corpus:trading_model, the site's one copy), the pricing
// library and the projects it reads (//projects:pricing_library), the desk's own model (swaps.pure) and where it runs
// (environments.pure). A version the site releases (demo/releases/index.json): every screen's saved query belongs to it.

/** The project's model: its files' texts, in order. */
export const SWAPS_MODEL = (trading: string, pricing: string, desk: string, environments: string): string =>
  [trading, pricing, desk, environments].join('\n');

export const SWAPS_PROJECT = { groupId: 'org.finos.legend.lite.demo', artifactId: 'swaps-desk', versionId: 'local' } as const;

/** The desk's data space (environments.pure). */
export const SWAPS_SPACE = 'swaps::SwapsDesk';

/** The desk among Open…'s Examples (`#example=swaps-desk`). */
export const SWAPS_ID = 'swaps-desk';

/** The tab's own DuckDB, the data space's one context. */
export const SWAPS_IN_TAB = { name: 'In this tab', runtime: 'swaps::InTabRuntime' } as const;

/** Where the pricing library runs: the landed tables as its own stores. */
export const PRICING_RUNTIME = 'swaps::PricingRuntime';

/** What lands in the tab, from the simulated world. */
export const SWAPS_DEPLOYMENT = 'swaps::DeskInTab';
