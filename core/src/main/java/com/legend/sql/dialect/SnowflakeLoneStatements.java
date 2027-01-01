// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * WHICH OF SNOWFLAKE'S STATEMENTS GO ALONE (docs/designs/2026-12-26-query-from-anywhere.md): those that a session with
 * every setting another way answers as one of lite's does, so that a request need not set its session up first. They hold
 * the forms such a session was seen to read ({@link #FORMS}, {@code exec.DeployedAccessPointsSnowflakeTest}), written as
 * a view's text writes them ({@link AnsiSqlRenderer#anySession}), and no two names that are one where a session tells no
 * case apart, which Snowflake refuses there as ambiguous.
 */
final class SnowflakeLoneStatements {

    /** The forms such a session was seen to read as one of lite's does. Any other statement is sent after its session's
     *  settings. */
    static final StatementForms FORMS = new StatementForms(
            Collections.unmodifiableSet(EnumSet.of(SqlFn.AND, SqlFn.OR, SqlFn.NOT, SqlFn.EQUAL, SqlFn.NULL_SAFE_EQUAL, SqlFn.NULL_SAFE_NOT_EQUAL,
                    SqlFn.LESS, SqlFn.LESS_EQUAL, SqlFn.GREATER, SqlFn.GREATER_EQUAL, SqlFn.IN, SqlFn.IS_NULL,
                    SqlFn.IS_NOT_NULL, SqlFn.COALESCE, SqlFn.ERROR, SqlFn.PLUS, SqlFn.MINUS, SqlFn.TIMES, SqlFn.DIVIDE,
                    SqlFn.INT_DIVIDE, SqlFn.MOD, SqlFn.REM, SqlFn.ABS, SqlFn.ROUND, SqlFn.CEILING, SqlFn.FLOOR, SqlFn.SQRT,
                    SqlFn.POW, SqlFn.EXP, SqlFn.LN, SqlFn.LOG10, SqlFn.SIGN, SqlFn.CONCAT, SqlFn.LENGTH, SqlFn.UPPER,
                    SqlFn.LOWER, SqlFn.SUBSTRING, SqlFn.TRIM, SqlFn.REPLACE, SqlFn.STARTS_WITH, SqlFn.ENDS_WITH,
                    SqlFn.STRPOS, SqlFn.REVERSE_STRING, SqlFn.LPAD, SqlFn.RPAD, SqlFn.BOOL_TO_TEXT, SqlFn.DECIMAL_TO_TEXT,
                    SqlFn.FLOAT_TO_TEXT, SqlFn.DATETIME_TO_TEXT, SqlFn.STRFTIME, SqlFn.TODAY, SqlFn.NOW, SqlFn.EXTRACT,
                    SqlFn.DATE_TRUNC, SqlFn.DATE_TRUNC_DAY, SqlFn.ADD_INTERVAL, SqlFn.DATE_DIFF, SqlFn.TIME_BUCKET,
                    SqlFn.EPOCH_MS, SqlFn.MAKE_DATE, SqlFn.MAKE_TIMESTAMP, SqlFn.VARIANT_GET, SqlFn.PARSE_INT,
                    SqlFn.RTRIM, SqlFn.LTRIM, SqlFn.LEFT, SqlFn.RIGHT, SqlFn.PURE_SPLIT_PART, SqlFn.REPEAT_STR,
                    SqlFn.UC_FIRST, SqlFn.LC_FIRST, SqlFn.ASCII_CODE, SqlFn.CHR, SqlFn.SIN, SqlFn.COS, SqlFn.TAN,
                    SqlFn.ATAN, SqlFn.ATAN2, SqlFn.COT, SqlFn.SINH, SqlFn.COSH, SqlFn.TANH, SqlFn.CBRT, SqlFn.DEGREES,
                    SqlFn.RADIANS, SqlFn.PI, SqlFn.BIT_AND, SqlFn.BIT_OR, SqlFn.BIT_XOR, SqlFn.BIT_NOT,
                    SqlFn.BIT_SHIFT_LEFT, SqlFn.BIT_SHIFT_RIGHT, SqlFn.GREATEST, SqlFn.LEAST,
                    SqlFn.ADD_INTERVAL_TEMPORAL, SqlFn.ENCODE_BASE64, SqlFn.DECODE_BASE64, SqlFn.ASIN_IN_DOMAIN,
                    SqlFn.ACOS_IN_DOMAIN, SqlFn.CURRENT_USER_FN, SqlFn.FORMAT, SqlFn.LEVENSHTEIN, SqlFn.JARO_WINKLER,
                    SqlFn.MATCHES, SqlFn.REGEXP_FULL_MATCH, SqlFn.REGEXP_REPLACE, SqlFn.HASH, SqlFn.MD5, SqlFn.SHA1, SqlFn.SHA256,
                    SqlFn.SPLIT, SqlFn.LIST_GET, SqlFn.LIST_LENGTH, SqlFn.LIST_SLICE, SqlFn.LIST_MIN, SqlFn.LIST_MAX, SqlFn.LIST_SUM,
                    SqlFn.LIST_AVG, SqlFn.REGEXP_EXTRACT, SqlFn.REGEXP_EXTRACT_ALL, SqlFn.RANDOM, SqlFn.GUID)),
            Collections.unmodifiableSet(EnumSet.of(SqlAgg.Fn.COUNT, SqlAgg.Fn.SUM, SqlAgg.Fn.AVG, SqlAgg.Fn.MIN,
                    SqlAgg.Fn.MAX, SqlAgg.Fn.MEDIAN, SqlAgg.Fn.QUANTILE_CONT, SqlAgg.Fn.QUANTILE_DISC, SqlAgg.Fn.STDDEV_SAMP,
                    SqlAgg.Fn.STDDEV_POP, SqlAgg.Fn.VAR_SAMP, SqlAgg.Fn.VAR_POP, SqlAgg.Fn.CORR, SqlAgg.Fn.COVAR_SAMP,
                    SqlAgg.Fn.COVAR_POP, SqlAgg.Fn.ARG_MAX, SqlAgg.Fn.ARG_MIN, SqlAgg.Fn.STRING_AGG, SqlAgg.Fn.MODE)),
            Set.of(SqlExpr.Column.class, SqlExpr.Star.class, SqlExpr.Call.class, SqlExpr.Case.class, SqlExpr.Cast.class, SqlExpr.PlanParam.class,
                    SqlAgg.Reducer.class, SqlExpr.RaiseText.class, SqlExpr.IntLit.class, SqlExpr.FloatLit.class,
                    SqlExpr.DecimalLit.class, SqlExpr.StringLit.class, SqlExpr.BoolLit.class, SqlExpr.DateLit.class,
                    SqlExpr.TimestampLit.class, SqlExpr.DatePartLit.class, SqlExpr.FormatLit.class, SqlExpr.NullLit.class,
                    SqlExpr.WindowCall.class, SqlExpr.Exists.class, SqlExpr.InSubquery.class, SqlExpr.ScalarSubquery.class,
                    SqlExpr.Membership.class, SqlExpr.ArrayLit.class, SqlExpr.Group.class, SqlExpr.CompactList.class,
                    SqlExpr.CheckedOne.class, SqlExpr.ReduceCollection.class),
            Set.of("BIGINT to DOUBLE", "BIGINT to VARCHAR", "BIGINT to BIGINT", "DOUBLE to BIGINT", "DOUBLE to DOUBLE", "Decimal to VARCHAR",
                    "VARCHAR to VARCHAR", "VARCHAR to BOOLEAN", "DATE to VARCHAR", "TIMESTAMP to VARCHAR", "TIMESTAMP to DATE", "JSON to DOUBLE", "JSON to VARCHAR",
                    "HUGEINT to VARCHAR", "BIGINT to Decimal", "DOUBLE to Decimal", "Decimal to DOUBLE", "VARCHAR to DOUBLE",
                    "VARCHAR to Decimal", "a ROUND to Decimal", "a ROUND to BIGINT", "HUGEINT to HUGEINT", "Decimal to Decimal"),
            Set.of("EXTRACT by YEAR", "EXTRACT by QUARTER", "EXTRACT by MONTH", "EXTRACT by WEEK", "EXTRACT by DAY",
                    "EXTRACT by DAY_OF_YEAR", "EXTRACT by ISO_DAY_OF_WEEK", "EXTRACT by HOUR", "EXTRACT by MINUTE",
                    "EXTRACT by SECOND", "DATE_TRUNC by YEAR", "DATE_TRUNC by QUARTER", "DATE_TRUNC by MONTH",
                    "DATE_TRUNC by WEEK", "DATE_TRUNC by DAY", "ADD_INTERVAL_TEMPORAL by DAY", "ADD_INTERVAL by YEAR", "ADD_INTERVAL by MONTH",
                    "ADD_INTERVAL by WEEK", "ADD_INTERVAL by DAY", "ADD_INTERVAL by HOUR", "ADD_INTERVAL by MINUTE",
                    "ADD_INTERVAL by SECOND", "ADD_INTERVAL by MILLISECOND", "DATE_DIFF by YEAR", "DATE_DIFF by MONTH", "DATE_DIFF by DAY",
                    "TIME_BUCKET by DAY", "TIME_BUCKET by HOUR", "TIME_BUCKET by MINUTE"),
            Set.of("a Table", "a Deployed", "a Subselect", "a WITH", "a Cte", "a table of written texts and whole numbers", "a Join INNER", "a Join LEFT", "a Join RIGHT", "a Join FULL",
                    "a Join ASOF_LEFT", "a Pivot", "a union of all rows", "distinct rows", "a group", "a filter of groups",
                    "a filter of a window", "a sort", "a limit", "an offset", "an ordered QUANTILE_CONT",
                    "COUNT over a window", "SUM over a window", "AVG over a window", "MIN over a window", "MAX over a window",
                    "STDDEV_SAMP over a window", "STDDEV_POP over a window", "VAR_SAMP over a window", "VAR_POP over a window",
                    "CORR over a window", "COVAR_SAMP over a window", "COVAR_POP over a window", "STRING_AGG over a window",
                    "MEDIAN over a window", "MODE over a window", "QUANTILE_CONT over a window", "QUANTILE_DISC over a window",
                    "ROW_NUMBER over a window", "RANK over a window", "DENSE_RANK over a window",
                    "PERCENT_RANK over a window", "CUME_DIST over a window", "NTILE over a window", "LAG over a window",
                    "LEAD over a window", "FIRST_VALUE over a window", "LAST_VALUE over a window", "NTH_VALUE over a window",
                    "a window framed by ROWS of a number", "a window framed by ROWS", "a window framed by RANGE of a number",
                    "a window framed by RANGE of DAYS", "a window framed by RANGE of WEEKS",
                    "a window framed by RANGE of MONTHS", "a window framed by RANGE of YEARS", "a given list counted", "a given list held to written texts"));

    /** Where a text beside a date is read as one, by the format its session has. */
    private static final Set<SqlFn> COMPARES = Set.of(SqlFn.EQUAL, SqlFn.NOT_EQUAL, SqlFn.NULL_SAFE_EQUAL,
            SqlFn.NULL_SAFE_NOT_EQUAL, SqlFn.LESS, SqlFn.LESS_EQUAL, SqlFn.GREATER, SqlFn.GREATER_EQUAL, SqlFn.IN,
            SqlFn.COALESCE);

    private SnowflakeLoneStatements() {
    }

    /** What keeps {@code written}, a query after {@code dialect}'s passes, from going alone, each in words: nothing where
     *  it goes. */
    static List<String> keptBy(SqlQuery written, Snowflake dialect) {
        List<String> out = new ArrayList<>(StatementForms.of(written).beyond(FORMS));
        for (OutputCol c : written.outputs()) {
            if (!(c.type() instanceof SqlType.Decimal)
                    && (!(c.type() instanceof SqlType.Scalar) || c.type() == SqlType.Scalar.JSON)) {
                out.add("a document answered, " + c.name());
            }
        }
        new SqlRewriter() {
            private final Map<String, String> sources = new HashMap<>();

            @Override
            protected SqlQuery select(SqlSelect s) {
                Map<String, String> labels = new HashMap<>();
                s.outputs().forEach(c -> apart(labels, c.name()));
                return s;
            }

            @Override
            protected SqlSource source(SqlSource s) {
                if (s instanceof SqlSource.Table t) {
                    if (t.call()) {
                        out.add("a table that a function makes");
                    }
                    inCapitals(dialect.tableName(t.name(), t.quoting()));
                }
                if (s instanceof SqlSource.Deployed d) {
                    inCapitals(dialect.keptName(d.schema(), d.name()));
                }
                if (s instanceof SqlSource.Values v) {
                    out.add("a table written in it");
                    Map<String, String> columns = new HashMap<>();
                    v.outputs().forEach(c -> apart(columns, c.name()));
                }
                if (!(s instanceof SqlSource.Join) && !(s instanceof SqlSource.Dual)) {
                    apart(sources, s.alias());
                }
                return s;
            }

            @Override
            protected SqlExpr expr(SqlExpr e) {
                if (AnsiSqlRenderer.inASessionsZone(e)) {
                    out.add("an instant");
                }
                switch (e) {
                    case SqlExpr.PlanParam p -> out.add("a value handed to it");
                    case SqlExpr.Column c when c.origin() == OutputCol.Origin.PHYSICAL
                            || c.origin() == OutputCol.Origin.PHYSICAL_QUOTED -> inCapitals(dialect.columnName(c));
                    case SqlExpr.DateLit d when !Snowflake.plainDate(d.iso()) -> out.add("the date " + d.iso());
                    case SqlExpr.TimestampLit t when !Snowflake.plainDateTime(t.iso()) -> out.add("the date-time " + t.iso());
                    case SqlExpr.Call c when COMPARES.contains(c.fn()) || c.fn() == SqlFn.DECIMAL_TO_TEXT -> {
                        if (c.args().stream().anyMatch(a -> a.type() instanceof TypeFact.Unknown)) {
                            out.add("a value of no known type");
                        }
                        if (c.args().stream().anyMatch(a -> is(a, SqlType.Scalar.VARCHAR))
                                && c.args().stream().anyMatch(a -> is(a, SqlType.Scalar.DATE) || is(a, SqlType.Scalar.TIMESTAMP))) {
                            out.add("a text beside a date");
                        }
                    }
                    default -> { }
                }
                return e;
            }

            private void inCapitals(String name) {
                if (!name.equals(name.toUpperCase(Locale.ROOT))) {
                    out.add("the name " + name + ", which a session may read in capitals");
                }
            }

            private void apart(Map<String, String> names, String name) {
                String other = names.putIfAbsent(name.toUpperCase(Locale.ROOT), name);
                if (other != null && !other.equals(name)) {
                    out.add("the names " + other + " and " + name + ", which a session may read as one");
                }
            }
        }.rewrite(written);
        return out;
    }

    private static boolean is(SqlExpr e, SqlType type) {
        return e.type() instanceof TypeFact.Typed t && t.type() == type;
    }
}
