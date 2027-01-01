// A DESK LIVE IN THE TAB, as DataCube's page offers one among its Examples: a project the site releases
// (demo/releases/index.json), its page, and the rows of the project's data space made by a world simulated in the tab. A
// desk is an entry in desks.ts; what every desk shares is here.
//
// ITS PAGE IS A SAVED PAGE, a file among the project's that no code writes. To change it, open the desk in DataCube, change
// it there, and keep what File ▸ Export Page File… writes in the file's place.
//
// The page that offers a desk fetches this at its start, so it is small and starts nothing: the desk's file is fetched when
// it is opened, and its world's code is fetched and its world begun when a grid on the tab's context first reads its rows
// -- the desk opened from Open…'s Examples, or a page of one's own over it.

import type { openDuckDbInTab } from '../../engine-client/src/doors/tab-duckdb.ts';
import type { Services } from '../src/app/services.ts';
import type { ExamplePage } from '../src/examples/catalog.ts';
import type { LitePlanner } from '../src/lite-planner.ts';
import type { LiveStarted } from '../src/live-in-tab.ts';
import { readPage, type PageDocument } from '../src/page-document.ts';
import { runOn } from '../src/run-on.ts';

/** The tab's DuckDB, as its door hands it. */
export type DuckDbInTab = Awaited<ReturnType<typeof openDuckDbInTab>>;

/** What a desk's world is started with: the desk's model, and the page's planner and database. */
export interface InTab {
  readonly model: string;
  readonly planner: LitePlanner;
  readonly duck: DuckDbInTab;
}

export interface LiveDesk {
  /** Among Open…'s Examples (`#example=<id>`). */
  readonly id: string;
  readonly project: { readonly groupId: string; readonly artifactId: string; readonly versionId: string };
  /** The data space its saved queries name. */
  readonly space: string;
  /** Open…'s words for it, by the space's context it is written on: the tab's own first. */
  readonly words: Readonly<Record<string, Pick<ExamplePage, 'label' | 'about'>>>;
  /** Where the tab's rows are read: the tab's context's runtime, and the deployment that lands them. */
  readonly on: readonly string[];
  start(tab: InTab): Promise<Omit<LiveStarted, 'model'>>;
  /** Its page's file, by its address beside the page that offers it. */
  readonly page: string;
}

export interface DeskHost {
  readonly services: Services;
  readonly planner: LitePlanner;
  readonly duck: DuckDbInTab;
  /** The execution context the deployment runs each data space on, by its path (config.json `contexts`): a desk's absent,
   *  its data space's default. */
  readonly contexts: Readonly<Record<string, string>>;
}

/** `desks` as the page offers them, each one's stores served live in the tab. */
export function openDesks(desks: readonly LiveDesk[], { services, planner, duck, contexts }: DeskHost): ExamplePage[] {
  const { modelHome, engine } = services;
  if (modelHome === undefined) throw new Error('a desk\'s project is found in the model home: this page reaches none (config.json `depot`)');
  return desks.map((desk) => {
    // its version's text, read once from the model home, as its saved queries read it
    let reading: Promise<string> | undefined;
    const model = (): Promise<string> => (reading ??= Promise.all([import('../../depot-client/src/model-text.ts'), modelHome.connect()])
      .then(([{ modelText }, home]) => modelText(home.depot, desk.project.groupId, desk.project.artifactId, desk.project.versionId)));
    let started: Promise<LiveStarted> | undefined;
    engine.local?.live.serve({
      on: desk.on,
      start: () => (started ??= model().then(async (text) => ({ model: text, ...await desk.start({ model: text, planner, duck }) }))),
    });
    const context = contexts[desk.space];
    const words = context === undefined ? Object.values(desk.words)[0] : desk.words[context];
    if (words === undefined) throw new Error(`${desk.space} has no context '${context}': its contexts are ${Object.keys(desk.words).join(', ')}`);
    return { id: desk.id, ...words, build: () => saved(desk, context) };
  });
}

/** `desk`'s page, its saved queries run on the data space's `context` (absent: the one the file names). */
async function saved(desk: LiveDesk, context: string | undefined): Promise<PageDocument> {
  const file = await fetch(desk.page);
  if (!file.ok) throw new Error(`the page of ${desk.id} was not read: ${file.url} answered ${file.status}`);
  const page = readPage(await file.text());
  return context === undefined ? page : runOn(page, desk.space, context);
}
