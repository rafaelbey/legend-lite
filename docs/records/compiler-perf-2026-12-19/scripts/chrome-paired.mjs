// RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): the record's chrome-paired.mjs, the two answers compared on every pair and lite's model/check a sixth route;
// 2026-12-20: a seventh, lambdaReturnType of a lambda that calls one of the model's own functions (core_fx::convert).
// From RECORD (2026-12-17, docs/records/normalizer-on-demand-2026-12-16): paired.mjs in Chromium, the browser Studio runs
// lite in. The same two engine modules (//wasm:engine_planner), the same five pure/v1 routes, two warm-ups each, then N
// pairs whose order swaps each pair; both modules load in ONE tab, each its own instance, as paired.mjs loads them in
// one Node process, served from 127.0.0.1 so they stream-compile as a tab's would. Prints each module's median and the
// median of the pairs' ratios (A's time over B's: above 1, B is faster). Playwright's Chromium, launched headless.
//   node chrome-paired.mjs <module dir A> <module dir B> <pmcd.json> <model.pure> <rel-lambda.json> <pairs> [route]
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { join, resolve, extname } from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const [dirA, dirB, pmcdPath, purePath, relPath, pairsArg, only] = process.argv.slice(2);
const roots = { A: resolve(dirA), B: resolve(dirB) };
const files = { 'pmcd.json': resolve(pmcdPath), 'model.pure': resolve(purePath), 'rel.json': resolve(relPath) };
const types = { '.js': 'text/javascript', '.mjs': 'text/javascript', '.wasm': 'application/wasm', '.json': 'application/json',
  '.pure': 'text/plain', '.html': 'text/html' };

const page = `<!doctype html><meta charset="utf-8"><title>paired</title><script type="module">
async function module(dir) {
  const { load } = await import('/' + dir + '/wasm-gc-module-runtime.js');
  const teavm = await load('/' + dir + '/classes.wasm', {
    stackDeobfuscator: { enabled: false },
    installImports(o) {
      o.teavmConsole = o.teavmConsole || {};
      o.teavmConsole.putcharStdout = () => {};
      o.teavmConsole.putcharStderr = () => {};
    },
  });
  const ask = (path, query, body) => teavm.exports.pureV1OrError('/api/pure/v1/' + path, query, body);
  ask.raw = (path, query, body) => teavm.exports.pureV1OrError(path, query, body);
  return ask;
}
window.ready = (async () => {
  const A = await module('A');
  const B = await module('B');
  const pmcd = await (await fetch('/files/pmcd.json')).text();
  const text = await (await fetch('/files/model.pure')).text();
  const rel = await (await fetch('/files/rel.json')).text();
  const call = '{"_type":"lambda","body":[{"_type":"func","function":"core_fx::convert","parameters":[{"_type":"float","value":100.0},{"_type":"float","value":1.25}]}],"parameters":[]}';
  const lambda = '{"model":' + pmcd + ',"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}';
  const routes = {
    'compile JSON (PMCD)': (ask) => ask('compilation/compile', '', pmcd),
    'compile text': (ask) => ask('compilation/compile', '', JSON.stringify({ _type: 'text', code: text })),
    'jsonToGrammar/model': (ask) => ask('grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd),
    'lambdaReturnType JSON': (ask) => ask('compilation/lambdaReturnType', '', lambda),
    'lambdaRelationType JSON': (ask) => ask('compilation/lambdaRelationType', '', '{"model":' + pmcd + ',"lambda":' + rel + '}'),
    'lambdaReturnType, a call': (ask) => ask('compilation/lambdaReturnType', '', '{"model":' + pmcd + ',"lambda":' + call + '}'),
    'model/check (lite)': (ask, raw) => raw('/api/lite/v1/model/check', '', JSON.stringify({ model: text })),
  };
  window.routeNames = Object.keys(routes);
  window.runPairs = (name, pairs) => {
    const run = routes[name];
    for (let i = 0; i < 2; i++) { run(A, A.raw); run(B, B.raw); }
    const out = [];
    for (let i = 0; i < pairs; i++) {
      const ms = {};
      const answers = {};
      for (const which of i % 2 === 0 ? ['A', 'B'] : ['B', 'A']) {
        const t = performance.now();
        const m = which === 'A' ? A : B;
        const answer = run(m, m.raw);
        ms[which] = performance.now() - t;
        if (!answer.startsWith('OK\\n')) throw new Error(which + ' ' + name + ': ' + answer.slice(0, 200));
        answers[which] = answer;
      }
      if (answers.A !== answers.B) throw new Error('the answers differ on ' + name + ': ' + answers.A.slice(0, 200) + ' | ' + answers.B.slice(0, 200));
      out.push(ms);
    }
    return out;
  };
  return true;
})();
</script>`;

const server = createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://x');
    const parts = url.pathname.split('/').filter(Boolean);
    let path = null;
    let body = null;
    if (parts.length === 0 || parts[0] === 'index.html') {
      body = page;
      path = 'index.html';
    } else if (parts[0] === 'files') {
      path = files[parts[1]];
    } else if (roots[parts[0]]) {
      path = join(roots[parts[0]], parts.slice(1).join('/'));
    }
    if (body === null) {
      if (!path) { res.writeHead(404); res.end(); return; }
      body = await readFile(path);
    }
    res.writeHead(200, { 'content-type': types[extname(path)] ?? 'application/octet-stream', 'cache-control': 'no-store' });
    res.end(body);
  } catch (e) {
    res.writeHead(404);
    res.end(String(e));
  }
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const port = server.address().port;

const browser = await chromium.launch({ args: ['--js-flags=--experimental-wasm-exnref --max-old-space-size=8192'] });
const tab = await browser.newPage();
tab.on('pageerror', (e) => console.error('page error:', e.message));
await tab.goto(`http://127.0.0.1:${port}/`);
await tab.waitForFunction(() => window.ready !== undefined, null, { timeout: 120000 });
await tab.evaluate(() => window.ready);
console.log(`Chromium ${browser.version()}`);

const median = (xs) => {
  const s = [...xs].sort((a, b) => a - b);
  return s.length % 2 ? s[(s.length - 1) / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2;
};
const pairs = Number(pairsArg);
const names = (await tab.evaluate(() => window.routeNames)).filter((n) => !only || n.startsWith(only));
for (const name of names) {
  const out = await tab.evaluate(([n, p]) => window.runPairs(n, p), [name, pairs]);
  const a = out.map((m) => m.A);
  const b = out.map((m) => m.B);
  const ratios = out.map((m) => m.A / m.B);
  console.log(`${name.padEnd(24)} A median ${median(a).toFixed(0).padStart(5)}  B median ${median(b).toFixed(0).padStart(5)}`
      + `  median of A/B per pair ${median(ratios).toFixed(3)}  (B faster in ${ratios.filter((r) => r > 1).length}/${pairs})`);
}
await browser.close();
server.close();
