// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code include dataspace} in a mapping: the mapping of the data space's default execution context is included
 * (legend-engine's DataSpaceIncludedMappingHandler). A mapping composes other models through what they publish -- their
 * data spaces -- and relates their classes by model joins, never naming the mappings behind them. The model below is
 * the one run on the engine runner at the pin (2026-12-20), where the composed query answered these rows.
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class IncludeDataSpaceTest {

    private static final String MODEL = """
            ###Pure
            Class probe::Person
            {
              name: String[1];
              firmId: Integer[1];
            }
            Class probe::Firm
            {
              id: Integer[1];
              legalName: String[1];
            }
            Association probe::Person_Firm
            {
              firm: probe::Firm[0..1];
              employees: probe::Person[*];
            }

            ###Relational
            Database probe::DB
            (
              Table PERSON (NAME VARCHAR(100) PRIMARY KEY, FIRM_ID INTEGER)
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL_NAME VARCHAR(100))
            )

            ###Mapping
            Mapping probe::PersonMapping
            (
              *probe::Person: Relational
              {
                ~mainTable [probe::DB] PERSON
                name: [probe::DB] PERSON.NAME,
                firmId: [probe::DB] PERSON.FIRM_ID
              }
            )
            Mapping probe::FirmMapping
            (
              *probe::Firm: Relational
              {
                ~mainTable [probe::DB] FIRM
                id: [probe::DB] FIRM.ID,
                legalName: [probe::DB] FIRM.LEGAL_NAME
              }
            )

            ###DataSpace
            DataSpace probe::PersonSpace
            {
              executionContexts: [ { name: 'default'; mapping: probe::PersonMapping; defaultRuntime: probe::PersonRT; } ];
              defaultExecutionContext: 'default';
            }
            DataSpace probe::FirmSpace
            {
              executionContexts: [ { name: 'default'; mapping: probe::FirmMapping; defaultRuntime: probe::FirmRT; } ];
              defaultExecutionContext: 'default';
            }

            ###Connection
            RelationalDatabaseConnection probe::Conn
            {
              store: probe::DB;
              type: DuckDB;
              specification: LocalH2 { testDataSetupCSV: 'default\\nPERSON\\nNAME,FIRM_ID\\nAnn,1\\nBob,2\\n-\\ndefault\\nFIRM\\nID,LEGAL_NAME\\n1,Acme\\n2,Beta\\n'; };
              auth: DefaultH2;
            }

            ###Runtime
            Runtime probe::PersonRT { mappings: [ probe::PersonMapping ]; connections: [ probe::DB: [ c: probe::Conn ] ]; }
            Runtime probe::FirmRT { mappings: [ probe::FirmMapping ]; connections: [ probe::DB: [ c: probe::Conn ] ]; }
            """;

    private Sessions.Session conn;

    /** The rows are the connection's declared test data, which the plan loads when it acquires the session
     *  ({@link Lean#established}): the test writes nothing itself. */
    @BeforeEach
    void setUp() {
        conn = LaneFloor.backend().openSession();
    }

    @AfterEach
    void tearDown() {
        if (conn != null && !Sessions.closed(conn)) {
            conn.close();
        }
    }

    /** {@code MODEL}, then {@code more}, then a runtime {@code probe::RT} over {@code mapping}. */
    private static String model(String more, String mapping) {
        return MODEL + more + """

                ###Runtime
                Runtime probe::RT { mappings: [ %s ]; connections: [ probe::DB: [ c: probe::Conn ] ]; }
                """.formatted(mapping);
    }

    /** Each row's cells joined by a comma, in the rows' order. */
    private List<String> rows(String model, String query) {
        return rows(Lean.established(onTheLane(model), query, "probe::RT", conn));
    }

    /** {@code model} with its connection on the lane's database. */
    private static String onTheLane(String model) {
        return model.replace("type: DuckDB;", "type: " + LaneFloor.backend().type() + ";");
    }

    private static List<String> rows(Lean.Result result) {
        return result.rows().stream().map(row -> String.join(",", row.stream().map(String::valueOf).toList())).toList();
    }

    @Test
    void aMappingIncludesTheMappingOfADataSpacesDefaultContext() {
        String model = model("""
                ###Mapping
                Mapping probe::ViaSpace
                (
                  include dataspace probe::PersonSpace
                )
                """, "probe::ViaSpace");
        assertEquals(List.of("Ann", "Bob"),
                rows(model, "probe::Person.all()->project([p|$p.name], ['name'])->sort('name')"));
    }

    @Test
    void twoDataSpacesRelatedByAModelJoin() {
        // the classes of two models, each included through its data space, related by their own properties
        String model = model("""
                ###Mapping
                Mapping probe::Composed
                (
                  include dataspace probe::PersonSpace
                  include dataspace probe::FirmSpace

                  probe::Person_Firm: ModelJoin
                  {
                    {employees: probe::Person[1], firm: probe::Firm[1]|$employees.firmId == $firm.id}
                  }
                )
                """, "probe::Composed");
        assertEquals(List.of("Ann,Acme", "Bob,Beta"), rows(model,
                "probe::Person.all()->project([p|$p.name, p|$p.firm.legalName], ['name', 'firm'])->sort('name')"));
    }

    @Test
    void aDataSpaceWhoseDefaultContextNamesADataProductsModelGroup() {
        // lite's data product (register row data-product-shape): the provider's mapping is its model access group's
        String product = """
                ###DataProduct
                DataProduct probe::People
                {
                  accessPoints: [
                    model Model { mapping: probe::PersonMapping; } [
                      everyone: LH(|#>{probe::DB.PERSON}#)
                    ]
                  ]
                }

                ###DataSpace
                DataSpace probe::PeopleSpace
                {
                  executionContexts: [ { name: 'one'; mappingProvider: probe::People.%s; defaultRuntime: probe::PersonRT; } ];
                  defaultExecutionContext: 'one';
                }

                ###Mapping
                Mapping probe::ViaProduct
                (
                  include dataspace probe::PeopleSpace
                )
                """;
        assertEquals(List.of("Ann", "Bob"), rows(model(product.formatted("model"), "probe::ViaProduct"),
                "probe::Person.all()->project([p|$p.name], ['name'])->sort('name')"));
        // a provider naming a group the product lacks, two groups, or an element no data product is: each refused,
        // attributed to the mapping that includes the data space
        refused(model(product.formatted("nope"), "probe::ViaProduct"),
                "the data product probe::People has no model access group 'nope'");
        refused(model(product.formatted("model, model"), "probe::ViaProduct"),
                "the mapping provider probe::People names 2 groups: lite reads one model access group's mapping");
        refused(model(product.formatted("model").replace("mappingProvider: probe::People.",
                "mappingProvider: probe::Person."), "probe::ViaProduct"), "Can't find data product 'probe::Person'");
    }

    /** {@code model} refused by a strict compile, naming the mapping that includes the data space. */
    private static void refused(String model, String expected) {
        com.legend.error.ModelException e = assertThrows(com.legend.error.ModelException.class,
                () -> com.legend.Compiler.compileModel(model));
        assertTrue(e.getMessage().contains(expected), e.getMessage());
        assertEquals("probe::ViaProduct", e.element(), e.getMessage());
    }

    @Test
    void aMappingLanguageMappingOverALibraryIncludesNoneOfTheLibrarysMappings() {
        // a library is a layer of its own (Compiler.compileModel(model, library)) that holds its mappings expanded,
        // never as the surfaces a mapping-language mapping's include is read as in Phase E: such an include of one, by
        // name or through a data space, is refused by name, as the library's contract refuses what the layer cannot
        // answer as the one text would. The one text answers both.
        for (String include : List.of("include probe::PersonMapping", "include dataspace probe::PersonSpace")) {
            String own = model("""
                    ###Mapping
                    Mapping probe::ViaLibrary
                    (
                      %s
                    )
                    """.formatted(include), "probe::ViaLibrary").substring(MODEL.length());
            RuntimeException e = assertThrows(RuntimeException.class,
                    () -> com.legend.Compiler.compileModel(onTheLane(own), onTheLane(MODEL)));
            assertTrue(e.getMessage().contains("mapping 'probe::ViaLibrary' includes the library's mapping"
                    + " 'probe::PersonMapping'"), e.getMessage());
            assertEquals(List.of("Ann", "Bob"),
                    rows(MODEL + own, "probe::Person.all()->project([p|$p.name], ['name'])->sort('name')"));
            // a name the model and the library both define is refused first, as the one text refuses it (the
            // duplicate check before every refusal; PR #413's second review)
            String twice = own + "\n###Pure\nClass probe::Person { name: String[1]; }\n";
            RuntimeException layered = assertThrows(RuntimeException.class,
                    () -> com.legend.Compiler.compileModel(onTheLane(twice), onTheLane(MODEL)));
            assertTrue(layered.getMessage().contains("Duplicated element 'probe::Person'"), layered.getMessage());
            RuntimeException one = assertThrows(RuntimeException.class,
                    () -> com.legend.Compiler.compileModel(onTheLane(twice + MODEL)));
            assertTrue(one.getMessage().contains("Duplicated element 'probe::Person'"), one.getMessage());
        }
    }

    /** A function-form mapping of lite's own grammar (its declared extension, OwnDialectCensusTest's host) that includes
     *  the mapping behind the people. */
    private static final String FUNCTION_FORM = """
            ###Pure
            Class own::Name
            {
              n: String[1];
            }

            ###Mapping
            Mapping own::Names
            (
              include probe::PersonMapping
              *own::Name: Pure { probe::Person.all()->map(p|^own::Name(n = $p.name)) }
            )

            ###Runtime
            Runtime own::RT { mappings: [ own::Names ]; connections: [ probe::DB: [ c: probe::Conn ] ]; }
            """;

    @Test
    void aFunctionFormMappingOverALibraryIncludesTheLibrarysMappingAsTheOneTextDoes() {
        // a function-form mapping's include is read after Phase E, from the mapping the layer holds expanded: over a
        // library it answers the one text's rows, by name and through a data space (PR #413's second review: the first
        // fix refused it, where main answered it)
        for (String own : List.of(FUNCTION_FORM, FUNCTION_FORM.replace("include probe::PersonMapping",
                "include dataspace probe::PersonSpace"))) {
            String query = "own::Name.all()->project([x|$x.n], ['n'])->sort('n')";
            com.legend.compiler.element.ModelContext layered = com.legend.Compiler.compileModel(
                    LaneFloor.model(onTheLane(own), conn), LaneFloor.model(onTheLane(MODEL), conn));
            assertEquals(List.of("Ann", "Bob"), rows(Lean.run(com.legend.Compiler.query(layered, query), "own::RT",
                    conn)), own);
            assertEquals(List.of("Ann", "Bob"), rows(Lean.established(onTheLane(MODEL + own), query, "own::RT", conn)),
                    own);
        }
    }

    @Test
    void aMappingTheModelAndTheLibraryBothDefineIsRefusedAsTheOneTextRefusesIt() {
        // a model's mapping under the name of one of the library's: a copy word for word, one of the name that maps
        // another class, and a function-form one. The library's mappings join the layer expanded, and their names take
        // their slots as it joins, so each is "Duplicated element" before it expands, as in the one text (PR #416,
        // PARK-25's mapping part: before it, the two in the mapping language compiled, and a query through the name
        // then failed or answered from the wrong mapping; PR #416's reviews hold the runs)
        String persons = """

                ###Mapping
                Mapping probe::PersonMapping
                (
                  *probe::Person: Relational
                  {
                    ~mainTable [probe::DB] PERSON
                    name: [probe::DB] PERSON.NAME,
                    firmId: [probe::DB] PERSON.FIRM_ID
                  }
                )
                """;
        String firms = """

                ###Mapping
                Mapping probe::PersonMapping
                (
                  *probe::Firm: Relational
                  {
                    ~mainTable [probe::DB] FIRM
                    id: [probe::DB] FIRM.ID,
                    legalName: [probe::DB] FIRM.LEGAL_NAME
                  }
                )
                """;
        String functionForm = """

                ###Pure
                Class own::Name
                {
                  n: String[1];
                }

                ###Mapping
                Mapping probe::PersonMapping
                (
                  *own::Name: Pure { probe::Firm.all()->map(f|^own::Name(n = $f.legalName)) }
                )
                """;
        for (String own : List.of(persons, firms, functionForm)) {
            RuntimeException layered = assertThrows(RuntimeException.class,
                    () -> com.legend.Compiler.compileModel(onTheLane(own), onTheLane(MODEL)));
            assertTrue(layered.getMessage().contains("Duplicated element 'probe::PersonMapping'"),
                    own + layered.getMessage());
            RuntimeException one = assertThrows(RuntimeException.class,
                    () -> com.legend.Compiler.compileModel(onTheLane(own + MODEL)));
            assertTrue(one.getMessage().contains("Duplicated element 'probe::PersonMapping'"), own + one.getMessage());
        }
    }

    @Test
    void aCleanSheetMappingReadsAnIncludedDataSpaceAsALegacyOneDoes() {
        // a mapping of function bindings (lite's clean sheet, built here as its record: its text is lite's own grammar)
        // includes the mapping the data space names, in its place
        com.legend.model.ParsedModel parsed = parsed(MODEL);
        List<com.legend.model.PackageableElement> elements = new java.util.ArrayList<>(parsed.elements());
        elements.add(new com.legend.model.CleanSheetMappingDefinition("probe::CleanSheet",
                List.of(com.legend.model.MappingInclude.ofDataSpace("probe::FirmSpace")), List.of(), List.of(),
                List.of()));
        com.legend.compiler.DataSpaceIncludes.Resolved resolved = com.legend.compiler.DataSpaceIncludes.resolve(
                new com.legend.model.ParsedModel(elements, parsed.imports()), List.of());
        assertEquals(List.of(), resolved.refused());
        assertEquals(List.of(new com.legend.model.MappingInclude("probe::FirmMapping", List.of())),
                resolved.model().elements().stream()
                        .filter(el -> el.qualifiedName().equals("probe::CleanSheet"))
                        .map(el -> ((com.legend.model.CleanSheetMappingDefinition) el).includes())
                        .findFirst().orElseThrow());
    }

    @Test
    void aDefaultContextWithNoMappingIsRefused() {
        // the text's grammar refuses a context naming neither a mapping nor a provider; a model's records can hold
        // one (the JSON reader reads it), and an include of its data space is refused in lite's words
        com.legend.model.ParsedModel parsed = parsed(model("""
                ###Mapping
                Mapping probe::ViaSpace
                (
                  include dataspace probe::PersonSpace
                )
                """, "probe::ViaSpace"));
        List<com.legend.model.PackageableElement> withoutMapping = parsed.elements().stream()
                .map(el -> el instanceof com.legend.model.DataSpaceDefinition ds
                        && ds.qualifiedName().equals("probe::PersonSpace") ? withoutMappings(ds) : el)
                .toList();
        List<com.legend.error.ModelException> refused = com.legend.compiler.DataSpaceIncludes.resolve(
                new com.legend.model.ParsedModel(withoutMapping, parsed.imports()), List.of()).refused();
        assertEquals(1, refused.size(), refused.toString());
        assertEquals("probe::ViaSpace", refused.get(0).element());
        assertTrue(refused.get(0).getMessage().contains("The execution context 'default' of data space"
                + " probe::PersonSpace names no mapping"), refused.get(0).getMessage());
    }

    /** {@code text} parsed as a module's one source is. */
    private static com.legend.model.ParsedModel parsed(String text) {
        return com.legend.Compiler.parseSources(List.of(new com.legend.Compiler.ModelSource("m.pure", text))).model();
    }

    private static com.legend.model.DataSpaceDefinition withoutMappings(com.legend.model.DataSpaceDefinition ds) {
        return new com.legend.model.DataSpaceDefinition(ds.qualifiedName(), ds.executionContexts().stream()
                .map(c -> new com.legend.model.DataSpaceDefinition.ExecutionContext(c.name(), c.title(),
                        c.description(), null, null, c.defaultRuntime(), c.testDataSource()))
                .toList(), ds.defaultExecutionContext(), ds.title(), ds.description(), ds.executables(),
                ds.diagrams(), ds.supportInfoSource(), ds.elements(), ds.stereotypes());
    }

    @Test
    void aDataSpaceAndTheMappingBehindItIncludedTogetherAreOneIncludeTwice() {
        // legend-engine's words: it reads the include of the data space as the mapping it names (run 2026-12-20)
        RuntimeException e = assertThrows(RuntimeException.class, () -> com.legend.Compiler.compileModel(model("""
                ###Mapping
                Mapping probe::Twice
                (
                  include probe::PersonMapping
                  include dataspace probe::PersonSpace
                )
                """, "probe::Twice")));
        assertTrue(e.getMessage().contains("Duplicated mapping include 'probe::PersonMapping' in mapping 'probe::Twice'"),
                e.getMessage());
    }
}
