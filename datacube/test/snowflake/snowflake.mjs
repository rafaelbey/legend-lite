// DATACUBE ON SNOWFLAKE WITH NO SERVER OF LITE'S, as a person uses it (docs/designs/2026-12-26-query-from-anywhere.md): a
// deployment's table and access point and a data space's class opened, sorted, filtered and grouped, by a token the person
// pastes and by one the company's service gives; and a file of their computer loaded, the views refreshed and the data
// product deployed by the deployment's buttons. In the pinned Chromium, on the site DataCube is served from: over a
// stand-in for Snowflake (//datacube:browser_snowflake_test: stand-in.mjs), which can also be made to refuse a token and to
// run long, and on an account, in a schema of the test's own, dropped after it (//datacube:snowflake_live_test). There the
// same is done through lite's server too, by a pasted token made for the run (//datacube:snowflake_server_live_test).

// first: points Playwright at the Chromium Bazel fetched
import '../../../tools/browser/pinned-chromium.mjs';
import { randomUUID } from 'node:crypto';
import { chromium } from 'playwright';

import { checks, outPath, serve, siteRoot } from '../../demo/harness.mjs';
import { driver } from '../page-driver.mjs';

const onAccount = process.env['ON'] === 'account';
const through = process.env['ROAD'] === 'server';
const real = onAccount ? await import('../../../engine-client/test/snowflake-account.ts') : undefined;
const stand = onAccount ? undefined : await (await import('./stand-in.mjs')).standIn();
const person = real?.signedIn();
const run = onAccount ? (sql) => real.asked(person, sql) : async (sql) => stand.run(sql);
/** The token that a person pastes on the server's road, and the server. */
let made;
let server;
const token = async () => made?.token ?? (onAccount ? (await person.signIn({ account: '' })).token : 'a-token');
stand?.tokens.add('a-token');

const OWN = `lite_cube_${randomUUID().slice(0, 8)}`;
const ACCOUNT = real?.ACCOUNT ?? `type: Snowflake; specification: Snowflake { name: 'lake'; account: 'acme'; warehouse: 'wh'; region: 'us-east-2'; cloudType: 'aws'; };
  auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };`;
const HOST = /account: '([^']*)'/.exec(ACCOUNT)[1] + '.' + /region: '([^']*)'/.exec(ACCOUNT)[1] + '.' + /cloudType: '([^']*)'/.exec(ACCOUNT)[1] + '.snowflakecomputing.com';
/** `words` without the account's address or a token: a log of this test is anybody's to read. */
const shown = (words) => (made ? words.replaceAll(made.token, 'the token') : words).replaceAll(HOST, 'the account');
const OPEN = 999999999;
const MODEL = `###Lakehouse
Ingest ${OWN}::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup=${OWN}
[ TRADE( ID: Varchar(20)[1], DESK: Varchar(20), DAY: StrictDate, QTY: BigInt, PRICE: Decimal(18,6), PNL: Double, HEDGED: Boolean ) pk=[ ID ]; ]
Ingest ${OWN}::Totals datasetGroup=${OWN}
[ BY_DESK( |#I{${OWN}::Trades.TRADE}#->latest()->filter(t|$t.DESK->isNotEmpty())->groupBy(~[DESK], ~[QTY: t|$t.QTY : y|$y->sum()]) ) pk=[ DESK ] writeMode=BatchMilestoned; ]
Deployment ${OWN}::OnCloud { deploys: [ ${OWN}::Trades, ${OWN}::Totals, ${OWN}::Desk ]; history: ${OWN}::Cloud; }

###DataProduct
DataProduct ${OWN}::Desk
{ title: 'Desk' accessPoints: [ tables ('Its tables') [ of_desk ('One desk'): LH(desk: String[1]|#I{${OWN}::Trades.TRADE}#->latest()->filter(t|$t.DESK == $desk)->select(~[ID, QTY])) ] ] }

###Relational
Database ${OWN}::DB
(
  Schema ${OWN}
  (
    Table TRADE ( ID VARCHAR(20) PRIMARY KEY, DESK VARCHAR(20), QTY BIGINT )
    Table DESK ( NAME VARCHAR(20) PRIMARY KEY, HEAD VARCHAR(20) )
  )
  Join TradeDesk( ${OWN}.TRADE.DESK = ${OWN}.DESK.NAME )
)

###Pure
Class ${OWN}::Trade { id: String[1]; qty: Integer[0..1]; deskHead: String[0..1]; }

###Mapping
Mapping ${OWN}::Mapped
(
  *${OWN}::Trade: Relational
  {
    ~primaryKey ( [${OWN}::DB]${OWN}.TRADE.ID )
    ~mainTable [${OWN}::DB]${OWN}.TRADE
    id: [${OWN}::DB]${OWN}.TRADE.ID, qty: [${OWN}::DB]${OWN}.TRADE.QTY, deskHead: [${OWN}::DB]@TradeDesk | ${OWN}.DESK.HEAD
  }
)

###Connection
RelationalDatabaseConnection ${OWN}::Cloud { store: ${OWN}::DB; ${ACCOUNT} }

###Runtime
Runtime ${OWN}::RT { mappings: [ ${OWN}::Mapped ]; connections: [ ${OWN}::DB: [ db: ${OWN}::Cloud ] ]; }

###DataSpace
DataSpace ${OWN}::Space
{
  executionContexts: [ { name: 'main'; title: 'Main'; mapping: ${OWN}::Mapped; defaultRuntime: ${OWN}::RT; } ];
  defaultExecutionContext: 'main';
  title: 'The desk';
}
`;
// 1,500 trades, numbered from 0: five desks in turn, each trade ten more than the last, a price of a hundredth of that
const N = '(VALUES (0), (1), (2), (3), (4), (5), (6), (7), (8), (9))';
const ROWS = `SELECT * FROM (SELECT a.n + 10 * b.n + 100 * c.n + 1000 * d.n AS i FROM ${N} AS a(n) CROSS JOIN ${N} AS b(n) CROSS JOIN ${N} AS c(n) CROSS JOIN (VALUES (0), (1)) AS d(n)) AS numbers WHERE i < 1500`;
const TRADES = `SELECT CAST('T' || CAST(1000 + i AS VARCHAR) AS VARCHAR(20)) AS "ID",
  CAST(CASE MOD(i, 5) WHEN 0 THEN 'Rates' WHEN 1 THEN 'Credit' WHEN 2 THEN 'FX' WHEN 3 THEN 'Options' END AS VARCHAR(20)) AS "DESK", DATE '2026-12-24' - CAST(MOD(i, 7) AS INTEGER) AS "DAY",
  CAST(10 * i AS BIGINT) AS "QTY", CAST(i / 100.0 AS DECIMAL(18, 6)) AS "PRICE", CAST(i AS DOUBLE) / 8 AS "PNL", MOD(i, 2) = 0 AS "HEDGED" FROM (${ROWS}) AS numbered`;
/** The trades landed: on the account by a load of a file on a stage, else as one leaves them. */
async function landed() {
  if (!onAccount) {
    await run(`CREATE TABLE "${OWN.toUpperCase()}"."TRADE" AS SELECT *, CAST('d' AS VARCHAR(64)) AS "LAKE_DIGEST", CAST(1 AS BIGINT) AS "LAKE_IN_ID", CAST(${OPEN} AS BIGINT) AS "LAKE_OUT_ID" FROM (${TRADES}) AS trades`);
    return;
  }
  const { runsOnSnowflake } = await import('../../../engine-client/src/doors/snowflake.ts');
  const { WasmGrammar } = await import('../../../engine-client/src/legend/wasm-grammar.ts');
  const { plannerFor } = await import('../catalog-builder.ts');
  await run(`CREATE STAGE ${OWN}.LANDING`);
  await run(`COPY INTO '@${OWN}.LANDING/trades.csv' FROM (${TRADES}) FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE FIELD_OPTIONALLY_ENCLOSED_BY = '"' NULL_IF = ()) SINGLE = TRUE HEADER = TRUE`);
  const runs = runsOnSnowflake(person, new WasmGrammar(plannerFor('', '').port));
  // its trades' tables alone: the page deploys the rest
  await runs.deploymentRun(MODEL.replace(`, ${OWN}::Totals, ${OWN}::Desk ]`, ' ]'), `${OWN}::OnCloud`, { deploy: {} });
  await runs.deploymentRun(MODEL, `${OWN}::OnCloud`,
    { load: { ingest: `${OWN}::Trades`, request: 'day-1', files: [{ dataset: 'TRADE', address: '@LANDING/trades.csv' }] } });
}
const DESKS = `CREATE TABLE "${OWN.toUpperCase()}"."DESK" AS SELECT desk AS "NAME", its AS "HEAD" FROM (VALUES ('Rates', 'Ada'), ('Credit', 'Ben')) AS desks(desk, its)`;

const PROJECT = { groupId: 'test', artifactId: 'cloud', versionId: '1.0.0' };
/** What config.json says beside where the project is: no server of lite's, by the page's own road. */
let settings = {};
const json = (res, value) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(value)); };
const service = [];
const { origin, close } = await serve(siteRoot(), {
  route: async (req, res, url) => {
    switch (url.pathname) {
      case '/demo/config.json': json(res, { user: 'me', depot: { sdlc: 'page', releases: './releases/' }, vendor: './vendor/', ...settings }); return true;
      case '/demo/releases/index.json': json(res, { versions: [{ ...PROJECT, title: 'Cloud', files: ['cloud/model.pure'] }] }); return true;
      case '/demo/releases/cloud/model.pure': res.writeHead(200, { 'Content-Type': 'text/plain' }); res.end(MODEL); return true;
      case '/token': service.push(url.search); json(res, { access_token: await token(), token_type: 'Bearer' }); return true;
      default: return false;
    }
  },
});

const said = checks();
const same = (what, got, want) => said.check(what, JSON.stringify(got) === JSON.stringify(want), JSON.stringify(got));
const browser = await chromium.launch();

/** DataCube opened anew, on an empty page. */
async function opened() {
  const page = await (await browser.newContext({ viewport: { width: 1400, height: 900 }, deviceScaleFactor: onAccount ? 2 : 1 })).newPage();
  page.on('pageerror', (e) => said.check('no error of the page\'s', false, shown(e.message)));
  page.on('console', (m) => { if (m.type() === 'error') console.log(`console: ${shown(m.text())}`); });
  if (onAccount) {
    // the account's key makes tokens of its own kind; everything else goes as the page sends it
    await page.addInitScript(() => {
      const send = window.fetch;
      const kind = 'X-Snowflake-Authorization-Token-Type';
      window.fetch = (to, init) => send(to, init?.headers?.[kind] ? { ...init, headers: { ...init.headers, [kind]: 'KEYPAIR_JWT' } } : init);
    });
  } else {
    await page.route(`https://${HOST}/**`, async (route) => {
      const asked = route.request();
      const answer = stand.fetch(asked.method(), asked.url(), (await asked.allHeaders())['authorization'].replace('Bearer ', ''), asked.postDataJSON());
      if (answer) await route.fulfill({ status: answer[0], headers: { 'Access-Control-Allow-Origin': origin }, contentType: 'application/json', body: JSON.stringify(answer[1]) });
    });
  }
  const d = driver(page);
  await page.goto(`${origin}/demo/index.html`);
  await d.until(() => page.evaluate(() => document.querySelectorAll('.dc-row').length > 0), 'started', 120_000);
  await d.menu('New Page');
  const offer = (section, place, of, values = []) => d.added(section, async () => {
    await d.places('Cloud', place);
    await page.locator(`.dc-picker-row[data-offer="${of}"]`).click();
    for (const [i, v] of values.entries()) await page.locator('.dc-picker-form input').nth(i).fill(v);
    if (values.length > 0) await page.locator('.dc-picker-form .dc-primary').click();
  });
  /** What the deployment is asked by its button `name`, and then by `go` in what that opens, and what the window says of it. */
  const asked = async (name, go) => {
    await d.menu('Data Source…', 'Create');
    await page.locator('.dc-picker-tab[data-section="tables"]').click();
    await d.places('Cloud', `${OWN}::OnCloud`);
    const button = (its) => page.locator('.dc-picker:not(dialog)').getByRole('button', { name: its, exact: true });
    await button(name).click();
    await go?.(button);
    const notes = page.locator('.dc-picker-list .dc-picker-note');
    await notes.first().waitFor({ timeout: 60_000 });
    await page.screenshot({ path: outPath(`asked-${name.replace(/\W/g, '')}.png`) });
    const lines = await notes.allTextContents();
    await page.keyboard.press('Escape');
    await page.locator('.dc-picker').waitFor({ state: 'detached' });
    return lines;
  };
  /** What a click on a grid does, by the page's own command. */
  const click = (tile, command) => page.evaluate(([t, c]) => { void window.__dataPage.grid(t).edit([c], c.kind); }, [tile, command]);
  /** A grid's first rows in their order, `columns` of them, once they are `like`. */
  const first = (tile, columns, like) => d.until(async () => {
    const got = await page.evaluate(([t, names]) => {
      const v = window.__dataPage?.grid(t)?.view;
      return v && Array.from({ length: Math.min(3, v.rows.rowCount) }, (_, i) => names.map((n) => String(v.rows.columns.find((c) => c.name === n)?.values[i])).join(' '));
    }, [tile, columns]);
    return JSON.stringify(got) === JSON.stringify(like) && got;
  }, `${tile} showing ${like}`);
  /** What the page has said is read, and closed. */
  const told = async () => {
    const alert = page.locator('.dc-alert');
    while (await alert.count() > 0) await alert.last().getByRole('button', { name: 'OK' }).click();
  };
  return { page, ...d, offer, asked, click, first, told, window: page.getByRole('dialog', { name: 'Sign in to Snowflake' }) };
}

/** What the window that asks for a token says, `like` among it, and `give` typed in it. */
async function signIn({ window, page }, give, shot, like = 'Paste a programmatic access token') {
  // the one before it may still be closing
  await window.filter({ hasText: like }).waitFor();
  const words = await window.innerText();
  await page.screenshot({ path: outPath(`${shot}.png`), mask: onAccount ? [window.locator('.dc-picker-lead')] : [] });
  if (give === undefined) await window.getByRole('button', { name: 'Not now' }).click();
  else {
    await window.getByLabel('Token').fill(give);
    await window.getByRole('button', { name: 'Sign in' }).click();
  }
  return words;
}

try {
  if (through) {
    server = await (await import('../../../query-store/test/lite-server.ts')).startServer();
    made = await real.tokenMade(person);
    settings = { legendLite: server.api.replace(/\/api$/, ''), roads: { Snowflake: 'server' } };
  }
  await run(`CREATE SCHEMA ${OWN}`);
  await landed();
  await run(DESKS);

  // A PERSON WHO PASTES A TOKEN
  const one = await opened();
  const trades = await one.offer('tables', `${OWN}::OnCloud`, `${OWN}::Trades::TRADE`);
  const words = await signIn(one, 'not-a-token', 'sign-in');
  said.check('the first query asks for a token, for the account the model names', words.includes(`for ${HOST}.`), shown(words));
  const again = await signIn(one, await token(), 'refused', 'did not take the last one');
  said.check("a token that Snowflake refuses is asked for again, in Snowflake's words", again.includes(`Snowflake did not take the last one: ${through ? 'Programmatic access token is invalid' : 'Invalid OAuth access token'}.`), shown(again));
  said.check('a new grid opens on its first 1,000 rows', (await one.filled(trades, ['ID'])).length === 1000);
  await one.page.screenshot({ path: outPath('rows.png') });
  await one.click(trades, { kind: 'clickSort', column: 'QTY', first: 'desc', chained: false });
  same('sorted', await one.first(trades, ['ID', 'DESK', 'QTY', 'PRICE', 'PNL', 'HEDGED'], ['T2499 null 14990 14.990000 187.375 false', 'T2498 Options 14980 14.980000 187.25 true', 'T2497 FX 14970 14.970000 187.125 false']) && true, true);
  await one.click(trades, { kind: 'filter', filter: { kind: 'condition', column: 'DESK', operator: 'equal', value: 'Rates' } });
  same('filtered', await one.first(trades, ['ID', 'QTY'], ['T2495 14950', 'T2490 14900', 'T2485 14850']) && true, true);
  await one.click(trades, { kind: 'filter', filter: null });
  await one.click(trades, { kind: 'group', rows: ['DESK'] });
  await one.until(async () => (await one.rowsOf(trades, ['DESK']))?.length <= 6, 'grouped');
  await one.page.screenshot({ path: outPath('grouped.png') });
  const quantities = (many) => one.until(() => one.page.evaluate(([t, n]) => {
    const names = window.__dataPage.grid(t).view.rows.columns.map((c) => c.name).filter((name) => name.includes('QTY'));
    return (names.length > 1) === n && names;
  }, [trades, many]), many ? 'pivoted' : 'as it was before its pivot');
  await one.click(trades, { kind: 'pivot', columns: ['HEDGED'] });
  same('pivoted by the values of a column, with their total', (await quantities(true)).map((name) => name.replace(/__\|__.*$/, '')), ['false', 'true', '__pivot_total__']);
  await one.page.screenshot({ path: outPath('pivoted.png') });
  await one.click(trades, { kind: 'pivot', columns: [] });
  await quantities(false);
  const cls = await one.offer('models', `${OWN}::Space main`, `${OWN}::Trade`);
  same('a class through its data space, with a property of another table', (await one.filled(cls, ['id', 'qty', 'deskHead'])).slice(0, 3), ['T1000 0 Ada', 'T1001 10 Ben', 'T1002 20 null']);
  same('asked for a token twice, by the one wrong and the one right', await one.window.count(), 0);

  // WHAT A PERSON ASKS OF THE DEPLOYMENT beside its queries
  const totals = await one.offer('tables', `${OWN}::OnCloud`, `${OWN}::Totals::BY_DESK`);
  await one.until(() => one.page.evaluate((w) => document.body.innerText.includes(w), `${OWN}::Totals.BY_DESK has no table yet: deploy ${OWN}::OnCloud first. Or you may not read it. Snowflake says: `), 'saying that it is not deployed');
  await one.page.screenshot({ path: outPath('nothing-landed.png') });
  await one.told();
  const ofDesk = () => one.offer('tables', `${OWN}::OnCloud`, `${OWN}::Desk::of_desk`, ['Credit']);
  await ofDesk();
  await one.until(() => one.page.evaluate((w) => document.body.innerText.includes(w), `${OWN}::Desk.of_desk (${OWN.toUpperCase()}__DESK.OF_DESK(VARCHAR)) is not there as this model has it, or this account may not read it: deploy ${OWN}::OnCloud first, or ask for access to it. The database says: `), 'saying that its data product is not deployed');
  await one.page.screenshot({ path: outPath('product-not-deployed.png') });
  await one.told();
  const by = `"${OWN.toUpperCase()}"."BY_DESK"`;
  if (stand) {
    stand.run(`CREATE SCHEMA "${OWN.toUpperCase()}__DESK"`);
    stand.run(`CREATE MACRO "${OWN.toUpperCase()}__DESK"."OF_DESK"(its) AS TABLE SELECT "ID", "QTY" FROM "${OWN.toUpperCase()}"."TRADE" WHERE "LAKE_OUT_ID" = ${OPEN} AND "DESK" = its`);
    stand.command = { types: ['text', 'text', 'text'], rows: [[`${OWN}::Desk.of_desk`, `${OWN.toUpperCase()}__DESK.OF_DESK`, 'function']] };
    stand.run(`CREATE TABLE ${by} ("DESK" VARCHAR(20), "QTY" BIGINT, "LAKE_DIGEST" VARCHAR(64), "LAKE_IN_ID" BIGINT, "LAKE_OUT_ID" BIGINT)`);
  }
  // on the account it names a table of the test's own beside them
  same('a deploy makes the tables that are missing, and its data product', (await one.asked('Deploy')).slice(0, 1), [`${OWN}::Desk.of_desk is deployed as the function ${OWN.toUpperCase()}__DESK.OF_DESK.`]);
  same('an access point, for the value it asks for, is read as it is deployed', (await one.filled(await ofDesk(), ['ID', 'QTY'])).slice(0, 2), ['T1001 10', 'T1006 60']);
  if (stand) {
    stand.command = { types: ['text', 'fixed', 'boolean', 'fixed', 'fixed', 'fixed', 'fixed', 'text'], rows: [['BY_DESK', '1', '0', '4', '4', '0', '0', `${OWN}::Trades 1`]] };
    stand.run(`INSERT INTO ${by} SELECT "DESK", CAST(SUM("QTY") AS BIGINT) AS "QTY", CAST('d' AS VARCHAR(64)) AS "LAKE_DIGEST", CAST(1 AS BIGINT) AS "LAKE_IN_ID", CAST(${OPEN} AS BIGINT) AS "LAKE_OUT_ID" FROM "${OWN.toUpperCase()}"."TRADE" WHERE "DESK" IS NOT NULL GROUP BY "DESK"`);
  }
  same('its views are refreshed', await one.asked('Refresh…', (button) => button('Refresh').click()), ['BY_DESK: batch 1 landed. Rows: 4 read, 4 added, 0 changed, 0 ended.']);
  same('the grid open on the view shows its rows', await one.filled(totals, ['DESK', 'QTY']), ['Credit 2245500', 'FX 2248500', 'Options 2251500', 'Rates 2242500']);
  const more = 'ID,DESK,DAY,QTY,PRICE,PNL,HEDGED\nT9000,Rates,2026-12-24,7,1.5,0.25,true\n';
  if (stand) {
    stand.command = { types: ['text', 'fixed', 'boolean', 'fixed', 'fixed', 'fixed', 'fixed'], rows: [['TRADE', '2', '0', '1', '1', '0', '0']] };
    stand.landed = (text) => {
      if (text !== more) throw new Error(`the file arrived as ${JSON.stringify(text)}`);
      stand.run(`INSERT INTO "${OWN.toUpperCase()}"."TRADE" SELECT 'T9000', 'Rates', DATE '2026-12-24', 7, 1.5, 0.25, TRUE, 'd', 2, ${OPEN}`);
    };
  }
  same('a file from the computer lands', await one.asked('Load a file…', async (button) => {
    await one.page.locator('.dc-picker-list input[type=file]').setInputFiles({ name: `${OWN}.csv`, mimeType: 'text/csv', buffer: Buffer.from(more) });
    await one.page.screenshot({ path: outPath('load.png') });
    await button('Load').click();
  }), ['TRADE: batch 2 landed. Rows: 1 read, 1 added, 0 changed, 0 ended.']);
  // it is grouped: what its desk holds is seven more
  said.check('the grid open on the table shows what landed', await one.until(async () => (await one.rowsOf(trades, ['QTY']))?.includes('2242507'), 'showing what landed'));
  same("nothing of it is left in the person's storage", stand ? [...stand.stored.keys()] : (await run("LIST '@~/'")).map(([path]) => path).filter((path) => path.includes(OWN)), []);
  if (stand) stand.command = { types: ['text', 'text', 'text'], rows: [[`${OWN}::Desk.of_desk`, `${OWN.toUpperCase()}__DESK.OF_DESK`, 'function']] };
  same('its data product is deployed again', (await one.asked('Deploy')).slice(0, 1), [`${OWN}::Desk.of_desk is deployed as the function ${OWN.toUpperCase()}__DESK.OF_DESK.`]);
  await one.page.screenshot({ path: outPath('page.png') });

  if (through) {
    said.check('the server has written the token nowhere', server.log().includes('started on port') && !server.log().includes(made.token));
  } else {
    // THE COMPANY'S SERVICE: nobody is asked
    settings = { signIn: { Snowflake: '/token' }, roads: { Snowflake: 'direct' } };
    const two = await opened();
    const theirs = await two.offer('tables', `${OWN}::OnCloud`, `${OWN}::Trades::TRADE`);
    said.check("a token that the company's service gives opens it with no window", (await two.filled(theirs, ['ID'])).length === 1000 && await two.window.count() === 0);
    same('the service is asked once, for the account', service.map(shown), ['?account=the account']);

    // A ROAD THE PAGE HAS NOT
    settings = { roads: { Snowflake: 'server' } };
    const three = await opened();
    await three.menu('Data Source…', 'Create');
    await three.page.locator('.dc-picker-tab[data-section="tables"]').click();
    await three.until(async () => (await three.page.locator('.dc-picker select').first().locator('option').count()) > 1, 'the project offered');
    await three.page.locator('.dc-picker select').first().selectOption({ label: 'Cloud' });
    await three.until(async () => (await three.page.locator('.dc-picker').innerText()).includes('is not reached from this page'), 'saying why');
    await three.page.screenshot({ path: outPath('no-road.png') });
    said.check('a deployment that the page has no road to says why where a person chooses', true);
  }

  if (stand) {
    // A TOKEN THAT HAS ENDED, and nobody signs in: the grid keeps its rows, and offers to sign in
    stand.tokens.clear();
    await one.click(trades, { kind: 'group', rows: [] });
    await signIn(one, undefined, 'ended', 'did not take the last one');
    const offered = one.page.getByRole('button', { name: 'Sign in to Snowflake' });
    await offered.waitFor();
    await one.page.screenshot({ path: outPath('not-signed-in.png') });
    said.check('the grid keeps its rows', (await one.rowsOf(trades, ['DESK'])).length <= 6);
    stand.tokens.add('another');
    await offered.click();
    await signIn(one, 'another', 'ended-again');
    said.check('signed in there, what failed runs again', (await one.until(async () => { const r = await one.rowsOf(trades, ['ID']); return r?.length === 1000 && r; }, 'the rows back')).length === 1000);

    // A QUERY THE GRID HAS MOVED ON FROM is stopped
    stand.held = true;
    stand.asked.length = 0;
    await one.click(trades, { kind: 'clickSort', column: 'PNL', first: 'desc', chained: false });
    await one.until(() => stand.asked.includes('POST a statement'), 'asked');
    stand.held = false;
    await one.click(trades, { kind: 'clickSort', column: 'PRICE', first: 'asc', chained: false });
    await one.until(() => stand.asked.includes('POST cancel'), 'stopped');
    said.check('a query that the grid has moved on from is stopped', true);
    // the one it moved on to is answered while its token is still good
    await one.first(trades, ['ID'], ['T1000', 'T1001', 'T1002']);

    // ESCAPE closes the window that asks for a token, and not the one beneath it
    stand.tokens.clear();
    same('a command with nobody signed in lands nothing, and says so', await one.asked('Refresh…', async (button) => {
      await button('Refresh').click();
      await one.window.filter({ hasText: 'did not take the last one' }).waitFor();
      await one.page.keyboard.press('Escape');
    }), ['Nothing landed: You are not signed in to Snowflake.']);
  }
} catch (e) {
  said.check('the page did what a person asks of it', false, shown(e instanceof Error ? e.stack : String(e)));
  for (const [i, context] of browser.contexts().entries()) for (const page of context.pages()) await page.screenshot({ path: outPath(`failed-${i}.png`) });
} finally {
  await made?.gone();
  await server?.stop();
  await browser.close();
  await close();
  await run(`DROP SCHEMA ${OWN} CASCADE`);
  // where a deploy makes its product's functions
  if (onAccount) await run(`DROP SCHEMA IF EXISTS ${OWN}__DESK CASCADE`);
}
said.done();
