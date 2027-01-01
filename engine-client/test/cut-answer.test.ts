// AN ANSWER CUT SHORT, AS EACH CLIENT SAYS IT: a query that fails after its first rows were sent can only cut its answer.
// Lite's says why at its end (lite's API v1 spec §4), and its client throws that error; legend-engine's gives no reason,
// and both its clients say so in words, never the network layer's own ("terminated"). An abort stays the caller's.

import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import { fromElement } from '../../pure-protocol/src/index.ts';
import { EngineError } from '../src/legend/engine-api.ts';
import { HttpEngine } from '../src/legend/engine.ts';
import { LiteServer } from '../src/doors/lite-server.ts';
import { LiteRefusal } from '../src/lite-error.ts';
import { PureV1Client } from '../src/pure-v1.ts';

/** A server that answers 200, sends `text` and then breaks the connection, or ends the body where `whole`. */
function answering(text: string, whole = false): typeof fetch {
  return (async () => {
    let sent = false;
    return new Response(new ReadableStream<Uint8Array>({
      pull(controller) {
        if (!sent) {
          sent = true;
          controller.enqueue(new TextEncoder().encode(text));
        } else if (whole) {
          controller.close();
        } else {
          controller.error(new TypeError('terminated'));
        }
      },
    }), { status: 200 });
  }) as typeof fetch;
}

const ROWS = '{"shape":"RELATION","columns":[{"name":"id","type":"Integer"}],"rows":[[1],[2]';
const ERROR = '{"kind":"data","message":"divided by zero","raise":"divideByZero"}';
const FAILED = `${ROWS}],"status":{"end":"failed","rows":2,"error":${ERROR}}`;
const QUERY = fromElement('a::T').select(['id']).lambda();

describe("lite's query/run in JSON", () => {
  const run = (fetcher: typeof fetch, signal?: AbortSignal): Promise<unknown> =>
    new LiteServer('http://lite.invalid/api', fetcher, 'json').queryRun('', QUERY, 'a::RT', {}, signal);

  it('a failed answer is its error, thrown as a refusal is, whether or not the cut reaches the client', async () => {
    for (const whole of [false, true]) {
      await assert.rejects(run(answering(FAILED, whole)), (e: unknown) => e instanceof LiteRefusal && e.kind === 'data'
        && e.message === 'divided by zero' && e.raise === 'divideByZero');
    }
  });

  it('a cut answer that says nothing at its end is said to give no reason, wherever it stopped', async () => {
    // inside its rows; at a row's own field named as the status is, whole or not; and inside the status
    for (const text of [ROWS, `${ROWS.slice(0, -1)},{"a":[1],"status":{"b":{}}`, `${ROWS},[{"a":[1],"status":5`,
      FAILED.slice(0, -1), FAILED.slice(0, -20)]) {
      await assert.rejects(run(answering(text)), (e: unknown) => !(e instanceof LiteRefusal)
        && /was cut short after \d+ bytes, with no reason given: the connection was lost, or /.test((e as Error).message), text);
    }
  });

  it('a whole answer is read exactly, a row that holds a failed status as its text included', async () => {
    const text = `${ROWS},[${JSON.stringify(FAILED)}]]}`;
    assert.deepEqual(await run(answering(text, true)), {
      shape: 'RELATION', columns: [{ name: 'id', type: 'Integer' }], rows: [[1], [2], [FAILED]],
    });
  });
});

describe("legend-engine's execute", () => {
  const CUT = /the answer was cut short: the query failed after its first rows were sent, or the connection was lost$/;

  it('a cut answer is said in words by both clients, in both formats', async () => {
    const answer = answering('{"builder":{');
    await assert.rejects(new HttpEngine('http://engine.invalid/api', answer).execute({} as never),
      (e: unknown) => e instanceof EngineError && CUT.test(e.message));
    const options = { baseUrl: 'http://engine.invalid', model: '', runtime: 'a::RT', fetch: answer };
    const fail = (message: string): Error => new Error(message);
    await assert.rejects(new PureV1Client(options, fail).execute(QUERY), CUT);
    await assert.rejects(new PureV1Client({ ...options, serializationFormat: 'ARROW_IPC' }, fail).executeArrow(QUERY), CUT);
  });

  it("an abort while the answer arrives is the caller's own, never a failed query", async () => {
    const aborted = new AbortController();
    const reason = new Error('superseded');
    aborted.abort(reason);
    const answer = answering('{"builder":{');
    const options = { baseUrl: 'http://engine.invalid', model: '', runtime: 'a::RT', fetch: answer };
    await assert.rejects(new PureV1Client(options, (m) => new Error(m)).execute(QUERY, aborted.signal),
      (e: unknown) => e === reason);
    await assert.rejects(new HttpEngine('http://engine.invalid/api', answer).execute({} as never, aborted.signal),
      (e: unknown) => !(e instanceof EngineError));
    await assert.rejects(new LiteServer('http://lite.invalid/api', answer, 'json')
      .queryRun('', QUERY, 'a::RT', {}, aborted.signal), (e: unknown) => !/connection was lost/.test((e as Error).message));
  });
});
