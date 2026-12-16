// RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): for each function whose name contains <target>: its
// self samples attributed to its callers, a few levels up.
//   node callers.mjs <file.cpuprofile> <target> [depth]
import { readFileSync } from 'node:fs';

const [file, target, depthArg] = process.argv.slice(2);
const depth = Number(depthArg ?? 1);
const p = JSON.parse(readFileSync(file, 'utf8'));
const byId = new Map(p.nodes.map((n) => [n.id, n]));
const parent = new Map();
for (const n of p.nodes) for (const c of n.children ?? []) parent.set(c, n.id);
const selfCount = new Map();
for (const s of p.samples) selfCount.set(s, (selfCount.get(s) ?? 0) + 1);
const dt = (p.endTime - p.startTime) / 1000 / p.samples.length;
const name = (id) => byId.get(id).callFrame.functionName || '(anon)';
const out = new Map();
let all = 0;
for (const [id, c] of selfCount) {
  if (!name(id).includes(target)) continue;
  all += c;
  const chain = [];
  let cur = parent.get(id);
  while (cur !== undefined && chain.length < depth) {
    const n = name(cur);
    if (!n.endsWith('@caller')) chain.push(n);
    cur = parent.get(cur);
  }
  const k = chain.join(' <- ');
  out.set(k, (out.get(k) ?? 0) + c);
}
console.log(`${target}: ${(all * dt).toFixed(0)} ms self`);
for (const [k, c] of [...out].sort((a, b) => b[1] - a[1]).slice(0, 25)) {
  console.log(`${(c * dt).toFixed(0).padStart(6)} ms  ${k}`);
}
