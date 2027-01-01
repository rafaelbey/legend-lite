// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.List;

/**
 * A FUNCTION'S ARGUMENT BESIDE A GROUP, in a macro's text on DuckDB: as DuckDB makes a macro it reads a parameter as a
 * column, which a select that groups refuses outside its aggregates and its keys ("must appear in the GROUP BY clause"). A
 * query of its own there, {@code (SELECT n)}, is one value to the group.
 */
final class ArgumentsBesideGroups extends SqlRewriter {

    /** Each parameter as a query of its own, but inside a group's key, which is read as it is grouped by, and inside an
     *  aggregate, which takes a parameter as it is (a percentile's is written beside its aggregate: {@link QuantileOrder}). */
    private static final class Asked extends SqlRewriter {
        private final List<SqlExpr> keys;

        Asked(List<SqlExpr> keys) {
            this.keys = keys;
        }

        SqlExpr in(SqlExpr e) {
            return rewriteExpr(e);
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            SqlExpr was = GIVEN.in(e);
            if (keys.contains(was) || e instanceof SqlAgg.Reducer r && r.fn() != SqlAgg.Fn.QUANTILE_CONT
                    && r.fn() != SqlAgg.Fn.QUANTILE_DISC) {
                return was;
            }
            // an aggregate over a window takes one as it is too
            if (e instanceof SqlExpr.WindowCall w && w.fn() instanceof SqlAgg.Reducer r && r.fn() != SqlAgg.Fn.QUANTILE_CONT
                    && r.fn() != SqlAgg.Fn.QUANTILE_DISC) {
                return new SqlExpr.WindowCall((SqlAgg.Reducer) GIVEN.in(r), w.partitionBy(), w.orderBy(), w.frame());
            }
            return e instanceof SqlExpr.PlanParam p && !list(p) ? new SqlExpr.ScalarSubquery(new SqlSelect(List.of(new SqlSelect.Projection(e, null,
                    null)), false, new SqlSource.Dual(), null, List.of(), null, null, List.of(), null, null, List.of())) : e;
        }
    }

    /** A list is a query of its own wherever it is read ({@code DuckDb#inGiven}). */
    private static boolean list(SqlExpr.PlanParam p) {
        return p.type() instanceof TypeFact.Typed t && t.type() instanceof SqlType.Array;
    }

    /** What {@link Asked} made of a parameter, as the parameter again. */
    private static final class Given extends SqlRewriter {
        SqlExpr in(SqlExpr e) {
            return rewriteExpr(e);
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            return e instanceof SqlExpr.ScalarSubquery q && q.subquery() instanceof SqlSelect s && s.from() instanceof SqlSource.Dual
                    && s.projections().size() == 1 && s.projections().get(0).expr() instanceof SqlExpr.PlanParam p ? p : e;
        }
    }

    private static final Given GIVEN = new Given();

    @Override
    protected SqlQuery select(SqlSelect s) {
        if (s.groupBy().isEmpty() && s.having() == null && s.projections().stream().noneMatch(p -> SqlAgg.aggregatesSelect(p.expr()))) {
            return s;
        }
        Asked asked = new Asked(s.groupBy());
        List<SqlSelect.Projection> projections = s.projections().stream().map(p -> new SqlSelect.Projection(asked.in(p.expr()),
                p.alias(), p.out())).toList();
        List<SqlSelect.SortKey> keys = s.orderBy().stream().map(k -> new SqlSelect.SortKey(asked.in(k.expr()), k.ascending(),
                k.nullOrder(), k.outputName())).toList();
        return new SqlSelect(projections, s.distinct(), s.from(), s.where(), s.groupBy(),
                s.having() == null ? null : asked.in(s.having()), s.qualify(), keys, s.limit(), s.offset(), s.outputs());
    }
}
