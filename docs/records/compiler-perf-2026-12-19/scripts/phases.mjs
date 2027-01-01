// RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): a .cpuprofile's samples by the pipeline's phase -- each sample to the
// innermost frame that names a phase (deepest first), the collector and the idle time apart -- with each phase's top
// functions by self time.
//   node phases.mjs <file.cpuprofile> [top per phase]
import { readFileSync } from 'node:fs';

const [file, topArg] = process.argv.slice(2);
const top = Number(topArg ?? 6);
const p = JSON.parse(readFileSync(file, 'utf8'));
const byId = new Map(p.nodes.map((n) => [n.id, n]));
const parent = new Map();
for (const n of p.nodes) for (const c of n.children ?? []) parent.set(c, n.id);
// [phase, regex] -- a sample goes to the innermost frame matching any; order only breaks ties on one frame
const PHASES = [
  ['boundary: JS string in', /WasmGCJSRuntime::jsToString|::stringFromJs|wasm-to-js/],
  ['boundary: string out', /WasmGCJSRuntime::stringToJs|::stringToJs/],
  ['read JSON -> records', /protocol\.ModelReader::read$|EngineRequest::of$|ModelInput::of$/],
  ['text parse (door)', /door\.ModelFromText|parser\.PmcdParser|Parse::engineRecords|Parse::documentJson|lexer\.Lexer/],
  ['records -> model (door)', /door\.Parse::model$|ModelFromProtocol::of$/],
  ['name resolution', /NameResolver::resolveAlongside$|NameResolver::resolve$/],
  ['index (ModelBuilder.from)', /ModelBuilder::from$/],
  ['normalize (E)', /MappingNormalizer::normalize$|ModelNormalizer::|Compiler::normalizeLayer$|Compiler::normalizeWithSystem$/],
  ['F: PureModelContext.from', /PureModelContext::from$/],
  ['A-F other', /Compiler::buildModel$|Compiler::compileModel/],
  ['body checks', /SpecCompiler::checkEveryBody$/],
  ['jsonToGrammar print', /ModelComposer::model$/],
  ['lambda typed', /EngineComparisons::query$/],
  ['answer written', /Json::toCompact$|UpstreamRelationType::of$/],
];
const counts = new Map();
const selfBy = new Map();
let total = 0;
for (const s of p.samples) {
  total++;
  const leafName = byId.get(s).callFrame.functionName || '(anonymous)';
  let phase = null;
  if (leafName === '(garbage collector)') phase = 'garbage collector';
  else if (leafName === '(idle)' || leafName === '(program)') phase = leafName;
  else {
    for (let cur = s; cur !== undefined && phase === null; cur = parent.get(cur)) {
      const name = byId.get(cur).callFrame.functionName || '';
      for (const [ph, re] of PHASES) {
        if (re.test(name)) { phase = ph; break; }
      }
    }
  }
  phase ??= 'other';
  counts.set(phase, (counts.get(phase) ?? 0) + 1);
  if (!selfBy.has(phase)) selfBy.set(phase, new Map());
  const m = selfBy.get(phase);
  m.set(leafName, (m.get(leafName) ?? 0) + 1);
}
const msPer = (p.endTime - p.startTime) / 1000 / total;
const busy = total - (counts.get('(idle)') ?? 0);
console.log(`samples ${total}, ${(total * msPer).toFixed(0)} ms (shares below are of the busy samples, ${busy})`);
for (const [ph, n] of [...counts].sort((a, b) => b[1] - a[1])) {
  if (ph === '(idle)') continue;
  console.log(`${(100 * n / busy).toFixed(1).padStart(5)}%  ${ph}`);
  const m = selfBy.get(ph);
  for (const [fn, c] of [...m].sort((a, b) => b[1] - a[1]).slice(0, top)) {
    console.log(`         ${(100 * c / busy).toFixed(1).padStart(5)}%  ${fn}`);
  }
}
