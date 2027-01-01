// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.List;

/**
 * A FLOAT ONE SUBQUERY GIVES A WHOLE STATEMENT, kept exact on Snowflake. Snowflake runs a subquery that reads no row
 * around it first and writes its value into the statement as text, a FLOAT's with ten digits: a row's value no longer
 * equals itself looked up. So the subquery answers the FLOAT's full text ({@link SqlFn#FLOAT_FULL_TEXT}), read back as
 * a FLOAT. A subquery that reads a row around it is joined to that row, its value never text: it is left.
 */
final class SubqueryFloatsAsText extends SqlRewriter {

    private static final String READ = "__one";
    private static final String VALUE = "value";

    @Override
    protected SqlExpr expr(SqlExpr e) {
        if (!(e instanceof SqlExpr.ScalarSubquery one) || !(one.type() instanceof TypeFact.Typed t)
                || t.type() != SqlType.Scalar.DOUBLE || OuterReads.in(one.subquery())) {
            return e;
        }
        SqlSource.Subselect read = new SqlSource.Subselect(named(one.subquery()), READ, null);
        SqlExpr text = SqlExpr.Call.of(SqlFn.FLOAT_FULL_TEXT, SqlExpr.Column.of(READ, read.outputs().getFirst()));
        return new SqlExpr.Cast(new SqlExpr.ScalarSubquery(new SqlSelect(List.of(column(text, SqlType.Scalar.VARCHAR)),
                false, read, null, List.of(), null, null, List.of(), null, null, List.of())), SqlType.Scalar.DOUBLE,
                SqlExpr.Reason.CARRIER);
    }

    /** {@code q}, its one column with a name to read it by. */
    private static SqlQuery named(SqlQuery q) {
        return q instanceof SqlSelect s && s.outputs().isEmpty()
                ? s.withProjections(List.of(column(s.projections().getFirst().expr(), SqlType.Scalar.DOUBLE))) : q;
    }

    private static SqlSelect.Projection column(SqlExpr e, SqlType type) {
        return new SqlSelect.Projection(e, VALUE, new OutputCol(VALUE, type, true));
    }
}
