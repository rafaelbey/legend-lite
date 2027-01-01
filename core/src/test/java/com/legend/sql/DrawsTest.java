// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where a value draws at random: in itself, in a part, in a query it reads, and not in a query only its FROM reads. */
class DrawsTest {

    private static final SqlExpr DRAW = SqlExpr.Call.of(SqlFn.RANDOM);
    private static final SqlExpr PLAIN = new SqlExpr.FloatLit(0.5);

    private static SqlSelect select(SqlExpr value, SqlSource from) {
        return new SqlSelect(List.of(new SqlSelect.Projection(value, "u", new OutputCol("u", SqlType.Scalar.DOUBLE, true))),
                false, from, null, List.of(), null, null, List.of(), null, null, List.of());
    }

    private static SqlSource from(SqlQuery q) {
        return new SqlSource.Subselect(q, "t", null);
    }

    private static final SqlSelect DRAWN = select(DRAW, new SqlSource.Dual());
    private static final SqlSelect UNDRAWN = select(PLAIN, new SqlSource.Dual());

    @Test
    void aValueDrawsInItselfInAPartAndInAQueryItReads() {
        assertTrue(Draws.in(DRAW));
        assertTrue(Draws.in(SqlExpr.Call.of(SqlFn.GUID)));
        assertTrue(Draws.in(SqlExpr.Call.of(SqlFn.PLUS, PLAIN, DRAW)));
        assertTrue(Draws.in(SqlExpr.Call.of(SqlFn.PLUS, PLAIN, new SqlExpr.ScalarSubquery(DRAWN))));
        assertTrue(Draws.in(new SqlExpr.ScalarSubquery(SqlSelect.starOf(from(DRAWN)))));
        assertFalse(Draws.in(SqlExpr.Call.of(SqlFn.PLUS, PLAIN, new SqlExpr.ScalarSubquery(UNDRAWN))));
    }

    @Test
    void aQuerysColumnDrawsWhereItIsWrittenNotWhereItIsRead() {
        assertTrue(Draws.inAColumnOf(DRAWN));
        assertTrue(Draws.inAColumnOf(select(new SqlExpr.ScalarSubquery(DRAWN), new SqlSource.Dual())));
        assertTrue(Draws.inAColumnOf(new SqlUnion(List.of(UNDRAWN, DRAWN), true, UNDRAWN.outputs())));
        assertFalse(Draws.inAColumnOf(UNDRAWN));
        assertFalse(Draws.inAColumnOf(SqlSelect.starOf(from(DRAWN))));
        assertFalse(Draws.inAColumnOf(select(PLAIN, from(DRAWN))));
    }
}
