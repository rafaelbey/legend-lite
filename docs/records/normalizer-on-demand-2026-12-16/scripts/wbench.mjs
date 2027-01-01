// RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16): runs WasmBench's exports (its scratch module).
//   node --experimental-wasm-exnref wbench.mjs <module dir> <pmcd.json> <phases|kinds> <reps> [lite]
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
const [dir, pmcdPath, what, reps, edition] = process.argv.slice(2);
const { load } = await import(join(dir, 'wasm-gc-module-runtime.js'));
const teavm = await load(join(dir, 'classes.wasm'), {
  stackDeobfuscator: { enabled: false },
  installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; },
});
const pmcd = readFileSync(pmcdPath, 'utf8');
console.log(what === 'phases' ? teavm.exports.phases(pmcd, Number(reps)) : teavm.exports.kinds(pmcd, Number(reps), edition ?? 'engine'));
