// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.OuterReads;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.ValuesFirst;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A SELECT'S AGGREGATES OVER A SELECT OF THEIR VALUES THAT READS A ROW AROUND IT, WRITTEN AS ONE SELECT. H2 works an
 * aggregate out over the rows of the select it is written in, whatever its arguments read, and a select inside a
 * select reads no row around them there. So the form {@link ValuesFirst} writes for the other databases is written
 * back: each aggregate takes the expression its column stood for, over the rows the inner select had. The inner
 * select only gives values, a row for each of its source's rows that its condition keeps, so the aggregates see the
 * same values of the same rows. A select of values that reads no row around it runs here as it is and is left so.
 */
final class ValuesInTheirAggregates extends SqlRewriter {

    @Override
    protected SqlQuery select(SqlSelect s) {
        if (!(s.from() instanceof SqlSource.Subselect rows) || !(rows.inner() instanceof SqlSelect each)
                || !OuterReads.in(each) || s.where() != null || !s.groupBy().isEmpty() || s.qualify() != null
                || each.distinct() || !each.groupBy().isEmpty() || each.having() != null || each.qualify() != null
                || !each.orderBy().isEmpty() || each.limit() != null || each.offset() != null) {
            return s;
        }
        Map<String, SqlExpr> values = new HashMap<>();
        for (SqlSelect.Projection p : each.projections()) {
            String name = p.outputName();
            if (name == null || SelectMerge.levelled(p.expr()) || values.put(name, p.expr()) != null) {
                return s;
            }
        }
        if (values.isEmpty()) {
            return s;
        }
        UnaryOperator<SqlExpr> value = v -> v instanceof SqlExpr.Column c && rows.alias().equals(c.table())
                && values.get(c.name()) instanceof SqlExpr of ? of : v;
        List<SqlSelect.Projection> projections = new ArrayList<>();
        for (SqlSelect.Projection p : s.projections()) {
            projections.add(new SqlSelect.Projection(ValuesFirst.inAggregates(p.expr(), value), p.alias(), p.out()));
        }
        SqlExpr having = s.having() == null ? null : ValuesFirst.inAggregates(s.having(), value);
        List<SqlSelect.SortKey> orderBy = new ArrayList<>();
        for (SqlSelect.SortKey k : s.orderBy()) {
            orderBy.add(new SqlSelect.SortKey(ValuesFirst.inAggregates(k.expr(), value), k.ascending(), k.nullOrder(),
                    k.outputName()));
        }
        boolean read = projections.stream().anyMatch(p -> OuterReads.of(p.expr()).contains(rows.alias()))
                || having != null && OuterReads.of(having).contains(rows.alias())
                || orderBy.stream().anyMatch(k -> OuterReads.of(k.expr()).contains(rows.alias()));
        if (read) {
            return s;
        }
        return new SqlSelect(projections, s.distinct(), each.from(), each.where(), List.of(), having, null, orderBy,
                s.limit(), s.offset(), s.outputs());
    }
}
