// THE TAB'S LIVE READER (docs/DEEPHAVEN_PLAN_2026_10_22.md DH21, DH24): the rows of a table the tab published
// (deephaven.ts), opened by its shared name with the JS library the Deephaven server itself serves (`/jsapi/dh-core.js`,
// loaded at run time from the person's own server, never bundled: it is under the Deephaven Community License, DH11),
// every row of it, as each update cycle changes them. The library's session is its own: it signs in with the same
// credential, and opens what the sender's session published.

import type { DeephavenServer } from './deephaven.ts';
import type { ResultWindow } from './engine.ts';

/** The part of Deephaven's JS library the live reader uses, as its own API names it. */
export interface DhModule {
  readonly CoreClient: new (url: string) => DhClient;
  readonly Table: {
    readonly EVENT_UPDATED: string;
    readonly EVENT_REQUEST_FAILED: string;
    readonly EVENT_SIZECHANGED: string;
  };
  readonly RangeSet: { ofRange(first: number, last: number): DhRangeSet };
  readonly IdeConnection: { readonly EVENT_DISCONNECT: string };
}

interface DhRangeSet {
  readonly size: number;
}

interface DhClient {
  login(credentials: { readonly type: string; readonly token: string }): Promise<void>;
  getAsIdeConnection(): Promise<DhIde>;
  disconnect(): void;
}

interface DhColumn {
  readonly name: string;
}

/** A followed table's rows, as one update left them: every row's values, column by column, in the table's order. */
export interface FollowedRows {
  readonly columns: readonly string[];
  readonly values: readonly (readonly unknown[])[];
}

/** A followed table: closed, it stops the updates (the library's session stays, for the engine's other tables). */
export interface Followed {
  close(): void;
}

/** A followed window's rows, as one update left them, where the first of them is in the table, and the table's size. */
export interface WindowRows extends FollowedRows {
  readonly offset: number;
  readonly total: number;
}

/** A followed window of a table: moved, the next update carries the rows the new window shows. */
export interface FollowedWindow extends Followed {
  move(window: ResultWindow): void;
}

interface DhIde {
  getSharedObject(name: string, type: 'Table'): Promise<DhTable>;
  /** Told of the objects the server holds by a name of their own: those there now, then each change to them. */
  subscribeToFieldUpdates(listener: (changes: { readonly created: readonly { readonly name: string }[] }) => void): () => void;
  addEventListener(name: string, listener: (e: unknown) => void): () => void;
}

interface DhTable {
  readonly columns: readonly DhColumn[];
  /** How many rows the table has: while the table's own viewport (`setViewport`) is open, as its last update said;
   *  else as the server said last -- the fetch, then the server's size messages, one each cycle that changed it. */
  readonly size: number;
  createSubscription(options: { readonly columns: readonly DhColumn[]; readonly updateIntervalMs: number }): DhSubscription;
  createViewportSubscription(options: {
    readonly columns: readonly DhColumn[];
    readonly rows: DhRangeSet;
    readonly updateIntervalMs: number;
  }): DhViewportSubscription;
  /** The table's own viewport: its rows `first` to `last`, its `columns`; closed by its handle, or with the table. */
  setViewport(first: number, last: number, columns: readonly DhColumn[], updateIntervalMs: number): { close(): void };
  /** Resolved the next time the table says `name`. */
  nextEvent(name: string): Promise<unknown>;
  addEventListener(name: string, listener: (e: { readonly detail: unknown }) => void): () => void;
  close(): void;
}

/** What the library says when the server fails a request: its text (for a server-side failure, the server's own
 *  reference to what it logged, "Details Logged w/ID '...'"). */
interface DhFailures {
  addEventListener(name: string, listener: (e: { readonly detail: unknown }) => void): () => void;
}

interface DhSubscription extends DhFailures {
  addEventListener(name: string, listener: (e: { readonly detail: { readonly rows: readonly DhRow[] } }) => void): () => void;
  close(): void;
}

/** The library's viewport subscription: an update's rows are the window's, `offset` the first one's place. */
interface DhViewportSubscription extends DhFailures {
  addEventListener(name: string,
    listener: (e: { readonly detail: { readonly offset: number; readonly rows: readonly DhRow[] } }) => void): () => void;
  update(options: { readonly rows: DhRangeSet; readonly columns: readonly DhColumn[] }): void;
  close(): void;
}

interface DhRow {
  get(column: DhColumn): unknown;
}

/**
 * THE ENGINE'S LIVE READER (docs/DEEPHAVEN_PLAN_2026_10_22.md DH24): Deephaven's JS library, loaded from the server and
 * signed in once, following the tables the engine's session published -- each by a subscription to every row (a grid
 * level's result is small: the row cap bounds it), its rows handed over on every update, as soon as the server has one
 * (`intervalMs`, 10: measured, a viewport or full subscription asked every 10 ms sees an update cycle's change 7 to 10
 * ms after it, where one asked at the 100 ms cycle waits up to the cycle again). `onEnded` is told when the library's
 * connection ends (the server went away).
 */
export class LiveClient {
  readonly #dh: DhModule;
  readonly #client: DhClient;
  readonly #ide: DhIde;

  private constructor(dh: DhModule, client: DhClient, ide: DhIde) {
    this.#dh = dh;
    this.#client = client;
    this.#ide = ide;
  }

  /** Signs in to `server` with the person's own credential, through `library` -- Deephaven's JS library, loaded from the
   *  server by its door (doors/deephaven-api.ts: never bundled, DH11; a run module takes the loaded object, never a
   *  loader, C5-T). `onHeld` is told the names the server holds tables by: those there now, then each as it is made. */
  static async open(server: DeephavenServer, onEnded: (why: string) => void, library: DhModule | Promise<DhModule>,
    onHeld: (names: readonly string[]) => void = () => { /* a caller that reads what is there */ }): Promise<LiveClient> {
    const dh = await library;
    // the event the library says a connection's end by, read from it and never guessed: a name it does not have would
    // be listened to in vain, and the grids would stop without a word (PR #350's audit, S2)
    const disconnect: unknown = (dh as { readonly IdeConnection?: { readonly EVENT_DISCONNECT?: unknown } })
      .IdeConnection?.EVENT_DISCONNECT;
    if (typeof disconnect !== 'string') {
      throw new Error("the Deephaven server's JS library names no end of a connection "
        + '(IdeConnection.EVENT_DISCONNECT), so the tab cannot follow a result on it');
    }
    const client = new dh.CoreClient(server.url);
    try {
      await client.login({ type: server.signIn.type, token: server.signIn.token });
      const ide = await client.getAsIdeConnection();
      const live = new LiveClient(dh, client, ide);
      ide.addEventListener(disconnect, () => onEnded('the Deephaven server closed the live connection'));
      ide.subscribeToFieldUpdates((changes) => { if (changes.created.length > 0) onHeld(changes.created.map((c) => c.name)); });
      return live;
    } catch (e) {
      client.disconnect();
      throw e;
    }
  }

  /** Follows the published table `name`: `onRows` with every row at each update (the first: the rows as they are);
   *  `onFailed` once if the server fails it (`failures`). */
  async follow(name: string, onRows: (rows: FollowedRows) => void, onFailed: (error: Error) => void,
    intervalMs = 10): Promise<Followed> {
    const table = await this.#ide.getSharedObject(name, 'Table');
    const columns = table.columns;
    const names = columns.map((c) => c.name);
    const subscription = table.createSubscription({ columns, updateIntervalMs: intervalMs });
    this.#failures(name, [table, subscription], onFailed);
    subscription.addEventListener(this.#dh.Table.EVENT_UPDATED, (e) => {
      const rows = e.detail.rows;
      onRows({ columns: names, values: columns.map((c) => rows.map((r) => r.get(c))) });
    });
    return {
      close: () => {
        subscription.close();
        table.close();
      },
    };
  }

  /**
   * Follows a WINDOW of the published table `name` (a viewport, docs/DEEPHAVEN_PLAN_2026_10_22.md V1): `onRows` with the
   * window's rows at each update, where the first of them is in the table and how many rows the table has -- the
   * server sends the window's rows only, so an update costs what a grid shows, whatever the table's size. `move`
   * changes the window; the next update carries the new one's rows. An update the library sends without its place or
   * the table's size is `onFailed`, never read as a window it is not.
   *
   * THE SIZE (2026-12-20, Deephaven 43.1): a fetch can read the table's size in the middle of the server's update
   * cycle, so a ticking table says part of its rows (the board's reopen: 65,201 of 100,000; a heavy sort fetched 600
   * times: 0, 33 times) until its next cycle's size message; the viewport subscription says no size of its own, and its
   * first rows came before that message twice in those 33. The table's own viewport (`setViewport`), one row and no
   * column, sets `size` as an update cycle left it before its first update is said (all 33), so the window's rows wait
   * for that update; the rows still come by the viewport subscription, a list column's values as lists. Deephaven 43.3
   * the same (its subscription's first rows before the size message in 3 of 35 partial fetches), though its docs mark
   * `setViewport` deprecated ("Use createViewportSubscription instead") and say a viewport subscription keeps `size`:
   * kept on the user's word (2026-12-20, "Ok") until a server version whose subscription alone keeps it, retested at
   * each version (tools/deephaven/deephaven.bzl).
   *
   * ITS CLOSE (2026-12-20, the board's reopen on PR #395's CI: 52,406 of 100,000): kept open, the desk's followed
   * tables' own viewports, about 25, overloaded the server (PR #387's CI), so it is closed; but `size` is its word only
   * while it is open: closed, it is the server's again, which after a mid-cycle fetch stays the fetch's until the
   * server's next size message. Closed at its first update, as #387 had it, 6 of the board's 150 reopens on two cores
   * (8 of 153 fetches mid-cycle) showed the fetch's size, that message coming 50 to 250 ms after the close: the first
   * update is sent at once (Deephaven's docs: a new subscription "immediately, without waiting"), before the server's
   * message for the cycle the fetch read. Its second update is of a cycle the server ended since, so the viewport is
   * closed there, its word then kept as the size until the server says one (a `sizechanged` since the close); from then
   * on `size` is the server's, as its size messages leave it (a table growing and one shrinking a row each 200 ms, read
   * 30 ms after each of 39 updates over 4 s: never behind, #387). Two limits (PR #401's audit): a table that never
   * sends a second update (a static one, or perhaps one whose cycles only modify rows, which a viewport of no columns
   * may not hear) keeps its own viewport open until the window closes, the state that overloaded the desk at about 25
   * (#401's desk run showed no such load: Options drawn in 24.6 s, the night before 23.6 s); and the kept size goes
   * only at a `sizechanged`, this method's one sign that the server has said a size since the close: until one comes,
   * the window shows the kept size, whatever the table's size is by then.
   */
  async followWindow(name: string, window: ResultWindow, onRows: (rows: WindowRows) => void,
    onFailed: (error: Error) => void, intervalMs = 10): Promise<FollowedWindow> {
    const table = await this.#ide.getSharedObject(name, 'Table');
    const columns = table.columns;
    const names = columns.map((c) => c.name);
    const range = (w: ResultWindow): DhRangeSet => this.#dh.RangeSet.ofRange(w.offset, w.offset + Math.max(1, w.count) - 1);
    const subscription = table.createViewportSubscription({ columns, rows: range(window), updateIntervalMs: intervalMs });
    const sized = table.nextEvent(this.#dh.Table.EVENT_UPDATED);
    let own: { close(): void } | null = table.setViewport(0, 0, [], intervalMs);
    /** The size the table's own viewport said at its close, until the server says the table's size (ITS CLOSE). */
    let kept: number | null = null;
    const shut = (): void => {
      const closing = own;
      own = null;
      closing?.close();
    };
    // the table's own viewport closed at its second update, its word kept (ITS CLOSE); a size the server says after
    // that close is the table's from then on
    let updates = 0;
    table.addEventListener(this.#dh.Table.EVENT_UPDATED, () => {
      updates += 1;
      if (updates < 2 || own === null) return;
      kept = table.size;
      shut();
    });
    table.addEventListener(this.#dh.Table.EVENT_SIZECHANGED, () => {
      if (own === null) kept = null;
    });
    const fail = this.#failures(name, [table, subscription], onFailed);
    // the wait for the table's own viewport refused (a library that times it out, or ends it with the table) is said once,
    // as a failure is, never a first view that waits unsaid; the rows held before it show nothing, and the viewport,
    // which will say no size, is closed
    const held = sized.then(() => true, (e: unknown) => {
      shut();
      fail(new Error(`the Deephaven server said no size of the table ${name}: ${String(e)}`));
      return false;
    });
    subscription.addEventListener(this.#dh.Table.EVENT_UPDATED, (e) => {
      const { offset, rows } = e.detail;
      const values = columns.map((c) => rows.map((r) => r.get(c)));
      // rows held for the table's first cycle all read its size as that cycle left it: the last of them is the view
      void held.then((isSized) => {
        if (!isSized) return;
        const total = kept ?? table.size;
        if (typeof offset !== 'number' || typeof total !== 'number') {
          onFailed(new Error(`Deephaven's viewport update said no place (${String(offset)}) or no size (${String(total)})`));
          return;
        }
        onRows({ columns: names, values, offset, total });
      });
    });
    return {
      move: (w) => { subscription.update({ rows: range(w), columns }); },
      close: () => {
        // the table's own viewport, if its second update has not come
        shut();
        subscription.close();
        table.close();
      },
    };
  }

  close(): void {
    this.#client.disconnect();
  }

  /** A followed table the server fails -- a row its formula fails on (docs/DEEPHAVEN_TRADER_DEMOS_2026_10_24.md K5: the
   *  platform's runtime error fails the server's snapshot) -- is said once, by the library's `requestfailed` on the table
   *  or its subscription: never a following that waits unsaid for rows that will not come (the library, unheard, only
   *  logs it to the console). The server keeps its reason in its log, under the reference the library hands over. */
  #failures(name: string, sources: readonly DhFailures[], onFailed: (error: Error) => void): (error: Error) => void {
    let said = false;
    const fail = (error: Error): void => {
      if (said) return;
      said = true;
      onFailed(error);
    };
    for (const source of sources) {
      source.addEventListener(this.#dh.Table.EVENT_REQUEST_FAILED, (e) => {
        fail(new Error(`the Deephaven server failed the table ${name}: ${String(e.detail)}`));
      });
    }
    return fail;
  }
}
