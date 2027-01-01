// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testcases.PlanCases;
import com.legend.testing.LaneFloor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A pivot straight over a stored table groups by the columns that the model says and by no other, by the table's own names. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class PivotOfATableTest {

    private static final String MODEL = """
            ###Relational
            Database store::DB
            (
                Table WIDE (N BIGINT, M BIGINT, K VARCHAR(4), V BIGINT)
                Table PAIRED (K OTHER, V BIGINT)
            )

            ###Connection
            RelationalDatabaseConnection store::Conn { store: store::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }

            ###Runtime
            Runtime store::RT { mappings: []; connections: [ store::DB: [ environment: store::Conn ] ]; }
            """;

    /** The tables as their database keeps them. */
    private static final String KEPT = """
            ###Relational
            Database store::Kept
            (
                Table WIDE (M BIGINT, V BIGINT, K VARCHAR(4), N BIGINT, MORE VARCHAR(4))
                Table PAIRED (V BIGINT, K VARCHAR(4), MORE VARCHAR(4))
            )
            """;

    private static final String WRITTEN = "->pivot(~K, ['x', 'y'], ~s: r|$r.V : v|$v->sum())";
    private static final String FOUND = "->pivot(~[K], ~[s: r|$r.V : v|$v->sum()])";
    private static final String NAMED = FOUND + "->cast(@meta::pure::metamodel::relation::Relation<(N:Integer, M:Integer,"
            + " 'x__|__s':Integer, 'y__|__s':Integer)>)";
    private static final String BY_N = "->sort(~N->ascending())";
    private static final String BY_M = "->sort(~M->ascending())";

    private static final String ALL = "[{N:1,M:100,x__|__s:10,y__|__s:20},{N:2,M:200,x__|__s:30,y__|__s:null}]";
    private static final String FIRST = "[{N:1,M:100,x__|__s:10,y__|__s:20}]";
    private static final String TWICE = "[{M:100,y__|__s:20,1__|__t:10,2__|__t:null},{M:200,y__|__s:null,1__|__t:null,2__|__t:30}]";

    static final Map<String, String> ASKED = Map.of(
            "|#>{store::DB.WIDE}#" + WRITTEN + BY_N, ALL,
            "|#>{store::DB.WIDE}#" + NAMED + BY_N, ALL,
            "|#>{store::DB.WIDE}#" + FOUND + BY_N, ALL,
            "|#>{store::DB.WIDE}#->pivot(~[K, M], ~[s: r|$r.V : v|$v->sum()])->cast(@meta::pure::metamodel::relation::Relation<("
                    + "N:Integer, 'x__|__100__|__s':Integer, 'y__|__100__|__s':Integer)>)" + BY_N,
            "[{N:1,x__|__100__|__s:10,y__|__100__|__s:20},{N:2,x__|__100__|__s:null,y__|__100__|__s:null}]",
            "|#>{store::DB.WIDE}#->filter(r|$r.N == 1)" + NAMED, FIRST,
            // no row has the key zz
            "|#>{store::DB.WIDE}#" + NAMED.replace("'y__|__s':", "'y__|__s':Integer, 'zz__|__s':") + "->filter(r|$r.N == 1)",
            "[{N:1,M:100,x__|__s:10,y__|__s:20,zz__|__s:null}]",
            // nothing is left to group by, and the key's stored type is none that Pure can name
            "|#>{store::DB.PAIRED}#" + WRITTEN, "[{x__|__s:40,y__|__s:20}]",
            // a pivot over it groups by what it made, too
            "|#>{store::DB.WIDE}#" + WRITTEN + "->pivot(~N, [1, 2], ~t: r|$r.'x__|__s' : v|$v->sum())" + BY_M, TWICE,
            "|#>{store::DB.WIDE}#" + NAMED + "->pivot(~N, ~t: r|$r.'x__|__s' : v|$v->sum())" + BY_M, TWICE,
            // of what is computed with a value that is handed over
            "{x: Integer[1]|#>{store::DB.WIDE}#->extend(~W: r|$r.V->toOne() * $x)->select(~[N, M, K, W])->rename(~W, ~V)" + NAMED
                    + "->filter(r|$r.N == $x)}", "[{N:2,M:200,x__|__s:60,y__|__s:null}]");

    @Test
    void itGroupsByWhatTheModelSays() throws Exception {
        assertAnswers(LaneFloor.backend());
    }

    static void assertAnswers(TestBackend backend) throws Exception {
        var model = Compiler.compileModel(MODEL.replace("type: DuckDB; specification: DuckDB { path: ''; }; auth: Test;",
                backend.connectionBody()));
        try (Sessions.Session session = backend.openSession(); Fixture tables = Fixture.on(session)) {
            tables.seed(Compiler.parseModel(KEPT).elements(), Map.of("WIDE", List.of(Fixture.cells(100, 10, "x", 1, "p"), Fixture
                    .cells(100, 20, "y", 1, "q"), Fixture.cells(200, 30, "x", 2, "r")), "PAIRED", List.of(Fixture.cells(10, "x",
                            "p"), Fixture.cells(20, "y", "q"), Fixture.cells(30, "x", "r"))));
            for (Map.Entry<String, String> asked : ASKED.entrySet()) {
                ExecutionPlan plan = Compiler.query(model, asked.getKey()).executionPlan("store::RT");
                String answered = PlanCases.write(plan, session, asked.getKey().startsWith("{x") ? Map.of("x", 2L) : Map.of(),
                        PlanCases.Written.JSON::writer);
                assertEquals(asked.getValue(), answered.replaceAll("[\"']", ""), asked.getKey());
            }
        }
    }
}
