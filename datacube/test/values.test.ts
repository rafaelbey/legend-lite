// Exact cells (docs/DATACUBE_TYPES_TO_SERVER_2026_09_27.md, T3): what the database stored,
// never rounded, never shifted into the viewer's time zone.

import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import {
  byNumber, dayText, decimalText, exactInteger, exactSum, heldIn, timeText, timestampFromText, timestampText,
} from '../../engine-client/src/values.ts';
import { parseExact } from '../../engine-client/src/exact-json.ts';
import { exactCells } from '../../engine-client/src/exact-cells.ts';

describe('calendar days and timestamps, exactly', () => {
  it('a day is its calendar day: year 45 stays year 45, and before the epoch is fine', () => {
    assert.equal(dayText(19724), '2024-01-02');
    assert.equal(dayText(-703029), '0045-03-04');
    assert.equal(dayText(-1), '1969-12-31');
  });

  it('a timestamp keeps its microseconds, before the epoch too', () => {
    assert.equal(timestampText(1704164645123456n), '2024-01-02T03:04:05.123456');
    assert.equal(timestampText(1704164645000000n), '2024-01-02T03:04:05');
    assert.equal(timestampText(1704164645500000n), '2024-01-02T03:04:05.5');
    assert.equal(timestampText(-1n), '1969-12-31T23:59:59.999999');
  });

  it('a time of day keeps its fraction', () => {
    assert.equal(timeText(36672500000n), '10:11:12.5');
  });

  it('a server timestamp is read as stored: its zone dropped, to the microsecond', () => {
    assert.equal(timestampFromText('2024-01-02T03:04:05.123456000+0000'), '2024-01-02T03:04:05.123456');
    assert.equal(timestampFromText('2024-01-02T03:04:05.000Z'), '2024-01-02T03:04:05');
    assert.equal(timestampFromText('not a timestamp'), 'not a timestamp');
  });
});

describe('numbers, exactly', () => {
  it('a decimal is its exact text at its scale', () => {
    assert.equal(decimalText(1234567890123456789n, 2), '12345678901234567.89');
    assert.equal(decimalText(-5n, 3), '-0.005');
  });

  it('an integer is a number while it is one, a bigint beyond 2^53', () => {
    assert.equal(exactInteger(42n), 42);
    assert.equal(exactInteger(9007199254740993n), 9007199254740993n);
  });

  it('sums exactly, at the widest scale', () => {
    assert.equal(exactSum(['12345678901234567.89', '1.01']), '12345678901234568.90');
    assert.equal(exactSum([9007199254740993n, 1]), '9007199254740994');
    assert.equal(exactSum([0.1, 0.2]), '0.3');
  });

  it('puts numbers in order by all their digits, a decimal its text', () => {
    const inOrder = (...cells: unknown[]): unknown[] => cells.sort(byNumber);
    assert.deepEqual(inOrder('10.5', '9.5', '-1.25', '100'), ['-1.25', '9.5', '10.5', '100']);
    assert.deepEqual(inOrder('12345678901234567.90', '12345678901234567.89', 9007199254740993n, 9007199254740992),
      [9007199254740992, 9007199254740993n, '12345678901234567.89', '12345678901234567.90']);
    assert.deepEqual(inOrder(2.5e-7, 1, -3.5e-7, 0.5), [-3.5e-7, 2.5e-7, 0.5, 1]);
    assert.deepEqual(inOrder(3, NaN, 1, 'NaN', Infinity, 2, -Infinity), [-Infinity, 1, 2, 3, Infinity, NaN, 'NaN']);
    assert.equal(byNumber('1.50', '1.5'), 0);
  });

  it("has a Decimal column's cells as their text, a whole one too, and a Number column's whole ones as whole numbers", () => {
    // an enumeration's column is typed by its path
    const columns = [{ type: 'Decimal' }, { type: 'Integer' }, { type: 'Number' }, { type: 'trading::Side' }];
    assert.deepEqual(exactCells(columns, [[7, 7, 7, 'BUY'], ['7.50', 9007199254740993n, '7.50', '7'], [9007199254740993n, 1, 0.5, null], [null, null, null, null],
      ['7', 1, '-7', 'SELL'], ['0', 0, '9007199254740993', '']]),
      [['7', 7, 7, 'BUY'], ['7.50', 9007199254740993n, '7.50', '7'], ['9007199254740993', 1, 0.5, null], [null, null, null, null],
        ['7', 1, -7, 'SELL'], ['0', 0, 9007199254740993n, '']]);
    const other = [{ type: 'Integer' }];
    const rows = [[1]];
    assert.equal(exactCells(other, rows), rows);
  });

  it('reads what a cell holds that is said by its JSON', () => {
    const held: [string, unknown][] = [
      ['"say \\"a\\""', 'say "a"'], ['""', ''], ['"1"', '1'], ['true', true], ['false', false], ['null', null],
      ['7', 7], ['-7', -7], ['9007199254740993', 9007199254740993n], ['2.50', 2.5], ['-0.5', -0.5], ['-0.0', -0], ['120.0', 120],
      ['1.5e-7', 1.5e-7], ['0.00000015', 1.5e-7], ['2.500000000000000e+00', 2.5], ['100000000000000000000.5', '100000000000000000000.5'],
      ['NaN', 'NaN'], ['"NaN"', 'NaN'], ['-Infinity', '-Infinity'], ['{"a":1}', '{"a":1}'], ['[1,"b"]', '[1,"b"]'],
    ];
    assert.deepEqual(held.map(([json]) => heldIn(json)), held.map(([, value]) => value));
  });

  it('JSON keeps every digit: a big integer is a bigint, a long decimal its text', () => {
    const v = parseExact('{"a":9007199254740993,"b":1.5,"c":12345678901234567.89,"d":1.0,"e":7}') as Record<string, unknown>;
    assert.equal(v.a, 9007199254740993n);
    assert.equal(v.b, 1.5);
    assert.equal(v.c, '12345678901234567.89');
    assert.equal(v.d, 1);
    assert.equal(v.e, 7);
  });
});
