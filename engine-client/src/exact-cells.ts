// An answer's cells as its columns say them. A module apart from values.ts, which every grid fetches at its start: only what
// runs a query of a person's own reads this.

import { ofDecimals, ofNumbers, saidInJson } from './types.ts';
import { exactInteger, heldIn } from './values.ts';

/** `rows` of `columns`, each cell what its column says. A Decimal is its text: one of no digits after its point is read as a
 *  whole number, since a sum of whole numbers is a decimal to some databases. A whole Number is a whole number: one whose
 *  database says no digits of it comes as text. What is said by its JSON is what that holds. */
export function exactCells(columns: readonly { readonly type: string; readonly slot?: string | null }[],
  rows: readonly (readonly unknown[])[]): readonly (readonly unknown[])[] {
  const as = columns.map((c) => (ofDecimals(c.type) ? String : ofNumbers(c.type) ? whole : saidInJson(c) ? (v: unknown) => heldIn(v as string) : undefined));
  return as.some(Boolean) ? rows.map((row) => row.map((v, i) => (v === null || !as[i] ? v : as[i](v)))) : rows;
}

const whole = (v: unknown): unknown => (typeof v === 'string' && /^-?\d+$/.test(v) ? exactInteger(BigInt(v)) : v);
