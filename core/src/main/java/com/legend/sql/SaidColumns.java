// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * COLUMNS SAID, NOT STARRED. A star gives a stored table's columns in the table's own order, with any that the model does not
 * say. That is no matter where they are read by name. A union and an INSERT put columns together by their place, so there a
 * select whose star reads a stored table says its columns:
 *
 * <pre>
 *   SELECT t0.ID AS ID, t0.QTY AS QTY FROM TRADE AS t0 UNION ALL SELECT ...
 * </pre>
 */
public final class SaidColumns {

    private SaidColumns() {
    }

    /** The selects of a union, their columns said. Where the union keeps every row ({@code all}) and each of them is a star
     *  of one and the same table, they stay as they are: each column meets itself. */
    public static List<SqlQuery> ofUnion(List<SqlQuery> selects, boolean all, Set<String> said) {
        return all && ofOneTable(selects) ? selects : selects.stream().map(q -> said(q, said)).toList();
    }

    private static boolean ofOneTable(List<SqlQuery> selects) {
        SqlSource.Table one = null;
        for (SqlQuery q : selects) {
            if (!(q instanceof SqlSelect s && s.projections().isEmpty() && s.from() instanceof SqlSource.Table t && !t.call())
                    || one != null && !(t.name().equals(one.name()) && t.quoting().equals(one.quoting()))) {
                return false;
            }
            one = t;
        }
        return true;
    }

    /** {@code q}, its columns said. {@code said}: the common table expressions around it whose star gives the columns that
     *  the statement says. */
    public static SqlQuery said(SqlQuery q, Set<String> said) {
        return switch (q) {
            case SqlSelect s -> said(s, said);
            case SqlUnion u -> {
                List<SqlQuery> selects = u.branches().stream().map(b -> said(b, said)).toList();
                yield selects.equals(u.branches()) ? u : new SqlUnion(selects, u.all(), u.outputs());
            }
            case SqlWith w -> {
                SqlQuery body = said(w.body(), scope(w, said));
                yield body == w.body() ? w : w.with(w.ctes(), body);
            }
        };
    }

    public static SqlSelect said(SqlSelect s, Set<String> said) {
        if (!ofATable(s, said)) {
            return s;
        }
        List<SqlSelect.Projection> columns = new ArrayList<>();
        for (SqlSelect.Projection p : s.projections().isEmpty()
                ? List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null)) : s.projections()) {
            boolean known = switch (p.expr()) {
                case SqlExpr.Star star -> SqlSelect.starred(s.from(), star.table(), List.of(), false, columns);
                case SqlExpr.StarExcept star -> SqlSelect.starred(s.from(), star.table(), star.except(), false, columns);
                default -> columns.add(p);
            };
            if (!known) {
                return s;   // a source beside the table whose columns only the database knows
            }
        }
        return s.withProjections(columns);
    }

    /** Whether the columns of {@code q} are a stored table's as the table has them: a star of it reads one. */
    public static boolean ofATable(SqlQuery q, Set<String> said) {
        return switch (q) {
            case SqlSelect s -> (s.projections().isEmpty() || s.projections().stream().anyMatch(p ->
                    p.expr() instanceof SqlExpr.Star || p.expr() instanceof SqlExpr.StarExcept)) && ofATable(s.from(), said);
            case SqlUnion u -> u.branches().stream().anyMatch(b -> ofATable(b, said));
            case SqlWith w -> ofATable(w.body(), scope(w, said));
        };
    }

    /** {@code said}, and those of {@code w}'s own expressions that are so too. */
    private static Set<String> scope(SqlWith w, Set<String> said) {
        Set<String> scope = new HashSet<>(said);
        for (SqlWith.Cte c : w.ctes()) {
            if (!ofATable(c.query(), scope)) {
                scope.add(c.name());
            }
        }
        return scope;
    }

    /** Whether a star over {@code from} gives a stored table's columns as the table has them. */
    public static boolean ofATable(SqlSource from, Set<String> said) {
        return switch (from) {
            case SqlSource.Table t -> true;
            case SqlSource.Cte c -> !said.contains(c.name());
            case SqlSource.Join j -> ofATable(j.left(), said) || ofATable(j.right(), said);
            case SqlSource.Subselect sub -> ofATable(sub.inner(), said);
            // its source's columns that it neither reads nor turns, then its values', which it must know
            case SqlSource.Pivot p -> !p.values().isEmpty() && ofATable(p.source(), said);
            case SqlSource.Held h -> false;
            case SqlSource.Deployed d -> true;
            case SqlSource.Values v -> false;
            case SqlSource.ListElements le -> false;
            case SqlSource.Unpivot up -> false;
            case SqlSource.SourceUrl u -> false;
            case SqlSource.RawSql r -> false;
            case SqlSource.GridReport g -> false;
            case SqlSource.Catalog c -> false;
            case SqlSource.Dual d -> false;
        };
    }
}
