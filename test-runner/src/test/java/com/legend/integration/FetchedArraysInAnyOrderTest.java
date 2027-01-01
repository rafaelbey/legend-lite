// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.AssertFailed;
import com.legend.exec.Sessions;
import com.legend.sql.DialectCapability;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Program;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * A fetched document's arrays under {@code assertJsonStringsEqual}, by both judges: one the program gives no order is
 * compared in any order, at every depth and in every form a child is written in; one it sorts, or reads from a
 * document, in its order. A wrong value fails whichever way its array is compared.
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class FetchedArraysInAnyOrderTest {

    private static final String MODEL = """
            ###Pure
            Class t::Firm { id: Integer[1]; name: String[1]; people: t::Person[*]; names: String[*]; offices: t::Office[*]; }
            Class t::Person { name: String[1]; addresses: t::Address[*]; }
            Class t::Address { street: String[1]; }
            Class t::Pet { ID: Integer[1]; name: String[1]; }
            Class t::Dog extends t::Pet { toys: t::Toy[*]; }
            Class t::Cat extends t::Pet { lives: Integer[1]; }
            Class t::Toy { kind: String[1]; }
            Class t::Office { city: String[1]; visitors: t::Person[*]; }
            Class t::Ranked { name: String[1]; }
            Class t::Company { title: String[1]; staff: t::Person[*]; }
            Class t::RawFirm { name: String[1]; names: String[*]; }
            Class t::ReadFirm { name: String[1]; names: String[*]; }
            Association t::Staff { employer: t::Firm[0..1]; ranked: t::Ranked[*]; }
            Association t::Play { cat: t::Cat[0..1]; toys: t::Ranked[*]; }
            function t::byName(): meta::pure::metamodel::relation::Relation<Any>[1]
            {
              #>{t::DB.PERSON}#->sort(~NAME->ascending())
            }
            ###Relational
            Database t::DB
            (
              Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), CITY VARCHAR(20))
              Table PERSON (ID INTEGER PRIMARY KEY, FIRM INTEGER, NAME VARCHAR(20))
              Table ADDRESS (ID INTEGER PRIMARY KEY, PERSON INTEGER, STREET VARCHAR(20))
              Table DOG (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
              Table CAT (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), LIVES INTEGER)
              Table TOY (ID INTEGER PRIMARY KEY, DOG INTEGER, KIND VARCHAR(20))
              Join FirmPerson(FIRM.ID = PERSON.FIRM)
              Join PersonAddress(PERSON.ID = ADDRESS.PERSON)
              Join DogToy(DOG.ID = TOY.DOG)
            )
            ###Mapping
            Mapping t::M
            (
              *t::Firm[f]: Relational
              {
                ~mainTable [t::DB]FIRM
                id: [t::DB]FIRM.ID,
                name: [t::DB]FIRM.NAME,
                people[p]: [t::DB]@FirmPerson,
                names: [t::DB]@FirmPerson | PERSON.NAME,
                offices ( city: [t::DB]FIRM.CITY, visitors[p]: [t::DB]@FirmPerson )
              }
              *t::Person[p]: Relational
              {
                ~mainTable [t::DB]PERSON
                name: [t::DB]PERSON.NAME,
                addresses[a]: [t::DB]@PersonAddress
              }
              *t::Address[a]: Relational { ~mainTable [t::DB]ADDRESS street: [t::DB]ADDRESS.STREET }
              *t::Pet: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(dog, cat) }
              *t::Dog[dog]: Relational { ~mainTable [t::DB]DOG ID: [t::DB]DOG.ID, name: [t::DB]DOG.NAME, toys[toy]: [t::DB]@DogToy }
              *t::Cat[cat]: Relational { ~mainTable [t::DB]CAT ID: [t::DB]CAT.ID, name: [t::DB]CAT.NAME, lives: [t::DB]CAT.LIVES }
              *t::Toy[toy]: Relational { ~mainTable [t::DB]TOY kind: [t::DB]TOY.KIND }
              *t::Ranked[r]: Relation
              {
                ~func t::byName():Relation<Any>[1]
                name: NAME,
                +firmId: Integer[1]: FIRM
              }
              t::Staff: ModelJoin { {employer: t::Firm[1], ranked: t::Ranked[1] | $employer.id == $ranked.firmId} }
              t::Play: ModelJoin { {cat: t::Cat[1], toys: t::Ranked[1] | $cat.ID == $toys.firmId} }
            )
            Mapping t::Companies
            (
              include mapping t::M
              *t::Company: Pure { ~src t::Firm title: $src.name, staff: $src.people }
            )
            Mapping t::Documents
            (
              *t::ReadFirm: Pure { ~src t::RawFirm name: $src.name, names: $src.names }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M, t::Companies ]; connections: [ t::DB: [ c: t::C ] ]; }
            Runtime t::DocumentRT
            {
              mappings: [ t::Documents ];
              connections: [ t::DB: [ c: t::C ], ModelStore: [ j: #{ JsonModelConnection { class: t::RawFirm;
                url: 'data:application/json,[{"name":"Beta","names":["Mia"]},{"name":"Acme","names":["Zoe","Adam","Kim"]}]'; } }# ] ];
            }
            """.replace("type: DuckDB; specification: DuckDB { }; auth: Test;", LaneFloor.backend().connectionBody());

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture tables = Fixture.on(connection)) {
            tables.seed(Compiler.parseModel(MODEL).elements(), Map.of(
                    "FIRM", List.of(List.of("1", "Acme", "Oslo"), List.of("2", "Beta", "Rome"), List.of("3", "Cato", "Kyiv")),
                    "PERSON", List.of(List.of("1", "1", "Zoe"), List.of("2", "1", "Adam"), List.of("3", "1", "Kim"),
                            List.of("4", "2", "Mia")),
                    "ADDRESS", List.of(List.of("1", "1", "Elm"), List.of("2", "1", "Ash"), List.of("3", "3", "Oak"),
                            List.of("4", "3", "Fir")),
                    "DOG", List.of(List.of("1", "Rex")),
                    "CAT", List.of(List.of("1", "Tom", "9")),
                    "TOY", List.of(List.of("1", "1", "rope"), List.of("2", "1", "ball"))));
        }
    }

    @AfterEach
    void tearDown() {
        connection.close();
    }

    /** {@code expected} against {@code tree} fetched from {@code all}, judged by both judges. */
    private void judged(String all, String tree, String mapping, String expected) {
        String t = "#{" + tree + "}#";
        assertTrue(Program.run(MODEL, "|assertJsonStringsEqual('" + expected + "', " + all + "->graphFetch(" + t
                + ")->serialize(" + t + ")->from(" + mapping + "))", null, connection).passed());
    }

    private void passes(String all, String tree, String... documents) {
        for (String expected : documents) {
            judged(all, tree, "t::M, t::RT", expected);
        }
    }

    private String fails(String all, String tree, String expected) {
        return assertThrows(AssertFailed.class, () -> judged(all, tree, "t::M, t::RT", expected)).getMessage();
    }

    /** One firm, its query sorted: so each database compares the document whole, its child arrays in it. */
    private static final String ACME = "t::Firm.all()->filter(f|$f.name == 'Acme')->sortBy(f|$f.name)";

    @Test
    @DisplayName("a child array the program gives no order: in any order, the same elements the same times")
    void aChildArray() {
        String tree = "t::Firm{name,people{name}}";
        passes(ACME, tree, "[{\"name\":\"Acme\",\"people\":[{\"name\":\"Zoe\"},{\"name\":\"Adam\"},{\"name\":\"Kim\"}]}]",
                "[{\"name\":\"Acme\",\"people\":[{\"name\":\"Kim\"},{\"name\":\"Zoe\"},{\"name\":\"Adam\"}]}]",
                "[{\"people\":[{\"name\":\"Adam\"},{\"name\":\"Kim\"},{\"name\":\"Zoe\"}],\"name\":\"Acme\"}]");
        fails(ACME, tree, "[{\"name\":\"Acme\",\"people\":[{\"name\":\"Zoe\"},{\"name\":\"Adam\"}]}]");
        fails(ACME, tree, "[{\"name\":\"Acme\",\"people\":[{\"name\":\"Zoe\"},{\"name\":\"Adam\"},{\"name\":\"Adam\"}]}]");
        fails(ACME, tree, "[{\"name\":\"Acme\",\"people\":[{\"name\":\"Zoe\"},{\"name\":\"Adam\"},{\"name\":\"Tim\"}]}]");
    }

    /** On {@code lane}, whether {@code run} is refused for {@code what}, as it must be there today: its dialect does not
     *  write that yet. */
    private static boolean refusedOn(String lane, String what, Executable run) {
        if (!lane.equals(LaneFloor.lane())) {
            return false;
        }
        String refusal = assertThrows(DialectCapability.class, run, lane + " answers it now: remove this refusal").getMessage();
        assertTrue(refusal.startsWith(what + " reached a dialect without"), refusal);
        return true;
    }

    private static final String FIRM = "t::Firm{name,people{name}}";
    private static final String ACME_OF_THREE =
            "{\"name\":\"Acme\",\"people\":[{\"name\":\"Kim\"},{\"name\":\"Adam\"},{\"name\":\"Zoe\"}]}";
    private static final String BETA_OF_ONE = "{\"name\":\"Beta\",\"people\":[{\"name\":\"Mia\"}]}";
    private static final String CATO_OF_NONE = "{\"name\":\"Cato\",\"people\":[]}";

    @Test
    @DisplayName("below a sorted root of many: the root in its order, each child array in any")
    void belowASortedRoot() {
        String sorted = "t::Firm.all()->sortByReversed(f|$f.name)";
        passes(sorted, FIRM, "[" + CATO_OF_NONE + "," + BETA_OF_ONE + "," + ACME_OF_THREE + "]");
        fails(sorted, FIRM, "[" + ACME_OF_THREE + "," + BETA_OF_ONE + "," + CATO_OF_NONE + "]");
    }

    @Test
    @DisplayName("below an unsorted root of many: both in any order")
    void belowAnUnsortedRoot() {
        String same = "[" + CATO_OF_NONE + "," + ACME_OF_THREE + "," + BETA_OF_ONE + "]";
        if (refusedOn("h2", "UNNEST", () -> passes("t::Firm.all()", FIRM, same))) {
            return;
        }
        passes("t::Firm.all()", FIRM, same);
        fails("t::Firm.all()", FIRM, "[" + CATO_OF_NONE + "," + ACME_OF_THREE + "," + ACME_OF_THREE + "]");
    }

    @Test
    @DisplayName("an array in an array")
    void anArrayInAnArray() {
        String tree = "t::Firm{people{name,addresses{street}}}";
        passes(ACME, tree, "[{\"people\":[{\"name\":\"Kim\",\"addresses\":[{\"street\":\"Fir\"},{\"street\":\"Oak\"}]},"
                + "{\"name\":\"Adam\",\"addresses\":[]},"
                + "{\"name\":\"Zoe\",\"addresses\":[{\"street\":\"Ash\"},{\"street\":\"Elm\"}]}]}]");
        fails(ACME, tree, "[{\"people\":[{\"name\":\"Kim\",\"addresses\":[{\"street\":\"Fir\"},{\"street\":\"Elm\"}]},"
                + "{\"name\":\"Adam\",\"addresses\":[]},"
                + "{\"name\":\"Zoe\",\"addresses\":[{\"street\":\"Ash\"},{\"street\":\"Oak\"}]}]}]");
    }

    @Test
    @DisplayName("an array of plain values")
    void plainValues() {
        passes(ACME, "t::Firm{names}", "[{\"names\":[\"Kim\",\"Zoe\",\"Adam\"]}]");
        fails(ACME, "t::Firm{names}", "[{\"names\":[\"Kim\",\"Zoe\",\"Tim\"]}]");
    }

    @Test
    @DisplayName("an array below an embedded object")
    void belowAnEmbeddedObject() {
        passes(ACME, "t::Firm{offices{city,visitors{name}}}",
                "[{\"offices\":[{\"city\":\"Oslo\",\"visitors\":[{\"name\":\"Kim\"},{\"name\":\"Zoe\"},{\"name\":\"Adam\"}]}]}]");
        fails(ACME, "t::Firm{offices{city,visitors{name}}}",
                "[{\"offices\":[{\"city\":\"Oslo\",\"visitors\":[{\"name\":\"Kim\"},{\"name\":\"Zoe\"}]}]}]");
    }

    @Test
    @DisplayName("an array of a subtype")
    void ofASubtype() {
        String tree = "t::Pet{ID,name,->subType(@t::Dog){toys{kind}}}";
        String pets = "t::Pet.all()->sortBy(p|$p.name)";
        passes(pets, tree,
                "[{\"ID\":1,\"name\":\"Rex\",\"toys\":[{\"kind\":\"ball\"},{\"kind\":\"rope\"}]},{\"ID\":1,\"name\":\"Tom\"}]",
                "[{\"ID\":1,\"name\":\"Rex\",\"toys\":[{\"kind\":\"rope\"},{\"kind\":\"ball\"}]},{\"ID\":1,\"name\":\"Tom\"}]");
        fails(pets, tree, "[{\"ID\":1,\"name\":\"Rex\",\"toys\":[{\"kind\":\"ball\"},{\"kind\":\"bone\"}]},{\"ID\":1,\"name\":\"Tom\"}]");
    }

    @Test
    @DisplayName("two subtypes' arrays under one name, one of them sorted: in the order written")
    void ofTwoSubtypesOneSorted() {
        String tree = "t::Pet{name,->subType(@t::Dog){toys{kind}},->subType(@t::Cat){toys{name}}}";
        String pets = "t::Pet.all()->sortBy(p|$p.name)";
        String rex = "{\"name\":\"Rex\",\"toys\":[{\"kind\":\"rope\"},{\"kind\":\"ball\"}]}";
        passes(pets, tree, "[" + rex + ",{\"name\":\"Tom\",\"toys\":[{\"name\":\"Adam\"},{\"name\":\"Kim\"},{\"name\":\"Zoe\"}]}]");
        fails(pets, tree, "[" + rex + ",{\"name\":\"Tom\",\"toys\":[{\"name\":\"Kim\"},{\"name\":\"Adam\"},{\"name\":\"Zoe\"}]}]");
    }

    @Test
    @DisplayName("an array of a model mapped to a model")
    void ofAModelMappedToAModel() {
        String acme = "t::Company.all()->filter(c|$c.title == 'Acme')->sortBy(c|$c.title)";
        String tree = "t::Company{title,staff{name}}";
        judged(acme, tree, "t::Companies, t::RT",
                "[{\"title\":\"Acme\",\"staff\":[{\"name\":\"Kim\"},{\"name\":\"Zoe\"},{\"name\":\"Adam\"}]}]");
        assertThrows(AssertFailed.class, () -> judged(acme, tree, "t::Companies, t::RT",
                "[{\"title\":\"Acme\",\"staff\":[{\"name\":\"Kim\"},{\"name\":\"Zoe\"}]}]"));
    }

    @Test
    @DisplayName("an array its mapping sorts is compared in that order")
    void anArrayItsMappingSorts() {
        String tree = "t::Firm{name,ranked{name}}";
        passes(ACME, tree, "[{\"name\":\"Acme\",\"ranked\":[{\"name\":\"Adam\"},{\"name\":\"Kim\"},{\"name\":\"Zoe\"}]}]");
        fails(ACME, tree, "[{\"name\":\"Acme\",\"ranked\":[{\"name\":\"Kim\"},{\"name\":\"Adam\"},{\"name\":\"Zoe\"}]}]");
    }

    @Test
    @DisplayName("an array read from a document is compared in the document's order")
    void anArrayOfADocument() {
        String beta = "{\"name\":\"Beta\",\"names\":[\"Mia\"]}";
        String acme = "{\"name\":\"Acme\",\"names\":[\"Zoe\",\"Adam\",\"Kim\"]}";
        if (refusedOn("h2", "LIST_FILTER", () -> read("[" + beta + "," + acme + "]"))) {
            return;
        }
        read("[" + beta + "," + acme + "]");
        assertThrows(AssertFailed.class, () -> read("[" + beta + ",{\"name\":\"Acme\",\"names\":[\"Adam\",\"Kim\",\"Zoe\"]}]"));
    }

    private void read(String expected) {
        judged("t::ReadFirm.all()", "t::ReadFirm{name,names}", "t::Documents, t::DocumentRT", expected);
    }

    @Test
    @DisplayName("the failure writes both documents with each such array in one order")
    void theFailure() {
        assertEquals("JSON strings don't represent semantically same object, expected: [{\"name\":\"Acme\",\"people\":["
                + "{\"name\":\"Adam\"}, {\"name\":\"Tim\"}, {\"name\":\"Zoe\"}]}], actual: [{\"name\":\"Acme\",\"people\":["
                + "{\"name\":\"Adam\"}, {\"name\":\"Kim\"}, {\"name\":\"Zoe\"}]}]", fails(ACME, "t::Firm{name,people{name}}",
                "[{\"name\":\"Acme\",\"people\":[{\"name\":\"Zoe\"},{\"name\":\"Tim\"},{\"name\":\"Adam\"}]}]"));
    }
}
