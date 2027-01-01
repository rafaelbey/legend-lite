// THE DOOR TO THE HISTORIES A PAGE'S OWN DUCKDB KEEPS: each DuckDB database a deployment's connection names for its history
// is a database of its own inside the page's, made by the planner's host operations and kept for the page's life. As on a
// server, two deployments of one database share it and an edited model finds the rows loaded before; no other history,
// nor a project's Data rows, is in it. A deployment's commands (doors/deployment.ts) and queries run on its connection.

import type { FileSink } from '../model-data.ts';
import { nothingLanded } from '../nothing-landed.ts';
import type { HostOperationsSource, TablesSource } from '../planner-sources.ts';
import { ProjectDatabases, type ProjectHost } from '../project-data.ts';
import { QueryError, type QueryEngine } from '../query-engine.ts';
import type { PlanRaise } from '../raised.ts';
import { inRun } from '../run-frame.ts';
import { sha256Hex } from '../sha256.ts';
import { IN_THIS_TAB, runsInTab, type PageDuckDb, type PagePlanner } from './deployment.ts';
import type { LiteRuns } from './runs.ts';

/** The page's DuckDB as its histories need it: its connections, and where a file's bytes go in. */
export interface HistoryHost extends ProjectHost {
  readonly engine: QueryEngine;
  readonly data: Pick<FileSink, 'registerFileBuffer' | 'dropFile'>;
}

/** What a history asks of the planner. */
export type HistoryPlanner = HostOperationsSource & PagePlanner;

/** A deployment's history in this page. */
export interface History extends LiteRuns {
  /** What reads it: a query of a table that no deploy has made says so by the table's own name. */
  readonly queries: QueryEngine;
}

export class HistoryDoor {
  readonly #host: HistoryHost;
  readonly #planner: HistoryPlanner;
  readonly #tables: TablesSource;
  readonly #databases: ProjectDatabases;
  /** By deployment, then by its model's text. */
  readonly #histories = new Map<string, Map<string, Promise<History>>>();

  constructor(host: HistoryHost, planner: HistoryPlanner, tables: TablesSource) {
    this.#host = host;
    this.#planner = planner;
    this.#tables = tables;
    this.#databases = new ProjectDatabases(host);
  }

  /** The history `deployment` of `model` is read from here, its database made when it is first asked for. */
  of(model: string, deployment: string): Promise<History> {
    let models = this.#histories.get(deployment);
    if (models === undefined) this.#histories.set(deployment, models = new Map());
    let history = models.get(model);
    if (history === undefined) {
      history = this.#opened(model, deployment);
      models.set(model, history);
      history.catch(() => models.delete(model));
    }
    return history;
  }

  /** What runs on `deployment`, where `model` has it keep a history a page reads; its database made at the first run. */
  async runs(model: string, deployment: string): Promise<LiteRuns | undefined> {
    const { histories } = await this.#tables.landed(model);
    return histories[deployment] === undefined ? undefined : {
      queryRun: async (...asked) => (await this.of(model, deployment)).queryRun(...asked),
      deploymentRun: async (...asked) => (await this.of(model, deployment)).deploymentRun(...asked),
    };
  }

  async #opened(model: string, deployment: string): Promise<History> {
    const { databaseType, data } = this.#host;
    // asked before any run: a run of its queries asks the planner nothing
    const { tables, histories } = await this.#tables.landed(model);
    const database = histories[deployment];
    if (database === undefined) throw new Error(`the deployment ${deployment} keeps no history a page reads`);
    const name = `__history_${sha256Hex(database).slice(0, 16)}`;
    const [open, use, close] = await this.#planner.hostOperations(databaseType,
      (['open', 'use', 'close'] as const).map((step) => ({ op: 'ownDatabase', step, name })));
    if (open === undefined || use === undefined || close === undefined) throw new Error("a history's database lacks an operation");
    const lands = tables.filter((t) => !t.accessPoint && t.on.includes(deployment));
    const { held } = await inRun("a deployment's history", () =>
      this.#databases.engineFor(name, { name, open, use, close }, this.#host.engine, undefined, { own: true }));
    const engine = held!;
    const tab: PageDuckDb = { engine: { databaseType, exclusive: (work) => engine.exclusive(work) }, data };
    const queries = named(engine, deployment, lands);
    return { queries, ...runsInTab(tab, queries, this.#planner) };
  }
}

/** `engine`, where DuckDB's refusal of a table it lacks, one `deployment` lands (`lands`), says that a deploy makes it; that of
 *  a data product, which its plan has worded by the product's name, stays so. Both say how long a deploy here lasts. */
function named(engine: QueryEngine, deployment: string, lands: readonly { readonly of: string; readonly name: string }[]): QueryEngine {
  const said = <T>(asked: Promise<T>): Promise<T> => asked.catch((e: unknown) => {
    if (e instanceof QueryError && (e as Partial<PlanRaise>).kind?.startsWith('PRODUCT_')) throw new QueryError(`${e.message.trim()} ${IN_THIS_TAB}`, e.sql, { cause: e });
    const table = e instanceof QueryError ? /Table with name (.+?) does not exist/.exec(e.message)?.[1] : undefined;
    const missing = table === undefined ? undefined : nothingLanded(table, deployment, lands);
    if (missing === undefined) throw e;
    throw new QueryError(`${missing} ${IN_THIS_TAB}`, (e as QueryError).sql, { cause: e });
  });
  return {
    name: engine.name,
    execute: (...args) => said(engine.execute(...args)),
    stream: (...args) => said(engine.stream(...args)),
    run: (...args) => said(engine.run(...args)),
    close: () => engine.close(),
  };
}
