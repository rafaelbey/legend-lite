// WHAT A BROWSER TEST DOES WITH DATACUBE'S PAGE AS A PERSON DOES: a command from its menu, a source from its picker, and a
// grid's rows read back.

/** The gestures of a test on `page`. */
export function driver(page) {
  const until = async (test, what, ms = 60_000) => {
    const end = Date.now() + ms;
    for (;;) {
      const got = await test();
      if (got) return got;
      if (Date.now() > end) throw new Error(`not ${what} in ${ms / 1000} s: ${await page.evaluate(() => document.body.innerText.slice(0, 2000))}`);
      await page.waitForTimeout(100);
    }
  };
  const item = (label) => page.locator(`.dc-menu-item:has(> .dc-menu-label:text-is("${label}"))`).first();
  const menu = async (label, under = 'File') => {
    await page.click('.dc-titlebar-menu');
    if (!(await item(label).isVisible())) await item(under).hover();
    await item(label).click();
  };
  const tiles = () => page.evaluate(() => [...document.querySelectorAll('[data-tile]')].map((t) => t.getAttribute('data-tile')));
  /** A grid's rows, sorted, `columns` of them; null before its first view. */
  const rowsOf = (tile, columns) => page.evaluate(([t, names]) => {
    const v = window.__dataPage?.grid(t)?.view;
    if (!v) return null;
    const cols = names.map((n) => v.rows.columns.find((c) => c.name === n));
    return Array.from({ length: v.rows.rowCount }, (_, i) => cols.map((c) => String(c?.values[i])).join(' ')).sort();
  }, [tile, columns]);
  const filled = (tile, columns) => until(async () => { const r = await rowsOf(tile, columns); return r?.length > 0 ? r : null; }, `${tile} filled`);
  /** What `choose` opens in the picker's `section`: the grid it adds to the page. */
  const added = async (section, choose) => {
    const before = await tiles();
    await menu('Data Source…', 'Create');
    await page.locator(`.dc-picker-tab[data-section="${section}"]`).click();
    await choose();
    await until(async () => {
      const refused = page.locator('.dc-picker-status.dc-failed');
      if (await refused.count() > 0) throw new Error(await refused.first().textContent());
      return (await page.locator('.dc-picker:not(dialog)').count()) === 0;
    }, 'opened');
    return until(async () => (await tiles()).find((t) => !before.includes(t)), 'on the page');
  };
  /** In the picker's window that is open: `project`, by its title, and then a place of it, by its path. */
  const places = async (project, place) => {
    const select = (n) => page.locator('.dc-picker select').nth(n);
    await until(() => select(0).evaluate((s, title) => [...s.options].some((o) => o.textContent === title), project), 'the project offered');
    await select(0).selectOption({ label: project });
    await until(() => select(1).evaluate((s) => !s.disabled), 'the places offered');
    await select(1).selectOption(place);
  };
  return { until, item, menu, tiles, rowsOf, filled, added, places };
}
