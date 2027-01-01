// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.DialectCapability;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;

import java.util.ArrayList;
import java.util.List;

/**
 * A VALUE THAT A DEPLOYED FUNCTION IS GIVEN, WORKED OUT BESIDE THE CALL. DuckDB writes a macro's argument into the macro's own
 * text: a column of the row that asks would be read there of the macro's row of that name, one that an earlier lite made
 * among them, and a call of the macro inside its own argument would never end. So a query beside the call answers each value,
 * and the macro is given that query's column. A constant goes as it is. A window's value is refused: that query has one row,
 * and the window would be worked out over it alone.
 */
final class ValuesBesideMacros extends SqlRewriter {

    /** The row of values: no name that lite gives a row holds a space. */
    private static final String GIVEN = "given values";

    @Override
    protected SqlSource source(SqlSource s) {
        if (!(s instanceof SqlSource.Deployed d) || d.arguments().stream().allMatch(a -> constant(a.value()))) {
            return s;
        }
        List<SqlSelect.Projection> values = new ArrayList<>();
        List<SqlSource.Deployed.Argument> given = new ArrayList<>();
        for (SqlSource.Deployed.Argument a : d.arguments()) {
            if (constant(a.value())) {
                given.add(a);
                continue;
            }
            if (overItsRows(a.value())) {
                throw new DialectCapability("a value given to " + d.accessPoint() + " is a window's, worked out over the rows"
                        + " around the call, and DuckDB works out what a deployed function is given beside the call, a row at a"
                        + " time: give the function's answer a column of its own first (->extend(~[...])), and filter or sort by"
                        + " that column");
            }
            String name = "v" + (values.size() + 1);
            values.add(new SqlSelect.Projection(a.value(), name, new OutputCol(name, a.type(), true)));
            given.add(new SqlSource.Deployed.Argument(SqlExpr.Column.derived(GIVEN, name), a.type()));
        }
        SqlSource row = new SqlSource.Subselect(select(new SqlSource.Dual(), values), GIVEN, null);
        SqlSource called = new SqlSource.Deployed(d.accessPoint(), d.deployment(), d.schema(), d.name(), d.asksItsReader(), given,
                d.alias(), d.outputs());
        return new SqlSource.Subselect(select(new SqlSource.Join(row, called, SqlSource.Join.Kind.CROSS_LATERAL, null), d.outputs()
                .stream().map(c -> new SqlSelect.Projection(SqlExpr.Column.physical(d.alias(), c.name()), c.name(), c)).toList()),
                d.alias(), null);
    }

    private static SqlSelect select(SqlSource from, List<SqlSelect.Projection> values) {
        return new SqlSelect(values, false, from, null, List.of(), null, null, List.of(), null, null, values.stream().map(
                SqlSelect.Projection::out).toList());
    }

    /** Whether {@code value} holds a window of the select it is written in: one inside a query of its own is that query's. */
    private static boolean overItsRows(SqlExpr value) {
        boolean[] over = new boolean[1];
        new SqlRewriter() {
            private int inside;

            void in(SqlExpr e) {
                rewriteExpr(e);
            }

            @Override
            protected SqlSelect enter(SqlSelect s) {
                inside++;
                return s;
            }

            @Override
            protected SqlQuery select(SqlSelect s) {
                inside--;
                return s;
            }

            @Override
            protected SqlExpr expr(SqlExpr e) {
                over[0] |= inside == 0 && e instanceof SqlExpr.WindowCall;
                return e;
            }
        }.in(value);
        return over[0];
    }

    /** Whether {@code value} reads no row and asks no query. */
    private static boolean constant(SqlExpr value) {
        boolean[] reads = new boolean[1];
        new SqlRewriter() {
            void in(SqlExpr e) {
                rewriteExpr(e);
            }

            @Override
            protected SqlExpr expr(SqlExpr e) {
                reads[0] |= e instanceof SqlExpr.Column || e instanceof SqlExpr.Star || e instanceof SqlExpr.StarExcept;
                return e;
            }

            @Override
            protected SqlSource source(SqlSource s) {
                reads[0] = true;
                return s;
            }
        }.in(value);
        return !reads[0];
    }
}
