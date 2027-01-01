// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.compiler.spec.edition.Edition;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A view whose columns aggregate: each of its rows is of a group, and a column worked out from an aggregate is worked
 *  out from the group's. The answers are legend-engine 4.145.0's; of what is refused by name, it answers an aggregate
 *  of two columns alone. */
class ViewOfGroupsTest extends AbstractDatabaseTest {

    private static final String MODEL = """
            ###Pure
            Class t::P { k: Integer[0..1]; a: Integer[0..1]; }
            ###Relational
            Database t::DB
            (
              Table T (ID INTEGER PRIMARY KEY, N VARCHAR(20), K INTEGER, Q DOUBLE, X INTEGER, FK INTEGER)
              Table F (ID INTEGER PRIMARY KEY, K INTEGER)
              Join TF(T.FK = F.ID)
              Filter FT(T.K > 1)
              View V (~groupBy(T.K) K: T.K PRIMARY KEY, A: max(T.X))
            )
            ###Mapping
            Mapping t::M
            (
              *t::P: Relational { ~mainTable [t::DB]V  a: [t::DB]V.A }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        try (Fixture f = Fixture.on(connection)) {
            f.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of(
                    "T", List.of(
                            List.of("1", "a", "1", "1.5", "10", "1"),
                            List.of("2", "b", "1", "2.5", "10", "2"),
                            List.of("3", "c", "2", "3.5", "30", "1"),
                            List.of("4", "d", "2", "4.5", "31", "2"),
                            List.of("5", "a", "3", "5.5", "50", "2")),
                    "F", List.of(List.of("1", "100"), List.of("2", "200"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    private static String model(String view) {
        return MODEL.replace("~groupBy(T.K) K: T.K PRIMARY KEY, A: max(T.X)", view);
    }

    /** The rows {@code query} answers on {@code model}, in no order. */
    private String rows(String model, String query) {
        return Lean.run(model, query, "t::RT", connection).rows().stream().map(String::valueOf).sorted().toList()
                .toString();
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '"', value = {
        "plus(max(T.Q), 1)                                     ; [[1, 3.5], [2, 5.5], [3, 6.5]]",
        "joinStrings(T.N, ',')                                 ; [[1, a,b], [2, c,d], [3, a]]",
        "divide(sum(T.Q), count(T.Q))                          ; [[1, 2.0], [2, 4.0], [3, 5.5]]",
        "case(greaterThan(count(T.ID), 1), T.K, 0)             ; [[1, 1], [2, 2], [3, 0]]",
        "case(equal(max(T.N), 'a'), 'x', 'y')                  ; [[1, y], [2, y], [3, x]]",
        "concat(max(T.N), '-', T.K)                            ; [[1, b-1], [2, d-2], [3, a-3]]",
        "plus(max(@TF | F.K), 1)                               ; [[1, 201], [2, 201], [3, 201]]",
        "plus(sum(case(equal(T.N, 'a'), T.X, 0)), 1)           ; [[1, 11], [2, 1], [3, 51]]",
        "coalesce(max(T.X), 0)                                 ; [[1, 10], [2, 31], [3, 50]]",
        "plus(max(T.X), max(T.X))                              ; [[1, 20], [2, 62], [3, 100]]",
        "plus(max(T.X), min(T.X))                              ; [[1, 20], [2, 61], [3, 100]]",
        "(max(T.X))                                            ; [[1, 10], [2, 31], [3, 50]]",
        "toOne(max(T.X))                                       ; [[1, 10], [2, 31], [3, 50]]",
        "count(distinct(T.X))                                  ; [[1, 1], [2, 2], [3, 1]]",
        "plus(count(distinct(T.X)), 1)                         ; [[1, 2], [2, 3], [3, 2]]",
    })
    void aColumnWorkedOutFromAnAggregate(String column, String rows) {
        String model = model("~groupBy(T.K) K: T.K PRIMARY KEY, A: " + column);
        assertEquals(List.of(), com.legend.Compiler.compileFailures(model.replaceAll("(?s)###Mapping.*", ""),
                Edition.LITE), column);
        assertEquals(rows, rows(model, "|#>{t::DB.V}#->select(~[K, A])"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '"', value = {
        "A: max(T.X)                                                   ; [[50]]",
        "A: plus(max(T.X), 1), K: min(T.K)                             ; [[51]]",
        "A: joinStrings(T.N, ''), K: 'x'                               ; [[abcda]]",
        "~filter FT A: max(T.X), K: sqlNull()                          ; [[50]]",
        "~filter FT ~groupBy(T.K) K: T.K, A: plus(max(T.X), 1)         ; [[32], [51]]",
        "~groupBy(T.K) ~distinct A: plus(count(T.X), 1), B: max(T.Q)   ; [[2], [3], [3]]",
        "~groupBy(T.K) A: plus(max(T.X), 1), K: T.K, B: max(T.Q)       ; [[11], [32], [51]]",
        "~groupBy(T.K) a0: max(T.X), k0: min(T.X), A: plus(sum(T.X),1) ; [[21], [51], [62]]",
        "~groupBy(T.K) K: T.K, A1: max(T.X), A: plus(min(T.X), 1)      ; [[11], [31], [51]]",
        "A1: max(T.X), A: plus(min(T.X), 1)                            ; [[11]]",
    })
    void aRowIsTheWholeTablesWithoutKeysAndTheViewsColumnsAreItsOwn(String view, String rows) {
        assertEquals(rows, rows(model(view), "|#>{t::DB.V}#->select(~A)"));
    }

    @Test
    void aKeyTheViewDoesNotShowIsNamedLikeNoneOfItsColumns() {
        assertEquals("[[10], [31], [50]]", rows(model("~groupBy(T.K) ~distinct K0: max(T.X), A: count(T.X)"),
                "|#>{t::DB.V}#->select(~K0)"));
    }

    @Test
    void aSetOverTheView() {
        String model = model("~groupBy(T.K) K: T.K PRIMARY KEY, A: plus(max(T.X), 1)")
                .replace("a: [t::DB]V.A", "k: [t::DB]V.K, a: [t::DB]V.A");
        assertEquals("[[1, 11], [2, 32], [3, 51]]",
                rows(model, "|t::P.all()->project(~[k: x|$x.k, a: x|$x.a])->from(t::M, t::RT)"));
    }

    @Test
    void aViewOfTheView() {
        String model = model("~groupBy(T.K) K: T.K PRIMARY KEY, A: plus(max(T.X), 1)").replace("max(T.X), 1))\n",
                "max(T.X), 1))\n  View W (~groupBy(V.K) K: V.K, A: plus(sum(V.A), 1))\n");
        assertEquals("[[1, 12], [2, 33], [3, 52]]", rows(model, "|#>{t::DB.W}#->select(~[K, A])"));
    }

    @Test
    void aGroupedSetCountsTheDistinctValues() {
        String model = MODEL.replace("~mainTable [t::DB]V  a: [t::DB]V.A",
                "~groupBy([t::DB]T.K) ~mainTable [t::DB]T  k: [t::DB]T.K, a: count(distinct([t::DB]T.X))");
        assertEquals("[[1, 1], [2, 2], [3, 1]]",
                rows(model, "|t::P.all()->project(~[k: x|$x.k, a: x|$x.a])->from(t::M, t::RT)"));
    }

    @Test
    void aKeyNoLineOfAGroupedSetReadsIsNamedLikeNoneOfItsProperties() {
        String model = MODEL.replace("k: Integer[0..1]", "k0: Integer[0..1]")
                .replace("~mainTable [t::DB]V  a: [t::DB]V.A", "~groupBy(plus([t::DB]T.K, 0)) ~mainTable [t::DB]T"
                        + "  k0: min([t::DB]T.X), a: max([t::DB]T.X)");
        assertEquals("[[10, 10], [30, 31], [50, 50]]",
                rows(model, "|t::P.all()->project(~[k: x|$x.k0, a: x|$x.a])->from(t::M, t::RT)"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '"', value = {
        "K: T.ID PRIMARY KEY, A: max(T.X)                             ; reads a row's value where the view's rows are",
        "~groupBy(T.K) K: T.K PRIMARY KEY, A: plus(T.X, max(T.X))     ; reads a row's value where the view's rows are",
        "~groupBy(T.K) K: T.K PRIMARY KEY, A: max(sum(T.X))           ; aggregates an aggregate",
        "~groupBy(T.K) K: T.K PRIMARY KEY, A: distinct(T.X)           ; is the distinct values of a group",
        "~groupBy(T.K) K: T.K PRIMARY KEY, A: corr(T.X, T.Q)          ; aggregates two columns together",
    })
    void whatAGroupHasNoOneValueOfIsRefusedAtTheQueryAlone(String view, String why) {
        String model = model(view);
        assertEquals(List.of(), com.legend.Compiler.compileFailures(model, Edition.LITE), view);
        RuntimeException refused = assertThrows(RuntimeException.class,
                () -> rows(model, "|t::P.all()->project(~[a: x|$x.a])->from(t::M, t::RT)"));
        assertTrue(String.valueOf(refused.getMessage()).contains(why), refused::toString);
    }
}
