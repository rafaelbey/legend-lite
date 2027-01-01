// A DEEPHAVEN SERVER AS THE TAB'S ENGINE (deephaven-engine.ts; the landing's phase 3, its first unit, 2026-12-18): a
// plan's rows read from the server and typed by the plan; a view followed -- its result published by the plan's
// declared request and opened by that name with Deephaven's JS library -- and then answered from its live rows, with
// nothing sent; a change said to the grid that follows it, and to no other; a window followed by a viewport; a server
// that forgot the session, or closed the live connection, said as the live side's end; and signing in again. Since
// phase 5's second unit (docs/designs/2026-12-18-deephaven-landing-phase-5.md): a plan of steps run whole, its base made
// once for every grid over it and counted, and a grid not shown warmed. A capturing stand-in for the server
// (deephaven-stand-in.ts) and a stand-in for the library, which holds only what the live reader names of it
// (deephaven-live.ts `DhModule`): no Deephaven and no copy of its library here -- the real-server lanes read both.

import assert from 'node:assert/strict';
import { before, describe, it } from 'node:test';

import { Bool, Int64, Table, Utf8, tableToIPC, vectorFromArray } from 'apache-arrow';

import { DeephavenEngine, type LiveEvent } from '../src/deephaven-engine.ts';
import type { DhModule } from '../src/deephaven-live.ts';
import { deephavenApi } from '../src/doors/deephaven-api.ts';
import { QueryError } from '../src/engine.ts';
import { pureType, type Plan } from '../src/relation-type.ts';
import {
  BATCH, DO_GET, plannedOverBase, plannedRead, PUBLISH, publishOf, server, ticketOf, type PlannedRead,
} from './deephaven-stand-in.ts';
import { unplanned } from './unplanned.ts';

const SERVER = { url: 'https://dh', signIn: { type: 'psk', token: 'k' } };
/** The stand-in library's name for a connection's end: its own, not the real library's, so that the live reader is seen
 *  to read it from the library (PR #350's audit, S2). */
const DISCONNECT = 'stand-in-disconnect';

/** A protobuf varint. */
function varint(n: number): number[] {
  const out: number[] = [];
  do {
    out.push((n & 0x7f) | (n > 0x7f ? 0x80 : 0));
    n >>>= 7;
  } while (n > 0);
  return out;
}

/** An Arrow message's body length, read from its header (a flatbuffer `Message`: its fourth field). */
function bodyLength(header: Uint8Array): number {
  const view = new DataView(header.buffer, header.byteOffset, header.byteLength);
  const table = view.getUint32(0, true);
  const vtable = table - view.getInt32(table, true);
  const slot = 4 + 3 * 2;
  const at = slot < view.getUint16(vtable, true) ? view.getUint16(vtable + slot, true) : 0;
  return at === 0 ? 0 : Number(view.getBigInt64(table + at, true));
}

/** An Arrow IPC stream as Arrow Flight's `FlightData` messages, one an Arrow message: its header (field 2) and its
 *  body (field 1000), as a server answers a read of rows. */
function flightData(stream: Uint8Array): Uint8Array[] {
  const out: Uint8Array[] = [];
  const view = new DataView(stream.buffer, stream.byteOffset, stream.byteLength);
  for (let at = 0; at + 8 <= stream.length;) {
    const length = view.getInt32(at + 4, true);
    if (length === 0) break;
    const header = stream.subarray(at + 8, at + 8 + length);
    const body = stream.subarray(at + 8 + length, at + 8 + length + bodyLength(header));
    out.push(Uint8Array.from([...varint((2 << 3) | 2), ...varint(header.length), ...header,
      ...varint((1000 << 3) | 2), ...varint(body.length), ...body]));
    at += 8 + length + body.length;
  }
  return out;
}

/** The rows the stand-in server answers a read with: the plan's two columns, as a server writes a long and a String. */
const SERVED = flightData(tableToIPC(new Table({
  id: vectorFromArray([1n, 2n, 3n], new Int64()),
  desk: vectorFromArray(['FX', 'FX', 'FX'], new Utf8()),
}), 'stream'));

/** The rows a read of an answer over the base is answered with: its three columns, a long, a String and a Boolean. */
const SERVED_OVER_BASE = flightData(tableToIPC(new Table({
  id: vectorFromArray([1n, 2n], new Int64()),
  desk: vectorFromArray(['FX', 'FX'], new Utf8()),
  big: vectorFromArray([true, false], new Bool()),
}), 'stream'));

/** A listener of the library's: handed an event whose detail is its own to read (a subscription's its rows, a
 *  connection's none), so typed here by what every one of them takes. */
type Listener = (e: { readonly detail: never }) => void;

/** What the library's objects share: listeners by an event's name. */
class Listened {
  readonly listeners = new Map<string, Listener[]>();

  addEventListener(name: string, listener: Listener): () => void {
    this.listeners.set(name, [...(this.listeners.get(name) ?? []), listener]);
    return () => { /* not taken off here */ };
  }

  say(name: string, detail: unknown): void {
    for (const l of this.listeners.get(name) ?? []) (l as (e: { readonly detail: unknown }) => void)({ detail });
  }
}

/** A viewport's rows, as the stand-in's `RangeSet.ofRange` names them. */
interface Range {
  readonly size: number;
  readonly first: number;
  readonly last: number;
}

/** A table's own viewport, as the stand-in library opened it: its rows, how many columns, and how many times its
 *  handle closed it. */
interface OwnViewport {
  readonly first: number;
  readonly last: number;
  readonly columns: number;
  closes: number;
}

/** A table the stand-in library opened: the size it says, the server's word on it and its own viewport's (`served`,
 *  `viewed`), and its own viewport (null until asked). */
type OpenedTable = Listened & {
  readonly size: number;
  served: number;
  viewed: number | null;
  readonly viewport: OwnViewport | null;
};

/** A subscription the stand-in library made: the published name it follows, its viewport's rows (null: every row),
 *  the table it is of, and whether it was closed. */
class Subscription extends Listened {
  closed = false;
  readonly name: string;
  range: Range | null;
  readonly table: OpenedTable;

  constructor(name: string, range: Range | null, table: OpenedTable) {
    super();
    this.name = name;
    this.range = range;
    this.table = table;
  }

  update(options: { readonly rows: { readonly size: number } }): void {
    this.range = options.rows as Range;
  }

  close(): void {
    this.closed = true;
  }
}

/** The library's long: a wrapper whose text is its exact digits. */
const long = (n: bigint): { toString(): string } => ({ toString: () => String(n) });

/**
 * A stand-in for Deephaven's JS library: what the live reader names of it and no more. It keeps who signed in, every
 * shared name opened, every subscription made and every connection; a test says an update (`tick`) with the rows the
 * library would hand over -- a long its wrapper, a String its text.
 */
function library() {
  const signedIn: { readonly type: string; readonly token: string }[] = [];
  const opened: string[] = [];
  const subscriptions: Subscription[] = [];
  const connections: Connection[] = [];
  /** `fetched`: the size the next fetch reads, where it reads a table mid-cycle (null: the table's). */
  const state = { disconnected: 0, size: 0, fetched: null as number | null, refused: null as Error | null };
  const columns = [{ name: 'id' }, { name: 'desk' }];

  /** A published table opened by its name (`viewport`, its own viewport: null until asked). The size it says is
   *  the library's as measured on the real server (2026-12-20, Deephaven 43.1, the board's reopens): its own
   *  viewport's word while that viewport is open and has said one, else the server's -- the size its fetch read, then
   *  each of the server's size messages -- so a viewport closed leaves it saying a fetch's mid-cycle size until the
   *  server's next. */
  class Shared extends Listened {
    readonly columns = columns;
    readonly name: string;
    served: number;
    viewed: number | null = null;
    viewport: OwnViewport | null = null;

    constructor(name: string) {
      super();
      this.name = name;
      this.served = state.fetched ?? state.size;
      state.fetched = null;
    }

    get size(): number {
      return this.viewport !== null && this.viewport.closes === 0 && this.viewed !== null ? this.viewed : this.served;
    }

    createSubscription(): Subscription {
      const s = new Subscription(this.name, null, this);
      subscriptions.push(s);
      return s;
    }

    createViewportSubscription(options: { readonly rows: { readonly size: number } }): Subscription {
      const s = new Subscription(this.name, options.rows as Range, this);
      subscriptions.push(s);
      return s;
    }

    setViewport(first: number, last: number, viewed: readonly unknown[]): { close(): void } {
      const viewport: OwnViewport = { first, last, columns: viewed.length, closes: 0 };
      this.viewport = viewport;
      return { close: () => { viewport.closes += 1; } };
    }

    nextEvent(name: string): Promise<unknown> {
      if (state.refused !== null) return Promise.reject(state.refused);
      return new Promise((resolve) => { this.addEventListener(name, resolve); });
    }

    close(): void { /* its subscription's close is the one read */ }
  }

  /** The library's connection: its end is said to its listeners (`say(DISCONNECT, ...)`), and each table the server
   *  came to hold by a name of its own to those told of them (`holds`). */
  class Connection extends Listened {
    readonly #told: ((changes: { readonly created: readonly { readonly name: string }[] }) => void)[] = [];

    getSharedObject(name: string): Promise<Shared> {
      opened.push(name);
      return Promise.resolve(new Shared(name));
    }

    subscribeToFieldUpdates(listener: (changes: { readonly created: readonly { readonly name: string }[] }) => void): () => void {
      this.#told.push(listener);
      return () => { /* not taken off here */ };
    }

    holds(...names: readonly string[]): void {
      for (const told of this.#told) told({ created: names.map((name) => ({ name })) });
    }
  }

  const module: DhModule = {
    CoreClient: class {
      login(credentials: { readonly type: string; readonly token: string }): Promise<void> {
        signedIn.push(credentials);
        return Promise.resolve();
      }

      getAsIdeConnection(): Promise<Connection> {
        const connection = new Connection();
        connections.push(connection);
        return Promise.resolve(connection);
      }

      disconnect(): void {
        state.disconnected++;
      }
    },
    Table: { EVENT_UPDATED: 'updated', EVENT_REQUEST_FAILED: 'requestfailed', EVENT_SIZECHANGED: 'sizechanged' },
    RangeSet: { ofRange: (first: number, last: number): Range => ({ size: last - first + 1, first, last }) },
    IdeConnection: { EVENT_DISCONNECT: DISCONNECT },
  };
  /** The rows `s` says (each an id and a desk), a viewport's from `offset`. */
  const say = (s: Subscription, rows: readonly (readonly [bigint, string])[], offset = 0): void => {
    const handed = rows.map((r) => ({ get: (c: { readonly name: string }) => (c.name === 'id' ? long(r[0]) : r[1]) }));
    s.say('updated', s.range === null ? { rows: handed } : { rows: handed, offset });
  };
  /** An update cycle as `s`'s table's own viewport says it: the table's size, `total`, set and said, then the update.
   *  A viewport closed says nothing more. */
  const sized = (s: Subscription, total: number): void => {
    if (s.table.viewport === null || s.table.viewport.closes > 0) return;
    state.size = total;
    s.table.viewed = total;
    s.table.say('sizechanged', total);
    s.table.say('updated', { rows: [] });
  };
  /** The server's size message for `s`'s table: its size, `total`, as an update cycle left it, set and said. */
  const served = (s: Subscription, total: number): void => {
    state.size = total;
    s.table.served = total;
    s.table.say('sizechanged', total);
  };
  /** An update of `s`: `rows`, a viewport's from `offset` in a table of `total` -- its size first, by the table's own
   *  viewport while that is open, else by the server's size message. */
  const tick = (s: Subscription, rows: readonly (readonly [bigint, string])[], offset = 0,
    total = rows.length): void => {
    if (s.range !== null) {
      if (s.table.viewport !== null && s.table.viewport.closes === 0) sized(s, total);
      else served(s, total);
    }
    say(s, rows, offset);
  };
  /** The next fetch reads the table mid-cycle: `size` its rows, as such a fetch says. */
  const fetchedMidCycle = (size: number): void => { state.fetched = size; };
  /** The library refuses the wait for a table's next update: `e`, as a library that times it out would. */
  const refuseSize = (e: Error): void => { state.refused = e; };
  return { module, signedIn, opened, subscriptions, connections, tick, say, sized, served, fetchedMidCycle, refuseSize,
    disconnected: () => state.disconnected };
}

/** Until `met`: the engine's steps are promises of the stand-ins', settled within a few turns of the loop. */
async function until(met: () => boolean, what: string): Promise<void> {
  for (let i = 0; i < 200; i++) {
    if (met()) return;
    await new Promise((resolve) => { setTimeout(resolve, 1); });
  }
  assert.fail(`never: ${what}`);
}

describe('a Deephaven server as the tab\'s engine', () => {
  let read: PlannedRead;
  let plan: Plan;
  before(async () => {
    read = await plannedRead();
    // the plan as a host reads it: the planner's own text (typed here by the test), its columns and its request
    plan = { sql: unplanned(read.text), columns: read.columns.map((c) => ({ name: c.name, type: pureType(c.type) })),
      request: read.carried };
    assert.deepEqual(plan.columns, [{ name: 'id', type: 'Integer' }, { name: 'desk', type: 'String' }]);
  });

  const count = (sent: readonly { readonly method: string }[], method: string): number =>
    sent.filter((r) => r.method === method).length;

  it('reads a plan\'s rows from the server, typed by the plan, and refuses SQL text', async () => {
    const { sent, fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      const rows = await engine.execute(plan, 1);
      assert.deepEqual(rows.columns, [
        { name: 'id', type: 'Integer', values: [1, 2, 3] },
        { name: 'desk', type: 'String', values: ['FX', 'FX', 'FX'] },
      ]);
      assert.equal(rows.rowCount, 3);
      assert.equal(rows.epoch, 1);
      assert.deepEqual(rows.receipt, { plane: 'warehouse', where: 'the Deephaven server at dh' });
      assert.equal(count(sent, BATCH), 1);
      assert.equal(count(sent, DO_GET), 1);
      const answers = read.request.answers;
      assert.deepEqual(engine.counts, { queries: 1, planned: answers, sent: answers, fetched: 1, live: 0, following: 0,
        remade: 0, kept: 1, made: 1, bases: 0, reads: 0, reconnects: 0 });
      // the same plan again, no view followed: its table is the session's (nothing made), its rows read again
      await engine.execute(plan, 2);
      assert.equal(count(sent, BATCH), 1);
      assert.equal(count(sent, DO_GET), 2);
      assert.deepEqual({ ...engine.counts }, { queries: 2, planned: 2 * answers, sent: answers, fetched: 2, live: 0,
        following: 0, remade: 0, kept: 1, made: 1, bases: 0, reads: 0, reconnects: 0 });
      // a Deephaven server runs plans: SQL text is refused by name, and nothing is sent
      const before = sent.length;
      await assert.rejects(engine.run('select 1'), (e: unknown) => e instanceof QueryError
        && /runs a planned query, not SQL text/.test(e.message));
      assert.equal(sent.length, before);
      // a plan that carries no request is refused by the session, by name: said as the query's error
      await assert.rejects(engine.execute({ sql: plan.sql, columns: plan.columns }, 3), (e: unknown) =>
        e instanceof QueryError
          && /sends a statement's request, and this plan's statement carries\s+none/.test(e.message));
    } finally {
      await engine.close();
    }
  });

  it('follows a view: its result published by the driver\'s own request, opened by that name, then answered live', async () => {
    const { sent, fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      // the library signs in with the person's own credential, once
      await until(() => lib.signedIn.length === 1, 'the live reader signed in');
      assert.deepEqual(lib.signedIn, [SERVER.signIn]);
      const said: LiveEvent[] = [];
      engine.onLive((e) => said.push(e));
      await engine.execute(plan, 1);
      // published as its rows were read (the first view's read), by the driver's own publish request
      assert.equal(count(sent, PUBLISH), 1);
      const following = engine.follow(1);
      await until(() => lib.subscriptions.length === 1, 'the result followed with the library');
      // opened by the name it was published under: lite's prefix and the session's characters, published by
      // Deephaven's PublishRequest of the export whose rows were read
      assert.equal(lib.opened.length, 1);
      assert.match(lib.opened[0]!, /^legend-[0-9a-z]{24}$/);
      const message = sent.find((r) => r.method === PUBLISH)!.message;
      const exportId = new DataView(message.buffer, message.byteOffset + 5, 4).getInt32(0, true);
      assert.deepEqual(message, publishOf(exportId, lib.opened[0]!));
      assert.deepEqual(sent.find((r) => r.method === DO_GET)!.message, ticketOf(exportId));
      assert.equal(count(sent, PUBLISH), 1, 'an export is published once');
      // the view is followed once its first rows are in the page
      let followed = false;
      void following.then(() => { followed = true; });
      await new Promise((resolve) => { setTimeout(resolve, 5); });
      assert.equal(followed, false);
      lib.tick(lib.subscriptions[0]!, [[1n, 'FX'], [2n, 'FX'], [9007199254740993n, 'FX']]);
      await following;
      assert.equal(engine.counts.following, 1);
      // read again: answered from its live rows -- nothing sent, no row fetched -- each value as values.ts writes it
      const before = sent.length;
      const live = await engine.execute(plan, 2);
      assert.equal(sent.length, before);
      assert.deepEqual(live.columns, [
        { name: 'id', type: 'Integer', values: [1, 2, 9007199254740993n] },
        { name: 'desk', type: 'String', values: ['FX', 'FX', 'FX'] },
      ]);
      assert.equal(live.epoch, 2);
      assert.equal(live.elapsedMs, 0);
      assert.equal(engine.counts.live, 1);
      assert.equal(engine.counts.fetched, 1);
      // a change on the server: said to the grid, which reads the new rows from the page
      await until(() => said.length === 1, 'the first rows said');
      lib.tick(lib.subscriptions[0]!, [[4n, 'FX']]);
      await until(() => said.length === 2, 'the change said');
      assert.equal(said[1]!.ended, null);
      assert.equal(said[1]!.failed, undefined);
      assert.deepEqual((await engine.execute(plan, 3)).columns[0]!.values, [4]);
      assert.equal(sent.length, before);
      // a view that no longer reads the result lets it go: its subscription closed, its rows read from the server again
      await engine.follow(4);
      assert.equal(lib.subscriptions[0]!.closed, true);
      assert.equal(engine.counts.following, 0);
    } finally {
      await engine.close();
    }
    assert.equal(lib.disconnected(), 1);
  });

  it('runs a plan of steps whole: a base made once for two grids, counted, and a grid not shown warmed', async () => {
    const fx = await plannedOverBase('FX');
    const eq = await plannedOverBase('EQ');
    const typed = (q: typeof fx): Plan => ({ sql: unplanned(q.text),
      columns: q.columns.map((c) => ({ name: c.name, type: pureType(c.type) })), request: q.carried, steps: q.steps });
    // the batches answered in the order the engine sends them: the base, warmed; then each grid's answer
    const order = [fx.base, fx.request, eq.request];
    const { sent, fetcher } = server(() => order.shift()!, { rows: SERVED_OVER_BASE });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      // a grid not shown yet: its first view's base made, its answer neither sent nor read
      await engine.warm(typed(fx));
      assert.equal(count(sent, BATCH), 1);
      assert.equal(count(sent, DO_GET), 0);
      // two grids over the base: each answer sent alone, reading the base the session holds
      const [a, b] = [engine.reader(), engine.reader()];
      assert.deepEqual((await a.execute(typed(fx), 1)).columns.map((c) => c.name), ['id', 'desk', 'big']);
      await b.execute(typed(eq), 1);
      assert.equal(count(sent, BATCH), 3);
      assert.equal(count(sent, DO_GET), 2);
      const c = engine.counts;
      assert.deepEqual([c.made, c.bases, c.reads, c.remade, c.queries, c.fetched], [3, 1, 2, 0, 2, 2]);
      // each query's operations its steps' and its answer's; those sent its answer's alone, the base made ahead
      assert.equal(c.planned, 2 * fx.base.answers + fx.request.answers + eq.request.answers);
      assert.equal(c.sent, fx.request.answers + eq.request.answers);
      // signed in again: the old session's counts kept, the new one's added to them
      await engine.reconnect();
      const again = engine.counts;
      assert.deepEqual([again.made, again.bases, again.reads, again.remade, again.kept], [3, 1, 2, 0, 0]);
    } finally {
      await engine.close();
    }
  });

  it('follows each grid\'s own view, a result two grids read by one subscription', async () => {
    const { fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      const [a, b] = [engine.reader(), engine.reader()];
      const said = { a: 0, b: 0 };
      a.onLive(() => said.a++);
      b.onLive(() => said.b++);
      await a.execute(plan, 1);
      const following = a.follow(1);
      await until(() => lib.subscriptions.length === 1, 'the first grid\'s view followed');
      lib.tick(lib.subscriptions[0]!, [[1n, 'FX']]);
      await following;
      // the second grid reads it: answered from the rows the first follows, and followed by the same subscription
      assert.deepEqual((await b.execute(plan, 1)).columns[0]!.values, [1]);
      await b.follow(1);
      assert.equal(lib.subscriptions.length, 1);
      assert.equal(engine.counts.following, 1);
      lib.tick(lib.subscriptions[0]!, [[2n, 'FX']]);
      await until(() => said.a >= 1 && said.b >= 1, 'the change said to both grids');
      // the first grid's next view reads it no more: the second still does, so it stays followed
      await a.follow(2);
      assert.equal(lib.subscriptions[0]!.closed, false);
      assert.equal(engine.counts.following, 1);
      await b.close();
      assert.equal(lib.subscriptions[0]!.closed, true);
      assert.equal(engine.counts.following, 0);
    } finally {
      await engine.close();
    }
  });

  it('follows a window of a result by a viewport, and moves it', async () => {
    const { sent, fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      const first = engine.executeWindow(plan, 1, { offset: 0, count: 2 });
      await until(() => lib.subscriptions.length === 1, 'the window followed with the library');
      assert.deepEqual({ first: lib.subscriptions[0]!.range!.first, last: lib.subscriptions[0]!.range!.last },
        { first: 0, last: 1 });
      lib.tick(lib.subscriptions[0]!, [[1n, 'FX'], [2n, 'FX']], 0, 5);
      const window = await first;
      assert.equal(window.offset, 0);
      assert.equal(window.total, 5);
      assert.deepEqual(window.rows.columns[0]!.values, [1, 2]);
      // the result made on the server and kept there: no row read by a fetch
      assert.equal(count(sent, BATCH), 1);
      assert.equal(count(sent, DO_GET), 0);
      assert.equal(engine.counts.fetched, 0);
      assert.equal(engine.counts.following, 1);
      // another window: the viewport moved, answered when the server has sent its rows
      const next = engine.executeWindow(plan, 1, { offset: 2, count: 2 });
      await until(() => lib.subscriptions[0]!.range!.first === 2, 'the viewport moved');
      assert.equal(lib.subscriptions[0]!.range!.last, 3);
      lib.tick(lib.subscriptions[0]!, [[3n, 'FX'], [4n, 'FX']], 2, 5);
      const moved = await next;
      assert.equal(moved.offset, 2);
      assert.deepEqual(moved.rows.columns[0]!.values, [3, 4]);
      assert.equal(lib.subscriptions.length, 1);
      assert.equal(count(sent, BATCH), 1);
    } finally {
      await engine.close();
    }
    assert.equal(lib.subscriptions[0]!.closed, true);
  });

  it('shows a window\'s first view with the table\'s size as an update cycle left it, not as a fetch mid-cycle read it', async () => {
    // the board's reopen on Deephaven 43.1 (2026-12-20): the fetch said 65,201 of 100,000 rows, the viewport's first
    // rows came before the next cycle's size message, and the first view said 65,201
    const { fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      lib.fetchedMidCycle(3);
      let shown = false;
      const first = engine.executeWindow(plan, 1, { offset: 0, count: 2 });
      void first.then(() => { shown = true; }, () => undefined);
      await until(() => lib.subscriptions.length === 1, 'the window followed with the library');
      const s = lib.subscriptions[0]!;
      // the table's own viewport asked, one row and no column: its updates set the size
      assert.deepEqual(s.table.viewport, { first: 0, last: 0, columns: 0, closes: 0 });
      assert.equal(s.table.size, 3);
      // the window's rows before the table's own viewport has said a cycle: held, not shown with the fetch's 3
      lib.say(s, [[1n, 'FX'], [2n, 'FX']], 0);
      for (let i = 0; i < 5; i++) await new Promise((resolve) => { setTimeout(resolve, 1); });
      assert.equal(shown, false);
      // the cycle said: the first view, its rows and the table's 5; the table's own viewport open for its next update
      lib.sized(s, 5);
      const window = await first;
      assert.equal(window.offset, 0);
      assert.equal(window.total, 5);
      assert.deepEqual(window.rows.columns[0]!.values, [1, 2]);
      assert.equal(s.table.viewport!.closes, 0);
    } finally {
      await engine.close();
    }
  });

  it('keeps a window\'s size as the table\'s own viewport said it, where its close leaves the table saying a fetch\'s mid-cycle size', async () => {
    // the board's reopen after #387 (2026-12-20: PR #395's CI, 52,406 of 100,000; here, 6 reopens of 150 on two cores):
    // the table's own viewport said 100,000 and was closed at that update, and the library's size was the fetch's
    // mid-cycle one again until the server's next size message, which came after the window's first rows
    const { fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      lib.fetchedMidCycle(3);
      const window = { offset: 0, count: 2 };
      const first = engine.executeWindow(plan, 1, window);
      await until(() => lib.subscriptions.length === 1, 'the window followed with the library');
      const s = lib.subscriptions[0]!;
      const rows: readonly (readonly [bigint, string])[] = [[1n, 'FX'], [2n, 'FX']];
      /** The window's size as the engine answers it, once the rows said have been read. */
      const total = async (): Promise<number> => {
        for (let i = 0; i < 5; i++) await new Promise((resolve) => { setTimeout(resolve, 1); });
        return (await engine.executeWindow(plan, 1, window)).total;
      };
      // the cycle said by the table's own viewport, then the window's rows: the first view says the table's 5
      lib.sized(s, 5);
      lib.say(s, rows, 0);
      assert.equal((await first).total, 5);
      // its next update, of a cycle the server ended since the fetch: the table's own viewport closed there, and the
      // table says the fetch's 3 again
      lib.sized(s, 5);
      assert.equal(s.table.viewport!.closes, 1);
      assert.equal(s.table.size, 3);
      // a tick's rows before the server's size message: the size the table's own viewport said last
      lib.say(s, rows, 0);
      assert.equal(await total(), 5);
      // the server's size messages from then on: the table's size as each says it
      lib.served(s, 5);
      lib.say(s, rows, 0);
      assert.equal(await total(), 5);
      lib.tick(s, rows, 0, 7);
      assert.equal(await total(), 7);
    } finally {
      await engine.close();
    }
  });

  it('closes the table\'s own viewport at its second update, not its first: the first can be a cycle older than the fetch', async () => {
    // a table emptied in the cycle its fetch read it in: the fetch read 0, mid-cycle, and the table's own viewport's
    // first update, made of the cycle before, said 2; the cycle ended with none, as the server had said, so the server
    // says no more. The first update's word kept, the window would say 2 of a table of none
    const { fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      lib.fetchedMidCycle(0);
      const window = { offset: 0, count: 2 };
      const first = engine.executeWindow(plan, 1, window);
      await until(() => lib.subscriptions.length === 1, 'the window followed with the library');
      const s = lib.subscriptions[0]!;
      lib.sized(s, 2);
      lib.say(s, [[1n, 'FX'], [2n, 'FX']], 0);
      assert.equal((await first).total, 2);
      // the cycle the fetch read ended: the table's own viewport's second update says none, and it is closed
      lib.sized(s, 0);
      assert.equal(s.table.viewport!.closes, 1);
      lib.say(s, [], 0);
      for (let i = 0; i < 5; i++) await new Promise((resolve) => { setTimeout(resolve, 1); });
      const emptied = await engine.executeWindow(plan, 1, window);
      assert.equal(emptied.total, 0);
      assert.equal(emptied.rows.rowCount, 0);
    } finally {
      await engine.close();
    }
  });

  it('refuses a window whose first view the library will not size', async () => {
    // the wait for the table's own viewport refused (a library that times it out): said, never a view that waits unsaid
    const { fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      lib.refuseSize(new Error('timed out'));
      await assert.rejects(engine.executeWindow(plan, 1, { offset: 0, count: 2 }),
        /the Deephaven server said no size of the table .*timed out/);
      // the table's own viewport closed with the refusal
      assert.equal(lib.subscriptions[0]!.table.viewport!.closes, 1);
    } finally {
      await engine.close();
    }
  });

  it('refuses a window whose table fails while its first view waits for the table\'s own viewport', async () => {
    // the first view waits for the table's own viewport to say a cycle (above): a failure in that wait is said, never a
    // first view that waits unsaid, and the rows held for it show nothing
    const { fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: lib.module });
    try {
      const first = engine.executeWindow(plan, 1, { offset: 0, count: 2 });
      await until(() => lib.subscriptions.length === 1, 'the window followed with the library');
      const s = lib.subscriptions[0]!;
      lib.say(s, [[1n, 'FX'], [2n, 'FX']], 0);
      s.table.say('requestfailed', 'a formula failed');
      await assert.rejects(first, /the Deephaven server failed the table .*a formula failed/);
    } finally {
      await engine.close();
    }
    // its first update never came: the table's own viewport closed with the window
    assert.equal(lib.subscriptions[0]!.table.viewport!.closes, 1);
  });

  it('says the live side ended when the server forgot the session or closed the live connection, and signs in again', async () => {
    const { sent, fetcher } = server(() => read.request, { rows: SERVED });
    let forget = false;
    const forgetful = (async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
      if (forget && String(input).endsWith(BATCH)) {
        return new Response(new Uint8Array(0), { status: 200,
          headers: { 'grpc-status': '16', 'grpc-message': 'no%20session' } });
      }
      return fetcher(input, init);
    }) as typeof fetch;
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: forgetful, refreshMs: 1e9, live: lib.module });
    try {
      const said: LiveEvent[] = [];
      engine.onLive((e) => said.push(e));
      forget = true;
      await assert.rejects(engine.execute(plan, 1),
        (e: unknown) => e instanceof QueryError && /no session/.test(e.message));
      assert.deepEqual(said.map((e) => e.ended), ['the Deephaven server no longer knows this session (no session)']);
      // signed in again: a new session, nothing followed, and the plan made by it
      forget = false;
      const old = engine.session;
      await engine.reconnect();
      assert.notEqual(engine.session, old);
      assert.equal(engine.counts.reconnects, 1);
      assert.equal(engine.counts.following, 0);
      assert.equal((await engine.execute(plan, 2)).rowCount, 3);
      assert.equal(count(sent, BATCH), 1);
      // its view followed: by a new live reader, the old one closed
      const following = engine.follow(2);
      await until(() => lib.subscriptions.length === 1, 'the view followed by the new live reader');
      lib.tick(lib.subscriptions[0]!, [[1n, 'FX']]);
      await following;
      assert.equal(lib.connections.length, 2);
      await until(() => said.length === 2, 'the followed rows said');
      assert.equal(said[1]!.ended, null);
      // the library's connection closed by the server: said as the live side's end
      lib.connections[1]!.say(DISCONNECT, null);
      assert.equal(said[said.length - 1]!.ended, 'the Deephaven server closed the live connection');
      // the live reader the reconnect let go of was closed, and its end is no server gone
      assert.equal(lib.disconnected(), 1);
      const heard = said.length;
      lib.connections[0]!.say(DISCONNECT, null);
      assert.equal(said.length, heard);
    } finally {
      await engine.close();
    }
  });
  it('says a refused query may be asked again once the server holds a table it reads, whichever word comes first', async () => {
    const { fetcher } = server(() => read.request, { rows: SERVED });
    let missing = true;
    let answering: Promise<void> | null = null;
    const without = (async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
      if (missing && String(input).endsWith(BATCH)) {
        await answering;
        return new Response(new Uint8Array(0), { status: 200, headers: { 'grpc-status': '5', 'grpc-message': 'not%20found' } });
      }
      return fetcher(input, init);
    }) as typeof fetch;
    const lib = library();
    const engine = await DeephavenEngine.open(SERVER, { fetch: without, refreshMs: 1e9, live: lib.module });
    try {
      const said: LiveEvent[] = [];
      engine.onLive((e) => said.push(e));
      const other: LiveEvent[] = [];
      engine.reader().onLive((e) => other.push(e));
      await until(() => lib.connections.length === 1, 'the live reader opened with the engine');
      const refused = (epoch: number): Promise<void> => assert.rejects(engine.execute(plan, epoch), /not found/);
      await refused(1);
      // a table it does not read, then the one it does: said once, to the reader refused alone
      lib.connections[0]!.holds('elsewhere');
      assert.equal(said.length, 0);
      lib.connections[0]!.holds('elsewhere', 'trades');
      lib.connections[0]!.holds('trades');
      assert.deepEqual(said.map((e) => [e.ended, e.held]), [[null, true]]);
      // the server's word overtakes its refusals: said at the first of them, once for two queries asked together
      let answer!: () => void;
      answering = new Promise((resolve) => { answer = resolve; });
      const both = [refused(2), refused(2)];
      lib.connections[0]!.holds('trades');
      assert.equal(said.length, 1);
      answer();
      await Promise.all(both);
      assert.equal(said.length, 2);
      // signed in again, nothing followed: the new connection's word is heard, the old one's no more
      await refused(3);
      await engine.reconnect();
      await until(() => lib.connections.length === 2, 'the live reader opened with the new session');
      await refused(4);
      lib.connections[0]!.holds('trades');
      assert.equal(said.length, 2);
      lib.connections[1]!.holds('trades');
      assert.equal(said.length, 3);
      missing = false;
      assert.equal((await engine.execute(plan, 5)).rowCount, 3);
      assert.deepEqual(other, []);
    } finally {
      await engine.close();
    }
  });
  it("refuses a live read where the server's library cannot be loaded, or names no end of a connection", async () => {
    // a library the tab could not load from /jsapi/dh-core.js (the design: refused by name, never another reader):
    // here a URL nothing serves, Node's own refusal of it standing for the browser's failed fetch
    await assert.rejects(deephavenApi('http://127.0.0.1:9'), (e: unknown) => e instanceof Error
      && e.message.startsWith('could not load the JS library of the Deephaven server at http://127.0.0.1:9 '
        + '(/jsapi/dh-core.js)'));
    // a library that names no end of a connection: refused before it signs in, said by the follow that needs it
    const { fetcher } = server(() => read.request, { rows: SERVED });
    const lib = library();
    const { IdeConnection: _, ...nameless } = lib.module;
    const engine = await DeephavenEngine.open(SERVER, { fetch: fetcher, refreshMs: 1e9, live: nameless as DhModule });
    try {
      await engine.execute(plan, 1);
      await assert.rejects(engine.follow(1), /names no end of a connection \(IdeConnection\.EVENT_DISCONNECT\)/);
      assert.deepEqual(lib.signedIn, []);
    } finally {
      await engine.close();
    }
  });
});
