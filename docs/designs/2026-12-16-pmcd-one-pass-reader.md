# A model's protocol JSON read in one pass, from its text to the protocol records (2026-12-16)

**Signed off:** the user, 2026-12-16: "Yes let's do it, let's not go too crazy on docs and audits of the docs, let's
write a simple doc so we don't lose our goal and then spend most of our time building", to the reader described to
them: the model's JSON read once, straight into the protocol records, with no tree of JSON nodes, no separate walk
for the protocol upgrade, and no second reader left behind. On errors: "We don't need the exact error order if that
makes it simplier and faster - if it's kinda free then we should have great error messages".

## The problem
Reading a Studio model's JSON (a PMCD) is slow, in the browser's module and on the JVM. On the JVM, for a 9.5 MB
model of 1,570 elements (`lambdaReturnType` takes about 210 ms, `compile` about 350 ms), reading the JSON takes
about 96 ms:

| step | median | allocated |
|---|---|---|
| `Json.parse`: a tree of 130 thousand maps | 46.5 ms | 42.5 MB |
| `ProtocolUpgrade`: a walk of the whole tree for three older shapes | 17.9 ms | 3 MB |
| `ModelReader`: the records, by map lookups | about 25 ms | 15.1 MB |
| the records to the compiler's model | 6.6 ms | 6.0 MB |

In Chromium, `Json.parse` and `ModelReader.read` are 25% of `lambdaReturnType`'s 515 ms, and the collector, which
collects mostly these trees, is another 23%. The tree is built only to be read once.

## The approach
1. **One pass over the text, into a flat index** (`com.legend.json.JsonTape`). Each value is a number with four
   slots: its kind and where its subtree ends, its place in the text, its key and its string. There is no object
   for each value and no map for each object. It uses `Json.parse`'s grammar, its parser, its messages and the
   places it names. Measured on the same model: 36.4 ms and 15.3 MB, against 86.8 ms and 42.5 MB for `Json.parse`
   in the same run. Converted back to a tree, it equals `Json.parse`'s.
2. **The readers build the records from the index.** `Wire` finds a field among its object's fields in the index,
   marks it taken with a bit, and at `done` refuses any field not taken, naming it, as it does now. The readers'
   rules do not change; the type of the node they read changes.
3. **The protocol upgrade's three conversions move into the readers that meet those shapes.**
   - A `var` with a `class` is read as having that type.
   - A `var` of type `Result` with no type argument is read as `Result<Any|1..*>`.
   - A `new` of `BasicColumnSpecification`, `TdsOlapRank`, `AggregateValue` or `Pair` is read as its call.

   `ProtocolUpgrade` and its walk are deleted.
4. **The edge indexes the request's text once**, and the model and the lambda are read from that index.
5. **A field kept as JSON** (persistence, connection extensions, a section kept whole) builds a `Json` tree of that
   field alone.
6. **Errors** name the line and the column of the value refused, which the index holds for every value. Within an
   object, a field no rule takes is refused in the text's order; a field a rule needs and lacks is refused when the
   rule asks for it (the exact order is not needed: the user, above).

Why an index, not a reader that streams each record from the text:
- Studio writes each object's keys alphabetically after `_type`. The readers ask for them in the record's order, and
  often decide from one field how to read another (`function` before `parameters`, `rawType` before
  `typeArguments`). A streaming reader must buffer or rescan each field read out of order.
- A switch on a key costs what finding it among the four or so fields of an object costs: a hash and a compare.
- So streaming would save only the index's arrays, about 4 ms over a scan of the bare tokens. It would also rewrite
  the readers' 2,000 field reads.

## What it will not do
- The normalizer and the checks of its synthesized functions: step 2, next.
- Holding a compiled model between requests: it needs the user's word.
- `wasm-opt`.
- The text door.
- `Json.parse` stays as it is for its other callers.

## The proof
- The readers' tests and the round trips are unchanged; `emit(read(json))` still gives the same bytes.
- On the 9.5 MB Studio model, the new reader gives the same records as main's reader, checked once before the old
  reader is deleted.
- The conversions are judged by legend-engine's own read of the same JSON, with its converters (the older-JSON
  parity test, and the read parity test's converted elements), and by hand-written expected answers. No copy of the
  old walk is kept, not even in a test (the user: "if we keep a copy we will always be tempted to use it as a
  fallback").
- Timings on the JVM and in the module, in Chromium and Node.
- A test whose expected answer moves (an error message with its new place) is listed for the user before merging.

## Tier and landing
`core/` and `json/`: an xhigh audit. One PR.

## Amended 2026-12-16: a cursor over the text, not an index

**Signed off:** the user, 2026-12-16, asking "What is the real clean sheet expert design for the reader to be as fast as
possible?", answered with the reader below, and then: "Should we use the current index code for inspiration but build
our expert one now instead of fighting index?"

**Why.** Measured on the 9.5 MB model, each read in a JVM process of its own:

| step | median |
|---|---|
| a bare scan of the text, every string value cut from it | 14.4 ms |
| the index (`JsonTape`) | 26.3 ms |
| the index and the readers on it | 51.1 ms |

The estimate above, that the index costs about 4 ms more than a scan of the bare tokens, was wrong: it costs 12 ms. The
readers on it cost 25 ms more, finding each field among its object's, marking it, and making a node, a list and a
closure for what they read.

**The approach** (it replaces points 1, 2, 4 and 5 above; points 3 and 6 stand):
1. **One cursor reads the text front to back** (`com.legend.json.JsonCursor`), with `Json.parse`'s grammar, messages
   and places. There is no index and no tree.
2. **Each rule reads its object's fields in the order written**, with a switch on the key, into the record's parts,
   and builds the record when the object ends. A key the parser has read before comes back as the same string, so no
   key is copied. A field no rule reads is refused where it is written. A field a rule needs and lacks is refused at
   its object's end.
3. **`_type` is read first.** Studio and legend-engine write it first; when it is not first, the cursor looks ahead
   for it and comes back.
4. **A field whose reading depends on another field** (a `func`'s parameters on its function) is read in the order
   written when the field it depends on comes first. Otherwise its place is kept, and it is read when its object
   ends.
5. **A field kept as JSON is read as a tree of that field alone.** The edge reads a request's top level the same way:
   its model is read as the cursor meets it; each other field's place is kept, and the field is read from there when a
   route asks for it (a lambda by the lambda's reader).
6. **Errors** name the line and the column where the cursor stopped, computed only when one is raised.

**Proof**, besides the tests above:
- The 9.5 MB model reads to the same records as the index's reader gave.
- `JsonTape`, `Wire` and `Node` are deleted with the index.
- Timings are taken as before.

**Guards.** The readers' switches on the wire's field keys are not counted as bare-name arms
(`PlatformNamesGuardrailTest.JSON_READERS`), as the parser's switches on its keywords are not; the pin moves down, 188
to 185.

## Amended 2026-12-16: the follow-ups

**Signed off:** the user, 2026-12-16, on the follow-ups as described to them (on the JVM, the reader and the typer on a
large-stack thread, and the module's ceiling measured; lite's own routes on the new reader; the third audit's nits):
"Nice work! Let's do the fixes now too".

1. **A request as deep as it may be, on the JVM.** A request nests to 4,096 JSON levels: a lambda of 2,046 nested
   calls. On the JVM's default 1 MiB stack the reader read about 1,000 of them and the typer about 500, and a deeper
   one was answered 500 with a stack overflow. Now:
   - the reader reads a call's parameters directly: two frames a level where it took eight, about 2,000 nested calls
     on the default stack;
   - the server runs each route on a thread whose stack is `Transport.STACK`, 16 MiB. Planning 2,040 nested calls
     needed 8 MiB, the most any route was measured to need; 16 MiB is twice that. On the usual settings the space is
     reserved, not taken (Linux's strict overcommit counts it all).

   `EdgeServerWireTest` posts a lambda of 2,046 nested calls through the socket and it is answered; one of 2,047 is
   refused by the depth limit.
2. **In the browser** the stack cannot be raised. The reader now reads to the request's limit there too; the typer
   ends at about 428 nested calls (seven functions a level). Raising that needs the typer to read a chain of calls in a
   loop, or smaller frames: not done here.
3. **Lite's own routes read a request in one pass**, as legend-engine's do (point 5 above). `LiteV1Api.read` keeps
   each field's place, and a query is read by the lambda's reader from its place in the body, never as a tree; a
   refusal of a query names its place. `query/run` checks its params against the parameters the reader read, so a
   parameter its older JSON types by `class` is typed there as everywhere else.
4. **A caller that holds a tree keeps the tree entries**, among them `ProtocolReader.lambda(Json.Obj)`,
   `ProtocolReader.let(String, Json.Node)` and `PureComposer.lambda(Json.Obj, Style)`. A model action edits a tree;
   legend-engine's batch route and the host's execute hold their request as one. Each entry writes the tree and reads
   it with the one reader; nothing reads a tree another way.

## Amended 2026-12-16: the browser's refusal; no limit for Pure text

**Signed off:** the user, 2026-12-16, on the follow-ups described to them after #324 merged: "Great let's do it"; on
the limit for Pure text, once its cost was known: "Should we just not do this", and to dropping it, "Okay".

1. **The browser refuses a request deeper than its stack.** The page's glue catches the overflow where it calls a
   module (`engine-client/src/out-of-stack.ts`: V8's and JavaScriptCore's `RangeError`, SpiderMonkey's
   `InternalError`, told by their words) and answers byte for byte as the server answers a `StackOverflowError`, in
   its words, `StackOverflowError: null`: legend-engine's 500 envelope on legend-engine's routes (the execute's halves
   among them), lite's refusal of kind `internal` on lite's own (the planner's `ERR`; a 500 on the engine module's
   `/api/lite/v1/` routes). Before, the error escaped: the planner's worker called it "the planner could not load",
   and the engine module's port rejected its promise with it. The module is kept, as the server serves the next
   request after one: what a Java `finally` would restore, which the browser's error skips, is the request's own state
   but for `RunScope`'s planning name, which only a session's statements read, and the modules send none. The test
   asks again after overflows in a row, a held model's among them, and is answered as before them.
2. **No nesting limit for Pure text: looked at and dropped.** A text nesting deeper than the stack is refused as a
   defect, 500, after up to `Transport.STACK` of stack. A limit would need a count in 18 recursive rules in 11 files,
   and, since a chain of arrows is flat text that reads to a deep tree, a check of each parsed tree too: measured at
   2.5% of every text parse (1.1 ms of 44.6 ms on a 3 MB model, whose deepest body is 11 levels). The SQL and Cypher
   parsers have no nesting limit either. (Measured 2026-12-16 by probes not kept: the rules, the cycles of the parsers'
   call graph read from their bytecode; the cost, a walk of every parsed body's tree, timed on the JVM.)
