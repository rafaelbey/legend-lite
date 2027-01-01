// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * A SELECT THAT GROUPS ITS ROWS, OR NUMBERS THEM BY A WINDOW, in two: a level that does, and over it a select of the terms
 * that read them, each then of a row of that level.
 */
final class OverItsLevel {

    private OverItsLevel() {
    }

    /** {@code s} over a level {@code alias}; null where a term reads what is no column of it. */
    static @Nullable SqlSelect of(SqlSelect s, String alias) {
        boolean groups = groups(s);
        if (groups && s.qualify() != null) {
            return null;
        }
        Set<String> rows = OuterReads.aliases(s.from());
        Map<SqlExpr, SqlSelect.Projection> columns = new LinkedHashMap<>();
        UnaryOperator<SqlExpr> column = e -> column(alias, columns, e);
        Predicate<SqlExpr> ofItsRows = groups ? OverItsLevel::aggregate : e -> e instanceof SqlExpr.WindowCall;
        Predicate<SqlExpr> ofARow = groups ? e -> s.groupBy().stream().anyMatch(k -> same(k, e))
                : e -> e instanceof SqlExpr.Column c && c.table() != null && rows.contains(c.table());
        List<SqlSelect.Projection> projections = new ArrayList<>();
        for (SqlSelect.Projection p : Stars.spelled(s)) {
            projections.add(new SqlSelect.Projection(outside(p.expr(), ofItsRows, column), p.outputName(), p.out()));
        }
        SqlExpr kept = groups ? s.having() : s.qualify();
        SqlSelect above = new SqlSelect(projections, s.distinct(), new SqlSource.Dual(),
                kept == null ? null : outside(kept, ofItsRows, column), List.of(), null, null,
                s.orderBy().stream().map(k -> new SqlSelect.SortKey(outside(k.expr(), ofItsRows, column), k.ascending(),
                        k.nullOrder(), k.outputName())).toList(), s.limit(), s.offset(), s.outputs());
        // (an aggregate in a subquery is this select's where it reads no rows but its own, as SQL has it)
        SqlQuery terms = new LookupsAsJoins.Each(e -> groups && aggregate(e) && ofThese(rows, e) ? column.apply(e) : e)
                .rewrite(above);
        terms = new LookupsAsJoins.Each(e -> ofARow.test(e) ? column.apply(e) : e).rewrite(terms);
        if (columns.isEmpty() || !Collections.disjoint(rows, OuterReads.of(terms))) {
            return null;
        }
        SqlSelect level = SqlSelect.starOf(s.from()).withWhere(s.where()).withGroupBy(s.groupBy())
                .withProjections(List.copyOf(columns.values()));
        return ((SqlSelect) terms).withFrom(new SqlSource.Subselect(level, alias, null));
    }

    static boolean groups(SqlSelect s) {
        return !s.groupBy().isEmpty() || s.having() != null
                || s.projections().stream().anyMatch(p -> SqlAgg.aggregatesSelect(p.expr()));
    }

    static boolean aggregate(SqlExpr e) {
        return e instanceof SqlAgg.Reducer || e instanceof SqlExpr.OrderedListAgg || e instanceof SqlExpr.JsonArrayAgg;
    }

    private static boolean ofThese(Set<String> rows, SqlExpr e) {
        Set<String> read = OuterReads.of(e);
        return !read.isEmpty() && rows.containsAll(read);
    }

    /** {@code e}, what {@code of} holds true of in it as {@code as} gives it, the outermost where one holds another. */
    private static SqlExpr outside(SqlExpr e, Predicate<SqlExpr> of, UnaryOperator<SqlExpr> as) {
        return of.test(e) ? as.apply(e) : e.mapChildren(c -> outside(c, of, as));
    }

    private static SqlExpr column(String alias, Map<SqlExpr, SqlSelect.Projection> columns, SqlExpr e) {
        SqlSelect.Projection p = columns.get(e);
        if (p == null) {
            String name = "c" + columns.size();
            p = new SqlSelect.Projection(e, name, e.type() instanceof TypeFact.Typed t
                    ? new OutputCol(name, t.type(), t.nullable()) : null);
            columns.put(e, p);
        }
        return p.out() == null ? SqlExpr.Column.derived(alias, Objects.requireNonNull(p.outputName()))
                : SqlExpr.Column.of(alias, p.out());
    }

    /** A column is the same one whatever is known of its type. */
    private static boolean same(SqlExpr a, SqlExpr b) {
        return a instanceof SqlExpr.Column x && b instanceof SqlExpr.Column y
                ? x.name().equals(y.name()) && Objects.equals(x.table(), y.table()) : a.equals(b);
    }
}
