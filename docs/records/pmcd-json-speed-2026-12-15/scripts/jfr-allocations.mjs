// RECORD (2026-12-16, docs/records/pmcd-json-speed-2026-12-15, round 2): where the work allocates, on the JVM (the
// module's heap profiler gives every allocation to the module's entry). JDK Flight Recorder's ObjectAllocationSample
// events, printed as JSON, summed by weight under the first lite frame that is not a lambda (or, frames 0, by the
// class allocated). The recording: BenchJvm.java's phases under a settings file whose ObjectAllocationSample throttle
// is raised to 1000000000/s (jfr configure), then the events printed with their stacks:
//   java -XX:StartFlightRecording=settings=alloc.jfc,filename=run.jfr -cp <bench jar> pmcdbench.BenchJvm <pmcd.json> 6 both,model
//   jfr print --json --events jdk.ObjectAllocationSample --stack-depth 64 run.jfr > alloc.json
//   node jfr-allocations.mjs <alloc.json> [top] [frames] [site filter]
import { readFileSync } from 'node:fs';

const [file, topArg, framesArg, filter] = process.argv.slice(2);
const top = Number(topArg ?? 40);
const frames = Number(framesArg ?? 1);
const recording = JSON.parse(readFileSync(file, 'utf8'));
const lite = (f) => f.method.type.name.replace(/\//g, '.').startsWith('com.legend')
    && !f.method.type.name.includes('$$Lambda') && !f.method.name.startsWith('lambda$');
const by = new Map();
let all = 0;
for (const e of recording.recording.events) {
  const weight = e.values.weight;
  all += weight;
  const site = (e.values.stackTrace?.frames ?? []).filter(lite).slice(0, frames)
      .map((f) => `${f.method.type.name.replace(/\//g, '.').replace(/^com\.legend\./, '')}.${f.method.name}:${f.lineNumber}`)
      .join(' <- ') || '(none)';
  if (filter && !site.includes(filter)) continue;
  const key = frames === 0 ? e.values.objectClass.name : site;
  by.set(key, (by.get(key) ?? 0) + weight);
}
const mb = (b) => (b / 1048576).toFixed(0).padStart(6) + ' MB';
console.log('all', mb(all));
for (const [k, v] of [...by].sort((a, b) => b[1] - a[1]).slice(0, top)) {
  console.log(mb(v), (100 * v / all).toFixed(1).padStart(5) + '%', k);
}
