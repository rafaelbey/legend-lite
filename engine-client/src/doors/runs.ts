// WHAT RUNS A QUERY OR A DEPLOYMENT'S COMMAND FOR A PAGE, whichever database is behind it: the two calls of lite's API that
// run (docs/records/lite-api-v1-2026-11-17.md section 5), the same in and the same out from each place that can: the page's
// own DuckDB (doors/deployment.ts), lite's server (doors/server-deployment.ts), lite's warehouse
// (doors/warehouse-deployment.ts) and a person's Snowflake (doors/snowflake.ts). A page chooses one of them by where the rows
// are, once. What differs is how a person signs in and how a file gets there, which is settled as each is made.

import type { Lambda } from '../../../pure-protocol/src/index.ts';
import type { LiteAnswer } from '../legend/browser-engine.ts';
import type { ParameterValue } from '../requests.ts';
import type { RunAnswer } from './command-run.ts';
import type { PageCommand } from './deployment.ts';

/** The rows a command answers, each its values by column. */
export interface CommandRows {
  readonly columns: readonly { readonly name: string }[];
  readonly rows: readonly (readonly unknown[])[];
}

/** What a command answers; `kept`, how long its database keeps what it wrote, where that needs saying. */
export type CommandAnswer = CommandRows & { readonly kept?: string };

export interface LiteRuns {
  /** `query/run`: `query` of `model` run on `runtime`, a deployment or a runtime. */
  queryRun(model: string, query: Lambda, runtime: string, params?: Readonly<Record<string, ParameterValue>>, signal?: AbortSignal): Promise<LiteAnswer>;
  /** `deployment/run`: `command` on `deployment`, all of it or none, then what follows it. What it throws landed nothing,
   *  unless its `kind` is `OUTCOME_UNKNOWN`. Stopped by `signal`, nothing more is started. */
  deploymentRun(model: string, deployment: string, command: PageCommand, signal?: AbortSignal): Promise<RunAnswer<CommandAnswer>>;
}

/** Why a command's outcome is not known, said whole: no refusal, and what it wrote may be there. */
export const outcomeUnknown = (message: string, cause?: unknown): Error =>
  Object.assign(new Error(message, { cause }), { kind: 'OUTCOME_UNKNOWN' });

/** That a command's answer was lost, by `why`. */
export const answerLost = (why: string, cause?: unknown): Error =>
  outcomeUnknown(`How the command ended is not known (${why}): it may have landed. The same command again lands nothing twice.`, cause);
