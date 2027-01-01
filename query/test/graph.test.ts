// Which mapping a query on a class opens on: a mapping maps the classes its included mappings map
// (upstream's reading), and with none given the query opens on one some runtime runs. DataCube's
// project is the case: each class its own mapping, a Model that includes them all, and a runtime
// that names only the Model (docs/DATACUBE_MODEL_DESIGN_2026_10_10.md §15.2).

import { strict as assert } from 'node:assert';
import { describe, it } from 'node:test';
import type { PElement, PureModelContextData } from '../../engine-client/src/legend/pmcd.ts';
import { ModelGraph } from '../src/model/graph.ts';

const cls = (name: string): PElement => ({ _type: 'class', package: 'p', name, properties: [] });
const classMapping = (name: string, mapped: string): PElement => ({
  _type: 'mapping', package: 'p::mapping', name,
  classMappings: [{ _type: 'pureInstance', class: `p::${mapped}`, root: true }],
});

const graph = new ModelGraph({
  _type: 'data',
  elements: [
    cls('Trade'), cls('Firm'),
    classMapping('TradeMapping', 'Trade'), classMapping('FirmMapping', 'Firm'),
    {
      _type: 'mapping', package: 'p::mapping', name: 'Model',
      includedMappings: [{ includedMapping: 'p::mapping::TradeMapping' }, { includedMapping: 'p::mapping::FirmMapping' }],
    },
    { _type: 'runtime', package: 'p::runtime', name: 'Browser', runtimeValue: { _type: 'engineRuntime', mappings: [{ path: 'p::mapping::Model' }] } },
  ],
} satisfies PureModelContextData);

describe('the mapping a class query opens on', () => {
  it('counts a mapping that only includes the class mapping', () => {
    assert.deepEqual(graph.mappingsFor('p::Trade'), ['p::mapping::Model', 'p::mapping::TradeMapping']);
    assert.deepEqual(graph.mappingsFor('p::Firm'), ['p::mapping::FirmMapping', 'p::mapping::Model']);
  });

  it('opens on the mapping a runtime runs, with its runtime', () => {
    for (const c of ['p::Trade', 'p::Firm']) {
      const mapping = graph.defaultMappingFor(c);
      assert.equal(mapping, 'p::mapping::Model');
      assert.deepEqual(graph.runtimesFor(mapping!), ['p::runtime::Browser']);
    }
  });

  it('falls back to the first mapping when no runtime runs any', () => {
    const bare = new ModelGraph({ _type: 'data', elements: [cls('Trade'), classMapping('TradeMapping', 'Trade')] });
    assert.equal(bare.defaultMappingFor('p::Trade'), 'p::mapping::TradeMapping');
    assert.equal(bare.defaultMappingFor('p::Nothing'), undefined);
  });
});

describe('a data space over what its data products publish', () => {
  const product = (name: string, mapping: string): PElement => ({
    _type: 'dataProduct', package: 'p', name, accessPointGroups: [{ id: 'model', mapping: { path: mapping } }, { id: 'tables' }],
  });
  const context = (name: string, of: string, group: string, runtime?: string) => ({
    name, mappingProvider: { element: { path: of }, keys: [group] }, ...(runtime ? { defaultRuntime: { path: runtime } } : {}),
  });
  const desk: PElement = {
    _type: 'dataSpace', package: 'p', name: 'Desk', defaultExecutionContext: 'live',
    executionContexts: [context('live', 'p::DeskProduct', 'model', 'p::Live'), context('nowhere', 'p::DeskProduct', 'model'),
      context('tables', 'p::DeskProduct', 'tables', 'p::Live')],
  };
  const g = new ModelGraph({
    _type: 'data',
    elements: [
      cls('Trade'), cls('Firm'), classMapping('TradeMapping', 'Trade'), classMapping('FirmMapping', 'Firm'),
      product('FirmProduct', 'p::mapping::FirmMapping'), product('DeskProduct', 'p::mapping::Desk'), desk,
      { _type: 'dataSpace', package: 'p', name: 'Firms', defaultExecutionContext: 'model', executionContexts: [context('model', 'p::FirmProduct', 'model')] },
      { _type: 'mapping', package: 'p::mapping', name: 'Desk', includedMappings: [{ includedMapping: 'p::mapping::TradeMapping' }, { includedDataSpace: 'p::Firms' }] },
    ],
  } satisfies PureModelContextData);
  const space = g.dataSpaces.get('p::Desk')!;

  it("runs on its product's model and its own runtime, the classes of the data spaces it includes among its own", () => {
    assert.deepEqual(g.executionOf(space), { context: 'live', mapping: 'p::mapping::Desk', runtime: 'p::Live' });
    assert.deepEqual(g.mappedClasses('p::mapping::Desk'), ['p::Firm', 'p::Trade']);
  });

  it('refuses by name a context with no runtime, no such context, and a group that is no model', () => {
    assert.throws(() => g.executionOf(space, 'nowhere'), /no execution context 'nowhere' with a mapping and runtime/);
    assert.throws(() => g.executionOf(space, 'gone'), /no execution context 'gone' with a mapping and runtime/);
    assert.throws(() => g.executionOf(space, 'tables'), /p::DeskProduct has no model access group 'tables'/);
  });
});
