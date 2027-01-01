// JSON READ EXACTLY, in a file of its own: only a server's answers in JSON need it, and what a page starts with does not.

import { exactInteger } from './values.ts';

/**
 * JSON with its numbers EXACT: an integer past 2^53 becomes a bigint and a number whose
 * digits a double would drop keeps its text; every other number is the number it was.
 * JSON.parse hands the reviver each number's source text (a current browser's feature);
 * one that cannot is refused rather than read lossily.
 */
export function parseExact(text: string): unknown {
  return JSON.parse(text, function reviver(_key: string, value: unknown, context?: { source?: string }) {
    if (typeof value !== 'number') return value;
    const source = context?.source;
    if (source === undefined) {
      throw new Error('this browser cannot read numbers exactly (JSON.parse source text access); '
        + 'DataCube needs a current Chrome, Edge, Firefox or Safari');
    }
    if (/^-?\d+$/.test(source)) {
      return Number.isSafeInteger(value) ? value : exactInteger(BigInt(source));
    }
    const plain = source.includes('e') || source.includes('E') ? null
      : source.replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, '');
    return plain === null || String(value) === plain ? value : source;
  } as (this: unknown, key: string, value: unknown) => unknown);
}
