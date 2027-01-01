// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

/**
 * WHETHER A VALUE DRAWS AFRESH ({@link SqlFn#drawsAfresh}: a random number, a uuid), itself or in a query it reads. Such
 * a value written at two places is two values.
 */
public final class Draws {

    private Draws() {
    }

    public static boolean in(SqlExpr e) {
        boolean[] found = {false};
        new SqlRewriter() {
            @Override
            protected SqlExpr expr(SqlExpr x) {
                found[0] |= x instanceof SqlExpr.Call c && c.fn().drawsAfresh();
                return x;
            }
        }.rewriteExpr(e);
        return found[0];
    }

    /** Whether a column of {@code q} draws afresh. What it reads from a query below is that query's to say. */
    public static boolean inAColumnOf(SqlQuery q) {
        return switch (q) {
            case SqlSelect s -> s.projections().stream().anyMatch(p -> in(p.expr()));
            case SqlUnion u -> u.branches().stream().anyMatch(Draws::inAColumnOf);
            case SqlWith w -> inAColumnOf(w.body());
        };
    }
}
