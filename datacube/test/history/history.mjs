// A DEPLOYMENT THAT KEEPS ITS HISTORY IN THE BROWSER'S OWN DUCKDB, as a person uses it in DataCube
// (//datacube:browser_history_test): a file loaded from the source picker, its table opened, a correction loaded, a full and
// an incremental view refreshed, a data product deployed; the tables opened from the picker, from saved queries and from a
// saved page; and what is refused, said in the window. In the pinned Chromium, on the site DataCube is served from.

// first: points Playwright at the Chromium Bazel fetched
import '../../../tools/browser/pinned-chromium.mjs';
import { chromium } from 'playwright';

import { checks, outPath, serve, siteRoot } from '../../demo/harness.mjs';
import { driver } from '../page-driver.mjs';

const MODEL = `###Pure
Profile lake::landing { tags: [keepAtLeast]; }
Enum desk::Shift { EARLY, LATE }
Class desk::Said { day: StrictDate[1]; note: String[0..1]; final: Boolean[0..1]; }
Class desk::DaySaid extends desk::Said { shift: desk::Shift[0..1]; prices: Integer[0..1]; legs: String[*]; }
Class desk::Legs { legs: String[1..*]; }

###Lakehouse
Ingest {lake::landing.keepAtLeast = '50%'} desk::Stock Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned batchAttributesType=desk::DaySaid
[ STOCK( ID: Varchar(8)[1], N: BigInt[1] ) pk=[ ID ]; ]

Ingest desk::Unsayable Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly batchAttributesType=desk::Legs
[ LEG( ID: Varchar(8)[1] ) pk=[ ID ]; ]

Ingest {lake::landing.keepAtLeast = '50%'} desk::Held autoTrigger=true
[ HELD( |#I{desk::Stock.STOCK}#->latest()->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]

Ingest desk::Waits autoTrigger=true barrier={latest | $latest->size() == 5}
[ WAITED( |#I{desk::Stock.STOCK}#->latest()->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ]

Deployment desk::Day { deploys: [ desk::Stock, desk::Held, desk::Waits, desk::Unsayable ]; history: desk::OfDay; }

Ingest desk::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned
[ TRADE( ID: Varchar(8)[1], SYMBOL: Varchar(8)[1], QTY: BigInt[1] ) pk=[ ID ]; ]

Ingest desk::Views
[
  BY_SYMBOL( |#I{desk::Trades.TRADE}#->latest()->groupBy(~[SYMBOL], ~[QTY: x | $x.QTY : y | $y->sum()]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned;
  SEEN( |#I{desk::Trades.TRADE|incoming}#->select(~[ID, SYMBOL, QTY]) ) pk=[ ID ] writeMode=BatchMilestoned;
]

Deployment desk::Kept { deploys: [ desk::Trades, desk::Views, desk::Desk ]; history: desk::History; }
Ingest desk::Positions Delta<CSV(parseHeader=true, quoteCharacter='"')> businessTemporalField=AS_OF writeMode=BatchMilestonedBusinessTemporal
[ POSITION( ID: Varchar(12)[1], AS_OF: StrictDate[1], QTY: Int ) pk=[ ID ]; ]

Deployment desk::Dated { deploys: [ desk::Positions ]; history: desk::OfDates; }
Deployment desk::Other { deploys: [ desk::Trades ]; history: desk::Elsewhere; }

###DataProduct
DataProduct desk::Desk
{ title: 'Desk' accessPoints: [ tables ('Its tables') [ current ('The trades as they are now'): LH(|#I{desk::Trades.TRADE}#->latest()) ] ] }

###Relational
Database desk::DB ( )

###Connection
RelationalDatabaseConnection desk::History { store: desk::DB; type: DuckDB; specification: DuckDB { path: 'history.duckdb'; }; auth: Test; }
RelationalDatabaseConnection desk::Elsewhere { store: desk::DB; type: DuckDB; specification: DuckDB { path: 'elsewhere.duckdb'; }; auth: Test; }
RelationalDatabaseConnection desk::OfDates { store: desk::DB; type: DuckDB; specification: DuckDB { path: 'dates.duckdb'; }; auth: Test; }
RelationalDatabaseConnection desk::OfDay { store: desk::DB; type: DuckDB; specification: DuckDB { path: 'day.duckdb'; }; auth: Test; }
`;
const PROJECT = { groupId: 'test', artifactId: 'history', versionId: '1.0.0' };
const OPEN = 999999999;
const ingest = { _type: 'ingestExecutionContext', ingestDefinitionPath: 'desk::Trades', dataSet: 'TRADE' };
const QUERIES = [
  { ...PROJECT, id: 'now', name: 'Trades now', content: '|#I{desk::Trades.TRADE}#->latest()', executionContext: ingest },
  { ...PROJECT, id: 'then', name: 'Trades at batch 1', content: `|#I{desk::Trades.TRADE}#->latest()->forVectorJSON('{"desk__Trades": {"batchId": 1}}')`, executionContext: ingest },
];

const json = (res, value) => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(value)); };
const { origin, close } = await serve(siteRoot(), {
  route: (_req, res, url) => {
    switch (url.pathname) {
      case '/demo/config.json':
        json(res, { queryStore: `${origin}/api`, user: 'me', depot: { sdlc: 'page', releases: './releases/' }, vendor: './vendor/' });
        return true;
      case '/demo/releases/index.json': json(res, { versions: [{ ...PROJECT, title: 'History', files: ['history/model.pure'] }] }); return true;
      case '/demo/releases/history/model.pure': res.writeHead(200, { 'Content-Type': 'text/plain' }); res.end(MODEL); return true;
      default: {
        if (!url.pathname.startsWith('/api/lite/v1/queries/')) return false;
        const asked = url.pathname.split('/').pop(); // portable: an HTTP path, compared
        json(res, asked === 'search' ? QUERIES : QUERIES.find((q) => q.id === asked));
        return true;
      }
    }
  },
});

// by hand: `bazel run //datacube:browser_history_test -- --serve`, the project History beside no other
if (process.argv.includes('--serve')) {
  console.log(`DataCube over the test's project: ${origin}/demo/index.html`);
  await new Promise(() => undefined);
}

const said = checks();
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1400, height: 900 }, deviceScaleFactor: 2 });
page.on('pageerror', (e) => said.check('no error of the page\'s', false, e.message));
page.on('console', (m) => { if (m.type() === 'error') console.log(`console: ${m.text()}`); });
page.on('dialog', (d) => void (d.type() === 'beforeunload' ? d.accept() : d.dismiss()));

const { until, item, menu, rowsOf, filled, added, places } = driver(page);
const same = (what, got, want) => said.check(what, JSON.stringify(got) === JSON.stringify(want), JSON.stringify(got));
/** The picker's Tables on `deployment`, in the window that is open. */
const tables = (deployment) => places('History', deployment);
const table = (offer, deployment = 'desk::Kept') => added('tables', async () => {
  await tables(deployment);
  await page.locator(`.dc-picker-row[data-offer="${offer}"]`).click();
});
/** What `ask` has a deployment do in the picker, and what the window says of it; the window then closed. */
const asked = async (ask, deployment = 'desk::Kept') => {
  await menu('Data Source…', 'Create');
  await page.locator('.dc-picker-tab[data-section="tables"]').click();
  await tables(deployment);
  await ask((name) => page.locator('.dc-picker').getByRole('button', { name, exact: true }));
  await page.locator('.dc-picker-list .dc-picker-note').first().waitFor();
  const lines = await page.locator('.dc-picker-list .dc-picker-note').allTextContents();
  await page.screenshot({ path: outPath(`asked-${++shots}.png`) });
  // Escape closes a grid's own alert behind the picker with it
  if (watched) alerts = await page.waitForTimeout(1000).then(() => page.locator('.dc-alert').count());
  await page.keyboard.press('Escape');
  await page.locator('.dc-picker').waitFor({ state: 'detached' });
  return lines;
};
let shots = 0;
let watched = false;
let alerts = 0;
const load = (text, id = '', deployment = 'desk::Kept') => asked(async (button) => {
  await button('Load a file…').click();
  await page.locator('.dc-picker-list input[type=file]').setInputFiles({ name: 'trades.csv', mimeType: 'text/csv', buffer: Buffer.from(text) });
  await page.locator('.dc-picker-list input[type=text]').fill(id);
  if (await page.locator('.dc-picker-search').isEnabled()) throw new Error('a search would throw away the form and what its command answers');
  await button('Load').click();
}, deployment);
const refresh = () => asked(async (button) => {
  await button('Refresh…').click();
  await button('Refresh').click();
});
const deploy = (deployment) => asked((button) => button('Deploy').click(), deployment);
const query = (id) => added('saved', async () => {
  await page.locator(`.dc-picker-row[data-query="${id}"]`).click();
  await page.locator('.dc-picker-row[data-deployment="desk::Kept"]').click();
});

/** The page saved as `name`, and opened again after an empty one. */
const savedAndOpened = async (name) => {
  await menu('Save As…');
  await page.fill('.dc-save-input', name);
  await page.locator('.dc-save-foot .dc-primary').click();
  await page.locator('.dc-save').waitFor({ state: 'detached' });
  await menu('New Page');
  await menu('Open…');
  await page.locator('#cubelib .dc-lib-row', { hasText: name }).locator('.dc-lib-button', { hasText: 'Open' }).click();
};

const EVERY = ['ID', 'QTY', 'LAKE_IN_ID', 'LAKE_OUT_ID'];
const VERSIONS = [`a 10 1 1`, `a 15 2 ${OPEN}`, `b 5 1 ${OPEN}`];

try {
  await page.goto(`${origin}/demo/index.html`);
  await until(() => page.evaluate(() => document.querySelectorAll('.dc-row').length > 0), 'started', 120_000);
  await menu('New Page');

  const empty = await table('desk::Trades::TRADE');
  const words = "desk::Trades.TRADE has no table yet: deploy desk::Kept first. This history is in this tab's memory: it is gone when the tab is closed or reloaded.";
  await until(() => page.evaluate((w) => document.body.innerText.includes(w), words), `saying: ${words}`);
  said.check('a table that is not made yet says so, by its name', true);
  await page.screenshot({ path: outPath('nothing-landed.png') });

  const KEPT = "This history is in this tab's memory: it is gone when the tab is closed or reloaded.";
  const refused = await load('ID,SYMBOL,QTY\na,AAPL,10\nb,MSFT,5\n', 'eod-1');
  same('nothing lands before a deploy', refused, ['Nothing landed: desk::Trades has no table TRADE yet: deploy desk::Kept first']);
  same('a deploy makes its tables and its data product', await deploy(), [
    ...['current', 'refreshed', 'refreshed_from'].map((name) => `desk::Desk.${name} is deployed as the view desk__Desk.${name}.`), KEPT,
  ]);
  same('file 1 lands, said in the window', await load('ID,SYMBOL,QTY\na,AAPL,10\nb,MSFT,5\n', 'eod-1'), ['TRADE: batch 1 landed. Rows: 2 read, 2 added, 0 changed, 0 ended.', KEPT]);
  same('the grid open on the table shows its rows', await filled(empty, EVERY), [`a 10 1 ${OPEN}`, `b 5 1 ${OPEN}`]);
  same('the same delivery again', await load('ID,SYMBOL,QTY\na,AAPL,10\nb,MSFT,5\n', 'eod-1'), ['TRADE had landed already, as batch 1: nothing changed.', KEPT]);
  same('its id with another file is refused', await load('ID,SYMBOL,QTY\na,AAPL,11\n', 'eod-1'),
    ['Nothing landed: the request eod-1 has landed with other files: another delivery needs an id of its own']);
  same('a file that lacks a column is refused, by its name', (await load('ID,QTY\na,11\n')).map((line) => line.replace('Load it anyway', '')),
    ["Nothing landed: the file 'trades.csv' has no column SYMBOL, which the model says every row has"]);
  const many = Array.from({ length: 199 }, (_, i) => `t${i + 1},AAPL,${i === 116 ? '1.5' : i}`);
  same('a wrong value is told by its line, as an editor counts lines', await load(`ID,SYMBOL,QTY\n${many.join('\n')}\n`),
    ["Nothing landed: the file 'trades.csv', line 118: its column QTY is not a whole number the column holds"]);
  same('a file with no rows is refused, and may be landed all the same', await load('ID,SYMBOL,QTY\n'), ["Nothing landed: the file 'trades.csv' is emptyLoad it anyway"]);
  same('both views are refreshed', await refresh(), ['BY_SYMBOL: batch 1 landed. Rows: 2 read, 2 added, 0 changed, 0 ended.', 'SEEN: batch 1 landed. Rows: 2 read, 2 added, 0 changed, 0 ended.', KEPT]);
  same('file 2 corrects file 1', await load('ID,SYMBOL,QTY\na,AAPL,15\n'), ['TRADE: batch 2 landed. Rows: 1 read, 0 added, 1 changed, 0 ended.', KEPT]);
  await until(async () => JSON.stringify(await rowsOf(empty, EVERY)) === JSON.stringify(VERSIONS), 'the open grid read again');
  said.check('the open grid shows the correction', true);
  same('the views take it', (await refresh()).slice(0, 2), ['BY_SYMBOL: batch 2 landed. Rows: 2 read, 0 added, 1 changed, 0 ended.', 'SEEN: batch 2 landed. Rows: 1 read, 0 added, 1 changed, 0 ended.']);
  same('the data product is deployed', (await deploy()).slice(0, 1), ['desk::Desk.current is deployed as the view desk__Desk.current.']);

  const trades = await table('desk::Trades::TRADE');
  same('every version, from the picker', await filled(trades, EVERY), VERSIONS);
  same('a full view', await filled(await table('desk::Views::BY_SYMBOL'), ['SYMBOL', 'QTY', 'LAKE_IN_ID', 'LAKE_OUT_ID']),
    ['AAPL 10 1 1', `AAPL 15 2 ${OPEN}`, `MSFT 5 1 ${OPEN}`]);
  same('an incremental view', await filled(await table('desk::Views::SEEN'), EVERY), VERSIONS);
  same('an access point', await filled(await table('desk::Desk::current'), ['ID', 'QTY']), ['a 15', 'b 5']);
  const now = await query('now');
  same('the current rows, from a saved query', await filled(now, ['ID', 'QTY']), ['a 15', 'b 5']);
  const then = await query('then');
  same('the table as of batch 1', await filled(then, ['ID', 'QTY']), ['a 10', 'b 5']);
  await page.screenshot({ path: outPath('history.png') });

  await table('desk::Trades::TRADE', 'desk::Other');
  await until(() => page.evaluate(() => document.body.innerText.includes('has no table yet: deploy desk::Other first')), 'the other deployment empty');
  said.check('a deployment that keeps its history in another file shares none of it', true);

  // that grid is read again with every command, and is still empty: said once in a window, not each time
  const alert = page.locator('.dc-alert');
  while (await alert.count() > 0) await alert.last().getByRole('button', { name: 'OK' }).click();
  watched = true;
  await load('ID,SYMBOL,QTY\na,AAPL,10\nb,MSFT,5\n', 'eod-1');
  watched = false;
  said.check('a table still empty is not said again in a window at each command', alerts === 0, `${alerts}`);

  // WHAT A COMMAND LINE SAYS WITH A FLAG: what the batch says of itself, and that a refusal is to be passed over
  await menu('Data Source…', 'Create');
  await page.locator('.dc-picker-tab[data-section="tables"]').click();
  await tables('desk::Day');
  const button = (name) => page.locator('.dc-picker').getByRole('button', { name, exact: true });
  const field = (name) => page.locator('.dc-picker-list label', { hasText: name }).locator('input, select');
  const notes = page.locator('.dc-picker-list .dc-picker-note');
  const answered = async (shot) => {
    await until(async () => await notes.count() > 0 && await page.locator('.dc-picker-list [role=status]').count() === 0, 'answered');
    await page.screenshot({ path: outPath(`${shot}.png`) });
    return notes.evaluateAll((all) => all.map((n) => n.firstChild.textContent));
  };
  const KEPT_HERE = "This history is in this tab's memory: it is gone when the tab is closed or reloaded.";
  await button('Deploy').click();
  await answered('day-deployed');
  await button('Load a file…').click();
  await page.locator('.dc-picker-list select').first().selectOption('desk::Unsayable');
  said.check('what the window cannot ask for is said, and nothing loaded without it',
    await button('Load').isDisabled() && (await page.locator('.dc-picker-list').textContent()).includes("This window cannot ask for all that a Legs must say: legs holds many values. Give it with the command line's --attributes, or from Python."));
  await page.locator('.dc-picker-list select').first().selectOption('desk::Stock');
  same('a field for each value, by its type', await page.locator('.dc-picker-list .dc-picker-field-label').allTextContents(),
    ['Ingest', 'File for STOCK', 'Rows sent for STOCK', 'Delivery id', 'shift (Shift, optional)', 'prices (Integer, optional)', 'day (StrictDate)', 'note (String, optional)', 'final (Boolean, optional)']);
  const file = (text) => page.locator('.dc-picker-list input[type=file]').setInputFiles({ name: 'stock.csv', mimeType: 'text/csv', buffer: Buffer.from(text) });
  await file('ID,N\na,1\nb,2\nc,3\nd,4\n');
  await button('Load').click();
  said.check('a day it must say is asked for', !await field('day').evaluate((i) => i.validity.valid) && await notes.count() === 0);
  await field('day').fill('2026-12-24');
  await field('shift').selectOption('LATE');
  await field('prices').fill('9007199254740993');
  await field('final').selectOption('false');
  await page.screenshot({ path: outPath('document.png') });
  await button('Load').click();
  same('it lands, and the views that wait say over what', await answered('waits'), ['STOCK: batch 1 landed. Rows: 4 read, 4 added, 0 changed, 0 ended.', 'HELD: batch 1 landed. Rows: 4 read, 4 added, 0 changed, 0 ended.',
    'The views of desk::Waits wait for their barrier, which was given desk::Stock 1, new, saying {"day":"2026-12-24","final":false,"prices":9007199254740993,"shift":"LATE"}.', KEPT_HERE]);
  await button('Refresh them anyway').click();
  same('refreshed though they wait', await answered('ignored'), ['WAITED: batch 1 landed. Rows: 4 read, 4 added, 0 changed, 0 ended.', KEPT_HERE]);
  await button('Load a file…').click();
  await page.locator('.dc-picker-list select').first().selectOption('desk::Stock');
  await file('ID,N\na,1\n');
  await field('day').fill('2026-12-25');
  await button('Load').click();
  same('a file that leaves too few rows is refused', await answered('too-few'), ['Nothing landed: the snapshot of STOCK would leave 1 of the 4 rows it has now, and its ingest keeps at least 50%']);
  said.check('in view, beneath a long form', await button('Load it anyway').evaluate((b) => b.getBoundingClientRect().bottom <= document.querySelector('.dc-picker').getBoundingClientRect().bottom));
  await field('note').fill('another');
  said.check('withdrawn once what was asked is changed', await notes.count() === 0);
  await button('Load').click();
  await answered('too-few-again');
  await button('Load it anyway').click();
  same('and lands where the person says so; the view that would lose as many is refused in turn', (await answered('anyway')).slice(0, 2),
    ['STOCK: batch 2 landed. Rows: 1 read, 0 added, 0 changed, 3 ended.', 'The views of desk::Held were not refreshed: the snapshot of HELD would leave 1 of the 4 rows it has now, and its ingest keeps at least 50%']);
  await button('Refresh it anyway').click();
  same('and lands too', await answered('view-anyway'), ['HELD: batch 2 landed. Rows: 1 read, 0 added, 0 changed, 3 ended.', KEPT_HERE]);
  await button('Refresh…').click();
  await page.locator('.dc-picker-list select').first().selectOption('desk::Waits');
  await button('Refresh').click();
  same('a refresh by hand of views that wait is refused', await answered('by-hand'),
    ['Nothing landed: the views of desk::Waits wait, and none is refreshed: their barrier does not hold over the last batches of desk::Stock']);
  await button('Refresh them anyway').click();
  await until(async () => (await notes.first().textContent()).startsWith('WAITED'), 'refreshed');
  same('and lands where the person says so', await answered('by-hand-anyway'), ['WAITED: batch 2 landed. Rows: 1 read, 0 added, 0 changed, 3 ended.', KEPT_HERE]);
  await button('Load a file…').click();
  await page.locator('.dc-picker-list select').first().selectOption('desk::Stock');
  await page.locator('.dc-picker-list input[type=file]').setInputFiles(['b,5', 'c,6'].map((row, i) => ({ name: `region${i + 1}.csv`, mimeType: 'text/csv', buffer: Buffer.from(`ID,N\n${row}\n`) })));
  await field('day').fill('2026-12-26');
  await field('Rows sent for STOCK').fill('3');
  await button('Load').click();
  same('several files are one delivery, refused where it has fewer rows than were sent', await answered('fewer'), ['Nothing landed: the files of STOCK have 2 rows, and 3 were sent']);
  await field('Rows sent for STOCK').fill('2');
  await button('Load').click();
  same('and lands whole', (await answered('several')).slice(0, 1), ['STOCK: batch 3 landed. Rows: 2 read, 2 added, 0 changed, 1 ended.']);
  await page.keyboard.press('Escape');

  await savedAndOpened('The history');
  same('a saved page reads them again: every version', await filled(trades, EVERY), VERSIONS);
  same('and as of batch 1', await filled(then, ['ID', 'QTY']), ['a 10', 'b 5']);
  same('and the first grid opened', await filled(empty, EVERY), VERSIONS);

  // A DATASET THAT KEEPS BUSINESS DATES (docs/designs/2026-12-26-bitemporal-milestoning.md): one position, told of three
  // times, asked for a day and as known at a batch
  await menu('New Page');
  same('a deployment of tables alone says that they are made', await deploy('desk::Dated'), ['Its tables are made.', KEPT]);
  for (const [batch, told] of ['2026-11-01,100', '2026-12-01,150', '2026-11-15,120'].entries()) {
    const [line] = await load(`ID,AS_OF,QTY\nP1,${told}\n`, '', 'desk::Dated');
    said.check(`what is told of P1, ${told}, lands`, line.startsWith(`POSITION: batch ${batch + 1} landed.`), line);
  }
  const positions = (day, batch, shot) => added('tables', async () => {
    await tables('desk::Dated');
    await page.locator('.dc-picker-row[data-offer="desk::Positions::POSITION"]').click();
    const [on, at] = [asksFor('Business date'), asksFor('Batch')];
    same("it is asked for a day, the latest to start with, and a batch", [await page.locator('.dc-picker-list .dc-picker-field-label').allTextContents(), await on.inputValue(), await at.inputValue()],
      [['Business date (Date; %latest: the rows with no end; empty: every row)', 'Batch (Integer; empty: as known now)'], '%latest', '']);
    if (shot) {
      await page.screenshot({ path: outPath(shot) });
      await at.fill('two');
      await button('Open').click();
      const refused = page.locator('.dc-picker-status.dc-failed');
      await refused.waitFor();
      said.check('a batch that is no whole number is refused in the window, the form kept', (await refused.textContent()).includes("Batch is a whole number from 1, or empty for now: 'two' is neither"), await refused.textContent());
    }
    if (day !== undefined) await on.fill(day);
    await at.fill(batch);
    await button('Open').click();
  });
  const asksFor = (name) => page.locator('.dc-picker-list label', { hasText: name }).locator('input');
  const latest = await positions(undefined, '');
  same('as the form starts: the last that is known', await filled(latest, ['ID', 'QTY']), ['P1 150']);
  await page.screenshot({ path: outPath('business-date-grid.png') });
  const asOfDay = await positions('2026-11-25', '');
  same('a day, as known now', await filled(asOfDay, ['ID', 'QTY']), ['P1 120']);
  const asThen = await positions('2026-11-25', '2', 'business-date-form.png');
  same('that day, as known at batch 2', await filled(asThen, ['ID', 'QTY']), ['P1 100']);
  same('the last that was known at batch 1', await filled(await positions(undefined, '1'), ['ID', 'QTY']), ['P1 100']);
  const ROWS = [`P1 100 1 1`, `P1 100 2 2`, `P1 100 3 ${OPEN}`, `P1 120 3 ${OPEN}`, `P1 150 2 ${OPEN}`];
  const everyRow = await positions('', '');
  same('no day: every row ever landed', await filled(everyRow, EVERY), ROWS);
  same('no day, at batch 2: every period as known then', await filled(await positions('', '2'), ['ID', 'QTY']), ['P1 100', 'P1 150']);
  await savedAndOpened('A day');
  same('a saved page reads the latest', await filled(latest, ['ID', 'QTY']), ['P1 150']);
  same('and the day it was asked for', await filled(asOfDay, ['ID', 'QTY']), ['P1 120']);
  same('and as known at batch 2', await filled(asThen, ['ID', 'QTY']), ['P1 100']);
  same('and every row', await filled(everyRow, EVERY), ROWS);

  // what reads the table through another grid, and a grid kept off the page for the chart that reads it
  await menu('New Page');
  const charted = await table('desk::Trades::TRADE');
  await filled(charted, EVERY);
  await page.locator(`[data-tile="${charted}"], .dc-app`).first().locator('.dc-row .dc-cell').first().click({ button: 'right' });
  await item('Create').hover();
  await page.locator('.dc-menu-item:has(> .dc-menu-label:text-is("Create")) .dc-menu-item:has(> .dc-menu-label:text-is("Visualization"))').first().click();
  const state = page.locator('[data-tile^="chart-"] .dc-tile-state').first();
  await state.click();
  await page.locator('.dc-menu .dc-menu-item', { has: page.locator(':scope > .dc-menu-label', { hasText: /^Pinned$/ }) }).first().click();
  await page.locator(`[data-tile="${charted}"] .dc-tile-remove`).click();
  await until(async () => (await state.textContent()) === 'Detached', 'the chart detached');

  await menu('Flow', 'Create');
  const drag = async (tool, onto) => {
    const [from, to] = [await page.locator(`.dc-flow-tool[data-tool="${tool}"]`).boundingBox(), await page.locator(onto).boundingBox()];
    await page.mouse.move(from.x + from.width / 2, from.y + from.height / 2);
    await page.mouse.down();
    await page.mouse.move(to.x + to.width / 2, to.y + to.height / 2, { steps: 12 });
    await page.mouse.up();
  };
  const boxes = (n) => until(async () => (await page.locator('.dc-flow-box').count()) === n, `${n} boxes`);
  await page.locator('.dc-flow-palette').waitFor();
  await drag('input', '.dc-flow-canvas');
  await page.locator('.dc-picker-tab[data-section="tables"]').click();
  await tables('desk::Kept');
  await page.locator('.dc-picker-row[data-offer="desk::Trades::TRADE"]').click();
  await boxes(1);
  const input = await page.locator('.dc-flow-box').first().getAttribute('data-tile');
  await drag('browse', `.dc-flow-box[data-tile="${input}"]`);
  await boxes(2);
  const after = await page.locator(`.dc-flow-box:not([data-tile="${input}"])`).getAttribute('data-tile');
  same('a box over the table shows its rows', await filled(after, EVERY), VERSIONS);
  await load('ID,SYMBOL,QTY\nc,IBM,7\n');
  const MORE = [...VERSIONS, `c 7 3 ${OPEN}`];
  for (const [what, tile] of [['the box after it', after], ["the detached chart's grid", charted]]) {
    await until(async () => JSON.stringify(await rowsOf(tile, EVERY)) === JSON.stringify(MORE), `${what} read again`);
    said.check(`${what} reads the new row`, true);
  }
} catch (e) {
  said.check('the page did what a person asks of it', false, e instanceof Error ? e.stack : String(e));
  await page.screenshot({ path: outPath('failed.png') });
} finally {
  await browser.close();
  await close();
}
said.done();
