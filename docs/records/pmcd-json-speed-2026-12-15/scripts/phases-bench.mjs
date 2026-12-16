// RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): Bench.phases in a module built from Bench.java.
// node --experimental-wasm-exnref phases-bench.mjs <module dir> <pmcd.json> <reps> <which>
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
const [dir, file, reps, which] = process.argv.slice(2);
const { load } = await import(join(dir, 'wasm-gc-module-runtime.js'));
const teavm = await load(join(dir, 'classes.wasm'), {
  stackDeobfuscator: { enabled: false },
  installImports(o) { o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; },
});
const pmcd = readFileSync(file, 'utf8');
// a warm-up round, then the measured one
teavm.exports.phases(pmcd, 2, which);
process.stdout.write(teavm.exports.phases(pmcd, Number(reps), which));
