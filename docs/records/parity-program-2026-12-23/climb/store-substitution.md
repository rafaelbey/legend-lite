# Store substitution (2 tests)

**What the rows named.** 2 tests over `hier::IssuerMappingProd`, which is
`include hier::IssuerMapping[hier::IssuerDB->hier::IssuerDBProd]`: "the query reads a store the test runtime does not
bind".

**What was wrong.** The included mapping's tables kept the original store's connection, so a runtime that binds the
substitute alone was refused.

**What changed.** Legend-engine asks Pure's `Mapping.resolveStore` for one thing, the connection a query runs on
(`cluster.pure`); the tables stay the ones the included mapping names, as their own store declares them. A table
reference now carries the store it is connected through beside the store that declares it, set from the including
mapping's own resolutions, which compose through nested includes.

**Tests.** `StoreSubstitutionIntegrationTest`, its answers legend-engine's: an association's join, a graph fetch, two
levels of includes, a write and a staged let, and a mapping that substitutes nothing, refused as before.
`DeploymentPlannerTest`: a deployment's datasets, read through a mapping whose store is substituted.
