// THE DOOR TO A DEPLOYMENT'S COMMANDS THROUGH LITE'S SERVER (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, "The
// server call"): a load's files sent first, each by its SHA-256, then the command, which the server plans and runs in the
// database as the person who asks, and what follows it. The page asks its own planner before it sends anything: so what the
// planner refuses costs no upload, and each command that follows is known, to be asked for again.

import { LiteRefusal } from '../lite-error.ts';
import type { PlanText } from '../planned-sql.ts';
import type { DeploymentSource, QuerySource } from '../planner-sources.ts';
import { raiseTold } from '../raise-told.ts';
import { accountIn } from '../snowflake.ts';
import type { SnowflakePerson } from '../snowflake-person.ts';
import type { Followed, RunAnswer } from './command-run.ts';
import { heldFile, saidFile, type PageCommand } from './deployment.ts';
import type { LiteServer, ServerRun } from './lite-server.ts';
import { answerLost, outcomeUnknown, type CommandRows, type LiteRuns } from './runs.ts';

/** Lite's server as what runs lite's queries and commands; `planner`, the page's own. */
export const runsOnServer = (server: LiteServer, planner: DeploymentSource): LiteRuns => ({
  queryRun: (...asked) => server.queryRun(...asked),
  deploymentRun: (...asked) => commanded((_, run) => run(server), planner, ...asked),
});

/** What `run` asks of lite's server for `plan`, as whoever `plan`'s database is opened as. */
type Asks = <T>(plan: PlanText, run: (server: LiteServer) => Promise<T>) => Promise<T>;

/** Lite's server as what runs lite's queries and commands on Snowflake, as `person`, whose token each request carries. One that
 *  Snowflake refuses is asked for again, twice at most, and no more where the same one is given: nothing ran by then. */
export function snowflakeOnServer(server: LiteServer, planner: QuerySource & DeploymentSource, person: SnowflakePerson): LiteRuns {
  const asPerson: Asks = async (plan, run) => {
    const account = accountIn(plan);
    // a value that the plan holds itself is asked of no database
    if (account === undefined) return run(server);
    let refused: { readonly token: string; readonly why: string } | undefined;
    for (let again = 0; ; again++) {
      const token = await person.signIn({ account, ...(refused && { refused }) });
      if (token.token === refused?.token) throw new Error(refused.why);
      try {
        return await run(server.withSnowflake(token));
      } catch (e) {
        if (!(e instanceof LiteRefusal) || e.kind !== 'signIn' || again === 2) throw e;
        // Snowflake's own words, without the server's before them and the number of the request after
        refused = { token: token.token, why: e.message.replace(/^.*? does not take the token: /s, '').replace(/ \[[0-9a-f-]{36}\]$/, '') };
      }
    }
  };
  return {
    queryRun: async (model, query, runtime, ...more) =>
      asPerson(await planner.queryPlan(model, query, runtime), (its) => its.queryRun(model, query, runtime, ...more)),
    deploymentRun: (...asked) => commanded(asPerson, planner, ...asked),
  };
}

async function commanded(asks: Asks, planner: DeploymentSource, model: string, deployment: string, command: PageCommand,
  signal?: AbortSignal): Promise<RunAnswer<CommandRows>> {
  const files = 'load' in command ? await Promise.all(command.load.files.map(heldFile)) : [];
  const asked = 'load' in command
    ? { load: { ...command.load, files: files.map(saidFile) } } : command;
  const { plan, next } = await planner.deploymentPlan(model, deployment, asked);
  const follows = new Map('commands' in next ? next.commands.map((c) => [c.name, c.command]) : []);
  const ran = await asks(plan, async (server) => {
    for (const { digest, bytes } of files) await server.deploymentFile(digest, bytes, signal);
    // stopped before it is sent, nothing ran; from here on a stop leaves its end unknown
    signal?.throwIfAborted();
    return server.deploymentRun(model, deployment, asked, signal).catch((e: unknown): never => {
      // a refusal is of a command that did not land. A server that failed says nothing of it: its database may have been lost
      // as the command landed, or something between the page and the server gave up while it ran. One that is busy ran nothing
      if (e instanceof LiteRefusal && ((e.status ?? 0) < 500 || e.kind === 'busy')) throw e.raise === undefined ? e : raiseTold(e.raise, e.message);
      throw answerLost(e instanceof Error ? e.message : String(e), e);
    });
  });
  return { ...table(ran.rows), next: ran.next.map((n): Followed<CommandRows> => {
    const failed = n.failed ?? '';
    if (n.name === undefined) return { failed };
    const its = follows.get(n.name);
    if (its === undefined) throw outcomeUnknown(`The command landed. What followed it is not known: lite's server went on to ${n.name}, which this page's planner does not, so the page and the server are of two versions.`);
    return n.rows !== undefined ? { name: n.name, command: its, answer: table(n.rows) }
      : { name: n.name, command: its, failed, cause: n.raise === undefined ? new Error(failed) : raiseTold(n.raise, failed) };
  }) };
}

const table = (rows: ServerRun['rows']): CommandRows => {
  const names = Object.keys(rows[0] ?? {});
  return { columns: names.map((name) => ({ name })), rows: rows.map((r) => names.map((n) => r[n])) };
};
