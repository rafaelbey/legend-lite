// THE DOOR TO THE TAB'S LIVE DUCKDB (docs/DUCKDB_LIVE_2026_10_25.md L1; main's app rule, 2026-11-17: an app reaches the
// run side through its doors alone, //tools/deps:app_runs_test). The planner asked first, outside any run -- a reader's
// snapshot statements (its transaction) and each table's plans from its ingest's declaration -- then the live engine
// opened over the tab's connections and each table made empty by its make plan, every statement in a run
// (duckdb-live.ts). An app names the engine's type as this door hands it (`Awaited<ReturnType<typeof
// openLiveDuckDb>>['live']`), as main's apps name the tab DuckDB's.

import type { DuckDbEngine } from '../duckdb.ts';
import { LiveDuckDb } from '../duckdb-live.ts';
import type { HostOperationsSource, IngestPlansSource, ProjectDataSource } from '../planner-sources.ts';
import type { IngestPlansRequest, LandedTable } from '../requests.ts';
import { inRun } from '../run-frame.ts';

/** The database a live table's plans are asked for: the tab's DuckDB (the planner's name for it). */
const DATABASE = 'DuckDB';

export interface LiveDuckDbDoorOptions {
  /** A connection of the tab's DuckDB, set up (duckdb-tab.ts DuckDbInTab.connect): the writer's and each reader's. */
  readonly connect: () => DuckDbEngine | Promise<DuckDbEngine>;
  readonly planner: HostOperationsSource & IngestPlansSource;
  /** The tables the live engine writes, and what their plans are asked for with: the model that declares them, the
   *  deployment that says what each keeps, and the name a batch is held under while it lands. */
  readonly tables: readonly LandedTable[];
  readonly landing: Omit<IngestPlansRequest, 'databaseType' | 'tables'>;
  /** The tables kept apart, in a database of the project's own inside the tab's (project-data.ts): two projects that both
   *  land a BOOK never write each other's. Its model, the planner that names it, and a connection it is made on. */
  readonly apart?: { readonly model: string; readonly planner: ProjectDataSource; readonly on: Pick<DuckDbEngine, 'run'> };
  /** False: no timer, the caller emits. */
  readonly timer?: boolean;
}

/** The live engine with its tables made, and how long each part took (ms): the planner's answers, the tables made. */
export async function openLiveDuckDb(o: LiveDuckDbDoorOptions): Promise<{
  readonly live: LiveDuckDb;
  readonly askedMs: number;
  readonly madeMs: number;
}> {
  const t0 = performance.now();
  const [[begin, commit], plans, own] = await Promise.all([
    o.planner.hostOperations(DATABASE, [{ op: 'transaction', step: 'begin' }, { op: 'transaction', step: 'commit' }]),
    o.planner.ingestPlans({ ...o.landing, databaseType: DATABASE, tables: o.tables }),
    o.apart?.planner.projectData(o.apart.model, DATABASE),
  ]);
  const t1 = performance.now();
  if (own !== undefined) {
    await inRun("a live project's own database", async () => {
      for (const statement of own.open) await o.apart!.on.run(statement, 0);
    });
  }
  const live = await LiveDuckDb.open({ connect: o.connect, transaction: { begin: begin ?? [], commit: commit ?? [] },
    ...(own === undefined ? {} : { setup: own.use }), timer: o.timer ?? true });
  if (live.databaseType !== DATABASE) throw new Error(`the live engine runs on ${live.databaseType}, its plans were asked for ${DATABASE}`);
  await live.declare(o.tables.map((t, i) => ({ name: t.table, held: o.landing.held, plans: plans[i]! })));
  return { live, askedMs: t1 - t0, madeMs: performance.now() - t1 };
}
