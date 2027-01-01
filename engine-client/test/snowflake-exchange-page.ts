// A PAGE OF A COMPANY'S, FOR A TEST (docs/designs/2026-12-24-server-auth-delegation.md, "Snowflake"): it lands a file on
// Snowflake, planned by lite's server and sent by the page's own door (src/doors/snowflake.ts), signed in with the token the
// company's service gives for the Kerberos ticket the browser sends it by itself.

import { runsOnSnowflake, type SnowflakeToken } from '../src/doors/snowflake.ts';
import { WasmGrammar } from '../src/legend/wasm-grammar.ts';

/** Where a page finds each: lite's server, the token service, and what stands in for Snowflake, where it does. */
interface Addresses { readonly lite: string; readonly exchange: string; readonly standIn?: string }

/** The company's deployment: a file's rows kept in `schema` of the account `specification` names. */
const model = (specification: string, schema: string): string => `###Lakehouse
Ingest feed::Trades Delta<CSV(parseHeader=true)> writeMode=AppendOnly datasetGroup=${schema}
[ TRADE( ID: Varchar(20)[1], QTY: BigInt[1] ) pk=[ ID ]; ]
Deployment feed::Deployed { deploys: [ feed::Trades ]; history: feed::Cloud; }
###Relational
Database feed::DB ( )
###Connection
RelationalDatabaseConnection feed::Cloud
{
  store: feed::DB; type: Snowflake; specification: Snowflake { ${specification} };
  auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };
}
`;

/** The deployment deployed, and the file at @LANDING/trades.csv landed: what the load says it did. */
async function land(at: Addresses, specification: string, schema: string): Promise<object> {
  const planner = new WasmGrammar({
    async ask(request) {
      if (request.kind !== 'deploymentPlan') throw new Error(`this page asks for no ${request.kind}`);
      const answer = await fetch(`${at.lite}/api/lite/v1/deployment/plan`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: request.request });
      return `${answer.ok ? 'OK' : 'ERR'}\n${await answer.text()}`;
    },
  });
  let token: Promise<SnowflakeToken> | undefined;
  const signIn = async (): Promise<SnowflakeToken> => {
    const answer = await fetch(at.exchange, { method: 'POST', credentials: 'include' });
    if (!answer.ok) throw new Error(`the token service answered ${answer.status}: ${await answer.text()}`);
    return await answer.json() as SnowflakeToken;
  };
  const { standIn } = at;
  const runs = runsOnSnowflake({
    signIn: () => token ??= signIn(),
    ...(standIn === undefined ? {} : { fetch: (input, init) => fetch(String(input).replace(/^https:\/\/[^/]+/, standIn), init) }),
  }, planner);
  await runs.deploymentRun(model(specification, schema), 'feed::Deployed', { deploy: {} });
  const { columns, rows } = await runs.deploymentRun(model(specification, schema), 'feed::Deployed',
    { load: { ingest: 'feed::Trades', request: 'eod', files: [{ dataset: 'TRADE', address: '@LANDING/trades.csv' }] } });
  return { columns: columns.map((c) => c.name), rows };
}

Object.assign(globalThis, { land });
