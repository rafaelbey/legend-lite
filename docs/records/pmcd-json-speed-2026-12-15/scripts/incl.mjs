// RECORD (2026-12-16, docs/records/pmcd-json-speed-2026-12-15, round 2): two .cpuprofiles (profile.mjs's), before
// and after, compared function by function: each named function's inclusive milliseconds in both (a frame counted once
// a sample however often it recurs; a name matched by its end, the largest of its matches taken), and each profile's
// total.
//   node incl.mjs <before.cpuprofile> <after.cpuprofile> <name suffix>...
import { readFileSync } from 'node:fs';

const [before, after, ...names] = process.argv.slice(2);

function inclusive(file) {
  const p = JSON.parse(readFileSync(file, 'utf8'));
  const byId = new Map(p.nodes.map((n) => [n.id, n]));
  const parent = new Map();
  for (const n of p.nodes) for (const c of n.children ?? []) parent.set(c, n.id);
  const msPerSample = (p.endTime - p.startTime) / 1000 / p.samples.length;
  const out = new Map();
  for (const s of p.samples) {
    const seen = new Set();
    for (let cur = s; cur !== undefined; cur = parent.get(cur)) {
      const name = byId.get(cur).callFrame.functionName || '(anonymous)';
      if (!seen.has(name)) {
        seen.add(name);
        out.set(name, (out.get(name) ?? 0) + msPerSample);
      }
    }
  }
  return { out, total: p.samples.length * msPerSample };
}

const A = inclusive(before);
const B = inclusive(after);
const largest = (m, suffix) => [...m.keys()].filter((k) => k.endsWith(suffix)).reduce((s, k) => Math.max(s, m.get(k)), 0);
console.log(`total ${A.total.toFixed(0)} -> ${B.total.toFixed(0)} ms`);
for (const n of names) {
  console.log(`${largest(A.out, n).toFixed(0).padStart(6)} -> ${largest(B.out, n).toFixed(0).padStart(6)} ms  ${n}`);
}
