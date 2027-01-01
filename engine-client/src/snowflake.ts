// SNOWFLAKE'S SQL API, BY WHICH A PAGE RUNS A PLAN ON AN ACCOUNT (docs/designs/2026-12-26-query-from-anywhere.md): the plan's
// statements sent whole by the person signed in there, waited for until they have ended or are stopped, and the last one's
// answer read part by part, each value by the type Snowflake gives its column. One request, since what a plan sets or makes
// for its session lives as long as that request. A run module: it is handed a plan and asks no planner.

import type { OneRequest, WholeStatement } from './plan-runner.ts';
import type { PlanText } from './planned-sql.ts';
import { failure } from './raised.ts';
import { refusedWith } from './refusals.ts';
import type { Scalar } from './result.ts';
import { sending } from './run-frame.ts';
import type { SignInAsked, SnowflakePerson } from './snowflake-person.ts';
import { dayText, exactInteger, timestampText, timeText } from './values.ts';

/** How many tokens one request is tried with. */
const TRIES = 3;

/** An account as the model's connection names it (ConnectionSpecification.Snowflake). */
interface Account {
  readonly accountName: string; readonly region?: string; readonly cloudType?: string; readonly accountType?: string; readonly organization?: string;
  readonly databaseName: string; readonly warehouseName: string; readonly role?: string;
}

/** What Snowflake's SQL API says of a request: what it answers, or why not. */
interface Said {
  readonly message: string;
  readonly code?: string;
  readonly statementHandle?: string;
  readonly statementHandles?: readonly string[];
  readonly data?: readonly (readonly (string | null)[])[];
  readonly resultSetMetaData?: { readonly rowType: readonly SnowflakeColumn[]; readonly partitionInfo: readonly unknown[] };
}

/** An answer's column as Snowflake describes it: its type, and the digits after a number's point. */
export interface SnowflakeColumn { readonly name: string; readonly type: string; readonly scale: number | null }

/** A request's answer: its status, and what it says. */
interface Answer { readonly status: number; readonly said: Said }

/** How long it is waited before it is asked again, in milliseconds: each wait a fifth of the time it has then taken. */
const FIRST_WAIT = 100;
const longer = (wait: number): number => Math.min(wait * 1.25, 5000);

/** The codes of a statement that ended because it was asked to, and of one that ended well. */
const STOPPED = '000604';
const WELL = '090001';

/** What one request runs; `once` where it holds what is sent once and no more, a file's text. */
export type SnowflakeAsk = OneRequest & { readonly once?: true };

/** The rows that `plan` answers, a part at a time as Snowflake hands them over, each cell as a page has a value (values.ts).
 *  Stopped by `signal`, it has Snowflake stop what runs, and is answered as ever where that had ended by then. `lost` words
 *  its failure where how it ended cannot be learnt. */
export async function* snowflakeRows(on: SnowflakePerson, plan: SnowflakeAsk, lost: (why: string, cause?: unknown) => Error,
  signal?: AbortSignal): AsyncGenerator<Scalar[][]> {
  const account = plan.connection.specification as Account;
  const at = address(plan.connection.name, account);
  const api = `https://${at}/api/v2/statements`;
  const fetch = on.fetch ?? globalThis.fetch;
  // whether Snowflake may have it: it then runs whether it is asked after or not
  let sent = false;
  const ask = async (method: 'GET' | 'POST', path: string, body?: object, until?: AbortSignal): Promise<Answer> => {
    let no: { readonly refused: NonNullable<SignInAsked['refused']>; readonly answer: Answer } | undefined;
    for (let tries = 1; ; tries++) {
      const before = sent;
      try {
        const { token, kind } = await on.signIn({ account: at, ...(no && { refused: no.refused }) });
        if (token === no?.refused.token) return no.answer;
        until?.throwIfAborted();
        sent = true;
        // the person's token goes to the account's address alone
        const answer = await fetch(api + path, { method, redirect: 'error',
          headers: { Authorization: `Bearer ${token}`, 'X-Snowflake-Authorization-Token-Type': kind, Accept: 'application/json', 'Content-Type': 'application/json' },
          ...(body === undefined ? {} : { body: JSON.stringify(body) }), ...(until && { signal: until }) });
        const said = { message: `Snowflake answered ${answer.status}`, ...inJson(await answer.text()) };
        if (answer.status !== 401 || tries === TRIES) return { status: answer.status, said };
        // a token it takes no more: it ran nothing for it
        sent = before;
        no = { refused: { token, why: said.message }, answer: { status: answer.status, said } };
      } catch (e) {
        throw sent ? lost(e instanceof Error ? e.message : String(e), e) : e;
      }
    }
  };
  // the person's stop, until Snowflake has taken it
  let stop = signal;
  // what it says once it has ended, its failure thrown; nothing while it runs
  const outcome = ({ status, said }: Answer): Said | undefined => {
    // 429 is not done yet either: it was asked too often
    if (status === 202 || status === 429) return undefined;
    // a request asked again says its failure in an answer of 200
    if (status === 422 || status === 408 || (status === 200 && said.code !== undefined && said.code !== WELL)) {
      if (said.code === STOPPED) signal?.throwIfAborted();
      throw refused(said, plan.statements);
    }
    if (status !== 200) throw lost(said.message);
    return said;
  };
  const ended = async (handle: string | undefined, part = ''): Promise<Said> => {
    if (handle === undefined) throw lost('Snowflake named no statement to ask after');
    for (let wait = FIRST_WAIT; ; wait = longer(wait)) {
      // turned away, it is asked for again, unless it has ended by then
      if (stop?.aborted && (await ask('POST', `/${handle}/cancel`, {})).status < 300) stop = undefined;
      const said = outcome(await ask('GET', `/${handle}${part}`));
      if (said !== undefined) return said;
      await rest(wait, stop?.aborted ? undefined : stop);
    }
  };
  const request = { statement: together(plan.statements), database: named(account.databaseName), warehouse: named(account.warehouseName),
    ...(account.role === undefined ? {} : { role: named(account.role) }), parameters: { MULTI_STATEMENT_COUNT: '0', ...plan.settings },
    ...(plan.values && { bindings: Object.fromEntries(plan.values.map((value, i) => [i + 1, { type: 'TEXT', value }])) }) };
  const id = ownId();
  signal?.throwIfAborted();
  sending("Snowflake's SQL API");
  let taken: Answer | undefined;
  try {
    // Snowflake answers once it has ended, or names it after 45 seconds; and one with a text, which is not asked for by the
    // same request again, as soon as it has it, so that it is stopped and waited for as any other
    taken = await ask('POST', `?requestId=${id}${plan.once ? '&async=true' : ''}`, request, signal);
  } catch (e) {
    if (plan.once) signal?.throwIfAborted();
    if (!sent || plan.once) throw e;
  }
  if (taken !== undefined && taken.status >= 300 && taken.status < 500) throw refused(taken.said, plan.statements);
  // stopped or cut off before then: the same request again is not run again, and names what the first one runs, of which a
  // refusal of this one says nothing
  for (let wait = FIRST_WAIT; taken === undefined; wait = longer(wait)) {
    const again = await ask('POST', `?requestId=${id}&retry=true&async=true`, request);
    if (again.status === 429) await rest(wait, undefined);
    else taken = again;
  }
  const whole = outcome(taken) ?? await ended(taken.said.statementHandle);
  stop = undefined;
  // of several statements, the last one's rows
  const last = whole.statementHandles?.at(-1);
  const first = last === undefined ? whole : await ended(last);
  const described = first.resultSetMetaData;
  const read = described?.rowType.map(readerOf);
  const rows = ({ data }: Said): Scalar[][] => {
    if (data === undefined || read === undefined) throw lost('Snowflake said that it has ended, and answered no rows');
    return data.map((row) => row.map((text, i) => (text === null ? null : read[i]!(text))));
  };
  yield rows(first);
  for (let part = 1; part < described!.partitionInfo.length; part++) {
    signal?.throwIfAborted();
    yield rows(await ended(last ?? whole.statementHandle ?? taken.said.statementHandle, `?partition=${part}`));
  }
}

/** An answer's JSON; none where it is a page of whatever stands before Snowflake. */
function inJson(text: string): Partial<Said> {
  try {
    return JSON.parse(text) as Partial<Said>;
  } catch {
    return {};
  }
}

/** A name that nothing else has, a UUID, made where a page on plain http makes one too. */
export function ownId(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6]! & 0x0f) | 0x40;
  bytes[8] = (bytes[8]! & 0x3f) | 0x80;
  return Array.from(bytes, (b, i) => ([4, 6, 8, 10].includes(i) ? '-' : '') + b.toString(16).padStart(2, '0')).join('');
}

/** The statements as the one text a request takes. */
function together(statements: readonly WholeStatement[]): string {
  return statements.map((s) => s.sql).join('\n;\n');
}

/** What Snowflake puts before the words of a statement that failed in a procedure, or in one that a procedure runs. */
const CALLED = /^(?:Uncaught exception of type 'STATEMENT_ERROR' on line \d+ at position \d+ : )+/;

/** A request's failure: Snowflake's own words of the statement that failed, without those of what ran it around them: a
 *  procedure; or its splitter, where it is one of several, which name the line of the text it begins on; a raise of lite's by
 *  that statement's own sites. The splitter gives its own number in place of that statement's. */
function refused({ message, code }: Said, statements: readonly WholeStatement[]): Error {
  if (statements.length === 1) {
    // its number, which it writes with six digits
    return failure(message.replace(CALLED, ''), statements[0]!.sql, {}, statements[0]!.sites, code?.replace(/^0+/, ''));
  }
  const [, line, words] = /^JavaScript execution error: .*? \(at line (\d+), position \d+\)\.\n(.*) in SYSTEM\$MULTISTMT at '/s.exec(message) ?? [];
  let begins = 1;
  const failed = statements.find((s) => {
    const here = begins === Number(line);
    begins += s.sql.split('\n').length + 1;
    return here;
  });
  return failure(words ?? message, failed?.sql ?? together(statements), {}, failed?.sites ?? [], refusedWith(words ?? message));
}

/** Some milliseconds, fewer where `signal` ends them. */
function rest(ms: number, signal: AbortSignal | undefined): Promise<void> {
  return new Promise((done) => {
    const end = (): void => {
      clearTimeout(timer);
      signal?.removeEventListener('abort', end);
      done();
    };
    const timer = setTimeout(end, signal?.aborted ? 0 : ms);
    signal?.addEventListener('abort', end);
  });
}

/** The address of the Snowflake account that `plan` runs on, which a person signs in to; none where it runs on none. */
export function accountIn(plan: PlanText): string | undefined {
  const find = (said: unknown): string | undefined => {
    if (typeof said !== 'object' || said === null) return undefined;
    const { databaseType, name, specification } = said as { readonly databaseType?: unknown; readonly name?: string; readonly specification?: Account };
    if (databaseType === 'Snowflake' && specification !== undefined) return address(String(name), specification);
    for (const inside of Object.values(said)) {
      const its = find(inside);
      if (its !== undefined) return its;
    }
    return undefined;
  };
  return find(JSON.parse(plan));
}

/** The account's own address, its parts put together as Java's runner puts them (exec.SnowflakeConnector). The person's
 *  token goes there, so each part is a name and nothing that would make it another site's. */
function address(connection: string, a: Account): string {
  if (a.accountType !== undefined && a.accountType !== 'VPS' && a.accountType !== 'MultiTenant') {
    throw new Error(`connection '${connection}' names the account type ${a.accountType}: Snowflake's are VPS and MultiTenant`);
  }
  const parts = a.accountType === 'VPS' ? [a.accountName, a.organization, a.region, a.cloudType, 'privatelink']
    : a.accountType === 'MultiTenant' ? [a.accountName, a.region, 'privatelink'] : [a.accountName, a.region, a.cloudType];
  const said = parts.filter((p) => p !== undefined);
  const other = said.find((p) => !/^[\w-]+(\.[\w-]+)*$/.test(p));
  if (other !== undefined) throw new Error(`'${other}' is no part of a Snowflake account's address`);
  return [...said, 'snowflakecomputing.com'].join('.');
}

/** A name as the model writes it, which the API takes in its own case alone: in capitals unless in quotes, as Snowflake reads
 *  one everywhere else. */
function named(name: string): string {
  return /^".*"$/s.test(name) ? name.slice(1, -1).replaceAll('""', '"') : name.toUpperCase();
}

const BOOLEANS = new Map([['true', true], ['1', true], ['false', false], ['0', false]]);

/** How a column's values are read, which the API writes each as a text by the column's own type. */
function readerOf({ type, scale }: SnowflakeColumn): (text: string) => Scalar {
  const read = READ[type.toLowerCase()];
  if (read === undefined) throw new Error(`Snowflake answers a ${type}, which a page does not read`);
  return read(scale);
}

const asWritten = (text: string): string => text;
const instant = (text: string): string => timestampText(micros(text));

const READ: Readonly<Record<string, (scale: number | null) => (text: string) => Scalar>> = {
  // a whole number where its column has no digits after the point, as DuckDB's decimals are read
  fixed: (scale) => (scale === 0 ? (text) => exactInteger(BigInt(text)) : asWritten),
  real: () => (text) => (text === 'inf' ? Infinity : text === '-inf' ? -Infinity : Number(text)),
  // a word where a query answers it, a digit where a script does
  boolean: () => (text) => BOOLEANS.get(text) ?? unread(text, 'Boolean'),
  text: () => asWritten,
  date: () => (text) => dayText(Number(text)),
  time: () => (text) => timeText(micros(text)),
  timestamp_ntz: () => instant,
  timestamp_ltz: () => instant,
  // the instant, then its zone's minutes
  timestamp_tz: () => (text) => instant(text.split(' ')[0]!),
  variant: () => asWritten,
  object: () => asWritten,
  array: () => asWritten,
};

/** A count of seconds and its fraction, as the API writes a time and a date-time, in microseconds: any digits past those
 *  dropped, before 1970 too. */
function micros(text: string): bigint {
  const [, sign, seconds, fraction = ''] = /^(-?)(\d+)(?:\.(\d{1,9}))?$/.exec(text) ?? unread(text, 'time');
  const nanos = BigInt(`${sign}${seconds}${fraction.padEnd(9, '0')}`);
  return (nanos - ((nanos % 1000n) + 1000n) % 1000n) / 1000n;
}

function unread(text: string, what: string): never {
  throw new Error(`Snowflake answered '${text}' for a ${what}`);
}
