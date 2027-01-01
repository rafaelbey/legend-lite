// A DESK'S SAVED PAGE, CHECKED (demo/live-desk.ts): its file is what DataCube writes, and every grid of it reads the desk's
// own project over its data space, each source of the columns the compiler gives it now.

import assert from 'node:assert/strict';

import type { LitePlanner } from '../src/lite-planner.ts';
import { pageToJson, readPage } from '../src/page-document.ts';

interface SavedSource {
  readonly query: {
    readonly content: string; readonly groupId: string; readonly artifactId: string; readonly versionId: string; readonly executionContext: unknown;
  };
  readonly columns: readonly { readonly name: string; readonly type: string }[];
}

/** Each grid's source, by its id. */
const sourcesOf = (file: string): readonly (readonly [string, SavedSource])[] =>
  readPage(file).cubes.map(({ id, cube }) => [id, cube.source as unknown as SavedSource] as const);

/** The queries a desk's page reads, each once. */
export const readsOf = (file: string): string[] => [...new Set(sourcesOf(file).map(([, s]) => s.query.content))];

/** `file` held to the desk's model as `planner` compiles it; `of`: how a source calls one of the model's functions. */
export async function checkDeskFile(file: string, planner: LitePlanner, { of, project, space, context }: {
  readonly of: RegExp; readonly project: Readonly<Record<'groupId' | 'artifactId' | 'versionId', string>>; readonly space: string; readonly context: string;
}): Promise<void> {
  assert.equal(pageToJson(readPage(file)), file, 'the file is what DataCube writes: File \u25b8 Export Page File\u2026 makes it');
  const compiled = new Map(await Promise.all(readsOf(file).map(async (text) =>
    [text, (await planner.relationType(await planner.parse(`|${text}`))).map((c) => ({ name: c.name, type: c.type }))] as const)));
  for (const [id, { query, columns }] of sourcesOf(file)) {
    const { content, executionContext, groupId, artifactId, versionId } = query;
    assert.match(content, of, id);
    assert.deepEqual({ groupId, artifactId, versionId }, project, id);
    assert.deepEqual(executionContext, { _type: 'dataSpaceExecutionContext', dataSpacePath: space, executionKey: context }, id);
    assert.deepEqual(columns, compiled.get(content), `${id}: ${content}`);
  }
}
