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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE RELATIONAL MAPPING RULES LEGEND-ENGINE HOLDS AT COMPILE, which lite let through until 2026-12-19: its own
 * compile tests ({@code TestRelationalCompilationFromGrammar} at the pin, 4.145.0), run through the real engine,
 * legend-pure and lite ({@code docs/records/normalizer-on-demand-2026-12-16/probes/engine-compile-tests}). Each model
 * is in that test's shape (a model that compiles, and the swap that breaks it), and each sentence the engine's:
 * <ul>
 *   <li>{@code testInnerJoinReferenceInRelationalMapping}: a property's first join written with a join type;</li>
 *   <li>{@code testFaultyRelationalMapping}, call 4: an association mapping's line naming a property the association
 *       does not have;</li>
 *   <li>{@code testFaultyRelationalMapping}, call 8: a line inside an embedded mapping naming a property its class
 *       does not have.</li>
 * </ul>
 * The model's errors, raised when the mapping is built, used or not, on every edition.
 */
class EngineRelationalRulesTest {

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

    // ---- a property's first join (testInnerJoinReferenceInRelationalMapping)

    /** The test's call 1, which legend-engine compiles: a join type on the chain's second join. */
    private static final String JOIN_TYPES = """
            Class simple::Person
            {
              firstName: String[1];
              lastName: String[1];
              age: Integer[1];
            }

            Class simple::Firm
            {
              employees: simple::Person[*];
              legalName: String[1];
            }

            ###Relational
            Database simple::dbInc
            (
              Table personTable
              (
                ID INTEGER PRIMARY KEY,
                FIRSTNAME VARCHAR(200),
                LASTNAME VARCHAR(200),
                AGE INTEGER,
                ADDRESSID INTEGER,
                FIRMID INTEGER,
                MANAGERID INTEGER
              )
              Table firmTable
              (
                ID INTEGER PRIMARY KEY,
                LEGALNAME VARCHAR(200),
                ADDRESSID INTEGER,
                CEOID INTEGER
              )
              Table PersonToFirm(PERSONID INT PRIMARY KEY, FIRMID INT PRIMARY KEY)
              Join Firm_Person(firmTable.ID = personTable.FIRMID)
              Join Person_PersonFirm(personTable.ID = PersonToFirm.PERSONID)
              Join Firm_PersonFirm(firmTable.ID = PersonToFirm.FIRMID)
            )

            ###Mapping
            Mapping simple::simpleRelationalMappingInc
            (
              simple::Person: Relational
              {
                ~mainTable [simple::dbInc]personTable
                firstName: [simple::dbInc]personTable.FIRSTNAME
              }
              simple::Firm[simple_Firm]: Relational
              {
                ~mainTable [simple::dbInc]firmTable
                employees: [simple::dbInc] @Firm_PersonFirm > (INNER) [simple::dbInc] @Person_PersonFirm
              }
            )
            """;

    private static final String CHAIN =
            "employees: [simple::dbInc] @Firm_PersonFirm > (INNER) [simple::dbInc] @Person_PersonFirm";

    @Test
    @DisplayName("a join type on a later join of a chain compiles")
    void aJoinTypeOnALaterJoinCompiles() {
        assertNotNull(Compiler.compileModel(JOIN_TYPES));
    }

    @Test
    @DisplayName("a join type on a property's first join is refused, in legend-engine's words")
    void aJoinTypeOnTheFirstJoinIsRefused() {
        for (String line : new String[] {
                // the test's call 2, as it writes it
                "employees: [simple::dbInc] (INNER) @Firm_Person > (INNER) [simple::dbInc] @Firm_Person",
                // the chain that compiles, its first join typed
                "employees: [simple::dbInc] (INNER) @Firm_PersonFirm > (INNER) [simple::dbInc] @Person_PersonFirm",
                // a single join
                "employees: [simple::dbInc] (OUTER) @Firm_Person"}) {
            ModelException e = refused(with(JOIN_TYPES, CHAIN, line));
            assertEquals(CompileKind.FIRST_JOIN_TYPED, e.kind(), line + ": " + e.getMessage());
            assertTrue(e.getMessage().contains("Do not support specifying join type for the first join in the"
                    + " classMapping."), e.getMessage());
            assertEquals("simple::simpleRelationalMappingInc", e.element());
        }
    }

    @Test
    @DisplayName("a typed first join of a column read through joins is refused too")
    void aTypedFirstJoinBeforeAColumnIsRefused() {
        ModelException e = refused(with(JOIN_TYPES, "  legalName: String[1];\n",
                "  legalName: String[1];\n  firstEmployee: String[0..1];\n",
                CHAIN, CHAIN + ",\n    firstEmployee: [simple::dbInc] (INNER) @Firm_Person | personTable.FIRSTNAME"));
        assertEquals(CompileKind.FIRST_JOIN_TYPED, e.kind(), e.getMessage());
    }

    @Test
    @DisplayName("a typed first join is refused wherever a class mapping's line navigates: a function's argument, a"
            + " local property")
    void aTypedFirstJoinInsideALineIsRefused() {
        for (String line : new String[] {
                "firstEmployee: concat([simple::dbInc] (INNER) @Firm_Person | personTable.FIRSTNAME, 'x')",
                "+firstEmployee: String[0..1]: [simple::dbInc] (INNER) @Firm_Person | personTable.FIRSTNAME"}) {
            String model = with(JOIN_TYPES, "  legalName: String[1];\n",
                    "  legalName: String[1];\n  firstEmployee: String[0..1];\n", CHAIN, CHAIN + ",\n    " + line);
            ModelException e = refused(model);
            assertEquals(CompileKind.FIRST_JOIN_TYPED, e.kind(), line + ": " + e.getMessage());
            // and untyped, the same line compiles
            assertNotNull(Compiler.compileModel(model.replace("(INNER) @Firm_Person |", "@Firm_Person |")), line);
        }
    }

    // ---- an association mapping's lines and an embedded mapping's (testFaultyRelationalMapping, calls 4 and 8)

    private static final String FIRM = """
            Class model::Person
            {
              firstName: String[1];
            }

            Class model::LegalEntity
            {
              legalName: String[1];
            }

            Class model::Firm extends model::LegalEntity
            {
              employee: model::Person[0..1];
            }

            Association model::Employment
            {
              firm: model::Firm[0..1];
              employees: model::Person[*];
            }

            ###Relational
            Database model::relational::tests::dbInc
            (
              Table personTable (ID INT PRIMARY KEY, FIRSTNAME VARCHAR(200), FIRMID INT)
              Table firmTable (ID INT PRIMARY KEY, LEGALNAME VARCHAR(200))
              Join Firm_Person(firmTable.ID = personTable.FIRMID)
            )

            ###Mapping
            Mapping model::myRelationalMapping
            (
              model::Person: Relational
              {
                firstName: [model::relational::tests::dbInc]personTable.FIRSTNAME
              }
              model::Firm: Relational
              {
                legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,
                employee(
                   firstName: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME
                )
              }
              model::Employment : Relational
              {
                 AssociationMapping
                 (
                    employees : [model::relational::tests::dbInc]@Firm_Person,
                    firm : [model::relational::tests::dbInc]@Firm_Person
                 )
              }
            )
            """;

    @Test
    @DisplayName("the association mapping and the embedded mapping, each line a property of its own, compile")
    void theCleanModelCompiles() {
        assertNotNull(Compiler.compileModel(FIRM));
    }

    @Test
    @DisplayName("an association mapping's line naming a property the association does not have is refused")
    void anUnknownAssociationPropertyIsRefused() {
        ModelException e = refused(with(FIRM, "        employees : [model::relational::tests::dbInc]@Firm_Person,",
                "        missingAssociationProperty : [model::relational::tests::dbInc]@Firm_Person,"));
        assertEquals(CompileKind.MISSING_ASSOCIATION_PROPERTY, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Can't find property 'missingAssociationProperty' in association"
                + " 'model::Employment'"), e.getMessage());
        assertEquals("model::myRelationalMapping", e.element());
    }

    @Test
    @DisplayName("a line inside an embedded mapping naming a property its class does not have is refused")
    void anUnknownEmbeddedPropertyIsRefused() {
        ModelException e = refused(with(FIRM,
                "       firstName: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME",
                "       missingEmbeddedProperty: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME"));
        assertEquals(CompileKind.MISSING_PROPERTY_IN_HIERARCHY, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Can't find property 'missingEmbeddedProperty' in [Person, Any]"),
                e.getMessage());
        assertEquals("model::myRelationalMapping", e.element());
    }

    @Test
    @DisplayName("a typed first join inside an embedded mapping is refused; on an association mapping's line it"
            + " compiles, as on legend-engine")
    void aTypedFirstJoinInAnEmbeddedOrAnAssociationMapping() {
        ModelException e = refused(with(FIRM,
                "       firstName: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME",
                "       firstName: [model::relational::tests::dbInc](INNER) @Firm_Person| personTable.FIRSTNAME"));
        assertEquals(CompileKind.FIRST_JOIN_TYPED, e.kind(), e.getMessage());
        // legend-engine holds the rule of a class mapping's lines alone (validatePropertyMappings)
        assertNotNull(Compiler.compileModel(with(FIRM,
                "        employees : [model::relational::tests::dbInc]@Firm_Person,",
                "        employees : [model::relational::tests::dbInc](INNER) @Firm_Person,")));
    }

    @Test
    @DisplayName("a line of a set naming a property its class does not have is refused in the same sentence")
    void anUnknownPropertyOfASetIsRefused() {
        ModelException e = refused(with(FIRM,
                "    legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,",
                "    legalNome: [model::relational::tests::dbInc]firmTable.LEGALNAME,"));
        assertEquals(CompileKind.MISSING_PROPERTY_IN_HIERARCHY, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Can't find property 'legalNome' in [Firm, LegalEntity, Any]"),
                e.getMessage());
    }

    /** {@link #FIRM} with {@code model::Person} under two supertypes that meet: legend-pure's resolution order of
     *  it is Person, A, C, B, D (a breadth-first walk would say Person, A, B, C, D). */
    private static final String HIERARCHY = with(FIRM, """
            Class model::Person
            {
              firstName: String[1];
            }
            """, """
            Class model::D { d: String[0..1]; }
            Class model::C extends model::D { c: String[0..1]; }
            Class model::A extends model::C { a: String[0..1]; }
            Class model::B extends model::D { b: String[0..1]; }
            Class model::Person extends model::A, model::B
            {
              firstName: String[1];
            }
            """);

    @Test
    @DisplayName("the sentence lists the class's supertypes in legend-pure's resolution order; an inherited property"
            + " compiles")
    void theSentenceListsTheHierarchyInResolutionOrder() {
        String line = "       firstName: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME";
        assertNotNull(Compiler.compileModel(with(HIERARCHY, line, line.replace("firstName:", "d:"))));
        ModelException e = refused(with(HIERARCHY, line, line.replace("firstName:", "nope:")));
        // legend-engine, run on this model: "Can't find property 'nope' in [Person, A, C, B, D, Any]"
        assertTrue(e.getMessage().contains("Can't find property 'nope' in [Person, A, C, B, D, Any]"), e.getMessage());
    }

    @Test
    @DisplayName("inside an embedded mapping an association's end is a property of the class; a derived property is"
            + " not")
    void anAssociationEndIsAPropertyAndADerivedPropertyIsNot() {
        String line = "       firstName: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME";
        assertNotNull(Compiler.compileModel(with(FIRM, line,
                line + ",\n       firm: [model::relational::tests::dbInc]@Firm_Person")));
        ModelException e = refused(with(FIRM, "  firstName: String[1];\n}",
                "  firstName: String[1];\n  shout() { $this.firstName + '!' }: String[1];\n}", line,
                line + ",\n       shout: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME"));
        assertTrue(e.getMessage().contains("Can't find property 'shout' in [Person, Any]"), e.getMessage());
    }

    // ---- a class that writes Any as its supertype (the real engine, 2026-12-19)

    @Test
    @DisplayName("a mapped class that writes Any as its supertype compiles, as legend-engine compiles it")
    void aMappedClassThatExtendsAnyCompiles() {
        // legend-engine, run on each: compiles. Lite failed inside ("class unresolved on a hierarchy walk"), a 500
        // at its routes: on the class's own set, on a subclass's, and with Any beside another supertype
        for (String any : List.of("meta::pure::metamodel::type::Any", "Any")) {
            String person = with(FIRM, "model::Person\n{", "model::Person extends " + any + "\n{");
            assertNotNull(Compiler.compileModel(person), any);
            assertNotNull(Compiler.compileModel(with(person, "::LegalEntity\n{\n  legalName",
                    "::LegalEntity extends " + any + "\n{\n  legalName")), any);
            assertNotNull(Compiler.compileModel(with(FIRM, "model::Firm extends model::LegalEntity\n{",
                    "model::Firm extends model::LegalEntity, " + any + "\n{")), any);
            // and where a line asks whether a class is milestoned (an edge point's name), its hierarchy walked
            String line = "        firm : [model::relational::tests::dbInc]@Firm_Person";
            assertNotNull(Compiler.compileModel(with(MILESTONED_END, "::LegalEntity\n{\n  legalName",
                    "::LegalEntity extends " + any + "\n{\n  legalName", line,
                    line.replace("firm :", "firmAllVersions :"))), any);
            // a set's line naming an edge point is the refusal it is without Any (lite's own, below), no failure
            // inside
            ModelException e = refused(with(MILESTONED_END, "::LegalEntity\n{\n  legalName: String[1];\n}",
                    "::LegalEntity extends " + any + "\n{\n  legalName: String[1];\n  firm: model::Firm[0..1];\n}",
                    "    legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,",
                    "    legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,\n"
                            + "    firmAllVersions: [model::relational::tests::dbInc]firmTable.LEGALNAME,"));
            assertTrue(e.getMessage().contains("PropertyMapping 'firmAllVersions' references property not declared"),
                    e.getMessage());
        }
    }

    /** Two classes that write Any as their supertype, one inherited from and one embedded. */
    private static final String UNDER_ANY = """
            Class model::Top extends Any
            {
              top: String[0..1];
            }

            Class model::Person extends model::Top
            {
              name: String[0..1];
              firm: model::Firm[0..1];
            }

            Class model::Firm extends Any
            {
              legal: String[0..1];
            }

            ###Relational
            Database model::DB
            (
              Table T (ID INT PRIMARY KEY, NAME VARCHAR(20), LEGAL VARCHAR(20))
            )

            ###Mapping
            Mapping model::M
            (
              model::Person: Relational
              {
                ~mainTable [model::DB]T
                name: [model::DB]T.NAME,
                top: [model::DB]T.NAME,
                firm
                (
                  legal: [model::DB]T.LEGAL
                )
              }
            )
            """;

    @Test
    @DisplayName("a property no class has, under a class that writes Any, is refused in legend-engine's sentence")
    void aMissingPropertyUnderAnyIsRefusedNotAFailureInside() {
        // legend-engine, run on each: "[Person, Top, Any]" and "[Firm, Any]", Any once whether written or not. Lite
        // failed inside where a lookup climbed past the last class that could hold the name
        for (String any : List.of("Any", "meta::pure::metamodel::type::Any")) {
            String model = with(UNDER_ANY, "extends Any", "extends " + any);
            assertNotNull(Compiler.compileModel(model), any);
            ModelException onTheSet = refused(with(model, "    top: [model::DB]T.NAME,",
                    "    nope: [model::DB]T.NAME,"));
            assertTrue(onTheSet.getMessage().contains("Can't find property 'nope' in [Person, Top, Any]"),
                    onTheSet.getMessage());
            ModelException embedded = refused(with(model, "      legal: [model::DB]T.LEGAL",
                    "      nope: [model::DB]T.LEGAL"));
            assertTrue(embedded.getMessage().contains("Can't find property 'nope' in [Firm, Any]"),
                    embedded.getMessage());
        }
    }

    // ---- a milestoned class's property, named by its edge point (the real engine, 2026-12-19)

    /** {@link #FIRM} with the firm milestoned: legend-pure generates {@code firmAllVersions} beside {@code firm}. */
    private static final String MILESTONED_END = with(FIRM, "model::Firm extends model::LegalEntity",
            "<<temporal.businesstemporal>> model::Firm extends model::LegalEntity",
            "  Table firmTable (ID INT PRIMARY KEY, LEGALNAME VARCHAR(200))",
            "  Table firmTable (milestoning(business(BUS_FROM = from_z, BUS_THRU = thru_z)) ID INT PRIMARY KEY,"
                    + " LEGALNAME VARCHAR(200), from_z DATE, thru_z DATE)");

    @Test
    @DisplayName("an association mapping's line may name a milestoned end by its edge point, and no other end so")
    void anAssociationLineMayNameAMilestonedEndsEdgePoint() {
        String line = "        firm : [model::relational::tests::dbInc]@Firm_Person";
        assertNotNull(Compiler.compileModel(MILESTONED_END));
        assertNotNull(Compiler.compileModel(with(MILESTONED_END, line, line.replace("firm :", "firmAllVersions :"))));
        // the end's class is not milestoned: legend-engine refuses the name
        ModelException e = refused(with(FIRM, line, line.replace("firm :", "firmAllVersions :")));
        assertEquals(CompileKind.MISSING_ASSOCIATION_PROPERTY, e.kind(), e.getMessage());
        assertTrue(e.getMessage().contains("Can't find property 'firmAllVersions' in association"
                + " 'model::Employment'"), e.getMessage());
    }

    @Test
    @DisplayName("a line inside an embedded mapping may name a milestoned class's property by its edge point")
    void anEmbeddedLineMayNameAnEdgePoint() {
        String model = with(FIRM, """
                Class model::Person
                {
                  firstName: String[1];
                }
                """, """
                Class <<temporal.businesstemporal>> model::Desk { name: String[1]; }
                Class model::Person
                {
                  firstName: String[1];
                  desk: model::Desk[0..1];
                }
                """, "  Table firmTable (ID INT PRIMARY KEY, LEGALNAME VARCHAR(200))", """
                  Table firmTable (ID INT PRIMARY KEY, LEGALNAME VARCHAR(200))
                  Table deskTable
                  (
                    milestoning(business(BUS_FROM = from_z, BUS_THRU = thru_z))
                    ID INT PRIMARY KEY, NAME VARCHAR(200), FIRMID INT, from_z DATE, thru_z DATE
                  )
                  Join Firm_Desk(firmTable.ID = deskTable.FIRMID)""", "  model::Person: Relational\n  {", """
                  model::Desk: Relational
                  {
                    name: [model::relational::tests::dbInc]deskTable.NAME
                  }
                  model::Person: Relational
                  {""");
        String line = "       firstName: [model::relational::tests::dbInc]@Firm_Person| personTable.FIRSTNAME";
        assertNotNull(Compiler.compileModel(with(model, line,
                line + ",\n       desk: [model::relational::tests::dbInc]@Firm_Desk")));
        assertNotNull(Compiler.compileModel(with(model, line,
                line + ",\n       deskAllVersions: [model::relational::tests::dbInc]@Firm_Desk")));
        // a property whose class is not milestoned has no edge point
        ModelException e = refused(with(model, line,
                line + ",\n       firstNameAllVersions: [model::relational::tests::dbInc]@Firm_Person|"
                        + " personTable.FIRSTNAME"));
        assertTrue(e.getMessage().contains("Can't find property 'firstNameAllVersions' in [Person, Any]"),
                e.getMessage());
    }

    @Test
    @DisplayName("a set's line naming a milestoned property by its edge point is refused as before, in lite's words")
    void aSetLineNamingAnEdgePointIsRefusedAsBefore() {
        // legend-engine compiles the line; lite carries no edge point on a set's line yet (a valid model it turns
        // away), and says so in its own sentence, never in legend-engine's for a model it compiles
        ModelException e = refused(with(MILESTONED_END,
                "    legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,",
                "    legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,\n"
                        + "    firmAllVersions: [model::relational::tests::dbInc]firmTable.LEGALNAME,",
                "Class model::LegalEntity\n{\n  legalName: String[1];\n}",
                "Class model::LegalEntity\n{\n  legalName: String[1];\n  firm: model::Firm[0..1];\n}"));
        assertTrue(e.getMessage().contains("PropertyMapping 'firmAllVersions' references property not declared on"
                + " class 'model::Firm'"), e.getMessage());
    }

    @Test
    @DisplayName("a typed first join on an otherwise mapping's join is refused; untyped, it compiles")
    void aTypedFirstJoinOnAnOtherwiseJoinIsRefused() {
        String otherwise = with(FIRM, "personTable.FIRSTNAME\n    )\n", "personTable.FIRSTNAME\n    )"
                + " Otherwise ([model_Person]: [model::relational::tests::dbInc]@Firm_Person)\n");
        assertNotNull(Compiler.compileModel(otherwise));
        ModelException e = refused(with(otherwise, "]: [model::relational::tests::dbInc]@Firm_Person)",
                "]: [model::relational::tests::dbInc](INNER) @Firm_Person)"));
        assertEquals(CompileKind.FIRST_JOIN_TYPED, e.kind(), e.getMessage());
    }

    @Test
    @DisplayName("a mapping with both mistakes is refused for the name, as legend-engine's first pass refuses it")
    void theNameIsRefusedBeforeTheJoin() {
        ModelException e = refused(with(FIRM,
                "    legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,",
                "    legalNome: [model::relational::tests::dbInc](INNER) @Firm_Person| personTable.FIRSTNAME,"));
        assertEquals(CompileKind.MISSING_PROPERTY_IN_HIERARCHY, e.kind(), e.getMessage());
        // and a typed join on a line before the unknown name's
        ModelException before = refused(with(FIRM,
                "    legalName: [model::relational::tests::dbInc]firmTable.LEGALNAME,",
                "    legalName: [model::relational::tests::dbInc](INNER) @Firm_Person| personTable.FIRSTNAME,\n"
                        + "    legalNome: [model::relational::tests::dbInc]firmTable.LEGALNAME,"));
        assertEquals(CompileKind.MISSING_PROPERTY_IN_HIERARCHY, before.kind(), before.getMessage());
    }

    // ---- an AggregationAware mapping's views (the real engine, 2026-12-19)

    private static final String AGGREGATION_AWARE = """
            Class reporting::TradeFact { bookId: Integer[1]; notional: Float[1]; bookName: String[0..1]; }
            ###Relational
            Database store::DB
            (
              Table TRADE (TRADE_ID INTEGER PRIMARY KEY, BOOK_ID INTEGER, NOTIONAL FLOAT)
              Table TRADE_BY_BOOK (BOOK_ID INTEGER PRIMARY KEY, TOTAL_NOTIONAL FLOAT)
              Table BOOK (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Join Trade_Book(TRADE.BOOK_ID = BOOK.ID)
              Join Agg_Book(TRADE_BY_BOOK.BOOK_ID = BOOK.ID)
            )
            ###Mapping
            Mapping reporting::AggregationAwareMapping
            (
                *reporting::TradeFact: AggregationAware
                {
                    Views:
                    [
                        (
                            ~modelOperation:
                            {
                                ~canAggregate false,
                                ~groupByFunctions
                                (
                                    $this.bookId
                                ),
                                ~aggregateValues
                                (
                                    ( ~mapFn: $this.notional, ~aggregateFn: $mapped->sum() )
                                )
                            },
                            ~aggregateMapping: Relational
                            {
                                ~mainTable [store::DB] TRADE_BY_BOOK
                                bookId: [store::DB] TRADE_BY_BOOK.BOOK_ID,
                                notional: [store::DB] TRADE_BY_BOOK.TOTAL_NOTIONAL,
                                bookName: [store::DB] @Agg_Book | BOOK.NAME
                            }
                        )
                    ],
                    ~mainMapping: Relational
                    {
                        ~mainTable [store::DB] TRADE
                        bookId: [store::DB] TRADE.BOOK_ID,
                        notional: [store::DB] TRADE.NOTIONAL,
                        bookName: [store::DB] @Trade_Book | BOOK.NAME
                    }
                }
            )
            """;

    @Test
    @DisplayName("a view of an AggregationAware mapping is a relational set of the class, held to the same rules")
    void anAggregationAwareViewIsHeldToTheRules() {
        assertNotNull(Compiler.compileModel(AGGREGATION_AWARE));
        for (String join : new String[] {"@Trade_Book", "@Agg_Book"}) {
            ModelException e = refused(with(AGGREGATION_AWARE, "bookName: [store::DB] " + join,
                    "bookName: [store::DB] (INNER) " + join));
            assertEquals(CompileKind.FIRST_JOIN_TYPED, e.kind(), join + ": " + e.getMessage());
        }
        ModelException e = refused(with(AGGREGATION_AWARE, "bookName: [store::DB] @Agg_Book",
                "bookNome: [store::DB] @Agg_Book"));
        assertTrue(e.getMessage().contains("Can't find property 'bookNome' in [TradeFact, Any]"), e.getMessage());
    }
}
