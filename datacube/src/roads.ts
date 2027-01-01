// THE PAGE'S ROAD TO A DATABASE OUTSIDE IT (docs/decisions/roads-rule.md), decided here alone, from the page's settings:
// what a grid there runs by (runtime-engines.ts), and what a person who chooses one is told.

import type { Roads } from './app/services.ts';
import { runtimesOf } from './runtime-connections.ts';

/** The page's road to a `database` outside it: lite's server; lite's warehouse, which passes queries on by its own one
 *  login, so it is read by alone; straight there; or why it has none. */
export type Road = { readonly by: 'server' | 'warehouse' | 'direct'; readonly why?: undefined } | { readonly by?: undefined; readonly why: string };

/** The road `roads` says for a `database`, else the only one the page has. A page that has two and does not say which has
 *  none: lite never picks. */
export function roadTo(database: string, { legendLite, linked, warehouse, by }: Roads): Road {
  const none = (why: string): Road => ({ why: `${database} is not reached from this page: ${why}` });
  const said = by[database];
  if (database === 'Snowflake') {
    if (said === undefined || said === 'direct') return { by: 'direct' };
    if (said !== 'server') return none(`config.json's roads say '${said}', and it goes by 'direct' or by 'server'`);
    if (linked) return none('your Snowflake token goes to the server that config.json names (legendLite), and this link names another');
  }
  if (said !== undefined && said !== 'server' && said !== 'warehouse') {
    return none(`config.json's roads say '${said}', and it goes by 'server' or by 'warehouse'`);
  }
  if (said === undefined && legendLite && warehouse) {
    return none("config.json names both lite's server (legendLite) and lite's warehouse (warehouse), and its roads do not say which one to go by");
  }
  // a warehouse that no setting names is one that the person signs in to by its address
  if (said === 'warehouse' || (said === undefined && !legendLite && warehouse)) return { by: 'warehouse' };
  if (said === undefined && !legendLite) return none("it goes through lite's server or lite's warehouse, and config.json names neither (legendLite, warehouse)");
  if (!legendLite) return none("it goes through lite's server, and config.json names none (legendLite)");
  return { by: 'server' };
}

/** How a person is told of each road. */
const HOW = { server: "through lite's server", warehouse: "through lite's warehouse, reading only", direct: 'straight from this page' } as const;

/** The database `path` of a model with these `elements` runs in, a runtime or a deployment, as a person reads it, and why
 *  nothing opens there. A runtime that runs in this page says no database, nor does a host that has no `roads`: it runs its
 *  grids itself. */
export function whereRuns(elements: readonly unknown[], roads: Roads | undefined): (path: string) => { readonly on?: string; readonly why?: string } {
  if (roads === undefined) return () => ({});
  const runtimes = runtimesOf(elements);
  return (path) => {
    const at = runtimes.get(path);
    if (at === undefined || at instanceof Error) return {};
    if (at.engine.kind === 'reached') {
      const { by, why } = roadTo(at.engine.database, roads);
      return why !== undefined ? { why } : { on: `${at.engine.database}, ${HOW[by]}` };
    }
    return at.loads === undefined ? {} : { on: [...new Set(at.connections.map((c) => c.databaseType))].join(', ') };
  };
}
