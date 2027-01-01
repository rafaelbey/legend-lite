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

/** A mapping's date parts, which are SQL's: {@code month} and {@code quarter} are numbers. */
@ExtendWith(LaneFloor.class)
class DatePartMappingIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class p::R
            {
               id: Integer[1];
               month: Integer[0..1];
               monthName: String[0..1];
               quarter: Integer[0..1];
               dayOfWeek: String[0..1];
            }
            ###Relational
            Database p::DB ( Table T ( ID INTEGER PRIMARY KEY, D DATE ) )
            ###Mapping
            Mapping p::M
            (
               *p::R: Relational
               {
                  ~mainTable [p::DB]T
                  id: [p::DB]T.ID,
                  month: month([p::DB]T.D),
                  monthName: monthName([p::DB]T.D),
                  quarter: quarter([p::DB]T.D),
                  dayOfWeek: dayOfWeek([p::DB]T.D)
               }
            )
            ###Connection
            RelationalDatabaseConnection p::C { store: p::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime p::RT { mappings: [ p::M ]; connections: [ p::DB: [ c: p::C ] ]; }
            """;

    @Test
    @DisplayName("month and quarter are numbers, monthName and dayOfWeek names, and nothing of nothing")
    void parts() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of("T", List.of(
                    List.of("1", "2024-08-15"), Arrays.asList("2", null), List.of("3", "2023-01-01"))));
            assertEquals("[[8, August, 3, Thursday], [null, null, null, null], [1, January, 1, Sunday]]",
                    Lean.run(MODEL, "|p::R.all()->sortBy(r|$r.id)->project(~[m: r|$r.month, n: r|$r.monthName,"
                            + " q: r|$r.quarter, w: r|$r.dayOfWeek])", "p::RT", connection).rows().toString());
            assertEquals("[[1]]", Lean.run(MODEL, "|p::R.all()->filter(r|$r.month > 1)->project(~[i: r|$r.id])", "p::RT",
                    connection).rows().toString());
        }
    }
}
