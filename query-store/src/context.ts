// A SAVED QUERY'S EXECUTION CONTEXT (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C4): the mapping and runtime it runs on,
// read alike by every app that opens one -- Query (persist.ts) and DataCube (saved-queries.ts), each handing in how it
// finds a data space in the query's project (Query's model graph, DataCube's model elements). Upstream's contexts: an
// explicit mapping and runtime; a data space's execution context (its key, else the data space's default); or a table
// read with no mapping, an access point or a dataset, which runs on a deployment that loads it. A context's mapping is
// its own, or the one its `mappingProvider` names: a data product's model access group (4.145.0;
// docs/DEPLOYMENT_DESIGN_2026_11_14.md §7).

import type { Query } from './wire.ts';

/** A data space's execution contexts, as both apps' models read one. */
export interface DataSpaceContexts {
  readonly defaultExecutionContext?: string;
  readonly executionContexts?: readonly {
    readonly name: string;
    readonly mapping?: { readonly path: string };
    readonly mappingProvider?: { readonly element: { readonly path: string }; readonly keys: readonly string[] };
    readonly defaultRuntime?: { readonly path: string };
  }[];
}

/** A data product's access point groups, as both apps' models read one: a model group's mapping by its id. */
export interface DataProductGroups {
  readonly accessPointGroups?: readonly { readonly id: string; readonly mapping?: { readonly path: string } }[];
}

/** The mapping a context's `mappingProvider` names: the one model group its one key names, else refused by name. */
function providedMapping(
  provider: { readonly element: { readonly path: string }; readonly keys: readonly string[] },
  dataProduct: ((path: string) => DataProductGroups | undefined) | undefined,
): string {
  const product = dataProduct?.(provider.element.path);
  if (!product) throw new Error(`the context's mapping provider ${provider.element.path} is no data product of its project`);
  if (provider.keys.length !== 1) {
    throw new Error(`the context's mapping provider ${provider.element.path} names ${provider.keys.length} groups: one model access group is its mapping`);
  }
  const group = product.accessPointGroups?.find((g) => g.id === provider.keys[0]);
  if (!group?.mapping) throw new Error(`the data product ${provider.element.path} has no model access group '${provider.keys[0]}'`);
  return group.mapping.path;
}

/** The mapping a data space's execution context runs on: its own, or its `mappingProvider`'s. */
export function contextMapping(
  context: NonNullable<DataSpaceContexts['executionContexts']>[number],
  dataProduct?: (path: string) => DataProductGroups | undefined,
): string | undefined {
  return context.mapping?.path ?? (context.mappingProvider ? providedMapping(context.mappingProvider, dataProduct) : undefined);
}

/** Where a saved query runs: its mapping and runtime, and the data space's they came from, when one. */
export interface QueryContext {
  readonly mapping: string;
  readonly runtime: string;
  readonly dataSpace?: { readonly path: string; readonly context: string };
}

/** A table a query reads with no mapping: an ingest's dataset, or a data product's access point. */
export interface TableRef {
  /** The ingest's path, or the data product's. */
  readonly of: string;
  /** The dataset's name, or the access point's id. */
  readonly name: string;
  readonly accessPoint: boolean;
}

/** A table, as a refusal names it: `the dataset T of I`, `the access point A of P`. */
export function tableSaid(t: TableRef): string {
  return `the ${t.accessPoint ? 'access point' : 'dataset'} ${t.name} of ${t.of}`;
}

/** A saved query over a table: it runs on a deployment that loads the table, which its record does not name. */
export interface TableContext {
  readonly table: TableRef;
}

/** The project a saved query belongs to, as a configuration's `projects[]` names one (`group:artifact:version`). */
export function projectOf(q: Pick<Query, 'groupId' | 'artifactId' | 'versionId'>): string {
  return `${q.groupId}:${q.artifactId}:${q.versionId}`;
}

/** The mapping and runtime a saved query runs on, or the table it reads; `dataSpace` finds a data space of its project
 *  by its path, and `dataProduct` a data product. */
export function contextOf(
  q: Pick<Query, 'executionContext' | 'groupId' | 'artifactId' | 'versionId'>,
  dataSpace: (path: string) => DataSpaceContexts | undefined,
  dataProduct?: (path: string) => DataProductGroups | undefined,
): QueryContext | TableContext {
  const ctx = q.executionContext;
  if (ctx?._type === 'explicitExecutionContext') {
    if (!ctx.mapping) throw new Error("the query's explicit execution context has no mapping");
    if (!ctx.runtime) throw new Error("the query's explicit execution context has no runtime");
    return { mapping: ctx.mapping, runtime: ctx.runtime };
  }
  if (ctx?._type === 'dataSpaceExecutionContext' && ctx.dataSpacePath) {
    const path = ctx.dataSpacePath;
    const ds = dataSpace(path);
    if (!ds) throw new Error(`the query's data space ${path} is not in ${projectOf(q)}`);
    const key = ctx.executionKey ?? ds.defaultExecutionContext;
    const ec = ds.executionContexts?.find((c) => c.name === key);
    const mapping = ec && contextMapping(ec, dataProduct);
    if (key === undefined || mapping === undefined || !ec?.defaultRuntime) {
      throw new Error(`the query's data space has no execution context '${key ?? ''}' with a mapping and a runtime`);
    }
    return { mapping, runtime: ec.defaultRuntime.path, dataSpace: { path, context: key } };
  }
  if (ctx?._type === 'dataProductModelAccessExecutionContext') {
    throw new Error(`the query reads the model of the data product ${ctx.dataProductPath} and names no runtime: open the model through a data space, whose execution context names one`);
  }
  if (ctx?._type === 'dataProductLakehouseAccessExecutionContext') {
    return { table: { of: ctx.dataProductPath, name: ctx.accessPointId, accessPoint: true } };
  }
  if (ctx?._type === 'ingestExecutionContext') return { table: { of: ctx.ingestDefinitionPath, name: ctx.dataSet, accessPoint: false } };
  const other = (ctx as { readonly _type?: string } | undefined)?._type;
  throw new Error(`the query has no execution context legend-lite serves${other === undefined ? '' : `, but a ${other}`} (explicit, a data space, a data product's access point, or an ingest's dataset)`);
}

/** A mapping, as much of it as its classes need. */
export interface MappingClasses {
  readonly classMappings?: readonly { readonly class: string }[];
  readonly includedMappings?: readonly { readonly includedMapping?: string; readonly includedDataSpace?: string }[];
}

/** A project's elements, each found by its path. */
export interface ProjectElements {
  mapping(path: string): MappingClasses | undefined;
  dataSpace(path: string): DataSpaceContexts | undefined;
  dataProduct(path: string): DataProductGroups | undefined;
}

/** The classes a mapping maps: its own, and those of each mapping it includes -- a data space included standing for its
 *  default context's mapping, as the compiler includes it. */
export function mappedClasses(path: string, model: ProjectElements): string[] {
  const out = new Set<string>();
  const seen = new Set<string>();
  const visit = (at: string): void => {
    if (seen.has(at)) return;
    seen.add(at);
    const m = model.mapping(at);
    for (const cm of m?.classMappings ?? []) out.add(cm.class);
    for (const inc of m?.includedMappings ?? []) {
      const space = inc.includedDataSpace === undefined ? undefined : model.dataSpace(inc.includedDataSpace);
      const context = space?.executionContexts?.find((c) => c.name === space.defaultExecutionContext);
      const included = inc.includedMapping ?? (context && contextMapping(context, (p) => model.dataProduct(p)));
      if (included !== undefined) visit(included);
    }
  };
  visit(path);
  return [...out];
}
