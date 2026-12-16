// RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): aggregates a V8 .cpuprofile: self time and total
// (inclusive) time by function name.
//   node prof.mjs <file.cpuprofile> [top] [filter]
import { readFileSync } from 'node:fs';

const [file, topArg, filter] = process.argv.slice(2);
const top = Number(topArg ?? 40);
const p = JSON.parse(readFileSync(file, 'utf8'));
const byId = new Map(p.nodes.map((n) => [n.id, n]));
const parent = new Map();
for (const n of p.nodes) for (const c of n.children ?? []) parent.set(c, n.id);
// samples -> self counts per node
const selfCount = new Map();
for (const s of p.samples) selfCount.set(s, (selfCount.get(s) ?? 0) + 1);
const total = p.samples.length;
const dt = (p.endTime - p.startTime) / 1000 / total; // ms per sample
const name = (n) => `${n.callFrame.functionName || '(anon)'}`;
const self = new Map();
const incl = new Map();
for (const [id, c] of selfCount) {
  const n = byId.get(id);
  const k = name(n);
  self.set(k, (self.get(k) ?? 0) + c);
  // inclusive: walk up, counting each name once per sample stack
  const seen = new Set();
  let cur = id;
  while (cur !== undefined) {
    const kk = name(byId.get(cur));
    if (!seen.has(kk)) {
      seen.add(kk);
      incl.set(kk, (incl.get(kk) ?? 0) + c);
    }
    cur = parent.get(cur);
  }
}
const fmt = (m) => [...m].filter(([k]) => !filter || k.includes(filter)).sort((a, b) => b[1] - a[1]).slice(0, top)
  .map(([k, c]) => `${(c * dt).toFixed(0).padStart(7)} ms ${(100 * c / total).toFixed(1).padStart(5)}%  ${k}`).join('\n');
console.log(`samples ${total}, ${(total * dt).toFixed(0)} ms\n--- self ---\n${fmt(self)}\n--- inclusive ---\n${fmt(incl)}`);
