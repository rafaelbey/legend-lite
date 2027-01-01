// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.Conditions;
import com.legend.sql.OuterReads;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * WHAT A ROW HOLDS, worked out in a lateral join of one row, read from a join by key. Snowflake takes a lateral join of a
 * subquery only where an aggregate makes it one row, and none within another. So the rows that meet a key of the row around
 * are grouped by it and joined, to any depth: a list of them,
 *
 * <pre>
 *   SELECT c.list FROM trades AS t
 *     CROSS JOIN LATERAL (SELECT json_agg(l.size) AS list FROM lots AS l WHERE l.trade = t.id) AS c
 *
 *   SELECT COALESCE(c.list, []) FROM trades AS t
 *     LEFT JOIN (SELECT json_agg(l.size) AS list, l.trade AS k FROM lots AS l GROUP BY l.trade) AS c ON c.k = t.id
 * </pre>
 *
 * or the value of the one there is, an error for a row that asks where there are several. A join of any other kind is left
 * as it is. And what a subquery gives its row: a list is empty where no row meets the key, for which Snowflake gives none,
 * and the first of some rows in an order is the first of their list.
 */
final class LateralRowsAsJoins extends SqlRewriter {

    private static final SqlExpr NONE = SqlExpr.Call.of(SqlFn.TO_VARIANT, new SqlExpr.ArrayLit(List.of()));

    @Override
    protected SqlExpr expr(SqlExpr e) {
        if (!(e instanceof SqlExpr.ScalarSubquery of) || !(of.subquery() instanceof SqlSelect q) || !OuterReads.in(q)) {
            return e;
        }
        return listed(q) ? SqlExpr.Call.of(SqlFn.COALESCE, e, NONE) : first(q) ? new SqlExpr.ScalarSubquery(ofTheirList(q)) : e;
    }

    /** Whether {@code q} gives the value of the first of its rows. */
    private static boolean first(SqlSelect q) {
        return Long.valueOf(1).equals(q.limit()) && q.offset() == null && !q.orderBy().isEmpty() && q.groupBy().isEmpty()
                && q.having() == null && q.qualify() == null && !q.distinct() && q.projections().size() == 1
                && !SelectMerge.levelled(q.projections().getFirst().expr());
    }

    /** The first of its rows as the first of the list of them all, one row by its aggregate. */
    private static SqlSelect ofTheirList(SqlSelect q) {
        SqlSelect.Projection value = q.projections().getFirst();
        return q.withOrderBy(List.of()).withLimit(null).withProjections(List.of(new SqlSelect.Projection(SqlExpr.Call.of(
                SqlFn.LIST_AT, new SqlAgg.Reducer(SqlAgg.Fn.LIST, List.of(value.expr()), false, q.orderBy()),
                new SqlExpr.IntLit(1)), value.alias(), value.out())));
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        Map<String, SqlExpr> read = new HashMap<>();
        SqlSource from = joined(s.from(), read);
        if (read.isEmpty()) {
            return s;
        }
        LookupsAsJoins.Each each = new LookupsAsJoins.Each(e -> e instanceof SqlExpr.Column c && c.table() != null
                && read.get(c.table()) instanceof SqlExpr stands ? stands : e);
        return LookupsAsJoins.terms(s, each::of, each::of).withFrom(from);
    }

    /** {@code s} with each lateral join of it that is one by a key a join of the groups; {@code read}: what stands for the
     *  one column of each, by its alias. */
    private static SqlSource joined(SqlSource s, Map<String, SqlExpr> read) {
        if (!(s instanceof SqlSource.Join j)) {
            return s;
        }
        SqlSource left = joined(j.left(), read);
        if (j.kind() == SqlSource.Join.Kind.CROSS_LATERAL && j.right() instanceof SqlSource.Subselect sub
                && sub.inner() instanceof SqlSelect one) {
            SqlSelect alone = alone(one);
            Lookup.Groups groups = alone != null ? Lookup.groups(alone, true, sub.alias())
                    : listed(one) ? Lookup.groups(one, false, sub.alias()) : null;
            if (groups != null) {
                read.put(sub.alias(), groups.count() instanceof SqlExpr count ? ofOneRow(groups, count)
                        : SqlExpr.Call.of(SqlFn.COALESCE, groups.value(), NONE));
                return new SqlSource.Join(left, groups.rows(), SqlSource.Join.Kind.LEFT, groups.on());
            }
        }
        return left == j.left() ? j : new SqlSource.Join(left, j.right(), j.kind(), j.on());
    }

    /** The value of the one row there is; the key beside the count holds the error to a row that asks ({@link
     *  LookupsAsJoins}). */
    private static SqlExpr ofOneRow(Lookup.Groups groups, SqlExpr count) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(Conditions.allOf(SqlExpr.Call.of(SqlFn.GREATER, count,
                new SqlExpr.IntLit(1)), groups.on()), SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                        RaiseKind.SIZE_NOT_MULTIPLICITY, List.of(new SqlExpr.StringLit("[1]"), count))))),
                groups.value(), SqlExpr.Reason.RAISE);
    }

    /** Whether {@code q} gives one list of its rows. */
    private static boolean listed(SqlSelect q) {
        return q.projections().size() == 1 && q.projections().getFirst().expr() instanceof SqlExpr.JsonArrayAgg
                && q.groupBy().isEmpty();
    }

    /** The rows whose only one {@code one} gives the value of, an error of several; null where it gives no such value. */
    private static @Nullable SqlSelect alone(SqlSelect one) {
        return one.projections().size() == 1 && one.groupBy().isEmpty() && one.projections().getFirst() instanceof
                SqlSelect.Projection p && p.expr() instanceof SqlExpr.Case only && only.reason() == SqlExpr.Reason.RAISE
                && only.otherwise() instanceof SqlAgg.Reducer r && r.fn() == SqlAgg.Fn.ANY_VALUE ? one.withProjections(List.of(
                        new SqlSelect.Projection(r.args().getFirst(), p.alias(), p.out()))) : null;
    }
}
