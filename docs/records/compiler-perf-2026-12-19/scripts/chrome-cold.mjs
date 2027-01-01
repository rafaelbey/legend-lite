// RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): the first requests on a fresh page: per route, a new page loads the engine module and asks the
// route N times; each run's time printed. Repeated R times per route (each a fresh page).
//   node chrome-cold.mjs <module dir> <pmcd.json> <model.pure> <rel-lambda.json> <runs> <repeats> [routes,comma]
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { join, resolve, extname } from 'node:path';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const [dir, pmcdPath, purePath, relPath, runsArg, repArg, only, warmPath, warmArg] = process.argv.slice(2);
const root = resolve(dir);
const files = { 'pmcd.json': resolve(pmcdPath), 'model.pure': resolve(purePath), 'rel.json': resolve(relPath), 'warm.json': resolve(warmPath ?? pmcdPath) };
const warmN = Number(warmArg ?? 0);
const page = (route, runs) => `<!doctype html><meta charset="utf-8"><script type="module">
window.ready = (async () => {
  const pmcd = await (await fetch('/files/pmcd.json')).text();
  const text = await (await fetch('/files/model.pure')).text();
  const rel = await (await fetch('/files/rel.json')).text();
  const t0 = performance.now();
  const { load } = await import('/m/wasm-gc-module-runtime.js');
  const teavm = await load('/m/classes.wasm', { stackDeobfuscator: { enabled: false },
    installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; } });
  const loadMs = performance.now() - t0;
  const ask = (path, query, body) => teavm.exports.pureV1OrError(path, query, body);
  const routes = {
    compile: () => ask('/api/pure/v1/compilation/compile', '', pmcd),
    text: () => ask('/api/pure/v1/compilation/compile', '', JSON.stringify({ _type: 'text', code: text })),
    j2g: () => ask('/api/pure/v1/grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd),
    ltype: () => ask('/api/pure/v1/compilation/lambdaReturnType', '', '{"model":' + pmcd + ',"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}'),
    rtype: () => ask('/api/pure/v1/compilation/lambdaRelationType', '', '{"model":' + pmcd + ',"lambda":' + rel + '}'),
  };
  const warmBody = await (await fetch('/files/warm.json')).text();
  const w0 = performance.now();
  for (let i = 0; i < ${warmN}; i++) {
    ask('/api/pure/v1/compilation/compile', '', warmBody);
    ask('/api/pure/v1/compilation/lambdaReturnType', '', '{"model":' + warmBody + ',"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}');
    ask('/api/pure/v1/grammar/jsonToGrammar/model', 'renderStyle=STANDARD', warmBody);
  }
  const warmMs = performance.now() - w0;
  const ms = [];
  for (let i = 0; i < ${runs}; i++) { const t = performance.now(); const a = routes['${route}'](); ms.push(performance.now() - t); if (!a.startsWith('OK')) throw new Error(a.slice(0, 200)); }
  return { loadMs, warmMs, ms };
})();
</script>`;
let current = '';
const server = createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  const parts = path.split('/').filter(Boolean);
  let body;
  if (parts.length === 0) body = current;
  else if (parts[0] === 'files') body = await readFile(files[parts[1]]);
  else if (parts[0] === 'm') body = await readFile(join(root, parts.slice(1).join('/')));
  else { res.writeHead(404); res.end(); return; }
  res.writeHead(200, { 'content-type': { '.js': 'text/javascript', '.wasm': 'application/wasm' }[extname(path)] ?? 'text/html', 'cache-control': 'no-store' });
  res.end(body);
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const browser = await chromium.launch({ args: ['--js-flags=--max-old-space-size=8192'] });
const routes = (only ?? 'compile,text,j2g,ltype,rtype').split(',');
for (let rep = 0; rep < Number(repArg); rep++) {
  for (const route of routes) {
    current = page(route, Number(runsArg));
    const ctx = await browser.newContext();
    const tab = await ctx.newPage();
    tab.on('pageerror', (e) => console.error('page error:', e.message));
    await tab.goto(`http://127.0.0.1:${server.address().port}/`);
    await tab.waitForFunction(() => window.ready !== undefined, null, { timeout: 120000 });
    const { loadMs, warmMs, ms } = await tab.evaluate(() => window.ready);
    console.log(`${route.padEnd(8)} load ${loadMs.toFixed(0).padStart(5)} ms  warm-up ${warmMs.toFixed(0).padStart(5)} ms   runs ${ms.map((x) => x.toFixed(0).padStart(5)).join(' ')}`);
    await ctx.close();
  }
}
await browser.close();
server.close();
