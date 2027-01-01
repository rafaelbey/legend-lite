// What a saved query runs on, as its record names it (context.ts): a mapping and runtime, a table, or refused by name;
// and the classes a mapping maps.

import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import { contextOf, mappedClasses } from '../src/context.ts';
import type { QueryExecutionContext } from '../src/wire.ts';

const PRODUCTS = {
  'desk::Desk': { accessPointGroups: [{ id: 'tables' }, { id: 'model', mapping: { path: 'desk::Mapping' } }] },
  'risk::Risk': { accessPointGroups: [{ id: 'model', mapping: { path: 'risk::Mapping' } }] },
};
const provided = (path: string, ...keys: string[]) => ({ mappingProvider: { element: { path }, keys } });
const SPACES = {
  'risk::Space': {
    defaultExecutionContext: 'live',
    executionContexts: [{ name: 'other', mapping: { path: 'other::Mapping' } }, { name: 'live', ...provided('risk::Risk', 'model') }],
  },
  'desk::Space': {
    defaultExecutionContext: 'live',
    executionContexts: [
      { name: 'live', ...provided('desk::Desk', 'model'), defaultRuntime: { path: 'desk::Live' } },
      { name: 'tables', ...provided('desk::Desk', 'tables'), defaultRuntime: { path: 'desk::Live' } },
      { name: 'gone', ...provided('desk::Gone', 'model'), defaultRuntime: { path: 'desk::Live' } },
    ],
  },
};
const MAPPINGS = {
  'desk::Mapping': {
    classMappings: [{ class: 'desk::Order' }],
    includedMappings: [{ includedMapping: 'desk::Base' }, { includedDataSpace: 'risk::Space' }],
  },
  'desk::Base': { classMappings: [{ class: 'desk::Order' }, { class: 'desk::Trade' }], includedMappings: [{ includedMapping: 'desk::Mapping' }] },
  'risk::Mapping': { classMappings: [{ class: 'risk::Limit' }] },
  'other::Mapping': { classMappings: [{ class: 'other::Thing' }] },
};
const find = <T>(all: Readonly<Record<string, T>>) => (path: string): T | undefined => all[path];

const read = (executionContext: QueryExecutionContext) =>
  contextOf({ executionContext, groupId: 'g', artifactId: 'a', versionId: '1.0.0' }, find(SPACES), find(PRODUCTS));

describe('what a saved query runs on', () => {
  it("a data space whose context names a product's model group runs on that group's mapping", () => {
    assert.deepEqual(read({ _type: 'dataSpaceExecutionContext', dataSpacePath: 'desk::Space' }),
      { mapping: 'desk::Mapping', runtime: 'desk::Live', dataSpace: { path: 'desk::Space', context: 'live' } });
    const at = (executionKey: string) => () => read({ _type: 'dataSpaceExecutionContext', dataSpacePath: 'desk::Space', executionKey });
    assert.throws(at('tables'), /desk::Desk has no model access group 'tables'/);
    assert.throws(at('gone'), /mapping provider desk::Gone is no data product of its project/);
  });

  it('an access point and a dataset are tables, read with no mapping', () => {
    assert.deepEqual(read({ _type: 'dataProductLakehouseAccessExecutionContext', dataProductPath: 'desk::Desk', accessGroupId: 'tables', accessPointId: 'orders' }),
      { table: { of: 'desk::Desk', name: 'orders', accessPoint: true } });
    assert.deepEqual(read({ _type: 'ingestExecutionContext', ingestDefinitionPath: 'desk::Feed', dataSet: 'ORDERS' }),
      { table: { of: 'desk::Feed', name: 'ORDERS', accessPoint: false } });
  });

  it("refuses by name a product's model read with no data space, and a context lite does not know", () => {
    assert.throws(() => read({ _type: 'dataProductModelAccessExecutionContext', dataProductPath: 'desk::Desk', accessPointGroupId: 'model' }),
      /reads the model of the data product desk::Desk and names no runtime: open the model through a data space/);
    assert.throws(() => read({ _type: 'dataProductNativeExecutionContext' } as unknown as QueryExecutionContext), /no execution context legend-lite serves, but a dataProductNativeExecutionContext/);
  });
});

it("a mapping maps its own classes and its includes', an included data space's default context's among them", () => {
  assert.deepEqual(mappedClasses('desk::Mapping', { mapping: find(MAPPINGS), dataSpace: find(SPACES), dataProduct: find(PRODUCTS) }),
    ['desk::Order', 'desk::Trade', 'risk::Limit']);
});
