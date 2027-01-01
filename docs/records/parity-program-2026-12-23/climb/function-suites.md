# A function's own tests (4 tests)

**What the rows named.** 4 tests of `stress::rules::tradesByStatus`, "a function's tests".

**What was in the way.** A function's test data and assertions were parsed, read, printed and emitted by a second family
of records, `PTestPayload` and `PAssertion`, the same shapes as a service's and a mapping's. They are gone: every test's
data is a `PEmbeddedDataValue` and every assertion a `PTestAssertion`, with one reader, one printer and one emitter.

**What the runner does,** as legend-engine's `FunctionTestRunner`: the function's body, its parameters bound to the
test's values, on the runtime the function names; the suite's data in place of that runtime's connections; the answer in
the `RAW` format. A function that names no runtime runs over no store, whatever data its suite gives.

**What an answer is where no store was read.** The value itself. `EqualTo` compares it with a value of its own type
alone, a string, a whole number, a float or a boolean (`3` is not `'3'`, nor a decimal a float), and `EqualToJson` reads
the JSON a String holds, any other answer failing.

**A test's value is of its parameter's declared type,** a service's test's too, as legend-engine checks it: the type and
the multiplicity the parameter declares choose the overloads the body calls. An execute request's value is still of its
own type there: legend-engine converts one as it runs (a whole number to a float, a text to a date), which lite does not.

**Refused by name.** Data for a store the runtime does not bind (legend-engine runs the test on the store's real
connection), and data beside a connection that declares test data of its own (legend-engine puts the suite's in its
place; here both would load).

**What is left.** A graph fetch over a class that another function reads
(`inner()->graphFetch(...)`): the test planner refuses it, in a service's test as well.

**Tests.** `FunctionSuitesTest` and `ServiceTestParametersTest`, their verdicts legend-engine's.
