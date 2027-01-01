// RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16): a .cpuprofile's call tree (profile.mjs's) rooted
// at the first frame whose name contains a given text, to a depth, above a share of all samples; direct recursion
// folded; garbage collection's share printed first.
//   node cputree.mjs <file.cpuprofile> <root name text> <depth> <min %>
import { readFileSync } from 'node:fs';
const [file, rootName, depthArg, minArg] = process.argv.slice(2);
const p = JSON.parse(readFileSync(file, 'utf8'));
const byId = new Map(p.nodes.map((n) => [n.id, n]));
const parent = new Map();
for (const n of p.nodes) for (const c of n.children ?? []) parent.set(c, n.id);
const total = p.samples.length;
const msPer = (p.endTime - p.startTime) / 1000 / total;
const root = { name: 'ROOT', n: 0, kids: new Map() };
let gc = 0;
for (const s of p.samples) {
  const names = [];
  for (let cur = s; cur !== undefined; cur = parent.get(cur)) names.push(byId.get(cur).callFrame.functionName || '(anonymous)');
  names.reverse();
  if (names[names.length - 1] === '(garbage collector)') gc++;
  const start = names.findIndex((x) => x.includes(rootName));
  if (start < 0) continue;
  let node = root;
  let prev = null;
  for (let i = start; i < names.length; i++) {
    if (names[i] === prev) continue;
    prev = names[i];
    if (!node.kids.has(names[i])) node.kids.set(names[i], { name: names[i], n: 0, kids: new Map() });
    node = node.kids.get(names[i]);
    node.n++;
  }
}
console.log(`samples ${total}, ${(total * msPer).toFixed(0)} ms; garbage collector ${(100 * gc / total).toFixed(1)}%`);
const print = (node, d) => {
  const pct = 100 * node.n / total;
  if (pct < Number(minArg)) return;
  console.log(`${'  '.repeat(d)}${pct.toFixed(1).padStart(5)}%  ${node.name}`);
  if (d + 1 >= Number(depthArg)) return;
  [...node.kids.values()].sort((a, b) => b.n - a.n).forEach((k) => print(k, d + 1));
};
for (const k of root.kids.values()) print(k, 0);
