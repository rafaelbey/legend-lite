// WHAT A BATCH SAYS OF ITSELF, AS A PERSON GIVES IT: the fields of the class an ingest names for it (batchAttributesType),
// each asked for in a line by its type, and the document they make. The planner reads it by the class again and says what
// is wrong with it.

import { parameterKind, plainType, type ParameterKind } from '../../../engine-client/src/types.ts';
import { className, pathOf, supertypesOf, type ClassElement } from '../class-tree.ts';
import type { DocumentField, DocumentForm } from '../ui/deployment-commands.ts';

/** How a value of each kind is asked for. */
const ASKED: Readonly<Record<ParameterKind, DocumentField['as']>> = {
  string: 'text', day: 'date', date: 'date', instant: 'datetime-local', integer: 'integer', float: 'number', decimal: 'number', number: 'number', boolean: 'truth',
};

/** How a value of the primitive `type` is asked for; undefined for one no batch's document holds, a precise one among them. */
function askedAs(type: string): DocumentField['as'] | undefined {
  const kind = parameterKind(type);
  return kind === undefined || plainType(type) !== type ? undefined : ASKED[kind];
}

/** The form of a document of the class `cls`. */
export function documentForm(elements: readonly unknown[], cls: string): DocumentForm {
  const all = elements as readonly (ClassElement & { readonly values?: readonly { readonly value: string }[] })[];
  const classes = new Map(all.filter((e) => e._type === 'class').map((e) => [pathOf(e), e]));
  const enumerations = new Map(all.filter((e) => e._type === 'Enumeration').map((e) => [pathOf(e), e]));
  const fields: DocumentField[] = [];
  const left: { name: string; why: string; required: boolean }[] = [];
  const seen = new Set<string>();
  for (const p of [cls, ...supertypesOf(all, cls)].flatMap((c) => classes.get(c)?.properties ?? [])) {
    if (seen.has(p.name)) continue;
    seen.add(p.name);
    const raw = p.genericType.rawType;
    const type = raw._type === 'packageableType' ? raw.fullPath ?? '' : '';
    const required = p.multiplicity.lowerBound > 0;
    const values = enumerations.get(type)?.values?.map((v) => v.value);
    const as = values ? 'choice' : askedAs(type);
    if (p.multiplicity.upperBound !== 1) left.push({ name: p.name, why: 'holds many values', required });
    else if (as === undefined) left.push({ name: p.name, why: `is a ${className(type)}`, required });
    else fields.push({ name: p.name, type: className(type), as, required, ...(as === 'choice' ? { choices: values! } : as === 'truth' ? { choices: ['true', 'false'] } : {}) });
  }
  const said = left.map((l) => `${l.name} ${l.why}`).join(', ');
  return {
    fields,
    ...(left.length === 0 ? {} : { left: left.some((l) => l.required)
      ? { blocks: true, text: `This window cannot ask for all that a ${className(cls)} must say: ${said}. Give it with the command line's --attributes, or from Python.` }
      : { blocks: false, text: `Not asked for here: ${said}. The command line's --attributes takes it, and so does Python.` } }),
  };
}

/** The document the values typed make, by their fields' names; undefined where none says anything. */
export function documentOf(fields: readonly DocumentField[], typed: ReadonlyMap<string, string>): Readonly<Record<string, unknown>> | undefined {
  const said = fields.flatMap((f) => {
    const text = typed.get(f.name) ?? '';
    return text === '' ? [] : [[f.name, valueOf(f, text)] as const];
  });
  return said.length === 0 ? undefined : Object.fromEntries(said);
}

function valueOf(f: DocumentField, text: string): unknown {
  if (f.as === 'truth') return text === 'true';
  if (f.as === 'integer') return /^-?\d+$/.test(text) ? BigInt(text) : Number(text);
  if (f.as !== 'number') return text;
  // a double holds fifteen digits of any number typed: one of more would be sent as another
  if (text.replace(/e.*$/i, '').replace(/[^0-9]/g, '').replace(/^0+|0+$/g, '').length > 15) throw new Error(`${f.name} has more digits than a batch's record keeps: ${text}`);
  return Number(text);
}
