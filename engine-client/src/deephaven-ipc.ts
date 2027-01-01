// A DEEPHAVEN ANSWER'S ARROW STREAM, READ BY LITE'S OWN LOADER (docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, the reader):
// the stream laid out from Arrow Flight's DoGet (`ipcStream`, below) as columns of Arrow vectors.
// Written from Arrow's own format alone -- its IPC stream (Message.fbs, Schema.fbs: the encapsulated message, a record
// batch's nodes and buffers in the schema's depth-first order) and its columnar layouts -- so it reads what the
// apache-arrow library does not: a RUN-END ENCODED column (Arrow's type 22), which Deephaven writes from 43 for a
// column it holds as runs (a constant, a window's rank). Such a column is two children, the runs' ends and the runs'
// values: a row's value is the value of the first run that ends after it. A DICTIONARY-ENCODED column, which Deephaven
// writes from 43 too, is read the same way: its rows are places in a dictionary the stream sent before them (a
// dictionary batch, replaced or added to by a later one), a row's value the dictionary's at its place.
//
// What stays the library's: a type's object (so the tab's one set of decoders, duckdb.ts `decoderFor`, reads every
// value as it reads DuckDB's) and a vector over the buffers this hands it (`makeData`, the library's public
// constructor). What is lite's: finding each column's buffers. A layout this does not read is refused by name (a
// union, a run-end encoded or dictionary-encoded column inside another).

import { DataType, makeData, Message, Vector, type Data, type Field } from 'apache-arrow';

import type { ArrowishVector } from './duckdb.ts';

/** A column of an answer: its field as the schema names it, the type its values are held as (a run-end encoded
 *  column's is its values', a dictionary-encoded column's its dictionary's), and its rows' values. */
export interface AnswerColumn extends AnswerField {
  /** Every row's value in order, each read by `decode` from the vector and the place that hold it: a row's own place
   *  in a plain column, its run's in a run-end encoded one, its dictionary's entry in a dictionary-encoded one (a
   *  run's value and a dictionary's entry are each decoded once). A dictionary-encoded row that names no entry -- a
   *  null, by Arrow's layout -- is `null`, the decoder not asked. */
  read<T>(decode: (vector: ArrowishVector, place: number) => T): (T | null)[];
}

/** An answer's columns and how many rows it holds. */
export interface Answer {
  readonly columns: readonly AnswerColumn[];
  readonly numRows: number;
}

/** Arrow's type numbers this reads by (Schema.fbs `Type`). */
const STRUCT = 13;
const RUN_END_ENCODED = 22;
/** Message.fbs `MessageHeader`. */
const SCHEMA = 1;
const DICTIONARY_BATCH = 2;
const RECORD_BATCH = 3;

/** One batch's part of a column: a vector of values and how a row finds its own in it. Its place is the row's own, or,
 *  run-end encoded (`runEnds`), the first run ending after it; and that place holds the value, or, dictionary-encoded
 *  (`entries`), names the dictionary's entry that does (the values are then the dictionary as it stood when the batch
 *  arrived). A column may be both: runs whose values are a dictionary's entries. */
interface Chunk {
  readonly length: number;
  readonly values: ArrowishVector;
  readonly runEnds: ArrowishVector | null;
  readonly entries: ArrowishVector | null;
}

/** A schema as the library reads it: its fields, and each dictionary's value type by the dictionary's id. */
interface SchemaRead {
  readonly fields: readonly Field[];
  readonly dictionaries: ReadonlyMap<number, DataType>;
  readonly runs: ReadonlySet<number>;
}

/** A column as a schema names it: its name, the type its values are held as, and its metadata. */
export interface AnswerField {
  readonly name: string;
  readonly type: DataType;
  readonly metadata: ReadonlyMap<string, string>;
}

/** A schema message's fields -- a made table's `schema_header`, which a server sends bare or framed as a stream's
 *  message -- read as an answer's schema is. */
export function deephavenFields(header: Uint8Array): readonly AnswerField[] {
  const view = new DataView(header.buffer, header.byteOffset, header.byteLength);
  const framed = header.length >= 8 && view.getUint32(0, true) === 0xffffffff;
  const metadata = framed ? header.subarray(8, 8 + view.getInt32(4, true)) : header;
  if (framed && metadata.length !== view.getInt32(4, true)) throw new Error("a Deephaven table's schema ends inside its message");
  if (headerType(metadata) !== SCHEMA) throw new Error("a Deephaven table's schema is not an Arrow schema message");
  const { fields, runs } = schema(metadata);
  return fields.map((field, c) => described(field, runs.has(c)));
}

/** A field as its column is read: a run-end encoded column's type is its values', a dictionary-encoded column's its
 *  dictionary's. */
function described(field: Field, runEndEncoded: boolean): AnswerField {
  // a type with no children holds none (the library's `children` is then null)
  const values = runEndEncoded ? field.type.children?.[1] : undefined;
  const held = values ? values.type : field.type;
  // Deephaven writes a run-end encoded column's values dictionary-encoded too (measured on 43.1, 2026-12-17)
  const type: DataType = DataType.isDictionary(held) ? held.dictionary : held;
  return { name: field.name, type, metadata: field.metadata };
}

/** An Arrow IPC stream of a Deephaven answer as its columns. */
export function deephavenAnswer(stream: Uint8Array): Answer {
  let read: SchemaRead | null = null;
  // each dictionary as it stands: a batch reads the one its column names as the stream has made it so far
  const dictionaries = new Map<number, Vector>();
  const chunks: Chunk[][] = [];
  let numRows = 0;
  for (const { metadata, body } of messages(stream)) {
    const type = headerType(metadata);
    if (type === SCHEMA) {
      if (read !== null) throw new Error('a Deephaven answer holds two schemas');
      read = schema(metadata);
    } else if (type === RECORD_BATCH) {
      if (read === null) throw new Error('a Deephaven answer holds rows before its schema');
      const message = Message.decode(metadata);
      if (!message.isRecordBatch()) throw new Error("a Deephaven answer's record batch is not read as one");
      const batch = message.header();
      const loader = new Loader(batch, aligned(body));
      const runs = read.runs;
      const columns = read.fields.map((field, c) => loader.column(field, runs.has(c), dictionaries));
      loader.done();
      // Arrow's rule: each column of a batch holds the batch's rows
      const length = Number(batch.length);
      read.fields.forEach((field, c) => {
        const held = columns[c]?.length;
        if (held !== length) {
          throw new Error(`a Deephaven answer's batch declares ${length} rows, where its column '${field.name}' holds ${held}`);
        }
      });
      chunks.push(columns);
      numRows += length;
    } else if (type === DICTIONARY_BATCH) {
      if (read === null) throw new Error('a Deephaven answer holds a dictionary before its schema');
      const message = Message.decode(metadata);
      if (!message.isDictionaryBatch()) throw new Error("a Deephaven answer's dictionary batch is not read as one");
      const sent = message.header();
      const id = Number(sent.id);
      const valueType = read.dictionaries.get(id);
      if (valueType === undefined) throw new Error(`a Deephaven answer holds the dictionary ${id}, which no column of its schema reads`);
      const loader = new Loader(sent.data, aligned(body));
      const values = new Vector([loader.dictionary(valueType, id)]);
      loader.done();
      // Arrow's rule, as for a record batch: the dictionary's array holds the entries its batch declares (PR #346's
      // audit, nit 2: until then read as its array held them)
      const declared = Number(sent.data.length);
      if (values.length !== declared) {
        throw new Error(`a Deephaven answer's dictionary ${id} declares ${declared} entries,`
          + ` where its array holds ${values.length}`);
      }
      // Arrow's rule: a delta is added to the dictionary as it stands, any other batch replaces it
      const held = dictionaries.get(id);
      dictionaries.set(id, sent.isDelta && held !== undefined ? held.concat(values) : values);
    } else {
      throw new Error(`a Deephaven answer holds a message of kind ${type}, which the tab does not read`);
    }
  }
  if (read === null) throw new Error('a Deephaven answer holds no schema');
  const { fields, runs } = read;
  const columns = fields.map((field, c): AnswerColumn => ({
    ...described(field, runs.has(c)),
    read: (decode) => chunks.flatMap((batch) => {
      const chunk = batch[c];
      if (!chunk) throw new Error(`a Deephaven answer's batch holds no column '${field.name}'`);
      return rows(chunk, decode, field.name);
    }),
  }));
  return { columns, numRows };
}

/** One chunk's rows. A place's value is read once where rows share it: a run's (Arrow's layout: the runs' ends strictly
 *  rising, the last at or past the column's length) for every row up to the run's end, a dictionary's entry for every
 *  place that names it. */
function rows<T>(chunk: Chunk, decode: (vector: ArrowishVector, place: number) => T, column: string): (T | null)[] {
  const entries = chunk.entries;
  const decoded = new Map<number, { readonly value: T }>();
  const at = (place: number): T | null => {
    if (entries === null) return decode(chunk.values, place);
    const named: unknown = entries.get(place);
    if (named === null || named === undefined) return null;
    const entry = Number(named);
    if (!(entry >= 0 && entry < chunk.values.length)) {
      throw new Error(`the Deephaven column '${column}' names the entry ${entry} of a dictionary of ${chunk.values.length}`);
    }
    let held = decoded.get(entry);
    if (held === undefined) {
      held = { value: decode(chunk.values, entry) };
      decoded.set(entry, held);
    }
    return held.value;
  };
  const out = new Array<T | null>(chunk.length);
  if (chunk.runEnds === null) {
    for (let r = 0; r < chunk.length; r++) out[r] = at(r);
    return out;
  }
  let r = 0;
  for (let run = 0; run < chunk.runEnds.length && r < chunk.length; run++) {
    const end = Math.min(Number(chunk.runEnds.get(run)), chunk.length);
    if (end <= r) throw new Error(`the Deephaven column '${column}' is run-end encoded with a run ending at ${end}, not after ${r}`);
    const value = at(run);
    while (r < end) out[r++] = value;
  }
  if (r !== chunk.length) throw new Error(`the Deephaven column '${column}' is run-end encoded for ${r} of its ${chunk.length} rows`);
  return out;
}

// ---------------------------------------------------------------- the stream's messages

/** Each encapsulated message of a stream: its metadata (a flatbuffer `Message`) and its body, up to the end marker. */
function* messages(stream: Uint8Array): Generator<{ metadata: Uint8Array; body: Uint8Array }> {
  const view = new DataView(stream.buffer, stream.byteOffset, stream.byteLength);
  let at = 0;
  while (at < stream.length) {
    if (at + 8 > stream.length || view.getUint32(at, true) !== 0xffffffff) {
      throw new Error('a Deephaven answer is not an Arrow stream: a message does not begin with its marker');
    }
    const length = view.getInt32(at + 4, true);
    if (length === 0) return;   // the end of the stream
    const metadata = stream.subarray(at + 8, at + 8 + length);
    if (metadata.length !== length) throw new Error('a Deephaven answer ends inside a message');
    const bodyLength = bodyLengthOf(metadata);
    const body = stream.subarray(at + 8 + length, at + 8 + length + bodyLength);
    if (body.length !== bodyLength) throw new Error("a Deephaven answer ends inside a message's body");
    yield { metadata, body };
    at += 8 + length + bodyLength;
  }
}

/** A body whose buffers the library's typed arrays can sit on: Arrow aligns each buffer to 8 bytes within its body,
 *  so a body that itself begins on 8 bytes is read in place, and any other is copied once. */
function aligned(body: Uint8Array): Uint8Array {
  return body.byteOffset % 8 === 0 ? body : body.slice();
}

// ---------------------------------------------------------------- a flatbuffer, read by its own rules

/** A table's field `slot` (counted from 0, as its schema numbers it): where it is, or 0 when the table leaves it out. */
function fieldAt(view: DataView, table: number, slot: number): number {
  const vtable = table - view.getInt32(table, true);
  const entry = 4 + 2 * slot;
  if (entry >= view.getUint16(vtable, true)) return 0;
  const offset = view.getUint16(vtable + entry, true);
  return offset === 0 ? 0 : table + offset;
}

/** What an offset at `at` points to: a table, or a vector's length. */
const target = (view: DataView, at: number): number => at + view.getUint32(at, true);

/** A message's kind: `Message.header_type` (its field 1). */
function headerType(metadata: Uint8Array): number {
  const view = new DataView(metadata.buffer, metadata.byteOffset, metadata.byteLength);
  const at = fieldAt(view, target(view, 0), 1);
  return at === 0 ? 0 : view.getUint8(at);
}

/** A message's body's length: `Message.bodyLength` (its field 3). */
function bodyLengthOf(metadata: Uint8Array): number {
  const view = new DataView(metadata.buffer, metadata.byteOffset, metadata.byteLength);
  const at = fieldAt(view, target(view, 0), 3);
  return at === 0 ? 0 : Number(view.getBigInt64(at, true));
}

/**
 * A schema message's fields, and which of them are run-end encoded. The library refuses the type's number, so it is
 * given a copy that names each such field a struct of the same two children -- the two types' tables are both empty,
 * so the copy differs by that one number -- and what it reads back is every field's type, name and metadata. Only a
 * whole column may be run-end encoded: one inside a list or a struct is refused.
 */
function schema(metadata: Uint8Array): SchemaRead {
  const copy = metadata.slice();
  const view = new DataView(copy.buffer, copy.byteOffset, copy.byteLength);
  const message = target(view, 0);
  const header = fieldAt(view, message, 2);
  if (header === 0) throw new Error("a Deephaven answer's schema message holds no schema");
  const fieldsAt = fieldAt(view, target(view, header), 1);   // Schema.fields
  const runs = new Set<number>();
  const walk = (vectorAt: number, top: boolean): void => {
    if (vectorAt === 0) return;
    const vector = target(view, vectorAt);
    const count = view.getUint32(vector, true);
    for (let i = 0; i < count; i++) {
      const field = target(view, vector + 4 + 4 * i);
      const typeAt = fieldAt(view, field, 2);   // Field.type_type
      if (typeAt !== 0 && view.getUint8(typeAt) === RUN_END_ENCODED) {
        if (!top) throw new Error('a Deephaven answer holds a run-end encoded column inside another, which the tab does not read');
        view.setUint8(typeAt, STRUCT);
        runs.add(i);
      }
      walk(fieldAt(view, field, 5), false);   // Field.children
    }
  };
  walk(fieldsAt, true);
  const decoded = Message.decode(copy);
  if (!decoded.isSchema()) throw new Error("a Deephaven answer's schema is not read as one");
  const read = decoded.header();
  for (const c of runs) {
    const children = read.fields[c]?.type.children ?? [];
    if (children.length !== 2 || !DataType.isInt(children[0]?.type)) {
      throw new Error(`the Deephaven column '${read.fields[c]?.name}' is run-end encoded without its runs' ends and values`);
    }
  }
  return { fields: read.fields, dictionaries: read.dictionaries, runs };
}

// ---------------------------------------------------------------- a record batch's buffers, column by column

/** A record batch's metadata as the library reads it (Message.fbs `RecordBatch`). */
interface BatchMetadata {
  readonly length: number | bigint;
  readonly nodes: readonly { readonly length: number | bigint; readonly nullCount: number | bigint }[];
  readonly buffers: readonly { readonly offset: number | bigint; readonly length: number | bigint }[];
}

/** Reads a batch's columns in the schema's order: each array takes the next node and its layout's buffers. */
class Loader {
  private node = 0;
  private buffer = 0;
  private readonly batch: BatchMetadata;
  private readonly body: Uint8Array;

  constructor(batch: BatchMetadata, body: Uint8Array) {
    this.batch = batch;
    this.body = body;
  }

  /** A top-level column: a vector of its values; for a run-end encoded one (no buffer of its own, then its two
   *  children) its runs' ends beside its runs' values; and where the values are dictionary-encoded (laid out as their
   *  places' type), the places beside the dictionary they name, as `dictionaries` holds it now. */
  column(field: Field, runEndEncoded: boolean, dictionaries: ReadonlyMap<number, Vector>): Chunk {
    const vector = (data: Data): ArrowishVector => new Vector([data]);
    const held = (type: DataType): { values: ArrowishVector; entries: ArrowishVector | null; length: number } => {
      if (!DataType.isDictionary(type)) {
        const data = this.array(type, field.name);
        return { values: vector(data), entries: null, length: data.length };
      }
      const dictionary = dictionaries.get(type.id);
      if (dictionary === undefined) {
        throw new Error(`the Deephaven column '${field.name}' reads the dictionary ${type.id}, which the answer has not sent`);
      }
      const entries = this.array(type.indices, field.name);
      return { values: dictionary, entries: vector(entries), length: entries.length };
    };
    if (!runEndEncoded) {
      const { values, entries, length } = held(field.type);
      return { length, values, runEnds: null, entries };
    }
    const length = Number(this.nextNode(field.name).length);
    const [ends, values] = field.type.children ?? [];
    if (!ends || !values) throw new Error(`the Deephaven column '${field.name}' is run-end encoded without its children`);
    const runEnds = vector(this.array(ends.type, field.name));
    const run = held(values.type);
    return { length, values: run.values, runEnds, entries: run.entries };
  }

  /** A dictionary batch's one array: the dictionary `id`'s values, of the type its columns hold. */
  dictionary(type: DataType, id: number): Data {
    return this.array(type, `of the dictionary ${id}`);
  }

  /** Every node and buffer the batch declares was read: a schema and a batch that disagree are refused, never read
   *  as far as they agree. */
  done(): void {
    if (this.node !== this.batch.nodes.length || this.buffer !== this.batch.buffers.length) {
      throw new Error(`a Deephaven answer's batch declares ${this.batch.nodes.length} arrays and ${this.batch.buffers.length}`
        + ` buffers, where its schema reads ${this.node} and ${this.buffer}`);
    }
  }

  /** One array by its type's layout (Arrow's columnar format): its node, its validity, then what the layout holds. */
  private array(type: DataType, column: string): Data {
    const node = this.nextNode(column);
    const length = Number(node.length);
    const nullCount = Number(node.nullCount);
    // each layout by the library's own constructor for its type (`makeData`), which takes the buffers as the batch
    // holds them: validity, then offsets where the layout has them, then the values or the children
    if (DataType.isNull(type)) return makeData({ type, length });
    if (DataType.isDictionary(type) || DataType.isUnion(type)) {
      throw new Error(`the Deephaven column '${column}' is ${String(type)}, a layout the tab does not read`);
    }
    const nullBitmap = this.nextBuffer(column);
    const own = { length, nullCount, nullBitmap };
    if (DataType.isUtf8(type) || DataType.isBinary(type) || DataType.isLargeUtf8(type) || DataType.isLargeBinary(type)) {
      const valueOffsets = this.nextBuffer(column);
      const data = this.nextBuffer(column);
      if (DataType.isUtf8(type)) return makeData({ type, ...own, valueOffsets, data });
      if (DataType.isBinary(type)) return makeData({ type, ...own, valueOffsets, data });
      if (DataType.isLargeUtf8(type)) return makeData({ type, ...own, valueOffsets, data });
      return makeData({ type, ...own, valueOffsets, data });
    }
    if (DataType.isList(type)) {
      const valueOffsets = this.nextBuffer(column);
      return makeData({ type, ...own, valueOffsets, child: this.child(type, 0, column) });
    }
    if (DataType.isMap(type)) {
      const valueOffsets = this.nextBuffer(column);
      return makeData({ type, ...own, valueOffsets, child: this.child(type, 0, column) });
    }
    if (DataType.isFixedSizeList(type)) return makeData({ type, ...own, child: this.child(type, 0, column) });
    if (DataType.isStruct(type)) {
      return makeData({ type, ...own, children: type.children.map((_, i) => this.child(type, i, column)) });
    }
    if (DataType.isBool(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isInt(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isFloat(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isDecimal(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isDate(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isTime(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isTimestamp(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isInterval(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isDuration(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    if (DataType.isFixedSizeBinary(type)) return makeData({ type, ...own, data: this.nextBuffer(column) });
    throw new Error(`the Deephaven column '${column}' is ${String(type)}, a layout the tab does not read`);
  }

  private child(type: DataType, i: number, column: string): Data {
    const child = type.children?.[i];
    if (!child) throw new Error(`the Deephaven column '${column}' (${String(type)}) has no child ${i}`);
    return this.array(child.type, column);
  }

  private nextNode(column: string): { readonly length: number | bigint; readonly nullCount: number | bigint } {
    const node = this.batch.nodes[this.node++];
    if (!node) throw new Error(`a Deephaven answer's batch holds no array for the column '${column}'`);
    return node;
  }

  private nextBuffer(column: string): Uint8Array {
    const region = this.batch.buffers[this.buffer++];
    if (!region) throw new Error(`a Deephaven answer's batch holds too few buffers for the column '${column}'`);
    const offset = Number(region.offset);
    const length = Number(region.length);
    if (offset + length > this.body.length) throw new Error(`a Deephaven answer's batch ends inside the column '${column}'`);
    return this.body.subarray(offset, offset + length);
  }
}

// ---------------------------------------------------------------- Arrow Flight's envelope

/**
 * Arrow Flight's `FlightData` messages as one Arrow IPC stream: each message's Arrow header (field 2) and body (field
 * 1000) as the stream format lays a message out -- the continuation marker, the header's length padded to 8 bytes, the
 * header, its padding, the body -- and the end-of-stream marker. The rows' envelope, not an answer the planner judges:
 * only those two fields are read, each by protobuf's own rule (a field number and wire type, then its length).
 */
export function ipcStream(messages: readonly Uint8Array[]): Uint8Array {
  const parts: Uint8Array[] = [];
  for (const m of messages) {
    let header: Uint8Array | null = null;
    let body: Uint8Array = new Uint8Array();
    for (let at = 0; at < m.length;) {
      const [key, afterKey] = varint(m, at);
      const number = Number(key >> 3n);
      const wire = Number(key & 7n);
      if (wire === 0) {
        at = varint(m, afterKey)[1];
      } else if (wire === 2) {
        const [length, start] = varint(m, afterKey);
        const end = start + Number(length);
        if (end > m.length) throw new Error('a Deephaven row message ended inside a field');
        if (number === 2) header = m.subarray(start, end);
        if (number === 1000) body = m.subarray(start, end);
        at = end;
      } else {
        throw new Error(`a Deephaven row message holds wire type ${wire}, which FlightData does not use`);
      }
    }
    // a message without a header carries no Arrow message (Flight's metadata alone)
    if (header === null) continue;
    const pad = (8 - (header.length % 8)) % 8;
    const prefix = new Uint8Array(8);
    const view = new DataView(prefix.buffer);
    view.setUint32(0, 0xffffffff, true);
    view.setInt32(4, header.length + pad, true);
    parts.push(prefix, header, new Uint8Array(pad), body);
  }
  const end = new Uint8Array(8);
  new DataView(end.buffer).setUint32(0, 0xffffffff, true);
  parts.push(end);
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) {
    out.set(p, at);
    at += p.length;
  }
  return out;
}

/** A base-128 varint at `at`: its value, and where the next field starts. */
function varint(bytes: Uint8Array, at: number): [bigint, number] {
  let value = 0n;
  for (let shift = 0n, i = at; shift < 64n; shift += 7n, i++) {
    const b = bytes[i];
    if (b === undefined) throw new Error('a Deephaven row message ended inside a number');
    value |= BigInt(b & 0x7f) << shift;
    if ((b & 0x80) === 0) return [value, i + 1];
  }
  throw new Error('a Deephaven row message holds a number longer than 64 bits');
}
