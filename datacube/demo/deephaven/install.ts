// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

// INSTALLING A DEPLOYMENT ON A DEEPHAVEN SERVER (docs/DEPLOYMENT_DESIGN_2026_11_14.md §9, step 3): a server's start is an
// install on an empty server. The deployment's plan for its live target (the planner's `deephaven` request, op `plan`:
// data, never code) is written beside lite's one fixed loader (core/src/main/deephaven/legend-loader.groovy), and the
// server's application runs the loader, which makes each table the plan lists and checks it against the plan before
// publishing it -- a table not as declared fails the start, naming it -- and then each view the plan lists. Node alone
// (node:fs).

import { copyFileSync, mkdirSync, writeFileSync } from 'node:fs';
import { basename, join } from 'node:path';

/** A deployment's plan for a Deephaven server, as the planner answers it (`DeephavenLoad.Plan.data`). */
export interface DeephavenPlan {
  readonly kind: 'legend.deephaven.load';
  readonly version: number;
  readonly deployment: string;
  readonly tables: readonly {
    readonly name: string;
    /** A topic on its brokers, or a delivered file at its URL. */
    readonly source: { readonly kind: 'topic'; readonly topic: string; readonly brokers: string }
      | { readonly kind: 'file'; readonly url: string };
    readonly format: string;
    readonly columns: readonly { readonly name: string; readonly type: string }[];
    readonly keep: { readonly kind: string; readonly key?: readonly string[] };
  }[];
  /** The materialized views the loader makes once the tables are, each after the views it reads: the request the
   *  planner wrote for the view's function, which the loader sends to its own server. After them, the access points of
   *  the data products the deployment deploys, made the same way (`trades::Desk.positions` as
   *  `trades__Desk__positions`). */
  readonly views: readonly {
    readonly name: string;
    readonly request: string;
    readonly ids: readonly number[];
    readonly columns: readonly { readonly name: string; readonly type: string }[];
    readonly reads: readonly string[];
  }[];
  /** The access points the server makes no table of, each with why: the loader says them in the server's log. */
  readonly unmade: readonly { readonly accessPoint: string; readonly why: string }[];
}

/** The plan the planner answered (its `deephaven` request, op `plan`: `OK` and the JSON, or `ERR` and why). */
export function planOf(answer: string): DeephavenPlan {
  if (!answer.startsWith('OK\n')) {
    throw new Error(`the planner refused the deployment: ${answer.split('\n').slice(2).join('\n') || answer}`);
  }
  return (JSON.parse(answer.slice(3)) as { readonly plan: DeephavenPlan }).plan;
}

/** The licence's warning, printed by every install (phase 4's design, question 1: the user, 2026-12-19, "put huge
 *  warnings in anywhere that defines input tables"): the loader makes the deployment's tables on the person's own
 *  server, source tables whose schemas the deployment's model defines, which the licence counts as input tables. The
 *  loader's top and its log say the same (core/src/main/deephaven/legend-loader.groovy), and docs/USING_DEEPHAVEN.md
 *  says more. */
export function licenceNotice(deployment: string): string {
  return [
    '='.repeat(100),
    'WARNING -- DEEPHAVEN IS NOT APACHE 2.0. The Deephaven server is under the Deephaven Community License.',
    'As lite reads its section 4, a firm may run the server for its own use, but may not let a third party',
    "define the schemas of the server's input tables, which the licence says include source tables. This",
    `install has the server make the tables of deployment ${deployment}: source tables whose schemas its`,
    'model defines. Deploy only models your own firm defines, or get a commercial licence from Deephaven',
    "first. Lite checks none of this. Read the licence itself, which comes with the server: this is lite's",
    'reading, not legal advice. More in docs/USING_DEEPHAVEN.md.',
    '='.repeat(100),
  ].join('\n');
}

/** What an install wrote: the application file a server runs, and the environment it runs with. */
export interface Installed {
  readonly app: string;
  readonly env: Readonly<Record<string, string>>;
}

/**
 * The deployment `plan` installed in `dir` for a Deephaven server's application mode: the plan, lite's `loader` (its
 * path) and the application file naming it first -- then `after`, files the same application runs once the tables are
 * made (a test's check). The server is started with the returned environment.
 */
export function installDeephaven(dir: string, plan: DeephavenPlan, loader: string, after: readonly string[] = []): Installed {
  console.warn(licenceNotice(plan.deployment));
  mkdirSync(dir, { recursive: true });
  const planFile = join(dir, 'plan.json');
  writeFileSync(planFile, JSON.stringify(plan));
  copyFileSync(loader, join(dir, 'legend-loader.groovy'));
  const files = ['legend-loader.groovy'];
  for (const f of after) {
    copyFileSync(f, join(dir, basename(f)));
    files.push(basename(f));
  }
  const app = join(dir, 'legend.app');
  writeFileSync(app, ['type=script', 'scriptType=groovy', 'enabled=true', 'id=legend.deployment',
    `name=${plan.deployment}, landed by legend-lite's loader`, ...files.map((f, i) => `file_${i}=${f}`), ''].join('\n'));
  return { app, env: { LEGEND_DEEPHAVEN_PLAN: planFile } };
}
