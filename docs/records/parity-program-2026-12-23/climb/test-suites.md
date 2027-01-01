# Assertions and suites the test runner did not run (94 tests)

**What the rows named.** 36 tests with an `EqualTo` assertion, "an assertion kind it does not judge"; 60 tests of a
mapping, "a mapping's tests".

**What was missing.** The runner judged `EqualToJson` alone, and ran a service's tests alone.

**What changed.**

- `EqualTo` compares the text the service writes in the test's serialization format, character for character.
- A mapping's test runs its suite's query over the mapping, with the data the test gives its stores, and answers
  legend-engine's `RAW` format: a graph fetch's objects with nothing around them.

**How the rows moved.** All 36, and 58 of the 60, are `same`. The two left (`MT_CheckMapping`) are checked fetches: one
refused, one wrong, as the services with the same queries are.

With `wrong-answers.md`'s 16, landed together; no test left `same`:

    before: features in scope 148: right in lite 121, refused 22, wrong 5; tests 6283: same 5995, refused 223, wrong 65
    after:  features in scope 148: right in lite 129, refused 18, wrong 1; tests 6283: same 6105, refused 128, wrong 50

**What is left.** A function's own tests (4). Their data and assertions are parsed into records of their own
(`Protocol.PTestPayload`, `PAssertion`), a second form of what a service's and a mapping's tests hold, so running them
as they are would take the runner to 45 more of the core's members. One form for all three comes first.

**Tests.** `MappingSuitesTest`, `ServiceTestUnjudgedAssertionTest`.
