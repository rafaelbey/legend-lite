// THE HISTORIES THE TAB'S DUCKDB KEEPS, over the page's own planner module: a chunk of its own, fetched when a deployment's
// history is first read or its commands first asked for.

import { HistoryDoor, type HistoryHost } from '../../../engine-client/src/doors/history.ts';
import { WasmGrammar } from '../../../engine-client/src/legend/wasm-grammar.ts';
import type { LitePlanner } from '../lite-planner.ts';

export const historiesIn = (tab: HistoryHost, planner: LitePlanner): HistoryDoor => new HistoryDoor(tab, new WasmGrammar(planner.port), planner);
