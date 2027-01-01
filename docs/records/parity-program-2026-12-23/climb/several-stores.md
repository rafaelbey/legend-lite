# Test data for several stores (8 tests)

**What the rows named.** 10 tests that give more than one store data: "the test runtime binds one".

**What was missing.** The runner bound one store to its test connection. Legend-engine gives each store of the runtime a
test database of its own (`TestRuntimeBuilder`).

**What changed.** Every store given data is bound to the one test connection, and the connection's data is every
store's, each table looked up in the store that declares it. One database holds them all, so a table name that
two of the stores declare, in any schema and case, is refused by name: there the two may be one table, and a read of one
store's would answer the other's rows. Two stores with tables of one name in different schemas are refused with it.

**What is left.** `H_IssuerBinding` and `H_IssuerBindingBool` run now, and meet a property mapped by a Binding
transformer, which lite does not map. The feature row of the Binding transformer reads `right` all the same: the corpus
credits it to `H_Issuer`, whose class has one and whose query does not project it.

**Tests.** `ServiceTestStoresTest`, its answers legend-engine's.
