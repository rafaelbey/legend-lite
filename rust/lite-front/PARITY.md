# Front-end parity: the parser's doors (2026-11-05)

**Stage J (2026-12-12; the owner's rulings 59 and 60, the coordinator's ruling 62; `5138ffd460`).** The port changes no
Java behaviour, so every check this document describes at a door that refuses a text main's parser accepts is undone
whole: the commits `858ab909bc` (ruling 11's huge float exponent at lite's and the platform's levels), `8a42a84af8`
(ruling 47's line break in a quoted Relational name), `cedfd8feab` (ruling 26) and `18296bec62` (ruling 29) reversed; by
hand, the checks of rulings 13 and 16 held at the engine's dialect, ruling 18's part B (every check gated on
`refuses_lite_extensions` that refused a text lite reads), ruling 20's looser texts and its lone `\r` in a line comment,
rulings 21 and 24's empty block, ruling 27's order and ruling 28's data-space executables, and `1c99204662`'s float past
a double at lite's and the platform's dialects. Kept: the placed refusals of texts main's parser also refuses or crashes
on (register S1164, each place move recorded there), ruling 18's part A (the end-of-input places), ruling 23's further
errors (ruling 60's Q2) and the engine-JSON doors' refusals of what main's emitter cannot write. The deliberate list
went from 829 to 677 rows (its stage J paragraph); the register rows of the undone rulings carry each change (S1339 to
S1375, S1088, S1095). The sections below describe the front before stage J where they name an undone check.

`lite-front`'s expression parser (docs/rust-port/PHASE2.md §4 step 3) and its model parser (steps 4a to 4d),
held to core/'s `com.legend.parser.SpecParser` and `PmcdParser` on the front oracle (`//rust/oracles:front_questions`,
Java's answers `//core:front_answers`, frozen since step 6a as `rust/oracles/front/answers.tsv.zst`, its
`MANIFEST.tsv`): every question of the four doors, in the canonical form Java's
`FrontAnswers.canonical` writes (the records in the lossless codec, or the error's class, line, column and message),
compared by SHA-256 in `tests/front_parser_differential.rs`. The lexer under them is held separately
(`tests/front_lexer_differential.rs`, every text's token stream). Since 2026-11-10 a line comment ends at a lone `\r` as well
as at a `\n`, at every dialect, as legend-pure's and legend-engine's lexers end it (ruling 20, register S1354; Java's read to the
`\n`); no frozen text holds a lone `\r` in a comment, so no token stream moved. **Undone 2026-12-12 (stage J; register S1354):** a line comment runs as main's lexer runs it (`Lexer.java`:287-291) at every dialect. The protocol emitter (step 5) is held at the two
doors whose answer is legend-engine's JSON (`tests/front_engine_differential.rs`, below).

## The numbers

| door (Java) | dialect | answers | errors | identical | different |
|---|---|---|---|---|---|
| `spec` (`SpecParser.parse`) | LEGEND_LITE | 21,830 | 8 | 21,838 | 0 |
| | LEGEND_PLATFORM | 237 | 42 | 279 | 0 |
| | LEGEND_ENGINE | 33 | 1 | 34 | 0 |
| `lambda` (`SpecParser.parseLambda`) | LEGEND_ENGINE | 870 | 6 | 876 | 0 |
| `block` (`SpecParser.parseCodeBlock`) | LEGEND_PLATFORM | 5 | 0 | 5 | 0 |
| `pmcd` (`PmcdParser.parse`) | LEGEND_ENGINE | 23,258 | 5,930 | 29,188 | 0 |
| | LEGEND_LITE | 24,823 | 4,365 | 29,188 | 0 |
| | LEGEND_PLATFORM | 26,373 | 2,815 | 29,188 | 0 |

22,151 + 876 + 5 = 23,032 expression questions, all identical. The errors include the oracle's one
`java.time.DateTimeException` (a time-zone shift of an impossible date, below).

These are the frozen Java answers' counts. Since 2026-11-11 768 asks differ on purpose (`deliberate-differences.tsv`
beside the frozen files, rulings 4, 11, 13, 16, 18, 20 and 27 of docs/rust-port/PHASE2.md section 6; 744 from 2026-11-09, 760
from 2026-11-10). Nine are named by rows: the
three `pmcd` asks of question `109b58da` and the `document` asks of `109b58da` and `00dc41c7` (rows 9 and 63), the `pmcd` ask at
the engine's dialect of `00dc41c7` (row 63, ruling 13), the `spec` ask at the engine's dialect of `672e812e` (row 3, ruling 11),
and the `pmcd` ask at the engine's dialect and the `document` ask of `1680d307` (row 73, ruling 16). The other 735 are ruling
18's (`ruling18` in the list's fourth column, register S1341 and S1342): by door `pmcd` at `LEGEND_ENGINE` 204 (the row counts
include the nine above), at `LEGEND_LITE` 164, at `LEGEND_PLATFORM` 167, `document` 204, `spec` at `LEGEND_ENGINE` 2, at
`LEGEND_PLATFORM` 3. At lite's and the platform's dialects every one is a refusal at the end of the input moved to the engine's
place, a quote left open at the end placed at the quote, or (6 asks) the end of a re-lexed persistence island's own text, in the
island's own coordinates (row 57). Since 2026-11-10, 16 more are ruling 20's (`ruling20`, register S1354 to S1367), 8 asks each
at `pmcd` at `LEGEND_ENGINE` and `document` (212 each now): six fixtures of `FixtureCorpusParityTest` refused as the engine
refuses them, a `%...Z` date at the engine's column, and a message's words at the same place; lite's and the platform's
dialects moved none. Identical plus listed is the whole of every door, and any `java.*` answer over the frozen questions
fails. Since 2026-11-11 (rulings 23, 24 and 26; register S1368 to S1372) no frozen answer moved: the model door's answer is
the first of a text's errors, byte for byte (its others ride beside it, and 1,234 model asks hold some), no frozen question
asks `block` at the engine's dialect, where an empty block is now placed, and no frozen text holds one of the three looser
families refused at the engine's place. Since 2026-11-11 (rulings 27 and 28; register S1362, S1364 to S1366, S1373), 8 more are
ruling 27's (`ruling27`), 4 asks each at `pmcd` at `LEGEND_ENGINE` and `document` (216 each now): four HostedService texts
whose test suites' island is broken (`#{` or `}#` written as a brace) hold two refusals in one element, the list's own and the
element's left open by it, and now answer the list's, as the engine does -- `479a3de2` at `[83:22]` and `73425021` at
`[63:19]`, the engine's places, where lite answered the end of the input, and `08ef5041` and `b664f679` at the end of the
input in the list's words (`Unexpected token '<EOF>'`); one listed ask pair (`72b6e615`, `ruling18`) is re-answered in the list's
words at its place. No other frozen answer moved; lite's and the platform's dialects moved none. Since 2026-11-11
(ruling 29's open item; register S1375) a default value's `.all(...)` is its `allOrFunction` only with that rule's
arguments, so `x.all(1 + 2).y` is refused at the engine's dialect at the second `.`, `[3:28]`, as the engine refuses it: no
frozen text holds such a default, and no frozen answer moved (the list's 768 asks exactly). The same day the source tree's
lists were built without the flip's extra allocations (one shared empty list, short lists straight into their `Arc<[T]>`):
no answer moved.

**The engine-JSON doors** (step 5, 2026-11-06): the protocol emitter (`emitter.rs` and its family, below), held to
core/'s `ProtocolEmitter` and `SourceInformation.withoutSpans` over Java's parser (`//core:front_engine_answers`,
frozen since step 6a as `rust/oracles/front/engine.tsv.zst`):
each question's two forms -- with its source information and without it -- as `FrontEngineAnswers.forms` writes
them, hashed as their UTF-16 units each as it is (a lone surrogate, which the emitter writes raw, as itself).
Since the merge of main at `8d6bc27c5` (2026-12-01, the stage B re-freeze; main's J35 of the edge audit, `bf5746af7b`)
the form without source information is the product door's, `SourceInformation.stripAll` (`source_information.rs`'s
`strip_all`): every span dropped, Java's JSON parsed and written back; legend-engine's `withoutSpans` moved to the edge
(`edge.EngineSpans`, Java), and its Rust cut was deleted.

| door (Java) | answers | errors | identical (both forms) | different |
|---|---|---|---|---|
| `document` (`PmcdParser.parseDocument`, a model text at the engine's dialect) | 23,257 | 5,931 | 29,188 | 0 |
| `lambdaJson` (`SpecParser.lambdaJson`) | 870 | 6 | 876 | 0 |

The floors (`tests/document-floor.txt`, `tests/lambdaJson-floor.txt`) are the whole sets. `document`'s errors are the
model door's 5,930 at the engine's dialect and the emitter's one refusal of a model the parser accepts (row 63).

Beyond the oracle, none of it committed: **mutations** -- 149,870 questions from 6,000 of the oracle's model texts at
the engine's dialect and its 876 lambdas, each truncated, a token deleted, inserted or swapped, a line doubled, a string
literal's content replaced (escapes, controls, quotes, lone surrogates, non-BMP characters) and a number replaced by an
edge spelling (46,242 of them answer JSON): all identical in both forms but 6 whose answer was an
`ArrayIndexOutOfBoundsException` (rows 29 and 55, parse errors since 2026-11-09: nothing depends on the JVM's message
any more), which the bulk run's warm JVM answered with no message and a cold JVM answered with Rust's message byte for
byte; the tail fork's further 13,272 mutations of texts holding a tail section,
all identical. No mutation made Rust panic. **Probes**: 530 hand-written questions (450 `document`, 80 `lambdaJson`),
aimed by an `llvm-cov` line census of the emitter over the oracle, all identical in both forms. **Coverage** (region
lines of each module; the oracle's / the probes' alone / neither):

| module | lines | the oracle | the probes alone | neither |
|---|---|---|---|---|
| `emitter.rs` | 2,718 | 2,511 | 37 | 170 |
| `tail_emitter.rs` | 1,971 | 1,881 | 27 | 63 |
| `mapping_emitter.rs` | 1,234 | 1,124 | 17 | 93 |
| `connection_emitters.rs` | 494 | 457 | 15 | 22 |
| `gql_emitter.rs` | 264 | 264 | 0 | 0 |
| `source_information.rs` | 164 | 156 | 0 | 8 |

The oracle reaches every `Element` variant an engine-dialect text can make -- all but the four lite-only ones
(`PNativeFunction`, `PPrimitive`, `PAssociationProjection`, `POpaqueElement`), whose texts the parser refuses at that
dialect (`Unsupported syntax`, `Primitive type declarations are not supported`, `projection associations are a
legend-lite-local form ...`; an overlay section `is not a known section parser`), so `liteOnly` is reached by no text.
The probes alone reach: a malformed `letFunction` call, a positional cast `^a::B($x)` (`NewInstanceCast`), wildcard
relation columns, the graph-fetch arguments with no rule (by kind), the let values with no span rule (`CTime`,
`RelationShape`), a multiplicity parameter in a property, a lambda or a function's signature (its mangle), a
`DeephavenApp`'s activation configuration, the persistence nodes and assertion entries with no type, the DataQuality
context and strategy refusals, the AggregationAware local property's null owner, the optional fields of the
connection specifications the oracle writes one way only. What no text reaches, each because the engine's dialect never
makes the shape: what only the JSON readers make (`origin`, `serializer`, an `sdlcInfo`, a typed variable reference, a
written `fControl` or `class`, a table pointer's written type, `PCNull`); what the parser refuses or drops at the
engine's dialect (type and multiplicity parameters, function types, a multiplicity parameter as a type argument, a
supertype's type arguments, a function's constraints, the IQ island's profile, a dotted key, `%latest` as a graph-fetch
argument, the quoted folds); `requireNonNull`s on fields the parser always fills (a deployment configuration's activation
connection, a unit's parameter, a date's written form, an enum's span); `withoutSpans`' arms for a span key whose value
is not an object.

The model door: all 87,564 of its questions identical (the floor, `tests/pmcd-floor.txt`; 82,682 after step 4c, 65,486
after step 4b): every section the walk reaches has its grammar, and no question answers `not ported` any more. The
questions were answered with one overlay grammar registered (the test jar's `ToySectionGrammar`); the differential
plays the shim's part for it (`toy_splice`).

The oracle's spec texts reach none of the GraphQL island, the quoted-tree fold, the quoted-grammar fold or a dated
path segment. Those paths were held to Java on 949 further questions (321 texts: islands of every kind, path literals,
graph-fetch trees, caret specials, annotations, column specs, operator mixes, number and date edge cases, 300-deep
nesting, non-BMP error columns), each answered by `//core:front_show` and by Rust: all identical. That set is not
committed; the model door's questions reach these paths through function bodies (the quoted-grammar fold: 40 texts).

The Mapping and Relational grammars (step 4b) were held to Java beyond the oracle, each set answered by
`//core:front_show` (its whole-file mode, Java's doors) and by Rust through the differential, at every dialect; none is
committed. **Derived**: the 2,928 distinct texts left when every section outside Pure, Mapping, Relational, Data and
Text is removed from the oracle's texts that reach one (8,784 questions, all identical; they reach what the oracle's
own texts mask behind a ServiceStore or Connection section: the legacy `~paramMapping` tail, `~request` blocks,
dataspace includes, `Binding` transformers). **Mutated**: 131,689 texts from Mapping and Relational texts, each truncated
at random offsets, a token deleted, inserted or swapped with its neighbour (395,067 questions, 363,482 of them errors):
all identical but where the mutation made a section not ported, or where Java answers an `ArrayIndexOutOfBoundsException`
(row 29). No mutation made Rust panic. **Probes**: 50 hand-written texts for paths neither reaches (`EqualTo`
assertions, the documented members of row 24, quoted scope headers, a ServiceStore multiplicity parameter, empty
aggregate lambdas, the relational `-` and bracket edges, quoted non-ASCII column types upper-cased, both sites of row
29): 150 questions, all identical.

The Connection, Runtime, Service and DataSpace grammars (step 4c) were held to Java beyond the oracle the same way, none
of it committed. **Derived**: the 323 distinct texts left when every section outside Pure, Mapping, Relational, Data,
Text, Connection, Runtime, Service and DataSpace is removed from the oracle's texts that reach one (969 questions, all
identical). **Mutated**: 171,348 texts from the 5,986 oracle and derived texts whose sections all are those (each cut
at random offsets, a token deleted, inserted or swapped, a line doubled for the once-only rules, all after the place
the first of this step's grammars starts): 514,044 questions, 463,926 of them errors, all identical; no mutation made
Rust panic. **Probes**: 425 hand-written texts (1,275 questions, all identical; the crate's unit tests pin six of them)
for what neither reaches: every
datasource specification and auth strategy with its refusals, the MongoDB, Elasticsearch and Deephaven islands
(AWS secrets with Default, Static and STSAssumeRole credentials, GCP WIF with an AWS IdP, ApiKey locations, EPK,
Kerberos and PSK, each refusal inside an island), the mapper keys' hash order (thirteen keys, past a resize),
`relationalMapper`'s line shift, local mode, a runtime's connection islands on its first line and later ones nested in
a service's embedded runtime, legacy-test folds at every depth, compact and keyed suites with `toBytes` (a lone
surrogate among them), post-validations, Multi executions and execution environments, every DataSpace key and
support-info form, the platform dialect's headerless Service, Runtime and connections, and each row below.

The last grammars (step 4d: the function activators, Diagram, and the tail grammars GenerationSpecification,
FileGeneration, Deephaven, MongoDB, DataQualityValidation, Elasticsearch, ExternalFormat, ServiceStore, Persistence and
QueryPostProcessor) were held to Java beyond the oracle the same way, none of it committed. **Derived**: 1,569 texts
from the 1,774 oracle texts that hold a 4d section -- each with every other section removed, each 4d section alone,
each of a 4d section's top-level elements alone with the section's imports (4,707 questions, all identical).
**Mutated**: 93,997 texts from the oracle and derived texts holding a 4d section, each cut at random offsets, a token
deleted, inserted or swapped, a line doubled, all after the first 4d section's header (281,991 questions, 258,950 of
them errors); and, since no grammar is left unported, 110,595 texts mutated anywhere from 4,000 of the oracle's model
texts sampled across every grammar (331,785 questions, 284,795 errors). All identical but 22 texts (66 questions) whose
answer is an `ArrayIndexOutOfBoundsException` (a persistence island open at the stream's end, row 55; a legacy mapping
test's last `assert`, row 29): the bulk run's warm JVM dropped its message, and each, asked again of a cold JVM, is
Rust's answer byte for byte. No mutation made Rust panic. The earlier steps' derived, mutated and probe sets (4b's and
4c's, 920,289 questions), whose mutations had made sections not ported, are now all identical but the same
`ArrayIndexOutOfBoundsException`s of row 29 (313 questions, each a cold JVM's answer). **Probes**: 463 hand-written
texts (1,389 questions, all identical; the crate's unit tests pin four of them), aimed by a line census of the new
modules over everything above (`cargo llvm-cov`): every bson type and every cast `schemaOf` makes of every JSON kind,
repeated JSON keys, a quoted value cut by a section boundary or the stream's end; every ServiceStore parameter rule;
each activator kind, deployment configuration and ownership, Deephaven's `..`; every DataQuality key and strategy and
the relation elements' test suites; Diagram's comments, m2 views at each dialect, imports, coordinates, an empty or
unterminated section, non-BMP columns; every persistence node kind the walker tables name, islands nested three deep,
each platform, the islands and slices open at the stream's end; FileGeneration's reserved names and config values;
JDK 25's `Double.parseDouble` wording over 34 number spellings. Lines no question reaches: the arms the walk cannot
enter (an activator kind the section does not admit, `PFunctionActivator`'s both-ownerships refusal), and the
hexadecimal path of `jnum::parse_double`, which no token reaches (no token starts with `0x`, a Diagram coordinate has
no `x`): unit-tested against the JDK's algorithm.

## What is ported

| Rust | Java |
|---|---|
| `spec_parser.rs` | `SpecParser`, `NumberLiterals`, `IslandScan`, `QuotedSpecParser` (`fold`, `foldGrammar`, `foldStringConcat`, `parseTree`), `protocol.CaretSpecials`, `TdsLiteral.of`, `AppliedFunction.tableReference`, `IqProfile.named`/`unknown` |
| `cursor.rs` | `TokenStreamCursor` (the primitives, the identifier and type grammars, `spanOf`, the `'''` layout, documentation, `parseDecorations`, `once`, `isCleanSheetBody`, `parseFunctionDescriptor`, `validateJoinType`, `stripDoubleQuotes`), `ElementParser.at`/`parseStereotypes`/`parseTaggedValues`/`looksLikeTaggedValueBlock`; the island re-lex cursors (`ConnectionSectionGrammar.Cursor`, `RuntimeSectionGrammar.SliceCursorOffset`: `IslandCursor`), `SpanOrigin.islandShift` |
| `model_parser.rs` | `PmcdParser.parse` (the section walk, `requireCleanHeader`, `sectionSpan`, `sectionImports`, the head rules, `strictWalk`, `parseOneAt` and its activator arm, `registered`, `ruleGroup`, `diagramElements`, `diagramImports`, `importPaths`) |
| `element_parser.rs` | `ElementParser`'s `###Pure` elements: Class (properties, qualified properties, constraints, type and multiplicity parameters, type variables, projections), Enum, Profile, Association and its projection, Measure, function (its constraints and test block), `native` declarations, `Primitive`, `skipTopLevelNonElement` |
| `mapping_parser.rs` | `MappingProtocolParser.parseData` and its embedded values (`readIsland`, `parseEmbeddedValue`, `parseRelationElements`, `parseModelEntry`, `parseExternalFormat`, `parseRelationalCsv`), `ServiceStubDataParser` |
| `mapping_grammar.rs` | `MappingProtocolParser.parse` (`###Mapping`: `parseMapping`, `bodySection`, `parseMember` and its includes; the class mappings `parseRelationalClassMapping` (`clause`, `parseFilterMapping`, `parsePropertyLine`, `parseScopeBlock`, `parseOpInCtx`), `parsePureClassMapping`, `parseFunctionClassMapping`, `parseAggregationAware` (`parseNested`, `parseAggLambda`), `parseOperationClassMapping`, `parseRelationClassMapping` (`finishRelationClassMapping`, `relationBinding`), `parseServiceStoreClassMapping` (`parseTransformExpr`), `parseMongoDbClassMapping`; the association mappings `parseRelAssociationMapping`, `parseXStoreAssociationMapping`, `parseModelJoin`, `parseFunctionAssociationMapping`; `parseEnumerationMapping`), `ServiceLegacyMappingParser.parseTail`, `MappingOperation.byFunction`, `SetIds.of` |
| `mapping_tests.rs` | `MappingProtocolParser`'s tests: `parseTestSuite`, `parseMappingTest`, `parseStoreTestData`, `parseTestAssertion`/`assertionValue`, `parseLegacyTest` |
| `database_parser.rs` | `DatabaseProtocolParser` (`###Relational`: `parseDatabase`, `parseBody`, `parseSchema`, `parseTable`, `parseTabularFunction`, `parseDbType`, `parseMilestoning`, `validateMilestoningKeys`, `parseView`; the operation grammar `parseOperation`, `parseComparison`, `parseAtom`, `parseJoinNav`, `parseFunctionArgument`, `looksLikeDbPointer`, `bracketLeadsToAt`, `under`; the Mapping grammar's doors `operationAt`, `scopedOperationAt`) |
| `sections.rs` | `SectionParse` (`head`, `stringValue`, `booleanValue`, `rawStringToken`, `lowerFirst`, `specToSemicolon`, `lambdaToSemicolon`), `SectionImports.parseImport`, `TextSectionGrammar`, the tail grammars' table (`ElementwiseSectionGrammar.parseOne`/`qualifiedNameOf`, every tail section), `LinkedHashMap.put` |
| `generation_parser.rs` | `GenerationSpecificationSectionGrammar` (`parseNodes`, `parsePointers`), `FileGenerationSectionGrammar` (`parseConfigValue`) |
| `deephaven_parser.rs` | `DeephavenSectionGrammar` (`parseStore`, `parseTable`; `DeephavenApp` through the activator grammar) |
| `mongodb_parser.rs` | `MongoDBSectionGrammar` (`parseCollection`, `parseSchemaIsland`, `parseJsonValue` into Java's JSON values, `schemaOf` and its casts) |
| `data_quality_parser.rs` | `DataQualityValidationSectionGrammar` (`parseValidation`, `parseTreeIsland`/`parseTreeNode`, `parseRelationValidation`, `parseChecks`, `parseTestSuites`, `parseRelationComparison`, `parseReconStrategy`) |
| `elasticsearch_parser.rs` | `ElasticsearchSectionGrammar` (`parseIndex`, `parseProperty`) |
| `external_format_parser.rs` | `ExternalFormatSectionGrammar` (`parseSchemaSet`, `parseSchemas`, `parseBinding`) |
| `service_store_parser.rs` | `ServiceStoreSectionGrammar` (`parseService`, `parseGroup`, `parseParameters`, `parseTypeRef`) |
| `persistence_parser.rs` | `PersistenceSectionGrammar` (`parsePersistence`, `parseNode`, `parseEntries`, `contentAnchoredIslandNode`, `validateNode` and the walker's tables, `wireSpans`, `withFlatDefaults`, `parseOutputTargets`, `parseNotifier`, `parseTests`, `parseTestBatches`, `parseContext`, `parseCtxParams`, `parseConnectionIsland`, `OffsetCursor` over `cursor::IslandCursor`), `TokenStreamCursor.parseQualifiedNameAdmittingBooleans`, `PPersistenceNode`'s compact constructor, `SpanOrigin.contentAnchored` |
| `query_post_processor_parser.rs` | `QueryPostProcessorSectionGrammar` (`schemaPointer`, `tablePointer`) |
| `activator_parser.rs` | `FunctionActivatorSectionGrammar.parseElement`/`parseDeploymentConfig` (the Snowflake, MemSql, BigQuery, HostedService and FunctionJar sections, Deephaven's app), `PFunctionActivator`'s compact constructor |
| `diagram_parser.rs` | `DiagramSectionGrammar.parseRaw` (`Raw`, the character walker; `parseDiagram`, `parseClassView`, `parsePropertyView`, `parseGeneralizationView`) |
| `connection_parser.rs` | `ConnectionSectionGrammar` (`###Connection`: `parseElement`, `parseIslandValue`, `parseValue`; the model, model-chain, relational (`parseDatasourceSpec` and its sixteen specifications, `parseAuthStrategy` and its eleven strategies, `parseMapperPostProcessors`, `parseOneMapper`), ServiceStore, Deephaven, MongoDB and Elasticsearch bodies; `islandKind`, `reLexIsland`, `authSpan`, `parseEsAuthIsland`, `parseUserPasswordBody`, `parseVaultSecret`, `parseAwsCredentials`), `SpanOrigin.overshootEnd`/`anchoredOvershoot` |
| `runtime_parser.rs` | `RuntimeSectionGrammar` (`###Runtime`: `parseElement`, `parseBodyKeys`, `parseConnections`, `parseEmbeddedConnection`, `parseEmbeddedBody`) |
| `service_parser.rs` | `ServiceSectionGrammar` (`###Service`: `parseElement`, `parseService`, `parsePostValidation`, `parseLegacyTest`/`parseLegacyBody`, `legacyParamValue`, `foldSignedLiterals` over `ValueSpecification.children`/`withChildren`, `byteArrayParam`, `parseTestSuites`, `parseCompactSuite`, `parseSuiteData`, `parseSuiteTests`, `parseExecution`, `parseKeyedBody`, `parseEmbeddedRuntime`, `parseQuery`, `parseExecutionEnvironment`), `MappingProtocolParser.parseEmbeddedValueAt`/`parseTestAssertionAt`/`parseDefaultAssertionAt`, `AppliedFunction.list` |
| `dataspace_parser.rs` | `DataSpaceSectionGrammar` (`###DataSpace`: `parseElement`, `parseContexts`, `parseExecutables`, `parseDiagrams`, `parseSupportInfo`, `parseSupportFull`, `parseLink`, `parseEmail`, `parseExpertise`, `parseOperationalMetadata`, `rawToSemicolon`, `rawIsland`), `RelationIslands.parseStandaloneRelationAt` |
| `jnet.rs` | `new java.net.URI(String)`'s verdict (JDK 25's `URI.Parser`) |
| `protocol.rs` | `Protocol.splitFqn`, `PFunction.mangledName` / `functionPath`, `Realization.of`, `ConstraintDefinition.mentionsReturn` (over `ValueSpecification.children`) |
| `lexer.rs` (added) | `TokenStream.slice`, `sectionContentLine`, `lexRange`'s shared line index |
| `operator_parts.rs` | `OperatorParts`, `EngineQuirks.RELATIONAL_ARITH_MISASSOCIATION` |
| `gql.rs` | `GqlParser` |
| `temporal.rs` | `PureDateLiteral.parse` (with the `java.time` arithmetic of its shift), `PureTimeLiteral.parse` |
| `escapes.rs` | `protocol.Escapes.unescapeJavaLike`, `Protocol.unquotePath` |
| `jnum.rs`, `jtypes.rs` | `Character.digit`, `Long.parseLong`, `Integer.parseInt`, `Double.parseDouble` (JDK 25's `FloatingDecimal.readJavaFormatString`, its hexadecimal form included), `new BigDecimal(String)`, `BigDecimal.compareTo`, `String.hashCode` and a `HashMap`'s key-set order, `Base64.getEncoder().encodeToString(s.getBytes(UTF_8))` |
| `ustr.rs` | `String.trim`, `strip`, `substring` (its JDK 25 refusal, `Range [b, e) out of bounds for length n`), `indexOf`, `lastIndexOf` |
| `nodes.rs` | the records' convenience constructors (what each shorter Java constructor fills) |
| `emitter.rs` (step 5) | `ProtocolEmitter` (`emit`, `emitElement`, `emitLambda`, `element` and every element of its own, `valueSpec`, `valueSpecWithSpan`, `appliedFunction`, `newInstance`, `pathLiteral`/`pathValue`/`shifted`/`islandSpan`, `graphFetch` and `gftParam`, `colSpec`, `collection`, `instancesCollection`/`dataInstance`/`dataLeaf`, `genericType`, `multiplicity`, `parseMultArg`, the constraints and qualified properties, `connectionValue`, `runtimeArrays`, `relOp`, `vaultSecret`, `str` as `Json.escapeTo(b, v, true)`, `srcInfo` and `finish`, `require`, `placeless`, `liteOnly`), `Realization.writtenBody`, `PDateTimeLit.wireType`, `PFunction.mangledName`'s refusals (`protocol.rs`) |
| `tail_emitter.rs` (step 5) | `TailEmitter` |
| `mapping_emitter.rs` (step 5) | `MappingEmitter`, `PRelOp.sourceInformation` |
| `connection_emitters.rs` (step 5) | `ConnectionEmitters`, `AuthSpecEmitter` |
| `gql_emitter.rs` (step 5) | `GqlEmitter` |
| `source_information.rs` (step 5; stage B, 2026-12-01) | `SourceInformation.stripAll` (`Json.parse` at depth 4096, `strip`, `Json.toCompact`); `withoutSpans` until the merge of main at `8d6bc27c5` (now the edge's `EngineSpans`) |

Java's exceptions are `Err(JavaError)`: a `ParseException` at Java's position (its line, its column in code points,
the `[line:col] ` prefix), any other class by name and message. Since 2026-11-09 the sites ruling 4 changed raise a
refusal, which travels past Java's recovery points as the JDK exception it replaced did and which every door turns
into a `ParseException` (`JavaError::placed`; section-level refusals at the section's start, the engine's catch-all's
place, `JavaError::at_section`). Java's `LEGEND_ENGINE` is three levels inside the doors (`doors::Dialect`, the rulings
of 2026-11-09): the expression doors' (`spec`, `block`, the quoted folds), the model door's and the `lambda` door's
(which refuse row 63), and the one an engine-JSON door reads a text at when the emitter would not write its records
(which refuses rows 69, 70, 71, 81 and 73's platform with the tokens the records do not keep). The places Java recovers from a parse error
(`tryTypedColSpec`, the quoted tree's `parseTree`, the quoted grammar's model parse) recover from a `ParseException`
alone, as Java's `catch (ParseException e)` does; any other error propagates, as in Java. Each door parses on a
512 MiB stack.

## Java's behaviour reproduced as it is

Each row is Java's answer, kept because the differential holds Java as the spec (invariant 4): none is a fix, but for
the rows ruling 4 of docs/rust-port/PHASE2.md section 6 changed (2026-11-09): a raw JDK exception on malformed input is a
placed parse error at legend-engine's place for the same input, read from its parser, where the engine refuses the
input. Those rows say so. Their questions in the frozen oracle are listed in
`rust/oracles/front/deliberate-differences.tsv`; the oracle stays Java's.

| # | input | Java's answer, reproduced | why it is odd |
|---|---|---|---|
| 1 | `1 < 2 + 3 * 4` | `lessThan(1, times[Collection[plus[Collection[2,3]], 4]])` | the engine's arithmetic mis-association after a comparison (`EngineQuirks.RELATIONAL_ARITH_MISASSOCIATION`, decided 2026-08-06) |
| 2 | any error after a non-ASCII character on its line | the column counts code points; every span column counts UTF-16 units | pinned as a known defect (`Utf16ColumnKnownDefectTest`) |
| 3 | `%2023-02-29T10:30+0100`, at every dialect | `java.time.DateTimeException: Invalid date 'February 29' as '2023' is not a leap year`, unplaced. **Since 2026-11-09 (the user's ruling 11), a `ParseException` at every dialect and door, deliberately stricter than legend-engine, which keeps the literal as text (`{"_type":"dateTime","value":"2023-02-29T10:30+0100"}`):** `invalid date literal '%2023-02-29T10:30+0100': Invalid date 'February 29' as '2023' is not a leap year` at the literal (`[1:1]`, `[3:3]` in a function). The frozen oracle's question `672e812e` is a listed difference. Register S1323. **`SpecParser`'s four entries over a caller's `TokenStream` too: "The token entries" under this table.** | the time-zone shift builds a `LocalDateTime` before the components are validated, so an impossible date with a zone escapes as java.time's exception rather than the parser's `invalid date literal` (without a zone: `%2024-02-30` is that `ParseException` at lite's and the platform's dialects, a date at the engine's) |
| 4 | `#/P/f(99999999999999999999)#`, a bad escape in a dated segment's string | the `ParseException` is placed at the token after the path literal (or the input's end) | `IslandScan` reports through the parser's cursor, already past the literal |
| 5 | `#/P/f(1 + )#` | the error's position is in the text `|1 +`, not in the source | a dated segment's argument is re-parsed as a fresh `"|" + arg` text |
| 6 | `@Varchar(99999999999999999999)` | `java.lang.NumberFormatException: For input string: "99999999999999999999"`, unplaced. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** in a model, the JDK's words at the section's start, where the engine's section catch-all answers (`[1:1] For input string: "99999999999999999999"`, a `###X` section's `[2:8]`); an expression, which has no section and where the engine raises the raw `NumberFormatException`, at the integer's token (`[1:10]`). Register S1300. | `parseTypeVariableValues` calls `Long.parseLong` unguarded |
| 7 | `1e999` at lite's and the platform's dialects | `java.lang.NumberFormatException: Infinite or NaN`. **Since 2026-11-09 (the user's ruling 11), a `ParseException` at lite's and the platform's dialects, deliberately stricter than legend-engine, which reads `1e999`, `-1e999` and `1e999f` as names and `1.0e999` as the float `Infinity`:** `float literal out of range: '1e999'` at the number's token (`[1:1]`; `-1e999` `[1:2]`). What the engine's dialect read here stays. Register S1324. | `NumberLiterals.floating` compares against `BigDecimal.valueOf(Infinity)` |
| 8 | `1.5ed`, `1.5e+d` | `java.lang.NumberFormatException` with no message. **Since 2026-11-09 (the user's ruling 4) split:** the digits' exponent left empty (`1.5ed`, `1.5ef`, `1.5e`, `1.5e+`, `1.5e+d`, `1.5Ed`) is `Unexpected token 'ed'` at the exponent's letter, the engine's place (`[1:4]`); a decimal's exponent past an int (`1.5e99999999999d`) the JDK's `Too many nonzero exponent digits.` at the section catch-all's place. Register S1301. **Since 2026-11-09 (the user's ruling 11), at lite's and the platform's dialects, deliberately stricter than legend-engine:** `1.ed`, `1.e+d`, `1.ef` (it reads `1`, `.` and a name) are `Unexpected token 'ed'` at the exponent's letter (`[1:3]`), register S1325; `1.5e99999999999` and `1.5e99999999999f` (it reads the float `Infinity`) are `float literal out of range: ...` at the token, register S1326. **Since 2026-11-09 (ruling 11 as corrected, section 6), `1.ed`, `1.e+d`, `1.ef` and their kin are refused at the engine's dialect too**, the same words at the same letter (`[1:3]`); the brief that carried ruling 11 out had limited them. `1.e+` with nothing after its sign the engine refuses as well, at the sign (`[1:4]`): that is the place at its dialect. The huge exponents stay limited to lite's and the platform's dialects, and read as they did at the engine's. | the lexer ends a decimal at an empty exponent and `new BigDecimal("1.5e")` fails on an array bound |
| 9 | a call or stereotype name `'x\u12'::f()` | `java.lang.IllegalArgumentException: Less than 4 hex digits in unicode escape`, unplaced. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `malformed quoted name: ...` or `malformed string literal: ...`, at the section's start (`[1:1]`, `[2:8]`), where the engine's section catch-all answers; an expression's at the name's token; a one-line `'''` literal, no text block to the engine, at its third quote. The frozen oracle's question `109b58da` is a listed difference. Register S1302. | `Protocol.unquotePath` decodes without a position; so does a `'''` literal's value (`docStringValue`); in a model, also a declared name (`splitFqn`) and a section's import |
| 10 | `#>{db::DB.T(}#` | `ParseException` at the island's start, its column in UTF-16 units | built from the span, not from `columnOf` |
| 11 | `#{Person{firm{->subType(@A){x}}}}#` | `ParseException` with line and column 0 | Java's one-argument constructor |
| 12 | a model store's instance at the engine's dialect (`parseInstanceData`) | `requireDataValue`'s refusal placed by the value token's span column (UTF-16 units) | as 10 |
| 13 | a token no declaration starts with (`Unexpected token 'x'`), or a quoted string before a declaration keyword (`Documentation must be ...`), in a section's walk | placed by the token's span column (UTF-16 units) | `PmcdParser.orphan` and the walk's documentation check use `startColumn`, not `columnOf` |
| 14 | `'''doc''' Class A {...}` beside an explicit `{doc.doc = '...'}` | `Element has both documentation and an explicit doc.doc tagged value. Use one.` at the tag's span start (UTF-16 units) | `taggedValuesWithDocumentation` takes the position from the tagged value's span |
| 15 | a section index entry after a non-ASCII character on its header's line or its last content line | the entry's columns count code points | `sectionSpan` uses `columnOf` where element spans use the token columns |
| 16 | documentation whose lines end in a bare CR (`'''\r doc\r'''`) | its span ends on its start line, at the literal's length | `isTextBlock` admits a CR after the opening `'''`, but `documentationSpan` counts `\n` alone (`length - lastIndexOf('\n') - 1`); a one-line literal never reaches it, refused as not a block |
| 17 | an unknown `###X` section | the engine's dialect refuses it at its content's first line, column 1; lite's at the section name **Since 2026-11-09 (ruling 18, S1342), at the engine's dialect, a section of an unknown name whose header ends the text (blanks and the rest of the header's line after it) is refused at the engine's place, `[line under the header : the end of the line before it]` (`###P(` `[2:8]`); one with content after its header line as before (S1351).** | two refusals, one in `sectionElements`, one in `registered` |
| 18 | `Primitive 'a b'::T`, `native function 'a b'::f`, `Association A projects ...`, a function test's data `store:` or reference | the qualified name is kept as written, quotes included | these records take `parseQualifiedName` raw, where Class, Enum, Profile, Association, Measure and function names go through `splitFqn` (unquoted) and Text and Data names through `unquotePath` |
| 19 | `Class X(a:Integer[1])` type variables at the platform's dialect | each name is its token's raw text (a quoted name keeps its quotes) | `parseTypeVariableDeclarations` reads `text()`, not `parseIdentifier` |
| 20 | an extended constraint's `~enforcementLevel:` that names no level (a literal number, a call) | `constraint enforcementLevel must be Error or Warn, got 'null'` | `enforcementLevelName` answers null, concatenated |
| 21 | a function test's `Relation #{...}#` or `ModelStore #{...}#` data, and a `###Data` element's | two grammars: the test block's (`ElementParser`, cells trimmed by `trim`, rows one per line) and the data element's (`MappingProtocolParser`, cells by `strip`, a path line required) | the parser keeps both, each pinned to its own probe. **Since 2026-11-10 (ruling 20, register S1359), at the engine's walk, a function test's `Relation` data is held to the engine's `RelationElementsData` grammar where it stands, and a function test's or a mapping test's assertion and a data space's `sampleValues` where the walker reparses them (`": " + trim(content)` at the `#{`), each refused at the engine's place; a path's words are the M3 lexer's at every site the grammar is held (a number is no name, `.5` no dot). Lite's and the platform's dialects read both grammars as before** |
| 22 | a ServiceStore stub's `queryParameters` / `headerParameters` | sorted by name (`String.compareTo`), not as written | `PServiceStub`'s compact constructor sorts them (`byName`) |
| 23 | an element ending at the stream's end where Java reads one token past it (`parseTypeVariableDeclarations`, `parseEmbeddedValue`, `expectText`, a stub's content pattern, `~canAggregate`, an `EqualTo` island's key); a type read there (`looksLikeDbPointer`, an `Otherwise` target's lookahead) | that token's text is `""`, its type `STRING` | the lexer's arrays carry zeroed slack past `count`, and `STRING` is ordinal 0 (`Cursor::slack_text`, `ty_or_slack`) |
| 24 | documentation before a Database's `Join`, `Filter`, `MultiGrainFilter`, `include` or `TabularFunction` | the literal is stepped over and the keyword read as the member's name: `'''d''' Join j(...)` is `expected PAREN_OPEN but found VALID_STRING ('j')`, `'''d''' include db::X` an include of store type `include`; a tabular function is `unsupported Database member: '<the literal>'` | `parseBody`'s switch looks past a documentation literal, but only the schema, table and view arms read one |
| 25 | a relational string literal with a bad escape (`T.ID = 'a\u12'`) | `malformed quoted name: ...` placed at the token after the string | `parseAtom` advances before it decodes (as row 4) |
| 26 | a relational `-` not followed by an integer (`a: - x`, or `-` at the stream's end) | `java.lang.NumberFormatException: For input string: "x"` (`empty String` at the end), unplaced. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `expected FLOAT but found ...` at the `-`, the engine's place (`[5:17]`), also at the stream's end. A float token with an empty exponent (`T.ID = 1.5ef`) is `Unexpected token 'ef'` at its letter. Register S1303. | `parseAtom` calls `Double.parseDouble(text())` before `expect(FLOAT)` |
| 27 | `scope([db]S.T)` in a relational class mapping | the schema segment is decoded, the table segment is its token's raw text (`'T'` keeps its quotes); a `"quoted"` segment is refused (`expected identifier, got QUOTED_STRING`) | `parseScopeBlock` names the table by `tokens.text(pos - 1)`, and reads segments with the Mapping cursor's `parseIdentifier`, which (unlike the Database cursor's) refuses a `"quoted"` name |
| 28 | a ServiceStore class mapping's local property with a multiplicity parameter (`+x: String[m];`) | `java.lang.ClassCastException: class com.legend.protocol.Multiplicity$Parameter cannot be cast to class com.legend.protocol.Multiplicity$Concrete (... are in unnamed module of loader 'app')`, unplaced. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `a ServiceStore local property's multiplicity must be concrete, not a parameter` at the section's start (the engine's section catch-all, whose words here are `An exception of type 'NullPointerException' occurred, please notify developer`). Register S1304. | the property casts `parseMultiplicity()` to `Concrete` unchecked |
| 29 | a legacy mapping test's `assert` string as the stream's last token; a Relation class mapping's `~src` at the stream's end | `java.lang.ArrayIndexOutOfBoundsException: Index N out of bounds for length N` (N the token count), unplaced. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `expected SEMI_COLON but found EOF ('<EOF>')` at the end of the input, trailing blanks and line breaks counted, the engine's place (`[8:19]`, or `[9:1]` after a line break); a `~src` at the stream's end `~src expression must be ONE expression` one column before the end, where the engine's own re-parse puts it (`[6:8]`). Register S1305. | `spanOf(aS, pos)` and `startLine(eS)` read the token positions past the end. A warm JVM answers the same exception with no message (HotSpot's fast throw: the bulk runs of the derived sets answer `null`); Rust answers a cold JVM's message |
| 30 | `~canAggregate yes`, `THRU_IS_INCLUSIVE = 1` | false, silently: `true` in any case is true, any other token false | `Boolean.parseBoolean` over the token's text |
| 31 | `EqualTo #{ }#`, an empty island where the assertion's key goes | `assertion key '<EOF>' is unbuilt`, unplaced (line and column 0) | `throwAt` on an empty token stream has no token to place the error at |
| 32 | an aggregate lambda with no token, whitespace before its `,` (`~groupByFunctions( ,)`) | `java.lang.IndexOutOfBoundsException: Range [s, e) out of bounds for length n`, unplaced (`~groupByFunctions(,)` is `aggregate lambda must be ONE expression`). **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `aggregate lambda must be ONE expression` at the `,` or `)` that ends the empty lambda, the engine's place (`[10:31]`); cut off by the stream's end one column before the end (`[12:21]`). Register S1306. | `parseAggLambda` appends the source from its first token's start to the previous token's end, an inverted range when the lambda is empty |

| 33 | a refusal inside a re-lexed island -- a runtime's embedded connection, a service's embedded runtime, an authentication island (`# PSK { key: 'k'; }#`) | `[1:7] unknown PSK key: key`: the line and column of the island's own text, line 1 its first; an empty island's refusal unplaced (`unsupported connection flavor: <EOF>`, `Embedded runtime must not be empty`, line and column 0) | the re-lex cursors shift spans (`SpanOrigin.islandShift`) but not errors: `error` is `throwAt` over the island's own stream |
| 34 | a table or schema mapper with unknown keys (`table { other: 'o'; from: 'a'; bogus: 'c'; to: 'b'; }`) | `unknown table mapper key: bogus`: the first in the order Java's `HashMap` iterates the keys (by hash bucket), not the first written | `parseOneMapper` checks `kv.keySet()` of a `HashMap` after the whole body is read |
| 35 | a service's embedded runtime island open at the stream's end (`runtime: #{`) | `java.lang.ArrayIndexOutOfBoundsException: Index N out of bounds for length N` (N the token count), unplaced -- a cold JVM's message (as row 29, a warm one may drop it). **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `expected ISLAND_END but found EOF ('<EOF>')` at the end of the input, the engine's place (`[6:60]`). Register S1307. | `parseEmbeddedRuntime` reads `startLine(embStart)` before it expects the `}#` (the Runtime and Connection grammars' island scans expect it first: a `ParseException` there) |
| 36 | a Connection, Runtime, Service or DataSpace name whose quoted segment holds `::` (`Runtime 'a::b'`) | package `a`, name `b` | these grammars split `unquotePath(qn)` at its last `::`, where `###Pure` names go through `splitFqn` (row 18) |
| 37 | a legacy service test's parameter with a negative literal inside it (`[-99999999999999999999]`, `{x\|[-1]}`, `f(-1).p`) | the literal folded -- past a long, the `BigInteger`'s low 64 bits negated (`-7766279631452241919`) -- and each node above it rebuilt by `withChildren`: a lambda's and a property access's span dropped (`pos` null), a column spec's stereotypes and tagged values dropped, a column-spec array's span dropped. A parameter that is the literal alone (`-99999999999999999999`) is `Long.parseLong`'s `java.lang.NumberFormatException` instead. **Since 2026-11-09 (the user's ruling 4)** the literal alone is `For input string: "-99999999999999999999"`, a `ParseException` at the section's start, the engine's section catch-all's answer in its words (`[2:8]`); the folded forms are as they were. Register S1308. **Gone at main e1ec68ff6f (stage R, item V1):** main removed `foldSignedLiterals`; a legacy test's parameter is `SpecParser.parseTestValue` (the grammar's `primitiveValue`: a signed literal is one literal, a big one the big integer at legend-lite's dialect and `Unexpected token` at the engine's; what is no primitive value is the expression unchanged at legend-lite's and the platform's dialects, refused at the engine's), and Rust follows: nothing of this row is left. | `foldSignedLiterals` negates `ci.value().longValue()` and rebuilds by identity through `ValueSpecification.withChildren`, whose shorter constructors fill those slots empty |
| 38 | an Elasticsearch connection's `clusterDetails: # URL { ... }#` | the text kept when `new java.net.URI(text)` parses it -- RFC 2396 with Java's deviations (`http://h:99999999999/` parses, its authority taken as registry-based) -- else `URL is not valid` at the island's first content token, its column in UTF-16 units | the verdict is `java.net.URI`'s (`jnet.rs`, JDK 25's `URI.Parser`); the error is built from the token's columns, not `columnOf` |
| 39 | `'''doc''' Service s::S { ... }` | `unsupported ###Service element: '''doc'''` | `parseService` reads no documentation; DataSpace's element does |
| 40 | a MemSql spec's `port: '٣٣٠٦'; useSsl: ' tRuE ';` | port 3306, useSsl true | `Long.valueOf` reads any Unicode decimal digit and `Boolean.valueOf` ignores case, each over the stripped string |
| 41 | a Deephaven or Elasticsearch connection's value span; an authentication island's span; a `relationalMapper`'s pointers | a value's end column the close's plus 4 (Deephaven's the close's own, unshifted inside an island); an auth island's end column its close's plus 3, an empty island's start its `}#`; a relational mapper's pointers moved up a line per line break between the keyword and its `{` | the engine's re-parse offsets (`SpanOrigin.overshootEnd`, `anchoredOvershoot`, the post-processor walker's keyword offset) |
| 42 | a key twice in a connection body | `Field 'x' should be specified only once`, placed at the cursor (Static, Snowflake, Spanner, Databricks, BigQuery, EmbeddedH2, DuckDB, SQLite, ServiceStore, Deephaven, MongoDB, a mapper post-processor, the auth strategies but SnowflakePublic, TrinoDelegatedKerberos and GCPWorkloadIdentityFederation, an island's keys at the island's cursor), at the `specification` or `auth` keyword (LocalH2, Redshift, Athena, Aurora, GlobalAurora, MemSql, Oracle, Trino and its ssl block, those three), at its kind (a `GenerationFeaturesConfig`), at the first key (Elasticsearch) or at the element (the relational and model connections' own keys) | each site anchors `once` where its engine walker's ctx is |
| 43 | a PSK island with more after its key (`# PSK { psk: 'k'; anything else }#`) | the key kept, the rest ignored | the engine's `pskAuthentication` rule has no EOF |
| 44 | a DataSpace executable's `id: 'a' b 3;` | `'a'b3` | the id is its raw token texts glued, a quoted one with its quotes (a digit-led `2Id` lexes as two tokens). **Since 2026-11-11 (the user's ruling 28)** at the engine's dialect the id is its grammar's `executableId`, one `VALID_STRING`, `INTEGER` or `DECIMAL` of its lexer and the `;` (register S1373): this input is refused at the string, `Unexpected token ''a''`, the engine's place; lite's and the platform's dialects glue as before |
| 45 | a `###Diagram` section | its spans and its refusals count columns in UTF-16 units from the section's first line (`/*😀*/Diagram d::D { }` starts at column 7; `/*😀*/Diagram d::D { other x }` is `[2:27] unknown diagram view 'other'`, 26 in code points) | the lexer raw-skips the section and its grammar walks the characters (`DiagramSectionGrammar.Raw`), a column a `char`, where every other refusal counts code points (row 2) |
| 46 | an empty `###Diagram` section with another header after it (`###Diagram\n###Pure\n...`) | `java.lang.StringIndexOutOfBoundsException: Range [11, 10) out of bounds for length 30`, unplaced. **Since 2026-11-09 (the user's ruling 11), a `ParseException`, deliberately stricter than legend-engine, which reads an empty section:** `an empty ###Diagram section must not be followed by another section` at its header (`[1:1]`). A section with a line in it is not this row (`###Diagram\n\n###Pure` parses), nor one the text ends with. Register S1327. | `diagramElements` takes `source.substring(contentStart, contentEnd)`, and an empty section's content ends one unit before it starts |
| 47 | a Diagram `import` | `import`, exactly one space, then `pkg(::pkg)*::*` of letters and digits (`Character.isLetterOrDigit`, any script), `_` and `$`, listed as written, the wildcard dropped, each once: `import\ta::*;` is no import (`expected 'Diagram'`), `import a.b::*;` is `malformed import 'a.b::*'` placed after its `;` | the raw grammar scans its own imports, not as `sectionImports` reads a lexed section's |
| 48 | an m2 view (`TypeView`, `AssociationView`, `PropertyView`, `GeneralizationView`) at the platform's dialect whose attribute block does not open with `(` (`TypeView t x`) | accepted: the one character (or quoted string) in the block's place consumed | `skipBalanced` is a do-while; at lite's and the engine's dialects the view is `Unexpected token 'TypeView'` |
| 49 | a Diagram coordinate (`position: (1-2, 3)`, `(١٢, 3)`, `(1.2.3, 4)`); a DataQuality comparison's `expectedMatch: 'x';` | `java.lang.NumberFormatException`, unplaced: `For input string: "1-2"`, `For input string: "١٢"`, `multiple points`, `For input string: "'x'"` (`empty String` at the stream's end). **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `Unexpected token '1-2'` at the run's start, the engine's place (`[7:16]`), at its second point for `1.2.3` (`[7:19]`); `expectedMatch`'s `Unexpected token 'x'` at the token (`[8:18]`), at the end of the input for `<EOF>`. Register S1309. | `Raw.number` hands any run of `Character.isDigit` digits, signs, points and exponent letters, and `expectedMatch` any token, to `Double.parseDouble` unguarded, whose JDK 25 reader words a second point `multiple points` (the relational `-` of row 26 reads the same way: `- ..` is `multiple points`) |
| 50 | a MongoDB `jsonSchema` value of a JSON kind `schemaOf` casts otherwise (`{"properties": {"a": 1}}`, `{"required": [null]}`, `{"title": 1}`, a nested `"bsonType": null`) | `java.lang.ClassCastException: class java.lang.Long cannot be cast to class java.util.Map (java.lang.Long and java.util.Map are in module java.base of loader 'bootstrap')`, unplaced, a JSON `null` a bare `java.lang.Object`; a root `bsonType` that is not the string `object` (a number, `null`) `jsonSchema root must be an object` instead; an integer past a long `Long.valueOf`'s `NumberFormatException`. **Since 2026-11-09 (the user's ruling 4) split:** where legend-engine's reader fails, read from `MongoDBSchemaDeserializer`, a `ParseException` at the section's start (`[2:8]`): a node with no `bsonType` anywhere it visits (`{"properties": {"a": 1}}`, `{"title": 1}`, `{"required": [null]}`, `{"minLength": 99999999999999999999}`), `a jsonSchema node must be an object with a bsonType`; a property's `bsonType` not a string, the engine's `Type not supported in jsonSchema model yet: null`. Register S1310. **Since 2026-11-09 (the user's ruling 11), the rest too, deliberately stricter than legend-engine, which ignores the value or does not visit it (`{"bsonType": "object", "title": 1}` reads as a schema with no title):** under typed nodes, a `title` or `description` not a string (`a jsonSchema title must be a string`), a `required` element not a string (`a jsonSchema required element must be a string`), a `minLength` or `maxLength` not an integer (`a jsonSchema minLength must be an integer`), an integer past a long (`For input string: "..."`), each at the section's start, where the engine's reader answers the rest of this row. Register S1328. | the island is walked into Java's own `LinkedHashMap`, `ArrayList`, `String`, `Long` and `Boolean` values and read back by unchecked casts |
| 51 | a key written twice in a MongoDB `jsonSchema` object or a FileGeneration config map (`{"title": "a", "description": "d", "title": "b"}`, `m: { a: 'x'; b: 'y'; a: 'z'; }`) | one entry, in its first place, with its last value (`title` `b`; `{a: z, b: y}`); a FileGeneration property written twice is kept twice | `LinkedHashMap.put`; the properties are a list |
| 52 | a `"` left open at the stream's end where a MongoDB string or a ServiceStore parameter name goes (`jsonSchema: {"a": "`) | `java.lang.StringIndexOutOfBoundsException: Range [1, 0) out of bounds for length 1`, unplaced. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `Unexpected token '"'` at the quote, the engine's place (`[8:23]`). Register S1311. | the quotes are cut by `raw.substring(1, raw.length() - 1)`, and the lexer's open double-quoted token is the `"` alone |
| 53 | a persistence node's keys (`NontemporalSnapshot { auditing: None; zz: 1; zz: 2; bb: 1; bb: 2; }`) | the entries sorted by key (`String.compareTo`, stable), and the walker's checks run in that order: `Field 'bb' should be specified only once`, at the node's span start | `PPersistenceNode`'s compact constructor sorts its entries |
| 54 | a persistence entry's identifier value (`x: A.'é';`, `x: A.'Σ';`, `table: TableA;`) | a leaf node (`A.é`, its span its first token's and one column past) when its first unit is upper case and some unit lower case (`Character.isUpperCase` and `isLowerCase` per UTF-16 unit, any script), it holds no `::` and the key is not `table` or `targetName`; else a string (`A.Σ`, `TableA`) | the grammar tells a CamelCase keyword from a name by its letters' case |
| 55 | a persistence island open at the stream's end (`persister: Batch #{`; a platform's, a sink connection's, a service parameter's, an output target's) | `java.lang.ArrayIndexOutOfBoundsException: Index N out of bounds for length N` (N the token count), unplaced -- a cold JVM's message, which a warm one may drop (as row 29). **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `expected ISLAND_END but found EOF ('<EOF>')` at the end of the input, the engine's place, where its grammar admits the island (an output target's, a platform's, a sink connection's, a service parameter's, a test's data and assertions); `Unexpected token '#{'` at the `#{` where it does not (`persister: Batch #{` at `[7:20]`, a nested node's in the text's own coordinates). Register S1312. | each island arm reads `startLine(embStart)` before it expects the `}#` |
| 56 | a persistence test's `graphFetchPath:`, or a key-path list's `[#/a/b#,`, at the stream's end; a token there that is no path (`graphFetchPath: x;`) | `java.lang.IndexOutOfBoundsException: slice(N, N+1) out of bounds for count=N`, unplaced; `x` parsed as an expression, then `expected PATH_LITERAL but found VALID_STRING ('x')`. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `expected PATH_LITERAL but found EOF ('<EOF>')` at the end of the input, the engine's place (`[16:22]`). Register S1313. | `SpecParser.parse(tokens.slice(pos, pos + 1))` runs before the `PATH_LITERAL` is expected |
| 57 | a refusal inside a persistence island (`persister: Batch #{ sink: Relational #{ database: 'a\u12'; }#; }#`) | placed in the innermost island's own coordinates (`[1:19] malformed quoted name: ...`); its spans shifted by the offsets composed through the nesting | as row 33: the re-lex cursor (`OffsetCursor`) shifts spans, not errors |
| 58 | an AwsGlue platform without `dataProcessingUnits` (`AwsGlue #{\n    other: 1;\n  }#`, `#{ other: 1; }#`, `#{ }#`) | `Field 'dataProcessingUnits' is required` at the island's first content token (the island's column added on its first line), or at the `}#`'s line, column 1, when the island is empty; a platform's span starts the line after `#{` even when its content shares that line, and ends one past the `}#` | the cloud extension parses the island as its own source (ANTLR's EOF position when empty); the persistence walker's span quirk |
| 59 | a function activator's `function:` pointer (`a :: 'b c' :: f ( String [ 1 ] , Integer [ * ] ) : String [ 0..1 ]`) | `a :: 'b c' :: f(String[1],Integer[*]):String[0..1]`: the name its source text with `unquotePath` over it (spaces kept), the signature its tokens glued with no separator; in a DeephavenApp a `..` in the signature is `Unexpected token '..'` at it | the walkers render `ctx.getText()`; the Deephaven grammar's multiplicity wants `DOT DOT`, which the lexer never makes |
| 60 | a Deephaven `DECIMAL(4294967297, 4294967298)` | precision 1, scale 2 | `(int) c.consumeLong()`, Java's narrowing cast |
| 61 | a deployment configuration in an activator section | a `SnowflakeAppDeploymentConfiguration` parsed and dropped (no element, no index entry); a BigQuery, MemSql or HostedService one an element whose index entry is `null` | the engine's walkers register no path for them (`PmcdParser.parseOneAt`) |
| 62 | a ServiceStore path parameter marked `required = false` | `Path parameters cannot be optional` at the parameter's span start (its column in UTF-16 units) | built from the span, as rows 10, 12 and 13 |

Rows 63 and on are the emitter's (step 5), at the engine-JSON doors: a model or lambda the parser accepts and the
emitter refuses, or writes in a way worth naming.

| # | input | Java's answer, reproduced | why it is odd |
|---|---|---|---|
| 63 | a graph-fetch argument that is not a literal, a dotted enum, a variable or a collection of them (`#{a::B{c(f())}}#`, `c(1.5d)`, `c(a::E)`, `c($x.y)`, `c(%10:10)`, `c({x\|1})`, `c(@Integer)`, `c(~a)`, ...) | `java.lang.UnsupportedOperationException: ProtocolEmitter has no rule for graph-fetch argument AppliedFunction — probe, do not guess.` (the node's simple name: `CDecimal`, `PackageableElementPtr`, `AppliedProperty`, `CTime`, `LambdaFunction`, `Named`, `ColSpec`, ...). **Since 2026-11-09 (the user's ruling 4), at the two engine-JSON doors, a `ParseException`:** `a graph-fetch argument must be a literal, an enumeration value, a variable or a collection of them`, at the first token that cannot continue the literal, name or variable the argument starts with (the frozen `product(2015-10-16)`: `[3:20]`), at a prefix form's first token, at the section catch-all's place for a decimal or a sign before a literal; the parser's doors kept their records. The frozen question `00dc41c7` is a listed difference. Columns differ from the engine's where blanks follow the first primary and for `{x|1}`, whose span starts past the `{`; the line is the engine's. Register S1314. **Since 2026-11-09 (the user's ruling 13), the same error at the same place at the model door at the engine's dialect and at the dialect-less `lambda` door** (the frozen `00dc41c7` at `pmcd`/`LEGEND_ENGINE`, a listed difference); `pmcd` at lite's and the platform's dialects keeps its records. A quoted tree (`compileLegendValueSpecification('#{...}#')`) is a string to the engine and is read as before. Register S1336. **Since 2026-11-09 (the user's ruling 16), the same error at the same place at the expression doors `spec` and `block` at the engine's dialect**, lite's and the platform's dialects reading as they did; **and the refusal comes after a later syntax error of its section, as the engine reports them**: the engine parses a section whole before it walks it. On a refusal a door reads the section again past it (`doors::Dialect::LegendEngineSyntax`, `JavaError::syntax_first`), and a later error that reading meets is the answer, unless it is one the engine raises in its walk: the words of its walkers (`Field '...'`, `Unknown ...`), a section catch-all's, or anything inside an island or another mapping element's body, which that reading passes by. Inside a mapping element's body the body's own syntax error comes first too; the mapping's own syntax error comes before both. A later section's error, and the rest of the refusal's own island, stay behind the refusal. Where lite's words do not say which phase an error is the engine's, a later error of the walk it raises as a plain parse error still comes first. | the oracle's one model the parser accepts and the emitter refuses (document `00dc41c7...`) |
| 64 | a lone surrogate in a string (`'a\uD800b'`), a `\u007F`, a ` ` | written raw in the JSON, not escaped: the answer holds an unpaired UTF-16 unit, so it is not valid UTF-8 | `Json.escapeTo` escapes `"`, `\` and the controls below U+0020 only. The shim carries such an answer as a JSON string (`lite_front_engine`'s `U` form) |
| 65 | `::`, the root package, as a value (`let p = ::`, `^a::B(package = ::)`) | the JSON literal `null` where the element pointer goes; a key expression bound to it written with no `expression` | the engine's serializer gets a Java null there (`NON_NULL` drops the key) |
| 66 | a graph-fetch tree (`#{a::B{c}}#`) | each tree node's `_type` written twice (`{"_type":"rootGraphFetchTree","_type":"rootGraphFetchTree",...}`), and kept twice by the no-spans form (until the merge of main at `8d6bc27c5`; since then the no-spans form is `stripAll`'s, which re-parses it and writes it once, 2026-12-01) | the engine's Jackson writes the subtype id and the explicit property; `withoutSpans` cuts the text and never re-parses it |
| 67 | the no-spans form of an `equalTo`'s `expected`, a function or service test's `parameters[].value`, a legacy service test's `parametersValues[]` values, a persistence context's `serviceParameters[].value.primitiveType` | their spans kept (until the merge of main at `8d6bc27c5`; since then dropped, main's J35: the product's no-spans form is `stripAll`'s, legend-engine's kept spans the edge's, 2026-12-01) | the engine parses those values with a span context of its own, which records whatever it was asked (`keptByTheEngine`) |
| 68 | `letFunction(1, 2)`, `letFunction('a')`, `letFunction('a', 1, 2)` written as a call | `ProtocolEmitter has no rule for malformed letFunction (at 2). Add the emit rule — do not drop it.` (the argument count). **Kept 2026-11-09 (the user's ruling 12): legend-engine accepts these, so the raw answer stays.** | the parser accepts a call named `letFunction`; the emitter reads one as a `let` |
| 69 | a positional cast `^a::B($x)`; a wildcard relation column (`@(a:?)`, `@Relation<(a:?)>`, `@(?:Integer)`); a let bound to a time or a relation shape (`let y = %10:10:10`, `let y = @(a:Integer)`) | `ProtocolEmitter has no rule for value specification NewInstanceCast — add the emit rule, do not drop it.`; `... no rule for wildcard @Relation columns (wire shape unprobed) — probe, do not guess.`; `ProtocolEmitter has no let-value span rule for CTime — probe, do not guess.` (`RelationShape`). **Since 2026-11-09 (the user's ruling 12), at the two engine-JSON doors, a `ParseException` at the engine's place, for the two the engine refuses:** a positional cast is `a positional cast ^a::B(value) is not supported in Legend Engine` at the argument's first token, past a sign (`\|^a::B($x)` `[1:8]`, `-$x` at the `$`), and for a first literal past it, as the engine's grammar reads a literal as the type's variable values: the token after the `)` when the literal fills the group (`\|^a::B(1)` `[2:1]`, the line under the text; in a function the `}`), else the token after the literal (`1 + 2` at the `+`; `'a'+'b'` a column before the engine's); register S1331. **Since 2026-11-09 (the user's ruling 16), every door at the engine's dialect refuses a second argument where the engine's grammar stops**, a `ParseException` in the same words: literals, signed or not, are the type's variable values, so past the group's `)` when literals fill it (`^a::B(1, 2)` at `spec` `[1:12]`, the `;` its reader writes after the text; at `lambda` `[2:1]`, the line under the text; in a function the `}`), else at the first token that is no literal (`^a::B(1, $x)` `[1:10]`, `^a::B(1,)` at the `)`); anything else at the first argument's first token (`^a::B($x, $y)` `[1:7]`). A string before a `+` is a key's `+=` to the engine, so the place is past the `+` (`^a::B('a'+'b')` `[1:11]`, a column before it until this date). Lite's and the platform's dialects keep the parser's `expected ')' ...` at the comma. A wildcard column is `Unexpected token '?'` at the `?` (`@(a:?)` `[1:6]`), `Unexpected token '<'` at the `<` of a spelled `@Relation<(a:?)>`; register S1332. **The two `let` forms are kept: legend-engine accepts them, so the raw answer stays.** The record doors read all four as they did. **Since 2026-11-09 (ruling 18, S1341) the positional cast and the wildcard columns are refused by the record doors at the engine's dialect too (`pmcd`, `spec`, `block`, `lambda`), the same words at the same place; the `let` forms the engine accepts keep their raw answer at the JSON doors.** | constructs the engine's parser takes and the emitter has no wire shape for |
| 70 | an undeclared multiplicity parameter: in a property (`p: String[m];`) or a lambda's parameter; in a function's signature (`function a::f(x:String[m]):String[1]`) | `ProtocolEmitter has no rule for a multiplicity PARAMETER — add the emit rule.`; a function's `no mangle rule for a multiplicity parameter`, raised after its body is written (a refusal in the body wins). **Since 2026-11-09 (the user's ruling 12), at the two engine-JSON doors, a `ParseException`:** `the multiplicity parameter 'm' is not supported in Legend Engine` at the section's start, the engine's section catch-all's place (`[1:1]`, a `###X` section's `[6:2]`, its words `An exception of type 'NullPointerException' occurred, please notify developer`); a lambda, which has no section and where the engine raises the raw exception, at the name's token (`x:String[m]\|1` `[1:10]`). Register S1333. **Since 2026-11-09 (ruling 18, S1341) refused by the record doors at the engine's dialect too, at the same place.** | the engine's dialect refuses declared type and multiplicity parameters, not a bare name in brackets |
| 71 | a `DeephavenApp` with `activationConfiguration: a::K;` | `UnsupportedOperationException: activationConfiguration wire for DeephavenApp is unprobed`. **Since 2026-11-09 (the user's ruling 12), at the `document` door, a `ParseException`:** `Unexpected token 'activationConfiguration'` at the key, the engine's place (`[7:3]`). Register S1334. **Since 2026-11-09 (ruling 18, S1341) refused by the record doors at the engine's dialect too, at the same place.** | only the Snowflake, MemSql and BigQuery activators have a configuration's wire |
| 72 | an AggregationAware mapping whose Pure `~mainMapping` has a local property (`+loc: String[1]: $src.x`) | `java.lang.NullPointerException` with no message. **Since 2026-11-09 (the user's ruling 11), at the `document` door, a `ParseException`, deliberately stricter than legend-engine, which reads the mapping:** `the local property 'loc' is not supported in an AggregationAware mapping's Pure ~mainMapping` at the property's name (`[25:8]`). Register S1329. | the main mapping's property mappings are copied onto the aggregation-aware node, and each one's owner class is `requireNonNull`ed; a local property has none |
| 73 | a persistence node kind, leaf or key the emitter's tables do not name (`persister: Foo {..}`, `zeta: Omega;`, `deduplication: Weird;` in a graph-fetch output, `temporality: Strange;` in a target, `platform: Default #{ x: 1; }#`) | `java.lang.IllegalStateException: unprobed persistence node: persister:Foo`, with ` (graphFetch)` or ` (target)` where it applies. **Since 2026-11-09 (the user's ruling 4) split:** a kind, leaf or key the tables do not name (`persister: Foo`, `deduplication: Weird;`, `temporality: Strange;`, `x { keys: [] }`) is `Unexpected token 'Foo'` at the node's span, the nearest enclosing span for the nodes the walker writes none for; a test assertion's kind `Unknown test assertion type: X`, the engine's words. Register S1315. **Since 2026-11-09 (the user's ruling 11), at the `document` door, deliberately stricter than legend-engine, which reads a default platform:** a `platform: Default #{ x: 1; }#` is `Persistence platform 'Default' must not have a body` at the word (`[5:13]`). Register S1330. **Since 2026-11-09 (the user's ruling 16), at the model door at the engine's dialect and at the `document` door, a platform's island is read as the engine's walker reads it**, which cuts the text's last two characters before it looks at the kind (its rule has left the `}#` out already). One character (`Default #{ }#`, `Default #{\n}#`, `Foo #{a}#`) is its `substring` failing: `Persistence platform 'Default' must not have a one-character body` at the section's start, the catch-all's place. An `AwsGlue`'s cut text must be `(dataProcessingUnits: <integer>;)*`: refused where its parser stops, in the engine's place (`AwsGlue #{ dataProcessingUnits: 1; }#`, whose `;` the cut took, `[5:45]`; a word or a string at the value `[5:45]`; `foo: 1;` at the key; a text the cut left empty, `AwsGlue #{}#`, `must have a non-empty body` at the word). A `;` left off over lines is `Unexpected token` a column before the cut's end (`[34:0]` for the frozen question `1680d307`, a listed difference at `pmcd`/`LEGEND_ENGINE` and `document`). `Foo` and a bare `AwsGlue;` were refused already and no ruling names their place: a token after the engine's, on its line. Register S1340. Lite's and the platform's dialects read the island as they did. **Since 2026-11-09 (ruling 18, S1341) the model door at the engine's dialect refuses what the emitter's tables refuse, at the same place, and a key the engine's persistence lexer does not name at the key; `platform: Default #{ x: 1; }#`, which the engine accepts, stays refused at the `document` door alone (S1330).** | the grammar's walker is generic; the emitter writes only the kinds it was probed for |
| 74 | a persistence assertion entry that is not a node or a string (`EqualToJson #{ expected: [a, b]; }#`) | `UnsupportedOperationException: TailEmitter has no wire rule for persistence assertion entry 'expected' (Strings) — probe, do not guess.` (`PathValue`, `NodeList`, `PathList`, `Pointer`). **Since 2026-11-09 (the user's ruling 15), at the `document` door, a `ParseException`, the raw answer no input's:** the engine's grammar for the island is `expected: <identifier> #{ ... }#;` and nothing after it, so every entry that reached the raw answer is `Unexpected token '['` and its kin at the first token that grammar stops at: the value's first token for `expected: ['a']`, `[a, b]`, `[]`, `#/a::B/c#`, `[#/a::B/c#]`, `[{x: 1;}]` (`[32:27]` in a test's usual layout); the key for `database: a::D;`, `binding: a::B;` and any other key; the next key after a well-formed `expected`; the `{` of a body written with braces. The record doors read the entries as they did. Register S1337. **Since 2026-11-09 (ruling 18, S1341) refused by the record doors at the engine's dialect too, at the same place.** | as 73 |
| 75 | a persistence scalar written unquoted (`x: true;`, `x: 12;`) | the bare JSON literal when it is `true`, `false` or all `Character.isDigit` units; else a string | the emitter tells a literal from a name by its text |
| 76 | a DataQuality `context: fromMappingAndRuntime(a::M)` or `fromDataSpace(a::DS)` with no second argument; `context: fromSomewhere(a::B)`; `strategy: SHA256` | `java.lang.NullPointerException` with no message; `IllegalStateException: unmapped DataQuality context kind: fromSomewhere`; `IllegalStateException: unmapped comparison strategy: SHA256`. **Since 2026-11-09 (the user's ruling 4), a `ParseException`:** `Unexpected token ')'` just past the first argument, `Unexpected token 'fromSomewhere'` at the word, the engine's places (`[4:38]`, `[4:12]`), at the two engine-JSON doors; `strategy: SHA256` at the parser, at the engine's dialect alone, whose record has no place for the emitter to refuse at (`[7:13]`). Register S1316. **Since 2026-11-09 (ruling 18, S1341) the context refusals are the model door's at the engine's dialect too, at the same place.** **Since 2026-11-11 (ruling 26, S1371) a data space context's name that is a path (`fromDataSpace(a::DS, a::x)`), which the engine's `contextName: STRING` refuses, is refused at the engine's dialect at the path (`Unexpected token 'a'`), its place.** | the grammar takes any context call and strategy name; the emitter maps a fixed set |
| 77 | a ServiceStore primitive type (`response: 'ΑΣ'`) | its `_type` the name through `toLowerCase(Locale.ROOT)`, the full mapping: `ας` (a final sigma), a lone surrogate kept | Java's locale-free full case mapping |
| 78 | a DataSpace executable with both `query:` and `executable:` | written as a template executable, the `executable` dropped | the emitter picks the shape by the query's presence |
| 79 | a Redshift specification; a Snowflake specification or `SnowflakePublic` auth synthesized by `mode: local`; a GCP workload identity federation with an AWS IdP | Redshift's without `sourceInformation` (the record holds none); Snowflake's and `snowflakePublic`'s span key dropped when the span is null; `"additionalGcpScopes":[]` always written | each the engine's own wire, probed |
| 80 | a GraphQL float (`#GQL{query { a(x: 1e400) }}#`, `1.5e10`) and string (`"a\"b"`) | the float spelled by `Double.toString`: `Infinity` as a bare token (not JSON), `1.5E10`; the string's escapes kept as written, so `"a\\\"b"` | the island's values are written from the parsed text without re-encoding |
| 81 | a path literal's dated segment whose argument is a variable (`#/a::B/c($x)#`) | `ProtocolEmitter has no rule for dated path segment with a non-%latest argument (at c). Add the emit rule — do not drop it.`; a literal, an enum, a collection or `%latest` there is written (`#/a::B/c(1)#`, `c('a')`, `c(a::E.X)`, `c([1, 2])`). **Since 2026-11-09 (the user's ruling 12), at the two engine-JSON doors, where the engine refuses the argument, a `ParseException`:** `this argument of a dated path segment is not supported in Legend Engine` at the token its grammar stops at, a first line's column shifted by the literal's own column and length as the engine's island writes it (`\|#/a::B/c($x)#` `[1:23]`; a variable and a prefix at their first character, a word or `true` at the token after it, a decimal `1.5d` at its start, a `+2` or `-2` that is no argument at its sign). Register S1335. **Where the engine accepts the argument and the emitter has no wire for it (a float, signed or not, `1.5`, `.5`, `1.5f`, `-1`, `[-1]`, and an enum with blanks around its point, `E . X`) the raw answer stays.** **Since 2026-11-09 (the user's ruling 16), every door at the engine's dialect (`spec`, `block`, `lambda`, `lambdaJson`, `pmcd`, `document`) refuses every argument the engine's grammar stops at**, in the words and places above: a qualified enum at its `::` (`c(a::E.X)` `[1:27]`), an empty argument at the comma or the bracket after it (`c(1,)` `[1:24]`, `c(,1)` `[1:22]`, `c(1,,2)`, `c([1,])`, `c([,1])`), a time at its token (`c(%10:10)` `[1:26]`, in a collection too), `E.X.Y` at its second point, `E.` at what follows the point, `1.` at its point, `%x` at the token; the first refused argument wins, before the arguments are read as expressions. Lite's and the platform's dialects read them as they did. Register S1339. | the parser marks the segment and keeps the path; the emitter writes the argument kinds it has spans for |

Rows 82 to 87 are raw exceptions no row named, found 2026-11-09 by the census of every Rust site and by mutating the
oracle's texts (ruling 4: a site with no row is in scope). The middle column is what Java and Rust answered before that
date; each is a placed refusal since.

| # | input | Java's answer until 2026-11-09 | why it is odd |
|---|---|---|---|
| 82 | a FileGeneration configuration's integer past a long (`x: 99999999999999999999;`) | `java.lang.NumberFormatException`, unplaced. **Since 2026-11-09, a `ParseException`:** the JDK's words at the section's start, the engine's section catch-all's answer (`[2:8]`). Register S1317 | `Long.parseLong` unguarded |
| 83 | `#{` as the last token of the input | `java.lang.IndexOutOfBoundsException: lexRange(from, to) outside the source`, unplaced. **Since 2026-11-09, a `ParseException`:** `Graph fetch tree must not be empty` at the `#{` (the engine: `Unexpected token` at the end of the input). Register S1318 | the graph-fetch tree's slice ends before it starts |
| 84 | `#/` as the last token of the input | `java.lang.StringIndexOutOfBoundsException: Range [2, 1) out of bounds for length 2`, unplaced. **Since 2026-11-09, a `ParseException`:** `Unexpected token '#/'` at the literal, the engine's place (`[3:3]`). Register S1319 | a path literal's `#` cut with no closing one |
| 85 | a mapping test's `assert` or `data` string left open by the end of the input (`assert: '`) | a `StringIndexOutOfBoundsException` from `raw.substring(1, raw.length() - 1)`, a panic in the Rust that replaced it. **Since 2026-11-09, a `ParseException`:** `Unexpected token '''` at the quote, the engine's place (`[8:15]`). Register S1320 | as row 52, with a single quote |
| 86 | a `'''` literal the lexer leaves open (`'''hello''`, `'''\nDo` at the end of the input) | `java.lang.StringIndexOutOfBoundsException: Range [34, 31) ...`, unplaced. **Since 2026-11-09, a `ParseException`:** `unterminated ''' literal` at its third quote, the engine's place (`[3:21]`). Register S1321 | the literal's closing delimiter is cut without being there |
| 87 | schema algebra as a type argument (`List<Pers-on>`) | `java.lang.UnsupportedOperationException: ProtocolEmitter has no rule for type expression SchemaAlgebra`, unplaced. **Since 2026-11-09, at the two engine-JSON doors, a `ParseException`:** `Unexpected token '<'` at the bracket, the engine's place (`[3:14]`). Register S1322 **Since 2026-11-09 (ruling 18, S1341) refused at the `<` by every door at the engine's dialect, a supertype's arguments included; a unit name's `<` likewise.** | the grammar's lite extension has no engine wire |

## The token entries (2026-12-21; the coordinator's call 3 on the parser gate)

`SpecParser`'s four entries over a caller's `TokenStream` (`parse(TokenStream)`, `parseCodeBlock(TokenStream[,
spanSourceId])`, `parseInstanceData`; `lite_front::probes::token_entry` under the swap) answer a refusal as the text
door answers it: PLACED, the `ParseException` `SpecParser.parse(String)` gives for the same text, at the place in the
stream's source (a function body's slice: `[3:3]`). Until this date the overlay rethrew such a refusal as an
`IllegalArgumentException`. So every row of the table above where main's expression parser lets a raw JDK exception
out is a crash-to-error difference AT THE TOKEN ENTRIES TOO. LISTED HERE: no question of the front oracle carries a
token stream, so `deliberate-differences.tsv` cannot hold them.

Measured 2026-12-21 on main's jars (flag unset; `SpecParser.parse(Lexer.tokenize(text), level)`, `parseCodeBlock`,
`parseInstanceData`, each at the three dialects) against `probes::token_entry`, 17 texts drawn from the expression
grammar's refusal sites, 153 calls, every one main's raw exception against the overlay's placed `ParseException`:

| row | texts | main's token entries (every dialect) |
|---|---|---|
| 3 | `%2024-02-30T10:00+0500`, `%2023-02-29T10:30+0100` | `java.time.DateTimeException` |
| 6 | `@Varchar(99999999999999999999)` | `java.lang.NumberFormatException` |
| 8 | `1.5ed`, `1.5e+d`, `1.5ef`, `1.5e`, `1.5e99999999999d`, `1.ed`, `1.e+`, `1.e` | `java.lang.NumberFormatException` |
| 9 | `'x\u12'::f()`, `'''\u12'''` | `java.lang.IllegalArgumentException` |
| 83 | `#{` | `java.lang.IndexOutOfBoundsException` |
| 84 | `#/` | `java.lang.StringIndexOutOfBoundsException` |
| 86 | `'''` then a line break and `Do`; `'''` alone | `java.lang.StringIndexOutOfBoundsException` |

In the same measure, 20 more texts of the table's rows (among them `1e999`, rows 4, 5, 10, 11, 63 to 65, 68, 69 and
81's examples, `1 +   `, `[1, 2`): both sides answer, or both raise a `ParseException` with the same place and words
-- no answer against an error either way. Where both refuse, the entry keeps main's cursor's place (`1 +   `:
`[1:4]`, the last token's end), which the text door moved (`[1:7]`). That the 17 are every such text is INFERRED from
the refusal sites of `spec_parser.rs` and `cursor.rs`; the answers over a whole stream are held on every `spec` and
`block` question of both stores (`token_spec`, `token_block` and their suite cases in
`tests/front_parser_differential.rs`).

No caller of main's recovers from a `ParseException` around a token entry into an answer (every `catch` of the class
in main's Java outside tests, 2026-12-21: `QuotedSpecParser` wraps the text doors; spec's `PreludeGenerator` rethrows
it as an `IllegalStateException`; `LiteV1Api` only words an error's response by the class), so no text main crashes
on becomes one a caller reads on. Held by `ParserShadowMembersTest` (`//core_rust:parser_error_tests`, the 17 texts at
the four entries and main's `ElementParser` over a function holding the date) and
`probes::tests::a_token_entry_places_every_refusal_of_what_main_crashes_on_as_the_text_door_does`. The token-entry
differential (`--//core_rust:swap=//core_rust:parser_token_probe`) answers with main's twin, so those cases of
`ParserShadowMembersTest` fail under it by construction and it reports each as an error-only difference.

## A known difference from main through the Java hand-off: an answer too large (owner-ruled 2026-12-22)

**Class: `behaviour-through-the-hand-off`. NOT an error-only difference: main ANSWERS these texts.** It is listed here
under its own heading, apart from every row above (which are refusals on both sides, or a crash made a refusal), by
the owner's ruling of 2026-12-22 on the parser gate's item 4 (docs/rust-port/PARSER_FUZZ.md, "6"; ruling 1 of round
4).

- **What.** The Rust parser's answer crosses to Java as ONE string (`com.legend.ffi.Lite.take`:
  `MemorySegment.getString`), and a Java `String` has a largest size. A text whose answer is larger is REFUSED by the
  door, through the hand-off only: a `com.legend.parser.ParseException`, `[1:1] answer too large: the text's answer
  is more than the <limit> bytes its caller takes`. Main's Java parser has no such answer to carry and answers the
  text. NATIVE Rust (`lite_front::doors`, the benchmark, any Rust caller) answers it too: the refusal is `lite-ffi`'s.
- **Before the ruling** the same texts were a raw `java.lang.IllegalArgumentException` "String too large" from
  `getString` (measured, round 2: `1<1<...` x 5,000,000 at `spec`), or -- an answer holding a character above U+00FF
  -- a raw `java.lang.OutOfMemoryError` "UTF16 String size is .., should be less than 1073741823" (measured in round 4
  at the base `531d61613f`: `'€'<1<1...` x 2,462,160 at `spec`).
- **The class and the place.** `ParseException`, because it is the class every caller of a parser door already takes
  as "this text is refused, at this place" (main's callers recover from that class and no other), and the hand-off's
  `E` answer carries it like any refusal of the text. Line 1, column 1 -- the start of the whole text -- because no
  token of the text is at fault: the refusal is of the text as a whole, a `ParseException` states a place as one line
  and column, and the start of the whole text's extent is the place `JavaError::placed` already gives a refusal that
  no token holds.
- **The two limits** (read in the sources of the JDK the build runs, 25.0.4; `rust/lite-ffi/src/lib.rs`
  `ANSWER_MAX`, `WIDE_ANSWER_MAX`), on the bytes of the whole answer as the hand-off folds it (`OK\n`, the door's
  prefix, the records):
  - **2,147,483,639 bytes** (`Integer.MAX_VALUE - 8`, `ArraysSupport.SOFT_MAX_ARRAY_LENGTH`: past it
    `StringSupport.requireWithinStringSize` throws) for any answer;
  - **1,073,741,822 bytes** for an answer that holds a character above U+00FF: such a `String` is UTF-16, and
    `new String(bytes, UTF_8)` sizes it by the bytes it decodes (`StringUTF16.newBytesFor(length)`, refused from
    `Integer.MAX_VALUE >> 1`). The record codec writes a BMP character raw and a surrogate as an escape, so there
    this is a character of U+0100..U+FFFF outside the surrogates; the engine-JSON doors write every character raw.
- **Where it is decided.** In `lite-ffi`, on the answer's text as Rust holds it, BEFORE any copy across (the door's
  prefix, the fold, the C string, Java's `byte[]`): `held`, and before each door's prefixing copy. A deep answer is
  cut short a step after it passes the limit (`lite_front::codec::capped`: a capped writer looks at its length every
  64 MB of stack it goes down, never on its hot path; `bcff3977ac`). Measured at the tip `dcd5e018e4`
  (docs/rust-port/PARSER_FUZZ.md, "6"): under a cap of 200,000 bytes the chains of 1,200,000 to 8,000,000 links are
  cut by the writer itself; through the JVM on a 512 MB heap a chain of 20,000,000 links -- main's measured ceiling
  at every door -- is the placed refusal in 9.5 s. That its writer stopped a step past the limit and did not write
  the 8.8 GB is inferred from the code and that probe, not read off the run. An answer that is large and not deep
  is written once, in Rust, and refused on its length. No streamed reader (the ruling).
- **The measured threshold** (measured 2026-12-22 at `167590e3ad`, `port-scratch/stageG/g5/large/runs/t1.thr.txt`,
  and again at the tip `dcd5e018e4`, `port-scratch/stageG/g5/large2/runs/t2.thr.txt`: the same six rows to the link
  and the byte; `1<1<1...`, the chain of item 4, through `lite-ffi`'s exports with the JVM's own limits; text bytes
  are UTF-8; the last text answered / the first refused):

  | door | text | last answered: links / text bytes / answer bytes | first refused: links / text bytes | limit, bytes |
  |---|---|---|---|---|
  | `spec` | `1<1<1...` | 4,919,234 / 9,838,469 / 2,147,483,212 | 4,919,235 / 9,838,471 | 2,147,483,639 |
  | `lambda` | `1<1<1...` | 4,919,234 / 9,838,469 / 2,147,483,323 | 4,919,235 / 9,838,471 | 2,147,483,639 |
  | `block` | `1<1<1...` | 4,919,234 / 9,838,469 / 2,147,483,214 | 4,919,235 / 9,838,471 | 2,147,483,639 |
  | `pmcd` (the model door) | the chain as a function's body | 4,919,232 / 9,838,493 / 2,147,483,223 | 4,919,233 / 9,838,495 | 2,147,483,639 |
  | `sections` | the chain as a function's body | 4,919,232 / 9,838,493 / 2,147,483,242 | 4,919,233 / 9,838,495 | 2,147,483,639 |
  | `spec`, a wide answer | `'€'<1<1...` | 2,462,159 / 4,924,323 / 1,073,741,455 | 2,462,160 / 4,924,325 | 1,073,741,822 |

  A link of `<1` is 2 bytes of text and 437 bytes of records, at every door. So the hand-off refuses a `<` chain from
  4,919,235 links (a 9.84 MB text; 4,919,233 inside a function), and from 2,462,160 links (4.92 MB) when the text
  holds one character above U+00FF. Other shapes have other bytes a link and so other thresholds, NOT measured: the
  `.` chain of round 2 (`$x.b.b...`) answered 5,000,000 links through the hand-off there, so its threshold is above
  that. The engine-JSON doors (`lambdaJson`, `document`) are not in the table: over a chain they answer the stack's
  placed refusal from about 984,375 links, far below 2 GiB of JSON (and main's Java overflows there from 12,500); the
  size's refusal at those doors is held by the tests under a lowered limit only.
- **Main's measured ceiling** (round 2, main's jars of `e4a93cf2cd`, the JVM's default heap of 16 GB, a default
  thread; `port-scratch/stageG/g5/deep/java/heap-main.txt`, `ceil-main.txt`; not run again): `<`, `.`, `+` and `&&`
  chains answer to **20,000,000** links at `spec`, `lambda`, `block` and `pmcd` in the three dialects (the longest
  asked); `1<` at `spec` answers **40,000,000** (an 80 MB text) and is an `OutOfMemoryError` at 80,000,000. So
  between the threshold above and main's ceiling, main answers and the hand-off refuses.
- **Not in the oracle's reach**: no saved or suite question has an answer of a gigabyte (the largest is megabytes),
  so `deliberate-differences.tsv` gains no row and the three differentials do not move.
- **Held by**: `lite-ffi`'s unit tests (the limit exact to the byte at every parser export: at it the answer, one
  byte past it the refusal; the wide limit; an error and a probe past it), the mutation test at the C boundary (the
  chains under a lowered limit at every export in the lane; the real 5,000,000-link chain at the full size),
  `com.legend.parser.AnswerTooLargeRefusalTest` in `//core_rust:parser_error_tests` (every door of the shadows, the
  limit lowered through `Lite.answerLimit`; the real 10 MB text with `-Dlegend.lite.answerTooLarge=full`).

## What the rulings left (2026-11-09)

Rulings 4 and 11 to 13 named rows; the census of every Rust site that answers a `java.*` class found the sites each row
ties to. What still answers a JDK class on text input, each named by a ruling or by its absence:

- **Where the engine accepts and the rulings keep the answer** (ruling 12): rows 68 and 69's `let` forms, the arguments of
  row 81 the engine reads and the emitter has no wire for. **At the engine's dialect** (ruling 11 names lite's and the
  platform's alone): row 8's `1.ed`, `1.e+d`, `1.ef`, whose raw `NumberFormatException` stays.
- **Row 74**, ruled unchanged on the premise that nothing reaches it; inputs do, the row says which, and it is reported to
  the user.
- **The emitter's guards no text reaches** (the coverage paragraph above: what only the JSON readers make, what the
  parser refuses or drops at the engine's dialect, the `requireNonNull`s on fields the parser always fills): they are
  still Java's classes, for the records no door hands them yet. Since 2026-11-09 rows 69's cast and wildcards, 70, 71 and
  81's refused arguments join them: the emitter's raw refusal is the sign that makes an engine-JSON door read the text
  again (`doors::emitter_refusal`), and the door answers what that reading places.

One more stays on purpose: `probes.rs`'s `declaration_extents` raises an `IllegalStateException` on a native declaration
with no `;`, the prelude generator's own loud failure, never a user's parse (rulings 6 and 7). Every other parser site is
a refusal, or an `unreachable!`, `expect` or `assert!` naming why it cannot be reached. `//rust/lite-front:front_parser_differential_test` and
`front_engine_differential_test` fail on any raw JDK answer over the frozen questions, and the crate's
`doors::refusal_tests` pin each row's place and what the rulings left.

## What Java does that this does not reproduce

The emitter's callers over records that are not a text's (step 5): the `*Reader` round
trips (`ModelReader.read(json)` emitted again), `PureV1Api`'s connection export, `ProtocolEmitterTest` -- they stay on
Java's `ProtocolEmitter` until phase 3. `emitter::emit_element` and the arms only JSON-read records reach (`origin`,
`serializer`, `sdlcInfo`, a typed variable reference, a written `fControl` or `class`, a table pointer's written type)
are ported, but no door calls them, and no differential holds them.

The section grammars' SPI feed (`ElementwiseSectionGrammar.parse`, the Connection, Runtime and function-activator
grammars' own `parse(SectionSource, ElementSink)`, a `SliceCursor` over the re-lexed section emitting protocol JSON, and
the Diagram grammar's `parse` and dialect-less `parseRaw(src)`) is the overlay host's, which the model door never takes:
every built-in grammar is reached through the walk. Not ported, by design.

An overlay grammar (a `com.legend.spi.SectionGrammar` Java's `ServiceLoader` finds) is not called by Rust: the door
answers each overlay section's text and place (`model_parser::OverlaySection`), and the shim calls the grammar and
splices its `POpaqueElement`s, as Java's `OverlayElementSink` does (docs/rust-port/PHASE2.md §3). An overlay named as
a built-in or tail section never reaches the door's overlay path, as in Java's walk (Java would then cast it to the
built-in grammar's class and fail; no overlay does).

`SectionParse.lowerFirst` (a FileGeneration's kind, `Character.toLowerCase` on its first unit) lowers ASCII alone: its
caller's kind is an identifier token, whose first unit is always ASCII (a letter, a digit, `_`, a quoted name's `'`).

A column type's `toUpperCase(Locale.ROOT)` maps by Rust's Unicode tables, not the JDK's: they agree on every probe
(`'ınt'` is `INT`, `'straße'` `STRASSE`, `'ﬁxed'` `FIXED`, `'ǆx'` `ǄX`), and only a quoted type word reaches them (an
unquoted non-ASCII letter lexes as INVALID); a character the two Unicode versions map differently would differ.
