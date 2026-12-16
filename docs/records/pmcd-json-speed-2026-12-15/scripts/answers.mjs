// RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): asks two engine modules (//wasm:engine_planner, built
// before and after the change) the same pure/v1 questions and compares every answer whole, byte for byte: the routes
// the speed record times, and the PMCD broken in the ways a reader refuses (a field no rule takes, a field of the
// wrong kind, a truncated document, an unknown class), each answer's text included.
//   node --experimental-wasm-exnref answers.mjs <old module dir> <new module dir> <model.pure>
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { createHash } from 'node:crypto';

const [oldDir, newDir, modelPath] = process.argv.slice(2);

async function module(dir) {
  const { load } = await import(join(dir, 'wasm-gc-module-runtime.js'));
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

const before = await module(oldDir);
const after = await module(newDir);

const text = readFileSync(modelPath, 'utf8');
const textModel = JSON.stringify({ _type: 'text', code: text });
const pmcd = before('grammar/grammarToJson/model', 'returnSourceInformation=false', text);
if (!pmcd.startsWith('OK\n200\n')) throw new Error(`grammarToJson refused: ${pmcd.slice(0, 400)}`);
const pmcdBody = pmcd.slice(pmcd.indexOf('\n', 'OK\n200\n'.length) + 1);

function once(s, from, to, last = false) {
  const at = last ? s.lastIndexOf(from) : s.indexOf(from);
  if (at < 0) throw new Error(`not in the PMCD: ${from}`);
  return s.slice(0, at) + to + s.slice(at + from.length);
}
const lambda = (model) =>
  `{"model":${model},"lambda":{"_type":"lambda","body":[{"_type":"integer","value":1}],"parameters":[]}}`;
const mult = '"multiplicity":{"lowerBound":1,"upperBound":1}';
const multBogus = '"multiplicity":{"lowerBound":1,"upperBound":1,"bogus":1}';

const cases = {
  'grammarToJson/model, no spans': ['grammar/grammarToJson/model', 'returnSourceInformation=false', text],
  'grammarToJson/model, spans': ['grammar/grammarToJson/model', '', text],
  'compile JSON (PMCD)': ['compilation/compile', '', pmcdBody],
  'compile text': ['compilation/compile', '', textModel],
  'jsonToGrammar/model': ['grammar/jsonToGrammar/model', 'renderStyle=STANDARD', pmcdBody],
  'lambdaReturnType JSON': ['compilation/lambdaReturnType', '', lambda(pmcdBody)],
  'a field no rule takes, first': ['compilation/compile', '', once(pmcdBody, mult, multBogus)],
  'a field no rule takes, last': ['compilation/compile', '', once(pmcdBody, mult, multBogus, true)],
  'a string field holding a number': ['compilation/compile', '',
    once(pmcdBody, '"property":"institutionId"', '"property":7')],
  'a boolean field holding a string': ['compilation/compile', '', once(pmcdBody, '"distinct":false', '"distinct":"no"')],
  'an escaped string': ['compilation/compile', '',
    once(pmcdBody, '"table":"CSH_CASH_ACCOUNT_PROFILE"', '"table":"CSH_CASH\\u005fACCOUNT_PROFILE"')],
  'a repeated key': ['compilation/compile', '', once(pmcdBody, mult, '"multiplicity":{"lowerBound":1,"upperBound":1,"upperBound":1}')],
  'a truncated document': ['compilation/compile', '', pmcdBody.slice(0, pmcdBody.length >> 1)],
  'an unknown class': ['compilation/compile', '',
    once(pmcdBody, '"class":"cash_core::CshCashAccountProfile"', '"class":"cash_core::NoSuchClass"')],
  'an unknown class, lambdaReturnType': ['compilation/lambdaReturnType', '',
    lambda(once(pmcdBody, '"class":"cash_core::CshCashAccountProfile"', '"class":"cash_core::NoSuchClass"'))],
};

const sha = (s) => createHash('sha256').update(s).digest('hex').slice(0, 16);
let differ = 0;
for (const [name, [path, query, body]] of Object.entries(cases)) {
  const a = before(path, query, body);
  const b = after(path, query, body);
  const same = a === b;
  if (!same) differ++;
  let where = '';
  if (!same) {
    let i = 0;
    while (i < a.length && a[i] === b[i]) i++;
    where = ` first difference at ${i}: ${JSON.stringify(a.slice(i, i + 80))} vs ${JSON.stringify(b.slice(i, i + 80))}`;
  }
  console.log(`${same ? 'same   ' : 'DIFFER '} ${name.padEnd(36)} ${a.length} chars ${sha(a)}  `
    + `${JSON.stringify(a.slice(0, 110))}${where}`);
}
console.log(differ === 0 ? 'every answer the same' : `${differ} answers differ`);
process.exitCode = differ === 0 ? 0 : 1;
