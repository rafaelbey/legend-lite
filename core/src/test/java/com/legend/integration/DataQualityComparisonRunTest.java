// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.integration.DataQualityRuleRunTest.Rules;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** What a comparison of two relations answers. Its digests are legend-engine's, which gave them for the same rules over the
 *  same rows (4.145.0, on DuckDB), but where a test says otherwise. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class DataQualityComparisonRunTest {

    private static final String MODEL = """
            ###Pure
            Class store::Trade { id: Integer[1]; qty: Integer[0..1]; desk: String[0..1]; }

            ###Relational
            Database store::DB
            (
                Table TRADE (ID INTEGER PRIMARY KEY, QTY INTEGER, DESK VARCHAR(20))
                Table COPY (ID BIGINT PRIMARY KEY, QTY BIGINT, DESK VARCHAR(100))
                Table WIDER (ID INTEGER PRIMARY KEY, QTY INTEGER, DESK VARCHAR(20), BATCH INTEGER)
                Table HERE (ID INTEGER, V VARCHAR(20))
                Table THERE (ID INTEGER, V VARCHAR(20))
                Table AMOUNT (ID INTEGER PRIMARY KEY, AMT DECIMAL(10,2), F DOUBLE)
                Table AMOUNT4 (ID INTEGER PRIMARY KEY, AMT DECIMAL(10,4), F DOUBLE)
                Table BIGGER (ID INTEGER PRIMARY KEY, AMT DECIMAL(20,2))
                Table WHOLE (ID INTEGER PRIMARY KEY, AMT INTEGER)
                Table TYPED (ID INTEGER PRIMARY KEY, D DATE, TS TIMESTAMP, B BIT, AMT DECIMAL(10,2), F DOUBLE)
                Table TYPED2 (ID INTEGER PRIMARY KEY, D DATE, TS TIMESTAMP, B BIT, AMT DECIMAL(10,2), F DOUBLE)
                Table NOTED (ID INTEGER PRIMARY KEY, SAID VARCHAR(40))
                Table NOTED2 (ID INTEGER PRIMARY KEY, SAID VARCHAR(40))
                Table HASHED (ID INTEGER, H VARCHAR(32), V VARCHAR(20), W INTEGER)
                Table SUMMED (ID INTEGER PRIMARY KEY, H VARCHAR(32), F VARCHAR(20), AMT DECIMAL(10,2))
                Table HASHED2 (ID INTEGER, H2 VARCHAR(32), V VARCHAR(20), W VARCHAR(20))
            )

            ###Mapping
            Mapping store::M
            (
              store::Trade: Relational { ~mainTable [store::DB] TRADE id: [store::DB] TRADE.ID, qty: [store::DB] TRADE.QTY, desk: [store::DB] TRADE.DESK }
            )

            ###Connection
            RelationalDatabaseConnection store::Conn { store: store::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }

            ###Runtime
            Runtime store::RT { mappings: [ store::M ]; connections: [ store::DB: [ environment: store::Conn ] ]; }

            ###DataQualityValidation
            DataQualityRelationComparison q::Copy { source: |#>{store::DB.TRADE}#->from(store::RT); target: |#>{store::DB.COPY}#->from(store::RT);
              keys: [ID]; columnsToCompare: [QTY, DESK]; strategy: MD5Hash; }
            DataQualityRelationComparison q::Objects
            {
              source: |store::Trade.all()->project(~[ID: t|$t.id, QTY: t|$t.qty, DESK: t|$t.desk])->from(store::M, store::RT);
              target: |#>{store::DB.COPY}#->from(store::RT);
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison q::Notes
            {
              source: |#>{store::DB.NOTED}#->project(~[ID: n|$n.ID, 'its \\'note\\', whole': n|$n.SAID->map(s|$s->fromJson())])->from(store::RT);
              target: |#>{store::DB.NOTED2}#->project(~[ID: n|$n.ID, 'its \\'note\\', whole': n|$n.SAID->map(s|$s->fromJson())])->from(store::RT);
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison q::NoKeys { source: |#>{store::DB.TRADE}#->from(store::RT); target: |#>{store::DB.COPY}#->from(store::RT);
              keys: []; strategy: MD5Hash; }
            DataQualityRelationComparison q::MissingKey { source: |#>{store::DB.TRADE}#->from(store::RT); target: |#>{store::DB.COPY}#->from(store::RT);
              keys: [ID, DESK]; columnsToCompare: [QTY]; strategy: MD5Hash; }
            DataQualityRelationComparison q::Wider { source: |#>{store::DB.TRADE}#->from(store::RT); target: |#>{store::DB.WIDER}#->from(store::RT);
              keys: [ID]; strategy: MD5Hash; }
            DataQualityRelationComparison q::ByKey { source: |#>{store::DB.HERE}#->from(store::RT); target: |#>{store::DB.THERE}#->from(store::RT);
              keys: [ID]; strategy: MD5Hash; }
            DataQualityRelationComparison q::ByAll { source: |#>{store::DB.HERE}#->from(store::RT); target: |#>{store::DB.THERE}#->from(store::RT);
              keys: []; strategy: MD5Hash; }
            DataQualityRelationComparison q::Itself { source: |#>{store::DB.HERE}#->from(store::RT); target: |#>{store::DB.HERE}#->from(store::RT);
              keys: [ID]; strategy: MD5Hash; }
            DataQualityRelationComparison q::Amounts { source: |#>{store::DB.AMOUNT}#->from(store::RT); target: |#>{store::DB.AMOUNT4}#->from(store::RT);
              keys: [ID]; columnsToCompare: [AMT]; strategy: MD5Hash; }
            DataQualityRelationComparison q::Bigger { source: |#>{store::DB.AMOUNT}#->from(store::RT); target: |#>{store::DB.BIGGER}#->from(store::RT);
              keys: [ID]; columnsToCompare: [AMT]; strategy: MD5Hash; }
            DataQualityRelationComparison q::Whole { source: |#>{store::DB.WHOLE}#->from(store::RT); target: |#>{store::DB.AMOUNT}#->from(store::RT);
              keys: [ID]; columnsToCompare: [AMT]; strategy: MD5Hash; }
            DataQualityRelationComparison q::Floats { source: |#>{store::DB.AMOUNT}#->from(store::RT); target: |#>{store::DB.AMOUNT4}#->from(store::RT);
              keys: [ID]; columnsToCompare: [F]; strategy: MD5Hash; }
            DataQualityRelationComparison q::Types { source: |#>{store::DB.TYPED}#->from(store::RT); target: |#>{store::DB.TYPED2}#->from(store::RT);
              keys: [ID]; strategy: MD5Hash; }
            DataQualityRelationComparison q::OwnDigest { source: |#>{store::DB.HASHED}#->from(store::RT); target: |#>{store::DB.HASHED2}#->from(store::RT);
              keys: [ID]; strategy: MD5Hash { sourceHashColumn: H; targetHashColumn: H2; }; }
            DataQualityRelationComparison q::OneDigest { source: |#>{store::DB.SUMMED}#->from(store::RT); target: |#>{store::DB.AMOUNT4}#->from(store::RT);
              keys: [ID]; columnsToCompare: [F, AMT]; strategy: MD5Hash { sourceHashColumn: H; }; }
            DataQualityRelationComparison q::OwnDigestShown { source: |#>{store::DB.HASHED}#->from(store::RT); target: |#>{store::DB.HASHED2}#->from(store::RT);
              keys: [ID]; columnsToCompare: [V, W]; strategy: MD5Hash { sourceHashColumn: H; targetHashColumn: H2; }; }
            """;

    /** Five trades, and a copy of them where 2 changed, 4 and 6 are gone and 5 was added; 3 has no desk on either side. */
    private static final Map<String, List<List<String>>> COPIED = Map.of(
            "TRADE", List.of(Fixture.cells(1, 10, "RATES"), Fixture.cells(2, -5, "FX"), Fixture.cells(3, 7, null),
                    Fixture.cells(4, 0, ""), Fixture.cells(6, null, "FX")),
            "COPY", List.of(Fixture.cells(1, 10, "RATES"), Fixture.cells(2, -6, "FX"), Fixture.cells(3, 7, null),
                    Fixture.cells(5, 1, "FX")));

    private static final String TRADE2 = "1f5cfb71bd0cce20079c4f057850112a";
    private static final String COPY2 = "636f7fccb2aafc0d1f1fddec934c1fa9";
    private static final String TRADE4 = "b482e2f16177f9ab28eb1418c1fd37a1";
    private static final String TRADE6 = "bd0c1f98c9f58e129d46559127375665";
    private static final String COPY5 = "993eee59588e45611894b339560dbffe";

    @Test
    void whatChangedIsShownBesideWhatItWas() {
        assertChanged(LaneFloor.backend());
    }

    static void assertChanged(TestBackend backend) {
        over(backend, COPIED, rules -> {
            assertEquals(List.of("[Copy, 4]"), DataQualityRuleRunTest.rows(rules.asked("q::Copy", 0)));
            assertEquals("[DIGEST_SOURCE, DIGEST_TARGET, ID_SOURCE, ID_TARGET, ROWS_SOURCE, ROWS_TARGET, QTY_SOURCE, QTY_TARGET,"
                    + " DESK_SOURCE, DESK_TARGET, DQ_RULE_NAME, DQ_LOGICAL_DEFECT_ID, DEFECT_COUNT]", DataQualityRuleRunTest.names(
                            rules.asked("q::Copy", 10)));
            assertBreaks(rules, "Copy",
                    TRADE2 + ", " + COPY2 + ", 2, 2, 1, 1, -5, -6, FX, FX",
                    TRADE4 + ", null, 4, null, 1, 0, 0, null, , null",
                    TRADE6 + ", null, 6, null, 1, 0, null, null, FX, null",
                    "null, " + COPY5 + ", null, 5, 0, 1, null, 1, null, FX");
            // no more than were asked for, each with the count of them all
            assertEquals(List.of("4", "4"), rules.asked("q::Copy", 2).rows().stream().map(r -> String.valueOf(r.getLast()))
                    .toList());
        });
    }

    /** A side is any query that gives a relation: here a class's objects, against the table that should hold the same. */
    @Test
    void aSideMayBeAQueryOfObjects() {
        over(LaneFloor.backend(), COPIED, rules -> assertEquals(rules.asked("q::Copy", 10).rows().stream().map(r -> r.subList(0,
                10).toString()).sorted().toList(), rules.asked("q::Objects", 10).rows().stream().map(r -> r.subList(0, 10).toString())
                        .sorted().toList()));
    }

    @Test
    void aRowIsFoundByAllItHoldsWhereThereIsNoKey() {
        over(LaneFloor.backend(), COPIED, rules -> {
            assertEquals(List.of("[NoKeys, 5]"), DataQualityRuleRunTest.rows(rules.asked("q::NoKeys", 0)));
            assertBreaks(rules, "NoKeys",
                    TRADE2 + ", null, 1, 0, 2, null, -5, null, FX, null",
                    TRADE4 + ", null, 1, 0, 4, null, 0, null, , null",
                    TRADE6 + ", null, 1, 0, 6, null, null, null, FX, null",
                    "null, " + COPY2 + ", 0, 1, null, 2, null, -6, null, FX",
                    "null, " + COPY5 + ", 0, 1, null, 5, null, 1, null, FX");
        });
    }

    /** 3 has no desk on either side, and the desk is a key: no break. (Postgres refuses legend-engine's own query of this.) */
    @Test
    void aKeyMayBeMissing() {
        assertMissingKey(LaneFloor.backend());
    }

    static void assertMissingKey(TestBackend backend) {
        over(backend, COPIED, rules -> assertBreaks(rules, "MissingKey",
                TRADE2 + ", " + COPY2 + ", 2, 2, FX, FX, 1, 1, -5, -6",
                TRADE4 + ", null, 4, null, , null, 1, 0, 0, null",
                TRADE6 + ", null, 6, null, FX, null, 1, 0, null, null",
                "null, " + COPY5 + ", null, 5, null, FX, 0, 1, null, 1"));
    }

    /** A rule that names no columns compares every one of each side, so 1, whose batch the source has no column for, is a
     *  break, and 2, which has none, is not. */
    @Test
    void aColumnOfOneSideIsComparedToo() {
        over(LaneFloor.backend(), Map.of("TRADE", List.of(Fixture.cells(1, 10, "FX"), Fixture.cells(2, 5, "FX")), "WIDER",
                List.of(Fixture.cells(1, 10, "FX", 7), Fixture.cells(2, 5, "FX", null))), rules -> {
            List<Object> broken = rules.asked("q::Wider", 10).rows().get(0);
            assertEquals("[1, 1, 1, 1, 10, 10, FX, FX, 7, Wider]", broken.subList(2, 12).toString());
            assertEquals(List.of("[Wider, 1]"), DataQualityRuleRunTest.rows(rules.asked("q::Wider", 0)));
        });
    }

    private static final String A = "be459249d7715acda774f86576819676";
    private static final String B = "d8a72e96f6cc3eba10409863749addc9";
    private static final String X = "ca5861c27e30ea470bcf48e4dfe91cb1";

    /** Every row counts, on both sides: legend-engine, which joins the two by their keys, finds no break in a table loaded
     *  twice, two in a table compared with itself, and four in each of the last two (register: data-quality-rows-counted). */
    @Test
    void whatOneSideHoldsMoreOftenIsABreak() {
        assertCounted(LaneFloor.backend());
    }

    static void assertCounted(TestBackend backend) {
        over(backend, Map.of("HERE", rows("1 A", "1 B"), "THERE", rows("1 A", "1 A", "1 B", "1 B")), rules -> {
            assertBreaks(rules, "ByKey", A + ", " + A + ", 1, 1, 1, 2, A, A", B + ", " + B + ", 1, 1, 1, 2, B, B");
            assertBreaks(rules, "ByAll", A + ", " + A + ", 1, 2, 1, 1, A, A", B + ", " + B + ", 1, 2, 1, 1, B, B");
            assertBreaks(rules, "Itself");
            assertEquals(List.of("[Itself, 0]"), DataQualityRuleRunTest.rows(rules.asked("q::Itself", 0)));
        });
        over(backend, Map.of("HERE", rows("1 A", "1 B", "1 C"), "THERE", rows("1 B", "1 C")), rules ->
                assertBreaks(rules, "ByKey", A + ", null, 1, null, 1, 0, A, null"));
        // of one key, one break is of a row that both sides hold, and another of one that only the target does; and two
        // rows of no key at all are one that changed
        over(backend, Map.of("HERE", rows("- A", "- B", "2 C", "3 X", "3 X"), "THERE", rows("- A", "- D", "2 C", "3 X", "3 Y")),
                rules -> {
            assertBreaks(rules, "ByKey", X + ", " + X + ", 3, 3, 2, 1, X, X",
                    "null, b7ad5ae7d44c4523694690a267efdecf, null, 3, 0, 1, null, Y",
                    "c4907893287cfe7f556200de65f0d5c3, 576affbbd3208d01ec55397dc5fbd7ea, null, null, 1, 1, B, D");
            assertEquals(List.of("[ByKey, 3]"), DataQualityRuleRunTest.rows(rules.asked("q::ByKey", 0)));
        });
    }

    private static List<List<String>> rows(String... each) {
        return Stream.of(each).map(r -> Fixture.cells(r.startsWith("-") ? null : r.substring(0, 1), r.substring(2))).toList();
    }

    /** 1.00 is 1.0000 and 5 is 5.00: what is not is digested by its text of the more places, so that the side of fewer has
     *  another digest than legend-engine's (register: data-quality-comparison-equality). An amount that only the other side
     *  has room for is shown whole. */
    @Test
    void equalAmountsAreEqualHoweverManyPlacesTheirColumnsHave() {
        assertAmounts(LaneFloor.backend());
    }

    static void assertAmounts(TestBackend backend) {
        over(backend, Map.of("AMOUNT", List.of(Fixture.cells(1, 1, 0.1), Fixture.cells(2, 2.5, 1234567.875), Fixture.cells(3, 3, 2)),
                "AMOUNT4", List.of(Fixture.cells(1, 1, 0.1), Fixture.cells(2, 2.5, 1234567.875), Fixture.cells(3, 4, 3)),
                "WHOLE", List.of(Fixture.cells(1, 1), Fixture.cells(2, 2), Fixture.cells(3, 3)),
                "BIGGER", List.of(Fixture.cells(1, 1), Fixture.cells(2, 2.5), Fixture.cells(3, "123456789012.34"))), rules -> {
            assertBreaks(rules, "Amounts", DataQualityRuleRunTest.digest("AMT", "3.0000", "ID", "3")
                    + ", fa2d31e0709e75ba3170c504b6305e2c, 3, 3, 1, 1, 3, 4");
            assertBreaks(rules, "Bigger", DataQualityRuleRunTest.digest("AMT", "3.00", "ID", "3") + ", " + DataQualityRuleRunTest
                    .digest("AMT", "123456789012.34", "ID", "3") + ", 3, 3, 1, 1, 3, 123456789012.34");
            assertEquals(List.of("[Whole, 1]"), DataQualityRuleRunTest.rows(rules.asked("q::Whole", 0)));
            assertBreaks(rules, "Floats", "828968c1737ad3ea770d8398d929b14b, d731ff28b4770243f3b6862cd8c1d74f, 3, 3, 1, 1, 2.0, 3.0");
        });
    }

    /** Two Floats a rounding error apart are one: 0.30000000000000004 and 0.3 (register: S422); and no number is another
     *  for being a power of ten away. */
    @Test
    void floatsAreComparedByTheirDigits() {
        over(LaneFloor.backend(), Map.of("AMOUNT", List.of(Fixture.cells(1, null, "0.30000000000000004"), Fixture.cells(2, null,
                "1e100"), Fixture.cells(3, null, "0.1"), Fixture.cells(4, null, "1"), Fixture.cells(5, null, "0")), "AMOUNT4", List.of(
                        Fixture.cells(1, null, "0.3"), Fixture.cells(2, null, "1"), Fixture.cells(3, null, "0.1000001"),
                        Fixture.cells(4, null, "1"), Fixture.cells(5, null, "-0.0"))), rules -> assertBreaks(rules, "Floats",
                                "6145cf1c9863b6c8308e70213ca0fa63, e940b19537a5c5a99f5e361c8bc3b014, 2, 2, 1, 1, 1.0E100, 1.0",
                                "29686d11e8d7e8d34acbe25f5adc8fed, dd1c1e17121d4ffe34d23a3c4f630f80, 3, 3, 1, 1, 0.1, 0.1000001"));
    }

    @Test
    void aValueOfAnyTypeIsComparedAndShown() {
        assertTypes(LaneFloor.backend());
    }

    static void assertTypes(TestBackend backend) {
        List<String> same = Fixture.cells(1, "2026-12-24", "2026-12-24 09:30:00.123", true, "1.5", "0.1");
        over(backend, Map.of("TYPED", List.of(same, Fixture.cells(2, null, null, null, null, null)), "TYPED2", List.of(same,
                Fixture.cells(2, null, null, null, null, "3.0"), Fixture.cells(3, "2026-12-25", "2026-12-25 00:00:00", false, "0", "0")),
                "NOTED", List.of(Fixture.cells(1, "{\"a\": 1}"), Fixture.cells(2, "{\"a\": [1, null]}"), Fixture.cells(3, null)),
                "NOTED2", List.of(Fixture.cells(1, "{\"a\": 1}"), Fixture.cells(2, "{\"a\": 2}"), Fixture.cells(3, null))), rules -> {
            List<List<Object>> broken = rules.asked("q::Types", 10).rows();
            assertEquals(List.of("5eaaae938128838aac4cd1568f738a4b 8d346922d3f0133ed2a05f5a23a5167e",
                    "null 404a012e281a62a4514bc41dbd291f9f"), broken.stream().map(r -> r.get(0) + " " + r.get(1)).sorted().toList());
            List<Object> added = broken.stream().filter(r -> r.get(0) == null).findFirst().orElseThrow();
            // a document, by the text its database writes for it, under a name that has to be quoted
            String note = "its 'note', whole";
            assertBreaks(rules, "Notes", DataQualityRuleRunTest.digest(note, "{\"a\":[1,null]}", "ID", "2") + ", "
                    + DataQualityRuleRunTest.digest(note, "{\"a\":2}", "ID", "2") + ", 2, 2, 1, 1, {\"a\":[1,null]}, {\"a\":2}");
            // each type's own value, and none of the side that has no such row
            assertEquals("[null, 2026-12-25, null, 2026-12-25T00:00:00.000000000, null, false, null, 0, null, 0.0]", added.subList(6,
                    16).stream().map(v -> v instanceof BigDecimal d ? d.stripTrailingZeros() : v).toList().toString());
        });
    }

    /** The rule's own digests are compared as they are, whatever the rows hold beside them, a W that is a number on one side
     *  and a text on the other too; and of the rows of one digest, the first by its values is shown, whole: never the V of
     *  one beside the W of another. */
    @Test
    void aDigestThatTheRuleNamesIsTakenAsItIs() {
        assertOwnDigest(LaneFloor.backend());
    }

    static void assertOwnDigest(TestBackend backend) {
        over(backend, Map.of("HASHED", List.of(Fixture.cells(1, "aa", "same", 1), Fixture.cells(2, "bb", "b", 1),
                Fixture.cells(2, "bb", "a", 2), Fixture.cells(3, "cc", null, null)), "HASHED2", List.of(Fixture.cells(1, "aa",
                        "another", 2), Fixture.cells(2, "bx", "c", 3), Fixture.cells(4, "dd", null, 4))), rules -> {
            assertBreaks(rules, "OwnDigest", "bb, bx, 2, 2, 2, 1", "cc, null, 3, null, 1, 0", "null, dd, null, 4, 0, 1");
            assertBreaks(rules, "OwnDigestShown", "bb, bx, 2, 2, 2, 1, a, c, 2, 3", "cc, null, 3, null, 1, 0, null, null, null, null",
                    "null, dd, null, 4, 0, 1, null, null, null, 4");
        });
    }

    /** One side has its digests, and the other's are worked out of its own columns, by their own types and places, whatever
     *  the first keeps under those names. */
    @Test
    void aDigestThatOneSideHasIsComparedWithOneThatIsWorkedOut() {
        assertOneDigest(LaneFloor.backend());
    }

    static void assertOneDigest(TestBackend backend) {
        String same = DataQualityRuleRunTest.digest("AMT", "3.0000", "F", "1.500000000000000E+000", "ID", "1");
        over(backend, Map.of("SUMMED", List.of(Fixture.cells(1, same, "one and a half", 3), Fixture.cells(2, "no digest", "2", 4)),
                "AMOUNT4", List.of(Fixture.cells(1, 3, 1.5), Fixture.cells(2, 4, 2))), rules -> assertBreaks(rules, "OneDigest",
                        "no digest, " + DataQualityRuleRunTest.digest("AMT", "4.0000", "F", "2.000000000000000E+000", "ID", "2")
                                + ", 2, 2, 1, 1, 2, 2.0, 4, 4"));
    }

    /** The breaks of {@code rule}, each what it holds before the rule's name, a decimal without the places its database gives
     *  it; after that the count of them all, and an id of its digests and its keys. */
    private static void assertBreaks(Rules rules, String rule, String... breaks) {
        Lean.Result answer = rules.asked("q::" + rule, 100);
        List<String> names = answer.columns().stream().map(Lean.Column::name).toList();
        int end = names.indexOf("DQ_RULE_NAME");
        List<String> expected = Arrays.stream(breaks).map(b -> "[" + b + ", " + rule + ", " + breaks.length + "]").sorted().toList();
        List<String> told = new ArrayList<>();
        for (List<Object> row : answer.rows()) {
            List<String> cells = new ArrayList<>();
            for (int i = 0; i < names.indexOf("ROWS_SOURCE"); i++) {
                if (row.get(i) != null) {
                    cells.addAll(List.of(names.get(i), String.valueOf(row.get(i))));
                }
            }
            assertEquals(DataQualityRuleRunTest.id(rule, cells.toArray(String[]::new)), row.get(end + 1), row.toString());
            told.add(Stream.concat(row.subList(0, end + 1).stream(), Stream.of(row.get(end + 2))).map(v -> v instanceof BigDecimal d
                    ? d.stripTrailingZeros().toPlainString() : v).toList().toString());
        }
        assertEquals(expected, told.stream().sorted().toList());
    }

    private static void over(TestBackend backend, Map<String, List<List<String>>> rows, java.util.function.Consumer<Rules> then) {
        DataQualityRuleRunTest.over(backend, MODEL, rows, then);
    }
}
