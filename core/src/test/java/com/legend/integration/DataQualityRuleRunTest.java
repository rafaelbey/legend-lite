// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.model.DatabaseDefinition;
import com.legend.planner.RuleCheck;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** What a data quality rule's query answers: how many rows break each of its validations, and the rows, each with an id
 *  worked out here apart from lite. The query is asked as the text it is written as. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class DataQualityRuleRunTest {

    private static final String MODEL = """
            ###Relational
            Database store::DB
            (
                Table TRADE (ID INTEGER PRIMARY KEY, QTY INTEGER, DESK VARCHAR(20))
                Table SHARE (ID INTEGER PRIMARY KEY, OF_ALL DOUBLE)
                Table SAID (ID INTEGER PRIMARY KEY, WORDS VARCHAR(20))
                Table ODD (ID INTEGER PRIMARY KEY, "said, by whom" VARCHAR(20))
                Table TYPED (ID INTEGER PRIMARY KEY, DAY DATE, MADE TIMESTAMP, OPEN BIT, AMOUNT DECIMAL(10,2), BIG BIGINT)
            )

            ###Connection
            RelationalDatabaseConnection store::Conn { store: store::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }

            ###Runtime
            Runtime store::RT { mappings: []; connections: [ store::DB: [ environment: store::Conn ] ]; }

            ###DataQualityValidation
            DataQualityRelationValidation q::Trades
            {
              query: |#>{store::DB.TRADE}#->from(store::RT);
              validations: [
                { name: 'quantityIsPositive'; assertion: row|$row.QTY > 0; type: ROW_LEVEL; },
                { name: 'everyTradeHasADesk'; assertion: rel|$rel->rowsWithEmptyColumn(~DESK)->assertRelationEmpty(~[ID]); }
              ];
            }
            DataQualityRelationValidation q::Quantities
            {
              query: |#>{store::DB.TRADE}#->from(store::RT);
              validations: [ { name: 'quantityIsPositive'; assertion: row|$row.QTY > 0; type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation q::Some
            {
              query: |#>{store::DB.TRADE}#->from(store::RT);
              validations: [
                { name: 'some'; assertion: rel|$rel->assertRelationNotEmpty(); },
                { name: 'large'; assertion: rel|$rel->filter(r|$r.QTY > 1000)->assertRelationNotEmpty(); }
              ];
            }
            DataQualityRelationValidation q::Shares
            {
              query: |#>{store::DB.SHARE}#->from(store::RT);
              validations: [ { name: 'none'; assertion: row|$row.ID < 0; type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation q::Odd
            {
              query: |#>{store::DB.ODD}#->from(store::RT);
              validations: [ { name: 'it\\'s "said"'; assertion: row|$row.'said, by whom' == 'it\\'s \\\\ "é"'; type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation q::Typed
            {
              query: |#>{store::DB.TYPED}#->from(store::RT);
              validations: [ { name: 'none'; assertion: row|$row.ID < 0; type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation q::Open
            {
              query: |#>{store::DB.TYPED}#->from(store::RT);
              validations: [ { name: 'open'; assertion: row|$row.OPEN; type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation q::Said
            {
              query: |#>{store::DB.SAID}#->extend(~OF_ALL: r|$r.WORDS->toOne()->parseFloat())->select(~[ID, OF_ALL])->from(store::RT);
              validations: [ { name: 'none'; assertion: row|$row.ID < 0; type: ROW_LEVEL; } ];
            }
            """;

    private static final String CONNECTION = "type: DuckDB; specification: DuckDB { path: ''; }; auth: Test;";

    /** Five trades: 2's quantity is below zero, 4's is zero, 6 has none and 3 has no desk. */
    private static final List<List<String>> TRADES = List.of(Fixture.cells(1, 10, "RATES"), Fixture.cells(2, -5, "FX"),
            Fixture.cells(3, 7, null), Fixture.cells(4, 0, "RATES"), Fixture.cells(6, null, "FX"));

    @Test
    void aRowForEachValidationSaysHowManyBreakIt() {
        over(LaneFloor.backend(), Map.of("TRADE", TRADES), rules -> {
            assertEquals(List.of("[everyTradeHasADesk, 1]", "[quantityIsPositive, 3]"), rows(rules.asked("q::Trades", 0)));
            // a rule that asks for rows has one break where there are none
            assertEquals(List.of("[large, 1]", "[some, 0]"), rows(rules.asked("q::Some", 0)));
        });
        over(LaneFloor.backend(), Map.of("TRADE", List.of()), rules -> {
            assertEquals(List.of("[everyTradeHasADesk, 0]", "[quantityIsPositive, 0]"), rows(rules.asked("q::Trades", 0)));
            assertEquals(List.of("[large, 1]", "[some, 1]"), rows(rules.asked("q::Some", 0)));
        });
    }

    @Test
    void theRowsAskedForComeWithTheirCountAndAnIdOfTheirOwn() {
        assertRows(LaneFloor.backend());
    }

    static void assertRows(TestBackend backend) {
        over(backend, Map.of("TRADE", TRADES), rules -> {
            Lean.Result both = rules.asked("q::Trades", 10);
            // of two validations, every column of either, by its name
            assertEquals("[DEFECT_COUNT, DESK, DQ_LOGICAL_DEFECT_ID, DQ_RULE_NAME, ID, QTY]", names(both));
            assertEquals(sorted(
                    "[1, null, " + id("everyTradeHasADesk", "ID", "3") + ", everyTradeHasADesk, 3, null]",
                    "[3, FX, " + id("quantityIsPositive", "DESK", "FX", "ID", "2", "QTY", "-5") + ", quantityIsPositive, 2, -5]",
                    "[3, FX, " + id("quantityIsPositive", "DESK", "FX", "ID", "6") + ", quantityIsPositive, 6, null]",
                    "[3, RATES, " + id("quantityIsPositive", "DESK", "RATES", "ID", "4", "QTY", "0")
                            + ", quantityIsPositive, 4, 0]"), rows(both));
            // of one, its own as the query has them; and no more rows than were asked for, each with the count of them all
            Lean.Result one = rules.asked("q::Quantities", 2);
            assertEquals("[ID, QTY, DESK, DQ_RULE_NAME, DQ_LOGICAL_DEFECT_ID, DEFECT_COUNT]", names(one));
            assertEquals(List.of("3", "3"), one.rows().stream().map(r -> String.valueOf(r.get(5))).toList());
            assertEquals(List.of("[0, 1, " + id("large", "COUNT", "0") + ", large]"), rows(rules.asked("q::Some", 1)));
        });
    }

    /** Row 1 of a quantity of 0 beside row 10 of none: legend-engine writes the values of both as 10FX, and gives them one
     *  id (register: data-quality-answer). */
    @Test
    void twoRowsWhoseValuesReadAsOneTextHaveTwoIds() {
        over(LaneFloor.backend(), Map.of("TRADE", List.of(Fixture.cells(1, 0, "FX"), Fixture.cells(10, null, "FX"))), rules ->
                assertEquals(sorted(id("quantityIsPositive", "DESK", "FX", "ID", "1", "QTY", "0"),
                        id("quantityIsPositive", "DESK", "FX", "ID", "10")), rules.asked("q::Quantities", 10).rows().stream()
                                .map(r -> String.valueOf(r.get(4))).sorted().toList()));
    }

    /** The query is text, so a name and a text are written as Pure quotes them. */
    @Test
    void aNameOrATextMayHoldAnything() {
        over(LaneFloor.backend(), Map.of("ODD", List.of(Fixture.cells(1, "it's \\ \"é\""), Fixture.cells(2, "it's \\"))), rules -> {
            assertEquals(List.of("[it's \"said\", 1]"), rows(rules.asked("q::Odd", 0)));
            assertEquals(List.of("[2, it's \\, it's \"said\", " + id("it's \"said\"", "ID", "2", "said, by whom", "it's \\") + ", 1]"),
                    rows(rules.asked("q::Odd", 5)));
        });
    }

    /** A value of any other type is digested by the text it has on every database alike. */
    @Test
    void aValueIsDigestedByItsText() {
        assertTexts(LaneFloor.backend());
    }

    private static final List<List<String>> ALL_TYPES = List.of(Fixture.cells(1, "2026-12-24", "2026-12-24 09:30:00.123",
            true, "1.5", "9007199254740993"), Fixture.cells(2, null, null, null, null, null), Fixture.cells(3, "0999-01-02",
                    "2026-12-24 00:00:00", false, "-0.07", "-1"));

    static void assertTexts(TestBackend backend) {
        over(backend, Map.of("TYPED", ALL_TYPES), rules -> assertEquals(List.of(
                id("none", "ID", "1", "DAY", "2026-12-24", "MADE", "2026-12-24T09:30:00.123000000", "OPEN", "true", "AMOUNT",
                        "1.50", "BIG", "9007199254740993"),
                id("none", "ID", "2"),
                id("none", "ID", "3", "DAY", "0999-01-02", "MADE", "2026-12-24T00:00:00.000000000", "OPEN", "false",
                        "AMOUNT", "-0.07", "BIG", "-1")), ids(rules, "q::Typed")));
    }

    /** A Boolean column is an assertion by itself: 3 says no, and 2 says nothing, which is no yes (register:
     *  data-quality-missing-value). */
    @Test
    void aRowThatDoesNotSayYesBreaksTheRule() {
        assertNoYes(LaneFloor.backend());
    }

    static void assertNoYes(TestBackend backend) {
        over(backend, Map.of("TYPED", ALL_TYPES), rules -> {
            assertEquals(List.of("[open, 2]"), rows(rules.asked("q::Open", 0)));
            assertEquals(List.of("2", "3"), rules.asked("q::Open", 5).rows().stream().map(r -> String.valueOf(r.get(0)))
                    .sorted().toList());
        });
    }

    /** A Float is digested by its first 16 digits and its power of ten, on every database alike, so that a row of
     *  999.9999999999999 is another than a row of 1000; one that has no such digits stops no rule. */
    @Test
    void aFloatIsDigestedByItsDigits() {
        assertFloats(LaneFloor.backend());
    }

    static void assertFloats(TestBackend backend) {
        List<String[]> texts = List.of(new String[][] {{"0", "0.000000000000000E+000"}, {"0.1", "1.000000000000000E-001"},
                {"-2.5", "-2.500000000000000E+000"}, {"123456789012345678", "1.234567890123457E+017"},
                {"1e22", "1.000000000000000E+022"}, {"1e308", "1.000000000000000E+308"},
                {"1e-300", "1.000000000000000E-300"}, {"-7e-12", "-7.000000000000000E-012"},
                // Snowflake's logarithm of each of these is just short of 3, 6 and 9
                {"1000", "1.000000000000000E+003"}, {"-1000000", "-1.000000000000000E+006"},
                {"1000000000", "1.000000000000000E+009"}, {"999.99", "9.999900000000000E+002"},
                // and every database's of the values just before 1000, 100000 and 0.1 is 3, 5 and -1
                {"999.9999999999999", "9.999999999999998E+002"}, {"-99999.99999999999", "-9.999999999999998E+004"},
                {"0.09999999999999999", "9.999999999999998E-002"},
                // apart only after the sixteenth digit, and the first of two that are as near to one as to the other
                {"0.3", "3.000000000000000E-001"}, {"0.30000000000000004", "3.000000000000000E-001"},
                {"1.0000000000000004", "1.000000000000000E+000"},
                // the C library's power for each of these, on Linux, is a last place too large
                {"1e23", "1.000000000000000E+023"}, {"1e210", "1.000000000000000E+210"}});
        List<List<String>> shares = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (String[] one : texts) {
            shares.add(Fixture.cells(shares.size(), one[0]));
            ids.add(id("none", "ID", String.valueOf(ids.size()), "OF_ALL", one[1]));
        }
        List<List<String>> said = new ArrayList<>(List.of(Fixture.cells(1, "Infinity"), Fixture.cells(2, "-Infinity"),
                Fixture.cells(3, "5e-324")));
        if (backend.holdsNaN().orElse(true)) {
            said.add(Fixture.cells(4, "NaN"));
        }
        over(backend, Map.of("SHARE", shares, "SAID", said), rules -> {
            assertEquals(ids, ids(rules, "q::Shares"));
            // each an id, of the text its database writes for it
            assertEquals(said.size(), ids(rules, "q::Said").stream().distinct().count());
        });
    }

    /** The id of every row that breaks {@code rule}, in their order. */
    private static List<String> ids(Rules rules, String rule) {
        return rules.asked(rule, 100).rows().stream().sorted(Comparator.comparing(r -> ((Number) r.get(0)).intValue()))
                .map(r -> String.valueOf(r.get(r.size() - 2))).toList();
    }

    static String names(Lean.Result answer) {
        return answer.columns().stream().map(Lean.Column::name).toList().toString();
    }

    static List<String> rows(Lean.Result answer) {
        return answer.rows().stream().map(List::toString).sorted().toList();
    }

    private static List<String> sorted(String... texts) {
        return Stream.of(texts).sorted().toList();
    }

    /** Asks a rule's query, up to so many of the rows that break each validation shown. */
    interface Rules {
        Lean.Result asked(String rule, long rows);
    }

    private static void over(TestBackend backend, Map<String, List<List<String>>> rows, Consumer<Rules> then) {
        over(backend, MODEL, rows, then);
    }

    /** {@code then} on a database of its own that holds the tables of {@code on}, a model, and {@code rows} of them. */
    static void over(TestBackend backend, String on, Map<String, List<List<String>>> rows, Consumer<Rules> then) {
        String model = on.replace(CONNECTION, backend.connectionBody());
        // a server's database outlives a session: a workspace of the test's own there
        try (Sessions.Session session = backend.inProcess() ? backend.openSession() : backend.openWorkspaceSession();
                Fixture tables = Fixture.on(session)) {
            var elements = Compiler.parseModel(model).elements();
            Map<String, List<List<String>>> all = new HashMap<>(rows);
            elements.stream().filter(DatabaseDefinition.class::isInstance).flatMap(d -> ((DatabaseDefinition) d)
                    .defaultSchemaTables().stream()).forEach(t -> all.putIfAbsent(t.name(), List.of()));
            tables.seed(elements, all);
            then.accept((rule, shown) -> {
                RuleCheck check = RuleCheck.of(Compiler.compileModel(model), rule, shown, null);
                return Lean.run(model, check.query(), check.runtime(), session);
            });
        }
    }

    /** The id of a row that breaks {@code rule}, of its {@code cells}: their digest, the rule's name among them. */
    static String id(String rule, String... cells) {
        return digest(Stream.concat(Stream.of("DQ_RULE_NAME", rule), Stream.of(cells)).toArray(String[]::new));
    }

    /** The digest of {@code cells}, each column's name and then its value: the MD5 of each name and value in the order of
     *  the names, three characters before each. */
    static String digest(String... cells) {
        Map<String, String> shown = new TreeMap<>();
        for (int i = 0; i < cells.length; i += 2) {
            shown.put(cells[i], cells[i + 1]);
        }
        String text = shown.entrySet().stream().map(c -> "\036\037\035" + c.getKey() + "\036\037\035" + c.getValue())
                .collect(Collectors.joining());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
