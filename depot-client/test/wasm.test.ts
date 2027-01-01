// The page's Depot: depot-server's rules compiled to WebAssembly with sdlc-server's, over the page's own
// versions -- held to the one suite; and the versions a site releases, read from its folder as they are opened.

import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

import { MemoryRecords } from '../../sdlc-client/src/records.ts';
import { WASM_API, WASM_DEPOT_API, wasmSdlcServer, type SdlcModule } from '../../sdlc-client/src/wasm-server.ts';
import { runfileDirUrl } from '../../tools/js/runfiles.mts';
import { releasedVersions } from '../src/model-home.ts';
import { conformance } from './conformance.ts';

const DIR = runfileDirUrl('SDLC_PAGE');
const runtime = await import(new URL('wasm-gc-module-runtime.js', DIR).href) as { load(src: string, options: unknown): Promise<SdlcModule> };
const module = await runtime.load(fileURLToPath(new URL('classes.wasm', DIR)), {
  stackDeobfuscator: { enabled: false },
  installImports(i: Record<string, unknown>) { i.teavmConsole = { putcharStdout() {}, putcharStderr() {} }; },
});
const page = await wasmSdlcServer(module, new MemoryRecords(), { userId: 'local', name: 'Local User' });

conformance("the page's Depot, compiled from Java", () => ({
  sdlc: { api: WASM_API, fetch: page.fetch },
  depot: { api: WASM_DEPOT_API, fetch: page.depotFetch },
}));

describe("a site's released versions", () => {
  it('are its index as the page opens, each one\'s files fetched as it is read, a file two of them name once', async () => {
    const index = { versions: [{ groupId: 'site', artifactId: 'desk', versionId: '1', files: ['model.pure', 'desk.pure'] },
      { groupId: 'site', artifactId: 'market', versionId: '1', title: 'The market', files: ['model.pure', 'market.pure'] }] };
    const fetched: string[] = [];
    const missing = new Set(['market.pure']);
    const site = async (url: string | URL | Request): Promise<Response> => {
      const file = String(url).split('/').pop()!;
      fetched.push(file);
      if (missing.has(file)) return new Response('', { status: 404 });
      return new Response(file === 'index.json' ? JSON.stringify(index) : `text of ${file}`);
    };
    const [desk, market] = await releasedVersions('http://site.invalid/releases', site as typeof fetch);
    assert.deepEqual(fetched, ['index.json']);
    assert.deepEqual(await desk!.files(), [{ path: 'model.pure', pureCode: 'text of model.pure' }, { path: 'desk.pure', pureCode: 'text of desk.pure' }]);
    assert.equal(market!.title, 'The market');
    await assert.rejects(market!.files(), /market\.pure answered 404/);
    missing.clear();
    assert.equal((await market!.files())[1]!.pureCode, 'text of market.pure', 'one not served then is asked for again');
    assert.deepEqual(fetched, ['index.json', 'model.pure', 'desk.pure', 'market.pure', 'market.pure']);
  });
});
