// RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): times legend-engine's pure/v1 routes on a
// PureModelContextData in the engine module (//wasm:engine_planner, WebAssembly). The PMCD is the module's own
// grammarToJson/model of the model text (returnSourceInformation=false), written beside it the first time.
//   node --experimental-wasm-exnref routes-bench.mjs <module dir> <model.pure> [reps] [only]
import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { performance } from 'node:perf_hooks';

const [dir, modelPath, repsArg, only] = process.argv.slice(2);
const reps = Number(repsArg ?? 3);
const t0 = performance.now();
const { load } = await import(join(dir, 'wasm-gc-module-runtime.js'));
const teavm = await load(join(dir, 'classes.wasm'), {
  stackDeobfuscator: { enabled: false },
  installImports(o) {
    o.teavmConsole = o.teavmConsole || {};
    o.teavmConsole.putcharStdout = () => {};
    o.teavmConsole.putcharStderr = () => {};
  },
});
console.log(`load ${(performance.now() - t0).toFixed(0)} ms`);
const ask = (path, query, body) => teavm.exports.pureV1OrError(`/api/pure/v1/${path}`, query, body);

function okBody(folded) {
  const prefix = 'OK\n200\n';
  if (!folded.startsWith(prefix)) throw new Error(`not a 200: ${folded.slice(0, 600)}`);
  return folded.slice(folded.indexOf('\n', prefix.length) + 1);
}

const text = readFileSync(modelPath, 'utf8');
const pmcdPath = modelPath.replace(/\.pure$/, '') + '.pmcd.json';
let pmcd;
if (existsSync(pmcdPath)) {
  pmcd = readFileSync(pmcdPath, 'utf8');
} else {
  const t = performance.now();
  pmcd = okBody(ask('grammar/grammarToJson/model', 'returnSourceInformation=false', text));
  console.log(`grammarToJson/model ${(performance.now() - t).toFixed(0)} ms -> ${pmcd.length} chars`);
  writeFileSync(pmcdPath, pmcd);
}
const elements = JSON.parse(pmcd).elements.length;
console.log(`model: ${text.length} chars of text, PMCD ${pmcd.length} chars, ${elements} elements`);

const textModel = JSON.stringify({ _type: 'text', code: text });
const cases = {
  'compile JSON (PMCD)': () => ask('compilation/compile', '', pmcd),
  'compile text': () => ask('compilation/compile', '', textModel),
  'jsonToGrammar/model': () => ask('grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd),
  'lambdaReturnType JSON': () => ask('compilation/lambdaReturnType', '',
    `{"model":${pmcd},"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}`),
};
for (const [name, run] of Object.entries(cases)) {
  if (only && !name.includes(only)) continue;
  const times = [];
  let answer;
  for (let i = 0; i < reps; i++) {
    const t = performance.now();
    answer = run();
    times.push(performance.now() - t);
  }
  const shown = times.map((x) => x.toFixed(0)).join(', ');
  console.log(`${name.padEnd(24)} ${shown} ms   answer: ${JSON.stringify(answer.slice(0, 120))}`);
}
