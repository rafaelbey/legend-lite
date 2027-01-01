// THE DESKS DATACUBE'S PAGE OFFERS, first under Open…'s Examples (live-desk.ts): another is another entry.

import type { ExamplePage } from '../src/examples/catalog.ts';
import { TRADING_DESK } from './deephaven/market/desk.ts';
import { openDesks, type DeskHost } from './live-desk.ts';
import { SWAPS_DESK } from './swaps/desk.ts';

export const openDesksHere = (host: DeskHost): ExamplePage[] => openDesks([TRADING_DESK, SWAPS_DESK], host);
