// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A model-to-model transform lite cannot compose refuses its own property alone: a query that does not read the
 *  property answers, and one that does is refused with the transform's reason, never as unmapped and never as null.
 *  {@code loudNick} is such a transform: it computes with a property its source's own mapping leaves out. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class M2MRefusedTransformTest {

    private static final String MODEL = """
            ###Pure
            Class model::RawPerson
            {
                name: String[1];
                nick: String[0..1];
                note: String[0..1];
            }

            Class model::Person
            {
                name: String[1];
                loudNick: String[0..1];
                note: String[0..1];
                shout: String[0..1];
                alias: String[0..1];
                made: String[0..1];
            }

            Class model::Card
            {
                title: String[1];
                loud: String[0..1];
            }

            ###Relational
            Database store::DB
            (
                Table PERSON (NAME VARCHAR(100) PRIMARY KEY, NICK VARCHAR(100))
            )

            ###Mapping
            Mapping model::Raw
            (
                model::RawPerson: Relational { name: [store::DB] PERSON.NAME, nick: [store::DB] PERSON.NICK }
            )

            Mapping model::People
            (
                include model::Raw

                *model::Person[plain]: Pure
                {
                    ~src model::RawPerson
                    name: $src.name,
                    loudNick: $src.note->toOne()->toUpper(),
                    note: $src.note,
                    shout: $src.note->toOne() + '!',
                    made: ^model::RawPerson(name = $src.name, nick = $src.nick).nick
                }
                model::Card: Pure { ~src model::Person title: $src.name, loud: $src.loudNick }
            )

            Mapping model::Both
            (
                include model::Raw

                *model::Person[both]: Operation
                {
                    meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(one, two)
                }
                model::Person[one]: Pure
                {
                    ~src model::RawPerson
                    ~filter $src.name == 'Ann'
                    name: $src.name,
                    loudNick: $src.nick
                }
                model::Person[two]: Pure
                {
                    ~src model::RawPerson
                    ~filter $src.name == 'Bob'
                    name: $src.name,
                    loudNick: $src.note->toOne()->toUpper()
                }
            )

            ###Connection
            RelationalDatabaseConnection store::Connection
            {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }

            ###Runtime
            Runtime test::People { mappings: [ model::People ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            Runtime test::Both { mappings: [ model::Both ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            """;

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture stmt = Fixture.on(connection)) {
            stmt.seed(Compiler.parseModel(MODEL).elements(),
                    Map.of("PERSON", List.of(Fixture.cells("Ann", "ann"), Fixture.cells("Bob", "bob"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    private List<String> read(String query, String runtime) {
        return Lean.run(MODEL, query, runtime, connection).rows().stream()
                .map(r -> String.valueOf(r.get(0))).sorted().toList();
    }

    private static String fetch(String cls, String tree) {
        return cls + ".all()->graphFetch(#{ " + cls + " { " + tree + " } }#)->serialize(#{ " + cls + " { " + tree
                + " } }#)";
    }

    private void refused(String query, String runtime, String reason) {
        NotImplementedException e = assertThrows(NotImplementedException.class,
                () -> Lean.run(MODEL, query, runtime, connection), query);
        assertTrue(e.getMessage().contains(reason), query + ": " + e.getMessage());
    }

    @Test
    void aQueryThatDoesNotReadItAnswers() {
        assertEquals(List.of("Ann", "Bob"), read("model::Person.all()->project(~[n: x | $x.name])", "test::People"));
    }

    /** An object the transform makes of the source's values is read like the values. */
    @Test
    void aTransformThatMakesAnObjectAnswers() {
        assertEquals(List.of("ann", "bob"), read("model::Person.all()->project(~[n: x | $x.made])", "test::People"));
    }

    @Test
    void aQueryThatReadsItIsRefusedByItsReason() {
        for (String query : List.of(
                "model::Person.all()",
                "model::Person.all()->project(~[n: x | $x.loudNick])",
                "model::Person.all()->filter(x | $x.loudNick == 'ANN')->project(~[n: x | $x.name])",
                "model::Person.all()->sortBy(x | $x.loudNick)->project(~[n: x | $x.name])",
                fetch("model::Person", "name, loudNick"))) {
            refused(query, "test::People", "property 'loudNick' of 'model::Person' is not supported");
        }
    }

    /** Read through a second transform, which passes it on, the reason is still the first's. */
    @Test
    void soIsOneThatReadsItThroughAnotherClass() {
        assertEquals(List.of("Ann", "Bob"), read("model::Card.all()->project(~[t: x | $x.title])", "test::People"));
        refused("model::Card.all()->project(~[l: x | $x.loud])", "test::People",
                "property 'loudNick' of 'model::Person' is not supported");
        refused(fetch("model::Card", "title, loud"), "test::People",
                "property 'loudNick' of 'model::Person' is not supported");
    }

    /** A transform that only passes on a property the source's mapping leaves out leaves its own unmapped: a graph
     *  gives null, as for one no transform names. One that computes with such a property is refused. */
    @Test
    void aPropertyPassedOnFromAnUnmappedOneIsUnmapped() {
        String json = Lean.run(MODEL, fetch("model::Person", "name, note, alias"), "test::People", connection).json();
        assertTrue(json.contains("\"note\":null"), json);
        assertTrue(json.contains("\"alias\":null"), json);
        refused(fetch("model::Person", "name, shout"), "test::People",
                "property 'shout' of 'model::Person' is not supported");
    }

    /** So it is where an arm passes on a property its source's own set refuses: the type-checker's refusal, not the
     *  resolver's. */
    @Test
    void aUnionReadsOneItsArmsSourceRefuses_nowhereElse() {
        String model = MODEL.replace("nick: [store::DB] PERSON.NICK", "nick: noSuchFn([store::DB] PERSON.NICK)");
        assertEquals(List.of("Ann", "Bob"), Lean.run(model, "model::Person.all()->project(~[n: x | $x.name])",
                "test::Both", connection).rows().stream().map(r -> String.valueOf(r.get(0))).sorted().toList());
        RuntimeException e = assertThrows(RuntimeException.class, () -> Lean.run(model,
                "model::Person.all()->project(~[n: x | $x.loudNick])", "test::Both", connection));
        assertTrue(e.getMessage().contains("noSuchFn"), e.getMessage());
    }

    /** One arm of a union refuses its transform: a query that does not read the property answers with both arms, and
     *  one that does is refused, though the other arm has it. */
    @Test
    void aUnionReadsIt_onlyWhereEveryArmComposesIt() {
        assertEquals(List.of("Ann", "Bob"), read("model::Person.all()->project(~[n: x | $x.name])", "test::Both"));
        refused("model::Person.all()->project(~[n: x | $x.loudNick])", "test::Both",
                "property 'loudNick' of 'model::Person' is not supported");
        refused(fetch("model::Person", "name, loudNick"), "test::Both",
                "property 'loudNick' of 'model::Person' is not supported");
    }
}
