// THE DESK'S MODELS AND TABLES, OPENED FROM THE SOURCE PICKER -- for the desk live in the tab (verify-live-desk.mjs) and
// on a Deephaven server (test/deephaven/desk.mjs), a module of its own for every host of the desk's: a class through the
// desk's data space; a dataset, and an access point whose value is asked for, on the desk's deployment -- each a grid that
// fills and ticks. Then the page saved and opened again: each table is read on the deployment it was opened on. Then the
// tables as saved queries, the deployment asked for.

import { join } from 'node:path';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * `page`, a page of DataCube's site with nothing of the desk open: what a person opens there, checked. The desk's data
 * space is read on its context `context`, its tables on `deployment`; says each finding by `ok` and `fail`, screenshots
 * into `outputs`.
 */
export async function checkDeskSources(page, { ok, fail, outputs, context, deployment, readyMs = 120_000 }) {
  const item = (label) => page.locator(`.dc-menu-item:has(> .dc-menu-label:text-is("${label}"))`).first();
  const menu = async (label, under = 'File') => {
    await page.click('.dc-titlebar-menu');
    if (!(await item(label).isVisible())) await item(under).hover();
    await item(label).click();
  };
  const tiles = () => page.evaluate(() => [...document.querySelectorAll('[data-tile]')].map((t) => t.getAttribute('data-tile')));
  /** A grid's rows as its view has them now, every column; null before its first view. */
  const rowsOf = (tile) => page.evaluate((t) => {
    const v = window.__dataPage?.grid(t)?.view;
    if (!v) return null;
    const cols = v.rows.columns;
    return { columns: cols.map((c) => c.name), rows: Array.from({ length: v.rows.rowCount }, (_, i) => cols.map((c) => String(c.values[i]))) };
  }, tile);
  const until = async (test, what, ms = readyMs) => {
    const end = Date.now() + ms;
    for (;;) {
      const got = await test();
      if (got) return got;
      if (Date.now() > end) throw new Error(`not ${what} in ${ms / 1000} s: ${await page.locator('#status').textContent()}`);
      await sleep(250);
    }
  };
  const filled = (tile) => until(async () => { const g = await rowsOf(tile); return g !== null && g.rows.length > 0 ? g : null; }, `${tile} filled`);
  const ticks = async (tile) => {
    const shows = () => page.locator(`[data-tile="${tile}"]`).first().evaluate((t) => t.textContent);
    const was = await shows();
    await until(async () => (await shows()) !== was, `${tile} ticking`, 30_000);
  };
  /** What `choose` opens in the picker's `section`: the grid it adds to the page. */
  const added = async (section, what, choose) => {
    const before = await tiles();
    await menu('Data Source\u2026', 'Create');
    await page.locator(`.dc-picker-tab[data-section="${section}"]`).click();
    await choose();
    await until(async () => {
      const refused = page.locator('.dc-picker-status.dc-failed');
      if (await refused.count() > 0) throw new Error(`${what}: ${await refused.first().textContent()}`);
      return (await page.locator('.dc-picker').count()) === 0;
    }, `${what} opened`);
    return until(async () => (await tiles()).find((t) => !before.includes(t)), `${what} on the page`);
  };
  /** Opens one offer of `section`, at the place whose name or path `at` matches, `values` typed where asked. */
  const add = (section, at, offer, values = []) => added(section, offer, async () => {
    const choose = async (nth, wanted) => {
      const select = page.locator('.dc-picker select').nth(nth);
      const label = await until(() => select.evaluate((s, w) => (s.disabled ? undefined
        : [...s.options].find((o) => !o.disabled && (new RegExp(w).test(o.textContent) || new RegExp(w).test(o.value)))?.textContent), wanted), `offering ${wanted}`);
      await select.selectOption({ label });
    };
    await choose(0, '^The trader screens$');
    await choose(1, at);
    await page.locator(`.dc-picker-row[data-offer="${offer}"]`).click();
    for (const [i, value] of values.entries()) await page.locator('.dc-picker-list form input').nth(i).fill(value);
    if (values.length > 0) await page.locator('.dc-picker-list form .dc-primary').click();
  });
  const said = (g) => `${g.columns.length} columns, ${g.rows.length} rows shown`;

  await menu('New Page');
  const asClass = await add('models', context, 'marketdata::MarketTrade');
  const trades = await filled(asClass);
  await ticks(asClass);
  ok(`a class through the desk's data space (${context}): marketdata::MarketTrade, ${said(trades)}, ticking`);

  const asDataset = await add('tables', `^${deployment}$`, 'marketdata::MarketDataFeed::MARKET_TRADE');
  const dataset = await filled(asDataset);
  await ticks(asDataset);
  ok(`a dataset on ${deployment}: MARKET_TRADE, ${said(dataset)}, ticking`);

  const atVenue = await add('tables', `^${deployment}$`, 'desk::Desk::trades_at', ['XNAS']);
  const venues = (g) => [...new Set(g.rows.map((r) => r[g.columns.indexOf('VENUE')]))].join();
  const there = await filled(atVenue);
  await ticks(atVenue);
  await page.screenshot({ path: join(outputs, 'desk-sources.png') });
  if (venues(there) === 'XNAS') ok(`an access point on ${deployment}: desk::Desk.trades_at('XNAS'), ${said(there)}, each at XNAS, ticking`);
  else fail(`desk::Desk.trades_at('XNAS') shows the venues ${venues(there)}`);

  // THE PAGE SAVED, and opened again on DataCube's own start: each of the three read where it was
  await menu('Save As\u2026');
  await page.fill('.dc-save-input', 'The desk by hand');
  await page.locator('.dc-save-foot .dc-primary').click();
  await page.locator('.dc-save').waitFor({ state: 'detached', timeout: 30_000 });
  await page.reload();
  await page.waitForFunction(() => document.querySelectorAll('.dc-row').length > 0, undefined, { timeout: readyMs });
  await menu('Open\u2026');
  await page.locator('#cubelib .dc-lib-row', { hasText: 'The desk by hand' }).locator('.dc-lib-button', { hasText: 'Open' }).click();
  for (const tile of [asClass, asDataset, atVenue]) {
    const again = await filled(tile);
    await ticks(tile);
    if (tile === atVenue && venues(again) !== 'XNAS') fail(`the page opened again shows the venues ${venues(again)}`);
  }
  await page.screenshot({ path: join(outputs, 'desk-sources-reopened.png') });
  ok('the page saved and opened again: the class, the dataset and the access point, each filled and ticking');

  // THE SAME TABLES AS SAVED QUERIES, in a store that answers them as legend-studio writes them: a record names no
  // deployment, so DataCube asks for one of those that load the table
  const project = { groupId: 'org.finos.legend.lite.demo', artifactId: 'trader-screens', versionId: 'local' };
  const records = [
    { ...project, id: 'dataset', name: 'Market trades', content: '|#I{marketdata::MarketDataFeed.MARKET_TRADE}#',
      executionContext: { _type: 'ingestExecutionContext', ingestDefinitionPath: 'marketdata::MarketDataFeed', dataSet: 'MARKET_TRADE' } },
    { ...project, id: 'access-point', name: 'Trades on one venue', content: "|#P{desk::Desk.trades_at('XNAS')}#",
      executionContext: { _type: 'dataProductLakehouseAccessExecutionContext', dataProductPath: 'desk::Desk', accessGroupId: 'tables', accessPointId: 'trades_at' } },
  ];
  const site = new URL(page.url());
  site.hash = '';
  site.searchParams.set('queryStore', `${site.origin}/api`);
  await page.route(`${site.origin}/api/lite/v1/queries/**`, (route) => {
    const asked = new URL(route.request().url()).pathname.split('/').pop(); // portable: an HTTP path, compared
    return route.fulfill({ json: asked === 'search' ? records : records.find((q) => q.id === asked) });
  });
  await page.goto(site.href);
  await page.waitForFunction(() => document.querySelectorAll('.dc-row').length > 0, undefined, { timeout: readyMs });
  await menu('New Page');
  for (const { id, name } of records) {
    const tile = await added('saved', name, async () => {
      await page.locator(`.dc-picker-row[data-query="${id}"]`).click();
      await page.locator(`.dc-picker-row[data-deployment="${deployment}"]`).click({ timeout: readyMs });
    });
    const rows = await filled(tile);
    await ticks(tile);
    if (id === 'access-point' && venues(rows) !== 'XNAS') fail(`the saved query “${name}” shows the venues ${venues(rows)}`);
    else ok(`the saved query “${name}”, on ${deployment} as chosen: ${said(rows)}, ticking`);
  }
  await page.screenshot({ path: join(outputs, 'desk-sources-queries.png') });
}
