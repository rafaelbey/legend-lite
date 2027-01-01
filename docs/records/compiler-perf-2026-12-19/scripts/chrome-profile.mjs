// RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): one engine module (//wasm:engine_planner) in a Chromium tab, one pure/v1
// route asked N times under the DevTools CPU profiler (CDP Profiler.start around the requests), two unprofiled warm-ups
// first; writes the .cpuprofile and prints each run's time. Served from 127.0.0.1 as chrome-paired.mjs serves its two.
//   node chrome-profile.mjs <module dir> <pmcd.json> <model.pure> <rel-lambda.json> <route> <runs> <out.cpuprofile> [intervalUs]
// routes: compile, text, j2g, ltype, rtype
import { createServer } from 'node:http';
import { readFile, writeFile } from 'node:fs/promises';
import { join, resolve, extname } from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const [dir, pmcdPath, purePath, relPath, route, runsArg, out, intervalArg] = process.argv.slice(2);
const root = resolve(dir);
const files = { 'pmcd.json': resolve(pmcdPath), 'model.pure': resolve(purePath), 'rel.json': resolve(relPath) };
const types = { '.js': 'text/javascript', '.wasm': 'application/wasm', '.json': 'application/json', '.pure': 'text/plain' };

const page = `<!doctype html><meta charset="utf-8"><title>profile</title><script type="module">
window.ready = (async () => {
  const { load } = await import('/m/wasm-gc-module-runtime.js');
  const teavm = await load('/m/classes.wasm', {
    stackDeobfuscator: { enabled: false },
    installImports(o) {
      o.teavmConsole = o.teavmConsole || {};
      o.teavmConsole.putcharStdout = () => {};
      o.teavmConsole.putcharStderr = () => {};
    },
  });
  const ask = (path, query, body) => teavm.exports.pureV1OrError('/api/pure/v1/' + path, query, body);
  const pmcd = await (await fetch('/files/pmcd.json')).text();
  const text = await (await fetch('/files/model.pure')).text();
  const rel = await (await fetch('/files/rel.json')).text();
  const textBody = JSON.stringify({ _type: 'text', code: text });
  const lambda = '{"model":' + pmcd + ',"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}';
  const relBody = '{"model":' + pmcd + ',"lambda":' + rel + '}';
  const checkBody = JSON.stringify({ model: text });
  const routes = {
    compile: () => ask('compilation/compile', '', pmcd),
    text: () => ask('compilation/compile', '', textBody),
    j2g: () => ask('grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd),
    ltype: () => ask('compilation/lambdaReturnType', '', lambda),
    rtype: () => ask('compilation/lambdaRelationType', '', relBody),
    check: () => teavm.exports.pureV1OrError('/api/lite/v1/model/check', '', checkBody),
  };
  window.run = (name, n) => {
    const ms = [];
    let answer = '';
    for (let i = 0; i < n; i++) {
      const t = performance.now();
      answer = routes[name]();
      ms.push(performance.now() - t);
    }
    return { ms, answer: answer.slice(0, 120) };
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
    if (parts.length === 0) {
      body = page;
      path = 'index.html';
    } else if (parts[0] === 'files') {
      path = files[parts[1]];
    } else if (parts[0] === 'm') {
      path = join(root, parts.slice(1).join('/'));
    }
    if (body === null) {
      if (!path) { res.writeHead(404); res.end(); return; }
      body = await readFile(path);
    }
    res.writeHead(200, { 'content-type': types[extname(path)] ?? 'text/html', 'cache-control': 'no-store' });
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
const warm = await tab.evaluate(([r]) => window.run(r, 2), [route]);
console.log('warm-ups', warm.ms.map(Math.round).join(' '), 'ms', JSON.stringify(warm.answer));
const cdp = await tab.context().newCDPSession(tab);
await cdp.send('Profiler.enable');
await cdp.send('Profiler.setSamplingInterval', { interval: Number(intervalArg ?? 200) });
await cdp.send('Profiler.start');
const runs = await tab.evaluate(([r, n]) => window.run(r, n), [route, Number(runsArg)]);
const { profile } = await cdp.send('Profiler.stop');
await writeFile(out, JSON.stringify(profile));
console.log(route, 'runs', runs.ms.map(Math.round).join(' '), 'ms');
await browser.close();
server.close();
