// RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): for samples whose stack contains <target>: the first
// frame ABOVE the deepest <target> frame whose name contains one of the <markers> (substrings separated by '|').
//   node chain.mjs <file.cpuprofile> <target> <markers>
import { readFileSync } from 'node:fs';
const [file, target, markerArg] = process.argv.slice(2);
const markers = markerArg.split('|');
const p = JSON.parse(readFileSync(file, 'utf8'));
const byId = new Map(p.nodes.map((n) => [n.id, n]));
const parent = new Map();
for (const n of p.nodes) for (const c of n.children ?? []) parent.set(c, n.id);
const dt = (p.endTime - p.startTime) / 1000 / p.samples.length;
const name = (id) => byId.get(id).callFrame.functionName || '(anon)';
const out = new Map();
let all = 0;
for (const s of p.samples) {
  let cur = s, hit = false;
  const chain = [];
  while (cur !== undefined) {
    const n = name(cur);
    if (!hit && n.includes(target)) hit = true;
    if (hit && markers.some((m) => n.includes(m)) && !n.includes(target)) chain.push(n);
    cur = parent.get(cur);
  }
  if (!hit) continue;
  all++;
  const k = chain.slice(0, 4).join(' <- ');
  out.set(k, (out.get(k) ?? 0) + 1);
}
console.log(`${target}: ${(all * dt).toFixed(0)} ms inclusive`);
for (const [k, c] of [...out].sort((a, b) => b[1] - a[1]).slice(0, 20)) console.log(`${(c * dt).toFixed(0).padStart(6)} ms  ${k}`);
