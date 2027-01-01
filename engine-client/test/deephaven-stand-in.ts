// A STAND-IN FOR A DEEPHAVEN SERVER, and a planned read to send it (2026-12-18, the landing's phase 3, unit 1: taken
// out of deephaven-session.test.ts, which it was written in, for the engine's test beside it). A capturing fetch that
// answers a batch as the server answers one, a read of rows with rows it is given, and every other call with nothing;
// the query planned by lite's own planner, as lite's API v1 plans one -- and, since phase 5's second unit
// (docs/designs/2026-12-18-deephaven-landing-phase-5.md), a query over a base written as a `let`, the base a step of
// its own; and the session's own messages, built from Deephaven's definitions, not from the driver's code. No Deephaven
// here: the real-server lanes read one.

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { Field, Int32, Schema, Table, Utf8, tableToIPC } from 'apache-arrow';

import { statementRequest, type StatementRequest } from '../src/deephaven-requests.ts';
import { runfileFromEnv } from '../../tools/js/runfiles.mts';
import { loadPlannerModule } from './planner.ts';

export const MODEL = `###Relational
Database risk::Ref
(
  Table trades (id INTEGER PRIMARY KEY, desk VARCHAR(16) NOT NULL, qty BIGINT)
)
###Connection
RelationalDatabaseConnection risk::Conn
{
  store: risk::Ref;
  type: Deephaven;
  specification: Deephaven { host: 'localhost'; port: 8443; useTls: true; };
  auth: PreSharedKey { keyVaultReference: 'deephaven.psk'; };
}
###Runtime
Runtime risk::RT
{
  mappings: [];
  connections: [ risk::Ref: [ c: risk::Conn ] ];
}`;

export const BATCH = 'io.deephaven.proto.backplane.grpc.TableService/Batch';
export const RELEASE = 'io.deephaven.proto.backplane.grpc.SessionService/Release';
export const DO_GET = 'arrow.flight.protocol.FlightService/DoGet';
export const PUBLISH = 'io.deephaven.proto.backplane.grpc.SessionService/PublishFromTicket';

/** An answer a 42.7 server sent to Arrow Flight's DoGet (test/deephaven/doget-answer.hex: three rows, one FlightData
 *  message a line), which the stand-in answers a read of rows with. */
export const ROWS = readFileSync(runfileFromEnv('DOGET_ANSWER'), 'utf8').trim().split('\n')
  .map((hex) => Uint8Array.from(hex.match(/../g) ?? [], (b) => parseInt(b, 16)));

/** An export's ticket, as Deephaven names a session's export: `e`, then its id (32 bits, little-endian). */
export function exportTicket(id: number): Uint8Array {
  const ticket = new Uint8Array(5);
  ticket[0] = 0x65;
  new DataView(ticket.buffer).setInt32(1, id, true);
  return ticket;
}

/** The session's own messages, built here from Deephaven's definitions (field numbers as core's DeephavenMessagesTest
 *  holds them: a `Ticket`'s `ticket` is 1, a `ReleaseRequest`'s `id` is 1, a `PublishRequest`'s `source_id` 1 and
 *  `result_id` 2), not from the driver's code: the ticket Arrow Flight's DoGet reads, the release of an export, and
 *  its publishing under a shared name (Deephaven's shared ticket: `h/` and the name). */
export function ticketOf(id: number): Uint8Array {
  return lengthDelimited(1, exportTicket(id));
}
export function releaseOf(id: number): Uint8Array {
  return lengthDelimited(1, lengthDelimited(1, exportTicket(id)));
}
export function publishOf(id: number, name: string): Uint8Array {
  return Uint8Array.from([...lengthDelimited(1, lengthDelimited(1, exportTicket(id))),
    ...lengthDelimited(2, lengthDelimited(1, new TextEncoder().encode(`h/${name}`)))]);
}

/** A protobuf length-delimited field. */
export function lengthDelimited(number: number, bytes: Uint8Array): Uint8Array {
  const out = [(number << 3) | 2];
  let n = bytes.length;
  do {
    out.push((n & 0x7f) | (n > 0x7f ? 0x80 : 0));
    n >>>= 7;
  } while (n > 0);
  return Uint8Array.from([...out, ...bytes]);
}

/** A column of a table the server made: its name and its Deephaven type. */
export interface Column {
  readonly name: string;
  readonly type: string;
}

/** A schema message whose columns are `columns`, each with its `deephaven:type`, as the server writes one. */
export function schema(columns: readonly Column[]): Uint8Array {
  const fields = columns.map((c) => new Field(c.name, c.type === 'java.lang.String' ? new Utf8() : new Int32(), true,
    new Map([['deephaven:type', c.type]])));
  const stream = tableToIPC(new Table(new Schema(fields)), 'stream');
  return stream.subarray(0, stream.length - 8);
}

/** One `ExportedTableCreationResponse` for an operation the batch does not export: made, naming its place. */
function madeAt(op: number): Uint8Array {
  const reference = Uint8Array.from([0x10, op * 2]);
  return Uint8Array.from([...lengthDelimited(1, reference), 0x10, 0x01]);
}

/** One `ExportedTableCreationResponse`: the export `id` made, its columns in the schema `header`. */
function made(id: number, header: Uint8Array): Uint8Array {
  const ticket = new Uint8Array(5);
  ticket[0] = 0x65;
  new DataView(ticket.buffer).setInt32(1, id, true);
  const reference = lengthDelimited(1, lengthDelimited(1, ticket));
  return Uint8Array.from([...lengthDelimited(1, reference), 0x10, 0x01, ...lengthDelimited(4, header)]);
}

/** A gRPC-web answer: each message framed, then the status trailer, its lines `status` (status 0, unless told
 *  otherwise); `cut`, the trailer's frame declaring a byte more than the answer holds. */
export function answer(messages: readonly Uint8Array[],
  told: { readonly status?: string; readonly cut?: boolean } = {}): Response {
  const parts: number[] = [];
  for (const m of messages) {
    const head = new Uint8Array(5);
    new DataView(head.buffer).setUint32(1, m.length);
    parts.push(...head, ...m);
  }
  const trailer = new TextEncoder().encode(told.status ?? 'grpc-status: 0\r\n');
  const head = new Uint8Array(5);
  head[0] = 0x80;
  new DataView(head.buffer).setUint32(1, trailer.length + (told.cut === true ? 1 : 0));
  parts.push(...head, ...trailer);
  return new Response(Uint8Array.from(parts), { status: 200, headers: { authorization: 'Bearer t' } });
}

/** A request's message, its gRPC-web frame taken off. */
function unframed(body: Uint8Array): Uint8Array {
  return body.subarray(5);
}

/** A stand-in server: each request kept by its method; a batch answered as the server answers one, once for every
 *  operation -- an exported one naming its export, as `held` says the server holds each store's column (its
 *  declaration, unless told otherwise), in the schema header `header` writes (the server's, unless told otherwise), any
 *  other naming its place; a read of rows answered with `rows` (the recorded ones, unless told otherwise). */
export function server(step: () => StatementRequest, told: {
  readonly held?: (name: string, type: string) => string;
  readonly header?: (columns: readonly Column[]) => Uint8Array;
  readonly rows?: readonly Uint8Array[];
} = {}) {
  const held = told.held ?? ((_n: string, t: string) => t);
  const header = told.header ?? schema;
  const rows = told.rows ?? ROWS;
  const sent: { readonly method: string; readonly message: Uint8Array }[] = [];
  const fetcher = (async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const url = String(input);
    const method = url.slice(url.indexOf('/', 'https://'.length) + 1);
    const message = unframed(new Uint8Array(init!.body as ArrayBuffer | Uint8Array as ArrayBuffer));
    sent.push({ method, message });
    if (method === DO_GET) return answer(rows);
    if (method !== BATCH) return answer([]);
    const s = step();
    const ids = s.exports.map((e) => new DataView(message.buffer, message.byteOffset + e.at, 4).getInt32(0, true));
    const byOp = new Map(s.exports.map((e, i) => [e.op, { e, id: ids[i]! }]));
    return answer(Array.from({ length: s.answers }, (_x, op) => {
      const x = byOp.get(op);
      return x === undefined ? madeAt(op) : made(x.id, header(x.e.declared?.columns.map((c) => ({ name: c.name,
        type: held(c.column, c.type) })) ?? []));
    }));
  }) as typeof fetch;
  return { sent, fetcher };
}

/** The stand-in's read, planned: the statement's text, its request as the plan carries it (unread) and as the session
 *  reads it, and the result's columns. */
export interface PlannedRead {
  readonly text: string;
  readonly carried: unknown;
  readonly request: StatementRequest;
  readonly columns: readonly Column[];
}

/** A plan's root as lite's API v1 answers it: a typed result's statement, or a sequence of steps before one. */
interface PlannedRoot {
  readonly _type: string;
  readonly columns: { readonly name: string; readonly type: string }[];
  readonly sql: { statement: string; request?: unknown; sites?: unknown; target: object };
  readonly steps?: readonly PlannedRoot[];
}

/** `text`, a query over `MODEL`, planned as lite's API v1 plans one (query/parse, then query/plan): its plan's root. */
async function plannedRoot(text: string): Promise<PlannedRoot> {
  const m = await loadPlannerModule() as unknown as {
    exports: { queryParseOrError(request: string): string; queryPlanOrError(request: string): string } };
  const parsed = m.exports.queryParseOrError(JSON.stringify({ text }));
  assert.ok(parsed.startsWith('OK\n'), parsed);
  const query = (JSON.parse(parsed.slice(3)) as { query: unknown }).query;
  const a = m.exports.queryPlanOrError(JSON.stringify({ model: MODEL, query, runtime: 'risk::RT' }));
  assert.ok(a.startsWith('OK\n'), a);
  return (JSON.parse(a.slice(3)) as { plan: { root: PlannedRoot } }).plan.root;
}

/** The base the stand-in's grids read (a grid's base: its source and a calculated column), as DataCube writes it. */
export const BASE = '#>{risk::Ref.trades}#->extend(~[big:x|$x.qty->toOne() > 10])';

/** A plan of a query over a base written as a `let` (docs/designs/2026-12-18-deephaven-landing-phase-5.md): its
 *  answer's statement, read after its steps -- the base, made first -- each request as the plan carries it (unread) and
 *  as the session reads it. */
export interface PlannedOverBase {
  readonly text: string;
  readonly carried: unknown;
  readonly request: StatementRequest;
  readonly steps: readonly unknown[];
  readonly base: StatementRequest;
  readonly columns: readonly Column[];
}

/** The base's trades of one desk (FX, unless told another), their id, desk and size, planned with the base written as
 *  a `let` (`{| let base = <BASE>; $base->... }`, as DataCube writes a grid's query on Deephaven): the base a step of
 *  its own, then the answer that reads it. `base`, another base, where told. */
export async function plannedOverBase(desk = 'FX', base = BASE): Promise<PlannedOverBase> {
  const root = await plannedRoot(`{| let base = ${base}; $base->filter(x|$x.desk == '${desk}')->select(~[id, desk, big]); }`);
  assert.equal(root._type, 'sequence');
  const [step, answer, ...more] = root.steps!;
  assert.deepEqual(more, []);
  assert.equal(step!._type, 'effect');
  assert.equal(answer!._type, 'tdsResult');
  return { text: answer!.sql.statement, carried: answer!.sql.request,
    request: statementRequest(answer!.sql.request, "the plan's statement")!, steps: [step!.sql.request],
    base: statementRequest(step!.sql.request, "the plan's step")!, columns: answer!.columns };
}

/** `MODEL`'s trades of one desk (FX, unless told another), their id and desk, planned as lite's API v1 plans a query
 *  (query/parse, then query/plan): its answer's one statement. */
export async function plannedRead(desk = 'FX'): Promise<PlannedRead> {
  const root = await plannedRoot(`#>{risk::Ref.trades}#->filter(x|$x.desk == '${desk}')->select(~[id, desk])`);
  assert.equal(root._type, 'tdsResult');
  // the plan carries the statement's request and nothing of the session's own (the statement design's amendment)
  assert.equal('requests' in root.sql.target, false);
  const carried = root.sql.request;
  return { text: root.sql.statement, carried, request: statementRequest(carried, "the plan's statement")!,
    columns: root.columns };
}
