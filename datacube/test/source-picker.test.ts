// The source picker (src/ui/source-picker.ts): only the sections the host offers, each choice read
// INSIDE the window (a refusal stays in view), Escape and the close button cancel, and the
// warehouse section signs in before it lists.

import assert from 'node:assert/strict';
import { beforeEach, describe, it } from 'node:test';
import { JSDOM } from 'jsdom';

import { documentOf } from '../src/app/batch-document.ts';
import { commandSaid } from '../src/app/deployment-asks.ts';
import type { Offer, Shelf } from '../src/project-sources.ts';
import { classSection, deploymentSection, projectSection } from '../src/ui/project-sections.ts';
import { pickSource, type PickerSections } from '../src/ui/source-picker.ts';

let dom: JSDOM;
let doc: Document;
const settle = async (): Promise<void> => {
  for (let i = 0; i < 10; i += 1) await new Promise((r) => setTimeout(r, 0));
};
const $ = <T extends Element>(sel: string): T => {
  const e = doc.querySelector<T>(sel);
  assert.ok(e, sel);
  return e;
};
const tabs = (): string[] => [...doc.querySelectorAll<HTMLElement>('.dc-picker-tab')].map((t) => t.dataset['section']!);

beforeEach(() => {
  dom = new JSDOM('<!doctype html><body></body>');
  doc = dom.window.document;
  const g = globalThis as unknown as Record<string, unknown>;
  g['window'] = dom.window;
  g['document'] = doc;
});

const files = (open: (f: File) => Promise<string>): NonNullable<PickerSections<string>['files']> =>
  ({ accept: '.csv', formats: ['CSV'], open });

describe('the source picker', () => {
  it('offers only the sections the host gives, in order, starting on the first', async () => {
    const chosen = pickSource<string>(doc, {
      purpose: 'add',
      sections: {
        remote: { detect: () => 'Parquet', open: async () => 'r', reader: 'page' },
        files: files(async () => 'f'),
      },
    });
    assert.deepEqual(tabs(), ['files', 'remote']);
    assert.equal($('.dc-picker-tab[aria-selected="true"]').getAttribute('data-section'), 'files');
    assert.equal($('.dc-picker-title').textContent, 'Add a source');
    $<HTMLButtonElement>('.dc-picker-close').click();
    assert.equal(await chosen, undefined, 'closed: nothing chosen');
    assert.equal(doc.querySelector('.dc-picker'), null, 'the window is gone');
  });

  it('a file is read inside the window, and its answer is the choice', async () => {
    const chosen = pickSource<string>(doc, { purpose: 'open', sections: { files: files(async (f) => `read ${f.name}`) } });
    const input = $<HTMLInputElement>('.dc-picker-file');
    Object.defineProperty(input, 'files', { value: [new dom.window.File(['a,b\n1,2\n'], 'trades.csv')] });
    input.dispatchEvent(new dom.window.Event('change'));
    assert.equal(await chosen, 'read trades.csv');
  });

  it('a refusal stays in the window, which stays open for another try', async () => {
    let tries = 0;
    const chosen = pickSource<string>(doc, {
      purpose: 'add',
      sections: { examples: { list: [{ id: 'a', name: 'A', description: 'first' }], open: async () => {
        tries += 1;
        if (tries === 1) throw new Error('the bucket refused this page (CORS)');
        return 'ok';
      } } },
    });
    $<HTMLButtonElement>('.dc-picker-card').click();
    $<HTMLButtonElement>('.dc-picker-choice .dc-primary').click();
    await settle();
    assert.match($('.dc-picker-status').textContent ?? '', /CORS/);
    assert.ok($('.dc-picker-status').classList.contains('dc-failed'));
    $<HTMLButtonElement>('.dc-picker-choice .dc-primary').click();
    assert.equal(await chosen, 'ok');
  });

  it('an example is chosen, then opened at the rows asked for -- or downloaded instead', async () => {
    const downloads: string[] = [];
    const chosen = pickSource<string>(doc, {
      purpose: 'open',
      sections: { examples: {
        list: [{ id: 'trades', name: 'Trades', description: 'a bit of everything', rows: 5000 },
          { id: 'wide', name: 'Wide', description: '60 columns', rows: 2000 }],
        open: async (id, rows) => `${id} x ${rows}`,
        download: (id, rows) => { downloads.push(`${id} x ${rows}`); },
      } },
    });
    assert.equal(doc.querySelector('.dc-picker-choice'), null, 'nothing chosen yet');
    $<HTMLButtonElement>('.dc-picker-card[data-example="wide"]').click();
    assert.equal($('.dc-picker-choice-name').textContent, 'Wide');
    const rows = $<HTMLInputElement>('.dc-picker-rows');
    assert.equal(rows.value, '2000', 'its own row count to start');
    rows.value = '300';
    $<HTMLButtonElement>('.dc-picker-choice .dc-quiet').click();
    assert.deepEqual(downloads, ['wide x 300']);
    $<HTMLButtonElement>('.dc-picker-choice .dc-primary').click();
    assert.equal(await chosen, 'wide x 300');
  });

  it('Escape cancels', async () => {
    const chosen = pickSource<string>(doc, { purpose: 'add', sections: { files: files(async () => 'f') } });
    doc.dispatchEvent(new dom.window.KeyboardEvent('keydown', { key: 'Escape' }));
    assert.equal(await chosen, undefined);
  });

  it('the database section signs in, then lists what the user may read, filtered as typed', async () => {
    const signedIn: string[] = [];
    const chosen = pickSource<string>(doc, {
      purpose: 'add',
      start: 'database',
      sections: {
        files: files(async () => 'f'),
        database: {
          url: 'http://wh',
          signIn: async (url, user, password) => {
            signedIn.push(`${url}|${user}|${password}`);
            return { principal: user, where: 'wh', objects: [
              { schema: 'sales', name: 'orders', kind: 'table', columns: 7 },
              { schema: 'sales', name: 'v_daily', kind: 'view', columns: 3 },
            ] };
          },
          open: async (o) => `${o.schema}.${o.name}`,
        },
      },
    });
    const inputs = [...doc.querySelectorAll<HTMLInputElement>('.dc-picker-form .dc-picker-input')];
    assert.equal(inputs[0]!.value, 'http://wh', 'the page\'s warehouse is offered');
    inputs[1]!.value = 'rita';
    inputs[2]!.value = 'pw';
    $<HTMLFormElement>('.dc-picker-form').dispatchEvent(new dom.window.Event('submit', { cancelable: true }));
    await settle();
    assert.deepEqual(signedIn, ['http://wh|rita|pw']);
    assert.equal($('.dc-picker-status').textContent, '', 'signing in is no longer said once it is done');
    const rows = (): string[] => [...doc.querySelectorAll<HTMLElement>('.dc-picker-row')].map((r) => r.dataset['object']!);
    assert.deepEqual(rows(), ['sales.orders', 'sales.v_daily']);
    const filter = $<HTMLInputElement>('.dc-picker-search');
    filter.value = 'daily';
    filter.dispatchEvent(new dom.window.Event('input'));
    assert.deepEqual(rows(), ['sales.v_daily']);
    $<HTMLButtonElement>('.dc-picker-row').click();
    assert.equal(await chosen, 'sales.v_daily');
  });

  it('reopening a cube over a table: says why, signs in there, and opens the table without a click', async () => {
    const chosen = pickSource<string>(doc, {
      purpose: 'open',
      start: 'database',
      reason: '“Orders” reads sales.orders on wh: sign in there to open it.',
      sections: { database: {
        url: 'http://wh',
        want: { schema: 'sales', name: 'orders' },
        signIn: async (_url, user) => ({ principal: user, where: 'wh', objects: [
          { schema: 'sales', name: 'orders', kind: 'table', columns: 7 },
        ] }),
        open: async (o) => `reopened ${o.schema}.${o.name}`,
      } },
    });
    assert.equal($('.dc-picker-subtitle').textContent, '“Orders” reads sales.orders on wh: sign in there to open it.');
    const inputs = [...doc.querySelectorAll<HTMLInputElement>('.dc-picker-form .dc-picker-input')];
    assert.equal(inputs[0]!.value, 'http://wh');
    inputs[1]!.value = 'rita';
    inputs[2]!.value = 'pw';
    $<HTMLFormElement>('.dc-picker-form').dispatchEvent(new dom.window.Event('submit', { cancelable: true }));
    assert.equal(await chosen, 'reopened sales.orders');
  });

  it('a wanted table not granted to whoever signed in: said, and the tables they may read listed', async () => {
    const chosen = pickSource<string>(doc, {
      purpose: 'open',
      start: 'database',
      sections: { database: {
        session: { principal: 'sam', where: 'wh', objects: [{ schema: 'sales', name: 'v_daily', kind: 'view', columns: 3 }] },
        want: { schema: 'sales', name: 'orders' },
        signIn: async () => { throw new Error('not asked'); },
        open: async (o) => `${o.schema}.${o.name}`,
      } },
    });
    await settle();
    assert.match($('.dc-picker-status').textContent ?? '', /sales\.orders is not granted to sam at wh/);
    assert.deepEqual([...doc.querySelectorAll<HTMLElement>('.dc-picker-row')].map((r) => r.dataset['object']), ['sales.v_daily']);
    $<HTMLButtonElement>('.dc-picker-close').click();
    assert.equal(await chosen, undefined);
  });

  it('reopening a cube over a private remote file: its URL offered, the keys open to fill in', async () => {
    const asked: string[] = [];
    const chosen = pickSource<string>(doc, {
      purpose: 'open',
      start: 'remote',
      sections: { remote: {
        detect: () => 'Parquet',
        url: 's3://bucket/trades.parquet',
        keys: true,
        reader: 'page',
        open: async (url, c) => { asked.push(`${url}|${c?.keyId ?? ''}`); return 'reopened'; },
      } },
    });
    assert.equal($<HTMLInputElement>('.dc-picker-url').value, 's3://bucket/trades.parquet');
    assert.equal($<HTMLDetailsElement>('.dc-picker-more').open, true);
    assert.equal($('.dc-picker-badge').textContent, 'Parquet');
    const creds = [...doc.querySelectorAll<HTMLInputElement>('.dc-picker-creds .dc-picker-input')];
    creds[1]!.value = 'AKIA1';
    $<HTMLFormElement>('.dc-picker-form').dispatchEvent(new dom.window.Event('submit', { cancelable: true }));
    assert.equal(await chosen, 'reopened');
    assert.deepEqual(asked, ['s3://bucket/trades.parquet|AKIA1']);
  });

  it('a saved query that cannot be a source is listed, disabled, and says why', async () => {
    const chosen = pickSource<string>(doc, {
      purpose: 'add',
      sections: { saved: {
        search: async () => [
          { id: '1', name: 'Big trades', owner: 'rita' },
          { id: '2', name: 'Trade graph', unusable: 'returns objects, not rows' },
        ],
        open: async (id) => `query ${id}`,
      } },
    });
    // the first search runs at once (only typing is debounced): its answer, not a clock, is awaited
    await settle();
    const rows = [...doc.querySelectorAll<HTMLButtonElement>('.dc-picker-row')];
    assert.equal(rows.length, 2);
    assert.equal(rows[1]!.disabled, true);
    assert.match(rows[1]!.textContent ?? '', /returns objects, not rows/);
    rows[0]!.click();
    assert.equal(await chosen, 'query 1');
  });

  it('a saved query row copies its link beside it, and the window stays open saying so', async () => {
    const asked: string[] = [];
    const chosen = pickSource<string>(doc, {
      purpose: 'add',
      sections: { saved: {
        where: 'in this browser',
        search: async () => [{ id: '1', name: 'Big trades' }],
        open: async (id) => `query ${id}`,
        copyLink: async (id) => { asked.push(id); return 'Link copied (500 characters)'; },
      } },
    });
    // the first search runs at once (only typing is debounced): its answer, not a clock, is awaited
    await settle();
    assert.match($('.dc-picker-panel').textContent ?? '', /Saved in this browser/);
    $<HTMLButtonElement>('.dc-picker-row-link[data-query-link="1"]').click();
    await settle();
    assert.deepEqual(asked, ['1']);
    assert.ok(doc.querySelector('.dc-picker'), 'the window stays open');
    assert.equal($('.dc-picker-status').textContent, 'Link copied (500 characters)');
    assert.match($('.dc-picker-status').className, /dc-done/);
    $<HTMLButtonElement>('.dc-picker-row[data-query="1"]').click();
    assert.equal(await chosen, 'query 1');
  });

  it('the arrow keys move between sections', async () => {
    const chosen = pickSource<string>(doc, {
      purpose: 'add',
      sections: { files: files(async () => 'f'), examples: { list: [], open: async () => 'e' } },
    });
    $('.dc-picker-tab[data-section="files"]').dispatchEvent(new dom.window.KeyboardEvent('keydown', { key: 'ArrowDown' }));
    assert.equal($('.dc-picker-tab[aria-selected="true"]').getAttribute('data-section'), 'examples');
    assert.match($('.dc-picker-panel').textContent ?? '', /No examples/);
    $<HTMLButtonElement>('.dc-picker-close').click();
    await chosen;
  });
});

describe('the picker\'s sections over a project', () => {
  const offer = (name: string, more: Partial<Offer> = {}): Offer =>
    ({ name, of: 'p::Feed', kind: 'dataset', asks: [], read: () => Promise.reject(new Error('read by the host')), ...more });
  const shelf: Shelf = {
    places: [{ id: 'p::Tab', title: 'p::Tab' }, { id: 'p::Server', title: 'p::Server' }],
    at: (place) => [...(place === undefined ? [] : [offer('TRADES'), offer('byDesk', { kind: 'access point', asks: [{ name: 'desk', type: 'String', value: '' }] })]),
      offer('NEWS', { why: 'no deployment loads it' })],
  };
  const chosen = (read: (project: string) => Promise<Shelf>): Promise<string | undefined> => pickSource<string>(doc, {
    purpose: 'add',
    sections: { tables: async () => (p) => projectSection(p, {
      heading: 'Open a table', lead: '', place: 'Deployment',
      projects: async () => [{ id: 'g:a:1', title: 'The desk' }, { id: 'g:b:1', title: 'Another' }],
      shelf: read,
      open: async (project, place, o, values) => {
        if (o.name === 'TRADES' && place === 'p::Server') throw new Error('the server is not running');
        return [project, place, o.name, ...values].join(' ');
      },
    }) },
  });
  const select = async (which: number, value: string): Promise<void> => {
    const at = doc.querySelectorAll<HTMLSelectElement>('.dc-picker select')[which]!;
    at.value = value;
    at.dispatchEvent(new dom.window.Event('change'));
    await settle();
  };
  const offered = (): string[] => [...doc.querySelectorAll<HTMLButtonElement>('.dc-picker-row')].map((r) => `${r.disabled ? '-' : ''}${r.dataset['offer']}`);
  const row = (name: string): HTMLButtonElement => $(`.dc-picker-row[data-offer="p::Feed::${name}"]`);

  it('a project, then a place, then what opens there; what opens nowhere says why', async () => {
    const reads: string[] = [];
    const made = chosen(async (project) => { reads.push(project); return shelf; });
    await settle();
    assert.deepEqual(reads, [], 'no project is read before it is chosen');
    await select(0, 'g:a:1');
    assert.deepEqual(reads, ['g:a:1']);
    assert.deepEqual(offered(), ['-p::Feed::NEWS']);
    assert.match(row('NEWS').textContent ?? '', /no deployment loads it/);
    await select(1, 'p::Server');
    assert.deepEqual(offered(), ['p::Feed::TRADES', 'p::Feed::byDesk', '-p::Feed::NEWS']);
    row('TRADES').click();
    await settle();
    assert.equal($('.dc-picker-status').textContent, 'the server is not running', 'refused inside the window');
    await select(1, 'p::Tab');
    row('TRADES').click();
    assert.equal(await made, 'g:a:1 p::Tab TRADES');
  });

  it('what asks for a value asks before it opens; a search keeps what matches; the one place there is needs no choice', async () => {
    const made = chosen(async () => ({ ...shelf, places: [{ id: 'p::Tab', title: 'p::Tab' }, { id: 'x', title: 'x', why: 'it names no runtime' }] }));
    await settle();
    await select(0, 'g:b:1');
    const search = $<HTMLInputElement>('.dc-picker-search');
    search.value = 'BYDESK';
    search.dispatchEvent(new dom.window.Event('input'));
    assert.deepEqual(offered(), ['p::Feed::byDesk']);
    row('byDesk').click();
    assert.match($('.dc-picker-list form').textContent ?? '', /desk \(String\)/);
    $<HTMLInputElement>('.dc-picker-list input').value = 'Rates';
    $<HTMLFormElement>('.dc-picker-list form').requestSubmit();
    assert.equal(await made, 'g:b:1 p::Tab byDesk Rates');
  });

  it('where no place opens, each says why in the list, beside what no place loads', async () => {
    const made = chosen(async () => ({ ...shelf, places: [{ id: 'p::Tab', title: 'p::Tab', why: 'Postgres is not reached from this page' }] }));
    await settle();
    await select(0, 'g:a:1');
    assert.equal($('.dc-picker-list .dc-picker-note').textContent, 'p::Tab: Postgres is not reached from this page');
    assert.deepEqual(offered(), ['-p::Feed::NEWS']);
    $<HTMLButtonElement>('.dc-picker-close').click();
    assert.equal(await made, undefined);
  });

  it('a project that cannot be read says so, and another can be chosen', async () => {
    const made = chosen(async (project) => { if (project === 'g:a:1') throw new Error('it does not compile'); return shelf; });
    await settle();
    await select(0, 'g:a:1');
    assert.equal($('.dc-picker-list .dc-bad').textContent, 'it does not compile');
    await select(0, 'g:b:1');
    assert.deepEqual(offered(), ['-p::Feed::NEWS']);
    $<HTMLButtonElement>('.dc-picker-close').click();
    assert.equal(await made, undefined);
  });

  it('a class by its path, its project and revision left blank or given', async () => {
    const made = pickSource<string>(doc, {
      purpose: 'add', sections: { classes: async () => (p) => classSection(p, async (given) => JSON.stringify(given)) },
    });
    await settle();
    $<HTMLInputElement>('.dc-picker-form input').value = ' p::Trade ';
    $<HTMLFormElement>('.dc-picker-form').requestSubmit();
    assert.equal(await made, '{"class":"p::Trade"}');
  });

  it('a query\'s deployment, of those that load its table; a section left before its code came paints nothing', async () => {
    const made = pickSource<string>(doc, {
      purpose: 'open', sections: { tables: async () => (p) => deploymentSection(p, 'the dataset TRADES of p::Feed', [{ id: 'p::Tab', on: 'DuckDB' }, { id: 'p::Server', on: "Postgres, through lite's server" }, { id: 'p::Far', why: 'no road' }]) },
    });
    await settle();
    assert.deepEqual([...doc.querySelectorAll<HTMLButtonElement>('[data-deployment]')].map((b) => [b.textContent, b.disabled]),
      [['p::Tab (DuckDB)', false], ["p::Server (Postgres, through lite's server)", false], ['p::Far (no road)', true]]);
    $<HTMLButtonElement>('[data-deployment="p::Server"]').click();
    assert.equal(await made, 'p::Server');
    const left = pickSource<string>(doc, {
      purpose: 'open', sections: { files: files(async () => 'f'), tables: async () => (p) => deploymentSection(p, 'x', [{ id: 'p::Tab' }]) },
    });
    $<HTMLButtonElement>('[data-section="tables"]').click();
    $<HTMLButtonElement>('[data-section="files"]').click();
    await settle();
    assert.equal(doc.querySelector('[data-deployment]'), null);
    $<HTMLButtonElement>('.dc-picker-close').click();
    await left;
  });
});

describe("what a deployment's command did, in the window's words", () => {
  const columns = ['dataset', 'batch', 'already_landed', 'incoming', 'inserted', 'updated', 'terminated'].map((name) => ({ name }));

  it('each table, each view that followed, each that did not and why, and how long it is kept', () => {
    const answer = {
      columns, rows: [['MOVE', 3, false, 2, 1, 1, 0]], kept: 'Gone with the tab.',
      next: [{ name: 'f::Stock', command: { refresh: { ingest: 'f::Stock' } }, answer: { columns: [...columns, { name: 'read' }], rows: [['STOCK', 4, true, 2, 0, 0, 0, 'f::Moves 3']] } },
        { name: 'f::Low', command: { refresh: { ingest: 'f::Low' } }, failed: 'the key is there twice', cause: new Error('the key is there twice') }, { failed: 'f::Left and f::Right read each other' }],
    } as unknown as Parameters<typeof commandSaid>[0];
    assert.deepEqual(commandSaid(answer), [
      { text: 'MOVE: batch 3 landed. Rows: 2 read, 1 added, 1 changed, 0 ended.' },
      { text: 'STOCK was up to date, as batch 4: nothing changed.' },
      { text: 'The views of f::Low were not refreshed: the key is there twice', bad: true },
      { text: 'No views were refreshed after it: f::Left and f::Right read each other', bad: true },
      { text: 'Gone with the tab.' },
    ]);
  });

  it('a view refused after a load is refreshed anyway as asked for by hand: it does not wait', () => {
    const cause = Object.assign(new Error('the snapshot of LOW would leave it empty: say that it may be ("mayBeEmpty": ["LOW"])'), { kind: 'SNAPSHOT_EMPTY', operands: [{ string: 'LOW' }] });
    const answer = { columns: [], rows: [], next: [{ name: 'f::Low', command: { refresh: { ingest: 'f::Low', barrier: 'wait' } }, failed: cause.message, cause }] } as unknown as Parameters<typeof commandSaid>[0];
    assert.deepEqual(commandSaid(answer)[0]!.anyway, { label: 'Refresh it anyway', command: { refresh: { ingest: 'f::Low', mayBeEmpty: ['LOW'] } } });
  });

  it('an empty file, of changes too, is loaded anyway where asked again for its dataset, told without how a command line says so', () => {
    const load = { ingest: 'f::Prices', files: [], mayBeEmpty: ['TRADE'] };
    const cause = Object.assign(new Error("the file 'prices.csv' is empty: say that it may be (\"mayBeEmpty\": [\"PRICE\"])"), { kind: 'FILE_EMPTY', operands: [{ string: 'prices.csv' }, { string: 'PRICE' }] });
    const answer = { columns: [], rows: [], next: [{ name: 'f::Prices', command: { load }, failed: cause.message, cause }] } as unknown as Parameters<typeof commandSaid>[0];
    const [said] = commandSaid(answer);
    assert.deepEqual(said!.anyway, { label: 'Load it anyway', command: { load: { ...load, mayBeEmpty: ['TRADE', 'PRICE'] } } });
    assert.match(said!.text, /the file 'prices\.csv' is empty$/);
  });

  it('an empty file whose rows alone would say its day is offered no way on: loaded so, it is refused again', () => {
    const cause = Object.assign(new Error('the snapshot of LOW is empty, and only its rows say its day (AS_OF)'), { kind: 'SNAPSHOT_EMPTY', operands: [{ string: 'LOW' }, { string: 'AS_OF' }] });
    const answer = { columns: [], rows: [], next: [{ name: 'f::Low', command: { load: { ingest: 'f::Low', files: [] } }, failed: cause.message, cause }] } as unknown as Parameters<typeof commandSaid>[0];
    assert.equal(commandSaid(answer)[0]!.anyway, undefined);
  });

  it('a number of a batch is refused by its digits, not its size', () => {
    const fields = [{ name: 'n', type: 'Float', as: 'number', required: true }] as const;
    assert.deepEqual(documentOf(fields, new Map([['n', '100000000000000000']])), { n: 1e17 });
    assert.throws(() => documentOf(fields, new Map([['n', '1234567890.1234567']])), /more digits/);
  });
});
