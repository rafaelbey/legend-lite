# The execution a service's test is of (5 tests)

**What the rows named.** 2 tests of `N4_TradeMultiExecution`, "a multi-execution service"; 3 services over
`stress::LinksRT`, "several mappings of the runtime bind the class".

**What was wrong.** The runner took a service's runtime and left out the mapping beside it, so a runtime that lists
several mappings had to choose one. It took no service of several executions at all.

**What changed.** A test runs over the mapping its execution names, on that execution's runtime. A service of several
executions by key runs a test over each execution whose key the test names, and over every one where it names none, as
legend-engine's `ServiceTestRunner` does; the test's one result is the first run that does not pass, its key in the
reason. Legend-engine reports a result a key; a test passes in lite where all of its pass there.

A suite's data is a connection's, and every store read through that connection has it. It is taken by the id the runtime
gives the connection, or by the connection's own name where the runtime lists its stores under it (`connectionStores`). An id the runtime does not have is another execution's data and is left
alone, as legend-engine leaves it; before, a runtime of one connection took it in place of its own. A suite with no data
runs on the runtime's own connections, over the execution's mapping all the same.

**Refused by name.** A suite that gives data, and none to one of the runtime's connections to a
database, which legend-engine fails. Keys that name no execution (legend-engine runs nothing and reports nothing), and a service whose
executions are an execution environment's.

**Tests.** `ServiceTestExecutionsTest`, its verdicts legend-engine's.
