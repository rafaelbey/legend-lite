# A test's JSON for the model store (1 test)

**What the rows named.** `F37_SubstringPure`, "a service test's data for the store ModelStore: ExternalFormat".

**What was missing.** The runner gave data to relational stores alone. And a runtime that names its JSON connection
(`ModelStore: [ json: sub::JsonConn ]`) had no JSON at all in lite, in a test or out of one: only a connection written in
place was read.

**What changed.** A test's document takes the place of the one its runtime's JSON connection holds, for that
connection's class, as legend-engine's `ModelStoreTestConnectionFactory` does. A mapping's test gives the model store
a class's document by name. A runtime's named JSON connection is read as one written in place is
(`ModelContext.jsonConnections`).

A query of the source class itself reads its own runtime's document, where another runtime over the same mapping holds
one too.

**Refused by name.** What legend-engine fails: a suite that gives data, and none to the runtime's JSON or XML connection;
a service's data by class, or by the store; a content type that is not `application/json` to the letter; a second
document for a service's connection; and data given twice, a store's in a mapping's or a function's test, the rows of a
table with a key (lite kept the last of them). Instances written in Pure, and XML. And what legend-engine runs:

- a document for a function's own test, whose `from()` reads the project's;
- a document where the runtime has several connections of the model store, since lite does not keep which one an id is;
- a mapping's test that gives several classes' documents: legend-engine reads the first one's alone, and fails a query of
  another ("No connection available for source class", upstream finding F130);
- the rows of a table with no key given in two entries for one connection, which legend-engine loads one after the other.

**Tests.** `ServiceTestDocumentsTest`, its verdicts legend-engine's but for those four refusals; `JsonM2MIntegrationTest`,
`DeclaredChainRuntimeTest`.
