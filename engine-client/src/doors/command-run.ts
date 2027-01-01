// A COMMAND ON A DEPLOYMENT RUN TO ITS END BY A PAGE (docs/designs/2026-12-24-materialized-views-and-availability.md, step
// 3): the command, then each one that follows it, whichever database its door runs them on, as every other runner goes on
// (Java's server.CommandRun, Python's legend_lite/deployment.py).

import type { PlanRows } from '../plan-runner.ts';
import type { PlanText } from '../planned-sql.ts';
import type { DeploymentSource } from '../planner-sources.ts';
import type { DeploymentCommand } from '../requests.ts';

/** A command that followed another: its name and itself, with what it answered or why it failed (`cause`, what was thrown);
 *  where the run could go on to none, why, and no name. */
export type Followed<A> =
  | { readonly name: string; readonly command: DeploymentCommand; readonly answer: A }
  | { readonly name: string; readonly command: DeploymentCommand; readonly failed: string; readonly cause: unknown }
  | { readonly name?: undefined; readonly failed: string };

/** What a run answers: its command's own answer, then what it went on to. */
export type RunAnswer<A> = A & {
  /** Each command that followed, in its turn. The run ended as failed where one `failed`: what landed stays landed. */
  readonly next: readonly Followed<A>[];
};

const kindOf = (e: unknown): string | undefined => (e as { readonly kind?: string } | undefined)?.kind;

/** `command` on `deployment` of `model`, planned by `planner` and run by `run`; then what follows it, each command the same
 *  way. One of these that fails undoes nothing: what reads its views is passed by, and the rest run. A load refused for what its
 *  files hold is run again, read by its rows, and the refusal then says which row it is of. */
export async function commandRun<A extends PlanRows>(planner: DeploymentSource, model: string, deployment: string, command: DeploymentCommand,
  run: (plan: PlanText, command: DeploymentCommand) => Promise<A>): Promise<RunAnswer<A>> {
  const { plan, next } = await planner.deploymentPlan(model, deployment, command);
  const landed = await run(plan, command).catch(async (refused: unknown) => {
    const { byRow } = next;
    const kind = kindOf(refused);
    // what the database says of a file in its own words may be of a row too (plan-runner.ts deliver)
    const ofARow = kind === undefined ? String((refused as Error | undefined)?.message).startsWith("the file '") : byRow?.includes(kind);
    if (byRow === undefined || !('load' in command) || ofARow !== true) throw refused;
    const again: DeploymentCommand = { load: { ...command.load, byRow: true } };
    return run((await planner.deploymentPlan(model, deployment, again)).plan, again).catch((told: unknown) => {
      throw byRow.includes(kindOf(told) ?? '') ? told : refused;
    });
  });
  if ('refused' in next) return { ...landed, next: [{ failed: next.refused }] };
  const went: Followed<A>[] = [];
  const behind = new Set<string>();
  for (const { name, command: follows, after } of next.commands) {
    const reads = after.filter((a) => behind.has(a));
    try {
      if (reads.length > 0) throw new Error(`it reads the views of ${reads.join(' and ')}, not refreshed`);
      went.push({ name, command: follows, answer: await run((await planner.deploymentPlan(model, deployment, follows)).plan, follows) });
    } catch (e) {
      behind.add(name);
      went.push({ name, command: follows, failed: e instanceof Error ? e.message : String(e), cause: e });
    }
  }
  return { ...landed, next: went };
}
