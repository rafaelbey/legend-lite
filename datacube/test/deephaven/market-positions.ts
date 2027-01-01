// THE MARKET WORLD'S POSITIONS, AS A TEST EXPECTS THEM (phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its third
// unit): what the cube and the page of grids show of the positions source (demo/deephaven/positions.ts), worked out
// from what the world wrote -- its positions' and books' rows (the files position keeping drops: the feed's `kept`),
// its desks' rows (the bank's, as the desks' topic carries them: a desk moved by the test is its row changed), and its
// instruments (each name's sector and currency; a listed option its underlying's sector, in dollars; a currency pair
// the FX sector, in its quote currency) -- as the risk demo's tests worked out theirs from their server script's
// formulas.

import type { Feed } from '../../demo/market-sim/door/feed.ts';
import type { Row } from '../../demo/market-sim/tables.ts';

/** A position as the source's columns name its facts. */
export interface MarketPosition {
  readonly pid: string;
  readonly desk: string;
  readonly deskId: string;
  readonly region: string;
  readonly sector: string;
  readonly ccy: string;
  readonly inst: string;
}

const text = (v: unknown, what: string): string => {
  if (typeof v !== 'string') throw new Error(`${what} is not text: ${String(v)}`);
  return v;
};

/** Every position the world holds, its desks' regions as `desks` says them (the bank's rows, else as changed). */
export function marketPositions(feed: Feed, desks: readonly Row[] = feed.world.bank.desks): MarketPosition[] {
  const rows = (table: string): readonly Readonly<Record<string, unknown>>[] => {
    const kept = feed.kept.get(table);
    if (kept === undefined) throw new Error(`the world dropped no ${table} file`);
    return kept;
  };
  const books = new Map(rows('BOOK').map((b) => [text(b.BOOK_ID, 'a book id'), b]));
  const deskOf = new Map(desks.map((d) => [text(d.DESK_ID, 'a desk id'), d]));
  // each instrument's sector and currency, as the world writes them (reference.ts `instruments`)
  const instruments = new Map<string, { sector: string; ccy: string }>();
  for (const n of [...feed.world.equities, ...feed.world.coins]) instruments.set(n.instrumentId, { sector: n.sector, ccy: n.currency });
  for (const o of feed.world.bank.options) instruments.set(o.instrument, { sector: o.underlying.sector, ccy: 'USD' });
  for (const p of feed.world.bank.day.pairs) instruments.set(p.instrument, { sector: 'FX', ccy: p.quote });
  return rows('POSITION').map((p) => {
    const pid = text(p.POSITION_ID, 'a position id');
    const book = books.get(text(p.BOOK_ID, `${pid}'s book`));
    if (book === undefined) throw new Error(`${pid}'s book ${String(p.BOOK_ID)} is no book of the world's`);
    const deskId = text(book.DESK_ID, `${String(book.BOOK_ID)}'s desk`);
    const desk = deskOf.get(deskId);
    if (desk === undefined) throw new Error(`${String(book.BOOK_ID)}'s desk ${deskId} is no desk of the world's`);
    const inst = text(p.INSTRUMENT_ID, `${pid}'s instrument`);
    const i = instruments.get(inst);
    if (i === undefined) throw new Error(`${pid}'s instrument ${inst} is no instrument of the world's`);
    return {
      pid, desk: text(desk.NAME, `${deskId}'s name`), deskId, region: text(desk.REGION, `${deskId}'s region`),
      sector: i.sector, ccy: i.ccy, inst,
    };
  });
}

/** How many of `positions` each value of `key` has, of those `only` keeps. */
export function tally(positions: readonly MarketPosition[], key: (p: MarketPosition) => string | null,
  only: (p: MarketPosition) => boolean = () => true): Map<string | null, number> {
  const out = new Map<string | null, number>();
  for (const p of positions) {
    if (!only(p)) continue;
    out.set(key(p), (out.get(key(p)) ?? 0) + 1);
  }
  return out;
}
