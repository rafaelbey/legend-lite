# The upgrade's walk measured alone (2026-12-16)

Part of [the PMCD speed record](README.md), round 2, fix 2: `ProtocolUpgrade.within`, which has the upgrade's walk go
down only into objects and arrays, a string, number, boolean or null being its own upgrade.

**Why.** The round's two profiles show `ProtocolUpgrade.upgrade`'s inclusive time rising, 146 to 208 ms in four
compiles and 301 to 344 in six `lambdaReturnType`s, almost all of it the function's own time. The re-audit of PR #321
asked for the fix's figures. The two profiled builds (`abf8ae59` and `570c4005`) differ by all ten fixes, so this probe
measures the one.

**What.** A module that only parses the PMCD (the record's, 9.5 million characters) and upgrades it, built twice by
TeaVM's compile tool (`//tools/teavm:compile`, `probe.UpgradeProbe` its entry), as [scripts/Probe.java](scripts/Probe.java)
was:
- **with:** this PR's classes: core's `libprotocol.jar` and json's `libjson.jar`, built at `a92a00ef`;
- **without:** the same, with `main`'s `ProtocolUpgrade.java` (the merge base's, which has no `within`) compiled and put
  first on the class path.

The class library (with the corrected `TString`) and every other class are the same. The PMCD has no node a converter
changes, so every upgrade answers the tree it was given ("changed trees ... 0" below).

**Result.** The walk is not slower alone, and a few percent faster: ten upgrades took 217 ms where they took 227,
each timing in its own process, the median of 20 a build; the pairs' median ratio 1.06, faster in 14 of 20. That is
less than the timings vary (168 to 380 ms). Two modules in one process gave a larger gain in one run and medians the
other way in the next, so the separate processes are the measure. The probe does not reproduce the profiles' rise.

## The runs

Each module in its own process ([one.mjs](#onemjs): three warm-ups, then the median of seven timings of ten upgrades),
the two in turn, which goes first alternating; ms per ten upgrades.

12 rounds (03:27 UTC):

```
1 without 258.3	1 with 229.9
2 with 215.3	2 without 190.1
3 without 226.2	3 with 203.9
4 with 224.9	4 without 231.2
5 without 224.4	5 with 192.0
6 with 186.7	6 without 188.8
7 without 250.5	7 with 226.4
8 with 163.2	8 without 229.4
9 without 232.1	9 with 224.8
10 with 206.2	10 without 219.9
11 without 212.6	11 with 262.5
12 with 289.5	12 without 273.6
without median 227.8 ms, with median 220.1 ms per 10 upgrades; median without/with 1.049; with faster in 9/12
```

20 rounds (03:28 UTC, load average 0.45):

```
1 without 203.3	1 with 255.8
2 with 230.7	2 without 238.4
3 without 244.3	3 with 214.8
4 with 272.7	4 without 379.7
5 without 184.9	5 with 213.7
6 with 214.8	6 without 287.4
7 without 226.2	7 with 249.1
8 with 246.4	8 without 244.7
9 without 218.7	9 with 170.9
10 with 234.7	10 without 221.1
11 without 226.8	11 with 167.7
12 with 210.4	12 without 215.4
13 without 224.5	13 with 214.5
14 with 205.0	14 without 226.6
15 without 277.8	15 with 220.2
16 with 255.0	16 without 225.9
17 without 224.6	17 with 204.2
18 with 207.6	18 without 238.9
19 without 235.4	19 with 225.5
20 with 218.4	20 without 235.9
without median 226.7 ms, with median 216.6 ms per 10 upgrades; range 167.7 to 379.7; median without/with 1.063; with faster in 14/20
```

Both modules in one Node process ([run.mjs](#runmjs): each parses the PMCD, three warm-ups each, then 20 pairs, ten
upgrades a timing, the order swapped each pair). A is the first module loaded:

```
=== A without, B with (03:25 UTC)
changed trees per 10 upgrades: A 0, B 0
upgrade x10: A median 368.8 ms, B median 332.4 ms, median A/B 1.159 (B faster in 17/20)
=== A with, B without (03:26 UTC)
changed trees per 10 upgrades: A 0, B 0
upgrade x10: A median 203.3 ms, B median 184.7 ms, median A/B 0.984 (B faster in 7/20)
```

In the second, "with" was faster in 13 of the 20 pairs, but its median was the higher; and both runs' times are far
from each other's, and from the separate processes'.

## The build

```
javac -d classes -cp teavm-jso-0.15.0.jar:libprotocol.jar:libjson.jar:libbase.jar UpgradeProbe.java   # -> probe.jar
javac -d shadow -cp libprotocol.jar:libjson.jar:libbase.jar ProtocolUpgrade.java   # main's, for "without" -> shadow.jar
compile <out>/wasm probe.UpgradeProbe @cp.txt
#   cp.txt, one jar a line: ["shadow.jar" for "without"], libfixes.jar, probe.jar, libprotocol.jar, libjson.jar,
#   libbase.jar, then TeaVM's jars (teavm-classlib and its dependencies)
```

## UpgradeProbe.java

```java
package probe;

import com.legend.json.Json;
import com.legend.protocol.ProtocolUpgrade;
import org.teavm.jso.JSExport;

/** What ProtocolUpgrade.upgrade alone costs on a parsed PMCD, in the module: built once with the PR's class, once
 *  with main's (no {@code within}) first on the class path. */
public final class UpgradeProbe {
    private UpgradeProbe() {
    }

    private static Json.Node tree;

    @JSExport
    public static int parse(String text) {
        tree = Json.parse(text);
        return tree instanceof Json.Obj o ? o.fields().size() : -1;
    }

    /** {@code times} upgrades of the parsed tree; the count of answers that are new trees (a converted node inside). */
    @JSExport
    public static int upgrade(int times) {
        int changed = 0;
        for (int i = 0; i < times; i++) {
            if (ProtocolUpgrade.upgrade(tree) != tree) changed++;
        }
        return changed;
    }

    public static void main(String[] args) {
    }
}
```

## run.mjs

```js
// The upgrade probe: each module parses the PMCD once, then times upgrade(times) in turn with the other, the order
// swapped each pair, after warm-ups; medians and the median of the pairs' ratios (A over B: above 1, B is faster).
//   node --experimental-wasm-exnref run.mjs <dir A> <dir B> <pmcd.json> <pairs> <times>
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
const [dirA, dirB, pmcd, pairsArg, timesArg] = process.argv.slice(2);
const pairs = +pairsArg, times = +timesArg;
async function mod(dir) {
  const { load } = await import(pathToFileURL(join(dir, 'wasm-gc-module-runtime.js')).href + '?d=' + encodeURIComponent(dir));
  const t = await load(join(dir, 'classes.wasm'), { stackDeobfuscator: { enabled: false }, installImports(o) {
    o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; } });
  return t.exports;
}
const text = readFileSync(pmcd, 'utf8');
const A = await mod(dirA), B = await mod(dirB);
console.log('top-level fields', A.parse(text), B.parse(text));
const time = (x) => { const t0 = performance.now(); const c = x.upgrade(times); const ms = performance.now() - t0; return [ms, c]; };
for (let i = 0; i < 3; i++) { time(A); time(B); }
const a = [], b = [], r = []; let ca, cb;
for (let i = 0; i < pairs; i++) {
  let ta, tb;
  if (i % 2 === 0) { [ta, ca] = time(A); [tb, cb] = time(B); } else { [tb, cb] = time(B); [ta, ca] = time(A); }
  a.push(ta); b.push(tb); r.push(ta / tb);
}
const med = (v) => { const s = [...v].sort((p, q) => p - q); return s[Math.floor(s.length / 2)]; };
console.log(`changed trees per ${times} upgrades: A ${ca}, B ${cb}`);
console.log(`upgrade x${times}: A median ${med(a).toFixed(1)} ms, B median ${med(b).toFixed(1)} ms, median A/B ${med(r).toFixed(3)} (B faster in ${r.filter((x) => x > 1).length}/${pairs})`);
```

## one.mjs

```js
// One build of the upgrade probe in its own process: parse the PMCD, three warm-ups, then the median of seven timings
// of upgrade(times), in ms.
//   node --experimental-wasm-exnref one.mjs <dir> <pmcd.json> <times>
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
const [dir, pmcd, timesArg] = process.argv.slice(2);
const { load } = await import(pathToFileURL(join(dir, 'wasm-gc-module-runtime.js')).href);
const t = await load(join(dir, 'classes.wasm'), { stackDeobfuscator: { enabled: false }, installImports(o) {
  o.teavmConsole = o.teavmConsole || {}; o.teavmConsole.putcharStdout = () => {}; o.teavmConsole.putcharStderr = () => {}; } });
const x = t.exports;
x.parse(readFileSync(pmcd, 'utf8'));
const time = () => { const t0 = performance.now(); x.upgrade(+timesArg); return performance.now() - t0; };
for (let i = 0; i < 3; i++) time();
const r = []; for (let i = 0; i < 7; i++) r.push(time());
r.sort((p, q) => p - q);
console.log(r[3].toFixed(1));
```

The 12 and 20 rounds were driven by a shell loop: for each round, `node --experimental-wasm-exnref one.mjs <dir>
<pmcd.json> 10` for "without" then "with" in odd rounds, "with" then "without" in even ones.
