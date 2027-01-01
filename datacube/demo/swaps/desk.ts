// THE SWAPS DESK, AN EXAMPLE OF DATACUBE'S (live-desk.ts): a desk that deals interest-rate swaps, on the one trading model
// and the pricing library -- its project a version the site releases, its systems simulated in the tab (live-swaps.ts).

import type { LiveDesk } from '../live-desk.ts';
import { SWAPS_DEPLOYMENT, SWAPS_ID, SWAPS_IN_TAB, SWAPS_PROJECT, SWAPS_SPACE } from './model.ts';

export const SWAPS_DESK: LiveDesk = {
  id: SWAPS_ID,
  project: SWAPS_PROJECT,
  space: SWAPS_SPACE,
  words: {
    [SWAPS_IN_TAB.name]: {
      label: 'Swaps desk: a book of 1,000 swaps, priced live in this tab',
      about: 'A rates desk\'s day: its interest-rate swaps in dollars, euros and sterling, each priced from its own terms by lite\'s '
        + 'pricing library as the market moves -- what the book is worth, what it made since last close and why, its DV01 by tenor, '
        + 'what a bad day would cost it, the rates the desk quotes, its clients, and two years of its curves. DuckDB in this tab computes every figure; the market and the trades are simulated.',
    },
  },
  on: [SWAPS_IN_TAB.runtime, SWAPS_DEPLOYMENT],
  start: async (tab) => (await import('./local-host.ts')).startSwaps(tab),
  page: 'releases/swaps-desk/swaps-desk.page.json',
};
