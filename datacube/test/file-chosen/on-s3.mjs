// A FILE CHOSEN ON THE COMPUTER, SENT TO S3 AND LOADED BY SNOWFLAKE FROM THERE, the whole way once (docs/CLOUD_SESSIONS.md, "The
// S3 bucket of the load tests"): a real browser and page (page.ts), the links lite's server gives, a private bucket, a Snowflake
// account. By hand alone:
//
//   DB_AWS_ACCESS_KEY_ID=... DB_AWS_SECRET_ACCESS_KEY=... LEGENDLITE_PCT_CLOUD_PROPERTIES=$HOME/.legendlite/cloud-pct.properties \
//     bazel run //datacube:file_chosen_on_s3 -- <bucket> <its region>
//
// The key makes two calls, each for a key of fifteen minutes that reaches one new folder of the bucket: one that may put files
// there and nothing else, as a server's own should be, which lite signs its links with; and the stage's. No key and no link is
// printed. What it makes in Snowflake is in a schema of its own, dropped at the end, and the folder is emptied.

import '../../../tools/browser/pinned-chromium.mjs';
import { spawn } from 'node:child_process';
import { createHash, createHmac, randomUUID } from 'node:crypto';
import { readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
import { chromium } from 'playwright';

import { asked, connection, signedIn } from '../../../engine-client/test/snowflake-account.ts';
import { hermetic } from '../../../tools/browser/pinned-chromium.mjs';
import { runfileFromEnv, runfileNamed, runfilesRoot } from '../../../tools/js/runfiles.mts';
import { checks, serve, tmpDir } from '../../demo/harness.mjs';

const [bucket, region] = process.argv.slice(2);
const { DB_AWS_ACCESS_KEY_ID: id, DB_AWS_SECRET_ACCESS_KEY: secret } = process.env;
if (!bucket || !region || !id || !secret) throw new Error('give the bucket and its region, and the AWS key in DB_AWS_ACCESS_KEY_ID and DB_AWS_SECRET_ACCESS_KEY');

const sha256 = (what, as = 'hex') => createHash('sha256').update(what).digest(as);
const hmac = (key, text) => createHmac('sha256', key).update(text).digest();
const uri = (text) => encodeURIComponent(text).replace(/[!'()*]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`);

/** `to` as a link that `key` signs for `seconds`, `headers` to be sent with it: AWS's Signature Version 4, in the query. */
function signed(key, service, method, to, seconds, headers = {}, now = new Date()) {
  const url = new URL(to);
  const at = now.toISOString().replace(/[-:]|\.\d+/g, '');
  const scope = [at.slice(0, 8), key.region, service, 'aws4_request'];
  const sent = { host: url.host, ...headers };
  const names = Object.keys(sent).sort();
  const query = [...url.searchParams, ['X-Amz-Algorithm', 'AWS4-HMAC-SHA256'], ['X-Amz-Credential', [key.id, ...scope].join('/')], ['X-Amz-Date', at],
    ['X-Amz-Expires', String(seconds)], ...(key.token ? [['X-Amz-Security-Token', key.token]] : []), ['X-Amz-SignedHeaders', names.join(';')]]
    .map(([name, value]) => `${uri(name)}=${uri(value)}`).sort().join('&');
  const request = [method, url.pathname, query, ...names.map((n) => `${n}:${sent[n]}`), '', names.join(';'), service === 's3' ? 'UNSIGNED-PAYLOAD' : sha256('')].join('\n');
  const signature = createHmac('sha256', scope.reduce(hmac, `AWS4${key.secret}`)).update(['AWS4-HMAC-SHA256', at, scope.join('/'), sha256(request)].join('\n')).digest('hex');
  return `${url.origin}${url.pathname}?${query}&X-Amz-Signature=${signature}`;
}

const { check, done } = checks();
// the example that AWS publishes of such a link (Amazon S3 API Reference, "Authenticating Requests: Using Query Parameters")
check('a link is signed as AWS signs its own example', signed({ id: 'AKIAIOSFODNN7EXAMPLE', secret: 'wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY', region: 'us-east-1' }, 's3', 'GET',
  'https://examplebucket.s3.amazonaws.com/test.txt', 86400, {}, new Date('2013-05-24T00:00:00Z')).endsWith('X-Amz-Signature=aeeed9bbccd4d02ee5c0109b86d86835f995330da4c265957d157751f604d404'));

/** What AWS says of a request, its code and its message alone where it refuses it. */
async function aws(what, link, init) {
  const answer = await fetch(link, init);
  const text = await answer.text();
  const field = (name) => new RegExp(`<${name}>([^<]*)</${name}>`).exec(text)?.[1] ?? '';
  if (!answer.ok) throw new Error(`${what}: ${answer.status} ${field('Code')}: ${field('Message')}`);
  return { text, field };
}

const folder = `callers/${randomUUID()}/`;
/** A key of fifteen minutes that may do `actions` to the folder's files, and what `more` says. */
async function keyFor(actions, ...more) {
  const policy = { Version: '2012-10-17', Statement: [{ Effect: 'Allow', Action: actions, Resource: `arn:aws:s3:::${bucket}/${folder}*` }, ...more] };
  const token = new URL(`https://sts.${region}.amazonaws.com/`);
  token.search = new URLSearchParams({ Action: 'GetFederationToken', Version: '2011-06-15', Name: 'lite-load-test', DurationSeconds: '900', Policy: JSON.stringify(policy) });
  const short = await aws('a short-lived key for the folder', signed({ id, secret, region }, 'sts', 'GET', token, 60));
  return { id: short.field('AccessKeyId'), secret: short.field('SecretAccessKey'), token: short.field('SessionToken'), region };
}
const key = await keyFor(['s3:GetObject', 's3:GetObjectVersion', 's3:DeleteObject'],
  { Effect: 'Allow', Action: 's3:ListBucket', Resource: `arn:aws:s3:::${bucket}`, Condition: { StringLike: { 's3:prefix': `${folder}*` } } },
  { Effect: 'Allow', Action: 's3:GetBucketLocation', Resource: `arn:aws:s3:::${bucket}` });

const s3 = `https://${bucket}.s3.${region}.amazonaws.com/`;
/** The files in the folder, as S3 lists them. */
const there = async () => [...(await aws('the folder listed', signed(key, 's3', 'GET', `${s3}?list-type=2&prefix=${uri(folder)}`, 60))).text.matchAll(/<Key>([^<]*)<\/Key>/g)].map(([, name]) => name);

/** What gives the links lite's server would give (//core:upload_links_by_hand), its key put where only this user reads it. */
async function lite() {
  const its = await keyFor('s3:PutObject');
  const uploads = join(await tmpDir('lite-'), 'uploads');
  writeFileSync(uploads, Object.entries({ bucket, region, folder: folder.slice(0, -1), address: '@LANDING', keyId: its.id, secretKey: its.secret,
    sessionToken: its.token }).map(([name, value]) => `${name} = ${value}\n`).join(''), { mode: 0o600 });
  const program = spawn(runfileFromEnv('LINKS'), [uploads], { env: { ...process.env, RUNFILES_DIR: runfilesRoot(), JAVA_RUNFILES: runfilesRoot() }, stdio: ['pipe', 'pipe', 'inherit'] });
  const answers = createInterface({ input: program.stdout })[Symbol.asyncIterator]();
  return {
    /** The link for `file`, asked for `ago` seconds ago, the headers it is sent with, and the address Snowflake reads it at. */
    link: async (file, ago = 0) => {
      program.stdin.write(`${JSON.stringify({ ago, file })}\n`);
      return JSON.parse((await answers.next()).value);
    },
    end: () => {
      program.stdin.end();
      rmSync(uploads);
    },
  };
}

const on = signedIn();
const OWN = `lite_s3_${randomUUID().slice(0, 8)}`;
const loads = { deployment: `${OWN}::OnSnowflake`, ingest: `${OWN}::Notes`, dataset: 'NOTE', model: `###Lakehouse
Ingest ${OWN}::Notes Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup=${OWN}
[ NOTE( ID: Varchar(20)[1], SAID: Varchar(12) ) pk=[ ID ]; ]
Deployment ${OWN}::OnSnowflake { deploys: [ ${OWN}::Notes ]; history: ${OWN}::Cloud; }
###Relational
Database ${OWN}::DB ( )
###Connection
${connection(`${OWN}::Cloud`, `${OWN}::DB`)}` };

const files = await tmpDir('chosen-');
/** `text` as a file on this computer. */
function onTheComputer(name, text) {
  writeFileSync(join(files, name), text);
  return join(files, name);
}

const HTML = '<!doctype html><meta charset="utf-8"><title>Load a file</title><input type="file" id="chosen"><button id="load" disabled>Load</button><pre id="said"></pre>'
  + '<script type="module" src="page.js"></script>';
const parts = {
  '/': ['text/html', HTML],
  '/page.js': ['text/javascript', readFileSync(runfileFromEnv('PAGE'))],
  '/wasm-gc-module-runtime.js': ['text/javascript', readFileSync(runfileNamed('PLANNER', 'wasm-gc-module-runtime.js'))],
  '/classes.wasm': ['application/wasm', readFileSync(runfileNamed('PLANNER', 'classes.wasm'))],
};
const site = await serve(files, { route: (req, res, { pathname }) => {
  const [type, body] = parts[pathname] ?? ['text/plain', ''];
  res.writeHead(parts[pathname] ? 200 : 404, { 'Content-Type': type });
  res.end(body);
  return true;
} });
const browser = await hermetic(chromium).launch();
const { link, end } = await lite();
let made = false;
try {
  await asked(on, `CREATE SCHEMA ${OWN}`);
  made = true;
  await asked(on, `CREATE STAGE ${OWN}.LANDING URL = 's3://${bucket}/${folder}' CREDENTIALS = (AWS_KEY_ID = '${key.id}' AWS_SECRET_KEY = '${key.secret}' AWS_TOKEN = '${key.token}')`)
    .catch((e) => { throw new Error(['id', 'secret', 'token'].reduce((said, part) => said.replaceAll(key[part], '...'), e.message)); });

  const page = await browser.newPage();
  await page.exposeFunction('signIn', on.signIn);
  await page.exposeFunction('link', link);
  await page.exposeFunction('loads', () => loads);
  await page.goto(site.origin);
  /** What the page says once the person has chosen `path` and pressed Load. */
  const said = async (path) => {
    await page.setInputFiles('#chosen', path);
    await page.click('#load:enabled');
    await page.waitForFunction(() => document.getElementById('said').textContent !== '', undefined, { timeout: 120_000 });
    return page.textContent('#said');
  };
  const says = (name, actual, wanted) => check(name, wanted instanceof RegExp ? wanted.test(actual) : actual === wanted, actual);
  const gone = async (name) => says(name, JSON.stringify([await there(), await asked(on, `LIST @${OWN}.LANDING`)]), '[[],[]]');

  const notes = onTheComputer('notes (1).csv', 'ID,SAID\na,"say ""hi"""\nb,\n');
  says('a file chosen on the computer lands', await said(notes), '[["NOTE",1,false,2,2,0,0]]');
  says('its rows are in Snowflake', JSON.stringify(await asked(on, `SELECT ID, SAID FROM ${OWN}.NOTE ORDER BY 1`)), '[["a","say \\"hi\\""],["b",null]]');
  await gone('landed, the file is gone from S3');
  says('the same file again has landed before', await said(notes), '[["NOTE",1,true,2,2,0,0]]');
  await gone('landed before, the file is gone from S3');
  says('a file that does not fit is refused', await said(onTheComputer('longer.csv', 'ID,SAID\nc,longer than twelve\n')), /too long/);
  await gone('refused, the file is gone from S3');

  // S3's own promises, asked by the page as it sends a file: its status and its code, or that the page may not
  const sent = (from, { link: to, headers }, body) => from.evaluate(async ([link, sending, text]) => {
    try {
      const answer = await fetch(link, { method: 'PUT', headers: sending, body: text });
      return `${answer.status} ${/<Code>([^<]*)</.exec(await answer.text())?.[1] ?? answer.headers.get('x-amz-checksum-sha256')}`;
    } catch {
      return 'the page may not';
    }
  }, [to, headers, body]);
  const file = (body) => ({ name: 'a.csv', size: Buffer.byteLength(body), digest: sha256(body) });
  const once = await link(file('one'));
  says('S3 says which file it kept', await sent(page, once, 'one'), `200 ${sha256('one', 'base64')}`);
  says('it lies in the folder of whoever asked for the link', JSON.stringify((await there()).map((name) => name.replace(/\d{8}T\d{9}-[0-9a-f]{16}/, '...'))),
    `["${folder}alice=40LITE.TEST/.../a.csv"]`);
  says('a link takes a file once', await sent(page, once, 'one'), '412 PreconditionFailed');
  says('a link takes no other file', await sent(page, await link(file('one')), 'two'), /^400 /);
  says('nor one of another size', await sent(page, await link(file('one')), 'three'), '403 SignatureDoesNotMatch');
  const ended = await link(file('one'), 299);
  await new Promise((r) => setTimeout(r, 3000));
  says('a link ends', await sent(page, ended, 'one'), '403 AccessDenied');
  const elsewhere = await browser.newPage();
  await elsewhere.route('http://elsewhere.test/', (route) => route.fulfill({ contentType: 'text/html', body: '<!doctype html>' }));
  await elsewhere.goto('http://elsewhere.test/');
  says("no other site's page sends a file", await sent(elsewhere, await link(file('one')), 'one'), 'the page may not');
} finally {
  end();
  await browser.close();
  await site.close();
  try {
    for (const name of await there()) await aws('a file deleted', signed(key, 's3', 'DELETE', s3 + name.split('/').map(uri).join('/'), 60), { method: 'DELETE' });
  } finally {
    if (made) await asked(on, `DROP SCHEMA ${OWN}`);
  }
}
done();
