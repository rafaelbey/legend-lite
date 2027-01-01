# legend-engine 4.145.0's own mapping compile tests through lite's engine route

2026-12-19. Nothing here is recalled: every engine verdict is this run's, by the real compiler, and every legend-pure
verdict is legend-pure's own compiler's on the same text. The run measures `main` at `fa6a5faa`; what has been built
since is the last section.

**Why:** the compile check follows the code's edition (the design's amendment of 2026-12-18): legend-engine's edition
checks what legend-engine checks. Its own compile tests are the list of what it checks.

**The measure is a test since 2026-12-19, and wider:** `CompileParityTest` (`//parser-equivalence:parser_parity`)
runs legend-engine on every model its compile tests compile, in all 24 of its compile test classes, beside lite on
each push, and `docs/compile-parity-ledger.tsv` holds what differs, row for row. This page is the first run, by
hand, of the two mapping classes; [HOMEWORK.md](HOMEWORK.md) has the wider numbers, the causes the cases share and
each group's rule.

## What was run

- The tests: `TestRelationalCompilationFromGrammar.java` and `TestMappingCompilationFromGrammar.java` of `finos/legend-engine`, tag `legend-engine-4.145.0`, compiled unchanged against a recording stand-in for their base class (`engtests-harness/.../TestCompilationFromGrammar.java`), which writes down each `test(...)` call and compiles the model with the real engine exactly as the real base class does (parse, re-serialize where no error is expected, `Compiler.compile(..., DeploymentMode.TEST, ...)`). The two resource files two tests read (`localCrossStoreJoins.pure`, `localCrossStoreJoinsWMilestoning.pure`) come from the same tag.
- 154 test methods ran (152 declared in the two files: 77 + 75; 2 inherited `testDuplicatedElement`), making **340 `test(...)` calls** (cases). No method stopped early; none uses `partialCompilationTest`.
- The real engine agrees with every test on this build: 109 cases expect an error and get it, each message starting with the expected text; 231 expect a clean compile and get it (56 of those with warnings).
- Lite: `main` at `fa6a5faa`, Studio's compile route `EdgeBoundary.pureV1("/api/pure/v1/compilation/compile")`, each case sent twice: as text (`{"_type":"text","code":...}`) and as the PMCD JSON the engine's mapper writes (no source positions, no nulls). **The two forms gave the same verdict in all 338 cases sent both ways** (2 cases have no JSON: the engine's parser refuses the text). The route's verdict equals `Compiler.compileFailures(text, LEGEND_ENGINE, Edition.ENGINE)` in every case.
- For diagnosis only, each case also went through lite's check in its PURE and LITE modes (columns of `results.tsv`).

## Counts

| Class | Relational file | Mapping file | Total |
|---|---|---|---|
| both accept | 77 | 141 | 218 |
| both refuse | 22 | 26 | 48 |
| ENGINE REFUSES, LITE ACCEPTS | 22 | 39 | 61 |
| ENGINE ACCEPTS, LITE REFUSES | 7 | 3 | 10 |
| ENGINE ACCEPTS, LITE CRASHES (HTTP 500) | 3 | 0 | 3 |
| all cases | 131 | 209 | 340 |

Lite never fails to parse a model the engine parses. Lite returned HTTP 500 for 3 cases (below).

## Engine refuses, lite accepts: the checks lite's engine mode is missing (61 cases, 38 test methods)

59 of the 61 are accepted by lite in all three modes; the two its LITE mode refuses are marked.

### A. Unknown stereotype or tag on a store element (database, schema, table, column, view) (6 cases, 6 tests)

- case 20, `Relational.testColumnStereotype` call 2. Engine: `COMPILATION error at [12:49-53]: Can't find stereotype 'type3' in profile 'meta::pure::profiles::storeType'`. Lite: 200 OK
- case 25, `Relational.testDatabaseStereotype` call 2. Engine: `COMPILATION error at [8:44-48]: Can't find stereotype 'type3' in profile 'meta::pure::profiles::storeType'`. Lite: 200 OK
- case 105, `Relational.testSchemaStereotype` call 2. Engine: `COMPILATION error at [10:44-48]: Can't find stereotype 'type3' in profile 'meta::pure::profiles::storeType'`. Lite: 200 OK
- case 119, `Relational.testTableStereotype` call 2. Engine: `COMPILATION error at [10:43-47]: Can't find stereotype 'type3' in profile 'meta::pure::profiles::storeType'`. Lite: 200 OK
- case 121, `Relational.testTaggedValues` call 2. Engine: `COMPILATION error at [10:37-43]: Can't find tag 'unknown' in profile 'meta::pure::profiles::doc'`. Lite: 200 OK
- case 129, `Relational.testViewStereotype` call 2. Engine: `COMPILATION error at [15:42-46]: Can't find stereotype 'type3' in profile 'meta::pure::profiles::storeType'`. Lite: 200 OK

### B. Milestoning column that is not on the table (6 cases, 1 tests)

- case 58, `Relational.testMissingColumnOnMilestoning` call 1. Engine: `COMPILATION error at [4:47-108]: Milestone column 'dummyIn' not found on table definition`. Lite: 200 OK
- case 59, `Relational.testMissingColumnOnMilestoning` call 2. Engine: `COMPILATION error at [4:47-108]: Milestone column 'dummyOut' not found on table definition`. Lite: 200 OK
- case 60, `Relational.testMissingColumnOnMilestoning` call 3. Engine: `COMPILATION error at [4:56-94]: Milestone column 'dummyIn' not found on table definition`. Lite: 200 OK
- case 61, `Relational.testMissingColumnOnMilestoning` call 4. Engine: `COMPILATION error at [4:56-94]: Milestone column 'dummyOut' not found on table definition`. Lite: 200 OK
- case 62, `Relational.testMissingColumnOnMilestoning` call 5. Engine: `COMPILATION error at [4:56-80]: Milestone column 'dummy' not found on table definition`. Lite: 200 OK
- case 63, `Relational.testMissingColumnOnMilestoning` call 6. Engine: `COMPILATION error at [4:58-89]: Milestone column 'dummy' not found on table definition`. Lite: 200 OK

### C. A relation declared twice in a schema (2 cases, 1 tests)

- case 116, `Relational.testTableReferencesWithDuplicatedSchemaNames` call 2. Engine: `COMPILATION error at [34:44-56]: The relation 'Firm' has been found 2 times in the schema 'mySchema' of the database 'store::relational::db1'`. Lite: 200 OK
- case 117, `Relational.testTableReferencesWithDuplicatedSchemaNames` call 3. Engine: `COMPILATION error at [19:22-34]: The relation 'Firm' has been found 2 times in the schema 'mySchema' of the database 'store::relational::db'`. Lite: 200 OK

### D. Runtime: two connections against one store (2 cases, 2 tests)

- case 46, `Relational.testForMultipleRelationalConnections` call 1. Engine: `COMPILATION error at [89:1-107:1]: Found 2 connections against store [dbInc] under a single runtime.`. Lite: 200 OK
- case 47, `Relational.testForRelationalRuntimeErrors` call 1. Engine: `COMPILATION error at [90:1-107:1]: Found 2 connections against store [dbInc] under a single runtime.`. Lite: 200 OK

### E. Join type given on the first join of a property mapping (1 cases, 1 tests)

- case 49, `Relational.testInnerJoinReferenceInRelationalMapping` call 2. Engine: `COMPILATION error at [55:14-90]: Do not support specifying join type for the first join in the classMapping.`. Lite: 200 OK

### F. Association or embedded mapping naming a property that does not exist (2 cases, 1 tests)

- case 37, `Relational.testFaultyRelationalMapping` call 4. Engine: `COMPILATION error at [107:10-35]: Can't find property 'missingAssociationProperty' in association 'model::Employment'`. Lite: 200 OK
- case 41, `Relational.testFaultyRelationalMapping` call 8. Engine: `COMPILATION error at [92:31-100]: Can't find property 'missingEmbeddedProperty' in [Person, Any]`. Lite: 200 OK (lite's LITE mode refuses: `TypeInferenceException: in function 'model::myRelationalMapping$class$model::Firm': class 'model::Person' has no property 'missingEmbeddedProperty'`)

### G. Binding transformer rules (primitive property; class outside the binding's model unit) (2 cases, 1 tests)

- case 94, `Relational.testRelationalPropertyMappingWithBindingTransformer` call 1. Engine: `COMPILATION error at [46:8-68]: Binding transformer can be used with complex properties only. Property 'age' return type is 'Integer'`. Lite: 200 OK
- case 95, `Relational.testRelationalPropertyMappingWithBindingTransformer` call 2. Engine: `COMPILATION error at [47:12-73]: Class: simple::Person should be included in modelUnit for binding: simple::TestBinding`. Lite: 200 OK (lite's LITE mode refuses: `TypeInferenceException: in function 'simple::simpleRelationalMappingInc$class$simple::Person': property 'manager' of 'simple::Person': expected simple::Person, `)

### H. Mapping tests inside a mapping (legacy tests and test suites): unknown store, class or element in the test; an empty suite; two assertions (7 cases, 5 tests)

- case 123, `Relational.testTestMappingError` call 1. Engine: `COMPILATION error at [99:9-242]: The store 'test::DB' can't be found.`. Lite: 200 OK
- case 132, `Mapping.mappingTestFaultyGraphFetch` call 1. Engine: `COMPILATION error at [15:81-92]: Can't find class 'ClassNotHere'`. Lite: 200 OK
- case 133, `Mapping.mappingTestFaultyGraphFetch` call 2. Engine: `COMPILATION error at [16:66-77]: Can't find class 'ClassNotHere'`. Lite: 200 OK
- case 134, `Mapping.mappingTestFaultyLambda` call 1. Engine: `COMPILATION error at [9:18-38]: Can't find the packageable element 'model::domain::Target'`. Lite: 200 OK
- case 137, `Mapping.mappingTestObjectInputData` call 3. Engine: `COMPILATION error at [13:10-73]: Can't find class 'model::domain::Source'`. Lite: 200 OK
- case 281, `Mapping.testMappingTestSuite` call 2. Engine: `COMPILATION error at [30:5-35:5]: TestSuites should have at least 1 test`. Lite: 200 OK
- case 282, `Mapping.testMappingTestSuite` call 3. Engine: `COMPILATION error at [35:9-71:9]: Mapping Tests can only have one assertion`. Lite: 200 OK

### I1. M2M (Pure) class mapping with no ~src: property value type or multiplicity (lite types nothing in such a set) (5 cases, 3 tests)

- case 142, `Mapping.testCollection2CompileMappingError` call 1. Engine: `COMPILATION error at [7:19-28]: Error in class mapping 'a::mapping' for property 'lastName' - Multiplicity error: [1] doesn't subsume [2]`. Lite: 200 OK
- case 143, `Mapping.testCollectionCompileMappingError` call 1. Engine: `COMPILATION error at [7:19-24]: Error in class mapping 'a::mapping' for property 'lastName' - Type error: 'Integer' is not in the class hierarchy of 'String'`. Lite: 200 OK
- case 144, `Mapping.testCompileMapping` call 1. Engine: `COMPILATION error at [7:28]: Error in class mapping 'a::mapping' for property 'lastName' - Type error: 'Integer' is not in the class hierarchy of 'String'`. Lite: 200 OK
- case 145, `Mapping.testCompileMapping` call 2. Engine: `COMPILATION error at [8:24]: Error in class mapping 'a::mapping' for property 'lastName' - Type error: 'Integer' is not in the class hierarchy of 'String'`. Lite: 200 OK
- case 146, `Mapping.testCompileMapping` call 3. Engine: `COMPILATION error at [6:44]: Error in class mapping 'a::mapping' for property 'lastName' - Type error: 'Integer' is not in the class hierarchy of 'String'`. Lite: 200 OK

### I2. M2M property through an enumeration mapping: the value's type against the enumeration mapping's source values (3 cases, 3 tests)

- case 263, `Mapping.testEnumMappingEnumError` call 1. Engine: `COMPILATION error at [7:41-43]: Error in class mapping 'a::mapping' for property 'incType' - Type error: 'String' is not in the class hierarchy of 'test::Other'`. Lite: 200 OK
- case 264, `Mapping.testEnumMappingEnumError2` call 1. Engine: `COMPILATION error at [7:55-58]: Error in class mapping 'a::mapping' for property 'incType' - Type error: 'test::IncType' is not in the class hierarchy of 'test::Other'`. Lite: 200 OK
- case 265, `Mapping.testEnumMappingError` call 1. Engine: `COMPILATION error at [7:41-43]: Error in class mapping 'a::mapping' for property 'incType' - Type error: 'String' is not in the class hierarchy of 'Integer'`. Lite: 200 OK

### I3. M2M class-typed property: the value's class against the target set's ~src class (4 cases, 2 tests)

- case 148, `Mapping.testCompileSrcTypeMappingError` call 1. Engine: `COMPILATION error at [8:25-28]: Error in class mapping 'a::mapping' for property 'employees' - Type error: 'test::SrcPerson' is not in the class hierarchy of 'test::OtherPerson'`. Lite: 200 OK
- case 311, `Mapping.testOperationWithSubtype` call 3. Engine: `COMPILATION error at [53:50-64]: Error in class mapping 'example::UnionOnSubTypeinclude' for property 'employees' - Type error: 'example::_S_Person' is not in the class hierarchy of 'example::_S_Cat'`. Lite: 200 OK
- case 312, `Mapping.testOperationWithSubtype` call 4. Engine: `COMPILATION error at [53:50-64]: Error in class mapping 'example::UnionOnSubType' for property 'employees' - Type error: 'example::_S_Person' is not in the class hierarchy of 'example::_S_Cat'`. Lite: 200 OK
- case 315, `Mapping.testOperationWithSubtype` call 7. Engine: `COMPILATION error at [56:50-64]: Error in class mapping 'example::UnionOnSubTypeinclude' for property 'employees' - Type error: 'example::_S_Person' is not in the class hierarchy of 'example::_S_Cat'`. Lite: 200 OK

### J. Root count of a class's sets across included mappings (2 sets, 0 roots) (1 cases, 1 tests)

- case 138, `Mapping.testClassMappingsRootsCount` call 1. Engine: `COMPILATION error at [23:1-34:1]: Class 'test::A' is mapped by 2 set implementations and has 0 roots. There should be exactly one root set implementation for the class, and it should be marked with a '*'`. Lite: 200 OK

### K1. Duplicate enumeration mapping ids (in a mapping and across its includes) (5 cases, 1 tests)

- case 256, `Mapping.testDuplicatedEnumerationMappingIds` call 1. Engine: `COMPILATION error at [18:1-29:1]: Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M3'`. Lite: 200 OK
- case 257, `Mapping.testDuplicatedEnumerationMappingIds` call 2. Engine: `COMPILATION error at [18:1-29:1]: Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M3'`. Lite: 200 OK
- case 258, `Mapping.testDuplicatedEnumerationMappingIds` call 3. Engine: `COMPILATION error at [18:1-29:1]: Duplicated enumeration mappings found with ID '2' in mapping 'test::M3'`. Lite: 200 OK
- case 259, `Mapping.testDuplicatedEnumerationMappingIds` call 4. Engine: `COMPILATION error at [19:1-29:1]: Duplicated enumeration mappings found with ID '1' in mapping 'test::M3'`. Lite: 200 OK
- case 260, `Mapping.testDuplicatedEnumerationMappingIds` call 5. Engine: `COMPILATION error at [19:1-30:1]: Duplicated enumeration mappings found with ID '1' in mapping 'test::M3'`. Lite: 200 OK

### K2. Enumeration mapping mixing source value types (3 cases, 1 tests)

- case 268, `Mapping.testEnumerationMappingMixedSourceValueType` call 1. Engine: `COMPILATION error at [5:4-10:4]: Only one type of source value (integer, string or an enum) is allowed for enumeration mapping`. Lite: 200 OK
- case 269, `Mapping.testEnumerationMappingMixedSourceValueType` call 2. Engine: `COMPILATION error at [5:4-10:4]: Only one type of source value (integer, string or an enum) is allowed for enumeration mapping`. Lite: 200 OK
- case 270, `Mapping.testEnumerationMappingMixedSourceValueType` call 3. Engine: `COMPILATION error at [5:4-10:4]: Only one type of source value (integer, string or an enum) is allowed for enumeration mapping`. Lite: 200 OK

### K3. M2M property naming an enumeration mapping that this mapping cannot see (1 cases, 1 tests)

- case 277, `Mapping.testMappingIncludes` call 2. Engine: `COMPILATION error at [46:5-55]: Can't find enumeration mapping 'model_IncType2'`. Lite: 200 OK

### L. XStore association naming a class mapping id that does not exist (2 cases, 1 tests)

- case 156, `Mapping.testCrossStoreMappingWithLocalProperties` call 1. Engine: `COMPILATION error at [36:7-46]: Can't find class mapping 'p1' in mapping 'test::crossPropertyMappingWithLocalProperties'`. Lite: 200 OK
- case 157, `Mapping.testCrossStoreMappingWithLocalProperties` call 2. Engine: `COMPILATION error at [36:7-46]: Can't find class mapping 'f1' in mapping 'test::crossPropertyMappingWithLocalProperties'`. Lite: 200 OK

### M. M2M expression reading a milestoned property without its date (1 cases, 1 tests)

- case 286, `Mapping.testMilestonedNestedProperty` call 1. Engine: `COMPILATION error at [24:1-31:1]: Error in 'reporting::mapping::referenceDataMapping': The property 'employer' is milestoned with stereotypes: [ businesstemporal ] and requires date parameters: [ businessDate ]`. Lite: 200 OK

### N. ModelJoin association mapping rules (Boolean result; lambda parameters paired with the association's ends) (4 cases, 2 tests)

- case 290, `Mapping.testModelJoinAssociationMapping` call 3. Engine: `COMPILATION error at [36:71-89]: ModelJoin property mapping function should return 'Boolean[1]'`. Lite: 200 OK
- case 292, `Mapping.testModelJoinAssociationMapping` call 5. Engine: `COMPILATION error at [36:12-30]: Cannot pair ModelJoin lambda parameters 'a' and 'b' with association properties 'employer' and 'employees'. Either type the parameters explicitly (e.g. {a:Firm[1], b:Person[1] | ...}) or rename the parameters to match the association property names ('employer' and 'employees').`. Lite: 200 OK
- case 293, `Mapping.testModelJoinAssociationMapping` call 6. Engine: `COMPILATION error at [36:44-62]: ModelJoin lambda parameter types do not match association property types: expected one parameter of type 'Firm' and one of type 'Person', got 'a:test::Person' and 'b:test::Person'`. Lite: 200 OK
- case 303, `Mapping.testModelJoinSelfAssociation` call 2. Engine: `COMPILATION error at [26:48-69]: Self-association ModelJoin requires lambda parameter names to match the association property names ('manager' and 'reports'), got 'a' and 'b'`. Lite: 200 OK

### O. Relation function mapping rules (function with arguments; unknown function; not a Relation; unknown primary key column) (4 cases, 4 tests)

- case 322, `Mapping.testRelationFunctionMappingWithArguments` call 1. Engine: `COMPILATION error at [32:1-35:1]: Relation mapping function expecting arguments is not supported!`. Lite: 200 OK
- case 324, `Mapping.testRelationFunctionMappingWithInvalidFunctionPointer` call 1. Engine: `COMPILATION error at [34:3-39:3]: Can't find the packageable element 'my::someRelationFunction__Relation_1_'`. Lite: 200 OK
- case 329, `Mapping.testRelationFunctionMappingWithNonRelationFunction` call 2. Engine: `COMPILATION error at [32:1-35:1]: Relation mapping function should return a Relation! Found a Any instead.`. Lite: 200 OK
- case 330, `Mapping.testRelationFunctionMappingWithUnknownPrimaryKeyColumn` call 1. Engine: `COMPILATION error at [34:3-40:3]: Primary key column 'FOO' declared in class mapping 'person' (mapping 'my::testMapping') is not part of the columns returned by the relation function. Available columns: [FIRSTNAME, AGE, FIRMID, CITY]. Use `~primaryKey: [col1, col2, ...]` referencing only columns from the relation function's outp`. Lite: 200 OK

Probes beside the tests, on both compilers, to see what group I is: a Pure set WITH `~src` whose primitive property gets a wrong type or multiplicity is refused by both (probes 1 to 3); a Pure set with NO `~src` is not typed by lite at all, in any mode (probe 4: `lastName : 'a' + 1 + $src.nothing` compiles in lite); an enumeration-mapped property is not checked against the enumeration mapping's source values even with `~src` (probe 5: the engine refuses, lite accepts).

## Engine accepts, lite refuses or crashes: valid models lite turns away (13 cases, 11 test methods)

### Feature lite lacks: the engine dynafunction 'array_size' (array lambdas over semi-structured columns) (3 cases)

- case 1, `Relational.testArrayFilterLambdaOverExtractedArray` call 1. Lite (400): `engine dynafunction 'array_size' is not supported by this platform yet (DynaFn.ARRAY_SIZE; the engine's dialects that register it: docs/engine-dynafunctions.tsv)`.
- case 2, `Relational.testArrayFilterLambdaOverSemiStructuredColumn` call 1. Lite (400): `engine dynafunction 'array_size' is not supported by this platform yet (DynaFn.ARRAY_SIZE; the engine's dialects that register it: docs/engine-dynafunctions.tsv)`.
- case 3, `Relational.testArrayFilterLambdaOverSemiStructuredWithoutArraySuffix` call 1. Lite (400): `engine dynafunction 'array_size' is not supported by this platform yet (DynaFn.ARRAY_SIZE; the engine's dialects that register it: docs/engine-dynafunctions.tsv)`.

### Lite stricter: an association mapping's join chain that does not start at the source set's table (the engine accepts with a warning) (1 cases)

- case 7, `Relational.testAssociationAndComplexPropertyCompilerErrors` call 2. Lite (400): `[91:1] Mapping error: the join 'OtherFirm_PersonFirm' does not join the table 'firmTable', which its chain has reached; PM='employees', mapping=model::myRelationalMapping`. Engine warning: `COMPILATION warning at [107:20-89]: Mapping error: model::myRelationalMapping the join OtherFirm_PersonFirm does not contain the source table [dbInc]firmTable`.

### LITE CRASHES (HTTP 500, IllegalArgumentException): a view with one column name mapped twice (the engine accepts with a warning) (3 cases)

- case 26, `Relational.testDuplicateColumnMappingInView` call 1. Lite (500): `IllegalArgumentException: duplicate column 'ENTITY_ID' in relation type`. Engine warning: `COMPILATION warning at [25:5-30:5]: Duplicate column mapping definitions [ENTITY_ID] in view: LegalEntity_View`.
- case 124, `Relational.testTwoViewsWithDuplicateColumnMappings` call 1. Lite (500): `IllegalArgumentException: duplicate column 'ENTITY_ID' in relation type`. Engine warning: `COMPILATION warning at [14:5-20:5]: Duplicate column mapping definitions [ENTITY_ID, name] in view: LegalEntity_View1`.
- case 130, `Relational.testViewWithMultipleDuplicateColumnMappings` call 1. Lite (500): `IllegalArgumentException: duplicate column 'ENTITY_ID' in relation type`. Engine warning: `COMPILATION warning at [13:5-20:5]: Duplicate column mapping definitions [ENTITY_ID, name] in view: LegalEntity_View`.

### Lite refuses: a view's ~filter taken from another database, reading a table that is not among the view's own (1 cases)

- case 44, `Relational.testFilterFromNonIncludedDatabase` call 1. Lite (400): `ColumnRef references table 'myTable' not in scope; available=[tradeEventTable]`.

### Lite bug: a quoted table name containing dots is not found (1 cases)

- case 89, `Relational.testRelationalMappingForTableNameInQuotesWithDots` call 1. Lite (400): `[15:1] Can't find table 'tableNameInQuotes.With.Dots'`.

### Feature lite lacks: a Binding on a relation function mapping's property (a Variant column read as a class) (1 cases)

- case 126, `Relational.testValidRelationFunctionMappingWithBinding` call 1. Lite (400): `in function 'my::testMapping$class$my::Person': property 'firm' of 'my::Person': expected my::Firm, got meta::pure::metamodel::variant::Variant (value: AppliedProperty[receiver=Variable[name=rf_row, type=null, multiplicity=null, pos=null], property=FIRM_DETAIL`.

### Feature lite lacks: unit types (a Measure's unit as a property type) (3 cases)

- case 306, `Mapping.testModelToModelMappingWithUnitTypeProperties` call 1. Lite (400): `[6:2] Unknown type: 'test::Mass~Kilogram' is not a known primitive, class, or enum`.
- case 307, `Mapping.testModelToModelMappingWithUnitTypeProperties` call 2. Lite (400): `[6:2] Unknown type: 'test::Mass~Kilogram' is not a known primitive, class, or enum`.
- case 308, `Mapping.testModelToModelMappingWithUnitTypeProperties` call 3. Lite (400): `[6:2] Unknown type: 'test::Mass~Kilogram' is not a known primitive, class, or enum`.

### Found by the probes of PR #372 and of the PR stacked on it, not among the 340 cases (5 models; each as on `main`, legend-engine run on each)

- An Operation union that names a ServiceStore set, which the model does not keep. Lite (400): `Can't find class
  mapping 'firm' in mapping 'p::M'`.
- The set lite adds for a class a runtime binds through a JSON connection takes the class's default id; where a set
  the model keeps has that id, lite (400): `Duplicated class mappings found with ID 'p_Firm' in mapping 'p::M'`. Three
  models: an included mapping's unnamed set of the class; another class's set named `p_Firm`; a runtime that lists
  a mapping and its include, binding a class neither maps. **All three compile since 2026-12-24:** lite adds no set
  for a JSON connection; the reader takes the class's data from the runtime.
- A line of a relational set naming a milestoned class's property by its edge point (`deskAllVersions`, the name
  legend-pure generates for all its versions). Lite (400): `PropertyMapping 'deskAllVersions' references property
  not declared on class 'model::Person'`. Inside an embedded mapping, on an association mapping's line and in an
  AggregationAware view's set, the edge point compiles.

## Both refuse (48 cases); 9 where lite's message names a different cause

- case 4, `Relational.testArrayFilterLambdaRejectsNonSemiStructuredColumn` call 1: lite refuses for 'array_size' (not supported), not for the engine's reason. Engine: `COMPILATION error at [13:19-97]: An array lambda operates on semi-structured data, but column 'NAME' is not declared SEMISTRUCTURED`. Lite: `engine dynafunction 'array_size' is not supported by this platform yet (DynaFn.ARRAY_SIZE; the engine's dialects that register it: docs/engine-dynafunctions.tsv)`
- case 5, `Relational.testArrayFilterLambdaRejectsScalarExtraction` call 1: lite refuses for 'array_size' (not supported), not for the engine's reason. Engine: `COMPILATION error at [13:19-147]: An array lambda needs a collection: extract it with an array type such as 'INTEGER[]', or as 'SEMISTRUCTURED' when the shape is not known; found 'INTEGER'`. Lite: `engine dynafunction 'array_size' is not supported by this platform yet (DynaFn.ARRAY_SIZE; the engine's dialects that register it: docs/engine-dynafunctions.tsv)`
- case 73, `Relational.testRelationFunctionMappingWithInvalidBinding` call 1: lite refuses the Binding itself (Variant read as a class), not the unknown Binding. Engine: `COMPILATION error at [47:6-48]: Can't find the packageable element 'my::FooBinding'`. Lite: `in function 'my::testMapping$class$my::Person': property 'firm' of 'my::Person': expected my::Firm, got meta::pure::metamodel::variant::Variant (value: AppliedProperty[receiver=Variable[name=rf_row, type=null, multiplici`
- case 158, `Mapping.testCrossStoreMappingWithLocalProperties` call 3: lite reports a typing error inside the XStore expression; the engine that it does not return Boolean[1]. Engine: `COMPILATION error at [36:36-45]: XStore property mapping function should return 'Boolean[1]'`. Lite: `in function 'test::crossPropertyMappingWithLocalProperties$assoc$test::Firm_Person': no overload of 'meta::pure::functions::string::plus' structurally matches the argument types (ExprType[type=ClassType[fqn=meta::pure::m`
- case 159, `Mapping.testCrossStoreMappingWithLocalProperties` call 4: lite reports a multiplicity error; the engine that the XStore expression does not return Boolean[1]. Engine: `COMPILATION error at [36:23-34]: XStore property mapping function should return 'Boolean[1]'`. Lite: `in function 'test::crossPropertyMappingWithLocalProperties$assoc$test::Firm_Person': multiplicity [2] is not compatible with result [1]`
- case 274, `Mapping.testFaultyPureInstanceClassMapping` call 3: lite reports the property's type (String for ui::Dog); the engine the unknown class mapping id. Engine: `COMPILATION error at [20:5-18]: Can't find class mapping 'ui_Dog'`. Lite: `in function 'ui::a$class$ui::Person': property 'dog' of 'ui::Person': expected ui::Dog, got String (value: AppliedProperty[receiver=Variable[name=src, type=null, multiplicity=null, pos=SourceInfo[sourceId=, startLine=20,`
- case 278, `Mapping.testMappingIncludes` call 3: lite refuses every M2M binding routed to a non-root set (unsupported); the engine the unknown set id. Engine: `COMPILATION error at [46:5-38]: Can't find class mapping 'model_Person_1'`. Lite: `[41:1] M2M set-routed binding 'employees[model_Person_1]' targets a non-root set of 'model::Person'; per-set routing on the M2M side is a roadmap feature (root-routing would produce wrong rows); mapping=model::mapping1`
- case 287, `Mapping.testMissingClassMappingId` call 1: lite refuses every M2M binding routed to a non-root set (unsupported); the engine the unknown set id. Engine: `COMPILATION error at [19:5-28]: Can't find class mapping 'imMissing'`. Lite: `[13:1] M2M set-routed binding 'dog[imMissing]' targets a non-root set of 'ui::Dog'; per-set routing on the M2M side is a roadmap feature (root-routing would produce wrong rows); mapping=ui::a`
- case 328, `Mapping.testRelationFunctionMappingWithNonRelationFunction` call 1: lite reports the column read on an Integer; the engine that the function does not return a Relation. Engine: `COMPILATION error at [32:1-35:1]: Relation mapping function should return a Relation! Found a Integer instead.`. Lite: `in function 'my::testMapping$class$my::Person': cannot access 'FIRSTNAME' on Integer`

The other 39 name the same fault in other words (lite gives the element's line where the engine gives the reference's span). `testDuplicatedClassMappingIds` calls 2 to 5: the engine words a duplicated set id as a root-count error; lite says "Duplicated class mappings found with ID".

## Warnings

The engine accepts 56 cases with warnings (defects). Lite accepts 52 of them and reports none of the warnings (`"defects":[]` every time), and refuses or crashes on the other 4 (above). The warning kinds lite does not report: an association mapping's join that does not contain the source table or does not reach the target table; a set id that is not a subtype of the property's type; unknown source or target set id in an association mapping; a join expected / a data-type property mapped to a join / a class property mapped to a column; a set id not found in the mapping; an enumeration property with no enumeration mapping; duplicate filter names, join names, column definitions in a table; `sqlNull()` in a join condition; XStore with mapping ids (discouraged).

## legend-pure's verdict on the 74 cases where lite and legend-engine disagree

`pure-verdicts.tsv`: legend-pure 5.99.0's own compiler (`harness/PureProbe.java.txt`) on each case's text. Many of the
tests are written in legend-engine's grammar, which legend-pure's parsers do not all read (a `###Connection`, a
`###Runtime`, a mapping test suite, a stereotype on a table): those rows say `PureParserException`, and say nothing of
the rule. Where legend-pure reads the text:

| group | legend-engine | legend-pure |
|---|---|---|
| B, a milestoning column not on the table | refuses | refuses ("Column: dummyIn not found in Table: personTable") |
| C, a relation twice in a schema | refuses both cases | refuses the schema written twice ("More than one Schema found with the name"); compiles the one reached through an include |
| I1, a Pure set with no `~src`: a value's type or multiplicity | refuses | refuses |
| I2, a value against an enumeration mapping's source type | refuses | compiles |
| I3, a value's class against the target set's `~src` class | refuses | refuses one (case 148), compiles three (the subtype union cases) |
| J, two sets and no root | refuses | refuses, in nearly the same words |
| K1, an enumeration mapping id twice | refuses | refuses ("Duplicate mapping found with id") |
| K2, mixed source value kinds | refuses | refuses ("Only one source Type is allowed") |
| L, an XStore line of an unknown set | refuses | refuses ("Unable to find source class mapping (id:p1)") |
| M, a milestoned property read without its date | refuses | refuses, in the same words |
| N, ModelJoin rules | refuses | refuses (its own words) |
| O, relation function mapping rules | refuses | refuses three; the fourth is not in its grammar |
| A (a database's stereotype) | refuses | refuses; a column's it compiles |

## What has been built since (kept current by the pull requests that build it)

- PR #371 (merged 2026-12-19): `orElse` is declared, so a model whose derived properties call it compiles (not one of
  these tests: the benchmark model's own finding of the same day).
- PR #372 (branch `claude/engine-mode-checks`): J (the root count), K1, K2, K3 (an M2M property naming an enumeration
  mapping its mapping cannot see) and L, each the model's error on every edition, in legend-engine's words. J and L
  read the sets as the mapping writes them (`LegacyMappingDefinition.writtenSets`), never the model's working list,
  which skips sets and adds its own: a merge Operation's set is often the root, and an XStore line may name a
  ServiceStore set by its id (the real engine on such a model, 2026-12-19: compiles; with an unknown id, "Can't find
  class mapping 'nope' in mapping 'p::M'").

- The PR stacked on #372 (branch `claude/engine-mode-checks-2`): E (a join type on a property's first join) and F
  (an association mapping's line, and a line inside an embedded mapping, naming a property that is not there), each
  in legend-engine's sentence; three more of the 61 cases are refused after it (0037, 0041, 0049). The rules hold
  wherever legend-engine holds them (run on it, 2026-12-19: a function's argument, a local property, a line inside
  an embedded mapping, an AggregationAware mapping's main set and its views; not an association mapping's line). A
  line of a set naming a property its class does not have says the same sentence, legend-engine's (lite's own
  until then), its supertypes listed in legend-pure's resolution order. A milestoned class's property may be named
  by its edge point where it could be before. Every answer it moves:
  [BEFORE_AFTER_RELATIONAL.md](BEFORE_AFTER_RELATIONAL.md). Not built, each as on `main`: an XStore mapping's line
  naming no end of its association is refused in lite's own sentence; a join type on an association mapping's
  first join compiles in legend-pure's edition too, where legend-pure's grammar reads none there (legend-engine
  compiles it). Found by its audits, and for the crashes' fix, not built here: lite's walks up a class hierarchy
  fail inside (an IllegalStateException) on a supertype the model does not hold. A class that extends `Any` by name
  is valid Pure and compiles while nothing climbs from it; on `main` it fails where it is mapped and a line's check
  climbs. After this PR it also fails where a mapping line names, by its edge point, a property whose class extends
  `Any` by name and has no set: a model that compiled before (the second audit's should-fix). A class that extends
  a class the model does not have fails the same way where its mapping is checked. The fix is the knowledge layer's:
  its walks treat `Any` as the top every class has.

**Found by the audits of PR #372, and closed in it.** One cause ran through all three: the model's list of a
mapping's sets is not the list the mapping writes, and each rule chose a list.
- A class mapping id shared by a set the model keeps and one it does not (`*p::Firm[per]: ServiceStore` beside
  `*p::Person[per]: Relational`) compiled on `main`, where legend-engine refuses it ("Duplicated class mappings found
  with ID 'per' in mapping 'p::M'"). Upstream's rule is asked of the written sets
  (`MappingClosures.Closure.duplicateWrittenId`).
- The set lite adds for a runtime's JSON connection is no set of the mapping to upstream, and takes no part in that
  rule: a class's unnamed ServiceStore set beside it compiles, as on `main` and on legend-engine (the third audit's
  model). The index's own rule, that the sets the model holds have distinct ids, is as on `main`
  (`duplicateIds`).
- Where lite's index cannot hold a mapping (two roots, or an id twice, among the sets it keeps), the builder refused
  first, in its own words or with numbers counted from its own list. It asks upstream's two rules of the written
  sets, the root count and then the id (`ModelBuilder.classMappingRoots`, the rule's one implementation), so the
  sentence is legend-engine's on every such model run.

**Found the same way, not built, each as on `main`:**
- Two kinds of valid model lite turns away, listed with the others above ("Found by the probes of PR #372"): an
  Operation union that names a ServiceStore set (accepting it needs lite's own refusal where a query reads that
  union), and a set the model keeps having the id of the set lite adds for a JSON connection.
- A relational set that names no database (legend-pure's older shape, which lite's reader skips) compiles where it
  is its class's root or beside its class's root, and legend-engine refuses the shape ("Can't resolve from 'null'
  path").

**Every answer PR #372 moves, from a run of both builds:** [BEFORE_AFTER.md](BEFORE_AFTER.md). Twelve of the 61 cases
above that legend-engine refuses and lite accepted are refused after it (0138, 0156, 0157, 0256 to 0260, 0268 to
0270, 0277).

## Files

- `results.tsv`: one row a case (the engine's verdict, message and warnings; lite's route answer for text and for JSON;
  lite's check in each mode; the class and group).
- `pure-verdicts.tsv`: legend-pure's verdict on the 74 cases where the two disagree.
- `BEFORE_AFTER.md`: `main` against PR #372's head on the 340 cases and 56 models of the rules about a mapping's sets,
  with legend-engine's own answer for each of the 56 (`harness/LiteDiff.java.txt`).
- `BEFORE_AFTER_RELATIONAL.md`: PR #372's head against the PR stacked on it, on the 340 cases, those 56 models and 35
  of the relational rules, with legend-engine's own answer for each (`harness/EngineJsonBench.java.txt` asks it).
- `harness/`: the recording stand-in for the tests' base class (`TestCompilationFromGrammar.java.txt`), the runners
  (`RunEngineTests`, `EngineProbe`, `PureProbe`, `LiteProbe`, `LiteEditions`, each a `.java.txt`), `classify.py` and
  `report.py`. The tests themselves are legend-engine's, read from its tag `legend-engine-4.145.0`
  (`legend-engine-xts-relationalStore/.../TestRelationalCompilationFromGrammar.java` and
  `legend-engine-core/.../TestMappingCompilationFromGrammar.java`); each case's model is in the tests' own text.
