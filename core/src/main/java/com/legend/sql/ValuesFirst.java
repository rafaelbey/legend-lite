// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import com.legend.base.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * A SELECT'S AGGREGATES OVER COLUMNS ITS ROWS GIVE FIRST: the values and the order of each aggregate become columns of
 * a select of the same rows, and the aggregates read those columns. An aggregate then reads nothing but its own
 * select's rows, whatever its values read: a database that gives an aggregate to another query by what its arguments
 * read cannot take it for one.
 */
public final class ValuesFirst {

    private ValuesFirst() {
    }

    /** {@code s}, which reads the sources {@code own}, written so with its rows' select named {@code rows}; null
     *  where it cannot be: {@code s} groups or has a QUALIFY, a term of it outside its aggregates reads its rows, or
     *  no aggregate of it has a value that reads a column. */
    public static @Nullable SqlSelect of(SqlSelect s, Set<String> own, String rows) {
        List<SqlSelect.Projection> values = new ArrayList<>();
        UnaryOperator<SqlExpr> column = v -> {
            if (v instanceof SqlExpr.Star || v instanceof SqlExpr.StarExcept || OuterReads.of(v).isEmpty()) {
                return v;
            }
            String name = "v" + values.size();
            if (v.type() instanceof TypeFact.Typed t) {
                OutputCol out = new OutputCol(name, t.type(), t.nullable());
                values.add(new SqlSelect.Projection(v, name, out));
                return SqlExpr.Column.of(rows, out);
            }
            values.add(new SqlSelect.Projection(v, name, null));
            return SqlExpr.Column.derived(rows, name);
        };
        List<SqlSelect.Projection> projections = new ArrayList<>();
        for (SqlSelect.Projection p : s.projections()) {
            projections.add(new SqlSelect.Projection(inAggregates(p.expr(), column), p.alias(), p.out()));
        }
        SqlExpr having = s.having() == null ? null : inAggregates(s.having(), column);
        List<SqlSelect.SortKey> orderBy = new ArrayList<>();
        for (SqlSelect.SortKey k : s.orderBy()) {
            orderBy.add(new SqlSelect.SortKey(inAggregates(k.expr(), column), k.ascending(), k.nullOrder(),
                    k.outputName()));
        }
        boolean reads = projections.stream().anyMatch(p -> !Collections.disjoint(OuterReads.of(p.expr()), own))
                || having != null && !Collections.disjoint(OuterReads.of(having), own)
                || orderBy.stream().anyMatch(k -> !Collections.disjoint(OuterReads.of(k.expr()), own));
        if (values.isEmpty() || reads || !s.groupBy().isEmpty() || s.qualify() != null) {
            return null;
        }
        SqlSelect each = new SqlSelect(values, false, s.from(), s.where(), List.of(), null, null, List.of(), null,
                null, List.of());
        return new SqlSelect(projections, s.distinct(), new SqlSource.Subselect(each, rows, null), null, List.of(),
                having, null, orderBy, s.limit(), s.offset(), s.outputs());
    }

    /** Whether {@code e} is an aggregate a select works out over its rows. */
    public static boolean aggregate(SqlExpr e) {
        return e instanceof SqlAgg.Reducer || e instanceof SqlExpr.OrderedListAgg || e instanceof SqlExpr.JsonArrayAgg;
    }

    /** Whether {@code e} is worked out over rows of its own, or a query's: no aggregate in it is the select's that
     *  holds it. */
    public static boolean ofOtherRows(SqlExpr e) {
        return e instanceof SqlExpr.ScalarSubquery || e instanceof SqlExpr.Exists || e instanceof SqlExpr.InSubquery
                || e instanceof SqlExpr.Quantified || e instanceof SqlExpr.WindowCall;
    }

    /** {@code e} with the values and the order of each aggregate in it, its children, as {@code written}. */
    public static SqlExpr inAggregates(SqlExpr e, UnaryOperator<SqlExpr> written) {
        if (ofOtherRows(e)) {
            return e;
        }
        return aggregate(e) ? e.mapChildren(written) : e.mapChildren(c -> inAggregates(c, written));
    }
}
