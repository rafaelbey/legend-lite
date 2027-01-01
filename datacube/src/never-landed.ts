// A DATABASE'S REFUSAL OF A DATASET THAT HAS NO TABLE YET, said by the dataset's name: Postgres's own words name a table
// that the model's author never wrote. Snowflake has one wording for what is not there and what a person may not read, so
// there both are said; and so of a schema that it lacks. For a grid whose rows are outside the page.

import { nothingLanded } from '../../engine-client/src/nothing-landed.ts';
import type { LitePlanner } from './lite-planner.ts';

/** `e` said by the dataset of `model` that lands on `runtime`; undefined where `e` says anything else. */
export async function neverLanded(e: unknown, module: LitePlanner, model: string, runtime: string): Promise<Error | undefined> {
  // a raise that lite has worded, a data product's among them, which gives the database's words after its own: a server's
  // refusal has its `raise`, and one that the page words has its `operands`
  const { raise, operands } = (e ?? {}) as { raise?: unknown; operands?: unknown };
  if (raise !== undefined || operands !== undefined) return undefined;
  const words = e instanceof Error ? e.message : '';
  const postgres = /relation "([^"]+)" does not exist/.exec(words)?.[1];
  const [, kind, whole = ''] = /(Object|Schema) '([^']+)' does not exist or not authorized/.exec(words) ?? [];
  if (postgres === undefined && kind === undefined) return undefined;
  const table = postgres ?? whole;
  const all = await module.tables(model);
  // a data product's view may have the bare name of a dataset's table
  if (all.some((t) => t.accessPoint && `.${table}`.toLowerCase().endsWith(`.${t.of.replaceAll('::', '__')}.${t.name}`.toLowerCase()))) return undefined;
  const lands = all.filter((t) => !t.accessPoint && t.on.includes(runtime));
  if (lands.length === 0) return undefined;
  const said = kind === 'Schema' ? `There is no schema ${whole} yet: deploy ${runtime} first.`
    : nothingLanded(table.slice(table.lastIndexOf('.') + 1), runtime, lands);
  return said === undefined ? undefined : new Error(kind === undefined ? said : `${said} Or you may not read it. Snowflake says: ${words}`, { cause: e });
}
