// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

/** An {@code EnumerationMapping} on a model-to-model property: each value the source gives is the enumeration's value
 *  that lists it, none stays none, and one no value lists raises, as Pure's own transform does. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ModelToModelEnumerationTest {

    private static final String MODEL = """
            ###Pure
            Enum model::Size { SMALL, LARGE }
            Enum model::Level { LOW, HIGH }
            Class model::Raw { name: String[1]; code: String[0..1]; grade: Integer[1]; level: model::Level[0..1]; }
            Class model::Item
            {
                name: String[1];
                size: model::Size[0..1];
                sizeOfGrade: model::Size[1];
                sizeOfLevel: model::Size[0..1];
                sizeOfTen: model::Size[1];
            }
            Class model::Named { name: String[1]; size: model::Size[1]; }

            ###Relational
            Database store::DB
            (
                Table ITEM (NAME VARCHAR(100) PRIMARY KEY, CODE VARCHAR(10), GRADE INTEGER, LEVEL VARCHAR(10))
            )

            ###Mapping
            Mapping model::Items
            (
                *model::Raw: Relational
                {
                    name: [store::DB] ITEM.NAME,
                    code: [store::DB] ITEM.CODE,
                    grade: [store::DB] ITEM.GRADE,
                    level: EnumerationMapping Levels: [store::DB] ITEM.LEVEL
                }
                *model::Item: Pure
                {
                    ~src model::Raw
                    name: $src.name,
                    size: EnumerationMapping Codes: $src.code,
                    sizeOfGrade: EnumerationMapping Grades: $src.grade,
                    sizeOfLevel: EnumerationMapping OfLevels: $src.level,
                    sizeOfTen: EnumerationMapping Tens: $src.grade * 10
                }
                *model::Named: Pure { ~src model::Raw name: $src.name, size: EnumerationMapping Names: $src.name }
                model::Level: EnumerationMapping Levels { LOW: ['L'], HIGH: ['H'] }
                model::Size: EnumerationMapping Codes { SMALL: ['S', 'XS'], LARGE: 'L' }
                model::Size: EnumerationMapping Grades { SMALL: [1], LARGE: [2, 3] }
                model::Size: EnumerationMapping Tens { SMALL: [10], LARGE: [20, 30] }
                model::Size: EnumerationMapping OfLevels { SMALL: [model::Level.LOW], LARGE: [model::Level.HIGH] }
                model::Size: EnumerationMapping Names { SMALL: ['ant', 'bee'], LARGE: ['cow'] }
            )

            ###Connection
            RelationalDatabaseConnection store::Connection
            {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }

            ###Runtime
            Runtime test::RT { mappings: [ model::Items ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            """;

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture stmt = Fixture.on(connection)) {
            stmt.seed(Compiler.parseModel(MODEL).elements(), Map.of("ITEM", List.of(
                    Fixture.cells("ant", "XS", 1, "L"),
                    Fixture.cells("bee", null, 2, null),
                    Fixture.cells("cow", "L", 3, "H"),
                    Fixture.cells("dog", "S", 3, "H"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    private Lean.Result run(String query) {
        return Lean.run(MODEL, query, "test::RT", connection);
    }

    private String rows(String query) {
        return run(query).rows().stream().map(String::valueOf).sorted().toList().toString();
    }

    @Test
    void eachValueIsTheOneThatListsIt() {
        assertEquals("[[ant, SMALL, SMALL], [bee, null, LARGE], [cow, LARGE, LARGE], [dog, SMALL, LARGE]]",
                rows("model::Item.all()->project(~[n: x | $x.name, s: x | $x.size, g: x | $x.sizeOfGrade])"));
    }

    /** One the transform computes, or reads through the source's own enumeration mapping. */
    @Test
    void aComputedValueIsReadLikeAColumns() {
        assertEquals("[[ant, SMALL, SMALL], [bee, LARGE, null], [cow, LARGE, LARGE], [dog, LARGE, LARGE]]",
                rows("model::Item.all()->project(~[n: x | $x.name, t: x | $x.sizeOfTen, l: x | $x.sizeOfLevel])"));
        String tree = "#{ model::Item { name, sizeOfTen, sizeOfLevel } }#";
        assertEquals("[{\"name\":\"bee\",\"sizeOfTen\":\"LARGE\",\"sizeOfLevel\":null}]",
                run("model::Item.all()->filter(x | $x.name == 'bee')->graphFetch(" + tree + ")->serialize(" + tree
                        + ")").json());
    }

    @Test
    void aQueryComparesIt() {
        assertEquals("[[ant], [dog]]", rows("model::Item.all()->filter(x | $x.size == model::Size.SMALL)"
                + "->project(~[n: x | $x.name])"));
        assertEquals("[[bee]]", rows("model::Item.all()->filter(x | $x.size->isEmpty())->project(~[n: x | $x.name])"));
    }

    @Test
    void aGraphFetchAnswersIt() {
        String tree = "#{ model::Item { name, size, sizeOfGrade } }#";
        assertEquals("[{\"name\":\"bee\",\"size\":null,\"sizeOfGrade\":\"LARGE\"}]",
                run("model::Item.all()->filter(x | $x.name == 'bee')->graphFetch(" + tree + ")->serialize(" + tree
                        + ")").json());
    }

    @Test
    void aValueNoneListsRaises() {
        String named = "model::Named.all()->filter(x | $x.name %s 'dog')";
        assertEquals("[[ant, SMALL], [bee, SMALL], [cow, LARGE]]", rows(named.formatted("!=")
                + "->project(~[n: x | $x.name, s: x | $x.size])"));
        for (String read : List.of("->project(~[s: x | $x.size])",
                "->graphFetch(#{ model::Named { size } }#)->serialize(#{ model::Named { size } }#)")) {
            RuntimeException raised = assertThrows(RuntimeException.class, () -> run(named.formatted("==") + read), read);
            assertTrue(String.valueOf(raised.getMessage()).contains("Unmapped value: enumeration mapping 'Names' does"
                    + " not list a value that property 'size' is given"), read + ": " + raised);
        }
    }

    /** What is given is of the kind the enumeration mapping lists, as a transform's value is of its property's type. */
    @Test
    void aValueOfAnotherKindIsRefusedWhereTheModelIsCompiled() {
        String wrong = MODEL.replace("EnumerationMapping Codes: $src.code", "EnumerationMapping Codes: $src.grade");
        assertTrue(!Compiler.compileErrors(wrong).isEmpty(), "an Integer read by a list of Strings");
        String many = MODEL.replace("EnumerationMapping Codes: $src.code", "EnumerationMapping Codes: ['S', 'L']");
        assertTrue(!Compiler.compileErrors(many).isEmpty(), "two values for a property of one");
    }
}
