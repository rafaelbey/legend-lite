// A DATA QUALITY RULE CHECKED FROM A PAGE (docs/designs/2026-12-24-data-quality-rules.md): how many rows break each of its
// validations, or how many objects each constraint it names of a class, or how many rows two relations that it compares do
// not hold alike, and as many of those as are asked for. A rule is a query as any other, so whatever runs the page's queries
// runs it (runs.ts).

import { parseExact } from '../exact-json.ts';
import type { RuleSource } from '../planner-sources.ts';
import type { RuleAsked } from '../requests.ts';
import type { LiteRuns } from './runs.ts';

/** An object that breaks a rule on a class: its value, and every constraint that it breaks, and that the objects it holds do:
 *  `path`, the way to one of those, each property and the place in its list. */
export interface BrokenObject {
  readonly value: unknown;
  readonly defects: readonly {
    readonly id: string; readonly message: string; readonly enforcementLevel: string; readonly ruleDefinerPath: string;
    readonly path: readonly { readonly propertyName: string; readonly index: number | null }[];
  }[];
}

/** What breaks a rule: `columns`, those of the rows, and each validation as the rule writes them: its name, how many rows
 *  break it, and those shown, none where none was asked for. A row names the validation it breaks (`DQ_RULE_NAME`) and has an
 *  id that is the same whenever the rule is checked (`DQ_LOGICAL_DEFECT_ID`). Of a comparison, itself by its own name: a row is
 *  what either side holds of it. Of a rule on a class, each constraint it names and how many objects break it: of the objects
 *  shown, `objects`, those that break this one. */
export interface RuleBreaks {
  readonly columns: readonly { readonly name: string; readonly type: string }[];
  readonly rules: readonly {
    readonly rule: string; readonly breaks: number; readonly rows: readonly (readonly unknown[])[];
    readonly objects: readonly BrokenObject[];
  }[];
}

/** The rule `asked` of `model`, its query written by `rules` and run by `runs`. A rule that names nothing to break is
 *  refused. */
export async function checkRule(runs: Pick<LiteRuns, 'queryRun'>, rules: RuleSource, model: string, asked: RuleAsked,
  signal?: AbortSignal): Promise<RuleBreaks> {
  const { query, runtime, rules: named, counts } = await rules.ruleQuery(model, asked);
  if (named.length === 0) throw new Error(`the data quality rule ${asked.rule} names no constraint, so nothing breaks it`);
  const { columns, rows } = await runs.queryRun(model, counts ?? query, runtime, {}, signal);
  const broken = counts === undefined ? []
    : (await runs.queryRun(model, query, runtime, {}, signal)).rows.map(([object]) => parseExact(object as string) as BrokenObject);
  const rule = columns.findIndex((c) => c.name === 'DQ_RULE_NAME');
  const count = columns.findIndex((c) => c.name === 'DEFECT_COUNT');
  const uncounted = <T>(row: readonly T[]): T[] => row.filter((_, i) => i !== count);
  return {
    columns: uncounted(columns),
    rules: named.map((name) => {
      const its = rows.filter((r) => r[rule] === name);
      return {
        rule: name,
        breaks: Number(its[0]?.[count] ?? 0),
        rows: asked.rows && counts === undefined ? its.map(uncounted) : [],
        objects: broken.filter((o) => o.defects.some((d) => d.path.length === 0 && d.id === name)),
      };
    }),
  };
}
