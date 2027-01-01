// WHEN EACH MARKET IS CLOSED: the weekday holidays of the three calendars the desk's swaps pay on, by their published
// rules -- euro payments (TARGET), US government bonds (USNY) and London banks (GBLO) -- and the dates a swap is dealt
// by. A day is its number since 1970-01-01, as everywhere in the simulated markets (market-sim/format.ts).

import { dayAt } from '../market-sim/format.ts';

export type CalendarId = 'TARGET' | 'USNY' | 'GBLO';

export const CALENDARS: Readonly<Record<CalendarId, { readonly name: string; readonly city: string; readonly country: string; readonly zone: string }>> = {
  TARGET: { name: 'Euro payments', city: 'Frankfurt', country: 'EU', zone: 'Europe/Berlin' },
  USNY: { name: 'US government bonds', city: 'New York', country: 'US', zone: 'America/New_York' },
  GBLO: { name: 'London banks', city: 'London', country: 'GB', zone: 'Europe/London' },
};

/** A day's weekday, Sunday 0 to Saturday 6. */
const weekday = (day: number): number => (day + 4) % 7;
const isWeekend = (day: number): boolean => weekday(day) % 6 === 0;

/** The year's `n`th `on` (a weekday) of a month, or its last (`n` 0). */
function nth(year: number, month: number, on: number, n: number): number {
  const from = n === 0 ? dayAt(year, month + 1, 1) - 7 : dayAt(year, month, 1) + (n - 1) * 7;
  return from + (on - weekday(from) + 7) % 7;
}

/** Easter Sunday (the Gregorian rule, Butcher's). */
function easter(year: number): number {
  const a = year % 19;
  const b = Math.floor(year / 100);
  const c = year % 100;
  const h = (19 * a + b - Math.floor(b / 4) - Math.floor((b - Math.floor((b + 8) / 25) + 1) / 3) + 15) % 30;
  const l = (32 + 2 * (b % 4) + 2 * Math.floor(c / 4) - h - c % 4) % 7;
  const n = h + l - 7 * Math.floor((a + 11 * h + 22 * l) / 451) + 114;
  return dayAt(year, Math.floor(n / 31), n % 31 + 1);
}

/** A holiday kept on the Monday after a Sunday, and on the Friday before a Saturday where `friday` says so. */
const kept = (day: number, friday: boolean): number => (weekday(day) === 0 ? day + 1 : weekday(day) === 6 && friday ? day - 1 : day);

const MONDAY = 1;

/** A calendar's weekday holidays in a year, each with its name. */
export function holidaysOf(calendar: CalendarId, year: number): readonly (readonly [day: number, name: string])[] {
  const at = (month: number, date: number): number => dayAt(year, month, date);
  const goodFriday = easter(year) - 2;
  const all: (readonly [number, string])[] = calendar === 'TARGET' ? [
    [at(1, 1), 'New Year'], [goodFriday, 'Good Friday'], [goodFriday + 3, 'Easter Monday'], [at(5, 1), 'Labour Day'],
    [at(12, 25), 'Christmas'], [at(12, 26), 'The day after Christmas'],
  ] : calendar === 'USNY' ? [
    [kept(at(1, 1), false), 'New Year'], [nth(year, 1, MONDAY, 3), 'Martin Luther King'], [nth(year, 2, MONDAY, 3), 'Presidents\' Day'],
    // the market opens on a Good Friday that is the month's first, when the jobs report comes out
    ...(goodFriday - dayAt(year, 4, 1) < 7 && goodFriday >= dayAt(year, 4, 1) ? [] : [[goodFriday, 'Good Friday'] as const]),
    [nth(year, 5, MONDAY, 0), 'Memorial Day'], [kept(at(6, 19), true), 'Juneteenth'], [kept(at(7, 4), true), 'Independence Day'],
    [nth(year, 9, MONDAY, 1), 'Labor Day'], [nth(year, 10, MONDAY, 2), 'Columbus Day'], [kept(at(11, 11), false), 'Veterans Day'],
    [nth(year, 11, 4, 4), 'Thanksgiving'], [kept(at(12, 25), true), 'Christmas'],
  ] : [
    [isWeekend(at(1, 1)) ? nth(year, 1, MONDAY, 1) : at(1, 1), 'New Year'], [goodFriday, 'Good Friday'], [goodFriday + 3, 'Easter Monday'],
    [nth(year, 5, MONDAY, 1), 'Early May'], [nth(year, 5, MONDAY, 0), 'Spring'], [nth(year, 8, MONDAY, 0), 'Summer'],
    [isWeekend(at(12, 25)) ? at(12, 27) : at(12, 25), 'Christmas'],
    [isWeekend(at(12, 26)) ? at(12, 28) : at(12, 26), 'Boxing Day'],
  ];
  return all.filter(([day]) => !isWeekend(day)).sort(([a], [b]) => a - b);
}

/** Whether a calendar is open on a day, its holidays worked out a year at a time as they are asked for. */
const closed = new Map<string, ReadonlySet<number>>();
export function isOpen(calendar: CalendarId, day: number): boolean {
  if (isWeekend(day)) return false;
  const year = new Date(day * 86_400_000).getUTCFullYear();
  const key = `${calendar} ${year}`;
  let days = closed.get(key);
  if (days === undefined) closed.set(key, days = new Set(holidaysOf(calendar, year).map(([d]) => d)));
  return !days.has(day);
}

/** The calendar's open day at `day`, else the next (`step` 1) or the last before (-1). */
export function openFrom(calendar: CalendarId, day: number, step: 1 | -1): number {
  let d = day;
  while (!isOpen(calendar, d)) d += step;
  return d;
}

/** `n` open days after `day`. */
export function openAfter(calendar: CalendarId, day: number, n: number): number {
  let d = day;
  for (let i = 0; i < n; i++) d = openFrom(calendar, d + 1, 1);
  return d;
}

/** The same date `months` later (earlier, below 0), or its month's last day where the month is shorter. */
export function monthsAfter(day: number, months: number): number {
  const at = new Date(day * 86_400_000);
  const first = dayAt(at.getUTCFullYear(), at.getUTCMonth() + 1 + months, 1);
  const last = dayAt(at.getUTCFullYear(), at.getUTCMonth() + 2 + months, 1) - 1;
  return Math.min(first + at.getUTCDate() - 1, last);
}
