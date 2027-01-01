// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.MappingResolutionException;
import com.legend.executionplan.ExecutionPlan;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A view whose columns read each other, through other views or through a join, is that view's error wherever it is met
 * first: a compile reports it, and a build that keeps going refuses what reads the view with it and nothing else.
 */
class ViewsThatReadEachOtherTest {

    private static final String RING = "view 'A' of 'm::D' reads its own columns (cyclic view-on-view chain)";

    private static final String VIEWS = "View A (I: B.I)  View B (I: A.I)  Join J(A.I = U.ID)";

    private static final String SET = "~mainTable [m::D]A  k: [m::D]A.I, q: [m::D]@J";

    private static final String MODEL = """
            ###Pure
            Class m::P { k: Integer[0..1]; q: m::Q[*]; }
            Class m::Q { s: Integer[0..1]; }
            ###Relational
            Database m::D
            (
              Table T (ID INTEGER PRIMARY KEY, K INTEGER)
              Table U (ID INTEGER PRIMARY KEY, X INTEGER)
              View A (I: B.I)  View B (I: A.I)  Join J(A.I = U.ID)
            )
            ###Mapping
            Mapping m::M
            (
              *m::P: Relational { ~mainTable [m::D]A  k: [m::D]A.I, q: [m::D]@J }
              *m::Q: Relational { ~mainTable [m::D]U  s: [m::D]U.X }
            )
            ###Connection
            RelationalDatabaseConnection m::C { store: m::D; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ m::D: [ c: m::C ] ]; }
            """;

    private static Compiler.BuiltModule built(String name, String model) {
        List<RuntimeException> errors = Compiler.compileFailures(model, Edition.LITE);
        assertEquals(1, errors.size(), name + ": " + errors);
        assertTrue(String.valueOf(errors.get(0).getMessage()).endsWith(RING), name + ": " + errors);
        Compiler.BuiltModule built = Compiler.buildModule(Compiler.parseModel(model));
        assertEquals(RING, built.walls().get("m::D$view$A"), name);
        return built;
    }

    private static String sql(Compiler.BuiltModule built, String query) {
        ExecutionPlan plan = Compiler.query(built.context(), "|" + query + "->from(m::M, m::RT)").executionPlan("m::RT");
        return ((ExecutionPlan.TdsResult) plan.root()).sql().statement().replaceAll("\\s+", " ");
    }

    private static String refusal(Compiler.BuiltModule built, String query) {
        return assertThrows(MappingResolutionException.class, () -> sql(built, query)).getMessage();
    }

    @Test
    void aSetThatReadsOneIsRefusedWithTheViewsError() {
        Map<String, String> models = new LinkedHashMap<>();
        models.put("two views", MODEL);
        models.put("a view of itself", MODEL.replace(VIEWS, "View A (I: A.I)  Join J(A.I = U.ID)"));
        models.put("three views", MODEL.replace(VIEWS,
                "View A (I: B.I)  View B (I: C.I)  View C (I: A.I)  Join J(A.I = U.ID)"));
        models.put("through a join to its own view", MODEL.replace(VIEWS,
                "View A (I: T.ID, K: @S | A.K)  Join S(T.ID = A.I)  Join J(A.K = U.ID)")
                .replace(SET, "~mainTable [m::D]T  k: [m::D]T.K, q: [m::D]@J"));
        models.put("a filter that reads one", MODEL.replace(VIEWS, VIEWS + "  Filter F(A.I = 1)")
                .replace(SET, "~filter [m::D]F  ~mainTable [m::D]T  k: [m::D]T.K"));
        models.forEach((name, model) -> {
            Compiler.BuiltModule built = built(name, model);
            assertEquals("class 'm::P' is not mapped in mapping 'm::M' (" + RING + ")",
                    refusal(built, "m::P.all()->project(~[k: x|$x.k])"), name);
            assertEquals("SELECT t0.X AS s FROM U AS t0", sql(built, "m::Q.all()->project(~[s: x|$x.s])"), name);
        });
    }

    @Test
    void anAssociationThatReadsOneIsRefusedWithTheViewsErrorAndTheClassesAreNot() {
        Compiler.BuiltModule built = built("an association", MODEL
                .replace(" q: m::Q[*]; }", " }")
                .replace("###Relational", "Association m::PQ { q: m::Q[*]; p: m::P[*]; }\n###Relational")
                .replace(SET, "~mainTable [m::D]T  k: [m::D]T.K")
                .replace("s: [m::D]U.X }",
                        "s: [m::D]U.X }\n  m::PQ: Relational { AssociationMapping ( q: [m::D]@J, p: [m::D]@J ) }"));
        assertEquals("association 'm::PQ' is not mapped in mapping 'm::M' (" + RING + ")",
                refusal(built, "m::P.all()->project(~[s: x|$x.q.s])"));
        assertEquals("SELECT t0.K AS k FROM T AS t0", sql(built, "m::P.all()->project(~[k: x|$x.k])"));
    }
}
