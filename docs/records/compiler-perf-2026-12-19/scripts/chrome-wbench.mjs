// RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): the WasmBench scratch module's exports in a Chromium tab: scan or phases over the PMCD.
//   node chrome-wbench.mjs <module dir> <pmcd.json> <scan|phases> <reps>
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { join, resolve, extname } from 'node:path';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const [dir, pmcdPath, what, reps] = process.argv.slice(2);
const root = resolve(dir);
const page = `<!doctype html><meta charset="utf-8"><script type="module">
window.ready = (async () => {
  const { load } = await import('/m/wasm-gc-module-runtime.js');
  const teavm = await load('/m/classes.wasm', { stackDeobfuscator: { enabled: false },
    installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; } });
  const pmcd = await (await fetch('/pmcd.json')).text();
  return teavm.exports[${JSON.stringify(what)}](pmcd, ${Number(reps)});
})();
</script>`;
const server = createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  let body;
  if (path === '/') body = page;
  else if (path === '/pmcd.json') body = await readFile(resolve(pmcdPath));
  else if (path.startsWith('/m/')) body = await readFile(join(root, path.slice(3)));
  else { res.writeHead(404); res.end(); return; }
  res.writeHead(200, { 'content-type': { '.js': 'text/javascript', '.wasm': 'application/wasm' }[extname(path)] ?? 'text/html' });
  res.end(body);
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const browser = await chromium.launch({ args: ['--js-flags=--max-old-space-size=8192'] });
const tab = await browser.newPage();
tab.on('pageerror', (e) => console.error('page error:', e.message));
await tab.goto(`http://127.0.0.1:${server.address().port}/`);
await tab.waitForFunction(() => window.ready !== undefined, null, { timeout: 120000 });
console.log(await tab.evaluate(() => window.ready));
await browser.close();
server.close();
