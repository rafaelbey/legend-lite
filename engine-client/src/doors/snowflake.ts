// THE DOOR TO SNOWFLAKE, FROM A PAGE (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md and
// 2026-12-26-query-from-anywhere.md): a query, or a deployment's command (a refresh, a deploy, or a load of files that
// Snowflake reads where they are), asked of the planner outside any run, then its whole plan sent to Snowflake's SQL API by
// the person who is signed in (snowflake.ts); then each command that follows a command, the same way. The plan holds all the
// SQL; Snowflake's own grants say who may. Snowflake takes no file from a page: one that a person chose on their computer is
// sent to a store Snowflake reads, by a link the page is handed, or as the text of a statement by which Snowflake writes it
// into the person's own storage there; and it is loaded from there.

import type { Lambda } from '../../../pure-protocol/src/index.ts';
import { stated, type LiteAnswer } from '../legend/browser-engine.ts';
import { askedRows, readUnlike, runPlanRows, wholePlan, type FileAsText, type OneRequest, type PlanRows, type PlanSession } from '../plan-runner.ts';
import type { PlannedSql } from '../planned-sql.ts';
import type { QuerySource } from '../planner-sources.ts';
import type { DeploymentCommand, ParameterValue } from '../requests.ts';
import type { Scalar } from '../result.ts';
import { inRun } from '../run-frame.ts';
import { ownId, snowflakeRows, type SnowflakeAsk } from '../snowflake.ts';
import type { SnowflakePerson, SnowflakeToken } from '../snowflake-person.ts';
import { exactCells } from '../exact-cells.ts';
import { commandRun, type RunAnswer } from './command-run.ts';
import { heldFile, saidFile, type HeldFile, type PageFile, type PagePlanner } from './deployment.ts';
import { outcomeUnknown, type LiteRuns } from './runs.ts';

export type { SignInAsked, SnowflakePerson, SnowflakeToken } from '../snowflake-person.ts';

/** Where one file is sent: a link that takes it, the headers the link was signed with, and the address that Snowflake reads
 *  the file at then. The address is another each time, for the same file too: a load takes away what is there as it ends, and
 *  would take another load's. Whoever has a link can send by it, so nothing here says it to anybody. */
export interface FileLink {
  readonly link: string;
  readonly headers: Readonly<Record<string, string>>;
  readonly address: string;
}

/** A person's Snowflake, and what gives a link for a file, by its name, its size and its SHA-256: every file goes by one then.
 *  Where the page has none to give, a CSV or a JSON file goes as a text, of 128 MB at most, and a Parquet one is refused. */
export interface PageSnowflake extends SnowflakePerson {
  readonly link?: (file: { readonly name: string; readonly size: number; readonly digest: string }) => Promise<FileLink>;
}

const UNASKED: PlanSession = { databaseType: 'Snowflake', run: () => Promise.reject(new Error('a value that a plan holds asks nothing')) };

type Load = Extract<DeploymentCommand, { readonly load: unknown }>['load'];

/** A command as a page gives it for Snowflake: a load's file by the address it has, or by its bytes, which are sent first. */
export type SnowflakeCommand =
  | { readonly load: Omit<Load, 'files'> & { readonly files: readonly (PageFile | Load['files'][number])[] } }
  | DeploymentCommand;

/** The Snowflake account that a model names, as the person signed in there: what runs lite's queries and commands, planned by
 *  `planner`. */
export const runsOnSnowflake = (on: PageSnowflake, planner: QuerySource & PagePlanner): SnowflakeRuns => ({
  queryRun: (...asked) => queried(on, planner, ...asked),
  deploymentRun: (...asked) => commanded(on, planner, ...asked),
});

export interface SnowflakeRuns extends LiteRuns {
  /** A pivot whose columns only the data names is two requests, its keys' and then its body's. A parameter declared a Number is
   *  refused, since its value's own type cannot be told there: declare it an Integer, a Decimal or a Float. Stopped by
   *  `signal`, it is stopped on Snowflake. */
  queryRun: LiteRuns['queryRun'];
  /** Each command that follows is a request of its own. A file given by its bytes is there for its load alone, which takes it
   *  away as it ends. Stopped by `signal`, the one that runs has Snowflake stop it, and is answered as ever where it had
   *  ended by then. */
  deploymentRun(model: string, deployment: string, command: SnowflakeCommand, signal?: AbortSignal): Promise<RunAnswer<PlanRows>>;
}

async function queried(on: SnowflakePerson, planner: QuerySource, model: string, query: Lambda, runtime: string,
  parameters: Readonly<Record<string, ParameterValue>> = {}, signal?: AbortSignal): Promise<LiteAnswer> {
  const planned = await planner.queryPlan(model, query, runtime);
  const { shape, sql } = stated(planned);
  // a value that the plan holds itself is asked of no database
  const { columns, rows } = sql === '' ? (await runPlanRows(planned, UNASKED, { parameters }))! : await inRun('a query', () =>
    askedRows(planned, 'Snowflake', parameters, (request) =>
      whole(on, request, (why, cause) => new Error(`how the query ended is not known (${why})`, { cause }), signal)));
  return { shape, columns: columns.map((c) => ({ name: c.name, type: c.type })), rows: exactCells(columns, rows) };
}

async function commanded(on: PageSnowflake, planner: PagePlanner, model: string, deployment: string, command: SnowflakeCommand,
  signal?: AbortSignal): Promise<RunAnswer<PlanRows>> {
  const files = 'load' in command ? await Promise.all(command.load.files.map((f) => ('bytes' in f ? chosen(on, f) : f))) : [];
  const mine = files.filter((f) => 'bytes' in f);
  const asked = 'load' in command ? { load: { ...command.load, files: files.map((f) => ('bytes' in f ? f.said : f)) } } : command;
  return commandRun(planner, model, deployment, asked, async (planned) => {
    const plan = wholePlan(planned, 'Snowflake');
    const linked = plan.files.flatMap(({ address, format }) => mine.flatMap((f) => (f.to?.address === address ? [{ ...f, to: f.to, format }] : [])));
    // two files of the same bytes are one here, whichever dataset each is for
    const texts = plan.texts.map((as) => ({ ...mine.find((f) => f.digest === as.ref.digest)!, as, format: as.ref.format }));
    for (const f of [...linked, ...texts]) if (f.format._type === 'parquet' || readUnlike(f.format) !== undefined) await planner.fileLines('Snowflake', f, f.bytes);
    const read = texts.map((f) => ({ ...f, text: textOf(f) }));
    await sideBySide(linked, (each) => send(on, each, signal));
    return inRun("a deployment's command", async () => {
      let token: SnowflakeToken | undefined;
      // files sent side by side ask the person once
      let asking: Promise<SnowflakeToken> | undefined;
      const by: SnowflakePerson = { ...(on.fetch && { fetch: on.fetch }), signIn: async (of) =>
        (token = await (asking ??= on.signIn(of).finally(() => { asking = undefined; }))) };
      const sent: PlannedSql[] = [];
      try {
        await sideBySide(read, async ({ name, size, as, text }) => {
          sent.push(as.away);
          await write(by, { name, size, as, text }, plan.connection, signal);
        });
        // where what it read of another team moved nothing landed, and it may pass at once
        const run = (left: number): Promise<Scalar[][]> => whole(by, plan, (why, cause) =>
          outcomeUnknown(`How the command ended is not known (${why}): it may still be running, or have landed. The same command again lands nothing twice.`, cause), signal)
          .catch((e) => {
            if (left && e.kind === 'PRODUCT_MOVED') return run(left - 1);
            throw e;
          });
        const rows = await run(5);
        return { columns: plan.columns, rows };
      } catch (e) {
        // a load that may be running reads them; and nobody is asked to sign in for this
        const { kind } = e as { readonly kind?: unknown };
        if (token !== undefined && kind !== 'OUTCOME_UNKNOWN') for (const away of sent) await takenAway({ ...by, signIn: async () => token! }, plan.connection, away);
        throw e;
      }
    });
  });
}

const AT_ONCE = 8;

/** `each` of `files`, some at a time. Once one fails no more begin, and the first of them that failed is told when none runs. */
async function sideBySide<T>(files: readonly T[], each: (file: T) => Promise<void>): Promise<void> {
  const failed = new Map<number, unknown>();
  let next = 0;
  await Promise.all(Array.from({ length: Math.min(AT_ONCE, files.length) }, async () => {
    while (next < files.length && failed.size === 0) {
      const at = next++;
      await each(files[at]!).catch((e: unknown) => failed.set(at, e));
    }
  }));
  if (failed.size > 0) throw failed.get(Math.min(...failed.keys()));
}

/** A request's answer, whole. */
async function whole(on: SnowflakePerson, request: OneRequest, lost: (why: string, cause?: unknown) => Error, signal: AbortSignal | undefined): Promise<Scalar[][]> {
  const rows: Scalar[][] = [];
  for await (const part of snowflakeRows(on, request, lost, signal)) for (const row of part) rows.push(row);
  return rows;
}

/** A file a person chose, on its way to its load: how its load is `said` it, and the link it goes by where the page is given
 *  one. */
type Chosen = HeldFile & { readonly said: Load['files'][number]; readonly to?: FileLink };

async function chosen(on: PageSnowflake, given: PageFile): Promise<Chosen> {
  const file = await heldFile(given);
  const { dataset, name, size, digest } = file;
  // one of no bytes is not read, and Snowflake could write none of a text
  if (size === 0) return { ...file, said: saidFile(file) };
  if (on.link === undefined) return { ...file, said: { ...saidFile(file), folder: ownId() } };
  const to = await on.link({ name, size, digest });
  return { ...file, to, said: { dataset, address: to.address, digest, sent: true, ...(file.firstLine !== undefined && { firstLine: file.firstLine }) } };
}

const notLoaded = (name: string, why: string, cause?: unknown): Error => new Error(`the file '${name}' was not loaded: ${why}`, { cause });

const UTF_8 = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true });

/** A file's text, every byte of it. */
function textOf({ name, bytes }: HeldFile): string {
  try {
    return UTF_8.decode(bytes);
  } catch (e) {
    throw notLoaded(name, 'it is not written in UTF-8, as a file is that this page sends to Snowflake. Save it so, or load it by the address Snowflake reads it at, from the command line or Python', e);
  }
}

/** A file's `text` written there by its statement, and Snowflake held to its size. */
async function write(on: SnowflakePerson, { name, size, as, text }: { readonly name: string; readonly size: number; readonly as: FileAsText; readonly text: string },
  connection: OneRequest['connection'], signal: AbortSignal | undefined): Promise<void> {
  const ask: SnowflakeAsk = { connection, statements: [{ sql: as.statement, sites: [] }], values: [text], once: true };
  try {
    for await (const [row] of snowflakeRows(on, ask, (why, cause) => new Error(why, { cause }), signal)) {
      if (row?.[2] !== size) throw new Error(`Snowflake wrote ${String(row?.[2])} of its ${size} bytes`);
    }
  } catch (e) {
    signal?.throwIfAborted();
    throw notLoaded(name, e instanceof Error ? e.message : String(e), e);
  }
}

/** What a sending may have left there gone, by its statement; where it cannot be now, a later load takes it. */
async function takenAway(on: SnowflakePerson, connection: OneRequest['connection'], away: PlannedSql): Promise<void> {
  try {
    for await (const _ of snowflakeRows(on, { connection, statements: [{ sql: away, sites: [] }] }, (why) => new Error(why)));
  } catch {
    // a day old, it goes as the person's next file is loaded
  }
}

/** `file` sent as it is, and its store held to it: nobody reads it again before Snowflake does, so the store's own answer has
 *  to say that this file is what it kept. */
async function send(on: PageSnowflake, { to, ...file }: HeldFile & { readonly to: FileLink }, signal: AbortSignal | undefined): Promise<void> {
  const not = (why: string): Error => notLoaded(file.name, why);
  let answer: Response;
  let said: string;
  try {
    answer = await (on.fetch ?? globalThis.fetch)(to.link, { method: 'PUT', headers: to.headers, body: file.bytes as Uint8Array<ArrayBuffer>, redirect: 'error', ...(signal && { signal }) });
    said = await answer.text();
  } catch {
    signal?.throwIfAborted();
    // without the failure's own words, which may hold the link
    throw not('the store its link leads to could not be reached, or takes no file from this page');
  }
  if (!answer.ok) {
    // S3's code and message alone: the rest of what it says holds parts of the link
    const [code, message] = ['Code', 'Message'].map((name) => new RegExp(`<${name}>([^<]*)</${name}>`).exec(said)?.[1]);
    throw not(`its store answered ${answer.status}${code === undefined ? '' : ` ${code}`}${message === undefined ? '' : `: ${message}`}`);
  }
  const its = btoa(String.fromCharCode(...file.digest.match(/../g)!.map((byte) => Number.parseInt(byte, 16))));
  if (answer.headers.get('x-amz-checksum-sha256') !== its) throw not('its store does not answer that it kept this very file (by x-amz-checksum-sha256, which it must let a page read)');
}
