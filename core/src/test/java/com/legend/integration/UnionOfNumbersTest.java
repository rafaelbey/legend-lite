// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Two columns of numbers united are one of the type a database widens both to: each value is whole, whichever stands first. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class UnionOfNumbersTest {

    private static final String MODEL = """
            ###Relational
            Database store::DB
            (
                Table TWO (ID INTEGER PRIMARY KEY, V DECIMAL(10,2))
                Table FOUR (ID INTEGER PRIMARY KEY, V DECIMAL(10,4))
                Table WHOLE (ID INTEGER PRIMARY KEY, V INTEGER)
                Table REAL (ID INTEGER PRIMARY KEY, V DOUBLE)
            )

            ###Connection
            RelationalDatabaseConnection store::Conn { store: store::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }

            ###Runtime
            Runtime store::RT { mappings: []; connections: [ store::DB: [ environment: store::Conn ] ]; }
            """;

    private static final Map<String, String> VALUES = Map.of("TWO", "1.50", "FOUR", "1.2345", "WHOLE", "7", "REAL", "2.25");

    @Test
    void eachValueIsWholeWhicheverStandsFirst() {
        String model = MODEL.replace("type: DuckDB; specification: DuckDB { path: ''; }; auth: Test;", LaneFloor.backend()
                .connectionBody());
        try (Sessions.Session session = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(session)) {
            tables.seed(Compiler.parseModel(model).elements(), Map.of("TWO", List.of(Fixture.cells(1, "1.50")), "FOUR", List.of(
                    Fixture.cells(1, "1.2345")), "WHOLE", List.of(Fixture.cells(1, 7)), "REAL", List.of(Fixture.cells(1, "2.25"))));
            for (String first : VALUES.keySet()) {
                for (String second : VALUES.keySet()) {
                    Lean.Result both = Lean.run(model, "|#>{store::DB." + first + "}#->select(~[V])->concatenate(#>{store::DB."
                            + second + "}#->select(~[V]))->from(store::RT)", "store::RT", session);
                    String pair = first + " beside " + second;
                    assertEquals(List.of(VALUES.get(first), VALUES.get(second)).stream().map(BigDecimal::new).sorted().map(
                            UnionOfNumbersTest::plain).toList(), both.rows().stream().map(r -> new BigDecimal(String.valueOf(r
                                    .get(0)))).sorted().map(UnionOfNumbersTest::plain).toList(), pair);
                    assertEquals(first.equals("REAL") || second.equals("REAL") ? "Float" : first.equals("WHOLE")
                            && second.equals("WHOLE") ? "Integer" : "Decimal", String.valueOf(both.columns().get(0).type()), pair);
                }
            }
        }
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
