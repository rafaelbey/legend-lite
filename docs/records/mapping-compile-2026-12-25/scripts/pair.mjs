// pair.mjs <dir A> <dir B> <model> <lite|engine|json> <warm> <pairs> [seed, an even one loads B first]: two builds in one page of Chromium, one compile of each a pair in random order, with a random
// amount of garbage made before each so that the collector's turns fall anywhere in a compile. Prints each one's mean and median ms, and B - A: the mean of the pairs' differences,
// its standard error, and the same with the tenth furthest pairs left out. With GC=1 the time the collector stops each build's compiles too.
import { createServer } from 'node:http'; import { readFile } from 'node:fs/promises'; import { join, resolve, extname } from 'node:path'; import { createRequire } from 'node:module';
const { chromium } = createRequire(import.meta.url)('playwright'); const [dirA, dirB, modelPath, door, warm, pairs, seed] = process.argv.slice(2);
const page = `<!doctype html><meta charset="utf-8"><script type="module">
window.ready = (async () => {
  const opts = { stackDeobfuscator: { enabled: false }, installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; } };
  const load = async (d) => (await (await import('/' + d + '/wasm-gc-module-runtime.js')).load('/' + d + '/classes.wasm', opts)).exports; const X = []; for (const w of (${Number(seed ?? 1)} % 2 ? [0, 1] : [1, 0])) X[w] = await load('ab'[w]);
  const model = await (await fetch('/model.pure')).text(); const door = ${JSON.stringify(door)}; const head = '"_type":"sectionIndex","name":"SectionIndex'; const cut = model.indexOf(head) + head.length;
  let s = ${Number(seed ?? 1)} * 2654435761 >>> 0; const rnd = () => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return s / 4294967296; }; let run = 0; window.keep = null;
  const garbage = () => { const g = new Array(64); const n = Math.floor(rnd() * 30000); for (let i = 0; i < n; i++) g[i & 63] = new Array(200).fill(i); window.keep = g[0]; };
  const one = async (w) => { const r = run++; const text = model + '\\n// run ' + r + '\\n'; const body = door === 'json' ? model.slice(0, cut) + r + model.slice(cut) : door === 'engine' ? JSON.stringify({ _type: 'text', code: text }) : JSON.stringify({ model: text });
    garbage(); await new Promise((q) => setTimeout(q, 5)); performance.mark('in' + w); const t = performance.now(); const answer = door === 'lite' ? X[w].modelCheckOrError(body) : X[w].pureV1OrError('/api/pure/v1/compilation/compile', '', body);
    const d = performance.now() - t; performance.mark('out' + w); (window.answers ??= [])[w] = String(answer).slice(0, 14).replace(/\\n/g, ' '); return d; };
  window.pairs = async (n) => { const out = []; for (let i = 0; i < n; i++) { const p = [0, 0]; const first = rnd() < 0.5 ? 0 : 1; p[first] = await one(first); p[1 - first] = await one(1 - first); out.push(p); } return out; };
  const order = ${Number(seed ?? 1)} % 2 ? [0, 1] : [1, 0]; for (const w of order) await one(w); await window.pairs(${Number(warm)}); return 'warm';
})();
</script>`;
const type = { '.js': 'text/javascript', '.wasm': 'application/wasm' }; const server = createServer(async (req, res) => { const path = new URL(req.url, 'http://x').pathname; let body; if (path === '/') body = page; else if (path === '/model.pure') body = await readFile(resolve(modelPath));
  else { try { body = await readFile(join(resolve(path.startsWith('/a/') ? dirA : dirB), path.slice(3))); } catch { res.writeHead(404); res.end(); return; } } res.writeHead(200, { 'content-type': type[extname(path)] ?? 'text/html' }); res.end(body); });
await new Promise((r) => server.listen(0, '127.0.0.1', r)); const browser = await chromium.launch({ args: ['--js-flags=--max-old-space-size=8192'] }); const tab = await browser.newPage(); await tab.goto('http://127.0.0.1:' + server.address().port + '/'); await tab.evaluate(() => window.ready);
if (process.env.GC) await browser.startTracing(tab, { categories: ['v8', 'devtools.timeline', 'disabled-by-default-v8.gc', 'blink.user_timing'] });
const out = await tab.evaluate((n) => window.pairs(n), Number(pairs)); const answers = await tab.evaluate(() => window.answers); let gc = '';
if (process.env.GC) { const ev = JSON.parse((await browser.stopTracing()).toString()).traceEvents; const marks = ev.filter((e) => e.cat?.includes('blink.user_timing')).sort((x, y) => x.ts - y.ts); const win = []; for (let i = 0; i < marks.length; i++) if (/^in[01]$/.test(marks[i].name)) { const w = marks[i].name[2]; const end = marks.slice(i + 1).find((m) => m.name === 'out' + w); if (end) win.push([Number(w), marks[i].ts, end.ts]); }
  const n = [0, 0], young = [0, 0], whole = [0, 0], c = [0, 0]; for (const [w] of win) n[w]++; for (const e of ev) if (e.ph === 'X' && (e.name === 'MinorGC' || e.name === 'MajorGC')) { const at = win.find(([, s, t]) => e.ts >= s && e.ts < t); if (at) { (e.name === 'MinorGC' ? young : whole)[at[0]] += e.dur / 1000; if (e.name === 'MinorGC') c[at[0]]++; } }
  gc = ' | collector A ' + (young[0] / n[0]).toFixed(1) + '+' + (whole[0] / n[0]).toFixed(1) + ' (' + (c[0] / n[0]).toFixed(1) + ') B ' + (young[1] / n[1]).toFixed(1) + '+' + (whole[1] / n[1]).toFixed(1) + ' (' + (c[1] / n[1]).toFixed(1) + ')'; }
const mean = (v) => v.reduce((a, b) => a + b, 0) / v.length; const med = (v) => [...v].sort((a, b) => a - b)[v.length >> 1]; const se = (v) => { const m = mean(v); return Math.sqrt(v.reduce((a, b) => a + (b - m) ** 2, 0) / (v.length - 1) / v.length); };
const a = out.map((p) => p[0]), b = out.map((p) => p[1]), d = out.map((p) => p[1] - p[0]); const cutN = Math.round(d.length / 10); const md = med(d); const t = [...d].sort((x, y) => Math.abs(x - md) - Math.abs(y - md)).slice(0, d.length - cutN);
console.log('A ' + mean(a).toFixed(1) + ' (' + med(a).toFixed(1) + ') B ' + mean(b).toFixed(1) + ' (' + med(b).toFixed(1) + ') | B-A ' + mean(d).toFixed(1) + ' +-' + se(d).toFixed(1) + ', trimmed ' + mean(t).toFixed(1) + ' +-' + se(t).toFixed(1) + ' = ' + (100 * mean(t) / med(a)).toFixed(1) + '%' + gc + ' | ' + answers.join(' / '));
if (process.env.RAW) console.log(JSON.stringify(out)); await browser.close(); server.close();
