// THE SNOWFLAKE ACCOUNT A TEST BY HAND IS SENT TO: the one whose properties file the run names, as
// //core:history_loads_snowflake_test has it, a person signed in to it, and statements of a test's own.

import assert from 'node:assert/strict';
import { createHash, createPrivateKey, createPublicKey, randomUUID, sign } from 'node:crypto';
import { readFileSync } from 'node:fs';

import type { PageSnowflake } from '../src/doors/snowflake.ts';

// a Java properties file, which writes a colon or an equals sign after a backslash
const said = new Map(readFileSync(process.env.LEGENDLITE_PCT_CLOUD_PROPERTIES!, 'utf8').split('\n').filter((l) => !l.startsWith('#') && l.includes('='))
  .map((l) => [l.slice(0, l.indexOf('=')).trim(), l.slice(l.indexOf('=') + 1).trim().replace(/\\(.)/g, '$1')] as const));
const property = (name: string): string => said.get(name) ?? assert.fail(`the account's properties say no ${name}`);
const [, account, region, cloudType, role] = /\/\/([^.]+)\.([^.]+)\.([^.]+)\.snowflakecomputing\.com\/.*[?&]role=([^&]+)/.exec(property('snowflake.url'))
  ?? assert.fail("the account's address says its region, its cloud and a role");

/** The person signed in: the test's user, by a token its own key signs. */
export function signedIn(): PageSnowflake {
  const key = createPrivateKey({ key: readFileSync(property('snowflake.property.private_key_file')), passphrase: property('snowflake.property.private_key_file_pwd') });
  const print = createHash('sha256').update(createPublicKey(key).export({ type: 'spki', format: 'der' })).digest('base64');
  const user = `${account!.toUpperCase()}.${property('snowflake.property.user').toUpperCase()}`;
  const now = Math.floor(Date.now() / 1000);
  const text = [{ alg: 'RS256', typ: 'JWT' }, { iss: `${user}.SHA256:${print}`, sub: user, iat: now, exp: now + 1800 }]
    .map((part) => Buffer.from(JSON.stringify(part)).toString('base64url')).join('.');
  const token = `${text}.${sign('RSA-SHA256', Buffer.from(text), key).toString('base64url')}`;
  return { signIn: async () => ({ token, kind: 'KEYPAIR_JWT' }) };
}

/** The account as a model's connection says one. */
export const ACCOUNT = `type: Snowflake;
  specification: Snowflake { name: '${property('snowflake.database')}'; account: '${account}'; warehouse: '${property('snowflake.warehouse')}'; region: '${region}'; cloudType: '${cloudType}'; role: '${role}'; };
  auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };`;

/** The account as a model's connection `path` over `store` names it. */
export const connection = (path: string, store: string): string => `RelationalDatabaseConnection ${path}
{
  store: ${store}; ${ACCOUNT}
}
`;

const API = `https://${account}.${region}.${cloudType}.snowflakecomputing.com/api/v2/statements`;
const headers = async (on: PageSnowflake): Promise<Record<string, string>> => {
  const { token, kind } = await on.signIn({ account: new URL(API).host });
  return { Authorization: `Bearer ${token}`, 'X-Snowflake-Authorization-Token-Type': kind, Accept: 'application/json', 'Content-Type': 'application/json' };
};

/** What Snowflake says of a statement, by its handle, once it has ended. */
export async function endOf(on: PageSnowflake, handle: string): Promise<string> {
  for (;;) {
    const answer = await fetch(`${API}/${handle}`, { headers: await headers(on) });
    const { message } = await answer.json() as { readonly message: string };
    if (answer.status !== 202) return message;
    await new Promise((after) => { setTimeout(after, 500); });
  }
}

/** A statement of the test's own: its rows. */
export async function asked(on: PageSnowflake, statement: string): Promise<(string | null)[][]> {
  const answer = await fetch(API, { method: 'POST', headers: await headers(on),
    body: JSON.stringify({ statement, database: property('snowflake.database').toUpperCase(), warehouse: property('snowflake.warehouse').toUpperCase(), role: role!.toUpperCase() }) });
  const { data, message } = await answer.json() as { data?: (string | null)[][]; message?: string };
  assert.equal(answer.status, 200, String(message));
  return data ?? [];
}

/** A token as a person makes one on Snowflake's site (a programmatic access token), made for the test's user and this run: it may
 *  do what the test's role may, and for a quarter of an hour from any address. `gone` takes it away, and so does a signal that
 *  ends this process; one that a killed run leaves ends by itself in a day. */
export async function tokenMade(on: PageSnowflake): Promise<{ readonly token: string; readonly gone: () => Promise<void> }> {
  const name = `LEGEND_LITE_TEST_${randomUUID().slice(0, 8).toUpperCase()}`;
  const signals = ['SIGINT', 'SIGTERM'] as const;
  const stopped = (): void => { void gone().finally(() => process.exit(1)); };
  let there = true;
  const gone = async (): Promise<void> => {
    if (!there) return;
    await asked(on, `ALTER USER REMOVE PROGRAMMATIC ACCESS TOKEN ${name}`);
    there = false;
    for (const signal of signals) process.removeListener(signal, stopped);
  };
  for (const signal of signals) process.once(signal, stopped);
  try {
    const [made] = await asked(on, `ALTER USER ADD PROGRAMMATIC ACCESS TOKEN ${name} ROLE_RESTRICTION = '${role!.toUpperCase()}' DAYS_TO_EXPIRY = 1 MINS_TO_BYPASS_NETWORK_POLICY_REQUIREMENT = 15`);
    return { token: made![1]!, gone };
  } catch (e) {
    // it may have been made, and its answer lost
    await gone().catch(() => undefined);
    throw e;
  }
}
