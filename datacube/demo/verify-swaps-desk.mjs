// THE SWAPS DESK LIVE IN THE TAB, CHECKED (//datacube:verify_swaps_desk_test): DataCube's own site as it is published --
// no config, no server behind it -- opened on the swaps desk (`#example=swaps-desk`, as Open…'s Examples open it), its
// rates market simulated and its swaps priced in the tab's own DuckDB (swaps/live-swaps.ts): its eight tabs, on each every
// grid's rows and every chart drawn, and the tab moving with the market (desk-tabs.mjs). Then the trading desk opened in
// the same tab, and the swaps desk again: two desks with tables of the same names, each reading its own. A small book, 100
// swaps, keeps it short. A screenshot of each tab is the test's output.
//
//   bazel run //datacube:verify_swaps_desk

// first: points Playwright at the Chromium Bazel fetched (as a browser_test; a no-op under bazel run)
import '../../tools/browser/pinned-chromium.mjs';
import { dirname } from 'node:path';
import { chromium } from 'playwright';
import { checkDeskTabs, drawnTiles, shownTiles } from './desk-tabs.mjs';
import { outPath, serve, siteRoot } from './harness.mjs';

const TABS = ['Book', 'P&L', 'Risk', 'Stress', 'Swaps', 'Rates', 'Clients', 'History'];
const outputs = dirname(outPath('desk/opened.png'));
const site = await serve(siteRoot());
const DESK = `http://127.0.0.1:${site.port}/demo/index.html?swaps=100&market-names=40&market-tape=5000&market-feed=off#example=swaps-desk`;

let failed = false;
const fail = (why) => { console.log(`FAIL ${why}`); failed = true; };
const ok = (what) => console.log(`ok   ${what}`);

let browser;
try {
  browser = await chromium.launch();
  const page = await (await browser.newContext({ viewport: { width: 1680, height: 1050 } })).newPage();
  page.on('pageerror', (e) => fail(`page error: ${e.message}`));
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') console.log(`[page ${m.type()}] ${m.text().slice(0, 300)}`); });
  // nothing leaves the loopback: the site is the page's whole world
  const away = [];
  page.on('request', (r) => { if (!/^(http:\/\/127\.0\.0\.1:|blob:|data:)/.test(r.url())) away.push(r.url()); });
  const started = Date.now();
  await page.goto(DESK);
  // the Stress tab's figures are worked out again every ten moves, half a minute apart
  await checkDeskTabs(page, { ok, fail, outputs, started, names: TABS, tickMs: 60_000 });

  // THE SWAPS PRICED: once at the start, then each time the market moved (local-host.ts `__swaps`, for this harness only)
  const priced = async () => {
    const { counts, live } = await page.evaluate(() => window.__swaps());
    if (counts.moves > 0 && counts.stresses > 0 && counts.lastFailure === null && live.lastFailure === null) ok(`the swaps priced at each of ${counts.moves} moves of the market, ${counts.deals} dealt since the start: ${JSON.stringify(counts)}`);
    else fail(`the swaps were not priced: ${JSON.stringify({ counts, live })}`);
  };
  await priced();

  // THE OTHER DESK IN THE SAME TAB, and this one again, each from Open…'s Examples
  const open = async (example) => {
    await page.click('.dc-titlebar-menu');
    const item = page.locator('.dc-menu-item:has(> .dc-menu-label:text-is("Open…"))').first();
    if (!(await item.isVisible())) await page.locator('.dc-menu-item:has(> .dc-menu-label:text-is("File"))').first().hover();
    await item.click();
    await page.locator(`.dc-open-example[data-example="${example}"]`).click();
  };
  for (const [example, first] of [['trading-desk', 'Markets'], ['swaps-desk', 'Book']]) {
    await open(example);
    await page.locator(`.dc-sheet-tab .dc-sheet-label:text-is("${first}")`).waitFor({ timeout: 120_000 });
    const tiles = await drawnTiles(page, 120_000);
    await page.screenshot({ path: outPath(`desk/then-${example}.png`) });
    const wrong = tiles.filter((t) => t.errors.length > 0 || (t.kind === 'grid' ? t.rows === 0 : !t.drawn));
    if (wrong.length > 0) fail(`${example}, opened after the other: ${wrong.map((t) => `${t.id}: ${t.errors.join(' / ') || 'empty'}`).join('; ').slice(0, 600)}`);
    const before = new Map(tiles.map((t) => [t.id, t.shows]));
    const end = Date.now() + 30_000;
    let changed = [];
    while (changed.length === 0 && Date.now() < end) {
      await page.waitForTimeout(1000);
      changed = (await shownTiles(page)).filter((t) => before.has(t.id) && before.get(t.id) !== t.shows);
    }
    if (changed.length > 0) ok(`${example}, opened after the other: ${tiles.length} tiles filled, and moving`);
    else fail(`${example}, opened after the other, does not move`);
  }
  await priced();

  if (away.length === 0) ok('nothing asked of the network: the site and the tab answered everything');
  else fail(`the page reached past the site: ${away.slice(0, 5).join(', ')}`);
} catch (e) {
  fail(String(e?.stack ?? e));
} finally {
  await browser?.close();
  await site.close();
}
console.log(failed ? '\nFAIL the swaps desk in the tab' : '\nok   the swaps desk in the tab');
process.exit(failed ? 1 : 0);
