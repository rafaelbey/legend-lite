// Lite's database in a Node test: DuckDB-WASM's blocking build (src/node-require.ts startPlainNodeDuckDb), set up as
// the tab's door sets up its own (src/doors/tab-duckdb.ts): the planner's `databaseSetup`, sent through DuckDB's one
// choke point (src/duckdb.ts) in a run of its own, on a connection of its own before the database is handed out. DuckDB
// holds it for every connection (DuckDB 2.0.1's projection_pullup off: the user, 2026-12-20, "Yes on setting", set on
// the database as it opens, never by a plan). So a test runs lite's SQL on a database set up as the tab's, never on
// DuckDB's defaults (#405's third audit, S3).

import { DuckDbEngine, type ArrowishConnection } from '../src/duckdb.ts';
import { startPlainNodeDuckDb, type NodeDuckDb } from '../src/node-require.ts';
import type { HostOperationsSource } from '../src/planner-sources.ts';
import { inRun } from '../src/run-frame.ts';

/** A test's DuckDB in Node, its extensions the pinned ones (startPlainNodeDuckDb), set up by `planner`. */
export async function startNodeDuckDb(extensions: readonly string[], planner: HostOperationsSource): Promise<NodeDuckDb> {
  const [setup] = await planner.hostOperations(DuckDbEngine.databaseType, [{ op: 'databaseSetup' }]);
  if (setup === undefined) throw new Error("the planner's answer has no database setup");
  const db = await startPlainNodeDuckDb(extensions);
  const first = new DuckDbEngine(db.connect() as ArrowishConnection);
  try {
    await inRun("a Node test's DuckDB started", async () => {
      for (const statement of setup) await first.run(statement, 0);
    });
  } finally {
    await first.close();
  }
  return db;
}
