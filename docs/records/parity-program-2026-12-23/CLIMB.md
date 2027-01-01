# The climb: one entry a cause fixed (from 2026-12-23)

The design: `docs/designs/2026-12-23-parity-program.md`. Each entry says what the rows named, what was wrong, what
changed, and how the rows moved on DuckDB. The counts are the rows' own (`bazel run //scripts/corpus:parity`); none is
a pin.

From the third on, an entry is its own file in `climb/`, named by its cause, so that lanes working side by side do not
meet in this one. How a lane works: `LANES.md`.

## 1. A service whose query takes a parameter (171 tests)

**What the rows named.** 171 tests refused with "no class admits the body": every stress service whose query declares
a parameter, but one.

**What was wrong.** The service test runner wrote each of the test's values as a `let`, and then ran the whole
parameterised lambda after them, as a value. The query's body never ran, and the test door refused a lambda as an
answer.

**What changed.**

- The runner binds a test's values as the edge binds an execute request's
  (`com.legend.edge.ExecuteInputs.boundParameters`): each parameter the query declares becomes a `let` of its value,
  ahead of the body, and the body runs. The Deephaven stress cases held a copy of the same binding; they share the
  runner's now.
- That binding refused every parameter given no value. Legend-engine refuses only one that must have a value: its
  plan's validation (`FunctionParametersParametersValidation`, at the pin) reads `lowerBound > 0`. Lite's own plan
  road already has that rule (`exec.PlanParameters.check`). The edge's binding now has it too: a parameter that may be
  empty and is given no value is empty, of its declared type. So an execute request at legend-engine's door that
  leaves out an optional parameter now runs, where lite refused it and legend-engine does not.
- The model's compile already refuses a test that leaves out a required parameter, as legend-engine's does.

**How the rows moved.** 167 of the 171 are now `same`. The other 4 are refused for another cause: a StrictTime
property over a column lite reads as text. No test left `same`.

    before: features in scope 148: right in lite 112, refused 31, wrong 5; tests 6283: same 5813, refused 405, wrong 65
    after:  features in scope 148: right in lite 116, refused 27, wrong 5; tests 6283: same 5980, refused 238, wrong 65

**Tests.** `ServiceTestParametersTest` (a value given, an optional and a list parameter given and not given, a
required one left out, a value for no parameter), on every lane; `ExecuteInputsTest` (the edge's rule).


## 2. Classes mapped model-to-model over a chain of mappings (35 tests)

**What the rows named.** 35 tests refused with "no mapping of the test runtime binds the class": the stress services
whose class is mapped model-to-model and whose test runtime binds a `ModelChainConnection`.

**What was wrong.**

- Lite did not read a `ModelChainConnection` a runtime declares. The service test runner dropped the runtime's model
  connections, and the resolver knew only a chain a query writes itself.
- Behind that, and in every query over model-to-model classes, chain or none: a navigation's target was found by the
  property's name, and its properties were read off the source's own class instead of through the mapping's
  transforms. Where the two layers use a name for different things (`code` is `name` one layer up), the answer was
  wrong, with no error. Of 115 such queries, `main` answered 36 right and 41 wrong, and refused 38; under a declared
  chain it refused all 115.

**What changed.**

- A runtime's declared chain is read. Each set's source class is read in the chain's next mapping, as legend-engine
  reads it (`core/store/m2m/chain.pure`, `core/pure/mapping/modelToModel.pure`, at the pin), and a source class's JSON
  connection comes before any mapping's set of the class. A second `ModelChainConnection` is refused, as there.
- One lookup answers what a navigation goes to, `ClassSources.navTarget`: the rows of the navigate step, read through
  the set the transform hands them on to. Projections, filters, sorts, groupings, `exists`, `isEmpty` and graph fetch
  use it, and none looks a target up by its name any more. `CastNav`'s own road for the first hop is deleted.
- A composed set keeps the source it is composed over (`ClassSource.over`), in place of that source's class name, so
  each later step knows the mapping it belongs to.
- A class's source carries what it was read in, its mapping, runtime, chain and JSON connections
  (`ClassSource.context`), and everything it navigates to is read there too. One field for the whole statement held the
  JSON connections before, so one part of a query could read another's.
- The model connections of a runtime a query writes as a value are read off that value once the functions around it and
  in it are inlined (`ExecuteChainAssembly.contextOf`, the one reader; `edge.RuntimeContexts`, a copy of it, is gone). One
  not known when the query is planned is refused. A query's own runtime stands alone, as legend-engine reads it: no
  connection of the request's runtime, or of a `from()` around it, is read for what it does not have.
- A transform lite cannot compose refuses its own property where a query reads it, in place of a separate list of
  deferred messages. In a union of model-to-model sets the same holds; a relational union is as it was.
- A set that hands its whole source on (`economics: $src`) reads the same row through the set its line names, over a
  table as over JSON. Where that set has a filter of its own it is refused: the filter was ignored.
- A transform that reads a property behind a navigation (`home: $src.work.code`) is refused in a projection or a
  filter: it was read off the target's column of that name.

**What is still refused**, each now named by its own cause: a transform that navigates inside an expression (6), maps
over a value (4), reads a derived property or calls a function (4), or builds an object (2); and a projection through
a model-to-model property over an association of its source (4).

**How the rows moved.** 15 of the 35 are now `same`. No test left `same`.

    before: features in scope 148: right in lite 116, refused 27, wrong 5; tests 6283: same 5980, refused 238, wrong 65
    after:  features in scope 148: right in lite 121, refused 22, wrong 5; tests 6283: same 5995, refused 223, wrong 65

**Tests.** `ModelToModelNavigationTest`: 121 queries over two and three layers whose names and navigations differ by
one place a layer, compared with the same classes mapped straight to the tables, under one mapping and under a declared
chain. `DeclaredChainRuntimeTest` (what each part of a runtime gives a source), `M2MRefusedTransformTest`,
`LineSetRowsTest`, `MappedPropertiesTest`.
