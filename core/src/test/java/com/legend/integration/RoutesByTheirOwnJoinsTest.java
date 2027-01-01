// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A property routed to one set or several: each route is read by its own join, whatever the other lines of the property
 *  read. The answers are legend-engine 4.145.0's. */
class RoutesByTheirOwnJoinsTest extends AbstractDatabaseTest {

    private static final String MODEL = """
            ###Pure
            Class t::P { k: Integer[0..1]; r: t::Q[*]; }
            Class t::Q { s: String[0..1]; }
            Class t::Q1 extends t::Q { }
            Class t::Q2 extends t::Q { }
            Class t::C { e: Integer[0..1]; }
            Association t::A { a: t::C[*]; b: t::C[*]; }
            ###Relational
            Database t::DB
            (
              Table T (ID INTEGER PRIMARY KEY, N VARCHAR(20), K INTEGER, FK INTEGER)
              Table F (ID INTEGER PRIMARY KEY, K INTEGER)
              View V (I: T.ID, N: T.N, K: T.K)
              Join TV(T.FK = V.I)
              Join TVK(T.K = V.K)
              Join TT(T.FK = {target}.ID)
              Join TF(T.FK = F.ID)
              Join FV(F.ID = V.I)
              Join FF(F.K = {target}.ID)
            )
            ###Mapping
            Mapping t::M
            (
              *t::P: Relational { ~mainTable [t::DB]T  k: [t::DB]T.ID, r[q1]: [t::DB]@TV, r[q2]: [t::DB]@TT }
              *t::Q[q]: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }
              t::Q[q0]: Relational { ~mainTable [t::DB]T  s: [t::DB]T.N }
              *t::Q1[q1]: Relational { ~mainTable [t::DB]V  s: [t::DB]V.N }
              *t::Q2[q2]: Relational { ~mainTable [t::DB]T  s: [t::DB]T.N }
            )
            Mapping t::Routed
            (
              t::C[c0]: Relational { ~mainTable [t::DB]F  e: [t::DB]F.K }
              *t::C[c1]: Relational { ~mainTable [t::DB]T  e: [t::DB]T.ID }
              t::A: Relational { AssociationMapping ( b[c1, c0]: [t::DB]@TF, a[c0, c1]: [t::DB]@TF ) }
            )
            Mapping t::Unrouted
            (
              include mapping t::Routed
              t::A: Relational { AssociationMapping ( b: [t::DB]@FF, a: [t::DB]@FF ) }
            )
            ###Connection
            RelationalDatabaseConnection t::X { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M, t::Unrouted ]; connections: [ t::DB: [ c: t::X ] ]; }
            """;

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        try (Fixture f = Fixture.on(connection)) {
            f.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of(
                    "T", List.of(
                            List.of("1", "a", "1", "1"),
                            List.of("2", "b", "1", "2"),
                            List.of("3", "c", "2", "1"),
                            List.of("4", "d", "2", "2"),
                            List.of("5", "a", "3", "2")),
                    "F", List.of(List.of("1", "100"), List.of("2", "200"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "r[q1]: [t::DB]@TV, r[q2]: [t::DB]@TT          ; [[1, a], [1, a], [2, b], [2, b], [3, a], [3, a], [4, b], [4, b], [5, b], [5, b]]",
        "r[q2]: [t::DB]@TT, r[q1]: [t::DB]@TV          ; [[1, a], [1, a], [2, b], [2, b], [3, a], [3, a], [4, b], [4, b], [5, b], [5, b]]",
        "r[q1]: [t::DB]@TVK, r[q2]: [t::DB]@TT         ; [[1, a], [1, a], [1, b], [2, a], [2, b], [2, b], [3, a], [3, c], [3, d], [4, b], [4, c], [4, d], [5, a], [5, b]]",
        "r[q1]: [t::DB]@TF > @FV, r[q2]: [t::DB]@TT    ; [[1, a], [1, a], [2, b], [2, b], [3, a], [3, a], [4, b], [4, b], [5, b], [5, b]]"})
    void joinsToAViewOfTheClassesOwnTable(String lines, String rows) {
        assertEquals(rows, rows(MODEL.replace("r[q1]: [t::DB]@TV, r[q2]: [t::DB]@TT", lines),
                "|t::P.all()->project([x|$x.k, x|$x.r.s], ['k', 's'])->from(t::M, t::RT)"));
    }

    /** The mapping's own lines name no set and join another table's rows: none of the set's. */
    @Test
    void besideAnAssociationsLinesFromAnotherTable() {
        assertEquals("[[1, 100], [2, 200], [3, 100], [4, 200], [5, 200]]", rows(MODEL,
                "|t::C.all()->project([x|$x.e, x|$x.b.e], ['k', 's'])->from(t::Unrouted, t::RT)"));
    }

    private String rows(String model, String query) {
        return Lean.run(model, query, "t::RT", connection).rows().stream().map(String::valueOf).sorted().toList()
                .toString();
    }
}
