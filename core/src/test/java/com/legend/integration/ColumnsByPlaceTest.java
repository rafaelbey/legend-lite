// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Two stored tables put together, whose columns SQL matches by their place, are matched as the model says them: in whatever
 *  order each table keeps them, and whatever else it has. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ColumnsByPlaceTest {

    private static final String MODEL = """
            ###Relational
            Database store::DB
            (
                Table ONE (ID INTEGER PRIMARY KEY, N INTEGER, X DECIMAL(38,2))
                Table OTHER (ID INTEGER PRIMARY KEY, N INTEGER, X DECIMAL(10,4))
                Table THIRD (ID INTEGER PRIMARY KEY, N INTEGER, X DECIMAL(10,4))
            )

            ###Connection
            RelationalDatabaseConnection store::Conn { store: store::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }

            ###Runtime
            Runtime store::RT { mappings: []; connections: [ store::DB: [ environment: store::Conn ] ]; }
            """;

    /** The tables as their database keeps them. */
    private static final String KEPT = """
            ###Relational
            Database store::Kept
            (
                Table ONE (X DECIMAL(38,2), MORE INTEGER, ID INTEGER, N INTEGER)
                Table OTHER (ID INTEGER, X DECIMAL(10,4), N INTEGER)
                Table THIRD (N INTEGER, ID INTEGER, X DECIMAL(10,4))
            )
            """;

    private static final String BOTH = "|#>{store::DB.ONE}#->concatenate(#>{store::DB.OTHER}#)";

    private static final String SUMMED = "->groupBy(~[], ~[x: r|$r.X : v|$v->sum(), n: r|$r.N : v|$v->sum()])";

    private static final String MADE = "|#>{store::DB.ONE}#->extend(~n: r|$r.ID)->concatenate(#>{store::DB.OTHER}#->extend(~n: r|$r.ID))";

    private static final String RENAMED = "|#>{store::DB.ONE}#->rename(~N, ~x)->concatenate(#>{store::DB.OTHER}#->rename(~N, ~x))";

    private static final String JOINED = "|" + joined("OTHER") + "->concatenate(" + joined("THIRD") + ")";

    /** A table put together with itself. */
    private static final String TWICE = "|#>{store::DB.ONE}#->concatenate(#>{store::DB.ONE}#)";

    static final Map<String, List<List<String>>> PUT_TOGETHER = Map.ofEntries(
            Map.entry(BOTH, List.of(List.of("1", "100", "1.5"), List.of("1", "100", "1.5"), List.of("2", "200", "2.2525"))),
            Map.entry(BOTH + SUMMED, List.of(List.of("5.2525", "400"))),
            Map.entry(BOTH + "->sort(~ID->descending())->select(~[X, N, ID])", List.of(List.of("2.2525", "200", "2"),
                    List.of("1.5", "100", "1"), List.of("1.5", "100", "1"))),
            Map.entry(BOTH + "->filter(r|$r.X > 2D)->select(~[ID, X])", List.of(List.of("2", "2.2525"))),
            Map.entry(BOTH + "->extend(~more: r|$r.ID->toOne() + 1)"
                    + "->groupBy(~[], ~[m: r|$r.more : v|$v->max(), n: r|$r.N : v|$v->max()])", List.of(List.of("3", "200"))),
            Map.entry(BOTH + "->groupBy(~[], ~[c: r|$r.ID : v|$v->count()])", List.of(List.of("3"))),
            Map.entry(BOTH + "->distinct()->groupBy(~[], ~[x: r|$r.X : v|$v->sum()])", List.of(List.of("3.7525"))),
            Map.entry("|#>{store::DB.ONE}#->select(~[N, X])->concatenate(#>{store::DB.OTHER}#->select(~[N, X]))" + SUMMED,
                    List.of(List.of("5.2525", "400"))),
            Map.entry(BOTH + "->concatenate(#>{store::DB.OTHER}#->filter(r|$r.ID > 1))"
                    + "->groupBy(~[], ~[n: r|$r.N : v|$v->sum()])", List.of(List.of("600"))),
            Map.entry(TWICE + SUMMED, List.of(List.of("6", "400"))),
            Map.entry(TWICE + "->distinct()" + SUMMED, List.of(List.of("1.5", "100"))),
            Map.entry(TWICE + "->filter(r|$r.N > 1)->concatenate(#>{store::DB.OTHER}#)" + SUMMED,
                    List.of(List.of("8.2525", "600"))));

    /** Of columns whose names differ only in case, each beside its own: a column made next to the table's, and one renamed. */
    static final Map<String, List<List<String>>> NAMES_APART_IN_CASE = Map.ofEntries(
            Map.entry(MADE, List.of(List.of("1", "100", "1.5", "1"), List.of("1", "100", "1.5", "1"), List.of("2", "200", "2.2525", "2"))),
            Map.entry(MADE + "->filter(r|$r.n > 1)->select(~[n, N, X])", List.of(List.of("2", "200", "2.2525"))),
            Map.entry(MADE + "->distinct()->groupBy(~[], ~[a: r|$r.n : v|$v->sum(), b: r|$r.N : v|$v->sum()])",
                    List.of(List.of("3", "300"))),
            Map.entry(MADE + "->concatenate(#>{store::DB.THIRD}#->extend(~n: r|$r.ID))->groupBy(~[N], ~[n: r|$r.n : v|$v->sum()])"
                    + "->sort(~n->descending())->filter(r|$r.n > 2)", List.of(List.of("300", "3"))),
            Map.entry(RENAMED, List.of(List.of("1", "100", "1.5"), List.of("1", "100", "1.5"), List.of("2", "200", "2.2525"))),
            Map.entry(RENAMED + "->groupBy(~[], ~[X: r|$r.X : v|$v->sum(), x: r|$r.x : v|$v->sum()])", List.of(List.of("5.2525", "400"))),
            Map.entry(RENAMED + "->limit(9)->filter(r|$r.x > 100)->select(~[X, x])", List.of(List.of("2.2525", "200"))),
            Map.entry(JOINED, List.of(List.of("2", "200", "2.2525", "2", "2.2525"), List.of("3", "300", "3.5", "3", "3.5"))),
            Map.entry(JOINED + "->filter(r|$r.n > 3D)->select(~[n, N])", List.of(List.of("3.5", "300"))));

    /** Rows found from the ones before them. */
    static final Map<String, List<List<String>>> FOUND = Map.of("|#>{store::DB.OTHER}#->meta::legend::lite::recurse(r|$r"
            + "->filter(x|$x.ID < 4)->extend(~NEXT: x|$x.ID->toOne() + 1)->select(~[NEXT, N, X])->rename(~NEXT, ~ID))" + SUMMED,
            List.of(List.of("6.7575", "600")));

    /** A table beside its own prices, which are called as its numbers but for the case. */
    private static String joined(String table) {
        return "#>{store::DB." + table + "}#->join(#>{store::DB." + table + "}#->select(~[ID, X])->rename(~ID, ~K)->rename(~X, ~n), "
                + "JoinKind.INNER, {a, b|$a.ID == $b.K})";
    }

    @Test
    void twoTablesArePutTogether() {
        assertAnswers(LaneFloor.backend(), PUT_TOGETHER);
    }

    @Test
    void namesThatDifferInCaseMeetTheirOwn() {
        assertAnswers(LaneFloor.backend(), NAMES_APART_IN_CASE);
    }

    @Test
    void twoPivotsArePutTogether() {
        String pivoted = "->pivot(~ID, [2, 3], ~c: r|$r.ID : v|$v->count())";
        assertAnswers(LaneFloor.backend(), Map.of("|#>{store::DB.OTHER}#" + pivoted + "->concatenate(#>{store::DB.THIRD}#"
                + pivoted + ")" + SUMMED, List.of(List.of("5.7525", "500"))));
    }

    @Test
    void rowsAreFoundFromTheOnesBeforeThem() {
        assertAnswers(LaneFloor.backend(), FOUND);
    }

    static void assertAnswers(TestBackend backend, Map<String, List<List<String>>> asked) {
        String model = MODEL.replace("type: DuckDB; specification: DuckDB { path: ''; }; auth: Test;", backend.connectionBody());
        try (Sessions.Session session = backend.openSession(); Fixture tables = Fixture.on(session)) {
            tables.seed(Compiler.parseModel(KEPT).elements(), Map.of("ONE", List.of(Fixture.cells("1.50", 7, 1, 100), Fixture
                    .cells("1.50", 8, 1, 100)), "OTHER", List.of(Fixture.cells(2, "2.2525", 200)), "THIRD", List.of(
                            Fixture.cells(300, 3, "3.5"))));
            asked.forEach((query, rows) -> assertEquals(rows, Lean.run(model, query, "store::RT", session).rows().stream()
                    .map(r -> r.stream().map(ColumnsByPlaceTest::plain).toList()).toList(), query));
        }
    }

    private static String plain(Object number) {
        return new BigDecimal(String.valueOf(number)).stripTrailingZeros().toPlainString();
    }
}
