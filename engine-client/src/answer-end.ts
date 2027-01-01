// HOW LITE'S `query/run` ANSWER SAYS IT ENDED (lite's API v1 spec §4), one record in both its formats: after Arrow's own
// end marker (arrow-ipc.ts arrowIpcEnd), and as a failed JSON answer's last field. A record: it plans nothing and sends
// nothing (//engine-client:records).

/** `whole` and its row count (Arrow's alone: a whole JSON answer ends with its own brace), or `failed`, the rows written
 *  before the failure and its error (lite's refusal, `{kind, message, where?, raise?}`, read by its reader). */
export interface AnswerEnd {
  readonly end: 'whole' | 'failed';
  readonly rows: number;
  readonly error?: unknown;
}

/** `json` as that record, or undefined where it is in another shape. */
export function answerEnd(json: unknown): AnswerEnd | undefined {
  if (typeof json !== 'object' || json === null || Array.isArray(json)) return undefined;
  const o = json as Record<string, unknown>;
  const rows = o['rows'];
  const failed = o['end'] === 'failed';
  if (!(failed || o['end'] === 'whole') || !Number.isSafeInteger(rows) || (rows as number) < 0
    || Object.keys(o).some((k) => k !== 'end' && k !== 'rows' && k !== 'error') || ('error' in o) !== failed) {
    return undefined;
  }
  return failed ? { end: 'failed', rows: rows as number, error: o['error'] } : { end: 'whole', rows: rows as number };
}

/** A failed JSON answer's last field, after the bracket that closes its rows. */
const STATUS = '],"status":';

/** What a JSON answer says of its failure, or undefined where it says none (a whole answer; one whose connection was
 *  lost). The brace that would close a failed answer is never sent, so its status runs to the end of `text`. */
export function jsonFailedEnd(text: string): AnswerEnd | undefined {
  // the error's brace and the status's: a whole answer ends with its rows' bracket and its own brace
  if (!text.endsWith('}}')) return undefined;
  const at = text.lastIndexOf(STATUS);
  if (at < 0) return undefined;
  let json: unknown;
  try {
    json = JSON.parse(text.slice(at + STATUS.length));
  } catch {
    return undefined;
  }
  const end = answerEnd(json);
  return end?.end === 'failed' ? end : undefined;
}
