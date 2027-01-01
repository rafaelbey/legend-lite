// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A property its class declares a list, mapped to one value or none: a fetch writes the list of it, or the empty list,
 *  and a table the value. The answers are legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ListOfOneValueTest {

    private static final String MODEL = """
            ###Pure
            Class m::Named { names: String[*]; }
            Class m::Person extends m::Named { id: Integer[1]; ages: Integer[*]; born: StrictDate[*]; pair: String[0..2]; card: m::Card[0..1];
              desks: Integer[*];
              copy() { $this.names }: String[*]; }
            Class m::Desk { id: Integer[1]; person: m::Person[0..1]; }
            Class m::Card { names: String[*]; }
            Class m::Row { desks: m::DeskRow[*]; id: Integer[1]; name: String[0..1]; age: Integer[0..1]; born: StrictDate[0..1]; }
            Class m::DeskRow { id: Integer[1]; row: m::Row[0..1]; }
            ###Relational
            Database m::DB
            (
                Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), AGE INTEGER, BORN DATE)
                Table DESK (ID INTEGER PRIMARY KEY, PERSON INTEGER)
                Join At(DESK.PERSON = PERSON.ID)
            )
            ###Mapping
            Mapping m::Relational
            (
                *m::Person: Relational
                {
                    ~mainTable [m::DB] PERSON
                    id: [m::DB] PERSON.ID, names: [m::DB] PERSON.NAME, ages: [m::DB] PERSON.AGE,
                    born: [m::DB] PERSON.BORN, pair: [m::DB] PERSON.NAME,
                    card ( names: [m::DB] PERSON.NAME )
                }
                *m::Desk: Relational { ~mainTable [m::DB] DESK id: [m::DB] DESK.ID, person: [m::DB] @At }
            )
            Mapping m::Rows
            (
                *m::Row: Relational
                {
                    ~mainTable [m::DB] PERSON
                    id: [m::DB] PERSON.ID, name: [m::DB] PERSON.NAME, age: [m::DB] PERSON.AGE, born: [m::DB] PERSON.BORN,
                    desks: [m::DB] @At
                }
                *m::DeskRow: Relational { ~mainTable [m::DB] DESK id: [m::DB] DESK.ID, row: [m::DB] @At }
            )
            Mapping m::Pure
            (
                *m::Person: Pure
                { ~src m::Row id: $src.id, names: $src.name, ages: $src.age, born: $src.born, pair: $src.name,
                  desks: $src.desks->size() }
                *m::Desk: Pure { ~src m::DeskRow id: $src.id, person: $src.row }
            )
            ###Connection
            RelationalDatabaseConnection m::Connection
            { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::OfRelational { mappings: [ m::Relational ]; connections: [ m::DB: [ c: m::Connection ] ]; }
            Runtime m::OfPure
            {
                mappings: [ m::Pure ];
                connections:
                [
                    m::DB: [ c: m::Connection ],
                    ModelStore: [ s: #{ ModelChainConnection { mappings: [ m::Rows ]; } }# ]
                ];
            }
            """;

    private static final List<String> RUNTIMES = List.of("m::OfRelational", "m::OfPure");

    private Sessions.Session session;

    @BeforeEach
    void setUp() {
        session = LaneFloor.backend().openSession();
        for (String sql : List.of("DROP TABLE IF EXISTS PERSON", "DROP TABLE IF EXISTS DESK",
                "CREATE TABLE PERSON (ID INTEGER, NAME VARCHAR(20), AGE INTEGER, BORN DATE)",
                "INSERT INTO PERSON VALUES (1, 'Ann', 30, '2020-01-02'), (2, NULL, NULL, NULL)",
                "CREATE TABLE DESK (ID INTEGER, PERSON INTEGER)",
                "INSERT INTO DESK VALUES (1, 1), (2, 2), (3, NULL)")) {
            try (Fixture f = Fixture.on(session)) {
                f.execute(sql);
            }
        }
    }

    @AfterEach
    void tearDown() {
        session.close();
    }

    @Test
    void aFetchWritesTheListOfIt() {
        for (String runtime : RUNTIMES) {
            assertEquals("[{\"id\":1,\"names\":[\"Ann\"],\"ages\":[30],\"born\":[\"2020-01-02\"],\"pair\":[\"Ann\"]},"
                    + "{\"id\":2,\"names\":[],\"ages\":[],\"born\":[],\"pair\":[]}]",
                    fetched("m::Person", "id, names, ages, born, pair", runtime), runtime);
        }
    }

    @Test
    void aFetchedChildWritesItToo() {
        for (String runtime : RUNTIMES) {
            assertEquals("[{\"id\":1,\"person\":{\"names\":[\"Ann\"]}},{\"id\":2,\"person\":{\"names\":[]}},"
                    + "{\"id\":3,\"person\":null}]", fetched("m::Desk", "id, person{names}", runtime), runtime);
        }
    }

    @Test
    void aDerivedPropertyDeclaredAListWritesItToo() {
        assertEquals("[{\"id\":1,\"copy()\":[\"Ann\"]},{\"id\":2,\"copy()\":[]}]",
                fetched("m::Person", "id, copy()", "m::OfRelational"));
    }

    @Test
    void aCountOfTheSourcesObjectsIsWrittenAsOneToo() {
        assertEquals("[{\"id\":1,\"desks\":[1]},{\"id\":2,\"desks\":[1]}]", fetched("m::Person", "id, desks", "m::OfPure"));
    }

    @Test
    void withoutEmptySetsAnEmptyListIsLeftOut() {
        for (String nulls : List.of("false", "true")) {
            String config = ", meta::pure::graphFetch::execution::alloyConfig(false, false, " + nulls + ", true)";
            for (String runtime : RUNTIMES) {
                assertEquals("[{\"id\":1,\"names\":[\"Ann\"]},{\"id\":2}]",
                        fetched("m::Person", "id, names", config, runtime), runtime);
                assertEquals("[{\"id\":1,\"person\":{\"id\":1,\"names\":[\"Ann\"]}},{\"id\":2,\"person\":{\"id\":2}},"
                        + "{\"id\":3}]", fetched("m::Desk", "id, person{id, names}", config, runtime), runtime);
            }
            assertEquals("[{\"id\":1,\"card\":{\"names\":[\"Ann\"]}},{\"id\":2,\"card\":{}}]",
                    fetched("m::Person", "id, card{names}", config, "m::OfRelational"));
        }
    }

    @Test
    void aTableHoldsTheValue() {
        for (String runtime : RUNTIMES) {
            assertEquals(List.of(List.of(1L, "Ann"), java.util.Arrays.asList(2L, null)), Lean.run(MODEL,
                    "m::Person.all()->project(~[id: p|$p.id, name: p|$p.names])->sort(~id->ascending())", runtime,
                    session).rows(), runtime);
        }
    }

    private String fetched(String type, String tree, String runtime) {
        return fetched(type, tree, "", runtime);
    }

    private String fetched(String type, String tree, String config, String runtime) {
        String of = "(#{" + type + "{" + tree + "}}#";
        return Lean.run(MODEL, type + ".all()->graphFetch" + of + ")->serialize" + of + config + ")", runtime, session).jsonInAnyOrder();
    }
}
