// A SERVER'S MATERIALIZED VIEWS (//datacube:deephaven_views_test;
// docs/designs/2026-12-24-materialized-views-and-availability.md, "The tab and Deephaven"), run in the pinned Chromium.
// Node drives: one topic behind lite's Kafka door, written by this test; a model of its own, a deployment of one
// appended dataset and the views over it on a Deephaven server; the deployment's plan installed beside lite's loader,
// one view's entry spoiled first (a column's type that is not what the server makes), so that view fails as it is made;
// the pinned Deephaven started on the install, its certificate issued to a wildcard first, the name the loader reaches
// its own server by. The page (views-page.ts) reads the views by a session of its own. Each view holds its function's
// rows, a view kept by key its three milestoning columns, a view over a view the rows of that view, and views of every
// kind of function lite writes there are made of the columns their plan declares; they tick as the topic is written;
// a page connects whatever became of the views, and the view that failed and the view that reads it refuse the queries
// that read them, no other does, and the server's log says why; a restart makes them all again, a page left open over it
// showing its grids again by itself; and a server signed in to with no pre-shared key makes none, and says so. The access
// points of the data product deployed beside them (docs/designs/2026-12-23-access-points-as-views.md) are tables another
// client opens by name, and tick as the views do.

// first: points Playwright at the Chromium Bazel fetched
import '../../../tools/browser/pinned-chromium.mjs';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { chromium } from 'playwright';
import { runfileDirUrl, runfileFromEnv, runfileNamed } from '../../../tools/js/runfiles.mts';
import { installDeephaven, planOf } from '../../demo/deephaven/install.ts';
import { startDeephaven } from '../../demo/deephaven/site.mjs';
import { KafkaDoor } from '../../demo/market-sim/door/kafka-door.ts';
import { LitePlanner } from '../../src/lite-planner.ts';

const TOPIC = 'tp.trades.v1';
const DEPLOYMENT = 't::Served';

const door = new KafkaDoor([{ topic: TOPIC, compacted: false, keepRows: null, keepForMs: null }], () => {});
const brokers = await door.listen(0);
let written = 0;
const trade = (id, desk, qty) => {
  door.append(TOPIC, Date.now() + written++, null, JSON.stringify({ ID: id, DESK: desk, QTY: qty, PX: qty / 4,
    DAY: '2024-01-05', AT: '2024-01-05T10:11:12Z', OK: qty > 100 }));
  door.arrived();
};

/** `->extend(~[F0: r|..., F1: r|...])` of functions of a trade: a column for each. */
const columns = (functions, spec) => functions.map((f, i) => `F${i}: ${spec(f)}`).join(', ');
// A FUNCTION OF EVERY KIND LITE WRITES ON THIS SERVER, a column each: the server makes a column of the type its formula
// gives, and a view whose column is of another type than its plan declares is not made
const SCALARS = ['$r.QTY + 1', '$r.QTY * 2', '$r.QTY / 3', '-$r.QTY', '$r.QTY->abs()', '$r.PX->abs()', '$r.PX * 2', '$r.PX + $r.QTY',
  '$r.PX->round()', '$r.PX->round(1)', '$r.QTY->round()', '$r.PX->ceiling()', '$r.PX->floor()', '$r.QTY->mod(7)', '$r.QTY->rem(7)',
  '$r.PX->sqrt()', '$r.QTY->pow(2)', '$r.PX->exp()', '$r.PX->log10()', '$r.PX->sin()', '$r.QTY->sign()', '$r.PX->sign()',
  '$r.DAY->year()', '$r.DAY->monthNumber()', '$r.DAY->dayOfMonth()', '$r.DAY->dayOfWeekNumber()', '$r.DAY->quarterNumber()',
  '$r.DAY->weekOfYear()', '$r.DAY->dayOfYear()', '$r.AT->hour()', '$r.AT->minute()', '$r.AT->second()', '$r.AT->datePart()',
  '$r.DAY->firstDayOfMonth()', '$r.DAY->firstDayOfWeek()', '$r.AT->firstHourOfDay()', '$r.DAY->adjust(1, DurationUnit.DAYS)',
  '$r.AT->adjust(1, DurationUnit.HOURS)', '$r.DAY->dateDiff(%2024-01-01, DurationUnit.DAYS)',
  '$r.DAY->dateDiff(%2023-01-01, DurationUnit.MONTHS)', '$r.AT->toEpochValue()', '$r.QTY->fromEpochValue()', '$r.ID->length()',
  'if($r.OK, |$r.ID->length(), |$r.ID->length() + 1)', "$r.ID->indexOf('1')", '$r.ID->toUpper()', "$r.ID + 'x'", '$r.ID->substring(0, 1)',
  "$r.ID->startsWith('p')", "$r.ID->contains('1')", '$r.QTY > 5', '$r.PX >= 2.5', '$r.DAY > %2024-01-05', "$r.DESK->isEmpty()",
  'if($r.QTY > 5, |1, |2)', 'if($r.QTY > 5, |1, |2.5)', "if($r.QTY > 5, |'a', |'b')", '$r.QTY->toString()', '$r.PX->toString()',
  '$r.QTY->toFloat()', '1', '1.5', "'a'", 'true', '%2024-01-01', '%2024-01-01T10:00:00', '!$r.OK'];
const TOTALS = ['x|$x.QTY:y|$y->sum()', 'x|$x.PX:y|$y->sum()', 'x|$x.QTY:y|$y->count()', 'x|$x.QTY:y|$y->average()', 'x|$x.QTY:y|$y->max()',
  'x|$x.PX:y|$y->min()', 'x|$x.DAY:y|$y->max()', 'x|$x.AT:y|$y->min()', 'x|$x.PX:y|$y->stdDevSample()', 'x|$x.ID:y|$y->distinct()->count()',
  'x|$x.QTY:y|$y->median()', 'x|$x.PX:y|$y->percentile(0.5)', 'x|1:y|$y->count()', 'x|$x.DAY->year():y|$y->max()',
  'x|$x.ID->length():y|$y->sum()', 'x|$x.ID->length():y|$y->max()', 'x|$x.ID:y|$y->max()'];
const PLACES = ['{p,w,r|$p->rowNumber($r)}', '{p,w,r|$p->rank($w, $r)}', '{p,w,r|$p->denseRank($w, $r)}', '{p,w,r|$p->ntile($r, 4)}',
  '{p,w,r|$p->percentRank($w, $r)}', '{p,w,r|$p->lag($r).QTY}', '{p,w,r|$p->lead($r).PX}', '{p,w,r|$p->first($w, $r).QTY}'];
const RUNNING = ['{p,w,r|$r.QTY}:y|$y->sum()', '{p,w,r|$r.PX}:y|$y->average()', '{p,w,r|$r.ID->length()}:y|$y->max()', '{p,w,r|1}:y|$y->count()'];

const model = `###Relational
Database t::Topics
(
    Table "${TOPIC}" (ID VARCHAR(20) PRIMARY KEY, DESK VARCHAR(8), QTY BIGINT NOT NULL, PX DOUBLE NOT NULL,
      DAY DATE NOT NULL, AT TIMESTAMP NOT NULL, OK BIT NOT NULL)
)

###Lakehouse
Ingest t::Seen Delta<JSON>
[
  TRADES( |#>{t::Topics."${TOPIC}"}# ) pk=[ ID ] writeMode=AppendOnly;
  BIG( |#I{t::Seen.TRADES}#->filter(r|$r.QTY > 100)->select(~[ID, DESK, QTY]) ) writeMode=AppendOnly;
]
Ingest t::Views
[
  BUSY( |#I{t::Views.BY_DESK}#->filter(r|$r.QTY > 150)->select(~[DESK, QTY]) ) writeMode=AppendOnly;
  BY_DESK( |#I{t::Seen.TRADES}#->groupBy(~[DESK], ~[QTY: x | $x.QTY : y | $y->sum()]) ) pk=[ DESK ]
    writeMode=BatchMilestoned;
  SPOILED( |#I{t::Seen.TRADES}#->select(~[ID, QTY]) ) writeMode=AppendOnly;
  OVER_SPOILED( |#I{t::Views.SPOILED}#->select(~[ID]) ) writeMode=AppendOnly;
  SCALARS( |#I{t::Seen.TRADES}#->extend(~[${columns(SCALARS, (f) => `r|${f}`)}]) ) writeMode=AppendOnly;
  TOTALS( |#I{t::Seen.TRADES}#->groupBy(~[DESK], ~[${columns(TOTALS, (f) => f)}]) ) writeMode=AppendOnly;
  PLACES( |#I{t::Seen.TRADES}#->extend(over(~DESK, [~ID->ascending()]), ~[${columns(PLACES, (f) => f)}]) )
    writeMode=AppendOnly;
  RUNNING( |#I{t::Seen.TRADES}#->extend(over(~DESK, [~ID->ascending()]), ~[${columns(RUNNING, (f) => f)}]) )
    writeMode=AppendOnly;
]
Deployment ${DEPLOYMENT}
{
  deploys: [ t::Seen, t::Views, t::Desk ];
  sources: [ t::Brokers: [ t::Topics ] ];
  live: t::Server keep [ appended: all ];
}

###DataProduct
DataProduct t::Desk
{
  accessPoints: [
    tables ('What the desk reads') [
      big ('The big trades, by desk'): LH(|#I{t::Seen.TRADES}#->filter(r|$r.QTY > 100)->select(~[DESK, ID, QTY])),
      busy ('The busy desks'): LH(|#I{t::Views.BUSY}#->extend(~HALF: r|$r.QTY / 2)),
      spoiled ('Of the view that fails'): LH(|#I{t::Views.SPOILED}#->select(~[ID])),
      of_desk ('One desk'): LH(desk: String[1]|#I{t::Seen.TRADES}#->filter(r|$r.DESK == $desk))
    ]
  ]
}

###Relational
Database t::DB
(
  include Ingest t::Seen
  include Ingest t::Views
)

###Connection
RelationalDatabaseConnection t::Server
{
  store: t::DB;
  type: Deephaven;
  specification: Deephaven { host: 'localhost'; port: 10000; useTls: true; };
  auth: PreSharedKey { keyVaultReference: 'dh.psk'; };
}
RelationalDatabaseConnection t::Brokers
{
  store: t::Topics;
  type: Kafka;
  specification: Kafka { bootstrapServers: '127.0.0.1:${brokers}'; };
  auth: Test;
}

###Runtime
Runtime t::OnServer
{
  mappings: [ ];
  connections: [ t::DB: [ live: t::Server ] ];
}
`;

let failed = false;
const fail = (why) => { console.log(`FAIL ${why}`); failed = true; };
const ok = (what) => console.log(`ok   ${what}`);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

// the first trades, before the server starts
for (const [id, desk, qty] of [['a', 'x', 120], ['b', 'x', 40], ['c', 'y', 90], ['d', 'y', 200], ['e', 'z', 10]]) trade(id, desk, qty);

const planner = new LitePlanner({ model, runtime: 't::OnServer', assetBaseUrl: runfileDirUrl('WASM_PLANNER') });
const plan = planOf(await planner.deephaven('plan', { model, deployment: DEPLOYMENT }));
const names = plan.views.map((v) => v.name).filter((n) => !n.startsWith('t__Desk__'));
if (same([...names].sort(), ['BIG', 'BUSY', 'BY_DESK', 'OVER_SPOILED', 'PLACES', 'RUNNING', 'SCALARS', 'SPOILED',
  'TOTALS'])
  && same(plan.views.slice(names.length).map((v) => v.name), ['t__Desk__big', 't__Desk__busy', 't__Desk__spoiled'])
  && names.indexOf('BUSY') > names.indexOf('BY_DESK') && names.indexOf('OVER_SPOILED') > names.indexOf('SPOILED')) {
  ok(`the plan lists each view after the views it reads, then the access points: ${plan.views.map((v) => v.name).join(', ')}`);
} else {
  fail(`the plan's views: ${JSON.stringify(plan.views.map((v) => [v.name, v.reads]))}`);
}
// one view's entry spoiled: the server will make its QTY a long, and the plan now says a double
const spoiled = { ...plan, views: plan.views.map((v) => v.name !== 'SPOILED' ? v
  : { ...v, columns: v.columns.map((c) => c.name === 'QTY' ? { ...c, type: 'double' } : c) }) };
const installed = installDeephaven(join(process.env.TEST_TMPDIR ?? tmpdir(), 'views-app'), spoiled, runfileFromEnv('LOADER'));
let deephaven = startDeephaven({ quiet: true, fixture: 'DEEPHAVEN_FIXTURE', env: installed.env,
  args: [`--app=${installed.app}`, '--names=dns:*.desk.example,ip:127.0.0.1'] });

let browser;
let site;
try {
  const config = await deephaven.next('starting');
  const files = {
    '/views.html': ['text/html', '<!doctype html><meta charset="utf-8"><title>Views</title><script type="module" src="views.js"></script>'],
    '/views.js': ['text/javascript', readFileSync(runfileFromEnv('VIEWS_PAGE'))],
    '/wasm-gc-module-runtime.js': ['text/javascript', readFileSync(runfileNamed('PLANNER', 'wasm-gc-module-runtime.js'))],
    '/classes.wasm': ['application/wasm', readFileSync(runfileNamed('PLANNER', 'classes.wasm'))],
    '/model.pure': ['text/plain; charset=utf-8', model],
    '/config.json': ['application/json', JSON.stringify({ url: config.url, psk: config.psk })],
  };
  site = createServer((req, res) => {
    const f = files[new URL(req.url, 'http://page').pathname];
    if (!f) {
      res.writeHead(404);
      res.end();
      return;
    }
    res.writeHead(200, { 'content-type': f[0] });
    res.end(f[1]);
  });
  const sitePort = await new Promise((done) => site.listen(0, '127.0.0.1', () => done(site.address().port)));
  browser = await chromium.launch();
  const page = await (await browser.newContext({ ignoreHTTPSErrors: true })).newPage();
  page.on('pageerror', (e) => fail(`page error: ${e.message}`));
  page.on('console', (m) => { if (m.type() === 'error') console.log(`page console: ${m.text()}`); });
  /** The page opened anew: a session of its own on the server as it now is. */
  const open = async () => {
    await page.goto(`http://127.0.0.1:${sitePort}/views.html`);
    await page.waitForFunction(() => window.__views?.ready === true || window.__views?.setupError !== undefined, undefined, { timeout: 240_000 });
    const setup = await page.evaluate(() => window.__views.setupError);
    if (setup !== undefined) throw new Error(`the page's setup: ${setup}`);
  };
  const rows = (query) => page.evaluate((q) => window.__views.rows(q), query);
  /** What the server's log says of each view it did not make. */
  const notMade = () => readFileSync(config.log, 'utf8').split('\n').filter((l) => /^the Legend loader: the view \S+ is not made/.test(l));
  /** The views a query of theirs is refused for, the server naming the view it does not hold. */
  const missing = async () => {
    const refused = [];
    for (const v of names) {
      const why = await rows(`|#I{${v === 'BIG' ? 't::Seen' : 't::Views'}.${v}}#`).then(() => null, (e) => String(e?.message ?? e));
      if (why !== null) refused.push(why.includes(`variable '${v}' not found`) ? v : `${v}: ${why}`);
    }
    return refused.sort();
  };
  /** `test`, asked every half second until it holds (its last answer), or null after `ms`. */
  const until = async (test, ms) => {
    const end = Date.now() + ms;
    for (;;) {
      const got = await test();
      if (got) return got;
      if (Date.now() > end) return null;
      await sleep(500);
    }
  };
  const BIG = '#I{t::Seen.BIG}#->sort(~ID->ascending())';
  const BY_DESK = '#I{t::Views.BY_DESK}#->sort(~DESK->ascending())';
  const BUSY = '#I{t::Views.BUSY}#->sort(~DESK->ascending())';
  /** The three views' rows, read by the page's session on the runtime. */
  const read = async () => ({ big: await rows(`|${BIG}`), byDesk: await rows(`|${BY_DESK}`), busy: await rows(`|${BUSY}`) });
  /** What they hold of the trades written so far: `more` is the desk z's later trade. */
  const expected = (more) => ({
    big: more ? [['a', 'x', '120'], ['d', 'y', '200'], ['f', 'z', '500']] : [['a', 'x', '120'], ['d', 'y', '200']],
    byDesk: [['x', '160'], ['y', '290'], ['z', more ? '510' : '10']],
    busy: more ? [['x', '160'], ['y', '290'], ['z', '510']] : [['x', '160'], ['y', '290']],
  });
  /** A keyed view's rows without its digest, which is a hash: its own columns, then the batch it came in and the open one. */
  const shown = (got) => ({ ...got, byDesk: got.byDesk.map((r) => [r[0], r[1]]) });
  const made = async (more) => {
    const got = await read().catch((e) => ({ refused: String(e?.message ?? e) }));
    return got.refused === undefined && same(shown(got), expected(more)) ? got : null;
  };

  // A PAGE CONNECTS with a view missing: the check asks for the tables alone, and once the views are made (a moment
  // after the server says it has started) a query of the view that failed, or of the view over it, is refused, no other
  await open();
  const asked = await page.evaluate(() => window.__views.connect());
  if (same(asked, ['TRADES'])) ok('a page connects while views are missing: the server is asked for its table alone');
  else fail(`on connect the server is asked for ${JSON.stringify(asked)}`);
  const started = Date.now();
  const named = await until(async () => { const m = await missing(); return same(m, ['OVER_SPOILED', 'SPOILED']) ? m : null; }, 60_000);
  if (named !== null) {
    ok(`only a query of the view that failed, or of the view over it, is refused, each by name (${((Date.now() - started) / 1000).toFixed(1)} s after the page opened)`);
  } else {
    fail(`the views whose queries are refused: ${JSON.stringify(await missing())}; the server's log: ${JSON.stringify(notMade())}`);
  }
  const why = await until(() => { const said = notMade(); return said.length === 3 ? said : null; }, 30_000) ?? notMade();
  if (why.length === 3 && why[0].includes('the view SPOILED is not made: java.lang.IllegalStateException: it was made as [[ID,')
    && why[0].includes('not as its plan declares it') && why[1].endsWith('the view OVER_SPOILED is not made: it reads SPOILED, which is not made')
    && why[2].endsWith('the view t__Desk__spoiled is not made: it reads SPOILED, which is not made')) {
    ok(`the server's log says why each is not made: ${why[1]}`);
  } else {
    fail(`the server's log says of the views not made: ${JSON.stringify(why)}`);
  }

  // EACH VIEW ITS FUNCTION'S ROWS, read by a session that did not make it
  const first = await until(() => made(false), 30_000);
  if (first !== null) {
    ok(`each view holds its function's rows: BIG ${JSON.stringify(first.big)}, BY_DESK ${JSON.stringify(shown(first).byDesk)}, BUSY over it ${JSON.stringify(first.busy)}`);
  } else {
    fail(`the views' rows: ${JSON.stringify(await read().catch((e) => String(e)))}, expected ${JSON.stringify(expected(false))}`);
  }
  // a keyed view's three columns, filled as a milestoned table's are: a digest, its one batch, the open batch
  const keyed = first?.byDesk ?? [];
  if (keyed.length === 3 && keyed.every((r) => r.length === 5 && /^[0-9a-f]+$/.test(r[2]) && r[3] === '1' && r[4] === '999999999')) {
    ok(`a view kept by key carries its milestoning columns: ${JSON.stringify(keyed[0])}`);
  } else {
    fail(`a keyed view's milestoning columns: ${JSON.stringify(keyed)}`);
  }

  // THE ACCESS POINTS, opened by name as a client that knows nothing of lite opens a table: each its function's rows;
  // the one that takes a parameter is no table there, and the server's log says so
  const table = (name) => page.evaluate((n) => window.__views.table(n), name);
  /** What the two hold of the trades written so far, or null while they hold anything else. */
  const served = async (more) => {
    const got = await Promise.all(['t__Desk__big', 't__Desk__busy'].map(table)).catch((e) => String(e?.message ?? e));
    const held = [more ? [['x', 'a', '120'], ['y', 'd', '200'], ['z', 'f', '500']] : [['x', 'a', '120'], ['y', 'd', '200']],
      more ? [['x', '160', '80'], ['y', '290', '145'], ['z', '510', '255']] : [['x', '160', '80'], ['y', '290', '145']]];
    return Array.isArray(got) && same(got.map((rows) => [...rows].sort()), held) ? got : null;
  };
  const points = await until(() => served(false), 30_000);
  const unmade = readFileSync(config.log, 'utf8').split('\n').filter((l) => l.startsWith('the Legend loader: the access point '));
  if (points !== null && same(unmade, ['the Legend loader: the access point t::Desk.of_desk is not made: it takes parameters,'
    + " and a table on a Deephaven server takes none: lite's own read of it gives them"])) {
    ok(`another client opens the data product's access points by name: t__Desk__busy ${JSON.stringify(points[1])}; and the log says of the one with a parameter that it is not made`);
  } else {
    fail(`the access points: ${JSON.stringify(await Promise.all(['t__Desk__big', 't__Desk__busy'].map(table)).catch(String))}; the log: ${JSON.stringify(unmade)}`);
  }

  // THEY TICK: a trade written to the topic is in each view that reads it, and in the view over that one
  trade('f', 'z', 500);
  const wrote = Date.now();
  const ticked = await until(async () => { const got = await made(true); return got !== null && await served(true) !== null ? got : null; }, 30_000);
  if (ticked !== null) ok(`a trade written to the topic is in every view and access point within ${((Date.now() - wrote) / 1000).toFixed(1)} s: BUSY ${JSON.stringify(ticked.busy)}`);
  else fail(`after one more trade: ${JSON.stringify(await read().catch((e) => String(e)))}, expected ${JSON.stringify(expected(true))}`);

  // A RESTART MAKES THEM AGAIN: the server keeps nothing, and the loader runs at every start. A page left open over it
  // shows its grids again by itself, one over a view too, which the server refuses until the loader has made it
  const left = { TRADES: '|#I{t::Seen.TRADES}#->select(~[ID, DESK])->sort(~ID->ascending())', BUSY: `|${BUSY}` };
  await page.evaluate((grids) => { for (const [name, query] of Object.entries(grids)) window.__views.open(name, query); }, left);
  const opened = () => page.evaluate(() => window.__views.opened);
  const holds = { TRADES: ['a', 'b', 'c', 'd', 'e', 'f'].map((id, i) => [id, ['x', 'x', 'y', 'y', 'z', 'z'][i]]), BUSY: expected(true).busy };
  /** What the grids answered, once each has answered its rows in a run after its first `than` ones; else null. */
  const shows = async (than) => {
    const got = await opened();
    return Object.entries(holds).every(([name, held]) => got[name].length > than[name] && same(got[name].at(-1), held)) ? got : null;
  };
  const before = await until(() => shows({ TRADES: 0, BUSY: 0 }), 30_000);
  if (before === null) fail(`the grids of a page left open: ${JSON.stringify(await opened())}`);
  deephaven.restart();
  await deephaven.next('restarting');
  const runs = Object.fromEntries(Object.entries(before ?? await opened()).map(([name, answers]) => [name, answers.length]));
  const back = await until(() => shows(runs), 60_000) ?? await opened();
  // the one over a view asked again once, when its view is there, whatever else the loader makes before it
  const refused = back.BUSY.slice(runs.BUSY).filter((answer) => typeof answer === 'string');
  if (same([back.TRADES.at(-1), back.BUSY.at(-1)], [holds.TRADES, holds.BUSY]) && refused.length <= 1) {
    ok(`a page left open over a restart shows its grids again by itself, one over a view once it is there: ${refused[0] ?? 'never refused'}`);
  } else {
    fail(`a page left open over a restart, its grids' runs before it ${JSON.stringify(runs)}: ${JSON.stringify(back)}`);
  }
  await open();
  const again = await until(() => made(true), 60_000);
  const after = await until(async () => { const m = await missing(); return same(m, ['OVER_SPOILED', 'SPOILED']) ? m : null; }, 30_000);
  if (again !== null && after !== null) ok('after a restart every view is made again, and the same two are refused');
  else fail(`after a restart: ${JSON.stringify(await read().catch((e) => String(e)))}; missing ${JSON.stringify(await missing().catch((e) => String(e)))}`);

  // A SERVER SIGNED IN TO ANY OTHER WAY makes no view, since the loader signs in with the server's pre-shared key:
  // the server starts, its tables made, and its log says so by name
  await browser.close();
  browser = undefined;
  await deephaven.stop();
  deephaven = startDeephaven({ quiet: true, fixture: 'DEEPHAVEN_FIXTURE', env: installed.env,
    args: [`--app=${installed.app}`, '--server-flags=-DAuthHandlers=io.deephaven.auth.AnonymousAuthenticationHandler'] });
  const { log } = await deephaven.next('starting, signed in to with no key');
  const none = await until(() => readFileSync(log, 'utf8').split('\n').find((l) => l.startsWith('the Legend loader: no view of')) ?? null, 20_000);
  if (none !== null && none.startsWith(`the Legend loader: no view of deployment ${DEPLOYMENT} is made: the loader signs in to its own`
    + " server with the server's pre-shared key, and this server is signed in to otherwise")) {
    ok('a server signed in to with no pre-shared key starts, makes no view, and says so in its log');
  } else {
    fail(`a server signed in to with no pre-shared key: its log says ${JSON.stringify(none)}`);
  }
} catch (e) {
  fail(String(e?.stack ?? e));
} finally {
  await browser?.close();
  site?.close();
  await deephaven.stop();
  await door.close();
}
console.log(failed ? '\nFAIL the views' : '\nok   the views');
process.exit(failed ? 1 : 0);
