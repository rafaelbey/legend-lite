// RECORD (2026-12-16, docs/records/pmcd-json-speed-2026-12-15, round 2): runs Probe.java's module, each directory a
// build of it (stock, then fast): 2,000,000 equals of two distinct equal strings of 5, 12 and 40 characters, and of
// a string with itself; 2,000,000 map lookups by a distinct equal key and by the key itself; the median of seven runs
// after a warm-up, in ms (so ns per call is ms / 2).
//   node --experimental-wasm-exnref probe.mjs <module dir>...
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const median = (a) => {
  const s = [...a].sort((p, q) => p - q);
  return s[Math.floor(s.length / 2)];
};
for (const dir of process.argv.slice(2)) {
  const { load } = await import(pathToFileURL(join(dir, 'wasm-gc-module-runtime.js')).href + '?d=' + encodeURIComponent(dir));
  const t = await load(join(dir, 'classes.wasm'), {
    stackDeobfuscator: { enabled: false },
    installImports(o) {
      o.teavmConsole = o.teavmConsole || {};
      o.teavmConsole.putcharStdout = () => {};
      o.teavmConsole.putcharStderr = () => {};
    },
  });
  const x = t.exports;
  console.log(dir.split('/').pop(), 'internCheck', x.internCheck(['_', 't', 'y', 'p', 'e'].join('')).toString(2));
  const rep = (f) => {
    f();
    const r = [];
    for (let i = 0; i < 7; i++) r.push(f());
    return median(r).toFixed(1);
  };
  const N = 2_000_000;
  for (const len of [5, 12, 40]) {
    console.log(`  equals x${N} len ${len}: distinct ${rep(() => x.timeEquals(N, len, 0))} ms, identical ${rep(() => x.timeEquals(N, len, 1))} ms`);
  }
  console.log(`  HashMap.get x${N}: distinct ${rep(() => x.timeMapGet(N, 0, 0))} ms, identical ${rep(() => x.timeMapGet(N, 1, 0))} ms`);
  console.log(`  LinkedHashMap.get x${N}: distinct ${rep(() => x.timeMapGet(N, 0, 1))} ms, identical ${rep(() => x.timeMapGet(N, 1, 1))} ms`);
  console.log(`  intern 17000 distinct: ${rep(() => x.timeIntern(17000))} ms`);
}
