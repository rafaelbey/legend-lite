// A GRID'S ROWS STRAIGHT FROM SNOWFLAKE (src/outside-grids.ts, src/snowflake-sign-in.ts;
// docs/designs/2026-12-26-query-from-anywhere.md): planned by the page's own module, sent to the account the model names with
// the token of the person at the page, which the company's service gives or the person pastes. What the sender does with a
// request is engine-client's (snowflake-commands.test.ts); a person's window is test/snowflake/snowflake.mjs's.

import assert from 'node:assert/strict';
import { after, before, describe, it } from 'node:test';

import type { LitePlanner } from '../src/lite-planner.ts';
import { neverLanded } from '../src/never-landed.ts';
import { snowflakeGrids } from '../src/outside-grids.ts';
import { snowflakePerson } from '../src/snowflake-sign-in.ts';
import { plannerFor } from './catalog-builder.ts';

const MODEL = `###Lakehouse
Ingest desk::Trades Delta<CSV(parseHeader=true)> writeMode=BatchMilestoned
[ TRADE( ID: Varchar(8)[1], QTY: BigInt ) pk=[ ID ]; ]
Deployment desk::OnCloud { deploys: [ desk::Trades, desk::Desk ]; history: desk::Cloud; }

###DataProduct
DataProduct desk::Desk { accessPoints: [ rows [ trade: LH(|#I{desk::Trades.TRADE}#->latest()) ] ] }

###Relational
Database desk::DB ( )

###Connection
RelationalDatabaseConnection desk::Cloud
{
  store: desk::DB; type: Snowflake; specification: Snowflake { name: 'lake'; account: 'acme'; warehouse: 'wh'; region: 'us-east-2'; cloudType: 'aws'; };
  auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };
}
`;
const ACCOUNT = 'acme.us-east-2.aws.snowflakecomputing.com';

/** What the page's fetch was asked, and what it answers in turn. */
interface Heard { readonly url: string; readonly init: RequestInit }
let heard: Heard[] = [];
let answers: (() => Response)[] = [];
const json = (value: unknown, status = 200) => () => new Response(JSON.stringify(value), { status });
const was = { fetch: globalThis.fetch, document: (globalThis as { document?: unknown }).document };

describe("a grid's rows straight from Snowflake", () => {
  let module: LitePlanner;
  before(() => {
    module = plannerFor('', '');
    globalThis.fetch = (async (url: string | URL, init: RequestInit) => {
      heard.push({ url: String(url), init });
      return answers.shift()!();
    }) as typeof fetch;
    Object.assign(globalThis, { document: { baseURI: 'https://page.example/datacube/' } });
  });
  after(() => {
    globalThis.fetch = was.fetch;
    Object.assign(globalThis, { document: was.document });
  });

  it('are planned here and asked of the account the model names, with the token that the company\'s service gives', async () => {
    heard = [];
    const rows = [['a', '10'], ['b', null]];
    const answer = json({ code: '090001', statementHandle: 'one', data: rows,
      resultSetMetaData: { rowType: [{ name: 'ID', type: 'text', scale: null }, { name: 'QTY', type: 'fixed', scale: 0 }], partitionInfo: [{}] } });
    answers = [json({ access_token: 'given', token_type: 'Bearer' }), answer, answer];
    const grid = snowflakeGrids(module, 'https://sign-in.example/snowflake?for=datacube').rows('Snowflake', MODEL, 'desk::OnCloud');
    assert.ok(grid.capped, 'a new grid opens on its first rows');
    const query = await module.parse('|#I{desk::Trades.TRADE}#->latest()->select(~[ID, QTY])->limit(1001)');
    const { plan, rows: table } = await grid.runner.host.planAndRun(query, 3);
    assert.deepEqual([table.columns, table.receipt?.where], [[{ name: 'ID', type: 'String', values: ['a', 'b'] }, { name: 'QTY', type: 'Integer', values: [10, null] }], 'Snowflake, straight from this page']);
    assert.match(plan.sql, /FROM "DESK__TRADES"\."TRADE"|FROM TRADE|"TRADE"/);
    await grid.runner.host.planAndRun(query, 4);
    // the service once, with the person's cookies, for the account; then Snowflake itself, twice
    assert.deepEqual(heard.map(({ url }) => url.replace(/requestId=.*/, 'requestId=ID')),
      [`https://sign-in.example/snowflake?for=datacube&account=${ACCOUNT}`, ...Array(2).fill(`https://${ACCOUNT}/api/v2/statements?requestId=ID`)]);
    assert.equal(heard[0]!.init.credentials, 'include');
    const [, sent] = heard.map(({ init }) => init);
    assert.deepEqual([(sent!.headers as Record<string, string>)['Authorization'], (sent!.headers as Record<string, string>)['X-Snowflake-Authorization-Token-Type']], ['Bearer given', 'OAUTH']);
    assert.equal((JSON.parse(String(sent!.body)) as { statement: string }).statement, plan.sql, 'the statement alone, as the grid shows it');
  });

  it('say that it is not deployed yet, or that they may not be read, where Snowflake lacks the table or its schema', async () => {
    const grid = snowflakeGrids(module, 'https://sign-in.example/').rows('Snowflake', MODEL, 'desk::OnCloud');
    const query = await module.parse('|#I{desk::Trades.TRADE}#->select(~[ID])');
    answers = [json({ access_token: 'given' })];
    for (const [lacks, says] of [["Object 'LAKE.DESK.TRADE'", 'desk::Trades.TRADE has no table yet: deploy desk::OnCloud first.'],
      ["Schema 'LAKE.DESK'", 'There is no schema LAKE.DESK yet: deploy desk::OnCloud first.']]) {
      const said = `SQL compilation error:\n${lacks} does not exist or not authorized. Your primary role R must have a privilege.`;
      answers.push(json({ code: '002003', message: said }, 422));
      await assert.rejects(grid.runner.host.planAndRun(query, 1), { name: 'QueryFailure',
        message: `${says} Or you may not read it. Snowflake says: ${said}` });
    }
    // another table's is Snowflake's own words
    answers.push(json({ code: '002003', message: "SQL compilation error:\nObject 'LAKE.DESK.OTHER' does not exist or not authorized." }, 422));
    await assert.rejects(grid.runner.host.planAndRun(query, 1), { name: 'QueryFailure', message: "SQL compilation error:\nObject 'LAKE.DESK.OTHER' does not exist or not authorized." });
  });

  it('say of a data product what lite says, whose database words name a view and may be a table of the same name', async () => {
    const grid = snowflakeGrids(module, 'https://sign-in.example/').rows('Snowflake', MODEL, 'desk::OnCloud');
    const query = await module.parse('|#P{desk::Desk.trade}#->select(~[ID])');
    const said = "SQL compilation error:\nObject 'LAKE.DESK__DESK.TRADE' does not exist or not authorized.";
    answers = [json({ access_token: 'given' }), json({ code: '002003', message: said }, 422)];
    const message = 'desk::Desk.trade (DESK__DESK.TRADE)'
      + ` is not there as this model has it, or this account may not read it: deploy desk::OnCloud first, or ask for access to it. The database says: ${said}`;
    await assert.rejects(grid.runner.host.planAndRun(query, 1), { name: 'QueryFailure', message });
    // in words that no site of the statement was told by
    assert.equal(await neverLanded(new Error(said), module, MODEL, 'desk::OnCloud'), undefined);
    assert.equal((await neverLanded(new Error('relation "desk__trades.trade" does not exist'), module, MODEL, 'desk::OnCloud'))?.message,
      'desk::Trades.TRADE has no table yet: deploy desk::OnCloud first.');
    assert.equal(await neverLanded(new Error('relation "desk__desk.trade" does not exist'), module, MODEL, 'desk::OnCloud'), undefined);
  });

  it('say so too of a query sent as one of several statements, whose number is that of what parts them', async () => {
    const grid = snowflakeGrids(module, 'https://sign-in.example/').rows('Snowflake', MODEL, 'desk::OnCloud');
    const query = await module.parse('|#P{desk::Desk.trade}#->select(~[ID])->extend(~[DAY: x|\'2026-12-01\'->parseDate()])');
    answers = [json({ access_token: 'given' })];
    // each as an account answered
    for (const said of ["Object 'LAKE.DESK__DESK.TRADE' does not exist or not authorized.",
      "Schema 'LAKE.DESK__DESK' does not exist or not authorized. Your primary role LOADER or one of your secondary roles must have USAGE or any other privilege granted on SCHEMA LAKE.DESK__DESK.",
      'Unable to run the SELECT command. You must specify the database to use by either setting the database field in the body of the request or by setting the DEFAULT_NAMESPACE property for the current user.']) {
      const own = said.startsWith('Unable') ? said : `SQL compilation error:\n${said}`;
      answers.push(() => {
        const { statement } = JSON.parse(String(heard.at(-1)!.init.body)) as { statement: string };
        assert.match(statement, /\n;\n/, 'several statements');
        const line = statement.slice(0, statement.lastIndexOf('\n;\n') + 3).split('\n').length;
        return json({ code: '100132', sqlState: 'P0000', message: 'JavaScript execution error: Uncaught Execution of multiple statements failed on statement "'
          + `SELECT "t0"."ID" AS "ID", CAS..." (at line ${line}, position 0).\n${own} in SYSTEM$MULTISTMT at '    throw \`Execution of multiple statements failed on statement {0} `
          + "(at line {1}, position {2}).\`.replace('{1}', LINES[i])' position 4\nstackstrace: \nSYSTEM$MULTISTMT line: 10" }, 422)();
      });
      await assert.rejects(grid.runner.host.planAndRun(query, 1), { name: 'QueryFailure', message: 'desk::Desk.trade (DESK__DESK.TRADE)'
        + ` is not there as this model has it, or this account may not read it: deploy desk::OnCloud first, or ask for access to it. The database says: ${own}` });
    }
  });

  it('say why where the service gives no token', async () => {
    const refused = async (answer: () => Response, message: string): Promise<void> => {
      answers = [answer];
      await assert.rejects(snowflakePerson('/token').signIn({ account: ACCOUNT }), { message: `You are not signed in to Snowflake: https://page.example, which gives this page your token (config.json signIn), ${message}` });
    };
    await refused(json({}, 403), 'answered 403');
    await refused(json({ token: 't' }), 'answered no access_token');
    await refused(() => new Response('<html>'), 'answered no access_token');
    await refused(() => { throw new TypeError('Failed to fetch'); }, 'could not be reached from it');
  });

  it('ask the person once for all that waits, again where Snowflake refuses their token, and again where they gave none', async () => {
    const asked: string[] = [];
    const given: ((token: string | Error) => void)[] = [];
    const person = snowflakePerson(undefined, (account, why) => {
      asked.push(why === undefined ? account : `${account}: ${why}`);
      return new Promise((yes, no) => { given.push((token) => (token instanceof Error ? no(token) : yes({ token, kind: 'PROGRAMMATIC_ACCESS_TOKEN' }))); });
    });
    const ask = (refused?: string) => person.signIn({ account: ACCOUNT, ...(refused === undefined ? {} : { refused: { token: refused, why: 'it has ended' } }) }).then(({ token }) => token);
    const waiting = [ask(), ask()];
    given[0]!('one');
    assert.deepEqual([await Promise.all(waiting), await ask()], [['one', 'one'], 'one']);
    // two queries are refused by the same token: the person is asked once
    const again = [ask('one'), ask('one')];
    given[1]!('two');
    assert.deepEqual(await Promise.all(again), ['two', 'two']);
    assert.equal(await ask('one'), 'two', 'one refused before the new token came');
    const not = ask('two');
    given[2]!(new Error('not now'));
    await assert.rejects(not, { message: 'not now' });
    const later = ask();
    given[3]!('three');
    assert.equal(await later, 'three');
    assert.deepEqual(asked, [ACCOUNT, `${ACCOUNT}: it has ended`, `${ACCOUNT}: it has ended`, ACCOUNT]);
    // another account has a token of its own
    void person.signIn({ account: 'other.snowflakecomputing.com' });
    assert.equal(asked.at(-1), 'other.snowflakecomputing.com');
  });
});
