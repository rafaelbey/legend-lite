// RECORD (2026-12-16, docs/records/pmcd-json-speed-2026-12-15, round 2): what a held model costs, for the proposal to
// hold a PMCD compiled. In the tab's module (//wasm:planner, which holds models by their text: HeldModels): the heap
// before and after holding the model (V8's used heap after six collections; the module's objects live in it), the
// first hold's time (the compile) and a second's (the text's hash, then the lookup), and a query typed against the
// held model. Then the PMCD's own key: its text hashed in the module and by Node's crypto.
//   node --experimental-wasm-exnref --expose-gc hold.mjs <tab module dir> <model.pure> [pmcd.json]
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import v8 from 'node:v8';
const [dir, purePath] = process.argv.slice(2);
const { load } = await import(join(dir, 'wasm-gc-module-runtime.js'));
const t = await load(join(dir, 'classes.wasm'), {
  stackDeobfuscator: { enabled: false },
  installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; },
});
const x = t.exports;
const text = readFileSync(purePath, 'utf8');
const used = () => { for (let i = 0; i < 6; i++) gc(); return v8.getHeapStatistics().used_heap_size; };
const mb = (b) => (b / 1048576).toFixed(1) + ' MB';
const query = JSON.stringify({ query: { _type: 'lambda', body: [{ _type: 'integer', value: 1 }], parameters: [] } });
// warm the module's code paths with a hold and release of the same model, so the measured heap is the model's alone
let w = x.holdModelOrError(text);
if (!w.startsWith('OK\n')) throw new Error(w.slice(0, 300));
x.releaseModelOrError(Number(w.slice(3)));
const base = used();
let t0 = performance.now();
const h = x.holdModelOrError(text);
const first = performance.now() - t0;
if (!h.startsWith('OK\n')) throw new Error(h.slice(0, 300));
const handle = Number(h.slice(3));
const held = used();
console.log(`heap before ${mb(base)}; holding the model ${mb(held)}: the held model ${mb(held - base)}`);
console.log(`the first hold (its compile): ${first.toFixed(0)} ms`);
const again = [];
for (let i = 0; i < 5; i++) { t0 = performance.now(); const a = x.holdModelOrError(text); again.push(performance.now() - t0); x.releaseModelOrError(Number(a.slice(3))); }
console.log(`a second hold of the same text (hashing ${text.length} chars, then the lookup): ${again.map((v) => v.toFixed(0)).join(', ')} ms`);
const q = [];
for (let i = 0; i < 5; i++) { t0 = performance.now(); const a = x.queryTypeHeldOrError(handle, query); q.push(performance.now() - t0); if (i === 0) console.log('query/type answer', JSON.stringify(a.slice(0, 120))); }
console.log(`query/type of {|1} against the held model: ${q.map((v) => v.toFixed(1)).join(', ')} ms`);
x.releaseModelOrError(handle);
console.log(`after the release: ${mb(used())}`);
// the PMCD's own key: its text hashed in the module (Hash.ofUtf8, lite's own SHA-256), timed as a hold of it, which
// hashes first and then refuses it at its first character (it is JSON, not Pure); and by Node's crypto (OpenSSL, as a
// browser's WebCrypto)
const pmcdPath = process.argv[4];
if (pmcdPath) {
  const pmcd = readFileSync(pmcdPath, 'utf8');
  const { createHash } = await import('node:crypto');
  const inModule = [], node = [];
  for (let i = 0; i < 5; i++) {
    t0 = performance.now(); const a = x.holdModelOrError(pmcd); inModule.push(performance.now() - t0);
    if (i === 0) console.log('the PMCD held as text answers', JSON.stringify(a.slice(0, 100)));
    t0 = performance.now(); createHash('sha256').update(pmcd, 'utf8').digest('hex'); node.push(performance.now() - t0);
  }
  console.log(`the PMCD (${pmcd.length} chars): hashed in the module, with the refusal: ${inModule.map((v) => v.toFixed(0)).join(', ')} ms; by Node's crypto: ${node.map((v) => v.toFixed(1)).join(', ')} ms`);
}
