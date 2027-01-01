// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.executionplan.ExecutionPlan;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A set whose main table is a view: the view is found where the set is resolved, and its lines are read through it
 * once. A column has the kind the view's own table gives it, by whatever database a line names it.
 */
class SetOverViewTest {

    /** A table and a view of it, and a database that includes them and has a table of the same name, its column a
     *  text where the first's is a number. */
    private static final String MODEL = """
            Class m::P { s: String[0..1]; }
            ###Relational
            Database m::D
            (
              Table T (ID INTEGER PRIMARY KEY, K INTEGER)
              View V (ID: T.ID PRIMARY KEY, K: T.K)
            )
            ###Relational
            Database m::Over
            (
              include m::D
              Table T (ID INTEGER PRIMARY KEY, K VARCHAR(9))
            )
            ###Mapping
            Mapping m::M ( *m::P: Relational { ~mainTable [m::D] V  s: [m::D] V.K } )
            ###Connection
            RelationalDatabaseConnection m::C { store: m::D; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ m::D: [ c: m::C ], m::Over: [ o: m::C ] ]; }
            """;

    private static String sql(String main, String line) {
        String model = MODEL.replace("[m::D] V  s: [m::D] V.K", main + "  s: " + line);
        assertEquals(List.of(), Compiler.compileFailures(model, Edition.LITE), main + " " + line);
        ExecutionPlan plan = Compiler.query(Compiler.compileModel(model),
                "|m::P.all()->project(~[s: x|$x.s])->from(m::M, m::RT)").executionPlan("m::RT");
        return ((ExecutionPlan.TdsResult) plan.root()).sql().statement().replaceAll("\\s+", " ");
    }

    @Test
    void aColumnHasTheKindOfTheViewsOwnTableByWhateverDatabaseItIsNamed() {
        for (String main : List.of("[m::D] V", "[m::Over] V")) {
            for (String line : List.of("[m::D] V.K", "[m::Over] V.K", "[m::D] T.K", "[m::Over] T.K")) {
                assertEquals("SELECT CAST(t0.K AS VARCHAR) AS s FROM T AS t0", sql(main, line), main + " " + line);
            }
        }
    }
}
