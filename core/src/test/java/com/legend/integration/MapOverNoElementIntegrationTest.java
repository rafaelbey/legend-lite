// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Pure's {@code map} over no element is no element, over a navigation to many as over an optional value. */
@ExtendWith(LaneFloor.class)
class MapOverNoElementIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class m::Person { id: Integer[1]; }
            Class m::Task { title: String[0..1]; hours: Integer[0..1]; }
            Association m::Work { person: m::Person[0..1]; tasks: m::Task[*]; }
            ###Relational
            Database m::DB
            (
               Table PERSON ( ID INTEGER PRIMARY KEY )
               Table TASK ( ID INTEGER PRIMARY KEY, PERSON INTEGER, TITLE VARCHAR(20), HOURS INTEGER )
               Join Work(PERSON.ID = TASK.PERSON)
            )
            ###Mapping
            Mapping m::M
            (
               *m::Person: Relational { ~mainTable [m::DB]PERSON id: [m::DB]PERSON.ID }
               *m::Task: Relational { ~mainTable [m::DB]TASK title: [m::DB]TASK.TITLE, hours: [m::DB]TASK.HOURS }
               m::Work: Relational { AssociationMapping ( person: [m::DB]@Work, tasks: [m::DB]@Work ) }
            )
            ###Connection
            RelationalDatabaseConnection m::C { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::RT { mappings: [ m::M ]; connections: [ m::DB: [ c: m::C ] ]; }
            """;

    @Test
    @DisplayName("a function is applied to each value of a navigation, and to none where there is none")
    void appliesToEachValueAlone() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            // 1 has two tasks, 2 has none, and 3 has one that holds nothing
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of(
                    "PERSON", List.of(List.of("1"), List.of("2"), List.of("3")),
                    "TASK", List.of(List.of("1", "1", "x", "2"), Arrays.asList("2", "3", null, null),
                            List.of("3", "1", "y", "5"))));
            assertEquals("[[1, a x z], [1, a y z], [2, null], [3, null]]",
                    mapped("$x.tasks.title->map(n|'a ' + $n + ' z')", connection));
            assertEquals("[[1, is], [1, not], [2, null], [3, null]]",
                    mapped("$x.tasks.title->map(n|if($n == 'x', |'is', |'not'))", connection));
            assertEquals("[[1, 2!], [1, 5!], [2, null], [3, null]]",
                    mapped("$x.tasks.hours->map(h|$h->toString() + '!')", connection));
            assertEquals("[[1, 7], [1, 7], [2, null], [3, null]]", mapped("$x.tasks.title->map(n|7)", connection));
        }
    }

    private static String mapped(String expression, Sessions.Session connection) {
        return Lean.run(MODEL, "|m::Person.all()->project([x|$x.id, x|" + expression + "], ['id', 'v'])"
                + "->sort([asc('id'), asc('v')])", "m::RT", connection).rows().toString();
    }
}
