// THE GRIDS WHOSE ROWS ARE IN A DATABASE OUTSIDE THE PAGE, by each road, made here and fetched as one: a file of each would
// cut the page's start into more pieces, and make it larger for every page.

import { LiteServer } from '../../engine-client/src/doors/lite-server.ts';
import { runsOnServer, snowflakeOnServer } from '../../engine-client/src/doors/server-deployment.ts';
import { runsOnSnowflake } from '../../engine-client/src/doors/snowflake.ts';
import { WasmGrammar } from '../../engine-client/src/legend/wasm-grammar.ts';
import { hostOf } from '../../engine-client/src/receipt.ts';
import type { LitePlanner } from './lite-planner.ts';
import { RoadGrids } from './road-grids.ts';
import { snowflakePerson } from './snowflake-sign-in.ts';

export { WarehouseGrids } from './warehouse-grids.ts';

/** Those through lite's server at `url`; those on Snowflake as the person signed in there (`signIn`, as `snowflakeGrids` has it). */
export function serverGrids(module: LitePlanner, url: string, database: string, signIn?: string): RoadGrids {
  const at = url.replace(/\/+$/, '');
  const server = new LiteServer(`${at}/api`);
  const planner = new WasmGrammar(module.port);
  return new RoadGrids(module, database === 'Snowflake' ? snowflakeOnServer(server, planner, snowflakePerson(signIn)) : runsOnServer(server, planner), `through lite's server at ${hostOf(at)}`);
}

/** Those straight from Snowflake as the person signed in there, by a token that `signIn` gives the page, else one of theirs. */
export function snowflakeGrids(module: LitePlanner, signIn: string | undefined): RoadGrids {
  return new RoadGrids(module, runsOnSnowflake(snowflakePerson(signIn), new WasmGrammar(module.port)), 'straight from this page');
}
