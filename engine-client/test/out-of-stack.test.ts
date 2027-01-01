// A REQUEST DEEPER THAN THE TAB'S STACK (out-of-stack.ts; the one-pass reader's follow-ups, 2026-12-16): both modules'
// glue answers the browser's overflow as the server answers a StackOverflowError, byte for byte, where it escaped every
// export, and asks the same module the next request, answered as before the overflow -- a held model's too.

import { describe, it } from 'node:test';
import assert from 'node:assert/strict';

import { ENGINE, answerEngine, loadEngineModule } from '../src/legend/engine-module.ts';
import { answer } from '../src/legend/planner-answer.ts';
import { unfold } from '../src/legend/wasm-grammar.ts';
import { LiteRefusal } from '../src/lite-error.ts';
import { OUT_OF_STACK, STACK_OVERFLOW } from '../src/out-of-stack.ts';
import { runfileDirUrl } from '../../tools/js/runfiles.mts';
import { loadPlannerModule, openInNode } from './planner.ts';

const MODEL = 'Class a::B { x: String[1]; }';

/** A lambda of `n` calls nested in one another, not(not(...(true))), as JSON text: written as text, never by
 *  JSON.stringify, which overflows Node's stack on a value this deep on Windows, before the request reaches a module
 *  (the nightly's Windows trial on d98bc68e91, 2026-12-16). */
function nested(n: number): string {
  return '{"_type":"lambda","body":[' + '{"_type":"func","function":"not","parameters":['.repeat(n)
    + '{"_type":"boolean","value":true}' + ']}'.repeat(n) + '],"parameters":[]}';
}

// past the typer's depth on Node's stack (about 428 nested calls, measured 2026-12-16), and within the request's limit
// (4096 JSON levels, 2,046 nested calls), which the server types
const DEEP = 2000;

// the server's answers to a StackOverflowError, the JVM's message null: lite's refusal (LiteV1Api.refusal, folded by
// planner.Folded.failure), and legend-engine's defect (EngineEnvelope.answer)
const REFUSAL = '{"kind":"internal","message":"StackOverflowError: null"}';
const ENGINE_500 = '{"code":-1,"message":"StackOverflowError: null","status":"error"}';

/** The answer of a planner request that the module answered, the `OK\n` taken off. */
function ok(a: string): string {
  assert.ok(a.startsWith('OK\n'), a);
  return a.slice(3);
}

describe("a request deeper than the tab's stack", () => {
  it("is answered on legend-engine's routes by the engine module's glue as the server answers it, the module kept",
    async () => {
      const m = await loadEngineModule(ENGINE, runfileDirUrl('WASM_ENGINE_PLANNER'), openInNode);
      const ask = (lambda: string) => answerEngine(m, { kind: 'pureV1',
        path: '/api/pure/v1/compilation/lambdaReturnType', query: '',
        body: `{"model":{"_type":"text","code":${JSON.stringify(MODEL)}},"lambda":${lambda}}` });
      const shallow = ask(nested(3));
      assert.equal(shallow, 'OK\n200\napplication/json\n{"returnType":"Boolean"}');
      assert.equal(ask(nested(DEEP)), `OK\n500\napplication/json\n${ENGINE_500}`);
      assert.equal(ask(nested(3)), shallow);
    });

  it("is answered on lite's own routes by the engine module's glue as lite's server answers it: lite's refusal",
    async () => {
      const m = await loadEngineModule(ENGINE, runfileDirUrl('WASM_ENGINE_PLANNER'), openInNode);
      const ask = (query: string) => answerEngine(m, { kind: 'pureV1', path: '/api/lite/v1/query/type', query: '',
        body: `{"model":${JSON.stringify(MODEL)},"query":${query}}` });
      const shallow = ask(nested(3));
      assert.ok(shallow.startsWith('OK\n200\napplication/json\n'), shallow);
      assert.equal(ask(nested(DEEP)), `OK\n500\napplication/json\n${REFUSAL}`);
      assert.equal(ask(nested(3)), shallow);
    });

  it("is answered by the planner module's glue as the module folds a StackOverflowError, the module kept", async () => {
    const m = await loadPlannerModule();
    const ask = (query: string) => answer(m, { kind: 'queryType',
      request: `{"model":${JSON.stringify(MODEL)},"query":${query}}` });
    const shallow = ask(nested(3));
    ok(shallow);
    const deep = ask(nested(DEEP));
    assert.equal(deep, `ERR\n${REFUSAL}`);
    assert.throws(() => unfold(deep), (e: unknown) => e instanceof LiteRefusal && e.kind === 'internal'
      && e.message === STACK_OVERFLOW);
    assert.equal(ask(nested(3)), shallow);
  });

  it('leaves a held model held: after overflows in a row, its requests are answered as before them', async () => {
    const m = await loadPlannerModule();
    const handle = Number(ok(answer(m, { kind: 'hold', model: MODEL })));
    const ask = (query: string) => answer(m, { kind: 'queryTypeHeld', handle, request: `{"query":${query}}` });
    const shallow = ask(nested(3));
    ok(shallow);
    for (let i = 0; i < 3; i++) assert.equal(ask(nested(DEEP)), `ERR\n${REFUSAL}`);
    assert.equal(ask(nested(3)), shallow);
    ok(answer(m, { kind: 'release', handle }));
  });

  it("is told by the overflow's words in each engine, never another error's", () => {
    const told = (e: unknown) => OUT_OF_STACK.test((e as Error)?.message);
    assert.ok(told(new RangeError('Maximum call stack size exceeded')), 'V8');
    assert.ok(told(new RangeError('Maximum call stack size exceeded.')), 'JavaScriptCore');
    assert.ok(told(Object.assign(new Error('too much recursion'), { name: 'InternalError' })), 'SpiderMonkey');
    for (const other of [new RangeError('Invalid array length'), new RangeError('Invalid string length'),
      new WebAssembly.RuntimeError('unreachable'), new TypeError('x is not a function'),
      'Maximum call stack size exceeded', undefined, null]) {
      assert.ok(!told(other), String(other));
    }
  });
});
