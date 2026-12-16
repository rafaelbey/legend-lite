// The serving path's D15 probe, the browser's reader (2026-12-13; HOMEWORK.md 24): engine-client's apache-arrow
// (17.0.0) on the streams ArrowCut.py leaves in DIR. Run: node ArrowCut.mjs DIR (with apache-arrow@17.0.0 installed).
import { readFileSync } from 'node:fs';
import { tableFromIPC, RecordBatchReader } from 'apache-arrow';
const dir = process.argv[2];
for (const f of ['whole', 'cut1', 'cutmid', 'trailer']) {
  const bytes = readFileSync(`${dir}/${f}.arrows`);
  try { console.log(`${f}: tableFromIPC read ${tableFromIPC(bytes).numRows} rows, no error`); }
  catch (e) { console.log(`${f}: tableFromIPC ${e.name}: ${String(e.message).split('\n')[0].slice(0, 100)}`); }
  try { let n = 0; for (const b of RecordBatchReader.from(bytes)) n += b.numRows; console.log(`${f}: RecordBatchReader read ${n} rows, no error`); }
  catch (e) { console.log(`${f}: RecordBatchReader ${e.name}: ${String(e.message).split('\n')[0].slice(0, 100)}`); }
}
