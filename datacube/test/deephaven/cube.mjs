// DATACUBE ON DEEPHAVEN, run in the pinned Chromium (//datacube:deephaven_cube_test; docs/DEEPHAVEN_PLAN_2026_10_22.md
// DH23; phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third unit: on the market demo's tables). Node only
// drives: it starts the market world behind lite's Kafka door and the pinned Deephaven on the desk's deployment
// (test/deephaven/desk-server.ts: lite's loader makes every table from the plan), serves the cube page
// (demo/deephaven/cube.ts: DataCube's own app, planning in the tab on the desk's Deephaven runtime and running on the
// server), and checks what DataCube shows and what the tab sent: the tree's positions are the world's (worked out here
// from what it wrote: test/deephaven/market-positions.ts); a group opened, a pivot, a regroup and a filter -- the app's
// own changes, as its chevrons, zones and filter editor make them -- each send only their own operations, reading the
// grid's base the session made once (the session's counts: bases made, reads of them); a pivot's columns keep their
// names; no table is made twice; the grid ticks, re-run with nothing sent; a desk moved to another region on the
// server, through the market's feed, is shown at a tick; and when Deephaven restarts the page says so and comes back by
// itself. Screenshots of each stage are its outputs.
//
// THE RISK DEMO'S FACTS, ON THE MARKET'S WORLD (the line's test read the risk demo's server script, risk.groovy): its FX
// desk, opened and filtered to, is the market's FX desk (FX e-Trading, in EMEA, one book of currency pairs); its
// regions are the desks' (AMER, EMEA, APAC: a market desk is in one region, its every book with it, where each risk
// desk had a book in each, so a desk's cells in other regions' columns are empty); its currencies the instruments'. The
// change made on the server: the line moved FX's EMEA book to APAC in its script's input table; here the FX desk, its
// one book with it, is moved to APAC by a row of the desks' topic (hr.desks.v1), as its owner publishes one, which
// lite's loader ingests into the server's DESK table; and moved back.
//
// THE BASE CHECKS read the session's counts -- `bases` (made) and `reads` (queries' reads of a held base), beside
// `remade` (tables made again) -- which phase 5's second unit's session keeps (the tab runs the whole plan, its base a
// step of its own): the first view's base, the four gestures that read it (opened, pivoted, regrouped, filtered) and
// the calculated column's new base.

// first: points Playwright at the Chromium Bazel fetched
import '../../../tools/browser/pinned-chromium.mjs';
import { writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { chromium } from 'playwright';
import { statementRequest } from '../../../engine-client/src/deephaven-requests.ts';
import { SOURCE } from '../../demo/deephaven/positions.ts';
import { serveDemo, startDeephaven } from '../../demo/deephaven/site.mjs';
import { DESK } from '../../demo/market-sim/tables.ts';
import { startDeskServer } from './desk-server.ts';
import { marketPositions, tally } from './market-positions.ts';

const outputs = process.env.TEST_UNDECLARED_OUTPUTS_DIR ?? process.env.TEST_TMPDIR ?? '.';

/** The desk the page's gestures open and filter to (demo/deephaven/cube.ts THE_DESK): the risk demo's FX desk, the
 *  market's; the desk moved to another region through the feed, its one book with it. */
const THE_DESK = 'FX e-Trading';
const MOVED = 'DESK-FX';
/** A tick on screen within this many ms of its rows arriving, the median over the ticking window (G1 of
 *  docs/DEEPHAVEN_PLAN_2026_10_22.md). 10 ms until 2026-12-19, when the user ruled 12 ("Let's make the 10ms to be 12ms
 *  instead?", then "Okay" to "Set the cube's tick budget to 12 ms and the board's to 50 ms, measure both 5 times on CI
 *  first, and come back to you only if CI gets close to or goes over them"): the pinned Chromium draws 60 frames a
 *  second, and a tick's time is mostly the wait for the next one -- about half a frame, 8.3 ms, at the median, the
 *  cube's run about 1 ms -- so 10 ms failed three runs of nineteen by 0.2 to 1.1 ms (phase 5 of
 *  docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third unit). */
const TICK_BUDGET_MS = 12;

// the market world behind the door, its own pace, no feed of a real exchange's (its coins simulated), no morning on its
// tape; the desk's deployment installed and the server started on it. Its rows are written every 100 ms (`flushMs`; the
// market's own is 250 ms), so the grid's base changes ten times a second, as the risk demo's did (risk.groovy re-priced
// an instrument every tenth of a second): the ticking below runs about 50 times in its five seconds, as the line's test
// did, not about 20 (2026-12-19, phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third unit)
const server = await startDeskServer(startDeephaven, { feed: 'off', morning: 0, flushMs: 100 });
const config = await server.next('on starting');
const site = await serveDemo(config);
const feed = server.desk.feed;
// the world's positions, as the source reads them; the bank's desks, as the desks' topic carries them
const deskRows = feed.world.bank.desks;
const world = marketPositions(feed);
const positions = (key, only) => tally(world, key, only);
const DESKS = positions((p) => p.desk).size;
const REGIONS = [...positions((p) => p.region).keys()];
const moved = deskRows.find((d) => d.DESK_ID === MOVED);
if (moved === undefined || moved.NAME !== THE_DESK) throw new Error(`the world has no desk ${MOVED}, ${THE_DESK}`);
const HOME = moved.REGION;
/** The source's operations every query over it shares: the positions source (demo/deephaven/positions.ts) planned
 *  alone, as the page plans it, its statement's answers as its request counts them (deephaven-requests.ts) -- its
 *  tables' views, their joins and the market value; the risk demo's were nine. */
const alone = statementRequest((await server.planner.plan(await server.planner.parse(SOURCE))).request,
  'the positions source');
if (alone === undefined) throw new Error('the positions source plans to no Deephaven statement');
const SOURCE_OPS = alone.answers;

let failed = false;
const fail = (why) => { console.log(`FAIL ${why}`); failed = true; };
const ok = (what) => console.log(`ok   ${what}`);
const check = (wrong, what) => (wrong.length > 0 ? fail(`${what}:\n  ${wrong.join('\n  ')}`) : ok(what));
console.log(`     (the world: ${world.length} positions, ${DESKS} desks holding them, regions ${REGIONS.join(', ')})`);
let browser;
try {
  browser = await chromium.launch();
  const page = await (await browser.newContext({ ignoreHTTPSErrors: true, viewport: { width: 1280, height: 860 } })).newPage();
  page.on('pageerror', (e) => fail(`page error: ${e.message}`));
  page.on('console', (m) => console.log(`[page ${m.type()}] ${m.text().slice(0, 300)}`));
  await page.goto(`${site.url}/`);
  const state = () => page.evaluate(() => ({ ...window.__cube, change: undefined,
    said: `${document.getElementById('status')?.textContent ?? ''} | ${document.querySelector('.dc-app-stats')?.textContent ?? ''} | ${(() => { const t = document.getElementById('cube')?.innerText ?? ''; const i = t.indexOf('Error'); return i < 0 ? '' : t.slice(i, i + 1200); })()}` }));
  const until = async (test, what, ms = 120_000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      const s = await state();
      if (s.status === 'failed') throw new Error(`the page failed: ${s.error}`);
      if (test(s)) return s;
      await new Promise((r) => setTimeout(r, 200));
    }
    throw new Error(`not ${what} in ${ms / 1000} s: ${JSON.stringify(await state()).slice(0, 600)}`);
  };
  /** The view's level-one rows: each one's label and the values of `columns`. */
  const level = (s, columns) => new Map(s.rows.map((r) => [r[s.columns.indexOf('__tree')],
    columns.map((c) => r[s.columns.indexOf(c)])]));
  /** Every row's positions against the world's, by label. */
  const against = (s, column, expected) => {
    const wrong = [];
    const rows = level(s, [column]);
    if (rows.size !== expected.size) wrong.push(`${rows.size} rows, not ${expected.size}`);
    for (const [label, n] of expected) if (rows.get(label)?.[0] !== n) wrong.push(`${label}: ${rows.get(label)?.[0]} positions, not ${n}`);
    return wrong;
  };
  /** A pivot's column `column` against the world's, by row: each row's positions, or none where the world has none in
   *  it (a desk with no book in a region has an empty cell: the risk demo's every desk had a book in each region). */
  const againstCells = (s, column, expected) => {
    const wrong = [];
    for (const [label, [n]] of level(s, [column])) {
      const want = expected.get(label);
      if (want === undefined ? Number(n) > 0 : n !== want) wrong.push(`${label}: ${n} positions, not ${want ?? 'none'}`);
    }
    for (const label of expected.keys()) if (!level(s, [column]).has(label)) wrong.push(`no row ${label}`);
    return wrong;
  };
  /** A change as the app makes it, with ticks paused: the view it shows, and what its queries planned and sent. */
  // PROFILE=1: each gesture's CPU profile in the page, its costliest functions and its idle time said (O1)
  const profiler = process.env.PROFILE === '1' ? await page.context().newCDPSession(page) : null;
  if (profiler) {
    await profiler.send('Profiler.enable');
    await profiler.send('Profiler.setSamplingInterval', { interval: 100 });
  }
  const said = (what, profile) => {
    const self = new Map();
    const dt = new Map();
    profile.samples.forEach((id, i) => dt.set(id, (dt.get(id) ?? 0) + (profile.timeDeltas[i] ?? 0)));
    for (const n of profile.nodes) {
      const f = n.callFrame;
      const key = `${f.functionName || '(anonymous)'} ${f.url.split('/').pop()}:${f.lineNumber + 1}`;
      self.set(key, (self.get(key) ?? 0) + (dt.get(n.id) ?? 0) / 1000);
    }
    const total = [...self.values()].reduce((t, x) => t + x, 0);
    const idle = self.get('(idle) :0') ?? 0;
    const top = [...self].filter(([k]) => !/^\((idle|program|garbage collector)\)/.test(k)).sort((a, b) => b[1] - a[1]).slice(0, 12);
    console.log(`     (${what} in the page: ${total.toFixed(0)} ms sampled, idle ${idle.toFixed(0)}, program `
      + `${(self.get('(program) :0') ?? 0).toFixed(0)}, gc ${(self.get('(garbage collector) :0') ?? 0).toFixed(0)}; `
      + top.map(([k, ms]) => `${k} ${ms.toFixed(1)}`).join('; ') + ')');
  };
  const change = async (what) => {
    const before = await state();
    if (profiler) await profiler.send('Profiler.start');
    await page.evaluate(() => performance.clearMeasures());
    const started = Date.now();
    const kind = await page.evaluate((w) => window.__cube.change(w), what);
    const ms = Date.now() - started;
    // the page's own account of it: each step's time on its performance timeline (O1), summed by step
    const steps = await page.evaluate(() => {
      const out = {};
      for (const m of performance.getEntriesByType('measure')) {
        if (!m.name.startsWith('dh:')) continue;
        const s = out[m.name.slice(3)] ??= { n: 0, ms: 0, first: m.startTime, last: m.startTime + m.duration };
        s.n++;
        s.ms += m.duration;
        s.first = Math.min(s.first, m.startTime);
        s.last = Math.max(s.last, m.startTime + m.duration);
      }
      return out;
    });
    console.log(`     (${what} steps: ${Object.entries(steps).map(([k, s]) => `${k} ${s.n}x ${s.ms.toFixed(1)} ms`).join(', ')})`);
    if (profiler) said(what, (await profiler.send('Profiler.stop')).profile);
    const after = await state();
    if (kind !== 'applied') throw new Error(`the ${what} was ${kind}: ${after.error}`);
    // the server's own account of it (its operation log): the operations it made, and its compiling
    const ops = await page.evaluate((t) => window.__cube.serverOps(t), started - 5);
    const top = ops.filter((o) => o.depth === 0);
    const compiled = ops.filter((o) => o.compiling);
    console.log(`     (${what}: the server made ${top.length} operations in ${top.reduce((t, o) => t + o.ms, 0).toFixed(0)} ms, `
      + `${compiled.length} compilations ${compiled.reduce((t, o) => t + o.ms, 0).toFixed(0)} ms`
      + `${compiled.length > 0 ? `: ${compiled.map((o) => JSON.stringify(o.description.slice(0, 400))).join(' | ')}` : ''})`);
    const queries = after.counts.queries - before.counts.queries;
    const planned = after.counts.planned - before.counts.planned;
    const sent = after.counts.sent - before.counts.sent;
    // the session's bases (phase 5's second unit): reads of a held base, bases made, and the statements it sent as
    // answers (the tables it made, less the bases among them)
    const reads = after.counts.reads - before.counts.reads;
    const made = after.counts.bases - before.counts.bases;
    const answers = after.counts.made - before.counts.made - made;
    return { after, queries, planned, sent, ms, reads, made, answers };
  };
  /** A gesture's time to the view within its budget (docs/DEEPHAVEN_PLAN_2026_10_22.md G1): measured, a regroup or a
   *  filter typically 100-115 ms in the pinned Chromium, 190 on a busy machine; the budget holds the gains, not a
   *  fast machine's numbers. Something new -- a formula's first appearance on the server, a calculated column -- has
   *  none: its one-time compile is the server's. */
  const within = (c, what, budgetMs) => (c.ms <= budgetMs ? ok(`${what}: ${c.ms} ms to the view, within its ${budgetMs} ms`)
    : fail(`${what}: ${c.ms} ms to the view, past its ${budgetMs} ms budget`));
  /** Each query of a change read the grid's base the session holds (B1; phase 5): none of the source's operations sent
   *  with it, and no base made again. */
  // `own`: operations a query's shape has of its own beyond one (a pivot's cells: a filter and a join for each value).
  // THE BOUND READS `sent` (2026-12-19, phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third unit, over its
  // second): `sent < (SOURCE_OPS + 1) * queries + own`, the line's bound over what the session sent where the line's read
  // `planned`. The line's base was a table server-base.ts made outside every plan, so a query's `planned` was its own
  // operations; under the second unit the base is a step of each query's plan, made once and then held, and `planned`
  // counts its operations in every query, sent or not (deephaven.ts `run`). No looser than the line's: what a query
  // sends is its own operations, as the line's `planned` counted them, and its base's whenever the base is sent again,
  // which the line's `planned` never held (its base made again was server-base.ts's own statement); it sends fewer only
  // where its own result is held in the session, and then it sends nothing, its base included. `made === 0` stays
  // beside it, as the line's.
  // A READ OF THE HELD BASE FOR EACH STATEMENT SENT (2026-12-19, the same unit): `reads >= answers`, where the line's
  // was `based >= queries`. The line's runner counted each query it ran over the base; the second unit's session counts
  // a read for each statement it sends that reads a table it holds, and a query whose whole answer the session holds
  // sends no statement and so reads nothing (seen: the desk opened by 2 queries, 1 of them answered from its held
  // result, 8 operations sent). No looser than the line's: every statement the gesture sent must have read the held
  // base, a query written without it (sent as written, its source in it) failing as before, and a base made again
  // failing `made === 0`; the queries it no longer asks a read of are those that sent nothing at all.
  const reused = (c, what, own = 0) => (c.queries > 0 && c.reads >= c.answers && c.made === 0
    && c.sent < (SOURCE_OPS + 1) * c.queries + own
    ? ok(`${what}: ${c.queries} queries planned ${c.planned} operations and sent ${c.sent}, each reading the grid's base on the server; ${c.ms} ms to the view`)
    : fail(`${what}: ${c.queries} queries planned ${c.planned} operations and sent ${c.sent}; ${c.reads} reads of a base by ${c.answers} statements sent, ${c.made} bases made`));

  const first = await until((s) => s.status === 'live' && s.views >= 1, 'live');
  await page.evaluate(() => { window.__cube.paused = true; });
  if (first.counts.bases === 1 && first.counts.reads >= first.counts.queries) {
    ok(`the grid's base is one table on the server: its joins and its market value made once, read by its ${first.counts.queries} queries (${SOURCE_OPS} operations)`);
  } else {
    fail(`the grid's base: ${first.counts.bases} bases made, ${first.counts.reads} reads of them by ${first.counts.queries} queries`);
  }
  check(against(first, 'pid', positions((p) => p.desk)), 'the tree by desk: each desk\'s positions are the world\'s');
  const receipt = await page.evaluate(() => document.querySelector('.dc-app-stats')?.textContent ?? '');
  if (receipt.includes('the Deephaven server at 127.0.0.1')) ok('the status bar\'s receipt names the Deephaven server');
  else fail(`the status bar says ${JSON.stringify(receipt)}`);
  await page.screenshot({ path: join(outputs, '1-tree.png') });

  // a group opened: its level's own query, over the grid's base
  const expand = await change('expand');
  reused(expand, `the ${THE_DESK} desk opened`);
  const opened = level(expand.after, ['pid']);
  const sectors = positions((p) => p.sector, (p) => p.desk === THE_DESK);
  const openWrong = [];
  if (opened.size !== DESKS + sectors.size) openWrong.push(`${opened.size} rows, not ${DESKS + sectors.size}`);
  for (const [sector, n] of sectors) if (opened.get(sector)?.[0] !== n) openWrong.push(`${sector}: ${opened.get(sector)?.[0]}, not ${n}`);
  check(openWrong, `the ${THE_DESK} desk's sectors under it, each with the world's positions`);
  await page.screenshot({ path: join(outputs, '1-opened.png') });
  // and closed again: the tree as it was, every table its rows read kept alive already
  const closed = await change('collapse');
  if (closed.sent === 0) ok(`the ${THE_DESK} desk closed: ${closed.queries} queries, nothing sent; ${closed.ms} ms to the view`);
  else fail(`closing the ${THE_DESK} desk sent ${closed.sent} operations`);
  within(closed, `the ${THE_DESK} desk closed`, 150);

  // a pivot on region: two queries (its values, then the level), each over the grid's base
  const pivot = await change('pivot');
  // the pivot's cells with no formula (P1): each region's rows taken by a filter and joined back
  reused(pivot, 'pivoted by region', 2 * REGIONS.length);
  const pivotWrong = [];
  for (const region of REGIONS) {
    const column = `${region}__|__pid`;
    if (!pivot.after.columns.includes(column)) pivotWrong.push(`no column ${column}: ${pivot.after.columns.join(', ')}`);
    else pivotWrong.push(...againstCells(pivot.after, column, positions((p) => p.desk, (p) => p.region === region)));
  }
  const placed = pivot.after.columns.filter((c) => /^__c\d+$/.test(c));
  if (placed.length > 0) pivotWrong.push(`columns named by their place: ${placed.join(', ')}`);
  check(pivotWrong, 'the pivot\'s columns keep their names, each region\'s positions the world\'s');
  await page.screenshot({ path: join(outputs, '2-pivot.png') });

  const regroup = await change('regroup');
  reused(regroup, 'regrouped by region and currency');
  within(regroup, 'the regroup', 250);
  check(against(regroup.after, 'pid', positions((p) => p.region)), 'the tree by region: the world\'s positions');
  await page.screenshot({ path: join(outputs, '3-regroup.png') });

  const filter = await change('filter');
  reused(filter, `filtered to the ${THE_DESK} desk`);
  within(filter, 'the filter', 250);
  check(against(filter.after, 'pid', positions((p) => p.region, (p) => p.desk === THE_DESK)),
    `the ${THE_DESK} desk by region: the world's positions`);
  await page.screenshot({ path: join(outputs, '4-filter.png') });

  // a leaf-level calculated column: a new base, made once, the column a stored column of it
  const calc = await change('calc');
  const mvk = level(calc.after, ['mv', 'mvk']);
  const calcWrong = [];
  if (calc.made !== 1) calcWrong.push(`${calc.made} bases made, ${calc.reads} reads of a base`);
  for (const [label, [mv, k]] of mvk) if (!(Math.abs(mv / 1000 - k) <= 1e-9 * Math.abs(mv))) calcWrong.push(`${label}: mvk ${k}, mv ${mv}`);
  if (mvk.size === 0) calcWrong.push(`no rows: ${calc.after.columns.join(', ')}`);
  check(calcWrong, `a calculated column added: one new base on the server, each row's mvk its market value in thousands; ${calc.ms} ms to the view`);

  // TICKING: every result on screen followed live; at each change the cube runs again from the live rows -- nothing
  // sent, nothing fetched -- and the grid paints
  await until((s) => s.counts?.following > 0, 'following the view', 30_000);
  const t0 = await state();
  // PROFILE=1 (`--test_env=PROFILE=1`): the ticking window's CPU profile, its costliest functions said, the profile an output
  const profiling = process.env.PROFILE === '1' ? await page.context().newCDPSession(page) : null;
  if (profiling) {
    await profiling.send('Profiler.enable');
    await profiling.send('Profiler.setSamplingInterval', { interval: 100 });
    await profiling.send('Profiler.start');
  }
  await page.evaluate(() => { window.__cube.paused = false; });
  await new Promise((r) => setTimeout(r, 5000));
  const t1 = await state();
  if (profiling) {
    const { profile } = await profiling.send('Profiler.stop');
    writeFileSync(join(outputs, 'ticking.cpuprofile'), JSON.stringify(profile));
    const self = new Map();
    const dt = new Map();
    profile.samples.forEach((id, i) => dt.set(id, (dt.get(id) ?? 0) + (profile.timeDeltas[i] ?? 0)));
    for (const n of profile.nodes) {
      const f = n.callFrame;
      const key = `${f.functionName || '(anonymous)'} ${f.url.split('/').pop()}:${f.lineNumber + 1}`;
      self.set(key, (self.get(key) ?? 0) + (dt.get(n.id) ?? 0) / 1000);
    }
    const top = [...self].filter(([k]) => !/^\((idle|program|garbage collector)\)/.test(k)).sort((a, b) => b[1] - a[1]).slice(0, 30);
    console.log(`the ticking window's costliest functions (self ms over 5 s; idle ${(self.get('(idle) :0') ?? 0).toFixed(0)}):`);
    for (const [k, ms] of top) console.log(`  ${ms.toFixed(1).padStart(8)}  ${k}`);
  }
  const refreshes = t1.refreshes - t0.refreshes;
  const fetched = t1.counts.fetched - t0.counts.fetched;
  const live = t1.counts.live - t0.counts.live;
  const mv = (s) => JSON.stringify(s.rows.map((r) => r[s.columns.indexOf('mv')]));
  const paints = [...t1.tickToPaint].sort((a, b) => a - b);
  const p = (q) => paints[Math.min(paints.length - 1, Math.floor(q * paints.length))]?.toFixed(1);
  const median = (xs) => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)]?.toFixed(1);
  if (refreshes < 10) fail(`${refreshes} runs in 5 s (${t1.ticks - t0.ticks} ticks)`);
  else if (t1.counts.sent !== t0.counts.sent) fail(`ticking sent ${t1.counts.sent - t0.counts.sent} operations`);
  else if (fetched !== 0) fail(`ticking fetched ${fetched} results, answered ${live} live`);
  else if (mv(t1) === mv(t0)) fail('the market values did not change');
  else if (!(Number(p(0.5)) <= TICK_BUDGET_MS)) {
    fail(`a tick on screen ${p(0.5)} ms after its rows arrived, past its ${TICK_BUDGET_MS} ms budget (G1)`);
  }
  else ok(`it ticks: ${refreshes} runs in 5 s, ${live} results answered live, nothing sent or fetched; on screen `
    + `${p(0.5)} ms (p95 ${p(0.95)}) after a tick's rows arrived, within its ${TICK_BUDGET_MS} ms budget, the cube's run `
    + `${median(t1.runMs)} ms of it; ${t1.counts.following} results followed`);
  await page.screenshot({ path: join(outputs, '5-ticking.png') });
  if (t1.counts.remade === 0) ok(`no table made twice: ${t1.counts.queries} queries planned ${t1.counts.planned} operations, ${t1.counts.sent} sent`);
  else fail(`${t1.counts.remade} tables made twice`);

  // A PIVOT VALUE APPEARING ON THE SERVER (P1, DH27): the FX desk's positions by region, then the desk moved to APAC
  // through the market's feed -- a row of the desks' topic, which lite's loader ingests into the server's DESK table, as
  // the desk's owner publishes one -- and the next tick runs the cube again, its pivot's values (followed live) say a
  // new region, and the grid has a column for it, made as a change is: no gesture, nothing held but this grid's next
  // tick
  const region = (where) => feed.world.publish(DESK, [{ ...moved, REGION: where }]);
  const theDesks = positions((p) => p.desk, (p) => p.deskId === MOVED).get(THE_DESK);
  await page.evaluate(() => { window.__cube.paused = true; });
  const byRegion = await change('pivot');
  if (byRegion.after.columns.includes('APAC__|__pid')) fail(`APAC before any book is there: ${byRegion.after.columns.join(', ')}`);
  await page.evaluate(() => { window.__cube.paused = false; });
  const movedAt = Date.now();
  await region('APAC');
  const apac = await until((s) => s.columns.includes('APAC__|__pid'), 'a column for APAC', 30_000);
  const appeared = Date.now() - movedAt;
  // the desk's one book, and every position of it, in APAC; none left in its own region
  const fx = level(apac, ['APAC__|__pid', `${HOME}__|__pid`]).get(THE_DESK);
  if (fx?.[0] === theDesks && !(Number(fx[1]) > 0)) {
    ok(`a desk moved to APAC through the market's feed: the grid's column for APAC ${appeared} ms after, `
      + `${THE_DESK}'s ${theDesks} positions in it, none in ${HOME}`);
  } else {
    fail(`a desk moved to APAC: ${THE_DESK} by region ${JSON.stringify(fx)} (APAC, ${HOME}), not ${theDesks} in APAC, `
      + `after ${appeared} ms`);
  }
  await page.screenshot({ path: join(outputs, '6-new-region.png') });
  await region(HOME);
  await until((s) => !s.columns.includes('APAC__|__pid'), 'APAC gone again', 30_000);
  ok('moved back: the column for APAC gone at a tick');
  // the view the restart is checked by: the desk's positions by region again
  await page.evaluate(() => { window.__cube.paused = true; });
  await change('regroup');
  await page.evaluate(() => { window.__cube.paused = false; });

  // a restart: Deephaven keeps no session across one; lite's loader makes its tables again from the feed and the
  // dropped files, and the cube comes back by itself
  server.restart();
  const down = await until((s) => s.status === 'reconnecting', 'reconnecting after the restart', 60_000);
  ok(`the page saw the server go (${down.error.slice(0, 80)})`);
  await page.screenshot({ path: join(outputs, '6-reconnecting.png') });
  const restarted = await server.next('on restarting');
  if (!restarted.restarted) fail(`the fixture answered ${JSON.stringify(restarted)}`);
  const back = await until((s) => s.status === 'live' && s.reconnects >= 1 && s.refreshes >= t1.refreshes + 3,
    'live again and ticking', 120_000);
  check(against(back, 'pid', positions((p) => p.region, (p) => p.desk === THE_DESK)),
    `back after the restart (${back.reconnects} sign-ins; the engine's counts ${JSON.stringify(back.counts)}), the same view, ticking`);
  await page.screenshot({ path: join(outputs, '7-back.png') });
} catch (e) {
  fail(String(e?.stack ?? e));
} finally {
  await browser?.close();
  site.close();
  await server.stop();
}
process.exit(failed ? 1 : 0);
