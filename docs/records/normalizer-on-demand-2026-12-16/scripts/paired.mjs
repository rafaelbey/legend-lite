// RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16; the PMCD speed record's paired.mjs with the
// lambdaRelationType route added, its lambda's JSON the seventh argument): two engine modules (//wasm:engine_planner)
// in one Node process, each pure/v1 route asked of the two in turn, the order swapped each pair, two warm-ups each,
// then N pairs; prints each module's median and the median of the pairs' ratios (A's time over B's: above 1, B is
// faster). A pair's two runs are seconds apart, so the machine's drift cancels in the ratio. A sixth argument keeps only
// the routes whose name starts with it. The PMCD is the one routes-bench.mjs writes beside the model.
//   node --experimental-wasm-exnref paired.mjs <module dir A> <module dir B> <pmcd.json> <model.pure> <pairs> [route]
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

const [dirA, dirB, pmcdPath, purePath, pairsArg, only, relPath] = process.argv.slice(2);

async function module(dir) {
  // the query keeps the two modules' runtimes apart, each its own instance
  const { load } = await import(join(dir, 'wasm-gc-module-runtime.js') + '?' + dir);
  const teavm = await load(join(dir, 'classes.wasm'), {
    stackDeobfuscator: { enabled: false },
    installImports(o) {
      o.teavmConsole = o.teavmConsole || {};
      o.teavmConsole.putcharStdout = () => {};
      o.teavmConsole.putcharStderr = () => {};
    },
  });
  return (path, query, body) => teavm.exports.pureV1OrError(`/api/pure/v1/${path}`, query, body);
}

const A = await module(dirA);
const B = await module(dirB);
const pmcd = readFileSync(pmcdPath, 'utf8');
const text = readFileSync(purePath, 'utf8');
const lambda = `{"model":${pmcd},"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}`;
const allRoutes = {
  'compile JSON (PMCD)': (ask) => ask('compilation/compile', '', pmcd),
  'compile text': (ask) => ask('compilation/compile', '', JSON.stringify({ _type: 'text', code: text })),
  'jsonToGrammar/model': (ask) => ask('grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcd),
  'lambdaReturnType JSON': (ask) => ask('compilation/lambdaReturnType', '', lambda),
  'lambdaRelationType JSON': (ask) => ask('compilation/lambdaRelationType', '', `{"model":${pmcd},"lambda":${readFileSync(relPath, 'utf8')}}`),
};
const routes = Object.entries(allRoutes).filter(([name]) => !only || name.startsWith(only));
const pairs = Number(pairsArg);
const median = (xs) => {
  const s = [...xs].sort((a, b) => a - b);
  return s.length % 2 ? s[(s.length - 1) / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2;
};

for (const [name, run] of routes) {
  for (let i = 0; i < 2; i++) {
    run(A);
    run(B);
  }
  const a = [];
  const b = [];
  const ratios = [];
  for (let i = 0; i < pairs; i++) {
    const ms = {};
    for (const which of i % 2 === 0 ? ['A', 'B'] : ['B', 'A']) {
      const t = performance.now();
      const answer = run(which === 'A' ? A : B);
      ms[which] = performance.now() - t;
      if (!answer.startsWith('OK\n')) throw new Error(`${which} ${name}: ${answer.slice(0, 200)}`);
    }
    a.push(ms.A);
    b.push(ms.B);
    ratios.push(ms.A / ms.B);
  }
  console.log(`${name.padEnd(24)} A median ${median(a).toFixed(0).padStart(5)}  B median ${median(b).toFixed(0).padStart(5)}`
      + `  median of A/B per pair ${median(ratios).toFixed(3)}  (B faster in ${ratios.filter((r) => r > 1).length}/${pairs})`);
}
