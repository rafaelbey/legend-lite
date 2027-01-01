// THE DOOR TO A DEPLOYMENT'S COMMANDS IN A PAGE (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md): a load, a
// refresh or a deploy asked of the planner outside any run, then its plan run on the page's own DuckDB, the files a load
// delivers from the page's memory; then each command that follows it, the same way. The plan holds all the SQL; this
// hands it a connection and its files.

import { queryRunOn } from '../legend/browser-engine.ts';
import type { FileSink } from '../model-data.ts';
import { runPlanRows, sha256Hex, type HostFiles, type PlanRows } from '../plan-runner.ts';
import type { PlanText } from '../planned-sql.ts';
import type { DeploymentSource, FileLinesCheck, QuerySource } from '../planner-sources.ts';
import type { QueryEngine } from '../query-engine.ts';
import type { DeploymentCommand } from '../requests.ts';
import type { HeldEngine } from '../project-data.ts';
import { inRun } from '../run-frame.ts';
import { commandRun, type RunAnswer } from './command-run.ts';
import type { LiteRuns } from './runs.ts';

type Load = Extract<DeploymentCommand, { readonly load: unknown }>['load'];
type Handed = Extract<Load['files'][number], { readonly name: string }>;

/** What a page's runs ask of the planner. */
export type PagePlanner = QuerySource & DeploymentSource & FileLinesCheck;

/** A file a load delivers, as the page holds it: one a person chose is its name and its bytes. */
export interface PageFile {
  readonly dataset: string;
  readonly name: string;
  readonly bytes: Uint8Array;
}

/** A command as a page gives it: a load's files by their bytes, whose size and SHA-256 are worked out here. */
export type PageCommand =
  | { readonly load: Omit<Load, 'files'> & { readonly files: readonly PageFile[] } }
  | Exclude<DeploymentCommand, { readonly load: unknown }>;

/** A page's own DuckDB (duckdb-tab.ts DuckDbInTab is one): its connection, and where a file's bytes go in. */
export interface PageDuckDb {
  readonly engine: Pick<HeldEngine, 'exclusive'> & { readonly databaseType: string };
  readonly data: Pick<FileSink, 'registerFileBuffer' | 'dropFile'>;
}

export const IN_THIS_TAB = "This history is in this tab's memory: it is gone when the tab is closed or reloaded.";

/** A file ready for the run that loads it: its bytes; the name, size and SHA-256 its plan names it by; and its first line, by
 *  which a CSV one is read, where it is a text's. */
export type HeldFile = Handed & { readonly bytes: Uint8Array; readonly firstLine?: string };

export async function heldFile(file: PageFile): Promise<HeldFile> {
  return { dataset: file.dataset, name: file.name, size: file.bytes.length, digest: await sha256Hex(file.bytes), bytes: file.bytes, ...firstLine(file.bytes) };
}

/** How a load says `file`: all but its bytes. */
export const saidFile = ({ bytes: _, ...said }: HeldFile): Omit<HeldFile, 'bytes'> => said;

/** How much of a file its first line is looked for in. */
const FIRST_LINE = 1 << 16;

/** Where the first line ends that leaves no quote open, of either kind; or the last one, where each leaves one; -1 where none
 *  ends. Whoever knows the file's format ends its header. */
function lineEnd(top: Uint8Array): number {
  let last = -1;
  let one = false;
  let two = false;
  for (const [i, byte] of top.entries()) {
    if (byte === 39) one = !one;
    else if (byte === 34) two = !two;
    else if (byte === 10 || byte === 13) {
      if (!one && !two) return i;
      last = i;
    }
  }
  return last;
}

function firstLine(bytes: Uint8Array): { readonly firstLine?: string } {
  const top = bytes.subarray(0, FIRST_LINE);
  const end = lineEnd(top);
  if (end < 0 && top.length === FIRST_LINE) return {};
  try {
    return { firstLine: new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(end < 0 ? top : top.subarray(0, end)) };
  } catch {
    return {}; // no text of UTF-8, as no Parquet file is
  }
}

/** `command` on `deployment` of `model`, planned by `planner` and run by `run`, which is handed the files it loads; then what
 *  follows it, each command the same way. */
export async function pageCommandRun<A extends PlanRows>(planner: DeploymentSource, model: string, deployment: string, command: PageCommand,
  run: (plan: PlanText, files: readonly HeldFile[]) => Promise<A>, signal?: AbortSignal): Promise<RunAnswer<A>> {
  const files = 'load' in command ? await Promise.all(command.load.files.map(heldFile)) : [];
  const said = files.map(saidFile);
  return commandRun(planner, model, deployment, 'load' in command ? { load: { ...command.load, files: said } } : command,
    // what follows a load is no load: it is handed no file
    async (plan, its) => {
      signal?.throwIfAborted();
      return run(plan, 'load' in its ? files : []);
    });
}

/** `files` as a run finds the ones its plan names, by their SHA-256: where its database reads each (`at`), its lines checked
 *  by `check`. */
export function filesOf(files: readonly HeldFile[], at: ReadonlyMap<string, string>, check: FileLinesCheck, databaseType: string): HostFiles {
  return {
    located: async (ref) => at.get(ref.digest) ?? anotherFile(ref, files.find((f) => f.name === ref.name)),
    lines: (ref) => check.fileLines(databaseType, ref, files.find((f) => f.digest === ref.digest)!.bytes),
  };
}

/** The page's own DuckDB as what runs lite's queries and commands, planned by `planner`; `queries`, what reads there. */
export const runsInTab = (on: PageDuckDb, queries: Pick<QueryEngine, 'run'>, planner: PagePlanner): LiteRuns => ({
  queryRun: (...asked) => queryRunOn(queries, on.engine.databaseType, planner, ...asked),
  deploymentRun: (model, deployment, command, signal) =>
    pageCommandRun(planner, model, deployment, command, (plan, files) => runInTab(on, planner, plan, files), signal),
});

/** A command's `plan` run on the page's own DuckDB, each file it loads found among `files` by its SHA-256, its lines checked
 *  by `check`. */
export async function runInTab(on: PageDuckDb, check: FileLinesCheck, plan: PlanText, files: readonly HeldFile[]): Promise<PlanRows & { readonly kept: string }> {
  return inRun("a deployment's command", async () => {
    // each under a name of this run's own: DuckDB reads a name as a pattern, and two runs may load one file at once
    const registered = new Map(files.map((f) => [f.digest, `load-${globalThis.crypto.randomUUID()}`]));
    try {
      // a copy of each: DuckDB takes the buffer it is given
      for (const [digest, at] of registered) await on.data.registerFileBuffer(at, files.find((f) => f.digest === digest)!.bytes.slice());
      const answered = await on.engine.exclusive((held) => runPlanRows(plan, {
        databaseType: on.engine.databaseType,
        run: async (sql, params, sites) => {
          if (params.length > 0) return held.rows(sql, params, sites);
          const { columns, rowCount } = await held.table(sql, sites);
          return Array.from({ length: rowCount }, (_, r) => columns.map((c) => c.values[r]));
        },
      }, { files: filesOf(files, registered, check, on.engine.databaseType) }));
      if (answered === undefined) throw new Error("a deployment's command answers rows, and this plan answered none");
      return { ...answered, kept: IN_THIS_TAB };
    } finally {
      // read or refused, no file is read again; a drop that fails hides neither
      for (const at of registered.values()) await on.data.dropFile?.(at).catch(() => undefined);
    }
  });
}

/** The refusal of a file the plan names by a SHA-256 that no file handed to its run has; `other`, one of its name. */
function anotherFile(ref: { readonly name: string; readonly digest: string; readonly size: number }, other: HeldFile | undefined): never {
  throw new Error(`the plan's data '${ref.name}' ${other === undefined ? 'is not among the files this run was given'
    : `is not the data it was planned against: ${other.size} bytes of digest ${other.digest}, where the plan names ${ref.size} bytes of digest ${ref.digest}`}`);
}
