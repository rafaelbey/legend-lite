// WHAT A SERVER MUST HOLD WHEN A RUNTIME CONNECTS (src/deephaven-held.ts): every table tried, any refused refusing
// the whole and naming each with its reason; the planner's refusal said. No server here: `read` stands for a session's
// keepAlive (the lanes read a real server: //datacube:deephaven_market_test).

import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import { checkHeld, DeephavenNotHeld, heldTablesOf, type HeldTable } from '../src/deephaven-held.ts';

/** A statement's request, as the planner's answer writes one beside a held table's text (PlanJson.requestJson). */
const REQUEST = { bytes: 'AAAAAAAAAAA=', exports: [{ at: 1, op: 0 }], answers: 1, identity: '0'.repeat(64) };

const table = (name: string): HeldTable => ({ connection: 'm::Server', deployment: 'm::OnServer', table: name,
  sql: `{"ops": [${name}]}`, request: REQUEST });

describe('what a runtime\'s server must hold', () => {
  it('reads every table once and lets each go', async () => {
    const read: string[] = [];
    let released = 0;
    await checkHeld([table('A'), table('B')], (t) => {
      read.push(t.sql);
      return Promise.resolve({ release: () => { released++; } });
    });
    assert.deepEqual(read, ['{"ops": [A]}', '{"ops": [B]}']);
    assert.equal(released, 2);
  });

  it('refuses the whole, naming every table refused and why', async () => {
    const refused = await checkHeld([table('A'), table('B'), table('C')], (t) => t.table === 'B'
      ? Promise.resolve({ release: () => undefined })
      : Promise.reject(new Error(t.table === 'A' ? 'no table A' : 'C is held as int')))
      .then(() => null, (e: unknown) => e);
    assert.ok(refused instanceof DeephavenNotHeld);
    assert.deepEqual(refused.missing.map((m) => [m.table, m.why]), [['A', 'no table A'], ['C', 'C is held as int']]);
    assert.match(refused.message, /does not hold what its deployment lands: A \(m::OnServer\): no table A; C/);
  });

  it('reads the planner\'s answer, and says its refusal', () => {
    // each table's statement as the plan's JSON writes one: its text and its request
    const answered = { connection: 'm::Server', deployment: 'm::OnServer', table: 'A', sql: '{"ops": [A]}', request: REQUEST };
    assert.deepEqual(heldTablesOf(`OK\n${JSON.stringify({ tables: [answered] })}`), [table('A')]);
    // a read with no request is no statement a Deephaven session sends: refused by name, its text never sent
    assert.throws(() => heldTablesOf(`OK\n${JSON.stringify({ tables: [{ ...answered, request: undefined }] })}`),
      /the read of A carries no request/);
    // one not the planner's shape is refused by name too
    assert.throws(() => heldTablesOf(`OK\n${JSON.stringify({ tables: [{ ...answered, request: { bytes: 'AA==' } }] })}`),
      /the read of A carries a request that is not the planner's/);
    assert.throws(() => heldTablesOf('ERR\nIllegalArgumentException\nthe model declares no Runtime m::Nowhere'),
      /must hold: the model declares no Runtime m::Nowhere/);
  });
});
