// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The functions a data quality rule is written with, each asked of five trades: 2's quantity is below zero, 4's is
 *  zero, 6 has none, 3 has no desk and 4's desk is an empty text, which is not a missing one. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class DataQualityFunctionsTest {

    private static final String MODEL = """
            ###Relational
            Database store::DB
            (
                Table TRADE (ID INTEGER PRIMARY KEY, QTY INTEGER, DESK VARCHAR(20))
            )

            ###Connection
            RelationalDatabaseConnection store::Conn { store: store::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }

            ###Runtime
            Runtime store::RT { mappings: []; connections: [ store::DB: [ environment: store::Conn ] ]; }
            """;

    /** The connection written above, where each database's own stands. */
    private static final String CONNECTION = "type: DuckDB; specification: DuckDB { path: ''; }; auth: Test;";

    private static final String TRADES = "#>{store::DB.TRADE}#";

    /** Each question and its answer, on every database alike. */
    static final Map<String, String> ANSWERS = answers();

    private static Map<String, String> answers() {
        Map<String, String> out = new LinkedHashMap<>();
        // legend-engine's own answers, but for the zero of the third, which it takes as negative (register:
        // rows-with-negative-value)
        out.put(TRADES + "->rowsWithEmptyColumn(~DESK)", "[3]");
        out.put(TRADES + "->rowsWithNonEmptyColumn(~DESK)", "[1, 2, 4, 6]");
        out.put(TRADES + "->rowsWithNegativeValue(~QTY)", "[2]");
        out.put(TRADES + "->rowsWithValueOutsideRange(~QTY, 1, 9)", "[1, 2, 4]");
        out.put(TRADES + "->rowsWithColumnLongerThan(~DESK, 2)", "[1]");
        out.put(TRADES + "->rowsWithColumnDiffersFromPattern(~DESK, 'F.*')", "[1, 4]");
        // one over another, and its arguments a value of the query's own
        out.put(TRADES + "->rowsWithNonEmptyColumn(~QTY)->rowsWithEmptyColumn(~DESK)", "[3]");
        out.put(TRADES + "->filter(row|$row.ID < 4)->rowsWithValueOutsideRange(~QTY, 7 + 1, 5 + 5)", "[2, 3]");
        return out;
    }

    static final Map<String, Boolean> TRUTHS = truths();

    private static Map<String, Boolean> truths() {
        Map<String, Boolean> out = new LinkedHashMap<>();
        out.put("relationEmpty()", false);
        out.put("relationNotEmpty()", true);
        out.put("filter(row|$row.ID > 100)->relationEmpty()", true);
        out.put("filter(row|$row.ID > 100)->relationNotEmpty()", false);
        out.put("rowCountEqual(5)", true);
        out.put("rowCountEqual(4)", false);
        out.put("rowCountGreaterThan(5)", false);
        out.put("rowCountGreaterThan(4)", true);
        out.put("rowCountGreaterThanEqual(5)", true);
        out.put("rowCountGreaterThanEqual(6)", false);
        out.put("rowCountLowerThan(5)", false);
        out.put("rowCountLowerThan(6)", true);
        out.put("rowCountLowerThanEqual(5)", true);
        out.put("rowCountLowerThanEqual(4)", false);
        return out;
    }

    @Test
    void theyAnswerAsTheCallsTheyStandFor() {
        assertAnswers(LaneFloor.backend());
    }

    /** Every question asked of {@code backend}. */
    static void assertAnswers(TestBackend backend) {
        String model = MODEL.replace(CONNECTION, backend.connectionBody());
        try (Sessions.Session session = backend.openSession(); Fixture trades = Fixture.on(session)) {
            trades.seed(com.legend.Compiler.parseModel(model).elements(), Map.of("TRADE", List.of(
                    Fixture.cells(1, 10, "RATES"), Fixture.cells(2, -5, "FX"), Fixture.cells(3, 7, null),
                    Fixture.cells(4, 0, ""), Fixture.cells(6, null, "FX"))));
            Map<String, String> rows = new LinkedHashMap<>();
            ANSWERS.keySet().forEach(q -> rows.put(q, ids(model, q, session)));
            assertEquals(ANSWERS, rows);
            Map<String, Boolean> said = new LinkedHashMap<>();
            TRUTHS.keySet().forEach(q -> said.put(q, truth(model, "|" + TRADES + "->" + q, session)));
            assertEquals(TRUTHS, said);
        }
    }

    private static String ids(String model, String relation, Sessions.Session session) {
        List<Long> out = new ArrayList<>();
        for (List<Object> row : Lean.run(model, relation + "->select(~ID)->sort(~ID->ascending())", "store::RT", session)
                .rows()) {
            out.add(((Number) row.get(0)).longValue());
        }
        return out.toString();
    }

    private static boolean truth(String model, String query, Sessions.Session session) {
        return Boolean.parseBoolean(String.valueOf(Lean.run(model, query, "store::RT", session).rows().get(0).get(0))
                .replace("1", "true"));
    }

    /** An assert is a rule's to judge, or a test's. */
    @Test
    void theTwoAssertsAreNoQuerysAnswer() {
        String model = MODEL.replace(CONNECTION, LaneFloor.backend().connectionBody());
        for (String assertion : List.of("assertRelationEmpty(~[ID])", "assertRelationNotEmpty()")) {
            RuntimeException refused = assertThrows(RuntimeException.class, () -> com.legend.Compiler.query(
                    com.legend.Compiler.compileModel(model), "|" + TRADES + "->" + assertion).plan("store::RT"), assertion);
            assertTrue(refused.getMessage().contains("asserts are a test's"), refused.getMessage());
        }
    }

    @Test
    void aColumnOfAnotherTypeIsRefusedByName() {
        String model = MODEL.replace(CONNECTION, LaneFloor.backend().connectionBody());
        RuntimeException text = assertThrows(RuntimeException.class, () -> com.legend.Compiler.query(
                com.legend.Compiler.compileModel(model), TRADES + "->rowsWithNegativeValue(~DESK)").plan("store::RT"));
        assertTrue(text.getMessage().contains("column 'DESK' has type String but the constraint requires Number"),
                text.getMessage());
    }
}
