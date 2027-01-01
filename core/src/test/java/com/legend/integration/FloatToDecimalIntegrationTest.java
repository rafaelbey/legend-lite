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

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A Float as a Decimal has the digits the Float is written with, and no more. */
@ExtendWith(LaneFloor.class)
class FloatToDecimalIntegrationTest {

    private static final String MODEL = """
            ###Relational
            Database f::DB ( Table T ( ID INTEGER PRIMARY KEY, X DOUBLE ) )
            ###Connection
            RelationalDatabaseConnection f::C { store: f::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime f::R { mappings: []; connections: [ f::DB: [ c: f::C ] ]; }
            """;

    @Test
    @DisplayName("toDecimal keeps the Float's own digits")
    void keepsTheDigits() {
        List<String> values = List.of("0.07", "0.14", "-0.29", "1234.56", "10000000000.0", "0.30000000000000004",
                "1.0E-7", "0.0", "1.2345678901234568E18");
        List<List<String>> rows = new java.util.ArrayList<>();
        for (String value : values) {
            rows.add(List.of(Integer.toString(rows.size()), value));
        }
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of("T", rows));
            List<String> expected = new java.util.ArrayList<>(values.stream()
                    .map(v -> new BigDecimal(v).stripTrailingZeros().toPlainString()).toList());
            assertEquals(expected, Lean.run(MODEL, "|#>{f::DB.T}#->sort(ascending(~ID))->project(~[d: r|$r.X->toOne()->toDecimal()])",
                    "f::R", connection).rows().stream().map(r -> new BigDecimal(r.get(0).toString()).stripTrailingZeros().toPlainString()).toList());
        }
    }

    @Test
    @DisplayName("a Float as a Decimal equals the Decimal written with its digits")
    void equalsTheDecimalOfItsDigits() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of("T", List.of(
                    List.of("1", "0.07"), List.of("2", "0.14"), List.of("3", "0.15"))));
            assertEquals("[[1, true], [2, false], [3, false]]", Lean.run(MODEL, "|#>{f::DB.T}#->sort(ascending(~ID))"
                    + "->project(~[i: r|$r.ID, e: r|$r.X->toOne()->toDecimal() == 0.07D])", "f::R", connection)
                    .rows().toString());
        }
    }
}
