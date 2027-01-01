// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.error.CompileKind;
import com.legend.error.ModelException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE MAPPING RULES BOTH UPSTREAM COMPILERS HOLD, which lite let through until 2026-12-19: legend-engine's own compile
 * tests ({@code TestMappingCompilationFromGrammar} at the pin, 4.145.0), run through the real engine, legend-pure and
 * lite (2026-12-19, 340 cases; {@code docs/records/normalizer-on-demand-2026-12-16/probes/engine-compile-tests}),
 * named the ones lite's compile missed. Each model here is that test's text (a model that compiles, and the swap that
 * breaks it), and each sentence the engine's, which the real engine gave for it on that run:
 * <ul>
 *   <li>{@code testClassMappingsRootsCount}: several sets of a class and not exactly one root;</li>
 *   <li>{@code testDuplicatedEnumerationMappingIds}: an enumeration mapping id taken twice across a mapping's
 *       includes;</li>
 *   <li>{@code testEnumerationMappingMixedSourceValueType}: an enumeration mapping's source values of more than one
 *       kind;</li>
 *   <li>{@code testCrossStoreMappingWithLocalProperties}: an XStore line naming a set its mapping does not have;</li>
 *   <li>{@code testMappingIncludes}: an M2M property naming an enumeration mapping its mapping cannot see.</li>
 * </ul>
 * They are the model's errors, raised when the mapping is built, used or not, on every edition.
 */
class EngineMappingRulesTest {

    private static ModelException refused(String model) {
        return assertThrows(ModelException.class, () -> Compiler.compileModel(model));
    }

    /** {@code model} with each of {@code swaps}' first texts replaced by its second: every first text is in it. */
    private static String with(String model, String... swaps) {
        String text = model;
        for (int i = 0; i < swaps.length; i += 2) {
            assertTrue(text.contains(swaps[i]), "the model has no " + swaps[i]);
            text = text.replace(swaps[i], swaps[i + 1]);
        }
        return text;
    }

    // ---- several sets of a class, and its roots (testClassMappingsRootsCount)

    /** The test's call 3: two sets of {@code test::A} in {@code test::M3}, the first its root. */
    private static final String ROOTS = """
            Class test::A  {
              prop1: String[1];
            }

            Class test::S_A {
              prop1: String[1];
            }

            ###Mapping
            Mapping test::M1 (
               *test::A[1]: Pure {
                  ~src test::S_A
                  prop1: $src.prop1
               }
            )
            Mapping test::M2 (
               *test::A[2]: Pure {
                  ~src test::S_A
                  prop1: $src.prop1
               }
            )

            Mapping test::M3 (
               include test::M1
               include test::M2
               *test::A: Pure {
                  ~src test::S_A
                  prop1: $src.prop1
               }
               test::A[f]: Pure {
                  ~src test::S_A
                  prop1: $src.prop1
               }
            )
            """;

    @Test
    @DisplayName("two sets of a class and no root: refused, in upstream's words")
    void twoSetsAndNoRootAreRefused() {
        ModelException e = refused(with(ROOTS, "   *test::A: Pure {", "   test::A: Pure {"));
        assertEquals(CompileKind.CLASS_MAPPING_ROOTS, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("'test::A' is mapped by 2 set implementations and has 0 roots. There"
                + " should be exactly one root set implementation for the class, and it should be marked with a '*'"),
                e.getMessage());
        assertEquals("test::M3", e.element());
    }

    @Test
    @DisplayName("two sets of a class and two roots: refused, in upstream's words")
    void twoSetsAndTwoRootsAreRefused() {
        ModelException e = refused(with(ROOTS, "   test::A[f]: Pure {", "   *test::A[f]: Pure {"));
        assertEquals(CompileKind.CLASS_MAPPING_ROOTS, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("'test::A' is mapped by 2 set implementations and has 2 roots."),
                e.getMessage());
    }

    @Test
    @DisplayName("two sets with one root compile, and M1's sole set starred or not")
    void oneRootCompiles() {
        assertNotNull(Compiler.compileModel(ROOTS));
        assertNotNull(Compiler.compileModel(with(ROOTS, "   *test::A[1]: Pure {", "   test::A[1]: Pure {")));
    }

    /** The stress corpus's merge surface ({@code core/src/test/resources/stress/74-surface-last.pure}), which
     *  legend-engine compiles: two relational sets and the starred merge Operation, three sets and one root. */
    private static final String MERGE = """
            Class surface::MergeTgt { k: String[1]; a: String[0..1]; b: String[0..1]; }
            ###Relational
            Database surface::LastDB
            (
               Table MG_A ( K VARCHAR(64) PRIMARY KEY, A VARCHAR(64), B VARCHAR(64) )
               Table MG_B ( K VARCHAR(64) PRIMARY KEY, A VARCHAR(64), B VARCHAR(64) )
            )
            ###Mapping
            Mapping surface::LastSurface
            (
               surface::MergeTgt[mgA]: Relational
               {
                  ~mainTable [surface::LastDB]MG_A
                  k: [surface::LastDB]MG_A.K,
                  a: [surface::LastDB]MG_A.A
               }
               surface::MergeTgt[mgB]: Relational
               {
                  ~mainTable [surface::LastDB]MG_B
                  k: [surface::LastDB]MG_B.K,
                  b: [surface::LastDB]MG_B.B
               }
               *surface::MergeTgt[mgRoot]: Operation
               {
                  meta::pure::router::operations::merge_OperationSetImplementation_1__SetImplementation_MANY_
                  (
                     [mgA, mgB],
                     {s1: surface::MergeTgt[1], s2: surface::MergeTgt[1] | $s1.k == $s2.k}
                  )
               }
            )
            """;

    @Test
    @DisplayName("a class whose root is a merge Operation's set compiles, and the set is counted")
    void aMergeOperationIsARootOfItsClass() {
        assertNotNull(Compiler.compileModel(MERGE));
        // and unstarred it is three sets and no root
        ModelException e = refused(with(MERGE, "*surface::MergeTgt[mgRoot]", "surface::MergeTgt[mgRoot]"));
        assertEquals(CompileKind.CLASS_MAPPING_ROOTS, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("'surface::MergeTgt' is mapped by 3 set implementations and has 0"
                + " roots."), e.getMessage());
        // the numbers are the written sets' wherever the refusal is raised: the two relational sets starred beside
        // the unstarred merge Operation are three sets and two roots (the builder refuses the two roots it holds)
        ModelException two = refused(with(MERGE, "*surface::MergeTgt[mgRoot]", "surface::MergeTgt[mgRoot]",
                "   surface::MergeTgt[mgA]: Relational", "   *surface::MergeTgt[mgA]: Relational",
                "   surface::MergeTgt[mgB]: Relational", "   *surface::MergeTgt[mgB]: Relational"));
        assertEquals(CompileKind.CLASS_MAPPING_ROOTS, two.kind(), two.getMessage());
        assertTrue(two.getMessage().contains("'surface::MergeTgt' is mapped by 3 set implementations and has 2"
                + " roots."), two.getMessage());
        // a kept root and the starred merge Operation: two roots, of which the model keeps one
        ModelException both = refused(with(MERGE, "   surface::MergeTgt[mgA]: Relational",
                "   *surface::MergeTgt[mgA]: Relational"));
        assertEquals(CompileKind.CLASS_MAPPING_ROOTS, both.kind(), both.getMessage());
        assertTrue(both.getMessage().contains("'surface::MergeTgt' is mapped by 3 set implementations and has 2"
                + " roots."), both.getMessage());
    }

    @Test
    @DisplayName("a relational set that names no database is a set of its class, and its root where starred")
    void aSetTheReaderSkipsIsCounted() {
        // legend-pure's shape from before ~mainTable (dotted references and no database), which the reader skips
        // (ElementParserTest.mappingMissingMainTableSkipsTheClassMapping): beside a second, unstarred set of the
        // class it is two sets and one root, and the mapping is read; unstarred, two sets and no root
        String model = """
                Class model::Person { firstName: String[1]; }
                Class model::Src { firstName: String[1]; }
                ###Mapping
                Mapping my::M
                (
                  *model::Person: Relational { firstName: PERSON.FIRST_NAME }
                  model::Person[other]: Pure { ~src model::Src firstName: $src.firstName }
                )
                """;
        assertNotNull(Compiler.compileModel(model));
        ModelException e = refused(with(model, "  *model::Person: Relational", "  model::Person: Relational"));
        assertEquals(CompileKind.CLASS_MAPPING_ROOTS, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("'model::Person' is mapped by 2 set implementations and has 0 roots."),
                e.getMessage());
    }

    @Test
    @DisplayName("a module build walls the mapping whose class has no root, and no other")
    void aModuleBuildWallsTheMapping() {
        Compiler.BuiltModule module = Compiler.buildModule(Compiler.parseSources(List.of(new Compiler.ModelSource(
                "m.pure", with(ROOTS, "   *test::A: Pure {", "   test::A: Pure {")))).model());
        assertTrue(module.walls().containsKey("test::M3"), module.walls().toString());
        assertFalse(module.walls().containsKey("test::M1"), module.walls().toString());
        assertFalse(module.walls().containsKey("test::M2"), module.walls().toString());
    }

    // ---- enumeration mapping ids across a mapping's includes (testDuplicatedEnumerationMappingIds)

    /** The test's model with every id distinct: M3 includes M1 and M2, and its own two are 3 and 4. */
    private static final String ENUMERATION_IDS = """
            Enum test::B {
               a,b
            }
            ###Mapping
            Mapping test::M1 (
               test::B: EnumerationMapping 1 {
                  a : ['a'],
                  b : ['b']
               }
            )
            Mapping test::M2 (
               test::B: EnumerationMapping 2 {
                  a : 'a',
                  b : 'b'
               }
            )

            Mapping test::M3 (
               include test::M1
               include test::M2
               test::B: EnumerationMapping 3 {
                  a : ['a'],
                  b : ['b']
               }
               test::B: EnumerationMapping 4 {
                  a : ['a'],
                  b : ['b']
               }
            )
            """;

    private static void refusedForTheId(String id, String model) {
        ModelException e = refused(model);
        assertEquals(CompileKind.DUPLICATE_ENUMERATION_MAPPING_IDS, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Duplicated enumeration mappings found with ID '" + id
                + "' in mapping 'test::M3'"), e.getMessage());
        assertEquals("test::M3", e.element());
    }

    @Test
    @DisplayName("an enumeration mapping id taken twice, by name or by default, is refused")
    void anIdTwiceIsRefused() {
        // the test's call 1: M3's own two with no id, whose id is the enumeration's path, underscored
        refusedForTheId("test_B", with(ENUMERATION_IDS, "EnumerationMapping 3 {", "EnumerationMapping {",
                "EnumerationMapping 4 {", "EnumerationMapping {"));
        // call 2: M1's and M2's with no id, which M3 includes both
        refusedForTheId("test_B", with(ENUMERATION_IDS, "EnumerationMapping 1 {", "EnumerationMapping {",
                "EnumerationMapping 2 {", "EnumerationMapping {"));
    }

    @Test
    @DisplayName("an enumeration mapping id an included mapping holds, directly or through its own include, is refused")
    void anIdOfAnIncludeIsRefused() {
        // call 3: M3's "2" is M2's
        refusedForTheId("2", with(ENUMERATION_IDS, "EnumerationMapping 3 {", "EnumerationMapping 2 {"));
        // call 4: M3's "1" is M1's, which M3 reaches through M2 alone
        refusedForTheId("1", with(ENUMERATION_IDS, "   test::B: EnumerationMapping 2 {",
                "   include test::M1\n   test::B: EnumerationMapping 2 {", "   include test::M1\n   include test::M2\n",
                "   include test::M2\n", "EnumerationMapping 3 {", "EnumerationMapping 1 {"));
        // call 5: and directly too
        refusedForTheId("1", with(ENUMERATION_IDS, "   test::B: EnumerationMapping 2 {",
                "   include test::M1\n   test::B: EnumerationMapping 2 {", "EnumerationMapping 3 {",
                "EnumerationMapping 1 {"));
    }

    @Test
    @DisplayName("distinct enumeration mapping ids across includes compile")
    void distinctIdsCompile() {
        assertNotNull(Compiler.compileModel(ENUMERATION_IDS));
    }

    // ---- an XStore line's set ids (testCrossStoreMappingWithLocalProperties, calls 1 and 2)

    private static final String XSTORE = """
            ###Pure
            Class test::Person
            {
               name: String[1];
            }

            Class test::Firm
            {
               id: Integer[1];
               legalName: String[1];
            }

            Association test::Firm_Person
            {
               employees: test::Person[*];
               employer: test::Firm[1];
            }


            ###Mapping
            Mapping test::crossPropertyMappingWithLocalProperties
            (
               test::Person[p]: Pure {
                  ~src test::Person
                  +firmId: Integer[1]: 1,
                  name: $src.name
               }

               test::Firm[f]: Pure {
                  ~src test::Firm
                  id: $src.id,
                  legalName: $src.legalName
               }

               test::Firm_Person: XStore {
                  employer[p, f]: $this.firmId == $that.id
               }
            )
            """;

    @Test
    @DisplayName("an XStore line naming a set its mapping does not have is refused, the source set's id first")
    void anXStoreLineOfAnUnknownSetIsRefused() {
        for (String[] idsAndMissing : new String[][] {{"p1, f", "p1"}, {"p, f1", "f1"}, {"p1, f1", "p1"}}) {
            ModelException e = refused(with(XSTORE, "employer[p, f]", "employer[" + idsAndMissing[0] + "]"));
            assertEquals(CompileKind.MISSING_CLASS_MAPPING, e.kind(), e.getMessage());
            assertTrue(e.getMessage().contains("Can't find class mapping '" + idsAndMissing[1]
                    + "' in mapping 'test::crossPropertyMappingWithLocalProperties'"), e.getMessage());
        }
    }

    @Test
    @DisplayName("an XStore line naming its mapping's sets compiles")
    void anXStoreLineOfItsMappingsSetsCompiles() {
        assertNotNull(Compiler.compileModel(XSTORE));
    }

    /** A relational set and a ServiceStore set, linked by an XStore mapping that names both by id: the ordinary use
     *  of XStore. The model keeps no ServiceStore class mapping; its id is one the mapping writes all the same. The
     *  real engine (4.145.0, 2026-12-19) compiles this text, and refuses it with {@code firm[per, nope]}: "Can't
     *  find class mapping 'nope' in mapping 'p::M'". */
    private static final String XSTORE_TO_A_SERVICE_STORE = """
            Class p::Person { name: String[1]; firmId: Integer[1]; }
            Class p::Firm { id: Integer[1]; }
            Association p::PF { firm: p::Firm[0..1]; employees: p::Person[*]; }
            ###Relational
            Database p::DB ( Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), FIRM_ID INTEGER) )
            ###ExternalFormat
            Binding p::B
            {
              contentType: 'application/json';
              modelIncludes: [ p::Firm ];
            }
            ###ServiceStore
            ServiceStore p::SS
            (
              Service S
              (
                path : '/s';
                method : GET;
                security : [];
                response : [p::Firm <- p::B];
              )
            )
            ###Mapping
            Mapping p::M
            (
              *p::Person[per]: Relational
              {
                ~mainTable [p::DB] PERSON
                name: [p::DB] PERSON.NAME,
                firmId: [p::DB] PERSON.FIRM_ID
              }
              *p::Firm[firm]: ServiceStore
              {
                ~service [p::SS] S
              }
              p::PF: XStore
              {
                firm[per, firm]: $this.firmId == $that.id,
                employees[firm, per]: $this.id == $that.firmId
              }
            )
            """;

    @Test
    @DisplayName("an XStore line naming a ServiceStore set by its id compiles: a set the model does not keep is a set")
    void anXStoreLineOfASetTheModelDoesNotKeepCompiles() {
        assertNotNull(Compiler.compileModel(XSTORE_TO_A_SERVICE_STORE));
        ModelException e = refused(with(XSTORE_TO_A_SERVICE_STORE, "firm[per, firm]", "firm[per, nope]"));
        assertEquals(CompileKind.MISSING_CLASS_MAPPING, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Can't find class mapping 'nope' in mapping 'p::M'"), e.getMessage());
    }

    @Test
    @DisplayName("a class mapping id shared with a set the model does not keep is taken twice")
    void anIdSharedWithASetTheModelDoesNotKeepIsRefused() {
        // legend-engine, run on this model: "Duplicated class mappings found with ID 'per' in mapping 'p::M'"
        ModelException e = refused(with(XSTORE_TO_A_SERVICE_STORE, "*p::Firm[firm]: ServiceStore",
                "*p::Firm[per]: ServiceStore", XSTORE_LINES, ""));
        assertEquals(CompileKind.DUPLICATE_CLASS_MAPPING_IDS, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Duplicated class mappings found with ID 'per' in mapping 'p::M'"),
                e.getMessage());
    }

    /** A runtime that binds {@code p::Firm} through a JSON connection. */
    private static final String JSON_RUNTIME = """
            ###Runtime
            Runtime p::R
            {
              mappings: [ p::M ];
              connections:
              [
                ModelStore:
                [
                  json: #{
                    JsonModelConnection
                    {
                      class: p::Firm;
                      url: 'data:application/json,{}';
                    }
                  }#
                ]
              ];
            }
            """;

    /** The firm's ServiceStore set, unnamed, in a mapping that {@code p::M} includes. */
    private static final String SERVICE_STORE_SET_OF_AN_INCLUDE = """
            Class p::Person { name: String[1]; firmId: Integer[1]; }
            Class p::Firm { id: Integer[1]; }
            ###Relational
            Database p::DB ( Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), FIRM_ID INTEGER) )
            ###ExternalFormat
            Binding p::B
            {
              contentType: 'application/json';
              modelIncludes: [ p::Firm ];
            }
            ###ServiceStore
            ServiceStore p::SS
            (
              Service S
              (
                path : '/s';
                method : GET;
                security : [];
                response : [p::Firm <- p::B];
              )
            )
            ###Mapping
            Mapping p::Inc
            (
              *p::Firm: ServiceStore
              {
                ~service [p::SS] S
              }
            )
            Mapping p::M
            (
              include p::Inc
              *p::Person[per]: Relational
              {
                ~mainTable [p::DB] PERSON
                name: [p::DB] PERSON.NAME,
                firmId: [p::DB] PERSON.FIRM_ID
              }
            )
            """;

    private static final String XSTORE_LINES = """
              p::PF: XStore
              {
                firm[per, firm]: $this.firmId == $that.id,
                employees[firm, per]: $this.id == $that.firmId
              }
            """;

    @Test
    @DisplayName("a runtime's JSON connection takes no id of the mapping's: a class's unnamed set beside it compiles,"
            + " as on legend-engine")
    void aRuntimesJsonConnectionIsNoSetOfTheMapping() {
        // legend-engine, run on each of these, compiles them
        String unnamed = with(XSTORE_TO_A_SERVICE_STORE, "*p::Firm[firm]: ServiceStore", "*p::Firm: ServiceStore",
                XSTORE_LINES, "");
        assertNotNull(Compiler.compileModel(unnamed + JSON_RUNTIME));
        // the unnamed ServiceStore set an included mapping's
        assertNotNull(Compiler.compileModel(SERVICE_STORE_SET_OF_AN_INCLUDE + JSON_RUNTIME));
        // an included mapping's unnamed set that the model keeps
        assertNotNull(Compiler.compileModel(with(SERVICE_STORE_SET_OF_AN_INCLUDE, """
                  *p::Firm: ServiceStore
                  {
                    ~service [p::SS] S
                  }
                """, """
                  *p::Firm: Relational
                  {
                    ~mainTable [p::DB] PERSON
                    id: [p::DB] PERSON.FIRM_ID
                  }
                """) + JSON_RUNTIME));
        // another class's set that takes the class's default id
        String personsId = with(XSTORE_TO_A_SERVICE_STORE, XSTORE_LINES, "", """
                  *p::Firm[firm]: ServiceStore
                  {
                    ~service [p::SS] S
                  }
                """, "", "*p::Person[per]: Relational", "*p::Person[p_Firm]: Relational");
        assertNotNull(Compiler.compileModel(personsId + JSON_RUNTIME));
        // a runtime of a mapping and of one that includes it, neither with a set of the class
        assertNotNull(Compiler.compileModel(personsId + """
                ###Mapping
                Mapping p::Top ( include p::M )
                """ + JSON_RUNTIME.replace("[ p::M ]", "[ p::M, p::Top ]")));
    }

    @Test
    @DisplayName("where the index cannot hold a mapping, the refusal is upstream's: the root count first, then the id")
    void theBuildersRefusalIsUpstreams() {
        // two relational sets of one id and neither starred, beside the starred merge Operation: one root, so the
        // id (legend-engine, run on this model: "Duplicated class mappings found with ID 'mgA' ...")
        String twice = with(MERGE, "   surface::MergeTgt[mgB]: Relational", "   surface::MergeTgt[mgA]: Relational",
                "[mgA, mgB]", "[mgA]");
        ModelException id = refused(twice);
        assertEquals(CompileKind.DUPLICATE_CLASS_MAPPING_IDS, id.kind(), id.getMessage());
        assertTrue(id.getMessage().contains("Duplicated class mappings found with ID 'mgA' in mapping"
                + " 'surface::LastSurface'"), id.getMessage());
        // one of the two starred as well: two roots among three sets, so the root count
        ModelException roots = refused(with(MERGE, "   surface::MergeTgt[mgA]: Relational",
                "   *surface::MergeTgt[mgA]: Relational", "   surface::MergeTgt[mgB]: Relational",
                "   surface::MergeTgt[mgA]: Relational", "[mgA, mgB]", "[mgA]"));
        assertEquals(CompileKind.CLASS_MAPPING_ROOTS, roots.kind(), roots.getMessage());
        assertTrue(roots.getMessage().contains("'surface::MergeTgt' is mapped by 3 set implementations and has 2"
                + " roots."), roots.getMessage());
        // two sets of two classes with one id: each class has its one set, so the id
        ModelException classes = refused(with(XSTORE_TO_A_SERVICE_STORE, XSTORE_LINES, "", """
                  *p::Firm[firm]: ServiceStore
                  {
                    ~service [p::SS] S
                  }
                """, """
                  *p::Firm[per]: Relational
                  {
                    ~mainTable [p::DB] PERSON
                    id: [p::DB] PERSON.FIRM_ID
                  }
                """));
        assertEquals(CompileKind.DUPLICATE_CLASS_MAPPING_IDS, classes.kind(), classes.getMessage());
        assertTrue(classes.getMessage().contains("Duplicated class mappings found with ID 'per' in mapping 'p::M'"),
                classes.getMessage());
    }

    // ---- an M2M property's enumeration mapping (testMappingIncludes, call 2)

    private static final String ENUMERATION_MAPPING_OF_A_PROPERTY = """
            Class model::Firm
            {
              type: model::IncType[1];
            }

            Class model::_Firm
            {
              _type: String[1];
            }

            Enum model::IncType
            {
              CORP
            }


            ###Mapping
            Mapping model::mapping2
            (
              model::IncType: EnumerationMapping model_IncType2
              {
                CORP: ['corporation']
              }
            )
            ###Mapping
            Mapping model::mapping1
            (
              include model::mapping2
              *model::Firm: Pure
              {
                ~src model::_Firm
                type: EnumerationMapping model_IncType2: $src._type
              }
            )
            """;

    @Test
    @DisplayName("an M2M property naming an enumeration mapping its mapping cannot see is refused")
    void anEnumerationMappingTheMappingCannotSeeIsRefused() {
        ModelException e = refused(with(ENUMERATION_MAPPING_OF_A_PROPERTY, "  include model::mapping2\n", ""));
        assertEquals(CompileKind.MISSING, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Can't find enumeration mapping 'model_IncType2'"), e.getMessage());
        assertEquals("model::mapping1", e.element());
    }

    @Test
    @DisplayName("an M2M property naming an included mapping's enumeration mapping compiles")
    void anIncludedEnumerationMappingCompiles() {
        assertNotNull(Compiler.compileModel(ENUMERATION_MAPPING_OF_A_PROPERTY));
    }

    // ---- an enumeration mapping's source values (testEnumerationMappingMixedSourceValueType)

    private static final String SOURCE_VALUES = """
            Class test::Firm{incType:test::IncType[1];} Enum test::IncType{CORP, LLC, LLC2} Enum test::Other{bla}
            ###Mapping
            Mapping a::mapping
            (
               test::IncType : EnumerationMapping a
               {
                   CORP : ['4'],
                   LLC : ['4', '5'],
                   LLC2 : ['123']
               }
            )
            """;

    private static final String ONE_KIND = "       CORP : ['4'],\n       LLC : ['4', '5'],\n       LLC2 : ['123']";

    private static void refusedForItsSourceValues(String values) {
        ModelException e = refused(with(SOURCE_VALUES, ONE_KIND, values));
        assertEquals(CompileKind.ENUMERATION_MAPPING_SOURCE_TYPES, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Only one type of source value (integer, string or an enum) is allowed for"
                + " enumeration mapping"), e.getMessage());
        assertEquals("a::mapping", e.element());
    }

    @Test
    @DisplayName("an enumeration mapping whose source values are of two kinds is refused")
    void sourceValuesOfTwoKindsAreRefused() {
        // another enumeration's values and a text
        refusedForItsSourceValues("       CORP : [test::Other.bla,test::Other.bla,test::Other.bla,test::Other.bla,"
                + "test::Other.bla,test::Other.bla],\n       LLC : [test::Other.bla],\n       LLC2 : ['asd']");
        // a text and a whole number, in one value's list
        refusedForItsSourceValues("       CORP : ['4'],\n       LLC : ['4', 4],\n       LLC2 : ['123']");
        // whole numbers and another enumeration's value
        refusedForItsSourceValues("       CORP : [4],\n       LLC : [7,7,7,7,7,test::Other.bla],\n       LLC2 : [3]");
    }

    @Test
    @DisplayName("source values of two kinds written in the older JSON form are refused too (legend-engine compiles them)")
    void sourceValuesOfTwoKindsInTheOlderJsonFormAreRefused() {
        // register row enumeration-mapping-source-types: legend-engine checks the values written in today's typed
        // form alone ({"_type":"stringSourceValue",...}; its own TODO for the older forms), and compiled this JSON
        // on 2026-12-19 (the real engine, 4.145.0); legend-pure refuses mixed source values however written. Lite's
        // model does not keep which form it read, and refuses any
        String json = "{\"_type\":\"data\",\"elements\":["
                + "{\"_type\":\"Enumeration\",\"name\":\"IncType\",\"package\":\"test\","
                + "\"values\":[{\"value\":\"CORP\"},{\"value\":\"LLC\"}]},"
                + "{\"_type\":\"mapping\",\"name\":\"mapping\",\"package\":\"a\",\"classMappings\":[],"
                + "\"associationMappings\":[],\"includedMappings\":[],\"tests\":[],"
                + "\"enumerationMappings\":[{\"id\":\"a\",\"enumeration\":{\"type\":\"ENUMERATION\","
                + "\"path\":\"test::IncType\"},\"enumValueMappings\":["
                + "{\"enumValue\":\"CORP\",\"sourceValues\":[\"4\"]},"
                + "{\"enumValue\":\"LLC\",\"sourceValues\":[\"4\",4]}]}]}]}";
        ModelException e = assertThrows(ModelException.class,
                () -> Compiler.compileModel(com.legend.protocol.ModelReader.read(json)));
        assertEquals(CompileKind.ENUMERATION_MAPPING_SOURCE_TYPES, e.kind(), e.getMessage());
    }

    @Test
    @DisplayName("an enumeration mapping whose source values are of one kind compiles")
    void sourceValuesOfOneKindCompile() {
        assertNotNull(Compiler.compileModel(SOURCE_VALUES));
        assertNotNull(Compiler.compileModel(with(SOURCE_VALUES, ONE_KIND,
                "       CORP : [4],\n       LLC : [7, 8],\n       LLC2 : [3]")));
        assertNotNull(Compiler.compileModel(with(SOURCE_VALUES, ONE_KIND,
                "       CORP : [test::Other.bla],\n       LLC : [test::Other.bla],\n       LLC2 : [test::Other.bla]")));
    }
}
