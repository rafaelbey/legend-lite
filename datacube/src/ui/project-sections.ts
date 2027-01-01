// THE SOURCE PICKER'S SECTIONS OVER A PROJECT (ui/source-picker.ts), fetched when one is first shown: its models' classes,
// each through a data space, and its tables, each on a deployment (project-sources.ts reads both); a class by its path,
// at a revision; and the deployment of a query over a table that several load. Each asks and shows; what a choice becomes
// is the host's.

import type { Offer, Shelf } from '../project-sources.ts';
import { commandButtons, type DeploymentAsks } from './deployment-commands.ts';
import type { PickerParts } from './source-picker.ts';

function el<K extends keyof HTMLElementTagNameMap>(doc: Document, tag: K, cls: string, parent: Element, text?: string): HTMLElementTagNameMap[K] {
  const e = doc.createElement(tag);
  if (cls) e.className = cls;
  if (text !== undefined) e.textContent = text;
  parent.append(e);
  return e;
}

const said = (e: unknown): string => (e instanceof Error ? e.message : String(e));

/** What a section over a project's sources shows, and what its choice becomes. */
export interface ProjectSection<T> {
  readonly heading: string;
  readonly lead: string;
  /** What a place is called: `Data space`, `Deployment`. */
  readonly place: string;
  /** The projects to choose from, each by the coordinates it is read at. */
  projects(): Promise<readonly { readonly id: string; readonly title: string }[]>;
  /** What a project offers, read once it is chosen. */
  shelf(project: string): Promise<Shelf>;
  open(project: string, place: string, offer: Offer, values: readonly string[]): Promise<T>;
  /** What a person may ask of a place beside opening what it offers, where anything. */
  asks?(project: string, place: string): Promise<DeploymentAsks | undefined>;
}

/** Choose a project, then a place, then what opens there; what asks for values asks before it opens. */
export function projectSection<T>(p: PickerParts<T>, o: ProjectSection<T>): void {
  const { doc, host } = p;
  p.heading(host, o.heading, o.lead);
  const choose = (parent: HTMLElement, label: string): HTMLSelectElement => {
    const field = el(doc, 'label', 'dc-picker-field', parent);
    el(doc, 'span', 'dc-picker-field-label', field, label);
    return el(doc, 'select', 'dc-picker-input', field);
  };
  const option = (select: HTMLSelectElement, value: string, text: string, disabled = false): void => {
    const at = el(doc, 'option', '', select, text);
    at.value = value;
    at.disabled = disabled;
  };
  const bar = el(doc, 'div', 'dc-picker-searchbar', host);
  const project = choose(bar, 'Project');
  const place = choose(bar, o.place);
  place.disabled = true;
  const search = el(doc, 'input', 'dc-picker-input dc-picker-search', el(doc, 'div', 'dc-picker-searchbar', host));
  search.type = 'search';
  search.placeholder = 'Search';
  search.setAttribute('aria-label', `Search ${o.heading.toLowerCase()}`);
  const commands = el(doc, 'div', 'dc-picker-actions', host);
  const list = el(doc, 'div', 'dc-picker-list', host);
  list.setAttribute('role', 'list');
  let shelf: Shelf | undefined;

  const say = (text: string): void => { list.replaceChildren(); el(doc, 'p', 'dc-picker-empty', list, text); };
  const refuse = (e: unknown): void => { list.replaceChildren(); el(doc, 'div', 'dc-picker-note dc-bad', list, said(e)); };
  const open = (offer: Offer, values: readonly string[]): void =>
    void p.attempt(`Opening ${offer.name}…`, () => o.open(project.value, place.value, offer, values));

  /** The values an offer asks for, typed before it opens. */
  const ask = (offer: Offer): void => {
    list.replaceChildren();
    const form = el(doc, 'form', 'dc-picker-form', list);
    el(doc, 'span', 'dc-picker-row-name', form, offer.name);
    const inputs = offer.asks.map((a) => p.field(form, `${a.name} (${a.type}${a.means === undefined ? '' : `; ${a.means}`})`, 'text', a.value));
    const actions = el(doc, 'div', 'dc-picker-actions', form);
    p.button(actions, 'Open', 'dc-primary').type = 'submit';
    p.button(actions, 'Back', 'dc-quiet').addEventListener('click', show);
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      open(offer, inputs.map((i) => i.value));
    });
    inputs[0]!.focus();
  };

  const show = (): void => {
    // a command's form or its answer was in the list, which a search would have painted over
    search.disabled = false;
    if (shelf === undefined) return;
    const wanted = search.value.trim().toLowerCase();
    let offers: readonly Offer[];
    try {
      offers = shelf.at(place.value === '' ? undefined : place.value);
    } catch (e) {
      refuse(e);
      return;
    }
    const shown = offers.filter((f) => `${f.of}::${f.name}`.toLowerCase().includes(wanted));
    // no place opens, so none can be chosen: each says why, where its tables would be
    const off = place.disabled ? shelf.places : [];
    if (shown.length === 0 && off.length === 0) {
      say(offers.length > 0 ? 'Nothing matches.' : place.value === '' && !place.disabled ? `Choose a ${o.place.toLowerCase()}.` : 'Nothing to open here.');
      return;
    }
    list.replaceChildren();
    for (const at of off) el(doc, 'p', 'dc-picker-note', list, `${at.title}: ${at.why}`);
    for (const offer of shown) {
      const row = el(doc, 'button', 'dc-picker-row', list);
      row.type = 'button';
      row.setAttribute('role', 'listitem');
      row.dataset['offer'] = `${offer.of}::${offer.name}`;
      const main = el(doc, 'span', 'dc-picker-row-main', row);
      el(doc, 'span', 'dc-picker-row-name', main, offer.name);
      el(doc, 'span', 'dc-picker-row-meta', main, offer.of);
      if (offer.why !== undefined) {
        row.disabled = true;
        el(doc, 'span', 'dc-picker-row-why', row, offer.why);
      } else {
        row.addEventListener('click', () => (offer.asks.length > 0 ? ask(offer) : open(offer, [])));
      }
      el(doc, 'span', `dc-picker-badge ${offer.kind === 'access point' ? 'dc-view' : 'dc-table'}`, row, offer.kind);
    }
  };

  /** The commands of the place chosen now, beside what it offers. */
  const offerCommands = (): void => {
    const of = [project.value, place.value] as const;
    commands.replaceChildren();
    if (of[1] === '') return;
    o.asks?.(...of).then((asks) => {
      if (asks !== undefined && project.value === of[0] && place.value === of[1]) commandButtons(p, commands, list, asks, () => { search.disabled = true; }, show);
    }, refuse);
  };

  project.addEventListener('change', () => {
    const chosen = project.value;
    shelf = undefined;
    commands.replaceChildren();
    place.replaceChildren();
    place.disabled = true;
    say('Reading the project…');
    o.shelf(chosen).then((read) => {
      if (project.value !== chosen) return;
      shelf = read;
      const usable = read.places.filter((at) => at.why === undefined);
      option(place, '', read.places.length > 0 ? `Choose a ${o.place.toLowerCase()}` : 'None');
      for (const at of read.places) option(place, at.id, at.why === undefined ? at.title : `${at.title} (${at.why})`, at.why !== undefined);
      if (usable.length === 1) place.value = usable[0]!.id;
      place.disabled = usable.length === 0;
      show();
      offerCommands();
    }, (e: unknown) => { if (project.value === chosen) refuse(e); });
  });
  place.addEventListener('change', () => { show(); offerCommands(); });
  search.addEventListener('input', show);
  say('Choose a project.');
  o.projects().then((projects) => {
    option(project, '', 'Choose a project', true);
    project.value = '';
    for (const at of projects) option(project, at.id, at.title);
    project.focus();
  }, refuse);
}

/** A class by its path (or, of the page's own model, its name), of a project at a revision. */
export function classSection<T>(p: PickerParts<T>,
  read: (given: { readonly class: string; readonly project?: string; readonly revision?: string }) => Promise<T>): void {
  const { doc, host } = p;
  p.heading(host, 'Read a class', 'Its properties become the grid\'s columns, read through its project\'s mapping and runtime.');
  const form = el(doc, 'form', 'dc-picker-form', host);
  const cls = p.field(form, 'Class');
  cls.placeholder = 'model::domain::Trade, or Trade of this page\'s model';
  const project = p.field(form, 'Project');
  project.placeholder = 'group:artifact (blank: this page\'s)';
  const revision = p.field(form, 'Revision');
  revision.placeholder = 'blank: the revision this page is pinned to';
  el(doc, 'p', 'dc-picker-fine', form, 'A class of another project is named by its path, at a revision of it.');
  p.button(el(doc, 'div', 'dc-picker-actions', form), 'Open', 'dc-primary').type = 'submit';
  form.addEventListener('submit', (e) => {
    e.preventDefault();
    const named = cls.value.trim();
    if (!named) { cls.focus(); return; }
    void p.attempt(`Reading ${named}…`, () => read({
      class: named,
      ...(project.value.trim() ? { project: project.value.trim() } : {}),
      ...(revision.value.trim() ? { revision: revision.value.trim() } : {}),
    }));
  });
  cls.focus();
}

/** The deployment a query's table is read on, of those that load it, each with where it runs or why nothing opens there. */
export function deploymentSection(p: PickerParts<string>, table: string,
  on: readonly { readonly id: string; readonly on?: string; readonly why?: string }[]): void {
  p.heading(p.host, 'Choose a deployment', `Each loads ${table}: its rows are read there.`);
  const list = el(p.doc, 'div', 'dc-picker-list', p.host);
  for (const { id: path, on: where, why } of on) {
    const said = where ?? why;
    const row = el(p.doc, 'button', 'dc-picker-row', list, said === undefined ? path : `${path} (${said})`);
    row.type = 'button';
    row.disabled = why !== undefined;
    row.dataset['deployment'] = path;
    row.addEventListener('click', () => void p.attempt(`Reading ${path}…`, () => Promise.resolve(path)));
  }
}
