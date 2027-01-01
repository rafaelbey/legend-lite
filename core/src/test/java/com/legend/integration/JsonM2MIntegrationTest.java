package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;

import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A model-to-model mapping whose source class a runtime's {@code JsonModelConnection} gives, with no database table:
 * the data is the runtime's own JSON.
 */
@DisplayName("JSON Source M2M Integration Tests")
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class JsonM2MIntegrationTest {

    private Sessions.Session connection;

    // ==================== Pure Model ====================

    /**
     * Pure model:
     * - RawPerson: JSON source class (no relational mapping)
     * - Person: M2M target with computed fullName
     * - PersonM2MMapping: maps Person ← RawPerson via property expressions
     * - Runtime with JsonModelConnection providing inline JSON data
     */
    private static final String PURE_MODEL = """
            ###Pure
            import model::*;
            import store::*;

            Class model::RawPerson
            {
                firstName: String[1];
                lastName:  String[1];
                age:       Integer[1];
            }

            Class model::Person
            {
                fullName: String[1];
                age:      Integer[1];
            }

            ###Mapping
            Mapping model::PersonM2MMapping
            (
                Person: Pure
                {
                    ~src RawPerson
                    fullName: $src.firstName + ' ' + $src.lastName,
                    age: $src.age
                }
            )

            ###Relational
            Database store::TestDb
            (
            )

            ###Connection
            RelationalDatabaseConnection store::TestConnection
            {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }

            ###Runtime
            Runtime test::TestRuntime
            {
                mappings:
                [
                    model::PersonM2MMapping
                ];
                connections:
                [
                    store::TestDb:
                    [
                        env: store::TestConnection
                    ],
                    ModelStore:
                    [
                        json: #{
                            JsonModelConnection
                            {
                                class: model::RawPerson;
                                url: 'data:application/json,[{"firstName":"John","lastName":"Smith","age":30},{"firstName":"Jane","lastName":"Doe","age":25},{"firstName":"Bob","lastName":"Jones","age":45}]';
                            }
                        }#
                    ]
                ];
            }
            """;

    // ==================== Setup / Teardown ====================

    @BeforeEach
    void setUp() {
        // In-memory DuckDB — no test data to set up!
        // All data comes from JsonModelConnection.
        connection = LaneFloor.backend().openSession();
    }

    @AfterEach
    void tearDown() {
        if (connection != null) connection.close();
    }

    // ==================== Helper ====================

    private String executeGraphFetch(String pureQuery) {
        var result = Lean.run(PURE_MODEL, pureQuery, "test::TestRuntime", connection);
        assertEquals(com.legend.executionplan.ExecutionPlan.TdsResult.Shape.OBJECTS, result.shape(),
                "graphFetch/serialize answers OBJECTS, got: " + result.shape());
        return result.json();
    }

    private Lean.Result executeProject(String pureQuery) {
        return Lean.run(PURE_MODEL, pureQuery, "test::TestRuntime", connection);
    }

    // ==================== Tests ====================

    @Test
    @DisplayName("project: model::Person.all()->project(~[fullName, age])")
    void testProjectFromJson() {
        var result = executeProject("""
                model::Person.all()->project(~[fullName:x|$x.fullName, age:x|$x.age])
                """);
        assertEquals(3, result.rows().size(), "Should have 3 persons from JSON");

        var colNames = result.columns().stream()
                .map(Lean.Column::name).toList();
        assertTrue(colNames.contains("fullName"), "Should have fullName column");
        assertTrue(colNames.contains("age"), "Should have age column");

        // some row is John Smith's (no sort: not "the first", P3-11)
        assertTrue(result.rows().stream().anyMatch(r -> "John Smith".equals(r.get(colNames.indexOf("fullName")))),
                "a row with fullName John Smith: " + result.rows());
    }

    @Test
    @DisplayName("graphFetch: Person with fullName + age")
    void testGraphFetchFromJson() {
        String json = executeGraphFetch("""
                model::Person.all()
                    ->graphFetch(#{ Person { fullName, age } }#)
                    ->serialize(#{ Person { fullName, age } }#)
                """);
        assertTrue(json.contains("John Smith"), "Should contain 'John Smith', got: " + json);
        assertTrue(json.contains("Jane Doe"), "Should contain 'Jane Doe', got: " + json);
        assertTrue(json.contains("Bob Jones"), "Should contain 'Bob Jones', got: " + json);
        // Age should be present as number
        assertTrue(json.contains("30"), "Should contain age 30, got: " + json);
    }

    @Test
    @DisplayName("project with filter: model::Person.all()->filter(x|$x.age > 26)->project(...)")
    void testProjectWithFilter() {
        var result = executeProject("""
                model::Person.all()->filter(x|$x.age > 26)->project(~[fullName:x|$x.fullName])
                """);
        assertEquals(2, result.rows().size(), "Should have 2 persons with age > 26");
    }

    @Test
    @DisplayName("a runtime that names its JSON connection reads it as one it writes in place")
    void testNamedJsonConnection() {
        int at = PURE_MODEL.indexOf("json: #{");
        int end = PURE_MODEL.indexOf("}#", at);
        String island = PURE_MODEL.substring(at + "json: #{".length(), end);
        String named = PURE_MODEL.substring(0, at) + "json: test::Json" + PURE_MODEL.substring(end + "}#".length())
                + "\n###Connection\n" + island.replace("JsonModelConnection", "JsonModelConnection test::Json");
        String query = "model::Person.all()->filter(x|$x.age > 26)->project(~[fullName:x|$x.fullName])"
                + "->sort(~fullName->ascending())";
        assertEquals(java.util.List.of(java.util.List.of("Bob Jones"), java.util.List.of("John Smith")),
                Lean.run(named, query, "test::TestRuntime", connection).rows());
    }

    @Test
    @DisplayName("a query of the source class reads its own runtime's document, not another's over the same mapping")
    void testSourceClassReadsItsRuntimesDocument() {
        String beside = PURE_MODEL + """
                ###Connection
                JsonModelConnection test::Other { class: model::RawPerson; url: 'data:application/json,[{"firstName":"Olga","lastName":"Other","age":5}]'; }
                ###Runtime
                Runtime test::Beside
                {
                    mappings: [ model::PersonM2MMapping ];
                    connections: [ store::TestDb: [ env: store::TestConnection ], ModelStore: [ json: test::Other ] ];
                }
                """;
        String query = "model::RawPerson.all()->project(~[n:x|$x.firstName])->sort(~n->ascending())";
        assertEquals(java.util.List.of(java.util.List.of("Olga")), Lean.run(beside, query, "test::Beside", connection).rows());
        assertEquals(3, Lean.run(beside, query, "test::TestRuntime", connection).rows().size());
    }

    private String listed(String query) {
        String model = """
                ###Pure
                Class m::S { n: String[1]; words: String[*]; counts: Integer[*]; rates: Float[*]; days: StrictDate[*]; }
                Class m::P { n: String[1]; words: String[*]; rates: Float[*]; days: StrictDate[*]; size: Integer[1];
                             first: String[0..1]; joined: String[1]; total: Integer[1]; }
                ###Mapping
                Mapping m::M ( *m::P: Pure { ~src m::S n: $src.n, words: $src.words, rates: $src.rates, days: $src.days,
                  size: $src.words->size(), first: $src.words->first(), joined: $src.words->joinStrings(','),
                  total: $src.counts->sum() } )
                ###Relational
                Database m::DB ( )
                ###Connection
                RelationalDatabaseConnection m::C { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::RT { mappings: [ m::M ]; connections: [ m::DB: [ env: m::C ], ModelStore: [ json: #{ JsonModelConnection { class: m::S;
                  url: 'data:application/json,[{"n":"a","words":["x","y"],"counts":[1,2],"rates":[1.5,2.0],"days":["2020-01-02"]},{"n":"b"},{"n":"c","words":"z","counts":7,"rates":3,"days":"2020-01-03"}]'; } }# ] ]; }
                """;
        return Lean.run(model, query, "m::RT", connection).json().replace(" ", "");
    }

    @Test
    @DisplayName("a source's list of plain values is read as its elements, an absent one as none, one written without its array as that one")
    void testListOfPlainValues() {
        String tree = "#{ m::P { n, words, rates, days, size, first, joined, total } }#";
        assertEquals("[{\"n\":\"a\",\"words\":[\"x\",\"y\"],\"rates\":[1.5,2.0],\"days\":[\"2020-01-02\"],\"size\":2,"
                + "\"first\":\"x\",\"joined\":\"x,y\",\"total\":3},"
                + "{\"n\":\"b\",\"words\":[],\"rates\":[],\"days\":[],\"size\":0,\"first\":null,\"joined\":\"\",\"total\":0},"
                + "{\"n\":\"c\",\"words\":[\"z\"],\"rates\":[3.0],\"days\":[\"2020-01-03\"],\"size\":1,\"first\":\"z\",\"joined\":\"z\",\"total\":7}]",
                listed("m::P.all()->graphFetch(" + tree + ")->serialize(" + tree + ")"));
    }

    private void assertFilters(String where, String names) {
        String tree = "#{ m::P { n } }#";
        assertEquals(names, listed("m::P.all()->filter(p|" + where + ")->graphFetch(" + tree + ")->serialize(" + tree
                + ")"), where);
    }

    @Test
    @DisplayName("a filter reads the elements of a list of plain values")
    void testFilterOverTheElementsOfAList() {
        assertFilters("$p.words->contains('y')", "[{\"n\":\"a\"}]");
        assertFilters("$p.words->exists(w|$w == 'z')", "[{\"n\":\"c\"}]");
    }

    @Test
    @DisplayName("a filter counts a list of plain values")
    void testFilterOverTheSizeOfAList() {
        assertFilters("$p.words->size() > 1", "[{\"n\":\"a\"}]");
        assertFilters("$p.words->isEmpty()", "[{\"n\":\"b\"}]");
    }

    /** What {@code query} answers of the document under each of two runtimes over one mapping, the other's document
     *  empty, which agree; its error's text where it raises. */
    private String bounded(String multiplicity, String type, String document, String query) {
        String model = """
                ###Pure
                Class m::S { v: Number[3]; }
                Class m::P { v: Number[*]; size: Integer[1]; }
                ###Mapping
                Mapping m::M ( *m::P: Pure { ~src m::S v: $src.v, size: $src.v->size() } )
                ###Relational
                Database m::DB ( )
                ###Connection
                RelationalDatabaseConnection m::C { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                JsonModelConnection m::First { class: m::S; url: 'data:application/json,[1]'; }
                JsonModelConnection m::Second { class: m::S; url: 'data:application/json,[2]'; }
                ###Runtime
                Runtime m::RT { mappings: [ m::M ]; connections: [ m::DB: [ env: m::C ], ModelStore: [ json: m::First ] ]; }
                Runtime m::Beside { mappings: [ m::M ]; connections: [ m::DB: [ env: m::C ], ModelStore: [ json: m::Second ] ]; }
                """.replace("Number[3]", type + "[" + multiplicity + "]").replace("Number[*]", type + "[*]");
        String first = answer(model.replace("[1]'", document + "'").replace("[2]'", "[]'"), query, "m::RT");
        assertEquals(first, answer(model.replace("[2]'", document + "'").replace("[1]'", "[]'"), query, "m::Beside"));
        return first;
    }

    private String answer(String model, String query, String runtime) {
        try {
            return Lean.run(model, query, runtime, connection).rows().toString();
        } catch (com.legend.sql.DialectCapability refused) {
            throw refused;
        } catch (RuntimeException raised) {
            return raised.getMessage();
        }
    }

    @Test
    @DisplayName("a list of Booleans is read as its elements")
    void testListOfBooleans() {
        assertEquals("[[1], [2]]", bounded("*", "Boolean", "[{\"v\":[true,false]},{\"v\":true}]",
                "m::P.all()->project(~[n: p|$p.size])->sort(~n->ascending())"));
        assertEquals("[[1]]", bounded("*", "Boolean", "[{\"v\":[true,false]},{\"v\":true}]",
                "m::P.all()->filter(p|!$p.v->contains(false))->project(~[n: p|$p.size])"));
    }

    @Test
    @DisplayName("two lists of plain values, and a list and a value, are concatenated element by element")
    void testListsConcatenated() {
        String model = """
                ###Pure
                Class m::S { a: String[*]; b: String[*]; c: String[1]; }
                Class m::P { both: String[1]; one: String[1]; size: Integer[1]; at: Integer[1]; }
                ###Mapping
                Mapping m::M ( *m::P: Pure { ~src m::S both: $src.a->concatenate($src.b)->joinStrings(','),
                  one: $src.a->concatenate($src.c)->joinStrings(','), size: $src.a->concatenate($src.b)->size(),
                  at: $src.a->concatenate($src.b)->indexOf('u') } )
                ###Relational
                Database m::DB ( )
                ###Connection
                RelationalDatabaseConnection m::C { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                JsonModelConnection m::J { class: m::S; url: 'data:application/json,[{"a":["x","y"],"b":["u","w"],"c":"k"},{"a":[],"b":["u"],"c":"l"}]'; }
                ###Runtime
                Runtime m::RT { mappings: [ m::M ]; connections: [ m::DB: [ env: m::C ], ModelStore: [ json: m::J ] ]; }
                """;
        assertEquals("[[u, l, 1, 0], [x,y,u,w, x,y,k, 4, 2]]", Lean.run(model, "m::P.all()->project(~[both: p|$p.both,"
                + " one: p|$p.one, size: p|$p.size, at: p|$p.at])->sort(~size->ascending())", "m::RT", connection)
                .rows().toString());
    }

    @Test
    @DisplayName("a list of plain values holds as many as its property's multiplicity says, and no null")
    void testListOfPlainValuesInItsBounds() {
        String sizes = "m::P.all()->project(~[n: p|$p.size])->sort(~n->ascending())";
        assertEquals("[[0], [1], [2]]", bounded("0..3", "String", "[{\"v\":[\"x\",\"y\"]},{\"v\":\"z\"},{}]", sizes));
        assertEquals("[[1], [2]]", bounded("1..*", "String", "[{\"v\":[\"x\",\"y\"]},{\"v\":\"z\"}]", sizes));
        assertEquals("[[2]]", bounded("2", "Integer", "[{\"v\":[1,2]}]", sizes));
        assertRaises("to multiplicity [0..3]", bounded("0..3", "String", "[{\"v\":[\"a\",\"b\",\"c\",\"d\"]}]", sizes));
        assertRaises("to multiplicity [1..*]", bounded("1..*", "String", "[{\"v\":[]}]", sizes));
        assertRaises("to multiplicity [1..*]", bounded("1..*", "String", "[{}]", sizes));
        assertRaises("null cannot be cast to Integer", bounded("*", "Integer", "[{\"v\":[1,null,2]}]", sizes));
        assertRaises("null cannot be cast to String", bounded("*", "String", "[{\"v\":[null]}]", sizes));
    }

    private static void assertRaises(String words, String answer) {
        assertTrue(answer.contains(words), answer);
    }

    @Test
    @DisplayName("two runtimes that bind one mapping each read their own JSON, the source class itself too")
    void eachRuntimeReadsItsOwnJson() {
        String model = CLASSES + BASE + runtime("One", "m::Base") + runtime("Two", "m::Base");
        assertEquals("[{\"fullName\":\"One X\",\"age\":30}]", people(model, "m::One"));
        assertEquals("[{\"fullName\":\"Two X\",\"age\":30}]", people(model, "m::Two"));
        assertEquals(List.of(List.of("One")), firstNames(model, "m::One"));
        assertEquals(List.of(List.of("Two")), firstNames(model, "m::Two"));
    }

    @Test
    @DisplayName("a runtime may bind a mapping, and another one that includes it")
    void aMappingAndOneThatIncludesItAreEachBound() {
        String model = CLASSES + BASE + "###Mapping\nMapping m::Top ( include mapping m::Base )\n"
                + runtime("One", "m::Base") + runtime("Two", "m::Top");
        assertEquals("[{\"fullName\":\"One X\",\"age\":30}]", people(model, "m::One"));
        assertEquals("[{\"fullName\":\"Two X\",\"age\":30}]", people(model, "m::Two"));
        assertEquals(List.of(List.of("Two")), firstNames(model, "m::Two"));
    }

    @Test
    @DisplayName("a set of the source class answers a query of that class; the set that names it as its source reads the"
            + " JSON")
    void aSetOfTheSourceClassIsReadOnlyWhereItIsAskedFor() {
        for (String mappings : List.of(OWN_SET, INCLUDED_SET)) {
            String model = CLASSES + mappings + runtime("One", "m::Uses");
            assertEquals("[{\"fullName\":\"One X\",\"age\":30}]", people(model, "m::One"), mappings);
            assertEquals(List.of(List.of("mapped One")), firstNames(model, "m::One"), mappings);
        }
    }

    @Test
    @DisplayName("a class no mapping maps is read from the JSON its runtime gives, and refused where it gives none")
    void aClassNoMappingMapsIsReadFromItsRuntime() {
        String model = CLASSES + BASE + """
                ###Pure
                Class m::Also { name: String[1]; }
                ###Mapping
                Mapping m::Other ( m::Also: Pure { ~src m::RawPerson name: $src.firstName } )
                """ + """
                ###Relational
                Database m::ElementDb ()
                ###Connection
                RelationalDatabaseConnection m::ElementConnection
                { store: m::ElementDb; type: DuckDB; specification: DuckDB { }; auth: Test; }
                JsonModelConnection m::People
                { class: m::RawPerson; url: 'data:application/json,[{"firstName":"Ann","lastName":"X","age":30}]'; }
                ###Runtime
                Runtime m::Element { mappings: [ m::Base ]; connections: [ m::ElementDb: [ env: m::ElementConnection ],
                  ModelStore: [ json: m::People ] ]; }
                Runtime m::NoJson { mappings: [ m::Base ]; connections: [ m::ElementDb: [ env: m::ElementConnection ] ]; }
                """ + runtime("Both", "m::Base, m::Other");
        assertEquals(List.of(List.of("Ann")), firstNames(model, "m::Element"));
        assertEquals(List.of(List.of("Both")), firstNames(model, "m::Both"));
        assertTrue(assertThrows(com.legend.error.MappingResolutionException.class, () -> firstNames(model, "m::NoJson"))
                .getMessage().contains("has 0 mappings binding class 'm::RawPerson'"));
    }

    @Test
    @DisplayName("a transform reads through an object nested in the JSON, absent or not")
    void aTransformReadsThroughANestedObject() {
        assertEquals("[[1, F, S], [2, G, null], [3, null, null]]", lines("0..1", "[{\"id\":1,\"firm\":{\"name\":\"F\","
                + "\"address\":{\"street\":\"S\"}}},{\"id\":2,\"firm\":{\"name\":\"G\"}},{\"id\":3}]"));
        assertEquals("[[1, F, S], [2, G, T]]", lines("1", "[{\"id\":1,\"firm\":{\"name\":\"F\",\"address\":{\"street\":\"S\"}}},"
                + "{\"id\":2,\"firm\":{\"name\":\"G\",\"address\":{\"street\":\"T\"}}}]"));
    }

    @Test
    @DisplayName("a required object the JSON does not give, or gives as null, raises where it is read through")
    void aRequiredNestedObjectThatIsNotThereRaises() {
        for (String order : List.of("{\"id\":1}", "{\"id\":1,\"firm\":null}", "{\"id\":1,\"firm\":{\"name\":\"F\"}}",
                "{\"id\":1,\"firm\":{\"name\":\"F\",\"address\":null}}")) {
            assertRaises("to multiplicity [1]", String.valueOf(assertThrows(RuntimeException.class,
                    () -> lines("1", "[" + order + "]"), order).getMessage()));
        }
    }

    /** Each line's id, its firm's name and that firm's street, the firm and its address each {@code [multiplicity]}. */
    private String lines(String multiplicity, String orders) {
        String model = CLASSES + """
                Class m::Address { street: String[1]; }
                Class m::Firm { name: String[1]; address: m::Address[0..1]; }
                Class m::Order { id: Integer[1]; firm: m::Firm[0..1]; }
                Class m::Line { id: Integer[1]; firm: String[0..1]; street: String[0..1]; }
                ###Mapping
                Mapping m::Lines ( m::Line: Pure { ~src m::Order
                  id: $src.id, firm: $src.firm.name, street: $src.firm.address.street } )
                """.replace("m::Address[0..1]", "m::Address[" + multiplicity + "]")
                .replace("m::Firm[0..1]", "m::Firm[" + multiplicity + "]") + runtime("R", "m::Lines", "m::Order", orders);
        return Lean.run(model, "m::Line.all()->project(~[id: x|$x.id, firm: x|$x.firm, street: x|$x.street])", "m::R",
                connection).rows().toString();
    }

    @Test
    @DisplayName("an object nested in the JSON is empty where the record has none and where it is null")
    void aNestedObjectThatIsNullIsEmpty() {
        String model = """
                ###Pure
                Class m::Firm { name: String[1]; }
                Class m::Order { id: Integer[1]; firm: m::Firm[0..1]; }
                Class m::Line { id: Integer[1]; none: Boolean[1]; some: Boolean[1]; }
                ###Mapping
                Mapping m::Lines ( m::Line: Pure { ~src m::Order
                  id: $src.id, none: $src.firm->isEmpty(), some: $src.firm->isNotEmpty() } )
                """ + runtime("R", "m::Lines", "m::Order", "[{\"id\":1,\"firm\":{\"name\":\"F\"}},{\"id\":2,\"firm\":null},{\"id\":3}]");
        assertEquals(List.of(List.of(1L, false, true), List.of(2L, true, false), List.of(3L, true, false)), Lean.run(model,
                "m::Line.all()->project(~[id: x|$x.id, none: x|$x.none, some: x|$x.some])", "m::R", connection).rows());
    }

    @Test
    @DisplayName("a list of values in the JSON is a list, an empty, absent or null one the empty list")
    void aListOfValuesIsAList() {
        assertEquals("[{\"p\":[\"x\",\"yy\"]},{\"p\":[]},{\"p\":[]}]", mapped("String[*]", "$src.tags"));
        assertEquals("[{\"p\":[1,2]},{\"p\":[]},{\"p\":[]}]", mapped("Integer[*]", "$src.counts"));
        assertEquals("[{\"p\":[1.0,2.5]},{\"p\":[]},{\"p\":[]}]", mapped("Float[*]", "$src.prices"));
        assertEquals("[{\"p\":[true,false]},{\"p\":[]},{\"p\":[]}]", mapped("Boolean[*]", "$src.flags"));
        assertEquals("[{\"p\":[\"2020-01-02\"]},{\"p\":[]},{\"p\":[]}]", mapped("StrictDate[*]", "$src.days"));
        assertEquals("[{\"p\":[\"RED\",\"BLUE\"]},{\"p\":[]},{\"p\":[]}]", mapped("m::Color[*]", "$src.colors"));
        assertEquals("[{\"p\":[\"m\"]},{\"p\":[]},{\"p\":[]}]", mapped("String[*]", "$src.main.tags"));
    }

    @Test
    @DisplayName("a list of the JSON is asked and transformed like any other")
    void aListIsAskedLikeAnyOther() {
        assertEquals("[{\"p\":2},{\"p\":0},{\"p\":0}]", mapped("Integer[1]", "$src.tags->size()"));
        assertEquals("[{\"p\":false},{\"p\":true},{\"p\":true}]", mapped("Boolean[1]", "$src.tags->isEmpty()"));
        assertEquals("[{\"p\":true},{\"p\":false},{\"p\":false}]", mapped("Boolean[1]", "$src.tags->contains('x')"));
        assertEquals("[{\"p\":\"x\"},{\"p\":null},{\"p\":null}]", mapped("String[0..1]", "$src.tags->first()"));
        assertEquals("[{\"p\":2},{\"p\":null},{\"p\":null}]", mapped("Integer[0..1]", "$src.counts->max()"));
        assertEquals("[{\"p\":[\"x\",\"yy\",\"a\"]},{\"p\":[\"b\"]},{\"p\":[\"c\"]}]",
                mapped("String[*]", "$src.tags->concatenate($src.key)"));
    }

    @Test
    @DisplayName("a property read through a list of objects is every object's, one without it giving none")
    void aPropertyIsReadThroughAListOfObjects() {
        // inherited, optional, a list itself, and below an optional object
        assertEquals("[{\"p\":[\"F\",\"G\"]},{\"p\":[]},{\"p\":[]}]", mapped("String[*]", "$src.firms.code"));
        assertEquals("[{\"p\":[\"f\"]},{\"p\":[]},{\"p\":[]}]", mapped("String[*]", "$src.firms.nick"));
        assertEquals("[{\"p\":[\"m\",\"n\",\"n\"]},{\"p\":[]},{\"p\":[]}]", mapped("String[*]", "$src.firms.tags"));
        assertEquals("[{\"p\":[\"Paris\"]},{\"p\":[]},{\"p\":[]}]", mapped("String[*]", "$src.firms.address.city"));
        assertEquals("[{\"p\":[\"1\",\"2\"]},{\"p\":[]},{\"p\":[]}]",
                mapped("String[*]", "$src.firms.address.lines"));
        assertEquals("[{\"p\":3},{\"p\":0},{\"p\":0}]", mapped("Integer[1]", "$src.firms.size->sum()"));
        assertEquals("[{\"p\":[\"m\",\"n\"]},{\"p\":[]},{\"p\":[]}]",
                mapped("String[*]", "$src.firms.tags->distinct()"));
    }

    @Test
    @DisplayName("whether the JSON gives an object, or a list of them, is asked of its document")
    void whetherThereAreObjects() {
        assertEquals("[{\"p\":false},{\"p\":true},{\"p\":true}]", mapped("Boolean[1]", "$src.firms->isEmpty()"));
        assertEquals("[{\"p\":true},{\"p\":false},{\"p\":false}]", mapped("Boolean[1]", "$src.firms->isNotEmpty()"));
        assertEquals("[{\"p\":true},{\"p\":true},{\"p\":true}]", mapped("Boolean[1]", "$src.main->isNotEmpty()"));
        assertEquals("[{\"p\":\"M\"},{\"p\":\"N\"},{\"p\":\"O\"}]", mapped("String[1]", "$src.main.code"));
    }

    @Test
    @DisplayName("one value in the JSON where the class declares a list is the list of it")
    void oneValueOfAListIsAListOfOne() {
        String one = "[{\"key\":\"a\",\"tags\":\"x\",\"counts\":1,\"days\":\"2020-01-02\","
                + "\"main\":{\"code\":\"M\",\"size\":1},\"firms\":{\"code\":\"F\",\"size\":3,\"tags\":\"m\"}}]";
        assertEquals("[{\"p\":[\"x\"]}]", mapped("String[*]", "$src.tags", one));
        assertEquals("[{\"p\":\"x\"}]", mapped("String[1]", "$src.tags->toOne()", one));
        assertEquals("[{\"p\":2}]", mapped("Integer[1]", "$src.tags->concatenate('y')->size()", one));
        assertEquals("[{\"p\":[\"2020-01-02\"]}]", mapped("StrictDate[*]", "$src.days", one));
        assertEquals("[{\"p\":false}]", mapped("Boolean[1]", "$src.firms->isEmpty()", one));
        assertEquals("[{\"p\":[\"F\"]}]", mapped("String[*]", "$src.firms.code", one));
        assertEquals("[{\"p\":[\"m\"]}]", mapped("String[*]", "$src.firms.tags", one));
    }

    @Test
    @DisplayName("a query filters on a list of the JSON")
    void aQueryFiltersOnAList() {
        String model = orders("String[*]", "$src.tags", ORDERS);
        for (String kept : List.of("$x.p->size() == 2", "$x.p->isNotEmpty()", "$x.p->contains('yy')",
                "$x.p->exists(t|$t == 'x')")) {
            assertEquals("[{\"p\":[\"x\",\"yy\"]}]", Lean.run(model, "m::Out.all()->filter(x|" + kept
                    + ")->graphFetch(#{m::Out{p}}#)->serialize(#{m::Out{p}}#)", "m::R", connection).json(), kept);
        }
    }

    @Test
    @DisplayName("a projected list has a row for each value, in the JSON's order, and one with none where the list is empty")
    void aProjectedListHasARowForEachValue() {
        assertProjected("$src.tags", "", "a 2, a 1, a 3, b 6, b 7, c null, d 8, d 1");
        assertProjected("$src.firms.tags", "", "a m, a n, a n, b k, c null, d null");
        assertProjected("$src.main.tags", "", "a q, a p, b null, c null, d r");
        // what a function gives of a list is a list too
        assertProjected("$src.tags->sort()", "", "a 1, a 2, a 3, b 6, b 7, c null, d 1, d 8");
        assertProjected("$src.firms.tags->distinct()", "", "a m, a n, b k, c null, d null");
        assertProjected("$src.tags->concatenate('z')", "", "a 2, a 1, a 3, a z, b 6, b 7, b z, c z, d 8, d 1, d z");
        assertProjected("if($src.key == 'a', |$src.tags, |$src.main.tags)", "", "a 2, a 1, a 3, b null, c null, d r");
        // and in the query
        assertProjected("$src.tags", "$x.p->map(t|$t + '!')", "", "a 2!, a 1!, a 3!, b 6!, b 7!, c null, d 8!, d 1!");
        assertProjected("$src.tags", "$x.p->sort()", "", "a 1, a 2, a 3, b 6, b 7, c null, d 1, d 8");
        assertProjected("$src.firms.tags", "$x.p->distinct()", "", "a m, a n, b k, c null, d null");
        // what a function gives nothing for is no element: it has no row, and is not read by what comes after
        String none = "$x.p->map(t|if($t == '1', |[], |$t + '!'))";
        assertProjected("$src.tags", none, "", "a 2!, a 3!, b 6!, b 7!, c null, d 8!");
        assertProjected("$src.tags", none, "->take(3)", "a 2!, a 3!, b 6!");
        assertProjected("$src.tags", none + "->tail()", "", "a 3!, b 7!, c null, d null");
        assertProjected("$src.tags", none + "->map(t|'k')", "", "a k, a k, b k, b k, c null, d k");
        assertProjected("$src.tags->sort()", none + "->sort()", "", "a 2!, a 3!, b 6!, b 7!, c null, d 8!");
        assertProjected("$src.tags", "$x.p->map(t|if($t == '1', |[], |[$t, $t]))", "",
                "a 2, a 2, a 3, a 3, b 6, b 6, b 7, b 7, c null, d 8, d 8");
        // in a branch of an if too, before what reads by position, and beside a list the query writes
        String either = "if($x.k == 'a', |" + none + ", |$x.p)";
        assertProjected("$src.tags", either, "", "a 2!, a 3!, b 6, b 7, c null, d 8, d 1");
        assertProjected("$src.tags", either, "->take(3)", "a 2!, a 3!, b 6");
        assertProjected("$src.tags", either + "->tail()", "", "a 3!, b 7, c null, d 1");
        assertProjected("$src.tags", either + "->sort()", "", "a 2!, a 3!, b 6, b 7, c null, d 1, d 8");
        assertProjected("$src.tags", "if($x.k == 'a', |" + none + ", |[])", "", "a 2!, a 3!, b null, c null, d null");
        assertProjected("$src.tags", either + "->size()", "", "a 2, b 2, c 0, d 2");
        assertProjected("$src.tags", "if($x.k == 'a', |['1', '2']->map(t|if($t == '1', |[], |$t)), |$x.p)", "",
                "a 2, b 6, b 7, c null, d 8, d 1");
        // two lists side by side are not combined yet
        assertRaises("two many-valued TDS columns in one project", String.valueOf(assertThrows(
                com.legend.error.NotImplementedException.class, () -> Lean.run(orders("String[*]", "$src.tags", LISTS),
                        "m::Out.all()->project([x|$x.p, x|$x.p], ['p', 'q'])", "m::R", connection)).getMessage()));
    }

    @Test
    @DisplayName("the first rows of a projected list are the JSON's first, wherever they are taken")
    void theFirstRowsOfAProjectedList() {
        assertProjected("$src.tags", "->take(2)", "a 2, a 1");
        assertProjected("$src.tags", "->slice(2, 5)", "a 3, b 6, b 7");
        assertProjected("$src.tags", "->filter(r|$r.getString('k') != 'a')->take(2)", "b 6, b 7");
        assertProjected("$src.tags", "->take(4)->filter(r|$r.getString('p') != '1')", "a 2, a 3, b 6");
        assertProjected("$src.tags", "->take(5)->take(3)", "a 2, a 1, a 3");
        assertProjected("$src.tags", "->take(7)->restrict('p')->distinct()->take(5)", "2, 1, 3, 6, 7");
        assertProjected("$src.tags", "->filter(r|$r.isNotNull('p'))->sort(desc('p'))->take(2)", "d 8, b 7");
    }

    @Test
    @DisplayName("under a sort of the query's own a projected list keeps its order in each record, wherever the sort stands")
    void aProjectedListUnderASort() {
        assertProjected("$src.tags", "->sort(desc('k'))", "d 8, d 1, c null, b 6, b 7, a 2, a 1, a 3");
        assertProjected("$src.tags", "->sort(desc('k'))->take(4)", "d 8, d 1, c null, b 6");
        assertProjected("$src.tags", "->take(4)->sort(desc('k'))", "b 6, a 2, a 1, a 3");
        assertProjected("$src.tags", "->distinct()->sort(desc('k'))->take(2)", "d 8, d 1");
        for (List<String> asked : List.of(List.of("->sortByReversed(x|$x.k)", "d 8, d 1, c null, b 6, b 7, a 2, a 1, a 3"),
                List.of("->sortByReversed(x|$x.k)->take(3)", "d 8, d 1, c null, b 6, b 7"),
                List.of("->sortByReversed(x|$x.k)->take(3)->filter(x|$x.p->isNotEmpty())", "d 8, d 1, b 6, b 7"),
                List.of("->sortBy(x|$x.k->length())->take(2)", "a 2, a 1, a 3, b 6, b 7"))) {
            assertEquals(asked.get(1), projected(orders("String[*]", "$src.tags", LISTS), "m::Out.all()" + asked.get(0)
                    + "->project([x|$x.k, x|$x.p], ['k', 'p'])"), asked.get(0));
        }
    }

    private static final String LISTS = """
            [{"key":"a","tags":["2","1","3"],"main":{"code":"M","size":1,"tags":["q","p"]},
            "firms":[{"code":"F","size":1,"tags":["m","n"]},{"code":"G","size":2,"tags":["n"]}]},
            {"key":"b","tags":["6","7"],"main":{"code":"M","size":1},"firms":[{"code":"H","size":1,"tags":["k"]}]},
            {"key":"c","tags":[],"main":{"code":"M","size":1}},
            {"key":"d","tags":["8","1"],"main":{"code":"M","size":1,"tags":["r"]},"firms":[]}]""".replace("\n", "");

    /** The rows, in order, of each order's key beside its list {@code p}, mapped to {@code transform}. */
    private void assertProjected(String transform, String then, String rows) {
        assertProjected(transform, "$x.p", then, rows);
    }

    private void assertProjected(String transform, String column, String then, String rows) {
        assertEquals(rows, projected(orders("String[*]", transform, LISTS), "m::Out.all()->project([x|$x.k, x|" + column
                + "], ['k', 'p'])" + then), transform + " " + column + then);
    }

    private String projected(String model, String query) {
        return Lean.run(model, query, "m::R", connection).rows().stream()
                .map(r -> r.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(" ")))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    @Test
    @DisplayName("an object of a list without a required value, a null one too, and fewer objects than the class says, raise")
    void anObjectOfAListIsWhatItsClassSays() {
        assertEquals("[{\"p\":[\"F\"]}]", mapped("String[*]", "$src.partners.code",
                "[{\"key\":\"a\",\"partners\":[{\"code\":\"F\"}]}]"));
        // a null among the objects is one that gives nothing
        assertEquals("[{\"p\":[\"f\"]}]", mapped("String[*]", "$src.firms.nick",
                "[{\"key\":\"a\",\"firms\":[{\"code\":\"F\",\"nick\":\"f\"},null]}]"));
        assertRaises("null cannot be cast to String", raised("$src.firms.code", "[{\"key\":\"a\",\"firms\":[{\"code\":\"F\"},null]}]"));
        assertRaises("null cannot be cast to String", raised("$src.firms.code", "[{\"key\":\"a\",\"firms\":[{\"size\":1}]}]"));
        assertRaises("to multiplicity [1..*]", raised("$src.partners.code", "[{\"key\":\"a\",\"partners\":[]}]"));
    }

    private String raised(String transform, String json) {
        return raised("String[*]", transform, json);
    }

    private String raised(String type, String transform, String json) {
        return String.valueOf(assertThrows(RuntimeException.class, () -> mapped(type, transform, json)).getMessage());
    }

    @Test
    @DisplayName("below an optional object that is not there nothing is required, and below one that is, what its class says")
    void whatIsRequiredIsRequiredOfTheObjectAbove() {
        String given = "{\"code\":\"F\",\"seat\":{\"city\":\"Rome\",\"land\":{\"code\":\"IT\"}}}";
        assertEquals("[{\"p\":[\"IT\"]}]", mapped("String[*]", "$src.firms.seat.land.code",
                "[{\"key\":\"a\",\"firms\":[{\"code\":\"G\"}," + given + ",{\"code\":\"H\",\"seat\":null}]}]"));
        assertEquals("[{\"p\":\"IT\"},{\"p\":null}]", mapped("String[0..1]", "$src.best.seat.land.code",
                "[{\"key\":\"a\",\"best\":" + given + "},{\"key\":\"b\",\"best\":{\"code\":\"G\"}}]"));
        for (String seat : List.of("{\"city\":\"Rome\"}", "{\"city\":\"Rome\",\"land\":null}", "{\"land\":{}}")) {
            String firm = "{\"code\":\"F\",\"seat\":" + seat + "}";
            assertRaises(seat.contains("{}") ? "null cannot be cast to String" : "to multiplicity [1]", raised("$src.firms.seat.land.code", "[{\"key\":\"a\",\"firms\":[" + firm + "]}]"));
        }
        assertRaises("to multiplicity [1]", raised("$src.best.seat.land.code", "[{\"key\":\"a\",\"best\":{\"code\":\"F\",\"seat\":{\"city\":\"Rome\"}}}]"));
    }

    @Test
    @DisplayName("an object written as an empty list, or as a list of a null, is not there: nothing is required below an optional one")
    void anEmptyListIsNoObject() {
        String read = "$src.best.seat.land.code";
        for (String best : List.of("[]", "[null]", "{\"code\":\"F\",\"seat\":[]}", "[{\"code\":\"F\",\"seat\":[null]}]")) {
            assertEquals("[{\"p\":null}]", mapped("String[0..1]", read, "[{\"key\":\"a\",\"best\":" + best + "}]"), best);
        }
        assertEquals("[{\"p\":\"IT\"}]", mapped("String[0..1]", read,
                "[{\"key\":\"a\",\"best\":[{\"code\":\"F\",\"seat\":[{\"city\":\"Rome\",\"land\":[{\"code\":\"IT\"}]}]}]}]"));
        for (String must : List.of("\"main\":[]", "\"main\":[null]", "\"main\":{\"code\":\"F\",\"seat\":{\"city\":\"Rome\",\"land\":[]}}")) {
            assertRaises("to multiplicity [1]", raised("String[0..1]", "$src.main.seat.land.code", "[{\"key\":\"a\"," + must + "}]"));
        }
    }

    @Test
    @DisplayName("a read through required objects writes each object's check once: the plan does not double with each level")
    void theChecksOfAPathAreWrittenOnce() {
        int one = planOfAPath(1);
        int five = planOfAPath(5);
        int ten = planOfAPath(10);
        assertTrue(ten - five < 4 * (five - one), one + ", " + five + ", " + ten);
    }

    /** The length of the plan of one property read through {@code levels} required objects, each in the one above. */
    private static int planOfAPath(int levels) {
        StringBuilder model = new StringBuilder("###Pure\nClass m::In { d: m::D1[1]; }\nClass m::Out { p: String[1]; }\n");
        for (int i = 1; i <= levels; i++) {
            model.append((i < levels ? "Class m::DA { v: String[1]; d: m::DB[1]; }\n" : "Class m::DA { v: String[1]; }\n")
                    .replace("DA", "D" + i).replace("DB", "D" + (i + 1)));
        }
        model.append("###Mapping\nMapping m::Deep ( m::Out: Pure { ~src m::In p: $src.d.v } )\n"
                .replace("$src.d", "$src" + ".d".repeat(levels))).append(runtime("R", "m::Deep", "m::In", "[]"));
        return com.legend.Compiler.query(com.legend.Compiler.compileModel(model.toString()), "|m::Out.all()->project(~[p: x|$x.p])")
                .plan("m::R").toString().length();
    }

    @Test
    @DisplayName("a transform that reads through a list of objects in the JSON computes over every object's value, at any depth")
    void aReadThroughAListOfObjectsIsComputedOver() {
        String model = """
                ###Pure
                Class m::Part { q: Integer[1]; }
                Class m::Box { parts: m::Part[*]; }
                Class m::Order { id: Integer[1]; box: m::Box[0..1]; parts: m::Part[*]; }
                Class m::Line { id: Integer[1]; own: Integer[1]; deep: Integer[1]; }
                ###Mapping
                Mapping m::Lines ( m::Line: Pure { ~src m::Order
                  id: $src.id, own: $src.parts.q->sum(), deep: $src.box.parts.q->sum() } )
                """ + runtime("R", "m::Lines", "m::Order", "[{\"id\":1,\"parts\":[{\"q\":2}],\"box\":{\"parts\":[{\"q\":3}]}},"
                + "{\"id\":2,\"parts\":[{\"q\":4},{\"q\":5}]}]");
        assertEquals(List.of(List.of(1L, 2L, 3L), List.of(2L, 9L, 0L)), Lean.run(model,
                "m::Line.all()->project(~[id: x|$x.id, own: x|$x.own, deep: x|$x.deep])->sort(~id->ascending())", "m::R",
                connection).rows());
    }

    @Test
    @DisplayName("a date read through a list of objects goes by its own offset, and none is cut")
    void aDateOfAnObjectOfAListIsReadWithItsOffset() {
        String firms = "[{\"key\":\"a\",\"firms\":[{\"opened\":\"2020-01-02T03:04:05+0100\",\"visits\":[\"2020-01-02T03:04:05-0500\"]},"
                + "{\"visits\":[\"2020-01-02T03:04:05\",\"2020-01-03\"]},{\"opened\":\"2020-01-02T03:04:05.123456\"}]}]";
        assertEquals("[{\"p\":[\"2020-01-02T02:04:05.000000000\",\"2020-01-02T03:04:05.123456000\"]}]",
                mapped("DateTime[*]", "$src.firms.opened", firms));
        assertEquals("[{\"p\":[\"2020-01-02T08:04:05.000000000\",\"2020-01-02T03:04:05.000000000\",\"2020-01-03T00:00:00.000000000\"]}]",
                mapped("DateTime[*]", "$src.firms.visits", firms));
        for (String nine : List.of("{\"opened\":\"2020-01-02T03:04:05.123456789\"}", "{\"visits\":[\"2020-01-02T03:04:05.123456789\"]}")) {
            String read = nine.contains("opened") ? "$src.firms.opened" : "$src.firms.visits";
            assertRaises("more fraction digits", raised("DateTime[*]", read, "[{\"key\":\"a\",\"firms\":[" + nine + "]}]"));
        }
    }

    @Test
    @DisplayName("a list of objects is counted, and an association's end read through one is refused by name")
    void aListOfObjectsIsCounted() {
        assertEquals("[{\"p\":2},{\"p\":0},{\"p\":0}]", mapped("Integer[1]", "$src.firms->size()"));
        assertEquals("'staff' of 'm::Firm', an association's end, read through a list of a JSON document is not"
                + " supported yet", assertThrows(com.legend.error.NotImplementedException.class,
                () -> mapped("String[*]", "$src.firms.staff.name")).getMessage());
    }

    private static final String ORDERS = """
            [{"key":"a","tags":["x","yy"],"counts":[1,2],"prices":[1,2.5],"flags":[true,false],"days":["2020-01-02"],
            "colors":["RED","BLUE"],"main":{"code":"M","size":1,"tags":["m"]},
            "firms":[{"code":"F","nick":"f","size":1,"tags":["m","n"],"address":{"city":"Paris","lines":["1","2"]}},
            {"code":"G","size":2,"tags":["n"]}]},
            {"key":"b","tags":[],"counts":[],"prices":[],"flags":[],"days":[],"colors":[],
            "main":{"code":"N","size":1,"tags":[]},"firms":[]},
            {"key":"c","tags":null,"main":{"code":"O","size":1}}]""".replace("\n", "");

    /** What a fetch of every {@code m::Out} answers, its property {@code p} of {@code type} mapped to
     *  {@code transform} over each of the runtime's three orders. */
    private String mapped(String type, String transform) {
        return mapped(type, transform, ORDERS);
    }

    private String mapped(String type, String transform, String json) {
        return Lean.run(orders(type, transform, json), "m::Out.all()->graphFetch(#{m::Out{p}}#)->serialize(#{m::Out{p}}#)",
                "m::R", connection).json();
    }

    private static String orders(String type, String transform, String json) {
        return """
                ###Pure
                Enum m::Color { RED, BLUE }
                Class m::Keyed { key: String[1]; }
                Class m::Coded { code: String[1]; }
                Class m::Address { city: String[1]; lines: String[*]; }
                Class m::Firm extends m::Coded
                { nick: String[0..1]; size: Integer[1]; tags: String[*]; address: m::Address[0..1]; seat: m::Seat[0..1];
                  opened: DateTime[0..1]; visits: DateTime[*]; }
                Class m::Seat { city: String[1]; land: m::Coded[1]; }
                Class m::Staff { name: String[1]; }
                Association m::FirmStaff { firm: m::Firm[0..1]; staff: m::Staff[*]; }
                Class m::Order extends m::Keyed
                { tags: String[*]; counts: Integer[*]; prices: Float[*]; flags: Boolean[*]; days: StrictDate[*];
                  colors: m::Color[*]; firms: m::Firm[*]; partners: m::Firm[1..*]; main: m::Firm[1]; best: m::Firm[0..1]; }
                Class m::Out { k: String[1]; p: String[1]; }
                ###Mapping
                Mapping m::Outs ( m::Out: Pure { ~src m::Order k: $src.key, p: $src.key } )
                """.replace("p: String[1]; }", "p: " + type + "; }").replace("p: $src.key", "p: " + transform)
                + runtime("R", "m::Outs", "m::Order", json);
    }

    private static final String CLASSES = """
            ###Pure
            Class m::RawPerson { firstName: String[1]; lastName: String[1]; age: Integer[1]; }
            Class m::Person { fullName: String[1]; age: Integer[1]; }
            """;

    private static final String BASE = """
            ###Mapping
            Mapping m::Base (
              m::Person: Pure { ~src m::RawPerson
                fullName: $src.firstName + ' ' + $src.lastName, age: $src.age }
            )
            """;

    /** The mapping has a set of the source class itself. */
    private static final String OWN_SET = """
            ###Mapping
            Mapping m::Uses (
              m::RawPerson: Pure { ~src m::RawPerson
                firstName: 'mapped ' + $src.firstName, lastName: $src.lastName, age: $src.age }
              m::Person: Pure { ~src m::RawPerson
                fullName: $src.firstName + ' ' + $src.lastName, age: $src.age }
            )
            """;

    /** An included mapping has the set of the source class. */
    private static final String INCLUDED_SET = """
            ###Mapping
            Mapping m::Source (
              m::RawPerson: Pure { ~src m::RawPerson
                firstName: 'mapped ' + $src.firstName, lastName: $src.lastName, age: $src.age }
            )
            Mapping m::Uses (
              include mapping m::Source
              m::Person: Pure { ~src m::RawPerson
                fullName: $src.firstName + ' ' + $src.lastName, age: $src.age }
            )
            """;

    /** The runtime {@code m::<name>}, which gives one person whose first name is its own name. */
    private static String runtime(String name, String mapping) {
        return runtime(name, mapping, "m::RawPerson",
                "[{\"firstName\":\"" + name + "\",\"lastName\":\"X\",\"age\":30}]");
    }

    private static String runtime(String name, String mapping, String sourceClass, String json) {
        return """
                ###Relational
                Database m::NamedDb ()
                ###Connection
                RelationalDatabaseConnection m::NamedConnection
                { store: m::NamedDb; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::Named { mappings: [ m::Bound ]; connections: [ m::NamedDb: [ env: m::NamedConnection ],
                  ModelStore: [ json: #{ JsonModelConnection { class: m::Given; url: 'data:application/json,[]'; } }# ] ]; }
                """.replace("m::Named", "m::" + name).replace("m::Bound", mapping).replace("m::Given", sourceClass)
                .replace("json,[]", "json," + json);
    }

    private String people(String model, String runtime) {
        return Lean.run(model, "m::Person.all()->graphFetch(#{m::Person{fullName, age}}#)"
                + "->serialize(#{m::Person{fullName, age}}#)", runtime, connection).json();
    }

    private java.util.List<java.util.List<Object>> firstNames(String model, String runtime) {
        return Lean.run(model, "m::RawPerson.all()->project(~[n: x|$x.firstName])", runtime, connection).rows();
    }

    /** The objects of {@code m::P}, its properties {@code target} and their {@code lines} mapped from {@code m::S}, whose
     *  class and supertypes {@code classes} declare, over {@code document}, under each of two runtimes over
     *  one mapping, the other's document empty, which agree. */
    private String inherited(String classes, String target, String lines, String document) {
        String model = """
                ###Pure
                Enum m::Kind { OLD, NEW }
                Class m::S { id: String[1]; }
                Class m::P { id: String[1]; }
                ###Mapping
                Mapping m::M ( *m::P: Pure { ~src m::S id: $src.id } )
                ###Relational
                Database m::DB ( )
                ###Connection
                RelationalDatabaseConnection m::C { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                JsonModelConnection m::Second { class: m::S; url: 'data:application/json,[2]'; }
                ###Runtime
                Runtime m::RT { mappings: [ m::M ]; connections: [ m::DB: [ env: m::C ], ModelStore: [ json: #{ JsonModelConnection { class: m::S; url: 'data:application/json,[1]'; } }# ] ]; }
                Runtime m::Beside { mappings: [ m::M ]; connections: [ m::DB: [ env: m::C ], ModelStore: [ json: m::Second ] ]; }
                """.replace("Class m::S { id: String[1]; }", classes).replace("m::P { id: String[1]; }", "m::P { " + target + " }")
                .replace("id: $src.id", lines);
        String tree = "(#{ m::P { " + lines.replaceAll(": [^,]*", "") + " } }#)";
        String query = "m::P.all()->graphFetch" + tree + "->serialize" + tree;
        String first = Lean.run(model.replace("[1]'", document + "'").replace("[2]'", "[]'"), query, "m::RT", connection).json();
        assertEquals(first, Lean.run(model.replace("[2]'", document + "'").replace("[1]'", "[]'"), query, "m::Beside",
                connection).json());
        return first.replace(" ", "");
    }

    @Test
    @DisplayName("what the source class inherits is read from its record as its own properties are")
    void testInheritedPropertiesOfTheSourceClass() {
        String classes = """
                Class m::Top { id: String[1]; kind: m::Kind[0..1]; day: StrictDate[0..1]; }
                Class m::Mid extends m::Top { name: String[0..1]; both() { $this.id + $this.name->toOne() }: String[1]; }
                Class m::S extends m::Mid { n: Integer[1]; }
                """;
        assertEquals("[{\"id\":\"a\",\"kind\":\"NEW\",\"day\":\"2020-01-02\",\"name\":\"Ann\",\"both\":\"aAnn\",\"n\":3}]",
                inherited(classes, "id: String[1]; kind: m::Kind[0..1]; day: StrictDate[0..1]; name: String[0..1]; both: String[1]; n: Integer[1];",
                        "id: $src.id, kind: $src.kind, day: $src.day, name: $src.name, both: $src.both(), n: $src.n",
                        "[{\"id\":\"a\",\"kind\":\"NEW\",\"day\":\"2020-01-02\",\"name\":\"Ann\",\"n\":3}]"));
        assertEquals("[{\"kind\":null,\"name\":null}]", inherited(classes, "kind: m::Kind[0..1]; name: String[0..1];",
                "kind: $src.kind, name: $src.name", "[{\"id\":\"b\",\"n\":4}]"));
    }

    @Test
    @DisplayName("a class that declares no property of its own is read by what it inherits, from each supertype")
    void testSourceClassOfInheritedPropertiesAlone() {
        assertEquals("[{\"l\":\"L\",\"r\":\"R\"}]", inherited("""
                Class m::Left { l: String[0..1]; }
                Class m::Right { r: String[0..1]; }
                Class m::S extends m::Left, m::Right { }
                """, "l: String[0..1]; r: String[0..1];", "l: $src.l, r: $src.r", "[{\"l\":\"L\",\"r\":\"R\"}]"));
    }

    @Test
    @DisplayName("a property declared again is the subclass's, and supertypes that disagree about one leave the others read")
    void testPropertyDeclaredTwiceAboveTheSourceClass() {
        assertEquals("[{\"x\":7}]", inherited("""
                Class m::Top { x: Number[0..1]; }
                Class m::S extends m::Top { x: Integer[0..1]; }
                """, "x: Integer[0..1];", "x: $src.x", "[{\"x\":7}]"));
        assertEquals("[{\"l\":\"L\",\"y\":\"Y\"}]", inherited("""
                Class m::Left { x: String[0..1]; l: String[0..1]; }
                Class m::Right { x: Integer[0..1]; }
                Class m::S extends m::Left, m::Right { y: String[0..1]; }
                """, "l: String[0..1]; y: String[0..1];", "l: $src.l, y: $src.y", "[{\"x\":\"s\",\"l\":\"L\",\"y\":\"Y\"}]"));
    }

    private static final String THE_VALUE = "m::P.all()->project(~[v: p|$p.v->toOne()])";

    @Test
    @DisplayName("a date written with an offset is read in UTC, as Pure reads it")
    void testOffsetOfADateInADocument() {
        for (String type : java.util.List.of("DateTime", "Date")) {
            java.util.Map.of("2020-01-02T03:04:05+0100", "2020-01-02T02:04:05",
                    "2020-01-01T22:04:05-0530", "2020-01-02T03:34:05",
                    "2020-01-02T03:04:05.120+0100", "2020-01-02T02:04:05.12",
                    "2020-01-02T03:04:05Z", "2020-01-02T03:04:05",
                    "2020-01-02T03:04:05", "2020-01-02T03:04:05").forEach((written, read) -> assertEquals(
                            bounded("0..1", type, "[{\"v\":\"" + read + "\"}]", THE_VALUE),
                            bounded("0..1", type, "[{\"v\":\"" + written + "\"}]", THE_VALUE), type + " " + written));
        }
        assertTrue(bounded("0..1", "DateTime", "[{\"v\":\"2020-01-02T03:04:05+0100\"}]", THE_VALUE)
                .contains("2020-01-02T02:04:05"));
        assertEquals("[[1], [1]]", bounded("0..1", "DateTime", "[{\"v\":null},{}]",
                "m::P.all()->project(~[v: p|if($p.v->isEmpty(), |1, |0)])"));
    }

    @Test
    @DisplayName("the word null written as a date's text is no date, and no absent one")
    void testTheWordNullIsNoDate() {
        assertFalse(bounded("0..1", "DateTime", "[{\"v\":\"null\"}]", THE_VALUE).startsWith("["));
    }

    @Test
    @DisplayName("an offset after a minute, with no second, is read as one after a second is")
    void testOffsetOfADateToTheMinute() {
        String utc = bounded("0..1", "DateTime", "[{\"v\":\"2020-01-02T08:04\"}]", THE_VALUE);
        assertTrue(utc.contains("2020-01-02T08:04:00"), utc);
        assertEquals(utc, bounded("0..1", "DateTime", "[{\"v\":\"2020-01-02T03:04-0500\"}]", THE_VALUE));
    }

    @Test
    @DisplayName("each date of a list is read in UTC")
    void testOffsetsOfTheDatesOfAList() {
        String latest = "m::P.all()->project(~[v: p|$p.v->max()])";
        assertEquals(bounded("*", "DateTime", "[{\"v\":[\"2020-01-02T08:04:05\"]}]", latest),
                bounded("*", "DateTime", "[{\"v\":[\"2020-01-02T03:04:05-0500\",\"2020-01-02T08:04:05+0100\"]}]", latest));
        assertRaises("as a date", bounded("*", "DateTime", "[{\"v\":[\"2020-01-02T03:04:05+01:00\"]}]", latest));
    }

    @Test
    @DisplayName("an offset Pure does not read is refused, never dropped")
    void testOffsetOfADatePureDoesNotRead() {
        for (String written : java.util.List.of("2020-01-02T03:04:05+01:00", "2020-01-02T03:04:05-05",
                "2020-01-02T03-0500", "2020-01-02 03:04:05-0500")) {
            assertRaises("as a date", bounded("0..1", "DateTime", "[{\"v\":\"" + written + "\"}]", THE_VALUE));
        }
    }

    @Test
    @DisplayName("a digit of a second the database does not keep is refused, never cut")
    void testDigitsOfASecondInADocument() {
        assertEquals(bounded("0..1", "DateTime", "[{\"v\":\"2020-01-02T03:04:05.123456\"}]", THE_VALUE),
                bounded("0..1", "DateTime", "[{\"v\":\"2020-01-02T03:04:05.123456000Z\"}]", THE_VALUE));
        for (String written : java.util.List.of("2020-01-02T03:04:05.1234567", "2020-01-02T03:04:05.123456789Z",
                "2020-01-02T03:04:05.123456789+0100")) {
            assertRaises("more fraction digits", bounded("0..1", "DateTime", "[{\"v\":\"" + written + "\"}]", THE_VALUE));
        }
    }

    /** The date {@code read} takes out of an object of the document, each {@code DATE} in it {@code written}. */
    private String nested(String read, String type, String written) {
        return inherited("""
                Class m::Deep { d: Date[0..1]; }
                Class m::In { t: DateTime[0..1]; l: DateTime[*]; deep: m::Deep[0..1]; }
                Class m::S { id: String[1]; in: m::In[0..1]; }
                """, "v: " + type + ";", "v: " + read,
                "[{\"id\":\"a\",\"in\":{\"t\":\"DATE\",\"l\":[\"DATE\",\"DATE\"],\"deep\":{\"d\":\"DATE\"}}}]"
                        .replace("DATE", written));
    }

    @Test
    @DisplayName("a date inside an object of the document is read as one beside it is, at any depth")
    void testDateInsideAnObjectOfTheDocument() {
        for (String read : java.util.List.of("$src.in.t", "$src.in.deep.d")) {
            String utc = nested(read, "Date[0..1]", "2020-01-02T08:04:05");
            assertTrue(utc.contains("2020-01-02T08:04:05"), utc);
            assertEquals(utc, nested(read, "Date[0..1]", "2020-01-02T03:04:05-0500"));
            assertRaises("as a date", raised(() -> nested(read, "Date[0..1]", "2020-01-02T03:04:05-05:00")));
            assertRaises("more fraction digits", raised(() -> nested(read, "Date[0..1]", "2020-01-02T03:04:05.1234567")));
        }
        assertEquals("[{\"v\":null}]", inherited("Class m::In { t: DateTime[0..1]; } Class m::S { id: String[1]; in: m::In[0..1]; }",
                "v: DateTime[0..1];", "v: $src.in.t", "[{\"id\":\"a\"}]"));
    }

    @Test
    @DisplayName("each date of a list inside an object of the document is read in UTC")
    void testDatesOfAListInsideAnObjectOfTheDocument() {
        String utc = nested("$src.in.l", "DateTime[*]", "2020-01-02T08:04:05");
        assertTrue(utc.contains("2020-01-02T08:04:05"), utc);
        assertEquals(utc, nested("$src.in.l", "DateTime[*]", "2020-01-02T03:04:05-0500"));
        assertRaises("as a date", raised(() -> nested("$src.in.l", "DateTime[*]", "2020-01-02T03:04:05-05:00")));
    }

    private static String raised(org.junit.jupiter.api.function.Executable read) {
        return String.valueOf(assertThrows(RuntimeException.class, read).getMessage());
    }
}
