# A live client of our own, or Deephaven's? (2026-12-20)

The user asked on 2026-12-17 for a follow-up at the end: "let's put a follow-up at the end to revist if we can build
our own live JS push mechanism clean-room from apache 2 protocol or we just keep deephaven one forever for
JS/Python/Java and make users download from DeepHaven directly for python and java - I wonder for python if it can
also be dynamic from server". The landing plan (`docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md` §5) wrote it as four
questions.

The answers come from licence files and metadata (NOTICE files, POMs, PyPI, npm), the jars' lists of files, the Apache
2.0 protocol jar's `.proto` files, public documentation (Barrage's and grpc-web's) and one web search, read on
2026-12-20 unless a row says otherwise, and from lite's own code and documents. No Deephaven client or server code was
read for this page. Each claim names its source beside it, and what the four questions do not need is left out.

## What each part of Deephaven is licensed under, at 43.3 (released 2026-12-17)

| Part | Licence | Where it says so |
|---|---|---|
| The protocol definitions, `deephaven-proto-backplane-grpc` 43.1 and 43.3 | Apache 2.0, since 42.9 | the NOTICE in both jars: "Licensed under the Apache License, Version 2.0"; the jar's POMs (42.8 the Community License, 42.9 Apache 2.0) |
| Java helpers for Arrow Flight, `deephaven-proto-backplane-grpc-flight` 43.1 and 43.3 (another jar, despite the name) | Deephaven Community License 1.0 | the NOTICE in both jars |
| Barrage, the streaming format over Arrow Flight | Apache 2.0 | github.com/deephaven/barrage, its LICENSE |
| The Python client, `pydeephaven` 43.3 | Apache 2.0 | pypi.org/pypi/pydeephaven/json: `"license":"Apache-2.0"` |
| The Python ticking client, `pydeephaven-ticking` 43.3 | Apache 2.0 | its PyPI page: "Apache Software License (Apache-2.0)" |
| The Go, C++ and R clients | Apache 2.0 | each client's own LICENSE in deephaven-core, read on 2026-12-10, a week before 43.3 (`docs/DEEPHAVEN_END_TO_END_PLAN_2026_12_10.md`) |
| The JS API's TypeScript types, `@deephaven/jsapi-types` 43.3.0 | Apache 2.0 (types only, no running code) | registry.npmjs.org: `"license":"Apache-2.0"` |
| The JS API itself, `dh-core.js`, served by the server | Deephaven Community License 1.0 | the NOTICE in `deephaven-web-43.1.jar`: "Licensed under the Deephaven Community License Agreement 1.0" |
| The Java client, `deephaven-java-client-session` and `-barrage` 43.3 | Deephaven Community License 1.0 | their POMs on Maven Central |
| The server | Deephaven Community License | deephaven-core's LICENSE.md |

Nothing lite ships links a Deephaven jar. In lite's build, Deephaven's jars appear only where Bazel keeps them out of
anything shipped (`MODULE.bazel`, "NEVER SHIPPED"):
- `@maven_runner`, legend-engine's execution stack, for the engine runner;
- `@maven_upstream`, the legend-engine modules that referee lite;
- `@embedded_deephaven`, the server the tests run on ("A test input only, under the Deephaven Community License").

The one Deephaven jar a lite test reads itself is `@deephaven_proto_jar`, the Apache 2.0 protocol jar, read as a zip
and never on a classpath.

## The four questions

**1. Can a live client be written from the Apache 2.0 material alone, and what would it cost?** Probably, with one
point to prove first.
- **The material is there for what an update means.** Barrage's public documentation (deephaven.io/barrage/docs) covers
  the following:
  - subscribing: "The main subscription mechanism is initiated via a `DoExchange`";
  - a viewport of rows in position space;
  - the update messages, which carry rows added, removed, shifted and modified;
  - the wire format of a row set.

  The question asks for a client written from this material alone, without reading Deephaven's own client code (the
  user: "clean-room from apache 2 protocol"), and the documentation is enough: it gives the order in which an update
  is applied and the wire formats of a row set and of a shift.
- **The point to prove first: how a page holds a subscription.** `DoExchange` is a two-way stream, and a page speaks
  gRPC-web, which carries only one-way streams from the server: grpc-web's README lists unary and server streaming,
  and says client and two-way streaming are not supported. Lite's own browser code works within that today, since
  reading a table needs no two-way stream. The Apache 2.0 protocol files show Deephaven's pattern for a page: a
  two-way stream split into an `Open…` server stream and `Next…` single calls (`console.proto` and `object.proto`:
  "browser's can't do bidirectional streams without websockets"). The jar also holds generated classes named
  `BrowserFlight…`, with no `.proto` file to say what they are, and Barrage's documentation does not say how a page
  subscribes.
  So the work starts with a small proof: follow one ticking table from lite's own code, from the Apache 2.0 material
  alone. If that fails, the other road is lite's Java server holding the subscription (Arrow's Flight library and
  Barrage's format are Apache 2.0) and passing the updates to the page. That adds a hop, a Java reader of Deephaven
  that lite does not have today, and the live stream then runs through lite's server.
- **Half of it is built.** Lite's browser code already speaks Deephaven's protocol with its own code
  (`engine-client/src/deephaven.ts`, `deephaven-ipc.ts`, `deephaven-rows.ts`, about 1,240 lines). It signs in, keeps
  the session alive, makes and lets go tables, and reads rows as Arrow with lite's own decoders. Only following a
  ticking table uses Deephaven's JS (`deephaven-live.ts`, about 300 lines around it).
- **What is new:**
  - the subscription exchange;
  - Barrage's FlatBuffers messages;
  - decoding a row set;
  - applying each update to the rows a window holds;
  - changing the viewport;
  - tests against the real server, whose lanes CI already runs.

  An estimate, not a measurement, if the proof succeeds: one to two thousand lines of TypeScript and their tests, about
  the size of the session code above. Most of the risk is in applying each update in order: removes, then shifts, then
  adds, then modifies (Barrage's Concepts page, "Update Model").

**2. Or do the three runtimes keep Deephaven's own clients?** It differs by runtime.
- **Python:** Deephaven's own client is Apache 2.0. Lite may use it, and so may users, with no licence step.
- **Java:** Deephaven's client is under its Community License, so lite cannot link it. A user who wants it downloads it
  from Maven Central. Lite's Java side needs no live client today: it only plans, and has no connector for Deephaven
  (`core/src/main/java/com/legend/exec/Connectors.java` makes it `Unbuilt`). The browser reads (DoGet) and follows
  live.
- **The browser:** today it loads Deephaven's JS from the user's own server at run time and never bundles it. That was
  ruled on 2026-12-17 ("For the live, I'm okay to start with 2 for now").

**3. Can Python load Deephaven's client from the server at run time, as the browser does?** No such way was found, and
none is needed. The server's web jar (`deephaven-web-43.1.jar`, by its list of files) holds `jsapi/`, `ide/` and
`iframe/` and no Python file, and lite's page loads the JS API from `/jsapi/dh-core.js`
(`engine-client/src/doors/deephaven-api.ts`). The Python client is Apache 2.0 and installs from PyPI (the table above).

**4. What licence do Deephaven's client libraries carry by then?**
- **Apache 2.0:** the protocol definitions since 42.9 (their POMs), the Python clients since 43.0 (PyPI), and the Go,
  C++ and R clients (their LICENSE files).
- **The Deephaven Community License:** the Java client, and the JS API that a page runs.

One web search on 2026-12-20 ("Deephaven client libraries license change Apache 2.0 pydeephaven java client 2026")
found no announcement of the Java or JS client moving to Apache 2.0.

## Recommendation

- **Keep the browser as it is for now.** It loads Deephaven's JS from the user's own server, and it works.
- **Put "a live JS client of our own" on the landing plan's list of what is still open, starting with the proof
  above.** If the proof succeeds, it is moderate in size, and it removes the last piece of Deephaven Community code
  that a lite page runs. Build it only when that matters (a user who cannot allow it, or a need of the desk's), or drop
  it if Deephaven moves its JS API to Apache 2.0.
- **For Python,** use Deephaven's Apache 2.0 client when lite's Python side needs live push.
- **For Java,** need nothing until a Java live read is asked for. Then write it from the same material.
