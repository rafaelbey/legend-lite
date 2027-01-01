// A DEEPHAVEN TEST'S SERVER (startDeephaven): the pinned Deephaven Community server (tools/deephaven: test input only,
// fetched by Bazel) started through its fixture (//testing EmbeddedDeephaven), for a browser test's driver (phase 2,
// unit 5 of docs/designs/2026-12-18-deephaven-landing-phase-2.md); and THE DEMO'S PAGES (serveDemo: the cube page and
// the page of several grids, demo/deephaven/cube.ts and board.ts) served on the loopback for the tests and benchmarks
// that drive them (test/deephaven/cube.mjs, board.mjs, flat.mjs, walkthrough.mjs, record.mjs; bench/deephaven/) --
// on the Deephaven branch (claude/deephaven-3-browser) the risk demo's pages, here the market demo's (phase 5 of
// docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third unit).

import { spawn } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { runfileFromEnv, runfileNamed } from '../../../tools/js/runfiles.mts';

/** Starts the Deephaven the fixture `fixture` names (with `args` and `env` beside the process's own), running
 *  the application whose runfiles path the variable `app` holds (the fixture's --app argument; none without it; the
 *  user, 2026-12-10: the fixture's settings its arguments): `next()` is the fixture's next JSON line (its address and
 *  key first, then a restart's word); `restart()` restarts the server; `stop()` stops it. */
export function startDeephaven({ quiet = false, fixture = 'DEEPHAVEN_FIXTURE', app, args = [], env: extra = {} } = {}) {
  // `bazel run` gives no TEST_TMPDIR: the server's data goes under the system's temporary directory
  const env = { ...process.env, TEST_TMPDIR: process.env.TEST_TMPDIR ?? tmpdir(), ...extra };
  const all = app === undefined ? args : [`--app=${runfileFromEnv(app)}`, ...args];
  const server = spawn(runfileFromEnv(fixture), all, { stdio: ['pipe', 'pipe', 'pipe'], env });
  server.stderr.on('data', (b) => {
    for (const line of String(b).split('\n')) {
      if (line && !(quiet && / INFO | DEBUG /.test(line))) process.stderr.write(`[deephaven] ${line}\n`);
    }
  });
  let said = '';
  const lines = [];
  server.stdout.on('data', (b) => {
    said += String(b);
    const all = said.split('\n');
    said = all.pop() ?? '';
    for (const l of all) if (l.startsWith('{')) lines.push(JSON.parse(l));
  });
  const next = async (what) => {
    for (let i = 0; i < 1800 && lines.length === 0; i++) {
      if (server.exitCode !== null) throw new Error(`the Deephaven fixture exited (${server.exitCode}) ${what}`);
      await new Promise((r) => setTimeout(r, 100));
    }
    if (lines.length === 0) throw new Error(`the fixture said nothing ${what}`);
    return lines.shift();
  };
  return {
    next,
    /** The fixture's process: the server runs in it or under it (a benchmark reads their CPU). */
    pid: server.pid,
    restart: () => server.stdin.write('restart\n'),
    stop: async () => {
      server.stdin.end();
      await new Promise((r) => setTimeout(r, 2000));
      if (server.exitCode === null) server.kill('SIGKILL');
    },
  };
}

/** Serves the demo's pages on the loopback, at `port` (0: any free one), with `config` (the server's address and key)
 *  as config.json: the cube page at /, the page of several grids at /board.html, DataCube's styles, the planner's
 *  module, and the desk's model -- the one trading model, the desk's own, and its environments, this site's copy, its
 *  Deephaven context at `config`'s server (market/environments.mjs). */
export async function serveDemo(config, port = 0) {
  // read when the pages are served, from the runfiles of the tests that serve them alone
  const { environmentsAt } = await import('./market/environments.mjs');
  const style = (name) => ['text/css', readFileSync(runfileNamed('CUBE_STYLES', name))];
  const files = {
    '/': ['text/html', readFileSync(runfileFromEnv('CUBE_PAGE'))],
    '/cube.js': ['text/javascript', readFileSync(runfileFromEnv('CUBE_BUNDLE'))],
    // the page of several grids and charts (V2, V3)
    '/board.html': ['text/html', readFileSync(runfileFromEnv('BOARD_PAGE'))],
    '/board.js': ['text/javascript', readFileSync(runfileFromEnv('BOARD_BUNDLE'))],
    '/app.css': style('app.css'),
    '/grid.css': style('grid.css'),
    '/theme.css': style('theme.css'),
    '/wasm-gc-module-runtime.js': ['text/javascript', readFileSync(runfileNamed('PLANNER', 'wasm-gc-module-runtime.js'))],
    '/classes.wasm': ['application/wasm', readFileSync(runfileNamed('PLANNER', 'classes.wasm'))],
    // the one trading model (//scripts/corpus:trading_model), the desk's own, and its environments at this server
    '/trading-model.pure': ['text/plain; charset=utf-8', readFileSync(runfileFromEnv('TRADING_MODEL'))],
    '/market.pure': ['text/plain; charset=utf-8', readFileSync(runfileFromEnv('MARKET_PURE'))],
    '/environments.pure': ['text/plain; charset=utf-8',
      environmentsAt(readFileSync(runfileFromEnv('ENVIRONMENTS_PURE'), 'utf8'), new URL(config.url))],
    '/config.json': ['application/json', JSON.stringify({ url: config.url, psk: config.psk })],
  };
  const site = createServer((req, res) => {
    const f = files[new URL(req.url, 'http://page').pathname]; // portable: an HTTP route, never a file's path
    if (!f) {
      res.writeHead(404);
      res.end();
      return;
    }
    res.writeHead(200, { 'content-type': f[0] });
    res.end(f[1]);
  });
  const at = await new Promise((done) => site.listen(port, '127.0.0.1', () => done(site.address().port)));
  return { url: `http://127.0.0.1:${at}`, close: () => site.close() };
}
