// WHAT A PROJECT OFFERS A GRID: its models' classes, each read through a data space, whose execution context says where
// the rows are; and its tables -- an ingest's datasets, a data product's access points -- each read on a deployment that
// loads it. Each opens as the query a person would write over it, kept as a saved query keeps one (query-store's
// wire.ts), so a page saves it and opens it again as any other. No DOM: the window that shows it is
// ui/project-sections.ts.

import { parameterKind } from '../../engine-client/src/types.ts';
import { accessPoint, dataset, element, fn, from, lambda, lit, type Lambda, type ValueSpecification } from '../../pure-protocol/src/index.ts';
import {
  contextMapping, mappedClasses, tableSaid, type DataProductGroups, type DataSpaceContexts, type MappingClasses, type TableRef,
} from '../../query-store/src/context.ts';
import type { QueryExecutionContext } from '../../query-store/src/wire.ts';
import { className, classProperties, classRelation, type ClassElement } from './class-source.ts';
import { pathOf, supertypesOf } from './class-tree.ts';
import type { ProjectTable } from './lite-planner.ts';

/** Where a project's rows are read: a data space's execution context, or a deployment. */
export interface Place {
  readonly id: string;
  readonly title: string;
  /** Why nothing opens there. */
  readonly why?: string;
}

/** A value asked for before a class or a table opens: a versioned class's date, an access point's parameter, the day of
 *  a dataset that keeps business dates. */
export interface Asked {
  readonly name: string;
  readonly type: string;
  /** What it starts as. */
  readonly value: string;
  /** What it means left empty, where it may be, and what it starts as. */
  readonly means?: string;
}

/** A class or a table offered at a place. */
export interface Offer {
  readonly name: string;
  /** What it is of: a class's package, a table's ingest or data product. */
  readonly of: string;
  readonly kind: 'class' | 'dataset' | 'access point';
  readonly asks: readonly Asked[];
  /** Why it does not open. */
  readonly why?: string;
  /** The query over it, each value asked for as it was typed, and what the query is saved to run on. */
  read(values: readonly string[], parse: (text: string) => Promise<Lambda>): Promise<{
    readonly query: ValueSpecification; readonly executionContext: QueryExecutionContext;
  }>;
}

/** Where a runtime or a deployment runs, as a person reads it, or why nothing opens there (roads.ts `whereRuns`). */
export type Runs = (path: string) => { readonly on?: string; readonly why?: string };

const titled = (title: string, { on }: ReturnType<Runs>): string => (on === undefined ? title : `${title} (${on})`);

/** A project's places, and what each offers. */
export interface Shelf {
  readonly places: readonly Place[];
  at(place: string | undefined): readonly Offer[];
}

/** An element as the compiler gives it, as much of it as a project's sources need. */
interface ProjectElement extends ClassElement, DataSpaceContexts, MappingClasses {
  readonly title?: string;
  readonly accessPointGroups?: readonly (NonNullable<DataProductGroups['accessPointGroups']>[number] & {
    readonly accessPoints: readonly { readonly id: string; readonly func: Lambda }[];
  })[];
}

/** A value as it is typed: a String's own text, a date with or without its `%`, else Pure as written. */
function pureText(asked: Asked, typed: string): string {
  const text = typed.trim();
  const kind = parameterKind(asked.type);
  if (kind === 'string') return `'${typed.replaceAll('\\', '\\\\').replaceAll("'", "\\'")}'`;
  if (text === '') throw new Error(`${asked.name} needs a value`);
  return (kind === 'day' || kind === 'instant' || kind === 'date') && /^\d/.test(text) ? `%${text}` : text;
}

type Parse = Parameters<Offer['read']>[1];

/** That value as the query holds it. */
const valueOf = async (asked: Asked, typed: string, parse: Parse): Promise<ValueSpecification> => (await parse(`|${pureText(asked, typed)}`)).body[0]!;

/** What a dataset that keeps business dates is asked for: the day, the latest to start with, and as known at which batch. */
const DAY_AND_BATCH: readonly Asked[] = [
  { name: 'Business date', type: 'Date', value: '%latest', means: '%latest: the rows with no end; empty: every row' },
  { name: 'Batch', type: 'Integer', value: '', means: 'empty: as known now' },
];

/** The rows of the dataset `t` that hold on the day typed, as known at the batch typed; every row of it where neither is. */
async function onDay(t: ProjectTable, values: readonly string[], parse: Parse): Promise<ValueSpecification> {
  const [day, at] = [values[0]!, values[1]!.trim()];
  let rows = from(dataset(t.of, t.name));
  if (day.trim() !== '') rows = rows.call('meta::external::catalog::dataProduct::transformation::asOf', await valueOf(DAY_AND_BATCH[0]!, day, parse));
  if (at === '') return rows.node;
  if (!/^[1-9]\d*$/.test(at)) throw new Error(`Batch is a whole number from 1, or empty for now: '${at}' is neither`);
  return rows.call('meta::lakehouse::forVectorJSON', lit.string(`{"${t.of.replaceAll('::', '__')}": {"batchId": ${at}}}`)).node;
}

/** The dates `cls.all(...)` takes, by the class's `temporal` stereotype or a supertype's: none, the one it keeps its
 *  versions by, or both, the processing date first. */
function versionDates(elements: readonly ClassElement[], cls: string): readonly string[] {
  const line = [cls, ...supertypesOf(elements, cls)];
  const kept = elements.filter((e) => e._type === 'class' && line.includes(pathOf(e))).flatMap((e) => e.stereotypes ?? [])
    .find((s) => s.profile === 'temporal' || s.profile === 'meta::pure::profiles::temporal')?.value;
  return kept === 'bitemporal' ? ['processing date', 'business date']
    : kept === 'businesstemporal' ? ['business date'] : kept === 'processingtemporal' ? ['processing date'] : [];
}

/** The models: a place each data space's execution context, offering the classes its mapping maps. A class opens on the
 *  properties of it that are mapped, which `mapped`, the compiler, answers of its objects' query for a mapping whose
 *  queries run on a runtime: a query that read another would be refused. */
export function modelShelf(elements: readonly unknown[],
  mapped: (mapping: string, runtime: string, objects: Lambda) => Promise<readonly string[]>, runs: Runs = () => ({})): Shelf {
  const all = elements as readonly ProjectElement[];
  const found = (type: string) => {
    const byPath = new Map(all.filter((e) => e._type === type).map((e) => [pathOf(e), e]));
    return (path: string): ProjectElement | undefined => byPath.get(path);
  };
  const model = { mapping: found('mapping'), dataSpace: found('dataSpace'), dataProduct: found('dataProduct') };
  const contexts = all.filter((e) => e._type === 'dataSpace').flatMap((space) => (space.executionContexts ?? []).map((context) => ({
    id: `${pathOf(space)} ${context.name}`, space, context,
  })));
  return {
    places: contexts.map(({ id, space, context }) => {
      const at = context.defaultRuntime ? runs(context.defaultRuntime.path) : { why: 'it names no runtime' };
      return { id, title: titled(`${space.title ?? pathOf(space)}: ${(context as { title?: string }).title ?? context.name}`, at),
        ...(at.why === undefined ? {} : { why: at.why }) };
    }),
    at: (place) => {
      const at = contexts.find((c) => c.id === place);
      const mapping = at && contextMapping(at.context, model.dataProduct);
      const runtime = at?.context.defaultRuntime?.path;
      if (!at || mapping === undefined || runtime === undefined) return [];
      const executionContext: QueryExecutionContext = {
        _type: 'dataSpaceExecutionContext', dataSpacePath: pathOf(at.space), executionKey: at.context.name,
      };
      return mappedClasses(mapping, model).map((path) => {
        const asks = versionDates(all, path).map((name) => ({ name, type: 'Date', value: '%latest' }));
        return {
          name: className(path), of: path.slice(0, -className(path).length - 2), kind: 'class' as const, asks,
          read: async (values, parse) => {
            const dates = await Promise.all(asks.map((a, i) => valueOf(a, values[i]!, parse)));
            const read = await mapped(mapping, runtime, lambda([], fn('getAll', element(path), ...dates)));
            const shown = classProperties(all, path, true).shown.filter((p) => read.includes(p));
            if (shown.length === 0) throw new Error(`${mapping} maps no property of ${path} a grid can show`);
            return { query: classRelation(path, shown, undefined, dates), executionContext };
          },
        };
      });
    },
  };
}

/** The tables: a place each deployment, offering the tables it loads -- and those no deployment does, each with why. */
export function tableShelf(elements: readonly unknown[], tables: readonly ProjectTable[], runs: Runs = () => ({})): Shelf {
  const products = new Map((elements as readonly ProjectElement[]).filter((e) => e._type === 'dataProduct').map((e) => [pathOf(e), e]));
  const offer = (t: ProjectTable): Offer => {
    const group = t.accessPoint ? products.get(t.of)?.accessPointGroups?.find((g) => g.accessPoints.some((a) => a.id === t.name)) : undefined;
    const asks: readonly Asked[] = t.businessDates ? DAY_AND_BATCH : (group?.accessPoints.find((a) => a.id === t.name)?.func.parameters ?? []).map((p) => ({
      name: p.name, type: p.genericType?.rawType._type === 'packageableType' ? p.genericType.rawType.fullPath : '', value: '',
    }));
    return {
      name: t.name, of: t.of, kind: t.accessPoint ? 'access point' : 'dataset', asks, ...(t.why === null ? {} : { why: t.why }),
      read: async (values, parse) => (group === undefined
        ? { query: t.businessDates ? await onDay(t, values, parse) : dataset(t.of, t.name), executionContext: { _type: 'ingestExecutionContext', ingestDefinitionPath: t.of, dataSet: t.name } }
        : {
          query: accessPoint(t.of, t.name, asks.map((a, i) => pureText(a, values[i]!))),
          executionContext: { _type: 'dataProductLakehouseAccessExecutionContext', dataProductPath: t.of, accessGroupId: group.id, accessPointId: t.name },
        }),
    };
  };
  return {
    places: [...new Set(tables.flatMap((t) => t.on))].map((id) => {
      const at = runs(id);
      return { id, title: titled(id, at), ...(at.why === undefined ? {} : { why: at.why }) };
    }),
    at: (place) => tables.filter((t) => t.on.length === 0 || (place !== undefined && t.on.includes(place))).map(offer),
  };
}

/** The deployment a query over `table` runs on: the one that loads it, or the one `choose` answers where several do. */
export async function deploymentFor(table: TableRef, tables: readonly ProjectTable[],
  choose: (on: readonly string[]) => Promise<string | undefined>): Promise<string> {
  const found = tables.find((t) => t.of === table.of && t.name === table.name && t.accessPoint === table.accessPoint);
  if (found === undefined) throw new Error(`its project has no ${tableSaid(table).slice('the '.length)}`);
  if (found.on.length === 0) throw new Error(`${tableSaid(table)} cannot be read: ${found.why}`);
  const on = found.on.length === 1 ? found.on[0] : await choose(found.on);
  if (on === undefined) throw new Error(`no deployment was chosen to read ${tableSaid(table)} on`);
  return on;
}
