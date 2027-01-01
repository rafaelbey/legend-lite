// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A property whose lines go to the member sets of an inheritance set reads each member's rows where the
 *  inheritance set and its members are an included mapping's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class IncludedInheritanceRouteTest {

    private static final String MODEL = """
            ###Pure
            Class g::R { k: String[1]; }
            Class g::X extends g::R { v: String[0..1]; }
            Class g::Y extends g::R { z: String[0..1]; }
            Class g::T { tid: String[1]; rs: g::R[*]; }

            ###Relational
            Database g::DB
            (
              Table A (K VARCHAR(9) PRIMARY KEY, A VARCHAR(9))
              Table B (K VARCHAR(9) PRIMARY KEY, B VARCHAR(9))
              Table T (K VARCHAR(9) PRIMARY KEY)
              Join TA(T.K = A.K)
              Join TB(T.K = B.K)
            )

            ###Mapping
            Mapping g::Base
            (
              *g::R: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }
              *g::X[x]: Relational { ~mainTable [g::DB] A k: [g::DB] A.K, v: [g::DB] A.A }
              *g::Y[y]: Relational { ~mainTable [g::DB] B k: [g::DB] B.K, z: [g::DB] B.B }
            )
            Mapping g::M
            (
              include g::Base
              *g::T: Relational { ~mainTable [g::DB] T tid: [g::DB] T.K, rs[x]: [g::DB] @TA, rs[y]: [g::DB] @TB }
            )

            ###Connection
            RelationalDatabaseConnection g::Conn { store: g::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime g::RT { mappings: [ g::M ]; connections: [ g::DB: [ c: g::Conn ] ]; }
            """;

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "A", List.of(List.of("k1", "a1"), List.of("k2", "a2")),
            "B", List.of(List.of("k1", "b1"), List.of("k3", "b3")),
            "T", List.of(List.of("k1"), List.of("k2"), List.of("k3"), List.of("k4")));

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture s = Fixture.on(connection)) {
            s.seed(com.legend.Compiler.parseModel(MODEL).elements(), ROWS);
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    @Test
    @DisplayName("a route to an included mapping's inheritance set reads every member's rows")
    void aRouteToAnIncludedInheritanceSet() {
        String tree = "g::T{tid,rs{k}}";
        String json = Lean.run(MODEL, "g::T.all()->graphFetch(#{" + tree + "}#)->serialize(#{" + tree + "}#)",
                "g::RT", connection).json();
        List<String> out = new ArrayList<>();
        for (Object o : (List<?>) com.legend.sql.Json.parse(json)) {
            Map<?, ?> object = (Map<?, ?>) o;
            List<String> keys = new ArrayList<>();
            for (Object r : (List<?>) object.get("rs")) {
                keys.add(String.valueOf(((Map<?, ?>) r).get("k")));
            }
            Collections.sort(keys);
            out.add(object.get("tid") + "=" + keys);
        }
        Collections.sort(out);
        // k1 is a row of both members' tables, k2 of the first's alone, k3 of the second's, k4 of neither
        assertEquals("k1=[k1, k1] k2=[k2] k3=[k3] k4=[]", String.join(" ", out));
    }
}
