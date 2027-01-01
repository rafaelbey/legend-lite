// THE RATES WORLD IN THE TAB: a swaps desk's day, simulated -- its curves moving, its clients dealing -- published as the
// desk's systems would, each row a table's of theirs (swaps.pure's ingests). It prices nothing: what a swap is worth is
// the pricing library's to say, run on these rows by the tab's DuckDB (live-swaps.ts).
//
// Its day is the last one every calendar was open and dealing had begun on. Each currency's curve is three numbers, its
// short end, its long end and a hump between (Nelson and Siegel's shape), so it stays smooth however it moves; two years
// of them are drawn back from today's, the short end by its central bank's quarter points, and every fixing and every
// past swap's rate is read off the curve of its day.

import { clients } from '../market-sim/bank.ts';
import { dayAt, dayOf, isoDay, padded } from '../market-sim/format.ts';
import { JavaRandom } from '../market-sim/random.ts';
import type { Row } from '../market-sim/tables.ts';
import { CALENDARS, holidaysOf, isOpen, monthsAfter, openAfter, openFrom, type CalendarId } from './calendars.ts';

/** What the world publishes at once: each table's rows, by its name. */
export type Published = Readonly<Record<string, readonly Row[]>>;

const DAY = 86_400_000;
const HOUR = 3_600_000;
/** A row in force until it is changed. */
const ALWAYS = { THRU_Z: dayAt(9999, 12, 31), OUT_Z: dayAt(9999, 12, 31) * DAY } as const;
const BASIS_POINT = 0.0001;

/** The markets the desk is valued in: as the day opened, and now. */
export const OPEN = 'OPEN';
export const NOW = 'NOW';
/** The one curve model, and the legal person every book is of. */
export const MODEL = 'MAIN';
const BANK = 'LE-US';

interface Curve {
  readonly short: number;
  readonly long: number;
  readonly hump: number;
}

interface Money {
  readonly currency: string;
  readonly calendar: CalendarId;
  /** Open days from a trade to its start. */
  readonly spot: number;
  readonly today: Curve;
  /** Years the hump sits at. */
  readonly bend: number;
  /** How many open days ago each quarter-point cut came. */
  readonly cuts: readonly number[];
  /** What one of it is worth in dollars. */
  readonly dollars: number;
}

const USD: Money = { currency: 'USD', calendar: 'USNY', spot: 2, today: { short: 0.0365, long: 0.0415, hump: -0.012 }, bend: 2, cuts: [38, 71, 104, 300], dollars: 1 };
const EUR: Money = { currency: 'EUR', calendar: 'TARGET', spot: 2, today: { short: 0.0193, long: 0.0305, hump: -0.0095 }, bend: 2.5, cuts: [150, 182, 215, 247, 310, 342], dollars: 1.085 };
const GBP: Money = { currency: 'GBP', calendar: 'GBLO', spot: 0, today: { short: 0.0373, long: 0.0465, hump: -0.016 }, bend: 2.2, cuts: [55, 118, 183, 246, 311], dollars: 1.27 };
const MONIES = [USD, EUR, GBP];

/** Each curve: what it adds to its currency's own (a term rate's is above the overnight one's), and what it is called. */
const CURVES: Readonly<Record<string, { readonly money: Money; readonly over: (years: number) => number; readonly name: string; readonly type: string }>> = {
  USD_SOFR: { money: USD, over: () => 0, name: 'Dollar SOFR', type: 'OIS' },
  EUR_OIS: { money: EUR, over: () => 0, name: 'Euro ESTR', type: 'OIS' },
  EUR_3M: { money: EUR, over: (t) => 0.0006 - 0.00001 * Math.min(t, 20), name: 'Euro EURIBOR 3M', type: 'IBOR_SWAP' },
  EUR_6M: { money: EUR, over: (t) => 0.0013 - 0.00002 * Math.min(t, 20), name: 'Euro EURIBOR 6M', type: 'IBOR_SWAP' },
  GBP_SONIA: { money: GBP, over: () => 0, name: 'Sterling SONIA', type: 'OIS' },
};
/** The curves whose past is kept, as the trading model keeps a curve's days (curves::CurvePoint). */
const KEPT = ['USD_SOFR', 'EUR_OIS', 'EUR_6M', 'GBP_SONIA'];
/** Where a curve is known, in months. */
const PILLARS: Readonly<Record<string, number>> = {
  '1M': 1, '3M': 3, '6M': 6, '9M': 9, '1Y': 12, '18M': 18, '2Y': 24, '3Y': 36, '4Y': 48, '5Y': 60, '6Y': 72, '7Y': 84, '8Y': 96,
  '9Y': 108, '10Y': 120, '12Y': 144, '15Y': 180, '20Y': 240, '25Y': 300, '30Y': 360,
};
const KEPT_PILLARS = ['1Y', '2Y', '3Y', '5Y', '7Y', '10Y', '20Y', '30Y'];

interface Kind {
  readonly index: string;
  readonly curve: string;
  readonly money: Money;
  /** How often its floating rate is set and paid, in months, and the days a year has on it. */
  readonly months: number;
  readonly days: string;
  /** Its fixed leg's days, and how many open days after a period it is paid. */
  readonly fixedDays: string;
  readonly lag: number;
  /** Its share of the desk's trades. */
  readonly share: number;
}

/** What the desk deals in, each as its market quotes it: its fixed leg yearly. */
const KINDS: readonly Kind[] = [
  { index: 'USD-SOFR', curve: 'USD_SOFR', money: USD, months: 12, days: 'ACT_360', fixedDays: 'ACT_360', lag: 2, share: 0.42 },
  { index: 'EUR-EURIBOR-6M', curve: 'EUR_6M', money: EUR, months: 6, days: 'ACT_360', fixedDays: 'THIRTY_360', lag: 0, share: 0.28 },
  { index: 'EUR-EURIBOR-3M', curve: 'EUR_3M', money: EUR, months: 3, days: 'ACT_360', fixedDays: 'THIRTY_360', lag: 0, share: 0.06 },
  { index: 'EUR-ESTR', curve: 'EUR_OIS', money: EUR, months: 12, days: 'ACT_360', fixedDays: 'ACT_360', lag: 1, share: 0.08 },
  { index: 'GBP-SONIA', curve: 'GBP_SONIA', money: GBP, months: 12, days: 'ACT_365F', fixedDays: 'ACT_365F', lag: 0, share: 0.16 },
];
const isOvernight = (k: Kind): boolean => k.months === 12;

/** The desk's books, and which of them hold the swaps it quotes and has not dealt. */
const BOOKS = [
  { id: 'BK-RATES-USD', name: 'Dollar swaps', currency: 'USD', strategy: 'client flow', type: 'TRADING' },
  { id: 'BK-RATES-EUR', name: 'Euro swaps', currency: 'EUR', strategy: 'client flow', type: 'TRADING' },
  { id: 'BK-RATES-GBP', name: 'Sterling swaps', currency: 'GBP', strategy: 'client flow', type: 'TRADING' },
  { id: 'BK-RATES-HEDGE', name: 'Cleared hedges', currency: 'USD', strategy: 'hedging', type: 'TRADING' },
  { id: 'BK-RATES-QUOTES', name: 'Quoted, not dealt', currency: 'USD', strategy: 'quotes', type: 'QUOTES' },
] as const;
const TRADERS = [['Ines', 'Moreau', 'MD'], ['Omar', 'Haddad', 'VP'], ['Lena', 'Vogel', 'VP'], ['Tom', 'Ashworth', 'Associate']] as const;
/** Each currency's trader, and the hedges'. */
const TRADER_OF: Readonly<Record<string, string>> = { USD: 'TR-RATES-1', EUR: 'TR-RATES-2', GBP: 'TR-RATES-3', HEDGE: 'TR-RATES-4' };
/** The clearing house the hedges face, a counterparty like any other. */
const HOUSE = 'CP-LCH';
const YEARS: readonly (readonly [years: number, share: number])[] = [[2, 0.12], [3, 0.1], [5, 0.24], [7, 0.1], [10, 0.26], [15, 0.05], [20, 0.05], [30, 0.08]];
const QUOTED = [1, 2, 3, 5, 7, 10, 15, 20, 30];
/** The indices the desk quotes swaps on. */
const QUOTED_ON = ['USD-SOFR', 'EUR-EURIBOR-6M', 'GBP-SONIA'];

/** The days of curves kept, and of fixings: a swap paid yearly reads back over the year it is in. */
const PAST = 520;
const FIXED = 285;

/** What the risk team asks beside the past: how many basis points each moves a rate, by the years it is for. */
const WHAT_IFS: readonly { readonly id: string; readonly name: string; readonly moves: number | ((years: number) => number) }[] = [
  { id: 'UP-100', name: 'All rates +100bp', moves: 100 },
  { id: 'DOWN-100', name: 'All rates -100bp', moves: -100 },
  { id: 'STEEPER', name: 'Steeper: 2Y -25bp, 10Y +25bp', moves: (years) => tilted(years) },
  { id: 'FLATTER', name: 'Flatter: 2Y +25bp, 10Y -25bp', moves: (years) => -tilted(years) },
];
/** Down a quarter point up to two years, up one from ten, and a straight line between. */
const tilted = (years: number): number => Math.min(Math.max((years - 2) / 8, 0), 1) * 50 - 25;
/** The scenario the others are measured from: nothing moves. */
const AS_IT_IS = 'AS-IT-IS';

/** A currency's zero rate `t` years out. */
function zero(c: Curve, bend: number, t: number): number {
  const x = t / bend;
  const near = (1 - Math.exp(-x)) / x;
  return c.long + (c.short - c.long) * near + c.hump * (near - Math.exp(-x));
}

/** A curve's zero rate `t` years out, where its currency's is `c`. */
const zeroOn = (id: string, c: Curve, t: number): number => zero(c, CURVES[id]!.money.bend, t) + CURVES[id]!.over(t);

/** About what a swap of whole years trades at where the currency's curve is `c`: what a dealer would have written down. */
function dealt(kind: Kind, c: Curve, years: number): number {
  const paid = (t: number): number => Math.exp(-zero(c, kind.money.bend, t) * t);
  const { over } = CURVES[kind.curve]!;
  let yearly = 0;
  // what its index pays above the overnight one, year by year
  let above = 0;
  for (let i = 1; i <= years; i++) {
    yearly += paid(i);
    above += (over(i) * i - over(i - 1) * (i - 1)) * paid(i);
  }
  return (1 - paid(years) + above) / yearly * (kind.fixedDays === 'ACT_360' ? 360 / 365 : 1);
}

const rounded = (v: number, to: number): number => Math.round(v / to) * to;
/** One of a list, by its shares. */
function drawn<T extends { readonly share: number }>(random: JavaRandom, of: readonly T[]): T {
  let at = random.nextDouble() * of.reduce((s, x) => s + x.share, 0);
  return of.find((x) => (at -= x.share) < 0) ?? of[0]!;
}

export interface RatesSettings {
  /** The time the world starts, in ms. */
  readonly now: number;
  /** How many swaps the desk has on its books. */
  readonly swaps?: number;
  readonly seed?: number;
}

export class RatesWorld {
  /** The day the desk is on. */
  readonly day: number;
  /** The first and the last day its swaps' dates can fall on. */
  readonly from: number;
  readonly to: number;
  readonly #random: JavaRandom;
  readonly #start: number;
  readonly #swaps: number;
  /** Each currency's curve on each of its open days before today, the latest first. */
  readonly #past = new Map<Money, { readonly day: number; readonly curve: Curve }[]>();
  readonly #now = new Map<Money, Curve>();
  readonly #dollars = new Map<Money, number>();
  /** What the books lose for a basis point, by currency, in it: dealing leans against it. */
  readonly #tilt = new Map<Money, number>();
  readonly #clients: readonly Row[];
  #dealt = 0;

  constructor(settings: RatesSettings) {
    this.#random = new JavaRandom(settings.seed ?? 20261223);
    this.#start = settings.now;
    this.#swaps = settings.swaps ?? 1000;
    let day = dayOf(settings.now - 9 * HOUR);
    while (!MONIES.every((m) => isOpen(m.calendar, day))) day--;
    this.day = day;
    // the oldest swap here was dealt five years ago, and a leg's first day is looked up like any other
    this.from = monthsAfter(day, -12 * 5 - 1);
    this.to = monthsAfter(day, 12 * 31);
    for (const m of MONIES) this.#past.set(m, this.#drawnBack(m));
    // the morning's moves so far, about a third of a day's
    for (const m of MONIES) {
      this.#now.set(m, this.#opened(m));
      this.#dollars.set(m, m.dollars);
    }
    this.#move(0.35);
    const listed: Row[] = [];
    const rows = clients();
    for (const row of rows) listed.push(row);
    this.#clients = listed;
  }

  /** Today's curve as the day opened: the last day's. */
  #opened(m: Money): Curve {
    return this.#past.get(m)![0]!.curve;
  }

  #drawnBack(m: Money): { readonly day: number; readonly curve: Curve }[] {
    const out: { day: number; curve: Curve }[] = [];
    let { short, long, hump } = m.today;
    let day = this.day;
    for (let i = 0; i < PAST; i++) {
      day = openFrom(m.calendar, day - 1, -1);
      out.push({ day, curve: { short, long, hump } });
      if (m.cuts.includes(i)) short += 0.0025;
      // drawn back towards today's, so two years of draws do not wander off
      long += (m.today.long - long) * 0.004 + this.#random.nextGaussian() * 5 * BASIS_POINT;
      hump += (m.today.hump - hump) * 0.01 + this.#random.nextGaussian() * 6 * BASIS_POINT;
    }
    return out;
  }

  /** Every curve moved by `days` of a day's moves, half of each move the world's and half its own. */
  #move(days: number): void {
    const size = Math.sqrt(days) * BASIS_POINT;
    const world = { long: this.#random.nextGaussian(), hump: this.#random.nextGaussian() };
    for (const m of MONIES) {
      const c = this.#now.get(m)!;
      const draw = (shared: number): number => 0.7 * shared + 0.7 * this.#random.nextGaussian();
      this.#now.set(m, {
        short: c.short + 0.4 * draw(world.long) * size, long: c.long + 5.5 * draw(world.long) * size, hump: c.hump + 6 * draw(world.hump) * size,
      });
      if (m !== USD) this.#dollars.set(m, this.#dollars.get(m)! * (1 + this.#random.nextGaussian() * 0.005 * Math.sqrt(days)));
    }
  }

  /** Everything the desk's systems hold as it opens: who and what there is, the market's past and its day, the trades. */
  first(): Published {
    const { day } = this;
    const late = day * DAY;
    const out: Record<string, Row[]> = {
      ...this.#standing(),
      MD_MARKET: [OPEN, NOW].map((MARKET_ID) => ({ MARKET_ID, MARKET_DATE: day })),
      MD_CURVE_KNOT: this.#knots(OPEN, (m) => this.#opened(m)),
      MD_FIXING: this.#fixings(),
      RATE_CURVE_POINT: KEPT.flatMap((id) => this.#past.get(CURVES[id]!.money)!.flatMap((p) => this.#points(id, p.day, p.curve))),
      RSK_VALUATION: [{ VALUATION_ID: OPEN, MARKET_ID: OPEN, VALUATION_TS: late + 8.5 * HOUR }],
      TC_TRADE: [], TC_TRADE_VERSION: [], PR_TERMS: [], PR_PAYOUT: [], PR_RATE_PAYOUT: [],
      TC_TRADE_PAYMENT: [], PR_AMOUNT_PAYOUT: [], PR_CASHFLOW: [], PR_JOINT_CALENDAR: [],
    };
    const add = (rows: Published): void => {
      for (const [table, more] of Object.entries(rows)) (out[table] ??= []).push(...more);
    };
    for (const index of QUOTED_ON) {
      const kind = KINDS.find((k) => k.index === index)!;
      for (const years of QUOTED) add(this.#quote(kind, years));
    }
    // a few of them dealt this morning
    const morning = Math.min(8, Math.floor(this.#swaps / 10));
    for (let i = 0; i < this.#swaps - morning; i++) add(this.#held());
    for (let i = 1; i <= morning; i++) {
      const kind = drawn(this.#random, KINDS);
      add(this.#dealtOn(kind, day, Math.floor(late + 8.75 * HOUR + (this.#start - late - 8.75 * HOUR) * i / (morning + 1)), this.#opened(kind.money), 0));
    }
    add(this.#market(this.#start));
    return out;
  }

  /** The risk team's scenarios: every past day's moves again, each curve's since its own open day before; and the what-ifs. */
  scenarios(): Published {
    const RSK_STRESS_SCENARIO: Row[] = [];
    const RSK_SCENARIO_SHOCK: Row[] = [];
    const made = (SCENARIO_ID: string, SCENARIO_NAME: string, more: Row): void => {
      RSK_STRESS_SCENARIO.push({ SCENARIO_ID, SCENARIO_NAME, SCENARIO_TYPE: 'HYPOTHETICAL', IS_REGULATORY: false, OWNER_TEAM: 'Rates risk', ...more });
    };
    const moved = (SCENARIO_ID: string, FACTOR_ID: string, PILLAR: string, SHOCK_VALUE: number): void => {
      RSK_SCENARIO_SHOCK.push({ SCENARIO_ID, FACTOR_ID, PILLAR, SHOCK_TYPE: 'ABSOLUTE', SHOCK_VALUE, SHOCK_UNIT: 'BP' });
    };
    // it takes no days: nothing happens in it
    made(AS_IT_IS, 'Rates as they are', {});
    for (const { id, name, moves } of WHAT_IFS) {
      made(id, name, { HORIZON_DAYS: 1 });
      for (const curve of Object.keys(CURVES)) {
        if (typeof moves === 'number') moved(id, curve, 'ALL', moves);
        else for (const [pillar, months] of Object.entries(PILLARS)) moved(id, curve, pillar, moves(months / 12));
      }
    }
    const days = new Set<number>();
    for (const [curve, { money }] of Object.entries(CURVES)) {
      const past = this.#past.get(money)!;
      for (const [i, { day, curve: then }] of past.slice(0, -1).entries()) {
        days.add(day);
        for (const [pillar, months] of Object.entries(PILLARS)) {
          moved(isoDay(day), curve, pillar, (zeroOn(curve, then, months / 12) - zeroOn(curve, past[i + 1]!.curve, months / 12)) / BASIS_POINT);
        }
      }
    }
    for (const day of days) {
      made(isoDay(day), new Date(day * DAY).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' }),
        { SCENARIO_TYPE: 'HISTORICAL', REFERENCE_PERIOD: isoDay(day), HORIZON_DAYS: 1 });
    }
    return {
      RSK_RISK_FACTOR: Object.entries(CURVES).map(([id, c]) => ({
        FACTOR_ID: id, FACTOR_TYPE: 'RATES', FACTOR_NAME: c.name, CURRENCY: c.money.currency, CURVE_NAME: id, QUOTATION_UNIT: 'BP', SHOCK_UNIT: 'BP', DECIMALS: 2, IS_ACTIVE: true,
        START_DATE: dayAt(2020, 1, 2),
      })),
      RSK_STRESS_SCENARIO, RSK_SCENARIO_SHOCK,
      RSK_SCENARIO_SET: [{ SCENARIO_SET_ID: 'DESK', SET_NAME: 'Past days and what-ifs', BASE_SCENARIO_ID: AS_IT_IS }],
      RSK_SCENARIO_SET_MEMBER: RSK_STRESS_SCENARIO.map((s) => ({ SCENARIO_SET_ID: 'DESK', SCENARIO_ID: s.SCENARIO_ID! })),
    };
  }

  /** `seconds` of the day gone by: the market as it now is. */
  tick(now: number, seconds: number): Published {
    // a dealing day is about nine hours
    this.#move(seconds / (9 * 3600));
    return this.#market(now);
  }

  /** A client's new swap, at the market. */
  deal(now: number): Published {
    const kind = drawn(this.#random, KINDS);
    return this.#dealtOn(kind, this.day, now, this.#now.get(kind.money)!, 0);
  }

  /** What moves: each curve's points now, today's among its days, what a currency is worth, and when the desk is valued. */
  #market(now: number): Published {
    return {
      MD_CURVE_KNOT: this.#knots(NOW, (m) => this.#now.get(m)!),
      RATE_CURVE_POINT: KEPT.flatMap((id) => this.#points(id, this.day, this.#now.get(CURVES[id]!.money)!)),
      FX_RATE: MONIES.filter((m) => m !== USD).map((m) => {
        const mid = rounded(this.#dollars.get(m)!, 0.00001);
        return {
          RATE_ID: `FX-${m.currency}USD`, CURRENCY_PAIR: `${m.currency}/USD`, SPOT_RATE: mid, BID_RATE: mid - 0.00005, ASK_RATE: mid + 0.00005,
          RATE_DATE: now, SOURCE: 'SIMULATED', MID_RATE: mid, IS_OFFICIAL: false, BASE_CURRENCY_CODE: m.currency,
        };
      }),
      RSK_VALUATION: [{ VALUATION_ID: NOW, MARKET_ID: NOW, VALUATION_TS: Math.max(now, this.day * DAY + 9 * HOUR) }],
    };
  }

  #knots(market: string, curve: (m: Money) => Curve): Row[] {
    return Object.keys(CURVES).flatMap((id) => Object.entries(PILLARS).map(([PILLAR, months]) => {
      const at = monthsAfter(this.day, months);
      return {
        MODEL_ID: MODEL, MARKET_ID: market, CURVE_ID: id, LAYER_ID: 'BASE', PILLAR, KNOT_DATE: at,
        KNOT_VALUE: zeroOn(id, curve(CURVES[id]!.money), (at - this.day) / 365),
      };
    }));
  }

  /** A curve's day as the trading model keeps one: its rates in per cent. */
  #points(id: string, day: number, c: Curve): Row[] {
    const { name, type, money } = CURVES[id]!;
    return KEPT_PILLARS.map((TENOR_LABEL) => {
      const years = PILLARS[TENOR_LABEL]! / 12;
      const rate = zeroOn(id, c, years);
      return {
        CURVE_ID: id, COB_DATE: day, TENOR_LABEL, TENOR_DAYS: Math.round(years * 365), ZERO_RATE: rounded(rate * 100, 0.0001),
        DISCOUNT_FACTOR: Math.exp(-rate * years), IS_INTERPOLATED: false, CURVE_NAME: name, CURVE_CURRENCY: money.currency, CURVE_TYPE: type,
      };
    });
  }

  /** Each index's rates over the past year, each off its day's curve: an overnight one published the next open morning. */
  #fixings(): Row[] {
    return KINDS.flatMap((k) => this.#past.get(k.money)!.slice(0, FIXED).map(({ day, curve }) => {
      const years = isOvernight(k) ? 1 / 365 : k.months / 12;
      const grown = Math.exp(zeroOn(k.curve, curve, years) * years) - 1;
      const noise = this.#random.nextGaussian() * (k.index === 'USD-SOFR' ? 1.5 : 0.15) * BASIS_POINT;
      return {
        RATE_INDEX: k.index, FIXING_DATE: day, RECEIVED_AT: isOvernight(k) ? openAfter(k.money.calendar, day, 1) * DAY + 8 * HOUR : day * DAY + 10 * HOUR,
        FIXING_RATE: rounded(grown / years * (k.days === 'ACT_360' ? 360 / 365 : 1) + noise, 0.00001),
      };
    }));
  }

  /** The curve of a currency on a day: its last open day's by then, and the first kept where it is older than all. */
  #on(m: Money, day: number): Curve {
    const past = this.#past.get(m)!;
    return (past.find((p) => p.day <= day) ?? past[past.length - 1]!).curve;
  }

  /** A swap the desk quotes: dealt in no book of a client's, at the rate the day opened with. */
  #quote(kind: Kind, years: number): Published {
    const id = `QUOTE-${kind.index}-${padded(years, 2)}Y`;
    const start = openAfter(kind.money.calendar, this.day, kind.money.spot);
    return this.#booked({
      id, kind, start, end: monthsAfter(start, 12 * years), notional: 1_000_000, rate: rounded(dealt(kind, this.#opened(kind.money), years), BASIS_POINT / 100),
      pays: true, book: 'BK-RATES-QUOTES', faces: HOUSE, trader: TRADER_OF[kind.money.currency]!, day: this.day, at: this.day * DAY + 8 * HOUR,
    });
  }

  /** A swap dealt before today, still alive: most in the last two years, some to start later. */
  #held(): Published {
    const kind = drawn(this.#random, KINDS);
    const { calendar } = kind.money;
    const ago = Math.floor(5 * 365 * this.#random.nextDouble() ** 2);
    const day = openFrom(calendar, this.day - 1 - ago, -1);
    return this.#dealtOn(kind, day, (day * 24 + 9) * HOUR + Math.floor(this.#random.nextDouble() * 8 * HOUR), this.#on(kind.money, day), this.#random.nextDouble() < 0.08 ? 3 + 3 * this.#random.nextInt(7) : 0);
  }

  /** A swap dealt on a day, at about that day's curve; `later`: months it starts after the usual. */
  #dealtOn(kind: Kind, day: number, at: number, curve: Curve, later: number): Published {
    const random = this.#random;
    const { money } = kind;
    const alive = YEARS.filter(([years]) => years * 365 > this.day - day + 40).map(([years, share]) => ({ years, share }));
    const { years } = drawn(random, later > 0 ? alive.filter((y) => y.years <= 10) : alive);
    const start = openFrom(money.calendar, monthsAfter(openAfter(money.calendar, day, money.spot), later), 1);
    const hedge = random.nextDouble() < 0.3;
    // the desk takes the side that evens its book, more often than not
    const tilt = this.#tilt.get(money) ?? 0;
    const pays = random.nextDouble() < (tilt > 0 ? 0.3 : 0.7);
    const size = 80e6 / Math.sqrt(years) * Math.exp(random.nextGaussian() * 0.7);
    const notional = Math.max(5e6, size > 25e6 ? rounded(size, 5e6) : rounded(size, 1e6));
    this.#tilt.set(money, tilt + (pays ? 1 : -1) * notional * years * 0.85 * BASIS_POINT);
    return this.#booked({
      id: `SW-${padded(++this.#dealt, 5)}`, kind, start, end: monthsAfter(start, 12 * years), notional,
      // a client is dealt a little on the desk's side of the market, a hedge at it
      rate: rounded(dealt(kind, curve, years) + ((hedge ? 0 : pays ? -0.3 : 0.3) + random.nextGaussian() * 0.6) * BASIS_POINT, BASIS_POINT / 10),
      pays, book: hedge ? 'BK-RATES-HEDGE' : `BK-RATES-${money.currency}`,
      faces: hedge ? HOUSE : String(this.#clients[random.nextInt(this.#clients.length)]!.COUNTERPARTY_ID),
      trader: TRADER_OF[hedge ? 'HEDGE' : money.currency]!, day, at,
    });
  }

  /** A swap as trade capture and the contract store hold it: a trade in a contract of two legs. */
  #booked(s: { readonly id: string; readonly kind: Kind; readonly start: number; readonly end: number; readonly notional: number; readonly rate: number;
    readonly pays: boolean; readonly book: string; readonly faces: string; readonly trader: string; readonly day: number; readonly at: number }): Published {
    const { kind } = s;
    const { currency, calendar } = kind.money;
    const INSTRUMENT_ID = `IRS-${s.id}`;
    const SIDE = s.pays ? 'BUY' : 'SELL';
    const leg = {
      INSTRUMENT_ID, TERMS_VERSION: 1, CCY: currency, NOTIONAL: s.notional, START_DATE: s.start, FIRST_REGULAR_DATE: s.start,
      LAST_REGULAR_DATE: s.end, END_DATE: s.end, FREQUENCY_UNIT: 'MONTH', ROLL_RULE: 'DAY', ROLL_DAY: new Date(s.start * DAY).getUTCDate(),
      CALENDAR_ID: calendar, BUSINESS_DAY_CONVENTION: 'MODIFIED_FOLLOWING', START_DATE_CONVENTION: 'MODIFIED_FOLLOWING',
      END_DATE_CONVENTION: 'MODIFIED_FOLLOWING', PAYMENT_TIMING: 'PERIOD_END', PAYMENT_CALENDAR_ID: calendar,
      PAYMENT_CONVENTION: 'MODIFIED_FOLLOWING', PAYMENT_LAG_DAYS: kind.lag,
    };
    return {
      TC_TRADE: [{
        TRADE_ID: s.id, TRADE_VERSION: 1, SIDE, STATUS: 'NEW', QUANTITY: 1, PRICE: 0, NOTIONAL: s.notional, CURRENCY: currency, TRADE_DATE: s.day,
        EXECUTION_TIME: s.at, CAPTURE_TIME: s.at, IS_BLOCK: false, IS_CANCELLED: false, INSTRUMENT_ID, BOOK_ID: s.book, COUNTERPARTY_ID: s.faces, TRADER_ID: s.trader,
      }],
      TC_TRADE_VERSION: [{
        TRADE_ID: s.id, FROM_Z: s.day, IN_Z: s.at, ...ALWAYS, VERSION_NUMBER: 1, VERSION_STATUS: 'NEW', INSTRUMENT_ID, SIDE, VERSION_QUANTITY: 1,
        VERSION_PRICE: 0, PAYMENT_COUNT: 0, BOOK_ID: s.book, COUNTERPARTY_ID: s.faces, CHANGED_BY: s.trader,
      }],
      PR_TERMS: [{ INSTRUMENT_ID, FROM_Z: s.day, IN_Z: s.at, ...ALWAYS, TERMS_VERSION: 1, ROW_COUNT: 2, HAS_OTHER_TERMS: false }],
      // whoever buys the contract pays its fixed rate and receives its floating one
      PR_PAYOUT: [['FIXED', -1], ['FLOATING', 1]].map(([PAYOUT_ID, DIRECTION]) => ({ INSTRUMENT_ID, TERMS_VERSION: 1, PAYOUT_ID: PAYOUT_ID!, PAYOUT_KIND: 'RATE', DIRECTION: DIRECTION! })),
      PR_RATE_PAYOUT: [
        { ...leg, PAYOUT_ID: 'FIXED', FREQUENCY_LENGTH: 12, DAY_COUNT: kind.fixedDays, FIXED_RATE: s.rate },
        {
          ...leg, PAYOUT_ID: 'FLOATING', FREQUENCY_LENGTH: kind.months, DAY_COUNT: kind.days, RATE_INDEX: kind.index, SPREAD: 0,
          ...(isOvernight(kind) ? { OVERNIGHT_METHOD: 'COMPOUNDED', LOOKBACK_DAYS: 0, IS_OBSERVATION_SHIFT: false, LOCKOUT_DAYS: 0 } : { FIXING_OFFSET_DAYS: 2 }),
        },
      ],
    };
  }

  /** What stands before the day: who the desk is and faces, its curves and indices, the calendars. */
  #standing(): Record<string, Row[]> {
    const opened = dayAt(2020, 1, 2);
    const house: Row = {
      COUNTERPARTY_ID: HOUSE, LEGAL_NAME: 'LCH Limited', SHORT_NAME: 'LCH', COUNTERPARTY_TYPE: 'CLEARING_HOUSE', DOMICILE: 'GB', INCORPORATION_COUNTRY: 'GB',
      IS_ACTIVE: true, ONBOARD_DATE: opened, CREDIT_RATING: 'AA', RATING_AGENCY: 'S&P', TIER: 'T1', INDUSTRY: 'CLEARING_HOUSE', COUNTRY_CODE: 'GB',
    };
    const faced = [...this.#clients, house];
    const first = new Date(this.from * DAY).getUTCFullYear();
    const years = Array.from({ length: new Date(this.to * DAY).getUTCFullYear() - first + 1 }, (_, i) => first + i);
    return {
      BUSINESS_UNIT: [{ BU_ID: 'BU-MARKETS', NAME: 'Global Markets', HEAD: 'TR-01', DIVISION: 'Markets', IS_ACTIVE: true, COST_CENTER: 'CC-100', REGION: 'AMER', ESTABLISHED_DATE: dayAt(2009, 1, 5), DESCRIPTION: 'Sales and trading', LEGAL_ENTITY_ID: BANK }],
      DESK: [{ DESK_ID: 'DESK-RATES', NAME: 'Rates', DESK_TYPE: 'TRADING', ASSET_CLASS: 'RATES', REGION: 'EMEA', IS_ACTIVE: true, HEAD_TRADER: 'TR-RATES-1', COST_CENTER: 'CC-118', FLOOR: '4', BUILDING: 'One Canal Wharf', BUSINESS_UNIT_ID: 'BU-MARKETS' }],
      TRADER: TRADERS.map(([FIRST_NAME, LAST_NAME, SENIORITY], i) => ({
        TRADER_ID: `TR-RATES-${i + 1}`, FIRST_NAME, LAST_NAME, BADGE: `B4${padded(2000 + i * 37, 4)}`, EMAIL: `${FIRST_NAME}.${LAST_NAME}@bank.example`.toLowerCase(),
        HIRE_DATE: dayAt(2013 + 2 * i, 3 + i, 1), SENIORITY, IS_ACTIVE: true, SPECIALIZATION: 'Swaps', DESK_ID: 'DESK-RATES', MANAGER_ID: i === 0 ? null : 'TR-RATES-1',
      })),
      BOOK: BOOKS.map((b) => ({ BOOK_ID: b.id, NAME: b.name, BOOK_TYPE: b.type, CURRENCY: b.currency, IS_ACTIVE: true, OPEN_DATE: opened, LEGAL_ENTITY: BANK, STRATEGY: b.strategy, DESK_ID: 'DESK-RATES' })),
      CB_BOOK: BOOKS.map((b) => ({ BOOK_ID: b.id, CODE: b.id, NAME: b.name, DESK_ID: 'DESK-RATES', BASE_CURRENCY: b.currency, LEGAL_ENTITY_ID: BANK, IS_ACTIVE: true, OPEN_DATE: opened })),
      COUNTERPARTY: faced,
      TC_COUNTERPARTY: faced.map((c) => ({
        COUNTERPARTY_ID: c.COUNTERPARTY_ID!, SHORT_NAME: c.SHORT_NAME!, COUNTERPARTY_TYPE: c.COUNTERPARTY_TYPE!, IS_CLEARING_ELIGIBLE: true, IS_ACTIVE: true, ENTITY_ID: c.COUNTERPARTY_ID!,
      })),
      // everyone's collateral is cash in the swap's own currency, paid that currency's overnight rate
      TC_ENTITY_CSA: faced.map((c) => ({ BOOKING_ENTITY_ID: BANK, COUNTERPARTY_ENTITY_ID: c.COUNTERPARTY_ID!, FROM_Z: opened, IN_Z: opened * DAY, ...ALWAYS, CSA: 'OWN_CURRENCY' })),
      MD_CURVE: Object.entries(CURVES).map(([CURVE_ID, c]) => ({ MODEL_ID: MODEL, CURVE_ID, CCY: c.money.currency, KNOT_VALUE_KIND: 'ZERO_RATE', INTERP_METHOD: 'LINEAR_ZERO', EXTRAP_METHOD: 'FLAT_FORWARD' })),
      MD_RATE_INDEX: KINDS.map((k) => ({
        RATE_INDEX: k.index, CCY: k.money.currency, INDEX_KIND: isOvernight(k) ? 'OVERNIGHT' : 'TERM', ...(isOvernight(k) ? {} : { TENOR_LENGTH: k.months, TENOR_UNIT: 'MONTH' }),
        DAY_COUNT: k.days, BUSINESS_DAY_CONVENTION: isOvernight(k) ? 'FOLLOWING' : 'MODIFIED_FOLLOWING', IS_END_OF_MONTH: !isOvernight(k), FIXING_CALENDAR_ID: k.money.calendar, FIXING_OFFSET_DAYS: isOvernight(k) ? 0 : 2,
      })),
      MD_DISCOUNT_BINDING: [['USD', 'USD_SOFR'], ['EUR', 'EUR_OIS'], ['GBP', 'GBP_SONIA']].map(([CCY, DISCOUNT_CURVE_ID]) => ({ MODEL_ID: MODEL, CCY: CCY!, CSA: 'OWN_CURRENCY', DISCOUNT_CURVE_ID: DISCOUNT_CURVE_ID! })),
      MD_INDEX_BINDING: KINDS.map((k) => ({ MODEL_ID: MODEL, CSA: 'OWN_CURRENCY', RATE_INDEX: k.index, PROJ_CURVE_ID: k.curve })),
      CC_CALENDAR: Object.entries(CALENDARS).map(([CALENDAR_ID, c]) => ({ CALENDAR_ID, CALENDAR_NAME: c.name, FINANCIAL_CENTRE: c.city, COUNTRY_CODE: c.country, TIME_ZONE: c.zone, WEEKEND_DAYS: 'SAT,SUN', IS_ACTIVE: true })),
      CC_HOLIDAY: (Object.keys(CALENDARS) as CalendarId[]).flatMap((CALENDAR_ID) => years.flatMap((year) => holidaysOf(CALENDAR_ID, year).map(([HOLIDAY_DATE, HOLIDAY_NAME]) => ({
        HOLIDAY_ID: `${CALENDAR_ID} ${HOLIDAY_DATE}`, CALENDAR_ID, HOLIDAY_DATE, HOLIDAY_YEAR: year, HOLIDAY_NAME, IS_OBSERVED: true, IS_HALF_DAY: false,
      })))),
    };
  }
}
