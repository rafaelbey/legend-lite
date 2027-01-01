// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.edge;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.exec.Sessions;
import com.legend.testbackend.StorelessRuntime;
import com.legend.testing.EdgeDoors;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A platform function called under a platform package that is not its own: legend-engine's edition finds it by its last
 *  name, as legend-engine does; lite's and legend-pure's refuse the path, as legend-pure does. */
class PlatformPathEditionTest {

    /** Platform functions, each with a platform package that is not its own. */
    private static final Map<String, String> OTHERS = Map.ofEntries(Map.entry("abs", "string"),
            Map.entry("ascending", "collection"), Map.entry("descending", "string"), Map.entry("over", "collection"),
            Map.entry("add", "string"), Map.entry("compare", "math"), Map.entry("sum", "string"), Map.entry("map", "math"),
            Map.entry("if", "math"), Map.entry("pair", "math"), Map.entry("agg", "string"), Map.entry("col", "string"));

    /** {@code code} with each of its calls of {@link #OTHERS} under the package that is not the function's own. */
    private static String elsewhere(String code) {
        return Pattern.compile("\\b(" + String.join("|", OTHERS.keySet()) + ")\\(").matcher(code)
                .replaceAll(m -> "meta::pure::functions::" + OTHERS.get(m.group(1)) + "::" + m.group(1) + "(");
    }

    /** A call in each kind of body a model holds. */
    private static final String MODEL = """
            ###Pure
            Class t::Lot { size: Integer[1]; worth() { $this.size->abs() + 1 }: Integer[1]; }
            Class t::Held { lot: t::Lot[1] = ^t::Lot(size = -3->abs()); id: Integer[1]; }
            Class t::Bounded [ positive: $this.size->abs() == $this.size ] { size: Integer[1]; }
            function t::bySize(): Integer[*] { [3, 1, 2]->sort({a: Integer[1], b: Integer[1]|$a->compare($b)}) }
            ###Mapping
            Mapping t::Copies ( *t::Lot: Pure { ~src t::Bounded size: $src.size->abs() } )
            """;

    private static final String ROWS = "#TDS\n g, v\n 1, -3\n 1, 5\n 2, 4\n#";

    private static String answer(Lean.Door door, String query) {
        return answer(door, "", query);
    }

    private static String answer(Lean.Door door, String model, String query) {
        var backend = LaneFloor.backend();
        try (Sessions.Session on = backend.openSession(door.opens())) {
            return Lean.runAt(StorelessRuntime.with(model, backend.type()), query, StorelessRuntime.RUNTIME, on, door).rows()
                    .toString();
        }
    }

    private static void refused(Lean.Door door, String query, String path) {
        RuntimeException refusal = assertThrows(RuntimeException.class, () -> answer(door, query), query);
        assertTrue(refusal.getMessage().contains("'" + path + "'"), refusal.getMessage());
    }

    @Test
    @DisplayName("a function, and a form of the language, under another platform package")
    void underAnotherPackage() {
        for (var asked : Map.of(
                "|meta::pure::functions::string::abs(-1)", "meta::pure::functions::string::abs",
                "|[1, 2]->meta::pure::functions::math::map(x|$x + 1)", "meta::pure::functions::math::map").entrySet()) {
            String own = asked.getKey().replace("string::abs", "math::abs").replace("math::map", "collection::map");
            assertEquals(answer(EdgeDoors.ENGINE, own), answer(EdgeDoors.ENGINE, asked.getKey()), asked.getKey());
            refused(Lean.Door.LITE, asked.getKey(), asked.getValue());
            refused(EdgeDoors.PURE, asked.getKey(), asked.getValue());
        }
    }

    @Test
    @DisplayName("a call where a checker reads its name before it is typed, and one in each kind of body")
    void whereverItStands() {
        for (String query : List.of("|" + ROWS + "->sort(~v->ascending())", "|" + ROWS + "->sort(~v->descending())",
                "|" + ROWS + "->sort([~g->descending(), ~v->ascending()])",
                "|" + ROWS + "->extend(over(~g), ~a: {p, w, r|$r.v}: y|$y->sum())->sort(~v->ascending())",
                "|" + ROWS + "->groupBy(~g, ~t: r|$r.v: y|$y->sum())->sort(~g->ascending())",
                "|[1, 2]->fold({x, y|$y->add($x)}, [0])",
                "|[1, 2]->map(x|if($x == 1, |pair($x->abs(), 'a'), |pair(0, 'b')).first)",
                "|^t::Lot(size = -3).worth()", "|t::bySize()", "|^t::Held(id = 2).lot.size", "|^t::Bounded(size = 3).size")) {
            assertEquals(answer(EdgeDoors.ENGINE, MODEL, query),
                    answer(EdgeDoors.ENGINE, elsewhere(MODEL), elsewhere(query)), query);
        }
        assertEquals("[]", failures(MODEL, Edition.ENGINE));
        assertEquals("[]", failures(elsewhere(MODEL), Edition.ENGINE));
    }

    @Test
    @DisplayName("a legacy TDS function's call: a column of a project and of an extend, and a groupBy's aggregate")
    void aLegacyColumn() {
        String table = "|" + ROWS + "->project([col(r: TDSRow[1]|$r.getInteger('v'), 'n')])";
        for (String query : List.of(table, table + "->extend([col(r: TDSRow[1]|$r.getInteger('n') + 1, 'z')])",
                "|" + ROWS + "->groupBy(['g'], agg('s', r|$r.getInteger('v'), y|$y->sum()))")) {
            assertEquals(answer(EdgeDoors.ENGINE, query), answer(EdgeDoors.ENGINE, elsewhere(query)), query);
        }
    }

    private static final String VIEWS = """
            ###Pure
            Class t::Trade { book: Integer[1]; notional: Float[1]; }
            ###Relational
            Database t::DB ( Table TRADE ( ID INTEGER PRIMARY KEY, BOOK INTEGER, NOTIONAL FLOAT )
               Table BY_BOOK ( BOOK INTEGER PRIMARY KEY, NOTIONAL FLOAT ) )
            ###Mapping
            Mapping t::M ( *t::Trade: AggregationAware { Views: [ (
                  ~modelOperation: { ~canAggregate true, ~groupByFunctions ( $this.book ),
                     ~aggregateValues ( ( ~mapFn: $this.notional, ~aggregateFn: $mapped->sum() ) ) },
                  ~aggregateMapping: Relational { ~mainTable [t::DB]BY_BOOK book: [t::DB]BY_BOOK.BOOK,
                     notional: [t::DB]BY_BOOK.NOTIONAL } ) ],
               ~mainMapping: Relational { ~mainTable [t::DB]TRADE book: [t::DB]TRADE.BOOK, notional: [t::DB]TRADE.NOTIONAL } } )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::R { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    @Test
    @DisplayName("an aggregation-aware mapping's functions, which its routing types for itself")
    void anAggregateViewsFunctions() {
        String query = "|t::Trade.all()->groupBy([t|$t.book], [agg(t|$t.notional, y|$y->sum())], ['b', 'n'])";
        String sql = sql(VIEWS, query);
        assertTrue(sql.contains("BY_BOOK"), sql);
        assertEquals(sql, sql(elsewhere(VIEWS), elsewhere(query)));
    }

    private static String sql(String model, String query) {
        return Compiler.query(Compiler.compileModel(model), query).inEdition(Edition.ENGINE).plan("t::R").sql();
    }

    private static String failures(String model, Edition edition) {
        return Compiler.compileFailures(model, edition).toString();
    }

    @Test
    @DisplayName("lite's and legend-pure's editions refuse such a call by its path wherever it stands")
    void refusedWhereverItStands() {
        for (Lean.Door door : List.of(Lean.Door.LITE, EdgeDoors.PURE)) {
            refused(door, elsewhere("|" + ROWS + "->sort(~v->ascending())"), "meta::pure::functions::collection::ascending");
            refused(door, elsewhere("|" + ROWS + "->extend(over(~g), ~a: {p, w, r|$r.v}: y|$y->sum())"),
                    "meta::pure::functions::collection::over");
        }
        for (Edition edition : List.of(Edition.LITE, Edition.PURE)) {
            String failures = failures(elsewhere(MODEL), edition);
            for (String path : List.of("string::abs", "math::compare")) {
                assertTrue(failures.contains("'meta::pure::functions::" + path + "'"), edition + failures);
            }
        }
    }

    @Test
    @DisplayName("a function legend-engine has at the path and lite does not carry is refused, never another of its name")
    void aFunctionLiteLacks() {
        // the JSON format's fromJson; lite carries the Variant's, meta::pure::functions::variant::convert::fromJson
        String path = "meta::external::format::json::functions::fromJson";
        for (Lean.Door door : List.of(Lean.Door.LITE, EdgeDoors.PURE, EdgeDoors.ENGINE)) {
            refused(door, "|" + path + "('1')", path);
        }
    }

    @Test
    @DisplayName("a package that holds no platform function, or a name none has, is refused in every edition")
    void refusedEverywhere() {
        for (String path : List.of("my::pkg::abs", "meta::pure::functions::nowhere::abs",
                "meta::pure::functions::string::nosuch")) {
            for (Lean.Door door : List.of(Lean.Door.LITE, EdgeDoors.PURE, EdgeDoors.ENGINE)) {
                refused(door, "|" + path + "(-1)", path);
            }
        }
    }
}
