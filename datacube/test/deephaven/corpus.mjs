// THE STRESS CORPUS ON DEEPHAVEN, AGAINST THE ORACLE (//datacube:deephaven_corpus_test; docs/DEEPHAVEN_TRADER_DEMOS_
// 2026_10_24.md, task 15), run in the pinned Chromium. Node only drives: it has the stress suites' own tool make the
// cases (//compatibility/test-runner:stress_deephaven cases: each test's plan on a Deephaven runtime and its
// expectation, and the corpus's tables), starts the pinned Deephaven holding the tables (test/deephaven/corpus/
// corpus.groovy), serves the page that sends every planned test's plan to it (corpus-page.ts), collects each answer,
// one JSON line a test, and hands them to the same tool's judge (`judge`): each answer's rows against the test's
// expectation, as the stress suites judge DuckDB's and H2's. The count of passes is held to its floor.
//
// THEN THE TRADING DESK'S SCREENS (2026-10-27; on `main` from phase 3's unit 2 of
// docs/designs/2026-12-18-deephaven-landing-phase-3.md): a server of their own holding the corpus's tables with the
// desk's rows added (desk-tables.json; test/deephaven/desk-rows.csv), each screen's plan on Deephaven sent as the
// corpus's are, its expectation what DuckDB answers to the same call over the same rows (desk-cases.json) -- every one
// held to passing.

// first: points Playwright at the Chromium Bazel fetched
import '../../../tools/browser/pinned-chromium.mjs';
import { spawnSync } from 'node:child_process';
import { appendFileSync, createReadStream, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { chromium } from 'playwright';
import { runfileFromEnv } from '../../../tools/js/runfiles.mts';
import { startDeephaven } from '../../demo/deephaven/site.mjs';

/**
 * THE FLOOR: the corpus tests the Deephaven target answers as the oracle does, which a change may not lower. Moves only
 * with a dated note naming the task (AGENTS.md: guard files are load-bearing).
 *
 * 2026-10-25, task 15 (the lane's first floor): 4,191 of the 4,195 tests that plan on Deephaven pass. The four that do
 * not: CF_Confluence, O1_CounterpartyOtherwise and F32 fail on DuckDB too (the stress suites' own ledgers), and
 * TF_TapeEma's slow EMA differs from SQL's in its last digits (Deephaven's EMA decays by ticks: docs/DEEPHAVEN_TRADER_
 * DEMOS_2026_10_24.md §6). 653 have no plan on Deephaven (the judge's deephaven-without.txt, by reason).
 *
 * 2026-12-11, the Deephaven end-to-end plan's null work (D14, D15) and the corpus's Deephaven-only differences fixed (a
 * date beside a date-time, a mean of decimals, a Number read exactly): 4,191 -> 4,936 of the 4,953 that plan. The 17
 * that do not: 16 fail on DuckDB too, lite's own (each run alone with //compatibility/test-runner:stress_tool, the same
 * day), and TF_TapeEma's last digit (plan D16, the ema-moving-average register row). 1,249 have no plan on Deephaven.
 *
 * 2026-12-18, the lane's first run on `main`'s code (phase 2's unit 5 of docs/designs/2026-12-18-deephaven-landing-
 * phase-2.md: the corpus's half alone, the desk's screens phase 3's), on the pinned 43.1 server: 4,936 of 6,202, the
 * floor unmoved. The same 17 of the 4,953 that plan do not pass, by name; the same 1,249 have no plan; the server
 * refused none.
 */
const FLOOR = 4936;

const outputs = process.env.TEST_UNDECLARED_OUTPUTS_DIR ?? process.env.TEST_TMPDIR ?? '.';
mkdirSync(outputs, { recursive: true });

/**
 * One pass: a Deephaven started holding `tables`, every case of `cases` sent to it from the page, the answers judged
 * into `out`. Answers the judge's counts, or null where the pass failed (said).
 */
const pass = async (name, cases, tables, out) => {
  mkdirSync(out, { recursive: true });
  const results = join(out, 'results.jsonl');
  writeFileSync(results, '');
  const deephaven = startDeephaven({ quiet: true, fixture: 'CORPUS_FIXTURE', app: 'CORPUS_APP', env: { CORPUS_TABLES: tables } });
  let site;
  let browser;
  try {
    const config = await deephaven.next('starting');
    const files = {
      '/corpus.html': ['text/html', '<!doctype html><meta charset="utf-8"><title>The corpus on Deephaven</title>'
        + '<script type="module" src="corpus.js"></script>'],
      '/corpus.js': ['text/javascript', readFileSync(runfileFromEnv('CORPUS_PAGE'))],
      '/config.json': ['application/json', JSON.stringify({ url: config.url, psk: config.psk })],
    };
    // the page's own origin, not the server's (http, another port), so every call to Deephaven is cross-origin, as
    // DataCube's are. Served for real, on the loopback: a page Playwright routes counts as a PUBLIC site, and Chrome
    // keeps a public site's page from a loopback address without the person's permission (its Local Network Access
    // rule, measured on the pinned Chromium: "Permission was denied for this request to access the `loopback` address
    // space")
    site = createServer((req, res) => {
      const path = new URL(req.url, 'http://page').pathname;
      if (path === '/cases.json') {
        res.writeHead(200, { 'content-type': 'application/json' });
        createReadStream(cases).pipe(res);
        return;
      }
      if (path === '/results' && req.method === 'POST') {
        const parts = [];
        req.on('data', (b) => parts.push(b));
        req.on('end', () => {
          appendFileSync(results, Buffer.concat(parts));
          res.writeHead(204);
          res.end();
        });
        return;
      }
      const f = files[path];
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
    let pageFailed = false;
    page.on('pageerror', (e) => { console.log(`page error: ${e.message}`); pageFailed = true; });
    page.on('console', (m) => { if (m.type() === 'error') console.log(`page console: ${m.text().slice(0, 300)}`); });
    const started = Date.now();
    await page.goto(`http://127.0.0.1:${sitePort}/corpus.html`);
    for (;;) {
      const v = await page.evaluate(() => window.__corpus);
      if (v?.done) break;
      if (Date.now() - started > 3_000_000) throw new Error(`${name}: not sent in 50 minutes`);
      if (v) console.log(`     ${name}: ${v.sent} sent, ${v.answered} answered, ${v.refused} refused (${((Date.now() - started) / 1000).toFixed(0)} s)`);
      await new Promise((r) => setTimeout(r, v?.sent > 100 ? 30_000 : 2_000));
    }
    const sent = await page.evaluate(() => window.__corpus);
    if (sent.setupError) {
      console.log(`FAIL ${name}, the setup: ${sent.setupError}`);
      return null;
    }
    console.log(`     ${name}: ${sent.sent} plans sent in ${((Date.now() - started) / 1000).toFixed(0)} s: ${sent.answered} answered, ${sent.refused} refused by the server`);
    // THE JUDGE: the stress suites' own, over each answer
    const judged = spawnSync(runfileFromEnv('TOOL'), ['judge', cases, results, out], { encoding: 'utf8', maxBuffer: 1 << 26 });
    process.stdout.write(judged.stdout);
    process.stderr.write(judged.stderr);
    if (judged.status !== 0) {
      console.log(`FAIL ${name}: the judge exited ${judged.status}`);
      return null;
    }
    return pageFailed ? null : JSON.parse(readFileSync(join(out, 'deephaven-counts.json'), 'utf8'));
  } finally {
    await browser?.close();
    site?.close();
    await deephaven.stop();
  }
};

/**
 * THE CASES, made by the test, not by a build step (phase 2's follow-up, 2026-12-19): a build step's tool is built for
 * the machine that runs the build (Bazel's exec configuration), a second build of core and all below it that the
 * product job, the one this lane's CI job waits for, does not make; the judge's own binary, run here, is built on core
 * as the product job builds it. Into the test's scratch folder (outside Bazel, the system's), never its outputs:
 * cases.json is about 100 MB. With the desk's model, its data space's contexts and its rows, the desk's screens too
 * (desk-cases.json, desk-tables.json), each expecting what DuckDB answers to the same call. Answers the folder, or null
 * where the tool failed (said).
 */
const made = () => {
  const folder = join(process.env.TEST_TMPDIR ?? tmpdir(), 'corpus-cases');
  mkdirSync(folder, { recursive: true });
  const started = Date.now();
  const tool = spawnSync(runfileFromEnv('TOOL'), [
    // DuckDB's library by its path in the runfiles: the tool's own flag names it from where `bazel run` starts it
    `--jvm_flag=-Dlegend.duckdb.library=${runfileFromEnv('DUCKDB_LIBRARY')}`,
    'cases', folder, runfileFromEnv('DESK_MODEL'), runfileFromEnv('DESK_ENVIRONMENTS'), runfileFromEnv('DESK_ROWS'),
  ], { encoding: 'utf8', maxBuffer: 1 << 26 });
  process.stdout.write(tool.stdout);
  process.stderr.write(tool.stderr);
  if (tool.status !== 0) {
    console.log(`FAIL the cases: the tool exited ${tool.status}`);
    return null;
  }
  console.log(`     the cases made in ${((Date.now() - started) / 1000).toFixed(0)} s`);
  return folder;
};

let failed = false;
const cases = made();
const corpus = cases === null ? null : await pass('the corpus', join(cases, 'cases.json'), join(cases, 'tables.json'), outputs);
if (corpus === null) {
  failed = true;
} else if (corpus.pass < FLOOR) {
  console.log(`FAIL ${corpus.pass} corpus tests pass on Deephaven, under the floor of ${FLOOR}`);
  failed = true;
} else {
  console.log(`ok   ${corpus.pass} of ${corpus.tests} corpus tests answer on Deephaven as the oracle does (the floor ${FLOOR}); `
    + `${corpus.fail} do not, ${corpus.without} have no plan on it`);
}
const deskOut = join(outputs, 'desk');
const desk = cases === null ? null : await pass('the desk', join(cases, 'desk-cases.json'), join(cases, 'desk-tables.json'), deskOut);
if (desk === null) {
  failed = true;
} else if (desk.pass !== desk.tests) {
  console.log(`FAIL ${desk.tests - desk.pass} of the desk's ${desk.tests} screens answer otherwise on Deephaven than on DuckDB:`);
  for (const line of readFileSync(join(deskOut, 'deephaven-fail.txt'), 'utf8').split('\n').filter(Boolean)) console.log(`     ${line.slice(0, 400)}`);
  failed = true;
} else {
  console.log(`ok   every one of the desk's ${desk.tests} screens answers on Deephaven what DuckDB answers to the same call${desk.known ? ` (${desk.known} an EMA's last digits apart: plan D16)` : ''}`);
}
process.exit(failed ? 1 : 0);
