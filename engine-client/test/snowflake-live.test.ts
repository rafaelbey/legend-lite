// A PAGE'S QUERIES AND COMMANDS ON A SNOWFLAKE ACCOUNT (doors/snowflake.ts), by the account whose properties file the run
// names, as //core:history_loads_snowflake_test has it: the values that every runner of a query answers alike, an answer in
// parts, a query stopped; a load of a file on a stage, the same again, a refresh, a deploy, a load of a file the person
// chose, by a link and as a text, and what is refused, each sent by the page's own door over HTTPS. Everything is made in two
// schemas of the test's own, dropped after, and in the user's own storage under names of the test's own, taken away after.
// By hand and with the label run-cloud: a run needs the account and costs money.

import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { after, before, describe, it } from 'node:test';

import { runsOnSnowflake, type PageSnowflake } from '../src/doors/snowflake.ts';
import type { WasmGrammar } from '../src/legend/wasm-grammar.ts';
import { loadPlanner } from './planner.ts';
import { ACCOUNT, asked as askedAs, connection, endOf, signedIn } from './snowflake-account.ts';
import { cases, given, holds, modelOn, runtime } from './typed-answers.ts';
import { unplannedPlan } from './unplanned.ts';

const OWN = `lite_page_${randomUUID().slice(0, 8)}`;
const MODEL = `###Lakehouse
Ingest ${OWN}::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly datasetGroup=${OWN}
[ TRADE( ID: Varchar(20)[1], SYMBOL: Varchar(12)[1], QTY: BigInt[1] ) pk=[ ID ]; ]
Ingest ${OWN}::Notes Delta<CSV(parseHeader=true, quoteCharacter='"', escapeCharacter='\\\\')> writeMode=BatchMilestoned datasetGroup=${OWN}
[ NOTE( ID: Varchar(20)[1], SAID: Varchar(12) ) pk=[ ID ]; ]
Ingest ${OWN}::Lines Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly datasetGroup=${OWN}
[ LINE( ID: Varchar(20)[1], SAID: Varchar(40), N: BigInt ) pk=[ ID ]; ]
Ingest ${OWN}::Things Delta<JSON> writeMode=AppendOnly datasetGroup=${OWN}
[ THING( ID: Varchar(20)[1], SAID: Varchar(40), N: BigInt ) pk=[ ID ]; ]
Ingest ${OWN}::Views datasetGroup=${OWN}
[ BY_SYMBOL( |#I{${OWN}::Trades.TRADE}#->groupBy(~[SYMBOL], ~[QTY: x | $x.QTY : y | $y->sum()]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned; ]
Ingest ${OWN}::Follows datasetGroup=${OWN} autoTrigger=true
[ LARGE( |#I{${OWN}::Trades.TRADE}#->filter(t|$t.QTY > 1)->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
Deployment ${OWN}::OnSnowflake { deploys: [ ${OWN}::Trades, ${OWN}::Notes, ${OWN}::Lines, ${OWN}::Things, ${OWN}::Views, ${OWN}::Follows, ${OWN}::Desk, ${OWN}::Risk ]; history: ${OWN}::Cloud; }
###DataProduct
DataProduct ${OWN}::Desk
{
  title: 'Desk'
  accessPoints: [ tables ('Its tables') [
    symbols ('What is held of each symbol'): LH(|#I{${OWN}::Views.BY_SYMBOL}#),
    held ('What is held of one'): LH(symbol: String[1]|#I{${OWN}::Views.BY_SYMBOL}#->filter(v|$v.SYMBOL == $symbol))
  ] ]
}
DataProduct ${OWN}::Risk
{
  title: 'Risk'
  accessPoints: [ tables ('Its tables') [ trades ('Every trade'): LH(|#I{${OWN}::Trades.TRADE}#) ] ]
}
###Relational
Database ${OWN}::DB ( )
###Connection
${connection(`${OWN}::Cloud`, `${OWN}::DB`)}`;

let on: PageSnowflake;
let planner: WasmGrammar;
/** The planner, but for what `its` answers in its place. */
const but = (its: Partial<Pick<WasmGrammar, 'queryPlan' | 'deploymentPlan'>>): Pick<WasmGrammar, 'queryPlan' | 'deploymentPlan' | 'fileLines'> => ({
  queryPlan: (...of) => planner.queryPlan(...of), deploymentPlan: (...of) => planner.deploymentPlan(...of), fileLines: (...of) => planner.fileLines(...of), ...its });

const asked = (statement: string): Promise<(string | null)[][]> => askedAs(on, statement);
/** What a deploy answers for the two views that say when a product's access points were refreshed, and from what. */
const records = (product: string): string[][] => ['refreshed', 'refreshed_from'].map((id) =>
  [`${OWN}::${product}.${id}`, `${OWN.toUpperCase()}__${product.toUpperCase()}.${id.toUpperCase()}`, 'view']);

const file = (path: string, rows: string): Promise<unknown> => asked(`COPY INTO '@${OWN}.LANDING/${path}' FROM (SELECT column1 AS ID, column2 AS SYMBOL, column3 AS QTY FROM VALUES ${rows})`
  + ` FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE FIELD_OPTIONALLY_ENCLOSED_BY = '"') SINGLE = TRUE HEADER = TRUE`);

/** `text` as it is, on a stage of the test's own. */
const written = (path: string, text: string): Promise<unknown> => asked(`COPY INTO '@${OWN}.${path}' FROM (SELECT $$${text}$$) SINGLE = TRUE`
  + ' FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE FIELD_DELIMITER = NONE RECORD_DELIMITER = NONE ESCAPE_UNENCLOSED_FIELD = NONE)');
/** What a store answers that kept `text`. */
const kept = (text: string): Response => new Response('', { headers: { 'x-amz-checksum-sha256': createHash('sha256').update(text).digest('base64') } });

describe("a page's query on a Snowflake account", () => {
  const model = modelOn(ACCOUNT);
  before(async () => {
    on = signedIn();
    planner = await loadPlanner();
  });

  for (const its of cases) {
    it(`answers ${its.name}, its API as test/fixtures/typed-answers.json has it`, async () => {
      // the last answer to each request
      const said: { readonly data?: unknown; readonly resultSetMetaData?: { readonly rowType: readonly { readonly name: string; readonly type: string; readonly scale: number | null }[] } }[] = [];
      const heard: PageSnowflake = { ...on, fetch: async (to, init) => {
        const answer = await fetch(to, init);
        said.splice(init!.method === 'POST' ? said.length : -1, 1, await answer.clone().json() as (typeof said)[number]);
        return answer;
      } };
      const answer = runsOnSnowflake(heard, planner).queryRun(model, await planner.queryParse(its.query), runtime, given(its));
      if (typeof its.snowflake === 'string') {
        await assert.rejects(answer, { message: its.snowflake });
        return assert.deepEqual(said, []);
      }
      holds(its, await answer);
      return assert.deepEqual(said.length === 0 ? null : said.map((s) => ({ rowType: s.resultSetMetaData!.rowType.map(({ name, type, scale }) => ({ name, type, scale })), data: s.data })), its.snowflake);
    });
  }

  /** The planner, whose plan of a query has `statement` in place of its own, sent the `way` it is. */
  const instead = (statement: string, way: Way) => but({ queryPlan: async (...asked) => {
    const plan = JSON.parse(await planner.queryPlan(...asked)) as { readonly root: { readonly sql: { statement: string; alone?: object; named?: { statement: string } } } };
    const { sql } = plan.root;
    if (way === 'with its values') sql.named!.statement = sql.named!.statement.replace(/(?<=RESULTSET := \(\n)[^]*(?=\n\);\nRETURN)/, () => statement);
    else sql.statement = statement;
    if (way === 'alone') sql.alone = { TIMEZONE: 'UTC' };
    return unplannedPlan(JSON.stringify(plan));
  } });
  type Way = 'alone' | 'after its settings' | 'with its values';
  const asking = (way: Way): readonly [string, Readonly<Record<string, number>>] => (way === 'with its values' ? ['{n: Integer[1]|$n + 1}', { n: 1 }] : ['|1 + 1', {}]);

  for (const way of ['alone', 'after its settings', 'with its values'] as const) {
    it(`is read whole where it comes in parts, and is stopped where the page stops it, sent ${way}`, async () => {
      // a plan's statement changed to one of many rows, and to one that takes a minute
      const many = 400_000;
      const mark = randomUUID().replaceAll('-', '');
      const sent: { readonly to: string; readonly handle?: string }[] = [];
      const heard: PageSnowflake = { ...on, fetch: async (to, init) => {
        const answer = await fetch(to, init);
        sent.push({ to: `${init!.method} ${String(to).replace(/^.*\/statements/, '')}`, handle: (await answer.clone().json() as { readonly statementHandle?: string }).statementHandle } as (typeof sent)[number]);
        return answer;
      } };
      const [text, values] = asking(way);
      const number = await planner.queryParse(text);
      const { rows } = await runsOnSnowflake(heard, instead(`SELECT ROW_NUMBER() OVER (ORDER BY SEQ4()) AS "value" FROM TABLE(GENERATOR(ROWCOUNT => ${many})) ORDER BY 1`, way)).queryRun(model, number, runtime, values);
      assert.ok(sent.some((s) => s.to.includes('?partition=')), 'the answer comes in more parts than one');
      assert.deepEqual([rows.length, rows.every(([n], i) => n === i + 1)], [many, true]);
      const started = performance.now();
      sent.length = 0;
      await assert.rejects(runsOnSnowflake(heard, instead(`SELECT SYSTEM$WAIT(60) AS "value" /* ${mark} */`, way)).queryRun(model, number, runtime, values, AbortSignal.timeout(2000)), { name: 'TimeoutError' });
      assert.ok(performance.now() - started < 30_000, 'and does not wait for its end');
      const [again, stopped] = sent;
      assert.match(again!.to, /&retry=true&async=true$/, 'the request that was given up is asked for again');
      assert.equal(stopped!.to, `POST /${again!.handle}/cancel`);
      assert.equal(await endOf(on, again!.handle!), 'SQL execution canceled', 'and what it ran is stopped');
      const running = await asked(`SELECT QUERY_ID FROM TABLE(INFORMATION_SCHEMA.QUERY_HISTORY_BY_USER(END_TIME_RANGE_START => DATEADD('minute', -5, CURRENT_TIMESTAMP()), RESULT_LIMIT => 10000))
        WHERE EXECUTION_STATUS = 'RUNNING' AND QUERY_TEXT LIKE '%${mark}%' AND QUERY_TEXT NOT LIKE '%QUERY_HISTORY%'`);
      assert.deepEqual(running, [], 'and so is the query within it');
    });
  }

  it("sets its session up where it takes values, and leaves the next request the account's own", async () => {
    const hour = 'SELECT EXTRACT(TIMEZONE_HOUR FROM TO_TIMESTAMP_LTZ(0)) AS "value"';
    const own = await asked(hour);
    assert.notDeepEqual(own, [['0']], 'the account keeps another time zone than lite sets');
    const [text, values] = asking('with its values');
    assert.deepEqual((await runsOnSnowflake(on, instead(hour, 'with its values')).queryRun(model, await planner.queryParse(text), runtime, values)).rows, [[0]]);
    assert.deepEqual(await asked(hour), own);
  });
});

describe("a page's commands on a Snowflake account", () => {
  before(async () => {
    on = signedIn();
    planner = await loadPlanner();
    await asked(`CREATE SCHEMA ${OWN}`);
    await asked(`CREATE STAGE ${OWN}.LANDING`);
    await Promise.all([file('day/trades.csv', "('a', 'AAPL', 10), ('b', 'MSFT', 5), ('c', 'AAPL', 1)"), file('day/trades.csv_old', "('z', 'IBM', 9)")]);
    await runsOnSnowflake(on, planner).deploymentRun(MODEL, `${OWN}::OnSnowflake`, { deploy: {} });
  });
  after(async () => {
    await asked(`DROP DATABASE ROLE IF EXISTS ${OWN}_OWNER`);
    for (const [, name] of await asked(`SHOW TERSE SCHEMAS LIKE '${OWN}%'`)) await asked(`DROP SCHEMA "${name}"`);
    for (const folder of [`legend-lite/${OWN}`, OWN]) await asked(`REMOVE '@~/${folder}'`);
  });

  it('land a file where it is, once, refresh the views of it, and deploy them again for any tool to read', async () => {
    const command = (address: string, request: string) => runsOnSnowflake(on, planner).deploymentRun(MODEL, `${OWN}::OnSnowflake`,
      { load: { ingest: `${OWN}::Trades`, request, files: [{ dataset: 'TRADE', address }] } });
    const landed = await command('@LANDING/day/trades.csv', 'eod');
    assert.deepEqual(landed.columns.map((c) => c.name), ['dataset', 'batch', 'already_landed', 'incoming', 'inserted', 'updated', 'terminated']);
    assert.deepEqual(landed.rows, [['TRADE', 1, false, 3, 3, 0, 0]]);
    // the marked ingest that reads it follows, and is left as it is where the same load is given again
    const followed = (run: typeof landed) => run.next.map((n) => [n.name, 'answer' in n ? n.answer.rows : n.failed]);
    assert.deepEqual(followed(landed), [[`${OWN}::Follows`, [['LARGE', 1, false, 2, 2, 0, 0, `${OWN}::Trades 1`]]]]);
    // a query of its rows goes alone, as one request that answers them
    const asks: string[] = [];
    const heard: PageSnowflake = { ...on, fetch: (to, init) => {
      asks.push(JSON.stringify(JSON.parse(String(init!.body))));
      return fetch(to, init);
    } };
    const query = await planner.queryParse(`|#I{${OWN}::Trades.TRADE}#->groupBy(~[SYMBOL], ~[held: t|$t.QTY : y|$y->sum()])->extend(~[today: t|today()])->sort(ascending(~SYMBOL))`);
    const { columns, rows } = await runsOnSnowflake(heard, planner).queryRun(MODEL, query, `${OWN}::OnSnowflake`);
    assert.deepEqual([columns.map((c) => c.name), rows], [['SYMBOL', 'held', 'today'], [['AAPL', 11, new Date().toISOString().slice(0, 10)], ['MSFT', 5, new Date().toISOString().slice(0, 10)]]]);
    assert.equal(asks.length, 1);
    assert.doesNotMatch(asks[0]!, /ALTER SESSION/);
    const again = await command('@LANDING/day/trades.csv', 'eod');
    assert.deepEqual(again.rows, [['TRADE', 1, true, 3, 3, 0, 0]]);
    assert.deepEqual(followed(again), [[`${OWN}::Follows`, [['LARGE', 1, true, 2, 2, 0, 0, `${OWN}::Trades 1`]]]]);
    await assert.rejects(command('@LANDING/day/trades.csv_old', 'eod'), { message: 'the request eod has landed with other files: another delivery needs an id of its own' });
    await assert.rejects(command('@LANDING/day/gone.csv', 'gone'), { message: "there is no file at '@LANDING/day/gone.csv'" });
    // stopped while it runs, it lands nothing: the load's plan, with a wait before its rows are read as its one change
    const slow = but({ deploymentPlan: async (...asked) => {
      const planned = await planner.deploymentPlan(...asked);
      return { ...planned, plan: unplannedPlan(planned.plan.replace('COPY INTO', 'CALL SYSTEM$WAIT(60); COPY INTO')) };
    } });
    await assert.rejects(runsOnSnowflake(on, slow).deploymentRun(MODEL, `${OWN}::OnSnowflake`, { load: { ingest: `${OWN}::Trades`, request: 'stopped', files: [{ dataset: 'TRADE', address: '@LANDING/day/trades.csv' }] } },
      AbortSignal.timeout(6000)), { name: 'TimeoutError' });
    assert.deepEqual(await asked(`SELECT COUNT(*) FROM ${OWN}.TRADE`), [['3']]);
    const refreshed = await runsOnSnowflake(on, planner).deploymentRun(MODEL, `${OWN}::OnSnowflake`, { refresh: { ingest: `${OWN}::Views` } });
    assert.deepEqual(refreshed.rows.map((r) => r.slice(0, 5)), [['BY_SYMBOL', 1, false, 2, 2]]);
    const deploy = () => runsOnSnowflake(on, planner).deploymentRun(MODEL, `${OWN}::OnSnowflake`, { deploy: {} });
    // a name the second product needs is somebody else's: its own check says so, of the two that a deploy of two makes
    await asked(`CREATE OR REPLACE VIEW ${OWN}__RISK.TRADES AS SELECT 1 AS X`);
    await assert.rejects(deploy(), (e: Error) => e.message.startsWith(`the access point ${OWN}::Risk.trades is deployed as ${OWN.toUpperCase()}__RISK.TRADES, and something of that name is there`));
    await asked(`DROP VIEW ${OWN}__RISK.TRADES`);
    assert.deepEqual((await deploy()).rows, [[`${OWN}::Desk.symbols`, `${OWN.toUpperCase()}__DESK.SYMBOLS`, 'view'],
      [`${OWN}::Desk.held`, `${OWN.toUpperCase()}__DESK.HELD`, 'function'], ...records('Desk'),
      [`${OWN}::Risk.trades`, `${OWN.toUpperCase()}__RISK.TRADES`, 'view'], ...records('Risk')]);
    assert.deepEqual(await asked(`SELECT SYMBOL, QTY FROM ${OWN}__DESK.SYMBOLS ORDER BY 1`), [['AAPL', '11'], ['MSFT', '5']]);
    assert.deepEqual(await asked(`SELECT QTY FROM TABLE(${OWN}__DESK.HELD('AAPL'))`), [['11']]);
  });

  for (const [point, deployed] of [['later', 'LATER'], ["lately('a')", 'LATELY(VARCHAR)']] as const) {
    it(`say a data product's name where ${deployed} is not deployed for it, however its query is sent`, async () => {
      const its = MODEL.replace("    symbols (", `    later ('Not deployed'): LH(|#I{${OWN}::Trades.TRADE}#), lately ('Nor this'): LH(id: String[1]|#I{${OWN}::Trades.TRADE}#->filter(t|$t.ID == $id)),\n    symbols (`);
      const read = `#P{${OWN}::Desk.${point}}#`;
      for (const [text, values] of [[`|${read}->select(~[ID])`, {}], [`|${read}->select(~[ID])->extend(~[DAY: t|'2026-12-01'->parseDate()])`, {}], [`{n: Integer[1]|${read}->filter(t|$t.QTY > $n)}`, { n: 1 }]] as const) {
        const said = await runsOnSnowflake(on, planner).queryRun(its, await planner.queryParse(text), `${OWN}::OnSnowflake`, values).then(() => 'answered', (e: Error) => e.message);
        const begins = `${OWN}::Desk.${point.replace(/\(.*/, '')} (${OWN.toUpperCase()}__DESK.${deployed}) is not there as this model has it, or this account may not read it: deploy ${OWN}::OnSnowflake first, or ask for access to it. The database says: SQL compilation error:`;
        assert.ok(said.startsWith(begins), `${text}: ${said}`);
      }
    });
  }

  it('land a file the person chose, sent to where Snowflake reads it, and leave nothing of it there', async () => {
    // the store is the stage itself: what the page sends by its link is written there as it is
    const page: PageSnowflake = { ...on, link: async ({ name }) => ({ link: `https://store.test/${name}`, headers: {}, address: `@LANDING/lite/${name}` }), fetch: async (to, init) => {
      const name = /^https:\/\/store\.test\/(.*)$/.exec(String(to))?.[1];
      if (name === undefined) return fetch(to, init);
      const text = new TextDecoder().decode(init!.body as Uint8Array<ArrayBuffer>);
      await written(`LANDING/lite/${name}`, text);
      return kept(text);
    } };
    const load = (text: string) => runsOnSnowflake(page, planner).deploymentRun(MODEL, `${OWN}::OnSnowflake`, { load: { ingest: `${OWN}::Notes`, files: [{ dataset: 'NOTE', name: 'notes (1).csv', bytes: new TextEncoder().encode(text) }] } });
    const there = async (): Promise<unknown[]> => (await asked(`LIST '@${OWN}.LANDING/lite'`)).map(([name]) => name);
    const others = ['landing/lite/my notes (1).csv', 'landing/lite/notes (1).csv_old'];
    await Promise.all(others.map((name) => file(name.slice('landing/'.length), "('z', 'IBM', 9)")));
    assert.deepEqual((await load('ID,SAID\na,"say \\"hi\\""\nb,\n')).rows, [['NOTE', 1, false, 2, 2, 0, 0]]);
    assert.deepEqual(await asked(`SELECT ID, SAID FROM ${OWN}.NOTE ORDER BY 1`), [['a', 'say "hi"'], ['b', null]]);
    assert.deepEqual(await there(), others, 'landed, it is gone, and no file that is called nearly as it is');
    assert.deepEqual((await load('ID,SAID\na,"say \\"hi\\""\nb,\n')).rows, [['NOTE', 1, true, 2, 2, 0, 0]]);
    assert.deepEqual(await there(), others, 'landed before, it is gone');
    await assert.rejects(load('ID,SAID\nc,longer than twelve\n'), /the file '@LANDING\/lite\/notes \(1\)\.csv', line 2: the text in its column SAID has more than 12 characters/);
    assert.deepEqual(await there(), others, 'refused, it is gone');
  });

  it("land a file the person chose, sent as a text where the page has no link, and leave nothing of it in the person's storage", async () => {
    // what else is there: a file that a closed page left in lite's folder, and one of the person's own beside it
    const [left, theirs] = [`legend-lite/${OWN}/left/trades.csv`, `${OWN}/it's mine.csv`];
    for (const path of [left, theirs]) await asked(`COPY INTO '@~/${path.replaceAll("'", "\\'")}' FROM (SELECT 'ID,N') SINGLE = TRUE FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE)`);
    // a file that is sent is called by this name of the test's own there, so what other runs send is not looked at
    const name = `${OWN} the day's (1) naïve?.csv`;
    const there = async (): Promise<(string | null)[]> => (await asked("LIST '@~/'")).map(([path]) => path!).filter((path) => path.includes(OWN));
    const sent = (ingest: string, dataset: string, text: string, called = name) => ({ load: { ingest: `${OWN}::${ingest}`, files: [{ dataset, name: called, bytes: new TextEncoder().encode(text) }] } });
    const load = (...of: Parameters<typeof sent>) => runsOnSnowflake(on, planner).deploymentRun(MODEL, `${OWN}::OnSnowflake`, sent(...of));
    const text = '\ufeffID,SAID,N\r\na,"say ""hi"", é 😀 \\N",9007199254740993\r\nb,,\r\n';
    assert.deepEqual((await load('Lines', 'LINE', text)).rows, [['LINE', 1, false, 2, 2, 0, 0]]);
    assert.deepEqual(await asked(`SELECT ID, SAID, N FROM ${OWN}.LINE ORDER BY 1`), [['a', 'say "hi", é 😀 \\N', '9007199254740993'], ['b', null, null]]);
    assert.deepEqual(await asked(`SELECT "BATCH_SOURCE_INFO":file_paths[0]::VARCHAR, "BATCH_SOURCE_INFO":file_digest::VARCHAR FROM ${OWN}.BATCH_METADATA WHERE "TABLE_NAME" ILIKE '%.LINE'`),
      [[name, createHash('sha256').update(text).digest('hex')]], 'the batch is known by the file that the person chose');
    assert.deepEqual(await there(), [left, theirs], 'landed, it is gone; what is not a day old stays');
    assert.deepEqual((await load('Lines', 'LINE', text)).rows, [['LINE', 1, true, 2, 2, 0, 0]]);
    await assert.rejects(load('Lines', 'LINE', `ID,SAID,N\nc,${'x'.repeat(41)},1\n`), (e: Error) => e.message === `the file '${name}', line 2: the text in its column SAID has more than 40 characters`);
    assert.deepEqual((await load('Things', 'THING', '{"ID": "a", "SAID": "é", "N": 9007199254740993}\n{"ID": "b"}\n', `${OWN}.json`)).rows, [['THING', 1, false, 2, 2, 0, 0]]);
    assert.deepEqual(await asked(`SELECT ID, SAID, N FROM ${OWN}.THING ORDER BY 1`), [['a', 'é', '9007199254740993'], ['b', null, null]]);
    // stopped while its load runs, which then takes nothing away: the load's plan, with a wait before its rows are read
    const slow = but({ deploymentPlan: async (...of) => {
      const planned = await planner.deploymentPlan(...of);
      return { ...planned, plan: unplannedPlan(planned.plan.replace(/COPY INTO (?!'@~)/, 'CALL SYSTEM$WAIT(60); COPY INTO ')) };
    } });
    await assert.rejects(runsOnSnowflake(on, slow).deploymentRun(MODEL, `${OWN}::OnSnowflake`, sent('Lines', 'LINE', 'ID,SAID,N\nd,,\n'), AbortSignal.timeout(8000)), { name: 'TimeoutError' });
    assert.deepEqual(await there(), [left, theirs], 'landed before, refused, landed of another kind and stopped, it is gone');
    // a day later, by the statement each of these loads sent first: over this test's files alone, and a day ahead
    const { plan } = await planner.deploymentPlan(MODEL, `${OWN}::OnSnowflake`, { load: { ingest: `${OWN}::Lines`, files: [{ dataset: 'LINE', name, size: 9, digest: 'a'.repeat(64), folder: randomUUID() }] } });
    const cleared = (JSON.parse(plan) as { root: { steps: { steps?: { sql: string }[] }[] } }).root.steps.find((step) => step.steps !== undefined)!.steps![0]!.sql;
    const later = cleared.replace("LIST '@~/legend-lite/'", `LIST '@~/legend-lite/${OWN}/'`).replace('DATEADD(DAY, -1,', 'DATEADD(DAY, 1,');
    assert.equal(later.length - cleared.length, OWN.length);
    await asked(later);
    assert.deepEqual(await there(), [theirs]);
  });

  it('leave a sent file where Snowflake may not delete it: what landed stands, and a refusal is in its own words', async () => {
    const [text, longer] = ['ID,SAID\nk,kept\n', 'ID,SAID\nl,longer than twelve\n'];
    await asked(`CREATE STAGE ${OWN}.KEPT`);
    await written('KEPT/kept.csv', text);
    await written('KEPT/longer.csv', longer);
    // the stage is another role's until that one is dropped, and this one may read it and no more
    const role = (await asked('SELECT CURRENT_ROLE()'))[0]![0];
    for (const statement of [`CREATE DATABASE ROLE ${OWN}_OWNER`, `GRANT DATABASE ROLE ${OWN}_OWNER TO ROLE ${role}`, `GRANT OWNERSHIP ON STAGE ${OWN}.KEPT TO DATABASE ROLE ${OWN}_OWNER`,
      `GRANT READ ON STAGE ${OWN}.KEPT TO ROLE ${role}`, `REVOKE DATABASE ROLE ${OWN}_OWNER FROM ROLE ${role}`]) await asked(statement);
    const load = (name: string, body: string) => runsOnSnowflake({ ...on, link: async () => ({ link: 'https://store.test/', headers: {}, address: `@KEPT/${name}` }),
      fetch: async (to, init) => (String(to) === 'https://store.test/' ? kept(body) : fetch(to, init)) },
    planner).deploymentRun(MODEL, `${OWN}::OnSnowflake`, { load: { ingest: `${OWN}::Notes`, files: [{ dataset: 'NOTE', name, bytes: new TextEncoder().encode(body) }] } });
    const landed = (await load('kept.csv', text)).rows[0]!;
    assert.deepEqual([landed[0], landed[2], landed[3]], ['NOTE', false, 1]);
    await assert.rejects(load('longer.csv', longer), /the file '@KEPT\/longer\.csv', line 2: the text in its column SAID has more than 12 characters/);
    assert.deepEqual((await asked(`LIST '@${OWN}.KEPT'`)).map(([name]) => name), ['kept/kept.csv', 'kept/longer.csv']);
  });
});
