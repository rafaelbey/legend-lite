// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testbackend.StorelessRuntime;
import com.legend.testcases.PlanCases;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A reduce that computes with its reducers: {@code y|$y->sum() + 1}, {@code y|$y->isEmpty()}. */
@ExtendWith(LaneFloor.class)
class AggregateUnderAScalarIntegrationTest {

    private static final String ROWS = "|#TDS\n  s:String, v:Integer\n  A, 1\n  A, 4\n  B, null\n  C, 7\n#";

    @Test
    @DisplayName("arithmetic over reducers, plus among it")
    void arithmetic() {
        for (var asked : List.of(List.of("$y->sum() + 1", "[[A, 6], [B, null], [C, 8]]"),
                List.of("1 + $y->count()", "[[A, 3], [B, 1], [C, 2]]"),
                List.of("$y->max()->toOne() - $y->min()->toOne() + 1", "[[A, 4], [B, null], [C, 1]]"),
                List.of("$y->sum() - $y->min()->toOne()", "[[A, 4], [B, null], [C, 0]]"),
                List.of("$y->sum() * 2", "[[A, 10], [B, null], [C, 14]]"),
                List.of("$y->plus()", "[[A, 5], [B, null], [C, 7]]"))) {
            assertEquals(asked.get(1), grouped(asked.get(0)), asked.get(0));
        }
    }

    @Test
    @DisplayName("whether a group holds a value")
    void emptiness() {
        assertEquals("[[A, false], [B, true], [C, false]]", grouped("$y->isEmpty()"));
        assertEquals("[[A, true], [B, false], [C, true]]", grouped("$y->isNotEmpty()"));
        assertEquals("[[A, 5], [B, 0], [C, 7]]", grouped("if($y->isEmpty(), |0, |$y->sum())"));
    }

    @Test
    @DisplayName("every reduce that computes with its reducers is the database's aggregates wherever it stands")
    void whereverAReduceStands() {
        List<String> places = List.of("->extend(over(~s), ~w: {p,w,r|$r.v}:y|REDUCE)",
                "->extend(over(~s, ~v->ascending()), ~w: {p,w,r|$r.v}:y|REDUCE)",
                "->extend(~w: x|$x.v:y|REDUCE)",
                "->filter(r|$r.v->isNotEmpty())->extend(over(~s), ~w: {p,w,r|$p->reduce($w, $r, {z|$z.v}, {y|REDUCE})})",
                "->aggregate(~w: x|$x.v:y|REDUCE)");
        String order = "->sort([~s->ascending(), ~v->ascending()])";
        for (var asked : List.of(
                List.of("$y->sum() + 1", "[6, 6, null, 8]", "[2, 6, null, 8]", "[13, 13, 13, 13]", "[6, 6, 8]", "[13]"),
                List.of("1 + $y->count()", "[3, 3, 1, 2]", "[2, 3, 1, 2]", "[4, 4, 4, 4]", "[3, 3, 2]", "[4]"),
                List.of("$y->max()->toOne() - $y->min()->toOne() + 1", "[4, 4, null, 1]", "[1, 4, null, 1]", "[7, 7, 7, 7]", "[4, 4, 1]", "[7]"),
                List.of("$y->sum() - $y->min()->toOne()", "[4, 4, null, 0]", "[0, 4, null, 0]", "[11, 11, 11, 11]", "[4, 4, 0]", "[11]"),
                List.of("$y->sum() * 2", "[10, 10, null, 14]", "[2, 10, null, 14]", "[24, 24, 24, 24]", "[10, 10, 14]", "[24]"),
                List.of("$y->plus()", "[5, 5, null, 7]", "[1, 5, null, 7]", "[12, 12, 12, 12]", "[5, 5, 7]", "[12]"),
                List.of("$y->isEmpty()", "[false, false, true, false]", "[false, false, true, false]", "[false, false, false, false]", "[false, false, false]", "[false]"),
                List.of("$y->isNotEmpty()", "[true, true, false, true]", "[true, true, false, true]", "[true, true, true, true]", "[true, true, true]", "[true]"),
                List.of("if($y->isEmpty(), |0, |$y->sum())", "[5, 5, 0, 7]", "[1, 5, 0, 7]", "[12, 12, 12, 12]", "[5, 5, 7]", "[12]"))) {
            for (int i = 0; i < places.size(); i++) {
                String query = places.get(i).replace("REDUCE", asked.get(0)) + (i < places.size() - 1 ? order : "");
                assertEquals(asked.get(i + 1), values(query), query);
            }
        }
    }

    /** The last column of what {@code query} answers. */
    private static String values(String query) {
        String rows = rows(query);
        return java.util.Arrays.stream(rows.substring(2, rows.length() - 2).split("], \\["))
                .map(r -> r.substring(r.lastIndexOf(' ') + 1)).toList().toString();
    }

    @Test
    @DisplayName("a query's own parameter, in a reduce, is no group")
    void aParameter() {
        String hundreds = "if($z->isEmpty(), |100, |200)";
        assertEquals("[A,100, B,100, C,100]", withParameter("{z: Integer[0..1]|", hundreds, Map.of()));
        assertEquals("[A,200, B,200, C,200]", withParameter("{z: Integer[0..1]|", hundreds, Map.of("z", 3L)));
        String shown = "if($z->isNotEmpty(), |$y->count(), |0)";
        assertEquals("[A,0, B,0, C,0]", withParameter("{z: Integer[0..1]|", shown, Map.of()));
        assertEquals("[A,2, B,0, C,1]", withParameter("{z: Integer[0..1]|", shown, Map.of("z", 3L)));
        // (a reducer over a parameter's list has no lowering beside the group's: refused, never the group's figure)
        assertThrows(IllegalStateException.class, () -> withParameter("{z: Integer[*]|", "$y->count() + $z->count()",
                Map.of("z", List.of(10L, 20L))));
    }

    @Test
    @DisplayName("a reducer's own argument from a parameter is the value it is")
    void aParameterAsAnArgument() {
        assertEquals("[A,A-A, B,B, C,C]", withParameter("{z: String[1]|", "x|$x.s", "$y->joinStrings($z)", Map.of("z", "-")));
    }

    @Test
    @DisplayName("over a window and a whole relation")
    void overAWindow() {
        assertEquals("[[A, 1, 6], [A, 4, 6], [C, 7, 8]]", rows("->filter(r|$r.v->isNotEmpty())"
                + "->extend(over(~s), ~w: {p,w,r|$r.v}:y|$y->sum() + 1)->sort([~s->ascending(), ~v->ascending()])"));
        assertEquals("[[13]]", rows("->aggregate(~w: x|$x.v:y|$y->sum() + 1)"));
    }

    private static String withParameter(String parameter, String reduce, Map<String, Object> values) {
        return withParameter(parameter, "x|$x.v", reduce, values);
    }

    private static String withParameter(String parameter, String map, String reduce, Map<String, Object> values) {
        var backend = LaneFloor.backend();
        try (Sessions.Session connection = backend.openSession()) {
            ExecutionPlan plan = Compiler.query(Compiler.compileModel(backend.withStorelessRuntime("")), parameter
                    + ROWS.substring(1) + "->groupBy(~s, ~w: " + map + ":y|" + reduce + ")->sort(~s->ascending())}")
                    .executionPlan(StorelessRuntime.RUNTIME);
            List<String> lines = List.of(PlanCases.write(plan, connection, values, PlanCases.Written.CSV::writer).split("\r\n"));
            return lines.subList(1, lines.size()).toString();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static String grouped(String reduce) {
        return rows("->groupBy(~s, ~w: x|$x.v:y|" + reduce + ")->sort(~s->ascending())");
    }

    private static String rows(String query) {
        var backend = LaneFloor.backend();
        try (Sessions.Session connection = backend.openSession()) {
            return Lean.run(backend.withStorelessRuntime(""), ROWS + query, StorelessRuntime.RUNTIME, connection).rows().toString();
        }
    }
}
