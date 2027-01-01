// RECORD (docs/records/mapping-compile-2026-12-25): the browser half of bench.sh and bench-json.sh.
// chrome-one.mjs <module dir> <model.pure> <lite|engine> <warm> <runs>: one build in a browser and tab of its own.
// Timed: the call into the compiler alone, the request's text made before the clock starts, as on the JVM.
import { createServer } from 'node:http'; import { readFile } from 'node:fs/promises'; import { join, resolve, extname } from 'node:path'; import { createRequire } from 'node:module';
const { chromium } = createRequire(import.meta.url)('playwright'); const [dir, modelPath, door, warm, runs] = process.argv.slice(2);
const page = `<!doctype html><meta charset="utf-8"><script type="module">
window.ready = (async () => {
  const opts = { stackDeobfuscator: { enabled: false }, installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; } };
  const at = performance.now(); const x = (await (await import('/a/wasm-gc-module-runtime.js')).load('/a/classes.wasm', opts)).exports; const loaded = performance.now() - at;
  const model = await (await fetch('/model.pure')).text(); const door = ${JSON.stringify(door)}, engine = door !== 'lite'; const head = '"_type":"sectionIndex","name":"SectionIndex'; const cut = model.indexOf(head) + head.length; const times = []; let answer = '';
  for (let r = 0; r < ${Number(warm) + Number(runs)}; r++) {
    const text = door === 'json' ? '' : model + '\\n// run ' + r + '\\n'; const body = door === 'json' ? model.slice(0, cut) + r + model.slice(cut) : engine ? JSON.stringify({ _type: 'text', code: text }) : JSON.stringify({ model: text });
    const t = performance.now(); answer = engine ? x.pureV1OrError('/api/pure/v1/compilation/compile', '', body) : x.modelCheckOrError(body); times.push(performance.now() - t);
    await new Promise((go) => setTimeout(go, 0));
  }
  const s = times.slice(${Number(warm)}).sort((a, b) => a - b);
  return 'median ' + s[s.length >> 1].toFixed(1) + ' fastest ' + s[0].toFixed(1) + ' first ' + times[0].toFixed(0) + ' load ' + loaded.toFixed(0) + ' answer ' + answer.length + ' ' + answer.slice(0, 90).replace(/\\n/g, ' ');
})();
</script>`;
const server = createServer(async (req, res) => { const path = new URL(req.url, 'http://x').pathname; let body; if (path === '/') body = page; else if (path === '/model.pure') body = await readFile(resolve(modelPath)); else if (path.startsWith('/a/')) body = await readFile(join(resolve(dir), path.slice(3))); else { res.writeHead(404); res.end(); return; } res.writeHead(200, { 'content-type': { '.js': 'text/javascript', '.wasm': 'application/wasm' }[extname(path)] ?? 'text/html' }); res.end(body); });
await new Promise((r) => server.listen(0, '127.0.0.1', r)); const browser = await chromium.launch({ args: ['--js-flags=--max-old-space-size=8192'] }); const tab = await browser.newPage(); tab.on('pageerror', (e) => console.log('pageerror', String(e).slice(0, 300)));
await tab.goto('http://127.0.0.1:' + server.address().port + '/'); console.log(await tab.evaluate(() => window.ready)); await browser.close(); server.close();
