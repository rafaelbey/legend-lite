// How the plain grid sorts the rows it shows.

import { byNumber } from '../../../engine-client/src/values.ts';
import { isNumericFamily, primitiveFamily, standardPrimitive } from '../model/graph.ts';

/** `rows` in the order of their cells at `column`, each of `type`, an empty one last whichever way. A number is put by what it
 *  is: a Decimal is its text, and texts are in another order. Where a column's cells are of several kinds, its texts are last. */
export function sortedRows(rows: readonly (readonly unknown[])[], column: number, type: string | undefined, dir: 1 | -1): (readonly unknown[])[] {
  const byKind = (a: unknown, b: unknown): number => (typeof a !== 'string' && typeof b !== 'string' ? byNumber(a, b)
    : typeof a !== 'string' ? -1 : typeof b !== 'string' ? 1 : a < b ? -1 : 1);
  const inOrder = isNumericFamily(primitiveFamily(standardPrimitive(type ?? ''))) ? byNumber : byKind;
  return [...rows].sort((a, b) => {
    const x = a[column], y = b[column];
    if (x === y) return 0;
    if (x === null || x === undefined) return 1;
    if (y === null || y === undefined) return -1;
    return inOrder(x, y) * dir;
  });
}
