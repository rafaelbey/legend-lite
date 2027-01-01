// THE TAB'S DEEPHAVEN SESSION (docs/DEEPHAVEN_PLAN_2026_10_22.md DH21, DH23, as ruled 2026-11-16;
// docs/designs/2026-12-17-deephaven-statement-request.md, amended 2026-12-18): a plan the planner wrote, sent straight
// to a Deephaven server -- no server of legend-lite's in between -- the table its statement makes kept by the session
// for the next plan to read, its rows read back as Arrow, and a result published for the live reader to follow
// (deephaven-live.ts). A runtime sends only the plan's statements; its driver sends its protocol's own messages, which
// decide no answer (docs/TENET_CHARTER.md A3, as amended). A statement is sent as its request (deephaven-requests.ts):
// this writes its session's export ids into the places the plan lists, sends, reads the answers and checks them against
// the declared tables (DH16). Its own messages are written here: it signs in and keeps the session alive, reads a
// result's rows by its export's ticket, publishes a result under a shared name, lets a table go and closes. It never
// reads a statement's text: one statement, one request, and a plan's steps -- the tables its answer reads, a grid's
// base (docs/designs/2026-12-18-deephaven-landing-phase-5.md) -- each a statement of their own, made first, in order.
// It is given no planner, so it can ask none, and it encodes no statement. It chooses only when: a table let go when
// nothing reads it (the keep, a cache bound), and how the caller takes the rows (fetch once, or follow live). Over Deephaven's browser protocol -- gRPC-web: each
// message a 5-byte frame, the status in a trailer frame, over HTTP/2, which a browser speaks only over HTTPS. Every send
// is a run's (run-frame.ts inRun).
//
// On `main` with unit 4 (#348), the browser's session, of phase 2 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md;
// publishing a result for the live reader, a read begun while its table is made, the engine's counts and its signing
// in again when the server forgets a session with phase 3's first unit (the engine and the live reader:
// deephaven-engine.ts, docs/designs/2026-12-18-deephaven-landing-phase-3.md). As the Deephaven line
// (claude/deephaven-3-browser) has it but for what nothing there reads (a kept result's columns, a refresh on demand).
// Its callers: the engine (deephaven-engine.ts), its witness (test/deephaven-session.test.ts) and the real-server
// lanes' pages. A plan's steps, the held tables its answer reads and the counts of each came with phase 5's second unit
// (docs/designs/2026-12-18-deephaven-landing-phase-5.md, approach point 5).

import { made as readAnswer, filled, statementRequest, type StatementRequest } from './deephaven-requests.ts';
import { ipcStream } from './deephaven-ipc.ts';
import { inRun, sending } from './run-frame.ts';
import { measured, timed } from './timeline.ts';

/** How the tab signs in: the person's own credential, never a server's secret (DH21) -- an authentication handler's
 *  name and its token (a test server's pre-shared key: `io.deephaven.authentication.psk.PskAuthenticationHandler`). */
export interface DeephavenSignIn {
  readonly type: string;
  readonly token: string;
}

/** A Deephaven server: its HTTPS origin, and how the tab signs in to it. */
export interface DeephavenServer {
  readonly url: string;
  readonly signIn: DeephavenSignIn;
}

/** What a Deephaven server refused: the call, gRPC's status and the server's own words. */
export class DeephavenRefused extends Error {
  readonly call: string;
  readonly status: number;
  constructor(call: string, status: number, message: string) {
    super(`Deephaven refused ${call} (status ${status}): ${message}`);
    this.name = 'DeephavenRefused';
    this.call = call;
    this.status = status;
  }
}

/**
 * A plan's result, KEPT ALIVE for its reader (DH23): the export the session reads its rows by, pinned until `release`.
 * Released, it goes IDLE, not away: the session keeps a statement's table, to be read again by the next plan that
 * names it -- a grid's base by every query over it, a result by the same query asked again -- and lets idle tables go,
 * the least recently used first, past its `keep`.
 */
export interface KeptResult {
  readonly exportId: number;
  /** The plan's operations, its steps' with its answer's, and those sent to make it: none when the session kept it
   *  alive already. */
  readonly ops: number;
  readonly sent: number;
  release(): void;
}

/** A plan as the session runs it: its answer's request, and the requests of the steps before it -- each a table the
 *  answer reads (relation-type.ts `Plan.steps`) -- carried unread to here. */
export interface SentPlan {
  readonly request?: unknown;
  readonly steps?: readonly unknown[];
}

/** A table the server made otherwise than its store declares (DH16, decided strict): refused by name, never read as if
 *  it held what the store says. */
export class DeephavenMismatch extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'DeephavenMismatch';
  }
}

/** What a session needs of its page: how it fetches (the page's own `fetch`), how often it keeps the session's token
 *  fresh (Deephaven ends a session left unrefreshed; a minute is well inside its five), and how many idle tables it
 *  keeps alive to be read again (128: a grid's last several views; an idle table still ticks on the server, so they
 *  are not free). */
export interface DeephavenSessionOptions {
  readonly fetch?: typeof fetch;
  readonly refreshMs?: number;
  readonly keep?: number;
  /** Told when the server no longer knows the session (gRPC's UNAUTHENTICATED on any call after sign-in: it expired --
   *  a laptop asleep past Deephaven's five minutes -- or the server forgot it): its host signs in again (A1). */
  readonly onForgotten?: (why: string) => void;
}

const CONFIG = 'io.deephaven.proto.backplane.grpc.ConfigService/GetConfigurationConstants';
const BATCH = 'io.deephaven.proto.backplane.grpc.TableService/Batch';
const RELEASE = 'io.deephaven.proto.backplane.grpc.SessionService/Release';
const PUBLISH = 'io.deephaven.proto.backplane.grpc.SessionService/PublishFromTicket';
const CLOSE = 'io.deephaven.proto.backplane.grpc.SessionService/CloseSession';
const DO_GET = 'arrow.flight.protocol.FlightService/DoGet';

/** A table the session keeps alive: its export, how many readers pin it now, and when it was last read (a count). */
interface Kept {
  readonly exportId: number;
  pins: number;
  used: number;
}

/** One session of the tab's on a Deephaven server: the plans it sends, and the results it publishes. */
export class DeephavenSession {
  private readonly server: DeephavenServer;
  private readonly fetcher: typeof fetch;
  private auth: string;
  private nextExport = 1;
  private readonly timer: ReturnType<typeof setInterval>;
  private closed = false;
  private readonly keep: number;
  /** The statements' tables the session keeps, by the identity the planner named each by. */
  private readonly tables = new Map<string, Kept>();
  /** The tables a send of the session's is making now, by identity: another send that reads one waits for it. */
  private readonly making = new Map<string, Promise<void>>();
  private clock = 0;
  /** Every table the session has made, by identity, and how many of them it made again after letting them go. */
  private readonly everMade = new Set<string>();
  private madeAgain = 0;
  /** The tables it made, each a statement sent; of them, the steps of a plan made ahead of its answer (a grid's base),
   *  and the statements that read a table it holds. */
  private madeCount = 0;
  private basesMade = 0;
  private readsSent = 0;
  /** The name each export is published under (`publishKept`), as it is asked: one name an export, for as long as it
   *  lives. */
  private readonly published = new Map<number, Promise<string>>();
  /** The results the session has exported and not let go, made or still being made: the exports it reads and
   *  publishes. */
  private readonly exported = new Set<number>();
  private readonly options: DeephavenSessionOptions;
  /** Signed in (the server answered a token), and the server since answered that it no longer knows the session. */
  private signedIn = false;
  private forgotten = false;

  private constructor(server: DeephavenServer, fetcher: typeof fetch, auth: string, options: DeephavenSessionOptions) {
    this.server = server;
    this.fetcher = fetcher;
    this.auth = auth;
    this.options = options;
    this.keep = options.keep ?? 128;
    this.timer = setInterval(() => {
      inRun("a Deephaven session's refresh", () => this.call(CONFIG, new Uint8Array()))
        .catch(() => { /* the next call reports a session that ended */ });
    }, options.refreshMs ?? 60_000);
  }

  /** Signs in to `server`: its first call carries the credential, and the server answers with the session's token. */
  static async open(server: DeephavenServer, options: DeephavenSessionOptions = {}): Promise<DeephavenSession> {
    // the page's own fetch, called as a function: a method call would bind it to the session ("Illegal invocation")
    const fetcher = options.fetch ?? ((input: RequestInfo | URL, init?: RequestInit) => fetch(input, init));
    const session = new DeephavenSession(server, fetcher, `${server.signIn.type} ${server.signIn.token}`, options);
    try {
      await inRun('a Deephaven sign-in', () => session.call(CONFIG, new Uint8Array()));
      if (!session.auth.startsWith('Bearer ')) {
        throw new DeephavenRefused('sign-in', 16, 'the server answered no session token');
      }
      session.signedIn = true;
    } catch (e) {
      clearInterval(session.timer);
      throw e;
    }
    return session;
  }

  /**
   * `plan`'s result, kept alive (DH23): its statement's table, the one the session holds made already under the
   * request's identity, or made now -- the request sent as the planner wrote it, the session's ids in the places it
   * lists -- and checked against the store tables it declares (DH16); a table another send is making now is waited
   * for, not made twice. A plan whose statement carries no request (one planned for a database sent its text) is
   * refused by name: this session never sends a statement's text. `onSent` is told the result's export as soon as its
   * request is written, before the server has made it: a read of it then waits for it on the server, so a reader asks
   * while it is made (G1).
   *
   * THE WHOLE PLAN (docs/designs/2026-12-18-deephaven-landing-phase-5.md, approach point 5): where its answer is made
   * now, the plan's steps are made first, in order, on this session -- each a table the answer reads, a grid's base,
   * made only if the session does not hold its identity -- and each stays held while the answer is made; each of the
   * answer's reads is then filled with the number the session holds its table under.
   */
  keepAlive(plan: SentPlan, onSent?: (exportId: number) => void): Promise<KeptResult> {
    this.open();
    return inRun('a Deephaven plan', async () => {
      // the requests read here, where they are sent (deephaven-requests.ts): the planner's shape, or refused by name
      const statement = statementRequest(plan.request, "the plan's statement");
      if (statement === undefined) throw new Error("a Deephaven session sends a statement's request, and this plan's statement carries none");
      return this.run(this.steps(plan), statement, onSent);
    });
  }

  /**
   * WARMING (the phase 5 design's approach point 5): `plan`'s steps made, in order, as `keepAlive` makes them -- each
   * table the session does not hold made, then kept as any idle table is -- and its answer neither sent nor read. A
   * grid not shown yet has its first view's base made this way, so the view, once asked, reads what is made.
   */
  warm(plan: SentPlan): Promise<void> {
    this.open();
    return inRun("a Deephaven plan's steps", async () => {
      const held: Kept[] = [];
      try {
        for (const step of this.steps(plan)) held.push((await this.step(step)).table);
      } finally {
        this.unpin(held);
      }
    });
  }

  /** `plan`'s steps, each read as its statement is (deephaven-requests.ts): a step that carries no request refused by
   *  name, never skipped. */
  private steps(plan: SentPlan): readonly StatementRequest[] {
    return (plan.steps ?? []).map((s, i) => {
      const step = statementRequest(s, `the plan's step ${i + 1}`);
      if (step === undefined) throw new Error(`the plan's step ${i + 1} carries no request: a Deephaven session sends none but a request`);
      return step;
    });
  }

  private async run(steps: readonly StatementRequest[], statement: StatementRequest,
    onSent?: (exportId: number) => void): Promise<KeptResult> {
    // pinned by make, until its reader lets it go
    const made = await this.make(statement, onSent, steps);
    const result = made.table;
    let released = false;
    this.letGo();
    return {
      exportId: result.exportId,
      ops: steps.reduce((n, s) => n + s.answers, statement.answers),
      sent: made.sent,
      release: () => {
        if (released) return;
        released = true;
        result.pins--;
        result.used = ++this.clock;
        this.letGo();
      },
    };
  }

  /** A step's table, pinned until the statement that reads it is made: counted a base where the session made it. */
  private async step(step: StatementRequest): Promise<{ readonly table: Kept; readonly sent: number }> {
    const made = await this.make(step);
    if (made.sent > 0) this.basesMade++;
    return made;
  }

  /** `held` let go of by what read them: each read now (the least recently read is let go first), then let go past
   *  `keep` where nothing else pins it. */
  private unpin(held: readonly Kept[]): void {
    for (const t of held) {
      t.pins--;
      t.used = ++this.clock;
    }
    this.letGo();
  }

  /** A statement's table, pinned for its reader: the one the session keeps under its identity, or made now -- `steps`
   *  first, the tables it reads, each made where the session does not hold it, and each held until it is made. Pinned
   *  in the turn it is found or made, so a release before its reader resumes cannot let it go. A reader is told its
   *  export (`onSent`) before the server has answered, so it may read or publish it then (phase 3). What it sent: its
   *  operations and its steps', none when the session held it. */
  private async make(statement: StatementRequest, onSent?: (exportId: number) => void,
    steps: readonly StatementRequest[] = []): Promise<{
    readonly table: Kept;
    readonly sent: number;
  }> {
    for (;;) {
      const making = this.making.get(statement.identity);
      if (making === undefined) break;
      await making.catch(() => undefined);
    }
    const held = this.tables.get(statement.identity);
    if (held !== undefined) {
      held.pins++;
      onSent?.(held.exportId);
      return { table: held, sent: 0 };
    }
    let done!: () => void;
    const making = new Promise<void>((resolve) => { done = resolve; });
    this.making.set(statement.identity, making);
    // the tables it reads, pinned while it is made: its steps', and each it reads that the session holds already
    const pinned: Kept[] = [];
    try {
      let sent = 0;
      for (const step of steps) {
        const made = await this.step(step);
        pinned.push(made.table);
        sent += made.sent;
      }
      // each read's place filled with the number the session holds its table under; a table it does not hold refused
      // by name, nothing sent
      const reads = (statement.reads ?? []).map((r) => {
        const table = this.tables.get(r.identity);
        if (table === undefined) {
          throw new Error(`the statement reads the table ${r.identity}, which this Deephaven session does not hold: a`
            + ' plan makes each table its statement reads by a step before it');
        }
        table.pins++;
        pinned.push(table);
        return { at: r.at, id: table.exportId };
      });
      const ids = statement.exports.map(() => this.nextExport++);
      const request = filled(statement.bytes, [...statement.exports.map((e, i) => ({ at: e.at, id: ids[i]! })), ...reads]);
      const result = ids[ids.length - 1]!;
      this.exported.add(result);
      onSent?.(result);
      let read: ReturnType<typeof readAnswer>;
      try {
        const answer = await timed('batch', () => this.call(BATCH, request));
        const reading = performance.now();
        read = readAnswer(answer, statement, ids);
        measured('created', reading);
      } catch (e) {
        // no answer, or one lite cannot read (a field cut short, a schema its reader refuses): what the server made of
        // it, if anything, is let go -- never an export the session does not keep
        for (const id of ids) this.releaseExport(id);
        throw e;
      }
      // the store tables' reads exported for their check alone: let go now
      for (const id of ids.slice(0, -1)) this.releaseExport(id);
      if (read.refused !== null || read.mismatch !== null) {
        this.releaseExport(result);
        if (read.refused !== null) throw new DeephavenRefused('Batch', 3, read.refused);
        throw new DeephavenMismatch(read.mismatch!);
      }
      const table: Kept = { exportId: result, pins: 1, used: ++this.clock };
      this.tables.set(statement.identity, table);
      if (this.everMade.has(statement.identity)) this.madeAgain++;
      this.everMade.add(statement.identity);
      this.madeCount++;
      if (reads.length > 0) this.readsSent++;
      return { table, sent: sent + statement.answers };
    } finally {
      if (this.making.get(statement.identity) === making) this.making.delete(statement.identity);
      // what it read let go of now it is made, or could not be: a result reads on without them (Deephaven keeps a
      // table's sources alive for as long as the table lives)
      this.unpin(pinned);
      done();
    }
  }

  /** How many tables the session made again after letting them go (past `keep`): none while it keeps every one. */
  get remade(): number {
    return this.madeAgain;
  }

  /** How many tables the session made, each a statement sent: a plan's steps, its answers, a check's reads. */
  get made(): number {
    return this.madeCount;
  }

  /** How many of them were a plan's steps, made ahead of the answer that reads them: a grid's base, made once while the
   *  session holds it. */
  get bases(): number {
    return this.basesMade;
  }

  /** How many of them read a table the session holds, made by a step (each read's place filled with its number). */
  get reads(): number {
    return this.readsSent;
  }

  /** How many tables the session keeps alive now, read or idle: each one the server keeps current. */
  get kept(): number {
    return this.tables.size;
  }

  /** Lets the least recently read idle tables go, past `keep`. */
  private letGo(): void {
    const idle = [...this.tables].filter(([, t]) => t.pins === 0).sort(([, a], [, b]) => a.used - b.used);
    for (const [identity, t] of idle.slice(0, Math.max(0, idle.length - this.keep))) {
      this.tables.delete(identity);
      this.releaseExport(t.exportId);
    }
  }

  /** The export let go: Deephaven's `Release` of its ticket, a message of the session's own. */
  private releaseExport(exportId: number): void {
    this.exported.delete(exportId);
    this.published.delete(exportId);
    if (this.closed) return;
    inRun('a Deephaven release', () => this.call(RELEASE, releaseOf(exportId)))
      .catch(() => { /* a session that ended released it */ });
  }

  /** The rows of the export `exportId` as they are now, an Arrow IPC stream: Arrow Flight's DoGet by its export's
   *  ticket, its answer's messages (Flight's `FlightData`, each an Arrow message's header and body) laid end to end as
   *  the stream format lays them. Only a result the session holds, or is making (`keepAlive`'s `onSent`: the server
   *  answers once it has made it), is read: another export is refused by name, and nothing is sent. */
  async rows(exportId: number): Promise<Uint8Array> {
    this.open();
    if (!this.exported.has(exportId)) throw new Error(`the Deephaven session holds no table exported as ${exportId}`);
    return ipcStream(await inRun("a Deephaven result's read",
      () => timed('doGet', () => this.call(DO_GET, ticketOf(exportId)))));
  }

  /** Publishes the session's export `exportId` -- a result it keeps alive -- under a fresh name, for another session
   *  to open (deephaven-live.ts): the name lives as long as the export does (measured on Deephaven 42.7,
   *  2026-10-23; on the pinned 43.1 the real-server test opens each name while its export lives, and measures no
   *  end), and a reader that opened it keeps its own copy, so an export is published once, and asked again
   *  answers the same name. It may be asked as soon as the export is named, before the server has made it: the
   *  server publishes it once it has (N1: a round trip less before a view is followed). The request is a message of
   *  the session's own (`publishOf`): it decides no answer. */
  publishKept(exportId: number): Promise<string> {
    this.open();
    const asked = this.published.get(exportId);
    if (asked !== undefined) return asked;
    if (!this.exported.has(exportId)) {
      return Promise.reject(new Error(`the Deephaven session holds no table exported as ${exportId}`));
    }
    const name = PUBLISHED + randomName(PUBLISHED_CHARACTERS);
    const publishing = inRun("a Deephaven result's publish", () => this.call(PUBLISH, publishOf(exportId, name)))
      .then(() => name);
    this.published.set(exportId, publishing);
    // a refused publish is asked again by the next reader, never answered refused for good
    publishing.catch(() => { if (this.published.get(exportId) === publishing) this.published.delete(exportId); });
    return publishing;
  }

  /** Ends the session: the server releases every table it keeps alive. The request outlives the page (`keepalive`): a
   *  tab closed or reloaded ends its session as it goes, never leaving its tables kept current on the server until
   *  Deephaven expires the session (A1: measured, a reloaded page's old session still cost the server its tables). */
  async close(): Promise<void> {
    if (this.closed) return;
    this.closed = true;
    clearInterval(this.timer);
    await inRun("a Deephaven session's close", () => this.call(CLOSE, new Uint8Array(), true));
  }

  private open(): void {
    if (this.closed) throw new Error('the Deephaven session is closed');
  }

  private headers(): Record<string, string> {
    return { 'content-type': 'application/grpc-web+proto', 'x-grpc-web': '1', authorization: this.auth };
  }

  /** One gRPC-web call: its request message framed, its answer's messages unframed, and its status read. */
  private async call(method: string, message: Uint8Array, keepalive = false): Promise<Uint8Array[]> {
    const name = method.slice(method.lastIndexOf('/') + 1);
    // the session's one send: refused outside a run where the host keeps a flow's frame (run-frame.ts, Node)
    sending(`a Deephaven session's ${name}`);
    const response = await this.fetcher(`${this.server.url}/${method}`, {
      method: 'POST',
      body: frame(message),
      headers: this.headers(),
      ...(keepalive ? { keepalive: true } : {}),
    });
    if (!response.ok) throw new DeephavenRefused(name, 14, `HTTP ${response.status} ${await response.text()}`);
    const token = response.headers.get('authorization');
    if (token) this.auth = token;
    const bytes = new Uint8Array(await response.arrayBuffer());
    const messages: Uint8Array[] = [];
    let status = response.headers.get('grpc-status');
    let why = response.headers.get('grpc-message') ?? '';
    for (let at = 0; at < bytes.length;) {
      // a frame's head, its flag and its message's length, whole or refused (PR #348's audit, nit 4: the check that
      // matters is the head's five bytes)
      if (at + 5 > bytes.length) throw new DeephavenRefused(name, 13, 'the answer ended inside a frame');
      const head = new DataView(bytes.buffer, bytes.byteOffset + at, 5);
      const flag = head.getUint8(0);
      const length = head.getUint32(1);
      // a frame whose message runs past the answer's end: refused, never read short
      if (at + 5 + length > bytes.length) throw new DeephavenRefused(name, 13, 'the answer ended inside a frame');
      const frame = bytes.slice(at + 5, at + 5 + length);
      at += 5 + length;
      if (flag & 0x80) {
        const said = trailer(frame);
        status = said.status ?? status;
        why = said.message ?? why;
      } else {
        messages.push(frame);
      }
    }
    if (status === null) throw new DeephavenRefused(name, 13, 'the answer carried no status');
    // gRPC's status is a number: one that is not is refused by name, as sent, never reported as NaN (PR #348's audit,
    // nit 3)
    if (!/^[0-9]+$/.test(status)) {
      throw new DeephavenRefused(name, 13, `the answer's status is not a number: ${status}`);
    }
    if (status !== '0') {
      let words: string;
      try {
        words = decodeURIComponent(why);
      } catch {
        // gRPC percent-encodes a status's message: one that is not is refused by name, as sent, never shown decoded
        throw new DeephavenRefused(name, Number(status),
          `its message is not percent-encoded, as gRPC sends one: ${why}`);
      }
      // a session the server no longer knows: said once, to the host, which signs in again (never at sign-in itself:
      // a credential refused is the opener's to say)
      if (status === '16' && this.signedIn && !this.forgotten) {
        this.forgotten = true;
        this.options.onForgotten?.(`the Deephaven server no longer knows this session (${words})`);
      }
      throw new DeephavenRefused(name, Number(status), words);
    }
    return messages;
  }
}

/** A trailer frame's status and message (gRPC-web's trailers: `key: value` lines), each null when it has none. */
function trailer(frame: Uint8Array): { readonly status: string | null; readonly message: string | null } {
  let status: string | null = null;
  let message: string | null = null;
  for (const line of new TextDecoder().decode(frame).split('\r\n')) {
    const colon = line.indexOf(':');
    if (colon < 0) continue;
    const key = line.slice(0, colon).trim().toLowerCase();
    if (key === 'grpc-status') status = line.slice(colon + 1).trim();
    if (key === 'grpc-message') message = line.slice(colon + 1).trim();
  }
  return { status, message };
}

/** THE SESSION'S OWN MESSAGES, which decide no answer (the statement design's amendment, 2026-12-18), each written as
 *  Deephaven's protocol defines it: an export is named by its ticket -- `e`, then its id, 32 bits, little-endian
 *  (Deephaven's export ticket) -- held in a `Ticket` (its `ticket`, field 1, the bytes). The release's fields are held
 *  to Deephaven's definitions by core's DeephavenMessagesTest (ProtoRead.SESSION). The ticket DoGet reads is Arrow
 *  Flight's `Ticket`, the same shape, whose definition no test reads (it is not in Deephaven's protocol jar, which that
 *  test reads). The session's test holds the bytes of both, as the driver sends them. */
function exportTicket(exportId: number): Uint8Array {
  if (!Number.isInteger(exportId) || exportId <= 0 || exportId > 0x7fffffff) {
    throw new Error(`a Deephaven export id is positive, not ${exportId}`);
  }
  const ticket = new Uint8Array(5);
  ticket[0] = 0x65;
  new DataView(ticket.buffer).setInt32(1, exportId, true);
  return ticket;
}

/** Arrow Flight's `Ticket` of the export, which DoGet reads: its `ticket` (field 1) the export's ticket. */
function ticketOf(exportId: number): Uint8Array {
  return Uint8Array.from([0x0a, 0x05, ...exportTicket(exportId)]);
}

/** Deephaven's `ReleaseRequest` of the export: its `id` (field 1), a `Ticket` whose `ticket` (field 1) is the export's. */
function releaseOf(exportId: number): Uint8Array {
  return Uint8Array.from([0x0a, 0x07, 0x0a, 0x05, ...exportTicket(exportId)]);
}

/** What every name the session publishes a result under begins with, and how many random letters and digits follow:
 *  a name no other result of this or any tab's is given (the Deephaven line's, as its planner wrote it until the
 *  amendment of 2026-12-18). */
const PUBLISHED = 'legend-';
const PUBLISHED_CHARACTERS = 24;

/** Deephaven's `PublishRequest` of the export under the shared name `name`: its `source_id` (field 1) a `Ticket` whose
 *  `ticket` is the export's, its `result_id` (field 2) a `Ticket` whose `ticket` is Deephaven's shared ticket of the
 *  name, `h/` and the name (the name a reader opens it by: deephaven-live.ts). */
function publishOf(exportId: number, name: string): Uint8Array {
  if (!/^[A-Za-z0-9_-]{1,64}$/.test(name)) {
    throw new Error(`a shared Deephaven name is 1 to 64 letters, digits, _ and -, not '${name}'`);
  }
  const shared = new TextEncoder().encode(`h/${name}`);
  return Uint8Array.from([0x0a, 0x07, 0x0a, 0x05, ...exportTicket(exportId), 0x12, shared.length + 2, 0x0a, shared.length,
    ...shared]);
}

/** A name no other result of this or any tab's is given: `length` random letters and digits. */
function randomName(length: number): string {
  const bytes = new Uint8Array(length);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => 'abcdefghijklmnopqrstuvwxyz0123456789'[b % 36]).join('');
}

/** One gRPC-web frame: a flag byte, the message's length (32 bits, big-endian), the message. */
function frame(message: Uint8Array): Uint8Array<ArrayBuffer> {
  const body = new Uint8Array(5 + message.length);
  new DataView(body.buffer).setUint32(1, message.length);
  body.set(message, 5);
  return body;
}
