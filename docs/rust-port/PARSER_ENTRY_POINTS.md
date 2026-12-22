# The parser layer's entry points, and who still reaches main's parser Java under the swap

Stage G, step G5 (the parser gate), bar item 5: *every public entry point of main's parser layer has a Rust twin or
is listed out of scope, and a guard test in a lane proves no Java class of the layer is reached on the swapped path.*
This file says what the two tables hold, how they were measured, what guards them, and what is still open.
Numbers are measured (2026-12-21, at 311217c1be plus this work) unless marked inferred.

## The layer

Main's parser layer is the classes of `com.legend.parser.**` and `com.legend.lexer.**` in //core's jars
`core/libparser.jar` and `core/liblexer.jar`: 92 classes, 48 of them public, with 478 public constructors, methods
and fields (read from the jars' class files by `com.legend.corerust.reach.LayerMembers`; compiler-made members left
out). The overlay (`--//core_rust:swap=//core_rust:parser`) puts a class of main's name ahead of main's on the class
path for 8 of them: `PmcdParser` with its four records, `SpecParser`, `SectionGrammarRegistry` and its `BuiltIn`.

## Table A: `core_rust/swap/parser/PARSER_ENTRY_POINTS.tsv` -- every public class and member, one row each

| disposition | members | what it means |
|---|---|---|
| `twin` | 48 | the overlay has the member under main's name and descriptor; the row names the Rust door that answers it (`RustParsers.<method>` -> lite-ffi's door -> `lite_front::doors` / `probes`) |
| `shared` | 181 | a member of one of the hand-off's own types (below): main's class, loaded from main's jar by design |
| `out-of-scope`, `no-outside-caller` | 218 | no class outside main's layer links it (public for the layer's own packages) |
| `out-of-scope`, `test-direct` | 15 | linked from outside the layer by main's tests only: they test main's Java itself (ruling 65's kind). One is `TokenStream.lexRange`, a shared type's member whose body calls main's `Lexer.tokenizeRange` (javap over the 8 shared classes: the only such link) |
| `out-of-scope`, `generator` | 6 | linked by spec's `PreludeGenerator`, a build action, and tests |
| `OPEN` | 10 | **main's product code reaches it under the swap and it has no Rust twin** (below) |

The 48 public classes: 7 `twin`, 7 `shared`, 30 `out-of-scope`, 4 `OPEN`.
"Links" is a constant-pool census of main's first-party jars, product and test (`core_rust/swap/layer_census.py`;
575 jars, 6,263 classes at 561f81f9ec, main's Java unchanged since); "enters" is the reach run below. Method entry
does not see a static field read (an enum's constant, `TokenStreamCursor.IDENTIFIER_TOKENS`): fields are placed by
the census alone.

## Table B: `core_rust/swap/parser/PARSER_REACH.tsv` -- every class of the layer, and who reaches it under the swap

Measured by a Java agent (`//core_rust:reach_agent_deploy.jar`, `com.legend.corerust.reach`): it records every class
of the layer a JVM defines from main's jars with the stack that loaded it, and every entry into a method another
class can call, with its **origin** -- the nearest caller that is neither the layer nor the JDK. Run over main's full
suite under the parser's swap (770 targets; the 3 listed cases fail and no other): 263 test JVMs and 134 `java_run`
actions; 195 + 49 swapped JVMs loaded a class of the layer, 0 classes the agent failed to instrument. Seven test
JVMs are **not swapped by construction** and are kept apart (child processes -- jetty `Main` x2, `SdlcServer` x3,
`perf.LiteParseMain` -- and `PlanOnJavaBase`, the one java_test that is no junit_test): main's Java answers there.

| reach | classes | who |
|---|---|---|
| `shadow` | 8 | the overlay's class answers; main's class of the name was loaded in no swapped JVM |
| `shared` (kind iv) | 8 | the hand-off's own types: `GrammarLevel`, `ParseException`, `TokenStream` with `SectionHeader` and `SkippedSection`, `TokenType`, `Token`, `OverlayElementSink` -- named by the overlay's own classes (5 of them measured as entered from an overlay class; the records and `Token` travel inside `TokenStream`) |
| `PRODUCT` (kind ii) | 26 | **reached from main's product code**: every one from `com.legend.ide` and no other package (below) |
| `generator` (kind iii) | 1 (+ the 10 it shares with `PRODUCT` and `shared`) | spec's `PreludeGenerator` (one `java_run` action): `Lexer.tokenize`, `TokenStream`, `TokenType`, `ElementParser.at` / `parseClassDefinition` / `parseEnumDefinition` / `parseFunctionProtocol` / `parseProfileDefinition` / `pos`, `TokenStreamCursor` -- measured, no longer inferred. Every other generator reaches `GrammarLevel` and `ParseException` only |
| `test-direct` (kind i) | 16 | entered only from a class of a testonly target (main's tests of main's Java) |
| `loaded-only` | 33 | defined in a JVM (a test's class scan -- ArchitectureTest, NoEagerTypeReferencesTest, ArchUnit's reflection -- or a link) and never entered |

### The open part: `com.legend.ide`

Under the swap the product's text doors reach nothing of main's parser Java but `GrammarLevel` and
`ParseException`: the guard puts 19,629 asks of the front oracle's questions through `door.Parse`,
`door.ModelFromText` and `Compiler`, compiles and plans, and holds exactly 2 classes of the layer afterwards.
`com.legend.ide` is the exception: `DocumentParse.tokens` calls `Lexer.tokenize`; `DocumentParse.element` /
`importOf` call `ElementParser.parseSingle` / `parseSingleImport`, and behind `parseSingle` main's
`DatabaseProtocolParser`, `MappingProtocolParser`, `TokenStreamCursor` and the Connection, Runtime and Service
section grammars; `ModelIndexer` calls `ElementParser.looksLikeTaggedValueBlock`, `ElementKind.fromHeaderToken` and
`TokenStreamCursor.throwAt` and reads `TokenStreamCursor.IDENTIFIER_TOKENS`. Those are the 10 `OPEN` rows of table A
and the 26 `PRODUCT` rows of table B. In the suite the package is driven by its own tests and by
`PhaseEntriesRefusedInsideARunTest` (2 JVMs); the census finds no class of main's product code outside the package
that links it. The Rust port's phase 2 deleted the package with the Java lexer (the owner's ruling 3,
docs/rust-port/PHASE2.md section 5: "read tokens and have no main caller"), so `lite-front` has no door for
`ElementParser.parseSingle`; since stage O main's Java, the package included, is main's again.

**Item 5 is therefore not met**, and what closes it is a decision this step does not take: ruling 3's two options
again (the package out of the swapped product, or ported onto Rust's tokens), or shadows of `Lexer` and
`ElementParser`. For the shadows, measured: `Lexer`'s link surface is `tokenize`, `lexableSections` and the
package-private `tokenizeRange`; `ElementParser`'s members linked outside the shadowed classes are `at`, `pos`,
`parseSingle`, `parseSingleImport`, `looksLikeTaggedValueBlock`, `topLevelIndexes`, five `parse*Definition`s and
the package-private `linesOf` and `pathColonOf`; Rust has each but `parseSingle` / `parseSingleImport` (the nearest
is `model_parser::parse_one_at`, private, which takes a site and kind the section walk already found, not a bare
token position). Inferred, not measured: `TokenStreamCursor` (an interface whose default methods main's unshadowed
parsers inherit) and `ElementKind` (an enum) cannot answer from Rust without a copy of main's Java, so `ModelIndexer`
would stay listed either way; and such shadows would also swap `PreludeGenerator`, whose output must stay byte for
byte.

## The guards

- `//core_rust:parser_entry_points_test` (lane `core`): table A names every public class and member of the layer in
  //core's jars and no other; every `twin` is a member the overlay's jars have; table B names every class. A merge of
  main that adds or changes a public member is red until the table places it.
- `//core_rust:parser_reach_guard_test` (lane `core`), under the agent: (1) the doors, the compile and the plan reach
  no class of the layer outside the 8 `shared`; (2) `com.legend.ide` reaches exactly the `PRODUCT` rows -- a class
  more is a new product path into main's Java, a class fewer is a row to delete; (3) one deliberate call from the
  test into main's `GqlParser` must be in the record (the guard cannot pass by seeing nothing). With the flag unset
  it says "the parser is NOT swapped in this build" and passes after a small sample (main's Java answers, under the
  agent). **The guard is green while item 5 is open**: for the ide package it is a ratchet on the 26 listed rows, not
  "no class reached". Its doors phase does not run an overlay section grammar: the `OverlayElementSink` hand-off is
  measured by the suite run alone (`SectionGrammarRegistryTest`). Negative check (uncommitted, restored): `SpecParser` taken out of the overlay's doors -> red, naming
  `SpecParser.lambdaJson` entered from `com.legend.door.Parse`.

## Re-measuring (at each merge of main)

1. `bazel build //core:parser //core:lexer //core_rust:parser_doors //core_rust:reach_agent_deploy.jar`, then
   `java -cp bazel-bin/core_rust/reach_agent_deploy.jar com.legend.corerust.reach.LayerMembers <jars>` for main's two
   jars and for the overlay's (`libparser_doors.jar`, `librust_parser.jar`).
2. `core_rust/swap/layer_census.py` over main's first-party jars (by cquery, each java_test's own jar included).
3. The reach run: `bazel test //... --keep_going --//core_rust:swap=//core_rust:parser
   --jvmopt=-javaagent:<agent jar>=<dir>`; for the `java_run` actions add the same `-javaagent` flag to
   `tools/java_run/defs.bzl`'s pinned flags for the run and take it out again (never committed). The guard's own
   report is in its `test.outputs`. `core_rust/swap/reach_report.py` sums the directories.
4. `core_rust/swap/entry_points.py` writes both tables; it exits 1 on a shadow that lacks a member main's tests or
   generator link, on a class entered from the overlay that is not in its `SHARED` list, and on an overlay member
   with no door named.
