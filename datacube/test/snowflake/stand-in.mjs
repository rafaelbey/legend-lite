// SNOWFLAKE'S SQL API AS THE OFFLINE TEST HAS IT: a DuckDB that runs a grid's statements, which are plain enough for both,
// and answers them in the API's own form, as the account was seen to (2026-12-26). The same test on the account
// (snowflake.mjs) holds the two together.

import { randomUUID } from 'node:crypto';

import { openDatabase } from '../host/node.ts';

/** How the API writes a column of each of DuckDB's types: the type it names, and the text of a value. */
function written(type, column) {
  const scale = /^DECIMAL\(\d+,(\d+)\)$/.exec(type)?.[1];
  if (scale !== undefined) return ['fixed', Number(scale), `CAST(${column} AS VARCHAR)`];
  switch (type) {
    case 'BIGINT': case 'INTEGER': case 'HUGEINT': return ['fixed', 0, `CAST(${column} AS VARCHAR)`];
    case 'DOUBLE': return ['real', null, `CAST(${column} AS VARCHAR)`];
    case 'BOOLEAN': return ['boolean', null, `CAST(${column} AS VARCHAR)`];
    case 'VARCHAR': return ['text', null, column];
    case 'DATE': return ['date', null, `CAST(${column} - DATE '1970-01-01' AS VARCHAR)`];
    default: throw new Error(`the stand-in writes no ${type}`);
  }
}

/** The stand-in, taking the tokens in `tokens`. `command`: what it answers a deployment's
 *  command. `stored`: the person's own storage, each file's text by where it is; a load
 *  takes away what it reads there, and `landed` is told its text. `held`: a new statement
 *  is waited for and not answered, as one that runs long is, until the page has it stopped. */
export async function standIn() {
  const duck = (await openDatabase()).connection;
  const rows = (sql) => duck.query(sql).toArray().map((r) => r.toJSON());
  const it = { tokens: new Set(), held: false, asked: [], command: undefined, stored: new Map(), landed: undefined, run: (sql) => rows(sql.replaceAll('NUMBER(', 'DECIMAL(')) };
  const running = new Map();
  const typed = (types, data) => ({ code: '090001', statementHandle: randomUUID(), data, resultSetMetaData: { rowType: types.map((type) => ({ name: 'C', type, scale: type === 'fixed' ? 0 : null })), partitionInfo: [{}] } });
  const answer = (statement, bindings) => {
    // a file written of a statement's one value: how many rows, and the bytes before and after
    const at = /^COPY INTO '@~\/([^']*)' FROM \(SELECT \?\)/.exec(statement)?.[1];
    if (at !== undefined) {
      it.stored.set(at, bindings[1].value);
      const size = String(Buffer.byteLength(bindings[1].value));
      return typed(['fixed', 'fixed', 'fixed'], [['1', size, size]]);
    }
    // a command's text is Snowflake's own, which no DuckDB runs: what the account answered of the same
    if (/^(?:DECLARE|CREATE) /m.test(statement)) {
      for (const [path, text] of it.stored) {
        if (!statement.includes(`'@~/${path}'`)) continue;
        it.stored.delete(path);
        it.landed(text);
      }
      return typed(it.command.types, it.command.rows);
    }
    // a table function is called without TABLE( ) in DuckDB
    const sql = statement.split('\n;\n').at(-1).replaceAll('NUMBER(', 'DECIMAL(').replace(/\bTABLE\(("[^"]+"\."[^"]+"\([^()]*\))\)/g, '$1');
    const columns = rows(`DESCRIBE ${sql}`).map((c) => ({ name: c.column_name, is: written(c.column_type, `"${c.column_name}"`) }));
    const data = rows(`SELECT ${columns.map(({ is }, i) => `${is[2]} AS c${i}`).join(', ')} FROM (${sql})`).map((r) => columns.map((_, i) => r[`c${i}`]));
    return { code: '090001', statementHandle: randomUUID(), data,
      resultSetMetaData: { rowType: columns.map(({ name, is: [type, scale] }) => ({ name, type, scale })), partitionInfo: [{}] } };
  };
  /** A request's answer, its status first; none where the page is left to wait. */
  it.fetch = (method, url, token, body) => {
    const at = new URL(url);
    const [handle, act] = at.pathname.split('/').slice(4); // portable: an HTTP path, compared
    it.asked.push(`${method} ${handle === undefined ? at.searchParams.has('retry') ? 'again' : 'a statement' : act ?? 'how it is'}`);
    if (!it.tokens.has(token)) return [401, { code: '390303', message: 'Invalid OAuth access token. null' }];
    if (handle === undefined) {
      const id = at.searchParams.get('requestId');
      if (at.searchParams.has('retry')) return [202, { code: '333334', message: 'Asynchronous execution in progress.', statementHandle: id }];
      if (it.held) {
        running.set(id, 'running');
        return undefined;
      }
      try {
        const said = answer(body.statement, body.bindings);
        if (!at.searchParams.has('async')) return [200, said];
        running.set(id, said);
        return [202, { code: '333334', message: 'Asynchronous execution in progress.', statementHandle: id }];
      } catch (e) {
        const [, lacks] = /Table with name (\S+) does not exist/.exec(e.message) ?? [];
        const [, schema, called] = /Table Function with name/.test(e.message) && /\bTABLE\("([^"]+)"\."([^"]+)"/.exec(body.statement) || [];
        if (called) return [422, { code: '002143', message: `SQL compilation error:\nUnknown user-defined table function ${schema}.${called}` }];
        return [422, lacks ? { code: '002003', message: `SQL compilation error:\nObject 'LAKE.${lacks}' does not exist or not authorized.` } : { code: '001003', message: e.message }];
      }
    }
    if (act === 'cancel') running.set(handle, 'stopped');
    if (act === 'cancel') return [200, { message: 'success' }];
    if (running.get(handle) === 'stopped') return [422, { code: '000604', message: 'SQL execution canceled' }];
    return running.get(handle) === 'running' ? [202, { code: '333334', message: 'Asynchronous execution in progress.' }] : [200, running.get(handle)];
  };
  return it;
}
