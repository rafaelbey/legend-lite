// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static com.legend.testbackend.Fixture.cells;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A runtime whose model store is a {@code ModelChainConnection}, declared by the model or written as a value: a
 *  model-to-model set reads its source in the chain's next mapping, as legend-engine reads it, also where the set's own
 *  mapping binds that class, and what the source navigates to is read where the source is. One mapping that includes
 *  them all answers the same. A {@code JsonModelConnection} of the source class comes before both. Each source class
 *  has two tables here: the chain's, and another only a mapping beside the chain reads. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class DeclaredChainRuntimeTest {

    private static final String MODEL = """
            ###Pure
            Class raw::Person { first: String[1]; last: String[1]; age: Integer[1]; cityId: Integer[0..1]; home: raw::City[0..1]; }
            Class raw::Team { name: String[1]; }
            Class raw::City { name: String[1]; id: Integer[1]; folk: raw::Person[*]; }
            Association raw::PersonTeam { members: raw::Person[*]; team: raw::Team[0..1]; }

            Class model::Person
            {
                name: String[1];
                age: Integer[1];
                team: model::Team[0..1];
                home: model::City[0..1];
            }
            Class model::Team { name: String[1]; members: model::Person[*]; }
            Class model::City { name: String[1]; folk: model::Person[*]; }
            Association model::Living { residents: model::Person[*]; town: model::City[0..1]; }

            Class top::Person { title: String[1]; team: top::Team[0..1]; home: top::City[0..1]; }
            Class top::Team { title: String[1]; members: top::Person[*]; }
            Class top::City { title: String[1]; folk: top::Person[*]; }

            function rt::over(connection: meta::core::runtime::Connection[1]): meta::core::runtime::Runtime[1]
            {
                ^meta::core::runtime::Runtime(connectionStores =
                    ^meta::core::runtime::ConnectionStore(element = 'ModelStore', connection = $connection));
            }
            function rt::kept(f: meta::pure::metamodel::function::FunctionDefinition<Any>[1]): meta::pure::metamodel::function::FunctionDefinition<Any>[1]
            {
                $f;
            }
            function rt::prepare(f: meta::pure::metamodel::function::FunctionDefinition<Any>[1], runtime: meta::core::runtime::Runtime[1]): meta::pure::metamodel::function::FunctionDefinition<Any>[1]
            {
                rt::kept($f);
            }
            function json::fixed(): meta::core::runtime::Runtime[1]
            {
                let people = '[{"first":"Jay","last":"Son","age":7}]';
                ^meta::core::runtime::Runtime(connectionStores = ^meta::core::runtime::ConnectionStore(
                    element = 'ModelStore',
                    connection = ^meta::external::store::model::JsonModelConnection(
                        class = raw::Person, url = 'data:application/json,' + $people)));
            }
            function json::of(class: Class<Any>[1], people: String[1]): meta::core::runtime::Runtime[1]
            {
                rt::over(json::at($class, 'data:application/json,' + $people));
            }
            function json::at(of: Class<Any>[1], url: String[1]): meta::core::runtime::Connection[1]
            {
                let address = $url;
                ^meta::external::store::model::JsonModelConnection(class = $of, url = $address);
            }
            function json::again(times: Integer[1]): meta::core::runtime::Runtime[1]
            {
                if($times == 0, | json::fixed(), | json::again($times - 1));
            }
            function json::either(of: String[1]): meta::core::runtime::Runtime[1] { json::fixed(); }
            function json::either(of: Integer[1]): meta::core::runtime::Runtime[1] { json::of(raw::Person, '[]'); }
            function json::one(): meta::core::runtime::Runtime[1] { json::either('one'); }
            function json::declared(): meta::core::runtime::Runtime[1] { json::RT.runtimeValue; }
            function json::stores(): meta::core::runtime::Runtime[1]
            {
                ^meta::core::runtime::Runtime(connectionStores = json::RT.runtimeValue.connectionStores);
            }
            Class json::Settings { runtime() { json::declared(); }: meta::core::runtime::Runtime[1]; }
            function chain::declared(): meta::core::runtime::Runtime[1] { model::BesideOtherRT.runtimeValue; }
            function chain::fixed(): meta::core::runtime::Runtime[1]
            {
                let mappings = [raw::Mapping];
                rt::over(^meta::external::store::model::ModelChainConnection(mappings = $mappings));
            }
            function chain::of(mapping: meta::pure::mapping::Mapping[1]): meta::core::runtime::Runtime[1]
            {
                rt::over(chain::through($mapping));
            }
            function chain::through(first: meta::pure::mapping::Mapping[1]): meta::core::runtime::Connection[1]
            {
                ^meta::external::store::model::ModelChainConnection(mappings = [$first]);
            }
            function chain::mappings(): meta::pure::mapping::Mapping[*] { [raw::Mapping]; }
            function chain::again(times: Integer[1]): meta::pure::mapping::Mapping[*]
            {
                if($times == 0, | chain::mappings(), | chain::again($times - 1));
            }
            function chain::a(m: meta::pure::mapping::Mapping[1]): meta::core::runtime::Runtime[1] { chain::b($m); }
            function chain::b(m: meta::pure::mapping::Mapping[1]): meta::core::runtime::Runtime[1] { chain::c($m); }
            function chain::c(m: meta::pure::mapping::Mapping[1]): meta::core::runtime::Runtime[1] { chain::d($m); }
            function chain::d(m: meta::pure::mapping::Mapping[1]): meta::core::runtime::Runtime[1] { chain::of($m); }
            function names::through(runtime: meta::core::runtime::Runtime[1]): meta::pure::metamodel::relation::Relation<Any>[1]
            {
                model::Person.all()->project(~[n: x | $x.name])->from(model::BesideOther, $runtime);
            }
            function names::over(connection: meta::core::runtime::Connection[1]): meta::pure::metamodel::relation::Relation<Any>[1]
            {
                let runtime = rt::over($connection);
                names::through($runtime);
            }

            ###Relational
            Database store::DB
            (
                Table PERSON (ID INT PRIMARY KEY, FIRST VARCHAR(20), LAST VARCHAR(20), AGE INT, TEAM INT, CITY INT)
                Table TEAM (ID INT PRIMARY KEY, NAME VARCHAR(20))
                Table CITY (ID INT PRIMARY KEY, NAME VARCHAR(20))
                Join PersonTeam(PERSON.TEAM = TEAM.ID)
                Join PersonCity(PERSON.CITY = CITY.ID)

                Table OTHER_PERSON (ID INT PRIMARY KEY, FIRST VARCHAR(20), LAST VARCHAR(20), AGE INT, TEAM INT, CITY INT)
                Table OTHER_TEAM (ID INT PRIMARY KEY, NAME VARCHAR(20))
                Table OTHER_CITY (ID INT PRIMARY KEY, NAME VARCHAR(20))
                Join OtherPersonTeam(OTHER_PERSON.TEAM = OTHER_TEAM.ID)
                Join OtherPersonCity(OTHER_PERSON.CITY = OTHER_CITY.ID)
            )

            ###Mapping
            Mapping raw::Mapping
            (
                raw::Person: Relational
                {
                    first: [store::DB] PERSON.FIRST,
                    last: [store::DB] PERSON.LAST,
                    age: [store::DB] PERSON.AGE,
                    cityId: [store::DB] PERSON.CITY,
                    home: [store::DB] @PersonCity
                }
                raw::Team: Relational { name: [store::DB] TEAM.NAME }
                raw::City: Relational { name: [store::DB] CITY.NAME, id: [store::DB] CITY.ID, folk: [store::DB] @PersonCity }
                raw::PersonTeam: Relational
                {
                    AssociationMapping (members: [store::DB] @PersonTeam, team: [store::DB] @PersonTeam)
                }
            )
            Mapping raw::Other
            (
                raw::Person: Relational
                {
                    first: [store::DB] OTHER_PERSON.FIRST,
                    last: [store::DB] OTHER_PERSON.LAST,
                    age: [store::DB] OTHER_PERSON.AGE,
                    cityId: [store::DB] OTHER_PERSON.CITY,
                    home: [store::DB] @OtherPersonCity
                }
                raw::Team: Relational { name: [store::DB] OTHER_TEAM.NAME }
                raw::City: Relational { name: [store::DB] OTHER_CITY.NAME, id: [store::DB] OTHER_CITY.ID, folk: [store::DB] @OtherPersonCity }
                raw::PersonTeam: Relational
                {
                    AssociationMapping (members: [store::DB] @OtherPersonTeam, team: [store::DB] @OtherPersonTeam)
                }
            )

            Mapping model::Mapping
            (
                model::Person: Pure
                {
                    ~src raw::Person
                    name: $src.first + ' ' + $src.last,
                    age: $src.age,
                    team: $src.team,
                    home: $src.home
                }
                model::Team: Pure { ~src raw::Team name: $src.name, members: $src.members }
                model::City: Pure { ~src raw::City name: $src.name, folk: $src.folk }
            )
            Mapping model::Other
            (
                include raw::Other
                model::Person: Pure
                {
                    ~src raw::Person
                    name: 'Other ' + $src.first,
                    age: $src.age,
                    team: $src.team,
                    home: $src.home
                }
                model::Team: Pure { ~src raw::Team name: 'Other ' + $src.name, members: $src.members }
                model::City: Pure { ~src raw::City name: 'Other ' + $src.name, folk: $src.folk }
            )
            Mapping model::InOne ( include model::Mapping include raw::Mapping )
            Mapping model::BesideOther ( include model::Mapping include raw::Other )

            Mapping cross::Mapping
            (
                *model::Person[person]: Pure
                {
                    ~src raw::Person
                    name: $src.first + ' ' + $src.last,
                    +lives: Integer[0..1]: $src.cityId
                }
                *model::City[city]: Pure { ~src raw::City name: $src.name, +key: Integer[1]: $src.id }
                model::Living: XStore
                {
                    town[person, city]: $this.lives == $that.key,
                    residents[city, person]: $this.key == $that.lives
                }
            )
            Mapping cross::InOne ( include cross::Mapping include raw::Mapping )
            Mapping cross::BesideOther ( include cross::Mapping include raw::Other )

            Mapping top::Mapping
            (
                top::Person: Pure { ~src model::Person title: 'M ' + $src.name, team: $src.team, home: $src.home }
                top::Team: Pure { ~src model::Team title: 'T ' + $src.name, members: $src.members }
                top::City: Pure { ~src model::City title: 'C ' + $src.name, folk: $src.folk }
            )
            Mapping top::InOne ( include top::Mapping include model::InOne )
            Mapping top::BesideOther ( include top::Mapping include model::Other )

            Mapping json::Alone
            (
                model::Person: Pure { ~src raw::Person name: $src.first + ' ' + $src.last }
            )
            Mapping json::BesideOther
            (
                model::Person: Pure { ~src raw::Person name: $src.first + ' ' + $src.last }
                raw::Person: Relational
                {
                    first: [store::DB] OTHER_PERSON.FIRST,
                    last: [store::DB] OTHER_PERSON.LAST,
                    age: [store::DB] OTHER_PERSON.AGE
                }
            )

            ###Connection
            RelationalDatabaseConnection store::Connection
            {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }
            ModelChainConnection raw::Chain { mappings: [ raw::Mapping ]; }
            ModelChainConnection model::Chain { mappings: [ model::Mapping, raw::Mapping ]; }
            ModelChainConnection top::Chain { mappings: [ top::Mapping ]; }

            ###Connection
            JsonModelConnection json::Conn { class: raw::Person; url: 'data:application/json,[{"first":"Ray","last":"Son","age":8}]'; }
            ###Runtime
            Runtime model::InOneRT { mappings: [ model::InOne ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            Runtime model::ChainRT
            {
                mappings: [ model::Mapping ];
                connections: [ ModelStore: [ chain: raw::Chain ], store::DB: [ c: store::Connection ] ];
            }
            Runtime model::BesideOtherRT
            {
                mappings: [ model::BesideOther ];
                connections: [ ModelStore: [ chain: raw::Chain ], store::DB: [ c: store::Connection ] ];
            }
            Runtime model::WrongChainRT
            {
                mappings: [ model::Mapping ];
                connections: [ ModelStore: [ chain: top::Chain ], store::DB: [ c: store::Connection ] ];
            }
            Runtime model::TwoChainsRT
            {
                mappings: [ model::Mapping, raw::Mapping ];
                connections: [ ModelStore: [ a: raw::Chain, b: top::Chain ], store::DB: [ c: store::Connection ] ];
            }
            Runtime json::Named { mappings: [ json::Alone, json::BesideOther ]; connections: [ ModelStore: [ json: json::Conn ], store::DB: [ c: store::Connection ] ]; }
            Runtime json::RT
            {
                mappings: [ json::Alone, json::BesideOther ];
                connections:
                [
                    ModelStore:
                    [
                        chain: raw::Chain,
                        json: #{
                            JsonModelConnection
                            {
                                class: raw::Person;
                                url: 'data:application/json,[{"first":"Ray","last":"Son","age":8}]';
                            }
                        }#
                    ],
                    store::DB: [ c: store::Connection ]
                ];
            }
            Runtime top::InOneRT { mappings: [ top::InOne ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            Runtime top::ChainRT
            {
                mappings: [ top::Mapping ];
                connections: [ ModelStore: [ chain: model::Chain ], store::DB: [ c: store::Connection ] ];
            }
            Runtime top::BesideOtherRT
            {
                mappings: [ top::BesideOther ];
                connections: [ ModelStore: [ chain: model::Chain ], store::DB: [ c: store::Connection ] ];
            }
            """;

    private static final String NAMES = "model::Person.all()->project(~[n: x | $x.name])";

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "PERSON", List.of(cells(1, "John", "Smith", 30, 1, 1), cells(2, "Jane", "Doe", 40, 1, 2),
                    cells(3, "Jim", "Poe", 50, 2, null)),
            "TEAM", List.of(cells(1, "Red"), cells(2, "Blue")),
            "CITY", List.of(cells(1, "Rome"), cells(2, "Oslo"), cells(3, "Void")),
            "OTHER_PERSON", List.of(cells(4, "Omar", "Other", 98, 3, 3), cells(5, "Olga", "Other", 99, 1, 3)),
            "OTHER_TEAM", List.of(cells(1, "Other red"), cells(3, "Other blue")),
            "OTHER_CITY", List.of(cells(1, "Other rome"), cells(3, "Other void")));

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture stmt = Fixture.on(connection)) {
            stmt.seed(Compiler.parseModel(MODEL).elements(), ROWS);
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    private String answer(String query, String runtime) {
        Lean.Result result = Lean.run(MODEL, query, runtime, connection);
        return query.contains("->serialize(") ? result.json()
                : result.rows().stream().map(String::valueOf).sorted().toList().toString();
    }

    private static String fetch(String cls, String tree) {
        return cls + ".all()->graphFetch(#{ " + cls + " { " + tree + " } }#)->serialize(#{ " + cls + " { " + tree
                + " } }#)";
    }

    private void theSame(List<String> queries, String inOne, String... chains) {
        for (String query : queries) {
            String expected = answer(query, inOne);
            assertFalse(expected.equals("[]") || expected.contains("Other"), query + ": " + expected);
            for (String chain : chains) {
                assertEquals(expected, answer(query, chain), chain + ": " + query);
            }
        }
    }

    @Test
    void aSetsSourceIsReadInTheChainsNextMapping() {
        assertEquals("[[Jane Doe], [Jim Poe], [John Smith]]", answer(NAMES, "model::ChainRT"));
        assertEquals("[[Jane Doe], [Jim Poe], [John Smith]]", answer(NAMES, "model::BesideOtherRT"));
    }

    @Test
    void underAnExplicitMappingToo() {
        for (String of : List.of("model::Mapping, model::ChainRT", "model::BesideOther, model::BesideOtherRT")) {
            assertEquals("[[Jane Doe], [Jim Poe], [John Smith]]", answer(NAMES + "->from(" + of + ")", "model::ChainRT"),
                    of);
        }
    }

    /** The chain a query names itself, on a runtime that binds none: its first mapping is the query's, as legend-engine
     *  reads it, or the {@code from()}'s is. */
    @Test
    void aQuerysOwnChainIsReadTheSame() {
        String chained = NAMES + "->meta::pure::mapping::withChainedMappings([";
        assertEquals("[[Olga Other], [Omar Other]]", answer(NAMES + "->from(model::BesideOther, model::InOneRT)",
                "model::InOneRT"));
        for (String mapping : List.of("model::Mapping", "model::BesideOther")) {
            for (String query : List.of(chained + mapping + ", raw::Mapping])->from(model::InOneRT)",
                    chained + "raw::Mapping])->from(" + mapping + ", model::InOneRT)")) {
                assertEquals("[[Jane Doe], [Jim Poe], [John Smith]]", answer(query, "model::InOneRT"), query);
            }
        }
        assertEquals("[[Ray Son]]", answer(chained + "json::BesideOther, raw::Mapping])->from(json::RT)",
                "json::RT"));
    }

    @Test
    void whatTheSourceNavigatesToIsReadWhereTheSourceIs() {
        theSame(List.of(
                "model::Person.all()->project(~[n: x | $x.name, c: x | $x.home.name])",
                "model::Person.all()->filter(x | $x.home.name == 'Rome')->project(~[n: x | $x.name])",
                "model::Person.all()->filter(x | $x.home->isEmpty())->project(~[n: x | $x.name])",
                "model::Person.all()->groupBy([x | $x.home.name], [agg(x | $x.age, y | $y->sum())], ['c', 'a'])",
                "model::City.all()->project(~[c: x | $x.name, n: x | $x.folk.name])",
                "model::City.all()->filter(x | $x.folk->isEmpty())->project(~[c: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->exists(f | $f.home->isNotEmpty()))->project(~[c: x | $x.name])",
                fetch("model::Person", "name, team { name, members { name } }, home { name, folk { name } }"),
                fetch("model::Team", "name, members { name, home { name } }"),
                fetch("model::City", "name, folk { name, team { name } }")),
                "model::InOneRT", "model::ChainRT", "model::BesideOtherRT");
    }

    @Test
    void soAreThoseOfAChainOfTwoMappings() {
        theSame(List.of(
                "top::Person.all()->project(~[t: x | $x.title])",
                fetch("top::Person", "title, team { title, members { title } }, home { title, folk { title } }"),
                fetch("top::Team", "title, members { title, home { title } }"),
                fetch("top::City", "title, folk { title, team { title } }")),
                "top::InOneRT", "top::ChainRT", "top::BesideOtherRT");
    }

    /** An association between two model-to-model sets joins their sources, each read where the chain says. */
    @Test
    void anAssociationBetweenTwoSetsReadsBothSourcesInTheChain() {
        for (String query : List.of(
                "model::Person.all()->project(~[n: x | $x.name, c: x | $x.town.name])",
                "model::Person.all()->filter(x | $x.town.name == 'Rome')->project(~[n: x | $x.name])",
                "model::City.all()->project(~[c: x | $x.name, n: x | $x.residents.name])")) {
            String expected = answer(query + "->from(cross::InOne, model::InOneRT)", "model::InOneRT");
            assertFalse(expected.equals("[]") || expected.contains("Other"), query + ": " + expected);
            for (String of : List.of("cross::Mapping, model::ChainRT", "cross::BesideOther, model::BesideOtherRT",
                    "cross::Mapping, chain::fixed()", "cross::BesideOther, chain::fixed()")) {
                assertEquals(expected, answer(query + "->from(" + of + ")", "model::InOneRT"), of + ": " + query);
            }
        }
    }

    /** A JSON connection of the source class comes before the chain, and before a set of the class beside the set. */
    @Test
    void theSourcesJsonConnectionComesFirst() {
        for (String mapping : List.of("json::Alone", "json::BesideOther")) {
            assertEquals("[[Ray Son]]", answer(NAMES + "->from(" + mapping + ", json::RT)", "json::RT"), mapping);
        }
    }

    private static final String STORE = "^meta::core::runtime::ConnectionStore(element = 'ModelStore', connection = ";
    private static final String RUNTIME = "^meta::core::runtime::Runtime(connectionStores = " + STORE;
    private static final String CHAIN = "^meta::external::store::model::ModelChainConnection(mappings = raw::Mapping)";
    private static final String JAY = "[{\"first\":\"Jay\",\"last\":\"Son\",\"age\":7}]";
    private static final String BY_CHAIN = "[[Jane Doe], [Jim Poe], [John Smith]]";

    private static String json(String cls, String records) {
        return "^meta::external::store::model::JsonModelConnection(class = " + cls + ", url = 'data:application/json,"
                + records + "')";
    }

    /** A runtime written in the query, or answered by a function: its JSON connection is read whichever way its class
     *  and url are written, comes first there too, and is its own, not one that another runtime of the model has. */
    @Test
    void soDoesTheJsonConnectionOfARuntimeValue() {
        String people = "'" + JAY + "'";
        String inline = RUNTIME + "^meta::external::store::model::JsonModelConnection(class = raw::Person,"
                + " url = 'data:application/json,' + ";
        for (String mapping : List.of("json::Alone", "json::BesideOther")) {
            String from = NAMES + "->from(" + mapping + ", ";
            for (String query : List.of(
                    from + inline + people + "))))",
                    "|let people = " + people + "; " + from + inline + "$people))));",
                    "|let people = " + people + "; let runtime = " + inline + "$people))); " + from + "$runtime);",
                    from + "json::fixed())",
                    "|let runtime = json::fixed(); " + from + "$runtime);",
                    from + "json::one())",
                    from + "json::of(raw::Person, " + people + "))",
                    "|let people = " + people + "; " + from + "json::of(raw::Person, $people));",
                    "|let people = " + people + "; let runtime = json::of(raw::Person, $people); " + from
                            + "$runtime);",
                    from + "rt::over(" + json("raw::Person", JAY) + "))",
                    from + "rt::over(json::at(raw::Person, 'data:application/json,' + " + people + ")))",
                    "|let connection = " + json("raw::Person", JAY) + "; " + from + "rt::over($connection));",
                    from + "if(true, | json::fixed(), | chain::fixed()))")) {
                assertEquals("[[Jay Son]]", answer(query, "model::ChainRT"), query);
            }
        }
    }

    /** So is a runtime value's chain, on a runtime that binds none. */
    @Test
    void theChainOfARuntimeValueIsReadHoweverItIsWritten() {
        String inline = RUNTIME + "^meta::external::store::model::ModelChainConnection(mappings = ";
        for (String mapping : List.of("model::Mapping", "model::BesideOther")) {
            String from = NAMES + "->from(" + mapping + ", ";
            for (String query : List.of(
                    from + inline + "raw::Mapping))))",
                    from + inline + "[raw::Mapping]))))",
                    from + inline + "chain::mappings()))))",
                    "|let first = raw::Mapping; " + from + inline + "$first))));",
                    "|let first = raw::Mapping; " + from + inline + "[$first]))));",
                    from + "chain::fixed())",
                    from + "chain::of(raw::Mapping))",
                    from + "chain::a(raw::Mapping))",
                    "|let first = raw::Mapping; let runtime = chain::a($first); " + from + "$runtime);",
                    from + "rt::over(" + CHAIN + "))",
                    from + "rt::over(chain::through(raw::Mapping)))",
                    "|let connection = " + CHAIN + "; " + from + "rt::over($connection));")) {
                assertEquals(BY_CHAIN, answer(query, "model::InOneRT"), query);
            }
        }
    }

    /** A function that answers a declared runtime's value answers that runtime, all it has with it. */
    @Test
    void soAreThoseOfADeclaredRuntimeAFunctionAnswers() {
        for (Map.Entry<String, String> declared : Map.of("json::declared()", "[[Ray Son]]", "chain::declared()",
                BY_CHAIN, "^json::Settings().runtime()", "[[Ray Son]]", "{|json::declared()}->eval()", "[[Ray Son]]",
                "json::declared__Runtime_1_->eval()", "[[Ray Son]]").entrySet()) {
            String from = NAMES + "->from(json::BesideOther, ";
            for (String query : List.of(from + declared.getKey() + ")",
                    "|let runtime = " + declared.getKey() + "; " + from + "$runtime);",
                    "|meta::pure::router::execute(|" + NAMES + ", json::BesideOther, " + declared.getKey()
                            + ", []).values")) {
                for (String request : List.of("model::InOneRT", "model::BesideOtherRT", "json::RT")) {
                    assertEquals(declared.getValue(), answer(query, request), request + ": " + query);
                }
            }
        }
    }

    /** So does a function an instance holds, called where the runtime is written. */
    @Test
    void soAreThoseOfARuntimeAnInstancesFunctionAnswers() {
        for (Map.Entry<String, String> held : Map.of("json::fixed()", "[[Jay Son]]", "json::of(raw::Person, '[]')", "[]",
                "json::RT.runtimeValue", "[[Ray Son]]", "json::declared()", "[[Ray Son]]", "chain::fixed()", BY_CHAIN)
                .entrySet()) {
            String holder = "^meta::pure::functions::collection::AggregateValue<Integer, meta::core::runtime::Runtime,"
                    + " Integer>(mapFn = {i: Integer[1] | " + held.getKey() + "},"
                    + " aggregateFn = {r: meta::core::runtime::Runtime[*] | $r->size()})";
            String runtime = holder + ".mapFn->eval(1)->toOne()";
            String from = NAMES + "->from(json::BesideOther, ";
            for (String query : List.of(from + runtime + ")", "|let runtime = " + runtime + "; " + from + "$runtime);",
                    "|let holder = " + holder + "; " + from + "$holder.mapFn->eval(1)->toOne());",
                    "|meta::pure::router::execute(|" + NAMES + ", json::BesideOther, " + runtime + ", []).values")) {
                assertEquals(held.getValue(), answer(query, "model::InOneRT"), query);
            }
        }
    }

    /** A function a runtime holds is code: what it calls is no connection of the runtime, and hides none it has. */
    @Test
    void aFunctionARuntimeHoldsIsNotReadForThem() {
        String prepared = "^meta::core::runtime::EngineRuntime(preprocessFunction = rt::prepare_FunctionDefinition_1__Runtime_1"
                + "__FunctionDefinition_1_, connectionStores = ^meta::core::runtime::ConnectionStore(element = 'ModelStore',"
                + " connection = ";
        assertEquals(BY_CHAIN, answer(NAMES + "->from(model::BesideOther, " + prepared + CHAIN + ")))",
                "model::InOneRT"));
        assertEquals("[[Jay Son]]", answer(NAMES + "->from(model::BesideOther, " + prepared + json("raw::Person", JAY)
                + ")))", "model::InOneRT"));
    }

    /** A function that takes the runtime, or the connection, reads what each call gives it. */
    @Test
    void soAreThoseOfARuntimeAFunctionIsGiven() {
        for (String query : List.of("names::through(chain::fixed())", "names::through(chain::of(raw::Mapping))",
                "names::through(" + RUNTIME + CHAIN + ")))", "names::over(" + CHAIN + ")",
                "|let runtime = chain::fixed(); names::through($runtime);",
                "names::through(model::BesideOtherRT.runtimeValue)")) {
            assertEquals(BY_CHAIN, answer(query, "model::InOneRT"), query);
        }
        for (String query : List.of("names::through(json::fixed())", "names::over(" + json("raw::Person", JAY) + ")")) {
            assertEquals("[[Jay Son]]", answer(query, "model::InOneRT"), query);
        }
        assertEquals("[[Olga Other], [Omar Other]]", answer("names::through(json::of(raw::City, '[]'))",
                "model::InOneRT"));
    }

    /** A copy of a runtime has the connections it says, beside those it keeps. */
    @Test
    void aCopyHasTheConnectionsItSays() {
        String from = NAMES + "->from(model::BesideOther, ";
        String people = "|let runtime = " + RUNTIME + json("raw::Person", JAY) + ")); " + from;
        assertEquals(BY_CHAIN, answer(people + "^$runtime(connectionStores = " + STORE + CHAIN + ")));",
                "model::InOneRT"));
        assertEquals("[[Jay Son]]", answer(people + "^$runtime(connectionStores += " + STORE + CHAIN + ")));",
                "model::InOneRT"));
        assertEquals(BY_CHAIN, answer("|let runtime = " + RUNTIME + json("raw::City", "[]") + ")); " + from
                + "^$runtime(connectionStores += " + STORE + CHAIN + ")));", "model::InOneRT"));
        assertEquals("[[Jay Son]]", answer("|let connection = " + json("raw::Person", "[]") + "; " + from
                + "rt::over(^$connection(url = 'data:application/json," + JAY + "')));", "model::InOneRT"));
    }

    /** Never dropped: the class would then be read elsewhere. */
    @Test
    void aConnectionThatIsNotKnownIsRefused() {
        String notKnown = " not known when the query is planned is not supported yet";
        String from = NAMES + "->from(json::BesideOther, ";
        assertEquals("a JsonModelConnection of 'raw::Person' whose url is" + notKnown,
                refusal(from + "json::of(raw::Person, '[]'->toUpper()))", "model::ChainRT"));
        assertEquals("a ModelChainConnection whose mappings are" + notKnown, refusal(from + RUNTIME
                + "^meta::external::store::model::ModelChainConnection(mappings = chain::again(1)))))",
                "model::InOneRT"));
        assertEquals("a runtime whose model connections are" + notKnown,
                refusal(from + "if('a'->toUpper() == 'A', | json::fixed(), | chain::fixed()))", "model::InOneRT"));
        assertEquals("the model connections of 'json::again', a function that cannot be inlined, are not supported yet",
                refusal(from + "json::again(1))", "model::ChainRT"));
        assertEquals("a runtime whose model connections are" + notKnown, refusal(from
                + "^meta::core::runtime::Runtime(connectionStores = json::RT.runtimeValue.connectionStores))",
                "model::InOneRT"));
        assertEquals("a runtime whose model connections are" + notKnown, refusal(from
                + "^meta::core::runtime::Runtime(connectionStores = json::Named.runtimeValue.connectionStores))",
                "model::InOneRT"));
        assertEquals("a runtime whose model connections are" + notKnown, refusal(from + "json::stores())",
                "model::InOneRT"));
        assertEquals("a runtime that is not known when the query is planned, as it depends on $people, is not supported"
                + " yet", refusal("{people: String[1] | " + from + "json::of(raw::Person, $people))}",
                "model::InOneRT"));
    }

    /** A query's own runtime stands alone, declared or a value: neither the request's nor that of a {@code from()}
     *  around it is read for what it does not have. */
    @Test
    void aQuerysOwnRuntimeStandsAlone() {
        String none = "[[Olga Other], [Omar Other]]";
        String from = NAMES + "->from(json::BesideOther, ";
        for (Map.Entry<String, String> own : Map.of("model::InOneRT", none, "model::InOneRT.runtimeValue", none,
                "^meta::core::runtime::Runtime()", none, "json::of(raw::City, '[]')", none,
                "json::fixed()", "[[Jay Son]]", "chain::fixed()", BY_CHAIN,
                "model::BesideOtherRT", BY_CHAIN, "model::BesideOtherRT.runtimeValue", BY_CHAIN,
                "json::RT", "[[Ray Son]]", "json::RT.runtimeValue", "[[Ray Son]]").entrySet()) {
            String query = from + own.getKey() + ")";
            for (String request : List.of("model::InOneRT", "model::BesideOtherRT", "json::RT")) {
                assertEquals(own.getValue(), answer(query, request), request + ": " + query);
                if (!own.getKey().endsWith("RT")) {
                    String run = "|meta::pure::router::execute(|" + NAMES + ", json::BesideOther, " + own.getKey()
                            + ", []).values";
                    assertEquals(own.getValue(), answer(run, request), request + ": " + run);
                }
            }
            for (String around : List.of("json::fixed()", "chain::fixed()", "json::RT")) {
                String inner = query + "->from(json::BesideOther, " + around + ")";
                assertEquals(own.getValue(), answer(inner, "model::InOneRT"), inner);
            }
        }
    }

    /** What a table's row navigates to is its own row's, beside a JSON connection of that class. */
    @Test
    void aJsonConnectionIsNoTargetOfATablesNavigation() {
        String json = "->from(model::InOne, " + RUNTIME + json("raw::City", "[{\"name\":\"Json\"}]") + ")))";
        String tables = "->from(model::InOne, model::InOneRT)";
        String homes = "model::Person.all()->project(~[n: x | $x.home.name])";
        String cities = "model::City.all()->project(~[n: x | $x.name])";
        assertEquals("[[Json]]", answer(cities + json, "model::InOneRT"));
        assertEquals("[[Oslo], [Rome], [null]]", answer(homes + json, "model::InOneRT"));
        assertEquals("[[John Smith]]", answer("model::Person.all()->filter(x | $x.home.name == 'Rome')"
                + "->project(~[n: x | $x.name])" + json, "model::InOneRT"));
        for (String query : List.of(cities + json + "->concatenate(" + homes + tables + ")",
                homes + tables + "->concatenate(" + cities + json + ")")) {
            assertEquals("[[Json], [Oslo], [Rome], [null]]", answer(query, "model::InOneRT"), query);
        }
    }

    /** Each part of a query reads its own runtime's: the JSON connection of one is no source of the other's. */
    @Test
    void twoRuntimesOfOneQueryAreReadApart() {
        String json = NAMES + "->from(model::Mapping, ^meta::core::runtime::Runtime(connectionStores ="
                + " ^meta::core::runtime::ConnectionStore(element = 'ModelStore',"
                + " connection = ^meta::external::store::model::JsonModelConnection("
                + "class = raw::Person,"
                + " url = 'data:application/json,[{\"first\":\"Jay\",\"last\":\"Son\",\"age\":7}]'))))";
        String chain = NAMES + "->from(model::Mapping, model::ChainRT)";
        for (String query : List.of(json + "->concatenate(" + chain + ")", chain + "->concatenate(" + json + ")")) {
            assertEquals("[[Jane Doe], [Jay Son], [Jim Poe], [John Smith]]", answer(query, "model::ChainRT"), query);
        }
    }

    /** A chain is for a set's source: a class the query itself asks for is read in the query's own mapping alone. */
    @Test
    void aClassOnlyTheChainMapsIsNotTheQuerysToRead() {
        assertEquals("runtime 'model::ChainRT' has 0 mappings binding class 'raw::Person' (of 1 candidates);"
                + " class-query dispatch needs exactly one", refusal("raw::Person.all()->project(~[n: x | $x.first])",
                "model::ChainRT"));
    }

    @Test
    void aSourceTheChainsNextMappingDoesNotMapIsRefused_namingIt() {
        assertEquals("class 'raw::Person', which a set of mapping 'model::Mapping' maps from, is not mapped in"
                + " 'top::Mapping', the next mapping of the chain runtime 'model::WrongChainRT' binds",
                refusal(NAMES, "model::WrongChainRT"));
    }

    /** As legend-engine: more than one is refused, by the query that reads a source through them. */
    @Test
    void twoChainsOfOneRuntimeAreRefusedWhereOneIsRead() {
        assertEquals("runtime 'model::TwoChainsRT' binds 2 ModelChainConnections, and a runtime has one: merge their"
                + " mappings into one", refusal(NAMES, "model::TwoChainsRT"));
        assertEquals("[[Blue], [Red]]", answer("raw::Team.all()->project(~[n: x | $x.name])", "model::TwoChainsRT"));
    }

    private String refusal(String query, String runtime) {
        String message = assertThrows(RuntimeException.class, () -> answer(query, runtime)).getMessage();
        return message.substring(message.indexOf("] ") + 1).strip();
    }
}
