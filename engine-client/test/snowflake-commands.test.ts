// A PAGE'S QUERIES AND COMMANDS ON SNOWFLAKE (doors/snowflake.ts), offline: the whole plan sent as one request to a stand-in
// for Snowflake's SQL API, which answers as the real one was seen to (test/snowflake-live.test.ts asks the real one), and a
// person's file to a small server that takes it as AWS documents that S3 does. The planner is the page's own.

import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { after, before, describe, it } from 'node:test';

import { runfileFromEnv } from '../../tools/js/runfiles.mts';
import { LiteServer } from '../src/doors/lite-server.ts';
import { runsOnSnowflake, type FileLink, type PageSnowflake, type SignInAsked, type SnowflakeCommand } from '../src/doors/snowflake.ts';
import { RAISE } from '../src/generated/lite-raise.ts';
import type { WasmGrammar } from '../src/legend/wasm-grammar.ts';
import { ParameterRefusal, PlanRefusal } from '../src/plan-runner.ts';
import type { DeploymentCommand, ParameterValue } from '../src/requests.ts';
import { loadPlanner } from './planner.ts';
import { cases, given, holds, modelOn, runtime } from './typed-answers.ts';

const FIXTURE = JSON.parse(readFileSync(runfileFromEnv('DEPLOYMENT_CASES'), 'utf8')) as { readonly model: string; readonly deployment: string };
const on = (connection: string): string => FIXTURE.model.replace('{CONNECTION}', connection);
const snowflake = (specification: string): string => `type: Snowflake; specification: Snowflake { ${specification} };`
  + " auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };";
const cloud = (specification: string): string => on(snowflake(specification));
const ACCOUNT = "name: 'lake'; account: 'my_org-acme'; warehouse: 'load_wh'; region: 'us-east-2'; cloudType: 'aws'; role: '\"Loader\"';";
const MODEL = cloud(ACCOUNT);
const AT: DeploymentCommand = { load: { ingest: 'feed::Trades', request: 'eod-2026-12-22', files: [{ dataset: 'TRADE', address: '@LANDING/2026-12-22/trades.csv' }] } };

let planner: WasmGrammar;
before(async () => { planner = await loadPlanner(); });

/** An answer's columns as Snowflake describes them, a load's in order: a text, whole numbers, and a Boolean among them. */
const described = (...types: readonly string[]): object => ({ rowType: types.map((type) => ({ name: 'C', type, scale: type === 'fixed' ? 0 : null })), partitionInfo: [{}] });
const AS_A_LOAD = described('text', 'fixed', 'boolean', 'fixed', 'fixed', 'fixed', 'fixed', 'text');

interface Asked { readonly method: string; readonly url: string; readonly headers: Readonly<Record<string, string>>; readonly body?: { readonly statement: string; readonly parameters?: object } }

/** What a request asked for, its own id left out. */
const asks = (method: string, url: string): string => `${method} ${url.replace(/^.*\/statements/, '').replace(/requestId=[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/, 'requestId=ID')}`;

/** Snowflake as this test has it: a request taken, `waits` times not done yet, then its answer. */
function standIn(waits: number, ends: { readonly rows?: readonly (readonly (string | null)[])[]; readonly refused?: string; readonly status?: number }): { readonly on: PageSnowflake; readonly asked: Asked[] } {
  const asked: Asked[] = [];
  let left = waits;
  let signedIn = 0;
  let stopped = false;
  const running = { status: 202, body: { statementHandle: 'whole', message: 'Asynchronous execution in progress.' } };
  const said = (method: string, path: string): { readonly status: number; readonly body: object } => {
    if (method === 'POST' && path.endsWith('/cancel')) {
      stopped = true;
      return { status: 200, body: { message: 'successfully canceled execution' } };
    }
    if (stopped) return { status: 422, body: { code: '000604', message: 'SQL execution canceled' } };
    if (method === 'POST' && ends.status !== undefined) return { status: ends.status, body: { message: ends.refused } };
    if (method === 'POST' || (path === '/whole' && left-- > 0)) return running;
    if (ends.refused !== undefined) return { status: 422, body: { message: ends.refused } };
    if (path === '/whole') return { status: 200, body: { statementHandles: ['first', 'last'], data: [['Multiple statements executed successfully.']] } };
    assert.equal(path, '/last', "the plan's answer is its last statement's");
    return { status: 200, body: { data: ends.rows, resultSetMetaData: AS_A_LOAD } };
  };
  return { asked, on: {
    signIn: async () => ({ token: `token-${++signedIn}`, kind: 'OAUTH' }),
    fetch: async (input, init) => {
      const url = String(input);
      asked.push({ method: init!.method!, url, headers: init!.headers as Record<string, string>, ...(init!.body ? { body: JSON.parse(String(init!.body)) as Asked['body'] } : {}) } as Asked);
      const { status, body } = said(init!.method!, url.replace(/^.*\/api\/v2\/statements/, '').replace(/\?.*/, ''));
      return new Response(JSON.stringify(body), { status });
    },
  } };
}

/** Snowflake as it answers each request in turn: a status, and a body as JSON unless it is a text. */
function inTurn(...answers: readonly (readonly [number, object | string])[]): { readonly on: PageSnowflake; readonly asked: string[] } {
  const asked: string[] = [];
  return { asked, on: {
    signIn: async () => ({ token: 't', kind: 'OAUTH' }),
    fetch: async (input, init) => {
      const [status, body] = answers[asked.push(asks(init!.method!, String(input))) - 1]!;
      return new Response(typeof body === 'string' ? body : JSON.stringify(body), { status });
    },
  } };
}
const TAKEN = [202, { statementHandle: 'whole' }] as const;
const DONE = [200, { statementHandles: ['first', 'last'] }] as const;
const ROWS = [200, { data: [['TRADE', '1', '0', '2', '2', '0', '0']], resultSetMetaData: AS_A_LOAD }] as const;

/** A failure of the statement that begins on `line`, among several, as Snowflake's splitter words it: a load's own is the
 *  third, each before it on one line and what parts them on one of its own. */
const among = (own: string, line = 5): string => 'JavaScript execution error: Uncaught Execution of multiple statements failed on statement "DECLARE n INTEGER; ..."'
  + ` (at line ${line}, position 0).\n${own} in SYSTEM$MULTISTMT at '    throw \`Execution of multiple statements failed\`' position 4\nstackstrace: \nSYSTEM$MULTISTMT line: 10`;

describe("a page's query on Snowflake", () => {
  const VALUES = modelOn(snowflake(ACCOUNT));
  const query = async (on: PageSnowflake, text: string, signal?: AbortSignal, values: Readonly<Record<string, ParameterValue>> = {}) =>
    runsOnSnowflake(on, planner).queryRun(VALUES, await planner.queryParse(text), runtime, values, signal);
  // the rows of a table there, a statement that asks nothing of its session
  const TRADES = "|#I{feed::Trades.TRADE}#->select(~[ID, QTY])";
  const trades = async (on: PageSnowflake, text = TRADES, signal?: AbortSignal) => runsOnSnowflake(on, planner).queryRun(MODEL, await planner.queryParse(text), FIXTURE.deployment, {}, signal);
  const TWO = { statementHandle: 'one', code: '090001', data: [['a', '1'], ['b', null]], resultSetMetaData: described('text', 'fixed') };

  for (const its of cases) {
    it(`answers ${its.name}`, async () => {
      const refusal = typeof its.snowflake === 'string' ? its.snowflake : undefined;
      const said = (typeof its.snowflake === 'string' ? [] : its.snowflake ?? []).map(({ rowType, data }) => [200, { data, resultSetMetaData: { rowType, partitionInfo: [{}] } }] as const);
      const answer = query(inTurn(...said).on, its.query, undefined, given(its));
      if (refusal === undefined) holds(its, await answer);
      else await assert.rejects(answer, { message: refusal });
    });
  }

  it('goes alone where it asks nothing of its session, and its answer comes at once', async () => {
    const { on, asked } = inTurn([200, TWO]);
    const sent: unknown[] = [];
    const heard: PageSnowflake = { ...on, fetch: (to, init) => {
      sent.push(JSON.parse(String(init!.body)));
      return on.fetch!(to, init);
    } };
    assert.deepEqual((await trades(heard)).rows, [['a', 1], ['b', null]]);
    assert.deepEqual(asked, ['POST ?requestId=ID']);
    const { root } = JSON.parse(await planner.queryPlan(MODEL, await planner.queryParse(TRADES), FIXTURE.deployment)) as { readonly root: { readonly sql: { readonly statement: string } } };
    assert.deepEqual(sent, [{ statement: root.sql.statement, database: 'LAKE', warehouse: 'LOAD_WH', role: 'Loader', parameters: { MULTI_STATEMENT_COUNT: '0', TIMEZONE: 'UTC' } }]);
    // the parts after its first are asked for by its own name
    const parts = inTurn([200, { ...TWO, resultSetMetaData: { ...described('text', 'fixed'), partitionInfo: [{}, {}] } }], [200, { data: [['c', '3']] }]);
    assert.deepEqual((await trades(parts.on)).rows, [['a', 1], ['b', null], ['c', 3]]);
    assert.deepEqual(parts.asked, ['POST ?requestId=ID', 'GET /one?partition=1']);
    // one that runs on is asked after
    const long = inTurn([202, { statementHandle: 'one' }], [202, {}], [200, TWO]);
    assert.deepEqual((await trades(long.on)).rows, [['a', 1], ['b', null]]);
    assert.deepEqual(long.asked, ['POST ?requestId=ID', 'GET /one', 'GET /one']);
  });

  it('is asked again by the id of its request where the page stops it as it is waited for, or its connection is cut', async () => {
    const AGAIN = 'POST ?requestId=ID&retry=true&async=true';
    // the first request answers nothing: it is given up as the page stops it, or fails as `cut` says
    const unanswered = (cut: boolean, ...answers: readonly (readonly [number, object])[]): { readonly on: PageSnowflake; readonly asked: string[]; readonly ids: Set<string> } => {
      const { on, asked } = inTurn([200, {}], ...answers);
      const ids = new Set<string>();
      return { asked, ids, on: { ...on, fetch: async (to, init) => {
        const id = /requestId=([^&]*)/.exec(String(to))?.[1];
        if (id !== undefined) ids.add(id);
        const answer = await on.fetch!(to, init);
        if (asked.length > 1) return answer;
        if (cut) throw new TypeError('Failed to fetch');
        return new Promise((_, no) => { init!.signal!.addEventListener('abort', () => no(init!.signal!.reason as Error)); });
      } } };
    };
    const stop = (): AbortSignal => {
      const by = new AbortController();
      setTimeout(() => by.abort(new Error('the grid moved on')), 50);
      return by.signal;
    };
    const running = unanswered(false, [202, { statementHandle: 'one' }], [200, {}], [422, { code: '000604', message: 'SQL execution canceled' }]);
    await assert.rejects(trades(running.on, TRADES, stop()), { message: 'the grid moved on' });
    assert.deepEqual(running.asked, ['POST ?requestId=ID', AGAIN, 'POST /one/cancel', 'GET /one']);
    assert.equal(running.ids.size, 1, 'it is the same request');
    // one that had ended by then is answered, and one that Snowflake had stopped by itself is stopped
    assert.deepEqual((await trades(unanswered(false, [200, TWO]).on, TRADES, stop())).rows, [['a', 1], ['b', null]]);
    await assert.rejects(trades(unanswered(false, [200, { code: '000604', message: 'SQL execution canceled' }]).on, TRADES, stop()), { message: 'the grid moved on' });
    const cut = unanswered(true, [200, TWO]);
    assert.deepEqual((await trades(cut.on)).rows, [['a', 1], ['b', null]]);
    assert.deepEqual(cut.asked, ['POST ?requestId=ID', AGAIN]);
    // its failure is one in an answer of 200 too
    await assert.rejects(trades(unanswered(true, [200, { code: '002003', message: "Object 'TRADE' does not exist or not authorized." }]).on), { message: "Object 'TRADE' does not exist or not authorized." });
    // Snowflake busy as it is asked again, it is asked once more; turned away otherwise, how the first one ended is not known
    const BUSY = [429, { message: 'Too many requests' }] as const;
    const busy = unanswered(false, BUSY, BUSY, [202, { statementHandle: 'one' }], [200, {}], [422, { code: '000604', message: 'SQL execution canceled' }]);
    await assert.rejects(trades(busy.on, TRADES, stop()), { message: 'the grid moved on' });
    assert.deepEqual(busy.asked, ['POST ?requestId=ID', AGAIN, AGAIN, AGAIN, 'POST /one/cancel', 'GET /one']);
    assert.equal(busy.ids.size, 1);
    for (const [status, message] of [[401, 'OAuth access token expired.'], [403, 'Forbidden'], [400, 'Bad request']] as const) {
      await assert.rejects(trades(unanswered(true, [status, { message }]).on), { message: `how the query ended is not known (${message})` });
    }
    await assert.rejects(runsOnSnowflake(unanswered(true, [401, { message: 'OAuth access token expired.' }]).on, planner).deploymentRun(MODEL, FIXTURE.deployment, AT),
      { kind: 'OUTCOME_UNKNOWN', message: 'How the command ended is not known (OAuth access token expired.): it may still be running, or have landed. The same command again lands nothing twice.' });
    const lost: PageSnowflake = { signIn: async () => ({ token: 't', kind: 'OAUTH' }), fetch: () => Promise.reject(new TypeError('Failed to fetch')) };
    await assert.rejects(trades(lost), { message: 'how the query ended is not known (Failed to fetch)' });
    // stopped as somebody signs in, nothing is sent
    const early = new AbortController();
    await assert.rejects(trades({ signIn: async () => { early.abort(new Error('never mind')); return { token: 't', kind: 'OAUTH' }; }, fetch: () => assert.fail('nothing is sent') }, TRADES, early.signal), { message: 'never mind' });
  });

  it("goes whole, its session's settings before it where it needs them, and its answer is read part by part", async () => {
    const { query: values } = cases[0]!;
    const rows = (...numbers: readonly string[]): object => ({ data: numbers.map((n) => [n]) });
    const { on, asked } = standIn(1, { rows: [] });
    await query(on, values);
    const plan = JSON.parse(await planner.queryPlan(VALUES, await planner.queryParse(values), runtime)) as { root: { sql: { statement: string; target: { session: string[] } } } };
    assert.deepEqual(asked[0]!.body, { statement: [...plan.root.sql.target.session, plan.root.sql.statement].join('\n;\n'), database: 'LAKE', warehouse: 'LOAD_WH', role: 'Loader',
      parameters: { MULTI_STATEMENT_COUNT: '0' } });
    const parts = inTurn(TAKEN, DONE, [200, { ...rows('1', '2'), resultSetMetaData: { ...described('fixed'), partitionInfo: [{}, {}, {}] } }], [200, rows('3')], [429, {}], [200, rows('4')]);
    assert.deepEqual((await query(parts.on, '|[1, 2, 3, 4]')).rows, [[1], [2], [3], [4]]);
    assert.deepEqual(parts.asked.slice(2), ['GET /last', 'GET /last?partition=1', 'GET /last?partition=2', 'GET /last?partition=2']);
    // a deployment is its runtime too
    const kept = standIn(0, { rows: [] });
    await runsOnSnowflake(kept.on, planner).queryRun(MODEL, await planner.queryParse('|#I{feed::Trades.TRADE}#'), FIXTURE.deployment);
    assert.match(kept.asked[0]!.body!.statement, /FROM "TRADE"/);
  });

  it('is stopped in Snowflake where the page stops it, and between the parts of its answer', async () => {
    const { on, asked } = standIn(Infinity, {});
    const stop = new AbortController();
    setTimeout(() => stop.abort(new Error('the grid moved on')), 150);
    await assert.rejects(query(on, '|1 + 1', stop.signal), { message: 'the grid moved on' });
    assert.ok(asked.some((a) => a.method === 'POST' && a.url.endsWith('/whole/cancel')));
    const reading = new AbortController();
    const parts = inTurn(TAKEN, DONE, [200, { data: [['1']], resultSetMetaData: { ...described('fixed'), partitionInfo: [{}, {}] } }]);
    await assert.rejects(query({ ...parts.on, fetch: async (to, init) => {
      if (String(to).endsWith('/last')) reading.abort(new Error('the grid moved on'));
      return parts.on.fetch!(to, init);
    } }, '|1 + 1', reading.signal), { message: 'the grid moved on' });
    assert.equal(parts.asked.at(-1), 'GET /last');
  });

  it("fails in lite's words by the plan's own meaning, in Snowflake's, or says that how it ended is not known", async () => {
    const told = (answered: Promise<unknown>): Promise<string> => answered.then(() => 'answered', (e: Error) => e.message);
    const said = (on: PageSnowflake, text = '|1 + 1'): Promise<string> => told(query(on, text));
    const raised = standIn(0, { refused: among(`Numeric value '${RAISE.SENTINEL}${RAISE.TOKEN}1${RAISE.SENTINEL}' is not recognized`, 3) });
    assert.equal(await said(raised.on, '|#TDS\n  s:String\n  x\n#->extend(~n: r|$r.s->parseFloat())'), "Could not convert string '<computed>' to DOUBLE");
    // alone, a statement's failure is in Snowflake's words with no splitter's around them
    const own = `Numeric value '${RAISE.SENTINEL}${RAISE.TOKEN}1${RAISE.SENTINEL}' is not recognized`;
    assert.equal(await told(trades(inTurn([422, { code: '100038', message: own }]).on, "|#I{feed::Trades.TRADE}#->extend(~n: r|$r.QTY->toOne() / ($r.QTY->toOne() - 1))->select(~[n])")), 'Division by zero');
    assert.equal(await said(standIn(0, { refused: among("SQL compilation error:\nObject 'T' does not exist or not authorized.", 3) }).on), "SQL compilation error:\nObject 'T' does not exist or not authorized.");
    assert.equal(await said(inTurn([401, { code: '390303', message: 'Invalid OAuth access token.' }]).on), 'Invalid OAuth access token.');
    assert.equal(await said(inTurn(TAKEN, [503, '<html>busy</html>']).on), 'how the query ended is not known (Snowflake answered 503)');
    assert.equal(await said(inTurn(TAKEN, DONE, [200, { data: [['x']], resultSetMetaData: described('geography') }]).on), 'Snowflake answers a geography, which a page does not read');
    // an answer cut short is never taken for whole, its first part or another
    const short = 'how the query ended is not known (Snowflake said that it has ended, and answered no rows)';
    assert.equal(await said(inTurn(TAKEN, DONE, [200, '{"data":[["1"],']).on), short);
    assert.equal(await said(inTurn(TAKEN, DONE, [200, { data: [['1']], resultSetMetaData: { ...described('fixed'), partitionInfo: [{}, {}] } }], [200, '{"data":[["2"]']).on), short);
  });

  it('asks for another token where Snowflake refuses one, and runs nothing twice', async () => {
    const REFUSED = [401, { code: '394400', message: 'Programmatic access token is invalid.' }] as const;
    // whoever signs in gives `tokens` in turn, the last one from then on
    const signing = (tokens: readonly string[], ...answers: readonly (readonly [number, object])[]): { readonly on: PageSnowflake; readonly asked: string[]; readonly heard: SignInAsked[] } => {
      const heard: SignInAsked[] = [];
      const { on, asked } = inTurn(...answers);
      return { heard, asked, on: { ...on, signIn: async (of) => ({ token: tokens[Math.min(heard.push(of), tokens.length) - 1]!, kind: 'OAUTH' }) } };
    };
    const account = 'my_org-acme.us-east-2.aws.snowflakecomputing.com';
    const refused = (token: string): SignInAsked => ({ account, refused: { token, why: 'Programmatic access token is invalid.' } });
    const ended = signing(['old', 'new'], REFUSED, [200, TWO]);
    assert.deepEqual((await trades(ended.on)).rows, [['a', 1], ['b', null]]);
    assert.deepEqual([ended.asked, ended.heard], [['POST ?requestId=ID', 'POST ?requestId=ID'], [{ account }, refused('old')]]);
    // one that ends while its query runs is asked for again, and the query asked after
    const meanwhile = signing(['old', 'old', 'new'], [202, { statementHandle: 'one' }], REFUSED, [200, TWO]);
    assert.deepEqual((await trades(meanwhile.on)).rows, [['a', 1], ['b', null]]);
    assert.deepEqual(meanwhile.asked, ['POST ?requestId=ID', 'GET /one', 'GET /one']);
    // the same one again, and a third that is refused too, are no use
    const same = signing(['old'], REFUSED);
    await assert.rejects(trades(same.on), { message: 'Programmatic access token is invalid.' });
    assert.equal(same.asked.length, 1);
    const never = signing(['a', 'b', 'c', 'd'], REFUSED, REFUSED, REFUSED, REFUSED);
    await assert.rejects(trades(never.on), { message: 'Programmatic access token is invalid.' });
    assert.deepEqual(never.heard, [{ account }, refused('a'), refused('b')]);
    // where none comes, nothing has run, unless it was running already
    const gives = (up: PageSnowflake['signIn'], on: PageSnowflake): PageSnowflake => ({ ...on, signIn: (of) => (of.refused ? up(of) : on.signIn(of)) });
    const none = (): Promise<never> => Promise.reject(new Error('not signed in'));
    await assert.rejects(trades(gives(none, inTurn(REFUSED).on)), { message: 'not signed in' });
    await assert.rejects(trades(gives(none, inTurn([202, { statementHandle: 'one' }], REFUSED).on)), { message: 'how the query ended is not known (not signed in)' });
  });

  it('hands its values over beside one statement, which the plan names each in once, and a pivot its keys as one of them', async () => {
    const PIVOT = '{least: Integer[1]|#TDS\n  k:String, g:String, v:Integer\n  x, a, 1\n#->filter(r|$r.v >= $least)->pivot(~[k], ~[total: x|$x.v + $least : y|$y->sum()])}';
    const { root } = JSON.parse(await planner.queryPlan(VALUES, await planner.queryParse(PIVOT), runtime)) as { root: Record<'keys' | 'body', { statement: string; named: { statement: string; values: object[]; regions?: { start: number; end: number; counters: number[] }[] } }> };
    const keys = [['it\'s "x"', 'it\'s "x"__|__total'], ['y\\', 'y\\__|__total']];
    const answers = inTurn([200, { data: keys, resultSetMetaData: described('text', 'text') }], [200, { data: [['a', '2', '3']], resultSetMetaData: described('text', 'fixed', 'fixed') }]);
    const sent: { readonly statement: string; readonly bindings: object; readonly parameters: object }[] = [];
    const heard: PageSnowflake = { ...answers.on, fetch: (to, init) => {
      sent.push(JSON.parse(String(init!.body)) as (typeof sent)[number]);
      return answers.on.fetch!(to, init);
    } };
    const answered = await query(heard, PIVOT, undefined, { least: 1n });
    assert.deepEqual(answered, { shape: 'RELATION', columns: [['g', 'String'], ['it\'s "x"__|__total', 'Integer'], ['y\\__|__total', 'Integer']].map(([name, type]) => ({ name, type })), rows: [['a', 2, 3]] });
    const text = (value: string) => ({ type: 'TEXT', value });
    assert.deepEqual(sent.map(({ bindings, parameters }) => [bindings, parameters]), [
      [{ 1: text('1') }, { MULTI_STATEMENT_COUNT: '0' }],
      [{ 1: text('1'), 2: text(JSON.stringify(keys.map(([key]) => key))) }, { MULTI_STATEMENT_COUNT: '0' }],
    ]);
    // the plan's own texts: the body's written once a key, whose place in the list it reads
    const { statement, values, regions } = root.body.named;
    const [each] = regions!;
    const copy = (k: number): string => [...each!.counters, each!.end].map((to, i) => statement.slice([each!.start, ...each!.counters][i], to)).join(String(k));
    assert.deepEqual(values, [{ _type: 'parameter', name: 'least' }, { _type: 'keys', cell: 0 }]);
    assert.deepEqual(sent.map((s) => s.statement), [root.keys.named.statement, `${statement.slice(0, each!.start)}, ${copy(0)}, ${copy(1)}${statement.slice(each!.end)}`]);
    // what fails in it is said without the words of the procedure that ran it
    const failed = inTurn([422, { code: '100038', message: `Uncaught exception of type 'STATEMENT_ERROR' on line 4 at position 24 : Uncaught exception of type 'STATEMENT_ERROR' on line 1 at position 6 : Numeric value 'x' is not recognized` }]);
    await assert.rejects(query(failed.on, '{n: Integer[1]|$n + 1}', undefined, { n: 1 }), { message: "Numeric value 'x' is not recognized" });
  });

  it('is refused by name, before anybody is signed in, for a value it lacks, one it does not take, one whose type is not said, and rows of its own', async () => {
    const nobody: PageSnowflake = { signIn: () => assert.fail('no token is asked for'), fetch: () => assert.fail('nothing is sent') };
    await assert.rejects(query(nobody, '{n: Integer[1], s: String[1]|$n + $s->length()}', undefined, { s: 1 }), (e: unknown) => e instanceof ParameterRefusal
      && e.message === `no value for the parameter(s) n:Integer[1]; values their parameters do not take: [parameter 's' (String[1]): given 1 (number): a String is a string]`);
    await assert.rejects(query(nobody, '{x: Number[1]|$x * 2}', undefined, { x: 1.5 }), (e: unknown) => e instanceof PlanRefusal
      && e.message === 'Snowflake takes no Number from a page, whose own type it cannot tell: declare it an Integer, a Decimal or a Float');
    await assert.rejects(query(nobody, `|sourceUrl('data:application/json,[{"ID": 1}]')->extend(~[ID: r|cast(get($r.data, 'ID'), @Integer)])->select(~[ID])`), (e: unknown) => e instanceof PlanRefusal
      && e.message === 'rows that the query itself holds are not handed over to Snowflake from here');
    // a value that the plan holds itself is asked of nobody
    assert.deepEqual(await query(nobody, '|true'), { shape: 'VALUE', columns: [{ name: 'value', type: 'Boolean' }], rows: [[true]] });
  });
});

describe("a page's commands on Snowflake", () => {
  it('go as one request, the plan whole, by the person signed in, and answer its rows by their types', async () => {
    // a script's Booleans are digits, as the account answered them
    const { on: snowflake, asked } = standIn(2, { rows: [['TRADE', '1', '0', '2', '2', '0', '9007199254740993'], ['FILL', '1', '1', null, null, null, null]] });
    const answered = await runsOnSnowflake(snowflake, planner).deploymentRun(MODEL, FIXTURE.deployment, AT);
    assert.deepEqual(answered.columns.map((c) => c.name), ['dataset', 'batch', 'already_landed', 'incoming', 'inserted', 'updated', 'terminated']);
    assert.deepEqual(answered.rows, [['TRADE', 1, false, 2, 2, 0, 9007199254740993n], ['FILL', 1, true, null, null, null, null]]);
    await assert.rejects(runsOnSnowflake(standIn(0, { rows: [['TRADE', '1', 'Y']] }).on, planner).deploymentRun(MODEL, FIXTURE.deployment, AT), { message: "Snowflake answered 'Y' for a Boolean" });
    const at = 'https://my_org-acme.us-east-2.aws.snowflakecomputing.com/api/v2/statements';
    assert.ok(asked.every((a) => a.url.startsWith(at)));
    assert.deepEqual(asked.map((a) => asks(a.method, a.url)), ['POST ?requestId=ID', 'GET /whole', 'GET /whole', 'GET /whole', 'GET /last']);
    assert.deepEqual(asked.map((a) => [a.headers.Authorization, a.headers['X-Snowflake-Authorization-Token-Type']]), [1, 2, 3, 4, 5].map((n) => [`Bearer token-${n}`, 'OAUTH']));
    // every statement of the plan, in its order, and nothing else; the names as Snowflake reads them where they are written
    const plan = JSON.parse((await planner.deploymentPlan(MODEL, FIXTURE.deployment, AT)).plan) as { root: { steps: { steps?: { _type: string; sql?: string }[]; sql?: { statement: string; target: { session: string[] } } }[] } };
    const [load, answers] = plan.root.steps;
    assert.deepEqual(load!.steps!.map((s) => s._type), ['statement', 'located']);
    const { statement, ...where } = asked[0]!.body!;
    assert.deepEqual(statement.split('\n;\n'), [...answers!.sql!.target.session, load!.steps![0]!.sql, answers!.sql!.statement]);
    assert.deepEqual(where, { database: 'LAKE', warehouse: 'LOAD_WH', role: 'Loader', parameters: { MULTI_STATEMENT_COUNT: '0' } });
  });

  it('refresh and deploy as they load', async () => {
    for (const command of [{ refresh: { ingest: 'feed::Views' } }, { deploy: {} }] as const) {
      const { on: snowflake, asked } = standIn(0, { rows: [] });
      assert.deepEqual((await runsOnSnowflake(snowflake, planner).deploymentRun(MODEL, FIXTURE.deployment, command)).rows, []);
      assert.match(asked[0]!.body!.statement, 'refresh' in command ? /BY_SYMBOL/ : /CREATE OR REPLACE VIEW/);
    }
  });

  it('refresh again where what they read of another team moved, and give up in the end', async () => {
    const model = `${MODEL}\n###Lakehouse\nIngest feed::Kept [ OVER( |#P{feed::desk.trades}#->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]\nDeployment feed::Keeps { deploys: [ feed::Kept ]; history: feed::History; }\n`;
    const command = { refresh: { ingest: 'feed::Kept' } } as const;
    const plan = JSON.parse((await planner.deploymentPlan(model, 'feed::Keeps', command)).plan) as { root: { steps: { sql?: { sites: { n: number; kind: string }[] } }[] } };
    const site = plan.root.steps.at(-1)!.sql!.sites.find((s) => s.kind === 'PRODUCT_MOVED')!.n;
    const moved = (sent: string): string => among(`Uncaught exception of type 'STATEMENT_ERROR' on line 4 at position 6 : Numeric value '${RAISE.SENTINEL}${RAISE.TOKEN}${site}${RAISE.SENTINEL}' is not recognized`,
      sent.slice(0, sent.lastIndexOf('\n;\n') + 3).split('\n').length);
    const after = (times: number): { readonly on: PageSnowflake; readonly ran: () => number } => {
      let ran = 0;
      let sent = '';
      return { ran: () => ran, on: {
        signIn: async () => ({ token: 't', kind: 'OAUTH' }),
        fetch: async (input, init) => {
          if (init!.method === 'POST') {
            sent = (JSON.parse(String(init!.body)) as { readonly statement: string }).statement;
            return new Response(JSON.stringify({ statementHandle: `whole${++ran}` }), { status: 202 });
          }
          if (String(input).includes('last')) return new Response(JSON.stringify({ data: [['OVER']], resultSetMetaData: AS_A_LOAD }));
          return ran > times ? new Response(JSON.stringify({ statementHandles: ['last'] })) : new Response(JSON.stringify({ message: moved(sent) }), { status: 422 });
        },
      } };
    };
    const twice = after(2);
    assert.equal((await runsOnSnowflake(twice.on, planner).deploymentRun(model, 'feed::Keeps', command)).rows[0]![0], 'OVER');
    assert.equal(twice.ran(), 3);
    const always = after(100);
    await assert.rejects(runsOnSnowflake(always.on, planner).deploymentRun(model, 'feed::Keeps', command),
      { message: 'feed::desk.trades changed while feed::Kept was refreshed: refresh it again' });
    assert.equal(always.ran(), 6);
  });

  it('go on to what follows them, each a request of its own, until one is stopped', async () => {
    const moved: DeploymentCommand = { load: { ingest: 'feed::Moves', request: 'moves-1', files: [{ dataset: 'MOVE', address: '@LANDING/moves.csv' }] } };
    // each request answers its number, but for those `ends` says
    const following = (ends: Readonly<Record<number, () => Response>>): { readonly on: PageSnowflake; readonly sent: string[] } => {
      const sent: string[] = [];
      return { sent, on: {
        signIn: async () => ({ token: 't', kind: 'OAUTH' }),
        fetch: async (input, init) => {
          const [, whole, last] = /\/statements\/(?:whole(\d+)|last(\d+))/.exec(String(input)) ?? [];
          if (whole !== undefined) return ends[Number(whole)]?.() ?? new Response(JSON.stringify({ statementHandles: [`last${whole}`] }));
          if (last !== undefined) return new Response(JSON.stringify({ data: [[`of ${last}`]], resultSetMetaData: AS_A_LOAD }));
          sent.push((JSON.parse(String(init!.body)) as { readonly statement: string }).statement);
          return new Response(JSON.stringify({ statementHandle: `whole${sent.length}` }), { status: 202 });
        },
      } };
    };
    const went = async (on: PageSnowflake, signal?: AbortSignal): Promise<unknown> => {
      const { rows, next } = await runsOnSnowflake(on, planner).deploymentRun(MODEL, FIXTURE.deployment, moved, signal);
      return [rows[0]![0], ...next.map((n) => [n.name, 'answer' in n ? n.answer.rows[0]![0] : n.failed])];
    };
    const { on: snowflake, sent } = following({ 3: () => new Response(JSON.stringify({ message: 'LOW is locked' }), { status: 422 }) });
    assert.deepEqual(await went(snowflake), ['of 1', ['feed::Moves', 'of 2'], ['feed::Low', 'LOW is locked'], ['feed::Busy', 'of 4'],
      ['feed::Calls', 'it reads the views of feed::Low, not refreshed']]);
    const plan = async (command: DeploymentCommand): Promise<string> => (await planner.deploymentPlan(MODEL, FIXTURE.deployment, command)).plan;
    for (const [i, ingest] of ['feed::Moves', 'feed::Low', 'feed::Busy'].entries()) {
      const { root } = JSON.parse(await plan({ refresh: { ingest } })) as { readonly root: { readonly steps: readonly { readonly sql: { readonly statement: string } }[] } };
      assert.ok(sent[i + 1]!.endsWith(root.steps.at(-1)!.sql.statement), `${ingest}'s own plan is sent`);
    }
    const stop = new AbortController();
    const { on: stopped, sent: before } = following({ 2: () => {
      if (stop.signal.aborted) return new Response(JSON.stringify({ code: '000604', message: 'SQL execution canceled' }), { status: 422 });
      stop.abort(new Error('the person stopped it'));
      return new Response('{}', { status: 202 });
    } });
    assert.deepEqual(await went(stopped, stop.signal), ['of 1', ['feed::Moves', 'the person stopped it'], ['feed::Low', 'it reads the views of feed::Moves, not refreshed'],
      ['feed::Busy', 'the person stopped it'], ['feed::Calls', 'it reads the views of feed::Low, not refreshed']]);
    assert.equal(before.length, 2, 'nothing is sent after the stop');
  });

  it("say a refusal in lite's words by the plan's own meaning, and any other failure in Snowflake's", async () => {
    const refused = (message: string, status?: number): Promise<unknown> =>
      runsOnSnowflake(standIn(1, { refused: message, ...(status === undefined ? {} : { status }) }).on, planner).deploymentRun(MODEL, FIXTURE.deployment, AT);
    const plan = JSON.parse((await planner.deploymentPlan(MODEL, FIXTURE.deployment, AT)).plan) as { root: { steps: { sql?: { sites: { n: number; kind: string }[] } }[] } };
    const site = plan.root.steps[1]!.sql!.sites.find((s) => s.kind === 'FILE_NOT_THERE')!.n;
    await assert.rejects(refused(among(`Uncaught exception of type 'STATEMENT_ERROR' on line 4 at position 6 : Numeric value '${RAISE.SENTINEL}${RAISE.TOKEN}${site}${RAISE.SENTINEL}' is not recognized`)),
      { message: "there is no file at '@LANDING/2026-12-22/trades.csv'" });
    await assert.rejects(refused(among("SQL compilation error:\nStage 'LANDING' does not exist or not authorized.")),
      { message: "SQL compilation error:\nStage 'LANDING' does not exist or not authorized." });
    await assert.rejects(refused('JWT token is invalid.', 401), { message: 'JWT token is invalid.' });
  });

  it("say which of a deploy's checks refused, by the line Snowflake says its statement begins on", async () => {
    const two = MODEL.replace('feed::desk ]; history', 'feed::desk, feed::Risk ]; history').replace('###Relational', `DataProduct feed::Risk
{ title: 'Risk' accessPoints: [ tables ('Its tables') [ quotes ('Every quote'): LH(|#I{feed::Quotes.QUOTE}#) ] ] }
###Relational`);
    const plan = JSON.parse((await planner.deploymentPlan(two, FIXTURE.deployment, { deploy: {} })).plan) as { root: { steps: { _type: string;
      sql: { statement: string; sites?: { n: number; kind: string; operands: { string?: string }[] }[]; target: { session: string[] } } }[] } };
    let line = 1 + plan.root.steps[0]!.sql.target.session.reduce((lines, s) => lines + s.split('\n').length + 1, 0);
    const said: string[] = [];
    for (const step of plan.root.steps) {
      // the first reason a check may give of an access point of each product and its last column's, and any of a table's
      const some = ['feed::desk.trades', 'feed::Risk.quotes'].flatMap((point) => {
        const sites = (step.sql.sites ?? []).filter((site) => site.operands[0]?.string === point);
        return [sites[0], sites.findLast((site) => site.kind === 'DEPLOYED_COLUMN_CHANGED')].flatMap((site) => site?.n ?? []);
      });
      for (const n of step._type !== 'check' ? [] : some.length > 0 ? some : [1]) {
        const { on: snowflake } = standIn(0, { refused: among(`Uncaught exception of type 'STATEMENT_ERROR' on line 1 at position 9 : Numeric value '${RAISE.SENTINEL}${RAISE.TOKEN}${n}${RAISE.SENTINEL}' is not recognized`, line) });
        said.push(await runsOnSnowflake(snowflake, planner).deploymentRun(two, FIXTURE.deployment, { deploy: {} }).then(() => 'deployed', (e: Error) => e.message));
      }
      line += step.sql.statement.split('\n').length + 1;
    }
    assert.deepEqual(said.filter((words) => words.startsWith('the access point')).map((words) => /^the access point (\S+) is deployed as (\S+), (and something of that name is there|where \S+ has another type)/.exec(words)?.slice(1)),
      // the names are asked first, then the types
      ([['and something of that name is there', 'and something of that name is there'], ['where ID has another type', 'where SYMBOL has another type']] as const)
        .flatMap(([trades, quotes]) => [
          ...[trades, 'where AT has another type'].map((why) => ['feed::desk.trades', 'FEED__DESK.TRADES', why]),
          ...[quotes, 'where LAKE_OUT_ID has another type'].map((why) => ['feed::Risk.quotes', 'FEED__RISK.QUOTES', why]),
        ]));
  });

  it('are stopped in Snowflake too where the page stops them', async () => {
    const { on: snowflake, asked } = standIn(Infinity, {});
    const stop = new AbortController();
    const running = runsOnSnowflake(snowflake, planner).deploymentRun(MODEL, FIXTURE.deployment, AT, stop.signal);
    setTimeout(() => stop.abort(new Error('the person stopped it')), 300);
    await assert.rejects(running, { message: 'the person stopped it' });
    assert.deepEqual(asked.slice(-2).map((a) => `${a.method} ${a.url.replace(/^.*\/statements/, '')}`), ['POST /whole/cancel', 'GET /whole'], 'asked to stop, and asked whether it did');
    // one that had ended by then is answered: it has landed
    const late = new AbortController();
    const { on: ending, asked: requests } = inTurn(TAKEN, [202, {}], [422, { message: 'it has ended' }], DONE, ROWS);
    setTimeout(() => late.abort(new Error('too late')), 50);
    assert.deepEqual((await runsOnSnowflake(ending, planner).deploymentRun(MODEL, FIXTURE.deployment, AT, late.signal)).rows, [['TRADE', 1, false, 2, 2, 0, 0]]);
    assert.equal(requests[2], 'POST /whole/cancel');
    // and one that Snowflake was too busy to take is asked again
    const again = new AbortController();
    const { on: busy, asked: more } = inTurn(TAKEN, [202, {}], [429, { message: 'Too many requests' }], [202, {}], [200, {}], [422, { code: '000604', message: 'SQL execution canceled' }]);
    setTimeout(() => again.abort(new Error('stopped')), 50);
    await assert.rejects(runsOnSnowflake(busy, planner).deploymentRun(MODEL, FIXTURE.deployment, AT, again.signal), { message: 'stopped' });
    assert.deepEqual(more.slice(1), ['GET /whole', 'POST /whole/cancel', 'GET /whole', 'POST /whole/cancel', 'GET /whole']);
    const early = standIn(0, { rows: [] });
    await assert.rejects(runsOnSnowflake(early.on, planner).deploymentRun(MODEL, FIXTURE.deployment, AT, AbortSignal.abort(new Error('before it began'))), { message: 'before it began' });
    assert.deepEqual(early.asked, []);
  });

  it('are waited for where Snowflake answers that it is asked too often', async () => {
    const busy = [429, { message: 'Too many requests' }] as const;
    const { on: snowflake, asked } = inTurn(TAKEN, busy, DONE, busy, ROWS);
    assert.deepEqual((await runsOnSnowflake(snowflake, planner).deploymentRun(MODEL, FIXTURE.deployment, AT)).rows, [['TRADE', 1, false, 2, 2, 0, 0]]);
    assert.deepEqual(asked, ['POST ?requestId=ID', 'GET /whole', 'GET /whole', 'GET /last', 'GET /last']);
    // one that ends while it is waited for is asked after no more
    const soon = inTurn(DONE, ROWS);
    assert.deepEqual((await runsOnSnowflake(soon.on, planner).deploymentRun(MODEL, FIXTURE.deployment, AT)).rows, [['TRADE', 1, false, 2, 2, 0, 0]]);
    assert.deepEqual(soon.asked, ['POST ?requestId=ID', 'GET /last']);
    await assert.rejects(runsOnSnowflake(inTurn(busy).on, planner).deploymentRun(MODEL, FIXTURE.deployment, AT), { message: 'Too many requests' }, 'one not taken is a refusal');
  });

  it('say that they may have landed where how they ended is not learnt, and that they are refused where they were not taken', async () => {
    const said = (on: PageSnowflake): Promise<string> => runsOnSnowflake(on, planner).deploymentRun(MODEL, FIXTURE.deployment, AT).then(() => 'answered', (e: Error) => e.message);
    const notKnown = (why: string): string => `How the command ended is not known (${why}): it may still be running, or have landed. The same command again lands nothing twice.`;
    assert.equal(await said(inTurn(TAKEN, [503, '<html>busy</html>']).on), notKnown('Snowflake answered 503'));
    assert.equal(await said(inTurn([504, '<html>slow</html>']).on), notKnown('Snowflake answered 504'));
    assert.equal(await said(inTurn(TAKEN, [401, { message: 'JWT token is invalid.' }]).on), notKnown('JWT token is invalid.'));
    let asked = 0;
    const signedOut = { ...inTurn(TAKEN).on, signIn: async () => (asked++ === 0 ? { token: 't', kind: 'OAUTH' as const } : assert.fail('signed out')) };
    assert.equal(await said(signedOut), notKnown('signed out'));
    assert.equal(await said({ signIn: () => Promise.reject(new Error('nobody signed in')) }), 'nobody signed in', 'nothing was sent');
    assert.equal(await said(inTurn([404, '<html>no such account</html>']).on), 'Snowflake answered 404');
  });

  it('are refused by name, before anybody is signed in, where a page cannot run them', async () => {
    const nobody: PageSnowflake = { signIn: () => assert.fail('no token is asked for'), fetch: () => assert.fail('nothing is sent') };
    const held: DeploymentCommand = { load: { ingest: 'feed::Trades', files: [{ dataset: 'TRADE', name: 'trades.csv', size: 1, digest: 'a'.repeat(64) }] } };
    await assert.rejects(runsOnSnowflake(nobody, planner).deploymentRun(MODEL, FIXTURE.deployment, held), (e: unknown) => e instanceof PlanRefusal
      && e.message === "the file 'trades.csv' is sent to its database by its runner, and a page sends this one none: name it by the address its database reads it at");
    await assert.rejects(runsOnSnowflake(nobody, planner).deploymentRun(on("type: DuckDB; specification: DuckDB { path: 'h.duckdb'; }; auth: Test;"), FIXTURE.deployment, { deploy: {} }),
      { message: 'a plan of a DuckDB database is not run on this Snowflake one' });
    // the token goes to the account's address: a model that would send it elsewhere is refused
    for (const account of ['evil.example/x?', 'evil.example#', 'u@evil.example', 'evil.example:443/']) {
      await assert.rejects(runsOnSnowflake(nobody, planner).deploymentRun(cloud(`name: 'l'; account: '${account}'; warehouse: 'w'; region: 'r';`), FIXTURE.deployment, { deploy: {} }),
        { message: `'${account}' is no part of a Snowflake account's address` });
    }
    await assert.rejects(runsOnSnowflake(nobody, planner).deploymentRun(cloud("name: 'l'; account: 'a'; warehouse: 'w'; region: 'r'; accountType: Private;"), FIXTURE.deployment, { deploy: {} }),
      { message: "connection 'feed::History' names the account type Private: Snowflake's are VPS and MultiTenant" });
  });
});

/** What the store of the tests below has taken, by where each file is, and what it was asked by. */
const kept = new Map<string, Buffer>();
/** S3's side of one upload, as AWS documents it: a link that has ended is refused, bytes of another SHA-256 than the one sent
 *  beside them too, and a file sent with `If-None-Match: *` where one is; one it keeps is answered with its SHA-256. */
const store = createServer((asked, answer) => {
  void asked.toArray().then((parts) => {
    const bytes = Buffer.concat(parts as Buffer[]);
    const { pathname, searchParams } = new URL(asked.url!, 'http://store');
    const refuse = (status: number, code: string, message: string): void => {
      answer.writeHead(status, { 'Content-Type': 'application/xml' }).end(`<?xml version="1.0" encoding="UTF-8"?>\n<Error><Code>${code}</Code><Message>${message}</Message>`
        + `<StringToSign>${asked.url}</StringToSign><RequestId>4442587FB7D0A2F9</RequestId></Error>`);
    };
    const digest = createHash('sha256').update(bytes).digest('base64');
    if (searchParams.get('X-Amz-Expires') === '0') return refuse(403, 'AccessDenied', 'Request has expired');
    if (asked.headers['x-amz-checksum-sha256'] !== digest) return refuse(400, 'BadDigest', 'The SHA256 you specified did not match the calculated checksum.');
    if (asked.headers['if-none-match'] === '*' && kept.has(pathname)) return refuse(412, 'PreconditionFailed', 'At least one of the pre-conditions you specified did not hold');
    kept.set(pathname, bytes);
    answer.writeHead(200, searchParams.has('silent') ? {} : { 'x-amz-checksum-sha256': digest }).end();
  });
});
const SECRET = 'X-Amz-Signature=5a1f';

describe("a file chosen on the person's computer, for Snowflake", () => {
  let at: string;
  before(async () => {
    await new Promise<void>((done) => { store.listen(0, '127.0.0.1', done); });
    at = `http://127.0.0.1:${(store.address() as AddressInfo).port}`;
  });
  after(() => { store.close(); });

  const base64 = (hex: string): string => Buffer.from(hex, 'hex').toString('base64');
  const bytes = (text: string): Uint8Array => new TextEncoder().encode(text);
  let given = 0;
  /** The link a company's own service would give, for a folder of this file's own; `other`, what it gives otherwise. */
  const linking = (other: (its: FileLink, folder: number) => Partial<FileLink> = () => ({})): { readonly link: NonNullable<PageSnowflake['link']>; readonly asked: object[] } => {
    const asked: object[] = [];
    return { asked, link: async (file) => {
      asked.push(file);
      const folder = ++given;
      const its = { link: `${at}/lake/lite/${folder}/${encodeURIComponent(file.name)}?X-Amz-Expires=900&${SECRET}`,
        headers: { 'x-amz-checksum-sha256': base64(file.digest), 'If-None-Match': '*' }, address: `@LANDING/lite/${folder}/${file.name}` };
      return { ...its, ...other(its, folder) };
    } };
  };
  /** A page signed in to `snowflake` that sends its files by `link`. */
  const page = (snowflake: PageSnowflake, link?: PageSnowflake['link']): PageSnowflake => ({ signIn: snowflake.signIn, ...(link && { link }),
    fetch: (to, init) => (String(to).startsWith('https://my_org-acme.') ? snowflake.fetch!(to, init) : fetch(to, init)) });
  const load = (ingest: string, dataset: string, name: string, text: string): SnowflakeCommand => ({ load: { ingest, files: [{ dataset, name, bytes: bytes(text) }] } });
  const TRADES = 'ID,SYMBOL,QTY,PX,AT\na,AAPL,10,,\n';
  const MOVES = 'ID,SKU,QTY\na,X,10\n';

  it('is sent once by its link as it is, and loaded from there by its SHA-256, by a load that takes it away', async () => {
    const { on: snowflake, asked } = standIn(0, { rows: [['MOVE', '1', '0', '1', '1', '0', '0']] });
    const { link, asked: links } = linking();
    const before = kept.size;
    const answered = await runsOnSnowflake(page(snowflake, link), planner).deploymentRun(MODEL, FIXTURE.deployment, load('feed::Moves', 'MOVE', "the day's (1).csv", MOVES));
    assert.deepEqual(answered.rows, [['MOVE', 1, false, 1, 1, 0, 0]]);
    assert.deepEqual([answered.next.length, kept.size - before], [4, 1], 'what follows the load is sent no file');
    const digest = createHash('sha256').update(MOVES).digest('hex');
    assert.deepEqual(links, [{ name: "the day's (1).csv", size: MOVES.length, digest }]);
    assert.equal(String(kept.get(`/lake/lite/${given}/the%20day's%20(1).csv`)), MOVES);
    const address = `@LANDING/lite/${given}/the day's (1).csv`;
    const plan = JSON.parse((await planner.deploymentPlan(MODEL, FIXTURE.deployment, { load: { ingest: 'feed::Moves', files: [{ dataset: 'MOVE', address, digest, sent: true }] } })).plan) as
      { root: { steps: [unknown, { sql: { statement: string } }] } };
    const { statement } = asked[0]!.body!;
    assert.ok(statement.endsWith(plan.root.steps[1].sql.statement));
    assert.equal(statement.split(`REMOVE '${address.replaceAll("'", "''")}'`).length, 3, 'taken away where the load ends, and where it fails');
    assert.ok(!JSON.stringify(asked).includes(SECRET), 'nobody but the store is sent the link');
  });

  it('is loaded with what its batch says of itself, which goes on to the refresh whose ingest names the same class', async () => {
    const { on: snowflake, asked } = standIn(0, { rows: [['FILL', '1', '0', '1', '1', '0', '0']] });
    await runsOnSnowflake(page(snowflake, linking().link), planner).deploymentRun(MODEL, FIXTURE.deployment, { load: { ingest: 'feed::Fills',
      files: [{ dataset: 'FILL', name: 'fills.csv', bytes: bytes('ID,N\na,1\n') }], attributes: { businessDate: '2026-12-24' } } });
    const sent = asked.flatMap(({ body }) => (body === undefined ? [] : [body.statement]));
    assert.deepEqual(sent.map((s) => [/UPDATE "BATCH_LOCK_FEED__(\w+)"/.exec(s)?.[1], s.includes('2026-12-24')]), [['FILLS', true], ['FILLED', true], ['COUNT', false]]);
  });

  it("is sent by a link of lite's own server, asked for by its name, its size and its SHA-256", async () => {
    const { link } = linking();
    const asked: unknown[] = [];
    const lite = new LiteServer('/api', async (route, init) => {
      const file = JSON.parse(String(init!.body)) as { readonly name: string; readonly size: number; readonly digest: string };
      asked.push([route, file]);
      return new Response(JSON.stringify(await link(file)));
    });
    const { on: snowflake } = standIn(0, { rows: [['MOVE', '1', '0', '1', '1', '0', '0']] });
    await runsOnSnowflake(page(snowflake, (file) => lite.deploymentLink(file)), planner).deploymentRun(MODEL, FIXTURE.deployment, load('feed::Moves', 'MOVE', 'moves.csv', MOVES));
    assert.deepEqual(asked, [['/api/lite/v1/deployment/link', { name: 'moves.csv', size: MOVES.length, digest: createHash('sha256').update(MOVES).digest('hex') }]]);
    assert.equal(String(kept.get(`/lake/lite/${given}/moves.csv`)), MOVES);
  });

  it('has its lines checked before it is sent, where databases do not all read them alike', async () => {
    const { on: snowflake, asked } = standIn(0, { rows: [] });
    const before = kept.size;
    await assert.rejects(runsOnSnowflake(page(snowflake, linking().link), planner).deploymentRun(MODEL, FIXTURE.deployment, load('feed::Notes', 'NOTE', 'notes.csv', 'ID,SAID\na,"a \\n"\n')), /notes\.csv.* line 2/);
    assert.deepEqual([kept.size, asked.length], [before, 0], 'nothing was sent to anybody');
    await runsOnSnowflake(page(snowflake, linking().link), planner).deploymentRun(MODEL, FIXTURE.deployment, load('feed::Notes', 'NOTE', 'notes.csv', 'ID,SAID\na,"a \\" b"\n'));
    assert.equal(kept.size, before + 1);
  });

  it('is not loaded where its store does not have it, and nothing said then holds the link', async () => {
    const { on: snowflake, asked } = standIn(0, { rows: [] });
    const said = (link?: PageSnowflake['link'], signal?: AbortSignal): Promise<string> => runsOnSnowflake(page(snowflake, link), planner).deploymentRun(MODEL, FIXTURE.deployment,
      load('feed::Trades', 'TRADE', 'trades.csv', TRADES), signal).then(() => 'loaded', (e: Error) => { assert.equal(e.cause, undefined); return e.message; });
    const not = (why: string): string => `the file 'trades.csv' was not loaded: ${why}`;
    assert.equal(await said(linking((its) => ({ link: its.link.replace('Expires=900', 'Expires=0') })).link), not('its store answered 403 AccessDenied: Request has expired'));
    assert.equal(await said(linking((its) => ({ headers: { ...its.headers, 'x-amz-checksum-sha256': base64('0'.repeat(64)) } })).link),
      not('its store answered 400 BadDigest: The SHA256 you specified did not match the calculated checksum.'));
    kept.set('/lake/taken.csv', Buffer.from('another'));
    assert.equal(await said(linking(() => ({ link: `${at}/lake/taken.csv?${SECRET}` })).link), not('its store answered 412 PreconditionFailed: At least one of the pre-conditions you specified did not hold'));
    assert.equal(String(kept.get('/lake/taken.csv')), 'another');
    const silent = not('its store does not answer that it kept this very file (by x-amz-checksum-sha256, which it must let a page read)');
    assert.equal(await said(linking((its) => ({ link: `${its.link}&silent` })).link), silent);
    const nowhere = not('the store its link leads to could not be reached, or takes no file from this page');
    for (const link of [`http://127.0.0.1:1/lake/trades.csv?${SECRET}`, `no link at all, ${SECRET}`]) assert.equal(await said(linking(() => ({ link })).link), nowhere);
    assert.equal(await said(linking().link, AbortSignal.abort(new Error('the person stopped it'))), 'the person stopped it');
    assert.deepEqual(asked, [], 'Snowflake was asked nothing');
  });
});

describe("a file chosen on the person's computer, for Snowflake, by a page that is given no link", () => {
  const load = (ingest: string, dataset: string, name: string, bytes: Uint8Array): SnowflakeCommand => ({ load: { ingest, files: [{ dataset, name, bytes }] } });
  const bytes = (text: string): Uint8Array => new TextEncoder().encode(text);
  const trades = (text = 'ID,SYMBOL,QTY,PX,AT\na,AAPL,10,,\n'): SnowflakeCommand => load('feed::Trades', 'TRADE', "the day's (1).csv", bytes(text));
  const run = (on: PageSnowflake, command: SnowflakeCommand, signal?: AbortSignal) => runsOnSnowflake(on, planner).deploymentRun(MODEL, FIXTURE.deployment, command, signal);
  const answer = (status: number, body: object): Response => new Response(JSON.stringify(body), { status });
  const LANDED = { data: [['TRADE', '1', '0', '1', '1', '0', '0']], resultSetMetaData: AS_A_LOAD };
  /** Snowflake with the person's own storage in it, by where each file is. A load lands and takes away what it read, unless
   *  it `ends` otherwise; `wrote`, how many bytes it says it wrote of a file. A file is there once its writing has ended, which
   *  is asked after: at once, unless it is `slow`, and then as the page has it stopped, `done` by then or not. */
  const storing = (ends: () => Response | undefined = () => undefined, wrote = (text: string) => Buffer.byteLength(text), slow?: { readonly done: boolean }) => {
    const own = new Map<string, string>();
    const writing = new Map<string, () => Response>();
    const stops: number[] = [];
    const sent: { readonly statement: string; readonly bindings?: { readonly 1: { readonly type: string; readonly value: string } }; readonly parameters: object }[] = [];
    const signedIn: SignInAsked[] = [];
    const on: PageSnowflake = {
      signIn: async (of) => { signedIn.push(of); return { token: 't', kind: 'OAUTH' }; },
      fetch: async (to, init) => {
        const [, id, stop] = /\/statements\/([^/]+)(\/cancel)?$/.exec(String(to)) ?? [];
        if (stop !== undefined) {
          stops.push(sent.length);
          if (!slow!.done) writing.set(id!, () => answer(422, { code: '000604', message: 'SQL execution canceled' }));
          return answer(200, {});
        }
        if (id !== undefined) return slow !== undefined && stops.length === 0 ? answer(202, {}) : writing.get(id)!();
        const request = JSON.parse(String(init!.body)) as (typeof sent)[number];
        sent.push(request);
        const [, does, at] = /^(COPY INTO|REMOVE) '@~\/([^']*)'/.exec(request.statement) ?? [];
        if (does === 'COPY INTO') {
          assert.match(String(to), /&async=true$/, 'named as soon as Snowflake has it');
          writing.set(at!.split('/')[1]!, () => {
            own.set(at!, request.bindings![1].value);
            const size = String(wrote(own.get(at!)!));
            return answer(200, { data: [['1', size, size]], resultSetMetaData: described('fixed', 'fixed', 'fixed') });
          });
          return answer(202, { statementHandle: at!.split('/')[1] });
        }
        if (does === 'REMOVE') {
          for (const path of own.keys()) if (path.startsWith(at!)) own.delete(path);
          return answer(200, { data: [], resultSetMetaData: described('text', 'text') });
        }
        const otherwise = ends();
        if (otherwise !== undefined) return otherwise;
        for (const path of own.keys()) if (request.statement.includes(`'@~/${path}'`)) own.delete(path);
        return answer(200, LANDED);
      },
    };
    return { on, own, sent, signedIn, stops, asked: () => sent.map(({ statement }) => /^(COPY INTO|REMOVE)/.exec(statement)?.[0] ?? 'the load') };
  };

  it('is written, every byte of it, into a folder of its own in their storage, and loaded from there as the file it is', async () => {
    const text = '\ufeffID,SYMBOL,QTY,PX,AT\r\na,"A ""é"" 😀\\N",9007199254740993,,\n\n';
    const { on, own, sent, asked } = storing();
    const written: string[] = [];
    const answered = await run({ ...on, fetch: async (to, init) => {
      const said = await on.fetch!(to, init);
      if (own.size > 0) written.push(...own.keys());
      return said;
    } }, trades(text));
    assert.deepEqual(answered.rows, [['TRADE', 1, false, 1, 1, 0, 0]]);
    assert.deepEqual([asked(), own.size], [['COPY INTO', 'the load'], 0]);
    const [at] = written;
    const folder = /^legend-lite\/([0-9a-f-]{36})\/the day_s \(1\)\.csv$/.exec(at!)![1]!;
    const file = { dataset: 'TRADE', name: "the day's (1).csv", size: Buffer.byteLength(text), digest: createHash('sha256').update(text).digest('hex') };
    const plan = JSON.parse((await planner.deploymentPlan(MODEL, FIXTURE.deployment, { load: { ingest: 'feed::Trades', files: [{ ...file, folder }] } })).plan) as
      { root: { steps: [{ steps: { _type: string; sql?: string; ref?: { name: string }; delivery?: { statement: string; away: string } }[] }, { sql: { statement: string; target: { session: string[] } } }] } };
    const [{ steps }, { sql }] = plan.root.steps;
    assert.deepEqual(steps.map((s) => s._type), ['statement', 'statement', 'file']);
    assert.equal(steps[2]!.ref!.name, file.name);
    assert.deepEqual(sent[0], { statement: steps[2]!.delivery!.statement, database: 'LAKE', warehouse: 'LOAD_WH', role: 'Loader', parameters: { MULTI_STATEMENT_COUNT: '0' }, bindings: { 1: { type: 'TEXT', value: text } } });
    assert.deepEqual(sent[1]!.statement.split('\n;\n'), [...sql.target.session, steps[0]!.sql, steps[1]!.sql, sql.statement]);
    assert.ok(!('bindings' in sent[1]!) && sql.statement.includes(file.digest) && sql.statement.includes("the day''s (1).csv"));
  });

  it('has a folder of its own where a load has several, two of the same bytes too', async () => {
    const same = bytes('ID\na\n');
    const two = MODEL.replace('[\n  MOVE(', '[\n  SAME( ID: Varchar(20)[1] ) pk=[ ID ];\n  MOVE(');
    const { on, sent, asked } = storing();
    await runsOnSnowflake(on, planner).deploymentRun(two, FIXTURE.deployment, { load: { ingest: 'feed::Moves', files: [{ dataset: 'SAME', name: 'a.csv', bytes: same }, { dataset: 'MOVE', name: 'b.csv', bytes: same }] } });
    assert.deepEqual(asked().slice(0, 3), ['COPY INTO', 'COPY INTO', 'the load']);
    assert.equal(new Set(sent.slice(0, 2).map(({ statement }) => statement)).size, 2);
  });

  it('goes beside the others of its load, for which the person is asked once, and the first that failed is told', async () => {
    const files = ['a', 'b', 'c'].map((n) => ({ dataset: 'TRADE', name: `${n}.csv`, bytes: bytes(`ID,SYMBOL,QTY,PX,AT\n${n},AAPL,10,,\n`) }));
    const three: SnowflakeCommand = { load: { ingest: 'feed::Trades', files } };
    const { on, asked } = storing();
    let asking = 0;
    let all = (): void => {};
    const begun = new Promise<void>((done) => { all = done; });
    await run({
      signIn: async (of) => {
        assert.equal(++asking, 1);
        await new Promise((done) => setTimeout(done, 5));
        asking--;
        return on.signIn(of);
      },
      fetch: async (to, init) => {
        const said = await on.fetch!(to, init);
        if (asked().length === 3) all();
        // none is done until each has begun
        await begun;
        return said;
      },
    }, three);
    assert.deepEqual(asked(), ['COPY INTO', 'COPY INTO', 'COPY INTO', 'the load']);
    const short = storing(undefined, (text) => (text.includes('\na,') ? Buffer.byteLength(text) : 7));
    await assert.rejects(run(short.on, three), /^Error: the file 'b\.csv' was not loaded: Snowflake wrote 7 of its \d+ bytes/);
    assert.deepEqual([short.own.size, short.asked().includes('the load')], [0, false]);
  });

  it('is not sent where it has no bytes: its load alone is, which says whether that may be', async () => {
    for (const link of [undefined, () => assert.fail('no link is asked for')]) {
      const { on, asked } = storing();
      await run({ ...on, ...(link && { link }) }, load('feed::Trades', 'TRADE', 'none.csv', new Uint8Array(0)));
      assert.deepEqual(asked(), ['the load']);
    }
  });

  it('is refused by name, before anybody is signed in, where it is no text that Snowflake writes', async () => {
    const nobody: PageSnowflake = { signIn: () => assert.fail('no token is asked for'), fetch: () => assert.fail('nothing is sent') };
    const otherwise = '. Load it by the address Snowflake reads it at, from the command line or Python, or give the page a link to send it by';
    await assert.rejects(run(nobody, load('feed::Trades', 'TRADE', 'old.csv', Uint8Array.of(0x49, 0x44, 0x0a, 0xe9, 0x0a))),
      { message: "the file 'old.csv' was not loaded: it is not written in UTF-8, as a file is that this page sends to Snowflake. Save it so, or load it by the address Snowflake reads it at, from the command line or Python" });
    await assert.rejects(run(nobody, load('feed::Trades', 'TRADE', 'none.csv', new Uint8Array(1))), { message: `the file none.csv has 1 byte, and Snowflake writes no file of a text of fewer than 2${otherwise}` });
    await assert.rejects(run(nobody, load('feed::Trades', 'TRADE', 'large.csv', new Uint8Array(134_217_729))), { message: `the file large.csv has 134217729 bytes, and Snowflake takes 134217728 (128 MB) at most as a text${otherwise}` });
    const parquet = MODEL.replace('Ingest feed::Trades Delta<CSV(parseHeader=true, quoteCharacter=\'"\')>', 'Ingest feed::Trades Delta<Parquet>');
    assert.notEqual(parquet, MODEL);
    await assert.rejects(runsOnSnowflake(nobody, planner).deploymentRun(parquet, FIXTURE.deployment, load('feed::Trades', 'TRADE', 'trades.parquet', bytes('PAR1'))),
      { message: `the file trades.parquet is a Parquet file, whose bytes are no text${otherwise}` });
    // its lines are checked where databases do not all read them alike, as one sent by a link has them
    await assert.rejects(run(nobody, load('feed::Notes', 'NOTE', 'notes.csv', bytes('ID,SAID\na,"a \\n"\n'))), /notes\.csv.* line 2/);
  });

  it('is taken away by the page where its load does not land, and left to one that may be running; nobody is asked to sign in for it', async () => {
    const refused = storing(() => answer(422, { message: "Schema 'FEED' does not exist or not authorized." }));
    await assert.rejects(run(refused.on, trades()), { message: "Schema 'FEED' does not exist or not authorized." });
    assert.deepEqual([refused.asked(), refused.own.size], [['COPY INTO', 'the load', 'REMOVE'], 0]);
    // stopped as its load is waited for, which is then asked after by the same request
    const stop = new AbortController();
    const stopped = storing(() => {
      if (stop.signal.aborted) return answer(200, { code: '000604', message: 'SQL execution canceled' });
      stop.abort(new Error('the person stopped it'));
      throw stop.signal.reason;
    });
    await assert.rejects(run(stopped.on, trades(), stop.signal), { message: 'the person stopped it' });
    assert.deepEqual([stopped.asked(), stopped.own.size], [['COPY INTO', 'the load', 'the load', 'REMOVE'], 0]);
    // how the load ended is not known: it may be reading the file
    const lost = storing(() => answer(503, {}));
    await assert.rejects(run(lost.on, trades()), { kind: 'OUTCOME_UNKNOWN' });
    assert.deepEqual([lost.asked(), lost.own.size], [['COPY INTO', 'the load'], 1]);
    // a token that ends in between: the person is asked for another once, and not to take the file away
    const ended = storing(() => answer(401, { message: 'Programmatic access token is invalid.' }));
    const heard: SignInAsked[] = [];
    await assert.rejects(run({ ...ended.on, signIn: async (of) => {
      heard.push(of);
      if (of.refused !== undefined) throw new Error('You are not signed in to Snowflake.');
      return { token: 't', kind: 'OAUTH' };
    } }, trades()), { message: 'You are not signed in to Snowflake.' });
    assert.deepEqual([heard.filter((of) => of.refused !== undefined).length, ended.asked(), ended.own.size], [1, ['COPY INTO', 'the load', 'REMOVE'], 0]);
    // whoever never signed in sent nothing
    const none = storing();
    await assert.rejects(run({ ...none.on, signIn: () => Promise.reject(new Error('You are not signed in to Snowflake.')) }, trades()), { message: "the file 'the day's (1).csv' was not loaded: You are not signed in to Snowflake." });
    assert.deepEqual(none.sent, []);
  });

  it('is not loaded where it did not arrive whole, or its sending is cut or stopped, and is then sent once and no more', async () => {
    const not = (why: string): string => `the file 'the day's (1).csv' was not loaded: ${why}`;
    const short = storing(undefined, () => 7);
    await assert.rejects(run(short.on, trades()), { message: not(`Snowflake wrote 7 of its ${Buffer.byteLength('ID,SYMBOL,QTY,PX,AT\na,AAPL,10,,\n')} bytes`) });
    assert.deepEqual([short.asked(), short.own.size], [['COPY INTO', 'REMOVE'], 0]);
    const cut = storing();
    await assert.rejects(run({ ...cut.on, fetch: async (to, init) => {
      const said = await cut.on.fetch!(to, init);
      if (cut.sent.length === 1) throw new TypeError('Failed to fetch');
      return said;
    } }, trades()), { message: not('Failed to fetch') });
    assert.deepEqual([cut.asked(), cut.own.size], [['COPY INTO', 'REMOVE'], 0]);
    const stop = new AbortController();
    const stopped = storing();
    await assert.rejects(run({ ...stopped.on, fetch: async (to, init) => {
      const said = await stopped.on.fetch!(to, init);
      if (stopped.sent.length > 1) return said;
      stop.abort(new Error('the person stopped it'));
      throw stop.signal.reason;
    } }, trades(), stop.signal), { message: 'the person stopped it' });
    assert.deepEqual([stopped.asked(), stopped.own.size], [['COPY INTO', 'REMOVE'], 0]);
  });

  it('is stopped in Snowflake first where the page stops it as it is written there, and what was written by then goes', async () => {
    for (const done of [false, true]) {
      const stop = new AbortController();
      setTimeout(() => stop.abort(new Error('the person stopped it')), 50);
      const { on, own, stops, asked } = storing(undefined, undefined, { done });
      await assert.rejects(run(on, trades(), stop.signal), { message: 'the person stopped it' });
      assert.deepEqual([asked(), stops, own.size], [['COPY INTO', 'REMOVE'], [1], 0], 'stopped before it is taken away');
    }
  });
});
