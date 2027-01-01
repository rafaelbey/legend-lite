// A PAGE'S QUERIES AND COMMANDS ON A SNOWFLAKE ACCOUNT THROUGH LITE'S SERVER, as the person whose token each request carries
// (docs/designs/2026-12-26-query-from-anywhere.md, step 6): the server with Snowflake's driver beside it, asked by the page's own
// door (doors/server-deployment.ts). The model's connection names a key that is nobody's, so what is answered was opened by
// the token alone. The token is made for the run and taken away by it, and everything lands in schemas of the test's own,
// dropped after. By hand and with the label run-cloud: a run needs the account and costs money.

import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { it } from 'node:test';

import { liteServer } from '../../query-store/test/lite-server.ts';
import { LiteServer } from '../src/doors/lite-server.ts';
import type { LiteRuns } from '../src/doors/runs.ts';
import { snowflakeOnServer } from '../src/doors/server-deployment.ts';
import { loadPlanner } from './planner.ts';
import { ACCOUNT, asked, connection, signedIn, tokenMade } from './snowflake-account.ts';
import { cases, given, holds, modelOn, runtime } from './typed-answers.ts';

const OWN = `lite_served_${randomUUID().slice(0, 8)}`;
const UPPER = OWN.toUpperCase();
const MODEL = `###Lakehouse
Ingest ${OWN}::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly datasetGroup=${OWN}
[ TRADE( ID: Varchar(20)[1], SYMBOL: Varchar(12)[1], QTY: BigInt[1] ) pk=[ ID ]; ]
Ingest ${OWN}::Views datasetGroup=${OWN}
[ BY_SYMBOL( |#I{${OWN}::Trades.TRADE}#->groupBy(~[SYMBOL], ~[QTY: x | $x.QTY : y | $y->sum()]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned; ]
Ingest ${OWN}::Follows datasetGroup=${OWN} autoTrigger=true
[ LARGE( |#I{${OWN}::Trades.TRADE}#->filter(t|$t.QTY > 1)->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
Deployment ${OWN}::OnSnowflake { deploys: [ ${OWN}::Trades, ${OWN}::Views, ${OWN}::Follows, ${OWN}::Desk ]; history: ${OWN}::Cloud; }
###DataProduct
DataProduct ${OWN}::Desk { title: 'Desk' accessPoints: [ tables ('Its tables') [ symbols ('What is held of each symbol'): LH(|#I{${OWN}::Views.BY_SYMBOL}#) ] ] }
###Relational
Database ${OWN}::DB ( )
###Connection
${connection(`${OWN}::Cloud`, `${OWN}::DB`)}`;

const lite = liteServer();

it('a page asks and commands Snowflake through the server, by a token of its own', async (t) => {
  const planner = await loadPlanner();
  const on = signedIn();
  const { token, gone } = await tokenMade(on);
  try {
    const server = new LiteServer(lite.api());
    /** Runs as someone who gives each of `tokens` in turn, the last one ever after, and why each was asked for. */
    const giving = (...tokens: string[]): { readonly runs: LiteRuns; readonly why: (string | undefined)[] } => {
      const why: (string | undefined)[] = [];
      return { why, runs: snowflakeOnServer(server, planner, { signIn: async ({ refused }) => {
        why.push(refused?.why);
        return { token: tokens[Math.min(why.length, tokens.length) - 1]!, kind: 'PROGRAMMATIC_ACCESS_TOKEN' };
      } }) };
    };
    const { runs } = giving(token);
    const typed = modelOn(ACCOUNT);
    const number = await planner.queryParse('|1 + 1');

    for (const its of cases) {
      await t.test(`a query answers ${its.name}`, async () => {
        const answer = runs.queryRun(typed, await planner.queryParse(its.query), runtime, given(its));
        // it is lite's server, asked in Arrow, and Snowflake's own driver hands the values over
        const rows = its.arrow ?? its.server ?? its.driver ?? its.rows;
        if (typeof rows === 'string') await assert.rejects(answer, { message: rows });
        else holds(its, await answer, rows);
      });
    }

    await t.test("a date-time in the hour that the server's own clock skips is answered as it is", async () => {
      const skipped = await planner.queryParse('|#TDS\n  at:DateTime\n  2021-03-14T02:30:00\n#');
      assert.deepEqual((await runs.queryRun(typed, skipped, runtime)).rows, [['2021-03-14T02:30:00']]);
    });

    await t.test('a file lands once, its views follow or are refreshed, and its data product is deployed again', async () => {
      await asked(on, `CREATE SCHEMA ${OWN}`);
      const command = (its: Parameters<LiteRuns['deploymentRun']>[2]) => runs.deploymentRun(MODEL, `${OWN}::OnSnowflake`, its);
      const eod = { load: { ingest: `${OWN}::Trades`, request: 'eod', files: [{ dataset: 'TRADE', name: "the day's.csv", bytes: new TextEncoder().encode('ID,SYMBOL,QTY\na,"AAPL",10\nb,MSFT,5\nc,AAPL,1\n') }] } };
      await command({ deploy: {} });
      for (const before of [false, true]) {
        const landed = await command(eod);
        assert.deepEqual(landed.rows, [['TRADE', 1, before, 3, 3, 0, 0]]);
        assert.deepEqual(landed.next.map((n) => [n.name, 'answer' in n ? n.answer.rows : n.failed]), [[`${OWN}::Follows`, [['LARGE', 1, before, 2, 2, 0, 0, `${OWN}::Trades 1`]]]]);
      }
      // one that Snowflake reads where it is
      await asked(on, `CREATE STAGE ${OWN}.LANDING`);
      await asked(on, `COPY INTO '@${OWN}.LANDING/more.csv' FROM (SELECT 'd' AS ID, 'MSFT' AS SYMBOL, 7 AS QTY) FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE) SINGLE = TRUE HEADER = TRUE`);
      const { rows } = await server.withSnowflake({ token, kind: 'PROGRAMMATIC_ACCESS_TOKEN' }).deploymentRun(MODEL, `${OWN}::OnSnowflake`, { load: { ingest: `${OWN}::Trades`, request: 'more', files: [{ dataset: 'TRADE', address: '@LANDING/more.csv' }] } });
      assert.deepEqual(rows.map((r) => Object.values(r)), [['TRADE', 2, false, 1, 1, 0, 0]]);
      assert.deepEqual((await command({ refresh: { ingest: `${OWN}::Views` } })).rows.map((r) => r.slice(0, 5)), [['BY_SYMBOL', 1, false, 2, 2]]);
      assert.deepEqual((await command({ deploy: {} })).rows, [[`${OWN}::Desk.symbols`, `${UPPER}__DESK.SYMBOLS`, 'view'],
        [`${OWN}::Desk.refreshed`, `${UPPER}__DESK.REFRESHED`, 'view'], [`${OWN}::Desk.refreshed_from`, `${UPPER}__DESK.REFRESHED_FROM`, 'view']]);
      assert.deepEqual(await asked(on, `SELECT SYMBOL, QTY FROM ${OWN}__DESK.SYMBOLS ORDER BY 1`), [['AAPL', '11'], ['MSFT', '12']]);
      const least = await planner.queryParse(`{least: Integer[1]|#I{${OWN}::Trades.TRADE}#->filter(t|$t.QTY >= $least)->select(~[ID, QTY])->sort(ascending(~ID))}`);
      assert.deepEqual((await runs.queryRun(MODEL, least, `${OWN}::OnSnowflake`, { least: 6 })).rows, [['a', 10], ['d', 7]]);
    });

    await t.test("what Snowflake refuses is said in Snowflake's words, and a token it refuses is asked for again", async () => {
      const again = giving('not-a-token', token);
      assert.deepEqual((await again.runs.queryRun(typed, number, runtime)).rows, [[2]]);
      assert.deepEqual(again.why, [undefined, 'Programmatic access token is invalid.']);
      await assert.rejects(giving('not-a-token').runs.queryRun(typed, number, runtime), { message: 'Programmatic access token is invalid.' });
      await assert.rejects(server.queryRun(typed, number, runtime), /this request carried no Snowflake token of theirs/);
      const gone = await planner.queryParse(`|#I{${OWN}::Trades.TRADE}#`);
      await assert.rejects(runs.queryRun(MODEL.replaceAll(`datasetGroup=${OWN}`, `datasetGroup=${OWN}_none`), gone, `${OWN}::OnSnowflake`), /does not exist or not authorized/);
    });

    await t.test('nothing of the person stays: a token taken away opens nothing more, and the server has written it nowhere', async () => {
      assert.deepEqual((await runs.queryRun(typed, number, runtime)).rows, [[2]]);
      await gone();
      await assert.rejects(runs.queryRun(typed, number, runtime), { message: 'Programmatic access token is invalid.' });
      assert.match(lite.log(), /started on port/);
      assert.ok(!lite.log().includes(token), 'the server wrote the token');
    });
  } finally {
    await gone();
    for (const [, name] of await asked(on, `SHOW TERSE SCHEMAS LIKE '${OWN}%'`)) await asked(on, `DROP SCHEMA "${name}"`);
  }
});
