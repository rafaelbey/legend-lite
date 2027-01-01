// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.StorelessRuntime;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** RelationToOneGuardTest's queries at the edge's door, run as a test body (step 9, 2026-11-30: out of the core's
 *  tests, which run no test body): the size, a row count only the database knows, prints {@code <computed>} in the
 *  edge's words, its formatter's after the run (stage B's B1, 2026-11-20; D1, register S389). */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class RelationToOneGuardEdgeTest {

    private static final String ROWS = "#TDS\na\n1\n2\n#";

    @Test
    @DisplayName("D2 at the edge: the toOne() of a table's rows at the root raises Pure's size error for 0 and 2 rows")
    void onTheLane() throws Exception {
        TestBackend backend = LaneFloor.backend();
        String model = backend.withStorelessRuntime("");
        for (String query : new String[] {"{|" + ROWS + ".rows->toOne()}", "{|" + ROWS + "->filter(r|$r.a > 5).rows->toOne()}"}) {
            Exception edge;
            try (Sessions.Session edgeSession = backend.openSession(com.legend.edge.PureText.ENGINE_CONNECTION_DATA)) {   // the edge's database (the audit's J22)
                edge = assertThrows(Exception.class, () -> com.legend.testing.EdgeProgram.last(model, query,
                        StorelessRuntime.RUNTIME, edgeSession, com.legend.testing.EdgeProgram.upstream()), query);
            }
            String words = com.legend.edge.PureMessages.compile(edge);
            assertTrue(words.contains("Cannot cast a collection of size " + com.legend.result.RaiseWords.COMPUTED + " to"),
                    query + " at the edge: " + words);
        }
    }

    private static final String MODEL = """
            ###Pure
            Class edge::Trade { k: String[1]; }
            ###Relational
            Database edge::DB ( Table T ( K VARCHAR(8) PRIMARY KEY ) )
            ###Mapping
            Mapping edge::M ( edge::Trade: Relational { ~mainTable [edge::DB]T k: [edge::DB]T.K } )
            ###Connection
            RelationalDatabaseConnection edge::Conn { store: edge::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime edge::RT { mappings: [ edge::M ]; connections: [ edge::DB: [ env: edge::Conn ] ]; }
            """;

    /** An upstream's code writes its own {@code toOne()} inside a store query, which is a {@code toOne()} still. */
    @Test
    @DisplayName("D2 at the edge: the toOne() of a stored table is the table, and its rows' in an executed query is one row")
    void aStoredTablesOwnIsTheTable() throws Exception {
        TestBackend backend = LaneFloor.backend();
        try (Sessions.Session session = backend.openSession(com.legend.edge.PureText.ENGINE_CONNECTION_DATA)) {
            try (Fixture seed = Fixture.on(session)) {
                seed.seed(com.legend.Compiler.parseModel(MODEL).elements(),
                        java.util.Map.of("T", List.of(List.of("a"), List.of("b"), List.of("c"))));
            }
            for (String table : List.of("edge::Trade.all()->project([d|$d.k], ['k'])", "edge::Trade.all()->project(~[k: d|$d.k])")) {
                assertEquals("[[a], [b], [c]]", rows(table + "->toOne()", session), table);
                assertEquals("[[a], [b], [c]]", rows(table + "->first()->toOne()", session), table);
            }
            // and in the query a test body executes, which is read once by itself and again in the body
            String executed = "{|let r = execute(|edge::Trade.all()->project([d|$d.k], ['k'])%s, edge::M, edge::RT.runtimeValue, []);"
                    + " assertSize($r.values->at(0).rows, 3);}";
            assertTrue(com.legend.testing.EdgeProgram.run(MODEL, executed.formatted("->toOne()"), "edge::RT", session).passed());
            String words = com.legend.edge.PureMessages.compile(assertThrows(Exception.class, () -> com.legend.testing.EdgeProgram.run(
                    MODEL, "{|let r = execute(|edge::Trade.all()->project([d|$d.k], ['k']).rows->toOne(), edge::M,"
                    + " edge::RT.runtimeValue, []); assertSize($r.values, 1);}", "edge::RT", session)));
            assertTrue(words.contains("Cannot cast a collection of size "), words);
        }
    }

    private static String rows(String query, Sessions.Session session) {
        return com.legend.testing.EdgeProgram.last(MODEL, "{|" + query + "}", "edge::RT", session,
                com.legend.testing.EdgeProgram.upstream()).rows().toString();
    }
}
