// RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16): the five Studio routes in the engine module
// (//wasm:engine_planner_dir), N runs each after two warm-ups; prints each route's median and fastest run.
//   node --experimental-wasm-exnref routes.mjs <module dir> <model dir> <runs> [only]
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { performance } from 'node:perf_hooks';

const [dir, modelDir, runsArg, only] = process.argv.slice(2);
const { load } = await import(join(dir, 'wasm-gc-module-runtime.js'));
const teavm = await load(join(dir, 'classes.wasm'), {
  stackDeobfuscator: { enabled: false },
  installImports(o) {
    o.teavmConsole = o.teavmConsole || {};
    o.teavmConsole.putcharStdout = () => {};
    o.teavmConsole.putcharStderr = () => {};
  },
});
const ask = (path, query, body) => teavm.exports.pureV1OrError(`/api/pure/v1/${path}`, query, body);
const text = readFileSync(join(modelDir, 'all.pure'), 'utf8');
const pmcd = readFileSync(join(modelDir, 'all.pmcd.json'), 'utf8');
const rel = readFileSync(join(modelDir, 'rel-lambda.json'), 'utf8');
const textModel = JSON.stringify({ _type: 'text', code: text });
const routes = {
  compile: () => ask('compilation/compile', '', pmcd),
  text: () => ask('compilation/compile', '', textModel),
  j2g: () => ask('grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd),
  ltype: () => ask('compilation/lambdaReturnType', '',
    `{"model":${pmcd},"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}`),
  rtype: () => ask('compilation/lambdaRelationType', '', `{"model":${pmcd},"lambda":${rel}}`),
};
const median = (xs) => { const s = [...xs].sort((a, b) => a - b); return s[Math.floor(s.length / 2)]; };
for (const [name, run] of Object.entries(routes)) {
  if (only && !only.split(',').includes(name)) continue;
  let answer;
  for (let i = 0; i < 2; i++) answer = run();
  const ms = [];
  for (let i = 0; i < Number(runsArg); i++) {
    const t = performance.now();
    answer = run();
    ms.push(performance.now() - t);
  }
  console.log(`${name.padEnd(8)} median ${median(ms).toFixed(0).padStart(5)} ms  min ${Math.min(...ms).toFixed(0).padStart(5)}   ${JSON.stringify(answer.slice(0, 90))}`);
}
