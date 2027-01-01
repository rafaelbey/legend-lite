// A RAISE AS LITE'S SERVER TELLS IT, read back: in a file of its own, for what a page starts with asks no server.

import { RAISE_FORMS } from './generated/lite-raise.ts';
import { asSaid, PlanRaise } from './raised.ts';

/** The raise that a server's refusal tells of, its `raise` in lower camel and its words: its kind, and what its words are of,
 *  read back by the catalog's own sentence. */
export function raiseTold(raise: string, words: string): PlanRaise {
  const kind = raise.replace(/[A-Z]/g, (c) => `_${c}`).toUpperCase();
  for (const form of RAISE_FORMS[kind] ?? []) {
    const template = asSaid(form);
    const slots: number[] = [];
    const said = new RegExp(`^${template.split(/%(\d+)\$s/).map((part, i) => {
      if (i % 2 === 0) return part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      // said again, it may be spelled as what a command is given
      return slots.includes(Number(part)) ? '.*?' : (slots.push(Number(part)), '(.*?)');
    }).join('')}$`).exec(words);
    if (said === null) continue;
    const operands: { string: string }[] = [];
    slots.forEach((n, i) => { operands[n - 1] = { string: said[i + 1]! }; });
    return new PlanRaise(kind, words, '', undefined, operands);
  }
  return new PlanRaise(kind, words, '');
}
