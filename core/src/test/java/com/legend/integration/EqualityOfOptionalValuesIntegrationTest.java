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

/** Two values that may each be empty are equal where both are, a computed value as a column's. */
@ExtendWith(LaneFloor.class)
class EqualityOfOptionalValuesIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Enum e::K { P, Q }
            Class e::X
            {
               id: Integer[1]; a: String[0..1]; b: String[0..1]; e: e::K[0..1]; f: e::K[0..1]; n: Integer[0..1]; n2: Integer[0..1]; j: String[0..1];
            }
            ###Relational
            Database e::DB
            (
               Table T (ID INTEGER PRIMARY KEY, A VARCHAR(8), B VARCHAR(8), E VARCHAR(8), F VARCHAR(8), N INTEGER, M INTEGER)
               Table U (ID INTEGER PRIMARY KEY, NAME VARCHAR(8) NOT NULL)
               Join J (T.N = U.ID)
            )
            ###Mapping
            Mapping e::M (
             e::K: EnumerationMapping KM { P: ['p'], Q: ['q'] }
             *e::X: Relational
             {
               ~mainTable [e::DB]T
               id: [e::DB]T.ID, a: toLower([e::DB]T.A), b: [e::DB]T.B, e: EnumerationMapping KM: [e::DB]T.E,
               f: EnumerationMapping KM: [e::DB]T.F, n: abs([e::DB]T.N), n2: [e::DB]T.M,
               j: [e::DB]@J | [e::DB]U.NAME }
            )
            ###Connection
            RelationalDatabaseConnection e::C { store: e::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime e::R { mappings: [ e::M ]; connections: [ e::DB: [ c: e::C ] ]; }
            """;

    @Test
    @DisplayName("an empty side equals an empty side and no other; the negation answers the other rows")
    void emptyEqualsEmpty() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of("T", List.of(
                    Arrays.asList("1", null, null, null, null, null, null),
                    List.of("2", "x", "x", "p", "p", "1", "1"),
                    Arrays.asList("3", "x", null, "p", null, "1", null),
                    Arrays.asList("4", null, "x", null, "p", null, "1"),
                    List.of("5", "x", "y", "p", "q", "1", "2")), "U", List.of(List.of("1", "x"))));
            for (String equal : List.of("$x.a == $x.b", "$x.b == $x.a", "$x.e == $x.f", "$x.n == $x.n2",
                    "$x.j == $x.b")) {
                assertEquals("[[1], [2]]", ids(equal, connection), equal);
                assertEquals("[[3], [4], [5]]", ids("!(" + equal + ")", connection), equal);
                assertEquals("[[1, true], [2, true], [3, false], [4, false], [5, false]]", Lean.run(MODEL,
                        "|e::X.all()->sortBy(x|$x.id)->project(~[i: x|$x.id, q: x|" + equal + "])", "e::R", connection)
                        .rows().toString(), equal);
            }
            assertEquals("[[2], [3], [5]]", ids("$x.a == 'x'", connection));
            for (String held : List.of("$x.a == 'x'", "$x.a->startsWith('x')", "$x.n > 0", "$x.j->startsWith('x')")) {
                assertEquals("[[1], [4]]", ids("!(" + held + ")", connection), held);
            }
            // kept as a value, a comparison with a written value answers false for the empty side too
            for (String held : List.of("$x.a == 'x'", "$x.a->startsWith('x')", "$x.j == 'x'")) {
                assertEquals("[[1, false], [2, true], [3, true], [4, false], [5, true]]", Lean.run(MODEL,
                        "|e::X.all()->sortBy(x|$x.id)->project(~[i: x|$x.id, q: x|" + held + "])", "e::R", connection)
                        .rows().toString(), held);
            }
        }
    }

    private static String ids(String condition, Sessions.Session connection) {
        return Lean.run(MODEL, "|e::X.all()->filter(x|" + condition + ")->sortBy(x|$x.id)->project(~[i: x|$x.id])",
                "e::R", connection).rows().toString();
    }
}
