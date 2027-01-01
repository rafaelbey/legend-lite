// WHAT A PERSON MAY ASK OF A DEPLOYMENT IN THE SOURCE PICKER (ui/deployment-commands.ts), from its model, and what a command
// answers in plain words. The commands are the page's (services.ts `LocalEngine.runs`): this knows no database.

import type { PageCommand } from '../../../engine-client/src/doors/deployment.ts';
import type { LiteRuns } from '../../../engine-client/src/doors/runs.ts';
import type { ProjectTable } from '../lite-planner.ts';
import type { AskedCommand, DeploymentAsks, SaidLine } from '../ui/deployment-commands.ts';
import { documentForm, documentOf } from './batch-document.ts';

type Answer = Awaited<ReturnType<LiteRuns['deploymentRun']>>;
type Rows = Pick<Answer, 'columns' | 'rows'>;

/** `deployment`'s, over the `elements` and `tables` of its `model`; `landed` told once a command has. */
export function deploymentAsks(model: string, deployment: string, elements: readonly unknown[], tables: readonly ProjectTable[], runs: LiteRuns, landed: () => void): DeploymentAsks {
  const its = tables.filter((t) => !t.accessPoint && t.on.includes(deployment));
  const ingests = (view: boolean): string[] => [...new Set(its.filter((t) => t.view === view).map((t) => t.of))];
  const all = elements as readonly { readonly _type: string; readonly package?: string; readonly name: string; readonly batchAttributesType?: string }[];
  const path = (e: (typeof all)[number]): string => (e.package ? `${e.package}::${e.name}` : e.name);
  const document: DeploymentAsks['document'] = (ingest) => {
    const cls = all.find((e) => e._type === 'ingestDefinition' && path(e) === ingest)?.batchAttributesType;
    return cls === undefined ? undefined : documentForm(elements, cls);
  };
  return {
    loads: ingests(false).map((ingest) => ({ ingest, datasets: its.filter((t) => t.of === ingest && !t.view).map((t) => t.name) })),
    refreshes: ingests(true),
    document,
    run: async (command) => {
      try {
        const answer = await runs.deploymentRun(model, deployment, await given(command, document));
        landed();
        // lite's server says no columns of an answer that has no rows: what was asked for says whose it is
        const made = 'deploy' in command && answer.rows.length === 0 ? [{ text: 'Its tables are made.' }] : [];
        return { lines: [...made, ...commandSaid(answer)] };
      } catch (e) {
        if ((e as { readonly kind?: string }).kind === 'OUTCOME_UNKNOWN') {
          landed();
          return { lines: [{ text: (e as Error).message, bad: true }] };
        }
        const anyway = allTheSame(command, e);
        return { refused: true, lines: [{ text: `Nothing landed: ${words(e, anyway)}`, bad: true, ...(anyway ? { anyway } : {}) }] };
      }
    },
  };
}

async function given(command: AskedCommand, document: DeploymentAsks['document']): Promise<PageCommand> {
  if ('deploy' in command) return command;
  const { typed = new Map<string, string>(), ...its } = command;
  const attributes = documentOf(document('load' in its ? its.load.ingest : its.refresh.ingest)?.fields ?? [], typed);
  const says = attributes === undefined ? {} : { attributes };
  if (!('load' in its)) return { refresh: { ...its.refresh, ...says } };
  const { files, ...load } = its.load;
  return { load: { ...load, ...says, files: await Promise.all(files.map(async ({ dataset, file }) => ({ dataset, name: file.name, bytes: new Uint8Array(await file.arrayBuffer()) }))) } };
}

/** `command` given again to do what `e` refused, where that is a person's to say: a table left with few rows or none, or
 *  views refreshed while they wait. One that followed another is now asked for by hand, so views that wait refuse it. */
function allTheSame(command: AskedCommand, e: unknown): SaidLine['anyway'] {
  if ('deploy' in command) return undefined;
  const { kind, operands = [] } = e as { readonly kind?: string; readonly operands?: readonly { readonly string?: string }[] };
  if ((kind === 'FILE_COLUMN_MISSING' || kind === 'FILES_COLUMN_MISSING') && 'load' in command && operands[1]?.string !== undefined) {
    const mayBeMissing = [...command.load.mayBeMissing ?? [], ...operands[1].string.split(', ')];
    return { label: 'Load it anyway', command: { ...command, load: { ...command.load, mayBeMissing } } };
  }
  // an empty file whose rows alone say its day says nothing of any, whatever its load says
  const of = kind === 'FILE_EMPTY' ? operands[1] : kind === 'SNAPSHOT_EMPTY' && operands.length === 1 || kind === 'SNAPSHOT_TOO_SMALL' ? operands[0] : undefined;
  if (of?.string !== undefined) {
    const tables = (was: readonly string[] = []): { readonly mayBeEmpty: readonly string[] } => ({ mayBeEmpty: [...was, of.string!] });
    if ('load' in command) return { label: 'Load it anyway', command: { ...command, load: { ...command.load, ...tables(command.load.mayBeEmpty) } } };
    const { barrier, ...refresh } = command.refresh;
    return { label: 'Refresh it anyway', command: { ...command, refresh: { ...refresh, ...(barrier === 'ignore' ? { barrier } : {}), ...tables(refresh.mayBeEmpty) } } };
  }
  return kind === 'BARRIER_DOES_NOT_HOLD' && 'refresh' in command ? ignored(command) : undefined;
}

const ignored = (command: Extract<AskedCommand, { readonly refresh: unknown }>): SaidLine['anyway'] =>
  ({ label: 'Refresh them anyway', command: { ...command, refresh: { ...command.refresh, barrier: 'ignore' } } });

/** Why `e` refused: without how a command line says to go on, where the window's own button does. */
function words(e: unknown, anyway: SaidLine['anyway']): string {
  const said = e instanceof Error ? e.message : String(e);
  return anyway ? said.replace(/(: say that it may( be( missing)?)?)? \("[^)]*\)$/, '') : said;
}

/** What a command and all that followed it did, a line each. */
export function commandSaid(answer: Answer): SaidLine[] {
  return [
    ...rowsSaid(answer),
    ...answer.next.flatMap((n): SaidLine[] => {
      if ('answer' in n) return waiting(n) ?? rowsSaid(n.answer);
      if (n.name === undefined) return [{ text: `No views were refreshed after it: ${n.failed}`, bad: true }];
      const anyway = allTheSame(n.command as AskedCommand, n.cause);
      return [{ text: `The views of ${n.name} were not refreshed: ${words(n.cause, anyway)}`, bad: true, ...(anyway ? { anyway } : {}) }];
    }),
    ...(answer.kept === undefined ? [] : [{ text: answer.kept }]),
  ];
}

/** That the views of an ingest wait for its barrier, and over what; undefined where they do not. */
function waiting({ name, command, answer: { columns, rows } }: Extract<Answer['next'][number], { readonly answer: unknown }>): SaidLine[] | undefined {
  const at = columns.findIndex((c) => c.name === 'waits_for');
  const waits = at < 0 ? [] : rows.map((r) => r[at]).filter((w) => w !== null);
  if (waits.length === 0) return undefined;
  const anyway = 'refresh' in command ? ignored(command) : undefined;
  return [{ text: `The views of ${name} wait for their barrier, which was given ${waits.join('; ')}.`, ...(anyway ? { anyway } : {}) }];
}

function rowsSaid({ columns, rows }: Rows): SaidLine[] {
  const deployed = columns.some((c) => c.name === 'access_point');
  return rows.map((row) => {
    const of = Object.fromEntries(columns.map((c, i) => [c.name, row[i]]));
    if (deployed) {
      return { text: ['view', 'function'].includes(of['kind'] as string) ? `${of['access_point']} is deployed as the ${of['kind']} ${of['name']}.`
        : `${[of['access_point'], of['name']].filter((n) => n !== null).join(', ')}: ${of['kind']}.` };
    }
    if (of['already_landed'] === true) return { text: `${of['dataset']} ${'read' in of ? 'was up to date' : 'had landed already'}, as batch ${of['batch']}: nothing changed.` };
    const counts = `${of['incoming']} read, ${of['inserted']} added, ${of['updated']} changed, ${of['terminated']} ended`;
    return { text: `${of['dataset']}: batch ${of['batch']} landed. Rows: ${counts}.${of['not_read'] ? ` Not read: ${of['not_read']}.` : ''}${of['no_deletes'] ? ` No row is deleted: ${of['no_deletes']}.` : ''}` };
  });
}
