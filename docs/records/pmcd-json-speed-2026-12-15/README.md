# Reading a model's JSON (a PMCD) in the browser's module (2026-12-15)

**Question** (the user, 2026-12-15): "People are complaining that reading the json PMCD in wasm is super slow (not the
pure grammar text but the json form used in studio in compatibility mode) Can we profile and see if there are smart
expert fixes for this?", and then: "You are allow to fix anything anywhere that will help including the compiler", and
"Can we also look at dsl-json as a json parser to compare timing? See if their byte[] way is better in wasm".

**Answer.** On a model of 1,570 elements, its PMCD 9.5 million characters, the engine module (`//wasm:engine_planner`)
now compiles the PMCD 1.6 times faster (2,144 to 1,328 ms, the warm medians), answers `lambdaReturnType` on it 1.7
times faster (1,168 to 674 ms) and writes it as text (`jsonToGrammar`) 2.1 times faster (836 to 402 ms). The same
model given as text compiles 1.2 times faster (1,424 to 1,227 ms), from the compiler's share of the fixes. What the
PMCD costs over the text fell from about 720 ms a compile to about 100 ms. Every answer is the same, byte for byte, on
fifteen questions, among them the PMCD broken five ways.

Where the time went, before: the JSON parser built every string a character at a time through TeaVM's string builder,
whose one-character append went through its general insert; every object was built twice (a map of the default size,
then a copy); the protocol upgrade rebuilt the whole tree, though nothing in it was old; and the reader built a hash
set, and the text of its place, for every object. In the compile, the qualified names the mapping normalizer asked
about were each looked for in every imported package, about a million probes a compile, and a lambda's arity check
threw and caught an exception for each candidate overload. Garbage collection was 23% of the time.

What remains is the compile itself: in the module, reading the JSON is now about 260 ms of a PMCD's compile, compiling
the elements about 420 ms and type-checking every body about 580 ms; garbage collection is still 17% of the time. The
lever past that is not compiling again: Studio sends the whole PMCD with each request, and the module reads and
compiles it for each one, where a model given as text can be held compiled (`HeldModels`). Holding a PMCD so is a new
mechanism, so it is proposed below and not built. DSL-JSON's byte[] reader was compared and not adopted: on the same
bytes it is no faster than this parser, and reading bytes at all saves about 8 ms of a request (below).

**Round 2** (2026-12-16, [below](#round-2-2026-12-16-the-compilers-lookups-and-walks)). Asked whether every profile
optimization had been made before holding models, a second profile found a dozen small costs:
- the compiler built a set, a stream or a cut string for each lookup and walk;
- TeaVM's `String.equals` compared a character at a time.

With them fixed, measured against `main` on 20 interleaved pairs:

| Route | Faster | Pairs where the PR was faster |
|---|---|---|
| Compile the PMCD | 1.12 times | 17 of 20 |
| Compile the same model as text | 1.12 times | 20 of 20 |
| `lambdaReturnType` | 1.09 times | 16 of 20 |
| `jsonToGrammar` | about the same | |

Since the complaint, before round 1 against after round 2 in the same way: the PMCD's compile 1.66 times faster,
`lambdaReturnType` 2.00 times, `jsonToGrammar` 2.06 times and the text 1.26 times, each faster in all 20 pairs.

Every answer is the same. The profile is now flat. What remains is the JSON tree, the mapping normalizer run on
every request, and garbage collection; each needs a new mechanism. TeaVM's FULL optimization level was measured too: it
breaks the module.

## Method

- **The model:** every project's Pure text in `projects/` but the timeseries project's (the engine door's
  `grammarToJson` refuses its type parameters), one file after another ([scripts/make-model.sh](scripts/make-model.sh)):
  3,158,582 bytes, SHA-1 `6bcb0b9a93658cac240c848c3e23b8ff5451b42d` at `main` `e8998ac9`, 1,570 elements. The PMCD
  is the module's own `grammar/grammarToJson/model` of that text, without source information
  (`returnSourceInformation=false`): 9,554,024 characters.
- **The module:** `//wasm:engine_planner` (TeaVM 0.15.0, WebAssembly with garbage collection), built at `main`
  `e8998ac9` ("before"; `baseline` in the results) and with this change ("after"; `final2`), run in Node 22.23.5 with
  `--experimental-wasm-exnref`.
- **The routes** ([scripts/routes-bench.mjs](scripts/routes-bench.mjs)): each route five times a round, three rounds,
  the two builds alternating. Warm is the median of runs 2 to 5 of every round (12 runs); the fastest is of all 15.
  The model answers one compile error, before and after (a derived property calls `orElse`, which lite's catalog
  lacks); the compile route type-checks every body either way, and words the first error.
- **The phases** ([scripts/Bench.java](scripts/Bench.java), [scripts/phases-bench.mjs](scripts/phases-bench.mjs)):
  `Json.parse`, `ProtocolUpgrade.upgrade`, `ModelReader.read` (the upgrade included), the two together, and the two
  compiles, timed inside a module of their own, built from the same sources by scratch targets never committed
  (below): five runs a round after a warm-up, three rounds alternating (`bench0` before, `bench5` after), the median
  of the 15. On the JVM ([scripts/BenchJvm.java](scripts/BenchJvm.java)): fifteen runs after a warm-up, on the build's
  own JDK (Zulu 25.0.4).
- **The answers** ([scripts/answers.mjs](scripts/answers.mjs)): fifteen questions to both builds, each answer compared
  whole: the routes above, `grammarToJson` with and without source information, and the PMCD broken five ways (a field
  no reader rule takes, in the first object that can hold it and in the last; a string field holding a number; a
  boolean field holding a string; the document cut in half; a class no element defines, asked of two routes), with an
  escaped string and a repeated key that change nothing.
- **The parser's own differential** ([scripts/DiffJson.java](scripts/DiffJson.java), on the JVM): the parser at
  `e8998ac9` against this change's, on the repository's 118 JSON files and on the PMCD, each with forty truncations,
  forty one-character edits and forty insertions, then 300,000 random small documents and targeted cases (escapes,
  numbers at a long's edges, repeated keys, the depth limit): the same text, or the same refusal with the same
  message, in all 614,712 cases.
- **The profiles:** builds with TeaVM's names kept (`tools/teavm/TeaVmCompile.java`'s `setObfuscated(false)`, never
  committed), four compiles of the PMCD under Node's `--cpu-prof`, read by [scripts/prof.mjs](scripts/prof.mjs) (self
  and inclusive time by function), [scripts/callers.mjs](scripts/callers.mjs),
  [scripts/subtree.mjs](scripts/subtree.mjs) and [scripts/chain.mjs](scripts/chain.mjs).
- **Where:** a 4-core, 15 GB shared cloud container. Runs of one build vary by 20 to 40%; compare the medians and the
  ratios. An earlier run of the routes, three rounds on a build that differed in two small ways (without the builder's
  object appends, with a relation-type change since dropped), read 2,358 to 1,368 ms for the PMCD's compile, 1,446 to
  664 for `lambdaReturnType`, 922 to 442 for `jsonToGrammar` and 1,636 to 1,284 for the text: the before build was
  slower in that run, the after build about the same.

The scratch targets, added to `wasm/BUILD.bazel` with the two Java files copied to `wasm/scratch_pmcdbench/`:

```
load("//tools/java:defs.bzl", "legend_java_binary", "legend_java_library")

legend_java_library(
    name = "scratch_bench",
    nullaway = False,
    srcs = ["scratch_pmcdbench/Bench.java", "scratch_pmcdbench/BenchJvm.java"],
    deps = [":tab", "//core:edge", "//core:plan_side", "//json", "//tools/teavm:api"],
)

legend_java_binary(
    name = "scratch_bench_jvm",
    main_class = "pmcdbench.BenchJvm",
    jvm_flags = ["-Xmx6g"],
    runtime_deps = [":scratch_bench"],
)

teavm_wasm(
    name = "scratch_bench_wasm",
    main_class = "pmcdbench.Bench",
    deps = [":scratch_bench", "@maven_teavm//:org_teavm_teavm_classlib", "@maven_teavm//:org_teavm_teavm_jso"],
)
```

## Results: the routes

| Route (`pure/v1`) | before, warm | after, warm | faster | before, fastest | after, fastest |
|---|---|---|---|---|---|
| `compilation/compile`, the PMCD | 2,144 ms | 1,328 ms | 1.6 times | 1,719 ms | 1,189 ms |
| `compilation/compile`, the same model as text | 1,424 ms | 1,227 ms | 1.2 times | 1,184 ms | 1,140 ms |
| `compilation/lambdaReturnType`, the PMCD | 1,168 ms | 674 ms | 1.7 times | 1,023 ms | 595 ms |
| `grammar/jsonToGrammar/model`, the PMCD | 836 ms | 402 ms | 2.1 times | 694 ms | 350 ms |

## Results: the phases

| Phase | before, module | after, module | faster | after, JVM |
|---|---|---|---|---|
| `Json.parse` | 305 ms | 164 ms | 1.9 times | 33 ms |
| `ProtocolUpgrade.upgrade` | 168 ms | 25 ms | 6.7 times | 15 ms |
| `ModelReader.read`, the upgrade included | 364 ms | 113 ms | 3.2 times | 36 ms |
| parse and read | 700 ms | 259 ms | 2.7 times | 69 ms |
| `Compiler.compileModel` | 608 ms | 416 ms | 1.5 times | 102 ms |
| `Compiler.compileFailures` | 1,310 ms | 998 ms | 1.3 times | 231 ms |

`compileModel` is steps A to F, the elements; `compileFailures` is the whole check in legend-engine's edition, every
body type-checked, as the compile route runs it. On the JVM before the change, an earlier run the same day, through
the scratch target's own launcher, read parse 49 ms, upgrade 52, read 97, parse and read 160, `compileModel` 134 and
`compileFailures` 322.

## The fixes

Each is exact: it changes how a value is reached, never what it is, and every refusal keeps its words. The profile
figures are the inclusive milliseconds in four profiled compiles of the PMCD, before and after
([results/profile-before.txt](results/profile-before.txt), [results/profile-after.txt](results/profile-after.txt):
11,092 ms in all before, 7,117 after).

1. **The JSON parser** (`json/.../Json.java`). A string with no escape is one `substring` of the text (it was built a
   character at a time). A string of up to 64 characters is looked up in a table of the document's strings, so a key
   or a name repeated through the document is one `String`, its hash computed once (this PMCD's 436 thousand keys
   spell 108 names, its 241 thousand string values 17 thousand), and one `Str` node; `true` and `false` are one node
   each, as `null` was. Each object and array is built at its close at its exact size (an object's map was built at
   the default size, then copied whole by `Obj`'s constructor; an array's list was copied by `List.copyOf`). A whole
   number of up to 18 digits is summed as it is read. `Json.parse`: 680 to 305 ms.
2. **The protocol upgrade** (`core/.../protocol/ProtocolUpgrade.java`) returns its input where nothing in it changes,
   and rebuilds only the objects on the way to a change (it copied every object). `ProtocolUpgrade.upgrade`: 564 to
   124 ms.
3. **The reader's cursor** (`core/.../protocol/Wire.java`) keeps the keys an object's reader took in an array with a
   slot for each of the object's fields (it built a hash set for each object; an object of more than 16 fields still
   has a set), and writes a nested object's place (its parent's, a dot and its key) only for a refusal that names it
   (it was written for every object). `ModelReader.read`, the upgrade included: 1,333 to 520 ms.
4. **Qualified names** (`core/.../compiler/NameUniverse.java`). A qualified name in a package of the index is found
   in the index; it was probed against every imported package, which the mapping normalizer's call-tier checks did
   about a million times a compile (`meta::legend::lite::trustOne` alone 774 thousand times). `NameResolver`'s
   `callTierMatches`: 560 to 43 ms. Held by a new test that answers random spellings as the naive probe does.
5. **A lambda's arity** (`core/.../compiler/spec/Overloads.java`). Whether a lambda fits a parameter is asked of the
   parameter's function type when it has one; it was asked by catching the exception its absence raised, and an
   exception in the module captures a JavaScript stack trace. `Overloads.lambdaAritiesFit`: 156 to 8 ms (every
   exception's stack trace, 143 to 45).
6. **TeaVM's string builder** (`third_party/teavm_classlib/.../TAbstractStringBuilder.java`). `append(String)` copies
   the string's characters at once, `append(char)` stores its character, and `append(TObject)` and `append(boolean)`
   append their text so; each went through the general `insert`, a character at a time. The builder's inserts: 282 to
   about 14 ms. Held against the JDK's `StringBuilder` on the JVM (`//third_party/teavm_classlib:tests`).

Garbage collection fell from 2,515 ms (23% of the profiled time) to 1,236 ms (17%).

One more was tried and dropped: a relation type's duplicate-name check without a hash set for a few columns. It moved
the cost into the pairwise comparisons (150 to 136 ms in four compiles), not worth a change to the core.

## Compared: DSL-JSON's byte[] reader (not adopted)

The user asked (2026-12-15): "Can we also look at dsl-json as a json parser to compare timing? See if their byte[] way
is better in wasm". DSL-JSON 2.1.0 (`com.dslplatform:dsl-json`, BSD-3-Clause; the jar's SHA-1
`25ed60f897300980d5622ca0be63f220fa387fa2`, as Maven Central publishes it) reads a document's UTF-8 bytes. Its reader
compiles into the module; its `DslJson` front need not (its constructor registers converters for `java.sql`,
`java.net`, `java.time` and class loading), so the bench made the reader by its package-private constructor. One
scratch module, built by the same TeaVM compile from the parser above and these variants, timed each way on the 9.5 MB
model: in Node 22, five rounds of nine runs of each, the median of the rounds' medians (two earlier runs of three rounds
agreed within 7 ms, but for DSL-JSON's own tree with its value cache, 100 and 110 ms); on the JVM (JDK 25.0.4), the
same. Every tree built was equal to ours, node by node, and written back to the same text.

| The parse | Module (ms) | JVM (ms) |
|---|---|---|
| ours, reading the `String` | 128 | 35 |
| ours, over a `char[]` copy of the text (`String.getChars` included) | 133 | 38 |
| ours, over the `char[]` alone | 122 | 30 |
| ours, ported to read the `byte[]` | 117 | 31 |
| DSL-JSON's tokens building our tree (its key and value caches) | 119 | 40 |
| DSL-JSON's own tree (its maps, lists, `Long`s and `BigDecimal`s; its key cache) | 126 | 25 |
| the same, its value cache on too | 114 | 23 |
| DSL-JSON's tokenizer alone (`skip`: nothing built) | 26 | 8 |
| `String.getBytes(UTF_8)` | 39 | 5 |
| `String.getChars` into a new `char[]` | 11 | 7 |

At the boundary, from JavaScript: the 9.5 MB text handed in as a `String`, 14 ms; `TextEncoder`'s bytes copied in as a
`byte[]` (`Int8Array.copyToJavaArray`), 17 ms, the encoding 5 of them.

- **Reading bytes, or a `char[]`, instead of the `String` saves about 6 to 11 ms of a 128 ms parse; getting them costs
  as much or more:** 39 ms to encode in the module, 11 to copy the characters, 3 more at the boundary than a `String`.
  A byte[] door would net about 8 ms (117 and 17 against 128 and 14) of a route of over a second.
- **DSL-JSON's own algorithm adds nothing on the same bytes:** building our tree, it is within 5 ms of our parser
  ported to bytes, either way, in each run.
- **About three quarters of a parse is building the tree:** its nodes, maps, lists and strings, and the garbage
  collections they cost. DSL-JSON's tokenizer alone takes 26 to 32 ms. Any parser that hands the readers this tree pays
  the rest.

So it is not adopted: it would be a new dependency for a few milliseconds, and it answers differently. It reads a raw
control character in a string, which RFC 8259 forbids and ours refuses (`{"a":"x<U+0001>y"}`). Its reader leaves
trailing content to its caller. Each refusal is worded its own way and placed by byte offset (`Expecting '"' for string
start. Found } at position: 8, following: ...` where ours says `Expected '"' at line 1 col 8`). What would move this
phase is building no tree: the readers reading the JSON as they go, or the PMCD held (below). The bench and its
sources were scratch, as the scratch targets above, and are not kept.

## What remained after round 1

As round 1 left it, 2026-12-15 ([results/profile-after.txt](results/profile-after.txt)). Round 2 (below) took up the
class library's `String.equals` and the compile's small costs; what remains now is [after it](#what-remains).

- **The compile:** type-checking every body (`SpecCompiler.checkBody`, 2,399 ms of the 7,117 profiled) and compiling
  the elements (`Compiler.compileModel`, 1,914). Neither has one hot spot left: the profile is flat across the typer,
  the mapping normalizer and the hash maps they fill.
- **Garbage collection:** 17% of the profiled time, most of it the compiler's own allocation.
- **TeaVM's class library:** its `String.equals` compares a character at a time through `charAt` (about 6% of the
  profile, most of it a hash map's matching keys), and its `LinkedHashMap.getOrDefault` divides for each lookup (about
  3%, the readers' lookups by key). A corrected `TString` would be TeaVM's whole class, re-ported at each bump, for a
  few percent.

## Round 2 (2026-12-16): the compiler's lookups and walks

**Question** (the user, 2026-12-16): "Why not hold the compiled model content based by hash of the pmcd - is that a bad
idea? Have we exhausted all other profile optimizations before we move to caching", and then "Did we get any speed up".

**Answer.**
- **They had not been exhausted.** Profiled again at `main` `abf8ae59` (round 1 merged), the compile and
  `lambdaReturnType` had no single hot spot left, but a dozen small ones:
  - the compiler built a set, a stream or a cut string for each lookup and each walk, where most of them find their
    answer at once;
  - TeaVM's `String.equals` compared a character at a time through `charAt`.
- **The speed-up,** fixed and measured against `main` at the merge base (`5bddc1f0`), 20 pairs a route:

  | Route | Faster | Pairs where the PR was faster |
  |---|---|---|
  | Compile the PMCD | 1.12 times | 17 of 20 |
  | Compile the same model as text | 1.12 times | 20 of 20 |
  | `lambdaReturnType` | 1.09 times | 16 of 20 |
  | `jsonToGrammar` (which this round barely touches) | 1.05 times; 1.00 in a second run | 14 of 20 |

- **Every answer is the same,** byte for byte, on the fifteen questions.
- **After this round the profile is flat.** Past the garbage collector (15%), no function's own time is more than 7%
  of a `lambdaReturnType` or 5% of a compile. What remains (below) is the JSON tree, the mapping normalizer run on
  every request, and the collector: each needs a new mechanism, not a fix of this kind.
- **TeaVM's FULL optimization level** was measured on the module too, and not adopted: the module it builds fails every
  route that compiles a model.

### Method

- **The model:** as round 1's.
- **The builds:** `//wasm:engine_planner`, TeaVM 0.15.0, run in Node 22.23.5:
  - "before": `main` at this PR's merge base, `5bddc1f0`.
  - "after": this PR's code, `a92a00ef`.
  - Also measured: the round's first build, `570c4005`, against `main` `abf8ae59`, where the round was profiled.
    `570c4005` differs from "after" only in what the round's audit changed: `NativeFn`'s name matcher put back (below);
    two expressions reshaped; a missing column looked up once.
- **Paired timing** ([scripts/paired.mjs](scripts/paired.mjs)):
  - Both modules are loaded in one Node process.
  - Each route is asked of the two in turn, the order swapped each pair: two warm-ups each, then 20 pairs.
  - The figures are the median of each build and the median of the pairs' ratios.
  - A pair's two runs are seconds apart, so the machine's drift cancels in the ratio. That drift moves one build's runs
    by 20 to 40%: `main` compiled the PMCD in 1,539 ms here, 1,667 in the other paired run, and 1,328 in round 1's
    after-build. Compare ratios, not milliseconds across runs.
- **Round 1's runs:** [scripts/routes-bench.mjs](scripts/routes-bench.mjs), three rounds of five, alternating, repeated
  on `570c4005`.
- **The answers:** [scripts/answers.mjs](scripts/answers.mjs), the fifteen questions, "after" against "before" and
  against `abf8ae59`.
- **The profiles:**
  - Builds with TeaVM's names kept (`abf8ae59` and `570c4005`).
  - One route at a time under the inspector's CPU profiler ([scripts/profile.mjs](scripts/profile.mjs)): four PMCD
    compiles, and six `lambdaReturnType`s.
  - Compared by each function's inclusive time ([scripts/incl.mjs](scripts/incl.mjs)).
- **Allocation sites:**
  - The module's heap profiler gives every allocation to the module's entry, so allocation was sampled on the JVM, by
    JDK Flight Recorder over [scripts/BenchJvm.java](scripts/BenchJvm.java)'s reads and compiles.
  - Read by the first lite frame that is not a lambda ([scripts/jfr-allocations.mjs](scripts/jfr-allocations.mjs)).
  - Taken between the round's two batches of fixes, it chose the second batch
    ([results/round2-allocations.txt](results/round2-allocations.txt)).

### Results

| Route (`pure/v1`), 20 pairs | before | after | faster: the pairs' median ratio | after faster in |
|---|---|---|---|---|
| `compilation/compile`, the PMCD | 1,539 ms | 1,379 ms | 1.12 times | 17 of 20 |
| `compilation/compile`, the same model as text | 1,363 ms | 1,219 ms | 1.12 times | 20 of 20 |
| `compilation/lambdaReturnType`, the PMCD | 762 ms | 702 ms | 1.09 times | 16 of 20 |
| `grammar/jsonToGrammar/model`, the PMCD | 449 ms | 431 ms | 1.05 times | 14 of 20 |

The other paired run, `570c4005` against `abf8ae59` ([results/round2-routes.txt](results/round2-routes.txt)):

| Route | Faster | Pairs where it was faster |
|---|---|---|
| Compile the PMCD | 1.17 times | 18 of 20 |
| Compile the text | 1.15 times | 19 of 20 |
| `lambdaReturnType` | 1.08 times | 14 of 20 |
| `jsonToGrammar` | 1.00 times | 11 of 20 |

The answers are the same, all fifteen, against both `main`s ([results/round2-answers.txt](results/round2-answers.txt)).

**Since the complaint:** the module before round 1 (`main` `e8998ac9`, round 1's "before") against this PR's code
(`a92a00ef`), by the same paired script, 20 pairs a route. The PR's code was faster in all 20 pairs of every route.

| Route | before round 1 | after round 2 | faster |
|---|---|---|---|
| `compilation/compile`, the PMCD | 2,381 ms | 1,429 ms | 1.66 times |
| `compilation/compile`, the same model as text | 1,709 ms | 1,350 ms | 1.26 times |
| `compilation/lambdaReturnType`, the PMCD | 1,429 ms | 711 ms | 2.00 times |
| `grammar/jsonToGrammar/model`, the PMCD | 953 ms | 430 ms | 2.06 times |

```
=== before round 1 (A: main e8998ac9) vs after round 2 (B: a92a00ef, this PR's code), every route, 20 pairs
Wed Dec 16 03:08:49 UTC 2026
compile JSON (PMCD)      A median  2381  B median  1429  median of A/B per pair 1.659  (B faster in 20/20)
compile text             A median  1709  B median  1350  median of A/B per pair 1.259  (B faster in 20/20)
jsonToGrammar/model      A median   953  B median   430  median of A/B per pair 2.057  (B faster in 20/20)
lambdaReturnType JSON    A median  1429  B median   711  median of A/B per pair 2.000  (B faster in 20/20)
```

### The fixes

Each is exact: it changes how a value is reached, never what it is, and every refusal keeps its words.

The figures are inclusive milliseconds, before and after, in four profiled compiles of the PMCD; "in six
`lambdaReturnType`s" marks the other profile ([results/round2-profile-compile.txt](results/round2-profile-compile.txt),
[results/round2-profile-ltype.txt](results/round2-profile-ltype.txt)).

1. **`String.equals` in the module** (`third_party/teavm_classlib/.../TString.java`: TeaVM's class, `equals` alone
   changed).
   - It compares the two strings' characters in one loop over their arrays. It called `charAt` on each side, each
     checking its index, and `length()` on each pass.
   - It answers false at once for two strings whose hashes are both computed and differ.
   - In four compiles: `String.equals` 543 to 402 ms, and `String.length`, which `equals` called for each character,
     224 to 54.
   - In a probe ([scripts/Probe.java](scripts/Probe.java), [scripts/probe.mjs](scripts/probe.mjs),
     [results/round2-string-equals.txt](results/round2-string-equals.txt)), an equals of two distinct equal strings
     takes 35 ns where it took 65 at 40 characters, and 13 ns where it took 18 at 12 characters. A `LinkedHashMap`
     lookup by a distinct equal key takes 16 ns where it took 28.
   - Held to the JDK's `equals` by `//wasm:conformance_test`'s new `string.equals` family.
2. **The upgrade's walk** (`ProtocolUpgrade.within`) goes down only into objects and arrays: a string, number, boolean
   or null is its own upgrade, and most of a model's values are strings.
   - The profiles show no gain: `ProtocolUpgrade.upgrade` 146 to 208 ms; 301 to 344 in six `lambdaReturnType`s.
   - Measured alone, it is a little faster ([upgrade-probe.md](upgrade-probe.md)). A module that only parses the PMCD
     and upgrades it was built with `main`'s class and with this one, everything else the same. Ten upgrades took 217
     ms where they took 227 (each timing in its own process, the median of 20 a build), faster in 14 of 20 pairs, by
     less than the timings varied (168 to 380 ms).
   - So the probe does not reproduce the profiles' rise; their two builds differ by all ten fixes, the probe's by this
     one.
3. **A legacy TDS function's bare name** (`TdsLegacy`) is cut once, when its constant is made; it was cut again for
   every call the typer checked against it. `TdsDesugars.tdsSchemaDesugars`: 264 to 68 ms.
4. **A relation type's duplicate-name check** (`Type.RelationType`).
   - Up to 16 columns, it compares the names pairwise; past that, it uses one set sized for them. It built two sets of
     the default size for every relation type the typer made.
   - The refusal names the same first repeated column.
   - `RelationType`'s constructor: 234 to 208 ms.
   - Round 1 dropped a first form of this (150 to 136 ms); this form is kept.
5. **A relation's column by name** (`Typer.relationColumn`): two loops where there were two streams, first the exact
   name, then the name with its quotes stripped. 152 to 61 ms.
6. **The knowledge layer's walks** (`KnowledgeLayer`).
   - A column's kind is answered from the table's column before the walk through views builds its set and its key.
     `columnKind`: 88 to 9 ms; 140 to 15 in six `lambdaReturnType`s. A column the table does not have is looked up
     once, the walk starting from its first step's view: the audit's change (`a92a00ef`), made after the profiles,
     whose build (`570c4005`) looked such a column up twice.
   - A property's walk up the superclasses builds its set of the classes visited only when it first climbs: most
     properties are found on the class asked.
   - A table's column is found by a loop.
7. **The model builder's lookups** (`ModelBuilder`).
   - A view's lookup answers at once for a name no database has a view of: one set holds every view's spelling.
   - The walks through a database's includes build their set only on entering an include.
   - `indexedView`: 150 to 6 ms; 198 to 9 in six `lambdaReturnType`s.
8. **A relational expression's walk** (`RelationalOperation.descendants`) fills one list, where it concatenated a
   stream at every node.
   - `tables`: 26 to 11 ms; 46 to 19 in six `lambdaReturnType`s.
   - `navigatesJoin`: 22 to 13 ms; 44 to 12 in six `lambdaReturnType`s.
   - `descendants` itself, which now fills the list and has no other caller: 2 to 14 ms; 5 to 17 in six
     `lambdaReturnType`s, counted in the two above.
9. **A list of names resolved** (`NameResolver.resolveList`) is copied only when a name in it changes, which few do.
   380 to 362 ms; 527 to 580 in six `lambdaReturnType`s (below).
10. **A slot's alias** (`JoinChainEmission.mintNavSlotAlias`) asks the table for a column with a loop where it used a
    stream. 28 to 17 ms.

Together:
- The mapping normalizer: 1,219 to 944 ms in four compiles, and 1,896 to 1,546 in six `lambdaReturnType`s.
- Type-checking every body (`SpecCompiler.checkBody`): 4,057 to 3,273 ms.
- The four compiles' profiles in all: 9,354 to 8,230 ms.

`checkBody`'s figures are not in the committed profile's list; from the same two profiles by
[scripts/incl.mjs](scripts/incl.mjs) (`node incl.mjs <before> <after> checkBody`):

```
total 9354 -> 8230 ms
  4057 ->   3273 ms  checkBody
```

The six `lambdaReturnType`s were profiled while the machine was busier, and their total rose (6,147 to 6,400 ms):
- most of the functions this round changed fell, and four rose:
  - the upgrade's walk (fix 2: 301 to 344 ms);
  - `NameResolver.resolveList` (fix 9: 527 to 580);
  - `KnowledgeLayer.propertyDef` (fix 6: 38 to 45);
  - `RelationalOperation.descendants` (fix 8: 5 to 17), which now fills the list its callers' streams built, while
    they fell;
- `ModelReader.read`, which it did not change, rose too (1,030 to 1,223 ms).

Tried and not kept: **`NativeFn.Member.matches` reading a native's bare name in place,** where it cut the name out.
- It showed in no profile.
- It added a second name cut, which `IdentityGuardrailTest` counts.
- It left `bareName` with no product caller, which `CoreContractLedgerTest` counts.

### TeaVM's FULL optimization level (measured, not adopted)

`tools/teavm/TeaVmCompile.java` builds at `ADVANCED`. The module was built at `FULL` from the same jars (`570c4005`),
outside Bazel ([results/round2-full.txt](results/round2-full.txt)).

| | `ADVANCED` (the build's) | `FULL` |
|---|---|---|
| `classes.wasm` | 9,658,620 bytes | 34,862,691 bytes (3.6 times) |
| Brotli, quality 11 | 2,531,556 bytes | 5,008,373 bytes (2.0 times) |
| gzip, level 9 | 3,611,025 bytes | 8,484,466 bytes (2.3 times) |
| the compile | about 85 s, in Bazel's 2 GB heap | out of memory in Bazel's 2 GB heap (in TeaVM's inlining); outside Bazel, 5 min 7 s, the heap reaching 7.7 GB |
| the answers | as above | every route that compiles a model fails, even on a one-class model: `RuntimeError: dereferencing a null pointer`. Only `jsonToGrammar` answers |
| `jsonToGrammar`, 20 pairs | 519 ms | 532 ms (the pairs' median ratio 1.01: no faster) |

So the level stays `ADVANCED`. `FULL` costs twice the download, about four times the compile's time and more memory
than Bazel's heap allows; it buys nothing measurable on the one route it answers; and its output is wrong with TeaVM
0.15.0.

### The hold's numbers

What holding a model would cost and save was measured in the tab's module, which holds models given as text
([scripts/hold.mjs](scripts/hold.mjs), [results/round2-hold.txt](results/round2-hold.txt); the proposal is below).

| | |
|---|---|
| The compiled model, held | 45.3 MB of the module's heap, all of it freed when released |
| The first hold, its compile | 711 ms |
| A query typed against it (`{\|1}`) | 3.6 ms the first time, then 0.1 ms or less |
| A second hold of the 3.2 MB text: lite's SHA-256 of it, then the lookup | 83 to 102 ms |
| The 9.5 MB PMCD hashed by lite's SHA-256 in the module | 311 to 427 ms |
| The same PMCD hashed by Node's crypto (OpenSSL, as a browser's WebCrypto) | 10 to 15 ms |

## What remains

After round 2: shares of the six profiled `lambdaReturnType`s' 6,400 ms, as self time, but where marked inclusive
([results/round2-profile-ltype.txt](results/round2-profile-ltype.txt)).

- **Reading the JSON as a tree, about a fifth of a request (22%).**
  - The parse: `parseString` 6.5%, `parseValue` 5.4%.
  - The readers' lookups by key in the tree's maps: `LinkedHashMap.getOrDefault`, 4.8%.
  - The upgrade's walk over every object: 5.3%.

  Two ways past it, each a new mechanism:
  - readers that read the JSON as they go and build no tree;
  - the upgrade moved into the readers, where the objects it converts are read. This was put to the user on
    2026-12-16 and is not done.
- **The mapping normalizer, run whole on every request:** 24% inclusive (1,546 ms); 11% of the four compiles' (944 of
  8,230). A lambda typed against the model reaches few of its mappings, so normalizing a mapping only when one is
  reached could save most of it. That is a new mechanism.
- **The compile route's own work:** type-checking every body, 40% of the four compiles inclusive (3,273 of 8,230 ms).
  The route asks for every body's failures, so the typing itself is the work.
- **Garbage collection:** 15% of the profiled time. It was 23% before round 1 and 17% after it.
- **TeaVM's class library:**
  - `String.equals` is now one loop. Its remaining 4 to 5% is how many strings the maps compare.
  - `HashMap` takes a remainder (`%`) for each probe.

## A proposal: hold a PMCD compiled, as a text is held

Studio sends the whole PMCD with each `pure/v1` request, and the engine module reads and compiles it for each one
(`ModelInput.Data.with`: "records hold no text to name a held model by: compiled for this use").

A host that holds models, such as the tab's product module (`//wasm:planner`) or Python's library, compiles a model
given as text once (`HeldModels.withText`, keyed by the SHA-256 of the text). The engine module holds none: it exports
no hold, so even its text models are compiled for each request.

Holding the PMCD keyed by a hash of its JSON would answer a second request on an unchanged model without reading or
compiling it again. Round 2 measured what that costs and saves ([the hold's numbers](#the-holds-numbers)):

- **Saved:** a `lambdaReturnType` on an unchanged model would cost the lambda's typing (3.6 ms against a held model of
  this size) and the key, not 702 ms.
- **Memory:** 45 MB of the module's heap for this 1,570-element model, kept until it is replaced or released.
- **The key:** lite's SHA-256 in the module takes 311 to 427 ms on the 9.5 MB PMCD, half of what a hold would save. A
  browser's WebCrypto takes about 10 to 15 ms (Node's crypto, OpenSSL, measured), but its digest is asynchronous and
  the module's routes are called synchronously. So the key would be computed in JavaScript before the call and handed
  in, or the module's own hash made several times faster.
- **What it changes:**
  - The engine module would keep a model between requests.
  - Who holds it, how many it keeps (one, the last, fits Studio's many requests on one model) and when it goes are the
    design's.

It is a new mechanism, so it needs a design signed off by the user before it is built.

## The files

- [results/routes.txt](results/routes.txt): the route timings, three rounds alternating.
- [results/phases-wasm.txt](results/phases-wasm.txt), [results/phases-jvm.txt](results/phases-jvm.txt): the phases.
- [results/answers.txt](results/answers.txt): the fifteen answers, before and after, compared.
- [results/parser-differential.txt](results/parser-differential.txt): the parsers compared.
- [results/profile-before.txt](results/profile-before.txt), [results/profile-after.txt](results/profile-after.txt): the
  profiles' self and inclusive time by function (`prof.mjs`, the top 60 of each).
- Round 2:
  - [results/round2-routes.txt](results/round2-routes.txt): the paired and alternating route timings.
  - [results/round2-answers.txt](results/round2-answers.txt): the fifteen answers.
  - [results/round2-profile-compile.txt](results/round2-profile-compile.txt) and
    [results/round2-profile-ltype.txt](results/round2-profile-ltype.txt): the profiles compared.
  - [results/round2-allocations.txt](results/round2-allocations.txt): the allocation sites.
  - [results/round2-string-equals.txt](results/round2-string-equals.txt): the `String.equals` probe.
  - [results/round2-full.txt](results/round2-full.txt): TeaVM's FULL level.
  - [results/round2-hold.txt](results/round2-hold.txt): the hold's numbers.
  - [upgrade-probe.md](upgrade-probe.md): the upgrade's walk measured alone, its probe's sources and runs inline.
- [scripts/](scripts/): the model, the timings, the answers and the profile readers, each with its command line.
  - Round 2's: `paired.mjs`, `profile.mjs`, `incl.mjs`, `jfr-allocations.mjs`, `Probe.java` with `probe.mjs`, and
    `hold.mjs`.
