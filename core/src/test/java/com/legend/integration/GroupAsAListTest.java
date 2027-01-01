// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** An aggregate whose reduce reads its group as a list, which no aggregate of the database computes: the last, the
 *  sorted's first, the sum of those a filter keeps. The answers are Pure's, over the group's values, the absent ones
 *  left out. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class GroupAsAListTest {

    private static final String MODEL = """
            ###Pure
            Class model::Reading { site: String[1]; value: Integer[0..1]; }

            ###Relational
            Database store::DB ( Table READING (ID INTEGER PRIMARY KEY, SITE VARCHAR(10), VALUE INTEGER) )

            ###Mapping
            Mapping model::Readings
            (
                model::Reading: Relational
                {
                    site: [store::DB] READING.SITE,
                    value: [store::DB] READING.VALUE
                }
            )

            ###Connection
            RelationalDatabaseConnection store::Connection
            {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }

            ###Runtime
            Runtime test::RT { mappings: [ model::Readings ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            """;

    private static final String ROWS = "model::Reading.all()->project(~[s: x|$x.site, v: x|$x.value])";

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture stmt = Fixture.on(connection)) {
            stmt.seed(Compiler.parseModel(MODEL).elements(), Map.of("READING", List.of(
                    Fixture.cells(1, "a", 1), Fixture.cells(2, "a", 3), Fixture.cells(3, "a", null),
                    Fixture.cells(4, "b", 5), Fixture.cells(5, "c", null),
                    Fixture.cells(6, "d", 4), Fixture.cells(7, "d", 2), Fixture.cells(8, "d", 4))));
        }
    }

    @AfterEach
    void tearDown() {
        connection.close();
    }

    private String rows(String query) {
        return Lean.run(MODEL, "|" + query, "test::RT", connection).rows().stream().map(String::valueOf).sorted()
                .toList().toString();
    }

    private static final List<List<String>> REDUCES = List.of(
            List.of("$y->sort()->first()", "[[a, 1], [b, 5], [c, null], [d, 2]]"),
            List.of("$y->sort()->last()", "[[a, 3], [b, 5], [c, null], [d, 4]]"),
            List.of("$y->filter(v|$v > 2)->last()", "[[a, 3], [b, 5], [c, null], [d, 4]]"),
            List.of("$y->filter(v|$v > 2)->sum()", "[[a, 3], [b, 5], [c, 0], [d, 8]]"),
            List.of("$y->filter(v|$v > 2)->size()", "[[a, 1], [b, 1], [c, 0], [d, 2]]"),
            List.of("$y->map(v|$v * 2)->max()", "[[a, 6], [b, 10], [c, null], [d, 8]]"),
            List.of("$y->contains(3)", "[[a, true], [b, false], [c, false], [d, false]]"),
            List.of("$y->isEmpty()", "[[a, false], [b, false], [c, true], [d, false]]"),
            List.of("$y->exists(v|$v > 4)", "[[a, false], [b, true], [c, false], [d, false]]"),
            List.of("$y->forAll(v|$v > 2)", "[[a, false], [b, true], [c, true], [d, false]]"),
            List.of("$y->fold({v, t|$v + $t}, 0)", "[[a, 4], [b, 5], [c, 0], [d, 10]]"),
            List.of("$y->sort()->map(v|$v->toString())->joinStrings('-')", "[[a, 1-3], [b, 5], [c, ], [d, 2-4-4]]"),
            List.of("if($y->isEmpty(), |0, |$y->sort()->last()->toOne() - $y->min()->toOne())",
                    "[[a, 2], [b, 0], [c, 0], [d, 2]]"));

    @Test
    void aReduceReadsItsGroupAsAList() {
        for (List<String> reduce : REDUCES) {
            assertEquals(reduce.get(1), rows(ROWS + "->groupBy(~[s], ~[r: x|$x.v : y|" + reduce.get(0) + "])"),
                    reduce.get(0));
            assertEquals(reduce.get(1), rows("model::Reading.all()->groupBy([x|$x.site], [agg(x|$x.value, y|"
                    + reduce.get(0) + ")], ['s', 'r'])"), reduce.get(0));
        }
    }

    @Test
    void besideTheDatabasesOwnAggregates() {
        assertEquals("[[a, 4, 3, 2], [b, 5, 5, 0], [c, null, null, 0], [d, 10, 4, 1]]", rows(ROWS
                + "->groupBy(~[s], ~[t: x|$x.v : y|$y->sum(), l: x|$x.v : y|$y->sort()->last(),"
                + " n: x|$x.v : y|$y->filter(v|$v < 4)->size()])"));
        assertEquals("[[b, 5], [d, 4]]", rows(ROWS
                + "->groupBy(~[s], ~[r: x|$x.v : y|$y->sort()->last()])->filter(g|$g.r->toOne() > 3)"));
        assertEquals("[[5, 1]]", rows(ROWS
                + "->aggregate(~[r: x|$x.v : y|$y->sort()->last(), n: x|$x.s : y|$y->filter(s|$s == 'b')->size()])"));
    }

    @Test
    void aWindowIsReadAsAList() {
        assertEquals("[[a, 1, 1], [a, 3, 1], [a, null, 1], [b, 5, 1], [c, null, 0], [d, 2, 2], [d, 4, 2], [d, 4, 2]]",
                rows(ROWS + "->extend(over(~s), ~[r: {p,w,r|$r.v} : y|$y->filter(v|$v > 2)->size()])"));
        assertEquals("[[a, 1, 1], [a, 3, 3], [a, null, 3], [b, 5, 5], [c, null, null], [d, 2, 2], [d, 4, 4], [d, 4, 4]]",
                rows(ROWS + "->extend(over(~s, ~v->ascending()), ~[r: {p,w,r|$r.v} : y|$y->sort()->last()])"));
        assertEquals("[[a, 1, 5], [a, 3, 5], [a, null, 5], [b, 5, 5], [c, null, 5], [d, 2, 5], [d, 4, 5], [d, 4, 5]]",
                rows(ROWS + "->extend(~[r: x|$x.v : y|$y->sort()->last()])"));
    }

    @Test
    void theOneValueOfAGroup() {
        String one = ROWS + "->filter(x|$x.s == 'b')";
        assertEquals("[[b, 5]]", rows(one + "->groupBy(~[s], ~[r: x|$x.v : y|$y->toOne()])"));
        assertEquals("[[b, 6]]", rows(one + "->groupBy(~[s], ~[r: x|$x.v : y|$y->toOne() + 1])"));
        assertEquals("[[b, 5]]", rows("model::Reading.all()->filter(x|$x.site == 'b')"
                + "->groupBy([x|$x.site], [agg(x|$x.value, y|$y->toOne())], ['s', 'r'])"));
        assertEquals("[[b, 5, 5]]", rows(one + "->extend(over(~s), ~[r: {p,w,r|$r.v} : y|$y->toOne()])"));
        assertEquals("[[b, 5]]", rows("model::Reading.all()->filter(x|$x.site == 'b')"
                + "->project(~[s: x|$x.site, r: x|if($x.site == 'a', |[1, 2], |$x.value)->toOne()])"));
        String many = "Cannot cast a collection of size <computed> to multiplicity [1]";
        assertRefused(ROWS + "->filter(x|$x.s == 'd')->groupBy(~[s], ~[r: x|$x.v : y|$y->toOne()])", many);
        assertRefused(ROWS + "->filter(x|$x.s == 'c')->groupBy(~[s], ~[r: x|$x.v : y|$y->toOne()])", many);
        assertRefused("model::Reading.all()->filter(x|$x.site == 'a')"
                + "->project(~[s: x|$x.site, r: x|if($x.site == 'a', |[1, 2], |$x.value)->toOne()])", many);
    }

    @Test
    void atLeastOneValueOfAGroup() {
        assertEquals("[[a, 2], [b, 1], [d, 3]]", rows(ROWS
                + "->filter(x|$x.s != 'c')->groupBy(~[s], ~[r: x|$x.v : y|$y->toOneMany()->size()])"));
        for (String none : List.of("$y->toOneMany()->size()", "$y->sort()->toOneMany()->first()",
                "$y->filter(v|$v > 0)->toOneMany()->size()")) {
            assertRefused(ROWS + "->groupBy(~[s], ~[r: x|$x.v : y|" + none + "])",
                    "Cannot cast a collection of size <computed> to multiplicity [1..*]");
        }
    }

    @Test
    void aGroupsRowsReadAsAListAreRefused() {
        assertRefused(ROWS + "->groupBy(~[s], ~[r: x|$x : y|$y->filter(z|$z.v > 2)->size()])",
                "aggregate 'r' reads its group's rows as a list, which is not supported yet: aggregate one of their columns");
    }

    @Test
    void aListReadInAPivotOrAReduceIsRefused() {
        String refusal = "reads its group as a list, which is not supported here yet: write it as a column of groupBy,"
                + " aggregate or extend";
        assertRefused(ROWS + "->pivot(~[s], ~[r: x|$x.v : y|$y->sort()->last()])", refusal);
        assertRefused(ROWS + "->extend(over(~s), ~[r: {p,w,r|$p->reduce($w, $r, {z|$z.v}, {y|$y->sort()->last()})}])",
                refusal);
    }

    private void assertRefused(String query, String refusal) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> rows(query));
        assertTrue(String.valueOf(e.getMessage()).contains(refusal), query + ": " + e.getMessage());
    }
}
