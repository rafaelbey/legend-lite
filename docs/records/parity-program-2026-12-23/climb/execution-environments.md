# A service that leaves its runtime to its query

2026-12-24, construct SV-32 of `docs/ENGINE_SURFACE.tsv`; SV-35 (an environment's `runtimeComponents`) is read and
refused by name, and stays open. Each shape was run as a service test on legend-engine and on lite, over two mappings
of one table.

| the query ends with | legend-engine | lite before | lite now |
|---|---|---|---|
| `->from(mapping, runtime)`, nothing beside it; a filter after it; over `project(~[...])`, over a table | answers | skipped | the same |
| `->from(environment->get($key))` in a Multi, the key a test's parameter: root, child, filter, groupBy both ways, graph fetch | answers | refused | the same |
| `->from(environment->get('QA'))` in a Single, the key written (or both keys of a group); the suite gives connection data | its test runner fails in its set-up (`this.keys` is null); with no connection data it passes | skipped | the environment's answer |
| `->from(environment->get($master, 'sub'))` in a Multi, a group by its master key | runs over the runtime's own connection: the suite's data is not put in its place | refused | the environment's answer, over the suite's data |
| `->from(environment->get('QA'))` or `->get('QA', $sub)` in a Multi, the first key written | does not compile (`InstanceValue cannot be cast to VariableExpression`: a Multi's key is the parameter `get` is given) | refused | refused by the compile of legend-engine's code; the environment's answer in lite's own |
| a key of no execution | a null pointer | refused | refused in `get`'s own words |
| an execution given by `runtimeComponents` | its test runner fails (no runtime) | refused | refused by name |

**Not covered:** `graphFetch(...)->from(...)->serialize(...)`, which lite refuses wherever it stands (lane 1's), and a
service whose runtime is written in place (`runtime: #{ ... }#`), whose tests are still skipped. Refused by name, as a function's test
already is: a runtime whose connection declares test data of its own, and a suite that gives the model store a document.
An environment's `runtimeComponents` (SV-35) are read and refused by name, not run.

**In the corpus:** `99-environment-services.pure` (`scripts/corpus/environments.py`) re-asks eleven existing services, whose
rows it expects: eight end their query in `->from(mapping, runtime)`, three read an execution environment by key and are
tested once a key. Fourteen tests, the same on legend-engine and on lite.
