// A GRID'S ROWS THROUGH WHAT RUNS LITE'S QUERIES WHERE THEY ARE (docs/designs/2026-12-26-query-from-anywhere.md): each query
// sent as Pure with its model to one of the page's `LiteRuns`, such as lite's server, which plans and runs it in the
// database as the person who asks; typed rows answered. The page's own planner types a grid's columns, refuses what no grid
// runs before anything is sent, and shows the SQL: the compiler is the same one.

import type { LiteRuns } from '../../engine-client/src/doors/runs.ts';
import { typedByPlan } from '../../engine-client/src/query-engine.ts';
import type { Receipt } from '../../engine-client/src/receipt.ts';
import type { Plan } from '../../engine-client/src/relation-type.ts';
import type { ResultTable, Scalar } from '../../engine-client/src/result.ts';
import type { Lambda } from '../../pure-protocol/src/index.ts';
import type { GridRows } from './app/services.ts';
import type { LitePlanner } from './lite-planner.ts';
import { neverLanded } from './never-landed.ts';
import type { ModelOptions } from './planner.ts';
import { callsLibrary, loadLibrary, withLibrary } from './pure-library.ts';
import { PlanAndRun, QueryFailure } from './runner.ts';

export class RoadGrids {
  readonly #module: LitePlanner;
  readonly #where: string;
  /** Queries and commands, run there as they are. */
  readonly runs: LiteRuns;
  /** The planners of the models read here, by how each is read and its text: a page's grids over one share it. */
  readonly #planners = new Map<string, Map<string, LitePlanner>>();

  /** `runs`, what runs them; `where`, which place that is, as a grid's receipt says it after its database. */
  constructor(module: LitePlanner, runs: LiteRuns, where: string) {
    this.#module = module;
    this.runs = runs;
    this.#where = where;
  }

  /** The rows of a grid over `model` on `runtime`, whose database is a `database`. */
  rows(database: string, model: string, runtime: string, how: ModelOptions = {}): Extract<GridRows, { readonly runner: object }> {
    const planner = this.#planner(model, runtime, how);
    const receipt: Receipt = { plane: 'engine', where: `${database}, ${this.#where}` };
    const planAndRun = async (query: Lambda, epoch: number, signal?: AbortSignal): Promise<{ plan: Plan; rows: ResultTable }> => {
      let plan: Plan | undefined;
      try {
        plan = await planner.plan(query, signal);
        const text = callsLibrary(query) ? withLibrary(model, await loadLibrary()) : model;
        const started = performance.now();
        const answer = await this.runs.queryRun(text, planner.sent(query), runtime, {}, signal);
        return { plan, rows: typedByPlan({
          columns: answer.columns.map((c, i) => ({ name: c.name, values: answer.rows.map((r) => r[i] as Scalar) })),
          rowCount: answer.rows.length, epoch, elapsedMs: performance.now() - started, receipt,
          // each cell is what its column says already
        }, { ...plan, columns: plan.columns.map(({ name, type }) => ({ name, type })) }) };
      } catch (e) {
        if (signal?.aborted) throw e;
        throw new QueryFailure(await neverLanded(e, this.#module, model, runtime) ?? e, query, plan?.sql);
      }
    };
    return {
      capped: true,
      runner: new PlanAndRun({
        name: 'plan+run',
        planner,
        planAndRun,
        stream: async (query, epoch, onChunk, signal) => { onChunk((await planAndRun(query, epoch, signal)).rows); },
      }),
    };
  }

  #planner(model: string, runtime: string, how: ModelOptions): LitePlanner {
    const { overLibrary } = how;
    const key = JSON.stringify([runtime, how.mapping, how.enumerations, overLibrary !== undefined]);
    let of = this.#planners.get(key);
    if (of === undefined) this.#planners.set(key, of = new Map());
    let planner = of.get(model);
    if (planner === undefined) {
      of.set(model, planner = this.#module.withModel(overLibrary ? withLibrary(model, overLibrary.library) : model, runtime, how));
    }
    return planner;
  }
}
