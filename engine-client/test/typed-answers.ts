// THE VALUES THAT EVERY RUNNER OF A QUERY ANSWERS ALIKE (test/fixtures/typed-answers.json), and what a page has for each.

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { runfileFromEnv } from '../../tools/js/runfiles.mts';
import type { LiteAnswer } from '../src/legend/browser-engine.ts';
import type { ParameterValue } from '../src/requests.ts';
import type { SnowflakeColumn } from '../src/snowflake.ts';
import { isBoolean, isNumeric, isVariant, plainType } from '../src/types.ts';
import { parseExact } from '../src/exact-json.ts';
import { exactInteger } from '../src/values.ts';

export interface TypedCase {
  readonly name: string;
  readonly query: string;
  /** The values it is handed, by its parameters; for a list, each of its own. */
  readonly params?: Readonly<Record<string, readonly [type: string, text: string | null | readonly string[]]>>;
  readonly shape: LiteAnswer['shape'];
  readonly columns: readonly (readonly [name: string, type: string])[];
  readonly rows: readonly (readonly (string | null)[])[];
  /** Those that lite's server answers instead, and in Arrow alone, as a page asks it. */
  readonly server?: TypedCase['rows'];
  readonly arrow?: TypedCase['rows'];
  /** Those that are answered instead where Snowflake's own driver hands the values over, or in what words it is refused. */
  readonly driver?: TypedCase['rows'] | string;
  /** What each request is answered; none where the plan holds the answer itself, and no database is asked; or in what words a
   *  page refuses it there. */
  readonly snowflake: readonly { readonly rowType: readonly SnowflakeColumn[]; readonly data: readonly (readonly (string | null)[])[] }[] | string | null;
}

const TYPED = JSON.parse(readFileSync(runfileFromEnv('TYPED_ANSWERS'), 'utf8')) as { readonly model: string; readonly runtime: string; readonly cases: readonly TypedCase[] };
export const { cases, runtime } = TYPED;
/** The cases' model, its database the one that `connection` says. */
export const modelOn = (connection: string): string => TYPED.model.replace('{CONNECTION}', connection);

/** What `its` query is handed. */
export const given = ({ params = {} }: TypedCase): Record<string, ParameterValue> =>
  Object.fromEntries(Object.entries(params).map(([name, [type, text]]) => [name,
    (text === null ? null : typeof text === 'string' ? value(type, text) : text.map((one) => value(type, one))) as ParameterValue]));

/** `answer` held to `its`, or to the `rows` that are answered there: a document by what it holds, since databases write one each
 *  in their own way. */
export function holds(its: TypedCase, answer: LiteAnswer, rows = its.rows): void {
  assert.equal(answer.shape, its.shape);
  assert.deepEqual(answer.columns.map((c) => [c.name, c.type]), its.columns);
  const types = its.columns.map(([, type]) => type);
  assert.deepEqual(answer.rows.map((row) => row.map((v, i) => (isVariant(types[i]) ? parseExact(v as string) : v))),
    rows.map((row) => row.map((text, i) => (text === null ? null : value(types[i]!, text)))));
}

function value(type: string, text: string): unknown {
  if (isVariant(type) || plainType(type) === 'Any') return parseExact(text);
  if (isBoolean(type)) return text === 'true';
  if (!isNumeric(type) || plainType(type) === 'Decimal') return text;
  return /^-?\d+$/.test(text) ? exactInteger(BigInt(text)) : Number(text);
}
