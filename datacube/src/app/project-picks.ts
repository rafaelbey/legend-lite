// THE PICKER'S SECTIONS OVER A PROJECT, over the page's services (app/sources.ts `pick`): a project of the model home,
// read once by the page's compiler, and what a person opens of it as a query's record. Fetched when one is first shown.

import { SNAPSHOT } from '../../../depot-client/src/wire.ts';
import { lambda } from '../../../pure-protocol/src/index.ts';
import { tableSaid, type TableRef } from '../../../query-store/src/context.ts';
import { deploymentFor, modelShelf, tableShelf } from '../project-sources.ts';
import { whereRuns } from '../roads.ts';
import { deploymentSection, projectSection, type ProjectSection } from '../ui/project-sections.ts';
import type { PickerParts, pickSource } from '../ui/source-picker.ts';
import { deploymentAsks } from './deployment-asks.ts';
import type { QueryReading, Services } from './services.ts';
import type { ProjectAt, SavedQueryRecord } from './sources.ts';

export { classSection } from '../ui/project-sections.ts';

const WORDS: Readonly<Record<'models' | 'tables', Pick<ProjectSection<unknown>, 'heading' | 'lead' | 'place'>>> = {
  models: {
    heading: 'Open a model', place: 'Data space',
    lead: 'A class of a project: its data space says how it is mapped and where its rows are.',
  },
  tables: {
    heading: 'Open a table', place: 'Deployment',
    lead: 'A project’s datasets and access points, read where a deployment loads them.',
  },
};

/** The Models section, or the Tables, over the projects of the page's model home -- each read by `read`, its model's
 *  text and elements -- what is chosen opened as a query's record: a table's, on its deployment; `landed` told once a
 *  deployment's command has. */
export function projectPick<T>(kind: 'models' | 'tables', services: Services,
  read: (at: ProjectAt) => Promise<{ readonly text: string; readonly elements: readonly unknown[] }>,
  open: (record: SavedQueryRecord, deployment: string | undefined) => Promise<T>, landed: () => void): (p: PickerParts<T>) => void {
  const { engine: { reading, local }, modelHome } = services;
  const model = reading.project;
  if (!modelHome || !local || !model) throw new Error('unreachable: a page offers these where it has a model home and a planner of its own');
  const projects = new Map<string, ProjectAt>();
  const listed = (at: ProjectAt, title: string): { id: string; title: string } => {
    const id = `${at.groupId}:${at.artifactId}:${at.versionId}`;
    projects.set(id, { groupId: at.groupId, artifactId: at.artifactId, versionId: at.versionId });
    return { id, title };
  };
  return (p) => projectSection(p, {
    ...WORDS[kind],
    // the versions the site releases, then every other project of the model home at its head
    projects: async () => {
      const { released, depot } = await modelHome.connect();
      const others = (await depot.projects()).filter((q) => !released.some((r) => r.groupId === q.groupId && r.artifactId === q.artifactId));
      return [...released.map((r) => listed(r, r.title)),
        ...others.map((q) => listed({ ...q, versionId: SNAPSHOT }, `${q.groupId}:${q.artifactId}`))];
    },
    shelf: async (project) => {
      const { text, elements } = await read(projects.get(project)!);
      const runs = whereRuns(elements, reading.roads);
      return kind === 'models' ? modelShelf(elements, (...of) => model.mapped(text, ...of), runs) : tableShelf(elements, await model.tables(text), runs);
    },
    open: async (project, place, offer, values) => {
      const { query, executionContext } = await offer.read(values, (text) => reading.parse(text));
      const content = await local.planner.print(lambda([], query), 'standard');
      return open({ name: offer.name, ...projects.get(project)!, content, executionContext, defaultParameterValues: [] },
        kind === 'tables' ? place : undefined);
    },
    ...(kind === 'tables' ? { asks: async (project: string, deployment: string) => {
      const { text, elements } = await read(projects.get(project)!);
      const runs = await local.runs(text, deployment);
      return runs && deploymentAsks(text, deployment, elements, await model.tables(text), runs, landed);
    } } : {}),
  });
}

/** The deployment the query `name` reads `table` on: the one that loads it and opens here, or of several the person's choice, asked in
 *  the picker's `window` (handed in: imported here, it would leave the page's first chunk for one of its own), each with
 *  where it runs. */
export async function deploymentPick(window: typeof pickSource, name: string, table: TableRef, reading: QueryReading, model: string): Promise<string> {
  const said = tableSaid(table);
  return deploymentFor(table, await reading.project!.tables(model), async (on) => {
    const runs = whereRuns(await reading.elements(model), reading.roads);
    const opens = on.filter((id) => runs(id).why === undefined);
    if (opens.length === 1) return opens[0]!;
    if (opens.length === 0) throw new Error(`${said} cannot be read: ${on.map((id) => `${id}: ${runs(id).why}`).join('; ')}`);
    return window<string>(document, {
      purpose: 'open', reason: `“${name}” reads ${said}, which ${on.length} deployments load.`,
      sections: { tables: () => Promise.resolve((p) => deploymentSection(p, said, on.map((id) => ({ id, ...runs(id) })))) },
    });
  });
}
