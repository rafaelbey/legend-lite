// THE PLAN RUNNER, a host's (docs/WRITES_DESIGN_2026_10_18.md leg 7; docs/DATACUBE_FLOW_MODE_2026_10_24.md M6, an Output
// into a table): an execution plan -- PlanJson's text, version 22, as legend-lite's planner writes it -- run on a host's own
// database, for a host that runs its SQL itself: the tab (DuckDB-WASM) and Python's headless DataCube (its DuckDB). The
// rules are Java's PlanRunner's (core/.../exec/PlanRunner.java), for the plans a host's program makes: a SEQUENCE of
// steps in one transaction -- each `update` run for the change it makes, its count kept where a later step binds it
// (`#count`), each `check` run for what its database may raise and its rows dropped, the one `tdsResult` read once the
// transaction has committed -- or a `tdsResult` alone. Every value is the database's: its counts, its rows. The answer
// is TYPED rows (the result boundary program, 2026-10-27: a plan names no output format), and this runner writes them
// as lite's JSON rows, one object per row keyed by the plan's column names, for the cells a host's write answers (a
// count, a text, a boolean); a richer answer is the planner's to write (executeAnswer), refused here by name. What a
// host's program never plans is refused by name, never run some other way: a step of another database or of several.
//
// THE LOADS (B3, 2026-11-11, docs/TOTAL_WALL_START_HERE_2026_11_11.md §5.2: "the hosts run the plan's loads"): a plan's
// target may name loads -- a connection's declared test data, a project's Data -- in the plan's load section, by
// identity. The host makes a database for such a target (its session source: never its own tables) and `establish`es it
// there once, its ONCE and PER_ACQUISITION loads run in one transaction, each content blob's bytes checked against the
// digest its load names; runPlan then runs the plan on that session (`established`). (A plan's release and a target's
// AT_RELEASE loads went with the data: session tables they dropped, the JSON pass, 2026-11-11; this runner's release
// with them, B3's follow-up.) A file's load names a HOST's own file (a person's upload, Studio's put): the host's store
// (HostFiles) says what its database reads it by and that its bytes are the reference's, and the statement's ? is
// bound to it -- never a path in a statement's text (B3: uploads and file puts as planned loads). A remote file's mount
// (B3's Q3) is a load whose `bound` steps bind what the host holds BY NAME (HostSecrets: a key's field, a bearer URL),
// the plan holding no value; its CONNECTION-reach steps (a session variable) are handed back for the host to replay on
// every connection it opens (ConnectionSettings).
//
// PURE: no DOM, no planner; a host gives its session.

import { boundValues, type Bind, type HostSecrets, type KeptSetting } from './connection-settings.ts';
import { familyOf, isBoolean, parameterKind } from './types.ts';
import { payloadValue, statementParams } from './plan-params.ts';
import type { Receipt } from './receipt.ts';
import { fromPlan, type PlannedSql, type PlanText } from './planned-sql.ts';
import { declareSites, type Site } from './declared-raises.ts';
import { inRun } from './run-frame.ts';
import type { ParameterValue, PlanValue } from './requests.ts';
export type { ParameterValue, PlanValue } from './requests.ts';

/** A value bound into a statement's `?`. */

/**
 * A RUN'S PARAMETER VALUE, as its caller hands it (2026-11-17, the edge program's HOST stream; the orchestrator's Q2
 * ruling, "bind at RUN, not at planning": a plan declares its parameters and their typed placeholders, its values come
 * when it runs -- the TS twin of Java's exec/PlanParameters). By the parameter's declared Pure type: an Integer a whole
 * number in the 64-bit range -- a safe integer, or a bigint (lite's API v1 spec §4, 2026-11-17: an unsafe number is
 * refused by name, its digits already lost) -- a Float a finite number, a Decimal its plain digits as text, a Number either, a Boolean a
 * boolean, a String a string, a StrictDate its text `YYYY-MM-DD`, a DateTime its ISO 8601 text in UTC
 * (`YYYY-MM-DDTHH:MM[:SS[.fffffffff]]`, a trailing `Z` allowed), a Date either of those two, an enumeration's value its
 * name; a collection an array; none (null, or an empty array) for no value.
 */

/** A parameter as the plan declares it (PlanJson parameterJson). */
interface DeclaredParameter {
  readonly name: string;
  readonly type: string;
  readonly multiplicity: { readonly lower: number; readonly upper?: number };
  readonly enumValues: readonly string[];
}

/** A plan's parameter declaration as its version writes it (PlanJson.parameterJson: a name, a Pure type, a multiplicity
 *  whose upper bound is absent for none, an enumeration's names) -- any other refused by name, never read loosely. */
function declaredParameter(d: unknown): DeclaredParameter {
  const p = d !== null && typeof d === 'object' ? d as Readonly<Record<string, unknown>> : {};
  const m = p['multiplicity'] !== null && typeof p['multiplicity'] === 'object' ? p['multiplicity'] as Readonly<Record<string, unknown>> : undefined;
  const enumValues = p['enumValues'];
  if (typeof p['name'] !== 'string' || typeof p['type'] !== 'string' || m === undefined || typeof m['lower'] !== 'number'
    || !(m['upper'] === undefined || typeof m['upper'] === 'number')
    || !Array.isArray(enumValues) || !enumValues.every((v) => typeof v === 'string')) {
    throw new PlanRefusal(`a plan parameter declared without its name, type, multiplicity and enumeration's values: ${JSON.stringify(d)}`);
  }
  const upper = m['upper'];
  return {
    name: p['name'], type: p['type'], enumValues: enumValues as readonly string[],
    multiplicity: typeof upper === 'number' ? { lower: m['lower'], upper } : { lower: m['lower'] },
  };
}

/** The parameters a plan declares; none where it takes none. */
function declarations(parameters: unknown): DeclaredParameter[] {
  if (!Array.isArray(parameters)) throw new PlanRefusal('a plan whose parameters are not a list is not of this version');
  return parameters.map(declaredParameter);
}

/** One parameter's checked value: one, a list's values, or none. */
type CheckedParameter =
  | { readonly _type: 'one'; readonly value: CheckedValue }
  | { readonly _type: 'many'; readonly values: readonly CheckedValue[] }
  | { readonly _type: 'none' };
type CheckedValue = string | number | bigint | boolean;

/** A refusal of a run's parameter values: every problem named at once, nothing run. */
export class ParameterRefusal extends Error {
  override readonly name = 'ParameterRefusal';
}

/** `m` as written beside a type: `1`, `0..1`, `*`, `1..*`. */
function multiplicityText(m: DeclaredParameter['multiplicity']): string {
  if (m.upper === undefined) return m.lower === 0 ? '*' : `${m.lower}..*`;
  return m.lower === m.upper ? String(m.lower) : `${m.lower}..${m.upper}`;
}

/**
 * `values` checked against `declared` and converted for binding, by name -- Java's PlanParameters.check, its rules
 * mirrored: a required parameter given no value, and a value its parameter does not take, are each named, all at once
 * (lite's words: "no value for the parameter(s) ..."); a value for no declared parameter is ignored.
 */
export function checkParameters(declared: readonly DeclaredParameter[], values: Readonly<Record<string, ParameterValue>>):
  ReadonlyMap<string, CheckedParameter> {
  const missing: string[] = [];
  const invalid: string[] = [];
  const out = new Map<string, CheckedParameter>();
  for (const p of declared) {
    const value = Object.hasOwn(values, p.name) ? values[p.name] : undefined;
    const typed = `${p.type}[${multiplicityText(p.multiplicity)}]`;
    if (value === undefined || value === null || (Array.isArray(value) && value.length === 0)) {
      if (p.multiplicity.lower > 0) missing.push(`${p.name}:${typed}`);
      else out.set(p.name, p.multiplicity.upper === 1 ? { _type: 'none' } : { _type: 'many', values: [] });
      continue;
    }
    const problem = checkedParameter(p, value, out);
    if (problem !== undefined) invalid.push(`parameter '${p.name}' (${typed}): ${problem}`);
  }
  const wrong = invalid.length === 0 ? undefined : `values their parameters do not take: [${invalid.join('; ')}]`;
  if (missing.length > 0) throw new ParameterRefusal(`no value for the parameter(s) ${missing.join(', ')}${wrong === undefined ? '' : `; ${wrong}`}`);
  if (wrong !== undefined) throw new ParameterRefusal(wrong);
  return out;
}

/** `value` (one value or a non-empty list) of `p` checked: its checked form put in `out`, or what is wrong with it. */
function checkedParameter(p: DeclaredParameter, value: ParameterValue, out: Map<string, CheckedParameter>): string | undefined {
  const m = p.multiplicity;
  if (m.upper === 1) {
    if (Array.isArray(value)) return `takes one value, given a list of ${value.length}`;
    const c = parameterValue(p, value as CheckedValue);
    if (typeof c === 'object') return c.refused;
    out.set(p.name, { _type: 'one', value: c });
    return undefined;
  }
  if (!Array.isArray(value)) return 'takes a list, given one value';
  const list = value as readonly (string | number | bigint | boolean | null)[];
  if (list.length < m.lower || (m.upper !== undefined && list.length > m.upper)) return `takes ${multiplicityText(m)} values, given ${list.length}`;
  const converted: CheckedValue[] = [];
  for (const v of list) {
    if (v === null) return 'a list holds no null';
    const c = parameterValue(p, v);
    if (typeof c === 'object') return c.refused;
    converted.push(c);
  }
  out.set(p.name, { _type: 'many', values: converted });
  return undefined;
}

const STRICT_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
const DATE_TIME = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?Z?$/;

/** `v` (one value, not null) of `p` as its type has it, or why it is not one `p` takes. */
function parameterValue(p: DeclaredParameter, v: CheckedValue): CheckedValue | { readonly refused: string } {
  const shown = typeof v === 'string' ? JSON.stringify(v) : typeof v === 'bigint' ? `${v}n` : String(v);
  const notA = (expected: string) => ({ refused: `given ${shown} (${typeof v}): ${expected}` });
  if (p.enumValues.length > 0) {
    return typeof v === 'string' && p.enumValues.includes(v) ? v : { refused: `${shown} is not a value of ${p.type} [${p.enumValues.join(', ')}]` };
  }
  // an Integer in the 64-bit range: a safe number, or a bigint (spec §4); a whole number past 2^53 given as a number has
  // already lost its digits, so it is refused by name, never bound as the nearest double
  const integer = (): CheckedValue | { readonly refused: string } => (typeof v === 'number' && Number.isSafeInteger(v) ? v
    : typeof v === 'bigint' ? (v >= -(2n ** 63n) && v < 2n ** 63n ? v : { refused: `${shown} is beyond the 64-bit range an Integer holds` })
      : typeof v === 'number' && Number.isInteger(v) ? { refused: `${shown} is a whole number past 2^53, which a number cannot hold exactly: give it as a bigint` }
        : notA('an Integer is a whole number: a safe integer, or a bigint'));
  const float = (): CheckedValue | { readonly refused: string } => (typeof v !== 'number' ? notA('a Float is a number')
    : Number.isFinite(v) ? v : { refused: `${shown} is not finite: no SQL literal stands for it` });
  const decimal = (): CheckedValue | { readonly refused: string } => (typeof v === 'string' && /^-?\d+(\.\d+)?$/.test(v) ? v
    : notA('a Decimal is its plain digits as text'));
  const strictDate = (): CheckedValue | { readonly refused: string } | undefined => {
    const d = typeof v === 'string' ? STRICT_DATE.exec(v) : null;
    if (d === null) return undefined;
    const year = Number(d[1]);
    return year >= 1 && year <= 9999 ? v : { refused: `${v} is outside the years 1 to 9999: no date text a database reads stands for it` };
  };
  const dateTime = (): CheckedValue | { readonly refused: string } | undefined => {
    const t = typeof v === 'string' ? DATE_TIME.exec(v) : null;
    if (t === null) return undefined;
    const year = Number(t[1]);
    if (year < 1 || year > 9999) return { refused: `${v} is outside the years 1 to 9999: no date-time text a database reads stands for it` };
    // the text its cast reads, every digit to the nanosecond, as Java's runner writes it (PlanRunner.dateTimeText)
    return `${t[1]}-${t[2]}-${t[3]} ${t[4]}:${t[5]}:${t[6] ?? '00'}.${(t[7] ?? '').padEnd(9, '0')}`;
  };
  // the declared type's kind, read by the one reader of a type's name (types.ts parameterKind)
  switch (parameterKind(p.type)) {
    case 'integer': return integer();
    case 'float': return float();
    case 'decimal': return decimal();
    case 'number': return typeof v === 'bigint' ? integer() : typeof v === 'number' ? (Number.isSafeInteger(v) ? v : float()) : decimal();
    case 'boolean': return typeof v === 'boolean' ? v : notA('a Boolean is a boolean');
    case 'string': return typeof v === 'string' ? v : notA('a String is a string');
    case 'day': return strictDate() ?? notA('a StrictDate is its text YYYY-MM-DD');
    case 'instant': return dateTime() ?? notA('a DateTime is its ISO 8601 text in UTC, YYYY-MM-DDTHH:MM[:SS[.fffffffff]]');
    case 'date': return strictDate() ?? dateTime() ?? notA('a Date is a StrictDate\'s or a DateTime\'s text');
    case undefined: return { refused: `a ${p.type} value is not bound by a plan` };
  }
}

// a host's held values and the settings a load makes on a connection: a module of their own, so a page that keeps them
// (the tab's duckdb-tab.ts) carries this runner only once it runs a plan (B3's Q3)
export { ConnectionSettings, replaySettings, type Bind, type HostSecrets, type KeptSetting } from './connection-settings.ts';

/**
 * Where a plan runs: a host's own database, one statement at a time. Its transactions are the plan's: the statements
 * its target carries (`transaction`), sent here as every other statement -- never asked of the planner at run (the
 * re-audit's S8, 2026-11-12: until then a host's session asked for them, and a run never plans, G4).
 */
export interface PlanSession {
  /** The database's type, as the planner names it (`DuckDB`): a plan's steps must be of it. */
  readonly databaseType: string;
  /** Each statement goes by itself, to a session that its server has set up (lite's warehouse): a target's session statements
   *  are not sent, and a plan of several statements that need one session is refused by name. */
  readonly alone?: boolean;
  /** A statement run with its `?`s bound in order: its rows, each its values by column. `sites`: what its raises mean in
   *  its own plan, for a text that another plan means otherwise (two loads' check, each of its own dataset). */
  run(sql: PlannedSql, params: readonly PlanValue[], sites?: readonly Site[]): Promise<readonly (readonly unknown[])[]>;
}

interface Slot { readonly parameter: string; readonly binding: { readonly _type: string; readonly digest?: string; readonly fraction?: number } }
interface Sql {
  readonly statement: string; readonly slots: readonly Slot[]; readonly regions?: readonly Region[]; readonly target: unknown; readonly stamp?: string;
  /** The payloads its slots bind, by digest (the JSON pass): the plan's own data. */
  readonly content?: Readonly<Record<string, string>>;
  readonly sites?: readonly Site[];
  /** Where a session that nothing set up answers it the same: the settings a request gives beside it, by name. */
  readonly alone?: Readonly<Record<string, string>>;
  /** The same with each value it takes named once, and read of the text that it is handed over as. */
  readonly named?: { readonly statement: string; readonly values: readonly NamedValue[]; readonly regions?: readonly Region[] };
}

/** A value of a statement that names each once: a parameter's or an earlier step's count (`perKey`: only a pivot's columns read
 *  it; `typed`: its type is handed over with it), every key's text in one cell, or the query's own rows. */
type NamedValue =
  | { readonly _type: 'parameter'; readonly name: string; readonly perKey?: boolean; readonly typed?: boolean }
  | { readonly _type: 'keys'; readonly cell: number }
  | { readonly _type: 'payload'; readonly digest: string };

/** The execution plan's format this runner reads (core/.../executionplan/PlanJson.java VERSION): 18 since 2026-10-29
 *  (the result boundary program: a plan's answer is a `tdsResult` of typed columns, never a text result of a format;
 *  the written-precision fact on a column since S1.4) -- `update`, `check` and `sequence` as version 5 wrote them; a
 *  statement's per-key regions and a key's cell (a dynamic pivot's probe plan) are no write's. */
// 19 since 2026-10-29: the LITERAL slot word retired (track L's L2; core's PlanJson.VERSION is the one owner)
// 20 since 2026-10-30: the verdicts node (a run of asserts as one step: the planner-driver seam program's S1b) -- a
// program's step, which this runner refuses by name as any step that is not an update, a check or a typed result
// 21 since 2026-10-30: a verdict's constant side says whether the compiler folded its cells (S2f) -- inside the verdicts
// node this runner refuses, so nothing here reads it
// 22 since 2026-10-31: a keyed result's key source and a verdict's keyed wrapper (the seam program's S3c)
// 23 since 2026-10-31: the constant node (a value the program wrote, answered with nothing sent: the test-is-the-product
// plan's M2) -- its one column's cells as text, a String's or a Boolean's, written as the typed result's would be
// 24 since 2026-10-31: an effect's script, the setup node (a program's seed step) and a verdict group's savepoint (the
// test-is-the-product plan's M3) -- an effect and a seed step are refused by name, as any step that is not an update, a
// check, a typed result or a constant
// 25 since 2026-11-01: a verdict carries no wantEqual -- inside the verdicts node this runner refuses
// 26 since 2026-11-01: a target's database may be the graph's system database -- a database this runner does not hold
// 27 since 2026-11-08: the verdict group and the branch leave for the test plan's own format -- nodes this runner refused
// 28 since 2026-11-08: the system database names its store by its content's key -- as 26
// 29 since 2026-11-08: a declared or platform database carries its project's identity (`project`) -- a server's
// project database, which only the server's plans name; a host runs on its own session and reads none of it
// 30 since 2026-11-09: whether the plan writes (`writes`: where Java's run sends it) and a project's refusal
// (`refused`) -- this runner runs every step on the host's one session, a write in its transaction, so it reads neither
// 31 since 2026-11-09: the setup node is the load node (identity, cadence) and a load step may be a file by its data
// reference (docs/DATA_IN_THE_PLAN_2026_11_09.md L1) -- a load node is refused by name, as the setup node was, and a
// target's setup steps are refused whatever their kind (below)
// 32 since 2026-11-09: a data reference's format is the declared format, an object, and a file's one delivery is the
// streamed one (L2) -- read by none of this runner's steps: a load node is refused by name, as at 31; a target's
// setup is its `loads` (identities into the plan's `loads` section): a target naming any is refused, as its setup was
// 33 since 2026-11-09: a load may be PER_TRANSACTION (a model's registration in the system catalog, L4b) and a system
// database's target names the catalog's ONCE load -- read by none of this runner's steps: a load node, and a target
// naming any load, are refused by name, as at 32
// 34 since 2026-11-10: a file's delivery is the database's reading of it (reads) -- a load is refused by name, as at 33
// 35 since 2026-11-10: a file's delivery may be the runner's streamed cells (streamed) -- a load is refused by name, as at 34
// 36 since 2026-11-10: a slot may bind a live source's location (source), the runner binding the path its admission
// allows -- refused by name here: a host's runner admits no source
// 37 since 2026-11-10: a load may read the model's text from its bundle (content; a rows reference) -- a load is
// refused by name here, as at 36
// 38 since 2026-11-10: the model's data is a load step of statements (a CONTENT blob of SQL statements); the rows
// step and format are gone -- a load is refused by name here, as at 37 (until B3)
// 39 since 2026-11-10: a file's load is the database's reading of it alone (the streamed delivery gone) -- a load is
// refused by name here, as at 38
// 40 since 2026-11-10: a load's statements step names the data it loads (of) -- a load is refused by name here, as at 39
// 41 since 2026-11-10: a date bound as its text carries no digit count (asText is {}) -- still refused by name here
// 42 since 2026-11-10: a column's store type is an object (plain/sized/scaled), which this runner does not read
// 43 since 2026-11-11: a list's array binding of dates carries the digits its database keeps of an element
// (fraction) -- a slot this runner binds no list for
// 44 since 2026-11-11: a sourceUrl source names its form and a load may be SOURCE (a live source's session table) --
// a load is refused by name here, as at 42
// 45 since 2026-11-11: a plan may carry its release (on, statements: its data: tables' drops, sent once the run is
// over whatever its outcome) -- refused by name here, as a load is
// 46 the same day: a slot may bind a data: payload's JSON array (payload: Snowflake's and BigQuery's delivery) -- not a
// host database's plan. B3 (2026-11-11, no new version): a target's loads and a plan's release run here where the host
// established a session for the target (establish, release); a load node of a program and a file's load stay refused
// 47 the same day (B3): a data reference may name a HOST's own file (detectedCsv, parquet, json) and a load may be
// HOST_SESSION -- a person's file read into the host's database, kept until reset (runLoad, with the host's files);
// and (B3's Q3) such a load's `bound` step, its binds the plan's own value or a value the host holds by name
// 48 since 2026-11-11 (the JSON pass, over 47 when the two merged): a payload slot names its text by its SHA-256
// (payload's digest), the text in its statement's content -- refused by name here, as at 46; and no plan carries a
// release and no load is SOURCE or AT_RELEASE (every payload bound or inline: no session table): this runner's release,
// which sent them, deleted with them (B3's follow-up, the same day)
// 49 since 2026-11-12 (the C checkpoint's SHOULD-FIX 3): a target may carry its database's settings (H2's) -- no host
// database's
// 50 since 2026-11-12 (the re-audit's S8): a target carries its database's transaction (begin, commit, rollback: DuckDB's)
// -- what this runner opens one with, around a plan's writes, a target's loads and a keyed snapshot; a plan whose
// target has none is refused by name where it needs one
// 51 since 2026-11-12 (the user's ruling: "that is a real off platform problem"): a stream step's sql is the planner's
// own plan of the snapshot's pull -- its request carries the pull (model, runtime, lambda), never the statement
// 52 since 2026-11-13 (phase D's D1.1, merged onto 51): a statement's tree may hold a raise's message as its kind and
// operands (raiseText) -- planning data this runner never reads; it sends the statement's text as written
// 53 since 2026-11-13 (E-4): every cast and case of a statement's tree names its reason
// 54 since 2026-11-15 (phase D's option (D); its number after E's, renumbered at landing): a plan carries its raises,
// each kind its statements can send to its sentence (PlanJson.raises) -- declared as the plan is read
// (declared-raises.ts), what a failure is worded from
// 55 since 2026-11-16 (the P2 checkpoint audit's S1): each statement carries its raises
// 56 since 2026-11-16 (phase D's Phase 2, raises as SITES): a statement raises a bare token LG#<n> and carries its
// `sites` (each n, kind, where, message, upstream), declared by the statement's text as the plan is read
// (declared-raises.ts), what a failure is read through
// 57 since 2026-11-17 (the host train): a column's type is its plain path (Decimal, never Decimal(10,2)); a precise
// decimal's digits are data (its column's decimal: {precision, scale})
// 58 since 2026-11-18 (K10 of the edge audit, with H9): a site carries no upstream words -- legend-pure's words are the
// compatibility edge's records, never the product plan's
// 59 since 2026-11-20 (stage B's B1, errors as records): a site carries its `operands` and no `message`, and the
// plan's `raises` is the list of the kinds its statements can send -- the tab words a raise itself (raised.ts)
// 60 since 2026-11-21 (stage B's BE, the one error model): a site carries no `where` (its facts are its operands), and
// the raise kinds whose operand was prose are replaced by kinds whose operands are facts
// 61 since 2026-11-25 (B2b S7a): no raise record carries words as data; CONSTRAINT_UNEVALUABLE went
// 62 since 2026-12-10 (the heavy-failures program's C3): the typed SQL tree's listElements source (a list literal's
// elements with their places); this runner reads a plan's statements, not its tree
// 63 since 2026-12-18 (docs/designs/2026-12-17-deephaven-statement-request.md): a statement may carry its `request`,
// the statement as a database that reads a binary protocol is sent it (Deephaven's); this runner reads none -- it runs
// a plan of its session's own database type alone, any other refused by name (checkTarget), and no session of such a
// database is a PlanSession
// 64 since 2026-12-19 (docs/designs/2026-12-18-deephaven-landing-phase-5.md, its first unit): a statement's request may
// carry `reads`, each place where a session writes the number it holds a table under that an earlier step made (a
// kept relation let), and the typed SQL tree's held source reads such a table; this runner reads neither, as 63's
// 65 since 2026-12-22 (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 2): a file's delivery may be `copies`, its
// bytes sent after a statement to a database on another machine; this runner refuses one by name
// 66 since 2026-12-24 (the same page's step 2(f)): a csv format says whether it has a header, may carry the lines it
// leaves out and its escape character, and may have no quote; this runner reads no csv format's fields
// 67 since 2026-12-24 (docs/designs/2026-12-24-graph-fetch-order.md): a JSON array's keys in the typed SQL tree are a
// statement's sort keys; this runner reads a plan's statements, not its tree
// 68 since 2026-12-25 (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 5): a load's step may be `located`, a
// file the database reads where it is: nothing is sent for it where the plan is sent whole (wholePlan), and a DuckDB, which
// reads none, refuses one by name
// 69 since 2026-12-26 (register S389): one kind's raise has two counts behind its site's token (raised.ts)
// 70 since 2026-12-26 (docs/designs/2026-12-26-query-from-anywhere.md): a statement may go alone (`alone`: wholePlan)
// 71 the same day (the same page): a file's delivery may be its `text`, the one value of a statement (wholePlan)
// 72 the same day (the same page): a statement that takes values may have each `named` once beside it (oneRequest)
// 73 the same day (the same page): a named value may be the query's own rows, and one may be handed over with its type (handed)
// 74 since 2026-12-28 (docs/designs/2026-12-27-iceberg-tables.md): a sequence may have statements sent `first`, each committed
// before its transaction begins, and others `after` it has committed, a statement others sent just `before` it, and a connection
// name the `catalogs` its tables are in, which alone has any of these; refused by name here
// 75 since 2026-12-29 (docs/designs/2026-12-29-lite-reads-a-product-as-it-is-deployed.md): a statement's site may be told by
// the `codes` its database refuses it with (raised.ts)
const PLAN_VERSION = 76;
// the version a test's stand-in plan is written at (the doors' witnesses, engine-client/test/run-frame.test.ts); the
// declaration above stays one line, as PlanVersionsAgreeTest reads it
export { PLAN_VERSION };
interface Column { readonly name: string; readonly type: string; readonly slot?: string | null }
type Step =
  | { readonly _type: 'update'; readonly sql: Sql; readonly count?: string | null }
  | { readonly _type: 'effect'; readonly sql: Sql; readonly script?: unknown }
  | { readonly _type: 'check'; readonly sql: Sql }
  | { readonly _type: 'tdsResult'; readonly shape: string; readonly columns: readonly Column[]; readonly sql: Sql }
  | { readonly _type: 'constant'; readonly columns: readonly Column[]; readonly cells: readonly (readonly (string | null)[])[] }
  | { readonly _type: 'sequence'; readonly steps: readonly Step[] }
  | LoadNode
  | { readonly _type: string };

/** A load as the plan's load section writes it (PlanJson): its identity, cadence and steps, and its content blobs by
 *  digest (inline: the plan the host's planner writes holds them). */
interface Load {
  readonly identity: string;
  readonly cadence: string;
  readonly steps: readonly LoadStep[];
  readonly content?: Readonly<Record<string, string>>;
  /** Where it loads: its database's own target (PlanJson writes it on every load). */
  readonly target?: Target;
}
type LoadStep =
  | { readonly _type: 'statement'; readonly sql: string }
  | { readonly _type: 'statements'; readonly ref: DataRef; readonly table: string }
  | { readonly _type: 'file'; readonly ref: DataRef; readonly delivery: { readonly _type: string } | AsText }
  | ({ readonly _type: 'located' } & FileAtAddress)
  | BoundStep
  | StreamStep
  | AttachStep
  | { readonly _type: string };
/** A value the host holds, attached by name as a relation (PlanJson's `attach`): never its bytes. */
interface AttachStep { readonly _type: 'attach'; readonly held: string; readonly as: string; readonly reach: 'DATABASE' | 'CONNECTION' }
/** A remote plane's answer streamed into a table (PlanJson's `stream`): the plane by name, never a row. */
interface StreamStep {
  readonly _type: 'stream'; readonly plane: string; readonly sql: string; readonly schema: string | null;
  readonly table: string; readonly prepare: readonly string[]; readonly count: string;
  readonly transaction: Transaction;
}
/** A statement whose `?`s the host binds (PlanJson's `bound`): its effect the database's, or the connection's. */
interface BoundStep { readonly _type: 'bound'; readonly sql: string; readonly reach: 'DATABASE' | 'CONNECTION'; readonly binds: readonly Bind[] }

export interface DataRef {
  readonly namespace: string; readonly name: string; readonly digest: string; readonly size: number;
  readonly format: { readonly _type: string; readonly escape?: string; readonly skipped?: number };
}
/** A file that a plan's database reads by itself, where it is. */
interface FileAtAddress { readonly address: string; readonly format: DataRef['format'] }
/** A file's delivery as the one value of a statement, its text (PlanJson's `text`); `away` takes away what that writes. */
interface AsText { readonly _type: 'text'; readonly statement: string; readonly away: string }
/** A database's transaction as a plan writes it (PlanJson's `transaction`): each step's statements, in order. */
interface Transaction { readonly begin: readonly string[]; readonly commit: readonly string[]; readonly rollback: readonly string[] }
/** A target as a plan's statement writes it: its loads by identity, into the plan's load section; its database's
 *  transaction where a host opens one there (version 50: DuckDB's). */
interface Target {
  readonly database?: unknown; readonly session?: readonly string[]; readonly loads?: readonly string[];
  readonly transaction?: Transaction;
}
/** A load that is a step of a sequence: its files are read inside the sequence's own transaction. */
type LoadNode = Load & { readonly _type: 'load' };

/** A plan read: its JSON, and its load section by identity. */
interface ReadPlan {
  readonly format?: unknown; readonly version?: unknown; readonly parameters?: unknown; readonly root?: Step;
  readonly loads?: readonly Load[]; readonly raises?: unknown;
}

/** `plan`'s JSON read, refused by name unless it is a legend-lite plan of the version this runner reads. */
function read(plan: string): ReadPlan {
  const p = JSON.parse(plan) as ReadPlan;
  if (p.format !== 'legend-lite-plan' || p.version !== PLAN_VERSION) {
    throw new PlanRefusal(`not a legend-lite execution plan of version ${PLAN_VERSION}: ${JSON.stringify({ format: p.format, version: p.version })}`);
  }
  noFirst(p);
  // the raises its statements can send, worded by the plan (declared-raises.ts; phase D's option (D), 2026-11-15)
  declareSites(p, 'a plan');
  return p;
}

/** Refused by name where `plan` has statements its transaction begins after: this runner sends none so. */
function noFirst(plan: ReadPlan): void {
  if (((plan.root as { readonly first?: readonly Step[] } | undefined)?.first ?? []).length > 0) {
    throw new PlanRefusal("a plan with statements sent before its transaction is run by lite's server's commands, not here");
  }
}

/** The statements of `plan`'s steps that a session runs (a constant sends none). */
function sentSqls(plan: ReadPlan): Sql[] {
  const root = plan.root;
  if (root === undefined) throw new PlanRefusal('a plan with no root');
  if (root._type === 'keyed') return [(root as Keyed).keys, (root as Keyed).body];
  const steps = root._type === 'sequence' ? (root as { readonly steps: readonly Step[] }).steps : [root];
  return steps.filter((s) => s._type !== 'constant').map((s) => stepSql(s));
}

/** The one target `plan`'s statements run on (none for a constant alone), refused by name where they name several. */
function targetOf(plan: ReadPlan): Target | undefined {
  const sqls = sentSqls(plan);
  if (sqls.length === 0) return undefined;
  const target = JSON.stringify(sqls[0]!.target);
  if (sqls.some((s) => JSON.stringify(s.target) !== target)) throw new PlanRefusal("a plan's steps run on one database: these name several");
  return sqls[0]!.target as Target;
}

/**
 * A field a plan of this version always carries (Java's PlanJson writes it, and reads it as required: a target's
 * `session` and `loads`, the plan's `loads` section, a payload slot's `digest`, a statement's `content` where a slot
 * binds a payload), refused by name where it is missing -- never read as empty (G7: no defaulting; the C final audit's
 * H10, 2026-11-12).
 */
function required<T>(value: T | undefined | null, what: string): T {
  if (value === undefined || value === null) throw new PlanRefusal(`a plan of version ${PLAN_VERSION} carries ${what}, and this one has none`);
  return value;
}

/**
 * `work` in one transaction on `run`, its statements `target`'s (the plan's: version 50, the re-audit's S8) -- committed
 * where it completes, rolled back where it fails and its failure thrown (a rollback that fails too is said with it).
 */
async function inTransaction<T>(target: Target, run: (sql: PlannedSql, params: readonly PlanValue[]) => Promise<unknown>,
  work: () => Promise<T>): Promise<T> {
  const t = required(target.transaction, "its target's transaction");
  return transacted({ begin: t.begin.map((s) => fromPlan(s)), commit: t.commit.map((s) => fromPlan(s)), rollback: t.rollback.map((s) => fromPlan(s)) },
    run, work);
}

/**
 * `work` between a transaction's statements on `run` (each a plan's or a planner's: inTransaction, DataCube's table
 * writer) -- committed where it completes, rolled back where it fails and its failure thrown, a rollback that fails too
 * said with it.
 */
export async function transacted<T>(t: { readonly begin: readonly PlannedSql[]; readonly commit: readonly PlannedSql[]; readonly rollback: readonly PlannedSql[] },
  run: (sql: PlannedSql, params: readonly PlanValue[]) => Promise<unknown>, work: () => Promise<T>): Promise<T> {
  return inRun('a transaction', async () => {
    for (const statement of t.begin) await run(statement, []);
    let done: T;
    try {
      done = await work();
    } catch (e) {
      try {
        for (const statement of t.rollback) await run(statement, []);
      } catch (r) {
        throw new Error(`${e instanceof Error ? e.message : String(e)} -- and rolling its transaction back failed: ${r instanceof Error ? r.message : String(r)}`, { cause: e });
      }
      throw e;
    }
    for (const statement of t.commit) await run(statement, []);
    return done;
  });
}

/**
 * A LOAD'S PLAN RUN IN ONE TRANSACTION (a person's file put into a declared table: model-data.ts putFile) --
 * `work` (the host's run of it: runLoad) between the transaction statements the load's target carries, so a refused
 * file leaves the table as it was. The statements are the plan's (the re-audit's S8, 2026-11-12: until then the host
 * asked the planner for them at run).
 */
export async function inLoadsTransaction<T>(plan: PlanText, run: (sql: PlannedSql, params: readonly PlanValue[]) => Promise<unknown>,
  work: () => Promise<T>): Promise<T> {
  return inRun("a load's transaction", async () => {
    const root = read(plan).root as (Load & { readonly _type: string }) | undefined;
    if (root === undefined || root._type !== 'load') throw new PlanRefusal(`a load's plan has a load at its root, not a ${String(root?._type)}`);
    return inTransaction(required(root.target, "its load's target"), run, work);
  });
}

/** `target`'s loads from `plan`'s load section, in the target's order: one the section lacks refused by name. */
function loadsOf(plan: ReadPlan, target: Target): Load[] {
  const section = new Map(required(plan.loads, 'its loads section').map((l) => [l.identity, l]));
  return required(target.loads, "its target's loads").map((identity) => {
    const load = section.get(identity);
    if (load === undefined) throw new PlanRefusal(`a target names the load ${identity}, which its plan does not hold`);
    return load;
  });
}

/**
 * The identity of what a plan's target holds once established: its database, its session statements and its loads'
 * identities (each the digest of its content) -- the key a host keeps the database it made for the target by, as
 * Java's shared sessions key theirs (PlanJson.writeTarget). Null for a plan whose target loads nothing (the host's own
 * session serves it).
 */
export function targetKey(plan: PlanText): string | null {
  const target = targetOf(read(plan));
  if (target === undefined || required(target.loads, "its target's loads").length === 0) return null;
  return JSON.stringify({ database: target.database, session: required(target.session, "its target's session"), loads: target.loads });
}

/** `text`'s SHA-256, lowercase hex, and its length in UTF-8 bytes: WebCrypto's in every host (the tab, Node, and
 *  Python's V8, where the headless bundle installs it over the host's hashlib: install-web.ts). */
async function digestOf(text: string): Promise<{ readonly digest: string; readonly size: number }> {
  const bytes = new TextEncoder().encode(text);
  const hash = await globalThis.crypto.subtle.digest('SHA-256', bytes);
  return { digest: [...new Uint8Array(hash)].map((b) => b.toString(16).padStart(2, '0')).join(''), size: bytes.length };
}

/**
 * A HOST'S OWN FILES (the plan's HOST namespace, B3): what its database reads a file by -- a registered buffer's name,
 * a path -- once the host has checked the bytes it keeps under the reference's name are the reference's (its digest and
 * size), refused by name otherwise.
 */
export interface HostFiles {
  located(ref: { readonly name: string; readonly digest: string; readonly size: number }): Promise<string>;
  /** The file `ref`, refused at a line its database would take for another. A host that has no such check is sent no file
   *  whose lines databases do not all read alike. */
  readonly lines?: (ref: DataRef) => Promise<void>;
}

/** `bytes`' SHA-256, lowercase hex: a host's file's digest, as its plan names it (WebCrypto in every host). */
export async function sha256Hex(bytes: Uint8Array): Promise<string> {
  const hash = await globalThis.crypto.subtle.digest('SHA-256', bytes as Uint8Array<ArrayBuffer>);
  return [...new Uint8Array(hash)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * A REMOTE PLANE'S ANSWER, AS A HOST STREAMS IT INTO ITS DATABASE (the user's ruling of 2026-11-11: a snapshot from a
 * remote plane is a planned load whose source is a stream): the planes this host holds, by the name a plan's stream step
 * names one by (a warehouse a grid reads live), and its held connection -- a statement's rows, and one Arrow IPC
 * stream's rows put into a table by the database's own Arrow import (duckdb.ts HeldConnection).
 */
export interface HostStreams {
  readonly planes: Readonly<Record<string, HostPlane>>;
  readonly held: {
    rows(sql: PlannedSql, params: readonly PlanValue[]): Promise<unknown[][]>;
    insertArrow(bytes: Uint8Array, target: { readonly schema?: string; readonly table: string }, create: boolean): Promise<void>;
  };
}

/**
 * THE VALUES A HOST HOLDS, BY NAME (an ingest's plans, the desk roadmap's C0, the user's go of 2026-11-14): what a
 * plan's attach step names -- a batch of rows the host's source handed it -- put into the relation the plan names by the
 * database's own Arrow import, read once by the plan's statements after it (DATABASE reach), which drop it. Main's one
 * entry for a host's value (Python's frames take the same step, LoadPlanner.frameLoad); a name the host does not hold is
 * refused by name.
 */
export interface HostValues {
  attach(held: string, as: string): Promise<void>;
}

/** A remote plane: its answer to a statement as Arrow IPC streams, one per chunk, and the receipt its done step issues
 *  (its count of the answer's rows) before the first chunk (warehouse.ts arrowChunks). */
export interface HostPlane {
  arrowChunks(sql: PlannedSql, signal?: AbortSignal, onReceipt?: (receipt: Receipt) => void): AsyncIterable<Uint8Array>;
}

/** What a stream step landed: its table, the rows the database counted there, and the plane's receipt. */
export interface Landed {
  readonly plane: string;
  readonly schema?: string;
  readonly table: string;
  readonly rows: number;
  readonly receipt: Receipt;
}

/**
 * One stream step run (PlanJson's `stream`): in ONE transaction, its statements the plan's -- the step's `prepare` (its
 * schema made, the table there before dropped), then each chunk of the plane's answer put in by the database's Arrow
 * import, the first making the table, then the database's count of what landed -- committed only when the stream
 * completed (the plane's done step heard, every chunk it names read) and the count is the plane's own for its answer;
 * else rolled back, nothing left, and refused by name. No hash (the orchestrator, 2026-11-12): a snap has no content
 * known at planning; the transport is TLS's, a stream cut short the count's and the done step's to tell.
 */
async function stream(load: Load, step: StreamStep, streams: HostStreams | undefined): Promise<Landed> {
  const into = step.schema === null ? step.table : `${step.schema}.${step.table}`;
  if (streams === undefined) {
    throw new PlanRefusal(`the load ${load.identity} streams the remote plane '${step.plane}' into ${into}, and this host streams no plane's rows into its database`);
  }
  const plane = Object.hasOwn(streams.planes, step.plane) ? streams.planes[step.plane] : undefined;
  if (plane === undefined) throw new PlanRefusal(`'${step.plane}' is not a remote plane this host holds: nothing is streamed into ${into}`);
  const run = async (statements: readonly string[]): Promise<void> => {
    for (const sql of statements) await streams.held.rows(fromPlan(sql), []);
  };
  const target = { ...(step.schema === null ? {} : { schema: step.schema }), table: step.table };
  await run(step.transaction.begin);
  try {
    await run(step.prepare);
    let receipt: Receipt | undefined;
    let chunks = 0;
    for await (const bytes of plane.arrowChunks(fromPlan(step.sql), undefined, (r) => { receipt = r; })) {
      await streams.held.insertArrow(bytes, target, chunks === 0);
      chunks += 1;
    }
    if (receipt === undefined) throw new PlanRefusal(`the stream from '${step.plane}' ended before its plane said it was done: nothing of it is kept in ${into}`);
    if (chunks === 0) throw new PlanRefusal(`no data came back from '${step.plane}' to load into ${into}, not even its columns`);
    const expected = receipt.serverRows;
    if (expected === undefined) throw new PlanRefusal(`'${step.plane}' did not count its answer, so a stream cut short could not be told: nothing of it is kept in ${into}`);
    const counted = Number((await streams.held.rows(fromPlan(step.count), []))[0]?.[0]);
    if (counted !== expected) {
      throw new PlanRefusal(`the stream from '${step.plane}' landed ${counted} rows in ${into}, where its plane counted ${expected}: nothing of it is kept`);
    }
    await run(step.transaction.commit);
    return { plane: step.plane, ...target, rows: counted, receipt };
  } catch (e) {
    // the database's own undo: the table it made in the transaction is gone with it (measured, DuckDB-WASM)
    // a rollback that fails too is said with the failure, never swallowed (G7; the final audit, 2026-11-12)
    await run(step.transaction.rollback).catch((r: unknown) => {
      throw new Error(`${e instanceof Error ? e.message : String(e)} -- and rolling its transaction back failed: ${r instanceof Error ? r.message : String(r)}`, { cause: e });
    });
    throw e;
  }
}

/** One load's steps sent in order on `session`: a statement as it is; a content blob of statements, its bytes checked
 *  against the digest and size its reference names first, each statement as written, a refusal naming the data; a
 *  host's own file through `files`, each delivery statement's ? bound to what its database reads it by, the statements
 *  that undo the delivery run whatever its outcome; a remote plane's answer streamed through `streams` in one
 *  transaction (`stream`). */
async function deliver(load: Load, session: Pick<PlanSession, 'run'>, files?: HostFiles,
  secrets?: HostSecrets, streams?: HostStreams, landed: Landed[] = [], values?: HostValues): Promise<KeptSetting[]> {
  const settings: KeptSetting[] = [];
  for (const step of load.steps) {
    if (step._type === 'statement') {
      await session.run(fromPlan((step as { readonly sql: string }).sql), []);
    } else if (step._type === 'statements') {
      const { ref, table } = step as Extract<LoadStep, { _type: 'statements' }>;
      // the data named by its table, in the words Java's runner says (ErrorKind.LOAD_REFUSED; v60: the plan carries
      // the table's name, no prose)
      const of = `the data of the table ${table}`;
      const text = load.content?.[ref.digest];
      if (text === undefined) throw new PlanRefusal(`the load ${load.identity} reads the content ${ref.digest}, which its plan does not carry`);
      const held = await digestOf(text);
      if (held.digest !== ref.digest || held.size !== ref.size) {
        throw new PlanRefusal(`${of} is not the data it was planned against: ${held.size} bytes of digest ${held.digest}, where the plan names ${ref.size} bytes of digest ${ref.digest}`);
      }
      const statements = JSON.parse(text) as unknown;
      if (!Array.isArray(statements) || statements.length === 0 || statements.some((x) => typeof x !== 'string')) {
        throw new PlanRefusal(`${of}: a statements blob is a non-empty JSON array of strings`);
      }
      for (const statement of statements as string[]) {
        try {
          await session.run(fromPlan(statement), []);
        } catch (e) {
          // the database's own words, the data named (docs/DATA_DELIVERY_DESIGN_2026_11_10.md §3 rule 5)
          throw new Error(`${of}: ${e instanceof Error ? e.message : String(e)}`, { cause: e });
        }
      }
    } else if (step._type === 'file') {
      const { ref, delivery } = step as Extract<LoadStep, { _type: 'file' }> & { readonly delivery: { readonly _type: string; readonly statements: readonly string[]; readonly after: readonly string[]; readonly sites?: readonly Site[] } };
      if (ref.namespace !== 'HOST') throw new PlanRefusal(`the file '${ref.name}' (${ref.namespace}) is not a host's own: this host reads its own files alone`);
      if (files === undefined) throw new PlanRefusal(`the file '${ref.name}' is a host's own, and this run was given no host's files`);
      if (delivery._type !== 'reads') throw new PlanRefusal(`a file's delivery is its database's reading of it, not ${delivery._type}`);
      const at = await files.located(ref);
      await linesCheck(ref, files)?.(ref);
      try {
        for (const statement of delivery.statements) {
          try {
            await session.run(fromPlan(statement), [at], delivery.sites);
          } catch (e) {
            const said = e instanceof Error ? e.message : String(e);
            // the database's own words name the bound path, not the file; a raise of lite's own names it already
            throw said.startsWith(`the file '${ref.name}'`) ? e : new Error(`the file '${ref.name}': ${said}`, { cause: e });
          }
        }
      } finally {
        for (const statement of delivery.after) await session.run(fromPlan(statement), []);
      }
    } else if (step._type === 'bound') {
      // what the host holds bound by name, never written (B3's Q3); a connection's setting kept for the host to replay
      const bound = step as BoundStep;
      await session.run(fromPlan(bound.sql), boundValues(bound.binds, secrets, `the load ${load.identity}'s bound statement`));
      if (bound.reach === 'CONNECTION') settings.push({ sql: fromPlan(bound.sql), binds: bound.binds });
      else if (bound.reach !== 'DATABASE') throw new PlanRefusal(`a bound statement's reach is DATABASE or CONNECTION, not ${String(bound.reach)}`);
    } else if (step._type === 'stream') {
      landed.push(await stream(load, step as StreamStep, streams));
    } else if (step._type === 'attach') {
      // a value the host holds attached by name: an ingest's batch (the tab's), read once by the load's own statements
      const attach = step as AttachStep;
      if (values === undefined) throw new PlanRefusal(`the load ${load.identity} attaches the host's value '${attach.held}', and this host attaches none`);
      if (attach.reach !== 'DATABASE') throw new PlanRefusal(`the load ${load.identity} keeps '${attach.held}' attached on every connection (${attach.reach}), and this host attaches a value for its load alone`);
      await values.attach(attach.held, attach.as);
    } else {
      throw new PlanRefusal(`a load's step is a statement, a statements blob, a file, a bound statement or a stream, not a ${step._type}`);
    }
  }
  return settings;
}

/**
 * A PLAN THAT IS ONE LOAD, run by `run` (each statement with its bound values): a project's Data rows as the ONCE load
 * its own database is made with (the planner's LoadPlanner.projectData: the load a server's project plan carries), or a
 * person's own file read into the host's database, kept until reset (HOST_SESSION: LoadPlanner.hostFile, the file a
 * reference `files` resolves) -- its steps in order, each content blob checked against its digest, a refusal naming its
 * data (B3, 2026-11-11: until then the host was handed the fill's statements and the file's path as text and ran them
 * outside any plan, census M14), or a snapshot from a remote plane, its answer streamed in through `streams` in the
 * step's own transaction (HOST_SESSION: LoadPlanner.snapStream; the user's ruling of 2026-11-11: until then
 * DuckDbEngine.loadArrow took the chunks outside any plan, in no transaction, census M14-snap) -- what it landed answered.
 * A load of any other cadence is refused by name; the host undoes a failure its own way (a project's database dropped
 * whole, a file put in one transaction, a stream rolled back).
 */
export async function runLoad(plan: PlanText, run: (sql: PlannedSql, params: readonly PlanValue[]) => Promise<unknown>,
  host: { readonly files?: HostFiles; readonly secrets?: HostSecrets; readonly streams?: HostStreams; readonly values?: HostValues } = {}):
  Promise<{ readonly settings: readonly KeptSetting[]; readonly landed: readonly Landed[] }> {
  return inRun('a load', async () => {
    const root = read(plan).root as (Load & { readonly _type: string }) | undefined;
    if (root === undefined || root._type !== 'load') throw new PlanRefusal(`a load's plan has a load at its root, not a ${String(root?._type)}`);
    // a project's Data, made with its database (ONCE); a person's file or a remote file's mount, kept until reset
    // (HOST_SESSION)
    if (root.cadence !== 'ONCE' && root.cadence !== 'HOST_SESSION') throw new PlanRefusal(`a load's plan is ONCE or HOST_SESSION, not ${root.cadence}`);
    const landed: Landed[] = [];
    const settings = await deliver(root, { run: (sql, params) => run(sql, params).then(() => []) }, host.files, host.secrets,
      host.streams, landed, host.values);
    return { settings, landed };
  });
}

/**
 * THE TARGET ESTABLISHED on `session`, a session of a database the host made for it now (B3): its session statements,
 * then its ONCE loads (a project's Data) and its PER_ACQUISITION loads (a connection's declared test data) in its order,
 * in one transaction -- a failure rolls every load back and is thrown, naming
 * its data. Run once per database the host makes (`targetKey`); runPlan then runs the plan there (`established`).
 */
export async function establish(plan: PlanText, session: PlanSession): Promise<void> {
  return inRun("a target's establishing", async () => {
    const p = read(plan);
    const target = targetOf(p);
    if (target === undefined) return;
    for (const statement of required(target.session, "its target's session")) await session.run(fromPlan(statement), []);
    const loads = loadsOf(p, target);
    for (const l of loads) {
      if (l.cadence !== 'ONCE' && l.cadence !== 'PER_ACQUISITION') throw new PlanRefusal(`a target's load is ONCE or PER_ACQUISITION, not ${l.cadence}`);
    }
    if (loads.length === 0) return;
    await inTransaction(target, session.run, async () => {
      for (const l of loads) await deliver(l, session);
    });
  });
}

/** A plan's refusal, in words: nothing of it ran. */
export class PlanRefusal extends Error {
  override readonly name = 'PlanRefusal';
}

/**
 * A plan run on `session` (`plan`: PlanJson's text): its answer as lite's JSON rows, written here from the typed rows
 * its `tdsResult` answers (one object per row, the plan's column names its keys) -- once its writes have committed, all
 * of them or none (a failure rolls back and is thrown, the database's words in it). `joined`: the caller's transaction
 * is open already (a table made before it is written, one change: an Output's create), so the plan runs inside it and
 * neither begins nor ends it -- as Java's runner joins a caller's.
 */
export async function runPlan(plan: PlanText, session: PlanSession, o: RunOptions = {}): Promise<string> {
  let text: string | undefined;
  await runAnswer(plan, session, o, (columns, rows) => { text = rowsOf(columns, rows); });
  // a plan of writes alone answers no row
  return text ?? '[]';
}

/** How many places a statement answers beside `column` itself: one for each kind of value that it may hold, where they are several
 *  (its slot is `TAGGED<kind type, ...>`). */
const placesOf = ({ slot }: Column): number => (slot?.startsWith('TAGGED<') ? slot.replace(/\([^)]*\)/g, '').split(',').length : 0);

/** The `rows` that a statement answers for `columns`, each row a value for each. Of a column that may hold several kinds it
 *  answers which kind the value is of, by its number, and then a place for each kind, of which that one holds the value. */
function byColumn(columns: readonly Column[], rows: readonly (readonly unknown[])[]): readonly (readonly unknown[])[] {
  const places = columns.map(placesOf);
  const width = places.reduce((all, its) => all + its, columns.length);
  const answered = rows[0]?.length ?? width;
  if (answered !== width) throw new PlanRefusal(`the statement answers ${answered} columns, and its plan declares ${width}`);
  if (width === columns.length) return rows;
  return rows.map((row) => {
    let at = 0;
    return places.map((its) => {
      const own = row[at];
      const value = its === 0 || own === null ? own : row[at + 1 + Number(own)];
      at += 1 + its;
      return value;
    });
  });
}

/** How a plan runs: inside its caller's transaction (`joined`), on a session established for its target
 *  (`established`), its run's parameter values (`parameters`, checked against the plan's declarations and bound at
 *  run: checkParameters), and the host's own files that its load steps read (`files`). */
export interface RunOptions {
  readonly joined?: boolean;
  readonly established?: boolean;
  readonly parameters?: Readonly<Record<string, ParameterValue>>;
  readonly files?: HostFiles;
}

/** A plan's answer as typed rows (runPlanRows): the plan's columns and each row's cells as the database's decoder read
 *  them, by the columns' order. */
export interface PlanRows {
  readonly columns: readonly Column[];
  readonly rows: readonly (readonly unknown[])[];
}

/**
 * A plan run on `session` as runPlan runs it, its answer handed back as TYPED ROWS -- the plan's columns and the
 * database's values -- never written as text (2026-11-17, the edge program's HOST stream: the TS twin of Java's
 * Output.Rows, output only; an app's grid reads the values by the plan's types, and a writer at the edge spells them).
 * A plan of writes alone answers none (undefined).
 */
export async function runPlanRows(plan: PlanText, session: PlanSession, o: RunOptions = {}): Promise<PlanRows | undefined> {
  let answered: PlanRows | undefined;
  await runAnswer(plan, session, o, (columns, rows) => { answered = { columns, rows }; });
  return answered;
}

/** The connection a plan runs on, as the model declares it. */
interface PlanConnection { readonly name: string; readonly specification: unknown }

/** A statement of a plan sent whole, and what a raise of its own means. */
export interface WholeStatement { readonly sql: PlannedSql; readonly sites: readonly Site[] }

/** A file whose text is sent as the one value of `statement`, which writes it where the rest of its plan reads it; `away`,
 *  what takes it from there, sent where that plan did not land. */
export interface FileAsText { readonly ref: DataRef; readonly statement: PlannedSql; readonly away: PlannedSql }

/** One request of a database whose session is one request's: the connection it goes to, its statements in order, the settings
 *  it gives beside one that goes alone, and the values of one that takes any, each as its text. */
export interface OneRequest {
  readonly connection: PlanConnection;
  readonly statements: readonly WholeStatement[];
  readonly settings?: Readonly<Record<string, string>>;
  readonly values?: readonly (string | null)[];
}

/** A plan to be sent whole: its request, the files that its statements have the database read where they are, those sent before
 *  it, each a request of its own, and the columns the last one answers. */
export interface WholePlan extends OneRequest {
  readonly files: readonly FileAtAddress[];
  readonly texts: readonly FileAsText[];
  readonly columns: readonly Column[];
}

/** Every session of a database that is sent requests: a target is checked before anything is sent. */
const none = (databaseType: string): PlanSession => ({ databaseType, run: async () => [] });

/**
 * A QUERY'S PLAN RUN ON A DATABASE WHOSE SESSION IS ONE REQUEST'S (Snowflake's SQL API), its `values` checked before anything
 * is sent: the rows that `send` answers for its one request; or a pivot's whose columns only the data names, which is two, its
 * keys' and then its body's.
 */
export async function askedRows(plan: PlanText, databaseType: string, values: Readonly<Record<string, ParameterValue>>,
  send: (request: OneRequest) => Promise<readonly (readonly unknown[])[]>): Promise<PlanRows> {
  const { root, parameters } = read(plan);
  if (root?._type !== 'keyed') {
    const whole = wholePlan(plan, databaseType, values);
    return { columns: whole.columns, rows: byColumn(whole.columns, await send(whole)) };
  }
  const keyed = root as Keyed;
  const target = checkTarget(keyed.keys, none(databaseType), {});
  if (keyed.snapshot !== 'NONE') throw new PlanRefusal(`a pivot's keys and its body are two requests, which read no one snapshot (${keyed.snapshot})`);
  const given = checkParameters(declarations(parameters), values);
  for (const sql of [keyed.keys, keyed.body]) byName(sql, databaseType);
  return keyedRows(keyed, (sql, keys) => send(oneRequest(sql, target, databaseType, keys, given)));
}

/** `sql` with each value it takes named once, none where it takes none; refused where one of them has no name there. */
function byName(sql: Sql, databaseType: string): Sql['named'] {
  if (sql.slots.length === 0 || sql.named) return sql.named;
  throw new PlanRefusal(sql.slots.some((slot) => slot.binding._type === 'payload') ? `rows that the query itself holds are not handed over to ${databaseType} from here`
    : `${databaseType} takes no Number from a page, whose own type it cannot tell: declare it an Integer, a Decimal or a Float`);
}

/** A statement of a plan as a request: by itself, where it asks nothing of its session; by the names of its values, where it
 *  takes any, each handed over as its text; else after what sets its session up. */
function oneRequest(sql: Sql, target: Target, databaseType: string, keys: readonly (readonly string[])[], given: ReadonlyMap<string, CheckedParameter>): OneRequest {
  const { connection } = target.database as { readonly connection: PlanConnection };
  const sites = sql.sites ?? [];
  const by = byName(sql, databaseType);
  if (!by) {
    const first = sql.alone ? [] : required(target.session, "its target's session").map((text) => ({ sql: fromPlan(text), sites: [] }));
    return { connection, statements: [...first, { sql: fromPlan(sql.statement), sites }], ...(sql.alone && { settings: sql.alone }) };
  }
  return { connection, statements: [{ sql: fromPlan(expandKeyed(by, keys.length)), sites }], values: by.values.map((v) => handedOver(v, sql, keys, given, JSON.stringify)) };
}

/** A named value of `sql` as the text that its database reads it of, none where it is none; a list, and the keys, as `list`
 *  writes one. */
function handedOver(v: NamedValue, sql: Sql, keys: readonly (readonly string[])[], given: ReadonlyMap<string, CheckedParameter>, list: (of: readonly string[]) => string): string | null {
  switch (v._type) {
    case 'keys': return list(keys.map((key) => key[v.cell]!));
    case 'payload': return payloadValue(required(sql.content, "a payload's statement content"), v.digest);
    case 'parameter': break;
    default: throw new PlanRefusal(`a statement's value is a parameter's, its keys' or its own rows, not a ${String((v as { readonly _type?: unknown })._type)}`);
  }
  const its = given.get(v.name);
  if (its === undefined) throw new PlanRefusal(`'${v.name}' is read before any step gives it`);
  if (its._type === 'none') return null;
  if (its._type === 'one') return v.typed ? JSON.stringify([String(its.value), ownType(its.value)]) : String(its.value);
  // a list's date-time of more digits of a second than its database keeps is refused, never cut
  const kept = sql.slots.find((slot) => slot.parameter === v.name)?.binding.fraction;
  const finer = kept === undefined ? undefined : its.values.map(String).find((one) => /[1-9]/.test(one.split('.')[1]?.slice(kept) ?? ''));
  if (finer !== undefined) {
    throw new ParameterRefusal(`the list parameter '${v.name}' holds ${finer.replace(' ', 'T')}, which has more fraction digits than its database keeps (${kept}): refused, never cut`);
  }
  return list(its.values.map(String));
}

/** A list as DuckDB reads one of a text: each of it in quotes. */
const duckDbList = (of: readonly string[]): string => `[${of.map((one) => `"${one.replace(/["\\]/g, '\\$&')}"`).join(', ')}]`;

/** The type of a number as DuckDB names it, the one that Java's driver gives it: a Decimal's has the digits it is written in, and
 *  one before its point where there is room for it. */
function ownType(value: CheckedValue): string {
  if (typeof value !== 'string') return typeof value === 'bigint' || Number.isSafeInteger(value) ? 'BIGINT' : 'DOUBLE';
  const [whole, fraction = ''] = value.replace('-', '').split('.');
  const digits = Math.max((whole + fraction).replace(/^0+/, '').length, fraction.length);
  if (digits > 38) throw new ParameterRefusal(`the decimal ${value} has ${digits} digits; DuckDB's DECIMAL holds 38`);
  return `DECIMAL(${Math.min(Math.max(digits, fraction.length + 1), 38)},${fraction.length})`;
}

/** What `sql` is sent with on a session: its values by their names, those that only a pivot's columns read left out where there
 *  is none, since nothing in its text says their numbers; or its own rows, one for each `?`. Any other is refused by name. */
function handed(sql: Sql, keys: readonly (readonly string[])[], given: ReadonlyMap<string, CheckedParameter>): readonly (string | null)[] {
  return sql.named === undefined ? statementParams(sql)
    : sql.named.values.filter((v) => keys.length > 0 || !(v._type === 'keys' || (v._type === 'parameter' && v.perKey))).map((v) => handedOver(v, sql, keys, given, duckDbList));
}

/** A statement of a plan sent on its session, a pivot's body written for its `keys`. */
const send = (session: PlanSession, sql: Sql, keys: readonly (readonly string[])[], given: ReadonlyMap<string, CheckedParameter>) =>
  session.run(fromPlan(expandKeyed(sql.named ?? sql, keys.length)), handed(sql, keys, given), sql.sites);

/**
 * A PLAN AS ONE REQUEST, a query's or a deployment's command's, for a database asked over HTTPS, whose session is one
 * request's (Snowflake's): its target's session statements, then its steps' in order, the last one's rows its answer; or its
 * one statement by itself, or by the names of the `values` it takes (oneRequest). Refused by name, before anything is sent,
 * where it cannot go so: a file whose bytes its runner would send, a value bound by one of several statements, columns that
 * only the data names (askedRows), or a transaction its runner would open.
 */
export function wholePlan(plan: PlanText, databaseType: string, values: Readonly<Record<string, ParameterValue>> = {}): WholePlan {
  const { root, parameters } = read(plan);
  const given = checkParameters(declarations(parameters), values);
  if (root === undefined) throw new PlanRefusal('a plan with no root');
  if (root._type === 'keyed') throw new PlanRefusal('a pivot whose columns only the data names is not one request');
  const steps = root._type === 'sequence' ? (root as { readonly steps: readonly Step[] }).steps : [root];
  const last = steps.at(-1) as Extract<Step, { _type: 'tdsResult' }> | undefined;
  if (last?._type !== 'tdsResult' || steps.some((s) => s._type === 'tdsResult' && s !== last)) {
    throw new PlanRefusal(`a plan sent whole answers one typed result, its last step's, not a ${String(last?._type)}`);
  }
  const target = checkTarget(last.sql, none(databaseType), {});
  if (target.transaction !== undefined && target.transaction !== null) throw new PlanRefusal('a plan whose runner opens its transaction is not sent whole');
  if (steps.length === 1 && last.sql.stamp === undefined && (last.sql.regions ?? []).length === 0) {
    return { ...oneRequest(last.sql, target, databaseType, [], given), files: [], texts: [], columns: last.columns };
  }
  const statements: { readonly text: string; readonly sites?: readonly Site[] }[] = required(target.session, "its target's session").map((text) => ({ text }));
  const files: FileAtAddress[] = [];
  const texts: FileAsText[] = [];
  for (const step of steps) {
    const its = isLoad(step) ? step.target : stepSql(step).target;
    if (JSON.stringify(its) !== JSON.stringify(target)) throw new PlanRefusal("a plan's steps run on one database: these name several");
    if (isLoad(step)) {
      statements.push(...carried(step).map((text) => ({ text })));
      files.push(...step.steps.filter((s) => s._type === 'located') as Extract<LoadStep, { _type: 'located' }>[]);
      texts.push(...step.steps.flatMap((s) => {
        const asText = textOf(s);
        return asText === undefined ? [] : [{ ref: (s as Extract<LoadStep, { _type: 'file' }>).ref, statement: fromPlan(asText.statement), away: fromPlan(asText.away) }];
      }));
      continue;
    }
    const sql = stepSql(step);
    if (sql.slots.length > 0 || (sql.regions ?? []).length > 0 || sql.stamp !== undefined || (step as { readonly count?: unknown }).count != null) {
      throw new PlanRefusal('a statement sent with others binds no value and counts none');
    }
    statements.push({ text: sql.statement, ...(sql.sites && { sites: sql.sites }) });
  }
  const { connection } = target.database as { readonly connection: PlanConnection };
  return { connection, statements: statements.map(({ text, sites = [] }) => ({ sql: fromPlan(text), sites })), files, texts, columns: last.columns };
}

/** How `step` has a file sent as a text, where it does. */
function textOf(step: LoadStep): AsText | undefined {
  const delivery = step._type === 'file' ? (step as Extract<LoadStep, { _type: 'file' }>).delivery : undefined;
  return delivery?._type === 'text' ? delivery as AsText : undefined;
}

/** The statements of a load sent with the rest of its plan: a file its database reads where it is sends none, and one sent
 *  as a text has gone before. */
function carried(load: LoadNode): string[] {
  if (load.cadence !== 'AT_STEP') throw new PlanRefusal(`a load among a plan's steps is AT_STEP, not ${load.cadence}`);
  return load.steps.flatMap((step) => {
    if (step._type === 'statement') return [(step as { readonly sql: string }).sql];
    if (step._type === 'located' || textOf(step) !== undefined) return [];
    throw new PlanRefusal(step._type === 'file' ? `the file '${(step as Extract<LoadStep, { _type: 'file' }>).ref.name}' is sent to its database by its runner,`
      + ' and a page sends this one none: name it by the address its database reads it at' : `a delivery's step is a statement or a file, not a ${step._type}`);
  });
}

/** The name that a later step reads an update's count by, where one does. */
const countName = (step: Step): string | undefined => (step._type === 'update' ? (step as { readonly count?: string | null }).count ?? undefined : undefined);

/** The run both share: the plan's steps run on `session`, its one answer handed to `answer`, which decides nothing. */
async function runAnswer(plan: PlanText, session: PlanSession, o: RunOptions,
  answer: (columns: readonly Column[], rows: readonly (readonly unknown[])[]) => void): Promise<void> {
  return inRun('a plan', async () => {
    const read = JSON.parse(plan) as ReadPlan;
    if (read.format !== 'legend-lite-plan' || read.version !== PLAN_VERSION) {
      throw new PlanRefusal(`not a legend-lite execution plan of version ${PLAN_VERSION}: ${JSON.stringify({ format: read.format, version: read.version })}`);
    }
    noFirst(read);
    declareSites(read, 'a plan');
    // its parameters' values, checked before any statement is sent
    const given = new Map(checkParameters(declarations(read.parameters), o.parameters ?? {}));
    const root = read.root;
    if (root === undefined) throw new PlanRefusal('a plan with no root');
    if (root._type === 'keyed') {
      // a pivot whose columns the data names: its keys read first, then its body per key (B3: the hosts run it)
      const keyed = root as Keyed;
      const its = checkTarget(keyed.keys, session, o);
      for (const s of [keyed.keys, keyed.body]) handed(s, [], given);
      if (session.alone && keyed.snapshot !== 'NONE') {
        throw new PlanRefusal("a pivot whose columns only the data names is two queries that read as of one moment, and lite's warehouse takes each by itself: name its columns with a cast");
      }
      if (o.established !== true && !session.alone) for (const statement of required(its.session, "its target's session")) await session.run(fromPlan(statement), []);
      const keyedAnswer = (): Promise<PlanRows> => keyedRows(keyed, (sql, keys) => send(session, sql, keys, given));
      // the keys and the body read in one snapshot where the plan asks one: the target's transaction (version 50)
      const { columns, rows } = keyed.snapshot === 'NONE' ? await keyedAnswer() : await inTransaction(its, session.run, keyedAnswer);
      answer(columns, rows);
      return;
    }
    const steps = root._type === 'sequence' ? (root as { readonly steps: readonly Step[] }).steps
      : root._type === 'tdsResult' || root._type === 'constant' ? [root] : undefined;
    if (steps === undefined) throw new PlanRefusal(`a plan's root is a sequence, a typed result or a constant, not a ${root._type}`);
    const results = steps.filter((s) => s._type === 'tdsResult' || s._type === 'constant');
    // a plan answers with one typed result, or -- every step a write (a snapshot's copy: Boundary.snapCopy) -- none
    const writes = steps.every((s) => s._type === 'update' || s._type === 'effect');
    if (results.length !== 1 && !(results.length === 0 && writes)) throw new PlanRefusal(`a plan answers with one typed result, not ${results.length}`);
    // a constant answer is the plan's own value: nothing to send for it (the test-is-the-product plan's M2)
    const sent = steps.filter((s) => s._type !== 'constant');
    if (sent.length === 0) {
      const c = results[0] as Extract<Step, { _type: 'constant' }>;
      answer(c.columns, constantCells(c));
      return;
    }
    const loads = sent.filter(isLoad);
    const sqls = sent.filter((s) => !isLoad(s)).map((s) => stepSql(s));
    // one database, as it is: every step's target the same, of this session's type, set up by nothing first
    const [first] = sqls;
    const target = JSON.stringify(first!.target);
    if ([...sqls, ...loads].some((s) => JSON.stringify(s.target) !== target)) throw new PlanRefusal("a plan's steps run on one database: these name several");
    const t = checkTarget(first!, session, o);
    loads.forEach((load) => checkLoadStep(load, o.files));
    for (const s of sent) {
      // a relation of no declared column is a raw grid's: the columns its result reports, read from the real run by
      // the planner's runner (the seam program's S3c, 2026-10-30); this runner writes a host's program, never one
      if (s._type === 'tdsResult' && (s as { readonly shape?: string }).shape === 'RELATION'
          && (s as { readonly columns: readonly Column[] }).columns.length === 0) {
        throw new PlanRefusal("a relation of the columns its result reports (a raw grid's) is not run here: the planner runs it");
      }
    }
    for (const s of sqls) {
      if ((s.regions ?? []).length > 0) throw new PlanRefusal('a statement of per-key regions (a dynamic pivot\'s) is not run here: a write\'s has none');
      // a statement's own execution-trace stamp (an activity's comment, the test-is-the-product plan's M3f): a host's
      // session sends no trace comment, so a plan that reads one is not run here
      if (s.stamp !== undefined) throw new PlanRefusal(`a statement binding its own execution-trace stamp ('${s.stamp}') is not run here: a host's session sends no trace comment`);
    }
    // what each is handed, an earlier step's count but for its value
    const foreseen = new Map(given);
    for (const s of sent) {
      if (isLoad(s)) continue;
      handed(stepSql(s), [], foreseen);
      const count = countName(s);
      if (count !== undefined) foreseen.set(count, { _type: 'none' });
    }
    if (session.alone && sent.length > 1) throw new PlanRefusal("this query is several statements that need one session, as one that writes is, and lite's warehouse takes each by itself");
    const changes = steps.some((s) => s._type === 'update' || s._type === 'effect' || isLoad(s)) && o.joined !== true;
    // the target's session statements: run by `establish` on a session established for it, else here
    if (o.established !== true && !session.alone) for (const statement of required(t.session, "its target's session")) await session.run(fromPlan(statement), []);
    const all = async (): Promise<void> => {
      for (const step of steps) {
        if (step._type === 'constant') {
          const c = step as Extract<Step, { _type: 'constant' }>;
          answer(c.columns, constantCells(c));
          continue;
        }
        if (isLoad(step)) {
          await deliver(step, session, o.files);
          continue;
        }
        const sql = stepSql(step);
        const rows = await send(session, sql, [], given);
        const count = countName(step);
        if (count !== undefined) {
          given.set(count, { _type: 'one', value: countOf(rows) });
        } else if (step._type === 'tdsResult') {
          const { columns } = step as { readonly columns: readonly Column[] };
          answer(columns, byColumn(columns, rows));
        }
      }
    };
    // a plan's writes in one transaction, its statements the plan's target's (version 50); a joined run is inside its
    // caller's
    if (changes) await inTransaction(t, session.run, all);
    else await all();
  });
}

/**
 * A STATEMENT A PERSON WROTE, run (Studio's SQL playground: Boundary.authored, the user's ruling of 2026-11-12): the
 * plan's one statement -- the person's text as the planner carried it, never parsed, rewritten or split -- sent as
 * written by `on.run`, its answer the database's own (the relation it reports, its columns as it says them). A text the
 * database cannot take is its own error, passed on. Run as every plan is (the C final audit's H9, 2026-11-12): its
 * target's database of `on`'s type, its target's session statements first (unless `established`), a target that
 * loads data refused, its columns read as the plan states them (none: the relation the database reports). Any other
 * plan is refused by name.
 */
export async function runAuthored<T>(plan: PlanText, on: { readonly databaseType: string; run(sql: PlannedSql): Promise<T> },
  o: { readonly established?: boolean } = {}): Promise<T> {
  return inRun('an authored statement', async () => {
    const root = read(plan).root;
    const result = root as { readonly _type?: string; readonly shape?: string; readonly columns?: readonly Column[]; readonly sql?: Sql } | undefined;
    if (result?._type !== 'tdsResult' || result.shape !== 'RELATION' || result.sql === undefined) {
      throw new PlanRefusal(`an authored statement's plan answers the relation its database reports, not a ${String(result?._type)}`);
    }
    if (required(result.columns, "its result's columns").length > 0) {
      throw new PlanRefusal("an authored statement's plan answers the relation its database reports, not declared columns");
    }
    if (result.sql.slots.length > 0) throw new PlanRefusal("an authored statement binds no value: it is the person's text, as written");
    const t = checkTarget(result.sql, { databaseType: on.databaseType, run: async () => [] }, o);
    if (o.established !== true) for (const statement of required(t.session, "its target's session")) await on.run(fromPlan(statement));
    return on.run(fromPlan(result.sql.statement));
  });
}

/** A per-key region of a keyed body (ExecutionPlan.Region): the text [start, end) written once per key. */
interface Region {
  readonly start: number; readonly end: number; readonly lead: string; readonly separator: string;
  readonly empty: string | null; readonly counters: readonly number[];
}
/** A keyed result (ExecutionPlan.Keyed): a dynamic pivot's keys statement, its outputs and its body. */
interface Keyed {
  readonly _type: 'keyed'; readonly keys: Sql; readonly keysOf: string; readonly keyFields: readonly string[];
  readonly outputs: readonly { readonly _type: string; readonly name?: number; readonly field: string; readonly column: Column }[];
  readonly perKeyAt: number; readonly body: Sql; readonly snapshot: string;
  readonly maxColumns: number | null;
}

/**
 * A keyed statement's text written for as many keys as `copies` (Java's PlanRunner.expand, the plan's one allowed edit at run,
 * the charter's A3(a)): the text outside its regions as it is; each region once per key (`lead` before the first copy,
 * `separator` between copies, the key's position at each counter; with no key `empty`, or the statement refused where it has
 * none).
 */
export function expandKeyed(body: Pick<Sql, 'statement' | 'regions'>, copies: number): string {
  const text = body.statement;
  let out = '';
  let from = 0;
  for (const r of body.regions ?? []) {
    out += text.slice(from, r.start);
    if (copies === 0) {
      if (r.empty === null) throw new PlanRefusal('a dynamic pivot with no fixed column found no key: its relation has no column');
      out += r.empty;
    } else {
      out += r.lead;
      for (let k = 0; k < copies; k++) {
        if (k > 0) out += r.separator;
        let at = r.start;
        for (const counter of r.counters) {
          out += text.slice(at, counter) + String(k);
          at = counter;
        }
        out += text.slice(at, r.end);
      }
    }
    from = r.end;
  }
  return out + text.slice(from);
}

/**
 * A KEYED RESULT run (Java's PlanRunner.keyedOn): the keys statement read (each row the key's text and each per-key
 * output's name), the body written for those keys and run, each by `run`; its answer the relation's columns in their own
 * order -- the first `perKeyAt` fixed ones, every key's per-key ones, the rest of the fixed ones. A raw grid's keys (the
 * columns its result reports) are a test body's, refused by name.
 */
async function keyedRows(keyed: Keyed, run: (sql: Sql, keys: readonly (readonly string[])[]) => Promise<readonly (readonly unknown[])[]>): Promise<PlanRows> {
  if (keyed.keysOf !== 'ROWS') throw new PlanRefusal("a raw grid's keyed result (its keys the columns its result reports) is not run here: the planner runs it");
  const perKey = keyed.outputs.filter((o) => o._type === 'perKey').length;
  const keys = (await run(keyed.keys, [])).map((row) => row.slice(0, perKey + 1).map((cell) => {
    if (typeof cell !== 'string') throw new PlanRefusal(`a keys row holds ${String(cell)}: the probe writes each key's text and names`);
    return cell;
  }));
  const fixed = keyed.outputs.length - perKey;
  const width = fixed + keys.length * perKey;
  if (keyed.maxColumns !== null && width > keyed.maxColumns) {
    throw new PlanRefusal(`a dynamic pivot of ${keys.length} keys answers ${width} columns, more than the database's ${keyed.maxColumns}`);
  }
  // the body's columns in its own order (its fixed ones first), then placed in the relation's
  const answered: Column[] = keyed.outputs.filter((o) => o._type === 'fixed').map((o) => o.column);
  keys.forEach((key) => {
    for (const o of keyed.outputs) {
      if (o._type === 'perKey') answered.push({ ...o.column, name: key[o.name!]! });
    }
  });
  const at = keyed.perKeyAt;
  const place = answered.map((_c, i) => (i < at ? i : i < fixed ? i + (width - fixed) : i - (fixed - at)));
  const inOrder: Column[] = new Array<Column>(width);
  answered.forEach((c, i) => { inOrder[place[i]!] = c; });
  // the copies' text raises the body's own sites: its regions copy its tokens
  const rows = byColumn(answered, await run(keyed.body, keys)).map((row) => {
    const placed = new Array<unknown>(width);
    row.forEach((cell, i) => { placed[place[i]!] = cell; });
    return placed;
  });
  return { columns: inOrder, rows };
}

/**
 * `sql`'s target, of this session's database type: its loads (its declared test data, a project's Data, a data:
 * source's session table) run where the host made a database for the target and established it there (B3:
 * `establish`); on the host's own session a target that loads data is refused by name -- never run against tables no
 * load made. A target whose list is absent is no plan of version 32.
 */
function checkTarget(sql: Sql, session: PlanSession, o: { readonly established?: boolean }): Target {
  const t = sql.target as Target & { database?: { _type?: string; connection?: { databaseType?: string; catalogs?: readonly { name: string }[] }; databaseType?: string } };
  const type = t.database?.connection?.databaseType ?? t.database?.databaseType;
  if (type !== session.databaseType) throw new PlanRefusal(`a plan of a ${String(type)} database is not run on this ${session.databaseType} one`);
  const catalogs = t.database?.connection?.catalogs ?? [];
  if (catalogs.length > 0) throw new PlanRefusal(`a plan whose tables are in the catalog ${catalogs.map((c) => c.name).join(', ')} is not run here: this session is signed in to none`);
  if (!Array.isArray(t.loads)) throw new PlanRefusal('a plan whose target names no loads list is not of this version');
  if (t.loads.length > 0 && o.established !== true) throw new PlanRefusal('a plan that loads data into its database first runs on a database the host made for it and established (establish): not on the host\'s own');
  return t;
}

/** Whether a plan's step is a load. */
function isLoad(s: Step): s is LoadNode {
  return s._type === 'load';
}

/** What a file's `format` does that databases do not all read alike, so that whoever sends the file checks its lines first. */
export function readUnlike(format: DataRef['format']): string | undefined {
  return format.escape !== undefined ? 'names an escape character' : format.skipped !== undefined ? 'leaves lines out at its top' : undefined;
}

/** What checks the lines of `ref`'s file, where databases do not all read them alike: refused by name where its host has
 *  no such check. A Parquet file is checked to be a whole one, where its host can. */
function linesCheck(ref: DataRef, files: HostFiles | undefined): HostFiles['lines'] {
  if (ref.format._type === 'parquet') return files?.lines;
  const unlike = readUnlike(ref.format);
  if (unlike === undefined) return undefined;
  if (files?.lines === undefined) throw new PlanRefusal(`the file '${ref.name}': its format ${unlike}, and this runner does not check such lines: the load command does`);
  return files.lines;
}

/** A load among a plan's steps, refused by name before anything is sent where this runner cannot deliver it: one that is
 *  not its sequence's own, and a file with lines that databases do not all read alike, where its host checks none. */
function checkLoadStep(load: LoadNode, files: HostFiles | undefined): void {
  if (load.cadence !== 'AT_STEP') throw new PlanRefusal(`a load among a plan's steps is AT_STEP, not ${load.cadence}`);
  for (const step of load.steps) {
    if (step._type !== 'file') continue;
    linesCheck((step as Extract<LoadStep, { _type: 'file' }>).ref, files);
  }
}

/** A step's SQL; refused by name for a step a host's program does not plan. */
function stepSql(s: Step): Sql {
  // an effect: one statement sent for what it does (a snapshot's copy: Boundary.snapCopy); a script of several is not run
  if (s._type === 'effect' && (s as { readonly script?: unknown }).script != null) throw new PlanRefusal("an effect's script is not run here");
  if (s._type === 'update' || s._type === 'effect' || s._type === 'check' || s._type === 'tdsResult') return (s as { readonly sql: Sql }).sql;
  throw new PlanRefusal(s._type === 'sequence' ? 'a sequence inside a sequence' : `a plan's step is an update, an effect, a check or a typed result, not a ${s._type}`);
}

/** A constant answer's rows (PlanRunner.constantRows' rule): a String's cell its text, a Boolean's `true` or `false`,
 *  an absent value null; any other column the planner never writes, refused by name. */
function constantCells(c: Extract<Step, { _type: 'constant' }>): (string | boolean | null)[][] {
  const [column] = c.columns;
  if (c.columns.length !== 1 || column === undefined) throw new PlanRefusal(`a constant answer is one column, not ${c.columns.length}`);
  const typed = c.cells.map((row) => row.map((text) => {
    if (text === null) return null;
    // the cell's kind by the column type's family (the one reader, types.ts), never by its name
    if (familyOf(column.type) === 'text') return text;
    if (isBoolean(column.type) && (text === 'true' || text === 'false')) return text === 'true';
    throw new PlanRefusal(`a constant answer of ${column.type} ('${text}'): the planner writes a String or a Boolean`);
  }));
  return typed;
}

/** The count a statement that changes the database answers: its one row's first value. */
function countOf(rows: readonly (readonly unknown[])[]): number {
  const v = rows[0]?.[0];
  const n = typeof v === 'bigint' ? Number(v) : typeof v === 'number' ? v : typeof v === 'string' ? Number(v) : NaN;
  if (!Number.isSafeInteger(n)) throw new Error(`the database answered a change with no count: ${JSON.stringify(rows[0] ?? null)}`);
  return n;
}

/** A typed result's rows as lite's JSON rows (`[{"value":2}]`: what the planner's JsonRowsWriter writes for the same
 *  rows), each cell as the host's driver read it: an integer (a bigint within a safe integer, a number), a text, a
 *  boolean, a null -- a write's answer is its count; any other cell (a date, a decimal, a float, a structure) is the
 *  planner's to spell by the plan's column facts (executeAnswer), not this runner's: refused by name, never guessed. */
function rowsOf(columns: readonly Column[], rows: readonly (readonly unknown[])[]): string {
  const cell = (c: Column, v: unknown): string => {
    if (v === null || v === undefined) return 'null';
    if (typeof v === 'boolean') return String(v);
    if (typeof v === 'string') return JSON.stringify(v);
    if (typeof v === 'bigint' && Number.isSafeInteger(Number(v))) return String(v);
    if (typeof v === 'number' && Number.isSafeInteger(v)) return String(v);
    throw new PlanRefusal(`the host's runner writes an integer, a text or a boolean cell, and '${c.name}' (${c.type}) holds ${typeof v}: the planner writes it (executeAnswer)`);
  };
  return `[${rows.map((r) => `{${columns.map((c, i) => `${JSON.stringify(c.name)}:${cell(c, r[i])}`).join(',')}}`).join(',')}]`;
}
