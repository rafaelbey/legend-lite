// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.DataError;
import com.legend.exec.Sessions;
import com.legend.json.Json;
import com.legend.planner.RuleCheck;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** What a data quality rule on a class answers: the objects that break one of the constraints it names, each with every
 *  defect of it and of the objects it holds, and how many break each. What is expected is legend-engine 4.145.0's own
 *  answer to the same model and rows, asked of it on DuckDB, but where a test says otherwise. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class DataQualityClassRuleRunTest {

    private static final String MODEL = """
            ###Pure
            Class t::Trade
            [
              positiveQty: $this.qty > 0,
              hasDesk: $this.desk->isNotEmpty(),
              deskIsFx: $this.desk->isEmpty() || ($this.desk->toOne().code == 'FX'),
              hasLots: $this.lots->isNotEmpty(),
              lotsAreSmall: $this.lots->forAll(x|$x.size < 100),
              worded( ~function: $this.qty < 100 ~enforcementLevel: Warn
                      ~message: 'trade ' + $this.id->toString() + ' of ' + $this.book->toOne() )
            ]
            {
              id: Integer[1]; qty: Integer[1]; book: String[0..1]; desk: t::Desk[0..1]; lots: t::Lot[*];
              settled() {if($this.id == 2, |[], |$this.id < 4)}: Boolean[0..1];
            }
            Class t::Sized [ bigEnough: $this.doubled > 0 ] { id: Integer[1]; qty: Integer[1]; doubled() {$this.qty * 2}: Integer[1]; }
            Class t::Priced [ fair: $this.qty > 0 ] { id: Integer[1]; qty: Integer[1]; }
            Class t::Capped extends t::Priced [ fair: $this.qty < 100 ] { }
            Class t::Listed extends t::Capped { }
            Class t::Coded [ coded: $this.code->isNotEmpty() ] { code: String[0..1]; }
            Class t::Desk extends t::Coded [ named: $this.name != '' ] { name: String[1]; city: t::City[0..1]; }
            Class t::City [ short: $this.name->length() < 8 ] { name: String[1]; }
            Class t::Lot [ some: $this.size > 0 ] { size: Integer[1]; note: String[0..1]; parts: t::Part[*]; }
            Class t::Part [ labelled: $this.label != '' ] { label: String[1]; }

            ###Relational
            Database t::DB
            (
              Table TRADE (ID INTEGER PRIMARY KEY, QTY INTEGER, BOOK VARCHAR(20), DESK_ID INTEGER)
              Table DESK (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), CODE VARCHAR(20), CITY_ID INTEGER)
              Table CITY (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
              Table LOT (ID INTEGER PRIMARY KEY, TRADE_ID INTEGER, SIZE INTEGER, NOTE VARCHAR(20))
              Table PART (ID INTEGER PRIMARY KEY, LOT_ID INTEGER, LABEL VARCHAR(20))
              Join TD (TRADE.DESK_ID = DESK.ID)
              Join DC (DESK.CITY_ID = CITY.ID)
              Join TL (TRADE.ID = LOT.TRADE_ID)
              Join LP (LOT.ID = PART.LOT_ID)
            )

            ###Mapping
            Mapping t::M
            (
              t::Trade: Relational
              {
                ~mainTable [t::DB] TRADE
                id: [t::DB] TRADE.ID, qty: [t::DB] TRADE.QTY, book: [t::DB] TRADE.BOOK, desk: [t::DB] @TD, lots: [t::DB] @TL
              }
              t::Sized: Relational { ~mainTable [t::DB] TRADE id: [t::DB] TRADE.ID, qty: [t::DB] TRADE.QTY }
              t::Listed: Relational { ~mainTable [t::DB] TRADE id: [t::DB] TRADE.ID, qty: [t::DB] TRADE.QTY }
              t::Desk: Relational
              { ~mainTable [t::DB] DESK name: [t::DB] DESK.NAME, code: [t::DB] DESK.CODE, city: [t::DB] @DC }
              t::City: Relational { ~mainTable [t::DB] CITY name: [t::DB] CITY.NAME }
              t::Lot: Relational
              { ~mainTable [t::DB] LOT size: [t::DB] LOT.SIZE, note: [t::DB] LOT.NOTE, parts: [t::DB] @LP }
              t::Part: Relational { ~mainTable [t::DB] PART label: [t::DB] PART.LABEL }
            )

            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }

            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }

            ###DataSpace
            DataSpace t::Space
            {
              executionContexts: [ { name: 'desk'; mapping: t::M; defaultRuntime: t::RT; } ];
              defaultExecutionContext: 'desk';
            }

            ###DataQualityValidation
            """;

    /** Each rule: its name, what it names and shows of what class, and a filter. */
    private static String rule(String name, String tree, String filter) {
        return "DataQualityValidation q::" + name + "\n{\n  context: fromMappingAndRuntime(t::M, t::RT);\n"
                + (filter.isEmpty() ? "" : "  filter: " + filter + ";\n") + "  validationTree: $[ " + tree + " ]$;\n}\n";
    }

    private static final String RULES = rule("Quantity", "t::Trade<positiveQty>{ id }", "")
            + rule("Desk", "t::Trade<hasDesk>{ id }", "")
            + rule("DeskCode", "t::Trade<deskIsFx>{ id, desk{ name } }", "")
            + rule("Doubled", "t::Sized<bigEnough>{ id }", "")
            + rule("Lots", "t::Trade<hasLots>{ id }", "")
            + rule("SmallLots", "t::Trade<lotsAreSmall>{ id, lots{ note } }", "")
            + rule("Worded", "t::Trade<worded>{ id }", "")
            + rule("Both", "t::Trade<positiveQty, hasDesk>{ id }", "")
            + rule("Later", "t::Trade<positiveQty>{ id }", "t: t::Trade[1]|$t.id > 2")
            + rule("Settled", "t::Trade<positiveQty, hasDesk>{ id }", "t: t::Trade[1]|$t.settled")
            + rule("Whole", "t::Trade<positiveQty, hasLots>{ id, desk{ name, city{ name } }, lots{ size, parts{ label } } }", "")
            + rule("OfAbove", "t::Desk<coded>{ name }", "")
            + rule("OfOneName", "t::Listed<fair>{ id }", "")
            + rule("Nothing", "t::Trade{ id }", "")
            + "DataQualityValidation q::OfASpace\n{\n  context: fromDataSpace(t::Space, 'desk');\n"
            + "  validationTree: $[ t::Trade<positiveQty>{ id } ]$;\n}\n";

    private static final String CONNECTION = "type: DuckDB; specification: DuckDB { path: ''; }; auth: Test;";

    /** Five trades: 2 and 4 have no quantity above zero, 3 no desk, 3 and 4 no lots, and 5 is large. */
    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "TRADE", List.of(Fixture.cells(1, 10, "B1", 1), Fixture.cells(2, -5, "B2", 2), Fixture.cells(3, 7, null, null),
                    Fixture.cells(4, 0, "B1", 1), Fixture.cells(5, 500, "B9", 3)),
            "DESK", List.of(Fixture.cells(1, "FX", "FX", 1), Fixture.cells(2, "", "FX", 2), Fixture.cells(3, "Rates", "RT", null)),
            "CITY", List.of(Fixture.cells(1, "Oslo"), Fixture.cells(2, "Copenhagen")),
            "LOT", List.of(Fixture.cells(1, 1, 5, "a"), Fixture.cells(2, 1, 0, "b"), Fixture.cells(3, 2, 1, null),
                    Fixture.cells(4, 5, 200, "big"), Fixture.cells(5, 5, 300, "big")),
            "PART", List.of(Fixture.cells(1, 1, "p"), Fixture.cells(2, 1, ""), Fixture.cells(3, 3, "q"), Fixture.cells(4, 3, "r"),
                    Fixture.cells(5, 3, "")));

    @Test
    void anObjectShowsWhatItsConstraintsReadAndEveryDefect() {
        assertObjects(LaneFloor.backend());
    }

    static void assertObjects(TestBackend backend) {
        over(backend, ROWS, rules -> {
            List<String> quantities = List.of("{\"id\":2,\"qty\":-5} positiveQty named.desk",
                    "{\"id\":4,\"qty\":0} positiveQty hasLots");
            assertEquals(quantities, rules.asked("Quantity", 10));
            assertEquals(quantities, rules.asked("OfASpace", 10));
            assertEquals(List.of("{\"desk\":null,\"id\":3} hasDesk hasLots"), rules.asked("Desk", 10));
            assertEquals(List.of("{\"desk\":{\"code\":\"RT\",\"name\":\"Rates\"},\"id\":5} deskIsFx lotsAreSmall worded"),
                    rules.asked("DeskCode", 10));
            assertEquals(List.of("{\"id\":3,\"lots\":[]} hasDesk hasLots", "{\"id\":4,\"lots\":[]} positiveQty hasLots"),
                    rules.asked("Lots", 10));
            // and by what its message does
            assertEquals(List.of("{\"book\":\"B9\",\"id\":5,\"qty\":500} deskIsFx lotsAreSmall worded"),
                    rules.asked("Worded", 10));
            assertEquals(quantities.subList(1, 2), rules.asked("Later", 10));
            // no more of them than are asked for
            assertEquals(1, rules.asked("Quantity", 1).size());
        });
    }

    /** A constraint on a derived property is counted, and its objects are shown, by what the property reads. */
    @Test
    void aConstraintMayBeOnADerivedProperty() {
        over(LaneFloor.backend(), ROWS, rules -> {
            assertEquals("[[bigEnough, 2]]", rules.counted("Doubled", 0));
            assertEquals(List.of("{\"id\":2,\"qty\":-5}", "{\"id\":4,\"qty\":0}"), rules.asked("Doubled", 10).stream().map(o ->
                    o.substring(0, o.indexOf(' '))).toList());
        });
    }

    /** legend-engine has no SQL for {@code forAll}, so it runs no rule that names such a constraint. */
    @Test
    void aConstraintOnAListIsNamedToo() {
        assertLists(LaneFloor.backend());
    }

    static void assertLists(TestBackend backend) {
        over(backend, ROWS, rules -> assertEquals(List.of("{\"id\":5,\"lots\":[{\"note\":\"big\",\"size\":200},{\"note\":\"big\","
                + "\"size\":300}]} deskIsFx lotsAreSmall worded"), rules.asked("SmallLots", 10)));
    }

    /** Each defect of an object below says the way to it: a list's place there, whatever the order its database gives. */
    @Test
    void anObjectsDefectsAreThoseOfWhatItHoldsToo() {
        assertHeld(LaneFloor.backend());
    }

    static void assertHeld(TestBackend backend) {
        over(backend, ROWS, rules -> assertEquals(List.of(
                "{\"desk\":null,\"id\":3,\"lots\":[],\"qty\":7} hasDesk hasLots",
                "{\"desk\":{\"city\":{\"name\":\"Copenhagen\"},\"name\":\"\"},\"id\":2,\"lots\":[{\"parts\":[{\"label\":\"\"},"
                        + "{\"label\":\"q\"},{\"label\":\"r\"}],\"size\":1}],\"qty\":-5} positiveQty"
                        + " named={\"city\":{\"name\":\"Copenhagen\"},\"name\":\"\"} short={\"name\":\"Copenhagen\"}"
                        + " labelled={\"label\":\"\"}",
                "{\"desk\":{\"city\":{\"name\":\"Oslo\"},\"name\":\"FX\"},\"id\":4,\"lots\":[],\"qty\":0} positiveQty"
                        + " hasLots"), rules.asked("Whole", 10)));
    }

    /** An object that a constraint asks for and reads nothing of is shown by the simple values its class declares, as any
     *  fetch shows it, where legend-engine shows {@code {}} (register: data-quality-missing-value). */
    @Test
    void anObjectReadWholeIsShownByItsOwnValues() {
        over(LaneFloor.backend(), ROWS, rules -> assertEquals(List.of("{\"desk\":null,\"id\":3,\"qty\":7} hasDesk hasLots",
                "{\"desk\":{\"name\":\"\"},\"id\":2,\"qty\":-5} positiveQty named={\"name\":\"\"}",
                "{\"desk\":{\"name\":\"FX\"},\"id\":4,\"qty\":0} positiveQty hasLots"),
                rules.asked("Both", 10)));
    }

    /** An object that holds none that is checked, and a constraint of a class above its own. */
    @Test
    void aConstraintOfAClassAboveIsNamedToo() {
        Map<String, List<List<String>>> rows = new HashMap<>(ROWS);
        rows.put("DESK", List.of(Fixture.cells(1, "FX", "FX", 1), Fixture.cells(4, "Bonds", null, null)));
        over(LaneFloor.backend(), rows, rules -> {
            assertEquals(List.of("{\"code\":null,\"name\":\"Bonds\"} coded"), rules.asked("OfAbove", 10));
            assertEquals("[[coded, 1]]", rules.counted("OfAbove", 0));
        });
    }

    /** Two classes above may each have a constraint of one name, and an object holds both: 2 and 4 break the one, 5 the
     *  other. legend-engine plans no checked fetch of such a class ("Cannot merge implementations"). */
    @Test
    void everyConstraintOfTheNameIsHeld() {
        assertOneName(LaneFloor.backend());
    }

    static void assertOneName(TestBackend backend) {
        over(backend, ROWS, rules -> {
            assertEquals("[[fair, 3]]", rules.counted("OfOneName", 0));
            assertEquals(List.of("{\"id\":2,\"qty\":-5} fair", "{\"id\":4,\"qty\":0} fair", "{\"id\":5,\"qty\":500} fair"),
                    rules.asked("OfOneName", 10));
        });
    }

    /** Every constraint is counted over every object, however many are shown. */
    @Test
    void eachConstraintNamedHasItsCount() {
        over(LaneFloor.backend(), ROWS, rules -> {
            assertEquals("[[positiveQty, 2], [hasDesk, 1]]", rules.counted("Both", 0));
            assertEquals("[[positiveQty, 2], [hasDesk, 1]]", rules.counted("Both", 1));
            assertEquals("[[positiveQty, 1]]", rules.counted("Later", 0));
            assertEquals("[[coded, 0]]", rules.counted("OfAbove", 0));
            // of a list, and of what one object holds
            assertEquals("[[hasLots, 2]]", rules.counted("Lots", 0));
            assertEquals("[[lotsAreSmall, 1]]", rules.counted("SmallLots", 0));
            assertEquals("[[deskIsFx, 1]]", rules.counted("DeskCode", 0));
            // 2 does not say that it is settled, so it does not pass the filter; 3 does
            assertEquals("[[positiveQty, 0], [hasDesk, 1]]", rules.counted("Settled", 0));
        });
    }

    /** Trade 6 has no quantity, which its class requires. legend-engine keeps no object whose constraint it cannot tell, and
     *  breaks its answer off at one that lacks what its class requires (register: data-quality-missing-value). */
    @Test
    void aMissingValueBreaksAConstraintAndStopsNoRun() {
        assertMissing(LaneFloor.backend());
    }

    static void assertMissing(TestBackend backend) {
        Map<String, List<List<String>>> rows = new HashMap<>(ROWS);
        rows.put("TRADE", List.of(Fixture.cells(1, 10, "B1", 1), Fixture.cells(6, null, "B6", 1)));
        over(backend, rows, rules -> {
            assertEquals(List.of("{\"id\":6,\"qty\":null} positiveQty? hasLots worded?"), rules.asked("Quantity", 10));
            assertEquals("[[positiveQty, 1], [hasDesk, 0]]", rules.counted("Both", 0));
        });
    }

    /** Two desks under one key are an error, as they are to a fetch that is not checked, and to legend-engine: never two
     *  answers for the one trade. */
    @Test
    void twoObjectsWhereOneMayBeAreAnError() {
        assertTwice(LaneFloor.backend());
    }

    static void assertTwice(TestBackend backend) {
        Map<String, List<List<String>>> rows = new HashMap<>(ROWS);
        rows.put("DESK", List.of(Fixture.cells(1, "FX", "FX", 1), Fixture.cells(1, "FX2", "FX", 1), Fixture.cells(2, "", "FX", 2)));
        over(backend, MODEL.replace("Table DESK (ID INTEGER PRIMARY KEY,", "Table DESK (ID INTEGER,"), rows, rules -> {
            assertThrows(DataError.class, () -> rules.asked("Quantity", 10));
            assertEquals("[[positiveQty, 2]]", rules.counted("Quantity", 0));
        });
    }

    /** Its query gives every object, as legend-engine's does; and nothing is counted by what is not named. */
    @Test
    void aRuleThatNamesNoConstraintGivesItsObjects() {
        over(LaneFloor.backend(), ROWS, rules -> assertEquals(List.of("{\"id\":1} some.lots", "{\"id\":2} positiveQty"
                + " named.desk", "{\"id\":3} hasDesk hasLots", "{\"id\":4} positiveQty hasLots",
                "{\"id\":5} deskIsFx lotsAreSmall worded"), rules.asked("Nothing", 10)));
        RuleCheck shown = RuleCheck.of(Compiler.compileModel(MODEL + RULES), "q::Nothing", 10, null);
        assertNull(shown.counts());
        assertEquals(List.of(), shown.rules());
        String why = assertThrows(IllegalArgumentException.class, () -> RuleCheck.of(Compiler.compileModel(MODEL + RULES),
                "q::Nothing", 0, null)).getMessage();
        assertTrue(why.contains("names no constraint of 't::Trade'"), why);
    }

    /** Asks a rule for the objects that break it, up to so many, and for its counts. */
    private interface Rules {
        RuleCheck of(String rule, long rows);

        Lean.Result run(RuleCheck check, String query);

        /** Each object as text, in the order of the texts. */
        default List<String> asked(String rule, long rows) {
            RuleCheck check = of(rule, rows);
            return run(check, check.query()).rows().stream().map(r -> said(Json.parseObject((String) r.get(0)))).sorted()
                    .toList();
        }

        default String counted(String rule, long rows) {
            RuleCheck check = of(rule, rows);
            return run(check, check.counts() == null ? check.query() : check.counts()).rows().toString();
        }
    }

    private static void over(TestBackend backend, Map<String, List<List<String>>> rows, Consumer<Rules> then) {
        over(backend, MODEL, rows, then);
    }

    /** {@code then} on a database of its own that holds {@code rows}, by their tables. */
    private static void over(TestBackend backend, String on, Map<String, List<List<String>>> rows, Consumer<Rules> then) {
        String model = on.replace(CONNECTION, backend.connectionBody()) + RULES;
        try (Sessions.Session session = backend.inProcess() ? backend.openSession() : backend.openWorkspaceSession();
                Fixture tables = Fixture.on(session)) {
            tables.seed(Compiler.parseModel(model).elements(), rows);
            then.accept(new Rules() {
                @Override
                public RuleCheck of(String rule, long shown) {
                    return RuleCheck.of(Compiler.compileModel(model), "q::" + rule, shown, null);
                }

                @Override
                public Lean.Result run(RuleCheck check, String query) {
                    return Lean.run(model, query, check.runtime(), session);
                }
            });
        }
    }

    /** An object as text: its value, then the name of each constraint it breaks, {@code ?} after one that cannot be told;
     *  of an object below, with that object where the value shows it and with the way there where it does not. */
    private static String said(Json.Obj object) {
        StringBuilder out = new StringBuilder(text(object.get("value")));
        for (Json.Node n : object.getArr("defects").items()) {
            Json.Obj defect = (Json.Obj) n;
            out.append(' ').append(defect.getString("id")).append(defect.getString("message").startsWith("Unable to evaluate")
                    ? "?" : "");
            Json.Node at = object.get("value");
            List<String> way = new ArrayList<>();
            for (Json.Node p : defect.getArr("path").items()) {
                way.add(((Json.Obj) p).getString("propertyName"));
                at = at instanceof Json.Obj o && o.has(way.getLast()) ? o.get(way.getLast()) : null;
                if (at instanceof Json.Arr list) {
                    at = list.items().get((int) ((Json.Num) ((Json.Obj) p).get("index")).longValue());
                }
            }
            out.append(way.isEmpty() ? "" : at == null ? "." + String.join(".", way) : "=" + text(at));
        }
        return out.toString();
    }

    /** JSON with an object's names, and a list's elements, in the order of their texts: a database keeps either as it will. */
    private static String text(Json.Node n) {
        return switch (n) {
            case Json.Obj o -> new TreeMap<>(o.fields()).entrySet().stream().map(f -> Json.toCompact(f.getKey()) + ":"
                    + text(f.getValue())).collect(Collectors.joining(",", "{", "}"));
            case Json.Arr a -> a.items().stream().map(DataQualityClassRuleRunTest::text).sorted().collect(Collectors.joining(
                    ",", "[", "]"));
            default -> Json.toCompact(n);
        };
    }
}
