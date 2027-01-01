// The planner's (WebAssembly) answer to one request of the planner protocol (planner-protocol.ts): the module's export
// of the same name, with no logic of its own. The tab's worker (planner-worker.ts) and the tests' in-process ports both
// answer through it, so they cannot answer differently -- and Python answers the same kinds with the native library's
// functions, each delegating to the same Boundary function as the export here (legend_lite/_planner.py).

import type { RequestBody } from './planner-protocol.ts';
import { OUT_OF_STACK, STACK_OVERFLOW } from '../out-of-stack.ts';
import { planning } from '../plan-guard.ts';

/** The module's exports the protocol's kinds name (planner.TabExports, lite's own entry: the user's K2 ruling, 2026-11-18;
 *  com.legend.edge.wasm.TabExports from 2026-11-17 until then, when legend-engine's routes were among them -- the engine
 *  module's now, legend/engine-module.ts). */
export interface PlannerModule {
  readonly exports: {
    holdModelOrError(model: string): string;
    holdModelOverOrError(model: string, library: string): string;
    releaseModelOrError(handle: number): string;
    // lite API v1's query/plan and query/type over a model held: its handle, the request without its model
    queryPlanHeldOrError(handle: number, request: string): string;
    queryTypeHeldOrError(handle: number, request: string): string;
    tableModelOrError(table: string): string;
    catalogColumnsSqlOrError(schema: string, table: string): string;
    // lite API v1's operations (docs/records/lite-api-v1-2026-11-17.md §2): the request's JSON in, the answer's out
    modelCheckOrError(request: string): string;
    modelElementsOrError(request: string): string;
    queryParseOrError(request: string): string;
    queryPrintOrError(request: string): string;
    queryTypeOrError(request: string): string;
    queryPlanOrError(request: string): string;
    deploymentPlanOrError(request: string): string;
    deploymentRightsOrError(request: string): string;
    ruleQueryOrError(request: string): string;
    modelCreateClassOrError(request: string): string;
    modelCreateAssociationOrError(request: string): string;
    modelCreateDataSpaceOrError(request: string): string;
    tsItemOrError(request: string): string;
    tsStatementOrError(request: string): string;
    fileLoadOrError(request: string): string;
    fileLinesOrError(request: string, file: { next(): string | null }): string;
    remoteMountOrError(request: string): string;
    snapStreamOrError(request: string): string;
    snapCopyOrError(request: string): string;
    outputPlanOrError(request: string): string;
    synthesizeOrError(request: string): string;
    ingestPlansOrError(request: string): string;
    authoredOrError(request: string): string;
    sessionSetupOrError(databaseType: string): string;
    projectDataOrError(model: string, databaseType: string): string;
    hostOperationsOrError(databaseType: string, operations: string): string;
    warmModelOrError(model: string): string;
    deephavenOrError(op: string, args: string): string;
  };
}

/** `bytes` as the module reads a file (planner.PageFile): a piece at a time, each character of it one byte. */
export function pieces(bytes: Uint8Array): { next(): string | null } {
  let at = 0;
  return { next: () => (at >= bytes.length ? null : String.fromCharCode(...bytes.subarray(at, at += 8192))) };
}

/** One request, answered by the module's export of the same name: the export's own tagged answer, every kind folded. A
 *  request deeper than the tab's stack is folded too, as the module folds a StackOverflowError (out-of-stack.ts). */
export function answer(m: PlannerModule, r: RequestBody): string {
  // every in-thread call of the planner comes here: refused inside a run of its flow (run-frame.ts, the witness)
  planning(r.kind);
  try {
    switch (r.kind) {
      case 'hold': return r.library === undefined ? m.exports.holdModelOrError(r.model)
        : m.exports.holdModelOverOrError(r.model, r.library);
      case 'release': return m.exports.releaseModelOrError(r.handle);
      case 'queryPlanHeld': return m.exports.queryPlanHeldOrError(r.handle, r.request);
      case 'queryTypeHeld': return m.exports.queryTypeHeldOrError(r.handle, r.request);
      case 'tableModel': return m.exports.tableModelOrError(r.table);
      case 'catalogColumnsSql': return m.exports.catalogColumnsSqlOrError(r.schema, r.table);
      case 'authored': return m.exports.authoredOrError(r.request);
      case 'sessionSetup': return m.exports.sessionSetupOrError(r.databaseType);
      case 'projectData': return m.exports.projectDataOrError(r.model, r.databaseType);
      case 'hostOperations': return m.exports.hostOperationsOrError(r.databaseType, r.operations);
      case 'fileLines': return m.exports.fileLinesOrError(r.request, pieces(r.bytes));
      case 'warm': return m.exports.warmModelOrError(r.model);
      case 'deephaven': return m.exports.deephavenOrError(r.op, r.args);
      // every other kind is one request, answered by the export of its name: a kind with none does not compile
      default: return m.exports[`${r.kind}OrError`](r.request);
    }
  } catch (e) {
    // planner.Folded.failure's answer, which the module cannot write (out-of-stack.ts)
    if (OUT_OF_STACK.test((e as Error)?.message)) {
      return 'ERR\n' + JSON.stringify({ kind: 'internal', message: STACK_OVERFLOW });
    }
    throw e;
  }
}
