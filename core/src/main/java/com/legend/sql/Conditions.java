// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import com.legend.base.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * A condition read as its parts: where an AND is split into its conjuncts and a value's parentheses are taken off,
 * for the lowering and the dialects alike, and the joiner that reads its parts as they were written
 * ({@link #allOf}; a pass that builds an AND of another shape joins its own). Three splits, because their readers
 * differ in what they do with a conjunct:
 * <ul>
 *   <li>{@link #conjuncts}: for a reader that matches a conjunct's shape. Every grouping is opened, so a conjunct
 *       comes back bare (an as-of join's match, written {@code (b.d IS NOT NULL AND a.at >= b.d)}, is its two);</li>
 *   <li>{@link #conjunctsAsWritten}: for a reader that writes the conjuncts back. A parenthesized AND is opened, and
 *       a conjunct keeps the parentheses it was written with;</li>
 *   <li>{@link #andOperands}: for a reader to whom a parenthesized operand is one condition, whatever it holds.</li>
 * </ul>
 * Each is in the condition's own order, and each returns a list its caller may change. Only {@link #conjuncts} takes
 * no condition at all (a select without a WHERE).
 */
public final class Conditions {

    private Conditions() {
    }

    /** {@code e}'s conjuncts, read through its ANDs and its parentheses: each one bare. None of no condition. */
    public static List<SqlExpr> conjuncts(@Nullable SqlExpr e) {
        List<SqlExpr> out = new ArrayList<>();
        if (e != null) {
            bare(e, out);
        }
        return out;
    }

    private static void bare(SqlExpr e, List<SqlExpr> out) {
        if (e instanceof SqlExpr.Group g) {
            bare(g.inner(), out);
        } else if (e instanceof SqlExpr.Call c && c.fn() == SqlFn.AND) {
            c.args().forEach(a -> bare(a, out));
        } else {
            out.add(e);
        }
    }

    /** {@code e}'s conjuncts, through its ANDs and through parentheses that hold an AND directly: each one as it was
     *  written, its own parentheses kept. */
    public static List<SqlExpr> conjunctsAsWritten(SqlExpr e) {
        List<SqlExpr> out = new ArrayList<>();
        asWritten(e, out);
        return out;
    }

    private static void asWritten(SqlExpr e, List<SqlExpr> out) {
        SqlExpr and = e instanceof SqlExpr.Group g && isAnd(g.inner()) ? g.inner() : e;
        if (and instanceof SqlExpr.Call c && c.fn() == SqlFn.AND) {
            c.args().forEach(a -> asWritten(a, out));
        } else {
            out.add(e);
        }
    }

    /** The conjunction of {@code parts}, each read {@linkplain #conjunctsAsWritten as written} so that an AND of
     *  ANDs is one AND: a single conjunct is itself. */
    public static SqlExpr allOf(SqlExpr... parts) {
        List<SqlExpr> flat = new ArrayList<>();
        for (SqlExpr part : parts) {
            asWritten(part, flat);
        }
        return flat.size() == 1 ? flat.get(0) : new SqlExpr.Call(SqlFn.AND, flat);
    }

    /** The operands of {@code e}'s ANDs: a parenthesized operand is one, not opened. */
    public static List<SqlExpr> andOperands(SqlExpr e) {
        List<SqlExpr> out = new ArrayList<>();
        operands(e, out);
        return out;
    }

    private static void operands(SqlExpr e, List<SqlExpr> out) {
        if (e instanceof SqlExpr.Call c && c.fn() == SqlFn.AND) {
            c.args().forEach(a -> operands(a, out));
        } else {
            out.add(e);
        }
    }

    /** {@code e} under its parentheses. */
    public static SqlExpr ungrouped(SqlExpr e) {
        SqlExpr inner = e;
        while (inner instanceof SqlExpr.Group g) {
            inner = g.inner();
        }
        return inner;
    }

    private static boolean isAnd(SqlExpr e) {
        return e instanceof SqlExpr.Call c && c.fn() == SqlFn.AND;
    }
}
