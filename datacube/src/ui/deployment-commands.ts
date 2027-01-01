// A DEPLOYMENT'S COMMANDS IN THE SOURCE PICKER'S TABLES (ui/project-sections.ts), where the deployment chosen runs them:
// Load a file, Refresh and Deploy, each asked for in the section's own list, and what it did said there. What a command
// does, and which database it runs on, is the host's.

import type { PageCommand } from '../../../engine-client/src/doors/deployment.ts';
import type { PickerParts } from './source-picker.ts';

type Load = Extract<PageCommand, { readonly load: unknown }>['load'];

/** A command as a person gives it: a load's files as they chose them, `typed` what they typed of its batch's document. */
export type AskedCommand =
  | { readonly load: Omit<Load, 'files'> & { readonly files: readonly { readonly dataset: string; readonly file: File }[] }; readonly typed?: ReadonlyMap<string, string> }
  | (Extract<PageCommand, { readonly refresh: unknown }> & { readonly typed?: ReadonlyMap<string, string> })
  | Extract<PageCommand, { readonly deploy: unknown }>;

/** A line of what a command did; `bad`: something it did not do; `anyway`: the command that does it all the same, where a
 *  person may say so. */
export interface SaidLine {
  readonly text: string;
  readonly bad?: true;
  readonly anyway?: { readonly label: string; readonly command: AskedCommand };
}

/** A value a batch's document has: how it is asked for, by its type. */
export interface DocumentField {
  readonly name: string;
  readonly type: string;
  readonly as: 'text' | 'date' | 'datetime-local' | 'integer' | 'number' | 'choice' | 'truth';
  readonly choices?: readonly string[];
  readonly required: boolean;
}

/** What a batch of an ingest says of itself, asked for a field each; `left`, what is not asked for, which `blocks` the form
 *  where the document must say it. */
export interface DocumentForm {
  readonly fields: readonly DocumentField[];
  readonly left?: { readonly blocks: boolean; readonly text: string };
}

/** What a person may ask of a deployment, and how it is done. */
export interface DeploymentAsks {
  /** Its ingests a delivery is loaded into, each with the datasets a delivery brings a file for. */
  readonly loads: readonly { readonly ingest: string; readonly datasets: readonly string[] }[];
  /** Its ingests with materialized views. */
  readonly refreshes: readonly string[];
  /** What a batch of `ingest` says of itself, where its ingest names a class for it. */
  document(ingest: string): DocumentForm | undefined;
  /** What to say of it; `refused`, nothing of it landed. */
  run(command: AskedCommand): Promise<{ readonly refused?: true; readonly lines: readonly SaidLine[] }>;
}

/** The buttons of what `asks` offers, in `bar`; each asks and answers in `list`, `taken` told as it takes it, and `back`
 *  shows the section's own again. */
export function commandButtons(p: Pick<PickerParts<unknown>, 'doc' | 'button' | 'field'>, bar: HTMLElement, list: HTMLElement, asks: DeploymentAsks, taken: () => void, back: () => void): void {
  const { doc } = p;
  const add = <K extends keyof HTMLElementTagNameMap>(parent: HTMLElement, tag: K, cls: string, text = ''): HTMLElementTagNameMap[K] => {
    const e = doc.createElement(tag);
    e.className = cls;
    e.textContent = text;
    parent.append(e);
    return e;
  };
  const buttons: HTMLButtonElement[] = [];
  const offer = (text: string, click: () => void): void => {
    const b = p.button(bar, text, 'dc-quiet');
    b.addEventListener('click', click);
    buttons.push(b);
  };

  const unsaid = (at: HTMLElement): void => { for (const said of at.querySelectorAll('.dc-picker-note')) said.remove(); };

  /** `command` run, `doing` said meanwhile; what it did in place of what asked for it, or why not beneath it. */
  const run = async (command: AskedCommand, doing: string, form?: HTMLElement): Promise<void> => {
    // what is in the list now: a person who chose another deployment meanwhile is told nothing of this one
    const at = form ?? add(list, 'div', 'dc-picker-form');
    if (form === undefined) {
      taken();
      list.replaceChildren(at);
    }
    unsaid(at);
    const controls = [...buttons, ...at.querySelectorAll<HTMLButtonElement | HTMLInputElement | HTMLSelectElement>('button, input, select')];
    for (const c of controls) c.disabled = true;
    const now = add(at, 'p', 'dc-picker-fine', doing);
    now.setAttribute('role', 'status');
    const { refused, lines } = await asks.run(command);
    now.remove();
    for (const c of controls) c.disabled = false;
    if (!at.isConnected) return;
    if (!refused) at.replaceChildren();
    for (const l of lines) {
      const note = add(at, 'div', `dc-picker-note${l.bad ? ' dc-bad' : ''}`, l.text);
      const { anyway } = l;
      if (anyway) p.button(add(note, 'div', 'dc-picker-actions'), anyway.label, 'dc-quiet').addEventListener('click', () => void run(anyway.command, 'refresh' in anyway.command ? `Refreshing ${anyway.command.refresh.ingest}…` : doing, refused ? form : undefined));
    }
    // beneath a long form it would not be seen
    at.querySelector('.dc-picker-note')?.scrollIntoView?.({ block: refused ? 'end' : 'nearest' });
    if (!refused || form === undefined) p.button(add(at, 'div', 'dc-picker-actions'), 'Back', 'dc-quiet').addEventListener('click', back);
  };

  /** One value of a batch's document, asked for by its type; one it need not have may be left blank. */
  const documentInput = (host: HTMLElement, d: DocumentField): HTMLInputElement | HTMLSelectElement => {
    const label = `${d.name} (${d.type}${d.as === 'datetime-local' ? ', in UTC' : ''}${d.required ? '' : ', optional'})`;
    if (d.as !== 'choice' && d.as !== 'truth') {
      const input = p.field(host, label, d.as === 'integer' ? 'number' : d.as);
      if (d.as === 'number') input.step = 'any';
      if (d.as === 'datetime-local') input.step = '1';
      input.required = d.required;
      return input;
    }
    const field = add(host, 'label', 'dc-picker-field');
    add(field, 'span', 'dc-picker-field-label', label);
    const select = add(field, 'select', 'dc-picker-input');
    for (const c of ['', ...d.choices!]) add(select, 'option', '', c).value = c;
    select.required = d.required;
    return select;
  };

  /** A form in the list: `fields` painted for the ingest chosen among `ingests`; `go` told of it. */
  const form = (title: string, ingests: readonly string[], fields: (host: HTMLElement, ingest: string) => void, go: (ingest: string, form: HTMLElement, typed: ReadonlyMap<string, string>) => void): void => {
    taken();
    list.replaceChildren();
    const f = add(list, 'form', 'dc-picker-form');
    add(f, 'span', 'dc-picker-row-name', title);
    const field = add(f, 'label', 'dc-picker-field');
    add(field, 'span', 'dc-picker-field-label', 'Ingest');
    const ingest = add(field, 'select', 'dc-picker-input');
    for (const i of ingests) add(ingest, 'option', '', i).value = i;
    const its = add(f, 'div', 'dc-picker-form');
    const actions = add(f, 'div', 'dc-picker-actions');
    const submit = p.button(actions, title.split(' ')[0]!, 'dc-primary');
    submit.type = 'submit';
    let typed: ReadonlyMap<string, HTMLInputElement | HTMLSelectElement> = new Map();
    const paint = (): void => {
      its.replaceChildren();
      fields(its, ingest.value);
      const document = asks.document(ingest.value);
      typed = new Map((document?.fields ?? []).map((d) => [d.name, documentInput(its, d)]));
      if (document?.left) add(its, 'p', 'dc-picker-fine', document.left.text);
      submit.disabled = document?.left?.blocks ?? false;
    };
    ingest.addEventListener('change', paint);
    paint();
    p.button(actions, 'Back', 'dc-quiet').addEventListener('click', back);
    // a refusal, and going on in spite of it, are of what was asked: another file or value is asked anew
    f.addEventListener('input', () => unsaid(f));
    f.addEventListener('submit', (e) => { e.preventDefault(); go(ingest.value, f, new Map([...typed].map(([name, input]) => [name, input.value.trim()]))); });
    ingest.focus();
  };

  if (asks.loads.length > 0) {
    offer('Load a file…', () => {
      let files: { readonly dataset: string; readonly input: HTMLInputElement; readonly sent: HTMLInputElement }[] = [];
      let request: HTMLInputElement;
      form('Load a file', asks.loads.map((l) => l.ingest), (host, ingest) => {
        files = asks.loads.find((l) => l.ingest === ingest)!.datasets.map((dataset) => {
          const input = p.field(host, `File for ${dataset}`, 'file');
          input.required = true;
          input.multiple = true;
          const sent = p.field(host, `Rows sent for ${dataset}`, 'number');
          sent.placeholder = 'blank: not checked';
          sent.min = '0';
          return { dataset, input, sent };
        });
        request = p.field(host, 'Delivery id');
        request.placeholder = 'blank: made from the files';
      }, (ingest, f, typed) => {
        const id = request.value.trim();
        const rows = files.filter(({ sent }) => sent.value.trim() !== '').map(({ dataset, sent }) => [dataset, Number(sent.value)] as const);
        const chosen = files.flatMap(({ dataset, input }) => [...input.files!].map((file) => ({ dataset, file })));
        void run({ load: { ingest, files: chosen, ...(rows.length > 0 && { rows: Object.fromEntries(rows) }), ...(id === '' ? {} : { request: id }) }, typed },
          `Loading into ${ingest}…`, f);
      });
    });
  }
  if (asks.refreshes.length > 0) {
    offer('Refresh…', () => form('Refresh views', asks.refreshes, () => undefined, (ingest, f, typed) => void run({ refresh: { ingest }, typed }, `Refreshing ${ingest}…`, f)));
  }
  offer('Deploy', () => void run({ deploy: {} }, 'Making its tables, and deploying its data products…'));
}
