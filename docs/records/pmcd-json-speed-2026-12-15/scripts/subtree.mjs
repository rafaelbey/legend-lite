// RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): self time by function among samples whose stack
// contains <root> (and, optionally, not <exclude>).
//   node subtree.mjs <file.cpuprofile> <root> [top] [exclude]
import { readFileSync } from 'node:fs';
const [file, root, topArg, exclude] = process.argv.slice(2);
const top = Number(topArg ?? 30);
const p = JSON.parse(readFileSync(file, 'utf8'));
const byId = new Map(p.nodes.map((n) => [n.id, n]));
const parent = new Map();
for (const n of p.nodes) for (const c of n.children ?? []) parent.set(c, n.id);
const dt = (p.endTime - p.startTime) / 1000 / p.samples.length;
const name = (id) => byId.get(id).callFrame.functionName || '(anon)';
const self = new Map();
const incl = new Map();
let all = 0;
for (const s of p.samples) {
  let cur = s, hit = false, excl = false;
  const names = [];
  while (cur !== undefined) {
    const n = name(cur);
    names.push(n);
    if (n.includes(root)) hit = true;
    if (exclude && n.includes(exclude)) excl = true;
    cur = parent.get(cur);
  }
  if (!hit || excl) continue;
  all++;
  self.set(names[0], (self.get(names[0]) ?? 0) + 1);
  const seen = new Set();
  // inclusive within the subtree: only frames below the deepest root frame... approximate: frames before the first root occurrence from the top
  for (const n of names) { if (n.includes(root)) break; if (!seen.has(n)) { seen.add(n); incl.set(n, (incl.get(n) ?? 0) + 1); } }
}
const fmt = (m) => [...m].sort((a, b) => b[1] - a[1]).slice(0, top).map(([k, c]) => `${(c * dt).toFixed(0).padStart(7)} ms ${(100 * c / all).toFixed(1).padStart(5)}%  ${k}`).join('\n');
console.log(`${root}: ${(all * dt).toFixed(0)} ms\n--- self ---\n${fmt(self)}\n--- inclusive (below the root) ---\n${fmt(incl)}`);
