// RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): every route asked once of two engine modules in Chromium, the answers compared whole.
//   node answers.mjs <dirA> <dirB> <pmcd> <pure> <rel>
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { join, resolve, extname } from 'node:path';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const [dirA, dirB, pmcdPath, purePath, relPath] = process.argv.slice(2);
const roots = { A: resolve(dirA), B: resolve(dirB) };
const files = { 'pmcd.json': resolve(pmcdPath), 'model.pure': resolve(purePath), 'rel.json': resolve(relPath) };
const types = { '.js': 'text/javascript', '.wasm': 'application/wasm' };
const page = `<!doctype html><meta charset="utf-8"><script type="module">
async function module(dir) {
  const { load } = await import('/' + dir + '/wasm-gc-module-runtime.js');
  const teavm = await load('/' + dir + '/classes.wasm', { stackDeobfuscator: { enabled: false },
    installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; } });
  return (path, query, body) => { try { return teavm.exports.pureV1OrError(path, query, body); } catch (e) { return 'THROWN ' + e + ' ' + e.stack; } };
}
window.ready = (async () => {
  const A = await module('A'); const B = await module('B');
  const pmcd = await (await fetch('/files/pmcd.json')).text();
  const text = await (await fetch('/files/model.pure')).text();
  const rel = await (await fetch('/files/rel.json')).text();
  const qs = [
    ['/api/pure/v1/compilation/compile', '', pmcd],
    ['/api/pure/v1/compilation/compile', '', JSON.stringify({ _type: 'text', code: text })],
    ['/api/pure/v1/grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd],
    ['/api/pure/v1/compilation/lambdaReturnType', '', '{"model":' + pmcd + ',"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}'],
    ['/api/pure/v1/compilation/lambdaRelationType', '', '{"model":' + pmcd + ',"lambda":' + rel + '}'],
    ['/api/lite/v1/model/check', '', JSON.stringify({ model: text })],
    ['/api/pure/v1/compilation/compile', '', pmcd.slice(0, pmcd.length / 2)],
    ['/api/pure/v1/compilation/compile', '', pmcd.replace('"_type":"relational"', '"_type":"relationalX"')],
    ['/api/pure/v1/compilation/lambdaReturnType', '', '{"model":' + pmcd + ',"lambda":{"_type":"lambda","body":[{"_type":"func","function":"nope","parameters":[]}],"parameters":[]}}'],
  ];
  return qs.map(([p, q, b]) => { const a = A(p, q, b); const bb = B(p, q, b); return { p, same: a === bb, a: a.slice(0, 160), b: bb.slice(0, 1500), len: a.length }; });
})();
</script>`;
const server = createServer(async (req, res) => {
  const parts = new URL(req.url, 'http://x').pathname.split('/').filter(Boolean);
  let path = null, body = null;
  if (parts.length === 0) body = page; else if (parts[0] === 'files') path = files[parts[1]]; else if (roots[parts[0]]) path = join(roots[parts[0]], parts.slice(1).join('/'));
  if (body === null) { if (!path) { res.writeHead(404); res.end(); return; } body = await readFile(path); }
  res.writeHead(200, { 'content-type': types[extname(path ?? '')] ?? 'text/html' }); res.end(body);
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const browser = await chromium.launch({ args: ['--js-flags=--max-old-space-size=8192'] });
const tab = await browser.newPage();
tab.on('pageerror', (e) => console.error('page error:', e.message));
await tab.goto(`http://127.0.0.1:${server.address().port}/`);
await tab.waitForFunction(() => window.ready !== undefined, null, { timeout: 120000 });
const out = await tab.evaluate(() => window.ready);
let differ = 0;
for (const r of out) { if (!r.same) differ++; console.log(r.same ? 'same ' : 'DIFFER', r.p, r.len, r.same ? JSON.stringify(r.a.slice(0, 90)) : '\n   A ' + JSON.stringify(r.a) + '\n   B ' + JSON.stringify(r.b)); }
console.log(differ ? `${differ} answers differ` : 'all answers the same');
await browser.close(); server.close();
