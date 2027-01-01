// RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16; the PMCD speed record's profile.mjs with the
// lambdaRelationType route added, its lambda's JSON the sixth argument): profiles one pure/v1 route on the PMCD in an
// engine module (best built with TeaVM's names kept: tools/teavm/TeaVmCompile.java's setObfuscated(false), never
// committed) under the inspector's CPU profiler, two unprofiled warm-ups first; writes the .cpuprofile that prof.mjs,
// callers.mjs, subtree.mjs, chain.mjs and incl.mjs read. Routes: ltype (lambdaReturnType), compile, j2g
// (jsonToGrammar).
//   node --experimental-wasm-exnref profile.mjs <module dir> <pmcd.json> <ltype|compile|j2g> <runs> <out.cpuprofile>
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { Session } from 'node:inspector/promises';

const [dir, pmcdPath, route, runsArg, out, relPath] = process.argv.slice(2);
const { load } = await import(join(dir, 'wasm-gc-module-runtime.js'));
const teavm = await load(join(dir, 'classes.wasm'), {
  stackDeobfuscator: { enabled: false },
  installImports(o) {
    o.teavmConsole = o.teavmConsole || {};
    o.teavmConsole.putcharStdout = () => {};
    o.teavmConsole.putcharStderr = () => {};
  },
});
const pmcd = readFileSync(pmcdPath, 'utf8');
const ask = (path, query, body) => teavm.exports.pureV1OrError(`/api/pure/v1/${path}`, query, body);
const run = {
  ltype: () => ask('compilation/lambdaReturnType', '',
      `{"model":${pmcd},"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}`),
  compile: () => ask('compilation/compile', '', pmcd),
  j2g: () => ask('grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd),
  rtype: () => ask('compilation/lambdaRelationType', '', `{"model":${pmcd},"lambda":${readFileSync(relPath, 'utf8')}}`),
}[route];
if (!run) throw new Error(`no route ${route}: ltype, compile or j2g`);

for (let i = 0; i < 2; i++) run();
const session = new Session();
session.connect();
await session.post('Profiler.enable');
await session.post('Profiler.setSamplingInterval', { interval: 200 });
await session.post('Profiler.start');
const times = [];
for (let i = 0; i < Number(runsArg); i++) {
  const t = performance.now();
  const answer = run();
  times.push(performance.now() - t);
  if (!answer.startsWith('OK\n200')) console.log('answer', answer.slice(0, 200));
}
const { profile } = await session.post('Profiler.stop');
writeFileSync(out, JSON.stringify(profile));
console.log(route, 'runs', times.map(Math.round).join(' '), 'ms');
