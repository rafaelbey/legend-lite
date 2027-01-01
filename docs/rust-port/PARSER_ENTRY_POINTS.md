# The parser layer's entry points, and who still reaches main's parser Java under the swap

Stage G, step G5 (the parser gate), bar item 5: *every public entry point of main's parser layer has a Rust twin or
is listed out of scope, and a guard test in a lane proves no Java class of the layer is reached on the swapped path.*
This file says what the three tables hold, how they were measured, what guards them, and what is listed out of scope.
Numbers are measured (2026-12-21, at 311217c1be plus this work; the ide list and its guards 2026-12-22, at
531d61613f plus this work) unless marked inferred.

**Item 5: met with list** (ruling 64, the coordinator, 2026-12-22: `com.legend.ide` is the server stage's, out of the
parser layer). No row of table A is `OPEN`; what the package reaches of main's parser Java is the list
`core_rust/swap/parser/PARSER_IDE_REACH.tsv`, exact and guarded both ways (below).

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
| `out-of-scope`, `ide, server stage` | 10 | main's `com.legend.ide` reaches it under the swap, and no other product code does; no Rust twin. **Listed**, not open: the package is the server stage's (ruling 64; below). 7 methods, 3 fields |
| `OPEN` | 0 | main's product code outside `com.legend.ide` reaches it under the swap and it has no Rust twin: none, and the generator exits 1 and the table's test is red on one |

The 48 public classes: 7 `twin`, 7 `shared`, 34 `out-of-scope` (4 of them `ide, server stage`: `Lexer`,
`ElementKind`, `ElementParser`, `TokenStreamCursor`), 0 `OPEN`.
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
| `ide-server-stage` (kind ii) | 26 | reached from main's product code, every one from `com.legend.ide` and no other package: **out of scope: ide, server stage** (ruling 64; below). A class reached from product code of another package would be `PRODUCT`, and the generator exits 1 on it: none |
| `generator` (kind iii) | 1 (+ the 10 it shares with `ide-server-stage` and `shared`) | spec's `PreludeGenerator` (one `java_run` action): `Lexer.tokenize`, `TokenStream`, `TokenType`, `ElementParser.at` / `parseClassDefinition` / `parseEnumDefinition` / `parseFunctionProtocol` / `parseProfileDefinition` / `pos`, `TokenStreamCursor` -- measured, no longer inferred. Every other generator reaches `GrammarLevel` and `ParseException` only |
| `test-direct` (kind i) | 16 | entered only from a class of a testonly target (main's tests of main's Java) |
| `loaded-only` | 33 | defined in a JVM (a test's class scan -- ArchitectureTest, NoEagerTypeReferencesTest, ArchUnit's reflection -- or a link) and never entered |

### Out of scope, listed: `com.legend.ide` (the server stage's)

Under the swap the product's text doors reach nothing of main's parser Java but `GrammarLevel` and
`ParseException`: the guard puts 19,629 asks of the front oracle's questions through `door.Parse`,
`door.ModelFromText` and `Compiler`, compiles and plans, and holds exactly 2 classes of the layer afterwards.
`com.legend.ide` is the exception: `DocumentParse.tokens` calls `Lexer.tokenize`; `DocumentParse.element` /
`importOf` call `ElementParser.parseSingle` / `parseSingleImport`, and behind `parseSingle` main's
`DatabaseProtocolParser`, `MappingProtocolParser`, `TokenStreamCursor` and the Connection, Runtime and Service
section grammars; `ModelIndexer` calls `ElementParser.looksLikeTaggedValueBlock`, `ElementKind.fromHeaderToken` and
`TokenStreamCursor.throwAt` and reads `TokenStreamCursor.IDENTIFIER_TOKENS`. Those are the 10 `ide, server stage`
members of table A and the 26 `ide-server-stage` rows of table B. In the suite the package is driven by its own tests and by
`PhaseEntriesRefusedInsideARunTest` (2 JVMs); the census finds no class of main's product code outside the package
that links it. The Rust port's phase 2 deleted the package with the Java lexer (the owner's ruling 3,
docs/rust-port/PHASE2.md section 5: "read tokens and have no main caller"), so `lite-front` has no door for
`ElementParser.parseSingle`; since stage O main's Java, the package included, is main's again.

**The ruling** (ruling 64, the coordinator, 2026-12-22; stage G, step G5 round 4): `com.legend.ide` is the SERVER
stage's, out of the parser layer. Its reach is listed "out of scope: ide, server stage", the guards allow exactly the
listed callers, classes and members and nothing else, and item 5 is **met with list**. (Before the ruling the 10
members were `OPEN` and the item not met; the alternatives then named -- the package out of the swapped product, a
port onto Rust's tokens, shadows of `Lexer` and `ElementParser` -- are the server stage's to take up. Measured for
that stage: Rust has each member `ElementParser`'s outside callers link but `parseSingle` / `parseSingleImport`, the
nearest being `model_parser::parse_one_at`, private. Inferred: `TokenStreamCursor` and `ElementKind` cannot answer
from Rust without a copy of main's Java.)

## Table C: `core_rust/swap/parser/PARSER_IDE_REACH.tsv` -- the list "out of scope: ide, server stage"

One row per (class of `com.legend.ide`, class of the layer, member), 31 rows, of two kinds:

| how | rows | what | held exact by |
|---|---|---|---|
| `link` | 19 | a constant-pool reference of a class of the package to a class of the layer that is neither a shadow nor shared -- a method, a field, or the class itself (member `-`). From the census; 4 classes of the package: `DocumentParse` 5, `ModelIndex$Entry` 1, `ModelIndexer` 8, `ModelIndexer$1` (the compiler's switch map) 5. This is where the 3 fields are (`ElementKind.DATABASE` / `MAPPING`, `TokenStreamCursor.IDENTIFIER_TOKENS`), which method entry does not see; `ElementKind.ordinal` is `java.lang.Enum`'s, named through the layer's class | `parser_entry_points_test`, from //core's class files |
| `enter` | 12 | a method of the layer entered directly from a class of the package under the swap (the reach run): 7 on `ide-server-stage` classes (`Lexer.tokenize`, `ElementParser.parseSingle` / `parseSingleImport` from `DocumentParse`; `ElementKind.fromHeaderToken`, `ElementParser.looksLikeTaggedValueBlock`, `TokenStreamCursor.throwAt` from `ModelIndexer`; `ElementKind.values` from `ModelIndexer$1`) and 5 on shared types (`TokenStream.count` / `text` / `type` from `ModelIndexer`, `TokenStream.slice` from `ModelOrchestrator`, `TokenType.values` from `ModelIndexer$1`) | `parser_reach_guard_test`, under the agent |

The callers: `DocumentParse`, `ModelIndexer` (with its `$1`) and `ModelIndex$Entry` reach `ide-server-stage` classes;
`ModelOrchestrator` enters a shared type only (`TokenStream.slice`) and reaches the rest through `DocumentParse` and
`ModelIndexer`. Nested classes are listed under their own names, not folded into the outer class. The suite's run
and the guard's own JVM measured the same 12 `enter` rows.

## The guards

- `//core_rust:parser_entry_points_test` (lane `core`): table A names every public class and member of the layer in
  //core's jars and no other; every `twin` is a member the overlay's jars have; table B names every class. A merge of
  main that adds or changes a public member is red until the table places it. No disposition `OPEN` exists for it:
  such a row is red. **The ide list, statically** (`onlyComLegendIdeLinksMainsParserJavaAndExactlyTheListedMembers`):
  it reads the constant pool of every class of //core's 34 jars outside the layer (the test prints the count); a class outside
  `com.legend.ide` that names a class of the layer which is neither a shadow nor shared is red (a non-ide product
  path past the Rust parser), and what `com.legend.ide`'s classes name must be table C's `link` rows exactly -- a
  new member, a new class of the package, or a row nothing links any more is red. Table A's `ide, server stage` rows
  must be exactly the members the list names. Its reach is //core's jars: product code of other Bazel packages is
  covered by the census at each re-measurement and by the guard's doors at run time, not by this test.
- `//core_rust:parser_reach_guard_test` (lane `core`), under the agent: (1) the doors, the compile and the plan reach
  no class of the layer outside the 8 `shared`; (2) `com.legend.ide`, out of scope and listed, reaches exactly the list: (a) the classes beyond the
  shared ones are exactly table B's 26 `ide-server-stage` rows -- a class more is a new path into main's Java, a
  class fewer a row to delete; (b) every load of and entry into such a class, direct or through the layer, has as
  its origin one of the list's classes of the package -- any other caller, a new class of the package or a product
  class of another package, is red; (c) the methods entered directly from a class of the package are exactly table
  C's 12 `enter` rows, caller by caller, both ways; (3) one deliberate call from the
  test into main's `GqlParser` must be in the record (the guard cannot pass by seeing nothing). With the flag unset
  it says "the parser is NOT swapped in this build" and passes after a small sample (main's Java answers, under the
  agent). For the ide package the guard is not "no class reached" but "exactly the list" (ruling 64). With the flag unset
  it holds nothing of this (the static half, in `parser_entry_points_test`, holds in both). Its doors phase does not run an overlay section grammar: the `OverlayElementSink` hand-off is
  measured by the suite run alone (`SectionGrammarRegistryTest`). Negative check (uncommitted, restored): `SpecParser` taken out of the overlay's doors -> red, naming
  `SpecParser.lambdaJson` entered from `com.legend.door.Parse`.

  Negative checks of the ide list (2026-12-22, under the swap; uncommitted edits of main's Java, each restored; BOTH
  tests red each time): (a) a non-ide product fallback -- `com.legend.door.Parse.lambdaJson` made to call main's
  `GqlParser.parseDocument`: the table's test names `com.legend.door.Parse link com.legend.parser.GqlParser` (a class
  outside `com.legend.ide`), the guard names `GqlParser` entered from `com.legend.door.Parse` after the doors;
  (b) an ide caller reaching a member outside the list -- `ModelIndexer` made to call
  `ElementParser.topLevelIndexes` (a class already listed, a member that is not): the table's test names the unlisted
  `link` row, the guard `com.legend.ide.ModelIndexer -> ElementParser#topLevelIndexes` as an unlisted `enter`;
  (c) a new ide caller of a listed member -- `ModelOrchestrator` made to call
  `ElementParser.looksLikeTaggedValueBlock`: the table's test names the unlisted `link` row, the guard the caller
  ("reached by a caller PARSER_IDE_REACH.tsv does not list").

## Stage R: main at `e1ec68ff6f` (2027-01-01) -- the tables above are the PIN's until the reach run

The three tables and every count above were measured at main `5947f98e7b`. Main's layer moved (stage R's resync);
the tables are generated from a parser-swapped reach run over `//...` (step 3 below), which is stage R's step R5, so
they are NOT regenerated yet and `//core_rust:parser_entry_points_test` is red on exactly the rows below (unset, at
`8298b17ef2`: its three cases `theTableNamesEveryPublicMemberOfMainsLayerAndNoOther`, `everyTwinIsAMemberOfTheOverlay`,
`theReachTableNamesEveryClassOfMainsLayer`; `//core_rust:parser_reach_guard_test` under the swap on `Lexer$Keyword`).
What the regenerated tables must say of each, and how far that is measured today:

| main's new member (`LayerMembers`, the test's own list) | disposition expected | measured today |
|---|---|---|
| `SpecParser.parseTestValue(TokenStream, GrammarLevel)` | `twin`: `RustParsers.tokenEntry` -> lite-ffi `tokenTestValue` -> `lite_front::probes::token_entry` (the fifth token entry) | the overlay's member and its answers: `//core_rust:parser_resync_shadow_test` (unset and swapped); the probe's row (`src/probe/.../SpecParser.java`) compares it with main's Java call by call |
| `PmcdParser.parseElements(String, GrammarLevel, Set)` | `twin`: `RustParsers.model` -> lite-ffi `model` -> `lite_front::doors::pmcd`, the records emitted by main's `ProtocolEmitter.emitElements` (not shadowed); product caller `door.Parse` | the overlay's member: `ParserResyncShadowTest.parseElementsEmitsTheChosenKinds` |
| `PmcdParser.Parsed(model, unclaimed, lineStart)` and `Parsed.lineStart()` (the two-argument constructor is gone: the table's old `twin` row names a member the overlay no longer has) | `twin`: the overlay's record has main's three components, `lineStart` derived on the Java side; product caller `door.ModelFromText` | `ParserResyncShadowTest.theDerivedLineStartIsMainsTokenStreamLineStart`, `aParsedModelAnswersLineStartAsMainsLexDoes` |
| `TokenStream.lexRange(int, int, int)`, `TokenStream.lineStart(int)`, `TokenStream.name(int, int)` | `shared`: members of a hand-off type (main's class, main's jar). `lexRange`'s body enters main's lexer, as the two-argument one's does (`test-direct` today): who links it is the census's to say | read in main's source: the only callers are in the layer (`MappingProtocolParser.parseAggLambda`; `TokenStreamCursor`) and `door.ModelFromText` through `Parsed.lineStart()`. Not measured |
| `TokenStreamCursor.parseJoinSequence(String)` | `out-of-scope`, `no-outside-caller` (a default method of the layer's cursor; Rust's `Cursor::parse_join_sequence` is its twin inside the library) | read: no caller outside `com.legend.parser`. Not measured |
| `section.LakehouseSectionGrammar`, `section.DataProductSectionGrammar` (classes, `INSTANCE`, `name`, `parseOne`, `qualifiedNameOf`, `DEFAULT_GROUP`, `DEFAULT_GROUP_DESCRIPTION`) | REFUSED AREA (ruling 71): no twin; `###Lakehouse` / `###DataProduct` are refused under the swap with the placed wording (`lite_front::swap_refusal`: `lakehouse-section`, `dataproduct-section`). A disposition of its own in the regenerated table | read: linked by main's `SectionGrammarRegistry` alone (shadowed); the two `String` constants are compile-time constants. The refusals: `ParserResyncShadowTest.theFourRefusalsArriveAsPlacedParseExceptions` |

Classes of the layer the reach table does not name yet: `Lexer$Keyword`, `Names` (main's lexer's own, both internal),
`LakehouseSectionGrammar`, `LakehouseSectionGrammar$1`, `DataProductSectionGrammar`, `DataProductSectionGrammar$1`;
classes it names that left the layer: `IslandScan`, `IslandScan$Scalar`, `IslandScan$ScalarKind` (moved to
`com.legend.protocol`). Measured (the test's own message). `Lexer$Keyword` is loaded under the swap from
`com.legend.ide.DocumentParse` (`ParserReachGuardTest`, measured): an `ide-server-stage` row once re-measured.

## Re-measuring (at each merge of main)

1. `bazel build //core:parser //core:lexer //core_rust:parser_doors //core_rust:reach_agent_deploy.jar`, then
   `java -cp bazel-bin/core_rust/reach_agent_deploy.jar com.legend.corerust.reach.LayerMembers <jars>` for main's two
   jars and for the overlay's (`libparser_doors.jar`, `librust_parser.jar`).
2. `core_rust/swap/layer_census.py` over main's first-party jars (by cquery, each java_test's own jar included).
3. The reach run: `bazel test //... --keep_going --//core_rust:swap=//core_rust:parser
   --jvmopt=-javaagent:<agent jar>=<dir>`; for the `java_run` actions add the same `-javaagent` flag to
   `tools/java_run/defs.bzl`'s pinned flags for the run and take it out again (never committed). The guard's own
   report is in its `test.outputs`. `core_rust/swap/reach_report.py` sums the directories.
4. `core_rust/swap/entry_points.py` writes the three tables; it exits 1 on a shadow that lacks a member main's tests
   or generator link, on a class entered from the overlay that is not in its `SHARED` list, on an overlay member
   with no door named, and on a class or member of the layer that product code OUTSIDE `com.legend.ide` links or
   reaches without a twin (the row is then `OPEN` / `PRODUCT`: a stop, not a list entry).
