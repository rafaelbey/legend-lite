// LITE'S API V1 OVER A SERVER (lite's API v1 spec §2, §5 and §7, the user's go of 2026-11-17): the server binding of the
// one TypeScript client (browser-engine.ts LiteEngine; its tab binding is TabEngine) -- one POST per operation to
// `/api/lite/v1/<operation>`, the request a closed JSON object, the answer the operation's JSON, a refusal lite's one
// shape (`{kind, message, where?, raise?}`, its status by its kind) thrown as a LiteRefusal. `query/run` asks the
// answer as Arrow IPC (typed columns; spec §4: our apps ask arrow, JSON is for small answers and third parties) or as
// JSON, by the caller's ask. legend-engine's /api/pure/v1 client is the edge's, never asked here.

import { fromJson, readLambda, toJson, type Lambda } from '../../../pure-protocol/src/index.ts';
import type { PureModelContextData } from '../legend/pmcd.ts';
import type { LiteAnswer, LiteEngine } from '../legend/browser-engine.ts';
import { liteError, LiteRefusal, type LiteError } from '../lite-error.ts';
import type { QueryColumn } from '../relation-type.ts';
import type { DeploymentCommand, ParameterValue, RuleAsked, RuleQuery } from '../requests.ts';
import { parseExact } from '../exact-json.ts';
import { jsonFailedEnd } from '../answer-end.ts';
import { arrowIpcEnd, arrowIpcTyped } from '../arrow-ipc.ts';
import { toRawTable } from '../duckdb.ts';
import type { SnowflakeToken } from '../snowflake-person.ts';
import { exactCells } from '../exact-cells.ts';
import type { FileLink } from './snowflake.ts';

/** What `deployment/run` answers: the command's rows, then each command that followed: its rows, or why it failed, by the
 *  kind of its raise too where it is one; with no name, why the run could go on to none. */
export interface ServerRun {
  readonly rows: readonly Readonly<Record<string, unknown>>[];
  readonly next: readonly { readonly name?: string; readonly rows?: ServerRun['rows']; readonly failed?: string; readonly raise?: string }[];
}

/** How `query/run` answers: Arrow IPC (the apps' ask) or JSON rows. */
export type RunFormat = 'arrow' | 'json';

/**
 * Legend-lite's server, asked at `baseUrl` (its `/api`): each method one of lite's operations (the spec's rule: `a/b` is
 * `aB`). `format`: how `query/run` answers, Arrow unless JSON is asked.
 */
export class LiteServer implements LiteEngine {
  readonly name: string;
  readonly #base: string;
  readonly #fetch: typeof fetch;
  readonly #format: RunFormat;
  readonly #token: Readonly<Record<string, string>> | undefined;

  constructor(baseUrl: string, fetcher: typeof fetch = globalThis.fetch.bind(globalThis), format: RunFormat = 'arrow',
    token?: Readonly<Record<string, string>>) {
    this.#base = baseUrl.replace(/\/+$/, '');
    this.name = this.#base;
    this.#fetch = fetcher;
    this.#format = format;
    this.#token = token;
  }

  /** The same server, asked as the person whose Snowflake token this is: it opens Snowflake with it, and keeps it nowhere. It
   *  is sent to a server on this machine or over https, and to no other, nor to one that this server sends a request on to. */
  withSnowflake({ token, kind }: SnowflakeToken): LiteServer {
    const { protocol, hostname } = new URL(this.#base, globalThis.location?.href);
    if (protocol !== 'https:' && !['localhost', '127.0.0.1', '[::1]'].includes(hostname)) {
      throw new Error(`your Snowflake token is not sent to ${this.#base}: that is another machine, and the way there is not https`);
    }
    return new LiteServer(this.#base, this.#fetch, this.#format, { 'X-Snowflake-Token': token, 'X-Snowflake-Token-Type': kind });
  }

  /** One operation asked at its route (`a/b`): its answer, or its refusal thrown as lite's (a body in no refusal's shape
   *  refused by name). */
  #ask(route: string, request: unknown, signal?: AbortSignal): Promise<Response> {
    return this.#send(route, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: toJson(request) }, signal);
  }

  async #send(route: string, sent: RequestInit, signal?: AbortSignal): Promise<Response> {
    const signed = this.#token && { headers: { ...sent.headers as Record<string, string>, ...this.#token }, redirect: 'error' as const };
    const res = await this.#fetch(`${this.#base}/lite/v1/${route}`, { ...sent, ...signed, ...(signal ? { signal } : {}) }).catch((e: unknown) => {
      if (signal?.aborted) throw e;
      throw new Error(`lite's server at ${this.#base} did not answer: ${e instanceof Error ? e.message : String(e)}`, { cause: e });
    });
    if (res.ok) return res;
    const text = await res.text();
    let refusal: LiteError;
    try {
      refusal = liteError(JSON.parse(text));
    } catch (e) {
      throw new LiteRefusal({ kind: 'internal', message: `the server answered ${route} ${res.status} in no refusal's shape (${(e as Error).message})` }, res.status);
    }
    throw new LiteRefusal(refusal, res.status);
  }

  async #text(route: string, request: unknown, signal?: AbortSignal): Promise<string> {
    return (await this.#ask(route, request, signal)).text();
  }

  async modelCheck(model: string): Promise<readonly LiteError[]> {
    const { errors } = JSON.parse(await this.#text('model/check', { model })) as { readonly errors: readonly unknown[] };
    return errors.map(liteError);
  }

  async modelElements(model: string): Promise<PureModelContextData> {
    const { elements } = JSON.parse(await this.#text('model/elements', { model })) as Pick<PureModelContextData, 'elements'>;
    return { _type: 'data', elements };
  }

  async queryParse(text: string): Promise<Lambda> {
    // read by the protocol library: its numbers exact
    return readLambda((fromJson(await this.#text('query/parse', { text })) as { readonly query: unknown }).query);
  }

  async queryPrint(query: Lambda, style: 'pretty' | 'standard' = 'pretty'): Promise<string> {
    return (JSON.parse(await this.#text('query/print', { query, style })) as { readonly text: string }).text;
  }

  async queryType(model: string, query: Lambda): Promise<readonly QueryColumn[]> {
    return (JSON.parse(await this.#text('query/type', { model, query })) as { readonly columns: readonly QueryColumn[] }).columns;
  }

  async queryPlan(model: string, query: Lambda, runtime: string): Promise<string> {
    // the plan's JSON, its numbers exact (a constant's 2^63-1 stays its digits)
    return toJson((fromJson(await this.#text('query/plan', { model, query, runtime })) as { readonly plan: unknown }).plan);
  }

  async ruleQuery(model: string, asked: RuleAsked): Promise<RuleQuery> {
    const { counts, ...answer } = fromJson(await this.#text('rule/query', { model, ...asked })) as RuleQuery;
    return { ...answer, query: readLambda(answer.query), ...(counts && { counts: readLambda(counts) }) };
  }

  /** What sends `file`, one a person chose, to where Snowflake reads it (`PageSnowflake.link`), on a server started with
   *  `--uploads`. It is given to a person the server knows, whose browser says who they are to the page's own address alone. */
  async deploymentLink(file: { readonly name: string; readonly size: number; readonly digest: string }): Promise<FileLink> {
    return JSON.parse(await this.#text('deployment/link', file)) as FileLink;
  }

  /** A file sent for the load that names it by its SHA-256, its sender's alone: one run takes it, and it is gone then. */
  async deploymentFile(digest: string, bytes: Uint8Array, signal?: AbortSignal): Promise<void> {
    await this.#send(`deployment/files/${digest}`, { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream' }, body: bytes as Uint8Array<ArrayBuffer> }, signal)
      .catch((e: unknown) => {
        if (!(e instanceof LiteRefusal) || e.status !== 413) throw e;
        throw new LiteRefusal({ kind: 'request', message: `lite's server takes no file as large as this one, of ${Math.ceil(bytes.length / 2 ** 20)} MiB: its --max-body says how large one may be` }, 413);
      });
  }

  /** `command` on `deployment`, run in its database as the person who asks, then what follows it. */
  async deploymentRun(model: string, deployment: string, command: DeploymentCommand, signal?: AbortSignal): Promise<ServerRun> {
    return parseExact(await this.#text('deployment/run', { model, deployment, command }, signal)) as ServerRun;
  }

  async queryRun(model: string, query: Lambda, runtime: string, params: Readonly<Record<string, ParameterValue>> = {},
    signal?: AbortSignal): Promise<LiteAnswer> {
    const res = await this.#ask('query/run', { model, query, runtime, params, format: this.#format }, signal);
    // read to its end, or as far as it came (a failed answer is cut short once its status is written)
    const { bytes, broken } = await bodyRead(res);
    const json = this.#format === 'json' ? new TextDecoder().decode(bytes) : undefined;
    // the status it ends with (the serving path's step 7): a failed run's error is its refusal
    const ending = json === undefined ? arrowIpcEnd(bytes) : jsonFailedEnd(json);
    if (ending?.end === 'failed') throw new LiteRefusal(liteError(ending.error));
    if (broken !== undefined) {
      if (signal?.aborted) throw broken;
      throw new Error(`the server's query/run answer was cut short after ${bytes.length} bytes, with no reason given: `
        + 'the connection was lost, or the server ended the run (its deadline, or the server stopping)', { cause: broken });
    }
    // JSON: its cells exact, an Integer past 2^53 a bigint, a Decimal its text
    if (json !== undefined) {
      const answer = parseExact(json) as LiteAnswer;
      return { ...answer, rows: exactCells(answer.columns, answer.rows) };
    }
    // Arrow: an answer with no status was cut short, never taken for whole
    if (ending === undefined) {
      throw new Error(`the server's query/run answer ended with no status after its stream (${bytes.length} bytes): cut short, not whole`);
    }
    // each column its Pure type from the plan's facts the field carries, each cell read as the tab's DuckDB answer is
    // (duckdb.ts toRawTable: the one narrowing), the answer's shape from the stream's metadata
    const { shape, columns, table } = arrowIpcTyped(bytes);
    const raw = toRawTable(table, 0, 0);
    if (raw.rowCount !== ending.rows) {
      throw new Error(`the server's query/run answer says ${ending.rows} rows and holds ${raw.rowCount}`);
    }
    const rows = Array.from({ length: raw.rowCount }, (_, r) => raw.columns.map((c) => c.values[r]));
    return { shape: shape as LiteAnswer['shape'], columns: columns.map((c) => ({ name: c.name, type: c.type })), rows: exactCells(columns, rows) };
  }
}

/** `res`'s body, read to its end, or as far as it came and how it broke (a body cut short fails its read). */
async function bodyRead(res: Response): Promise<{ readonly bytes: Uint8Array; readonly broken?: unknown }> {
  if (res.body === null) throw new Error("the server's query/run answer has no body");
  const reader = res.body.getReader();
  const chunks: Uint8Array[] = [];
  let size = 0;
  let broken: unknown;
  try {
    for (let read = await reader.read(); !read.done; read = await reader.read()) {
      chunks.push(read.value);
      size += read.value.length;
    }
  } catch (e) {
    broken = e;
  }
  const bytes = new Uint8Array(size);
  let at = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, at);
    at += chunk.length;
  }
  return broken === undefined ? { bytes } : { bytes, broken };
}
