// THE DOOR TO A DEPLOYMENT'S COMMANDS ON LITE'S WAREHOUSE, FROM A PAGE
// (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md): a load, a refresh or a deploy asked of the planner outside any
// run, then its plan run in a session of its own on a catalog of the warehouse, by the person who is signed in; then each
// command that follows it, the same way. A load's files are sent for its session alone. The plan holds all the SQL; the
// warehouse says who may.

import { queryRunOn } from '../legend/browser-engine.ts';
import { runPlanRows, type PlanRows, type PlanSession } from '../plan-runner.ts';
import type { PlanText } from '../planned-sql.ts';
import type { FileLinesCheck } from '../planner-sources.ts';
import { inRun } from '../run-frame.ts';
import { clashed, Unreachable } from '../warehouse.ts';
import type { LiveWarehouse } from '../warehouse-session.ts';
import { filesOf, pageCommandRun, type HeldFile, type PagePlanner } from './deployment.ts';
import { answerLost, type LiteRuns } from './runs.ts';

/** A catalog of the warehouse, as the person signed in to it (doors/warehouse.ts opens one). */
export type PageWarehouse = Pick<LiveWarehouse, 'databaseType' | 'inSession' | 'run' | 'alone'>;

/** A catalog of the warehouse as what runs lite's queries and commands, planned by `planner`. */
export const runsOnWarehouse = (on: PageWarehouse, planner: PagePlanner): LiteRuns => ({
  queryRun: (...asked) => queryRunOn(on, on.databaseType, planner, ...asked),
  deploymentRun: (model, deployment, command, signal) =>
    pageCommandRun(planner, model, deployment, command, (plan, files) => runOnWarehouse(on, planner, plan, files), signal),
});

/** A command's `plan` run on a catalog of the warehouse, each file it loads found among `files` by its SHA-256, its lines
 *  checked by `check`. */
export async function runOnWarehouse(on: PageWarehouse, check: FileLinesCheck, plan: PlanText, files: readonly HeldFile[]): Promise<PlanRows> {
  return inRun("a deployment's command", () => on.inSession(async (held) => {
    const kept = new Map<string, string>();
    for (const { digest, bytes } of files) kept.set(digest, await held.keep(digest, bytes));
    // the last statement's failure, where its answer was lost
    let lost: Unreachable | undefined;
    const session: PlanSession = {
      databaseType: on.databaseType,
      run: async (sql, params, sites) => {
        lost = undefined;
        try {
          return await held.rows(sql, params, sites);
        } catch (e) {
          if (e instanceof Unreachable) lost = e;
          throw e;
        }
      },
    };
    try {
      const answered = await unclashed(() => runPlanRows(plan, session, { files: filesOf(files, kept, check, on.databaseType) }));
      if (answered === undefined) throw new Error("a deployment's command answers rows, and this plan answered none");
      return answered;
    } catch (e) {
      // after a statement between its BEGIN and its COMMIT a run sends one more, to take back what it did
      if (lost === undefined || e !== lost) throw e;
      throw answerLost(lost.message, e);
    }
  }));
}

/** How long a command is run again for, that others' clash with: DuckDB has nobody wait, and refuses the later of two. */
const CLASHING_MS = 30_000;

/** `run`, taken back whole where another's transaction changed the same thing first, and run again. */
async function unclashed<T>(run: () => Promise<T>): Promise<T> {
  const until = performance.now() + CLASHING_MS;
  for (let wait = 10; ; wait = Math.min(wait * 2, 1000)) {
    try {
      return await run();
    } catch (e) {
      if (!clashed(e) || performance.now() > until) throw e;
    }
    // part of the pause is this run's own, so that two that clashed do not meet again
    await new Promise((done) => { setTimeout(done, wait * (1 + Math.random())); });
  }
}
