// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.RaiseKind;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlType;

import java.util.List;

/**
 * {@link SqlFn#JSON_DATE_TIME}, the date-time a JSON document's text spells, in UTC. The offset read is Pure's, a sign and
 * four digits after a minute or a second (legend-pure's {@code DateFormat.getTimeZoneOffsetInMinutes}); a text with any
 * other, or with a digit of a second the database does not keep (S181), raises, where a cast drops both.
 */
final class JsonDateTime {

    /** A time with an offset Pure reads. */
    private static final String OFFSET = "T[0-9]+:[0-9]+[^+-]*[+-][0-9]{4}";

    private JsonDateTime() {
    }

    /** The base renderer's pass: each {@link SqlFn#JSON_DATE_TIME} call its composition. */
    static final class Expansion extends com.legend.sql.SqlRewriter {

        private final AnsiSqlRenderer dialect;

        Expansion(AnsiSqlRenderer dialect) {
            this.dialect = dialect;
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            return e instanceof SqlExpr.Call c && c.fn() == SqlFn.JSON_DATE_TIME
                    ? of(dialect.dateText(expr(c.args().get(0))), dialect) : super.expr(e);
        }
    }

    private static SqlExpr of(SqlExpr text, AnsiSqlRenderer dialect) {
        List<SqlExpr.Case.When> refused = new java.util.ArrayList<>();
        refused.add(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.NOT, matches(text, "[^T ]*([^+-]*|" + OFFSET + ")")),
                raise(RaiseKind.TEXT_NOT_DATE, text)));
        int kept = dialect.castFractionDigits();
        if (kept < 9) {
            refused.add(new SqlExpr.Case.When(matches(text, ".*[.][0-9]{" + kept + "}[0-9]*[1-9].*"),
                    raise(RaiseKind.TEXT_FRACTION_NOT_KEPT, text, new SqlExpr.StringLit(dialect.product()),
                            new SqlExpr.IntLit(kept))));
        }
        // the refusals of a zoned read stand around the text, not the date-time: BigQuery takes no raise beside a DATETIME
        return dialect.readsZonedText()
                ? SqlExpr.Call.of(SqlFn.TIMEZONE, new SqlExpr.StringLit("UTC"), cast(new SqlExpr.Case(refused, text,
                        SqlExpr.Reason.RAISE), SqlType.Scalar.TIMESTAMPTZ))
                : new SqlExpr.Case(refused, inUtc(text), SqlExpr.Reason.RAISE);
    }

    /** The cast of {@code text}, and where it ends in an offset, of the text before it less the offset's minutes. */
    private static SqlExpr inUtc(SqlExpr text) {
        SqlExpr offset = cast(SqlExpr.Call.of(SqlFn.RIGHT, text, new SqlExpr.IntLit(5)), SqlType.Scalar.INTEGER);
        // +hhmm as a number counts an hour 100, not 60
        SqlExpr minutes = SqlExpr.Call.of(SqlFn.MINUS, SqlExpr.Call.of(SqlFn.TIMES, new SqlExpr.IntLit(40),
                SqlExpr.Call.of(SqlFn.INT_DIVIDE, offset, new SqlExpr.IntLit(100))), offset);
        SqlExpr local = SqlExpr.Call.of(SqlFn.SUBSTRING, text, new SqlExpr.IntLit(1), SqlExpr.Call.of(SqlFn.MINUS,
                SqlExpr.Call.of(SqlFn.LENGTH, text), new SqlExpr.IntLit(5)));
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(matches(text, ".*" + OFFSET),
                SqlExpr.Call.of(SqlFn.ADD_INTERVAL, new SqlExpr.DatePartLit(com.legend.sql.DatePart.MINUTE), minutes,
                        cast(local, SqlType.Scalar.TIMESTAMP)))), cast(text, SqlType.Scalar.TIMESTAMP),
                SqlExpr.Reason.USER);
    }

    private static SqlExpr cast(SqlExpr e, SqlType to) {
        return new SqlExpr.Cast(e, to, SqlExpr.Reason.USER);
    }

    private static SqlExpr matches(SqlExpr text, String pattern) {
        return SqlExpr.Call.of(SqlFn.REGEXP_FULL_MATCH, text, new SqlExpr.StringLit(pattern));
    }

    private static SqlExpr raise(RaiseKind kind, SqlExpr... operands) {
        return SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(kind, List.of(operands)));
    }
}
