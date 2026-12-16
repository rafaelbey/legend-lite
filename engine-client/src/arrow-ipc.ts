// An Arrow IPC stream read as a DuckDB connection's answer: apache-arrow, the reader DuckDB-WASM's own answers come
// from. For a connection whose database answers in IPC -- Python's DuckDB under DataCube's headless host
// (datacube/src/headless/host.ts; docs/DATACUBE_HEADLESS_PYTHON_DESIGN_2026_10_11.md §3). A module of its own, so a
// page that never reads IPC this way imports nothing more. And the other way: rows made as a stream for a connection's
// Arrow reader -- data, never SQL (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md D5): the tests that hold rows to their types
// and a snapshot's stream (through the held connection's insertArrow). No page makes rows any more: the demo's sample
// is made by its database, a planned load (2026-11-12, SYNTHESIZE; DuckDbEngine.loadArrow, which put a page's rows in
// outside any plan, is deleted).

import { makeData, makeVector, Table, tableFromIPC, tableToIPC, Utf8, type Vector } from 'apache-arrow';

import type { ArrowishTable } from './duckdb.ts';

/** One Arrow IPC stream (the stream format) as the table a connection's `query` answers. */
export function arrowIpcTable(stream: Uint8Array): ArrowishTable {
  return tableFromIPC(stream) as unknown as ArrowishTable;
}

/** One Arrow IPC stream as a host's answer: its table, what its schema's metadata says beside the rows (a host that
 *  plans and runs in one step carries its plan there: Python's plan-and-run), and each field's own metadata, in order. */
export function arrowIpcAnswer(stream: Uint8Array): {
  readonly table: ArrowishTable; readonly metadata: ReadonlyMap<string, string>;
  readonly fields: readonly { readonly name: string; readonly metadata: ReadonlyMap<string, string> }[];
} {
  const table = tableFromIPC(stream);
  return {
    table: table as unknown as ArrowishTable, metadata: table.schema.metadata,
    fields: table.schema.fields.map((f) => ({ name: f.name, metadata: f.metadata })),
  };
}

/** Lite's `query/run` answer as Arrow IPC (lite's API v1 spec §4): the answer's shape (the stream's `legend.shape`), each
 *  column's name and Pure type (the plan's facts its field carries, `legend.type`), and its table. A stream without them
 *  is not lite's typed answer, refused by name. */
export function arrowIpcTyped(stream: Uint8Array): {
  readonly shape: string; readonly columns: readonly { readonly name: string; readonly type: string }[];
  readonly table: ArrowishTable;
} {
  const { table, metadata, fields } = arrowIpcAnswer(stream);
  const shape = metadata.get('legend.shape');
  if (shape === undefined) throw new Error("an Arrow answer with no legend.shape: not lite's query/run answer");
  const columns = fields.map((f) => {
    const type = f.metadata.get('legend.type');
    if (type === undefined) throw new Error(`the Arrow answer's column ${f.name} carries no legend.type: not lite's typed column`);
    return { name: f.name, type };
  });
  return { shape, columns, table };
}

/** How lite's `query/run` answer in Arrow ends (lite's API v1 spec §4; the serving path's step 7): `whole` and its row
 *  count, or `failed`, the rows written before the failure and its error (lite's refusal, `{kind, message, where?,
 *  raise?}`, read by its reader). */
export interface ArrowAnswerEnd {
  readonly end: 'whole' | 'failed';
  readonly rows: number;
  readonly error?: unknown;
}

/** Arrow's end-of-stream marker: the continuation marker and a length of 0. */
const END_MARKER = [0xff, 0xff, 0xff, 0xff, 0, 0, 0, 0] as const;

/** The status `body` ends with after its last Arrow end marker -- one JSON object in UTF-8, which holds no ff byte, so
 *  the last marker is the stream's own where a status follows it -- or undefined where none does (an answer cut short,
 *  whose last bytes are its rows'). A status in another shape is refused by name. */
export function arrowIpcEnd(body: Uint8Array): ArrowAnswerEnd | undefined {
  let at = body.length - END_MARKER.length;
  while (at >= 0 && !END_MARKER.every((b, i) => body[at + i] === b)) at--;
  const after = at < 0 ? undefined : body.subarray(at + END_MARKER.length);
  // a status is an object; any other bytes after the last marker are a stream's, cut short
  if (after === undefined || after[0] !== 0x7b) return undefined;
  let json: unknown;
  try {
    json = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(after));
  } catch {
    return undefined;
  }
  const o = json as Record<string, unknown>;
  const keys = typeof json === 'object' && json !== null && !Array.isArray(json) ? Object.keys(o) : undefined;
  const failed = o?.['end'] === 'failed';
  if (keys === undefined || !(o['end'] === 'whole' || failed) || !Number.isSafeInteger(o['rows']) || (o['rows'] as number) < 0
    || keys.some((k) => k !== 'end' && k !== 'rows' && k !== 'error') || ('error' in o) !== failed) {
    throw new Error(`not the status lite's Arrow answer ends with ({end: whole, rows} or {end: failed, rows, error}): ${new TextDecoder().decode(after).slice(0, 300)}`);
  }
  return failed ? { end: 'failed', rows: o['rows'] as number, error: o['error'] } : { end: 'whole', rows: o['rows'] as number };
}

/**
 * A column a page makes, row by row: doubles (DOUBLE); whole numbers, each in 32 bits, held as 64-bit integers
 * (BIGINT); or text, each row one of a few values (VARCHAR).
 */
export type MadeColumn =
  | { readonly doubles: (row: number) => number }
  | { readonly integers: (row: number) => number }
  | { readonly text: readonly string[]; readonly pick: (row: number) => number };

/** `rows` rows of columns a page made, in order, as one Arrow IPC stream (the stream format). */
export function arrowIpcStream(rows: number, columns: Readonly<Record<string, MadeColumn>>): Uint8Array {
  const vectors: Record<string, Vector> = {};
  for (const [name, column] of Object.entries(columns)) {
    vectors[name] = 'doubles' in column ? doubles(rows, column.doubles)
      : 'integers' in column ? integers(rows, column.integers) : text(rows, column.text, column.pick);
  }
  return tableToIPC(new Table(vectors), 'stream');
}

function doubles(rows: number, value: (row: number) => number): Vector {
  const out = new Float64Array(rows);
  for (let i = 0; i < rows; i++) out[i] = value(i);
  return makeVector(out);
}

/** Each a 64-bit integer written as its two 32-bit words (little-endian, as Arrow is): no BigInt made per row. */
function integers(rows: number, value: (row: number) => number): Vector {
  const out = new BigInt64Array(rows);
  const words = new Int32Array(out.buffer);
  for (let i = 0; i < rows; i++) {
    const v = value(i);
    if (!Number.isInteger(v) || v < -0x80000000 || v > 0x7fffffff) throw new RangeError(`row ${i}: ${v} is not a 32-bit whole number`);
    words[2 * i] = v;
    words[2 * i + 1] = v < 0 ? -1 : 0;
  }
  return makeVector(out);
}

/** Text as Arrow holds it -- each row's UTF-8 bytes end to end, and where each ends -- made directly, each value
 *  encoded once (Arrow's builders are not in a page's startup bundle; its writer is, DuckDB-WASM's). */
function text(rows: number, values: readonly string[], pick: (row: number) => number): Vector {
  const encoder = new TextEncoder();
  const bytes = values.map((v) => encoder.encode(v));
  const of = (i: number): Uint8Array => {
    const b = bytes[pick(i)];
    if (!b) throw new RangeError(`row ${i}: no value ${pick(i)} of ${values.length}`);
    return b;
  };
  const valueOffsets = new Int32Array(rows + 1);
  for (let i = 0; i < rows; i++) valueOffsets[i + 1] = valueOffsets[i]! + of(i).length;
  const data = new Uint8Array(valueOffsets[rows]!);
  for (let i = 0; i < rows; i++) data.set(of(i), valueOffsets[i]!);
  return makeVector(makeData({ type: new Utf8(), length: rows, nullCount: 0, valueOffsets, data }));
}
