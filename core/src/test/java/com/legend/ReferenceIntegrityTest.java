// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.parser.PmcdParser;
import com.legend.protocol.ModelReader;
import com.legend.protocol.ProtocolEmitter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every reference a model element makes names something that exists and is of the right kind, or the model is
 * refused -- whichever door it comes through (its text, or its JSON read into the same records). Each case is one a
 * probe of 2026-10-21 found lite accepting while legend-engine (or legend-pure, where the engine's grammar has no form
 * for it) refuses; the message is the engine's (or legend-pure's) words where lite had none of its own.
 */
class ReferenceIntegrityTest {

    private static final String BASE = """
            ###Pure
            Profile a::P
            {
              stereotypes: [s];
              tags: [t];
            }
            Class a::C
            {
              x: Integer[1];
              name: String[1];
            }
            Enum a::E
            {
              A, B
            }
            """;

    private static final String GENERIC = "Class a::G<T>\n{\n  v: T[1];\n}\n";

    /** {@code model} (after the base) compiled from its text and from its JSON (legend-engine's grammar reads it:
     *  asserted, so the second door is never skipped unseen; 2026-10-21, the independent audit): one error, naming
     *  {@code expected}. */
    /** legend-engine's words of each error (the edge's, {@code PureMessages.compile}; D1.6, W7 of
     *  docs/records/d-plan-2026-11-16.md): this test holds lite's refusals to upstream's, word for word. The product
     *  says the same sentence of each kind since the one catalog ({@link #theProductWordsAKindAsUpstreamDoes}). */
    private static List<String> upstream(List<RuntimeException> failures) {
        return failures.stream().map(com.legend.edge.PureMessages::compile).toList();
    }

    /** The product's sentence of a kind: legend-engine's, the one catalog's (stage B's BE, the user's ruling of
     *  2026-11-21; lite's own words from D1.6 until then). */
    @org.junit.jupiter.api.Test
    void theProductWordsAKindAsUpstreamDoes() {
        assertEquals(List.of("Can't find the profile 'a::NoProfile'"),
                Compiler.compileErrors(BASE + "Class <<a::NoProfile.s>> a::B\n{\n}\n").stream()
                        .map(m -> m.substring(m.indexOf(' ') + 1)).toList());
        assertEquals(List.of("Can't find mapping 'a::NoMapping'"),
                Compiler.compileErrors(BASE + "###Mapping\nMapping a::M\n(\n  include a::NoMapping\n)\n").stream()
                        .map(m -> m.substring(m.indexOf(' ') + 1)).toList());
    }

    private static void refused(String model, String expected) {
        String text = BASE + model;
        assertTrue(engineReads(text), "legend-engine's grammar reads it (else refusedAsText): " + model);
        assertOneError(upstream(Compiler.compileFailures(text, com.legend.compiler.spec.edition.Edition.LITE)), expected,
                "the text");
        assertOneError(upstream(Compiler.compileFailures(ModelReader.read(com.legend.json.Json.parse(ProtocolEmitter.emit(PmcdParser.parseModel(text)), new com.legend.json.Json.Config(4096))),
                com.legend.compiler.spec.edition.Edition.ENGINE)), expected, "the JSON");
    }

    /** As {@link #refused}, for a construct only lite's dialect reads as written (a generic class, which
     *  legend-engine's grammar refuses; a function's constraints and a supertype's arguments, which it drops: rule A,
     *  S89), so only the text carries it. */
    private static void refusedAsText(String model, String expected) {
        assertOneError(upstream(Compiler.compileFailures(BASE + model, com.legend.compiler.spec.edition.Edition.LITE)),
                expected, "the text");
    }

    /** Compiled with no error from its text and from its JSON (asserted readable, as {@link #refused}). */
    private static void accepted(String model) {
        String text = BASE + model;
        assertTrue(engineReads(text), "legend-engine's grammar reads it (else acceptedAsText): " + model);
        assertEquals(List.of(), Compiler.compileErrors(text), "the text");
        assertEquals(List.of(),
                Compiler.compileErrors(ModelReader.read(com.legend.json.Json.parse(ProtocolEmitter.emit(PmcdParser.parseModel(text)), new com.legend.json.Json.Config(4096)))),
                "the JSON");
    }

    private static void acceptedAsText(String model) {
        assertEquals(List.of(), Compiler.compileErrors(BASE + model), "the text");
    }

    private static boolean engineReads(String text) {
        try {
            PmcdParser.parseModel(text);
            return true;
        } catch (com.legend.parser.ParseException notTheEnginesGrammar) {
            return false;
        }
    }

    private static void assertOneError(List<String> errors, String expected, String door) {
        assertEquals(1, errors.size(), door + ": " + errors);
        assertTrue(errors.get(0).contains(expected), door + ": " + errors.get(0));
    }

    // ---- supertypes

    @Test
    void aSupertypeThatDoesNotExistIsRefused() {
        refused("Class a::B extends a::Missing\n{\n}\n", "Unknown type: 'a::Missing'");
    }

    @Test
    void aSupertypeThatIsNotAClassIsRefused() {
        // the engine's words, the class by its name (ClassCompilerExtension: srcClass.name)
        refused("Class a::B extends a::E\n{\n}\n", "Invalid supertype: 'B' cannot extend 'a::E' as it is not a class.");
        refused("Class a::B extends String\n{\n}\n", "Invalid supertype: 'B' cannot extend 'meta::pure::metamodel::type::String' as it is not a class.");
        // a type parameter is no class either (it was a crash)
        refusedAsText("Class a::B<T> extends T\n{\n}\n", "Invalid supertype: 'B' cannot extend 'T' as it is not a class.");
    }

    @Test
    void aMappedClassWhoseSupertypeDoesNotExistIsRefusedAsAnyOther() {
        // a mapping's pre-pass walks the hierarchy of the classes it maps before each class is checked: the walk
        // raises the class's own error
        refused("""
                Class a::B extends a::Missing
                {
                  y: String[1];
                }
                ###Relational
                Database a::DB
                (
                  Table T (ID VARCHAR(10) PRIMARY KEY, Y VARCHAR(10))
                )
                ###Mapping
                Mapping a::M
                (
                  *a::B: Relational
                  {
                    ~mainTable [a::DB]T
                    y: [a::DB]T.Y
                  }
                )
                """, "Unknown type: 'a::Missing'");
    }

    @Test
    void aModuleBuildWallsTheMappingOfAClassWithNoSuchSupertypeBesideTheClass() {
        // the error is the class's, and the mapping is absent for it: both are walled, and the mapping beside it stands
        Compiler.BuiltModule built = Compiler.buildModule(Compiler.parseSources(List.of(
                new Compiler.ModelSource("m.pure", """
                        Class a::B extends a::Missing
                        {
                          y: String[1];
                        }
                        Class a::C
                        {
                          y: String[1];
                        }
                        ###Relational
                        Database a::DB
                        (
                          Table T (ID VARCHAR(10) PRIMARY KEY, Y VARCHAR(10))
                        )
                        ###Mapping
                        Mapping a::M
                        (
                          *a::B: Relational
                          {
                            ~mainTable [a::DB]T
                            y: [a::DB]T.Y
                          }
                        )
                        Mapping a::N
                        (
                          *a::C: Relational
                          {
                            ~mainTable [a::DB]T
                            y: [a::DB]T.Y
                          }
                        )
                        """))).model());
        String reason = "Unknown type: 'a::Missing' is not a known primitive, class, or enum";
        assertEquals(reason, built.walls().get("a::B"), built.walls().toString());
        assertEquals(reason, built.walls().get("a::M"), built.walls().toString());
        assertTrue(built.context().findMapping("a::M").isEmpty());
        assertTrue(built.context().findMapping("a::N").isPresent());
        assertEquals(java.util.Set.of("a::B", "a::M"), built.walls().keySet());
    }

    @Test
    void aMappedClassWhoseSupertypeIsNotAClassIsRefusedAsAnyOther() {
        refused("""
                Class a::B extends a::E
                {
                  y: String[1];
                }
                ###Relational
                Database a::DB
                (
                  Table T (ID VARCHAR(10) PRIMARY KEY, Y VARCHAR(10))
                )
                ###Mapping
                Mapping a::M
                (
                  *a::B: Relational
                  {
                    ~mainTable [a::DB]T
                    y: [a::DB]T.Y
                  }
                )
                """, "Invalid supertype: 'B' cannot extend 'a::E' as it is not a class.");
    }

    @Test
    void theErrorOfAMappedClassWithNoSuchSupertypeIsAtTheClass() {
        List<String> errors = Compiler.compileErrors("""
                Class a::Other
                {
                  z: String[1];
                }

                Class a::B extends a::Missing
                {
                  y: String[1];
                }
                ###Relational
                Database a::DB
                (
                  Table T (ID VARCHAR(10) PRIMARY KEY, Y VARCHAR(10))
                )
                ###Mapping
                Mapping a::M
                (
                  *a::B: Relational
                  {
                    ~mainTable [a::DB]T
                    y: [a::DB]T.Y
                  }
                )
                """);
        assertEquals(List.of("[6:1] Unknown type: 'a::Missing' is not a known primitive, class, or enum"), errors);
    }

    @Test
    void aSetOfAClassThatDoesNotExistBesideAnAssociationIsRefused() {
        // the association's end has no set of its own, so its check reads every set that embeds a property, one
        // of a class the model does not have among them
        refused("""
                Class a::Firm
                {
                  name: String[1];
                }
                Class a::Person
                {
                  name: String[1];
                }
                Association a::Firm_Person
                {
                  firm: a::Firm[1];
                  people: a::Person[*];
                }
                ###Relational
                Database a::DB
                (
                  Table PERSON (ID VARCHAR(10) PRIMARY KEY, NAME VARCHAR(10), FIRM_ID VARCHAR(10), STREET VARCHAR(10))
                  Table FIRM (ID VARCHAR(10) PRIMARY KEY, NAME VARCHAR(10))
                  Join Firm_Person(PERSON.FIRM_ID = FIRM.ID)
                )
                ###Mapping
                Mapping a::M
                (
                  *a::Person: Relational
                  {
                    ~mainTable [a::DB]PERSON
                    name: [a::DB]PERSON.NAME
                  }
                  *a::Gone: Relational
                  {
                    ~mainTable [a::DB]PERSON
                    y: [a::DB]PERSON.NAME,
                    address
                    (
                      street: [a::DB]PERSON.STREET
                    )
                  }
                  a::Firm_Person: Relational
                  {
                    AssociationMapping
                    (
                      firm: [a::DB]@Firm_Person,
                      people: [a::DB]@Firm_Person
                    )
                  }
                )
                """, "'a::Gone'");
    }

    /** A mapping whose association's end has no set of its own, so its check reads the sets of the mapping it
     *  includes, one of which maps {@code a::Gone}: no type of the model. */
    private static final String INCLUDED_SET = """
            Class a::Firm
            {
              name: String[1];
            }
            Class a::Person
            {
              name: String[1];
            }
            Enum a::Kind
            {
              A, B
            }
            Association a::Firm_Person
            {
              firm: a::Firm[1];
              people: a::Person[*];
            }
            ###Relational
            Database a::DB
            (
              Table PERSON (ID VARCHAR(10) PRIMARY KEY, NAME VARCHAR(10), FIRM_ID VARCHAR(10), STREET VARCHAR(10))
              Table FIRM (ID VARCHAR(10) PRIMARY KEY, NAME VARCHAR(10))
              Join Firm_Person(PERSON.FIRM_ID = FIRM.ID)
            )
            ###Mapping
            Mapping a::M
            (
              include a::Base
              *a::Person: Relational
              {
                ~mainTable [a::DB]PERSON
                name: [a::DB]PERSON.NAME
              }
              a::Firm_Person: Relational
              {
                AssociationMapping
                (
                  firm: [a::DB]@Firm_Person,
                  people: [a::DB]@Firm_Person
                )
              }
            )
            Mapping a::Base
            (
              *a::Gone: Relational
              {
                ~mainTable [a::DB]PERSON
                y: [a::DB]PERSON.NAME,
                address
                (
                  street: [a::DB]PERSON.STREET
                )
              }
            )
            """;

    @Test
    void aSetOfATypeThatIsNoClassIsRefusedAtItsOwnMappingWhenAnotherIncludesIt() {
        // the including mapping is checked first and reads the set: the error is the set's mapping's all the same
        assertEquals(List.of("[43:1] Unknown type: 'a::Gone' is not a known primitive, class, or enum"),
                Compiler.compileErrors(INCLUDED_SET));
        assertEquals(List.of("[43:1] mapping 'a::Base' binds unknown class 'a::Kind'"),
                Compiler.compileErrors(INCLUDED_SET.replace("*a::Gone:", "*a::Kind:")));
        assertEquals(List.of("[43:1] mapping 'a::Base' binds unknown class 'meta::pure::metamodel::type::String'"),
                Compiler.compileErrors(INCLUDED_SET.replace("*a::Gone:", "*String:")));
    }

    @Test
    void aPrimitiveMappedAsAClassIsRefusedAsAnEnumerationIs() {
        String mapped = """
                ###Relational
                Database a::DB
                (
                  Table T (ID VARCHAR(10) PRIMARY KEY, Y VARCHAR(10))
                )
                ###Mapping
                Mapping a::M
                (
                  *a::E: Relational
                  {
                    ~mainTable [a::DB]T
                    y: [a::DB]T.Y
                  }
                )
                """;
        refused(mapped, "mapping 'a::M' binds unknown class 'a::E'");
        refused(mapped.replace("*a::E:", "*String:"),
                "mapping 'a::M' binds unknown class 'meta::pure::metamodel::type::String'");
    }

    @Test
    void anAssociationOfAnotherNumberOfPropertiesThanTwoIsRefused() {
        // the engine's words (AssociationCompilerExtension, its first pass); until 2026-12-19 an IllegalStateException
        // of the model's door, which left legend-engine's routes as a 500 (compile parity's two crash rows)
        refused("Association a::One\n{\n  x: String[1];\n}\n", "Expected 2 properties for an association 'a::One'");
        refused("Association a::Three\n{\n  x: String[1];\n  y: String[1];\n  z: String[1];\n}\n",
                "Expected 2 properties for an association 'a::Three'");
    }

    @Test
    void aSupertypesArgumentsAreItsParametersWhereWritten() {
        // legend-pure counts a supertype's arguments where they are written (lite's dialect); the engine's grammar
        // drops them and its compiler resolves a supertype by its path alone, so a bare generic supertype -- the
        // engine dialect's and the engine JSON's every one -- is accepted (2026-10-21, the independent audit)
        refusedAsText(GENERIC + "Class a::B extends a::G<String, Integer>\n{\n}\n",
                "Wrong type arguments count (2) for type: G<T>");
        refusedAsText(GENERIC + "Class a::B extends a::G<a::Missing>\n{\n}\n", "Unknown type: 'a::Missing'");
        refusedAsText("Class a::B extends a::C<String>\n{\n}\n", "Wrong type arguments count (1) for type: C");
        acceptedAsText(GENERIC + "Class a::B extends a::G<String>\n{\n}\n");
        accepted("Class a::B extends Pair<String, Integer>\n{\n}\n");
    }

    @Test
    void aGenericClassNamedWithoutItsArgumentsIsRefused() {
        // the engine's words (CompileContext.newGenericType)
        refusedAsText(GENERIC + "Class a::B\n{\n  g: a::G[1];\n}\n", "Wrong type arguments count (0) for type: G<T>");
        refused("Class a::B\n{\n  p: Pair<String>[1];\n}\n", "Wrong type arguments count (1) for type: Pair<U,V>");
        refused("Class a::B\n{\n  g: a::Missing<String>[1];\n}\n", "Unknown type: 'a::Missing'");
        acceptedAsText(GENERIC + "Class a::B\n{\n  g: a::G<String>[1];\n}\n");
    }

    @Test
    void aBareResultIsTheEnginesResultOfAny() {
        // the engine's backward compatibility: a written `Result` is Result<Any|1..*> (DomainParseTreeWalker)
        accepted("###Pure\nimport meta::pure::mapping::*;\nfunction a::f(r: Result[1]): Boolean[1]\n{\n  true\n}\n");
    }

    @Test
    void aClassMayExtendAnotherClassAndAny() {
        accepted("Class a::B extends a::C\n{\n}\nClass a::D extends Any\n{\n}\n");
    }

    // ---- the elements that only name others

    private static final String DB = "###Relational\nDatabase a::Db\n(\n  Table T (X INTEGER)\n)\n";

    @Test
    void aRuntimesMappingIsAMapping() {
        refused("###Runtime\nRuntime a::R\n{\n  mappings:\n  [\n    a::NoMapping\n  ];\n}\n",
                "Can't find mapping 'a::NoMapping'");
    }

    @Test
    void aConnectionsStoreNeedNotBeDeclared() {
        // the engine gives a relational connection naming a database it has not an empty one
        // (HelperRelationalDatabaseConnectionBuilder.addDatabaseConnectionProperties; 2026-10-21, the independent
        // audit: lite refused it); a runtime binding a store it has not is refused (theRuntimesStoreIsAStore)
        accepted("###Connection\nRelationalDatabaseConnection a::Cn\n{\n  store: a::NoDb;\n  type: H2;\n"
                + "  specification: LocalH2\n  {\n  };\n  auth: DefaultH2;\n}\n");
    }

    @Test
    void theRuntimesStoreIsAStore() {
        refused("###Runtime\nRuntime a::R\n{\n  mappings:\n  [\n  ];\n  connections:\n  [\n"
                + "    a::NoDb:\n    [\n      c1: a::Cn\n    ]\n  ];\n}\n", "The store 'a::NoDb' can't be found.");
    }

    @Test
    void aServicesMappingAndRuntimeExist() {
        refused("###Service\nService a::S\n{\n  pattern: '/x';\n  documentation: '';\n  autoActivateUpdates: true;\n"
                + "  execution: Single\n  {\n    query: |a::C.all()->project([x|$x.x], ['x']);\n"
                + "    mapping: a::NoMapping;\n    runtime: a::NoRuntime;\n  }\n}\n", "Can't find mapping 'a::NoMapping'");
    }

    @Test
    void aDataSpacesMappingAndRuntimeExist() {
        refused("###DataSpace\nDataSpace a::Ds\n{\n  executionContexts:\n  [\n    {\n      name: 'c';\n"
                + "      mapping: a::NoMapping;\n      defaultRuntime: a::NoRuntime;\n    }\n  ];\n"
                + "  defaultExecutionContext: 'c';\n}\n", "Can't find mapping 'a::NoMapping'");
    }

    @Test
    void aDatabasesIncludeIsADatabase() {
        refused("###Relational\nDatabase a::Db\n(\n  include a::NoDb\n  Table T (X INTEGER)\n)\n",
                "Can't find database 'a::NoDb'");
    }

    @Test
    void aMappingsIncludeIsAMappingAndItsSubstitutionsDatabases() {
        // a missing included mapping was an internal IllegalStateException (MappingClosures' never-fired probe)
        refused("###Mapping\nMapping a::M\n(\n  include a::NoMapping\n)\n", "Can't find mapping 'a::NoMapping'");
        // a substitution names stores, as the engine resolves them (MappingIncludedMappingHandler: resolveStore)
        refused(DB + "###Mapping\nMapping a::Base\n(\n)\nMapping a::M\n(\n  include a::Base[a::NoDb -> a::Db]\n)\n",
                "The store 'a::NoDb' can't be found.");
        accepted(DB + "###Mapping\nMapping a::Base\n(\n)\nMapping a::M\n(\n  include a::Base\n)\n");
    }

    /** A data space over {@code a::Base} whose contexts and default are {@code body}, its runtime {@code a::R}. */
    private static String space(String body) {
        return "###Mapping\nMapping a::Base\n(\n)\n###Runtime\nRuntime a::R\n{\n  mappings:\n  [\n    a::Base\n  ];\n"
                + "}\n###DataSpace\nDataSpace a::Ds\n{\n" + body + "}\n";
    }

    private static final String ONE_CONTEXT = "  executionContexts:\n  [\n    {\n      name: 'c';\n"
            + "      mapping: a::Base;\n      defaultRuntime: a::R;\n    }\n  ];\n";

    @Test
    void aMappingsIncludedDataSpaceIsADataSpaceWithADefaultContext() {
        // legend-engine's words (DataSpaceIncludedMappingHandler; DataSpaceCompilerExtension for the default's name),
        // each run on the engine runner at the pin, 2026-12-20
        refused("###Mapping\nMapping a::M\n(\n  include dataspace a::NoSpace\n)\n",
                "Can't find the packageable element 'a::NoSpace'");
        refused(space(ONE_CONTEXT) + "###Mapping\nMapping a::M\n(\n  include dataspace a::Ds\n)\n",
                "Dataspace a::Ds has no default execution context and cannot be included as a mapping.");
        refused(space(ONE_CONTEXT + "  defaultExecutionContext: 'nope';\n")
                        + "###Mapping\nMapping a::M\n(\n  include dataspace a::Ds\n)\n",
                "Default execution context 'nope' does not match any existing execution contexts");
        // the path as written, no import resolving it (an imported short name is not found)
        refused(space(ONE_CONTEXT + "  defaultExecutionContext: 'c';\n")
                        + "###Mapping\nimport a::*;\nMapping a::M\n(\n  include dataspace Ds\n)\n",
                "Can't find the packageable element 'Ds'");
        // lite's own words: legend-engine fails with an internal ClassCastException
        refused("###Mapping\nMapping a::Base\n(\n)\nMapping a::M\n(\n  include dataspace a::Base\n)\n",
                "'a::Base' is not a data space, so a mapping cannot include it as one");
        accepted(space(ONE_CONTEXT + "  defaultExecutionContext: 'c';\n")
                + "###Mapping\nMapping a::M\n(\n  include dataspace a::Ds\n)\n");
    }

    @Test
    void anAssociationMappingsAssociationExists() {
        // was an internal IllegalStateException (ImplicitInheritance's never-fired probe; 2026-10-21, the audit)
        refused(DB.replace("Table T (X INTEGER)", "Table T (X INTEGER)\n  Join J(T.X = T.X)")
                + "###Mapping\nMapping a::M\n(\n  a::C: Relational\n  {\n    x: [a::Db]T.X\n  }\n"
                + "  a::NoAssoc: Relational\n  {\n    AssociationMapping\n    (\n      c: [a::Db]@J,\n"
                + "      d: [a::Db]@J\n    )\n  }\n)\n", "Can't find association 'a::NoAssoc'");
    }

    @Test
    void anOperationsMemberSetsAreTheMappingsClassMappings() {
        refused("###Mapping\nMapping a::M\n(\n  *a::C : Operation\n  {\n"
                + "    meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(p1, p2)\n"
                + "  }\n)\n", "Can't find class mapping 'p1' in mapping 'a::M'");
    }

    @Test
    void theElementsThatNameOthersCompileWhenTheyExist() {
        accepted(DB + "###Mapping\nMapping a::M\n(\n)\n###Connection\nRelationalDatabaseConnection a::Cn\n{\n"
                + "  store: a::Db;\n  type: H2;\n  specification: LocalH2\n  {\n  };\n  auth: DefaultH2;\n}\n"
                + "###Runtime\nRuntime a::R\n{\n  mappings:\n  [\n    a::M\n  ];\n  connections:\n  [\n"
                + "    a::Db:\n    [\n      c1: a::Cn\n    ]\n  ];\n}\n");
    }

    // ---- profiles, stereotypes and tags

    @Test
    void aStereotypesProfileExistsAndDeclaresIt() {
        refused("Class <<a::NoProfile.s>> a::B\n{\n}\n", "Can't find the profile 'a::NoProfile'");
        refused("Class <<a::P.nope>> a::B\n{\n}\n", "Can't find stereotype 'nope' in profile 'a::P'");
        refused("Class <<a::P.t>> a::B\n{\n}\n", "Can't find stereotype 't' in profile 'a::P'");   // a tag, not a stereotype
        refused("Class a::B\n{\n  <<a::NoProfile.s>> p: String[1];\n}\n", "Can't find the profile 'a::NoProfile'");
        refused("function <<a::NoProfile.s>> a::f(): String[1]\n{\n  'x'\n}\n", "Can't find the profile 'a::NoProfile'");
        refused("Enum <<a::NoProfile.s>> a::F\n{\n  X\n}\n", "Can't find the profile 'a::NoProfile'");
        refused("Enum a::F\n{\n  <<a::P.nope>> X\n}\n", "Can't find stereotype 'nope' in profile 'a::P'");
    }

    @Test
    void aTagsProfileExistsAndDeclaresIt() {
        refused("Class {a::NoProfile.t = 'v'} a::B\n{\n}\n", "Can't find the profile 'a::NoProfile'");
        refused("Class {a::P.nope = 'v'} a::B\n{\n}\n", "Can't find tag 'nope' in profile 'a::P'");
        refused("Class a::B\n{\n  {a::P.nope = 'v'} p: String[1];\n}\n", "Can't find tag 'nope' in profile 'a::P'");
        refused("function {a::P.nope = 'v'} a::f(): String[1]\n{\n  'x'\n}\n", "Can't find tag 'nope' in profile 'a::P'");
    }

    @Test
    void anAssociationsAndADerivedPropertysAnnotationsAreChecked() {
        // an association's own annotations were dropped at the door, a derived property's never resolved (2026-10-21)
        refused("Association <<a::NoProfile.s>> a::AB\n{\n  c: a::C[1];\n  d: a::C[*];\n}\n",
                "Can't find the profile 'a::NoProfile'");
        refused("Association {a::P.nope = 'v'} a::AB\n{\n  c: a::C[1];\n  d: a::C[*];\n}\n",
                "Can't find tag 'nope' in profile 'a::P'");
        refused("Association a::AB\n{\n  {a::P.nope = 'v'} c: a::C[1];\n  d: a::C[*];\n}\n",
                "Can't find tag 'nope' in profile 'a::P'");
        refused("Class a::B\n{\n  <<a::NoProfile.s>> d() {1}: Integer[1];\n}\n", "Can't find the profile 'a::NoProfile'");
        accepted("Class a::B\n{\n  <<a::P.s>> {a::P.t = 'v'} d() {1}: Integer[1];\n}\n"
                + "Association <<a::P.s>> a::AB\n{\n  c: a::C[1];\n  d: a::C[*];\n}\n");
    }

    @Test
    void thePlatformsProfilesAreTheModelsToo() {
        // legend-pure's own (the prelude carries them), reached through the auto-imports as the engine reaches them
        accepted("Class <<temporal.businesstemporal>> a::B\n{\n  <<equality.Key>> k: String[1];\n}\n"
                + "Class {doc.doc = 'a person'} a::D\n{\n}\n"
                + "Class <<a::P.s>> {a::P.t = 'v'} a::F\n{\n}\n");
        refused("Class <<temporal.nope>> a::B\n{\n}\n",
                "Can't find stereotype 'nope' in profile 'meta::pure::profiles::temporal'");
    }

    // ---- default values

    @Test
    void aDefaultValueIsTypedAsItsProperty() {
        // in a form legend-engine's grammar reads (defaultValueExpression: an enum value, a new instance, a literal)
        refused("Class a::B\n{\n  e: a::E[1] = a::Missing.A;\n}\n", "unknown enumeration 'a::Missing'");
        refused("Class a::B\n{\n  c: a::C[1] = ^a::Missing();\n}\n", "unknown class 'a::Missing'");
        // lite's words, naming what was written (legend-pure: "Default value for property: 'x' / Type Error: ...")
        refused("Class a::B\n{\n  x: Integer[1] = 'a';\n}\n",
                "in default value of property 'x' of a::B: declares return type Integer but body returns String");
        accepted("Class a::B\n{\n  x: Integer[1] = 5;\n  b: Boolean[1] = false;\n  e: a::E[1] = a::E.A;\n}\n");
    }

    @Test
    void aDefaultsNewInstanceNeedNotNameEveryRequiredProperty() {
        // legend-pure checks a default's type and multiplicity alone (PropertyValidator), never its new instances'
        // required properties (NewValidator), and the engine checks none: the engine's own
        // State.debug = ^DebugContext() compiles in both (2026-10-21, the independent audit: lite refused it)
        accepted("Class a::B\n{\n  d: meta::pure::tools::DebugContext[1] = ^meta::pure::tools::DebugContext();\n}\n");
    }

    @Test
    void anOptionalPropertyHasNoDefault() {
        refused("Class a::B\n{\n  x: Integer[0..1] = 5;\n}\n",
                "Default values are supported only for mandatory fields, and property 'x' is optional.");
    }

    // ---- a function's constraints (lite's dialect: legend-engine's grammar drops the block, rule A)

    @Test
    void aFunctionsConditionsAreTypedPredicates() {
        refusedAsText("function a::g(s: String[1]): String[1]\n[\n  1\n]\n{\n  $s\n}\n",
                "declares return type Boolean but body returns Integer");
        refusedAsText("function a::g(s: String[1]): String[1]\n[\n  $nope->startsWith('A')\n]\n{\n  $s\n}\n",
                "nope");
        // a post-condition reads $return, typed as the function's result
        refusedAsText("function a::g(s: String[1]): String[1]\n[\n  $return > 2\n]\n{\n  $s\n}\n",
                "in post-condition '0' of a::g");
        accepted("function a::g(s: String[1]): String[1]\n[\n  pre: $s->startsWith('A'),\n"
                + "  post: $return->endsWith('A')\n]\n{\n  $s\n}\n");
    }

    // ---- what a refusal says

    @Test
    void aMissingDatabaseIsSaidToBeMissing() {
        // was "unknown table 'T' in database 'a::NoDb'"
        refused("###Mapping\nMapping a::M\n(\n  a::C: Relational\n  {\n    x: [a::NoDb]T.X\n  }\n)\n",
                "Can't find database 'a::NoDb'");
    }

    @Test
    void anUnsupportedExtendsNamesItsMappingsKind() {
        // was "... on a non-Relational (Pure) mapping" for an Operation mapping too
        refusedAsText("###Mapping\nMapping a::M\n(\n  *a::C extends [base] : Operation\n  {\n"
                + "    meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(p1)\n"
                + "  }\n)\n", "on an Operation (union) class mapping");
    }
}
