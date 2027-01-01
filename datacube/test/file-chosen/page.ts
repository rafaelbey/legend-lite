// A PAGE ON WHICH A PERSON CHOOSES A FILE AND LOADS IT INTO SNOWFLAKE BY WAY OF S3 (on-s3.mjs, beside this, drives it and says
// what is checked): the client's own door with the planner in WebAssembly, handed a token and a link by whoever serves it.

import { runsOnSnowflake, type FileLink, type SnowflakeToken } from '../../../engine-client/src/doors/snowflake.ts';
import { answer, type PlannerModule } from '../../../engine-client/src/legend/planner-answer.ts';
import { WasmGrammar } from '../../../engine-client/src/legend/wasm-grammar.ts';
// @ts-ignore the module's runtime, served beside the page from //wasm:planner
import { load } from './wasm-gc-module-runtime.js';

/** What the page is served with. */
interface Served {
  signIn(): Promise<SnowflakeToken>;
  link(file: { readonly name: string; readonly size: number; readonly digest: string }): Promise<FileLink>;
  loads(): Promise<{ readonly model: string; readonly deployment: string; readonly ingest: string; readonly dataset: string }>;
}

const served = window as unknown as Served;
const [chosen, button, said] = ['chosen', 'load', 'said'].map((id) => document.getElementById(id)!) as [HTMLInputElement, HTMLButtonElement, HTMLElement];

const module = await load('./classes.wasm', { stackDeobfuscator: { enabled: false },
  installImports: (i: Record<string, unknown>) => { i.teavmConsole = { putcharStdout() {}, putcharStderr() {} }; } }) as PlannerModule;
const planner = new WasmGrammar({ ask: async (request) => answer(module, request) });
const runs = runsOnSnowflake({ signIn: served.signIn, link: served.link }, planner);
{
  const { model, deployment } = await served.loads();
  await runs.deploymentRun(model, deployment, { deploy: {} });
}

button.addEventListener('click', async () => {
  said.textContent = '';
  const file = chosen.files![0]!;
  const { model, deployment, ingest, dataset } = await served.loads();
  try {
    const { rows } = await runs.deploymentRun(model, deployment,
      { load: { ingest, files: [{ dataset, name: file.name, bytes: new Uint8Array(await file.arrayBuffer()) }] } });
    said.textContent = JSON.stringify(rows);
  } catch (e) {
    said.textContent = (e as Error).message;
  }
});
button.disabled = false;
