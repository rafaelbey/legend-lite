// WHAT A RUNTIME RUNS ON (docs/ONE_CONNECTION_DESK_2026_10_28.md, step 5): read from the model's elements, which DataCube
// reads before it asks for a grid's rows (a saved query's data space, a class's tree) -- knowledge, never a question of
// its own. A runtime binds each store to a connection, by name (or written in place); a connection says its database
// type, its datasource and its sign-in, lite's own words among them as lite's own JSON (D1: a Deephaven server's host,
// port and TLS, its key by vault reference). What a grid's rows run on is decided from this alone (`engineOf`). A
// lakehouse deployment is a place to run too: on its live connection, over the tables it loads, or, where it has none, on
// the tab's DuckDB, which keeps its history as a server's would. What is on a database outside the page (`REACHED`) runs in
// it, by the road the page has to it (runtime-engines.ts).

/** One store a runtime binds, and the connection it binds it to. */
export interface StoreConnection {
  readonly store: string;
  /** The connection's path, or `''` for one written in place in the runtime. */
  readonly connection: string;
  /** Its database type (a relational connection's), or the connection's own kind (a model's JSON connection: its
   *  `_type`). */
  readonly databaseType: string;
  /** The database its server is asked for by name (a `Static` connection's). */
  readonly database?: string;
  /** A Deephaven server's: where it is, and its key's vault reference -- never the key. */
  readonly deephaven?: DeephavenServerOf;
}

export interface DeephavenServerOf {
  readonly host: string;
  readonly port: number;
  readonly useTls: boolean;
  readonly keyVaultReference: string;
}

type Json = Readonly<Record<string, unknown>>;

const isObject = (v: unknown): v is Json => typeof v === 'object' && v !== null && !Array.isArray(v);
const list = (v: unknown): readonly unknown[] => (Array.isArray(v) ? v : []);
const pathOf = (e: Json): string => (typeof e['package'] === 'string' && e['package'] !== ''
  ? `${e['package']}::${String(e['name'])}` : String(e['name']));

/** Every store `runtime` binds and its connection; a runtime or a connection the elements lack is refused by name. */
export function runtimeConnections(elements: readonly unknown[], runtime: string): readonly StoreConnection[] {
  const found = elements.find((e): e is Json => isObject(e) && e['_type'] === 'runtime' && pathOf(e) === runtime);
  if (found === undefined) throw new Error(`the model declares no runtime ${runtime}`);
  const value = found['runtimeValue'];
  if (!isObject(value)) throw new Error(`the runtime ${runtime} has no value`);
  const out: StoreConnection[] = [];
  // a store's connections (`connections: [ store: [ id: connection ] ]`)
  for (const sc of list(value['connections'])) {
    if (!isObject(sc) || !isObject(sc['store'])) continue;
    const store = String(sc['store']['path']);
    for (const ic of list(sc['storeConnections'])) {
      if (isObject(ic)) out.push(connectionOf(elements, `the runtime ${runtime} binds ${store} to`, store, ic['connection']));
    }
  }
  // a connection's stores (`connectionStores: [ connection: [ store, ... ] ]`)
  for (const cs of list(value['connectionStores'])) {
    if (!isObject(cs)) continue;
    for (const sp of list(cs['storePointers'])) {
      if (!isObject(sp)) continue;
      const store = String(sp['path']);
      out.push(connectionOf(elements, `the runtime ${runtime} binds ${store} to`, store, cs['connectionPointer']));
    }
  }
  return out;
}

/** The connection `value` binds `store` to: a pointer followed to the model's connection, or one written in place;
 *  `binds`, how a refusal begins ("the runtime R binds S to"). */
function connectionOf(elements: readonly unknown[], binds: string, store: string, value: unknown): StoreConnection {
  if (!isObject(value)) throw new Error(`${binds} no connection`);
  let path = '';
  let connection: Json = value;
  if (value['_type'] === 'connectionPointer') {
    path = String(value['connection']);
    const element = elements.find((e): e is Json => isObject(e) && e['_type'] === 'connection' && pathOf(e) === path);
    if (element === undefined || !isObject(element['connectionValue'])) {
      throw new Error(`${binds} ${path}, which the model does not declare`);
    }
    connection = element['connectionValue'];
  }
  if (connection['_type'] !== 'RelationalDatabaseConnection') {
    return { store, connection: path, databaseType: String(connection['_type']) };
  }
  const databaseType = String(connection['databaseType']);
  const spec = connection['datasourceSpecification'];
  if (!isObject(spec) || spec['_type'] !== 'deephaven') {
    if (databaseType === 'Deephaven') throw new Error(`${path || store}: a Deephaven connection names no Deephaven server`);
    const database = isObject(spec) && spec['_type'] === 'static' ? spec['databaseName'] : undefined;
    return { store, connection: path, databaseType, ...(typeof database === 'string' ? { database } : {}) };
  }
  const auth = connection['authenticationStrategy'];
  if (!isObject(auth) || auth['_type'] !== 'preSharedKey') {
    throw new Error(`${path || store}: a Deephaven server's sign-in is a key by vault reference (PreSharedKey)`);
  }
  // lite's own JSON (protocol/ConnectionEmitters.java), whose grammar needs each: one missing is refused by name, never
  // read as "undefined", NaN or false (PR #354's second audit, its second nit)
  const { host, port, useTls } = spec;
  const keyVaultReference = auth['keyVaultReference'];
  if (typeof host !== 'string') throw new Error(`${path || store}: a Deephaven server names no host`);
  if (typeof port !== 'number') throw new Error(`${path || store}: a Deephaven server names no port`);
  if (typeof useTls !== 'boolean') {
    throw new Error(`${path || store}: a Deephaven server does not say whether it uses TLS`);
  }
  if (typeof keyVaultReference !== 'string') {
    throw new Error(`${path || store}: a Deephaven server's key names no vault reference`);
  }
  return { store, connection: path, databaseType, deephaven: { host, port, useTls, keyVaultReference } };
}

/** The databases outside the page that its grids read a runtime's or a deployment's tables in. */
const REACHED: readonly string[] = ['Postgres', 'Snowflake'];

/** Where a runtime's grids run: a Deephaven server -- every connection of it the same server's -- a database outside the
 *  page (`REACHED`), or the tab. A runtime binding one of the first two beside another database, or two Deephaven servers,
 *  is refused: no query is run across two. */
export type EngineOf = { readonly kind: 'deephaven'; readonly server: DeephavenServerOf } | { readonly kind: 'reached'; readonly database: string; /** Its connections' one name for it. */ readonly name?: string }
  | { readonly kind: 'tab' };

export function engineOf(runtime: string, all: readonly StoreConnection[]): EngineOf {
  // a topic store's brokers (Kafka) are where a stream's rows come from, never where a grid runs (the desk roadmap's B2)
  const connections = all.filter((c) => c.databaseType !== 'Kafka');
  const servers = connections.filter((c) => c.deephaven !== undefined);
  if (servers.length === 0) {
    const database = connections.find((c) => REACHED.includes(c.databaseType))?.databaseType;
    if (database === undefined) return { kind: 'tab' };
    if (connections.every((c) => c.databaseType === database)) {
      const [name, ...others] = new Set(connections.map((c) => c.database));
      return { kind: 'reached', database, ...(name !== undefined && others.length === 0 ? { name } : {}) };
    }
    throw new Error(`the runtime ${runtime} binds a ${database} database beside another: `
      + connections.map((c) => `${c.store} on ${c.databaseType}`).join(', '));
  }
  if (servers.length < connections.length) {
    throw new Error(`the runtime ${runtime} binds a Deephaven server beside another database: `
      + connections.map((c) => `${c.store} on ${c.databaseType}`).join(', '));
  }
  const [first] = servers;
  const key = (s: DeephavenServerOf): string => `${s.host}:${s.port}:${s.useTls}:${s.keyVaultReference}`;
  if (servers.some((s) => key(s.deephaven!) !== key(first!.deephaven!))) {
    throw new Error(`the runtime ${runtime} binds two Deephaven servers: ${[...new Set(servers.map((s) => key(s.deephaven!)))].join(', ')}`);
  }
  return { kind: 'deephaven', server: first!.deephaven! };
}

/** What a runtime or a deployment runs on: where its grids run, and each store's connection (a deployment's live one, or
 *  the one its history is on). `loads`: a deployment, whose tables hold what it loads and nothing else: its live tables,
 *  or its history. */
export interface RuntimeOn {
  readonly engine: EngineOf;
  readonly connections: readonly StoreConnection[];
  readonly loads?: 'live' | 'history';
}

/** What every runtime and deployment the elements declare runs on, by its path -- or why it cannot run, said when its
 *  rows are asked. */
export function runtimesOf(elements: readonly unknown[]): ReadonlyMap<string, RuntimeOn | Error> {
  const out = new Map<string, RuntimeOn | Error>();
  for (const e of elements) {
    if (!isObject(e) || (e['_type'] !== 'runtime' && e['_type'] !== 'lakehouseDeployment')) continue;
    const path = pathOf(e);
    try {
      const loads = e['_type'] !== 'lakehouseDeployment' ? undefined : isObject(e['live']) || !isObject(e['history']) ? 'live' : 'history';
      const connections = loads === undefined ? runtimeConnections(elements, path)
        : [loads === 'live' ? liveConnection(elements, path, e['live']) : historyConnection(elements, path, e['history'])];
      out.set(path, { engine: engineOf(path, connections), connections, ...(loads === undefined ? {} : { loads }) });
    } catch (error) {
      out.set(path, error instanceof Error ? error : new Error(String(error)));
    }
  }
  return out;
}

/** The connection a deployment's live tables are on; one that keeps none live is refused by name. */
function liveConnection(elements: readonly unknown[], deployment: string, live: unknown): StoreConnection {
  if (!isObject(live)) throw new Error(`the deployment ${deployment} has no live tables to read`);
  return connectionOf(elements, `the deployment ${deployment} runs live on`, deployment,
    { _type: 'connectionPointer', connection: live['connection'] });
}

/** The connection a deployment with no live tables keeps its history on: DuckDB's, which the tab has one of its own of,
 *  or a database's outside the page (`REACHED`); any other is refused by name. */
function historyConnection(elements: readonly unknown[], deployment: string, history: unknown): StoreConnection {
  const on = connectionOf(elements, `the deployment ${deployment} keeps its history on`, deployment,
    { _type: 'connectionPointer', connection: (history as Json)['connection'] });
  if (on.databaseType !== 'DuckDB' && !REACHED.includes(on.databaseType)) {
    throw new Error(`the deployment ${deployment} has no live tables to read, and its history is on ${on.databaseType}: a page reads one on DuckDB or ${REACHED.join(' or ')}`);
  }
  return on;
}
