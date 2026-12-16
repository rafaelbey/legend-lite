// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** {@link Conditions}: a condition's three splits differ only in what they do with parentheses, and each keeps the
 *  condition's order. */
class ConditionsTest {

    private static final SqlExpr A = SqlExpr.Column.derived("t", "a");
    private static final SqlExpr B = SqlExpr.Column.derived("t", "b");
    private static final SqlExpr C = SqlExpr.Column.derived("t", "c");
    private static final SqlExpr D = SqlExpr.Column.derived("t", "d");
    private static final SqlExpr E = SqlExpr.Column.derived("t", "e");

    private static SqlExpr and(SqlExpr... args) {
        return SqlExpr.Call.of(SqlFn.AND, args);
    }

    private static SqlExpr group(SqlExpr e) {
        return new SqlExpr.Group(e);
    }

    /** a AND (b AND c) AND (d OR e) AND ((a)) */
    private static final SqlExpr OR = SqlExpr.Call.of(SqlFn.OR, D, E);
    private static final SqlExpr CONDITION = and(A, group(and(B, C)), and(group(OR), group(group(A))));

    @Test
    void conjunctsOpenEveryGrouping() {
        assertEquals(List.of(A, B, C, OR, A), Conditions.conjuncts(CONDITION));
        assertEquals(List.of(), Conditions.conjuncts(null));
        assertEquals(List.of(A), Conditions.conjuncts(group(group(A))));
    }

    @Test
    void conjunctsAsWrittenOpenAParenthesizedAndAndKeepAConjunctsOwnParentheses() {
        assertEquals(List.of(A, B, C, group(OR), group(group(A))), Conditions.conjunctsAsWritten(CONDITION));
        // parentheses around parentheses around an AND hold no AND directly: one conjunct
        SqlExpr twice = group(group(and(A, B)));
        assertEquals(List.of(twice), Conditions.conjunctsAsWritten(twice));
    }

    @Test
    void andOperandsOpenNoGrouping() {
        assertEquals(List.of(A, group(and(B, C)), group(OR), group(group(A))), Conditions.andOperands(CONDITION));
        assertEquals(List.of(A), Conditions.andOperands(A));
    }

    @Test
    void allOfJoinsAsWrittenAndASingleConjunctIsItself() {
        assertEquals(and(A, B, C, group(OR)), Conditions.allOf(and(A, group(and(B, C))), group(OR)));
        assertSame(A, Conditions.allOf(A));
        assertEquals(group(OR), Conditions.allOf(group(OR)));
    }

    @Test
    void ungroupedTakesOffEveryParenthesis() {
        assertSame(A, Conditions.ungrouped(group(group(A))));
        assertSame(OR, Conditions.ungrouped(OR));
    }

    @Test
    void aSplitsListIsItsCallersToChange() {
        List<SqlExpr> conjuncts = Conditions.conjuncts(A);
        conjuncts.add(B);
        assertEquals(List.of(A, B), conjuncts);
        List<SqlExpr> operands = Conditions.andOperands(A);
        operands.remove(0);
        assertEquals(List.of(), operands);
    }
}
