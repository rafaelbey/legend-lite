// THE RUNNERS' SHARED CASES, as a page's runners are given them (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md):
// each command of test/fixtures/deployment-cases.json handed to a door as a page hands it one, then what it answers and what
// the database holds. Java's runner passes the same file (//core:deployment_cases_test).

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { describe, it } from 'node:test';

import { runfileFromEnv } from '../../tools/js/runfiles.mts';
import type { RunAnswer } from '../src/doors/command-run.ts';
import { heldFile, type HeldFile, type PageCommand, type PageFile } from '../src/doors/deployment.ts';
import type { PlanRows } from '../src/plan-runner.ts';
import { checkRule } from '../src/doors/rule-check.ts';
import type { CommandRows, LiteRuns } from '../src/doors/runs.ts';
import type { PlanText } from '../src/planned-sql.ts';
import type { DeploymentSource, RuleSource } from '../src/planner-sources.ts';

interface CaseFile { readonly dataset: string; readonly name: string; readonly text?: string; readonly base64?: string; readonly handed?: string }
type Break = readonly [rule: string, breaks: number, rows: readonly (readonly [id: unknown, digest: unknown])[]];
type Broken = readonly [constraint: string, breaks: number, objects: readonly (readonly [id: unknown, broken: readonly string[]])[]];
interface Step {
  readonly says: string;
  readonly check?: { readonly rule: string; readonly rows?: number };
  readonly breaks?: readonly Break[];
  readonly broken?: readonly Broken[];
  readonly command: { readonly load: { readonly files: readonly CaseFile[]; readonly ingest: string } } | { readonly refresh: { readonly ingest: string } } | { readonly deploy: Record<string, never> };
  readonly answer?: readonly (readonly unknown[])[];
  readonly refused?: string;
  readonly next?: readonly { readonly name?: string; readonly answer?: readonly (readonly unknown[])[]; readonly refused?: string }[];
  readonly failed?: true;
  readonly tables: readonly { readonly sql: string; readonly rows: readonly (readonly unknown[])[] }[];
}
interface Fixture {
  readonly model: string;
  readonly deployment: string;
  readonly cases: readonly { readonly name: string; readonly deployment?: string; readonly deployed?: string | null; readonly steps: readonly Step[] }[];
}

const FIXTURE = JSON.parse(readFileSync(runfileFromEnv('DEPLOYMENT_CASES'), 'utf8')) as Fixture;

/** How many there are: each is given a place of its own (`sharedCases`). */
export const CASES = FIXTURE.cases.length;

/** The cases' model, its deployment's history kept on `connection`. */
export const modelOn = (connection: string): string => FIXTURE.model.replace('{CONNECTION}', connection);
export const MODEL = modelOn("type: DuckDB; specification: DuckDB { path: 'history.duckdb'; }; auth: Test;");
export const DEPLOYMENT = FIXTURE.deployment;
/** The command that makes a deployment's tables, which each load and refresh lands in. */
export const DEPLOY: PageCommand = { deploy: {} };

/** A load of the trades in `text`, as a page gives it, and one such text. */
export const trades = (text: string): PageCommand =>
  ({ load: { ingest: 'feed::Trades', files: [{ dataset: 'TRADE', name: 'trades.csv', bytes: new TextEncoder().encode(text) }] } });
export const TWO = 'ID,SYMBOL,QTY,PX,AT\na,AAPL,10,190.25,\nb,MSFT,5,,\n';

/** An empty database of a case's own, reached by one of the page's doors. */
export interface Place {
  /** A command given to the door whole. */
  command(deployment: string, command: PageCommand): Promise<RunAnswer<CommandRows>>;
  /** What runs the page's queries on it. */
  readonly runs: Pick<LiteRuns, 'queryRun'>;
  /** A command's plan, and the files its run is handed. */
  run(plan: PlanText, files: readonly HeldFile[]): Promise<PlanRows>;
  rows(sql: string): Promise<readonly (readonly unknown[])[]>;
  /** The files kept for a command: none once it has ended. */
  kept(): readonly string[];
}

const bytesOf = (f: CaseFile, text = f.text): Uint8Array =>
  (text === undefined ? new Uint8Array(Buffer.from(f.base64!, 'base64')) : new TextEncoder().encode(text));

/** What a step's command answers, given to the door as a page gives it. */
async function answer(at: Place, planner: DeploymentSource, deployment: string, command: Step['command']): Promise<RunAnswer<CommandRows>> {
  if (!('load' in command)) return at.command(deployment, command);
  const { files, ...asked } = command.load;
  const file = (f: CaseFile, text = f.text): PageFile => ({ dataset: f.dataset, name: f.name, bytes: bytesOf(f, text) });
  if (files.every((f) => f.handed === undefined)) return at.command(deployment, { load: { ...asked, files: files.map((f) => file(f)) } });
  // the run handed another file than its plan names: the door plans what it hands, so its two halves are asked apart
  const said = (await Promise.all(files.map((f) => heldFile(file(f))))).map(({ dataset, name, size, digest }) => ({ dataset, name, size, digest }));
  const { plan } = await planner.deploymentPlan(MODEL, deployment, { load: { ...asked, files: said } });
  return { ...await at.run(plan, await Promise.all(files.map((f) => heldFile(file(f, f.handed ?? f.text))))), next: [] };
}

/** What breaks the rule a step asks for, as the case says it: each row by its ID, a comparison's by its source's, beside the
 *  id it has everywhere. */
async function breaks(at: Place, planner: RuleSource, deployment: string, check: NonNullable<Step['check']>): Promise<readonly Break[]> {
  const { columns, rules } = await checkRule(at.runs, planner, MODEL, { ...check, deployment });
  const [id, digest] = [/^ID(_SOURCE)?$/, /^DQ_LOGICAL_DEFECT_ID$/].map((name) => columns.findIndex((c) => name.test(c.name)));
  return rules.map(({ rule, breaks: n, rows }) => [rule, n, byId(rows.map((r) => [r[id!], r[digest!]] as const))]);
}

/** And of a rule on a class, which names its own place to run: each object by its id, beside every constraint it breaks. */
async function broken(at: Place, planner: RuleSource, check: NonNullable<Step['check']>): Promise<readonly Broken[]> {
  return (await checkRule(at.runs, planner, MODEL, check)).rules.map(({ rule, breaks: n, objects }) =>
    [rule, n, byId(objects.map((o) => [(o.value as { readonly id: unknown }).id, o.defects.map((d) => d.id)] as const))]);
}

const byId = <T extends readonly [unknown, unknown]>(shown: readonly T[]): readonly T[] => shown.toSorted((a, b) => Number(a[0]) - Number(b[0]));

/** What the run went on to is what the step says: what each answered, or words its failure holds. */
function wentOn(went: RunAnswer<CommandRows>['next'], step: Step): void {
  assert.deepEqual(went.map((n) => n.name), (step.next ?? []).map((n) => n.name), step.says);
  for (const [i, n] of went.entries()) {
    const says = step.next![i]!;
    if ('answer' in n) assert.deepEqual(n.answer.rows, says.answer, `${step.says}: ${n.name}`);
    else assert.ok(says.refused !== undefined && n.failed.includes(says.refused), `${step.says}: ${n.name}: ${n.failed}`);
  }
  assert.equal(went.some((n) => 'failed' in n), step.failed ?? false, step.says);
}

/** Every case, by the runner that `by` names, each on a database `opened` for it. */
export function sharedCases(by: string, planner: () => DeploymentSource & RuleSource, opened: () => Promise<Place>): void {
  describe(`the shared cases, by ${by}`, () => {
    assert.ok(FIXTURE.cases.length > 0, 'the file holds cases');
    for (const one of FIXTURE.cases) {
      it(one.name, async () => {
        const deployment = one.deployment ?? DEPLOYMENT;
        const at = await opened();
        const { deployed = deployment } = one;
        if (deployed !== null) await at.command(deployed, DEPLOY);
        for (const step of one.steps) {
          if (step.check !== undefined) {
            if (step.broken !== undefined) assert.deepEqual(await broken(at, planner(), step.check), step.broken, step.says);
            else assert.deepEqual(await breaks(at, planner(), deployment, step.check), step.breaks, step.says);
          } else if (step.refused !== undefined) {
            await assert.rejects(answer(at, planner(), deployment, step.command), (e: Error) => {
              assert.ok(e.message.includes(step.refused!), `${step.says}: ${e.message}`);
              return true;
            });
          } else {
            const answered = await answer(at, planner(), deployment, step.command);
            assert.deepEqual(answered.rows, step.answer, step.says);
            wentOn(answered.next, step);
          }
          for (const t of step.tables) assert.deepEqual(await at.rows(t.sql), t.rows, `${step.says}: ${t.sql}`);
          assert.deepEqual(at.kept(), [], `${step.says}: no file is kept`);
        }
      });
    }
  });
}
